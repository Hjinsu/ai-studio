package com.aistudio.production.media.product;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.aistudio.production.contract.MediaEffectPort.Payload;
import com.aistudio.production.contract.MediaEffectPort.ProviderResult;
import com.aistudio.production.contract.MediaProcessRunner.Purpose;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.ProductionMediaSupplier;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wraps an approved supplier so its raw result becomes the media bundle the shared cost port stores:
 * narration → source WAV, 48 kHz mono PCM and whole-script alignment; image → source and normalized PNG;
 * image-to-video → source MP4 and a silent 1080×1920 CFR 30 H.264 clip. Shaping happens after the supplier has
 * executed, outside any transaction. An unusable result returns the proof without payloads, so it settles as an
 * executed failure and is never resent or regenerated automatically. Submission, polling and retrieval are
 * delegated unchanged; nothing here can create a second supplier call.
 */
final class RealBundles implements ProductionMediaSupplier {
    static final String PCM_NORMALIZER = "speech-pcm48-1";
    static final String VIDEO_NORMALIZER = "video-1080x1920-cfr30-1";
    private static final Logger log = LoggerFactory.getLogger(RealBundles.class);

    private final ProductionMediaSupplier delegate;
    private final List<Map.Entry<String, String>> parts;
    private final int expectedVideoMs;
    private final Supplier<MediaTools> tools;
    private final JsonMapper json;
    private final Consumer<String> failure;

    /**
     * @param parts narration only: segment id → text in script order
     * @param expectedVideoMs image-to-video only: requested clip length
     * @param tools image-to-video only: scratch-bound media tools of the item attempt
     * @param failure receives the stable code when a delivered result cannot be used
     */
    RealBundles(ProductionMediaSupplier delegate, List<Map.Entry<String, String>> parts, int expectedVideoMs,
            Supplier<MediaTools> tools, JsonMapper json, Consumer<String> failure) {
        this.delegate = delegate;
        this.parts = List.copyOf(parts);
        this.expectedVideoMs = expectedVideoMs;
        this.tools = tools;
        this.json = json;
        this.failure = failure;
    }

    @Override
    public Capability capability() {
        return delegate.capability();
    }

    @Override
    public Binding binding() {
        return delegate.binding();
    }

    @Override
    public Submission submit(Permit permit, String canonicalInput) {
        Submission submission = delegate.submit(permit, canonicalInput);
        return submission instanceof Completed completed ? new Completed(shape(completed.result())) : submission;
    }

    @Override
    public Observation poll(JobId job) {
        return delegate.poll(job);
    }

    @Override
    public ProviderResult retrieve(JobId job, RecoveryCharge charge, boolean evidenceOnly) {
        var result = delegate.retrieve(job, charge, evidenceOnly);
        return evidenceOnly ? result : shape(result);
    }

    ProviderResult shape(ProviderResult result) {
        if (result.payloads().isEmpty()) {
            return result;
        }
        try {
            Payload source = single(result);
            byte[] bytes;
            try (InputStream in = source.content().open()) {
                bytes = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, source.byteLimit() + 1));
            }
            if (bytes.length == 0 || bytes.length > source.byteLimit()) {
                throw MediaFailure.blocked("MEDIA_RESULT_SIZE", "Supplier result exceeds its declared size");
            }
            Payload original = copy(source, bytes);
            List<Payload> bundle = new ArrayList<>(List.of(original));
            switch (capability().output()) {
                case NARRATION -> bundle.addAll(narration(source, bytes));
                case IMAGE -> bundle.add(image(source, bytes));
                case IMAGE_TO_VIDEO -> bundle.add(video(source, bytes));
                default -> throw MediaFailure.blocked("MEDIA_OUTPUT_UNSUPPORTED", "Unsupported supplier output");
            }
            return new ProviderResult(result.proof(), List.copyOf(bundle));
        } catch (MediaFailure e) {
            log.warn("Supplier result could not be used: {}", e.code());
            failure.accept(e.code());
            return new ProviderResult(result.proof(), List.of());
        } catch (IOException | RuntimeException e) {
            log.error("Supplier result could not be processed", e);
            failure.accept("MEDIA_RESULT_PROCESSING");
            return new ProviderResult(result.proof(), List.of());
        }
    }

    private List<Payload> narration(Payload source, byte[] bytes) {
        if (parts.isEmpty()) {
            throw MediaFailure.blocked("MEDIA_ALIGNMENT_INVALID", "Narration parts are missing");
        }
        Wav wav = Wav.parse(bytes);
        short[] pcm = Resampler.resample(wav.mono(), wav.sampleRate(), Alignment.RATE);
        byte[] pcmBytes = new Wav(Alignment.RATE, 1, pcm).encode();
        String sourceSha = FixtureCatalog.sha256(bytes);
        String pcmSha = FixtureCatalog.sha256(pcmBytes);
        ScriptAlignment alignment = ScriptAlignment.build(pcm, Alignment.RATE, parts);
        Map<String, Object> pcmLineage = derived(source, sourceSha, PCM_NORMALIZER);
        pcmLineage.put("sampleRate", Alignment.RATE);
        pcmLineage.put("sampleCount", pcm.length);
        pcmLineage.put("sourceSampleRate", wav.sampleRate());
        pcmLineage.put("sourceSampleCount", wav.frames());
        Map<String, Object> alignmentLineage = derived(source, sourceSha, "script-alignment-1");
        alignmentLineage.put("pcmSha256", pcmSha);
        alignmentLineage.put("estimatedBoundaries", alignment.estimatedBoundaries());
        byte[] alignmentBytes = json.writeValueAsBytes(alignment);
        return List.of(payload(Role.PCM_AUDIO, "audio/wav", pcmLineage, rights(source, sourceSha, Role.SOURCE_AUDIO), pcmBytes),
                payload(Role.ALIGNMENT, "application/json", alignmentLineage,
                        rights(source, sourceSha, Role.SOURCE_AUDIO), alignmentBytes));
    }

    private Payload image(Payload source, byte[] bytes) {
        var normalized = ImageNormalizer.normalize(bytes, source.mimeType(), RenderPlan.MAX_ZOOM);
        String sha = FixtureCatalog.sha256(bytes);
        Map<String, Object> lineage = derived(source, sha, EffectStages.IMAGE_NORMALIZER);
        lineage.put("normalization", normalized.report());
        return payload(Role.NORMALIZED_IMAGE, "image/png", lineage, rights(source, sha, Role.SOURCE_IMAGE),
                normalized.png());
    }

    private Payload video(Payload source, byte[] bytes) {
        MediaTools media = tools.get();
        media.write("source.mp4", bytes);
        var probe = json.readTree(media.ffprobe(List.of("-v", "error", "-show_entries",
                "stream=codec_type,codec_name,width,height:format=duration", "-of", "json", "source.mp4")).output());
        JsonNode videoStream = null;
        for (JsonNode s : probe.path("streams")) {
            if ("video".equals(s.path("codec_type").asString(""))) {
                if (videoStream != null) {
                    throw MediaFailure.blocked("MEDIA_VIDEO_INVALID", "Supplier result contains multiple video streams");
                }
                videoStream = s;
            }
        }
        double duration = probe.path("format").path("duration").asDouble(-1);
        if (videoStream == null || videoStream.path("width").asInt() < 480 || videoStream.path("height").asInt() < 854
                || videoStream.path("height").asInt() <= videoStream.path("width").asInt()
                || Math.abs(duration * 1000 - expectedVideoMs) > 250) {
            throw MediaFailure.blocked("MEDIA_VIDEO_INVALID", "Supplier clip shape or length differs from the request");
        }
        // The supplier's own audio track (if any) is dropped here; only the app mix is ever mapped later.
        media.ffmpeg(Purpose.RENDER, List.of("-hide_banner", "-an", "-i", "source.mp4", "-an", "-vf",
                "scale=1080:1920:force_original_aspect_ratio=increase:flags=lanczos,crop=1080:1920,setsar=1,fps=30,"
                        + "format=yuv420p", "-c:v", "libx264", "-preset", "veryfast", "-crf", "16", "-r", "30",
                "-fps_mode", "cfr", "-movflags", "+faststart", "normalized.mp4"));
        byte[] normalized = media.read("normalized.mp4", 16L * 1024 * 1024);
        String sha = FixtureCatalog.sha256(bytes);
        Map<String, Object> lineage = derived(source, sha, VIDEO_NORMALIZER);
        lineage.put("sourceDurationMs", (int) Math.round(duration * 1000));
        lineage.put("sourceAudio", "DROPPED");
        return payload(Role.NORMALIZED_VIDEO, "video/mp4", lineage, rights(source, sha, Role.SOURCE_VIDEO), normalized);
    }

    private static Payload single(ProviderResult result) {
        if (result.payloads().size() != 1) {
            throw MediaFailure.blocked("MEDIA_RESULT_SHAPE", "Expected exactly one supplier payload");
        }
        return result.payloads().getFirst();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> derived(Payload source, String parentSha, String normalizer) {
        Map<String, Object> lineage = new LinkedHashMap<>(json.readValue(source.lineageJson(), Map.class));
        lineage.put("parentSha256", parentSha);
        lineage.put("normalizer", normalizer);
        return lineage;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> rights(Payload source, String parentSha, Role parentRole) {
        Map<String, Object> rights = new LinkedHashMap<>(json.readValue(source.rightsJson(), Map.class));
        rights.put("parents", List.of(Map.of("role", parentRole.name(), "sha256", parentSha)));
        return rights;
    }

    private Payload payload(Role role, String mime, Map<String, Object> lineage, Map<String, Object> rights, byte[] bytes) {
        return new Payload(role, mime, bytes.length, json.writeValueAsString(lineage), json.writeValueAsString(rights),
                () -> new ByteArrayInputStream(bytes));
    }

    private static Payload copy(Payload source, byte[] bytes) {
        return new Payload(source.role(), source.mimeType(), bytes.length, source.lineageJson(), source.rightsJson(),
                () -> new ByteArrayInputStream(bytes));
    }
}
