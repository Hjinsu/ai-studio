package com.aistudio.production.worker;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.aistudio.production.contract.DiscoveryExecutionPort;
import com.aistudio.production.contract.PlanningExecutionPort;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.WorkerDiscoveryRequest;
import com.aistudio.production.contract.WorkerExchange;
import com.aistudio.production.execution.ManualWorkerExchange;
import com.aistudio.production.execution.WorkerStageAdoption;
import com.aistudio.production.worker.WorkerPorts.Kind;
import com.aistudio.production.worker.WorkerPorts.Session;

import tools.jackson.databind.json.JsonMapper;

/**
 * One user-run Worker step. The command holds the request lease for the whole exchange because the common contract
 * only adopts a result issued under the current lease epoch: it issues (or re-presents) the request, publishes the
 * request file, waits for the Claude draft and Codex review files the user produces, and adopts them once through
 * the common adoption. Nothing here calls a CLI, an account token or a paid API, and nothing repeats unattended.
 */
public class UserWorkerFlow {
    public enum Status {
        /** v2-media-3 SCRIPT: the review was stored; a rewrite or a person is needed. */
        REVISION_REQUIRED, HELD, ENDED,
        ADOPTED, ALREADY_APPLIED, SELECTED, TIMED_OUT, REJECTED, LEASE_UNAVAILABLE, NOT_A_WORKER_STAGE, FILE_ERROR,
        /** The request cannot receive its frozen instructions; nothing changed and no attempt was counted. */
        INSTRUCTIONS_UNAVAILABLE
    }

    public record Outcome(Status status, ProductionStage stage, String requestFile, String detail) {}

    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    /** Runs the existing server SELECT for a request whose DISCOVER result was adopted. */
    @FunctionalInterface
    public interface Selection {
        boolean select(com.aistudio.production.contract.ProductionCostPort.StepOwner owner);
    }

    private static final Logger log = LoggerFactory.getLogger(UserWorkerFlow.class);
    static final List<String> CRITERIA = List.of("scienceAccuracy", "firstSecondsHook", "characterAction",
            "visualComedy", "visualPotential", "noDuplicate");

    private final WorkerPorts.Sessions sessions;
    private final WorkerPorts.Files files;
    private final ManualWorkerExchange exchanges;
    private final WorkerStageAdoption adoption;
    private final Selection selection;
    private final DiscoveryExecutionPort discovery;
    private final PlanningExecutionPort planning;
    private final JsonMapper json;
    private final Supplier<Instant> clock;
    private final Sleeper sleeper;

    public UserWorkerFlow(WorkerPorts.Sessions sessions, WorkerPorts.Files files, ManualWorkerExchange exchanges,
            WorkerStageAdoption adoption, Selection selection, DiscoveryExecutionPort discovery,
            PlanningExecutionPort planning, JsonMapper json, Supplier<Instant> clock, Sleeper sleeper) {
        this.sessions = sessions;
        this.files = files;
        this.exchanges = exchanges;
        this.adoption = adoption;
        this.selection = selection;
        this.discovery = discovery;
        this.planning = planning;
        this.json = json;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    public Outcome run(long requestId, String holder, Duration wait, Duration pollEvery) {
        java.util.Optional<Session> opened;
        try {
            opened = sessions.open(requestId, holder);
        } catch (WorkerInstructions.StrategyChanged unavailable) {
            return new Outcome(Status.INSTRUCTIONS_UNAVAILABLE, null, null, unavailable.getMessage());
        }
        if (opened.isEmpty()) {
            return new Outcome(Status.LEASE_UNAVAILABLE, null, null, "WORKER_LEASE_UNAVAILABLE");
        }
        Session session = opened.get();
        try {
            ProductionStage stage = session.stage();
            if (stage == ProductionStage.SELECT) {
                return selection.select(session.owner())
                        ? new Outcome(Status.SELECTED, stage, null, null)
                        : new Outcome(Status.REJECTED, stage, null, "WORKER_SELECT_INCOMPLETE");
            }
            if (stage != ProductionStage.DISCOVER && stage != ProductionStage.RESEARCH && stage != ProductionStage.SCRIPT
                    && stage != ProductionStage.SCENES) {
                return new Outcome(Status.NOT_A_WORKER_STAGE, stage, null, stage.name());
            }
            Prepared prepared;
            try {
                prepared = prepare(session);
            } catch (WorkerInstructions.StrategyChanged changed) {
                return new Outcome(Status.INSTRUCTIONS_UNAVAILABLE, stage, null, changed.getMessage());
            }
            Instant deadline = clock.get().plus(wait);
            while (true) {
                Outcome adopted = adoptPublished(prepared);
                if (adopted != null) {
                    return adopted;
                }
                if (!clock.get().isBefore(deadline)) {
                    return new Outcome(Status.TIMED_OUT, stage, "requestScript/" + prepared.name(), null);
                }
                sleeper.sleep(pollEvery);
            }
        } catch (IOException e) {
            log.warn("Worker request {} file exchange failed: {}", requestId, e.getMessage());
            return new Outcome(Status.FILE_ERROR, session.stage(), null, "WORKER_FILE_UNAVAILABLE");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Outcome(Status.TIMED_OUT, session.stage(), null, "INTERRUPTED");
        } finally {
            sessions.close(session);
        }
    }

    /** An issued request whose file is published; the same identity until the lease ends. */
    public record Prepared(Session session, WorkerExchange.Identity identity, String name, String canonicalInput,
            String instructionsVersion) {
        public Prepared(Session session, WorkerExchange.Identity identity, String name, String canonicalInput) {
            this(session, identity, name, canonicalInput, "");
        }
    }

    /**
     * Issues (or re-presents) the request of an open DISCOVER, RESEARCH, SCRIPT or SCENES session and publishes its
     * request file. Earlier unanswered exchanges are recorded as late evidence first.
     *
     * @throws WorkerInstructions.StrategyChanged when the request cannot receive its frozen instructions
     */
    public Prepared prepare(Session session) throws IOException {
        return prepareRetry(session, null);
    }

    public Prepared prepareRetry(Session session, com.aistudio.production.content.ExpertPrompts.Selection retry)
            throws IOException {
        ProductionStage stage = session.stage();
        // Before issuing: a request never receives prompt text other than the strategy frozen at creation.
        WorkerInstructions.Instruction instruction = retry == null ? WorkerInstructions.forSession(session)
                : WorkerInstructions.forRetry(session, retry);
        String fixed = fixedInput(session);
        recordLate(session);
        var request = exchanges.issue(session.owner(), stage, fixed);
        var identity = request.identity();
        String name = WorkerEnvelopes.name(identity);
        files.publish(Kind.REQUEST, identity, WorkerEnvelopes.request(request, instruction,
                adoption.revision(session.owner(), stage),
                retry != null ? retry : com.aistudio.production.content.ExpertPrompts.fromProfile(session.profile()), json));
        log.info("Worker request {} published requestScript/{}", session.owner().requestId(), name);
        return new Prepared(session, identity, name, request.canonicalInput(), instruction.version());
    }

    /** Adopts the draft and review files of a prepared request once both exist; null while one is missing. */
    public Outcome adoptPublished(Prepared prepared) {
        return adoptPublished(prepared, () -> {}, () -> {});
    }

    public Outcome adoptPublished(Prepared prepared, Runnable guard, Runnable onAdopted) {
        return adoptPublishedWithReview(prepared, guard, review -> onAdopted.run());
    }

    public Outcome adoptPublishedWithReview(Prepared prepared, Runnable guard,
            java.util.function.Consumer<WorkerExchange.Review> onAdopted) {
        String draftFile;
        String reviewFile;
        try {
            draftFile = files.read(Kind.DRAFT, prepared.identity());
            reviewFile = files.read(Kind.RESULT, prepared.identity());
        } catch (IOException missing) {
            return null;
        }
        return adopt(prepared.session(), prepared.canonicalInput(), prepared.session().stage(), prepared.name(),
                draftFile, reviewFile, guard, onAdopted);
    }

    public boolean selectScenes(Prepared prepared, Runnable guard,
            java.util.function.Function<WorkerExchange.Review, WorkerStageAdoption.ScenesCandidate> choose,
            Runnable onAdopted) throws IOException {
        var identity = prepared.identity();
        var draft = WorkerEnvelopes.draft(files.read(Kind.DRAFT, identity), json);
        var review = WorkerEnvelopes.review(files.read(Kind.RESULT, identity), json);
        return adoption.selectScenes(prepared.session().owner(), prepared.canonicalInput(), identity, draft,
                review, guard, choose, onAdopted);
    }

    public boolean selectSavedScenes(Prepared prepared, Runnable guard,
            java.util.function.Function<WorkerExchange.Review, WorkerStageAdoption.ScenesCandidate> choose,
            Runnable onAdopted) {
        return adoption.selectScenes(prepared.session().owner(), prepared.canonicalInput(), prepared.identity(), null,
                null, guard, choose, onAdopted);
    }

    /** A result whose lease ended before it arrived is kept as evidence and never adopted. */
    private void recordLate(Session session) {
        for (WorkerExchange.Identity earlier : exchanges.earlier(session.owner(), session.stage())) {
            try {
                adoption.recordLate(session.owner(), WorkerEnvelopes.draft(files.read(Kind.DRAFT, earlier), json),
                        WorkerEnvelopes.review(files.read(Kind.RESULT, earlier), json));
            } catch (IOException missing) {
                // never answered
            } catch (RuntimeException invalid) {
                log.warn("Late Worker result of request {} not recorded: {}", session.owner().requestId(),
                        invalid.getMessage());
            }
        }
    }

    private Outcome adopt(Session session, String fixed, ProductionStage stage, String name, String draftFile,
            String reviewFile, Runnable guard, java.util.function.Consumer<WorkerExchange.Review> onAdopted) {
        try {
            WorkerExchange.Draft draft = WorkerEnvelopes.draft(draftFile, json);
            WorkerExchange.Review review = WorkerEnvelopes.review(reviewFile, json);
            boolean applied = adoption.adopt(session.owner(), fixed, draft, review, guard, () -> onAdopted.accept(review));
            String state = adoption.unfinishedScript(session.owner(), stage);
            if (state != null) {
                return new Outcome("REVISION_REQUIRED".equals(state) ? Status.REVISION_REQUIRED
                        : "HOLD_HUMAN".equals(state) ? Status.HELD : Status.ENDED, stage, "requestScript/" + name, state);
            }
            return new Outcome(applied ? Status.ADOPTED : Status.ALREADY_APPLIED, stage, "requestScript/" + name, null);
        } catch (RuntimeException e) {
            // stale identity, hash mismatch, schema or review block: nothing is applied and the files stay as evidence
            log.warn("Worker result for request {} rejected: {}", session.owner().requestId(), e.getMessage());
            return new Outcome(Status.REJECTED, stage, "requestScript/" + name, e.getMessage());
        }
    }

    String fixedInput(Session session) {
        long id = session.owner().requestId();
        return switch (session.stage()) {
            case DISCOVER -> {
                var input = discovery.input(id);
                yield PlanningJson.encode(new WorkerDiscoveryRequest(input, session.channelId(),
                        input.strategy() == null || input.strategy().isBlank() ? "Science comedy" : input.strategy(),
                        session.limitKrw(), 1, List.of(), CRITERIA)).json();
            }
            case RESEARCH -> PlanningJson.encode(planning.researchInput(id)).json();
            case SCRIPT -> PlanningJson.encode(planning.scriptInput(id)).json();
            case SCENES -> PlanningJson.encode(planning.scenesInput(id)).json();
            default -> throw new IllegalStateException();
        };
    }
}
