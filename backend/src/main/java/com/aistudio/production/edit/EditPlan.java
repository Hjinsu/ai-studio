package com.aistudio.production.edit;

import java.util.List;

/**
 * {@code edit-plan-1} (V2-05C design 7-5): Claude's final edit decisions. It can only express allowed operations;
 * there is no field for subtitles, text, overlays, lip sync, FFmpeg arguments, paths or filter strings, and no field
 * that moves narration, shot borders or transition lengths. Times of sounds are not taken from Claude: the server
 * computes them from confirmed events (see {@link EditTimeline}).
 */
public record EditPlan(String schema, long requestId, int editRevision, String inputSha256, List<ShotEdit> shots,
        List<SoundEdit> sounds, Mix mix) {
    public static final String SCHEMA = "edit-plan-1";

    /** Use of one frozen shot: where in its clip the shown frames start, and preset looks. */
    public record ShotEdit(String shotId, int useStartFrame, ColorPreset color, Framing framing,
            TransitionShape transitionOut, String reason) {}

    /**
     * One sound. Exactly one of {@code eventId} (a confirmed event of the clip) or {@code anchor} (an edit point) is
     * set. {@code offsetSamples}/{@code lengthSamples} choose the used part of the library file.
     */
    public record SoundEdit(Kind kind, String soundId, String eventId, Anchor anchor, long offsetSamples,
            long lengthSamples, double gainDb, int fadeMs, boolean loop, String reason) {}

    /** An edit point that is not an action: the start of a shot or the start of the video. */
    public record Anchor(String shotId, int frame) {}

    public record Mix(List<Range> bgm, Ducking ducking, List<Range> silence) {}

    /** Final-timeline frames, half open. */
    public record Range(int startFrame, int endFrame) {}

    public enum Kind { BGM, AMBIENCE, FOLEY, SFX, COMEDY_SFX, TRANSITION_SFX }

    public enum ColorPreset { NONE, WARM, COOL, VIVID, MUTED }

    public enum Framing { FULL, PUSH_IN_SLIGHT, CENTER_CROP_SLIGHT }

    /** The shape of a transition; its length stays the frozen one. */
    public enum TransitionShape { CUT, FADE, WIPE, SLIDE }

    public enum Ducking { STANDARD, STRONG }
}
