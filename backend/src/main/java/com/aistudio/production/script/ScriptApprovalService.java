package com.aistudio.production.script;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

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

    /** Newest revision with the verdict that decided it, for the next rewrite and for the review screen. */
    public record Latest(int revisionNo, String state, String scriptHash, String scriptJson, String verdictJson,
            String exchange) {}

    private static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();

    private final ScriptApprovalMapper mapper;
    private final BudgetControlLock control;
    private final LockRetryingTransactions transactions;
    private final int maxRevisions;
    /**
     * {@code script-verdict-2}: at most one automatic revision, including for a failed server check.
     */
    static final int MAX_REVISIONS_2 = 1;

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
    public Candidate submit(StepOwner owner, Script script, String evidenceSha256, ScriptVerdict.Issued issued) {
        return transactions.execute(() -> {
            control.shared();
            lock(owner);
            return doSubmit(owner, script, evidenceSha256, issued);
        });
    }

    /**
     * Applies the verdict of one issued review to the revision submitted with it, once. A verdict for a revision that is
     * no longer the candidate is only recorded with that revision; one for another script, evidence, reviewer or policy
     * than issued is refused.
     *
     * @param serverPassed result of the deterministic server review of the same revision
     */
    public Decision review(StepOwner owner, ScriptVerdict.Issued issued, ScriptVerdict verdict, boolean serverPassed) {
        return transactions.execute(() -> {
            control.shared();
            lock(owner);
            return doReview(owner.requestId(), issued, verdict, serverPassed, true, true);
        });
    }

    /**
     * Both steps of one Worker exchange, inside the adoption transaction that already holds the request lock.
     *
     * @param attemptsLeft the SCRIPT step can run another Worker attempt; without one a script that still needs a
     *        revision goes to a person instead of waiting for a rewrite that can never come (2026-12-10)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Decision decide(StepOwner owner, Script script, String evidenceSha256, ScriptVerdict.Issued issued,
            ScriptVerdict verdict, boolean serverPassed, boolean attemptsLeft) {
        lock(owner);
        doSubmit(owner, script, evidenceSha256, issued);
        return doReview(owner.requestId(), issued, verdict, serverPassed, true, attemptsLeft);
    }

    /**
     * The latest revision waits for a rewrite, but the SCRIPT step has no attempt left: it goes to a person (V30).
     * Nothing else changes; the caller holds the request lock. Returns the held script hash, or null.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String holdUnrewritable(long requestId) {
        Revision latest = mapper.latest(requestId);
        if (latest == null || !"REVISION_REQUIRED".equals(latest.state())) {
            return null;
        }
        if (mapper.move(latest.id(), "REVISION_REQUIRED", "HOLD_HUMAN") != 1) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
        }
        return latest.bodySha256();
    }

    /**
     * A verdict issued under an earlier lease: kept with the revision of its own exchange and never applied (§25-1).
     * Without such a revision only the exchange keeps it, even if a later revision holds the same text.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recordLate(StepOwner owner, ScriptVerdict.Issued issued, ScriptVerdict verdict) {
        lock(owner);
        if (mapper.byExchange(owner.requestId(), issued.exchange()) == null) {
            return false;
        }
        doReview(owner.requestId(), issued, verdict, false, false, true);
        return true;
    }

    /** A person decides a held revision; the caller holds the request lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void decideHeld(long requestId, long actorId, String scriptHash, boolean approve) {
        Revision held = mapper.latest(requestId);
        if (held == null || !"HOLD_HUMAN".equals(held.state()) || !held.bodySha256().equals(scriptHash)) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The script is not waiting for a person.");
        }
        if (approve && !heldReviewFailures(held).isEmpty()) {
            throw new ApiException(ErrorCode.POLICY_VIOLATION, "The script has unresolved required review findings.");
        }
        Decision decision = approve ? Decision.APPROVED : Decision.BLOCKED;
        var payload = PlanningJson.encode(java.util.Map.of("decision", decision.name(), "scriptHash", scriptHash));
        String reviewer = "human:" + actorId;
        mapper.insertVerdict(held.id(), "human-review-1", reviewer, decision.name(), 0, payload.json(), payload.hash());
        if (mapper.move(held.id(), "HOLD_HUMAN", decision.name()) != 1) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
        }
        if (approve) {
            mapper.approve(requestId, held.id(), mapper.verdict(held.id(), "human-review-1", reviewer).id(), scriptHash);
        }
    }

    public List<String> heldReviewFailures(long requestId) {
        Revision held = mapper.latest(requestId);
        return held == null ? List.of() : heldReviewFailures(held);
    }

    private List<String> heldReviewFailures(Revision held) {
        if (!ScriptVerdict.POLICY_2.equals(held.policyVersion())) {
            return List.of();
        }
        String body = mapper.decidingVerdict(held.id());
        if (body == null) {
            return List.of("The script has no completed review.");
        }
        var verdict = JSON.readValue(body, ScriptVerdict.class);
        if (!verdict.wellFormed() || verdict.verdict() == ScriptVerdict.Word.UNCERTAIN) {
            return List.of("The review did not establish that the required checks passed.");
        }
        return verdict.revisionRequests();
    }

    /** Gate of SCENES, TTS and every paid stage: the exact approved script, or nothing is started. */
    public void requireApproved(long requestId, String scriptHash) {
        String approved = mapper.approved(requestId);
        if (approved == null || !approved.equals(scriptHash)) {
            throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET, "The script is not approved.");
        }
    }

    public Latest latest(long requestId) {
        Revision revision = mapper.latest(requestId);
        return revision == null ? null : new Latest(revision.revisionNo(), revision.state(), revision.bodySha256(),
                mapper.body(revision.id()), mapper.decidingVerdict(revision.id()), revision.exchange());
    }

    public List<ScriptApprovalMapper.History> history(long requestId) {
        return mapper.history(requestId);
    }

    private Candidate doSubmit(StepOwner owner, Script script, String evidenceSha256, ScriptVerdict.Issued issued) {
        requireHash(evidenceSha256);
        PlanningJson.Encoded body = PlanningJson.body(script);
        String hash = body.hash();
        Revision same = mapper.byExchange(owner.requestId(), issued.exchange());
        if (same != null) {
            if (!same.bodySha256().equals(hash) || !same.evidenceSha256().equals(evidenceSha256)
                    || !same.reviewer().equals(issued.reviewer()) || !same.policyVersion().equals(issued.policyVersion())) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "The exchange already submitted a different script.");
            }
            return new Candidate(same.revisionNo(), hash);
        }
        Revision latest = mapper.latest(owner.requestId());
        if (latest == null) {
            mapper.insertRevision(owner.requestId(), owner.stepId(), 1, body.json(), hash, evidenceSha256, null, issued);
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
                evidenceSha256, cause, issued);
        return new Candidate(latest.revisionNo() + 1, hash);
    }

    private Decision doReview(long requestId, ScriptVerdict.Issued issued, ScriptVerdict verdict, boolean serverPassed,
            boolean apply, boolean attemptsLeft) {
        var payload = PlanningJson.encode(verdict);
        Revision current = mapper.byExchange(requestId, issued.exchange());
        if (current == null || !current.bodySha256().equals(verdict.reviewedScriptHash())
                || !current.evidenceSha256().equals(verdict.evidenceHash())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The verdict is not for the script it was issued for.");
        }
        String reviewer = current.reviewer();
        String policy = current.policyVersion();
        if (!reviewer.equals(verdict.reviewer()) || !policy.equals(verdict.policyVersion())
                || !reviewer.equals(issued.reviewer()) || !policy.equals(issued.policyVersion())) {
            throw ApiException.validation("verdict", "must come from the issued reviewer under the issued policy");
        }
        var stored = mapper.verdict(current.id(), policy, reviewer);
        if (stored != null) {
            if (!stored.payloadSha256().equals(payload.hash())) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "A different verdict is already recorded.");
            }
            return Decision.valueOf(stored.decision());
        }
        if (!apply || !"CANDIDATE".equals(current.state())) {
            mapper.insertVerdict(current.id(), policy, reviewer, Decision.NOT_APPLIED.name(), verdict.boundedScore(),
                    payload.json(), payload.hash());
            return Decision.NOT_APPLIED;
        }
        Decision decision = ScriptVerdict.usesRequiredFixes(policy)
                ? verdict.decideSecond(serverPassed, attemptsLeft && mapper.revisions(requestId) < MAX_REVISIONS_2)
                : verdict.decide(serverPassed, attemptsLeft && mapper.revisions(requestId) < maxRevisions);
        mapper.insertVerdict(current.id(), policy, reviewer, decision.name(), verdict.boundedScore(), payload.json(),
                payload.hash());
        if (mapper.move(current.id(), "CANDIDATE", decision.name()) != 1) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
        }
        if (decision == Decision.APPROVED) {
            mapper.approve(requestId, current.id(), mapper.verdict(current.id(), policy, reviewer).id(),
                    current.bodySha256());
        }
        return decision;
    }

    public record Selection(long exchangeId, String scriptJson) {}

    /** Selects only a recorded, valid V8 draft. The caller rechecks current server rules under the same lease. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Selection selectV8Fallback(StepOwner owner, String evidence,
            java.util.function.Predicate<Script> serverPassed) {
        lock(owner);
        for (var candidate : mapper.fallbacks(owner.requestId(), owner.stepId(), evidence)) {
            var review = JSON.readValue(candidate.verdictJson(), ScriptVerdict.class);
            if (!review.eligibleFallback() || !evidence.equals(review.evidenceHash())
                    || !PlanningJson.matches(candidate.scriptJson(), review.reviewedScriptHash())
                    || !candidate.scriptHash().equals(review.reviewedScriptHash())
                    || !candidate.exchange().matches("worker:[1-9][0-9]*")
                    || !serverPassed.test(JSON.readValue(candidate.scriptJson(), Script.class))) {
                continue;
            }
            long exchangeId = Long.parseLong(candidate.exchange().substring("worker:".length()));
            var result = PlanningJson.encode(java.util.Map.of("sourceVerdictId", candidate.verdictId(),
                    "scriptHash", candidate.scriptHash(), "evidenceHash", evidence, "exchangeId", exchangeId));
            String policy = "script-selection-1";
            String reviewer = "system";
            mapper.insertVerdict(candidate.revisionId(), policy, reviewer, Decision.APPROVED.name(), review.score(),
                    result.json(), result.hash());
            if (mapper.move(candidate.revisionId(), candidate.state(), Decision.APPROVED.name()) != 1
                    || mapper.approve(owner.requestId(), candidate.revisionId(),
                            mapper.verdict(candidate.revisionId(), policy, reviewer).id(), candidate.scriptHash()) != 1) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            return new Selection(exchangeId, candidate.scriptJson());
        }
        return null;
    }

    private void lock(StepOwner owner) {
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
