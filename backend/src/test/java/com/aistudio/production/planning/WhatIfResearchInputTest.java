package com.aistudio.production.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.PlanningProvider;
import com.aistudio.production.contract.ProductionDiscovery.Mode;
import com.aistudio.production.contract.ProductionDiscovery.Response;
import com.aistudio.production.contract.ProductionPlanning.Snapshot;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.cost.ProductionCostService;
import com.aistudio.production.discovery.persistence.ProductionDiscoveryMapper;

import tools.jackson.databind.json.JsonMapper;

/**
 * V2-05C-WHATIF: what a Worker-adopted DISCOVER candidate hands to RESEARCH. Under the new contract the facts to check
 * arrive as the investigation plan, the premise arrives in the question and angle, and no unverified claim is passed.
 */
class WhatIfResearchInputTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    @SuppressWarnings("unchecked")
    void theSelectedCandidatesResearchQuestionsReachResearch() throws Exception {
        String raw;
        try (InputStream in = getClass().getResourceAsStream("/discovery/request2/candidates-whatif-v3.json")) {
            raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        var encoded = PlanningJson.encode(JSON.readValue(raw, Response.class));
        var results = mock(PlanningResultMapper.class);
        var discovery = mock(ProductionDiscoveryMapper.class);
        var cost = mock(ProductionCostService.class);
        var snapshot = new Snapshot(2, 3, 4, "a".repeat(64), 1, "b".repeat(64), "en-US", null, null, null, null, 50);
        when(results.fixedInput(2, ProductionStage.RESEARCH)).thenReturn(null);
        when(results.snapshot(2)).thenReturn(snapshot);
        when(discovery.read(2)).thenReturn(new ProductionDiscoveryMapper.Batch(Mode.AUTO, 8, 1, "[]", null, null, 2,
                "AUTO"));
        when(discovery.generated(2)).thenReturn(new ProductionDiscoveryMapper.Generated(null, encoded.json(),
                encoded.hash(), 12L, true));
        var service = new PlanningExecutionService(results, discovery, cost,
                (ObjectProvider<PlanningProvider>) mock(ObjectProvider.class), JSON);

        var input = service.researchInput(2);
        var ice = JSON.readValue(raw, Response.class).candidates().get(1);
        assertThat(input.candidateId()).isEqualTo(2);
        assertThat(input.discoveryHash()).isEqualTo(encoded.hash());
        assertThat(input.question()).isEqualTo("What happens to a pond if ice sinks instead of floating?");
        assertThat(input.angle()).isEqualTo(ice.angle()).startsWith("Suppose solid ice were denser");
        assertThat(input.investigationPlan()).isEqualTo(ice.evidencePlan()).hasSize(3);
        assertThat(input.investigationPlan()).extracting(plan -> plan.searchQuestion()).contains(
                "Why is ice less dense than liquid water and how does hydrogen bonding explain it?",
                "How does the density of water change between freezing and four degrees Celsius?");
        assertThat(input.unverifiedClaims()).isEmpty();
        assertThat(input.version().providerVersion()).isEqualTo("subscription-worker-1");
        verifyNoInteractions(cost);
    }
}
