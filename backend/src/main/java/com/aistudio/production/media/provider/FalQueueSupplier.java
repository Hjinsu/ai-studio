package com.aistudio.production.media.provider;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.aistudio.production.contract.MediaEffectPort.ExecutionProof;
import com.aistudio.production.contract.MediaEffectPort.Payload;
import com.aistudio.production.contract.MediaEffectPort.ProviderResult;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.ProductionMediaSupplier;
import com.aistudio.production.contract.RealMediaProfile.SupplierMode;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * fal queue adapter for {@code fal-ai/flux/schnell} (IMAGE) and {@code wan/v2.6/image-to-video/flash}
 * (IMAGE_TO_VIDEO), using the S3/S4 request shapes. Submission returns the queue request id; status and result are
 * only read for that id, through the URLs the submission returned after they match the approved queue host and
 * path (H06). Results are only downloaded over HTTPS from the approved media host suffix. Text-to-video is not
 * supported here and stays disabled.
 */
public final class FalQueueSupplier implements ProductionMediaSupplier {
    static final String QUEUE_HOST = "queue.fal.run";
    static final String MEDIA_HOST_SUFFIX = ".fal.media";
    static final long MAX_JSON_BYTES = 2L * 1024 * 1024;
    static final long MAX_IMAGE_BYTES = 16L * 1024 * 1024;
    static final long MAX_VIDEO_BYTES = 16L * 1024 * 1024;
    private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9-]{8,128}");
    private static final Logger log = LoggerFactory.getLogger(FalQueueSupplier.class);

    /** Verified local start frame of an I2V item (asset store, hash re-checked by the caller and here). */
    @FunctionalInterface
    public interface StartFrames {
        byte[] read(String sha256) throws IOException;
    }

    private final ApprovedSku sku;
    private final String canonicalInput;
    private final Object input;
    private final ProviderHttp http;
    private final Supplier<String> key;
    private final JsonMapper json;
    private final Clock clock;
    private final StartFrames frames;

    public FalQueueSupplier(ApprovedSku sku, String canonicalInput, ProviderHttp http, Supplier<String> key,
            JsonMapper json, Clock clock, StartFrames frames) {
        if (sku.queueAppPath() == null || !sku.endpoint().startsWith(sku.queueAppPath())) {
            throw new IllegalArgumentException("fal SKU requires its approved queue application path");
        }
        this.input = switch (sku.output()) {
            case IMAGE -> json.readValue(canonicalInput, ProviderInputs.Image.class);
            case IMAGE_TO_VIDEO -> json.readValue(canonicalInput, ProviderInputs.Video.class);
            default -> throw new IllegalArgumentException("Unsupported fal output " + sku.output());
        };
        this.sku = sku;
        this.canonicalInput = canonicalInput;
        this.http = http;
        this.key = key;
        this.json = json;
        this.clock = clock;
        this.frames = frames;
    }

    @Override
    public Capability capability() {
        return input instanceof ProviderInputs.Video video
                ? new Capability(sku.namespace(), sku.sku(), Output.IMAGE_TO_VIDEO, true, false,
                        video.durationSeconds() * 1000, 720, 1280)
                : new Capability(sku.namespace(), sku.sku(), Output.IMAGE, true, false, 0, 1440, 2560);
    }

    @Override
    public Binding binding() {
        var mode = http instanceof FakeProviderHttp ? SupplierMode.FAKE : SupplierMode.REAL;
        return new Binding(mode, QUEUE_HOST + "|" + sku.endpoint() + "|" + sku.queueAppPath());
    }

    public Quote quote() {
        return ProviderInputs.quote(sku, input, clock.instant());
    }

    String credential() {
        return SupplierChecks.key(key, "[^:\\s]{4,128}:[^:\\s]{4,256}");
    }

    @Override
    public Submission submit(Permit permit, String canonical) {
        SupplierChecks.permit(sku, permit, canonicalInput, canonical, quote());
        String apiKey = credential();
        byte[] body = json.writeValueAsBytes(requestBody());
        ProviderHttp.Reply reply;
        try {
            reply = http.send(new ProviderHttp.Call("POST", URI.create("https://" + QUEUE_HOST + "/" + sku.endpoint()),
                    headers(apiKey), body, Duration.ofSeconds(120), MAX_JSON_BYTES));
        } catch (ProviderHttp.Indeterminate e) {
            log.warn("fal operation {} submission outcome unknown: {}", permit.operationId(), e.getMessage());
            return new Unknown();
        }
        if (reply.status() < 200 || reply.status() > 299) {
            // Rejections such as 422 may still be billed (spike note); settle at the reserved maximum.
            return new Completed(new ProviderResult(new ExecutionProof("fal-op-" + permit.operationId(),
                    "rejected-" + permit.operationId(), permit.quote().maximumAmount(), sku.currency(),
                    "submit http " + reply.status() + "; settled at reserved maximum"), List.of()));
        }
        JsonNode root;
        try {
            root = json.readTree(reply.body());
        } catch (RuntimeException e) {
            return new Unknown();
        }
        String id = root.path("request_id").asString("");
        if (!REQUEST_ID.matcher(id).matches() || !statusUri(id).toString().equals(root.path("status_url").asString(""))
                || !resultUri(id).toString().equals(root.path("response_url").asString(""))) {
            // The job may exist, but its queue URLs are not the approved ones: keep it unknown for operator evidence.
            log.warn("fal operation {} returned unapproved queue identity (request id {})", permit.operationId(),
                    REQUEST_ID.matcher(id).matches() ? id : "<invalid>");
            return new Unknown();
        }
        return new Accepted(new JobId(sku.namespace(), id));
    }

    Map<String, Object> requestBody() {
        Map<String, Object> body = new LinkedHashMap<>();
        switch (input) {
            case ProviderInputs.Image image -> {
                body.put("prompt", image.prompt());
                body.put("image_size", Map.of("width", image.width(), "height", image.height()));
                body.put("num_images", 1);
                body.put("num_inference_steps", image.steps());
                body.put("output_format", "png");
                body.put("enable_safety_checker", true);
                body.put("seed", image.seed());
                body.put("sync_mode", false);
            }
            case ProviderInputs.Video video -> {
                byte[] frame = startFrame(video.startFrameSha256());
                body.put("prompt", video.prompt());
                body.put("image_url", "data:image/png;base64," + Base64.getEncoder().encodeToString(frame));
                body.put("negative_prompt", video.negativePrompt());
                body.put("duration", Integer.toString(video.durationSeconds()));
                body.put("resolution", video.resolution());
                body.put("generate_audio", false);
                body.put("enable_prompt_expansion", false);
                body.put("multi_shots", false);
                body.put("enable_safety_checker", true);
            }
            default -> throw new IllegalStateException();
        }
        return body;
    }

    private byte[] startFrame(String sha256) {
        byte[] frame;
        try {
            frame = frames == null ? null : frames.read(sha256);
        } catch (IOException e) {
            throw new ProviderBlocked("PROVIDER_START_FRAME_UNAVAILABLE", "Start frame cannot be read");
        }
        if (frame == null || frame.length > 8L * 1024 * 1024 || !SupplierChecks.sha256(frame).equals(sha256)) {
            throw new ProviderBlocked("PROVIDER_START_FRAME_UNAVAILABLE", "Start frame differs from the frozen hash");
        }
        return frame;
    }

    @Override
    public Observation poll(JobId job) {
        String id = own(job);
        JsonNode status = readJson(statusUri(id));
        if (status == null) {
            return new Observation(JobState.UNKNOWN, null);
        }
        return switch (status.path("status").asString("")) {
            case "IN_QUEUE", "IN_PROGRESS" -> new Observation(JobState.PENDING, clock.instant().plusSeconds(3));
            case "COMPLETED" -> new Observation(status.hasNonNull("error") ? JobState.FAILED : JobState.SUCCEEDED, null);
            default -> throw new IllegalStateException("Unexpected fal queue status");
        };
    }

    @Override
    public ProviderResult retrieve(JobId job, RecoveryCharge charge, boolean evidenceOnly) {
        String id = own(job);
        if (!sku.sku().equals(charge.sku())) {
            throw new IllegalArgumentException("Recovery quote SKU differs from the job");
        }
        var maximum = charge.maximumAmount();
        String currency = charge.currency();
        JsonNode status = readJson(statusUri(id));
        if (status == null || !"COMPLETED".equals(status.path("status").asString(""))) {
            throw new IllegalStateException("fal job is not completed");
        }
        String requestId = "fal-" + id;
        if (status.hasNonNull("error")) {
            return failed(requestId, maximum, currency, "job error " + status.path("error_type").asString("unknown"));
        }
        // The bill is the fixed approved unit count of the frozen input (MP rounded up, requested seconds).
        String evidence = (http instanceof FakeProviderHttp ? "FAKE transport; " : "")
                + "fixed units x %s; console reconciliation pending".formatted(charge.priceVersion());
        if (evidenceOnly || sku.rights() == null || !sku.rights().complete()) {
            return new ProviderResult(new ExecutionProof(requestId, "fal-" + id, maximum, currency, evidence), List.of());
        }
        JsonNode result = readJson(resultUri(id));
        if (result == null) {
            throw new IllegalStateException("fal result unavailable");
        }
        if (input instanceof ProviderInputs.Image image) {
            JsonNode first = result.path("images").path(0);
            String mime = first.path("content_type").asString("");
            if (result.path("images").size() != 1 || first.path("width").asInt() != image.width()
                    || first.path("height").asInt() != image.height()
                    || !(mime.equals("image/png") || mime.equals("image/jpeg"))
                    || result.path("has_nsfw_concepts").path(0).asBoolean(true)) {
                return failed(requestId, maximum, currency, evidence + "; image metadata rejected");
            }
            byte[] bytes = download(first.path("url").asString(""), MAX_IMAGE_BYTES);
            if (bytes == null) {
                throw new IllegalStateException("fal image download incomplete");
            }
            return completed(requestId, maximum, currency, charge.priceVersion(), evidence, Role.SOURCE_IMAGE, mime, bytes, id,
                    Map.of("seed", result.path("seed").asLong(-1)));
        }
        var video = (ProviderInputs.Video) input;
        JsonNode file = result.path("video");
        if (!"video/mp4".equals(file.path("content_type").asString(""))
                || Math.abs(file.path("duration").asDouble(-1) - video.durationSeconds()) > 0.25) {
            return failed(requestId, maximum, currency, evidence + "; video metadata rejected");
        }
        byte[] bytes = download(file.path("url").asString(""), MAX_VIDEO_BYTES);
        if (bytes == null) {
            throw new IllegalStateException("fal video download incomplete");
        }
        return completed(requestId, maximum, currency, charge.priceVersion(), evidence, Role.SOURCE_VIDEO, "video/mp4", bytes, id,
                Map.of("width", file.path("width").asInt(), "height", file.path("height").asInt(),
                        "fps", file.path("fps").asDouble(), "duration", file.path("duration").asDouble(),
                        "startFrameSha256", video.startFrameSha256()));
    }

    private ProviderResult completed(String requestId, java.math.BigDecimal amount, String currency,
            String priceVersion, String evidence, Role role,
            String mime, byte[] bytes, String id, Map<String, Object> extra) {
        String sha = SupplierChecks.sha256(bytes);
        Map<String, Object> lineage = new LinkedHashMap<>();
        lineage.put("schemaVersion", 1);
        lineage.put("provider", sku.namespace());
        lineage.put("sku", sku.sku());
        lineage.put("endpoint", sku.endpoint());
        lineage.put("priceVersion", priceVersion);
        lineage.put("providerJobId", id);
        lineage.put("mode", http instanceof FakeProviderHttp ? "FAKE" : "REAL");
        lineage.putAll(extra);
        var payload = new Payload(role, mime, bytes.length, json.writeValueAsString(lineage),
                json.writeValueAsString(sku.rightsRecord(sha)), () -> new ByteArrayInputStream(bytes));
        return new ProviderResult(new ExecutionProof(requestId, "media-" + sha.substring(0, 32), amount,
                currency, evidence), List.of(payload));
    }

    private ProviderResult failed(String requestId, java.math.BigDecimal amount, String currency, String evidence) {
        return new ProviderResult(new ExecutionProof(requestId, "failed-" + requestId, amount, currency,
                evidence), List.of());
    }

    private String own(JobId job) {
        if (!sku.namespace().equals(job.namespace()) || !REQUEST_ID.matcher(job.value()).matches()) {
            throw new IllegalArgumentException("Job does not belong to this supplier");
        }
        return job.value();
    }

    URI statusUri(String id) {
        return URI.create("https://" + QUEUE_HOST + "/" + sku.queueAppPath() + "/requests/" + id + "/status");
    }

    URI resultUri(String id) {
        return URI.create("https://" + QUEUE_HOST + "/" + sku.queueAppPath() + "/requests/" + id);
    }

    /** @return the JSON reply, {@code null} when the supplier does not know the job (404) */
    private JsonNode readJson(URI uri) {
        String apiKey = credential();
        ProviderHttp.Reply reply;
        try {
            reply = http.send(new ProviderHttp.Call("GET", uri, Map.of("authorization", "Key " + apiKey), null,
                    Duration.ofSeconds(30), MAX_JSON_BYTES));
        } catch (ProviderHttp.Indeterminate e) {
            // A failed read is transient; the caller keeps the operation in recovery and reads again later.
            throw new IllegalStateException("fal read did not complete", e);
        }
        if (reply.status() == 404) {
            return null;
        }
        if (reply.status() < 200 || reply.status() > 299) {
            throw new IllegalStateException("fal read returned " + reply.status());
        }
        return json.readTree(reply.body());
    }

    private byte[] download(String url, long limit) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            return null;
        }
        String host = uri.getHost();
        if (!"https".equals(uri.getScheme()) || host == null || !host.endsWith(MEDIA_HOST_SUFFIX)
                || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)) {
            throw new IllegalStateException("fal result URL is not on the approved media host");
        }
        try {
            // No credential is sent to the media host.
            var reply = http.send(new ProviderHttp.Call("GET", uri, Map.of(), null, Duration.ofSeconds(120), limit));
            return reply.status() == 200 && reply.body().length > 0 ? reply.body() : null;
        } catch (ProviderHttp.Indeterminate e) {
            return null;
        }
    }

    private static Map<String, String> headers(String apiKey) {
        return Map.of("authorization", "Key " + apiKey, "content-type", "application/json");
    }
}
