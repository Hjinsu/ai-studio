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

    static List<Payload> animationImage(byte[] source, Map<String, ?> lineage, FixtureCatalog.Rights rights) {
        try {
            var image = javax.imageio.ImageIO.read(new ByteArrayInputStream(source));
            if (image == null || image.getWidth() != 1280 || image.getHeight() != 720) {
                throw new java.io.IOException();
            }
        } catch (java.io.IOException invalid) {
            throw MediaFailure.blocked("MEDIA_IMAGE_INVALID", "Expected a decodable 1280x720 start frame");
        }
        String parent = FixtureCatalog.sha256(source);
        var derived = new LinkedHashMap<String, Object>(lineage);
        derived.put("parentSha256", parent);
        derived.put("normalizer", "klein-png-1");
        return List.of(payload(Role.SOURCE_IMAGE, "image/png", source, lineage, rights, ""),
                payload(Role.NORMALIZED_IMAGE, "image/png", source, derived, rights, parent));
    }

    static boolean mp4Brand(byte[] source) {
        if (source.length < 16) {
            return false;
        }
        var header = java.nio.ByteBuffer.wrap(source);
        int size = header.getInt();
        return size >= 16 && size <= source.length && header.getInt() == 0x66747970 // ftyp
                && new String(source, 8, 4, java.nio.charset.StandardCharsets.US_ASCII)
                        .matches("isom|iso[2-9]|mp4[12]|avc1");
    }

    static List<Payload> animationClip(MediaTools tools, byte[] source, Map<String, ?> lineage,
            FixtureCatalog.Rights rights, int frames, tools.jackson.databind.json.JsonMapper json) {
        if (!mp4Brand(source)) {
            throw MediaFailure.blocked("MEDIA_VIDEO_INVALID", "Expected an MP4 file brand");
        }
        tools.write("measure.mp4", source);
        var probe = tools.ffprobe(List.of("-v", "error", "-count_frames", "-show_entries",
                "stream=codec_type,codec_name,width,height,avg_frame_rate,r_frame_rate,nb_read_frames,duration"
                        + ":format=format_name,duration", "-of", "json", "measure.mp4"));
        var file = json.readTree(probe.output());
        var stream = file.path("streams").path(0);
        double duration = stream.path("duration").asDouble(-1);
        if (!file.path("format").path("format_name").asString("").contains("mp4")
                || !"video".equals(stream.path("codec_type").asString(""))
                || !"h264".equals(stream.path("codec_name").asString(""))
                || stream.path("width").asInt() != 1280 || stream.path("height").asInt() != 720
                || !"30/1".equals(stream.path("avg_frame_rate").asString(""))
                || !"30/1".equals(stream.path("r_frame_rate").asString(""))
                || stream.path("nb_read_frames").asInt() != frames || !Double.isFinite(duration)
                || Math.abs(duration * 30 - frames) > 0.5
                || Math.abs(file.path("format").path("duration").asDouble(-1) - duration) > 0.034) {
            throw MediaFailure.blocked("MEDIA_VIDEO_INVALID", "Unexpected LongCat stream or duration");
        }
        var measured = new LinkedHashMap<String, Object>(lineage);
        measured.put("sourceSha256", FixtureCatalog.sha256(source));
        measured.put("probe", file);
        return copyClip(tools, source, measured, rights);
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
