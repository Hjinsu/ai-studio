package com.aistudio.production.media.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.MediaEffectPort.ProviderResult;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionMediaSupplier;
import com.aistudio.production.contract.ProductionMediaSupplier.Accepted;
import com.aistudio.production.contract.ProductionMediaSupplier.Completed;
import com.aistudio.production.contract.ProductionMediaSupplier.JobId;
import com.aistudio.production.contract.ProductionMediaSupplier.JobState;
import com.aistudio.production.contract.ProductionMediaSupplier.Output;
import com.aistudio.production.contract.ProductionMediaSupplier.Permit;
import com.aistudio.production.contract.ProductionMediaSupplier.Unknown;
import com.aistudio.production.media.provider.ApprovedSku.Unit;
import com.aistudio.production.media.storage.MediaMetadata;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Supplier contract tests against scripted HTTP replies. No network call is ever made. */
class SupplierContractTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    static final String GEMINI_KEY = "test-gemini-key-0123456789";
    static final String FAL_KEY = "keyid1234:secret5678";
    static final ApprovedSku.Rights RIGHTS = new ApprovedSku.Rights("supplier-terms-2026", "docs/evidence/terms",
            "operator", Instant.parse("2026-11-28T00:00:00Z"), "AI generated; supplier terms apply");

    /** Scripted transport: each call pops the next reply; an exception entry simulates a lost reply. */
    static final class ScriptedHttp implements ProviderHttp {
        final List<Call> calls = new ArrayList<>();
        final Deque<Object> replies = new ArrayDeque<>();

        ScriptedHttp reply(int status, String body) {
            replies.add(new Reply(status, "application/json", body.getBytes(StandardCharsets.UTF_8)));
            return this;
        }

        ScriptedHttp bytes(int status, byte[] body) {
            replies.add(new Reply(status, "application/octet-stream", body));
            return this;
        }

        ScriptedHttp lost() {
            replies.add(new Indeterminate("timeout", null));
            return this;
        }

        @Override
        public Reply send(Call call) throws Indeterminate {
            calls.add(call);
            Object next = replies.removeFirst();
            if (next instanceof Indeterminate e) {
                throw e;
            }
            return (Reply) next;
        }
    }

    static ApprovedSku tts(boolean verified, boolean reconciled) {
        return new ApprovedSku(true, "gemini", "gemini-3.8-flash-tts", Output.NARRATION, "gemini-3.8-flash-tts",
                "gemini-tts-2026-11", "USD", Map.of(Unit.INPUT_TOKEN_PER_MILLION, new BigDecimal("0.50"),
                        Unit.OUTPUT_TOKEN_PER_MILLION, new BigDecimal("9.00")),
                Instant.parse("2026-12-30T10:00:00Z"), verified, reconciled, RIGHTS, null);
    }

    static ApprovedSku flux() {
        return new ApprovedSku(true, "fal", "fal-ai/flux/schnell", Output.IMAGE, "fal-ai/flux/schnell", "fal-2026-11",
                "USD", Map.of(Unit.MEGAPIXEL, new BigDecimal("0.003")), Instant.parse("2026-12-30T10:00:00Z"), true,
                true, RIGHTS, "fal-ai/flux");
    }

    static ApprovedSku wan() {
        return new ApprovedSku(true, "fal", "wan/v2.6/image-to-video/flash", Output.IMAGE_TO_VIDEO,
                "wan/v2.6/image-to-video/flash", "fal-2026-11", "USD", Map.of(Unit.SECOND, new BigDecimal("0.05")),
                Instant.parse("2026-12-30T10:00:00Z"), true, true, RIGHTS, "wan/v2.6");
    }

    static String narration() {
        var parts = List.of(new ProviderInputs.Part("seg-1", "우주에서 커피를 쏟으면 어떻게 될까요?", "deadpan, curious"),
                new ProviderInputs.Part("seg-2", "<short pause> 정답은, 아무 데도 안 떨어집니다.", "dry punchline"));
        int bytes = ProviderInputs.Narration.sentBytes(parts);
        return PlanningJson.encode(new ProviderInputs.Narration(1, "gemini", "gemini-3.8-flash-tts",
                "gemini-tts-2026-11", "Puck", "ko-KR", bytes + 256, 1500, parts)).json();
    }

    static String image(int width, int height) {
        return PlanningJson.encode(new ProviderInputs.Image(1, "fal", "fal-ai/flux/schnell", "fal-2026-11", "s1",
                "Vertical 9:16, a deadpan astronaut drops a hammer", width, height, 4, 1001)).json();
    }

    static final byte[] FRAME = "png-start-frame".getBytes(StandardCharsets.UTF_8);

    static String video() {
        return PlanningJson.encode(new ProviderInputs.Video(1, "fal", "wan/v2.6/image-to-video/flash", "fal-2026-11",
                "s2", "Locked-off camera. The astronaut opens both hands.", "camera pan, zoom, text",
                SupplierChecks.sha256(FRAME), 5, "720p")).json();
    }

    static Permit permit(ProductionMediaSupplier.Quote quote, String input) {
        return new Permit(41, "media:41", CanonicalJson.sha256Hex(input), quote);
    }

    static byte[] wav(int samples) {
        ByteBuffer b = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + samples * 2).put("WAVE".getBytes(StandardCharsets.US_ASCII));
        b.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(24000).putInt(48000).putShort((short) 2).putShort((short) 16);
        b.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(samples * 2);
        return b.array();
    }

    static String interaction(String status, String audioBase64, int in, int out) {
        String content = audioBase64 == null ? "[]"
                : "[{\"type\":\"audio\",\"mime_type\":\"audio/wav\",\"data\":\"" + audioBase64 + "\"}]";
        return "{\"status\":\"" + status + "\",\"usage\":{\"total_input_tokens\":" + in + ",\"total_output_tokens\":"
                + out + ",\"total_thought_tokens\":0},\"steps\":[{\"type\":\"model_output\",\"content\":" + content
                + "}],\"object\":\"interaction\"}";
    }

    GeminiTtsSupplier gemini(ApprovedSku sku, ScriptedHttp http, String key) {
        return new GeminiTtsSupplier(sku, narration(), http, () -> key, JSON, CLOCK);
    }

    // ---------------------------------------------------------------- Gemini TTS

    @Test
    void ttsDispatchIsBlockedUntilMaximumChargeAndBillingEvidenceExist() {
        var http = new ScriptedHttp();
        assertThatThrownBy(() -> gemini(tts(false, false), http, GEMINI_KEY).quote())
                .isInstanceOfSatisfying(ProviderBlocked.class,
                        e -> assertThat(e.code()).isEqualTo("PROVIDER_MAX_CHARGE_UNVERIFIED"));
        assertThatThrownBy(() -> gemini(tts(true, false), http, GEMINI_KEY).quote())
                .isInstanceOfSatisfying(ProviderBlocked.class,
                        e -> assertThat(e.code()).isEqualTo("PROVIDER_BILLING_UNRECONCILED"));
        var expired = new GeminiTtsSupplier(tts(true, true), narration(), http, () -> GEMINI_KEY, JSON,
                Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), ZoneOffset.UTC));
        assertThatThrownBy(expired::quote).isInstanceOfSatisfying(ProviderBlocked.class,
                e -> assertThat(e.code()).isEqualTo("PROVIDER_PRICE_EXPIRED"));
        var noRights = new ApprovedSku(true, "gemini", "gemini-3.8-flash-tts", Output.NARRATION,
                "gemini-3.8-flash-tts", "gemini-tts-2026-11", "USD", tts(true, true).unitPrices(),
                Instant.parse("2026-12-30T10:00:00Z"), true, true, null, null);
        assertThatThrownBy(() -> gemini(noRights, http, GEMINI_KEY).quote())
                .isInstanceOfSatisfying(ProviderBlocked.class,
                        e -> assertThat(e.code()).isEqualTo("PROVIDER_RIGHTS_UNVERIFIED"));
        assertThat(http.calls).isEmpty();
    }

    @Test
    void ttsQuoteCoversBoundedInputAndExplicitOutputCap() {
        var quote = gemini(tts(true, true), new ScriptedHttp(), GEMINI_KEY).quote();
        var input = JSON.readValue(narration(), ProviderInputs.Narration.class);
        BigDecimal expected = new BigDecimal("0.50").multiply(BigDecimal.valueOf(input.maxInputTokens()))
                .add(new BigDecimal("9.00").multiply(BigDecimal.valueOf(1500)))
                .divide(BigDecimal.valueOf(1_000_000)).setScale(6, java.math.RoundingMode.CEILING);
        assertThat(quote.maximumAmount()).isEqualByComparingTo(expected);
        assertThat(quote.currency()).isEqualTo("USD");
        assertThat(quote.sku()).isEqualTo("gemini-3.8-flash-tts");
        assertThat(quote.validUntil()).isEqualTo(Instant.parse("2026-12-30T10:00:00Z"));
    }

    @Test
    void ttsSendsTheSpikeRequestShapeOnceAndReturnsTheSourceWav() {
        byte[] wav = wav(2400);
        var http = new ScriptedHttp().reply(200, interaction("completed", Base64.getEncoder().encodeToString(wav), 100, 697));
        var supplier = gemini(tts(true, true), http, GEMINI_KEY);
        var quote = supplier.quote();
        var submission = supplier.submit(permit(quote, narration()), narration());

        assertThat(http.calls).hasSize(1);
        var call = http.calls.getFirst();
        assertThat(call.uri().toString()).isEqualTo("https://generativelanguage.googleapis.com/v1beta/interactions");
        assertThat(call.headers()).containsEntry("x-goog-api-key", GEMINI_KEY);
        JsonNode body = JSON.readTree(call.body());
        assertThat(body.path("model").asString()).isEqualTo("gemini-3.8-flash-tts");
        assertThat(body.path("store").asBoolean(true)).isFalse();
        assertThat(body.path("response_format").path("type").asString()).isEqualTo("audio");
        assertThat(body.path("generation_config").path("speech_config").path(0).path("voice").asString()).isEqualTo("Puck");
        assertThat(body.path("generation_config").path("max_output_tokens").asInt()).isEqualTo(1500);
        var content = body.path("input").path(0).path("content");
        assertThat(body.path("input").path(0).path("type").asString()).isEqualTo("user_input");
        assertThat(content.size()).isEqualTo(2);
        assertThat(content.path(1).path("annotations").path(0).path("type").asString()).isEqualTo("speech_metadata");
        assertThat(content.path(1).path("annotations").path(0).path("style").asString()).isEqualTo("dry punchline");

        assertThat(submission).isInstanceOf(Completed.class);
        ProviderResult result = ((Completed) submission).result();
        assertThat(result.payloads()).singleElement().satisfies(p -> {
            assertThat(p.role()).isEqualTo(Role.SOURCE_AUDIO);
            assertThat(p.mimeType()).isEqualTo("audio/wav");
            MediaMetadata.require(p, JSON);
        });
        // 100 x 0.50 / 1M + 697 x 9.00 / 1M
        assertThat(result.proof().amount()).isEqualByComparingTo("0.006323");
        assertThat(result.proof().currency()).isEqualTo("USD");
        assertThat(result.proof().evidenceReference()).contains("reconciliation pending");
        assertThat(result.proof().evidenceReference()).doesNotContain(GEMINI_KEY);
    }

    @Test
    void truncatedNarrationIsAnExecutedFailureWithItsBilledUsage() {
        byte[] wav = wav(2400);
        var http = new ScriptedHttp().reply(200, interaction("incomplete", Base64.getEncoder().encodeToString(wav), 100, 244));
        var supplier = gemini(tts(true, true), http, GEMINI_KEY);
        var result = ((Completed) supplier.submit(permit(supplier.quote(), narration()), narration())).result();
        assertThat(result.payloads()).isEmpty();
        assertThat(result.proof().amount()).isEqualByComparingTo("0.002246");
        assertThat(result.proof().evidenceReference()).contains("incomplete");
        assertThat(http.calls).hasSize(1);
    }

    @Test
    void lostTtsReplyIsUnknownAndNeverResent() {
        var http = new ScriptedHttp().lost();
        var supplier = gemini(tts(true, true), http, GEMINI_KEY);
        assertThat(supplier.submit(permit(supplier.quote(), narration()), narration())).isInstanceOf(Unknown.class);
        assertThat(http.calls).hasSize(1);
        assertThat(supplier.poll(new JobId("gemini", "x")).state()).isEqualTo(JobState.UNKNOWN);
        assertThatThrownBy(() -> supplier.retrieve(new JobId("gemini", "x"), ProductionMediaSupplier.RecoveryCharge.fromQuote(supplier.quote()), false)).isInstanceOf(ProviderBlocked.class);
        assertThat(http.calls).hasSize(1);
    }

    @Test
    void ttsWithoutSufficientExecutionAndUsageEvidenceStaysUnknown() {
        for (var http : List.of(new ScriptedHttp().reply(500, "{\"error\":{\"code\":500}}"),
                new ScriptedHttp().reply(200, "{"),
                new ScriptedHttp().reply(200, "{\"status\":\"completed\"}"),
                new ScriptedHttp().reply(200, interaction("unexpected", "", 100, 244)))) {
            var supplier = gemini(tts(true, true), http, GEMINI_KEY);
            assertThat(supplier.submit(permit(supplier.quote(), narration()), narration())).isInstanceOf(Unknown.class);
            assertThat(http.calls).hasSize(1);
        }
    }

    @Test
    void ttsRefusesBeforeSendingWhenPermitOrCredentialDoesNotMatch() {
        var http = new ScriptedHttp();
        var supplier = gemini(tts(true, true), http, GEMINI_KEY);
        var quote = supplier.quote();
        var low = new ProductionMediaSupplier.Quote(quote.sku(), quote.priceVersion(), quote.currency(),
                quote.maximumAmount().subtract(new BigDecimal("0.000001")), quote.validUntil());
        assertThatThrownBy(() -> supplier.submit(permit(low, narration()), narration()))
                .isInstanceOfSatisfying(ProviderBlocked.class, e -> assertThat(e.code()).isEqualTo("PROVIDER_PERMIT_MISMATCH"));
        assertThatThrownBy(() -> supplier.submit(new Permit(1, "k", "0".repeat(64), quote), narration()))
                .isInstanceOf(ProviderBlocked.class);
        assertThatThrownBy(() -> supplier.submit(permit(quote, narration()), narration() + " "))
                .isInstanceOf(ProviderBlocked.class);
        var keyless = gemini(tts(true, true), http, null);
        assertThatThrownBy(() -> keyless.submit(permit(quote, narration()), narration()))
                .isInstanceOfSatisfying(ProviderBlocked.class,
                        e -> assertThat(e.code()).isEqualTo("PROVIDER_CREDENTIAL_UNAVAILABLE"));
        assertThat(http.calls).isEmpty();
    }

    @Test
    void ttsAcceptsADottedGoogleKeyAndStillRefusesMalformedKeys() {
        var http = new ScriptedHttp();
        String dotted = "AQ." + "Ab8RN6" + "x".repeat(44);
        assertThat(gemini(tts(true, true), http, dotted).credential()).isEqualTo(dotted);
        for (String bad : new String[] {"AQ.short", "AQ." + "x".repeat(20) + " y", "AQ." + "x".repeat(20) + "\n",
                "AQ:" + "x".repeat(30), "AQ." + "x".repeat(20) + "/", "x".repeat(129), ""}) {
            assertThatThrownBy(() -> gemini(tts(true, true), http, bad).credential()).as(bad)
                    .isInstanceOfSatisfying(ProviderBlocked.class,
                            e -> assertThat(e.code()).isEqualTo("PROVIDER_CREDENTIAL_UNAVAILABLE"));
        }
        assertThat(http.calls).isEmpty();
    }

    @Test
    void narrationInputBoundsRejectAnUnderstatedInputTokenCap() {
        var parts = List.of(new ProviderInputs.Part("seg-1", "가".repeat(100), "deadpan"));
        assertThatThrownBy(() -> new ProviderInputs.Narration(1, "gemini", "gemini-3.8-flash-tts", "v", "Puck", "ko-KR",
                300, 1500, parts)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new ProviderInputs.Narration(1, "gemini", "gemini-3.8-flash-tts", "v", "Puck", "ko-KR",
                300 + 7 + 256, 1500, parts).maxInputTokens()).isEqualTo(563);
    }

    // ---------------------------------------------------------------- fal FLUX / Wan

    static String accepted(String app, String id) {
        return "{\"request_id\":\"" + id + "\",\"status_url\":\"https://queue.fal.run/" + app + "/requests/" + id
                + "/status\",\"response_url\":\"https://queue.fal.run/" + app + "/requests/" + id + "\"}";
    }

    static final String JOB = "0f6c1a2b-3c4d-4e5f-8a9b-0123456789ab";

    @Test
    void acceptedFalJobSettlesAfterExpiryUsingTheExactBillingEvent() {
        var sku = flux();
        var http = new ScriptedHttp().reply(200, accepted("fal-ai/flux", JOB))
                .reply(200, "{\"status\":\"COMPLETED\"}").reply(200, "{\"status\":\"COMPLETED\"}")
                .reply(200, billed("fal-ai/flux/schnell", 1200000));
        var input = image(720, 1280);
        String inferenceKey = "fal_sk_" + "mock-inference-key";
        String billingKey = "fal_sk_" + "mock-billing-key";
        var original = new FalQueueSupplier(sku, input, http, () -> inferenceKey, () -> billingKey, JSON, CLOCK, null);
        var quote = original.quote();
        var job = ((Accepted) original.submit(permit(quote, input), input)).jobId();
        var expired = new FalQueueSupplier(sku, input, http, () -> inferenceKey, () -> billingKey, JSON,
                Clock.fixed(sku.validUntil().plusSeconds(1), ZoneOffset.UTC), null);
        assertThatThrownBy(expired::quote).isInstanceOfSatisfying(ProviderBlocked.class,
                e -> assertThat(e.code()).isEqualTo("PROVIDER_PRICE_EXPIRED"));
        assertThat(expired.poll(job).state()).isEqualTo(JobState.SUCCEEDED);
        var recovery = expired.retrieve(job, ProductionMediaSupplier.RecoveryCharge.fromQuote(quote), true);
        assertThat(recovery.payloads()).isEmpty();
        assertThat(recovery.proof().amount()).isEqualByComparingTo("0.0012");
        assertThat(recovery.proof().currency()).isEqualTo(quote.currency());
        assertThat(http.calls).extracting(ProviderHttp.Call::method).containsExactly("POST", "GET", "GET", "GET");
        assertThat(http.calls.getFirst().headers()).containsEntry("authorization", "Key " + inferenceKey);
        assertThat(http.calls.getLast().headers()).containsEntry("authorization", "Key " + billingKey);
    }

    @Test
    void fluxSubmitsOnceAndReturnsTheQueueJob() {
        var http = new ScriptedHttp().reply(200, accepted("fal-ai/flux", JOB));
        var supplier = new FalQueueSupplier(flux(), image(720, 1280), http, () -> FAL_KEY, JSON, CLOCK, null);
        var quote = supplier.quote();
        assertThat(quote.maximumAmount()).isEqualByComparingTo("0.003"); // 0.92 MP rounds up to 1 MP
        var submission = supplier.submit(permit(quote, image(720, 1280)), image(720, 1280));
        assertThat(submission).isEqualTo(new Accepted(new JobId("fal", JOB)));
        var call = http.calls.getFirst();
        assertThat(call.uri().toString()).isEqualTo("https://queue.fal.run/fal-ai/flux/schnell");
        assertThat(call.headers()).containsEntry("authorization", "Key " + FAL_KEY);
        JsonNode body = JSON.readTree(call.body());
        assertThat(body.path("image_size").path("width").asInt()).isEqualTo(720);
        assertThat(body.path("image_size").path("height").asInt()).isEqualTo(1280);
        assertThat(body.path("num_images").asInt()).isEqualTo(1);
        assertThat(body.path("num_inference_steps").asInt()).isEqualTo(4);
        assertThat(body.path("output_format").asString()).isEqualTo("png");
        assertThat(body.path("seed").asLong()).isEqualTo(1001);
    }

    @Test
    void fluxBillsMegapixelsRoundedUp() {
        var supplier = new FalQueueSupplier(flux(), image(1088, 1920), new ScriptedHttp(), () -> FAL_KEY, JSON, CLOCK, null);
        assertThat(supplier.quote().maximumAmount()).isEqualByComparingTo("0.009"); // 2.09 MP -> 3 MP
    }

    @Test
    void unapprovedQueueUrlsKeepTheJobUnknown() {
        var http = new ScriptedHttp().reply(200, accepted("fal-ai/flux/schnell", JOB));
        var supplier = new FalQueueSupplier(flux(), image(720, 1280), http, () -> FAL_KEY, JSON, CLOCK, null);
        assertThat(supplier.submit(permit(supplier.quote(), image(720, 1280)), image(720, 1280)))
                .isInstanceOf(Unknown.class);
        var lost = new ScriptedHttp().lost();
        var other = new FalQueueSupplier(flux(), image(720, 1280), lost, () -> FAL_KEY, JSON, CLOCK, null);
        assertThat(other.submit(permit(other.quote(), image(720, 1280)), image(720, 1280))).isInstanceOf(Unknown.class);
        assertThat(lost.calls).hasSize(1);
    }

    @Test
    void falRejectionWithoutExecutionAndBillingEvidenceStaysUnknown() {
        var http = new ScriptedHttp().reply(422, "{\"detail\":\"invalid\"}");
        var supplier = new FalQueueSupplier(flux(), image(720, 1280), http, () -> FAL_KEY, JSON, CLOCK, null);
        String input = image(720, 1280);
        assertThat(supplier.submit(permit(supplier.quote(), input), input)).isInstanceOf(Unknown.class);
        assertThat(http.calls).hasSize(1);
    }

    @Test
    void aKnownFalJobWithTerminalErrorProvidesNoSettlement() {
        var http = new ScriptedHttp().reply(200, "{\"status\":\"COMPLETED\",\"error\":\"boom\"}");
        var supplier = new FalQueueSupplier(flux(), image(720, 1280), http, () -> FAL_KEY, JSON, CLOCK, null);
        var charge = ProductionMediaSupplier.RecoveryCharge.fromQuote(supplier.quote());
        assertThatThrownBy(() -> supplier.retrieve(new JobId("fal", JOB), charge, false))
                .isInstanceOf(IllegalStateException.class);
        assertThat(http.calls).singleElement().satisfies(call -> assertThat(call.method()).isEqualTo("GET"));
    }

    @Test
    void pollOnlyReadsTheSameJob() {
        var http = new ScriptedHttp().reply(200, "{\"status\":\"IN_QUEUE\"}").reply(200, "{\"status\":\"COMPLETED\"}")
                .reply(200, "{\"status\":\"COMPLETED\",\"error\":\"boom\"}").reply(404, "{}").lost();
        var supplier = new FalQueueSupplier(flux(), image(720, 1280), http, () -> FAL_KEY, JSON, CLOCK, null);
        var job = new JobId("fal", JOB);
        var pending = supplier.poll(job);
        assertThat(pending.state()).isEqualTo(JobState.PENDING);
        assertThat(pending.nextPollAt()).isEqualTo(NOW.plusSeconds(3));
        assertThat(supplier.poll(job).state()).isEqualTo(JobState.SUCCEEDED);
        assertThat(supplier.poll(job).state()).isEqualTo(JobState.FAILED);
        assertThat(supplier.poll(job).state()).isEqualTo(JobState.UNKNOWN);
        assertThatThrownBy(() -> supplier.poll(job)).isInstanceOf(IllegalStateException.class);
        assertThat(http.calls).allSatisfy(c -> {
            assertThat(c.method()).isEqualTo("GET");
            assertThat(c.uri().toString()).isEqualTo("https://queue.fal.run/fal-ai/flux/requests/" + JOB + "/status");
        });
        assertThatThrownBy(() -> supplier.poll(new JobId("other", JOB))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void missingBillingCredentialBlocksDispatchBeforeTransport() {
        var http = new ScriptedHttp();
        String input = image(720, 1280);
        var supplier = new FalQueueSupplier(flux(), input, http, () -> FAL_KEY, () -> null, JSON, CLOCK, null);
        assertThatThrownBy(() -> supplier.submit(permit(supplier.quote(), input), input))
                .isInstanceOf(ProviderBlocked.class);
        assertThat(http.calls).isEmpty();
    }
    private static String billed(String endpoint, long nanos) {
        return JSON.writeValueAsString(Map.of("billing_events", List.of(Map.of("request_id", JOB,
                "endpoint_id", endpoint, "cost_estimate_nano_usd", nanos)), "has_more", false));
    }

    @Test
    void successfulQueueJobWithoutMatchingBillCannotSettle() {
        for (String reply : List.of("{\"billing_events\":[],\"has_more\":false}",
                billed("other/model", 1000), billed("fal-ai/flux/schnell", 1000).replace(JOB, "another-id"),
                billed("fal-ai/flux/schnell", 1000).replace("false", "true"))) {
            var http = new ScriptedHttp().reply(200, "{\"status\":\"COMPLETED\"}").reply(200, reply);
            var supplier = new FalQueueSupplier(flux(), image(720, 1280), http, () -> FAL_KEY, JSON, CLOCK, null);
            var charge = ProductionMediaSupplier.RecoveryCharge.fromQuote(supplier.quote());
            assertThatThrownBy(() -> supplier.retrieve(new JobId("fal", JOB), charge, false))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(http.calls).extracting(ProviderHttp.Call::method).containsExactly("GET", "GET");
            assertThat(http.calls.get(1).uri().toString()).isEqualTo(
                    "https://api.fal.ai/v1/models/billing-events?endpoint_id=fal-ai%2Fflux%2Fschnell&request_id="
                            + JOB + "&limit=2");
        }
    }

    @Test
    void fluxResultIsDownloadedOnlyFromTheApprovedMediaHost() throws IOException {
        byte[] png = "png-bytes".getBytes(StandardCharsets.UTF_8);
        String result = "{\"images\":[{\"url\":\"https://v3b.fal.media/files/a.png\",\"width\":720,\"height\":1280,"
                + "\"content_type\":\"image/png\"}],\"seed\":1001,\"has_nsfw_concepts\":[false]}";
        var http = new ScriptedHttp().reply(200, "{\"status\":\"COMPLETED\"}")
                .reply(200, billed("fal-ai/flux/schnell", 1200000)).reply(200, result).bytes(200, png);
        var supplier = new FalQueueSupplier(flux(), image(720, 1280), http, () -> FAL_KEY, JSON, CLOCK, null);
        var retrieved = supplier.retrieve(new JobId("fal", JOB), ProductionMediaSupplier.RecoveryCharge.fromQuote(supplier.quote()), false);
        assertThat(retrieved.payloads()).singleElement().satisfies(p -> {
            assertThat(p.role()).isEqualTo(Role.SOURCE_IMAGE);
            MediaMetadata.require(p, JSON);
        });
        try (var in = retrieved.payloads().getFirst().content().open()) {
            assertThat(in.readAllBytes()).isEqualTo(png);
        }
        assertThat(http.calls.get(3).headers()).doesNotContainKey("authorization");
        assertThat(retrieved.proof().amount()).isEqualByComparingTo("0.0012");

        String foreign = result.replace("v3b.fal.media", "evil.example.com");
        var redirected = new ScriptedHttp().reply(200, "{\"status\":\"COMPLETED\"}").reply(200, billed("fal-ai/flux/schnell", 1200000)).reply(200, foreign);
        var other = new FalQueueSupplier(flux(), image(720, 1280), redirected, () -> FAL_KEY, JSON, CLOCK, null);
        assertThatThrownBy(() -> other.retrieve(new JobId("fal", JOB), ProductionMediaSupplier.RecoveryCharge.fromQuote(other.quote()), false)).isInstanceOf(IllegalStateException.class);
        assertThat(redirected.calls).hasSize(3);
    }

    @Test
    void fluxResultWithWrongShapeOrSafetyFlagIsAnExecutedFailure() {
        String landscape = "{\"images\":[{\"url\":\"https://v3b.fal.media/a.png\",\"width\":1280,\"height\":720,"
                + "\"content_type\":\"image/png\"}],\"has_nsfw_concepts\":[false]}";
        String flagged = "{\"images\":[{\"url\":\"https://v3b.fal.media/a.png\",\"width\":720,\"height\":1280,"
                + "\"content_type\":\"image/png\"}],\"has_nsfw_concepts\":[true]}";
        for (String reply : List.of(landscape, flagged)) {
            var http = new ScriptedHttp().reply(200, "{\"status\":\"COMPLETED\"}")
                .reply(200, billed("fal-ai/flux/schnell", 1200000)).reply(200, reply);
            var supplier = new FalQueueSupplier(flux(), image(720, 1280), http, () -> FAL_KEY, JSON, CLOCK, null);
            var result = supplier.retrieve(new JobId("fal", JOB), ProductionMediaSupplier.RecoveryCharge.fromQuote(supplier.quote()), false);
            assertThat(result.payloads()).isEmpty();
            assertThat(http.calls).hasSize(3);
        }
    }

    private static final byte[] PNG_FRAME = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jY1sAAAAASUVORK5CYII=");

    @Test
    void longCatBindsFrameCountToQuoteAndQueuePayload() {
        var sku = verifiedGeneration(ProviderInputs.LONGCAT, Output.IMAGE_TO_VIDEO, "fal-ai/longcat-video",
                Map.of(), Map.of(181, 185));
        var input = new ProviderInputs.LongCatVideo(1, "fal", sku.sku(), sku.priceVersion(), "shot", "The ball rolls",
                SupplierChecks.sha256(PNG_FRAME), 181, 30);
        String encoded = PlanningJson.encode(input).json();
        var http = new ScriptedHttp().reply(200, accepted(sku.queueAppPath(), JOB))
                .reply(200, "{\"status\":\"COMPLETED\"}")
                .reply(200, billed(sku.endpoint(), 60000000))
                .reply(200, "{\"video\":{\"url\":\"https://v3b.fal.media/files/v.mp4\"}}")
                .bytes(200, new byte[] {0, 0, 0, 16, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 0, 0});
        var supplier = new FalQueueSupplier(sku, encoded, http, () -> FAL_KEY, JSON, CLOCK, hash -> PNG_FRAME);
        var quote = supplier.quote();
        assertThat(quote.maximumAmount()).isEqualByComparingTo("0.061667");
        assertThat(supplier.submit(permit(quote, encoded), encoded)).isInstanceOf(Accepted.class);
        var body = JSON.readTree(http.calls.getFirst().body());
        assertThat(body.path("num_frames").asInt()).isEqualTo(181);
        assertThat(body.path("fps").asInt()).isEqualTo(30);
        assertThat(body.has("duration")).isFalse();
        var result = supplier.retrieve(new JobId("fal", JOB), ProductionMediaSupplier.RecoveryCharge.fromQuote(quote), false);
        assertThat(result.proof().amount()).isEqualByComparingTo("0.06");
        assertThat(result.payloads()).singleElement().satisfies(payload ->
                assertThat(JSON.readTree(payload.lineageJson()).path("requestedFrames").asInt()).isEqualTo(181));

        var unpriced = new ProviderInputs.LongCatVideo(1, "fal", sku.sku(), sku.priceVersion(), "shot", "The ball rolls",
                input.startFrameSha256(), 182, 30);
        assertThatThrownBy(() -> ProviderInputs.quote(sku, unpriced, CLOCK.instant()))
                .isInstanceOfSatisfying(ProviderBlocked.class,
                        error -> assertThat(error.code()).isEqualTo("PROVIDER_PRICE_UNIT_MISSING"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void kleinUsesAnExactPricedRenditionAndOnlyTheFrozenReferences(boolean edit) throws java.io.IOException {
        String endpoint = edit ? ProviderInputs.KLEIN_EDIT : ProviderInputs.KLEIN_TEXT;
        var sku = verifiedGeneration(endpoint, Output.IMAGE, "blackforestlabs/flux-3",
                Map.of("1280x720", new BigDecimal("0.014")), Map.of());
        var input = new ProviderInputs.KleinImage(1, "fal", endpoint, sku.priceVersion(), "shot", "A ball",
                1280, 720, edit ? List.of(SupplierChecks.sha256(PNG_FRAME)) : List.of());
        String encoded = PlanningJson.encode(input).json();
        var png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(1280, 720,
                java.awt.image.BufferedImage.TYPE_INT_RGB), "png", png);
        var http = new ScriptedHttp().reply(200, accepted(sku.queueAppPath(), JOB))
                .reply(200, "{\"status\":\"COMPLETED\"}").reply(200, billed(endpoint, 14000000))
                .reply(200, "{\"images\":[{\"url\":\"https://v3b.fal.media/files/a.png\"}],\"has_nsfw_concepts\":[false]}")
                .bytes(200, png.toByteArray());
        var supplier = new FalQueueSupplier(sku, encoded, http, () -> FAL_KEY, JSON, CLOCK, hash -> PNG_FRAME);
        var quote = supplier.quote();
        assertThat(quote.maximumAmount()).isEqualByComparingTo("0.014");
        assertThat(supplier.submit(permit(quote, encoded), encoded)).isInstanceOf(Accepted.class);
        var body = JSON.readTree(http.calls.getFirst().body());
        assertThat(body.path("image_size").path("width").asInt()).isEqualTo(1280);
        assertThat(body.path("image_size").path("height").asInt()).isEqualTo(720);
        assertThat(body.has("image_urls")).isEqualTo(edit);
        if (edit) {
            assertThat(body.path("image_urls").get(0).asString())
                    .isEqualTo("data:image/png;base64," + Base64.getEncoder().encodeToString(PNG_FRAME));
        }

        assertThat(supplier.retrieve(new JobId("fal", JOB),
                ProductionMediaSupplier.RecoveryCharge.fromQuote(quote), false).payloads()).hasSize(1);
        var excessive = new ProviderInputs.KleinImage(1, "fal", endpoint, sku.priceVersion(), "shot", "x".repeat(33),
                1280, 720, input.referenceSha256());
        assertThatThrownBy(() -> ProviderInputs.quote(sku, excessive, CLOCK.instant()))
                .isInstanceOfSatisfying(ProviderBlocked.class,
                        error -> assertThat(error.code()).isEqualTo("PROVIDER_PROMPT_LENGTH"));
    }

    private static ApprovedSku verifiedGeneration(String endpoint, Output output, String app,
            Map<String, BigDecimal> imagePrices, Map<Integer, Integer> frameBounds) {
        return new ApprovedSku(true, "fal", endpoint, output, endpoint, "fixture-price", "USD",
                Map.of(Unit.SECOND, new BigDecimal("0.01")), CLOCK.instant().plusSeconds(3600), true, true,
                RIGHTS, app, null, new ApprovedSku.GenerationBounds(32, imagePrices, frameBounds));
    }

    @Test
    void wanSendsTheVerifiedStartFrameWithAudioAndExpansionOff() {
        var http = new ScriptedHttp().reply(200, accepted("wan/v2.6", JOB));
        var supplier = new FalQueueSupplier(wan(), video(), http, () -> FAL_KEY, JSON, CLOCK, sha -> FRAME);
        var quote = supplier.quote();
        assertThat(quote.maximumAmount()).isEqualByComparingTo("0.25");
        assertThat(supplier.capability().output()).isEqualTo(Output.IMAGE_TO_VIDEO);
        assertThat(supplier.submit(permit(quote, video()), video())).isInstanceOf(Accepted.class);
        JsonNode body = JSON.readTree(http.calls.getFirst().body());
        assertThat(http.calls.getFirst().uri().toString()).isEqualTo("https://queue.fal.run/wan/v2.6/image-to-video/flash");
        assertThat(body.path("image_url").asString())
                .isEqualTo("data:image/png;base64," + Base64.getEncoder().encodeToString(FRAME));
        assertThat(body.path("generate_audio").asBoolean(true)).isFalse();
        assertThat(body.path("enable_prompt_expansion").asBoolean(true)).isFalse();
        assertThat(body.path("multi_shots").asBoolean(true)).isFalse();
        assertThat(body.path("duration").asString()).isEqualTo("5");
        assertThat(body.path("resolution").asString()).isEqualTo("720p");
        assertThat(body.has("aspect_ratio")).isFalse();

        var tampered = new ScriptedHttp();
        var bad = new FalQueueSupplier(wan(), video(), tampered, () -> FAL_KEY, JSON, CLOCK, sha -> "other".getBytes());
        assertThatThrownBy(() -> bad.submit(permit(bad.quote(), video()), video()))
                .isInstanceOfSatisfying(ProviderBlocked.class,
                        e -> assertThat(e.code()).isEqualTo("PROVIDER_START_FRAME_UNAVAILABLE"));
        assertThat(tampered.calls).isEmpty();
    }

    @Test
    void wanResultIsTheSourceVideo() {
        byte[] mp4 = "mp4-bytes".getBytes(StandardCharsets.UTF_8);
        String result = "{\"video\":{\"url\":\"https://v3b.fal.media/files/v.mp4\",\"content_type\":\"video/mp4\","
                + "\"width\":720,\"height\":1280,\"fps\":30,\"duration\":5,\"num_frames\":150},\"seed\":4}";
        var http = new ScriptedHttp().reply(200, "{\"status\":\"COMPLETED\"}")
                .reply(200, billed("wan/v2.6/image-to-video/flash", 125000000)).reply(200, result).bytes(200, mp4);
        var supplier = new FalQueueSupplier(wan(), video(), http, () -> FAL_KEY, JSON, CLOCK, sha -> FRAME);
        var retrieved = supplier.retrieve(new JobId("fal", JOB), ProductionMediaSupplier.RecoveryCharge.fromQuote(supplier.quote()), false);
        assertThat(retrieved.payloads()).singleElement().satisfies(p -> {
            assertThat(p.role()).isEqualTo(Role.SOURCE_VIDEO);
            assertThat(JSON.readTree(p.lineageJson()).path("startFrameSha256").asString()).isEqualTo(SupplierChecks.sha256(FRAME));
            MediaMetadata.require(p, JSON);
        });
        assertThat(retrieved.proof().amount()).isEqualByComparingTo("0.125");
    }

    @Test
    void recoveringWanFilesDoesNotQueryBillingAgainOrAcceptAnotherJobsProof() {
        String result = """
                {"video":{"url":"https://v3b.fal.media/files/v.mp4","content_type":"video/mp4",
                 "width":720,"height":1280,"fps":30,"duration":5}}
                """;
        var http = new ScriptedHttp().reply(200, result).bytes(200, new byte[] {1, 2, 3});
        var supplier = new FalQueueSupplier(wan(), video(), http, () -> FAL_KEY, JSON, CLOCK, null);
        var job = new JobId("fal", JOB);
        var charge = ProductionMediaSupplier.RecoveryCharge.fromQuote(supplier.quote());
        var proof = new com.aistudio.production.contract.MediaEffectPort.ExecutionProof("fal-" + JOB, "result",
                new BigDecimal("0.125"), "USD", "committed charge");
        assertThatThrownBy(() -> supplier.videoWithCommittedCharge(new JobId("fal", "another-job"), charge, proof))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(http.calls).isEmpty();
        assertThat(supplier.videoWithCommittedCharge(job, charge, proof).payloads()).hasSize(1);
        assertThat(http.calls).hasSize(2).allSatisfy(call -> assertThat(call.method()).isEqualTo("GET"));
        assertThat(http.calls).noneMatch(call -> call.uri().getPath().contains("billing"));
    }

    @Test
    void registryRefusesTextToVideoAndUnapprovedSkus() {
        var t2v = new ApprovedSku(true, "fal", "wan/v2.6/text-to-video", Output.TEXT_TO_VIDEO, "wan/v2.6/text-to-video",
                "fal-2026-11", "USD", Map.of(Unit.SECOND, new BigDecimal("0.10")), Instant.parse("2026-12-30T10:00:00Z"),
                true, true, RIGHTS, "wan/v2.6");
        var registry = new MediaSuppliers(List.of(tts(true, true), flux(), wan(), t2v), new ScriptedHttp(),
                () -> GEMINI_KEY, () -> FAL_KEY, JSON, CLOCK);
        String textToVideo = image(720, 1280).replace("fal-ai/flux/schnell", "wan/v2.6/text-to-video");
        assertThatThrownBy(() -> registry.bind(textToVideo, null)).isInstanceOfSatisfying(ProviderBlocked.class,
                e -> assertThat(e.code()).isEqualTo("PROVIDER_T2V_DISABLED"));
        assertThatThrownBy(() -> registry.bind(image(720, 1280).replace("fal-ai/flux/schnell", "fal-ai/nano-banana"), null))
                .isInstanceOfSatisfying(ProviderBlocked.class,
                        e -> assertThat(e.code()).isEqualTo("PROVIDER_SKU_UNAPPROVED"));
        assertThat(registry.bind(narration(), null)).isInstanceOf(GeminiTtsSupplier.class);
        assertThat(registry.quote(video(), sha -> FRAME).maximumAmount()).isEqualByComparingTo("0.25");
        var defaults = new ProviderProperties(null, null, null);
        assertThat(defaults.skus()).isEmpty();
        assertThat(defaults.geminiKeyEnv()).isEqualTo("GEMINI_API_KEY");
    }
}
