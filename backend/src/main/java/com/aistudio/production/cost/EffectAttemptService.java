package com.aistudio.production.cost;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.aistudio.audit.AuditService;
import com.aistudio.audit.AuditService.Actor;
import com.aistudio.budget.BudgetReservationService;
import com.aistudio.budget.BudgetReservationService.DispatchBudget;
import com.aistudio.budget.BudgetReservationService.EventCommand;
import com.aistudio.budget.BudgetReservationService.ReserveCommand;
import com.aistudio.budget.Money;
import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.EffectKey;
import com.aistudio.production.contract.ProductionCostPort.Evidence;
import com.aistudio.production.contract.ProductionCostPort.Outcome;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.ProductionMediaBudget;
import com.aistudio.production.cost.EffectAttemptMapper.Attempt;
import com.aistudio.production.cost.EffectAttemptMapper.Authorization;
import com.aistudio.production.cost.EffectAttemptMapper.Verdict;
import com.aistudio.production.cost.ProductionCostMapper.Operation;
import com.aistudio.production.cost.ProductionCostMapper.Request;
import com.aistudio.production.cost.ProductionCostMapper.Step;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.db.BudgetControlLock;
import com.aistudio.shared.db.LockRetryingTransactions;

import tools.jackson.databind.json.JsonMapper;

/**
 * Paid effect attempts of {@code v2-media-3} (ADR-093, V2-05B §24). Reservation, dispatch permission and settlement
 * reuse the existing ledger and lock order (budget_control, request, channel, policy, bucket, reservation); the provider
 * is only ever called outside a transaction, by the one caller that committed the dispatch transition.
 *
 * <p>Whether the provider ran is recorded as an execution basis, separately from acceptance, provider state and money.
 * A dispatched attempt without a basis is never settled and blocks every new paid effect of its request.
 */
@Service
public class EffectAttemptService {
    public static final String PIPELINE = com.aistudio.production.contract.RealMediaProfile.ATTEMPT_PIPELINE;

    public enum Kind { UNEXECUTED_RETRY, QUALITY_RETRY, RECOVERY_RETRY, INPUT_CHANGE }

    public enum Review { PASS, REJECT, UNCERTAIN }

    public enum Basis { NEVER_DISPATCHED, PROVIDER_RESULT, BILLING_EVENT, AUTHORITATIVE_NOT_FOUND, DOCUMENTED_REJECTION }

    public enum Status { SETTLED, WAITING, REJECTED, RECOVERY_REQUIRED, PROOF_UNOWNED }

    /** @param generation input generation, 1 for the first input; @param retry attempt of that input, from 1 */
    public record Target(String key, int generation, int retry) {}

    /**
     * @param revisionSha256 production revision the caller works on; must be the request's current one
     * @param requiredRemainingKrw maximum cost of the mandatory later effects (QC included), kept inside the request limit
     * @param price the supplier price this send is quoted at, recorded with the dispatch (V2-04 binding); null for none
     */
    public record Call(Target target, String inputSha256, String revisionSha256, String currency, BigDecimal maximum,
            BigDecimal requiredRemainingKrw, Long itemId, DispatchPrice price) {
        public Call(Target target, String inputSha256, String revisionSha256, String currency, BigDecimal maximum,
                BigDecimal requiredRemainingKrw) {
            this(target, inputSha256, revisionSha256, currency, maximum, requiredRemainingKrw, null, null);
        }

        public Call(Target target, String inputSha256, String revisionSha256, String currency, BigDecimal maximum,
                BigDecimal requiredRemainingKrw, Long itemId) {
            this(target, inputSha256, revisionSha256, currency, maximum, requiredRemainingKrw, itemId, null);
        }
    }

    /** Supplier mode, route and price version of a send, frozen in the transaction that commits the dispatch. */
    public record DispatchPrice(String mode, String route, String priceVersion) {}

    /** Currency and maximum an attempt was reserved at; its request stays the same whatever the price is now. */
    public record Reserved(String currency, BigDecimal maximum) {}

    /** What the provider demonstrably said. Anything that does not prove execution or non-execution is {@link Unknown}. */
    public sealed interface Observation {
        /** Accepted only: an id proves neither execution nor a charge. */
        record Accepted(String providerRequestId, String state) implements Observation {}

        /** A verified result or usage bound to the provider's own request id. A null amount settles at the reservation. */
        record Executed(String providerRequestId, String state, String resultRef, String resultSha256, BigDecimal amount,
                String proofSha256, String proof) implements Observation {}

        /** The provider proved that the work ran and failed. A null amount settles at the reservation. */
        record ExecutedFailed(String providerRequestId, String state, BigDecimal amount, String proofSha256, String proof)
                implements Observation {}

        /** A response whose error contract guarantees that nothing ran; needs an enabled provider document. */
        record DocumentedRejection(String documentVersion, String proofSha256, String proof) implements Observation {}

        /** Cancelled, failed, expired, unreadable or lost without such a proof. */
        record Unknown(String providerRequestId, String state) implements Observation {}

        /** It ran and delivered files: the proof is kept first, then the files, and only then the result is adopted (§28). */
        record Produced(String providerRequestId, String state, BigDecimal amount, String proofSha256, String proof,
                java.util.List<com.aistudio.production.contract.MediaEffectPort.Payload> payloads) implements Observation {}
    }

    @FunctionalInterface
    public interface Sender {
        Observation send(long operationId);
    }

    public record Result(Status status, Long operationId, Outcome outcome) {}

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern TARGET = Pattern.compile("[A-Za-z0-9][A-Za-z0-9:#._-]{0,127}");
    /** Ids this application makes up for its own bookkeeping; they are never provider evidence. */
    private static final Pattern INTERNAL_ID = Pattern.compile("(?:fal-op|gemini-op|rejected|production|fake-op)[-:].*");

    private final ProductionCostMapper costs;
    private final EffectAttemptMapper mapper;
    private final BudgetReservationService budget;
    private final BudgetControlLock control;
    private final LockRetryingTransactions transactions;
    private final AuditService audit;
    private final AttemptFiles files;
    private final JsonMapper json;
    private final ProductionProviderJobMapper bindings;
    private final int imageRetries;
    private final int videoRetries;
    private final int unexecutedRetries;
    private final boolean documentedRejections;

    EffectAttemptService(ProductionCostMapper costs, EffectAttemptMapper mapper, BudgetReservationService budget,
            BudgetControlLock control, LockRetryingTransactions transactions, AuditService audit, AttemptFiles files,
            JsonMapper json, ProductionProviderJobMapper bindings,
            @Value("${ai-studio.production.attempts.image-quality-retries:2}") int imageRetries,
            @Value("${ai-studio.production.attempts.video-quality-retries:1}") int videoRetries,
            @Value("${ai-studio.production.attempts.unexecuted-retries:1}") int unexecutedRetries,
            @Value("${ai-studio.production.attempts.documented-rejections:false}") boolean documentedRejections) {
        if (imageRetries < 0 || imageRetries > 2 || videoRetries < 0 || videoRetries > 1 || unexecutedRetries < 0
                || unexecutedRetries > 1) {
            throw new IllegalArgumentException("Attempt limits exceed the approved values");
        }
        this.costs = costs;
        this.mapper = mapper;
        this.budget = budget;
        this.control = control;
        this.transactions = transactions;
        this.audit = audit;
        this.files = files;
        this.json = json;
        this.bindings = bindings;
        this.imageRetries = imageRetries;
        this.videoRetries = videoRetries;
        this.unexecutedRetries = unexecutedRetries;
        this.documentedRejections = documentedRejections;
    }

    // ---------------------------------------------------------------- what the request currently considers valid
    /** Moves the request to a production revision and reviewer. Earlier verdicts stop being current. */
    public void pointTo(StepOwner owner, String revisionSha256, String reviewer) {
        requireHash(revisionSha256, "revisionSha256");
        transactions.run(() -> {
            control.shared();
            requireRequest(owner);
            requireStep(owner);
            var pointer = mapper.pointer(owner.requestId());
            if (pointer == null) {
                mapper.insertPointer(owner.requestId(), revisionSha256, reviewer);
            } else if (!pointer.revisionSha256().equals(revisionSha256) || !pointer.reviewer().equals(reviewer)) {
                mapper.movePointer(owner.requestId(), revisionSha256, reviewer);
            }
        });
    }

    /** Global review, rights or catalog change: serialised with every reservation and permit, locks no request. */
    public void advancePolicy(Actor actor, String reason) {
        transactions.run(() -> {
            control.exclusive();
            mapper.advancePolicyGeneration();
            audit.record(actor, "MEDIA_POLICY_GENERATION_ADVANCE", "MEDIA_POLICY", 1, Map.of("reason", reason));
        });
    }

    // ---------------------------------------------------------------- verdicts
    /** Input identity of a review effect: which result, under which revision, by which reviewer. */
    public static String reviewInput(String resultSha256, String revisionSha256, String reviewer) {
        return CanonicalJson.sha256(Map.of("result", resultSha256, "spec", revisionSha256, "reviewer", reviewer));
    }

    /**
     * Records the answer of an applied review effect under the policy that review was dispatched with, never under the
     * one in force when the answer arrives.
     *
     * @return the verdict when it counts under the current revision, policy and reviewer, else null: the stored answer is
     *         evidence of its own conditions only and the result needs a new review
     */
    public Review recordVerdict(StepOwner owner, long operationId, long reviewOperationId) {
        return transactions.execute(() -> {
            control.shared();
            requireRequest(owner);
            requireStep(owner);
            Attempt review = requireAttempt(owner, reviewOperationId);
            Adopted answer = adopted(review);
            var pointer = mapper.pointer(owner.requestId());
            if (pointer == null || !review.inputSha256().equals(
                    reviewInput(resultHash(operationId), pointer.revisionSha256(), pointer.reviewer()))) {
                return null; // reviewed another revision or by another reviewer; the operation keeps that answer
            }
            Review outcome = Review.UNCERTAIN; // anything but a clear answer is uncertain and never passes
            for (Review value : Review.values()) {
                if (value.name().equals(answer.resultRef())) {
                    outcome = value;
                }
            }
            return storeVerdict(owner, operationId, review.policyGeneration(), outcome, answer.resultSha256());
        });
    }

    /** @param policy generation the review was dispatched under */
    Review recordVerdict(StepOwner owner, long operationId, long policy, Review outcome, String detailSha256) {
        requireHash(detailSha256, "detailSha256");
        return transactions.execute(() -> {
            control.shared();
            requireRequest(owner);
            requireStep(owner);
            return storeVerdict(owner, operationId, policy, outcome, detailSha256);
        });
    }

    /** Registers authenticated subscription evidence. The Worker approval accounts for execution independently of media. */
    public Review recordOperationalVision(StepOwner owner, long operationId, long policy, Review outcome,
            String detailSha256) {
        return recordVerdict(owner, operationId, policy, outcome, detailSha256);
    }

    public Review recordScoredVision(StepOwner owner, long operationId, long policy, Review outcome,
            String detailSha256, Integer score, String evidence) {
        if (score == null || outcome != Review.PASS) {
            return recordOperationalVision(owner, operationId, policy, outcome, detailSha256);
        }
        if (score < 0 || score > 100 || !com.aistudio.production.contract.PlanningJson.matches(evidence, detailSha256)) {
            throw new IllegalArgumentException("Invalid media quality score");
        }
        return transactions.execute(() -> {
            control.shared();
            requireRequest(owner);
            requireStep(owner);
            Review stored = storeVerdict(owner, operationId, policy, outcome, detailSha256);
            if (stored == Review.PASS && mapper.scoredV8(owner.requestId())) {
                var verdict = currentVerdict(requireAttempt(owner, operationId), mapper.pointer(owner.requestId()), policy);
                if (verdict.detailSha256().equals(detailSha256) && mapper.grade(verdict.id()) == null) {
                    audit.record(AuditService.Actor.system(), "V8_EFFECT_QUALITY", "production_effect_grade", verdict.id(),
                            Map.of("score", score, "detailSha256", detailSha256, "evidence", evidence));
                }
            }
            return stored;
        });
    }

    public record ScoredCandidate(Adopted result, String evidence) {}

    public ScoredCandidate bestScored(StepOwner owner, Target current, String input) {
        return transactions.execute(() -> {
            control.shared();
            requireRequest(owner);
            requireStep(owner);
            var pointer = mapper.pointer(owner.requestId());
            if (pointer == null || !mapper.scoredV8(owner.requestId())) {
                return null;
            }
            return mapper.rankedQuality(owner.requestId(), owner.stepId(), current.key(), current.generation(),
                    pointer.revisionSha256(), mapper.policyGeneration(), pointer.reviewer(), input).stream()
                    .filter(row -> !files.failed(row.operationId())
                            && com.aistudio.production.contract.PlanningJson.matches(row.evidence(), row.detailSha256()))
                    .map(row -> new ScoredCandidate(adopted(mapper.byId(row.operationId())), row.evidence()))
                    .findFirst().orElse(null);
        });
    }

    private boolean retryableVerdict(long requestId, Verdict verdict) {
        if (verdict == null) {
            return false;
        }
        if (Review.REJECT.name().equals(verdict.outcome())) {
            return true;
        }
        if (!Review.PASS.name().equals(verdict.outcome()) || !mapper.scoredV8(requestId)) {
            return false;
        }
        Integer grade = mapper.grade(verdict.id());
        return grade != null && grade < 80;
    }

    /** The first verdict of a (result, revision, policy, reviewer) is adopted; a later, different one is not recorded. */
    private Review storeVerdict(StepOwner owner, long operationId, long policy, Review outcome, String detailSha256) {
        Attempt attempt = requireAttempt(owner, operationId);
        String result = resultHash(operationId);
        var pointer = mapper.pointer(owner.requestId());
        if (!"SETTLED".equals(attempt.status()) || !Outcome.RESULT_ADOPTED.name().equals(attempt.receiptOutcome())
                || pointer == null) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Only a settled result can be reviewed.");
        }
        Verdict adopted = mapper.verdict(operationId, result, pointer.revisionSha256(), policy, pointer.reviewer());
        if (adopted == null) {
            mapper.insertVerdict(new Verdict(0, operationId, result, pointer.revisionSha256(), policy,
                    pointer.reviewer(), outcome.name(), detailSha256));
            adopted = mapper.verdict(operationId, result, pointer.revisionSha256(), policy, pointer.reviewer());
        }
        return policy == mapper.policyGeneration() ? Review.valueOf(adopted.outcome()) : null;
    }

    // ---------------------------------------------------------------- authorization of the next attempt
    /**
     * Authorises exactly one successor of {@code from}. Repeating the same request returns the stored authorization.
     *
     * @param basisId the user approval (RECOVERY_RETRY) or upstream change (INPUT_CHANGE); ignored for the other kinds,
     *        whose basis is the stored verdict or non-execution evidence
     * @param newInputSha256 INPUT_CHANGE only
     */
    public Target authorize(StepOwner owner, Kind kind, Target from, String basisId, String newInputSha256,
            BigDecimal nextMaximumKrw, BigDecimal requiredRemainingKrw) {
        return transactions.execute(() -> {
            control.shared();
            Request request = requireRequest(owner);
            Step step = requireStep(owner);
            requireTarget(from);
            long policy = mapper.policyGeneration();
            var pointer = mapper.pointer(owner.requestId());
            if (pointer == null) {
                throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET, "The request has no current revision.");
            }
            Attempt previous = attempt(owner, from);
            Authorization stored = mapper.byFrom(owner.requestId(), owner.stepId(), from.key(), from.generation(),
                    from.retry());
            if (stored != null) {
                return replay(stored, kind, from, basisId, newInputSha256, previous, pointer, policy);
            }
            if (!from.equals(current(owner, from.key()))) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "The attempt is no longer current.");
            }
            if (request.cancelled() || request.spendingBlocked() || !"RUNNING".equals(step.status())) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The request cannot start new attempts.");
            }
            if (kind == Kind.INPUT_CHANGE && previous != null && "RESERVED".equals(previous.status())
                    && !previous.dispatched()) {
                closeUnsent(request, previous, "SUPERSEDED_BEFORE_DISPATCH");
                files.applied(owner, mapper.byId(previous.id()), request.cancelled(), false);
                costs.apply(previous.id());
                previous = mapper.byId(previous.id());
            }
            if (!costs.outstanding(owner.requestId()).isEmpty() || mapper.undetermined(owner.requestId()) > 0) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "An effect of the request is unresolved.");
            }
            if (previous != null && (previous.executionBasis() == null || !previous.applied())) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The previous attempt is unresolved.");
            }
            String basisType;
            String id;
            String basisHash;
            String input;
            int limit;
            switch (kind) {
                case UNEXECUTED_RETRY -> {
                    requireOutcome(previous, Outcome.NOT_EXECUTED);
                    if (!permitted(owner, from, pointer)) {
                        // The unsent attempt was itself a regeneration whose rejection no longer counts (I-RV-01).
                        throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET, "The regeneration is no longer permitted.");
                    }
                    basisType = "UNEXECUTED_EVIDENCE";
                    id = "operation:" + previous.id();
                    basisHash = previous.basisSha256();
                    input = previous.inputSha256();
                    limit = unexecutedRetries;
                }
                case QUALITY_RETRY -> {
                    requireOutcome(previous, Outcome.RESULT_ADOPTED);
                    Verdict verdict = currentVerdict(previous, pointer, policy);
                    if (!retryableVerdict(owner.requestId(), verdict)) {
                        throw new ApiException(ErrorCode.POLICY_VIOLATION, "The current verdict does not authorize another attempt.");
                    }
                    basisType = "VERDICT";
                    id = "verdict:" + verdict.id();
                    basisHash = verdict.detailSha256();
                    input = previous.inputSha256();
                    limit = qualityLimit(from.key());
                }
                case RECOVERY_RETRY -> {
                    if (previous == null || !lost(owner, previous.id())) {
                        requireOutcome(previous, Outcome.EXECUTED_FAILED);
                    }
                    basisType = "USER_APPROVAL";
                    id = requireBasis(basisId);
                    basisHash = CanonicalJson.sha256(Map.of("approval", id, "operation", previous.id()));
                    input = previous.inputSha256();
                    limit = Integer.MAX_VALUE;
                }
                case INPUT_CHANGE -> {
                    requireHash(newInputSha256, "newInputSha256");
                    String known = previous != null ? previous.inputSha256() : authorizedInput(owner, from);
                    if (newInputSha256.equals(known)) {
                        throw new ApiException(ErrorCode.POLICY_VIOLATION, "The input did not change.");
                    }
                    basisType = "UPSTREAM_CHANGE";
                    id = requireBasis(basisId);
                    basisHash = CanonicalJson.sha256(Map.of("change", id, "input", newInputSha256));
                    input = newInputSha256;
                    limit = Integer.MAX_VALUE;
                }
                default -> throw new IllegalStateException();
            }
            if (kind != Kind.INPUT_CHANGE
                    && mapper.used(owner.requestId(), owner.stepId(), from.key(), kind.name()) >= limit) {
                throw new ApiException(ErrorCode.POLICY_VIOLATION, "The attempt limit is reached.");
            }
            requireRoom(request, nextMaximumKrw, requiredRemainingKrw);
            boolean change = kind == Kind.INPUT_CHANGE;
            var next = new Target(from.key(), change ? from.generation() + 1 : from.generation(),
                    change ? 1 : from.retry() + 1);
            mapper.authorize(owner.requestId(), owner.stepId(), from.key(), new Authorization(0, kind.name(),
                    from.generation(), from.retry(), next.generation(), next.retry(), input,
                    previous == null ? null : previous.id(), basisType, id, basisHash, pointer.revisionSha256(), policy),
                    limit);
            return next;
        });
    }

    private Target replay(Authorization stored, Kind kind, Target from, String basisId, String newInput,
            Attempt previous, EffectAttemptMapper.Pointer pointer, long policy) {
        boolean same = stored.kind().equals(kind.name()) && switch (kind) {
            case UNEXECUTED_RETRY, QUALITY_RETRY -> previous != null
                    && Objects.equals(stored.previousOperationId(), previous.id());
            case RECOVERY_RETRY -> Objects.equals(stored.basisId(), basisId);
            case INPUT_CHANGE -> Objects.equals(stored.basisId(), basisId) && stored.inputSha256().equals(newInput);
        };
        if (!same) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "The attempt already has a different successor.");
        }
        return new Target(from.key(), stored.toGeneration(), stored.toRetry());
    }

    // ---------------------------------------------------------------- execution
    /** Reserves, obtains the single dispatch permission, sends outside the transaction and records what was proved. */
    public Result execute(StepOwner owner, Call call, Sender sender) {
        requireTarget(call.target());
        requireHash(call.inputSha256(), "inputSha256");
        requireHash(call.revisionSha256(), "revisionSha256");
        if (call.maximum() == null || call.maximum().signum() <= 0 || call.requiredRemainingKrw() == null
                || call.requiredRemainingKrw().signum() < 0) {
            throw ApiException.validation("maximum", "must be greater than zero");
        }
        String currency = Money.currency("currency", call.currency());
        BigDecimal maximum = Money.original(call.maximum());
        Attempt attempt;
        try {
            attempt = transactions.execute(() -> reserve(owner, call, currency, maximum));
        } catch (ApiException e) {
            if (e.errorCode() == ErrorCode.BUDGET_EXCEEDED || e.errorCode() == ErrorCode.POLICY_VIOLATION
                    || e.errorCode() == ErrorCode.PREREQUISITE_NOT_MET) {
                return new Result(Status.REJECTED, null, null);
            }
            throw e;
        }
        if (attempt == null) {
            return new Result(Status.REJECTED, null, null);
        }
        Result replay = transactions.execute(() -> permit(owner, call, attempt.id()));
        if (replay != null) {
            return replay;
        }
        Observation observation;
        try {
            observation = sender.send(attempt.id());
        } catch (RuntimeException e) {
            observation = new Observation.Unknown(null, "SEND_FAILED");
        }
        return observe(owner, attempt.id(), observation == null ? new Observation.Unknown(null, "NO_RESPONSE") : observation);
    }

    /**
     * Attaches what a status query or a late response proved to an already dispatched attempt. The lease that sent it is
     * not required: evidence of a committed dispatch is accepted late, it never grants a new send.
     */
    public Result observe(StepOwner owner, long operationId, Observation observation) {
        boolean proved = transactions.execute(() -> {
            control.shared();
            requireRequest(owner);
            Attempt attempt = requireAttempt(owner, operationId);
            if (!attempt.dispatched()) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The attempt was never dispatched.");
            }
            Operation operation = costs.operation(operationId);
            return switch (observation) {
                case Observation.Accepted accepted -> {
                    requireProviderId(accepted.providerRequestId());
                    note(attempt, accepted.providerRequestId(), accepted.state());
                    yield attempt.evidenceHash() != null;
                }
                case Observation.Unknown unknown -> {
                    if (unknown.providerRequestId() != null && providerId(unknown.providerRequestId())) {
                        note(attempt, unknown.providerRequestId(), unknown.state());
                    }
                    if (attempt.evidenceHash() == null) {
                        costs.unknown(operationId);
                    }
                    yield attempt.evidenceHash() != null;
                }
                case Observation.Executed done -> {
                    requireProviderId(done.providerRequestId());
                    requireHash(done.resultSha256(), "resultSha256");
                    note(attempt, done.providerRequestId(), done.state());
                    prove(attempt, operation, Basis.PROVIDER_RESULT, done.proofSha256(), new Evidence(
                            Outcome.RESULT_ADOPTED, done.providerRequestId(), operation.originalCurrency(),
                            amount(done.amount(), operation), done.resultRef(), done.resultSha256(), done.proof()));
                    yield true;
                }
                case Observation.Produced produced -> {
                    requireProviderId(produced.providerRequestId());
                    requireHash(produced.proofSha256(), "proofSha256");
                    note(attempt, produced.providerRequestId(), produced.state());
                    files.prove(attempt, operation, produced);
                    yield attempt.evidenceHash() != null;
                }
                case Observation.ExecutedFailed failed -> {
                    requireProviderId(failed.providerRequestId());
                    note(attempt, failed.providerRequestId(), failed.state());
                    prove(attempt, operation, Basis.PROVIDER_RESULT, failed.proofSha256(), new Evidence(
                            Outcome.EXECUTED_FAILED, failed.providerRequestId(), operation.originalCurrency(),
                            amount(failed.amount(), operation), null, null, failed.proof()));
                    yield true;
                }
                case Observation.DocumentedRejection rejection -> {
                    if (!documentedRejections || rejection.documentVersion() == null
                            || rejection.documentVersion().isBlank()) {
                        if (attempt.evidenceHash() == null) {
                            costs.unknown(operationId);
                        }
                        yield attempt.evidenceHash() != null;
                    }
                    prove(attempt, operation, Basis.DOCUMENTED_REJECTION, rejection.proofSha256(), new Evidence(
                            Outcome.NOT_EXECUTED, null, operation.originalCurrency(), BigDecimal.ZERO, null, null,
                            "document " + rejection.documentVersion() + ": " + rejection.proof()));
                    yield true;
                }
            };
        });
        if (!proved && observation instanceof Observation.Produced produced) {
            return recoverFiles(owner, operationId, produced.payloads());
        }
        if (!proved) {
            return new Result(observation instanceof Observation.Accepted ? Status.WAITING : Status.RECOVERY_REQUIRED,
                    operationId, null);
        }
        return settle(owner, operationId);
    }

    /** Whether the provider's execution is already proved for this media operation, with or without its files. */
    public boolean produced(StepOwner owner, long operationId) {
        requireAttempt(owner, operationId);
        return files.proved(operationId);
    }

    /**
     * Adopts the files of a proved execution: stage, publish, then evidence and settlement. Nothing here calls the
     * provider. A failure that may pass leaves the proof for later until the deadline fixed when it was stored; after
     * it, after a cancel or for an unusable bundle the effect settles as executed but failed with the proved amount.
     *
     * @param payloads freshly delivered files, or null to use only what is already staged
     */
    public Result recoverFiles(StepOwner owner, long operationId,
            java.util.List<com.aistudio.production.contract.MediaEffectPort.Payload> payloads) {
        requireAttempt(owner, operationId);
        if (files.proved(operationId) && !owned(owner, operationId)) {
            return quarantineUnowned(owner, operationId, Status.RECOVERY_REQUIRED);
        }
        var outcome = files.adopt(owner, operationId, payloads);
        if (outcome == AttemptFiles.State.PENDING) {
            return new Result(Status.RECOVERY_REQUIRED, operationId, null);
        }
        boolean adopted = transactions.execute(() -> {
            control.shared();
            Request request = requireRequest(owner);
            Attempt attempt = requireAttempt(owner, operationId);
            if (attempt.evidenceHash() != null) {
                return true;
            }
            var proof = ownProof(attempt);
            if (proof == null) {
                return false;
            }
            boolean failed = outcome == AttemptFiles.State.FAILED || request.cancelled();
            String result = files.close(owner, attempt, failed);
            if (result == null && !failed) {
                return false; // the staged set changed meanwhile
            }
            Operation operation = costs.operation(operationId);
            prove(attempt, operation, Basis.PROVIDER_RESULT, proof.proofSha256(), new Evidence(
                    failed ? Outcome.EXECUTED_FAILED : Outcome.RESULT_ADOPTED, proof.providerRequestId(),
                    operation.originalCurrency(), new BigDecimal(proof.amount()),
                    failed ? null : "media:" + files.item(operationId), failed ? null : result, proof.proof()));
            return true;
        });
        return adopted ? settle(owner, operationId) : new Result(Status.RECOVERY_REQUIRED, operationId, null);
    }

    /**
     * Applies a settled receipt in the caller's fenced use; required before any further effect of the request. The receipt
     * and its cost stand whatever became of the files: lost ones only make the result unusable ({@link #lost}), and a
     * cancelled request does not need them.
     */
    public void apply(StepOwner owner, long operationId) {
        boolean unneeded = requireAttempt(owner, operationId).applied()
                || transactions.execute(() -> costs.lockRequest(owner.requestId())).cancelled();
        var stored = unneeded ? AttemptFiles.State.READY : files.stored(operationId);
        if (stored == AttemptFiles.State.PENDING) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Settled media files are unavailable.");
        }
        transactions.run(() -> {
            control.shared();
            Request request = requireRequest(owner);
            requireStep(owner);
            Attempt attempt = requireAttempt(owner, operationId);
            if (!"SETTLED".equals(attempt.status()) || attempt.reservationOpen()) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The attempt is not settled.");
            }
            if (!attempt.applied()) {
                files.applied(owner, attempt, request.cancelled(), stored == AttemptFiles.State.FAILED);
            }
            costs.apply(operationId);
        });
    }

    /** Whether an adopted result can no longer be used because its stored files were lost before its first use. */
    public boolean lost(StepOwner owner, long operationId) {
        Attempt attempt = requireAttempt(owner, operationId);
        return Outcome.RESULT_ADOPTED.name().equals(attempt.receiptOutcome()) && files.failed(operationId);
    }

    /** An applied, adopted result. @param target identity of its attempt, also the target key of its media item */
    public record Adopted(long operationId, String inputSha256, String resultRef, String resultSha256, Long itemId,
            String target) {}

    public Adopted adopted(StepOwner owner, long operationId) {
        return adopted(requireAttempt(owner, operationId));
    }

    /** @return null when no step of the request has an adopted result for the target */
    public Adopted adopted(long requestId, String key) {
        Attempt attempt = mapper.adopted(requestId, key);
        return attempt == null ? null : adopted(attempt);
    }

    private Adopted adopted(Attempt attempt) {
        if (!Outcome.RESULT_ADOPTED.name().equals(attempt.receiptOutcome()) || !attempt.applied()
                || files.failed(attempt.id())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The attempt has no adopted result.");
        }
        Evidence evidence = json.readValue(costs.operation(attempt.id()).evidenceJson(),
                ProductionCostService.EvidenceRecord.class).evidence();
        return new Adopted(attempt.id(), attempt.inputSha256(), evidence.resultRef(), evidence.resultHash(),
                files.item(attempt.id()), attempt.logicalTarget() + "@" + attempt.inputGeneration() + "." + attempt.retryNo());
    }

    public boolean isUsdImage(StepOwner owner, long operationId) {
        return transactions.execute(() -> {
            requireStep(owner);
            var attempt = requireAttempt(owner, operationId);
            return attempt.logicalTarget().startsWith("image:")
                    && "USD".equals(costs.operation(operationId).originalCurrency());
        });
    }

    public record ImageJob(String providerRequestId, String inputSha256) {}

    public record VideoJob(String providerRequestId, String inputSha256, long itemId, Reserved reservation) {}

    /** Recovery view for a dispatched video owned by this step. */
    public VideoJob videoJob(StepOwner owner, long operationId) {
        return falJob(owner, operationId, false);
    }

    public VideoJob falJob(StepOwner owner, long operationId, boolean image) {
        return transactions.execute(() -> {
            requireStep(owner);
            var attempt = requireAttempt(owner, operationId);
            Long itemId = files.item(operationId);
            if (!attempt.dispatched() || !attempt.logicalTarget().startsWith(image ? "image:" : "video:") || itemId == null) {
                throw new IllegalArgumentException("Operation is not a dispatched video");
            }
            var operation = costs.operation(operationId);
            return new VideoJob(attempt.providerRequestId(), attempt.inputSha256(), itemId,
                    new Reserved(operation.originalCurrency(), operation.estimateOriginal()));
        });
    }

    /** An accepted image job owned by the current step, for a read-only supplier recovery. */
    public ImageJob imageJob(StepOwner owner, long operationId) {
        return transactions.execute(() -> {
            requireStep(owner);
            var attempt = requireAttempt(owner, operationId);
            if (!attempt.dispatched() || !attempt.logicalTarget().startsWith("image:")) {
                throw new IllegalArgumentException("Operation is not a dispatched image");
            }
            return new ImageJob(attempt.providerRequestId(), attempt.inputSha256());
        });
    }

    /**
     * The reservation of the target's attempt once nothing can be sent for it any more (dispatched or settled), so the
     * same request is repeated without a new quote; null while the target may still send and must be priced now.
     */
    public Reserved reserved(StepOwner owner, Target target) {
        requireTarget(target);
        return transactions.execute(() -> {
            requireStep(owner);
            Attempt attempt = attempt(owner, target);
            if (attempt == null || !(attempt.dispatched() || "SETTLED".equals(attempt.status()))) {
                return null;
            }
            Operation operation = costs.operation(attempt.id());
            return new Reserved(operation.originalCurrency(), operation.estimateOriginal());
        });
    }

    /** Mode, route and price version frozen with the dispatch of the step's attempt; null when its send recorded none. */
    public DispatchPrice dispatchPrice(StepOwner owner, long operationId) {
        return transactions.execute(() -> {
            requireStep(owner);
            requireAttempt(owner, operationId);
            var binding = bindings.binding(operationId);
            return binding == null ? null : new DispatchPrice(binding.mode(), binding.route(), binding.priceVersion());
        });
    }

    /** Provider evidence committed for an attempt before its files: what it proves is never asked for again. */
    public record Proved(String providerRequestId, BigDecimal amount, String proofSha256, String proof) {}

    /**
     * The committed proof of the step's dispatched attempt; null when there is none, or when it does not belong to this
     * attempt (another request, provider job or changed record), in which case only the provider's own record counts.
     */
    public Proved proved(StepOwner owner, long operationId) {
        return transactions.execute(() -> {
            requireStep(owner);
            var proof = ownProof(requireAttempt(owner, operationId));
            return proof == null ? null : new Proved(proof.providerRequestId(), new BigDecimal(proof.amount()),
                    proof.proofSha256(), proof.proof());
        });
    }

    /**
     * The one check before a stored proof is trusted, for every path that uses it (files, local recovery, deadline,
     * cancel, settlement): intact, of this dispatched attempt, of its request and of its provider job.
     */
    private AttemptFiles.Proof ownProof(Attempt attempt) {
        if (!attempt.dispatched() || attempt.providerRequestId() == null || !files.proved(attempt.id())) {
            return null;
        }
        AttemptFiles.Proof proof;
        try {
            proof = files.proof(attempt);
        } catch (ApiException damaged) {
            return null;
        }
        return costs.operation(attempt.id()).requestHash().equals(proof.requestHash())
                && attempt.providerRequestId().equals(proof.providerRequestId()) ? proof : null;
    }

    private boolean owned(StepOwner owner, long operationId) {
        return transactions.execute(() -> ownProof(requireAttempt(owner, operationId)) != null);
    }

    /**
     * A stored proof that is not this effect's own is never used: nothing is read, adopted or settled on it and nothing
     * is sent again. The effect stays unknown for the administrator's recovery; the proof is kept as it is.
     */
    public Result unowned(StepOwner owner, long operationId) {
        return quarantineUnowned(owner, operationId, Status.PROOF_UNOWNED);
    }

    private Result quarantineUnowned(StepOwner owner, long operationId, Status status) {
        return transactions.execute(() -> {
            costs.lockRequest(owner.requestId());
            requireStep(owner);
            var attempt = requireAttempt(owner, operationId);
            if ("SETTLED".equals(attempt.status())) {
                return new Result(Status.SETTLED, operationId, Outcome.valueOf(attempt.receiptOutcome()));
            }
            costs.unknown(operationId);
            return new Result(status, operationId, null);
        });
    }

    public static final String PROOF_UNOWNED = "EFFECT_PROOF_UNOWNED";
    private static final String ADMIN_CHARGE_PROOF = "; adminChargeVerification";

    public record UnownedCharge(String requestHash, String jobId, DispatchPrice binding,
            java.time.Instant dispatchedAt, String settledProofSha256) {}

    public UnownedCharge unownedCharge(long requestId, long operationId, String storedSha, String jobId,
            String route) {
        return transactions.execute(() -> {
            var request = costs.lockRequest(requestId);
            return checkUnownedCharge(request, operationId, storedSha, jobId, route);
        });
    }

    private UnownedCharge checkUnownedCharge(Request request, long id, String storedSha, String jobId, String route) {
        var attempt = mapper.byId(id);
        if (request == null || attempt == null || attempt.requestId() != request.id()) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        var operation = costs.operation(id);
        var binding = bindings.binding(id);
        if (!PIPELINE.equals(request.pipelineVersion()) || !attempt.dispatched()
                || attempt.logicalTarget() == null || !attempt.logicalTarget().startsWith("image:")
                || !"USD".equals(operation.originalCurrency()) || !jobId.equals(attempt.providerRequestId())
                || binding == null || !"REAL".equals(binding.mode()) || !route.equals(binding.route())
                || !storedSha.equals(files.storedProofSha256(attempt))) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "The stored proof subject or dispatch binding differs.");
        }
        String settledProof = null;
        if ("SETTLED".equals(attempt.status()) && Outcome.EXECUTED_FAILED.name().equals(attempt.receiptOutcome())
                && Basis.PROVIDER_RESULT.name().equals(attempt.executionBasis())
                && operation.receiptEventId() != null && !operation.reservationOpen()
                && json.readValue(operation.evidenceJson(), ProductionCostService.EvidenceRecord.class)
                        .evidence().proof().endsWith(ADMIN_CHARGE_PROOF)) {
            settledProof = attempt.basisSha256();
        } else {
            var proof = ownProof(attempt);
            if (!"UNKNOWN".equals(attempt.status()) || !operation.reservationOpen()
                    || operation.receiptEventId() != null || attempt.evidenceHash() != null
                    || attempt.executionBasis() != null
                    || !PROOF_UNOWNED.equals(mapper.stepError(attempt.stepId()))
                    || (proof != null && ownsBillingJob(proof.proof(), jobId))) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The operation has no unresolved unowned proof.");
            }
        }
        return new UnownedCharge(operation.requestHash(), jobId,
                new DispatchPrice(binding.mode(), binding.route(), binding.priceVersion()),
                mapper.dispatchedAt(id), settledProof);
    }

    public static boolean ownsBillingJob(String proof, String jobId) {
        return proof != null && proof.startsWith("fal Billing Events; request=" + jobId + ";");
    }

    public boolean replayChargeCommand(String keyHash, String fingerprint) {
        String recorded = mapper.chargeCommandFingerprint(keyHash);
        if (recorded != null && !recorded.equals(fingerprint)) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT,
                    "The Idempotency-Key was already used with a different request.");
        }
        return recorded != null;
    }

    public void resolveUnownedCharge(long requestId, long id, String storedSha, String reason, Actor actor,
            String keyHash, String fingerprint, UnownedCharge inspected, Observation.Produced charge) {
        if (actor.type() != AuditService.ActorType.ADMIN || actor.userId() == null) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        transactions.run(() -> {
            // Serialize command keys across production requests without holding the lock during provider I/O.
            control.exclusive();
            if (!replayChargeCommand(keyHash, fingerprint)) {
                commitUnownedCharge(requestId, id, storedSha, reason, actor, keyHash, fingerprint, inspected, charge);
            }
        });
    }

    private void commitUnownedCharge(long requestId, long id, String storedSha, String reason, Actor actor,
            String keyHash, String fingerprint, UnownedCharge inspected, Observation.Produced charge) {
        var request = costs.lockRequest(requestId);
        var current = checkUnownedCharge(request, id, storedSha, inspected.jobId(), inspected.binding().route());
        if (!current.requestHash().equals(inspected.requestHash()) || !current.binding().equals(inspected.binding())
                || !current.dispatchedAt().equals(inspected.dispatchedAt())) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "The operation changed during charge verification.");
        }
        if (current.settledProofSha256() != null) {
            if (charge != null && !current.settledProofSha256().equals(charge.proofSha256())) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "A different charge proof was already settled.");
            }
            audit.record(actor, "PRODUCTION_EFFECT_CHARGE_REPLAYED", "production_charge_command", keyHash,
                    Map.of("fingerprint", fingerprint, "operationId", id, "result", "EXECUTED_FAILED"));
            return;
        }
        var operation = costs.operation(id);
        if (charge == null || !current.jobId().equals(charge.providerRequestId())
                || !ownsBillingJob(charge.proof(), current.jobId()) || charge.amount() == null
                || charge.amount().signum() < 0 || charge.amount().compareTo(operation.estimateOriginal()) > 0) {
            throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET, "No matching charge within the existing reservation.");
        }
        prove(mapper.byId(id), operation, Basis.PROVIDER_RESULT, charge.proofSha256(),
                new Evidence(Outcome.EXECUTED_FAILED, current.jobId(), operation.originalCurrency(), charge.amount(),
                        null, null, charge.proof() + ADMIN_CHARGE_PROOF));
        finish(request, mapper.byId(id));
        audit.record(actor, "PRODUCTION_EFFECT_CHARGE_VERIFIED", "production_charge_command", keyHash,
                Map.of("fingerprint", fingerprint, "operationId", id, "storedProofSha256", storedSha,
                        "newProofSha256", charge.proofSha256(), "providerRequestId", current.jobId(),
                        "amount", charge.amount().toPlainString(), "currency", operation.originalCurrency(),
                        "reason", reason, "result", "EXECUTED_FAILED"));
    }

    /** An effect of the step that is not settled and applied yet. */
    public record Open(long operationId, String target, boolean dispatched, boolean settled) {}

    public java.util.List<Open> open(StepOwner owner) {
        return mapper.open(owner.requestId(), owner.stepId());
    }

    /**
     * Ends a reservation that was never sent and can no longer be: the request is cancelled, it is not the current attempt,
     * or it was reserved under an earlier policy or permission. One that is still valid is left for its own execution.
     *
     * @return true when the reservation was closed as not executed and applied
     */
    public boolean closeSuperseded(StepOwner owner, long operationId) {
        return transactions.execute(() -> {
            control.shared();
            Request request = requireRequest(owner);
            requireStep(owner);
            Attempt attempt = requireAttempt(owner, operationId);
            var target = new Target(attempt.logicalTarget(), attempt.inputGeneration(), attempt.retryNo());
            var pointer = mapper.pointer(owner.requestId());
            if (attempt.dispatched() || attempt.evidenceHash() != null || !"RESERVED".equals(attempt.status())
                    || pointer == null || (!request.cancelled() && attempt.policyGeneration() == mapper.policyGeneration()
                            && target.equals(current(owner, target.key())) && permitted(owner, target, pointer))) {
                return false;
            }
            closeUnsent(request, attempt, request.cancelled() ? "CANCELLED_BEFORE_DISPATCH" : "SUPERSEDED_BEFORE_DISPATCH");
            files.applied(owner, mapper.byId(operationId), request.cancelled(), false);
            costs.apply(operationId);
            return true;
        });
    }

    public boolean dispatched(StepOwner owner, long operationId) {
        return requireAttempt(owner, operationId).dispatched();
    }

    public long policyGeneration() {
        return mapper.policyGeneration();
    }

    /** The target's current (generation, retry); only that attempt may be reserved or dispatched. */
    public Target current(StepOwner owner, String key) {
        Authorization latest = mapper.latest(owner.requestId(), owner.stepId(), key);
        return latest == null ? new Target(key, 1, 1) : new Target(key, latest.toGeneration(), latest.toRetry());
    }

    // ---------------------------------------------------------------- transactions
    private Attempt reserve(StepOwner owner, Call call, String currency, BigDecimal maximum) {
        control.shared();
        Request request = requireRequest(owner);
        Step step = requireStep(owner);
        Target target = call.target();
        String key = EffectKey.forAttempt(request.id(), step.stage(), target.key(), target.generation(), target.retry());
        String hash = CanonicalJson.sha256(Map.of("input", call.inputSha256(), "currency", currency, "maximum",
                maximum.toPlainString()));
        Attempt existing = attempt(owner, target);
        if (existing != null) {
            Operation operation = costs.operation(existing.id());
            if (!operation.requestHash().equals(hash) || !existing.inputSha256().equals(call.inputSha256())) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "The effect request changed.");
            }
            return existing;
        }
        Authorization authorization = null;
        if (request.cancelled() || request.spendingBlocked() || !valid(owner, request, call)
                || !"RUNNING".equals(step.status()) || !costs.outstanding(request.id()).isEmpty()
                || mapper.undetermined(request.id()) > 0
                || (step.stage().compareTo(ProductionStage.SCRIPT) > 0 && !mapper.scriptApproved(request.id()))) {
            return null;
        }
        if (target.generation() != 1 || target.retry() != 1) {
            authorization = mapper.byTo(request.id(), step.id(), target.key(), target.generation(), target.retry());
            if (authorization == null || !authorization.inputSha256().equals(call.inputSha256())) {
                return null;
            }
        }
        BigDecimal committed = costs.committedKrw(request.id());
        long reservation = budget.createProductionReservation(new ReserveCommand("production:" + key,
                request.channelId(), "PRODUCTION_" + step.stage().name(), currency, maximum));
        BigDecimal limit = limit(request);
        if (limit == null || committed.add(costs.estimateKrw(reservation)).add(call.requiredRemainingKrw())
                .compareTo(limit) > 0) {
            throw new ApiException(ErrorCode.BUDGET_EXCEEDED, "The production request exceeds its budget.");
        }
        requireStep(owner);
        mapper.reserve(request.id(), step.id(), key, hash, reservation, target.key(), target.generation(),
                target.retry(), call.inputSha256(), authorization == null ? null : authorization.id(),
                mapper.policyGeneration());
        Attempt reserved = attempt(owner, target);
        if (call.itemId() != null) {
            files.bind(owner, call.itemId(), reserved);
        }
        return reserved;
    }

    /** @return null when this caller, and only this caller, may send */
    private Result permit(StepOwner owner, Call call, long id) {
        control.shared();
        Request request = requireRequest(owner);
        Step step = requireStep(owner);
        Attempt attempt = requireAttempt(owner, id);
        if ("SETTLED".equals(attempt.status())) {
            return new Result(Status.SETTLED, id, Outcome.valueOf(attempt.receiptOutcome()));
        }
        if (attempt.evidenceHash() != null) {
            return finish(request, attempt);
        }
        if (attempt.dispatched()) {
            costs.unknown(id);
            return new Result(Status.RECOVERY_REQUIRED, id, null);
        }
        DispatchBudget decision = request.cancelled() ? DispatchBudget.BLOCKED
                : budget.checkProductionDispatch(request.channelId(), attempt.reservationId());
        if (request.cancelled() || decision == DispatchBudget.PERIOD_ENDED || !valid(owner, request, call)
                || attempt.policyGeneration() != mapper.policyGeneration()) {
            return closeUnsent(request, attempt, request.cancelled() ? "CANCELLED_BEFORE_DISPATCH"
                    : decision == DispatchBudget.PERIOD_ENDED ? "BUDGET_PERIOD_ENDED" : "SUPERSEDED_BEFORE_DISPATCH");
        }
        BigDecimal limit = limit(request);
        if (request.spendingBlocked() || decision != DispatchBudget.ALLOWED || limit == null
                || costs.committedKrw(request.id()).add(call.requiredRemainingKrw()).compareTo(limit) > 0
                || !"RUNNING".equals(step.status()) || mapper.undetermined(request.id()) > 0
                || costs.outstanding(request.id()).stream().anyMatch(other -> other.id() != id)) {
            return new Result(Status.RECOVERY_REQUIRED, id, null);
        }
        if (costs.dispatch(id, owner.leaseOwner(), owner.leaseEpoch()) != 1) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The dispatch lease is no longer current.");
        }
        if (call.price() != null && bindings.bind(new ProductionProviderJobMapper.DispatchBinding(id,
                call.price().mode(), call.price().route(), call.price().priceVersion())) != 1) {
            throw new IllegalStateException("Supplier dispatch binding could not be persisted");
        }
        return null;
    }

    /** Still the current attempt, of the current revision, and (for a quality retry) of a verdict that still rejects. */
    private boolean valid(StepOwner owner, Request request, Call call) {
        var pointer = mapper.pointer(request.id());
        if (pointer == null || !pointer.revisionSha256().equals(call.revisionSha256())
                || !call.target().equals(current(owner, call.target().key()))) {
            return false;
        }
        return permitted(owner, call.target(), pointer);
    }

    /** A retry of something never executed exercises the permission of the attempt it repeats. */
    private boolean permitted(StepOwner owner, Target target, EffectAttemptMapper.Pointer pointer) {
        Authorization authorization = mapper.byTo(owner.requestId(), owner.stepId(), target.key(), target.generation(),
                target.retry());
        while (authorization != null && Kind.UNEXECUTED_RETRY.name().equals(authorization.kind())) {
            if (authorization.fromGeneration() == 1 && authorization.fromRetry() == 1) {
                return true;
            }
            authorization = mapper.byTo(owner.requestId(), owner.stepId(), target.key(), authorization.fromGeneration(),
                    authorization.fromRetry());
        }
        if (authorization == null) {
            return target.generation() == 1 && target.retry() == 1;
        }
        if (!Kind.QUALITY_RETRY.name().equals(authorization.kind())) {
            return true;
        }
        Verdict verdict = currentVerdict(mapper.byId(authorization.previousOperationId()), pointer,
                mapper.policyGeneration());
        return retryableVerdict(owner.requestId(), verdict)
                && authorization.basisId().equals("verdict:" + verdict.id());
    }

    private Verdict currentVerdict(Attempt attempt, EffectAttemptMapper.Pointer pointer, long policy) {
        return mapper.verdict(attempt.id(), resultHash(attempt.id()), pointer.revisionSha256(), policy,
                pointer.reviewer());
    }

    private Result closeUnsent(Request request, Attempt attempt, String reason) {
        Operation operation = costs.operation(attempt.id());
        prove(attempt, operation, Basis.NEVER_DISPATCHED, CanonicalJson.sha256(Map.of("reason", reason, "operation",
                attempt.id())), new Evidence(Outcome.NOT_EXECUTED, null, operation.originalCurrency(), BigDecimal.ZERO,
                        null, null, reason));
        return finish(request, mapper.byId(attempt.id()));
    }

    private void prove(Attempt attempt, Operation operation, Basis basis, String basisHash, Evidence evidence) {
        requireHash(basisHash, "proofSha256");
        if (evidence.proof() == null || evidence.proof().isBlank() || evidence.proof().length() > 2000
                || evidence.amount().signum() < 0) {
            throw ApiException.validation("evidence", "complete bounded provider evidence is required");
        }
        Evidence normalized = new Evidence(evidence.outcome(), evidence.externalRef(), evidence.currency(),
                Money.original(evidence.amount()), evidence.resultRef(), evidence.resultHash(), evidence.proof());
        String hash = ProductionCostService.evidenceHash(normalized);
        if (attempt.evidenceHash() != null) {
            if (!attempt.evidenceHash().equals(hash)) {
                costs.blockSpending(attempt.requestId());
                mapper.holdCostEvidence(attempt.requestId());
            }
            return;
        }
        if (mapper.saveEvidence(attempt.id(), hash, json.writeValueAsString(
                new ProductionCostService.EvidenceRecord(basis.name(), normalized)), basis.name(), basisHash) != 1) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Evidence cannot be recorded.");
        }
    }

    /** Evidence is committed before settlement; a crash in between is settled here without another send. */
    private Result settle(StepOwner owner, long operationId) {
        return transactions.execute(() -> {
            control.shared();
            Request request = requireRequest(owner);
            return finish(request, requireAttempt(owner, operationId));
        });
    }

    private Result finish(Request request, Attempt attempt) {
        if (!"SETTLED".equals(attempt.status())) {
            Operation operation = costs.operation(attempt.id());
            Evidence evidence = json.readValue(operation.evidenceJson(), ProductionCostService.EvidenceRecord.class)
                    .evidence();
            long event = budget.settleProduction(new EventCommand(attempt.reservationId(),
                    "production:settle:" + attempt.id(), evidence.amount(), evidence.externalRef(), null, null,
                    evidence.proof(), null, Actor.system()), evidence.outcome() == Outcome.NOT_EXECUTED);
            if (evidence.amount().compareTo(operation.estimateOriginal()) > 0) {
                costs.blockSpending(request.id());
                mapper.holdCostEvidence(request.id());
            }
            costs.settle(attempt.id(), evidence.outcome().name(), event);
            return new Result(Status.SETTLED, attempt.id(), evidence.outcome());
        }
        return new Result(Status.SETTLED, attempt.id(), Outcome.valueOf(attempt.receiptOutcome()));
    }

    // ---------------------------------------------------------------- checks
    private void requireRoom(Request request, BigDecimal nextMaximumKrw, BigDecimal requiredRemainingKrw) {
        BigDecimal limit = limit(request);
        if (nextMaximumKrw == null || nextMaximumKrw.signum() <= 0 || requiredRemainingKrw == null
                || requiredRemainingKrw.signum() < 0 || limit == null
                || costs.committedKrw(request.id()).add(nextMaximumKrw).add(requiredRemainingKrw).compareTo(limit) > 0) {
            throw new ApiException(ErrorCode.BUDGET_EXCEEDED, "The attempt does not fit the request budget.");
        }
    }

    private BigDecimal limit(Request request) {
        BigDecimal active = costs.typeLimit(request.channelId(), request.contentType());
        return active == null ? null : ProductionMediaBudget.requestLimit(active.min(request.limitKrw()));
    }

    private int qualityLimit(String key) {
        return key.startsWith("image:") ? imageRetries : key.startsWith("video:") ? videoRetries : 0;
    }

    private String authorizedInput(StepOwner owner, Target target) {
        Authorization authorization = mapper.byTo(owner.requestId(), owner.stepId(), target.key(), target.generation(),
                target.retry());
        return authorization == null ? null : authorization.inputSha256();
    }

    private Attempt attempt(StepOwner owner, Target target) {
        return mapper.attempt(owner.requestId(), owner.stepId(), target.key(), target.generation(), target.retry());
    }

    private String resultHash(long operationId) {
        Operation operation = costs.operation(operationId);
        return operation.evidenceJson() == null ? ""
                : Objects.toString(json.readValue(operation.evidenceJson(), ProductionCostService.EvidenceRecord.class)
                        .evidence().resultHash(), "");
    }

    private void note(Attempt attempt, String providerRequestId, String state) {
        if (mapper.observed(attempt.id(), providerRequestId, state) != 1) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "Conflicting provider request id.");
        }
    }

    private static BigDecimal amount(BigDecimal proved, Operation operation) {
        return proved == null ? operation.estimateOriginal() : proved;
    }

    private static void requireOutcome(Attempt attempt, Outcome outcome) {
        if (attempt == null || !"SETTLED".equals(attempt.status()) || attempt.reservationOpen()
                || !outcome.name().equals(attempt.receiptOutcome())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The previous attempt does not allow this.");
        }
    }

    private Attempt requireAttempt(StepOwner owner, long id) {
        Attempt attempt = mapper.byId(id);
        if (attempt == null || attempt.logicalTarget() == null || attempt.requestId() != owner.requestId()
                || attempt.stepId() != owner.stepId()) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The attempt does not belong to the step.");
        }
        return attempt;
    }

    private Request requireRequest(StepOwner owner) {
        Request request = costs.lockRequest(owner.requestId());
        if (request == null) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        if (!PIPELINE.equals(request.pipelineVersion())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The request does not use effect attempts.");
        }
        return request;
    }

    private Step requireStep(StepOwner owner) {
        Step step = costs.step(owner.requestId(), owner.stepId());
        if (step == null || !costs.owns(owner.requestId(), owner.leaseOwner(), owner.leaseEpoch())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The step lease is not current.");
        }
        return step;
    }

    private static void requireTarget(Target target) {
        if (target == null || target.key() == null || !TARGET.matcher(target.key()).matches() || target.generation() < 1
                || target.retry() < 1) {
            throw ApiException.validation("target", "must identify a logical effect attempt");
        }
    }

    private static String requireBasis(String id) {
        if (id == null || id.isBlank() || id.length() > 128) {
            throw ApiException.validation("basisId", "must identify the approval or change");
        }
        return id;
    }

    private static void requireProviderId(String id) {
        if (!providerId(id)) {
            throw ApiException.validation("providerRequestId", "must be the provider's own request id");
        }
    }

    private static boolean providerId(String id) {
        return id != null && !id.isBlank() && id.length() <= 128 && !INTERNAL_ID.matcher(id).matches();
    }

    private static void requireHash(String value, String field) {
        if (value == null || !SHA256.matcher(value).matches()) {
            throw ApiException.validation(field, "must be a lowercase SHA-256");
        }
    }
}
