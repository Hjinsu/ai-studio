package com.aistudio.production.media.product;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.aistudio.production.contract.MediaEffectPort;
import com.aistudio.production.contract.MediaStageWork;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaEffectPort;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.media.provider.MediaSuppliers;
import com.aistudio.production.media.provider.ProviderInputs;

import tools.jackson.databind.json.JsonMapper;

/** Product work performed under the shared executor's current media lease. */
@Component
public class RealMediaWork {
    private static final String NARRATION_SKU = "gemini-3.8-flash-tts";
    private static final List<String> SKUS = List.of(NARRATION_SKU, "fal-ai/flux/schnell",
            "wan/v2.6/image-to-video/flash");

    private final RealPaidItems paid;
    private final MediaSuppliers suppliers;
    private final StageSupport support;
    private final JsonMapper json;

    RealMediaWork(RealMediaEffectPort real, MediaEffectPort effects, MediaSuppliers suppliers,
            StageSupport support, JsonMapper json) {
        this.paid = new RealPaidItems(real, effects, suppliers, json);
        this.suppliers = suppliers;
        this.support = support;
        this.json = json;
    }

    public List<String> approvedSkus() {
        return SKUS;
    }

    public String priceVersion() {
        return suppliers.sku("gemini", NARRATION_SKU).map(sku -> sku.priceVersion()).orElse("UNAVAILABLE");
    }

    public RealItemInputs.Item narration(RealMediaProfile profile, ProductionPlanning.Script script) {
        var sku = suppliers.sku("gemini", NARRATION_SKU).filter(candidate ->
                candidate.priceVersion().equals(profile.priceVersion())
                && candidate.endpoint().equals(NARRATION_SKU)
                && profile.approvedSkus().contains(candidate.sku())).orElse(null);
        return sku == null ? null : RealItemInputs.narration(profile, sku, script);
    }

    public MediaStageWork.Result run(MediaStageWork.Context context) {
        if (context.stage() != ProductionStage.TTS) {
            return new MediaStageWork.Result(MediaStageWork.Outcome.BLOCKED, "REAL_MEDIA_STAGE_UNAVAILABLE");
        }
        if (context.items().size() != 1) {
            return new MediaStageWork.Result(MediaStageWork.Outcome.BLOCKED, "PROVIDER_SKU_UNAPPROVED");
        }
        var input = json.readValue(context.items().getFirst().inputJson(), ProviderInputs.Narration.class);
        var parts = input.parts().stream().map(part -> Map.entry(part.segmentId(), part.text())).toList();
        var result = paid.run(context.owner(), context.items(), sha -> null,
                item -> new RealPaidItems.Shaping(parts, 0, null), context.cancelled());
        if (result.outcome() != MediaStageWork.Outcome.APPLIED || context.cancelled().getAsBoolean()) {
            return result;
        }
        try {
            var pcm = support.inputs(context, context.stage(), Role.PCM_AUDIO, 1).getFirst();
            var timing = support.inputs(context, context.stage(), Role.ALIGNMENT, 1).getFirst();
            Wav wav = Wav.parse(support.read(context, pcm));
            ScriptAlignment alignment = json.readValue(support.read(context, timing), ScriptAlignment.class);
            if (wav.channels() != 1 || wav.sampleRate() != Alignment.RATE
                    || !ScriptAlignment.build(wav.mono(), wav.sampleRate(), parts).equals(alignment)) {
                return new MediaStageWork.Result(MediaStageWork.Outcome.BLOCKED, "MEDIA_ALIGNMENT_INVALID");
            }
            if (wav.frames() < 40L * wav.sampleRate() || wav.frames() > 60L * wav.sampleRate()) {
                return new MediaStageWork.Result(MediaStageWork.Outcome.BLOCKED, "MEDIA_NARRATION_DURATION");
            }
            return result;
        } catch (MediaFailure failure) {
            return new MediaStageWork.Result(MediaStageWork.Outcome.BLOCKED, failure.code());
        }
    }
}
