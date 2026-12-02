package com.aistudio.production.execution;

import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.aistudio.production.contract.MediaEffectPort;
import com.aistudio.production.contract.MediaStageWork;
import com.aistudio.production.contract.ProductionCostPort;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.media.product.RealMediaWork;
import com.aistudio.production.media.MediaAvailability;
import com.aistudio.production.media.storage.MediaProfileMapper;
import com.aistudio.production.media.storage.LocalMediaAssets;
import com.aistudio.production.media.storage.MediaWorkMapper;
import com.aistudio.production.planning.PlanningResultMapper;

import tools.jackson.databind.json.JsonMapper;

@Component
class MediaFlow {
    record Input(int version, long requestId, long runId, long revisionId, String profileHash, String scenesHash,
            String scriptHash, ProductionStage stage, ProductionPlanning.Scene scene) {}

    record Frozen(PlanningJson.Encoded profile, long revisionId, List<MediaStageWork.Item> items) {}

    private final MediaAvailability availability;
    private final ObjectProvider<MediaStageWork> work;
    private final MediaProfileMapper profiles;
    private final MediaWorkMapper items;
    private final PlanningResultMapper planning;
    private final JsonMapper json;
    private final LocalMediaAssets assets;
    private final MediaEffectPort effects;
    private final RealMediaWork real;
    private final com.aistudio.production.media.product.AttemptRender attemptRender;


    MediaFlow(MediaAvailability availability, ObjectProvider<MediaStageWork> work, MediaProfileMapper profiles,
            MediaWorkMapper items, PlanningResultMapper planning, JsonMapper json, LocalMediaAssets assets,
            MediaEffectPort effects, RealMediaWork real,
            com.aistudio.production.media.product.AttemptRender attemptRender) {
        this.attemptRender = attemptRender;
        this.availability = availability;
        this.work = work;
        this.profiles = profiles;
        this.items = items;
        this.planning = planning;
        this.json = json;
        this.assets = assets;
        this.effects = effects;
        this.real = real;
    }

    boolean ready(boolean realMedia) {
        return realMedia ? availability.protectedReady() : availability.ready();
    }

    void finishStage(long requestId) {
        availability.finishStage(requestId);
    }

    String supplierModeUnavailableBeforeFreeze(long requestId, ProductionStage stage) {
        if (!items.items(requestId, stage).isEmpty()) {
            return null;
        }
        return supplierModeUnavailable(workerProfile(requestId));
    }

    /**
     * Early sound-library check for a paid stage that has not frozen any paid item yet: before the step starts, so a
     * failure waits without an attempt, with the reviewed plan's scene estimates. It is not the last word: right before
     * the first item without an operation would be reserved ({@code RealPaidItems.run}) the check runs again under the
     * running lease, with the measured narration timeline for IMAGE, and also after a restart that left items frozen
     * but unsent. Items that already hold an operation are only recovered and settled.
     */
    String audioUnavailableBeforeFreeze(long requestId, ProductionStage stage) {
        if (!items.items(requestId, stage).isEmpty()) {
            return null;
        }
        var profile = profiles.find(requestId);
        if (profile == null || !PlanningJson.matches(profile.json(), profile.hash())) {
            return null; // left to the stage's own profile checks
        }
        return real.audioUnavailable(requestId, profile.json());
    }

    private String supplierModeUnavailable(RealMediaProfile profile) {
        if (profile == null || profile.supplierMode() == null) {
            return "MEDIA_SUPPLIER_MODE_UNVERIFIED";
        }
        return profile.supplierMode() == real.supplierMode() ? null : "MEDIA_SUPPLIER_MODE_MISMATCH";
    }

    /**
     * Why the narration input cannot be frozen now, or {@code null}. Frozen TTS items are authoritative and are only
     * recovered (their supplier operation keeps its own lineage); this check only guards a new narration input. Frozen
     * prompts are used only when this app supports their snapshot format. A request created before prompts were
     * frozen waits only when its strategy bundle changed.
     */
    String narrationUnavailable(long requestId) {
        if (!items.items(requestId, ProductionStage.TTS).isEmpty()) {
            return null;
        }
        var profile = workerProfile(requestId);
        if (profile == null) {
            return null;
        }
        if (profile.prompts() != null) {
            return com.aistudio.production.contract.FrozenPrompts.supported(profile.prompts())
                    ? null : "MEDIA_PROMPTS_UNSUPPORTED";
        }
        if (profile.contentStrategy() == null) {
            return null;
        }
        return com.aistudio.production.content.ContentStrategies.find(profile.contentStrategy())
                .filter(pack -> pack.sha256().equals(profile.contentStrategySha256())).isPresent()
                        ? null : "MEDIA_STRATEGY_CHANGED";
    }

    RealMediaProfile workerProfile(long requestId) {
        var profile = profiles.find(requestId);
        if (profile == null) {
            return null;
        }
        if (!PlanningJson.matches(profile.json(), profile.hash())) {
            throw new IllegalStateException("Invalid Worker media profile");
        }
        return json.readValue(profile.json(), RealMediaProfile.class);
    }

    MediaStageWork.Result recoverCosts(MediaStageWork.Context context, boolean realMedia) {
        if (context.stage() != ProductionStage.IMAGE && context.stage() != ProductionStage.TTS) {
            return new MediaStageWork.Result(context.cancelled().getAsBoolean()
                    ? MediaStageWork.Outcome.BLOCKED : MediaStageWork.Outcome.RETRY, "MEDIA_UNAVAILABLE");
        }
        if (realMedia && context.cancelled().getAsBoolean()) {
            return real.recoverCosts(context);
        }
        boolean pending = false;
        for (var frozen : context.items()) {
            if ("APPLIED".equals(frozen.state())) {
                continue;
            }
            if (frozen.operationId() == null) {
                pending = true;
                continue;
            }
            var item = new MediaEffectPort.Item(context.owner(), frozen.id());
            var result = effects.recover(item);
            if (result.disposition() != ProductionCostPort.Disposition.RECEIPT) {
                return new MediaStageWork.Result(MediaStageWork.Outcome.RECOVERY_REQUIRED, "MEDIA_EFFECT_PENDING");
            }
            effects.apply(item, result.receipt().operationId());
            if (result.receipt().outcome() != ProductionCostPort.Outcome.RESULT_ADOPTED) {
                return new MediaStageWork.Result(MediaStageWork.Outcome.BLOCKED, "MEDIA_EFFECT_FAILED");
            }
        }
        return pending
                ? new MediaStageWork.Result(MediaStageWork.Outcome.RETRY, "MEDIA_UNAVAILABLE")
                : new MediaStageWork.Result(MediaStageWork.Outcome.APPLIED, null);
    }

    MediaStageWork.Result run(MediaStageWork.Context context, boolean realMedia, boolean recover) {
        if (realMedia) {
            if (paidStage(context.stage())) {
                var profile = json.readValue(context.profileJson(), RealMediaProfile.class);
                String problem = supplierModeUnavailable(profile);
                if (problem != null) {
                    // Finalize any already recorded evidence locally. Never bind a transport for this request.
                    recoverCosts(context, false);
                    return new MediaStageWork.Result(MediaStageWork.Outcome.RECOVERY_REQUIRED,
                            problem);
                }
            }
            return real.run(context);
        }
        var stages = work.getObject();
        return recover ? stages.recover(context) : stages.execute(context);
    }

    /** Local stages of v2-media-3: the adopted clips and narration of the attempts become the final file. */
    MediaStageWork.Result runAttempts(MediaStageWork.Context context) {
        return attemptRender.run(context);
    }

    MediaStageWork.Context attemptContext(ExecutionMapper.RequestRow request, StepOwner owner, ProductionStage stage,
            int attempt, java.util.function.BooleanSupplier cancelled) {
        var profile = profiles.find(request.id());
        var snapshot = planning.snapshot(request.id());
        if (snapshot == null || profile == null || !PlanningJson.matches(profile.json(), profile.hash())) {
            throw new IllegalStateException("Media profile is unavailable");
        }
        return new MediaStageWork.Context(owner, request.channelId(), request.contentId(), request.runId(),
                snapshot.revisionId(), attempt, stage, profile.json(), profile.hash(), List.of(), cancelled,
                request.cancelRequested());
    }

    static boolean paidStage(ProductionStage stage) {
        return stage == ProductionStage.IMAGE || stage == ProductionStage.TTS;
    }

    static boolean stage(ProductionStage stage) {
        return switch (stage) {
            case IMAGE, TTS, SUBTITLE, RENDER, METADATA, QC -> true;
            default -> false;
        };
    }

    Frozen freeze(StepOwner owner, ProductionStage stage, boolean recoveryOnly, boolean realMedia) {
        var profile = profiles.find(owner.requestId());
        var snapshot = planning.snapshot(owner.requestId());
        if (snapshot == null || profile == null || !PlanningJson.matches(profile.json(), profile.hash())) {
            throw new IllegalStateException("Media profile is unavailable");
        }
        var fixed = items.items(owner.requestId(), stage);
        if (fixed.isEmpty() && !recoveryOnly && realMedia && stage == ProductionStage.TTS) {
            accepted(owner.requestId(), ProductionStage.SCENES);
            var script = accepted(owner.requestId(), ProductionStage.SCRIPT);
            var narration = real.narration(json.readValue(profile.json(), RealMediaProfile.class),
                    json.readValue(script.bodyJson(), ProductionPlanning.Script.class));
            if (narration != null) {
                if (items.insert(owner.requestId(), stage, narration.targetKey(), 1, narration.input()) != 1) {
                    throw new IllegalStateException("Cannot freeze narration input");
                }
                fixed = items.items(owner.requestId(), stage);
            }
        } else if (fixed.isEmpty() && !recoveryOnly && !realMedia) {
            var scenes = accepted(owner.requestId(), ProductionStage.SCENES);
            var script = accepted(owner.requestId(), ProductionStage.SCRIPT);
            if (stage == ProductionStage.IMAGE) {
                List<ProductionPlanning.Scene> ordered = json.readValue(scenes.bodyJson(), ProductionPlanning.Scenes.class)
                        .scenes();
                if (!items.items(owner.requestId(), ProductionStage.TTS).isEmpty() || ordered.isEmpty()
                        || ordered.size() > 20) {
                    throw new IllegalStateException("Unexpected media scene set");
                }
                for (ProductionStage kind : List.of(ProductionStage.IMAGE, ProductionStage.TTS)) {
                    for (int i = 0; i < ordered.size(); i++) {
                        var scene = ordered.get(i);
                        var input = new Input(1, owner.requestId(), snapshot.runId(), snapshot.revisionId(),
                                profile.hash(), scenes.bodyHash(), script.bodyHash(), kind, scene);
                        insert(input, "scene-" + (i + 1), i + 1);
                    }
                }
                for (ProductionStage kind : List.of(ProductionStage.SUBTITLE, ProductionStage.RENDER,
                        ProductionStage.METADATA, ProductionStage.QC)) {
                    insert(new Input(1, owner.requestId(), snapshot.runId(), snapshot.revisionId(), profile.hash(),
                            scenes.bodyHash(), script.bodyHash(), kind, null), "video", 1);
                }
            } else {
                throw new IllegalStateException("Expected media items were not frozen");
            }
            fixed = items.items(owner.requestId(), stage);
        }
        var verified = new ArrayList<MediaStageWork.Item>(fixed.size());
        for (var item : fixed) {
            if (!PlanningJson.matches(item.inputJson(), item.inputSha256())) {
                throw new IllegalStateException("Media input integrity check failed");
            }
            verified.add(new MediaStageWork.Item(item.id(), item.ordinal(), item.inputJson(), item.inputSha256(),
                    item.state(), item.operationId()));
        }
        return new Frozen(profile, snapshot.revisionId(), List.copyOf(verified));
    }

    void verifyQc(MediaStageWork.Context context) throws java.io.IOException {
        assets.verifyQc(context);
    }

    /** Every frozen item of the local stage already holds its committed result (B02 recovery, read-only). */
    boolean persisted(long requestId, ProductionStage stage) {
        var fixed = items.items(requestId, stage);
        return !fixed.isEmpty() && fixed.stream().allMatch(item -> "APPLIED".equals(item.state()));
    }

    boolean applied(long requestId, ProductionStage stage) {
        var fixed = items.items(requestId, stage);
        if (fixed.isEmpty() || fixed.stream().anyMatch(item -> !"APPLIED".equals(item.state()))) {
            return false;
        }
        if (stage == ProductionStage.QC) {
            var qc = fixed.getFirst();
            assets.finalizeQc(requestId, qc.id(), qc.attemptNo());
        }
        return true;
    }

    private PlanningResultMapper.Applied accepted(long requestId, ProductionStage stage) {
        var result = planning.accepted(requestId, stage);
        if (result == null || !PlanningJson.matches(result.bodyJson(), result.bodyHash())
                || json.readValue(result.validationJson(), ProductionPlanning.Validation.class).blocked()) {
            throw new IllegalStateException("Approved planning input is unavailable");
        }
        return result;
    }

    private void insert(Input input, String target, int ordinal) {
        if (items.insert(input.requestId(), input.stage(), target, ordinal, PlanningJson.encode(input)) != 1) {
            throw new IllegalStateException("Cannot freeze media step input");
        }
    }
}
