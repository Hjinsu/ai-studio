package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;

import com.aistudio.ApiTestSupport;
import com.aistudio.TestDatabases;
import com.aistudio.audit.AuditService.Actor;
import com.aistudio.budget.BudgetControlService;
import com.aistudio.budget.BudgetPolicyService;
import com.aistudio.budget.ExchangeRateService;
import com.aistudio.channel.ChannelService;
import com.aistudio.production.contract.AttemptStageWork;
import com.aistudio.production.contract.MediaEffectPort.Payload;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionMediaSupplier.Output;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionPlanning.Segment;
import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.contract.ProductionSpec.Character;
import com.aistudio.production.contract.ProductionSpec.Reference;
import com.aistudio.production.contract.ProductionSpec.Scene;
import com.aistudio.production.contract.ProductionSpec.Shot;
import com.aistudio.production.contract.ProductionSpec.View;
import com.aistudio.production.cost.EffectAttemptService;
import com.aistudio.production.cost.EffectAttemptService.Observation;
import com.aistudio.production.execution.ProductionExecutor;
import com.aistudio.production.execution.ProductionHolds;
import com.aistudio.production.media.provider.ApprovedSku;
import com.aistudio.production.media.provider.ApprovedSku.Unit;
import com.aistudio.production.media.provider.MediaSuppliers;
import com.aistudio.production.media.provider.ProviderHttp;
import com.aistudio.production.media.provider.ProviderInputs;
import com.aistudio.production.script.ScriptApprovalService;
import com.aistudio.production.script.ScriptVerdict;
import com.aistudio.security.AdminAccountService;

import tools.jackson.databind.json.JsonMapper;

/**
 * V2-05C-IMPL6: a character shot of {@code v2-media-3} gets its start image from {@code fal-ai/nano-banana-2/edit} with
 * the frozen character references, through the real executor, ledger and attempt records with the production database
 * account. fal is a scripted HTTP fixture; no socket is opened. Narration, clips and reviews are fake suppliers.
 */
@Tag("integration")
@SpringBootTest(properties = {
        "ai-studio.production.executor.enabled=true",
        "ai-studio.production.executor.auto-start=false",
        "ai-studio.production.executor.recovery-recheck=PT1H",
        "ai-studio.production.planning-enabled=true",
        "ai-studio.production.media.enabled=true",
        "ai-studio.production.media.attempt-pipeline-enabled=true" })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import(NanoBananaAttemptIT.Fakes.class)
class NanoBananaAttemptIT {
    private static final TestDatabases.TestDatabase DB = TestDatabases.create();
    private static final String APP_USER = "it_nano_" + ProcessHandle.current().pid();
    private static final String APP_PASSWORD = UUID.randomUUID().toString();
    private static final String EVIDENCE = "e".repeat(64);
    private static final int RATE = 24_000;
    private static final String JOB = "nano-job-0001";
    private static final Script SCRIPT = new Script("en", List.of(
            new Segment("S1", "The little robot looks up at the moon.", List.of()),
            new Segment("S2", "Then it waits for an answer all night.", List.of())), List.of("S1"), 8000, "t", "e");
    private static final byte[] FRONT = NanoBananaSceneImagesTest.png(512, 768, 0x3366cc);
    private static final byte[] OUTPUT = NanoBananaSceneImagesTest.png(768, 1376, 0xddeeff);
    private static final List<Reference> CATALOG = List.of(
            new Reference("NOVA", "1.1", View.FRONT, "front.png", FixtureCatalog.sha256(FRONT), true));
    private static final Map<Long, ProductionSpec> specs = new ConcurrentHashMap<>();
    private static final Map<String, byte[]> files = new ConcurrentHashMap<>();
    private static final Fal fal = new Fal();
    private static final Suppliers suppliers = new Suppliers();

    static {
        DB.provisionProductionAccount(APP_USER, APP_PASSWORD);
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        DB.register(registry);
        registry.add("spring.datasource.username", () -> APP_USER);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.user", () -> DB.server().user());
        registry.add("spring.flyway.password", () -> DB.server().password());
        try {
            String root = java.nio.file.Files.createTempDirectory("ai-studio-nano-it-").toRealPath().toString();
            registry.add("ai-studio.production.media.storage-root", () -> root);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fakes {
        @Bean
        @org.springframework.context.annotation.Primary
        com.aistudio.production.contract.MediaProcessRunner noProcesses() {
            return new com.aistudio.production.contract.MediaProcessRunner() {
                @Override
                public boolean ready() {
                    return true;
                }

                @Override
                public java.nio.file.Path prepare(Scratch scratch) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public Result run(Command command, java.util.function.BooleanSupplier cancelled) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Bean
        AttemptStageWork attemptStageWork(EffectAttemptService attempts, ScriptApprovalService scripts,
                ProductionHolds holds, AttemptMedia media, ExchangeRateService rates) {
            var sku = new ApprovedSku(true, "fal", ProviderInputs.NANO_BANANA_EDIT, Output.IMAGE,
                    ProviderInputs.NANO_BANANA_EDIT, "fal-it-2026-12", "USD", Map.of(Unit.IMAGE, new BigDecimal("0.08")),
                    Instant.now().plus(Duration.ofDays(30)), true, true, new ApprovedSku.Rights("supplier-terms-it",
                            "docs/evidence/it", "itest", Instant.parse("2026-12-01T00:00:00Z"), "test only"),
                    "fal-ai/nano-banana-2");
            var mediaSuppliers = new MediaSuppliers(List.of(sku), fal, () -> null, () -> "itkey1234:itsecret5678",
                    () -> "itbill1234:itbilling5678", JsonMapper.builder().build(), Clock.systemUTC());
            var nano = new NanoBananaSceneImages(mediaSuppliers, attempts, rates, (Reference ref) -> files.get(ref.sha256()));
            return new AttemptMediaWork(attempts, scripts, id -> {
                ProductionSpec spec = specs.get(id);
                return new AttemptMediaWork.Plan(SCRIPT, PlanningJson.encode(SCRIPT).hash(), spec,
                        PlanningJson.encode(spec).hash(), CATALOG, 0);
            }, suppliers, new AttemptMediaWork.Prices(new BigDecimal("100"), new BigDecimal("100"),
                    new BigDecimal("30"), new BigDecimal("10")), holds, media, nano);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired AdminAccountService accounts;
    @Autowired ChannelService channels;
    @Autowired BudgetPolicyService policies;
    @Autowired BudgetControlService control;
    @Autowired ExchangeRateService rates;
    @Autowired ScriptApprovalService scripts;
    @Autowired ProductionExecutor executor;
    private final JdbcTemplate jdbc = new JdbcTemplate(DB.dataSource());

    @BeforeAll
    void globalPolicies() {
        Actor actor = actor();
        policies.create("SYSTEM", null, null, "DAY", new BigDecimal("1000000"), "UTC", null, actor);
        policies.create("SYSTEM", null, null, "MONTH", new BigDecimal("1000000"), "UTC", null, actor);
        control.setSpending(true, "nano banana test", control.get().version(), actor);
        rates.create("USD", new BigDecimal("1500"), null, "nano banana test", actor);
    }

    @BeforeEach
    void reset() {
        suppliers.reset();
        fal.reset();
        files.clear();
        files.put(CATALOG.getFirst().sha256(), FRONT);
    }

    @Test
    void aCharacterShotIsDrawnFromTheReferencesAndItsAdoptedImageStartsTheClip() throws Exception {
        long id = request("3000");
        run(); // narration, then the edit is accepted by the queue and the step waits for it
        assertThat(fal.posts).hasSize(1);
        assertThat(suppliers.sent).containsExactly("tts");
        assertThat(steps(id)).containsEntry("TTS", "SUCCEEDED").containsEntry("IMAGE", "RECOVERY_REQUIRED");
        due(id);
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(fal.posts).hasSize(1); // queried, never sent again
        // shot A never went through the text-only image route; shot B has no character and keeps it
        assertThat(suppliers.sent).containsExactly("tts", "review:image:A", "video:A", "review:video:A",
                "image:B", "review:image:B", "video:B", "review:video:B");

        String normalized = stored(id, "image:A", "NORMALIZED_IMAGE");
        assertThat(suppliers.startFrames.get("A")).isEqualTo(normalized);
        assertThat(normalized).isNotEqualTo(FixtureCatalog.sha256(OUTPUT)).isNotEqualTo(CATALOG.getFirst().sha256());
        assertThat(stored(id, "image:A", "SOURCE_IMAGE")).isEqualTo(FixtureCatalog.sha256(OUTPUT));
        assertThat(fal.sentReferences).containsExactly(List.of(CATALOG.getFirst().sha256()));

        // settled from the exact billing event in USD (0.067 x 1500), everything else at the fake amounts
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation o JOIN budget_reservation r ON "
                + "r.id = o.reservation_id WHERE o.production_request_id = ? AND r.original_currency = 'USD'",
                Integer.class, id)).isEqualTo(1);
        assertThat(recognized(id)).isEqualByComparingTo("640.5");
        assertThat(open(id)).isZero();
        run();
        assertThat(fal.posts).hasSize(1);
    }

    @Test
    void aLostSubmissionIsOnlyQueriedAndNeverSentAgain() throws Exception {
        long id = request("3000");
        fal.submit = "lost";
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "RECOVERY_REQUIRED");
        for (int i = 0; i < 2; i++) {
            due(id);
            run();
        }
        assertThat(fal.posts).hasSize(1);
        assertThat(open(id)).isEqualTo(1);
        assertThat(recognized(id)).isEqualByComparingTo("100"); // narration only; the image is neither paid nor released
        assertThat(suppliers.sent).containsExactly("tts");

        fal.reset();
        long rejected = request("3000");
        fal.submit = "422";
        run();
        due(rejected);
        run();
        assertThat(fal.posts).hasSize(1);
        assertThat(steps(rejected)).containsEntry("IMAGE", "RECOVERY_REQUIRED");
        assertThat(recognized(rejected)).isEqualByComparingTo("100"); // never settled at the reserved maximum
    }

    @Test
    void aFinishedJobWaitsForItsBillingEventBeforeItIsPaidOrUsed() throws Exception {
        long id = request("3000");
        fal.billing = false;
        run();
        due(id);
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "RECOVERY_REQUIRED");
        assertThat(fal.downloads).isZero();
        assertThat(suppliers.sent).containsExactly("tts");
        fal.billing = true;
        due(id);
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(fal.posts).hasSize(1);
        assertThat(recognized(id)).isEqualByComparingTo("640.5");
    }

    @Test
    void aChangedReferenceOrATooSmallBudgetStopsBeforeAnySend() throws Exception {
        files.put(CATALOG.getFirst().sha256(), NanoBananaSceneImagesTest.png(512, 768, 0x000000));
        long changed = request("3000");
        run();
        assertThat(code(changed, "IMAGE")).isEqualTo("PROVIDER_START_FRAME_UNAVAILABLE");
        assertThat(recognized(changed)).isEqualByComparingTo("100");
        assertThat(open(changed)).isZero();

        files.put(CATALOG.getFirst().sha256(), FRONT);
        // 640 covered the text-only image price; a scene edit may cost up to 120 KRW, so 680 is required
        long small = request("670");
        run();
        assertThat(code(small, "TTS")).isEqualTo("EFFECT_REJECTED");
        assertThat(recognized(small)).isZero();
        assertThat(fal.posts).isEmpty();
    }

    // ---------------------------------------------------------------- fixtures
    private void run() {
        executor.runOnce("nano-it-" + UUID.randomUUID());
    }

    private void due(long id) {
        jdbc.update("UPDATE production_step SET retry_at = NULL WHERE production_request_id = ?", id);
    }

    private Map<String, String> steps(long id) {
        Map<String, String> steps = new HashMap<>();
        jdbc.query("SELECT stage, status FROM production_step WHERE production_request_id = ?",
                row -> { steps.put(row.getString(1), row.getString(2)); }, id);
        return steps;
    }

    private String code(long id, String stage) {
        return jdbc.queryForObject("SELECT last_error_code FROM production_step WHERE production_request_id = ? AND "
                + "stage = ?", String.class, id, stage);
    }

    private String stored(long id, String target, String role) {
        return jdbc.queryForObject("SELECT a.sha256 FROM production_media_asset a JOIN production_media_item i ON "
                + "i.id = a.item_id WHERE i.production_request_id = ? AND i.target_key LIKE ? AND a.role = ? "
                + "AND a.state = 'FINAL'", String.class, id, target + "%", role);
    }

    private BigDecimal recognized(long id) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(r.recognized_cost_krw), 0) FROM provider_operation o JOIN "
                + "budget_reservation r ON r.id = o.reservation_id WHERE o.production_request_id = ?", BigDecimal.class, id);
    }

    private int open(long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation o JOIN budget_reservation r ON "
                + "r.id = o.reservation_id WHERE o.production_request_id = ? AND (o.status <> 'SETTLED' OR "
                + "o.applied_at IS NULL OR r.reserved_remaining_krw <> 0)", Integer.class, id);
    }

    private Actor actor() {
        return Actor.admin(ApiTestSupport.admin(accounts, jdbc).id());
    }

    private static ProductionSpec spec() {
        Shot a = new Shot("A", List.of("S1"), "NOVA on a rooftop under the moon", "it looks up",
                List.of(new Character("NOVA", "1.1", View.FRONT, "stands", "looks up")), List.of("mouth"), 0);
        Shot b = new Shot("B", List.of("S2"), "a quiet night sky", "stars turn", List.of(), List.of(), 0);
        return new ProductionSpec(PlanningJson.encode(SCRIPT).hash(), "calm", List.of(
                new Scene("1", "open", List.of("S1"), List.of(a)), new Scene("2", "close", List.of("S2"), List.of(b))),
                null, null, null, null);
    }

    private long request(String limit) throws Exception {
        var admin = ApiTestSupport.admin(accounts, jdbc);
        Actor actor = Actor.admin(admin.id());
        long channel = channels.create(ApiTestSupport.uniqueKey("nano-run"), "en", "UTC", null, actor).channel().id();
        policies.create("CONTENT_TYPE", channel, "SHORTS", "LIFETIME", new BigDecimal(limit), "UTC", null, actor);
        policies.create("CHANNEL", channel, null, "DAY", new BigDecimal("100000"), "UTC", null, actor);
        String key = ApiTestSupport.uniqueKey("nano-run");
        mvc.perform(post("/api/v1/production-requests").with(ApiTestSupport.as(admin)).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"channelId\":\"" + channel
                                + "\",\"contentType\":\"SHORTS\",\"pipelineVersion\":\"v2-media-3\"}"))
                .andExpect(status().isCreated());
        long id = jdbc.queryForObject("SELECT id FROM production_request WHERE request_key = ?", Long.class, key);
        specs.put(id, spec());
        long step = jdbc.queryForObject("SELECT id FROM production_step WHERE production_request_id = ? AND "
                + "stage = 'SCRIPT'", Long.class, id);
        jdbc.update("UPDATE production_request SET status = 'RUNNING', lease_owner = 'seed', lease_epoch = 1, "
                + "lease_until = UTC_TIMESTAMP(6) + INTERVAL 5 MINUTE WHERE id = ?", id);
        jdbc.update("UPDATE production_step SET status = 'RUNNING' WHERE id = ?", step);
        var owner = new StepOwner(id, step, "seed", 1);
        var issued = new ScriptVerdict.Issued("e1", "fake", "p1");
        var candidate = scripts.submit(owner, SCRIPT, EVIDENCE, issued);
        var scores = new HashMap<>(ScriptVerdict.MAXIMUM);
        scripts.review(owner, issued, new ScriptVerdict(ScriptVerdict.Word.PASS, 100, scores, List.of(), List.of(),
                "fake", "p1", candidate.scriptHash(), EVIDENCE), true);
        var fixtures = new com.aistudio.content.ContentFixtures(jdbc);
        long config = jdbc.queryForObject("SELECT channel_config_id FROM production_request WHERE id = ?", Long.class, id);
        var content = fixtures.content(channel, fixtures.topic(channel), config);
        long run = fixtures.activate(content.contentId(), content.revisionId(), 1);
        jdbc.update("UPDATE content_run SET status = 'RUNNING', started_at = UTC_TIMESTAMP(6) WHERE id = ?", run);
        jdbc.update("UPDATE production_request SET content_id = ?, run_id = ?, selection_hash = SHA2('s', 256) WHERE id = ?",
                content.contentId(), run, id);
        jdbc.update("UPDATE production_step SET status = 'SUCCEEDED' WHERE production_request_id = ? AND stage IN "
                + "('DISCOVER', 'SELECT', 'RESEARCH', 'SCRIPT', 'SCENES')", id);
        jdbc.update("UPDATE production_request SET lease_owner = NULL, lease_until = NULL WHERE id = ?", id);
        return id;
    }

    /** fal queue, billing and media host. Routes by URL; a submission is answered as {@link #submit} says. */
    private static final class Fal implements ProviderHttp {
        private static final tools.jackson.databind.json.JsonMapper JSON = JsonMapper.builder().build();
        final List<Call> posts = new ArrayList<>();
        final List<List<String>> sentReferences = new ArrayList<>();
        volatile String submit;
        volatile boolean billing;
        volatile int downloads;

        void reset() {
            posts.clear();
            sentReferences.clear();
            submit = "accept";
            billing = true;
            downloads = 0;
        }

        @Override
        public synchronized Reply send(Call call) throws Indeterminate {
            String uri = call.uri().toString();
            String base = "https://queue.fal.run/fal-ai/nano-banana-2/requests/" + JOB;
            if (call.method().equals("POST") && uri.equals("https://queue.fal.run/" + ProviderInputs.NANO_BANANA_EDIT)) {
                posts.add(call);
                List<String> hashes = new ArrayList<>();
                JSON.readTree(call.body()).path("image_urls").forEach(url -> hashes.add(FixtureCatalog.sha256(
                        java.util.Base64.getDecoder().decode(url.asString().substring(url.asString().indexOf(',') + 1)))));
                sentReferences.add(hashes);
                return switch (submit) {
                    case "lost" -> throw new Indeterminate("timeout", null);
                    case "422" -> json(422, "{\"detail\":\"rejected\"}");
                    default -> json(200, "{\"request_id\":\"" + JOB + "\",\"status_url\":\"" + base
                            + "/status\",\"response_url\":\"" + base + "\"}");
                };
            }
            if (uri.equals(base + "/status")) {
                return json(200, "{\"status\":\"COMPLETED\"}");
            }
            if (uri.startsWith("https://api.fal.ai/v1/models/billing-events?")) {
                return json(200, billing ? "{\"billing_events\":[{\"request_id\":\"" + JOB + "\",\"endpoint_id\":\""
                        + ProviderInputs.NANO_BANANA_EDIT + "\",\"cost_estimate_nano_usd\":67000000}],\"has_more\":false}"
                        : "{\"billing_events\":[],\"has_more\":false}");
            }
            if (uri.equals(base)) {
                return json(200, "{\"images\":[{\"url\":\"https://v3.fal.media/files/nano.png\",\"content_type\":"
                        + "\"image/png\",\"width\":768,\"height\":1376}]}");
            }
            if (uri.equals("https://v3.fal.media/files/nano.png")) {
                downloads++;
                return new Reply(200, "image/png", OUTPUT);
            }
            throw new AssertionError("Unexpected fal call " + call.method() + " " + uri);
        }

        private static Reply json(int status, String body) {
            return new Reply(status, "application/json", body.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Narration, the text-only image, clips and reviews. Every call records one send. */
    private static final class Suppliers implements AttemptMediaWork.Providers {
        final List<String> sent = new ArrayList<>();
        final Map<String, String> startFrames = new HashMap<>();
        private final short[] narration = narration();

        void reset() {
            sent.clear();
            startFrames.clear();
        }

        @Override
        public String reviewer() {
            return "fake-vision-1";
        }

        @Override
        public Observation narrate(AttemptMediaWork.Job job, Script script, String scriptHash) {
            sent.add("tts");
            return produced(job.operationId(), "100", List.of(file(Role.SOURCE_AUDIO, "audio/wav", "{}", wav()),
                    file(Role.PCM_AUDIO, "audio/wav", "{}", wav()),
                    file(Role.ALIGNMENT, "application/json", "{}", "{}".getBytes(StandardCharsets.UTF_8))));
        }

        @Override
        public Observation image(AttemptMediaWork.Job job, Shot shot, List<Reference> references) {
            sent.add("image:" + shot.id());
            return produced(job.operationId(), "100", List.of(file(Role.SOURCE_IMAGE, "image/png", "{}",
                    bytes("image" + job.operationId())), file(Role.NORMALIZED_IMAGE, "image/png", "{}",
                    bytes("nimage" + job.operationId()))));
        }

        @Override
        public Observation clip(AttemptMediaWork.Job job, Shot shot, byte[] startImage, int seconds,
                List<Reference> references) {
            sent.add("video:" + shot.id());
            startFrames.put(shot.id(), FixtureCatalog.sha256(startImage));
            return produced(job.operationId(), "150", List.of(file(Role.SOURCE_VIDEO, "video/mp4", "{}",
                    bytes("video" + job.operationId())), file(Role.NORMALIZED_VIDEO, "video/mp4", "{\"frames\":150}",
                    bytes("nvideo" + job.operationId()))));
        }

        @Override
        public Observation review(long operationId, String subject, String resultSha256) {
            sent.add("review:" + subject);
            return new Observation.Executed("prov-" + operationId, "COMPLETED", "PASS", sha("PASS" + operationId),
                    BigDecimal.TEN, sha("proof" + operationId), "fake");
        }

        @Override
        public Observation poll(long operationId) {
            return new Observation.Unknown(null, "UNREACHABLE");
        }

        private static Observation produced(long op, String amount, List<Payload> payloads) {
            return new Observation.Produced("prov-" + op, "COMPLETED", new BigDecimal(amount), sha("proof" + op), "fake",
                    payloads);
        }

        private static Payload file(Role role, String mime, String lineage, byte[] content) {
            return new Payload(role, mime, content.length, lineage, """
                    {"source":"fixture","provider":"FAKE","license":"test-only","evidenceRef":"fixture",
                    "commercialUse":true,"publish":true,"redistribution":false,"conditions":"",
                    "verifiedBy":"itest","verifiedAt":"2026-12-02T00:00:00Z"}
                    """, () -> new java.io.ByteArrayInputStream(content));
        }

        private static byte[] bytes(String text) {
            return text.getBytes(StandardCharsets.UTF_8);
        }

        private byte[] wav() {
            var buffer = java.nio.ByteBuffer.allocate(44 + narration.length * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            buffer.put(bytes("RIFF")).putInt(36 + narration.length * 2).put(bytes("WAVEfmt ")).putInt(16)
                    .putShort((short) 1).putShort((short) 1).putInt(RATE).putInt(RATE * 2).putShort((short) 2)
                    .putShort((short) 16).put(bytes("data")).putInt(narration.length * 2);
            for (short sample : narration) {
                buffer.putShort(sample);
            }
            return buffer.array();
        }

        private static String sha(String text) {
            return com.aistudio.content.command.CanonicalJson.sha256Hex(text);
        }

        /** Two spoken halves of four seconds around a half second pause. */
        private static short[] narration() {
            short[] pcm = new short[RATE * 17 / 2];
            for (int i = 0; i < pcm.length; i++) {
                boolean pause = i >= RATE * 4 && i < RATE * 9 / 2;
                pcm[i] = pause ? 0 : (short) (8000 * Math.sin(2 * Math.PI * 220 * i / RATE));
            }
            return pcm;
        }
    }
}
