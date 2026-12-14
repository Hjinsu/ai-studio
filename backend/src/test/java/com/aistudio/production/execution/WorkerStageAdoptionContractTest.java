package com.aistudio.production.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.DiscoveryEvaluator;
import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.FrozenPrompts;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.contract.ProductionStatus;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.contract.DiscoveryExecutionPort;
import com.aistudio.production.contract.PlanningExecutionPort;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.WorkerDiscoveryRequest;
import com.aistudio.production.contract.WorkerExchange;
import com.aistudio.production.discovery.DiscoveryFixtures;
import com.aistudio.production.media.product.RealMediaWork;
import com.aistudio.production.media.storage.MediaProfileMapper;
import com.aistudio.production.script.ScriptApprovalService;
import com.aistudio.production.stage.PlanningReview;
import com.aistudio.production.worker.WorkerOutputContract;

import tools.jackson.databind.json.JsonMapper;

/** Adoption runs the output contract inside the exchange before any stage result or step state is written. */
class WorkerStageAdoptionContractTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final StepOwner OWNER = new StepOwner(9, 90, "user-worker", 4);

    final ManualWorkerExchange exchanges = mock(ManualWorkerExchange.class);
    final ExecutionMapper requests = mock(ExecutionMapper.class);
    final DiscoveryExecutionPort discovery = mock(DiscoveryExecutionPort.class);
    final DiscoveryEvaluator evaluator = mock(DiscoveryEvaluator.class);
    final PlanningExecutionPort planning = mock(PlanningExecutionPort.class);
    @SuppressWarnings("unchecked")
    final ObjectProvider<PlanningReview> review = mock(ObjectProvider.class);
    final WorkerStageAdoption adoption = new WorkerStageAdoption(exchanges, requests, discovery, evaluator, planning,
            review, JSON, null, null, null, null, null, null, java.time.Clock.systemUTC());

    @Test
    @SuppressWarnings("unchecked")
    void aContractViolationOrNonCanonicalPayloadIsRejectedBeforeAnythingIsApplied() {
        var input = DiscoveryFixtures.input(9, 5);
        String fixed = PlanningJson.encode(new WorkerDiscoveryRequest(input, 7, "Science comedy", "3000", 1, List.of(),
                List.of("scienceAccuracy"))).json();
        var identity = new WorkerExchange.Identity(1, 33, 9, 90, ProductionStage.DISCOVER, 1, 4,
                CanonicalJson.sha256Hex(fixed), null);
        when(requests.lock(9)).thenReturn(new ExecutionMapper.RequestRow(9, 7, "SHORTS", "v2-media-2",
                com.aistudio.production.contract.ProductionStatus.RUNNING, null, null, "user-worker", 4, true, false));
        when(exchanges.adopt(eq(OWNER), eq(ProductionStage.DISCOVER), any(), any(), any())).thenAnswer(call -> {
            ((Consumer<String>) call.getArgument(4)).accept(((WorkerExchange.Review) call.getArgument(3)).payload());
            return true;
        });
        String valid = PlanningJson.encode(DiscoveryFixtures.response(5)).json();
        String missingVersion = valid.replace("\"version\":1", "\"versionNumber\":1");
        String pretty = JSON.writerWithDefaultPrettyPrinter().writeValueAsString(JSON.readValue(valid, Object.class));

        for (String payload : List.of(missingVersion, pretty)) {
            var draft = new WorkerExchange.Draft(identity, payload, CanonicalJson.sha256Hex(payload));
            var result = new WorkerExchange.Review(identity, draft.payloadSha256(), payload, draft.payloadSha256());
            assertThatThrownBy(() -> adoption.adopt(OWNER, fixed, draft, result))
                    .isInstanceOf(WorkerOutputContract.Violation.class)
                    .hasMessageStartingWith(WorkerOutputContract.REJECTED + " $");
        }
        verifyNoInteractions(discovery, evaluator, planning);
        verify(requests, never()).succeedStep(anyLong(), anyLong(), anyString());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void selectsTheAffordableScenesCandidateAfterPriceChanges(boolean recovered) {
        var profiles = mock(MediaProfileMapper.class);
        var media = mock(RealMediaWork.class);
        var planningReview = mock(PlanningReview.class);
        var validation = new ProductionPlanning.Validation(List.of());
        when(review.getObject()).thenReturn(planningReview);
        when(planningReview.review(eq(ProductionStage.SCENES), any(), any(), eq(false))).thenReturn(validation);
        var worker = new WorkerStageAdoption(exchanges, requests, discovery, evaluator, planning, review, JSON,
                mock(ScriptApprovalService.class), null, null, null, profiles, media, Clock.systemUTC());
        var profile = new RealMediaProfile(1, 1, "en-US", "Puck", "Calm", false, "test-price",
                RealMediaProfile.ExecutionMode.USER_FILE_WORKER, List.of(), null, null, null, null,
                RealMediaProfile.SupplierMode.REAL).withPrompts(
                        new FrozenPrompts(1, "worker-output-2", Map.of(), "Normal", "Hook", null, "3000"));
        assertThat(profile.supplierMode()).isEqualTo(RealMediaProfile.SupplierMode.REAL);
        var storedProfile = PlanningJson.encode(profile);
        when(profiles.find(9L)).thenReturn(storedProfile);
        when(requests.lock(9)).thenReturn(new ExecutionMapper.RequestRow(9, 7, "SHORTS", "v2-media-3",
                ProductionStatus.RUNNING, null, null, "user-worker", 4, true, false));
        var script = new ProductionPlanning.Script("en-US", List.of(new ProductionPlanning.Segment("s", "A ball rolls.",
                List.of())), List.of("s"), 5000, "test", "A ball rolls.");
        String scriptHash = PlanningJson.encode(script).hash();
        var input = new ProductionPlanning.ScenesInput(null, null,
                new ProductionPlanning.ResultRef(1, ProductionStage.SCRIPT, scriptHash), script);
        when(planning.scenesInput(9L)).thenReturn(input);
        when(requests.succeedStep(eq(9L), eq(90L), anyString())).thenReturn(1);

        var costly = scenesCandidate(31, scriptHash, 2);
        var affordable = scenesCandidate(32, scriptHash, 1);
        var fixed = PlanningJson.encode(input);
        var current = new WorkerExchange.Identity(1, recovered ? 33 : 32, 9, 90, ProductionStage.SCENES, 3, 4,
                fixed.hash(), "a".repeat(64));
        var draft = recovered ? null : new WorkerExchange.Draft(current, affordable.body(), affordable.draftHash());
        var verdict = recovered ? null : new WorkerExchange.Review(current, affordable.draftHash(),
                affordable.body(), affordable.reviewHash());
        var previousSpec = JSON.readValue(costly.body(), ProductionPlanning.SpecScenes.class).spec();
        var affordableSpec = JSON.readValue(affordable.body(), ProductionPlanning.SpecScenes.class).spec();
        when(media.minimumAttemptKrw(eq(profile), eq(script), eq(previousSpec), any()))
                .thenReturn(Optional.of(new BigDecimal("3000")), Optional.of(new BigDecimal("3001")));
        when(media.minimumAttemptKrw(eq(profile), eq(script), eq(affordableSpec), any()))
                .thenReturn(Optional.of(new BigDecimal("1550")));

        assertThat(worker.selectScenes(OWNER, fixed.json(), current, null, null, () -> {},
                (ignored, eligible) -> {
                    assertThat(eligible.test(costly)).isTrue();
                    return null; // First-pass candidate recorded before the increase, with a retry still available.
                }, () -> {})).isFalse();
        assertThat(worker.selectScenes(OWNER, fixed.json(), current, draft, verdict, () -> {},
                (reviewed, eligible) -> {
                    assertThat(reviewed).isEqualTo(verdict);
                    return List.of(costly, affordable).stream().filter(eligible).findFirst().orElseThrow();
                }, () -> {})).isTrue();
        verify(exchanges).selectScenes(OWNER, current, affordable.exchange(), affordable.draftHash(), affordable.reviewHash());
        verify(planning).applyWorker(OWNER, affordable.exchange(), ProductionStage.SCENES, fixed.json(),
                affordable.body(), validation);
    }

    private static WorkerStageAdoption.ScenesCandidate scenesCandidate(long exchange, String scriptHash, int shotCount) {
        var keys = List.of("s");
        var shots = java.util.stream.IntStream.range(0, shotCount)
                .mapToObj(i -> new ProductionSpec.Shot("shot-" + i, keys, "A ball", "The ball rolls",
                        List.of(), List.of(), 0))
                .toList();
        var spec = new ProductionSpec(scriptHash, "calm",
                List.of(new ProductionSpec.Scene("scene", "observe", keys, shots)), List.of(), List.of(), null, List.of());
        var scene = new ProductionPlanning.Scene("scene", 1, keys, 5000, "A ball rolls.", "A ball rolls.",
                "A ball", "STATIC", "CUT", "A ball rolls.");
        var intent = new DynamicScenePlan.Scene("scene", keys, 5000, DynamicScenePlan.Media.IMAGE_TO_VIDEO, List.of(),
                false, DynamicScenePlan.Priority.NORMAL, List.of());
        var encoded = PlanningJson.encode(new ProductionPlanning.SpecScenes("calm", List.of(scene),
                new DynamicScenePlan(1, List.of(intent)), spec));
        return new WorkerStageAdoption.ScenesCandidate(exchange, encoded.hash(), encoded.hash(), encoded.json());
    }
}
