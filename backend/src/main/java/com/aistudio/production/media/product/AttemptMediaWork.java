package com.aistudio.production.media.product;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.AttemptApprovals;
import com.aistudio.production.contract.AttemptStageWork;
import com.aistudio.production.contract.MediaStageWork.Context;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionPlanning.Segment;
import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.contract.ProductionSpec.Reference;
import com.aistudio.production.contract.ProductionSpec.Shot;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.cost.EffectAttemptService;
import com.aistudio.production.cost.EffectAttemptService.Adopted;
import com.aistudio.production.cost.EffectAttemptService.Call;
import com.aistudio.production.cost.EffectAttemptService.Kind;
import com.aistudio.production.cost.EffectAttemptService.Observation;
import com.aistudio.production.cost.EffectAttemptService.Result;
import com.aistudio.production.cost.EffectAttemptService.Review;
import com.aistudio.production.cost.EffectAttemptService.Status;
import com.aistudio.production.cost.EffectAttemptService.Target;
import com.aistudio.production.script.ScriptApprovalService;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;

/**
 * TTS and IMAGE of {@code v2-media-3}: approved script → whole-script narration → measured shot plan → per shot start
 * image, image review, clip, clip review → frozen render plan. Every paid call is one attempt of
 * {@link EffectAttemptService}; this class only decides which one is next from what is already recorded, so a restart
 * continues where the records end.
 */
public final class AttemptMediaWork implements AttemptStageWork {
    private static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();
    /** @param script the approved script body; @param specHash production revision the effects belong to */
    public record Plan(Script script, String scriptHash, ProductionSpec spec, String specHash, List<Reference> catalog,
            int bucketMarginFrames, boolean expertReviewed) {
        public Plan(Script script, String scriptHash, ProductionSpec spec, String specHash, List<Reference> catalog,
                int bucketMarginFrames) {
            this(script, scriptHash, spec, specHash, catalog, bucketMarginFrames, false);
        }
    }

    public interface Plans {
        Plan load(long requestId);
    }

    /** Maximum exposure per call in KRW. */
    public record Prices(BigDecimal narration, BigDecimal image, BigDecimal clipPerSecond, BigDecimal review) {}

    /** One permitted call. Its files are stored under the item. */
    public record Job(long operationId, long itemId, Context context) {}

    /**
     * One method is one supplier call. Each runs after the dispatch permission and outside every transaction. Narration,
     * images and clips answer with their files ({@link Observation.Produced}).
     */
    public interface Providers {
        String reviewer();

        Observation narrate(Job job, Script script, String scriptHash);

        Observation image(Job job, Shot shot, List<Reference> references);

        Observation clip(Job job, Shot shot, byte[] startImage, int seconds, List<Reference> references);

        /** The adopted answer is the result reference: PASS, REJECT or UNCERTAIN. */
        Observation review(long operationId, String subject, String resultSha256);

        /** Free status query of an operation that was already sent. */
        Observation poll(long operationId);
    }

    @FunctionalInterface
    private interface Send {
        Observation send(Job job);
    }

    /** How one attempt of an effect is requested; a supplier priced in its own currency answers per attempt. */
    private record Priced(String currency, BigDecimal maximum, Send send, EffectAttemptService.DispatchPrice price,
            String supplierInput) {
        Priced(String currency, BigDecimal maximum, Send send, EffectAttemptService.DispatchPrice price) {
            this(currency, maximum, send, price, null);
        }
    }

    @FunctionalInterface
    private interface Pricing {
        Priced price(Target target);
    }

    private static final String NARRATION = "tts:script";

    private final EffectAttemptService attempts;
    private final ScriptApprovalService scripts;
    private final Plans plans;
    private final Providers providers;
    private final Prices prices;
    private final AttemptApprovals approvals;
    private final AttemptMedia media;
    private final NanoBananaSceneImages nanoImages;
    private final RealAttemptSuppliers real;

    public AttemptMediaWork(EffectAttemptService attempts, ScriptApprovalService scripts, Plans plans,
            Providers providers, Prices prices, AttemptApprovals approvals, AttemptMedia media) {
        this(attempts, scripts, plans, providers, prices, approvals, media, null);
    }

    public AttemptMediaWork(EffectAttemptService attempts, ScriptApprovalService scripts, Plans plans,
            Providers providers, Prices prices, AttemptApprovals approvals, AttemptMedia media,
            NanoBananaSceneImages nanoImages) {
        this.nanoImages = nanoImages;
        this.attempts = attempts;
        this.scripts = scripts;
        this.plans = plans;
        this.providers = providers;
        this.real = providers instanceof RealAttemptSuppliers paid ? paid : null;
        this.prices = prices;
        this.approvals = approvals;
        this.media = media;
    }

    @Override
    public Outcome run(Context context) {
        StepOwner owner = context.owner();
        try {
            resume(context); // before anything can stop this run: what was sent is settled whatever changed since
            if (context.recoveryOnly()) { // cancelled: what was sent is settled, what was not is released, nothing starts
                attempts.open(owner).forEach(open -> attempts.closeSuperseded(owner, open.operationId()));
                throw new Stop(State.HOLD, "MEDIA_CANCELLED");
            }
            Plan plan = plans.load(owner.requestId());
            check(owner, plan);
            if (real != null) {
                real.requireVision(context);
                if (real.profile(context).animation() == null && referencesMissing(plan, nanoImages != null && nanoImages.textApproved())) {
                    throw new Stop(State.HOLD, "MEDIA_REFERENCE_REQUIRED");
                }
            }
            attempts.pointTo(owner, plan.specHash(), providers.reviewer());
            for (var open : attempts.open(owner)) {
                attempts.closeSuperseded(owner, open.operationId());
            }
            switch (context.stage()) {
                case TTS -> narrate(context, plan);
                case IMAGE -> shots(context, plan);
                default -> throw new IllegalArgumentException("Not a paid media stage: " + context.stage());
            }
            return new Outcome(State.DONE, null, null);
        } catch (Stop stop) {
            return new Outcome(stop.state, stop.code, stop.subject);
        } catch (com.aistudio.production.media.provider.ProviderBlocked blocked) {
            return new Outcome(State.HOLD, blocked.code(), null);
        } catch (MediaFailure failure) {
            if (failure.kind() == MediaFailure.Kind.RETRY) {
                throw failure; // a local fault: the step waits and continues from its records
            }
            org.slf4j.LoggerFactory.getLogger(AttemptMediaWork.class).warn("Production request {} {} held: {}",
                    owner.requestId(), context.stage(), failure.getMessage());
            return new Outcome(State.HOLD, failure.code(), null);
        }
    }

    /**
     * Finishes what an earlier run left open, by the operation's own id: a policy or input that changed meanwhile gives
     * the next effect another key, and the effect that was already sent must still be queried and settled (I-RV-02).
     */
    private void resume(Context context) {
        StepOwner owner = context.owner();
        for (var open : attempts.open(owner)) {
            if (!open.dispatched() && !open.settled()) {
                continue;
            }
            Result result = open.settled() ? new Result(Status.SETTLED, open.operationId(), null)
                    : query(context, open.operationId());
            finish(owner, result);
        }
    }

    private void finish(StepOwner owner, Result result) {
        switch (result.status()) {
            case WAITING -> throw new Stop(State.WAITING, "MEDIA_SUPPLIER_QUEUED");
            case RECOVERY_REQUIRED -> throw new Stop(State.UNKNOWN, "EFFECT_UNKNOWN");
            case PROOF_UNOWNED -> throw new Stop(State.UNKNOWN, EffectAttemptService.PROOF_UNOWNED);
            case REJECTED -> throw new Stop(State.HOLD, "EFFECT_REJECTED");
            case SETTLED -> attempts.apply(owner, result.operationId());
        }
    }

    /** Deterministic checks, repeated before every stage: nothing paid starts from an unapproved or changed input. */
    private void check(StepOwner owner, Plan plan) {
        try {
            scripts.requireApproved(owner.requestId(), plan.scriptHash());
        } catch (ApiException e) {
            throw new Stop(State.HOLD, "MEDIA_SCRIPT_NOT_APPROVED");
        }
        if (!PlanningJson.encode(plan.script()).hash().equals(plan.scriptHash())
                || !PlanningJson.encode(plan.spec()).hash().equals(plan.specHash())) {
            throw new Stop(State.HOLD, "MEDIA_INPUT_CHANGED");
        }
        ProductionSpec.Review review = plan.spec().review(plan.script(), plan.scriptHash(), plan.catalog(), plan.expertReviewed());
        if (review.decision() == ProductionSpec.Decision.BLOCK) {
            throw new Stop(State.HOLD, "MEDIA_SPEC_BLOCKED");
        }
        if (review.decision() == ProductionSpec.Decision.HOLD_HUMAN) {
            decided(owner, "MEDIA_SPEC_REVIEW_REQUIRED", "spec:" + plan.specHash());
        }
    }

    private void narrate(Context context, Plan plan) {
        BigDecimal after = BigDecimal.ZERO; // at least one short clip, its image and both reviews per shot
        for (int i = 0; i < plan.spec().shots().size(); i++) {
            after = after.add(shotCost(context, ShotTimeline.BUCKET_SHORT / ShotTimeline.FPS));
        }
        Pricing pricing = real == null ? null : target -> price(context, target,
                () -> real.prepareNarration(context, plan.script()), (job, p) -> real.narrate(job, plan.script(),
                        plan.scriptHash(), p));
        effect(context, plan, NARRATION, ttsInput(context, plan), prices.narration(), after, true,
                job -> providers.narrate(job, plan.script(), plan.scriptHash()), pricing);
        timeline(context, plan); // the measured plan must hold before any image is paid for
    }

    private void shots(Context context, Plan plan) {
        var animation = media.animation(context);
        Measured measured = animation == null ? timeline(context, plan)
                : new Measured(ShotTimeline.actions(plan.spec(), plan.specHash(), animation.bucketMarginFrames()),
                        List.of(), Map.of());
        BigDecimal after = BigDecimal.ZERO;
        for (var planned : measured.plan().shots()) {
            after = after.add(shotCost(context, planned.bucketSeconds()));
        }
        List<AttemptRender.Shot> rendered = new ArrayList<>();
        List<VisionQuality.Adopted> quality = new ArrayList<>();
        for (var planned : measured.plan().shots()) {
            Shot shot = plan.spec().shots().stream().filter(s -> s.id().equals(planned.id())).findFirst().orElseThrow();
            BigDecimal clipPrice = clipCost(context, planned.bucketSeconds());
            after = after.subtract(shotCost(context, planned.bucketSeconds()));
            List<Reference> references = ProductionSpec.referenceFiles(shot, plan.catalog());
            boolean nano = animation == null && nanoImages != null && (!references.isEmpty()
                    || (real != null && nanoImages.textApproved() && NanoBananaSceneImages.textOnly(shot, references)));
            String imageKey = "image:" + shot.id();
            BigDecimal afterImage = after.add(clipPrice).add(prices.review());
            var imageVision = new VisionTarget(VisionQuality.Kind.IMAGE, references, "", measured.plan().sha256(), quality,
                    shot, null);
            String imageInput = ProductionSpec.imageInput(shot, plan.catalog());
            if (animation != null) {
                imageInput = CanonicalJson.sha256(Map.of("profile", context.profileHash(), "shot", imageInput));
            }
            Adopted image = !nano
                    ? reviewed(context, plan, imageKey, imageInput,
                            prices.image(), afterImage, job -> providers.image(job, shot, references), result -> { },
                            real != null && animation != null ? target -> price(context, target,
                                    () -> real.prepareImage(context, shot, references), real::clip) : null, imageVision)
                    : reviewed(context, plan, imageKey, nanoImages.identity(shot, references).hash(),
                            nanoImages.maximumKrw(), afterImage, null, result -> { },
                            target -> sceneImage(context, target, shot, references), imageVision);
            // an adopted scene image is reused only after its stored file passes verification, before the clip is priced
            String startHash = !nano && animation == null ? image.resultSha256()
                    : FixtureCatalog.sha256(media.read(context, ProductionStage.IMAGE, image, Role.NORMALIZED_IMAGE));
            Pricing clipPricing = real == null ? null : target -> price(context, target,
                    () -> real.prepareVideo(context, shot, media.read(context, ProductionStage.IMAGE, image,
                            Role.NORMALIZED_IMAGE), planned.bucketSeconds()), real::clip);
            String clipInput = ProductionSpec.videoInput(shot, startHash, planned.bucketSeconds(), plan.catalog());
            if (animation != null) {
                clipInput = CanonicalJson.sha256(Map.of("profile", context.profileHash(), "shot", clipInput));
            }
            Adopted clip = reviewed(context, plan, "video:" + shot.id(), clipInput,
                    clipPrice, after,
                    job -> providers.clip(job, shot, media.read(context, ProductionStage.IMAGE, image,
                            Role.NORMALIZED_IMAGE), planned.bucketSeconds(), references),
                    result -> ShotTimeline.requireClip(planned, media.frames(context, result), 0), clipPricing,
                    new VisionTarget(VisionQuality.Kind.VIDEO, references, media.stored(context, ProductionStage.IMAGE,
                            image.target(), Role.NORMALIZED_IMAGE).identity().sha256(), measured.plan().sha256(), quality,
                            shot, image));
            rendered.add(new AttemptRender.Shot(planned.id(), planned.sceneId(), planned.startFrame(), planned.frames(),
                    planned.overlapBefore(), planned.overlapAfter(), planned.need(), image.target(),
                    media.stored(context, ProductionStage.IMAGE, image.target(), Role.NORMALIZED_IMAGE).identity().sha256(),
                    clip.target(),
                    media.stored(context, ProductionStage.IMAGE, clip.target(), Role.NORMALIZED_VIDEO).identity().sha256()));
        }
        if (animation != null) {
            if (!media.freezeLocal(context, new AttemptRender.Plan(2, plan.scriptHash(), plan.specHash(),
                    measured.plan().sha256(), measured.plan().frames(), "", "", List.of(), Map.of(),
                    List.copyOf(rendered), quality.isEmpty() ? null : List.copyOf(quality)))) {
                throw new Stop(State.HOLD, "MEDIA_INPUT_CHANGED");
            }
            return;
        }
        var narration = attempts.adopted(context.owner().requestId(), NARRATION);
        if (!media.freezeLocal(context, new AttemptRender.Plan(1, plan.scriptHash(), plan.specHash(),
                measured.plan().sha256(), measured.plan().frames(), narration.target(), media.stored(context,
                        ProductionStage.TTS, narration.target(), Role.PCM_AUDIO).identity().sha256(),
                measured.silences(), measured.segmentsMs(), List.copyOf(rendered),
                quality.isEmpty() ? null : List.copyOf(quality)))) {
            throw new Stop(State.HOLD, "MEDIA_INPUT_CHANGED");
        }
    }

    private Priced price(Context context, Target target, java.util.function.Supplier<RealAttemptSuppliers.Prepared> prepare,
            java.util.function.BiFunction<Job, RealAttemptSuppliers.Prepared, Observation> send) {
        var reserved = attempts.reserved(context.owner(), target);
        if (reserved != null) {
            return new Priced(reserved.currency(), reserved.maximum(), job -> {
                throw new IllegalStateException("A sent or closed attempt is never sent again");
            }, null);
        }
        real.requireVision(context);
        var prepared = prepare.get();
        return new Priced(prepared.quote().currency(), prepared.quote().maximumAmount(),
                job -> {
                    real.requireVision(context);
                    return send.apply(job, prepared);
                }, prepared.price(), prepared.input().json());
    }

    /**
     * A scene image attempt that has been sent or closed is repeated at its own reservation, without a quote: a price
     * renewal or an expired quote does not stop its adopted result. Only an attempt that may still send is quoted now,
     * with the current price, rights, credentials, reference files and exchange rate.
     */
    private Priced sceneImage(Context context, Target target, Shot shot, List<Reference> references) {
        var reserved = attempts.reserved(context.owner(), target);
        if (reserved != null) {
            return new Priced(reserved.currency(), reserved.maximum(), job -> {
                throw new IllegalStateException("A sent or closed attempt is never sent again");
            }, null);
        }
        if (real != null) {
            real.requireVision(context);
        }
        var prepared = nanoImages.prepare(shot, references);
        return new Priced(prepared.quote().currency(), prepared.quote().maximumAmount(),
                job -> {
                    if (real != null) {
                        real.requireVision(context);
                    }
                    return prepared.send(job.operationId());
                }, prepared.price());
    }

    /**
     * The REAL pre-check before any spend: a character shot needs its approved references ({@code referenceFiles}
     * refuses a missing one); a shot without a character is drawn from text only while that Nano route is approved.
     */
    static boolean referencesMissing(Plan plan, boolean textApproved) {
        return plan.spec().shots().stream().anyMatch(shot -> ProductionSpec.referenceFiles(shot, plan.catalog()).isEmpty()
                && !(textApproved && NanoBananaSceneImages.textOnly(shot, List.of())));
    }

    private record VisionTarget(VisionQuality.Kind kind, List<Reference> references, String predecessorSha256,
            String contextSha256, List<VisionQuality.Adopted> evidence, Shot shot, Adopted startImage) {}

    /** Generates, reviews and, after a rejection, generates again within the approved limit. */
    private Adopted reviewed(Context context, Plan plan, String key, String input, BigDecimal maximum, BigDecimal after,
            Send send, java.util.function.Consumer<Adopted> technical, Pricing pricing, VisionTarget vision) {
        StepOwner owner = context.owner();
        while (true) {
            Adopted result = effect(context, plan, key, input, maximum, after.add(prices.review()), true, send, pricing);
            technical.accept(result);
            Target target = attempts.current(owner, key);
            long policy = attempts.policyGeneration();
            if (real != null) {
                var evidence = operationalEvidence(context, plan, key, result, vision, policy);
                Integer score = evidence.operational().qualityScore();
                Review verdict = attempts.recordScoredVision(owner, result.operationId(), policy, evidence.verdict(),
                        evidence.sha256(), score, PlanningJson.encode(evidence).json());
                if (verdict == null) {
                    continue;
                }
                if (verdict == Review.UNCERTAIN) {
                    decided(owner, "MEDIA_REVIEW_UNCERTAIN", "vision:" + evidence.sha256());
                }
                if (verdict != Review.REJECT && (verdict != Review.PASS || score == null || score >= 80)) {
                    return useCandidate(vision, result, policy, evidence);
                }
                try {
                    attempts.authorize(owner, Kind.QUALITY_RETRY, target, null, null, maximum, after);
                } catch (ApiException limit) {
                    if (limit.errorCode() != ErrorCode.POLICY_VIOLATION
                            && limit.errorCode() != ErrorCode.BUDGET_EXCEEDED) {
                        if (limit.errorCode() == ErrorCode.PREREQUISITE_NOT_MET) {
                            throw new Stop(State.HOLD, "MEDIA_RETRY_SUPERSEDED");
                        }
                        throw limit;
                    }
                    var selected = attempts.bestScored(owner, target, input);
                    if (selected == null) {
                        var expert = evidence.operational().input().expertPrompts();
                        boolean v8 = expert != null && com.aistudio.production.content.ExpertPrompts.scoredV8(expert.version());
                        throw new Stop(v8 ? State.FAILED : State.HOLD, limit.errorCode() == ErrorCode.BUDGET_EXCEEDED
                                ? "MEDIA_BUDGET_EXCEEDED" : "MEDIA_QUALITY_LIMIT");
                    }
                    technical.accept(selected.result());
                    var selectedEvidence = JSON.readValue(selected.evidence(), VisionQuality.Evidence.class);
                    if (selectedEvidence.verdict() != Review.PASS) {
                        throw new Stop(State.HOLD, "MEDIA_RETRY_SUPERSEDED");
                    }
                    return useCandidate(vision, selected.result(), policy, selectedEvidence);
                }
                continue;
            }
            String subject = "review:" + key + "." + target.generation() + "." + target.retry() + ".p" + policy;
            VisionQuality.Evidence evidence = providers instanceof FakeAttemptSuppliers
                    ? fixtureEvidence(context, plan, key, result, vision) : null;
            Adopted review = effect(context, plan, subject, EffectAttemptService.reviewInput(result.resultSha256(),
                    plan.specHash(), providers.reviewer()), prices.review(), after, false,
                    job -> evidence == null ? providers.review(job.operationId(), key, result.resultSha256())
                            : ((FakeAttemptSuppliers) providers).review(job.operationId(), evidence));
            boolean bound = evidence != null && evidence.sha256().equals(review.resultSha256())
                    && evidence.verdict().name().equals(review.resultRef());
            if (evidence != null && !bound && !CanonicalJson.sha256(Map.of("subject", key,
                    "result", result.resultSha256())).equals(review.resultSha256())) {
                throw new Stop(State.HOLD, "MEDIA_REVIEW_UNCERTAIN", "operation:" + result.operationId() + ".p" + policy);
            }
            Review verdict = attempts.recordVerdict(owner, result.operationId(), review.operationId());
            if (verdict == null) {
                continue; // the policy changed while the review ran; the result is reviewed under the current one
            }
            if (verdict == Review.UNCERTAIN) {
                decided(owner, "MEDIA_REVIEW_UNCERTAIN", "operation:" + result.operationId() + ".p" + policy);
            }
            if (verdict == Review.PASS || verdict == Review.UNCERTAIN) {
                if (bound) {
                    vision.evidence().add(new VisionQuality.Adopted(result.operationId(), review.operationId(), policy,
                            evidence));
                }
                return result;
            }
            authorize(owner, Kind.QUALITY_RETRY, target, null, maximum, after.add(prices.review()), "MEDIA_QUALITY_LIMIT");
        }
    }

    private static Adopted useCandidate(VisionTarget target, Adopted selected, long policy, VisionQuality.Evidence evidence) {
        target.evidence().add(new VisionQuality.Adopted(selected.operationId(), null, policy, evidence));
        return selected;
    }

    private VisionQuality.Evidence fixtureEvidence(Context context, Plan plan, String key, Adopted result,
            VisionTarget vision) {
        var input = visionInput(context, plan, key, result, vision);
        Role role = vision.kind() == VisionQuality.Kind.IMAGE ? Role.NORMALIZED_IMAGE : Role.NORMALIZED_VIDEO;
        return VisionQuality.fixture(input, media.read(context, ProductionStage.IMAGE, result, role),
                vision.shot().action() != null);
    }

    private VisionQuality.Evidence operationalEvidence(Context context, Plan plan, String key, Adopted result,
            VisionTarget vision, long policy) {
        var input = visionInput(context, plan, key, result, vision);
        try {
            var reviewed = real.vision().shot(context, input, vision.shot(), result, vision.startImage(), policy);
            if (reviewed == null) {
                throw new Stop(State.HOLD, com.aistudio.production.localworker.VisionTasks.PENDING);
            }
            return new VisionQuality.Evidence(VisionQuality.SCHEMA, reviewed.input().model(), input,
                    Review.valueOf(reviewed.result().verdict()), reviewed.result().reason(),
                    reviewed.input().notEvaluated(), reviewed);
        } catch (java.io.IOException e) {
            throw MediaFailure.retry("MEDIA_VISION_INPUT_INVALID", "Could not stage approved Vision attachments", e);
        }
    }

    private VisionQuality.Input visionInput(Context context, Plan plan, String key, Adopted result,
            VisionTarget vision) {
        Role role = vision.kind() == VisionQuality.Kind.IMAGE ? Role.NORMALIZED_IMAGE : Role.NORMALIZED_VIDEO;
        var stored = media.stored(context, ProductionStage.IMAGE, result.target(), role);
        return new VisionQuality.Input(vision.kind(), key, stored.identity().sha256(), plan.scriptHash(),
                plan.specHash(), vision.references(), vision.predecessorSha256(), vision.contextSha256());
    }

    /** One logical effect until its current attempt has an adopted result. Unknown outcomes are only ever queried. */
    private Adopted effect(Context context, Plan plan, String key, String input, BigDecimal maximum, BigDecimal after,
            boolean files, Send send) {
        return effect(context, plan, key, input, maximum, after, files, send, null);
    }

    private Adopted effect(Context context, Plan plan, String key, String input, BigDecimal maximum, BigDecimal after,
            boolean files, Send send, Pricing pricing) {
        StepOwner owner = context.owner();
        while (true) {
            Target target = attempts.current(owner, key);
            Priced priced = pricing == null ? new Priced("KRW", maximum, send, null) : pricing.price(target);
            Long item = files ? media.item(context, target, input, priced.supplierInput()) : null;
            if (item != null && priced.supplierInput() != null
                    && !priced.supplierInput().equals(media.supplierInput(context, item, input))) {
                throw new Stop(State.HOLD, "MEDIA_INPUT_CHANGED");
            }
            Result result = attempts.execute(owner, new Call(target, input, plan.specHash(), priced.currency(),
                            priced.maximum(), after, item, priced.price()),
                    id -> priced.send().send(new Job(id, item == null ? 0 : item, context)));
            if (result.status() == Status.RECOVERY_REQUIRED && result.operationId() != null) {
                result = query(context, result.operationId());
            }
            finish(owner, result);
            boolean lost = attempts.lost(owner, result.operationId());
            if (result.outcome() == ProductionCostPort.Outcome.RESULT_ADOPTED && !lost) {
                return attempts.adopted(owner, result.operationId());
            }
            if (lost || result.outcome() == ProductionCostPort.Outcome.EXECUTED_FAILED) {
                // charged or possibly charged: only a person may pay for it again
                String code = lost ? "MEDIA_RESULT_UNRECOVERABLE" : "MEDIA_EXECUTED_FAILED";
                long approval = decided(owner, code, "operation:" + result.operationId());
                authorize(owner, Kind.RECOVERY_RETRY, target, "hold-decision:" + approval,
                        retryMaximum(maximum, priced), after, code);
                continue;
            }
            authorize(owner, Kind.UNEXECUTED_RETRY, target, null, retryMaximum(maximum, priced), after,
                    "MEDIA_UNEXECUTED_LIMIT");
        }
    }

    /** Proved files first (no call), then the free status query; never a second send. */
    private Result query(Context context, long operationId) {
        StepOwner owner = context.owner();
        if (!attempts.dispatched(owner, operationId)) {
            return new Result(Status.RECOVERY_REQUIRED, operationId, null); // reserved only: nothing to ask for
        }
        boolean proved = attempts.produced(owner, operationId);
        if (nanoImages != null && attempts.isUsdImage(owner, operationId)
                && (real == null || real.profile(context).animation() == null)) {
            return queryImage(owner, operationId, proved);
        }
        if (proved) {
            Result stored = attempts.recoverFiles(owner, operationId, null);
            if (stored.status() != Status.RECOVERY_REQUIRED) {
                return stored;
            }
        }
        Observation observation;
        try {
            observation = real != null && context.stage() == ProductionStage.IMAGE
                    ? real.poll(context, operationId) : providers.poll(operationId);
        } catch (RuntimeException | java.io.IOException e) {
            observation = null;
        }
        if (proved && !(observation instanceof Observation.Produced)) {
            return new Result(Status.RECOVERY_REQUIRED, operationId, null); // executed for certain; only its files are due
        }
        return attempts.observe(owner, operationId, observation == null ? new Observation.Unknown(null, "POLL_FAILED")
                : observation);
    }

    /**
     * A scene image: its charge is committed in its own transaction before any file is read, and a committed charge is
     * never asked for again. Only the files of that job are read afterwards; the deadline fixed with it stays.
     */
    private Result queryImage(StepOwner owner, long operationId, boolean proved) {
        if (proved) {
            boolean owned;
            try {
                owned = nanoImages.ownsProof(owner, operationId);
            } catch (RuntimeException e) {
                return new Result(Status.RECOVERY_REQUIRED, operationId, null);
            }
            if (!owned) { // checked before local files, the deadline or a cancel can settle on it
                return attempts.unowned(owner, operationId);
            }
            Result stored = attempts.recoverFiles(owner, operationId, null);
            if (stored.status() != Status.RECOVERY_REQUIRED) {
                return stored;
            }
            Observation files;
            try {
                files = nanoImages.files(owner, operationId);
            } catch (RuntimeException e) {
                return new Result(Status.RECOVERY_REQUIRED, operationId, null); // the proof stays; read again later
            }
            return files == null ? new Result(Status.RECOVERY_REQUIRED, operationId, null)
                    : attempts.observe(owner, operationId, files);
        }
        Observation charge;
        try {
            charge = nanoImages.charge(owner, operationId);
        } catch (RuntimeException e) {
            charge = null;
        }
        // no stored proof: committed here, in its own transaction, before any file is read
        Result committed = attempts.observe(owner, operationId, charge == null
                ? new Observation.Unknown(null, "POLL_FAILED") : charge);
        if (committed.status() != Status.RECOVERY_REQUIRED || !attempts.produced(owner, operationId)) {
            return committed;
        }
        Observation files;
        try {
            files = nanoImages.files(owner, operationId);
        } catch (RuntimeException e) {
            return new Result(Status.RECOVERY_REQUIRED, operationId, null);
        }
        return files == null ? new Result(Status.RECOVERY_REQUIRED, operationId, null)
                : attempts.observe(owner, operationId, files);
    }

    /** @return the person's approval of exactly this subject; holds the step until there is one */
    private long decided(StepOwner owner, String code, String subject) {
        Long approval = approvals.approval(owner.requestId(), code, subject);
        if (approval == null) {
            throw new Stop(State.HOLD, code, subject);
        }
        return approval;
    }

    private void authorize(StepOwner owner, Kind kind, Target from, String basis, BigDecimal maximum, BigDecimal after,
            String limit) {
        try {
            attempts.authorize(owner, kind, from, basis, null, maximum, after);
        } catch (ApiException e) {
            if (e.errorCode() == ErrorCode.POLICY_VIOLATION) {
                throw new Stop(State.HOLD, limit);
            }
            if (e.errorCode() == ErrorCode.BUDGET_EXCEEDED) {
                throw new Stop(State.HOLD, "MEDIA_BUDGET_EXCEEDED");
            }
            if (e.errorCode() == ErrorCode.PREREQUISITE_NOT_MET) {
                throw new Stop(State.HOLD, "MEDIA_RETRY_SUPERSEDED");
            }
            throw e;
        }
    }

    /** @param silences planned pauses as positions in the stored PCM; @param segmentsMs output range of each segment */
    private record Measured(ShotTimeline.Plan plan, List<AttemptRender.Silence> silences, Map<String, int[]> segmentsMs) {}

    /** Recomputed from the adopted narration each time; same input, same plan. */
    private Measured timeline(Context context, Plan plan) {
        Adopted narration = attempts.adopted(context.owner().requestId(), NARRATION);
        if (narration == null || !narration.inputSha256().equals(ttsInput(context, plan))) {
            throw new Stop(State.HOLD, "MEDIA_NARRATION_MISSING");
        }
        Wav wav = Wav.parse(media.read(context, ProductionStage.TTS, narration, Role.PCM_AUDIO));
        short[] pcm = wav.mono();
        String pcmHash = pcmHash(pcm);
        var parts = plan.script().segments().stream()
                .map((Segment s) -> Map.entry(s.id(), s.narration())).toList();
        MeasuredAlignment alignment = MeasuredAlignment.build(pcm, wav.sampleRate(), pcmHash, plan.scriptHash(), parts);
        var scenes = plan.spec().scenes().stream().map(scene -> new ShotTimeline.Scene(scene.id(), scene.segmentIds(),
                scene.shots().stream().map(shot -> new ShotTimeline.Shot(shot.id(), shot.segmentIds(),
                        shot.transitionFrames(), musts(plan.spec(), shot))).toList())).toList();
        var pauses = plan.spec().pauses().stream().map(p -> new ShotTimeline.Pause(p.afterSegmentId(), p.ms())).toList();
        var timeline = ShotTimeline.plan(alignment, scenes, pauses, new ShotTimeline.Inputs(plan.specHash(), ttsInput(context, plan),
                pcmHash, PlanningJson.encode(alignment).hash(), plan.bucketMarginFrames()));
        Map<String, Integer> planned = new LinkedHashMap<>();
        plan.spec().pauses().forEach(pause -> planned.put(pause.afterSegmentId(), pause.ms()));
        List<AttemptRender.Silence> silences = new ArrayList<>();
        Map<String, int[]> ranges = new LinkedHashMap<>();
        long offset = 0;
        for (var segment : alignment.segments()) {
            long start = segment.startSample() + offset;
            if (planned.containsKey(segment.segmentId())) {
                long samples = ((long) planned.get(segment.segmentId()) * wav.sampleRate() + 500) / 1000;
                silences.add(new AttemptRender.Silence(segment.endSample(), samples));
                offset += samples;
            }
            ranges.put(segment.segmentId(), new int[] {ms(start, wav.sampleRate()),
                    ms(segment.endSample() + offset, wav.sampleRate())});
        }
        return new Measured(timeline, List.copyOf(silences), ranges);
    }

    private static int ms(long sample, int rate) {
        return Math.toIntExact(sample * 1000 / rate);
    }

    static Set<String> musts(ProductionSpec spec, Shot shot) {
        Set<String> musts = new java.util.HashSet<>();
        shot.characters().forEach(c -> {
            musts.add("character:" + c.characterId());
            if (c.action() != null && !c.action().isBlank()) {
                musts.add("action:" + c.characterId() + ":" + c.action().strip()); // I-RV-04
            }
        });
        if (spec.thumbnail() != null && shot.id().equals(spec.thumbnail().shotId())) {
            musts.add("thumbnail");
        }
        return musts;
    }

    private BigDecimal clipCost(Context context, int seconds) {
        return real == null ? prices.clipPerSecond().multiply(BigDecimal.valueOf(seconds)) : real.clipKrw(context, seconds);
    }

    private BigDecimal retryMaximum(BigDecimal maximum, Priced price) {
        return real == null ? maximum : real.krw(price.currency(), price.maximum());
    }

    private BigDecimal shotCost(Context context, int seconds) {
        BigDecimal image = real != null && real.profile(context).animation() != null ? real.imageKrw(context)
                : nanoImages == null ? prices.image() : prices.image().max(nanoImages.maximumKrw());
        return image.add(clipCost(context, seconds))
                .add(prices.review().multiply(BigDecimal.TWO));
    }

    private String ttsInput(Context context, Plan plan) {
        if (real != null) {
            return CanonicalJson.sha256(Map.of("kind", "tts", "script", plan.scriptHash(), "profile", context.profileHash()));
        }
        return CanonicalJson.sha256(Map.of("kind", "tts", "script", plan.scriptHash()));
    }

    /** SHA-256 of the little-endian samples. */
    public static String pcmHash(short[] pcm) {
        var bytes = java.nio.ByteBuffer.allocate(pcm.length * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        bytes.asShortBuffer().put(pcm);
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes.array()));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }


    private static final class Stop extends RuntimeException {
        private final State state;
        private final String code;
        private final String subject;

        private Stop(State state, String code) {
            this(state, code, null);
        }

        private Stop(State state, String code, String subject) {
            super(code, null, false, false);
            this.state = state;
            this.code = code;
            this.subject = subject;
        }
    }
}
