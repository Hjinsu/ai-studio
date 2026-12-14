package com.aistudio.production.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.DiscoveryExecutionPort;
import com.aistudio.production.contract.PlanningExecutionPort;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.WorkerExchange;
import com.aistudio.production.execution.ManualWorkerExchange;
import com.aistudio.production.execution.WorkerStageAdoption;
import com.aistudio.production.worker.WorkerPorts.Kind;

import tools.jackson.databind.json.JsonMapper;

class UserWorkerFlowTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final StepOwner OWNER = new StepOwner(9, 90, "user-worker", 4);
    static final String FIXED = "{\"snapshot\":1}";

    final ManualWorkerExchange exchanges = mock(ManualWorkerExchange.class);
    final WorkerStageAdoption adoption = mock(WorkerStageAdoption.class);
    final PlanningExecutionPort planning = mock(PlanningExecutionPort.class);
    final DiscoveryExecutionPort discovery = mock(DiscoveryExecutionPort.class);
    final Map<String, String> store = new HashMap<>();
    final AtomicInteger closed = new AtomicInteger();
    final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-01T00:00:00Z"));

    WorkerExchange.Identity identity(ProductionStage stage) {
        return new WorkerExchange.Identity(1, 33, OWNER.requestId(), OWNER.stepId(), stage, 1, OWNER.leaseEpoch(),
                CanonicalJson.sha256Hex(FIXED), "b".repeat(64));
    }

    WorkerPorts.Files files() {
        return new WorkerPorts.Files() {
            @Override
            public void publish(Kind kind, WorkerExchange.Identity id, String json) {
                store.put(kind + "/" + WorkerEnvelopes.name(id), json);
            }

            @Override
            public String read(Kind kind, WorkerExchange.Identity id) throws IOException {
                String value = store.get(kind + "/" + WorkerEnvelopes.name(id));
                if (value == null) {
                    throw new IOException("missing");
                }
                return value;
            }
        };
    }

    UserWorkerFlow flow(Optional<WorkerPorts.Session> session, UserWorkerFlow.Selection selection,
            UserWorkerFlow.Sleeper sleeper) {
        WorkerPorts.Sessions sessions = new WorkerPorts.Sessions() {
            @Override
            public Optional<WorkerPorts.Session> open(long requestId, String holder) {
                return session;
            }

            @Override
            public void close(WorkerPorts.Session s) {
                closed.incrementAndGet();
            }
        };
        return new UserWorkerFlow(sessions, files(), exchanges, adoption, selection, discovery, planning, JSON, now::get,
                sleeper) {
            @Override
            String fixedInput(WorkerPorts.Session session) {
                return FIXED;
            }
        };
    }

    WorkerPorts.Session session(ProductionStage stage) {
        return new WorkerPorts.Session(OWNER, stage, 5, "3000");
    }

    @Test
    void scriptRoundTripPublishesTheRequestWaitsForBothFilesAndAdoptsOnce() {
        var scriptInput = mock(ProductionPlanning.ScriptInput.class);
        when(planning.scriptInput(9)).thenReturn(null);
        var id = identity(ProductionStage.SCRIPT);
        String fixed = FIXED;
        when(exchanges.issue(eq(OWNER), eq(ProductionStage.SCRIPT), anyString()))
                .thenAnswer(inv -> new WorkerExchange.Request(new WorkerExchange.Identity(1, 33, 9, 90,
                        ProductionStage.SCRIPT, 1, 4, CanonicalJson.sha256Hex(inv.getArgument(2)), "b".repeat(64)),
                        inv.getArgument(2)));
        when(adoption.adopt(eq(OWNER), eq(fixed), any(), any(), any(Runnable.class), any(Runnable.class)))
                .thenReturn(true);
        AtomicInteger polls = new AtomicInteger();
        var flow = flow(Optional.of(session(ProductionStage.SCRIPT)), owner -> false, d -> {
            // the user runs Claude, then Codex, while the command waits
            if (polls.incrementAndGet() == 2) {
                var issued = new WorkerExchange.Identity(1, 33, 9, 90, ProductionStage.SCRIPT, 1, 4,
                        CanonicalJson.sha256Hex(fixed), "b".repeat(64));
                String draft = "{\"language\":\"ko-KR\"}";
                store.put("DRAFT/33-1-4.json", WorkerEnvelopes.writeDraft(issued, draft, JSON));
                store.put("RESULT/33-1-4.json", WorkerEnvelopes.writeReview(issued, CanonicalJson.sha256Hex(draft),
                        draft, JSON));
            }
            now.set(now.get().plusSeconds(5));
        });
        var outcome = flow.run(9, "h", Duration.ofMinutes(5), Duration.ofSeconds(5));
        assertThat(outcome.status()).isEqualTo(UserWorkerFlow.Status.ADOPTED);
        assertThat(outcome.requestFile()).isEqualTo("requestScript/33-1-4.json");
        var request = JSON.readTree(store.get("REQUEST/33-1-4.json"));
        assertThat(request.path("type").asString()).isEqualTo("requestScript");
        assertThat(request.path("instructions").asString()).contains("사건 중심", "자동 재실행");
        assertThat(request.path("input").asString()).isEqualTo(fixed);
        assertThat(polls).hasValue(2);
        verify(adoption).adopt(eq(OWNER), eq(fixed), any(), any(), any(Runnable.class), any(Runnable.class));
        assertThat(closed).hasValue(1);
        assertThat(scriptInput).isNotNull();
        assertThat(id.stage()).isEqualTo(ProductionStage.SCRIPT);
    }

    @Test
    void tamperedReviewIsRejectedByTheCommonContractAndNothingIsAdopted() {
        String fixed = FIXED;
        var issued = new WorkerExchange.Identity(1, 33, 9, 90, ProductionStage.SCENES, 1, 4,
                CanonicalJson.sha256Hex(fixed), "b".repeat(64));
        when(exchanges.issue(eq(OWNER), eq(ProductionStage.SCENES), anyString()))
                .thenReturn(new WorkerExchange.Request(issued, fixed));
        String draft = "{\"visualStyle\":\"x\"}";
        store.put("DRAFT/33-1-4.json", WorkerEnvelopes.writeDraft(issued, draft, JSON));
        String review = WorkerEnvelopes.writeReview(issued, CanonicalJson.sha256Hex(draft), draft, JSON)
                .replace("\\\"x\\\"", "\\\"y\\\"");
        store.put("RESULT/33-1-4.json", review);
        var outcome = flow(Optional.of(session(ProductionStage.SCENES)), owner -> false, d -> {})
                .run(9, "h", Duration.ofMinutes(1), Duration.ofSeconds(5));
        assertThat(outcome.status()).isEqualTo(UserWorkerFlow.Status.REJECTED);
        assertThat(outcome.detail()).contains("hash mismatch");
        verify(adoption, never()).adopt(any(), any(), any(), any());
        assertThat(closed).hasValue(1);
    }

    @Test
    void missingFilesTimeOutWithoutAdoptionAndReleaseTheLease() {
        String fixed = FIXED;
        var issued = new WorkerExchange.Identity(1, 33, 9, 90, ProductionStage.RESEARCH, 1, 4,
                CanonicalJson.sha256Hex(fixed), "b".repeat(64));
        when(exchanges.issue(eq(OWNER), eq(ProductionStage.RESEARCH), anyString()))
                .thenReturn(new WorkerExchange.Request(issued, fixed));
        var outcome = flow(Optional.of(session(ProductionStage.RESEARCH)), owner -> false,
                d -> now.set(now.get().plus(d))).run(9, "h", Duration.ofSeconds(20), Duration.ofSeconds(5));
        assertThat(outcome.status()).isEqualTo(UserWorkerFlow.Status.TIMED_OUT);
        verify(adoption, never()).adopt(any(), any(), any(), any());
        assertThat(store).containsOnlyKeys("REQUEST/33-1-4.json");
        assertThat(closed).hasValue(1);
    }

    @Test
    void aChangedContentStrategyIsRefusedBeforeAnythingIsIssued() {
        var stale = new com.aistudio.production.contract.RealMediaProfile(1, 7, "en-US", "Puck", "CINEMATIC_COMEDY",
                false, "price-1", com.aistudio.production.contract.RealMediaProfile.ExecutionMode.USER_FILE_WORKER,
                List.of("x"), null, "ifnova", "0".repeat(64), null, null);
        var session = new WorkerPorts.Session(OWNER, ProductionStage.SCRIPT, 5, "3000", stale);
        var outcome = flow(Optional.of(session), owner -> false, d -> {}).run(9, "h", Duration.ofMinutes(1),
                Duration.ofSeconds(5));
        // a profile without frozen prompts never gets a freshly composed instruction
        assertThat(outcome.status()).isEqualTo(UserWorkerFlow.Status.INSTRUCTIONS_UNAVAILABLE);
        assertThat(outcome.detail()).isEqualTo("WORKER_INSTRUCTIONS_UNFROZEN");
        verify(exchanges, never()).issue(any(), any(), any());
        assertThat(store).isEmpty();
        assertThat(closed).hasValue(1);
    }

    @Test
    void sessionsRefusedForUnavailableInstructionsReportAWaitWithoutAnySession() {
        WorkerPorts.Sessions refusing = new WorkerPorts.Sessions() {
            @Override
            public Optional<WorkerPorts.Session> open(long requestId, String holder) {
                throw new WorkerInstructions.StrategyChanged("WORKER_OUTPUT_SCHEMA_CHANGED");
            }

            @Override
            public void close(WorkerPorts.Session s) {
                closed.incrementAndGet();
            }
        };
        var flow = new UserWorkerFlow(refusing, files(), exchanges, adoption, owner -> false, discovery, planning, JSON,
                now::get, d -> {});
        var outcome = flow.run(9, "h", Duration.ofMinutes(1), Duration.ofSeconds(5));
        assertThat(outcome.status()).isEqualTo(UserWorkerFlow.Status.INSTRUCTIONS_UNAVAILABLE);
        assertThat(outcome.detail()).isEqualTo("WORKER_OUTPUT_SCHEMA_CHANGED");
        verify(exchanges, never()).issue(any(), any(), any());
        assertThat(closed).hasValue(0);
    }

    @Test
    void selectRunsTheExistingServerSelectionAndUnavailableLeaseChangesNothing() {
        AtomicInteger selected = new AtomicInteger();
        var outcome = flow(Optional.of(session(ProductionStage.SELECT)), owner -> selected.incrementAndGet() > 0,
                d -> {}).run(9, "h", Duration.ofMinutes(1), Duration.ofSeconds(5));
        assertThat(outcome.status()).isEqualTo(UserWorkerFlow.Status.SELECTED);
        assertThat(selected).hasValue(1);
        verify(exchanges, never()).issue(any(), any(), any());

        var none = flow(Optional.empty(), owner -> true, d -> {}).run(9, "h", Duration.ofMinutes(1), Duration.ofSeconds(5));
        assertThat(none.status()).isEqualTo(UserWorkerFlow.Status.LEASE_UNAVAILABLE);
        var media = flow(Optional.of(session(ProductionStage.TTS)), owner -> true, d -> {})
                .run(9, "h", Duration.ofMinutes(1), Duration.ofSeconds(5));
        assertThat(media.status()).isEqualTo(UserWorkerFlow.Status.NOT_A_WORKER_STAGE);
        assertThat(List.of(WorkerInstructions.forStage(ProductionStage.SCENES).text()))
                .allSatisfy(text -> assertThat(text).contains("[DROP]", "subjectMotionRequired", "고정 마스코트"));
    }
}
