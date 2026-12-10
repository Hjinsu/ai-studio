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

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.aistudio.audit.AuditService;
import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.script.ScriptApprovalService;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.db.LockRetryingTransactions;

/**
 * 2026-12-10: a person decides a held script's creative quality, never a failed required server check. The hold says
 * which check fails and offers no approval; an approval sent anyway is refused by the same server check.
 */
class ProductionHoldsScriptTest {
    private static final long REQUEST = 10;
    private static final long ACTOR = 1;
    private static final long STEP = 77;
    private static final String SCRIPT = "b".repeat(64);
    private static final String SUBJECT = "script:" + SCRIPT;
    private static final String SUBJECT_SHA = CanonicalJson.sha256Hex(SUBJECT);

    private final ProductionHoldMapper mapper = mock(ProductionHoldMapper.class);
    private final ScriptApprovalService scripts = mock(ScriptApprovalService.class);
    private final WorkerStageAdoption adoption = mock(WorkerStageAdoption.class);
    private final LockRetryingTransactions transactions = mock(LockRetryingTransactions.class);
    private ProductionHolds holds;

    @Test
    void v6ChecksTheServerEstimateEvenWhenTheDeclaredLengthIsUnderTheCap() {
        var segments = List.of(new ProductionPlanning.Segment("s1", "word ".repeat(480), List.of()));
        var script = new ProductionPlanning.Script("en", segments, List.of("s1"), 179_000, "speech-estimate-1", "");
        var validation = new ProductionPlanning.Validation(List.of());
        assertThat(WorkerStageAdoption.variableLength(validation, script, true).blocked()).isTrue();
        assertThat(WorkerStageAdoption.variableLength(validation, script, false).blocked()).isFalse();
    }

    @BeforeEach
    void setUp() {
        doAnswer(call -> {
            ((Runnable) call.getArgument(0)).run();
            return null;
        }).when(transactions).run(any());
        when(mapper.lock(REQUEST)).thenReturn(new ProductionHoldMapper.Request(REQUEST, ACTOR, false, false, "RUNNING"));
        when(mapper.current(REQUEST)).thenReturn(new ProductionHoldMapper.Hold(STEP, ProductionStage.SCRIPT,
                ProductionHolds.SCRIPT, SUBJECT_SHA, SUBJECT));
        holds = new ProductionHolds(mapper, scripts, adoption, mock(AuditService.class), transactions);
    }

    @Test
    void aLowCreativeScoreIsApprovableAndTheApprovalAdoptsTheScript() {
        when(adoption.heldScriptFailures(REQUEST, STEP, SCRIPT)).thenReturn(List.of());
        var view = holds.view(REQUEST);
        assertThat(view.approvable()).isTrue();
        assertThat(view.requiredChecks()).isEmpty();
        when(adoption.adoptApprovedScript(REQUEST, STEP, SCRIPT)).thenReturn("worker:9");
        when(mapper.succeedScript(STEP, "worker:9")).thenReturn(1);
        holds.resolve(REQUEST, ACTOR, ProductionHolds.SCRIPT, SUBJECT_SHA, true, "read it, the story works");
        verify(scripts).decideHeld(REQUEST, ACTOR, SCRIPT, true);
        verify(mapper).succeedScript(STEP, "worker:9");
    }

    @Test
    void aFailedRequiredCheckIsNamedAndCannotBeApproved() {
        String failure = "HYPOTHESIS_AS_FACT: Frame the hypothesis or scenario as uncertain: \"It fell.\"";
        when(adoption.heldScriptFailures(REQUEST, STEP, SCRIPT)).thenReturn(List.of(failure));
        var view = holds.view(REQUEST);
        assertThat(view.approvable()).isFalse();
        assertThat(view.requiredChecks()).containsExactly(failure);
        // an approval sent anyway meets the same server check and changes nothing
        when(adoption.adoptApprovedScript(REQUEST, STEP, SCRIPT)).thenThrow(
                new ApiException(ErrorCode.POLICY_VIOLATION, "The script fails a required server check."));
        assertThatThrownBy(() -> holds.resolve(REQUEST, ACTOR, ProductionHolds.SCRIPT, SUBJECT_SHA, true, "approve"))
                .isInstanceOf(ApiException.class).hasMessageContaining("required server check");
        verify(mapper, never()).succeedScript(anyLong(), anyString());
        // ending the request stays possible
        when(mapper.end(STEP, "SCRIPT_REJECTED")).thenReturn(1);
        holds.resolve(REQUEST, ACTOR, ProductionHolds.SCRIPT, SUBJECT_SHA, false, "end it");
        verify(mapper).end(STEP, "SCRIPT_REJECTED");
    }
}
