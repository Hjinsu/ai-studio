package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.aistudio.budget.ExchangeRateService;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionMediaSupplier.Output;
import com.aistudio.production.contract.ProductionSpec.Character;
import com.aistudio.production.contract.ProductionSpec.Reference;
import com.aistudio.production.contract.ProductionSpec.Shot;
import com.aistudio.production.contract.ProductionSpec.View;
import com.aistudio.production.cost.EffectAttemptService;
import com.aistudio.production.cost.EffectAttemptService.Observation;
import com.aistudio.production.media.provider.ApprovedSku;
import com.aistudio.production.media.provider.ApprovedSku.Unit;
import com.aistudio.production.media.provider.MediaSuppliers;
import com.aistudio.production.media.provider.ProviderBlocked;
import com.aistudio.production.media.provider.ProviderHttp;
import com.aistudio.production.media.provider.ProviderInputs;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * V2-05C-IMPL6: the {@code fal-ai/nano-banana-2/edit} scene image route against scripted HTTP replies. No network call
 * is ever made; the reference files are generated images, never the character originals.
 */
class NanoBananaSceneImagesTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-03T00:00:00Z");
    private static final String FAL_KEY = "keyid1234:secret5678";
    private static final String BILLING_KEY = "admin1234:billing5678";
    private static final String JOB = "req-0123456789abcdef";
    private static final StepOwner OWNER = new StepOwner(7, 70, "it", 1);
    private static final long OP = 4242;
    private static final ApprovedSku.Rights RIGHTS = new ApprovedSku.Rights("supplier-terms-2026",
            "docs/evidence/terms", "operator", Instant.parse("2026-12-01T00:00:00Z"), "AI generated; supplier terms apply");
    private static final byte[] FRONT = png(512, 768, 0x3366cc);
    private static final byte[] SIDE = png(512, 768, 0x88aa22);
    private static final List<Reference> REFERENCES = List.of(
            new Reference("NOVA", "1.1", View.FRONT, "front.png", FixtureCatalog.sha256(FRONT), true),
            new Reference("NOVA", "1.1", View.SIDE, "side.png", FixtureCatalog.sha256(SIDE), true));
    private static final Shot SHOT = new Shot("A", List.of("S1"), "NOVA stands on a rooftop at dusk, wide shot",
            "NOVA looks up", List.of(new Character("NOVA", "1.1", View.FRONT, "stands", "looks up")),
            List.of("mouth", "text"), 0);

    private final Scripted http = new Scripted();
    private final EffectAttemptService attempts = mock(EffectAttemptService.class);
    private final ExchangeRateService rates = mock(ExchangeRateService.class);
    private final Map<String, byte[]> files = new HashMap<>();
    private Supplier<String> billingKey;
    private List<ApprovedSku> approved;

    static ApprovedSku nano() {
        return nano("fal-2026-12", "0.08", Instant.parse("2026-12-30T00:00:00Z"));
    }

    static ApprovedSku nano(String priceVersion, String price, Instant validUntil) {
        return new ApprovedSku(true, "fal", ProviderInputs.NANO_BANANA_EDIT, Output.IMAGE, ProviderInputs.NANO_BANANA_EDIT,
                priceVersion, "USD", Map.of(Unit.IMAGE, new BigDecimal(price)), validUntil, true, true, RIGHTS,
                "fal-ai/nano-banana-2");
    }

    @BeforeEach
    void setUp() {
        files.put(REFERENCES.get(0).sha256(), FRONT);
        files.put(REFERENCES.get(1).sha256(), SIDE);
        billingKey = () -> BILLING_KEY;
        approved = List.of(nano());
        when(rates.productionMaximumKrw(any(), any())).thenAnswer(call -> ((BigDecimal) call.getArgument(1))
                .multiply(new BigDecimal("1500")).setScale(6, RoundingMode.CEILING));
        when(attempts.imageJob(any(), eq(OP))).thenReturn(new EffectAttemptService.ImageJob(JOB, "a".repeat(64)));
        when(attempts.dispatchPrice(any(), eq(OP))).thenReturn(dispatched("fal-2026-12"));
    }

    private NanoBananaSceneImages images() {
        var suppliers = new MediaSuppliers(approved, http, () -> "unused-gemini-0000", () -> FAL_KEY, billingKey,
                JSON, Clock.fixed(NOW, ZoneOffset.UTC));
        return new NanoBananaSceneImages(suppliers, attempts, rates, (Reference ref) -> files.get(ref.sha256()));
    }

    @Test
    void oneEditIsSentWithTheVerifiedReferencesAndTheScenePrompt() {
        var prepared = images().prepare(SHOT, REFERENCES);
        assertThat(http.calls).isEmpty(); // preparing reads and checks, it never calls
        assertThat(prepared.quote().currency()).isEqualTo("USD");
        assertThat(prepared.quote().maximumAmount()).isEqualByComparingTo("0.08");
        assertThat(prepared.maximumKrw()).isEqualByComparingTo("120");

        http.json(200, accepted());
        var sent = prepared.send(OP);
        assertThat(sent).isEqualTo(new Observation.Accepted(JOB, "QUEUED"));
        assertThat(http.calls).singleElement().satisfies(call -> {
            assertThat(call.method()).isEqualTo("POST");
            assertThat(call.uri().toString()).isEqualTo("https://queue.fal.run/fal-ai/nano-banana-2/edit");
            assertThat(call.headers()).containsEntry("authorization", "Key " + FAL_KEY);
        });
        JsonNode body = JSON.readTree(http.calls.getFirst().body());
        assertThat(body.path("prompt").asString()).startsWith(SHOT.imagePrompt())
                .contains("Preserve the character's appearance").contains("Shot constraints: mouth, text");
        List<byte[]> sentReferences = new ArrayList<>();
        body.path("image_urls").forEach(url -> {
            assertThat(url.asString()).startsWith("data:image/png;base64,");
            sentReferences.add(Base64.getDecoder().decode(url.asString().substring("data:image/png;base64,".length())));
        });
        assertThat(sentReferences).containsExactly(FRONT, SIDE);
        assertThat(body.path("num_images").asInt()).isEqualTo(1);
        assertThat(body.path("aspect_ratio").asString()).isEqualTo("9:16");
        assertThat(body.path("resolution").asString()).isEqualTo("1K");
        assertThat(body.path("output_format").asString()).isEqualTo("png");
        assertThat(body.path("sync_mode").asBoolean(true)).isFalse();
        assertThat(body.path("enable_web_search").asBoolean(true)).isFalse();
        assertThat(body.path("enable_image_search").asBoolean(true)).isFalse();

        // the frozen input binds the reference hashes: a changed reference set is another input
        var other = images().prepare(SHOT, REFERENCES.subList(0, 1));
        assertThat(other.input().hash()).isNotEqualTo(prepared.input().hash());
        assertThat(images().prepare(SHOT, REFERENCES).input().hash()).isEqualTo(prepared.input().hash());
    }

    @Test
    void aReferenceThatDiffersFromItsFrozenHashBlocksBeforeAnyCall() {
        files.put(REFERENCES.get(1).sha256(), FRONT);
        assertThatThrownBy(() -> images().prepare(SHOT, REFERENCES)).isInstanceOf(ProviderBlocked.class)
                .extracting(e -> ((ProviderBlocked) e).code()).isEqualTo("PROVIDER_START_FRAME_UNAVAILABLE");
        files.put(REFERENCES.get(1).sha256(), "not a png".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> images().prepare(SHOT, REFERENCES)).isInstanceOf(ProviderBlocked.class);
        assertThat(http.calls).isEmpty();
    }

    @Test
    void withoutTheBillingCredentialNothingIsSent() {
        billingKey = () -> null;
        assertThatThrownBy(() -> images().prepare(SHOT, REFERENCES)).isInstanceOf(ProviderBlocked.class)
                .extracting(e -> ((ProviderBlocked) e).code()).isEqualTo("PROVIDER_CREDENTIAL_UNAVAILABLE");
        assertThat(http.calls).isEmpty();
    }

    @Test
    void anUnapprovedOrUnratedSkuNeverQuotesAPaidImage() {
        approved = List.of();
        assertThat(images().maximumKrw()).isZero();
        assertThatThrownBy(() -> images().prepare(SHOT, REFERENCES)).isInstanceOf(MediaFailure.class)
                .extracting(e -> ((MediaFailure) e).code()).isEqualTo("MEDIA_PROVIDER_UNAPPROVED");

        approved = List.of(nano());
        org.mockito.Mockito.doThrow(new com.aistudio.shared.api.ApiException(
                com.aistudio.shared.api.ErrorCode.PREREQUISITE_NOT_MET, "No valid exchange rate for USD."))
                .when(rates).productionMaximumKrw(any(), any());
        assertThatThrownBy(() -> images().prepare(SHOT, REFERENCES)).isInstanceOf(MediaFailure.class)
                .extracting(e -> ((MediaFailure) e).code()).isEqualTo("MEDIA_EXCHANGE_RATE_MISSING");
        assertThat(http.calls).isEmpty();
    }

    @Test
    void aRejectedOrLostSubmissionIsUnknownAndNeverSettledAtTheMaximum() {
        var prepared = images().prepare(SHOT, REFERENCES);
        http.json(422, "{\"detail\":\"invalid\"}");
        assertThat(prepared.send(OP)).isInstanceOf(Observation.Unknown.class);
        http.lost();
        assertThat(prepared.send(OP)).isInstanceOf(Observation.Unknown.class);
        http.json(200, "{\"request_id\":\"" + JOB + "\",\"status_url\":\"https://evil.example/x\"}");
        assertThat(prepared.send(OP)).isInstanceOf(Observation.Unknown.class);
    }

    @Test
    void aFinishedJobIsSettledFromItsExactBillingEventAndStoredAsNormalizedPng() {
        byte[] output = png(768, 1376, 0xddeeff);
        http.json(200, "{\"status\":\"COMPLETED\"}").json(200, "{\"status\":\"COMPLETED\"}")
                .json(200, billed(67_000_000L)).json(200, result("image/png"))
                .bytes(200, output);
        var produced = (Observation.Produced) poll();
        assertThat(produced.providerRequestId()).isEqualTo(JOB);
        assertThat(produced.amount()).isEqualByComparingTo("0.067");
        assertThat(produced.proof()).contains("fal Billing Events").contains("request=" + JOB).contains("nanoUSD=67000000");
        assertThat(produced.payloads()).extracting(p -> p.role()).containsExactly(Role.SOURCE_IMAGE, Role.NORMALIZED_IMAGE);
        assertThat(produced.payloads().get(0).lineageJson()).contains(JOB).contains(ProviderInputs.NANO_BANANA_EDIT)
                .contains("a".repeat(64));
        assertThat(produced.payloads().get(1).lineageJson()).contains(FixtureCatalog.sha256(output))
                .contains("\"priceVersion\":\"fal-2026-12\"");
        assertThat(http.calls.get(2).uri().toString()).isEqualTo("https://api.fal.ai/v1/models/billing-events?endpoint_id="
                + "fal-ai%2Fnano-banana-2%2Fedit&request_id=" + JOB + "&limit=2");
        assertThat(http.calls.get(2).headers()).containsEntry("authorization", "Key " + BILLING_KEY);
        assertThat(http.calls.get(4).headers()).isEmpty(); // no credential goes to the media host
        assertThat(http.calls).noneMatch(call -> call.method().equals("POST")); // a query never sends again
    }

    @Test
    void withoutOneMatchingBillingEventTheJobStaysUnknown() {
        for (String billing : List.of("{\"billing_events\":[],\"has_more\":false}", billed(-1),
                "{\"billing_events\":[{\"request_id\":\"" + JOB + "\",\"endpoint_id\":\"fal-ai/flux/schnell\","
                        + "\"cost_estimate_nano_usd\":1}],\"has_more\":false}",
                "{\"billing_events\":[{\"request_id\":\"" + JOB + "\",\"endpoint_id\":\"" + ProviderInputs.NANO_BANANA_EDIT
                        + "\",\"cost_estimate_nano_usd\":1}],\"has_more\":true}")) {
            http.calls.clear();
            http.json(200, "{\"status\":\"COMPLETED\"}").json(200, "{\"status\":\"COMPLETED\"}").json(200, billing);
            assertThatThrownBy(() -> poll()).isInstanceOf(IllegalStateException.class);
            assertThat(http.calls).hasSize(3); // no result read, no download before the charge is known
        }
    }

    @Test
    void pendingAndErrorResultsAreNeverAdopted() {
        http.json(200, "{\"status\":\"IN_PROGRESS\"}");
        assertThat(poll()).isEqualTo(new Observation.Accepted(JOB, "FAL_PENDING"));
        http.json(200, "{\"status\":\"COMPLETED\",\"error\":\"boom\"}");
        assertThat(poll()).isEqualTo(new Observation.Unknown(JOB, "FAL_RESULT_UNCONFIRMED"));
        assertThat(http.replies).isEmpty();

        when(attempts.imageJob(any(), eq(OP))).thenReturn(new EffectAttemptService.ImageJob(null, "a".repeat(64)));
        assertThat(poll()).isEqualTo(new Observation.Unknown(null, "FAL_JOB_ID_UNKNOWN"));
    }

    /** RV-01: a billed job keeps its charge whatever its file is; an unusable file is an empty bundle, never Unknown. */
    @Test
    void aBilledJobWhoseFileCanNeverBeUsedIsProvedWithAnEmptyBundle() {
        Map<String, Runnable> cases = new java.util.LinkedHashMap<>();
        cases.put("not PNG", () -> http.json(200, result("image/jpeg")));
        cases.put("not an image", () -> http.json(200, result("image/png")).bytes(200, "GIF89a".getBytes(StandardCharsets.UTF_8)));
        cases.put("too small", () -> http.json(200, result("image/png")).bytes(200, png(400, 400, 0x112233)));
        cases.put("corrupt", () -> http.json(200, result("image/png")).bytes(200, corrupt()));
        cases.put("expired file", () -> http.json(200, result("image/png")).bytes(404, new byte[0]));
        cases.put("gone file", () -> http.json(200, result("image/png")).bytes(410, new byte[0]));
        cases.put("expired result", () -> http.json(404, "{\"detail\":\"not found\"}"));
        cases.put("two images", () -> http.json(200, "{\"images\":[" + image("image/png") + "," + image("image/png") + "]}"));
        cases.put("off host", () -> http.json(200, "{\"images\":[{\"url\":\"https://evil.example/out.png\","
                + "\"content_type\":\"image/png\"}]}"));
        cases.forEach((name, output) -> {
            http.calls.clear();
            http.json(200, "{\"status\":\"COMPLETED\"}").json(200, "{\"status\":\"COMPLETED\"}")
                    .json(200, billed(67_000_000L));
            output.run();
            var produced = (Observation.Produced) poll();
            assertThat(produced.amount()).as(name).isEqualByComparingTo("0.067");
            assertThat(produced.proof()).as(name).contains("nanoUSD=67000000");
            assertThat(produced.payloads()).as(name).isEmpty();
            assertThat(http.replies).as(name).isEmpty();
            assertThat(http.calls).as(name).noneMatch(call -> call.method().equals("POST"));
        });
    }

    /** RV-01: a file that may still arrive gives no payloads; the proof alone is kept and the file is read again later. */
    @Test
    void aBilledJobWhoseFileIsNotReadYetIsProvedWithoutPayloads() {
        List<Runnable> cases = List.of(
                () -> http.json(200, result("image/png")).bytes(503, new byte[0]),
                () -> http.json(200, result("image/png")).lost(),
                () -> http.json(500, "{}"),
                () -> http.lost());
        String first = null;
        for (Runnable output : cases) {
            http.json(200, "{\"status\":\"COMPLETED\"}").json(200, "{\"status\":\"COMPLETED\"}")
                    .json(200, billed(67_000_000L));
            output.run();
            var produced = (Observation.Produced) poll();
            assertThat(produced.amount()).isEqualByComparingTo("0.067");
            assertThat(produced.payloads()).isNull();
            first = first == null ? produced.proofSha256() : first;
            assertThat(produced.proofSha256()).isEqualTo(first); // the same proof every time: recorded once
        }
        assertThat(http.replies).isEmpty();
    }

    /** RV-03: the lineage keeps the price version frozen with the dispatch, not the SKU's current one. */
    @Test
    void aRecoveredResultKeepsTheDispatchedPriceVersion() {
        approved = List.of(nano("fal-2027-01", "0.09", Instant.parse("2027-01-30T00:00:00Z")));
        http.json(200, "{\"status\":\"COMPLETED\"}").json(200, "{\"status\":\"COMPLETED\"}")
                .json(200, billed(67_000_000L)).json(200, result("image/png")).bytes(200, png(768, 1376, 0xddeeff));
        var produced = (Observation.Produced) poll();
        assertThat(produced.amount()).isEqualByComparingTo("0.067"); // the billed amount, not either price
        assertThat(produced.payloads()).allSatisfy(payload -> assertThat(payload.lineageJson())
                .contains("\"priceVersion\":\"fal-2026-12\"").doesNotContain("fal-2027-01"));

        when(attempts.dispatchPrice(any(), eq(OP))).thenReturn(dispatched(null)); // never adopted without its price record
        http.json(200, "{\"status\":\"COMPLETED\"}").json(200, "{\"status\":\"COMPLETED\"}")
                .json(200, billed(67_000_000L)).json(200, result("image/png")).bytes(200, png(768, 1376, 0xddeeff));
        assertThat(((Observation.Produced) poll()).payloads()).isNull();
    }

    /** RV-02: the attempt input is what the image is; price renewal or quote expiry changes only a new send. */
    @Test
    void thePriceIsNotPartOfTheSceneImageIdentity() {
        String identity = images().identity(SHOT, REFERENCES).hash();
        String sent = images().prepare(SHOT, REFERENCES).input().hash();
        approved = List.of(nano("fal-2027-01", "0.09", Instant.parse("2027-01-30T00:00:00Z")));
        assertThat(images().identity(SHOT, REFERENCES).hash()).isEqualTo(identity);
        var renewed = images().prepare(SHOT, REFERENCES);
        assertThat(renewed.input().hash()).isNotEqualTo(sent); // the provider input carries the current price
        assertThat(renewed.quote().priceVersion()).isEqualTo("fal-2027-01");
        assertThat(renewed.price().priceVersion()).isEqualTo("fal-2027-01");
        assertThat(renewed.quote().maximumAmount()).isEqualByComparingTo("0.09");
        assertThat(images().identity(SHOT, REFERENCES.subList(0, 1)).hash()).isNotEqualTo(identity);

        approved = List.of(nano("fal-2026-12", "0.08", NOW.minusSeconds(1)));
        assertThat(images().identity(SHOT, REFERENCES).hash()).isEqualTo(identity);
        assertThat(images().maximumKrw()).isEqualByComparingTo("120"); // still kept for later work
        assertThatThrownBy(() -> images().prepare(SHOT, REFERENCES)).isInstanceOf(ProviderBlocked.class)
                .extracting(e -> ((ProviderBlocked) e).code()).isEqualTo("PROVIDER_PRICE_EXPIRED");
        assertThat(http.calls).isEmpty();
    }

    /** RV-01b: a committed charge is never asked for again; only the files of that job are read. */
    @Test
    void theFilesOfACommittedChargeAreReadWithoutBillingEvents() {
        when(attempts.proved(any(), eq(OP))).thenReturn(stored(JOB));
        http.json(200, result("image/png")).bytes(200, png(768, 1376, 0xddeeff));
        var produced = (Observation.Produced) images().files(OWNER, OP);
        assertThat(produced.amount()).isEqualByComparingTo("0.067");
        assertThat(produced.proof()).isEqualTo(stored(JOB).proof());
        assertThat(produced.proofSha256()).isEqualTo(stored(JOB).proofSha256());
        assertThat(produced.payloads()).hasSize(2);
        assertThat(http.calls).extracting(call -> call.uri().toString()).containsExactly(
                "https://queue.fal.run/fal-ai/nano-banana-2/requests/" + JOB, "https://v3.fal.media/files/out.png");
    }

    /** RV-01b: a proof of another job, route or request is never used; nothing is read for it. */
    @Test
    void aProofThatIsNotTheAttemptsOwnIsNeverUsed() {
        when(attempts.proved(any(), eq(OP))).thenReturn(null);
        assertThat(images().files(OWNER, OP)).isNull();
        when(attempts.proved(any(), eq(OP))).thenReturn(stored("req-other-job-0001"));
        assertThat(images().files(OWNER, OP)).isNull();
        var foreign = stored(JOB);
        when(attempts.proved(any(), eq(OP))).thenReturn(new EffectAttemptService.Proved(JOB, foreign.amount(),
                foreign.proofSha256(), "fal Billing Events; request=req-other-job-0001; nanoUSD=67000000"));
        assertThat(images().files(OWNER, OP)).isNull();
        when(attempts.proved(any(), eq(OP))).thenReturn(stored(JOB));
        when(attempts.dispatchPrice(any(), eq(OP))).thenReturn(new EffectAttemptService.DispatchPrice("REAL",
                "fal:fal-ai/flux/schnell", "fal-2026-12"));
        assertThat(images().files(OWNER, OP)).isNull();
        when(attempts.dispatchPrice(any(), eq(OP))).thenReturn(null);
        assertThat(images().files(OWNER, OP)).isNull();
        assertThat(http.calls).isEmpty();
    }

    /** RV3-01: a job not sent on this route never has its charge recorded as this effect's. */
    @Test
    void aChargeIsNotTakenForAJobOfAnotherRoute() {
        when(attempts.dispatchPrice(any(), eq(OP))).thenReturn(new EffectAttemptService.DispatchPrice("REAL",
                "fal:fal-ai/flux/schnell", "fal-2026-12"));
        assertThat(images().charge(OWNER, OP)).isEqualTo(new Observation.Unknown(JOB, "FAL_ROUTE_UNPROVED"));
        when(attempts.proved(any(), eq(OP))).thenReturn(stored(JOB));
        assertThat(images().ownsProof(OWNER, OP)).isFalse();
        assertThat(http.calls).isEmpty();
    }

    // ---------------------------------------------------------------- text-to-image route (shots without a character)
    private static final Shot TEXT_SHOT = new Shot("B", List.of("S2"), "An empty rooftop at dusk, wide shot",
            "The camera drifts", List.of(), List.of("text"), 0);

    static ApprovedSku nanoText() {
        return new ApprovedSku(true, "fal", ProviderInputs.NANO_BANANA_TEXT, Output.IMAGE, ProviderInputs.NANO_BANANA_TEXT,
                "fal-2026-12", "USD", Map.of(Unit.IMAGE, new BigDecimal("0.08")), Instant.parse("2026-12-30T00:00:00Z"),
                true, true, RIGHTS, "fal-ai/nano-banana-2");
    }

    @Test
    void aShotWithoutACharacterIsSentToTheTextEndpointWithoutReferences() {
        approved = List.of(nano(), nanoText());
        var images = images();
        assertThat(images.textApproved()).isTrue();
        var prepared = images.prepare(TEXT_SHOT, List.of());
        assertThat(http.calls).isEmpty();
        assertThat(prepared.quote().maximumAmount()).isEqualByComparingTo("0.08");
        assertThat(prepared.price().route()).isEqualTo("fal:" + ProviderInputs.NANO_BANANA_TEXT);
        assertThat(JSON.readTree(prepared.input().json()).path("sku").asString()).isEqualTo(ProviderInputs.NANO_BANANA_TEXT);
        assertThat(images.identity(TEXT_SHOT, List.of()).hash()).isNotEqualTo(images.identity(SHOT, REFERENCES).hash());

        http.json(200, accepted());
        assertThat(prepared.send(OP)).isEqualTo(new Observation.Accepted(JOB, "QUEUED"));
        assertThat(http.calls).singleElement().satisfies(call ->
                assertThat(call.uri().toString()).isEqualTo("https://queue.fal.run/fal-ai/nano-banana-2"));
        JsonNode body = JSON.readTree(http.calls.getFirst().body());
        assertThat(body.has("image_urls")).isFalse();
        assertThat(body.path("prompt").asString()).startsWith(TEXT_SHOT.imagePrompt())
                .doesNotContain("Preserve the character's appearance").contains("Shot constraints: text");
        assertThat(body.path("num_images").asInt()).isEqualTo(1);
        assertThat(body.path("aspect_ratio").asString()).isEqualTo("9:16");
        assertThat(body.path("resolution").asString()).isEqualTo("1K");
        assertThat(body.path("output_format").asString()).isEqualTo("png");
        assertThat(body.path("enable_web_search").asBoolean(true)).isFalse();
        assertThat(body.path("enable_image_search").asBoolean(true)).isFalse();

        // a character shot keeps the edit route and its references
        var character = images.prepare(SHOT, REFERENCES);
        assertThat(character.price().route()).isEqualTo("fal:" + ProviderInputs.NANO_BANANA_EDIT);
    }

    @Test
    void withoutTheTextSkuOrWithACharacterAShotWithoutReferencesIsNeverSent() {
        assertThat(images().textApproved()).isFalse();
        assertThatThrownBy(() -> images().prepare(TEXT_SHOT, List.of())).isInstanceOf(MediaFailure.class)
                .extracting(e -> ((MediaFailure) e).code()).isEqualTo("MEDIA_PROVIDER_UNAPPROVED");
        approved = List.of(nano(), nanoText());
        assertThatThrownBy(() -> images().prepare(SHOT, List.of())).isInstanceOf(MediaFailure.class)
                .extracting(e -> ((MediaFailure) e).code()).isEqualTo("MEDIA_REFERENCE_REQUIRED");
        assertThat(http.calls).isEmpty();
    }

    @Test
    void aTextJobIsSettledFromTheBillingEventOfTheTextEndpoint() {
        approved = List.of(nano(), nanoText());
        when(attempts.dispatchPrice(any(), eq(OP))).thenReturn(new EffectAttemptService.DispatchPrice("REAL",
                "fal:" + ProviderInputs.NANO_BANANA_TEXT, "fal-2026-12"));
        String textBilled = billed(80_000_000L).replace(ProviderInputs.NANO_BANANA_EDIT, ProviderInputs.NANO_BANANA_TEXT);
        http.json(200, "{\"status\":\"COMPLETED\"}").json(200, "{\"status\":\"COMPLETED\"}")
                .json(200, textBilled).json(200, result("image/png")).bytes(200, png(768, 1376, 0xddeeff));
        var produced = (Observation.Produced) poll();
        assertThat(produced.amount()).isEqualByComparingTo("0.08");
        assertThat(produced.payloads()).hasSize(2);
        assertThat(produced.payloads().get(0).lineageJson()).contains("\"endpoint\":\"" + ProviderInputs.NANO_BANANA_TEXT + "\"");
        assertThat(http.calls.get(2).uri().toString()).isEqualTo("https://api.fal.ai/v1/models/billing-events?endpoint_id="
                + "fal-ai%2Fnano-banana-2&request_id=" + JOB + "&limit=2");
        assertThat(http.calls).noneMatch(call -> call.method().equals("POST"));

        // the edit endpoint's billing event is not this text job's charge
        http.calls.clear();
        http.json(200, "{\"status\":\"COMPLETED\"}").json(200, "{\"status\":\"COMPLETED\"}").json(200, billed(1L));
        assertThatThrownBy(() -> poll()).isInstanceOf(IllegalStateException.class);
    }

    /** Without reconciliation evidence the text SKU never counts as ready, so its shots hold before any spend. */
    @Test
    void anUnreconciledTextSkuIsNotReadyAndNeverSends() {
        var text = nanoText();
        approved = List.of(nano(), new ApprovedSku(true, "fal", text.sku(), Output.IMAGE, text.endpoint(),
                text.priceVersion(), "USD", text.unitPrices(), text.validUntil(), true, false, RIGHTS,
                "fal-ai/nano-banana-2"));
        assertThat(images().textApproved()).isFalse();
        assertThatThrownBy(() -> images().prepare(TEXT_SHOT, List.of())).isInstanceOf(ProviderBlocked.class)
                .extracting(e -> ((ProviderBlocked) e).code()).isEqualTo("PROVIDER_BILLING_UNRECONCILED");
        assertThat(http.calls).isEmpty();
    }

    @Test
    void theKeptImageMaximumCoversBothNanoRoutes() {
        approved = List.of(nano("fal-2026-12", "0.08", Instant.parse("2026-12-30T00:00:00Z")), nanoText());
        assertThat(images().maximumKrw()).isEqualByComparingTo("120");
        approved = List.of(nanoText());
        assertThat(images().maximumKrw()).isEqualByComparingTo("120");
    }

    /** The caller's order: the charge (no file read), its commit, then the files under the committed proof. */
    private Observation poll() {
        int before = http.calls.size();
        var charged = images().charge(OWNER, OP);
        if (!(charged instanceof Observation.Produced produced)) {
            return charged;
        }
        assertThat(produced.payloads()).isNull();
        assertThat(http.calls.subList(before, http.calls.size())).noneMatch(call -> call.uri().getHost().endsWith("fal.media")
                || call.uri().toString().endsWith("/requests/" + JOB));
        when(attempts.proved(any(), eq(OP))).thenReturn(new EffectAttemptService.Proved(produced.providerRequestId(),
                produced.amount(), produced.proofSha256(), produced.proof()));
        return images().files(OWNER, OP);
    }

    private static EffectAttemptService.Proved stored(String job) {
        String proof = "fal Billing Events; request=" + job + "; nanoUSD=67000000; replySha256=" + "b".repeat(64);
        return new EffectAttemptService.Proved(job, new BigDecimal("0.067000000"), "c".repeat(64), proof);
    }

    private static EffectAttemptService.DispatchPrice dispatched(String priceVersion) {
        return new EffectAttemptService.DispatchPrice("REAL", "fal:" + ProviderInputs.NANO_BANANA_EDIT, priceVersion);
    }

    // ---------------------------------------------------------------- fixtures
    private static String accepted() {
        String base = "https://queue.fal.run/fal-ai/nano-banana-2/requests/" + JOB;
        return "{\"request_id\":\"" + JOB + "\",\"status_url\":\"" + base + "/status\",\"response_url\":\"" + base + "\"}";
    }

    private static String billed(long nanos) {
        return "{\"billing_events\":[{\"request_id\":\"" + JOB + "\",\"endpoint_id\":\"" + ProviderInputs.NANO_BANANA_EDIT
                + "\",\"cost_estimate_nano_usd\":" + nanos + "}],\"has_more\":false}";
    }

    private static String result(String mime) {
        return "{\"images\":[" + image(mime) + "],\"description\":\"\"}";
    }

    private static String image(String mime) {
        return "{\"url\":\"https://v3.fal.media/files/out.png\",\"content_type\":\"" + mime
                + "\",\"width\":768,\"height\":1376}";
    }

    /** PNG signature and header of a 768x1376 image whose data is cut off. */
    static byte[] corrupt() {
        byte[] whole = png(768, 1376, 0x445566);
        return java.util.Arrays.copyOf(whole, 64);
    }

    static byte[] png(int width, int height, int rgb) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, rgb ^ ((x * 7 + y * 3) & 0xff));
            }
        }
        try (var out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Each call takes the next scripted reply; a {@code lost} entry is a reply that never arrived. */
    static final class Scripted implements ProviderHttp {
        final List<Call> calls = new ArrayList<>();
        final Deque<Object> replies = new ArrayDeque<>();

        Scripted json(int status, String body) {
            replies.add(new Reply(status, "application/json", body.getBytes(StandardCharsets.UTF_8)));
            return this;
        }

        Scripted bytes(int status, byte[] body) {
            replies.add(new Reply(status, "application/octet-stream", body));
            return this;
        }

        Scripted lost() {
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
}
