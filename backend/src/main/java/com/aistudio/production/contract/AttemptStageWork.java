package com.aistudio.production.contract;

/**
 * Paid media stages (TTS, IMAGE) of {@code v2-media-3}. No implementation is wired by default, so such requests are never
 * claimed. Calling it again for the same step resumes from the recorded effects; it never repeats one.
 */
public interface AttemptStageWork {
    /** HOLD waits for a person, WAITING for a supplier, UNKNOWN until an outcome is proved. */
    enum State { DONE, WAITING, UNKNOWN, HOLD, FAILED }

    /** @param subject what a person would decide about (HOLD only) */
    record Outcome(State state, String code, String subject) {}

    /** The items of the context are not used; the request lease and the step attempt are. */
    Outcome run(MediaStageWork.Context context);
}
