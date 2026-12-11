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
    void onlyTheNewAuthorOmitsDurationAndUsesAProgramCalculatedPlanEstimate() {
        var stage = ProductionStage.SCRIPT;
        var version = com.aistudio.production.content.ExpertPrompts.VERSION_8_3;
        assertThat(WorkerV8Planning.schema(stage, true, version).get("required").toString())
                .doesNotContain("estimatedDurationMs");
        assertThat(WorkerV8Planning.schema(stage, true).get("required").toString())
                .contains("estimatedDurationMs");
        var request = JSON.createObjectNode().put("instructionsVersion", version);
        var segment = new com.aistudio.production.contract.ProductionPlanning.Segment("s1", "What if light slowed?", List.of());
        String rule = com.aistudio.production.stage.SpeechTiming.RULE_VERSION;
        var answer = new WorkerV8Planning.ScriptAnswer("en-US", List.of(segment), List.of("s1"), rule, "A scenario");
        var submitted = PlanningJson.encode(answer).json();
        String assembled = WorkerV8Planning.assemble(stage, true, request, submitted, null, "CLAUDE");
        WorkerOutputContract.requireCanonical(stage, assembled);
        var script = JSON.readValue(assembled, com.aistudio.production.contract.ProductionPlanning.Script.class);
        assertThat(script.estimatedDurationMs()).isEqualTo(com.aistudio.production.stage.SpeechTiming.estimateMs(List.of(segment)));
        var unexpected = JSON.valueToTree(answer);
        ((tools.jackson.databind.node.ObjectNode) unexpected).put("estimatedDurationMs", 88_000);
        assertThatThrownBy(() -> WorkerV8Planning.assemble(stage, true, request, unexpected.toString(), null, "CLAUDE"))
                .isInstanceOf(WorkerOutputContract.Violation.class);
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
