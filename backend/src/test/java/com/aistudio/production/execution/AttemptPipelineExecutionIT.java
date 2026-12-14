package com.aistudio.production.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.aistudio.ApiTestSupport;
import com.aistudio.TestDatabases;
import com.aistudio.audit.AuditService.Actor;
import com.aistudio.budget.BudgetControlService;
import com.aistudio.budget.BudgetPolicyService;
import com.aistudio.channel.ChannelService;
import com.aistudio.production.contract.AttemptStageWork;
import com.aistudio.production.contract.MediaEffectPort.Payload;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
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
import com.aistudio.production.media.product.AttemptMediaWork;
import com.aistudio.production.script.ScriptApprovalService;
import com.aistudio.production.script.ScriptVerdict;
import com.aistudio.security.AdminAccountService;

/**
 * V2-05B paid media stages of {@code v2-media-3} through the real executor, ledger and attempt records with the production
 * database account, and fake suppliers. Planning stages are seeded; the script approval runs through its service.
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
@Import(AttemptPipelineExecutionIT.Fakes.class)
class AttemptPipelineExecutionIT {
    private static final TestDatabases.TestDatabase DB = TestDatabases.create();
    private static final String APP_USER = "it_attempt_" + ProcessHandle.current().pid();
    private static final String APP_PASSWORD = UUID.randomUUID().toString();
    private static final String EVIDENCE = "e".repeat(64);
    private static final int RATE = 24_000;
    private static final Script SCRIPT = new Script("en", List.of(
            new Segment("S1", "The little robot looks up at the moon.", List.of()),
            new Segment("S2", "Then it waits for an answer all night.", List.of())), List.of("S1"), 8000, "t", "e");
    private static final List<Reference> CATALOG = List.of(new Reference("NOVA", "1.0", View.FRONT, "1".repeat(64), true));
    private static final Map<Long, ProductionSpec> specs = new ConcurrentHashMap<>();
    private static final FakeSuppliers suppliers = new FakeSuppliers();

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
            String root = java.nio.file.Files.createTempDirectory("ai-studio-attempt-it-").toRealPath().toString();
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
                ProductionHolds holds, com.aistudio.production.media.product.AttemptMedia media) {
            return new AttemptMediaWork(attempts, scripts, id -> {
                ProductionSpec spec = specs.get(id);
                return new AttemptMediaWork.Plan(SCRIPT, PlanningJson.encode(SCRIPT).hash(), spec,
                        PlanningJson.encode(spec).hash(), CATALOG, 0);
            }, suppliers, new AttemptMediaWork.Prices(new BigDecimal("100"), new BigDecimal("100"),
                    new BigDecimal("30"), new BigDecimal("10")), holds, media);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired AdminAccountService accounts;
    @Autowired ChannelService channels;
    @Autowired BudgetPolicyService policies;
    @Autowired BudgetControlService control;
    @Autowired ScriptApprovalService scripts;
    @Autowired ProductionExecutor executor;
    @Autowired EffectAttemptService attempts;
    @Autowired ProductionHolds holds;
    @Autowired com.aistudio.production.cost.ProductionRollback rollback;
    @Autowired org.springframework.context.ApplicationContext context;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Autowired JdbcTemplate appJdbc;
    private final JdbcTemplate jdbc = new JdbcTemplate(DB.dataSource());

    @BeforeAll
    void globalPolicies() {
        Actor actor = actor();
        policies.create("SYSTEM", null, null, "DAY", new BigDecimal("1000000"), "UTC", null, actor);
        policies.create("SYSTEM", null, null, "MONTH", new BigDecimal("1000000"), "UTC", null, actor);
        control.setSpending(true, "attempt pipeline test", control.get().version(), actor);
    }

    @BeforeEach
    void reset() {
        suppliers.reset();
    }

    @Test
    void anApprovedScriptRunsToReviewedClipsOnceAndStopsBeforeTheUnimplementedStages() throws Exception {
        long id = request("3000", spec(null));
        run();
        assertThat(steps(id)).containsEntry("TTS", "SUCCEEDED").containsEntry("IMAGE", "SUCCEEDED");
        assertThat(suppliers.sent).containsExactly("tts", "image:A", "review:image:A", "video:A", "review:video:A",
                "image:B", "review:image:B", "video:B", "review:video:B");
        assertThat(suppliers.references).containsEntry("A", List.of("1".repeat(64))).containsEntry("B", List.of());
        assertThat(adoption(id).values()).containsOnly("ADOPTED");
        // 100 + 2 x (image 100 + 5 s x 30 + 2 reviews x 10)
        assertThat(recognized(id)).isEqualByComparingTo("640");
        assertThat(open(id)).isZero();
        run();
        assertThat(suppliers.sent).hasSize(9);
        assertThat(jdbc.queryForObject("SELECT lease_owner IS NULL FROM production_request WHERE id = ?", Boolean.class, id))
                .isTrue();
    }

    /** I-RV-02, synchronous: the policy changes between the review's permission and its answer. */
    @Test
    void anAnswerGivenUnderAnOldPolicyIsReviewedAgainUnderTheCurrentOne() throws Exception {
        long id = request("3000", spec(null));
        suppliers.onReview = () -> attempts.advancePolicy(actor(), "while the reviewer answers");
        run();
        assertThat(suppliers.sent).startsWith("tts", "image:A", "review:image:A", "review:image:A", "video:A");
        assertThat(suppliers.sent.stream().filter("review:image:A"::equals)).hasSize(2);
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(recognized(id)).isEqualByComparingTo("650"); // one more review, no second image
        assertThat(open(id)).isZero();
    }

    /** I-RV-02, asynchronous: the old review is found again by its own operation, settled, and not sent a second time. */
    @Test
    void aWaitingReviewOfAnOldPolicyIsStillCollectedAndNeverCountsForTheNewOne() throws Exception {
        for (boolean lost : new boolean[] {true, false}) {
            suppliers.reset();
            long id = request("3000", spec(null));
            (lost ? suppliers.lost : suppliers.accepted).add("review:image:A");
            suppliers.polls = op -> new Observation.Unknown(null, "UNREACHABLE");
            run();
            assertThat(steps(id)).containsEntry("IMAGE", "RECOVERY_REQUIRED");
            attempts.advancePolicy(actor(), "while the review is outstanding");
            due(id);
            run();
            assertThat(suppliers.sent).containsExactly("tts", "image:A", "review:image:A"); // asked, nothing new sent
            assertThat(open(id)).isEqualTo(1);
            suppliers.lost.clear();
            suppliers.accepted.clear();
            due(id);
            suppliers.polls = op -> new Observation.Executed(lost ? "prov-" + op : "job-" + op, "COMPLETED", "PASS",
                    FakeSuppliers.sha("PASS" + op), BigDecimal.TEN, FakeSuppliers.sha("proof" + op), "fake");
            suppliers.reviews("image:A", "REJECT", "PASS"); // the current policy rejects what the old one passed
            run();
            assertThat(suppliers.sent.subList(0, 6)).containsExactly("tts", "image:A", "review:image:A", "review:image:A",
                    "image:A", "review:image:A");
            assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
            assertThat(open(id)).isZero();
        }
    }

    @Test
    void aRejectedImageIsRegeneratedAndAnExhaustedClipWaitsForAPerson() throws Exception {
        long id = request("3000", spec(null));
        suppliers.reviews("image:A", "REJECT", "PASS");
        suppliers.reviews("video:A", "REJECT", "REJECT");
        run();
        assertThat(suppliers.sent.stream().filter("image:A"::equals)).hasSize(2);
        assertThat(suppliers.sent.stream().filter("video:A"::equals)).hasSize(2); // first and one retry (U7)
        assertThat(suppliers.sent).doesNotContain("image:B");
        assertThat(steps(id)).containsEntry("IMAGE", "RETRY_WAIT");
        assertThat(code(id, "IMAGE")).isEqualTo("MEDIA_QUALITY_LIMIT");
        assertThat(open(id)).isZero();
        int sent = suppliers.sent.size();
        run();
        assertThat(suppliers.sent).hasSize(sent);
        assertThat(adoption(id).values().stream().filter("NOT_ADOPTED"::equals)).hasSize(2); // first image, first clip

        suppliers.reset();
        long finished = request("3000", spec(null));
        suppliers.reviews("image:A", "REJECT", "PASS");
        run();
        assertThat(steps(finished)).containsEntry("IMAGE", "SUCCEEDED");
        var adopted = adoption(finished);
        assertThat(adopted.entrySet().stream().filter(e -> e.getValue().equals("NOT_ADOPTED")).map(Map.Entry::getKey))
                .singleElement().asString().startsWith("image:A@");
        assertThat(adopted.values()).doesNotContain("PENDING");
    }

    @Test
    void anUncertainReviewNeverPassesOrRegenerates() throws Exception {
        long id = request("3000", spec(null));
        suppliers.reviews("image:A", "maybe");
        run();
        assertThat(suppliers.sent).containsExactly("tts", "image:A", "review:image:A");
        assertThat(code(id, "IMAGE")).isEqualTo("MEDIA_REVIEW_UNCERTAIN");
    }

    @Test
    void anUnknownOutcomeIsOnlyQueriedUntilItIsProvedAndThenAdoptedOnce() throws Exception {
        long id = request("3000", spec(null));
        suppliers.lost.add("image:A");
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "RECOVERY_REQUIRED");
        assertThat(open(id)).isEqualTo(1);
        due(id);
        suppliers.polls = op -> new Observation.Unknown(null, "UNREACHABLE");
        run();
        assertThat(suppliers.sent).containsExactly("tts", "image:A"); // no second send, no other dispatch
        due(id);
        suppliers.polls = op -> suppliers.executed(op, "image:A");
        run();
        assertThat(suppliers.sent.stream().filter("image:A"::equals)).hasSize(1);
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(recognized(id)).isEqualByComparingTo("640");
    }

    @Test
    void anAcceptedJobIsPolledAndAnInterruptedStepResumesWithoutRepeatingEffects() throws Exception {
        long id = request("3000", spec(null));
        suppliers.accepted.add("video:A");
        suppliers.polls = op -> new Observation.Accepted("job-" + op, "IN_PROGRESS");
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "RECOVERY_REQUIRED");
        due(id);
        suppliers.polls = op -> suppliers.executed(op, "video:A", "job-" + op);
        suppliers.stopBeforeReview = true; // the process stops after settlement, before the review
        run();
        due(id);
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(suppliers.sent).hasSize(9).doesNotHaveDuplicates();
        assertThat(recognized(id)).isEqualByComparingTo("640");
    }

    /** §28: proved once, its files fetched again without a call; the 24 hour deadline is never moved. */
    @Test
    void filesOfAProvedExecutionAreRecoveredWithoutASecondSendUntilTheFixedDeadline() throws Exception {
        long id = request("3000", spec(null));
        suppliers.failWrites = true;
        run(); // the narration is proved, its download fails, and the query delivers nothing
        assertThat(steps(id)).containsEntry("TTS", "RECOVERY_REQUIRED");
        assertThat(suppliers.sent).containsExactly("tts");
        var deadline = deadline(id);
        assertThat(deadline).isNotNull();
        due(id);
        suppliers.polls = op -> suppliers.executed(op, "tts"); // delivered again, still unreadable
        run();
        assertThat(deadline(id)).isEqualTo(deadline);
        assertThat(open(id)).isEqualTo(1);
        due(id);
        suppliers.failWrites = false;
        run();
        assertThat(suppliers.sent.stream().filter("tts"::equals)).hasSize(1);
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(recognized(id)).isEqualByComparingTo("640");

        suppliers.reset();
        long late = request("3000", spec(null));
        suppliers.failWrites = true;
        // the database fixes the deadline with the proof and refuses to move it, so an elapsed one is planted there
        jdbc.execute("CREATE OR REPLACE TRIGGER trg_test_elapsed BEFORE UPDATE ON production_media_item FOR EACH ROW FOLLOWS "
                + "trg_pmi_update BEGIN IF OLD.recovery_deadline_at IS NULL AND NEW.recovery_deadline_at IS NOT NULL THEN "
                + "SET NEW.recovery_deadline_at = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND; END IF; END");
        try {
            run();
        } finally {
            jdbc.execute("DROP TRIGGER trg_test_elapsed");
        }
        assertThat(suppliers.sent).containsExactly("tts");
        assertThat(code(late, "TTS")).isEqualTo("MEDIA_EXECUTED_FAILED"); // charged as proved; a person decides
        assertThat(recognized(late)).isEqualByComparingTo("100");
        assertThat(open(late)).isZero();
    }

    @Test
    void aOneBytePartialDoesNotPreventRedeliveryOfTheSameAttempt() throws Exception {
        long id = request("3000", spec(null));
        suppliers.interruptWrite = true;
        run();
        assertThat(steps(id)).containsEntry("TTS", "RECOVERY_REQUIRED");
        assertThat(suppliers.sent).containsExactly("tts");
        var deadline = deadline(id);
        var partial = narrationPartial(id);
        assertThat(java.nio.file.Files.size(partial)).isEqualTo(1);

        suppliers.interruptWrite = false;
        suppliers.polls = op -> suppliers.executed(op, "tts");
        long operation = jdbc.queryForObject("SELECT id FROM provider_operation WHERE production_request_id = ?", Long.class, id);
        long step = jdbc.queryForObject("SELECT production_step_id FROM provider_operation WHERE id = ?", Long.class, operation);
        var delivery = (Observation.Produced) suppliers.executed(operation, "tts");
        assertThatThrownBy(() -> attempts.recoverFiles(new StepOwner(id, step, "stale", 1), operation, delivery.payloads()))
                .hasMessageContaining("lease is not current");
        assertThat(java.nio.file.Files.size(partial)).isEqualTo(1);
        due(id);
        stopBeforeUse();
        assertThat(deadline(id)).isEqualTo(deadline);
        assertThat(recognized(id)).isEqualByComparingTo("100");
        var receipt = jdbc.queryForMap("SELECT id, receipt_event_id, receipt_outcome FROM provider_operation "
                + "WHERE production_request_id = ?", id);
        assertThat(receipt).containsEntry("receipt_outcome", "RESULT_ADOPTED");
        var pcm = java.nio.file.Files.readAllBytes(storedFile(id));

        due(id);
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(suppliers.sent.stream().filter("tts"::equals)).hasSize(1);
        assertThat(jdbc.queryForMap("SELECT id, receipt_event_id, receipt_outcome FROM provider_operation WHERE id = ?",
                receipt.get("id"))).isEqualTo(receipt);
        assertThat(java.nio.file.Files.readAllBytes(storedFile(id))).isEqualTo(pcm);
        assertThat(recognized(id)).isEqualByComparingTo("640");
    }

    @Test
    void completePartialsLeftBeforeDatabaseRegistrationCanBeRedelivered() throws Exception {
        long id = request("3000", spec(null));
        jdbc.execute("CREATE OR REPLACE TRIGGER trg_test_no_stage BEFORE INSERT ON production_media_asset FOR EACH ROW "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'test stop before registration'");
        try {
            run();
        } finally {
            jdbc.execute("DROP TRIGGER trg_test_no_stage");
        }
        assertThat(java.nio.file.Files.size(narrationPartial(id))).isGreaterThan(1);
        assertThat(recognized(id)).isZero();
        suppliers.polls = op -> suppliers.executed(op, "tts");
        due(id);
        run();
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(suppliers.sent.stream().filter("tts"::equals)).hasSize(1);
        assertThat(recognized(id)).isEqualByComparingTo("640");
    }

    /** A receipt whose files were stored but not yet applied is finished from the stored files, without any supplier. */
    @Test
    void aSettledReceiptIsReusedAfterAStopBetweenSettlementAndItsUse() throws Exception {
        long id = request("3000", spec(null));
        jdbc.execute("CREATE OR REPLACE TRIGGER trg_test_no_apply BEFORE UPDATE ON provider_operation FOR EACH ROW FOLLOWS "
                + "trg_provider_operation_immutable BEGIN IF NEW.applied_at IS NOT NULL AND OLD.applied_at IS NULL THEN "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'test stop before use'; END IF; END");
        try {
            run();
        } finally {
            jdbc.execute("DROP TRIGGER trg_test_no_apply");
        }
        assertThat(suppliers.sent).containsExactly("tts");
        assertThat(recognized(id)).isEqualByComparingTo("100");
        due(id);
        run();
        assertThat(suppliers.sent.stream().filter("tts"::equals)).hasSize(1);
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(recognized(id)).isEqualByComparingTo("640");
    }

    /**
     * II-RV-02: settled, then the stored file is lost before its receipt is applied. The receipt stands, nothing is settled
     * or sent again, and a person decides; a directory that cannot be reached only waits until the fixed deadline.
     */
    @Test
    void filesLostAfterSettlementEndInADecisionWithoutASecondSettlementOrSend() throws Exception {
        for (boolean missing : List.of(true, false)) {
            suppliers.reset();
            long id = request("3000", spec(null));
            stopBeforeUse();
            var file = storedFile(id);
            if (missing) {
                java.nio.file.Files.delete(file);
            } else {
                java.nio.file.Files.write(file, new byte[] {1});
            }
            var events = events(id);
            due(id);
            run();
            assertThat(code(id, "TTS")).isEqualTo("MEDIA_RESULT_UNRECOVERABLE");
            assertThat(suppliers.sent).containsExactly("tts");
            assertThat(events(id)).isEqualTo(events);
            assertThat(recognized(id)).isEqualByComparingTo("100");
            assertThat(open(id)).isZero();
            assertThat(jdbc.queryForObject("SELECT i.state FROM production_media_item i JOIN provider_operation o ON "
                    + "o.id = i.operation_id WHERE o.production_request_id = ?", String.class, id)).isEqualTo("FAILED");
            assertThat(jdbc.queryForObject("SELECT receipt_outcome FROM provider_operation WHERE production_request_id = ?",
                    String.class, id)).isEqualTo("RESULT_ADOPTED");
            run();
            assertThat(suppliers.sent).containsExactly("tts"); // held: nothing starts by itself

            var hold = holds.view(id);
            assertThat(hold.approvable()).isTrue();
            long owner = jdbc.queryForObject("SELECT requested_by FROM production_request WHERE id = ?", Long.class, id);
            holds.resolve(id, owner, hold.code(), hold.subjectSha256(), true, "generate it again");
            run();
            assertThat(suppliers.sent.stream().filter("tts"::equals)).hasSize(2);
            assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
            assertThat(recognized(id)).isEqualByComparingTo("740");
        }
    }

    @Test
    void storageThatCannotBeReachedWaitsForTheStoredFileAndOnlyUntilTheFixedDeadline() throws Exception {
        long id = request("3000", spec(null));
        stopBeforeUse();
        var directory = storedFile(id).getParent();
        var away = directory.resolveSibling("away");
        java.nio.file.Files.move(directory, away);
        due(id);
        run();
        assertThat(code(id, "TTS")).isEqualTo("MEDIA_INTERRUPTED");
        assertThat(open(id)).isEqualTo(1);
        java.nio.file.Files.move(away, directory);
        due(id);
        run();
        assertThat(suppliers.sent.stream().filter("tts"::equals)).hasSize(1);
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(recognized(id)).isEqualByComparingTo("640");

        suppliers.reset();
        long late = request("3000", spec(null));
        deadlineIn("1 SECOND", this::stopBeforeUse);
        var gone = storedFile(late).getParent();
        java.nio.file.Files.move(gone, gone.resolveSibling("away"));
        Thread.sleep(1_500);
        due(late);
        run();
        assertThat(code(late, "TTS")).isEqualTo("MEDIA_RESULT_UNRECOVERABLE");
        assertThat(suppliers.sent).containsExactly("tts");
        assertThat(recognized(late)).isEqualByComparingTo("100");
        assertThat(open(late)).isZero();
    }

    @Test
    void aCancelledRequestWithLostSettledFilesEnds() throws Exception {
        long id = request("3000", spec(null));
        stopBeforeUse();
        java.nio.file.Files.delete(storedFile(id));
        var events = events(id);
        jdbc.update("UPDATE production_request SET cancel_requested_at = UTC_TIMESTAMP(6) WHERE id = ?", id);
        due(id);
        run();
        assertThat(jdbc.queryForObject("SELECT status FROM production_request WHERE id = ?", String.class, id))
                .isEqualTo("CANCELLED");
        assertThat(suppliers.sent).containsExactly("tts");
        assertThat(events(id)).isEqualTo(events);
        assertThat(recognized(id)).isEqualByComparingTo("100");
        assertThat(open(id)).isZero();
    }

    /** II-RV-03: a delivery that arrives, or ends, after the fixed deadline is not adopted; one before it is. */
    @Test
    void aDeliveryAfterTheFixedDeadlineIsNeverAdopted() throws Exception {
        for (boolean slowDownload : List.of(false, true)) {
            suppliers.reset();
            long late = request("3000", spec(null));
            suppliers.failWrites = true;
            deadlineIn("3 SECOND", this::run); // proved in time, its files are not there yet
            var deadline = deadline(late);
            suppliers.failWrites = false;
            suppliers.polls = op -> {
                if (!slowDownload) {
                    pause(3_500); // the stored files were looked for in time, the answer comes too late
                }
                return suppliers.executed(op, "tts");
            };
            suppliers.writeDelayMs = slowDownload ? 3_500 : 0;
            due(late);
            run();
            assertThat(code(late, "TTS")).isEqualTo("MEDIA_EXECUTED_FAILED");
            assertThat(deadline(late)).isEqualTo(deadline);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_media_asset a JOIN production_media_item i ON "
                    + "i.id = a.item_id WHERE i.production_request_id = ?", Integer.class, late)).isZero();
            assertThat(suppliers.sent).containsExactly("tts");
            assertThat(recognized(late)).isEqualByComparingTo("100");
            assertThat(open(late)).isZero();
        }

        suppliers.reset();
        long id = request("3000", spec(null));
        suppliers.failWrites = true;
        deadlineIn("20 SECOND", this::run);
        suppliers.failWrites = false;
        suppliers.polls = op -> suppliers.executed(op, "tts");
        due(id);
        run();
        assertThat(suppliers.sent.stream().filter("tts"::equals)).hasSize(1);
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
    }

    /** Files received in time are published and adopted although the request resumes after the deadline. */
    @Test
    void filesStagedInTimeAreAdoptedAfterTheDeadline() throws Exception {
        long id = request("3000", spec(null));
        jdbc.execute("CREATE OR REPLACE TRIGGER trg_test_no_final BEFORE UPDATE ON production_media_asset FOR EACH ROW "
                + "BEGIN IF NEW.state = 'FINAL' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'test stop'; END IF; END");
        try {
            deadlineIn("1 SECOND", this::run);
        } finally {
            jdbc.execute("DROP TRIGGER trg_test_no_final");
        }
        assertThat(open(id)).isEqualTo(1);
        Thread.sleep(1_500);
        due(id);
        run();
        assertThat(suppliers.sent.stream().filter("tts"::equals)).hasSize(1);
        assertThat(steps(id)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(recognized(id)).isEqualByComparingTo("640");
    }

    @Test
    void theDeadlineItselfIsAlreadyTooLate() throws Exception {
        long id = request("3000", spec(null));
        suppliers.failWrites = true;
        run();
        long item = jdbc.queryForObject("SELECT id FROM production_media_item WHERE production_request_id = ? AND "
                + "kind = 'TTS'", Long.class, id);
        var expired = new ArrayList<Boolean>();
        for (String offset : List.of("-0.000001", "0", "0.000001")) {
            new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                appJdbc.execute("SET timestamp = (SELECT UNIX_TIMESTAMP(recovery_deadline_at) + " + offset
                        + " FROM production_media_item WHERE id = " + item + ")");
                try {
                    expired.add(com.aistudio.production.cost.MediaCostTestAccess.expired(context, item));
                } finally {
                    appJdbc.execute("SET timestamp = DEFAULT");
                }
            });
        }
        assertThat(expired).containsExactly(false, true, true);
    }

    /** II-RV-04: subtitles drawn into the picture are refused at intake; other pipelines keep their rules. */
    @Test
    void inVideoSubtitlesAreRefusedBeforeAnythingIsReserved() throws Exception {
        var admin = ApiTestSupport.admin(accounts, jdbc);
        Actor actor = Actor.admin(admin.id());
        for (boolean on : List.of(true, false)) {
            long channel = channels.create(ApiTestSupport.uniqueKey("attempt-sub"), "en", "UTC",
                    new com.aistudio.channel.ChannelSettings("SHORTS", 40, 60, 480, 720, "strategy", "audience", "calm",
                            "flat", true, Map.of("realMedia", Map.of("subtitlesEnabled", on, "audioStyle",
                                    "CALM_EXPLAINER"))), actor).channel().id();
            policies.create("CONTENT_TYPE", channel, "SHORTS", "LIFETIME", new BigDecimal("3000"), "UTC", null, actor);
            String key = ApiTestSupport.uniqueKey("attempt-sub");
            mvc.perform(post("/api/v1/production-requests").with(ApiTestSupport.as(admin)).header("Idempotency-Key", key)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"channelId\":\"" + channel
                                    + "\",\"contentType\":\"SHORTS\",\"pipelineVersion\":\"v2-media-3\"}"))
                    .andExpect(on ? status().isUnprocessableContent() : status().isCreated());
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_request WHERE request_key = ?", Integer.class,
                    key)).isEqualTo(on ? 0 : 1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM budget_reservation WHERE channel_id = ?", Integer.class,
                    channel)).isZero();
        }
        assertThat(suppliers.sent).isEmpty();
    }

    /** The narration is sent, settled and stored, and the process stops before its receipt is applied. */
    private void stopBeforeUse() {
        jdbc.execute("CREATE OR REPLACE TRIGGER trg_test_no_apply BEFORE UPDATE ON provider_operation FOR EACH ROW FOLLOWS "
                + "trg_provider_operation_immutable BEGIN IF NEW.applied_at IS NOT NULL AND OLD.applied_at IS NULL THEN "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'test stop before use'; END IF; END");
        try {
            run();
        } finally {
            jdbc.execute("DROP TRIGGER trg_test_no_apply");
        }
        assertThat(suppliers.sent).containsExactly("tts");
    }

    /** The database fixes the deadline with the proof and refuses to move it, so a short one is planted there. */
    private void deadlineIn(String interval, Runnable action) {
        jdbc.execute("CREATE OR REPLACE TRIGGER trg_test_deadline BEFORE UPDATE ON production_media_item FOR EACH ROW "
                + "FOLLOWS trg_pmi_update BEGIN IF OLD.recovery_deadline_at IS NULL AND NEW.recovery_deadline_at IS NOT NULL "
                + "THEN SET NEW.recovery_deadline_at = UTC_TIMESTAMP(6) + INTERVAL " + interval + "; END IF; END");
        try {
            action.run();
        } finally {
            jdbc.execute("DROP TRIGGER trg_test_deadline");
        }
    }

    private java.nio.file.Path storedFile(long id) {
        return mediaRoot().resolve(jdbc.queryForObject("SELECT a.relative_path FROM production_media_asset a JOIN "
                + "production_media_item i ON i.id = a.item_id WHERE i.production_request_id = ? AND a.role = 'PCM_AUDIO' "
                + "AND a.state = 'FINAL'", String.class, id));
    }

    private java.nio.file.Path narrationPartial(long id) {
        var relative = jdbc.queryForObject("""
                SELECT CONCAT('workspace/', r.channel_id, '/', r.content_id, '/', r.run_id, '/attempts/',
                              i.id, '/', i.attempt_no, '/SOURCE_AUDIO.partial')
                FROM production_media_item i JOIN production_request r ON r.id = i.production_request_id
                WHERE r.id = ? AND i.kind = 'TTS'
                """, String.class, id);
        return mediaRoot().resolve(relative);
    }

    private java.nio.file.Path mediaRoot() {
        return java.nio.file.Path.of(context.getEnvironment().getProperty("ai-studio.production.media.storage-root"));
    }

    private int events(long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM cost_log c JOIN provider_operation o ON "
                + "o.reservation_id = c.reservation_id WHERE o.production_request_id = ?", Integer.class, id);
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private Object deadline(long id) {
        return jdbc.queryForObject("SELECT recovery_deadline_at FROM production_media_item WHERE production_request_id = ? "
                + "AND kind = 'TTS'", Object.class, id);
    }

    @Test
    void aFoleyOmissionDecisionIsBoundToTheHeldEditAndDoesNotDispatch() throws Exception {
        long id = request("3000", spec(null));
        try {
            long step = jdbc.queryForObject("SELECT id FROM production_step WHERE production_request_id = ? "
                    + "AND stage = 'RENDER'", Long.class, id);
            String code = com.aistudio.production.edit.EditTasks.REVIEW;
            String subject = "edit-foley:" + "a".repeat(64) + ":" + "b".repeat(64);
            jdbc.update("UPDATE production_step SET status = 'RETRY_WAIT', last_error_code = ? WHERE id = ?", code, step);
            jdbc.update("INSERT INTO production_hold (production_request_id, production_step_id, hold_code, "
                    + "subject_sha256, subject_ref) VALUES (?, ?, ?, SHA2(?, 256), ?)", id, step, code, subject, subject);
            assertThat(holds.view(id).approvable()).isTrue();
            long actor = actorId(id);
            assertThatThrownBy(() -> holds.resolve(id, actor, code, "0".repeat(64), true, "stale edit"))
                    .isInstanceOf(com.aistudio.shared.api.ApiException.class);
            holds.resolve(id, actor, code, holds.view(id).subjectSha256(), true, "omit the unmatched sound");
            assertThat(holds.approval(id, code, subject)).isNotNull();
            assertThat(holds.approval(id, code, subject + "changed")).isNull();
            assertThat(holds.view(id)).isNull();
            assertThat(suppliers.sent).isEmpty();
            assertThat(events(id)).isZero();
        } finally {
            jdbc.update("UPDATE production_request SET cancel_requested_at = UTC_TIMESTAMP(6), status = 'CANCELLED' "
                    + "WHERE id = ?", id);
        }
    }

    /** A person decides about exactly what is held; the decision never counts for another subject or twice. */
    @Test
    void aHeldSubjectIsDecidedByAPersonAndOnlyThenContinues() throws Exception {
        long uncertain = request("3000", spec(null));
        suppliers.reviews("image:A", "maybe");
        run();
        var hold = holds.view(uncertain);
        assertThat(hold.code()).isEqualTo("MEDIA_REVIEW_UNCERTAIN");
        assertThat(hold.approvable()).isTrue();
        assertThat(hold.assetIds()).hasSize(1); // the file the person looks at
        assertThatThrownBy(() -> holds.resolve(uncertain, actorId(uncertain), hold.code(), "0".repeat(64), true, "other"))
                .isInstanceOf(com.aistudio.shared.api.ApiException.class);
        holds.resolve(uncertain, actorId(uncertain), hold.code(), hold.subjectSha256(), true, "looks right to me");
        run();
        assertThat(steps(uncertain)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(suppliers.sent.stream().filter("image:A"::equals)).hasSize(1);
        assertThat(suppliers.sent.stream().filter("review:image:A"::equals)).hasSize(1);
        assertThatThrownBy(() -> holds.resolve(uncertain, actorId(uncertain), hold.code(), hold.subjectSha256(), true, "x"))
                .isInstanceOf(com.aistudio.shared.api.ApiException.class);

        suppliers.reset();
        long failed = request("3000", spec(null));
        suppliers.failed.add("image:A");
        run();
        var second = holds.view(failed);
        suppliers.failed.clear();
        holds.resolve(failed, actorId(failed), second.code(), second.subjectSha256(), true, "pay once more");
        run();
        assertThat(suppliers.sent.stream().filter("image:A"::equals)).hasSize(2);
        assertThat(steps(failed)).containsEntry("IMAGE", "SUCCEEDED");
        assertThat(recognized(failed)).isEqualByComparingTo("740"); // the failed image stays charged

        suppliers.reset();
        long risky = request("3000", spec(List.of("injury")));
        run();
        var third = holds.view(risky);
        holds.resolve(risky, actorId(risky), third.code(), third.subjectSha256(), false, "not this one");
        run();
        assertThat(suppliers.sent).isEmpty();
        assertThat(jdbc.queryForObject("SELECT status FROM production_request WHERE id = ?", String.class, risky))
                .isEqualTo("FAILED");
    }

    /** §25-5 steps 6-8 and the release. */
    @Test
    void aRollbackBlocksEveryRequestAtOnceAndReleasesOnlyItsOwnCause() throws Exception {
        long sent = request("3000", spec(null));
        suppliers.lost.add("image:A");
        run();
        jdbc.update("UPDATE provider_operation SET status = 'DISPATCHED' WHERE production_request_id = ? AND status = "
                + "'UNKNOWN'", sent);
        long overcharged = request("3000", spec(null));
        jdbc.update("UPDATE production_request SET spending_blocked = TRUE WHERE id = ?", overcharged);
        jdbc.update("INSERT INTO production_spending_hold (production_request_id, cause, rollback_id, previous_blocked) "
                + "VALUES (?, 'COST_EVIDENCE', '', TRUE)", overcharged);
        String id = "rb-" + UUID.randomUUID();
        assertThatThrownBy(() -> rollback.block(id, overcharged)).hasMessageContaining("spending");
        control.setSpending(false, "rollback test", control.get().version(), actor());
        try {
            jdbc.update("UPDATE production_request SET lease_until = UTC_TIMESTAMP(6) + INTERVAL 1 MINUTE, lease_owner = "
                    + "'other' WHERE id = ?", sent);
            assertThatThrownBy(() -> rollback.block(id, overcharged)).hasMessageContaining("lease");
            jdbc.update("UPDATE production_request SET lease_until = NULL, lease_owner = NULL");
            assertThatThrownBy(() -> rollback.block(id, overcharged - 1)).hasMessageContaining("intake");
            assertThat(blocked(sent)).isFalse();
            assertThat(rollback.state().unproved()).isEqualTo(1);

            var result = rollback.block(id, overcharged);
            assertThat(result.isolated()).isEqualTo(1);
            assertThat(rollback.state().unblocked()).isZero();
            assertThat(rollback.state().activeRollbackHolds()).isEqualTo(result.requests());
            assertThat(open(sent)).isEqualTo(1); // its reservation stays until the outcome is known
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation WHERE production_request_id = ? AND "
                    + "status = 'UNKNOWN'", Integer.class, sent)).isEqualTo(1);
            assertThat(rollback.block(id, overcharged).isolated()).isZero(); // repeated: the first values stay
            assertThatThrownBy(() -> rollback.block(id + "x", overcharged)).hasMessageContaining("active");
            assertThatThrownBy(() -> rollback.release(id + "x")).hasMessageContaining("No active hold");

            rollback.release(id);
            assertThat(blocked(sent)).isFalse();
            assertThat(blocked(overcharged)).isTrue();
            assertThatThrownBy(() -> rollback.release(id)).hasMessageContaining("No active hold");
            assertThatThrownBy(() -> rollback.block(id, overcharged)).hasMessageContaining("already released");
            assertThat(jdbc.queryForList("SELECT action FROM audit_event WHERE entity_id = ? ORDER BY id", String.class, id))
                    .containsExactly("PRODUCTION_ROLLBACK_BLOCK", "PRODUCTION_ROLLBACK_BLOCK",
                            "PRODUCTION_ROLLBACK_RELEASE");
        } finally {
            control.setSpending(true, "rollback test", control.get().version(), actor());
            for (long request : List.of(sent, overcharged)) { // not left to the other tests
                jdbc.update("UPDATE production_request SET cancel_requested_at = UTC_TIMESTAMP(6), status = 'CANCELLED' WHERE id = ?",
                        request);
            }
        }
    }

    /** Adoption by item key, as the owner reads it. */
    private Map<String, String> adoption(long id) throws Exception {
        Map<String, String> found = new HashMap<>();
        var user = new com.aistudio.security.AdminPrincipal(actorId(id), "owner", 1);
        String media = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                "/api/v1/production-requests/" + id + "/media").with(com.aistudio.ApiTestSupport.as(user)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        for (var asset : tools.jackson.databind.json.JsonMapper.builder().build().readTree(media).path("assets")) {
            found.put(asset.path("target").asString(), asset.path("adoption").asString());
        }
        return found;
    }

    private boolean blocked(long request) {
        return jdbc.queryForObject("SELECT spending_blocked FROM production_request WHERE id = ?", Boolean.class, request);
    }

    private long actorId(long request) {
        return jdbc.queryForObject("SELECT requested_by FROM production_request WHERE id = ?", Long.class, request);
    }

    @Test
    void aProvenFailureIsChargedAndWaitsForAPerson() throws Exception {
        long id = request("3000", spec(null));
        suppliers.failed.add("image:A");
        run();
        assertThat(suppliers.sent).containsExactly("tts", "image:A");
        assertThat(code(id, "IMAGE")).isEqualTo("MEDIA_EXECUTED_FAILED");
        assertThat(recognized(id)).isEqualByComparingTo("200");
        assertThat(open(id)).isZero();
    }

    @Test
    void aShortClipIsHeldAndNeverStretched() throws Exception {
        long id = request("3000", spec(null));
        suppliers.frames = 60;
        run();
        assertThat(suppliers.sent).containsExactly("tts", "image:A", "review:image:A", "video:A");
        assertThat(code(id, "IMAGE")).isEqualTo("MEDIA_CLIP_SHORT");
    }

    @Test
    void nothingIsPaidForWithoutAnApprovalForARiskySpecOrBeyondTheBudget() throws Exception {
        long unapproved = request("3000", spec(null), false);
        long risky = request("3000", spec(List.of("injury")));
        long small = request("500", spec(null)); // 640 is needed including mandatory reviews
        run();
        run();
        run();
        assertThat(suppliers.sent).isEmpty();
        var codes = Map.of(unapproved, "MEDIA_SCRIPT_NOT_APPROVED", risky, "MEDIA_SPEC_REVIEW_REQUIRED", small,
                "EFFECT_REJECTED");
        for (long id : List.of(unapproved, risky, small)) {
            assertThat(code(id, "TTS")).isEqualTo(codes.get(id));
            assertThat(recognized(id)).isEqualByComparingTo("0");
            assertThat(open(id)).isZero();
        }
    }

    @Test
    void aCancelledRequestAdoptsTheLateResultStartsNothingNewAndFinishes() throws Exception {
        long id = request("3000", spec(null));
        suppliers.lost.add("image:A");
        run();
        jdbc.update("UPDATE production_request SET cancel_requested_at = UTC_TIMESTAMP(6) WHERE id = ?", id);
        due(id);
        suppliers.polls = op -> suppliers.executed(op, "image:A");
        run();
        assertThat(suppliers.sent).containsExactly("tts", "image:A");
        assertThat(jdbc.queryForObject("SELECT status FROM production_request WHERE id = ?", String.class, id))
                .isEqualTo("CANCELLED");
        assertThat(recognized(id)).isEqualByComparingTo("200");
        assertThat(open(id)).isZero();
    }

    // ---------------------------------------------------------------- fixtures
    private void run() {
        executor.runOnce("attempt-it-" + UUID.randomUUID());
    }

    /** Parked requests of finished tests wait for an hour; only this one becomes due. */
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

    private static ProductionSpec spec(List<String> risks) {
        Shot a = new Shot("A", List.of("S1"), "a robot under the moon", "it looks up",
                List.of(new Character("NOVA", "1.0", View.FRONT, "stands", "looks up")), List.of("mouth"), 0);
        Shot b = new Shot("B", List.of("S2"), "a quiet night sky", "stars turn", List.of(), List.of(), 0);
        return new ProductionSpec(PlanningJson.encode(SCRIPT).hash(), "calm", List.of(
                new Scene("1", "open", List.of("S1"), List.of(a)), new Scene("2", "close", List.of("S2"), List.of(b))),
                null, null, null, risks);
    }

    private long request(String limit, ProductionSpec spec) throws Exception {
        return request(limit, spec, true);
    }

    private long request(String limit, ProductionSpec spec, boolean approve) throws Exception {
        var admin = ApiTestSupport.admin(accounts, jdbc);
        Actor actor = Actor.admin(admin.id());
        long channel = channels.create(ApiTestSupport.uniqueKey("attempt-run"), "en", "UTC", null, actor).channel().id();
        policies.create("CONTENT_TYPE", channel, "SHORTS", "LIFETIME", new BigDecimal(limit), "UTC", null, actor);
        policies.create("CHANNEL", channel, null, "DAY", new BigDecimal("100000"), "UTC", null, actor);
        String key = ApiTestSupport.uniqueKey("attempt-run");
        mvc.perform(post("/api/v1/production-requests").with(ApiTestSupport.as(admin)).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"channelId\":\"" + channel
                                + "\",\"contentType\":\"SHORTS\",\"pipelineVersion\":\"v2-media-3\"}"))
                .andExpect(status().isCreated());
        long id = jdbc.queryForObject("SELECT id FROM production_request WHERE request_key = ?", Long.class, key);
        specs.put(id, spec);
        long step = jdbc.queryForObject("SELECT id FROM production_step WHERE production_request_id = ? AND "
                + "stage = 'SCRIPT'", Long.class, id);
        jdbc.update("UPDATE production_request SET status = 'RUNNING', lease_owner = 'seed', lease_epoch = 1, "
                + "lease_until = UTC_TIMESTAMP(6) + INTERVAL 5 MINUTE WHERE id = ?", id);
        jdbc.update("UPDATE production_step SET status = 'RUNNING' WHERE id = ?", step);
        if (approve) {
            var owner = new StepOwner(id, step, "seed", 1);
            var issued = new ScriptVerdict.Issued("e1", "fake", "p1");
            var candidate = scripts.submit(owner, SCRIPT, EVIDENCE, issued);
            var scores = new HashMap<>(ScriptVerdict.MAXIMUM);
            scripts.review(owner, issued, new ScriptVerdict(ScriptVerdict.Word.PASS, 100, scores, List.of(), List.of(),
                    "fake", "p1", candidate.scriptHash(), EVIDENCE), true);
        }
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

    /** Scripted suppliers. Every method records one send. */
    private static final class FakeSuppliers implements AttemptMediaWork.Providers {
        private final List<String> sent = new ArrayList<>();
        private final Map<String, List<String>> references = new HashMap<>();
        private final Map<String, Deque<String>> answers = new HashMap<>();
        private final List<String> lost = new ArrayList<>();
        private final List<String> accepted = new ArrayList<>();
        private final List<String> failed = new ArrayList<>();
        private final short[] narration = narration();
        private Function<Long, Observation> polls;
        private Runnable onReview = () -> { };
        private int frames;
        private boolean stopBeforeReview;
        private boolean failWrites;
        private boolean interruptWrite;
        private long writeDelayMs;

        void reset() {
            writeDelayMs = 0;
            sent.clear();
            references.clear();
            answers.clear();
            lost.clear();
            accepted.clear();
            failed.clear();
            polls = op -> new Observation.Unknown(null, "UNREACHABLE");
            frames = 150;
            stopBeforeReview = false;
            failWrites = false;
            interruptWrite = false;
            onReview = () -> { };
        }

        void reviews(String subject, String... values) {
            answers.put(subject, new ArrayDeque<>(List.of(values)));
        }

        Observation executed(long op, String name) {
            return executed(op, name, "prov-" + op);
        }

        Observation executed(long op, String name, String providerId) {
            BigDecimal amount = name.startsWith("video:") ? new BigDecimal("150") : new BigDecimal("100");
            List<Payload> files = name.equals("tts") ? List.of(file(Role.SOURCE_AUDIO, "audio/wav", "{}", wav(narration)),
                    file(Role.PCM_AUDIO, "audio/wav", "{}", wav(narration)), file(Role.ALIGNMENT, "application/json", "{}",
                            "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                    : name.startsWith("video:") ? List.of(file(Role.SOURCE_VIDEO, "video/mp4", "{}", bytes(name + op)),
                            file(Role.NORMALIZED_VIDEO, "video/mp4", "{\"frames\":" + frames + "}", bytes("n" + name + op)))
                    : List.of(file(Role.SOURCE_IMAGE, "image/png", "{}", bytes(name + op)),
                            file(Role.NORMALIZED_IMAGE, "image/png", "{}", bytes("n" + name + op)));
            return new Observation.Produced(providerId, "COMPLETED", amount, sha("proof" + op), "fake", files);
        }

        private Payload file(Role role, String mime, String lineage, byte[] content) {
            return new Payload(role, mime, content.length, lineage, """
                    {"source":"fixture","provider":"FAKE","license":"test-only","evidenceRef":"fixture",
                    "commercialUse":true,"publish":true,"redistribution":false,"conditions":"",
                    "verifiedBy":"itest","verifiedAt":"2026-12-02T00:00:00Z"}
                    """, () -> {
                        if (failWrites) {
                            throw new java.io.IOException("the download broke off");
                        }
                        pause(writeDelayMs);
                        writeDelayMs = 0;
                        if (interruptWrite) {
                            return new java.io.InputStream() {
                                private boolean started;

                                @Override
                                public int read(byte[] buffer) throws java.io.IOException {
                                    if (started) {
                                        throw new java.io.IOException("the download broke off after one byte");
                                    }
                                    started = true;
                                    buffer[0] = content[0];
                                    return 1;
                                }

                                @Override
                                public int read() {
                                    throw new UnsupportedOperationException();
                                }
                            };
                        }
                        return new java.io.ByteArrayInputStream(content);
                    });
        }

        private static byte[] bytes(String text) {
            return text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }

        private static byte[] wav(short[] pcm) {
            var buffer = java.nio.ByteBuffer.allocate(44 + pcm.length * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            buffer.put(bytes("RIFF")).putInt(36 + pcm.length * 2).put(bytes("WAVEfmt ")).putInt(16).putShort((short) 1)
                    .putShort((short) 1).putInt(RATE).putInt(RATE * 2).putShort((short) 2).putShort((short) 16)
                    .put(bytes("data")).putInt(pcm.length * 2);
            for (short sample : pcm) {
                buffer.putShort(sample);
            }
            return buffer.array();
        }

        private Observation send(long op, String name) {
            sent.add(name);
            if (lost.contains(name)) {
                return new Observation.Unknown(null, "TIMEOUT");
            }
            if (accepted.contains(name)) {
                return new Observation.Accepted("job-" + op, "IN_QUEUE");
            }
            if (failed.contains(name)) {
                return new Observation.ExecutedFailed("prov-" + op, "FAILED", null, sha("proof" + op), "fake failure");
            }
            return executed(op, name);
        }

        @Override
        public String reviewer() {
            if (stopBeforeReview && sent.contains("video:A")) {
                stopBeforeReview = false;
                throw new IllegalStateException("process stopped");
            }
            return "fake-vision-1";
        }

        @Override
        public Observation narrate(AttemptMediaWork.Job job, Script script, String scriptHash) {
            return send(job.operationId(), "tts");
        }

        @Override
        public Observation image(AttemptMediaWork.Job job, Shot shot, List<Reference> used) {
            references.put(shot.id(), used.stream().map(Reference::sha256).toList());
            return send(job.operationId(), "image:" + shot.id());
        }

        @Override
        public Observation clip(AttemptMediaWork.Job job, Shot shot, byte[] startImage, int seconds, List<Reference> used) {
            assertThat(used.stream().map(Reference::sha256).toList()).isEqualTo(references.get(shot.id()));
            assertThat(new String(startImage, java.nio.charset.StandardCharsets.UTF_8)).startsWith("nimage:" + shot.id());
            return send(job.operationId(), "video:" + shot.id());
        }

        @Override
        public Observation review(long op, String subject, String resultSha256) {
            sent.add("review:" + subject);
            Runnable change = onReview;
            onReview = () -> { };
            change.run();
            if (lost.contains("review:" + subject)) {
                return new Observation.Unknown(null, "TIMEOUT");
            }
            if (accepted.contains("review:" + subject)) {
                return new Observation.Accepted("job-" + op, "IN_QUEUE");
            }
            Deque<String> queue = answers.get(subject);
            String answer = queue == null || queue.isEmpty() ? "PASS" : queue.pop();
            return new Observation.Executed("prov-" + op, "COMPLETED", answer, sha(answer + op), BigDecimal.TEN,
                    sha("proof" + op), "fake");
        }

        @Override
        public Observation poll(long op) {
            return polls.apply(op);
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
