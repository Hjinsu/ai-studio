package com.aistudio.production.localworker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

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

import com.aistudio.ApiTestSupport;
import com.aistudio.TestDatabases;
import com.aistudio.audit.AuditService;
import com.aistudio.audit.AuditService.Actor;
import com.aistudio.channel.ChannelService;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.WorkerExchange.Identity;
import com.aistudio.production.edit.EditPlan;
import com.aistudio.production.edit.EditReview;
import com.aistudio.production.edit.EditTasks;
import com.aistudio.production.execution.ProductionExecutor;
import com.aistudio.production.media.storage.MediaProfileMapper;
import com.aistudio.production.worker.UserWorkerFlow;
import com.aistudio.production.worker.WorkerPorts;
import com.aistudio.security.AdminAccountService;
import com.aistudio.shared.db.BudgetControlLock;
import com.aistudio.shared.db.LockRetryingTransactions;

import tools.jackson.databind.json.JsonMapper;

@Tag("integration")
@SpringBootTest(properties = {
        "ai-studio.production.executor.enabled=true",
        "ai-studio.production.executor.auto-start=false",
        "ai-studio.production.planning-enabled=true" })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(RealWorkerApprovalsIT.Fixtures.class)
class RealWorkerApprovalsIT {
    private static final TestDatabases.TestDatabase DB = TestDatabases.create();
    private static final String EVIDENCE = "e".repeat(64);
    private static final String BASE = "/api/v1/operating-worker";
    private static final AtomicBoolean READY = new AtomicBoolean();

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
            return new RealWorkerApprovals(jdbc, control, transactions, mapper, profiles, audit, json, READY::get)
                    .withVisionModel("approved-test-model")
                    .withClaudeVision("claude-test-model", "c".repeat(64));
        }
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired RealWorkerApprovals approvals;
    @Autowired AiEngines engines;
    @Autowired EditTasks realEdits;
    @Autowired ProductionExecutor realExecutor;
    @Autowired LocalWorkerMapper mapper;
    @Autowired MediaProfileMapper profiles;
    @Autowired ChannelService channels;
    @Autowired AdminAccountService accounts;
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired AuditService audit;
    @Autowired BudgetControlLock control;
    @Autowired LockRetryingTransactions transactions;
    @TempDir java.nio.file.Path exchange;
    private Runnable beforeAdoption = () -> {};

    @Test
    void approvalFromOneTrialToUserStartedAutomationNeverLaunchesASubscriptionProcess() throws Exception {
        var admin = ApiTestSupport.admin(accounts, jdbc);
        var actor = Actor.admin(admin.id());
        Instant expiry = Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.SECONDS);
        String enableL1 = body(Map.of("version", 0, "level", "L1", "readinessSha256", EVIDENCE,
                "expiresAt", expiry.toString()));
        mvc.perform(post(BASE + "/execution-policy").with(user("viewer")).with(csrf())
                .contentType("application/json").content(enableL1)).andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/execution-policy").with(ApiTestSupport.as(admin))
                .contentType("application/json").content(enableL1)).andExpect(status().isConflict());
        var installation = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO app_installation(id, environment, installation_id) VALUES (1,'PRODUCTION',?)", installation);
        jdbc.update("""
                INSERT INTO operating_pc_registration(installation_id, secret_sha256, registered_by, expires_at, environment_sha256)
                VALUES (?, ?, ?, ?, ?)
                """, installation, EVIDENCE, admin.id(), java.sql.Timestamp.from(expiry), EVIDENCE);
        jdbc.update("UPDATE worker_automation_feature SET readiness_sha256 = ? WHERE id = 1", EVIDENCE);
        mvc.perform(post(BASE + "/execution-policy").with(ApiTestSupport.as(admin))
                .contentType("application/json").content(enableL1)).andExpect(status().isConflict());
        READY.set(true); // fixture replaces only the PC/subscription probes; no launcher bean is enabled
        // the server hashes the readiness document itself: one edited after registration refuses L1 and L2
        var document = exchange.resolve("readiness-evidence.md");
        java.nio.file.Files.writeString(document, "edited after registration");
        approvals.withReadinessDocument(document.toString());
        mvc.perform(post(BASE + "/execution-policy").with(ApiTestSupport.as(admin))
                .contentType("application/json").content(enableL1)).andExpect(status().isConflict());
        var changed = read(admin, BASE + "/execution-policy");
        assertThat(changed.path("evidenceState").asString()).isEqualTo("CHANGED");
        assertThat(changed.path("documentSha256").asString()).hasSize(64).isNotEqualTo(EVIDENCE);
        java.nio.file.Files.delete(document);
        assertThat(read(admin, BASE + "/execution-policy").path("evidenceState").asString()).isEqualTo("MISSING");
        java.nio.file.Files.writeString(document, "registered as is");
        String registered = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(java.nio.file.Files.readAllBytes(document)));
        jdbc.update("UPDATE worker_automation_feature SET readiness_sha256 = ? WHERE id = 1", registered);
        assertThat(read(admin, BASE + "/execution-policy").path("evidenceState").asString()).isEqualTo("MATCHES");
        jdbc.update("UPDATE worker_automation_feature SET readiness_sha256 = ? WHERE id = 1", EVIDENCE);
        approvals.withReadinessDocument("");
        mvc.perform(post(BASE + "/execution-policy").with(ApiTestSupport.as(admin))
                .contentType("application/json").content(enableL1))
                .andExpect(status().isOk()).andExpect(ApiTestSupport.matchesContract());
        // the policy screen's read: registered readiness, each AI's state, no trial yet (contract-checked)
        var overview = read(admin, BASE + "/execution-policy");
        assertThat(overview.path("level").asString()).isEqualTo("L1");
        assertThat(overview.path("readinessSha256").asString()).isEqualTo(EVIDENCE);
        assertThat(overview.path("evidenceState").asString()).isEqualTo("UNCONFIGURED");
        assertThat(overview.path("environmentReady").asBoolean()).isTrue();
        assertThat(overview.path("engineStates").size()).isEqualTo(2);
        assertThat(overview.path("trialGranted").asBoolean()).isFalse();
        assertThat(overview.path("trialCompleted").asBoolean()).isFalse();
        mvc.perform(get(BASE + "/requests/999999/real-grant").with(ApiTestSupport.as(admin)))
                .andExpect(status().isNotFound());

        String enableL2 = body(Map.of("version", 1, "level", "L2", "readinessSha256", EVIDENCE,
                "expiresAt", expiry.toString()));
        mvc.perform(post(BASE + "/execution-policy").with(ApiTestSupport.as(admin))
                .contentType("application/json").content(enableL2)).andExpect(status().isConflict());
        long trial = request(actor);
        long other = request(actor);
        String grant = body(Map.of("task", "DISCOVER", "featureVersion", 1, "expiresAt", expiry.toString()));
        var before = read(admin, BASE + "/requests/" + trial + "/real-grant");
        assertThat(before.path("policyLevel").asString()).isEqualTo("L1");
        assertThat(before.path("currentTask").asString()).isEqualTo("DISCOVER");
        assertThat(before.path("realProfile").asBoolean()).isTrue();
        assertThat(before.path("grant").isNull()).isTrue();
        for (long id : new long[] {trial, trial, other}) {
            mvc.perform(post(BASE + "/requests/" + id + "/single-trial").with(ApiTestSupport.as(admin))
                    .contentType("application/json").content(grant))
                    .andExpect(id == other ? status().isConflict() : status().isNoContent());
        }
        assertThat(permitted(trial, "SCRIPT")).isFalse();
        assertThat(permitted(trial, "DISCOVER")).isTrue();
        assertThat(permitted(other, "DISCOVER")).isFalse();
        var granted = read(admin, BASE + "/requests/" + trial + "/real-grant").path("grant");
        assertThat(granted.path("level").asString()).isEqualTo("L1");
        assertThat(granted.path("task").asString()).isEqualTo("DISCOVER");
        assertThat(granted.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(read(admin, BASE + "/execution-policy").path("trialGranted").asBoolean()).isTrue();

        var hub = fixtureHub();
        String instance = UUID.randomUUID().toString();
        String token = (String) hub.claim(instance).get("token");
        assertThat(hub.begin(instance, token, "CODEX")).isFalse();
        assertThat(hub.begin(instance, token, "CLAUDE")).isTrue();
        assertThat(hub.begin(instance, token, "CLAUDE")).isFalse(); // lost begin response cannot start twice
        assertThat(permitted(trial, "DISCOVER")).isFalse(); // scope is now bound to the first exchange/epoch
        hub.ended(instance, token, "CLAUDE", "OK");
        assertThat(hub.begin(instance, token, "CODEX")).isTrue();
        hub.ended(instance, token, "CODEX", "OK");
        assertThat(hub.submitted(instance, token)).isEqualTo("ADOPTED");
        assertThat(mapper.read(trial).state()).isEqualTo("COMPLETED");
        assertThat(read(admin, BASE + "/requests/" + trial + "/real-grant").path("grant").path("verified").asBoolean())
                .isTrue();
        assertThat(read(admin, BASE + "/execution-policy").path("trialCompleted").asBoolean()).isTrue();

        mvc.perform(post(BASE + "/execution-policy").with(ApiTestSupport.as(admin))
                .contentType("application/json").content(enableL2))
                .andExpect(status().isOk()).andExpect(ApiTestSupport.matchesContract());
        assertThat(permitted(other, "DISCOVER")).isFalse(); // requests already waiting never inherit approval
        long started = request(actor);
        transactions.run(() -> {
            control.shared();
            approvals.grantUserStart(started, admin.id());
        });
        assertThat(permitted(started, "DISCOVER")).isTrue();
        assertThat(permitted(started, "SELECT")).isTrue();
        assertThat(permitted(started, "IMAGE")).isFalse();
        String offered = (String) hub.claim(instance).get("token");
        jdbc.update("UPDATE request_automation_grant SET expires_at = UTC_TIMESTAMP(6) WHERE production_request_id = ?", started);
        assertThat(hub.begin(instance, offered, "CLAUDE")).isFalse();
        assertThat(hub.renew(instance, offered)).isTrue();
        jdbc.update("UPDATE request_automation_grant SET expires_at = ? WHERE production_request_id = ?",
                java.sql.Timestamp.from(expiry), started);

        assertThat(hub.begin(instance, offered, "CLAUDE")).isTrue();
        try (var parallel = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var revoked = parallel.submit(() -> approvals.revoke(actor, started));
            revoked.get(10, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(hub.renew(instance, offered)).isTrue();
        hub.ended(instance, offered, "CLAUDE", "OK");
        assertThat(hub.begin(instance, offered, "CODEX")).isFalse();
        assertThat(mapper.read(started).state()).isEqualTo("REVOKED");
        hub.closeAll();

        long racing = request(actor);
        transactions.run(() -> {
            control.shared();
            approvals.grantUserStart(racing, admin.id());
        });
        String resultToken = (String) hub.claim(instance).get("token");
        assertThat(hub.begin(instance, resultToken, "CLAUDE")).isTrue();
        hub.ended(instance, resultToken, "CLAUDE", "OK");
        assertThat(hub.begin(instance, resultToken, "CODEX")).isTrue();
        hub.ended(instance, resultToken, "CODEX", "OK");
        var pending = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        beforeAdoption = () -> {
            pending.countDown();
            try {
                assertThat(release.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        };
        try (var parallel = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var submitting = parallel.submit(() -> hub.submitted(instance, resultToken));
            try {
                assertThat(pending.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                parallel.submit(() -> approvals.revoke(actor, racing)).get(10, java.util.concurrent.TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
            assertThat(submitting.get(10, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("REJECTED");
        }
        assertThat(jdbc.queryForObject("SELECT status FROM production_step WHERE production_request_id=? AND stage='DISCOVER'",
                String.class, racing)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_event WHERE action = 'REAL_WORKER_RUN_AUTHORIZED'
                """, Integer.class)).isEqualTo(5);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_event WHERE action = 'REAL_WORKER_RUN_DENIED'
                """, Integer.class)).isEqualTo(4);
        hub.closeAll();
        verifyVisionExchange(actor, admin.id());
        verifyAutomaticPolicy(actor);
        verifyContractRetry(actor);
        verifyPlanningCandidates(actor);
        READY.set(false);
    }

    private void verifyPlanningCandidates(Actor actor) {
        long request = request(actor);
        var candidates = approvals.planningCandidates();
        transactions.run(() -> {
            control.shared();
            mapper.lockRequest(request);
            for (String stage : List.of("SCENES", "EDIT")) {
                String kind = "EDIT".equals(stage) ? "EDIT" : "STAGE";
                long scopeId = 5000 + request;
                mapper.addTask(request, stage, 2);
                long task = mapper.task(request, stage).id();
                var scope = new PlanningCandidates.Scope(request, kind, scopeId, EVIDENCE, EVIDENCE);
                List<Integer> scores = List.of(77, 77, 69);
                for (int i = 0; i < scores.size(); i++) {
                    var run = new PlanningCandidates.Run(scopeId + (kind.equals("STAGE") ? i : 0),
                            kind.equals("STAGE") ? i + 1 : 1, i + 1);
                    mapper.authorize(request, task, kind, run.job(), run.attempt(), run.epoch(), "CODEX", "fixture", 1);
                    assertThat(mapper.move(kind, run.job(), run.attempt(), run.epoch(), "CODEX", "AUTHORIZED", "EXITED",
                            "OK")).isEqualTo(1);
                    String verdict = PlanningJson.encode(Map.of("verdict", "PASS", "attempt", i + 1)).json();
                    candidates.save(scope, run, EVIDENCE, verdict, verdict, scores.get(i));
                    assertThat(mapper.move(kind, run.job(), run.attempt(), run.epoch(), "CODEX", "EXITED", "PUBLISHED",
                            null)).isEqualTo(1);
                }
                var winner = candidates.best(scope);
                assertThat(winner.score()).isEqualTo(77);
                assertThat(winner.run().epoch()).isEqualTo(1);
                if (stage.equals("SCENES")) {
                    var recovered = new PlanningCandidates(jdbc);
                    var selected = recovered.best(scope, candidate -> candidate.run().epoch() > 1);
                    assertThat(selected.run().epoch()).isEqualTo(2);
                    assertThat(recovered.best(scope).id()).isEqualTo(winner.id()); // Filtering does not discard a stored plan.
                    assertThat(recovered.best(scope, candidate -> false)).isNull();
                }
                assertThat(candidates.best(new PlanningCandidates.Scope(request, kind, scopeId, EVIDENCE,
                        "0".repeat(64)))).isNull();
                assertThat(candidates.best(new PlanningCandidates.Scope(request, kind, scopeId + 1, EVIDENCE,
                        EVIDENCE))).isNull();
                long decidingJob = kind.equals("STAGE") ? scopeId + 2 : scopeId;
                candidates.select(scope, winner, new PlanningCandidates.Run(decidingJob, kind.equals("STAGE") ? 3 : 1, 3));
                assertThat(jdbc.queryForObject("""
                        SELECT deciding.lease_epoch FROM v8_planning_candidate c
                        JOIN worker_run deciding ON deciding.id = c.selected_by_run_id WHERE c.id = ?
                        """, Integer.class, winner.id())).isEqualTo(3);
                assertThat(candidates.best(scope).run().epoch()).isEqualTo(2);
            }
        });
    }

    private void verifyContractRetry(Actor actor) {
        var original = com.aistudio.production.content.ExpertPrompts.forVersion(
                com.aistudio.production.content.ExpertPrompts.VERSION_8);
        long request = request(actor, config -> {
            var profile = new com.aistudio.production.contract.RealMediaProfile(1, config,
                    "en-US", "Puck", "CINEMATIC_COMEDY", false, "price-1",
                    com.aistudio.production.contract.RealMediaProfile.ExecutionMode.USER_FILE_WORKER, List.of());
            return profile.withPrompts(new com.aistudio.production.contract.FrozenPrompts(
                    1, "worker-output-2", Map.of(ProductionStage.DISCOVER,
                            new com.aistudio.production.contract.FrozenPrompts.Prompt(original.version(),
                                    com.aistudio.content.command.CanonicalJson.sha256Hex("Frozen"), "Frozen")),
                    "Style", "Hook", original));
        });
        var ids = jdbc.queryForList("SELECT id FROM production_step WHERE production_request_id = ? ORDER BY id",
                Long.class, request);
        String frozenHash = profiles.find(request).hash();
        transactions.run(() -> {
            control.shared();
            mapper.lockRequest(request);
            assertThat(approvals.retryContract(request, ids.getFirst(), 2)).isNull();
            approvals.recordContractRetry(request, ids.getFirst(), 12, 1, 3L);
            approvals.recordContractRetry(request, ids.getFirst(), 12, 1, 3L);
            assertThat(approvals.retryContract(request, ids.getFirst(), 1)).isNull();
            assertThat(approvals.retryContract(request, ids.getLast(), 2)).isNull();
            assertThat(approvals.retryContract(request, ids.getFirst(), 2).version())
                    .isEqualTo(com.aistudio.production.content.ExpertPrompts.VERSION_8_1);
        });
        assertThat(profiles.find(request).hash()).isEqualTo(frozenHash);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_event WHERE action = ? AND entity_id = ?",
                Integer.class, "V8_WORKER_STAGE_CONTRACT_TRANSITION", Long.toString(request))).isEqualTo(1);
    }

    private void verifyAutomaticPolicy(Actor actor) throws Exception {
        var document = java.nio.file.Files.writeString(exchange.resolve("fixture-readiness.txt"), "fixture readiness");
        String evidence = com.aistudio.content.command.CanonicalJson.sha256Hex("fixture readiness");
        jdbc.update("""
                UPDATE worker_automation_feature SET execution_level = 'OFF', policy_sha256 = NULL,
                    expires_at = NULL, readiness_sha256 = ? WHERE id = 1
                """, evidence);
        var live = new AtomicBoolean(true);
        var automatic = new RealWorkerApprovals(jdbc, control, transactions, mapper, profiles, audit, json, () -> false)
                .withReadinessDocument(document.toString())
                .withAutomaticPolicy(() -> new RealCliGate.Report(List.of(
                        new RealCliGate.Condition("SUBSCRIPTION_CLAUDE", live.get(), ""),
                        new RealCliGate.Condition("SUBSCRIPTION_CODEX", live.get(), ""))));
        long id = automaticRequest(actor);
        transactions.run(() -> {
            control.shared();
            assertThat(automatic.feature().level()).isEqualTo(RealWorkerApprovals.Level.OFF);
            automatic.grantUserStart(id, actor.userId());
            assertThat(automatic.permitted(id, "DISCOVER", null, null, null, null)).isTrue();
            live.set(false);
            assertThat(automatic.permitted(id, "DISCOVER", null, null, null, null)).isFalse();
        });
        verifyAutomaticEditAndRestart(id, automatic, live);
        verifyUnavailablePlanningEngines(actor, automatic);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation", Integer.class)).isZero();
    }

    private long automaticRequest(Actor actor) {
        return request(actor, config -> {
            var profile = com.aistudio.production.contract.RealMediaProfile.fromChannel(config, "en-US", "Puck",
                    "price-1", com.aistudio.production.contract.RealMediaProfile.ExecutionMode.USER_FILE_WORKER, List.of(),
                    com.aistudio.channel.ChannelMediaOptions.from(Map.of("realMedia",
                            Map.of("contentStrategy", com.aistudio.production.content.ContentStrategies.IFNOVA))),
                    com.aistudio.production.contract.RealMediaProfile.SupplierMode.REAL);
            return profile.withPrompts(com.aistudio.production.worker.WorkerInstructions.freezeAttempts(profile, true, true));
        });
    }

    private void verifyAutomaticEditAndRestart(long request, RealWorkerApprovals automatic, AtomicBoolean ready)
            throws Exception {
        jdbc.update("UPDATE production_request SET status = 'RUNNING' WHERE id = ?", request);
        jdbc.update("""
                INSERT INTO production_step(production_request_id, stage, status, attempts, last_error_code)
                VALUES (?, 'RENDER', 'RETRY_WAIT', 1, ?)
                """, request, EditTasks.PENDING);
        var allowance = mapper.task(request, "EDIT");
        assertThat(mapper.approveRetry(allowance.id(), allowance.version())).isEqualTo(1);
        var task = realEdits.issue(request, Map.of("totalSamples", 1600));
        assertThat(mapper.read(request).mode()).isEqualTo("REAL");

        String instance = UUID.randomUUID().toString();
        var hub = realHub(automatic);
        assertThat(hub.claim(instance)).isNull(); // effective readiness is off, although the request grant is active
        assertThat(mapper.claims("EDIT", task.id(), task.revision())).isZero();
        ready.set(true);
        var first = hub.claim(instance);
        assertThat(first).containsEntry("kind", "EDIT").containsEntry("requestId", request);
        String firstHash = submitEdit(hub, instance, first, task, 19, EditPlan.Ducking.STANDARD, "REVISION_REQUIRED");
        assertThat(realEdits.current(request).state()).isEqualTo("ISSUED");
        assertThat(mapper.task(request, "EDIT").failureNo()).isEqualTo(1);

        var restarted = realHub(automatic);
        restarted.recoverOnStart();
        assertThat(mapper.read(request).state()).isEqualTo("ACTIVE");
        assertThat(realEdits.current(request).id()).isEqualTo(task.id());
        var second = restarted.claim(instance);
        assertThat(second).containsEntry("kind", "EDIT").containsEntry("requestId", request);
        assertThat(second.get("requestFile")).isNotEqualTo(first.get("requestFile"));
        submitEdit(restarted, instance, second, task, 15, EditPlan.Ducking.STRONG, "ADOPTED");
        assertThat(realEdits.current(request).planSha256()).isEqualTo(firstHash);
        assertThat(realEdits.adoptedReview(task).leaseEpoch()).isZero();
        assertThat(mapper.task(request, "EDIT").failureNo()).isEqualTo(1);
        mapper.pause(request, "FIXTURE_COMPLETE");
    }

    private String submitEdit(LocalWorkerHub hub, String instance, Map<String, Object> offer, EditTasks.Task task,
            int points, EditPlan.Ducking ducking, String expectedStatus) throws Exception {
        String token = (String) offer.get("token");
        String name = (String) offer.get("requestFile");
        for (String role : List.of("CLAUDE", "CODEX")) {
            assertThat(hub.begin(instance, token, role)).isTrue();
            hub.ended(instance, token, role, "OK");
        }
        var plan = PlanningJson.encode(new EditPlan(EditPlan.SCHEMA, task.requestId(), task.revision(),
                task.inputSha256(), List.of(), List.of(), new EditPlan.Mix(List.of(), ducking, List.of())));
        var checks = new java.util.EnumMap<EditReview.Check, EditReview.Result>(EditReview.Check.class);
        for (var check : EditReview.Check.values()) {
            checks.put(check, EditReview.Result.PASS);
        }
        var verdict = new EditReview(EditReview.Verdict.PASS, checks, List.of());
        var review = new EditReview.Envelope(EditReview.SCHEMA, task.requestId(), task.revision(),
                task.inputSha256(), plan.hash(), verdict);
        var scores = new java.util.LinkedHashMap<String, Object>();
        for (String criterion : List.of("science", "visual", "consistency", "motion", "direction", "sound")) {
            var score = new java.util.LinkedHashMap<String, Object>();
            score.put("points", "science".equals(criterion) ? points : null);
            score.put("reason", "Fixture evidence");
            scores.put(criterion, score);
        }
        LocalWorkerHub.publish(exchange.resolve(LocalWorkerHub.EDIT_RESULTS).resolve(name), plan.json().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        LocalWorkerHub.publish(exchange.resolve(LocalWorkerHub.EDIT_REVIEWS).resolve(name), json.writeValueAsBytes(review));
        LocalWorkerHub.publish(exchange.resolve("workerQuality").resolve("EDIT-" + name),
                json.writeValueAsBytes(Map.of("resultSha256", PlanningJson.encode(verdict).hash(), "assessment", scores)));
        assertThat(hub.submitted(instance, token)).isEqualTo(expectedStatus);
        return plan.hash();
    }

    private void verifyUnavailablePlanningEngines(Actor actor, RealWorkerApprovals automatic) throws Exception {
        // Earlier tests use a mocked executor and leave its fixture leases behind.
        jdbc.update("UPDATE production_request SET lease_until = UTC_TIMESTAMP(6) WHERE lease_owner IS NOT NULL");
        for (var stage : List.of(ProductionStage.DISCOVER, ProductionStage.RESEARCH, ProductionStage.SCRIPT)) {
            long request = automaticRequest(actor);
            jdbc.update("UPDATE production_step SET stage = ? WHERE production_request_id = ? AND stage = 'DISCOVER'",
                    stage.name(), request);
            transactions.run(() -> {
                control.shared();
                automatic.grantUserStart(request, actor.userId());
            });
            var hub = realHub(automatic);
            String instance = UUID.randomUUID().toString();
            jdbc.update("UPDATE ai_engine_status SET state='UNAVAILABLE', reason='USAGE_LIMIT', reset_at=NULL");
            for (int i = 0; i < 4; i++) {
                assertThat(hub.claim(instance)).isNull();
            }
            assertThat(mapper.stageAttempt(request, jdbc.queryForObject(
                    "SELECT id FROM production_step WHERE production_request_id=? AND stage=?", Long.class,
                    request, stage.name()))).isZero();
            jdbc.update("UPDATE ai_engine_status SET state='AVAILABLE', reason=NULL, reset_at=NULL");
            assertThat(hub.claim(instance)).as("offer after restoring engines for %s", stage)
                    .containsEntry("stage", stage.name()).containsEntry("requestId", request);
            assertThat(jdbc.queryForObject("SELECT attempts FROM production_step WHERE production_request_id=? AND stage=?",
                    Integer.class, request, stage.name())).isEqualTo(1);
            hub.closeAll();
            mapper.pause(request, "FIXTURE_COMPLETE");
        }
    }

    private LocalWorkerHub realHub(RealWorkerApprovals automatic) throws Exception {
        var files = mock(WorkerPorts.Files.class);
        var flow = mock(UserWorkerFlow.class);
        when(files.read(any(), any())).thenReturn("{}");
        when(flow.prepare(any())).thenAnswer(call -> {
            WorkerPorts.Session session = call.getArgument(0);
            var owner = session.owner();
            return new UserWorkerFlow.Prepared(session, new Identity(1, owner.stepId(), owner.requestId(),
                    owner.stepId(), session.stage(), 1, owner.leaseEpoch(), EVIDENCE,
                    session.stage() == ProductionStage.DISCOVER ? null : EVIDENCE), "fixture.json", "{}");
        });
        return new LocalWorkerHub(mapper, realExecutor, files, flow, owner -> false, realEdits, exchange, json,
                Duration.ofSeconds(45), Clock.systemUTC(), transactions, control, "REAL", automatic).withEngines(engines);
    }

    private void verifyVisionExchange(Actor actor, long adminId) throws Exception {
        long requestId = request(actor);
        transactions.run(() -> {
            control.shared();
            approvals.grantUserStart(requestId, adminId);
        });
        long step = jdbc.queryForObject("SELECT id FROM production_step WHERE production_request_id=? AND stage='IMAGE'",
                Long.class, requestId);
        jdbc.update("""
                UPDATE production_request SET status='RUNNING',lease_owner='vision-test',lease_epoch=1,
                    lease_until=UTC_TIMESTAMP(6)+INTERVAL 3 MINUTE WHERE id=?
                """, requestId);
        var tasks = new VisionTasks(jdbc, json, approvals, mapper, control, transactions, "approved-test-model",
                exchange.toString());
        var context = new com.aistudio.production.contract.MediaStageWork.Context(
                new StepOwner(requestId, step, "vision-test", 1), 1, 1, 1, 1, 1, ProductionStage.IMAGE,
                "{}", EVIDENCE, List.of(), () -> false, false);
        assertThat(tasks.request(context, "IMAGE", EVIDENCE, List.of("VISUAL"), List.of(), Map.of(),
                List.of(new VisionTasks.Image(new byte[] {1,2,3,4,5,6,7,8}, null)))).isNull();
        jdbc.update("UPDATE production_step SET status='RETRY_WAIT',last_error_code=? WHERE id=?", VisionTasks.PENDING, step);
        jdbc.update("UPDATE production_request SET lease_owner=NULL,lease_until=NULL WHERE id=?", requestId);
        var hub = fixtureHub().withVision(tasks);
        String instance = UUID.randomUUID().toString();
        var offer = hub.claim(instance);
        assertThat(offer).containsEntry("kind", VisionTasks.KIND);
        String token = (String) offer.get("token");
        assertThat(hub.begin(instance, token, "CLAUDE")).isFalse();
        assertThat(hub.begin(instance, token, "CODEX")).isTrue();
        assertThat(hub.begin(instance, token, "CODEX")).isFalse();
        var result = new VisionTasks.Result(VisionTasks.SCHEMA, (String) offer.get("requestSha256"), "PASS",
                Map.of("VISUAL", "PASS"), "Fixture evidence");
        LocalWorkerHub.publish(exchange.resolve("visionResult").resolve((String) offer.get("requestFile")),
                json.writeValueAsBytes(result));
        hub.ended(instance, token, "CODEX", "OK");
        assertThat(hub.submitted(instance, token)).isEqualTo("ADOPTED");
        assertThat(hub.submitted(instance, token)).isEqualTo("ADOPTED");
        assertThat(jdbc.queryForObject("SELECT last_error_code FROM production_step WHERE id=?", String.class, step)).isNull();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM worker_run WHERE production_request_id=? AND exchange_kind='VISION' AND state='ADOPTED'
                """, Integer.class, requestId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation", Integer.class)).isZero();
        verifyClaudeVision(requestId, step, tasks, context);
    }

    /**
     * With Claude Vision approved (model and trial evidence in the approved policy) and Codex unavailable, the review
     * slot of a video Vision task runs on Claude with Claude's model; its REJECT is adopted as it is, never retried
     * on another AI. Restored, Codex reviews the final Vision task again.
     */
    private void verifyClaudeVision(long requestId, long step, VisionTasks tasks,
            com.aistudio.production.contract.MediaStageWork.Context context) throws Exception {
        assertThat(approvals.visionModel("CLAUDE")).isEqualTo("claude-test-model");
        assertThat(approvals.visionModel("CODEX")).isEqualTo("approved-test-model");
        var hub = fixtureHub().withVision(tasks).withEngines(engines);
        String instance = UUID.randomUUID().toString();
        jdbc.update("UPDATE ai_engine_status SET state='UNAVAILABLE', reason='OPERATOR' WHERE engine='CODEX'");
        try {
            var offer = park(hub, instance, requestId, step, tasks, context, "VIDEO", 9, true);
            String token = (String) offer.get("token");
            assertThat(hub.visionModel(instance, token, "CLAUDE")).isEqualTo("claude-test-model");
            assertThat(hub.start(instance, token, "CODEX")).isEqualTo("CLAUDE");
            var rejected = new VisionTasks.Result(VisionTasks.SCHEMA, (String) offer.get("requestSha256"), "REJECT",
                    Map.of("VISUAL", "REJECT"), "Sampled frames show a sliding still image");
            LocalWorkerHub.publish(exchange.resolve("visionResult").resolve((String) offer.get("requestFile")),
                    json.writeValueAsBytes(rejected));
            hub.ended(instance, token, "CODEX", "OK");
            assertThat(hub.submitted(instance, token)).isEqualTo("ADOPTED");
            // the verdict stands: the task is not offered again, so no other AI reviews it
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM production_vision_task WHERE production_request_id=? AND result_json IS NULL
                    """, Integer.class, requestId)).isZero();
            assertThat(jdbc.queryForObject("""
                    SELECT JSON_VALUE(result_json, '$.verdict') FROM production_vision_task
                    WHERE production_request_id=? ORDER BY id DESC LIMIT 1
                    """, String.class, requestId)).isEqualTo("REJECT");
            assertThat(jdbc.queryForObject("""
                    SELECT CONCAT(role, ':', engine) FROM worker_run
                    WHERE production_request_id=? AND exchange_kind='VISION' ORDER BY id DESC LIMIT 1
                    """, String.class, requestId)).isEqualTo("CODEX:CLAUDE");
            assertThat(jdbc.queryForObject("""
                    SELECT CONCAT(JSON_VALUE(details_json, '$.engine'), ':', JSON_VALUE(details_json, '$.model'))
                    FROM audit_event WHERE action='REAL_WORKER_RUN_AUTHORIZED' AND entity_id=? ORDER BY id DESC LIMIT 1
                    """, String.class, Long.toString(requestId))).isEqualTo("CLAUDE:claude-test-model");
        } finally {
            jdbc.update("UPDATE ai_engine_status SET state='AVAILABLE', reason=NULL WHERE engine='CODEX'");
        }
        // neither AI available: the final Vision task waits unclaimed (nothing else is claimable either), then runs
        // on Codex once both are restored
        jdbc.update("UPDATE ai_engine_status SET state='UNAVAILABLE', reason='OPERATOR'");
        park(hub, instance, requestId, step, tasks, context, "FINAL", 10, false);
        assertThat(hub.claim(instance)).isNull();
        // this fixture's executor leases the request while looking for a stage and has no close(); the real one releases it
        jdbc.update("UPDATE production_request SET lease_owner=NULL,lease_until=NULL WHERE id=?", requestId);
        jdbc.update("UPDATE ai_engine_status SET state='AVAILABLE', reason=NULL");
        var offer = hub.claim(instance);
        assertThat(offer).containsEntry("kind", VisionTasks.KIND);
        String token = (String) offer.get("token");
        assertThat(hub.start(instance, token, "CODEX")).isEqualTo("CODEX");
        assertThat(hub.visionModel(instance, token, "CODEX")).isEqualTo("approved-test-model");
        hub.ended(instance, token, "CODEX", "FAILED");
        assertThat(jdbc.queryForList("""
                SELECT CONCAT(role, ':', COALESCE(engine, '-'), ':', state) FROM worker_run
                WHERE production_request_id=? AND exchange_kind='VISION' ORDER BY id
                """, String.class, requestId)).containsExactly("CODEX:CODEX:ADOPTED", "CODEX:CLAUDE:ADOPTED",
                        "CODEX:CODEX:REJECTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_operation", Integer.class)).isZero();
    }

    /** One more Vision task of the same step, parked as the media stage parks it, then claimed. */
    private Map<String, Object> park(LocalWorkerHub hub, String instance, long requestId, long step, VisionTasks tasks,
            com.aistudio.production.contract.MediaStageWork.Context context, String kind, int marker, boolean claim)
            throws Exception {
        jdbc.update("""
                UPDATE production_request SET lease_owner='vision-test',lease_until=UTC_TIMESTAMP(6)+INTERVAL 3 MINUTE
                WHERE id=?
                """, requestId);
        assertThat(tasks.request(context, kind, EVIDENCE, List.of("VISUAL"), List.of(), Map.of(),
                List.of(new VisionTasks.Image(new byte[] {1,2,3,4,5,6,7,(byte) marker}, 500)))).isNull();
        jdbc.update("UPDATE production_step SET status='RETRY_WAIT',last_error_code=? WHERE id=?", VisionTasks.PENDING, step);
        jdbc.update("UPDATE production_request SET lease_owner=NULL,lease_until=NULL WHERE id=?", requestId);
        if (!claim) {
            return null;
        }
        var offer = hub.claim(instance);
        assertThat(offer).containsEntry("kind", VisionTasks.KIND);
        return offer;
    }

    private LocalWorkerHub fixtureHub() throws Exception {
        var executor = mock(ProductionExecutor.class);
        var files = mock(WorkerPorts.Files.class);
        var flow = mock(UserWorkerFlow.class);
        var edits = mock(EditTasks.class);
        when(edits.claimable(org.mockito.ArgumentMatchers.eq("REAL"), anyLong())).thenReturn(java.util.List.of());
        when(executor.openWorker(anyLong(), any(), any())).thenAnswer(call -> transactions.execute(() -> {
            long id = call.getArgument(0);
            String holder = call.getArgument(1);
            Predicate<ProductionStage> permit = call.getArgument(2);
            control.exclusive();
            mapper.lockRequest(id);
            if (!permit.test(ProductionStage.DISCOVER)) {
                return Optional.empty();
            }
            long step = jdbc.queryForObject("SELECT id FROM production_step WHERE production_request_id=? AND stage='DISCOVER'",
                    Long.class, id);
            jdbc.update("""
                    UPDATE production_request SET lease_owner=?, lease_until=UTC_TIMESTAMP(6)+INTERVAL 3 MINUTE,
                        lease_epoch=lease_epoch+1 WHERE id=?
                    """, holder, id);
            long epoch = jdbc.queryForObject("SELECT lease_epoch FROM production_request WHERE id=?", Long.class, id);
            return Optional.of(new WorkerPorts.Session(new StepOwner(id, step, holder, epoch), ProductionStage.DISCOVER, 1, "3000"));
        }));
        when(files.read(any(), any())).thenReturn("{}");
        when(flow.prepare(any())).thenAnswer(call -> {
            WorkerPorts.Session session = call.getArgument(0);
            var owner = session.owner();
            return new UserWorkerFlow.Prepared(session, new Identity(1, owner.stepId(), owner.requestId(),
                    owner.stepId(), session.stage(), 1, owner.leaseEpoch(), EVIDENCE, null), "fixture.json", "{}");
        });
        when(flow.adoptPublished(any(), any(), any())).thenAnswer(call -> {
            beforeAdoption.run();
            try {
                return transactions.execute(() -> {
                    UserWorkerFlow.Prepared prepared = call.getArgument(0);
                    call.<Runnable>getArgument(1).run();
                    jdbc.update("UPDATE production_step SET status='SUCCEEDED' WHERE id=?", prepared.session().owner().stepId());
                    call.<Runnable>getArgument(2).run();
                    return new UserWorkerFlow.Outcome(UserWorkerFlow.Status.ADOPTED, ProductionStage.DISCOVER, "fixture", null);
                });
            } catch (IllegalStateException denied) {
                return new UserWorkerFlow.Outcome(UserWorkerFlow.Status.REJECTED, ProductionStage.DISCOVER, "fixture", null);
            }
        });
        return new LocalWorkerHub(mapper, executor, files, flow, owner -> false, edits, exchange, json,
                Duration.ofSeconds(45), Clock.systemUTC(), transactions, control, "REAL", approvals);
    }

    private boolean permitted(long requestId, String task) {
        return transactions.execute(() -> {
            control.shared();
            mapper.lockRequest(requestId);
            return approvals.permitted(requestId, task, null, null, null, null);
        });
    }

    private long request(Actor actor) {
        return request(actor, config -> Map.of("supplierMode", "REAL"));
    }

    private long request(Actor actor, java.util.function.LongFunction<?> profile) {
        var channel = channels.create(ApiTestSupport.uniqueKey("approval"), "en", "UTC", null, actor).channel();
        long config = jdbc.queryForObject("SELECT MAX(id) FROM channel_config WHERE channel_id=?", Long.class, channel.id());
        String key = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO production_request(channel_id, channel_config_id, requested_by, content_type, pipeline_version,
                    request_key, request_hash, limit_krw, created_at)
                VALUES (?, ?, ?, 'SHORTS', 'v2-media-3', ?, ?, 3000, UTC_TIMESTAMP(6))
                """, channel.id(), config, actor.userId(), key, EVIDENCE);
        long id = jdbc.queryForObject("SELECT id FROM production_request WHERE request_key=?", Long.class, key);
        jdbc.update("INSERT INTO production_step(production_request_id, stage) VALUES (?, 'DISCOVER'), (?, 'IMAGE')", id, id);
        assertThat(profiles.insert(id, PlanningJson.encode(profile.apply(config)))).isEqualTo(1);
        return id;
    }

    /** A GET of the operating screens, checked against the OpenAPI contract. */
    private tools.jackson.databind.JsonNode read(com.aistudio.security.AdminPrincipal admin, String path) throws Exception {
        return json.readTree(mvc.perform(get(path).with(ApiTestSupport.as(admin)))
                .andExpect(status().isOk()).andExpect(ApiTestSupport.matchesContract())
                .andReturn().getResponse().getContentAsString());
    }

    private String body(Map<String, Object> values) {
        return json.writeValueAsString(values);
    }
}
