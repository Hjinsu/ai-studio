package com.aistudio.production.localworker;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.aistudio.localworker.LocalWorkerProtocol;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.worker.UserWorkerFlow;
import com.aistudio.production.worker.UserWorkerFlow.Outcome;
import com.aistudio.production.worker.UserWorkerFlow.Prepared;
import com.aistudio.production.worker.UserWorkerFlow.Status;
import com.aistudio.production.worker.WorkerInstructions;
import com.aistudio.production.worker.WorkerPorts;

/**
 * The backend side of the local Worker (V2-05C design 4-2, 4-4). It decides everything that matters: which request
 * runs, under which lease, whether a role may start, and whether a returned result is adopted. Results are read from
 * the exchange folder by the backend itself and adopted once by the existing exchange rules; the Worker's word is
 * never evidence. A claimed exchange whose Worker goes quiet loses its lease here; a run whose end was not confirmed
 * pauses the request for a person instead of running again.
 */
public class LocalWorkerHub {
    /** Why a claimed exchange ended without an adopted result. */
    enum Failure { FAILED, REJECTED, RESULT_INVALID, WORKER_LOST }

    record Claimed(String token, String instance, Prepared prepared, long taskId, Instant created, Instant renewed) {
        Claimed renew(Instant now) {
            return new Claimed(token, instance, prepared, taskId, created, now);
        }
    }

    static final Set<ProductionStage> FILE_STAGES = Set.of(ProductionStage.DISCOVER, ProductionStage.RESEARCH,
            ProductionStage.SCRIPT, ProductionStage.SCENES);
    private static final Logger log = LoggerFactory.getLogger(LocalWorkerHub.class);

    private final LocalWorkerMapper mapper;
    private final WorkerPorts.Sessions sessions;
    private final WorkerPorts.Files files;
    private final UserWorkerFlow flow;
    private final UserWorkerFlow.Selection selection;
    private final int failureLimit;
    private final Duration quiet;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Claimed> claimed = new LinkedHashMap<>();

    LocalWorkerHub(LocalWorkerMapper mapper, WorkerPorts.Sessions sessions, WorkerPorts.Files files,
            UserWorkerFlow flow, UserWorkerFlow.Selection selection, int failureLimit, Duration quiet, Clock clock) {
        if (failureLimit < 0 || failureLimit > 3) {
            throw new IllegalArgumentException("The local Worker failure limit must be 0 to 3");
        }
        this.mapper = mapper;
        this.sessions = sessions;
        this.files = files;
        this.flow = flow;
        this.selection = selection;
        this.failureLimit = failureLimit;
        this.quiet = quiet;
        this.clock = clock;
    }

    /**
     * Before the first Worker of this backend starts: runs that never began are cancelled; a run that may still have
     * been running cannot be proven ended, so it is marked unconfirmed and its request waits for a person.
     */
    synchronized void recoverOnStart() {
        mapper.cancelAuthorized();
        for (long request : mapper.unconfirmedRequests()) {
            mapper.unconfirm(request);
            mapper.pause(request, "WORKER_UNCONFIRMED");
            log.warn("Local Worker run of request {} could not be confirmed ended; the request waits for a person",
                    request);
        }
    }

    /** One exchange for this Worker instance, or null when nothing can run now. */
    synchronized Map<String, Object> claim(String instance) {
        expireQuiet();
        if (claimed.values().stream().anyMatch(c -> c.instance().equals(instance))) {
            return null; // one exchange at a time per Worker
        }
        mapper.completeEnded();
        for (long requestId : mapper.candidates()) {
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
        return null;
    }

    private static final class Repeat extends RuntimeException {
        Repeat() {
            super(null, null, false, false);
        }
    }

    private Map<String, Object> open(long requestId, String instance) {
        String holder = "local-worker-" + instance;
        java.util.Optional<WorkerPorts.Session> opened;
        try {
            opened = sessions.open(requestId, holder);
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
                if (!selection.select(session.owner())) {
                    mapper.pause(requestId, "WORKER_SELECT_INCOMPLETE");
                    return null;
                }
                throw new Repeat();
            }
            if (!FILE_STAGES.contains(session.stage())) {
                return null;
            }
            String taskName = session.stage().name();
            var task = mapper.task(requestId, taskName);
            if (task == null || task.failureNo() > task.failureLimit()) {
                mapper.pause(requestId, "WORKER_FAILED");
                return null;
            }
            Prepared prepared;
            try {
                prepared = flow.prepare(session);
            } catch (WorkerInstructions.StrategyChanged unavailable) {
                mapper.pause(requestId, "INSTRUCTIONS_UNAVAILABLE");
                return null;
            }
            Outcome already = flow.adoptPublished(prepared);
            if (already != null) {
                log.info("Local Worker found the published result of request {} {} and applied it: {}", requestId,
                        session.stage(), already.status());
                return null;
            }
            var id = prepared.identity();
            for (String role : List.of("CLAUDE", "CODEX")) {
                mapper.authorize(requestId, task.id(), id.jobId(), id.attempt(), id.epoch(), role, instance);
            }
            byte[] request = files.read(WorkerPorts.Kind.REQUEST, id).getBytes(StandardCharsets.UTF_8);
            String token = HexFormat.of().formatHex(bytes(24));
            Instant now = clock.instant();
            claimed.put(token, new Claimed(token, instance, prepared, task.id(), now, now));
            keep = true;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("token", token);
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

    private byte[] bytes(int length) {
        byte[] out = new byte[length];
        random.nextBytes(out);
        return out;
    }

    /** The server's permission for a role to start, re-checked right before the child is created. */
    synchronized boolean begin(String instance, String token, String role) {
        Claimed c = owned(instance, token);
        if (c == null || !runnable(c)) {
            return false;
        }
        var id = c.prepared().identity();
        if ("CODEX".equals(role) && !"EXITED".equals(mapper.runState(id.jobId(), id.attempt(), id.epoch(), "CLAUDE"))) {
            return false;
        }
        return mapper.move(id.jobId(), id.attempt(), id.epoch(), role, "AUTHORIZED", "STARTING", null) == 1;
    }

    synchronized void ended(String instance, String token, String role, String exit) {
        Claimed c = owned(instance, token);
        if (c == null) {
            return;
        }
        var id = c.prepared().identity();
        String exitClass = switch (exit) {
            case "OK", "FAILED", "TIMEOUT", "START_FAILED", "OUTPUT_LIMIT" -> exit;
            case "CANCELLED" -> "FAILED";
            default -> throw new IllegalArgumentException("exit");
        };
        mapper.move(id.jobId(), id.attempt(), id.epoch(), role, "STARTING", "EXITED", exitClass);
        if (!"OK".equals(exitClass)) {
            fail(c, Failure.FAILED);
        }
    }

    /** The Worker says both files are published; the backend reads them itself and adopts them once. */
    synchronized String submitted(String instance, String token) {
        Claimed c = owned(instance, token);
        if (c == null) {
            return "UNKNOWN";
        }
        var id = c.prepared().identity();
        for (String role : List.of("CLAUDE", "CODEX")) {
            if (!"EXITED".equals(mapper.runState(id.jobId(), id.attempt(), id.epoch(), role))) {
                fail(c, Failure.RESULT_INVALID);
                return "RESULT_INVALID";
            }
        }
        if (!runnable(c)) {
            mark(c, "EXITED", "SUPERSEDED");
            release(c);
            return "SUPERSEDED";
        }
        Outcome outcome = flow.adoptPublished(c.prepared());
        if (outcome == null) {
            fail(c, Failure.RESULT_INVALID);
            return "RESULT_INVALID";
        }
        if (outcome.status() == Status.REJECTED) {
            mark(c, "EXITED", "REJECTED");
            fail(c, Failure.REJECTED);
            return "REJECTED";
        }
        mark(c, "EXITED", "PUBLISHED");
        mark(c, "PUBLISHED", "ADOPTED");
        release(c);
        log.info("Local Worker result of request {} {} applied: {}", id.requestId(), id.stage(), outcome.status());
        return outcome.status().name();
    }

    /** Keeps a claimed exchange alive; true tells the Worker to stop its child. */
    synchronized boolean renew(String instance, String token) {
        Claimed c = owned(instance, token);
        if (c == null) {
            return true;
        }
        claimed.put(token, c.renew(clock.instant()));
        return !runnable(c);
    }

    /** The Worker could not use the request file or produce envelopes; nothing ran or nothing usable came back. */
    synchronized void defer(String instance, String token, String reason) {
        Claimed c = owned(instance, token);
        if (c == null) {
            return;
        }
        switch (reason) {
            case "REQUEST_FILE_MISMATCH", "REQUEST_FILE_NAME" -> {
                mark(c, "AUTHORIZED", "CANCELLED");
                mapper.pause(c.prepared().identity().requestId(), "WORKER_FILE_MISMATCH");
                release(c);
            }
            case "REQUEST_FILE_MISSING" -> {
                mark(c, "AUTHORIZED", "CANCELLED");
                release(c);
            }
            case "RESULT_INVALID" -> fail(c, Failure.RESULT_INVALID);
            default -> throw new IllegalArgumentException("reason");
        }
    }

    /** A Worker that stopped renewing loses its exchange; runs it may have started are not confirmed ended. */
    synchronized void expireQuiet() {
        Instant limit = clock.instant().minus(quiet);
        for (Claimed c : List.copyOf(claimed.values())) {
            if (c.renewed().isBefore(limit)) {
                expire(c);
            }
        }
    }

    /** Every exchange of an earlier Worker instance ends when a new instance starts. */
    synchronized void forgetInstance(String instance) {
        for (Claimed c : List.copyOf(claimed.values())) {
            if (!c.instance().equals(instance)) {
                expire(c);
            }
        }
    }

    private void expire(Claimed c) {
        var id = c.prepared().identity();
        mark(c, "AUTHORIZED", "CANCELLED");
        boolean started = mapper.move(id.jobId(), id.attempt(), id.epoch(), "CLAUDE", "STARTING", "UNCONFIRMED", null)
                + mapper.move(id.jobId(), id.attempt(), id.epoch(), "CODEX", "STARTING", "UNCONFIRMED", null) > 0;
        if (started) {
            mapper.pause(id.requestId(), "WORKER_UNCONFIRMED");
        }
        release(c);
        log.warn("Local Worker exchange of request {} {} expired{}", id.requestId(), id.stage(),
                started ? "; a run was not confirmed ended" : "");
    }

    private Claimed owned(String instance, String token) {
        Claimed c = claimed.get(token);
        return c == null || !c.instance().equals(instance) ? null : c;
    }

    private boolean runnable(Claimed c) {
        var owner = c.prepared().session().owner();
        var grant = mapper.read(owner.requestId());
        return grant != null && "ACTIVE".equals(grant.state())
                && mapper.leaseHeld(owner.requestId(), owner.leaseOwner(), owner.leaseEpoch()) == 1;
    }

    /** A confirmed failure counts once; past the frozen limit the request waits for a person. */
    private void fail(Claimed c, Failure failure) {
        var id = c.prepared().identity();
        mark(c, "AUTHORIZED", "CANCELLED");
        mark(c, "EXITED", "REJECTED");
        var task = mapper.task(id.requestId(), id.stage().name());
        if (task != null && mapper.countFailure(task.id(), task.version()) == 1
                && task.failureNo() + 1 > task.failureLimit()) {
            mapper.pause(id.requestId(), "WORKER_FAILED");
        }
        release(c);
        log.warn("Local Worker exchange of request {} {} failed: {}", id.requestId(), id.stage(), failure);
    }

    private void mark(Claimed c, String from, String to) {
        var id = c.prepared().identity();
        for (String role : List.of("CLAUDE", "CODEX")) {
            mapper.move(id.jobId(), id.attempt(), id.epoch(), role, from, to, null);
        }
    }

    private void release(Claimed c) {
        if (claimed.remove(c.token()) != null) {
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
}
