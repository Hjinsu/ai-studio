package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.DynamicScenePlan.Media;
import com.aistudio.production.contract.DynamicScenePlan.Priority;
import com.aistudio.production.media.product.MediaPlanner.Prices;
import com.aistudio.production.media.product.MediaPlanner.SceneInput;
import com.aistudio.production.media.product.MediaPlanner.Status;

class MediaPlannerTest {
    static final Prices PRICES = new Prices(new BigDecimal("6"), Map.of(5, new BigDecimal("463")), false);

    static SceneInput scene(String id, Media media, List<Media> alternatives, boolean motion, Priority priority,
            String direction, int ms) {
        var intent = new DynamicScenePlan.Scene(id, List.of("seg-" + id), ms, media, alternatives, motion, priority, List.of());
        return new SceneInput(intent, Direction.parse(direction, null), ms);
    }

    @Test
    void directionTagsAreParsedStrictlyAndUnsupportedEditsAreFindings() {
        var d = Direction.parse("[CLOSE_UP][PUSH_IN][DROP][FREEZE_HIT][IMPACT_FLASH][T_WHIP] 머그가 떨어진다", null);
        assertThat(d.shot()).isEqualTo(Direction.Shot.CLOSE_UP);
        assertThat(d.camera()).isEqualTo(Direction.Camera.PUSH_IN);
        assertThat(d.subject()).isEqualTo(Direction.Subject.DROP);
        assertThat(d.edits()).containsExactly(Direction.Edit.FREEZE_HIT);
        assertThat(d.effects()).containsExactly(Direction.Effect.IMPACT_FLASH);
        assertThat(d.transition()).isEqualTo(Direction.Transition.WHIP);
        assertThat(d.text()).isEqualTo("머그가 떨어진다");
        assertThat(d.findings()).isEmpty();
        assertThat(d.needsSprite()).isTrue();

        var bad = Direction.parse("[SPEED_RAMP][PUSH_IN][PULL_OUT][LASER] text [WIDE]", "slow fade");
        assertThat(bad.findings()).containsExactlyInAnyOrder("DIRECTION_UNSUPPORTED_SPEED_RAMP",
                "DIRECTION_CONFLICT_CAMERA", "DIRECTION_UNKNOWN_TAG");
        assertThat(bad.camera()).isEqualTo(Direction.Camera.PUSH_IN);
        assertThat(bad.shot()).isEqualTo(Direction.Shot.MEDIUM); // tags after free text are text, not directives
        assertThat(bad.transition()).isEqualTo(Direction.Transition.FADE);
        assertThat(bad.edits()).isEmpty();
        assertThat(Direction.parse(null, null).camera()).isEqualTo(Direction.Camera.STATIC);
        assertThat(Direction.Camera.ORBIT.realization).isEqualTo(Direction.Realization.PROMPT);
    }

    @Test
    void preferredMediaIsKeptWhenTheBudgetAllows() {
        var plan = MediaPlanner.plan(List.of(
                scene("s1", Media.IMAGE_TO_VIDEO, List.of(Media.IMAGE), true, Priority.CRITICAL, "[STATIC]", 4_800),
                scene("s2", Media.IMAGE, List.of(), false, Priority.NORMAL, "[PUSH_IN]", 12_000),
                scene("s3", Media.PROCEDURAL_ANIMATION, List.of(), true, Priority.NORMAL, "[WIDE][BOUNCE]", 14_000),
                scene("s4", Media.IMAGE_TO_VIDEO, List.of(), true, Priority.CRITICAL, "[SLOW_MOTION]", 9_000),
                scene("s5", Media.IMAGE, List.of(), false, Priority.OPTIONAL, "", 8_000)), PRICES, new BigDecimal("2900"));
        assertThat(plan.status()).isEqualTo(Status.READY);
        assertThat(plan.choices()).extracting(MediaPlanner.Choice::media).containsExactly(Media.IMAGE_TO_VIDEO,
                Media.IMAGE, Media.PROCEDURAL_ANIMATION, Media.IMAGE_TO_VIDEO, Media.IMAGE);
        var first = plan.choices().getFirst();
        assertThat(first.freezeMs()).isZero();
        assertThat(first.stillTailMs()).isZero();
        var slow = plan.choices().get(3);
        assertThat(slow.slowFactor()).isEqualTo(1.8);
        assertThat(slow.stillTailMs()).isZero();
        assertThat(plan.choices().get(2).images()).isEqualTo(2);
        assertThat(plan.totalKrw()).isEqualByComparingTo("962"); // 469 + 6 + 12 + 469 + 6
    }

    @Test
    void longScenesWithoutSlowMotionUseAShortFreezeThenAStillTail() {
        var plan = MediaPlanner.plan(List.of(
                scene("s1", Media.IMAGE_TO_VIDEO, List.of(), true, Priority.CRITICAL, "", 6_200),
                scene("s2", Media.IMAGE_TO_VIDEO, List.of(), true, Priority.CRITICAL, "", 9_000),
                scene("s3", Media.IMAGE, List.of(), false, Priority.NORMAL, "", 30_000)), PRICES, new BigDecimal("3000"));
        assertThat(plan.status()).isEqualTo(Status.READY);
        assertThat(plan.choices().get(0).freezeMs()).isEqualTo(1_200);
        assertThat(plan.choices().get(0).stillTailMs()).isZero();
        assertThat(plan.choices().get(1).freezeMs()).isEqualTo(1_500);
        assertThat(plan.choices().get(1).stillTailMs()).isEqualTo(2_500);
    }

    @Test
    void budgetDowngradesLowestPriorityFirstAndKeepsMotionRequirements() {
        var scenes = List.of(
                scene("hook", Media.IMAGE_TO_VIDEO, List.of(), true, Priority.CRITICAL, "", 5_000),
                scene("gag", Media.IMAGE_TO_VIDEO, List.of(Media.PROCEDURAL_ANIMATION), true, Priority.NORMAL,
                        "[DROP]", 10_000),
                scene("aside", Media.IMAGE_TO_VIDEO, List.of(Media.IMAGE), false, Priority.OPTIONAL, "", 10_000),
                scene("end", Media.IMAGE_TO_VIDEO, List.of(Media.IMAGE), false, Priority.CRITICAL, "", 20_000));
        var plan = MediaPlanner.plan(scenes, PRICES, new BigDecimal("1000"));
        assertThat(plan.status()).isEqualTo(Status.READY);
        assertThat(plan.choices()).extracting(MediaPlanner.Choice::media).containsExactly(Media.IMAGE_TO_VIDEO,
                Media.PROCEDURAL_ANIMATION, Media.IMAGE, Media.IMAGE_TO_VIDEO);
        assertThat(plan.choices().get(1).downgraded()).isTrue();
        assertThat(plan.choices().get(1).subjectMotion()).isTrue();
        assertThat(plan.choices().get(2).downgraded()).isTrue();
        assertThat(plan.totalKrw()).isLessThanOrEqualTo(new BigDecimal("1000"));
    }

    @Test
    void holdsBeforeDispatchWhenNothingAcceptableFits() {
        var motion = List.of(
                scene("hook", Media.IMAGE_TO_VIDEO, List.of(Media.IMAGE), true, Priority.CRITICAL, "[PUSH_IN]", 20_000),
                scene("rest", Media.IMAGE, List.of(), false, Priority.NORMAL, "", 25_000));
        var unsatisfied = MediaPlanner.plan(motion, PRICES, new BigDecimal("100"));
        assertThat(unsatisfied.status()).isEqualTo(Status.HOLD);
        assertThat(unsatisfied.reasons()).containsExactly("BUDGET_NO_FIT");

        var t2vOnly = List.of(scene("hook", Media.TEXT_TO_VIDEO, List.of(), true, Priority.CRITICAL, "[PUSH_IN]", 20_000),
                scene("rest", Media.IMAGE, List.of(), false, Priority.NORMAL, "", 25_000));
        var disabled = MediaPlanner.plan(t2vOnly, PRICES, new BigDecimal("3000"));
        assertThat(disabled.status()).isEqualTo(Status.HOLD);
        assertThat(disabled.reasons()).containsExactly("MOTION_UNSATISFIABLE:hook");

        var shortNarration = MediaPlanner.plan(List.of(scene("a", Media.IMAGE, List.of(), false, Priority.NORMAL, "",
                30_000)), PRICES, new BigDecimal("3000"));
        assertThat(shortNarration.reasons()).containsExactly("NARRATION_OUT_OF_RANGE");
        assertThat(MediaPlanner.plan(List.of(scene("a", Media.IMAGE, List.of(), false, Priority.NORMAL, "", 31_000),
                scene("b", Media.IMAGE, List.of(), false, Priority.NORMAL, "", 30_000)), PRICES, new BigDecimal("3000")).status()).isEqualTo(Status.HOLD);
    }
}
