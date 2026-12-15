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

    com.aistudio.channel.AnimationProfile animation(Context context) {
        if (!PlanningJson.matches(context.profileJson(), context.profileHash())) {
            throw MediaFailure.blocked("MEDIA_PROFILE_INTEGRITY", "Invalid frozen profile");
        }
        return json.readValue(context.profileJson(), com.aistudio.production.contract.RealMediaProfile.class).animation();
    }

    /** The item of exactly this attempt, created once while the step is held; a changed input never reuses it. */
    long item(Context context, Target target, String inputSha256) {
        return item(context, target, inputSha256, null);
    }

    long item(Context context, Target target, String inputSha256, String supplierInput) {
        String key = target.key() + "@" + target.generation() + "." + target.retry();
        Long existing = items.find(context.owner().requestId(), context.stage(), key);
        if (existing != null) {
            return existing;
        }
        int ordinal = items.items(context.owner().requestId(), context.stage()).size() + 1;
        var input = supplierInput == null ? Map.of("inputSha256", inputSha256, "target", target.key())
                : Map.of("inputSha256", inputSha256, "target", target.key(), "supplierInput", supplierInput);
        assets.freezeInputs(context, List.of(new LocalMediaAssets.Input(context.stage(), key, ordinal,
                PlanningJson.encode(input))));
        return items.find(context.owner().requestId(), context.stage(), key);
    }

    String supplierInput(Context context, long itemId, String inputSha256) {
        var item = items.items(context.owner().requestId(), context.stage()).stream()
                .filter(candidate -> candidate.id() == itemId).findFirst().orElseThrow();
        if (PlanningJson.matches(item.inputJson(), item.inputSha256())) {
            var frozen = json.readTree(item.inputJson());
            if (inputSha256.equals(frozen.path("inputSha256").asString(""))) {
                return frozen.path("supplierInput").asString(null);
            }
        }
        throw MediaFailure.blocked("MEDIA_INPUT_INTEGRITY", "Frozen supplier input differs");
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
