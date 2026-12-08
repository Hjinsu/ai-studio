package com.aistudio.production.localworker;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;

import com.aistudio.production.localworker.AiEngines.Mode;

class AiEnginesTest {
    private static final String STAGE = LocalWorkerHub.STAGE;
    private static final String AUTHOR = AiEngines.AUTHOR_SLOT;
    private static final String REVIEW = AiEngines.REVIEW_SLOT;

    private static String choose(Mode mode, String slot, String kind, String... available) {
        Set<String> usable = Set.of(available);
        return AiEngines.choose(mode, slot, kind, usable::contains);
    }

    @Test
    void autoPrefersClaudeAuthoringAndCodexReviewingAndFallsBackToTheOtherAi() {
        // both available: Claude authors, Codex reviews
        assertThat(choose(Mode.AUTO, AUTHOR, STAGE, "CLAUDE", "CODEX")).isEqualTo("CLAUDE");
        assertThat(choose(Mode.AUTO, REVIEW, STAGE, "CLAUDE", "CODEX")).isEqualTo("CODEX");
        // only Claude: Claude authors and reviews
        assertThat(choose(Mode.AUTO, AUTHOR, STAGE, "CLAUDE")).isEqualTo("CLAUDE");
        assertThat(choose(Mode.AUTO, REVIEW, STAGE, "CLAUDE")).isEqualTo("CLAUDE");
        // only Codex: Codex authors and reviews
        assertThat(choose(Mode.AUTO, AUTHOR, STAGE, "CODEX")).isEqualTo("CODEX");
        assertThat(choose(Mode.AUTO, REVIEW, STAGE, "CODEX")).isEqualTo("CODEX");
        // neither: nothing runs and the request waits
        assertThat(choose(Mode.AUTO, AUTHOR, STAGE)).isNull();
        assertThat(choose(Mode.AUTO, REVIEW, STAGE)).isNull();
    }

    @Test
    void fixedModesNeverRunAnotherAi() {
        assertThat(choose(Mode.HYBRID, AUTHOR, STAGE, "CLAUDE", "CODEX")).isEqualTo("CLAUDE");
        assertThat(choose(Mode.HYBRID, REVIEW, STAGE, "CLAUDE", "CODEX")).isEqualTo("CODEX");
        assertThat(choose(Mode.HYBRID, REVIEW, STAGE, "CLAUDE")).isNull();
        assertThat(choose(Mode.HYBRID, AUTHOR, STAGE, "CODEX")).isNull();
        assertThat(choose(Mode.CLAUDE_ONLY, REVIEW, STAGE, "CLAUDE", "CODEX")).isEqualTo("CLAUDE");
        assertThat(choose(Mode.CLAUDE_ONLY, AUTHOR, STAGE, "CODEX")).isNull();
        assertThat(choose(Mode.CODEX_ONLY, AUTHOR, STAGE, "CLAUDE", "CODEX")).isEqualTo("CODEX");
        assertThat(choose(Mode.CODEX_ONLY, REVIEW, STAGE, "CLAUDE")).isNull();
    }

    @Test
    void visionRunsOnlyOnTheAiWhoseImageInputWasVerified() {
        assertThat(choose(Mode.AUTO, REVIEW, VisionTasks.KIND, "CLAUDE", "CODEX")).isEqualTo("CODEX");
        assertThat(choose(Mode.AUTO, REVIEW, VisionTasks.KIND, "CLAUDE")).isNull();
        assertThat(choose(Mode.CLAUDE_ONLY, REVIEW, VisionTasks.KIND, "CLAUDE", "CODEX")).isNull();
        assertThat(choose(Mode.AUTO, AUTHOR, LocalWorkerHub.EDIT, "CODEX")).isEqualTo("CODEX");
        assertThat(AiEngines.capable("CLAUDE", VisionTasks.KIND)).isFalse();
        assertThat(AiEngines.capable("CLAUDE", LocalWorkerHub.EDIT)).isTrue();

        // once Claude Vision is approved (its own model and trial evidence), Vision follows the mode like any review
        java.util.function.Predicate<String> both = engine -> true;
        java.util.function.Predicate<String> claudeOnly = "CLAUDE"::equals;
        java.util.function.Predicate<String> any = engine -> true;
        assertThat(AiEngines.choose(Mode.AUTO, REVIEW, VisionTasks.KIND, any, both)).isEqualTo("CODEX");
        assertThat(AiEngines.choose(Mode.AUTO, REVIEW, VisionTasks.KIND, "CLAUDE"::equals, both)).isEqualTo("CLAUDE");
        assertThat(AiEngines.choose(Mode.CLAUDE_ONLY, REVIEW, VisionTasks.KIND, any, both)).isEqualTo("CLAUDE");
        // Codex without its own approved Vision model is not used even when available
        assertThat(AiEngines.choose(Mode.AUTO, REVIEW, VisionTasks.KIND, any, claudeOnly)).isEqualTo("CLAUDE");
        assertThat(AiEngines.choose(Mode.CODEX_ONLY, REVIEW, VisionTasks.KIND, any, claudeOnly)).isNull();
        assertThat(AiEngines.choose(Mode.AUTO, REVIEW, VisionTasks.KIND, "CODEX"::equals, claudeOnly)).isNull();
        assertThat(AiEngines.capable("CLAUDE", VisionTasks.KIND, claudeOnly)).isTrue();
    }
}
