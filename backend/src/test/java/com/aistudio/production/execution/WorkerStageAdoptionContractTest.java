package com.aistudio.production.execution;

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

import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.DiscoveryEvaluator;
import com.aistudio.production.contract.DiscoveryExecutionPort;
import com.aistudio.production.contract.PlanningExecutionPort;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.WorkerDiscoveryRequest;
import com.aistudio.production.contract.WorkerExchange;
import com.aistudio.production.discovery.DiscoveryFixtures;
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
}
