package com.aistudio.production.execution;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.aistudio.audit.AuditService;
import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.AttemptApprovals;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.script.ScriptApprovalService;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.db.LockRetryingTransactions;

/**
 * Steps of a {@code v2-media-3} request that wait for a person. A hold names its exact subject (a script, a specification,
 * an operation); an approval counts only for that subject and never raises a retry limit.
 */
@Service
public class ProductionHolds implements AttemptApprovals {
    public static final String SCRIPT = "SCRIPT_HUMAN_REVIEW_REQUIRED";
    private static final Pattern OPERATION = Pattern.compile("operation:(\\d{1,18})(\\.p\\d+)?");
    /** Approved as a decision about the subject. */
    private static final Set<String> SUBJECT = Set.of("MEDIA_SPEC_REVIEW_REQUIRED", "MEDIA_REVIEW_UNCERTAIN",
            "MEDIA_EXECUTED_FAILED", "MEDIA_RESULT_UNRECOVERABLE", com.aistudio.production.edit.EditTasks.REVIEW);
    /** Nothing to approve: the cause was outside, so continuing only checks again. */
    private static final Set<String> RETRY = Set.of("EFFECT_REJECTED", "MEDIA_BUDGET_EXCEEDED", "MEDIA_SCRIPT_NOT_APPROVED",
            "MEDIA_REFERENCE_REQUIRED");

    /**
     * @param approvable a person may continue; otherwise the only decision is to end the request
     * @param script the held script and the verdict that held it, or null
     * @param assetIds stored files of the held operation
     * @param requiredChecks required server checks the held script fails; a person cannot approve past them
     */
    public record View(ProductionStage stage, String code, String subject, String subjectSha256, boolean approvable,
            ScriptApprovalService.Latest script, List<Long> assetIds, List<String> requiredChecks) {}

    private final ProductionHoldMapper mapper;
    private final ScriptApprovalService scripts;
    private final WorkerStageAdoption adoption;
    private final AuditService audit;
    private final LockRetryingTransactions transactions;

    ProductionHolds(ProductionHoldMapper mapper, ScriptApprovalService scripts, WorkerStageAdoption adoption,
            AuditService audit, LockRetryingTransactions transactions) {
        this.mapper = mapper;
        this.scripts = scripts;
        this.adoption = adoption;
        this.audit = audit;
        this.transactions = transactions;
    }

    /** Called with the request lock held, right after the step was moved to its hold. */
    void record(long requestId, long stepId, String code, String subject) {
        record(mapper, requestId, stepId, code, subject);
    }

    static void record(ProductionHoldMapper mapper, long requestId, long stepId, String code, String subject) {
        String hash = CanonicalJson.sha256Hex(subject);
        if ((mapper.exists(requestId) == 0 ? mapper.insert(requestId, stepId, code, hash, subject)
                : mapper.replace(requestId, stepId, code, hash, subject)) != 1) {
            throw new IllegalStateException("Cannot record the hold of step " + stepId);
        }
    }

    /** See {@link WorkerStageAdoption#holdUnrewritableScript}; the request lock is held. */
    boolean holdUnrewritableScript(long requestId, long stepId) {
        return adoption.holdUnrewritableScript(requestId, stepId);
    }

    @Override
    public Long approval(long requestId, String code, String subject) {
        return mapper.approval(requestId, code, CanonicalJson.sha256Hex(subject));
    }

    public View view(long requestId) {
        var hold = mapper.current(requestId);
        if (hold == null) {
            return null;
        }
        boolean script = SCRIPT.equals(hold.code());
        // a person decides creative quality; a failed required server check stays a block for every approval
        List<String> failures = script ? adoption.heldScriptFailures(requestId, hold.stepId(),
                hold.subjectRef().substring("script:".length())) : List.of();
        return new View(hold.stage(), hold.code(), hold.subjectRef(), hold.subjectSha256(),
                script ? failures.isEmpty() : SUBJECT.contains(hold.code()) || RETRY.contains(hold.code()),
                script ? scripts.latest(requestId) : null, assets(requestId, hold.subjectRef()), failures);
    }

    private List<Long> assets(long requestId, String subject) {
        var operation = OPERATION.matcher(subject);
        return operation.matches() ? mapper.assets(requestId, Long.parseLong(operation.group(1))) : List.of();
    }

    public void resolve(long requestId, long actorId, String code, String subjectSha256, boolean approve, String reason) {
        transactions.run(() -> {
            var request = mapper.lock(requestId);
            if (request == null || request.requestedBy() != actorId) {
                throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
            }
            var hold = mapper.current(requestId);
            if (hold == null || request.cancelled() || request.leased() || !"RUNNING".equals(request.status())) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The request is not waiting for a decision.");
            }
            if (!hold.code().equals(code) || !hold.subjectSha256().equals(subjectSha256)) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "The request waits for a different decision.");
            }
            boolean script = SCRIPT.equals(code);
            boolean subject = SUBJECT.contains(code);
            if (approve && !script && !subject && !RETRY.contains(code)) {
                throw new ApiException(ErrorCode.POLICY_VIOLATION, "This hold cannot be approved.");
            }
            if (script) {
                String hash = hold.subjectRef().substring("script:".length());
                scripts.decideHeld(requestId, actorId, hash, approve);
                int changed = approve
                        ? mapper.succeedScript(hold.stepId(), adoption.adoptApprovedScript(requestId, hold.stepId(), hash))
                        : mapper.end(hold.stepId(), "SCRIPT_REJECTED");
                require(changed);
            } else {
                if (subject || !approve) {
                    mapper.decide(requestId, code, hold.subjectSha256(), approve ? "APPROVE" : "REJECT", actorId, reason);
                }
                require(approve ? mapper.resume(hold.stepId(), code) : mapper.end(hold.stepId(), code));
            }
            audit.record(AuditService.Actor.admin(actorId), "PRODUCTION_HOLD_DECISION", "PRODUCTION_REQUEST", requestId,
                    Map.of("code", code, "subject", hold.subjectRef(), "decision", approve ? "APPROVE" : "REJECT",
                            "reason", reason));
        });
    }

    private static void require(int changed) {
        if (changed != 1) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
        }
    }
}
