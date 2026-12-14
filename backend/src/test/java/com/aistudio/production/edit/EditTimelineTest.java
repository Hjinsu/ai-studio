package com.aistudio.production.edit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.aistudio.production.edit.EditInput.Event;
import com.aistudio.production.edit.EditInput.EventStatus;
import com.aistudio.production.edit.EditInput.Shot;
import com.aistudio.production.edit.EditInput.Sound;
import com.aistudio.production.edit.EditPlan.ColorPreset;
import com.aistudio.production.edit.EditPlan.Framing;
import com.aistudio.production.edit.EditPlan.Kind;
import com.aistudio.production.edit.EditPlan.ShotEdit;
import com.aistudio.production.edit.EditPlan.SoundEdit;
import com.aistudio.production.edit.EditPlan.TransitionShape;
import com.aistudio.production.edit.EditTimeline.Skip;

/** The twelve cases of V2-05C design 7-5 (48 kHz, 30 fps, one frame = 1,600 samples), and the rules around them. */
class EditTimelineTest {
    private static final String HASH = "a".repeat(64);

    // ------------------------------------------------------------------ cases 1 to 6: frames
    @Test
    void case1FrontCutMovesTheEventEarlier() {
        assertThat(EditTimeline.frame(new Shot("A", 0, 150, 0, 0, 300), 30, 45)).isEqualTo(15);
    }

    @Test
    void case2ActionInTheCutEndHasNoFrame() {
        assertThat(EditTimeline.frame(new Shot("A", 0, 150, 0, 0, 300), 0, 170)).isNull();
    }

    @Test
    void case3ActionBeforeTheUsedPartHasNoFrame() {
        assertThat(EditTimeline.frame(new Shot("A", 0, 150, 0, 0, 300), 30, 10)).isNull();
    }

    @Test
    void case4EventsInsideATransitionAreOnTheWeakSideAndNotPlaced() {
        var first = new Shot("A", 0, 150, 0, 9, 200);
        var second = new Shot("B", 150, 300, 9, 0, 200);
        assertThat(EditTimeline.frame(first, 0, 152)).isEqualTo(152);
        assertThat(EditTimeline.frame(second, 0, 0)).isEqualTo(146);
        var input = input(List.of(first, second), List.of(new Event("a", "A", 152, EventStatus.CONFIRMED, false),
                new Event("b", "B", 0, EventStatus.CONFIRMED, false)), 480_000, hit(2_400, 48_000));
        var result = EditTimeline.place(input, plan(List.of(use("A", 0), use("B", 0)),
                List.of(sound("a", 0, 48_000), sound("b", 0, 48_000))));
        assertThat(result.placements()).isEmpty();
        assertThat(result.skipped()).extracting(EditTimeline.Skipped::reason).containsOnly(Skip.WEAK_SIDE);
    }

    @Test
    void case5OddTransitionSplitsItsFrames() {
        assertThat(new Shot("A", 0, 150, 0, 9, 200).need()).isEqualTo(155);
        assertThat(new Shot("B", 150, 300, 9, 0, 200).need()).isEqualTo(154);
    }

    @Test
    void case6TheEditNeverMovesShotBorders() {
        var shots = List.of(new Shot("A", 0, 150, 0, 0, 300), new Shot("B", 150, 300, 0, 0, 300));
        var input = input(shots, List.of(), 480_000, hit(0, 48_000));
        assertThat(EditPlanValidator.validate(input, 1, 1, plan(List.of(use("A", 60), use("B", 0)), List.of())))
                .isEmpty();
        assertThat(shots).extracting(Shot::startFrame).containsExactly(0, 150);
        assertThat(shots).extracting(Shot::endFrame).containsExactly(150, 300);
    }

    // ------------------------------------------------------------------ cases 7 to 12: samples
    @Test
    void case7EachConfirmedFootstepIsPlacedOnItsOwnFrame() {
        var shot = new Shot("A", 0, 150, 0, 0, 150);
        List<Event> steps = List.of(10, 25, 40, 55).stream()
                .map(f -> new Event("s" + f, "A", f, EventStatus.CONFIRMED, false)).toList();
        var result = EditTimeline.place(input(List.of(shot), steps, 480_000, hit(0, 9_600)),
                plan(List.of(use("A", 0)), steps.stream().map(e -> sound(e.id(), 0, 9_600)).toList()));
        assertThat(result.placements()).extracting(EditTimeline.Placement::startSample)
                .containsExactly(16_000L, 40_000L, 64_000L, 88_000L);
    }

    @Test
    void case8TheHitInsideTheFileLandsOnTheEvent() {
        assertThat(single(30, 2_400, 0, 24_000, 480_000).startSample()).isEqualTo(45_600);
    }

    @Test
    void case9AUsedPartStartingLaterShiftsTheStart() {
        assertThat(single(30, 2_400, 1_200, 24_000, 480_000).startSample()).isEqualTo(46_800);
    }

    @Test
    void case10ASoundBeforeTheStartIsCutAtItsFrontAndKeepsItsHit() {
        var placed = single(1, 4_800, 0, 24_000, 480_000);
        assertThat(placed.startSample()).isZero();
        assertThat(placed.offsetSamples()).isEqualTo(3_200);
        assertThat(placed.lengthSamples()).isEqualTo(20_800);
        assertThat(placed.startSample() + (4_800 - placed.offsetSamples())).isEqualTo(1_600); // e
    }

    @Test
    void case11ASoundPastTheEndIsCutAtItsEnd() {
        assertThat(single(299, 2_400, 1_200, 24_000, 480_000).lengthSamples()).isEqualTo(2_800);
    }

    @Test
    void case12AnEventWithoutATimeIsNotPlaced() {
        var shot = new Shot("A", 0, 300, 0, 0, 300);
        var result = EditTimeline.place(input(List.of(shot), List.of(new Event("x", "A", null, EventStatus.CONFIRMED,
                false)), 480_000, hit(2_400, 24_000)), plan(List.of(use("A", 0)), List.of(sound("x", 0, 24_000))));
        assertThat(result.placements()).isEmpty();
        assertThat(result.skipped()).extracting(EditTimeline.Skipped::reason).containsExactly(Skip.TIME_UNKNOWN);
    }

    // ------------------------------------------------------------------ rules around the cases
    @Test
    void uncertainEventsAndHitsOutsideTheUsedPartAreNotPlacedAndImportantOnesGoToAPerson() {
        var shot = new Shot("A", 0, 300, 0, 0, 300);
        var events = List.of(new Event("u", "A", 30, EventStatus.UNCERTAIN, false),
                new Event("o", "A", 30, EventStatus.CONFIRMED, false),
                new Event("i", "A", null, EventStatus.REFINED, true));
        var result = EditTimeline.place(input(List.of(shot), events, 480_000, hit(2_400, 24_000)),
                plan(List.of(use("A", 0)), List.of(sound("u", 0, 24_000), sound("o", 3_000, 1_000),
                        sound("i", 0, 24_000))));
        assertThat(result.placements()).isEmpty();
        assertThat(result.skipped()).extracting(EditTimeline.Skipped::reason)
                .containsExactly(Skip.NOT_CONFIRMED, Skip.IMPACT_OUTSIDE, Skip.IMPORTANT_NEEDS_PERSON);
        assertThat(result.needsPerson()).isTrue();
    }

    @Test
    void theValidatorRefusesWhatTheContractDoesNotAllow() {
        var shot = new Shot("A", 0, 150, 0, 0, 160);
        var input = input(List.of(shot), List.of(new Event("e", "A", 30, EventStatus.CONFIRMED, false)), 240_000,
                hit(2_400, 24_000));
        var good = plan(List.of(use("A", 10)), List.of(sound("e", 0, 24_000)));
        assertThat(EditPlanValidator.validate(input, 1, 1, good)).isEmpty();
        assertThat(EditPlanValidator.validate(input, 1, 2, good)).contains("identity");
        assertThat(EditPlanValidator.validate(new EditInput("b".repeat(64), input.shots(), input.events(),
                input.sounds(), input.candidates(), input.totalSamples()), 1, 1, good)).contains("inputSha256");
        var notOffered = new EditInput(HASH, input.shots(), input.events(), input.sounds(), java.util.Map.of(),
                input.totalSamples());
        assertThat(EditPlanValidator.validate(notOffered, 1, 1, good)).contains("sound snd was not offered for its event");
        assertThat(EditPlanValidator.validate(input, 1, 1, plan(List.of(use("A", 11)), List.of())))
                .contains("shot A use exceeds its clip");
        assertThat(EditPlanValidator.validate(input, 1, 1, plan(List.of(), List.of()))).contains("shots");
        assertThat(EditPlanValidator.validate(input, 1, 1,
                plan(List.of(use("A", Integer.MAX_VALUE)), List.of())))
                .contains("shot A use exceeds its clip");
        assertThat(EditPlanValidator.validate(input, 1, 1,
                plan(List.of(use("A", 0)), List.of(sound("e", Long.MAX_VALUE, 2)))))
                .contains("sound snd range");
        var unknown = new SoundEdit(Kind.FOLEY, "elsewhere", "e", null, 0, 100, -10, 0, false, "thud");
        assertThat(EditPlanValidator.validate(input, 1, 1, plan(List.of(use("A", 0)), List.of(unknown))))
                .anyMatch(error -> error.contains("not an offered candidate"));
        var loud = new SoundEdit(Kind.FOLEY, "snd", "e", null, 0, 24_000, 6, 0, false, "thud");
        assertThat(EditPlanValidator.validate(input, 1, 1, plan(List.of(use("A", 0)), List.of(loud))))
                .contains("sound snd gain");
        var twice = plan(List.of(use("A", 0)), List.of(sound("e", 0, 24_000), sound("e", 0, 12_000)));
        assertThat(EditPlanValidator.validate(input, 1, 1, twice)).contains("sound snd repeats a layer of its event");
        var foleyWithoutAction = new SoundEdit(Kind.FOLEY, "snd", null, new EditPlan.Anchor("A", 0), 0, 24_000, -10,
                0, false, "thud");
        assertThat(EditPlanValidator.validate(input, 1, 1, plan(List.of(use("A", 0)), List.of(foleyWithoutAction))))
                .contains("sound snd Foley belongs to an action");
        var addedTransition = new ShotEdit("A", 0, ColorPreset.NONE, Framing.FULL, TransitionShape.FADE, "fade out");
        assertThat(EditPlanValidator.validate(input, 1, 1, plan(List.of(addedTransition), List.of())))
                .contains("shot A transition");
    }

    @Test
    void backgroundMusicUsesOnlyTheDirectorsWindowsAndRepeatsTheSelectedFragment() {
        var shot = new Shot("A", 0, 100, 0, 0, 100);
        var sound = new Sound("bed", HASH, Kind.BGM, null, 96_000, -30, 0, true);
        var input = input(List.of(shot), List.of(), 160_000, sound);
        var bed = new SoundEdit(Kind.BGM, "bed", null, new EditPlan.Anchor("A", 0), 1600, 9600,
                -24, 0, true, "repeat the selected bed");
        var mix = new EditPlan.Mix(List.of(new EditPlan.Range(1, 3), new EditPlan.Range(7, 20)),
                EditPlan.Ducking.STRONG, List.of());
        var plan = new EditPlan(EditPlan.SCHEMA, 1, 1, HASH, List.of(use("A", 0)), List.of(bed), mix);
        var placed = EditTimeline.place(input, plan).placements();
        assertThat(placed).extracting(EditTimeline.Placement::startSample).containsExactly(1600L, 11200L);
        assertThat(placed).extracting(EditTimeline.Placement::lengthSamples).containsExactly(3200L, 20800L);
        assertThat(placed).extracting(EditTimeline.Placement::offsetSamples).containsOnly(1600L);
        assertThat(placed).extracting(EditTimeline.Placement::loopSamples).containsOnly(9600L);
        assertThat(placed).extracting(EditTimeline.Placement::loopPhase).containsOnly(1600L);
    }

    @Test
    void anUnplacedImportantEventNeedsAReviewUnlessTheEditRemovedIt() {
        var shot = new Shot("A", 0, 150, 0, 0, 160);
        var event = new Event("important-hit", "A", 4, EventStatus.REFINED, true);
        var input = input(List.of(shot), List.of(event), 240_000, hit(2400, 24_000));
        assertThat(EditTimeline.place(input, plan(List.of(use("A", 0)), List.of())).needsPerson()).isTrue();
        assertThat(EditTimeline.place(input, plan(List.of(use("A", 10)), List.of())).needsPerson()).isFalse();
    }

    // ------------------------------------------------------------------ helpers
    private static EditTimeline.Placement single(int eventFrame, long hit, long offset, long length, long total) {
        var shot = new Shot("A", 0, 300, 0, 0, 300);
        var result = EditTimeline.place(input(List.of(shot), List.of(new Event("x", "A", eventFrame,
                EventStatus.CONFIRMED, false)), total, hit(hit, 24_000)),
                plan(List.of(use("A", 0)), List.of(sound("x", offset, length))));
        assertThat(result.skipped()).isEmpty();
        return result.placements().getFirst();
    }

    private static Sound hit(long impact, long length) {
        return new Sound("snd", "c".repeat(64), Kind.FOLEY, impact, length, -20, 0);
    }

    private static EditInput input(List<Shot> shots, List<Event> events, long total, Sound sound) {
        var candidates = new java.util.HashMap<String, List<String>>();
        events.forEach(event -> candidates.put(event.id(), List.of(sound.id())));
        candidates.put(EditInput.EDIT_POINTS, List.of(sound.id()));
        return new EditInput(HASH, shots, events, List.of(sound), candidates, total);
    }

    private static ShotEdit use(String shot, int start) {
        return new ShotEdit(shot, start, ColorPreset.NONE, Framing.FULL, TransitionShape.CUT, "keeps the action");
    }

    private static SoundEdit sound(String event, long offset, long length) {
        return new SoundEdit(Kind.FOLEY, "snd", event, null, offset, length, -10, 0, false, "the hit of the action");
    }

    private static EditPlan plan(List<ShotEdit> shots, List<SoundEdit> sounds) {
        return new EditPlan(EditPlan.SCHEMA, 1, 1, HASH, shots, sounds,
                new EditPlan.Mix(List.of(), EditPlan.Ducking.STANDARD, List.of()));
    }
}
