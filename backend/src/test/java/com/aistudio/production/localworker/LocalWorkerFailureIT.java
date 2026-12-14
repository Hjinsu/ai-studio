package com.aistudio.production.localworker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;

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
import com.aistudio.production.discovery.DiscoveryFixtures;
import com.aistudio.security.AdminAccountService;
import com.aistudio.security.AdminPrincipal;

/**
 * V2-05C design 4-4: a CLI run that ends in failure counts once; with the default limit 0 (before the user approves
 * retry limits) the request waits for a person, and nothing runs again on its own. No paid call exists in this path.
 */
@Tag("integration")
@SpringBootTest(properties = {
        "ai-studio.production.executor.enabled=true",
        "ai-studio.production.executor.auto-start=false",
        "ai-studio.production.planning-enabled=true",
        "ai-studio.production.media.enabled=true",
        "ai-studio.production.media.attempt-pipeline-enabled=true",
        "ai-studio.production.media.attempt-fake-suppliers=true",
        "ai-studio.production.media.daily-request-limit=9",
        "ai-studio.local-worker.enabled=true",
        "ai-studio.local-worker.mode=FAKE",
        "ai-studio.local-worker.poll=PT0.3S",
        "ai-studio.local-worker.fake-fault=exit" })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LocalWorkerFailureIT {
    private static final TestDatabases.TestDatabase DB = TestDatabases.create();
    private static final String APP_USER = "it_local_worker_f_" + ProcessHandle.current().pid();
    private static final String APP_PASSWORD = java.util.UUID.randomUUID().toString();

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
        String media = Files.createTempDirectory("ai-studio-lwf-media-").toRealPath().toString();
        String exchange = Files.createTempDirectory("ai-studio-lwf-exchange-").toRealPath().toString();
        registry.add("ai-studio.production.media.storage-root", () -> media);
        registry.add("ai-studio.production.worker.exchange-root", () -> exchange);
    }

    @Autowired MockMvc mvc;
    @Autowired AdminAccountService accounts;
    @Autowired ChannelService channels;
    @Autowired BudgetPolicyService policies;
    @Autowired BudgetControlService control;
    @Autowired LocalWorkerHub hub;
    private final JdbcTemplate jdbc = new JdbcTemplate(DB.dataSource());

    @Test
    void aFailedRunCountsOnceAndPausesTheRequestWithoutRunningAgain() throws Exception {
        long id = request();
        Instant end = Instant.now().plus(Duration.ofMinutes(2));
        while (!"PAUSED".equals(grantState(id))) {
            assertThat(Instant.now()).as(runs(id)).isBefore(end);
            Thread.sleep(200);
        }
        assertThat(jdbc.queryForObject("SELECT reason FROM request_automation_grant WHERE production_request_id = ?",
                String.class, id)).isEqualTo("WORKER_FAILED");
        Thread.sleep(3_000); // several polls of the Worker: a paused request is not claimed again
        assertThat(jdbc.queryForList("SELECT CONCAT(role, ':', state, ':', COALESCE(exit_class, '-')) FROM worker_run "
                + "WHERE production_request_id = ? ORDER BY role", String.class, id))
                .containsExactly("CLAUDE:REJECTED:FAILED", "CODEX:CANCELLED:-");
        assertThat(jdbc.queryForObject("SELECT failure_no FROM worker_task WHERE production_request_id = ? AND "
                + "task = 'DISCOVER'", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT attempts FROM production_step WHERE production_request_id = ? AND "
                + "stage = 'DISCOVER'", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation WHERE production_request_id = ?",
                Integer.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_request WHERE id = ? AND lease_owner IS NULL",
                Integer.class, id)).isEqualTo(1);
        assertThat(hub.open()).isZero();

        // the person's resume: one more run, the counter stays; a stale view is refused
        var automation = json.readTree(mvc.perform(get(PATH + id + "/automation").with(ApiTestSupport.as(admin)))
                .andExpect(status().isOk()).andExpect(ApiTestSupport.matchesContract()).andReturn().getResponse()
                .getContentAsString());
        assertThat(automation.path("resumable").asBoolean()).isTrue();
        assertThat(automation.path("confirmationRequired").asBoolean()).isFalse();
        int version = automation.path("version").asInt();
        resume(id, version - 1, false).andExpect(status().isConflict());
        resume(id, version, false).andExpect(status().isOk()).andExpect(ApiTestSupport.matchesContract());
        assertThat(jdbc.queryForObject("SELECT CONCAT(failure_no, '/', approved_retries) FROM worker_task WHERE "
                + "production_request_id = ? AND task = 'DISCOVER'", String.class, id)).isEqualTo("1/1");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_event WHERE action = 'LOCAL_WORKER_RESUME'",
                Integer.class)).isEqualTo(1);
        Instant again = Instant.now().plus(Duration.ofMinutes(2));
        while (!"2".equals(jdbc.queryForObject("SELECT CONCAT(failure_no) FROM worker_task WHERE "
                + "production_request_id = ? AND task = 'DISCOVER'", String.class, id))
                || !"PAUSED".equals(grantState(id))) {
            assertThat(Instant.now()).as(runs(id)).isBefore(again);
            Thread.sleep(200);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM worker_run WHERE production_request_id = ? AND "
                + "role = 'CLAUDE' AND exit_class = 'FAILED'", Integer.class, id)).isEqualTo(2);
        resume(id, version + 1, false).andExpect(status().isConflict()); // the second pause changed the version
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation WHERE production_request_id = ?",
                Integer.class, id)).isZero();
    }

    @Test
    void restartRollsBackTheUnconfirmedRunWhenTheGrantCannotBePaused() throws Exception {
        long id = request();
        Instant deadline = Instant.now().plus(Duration.ofMinutes(2));
        while (!"PAUSED".equals(grantState(id)) || hub.busy(id)) {
            assertThat(Instant.now()).as(runs(id)).isBefore(deadline);
            Thread.sleep(200);
        }
        jdbc.update("UPDATE worker_run SET state = 'STARTING', exit_class = NULL WHERE production_request_id = ? "
                + "AND role = 'CLAUDE'", id);
        jdbc.update("UPDATE request_automation_grant SET state = 'ACTIVE', reason = NULL WHERE production_request_id = ?", id);
        jdbc.execute("CREATE TRIGGER trg_test_worker_pause BEFORE UPDATE ON request_automation_grant FOR EACH ROW "
                + "BEGIN IF NEW.reason = 'WORKER_UNCONFIRMED' THEN SIGNAL SQLSTATE '45000' "
                + "SET MESSAGE_TEXT = 'test rollback at pause'; END IF; END");
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(hub::recoverOnStart)
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(runs(id)).contains("STARTING").doesNotContain("UNCONFIRMED");
            assertThat(grantState(id)).isEqualTo("ACTIVE");
        } finally {
            jdbc.execute("DROP TRIGGER trg_test_worker_pause");
        }
        hub.recoverOnStart();
        assertThat(runs(id)).contains("UNCONFIRMED");
        assertThat(grantState(id)).isEqualTo("PAUSED");
        assertThat(jdbc.queryForObject("SELECT failure_no FROM worker_task WHERE production_request_id = ? "
                + "AND task = 'DISCOVER'", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void restartPausesAnExitedEditWhenAdoptionIsUnconfirmed() throws Exception {
        synchronized (hub) {
            long id = request();
            jdbc.update("""
                    INSERT INTO production_edit_task(production_request_id, edit_revision, input_json, input_sha256, state)
                    VALUES (?, 1, '{}', SHA2('{}', 256), 'ISSUED')
                    """, id);
            jdbc.update("""
                    INSERT INTO worker_run(production_request_id, worker_task_id, exchange_kind, job_id, exchange_attempt,
                        lease_epoch, role, worker_instance, state, exit_class)
                    SELECT w.production_request_id, w.id, 'EDIT', e.id, 1, 0, 'CLAUDE', ?, 'EXITED', 'OK'
                    FROM worker_task w JOIN production_edit_task e ON e.production_request_id = w.production_request_id
                    WHERE w.production_request_id = ? AND w.task = 'EDIT'
                    """, java.util.UUID.randomUUID().toString(), id);
            hub.recoverOnStart();
            hub.recoverOnStart();
            assertThat(grantState(id)).isEqualTo("PAUSED");
            assertThat(runs(id)).contains("EXITED").doesNotContain("ADOPTED");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM worker_run WHERE production_request_id = ?",
                    Integer.class, id)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation WHERE production_request_id = ?",
                    Integer.class, id)).isZero();
        }
    }

    @Test
    void requestsWaitingForRetryDoNotHideAnEligibleRequestAfterTheFirstPage() throws Exception {
        long eligible;
        synchronized (hub) {
            for (int i = 0; i < 21; i++) {
                long waiting = request();
                jdbc.update("UPDATE production_step SET status = 'RETRY_WAIT', "
                        + "retry_at = UTC_TIMESTAMP(6) + INTERVAL 1 DAY "
                        + "WHERE production_request_id = ? AND stage = 'DISCOVER'", waiting);
            }
            eligible = request();
        }
        Instant deadline = Instant.now().plus(Duration.ofMinutes(1));
        while (!"PAUSED".equals(grantState(eligible))) {
            assertThat(Instant.now()).as(runs(eligible)).isBefore(deadline);
            Thread.sleep(200);
        }
        assertThat(runs(eligible)).contains("REJECTED");
    }

    @Test
    void anExpiredLeaseDoesNotAuthorizeAChildOrAcceptItsResult() throws Exception {
        synchronized (hub) {
            long id = request();
            String instance = java.util.UUID.randomUUID().toString();
            var claim = hub.claim(instance);
            assertThat(claim).containsEntry("requestId", id);
            String token = (String) claim.get("token");
            jdbc.update("UPDATE production_request SET lease_until = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND "
                    + "WHERE id = ?", id);
            assertThat(hub.begin(instance, token, "CLAUDE")).isFalse();
            assertThat(hub.submitted(instance, token)).isEqualTo("RESULT_INVALID");
            assertThat(runs(id)).doesNotContain("STARTING", "ADOPTED");
            hub.forgetInstance(java.util.UUID.randomUUID().toString());
            jdbc.update("UPDATE request_automation_grant SET state = 'PAUSED', reason = 'WORKER_FAILED' "
                    + "WHERE production_request_id = ?", id);
        }
    }

    private static final String PATH = "/api/v1/production-requests/";
    private AdminPrincipal admin;
    @Autowired tools.jackson.databind.json.JsonMapper json;

    private org.springframework.test.web.servlet.ResultActions resume(long id, int version, boolean confirm)
            throws Exception {
        return mvc.perform(post(PATH + id + "/automation/resume").with(ApiTestSupport.as(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + version + ",\"confirmEnded\":" + confirm + "}"));
    }

    private String grantState(long id) {
        return jdbc.queryForObject("SELECT state FROM request_automation_grant WHERE production_request_id = ?",
                String.class, id);
    }

    private String runs(long id) {
        return jdbc.queryForList("SELECT role, state, exit_class FROM worker_run WHERE production_request_id = ?", id)
                .toString();
    }

    private long request() throws Exception {
        admin = ApiTestSupport.admin(accounts, jdbc);
        Actor actor = Actor.admin(admin.id());
        if (!control.get().spendingEnabled()) {
            policies.create("SYSTEM", null, null, "DAY", new BigDecimal("100000"), "UTC", null, actor);
            policies.create("SYSTEM", null, null, "MONTH", new BigDecimal("100000"), "UTC", null, actor);
            control.setSpending(true, "local worker failure", control.get().version(), actor);
        }
        long channel = channels.create(ApiTestSupport.uniqueKey("local-worker-f"), "en", "UTC", new ChannelSettings(
                "SHORTS", 40, 60, 480, 720, DiscoveryFixtures.STRATEGY, DiscoveryFixtures.AUDIENCE,
                "Energetic and clear", "Clean infographic", true, null), actor).channel().id();
        policies.create("CONTENT_TYPE", channel, "SHORTS", "LIFETIME", new BigDecimal("3000"), "UTC", null, actor);
        policies.create("CHANNEL", channel, null, "DAY", new BigDecimal("50000"), "UTC", null, actor);
        String key = ApiTestSupport.uniqueKey("local-worker-f");
        mvc.perform(post("/api/v1/production-requests").with(ApiTestSupport.as(admin)).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"channelId\":\"" + channel
                                + "\",\"contentType\":\"SHORTS\",\"candidateCount\":5,\"selectionMode\":\"AUTO\","
                                + "\"pipelineVersion\":\"v2-media-3\"}")).andExpect(status().isCreated());
        return jdbc.queryForObject("SELECT id FROM production_request WHERE request_key = ?", Long.class, key);
    }
}
