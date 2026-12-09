package com.aistudio.production.media.product;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.aistudio.audit.AuditService.Actor;
import com.aistudio.audit.AuditService.ActorType;
import com.aistudio.budget.ExchangeRateService;
import com.aistudio.production.contract.MediaEffectPort;
import com.aistudio.production.contract.MediaEffectPort.Payload;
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
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;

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

    /**
     * What a scene image is, without its price: the attempt's input. A price renewal or an expired quote leaves it
     * unchanged, so an adopted image stays in use and an approved retry repeats the same input at the current price.
     */
    record SceneImage(int schemaVersion, String providerNamespace, String sku, String sceneId, String prompt,
            List<String> referenceSha256, List<String> referenceIdentity) {}

    PlanningJson.Encoded identity(Shot shot, List<Reference> approved) {
        if (textOnly(shot, approved)) {
            return PlanningJson.encode(new SceneImage(ProviderInputs.SCHEMA, "fal", ProviderInputs.NANO_BANANA_TEXT,
                    shot.id(), prompt(shot), List.of(), List.of()));
        }
        if (approved.isEmpty() || approved.size() > 14) {
            throw MediaFailure.blocked("MEDIA_REFERENCE_REQUIRED", "No approved reference image set for this shot");
        }
        return PlanningJson.encode(new SceneImage(ProviderInputs.SCHEMA, "fal", ProviderInputs.NANO_BANANA_EDIT,
                shot.id(), prompt(shot), approved.stream().map(Reference::sha256).toList(),
                approved.stream().map(ref -> ref.characterId() + "@" + ref.version() + "/" + ref.view()).toList()));
    }

    /**
     * Whether the text-to-image route of the same model may be paid for now: approved and past every dispatch gate,
     * billing reconciliation included. Until then a shot without a character holds before any spend.
     */
    boolean textApproved() {
        return suppliers.dispatchable("fal", ProviderInputs.NANO_BANANA_TEXT);
    }

    /** A shot without a character has no reference image: it is generated from text on the same model. */
    static boolean textOnly(Shot shot, List<Reference> approved) {
        return approved.isEmpty() && (shot.characters() == null || shot.characters().isEmpty());
    }

    static String prompt(Shot shot) {
        if (shot.characters() == null || shot.characters().isEmpty()) {
            return shot.imagePrompt() + "\nGenerate a new vertical scene with the specified background, "
                    + "action, camera and lighting. Do not add lettering, logo or watermark."
                    + "\nShot constraints: " + String.join(", ", shot.mustNot());
        }
        return shot.imagePrompt() + "\nGenerate a new vertical scene with the specified background, pose, "
                + "action, camera and lighting. Preserve the character's appearance and features from the references. "
                + "Do not add a mouth, nose, lettering, logo or watermark absent from the character references."
                + "\nShot constraints: " + String.join(", ", shot.mustNot());
    }

    /** A send quoted now, with every dispatch gate applied: the only way a scene image is paid for. */
    record Prepared(PlanningJson.Encoded input, ProductionMediaSupplier.Quote quote, BigDecimal maximumKrw,
            FalQueueSupplier supplier, EffectAttemptService.DispatchPrice price) {
        Observation send(long operationId) {
            var permit = new ProductionMediaSupplier.Permit(operationId, "reference-image:" + operationId,
                    input.hash(), quote);
            return supplier.submit(permit, input.json()) instanceof ProductionMediaSupplier.Accepted accepted
                    ? new Observation.Accepted(accepted.jobId().value(), "QUEUED")
                    : new Observation.Unknown(null, "FAL_SUBMISSION_UNCONFIRMED");
        }
    }

    /**
     * Maximum KRW still to keep for one scene image; zero while no reference image SKU is configured. An estimate at
     * the approved price: an expired quote does not stop work on adopted images, a new send is quoted again.
     */
    BigDecimal maximumKrw() {
        BigDecimal edit = suppliers.nanoImageEstimate(ProviderInputs.NANO_BANANA_EDIT).map(this::krw)
                .orElse(BigDecimal.ZERO);
        return suppliers.nanoImageEstimate(ProviderInputs.NANO_BANANA_TEXT).map(this::krw).orElse(BigDecimal.ZERO)
                .max(edit);
    }

    private BigDecimal krw(ProductionMediaSupplier.Quote quote) {
        try {
            return rates.productionMaximumKrw(quote.currency(), quote.maximumAmount());
        } catch (com.aistudio.shared.api.ApiException missing) {
            throw MediaFailure.blocked("MEDIA_EXCHANGE_RATE_MISSING", "No valid exchange rate for " + quote.currency());
        }
    }

    Prepared prepare(Shot shot, List<Reference> approved) {
        if (textOnly(shot, approved)) {
            var sku = requiredSku(ProviderInputs.NANO_BANANA_TEXT);
            var input = PlanningJson.encode(new ProviderInputs.ImageText(ProviderInputs.SCHEMA, sku.namespace(),
                    sku.sku(), sku.priceVersion(), shot.id(), prompt(shot)));
            var supplier = suppliers.nanoImage(ProviderInputs.NANO_BANANA_TEXT, input.json(), hash -> null);
            supplier.verifyReferenceDispatch();
            supplier.validateReferenceFiles();
            var quote = supplier.quote();
            return new Prepared(input, quote, krw(quote), supplier, new EffectAttemptService.DispatchPrice(
                    suppliers.mode().name(), sku.namespace() + ":" + sku.endpoint(), quote.priceVersion()));
        }
        var sku = requiredSku(ProviderInputs.NANO_BANANA_EDIT);
        identity(shot, approved);
        Map<String, byte[]> bytes = new LinkedHashMap<>();
        approved.forEach(ref -> bytes.computeIfAbsent(ref.sha256(), ignored -> references.read(ref)));
        var input = PlanningJson.encode(new ProviderInputs.ImageEdit(ProviderInputs.SCHEMA, sku.namespace(), sku.sku(),
                sku.priceVersion(), shot.id(), prompt(shot), approved.stream().map(Reference::sha256).toList(),
                approved.stream().map(ref -> ref.characterId() + "@" + ref.version() + "/" + ref.view()).toList()));
        var supplier = suppliers.referenceImage(input.json(), bytes::get);
        supplier.verifyReferenceDispatch();
        supplier.validateReferenceFiles();
        var quote = supplier.quote();
        return new Prepared(input, quote, krw(quote), supplier, new EffectAttemptService.DispatchPrice(
                suppliers.mode().name(), sku.namespace() + ":" + sku.endpoint(), quote.priceVersion()));
    }

    /**
     * Status and Billing Events only; no file is read here. A billed job answers with its proof and no payloads, which
     * the caller commits (fixing the recovery deadline) before {@link #files} reads anything.
     */
    Observation charge(StepOwner owner, long operationId) {
        var job = attempts.imageJob(owner, operationId);
        String id = job.providerRequestId();
        if (id == null) {
            return new Observation.Unknown(null, "FAL_JOB_ID_UNKNOWN");
        }
        var sku = routedSku(owner, operationId);
        if (sku == null) {
            return new Observation.Unknown(id, "FAL_ROUTE_UNPROVED"); // not sent on this route: its charge is not this one
        }
        return charge(id, sku, null);
    }

    public void resolveUnownedProof(long requestId, long operationId, String storedSha, String jobId,
            String reason, String key, Actor actor) {
        if (actor.type() != ActorType.ADMIN || actor.userId() == null) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        String keyHash = PlanningJson.encode(key).hash();
        String fingerprint = PlanningJson.encode(List.of(requestId, operationId, storedSha, jobId, reason)).hash();
        if (attempts.replayChargeCommand(keyHash, fingerprint)) {
            return;
        }
        if (suppliers.mode() != com.aistudio.production.contract.RealMediaProfile.SupplierMode.REAL) {
            throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET, "The dispatched supplier mode is unavailable.");
        }
        com.aistudio.production.media.provider.ApprovedSku sku = null;
        EffectAttemptService.UnownedCharge inspected = null;
        ApiException conflict = null;
        for (String endpoint : NANO_ENDPOINTS) { // the dispatch binding names the route the job was sent on
            var candidate = suppliers.sku("fal", endpoint).orElse(null);
            if (candidate == null) {
                continue;
            }
            try {
                inspected = attempts.unownedCharge(requestId, operationId, storedSha, jobId,
                        candidate.namespace() + ":" + candidate.endpoint());
                sku = candidate;
                break;
            } catch (ApiException mismatch) {
                if (mismatch.errorCode() != ErrorCode.RESOURCE_CONFLICT) {
                    throw mismatch;
                }
                conflict = mismatch;
            }
        }
        if (sku == null) {
            throw conflict != null ? conflict
                    : new ApiException(ErrorCode.PREREQUISITE_NOT_MET, "The Nano image SKU is not approved.");
        }
        Observation.Produced charge = null;
        if (inspected.settledProofSha256() == null) {
            try {
                if (charge(inspected.jobId(), sku, inspected.dispatchedAt()) instanceof Observation.Produced billed) {
                    charge = billed;
                }
            } catch (RuntimeException unavailable) {
                // A missing or ambiguous provider response cannot change the proof or the reservation.
            }
        }
        attempts.resolveUnownedCharge(requestId, operationId, storedSha, reason, actor, keyHash, fingerprint,
                inspected, charge);
    }

    private Observation charge(String id, com.aistudio.production.media.provider.ApprovedSku sku,
            java.time.Instant dispatchedAt) {
        var supplier = suppliers.nanoImage(sku.endpoint(), null, null);
        var identity = new ProductionMediaSupplier.JobId(sku.namespace(), id);
        if (dispatchedAt != null) {
            return billed(id, supplier.referenceBilling(identity, dispatchedAt));
        }
        var state = supplier.poll(identity).state();
        if (state == ProductionMediaSupplier.JobState.PENDING) {
            return new Observation.Accepted(id, "FAL_PENDING");
        }
        if (state != ProductionMediaSupplier.JobState.SUCCEEDED) {
            return new Observation.Unknown(id, "FAL_RESULT_UNCONFIRMED");
        }
        return billed(id, supplier.retrieveReferenceEdit(identity, null, true).proof());
    }

    private Observation.Produced billed(String id, MediaEffectPort.ExecutionProof charge) {
        String proof = charge.evidenceReference();
        return new Observation.Produced(id, "FAL_BILLED", charge.amount(),
                PlanningJson.encode(Map.of("evidence", proof)).hash(), proof, null);
    }

    /**
     * The files of a job whose charge is already committed, answered with that stored proof: Billing Events is not asked
     * again. Only the job the proof names, sent on this route by this attempt, is read.
     *
     * @return null when the attempt has no committed proof of its own (the billing record is then the only evidence)
     */
    Observation files(StepOwner owner, long operationId) {
        var job = attempts.imageJob(owner, operationId);
        var sku = routedSku(owner, operationId);
        var proved = ownProof(owner, operationId, job, sku);
        if (proved == null) {
            return null;
        }
        String id = job.providerRequestId();
        var output = suppliers.nanoImage(sku.endpoint(), null, null)
                .referenceOutput(new ProductionMediaSupplier.JobId(sku.namespace(), id));
        return new Observation.Produced(id, "FAL_BILLED", proved.amount(), proved.proofSha256(), proved.proof(),
                files(job, sku, attempts.dispatchPrice(owner, operationId).priceVersion(), output));
    }

    /** Whether the stored proof is this scene image's own; checked before it is used for anything, deadline included. */
    boolean ownsProof(StepOwner owner, long operationId) {
        return ownProof(owner, operationId, attempts.imageJob(owner, operationId), routedSku(owner, operationId)) != null;
    }

    /** The service's check (intact, attempt, request, job) plus this route's binding and the evidence's own request. */
    private EffectAttemptService.Proved ownProof(StepOwner owner, long operationId, EffectAttemptService.ImageJob job,
            com.aistudio.production.media.provider.ApprovedSku sku) {
        var proved = attempts.proved(owner, operationId);
        String id = job.providerRequestId();
        return proved != null && id != null && sku != null && id.equals(proved.providerRequestId())
                && routed(owner, operationId, sku)
                && EffectAttemptService.ownsBillingJob(proved.proof(), id) ? proved : null;
    }

    private boolean routed(StepOwner owner, long operationId, com.aistudio.production.media.provider.ApprovedSku sku) {
        var dispatch = attempts.dispatchPrice(owner, operationId);
        return dispatch != null && suppliers.mode().name().equals(dispatch.mode())
                && (sku.namespace() + ":" + sku.endpoint()).equals(dispatch.route());
    }

    /** @return null while the file may still arrive, empty when it never can, else the bundle to store */
    private List<Payload> files(EffectAttemptService.ImageJob job, com.aistudio.production.media.provider.ApprovedSku sku,
            String priceVersion, FalQueueSupplier.ReferenceOutput output) {
        return switch (output) {
            case FalQueueSupplier.ReferenceOutput.Unavailable unavailable -> null;
            case FalQueueSupplier.ReferenceOutput.Unusable unusable -> List.of();
            case FalQueueSupplier.ReferenceOutput.Delivered delivered -> {
                var rights = sku.rights();
                if (priceVersion == null || rights == null) {
                    yield null; // configuration or dispatch record missing: never adopted without them, nor dropped
                }
                var verified = new FixtureCatalog.Rights(sku.endpoint(), sku.namespace(), rights.license(),
                        rights.evidenceRef(), rights.verifiedBy(), rights.verifiedAt().toString(), true, true, false,
                        rights.conditions());
                var lineage = Map.of("providerRequestId", job.providerRequestId(), "endpoint", sku.endpoint(),
                        "inputSha256", job.inputSha256(), "priceVersion", priceVersion);
                try {
                    yield AttemptBundles.image(delivered.png(), "image/png", lineage, verified);
                } catch (MediaFailure failure) {
                    yield failure.kind() == MediaFailure.Kind.RETRY ? null : List.of();
                }
            }
        };
    }

    private static final List<String> NANO_ENDPOINTS = List.of(ProviderInputs.NANO_BANANA_EDIT,
            ProviderInputs.NANO_BANANA_TEXT);

    /** The approved Nano SKU this attempt was dispatched on, from its dispatch binding; null when none matches. */
    private com.aistudio.production.media.provider.ApprovedSku routedSku(StepOwner owner, long operationId) {
        var dispatch = attempts.dispatchPrice(owner, operationId);
        if (dispatch == null) {
            return null;
        }
        for (String endpoint : NANO_ENDPOINTS) {
            if (("fal:" + endpoint).equals(dispatch.route())) {
                var sku = requiredSku(endpoint);
                return routed(owner, operationId, sku) ? sku : null;
            }
        }
        return null;
    }

    private com.aistudio.production.media.provider.ApprovedSku requiredSku(String endpoint) {
        return suppliers.sku("fal", endpoint).orElseThrow(() ->
                MediaFailure.blocked("MEDIA_PROVIDER_UNAPPROVED", "Nano image SKU is not approved"));
    }
}
