package com.aistudio.production.media.product;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.aistudio.budget.ExchangeRateService;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionMediaSupplier;
import com.aistudio.production.contract.ProductionSpec.Reference;
import com.aistudio.production.contract.ProductionSpec.Shot;
import com.aistudio.production.cost.EffectAttemptService;
import com.aistudio.production.cost.EffectAttemptService.Observation;
import com.aistudio.production.media.provider.FalQueueSupplier;
import com.aistudio.production.media.provider.MediaSuppliers;
import com.aistudio.production.media.provider.ProviderInputs;

/** The reference-image implementation of the v2-media-3 image slot. */
@Component
public final class NanoBananaSceneImages {
    @FunctionalInterface
    interface ReadReference {
        byte[] read(Reference reference);
    }

    private final MediaSuppliers suppliers;
    private final EffectAttemptService attempts;
    private final ExchangeRateService rates;
    private final ReadReference references;

    @org.springframework.beans.factory.annotation.Autowired
    NanoBananaSceneImages(MediaSuppliers suppliers, EffectAttemptService attempts, ExchangeRateService rates,
            CharacterReferences references) {
        this(suppliers, attempts, rates, references::read);
    }

    NanoBananaSceneImages(MediaSuppliers suppliers, EffectAttemptService attempts, ExchangeRateService rates,
            ReadReference references) {
        this.suppliers = suppliers;
        this.attempts = attempts;
        this.rates = rates;
        this.references = references;
    }

    record Prepared(PlanningJson.Encoded input, ProductionMediaSupplier.Quote quote, BigDecimal maximumKrw,
            FalQueueSupplier supplier) {
        Observation send(long operationId) {
            var permit = new ProductionMediaSupplier.Permit(operationId, "reference-image:" + operationId,
                    input.hash(), quote);
            return supplier.submit(permit, input.json()) instanceof ProductionMediaSupplier.Accepted accepted
                    ? new Observation.Accepted(accepted.jobId().value(), "QUEUED")
                    : new Observation.Unknown(null, "FAL_SUBMISSION_UNCONFIRMED");
        }
    }

    /** Maximum KRW exposure of one scene image; zero while no reference image SKU is configured. */
    BigDecimal maximumKrw() {
        if (suppliers.sku("fal", ProviderInputs.NANO_BANANA_EDIT).isEmpty()) {
            return BigDecimal.ZERO; // character shots are held by prepare(); other shots never use this route
        }
        var sku = requiredSku();
        var input = new ProviderInputs.ImageEdit(ProviderInputs.SCHEMA, sku.namespace(), sku.sku(), sku.priceVersion(),
                "quote", "quote", List.of("0".repeat(64)), List.of("quote"));
        return krw(suppliers.referenceImage(PlanningJson.encode(input).json(), null).quote());
    }

    private BigDecimal krw(ProductionMediaSupplier.Quote quote) {
        try {
            return rates.productionMaximumKrw(quote.currency(), quote.maximumAmount());
        } catch (com.aistudio.shared.api.ApiException missing) {
            throw MediaFailure.blocked("MEDIA_EXCHANGE_RATE_MISSING", "No valid exchange rate for " + quote.currency());
        }
    }

    Prepared prepare(Shot shot, List<Reference> approved) {
        var sku = requiredSku();
        if (approved.isEmpty() || approved.size() > 14) {
            throw MediaFailure.blocked("MEDIA_REFERENCE_REQUIRED", "No approved reference image set for this shot");
        }
        Map<String, byte[]> bytes = new LinkedHashMap<>();
        approved.forEach(ref -> bytes.computeIfAbsent(ref.sha256(), ignored -> references.read(ref)));
        String prompt = shot.imagePrompt() + "\nGenerate a new vertical scene with the specified background, pose, "
                + "action, camera and lighting. Preserve the character's appearance and features from the references. "
                + "Do not add a mouth, nose, lettering, logo or watermark absent from the character references."
                + "\nShot constraints: " + String.join(", ", shot.mustNot());
        var input = PlanningJson.encode(new ProviderInputs.ImageEdit(ProviderInputs.SCHEMA, sku.namespace(), sku.sku(),
                sku.priceVersion(), shot.id(), prompt, approved.stream().map(Reference::sha256).toList(),
                approved.stream().map(ref -> ref.characterId() + "@" + ref.version() + "/" + ref.view()).toList()));
        var supplier = suppliers.referenceImage(input.json(), bytes::get);
        supplier.verifyReferenceDispatch();
        supplier.validateReferenceFiles();
        var quote = supplier.quote();
        return new Prepared(input, quote, krw(quote), supplier);
    }

    Observation poll(StepOwner owner, long operationId) {
        var job = attempts.imageJob(owner, operationId);
        String id = job.providerRequestId();
        if (id == null) {
            return new Observation.Unknown(null, "FAL_JOB_ID_UNKNOWN");
        }
        var sku = requiredSku();
        var supplier = suppliers.referenceImage(null, null);
        var identity = new ProductionMediaSupplier.JobId(sku.namespace(), id);
        var state = supplier.poll(identity).state();
        if (state == ProductionMediaSupplier.JobState.PENDING) {
            return new Observation.Accepted(id, "FAL_PENDING");
        }
        if (state != ProductionMediaSupplier.JobState.SUCCEEDED) {
            return new Observation.Unknown(id, "FAL_RESULT_UNCONFIRMED");
        }
        var result = supplier.retrieveReferenceEdit(identity, sku.priceVersion(), false);
        var payload = result.payloads().getFirst();
        var rights = sku.rights();
        if (rights == null) {
            return new Observation.Unknown(id, "FAL_RIGHTS_MISSING"); // configuration changed after dispatch
        }
        var verified = new FixtureCatalog.Rights(sku.endpoint(), sku.namespace(), rights.license(),
                rights.evidenceRef(), rights.verifiedBy(), rights.verifiedAt().toString(), true, true, false,
                rights.conditions());
        try (var in = payload.content().open()) {
            byte[] bytes = in.readNBytes((int) payload.byteLimit() + 1);
            if (bytes.length != payload.byteLimit()) {
                return new Observation.Unknown(id, "FAL_FILE_INCOMPLETE");
            }
            String proof = result.proof().evidenceReference();
            var fileLineage = Map.of("providerRequestId", id, "endpoint", sku.endpoint(),
                    "inputSha256", job.inputSha256());
            var bundle = AttemptBundles.image(bytes, payload.mimeType(), fileLineage, verified);
            return new Observation.Produced(id, "FAL_BILLED", result.proof().amount(),
                    PlanningJson.encode(Map.of("evidence", proof)).hash(), proof, bundle);
        } catch (IOException invalid) {
            return new Observation.Unknown(id, "FAL_FILE_INCOMPLETE");
        }
    }

    private com.aistudio.production.media.provider.ApprovedSku requiredSku() {
        return suppliers.sku("fal", ProviderInputs.NANO_BANANA_EDIT).orElseThrow(() ->
                MediaFailure.blocked("MEDIA_PROVIDER_UNAPPROVED", "Reference image SKU is not approved"));
    }
}
