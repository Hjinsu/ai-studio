package com.aistudio.production.worker;

import java.util.List;
import java.util.Map;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionPlanning.ResultRef;
import com.aistudio.production.contract.ProductionPlanning.ScriptInput;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.script.ScriptVerdict;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkerV8PlanningTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String HASH = "b".repeat(64);
    private static final String DRAFT = "{\"script\":\"fixed draft\"}";
    private static final String REVIEW = """
            {"verdict":"PASS","criteriaScores":{"facts":25,"hook":20,"storytelling":15,"retention":15,
             "delivery":10,"originality":10,"channelFit":5},"blockingIssues":[],"revisionRequests":[],"suggestions":[]}
            """;

    @Test
    void assemblesReviewScoreAndBindsItToTheInputAndActualReviewer() {
        var verdict = JSON.readValue(WorkerV8Planning.assemble(ProductionStage.SCRIPT, false,
                request(), REVIEW, DRAFT, "CLAUDE"), ScriptVerdict.class);
        assertThat(verdict.score()).isEqualTo(100);
        assertThat(verdict.reviewer()).isEqualTo("claude");
        assertThat(verdict.reviewedScriptHash()).isEqualTo(CanonicalJson.sha256Hex(DRAFT));
        assertThat(verdict.evidenceHash()).isEqualTo(HASH);
        assertThat(WorkerV8Planning.schema(ProductionStage.SCRIPT, false).get("required").toString())
                .doesNotContain("reviewer", "evidenceHash", "reviewedScriptHash");
    }

    @Test
    void rejectsOutOfRangeCriteriaAndSuppliedMetadata() {
        assertThatThrownBy(() -> WorkerV8Planning.assemble(ProductionStage.SCRIPT, false,
                request(), REVIEW.replace("25", "26"), DRAFT, "CODEX"))
                .hasMessageContaining("allowed range");
        assertThatThrownBy(() -> WorkerV8Planning.assemble(ProductionStage.SCRIPT, false,
                request(), REVIEW.replace("\"verdict\"", "\"score\":100,\"verdict\""), DRAFT, "CODEX"))
                .isInstanceOf(WorkerOutputContract.Violation.class);
    }

    @Test
    void publishedSchemasMatchTheWorkerContracts() throws java.io.IOException {
        var directory = java.nio.file.Path.of("../docs/api/worker-v8");

        for (var entry : Map.of(
                "scenes.schema.json", WorkerV8Planning.schema(ProductionStage.SCENES, true),
                "script-review.schema.json", WorkerV8Planning.schema(ProductionStage.SCRIPT, false)).entrySet()) {
            assertThat(JSON.readTree(java.nio.file.Files.readString(directory.resolve(entry.getKey()))))
                    .isEqualTo(JSON.valueToTree(entry.getValue()));
        }
    }

    private static tools.jackson.databind.JsonNode request() {
        var input = new ScriptInput(null, null, new ResultRef(1L, ProductionStage.RESEARCH, HASH), null, List.of());
        return JSON.valueToTree(Map.of("input", PlanningJson.encode(input).json()));
    }
}
