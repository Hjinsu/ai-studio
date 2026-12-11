package com.aistudio.production.edit;

import java.util.List;

/**
 * What the server froze for one edit revision (V2-05C design 7-4, 7-5): the shot borders and transition lengths of the
 * approved shot plan, the real clip lengths, the confirmed events of each clip, the sound candidates the server
 * offered, and the final audio length. All numbers are integers: 30 fps and 48 kHz, so one frame is 1,600 samples.
 */
public record EditInput(String inputSha256, List<Shot> shots, List<Event> events, List<Sound> sounds,
        java.util.Map<String, List<String>> candidates, long totalSamples) {
    public static final int FPS = 30;
    public static final int SAMPLE_RATE = 48_000;
    public static final int SAMPLES_PER_FRAME = SAMPLE_RATE / FPS;
    /** Candidate key of sounds offered for edit points (music beds, ambience, transitions). */
    public static final String EDIT_POINTS = "*";

    /**
     * A frozen shot: final-timeline border frames {@code [startFrame, endFrame)} ({@code F(b)} of V2-05B), the lengths
     * of the transitions before and after it ({@code 0} at the ends) and how many frames its clip really has.
     */
    public record Shot(String id, int startFrame, int endFrame, int transitionIn, int transitionOut, int clipFrames) {
        /** Frames this clip shows more inside the transition before it: {@code L = floor(d(i-1) / 2)}. */
        public int lead() {
            return transitionIn / 2;
        }

        /** Frames this clip shows more inside the transition after it: {@code Q = ceil(d(i) / 2)}. */
        public int tail() {
            return (transitionOut + 1) / 2;
        }

        /** Frames of the clip the edit uses: {@code need = (E - S) + L + Q}. */
        public int need() {
            return endFrame - startFrame + lead() + tail();
        }
    }

    public enum EventStatus { CONFIRMED, REFINED, UNCERTAIN, REJECTED }

    /** An action measured on the clip; {@code frame} is null when its time is unknown. */
    public record Event(String id, String shotId, Integer frame, EventStatus status, boolean important) {}

    /**
     * A library sound the server offered. {@code impactSample} is the measured hit inside the file, null when unknown
     * (then the sound is not used for a precisely placed hit).
     */
    public record Sound(String id, String sha256, EditPlan.Kind kind, Long impactSample, long lengthSamples,
            int minGainDb, int maxGainDb, boolean loopable,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String sourceObject) {
        public Sound(String id, String sha256, EditPlan.Kind kind, Long impactSample, long lengthSamples,
                int minGainDb, int maxGainDb, boolean loopable) {
            this(id, sha256, kind, impactSample, lengthSamples, minGainDb, maxGainDb, loopable, null);
        }
        public Sound(String id, String sha256, EditPlan.Kind kind, Long impactSample, long lengthSamples,
                int minGainDb, int maxGainDb) {
            this(id, sha256, kind, impactSample, lengthSamples, minGainDb, maxGainDb, false);
        }
    }
}
