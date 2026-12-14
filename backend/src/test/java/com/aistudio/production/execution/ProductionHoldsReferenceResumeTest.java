package com.aistudio.production.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.aistudio.audit.AuditService;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.script.ScriptApprovalService;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.db.LockRetryingTransactions;

/**
 * A {@code MEDIA_REFERENCE_REQUIRED} hold stops before any spend. Continuing only puts the step back to run its media
 * pre-check again (nothing is approved, no limit is raised); ending it ends the step.
 */
class ProductionHoldsReferenceResumeTest {
    private static final String CODE = "MEDIA_REFERENCE_REQUIRED";
    private static final long REQUEST = 5;
    private static final long ACTOR = 1;
    private static final long STEP = 50;
    private static final String SUBJECT = "0e20f5daeec82f8e498fccfd237c8e5caf537c85ae99aef364ee70afa87be6aa";

    private final ProductionHoldMapper mapper = mock(ProductionHoldMapper.class);
    private final LockRetryingTransactions transactions = mock(LockRetryingTransactions.class);
    private ProductionHolds holds;

    @BeforeEach
    void setUp() {
        doAnswer(call -> {
            ((Runnable) call.getArgument(0)).run();
            return null;
        }).when(transactions).run(any());
        when(mapper.lock(REQUEST)).thenReturn(new ProductionHoldMapper.Request(REQUEST, ACTOR, false, false, "RUNNING"));
        when(mapper.current(REQUEST)).thenReturn(new ProductionHoldMapper.Hold(STEP, ProductionStage.TTS, CODE, SUBJECT,
                "step:" + STEP));
        holds = new ProductionHolds(mapper, mock(ScriptApprovalService.class), mock(WorkerStageAdoption.class),
                mock(AuditService.class), transactions);
    }

    @Test
    void aReferenceHoldCanBeContinuedAndOnlyChecksAgain() {
        assertThat(holds.view(REQUEST).approvable()).isTrue();
        when(mapper.resume(STEP, CODE)).thenReturn(1);
        holds.resolve(REQUEST, ACTOR, CODE, SUBJECT, true, "text route ready");
        verify(mapper).resume(STEP, CODE);
        verify(mapper, never()).decide(anyLong(), anyString(), anyString(), anyString(), anyLong(), anyString());
        verify(mapper, never()).end(anyLong(), anyString());
    }

    @Test
    void aStaleOrLeasedReferenceHoldIsNeverResumed() {
        assertThatThrownBy(() -> holds.resolve(REQUEST, ACTOR, CODE, "0".repeat(64), true, "stale"))
                .isInstanceOf(ApiException.class);
        when(mapper.lock(REQUEST)).thenReturn(new ProductionHoldMapper.Request(REQUEST, ACTOR, false, true, "RUNNING"));
        assertThatThrownBy(() -> holds.resolve(REQUEST, ACTOR, CODE, SUBJECT, true, "running"))
                .isInstanceOf(ApiException.class);
        verify(mapper, never()).resume(anyLong(), anyString());
    }
}
