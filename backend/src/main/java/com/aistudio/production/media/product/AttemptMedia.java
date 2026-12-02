package com.aistudio.production.media.product;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.aistudio.production.contract.MediaAssets.Stored;
import com.aistudio.production.contract.MediaStageWork.Context;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.cost.EffectAttemptService.Adopted;
import com.aistudio.production.cost.EffectAttemptService.Target;
import com.aistudio.production.media.storage.LocalMediaAssets;
import com.aistudio.production.media.storage.MediaWorkMapper;

import tools.jackson.databind.json.JsonMapper;

/** Items and stored files of {@code v2-media-3} attempts: one immutable item per attempt, read only after verification. */
@Component
public class AttemptMedia {
    private final LocalMediaAssets assets;
    private final MediaWorkMapper items;
    private final StageSupport support;
    private final JsonMapper json;

    AttemptMedia(LocalMediaAssets assets, MediaWorkMapper items, StageSupport support, JsonMapper json) {
        this.assets = assets;
        this.items = items;
        this.support = support;
        this.json = json;
    }

    /** The item of exactly this attempt, created once while the step is held; a changed input never reuses it. */
    long item(Context context, Target target, String inputSha256) {
        String key = target.key() + "@" + target.generation() + "." + target.retry();
        Long existing = items.find(context.owner().requestId(), context.stage(), key);
        if (existing != null) {
            return existing;
        }
        int ordinal = items.items(context.owner().requestId(), context.stage()).size() + 1;
        assets.freezeInputs(context, List.of(new LocalMediaAssets.Input(context.stage(), key, ordinal,
                PlanningJson.encode(Map.of("inputSha256", inputSha256, "target", target.key())))));
        return items.find(context.owner().requestId(), context.stage(), key);
    }

    Stored stored(Context context, ProductionStage stage, String target, Role role) {
        return assets.inputs(context, stage, role).stream().filter(asset -> target.equals(asset.targetKey()))
                .reduce((first, second) -> {
                    throw MediaFailure.blocked("MEDIA_INPUT_INTEGRITY", "More than one " + role + " for " + target);
                }).orElseThrow(() -> MediaFailure.blocked("MEDIA_INPUT_INCOMPLETE", role + " of " + target + " is missing"));
    }

    byte[] read(Context context, ProductionStage stage, Adopted result, Role role) {
        return support.read(context, stored(context, stage, result.target(), role));
    }

    /** Decoded frames of a stored clip, counted when it was stored. */
    int frames(Context context, Adopted clip) {
        var lineage = json.readTree(assets.lineage(context,
                stored(context, ProductionStage.IMAGE, clip.target(), Role.NORMALIZED_VIDEO)));
        return lineage.path("frames").asInt(0);
    }

    /** Freezes the inputs of the local stages once; returns false when a different plan is already frozen. */
    boolean freezeLocal(Context context, AttemptRender.Plan plan) {
        var encoded = PlanningJson.encode(plan);
        var existing = items.items(context.owner().requestId(), ProductionStage.RENDER);
        if (!existing.isEmpty()) {
            return existing.size() == 1 && existing.getFirst().inputSha256().equals(encoded.hash());
        }
        var linked = PlanningJson.encode(Map.of("planSha256", encoded.hash()));
        assets.freezeInputs(context, List.of(
                new LocalMediaAssets.Input(ProductionStage.RENDER, "video", 1, encoded),
                new LocalMediaAssets.Input(ProductionStage.SUBTITLE, "video", 1, linked),
                new LocalMediaAssets.Input(ProductionStage.METADATA, "video", 1, linked),
                new LocalMediaAssets.Input(ProductionStage.QC, "video", 1, linked)));
        return true;
    }
}
