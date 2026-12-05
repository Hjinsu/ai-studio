package com.aistudio.production.localworker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
import com.aistudio.channel.ChannelSettings;
import com.aistudio.localworker.FakeCli;
import com.aistudio.localworker.LocalWorkerMain;
import com.aistudio.localworker.LocalWorkerProtocol;
import com.aistudio.production.discovery.DiscoveryFixtures;
import com.aistudio.production.stage.fake.FakeEditor;
import com.aistudio.security.AdminAccountService;
import com.aistudio.security.AdminPrincipal;

import tools.jackson.databind.json.JsonMapper;

/**
 * V2-05C-IMPL8: Claude's edit plan is applied only after Codex's review of exactly those plan bytes says PASS. A REVISE
 * or BLOCK, a review of another plan or a missing review rejects the revision; the next revision of the same input gets
 * the reason as data, and past the frozen failure limit the request waits for a person. Codex cannot start before
 * Claude has ended, nor after the grant is withdrawn. The hub is driven directly (no paid call, no real CLI); files are
 * written exactly as the Worker writes them.
 */
@Tag("integration")
@SpringBootTest(properties = {
        "ai-studio.production.executor.enabled=true",
        "ai-studio.production.executor.auto-start=false",
        "ai-studio.production.planning-enabled=true",
        "ai-studio.production.media.enabled=true",
        "ai-studio.production.media.attempt-pipeline-enabled=true",
        "ai-studio.production.media.attempt-fake-suppliers=true",
        "ai-studio.production.media.daily-request-limit=20",
        "ai-studio.local-worker.enabled=true",
        "ai-studio.local-worker.mode=FAKE",
        "ai-studio.local-worker.poll=PT0.3S",
        "ai-studio.local-worker.failure-retries=1",
        "ai-studio.local-worker.fake-fault=exit" })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LocalWorkerEditReviewIT {
    private static final TestDatabases.TestDatabase DB = TestDatabases.create();
    private static final String APP_USER = "it_lw_edit_" + ProcessHandle.current().pid();
    private static final String APP_PASSWORD = java.util.UUID.randomUUID().toString();
    private static Path exchange;

    static {
        DB.provisionProductionAccount(APP_USER, APP_PASSWORD);
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws IOException {
        DB.register(registry);
        registry.add("spring.datasource.username", () -> APP_USER);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.user", () -> DB.server().user());
        registry.add("spring.flyway.password", () -> DB.server().password());
        String media = Files.createTempDirectory("ai-studio-lwe-media-").toRealPath().toString();
        exchange = Files.createTempDirectory("ai-studio-lwe-exchange-").toRealPath();
        registry.add("ai-studio.production.media.storage-root", () -> media);
        registry.add("ai-studio.production.worker.exchange-root", () -> exchange.toString());
    }

    @Autowired MockMvc mvc;
    @Autowired AdminAccountService accounts;
    @Autowired ChannelService channels;
    @Autowired BudgetPolicyService policies;
    @Autowired BudgetControlService control;
    @Autowired LocalWorkerHub hub;
    private final JdbcTemplate jdbc = new JdbcTemplate(DB.dataSource());
    private final JsonMapper json = JsonMapper.builder().build();

    /** One claimed edit offer and the plan Claude wrote for it. */
    private record Run(String instance, String token, String file, long taskId, int revision, String inputSha256,
            String plan, Map<String, Object> offer) {}

    @Test
    void aPassBoundToThePlanAppliesItOnceAndBothRunsAreAdopted() throws Exception {
        synchronized (hub) {
            long id = editWaiting();
            Run run = claimAndAuthor(id);
            assertThat(hub.begin(run.instance(), run.token(), "CODEX")).as("Codex waits for Claude").isFalse();
            hub.ended(run.instance(), run.token(), "CLAUDE", "OK");
            assertThat(hub.begin(run.instance(), run.token(), "CODEX")).isTrue();
            hub.ended(run.instance(), run.token(), "CODEX", "OK");
            publish(run, run.plan(), FakeCli.editReview(json, "PASS"));

            assertThat(hub.submitted(run.instance(), run.token())).isEqualTo("ADOPTED");
            assertThat(hub.submitted(run.instance(), run.token())).as("a lost reply").isEqualTo("ADOPTED");
            assertThat(jdbc.queryForList("SELECT state FROM production_edit_task WHERE production_request_id = ?",
                    String.class, id)).containsExactly("APPLIED");
            assertThat(runs(id)).containsExactlyInAnyOrder("CLAUDE:ADOPTED:OK", "CODEX:ADOPTED:OK");
            assertThat(jdbc.queryForObject("SELECT COALESCE(last_error_code, '-') FROM production_step WHERE "
                    + "production_request_id = ? AND stage = 'RENDER'", String.class, id)).isEqualTo("-");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation WHERE production_request_id = ?",
                    Integer.class, id)).isZero();
            assertThat(hub.open()).isZero();
        }
    }

    @Test
    void aReviseRejectsTheRevisionGivesItsReasonToTheNextAndStopsAtTheLimit() throws Exception {
        synchronized (hub) {
            long id = editWaiting();
            Run first = claimAndAuthor(id);
            review(first, FakeCli.editReview(json, "REVISE"));
            assertThat(hub.submitted(first.instance(), first.token())).isEqualTo("REJECTED");
            String reason = jdbc.queryForObject("SELECT reject_reason FROM production_edit_task WHERE id = ?",
                    String.class, first.taskId());
            assertThat(reason).startsWith("CODEX_REVISE: ACTION_SOUND[shot-1]");
            assertThat(grant(id)).isEqualTo("ACTIVE");

            Run second = claimAndAuthor(id);
            assertThat(second.revision()).isEqualTo(first.revision() + 1);
            assertThat(second.inputSha256()).isEqualTo(first.inputSha256());
            assertThat(second.offer()).containsEntry("feedback", reason);
            review(second, FakeCli.editReview(json, "BLOCK"));
            assertThat(hub.submitted(second.instance(), second.token())).isEqualTo("REJECTED");

            assertThat(grant(id)).isEqualTo("PAUSED");
            assertThat(jdbc.queryForObject("SELECT reason FROM request_automation_grant WHERE production_request_id = ?",
                    String.class, id)).isEqualTo("WORKER_FAILED");
            assertThat(jdbc.queryForList("SELECT state FROM production_edit_task WHERE production_request_id = ? "
                    + "ORDER BY edit_revision", String.class, id)).containsExactly("REJECTED", "REJECTED");
            assertThat(hub.claim(java.util.UUID.randomUUID().toString())).as("nothing runs on its own").isNull();
            assertThat(jdbc.queryForObject("SELECT last_error_code FROM production_step WHERE production_request_id = ? "
                    + "AND stage = 'RENDER'", String.class, id)).isEqualTo("MEDIA_EDIT_PLAN_PENDING");
        }
    }

    @Test
    void aReviewOfOtherPlanBytesOrNoReviewIsNeverAPass() throws Exception {
        synchronized (hub) {
            long id = editWaiting();
            Run first = claimAndAuthor(id);
            review(first, null);
            // Codex said PASS, but for different bytes than the plan file the server reads
            Files.writeString(exchange.resolve("editReview").resolve(first.file()), LocalWorkerMain.reviewEnvelope(id,
                    first.revision(), first.inputSha256(), first.plan() + " ", FakeCli.editReview(json, "PASS")));
            Files.writeString(exchange.resolve("editResult").resolve(first.file()), first.plan());
            assertThat(hub.submitted(first.instance(), first.token())).isEqualTo("REJECTED");
            assertThat(jdbc.queryForObject("SELECT reject_reason FROM production_edit_task WHERE id = ?", String.class,
                    first.taskId())).isEqualTo("REVIEW_INVALID: review is for another plan");

            Run second = claimAndAuthor(id);
            review(second, null);
            Files.writeString(exchange.resolve("editResult").resolve(second.file()), second.plan());
            assertThat(hub.submitted(second.instance(), second.token())).isEqualTo("REJECTED");
            assertThat(jdbc.queryForObject("SELECT reject_reason FROM production_edit_task WHERE id = ?", String.class,
                    second.taskId())).isEqualTo("UNREADABLE_REVIEW");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_edit_task WHERE production_request_id = ? "
                    + "AND state = 'APPLIED'", Integer.class, id)).isZero();
            assertThat(grant(id)).isEqualTo("PAUSED");
        }
    }

    @Test
    void aWithdrawnGrantStopsCodexAndNoResultIsAdopted() throws Exception {
        synchronized (hub) {
            long id = editWaiting();
            Run run = claimAndAuthor(id);
            jdbc.update("UPDATE request_automation_grant SET state = 'REVOKED', reason = 'USER_REVOKED' "
                    + "WHERE production_request_id = ?", id);
            assertThat(hub.renew(run.instance(), run.token())).as("the Worker is told to stop its child").isTrue();
            hub.ended(run.instance(), run.token(), "CLAUDE", "OK");
            assertThat(hub.begin(run.instance(), run.token(), "CODEX")).isFalse();
            assertThat(hub.submitted(run.instance(), run.token())).isIn("RESULT_INVALID", "SUPERSEDED");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_edit_task WHERE production_request_id = ? "
                    + "AND state = 'APPLIED'", Integer.class, id)).isZero();
            assertThat(runs(id)).doesNotContain("CLAUDE:ADOPTED:OK", "CODEX:ADOPTED:OK");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM worker_run WHERE production_request_id = ? AND "
                    + "role = 'CODEX' AND state IN ('STARTING', 'EXITED')", Integer.class, id)).isZero();
            // Direct Hub calls bypass the server handshake that retires the previous Worker instance.
            hub.forgetInstance(java.util.UUID.randomUUID().toString());
            assertThat(hub.busy(id)).isFalse();
            assertThat(hub.open()).isZero();
            assertThat(runs(id)).contains("CODEX:CANCELLED:-");
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Claims the issued edit of the request, lets Claude start, and writes the plan the fake editor writes. */
    private Run claimAndAuthor(long id) {
        String instance = java.util.UUID.randomUUID().toString();
        Map<String, Object> offer = hub.claim(instance);
        assertThat(offer).as(runs(id).toString()).containsEntry("kind", "EDIT").containsEntry("requestId", id);
        String token = (String) offer.get("token");
        String file = (String) offer.get("requestFile");
        var task = jdbc.queryForMap("SELECT id, edit_revision, input_json, input_sha256 FROM production_edit_task WHERE "
                + "production_request_id = ? AND state = 'ISSUED'", id);
        String input = (String) task.get("input_json");
        assertThat(offer.get("requestSha256")).isEqualTo(LocalWorkerProtocol.sha256(input.getBytes(StandardCharsets.UTF_8)));
        assertThat(hub.begin(instance, token, "CLAUDE")).isTrue();
        int revision = ((Number) task.get("edit_revision")).intValue();
        String sha = (String) task.get("input_sha256");
        String plan = new FakeEditor(json).plan(input, sha, revision);
        return new Run(instance, token, file, ((Number) task.get("id")).longValue(), revision, sha, plan, offer);
    }

    /** Claude and Codex both ended normally; the review (if any) is published with the plan. */
    private void review(Run run, String review) throws IOException {
        hub.ended(run.instance(), run.token(), "CLAUDE", "OK");
        assertThat(hub.begin(run.instance(), run.token(), "CODEX")).isTrue();
        hub.ended(run.instance(), run.token(), "CODEX", "OK");
        if (review != null) {
            publish(run, run.plan(), review);
        }
    }

    private void publish(Run run, String plan, String review) throws IOException {
        Files.createDirectories(exchange.resolve("editResult"));
        Files.createDirectories(exchange.resolve("editReview"));
        Files.writeString(exchange.resolve("editResult").resolve(run.file()), plan);
        Files.writeString(exchange.resolve("editReview").resolve(run.file()), LocalWorkerMain.reviewEnvelope(
                ((Number) run.offer().get("requestId")).longValue(), run.revision(), run.inputSha256(), plan, review));
    }

    /** A request whose RENDER waits for the edit plan of a small frozen input (one shot, no sound offered). */
    private long editWaiting() throws Exception {
        long id = request();
        jdbc.update("UPDATE production_request SET status = 'RUNNING', lease_owner = NULL, lease_until = NULL WHERE id = ?",
                id);
        jdbc.update("UPDATE production_step SET status = 'RETRY_WAIT', last_error_code = 'MEDIA_EDIT_PLAN_PENDING', "
                + "retry_at = NULL WHERE production_request_id = ? AND stage = 'RENDER'", id);
        jdbc.update("UPDATE production_step SET status = 'SUCCEEDED' WHERE production_request_id = ? AND stage <> 'RENDER' "
                + "AND stage IN ('DISCOVER', 'SELECT', 'RESEARCH', 'SCRIPT', 'SCENES')", id);
        String input = json.writeValueAsString(Map.of("schema", "edit-request-1", "requestId", id,
                "guidanceVersion", "edit-director-guidance-2",
                "shots", java.util.List.of(Map.of("id", "shot-1", "startFrame", 0, "endFrame", 60, "transitionIn", 0,
                        "transitionOut", 0, "clipFrames", 90)),
                "events", java.util.List.of(), "sounds", java.util.List.of(), "candidates", Map.of(),
                "totalSamples", 60 * 1_600));
        jdbc.update("INSERT INTO production_edit_task(production_request_id, edit_revision, input_json, input_sha256, "
                + "state) VALUES (?, 1, ?, SHA2(?, 256), 'ISSUED')", id, input, input);
        return id;
    }

    private String grant(long id) {
        return jdbc.queryForObject("SELECT state FROM request_automation_grant WHERE production_request_id = ?",
                String.class, id);
    }

    private java.util.List<String> runs(long id) {
        return jdbc.queryForList("SELECT CONCAT(role, ':', state, ':', COALESCE(exit_class, '-')) FROM worker_run "
                + "WHERE production_request_id = ? AND exchange_kind = 'EDIT'", String.class, id);
    }

    private long request() throws Exception {
        AdminPrincipal admin = ApiTestSupport.admin(accounts, jdbc);
        Actor actor = Actor.admin(admin.id());
        if (!control.get().spendingEnabled()) {
            policies.create("SYSTEM", null, null, "DAY", new BigDecimal("100000"), "UTC", null, actor);
            policies.create("SYSTEM", null, null, "MONTH", new BigDecimal("100000"), "UTC", null, actor);
            control.setSpending(true, "local worker edit review", control.get().version(), actor);
        }
        long channel = channels.create(ApiTestSupport.uniqueKey("lw-edit"), "en", "UTC", new ChannelSettings(
                "SHORTS", 40, 60, 480, 720, DiscoveryFixtures.STRATEGY, DiscoveryFixtures.AUDIENCE,
                "Energetic and clear", "Clean infographic", true, null), actor).channel().id();
        policies.create("CONTENT_TYPE", channel, "SHORTS", "LIFETIME", new BigDecimal("3000"), "UTC", null, actor);
        policies.create("CHANNEL", channel, null, "DAY", new BigDecimal("50000"), "UTC", null, actor);
        String key = ApiTestSupport.uniqueKey("lw-edit");
        mvc.perform(post("/api/v1/production-requests").with(ApiTestSupport.as(admin)).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"channelId\":\"" + channel
                                + "\",\"contentType\":\"SHORTS\",\"candidateCount\":5,\"selectionMode\":\"AUTO\","
                                + "\"pipelineVersion\":\"v2-media-3\"}")).andExpect(status().isCreated());
        return jdbc.queryForObject("SELECT id FROM production_request WHERE request_key = ?", Long.class, key);
    }
}
