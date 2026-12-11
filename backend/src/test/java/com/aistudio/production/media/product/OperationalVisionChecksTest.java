package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 2026-12-10 (V6): a shot without a character is checked for its purpose and quality, never a character identity. */
class OperationalVisionChecksTest {
    @Test
    void characterChecksApplyOnlyToShotsWithACharacter() {
        assertThat(OperationalVision.checks(true, true)).contains("CHARACTER_IDENTITY", "SCENE_MATCH");
        assertThat(OperationalVision.checks(true, false))
                .containsExactly("SCENE_MATCH", "DEFORMATION", "TEXT_OR_LOGOS", "COMPOSITION");
        assertThat(OperationalVision.checks(false, true)).contains("CHARACTER_CONSISTENCY", "SAMPLED_ACTION");
        assertThat(OperationalVision.checks(false, false))
                .containsExactly("START_IMAGE_MATCH", "SAMPLED_ACTION", "SAMPLED_ARTIFACTS");
    }
}
