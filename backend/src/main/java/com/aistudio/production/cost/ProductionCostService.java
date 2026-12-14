package com.aistudio.production.cost;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.aistudio.audit.AuditService;
import com.aistudio.audit.AuditService.Actor;
import com.aistudio.budget.BudgetReservationService;
import com.aistudio.budget.BudgetReservationService.DispatchBudget;
import com.aistudio.budget.BudgetReservationService.EventCommand;
import com.aistudio.budget.BudgetReservationService.ReserveCommand;
import com.aistudio.budget.Money;
import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.EffectKey;
import com.aistudio.production.contract.MediaEffectPort;
import com.aistudio.production.media.storage.MediaMetadata;
import com.aistudio.production.media.storage.MediaProfileMapper;
import com.aistudio.production.contract.MediaProfile;
import com.aistudio.production.contract.ProductionMediaBudget;
import com.aistudio.production.contract.ProductionMediaSupplier;
import com.aistudio.production.contract.RealMediaEffectPort;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.contract.MediaStore;
import com.aistudio.production.media.storage.WorkspaceMediaStore;
import com.aistudio.production.media.MediaAvailability;
import java.io.IOException;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.planning.PlanningResultMapper;
import com.aistudio.production.contract.DiscoveryProvider;
import com.aistudio.production.contract.ProductionCostPort;
import com.aistudio.production.contract.ProductionDiscovery;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.discovery.DiscoveryInputs;
import com.aistudio.production.discovery.DiscoveryResponseCodec;
import com.aistudio.production.discovery.DiscoveryResponseException;
import com.aistudio.production.discovery.DiscoveryResponseValidator;
import com.aistudio.production.discovery.persistence.ProductionDiscoveryMapper;
import com.aistudio.production.cost.ProductionCostMapper.Operation;
import com.aistudio.production.cost.ProductionCostMapper.Request;
import com.aistudio.production.cost.ProductionCostMapper.Step;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.db.BudgetControlLock;
import com.aistudio.shared.db.LockRetryingTransactions;

import tools.jackson.databind.json.JsonMapper;

@Service
public class ProductionCostService implements ProductionCostPort, MediaEffectPort, RealMediaEffectPort {
    private record Dispatch(EffectResult replay, PricedRequest send) {}
    record EvidenceRecord(String key, Evidence evidence) {}
    private record Completion(Evidence evidence, String body) {}

    private final ProductionCostMapper mapper;
    private final BudgetReservationService budget;
    private final BudgetControlLock control;
    private final LockRetryingTransactions transactions;
    private final com.aistudio.production.cost.FakeProvider provider;
    private final JsonMapper json;
    private final ProductionDiscoveryMapper discovery;
    private final ObjectProvider<DiscoveryProvider> discoveryProvider;
    private final PlanningResultMapper planning;
    private final MediaCostMapper media;
    private final String mediaRoot;
    private final MediaAvailability mediaAvailability;
    private final ProductionProviderJobMapper jobs;
    private final AuditService audit;
    private final boolean realDispatchEnabled;
    private final boolean fakeDispatchEnabled;
    private final MediaProfileMapper mediaProfiles;

    private record StoredMediaProof(String effectKey, String requestHash, String providerRequestId,
            String providerResultId, String amount,
            String currency, String evidenceReference) {}

    private record MediaRecovery(MediaCostMapper.Item item, boolean cancelled, Operation operation,
            List<MediaCostMapper.Asset> assets) {}

    ProductionCostService(ProductionCostMapper mapper, BudgetReservationService budget, BudgetControlLock control,
            LockRetryingTransactions transactions, com.aistudio.production.cost.FakeProvider provider, JsonMapper json,
            ProductionDiscoveryMapper discovery, ObjectProvider<DiscoveryProvider> discoveryProvider,
            PlanningResultMapper planning, MediaCostMapper media,
            @Value("${ai-studio.production.media.storage-root:}") String mediaRoot, MediaAvailability mediaAvailability, ProductionProviderJobMapper jobs, AuditService audit,
            MediaProfileMapper mediaProfiles,
            @Value("${ai-studio.production.media.real-dispatch-enabled:false}") boolean realDispatchEnabled,
            @Value("${ai-studio.production.media.providers.fake-dispatch-enabled:false}") boolean fakeDispatchEnabled) {
        this.mapper = mapper;
        this.budget = budget;
        this.control = control;
        this.transactions = transactions;
        this.provider = provider;
        this.json = json;
        this.discovery = discovery;
        this.discoveryProvider = discoveryProvider;
        this.planning = planning;
        this.media = media;
        this.mediaRoot = mediaRoot;
        this.mediaAvailability = mediaAvailability;
        this.jobs = jobs;
        this.audit = audit;
        this.realDispatchEnabled = realDispatchEnabled;
        this.fakeDispatchEnabled = fakeDispatchEnabled;
        this.mediaProfiles = mediaProfiles;
    }

    @Override
    public EffectResult executeEffect(StepOwner owner, String effectKey, String requestHash, PricedRequest request) {
        return execute(owner, effectKey, requestHash, request, false, null,
                (id, priced) -> new Completion(provider.send(id, priced), null));
    }

    public EffectResult executeDiscovery(StepOwner owner, ProductionDiscovery.Input input, BigDecimal maximumAmount) {
        var generator = discoveryProvider.getIfAvailable();
        if (generator == null) {
            return result(Disposition.REJECTED);
        }
        Step step = mapper.step(owner.requestId(), owner.stepId());
        if (step == null || step.stage() != ProductionStage.DISCOVER || owner.requestId() != input.requestId()) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
        }
        String key = EffectKey.forInput(owner.requestId(), step.stage(), step.targetKey(), step.inputGeneration());
        var price = new PricedRequest("KRW", maximumAmount, null);
        String hash = DiscoveryInputs.sha256(input);
        return execute(owner, key, hash, price, true, null, (id, priced) -> {
            String body;
            try {
                var response = generator.generate(input);
                DiscoveryResponseValidator.validate(input, response);
                body = DiscoveryResponseCodec.canonicalJson(response);
            } catch (DiscoveryResponseException | DiscoveryProvider.InvalidResponse e) {
                return new Completion(new Evidence(Outcome.EXECUTED_FAILED, "fake:" + id, "KRW",
                        priced.maximumAmount(), null, null, "FAKE discovery response format rejected"), null);
            }
            return new Completion(new Evidence(Outcome.RESULT_ADOPTED, "fake:" + id, "KRW", priced.maximumAmount(),
                    "discovery:" + owner.requestId(), CanonicalJson.sha256Hex(body), "FAKE discovery response"), body);
        });
    }

    private EffectResult execute(StepOwner owner, String effectKey, String requestHash, PricedRequest request,
            boolean discoveryEffect, PlanningJson.Encoded planningInput, BiFunction<Long, PricedRequest, Completion> send) {
        if (!hash(requestHash)) {
            throw ApiException.validation("requestHash", "must be a lowercase SHA-256");
        }
        if (request == null || request.maximumAmount() == null || request.maximumAmount().signum() <= 0) {
            throw ApiException.validation("maximumAmount", "must be greater than zero");
        }
        PricedRequest priced = new PricedRequest(Money.currency("currency", request.currency()),
                Money.original(request.maximumAmount()), request.fakeScenario());
        String pricedHash = pricedHash(requestHash, priced);
        Operation operation;
        try {
            operation = transactions.execute(() -> reserve(owner, effectKey, pricedHash, priced, discoveryEffect, planningInput, null));
        } catch (ApiException e) {
            if (e.errorCode() == ErrorCode.BUDGET_EXCEEDED || e.errorCode() == ErrorCode.POLICY_VIOLATION
                    || e.errorCode() == ErrorCode.PREREQUISITE_NOT_MET) {
                return result(Disposition.REJECTED);
            }
            throw e;
        }
        if (operation == null) {
            return result(Disposition.REJECTED);
        }
        // Only the transaction that commits the dispatch transition returns permission to send.
        Dispatch dispatch = transactions.execute(() -> permit(owner, operation.id(), priced));
        if (dispatch.replay() != null) {
            return dispatch.replay();
        }
        Completion completion;
        try {
            completion = send.apply(operation.id(), dispatch.send());
        } catch (RuntimeException e) {
            quarantine(operation);
            if (discoveryEffect || planningInput != null) {
                return result(Disposition.RECOVERY_REQUIRED);
            }
            throw e;
        }
        if (completion.evidence() == null) {
            quarantine(operation);
            return result(Disposition.RECOVERY_REQUIRED);
        }
        return new EffectResult(Disposition.RECEIPT,
                reconcile(operation.id(), "fake-response", completion.evidence(), completion.body()));
    }

    public EffectResult executePlanning(StepOwner owner, ProductionStage stage, PlanningJson.Encoded input,
            BigDecimal maximumKrw, Supplier<Object> generate, Function<Object, Object> normalize) {
        Step step = mapper.step(owner.requestId(), owner.stepId());
        if (step == null || step.stage() != stage || !isPlanningStage(stage)) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
        }
        String key = EffectKey.forInput(owner.requestId(), stage, step.targetKey(), step.inputGeneration());
        return execute(owner, key, input.hash(), new PricedRequest("KRW", maximumKrw, null), false, input,
                (id, priced) -> {
                    Object returned = generate.get();
                    PlanningJson.Encoded body;
                    try {
                        Object response = normalize.apply(returned);
                        Class<?> resultType = switch (stage) {
                            case RESEARCH -> ProductionPlanning.Research.class;
                            case SCRIPT -> ProductionPlanning.Script.class;
                            case SCENES -> ProductionPlanning.Scenes.class;
                            default -> throw new IllegalStateException("Unsupported planning step");
                        };
                        if (!resultType.isInstance(response)) {
                            throw new IllegalArgumentException("Unexpected planning response type");
                        }
                        if (response instanceof ProductionPlanning.Research research && research.sources() != null
                                && research.sources().stream().filter(Objects::nonNull)
                                        .anyMatch(source -> source.status() == ProductionPlanning.SourceStatus.VERIFIED)) {
                            throw new IllegalArgumentException("FAKE planning cannot record a verified source");
                        }
                        body = PlanningJson.body(response);
                    } catch (IllegalArgumentException invalid) {
                        return new Completion(new Evidence(Outcome.EXECUTED_FAILED, "fake:" + id, "KRW",
                                priced.maximumAmount(), null, null, "FAKE planning response format rejected"), null);
                    }
                    return new Completion(new Evidence(Outcome.RESULT_ADOPTED, "fake:" + id, "KRW",
                            priced.maximumAmount(), "planning:" + id, body.hash(), "FAKE planning response"),
                            body.json());
                });
    }

    public PlanningResultMapper.Stored planningResponse(StepOwner owner, Receipt expected) {
        Step step = requireStep(owner);
        Operation operation = mapper.operation(expected.operationId());
        var result = planning.get(expected.operationId());
        if (!isPlanningStage(step.stage()) || operation == null || result == null
                || operation.productionRequestId() != owner.requestId() || operation.productionStepId() != step.id()
                || !"SETTLED".equals(operation.status()) || operation.reservationOpen()
                || expected.outcome() != Outcome.RESULT_ADOPTED || !receipt(operation).equals(expected)
                || !("planning:" + operation.id()).equals(expected.resultRef())
                || !expected.resultHash().equals(result.bodyHash())
                || !PlanningJson.matches(result.bodyJson(), result.bodyHash())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Planning receipt does not match its result.");
        }
        return result;
    }

    private void savePlanningResponse(Operation operation, Evidence evidence, String body) {
        if (!("planning:" + operation.id()).equals(evidence.resultRef())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
        }
        if (operation.evidenceHash() == null) {
            if (!PlanningJson.matches(body, evidence.resultHash())
                    || planning.saveBody(operation.id(), evidence.resultHash(), body) != 1) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Planning response cannot be stored.");
            }
        }
        var stored = planning.get(operation.id());
        if (stored == null || !evidence.resultHash().equals(stored.bodyHash())
                || !PlanningJson.matches(stored.bodyJson(), stored.bodyHash())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Planning response is required.");
        }
    }

    private static boolean isPlanningStage(ProductionStage stage) {
        return stage == ProductionStage.RESEARCH || stage == ProductionStage.SCRIPT || stage == ProductionStage.SCENES;
    }

    public boolean ownsDiscoveryReceipt(StepOwner owner, Receipt expected) {
        Step step = requireStep(owner);
        Operation operation = mapper.operation(expected.operationId());
        return step.stage() == ProductionStage.DISCOVER && operation != null
                && operation.productionRequestId() == owner.requestId() && operation.productionStepId() == step.id()
                && "SETTLED".equals(operation.status()) && !operation.reservationOpen()
                && receipt(operation).equals(expected);
    }

    public boolean appliedDiscoveryReceipt(long requestId, long operationId, String responseHash) {
        Operation operation = mapper.operation(operationId);
        if (operation == null || operation.productionRequestId() != requestId || !operation.applied()
                || !"SETTLED".equals(operation.status()) || operation.reservationOpen()) {
            return false;
        }
        Step step = mapper.step(requestId, operation.productionStepId());
        var receipt = receipt(operation);
        return step != null && step.stage() == ProductionStage.DISCOVER && receipt.outcome() == Outcome.RESULT_ADOPTED
                && ("discovery:" + requestId).equals(receipt.resultRef()) && responseHash.equals(receipt.resultHash());
    }

    private Operation reserve(StepOwner owner, String key, String hash, PricedRequest priced, boolean discoveryEffect,
            PlanningJson.Encoded planningInput, MediaCostMapper.Item mediaItem) {
        control.shared();
        Request request = requireRequest(owner.requestId());
        rejectAttemptPipeline(request);
        Step step = requireStep(owner);
        if (discoveryEffect != (ProductionDiscovery.supportsPipeline(request.pipelineVersion())
                && step.stage() == ProductionStage.DISCOVER)) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
        }
        boolean planningEffect = ProductionPlanning.supportsPipeline(request.pipelineVersion())
                && isPlanningStage(step.stage());
        if (planningEffect != (planningInput != null)) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
        }
        boolean mediaEffect = mediaPipeline(request.pipelineVersion())
                && (step.stage() == ProductionStage.IMAGE || step.stage() == ProductionStage.TTS);
        if (mediaEffect != (mediaItem != null) || (mediaItem != null
                && (mediaItem.kind() != step.stage() || mediaItem.generation() != step.inputGeneration()))) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
        }
        String target = mediaItem == null ? step.targetKey() : mediaItem.targetKey();
        if (!EffectKey.forInput(request.id(), step.stage(), target, step.inputGeneration()).equals(key)) {
            throw ApiException.validation("effectKey", "does not identify the owned step input");
        }
        Operation previous = mapper.byEffect(key);
        if (previous != null) {
            if ((mediaItem != null && !Objects.equals(mediaItem.operationId(), previous.id()))
                    || !previous.requestHash().equals(hash) || !previous.originalCurrency().equals(priced.currency())
                    || previous.estimateOriginal().compareTo(priced.maximumAmount()) != 0) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "The effect request changed.");
            }
            if (planningEffect) {
                var fixed = planning.get(previous.id());
                if (fixed == null || !planningInput.hash().equals(fixed.inputHash())
                        || !planningInput.json().equals(fixed.inputJson())) {
                    throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Fixed planning input mismatch.");
                }
            }
            return previous;
        }
        if ((discoveryEffect && step.inputGeneration() != 1) || request.cancelled() || request.spendingBlocked()
                || !"RUNNING".equals(step.status()) || !mapper.outstanding(request.id()).isEmpty()) {
            return null;
        }
        if (mapper.releasedGenerations(request.id(), step.stage(), target, step.inputGeneration())
                != step.inputGeneration() - 1) {
            return null;
        }
        BigDecimal current = mapper.committedKrw(request.id());
        long reservation = budget.createProductionReservation(new ReserveCommand("production:" + key,
                request.channelId(), "PRODUCTION_" + step.stage().name(), priced.currency(), priced.maximumAmount()));
        BigDecimal limit = limit(request);
        if (limit == null || current.add(mapper.estimateKrw(reservation)).compareTo(limit) > 0) {
            throw new ApiException(ErrorCode.BUDGET_EXCEEDED, "The production request exceeds its budget.");
        }
        requireStep(owner);
        mapper.reserve(request.id(), step.id(), key, hash, reservation);
        Operation operation = mapper.byEffect(key);
        if (mediaItem != null && media.bind(mediaItem.id(), operation.id(), owner.leaseEpoch()) != 1) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
        }
        if (planningEffect) {
            planning.begin(operation.id(), request.id(), step.id(), ProductionPlanning.VERSION,
                    planningInput.hash(), planningInput.json());
        }
        return operation;
    }

    private Dispatch permit(StepOwner owner, long id, PricedRequest priced) {
        return permit(owner, id, priced, true);
    }

    /**
     * @param mayDispatch false for a recovery presentation without a provider payload: every closing decision
     *        (stored receipt, stored evidence, not executed on cancel or period end) is the same, but an operation
     *        that could still be sent is left reserved for the next execute presentation.
     */
    private Dispatch permit(StepOwner owner, long id, PricedRequest priced, boolean mayDispatch) {
        control.shared();
        Request request = requireRequest(owner.requestId());
        Step step = requireStep(owner);
        Operation operation = mapper.operation(id);
        if ("SETTLED".equals(operation.status())) {
            return new Dispatch(new EffectResult(Disposition.RECEIPT, receipt(operation)), null);
        }
        if (operation.evidenceHash() != null) {
            return new Dispatch(new EffectResult(Disposition.RECEIPT, finish(request, operation)), null);
        }
        if (operation.dispatched()) {
            return new Dispatch(result(Disposition.RECOVERY_REQUIRED), null);
        }
        BigDecimal limit = limit(request);
        DispatchBudget decision = request.cancelled() ? DispatchBudget.BLOCKED
                : budget.checkProductionDispatch(request.channelId(), operation.reservationId());
        if (request.cancelled() || decision == DispatchBudget.PERIOD_ENDED) {
            String reason = request.cancelled() ? "CANCELLED_BEFORE_DISPATCH" : "BUDGET_PERIOD_ENDED";
            Evidence evidence = new Evidence(Outcome.NOT_EXECUTED, null, operation.originalCurrency(),
                    BigDecimal.ZERO, null, null, reason);
            requireStep(owner);
            save(operation, "local-no-dispatch", normalize(operation, "local-no-dispatch", evidence));
            return new Dispatch(new EffectResult(Disposition.RECEIPT, finish(request, mapper.operation(id))), null);
        }
        if (request.spendingBlocked() || decision != DispatchBudget.ALLOWED || limit == null
                || mapper.committedKrw(request.id()).compareTo(limit) > 0
                || !"RUNNING".equals(step.status())
                || mapper.outstanding(request.id()).stream().anyMatch(other -> other.id() != id)) {
            return new Dispatch(result(Disposition.RECOVERY_REQUIRED), null);
        }
        if (!mayDispatch) {
            return new Dispatch(result(Disposition.RECOVERY_REQUIRED), null);
        }
        if (mapper.dispatch(id, owner.leaseOwner(), owner.leaseEpoch()) != 1) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The dispatch lease is no longer current.");
        }
        return new Dispatch(null, priced);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CostState readCostState(long requestId) {
        // Mapper reads participate in the executor transaction when called from completion.
        Boolean blocked = mapper.spendingBlocked(requestId);
        if (blocked == null) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        List<Receipt> receipts = new ArrayList<>();
        boolean unresolved = false;
        for (Operation operation : mapper.outstanding(requestId)) {
            unresolved |= !"SETTLED".equals(operation.status()) || operation.reservationOpen();
            if ("SETTLED".equals(operation.status()) && !operation.applied()) {
                receipts.add(receipt(operation));
            }
        }
        return new CostState(unresolved, blocked, receipts);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void markReceiptApplied(StepOwner owner, long operationId) {
        requireRequest(owner.requestId());
        requireStep(owner);
        Operation operation = mapper.operation(operationId);
        if (operation == null || operation.productionStepId() != owner.stepId()
                || operation.productionRequestId() != owner.requestId() || !"SETTLED".equals(operation.status())
                || operation.reservationOpen()) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Receipt does not belong to the owned step.");
        }
        mapper.apply(operationId);
    }

    @Override
    public Receipt reconcile(long operationId, String evidenceKey, Evidence evidence) {
        return reconcile(operationId, evidenceKey, evidence, null);
    }

    private Receipt reconcile(long operationId, String evidenceKey, Evidence evidence, String body) {
        Long requestId = mapper.requestId(operationId);
        if (requestId == null) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        boolean accepted = transactions.execute(() -> {
            control.shared();
            Request request = requireRequest(requestId);
            rejectAttemptPipeline(request);
            Operation operation = mapper.operation(operationId);
            Long mediaItemId = media.byOperation(operationId);
            if (mediaItemId != null) {
                var frozen = media.lock(requestId, operation.productionStepId(), mediaItemId);
                if (evidence == null || evidence.outcome() == Outcome.RESULT_ADOPTED
                        || frozen.executionProofSha256() != null
                        || (operation.dispatched() && operation.evidenceHash() == null)) {
                    throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Use the media recovery path.");
                }
            }
            Evidence normalized = normalize(operation, evidenceKey, evidence);
            if (operation.evidenceHash() != null && !operation.evidenceHash().equals(evidenceHash(normalized))) {
                mapper.blockSpending(requestId);
                return false;
            }
            Step step = mapper.step(requestId, operation.productionStepId());
            if (ProductionDiscovery.supportsPipeline(request.pipelineVersion()) && step.stage() == ProductionStage.DISCOVER
                    && normalized.outcome() == Outcome.RESULT_ADOPTED) {
                if (operation.evidenceHash() == null) {
                    if (body == null || discovery.saveResponse(requestId, operationId, body, normalized.resultHash()) != 1) {
                        throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Discovery response is required.");
                    }
                }
                var stored = discovery.generated(requestId);
                if (stored == null || !Objects.equals(stored.operationId(), operationId)
                        || !normalized.resultHash().equals(stored.responseHash())
                        || !normalized.resultHash().equals(CanonicalJson.sha256Hex(stored.responseJson()))
                        || !("discovery:" + requestId).equals(normalized.resultRef())) {
                    throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Discovery evidence does not match.");
                }
            }
            if (ProductionPlanning.supportsPipeline(request.pipelineVersion()) && isPlanningStage(step.stage())
                    && normalized.outcome() == Outcome.RESULT_ADOPTED) {
                savePlanningResponse(operation, normalized, body);
            }
            if (operation.evidenceHash() == null) {
                save(operation, evidenceKey, normalized);
            }
            return true;
        });
        if (!accepted) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "Conflicting final provider evidence.");
        }
        // A crash between transactions leaves evidence available for settlement without another send.
        return transactions.execute(() -> {
            control.shared();
            Request request = requireRequest(requestId);
            return finish(request, mapper.operation(operationId));
        });
    }

    @Override
    public EffectResult execute(MediaEffectPort.Item item, BigDecimal maximumKrw, MediaEffectPort.FakeProvider sender) {
        StepOwner owner = item.owner();
        if (!mediaAvailability.ready()) {
            return recover(item);
        }
        Operation operation;
        PricedRequest priced = new PricedRequest("KRW", Money.original(maximumKrw), null);
        if (priced.maximumAmount().signum() <= 0) {
            throw ApiException.validation("maximumAmount", "must be greater than zero");
        }
        try {
            operation = transactions.execute(() -> {
                control.shared();
                Request request = requireRequest(owner.requestId());
                if (!MediaProfile.PIPELINE.equals(request.pipelineVersion())) {
                    throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Fixture profile required.");
                }
                Step step = requireStep(owner);
                MediaCostMapper.Item frozen = requireMediaItem(item);
                String key = EffectKey.forInput(request.id(), step.stage(), frozen.targetKey(), frozen.generation());
                String hash = pricedHash(frozen.inputSha256(), priced);
                return reserve(owner, key, hash, priced, false, null, frozen);
            });
        } catch (ApiException e) {
            if (e.errorCode() == ErrorCode.BUDGET_EXCEEDED || e.errorCode() == ErrorCode.POLICY_VIOLATION
                    || e.errorCode() == ErrorCode.PREREQUISITE_NOT_MET) {
                return result(Disposition.REJECTED);
            }
            throw e;
        }
        if (operation == null) {
            return result(Disposition.REJECTED);
        }
        Dispatch dispatch = transactions.execute(() -> permit(owner, operation.id(), priced));
        if (dispatch.replay() != null) {
            return dispatch.replay().disposition() == Disposition.RECEIPT ? dispatch.replay() : recover(item);
        }
        MediaEffectPort.ProviderResult returned;
        try {
            returned = sender.send(operation.id());
            recordMediaProof(item, operation, returned.proof());
        } catch (RuntimeException e) {
            quarantine(operation);
            return result(Disposition.RECOVERY_REQUIRED);
        }
        try {
            stageMedia(item, returned.payloads());
        } catch (IOException e) {
            return result(Disposition.RECOVERY_REQUIRED);
        } catch (IllegalArgumentException e) {
            return finalizeMedia(item, List.of(), true);
        }
        return recover(item);
    }

    /** v2-media-3 effects are owned by {@link EffectAttemptService}; free-text evidence never reaches them. */
    private static void rejectAttemptPipeline(Request request) {
        if (EffectAttemptService.PIPELINE.equals(request.pipelineVersion())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Use the effect attempt path.");
        }
    }

    private static boolean mediaPipeline(String pipeline) {
        return MediaProfile.PIPELINE.equals(pipeline) || RealMediaProfile.PIPELINE.equals(pipeline);
    }

    private record RealSend(MediaCostMapper.Item item, Operation operation) {}

    @Override
    public EffectResult executeReal(MediaEffectPort.Item item, ProductionMediaSupplier.Quote quote,
            ProductionMediaSupplier supplier) {
        var binding = supplier.binding();
        if (!validBinding(binding) || !dispatchEnabled(binding.mode()) || !mediaAvailability.protectedReady()) {
            return recover(item);
        }
        if (quote == null || !quote.validUntil().isAfter(Instant.now()) || quote.maximumAmount().signum() <= 0) {
            return result(Disposition.REJECTED);
        }
        var capability = supplier.capability();
        var owner = item.owner();
        var priced = new PricedRequest(Money.currency("currency", quote.currency()), Money.original(quote.maximumAmount()), null);
        RealSend pending;
        try {
            pending = transactions.execute(() -> {
                control.shared();
                var request = requireRequest(owner.requestId());
                requireStep(owner);
                var frozen = requireMediaItem(item);
                var contract = json.readTree(frozen.inputJson());
                if (!RealMediaProfile.PIPELINE.equals(request.pipelineVersion()) || !matchesCapability(frozen, capability)
                        || !quote.sku().equals(capability.sku()) || !quote.sku().equals(contract.path("sku").asText())
                        || !quote.priceVersion().equals(contract.path("priceVersion").asText())
                        || !capability.namespace().equals(contract.path("providerNamespace").asText())) {
                    throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Supplier or quote differs from frozen input.");
                }
                if (!matchesSupplierMode(request.id(), binding)) {
                    return null;
                }
                var operation = reserve(owner, mediaKey(item, frozen), pricedHash(frozen.inputSha256(), priced),
                        priced, false, null, frozen);
                return new RealSend(frozen, operation);
            });
        } catch (ApiException e) {
            if (e.errorCode() == ErrorCode.BUDGET_EXCEEDED || e.errorCode() == ErrorCode.POLICY_VIOLATION
                    || e.errorCode() == ErrorCode.PREREQUISITE_NOT_MET) {
                return result(Disposition.REJECTED);
            }
            throw e;
        }
        if (pending == null || pending.operation() == null) {
            return result(Disposition.REJECTED);
        }
        var operation = pending.operation();
        Dispatch permit = transactions.execute(() -> {
            var decision = permit(owner, operation.id(), priced, quote.validUntil().isAfter(Instant.now()));
            if (decision.send() != null) {
                if (jobs.bind(new ProductionProviderJobMapper.DispatchBinding(operation.id(),
                        binding.mode().name(), binding.route(), quote.priceVersion())) != 1) {
                    throw new IllegalStateException("Supplier dispatch binding could not be persisted");
                }
                if (quote.riskApproval() != null) {
                    audit.record(Actor.system(), "PRODUCTION_PROVIDER_RISK_ACCEPTED", "provider_operation",
                            operation.id(), Map.of("approval", quote.riskApproval(), "reservationId", operation.reservationId(),
                                    "inputSha256", pending.item().inputSha256(), "mode", binding.mode().name(),
                                    "route", binding.route(), "currency", quote.currency(),
                                    "maximumAmount", quote.maximumAmount(), "quoteValidUntil", quote.validUntil()));
                }
            }
            return decision;
        });
        if (permit.send() == null) {
            return permit.replay() != null && permit.replay().disposition() == Disposition.RECEIPT
                    ? permit.replay() : recoverReal(item, supplier);
        }
        try {
            var frozen = pending.item();
            var response = supplier.submit(new ProductionMediaSupplier.Permit(operation.id(), mediaKey(item, frozen),
                    frozen.inputSha256(), quote), frozen.inputJson());
            if (response instanceof ProductionMediaSupplier.Completed completed) {
                return completeReal(item, operation, completed.result());
            }
            if (response instanceof ProductionMediaSupplier.Accepted accepted && capability.asynchronous()
                    && capability.namespace().equals(accepted.jobId().namespace())) {
                var job = accepted.jobId();
                transactions.run(() -> {
                    control.shared();
                    requireRequest(owner.requestId());
                    Instant now = Instant.now();
                    jobs.insert(new ProductionProviderJobMapper.Job(operation.id(), job.namespace(), job.value(), now,
                            CanonicalJson.sha256(Map.of("jobId", job.value(), "namespace", job.namespace())), now));
                });
                return result(Disposition.WAITING);
            }
        } catch (RuntimeException e) {
            quarantine(operation);
            return result(Disposition.RECOVERY_REQUIRED);
        }
        quarantine(operation);
        return result(Disposition.RECOVERY_REQUIRED);
    }

    private boolean dispatchEnabled(RealMediaProfile.SupplierMode mode) {
        return mode == RealMediaProfile.SupplierMode.FAKE ? fakeDispatchEnabled : realDispatchEnabled;
    }

    private static boolean validBinding(ProductionMediaSupplier.Binding binding) {
        return binding != null && binding.mode() != null && binding.route() != null && !binding.route().isBlank();
    }

    private boolean matchesSupplierMode(long requestId, ProductionMediaSupplier.Binding binding) {
        var profile = mediaProfiles.find(requestId);
        return validBinding(binding) && profile != null && PlanningJson.matches(profile.json(), profile.hash())
                && binding.mode().name().equals(json.readTree(profile.json()).path("supplierMode").asText());
    }

    private record RealRecovery(Operation operation, ProductionMediaSupplier.RecoveryCharge charge, boolean cancelled) {}

    @Override
    public EffectResult recoverReal(MediaEffectPort.Item item, ProductionMediaSupplier supplier) {
        var replay = recover(item);
        if (replay.disposition() != Disposition.RECOVERY_REQUIRED) {
            return replay;
        }
        var owner = item.owner();
        var capability = supplier.capability();
        var binding = supplier.binding();
        var recovery = transactions.execute(() -> {
            var request = requireRequest(owner.requestId());
            requireStep(owner);
            var frozen = requireMediaItem(item);
            var contract = json.readTree(frozen.inputJson());
            if (!RealMediaProfile.PIPELINE.equals(request.pipelineVersion()) || frozen.operationId() == null
                    || frozen.executionProofSha256() != null || !matchesCapability(frozen, capability)
                    || !capability.sku().equals(contract.path("sku").asText())
                    || !capability.namespace().equals(contract.path("providerNamespace").asText())) {
                return null;
            }
            var op = mapper.operation(frozen.operationId());
            var dispatched = jobs.binding(op.id());
            if (!op.dispatched() || !matchesSupplierMode(request.id(), binding) || dispatched == null
                    || !dispatched.mode().equals(binding.mode().name()) || !dispatched.route().equals(binding.route())
                    || !dispatched.priceVersion().equals(contract.path("priceVersion").asText())) {
                return null;
            }
            return new RealRecovery(op, new ProductionMediaSupplier.RecoveryCharge(capability.sku(), dispatched.priceVersion(),
                    op.originalCurrency(), op.estimateOriginal()), request.cancelled());
        });
        if (recovery == null) {
            return replay;
        }
        var operation = recovery.operation();
        var stored = jobs.find(operation.id());
        if (stored == null || !stored.providerNamespace().equals(capability.namespace())) {
            return replay;
        }
        if (stored.nextPollAt() != null && stored.nextPollAt().isAfter(Instant.now())) {
            return result(Disposition.WAITING);
        }
        var job = new ProductionMediaSupplier.JobId(stored.providerNamespace(), stored.providerJobId());
        try {
            var observed = supplier.poll(job);
            return switch (observed.state()) {
                case PENDING -> {
                    var now = Instant.now();
                    var due = observed.nextPollAt();
                    transactions.run(() -> jobs.defer(owner, operation.id(),
                            due == null || !due.isAfter(now) ? now.plusSeconds(2) : due));
                    yield result(Disposition.WAITING);
                }
                case UNKNOWN -> {
                    quarantine(operation);
                    yield replay;
                }
                case SUCCEEDED, FAILED, CANCELLED -> completeReal(item, operation,
                        supplier.retrieve(job, recovery.charge(), recovery.cancelled()));
            };
        } catch (RuntimeException e) {
            // The queue identity stays attached for another read. No charge is known until retrieval yields proof.
            quarantine(operation);
            return replay;
        }
    }

    @Override
    public void attachKnownJob(long operationId, ProductionMediaSupplier.JobId job, String evidenceSha256, Actor actor) {
        if (actor == null || actor.type() != AuditService.ActorType.ADMIN || actor.userId() == null
                || evidenceSha256 == null || !evidenceSha256.matches("[0-9a-f]{64}")) {
            throw new ApiException(ErrorCode.POLICY_VIOLATION, "Administrative evidence is required.");
        }
        Long requestId = mapper.requestId(operationId);
        if (requestId == null) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        transactions.run(() -> {
            control.shared();
            var request = requireRequest(requestId);
            var operation = mapper.operation(operationId);
            Long itemId = media.byOperation(operationId);
            if (!RealMediaProfile.PIPELINE.equals(request.pipelineVersion()) || !operation.dispatched()
                    || itemId == null) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            }
            var item = media.lock(requestId, operation.productionStepId(), itemId);
            if (item == null || !job.namespace().equals(json.readTree(item.inputJson()).path("providerNamespace").asText())) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Supplier namespace differs.");
            }
            var existing = jobs.find(operationId);
            if (existing != null) {
                if (!existing.providerNamespace().equals(job.namespace()) || !existing.providerJobId().equals(job.value())
                        || !existing.submissionSha256().equals(evidenceSha256)) {
                    throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "Conflicting supplier job evidence.");
                }
                return;
            }
            if (!"UNKNOWN".equals(operation.status()) || operation.evidenceHash() != null) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Operation is not awaiting job evidence.");
            }
            Instant now = Instant.now();
            jobs.insert(new ProductionProviderJobMapper.Job(operationId, job.namespace(), job.value(), now,
                    evidenceSha256, now));
            audit.record(actor, "PRODUCTION_PROVIDER_JOB_ATTACHED", "provider_operation", operationId,
                    Map.of("evidenceSha256", evidenceSha256));
        });
    }

    private EffectResult completeReal(MediaEffectPort.Item item, Operation operation, MediaEffectPort.ProviderResult returned) {
        recordMediaProof(item, operation, returned.proof());
        if (returned.payloads().isEmpty()) {
            return finalizeMedia(item, List.of(), true);
        }
        try {
            stageMedia(item, returned.payloads());
        } catch (IOException e) {
            return result(Disposition.RECOVERY_REQUIRED);
        } catch (IllegalArgumentException e) {
            return finalizeMedia(item, List.of(), true);
        }
        return recover(item);
    }

    private static boolean matchesCapability(MediaCostMapper.Item item, ProductionMediaSupplier.Capability capability) {
        return switch (capability.output()) {
            case NARRATION -> item.kind() == ProductionStage.TTS;
            case IMAGE -> item.kind() == ProductionStage.IMAGE && !item.targetKey().startsWith("video:");
            case IMAGE_TO_VIDEO -> item.kind() == ProductionStage.IMAGE && item.targetKey().startsWith("video:");
            case TEXT_TO_VIDEO -> false;
        };
    }

    private MediaCostMapper.Item requireMediaItem(MediaEffectPort.Item item) {
        StepOwner owner = item.owner();
        var found = media.lock(owner.requestId(), owner.stepId(), item.itemId());
        if (found == null || found.contentId() == null || found.runId() == null
                || !PlanningJson.matches(found.inputJson(), found.inputSha256())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Media item input is unavailable.");
        }
        return found;
    }

    private void recordMediaProof(MediaEffectPort.Item item, Operation operation, MediaEffectPort.ExecutionProof proof) {
        transactions.run(() -> {
            control.shared();
            Request request = requireRequest(item.owner().requestId());
            var frozen = requireMediaItem(item);
            if (!mediaPipeline(request.pipelineVersion()) || !Objects.equals(frozen.operationId(), operation.id())
                    || proof.providerResultId() == null || proof.providerResultId().isBlank()
                    || proof.providerResultId().length() > 128) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            }
            Evidence normalized = normalize(mapper.operation(operation.id()), "media-proof",
                    new Evidence(Outcome.EXECUTED_FAILED, proof.providerRequestId(), proof.currency(),
                            proof.amount(), null, null, proof.evidenceReference()));
            var encoded = PlanningJson.encode(new StoredMediaProof(mediaKey(item, frozen), operation.requestHash(),
                    normalized.externalRef(),
                    proof.providerResultId(), normalized.amount().toPlainString(), normalized.currency(), normalized.proof()));
            if (media.prove(frozen.id(), encoded.json(), encoded.hash()) != 1) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "Media execution proof already recorded.");
            }
            if (normalized.amount().compareTo(operation.estimateOriginal()) > 0) {
                mapper.blockSpending(request.id());
            }
        });
    }

    private void stageMedia(MediaEffectPort.Item item, List<MediaEffectPort.Payload> payloads) throws IOException {
        var frozen = transactions.execute(() -> {
            Request request = requireRequest(item.owner().requestId());
            requireStep(item.owner());
            if (request.cancelled()) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            }
            return requireMediaItem(item);
        });
        if (payloads == null || !roles(frozen).equals(payloads.stream()
                .map(MediaEffectPort.Payload::role).collect(java.util.stream.Collectors.toSet()))
                || payloads.size() != roles(frozen).size()) {
            throw new IllegalArgumentException("Incomplete media bundle");
        }
        var store = mediaStore();
        var attempt = attempt(frozen);
        List<MediaStore.FileIdentity> identities = new ArrayList<>();
        for (var payload : payloads) {
            MediaMetadata.require(payload, json);
            try (var stream = payload.content().open()) {
                identities.add(store.stage(attempt, payload.role(), stream, payload.byteLimit()));
            }
        }
        transactions.run(() -> {
            Request request = requireRequest(item.owner().requestId());
            requireStep(item.owner());
            var current = requireMediaItem(item);
            if (request.cancelled() || !"PROVEN".equals(current.state()) || !media.assets(current.id()).isEmpty()) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            }
            for (int i = 0; i < payloads.size(); i++) {
                var payload = payloads.get(i);
                var identity = identities.get(i);
                media.stage(current.id(), payload.role(), item.owner().leaseEpoch(), attempt.relativePath(payload.role()),
                        payload.mimeType(), identity.bytes(), identity.sha256(), payload.lineageJson(), payload.rightsJson());
            }
        });
    }

    @Override
    public EffectResult recover(MediaEffectPort.Item item) {
        StepOwner owner = item.owner();
        var snapshot = transactions.execute(() -> {
            control.shared();
            Request request = requireRequest(owner.requestId());
            requireStep(owner);
            var frozen = requireMediaItem(item);
            Operation op = frozen.operationId() == null ? null : mapper.operation(frozen.operationId());
            return new MediaRecovery(frozen, request.cancelled(), op, media.assets(frozen.id()));
        });
        Operation op = snapshot.operation();
        if (op == null) {
            return result(Disposition.REJECTED);
        }
        if (op.evidenceHash() != null || !op.dispatched()) {
            // B01: a reservation that was never dispatched closes as not executed on cancel or budget period end;
            // otherwise it stays reserved for the same operation's next execute presentation.
            Dispatch dispatch = transactions.execute(() -> permit(owner, op.id(),
                    new PricedRequest(op.originalCurrency(), op.estimateOriginal(), null), false));
            // Recover has no provider payload and must not acquire permission to dispatch.
            return dispatch.replay() == null ? result(Disposition.RECOVERY_REQUIRED) : dispatch.replay();
        }
        if (snapshot.item().executionProofSha256() == null) {
            return result(Disposition.RECOVERY_REQUIRED);
        }
        if (snapshot.cancelled()) {
            return finalizeMedia(item, List.of(), true);
        }
        var assets = snapshot.assets();
        if (!roles(snapshot.item()).equals(assets.stream()
                .map(MediaCostMapper.Asset::role).collect(java.util.stream.Collectors.toSet()))) {
            return snapshot.item().expired() ? finalizeMedia(item, List.of(), true) : result(Disposition.RECOVERY_REQUIRED);
        }
        try {
            var store = mediaStore();
            var attempt = attempt(snapshot.item());
            for (var asset : assets) {
                if (!attempt.relativePath(asset.role()).equals(asset.relativePath())) {
                    return finalizeMedia(item, List.of(), true);
                }
                store.commit(attempt, asset.role(), identity(asset));
            }
        } catch (IOException e) {
            return snapshot.item().expired() ? finalizeMedia(item, List.of(), true) : result(Disposition.RECOVERY_REQUIRED);
        }
        return finalizeMedia(item, assets, false);
    }

    private EffectResult finalizeMedia(MediaEffectPort.Item item, List<MediaCostMapper.Asset> assets, boolean failed) {
        StepOwner owner = item.owner();
        long operationId = transactions.execute(() -> {
            control.shared();
            Request request = requireRequest(owner.requestId());
            requireStep(owner);
            var frozen = requireMediaItem(item);
            Operation operation = mapper.operation(frozen.operationId());
            if (operation.evidenceHash() != null) {
                return operation.id();
            }
            if (!PlanningJson.matches(frozen.executionProofJson(), frozen.executionProofSha256())) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Media proof integrity check failed.");
            }
            var proof = json.readValue(frozen.executionProofJson(), StoredMediaProof.class);
            if (!operation.requestHash().equals(proof.requestHash()) || !mediaKey(item, frozen).equals(proof.effectKey())) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Media proof owner mismatch.");
            }
            boolean rejected = failed || request.cancelled();
            if (!rejected && (!assets.equals(media.assets(frozen.id()))
                    || media.finalizeAssets(frozen.id()) != assets.size())) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            }
            if (rejected) {
                media.abandon(frozen.id());
            }
            String key = "media-result";
            Evidence evidence = new Evidence(rejected ? Outcome.EXECUTED_FAILED : Outcome.RESULT_ADOPTED,
                    proof.providerRequestId(), proof.currency(), new BigDecimal(proof.amount()),
                    rejected ? null : "media:" + frozen.id(), rejected ? null : PlanningJson.encode(assets).hash(),
                    proof.evidenceReference());
            if (media.transition(frozen.id(), rejected ? "FAILED" : "FINALIZED", owner.leaseEpoch()) != 1) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            }
            save(operation, key, normalize(operation, key, evidence));
            return operation.id();
        });
        return transactions.execute(() -> {
            control.shared();
            Request request = requireRequest(owner.requestId());
            return new EffectResult(Disposition.RECEIPT, finish(request, mapper.operation(operationId)));
        });
    }

    @Override
    public void apply(MediaEffectPort.Item item, long operationId) {
        StepOwner owner = item.owner();
        var snapshot = transactions.execute(() -> {
            Request request = requireRequest(owner.requestId());
            requireStep(owner);
            var frozen = requireMediaItem(item);
            return new MediaRecovery(frozen, request.cancelled(), mapper.operation(operationId), media.assets(frozen.id()));
        });
        if (snapshot.operation() == null || !Objects.equals(snapshot.item().operationId(), operationId)
                || !"SETTLED".equals(snapshot.operation().status())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
        }
        boolean adopt = snapshot.operation().receiptOutcome().equals(Outcome.RESULT_ADOPTED.name());
        if (adopt && !snapshot.cancelled() && !snapshot.operation().applied()) {
            try {
                var store = mediaStore();
                for (var asset : snapshot.assets()) {
                    try (var input = store.openVerified(attempt(snapshot.item()), asset.role(), identity(asset))) {
                        // Full verification happens on open.
                    }
                }
            } catch (IOException e) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Settled media files are unavailable.");
            }
        }
        transactions.run(() -> {
            Request request = requireRequest(owner.requestId());
            requireStep(owner);
            var frozen = requireMediaItem(item);
            Operation fresh = mapper.operation(operationId);
            if (fresh.applied()) {
                return;
            }
            if (adopt && !request.cancelled()) {
                if (snapshot.cancelled() || !"FINALIZED".equals(frozen.state())
                        || !storedEvidence(fresh).resultHash().equals(PlanningJson.encode(media.assets(frozen.id())).hash())
                        || media.transition(frozen.id(), "APPLIED", owner.leaseEpoch()) != 1) {
                    throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
                }
            } else {
                media.transition(frozen.id(), request.cancelled() ? "CANCELLED" : "FAILED", owner.leaseEpoch());
            }
            markReceiptApplied(owner, operationId);
        });
    }

    private WorkspaceMediaStore mediaStore() throws IOException {
        if (mediaRoot.isBlank()) {
            throw new IOException("Media storage is not configured");
        }
        return new WorkspaceMediaStore(java.nio.file.Path.of(mediaRoot));
    }

    private static String mediaKey(MediaEffectPort.Item item, MediaCostMapper.Item frozen) {
        return EffectKey.forInput(item.owner().requestId(), frozen.kind(), frozen.targetKey(), frozen.generation());
    }

    private static MediaStore.Attempt attempt(MediaCostMapper.Item item) {
        return new MediaStore.Attempt(item.channelId(), item.contentId(), item.runId(), item.id(), item.attemptNo());
    }

    private static MediaStore.FileIdentity identity(MediaCostMapper.Asset asset) {
        return new MediaStore.FileIdentity(asset.byteLength(), asset.sha256());
    }

    private static java.util.Set<MediaStore.Role> roles(MediaCostMapper.Item item) {
        if (item.kind() == ProductionStage.IMAGE && item.targetKey().startsWith("video:")) {
            return java.util.Set.of(MediaStore.Role.SOURCE_VIDEO, MediaStore.Role.NORMALIZED_VIDEO);
        }
        return item.kind() == ProductionStage.IMAGE
                ? java.util.Set.of(MediaStore.Role.SOURCE_IMAGE, MediaStore.Role.NORMALIZED_IMAGE)
                : java.util.Set.of(MediaStore.Role.SOURCE_AUDIO, MediaStore.Role.PCM_AUDIO, MediaStore.Role.ALIGNMENT);
    }

    private static String pricedHash(String requestHash, PricedRequest priced) {
        return CanonicalJson.sha256(Map.of("requestHash", requestHash, "currency", priced.currency(),
                "maximumAmount", priced.maximumAmount().toPlainString(),
                "fakeScenario", Objects.toString(priced.fakeScenario(), "SUCCESS")));
    }

    private void save(Operation operation, String key, Evidence evidence) {
        mapper.saveEvidence(operation.id(), evidenceHash(evidence), json.writeValueAsString(new EvidenceRecord(key, evidence)));
    }

    private Receipt finish(Request request, Operation operation) {
        if ("SETTLED".equals(operation.status())) {
            return receipt(operation);
        }
        Evidence evidence = storedEvidence(operation);
        long event = budget.settleProduction(new EventCommand(operation.reservationId(),
                "production:settle:" + operation.id(), evidence.amount(), evidence.externalRef(), null,
                null, evidence.proof(), null, Actor.system()), evidence.outcome() == Outcome.NOT_EXECUTED);
        if (evidence.amount().compareTo(operation.estimateOriginal()) > 0) {
            mapper.blockSpending(request.id());
        }
        mapper.settle(operation.id(), evidence.outcome().name(), event);
        return receipt(mapper.operation(operation.id()));
    }

    private void quarantine(Operation operation) {
        transactions.run(() -> {
            requireRequest(operation.productionRequestId());
            mapper.unknown(operation.id());
        });
    }

    private Receipt receipt(Operation operation) {
        Evidence evidence = storedEvidence(operation);
        return new Receipt(operation.id(), Outcome.valueOf(operation.receiptOutcome()), evidence.resultRef(),
                evidence.resultHash(), operation.receiptEventId());
    }

    private Evidence storedEvidence(Operation operation) {
        return json.readValue(operation.evidenceJson(), EvidenceRecord.class).evidence();
    }

    private Request requireRequest(long id) {
        Request request = mapper.lockRequest(id);
        if (request == null) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        return request;
    }

    private Step requireStep(StepOwner owner) {
        Step step = mapper.step(owner.requestId(), owner.stepId());
        if (step == null || !mapper.owns(owner.requestId(), owner.leaseOwner(), owner.leaseEpoch())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The step lease is not current.");
        }
        return step;
    }

    private BigDecimal limit(Request request) {
        BigDecimal active = mapper.typeLimit(request.channelId(), request.contentType());
        if (active == null) {
            return null;
        }
        BigDecimal effective = active.min(request.limitKrw());
        return RealMediaProfile.PIPELINE.equals(request.pipelineVersion())
                ? ProductionMediaBudget.requestLimit(effective) : effective;
    }

    /** Planning estimate only. Reservation and dispatch repeat the live ledger checks. */
    public BigDecimal remainingMediaKrw(StepOwner owner) {
        return transactions.execute(() -> {
            control.shared();
            var request = requireRequest(owner.requestId());
            requireStep(owner);
            var limit = limit(request);
            if (limit == null || request.cancelled() || request.spendingBlocked()) {
                return BigDecimal.ZERO;
            }
            return limit.subtract(mapper.committedKrw(request.id())).max(BigDecimal.ZERO);
        });
    }

    private static Evidence normalize(Operation operation, String key, Evidence evidence) {
        if (key == null || key.isBlank() || key.length() > 128 || evidence == null || evidence.outcome() == null
                || evidence.amount() == null || evidence.amount().signum() < 0
                || evidence.proof() == null || evidence.proof().isBlank() || evidence.proof().length() > 2000
                || (evidence.externalRef() != null && evidence.externalRef().length() > 128)
                || (evidence.resultRef() != null && evidence.resultRef().length() > 512)) {
            throw ApiException.validation("evidence", "complete bounded provider evidence is required");
        }
        String currency = Money.currency("currency", evidence.currency());
        BigDecimal amount = Money.original(evidence.amount());
        boolean ran = evidence.outcome() != Outcome.NOT_EXECUTED;
        if (!operation.originalCurrency().equals(currency)
                || (ran && (!operation.dispatched() || evidence.externalRef() == null || evidence.externalRef().isBlank()))
                || (!ran && amount.signum() != 0)
                || (evidence.outcome() == Outcome.RESULT_ADOPTED
                        && (evidence.resultRef() == null || evidence.resultRef().isBlank() || !hash(evidence.resultHash())))
                || (evidence.outcome() != Outcome.RESULT_ADOPTED
                        && (evidence.resultRef() != null || evidence.resultHash() != null))) {
            throw ApiException.validation("evidence", "outcome, cost and result do not match the operation");
        }
        return new Evidence(evidence.outcome(), evidence.externalRef(), currency, amount, evidence.resultRef(),
                evidence.resultHash(), evidence.proof());
    }

    static String evidenceHash(Evidence evidence) {
        return CanonicalJson.sha256(Map.of("outcome", evidence.outcome().name(), "currency", evidence.currency(),
                "amount", evidence.amount().toPlainString(), "externalRef", Objects.toString(evidence.externalRef(), ""),
                "resultRef", Objects.toString(evidence.resultRef(), ""), "resultHash", Objects.toString(evidence.resultHash(), ""),
                "proof", evidence.proof()));
    }

    private static boolean hash(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }

    private static EffectResult result(Disposition disposition) {
        return new EffectResult(disposition, null);
    }
}
