package com.aistudio.production.worker;

import java.util.Map;
import java.util.List;
import java.util.Set;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.script.ScriptVerdict;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Technical planning contracts selected only by the frozen V8 expert pack. */
public final class WorkerV8Planning {
    public static final String VERSION = com.aistudio.production.content.ExpertPrompts.VERSION_8;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    record Criteria(int facts, int hook, int storytelling, int retention, int delivery, int originality, int channelFit) {
        Map<String, Integer> scores() {
            return Map.of("facts", facts, "hook", hook, "storytelling", storytelling, "retention", retention,
                    "delivery", delivery, "originality", originality, "channelFit", channelFit);
        }
    }

    record ScriptReview(ScriptVerdict.Word verdict, Criteria criteriaScores, List<String> blockingIssues,
            List<String> revisionRequests, List<String> suggestions) {}

    private WorkerV8Planning() {}

    public static Map<String, Object> schema(ProductionStage stage, boolean author) {
        if (stage == ProductionStage.SCENES) {
            return WorkerScenesAnswer.schema();
        }
        if (stage == ProductionStage.SCRIPT && !author) {
            return WorkerOutputContract.recordSchema(ScriptReview.class, Set.of(), Map.of());
        }
        return WorkerOutputContract.planningSchema(stage, author);
    }

    /** Keep the compact scene draft for independent review, then publish the established artifact format. */
    public static String assemble(ProductionStage stage, boolean author, JsonNode request, String payload,
            String draft, String engine) {
        if (stage == ProductionStage.SCENES) {
            if (author) {
                return WorkerScenesAnswer.canonical(payload);
            }
            var input = JSON.readValue(request.path("input").asString(), ProductionPlanning.ScenesInput.class);
            return PlanningJson.body(WorkerScenesAnswer.assemble(input, payload)).json();
        }
        if (stage == ProductionStage.SCRIPT && !author) {
            var input = JSON.readValue(request.path("input").asString(), ProductionPlanning.ScriptInput.class);
            String canonical = WorkerOutputContract.canonicalRecord(ScriptReview.class, Set.of(), payload);
            var review = JSON.readValue(canonical, ScriptReview.class);
            var scores = review.criteriaScores().scores();
            if (scores.entrySet().stream().anyMatch(score -> score.getValue() < 0
                    || score.getValue() > ScriptVerdict.MAXIMUM.get(score.getKey()))) {
                throw new IllegalArgumentException("Script criterion is outside its allowed range");
            }
            String reviewer = switch (engine) {
                case "CLAUDE" -> "claude";
                case "CODEX" -> "codex";
                default -> throw new IllegalArgumentException("Unknown script reviewer");
            };
            int score = scores.values().stream().mapToInt(Integer::intValue).sum();
            return PlanningJson.body(new ScriptVerdict(review.verdict(), score, scores, review.blockingIssues(),
                    review.revisionRequests(), review.suggestions(), reviewer, ScriptVerdict.POLICY_3,
                    CanonicalJson.sha256Hex(draft), input.researchRef().bodyHash())).json();
        }
        return payload;
    }
}
