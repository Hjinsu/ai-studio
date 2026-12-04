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
 * V2-05C-IMPL6-FIX: the billed scene image route through the real executor, ledger, attempt and media records with the
 * production database account. RV-01: the billing record is kept before the file, which then follows the shared proof
 * first contract. RV-02: an adopted image is reused without a new quote; only a new send is priced now. RV-03: the
 * lineage keeps the price version frozen with the dispatch. fal is a scripted HTTP fixture; no socket is opened.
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
@Import(NanoBananaRecoveryIT.Fakes.class)
class NanoBananaRecoveryIT {
    private static final TestDatabases.TestDatabase DB = TestDatabases.create();
    private static final String APP_USER = "it_nanofix_" + ProcessHandle.current().pid();
    private static final String APP_PASSWORD = UUID.randomUUID().toString();
    private static final String EVIDENCE = "e".repeat(64);
    private static final int RATE = 24_000;
    private static final String V1 = "fal-it-2026-12";
    private static final String V2 = "fal-it-2027-01";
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
    static volatile MediaSuppliers MEDIA;
    static volatile java.nio.file.Path ROOT;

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
            ROOT = java.nio.file.Files.createTempDirectory("ai-studio-nano-fix-it-").toRealPath();
            String root = ROOT.toString();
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
        @org.springframework.context.annotation.Primary
        NanoBananaSceneImages fixtureNanoImages(EffectAttemptService attempts, ExchangeRateService rates) {
            var mediaSuppliers = new MediaSuppliers(List.of(nano(V1, "0.08", Instant.now().plus(Duration.ofDays(30)))), fal, () -> null, () -> "itkey1234:itsecret5678",
                    () -> "itbill1234:itbilling5678", JsonMapper.builder().build(), Clock.systemUTC());
            MEDIA = mediaSuppliers;
            return new NanoBananaSceneImages(mediaSuppliers, attempts, rates, (Reference ref) -> files.get(ref.sha256()));
        }

        @Bean
        AttemptStageWork attemptStageWork(EffectAttemptService attempts, ScriptApprovalService scripts,
                ProductionHolds holds, AttemptMedia media, NanoBananaSceneImages nano) {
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
    void reset() throws Exception {
        suppliers.reset();
        fal.reset();
        files.clear();
        files.put(CATALOG.getFirst().sha256(), FRONT);
        setSku(nano(V1, "0.08", Instant.now().plus(Duration.ofDays(30))));
    }

    // ---------------------------------------------------------------- RV-01
    /** Download failure after billing, repeated polls, then normal redelivery: one send, one charge, one fixed deadline. */
    @Test
    void aBilledFileThatFailsToDownloadIsKeptByItsProofAndAdoptedWhenItArrives() throws Exception {
        long id = request("3000");
        fal.fileStatus = 503;
        run(); // narration, then the edit is accepted
        due(id);
        run(); // billed; the file does not come
        assertThat(steps(id)).containsEntry("IMAGE", "RECOVERY_REQUIRED");
        var proof = item(id, "image:A");
        assertThat(proof.get("proof")).isNotNull();
        assertThat(proof.get("deadline")).isNotNull();
        assertThat(proof.get("state")).isEqualTo("PROVEN");
        assertThat(usdStatus(id)).isNotEqualTo("UNKNOWN"); // its execution is proved, not unknown
        assertThat(recognized(id)).isEqualByComparingTo("100"); // not settled before its files are decided
        for (int i = 0; i < 3; i++) { // repeated polls: the same proof, the same deadline, no charge, no send
            due(id);
            run();
            assertThat(item(id, "image:A")).isEqualTo(proof);
            assertThat(recognized(id)).isEqualByComparingTo("100");
        }
        assertThat(fal.posts).hasSize(1);
        assertThat(fal.downloads).isEqualTo(4); // each poll reads the file again; nothing is resent

        fal.fileStatus = 200; // normal redelivery
        due(id);
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(item(id, "image:A").get("deadline")).isEqualTo(proof.get("deadline")); // never extended
        assertThat(recognized(id)).isEqualByComparingTo("640.5"); // the billed 0.067 USD once (100.5 KRW)
        assertThat(usdSettled(id)).isEqualTo(1);
        assertThat(suppliers.startFrames.get("A")).isEqualTo(stored(id, "image:A", "NORMALIZED_IMAGE"));
        int downloads = fal.downloads;
        run(); // the receipt is reused: no read, no send, no second settlement
        due(id);
        run();
        assertThat(fal.posts).hasSize(1);
        assertThat(fal.downloads).isEqualTo(downloads);
        assertThat(recognized(id)).isEqualByComparingTo("640.5");
        assertThat(open(id)).isZero();
    }

    /** Bad format, too small, corrupt and expired files after billing: charged once as executed, then a person decides. */
    @Test
    void aBilledFileThatCanNeverBeUsedSettlesOnceAsExecutedButFailed() throws Exception {
        Map<String, Runnable> cases = new java.util.LinkedHashMap<>();
        cases.put("bad format", () -> fal.output = "GIF89a-not-a-png".getBytes(StandardCharsets.UTF_8));
        cases.put("too small", () -> fal.output = NanoBananaSceneImagesTest.png(400, 400, 0x123456));
        cases.put("corrupt", () -> fal.output = NanoBananaSceneImagesTest.corrupt());
        cases.put("expired file", () -> fal.fileStatus = 404);
        cases.put("expired result", () -> fal.resultStatus = 404);
        for (var entry : cases.entrySet()) {
            String name = entry.getKey();
            suppliers.reset();
            fal.reset();
            long id = request("3000");
            entry.getValue().run();
            run();
            due(id);
            run();
            assertThat(code(id, "IMAGE")).as(name).isEqualTo("MEDIA_EXECUTED_FAILED");
            assertThat(item(id, "image:A").get("state")).as(name).isEqualTo("FAILED");
            assertThat(item(id, "image:A").get("proof")).as(name).isNotNull();
            assertThat(recognized(id)).as(name).isEqualByComparingTo("200.5"); // narration and the billed image
            assertThat(usdSettled(id)).as(name).isEqualTo(1);
            assertThat(open(id)).as(name).isZero();
            int downloads = fal.downloads;
            for (int i = 0; i < 2; i++) {
                due(id);
                run();
            }
            assertThat(fal.posts).as(name).hasSize(1);
            assertThat(fal.downloads).as(name).isEqualTo(downloads); // decided: never read again
            assertThat(recognized(id)).as(name).isEqualByComparingTo("200.5");
            assertThat(suppliers.sent).as(name).containsExactly("tts");
        }
    }

    /** A file that never arrives before the deadline fixed with the proof settles once as executed but failed. */
    @Test
    void aBilledFileStillMissingAtItsDeadlineSettlesOnceAsExecutedButFailed() throws Exception {
        long id = request("3000");
        fal.fileStatus = 503;
        run();
        due(id);
        jdbc.execute("CREATE OR REPLACE TRIGGER trg_test_elapsed BEFORE UPDATE ON production_media_item FOR EACH ROW FOLLOWS "
                + "trg_pmi_update BEGIN IF OLD.recovery_deadline_at IS NULL AND NEW.recovery_deadline_at IS NOT NULL THEN "
                + "SET NEW.recovery_deadline_at = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND; END IF; END");
        try {
            run();
        } finally {
            jdbc.execute("DROP TRIGGER trg_test_elapsed");
        }
        assertThat(code(id, "IMAGE")).isEqualTo("MEDIA_EXECUTED_FAILED");
        assertThat(recognized(id)).isEqualByComparingTo("200.5");
        int downloads = fal.downloads;
        fal.fileStatus = 200; // too late: the decision stands and is not paid again
        due(id);
        run();
        assertThat(fal.downloads).isEqualTo(downloads);
        assertThat(fal.posts).hasSize(1);
        assertThat(recognized(id)).isEqualByComparingTo("200.5");
    }

    // ---------------------------------------------------------------- RV-01a, RV-01b (IMPL6-FIX2)
    /** RV-01a: when the first file GET arrives, the charge and its deadline are already committed (seen from another connection). */
    @Test
    void theChargeIsCommittedBeforeTheFirstFileRead() throws Exception {
        long id = request("3000");
        List<Map<String, Object>> seen = new ArrayList<>();
        fal.onFileGet = () -> {
            if (seen.isEmpty()) {
                seen.add(item(id, "image:A")); // a separate pooled connection of the test, not the application's
            }
        };
        run();
        due(id);
        run();
        assertThat(seen).hasSize(1);
        assertThat(seen.getFirst().get("proof")).isNotNull();
        assertThat(seen.getFirst().get("deadline")).isNotNull();
        assertThat(seen.getFirst().get("state")).isEqualTo("PROVEN");
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(item(id, "image:A").get("deadline")).isEqualTo(seen.getFirst().get("deadline"));
        assertThat(fal.billingCalls).isEqualTo(1);
        assertThat(recognized(id)).isEqualByComparingTo("640.5");
    }

    /** RV-01a: when the charge cannot be committed, no file is read; it is committed and read on a later run. */
    @Test
    void aChargeThatIsNotCommittedNeverReadsTheFile() throws Exception {
        long id = request("3000");
        run();
        due(id);
        jdbc.execute("CREATE OR REPLACE TRIGGER trg_test_no_proof BEFORE UPDATE ON production_media_item FOR EACH ROW "
                + "FOLLOWS trg_pmi_update BEGIN IF OLD.execution_proof_sha256 IS NULL AND NEW.execution_proof_sha256 IS NOT "
                + "NULL THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'test: proof refused'; END IF; END");
        try {
            run();
        } finally {
            jdbc.execute("DROP TRIGGER trg_test_no_proof");
        }
        assertThat(item(id, "image:A").get("proof")).isNull();
        assertThat(fal.downloads).isZero();
        assertThat(recognized(id)).isEqualByComparingTo("100");
        due(id);
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(fal.posts).hasSize(1);
        assertThat(usdSettled(id)).isEqualTo(1);
        assertThat(recognized(id)).isEqualByComparingTo("640.5");
    }

    /** RV-01a: a process stopped during the file read keeps the committed charge; the resumed run keeps its deadline. */
    @Test
    void aStopDuringTheFileReadKeepsTheCommittedChargeAndItsDeadline() throws Exception {
        long id = request("3000");
        fal.onFileGet = () -> {
            throw new IllegalStateException("test: the process stops during the download");
        };
        run();
        due(id);
        run();
        var proof = item(id, "image:A");
        assertThat(proof.get("proof")).isNotNull();
        assertThat(proof.get("state")).isEqualTo("PROVEN");
        assertThat(recognized(id)).isEqualByComparingTo("100");
        fal.onFileGet = null;
        due(id);
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(item(id, "image:A").get("deadline")).isEqualTo(proof.get("deadline"));
        assertThat(item(id, "image:A").get("proof")).isEqualTo(proof.get("proof"));
        assertThat(fal.billingCalls).isEqualTo(1);
        assertThat(fal.posts).hasSize(1);
        assertThat(usdSettled(id)).isEqualTo(1);
        assertThat(recognized(id)).isEqualByComparingTo("640.5");
    }

    /** RV-01b: with the charge committed, the file is recovered while Billing Events answers 503; it is not asked again. */
    @Test
    void aCommittedChargeRecoversItsFileWhileBillingEventsIsDown() throws Exception {
        long id = request("3000");
        fal.fileStatus = 503;
        run();
        due(id);
        run();
        var proof = item(id, "image:A");
        assertThat(proof.get("proof")).isNotNull();
        assertThat(fal.billingCalls).isEqualTo(1);
        fal.fileStatus = 200;
        fal.billingStatus = 503;
        due(id);
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(fal.billingCalls).isEqualTo(1);
        assertThat(fal.posts).hasSize(1);
        assertThat(usdSettled(id)).isEqualTo(1);
        assertThat(recognized(id)).isEqualByComparingTo("640.5"); // the committed 0.067 USD, once
        assertThat(item(id, "image:A").get("deadline")).isEqualTo(proof.get("deadline"));
        assertThat(suppliers.startFrames.get("A")).isEqualTo(stored(id, "image:A", "NORMALIZED_IMAGE"));
        assertThat(lineage(id, "image:A", "SOURCE_IMAGE")).contains("\"priceVersion\":\"" + V1 + "\"");
    }

    /** RV-01b: once the fixed deadline has passed, a file that arrives late is never adopted. */
    @Test
    void aCommittedChargePastItsDeadlineNeverAdoptsALateFile() throws Exception {
        long id = request("3000");
        fal.fileStatus = 503;
        run();
        due(id);
        jdbc.execute("CREATE OR REPLACE TRIGGER trg_test_deadline BEFORE UPDATE ON production_media_item FOR EACH ROW "
                + "FOLLOWS trg_pmi_update BEGIN IF OLD.recovery_deadline_at IS NULL AND NEW.recovery_deadline_at IS NOT NULL "
                + "THEN SET NEW.recovery_deadline_at = UTC_TIMESTAMP(6) + INTERVAL 2 SECOND; END IF; END");
        try {
            run();
        } finally {
            jdbc.execute("DROP TRIGGER trg_test_deadline");
        }
        assertThat(item(id, "image:A").get("state")).isEqualTo("PROVEN");
        Thread.sleep(2_500);
        int downloads = fal.downloads;
        fal.fileStatus = 200;
        fal.billingStatus = 503;
        due(id);
        run();
        assertThat(code(id, "IMAGE")).isEqualTo("MEDIA_EXECUTED_FAILED");
        assertThat(item(id, "image:A").get("state")).isEqualTo("FAILED");
        assertThat(fal.downloads).isEqualTo(downloads);
        assertThat(fal.billingCalls).isEqualTo(1);
        assertThat(recognized(id)).isEqualByComparingTo("200.5");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_media_asset a JOIN production_media_item i ON "
                + "i.id = a.item_id WHERE i.production_request_id = ? AND a.state = 'FINAL' AND i.target_key LIKE 'image:A%'",
                Integer.class, id)).isZero();
    }

    // ---------------------------------------------------------------- RV3-01 (IMPL6-FIX3)
    /** A stored proof of another request, job or binding: past its deadline nothing is downloaded, adopted or settled. */
    @Test
    void aProofThatIsNotThisEffectsOwnIsNeverSettledAtItsDeadline() throws Exception {
        Map<String, String[]> cases = new java.util.LinkedHashMap<>();
        cases.put("request hash", new String[] {proofTamper("$.requestHash", "REPEAT('0', 64)"), null});
        cases.put("job id", new String[] {proofTamper("$.providerRequestId", "'nano-job-foreign'"), null});
        cases.put("binding", new String[] {null, null}); // the binding is changed after the proof is committed
        for (var entry : cases.entrySet()) {
            String name = entry.getKey();
            suppliers.reset();
            fal.reset();
            long id = request("3000");
            fal.fileStatus = 503;
            run(); // sent
            due(id);
            plant(entry.getValue()[0], "trg_test_proof", () -> plant(deadlineIn2s(), "trg_test_deadline", this::run));
            var proof = item(id, "image:A");
            assertThat(proof.get("proof")).as(name).isNotNull();
            int downloads = fal.downloads;
            if ("binding".equals(name)) {
                assertThat(jdbc.update("UPDATE production_provider_binding b JOIN provider_operation o ON o.id = "
                        + "b.operation_id SET b.supplier_route = 'fal:fal-ai/flux/schnell' WHERE o.production_request_id = ?",
                        id)).isEqualTo(1);
            }
            Thread.sleep(2_500);
            fal.fileStatus = 200;
            fal.billingStatus = 503;
            for (int i = 0; i < 2; i++) {
                due(id);
                run();
            }
            assertThat(code(id, "IMAGE")).as(name).isEqualTo("EFFECT_PROOF_UNOWNED");
            assertThat(usdStatus(id)).as(name).isEqualTo("UNKNOWN"); // left to the administrator's recovery
            assertThat(usdSettled(id)).as(name).isZero();
            assertThat(recognized(id)).as(name).isEqualByComparingTo("100"); // narration only
            assertThat(item(id, "image:A")).as(name).isEqualTo(proof); // kept as it is, not failed or extended
            assertThat(finalAssets(id)).as(name).isZero();
            assertThat(fal.downloads).as(name).isEqualTo(downloads);
            assertThat(fal.posts).as(name).hasSize(1);
        }
    }

    /** A foreign proof is not used to adopt files already staged locally. */
    @Test
    void aProofThatIsNotThisEffectsOwnNeverAdoptsLocallyStagedFiles() throws Exception {
        long id = request("3000");
        run();
        due(id);
        // the file is staged, then the step stops before the bundle is finalized
        plant("CREATE OR REPLACE TRIGGER trg_test_no_final BEFORE UPDATE ON production_media_item FOR EACH ROW FOLLOWS "
                + "trg_pmi_update BEGIN IF NEW.state = 'FINALIZED' AND OLD.state <> 'FINALIZED' THEN SIGNAL SQLSTATE '45000' "
                + "SET MESSAGE_TEXT = 'test: stop before finalize'; END IF; END", "trg_test_no_final", this::run);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_media_asset a JOIN production_media_item i ON "
                + "i.id = a.item_id WHERE i.production_request_id = ? AND i.target_key = 'image:A@1.1' AND a.state = 'STAGED'",
                Integer.class, id)).isEqualTo(2);
        int downloads = fal.downloads;
        rewriteProof(id, "$.requestHash", "REPEAT('0', 64)");
        due(id);
        run();
        assertThat(code(id, "IMAGE")).isEqualTo("EFFECT_PROOF_UNOWNED");
        assertThat(usdStatus(id)).isEqualTo("UNKNOWN");
        assertThat(usdSettled(id)).isZero();
        assertThat(recognized(id)).isEqualByComparingTo("100");
        assertThat(finalAssets(id)).isZero();
        assertThat(fal.downloads).isEqualTo(downloads);
        assertThat(fal.posts).hasSize(1);
    }

    private record Quarantined(long requestId, long operationId, String job, String hash) {}

    private Quarantined quarantine(boolean expire) throws Exception {
        long id = request("3000");
        fal.fileStatus = 503;
        run();
        due(id);
        plant(proofTamper("$.requestHash", "REPEAT('0', 64)"), "trg_test_proof",
                () -> plant(expire ? deadlineIn2s() : null, "trg_test_deadline", this::run));
        due(id);
        run();
        assertThat(code(id, "IMAGE")).isEqualTo("EFFECT_PROOF_UNOWNED");
        assertThat(usdStatus(id)).isEqualTo("UNKNOWN");
        long op = jdbc.queryForObject("SELECT id FROM provider_operation WHERE production_request_id = ? "
                + "AND logical_target = 'image:A'", Long.class, id);
        String job = jdbc.queryForObject("SELECT provider_request_id FROM provider_operation WHERE id = ?", String.class, op);
        return new Quarantined(id, op, job, (String) item(id, "image:A").get("proof"));
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder verify(
            Quarantined q, String key, String reason) {
        return post("/api/v1/production-requests/{id}/operations/{op}/charge-verification",
                q.requestId(), q.operationId()).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(PlanningJson.encode(Map.of(
                        "storedProofSha256", q.hash(), "providerRequestId", q.job(), "reason", reason)).json());
    }

    @Test
    void chargeVerificationRejectsUnauthorizedAndMismatchedSubjectsWithoutReadingBilling() throws Exception {
        var q = quarantine(false);
        int reads = fal.billingCalls;
        var admin = ApiTestSupport.admin(accounts, jdbc);
        String key = ApiTestSupport.uniqueKey("charge-verification");
        mvc.perform(verify(q, key, "review")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf().asHeader()))
                .andExpect(status().isUnauthorized());
        mvc.perform(verify(q, key, "review")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("viewer")))
                .andExpect(status().isForbidden());
        mvc.perform(verify(q, key, "review")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("viewer"))
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf().asHeader()))
                .andExpect(status().isForbidden());
        var authentication = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(admin,
                null, List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN")));
        mvc.perform(verify(q, key, "review").with(org.springframework.security.test.web.servlet.request
                .SecurityMockMvcRequestPostProcessors.authentication(authentication))).andExpect(status().isForbidden());
        for (var mismatch : List.of(
                new Quarantined(q.requestId(), q.operationId(), q.job(), "0".repeat(64)),
                new Quarantined(q.requestId(), q.operationId(), "nano-job-foreign", q.hash()))) {
            mvc.perform(verify(mismatch, key, "review").with(ApiTestSupport.as(admin))).andExpect(status().isConflict());
        }
        long otherRequest = request("3000");
        jdbc.update("UPDATE production_request SET lease_owner = 'other-fixture', "
                + "lease_until = UTC_TIMESTAMP(6) + INTERVAL 5 MINUTE WHERE id = ?", otherRequest);
        var other = new Quarantined(otherRequest, q.operationId(), q.job(), q.hash());
        mvc.perform(verify(other, key, "review").with(ApiTestSupport.as(admin))).andExpect(status().isNotFound());
        mvc.perform(verify(q, key, "review").with(ApiTestSupport.as(admin)).content(PlanningJson.encode(Map.of(
                "storedProofSha256", q.hash(), "providerRequestId", q.job(), "reason", "review", "amount", "0")).json()))
                .andExpect(status().isBadRequest());
        jdbc.update("UPDATE production_provider_binding SET supplier_route = 'fal:fal-ai/flux/schnell' WHERE operation_id = ?",
                q.operationId());
        mvc.perform(verify(q, key, "review").with(ApiTestSupport.as(admin))).andExpect(status().isConflict());
        assertThat(fal.billingCalls).isEqualTo(reads);
        assertThat(usdStatus(q.requestId())).isEqualTo("UNKNOWN");
        assertThat(usdSettled(q.requestId())).isZero();
    }

    @Test
    void administratorVerifiesOnlyUniqueBillingAndNeverAdoptsMediaBeforeOrAfterDeadline() throws Exception {
        var admin = ApiTestSupport.admin(accounts, jdbc);
        for (boolean expired : List.of(false, true)) {
            fal.reset();
            var q = quarantine(expired);
            if (expired) {
                Thread.sleep(2_500);
            }
            String key = ApiTestSupport.uniqueKey("charge-verification");
            var original = item(q.requestId(), "image:A");
            fal.fileStatus = 200;
            fal.resultStatus = 404;
            fal.billingStatus = 503;
            mvc.perform(verify(q, key, "review").with(ApiTestSupport.as(admin))).andExpect(status().isConflict());
            fal.billingStatus = 200;
            String matching = "{\"request_id\":\"" + q.job() + "\",\"endpoint_id\":\""
                    + ProviderInputs.NANO_BANANA_EDIT + "\",\"cost_estimate_nano_usd\":67000000}";
            for (String rows : List.of("", matching + "," + matching, matching.replace(ProviderInputs.NANO_BANANA_EDIT,
                    "fal-ai/flux/schnell"), matching.replace(q.job(), "nano-job-foreign"),
                    matching.replace("67000000", "80000001"))) {
                fal.billingRows = rows;
                mvc.perform(verify(q, key, "review").with(ApiTestSupport.as(admin))).andExpect(status().isConflict());
                assertThat(usdStatus(q.requestId())).isEqualTo("UNKNOWN");
                assertThat(usdSettled(q.requestId())).isZero();
            }
            fal.billingRows = null;
            int reads = fal.billingCalls;
            mvc.perform(verify(q, key, "review").with(ApiTestSupport.as(admin))).andExpect(status().isNoContent())
                    .andExpect(ApiTestSupport.matchesContract());
            assertThat(item(q.requestId(), "image:A")).isEqualTo(original);
            mvc.perform(verify(q, key, "review").with(ApiTestSupport.as(admin))).andExpect(status().isNoContent());
            mvc.perform(verify(q, key, "different").with(ApiTestSupport.as(admin))).andExpect(status().isConflict());
            String secondKey = ApiTestSupport.uniqueKey("charge-verification");
            mvc.perform(verify(q, secondKey, "second review").with(ApiTestSupport.as(admin))).andExpect(status().isNoContent());
            assertThat(fal.billingCalls).isEqualTo(reads + 1);
            assertThat(fal.billingUri).contains("&start=");
            assertResolution(q, admin.id());
            due(q.requestId());
            run();
            assertThat(code(q.requestId(), "IMAGE")).isEqualTo("MEDIA_EXECUTED_FAILED");
            assertThat(finalAssets(q.requestId())).isZero();
        }
    }

    @Test
    void chargeVerificationRollsBackSettlementWhenAuditInsertFails() throws Exception {
        var q = quarantine(false);
        String key = ApiTestSupport.uniqueKey("charge-verification");
        var admin = ApiTestSupport.admin(accounts, jdbc);
        jdbc.execute("CREATE TRIGGER trg_test_charge_audit BEFORE INSERT ON audit_event FOR EACH ROW "
                + "BEGIN IF NEW.action = 'PRODUCTION_EFFECT_CHARGE_VERIFIED' THEN SIGNAL SQLSTATE '45000' "
                + "SET MESSAGE_TEXT = 'test: stop charge audit'; END IF; END");
        try {
            mvc.perform(verify(q, key, "review").with(ApiTestSupport.as(admin))).andExpect(status().isInternalServerError());
            assertThat(usdStatus(q.requestId())).isEqualTo("UNKNOWN");
            assertThat(usdSettled(q.requestId())).isZero();
            assertThat(recognized(q.requestId())).isEqualByComparingTo("100");
            assertThat(jdbc.queryForObject("SELECT evidence_hash FROM provider_operation WHERE id = ?", String.class,
                    q.operationId())).isNull();
        } finally {
            jdbc.execute("DROP TRIGGER trg_test_charge_audit");
        }
        mvc.perform(verify(q, key, "review").with(ApiTestSupport.as(admin))).andExpect(status().isNoContent());
        assertResolution(q, admin.id());
    }

    @Test
    void twoAdministratorCommandsAndWorkerRecoveryCanRaceWithoutDuplicateSettlement() throws Exception {
        var q = quarantine(false);
        var admin = ApiTestSupport.admin(accounts, jdbc);
        var reading = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        fal.onBilling = () -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            reading.countDown();
            try {
                assertThat(release.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        };
        String first = ApiTestSupport.uniqueKey("charge-verification");
        String second = ApiTestSupport.uniqueKey("charge-verification");
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(3)) {
            var a = pool.submit(() -> mvc.perform(verify(q, first, "review").with(ApiTestSupport.as(admin)))
                    .andReturn().getResponse().getStatus());
            try {
                assertThat(reading.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                var b = pool.submit(() -> mvc.perform(verify(q, second, "review").with(ApiTestSupport.as(admin)))
                        .andReturn().getResponse().getStatus());
                var worker = pool.submit(() -> {
                    due(q.requestId());
                    run();
                });
                worker.get(10, java.util.concurrent.TimeUnit.SECONDS);
                assertThat(usdStatus(q.requestId())).isEqualTo("UNKNOWN");
                release.countDown();
                assertThat(a.get(10, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(204);
                assertThat(b.get(10, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(204);
            } finally {
                release.countDown();
                fal.onBilling = null;
            }
        }
        assertResolution(q, admin.id());
    }

    private void assertResolution(Quarantined q, long adminId) {
        assertThat(usdSettled(q.requestId())).isEqualTo(1);
        assertThat(recognized(q.requestId())).isEqualByComparingTo("200.5");
        assertThat(finalAssets(q.requestId())).isZero();
        assertThat(fal.downloads).isZero();
        assertThat(fal.posts).hasSize(1);
        var receipt = jdbc.queryForMap("SELECT evidence_json, basis_sha256, receipt_outcome "
                + "FROM provider_operation WHERE id = ?", q.operationId());
        assertThat(receipt.get("receipt_outcome")).isEqualTo("EXECUTED_FAILED");
        assertThat(receipt.get("evidence_json").toString()).contains("nanoUSD=67000000", "replySha256=");
        assertThat(receipt.get("basis_sha256")).isNotEqualTo(q.hash());
        assertThat(item(q.requestId(), "image:A").get("proof")).isEqualTo(q.hash());
        assertThat(jdbc.queryForList("SELECT details_json FROM audit_event WHERE action = 'PRODUCTION_EFFECT_CHARGE_VERIFIED' "
                + "AND actor_user_id = ? AND JSON_VALUE(details_json, '$.operationId') = ?", String.class,
                adminId, q.operationId())).singleElement().asString().contains(q.hash(),
                        receipt.get("basis_sha256").toString(), q.job(), "EXECUTED_FAILED", "0.067");
    }

    private static String proofTamper(String path, String value) {
        return "CREATE OR REPLACE TRIGGER trg_test_proof BEFORE UPDATE ON production_media_item FOR EACH ROW FOLLOWS "
                + "trg_pmi_update BEGIN IF OLD.execution_proof_sha256 IS NULL AND NEW.execution_proof_sha256 IS NOT NULL "
                + "THEN SET NEW.execution_proof_json = JSON_SET(NEW.execution_proof_json, '" + path + "', " + value + "); "
                + "SET NEW.execution_proof_sha256 = SHA2(NEW.execution_proof_json, 256); END IF; END";
    }

    private static String deadlineIn2s() {
        return "CREATE OR REPLACE TRIGGER trg_test_deadline BEFORE UPDATE ON production_media_item FOR EACH ROW FOLLOWS "
                + "trg_pmi_update BEGIN IF OLD.recovery_deadline_at IS NULL AND NEW.recovery_deadline_at IS NOT NULL "
                + "THEN SET NEW.recovery_deadline_at = UTC_TIMESTAMP(6) + INTERVAL 2 SECOND; END IF; END";
    }

    /** Runs the action with a test trigger in place; a null trigger runs it as it is. */
    private void plant(String trigger, String name, Runnable action) {
        if (trigger == null) {
            action.run();
            return;
        }
        jdbc.execute(trigger);
        try {
            action.run();
        } finally {
            jdbc.execute("DROP TRIGGER " + name);
        }
    }

    /** The database refuses to change a stored proof, so its guard is lifted for this one test write only. */
    private void rewriteProof(long id, String path, String value) {
        String guard = jdbc.queryForObject("SHOW CREATE TRIGGER trg_pmi_update",
                (row, n) -> row.getString("SQL Original Statement"));
        jdbc.execute("DROP TRIGGER trg_pmi_update");
        try {
            String changed = "JSON_SET(execution_proof_json, '" + path + "', " + value + ")";
            assertThat(jdbc.update("UPDATE production_media_item SET execution_proof_sha256 = SHA2(" + changed + ", 256), "
                    + "execution_proof_json = " + changed + " WHERE production_request_id = ? AND target_key = 'image:A@1.1'",
                    id)).isEqualTo(1);
        } finally {
            jdbc.execute(guard);
        }
    }

    private int finalAssets(long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM production_media_asset a JOIN production_media_item i ON "
                + "i.id = a.item_id WHERE i.production_request_id = ? AND a.state = 'FINAL' AND i.target_key LIKE 'image:A%'",
                Integer.class, id);
    }

    // ---------------------------------------------------------------- RV-02, RV-03
    /** A price renewal or an expired quote after adoption: the adopted image is reused, nothing is quoted or sent. */
    @Test
    void anAdoptedImageIsReusedAfterAPriceRenewalOrAnExpiredQuote() throws Exception {
        for (String change : List.of("price version", "quote expiry")) {
            suppliers.reset();
            fal.reset();
            setSku(nano(V1, "0.08", Instant.now().plus(Duration.ofDays(30))));
            long id = request("3000");
            suppliers.clipPending = true;
            run();
            due(id);
            run(); // image adopted, clip A accepted and waiting
            assertThat(suppliers.sent).as(change).contains("video:A");
            setSku("price version".equals(change) ? nano(V2, "0.09", Instant.now().plus(Duration.ofDays(30)))
                    : nano(V1, "0.08", Instant.now().minusSeconds(60)));
            suppliers.clipPending = false;
            suppliers.polls = Suppliers::clipResult;
            due(id);
            run();
            assertThat(steps(id)).as(change).containsEntry("IMAGE", "SUCCEEDED");
            assertThat(fal.posts).as(change).hasSize(1);
            assertThat(usdOperations(id)).as(change).isEqualTo(1); // no new quote, reservation or send
            assertThat(recognized(id)).as(change).isEqualByComparingTo("640.5");
            assertThat(suppliers.startFrames.get("A")).as(change).isEqualTo(stored(id, "image:A", "NORMALIZED_IMAGE"));
            assertThat(open(id)).as(change).isZero();
        }
    }

    /** RV-03: recovered after an SKU change, the result keeps the dispatched price version and starts the clip. */
    @Test
    void aJobRecoveredAfterAnSkuChangeKeepsItsDispatchedPriceAndStartsTheClip() throws Exception {
        long id = request("3000");
        run(); // sent at V1, waiting
        setSku(nano(V2, "0.09", Instant.now().plus(Duration.ofDays(30))));
        due(id);
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(fal.posts).hasSize(1);
        assertThat(bindings(id)).containsExactly(V1);
        assertThat(lineage(id, "image:A", "SOURCE_IMAGE")).contains("\"priceVersion\":\"" + V1 + "\"").doesNotContain(V2);
        assertThat(lineage(id, "image:A", "NORMALIZED_IMAGE")).contains("\"priceVersion\":\"" + V1 + "\"");
        assertThat(recognized(id)).isEqualByComparingTo("640.5"); // the billed amount; neither price changes it
        assertThat(usdReserved(id)).containsExactly(new BigDecimal("0.080000000000"));
        String normalized = stored(id, "image:A", "NORMALIZED_IMAGE");
        assertThat(suppliers.startFrames.get("A")).isEqualTo(normalized); // the reused image starts the Wan clip
    }

    /** A rejected image is drawn again: that new send is quoted at the current price, rights and rate. */
    @Test
    void aNewSendAfterAPriceRenewalIsQuotedAtTheCurrentPrice() throws Exception {
        long id = request("3000");
        suppliers.reject.add("image:A");
        run(); // sent at V1
        setSku(nano(V2, "0.09", Instant.now().plus(Duration.ofDays(30))));
        due(id);
        run(); // V1 result adopted and rejected by review; the approved retry is sent at V2
        assertThat(fal.posts).hasSize(2);
        assertThat(bindings(id)).containsExactly(V1, V2);
        assertThat(usdReserved(id)).containsExactly(new BigDecimal("0.080000000000"), new BigDecimal("0.090000000000"));
        assertThat(fal.sentReferences).containsExactly(List.of(CATALOG.getFirst().sha256()),
                List.of(CATALOG.getFirst().sha256()));
        due(id);
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(fal.posts).hasSize(2);
        assertThat(recognized(id)).isEqualByComparingTo("751"); // two billed images and one more review
        assertThat(lineage(id, "image:A@1.2", "SOURCE_IMAGE")).contains("\"priceVersion\":\"" + V2 + "\"");

        setSku(nano(V2, "0.09", Instant.now().minusSeconds(60)));
        long expired = request("3000");
        run();
        assertThat(code(expired, "IMAGE")).isEqualTo("PROVIDER_PRICE_EXPIRED"); // a new send is never made at it
        assertThat(fal.posts).hasSize(2);
    }

    /** A reused image whose stored file was changed stops the shot before its clip is priced or sent. */
    @Test
    void aTamperedStoredImageIsNotReused() throws Exception {
        long id = request("3000");
        suppliers.clipPending = true;
        run();
        due(id);
        run(); // image adopted, clip A waiting
        var file = ROOT.resolve(jdbc.queryForObject("SELECT a.relative_path FROM production_media_asset a JOIN "
                + "production_media_item i ON i.id = a.item_id WHERE i.production_request_id = ? AND i.target_key LIKE "
                + "'image:A%' AND a.role = 'NORMALIZED_IMAGE' AND a.state = 'FINAL'", String.class, id));
        byte[] bytes = java.nio.file.Files.readAllBytes(file);
        bytes[bytes.length / 2] ^= 0x01;
        file.toFile().setWritable(true);
        java.nio.file.Files.write(file, bytes);
        suppliers.clipPending = false;
        suppliers.polls = Suppliers::clipResult;
        due(id);
        run();
        assertThat(code(id, "IMAGE")).isEqualTo("MEDIA_INPUT_INTEGRITY");
        assertThat(suppliers.sent).doesNotContain("image:B");
        assertThat(fal.posts).hasSize(1);
        assertThat(usdOperations(id)).isEqualTo(1);
    }

    private static ApprovedSku nano(String priceVersion, String price, Instant validUntil) {
        return new ApprovedSku(true, "fal", ProviderInputs.NANO_BANANA_EDIT, Output.IMAGE,
                ProviderInputs.NANO_BANANA_EDIT, priceVersion, "USD", Map.of(Unit.IMAGE, new BigDecimal(price)),
                validUntil, true, true, new ApprovedSku.Rights("supplier-terms-it", "docs/evidence/it", "itest",
                        Instant.parse("2026-12-01T00:00:00Z"), "test only"), "fal-ai/nano-banana-2");
    }

    /** The approved SKU list is configuration; a renewal replaces it while a request is under way. */
    private static void setSku(ApprovedSku sku) throws Exception {
        var field = MediaSuppliers.class.getDeclaredField("skus");
        field.setAccessible(true);
        field.set(MEDIA, Map.of(sku.namespace() + "|" + sku.sku(), sku));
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

    private Map<String, Object> item(long id, String target) {
        return jdbc.queryForMap("SELECT execution_proof_sha256 AS proof, recovery_deadline_at AS deadline, state FROM "
                + "production_media_item WHERE production_request_id = ? AND target_key = ?", id, target + "@1.1");
    }

    private String stored(long id, String target, String role) {
        return jdbc.queryForObject("SELECT a.sha256 FROM production_media_asset a JOIN production_media_item i ON "
                + "i.id = a.item_id WHERE i.production_request_id = ? AND i.target_key LIKE ? AND a.role = ? "
                + "AND a.state = 'FINAL'", String.class, id, target + "%", role);
    }

    private String lineage(long id, String target, String role) {
        return jdbc.queryForObject("SELECT a.lineage_json FROM production_media_asset a JOIN production_media_item i ON "
                + "i.id = a.item_id WHERE i.production_request_id = ? AND i.target_key LIKE ? AND a.role = ? "
                + "AND a.state = 'FINAL'", String.class, id, target + "%", role);
    }

    private List<String> bindings(long id) {
        return jdbc.queryForList("SELECT b.price_version FROM production_provider_binding b JOIN provider_operation o ON "
                + "o.id = b.operation_id WHERE o.production_request_id = ? ORDER BY o.id", String.class, id);
    }

    private List<BigDecimal> usdReserved(long id) {
        return jdbc.queryForList("SELECT r.estimate_original FROM provider_operation o JOIN budget_reservation r ON "
                + "r.id = o.reservation_id WHERE o.production_request_id = ? AND r.original_currency = 'USD' ORDER BY o.id",
                BigDecimal.class, id);
    }

    private int usdOperations(long id) {
        return usdReserved(id).size();
    }

    private String usdStatus(long id) {
        return jdbc.queryForObject("SELECT o.status FROM provider_operation o JOIN budget_reservation r ON "
                + "r.id = o.reservation_id WHERE o.production_request_id = ? AND r.original_currency = 'USD'", String.class, id);
    }

    private int usdSettled(long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation o JOIN budget_reservation r ON "
                + "r.id = o.reservation_id WHERE o.production_request_id = ? AND r.original_currency = 'USD' AND "
                + "o.status = 'SETTLED' AND r.reserved_remaining_krw = 0", Integer.class, id);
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

    /** fal queue, billing and media host. Routes by URL; each accepted submission gets its own job. */
    private static final class Fal implements ProviderHttp {
        private static final tools.jackson.databind.json.JsonMapper JSON = JsonMapper.builder().build();
        private static final String QUEUE = "https://queue.fal.run/fal-ai/nano-banana-2/requests/";
        final List<Call> posts = new ArrayList<>();
        final List<List<String>> sentReferences = new ArrayList<>();
        volatile int downloads;
        volatile int fileStatus;
        volatile int resultStatus;
        volatile int billingStatus;
        volatile int billingCalls;
        volatile String billingRows;
        volatile String billingUri;
        volatile Runnable onBilling;
        volatile byte[] output;
        /** Runs when a file GET arrives, before it is answered; may throw to stop the process there. */
        volatile Runnable onFileGet;

        void reset() {
            posts.clear();
            sentReferences.clear();
            downloads = 0;
            fileStatus = 200;
            resultStatus = 200;
            billingStatus = 200;
            billingCalls = 0;
            billingRows = null;
            billingUri = null;
            onBilling = null;
            output = OUTPUT;
            onFileGet = null;
        }

        @Override
        public synchronized Reply send(Call call) throws Indeterminate {
            String uri = call.uri().toString();
            if (call.method().equals("POST") && uri.equals("https://queue.fal.run/" + ProviderInputs.NANO_BANANA_EDIT)) {
                posts.add(call);
                List<String> hashes = new ArrayList<>();
                JSON.readTree(call.body()).path("image_urls").forEach(url -> hashes.add(FixtureCatalog.sha256(
                        java.util.Base64.getDecoder().decode(url.asString().substring(url.asString().indexOf(',') + 1)))));
                sentReferences.add(hashes);
                String job = "nano-job-" + posts.size();
                return json(200, "{\"request_id\":\"" + job + "\",\"status_url\":\"" + QUEUE + job
                        + "/status\",\"response_url\":\"" + QUEUE + job + "\"}");
            }
            if (uri.startsWith(QUEUE) && uri.endsWith("/status")) {
                return json(200, "{\"status\":\"COMPLETED\"}");
            }
            if (uri.startsWith("https://api.fal.ai/v1/models/billing-events?")) {
                billingCalls++;
                billingUri = uri;
                var callback = onBilling;
                if (callback != null) {
                    callback.run();
                }
                if (billingStatus != 200) {
                    return json(billingStatus, "{\"detail\":\"unavailable\"}");
                }
                String job = uri.substring(uri.indexOf("request_id=") + "request_id=".length(), uri.indexOf("&limit="));
                String rows = billingRows == null ? "{\"request_id\":\"" + job + "\",\"endpoint_id\":\""
                        + ProviderInputs.NANO_BANANA_EDIT + "\",\"cost_estimate_nano_usd\":67000000}" : billingRows;
                return json(200, "{\"billing_events\":[" + rows + "],\"has_more\":false}");
            }
            if (uri.startsWith(QUEUE)) {
                String job = uri.substring(QUEUE.length());
                return resultStatus != 200 ? json(resultStatus, "{\"detail\":\"gone\"}")
                        : json(200, "{\"images\":[{\"url\":\"https://v3.fal.media/files/" + job + ".png\","
                                + "\"content_type\":\"image/png\",\"width\":768,\"height\":1376}]}");
            }
            if (uri.startsWith("https://v3.fal.media/files/nano-job-")) {
                downloads++;
                if (onFileGet != null) {
                    onFileGet.run();
                }
                return fileStatus != 200 ? new Reply(fileStatus, "text/plain", new byte[0])
                        : new Reply(200, "image/png", output);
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
        /** Subjects whose next review rejects the result once. */
        final java.util.Set<String> reject = ConcurrentHashMap.newKeySet();
        private final short[] narration = narration();
        volatile boolean clipPending;
        volatile java.util.function.LongFunction<Observation> polls = op -> new Observation.Unknown(null, "UNREACHABLE");

        void reset() {
            sent.clear();
            startFrames.clear();
            reject.clear();
            clipPending = false;
            polls = op -> new Observation.Unknown(null, "UNREACHABLE");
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
            if (clipPending) {
                return new Observation.Accepted("job-" + job.operationId(), "IN_QUEUE");
            }
            return produced(job.operationId(), "150", List.of(file(Role.SOURCE_VIDEO, "video/mp4", "{}",
                    bytes("video" + job.operationId())), file(Role.NORMALIZED_VIDEO, "video/mp4", "{\"frames\":150}",
                    bytes("nvideo" + job.operationId()))));
        }

        @Override
        public Observation review(long operationId, String subject, String resultSha256) {
            sent.add("review:" + subject);
            String verdict = reject.remove(subject) ? "REJECT" : "PASS";
            return new Observation.Executed("prov-" + operationId, "COMPLETED", verdict, sha(verdict + operationId),
                    BigDecimal.TEN, sha("proof" + operationId), "fake");
        }

        @Override
        public Observation poll(long operationId) {
            return polls.apply(operationId);
        }

        static Observation clipResult(long op) {
            return new Observation.Produced("job-" + op, "COMPLETED", new BigDecimal("150"), sha("proof" + op), "fake",
                    List.of(file(Role.SOURCE_VIDEO, "video/mp4", "{}", bytes("video" + op)),
                            file(Role.NORMALIZED_VIDEO, "video/mp4", "{\"frames\":150}", bytes("nvideo" + op))));
        }

        static Observation produced(long op, String amount, List<Payload> payloads) {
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
