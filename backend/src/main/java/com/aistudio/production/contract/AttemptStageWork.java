package com.aistudio.production.contract;

import com.aistudio.production.contract.ProductionCostPort.StepOwner;

/**
 * Paid media stages (TTS, IMAGE) of {@code v2-media-3}. No implementation is wired by default, so such requests are never
 * claimed. Calling it again for the same step resumes from the recorded effects; it never repeats one.
 */
public interface AttemptStageWork {
    /** HOLD waits for a person, WAITING for a supplier, UNKNOWN until an outcome is proved. */
    enum State { DONE, WAITING, UNKNOWN, HOLD }

    record Outcome(State state, String code) {}

    Outcome run(StepOwner owner, ProductionStage stage);
}
