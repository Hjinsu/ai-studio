package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.contract.ProductionSpec.Character;
import com.aistudio.production.contract.ProductionSpec.Scene;
import com.aistudio.production.contract.ProductionSpec.Shot;
import com.aistudio.production.contract.ProductionSpec.View;

/** I-RV-04: from the specification to the shot plan, a merge never drops what a character was approved to do. */
class AttemptShotMergeTest {
    private static final int R = 48_000;

    @Test
    void aShortShotWithItsOwnActionIsHeldAndOneWithTheSameActionMerges() {
        assertThatThrownBy(() -> plan("drops the cup", "looks at it"))
                .isInstanceOfSatisfying(MediaFailure.class, e -> assertThat(e.code()).isEqualTo("MEDIA_SHOT_PLAN_INSUFFICIENT"));
        assertThatThrownBy(() -> plan("drops the cup", null)).isInstanceOf(MediaFailure.class);
        assertThat(plan("looks at it", "looks at it ").shots()).singleElement()
                .satisfies(s -> assertThat(s.mergedFrom()).containsExactly("A1"));
        assertThat(plan(null, "looks at it").shots()).singleElement()
                .satisfies(s -> assertThat(s.id()).isEqualTo("A2"));
    }

    private static ShotTimeline.Plan plan(String first, String second) {
        Shot a1 = shot("A1", "s0", first);
        Shot a2 = shot("A2", "s1", second);
        var spec = new ProductionSpec("h", null, List.of(new Scene("A", "p", List.of("s0", "s1"), List.of(a1, a2))), null,
                null, null, null);
        var scenes = spec.scenes().stream().map(s -> new ShotTimeline.Scene(s.id(), s.segmentIds(), s.shots().stream()
                .map(shot -> new ShotTimeline.Shot(shot.id(), shot.segmentIds(), 0, AttemptMediaWork.musts(spec, shot)))
                .toList())).toList();
        var alignment = new MeasuredAlignment(2, R, 3L * R, "p", "s", List.of(
                new MeasuredAlignment.Segment("s0", 0, 9_600, null, null),
                new MeasuredAlignment.Segment("s1", 9_600, 3L * R, 9_590L, 9_610L)));
        return ShotTimeline.plan(alignment, scenes, List.of(),
                new ShotTimeline.Inputs("1".repeat(64), "2".repeat(64), "3".repeat(64), "4".repeat(64), 0));
    }

    private static Shot shot(String id, String segment, String action) {
        return new Shot(id, List.of(segment), "image", "video",
                List.of(new Character("NOVA", "1.0", View.FRONT, "stands", action)), List.of(), 0);
    }
}
