package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aistudio.production.content.GuidancePacks;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.edit.EditTasks;

import tools.jackson.databind.json.JsonMapper;

class EditDirectorGuidanceTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final GuidancePacks.EditGuidance legacy = GuidancePacks.editGuidance("edit-director-guidance-1");

    @Test
    void resumesTheFrozenVersionAndUsesTheCurrentVersionForNewEdits() {
        var frozen = input(legacy.version(), legacy.text());
        assertThat(EditDirector.guidance(task(frozen.json(), frozen.hash()), json)).isEqualTo(legacy);
        assertThat(EditDirector.guidance(null, json).version()).isEqualTo("edit-director-guidance-2");
    }

    @Test
    void editSelectionIsBoundToTheRequestAndPreservesEditingPrinciples() {
        var expert = com.aistudio.production.content.ExpertPrompts.current();
        var guidance = EditDirector.guidance(null, expert, json);
        assertThat(guidance.version()).isEqualTo(expert.version());
        assertThat(guidance.text()).contains("Editing principles from the pinned video-editing skills",
                "REFINED or CONFIRMED", "Preserve narration");
        var frozen = input(guidance.version(), guidance.text());
        assertThat(EditDirector.guidance(task(frozen.json(), frozen.hash()), expert, json)).isEqualTo(guidance);
        assertBlocked(task(frozen.json(), frozen.hash()), "MEDIA_EDIT_GUIDANCE");
        var old = input(legacy.version(), legacy.text());
        assertThatThrownBy(() -> EditDirector.guidance(task(old.json(), old.hash()), expert, json))
                .isInstanceOf(MediaFailure.class);
    }

    @Test
    void blocksChangedInputsAndDoesNotSubstituteGuidance() {
        var frozen = input(legacy.version(), legacy.text());
        var changed = input(legacy.version(), legacy.text() + "changed");
        assertBlocked(task(changed.json(), frozen.hash()), "MEDIA_RENDER_INPUT_CHANGED");
        assertBlocked(task(changed.json(), changed.hash()), "MEDIA_EDIT_GUIDANCE");

        var unavailable = input("edit-director-guidance-999", legacy.text());
        assertBlocked(task(unavailable.json(), unavailable.hash()), "MEDIA_EDIT_GUIDANCE");
    }

    private static PlanningJson.Encoded input(String version, String text) {
        return PlanningJson.encode(Map.of("guidanceVersion", version, "guidance", text,
                "guidanceSha256", GuidancePacks.sha256(text)));
    }

    private static EditTasks.Task task(String input, String hash) {
        return new EditTasks.Task(1, 1, 1, input, hash, "APPLIED", null, null);
    }

    private void assertBlocked(EditTasks.Task task, String code) {
        assertThatThrownBy(() -> EditDirector.guidance(task, json))
                .isInstanceOfSatisfying(MediaFailure.class, failure -> {
                    assertThat(failure.kind()).isEqualTo(MediaFailure.Kind.BLOCKED);
                    assertThat(failure.code()).isEqualTo(code);
                });
    }
}
