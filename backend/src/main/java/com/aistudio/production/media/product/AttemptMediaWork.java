package com.aistudio.production.media.product;

import java.math.BigDecimal;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.AttemptStageWork;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionPlanning.Segment;
import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.contract.ProductionSpec.Reference;
import com.aistudio.production.contract.ProductionSpec.Shot;
import com.aistudio.production.contract.MediaStageWork.Context;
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
 * image, image review, clip, clip review. Every paid call is one attempt of {@link EffectAttemptService}; this class only
 * decides which one is next from what is already recorded, so a restart continues where the records end.
 */
public final class AttemptMediaWork implements AttemptStageWork {
    /** @param script the approved script body; @param specHash production revision the effects belong to */
    public record Plan(Script script, String scriptHash, ProductionSpec spec, String specHash, List<Reference> catalog,
            int bucketMarginFrames) {}

    public interface Plans {
        Plan load(long requestId);
    }

    /** Maximum exposure per call in KRW. */
    public record Prices(BigDecimal narration, BigDecimal image, BigDecimal clipPerSecond, BigDecimal review) {}

    /** One method is one supplier call. Each runs after the dispatch permission and outside every transaction. */
    public interface Providers {
        String reviewer();

        Observation narrate(long operationId, Script script);

        Observation image(long operationId, Shot shot, List<String> referenceSha256);

        Observation clip(long operationId, Shot shot, String imageSha256, int seconds);

        /** The adopted answer is the result reference: PASS, REJECT or UNCERTAIN. */
        Observation review(long operationId, String subject, String resultSha256);

        /** Free status query of an operation that was already sent. */
        Observation poll(long operationId);

        /** Stored narration, mono 16 bit. */
        short[] pcm(String resultSha256);

        int sampleRate();

        /** Decoded frames of a stored clip. */
        int clipFrames(String resultSha256);
    }

    private static final String NARRATION = "tts:script";

    private final EffectAttemptService attempts;
    private final ScriptApprovalService scripts;
    private final Plans plans;
    private final Providers providers;
    private final Prices prices;

    public AttemptMediaWork(EffectAttemptService attempts, ScriptApprovalService scripts, Plans plans,
            Providers providers, Prices prices) {
        this.attempts = attempts;
        this.scripts = scripts;
        this.plans = plans;
        this.providers = providers;
        this.prices = prices;
    }

    @Override
    public Outcome run(Context context) {
        StepOwner owner = context.owner();
        try {
            resume(owner); // before anything can stop this run: what was sent is settled whatever changed since
            Plan plan = plans.load(owner.requestId());
            check(owner, plan);
            attempts.pointTo(owner, plan.specHash(), providers.reviewer());
            for (var open : attempts.open(owner)) {
                attempts.closeSuperseded(owner, open.operationId());
            }
            switch (context.stage()) {
                case TTS -> narrate(owner, plan);
                case IMAGE -> shots(owner, plan);
                default -> throw new IllegalArgumentException("Not a paid media stage: " + context.stage());
            }
            return new Outcome(State.DONE, null, null);
        } catch (Stop stop) {
            return new Outcome(stop.state, stop.code, null);
        } catch (MediaFailure held) {
            return new Outcome(State.HOLD, held.code(), null);
        }
    }

    /**
     * Finishes what an earlier run left open, by the operation's own id: a policy or input that changed meanwhile gives
     * the next effect another key, and the effect that was already sent must still be queried and settled (I-RV-02).
     */
    private void resume(StepOwner owner) {
        for (var open : attempts.open(owner)) {
            if (!open.dispatched() && !open.settled()) {
                continue;
            }
            Result result = open.settled() ? new Result(Status.SETTLED, open.operationId(), null)
                    : query(owner, open.operationId());
            finish(owner, result);
        }
    }

    private void finish(StepOwner owner, Result result) {
        switch (result.status()) {
            case WAITING -> throw new Stop(State.WAITING, "MEDIA_SUPPLIER_QUEUED");
            case RECOVERY_REQUIRED -> throw new Stop(State.UNKNOWN, "EFFECT_UNKNOWN");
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
        ProductionSpec.Review review = plan.spec().review(plan.script(), plan.scriptHash(), plan.catalog());
        if (review.decision() != ProductionSpec.Decision.PASS) {
            throw new Stop(State.HOLD, review.decision() == ProductionSpec.Decision.BLOCK ? "MEDIA_SPEC_BLOCKED"
                    : "MEDIA_SPEC_REVIEW_REQUIRED");
        }
    }

    private void narrate(StepOwner owner, Plan plan) {
        BigDecimal after = BigDecimal.ZERO; // at least one short clip, its image and both reviews per shot
        for (int i = 0; i < plan.spec().shots().size(); i++) {
            after = after.add(shotCost(ShotTimeline.BUCKET_SHORT / ShotTimeline.FPS));
        }
        effect(owner, plan, NARRATION, ttsInput(plan), prices.narration(), after,
                id -> providers.narrate(id, plan.script()));
        timeline(owner, plan); // the measured plan must hold before any image is paid for
    }

    private void shots(StepOwner owner, Plan plan) {
        ShotTimeline.Plan timeline = timeline(owner, plan);
        BigDecimal after = BigDecimal.ZERO;
        for (var planned : timeline.shots()) {
            after = after.add(shotCost(planned.bucketSeconds()));
        }
        for (var planned : timeline.shots()) {
            Shot shot = plan.spec().shots().stream().filter(s -> s.id().equals(planned.id())).findFirst().orElseThrow();
            BigDecimal clip = prices.clipPerSecond().multiply(BigDecimal.valueOf(planned.bucketSeconds()));
            after = after.subtract(shotCost(planned.bucketSeconds()));
            BigDecimal clipAndReview = after.add(clip).add(prices.review());
            String image = reviewed(owner, plan, "image:" + shot.id(), ProductionSpec.imageInput(shot, plan.catalog()),
                    prices.image(), clipAndReview,
                    id -> providers.image(id, shot, ProductionSpec.references(shot, plan.catalog()))).resultSha256();
            reviewed(owner, plan, "video:" + shot.id(),
                    ProductionSpec.videoInput(shot, image, planned.bucketSeconds()), clip, after,
                    id -> providers.clip(id, shot, image, planned.bucketSeconds()), sha -> ShotTimeline.requireClip(planned,
                            providers.clipFrames(sha), 0));
        }
    }

    private Adopted reviewed(StepOwner owner, Plan plan, String key, String input, BigDecimal maximum, BigDecimal after,
            EffectAttemptService.Sender sender) {
        return reviewed(owner, plan, key, input, maximum, after, sender, sha -> { });
    }

    /** Generates, reviews and, after a rejection, generates again within the approved limit. */
    private Adopted reviewed(StepOwner owner, Plan plan, String key, String input, BigDecimal maximum, BigDecimal after,
            EffectAttemptService.Sender sender, java.util.function.Consumer<String> technical) {
        while (true) {
            Adopted result = effect(owner, plan, key, input, maximum, after.add(prices.review()), sender);
            technical.accept(result.resultSha256());
            Target target = attempts.current(owner, key);
            String subject = "review:" + key + "." + target.generation() + "." + target.retry() + ".p"
                    + attempts.policyGeneration();
            Adopted review = effect(owner, plan, subject, EffectAttemptService.reviewInput(result.resultSha256(),
                    plan.specHash(), providers.reviewer()), prices.review(), after,
                    id -> providers.review(id, key, result.resultSha256()));
            Review verdict = attempts.recordVerdict(owner, result.operationId(), review.operationId());
            if (verdict == null) {
                continue; // the policy changed while the review ran; the result is reviewed under the current one
            }
            if (verdict == Review.PASS) {
                return result;
            }
            if (verdict == Review.UNCERTAIN) {
                throw new Stop(State.HOLD, "MEDIA_REVIEW_UNCERTAIN");
            }
            authorize(owner, Kind.QUALITY_RETRY, target, maximum, after.add(prices.review()), "MEDIA_QUALITY_LIMIT");
        }
    }

    /** One logical effect until its current attempt has an adopted result. Unknown outcomes are only ever queried. */
    private Adopted effect(StepOwner owner, Plan plan, String key, String input, BigDecimal maximum, BigDecimal after,
            EffectAttemptService.Sender sender) {
        while (true) {
            Target target = attempts.current(owner, key);
            Result result = attempts.execute(owner, new Call(target, input, plan.specHash(), "KRW", maximum, after), sender);
            if (result.status() == Status.RECOVERY_REQUIRED && result.operationId() != null) {
                result = query(owner, result.operationId());
            }
            finish(owner, result);
            if (result.outcome() == ProductionCostPort.Outcome.RESULT_ADOPTED) {
                return attempts.adopted(owner, result.operationId());
            }
            if (result.outcome() == ProductionCostPort.Outcome.EXECUTED_FAILED) {
                throw new Stop(State.HOLD, "MEDIA_EXECUTED_FAILED"); // charged or possibly charged: a person decides
            }
            authorize(owner, Kind.UNEXECUTED_RETRY, target, maximum, after, "MEDIA_UNEXECUTED_LIMIT");
        }
    }

    private Result query(StepOwner owner, long operationId) {
        if (!attempts.dispatched(owner, operationId)) {
            return new Result(Status.RECOVERY_REQUIRED, operationId, null); // reserved only: nothing to ask for
        }
        Observation observation;
        try {
            observation = providers.poll(operationId);
        } catch (RuntimeException e) {
            observation = null;
        }
        return attempts.observe(owner, operationId, observation == null ? new Observation.Unknown(null, "POLL_FAILED")
                : observation);
    }

    private void authorize(StepOwner owner, Kind kind, Target from, BigDecimal maximum, BigDecimal after, String limit) {
        try {
            attempts.authorize(owner, kind, from, null, null, maximum, after);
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

    /** Recomputed from the adopted narration each time; same input, same plan. */
    private ShotTimeline.Plan timeline(StepOwner owner, Plan plan) {
        Adopted narration = attempts.adopted(owner.requestId(), NARRATION);
        if (narration == null || !narration.inputSha256().equals(ttsInput(plan))) {
            throw new Stop(State.HOLD, "MEDIA_NARRATION_MISSING");
        }
        short[] pcm = providers.pcm(narration.resultSha256());
        String pcmHash = pcmHash(pcm);
        if (!pcmHash.equals(narration.resultSha256())) {
            throw new Stop(State.HOLD, "MEDIA_NARRATION_CHANGED");
        }
        var parts = plan.script().segments().stream()
                .map((Segment s) -> Map.entry(s.id(), s.narration())).toList();
        MeasuredAlignment alignment = MeasuredAlignment.build(pcm, providers.sampleRate(), pcmHash, plan.scriptHash(),
                parts);
        var scenes = plan.spec().scenes().stream().map(scene -> new ShotTimeline.Scene(scene.id(), scene.segmentIds(),
                scene.shots().stream().map(shot -> new ShotTimeline.Shot(shot.id(), shot.segmentIds(),
                        shot.transitionFrames(), musts(plan.spec(), shot))).toList())).toList();
        var pauses = plan.spec().pauses().stream().map(p -> new ShotTimeline.Pause(p.afterSegmentId(), p.ms())).toList();
        return ShotTimeline.plan(alignment, scenes, pauses, new ShotTimeline.Inputs(plan.specHash(), ttsInput(plan),
                pcmHash, PlanningJson.encode(alignment).hash(), plan.bucketMarginFrames()));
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

    private BigDecimal shotCost(int seconds) {
        return prices.image().add(prices.clipPerSecond().multiply(BigDecimal.valueOf(seconds)))
                .add(prices.review().multiply(BigDecimal.TWO));
    }

    private static String ttsInput(Plan plan) {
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

        private Stop(State state, String code) {
            super(code, null, false, false);
            this.state = state;
            this.code = code;
        }
    }
}
