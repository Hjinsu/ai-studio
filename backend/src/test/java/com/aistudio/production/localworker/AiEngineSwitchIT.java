package com.aistudio.production.localworker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.aistudio.ApiTestSupport;
import com.aistudio.TestDatabases;
import com.aistudio.audit.AuditService;
import com.aistudio.audit.AuditService.Actor;
import com.aistudio.channel.ChannelService;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.WorkerExchange.Identity;
import com.aistudio.production.edit.EditTasks;
import com.aistudio.production.execution.ProductionExecutor;
import com.aistudio.production.media.storage.MediaProfileMapper;
import com.aistudio.production.worker.UserWorkerFlow;
import com.aistudio.production.worker.WorkerPorts;
import com.aistudio.security.AdminAccountService;
import com.aistudio.security.AdminPrincipal;
import com.aistudio.shared.db.BudgetControlLock;
import com.aistudio.shared.db.LockRetryingTransactions;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * V2-05C AI engine switch (user approval 2026-12-08). The Worker's two slots keep their roles; which AI runs each slot is
 * chosen when the slot starts and recorded on its run. No Worker process, subscription CLI or paid provider runs here:
 * the hub is driven directly as the Worker would drive it.
 */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(AiEngineSwitchIT.Fixtures.class)
class AiEngineSwitchIT {
    private static final TestDatabases.TestDatabase DB = TestDatabases.create();
    private static final String EVIDENCE = "e".repeat(64);
    private static final String BASE = "/api/v1/operating-worker";
    private static final AtomicBoolean READY = new AtomicBoolean();
    /** The AIs whose own subscription check and pinned CLI hold in the REAL fixture. */
    private static final Set<String> ENGINE_READY = ConcurrentHashMap.newKeySet();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        DB.register(registry);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {
        @Bean
        @Primary
        RealWorkerApprovals fixtureApproval(JdbcTemplate jdbc, BudgetControlLock control,
                LockRetryingTransactions transactions, LocalWorkerMapper mapper, MediaProfileMapper profiles,
                AuditService audit, JsonMapper json) {
            return new RealWorkerApprovals(jdbc, control, transactions, mapper, profiles, audit, json,
                    () -> READY.get() && !ENGINE_READY.isEmpty(), ENGINE_READY::contains);
        }
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired RealWorkerApprovals approvals;
    @Autowired AiEngines engines;
    @Autowired LocalWorkerMapper mapper;
    @Autowired MediaProfileMapper profiles;
    @Autowired ChannelService channels;
    @Autowired AdminAccountService accounts;
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired BudgetControlLock control;
    @Autowired LockRetryingTransactions transactions;
    @TempDir java.nio.file.Path exchange;
    private final AtomicBoolean publishing = new AtomicBoolean();

    @BeforeEach
    void allAisAvailable() {
        jdbc.update("UPDATE ai_engine_status SET state = 'AVAILABLE', reason = NULL, note = NULL, reset_at = NULL");
        jdbc.update("UPDATE ai_engine_setting SET default_mode = 'AUTO' WHERE id = 1");
    }

    @Test
    void autoModeKeepsRolesSwitchesTheExecutingAiAndWaitsWhenNoAiIsLeft() throws Exception {
        var admin = ApiTestSupport.admin(accounts, jdbc);
        var actor = Actor.admin(admin.id());
        var hub = fakeHub();
        String instance = UUID.randomUUID().toString();

        // only an administrator changes availability
        mvc.perform(post(BASE + "/ai-engines/CODEX/unavailable").with(user("viewer")).with(csrf())
                .contentType("application/json").content("{\"version\":0}")).andExpect(status().isForbidden());

        // 1) both available: Claude authors, Codex reviews; the new grant took the default mode
        long both = request(actor);
        assertThat(jdbc.queryForObject("SELECT engine_mode FROM request_automation_grant WHERE production_request_id = ?",
                String.class, both)).isEqualTo("AUTO");
        assertThat(exchange(hub, instance)).isEqualTo("CLAUDE/CODEX");
        assertThat(runs(both)).containsExactly("CLAUDE:CLAUDE:ADOPTED", "CODEX:CODEX:ADOPTED");
        finish(both);

        // 2) Codex declared unavailable: Claude authors and reviews in a separate run; the slot keeps its role
        Instant reset = Instant.now().plus(Duration.ofHours(2)).truncatedTo(ChronoUnit.SECONDS);
        markUnavailable(admin, "CODEX", "{\"note\":\"weekly usage used up\",\"resetAt\":\"" + reset + "\"}")
                .andExpect(status().isOk()).andExpect(ApiTestSupport.matchesContract());
        JsonNode overview = overview(admin);
        assertThat(engine(overview, "CODEX").path("state").asString()).isEqualTo("UNAVAILABLE");
        assertThat(engine(overview, "CODEX").path("reason").asString()).isEqualTo("OPERATOR");
        assertThat(engine(overview, "CODEX").path("eligible").asBoolean()).isFalse();
        long claudeOnly = request(actor);
        assertThat(exchange(hub, instance)).isEqualTo("CLAUDE/CLAUDE");
        assertThat(runs(claudeOnly)).containsExactly("CLAUDE:CLAUDE:ADOPTED", "CODEX:CLAUDE:ADOPTED");
        finish(claudeOnly);

        // 3) neither available: nothing is claimed, no run is authorized, and the request is not paused
        markUnavailable(admin, "CLAUDE", "{}").andExpect(status().isOk());
        long waiting = request(actor);
        assertThat(hub.claim(instance)).isNull();
        assertThat(runs(waiting)).isEmpty();
        assertThat(grantState(waiting)).isEqualTo("ACTIVE");
        assertThat(hub.open()).isZero();

        // 4) Codex restored: the same request continues and Codex authors and reviews
        restore(admin, "CODEX").andExpect(status().isOk()).andExpect(ApiTestSupport.matchesContract());
        assertThat(exchange(hub, instance)).isEqualTo("CODEX/CODEX");
        assertThat(runs(waiting)).containsExactly("CLAUDE:CODEX:ADOPTED", "CODEX:CODEX:ADOPTED");
        finish(waiting);

        // 5) a switch at the slot boundary: Claude authored, then Codex became unavailable before the review began
        restore(admin, "CLAUDE").andExpect(status().isOk());
        long switched = request(actor);
        var claim = hub.claim(instance);
        String token = (String) claim.get("token");
        assertThat(hub.start(instance, token, "CLAUDE")).isEqualTo("CLAUDE");
        hub.ended(instance, token, "CLAUDE", "OK");
        markUnavailable(admin, "CODEX", "{}").andExpect(status().isOk());
        assertThat(hub.start(instance, token, "CODEX")).isEqualTo("CLAUDE");
        assertThat(hub.start(instance, token, "CODEX")).isNull(); // a slot starts once
        hub.ended(instance, token, "CODEX", "OK");
        assertThat(submit(hub, instance, token)).isEqualTo("ADOPTED");
        assertThat(runs(switched)).containsExactly("CLAUDE:CLAUDE:ADOPTED", "CODEX:CLAUDE:ADOPTED");
        finish(switched);
        restore(admin, "CODEX").andExpect(status().isOk());

        // 6) Claude's documented usage-limit response: no content came back, so no failure is counted; Claude becomes
        //    unavailable and the next exchange of the same request runs on Codex
        long limited = request(actor);
        token = (String) hub.claim(instance).get("token");
        assertThat(hub.start(instance, token, "CLAUDE")).isEqualTo("CLAUDE");
        hub.ended(instance, token, "CLAUDE", "USAGE_LIMIT");
        assertThat(hub.open()).isZero();
        assertThat(runs(limited)).containsExactly("CLAUDE:CLAUDE:EXITED:USAGE_LIMIT", "CODEX:-:CANCELLED");
        assertThat(jdbc.queryForObject("SELECT failure_no FROM worker_task WHERE production_request_id = ?",
                Integer.class, limited)).isZero();
        assertThat(grantState(limited)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT CONCAT(state, ':', reason) FROM ai_engine_status WHERE engine = 'CLAUDE'",
                String.class)).isEqualTo("UNAVAILABLE:USAGE_LIMIT");
        assertThat(audits("AI_ENGINE_USAGE_LIMITED")).isEqualTo(1);
        assertThat(exchange(hub, instance)).isEqualTo("CODEX/CODEX");
        finish(limited);

        // 6b) the review slot hits the limit after the author finished: the unreviewed draft is superseded (never an
        //     unconfirmed adoption), and with no AI left nothing is claimed until one is restored
        restore(admin, "CLAUDE").andExpect(status().isOk());
        markUnavailable(admin, "CODEX", "{}").andExpect(status().isOk());
        long reviewLimited = request(actor);
        token = (String) hub.claim(instance).get("token");
        assertThat(hub.start(instance, token, "CLAUDE")).isEqualTo("CLAUDE");
        hub.ended(instance, token, "CLAUDE", "OK");
        assertThat(hub.start(instance, token, "CODEX")).isEqualTo("CLAUDE");
        hub.ended(instance, token, "CODEX", "USAGE_LIMIT");
        assertThat(runs(reviewLimited)).containsExactly("CLAUDE:CLAUDE:SUPERSEDED",
                "CODEX:CLAUDE:EXITED:USAGE_LIMIT");
        assertThat(mapper.unconfirmedRequests("FAKE")).doesNotContain(reviewLimited);
        assertThat(hub.claim(instance)).isNull();
        restore(admin, "CODEX").andExpect(status().isOk());
        assertThat(exchange(hub, instance)).isEqualTo("CODEX/CODEX");
        finish(reviewLimited);

        // 7) once a declared reset time passes, the AI is offered work again; the next run shows whether it can run
        jdbc.update("UPDATE ai_engine_status SET reason = 'OPERATOR', reset_at = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND "
                + "WHERE engine = 'CLAUDE'");
        assertThat(engine(overview(admin), "CLAUDE").path("eligible").asBoolean()).isTrue();
        long probe = request(actor);
        assertThat(exchange(hub, instance)).isEqualTo("CLAUDE/CODEX");
        finish(probe);
        restore(admin, "CLAUDE").andExpect(status().isOk());

        // 8) fixed modes never run another AI: HYBRID waits for Codex; a person may move the request to Claude only
        markUnavailable(admin, "CODEX", "{}").andExpect(status().isOk());
        long hybrid = request(actor);
        requestMode(admin, hybrid, "HYBRID").andExpect(status().isNoContent());
        assertThat(hub.claim(instance)).isNull();
        assertThat(runs(hybrid)).isEmpty();
        requestMode(admin, hybrid, "CLAUDE_ONLY").andExpect(status().isNoContent());
        assertThat(exchange(hub, instance)).isEqualTo("CLAUDE/CLAUDE");
        finish(hybrid);
        requestMode(admin, hybrid, "AUTO").andExpect(status().isConflict()); // a finished request keeps its mode
        restore(admin, "CODEX").andExpect(status().isOk());

        // 9) the default mode applies to new requests only
        int version = overview(admin).path("version").asInt();
        mvc.perform(post(BASE + "/ai-engines/default-mode").with(ApiTestSupport.as(admin))
                .contentType("application/json").content("{\"version\":" + version + ",\"mode\":\"CODEX_ONLY\"}"))
                .andExpect(status().isOk()).andExpect(ApiTestSupport.matchesContract());
        mvc.perform(post(BASE + "/ai-engines/default-mode").with(ApiTestSupport.as(admin))
                .contentType("application/json").content("{\"version\":" + version + ",\"mode\":\"AUTO\"}"))
                .andExpect(status().isConflict());
        long codexOnly = request(actor);
        assertThat(jdbc.queryForObject("SELECT engine_mode FROM request_automation_grant WHERE production_request_id = ?",
                String.class, codexOnly)).isEqualTo("CODEX_ONLY");
        assertThat(jdbc.queryForObject("SELECT engine_mode FROM request_automation_grant WHERE production_request_id = ?",
                String.class, both)).isEqualTo("AUTO");
        assertThat(exchange(hub, instance)).isEqualTo("CODEX/CODEX");
        finish(codexOnly);

        assertThat(audits("AI_ENGINE_MARKED_UNAVAILABLE")).isGreaterThanOrEqualTo(4);
        assertThat(audits("AI_ENGINE_RESTORED")).isGreaterThanOrEqualTo(4);
        assertThat(audits("AI_ENGINE_REQUEST_MODE_CHANGED")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation", Integer.class)).isZero();
    }

    @Test
    void realRunsUseOnlyAisAPersonApprovedAndThatAreReadyOnTheirOwn() throws Exception {
        var admin = ApiTestSupport.admin(accounts, jdbc);
        var actor = Actor.admin(admin.id());
        Instant expiry = Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.SECONDS);
        var installation = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO app_installation(id, environment, installation_id) VALUES (1,'PRODUCTION',?)",
                installation);
        jdbc.update("""
                INSERT INTO operating_pc_registration(installation_id, secret_sha256, registered_by, expires_at, environment_sha256)
                VALUES (?, ?, ?, ?, ?)
                """, installation, EVIDENCE, admin.id(), java.sql.Timestamp.from(expiry), EVIDENCE);
        jdbc.update("UPDATE worker_automation_feature SET readiness_sha256 = ? WHERE id = 1", EVIDENCE);
        READY.set(true);
        ENGINE_READY.clear();
        ENGINE_READY.addAll(Set.of("CLAUDE", "CODEX"));

        // the approved AIs are part of the approved policy: approving both differs from the V25 approval of both
        int version = feature(admin).path("version").asInt();
        String v25 = policy(admin, version, null).path("policySha256").asString();
        policy(admin, version + 1, "OFF");
        String explicit = policy(admin, version + 2, List.of("CLAUDE", "CODEX")).path("policySha256").asString();
        assertThat(explicit).isNotEqualTo(v25);
        policy(admin, version + 3, "OFF");

        // an AI that is not ready cannot be approved; the ready one can be approved alone
        ENGINE_READY.remove("CODEX");
        setPolicy(admin, version + 4, List.of("CLAUDE", "CODEX")).andExpect(status().isConflict());
        setPolicy(admin, version + 4, null).andExpect(status().isConflict());
        var claudeOnly = json.readTree(setPolicy(admin, version + 4, List.of("CLAUDE")).andExpect(status().isOk())
                .andExpect(ApiTestSupport.matchesContract()).andReturn().getResponse().getContentAsString());
        assertThat(claudeOnly.path("engines")).hasSize(1);
        assertThat(claudeOnly.path("engines").get(0).asString()).isEqualTo("CLAUDE");
        int featureVersion = claudeOnly.path("version").asInt();

        long id = realRequest(actor);
        mvc.perform(post(BASE + "/requests/" + id + "/single-trial").with(ApiTestSupport.as(admin))
                .contentType("application/json").content(json.writeValueAsString(Map.of("task", "DISCOVER",
                        "featureVersion", featureVersion, "expiresAt", Instant.now().plusSeconds(900)
                                .truncatedTo(ChronoUnit.SECONDS).toString()))))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT engine_mode FROM request_automation_grant WHERE production_request_id = ?",
                String.class, id)).isEqualTo("AUTO");

        // AUTO with only Claude approved: Claude authors and Claude reviews; Codex is never started
        var hub = realHub();
        String instance = UUID.randomUUID().toString();
        String token = (String) hub.claim(instance).get("token");
        assertThat(hub.start(instance, token, "CLAUDE")).isEqualTo("CLAUDE");
        hub.ended(instance, token, "CLAUDE", "OK");
        ENGINE_READY.add("CODEX"); // ready but not approved: still never used
        assertThat(hub.start(instance, token, "CODEX")).isEqualTo("CLAUDE");
        hub.ended(instance, token, "CODEX", "OK");
        assertThat(hub.submitted(instance, token)).isEqualTo("ADOPTED");
        assertThat(runs(id)).containsExactly("CLAUDE:CLAUDE:ADOPTED", "CODEX:CLAUDE:ADOPTED");
        assertThat(transactions.execute(() -> {
            control.shared();
            return approvals.engineUsable("CODEX");
        })).isFalse();
        assertThat(jdbc.queryForList("""
                SELECT JSON_VALUE(details_json, '$.engine') FROM audit_event
                WHERE action = 'REAL_WORKER_RUN_AUTHORIZED' AND entity_id = ? ORDER BY id
                """, String.class, Long.toString(id))).containsExactly("CLAUDE", "CLAUDE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation", Integer.class)).isZero();
    }

    /** One exchange of the next claimable request as the Worker runs it; returns the author and reviewer AIs. */
    private String exchange(LocalWorkerHub hub, String instance) {
        var claim = hub.claim(instance);
        assertThat(claim).isNotNull();
        String token = (String) claim.get("token");
        String author = hub.start(instance, token, "CLAUDE");
        assertThat(author).isNotNull();
        hub.ended(instance, token, "CLAUDE", "OK");
        String reviewer = hub.start(instance, token, "CODEX");
        assertThat(reviewer).isNotNull();
        hub.ended(instance, token, "CODEX", "OK");
        assertThat(submit(hub, instance, token)).isEqualTo("ADOPTED");
        return author + "/" + reviewer;
    }

    private String submit(LocalWorkerHub hub, String instance, String token) {
        publishing.set(true);
        try {
            return hub.submitted(instance, token);
        } finally {
            publishing.set(false);
        }
    }

    /** Slot, recorded AI and state of each run of a request ("-" for a run that never started). */
    private List<String> runs(long requestId) {
        return jdbc.queryForList("""
                SELECT CONCAT(role, ':', COALESCE(engine, '-'), ':', state,
                              IF(exit_class IS NULL OR exit_class = 'OK', '', CONCAT(':', exit_class)))
                FROM worker_run WHERE production_request_id = ? ORDER BY id
                """, String.class, requestId);
    }

    private String grantState(long requestId) {
        return jdbc.queryForObject("SELECT state FROM request_automation_grant WHERE production_request_id = ?",
                String.class, requestId);
    }

    /** The request is done for this test: it is no longer a candidate. */
    private void finish(long requestId) {
        jdbc.update("UPDATE request_automation_grant SET state = 'COMPLETED' WHERE production_request_id = ?", requestId);
    }

    private int audits(String action) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_event WHERE action = ?", Integer.class, action);
    }

    private JsonNode overview(AdminPrincipal admin) throws Exception {
        return json.readTree(mvc.perform(get(BASE + "/ai-engines").with(ApiTestSupport.as(admin)))
                .andExpect(status().isOk()).andExpect(ApiTestSupport.matchesContract()).andReturn().getResponse()
                .getContentAsString());
    }

    private static JsonNode engine(JsonNode overview, String name) {
        for (JsonNode engine : overview.path("engines")) {
            if (name.equals(engine.path("engine").asString())) {
                return engine;
            }
        }
        throw new AssertionError(name);
    }

    private ResultActions markUnavailable(AdminPrincipal admin, String name, String fields) throws Exception {
        var body = (tools.jackson.databind.node.ObjectNode) json.readTree(fields);
        body.put("version", engine(overview(admin), name).path("version").asInt());
        return mvc.perform(post(BASE + "/ai-engines/" + name + "/unavailable").with(ApiTestSupport.as(admin))
                .contentType("application/json").content(body.toString()));
    }

    private ResultActions restore(AdminPrincipal admin, String name) throws Exception {
        return mvc.perform(post(BASE + "/ai-engines/" + name + "/available").with(ApiTestSupport.as(admin))
                .contentType("application/json")
                .content("{\"version\":" + engine(overview(admin), name).path("version").asInt() + "}"));
    }

    private ResultActions requestMode(AdminPrincipal admin, long requestId, String mode) throws Exception {
        return mvc.perform(post(BASE + "/ai-engines/requests/" + requestId + "/mode").with(ApiTestSupport.as(admin))
                .contentType("application/json").content("{\"mode\":\"" + mode + "\"}"));
    }

    private JsonNode feature(AdminPrincipal admin) throws Exception {
        return json.readTree(mvc.perform(get(BASE + "/execution-policy").with(ApiTestSupport.as(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    /** L1 with the given AIs (null: the V25 request without a list), or OFF. */
    private JsonNode policy(AdminPrincipal admin, int version, Object engines) throws Exception {
        if ("OFF".equals(engines)) {
            return json.readTree(mvc.perform(post(BASE + "/execution-policy").with(ApiTestSupport.as(admin))
                    .contentType("application/json").content(json.writeValueAsString(Map.of("version", version,
                            "level", "OFF")))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        }
        @SuppressWarnings("unchecked")
        var list = (List<String>) engines;
        return json.readTree(setPolicy(admin, version, list).andExpect(status().isOk())
                .andExpect(ApiTestSupport.matchesContract()).andReturn().getResponse().getContentAsString());
    }

    private ResultActions setPolicy(AdminPrincipal admin, int version, List<String> engines) throws Exception {
        var body = new java.util.LinkedHashMap<String, Object>(Map.of("version", version, "level", "L1",
                "readinessSha256", EVIDENCE, "expiresAt", Instant.now().plusSeconds(1800)
                        .truncatedTo(ChronoUnit.SECONDS).toString()));
        if (engines != null) {
            body.put("engines", engines);
        }
        return mvc.perform(post(BASE + "/execution-policy").with(ApiTestSupport.as(admin))
                .contentType("application/json").content(json.writeValueAsString(body)));
    }

    private long request(Actor actor) {
        long id = insertRequest(actor);
        assertThat(mapper.grant(id, actor.userId())).isEqualTo(1);
        mapper.addTask(id, "DISCOVER", 0);
        return id;
    }

    private long realRequest(Actor actor) {
        long id = insertRequest(actor);
        assertThat(profiles.insert(id, PlanningJson.encode(Map.of("supplierMode", "REAL")))).isEqualTo(1);
        return id;
    }

    private long insertRequest(Actor actor) {
        var channel = channels.create(ApiTestSupport.uniqueKey("engine"), "en", "UTC", null, actor).channel();
        long config = jdbc.queryForObject("SELECT MAX(id) FROM channel_config WHERE channel_id=?", Long.class,
                channel.id());
        String key = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO production_request(channel_id, channel_config_id, requested_by, content_type, pipeline_version,
                    request_key, request_hash, limit_krw, created_at)
                VALUES (?, ?, ?, 'SHORTS', 'v2-media-3', ?, ?, 3000, UTC_TIMESTAMP(6))
                """, channel.id(), config, actor.userId(), key, EVIDENCE);
        long id = jdbc.queryForObject("SELECT id FROM production_request WHERE request_key=?", Long.class, key);
        jdbc.update("INSERT INTO production_step(production_request_id, stage) VALUES (?, 'DISCOVER'), (?, 'IMAGE')",
                id, id);
        return id;
    }

    private Optional<WorkerPorts.Session> lease(long id, String holder) {
        long step = jdbc.queryForObject("SELECT id FROM production_step WHERE production_request_id=? AND stage='DISCOVER'",
                Long.class, id);
        jdbc.update("""
                UPDATE production_request SET lease_owner=?, lease_until=UTC_TIMESTAMP(6)+INTERVAL 3 MINUTE,
                    lease_epoch=lease_epoch+1 WHERE id=?
                """, holder, id);
        long epoch = jdbc.queryForObject("SELECT lease_epoch FROM production_request WHERE id=?", Long.class, id);
        return Optional.of(new WorkerPorts.Session(new StepOwner(id, step, holder, epoch), ProductionStage.DISCOVER, 1,
                "3000"));
    }

    private static UserWorkerFlow.Prepared prepared(WorkerPorts.Session session) {
        var owner = session.owner();
        return new UserWorkerFlow.Prepared(session, new Identity(1, owner.stepId(), owner.requestId(), owner.stepId(),
                session.stage(), 1, owner.leaseEpoch(), EVIDENCE, null), "fixture.json", "{}");
    }

    private static UserWorkerFlow.Outcome adopted() {
        return new UserWorkerFlow.Outcome(UserWorkerFlow.Status.ADOPTED, ProductionStage.DISCOVER, "fixture", null);
    }

    /** A FAKE-mode hub over the real database; sessions, request files and adoption are fixtures. */
    private LocalWorkerHub fakeHub() throws Exception {
        var executor = mock(ProductionExecutor.class);
        var files = mock(WorkerPorts.Files.class);
        var flow = mock(UserWorkerFlow.class);
        var edits = mock(EditTasks.class);
        when(edits.claimable(org.mockito.ArgumentMatchers.eq("FAKE"), anyLong())).thenReturn(List.of());
        when(executor.open(anyLong(), anyString())).thenAnswer(call -> lease(call.getArgument(0), call.getArgument(1)));
        doAnswer(call -> {
            WorkerPorts.Session session = call.getArgument(0);
            jdbc.update("UPDATE production_request SET lease_owner=NULL, lease_until=NULL WHERE id=?",
                    session.owner().requestId());
            return null;
        }).when(executor).close(any());
        when(files.read(any(), any())).thenReturn("{}");
        when(flow.prepare(any())).thenAnswer(call -> prepared(call.getArgument(0)));
        // nothing is published when an exchange opens; the Worker's submission is adopted
        when(flow.adoptPublished(any(UserWorkerFlow.Prepared.class))).thenAnswer(call -> publishing.get() ? adopted() : null);
        return new LocalWorkerHub(mapper, executor, files, flow, owner -> false, edits, exchange, json,
                Duration.ofSeconds(45), Clock.systemUTC(), transactions, control, "FAKE", approvals).withEngines(engines);
    }

    /** A REAL-mode hub as in {@code RealWorkerApprovalsIT}: no CLI process is launched by the hub itself. */
    private LocalWorkerHub realHub() throws Exception {
        var executor = mock(ProductionExecutor.class);
        var files = mock(WorkerPorts.Files.class);
        var flow = mock(UserWorkerFlow.class);
        var edits = mock(EditTasks.class);
        when(edits.claimable(org.mockito.ArgumentMatchers.eq("REAL"), anyLong())).thenReturn(List.of());
        when(executor.openWorker(anyLong(), any(), any())).thenAnswer(call -> transactions.execute(() -> {
            long id = call.getArgument(0);
            Predicate<ProductionStage> permit = call.getArgument(2);
            control.exclusive();
            mapper.lockRequest(id);
            return permit.test(ProductionStage.DISCOVER) ? lease(id, call.getArgument(1)) : Optional.empty();
        }));
        when(files.read(any(), any())).thenReturn("{}");
        when(flow.prepare(any())).thenAnswer(call -> prepared(call.getArgument(0)));
        when(flow.adoptPublished(any(), any(), any())).thenAnswer(call -> transactions.execute(() -> {
            UserWorkerFlow.Prepared prepared = call.getArgument(0);
            call.<Runnable>getArgument(1).run();
            jdbc.update("UPDATE production_step SET status='SUCCEEDED' WHERE id=?", prepared.session().owner().stepId());
            call.<Runnable>getArgument(2).run();
            return adopted();
        }));
        return new LocalWorkerHub(mapper, executor, files, flow, owner -> false, edits, exchange, json,
                Duration.ofSeconds(45), Clock.systemUTC(), transactions, control, "REAL", approvals).withEngines(engines);
    }
}
