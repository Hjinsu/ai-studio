package com.aistudio.production.media.provider;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.aistudio.production.contract.MediaEffectPort.ExecutionProof;
import com.aistudio.production.contract.MediaEffectPort.Payload;
import com.aistudio.production.contract.MediaEffectPort.ProviderResult;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.ProductionMediaSupplier;
import com.aistudio.production.contract.RealMediaProfile.SupplierMode;
import com.aistudio.production.media.provider.ApprovedSku.Unit;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Gemini TTS through {@code v1beta/interactions} (S2 spike format, H01/H02): one single-voice request for the whole
 * script, one {@code speech_metadata} style per part, {@code store: false}, explicit {@code max_output_tokens}.
 * The call is synchronous; a timeout or transport error is reported as {@link Unknown} and never re-sent.
 * {@code incomplete} (truncated audio) and a reply without audio are executed failures with the billed usage.
 * Because {@code store: false} returns no interaction id, there is no supplier-side job to poll or retrieve.
 */
public final class GeminiTtsSupplier implements ProductionMediaSupplier {
    static final URI ENDPOINT = URI.create("https://generativelanguage.googleapis.com/v1beta/interactions");
    static final long MAX_REPLY_BYTES = 24L * 1024 * 1024;
    static final long MAX_AUDIO_BYTES = 16L * 1024 * 1024;
    private static final Logger log = LoggerFactory.getLogger(GeminiTtsSupplier.class);

    private final ApprovedSku sku;
    private final ProviderInputs.Narration input;
    private final String canonicalInput;
    private final ProviderHttp http;
    private final Supplier<String> key;
    private final JsonMapper json;
    private final Clock clock;

    public GeminiTtsSupplier(ApprovedSku sku, String canonicalInput, ProviderHttp http, Supplier<String> key,
            JsonMapper json, Clock clock) {
        if (sku.output() != Output.NARRATION) {
            throw new IllegalArgumentException("Expected a narration SKU");
        }
        this.sku = sku;
        this.canonicalInput = canonicalInput;
        this.input = json.readValue(canonicalInput, ProviderInputs.Narration.class);
        this.http = http;
        this.key = key;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public Capability capability() {
        return new Capability(sku.namespace(), sku.sku(), Output.NARRATION, false, false, 70_000, 0, 0);
    }

    @Override
    public Binding binding() {
        var mode = http instanceof FakeProviderHttp ? SupplierMode.FAKE : SupplierMode.REAL;
        return new Binding(mode, ENDPOINT + "|" + sku.endpoint());
    }

    public Quote quote() {
        return ProviderInputs.quote(sku, input, clock.instant());
    }

    @Override
    public Submission submit(Permit permit, String canonical) {
        SupplierChecks.permit(sku, permit, canonicalInput, canonical, quote());
        String apiKey = credential();
        byte[] body = json.writeValueAsBytes(requestBody());
        ProviderHttp.Reply reply;
        try {
            reply = http.send(new ProviderHttp.Call("POST", ENDPOINT,
                    Map.of("content-type", "application/json", "x-goog-api-key", apiKey), body,
                    Duration.ofSeconds(240), MAX_REPLY_BYTES));
        } catch (ProviderHttp.Indeterminate e) {
            log.warn("Gemini TTS operation {} outcome unknown: {}", permit.operationId(), e.getMessage());
            return new Unknown();
        }
        return new Completed(result(permit, reply));
    }

    String credential() {
        return SupplierChecks.key(key, "[A-Za-z0-9_-]{20,128}");
    }

    Map<String, Object> requestBody() {
        List<Map<String, Object>> content = new ArrayList<>();
        for (var part : input.parts()) {
            content.add(Map.of("type", "text", "text", part.text(),
                    "annotations", List.of(Map.of("type", "speech_metadata", "style", part.style()))));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", sku.endpoint());
        body.put("input", List.of(Map.of("type", "user_input", "content", content)));
        body.put("response_format", Map.of("type", "audio"));
        body.put("generation_config", Map.of("speech_config", List.of(Map.of("voice", input.voice())),
                "max_output_tokens", input.maxOutputTokens()));
        body.put("store", false);
        return body;
    }

    private ProviderResult result(Permit permit, ProviderHttp.Reply reply) {
        String requestId = "gemini-op-" + permit.operationId();
        BigDecimal maximum = permit.quote().maximumAmount();
        if (reply.status() < 200 || reply.status() > 299) {
            // Documented as unbilled, but not yet reconciled with a real bill: settle at the reserved maximum.
            return failed(requestId, maximum, "http " + reply.status() + "; settled at reserved maximum");
        }
        JsonNode root;
        try {
            root = json.readTree(reply.body());
        } catch (RuntimeException e) {
            return failed(requestId, maximum, "unparseable reply; settled at reserved maximum");
        }
        JsonNode usage = root.path("usage");
        BigDecimal billed = usage.isObject() ? billed(usage) : null;
        BigDecimal amount = billed == null ? maximum : billed;
        String status = root.path("status").asString("");
        List<JsonNode> audio = new ArrayList<>();
        for (JsonNode step : root.path("steps")) {
            for (JsonNode c : step.path("content")) {
                if ("audio".equals(c.path("type").asString("")) && c.path("data").isString()) {
                    audio.add(c);
                }
            }
        }
        String evidence = (http instanceof FakeProviderHttp ? "FAKE transport; " : "")
                + "usage in=%s out=%s status=%s price=%s; console reconciliation pending".formatted(
                usage.path("total_input_tokens").asString("?"), usage.path("total_output_tokens").asString("?"),
                status, sku.priceVersion());
        if (sku.dispatchesUnderRiskAcceptance()) {
            // V2-05: the maximum charge is not verified; this send relied on the recorded user risk acceptance.
            evidence += "; maximum charge unverified, user risk accepted (" + sku.maximumChargeRisk().decisionRef() + ")";
        }
        if (!"completed".equals(status) || audio.size() != 1) {
            // H02: incomplete means truncated narration. It is an executed failure; nothing regenerates it.
            return failed(requestId, amount, evidence + "; " + (audio.size() != 1 ? "audio parts " + audio.size()
                    : "status " + status));
        }
        JsonNode part = audio.getFirst();
        String mime = part.path("mime_type").asString("");
        byte[] wav;
        try {
            wav = Base64.getDecoder().decode(part.path("data").asString());
        } catch (IllegalArgumentException e) {
            return failed(requestId, amount, evidence + "; invalid base64");
        }
        if (!mime.startsWith("audio/wav") || wav.length < 44 || wav.length > MAX_AUDIO_BYTES || !riffWave(wav)) {
            return failed(requestId, amount, evidence + "; audio is not a bounded WAV");
        }
        String fileSha = SupplierChecks.sha256(wav);
        Map<String, Object> lineage = new LinkedHashMap<>();
        lineage.put("schemaVersion", 1);
        lineage.put("provider", sku.namespace());
        lineage.put("sku", sku.sku());
        lineage.put("model", sku.endpoint());
        lineage.put("priceVersion", sku.priceVersion());
        lineage.put("voice", input.voice());
        lineage.put("language", input.language());
        lineage.put("operationId", permit.operationId());
        lineage.put("inputSha256", permit.inputSha256());
        lineage.put("parts", input.parts().stream().map(ProviderInputs.Part::segmentId).toList());
        lineage.put("inputTokens", usage.path("total_input_tokens").asLong(-1));
        lineage.put("outputTokens", usage.path("total_output_tokens").asLong(-1));
        lineage.put("mode", http instanceof FakeProviderHttp ? "FAKE" : "REAL");
        if (sku.dispatchesUnderRiskAcceptance()) {
            lineage.put("maximumCharge", "USER_RISK_ACCEPTED");
            lineage.put("maximumChargeDecisionRef", sku.maximumChargeRisk().decisionRef());
        }
        var payload = new Payload(Role.SOURCE_AUDIO, "audio/wav", wav.length, json.writeValueAsString(lineage),
                json.writeValueAsString(sku.rightsRecord(fileSha)), () -> new ByteArrayInputStream(wav));
        return new ProviderResult(new ExecutionProof(requestId, "audio-" + fileSha.substring(0, 32), amount,
                sku.currency(), evidence), List.of(payload));
    }

    private BigDecimal billed(JsonNode usage) {
        if (!usage.path("total_input_tokens").canConvertToLong() || !usage.path("total_output_tokens").canConvertToLong()) {
            return null;
        }
        long in = usage.path("total_input_tokens").asLong();
        long out = usage.path("total_output_tokens").asLong() + Math.max(0, usage.path("total_thought_tokens").asLong(0));
        if (in < 0 || out < 0) {
            return null;
        }
        return ProviderInputs.perMillion(in, sku.price(Unit.INPUT_TOKEN_PER_MILLION))
                .add(ProviderInputs.perMillion(out, sku.price(Unit.OUTPUT_TOKEN_PER_MILLION)))
                .setScale(6, RoundingMode.CEILING);
    }

    private ProviderResult failed(String requestId, BigDecimal amount, String evidence) {
        return new ProviderResult(new ExecutionProof(requestId, "failed-" + requestId, amount, sku.currency(),
                evidence.length() > 480 ? evidence.substring(0, 480) : evidence), List.of());
    }

    private static boolean riffWave(byte[] wav) {
        return wav[0] == 'R' && wav[1] == 'I' && wav[2] == 'F' && wav[3] == 'F'
                && wav[8] == 'W' && wav[9] == 'A' && wav[10] == 'V' && wav[11] == 'E';
    }

    @Override
    public Observation poll(JobId job) {
        // store:false leaves no supplier-side interaction to observe; recovery needs operator evidence.
        return new Observation(JobState.UNKNOWN, null);
    }

    @Override
    public ProviderResult retrieve(JobId job, RecoveryCharge charge, boolean evidenceOnly) {
        throw new ProviderBlocked("PROVIDER_NOT_RETRIEVABLE", "Gemini TTS results cannot be retrieved later");
    }
}
