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
    private static final String FAL_KEY_PATTERN = "(?:fal_sk_[A-Za-z0-9_-]{12,512}|[^:\\s]{4,128}:[^:\\s]{4,256})";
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
    private final Supplier<String> billingKey;
    private final JsonMapper json;
    private final Clock clock;
    private final StartFrames frames;

    public FalQueueSupplier(ApprovedSku sku, String canonicalInput, ProviderHttp http, Supplier<String> key,
            JsonMapper json, Clock clock, StartFrames frames) {
        this(sku, canonicalInput, http, key, key, json, clock, frames);
    }

    FalQueueSupplier(ApprovedSku sku, String canonicalInput, ProviderHttp http, Supplier<String> key,
            Supplier<String> billingKey, JsonMapper json, Clock clock, StartFrames frames) {
        if (sku.queueAppPath() == null || !sku.endpoint().startsWith(sku.queueAppPath())) {
            throw new IllegalArgumentException("fal SKU requires its approved queue application path");
        }
        boolean nano = ProviderInputs.nanoBanana(sku.endpoint());
        if (nano && (!"fal-ai/nano-banana-2".equals(sku.queueAppPath()) || sku.output() != Output.IMAGE)) {
            throw new IllegalArgumentException("Unapproved Nano Banana queue route");
        }
        // A previously dispatched Nano image is recoverable without re-reading its original reference files.
        this.input = nano && canonicalInput == null ? null : switch (sku.output()) {
            case IMAGE -> switch (sku.endpoint()) {
                case ProviderInputs.NANO_BANANA_EDIT -> json.readValue(canonicalInput, ProviderInputs.ImageEdit.class);
                case ProviderInputs.NANO_BANANA_TEXT -> json.readValue(canonicalInput, ProviderInputs.ImageText.class);
                case ProviderInputs.KLEIN_TEXT, ProviderInputs.KLEIN_EDIT ->
                        json.readValue(canonicalInput, ProviderInputs.KleinImage.class);
                default -> json.readValue(canonicalInput, ProviderInputs.Image.class);
            };
            case IMAGE_TO_VIDEO -> ProviderInputs.LONGCAT.equals(sku.endpoint())
                    ? json.readValue(canonicalInput, ProviderInputs.LongCatVideo.class)
                    : json.readValue(canonicalInput, ProviderInputs.Video.class);
            default -> throw new IllegalArgumentException("Unsupported fal output " + sku.output());
        };
        this.sku = sku;
        this.canonicalInput = canonicalInput;
        this.http = http;
        this.key = key;
        this.billingKey = billingKey;
        this.json = json;
        this.clock = clock;
        this.frames = frames;
    }

    @Override
    public Capability capability() {
        if (input instanceof ProviderInputs.LongCatVideo video) {
            return new Capability(sku.namespace(), sku.sku(), Output.IMAGE_TO_VIDEO, true, false,
                    Math.ceilDiv(video.frames() * 1000, video.fps()), 0, 0);
        }
        if (input instanceof ProviderInputs.KleinImage image) {
            return new Capability(sku.namespace(), sku.sku(), Output.IMAGE, true, false, 0, image.width(), image.height());
        }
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
        return SupplierChecks.key(key, FAL_KEY_PATTERN);
    }

    public void verifyReferenceDispatch() {
        if (!(input instanceof ProviderInputs.ImageEdit || input instanceof ProviderInputs.ImageText
                || input instanceof ProviderInputs.KleinImage)) {
            throw new IllegalStateException("Expected a reference image input");
        }
        quote(); // also refuses an SKU without verified usage rights
        credential();
        billingCredential();
    }


    @Override
    public Submission submit(Permit permit, String canonical) {
        SupplierChecks.permit(sku, permit, canonicalInput, canonical, quote());
        String apiKey = credential();
        if (!(http instanceof FakeProviderHttp)) {
            billingCredential();
        }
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
            // HTTP rejection does not establish execution, non-execution, or a charge.
            return new Unknown();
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
            case ProviderInputs.ImageEdit image -> {
                body.put("prompt", image.prompt());
                body.put("image_urls", referenceDataUris(image.referenceSha256()));
                body.put("num_images", 1);
                body.put("aspect_ratio", "9:16");
                body.put("resolution", "1K");
                body.put("output_format", "png");
                body.put("sync_mode", false);
                body.put("limit_generations", true);
                body.put("enable_web_search", false);
                body.put("enable_image_search", false);
            }
            case ProviderInputs.ImageText image -> {
                body.put("prompt", image.prompt());
                body.put("num_images", 1);
                body.put("aspect_ratio", "9:16");
                body.put("resolution", "1K");
                body.put("output_format", "png");
                body.put("sync_mode", false);
                body.put("limit_generations", true);
                body.put("enable_web_search", false);
                body.put("enable_image_search", false);
            }
            case ProviderInputs.KleinImage image -> {
                body.put("prompt", image.prompt());
                body.put("image_size", Map.of("width", image.width(), "height", image.height()));
                body.put("num_images", 1);
                body.put("output_format", "png");
                body.put("enable_safety_checker", true);
                body.put("enable_prompt_expansion", false);
                body.put("sync_mode", false);
                if (!image.referenceSha256().isEmpty()) {
                    body.put("image_urls", referenceDataUris(image.referenceSha256()));
                }
            }
            case ProviderInputs.LongCatVideo video -> {
                body.put("prompt", video.prompt());
                body.put("image_url", imageDataUri(video.startFrameSha256()));
                body.put("num_frames", video.frames());
                body.put("fps", video.fps());
                body.put("video_output_type", "X264 (.mp4)");
                body.put("enable_safety_checker", true);
                body.put("enable_prompt_expansion", false);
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

    private List<String> referenceDataUris(List<String> hashes) {
        long size = 0;
        var urls = new java.util.ArrayList<String>();
        for (String hash : hashes) {
            byte[] file = startFrame(hash);
            size += file.length;
            if (size > 12L * 1024 * 1024) {
                throw new ProviderBlocked("PROVIDER_REFERENCE_INVALID", "Invalid reference image set");
            }
            urls.add(imageDataUri(file));
        }
        return urls;
    }

    private String imageDataUri(String hash) {
        return imageDataUri(startFrame(hash));
    }

    private static String imageDataUri(byte[] file) {
        String mime = imageMime(file);
        if (mime == null) {
            throw new ProviderBlocked("PROVIDER_REFERENCE_INVALID", "The frozen image must be PNG or JPEG");
        }
        return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(file);
    }

    private static String imageMime(byte[] file) {
        if (file.length >= 8 && java.util.Arrays.equals(file, 0, 8,
                new byte[] {(byte) 137, 80, 78, 71, 13, 10, 26, 10}, 0, 8)) {
            return "image/png";
        }
        if (file.length >= 3 && file[0] == (byte) 255 && file[1] == (byte) 216 && file[2] == (byte) 255) {
            return "image/jpeg";
        }
        return null;
    }

    public void validateReferenceFiles() {
        if (!(input instanceof ProviderInputs.ImageEdit || input instanceof ProviderInputs.ImageText
                || input instanceof ProviderInputs.KleinImage)) {
            throw new IllegalStateException("Expected a reference image input");
        }
        requestBody();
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
        if (ProviderInputs.nanoBanana(sku.endpoint())) {
            return retrieveReferenceEdit(job, charge.priceVersion(), evidenceOnly);
        }
        String currency = charge.currency();
        JsonNode status = readJson(statusUri(id));
        if (status == null || !"COMPLETED".equals(status.path("status").asString(""))) {
            throw new IllegalStateException("fal job is not completed");
        }
        String requestId = "fal-" + id;
        if (status.hasNonNull("error")) {
            throw new IllegalStateException("fal terminal error does not establish execution and billing");
        }
        var billing = http instanceof FakeProviderHttp
                ? new Billing(charge.maximumAmount(), "FAKE transport; synthetic charge " + charge.priceVersion())
                : billing(id, currency);
        var charged = billing.amount();
        String evidence = billing.evidence();
        if (evidenceOnly || sku.rights() == null || !sku.rights().complete()) {
            return new ProviderResult(new ExecutionProof(requestId, "fal-" + id, charged, currency, evidence), List.of());
        }
        return resultFiles(id, charge, charged, evidence);
    }

    private ProviderResult resultFiles(String id, RecoveryCharge charge, java.math.BigDecimal charged, String evidence) {
        String currency = charge.currency();
        String requestId = "fal-" + id;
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
                return failed(requestId, charged, currency, evidence + "; image metadata rejected");
            }
            byte[] bytes = download(first.path("url").asString(""), MAX_IMAGE_BYTES);
            if (bytes == null) {
                throw new IllegalStateException("fal image download incomplete");
            }
            return completed(requestId, charged, currency, charge.priceVersion(), evidence, Role.SOURCE_IMAGE, mime, bytes, id,
                    Map.of("seed", result.path("seed").asLong(-1)));
        }
        if (input instanceof ProviderInputs.KleinImage image) {
            JsonNode first = result.path("images").path(0);
            if (result.path("images").size() != 1 || !optionalMetadata(first, "content_type", "image/png")
                    || !optionalMetadata(first, "width", Integer.toString(image.width()))
                    || !optionalMetadata(first, "height", Integer.toString(image.height()))
                    || result.path("has_nsfw_concepts").path(0).asBoolean(true)) {
                return failed(requestId, charged, currency, evidence + "; image metadata rejected");
            }
            byte[] bytes = download(first.path("url").asString(""), MAX_IMAGE_BYTES);
            if (bytes == null) {
                throw new IllegalStateException("fal image download incomplete");
            }
            if (!pngSizeMatches(bytes, image.width(), image.height())) {
                return failed(requestId, charged, currency, evidence + "; image dimensions or format rejected");
            }
            return completed(requestId, charged, currency, charge.priceVersion(), evidence, Role.SOURCE_IMAGE,
                    "image/png", bytes, id, Map.of("width", image.width(), "height", image.height(),
                            "referenceSha256", image.referenceSha256()));
        }
        return videoResult(id, charge.priceVersion(), charged, evidence, result);
    }

    /** Reads files using the already committed charge of this exact job. No Billing Events requery. */
    public ProviderResult videoWithCommittedCharge(JobId job, RecoveryCharge charge, ExecutionProof proof) {
        if (!(input instanceof ProviderInputs.Video || input instanceof ProviderInputs.LongCatVideo)) {
            throw new IllegalArgumentException("Not a video job");
        }
        return filesWithCommittedCharge(job, charge, proof);
    }

    public ProviderResult filesWithCommittedCharge(JobId job, RecoveryCharge charge, ExecutionProof proof) {
        String id = own(job);
        if (!(input instanceof ProviderInputs.Video || input instanceof ProviderInputs.LongCatVideo
                || input instanceof ProviderInputs.KleinImage)
                || !sku.sku().equals(charge.sku())
                || !sku.currency().equals(charge.currency()) || !charge.currency().equals(proof.currency())
                || !("fal-" + id).equals(proof.providerRequestId())
                || sku.rights() == null || !sku.rights().complete()) {
            throw new IllegalArgumentException("Video recovery does not match its committed charge");
        }
        return resultFiles(id, charge, proof.amount(), proof.evidenceReference());
    }

    private static boolean optionalMetadata(JsonNode object, String field, String expected) {
        JsonNode value = object.path(field);
        return value.isMissingNode() || value.isNull() || expected.equals(value.asString(""));
    }

    private static boolean pngSizeMatches(byte[] bytes, int width, int height) {
        if (!"image/png".equals(imageMime(bytes)) || bytes.length < 33) {
            return false;
        }
        var header = java.nio.ByteBuffer.wrap(bytes, 8, 16);
        return header.getInt() == 13 && header.getInt() == 0x49484452
                && header.getInt() == width && header.getInt() == height;
    }

    private ProviderResult videoResult(String id, String priceVersion, java.math.BigDecimal charged, String evidence,
            JsonNode result) {
        if (input instanceof ProviderInputs.LongCatVideo video) {
            JsonNode file = result.path("video");
            String requestId = "fal-" + id;
            if (!optionalMetadata(file, "content_type", "video/mp4")) {
                return failed(requestId, charged, sku.currency(), evidence + "; video metadata rejected");
            }
            byte[] bytes = download(file.path("url").asString(""), MAX_VIDEO_BYTES);
            if (bytes == null) {
                throw new IllegalStateException("fal video download incomplete");
            }
            if (bytes.length < 12 || bytes[4] != 'f' || bytes[5] != 't' || bytes[6] != 'y' || bytes[7] != 'p') {
                return failed(requestId, charged, sku.currency(), evidence + "; MP4 file type rejected");
            }
            // The response schema does not guarantee media properties. Record requested values for subsequent probing.
            return completed(requestId, charged, sku.currency(), priceVersion, evidence, Role.SOURCE_VIDEO, "video/mp4",
                    bytes, id, Map.of("requestedFrames", video.frames(), "requestedFps", video.fps(),
                            "startFrameSha256", video.startFrameSha256()));
        }
        var video = (ProviderInputs.Video) input;
        String requestId = "fal-" + id;
        String currency = sku.currency();
        JsonNode file = result.path("video");
        if (!"video/mp4".equals(file.path("content_type").asString(""))
                || Math.abs(file.path("duration").asDouble(-1) - video.durationSeconds()) > 0.25) {
            return failed(requestId, charged, currency, evidence + "; video metadata rejected");
        }
        byte[] bytes = download(file.path("url").asString(""), MAX_VIDEO_BYTES);
        if (bytes == null) {
            throw new IllegalStateException("fal video download incomplete");
        }
        return completed(requestId, charged, currency, priceVersion, evidence, Role.SOURCE_VIDEO, "video/mp4", bytes, id,
                Map.of("width", file.path("width").asInt(), "height", file.path("height").asInt(),
                        "fps", file.path("fps").asDouble(), "duration", file.path("duration").asDouble(),
                        "startFrameSha256", video.startFrameSha256()));
    }

    public ProviderResult retrieveReferenceEdit(JobId job, String priceVersion, boolean evidenceOnly) {
        if (!ProviderInputs.nanoBanana(sku.endpoint()) || !"USD".equals(sku.currency())) {
            throw new IllegalArgumentException("Expected the approved USD image edit route");
        }
        String id = own(job);
        if (poll(job).state() != JobState.SUCCEEDED) {
            throw new IllegalStateException("Reference image execution is not confirmed");
        }
        var billing = billing(id, sku.currency()); // the same Billing Events contract as FLUX and Wan
        if (evidenceOnly) {
            return new ProviderResult(new ExecutionProof(id, id, billing.amount(), "USD", billing.evidence()), List.of());
        }
        if (!(referenceOutput(job) instanceof ReferenceOutput.Delivered delivered)) {
            throw new IllegalStateException("Reference image output is unavailable");
        }
        return completed(id, billing.amount(), "USD", priceVersion, billing.evidence(), Role.SOURCE_IMAGE,
                "image/png", delivered.png(), id, Map.of());
    }

    /** An already-dispatched edit can be billed even after its queue result has expired. */
    public ExecutionProof referenceBilling(JobId job, java.time.Instant dispatchedAt) {
        if (!ProviderInputs.nanoBanana(sku.endpoint()) || !"USD".equals(sku.currency())) {
            throw new IllegalArgumentException("Expected the approved USD image edit route");
        }
        String id = own(job);
        var billed = billing(id, sku.currency(), dispatchedAt);
        return new ExecutionProof(id, id, billed.amount(), sku.currency(), billed.evidence());
    }

    /** What became of the single output file of an executed reference edit. Reading it is never a paid call. */
    public sealed interface ReferenceOutput {
        record Delivered(byte[] png) implements ReferenceOutput {}

        /** The read did not complete; the same file may still be delivered by a later read. */
        record Unavailable(String reason) implements ReferenceOutput {}

        /** The file can never be used: gone (expired), not exactly one, not PNG, off the approved host or empty. */
        record Unusable(String reason) implements ReferenceOutput {}
    }

    public ReferenceOutput referenceOutput(JobId job) {
        String id = own(job);
        JsonNode result;
        try {
            result = readJson(resultUri(id));
        } catch (IllegalStateException | tools.jackson.core.JacksonException unreadable) {
            return new ReferenceOutput.Unavailable("FAL_RESULT_UNREAD");
        }
        if (result == null) {
            return new ReferenceOutput.Unusable("FAL_RESULT_EXPIRED");
        }
        if (!result.path("images").isArray() || result.path("images").size() != 1) {
            return new ReferenceOutput.Unusable("FAL_OUTPUT_COUNT");
        }
        JsonNode first = result.path("images").path(0);
        if (!"image/png".equals(first.path("content_type").asString())) {
            return new ReferenceOutput.Unusable("FAL_OUTPUT_FORMAT");
        }
        URI uri;
        try {
            uri = mediaUri(first.path("url").asString(""));
        } catch (IllegalStateException offHost) {
            return new ReferenceOutput.Unusable("FAL_OUTPUT_HOST");
        }
        if (uri == null) {
            return new ReferenceOutput.Unusable("FAL_OUTPUT_URL");
        }
        ProviderHttp.Reply reply;
        try {
            reply = mediaGet(uri, MAX_IMAGE_BYTES);
        } catch (ProviderHttp.Indeterminate e) {
            return new ReferenceOutput.Unavailable("FAL_FILE_UNREAD");
        }
        if (reply.status() == 404 || reply.status() == 410) {
            return new ReferenceOutput.Unusable("FAL_FILE_EXPIRED");
        }
        if (reply.status() != 200) {
            return new ReferenceOutput.Unavailable("FAL_FILE_UNREAD");
        }
        if (reply.body().length == 0 || !"image/png".equals(imageMime(reply.body()))) {
            return new ReferenceOutput.Unusable("FAL_OUTPUT_FORMAT");
        }
        return new ReferenceOutput.Delivered(reply.body());
    }

    String billingCredential() {
        return SupplierChecks.key(billingKey, FAL_KEY_PATTERN);
    }

    private record Billing(java.math.BigDecimal amount, String evidence) {}

    /** fal Platform Billing Events, separate from the inference queue and its terminal states. */
    private Billing billing(String id, String currency) {
        return billing(id, currency, null);
    }

    private Billing billing(String id, String currency, java.time.Instant dispatchedAt) {
        if (!"USD".equals(currency)) {
            throw new IllegalStateException("fal billing event currency differs from the frozen quote");
        }
        String endpoint = java.net.URLEncoder.encode(sku.endpoint(), java.nio.charset.StandardCharsets.UTF_8);
        String window = "";
        if (dispatchedAt != null) {
            var start = dispatchedAt.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minusSeconds(60);
            var maxEnd = start.plus(89, java.time.temporal.ChronoUnit.DAYS);
            window = "&start=" + start;
            if (maxEnd.isBefore(clock.instant())) {
                window += "&end=" + maxEnd;
            }
        }
        URI uri = URI.create("https://api.fal.ai/v1/models/billing-events?endpoint_id=" + endpoint
                + "&request_id=" + id + "&limit=2" + window);
        ProviderHttp.Reply reply;
        try {
            String key = billingCredential();
            reply = http.send(new ProviderHttp.Call("GET", uri, Map.of("authorization", "Key " + key), null,
                    Duration.ofSeconds(30), MAX_JSON_BYTES));
        } catch (ProviderHttp.Indeterminate unavailable) {
            throw new IllegalStateException("fal billing event unavailable", unavailable);
        }
        if (reply.status() != 200) {
            throw new IllegalStateException("fal billing event unavailable");
        }
        JsonNode body = json.readTree(reply.body());
        JsonNode rows = body.path("billing_events");
        JsonNode row = rows.path(0);
        JsonNode nanos = row.path("cost_estimate_nano_usd");
        if (!rows.isArray() || rows.size() != 1 || body.path("has_more").asBoolean(true)
                || body.hasNonNull("next_cursor") || !id.equals(row.path("request_id").asString())
                || !sku.endpoint().equals(row.path("endpoint_id").asString())
                || !nanos.isIntegralNumber() || !nanos.canConvertToLong() || nanos.asLong() < 0) {
            throw new IllegalStateException("fal billing event does not uniquely match the request");
        }
        return new Billing(java.math.BigDecimal.valueOf(nanos.asLong(), 9),
                "fal Billing Events; request=" + id + "; nanoUSD=" + nanos.asLong()
                        + "; replySha256=" + SupplierChecks.sha256(reply.body()));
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
        URI uri = mediaUri(url);
        if (uri == null) {
            return null;
        }
        try {
            var reply = mediaGet(uri, limit);
            return reply.status() == 200 && reply.body().length > 0 ? reply.body() : null;
        } catch (ProviderHttp.Indeterminate e) {
            return null;
        }
    }

    /** @return null for a malformed URL; refuses any host but the approved media host */
    private static URI mediaUri(String url) {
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
        return uri;
    }

    private ProviderHttp.Reply mediaGet(URI uri, long limit) throws ProviderHttp.Indeterminate {
        // No credential is sent to the media host.
        return http.send(new ProviderHttp.Call("GET", uri, Map.of(), null, Duration.ofSeconds(120), limit));
    }

    private static Map<String, String> headers(String apiKey) {
        return Map.of("authorization", "Key " + apiKey, "content-type", "application/json");
    }
}
