package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.aistudio.production.media.product.ShotTimeline.Inputs;
import com.aistudio.production.media.product.ShotTimeline.Pause;
import com.aistudio.production.media.product.ShotTimeline.Plan;
import com.aistudio.production.media.product.ShotTimeline.PlannedShot;
import com.aistudio.production.media.product.ShotTimeline.Scene;
import com.aistudio.production.media.product.ShotTimeline.Shot;

class ShotTimelineTest {
    @Test
    void actionBucketIncludesFrozenMargin() {
        var action = new com.aistudio.production.contract.ProductionSpec.Action("drop", "up", "down", 148,
                "wide", List.of());
        var shot = new com.aistudio.production.contract.ProductionSpec.Shot("one", List.of("e"), "arm",
                "drops", List.of(), List.of(), 0, action);
        var scene = new com.aistudio.production.contract.ProductionSpec.Scene("s", "drop", List.of("e"), List.of(shot));
        var spec = new com.aistudio.production.contract.ProductionSpec("script", "comic", List.of(scene),
                List.of(), List.of(), null, List.of());
        assertThat(ShotTimeline.actions(spec, "hash", 0).clipSeconds()).isEqualTo(5);
        assertThat(ShotTimeline.actions(spec, "hash", 5).clipSeconds()).isEqualTo(10);
        assertThatThrownBy(() -> ShotTimeline.actions(spec, "hash", 30)).isInstanceOf(IllegalArgumentException.class);
    }

    private static final int R = 48_000;
    private static final Inputs INPUTS = new Inputs("1".repeat(64), "2".repeat(64), "3".repeat(64), "4".repeat(64), 0);

    @ParameterizedTest
    @CsvSource({"4900,147,5", "4950,149,5", "5000,150,5", "5100,153,10", "9900,297,10", "9950,299,10", "10000,300,10"})
    void bucketsFollowTheFramesAtBothSampleRates(long ms, int frames, int bucket) {
        for (int rate : new int[] {24_000, R}) {
            var plan = ShotTimeline.plan(alignment(rate, ms * rate / 1000), List.of(scene("A", shot("A1", 0, "s0"))),
                    List.of(), INPUTS);
            assertThat(plan.shots()).singleElement().satisfies(s -> {
                assertThat(s.need()).isEqualTo(frames);
                assertThat(s.bucketSeconds()).isEqualTo(bucket);
            });
        }
    }

    @Test
    void anOversizedShotIsHeldAndNeverSplitAutomatically() {
        assertHold("MEDIA_SHOT_PLAN_INSUFFICIENT", () -> ShotTimeline.plan(alignment(R, 10_100L * 48),
                List.of(scene("A", shot("A1", 0, "s0"))), List.of(), INPUTS));
    }

    @Test
    void declaredSegmentsDecideTheBoundariesAndOneSharedSegmentIsSplitEvenly() {
        assertThat(needs(ShotTimeline.plan(alignment(R, 4 * R, 14 * R), List.of(scene("A", shot("A1", 0, "s0"),
                shot("A2", 0, "s1"))), List.of(), INPUTS))).containsExactly(120, 300);
        var even = ShotTimeline.plan(alignment(R, 7 * R, 14 * R), List.of(scene("A", shot("A1", 0, "s0"),
                shot("A2", 0, "s1"))), List.of(), INPUTS);
        assertThat(needs(even)).containsExactly(210, 210);
        assertThat(even.clipSeconds()).isEqualTo(20);
        assertThat(needs(ShotTimeline.plan(alignment(R, 14 * R), List.of(scene("A", shot("A1", 0, "s0"),
                shot("A2", 0, "s0"))), List.of(), INPUTS))).containsExactly(210, 210);
        // gaps, reversed order and segments of another scene are refused
        assertHold("MEDIA_SHOT_PLAN_INSUFFICIENT", () -> ShotTimeline.plan(alignment(R, 4 * R, 8 * R),
                List.of(new Scene("A", List.of("s0", "s1"), List.of(shot("A1", 0, "s1"), shot("A2", 0, "s0")))), List.of(),
                INPUTS));
        assertHold("MEDIA_ALIGNMENT_INVALID", () -> ShotTimeline.plan(alignment(R, 4 * R, 8 * R),
                List.of(scene("A", shot("A1", 0, "s0"))), List.of(), INPUTS));
    }

    @Test
    void absoluteBoundariesAlwaysAddUp() {
        var plan = ShotTimeline.plan(alignment(R, 76_000, 157_000, 347_800), List.of(scene("A", shot("A1", 0, "s0"),
                shot("A2", 0, "s1")), scene("B", shot("B1", 0, "s2"))), List.of(), INPUTS);
        assertThat(needs(plan)).containsExactly(48, 50, 119);
        assertThat(plan.frames()).isEqualTo(217);
        var random = new Random(7);
        for (int i = 0; i < 2_000; i++) {
            int n = random.nextInt(2, 12);
            long[] ends = new long[n];
            List<Scene> scenes = new ArrayList<>();
            long at = 0;
            for (int k = 0; k < n; k++) {
                ends[k] = at += random.nextLong(R * 3L / 2, 9L * R);
                scenes.add(scene("S" + k, shot("S" + k + "#1", 0, "s" + k)));
            }
            var any = ShotTimeline.plan(alignment(R, ends), scenes, List.of(), INPUTS);
            assertThat(any.shots().stream().mapToInt(PlannedShot::frames).sum()).isEqualTo(any.frames());
        }
    }

    @Test
    void transitionsOverlapWithTheOddFrameOnTheEarlierShotAndCannotCoverAShot() {
        var plan = ShotTimeline.plan(alignment(R, 4 * R, 8 * R), List.of(scene("A", shot("A1", 9, "s0")),
                scene("B", shot("B1", 0, "s1"))), List.of(), INPUTS);
        assertThat(needs(plan)).containsExactly(125, 124);
        assertThat(plan.frames()).isEqualTo(240);
        // the overlap may push a shot into the longer bucket
        assertThat(ShotTimeline.plan(alignment(R, 5 * R, 9 * R), List.of(scene("A", shot("A1", 8, "s0")),
                scene("B", shot("B1", 0, "s1"))), List.of(), INPUTS).shots().getFirst().bucketSeconds()).isEqualTo(10);
        assertHold("MEDIA_SHOT_PLAN_INSUFFICIENT", () -> ShotTimeline.plan(alignment(R, 4 * R, 4 * R + 25 * 1600,
                8 * R + 25 * 1600), List.of(scene("A", shot("A1", 30, "s0")), scene("B", shot("B1", 30, "s1")),
                        scene("C", shot("C1", 0, "s2"))), List.of(), INPUTS));
    }

    @Test
    void aShortShotJoinsItsNeighbourAndKeepsTheNeighboursPlan() {
        var plan = ShotTimeline.plan(alignment(R, 9_600, 3 * R), List.of(scene("A", shot("A1", 0, "s0"),
                shot("A2", 4, "s1"))), List.of(), INPUTS);
        assertThat(plan.shots()).singleElement().satisfies(s -> {
            assertThat(s.id()).isEqualTo("A2");
            assertThat(s.need()).isEqualTo(90);
            assertThat(s.segmentIds()).containsExactly("s0", "s1");
            assertThat(s.mergedFrom()).containsExactly("A1");
        });
        var tail = ShotTimeline.plan(alignment(R, 3 * R, 3 * R + 9_600, 7 * R), List.of(scene("A", shot("A1", 3, "s0"),
                shot("A2", 8, "s1")), scene("B", shot("B1", 0, "s2"))), List.of(), INPUTS);
        assertThat(tail.shots().getFirst().mergedFrom()).containsExactly("A2");
        assertThat(tail.shots().getFirst().overlapAfter()).isEqualTo(4); // the later shot's outgoing transition
        assertHold("MEDIA_SHOT_PLAN_INSUFFICIENT", () -> ShotTimeline.plan(alignment(R, 9_600, 3 * R),
                List.of(scene("A", new Shot("A1", List.of("s0"), 0, Set.of("nova")), shot("A2", 0, "s1"))), List.of(),
                INPUTS));
        var shortVideo = ShotTimeline.plan(alignment(R, 19_200),
                List.of(scene("A", shot("A1", 0, "s0"))), List.of(), INPUTS);
        assertThat(shortVideo.frames()).isEqualTo(12);
        assertHold("MEDIA_DURATION_EXCEEDED", () -> ShotTimeline.plan(alignment(R, 180 * R + 1),
                List.of(scene("A", shot("A1", 0, "s0"))), List.of(), INPUTS));
    }

    @Test
    void plannedSilenceNeedsAMeasuredPauseAndEstimatesAreMarked() {
        var measured = alignment(R, 4 * R, 8 * R);
        var plan = ShotTimeline.plan(measured, List.of(scene("A", shot("A1", 0, "s0")), scene("B", shot("B1", 0, "s1"))),
                List.of(new Pause("s0", 500)), INPUTS);
        assertThat(plan.samples()).isEqualTo(8 * R + 24_000);
        assertThat(needs(plan)).containsExactly(135, 120); // the silence stays with the shot before it
        assertThat(plan.shots()).noneMatch(PlannedShot::estimated);
        var guessed = new MeasuredAlignment(2, R, 8 * R, "p", "s", List.of(
                new MeasuredAlignment.Segment("s0", 0, 4 * R, null, null),
                new MeasuredAlignment.Segment("s1", 4 * R, 8 * R, null, null)));
        assertThat(ShotTimeline.plan(guessed, List.of(scene("A", shot("A1", 0, "s0")), scene("B", shot("B1", 0, "s1"))),
                List.of(), INPUTS).shots().get(1).estimated()).isTrue();
        assertHold("MEDIA_BOUNDARY_UNVERIFIED", () -> ShotTimeline.plan(guessed, List.of(scene("A", shot("A1", 0, "s0")),
                scene("B", shot("B1", 0, "s1"))), List.of(new Pause("s0", 500)), INPUTS));
    }

    @Test
    void theHashIsDeterministicAndCoversEveryInput() {
        List<Scene> scenes = List.of(scene("A", shot("A1", 0, "s0")), scene("B", shot("B1", 0, "s1")));
        String hash = ShotTimeline.plan(alignment(R, 4 * R, 8 * R), scenes, List.of(), INPUTS).sha256();
        assertThat(ShotTimeline.plan(alignment(R, 4 * R, 8 * R), scenes, List.of(), INPUTS).sha256()).isEqualTo(hash);
        assertThat(ShotTimeline.plan(alignment(R, 4 * R, 8 * R + 1), scenes, List.of(), INPUTS).sha256()).isNotEqualTo(hash);
        assertThat(ShotTimeline.plan(alignment(R, 4 * R, 8 * R), scenes, List.of(), new Inputs("9".repeat(64),
                INPUTS.ttsInputSha256(), INPUTS.pcmSha256(), INPUTS.alignmentSha256(), 0)).sha256()).isNotEqualTo(hash);
    }

    @Test
    void aClipOneFrameShortIsHeld() {
        var shot = ShotTimeline.plan(alignment(R, 5 * R), List.of(scene("A", shot("A1", 0, "s0"))), List.of(), INPUTS)
                .shots().getFirst();
        ShotTimeline.requireClip(shot, 150, 0);
        assertHold("MEDIA_CLIP_SHORT", () -> ShotTimeline.requireClip(shot, 149, 0));
        assertHold("MEDIA_CLIP_SHORT", () -> ShotTimeline.requireClip(shot, 160, 11));
    }

    @Test
    void thereIsNoMinimumLengthAndAThreeMinuteMaximum() {
        assertThat(ShotTimeline.plan(alignment(R, 2 * R), List.of(scene("A", shot("A1", 0, "s0"))), List.of(), INPUTS)
                .frames()).isEqualTo(60);
        long[] ends = new long[20];
        List<Scene> scenes = new ArrayList<>();
        for (int i = 0; i < ends.length; i++) {
            ends[i] = (i + 1) * 9L * R;
            scenes.add(scene("S" + i, shot("S" + i + "#1", 0, "s" + i)));
        }
        assertThat(ShotTimeline.plan(alignment(R, ends), scenes, List.of(), INPUTS).frames())
                .isEqualTo(5_400);
        ends[19] = 180L * R + 3_200; // 5402 frames
        assertHold("MEDIA_DURATION_EXCEEDED", () -> ShotTimeline.plan(alignment(R, ends), scenes, List.of(), INPUTS));
    }

    @Test
    void onlyAFoundPauseCountsAsMeasured() {
        short[] pcm = new short[8 * R];
        Arrays.fill(pcm, (short) 8_000);
        Arrays.fill(pcm, 4 * R, 4 * R + R / 5, (short) 0); // 200 ms of silence
        var found = MeasuredAlignment.build(pcm, R, "p", "s", List.of(Map.entry("s0", "aaaa"), Map.entry("s1", "bbbb")));
        assertThat(found.segments().get(1).measured()).isTrue();
        assertThat(found.segments().get(1).startSample()).isBetween(4L * R, 4L * R + R / 5);
        short[] dip = new short[8 * R];
        Arrays.fill(dip, (short) 8_000);
        Arrays.fill(dip, 4 * R - 2_400, 4 * R + 2_400, (short) 0); // 100 ms: quiet at the guess, but no measured pause
        var guess = MeasuredAlignment.build(dip, R, "p", "s", List.of(Map.entry("s0", "aaaa"), Map.entry("s1", "bbbb")));
        assertThat(guess.segments().get(1).measured()).isFalse();
        assertThat(ScriptAlignment.build(dip, R, List.of(Map.entry("s0", "aaaa"), Map.entry("s1", "bbbb")))
                .segments().get(1).startBasis()).isEqualTo(ScriptAlignment.Basis.PAUSE); // the stored basis misled
    }

    private static List<Integer> needs(Plan plan) {
        return plan.shots().stream().map(PlannedShot::need).toList();
    }

    private static Shot shot(String id, int transition, String... segments) {
        return new Shot(id, List.of(segments), transition, Set.of());
    }

    private static Scene scene(String id, Shot... shots) {
        return new Scene(id, Arrays.stream(shots).flatMap(s -> s.segmentIds().stream()).distinct().toList(),
                List.of(shots));
    }

    private static MeasuredAlignment alignment(int rate, long... ends) {
        List<MeasuredAlignment.Segment> segments = new ArrayList<>();
        long start = 0;
        for (int i = 0; i < ends.length; i++) {
            segments.add(new MeasuredAlignment.Segment("s" + i, start, ends[i], i == 0 ? null : start - 10,
                    i == 0 ? null : start + 10));
            start = ends[i];
        }
        return new MeasuredAlignment(2, rate, start, "p", "s", segments);
    }

    private static void assertHold(String code, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(MediaFailure.class, e -> assertThat(e.code()).isEqualTo(code));
    }
}
