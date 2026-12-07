package com.aistudio.production.media.product;

import java.io.ByteArrayInputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.aistudio.production.contract.MediaEffectPort.Payload;
import com.aistudio.production.contract.MediaProcessRunner.Purpose;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionPlanning.Script;

/** Turns what a supplier delivered into the stored bundle of a {@code v2-media-3} attempt. No supplier is called here. */
final class AttemptBundles {
    private AttemptBundles() {}

    /** Source WAV, 48 kHz mono PCM and the measured alignment (estimated boundaries stay marked). */
    static List<Payload> narration(byte[] source, Script script, String scriptHash, FixtureCatalog.Rights rights) {
        Wav wav = Wav.parse(source);
        short[] pcm = Resampler.resample(wav.mono(), wav.sampleRate(), Alignment.RATE);
        byte[] pcmBytes = new Wav(Alignment.RATE, 1, pcm).encode();
        var alignment = MeasuredAlignment.build(pcm, Alignment.RATE, AttemptMediaWork.pcmHash(pcm), scriptHash,
                script.segments().stream().map(s -> Map.entry(s.id(), s.narration())).toList());
        String parent = FixtureCatalog.sha256(source);
        return List.of(payload(Role.SOURCE_AUDIO, "audio/wav", source, Map.of("scriptSha256", scriptHash), rights, ""),
                payload(Role.PCM_AUDIO, "audio/wav", pcmBytes, Map.of("parentSha256", parent, "normalizer",
                        RealBundles.PCM_NORMALIZER, "sampleRate", Alignment.RATE, "sampleCount", pcm.length), rights, parent),
                payload(Role.ALIGNMENT, "application/json", PlanningJson.encode(alignment).json()
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8), Map.of("parentSha256", parent), rights, parent));
    }

    static List<Payload> image(byte[] source, String mime, Map<String, ?> lineage, FixtureCatalog.Rights rights) {
        var normalized = ImageNormalizer.normalize(source, mime, RenderPlan.MAX_ZOOM);
        String parent = FixtureCatalog.sha256(source);
        Map<String, Object> derived = new LinkedHashMap<>(lineage);
        derived.put("parentSha256", parent);
        derived.put("normalizer", EffectStages.IMAGE_NORMALIZER);
        return List.of(payload(Role.SOURCE_IMAGE, mime, source, lineage, rights, ""),
                payload(Role.NORMALIZED_IMAGE, "image/png", normalized.png(), derived, rights, parent));
    }

    /** Keep the supplier bitstream. The final filter graph owns scale, crop, CFR and the only local lossy encode. */
    static List<Payload> copyClip(MediaTools tools, byte[] source, Map<String, ?> lineage, FixtureCatalog.Rights rights) {
        tools.write("source.mp4", source);
        tools.ffmpeg(Purpose.RENDER, List.of("-hide_banner", "-i", "source.mp4", "-map", "0:v:0", "-an",
                "-c:v", "copy", "-movflags", "+faststart", "silent.mp4"));
        tools.delete("count.gray");
        tools.ffmpeg(Purpose.DECODE_QC, MotionProbe.clipFrames("silent.mp4", "count.gray"));
        byte[] frames = tools.read("count.gray", MotionProbe.MAX_CLIP_BYTES);
        int count = MotionProbe.frameCount(frames);
        if (count == 0 || count >= MotionProbe.MAX_CLIP_FRAMES) {
            throw MediaFailure.blocked("MEDIA_VIDEO_INVALID", "Supplier clip frame count exceeds the supported window");
        }
        String parent = FixtureCatalog.sha256(source);
        Map<String, Object> derived = new LinkedHashMap<>(lineage);
        derived.put("parentSha256", parent);
        derived.put("normalizer", "video-stream-copy-1");
        derived.put("sourceAudio", "DROPPED");
        derived.put("frames", count);
        return List.of(payload(Role.SOURCE_VIDEO, "video/mp4", source, lineage, rights, ""),
                payload(Role.NORMALIZED_VIDEO, "video/mp4", tools.read("silent.mp4", FixtureCatalog.MAX_FILE),
                        derived, rights, parent));
    }

    private static Payload payload(Role role, String mime, byte[] bytes, Map<String, ?> lineage,
            FixtureCatalog.Rights rights, String parent) {
        return new Payload(role, mime, bytes.length, StageSupport.SORTED.writeValueAsString(lineage),
                StageSupport.SORTED.writeValueAsString(FixtureCatalog.rightsRecord(rights, parent, List.of())),
                () -> new ByteArrayInputStream(bytes));
    }
}
