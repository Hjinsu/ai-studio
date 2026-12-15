package com.aistudio.production.execution;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.aistudio.production.contract.DiscoveryEvaluator.CatalogEntry;
import com.aistudio.production.contract.DiscoveryExecutionPort.SelectionBatch;
import com.aistudio.production.contract.AttemptStageWork;
import com.aistudio.production.contract.EffectKey;
import com.aistudio.production.contract.MediaStageWork;
import com.aistudio.production.contract.PlanningExecutionPort;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionPlanning.ResearchInput;
import com.aistudio.production.contract.ProductionPlanning.ScenesInput;
import com.aistudio.production.contract.ProductionPlanning.ScriptInput;
import com.aistudio.production.contract.ProductionPlanning.Validation;
import com.aistudio.production.contract.ProductionDiscovery.EvaluatedCandidate;
import com.aistudio.production.contract.ProductionDiscovery.Input;
import com.aistudio.production.contract.ProductionDiscovery.Mode;
import com.aistudio.production.contract.ProductionDiscovery.Response;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.discovery.DiscoveryInputs;
import com.aistudio.production.discovery.DiscoveryResponseException;
import com.aistudio.production.discovery.DiscoveryResponseValidator;
import com.aistudio.production.discovery.DiscoverySelections;
import com.aistudio.production.contract.ProductionCostPort;
import com.aistudio.production.contract.ProductionCostPort.CostState;
import com.aistudio.production.contract.ProductionCostPort.EffectResult;
import com.aistudio.production.contract.ProductionCostPort.PricedRequest;
import com.aistudio.production.contract.ProductionCostPort.Receipt;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionSelectionPort;
import com.aistudio.production.contract.ProductionStatus;
import com.aistudio.production.contract.StepStatus;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.execution.ExecutionMapper.RequestRow;
import com.aistudio.production.execution.ExecutionMapper.StepRow;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.db.BudgetControlLock;
import com.aistudio.shared.db.LockRetryingTransactions;
import com.aistudio.production.worker.WorkerPorts;

/**
 * Fixed 11-stage executor for one production request at a time per worker (V2-01).
 *
 * <ul>
 * <li>Claim takes budget_control exclusively, counts valid leases on the DB UTC clock (at most
 * {@code maxLeases}), then locks the request and bumps its monotonic lease epoch.</li>
 * <li>Every later state change locks the request and checks owner, epoch and expiry first (fencing). An expired
 * or replaced worker cannot change anything.</li>
 * <li>Network and file work runs outside transactions. Effects are only requested through
 * {@link ProductionCostPort#executeEffect}; an exception or missing answer is an unknown outcome and parks the
 * step for recovery. It is never retried as a new attempt.</li>
 * <li>Only local effect-free work is retried, with backoff, up to three attempts in total.</li>
 * <li>The request and its V6 run only finish when the cost port reports nothing unresolved or unapplied.</li>
 * </ul>
 */
public class ProductionExecutor implements AutoCloseable, WorkerPorts.Sessions {
    record Lease(long requestId, String owner, long epoch) {
        StepOwner stepOwner(long stepId) {
            return new StepOwner(requestId, stepId, owner, epoch);
        }
    }

    /** Upper bound on actions per claim; a correct run of 11 stages with retries needs far fewer. */
    static final int MAX_ACTIONS_PER_CLAIM = 64;
    private static final Logger log = LoggerFactory.getLogger(ProductionExecutor.class);

    private final ExecutionMapper mapper;
    private final BudgetControlLock control;
    private final LockRetryingTransactions transactions;
    private final ProductionCostPort cost;
    private final ProductionSelectionPort selection;
    private final StageWork work;
    private final ExecutionProperties properties;
    private final ScheduledExecutorService heartbeats;
    private final ConcurrentHashMap<Lease, ScheduledFuture<?>> workerHeartbeats = new ConcurrentHashMap<>();
    private final DiscoveryFlow discovery;
    private final PlanningFlow planning;
    private final MediaFlow media;
    private final AttemptStageWork attempts;
    private final ProductionHolds holds;

    public ProductionExecutor(ExecutionMapper mapper, BudgetControlLock control, LockRetryingTransactions transactions,
            ProductionCostPort cost, ProductionSelectionPort selection, StageWork work,
            ExecutionProperties properties) {
        this(mapper, control, transactions, cost, selection, work, properties, null);
    }

    /** @param discovery V2-02 discovery flow; {@code null} keeps the executor on {@code v2-fixed-1} requests only */
    public ProductionExecutor(ExecutionMapper mapper, BudgetControlLock control, LockRetryingTransactions transactions,
            ProductionCostPort cost, ProductionSelectionPort selection, StageWork work,
            ExecutionProperties properties, DiscoveryFlow discovery) {
        this(mapper, control, transactions, cost, selection, work, properties, discovery, null);
    }

    /**
     * @param planning V2-03 planning flow; {@code null} (the default) never claims {@code v2-planning-1} requests.
     *        It needs the discovery flow, because planning requests discover and select their topic first.
     */
    public ProductionExecutor(ExecutionMapper mapper, BudgetControlLock control, LockRetryingTransactions transactions,
            ProductionCostPort cost, ProductionSelectionPort selection, StageWork work,
            ExecutionProperties properties, DiscoveryFlow discovery, PlanningFlow planning) {
        this(mapper, control, transactions, cost, selection, work, properties, discovery, planning, null);
    }

    ProductionExecutor(ExecutionMapper mapper, BudgetControlLock control, LockRetryingTransactions transactions,
            ProductionCostPort cost, ProductionSelectionPort selection, StageWork work,
            ExecutionProperties properties, DiscoveryFlow discovery, PlanningFlow planning, MediaFlow media) {
        this(mapper, control, transactions, cost, selection, work, properties, discovery, planning, media, null, null);
    }

    /** @param attempts V2-05B paid media stages; {@code null} (the default) never claims {@code v2-media-3} requests */
    ProductionExecutor(ExecutionMapper mapper, BudgetControlLock control, LockRetryingTransactions transactions,
            ProductionCostPort cost, ProductionSelectionPort selection, StageWork work,
            ExecutionProperties properties, DiscoveryFlow discovery, PlanningFlow planning, MediaFlow media,
            AttemptStageWork attempts, ProductionHolds holds) {
        this.attempts = attempts;
        this.holds = holds;
        StageWork.validate(work);
        if (planning != null && discovery == null) {
            throw new IllegalArgumentException("The planning flow requires the discovery flow");
        }
        this.discovery = discovery;
        this.planning = planning;
        this.media = media;
        this.mapper = mapper;
        this.control = control;
        this.transactions = transactions;
        this.cost = cost;
        this.selection = selection;
        this.work = work;
        this.properties = properties;
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "production-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.setRemoveOnCancelPolicy(true);
        this.heartbeats = scheduler;
    }

    /** Claims one due request and drives it until it finishes, waits or loses its lease. */
    public boolean runOnce(String owner) {
        Optional<Lease> claimed = claim(owner);
        if (claimed.isEmpty()) {
            return false;
        }
        Lease lease = claimed.get();
        try {
            drive(lease);
        } catch (LeaseLostException lost) {
            log.warn("Production request {} lease epoch {} lost; stopping without changes", lease.requestId(),
                    lease.epoch());
        } catch (RuntimeException e) {
            log.error("Production request {} stopped by an unexpected error; lease left to expire",
                    lease.requestId(), e);
        }
        return true;
    }

    Optional<Lease> claim(String owner) {
        validateOwner(owner);
        boolean mediaReady = media != null && media.ready(false);
        boolean realMediaReady = mediaReady || (media != null && media.ready(true));
        return transactions.execute(() -> {
            control.exclusive();
            if (mapper.countValidLeases() >= properties.maxLeases()) {
                return Optional.<Lease>empty();
            }
            return claimLocked(mapper.nextClaimable(discovery != null, planning != null, mediaReady, realMediaReady,
                    media != null, attempts != null), owner);
        });
    }

    private static void validateOwner(String owner) {
        if (owner == null || owner.isBlank() || owner.length() > 128) {
            throw new IllegalArgumentException("Invalid lease owner");
        }
    }

    private Optional<Lease> claimLocked(Long id, String owner) {
        if (id == null || mapper.claim(id, owner, leaseMicros()) != 1) {
            return Optional.empty();
        }
        return Optional.of(new Lease(id, owner, mapper.read(id).leaseEpoch()));
    }

    @Override
    public Optional<WorkerPorts.Session> open(long requestId, String holder) {
        return openWorker(requestId, holder, stage -> !mapper.realAutomationManaged(requestId));
    }

    public Optional<WorkerPorts.Session> openWorker(long requestId, String holder,
            java.util.function.Predicate<ProductionStage> permitted) {
        validateOwner(holder);
        if (discovery == null || planning == null) {
            return Optional.empty();
        }
        Optional<WorkerPorts.Session> session = transactions.execute(() -> {
            control.exclusive();
            if (mapper.countValidLeases() >= properties.maxLeases()) {
                return Optional.empty();
            }
            RequestRow request = mapper.lock(requestId);
            if (request == null || !RealMediaProfile.workerPipeline(request.pipelineVersion())
                    || request.cancelRequested() || request.leaseValid()
                    || (request.status() != ProductionStatus.QUEUED && request.status() != ProductionStatus.RUNNING)) {
                return Optional.empty();
            }
            StepRow step = mapper.steps(requestId).stream()
                    .filter(row -> row.status() != StepStatus.SUCCEEDED).findFirst().orElse(null);
            if (step != null && step.stage() == ProductionStage.SCRIPT && step.status() == StepStatus.RUNNING
                    && step.attempts() >= ExecutionProperties.MAX_ATTEMPTS && holds != null
                    && holds.holdUnrewritableScript(requestId, step.id())) {
                return Optional.empty(); // the script that still needs a rewrite now waits for a person (2026-12-10)
            }
            if (step == null || !step.retryDue() || (request.attempts() && step.held()) || step.attempts() >= ExecutionProperties.MAX_ATTEMPTS
                    || (step.status() != StepStatus.PENDING && step.status() != StepStatus.RUNNING
                            && step.status() != StepStatus.RETRY_WAIT)) {
                return Optional.empty();
            }
            if (!permitted.test(step.stage())) {
                return Optional.empty();
            }
            boolean select = step.stage() == ProductionStage.SELECT;
            if (select ? mapper.awaitingManualChoice(requestId) : !workerExchangeStage(step.stage())) {
                return Optional.empty();
            }
            if (!select && media != null) {
                // A-H03: verify the frozen instruction before the lease or attempt changes; throwing rolls back this
                // transaction, so a request that cannot receive its prompts waits without spending attempts.
                String problem = com.aistudio.production.worker.WorkerInstructions.unavailable(step.stage(),
                        media.workerProfile(requestId));
                if (problem != null) {
                    throw new com.aistudio.production.worker.WorkerInstructions.StrategyChanged(problem);
                }
            }
            var lease = claimLocked(requestId, holder);
            if (lease.isEmpty()) {
                return Optional.empty();
            }
            // SELECT counts its attempt inside the selection transaction; file jobs need a new attempt per epoch.
            if (!select && mapper.startStep(requestId, step.id(), 1) != 1) {
                throw new IllegalStateException("Worker step cannot start");
            }
            return Optional.of(new WorkerPorts.Session(lease.get().stepOwner(step.id()), step.stage(),
                    request.channelId(), mapper.requestLimit(requestId).toPlainString(),
                    media == null ? null : media.workerProfile(requestId)));
        });
        session.ifPresent(opened -> {
            Lease lease = workerLease(opened);
            workerHeartbeats.put(lease, scheduleHeartbeat(lease));
        });
        return session;
    }

    private static boolean workerExchangeStage(ProductionStage stage) {
        return switch (stage) {
            case DISCOVER, RESEARCH, SCRIPT, SCENES -> true;
            default -> false;
        };
    }

    @Override
    public void close(WorkerPorts.Session session) {
        Lease lease = workerLease(session);
        ScheduledFuture<?> beat = workerHeartbeats.remove(lease);
        if (beat != null) {
            beat.cancel(false);
        }
        release(lease);
    }

    private static Lease workerLease(WorkerPorts.Session session) {
        StepOwner owner = session.owner();
        return new Lease(owner.requestId(), owner.leaseOwner(), owner.leaseEpoch());
    }

    void drive(Lease lease) {
        for (int i = 0; i < MAX_ACTIONS_PER_CLAIM; i++) {
            Snapshot snapshot = fenced(lease, request -> {
                List<StepRow> steps = mapper.steps(request.id());
                return new Snapshot(request, steps, request.discovery() && mapper.awaitingManualChoice(request.id()),
                        persistedLocalMedia(request, steps));
            });
            if (isTerminal(snapshot.request().status())) {
                return;
            }
            if (snapshot.request().discovery() && discovery == null) {
                log.error("Production request {} needs the discovery flow, which is not wired; releasing",
                        lease.requestId());
                release(lease);
                return;
            }
            if (snapshot.request().planning() && planning == null) {
                log.error("Production request {} needs the planning flow, which is not wired; releasing",
                        lease.requestId());
                release(lease);
                return;
            }
            if (snapshot.request().attempts() && attempts == null) {
                release(lease);
                return;
            }
            StepPlanner.Action action = StepPlanner.next(snapshot.steps(), snapshot.request().cancelRequested(),
                    snapshot.awaitingChoice(), stage -> (snapshot.request().media() || snapshot.request().attempts()) && MediaFlow.stage(stage)
                            ? (MediaFlow.paidStage(stage) ? StageWork.Kind.EFFECT : StageWork.Kind.LOCAL)
                            : work.kind(stage), step -> snapshot.persisted().contains(step.id()),
                    snapshot.request().pipelineVersion(), snapshot.request().attempts()
                            && snapshot.steps().stream().noneMatch(s -> s.stage() == ProductionStage.TTS)
                            && media.workerProfile(snapshot.request().id()).animation() != null);
            switch (action) {
                case StepPlanner.Recover recover -> {
                    boolean more = snapshot.request().attempts() && MediaFlow.paidStage(recover.step().stage())
                            ? runAttempts(lease, snapshot.request(), recover.step(), 0) : isDiscover(snapshot.request(), recover.step())
                            ? runDiscover(lease, snapshot.request(), recover.step(), 0)
                            : isPlanning(snapshot.request(), recover.step())
                                    ? runPlanning(lease, snapshot.request(), recover.step(), 0)
                                    : (snapshot.request().media() || snapshot.request().attempts())
                                            && MediaFlow.stage(recover.step().stage())
                                            ? runMedia(lease, snapshot.request(), recover.step(), true)
                                            : presentEffect(lease, snapshot.request(), recover.step(), 0);
                    if (!more) {
                        return;
                    }
                }
                case StepPlanner.Execute execute -> {
                    if (!execute(lease, snapshot.request(), execute.step())) {
                        return;
                    }
                }
                case StepPlanner.Fail fail -> fenced(lease, request ->
                        mapper.endStep(request.id(), fail.step().id(), StepStatus.FAILED, fail.code()));
                case StepPlanner.Finish finish -> {
                    finish(lease, snapshot.steps(), finish.status());
                    return;
                }
                case StepPlanner.Release release -> {
                    release(lease);
                    return;
                }
            }
        }
        log.error("Production request {} exceeded {} actions in one claim; releasing", lease.requestId(),
                MAX_ACTIONS_PER_CLAIM);
        release(lease);
    }

    /** @return true to continue driving the request in this claim */
    private boolean execute(Lease lease, RequestRow request, StepRow step) {
        if (request.attempts()) {
            if (MediaFlow.stage(step.stage()) && !MediaFlow.paidStage(step.stage())) {
                return runMedia(lease, request, step, false);
            }
            return runAttempts(lease, request, step, 1);
        }
        if (request.discovery() && step.stage() == ProductionStage.DISCOVER) {
            return runDiscover(lease, request, step, 1);
        }
        if (request.discovery() && step.stage() == ProductionStage.SELECT) {
            return runDiscoverySelect(lease, request, step);
        }
        if (isPlanning(request, step)) {
            return runPlanning(lease, request, step, 1);
        }
        if (request.media() && MediaFlow.stage(step.stage())) {
            return runMedia(lease, request, step, false);
        }
        return switch (work.kind(step.stage())) {
            case EFFECT -> presentEffect(lease, request, step, 1);
            case LOCAL -> runLocal(lease, request, step);
            case SELECT -> runSelect(lease, request, step);
        };
    }

    /**
     * B02: interrupted local media steps whose item result is already committed (APPLIED). The planner recovers
     * them from that result instead of counting a new attempt or failing at the limit; the recovery re-verifies the
     * stored files (for QC the MP4, report and manifest hashes) before the step can succeed.
     */
    private java.util.Set<Long> persistedLocalMedia(RequestRow request, List<StepRow> steps) {
        if (media == null || !(request.media() || request.attempts())) {
            return java.util.Set.of();
        }
        java.util.Set<Long> persisted = new java.util.HashSet<>();
        for (StepRow step : steps) {
            if (step.status() == StepStatus.RUNNING && MediaFlow.stage(step.stage())
                    && !MediaFlow.paidStage(step.stage()) && media.persisted(request.id(), step.stage())) {
                persisted.add(step.id());
            }
        }
        return persisted;
    }

    private boolean runMedia(Lease lease, RequestRow request, StepRow step, boolean recover) {
        try {
            return runMediaStage(lease, request, step, recover);
        } finally {
            if (media != null) {
                media.finishStage(lease.requestId());
            }
        }
    }

    private boolean runMediaStage(Lease lease, RequestRow request, StepRow step, boolean recover) {
        if (media == null) {
            park(lease, step, "MEDIA_UNAVAILABLE");
            return false;
        }
        boolean real = request.realMedia() || request.attempts();
        boolean recoveryOnly = !media.ready(real) || request.cancelRequested();
        // B02: an interrupted local step resumes from its stored result only with media available; until then it
        // waits unchanged instead of spending its last attempt on a recovery-only pass.
        boolean storedResult = recover && step.status() == StepStatus.RUNNING && !MediaFlow.paidStage(step.stage());
        if (recoveryOnly && (!recover || (storedResult && !request.cancelRequested()))) {
            release(lease);
            return false;
        }
        if (request.realMedia() && MediaFlow.paidStage(step.stage()) && !recoveryOnly) {
            String problem = media.supplierModeUnavailableBeforeFreeze(request.id(), step.stage());
            if (problem == null && step.stage() == ProductionStage.TTS) {
                // Check before start and freeze, including recovery of a step interrupted before it froze an item.
                problem = media.narrationUnavailable(request.id());
            }
            if (problem == null) {
                // Required sounds are checked before the first paid TTS and again before paid images and clips, and
                // once more right before any new dispatch (measured timeline for IMAGE, also after a restart).
                problem = media.audioUnavailableBeforeFreeze(request.id(), step.stage());
            }
            if (problem != null) {
                String code = problem;
                fenced(lease, locked -> mapper.deferStep(locked.id(), step.id(), code, recheckMicros()));
                release(lease);
                return false;
            }
        }
        int attempt = start(lease, step, recover ? 0 : 1);
        MediaStageWork.Result result;
        try {
            var frozen = fenced(lease, locked -> media.freeze(
                    lease.stepOwner(step.id()), step.stage(), recoveryOnly, real));
            var context = new MediaStageWork.Context(lease.stepOwner(step.id()), request.channelId(),
                    request.contentId(), request.runId(), frozen.revisionId(), attempt, step.stage(),
                    frozen.profile().json(), frozen.profile().hash(), frozen.items(), mediaCancellation(lease),
                    recoveryOnly);
            result = withHeartbeat(lease, () -> {
                MediaStageWork.Result prepared = recoveryOnly ? media.recoverCosts(context, real)
                        : request.attempts() ? media.runAttempts(context) : media.run(context, request.realMedia(), recover);
                if (step.stage() == ProductionStage.QC && prepared.outcome() == MediaStageWork.Outcome.APPLIED
                        && !context.cancelled().getAsBoolean()) {
                    try {
                        media.verifyQc(context);
                    } catch (java.io.IOException e) {
                        return new MediaStageWork.Result(MediaStageWork.Outcome.BLOCKED, "MEDIA_QC_INTEGRITY");
                    }
                }
                return prepared;
            });
        } catch (LeaseLostException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Media step {} interrupted", step.id(), e);
            result = new MediaStageWork.Result(MediaFlow.paidStage(step.stage())
                    ? MediaStageWork.Outcome.RECOVERY_REQUIRED : MediaStageWork.Outcome.RETRY, "MEDIA_INTERRUPTED");
        }
        String code = result.code() == null || !result.code().matches("[A-Z0-9_]{1,64}") ? "MEDIA_FAILED" : result.code();
        if (result.outcome() == MediaStageWork.Outcome.RECOVERY_REQUIRED && MediaFlow.paidStage(step.stage())) {
            park(lease, step, code);
            return false;
        }
        var outcome = result.outcome();
        var subject = result.subject();
        if (outcome == MediaStageWork.Outcome.HOLD && step.stage() == ProductionStage.RENDER) {
            // Approval may reuse this attempt. Release its scratch reservation before the lease becomes available.
            media.finishStage(lease.requestId());
        }
        boolean applied = fenced(lease, locked -> {
            CostState state = cost.readCostState(locked.id());
            if (state.unresolved() || !state.unappliedReceipts().isEmpty()) {
                return false;
            }
            if (locked.cancelRequested()) {
                mapper.endStep(locked.id(), step.id(), StepStatus.CANCELLED, "CANCELLED");
            } else if (outcome == MediaStageWork.Outcome.APPLIED) {
                if (!media.applied(locked.id(), step.stage())) {
                    return false;
                }
                mapper.succeedStep(locked.id(), step.id(), "media:" + step.id());
            } else if (outcome == MediaStageWork.Outcome.RETRY && attempt < ExecutionProperties.MAX_ATTEMPTS) {
                mapper.waitStep(locked.id(), step.id(), StepStatus.RETRY_WAIT, code, recheckMicros());
            } else if (outcome == MediaStageWork.Outcome.HOLD) {
                if (mapper.holdMedia(locked.id(), step.id(), code) != 1) {
                    throw new IllegalStateException("Cannot hold current media stage");
                }
                if (subject != null) {
                    holds.record(locked.id(), step.id(), code, subject);
                }
                resumeRequest(locked);
                mapper.release(locked.id(), lease.owner(), lease.epoch());
                return true;
            } else {
                mapper.endStep(locked.id(), step.id(), StepStatus.FAILED, code);
            }
            resumeRequest(locked);
            return true;
        });
        if (!applied) {
            park(lease, step, "MEDIA_APPLY_PENDING");
        }
        return applied && outcome != MediaStageWork.Outcome.HOLD;
    }

    private java.util.function.BooleanSupplier mediaCancellation(Lease lease) {
        return new java.util.function.BooleanSupplier() {
            private long checkedAt;
            private boolean stopped;

            @Override
            public synchronized boolean getAsBoolean() {
                long now = System.nanoTime();
                if (!stopped && (checkedAt == 0 || now - checkedAt >= TimeUnit.MILLISECONDS.toNanos(100))) {
                    RequestRow current = mapper.read(lease.requestId());
                    stopped = current == null || !current.leaseValid() || current.leaseEpoch() != lease.epoch()
                            || !lease.owner().equals(current.leaseOwner()) || current.cancelRequested();
                    checkedAt = now;
                }
                return stopped;
            }
        };
    }

    // ------------------------------------------------------------------ V2-05B effect attempts

    /** Paid media stages; the planning stages belong to the user-run Worker. */
    private boolean runAttempts(Lease lease, RequestRow request, StepRow step, int increment) {
        if (step.stage() != ProductionStage.TTS && step.stage() != ProductionStage.IMAGE) {
            release(lease);
            return false;
        }
        try {
            return runAttemptStage(lease, request, step, increment);
        } finally {
            if (media != null) {
                media.finishStage(lease.requestId());
            }
        }
    }

    private boolean runAttemptStage(Lease lease, RequestRow request, StepRow step, int increment) {
        int attempt = start(lease, step, increment);
        AttemptStageWork.Outcome outcome;
        try {
            var context = media == null ? new MediaStageWork.Context(lease.stepOwner(step.id()), request.channelId(),
                    request.contentId(), request.runId(), 0, attempt, step.stage(), "{}", "", List.of(),
                    mediaCancellation(lease), request.cancelRequested())
                    : fenced(lease, locked -> media.attemptContext(locked, lease.stepOwner(step.id()), step.stage(), attempt,
                            mediaCancellation(lease)));
            outcome = withHeartbeat(lease, () -> attempts.run(context));
            if (media != null) {
                media.finishStage(lease.requestId()); // before the lease is free: a resumed hold reuses this attempt
            }
        } catch (LeaseLostException lost) {
            throw lost;
        } catch (RuntimeException e) {
            log.warn("Production step {} {} effects interrupted", step.id(), step.stage(), e);
            park(lease, step, "MEDIA_INTERRUPTED");
            return false;
        }
        if (outcome.state() == AttemptStageWork.State.WAITING || outcome.state() == AttemptStageWork.State.UNKNOWN) {
            park(lease, step, outcome.code());
            return false;
        }
        boolean settled = fenced(lease, locked -> {
            CostState state = cost.readCostState(locked.id());
            if (state.unresolved() || !state.unappliedReceipts().isEmpty()) {
                return false;
            }
            if (locked.cancelRequested()) {
                mapper.endStep(locked.id(), step.id(), StepStatus.CANCELLED, "CANCELLED");
            } else if (outcome.state() == AttemptStageWork.State.FAILED) {
                if (mapper.endStep(locked.id(), step.id(), StepStatus.FAILED, outcome.code()) != 1) {
                    throw new IllegalStateException("Cannot end failed media step " + step.id());
                }
            } else if (outcome.state() == AttemptStageWork.State.DONE) {
                mapper.succeedStep(locked.id(), step.id(), "attempts:" + step.id());
            } else if (mapper.holdMedia(locked.id(), step.id(), outcome.code()) == 1) {
                if (holds != null && !com.aistudio.production.localworker.VisionTasks.PENDING.equals(outcome.code())) {
                    holds.record(locked.id(), step.id(), outcome.code(),
                            outcome.subject() == null ? "step:" + step.id() : outcome.subject());
                }
                resumeRequest(locked);
                mapper.release(locked.id(), lease.owner(), lease.epoch());
                return true;
            } else {
                throw new IllegalStateException("Cannot hold step " + step.id());
            }
            resumeRequest(locked);
            return true;
        });
        if (!settled) {
            park(lease, step, outcome.code() == null ? "MEDIA_APPLY_PENDING" : outcome.code());
            return false;
        }
        if (outcome.state() == AttemptStageWork.State.HOLD) {
            log.warn("Production step {} {} waits for a person: {}", step.id(), step.stage(), outcome.code());
        }
        return outcome.state() != AttemptStageWork.State.HOLD || request.cancelRequested();
    }

    // ------------------------------------------------------------------ local work

    private boolean runLocal(Lease lease, RequestRow request, StepRow step) {
        int attempt = start(lease, step, 1);
        StageWork.StepContext context = context(request, step, attempt);
        String result;
        try {
            result = requireResult(withHeartbeat(lease, () -> work.runLocal(context)));
        } catch (RuntimeException e) {
            return localFailure(lease, step, attempt, e);
        }
        fenced(lease, locked -> mapper.succeedStep(locked.id(), step.id(), result));
        return true;
    }

    private boolean runSelect(Lease lease, RequestRow request, StepRow step) {
        int attempt = start(lease, step, 1);
        StageWork.StepContext context = context(request, step, attempt);
        try {
            ProductionSelectionPort.Selection chosen = withHeartbeat(lease, () -> work.select(context));
            fenced(lease, locked -> {
                if (locked.cancelRequested()) {
                    return null; // do not link after cancel; the planner cancels the request
                }
                ProductionSelectionPort.Selected selected = selection.link(lease.stepOwner(step.id()), chosen);
                mapper.startRun(selected.contentId(), selected.runId());
                return mapper.succeedStep(locked.id(), step.id(), "run:" + selected.runId());
            });
            return true;
        } catch (LeaseLostException lost) {
            throw lost;
        } catch (RuntimeException e) {
            return localFailure(lease, step, attempt, e);
        }
    }

    private boolean localFailure(Lease lease, StepRow step, int attempt, RuntimeException e) {
        if (e instanceof LeaseLostException lost) {
            throw lost;
        }
        String code;
        boolean retryable;
        if (e instanceof StepFailure failure) {
            code = failure.code();
            retryable = failure.retryable();
        } else if (e instanceof ApiException api) {
            code = api.errorCode().name();
            retryable = false;
        } else {
            code = "LOCAL_ERROR";
            retryable = true;
        }
        log.warn("Production step {} {} attempt {} failed: {}", step.id(), step.stage(), attempt, code, e);
        if (retryable && attempt < ExecutionProperties.MAX_ATTEMPTS) {
            long delay = RetryBackoff.delayMillis(attempt, properties.retryBase().toMillis(),
                    properties.retryCap().toMillis(), bound -> ThreadLocalRandom.current().nextLong(bound));
            fenced(lease, locked -> mapper.waitStep(locked.id(), step.id(), StepStatus.RETRY_WAIT, code,
                    delay * 1000));
            return true; // the planner releases the lease while the retry is not due
        }
        fenced(lease, locked -> mapper.endStep(locked.id(), step.id(), StepStatus.FAILED, code));
        return true;
    }

    // ------------------------------------------------------------------ effects

    /**
     * Presents the step's single logical effect to the cost port. A first presentation counts an attempt; a
     * recovery presentation reuses the same key and hash and does not.
     */
    private boolean presentEffect(Lease lease, RequestRow request, StepRow step, int attemptIncrement) {
        int attempt = start(lease, step, attemptIncrement);
        StageWork.StepContext context = context(request, step, attempt);
        PricedRequest priced;
        String effectKey;
        String requestHash;
        try {
            priced = work.price(context);
            effectKey = EffectKey.forInput(request.id(), step.stage(), step.targetKey(), step.inputGeneration());
            requestHash = EffectRequestHash.of(step.stage(), step.targetKey(), step.inputGeneration(), priced);
        } catch (RuntimeException e) {
            if (attemptIncrement == 0) {
                // The port may already hold this effect; without its identity we can only wait for recovery.
                log.warn("Production step {} {} cannot be re-priced", step.id(), step.stage(), e);
                park(lease, step, "EFFECT_PRICE_UNAVAILABLE");
                return false;
            }
            return localFailure(lease, step, attempt, e); // nothing was presented to the port yet
        }
        return dispatch(lease, step, () -> cost.executeEffect(lease.stepOwner(step.id()), effectKey, requestHash,
                priced), receipt -> applyReceipt(lease, step, receipt));
    }

    /** Presents an effect through a cost-guarded call and settles its disposition. */
    private boolean dispatch(Lease lease, StepRow step, Supplier<EffectResult> effect,
            Function<Receipt, Boolean> onReceipt) {
        EffectResult result;
        try {
            result = withHeartbeat(lease, effect);
        } catch (RuntimeException e) {
            log.warn("Production step {} {} effect outcome unknown", step.id(), step.stage(), e);
            result = null;
        }
        if (result == null || result.disposition() == null) {
            park(lease, step, "EFFECT_UNKNOWN");
            return false;
        }
        switch (result.disposition()) {
            case RECEIPT -> {
                return onReceipt.apply(result.receipt());
            }
            case REJECTED -> {
                fenced(lease, locked -> {
                    resumeRequest(locked);
                    return mapper.endStep(locked.id(), step.id(),
                            locked.cancelRequested() ? StepStatus.CANCELLED : StepStatus.FAILED, "EFFECT_REJECTED");
                });
                return true;
            }
            case WAITING -> {
                park(lease, step, "EFFECT_WAITING");
                return false;
            }
            default -> {
                park(lease, step, "EFFECT_RECOVERY_REQUIRED");
                return false;
            }
        }
    }

    /** Applies a final receipt and the step result in one transaction, joined by the cost port. */
    private boolean applyReceipt(Lease lease, StepRow step, Receipt receipt) {
        if (receipt == null || receipt.outcome() == null) {
            park(lease, step, "RECEIPT_INVALID");
            return false;
        }
        try {
            fenced(lease, locked -> {
                cost.markReceiptApplied(lease.stepOwner(step.id()), receipt.operationId());
                resumeRequest(locked);
                return switch (receipt.outcome()) {
                    case RESULT_ADOPTED -> mapper.succeedStep(locked.id(), step.id(), receipt.resultRef() != null
                            ? receipt.resultRef() : "operation:" + receipt.operationId());
                    case EXECUTED_FAILED -> mapper.endStep(locked.id(), step.id(), StepStatus.FAILED,
                            "EFFECT_EXECUTED_FAILED");
                    case NOT_EXECUTED -> mapper.endStep(locked.id(), step.id(),
                            locked.cancelRequested() ? StepStatus.CANCELLED : StepStatus.FAILED,
                            "EFFECT_NOT_EXECUTED");
                };
            });
            return true;
        } catch (LeaseLostException lost) {
            throw lost;
        } catch (RuntimeException e) {
            log.warn("Production step {} receipt {} not applied; recheck later", step.id(), receipt.operationId(), e);
            park(lease, step, "RECEIPT_APPLY_FAILED");
            return false;
        }
    }

    /** Effect outcome not final: keep the reservation, mark the request for recovery and release the lease. */
    private void park(Lease lease, StepRow step, String code) {
        fenced(lease, locked -> {
            // An accepted supplier job is only waiting for its next poll; an unknown outcome waits for the full recheck.
            mapper.waitStep(locked.id(), step.id(), StepStatus.RECOVERY_REQUIRED, code,
                    QUEUED_CODE.equals(code) ? QUEUED_RECHECK_MICROS : recheckMicros());
            mapper.moveRequest(locked.id(), ProductionStatus.RUNNING, ProductionStatus.RECOVERY_REQUIRED);
            return mapper.release(locked.id(), lease.owner(), lease.epoch());
        });
    }

    private void resumeRequest(RequestRow locked) {
        mapper.moveRequest(locked.id(), ProductionStatus.RECOVERY_REQUIRED, ProductionStatus.RUNNING);
    }

    // ------------------------------------------------------------------ V2-02 discovery

    private static boolean isDiscover(RequestRow request, StepRow step) {
        return request.discovery() && step.stage() == ProductionStage.DISCOVER;
    }

    /**
     * DISCOVER of a discovery request: the snapshot input is presented through the discovery port, which owns
     * reservation, the single dispatch and the receipt. A recovery presentation re-presents the same input and does
     * not count an attempt. On an adopted receipt the stored response is verified, evaluated against the catalog
     * and committed together with the receipt and the step result.
     */
    private boolean runDiscover(Lease lease, RequestRow request, StepRow step, int attemptIncrement) {
        int attempt = start(lease, step, attemptIncrement);
        StepOwner owner = lease.stepOwner(step.id());
        Input input;
        try {
            input = discovery.port().input(request.id());
            DiscoveryInputs.validate(input);
        } catch (RuntimeException e) {
            if (attemptIncrement == 0) {
                log.warn("Production step {} discovery input unavailable for recovery", step.id(), e);
                park(lease, step, "EFFECT_PRICE_UNAVAILABLE");
                return false;
            }
            return localFailure(lease, step, attempt, e); // nothing was presented yet
        }
        return dispatch(lease, step, () -> discovery.port().discover(owner, input),
                receipt -> applyDiscovery(lease, step, input, receipt));
    }

    private boolean applyDiscovery(Lease lease, StepRow step, Input input, Receipt receipt) {
        if (receipt == null || receipt.outcome() == null) {
            park(lease, step, "RECEIPT_INVALID");
            return false;
        }
        if (receipt.outcome() != ProductionCostPort.Outcome.RESULT_ADOPTED) {
            return applyReceipt(lease, step, receipt); // executed-failed or not executed: no candidates to keep
        }
        StepOwner owner = lease.stepOwner(step.id());
        Response response;
        try {
            response = discovery.port().response(owner, receipt);
            DiscoveryResponseValidator.validate(input, response);
        } catch (DiscoveryResponseException invalid) {
            // The cost is confirmed; a response outside the contract is never kept as a discovery result.
            log.warn("Production step {} discovery response rejected: {}", step.id(), invalid.field());
            return failWithReceipt(lease, step, receipt, DiscoveryResponseException.CODE);
        } catch (LeaseLostException lost) {
            throw lost;
        } catch (RuntimeException e) {
            log.warn("Production step {} discovery response unavailable", step.id(), e);
            park(lease, step, "DISCOVERY_RESPONSE_UNAVAILABLE");
            return false;
        }
        List<EvaluatedCandidate> evaluations;
        try {
            List<CatalogEntry> catalog = discovery.port().catalog(lease.requestId(), response.candidates());
            evaluations = discovery.evaluator().evaluate(input, response, catalog);
        } catch (RuntimeException e) {
            log.warn("Production step {} discovery evaluation failed", step.id(), e);
            park(lease, step, "DISCOVERY_EVALUATION_FAILED");
            return false;
        }
        try {
            fenced(lease, locked -> {
                boolean manual = discovery.port().manualMode(owner.requestId());
                boolean eligible = evaluations.stream().anyMatch(candidate ->
                        manual ? candidate.manuallySelectable() : candidate.eligible());
                discovery.port().applyEvaluation(owner, receipt, evaluations);
                resumeRequest(locked);
                // R03: no eligible candidate fails DISCOVER; no further discovery or regeneration is attempted
                return eligible ? mapper.succeedStep(locked.id(), step.id(), "discovery:" + locked.id())
                        : mapper.endStep(locked.id(), step.id(), StepStatus.FAILED, NO_ELIGIBLE);
            });
            return true;
        } catch (LeaseLostException lost) {
            throw lost;
        } catch (RuntimeException e) {
            log.warn("Production step {} discovery evaluation not applied; recheck later", step.id(), e);
            park(lease, step, "RECEIPT_APPLY_FAILED");
            return false;
        }
    }

    private boolean failWithReceipt(Lease lease, StepRow step, Receipt receipt, String code) {
        try {
            fenced(lease, locked -> {
                cost.markReceiptApplied(lease.stepOwner(step.id()), receipt.operationId());
                resumeRequest(locked);
                return mapper.endStep(locked.id(), step.id(), StepStatus.FAILED, code);
            });
            return true;
        } catch (LeaseLostException lost) {
            throw lost;
        } catch (RuntimeException e) {
            log.warn("Production step {} receipt {} not applied; recheck later", step.id(), receipt.operationId(), e);
            park(lease, step, "RECEIPT_APPLY_FAILED");
            return false;
        }
    }

    /** Runs existing selection for a user-driven request under its explicit lease. */
    public boolean selectWorker(ProductionCostPort.StepOwner owner) {
        return selectWorker(owner, () -> !mapper.realAutomationManaged(owner.requestId()));
    }

    public boolean selectWorker(ProductionCostPort.StepOwner owner, java.util.function.BooleanSupplier permitted) {
        return selectWorker(owner, permitted, evidenceFilter(owner.requestId())) == WorkerSelect.SELECTED;
    }

    private com.aistudio.production.research.ResearchEvidence evidence;

    /** V2-05C: with it, no SELECT path can link a version 4 request's candidate that lacks READY evidence. */
    public ProductionExecutor withEvidence(com.aistudio.production.research.ResearchEvidence evidence) {
        this.evidence = evidence;
        return this;
    }

    private java.util.function.IntPredicate evidenceFilter(long requestId) {
        if (evidence == null) {
            return null;
        }
        var status = evidence.status(requestId);
        return status.state() == com.aistudio.production.research.ResearchEvidence.State.NOT_REQUIRED ? null
                : status.ready()::contains;
    }

    public WorkerSelect selectWorker(ProductionCostPort.StepOwner owner, java.util.function.IntPredicate evidenceReady) {
        return selectWorker(owner, () -> !mapper.realAutomationManaged(owner.requestId()), evidenceReady);
    }

    /** Result of a Worker SELECT that may only choose candidates with a READY evidence pack (V2-05C). */
    public enum WorkerSelect { SELECTED, NOT_SELECTED, EVIDENCE_MISSING }

    /**
     * @param evidenceReady when not null, only candidates it accepts may be linked: AUTO takes the best ranked
     *     candidate with READY evidence, MANUAL keeps the requester's choice and never substitutes another
     */
    public WorkerSelect selectWorker(ProductionCostPort.StepOwner owner, java.util.function.BooleanSupplier permitted,
            java.util.function.IntPredicate evidenceReady) {
        var lease = new Lease(owner.requestId(), owner.leaseOwner(), owner.leaseEpoch());
        var request = transactions.execute(() -> mapper.lock(owner.requestId()));
        if (request == null || !RealMediaProfile.workerPipeline(request.pipelineVersion())) {
            throw new IllegalArgumentException("Expected a Worker production request");
        }
        var step = mapper.steps(owner.requestId()).stream()
                .filter(row -> row.id() == owner.stepId() && row.stage() == ProductionStage.SELECT)
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Expected owned SELECT step"));
        SelectOutcome outcome = discoverySelect(lease, request, step, permitted, evidenceReady).outcome();
        if (outcome == SelectOutcome.EVIDENCE_MISSING) {
            return WorkerSelect.EVIDENCE_MISSING;
        }
        return mapper.steps(owner.requestId()).stream()
                .anyMatch(row -> row.id() == owner.stepId() && row.status() == StepStatus.SUCCEEDED)
                ? WorkerSelect.SELECTED : WorkerSelect.NOT_SELECTED;
    }

    enum SelectOutcome { LINKED, WAITING, FAILED, CANCELLED, EVIDENCE_MISSING }

    /**
     * SELECT of a discovery request (R04, R07), in one fenced transaction: request lock, then the discovery port's
     * channel lock, re-evaluation against the latest catalog, then either the link with the selection record and
     * SELECT completion, or (MANUAL) recording the invalidated choice and waiting again. The re-check runs before
     * the attempt is counted, so a choice invalidated by a catalog change does not use up an attempt. Any failure
     * rolls the whole transaction back and is then counted as one local attempt.
     */
    private boolean runDiscoverySelect(Lease lease, RequestRow request, StepRow step) {
        return runDiscoverySelect(lease, request, step, () -> true);
    }

    private boolean runDiscoverySelect(Lease lease, RequestRow request, StepRow step,
            java.util.function.BooleanSupplier permitted) {
        // the planner decides next from the committed state (finish, wait or cancel)
        return discoverySelect(lease, request, step, permitted, null).drive();
    }

    /** {@code outcome} is null after a local failure; {@code drive} is what the claim loop continues with. */
    private record SelectRun(SelectOutcome outcome, boolean drive) {}

    private SelectRun discoverySelect(Lease lease, RequestRow request, StepRow step,
            java.util.function.BooleanSupplier permitted, java.util.function.IntPredicate evidenceReady) {
        StepOwner owner = lease.stepOwner(step.id());
        SelectOutcome outcome;
        try {
            Input input = discovery.port().input(request.id());
            DiscoveryInputs.validate(input);
            outcome = fenced(lease, true, locked -> permitted.getAsBoolean()
                    ? selectInTransaction(owner, locked, step, input, evidenceReady) : SelectOutcome.WAITING);
        } catch (LeaseLostException lost) {
            throw lost;
        } catch (RuntimeException e) {
            int attempt = start(lease, step, 1);
            return new SelectRun(null, localFailure(lease, step, attempt, e));
        }
        log.info("Production request {} discovery SELECT: {}", request.id(), outcome);
        return new SelectRun(outcome, true);
    }

    private SelectOutcome selectInTransaction(StepOwner owner, RequestRow locked, StepRow step, Input input,
            java.util.function.IntPredicate evidenceReady) {
        if (locked.cancelRequested()) {
            return SelectOutcome.CANCELLED; // never link after cancel; the planner cancels the request
        }
        SelectionBatch batch = discovery.port().lockForSelection(owner);
        if (batch == null || batch.candidates() == null || batch.candidates().isEmpty()) {
            throw new IllegalStateException("No evaluated discovery batch for request " + locked.id());
        }
        // The stored batch is rebuilt for evaluation only; the fingerprint uses the hash the adapter verified
        // against the applied receipt.
        Response response = DiscoverySelections.response(batch.candidates());
        if (batch.responseHash() == null || batch.responseHash().isBlank()) {
            throw new IllegalStateException("No verified discovery response hash for request " + locked.id());
        }
        // Only attempt-based requests can freeze the V8 expert contract. Legacy media has its own profile schema.
        var profile = locked.attempts() && media != null ? media.workerProfile(locked.id()) : null;
        var expert = profile == null || profile.prompts() == null ? null : profile.prompts().expertPrompts();
        List<EvaluatedCandidate> fresh = expert != null
                && com.aistudio.production.content.ExpertPrompts.expertReviewed(expert.version())
                ? batch.candidates()
                : DiscoverySelections.merge(batch.candidates(), discovery.evaluator().evaluate(input, response,
                        discovery.port().catalog(locked.id(), response.candidates())));
        List<EvaluatedCandidate> ranked = DiscoverySelections.ranked(fresh);
        EvaluatedCandidate chosen;
        if (batch.mode() == Mode.MANUAL) {
            if (batch.chosenCandidateId() == null) {
                awaitChoice(locked, step);
                return SelectOutcome.WAITING;
            }
            if (evidenceReady != null && !evidenceReady.test(batch.chosenCandidateId())) {
                return SelectOutcome.EVIDENCE_MISSING; // the requester's topic is held, never replaced
            }
            chosen = fresh.stream().filter(c -> c.candidateId() == batch.chosenCandidateId())
                    .filter(c -> batch.permitsManualChoice(c)).findFirst().orElse(null);
            if (chosen == null) {
                discovery.port().invalidateManualChoice(owner, batch.version(), fresh);
                if (fresh.stream().anyMatch(EvaluatedCandidate::manuallySelectable)) {
                    awaitChoice(locked, step); // remaining eligible candidates: the requester chooses again
                    return SelectOutcome.WAITING;
                }
                startCounted(locked, step);
                mapper.endStep(locked.id(), step.id(), StepStatus.FAILED, NO_ELIGIBLE);
                return SelectOutcome.FAILED;
            }
        } else {
            if (ranked.isEmpty()) {
                // keep the latest catalog reasons next to the first evaluation before failing
                discovery.port().recordExhaustedSelection(owner, batch.version(), fresh);
                startCounted(locked, step);
                mapper.endStep(locked.id(), step.id(), StepStatus.FAILED, NO_ELIGIBLE);
                return SelectOutcome.FAILED;
            }
            chosen = evidenceReady == null ? ranked.get(0)
                    : ranked.stream().filter(c -> evidenceReady.test(c.candidateId())).findFirst().orElse(null);
            if (chosen == null) {
                return SelectOutcome.EVIDENCE_MISSING; // nothing linked or counted; the request is held
            }
            if (chosen != ranked.get(0)) {
                log.info("Production request {} SELECT: candidate {} had no usable evidence; candidate {} chosen",
                        locked.id(), ranked.get(0).candidateId(), chosen.candidateId());
            }
        }
        startCounted(locked, step);
        ProductionSelectionPort.Selection value = DiscoverySelections.selection(input, chosen, batch.responseHash());
        ProductionSelectionPort.Selected selected = selection.link(owner, value);
        discovery.port().recordSelection(owner, batch.version(), chosen.candidateId(),
                DiscoverySelections.rationale(batch.mode(), chosen, ranked.size()), fresh);
        mapper.startRun(selected.contentId(), selected.runId());
        if (mapper.succeedStep(locked.id(), step.id(), "run:" + selected.runId()) != 1) {
            throw new IllegalStateException("SELECT step " + step.id() + " could not complete");
        }
        return SelectOutcome.LINKED;
    }

    /**
     * A MANUAL request waits for the requester with SELECT PENDING, the condition the claim query, the planner and
     * the API use. A SELECT waiting for a local retry goes back to PENDING without a retry time; its attempts are
     * kept, so the next attempt after a new choice counts on top of them.
     */
    private void awaitChoice(RequestRow locked, StepRow step) {
        mapper.awaitChoice(locked.id(), step.id());
    }

    private void startCounted(RequestRow locked, StepRow step) {
        if (mapper.startStep(locked.id(), step.id(), 1) != 1) {
            throw new IllegalStateException("Step " + step.id() + " cannot start");
        }
    }

    static final String NO_ELIGIBLE = "DISCOVERY_NO_ELIGIBLE_CANDIDATE";

    // ------------------------------------------------------------------ V2-03 planning

    private static boolean isPlanning(RequestRow request, StepRow step) {
        return request.planning() && (step.stage() == ProductionStage.RESEARCH
                || step.stage() == ProductionStage.SCRIPT || step.stage() == ProductionStage.SCENES);
    }

    /**
     * RESEARCH, SCRIPT or SCENES of a planning request. The fixed input comes from the planning port (first built
     * from the applied previous step, then the stored copy), and the effect is presented only through the port,
     * which owns reservation, the single dispatch, response storage and settlement. A recovery presentation reuses
     * the stored input and does not count an attempt. The executor never calls a provider itself.
     */
    private boolean runPlanning(Lease lease, RequestRow request, StepRow step, int attemptIncrement) {
        int attempt = start(lease, step, attemptIncrement);
        StepOwner owner = lease.stepOwner(step.id());
        Object input;
        try {
            input = switch (step.stage()) {
                case RESEARCH -> planning.port().researchInput(request.id());
                case SCRIPT -> planning.port().scriptInput(request.id());
                case SCENES -> planning.port().scenesInput(request.id());
                default -> throw new IllegalStateException("Not a planning stage: " + step.stage());
            };
            if (input == null) {
                throw new IllegalStateException("No planning input for step " + step.id());
            }
        } catch (RuntimeException e) {
            if (attemptIncrement == 0) {
                log.warn("Production step {} planning input unavailable for recovery", step.id(), e);
                park(lease, step, "EFFECT_PRICE_UNAVAILABLE");
                return false;
            }
            return localFailure(lease, step, attempt, e); // nothing was presented yet
        }
        return dispatch(lease, step, () -> switch (step.stage()) {
            case RESEARCH -> planning.port().research(owner, (ResearchInput) input, planning.maximumKrw());
            case SCRIPT -> planning.port().script(owner, (ScriptInput) input, planning.maximumKrw());
            case SCENES -> planning.port().scenes(owner, (ScenesInput) input, planning.maximumKrw());
            default -> throw new IllegalStateException("Not a planning stage: " + step.stage());
        }, receipt -> applyPlanning(lease, step, input, receipt));
    }

    /**
     * Adopted planning receipt: read the stored response through the port, review it against the fixed input, then
     * in one fenced transaction store the review with the receipt (the port marks the receipt applied) and finish
     * the step. A review with a required block fails the step with {@link ProductionPlanning#BLOCKED}, which stops
     * the request before the next stage; a review with recommendations only is kept and the step succeeds. Nothing
     * is regenerated. A response that cannot be read or reviewed keeps the receipt unapplied for a recheck.
     */
    private boolean applyPlanning(Lease lease, StepRow step, Object input, Receipt receipt) {
        if (receipt == null || receipt.outcome() == null) {
            park(lease, step, "RECEIPT_INVALID");
            return false;
        }
        if (receipt.outcome() != ProductionCostPort.Outcome.RESULT_ADOPTED) {
            return applyReceipt(lease, step, receipt); // executed-failed or not executed: no result to review
        }
        StepOwner owner = lease.stepOwner(step.id());
        PlanningExecutionPort.CandidateResult candidate;
        try {
            candidate = planning.port().response(owner, receipt);
        } catch (LeaseLostException lost) {
            throw lost;
        } catch (RuntimeException e) {
            log.warn("Production step {} planning response unavailable", step.id(), e);
            park(lease, step, "PLANNING_RESPONSE_UNAVAILABLE");
            return false;
        }
        Validation validation;
        try {
            if (candidate == null || candidate.stage() != step.stage()) {
                throw new IllegalStateException("Planning response belongs to another stage");
            }
            validation = planning.review().review(step.stage(), input, candidate.body());
        } catch (RuntimeException e) {
            log.warn("Production step {} planning review failed", step.id(), e);
            park(lease, step, "PLANNING_REVIEW_FAILED");
            return false;
        }
        try {
            fenced(lease, locked -> {
                planning.port().apply(owner, receipt, validation);
                resumeRequest(locked);
                int changed = validation.blocked()
                        ? mapper.endStep(locked.id(), step.id(), StepStatus.FAILED, ProductionPlanning.BLOCKED)
                        : mapper.succeedStep(locked.id(), step.id(), "planning:" + receipt.operationId());
                if (changed != 1) {
                    throw new IllegalStateException("Planning step " + step.id() + " could not finish");
                }
                return changed;
            });
            if (validation.blocked()) {
                log.info("Production step {} {} blocked by review: {}", step.id(), step.stage(),
                        validation.findings().stream()
                                .filter(finding -> finding.severity() == ProductionPlanning.Severity.BLOCK)
                                .map(ProductionPlanning.Finding::code).distinct().toList());
            }
            return true;
        } catch (LeaseLostException lost) {
            throw lost;
        } catch (RuntimeException e) {
            log.warn("Production step {} planning receipt {} not applied; recheck later", step.id(),
                    receipt.operationId(), e);
            park(lease, step, "RECEIPT_APPLY_FAILED");
            return false;
        }
    }

    // ------------------------------------------------------------------ finish

    /**
     * The cost check and every completion write share one transaction that holds the request lock. Settlement
     * and evidence writers lock the request first, so the cost state cannot change between check and completion.
     * The cost port's reads join this transaction (READ COMMITTED, non-locking, no budget_control). Any failure
     * rolls the whole completion back and the request waits for a recheck.
     *
     * <p>The planned target comes from a snapshot taken in an earlier transaction. A cancel committed since then
     * (the cancel API writes under the same request lock) is re-read here from the locked row and wins: the request
     * finishes as CANCELLED, as the planner would decide from the current state.
     */
    private void finish(Lease lease, List<StepRow> steps, ProductionStatus planned) {
        long anchor = anchorStep(steps);
        boolean[] costRead = { false };
        ProductionStatus[] finished = { planned };
        String blocked;
        try {
            blocked = fenced(lease, locked -> {
                costRead[0] = false; // a lock-conflict retry repeats the whole transaction
                ProductionStatus target = locked.cancelRequested() ? ProductionStatus.CANCELLED : planned;
                finished[0] = target;
                CostState state = cost.readCostState(locked.id());
                costRead[0] = true;
                String reason = blockReason(state, target);
                if (reason != null) {
                    postpone(lease, locked, anchor);
                    return reason;
                }
                if (target == ProductionStatus.CANCELLED) {
                    mapper.cancelOpenSteps(locked.id());
                }
                mapper.clearRechecks(locked.id());
                if (locked.runId() != null) {
                    mapper.releaseActiveRun(locked.contentId(), locked.runId());
                    mapper.finishRun(locked.contentId(), locked.runId(), target.name());
                }
                if (mapper.finishRequest(locked.id(), target) != 1) {
                    throw new IllegalStateException("Production request " + locked.id() + " could not finish");
                }
                return null;
            });
        } catch (LeaseLostException lost) {
            throw lost;
        } catch (RuntimeException e) {
            blocked = costRead[0] ? "FINISH_FAILED" : "COST_STATE_UNAVAILABLE";
            log.warn("Production request {} completion rolled back: {}", lease.requestId(), blocked, e);
            fenced(lease, locked -> postpone(lease, locked, anchor));
        }
        if (blocked != null) {
            log.warn("Production request {} cannot finish as {}: {}", lease.requestId(), finished[0], blocked);
            return;
        }
        log.info("Production request {} finished as {}", lease.requestId(), finished[0]);
    }

    private static String blockReason(CostState state, ProductionStatus target) {
        return state == null ? "COST_STATE_UNAVAILABLE"
                : state.unresolved() ? "COST_UNRESOLVED"
                : !state.unappliedReceipts().isEmpty() ? "RECEIPT_UNAPPLIED"
                : state.spendingBlocked() && target == ProductionStatus.SUCCEEDED ? "SPENDING_BLOCKED"
                : null;
    }

    /** Keeps the request and its run open, schedules a recheck and releases the lease. */
    private int postpone(Lease lease, RequestRow locked, long anchor) {
        mapper.scheduleRecheck(locked.id(), anchor, recheckMicros());
        mapper.moveRequest(locked.id(), ProductionStatus.RUNNING, ProductionStatus.RECOVERY_REQUIRED);
        return mapper.release(locked.id(), lease.owner(), lease.epoch());
    }

    /** The last step that ran; it carries the recheck time of a request blocked on cost state. */
    private static long anchorStep(List<StepRow> steps) {
        long anchor = steps.get(0).id();
        for (StepRow step : steps) {
            if (step.status() != StepStatus.PENDING) {
                anchor = step.id();
            }
        }
        return anchor;
    }

    // ------------------------------------------------------------------ lease and transactions

    private int start(Lease lease, StepRow step, int attemptIncrement) {
        fenced(lease, locked -> {
            if (mapper.startStep(locked.id(), step.id(), attemptIncrement) != 1) {
                throw new IllegalStateException("Step " + step.id() + " cannot start");
            }
            return null;
        });
        return step.attempts() + attemptIncrement;
    }

    private void release(Lease lease) {
        transactions.execute(() -> mapper.release(lease.requestId(), lease.owner(), lease.epoch()));
    }

    /** Locks the request, verifies owner, epoch and expiry on the DB clock, renews the lease, then runs work. */
    <T> T fenced(Lease lease, Function<RequestRow, T> work) {
        return fenced(lease, false, work);
    }

    private <T> T fenced(Lease lease, boolean guardApproval, Function<RequestRow, T> work) {
        return transactions.execute(() -> {
            if (guardApproval) {
                control.shared();
            }
            RequestRow locked = mapper.lock(lease.requestId());
            if (locked == null || !lease.owner().equals(locked.leaseOwner()) || locked.leaseEpoch() != lease.epoch()
                    || !locked.leaseValid()
                    || mapper.heartbeat(locked.id(), lease.owner(), lease.epoch(), leaseMicros()) != 1) {
                throw new LeaseLostException(lease.requestId());
            }
            return work.apply(locked);
        });
    }

    /** Renews the lease periodically while work runs outside a transaction. */
    private <T> T withHeartbeat(Lease lease, Supplier<T> task) {
        ScheduledFuture<?> beat = scheduleHeartbeat(lease);
        try {
            return task.get();
        } finally {
            beat.cancel(false);
        }
    }

    private ScheduledFuture<?> scheduleHeartbeat(Lease lease) {
        AtomicBoolean lost = new AtomicBoolean();
        long period = Math.max(200, properties.leaseDuration().toMillis() / 3);
        return heartbeats.scheduleAtFixedRate(() -> {
            try {
                if (!lost.get() && heartbeat(lease) != 1) {
                    lost.set(true);
                    log.warn("Production request {} lease epoch {} could not be renewed", lease.requestId(),
                            lease.epoch());
                }
            } catch (RuntimeException e) {
                log.warn("Production request {} heartbeat failed", lease.requestId(), e);
            }
        }, period, period, TimeUnit.MILLISECONDS);
    }

    int heartbeat(Lease lease) {
        return transactions.execute(() -> mapper.heartbeat(lease.requestId(), lease.owner(), lease.epoch(),
                leaseMicros()));
    }

    private StageWork.StepContext context(RequestRow request, StepRow step, int attempt) {
        return new StageWork.StepContext(request.id(), step.id(), step.stage(), step.targetKey(),
                step.inputGeneration(), attempt, request.channelId(), request.contentType(), request.contentId(),
                request.runId());
    }

    private static String requireResult(String result) {
        if (result == null || result.isBlank() || result.length() > 512) {
            throw new IllegalStateException("A local step must return a result reference of at most 512 chars");
        }
        return result;
    }

    private long leaseMicros() {
        return properties.leaseDuration().toNanos() / 1000;
    }

    /** Paid media step whose supplier accepted the job and asked to be polled again shortly (no unknown outcome). */
    static final String QUEUED_CODE = "MEDIA_SUPPLIER_QUEUED";
    private static final long QUEUED_RECHECK_MICROS = 3_000_000L;

    private long recheckMicros() {
        return properties.recoveryRecheck().toNanos() / 1000;
    }

    private static boolean isTerminal(ProductionStatus status) {
        return status == ProductionStatus.SUCCEEDED || status == ProductionStatus.FAILED
                || status == ProductionStatus.CANCELLED;
    }

    /** Package-private so a test can act between the planning snapshot and the completion transaction. */
    record Snapshot(RequestRow request, List<StepRow> steps, boolean awaitingChoice, java.util.Set<Long> persisted) {}

    @Override
    public void close() {
        heartbeats.shutdownNow();
    }
}
