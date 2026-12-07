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
}
