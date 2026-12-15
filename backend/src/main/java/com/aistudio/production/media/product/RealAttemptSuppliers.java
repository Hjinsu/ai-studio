package com.aistudio.production.media.product;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.aistudio.budget.ExchangeRateService;
import com.aistudio.production.contract.MediaEffectPort.ExecutionProof;
import com.aistudio.production.contract.MediaEffectPort.Payload;
import com.aistudio.production.contract.MediaEffectPort.ProviderResult;
import com.aistudio.production.contract.MediaProcessRunner.Scratch;
import com.aistudio.production.contract.MediaStageWork.Context;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionMediaSupplier;
import com.aistudio.production.contract.ProductionMediaSupplier.JobId;
import com.aistudio.production.contract.ProductionMediaSupplier.Output;
import com.aistudio.production.contract.ProductionMediaSupplier.Permit;
import com.aistudio.production.contract.ProductionMediaSupplier.Quote;
import com.aistudio.production.contract.ProductionMediaSupplier.RecoveryCharge;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionSpec.Reference;
import com.aistudio.production.contract.ProductionSpec.Shot;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.cost.EffectAttemptService;
import com.aistudio.production.cost.EffectAttemptService.DispatchPrice;
import com.aistudio.production.cost.EffectAttemptService.Observation;
import com.aistudio.production.media.provider.ApprovedSku;
import com.aistudio.production.media.provider.ApprovedSku.Unit;
import com.aistudio.production.media.provider.FalQueueSupplier;
import com.aistudio.production.media.provider.MediaSuppliers;
import com.aistudio.production.media.provider.ProviderInputs;

/** Adapts the existing paid suppliers to the v2-media-3 attempt and file contracts. */
final class RealAttemptSuppliers implements AttemptMediaWork.Providers {
    static final String NARRATION = "gemini-3.8-flash-tts";
    static final String VIDEO = "wan/v2.6/image-to-video/flash";
    static final String VISION_UNAPPROVED = "MEDIA_VISION_UNAPPROVED";
    private static final String FAL = "fal-";

    private final MediaSuppliers suppliers;
    private final ExchangeRateService rates;
    private final EffectAttemptService attempts;
    private final AttemptMedia media;
    private final StageSupport support;
    private final boolean dispatchEnabled;
    private OperationalVision vision;
    private CharacterReferences references;

    RealAttemptSuppliers withReferences(CharacterReferences library) {
        references = library;
        return this;
    }

    RealAttemptSuppliers(MediaSuppliers suppliers, ExchangeRateService rates, EffectAttemptService attempts,
            AttemptMedia media, StageSupport support, boolean dispatchEnabled) {
        this.suppliers = suppliers;
        this.rates = rates;
        this.attempts = attempts;
        this.media = media;
        this.support = support;
        this.dispatchEnabled = dispatchEnabled;
    }

    RealAttemptSuppliers withVision(OperationalVision approvedVision) {
        vision = approvedVision;
        return this;
    }

    OperationalVision vision() {
        return vision;
    }

    record Prepared(PlanningJson.Encoded input, ProductionMediaSupplier adapter, Quote quote, ApprovedSku sku) {
        DispatchPrice price() {
            var binding = adapter.binding();
            return new DispatchPrice(binding.mode().name(), binding.route(), quote.priceVersion());
        }

        ProductionMediaSupplier.Submission submit(long operationId) {
            return adapter.submit(new Permit(operationId, "v2-media-3:" + operationId, input.hash(), quote),
                    input.json());
        }
    }

    RealMediaProfile profile(Context context) {
        if (!PlanningJson.matches(context.profileJson(), context.profileHash())) {
            throw MediaFailure.blocked("MEDIA_PROFILE_INTEGRITY", "The frozen supplier profile differs");
        }
        return support.json().readValue(context.profileJson(), RealMediaProfile.class);
    }

    void requireVision(Context context) {
        if (profile(context).supplierMode() != RealMediaProfile.SupplierMode.REAL) {
            throw MediaFailure.blocked("MEDIA_SUPPLIER_MODE_MISMATCH", "Only a REAL request uses this supplier path");
        }
        if (vision == null || !vision.ready(context)) {
            throw MediaFailure.blocked(VISION_UNAPPROVED, "An approved operational Vision path is required before spending");
        }
        if (!dispatchEnabled || suppliers.mode() != RealMediaProfile.SupplierMode.REAL) {
            throw MediaFailure.blocked("MEDIA_REAL_DISPATCH_DISABLED", "Real media dispatch is disabled");
        }
    }

    Prepared prepareNarration(Context context, Script script) {
        var profile = profile(context);
        var sku = sku(profile, "gemini", NARRATION, Output.NARRATION);
        return prepare(RealItemInputs.narration(profile, sku, script).input(), sku, null);
    }

    BigDecimal imageKrw(Context context) {
        var profile = profile(context);
        var sku = sku(profile, "fal", profile.animation().imageModel(), Output.IMAGE);
        var bounds = sku.generationBounds();
        var price = bounds == null ? null : bounds.imageSizePrices().get("1280x720");
        if (price == null) {
            throw MediaFailure.blocked("MEDIA_PROVIDER_UNAPPROVED", "No verified Klein price for 1280x720");
        }
        return krw(sku.currency(), price);
    }

    Prepared prepareImage(Context context, Shot shot, List<Reference> files) {
        var profile = profile(context);
        var settings = profile.animation();
        var sku = sku(profile, "fal", settings.imageModel(), Output.IMAGE);
        var refs = new java.util.LinkedHashMap<String, byte[]>();
        if (ProviderInputs.KLEIN_EDIT.equals(sku.sku())) {
            if (files.isEmpty() || files.size() > 10) {
                throw MediaFailure.blocked("MEDIA_REFERENCE_REQUIRED", "Klein Edit needs approved references");
            }
            files.forEach(file -> refs.put(file.sha256(), references.read(file)));
        }
        var input = new ProviderInputs.KleinImage(ProviderInputs.SCHEMA, "fal", sku.sku(), sku.priceVersion(),
                shot.id(), settings.prompt(shot, true), 1280, 720, List.copyOf(refs.keySet()));
        return prepare(PlanningJson.encode(input), sku, refs::get);
    }

    Prepared prepareVideo(Context context, Shot shot, byte[] start, int seconds) {
        var sku = videoSku(context);
        String sha = FixtureCatalog.sha256(start);
        var settings = profile(context).animation();
        var input = settings == null ? RealItemInputs.attemptVideo(shot, sha, seconds, sku)
                : PlanningJson.encode(new ProviderInputs.LongCatVideo(ProviderInputs.SCHEMA, "fal", sku.sku(),
                        sku.priceVersion(), shot.id(), settings.prompt(shot, false), sha, seconds * 30, 30));
        return prepare(input, sku, hash -> sha.equals(hash) ? start : null);
    }

    private ApprovedSku videoSku(Context context) {
        var profile = profile(context);
        return sku(profile, "fal", profile.animation() == null ? VIDEO : profile.animation().videoModel(),
                Output.IMAGE_TO_VIDEO);
    }

    BigDecimal clipKrw(Context context, int seconds) {
        var sku = videoSku(context);
        if (profile(context).animation() != null) {
            var bounds = sku.generationBounds();
            var frames = bounds == null ? null : bounds.billedFrameBounds().get(seconds * 30);
            if (frames == null) {
                throw MediaFailure.blocked("MEDIA_PROVIDER_UNAPPROVED", "Missing verified frame billing limit");
            }
            return krw(sku.currency(), sku.price(Unit.SECOND).multiply(BigDecimal.valueOf(frames))
                    .divide(BigDecimal.valueOf(30), 6, java.math.RoundingMode.CEILING));
        }
        BigDecimal unit = sku.unitPrices().get(Unit.SECOND);
        if (unit == null || unit.signum() <= 0) {
            throw MediaFailure.blocked("MEDIA_PROVIDER_UNAPPROVED", "No approved Wan price per second");
        }
        return krw(sku.currency(), unit.multiply(BigDecimal.valueOf(seconds)).setScale(6, java.math.RoundingMode.CEILING));
    }

    BigDecimal krw(String currency, BigDecimal value) {
        try {
            return rates.productionMaximumKrw(currency, value);
        } catch (com.aistudio.shared.api.ApiException missing) {
            throw MediaFailure.blocked("MEDIA_EXCHANGE_RATE_MISSING", "No valid exchange rate for the supplier currency");
        }
    }

    private Prepared prepare(PlanningJson.Encoded input, ApprovedSku sku, FalQueueSupplier.StartFrames frames) {
        if (!dispatchEnabled || suppliers.mode() != RealMediaProfile.SupplierMode.REAL) {
            throw MediaFailure.blocked("MEDIA_REAL_DISPATCH_DISABLED", "Real media dispatch is disabled");
        }
        return new Prepared(input, suppliers.bind(input.json(), frames), suppliers.quote(input.json(), frames), sku);
    }

    private ApprovedSku sku(RealMediaProfile profile, String namespace, String name, Output output) {
        return suppliers.sku(namespace, name)
                .filter(sku -> profile.approvedSkus().contains(name) && sku.output() == output)
                .orElseThrow(() -> MediaFailure.blocked("MEDIA_PROVIDER_UNAPPROVED", "No approved SKU for " + name));
    }

    Observation narrate(AttemptMediaWork.Job job, Script script, String hash, Prepared prepared) {
        if (!(prepared.submit(job.operationId()) instanceof ProductionMediaSupplier.Completed completed)) {
            return new Observation.Unknown(null, "GEMINI_RESULT_UNCONFIRMED");
        }
        var result = completed.result();
        var proof = result.proof();
        List<Payload> bundle = List.of();
        if (!result.payloads().isEmpty()) {
            try {
                var source = result.payloads().getFirst();
                var shaped = new ArrayList<>(AttemptBundles.narration(bytes(source, Role.SOURCE_AUDIO), script, hash,
                        rights(prepared.sku())));
                shaped.set(0, source);
                bundle = List.copyOf(shaped);
            } catch (IOException | MediaFailure invalid) {
                // The synchronous response still proves what was billed even when the WAV cannot be used.
            }
        }
        return produced(proof, bundle);
    }

    Observation clip(AttemptMediaWork.Job job, Prepared prepared) {
        return prepared.submit(job.operationId()) instanceof ProductionMediaSupplier.Accepted accepted
                ? new Observation.Accepted(FAL + accepted.jobId().value(), "QUEUED")
                : new Observation.Unknown(null, "FAL_SUBMISSION_UNCONFIRMED");
    }

    Observation poll(Context context, long operationId) throws IOException {
        var owner = context.owner();
        var animation = profile(context).animation();
        boolean image = animation != null && attempts.isUsdImage(owner, operationId);
        var job = animation == null ? attempts.videoJob(owner, operationId) : attempts.falJob(owner, operationId, image);
        String external = job.providerRequestId();
        if (external == null || !external.startsWith(FAL)) {
            return new Observation.Unknown(null, "FAL_JOB_ID_UNKNOWN");
        }
        String frozen = media.supplierInput(context, job.itemId(), job.inputSha256());
        var binding = attempts.dispatchPrice(owner, operationId);
        if (frozen == null || binding == null || !(suppliers.bind(frozen, null) instanceof FalQueueSupplier adapter)
                || !binding.mode().equals(adapter.binding().mode().name())
                || !binding.route().equals(adapter.binding().route())) {
            return new Observation.Unknown(external, "FAL_ROUTE_UNPROVED");
        }
        var identity = support.json().readTree(frozen);
        String model = animation == null ? VIDEO : image ? animation.imageModel() : animation.videoModel();
        if (!model.equals(identity.path("sku").asString("")) ||
                !binding.priceVersion().equals(identity.path("priceVersion").asString(""))) {
            return new Observation.Unknown(external, "FAL_ROUTE_UNPROVED");
        }
        var id = new JobId("fal", external.substring(FAL.length()));
        var charge = new RecoveryCharge(model, binding.priceVersion(), job.reservation().currency(),
                job.reservation().maximum());
        var proof = attempts.proved(owner, operationId);
        if (proof == null) {
            return switch (adapter.poll(id).state()) {
                case PENDING -> new Observation.Accepted(external, "FAL_PENDING");
                case SUCCEEDED -> {
                    var billing = adapter.retrieve(id, charge, true).proof();
                    yield external.equals(billing.providerRequestId())
                            && EffectAttemptService.ownsBillingJob(billing.evidenceReference(), id.value())
                            ? produced(billing, null) : new Observation.Unknown(external, "FAL_PROOF_UNOWNED");
                }
                default -> new Observation.Unknown(external, "FAL_RESULT_UNCONFIRMED");
            };
        }
        if (!EffectAttemptService.ownsBillingJob(proof.proof(), id.value())) {
            return new Observation.Unknown(external, "FAL_PROOF_UNOWNED");
        }
        var result = adapter.filesWithCommittedCharge(id, charge, new ExecutionProof(external, external, proof.amount(),
                charge.currency(), proof.proof()));
        if (result.payloads().isEmpty()) {
            return produced(result.proof(), List.of());
        }
        var tools = MediaTools.open(support.runner(), new Scratch(owner.requestId(), job.itemId(), context.attemptNo()),
                context.cancelled());
        var source = result.payloads().getFirst();
        if (animation != null) {
            var sku = sku(profile(context), "fal", model, image ? Output.IMAGE : Output.IMAGE_TO_VIDEO);
            var metadata = Map.of("providerRequestId", external, "supplierInputSha256",
                    com.aistudio.content.command.CanonicalJson.sha256Hex(frozen));
            var files = image
                    ? AttemptBundles.animationImage(bytes(source, Role.SOURCE_IMAGE), metadata, rights(sku))
                    : AttemptBundles.animationClip(tools, bytes(source, Role.SOURCE_VIDEO), metadata, rights(sku),
                            identity.path("frames").asInt(), support.json());
            return produced(result.proof(), List.of(source, files.getLast()));
        }
        var input = support.json().readValue(frozen, ProviderInputs.Video.class);
        var sku = videoSku(context);
        var bundle = new ArrayList<>(AttemptBundles.copyClip(tools,
                bytes(source, Role.SOURCE_VIDEO), Map.of("providerRequestId", external,
                        "startFrameSha256", input.startFrameSha256(), "seconds", input.durationSeconds(),
                        "supplierInputSha256", PlanningJson.encode(input).hash()), rights(sku)));
        bundle.set(0, source);
        return produced(result.proof(), List.copyOf(bundle));
    }

    private static Observation.Produced produced(ExecutionProof proof, List<Payload> bundle) {
        return new Observation.Produced(proof.providerRequestId(), "SUPPLIER_PROVED", proof.amount(),
                PlanningJson.encode(Map.of("proof", proof.evidenceReference())).hash(), proof.evidenceReference(), bundle);
    }

    private static byte[] bytes(Payload source, Role role) throws IOException {
        if (source.role() != role || source.byteLimit() < 1 || source.byteLimit() > 64L * 1024 * 1024) {
            throw new IOException("Unexpected supplier payload");
        }
        try (var stream = source.content().open()) {
            byte[] bytes = stream.readNBytes((int) source.byteLimit() + 1);
            if (bytes.length != source.byteLimit()) {
                throw new IOException("Supplier payload length differs");
            }
            return bytes;
        }
    }

    private static FixtureCatalog.Rights rights(ApprovedSku sku) {
        var rights = sku.rights();
        return new FixtureCatalog.Rights(sku.endpoint(), sku.namespace(), rights.license(), rights.evidenceRef(),
                rights.verifiedBy(), rights.verifiedAt().toString(), true, true, false, rights.conditions());
    }

    @Override public String reviewer() { return "codex-visual-evidence-1"; }
    @Override public Observation narrate(AttemptMediaWork.Job job, Script script, String hash) {
        throw new IllegalStateException("A narration needs its quoted supplier binding");
    }
    @Override public Observation clip(AttemptMediaWork.Job job, Shot shot, byte[] start, int seconds, List<Reference> refs) {
        throw new IllegalStateException("A clip needs its quoted supplier binding");
    }
    @Override public Observation image(AttemptMediaWork.Job job, Shot shot, List<Reference> refs) {
        throw MediaFailure.blocked("MEDIA_REFERENCE_REQUIRED", "REAL scene images require the approved Nano route");
    }
    @Override public Observation review(long operationId, String subject, String sha) {
        throw MediaFailure.blocked(VISION_UNAPPROVED, "Operational Vision is unavailable");
    }
    @Override public Observation poll(long operationId) {
        return new Observation.Unknown(null, "SUPPLIER_RESULT_UNCONFIRMED");
    }
}
