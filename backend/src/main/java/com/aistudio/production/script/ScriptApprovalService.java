package com.aistudio.production.script;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.cost.EffectAttemptService;
import com.aistudio.production.script.ScriptApprovalMapper.Revision;
import com.aistudio.production.script.ScriptVerdict.Decision;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.db.BudgetControlLock;
import com.aistudio.shared.db.LockRetryingTransactions;

/**
 * Script approval of {@code v2-media-3} (ADR-094, V2-05B §25). A script opens paid stages only through a stored approval
 * of its exact revision. Automatic revisions are counted over the whole request: each one names the verdict that caused
 * it, so a repeated verdict or a new revision never resets or double counts the limit.
 */
@Service
public class ScriptApprovalService {
    /** @param scriptHash server-computed hash of the stored body */
    public record Candidate(int revisionNo, String scriptHash) {}

    private final ScriptApprovalMapper mapper;
    private final BudgetControlLock control;
    private final LockRetryingTransactions transactions;
    private final int maxRevisions;

    ScriptApprovalService(ScriptApprovalMapper mapper, BudgetControlLock control, LockRetryingTransactions transactions,
            @Value("${ai-studio.production.script.max-revisions:2}") int maxRevisions) {
        if (maxRevisions < 0 || maxRevisions > 2) {
            throw new IllegalArgumentException("Script revision limit exceeds the approved value");
        }
        this.mapper = mapper;
        this.control = control;
        this.transactions = transactions;
        this.maxRevisions = maxRevisions;
    }

    /** Stores the first script, or the rewrite that answers the latest "revision required" verdict. Replays return it. */
    public Candidate submit(StepOwner owner, Script script, String evidenceSha256) {
        requireHash(evidenceSha256);
        PlanningJson.Encoded body = PlanningJson.body(script);
        String hash = body.hash();
        return transactions.execute(() -> {
            lock(owner);
            Revision latest = mapper.latest(owner.requestId());
            if (latest != null && latest.bodySha256().equals(hash) && latest.evidenceSha256().equals(evidenceSha256)) {
                return new Candidate(latest.revisionNo(), hash);
            }
            if (latest == null) {
                mapper.insertRevision(owner.requestId(), owner.stepId(), 1, body.json(), hash, evidenceSha256, null);
                return new Candidate(1, hash);
            }
            if (!"REVISION_REQUIRED".equals(latest.state())) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The script is not waiting for a revision.");
            }
            long cause = mapper.revisionVerdict(latest.id()).id();
            if (mapper.move(latest.id(), "REVISION_REQUIRED", "SUPERSEDED") != 1) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            mapper.insertRevision(owner.requestId(), owner.stepId(), latest.revisionNo() + 1, body.json(), hash,
                    evidenceSha256, cause);
            return new Candidate(latest.revisionNo() + 1, hash);
        });
    }

    /**
     * Applies a review to the current candidate once. A verdict for an older revision, or a second one for a decided
     * revision, is only recorded; a verdict for a script or evidence this request never had is refused.
     *
     * @param serverPassed result of the deterministic server review of the same revision
     */
    public Decision review(StepOwner owner, ScriptVerdict verdict, boolean serverPassed) {
        var payload = PlanningJson.encode(verdict);
        return transactions.execute(() -> {
            lock(owner);
            Revision current = mapper.reviewed(owner.requestId(), verdict.reviewedScriptHash(), verdict.evidenceHash());
            if (current == null) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The verdict is not for a script of this request.");
            }
            String reviewer = verdict.reviewer() == null || verdict.reviewer().isBlank() ? "unknown" : verdict.reviewer();
            String policy = verdict.policyVersion() == null || verdict.policyVersion().isBlank() ? "unknown"
                    : verdict.policyVersion();
            if (reviewer.length() > 64 || policy.length() > 64) {
                throw ApiException.validation("verdict", "reviewer and policy are bounded");
            }
            var stored = mapper.verdict(current.id(), policy, reviewer);
            if (stored != null) {
                if (!stored.payloadSha256().equals(payload.hash())) {
                    throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "A different verdict is already recorded.");
                }
                return Decision.valueOf(stored.decision());
            }
            if (!"CANDIDATE".equals(current.state())) {
                mapper.insertVerdict(current.id(), policy, reviewer, Decision.NOT_APPLIED.name(), verdict.boundedScore(),
                        payload.json(), payload.hash());
                return Decision.NOT_APPLIED;
            }
            Decision decision = verdict.decide(serverPassed, mapper.revisions(owner.requestId()) < maxRevisions);
            mapper.insertVerdict(current.id(), policy, reviewer, decision.name(),
                    verdict.boundedScore(), payload.json(), payload.hash());
            if (mapper.move(current.id(), "CANDIDATE", decision.name()) != 1) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            if (decision == Decision.APPROVED) {
                mapper.approve(owner.requestId(), current.id(), mapper.verdict(current.id(), policy, reviewer).id(),
                        current.bodySha256());
            }
            return decision;
        });
    }

    /** Gate of SCENES, TTS and every paid stage: the exact approved script, or nothing is started. */
    public void requireApproved(long requestId, String scriptHash) {
        String approved = mapper.approved(requestId);
        if (approved == null || !approved.equals(scriptHash)) {
            throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET, "The script is not approved.");
        }
    }

    private void lock(StepOwner owner) {
        control.shared();
        String pipeline = mapper.lockOwned(owner.requestId(), owner.leaseOwner(), owner.leaseEpoch());
        if (!EffectAttemptService.PIPELINE.equals(pipeline) || !mapper.scriptRunning(owner.requestId(), owner.stepId())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The SCRIPT step is not owned.");
        }
    }

    private static void requireHash(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw ApiException.validation("evidence", "must be a lowercase SHA-256");
        }
    }
}
