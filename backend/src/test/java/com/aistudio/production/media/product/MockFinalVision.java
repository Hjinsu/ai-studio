package com.aistudio.production.media.product;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;

/** Test-only routing at the final review boundary, with the frozen production inputs intact. */
public final class MockFinalVision {
    private MockFinalVision() {}

    public static void useOperational(AttemptRender render, long requestId) {
        doReturn(true).when(render).operationalFinalVision(
                argThat(context -> context.owner().requestId() == requestId), any());
    }
}
