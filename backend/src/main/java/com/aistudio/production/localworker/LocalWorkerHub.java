package com.aistudio.production.localworker;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.aistudio.localworker.LocalWorkerProtocol;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.edit.EditPlan;
import com.aistudio.production.edit.EditPlanValidator;
import com.aistudio.production.edit.EditReview;
import com.aistudio.production.worker.WorkerQualityReview;
import com.aistudio.production.edit.EditTasks;
import com.aistudio.production.research.EvidenceCollector;
import com.aistudio.production.research.ResearchEvidence;
import com.aistudio.production.worker.UserWorkerFlow;
import com.aistudio.production.worker.UserWorkerFlow.Outcome;
import com.aistudio.production.worker.UserWorkerFlow.Prepared;
import com.aistudio.production.worker.UserWorkerFlow.Status;
import com.aistudio.production.worker.WorkerInstructions;
import com.aistudio.production.worker.WorkerPorts;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The backend side of the local Worker (V2-05C design 4-2, 4-4, 7-4). It decides everything that matters: which request
 * runs, under which lease, whether a role may start, and whether a returned result is adopted. Results are read from
 * the exchange folder by the backend itself and adopted once by the existing exchange rules (stage exchanges) or by the
 * server's edit-plan validation (edit tasks); the Worker's word is never evidence. A claimed exchange whose Worker goes
 * quiet is taken back; a run whose end was not confirmed pauses the request for a person instead of running again.
 */
public class LocalWorkerHub {
    /** Why a claimed exchange ended without an adopted result. */
    enum Failure { FAILED, REJECTED, RESULT_INVALID, WORKER_LOST }

    static final String STAGE = "STAGE";
    static final String EDIT = "EDIT";

    /**
     * One claimed exchange. A stage exchange holds an open session (the request lease); an edit task holds no lease:
     * RENDER is held and its task state is the guard. Runs are keyed by (kind, job, attempt, epoch, role).
     */
    record Claimed(String token, String instance, String kind, Prepared prepared, long requestId, String task, long jobId,
            int attempt, long epoch, String name, Instant created, Instant renewed, Integer approvalVersion) {
        Claimed renew(Instant now) {
            return new Claimed(token, instance, kind, prepared, requestId, task, jobId, attempt, epoch, name, created, now, approvalVersion);
        }

        List<String> roles() {
            return VisionTasks.KIND.equals(kind) ? List.of("CODEX") : List.of("CLAUDE", "CODEX");
        }
    }

    static final Set<ProductionStage> FILE_STAGES = Set.of(ProductionStage.DISCOVER, ProductionStage.RESEARCH,
            ProductionStage.SCRIPT, ProductionStage.SCENES);
    static final String EDIT_REQUESTS = "editRequest";
    static final String EDIT_RESULTS = "editResult";
    /** Codex's {@code edit-review-1} of the plan published under the same name. */
    static final String EDIT_REVIEWS = "editReview";
    private static final int MAX_FILE = 1024 * 1024;
    private static final Logger log = LoggerFactory.getLogger(LocalWorkerHub.class);

    private final LocalWorkerMapper mapper;
    private final WorkerPorts.Sessions sessions;
    private final WorkerPorts.Files files;
    private final UserWorkerFlow flow;
    private final UserWorkerFlow.Selection selection;
    private ResearchEvidence evidence;
    private EvidenceCollector collector;
    private final com.aistudio.production.execution.ProductionExecutor executor;
    private final String mode;
    private final RealWorkerApprovals approvals;
    private final com.aistudio.shared.db.LockRetryingTransactions transactions;
    private final com.aistudio.shared.db.BudgetControlLock control;
    private final EditTasks edits;
    private final Path exchange;
    private final JsonMapper strict;
    private final JsonMapper json;
    private final Duration quiet;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Claimed> claimed = new LinkedHashMap<>();
    private final Map<String, String> lastAdoptedEdit = new LinkedHashMap<>();
    private VisionTasks vision;
    private AiEngines engines;

    LocalWorkerHub(LocalWorkerMapper mapper, com.aistudio.production.execution.ProductionExecutor executor, WorkerPorts.Files files,
            UserWorkerFlow flow, UserWorkerFlow.Selection selection, EditTasks edits, Path exchange, JsonMapper json,
            Duration quiet, Clock clock, com.aistudio.shared.db.LockRetryingTransactions transactions,
            com.aistudio.shared.db.BudgetControlLock control, String mode, RealWorkerApprovals approvals) {
        this.mapper = mapper;
        this.sessions = executor;
        this.executor = executor;
        this.mode = mode;
        this.approvals = approvals;
        this.files = files;
        this.flow = flow;
        this.selection = selection;
        this.edits = edits;
        this.exchange = exchange;
        this.json = json;
        // edit-plan-1 has no field for anything else: an unknown field rejects the whole plan.
        this.strict = json.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
        this.quiet = quiet;
        this.clock = clock;
        this.transactions = transactions;
        this.control = control;
    }

    /** V2-05C: SELECT of a version 4 request waits for its evidence pack; null collector means collection is off. */
    LocalWorkerHub withEvidence(ResearchEvidence evidence, EvidenceCollector collector) {
        this.evidence = evidence;
        this.collector = collector;
        return this;
    }

    LocalWorkerHub withVision(VisionTasks tasks) {
        this.vision = tasks;
        return this;
    }

    /** Without it every slot runs on its own AI, as before V28. */
    LocalWorkerHub withEngines(AiEngines engines) {
        this.engines = engines;
        return this;
    }

    /**
     * The AI to run a slot of this request now, or null when none may (V28). REAL runs also need the AI approved by a
     * person and ready on its own. Caller holds the request lock in REAL mode.
     */
    private String engineFor(long requestId, String kind, String slot) {
        if (engines == null) {
            return slot;
        }
        var grant = mapper.read(requestId);
        if (grant == null) {
            return null;
        }
        var eligible = engines.eligible();
        return AiEngines.choose(AiEngines.Mode.valueOf(grant.engineMode()), slot, kind,
                engine -> eligible.contains(engine) && (!real() || approvals.engineUsable(requestId, engine)),
                engine -> real() ? approvals.visionModel(requestId, engine) != null : AiEngines.CODEX.equals(engine));
    }

    /** The approved Vision model a claimed Vision slot runs with on this AI, or null for any other exchange. */
    synchronized String visionModel(String instance, String token, String engine) {
        Claimed c = owned(instance, token);
        return c == null || !VisionTasks.KIND.equals(c.kind()) || !real() ? null : approvals.visionModel(c.requestId(), engine);
    }

    /** Every slot of an exchange can be run by some AI now; otherwise the request is not claimed and waits. */
    private boolean slotsCovered(long requestId, String kind, List<String> slots) {
        return slots.stream().allMatch(slot -> engineFor(requestId, kind, slot) != null);
    }

    /**
     * Before the first Worker of this backend starts: runs that never began are cancelled; a run that may still have
     * been running cannot be proven ended, so it is marked unconfirmed and its request waits for a person.
     */
    synchronized void recoverOnStart() {
        mapper.cancelAuthorized(mode);
        if (real()) {
            for (var row : mapper.recoverableResults()) {
                try {
                    recoverPublished(row);
                } catch (RuntimeException unavailable) {
                    log.warn("Published {} result of request {} remains unresolved after restart", row.kind(), row.requestId());
                }
            }
        }
        for (long request : mapper.unconfirmedRequests(mode)) {
            transactions.run(() -> {
                lockRequest(request);
                mapper.unconfirm(request);
                mapper.pause(request, "WORKER_UNCONFIRMED");
            });
            log.warn("Local Worker run of request {} could not be confirmed ended; the request waits for a person",
                    request);
        }
    }

    /** Replays files from a confirmed child exit without starting a new CLI process. */
    private void recoverPublished(LocalWorkerMapper.Recoverable row) {
        if (!approvals.scoredRequest(row.requestId())) {
            return;
        }
        var scope = approvals.scope(row.requestId());
        if (scope == null) {
            return;
        }
        boolean edit = EDIT.equals(row.kind());
        String name = row.jobId() + "-" + row.attempt() + "-" + row.epoch() + ".json";
        Path result = exchange.resolve(edit ? EDIT_RESULTS : "visionResult").resolve(name);
        if (!Files.isRegularFile(result, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(exchange.resolve("workerQuality").resolve(row.kind() + "-" + name),
                        LinkOption.NOFOLLOW_LINKS)
                || edit && !Files.isRegularFile(exchange.resolve(EDIT_REVIEWS).resolve(name), LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Instant now = clock.instant();
        String token = HexFormat.of().formatHex(bytes(24));
        var recovered = new Claimed(token, "recovery", row.kind(), null, row.requestId(), row.kind(),
                row.jobId(), row.attempt(), row.epoch(), name, now, now, scope.version());
        if (!runnable(recovered)) {
            return;
        }
        if (edit) {
            submittedEdit(recovered);
        } else {
            submittedVision(recovered);
        }
        lastAdoptedEdit.remove(recovered.instance());
    }

    /** True while this backend holds an exchange of the request: a resume must wait. */
    synchronized boolean busy(long requestId) {
        return claimed.values().stream().anyMatch(c -> c.requestId() == requestId);
    }

    /** One exchange for this Worker instance, or null when nothing can run now. */
    synchronized Map<String, Object> claim(String instance) {
        expireQuiet();
        for (Claimed existing : claimed.values()) {
            if (existing.instance().equals(instance)) {
                // A claim reply can be lost before the Worker receives its token. Only reoffer an EDIT
                // whose child has never been authorized to start. begin() still consumes AUTHORIZED once.
                if (EDIT.equals(existing.kind()) && "AUTHORIZED".equals(state(existing, "CLAUDE"))
                        && runnable(existing)) {
                    var renewed = existing.renew(clock.instant());
                    claimed.put(renewed.token(), renewed);
                    return editOffer(renewed, edits.read(renewed.jobId()).inputJson()
                            .getBytes(StandardCharsets.UTF_8), edits.feedback(renewed.jobId()));
                }
                return null;
            }
        }
        mapper.completeEnded();
        if (real() && vision != null) {
            for (long taskId : vision.claimable()) {
                var task = openVision(taskId, instance);
                if (task != null) {
                    return task;
                }
            }
        }
        long afterEdit = 0;
        for (var page = edits.claimable(mode, afterEdit); !page.isEmpty(); page = edits.claimable(mode, afterEdit)) {
            afterEdit = page.getLast();
            for (long taskId : page) {
                var task = openEdit(taskId, instance);
                if (task != null) {
                    return task;
                }
            }
        }
        long after = 0;
        for (var page = mapper.candidates(after, mode); !page.isEmpty(); page = mapper.candidates(after, mode)) {
            after = page.getLast();
            for (long requestId : page) {
                for (int step = 0; step < 4; step++) { // SELECT runs here and the next stage may follow
                    Map<String, Object> task;
                    try {
                        task = open(requestId, instance);
                    } catch (Repeat again) {
                        continue;
                    }
                    if (task != null) {
                        return task;
                    }
                    break;
                }
            }
        }
        return null;
    }

    private static final class Repeat extends RuntimeException {
        Repeat() {
            super(null, null, false, false);
        }
    }

    private Map<String, Object> openVision(long taskId, String instance) {
        var task = vision.read(taskId);
        if (task == null || busy(task.requestId()) || !vision.ready(task.requestId()) || !vision.eligible(task)
                || !covered(task.requestId(), VisionTasks.KIND, List.of(AiEngines.REVIEW_SLOT))) {
            return null;
        }
        var row = mapper.task(task.requestId(), VisionTasks.KIND);
        if (row == null || row.exhausted()) {
            return null;
        }
        int epoch = mapper.claims(VisionTasks.KIND, task.id(), 1);
        String filename = task.id() + "-1-" + epoch + ".json";
        byte[] bytes = task.input().getBytes(StandardCharsets.UTF_8);
        try {
            publish(exchange.resolve("visionRequest").resolve(filename), bytes);
        } catch (IOException failed) {
            return null;
        }
        Integer version = offer(task.requestId(), VisionTasks.KIND, row.id(), VisionTasks.KIND, task.id(), 1, epoch,
                instance, List.of("CODEX"));
        if (version == null) {
            return null;
        }
        Instant now = clock.instant();
        String token = HexFormat.of().formatHex(bytes(24));
        claimed.put(token, new Claimed(token, instance, VisionTasks.KIND, null, task.requestId(), VisionTasks.KIND,
                task.id(), 1, epoch, filename, now, now, version));
        return Map.of("token", token, "kind", VisionTasks.KIND, "requestId", task.requestId(),
                "requestFile", filename, "requestSha256", task.sha256());
    }

    private Map<String, Object> openEdit(long taskId, String instance) {
        EditTasks.Task task = edits.read(taskId);
        int epoch = mapper.claims(EDIT, task.id(), task.revision());
        boolean permitted = !real() || transactions.execute(() -> {
            lockRequest(task.requestId());
            return approvals.permitted(task.requestId(), EDIT, null, task.id(), task.revision(), (long) epoch);
        });
        if (!permitted || !modeMatches(task.requestId())
                || !covered(task.requestId(), EDIT, List.of("CLAUDE", "CODEX"))) {
            return null;
        }
        var row = mapper.task(task.requestId(), EDIT);
        if (row == null || row.exhausted()) {
            mapper.pause(task.requestId(), "WORKER_FAILED");
            return null;
        }
        String name = task.id() + "-" + task.revision() + "-" + epoch + ".json";
        byte[] request = task.inputJson().getBytes(StandardCharsets.UTF_8);
        try {
            publish(exchange.resolve(EDIT_REQUESTS).resolve(name), request);
        } catch (IOException e) {
            log.warn("Edit request of request {} could not be published: {}", task.requestId(), e.getMessage());
            return null;
        }
        Integer approvalVersion = offer(task.requestId(), EDIT, row.id(), EDIT, task.id(), task.revision(), epoch,
                instance, List.of("CLAUDE", "CODEX"));
        if (approvalVersion == null) {
            return null;
        }
        Instant now = clock.instant();
        String token = HexFormat.of().formatHex(bytes(24));
        var claim = new Claimed(token, instance, EDIT, null, task.requestId(), EDIT, task.id(), task.revision(),
                epoch, name, now, now, approvalVersion);
        claimed.put(token, claim);
        return editOffer(claim, request, edits.feedback(task.id()));
    }

    /** @param feedback why the previous revision of the same input was rejected, or null; Claude reads it as data */
    private static Map<String, Object> editOffer(Claimed claim, byte[] request, String feedback) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("token", claim.token());
        out.put("kind", EDIT);
        out.put("requestId", claim.requestId());
        out.put("stage", EDIT);
        out.put("requestFile", claim.name());
        out.put("requestSha256", LocalWorkerProtocol.sha256(request));
        if (feedback != null) {
            out.put("feedback", feedback);
        }
        return out;
    }

    private Map<String, Object> open(long requestId, String instance) {
        String holder = "local-worker-" + instance;
        java.util.Optional<WorkerPorts.Session> opened;
        try {
            opened = real() ? executor.openWorker(requestId, holder, stage ->
                    approvals.permitted(requestId, stage.name(), null, null, null, null)
                    && (!FILE_STAGES.contains(stage) || slotsCovered(requestId, STAGE, List.of("CLAUDE", "CODEX"))))
                    : sessions.open(requestId, holder);
        } catch (WorkerInstructions.StrategyChanged unavailable) {
            mapper.pause(requestId, "INSTRUCTIONS_UNAVAILABLE");
            return null;
        }
        if (opened.isEmpty()) {
            return null;
        }
        WorkerPorts.Session session = opened.get();
        boolean keep = false;
        try {
            if (session.stage() == ProductionStage.SELECT) {
                var status = evidence == null ? null : evidence.status(requestId);
                boolean selected;
                if (status == null || status.state() == ResearchEvidence.State.NOT_REQUIRED) {
                    selected = real() ? executor.selectWorker(session.owner(),
                            () -> approvals.permitted(requestId, "SELECT", null, null, null, null))
                            : selection.select(session.owner());
                } else {
                    switch (status.state()) {
                        case PENDING -> {
                            if (collector == null) {
                                mapper.pause(requestId, "EVIDENCE_COLLECTION_OFF");
                            } else {
                                collector.submit(requestId); // off this thread; SELECT is retried afterwards
                            }
                            return null;
                        }
                        case UNAVAILABLE -> {
                            mapper.pause(requestId, "EVIDENCE_UNAVAILABLE");
                            return null;
                        }
                        default -> { }
                    }
                    var result = real() ? executor.selectWorker(session.owner(),
                            () -> approvals.permitted(requestId, "SELECT", null, null, null, null),
                            status.ready()::contains)
                            : executor.selectWorker(session.owner(), status.ready()::contains);
                    if (result == com.aistudio.production.execution.ProductionExecutor.WorkerSelect.EVIDENCE_MISSING) {
                        mapper.pause(requestId, "EVIDENCE_UNAVAILABLE");
                        return null;
                    }
                    selected = result == com.aistudio.production.execution.ProductionExecutor.WorkerSelect.SELECTED;
                }
                if (!selected) {
                    return null;
                }
                throw new Repeat();
            }
            if (!FILE_STAGES.contains(session.stage())) {
                return null;
            }
            var task = mapper.task(requestId, session.stage().name());
            if (task == null || task.exhausted()) {
                mapper.pause(requestId, "WORKER_FAILED");
                return null;
            }
            if (!covered(requestId, STAGE, List.of("CLAUDE", "CODEX"))) {
                return null; // no AI can run a slot now: the request waits and continues once one is restored
            }
            Prepared prepared;
            try {
                var retry = real() ? approvals.retryContract(requestId, session.owner().stepId(), mapper.stageAttempt(requestId, session.owner().stepId())) : null;
                prepared = retry == null ? flow.prepare(session) : flow.prepareRetry(session, retry);
            } catch (WorkerInstructions.StrategyChanged unavailable) {
                mapper.pause(requestId, "INSTRUCTIONS_UNAVAILABLE");
                return null;
            }
            Outcome already = real() ? null : flow.adoptPublished(prepared);
            if (already != null) {
                log.info("Local Worker found the published result of request {} {} and applied it: {}", requestId,
                        session.stage(), already.status());
                return null;
            }
            var id = prepared.identity();
            Integer approvalVersion = offer(requestId, session.stage().name(), task.id(), STAGE, id.jobId(),
                    id.attempt(), id.epoch(), instance, List.of("CLAUDE", "CODEX"));
            if (approvalVersion == null) {
                return null;
            }
            byte[] request = files.read(WorkerPorts.Kind.REQUEST, id).getBytes(StandardCharsets.UTF_8);
            String token = HexFormat.of().formatHex(bytes(24));
            Instant now = clock.instant();
            claimed.put(token, new Claimed(token, instance, STAGE, prepared, requestId, session.stage().name(),
                    id.jobId(), id.attempt(), id.epoch(), prepared.name(), now, now, approvalVersion));
            keep = true;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("token", token);
            out.put("kind", STAGE);
            out.put("requestId", requestId);
            out.put("stage", session.stage().name());
            out.put("requestFile", prepared.name());
            out.put("requestSha256", LocalWorkerProtocol.sha256(request));
            return out;
        } catch (IOException e) {
            log.warn("Local Worker request {} file exchange failed: {}", requestId, e.getMessage());
            return null;
        } finally {
            if (!keep) {
                sessions.close(session);
            }
        }
    }

    private boolean real() {
        return "REAL".equals(mode);
    }

    private boolean modeMatches(long requestId) {
        var grant = mapper.read(requestId);
        return grant != null && mode.equals(grant.mode());
    }

    private Integer offer(long requestId, String task, long taskId, String kind, long job, int attempt, long epoch,
            String instance, List<String> roles) {
        return transactions.execute(() -> {
            lockRequest(requestId);
            if (!modeMatches(requestId) || (real() && !approvals.permitted(requestId, task, null, job, attempt, epoch))
                    || !slotsCovered(requestId, kind, roles)) {
                return null;
            }
            Integer version = real() ? approvals.scope(requestId).version() : null;
            for (String role : roles) {
                mapper.authorize(requestId, taskId, kind, job, attempt, epoch, role, instance, version);
            }
            return real() ? version : 0;
        });
    }

    private boolean covered(long requestId, String kind, List<String> slots) {
        if (engines == null) {
            return true;
        }
        if (!real()) {
            return slotsCovered(requestId, kind, slots);
        }
        return transactions.execute(() -> {
            lockRequest(requestId);
            return slotsCovered(requestId, kind, slots);
        });
    }

    private byte[] bytes(int length) {
        byte[] out = new byte[length];
        random.nextBytes(out);
        return out;
    }

    /** The server's permission for a role to start, re-checked right before the child is created. */
    synchronized boolean begin(String instance, String token, String role) {
        return start(instance, token, role) != null;
    }

    /**
     * The server's permission for a slot to start, re-checked right before the child is created, and the AI it runs on.
     * The AI is chosen here, at the slot's start, and recorded once with it; null when the slot may not start.
     */
    synchronized String start(String instance, String token, String role) {
        Claimed c = owned(instance, token);
        if (c == null || !c.roles().contains(role)) {
            return null;
        }
        return transactions.execute(() -> {
            lockRequest(c.requestId());
            boolean allowed = runnableLocked(c)
                    && (!"CODEX".equals(role) || VisionTasks.KIND.equals(c.kind()) || "EXITED_OK".equals(state(c, "CLAUDE")));
            String engine = allowed ? engineFor(c.requestId(), c.kind(), role) : null;
            allowed = allowed && engine != null;
            if (real()) {
                Integer issued = mapper.approvalVersion(c.kind(), c.jobId(), c.attempt(), c.epoch(), role);
                allowed = allowed && java.util.Objects.equals(c.approvalVersion(), issued)
                        && "AUTHORIZED".equals(state(c, role))
                        && approvals.bindSingle(c.requestId(), issued, c.jobId(), c.attempt(), c.epoch());
            }
            allowed = allowed && mapper.start(c.kind(), c.jobId(), c.attempt(), c.epoch(), role, engine) == 1;
            if (real()) {
                approvals.auditRun(c.requestId(), c.task(), role, allowed ? engine : null, allowed);
            }
            return allowed ? engine : null;
        });
    }

    synchronized void ended(String instance, String token, String role, String exit) {
        Claimed c = owned(instance, token);
        if (c == null || !c.roles().contains(role)) {
            return;
        }
        if ("UNCONFIRMED".equals(exit)) {
            // the Worker could not prove the child ended: never run again on its own (design 4-4)
            expire(c);
            return;
        }
        if ("USAGE_LIMIT".equals(exit)) {
            usageLimited(c, role);
            return;
        }
        String exitClass = switch (exit) {
            case "OK", "FAILED", "TIMEOUT", "START_FAILED", "OUTPUT_LIMIT" -> exit;
            case "CANCELLED" -> "FAILED";
            default -> throw new IllegalArgumentException("exit");
        };
        String result = transactions.execute(() -> {
            lockRequest(c.requestId());
            if (move(c, role, "STARTING", "EXITED", exitClass) != 1 || "OK".equals(exitClass)) {
                return null;
            }
            if (real() && (scoredScenes(c) || EDIT.equals(c.kind()) && scored(c)) && runnableLocked(c)) {
                if (scoredScenes(c) && selectSavedScenes(c)) {
                    return "ADOPTED";
                }
                if (real() && EDIT.equals(c.kind()) && scored(c)) {
                    String selected = selectEditLocked(c, edits.read(c.jobId()), null, null, Map.of());
                    if (selected != null) {
                        return selected;
                    }
                }
            }
            boolean paused = countFailure(c);
            if (real() && !paused && STAGE.equals(c.kind()) && "FAILED".equals(exit)) {
                approvals.recordContractRetry(c.requestId(), c.prepared().session().owner().stepId(),
                        c.jobId(), c.attempt(), c.epoch());
            }
            return "REJECTED";
        });
        if (result != null) {
            finishPlanningSubmission(c, result);
        }
    }

    /**
     * The CLI ran and returned its documented usage-limit message instead of an answer: no content came back, so this is
     * not a failure of the task. The AI is marked unavailable, the exchange ends, and the next exchange starts on an AI
     * that is available (V28). Nothing that was adopted or paid for is touched.
     */
    private void usageLimited(Claimed c, String role) {
        boolean limited = transactions.execute(() -> {
            lockRequest(c.requestId());
            String engine = mapper.engine(c.kind(), c.jobId(), c.attempt(), c.epoch(), role);
            if (move(c, role, "STARTING", "EXITED", "USAGE_LIMIT") != 1) {
                return false;
            }
            mark(c, "AUTHORIZED", "CANCELLED");
            for (String other : c.roles()) {
                if (!other.equals(role)) {
                    // an author output that will not be reviewed is never adopted; it is not an unconfirmed adoption
                    move(c, other, "EXITED", "SUPERSEDED", null);
                }
            }
            if (engines != null && engine != null) {
                engines.usageLimited(engine, c.requestId());
            }
            return true;
        });
        if (limited) {
            release(c);
            log.warn("Local Worker run of request {} {} hit a documented usage limit", c.requestId(), c.task());
        }
    }

    /** The Worker says its files are published; the backend reads them itself and adopts them once. */
    synchronized String submitted(String instance, String token) {
        Claimed c = owned(instance, token);
        if (c == null) {
            return token.equals(lastAdoptedEdit.get(instance)) ? "ADOPTED" : "UNKNOWN";
        }
        for (String role : c.roles()) {
            if (!"EXITED_OK".equals(state(c, role))) {
                return "RESULT_INVALID";
            }
        }
        if (!runnable(c)) {
            mark(c, "EXITED", "SUPERSEDED");
            release(c);
            return "SUPERSEDED";
        }
        if (VisionTasks.KIND.equals(c.kind())) {
            return submittedVision(c);
        }
        return EDIT.equals(c.kind()) ? submittedEdit(c) : submittedStage(c);
    }

    private String submittedVision(Claimed c) {
        try {
            String result = new String(readResult(exchange.resolve("visionResult").resolve(c.name())),
                    StandardCharsets.UTF_8);
            boolean adopted = transactions.execute(() -> {
                guardAdoption(c);
                try {
                    var task = vision.read(c.jobId());
                    String visionKind = json.readTree(task.input()).path("kind").asString();
                    var kind = "IMAGE".equals(visionKind) ? WorkerQualityReview.Kind.IMAGE : WorkerQualityReview.Kind.VIDEO;
                    var assessment = quality(c, kind, result);
                    if (!vision.adopt(task, result)) {
                        return false;
                    }
                    recordQuality(c, assessment, task.sha256());
                } catch (IOException invalid) {
                    return false;
                }
                recordAdopted(c);
                return true;
            });
            if (adopted) {
                lastAdoptedEdit.put(c.instance(), c.token());
                release(c);
                return "ADOPTED";
            }
        } catch (IOException | RuntimeException invalid) {
            log.warn("Operational Vision result could not be adopted for request {}", c.requestId());
        }
        fail(c, Failure.RESULT_INVALID);
        return "RESULT_INVALID";
    }

    private String submittedStage(Claimed c) {
        Outcome outcome;
        if (!real()) {
            outcome = flow.adoptPublished(c.prepared());
        } else if (scoredScenes(c)) {
            try {
                boolean adopted = flow.selectScenes(c.prepared(), () -> guardAdoption(c),
                        (reviewed, eligible) -> chooseScenes(c, reviewed, eligible), () -> approvals.completeSingle(
                                c.requestId(), c.approvalVersion(), c.task()));
                release(c);
                return adopted ? "ADOPTED" : "REVISION_REQUIRED";
            } catch (IOException | IllegalArgumentException | tools.jackson.core.JacksonException invalid) {
                return invalidScenes(c);
            }
        } else {
            outcome = flow.adoptPublished(c.prepared(), () -> guardAdoption(c), () -> recordAdopted(c));
        }
        if (outcome == null) {
            fail(c, Failure.RESULT_INVALID);
            return "RESULT_INVALID";
        }
        if (outcome.status() == Status.REJECTED) {
            mark(c, "EXITED", "REJECTED");
            fail(c, Failure.REJECTED);
            return "REJECTED";
        }
        if (!real()) {
            recordAdopted(c);
        }
        release(c);
        log.info("Local Worker result of request {} {} applied: {}", c.requestId(), c.task(), outcome.status());
        return outcome.status().name();
    }

    /**
     * Claude's edit plan and Codex's review of it: the plan is parsed strictly and validated against the stored input,
     * the review must be a PASS bound to these plan bytes, this revision and input; only then is the plan applied once.
     */
    private String submittedEdit(Claimed c) {
        EditTasks.Task task = edits.read(c.jobId());
        EditPlan plan;
        String planSha256;
        String planJson;
        try {
            byte[] bytes = readResult(exchange.resolve(EDIT_RESULTS).resolve(c.name()));
            planSha256 = LocalWorkerProtocol.sha256(bytes);
            planJson = new String(bytes, StandardCharsets.UTF_8);
            plan = strict.readValue(bytes, EditPlan.class);
        } catch (IOException | RuntimeException invalid) {
            return rejectEdit(c, task, "UNREADABLE_PLAN");
        }
        List<String> errors = EditPlanValidator.validate(EditTasks.input(task, json), task.requestId(), task.revision(),
                plan);
        if (!errors.isEmpty()) {
            return rejectEdit(c, task, String.join("; ", errors));
        }
        EditReview.Envelope review;
        try {
            review = strict.readValue(readResult(exchange.resolve(EDIT_REVIEWS).resolve(c.name())),
                    EditReview.Envelope.class);
        } catch (IOException | RuntimeException invalid) {
            return rejectEdit(c, task, "UNREADABLE_REVIEW");
        }
        List<String> problems = EditReview.problems(review, task, planSha256);
        if (!problems.isEmpty()) {
            return rejectEdit(c, task, "REVIEW_INVALID: " + String.join("; ", problems));
        }
        String reviewPayload = com.aistudio.production.contract.PlanningJson.encode(review.review()).json();
        Map<String, Object> assessment;
        try {
            assessment = quality(c, WorkerQualityReview.Kind.EDIT, reviewPayload);
        } catch (IllegalArgumentException invalid) {
            return rejectEdit(c, task, "QUALITY_EVIDENCE_INVALID");
        }
        if (review.review().verdict() != EditReview.Verdict.PASS) {
            return rejectEdit(c, task, review.review().reason(
                    mapper.engine(c.kind(), c.jobId(), c.attempt(), c.epoch(), "CODEX")));
        }
        if (real() && scored(c)) {
            if (!com.aistudio.production.contract.PlanningJson.matches(
                    planJson, planSha256)) {
                return rejectEdit(c, task, "INVALID_PLAN_ENCODING");
            }
            return selectEdit(c, task, planJson, review, assessment);
        }
        if (!edits.apply(task.id(), plan, () -> {
            if (real()) {
                guardAdoption(c);
            }
        }, () -> {
            recordQuality(c, assessment, planSha256);
            for (String role : c.roles()) {
                if (move(c, role, "EXITED", "PUBLISHED", null) != 1
                        || move(c, role, "PUBLISHED", "ADOPTED", null) != 1) {
                    throw new IllegalStateException("Edit run no longer eligible for adoption");
                }
            }
            if (real()) {
                approvals.completeSingle(c.requestId(), c.approvalVersion(), c.task());
            }
        })) {
            mark(c, "EXITED", "SUPERSEDED");
            release(c);
            return "SUPERSEDED";
        }
        release(c);
        lastAdoptedEdit.put(c.instance(), c.token());
        log.info("Edit plan revision {} of request {} applied after Codex review", task.revision(), task.requestId());
        return "ADOPTED";
    }

    private boolean scoredScenes(Claimed c) {
        return real() && c.prepared() != null && c.prepared().session().stage() == ProductionStage.SCENES && scored(c);
    }

    private PlanningCandidates.Scope candidateScope(Claimed c, long id, String inputHash, String contract) {
        var scope = approvals.scope(c.requestId());
        String policy = com.aistudio.content.command.CanonicalJson.sha256(Map.of(
                "policy", scope.policySha(), "profile", scope.profileSha(), "contract", contract));
        return new PlanningCandidates.Scope(c.requestId(), c.kind(), id, inputHash, policy);
    }

    private static PlanningCandidates.Run candidateRun(Claimed c) {
        return new PlanningCandidates.Run(c.jobId(), c.attempt(), c.epoch());
    }

    private boolean canRetryCandidate(Claimed c) {
        var task = mapper.task(c.requestId(), c.task());
        return approvals.scope(c.requestId()).level() == RealWorkerApprovals.Level.L2
                && task != null && task.failureNo() < task.failureLimit() + task.approvedRetries()
                && (!STAGE.equals(c.kind()) || c.attempt()
                    < com.aistudio.production.execution.ExecutionProperties.MAX_ATTEMPTS);
    }

    private void spendCandidateRetry(Claimed c) {
        var task = mapper.task(c.requestId(), c.task());
        if (mapper.countFailure(task.id(), task.version()) != 1) {
            throw new IllegalStateException("Planning retry allowance changed");
        }
    }

    private void publishCandidate(Claimed c) {
        for (String role : c.roles()) {
            if (move(c, role, "EXITED", "PUBLISHED", null) != 1) {
                throw new IllegalStateException("Planning result is no longer eligible");
            }
        }
    }

    private void selectCandidate(Claimed c, PlanningCandidates candidates, PlanningCandidates.Scope scope,
            PlanningCandidates.Candidate selected) {
        candidates.select(scope, selected, candidateRun(c));
        var run = selected.run();
        for (String role : c.roles()) {
            if (mapper.move(c.kind(), run.job(), run.attempt(), run.epoch(), role, "PUBLISHED", "ADOPTED", null) != 1) {
                throw new IllegalStateException("Selected planning review is no longer available");
            }
        }
    }

    private boolean selectSavedScenes(Claimed c) {
        return flow.selectSavedScenes(c.prepared(), () -> guardAdoption(c), (reviewed, eligible) -> chooseScenes(c, reviewed, eligible),
                () -> approvals.completeSingle(c.requestId(), c.approvalVersion(), c.task()));
    }

    private com.aistudio.production.execution.WorkerStageAdoption.ScenesCandidate chooseScenes(Claimed c,
            com.aistudio.production.contract.WorkerExchange.Review reviewed,
            java.util.function.Predicate<com.aistudio.production.execution.WorkerStageAdoption.ScenesCandidate> eligible) {
        var identity = c.prepared().identity();
        var scope = candidateScope(c, identity.stepId(), identity.inputSha256(), c.prepared().instructionsVersion());
        var candidates = approvals.planningCandidates();
        if (reviewed != null) {
            var assessment = quality(c, WorkerQualityReview.Kind.SCENES, reviewed.payload());
            Integer score = (Integer) assessment.get("score");
            candidates.save(scope, candidateRun(c), reviewed.draftSha256(), reviewed.payload(), reviewed.payload(), score);
            recordQuality(c, assessment, identity.inputSha256());
            publishCandidate(c);
            if (score != null && score < PlanningCandidates.TARGET_SCORE && canRetryCandidate(c)) {
                spendCandidateRetry(c);
                return null;
            }
        } else if (canRetryCandidate(c)) {
            return null;
        }
        var selected = candidates.best(scope, candidate -> eligible.test(scenesCandidate(candidate)));
        if (selected == null) {
            return null;
        }
        if (reviewed == null) {
            mark(c, "AUTHORIZED", "CANCELLED");
            mark(c, "EXITED", "REJECTED");
        }
        selectCandidate(c, candidates, scope, selected);
        return scenesCandidate(selected);
    }

    private static com.aistudio.production.execution.WorkerStageAdoption.ScenesCandidate scenesCandidate(
            PlanningCandidates.Candidate candidate) {
        return new com.aistudio.production.execution.WorkerStageAdoption.ScenesCandidate(candidate.run().job(),
                candidate.authorHash(), candidate.reviewHash(), candidate.body());
    }

    private String invalidScenes(Claimed c) {
        try {
            if (selectSavedScenes(c)) {
                release(c);
                return "ADOPTED";
            }
        } catch (IllegalArgumentException invalid) {
            log.warn("Stored scenes could not be selected for request {}", c.requestId());
        }
        fail(c, Failure.RESULT_INVALID);
        return "RESULT_INVALID";
    }

    private String selectEdit(Claimed c, EditTasks.Task task, String plan, EditReview.Envelope review,
            Map<String, Object> assessment) {
        String status = transactions.execute(() -> {
            guardAdoption(c);
            return selectEditLocked(c, task, plan, review, assessment);
        });
        if (status != null) {
            finishPlanningSubmission(c, status);
        }
        return status;
    }

    private String selectEditLocked(Claimed c, EditTasks.Task task, String plan, EditReview.Envelope review,
            Map<String, Object> assessment) {
        var scope = candidateScope(c, task.id(), task.inputSha256(), "edit-plan-1");
        var candidates = approvals.planningCandidates();
        if (plan != null) {
            Integer score = (Integer) assessment.get("score");
            candidates.save(scope, candidateRun(c), review.planSha256(),
                    com.aistudio.production.contract.PlanningJson.encode(review).json(),
                    plan, score);
            recordQuality(c, assessment, review.planSha256());
            publishCandidate(c);
            if (score != null && score < PlanningCandidates.TARGET_SCORE && canRetryCandidate(c)) {
                spendCandidateRetry(c);
                return "REVISION_REQUIRED";
            }
        }
        var selected = candidates.best(scope);
        if (selected == null) {
            return null;
        }
        if (plan == null && canRetryCandidate(c)) {
            spendCandidateRetry(c);
            mark(c, "AUTHORIZED", "CANCELLED");
            mark(c, "EXITED", "REJECTED");
            return "REVISION_REQUIRED";
        }
        var selectedPlan = strict.readValue(selected.body(), EditPlan.class);
        var selectedReview = strict.readValue(selected.review(), EditReview.Envelope.class);
        if (!com.aistudio.production.contract.PlanningJson.matches(selected.review(), selected.reviewHash())
                || !EditReview.problems(selectedReview, task, selected.authorHash()).isEmpty()
                || selectedReview.review().verdict() != EditReview.Verdict.PASS
                || !com.aistudio.production.contract.PlanningJson.matches(selected.body(), selected.authorHash())
                || !EditPlanValidator.validate(EditTasks.input(task, json), task.requestId(), task.revision(),
                        selectedPlan).isEmpty()) {
            throw new IllegalArgumentException("Stored edit plan is no longer valid");
        }
        if (plan == null) {
            mark(c, "AUTHORIZED", "CANCELLED");
            mark(c, "EXITED", "REJECTED");
        }
        var encoded = new com.aistudio.production.contract.PlanningJson.Encoded(selected.body(), selected.authorHash());
        if (!edits.applyLocked(task.id(), encoded, () -> {
            selectCandidate(c, candidates, scope, selected);
            approvals.completeSingle(c.requestId(), c.approvalVersion(), c.task());
        })) {
            throw new IllegalStateException("Edit revision no longer eligible for selection");
        }
        return "ADOPTED";
    }

    private void finishPlanningSubmission(Claimed c, String status) {
        release(c);
        if (EDIT.equals(c.kind()) && "ADOPTED".equals(status)) {
            lastAdoptedEdit.put(c.instance(), c.token());
        }
    }

    private boolean scored(Claimed c) {
        return approvals.scoredRequest(c.requestId()) || c.prepared() != null
                && com.aistudio.production.content.ExpertPrompts.scoredV8(c.prepared().instructionsVersion());
    }

    private Map<String, Object> quality(Claimed c, WorkerQualityReview.Kind kind, String result) {
        if (!real() || !scored(c)) {
            return Map.of();
        }
        try {
            var file = exchange.resolve("workerQuality").resolve(c.kind() + "-" + c.name());
            var evidence = strict.readTree(readResult(file));
            String hash = com.aistudio.content.command.CanonicalJson.sha256Hex(result);
            if (evidence.size() != 2 || !hash.equals(evidence.path("resultSha256").asString())) {
                throw new IllegalArgumentException("Quality assessment does not match the result");
            }
            var wrapper = strict.createObjectNode();
            wrapper.set("result", strict.readTree(result));
            wrapper.set("quality", evidence.path("assessment"));
            var scored = WorkerQualityReview.read(kind, wrapper.toString());
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("kind", kind.name());
            detail.put("resultSha256", hash);
            detail.put("assessment", strict.readTree(scored.assessment()));
            detail.put("score", scored.score());
            return detail;
        } catch (IOException invalid) {
            throw new IllegalArgumentException("Unable to read quality assessment", invalid);
        }
    }

    private void recordQuality(Claimed c, Map<String, Object> detail, String subjectSha256) {
        if (!detail.isEmpty()) {
            detail.put("job", c.jobId());
            detail.put("attempt", c.attempt());
            detail.put("epoch", c.epoch());
            detail.put("subjectSha256", subjectSha256);
            approvals.recordQuality(c.requestId(), detail);
        }
    }

    private static byte[] readResult(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_FILE) {
            throw new IOException("Result file is missing");
        }
        return Files.readAllBytes(file);
    }

    private String rejectEdit(Claimed c, EditTasks.Task task, String reason) {
        if (real() && scored(c) && runnable(c)) {
            String selected = selectEdit(c, task, null, null, Map.of());
            if (selected != null) {
                return selected;
            }
        }
        transactions.run(() -> {
            lockRequest(c.requestId());
            edits.reject(task.id(), reason);
            if (!countFailure(c)) {
                edits.reissueLocked(c.requestId(), task.id());
            }
        });
        release(c);
        log.warn("Edit plan revision {} of request {} rejected: {}", task.revision(), task.requestId(), reason);
        return "REJECTED";
    }

    /** Keeps a claimed exchange alive; true tells the Worker to stop its child. */
    synchronized boolean renew(String instance, String token) {
        Claimed c = owned(instance, token);
        if (c == null) {
            return true;
        }
        if (!runnable(c)) {
            return true;
        }
        claimed.put(token, c.renew(clock.instant()));
        return false;
    }

    /** The Worker could not use the request file or produce envelopes; nothing ran or nothing usable came back. */
    synchronized void defer(String instance, String token, String reason) {
        Claimed c = owned(instance, token);
        if (c == null) {
            return;
        }
        if (c.roles().stream().anyMatch(role -> "STARTING".equals(state(c, role)))) {
            expire(c);
            return;
        }
        switch (reason) {
            case "REQUEST_FILE_MISMATCH", "REQUEST_FILE_NAME" -> {
                mark(c, "AUTHORIZED", "CANCELLED");
                mapper.pause(c.requestId(), "WORKER_FILE_MISMATCH");
                release(c);
            }
            case "REQUEST_FILE_MISSING" -> {
                mark(c, "AUTHORIZED", "CANCELLED");
                release(c);
            }
            case "RESULT_INVALID" -> {
                if (EDIT.equals(c.kind())) {
                    rejectEdit(c, edits.read(c.jobId()), "RESULT_INVALID");
                } else if (scoredScenes(c) && runnable(c)) {
                    invalidScenes(c);
                } else {
                    fail(c, Failure.RESULT_INVALID);
                }
            }
            default -> throw new IllegalArgumentException("reason");
        }
    }

    /** A Worker that stopped renewing loses its exchange; runs it may have started are not confirmed ended. */
    synchronized void expireQuiet() {
        Instant limit = clock.instant().minus(quiet);
        for (Claimed c : List.copyOf(claimed.values())) {
            if (!c.renewed().isAfter(limit)) {
                expire(c);
            }
        }
    }

    /** Every exchange of an earlier Worker instance ends when a new instance starts. */
    synchronized void forgetInstance(String instance) {
        lastAdoptedEdit.remove(instance);
        for (Claimed c : List.copyOf(claimed.values())) {
            if (!c.instance().equals(instance)) {
                expire(c);
            }
        }
    }

    private void expire(Claimed c) {
        boolean started = transactions.execute(() -> {
            lockRequest(c.requestId());
            mark(c, "AUTHORIZED", "CANCELLED");
            boolean uncertain = false;
            for (String role : c.roles()) {
                uncertain |= move(c, role, "STARTING", "UNCONFIRMED", null) > 0;
            }
            if (EDIT.equals(c.kind()) && runnableLocked(c) && "EXITED_OK".equals(state(c, "CLAUDE"))) {
                // A child ran and exited, but its result was not confirmed adopted.
                // Retain the evidence and require a person before another execution.
                uncertain = true;
            }
            if (VisionTasks.KIND.equals(c.kind()) && "EXITED_OK".equals(state(c, "CODEX"))) {
                uncertain = true;
            }
            if (uncertain) {
                mapper.pause(c.requestId(), "WORKER_UNCONFIRMED");
            }
            return uncertain;
        });
        release(c);
        log.warn("Local Worker exchange of request {} {} expired{}", c.requestId(), c.task(),
                started ? "; execution or result adoption could not be confirmed" : "");
    }

    private Claimed owned(String instance, String token) {
        Claimed c = claimed.get(token);
        if (c == null || !c.instance().equals(instance)) {
            return null;
        }
        if (!c.renewed().plus(quiet).isAfter(clock.instant())) {
            expire(c);
            return null;
        }
        return c;
    }

    private boolean runnable(Claimed c) {
        if (!real()) {
            return runnableLocked(c);
        }
        return transactions.execute(() -> {
            lockRequest(c.requestId());
            return runnableLocked(c);
        });
    }

    private void guardAdoption(Claimed c) {
        lockRequest(c.requestId());
        if (!runnableLocked(c)) {
            throw new IllegalStateException("The Worker execution approval is no longer valid");
        }
    }

    private void recordAdopted(Claimed c) {
        if (real()) {
            for (String role : c.roles()) {
                if (move(c, role, "EXITED", "PUBLISHED", null) != 1
                        || move(c, role, "PUBLISHED", "ADOPTED", null) != 1) {
                    throw new IllegalStateException("The Worker execution is no longer eligible for adoption");
                }
            }
            approvals.completeSingle(c.requestId(), c.approvalVersion(), c.task());
        } else {
            mark(c, "EXITED", "PUBLISHED");
            mark(c, "PUBLISHED", "ADOPTED");
        }
    }

    private boolean runnableLocked(Claimed c) {
        var grant = mapper.read(c.requestId());
        if (grant == null || !mode.equals(grant.mode()) || !"ACTIVE".equals(grant.state())
                || (real() && !approvals.permitted(c.requestId(), c.task(), c.approvalVersion(),
                        c.jobId(), c.attempt(), c.epoch()))) {
            return false;
        }
        if (EDIT.equals(c.kind())) {
            var current = edits.current(c.requestId());
            return current != null && current.id() == c.jobId() && "ISSUED".equals(current.state())
                    && mapper.editWaiting(c.requestId());
        }
        if (VisionTasks.KIND.equals(c.kind())) {
            return vision != null && vision.pending(c.jobId());
        }
        var owner = c.prepared().session().owner();
        return mapper.leaseHeld(owner.requestId(), owner.leaseOwner(), owner.leaseEpoch()) == 1;
    }

    /**
     * A confirmed failure counts once; past the frozen limit and the runs a person allowed, the request waits for a
     * person. @return true when the request was paused
     */
    private boolean fail(Claimed c, Failure failure) {
        boolean paused = transactions.execute(() -> {
            lockRequest(c.requestId());
            return countFailure(c);
        });
        release(c);
        log.warn("Local Worker exchange of request {} {} failed: {}", c.requestId(), c.task(), failure);
        return paused;
    }

    private void lockRequest(long requestId) {
        control.shared();
        mapper.lockRequest(requestId);
        mapper.lock(requestId);
    }

    private boolean countFailure(Claimed c) {
        mark(c, "AUTHORIZED", "CANCELLED");
        mark(c, "EXITED", "REJECTED");
        boolean paused = false;
        var task = mapper.task(c.requestId(), c.task());
        if (task != null && mapper.countFailure(task.id(), task.version()) == 1
                && task.failureNo() + 1 > task.failureLimit() + task.approvedRetries()) {
            paused = mapper.pause(c.requestId(), "WORKER_FAILED") == 1;
        }
        return paused;
    }

    private int move(Claimed c, String role, String from, String to, String exit) {
        return mapper.move(c.kind(), c.jobId(), c.attempt(), c.epoch(), role, from, to, exit);
    }

    private String state(Claimed c, String role) {
        return mapper.runState(c.kind(), c.jobId(), c.attempt(), c.epoch(), role);
    }

    private void mark(Claimed c, String from, String to) {
        for (String role : c.roles()) {
            move(c, role, from, to, null);
        }
    }

    private void release(Claimed c) {
        if (claimed.remove(c.token()) != null && STAGE.equals(c.kind())) {
            sessions.close(c.prepared().session());
        }
    }

    synchronized int open() {
        return claimed.size();
    }

    /** Ends every exchange this backend holds, as on shutdown. */
    synchronized void closeAll() {
        for (Claimed c : List.copyOf(claimed.values())) {
            expire(c);
        }
    }

    /** Atomic no-replace publication of a server file; the same bytes may be published again. */
    static void publish(Path target, byte[] bytes) throws IOException {
        Files.createDirectories(target.getParent());
        Path stage = Files.createTempFile(target.getParent(), ".edit-", ".tmp");
        try {
            try (FileChannel file = FileChannel.open(stage, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    file.write(buffer);
                }
                file.force(true);
            }
            try {
                Files.createLink(target, stage);
            } catch (FileAlreadyExistsException e) {
                if (!Arrays.equals(bytes, Files.readAllBytes(target))) {
                    throw new IOException("Conflicting edit request", e);
                }
            }
        } finally {
            Files.deleteIfExists(stage);
        }
    }
}
