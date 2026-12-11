package com.aistudio.production.localworker;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class VisionTasksTest {
    @Test
    void bindsVerdictToTheManifestAndDoesNotAllowAFalseOverallPass() {
        String hash = "a".repeat(64);
        var input = new VisionTasks.Input(VisionTasks.SCHEMA, "vision-model", "QC", "FINAL", hash,
                List.of("VISUAL"), List.of("AUDIO", "CONTINUOUS_MOTION"), Map.of(),
                List.of(new VisionTasks.Attachment("image-00.jpg", "b".repeat(64), 800)));
        assertThat(VisionTasks.valid(input, hash, new VisionTasks.Result(VisionTasks.SCHEMA, hash, "PASS",
                Map.of("VISUAL", "PASS"), "No sampled visual artifact"))).isTrue();
        assertThat(VisionTasks.valid(input, hash, new VisionTasks.Result(VisionTasks.SCHEMA, "c".repeat(64), "PASS",
                Map.of("VISUAL", "PASS"), "Other input"))).isFalse();
        assertThat(VisionTasks.valid(input, hash, new VisionTasks.Result(VisionTasks.SCHEMA, hash, "PASS",
                Map.of("VISUAL", "UNCERTAIN"), "Unable to determine"))).isFalse();
        assertThat(VisionTasks.valid(input, hash, new VisionTasks.Result(VisionTasks.SCHEMA, hash, "PASS",
                Map.of("VISUAL", "PASS", "AUDIO", "PASS"), "Unsupported audio claim"))).isFalse();
    }
    /**
     * Claude-only Vision (no approved Codex Vision model): the input records Claude's approved model and stays eligible;
     * a task recorded for another model or another approved policy is not run.
     */
    @Test
    void withOnlyClaudeApprovedTheInputCarriesClaudesModelAndStaysEligible() {
        var approvals = org.mockito.Mockito.mock(RealWorkerApprovals.class);
        String policy = "p".repeat(64);
        org.mockito.Mockito.when(approvals.visionModel(AiEngines.CLAUDE)).thenReturn("claude-sonnet-5-5");
        org.mockito.Mockito.when(approvals.feature(org.mockito.ArgumentMatchers.anyLong())).thenReturn(new RealWorkerApprovals.Feature(
                RealWorkerApprovals.Level.L2, 3, policy, java.time.Instant.now().plusSeconds(600), true, List.of("CLAUDE")));
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        var tasks = new VisionTasks(null, json, approvals, null, null, null, "", "exchange");
        for (String model : List.of("claude-sonnet-5-5", "codex-model")) {
            for (String recorded : List.of(policy, "q".repeat(64))) {
                var input = new VisionTasks.Input(VisionTasks.SCHEMA, model, "QC", "FINAL", "a".repeat(64),
                        List.of("VISUAL"), List.of(), Map.of("executionPolicySha256", recorded),
                        List.of(new VisionTasks.Attachment("image-00.jpg", "b".repeat(64), 800)));
                var encoded = com.aistudio.production.contract.PlanningJson.encode(input);
                assertThat(tasks.eligible(new VisionTasks.Task(1, 1, encoded.hash(), encoded.json(), null)))
                        .as(model + " " + recorded).isEqualTo(model.startsWith("claude") && recorded.equals(policy));
            }
        }
        org.mockito.Mockito.when(approvals.visionModel(AiEngines.CLAUDE)).thenReturn(null);
        var input = new VisionTasks.Input(VisionTasks.SCHEMA, "claude-sonnet-5-5", "QC", "FINAL", "a".repeat(64),
                List.of("VISUAL"), List.of(), Map.of("executionPolicySha256", policy),
                List.of(new VisionTasks.Attachment("image-00.jpg", "b".repeat(64), 800)));
        var encoded = com.aistudio.production.contract.PlanningJson.encode(input);
        assertThat(tasks.eligible(new VisionTasks.Task(1, 1, encoded.hash(), encoded.json(), null))).isFalse();
    }
}
