package com.aistudio.production.localworker;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.aistudio.audit.AuditService;
import com.aistudio.production.edit.EditTasks;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.db.LockRetryingTransactions;

/**
 * What the local Worker is doing for a request, and the person's resume of a paused automation (V2-05C design 4-4,
 * 4-7). A resume never lowers a counter: a task past its limit gets exactly one more run per resume, a run whose end
 * was not confirmed needs the person to confirm it ended, and a request with an exchange in progress cannot be resumed.
 */
@Service
public class LocalWorkerAutomation {
    public record TaskView(String task, int failureNo, int failureLimit, int approvedRetries, boolean exhausted) {}

    /** @param role the slot (CLAUDE authors, CODEX reviews); @param engine the AI that ran it, null before it started */
    public record RunView(String kind, long jobId, int attempt, String role, String state, String exitClass,
            Instant updatedAt, String engine) {}

    public record EditView(int revision, String state) {}

    /**
     * {@code state} is NONE when the request is not carried by the local Worker. {@code blockedReason} says why a
     * paused request cannot be resumed now; {@code confirmationRequired} asks the person to confirm an earlier run ended.
     */
    public record View(String state, String reason, int version, String mode, boolean workerEnabled, boolean busy,
            List<TaskView> tasks, List<RunView> runs, EditView edit, boolean resumable, String blockedReason,
            boolean confirmationRequired, String engineMode) {}

    static final List<String> CONFIRM = List.of("WORKER_UNCONFIRMED", "WORKER_FILE_MISMATCH");
    static final List<String> RESUMABLE = List.of("WORKER_FAILED", "WORKER_UNCONFIRMED", "WORKER_FILE_MISMATCH");

    private final LocalWorkerMapper mapper;
    private final JdbcTemplate jdbc;
    private final ObjectProvider<LocalWorkerHub> hub;
    private final EditTasks edits;
    private final AuditService audit;
    private final LockRetryingTransactions transactions;

    LocalWorkerAutomation(LocalWorkerMapper mapper, JdbcTemplate jdbc, ObjectProvider<LocalWorkerHub> hub, EditTasks edits,
            AuditService audit, LockRetryingTransactions transactions) {
        this.mapper = mapper;
        this.jdbc = jdbc;
        this.hub = hub;
        this.edits = edits;
        this.audit = audit;
        this.transactions = transactions;
    }

    public View view(long requestId, long actor) {
        requireOwner(requestId, actor, false);
        return build(requestId);
    }

    /**
     * Resumes a paused automation. {@code version} is the grant version the person saw; another change in between is a
     * conflict. {@code confirmEnded} is the person's statement that an earlier run is not running any more.
     */
    public View resume(long requestId, long actor, int version, boolean confirmEnded) {
        transactions.run(() -> {
            requireOwner(requestId, actor, true);
            var grant = mapper.lock(requestId);
            if (grant == null) {
                throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
            }
            if (grant.version() != version) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "The automation changed; reload it.");
            }
            String blocked = blocked(requestId, grant);
            if (blocked != null) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, blocked);
            }
            if (CONFIRM.contains(grant.reason()) && !confirmEnded) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "CONFIRMATION_REQUIRED");
            }
            int allowed = 0;
            for (var task : mapper.tasks(requestId)) {
                if (task.exhausted()) {
                    if (mapper.approveRetry(task.id(), task.version()) != 1) {
                        throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "The automation changed; reload it.");
                    }
                    allowed++;
                }
            }
            if (mapper.resume(requestId) != 1) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "The automation changed; reload it.");
            }
            var edit = edits.current(requestId);
            if (edit != null && "REJECTED".equals(edit.state())) {
                edits.reissueLocked(requestId, edit.id());
            }
            audit.record(AuditService.Actor.admin(actor), "LOCAL_WORKER_RESUME", "PRODUCTION_REQUEST", requestId,
                    Map.of("reason", grant.reason(), "version", version, "allowedRuns", allowed,
                            "confirmedEnded", confirmEnded));
        });
        return build(requestId);
    }

    private View build(long requestId) {
        var grant = mapper.read(requestId);
        boolean enabled = hub.getIfAvailable() != null;
        boolean busy = enabled && hub.getObject().busy(requestId);
        if (grant == null) {
            return new View("NONE", null, 0, null, enabled, false, List.of(), List.of(), null, false, null, false, null);
        }
        var tasks = mapper.tasks(requestId).stream().map(t -> new TaskView(t.task(), t.failureNo(), t.failureLimit(),
                t.approvedRetries(), t.exhausted())).toList();
        var runs = mapper.runs(requestId).stream().map(r -> new RunView(r.kind(), r.jobId(), r.attempt(), r.role(),
                r.state(), r.exitClass(), r.updatedAt() == null ? null : r.updatedAt().toInstant(ZoneOffset.UTC),
                r.engine())).toList();
        var task = edits.current(requestId);
        String blocked = "PAUSED".equals(grant.state()) ? blocked(requestId, grant) : null;
        boolean resumable = "PAUSED".equals(grant.state()) && blocked == null;
        return new View(grant.state(), grant.reason(), grant.version(), grant.mode(), enabled, busy, tasks, runs,
                task == null ? null : new EditView(task.revision(), task.state()), resumable,
                "PAUSED".equals(grant.state()) ? blocked : null, resumable && CONFIRM.contains(grant.reason()),
                grant.engineMode());
    }

    /** Why a paused grant cannot be resumed now, or null. */
    private String blocked(long requestId, LocalWorkerMapper.Grant grant) {
        if (!"PAUSED".equals(grant.state())) {
            return "NOT_PAUSED";
        }
        String status = jdbc.queryForObject("""
                SELECT CASE WHEN cancel_requested_at IS NOT NULL THEN 'CANCELLED' ELSE status END
                FROM production_request WHERE id = ?
                """, String.class, requestId);
        if (!"QUEUED".equals(status) && !"RUNNING".equals(status)) {
            return "REQUEST_ENDED";
        }
        if (!RESUMABLE.contains(grant.reason())) {
            return "NOT_RESUMABLE:" + grant.reason();
        }
        if (hub.getIfAvailable() == null) {
            return "LOCAL_WORKER_OFF";
        }
        boolean running = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM worker_run WHERE production_request_id = ?
                    AND state IN ('AUTHORIZED', 'STARTING', 'RUNNING'))
                OR EXISTS(SELECT 1 FROM production_request WHERE id = ?
                    AND lease_owner IS NOT NULL AND lease_until > UTC_TIMESTAMP(6))
                """, Boolean.class, requestId, requestId));
        if (running) {
            return "WORKER_BUSY";
        }
        return null;
    }

    private void requireOwner(long requestId, long actor, boolean lock) {
        var ids = jdbc.queryForList("SELECT id FROM production_request WHERE id = ? AND requested_by = ?"
                + (lock ? " FOR UPDATE" : ""), Long.class, requestId, actor);
        if (ids.isEmpty()) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
    }
}
