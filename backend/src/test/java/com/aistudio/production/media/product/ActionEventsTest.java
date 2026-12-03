package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

/** V2-05C design 6-2: an action gets a frame only when the clip's own frames show it stop. */
class ActionEventsTest {
    @Test
    void aFallThatLandsGivesItsLandingFrameEvenWithEncodingNoise() {
        double[] s = noise(150, 0.4);
        Arrays.fill(s, 53, 75, 9.0); // the fall
        assertThat(ActionEvents.impactFrame(s, 0, 150)).isEqualTo(76);
    }

    @Test
    void framesTheTrackerMissesInsideAFallDoNotSplitIt() {
        // measured on a fake clip: the fall of frames 53..75 with single and double missing frames
        double[] s = noise(148, 0);
        double[] fall = {16.6, 0, 16.6, 16.8, 0, 25.6, 17.2, 16.3, 16.8, 16.6, 0, 16.3, 25.6, 0, 25.2, 0, 16.6, 16.2,
            16.4, 0, 17.2, 25.1, 27.4};
        System.arraycopy(fall, 0, s, 53, fall.length);
        assertThat(ActionEvents.impactFrame(s, 0, 150)).isEqualTo(77);
    }

    @Test
    void theWeakLastFrameOfAFallBelongsToIt() {
        // measured on a fake 10 s clip: frames 105..127, the last one weak
        double[] s = noise(298, 0);
        double[] fall = {33.3, 22.7, 23.6, 43.8, 34.7, 0, 23.2, 23.0, 23.9, 0, 23.8, 44.7, 35.9, 34.2, 34.2, 43.8, 34.3,
            23.0, 21.9, 0, 23.2, 0, 13.4};
        System.arraycopy(fall, 0, s, 105, fall.length);
        assertThat(ActionEvents.impactFrame(s, 0, 300)).isEqualTo(129);
    }

    @Test
    void continuousMotionNeverStopsSoItHasNoHit() {
        double[] s = noise(150, 0.4);
        Arrays.fill(s, 10, 148, 7.0);
        assertThat(ActionEvents.impactFrame(s, 0, 150)).isNull();
    }

    @Test
    void stillnessOrAFlickerIsNoAction() {
        assertThat(ActionEvents.impactFrame(noise(150, 0.4), 0, 150)).isNull();
        double[] flicker = noise(150, 0.4);
        flicker[40] = 9;
        flicker[41] = 9;
        assertThat(ActionEvents.impactFrame(flicker, 0, 150)).isNull();
    }

    @Test
    void anActionOutsideTheEstimatedIntervalIsNotTaken() {
        double[] s = noise(150, 0.4);
        Arrays.fill(s, 100, 120, 9.0);
        assertThat(ActionEvents.impactFrame(s, 0, 90)).isNull();
    }

    @Test
    void theFakeVisionReadsActionObjectAndSurfaceAndNothingElse() {
        var drop = ActionEvents.fakeVision("NOVA drops a metal wrench onto the stone floor", 150);
        assertThat(drop).singleElement().satisfies(e -> {
            assertThat(e.material()).isEqualTo(ActionEvents.Material.METAL);
            assertThat(e.surface()).isEqualTo(ActionEvents.Material.STONE);
            assertThat(e.object()).isEqualTo("metal wrench");
        });
        assertThat(ActionEvents.fakeVision("NOVA moves through the scene", 150)).isEmpty();
        assertThat(ActionEvents.fakeVision("NOVA drops a mystery thing", 150).getFirst().material())
                .isEqualTo(ActionEvents.Material.UNKNOWN);
    }

    @Test
    void anUnmeasuredEstimateStaysUncertain() {
        var events = ActionEvents.events("A", "a".repeat(64),
                ActionEvents.fakeVision("X drops a paper notebook onto the wooden table", 150), noise(148, 0.4));
        assertThat(events).singleElement().satisfies(e -> {
            assertThat(e.status()).isEqualTo("UNCERTAIN");
            assertThat(e.frame()).isNull();
        });
    }

    private static double[] noise(int length, double level) {
        double[] s = new double[length];
        for (int i = 0; i < length; i++) {
            s[i] = i % 3 == 0 ? level : 0;
        }
        return s;
    }
}
