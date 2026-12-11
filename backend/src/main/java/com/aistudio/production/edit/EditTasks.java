package com.aistudio.production.edit;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.aistudio.production.contract.PlanningJson;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.db.LockRetryingTransactions;

/**
 * Edit tasks of a request (V2-05C design 7-4). RENDER issues one for the input it measured and waits; the local Worker
 * returns Claude's plan; the server validates it and applies it once, which releases the RENDER wait. A changed input
 * supersedes the earlier revision; a plan for a superseded revision is never applied.
 */
@Component
public class EditTasks {
    /** RENDER waits for the edit plan of its current input; the step is held without a retry time. */
    public static final String PENDING = "MEDIA_EDIT_PLAN_PENDING";
    /** An important action could not get its sound automatically; a person decides (design 7-6). */
    public static final String REVIEW = "MEDIA_EDIT_REVIEW_REQUIRED";

    public record Task(long id, long requestId, int revision, String inputJson, String inputSha256, String state,
            String planJson, String planSha256) {}

    /** The adopted Codex exchange that authorized the applied plan. Older imports may lack a worker run. */
    public record ReviewRun(long id, int exchangeAttempt, long leaseEpoch) {}

    private final JdbcTemplate jdbc;
    private final LockRetryingTransactions transactions;

    EditTasks(JdbcTemplate jdbc, LockRetryingTransactions transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    /** True when the local Worker carries this request: only then does RENDER wait for Claude's edit. */
    public boolean directed(long requestId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM request_automation_grant WHERE production_request_id = ?)
                """, Boolean.class, requestId));
    }

    public ReviewRun adoptedReview(Task task) {
        return jdbc.query("""
                SELECT id, exchange_attempt, lease_epoch FROM worker_run
                WHERE production_request_id = ? AND job_id = ? AND exchange_kind = 'EDIT'
                  AND role = 'CODEX' AND state = 'ADOPTED'
                ORDER BY id DESC LIMIT 1
                """, (rs, n) -> new ReviewRun(rs.getLong(1), rs.getInt(2), rs.getLong(3)),
                task.requestId(), task.id()).stream().findFirst().orElse(null);
    }

    /** The newest revision, or null. */
    public Task current(long requestId) {
        List<Task> rows = jdbc.query("""
                SELECT id, production_request_id, edit_revision, input_json, input_sha256, state, plan_json, plan_sha256
                FROM production_edit_task WHERE production_request_id = ? ORDER BY edit_revision DESC LIMIT 1
                """, (rs, n) -> new Task(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getString(8)), requestId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public Task read(long id) {
        List<Task> rows = jdbc.query("""
                SELECT id, production_request_id, edit_revision, input_json, input_sha256, state, plan_json, plan_sha256
                FROM production_edit_task WHERE id = ?
                """, (rs, n) -> new Task(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getString(8)), id);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /**
     * Issues the edit for an input, superseding any earlier revision whose input differs. The same input keeps its
     * revision (a repeated RENDER run issues nothing new).
     */
    public Task issue(long requestId, Object input) {
        var encoded = PlanningJson.encode(input);
        return transactions.execute(() -> {
            jdbc.queryForObject("SELECT id FROM production_request WHERE id = ? FOR UPDATE", Long.class, requestId);
            Task latest = current(requestId);
            if (latest != null && latest.inputSha256().equals(encoded.hash())
                    && !"SUPERSEDED".equals(latest.state()) && !"REJECTED".equals(latest.state())) {
                return latest;
            }
            jdbc.update("""
                    UPDATE production_edit_task SET state = 'SUPERSEDED', updated_at = UTC_TIMESTAMP(6)
                    WHERE production_request_id = ? AND state IN ('ISSUED', 'APPLIED')
                    """, requestId);
            int revision = latest == null ? 1 : latest.revision() + 1;
            jdbc.update("""
                    INSERT INTO production_edit_task(production_request_id, edit_revision, input_json, input_sha256, state)
                    VALUES (?, ?, ?, ?, 'ISSUED')
                    """, requestId, revision, encoded.json(), encoded.hash());
            return current(requestId);
        });
    }

    /** Edit tasks the Worker may take: issued, their request carried by an active grant and waiting in RENDER. */
    public List<Long> claimable(String mode) {
        return jdbc.queryForList("""
                SELECT t.id FROM production_edit_task t
                JOIN request_automation_grant g ON g.production_request_id = t.production_request_id
                JOIN production_request r ON r.id = t.production_request_id
                JOIN production_step s ON s.production_request_id = r.id AND s.stage = 'RENDER'
                WHERE t.state = 'ISSUED' AND g.state = 'ACTIVE' AND g.mode = ? AND r.cancel_requested_at IS NULL
                  AND (g.mode = 'FAKE' OR (g.expires_at > UTC_TIMESTAMP(6)
                       AND (g.execution_level = 'L2' OR g.authorized_task = 'EDIT')
                       AND EXISTS (SELECT 1 FROM worker_automation_feature f WHERE f.id = 1
                                   AND f.version = g.feature_version AND f.expires_at > UTC_TIMESTAMP(6))))
                  AND r.status = 'RUNNING' AND (r.lease_until IS NULL OR r.lease_until <= UTC_TIMESTAMP(6))
                  AND s.status = 'RETRY_WAIT' AND s.last_error_code = ?
                  AND NOT EXISTS (SELECT 1 FROM worker_run w WHERE w.production_request_id = r.id
                                  AND w.state IN ('STARTING', 'RUNNING'))
                ORDER BY t.id LIMIT 20
                """, Long.class, mode, PENDING);
    }

    /**
     * Applies a validated plan once and releases the RENDER wait in the same transaction. The attempt the waiting run
     * used is given back, as for the other V2-05B render holds, so waiting for the edit costs no attempt.
     *
     * @return false when the task is no longer the issued current revision
     */
    public boolean apply(long taskId, EditPlan plan, Runnable recordAdoption) {
        return apply(taskId, plan, () -> {}, recordAdoption);
    }

    public boolean apply(long taskId, EditPlan plan, Runnable guard, Runnable recordAdoption) {
        return transactions.execute(() -> {
            guard.run();
            return applyLocked(taskId, PlanningJson.encode(plan), recordAdoption);
        });
    }

    /** The caller holds the current request and validates the execution grant. */
    public boolean applyLocked(long taskId, PlanningJson.Encoded encoded, Runnable recordAdoption) {
        Task task = read(taskId);
        jdbc.queryForObject("SELECT id FROM production_request WHERE id = ? FOR UPDATE", Long.class,
                task.requestId());
        var grants = jdbc.queryForList("""
                    SELECT state FROM request_automation_grant WHERE production_request_id = ? FOR UPDATE
                """, String.class, task.requestId());
        Task latest = current(task.requestId());
        if (!grants.equals(List.of("ACTIVE")) || latest == null || latest.id() != taskId || !"ISSUED".equals(latest.state())) {
            return false;
        }
        if (jdbc.update("""
                    UPDATE production_edit_task SET state = 'APPLIED', plan_json = ?, plan_sha256 = ?,
                        updated_at = UTC_TIMESTAMP(6)
                    WHERE id = ? AND state = 'ISSUED'
                """, encoded.json(), encoded.hash(), taskId) != 1) {
            return false;
        }
        recordAdoption.run();
        resume(task.requestId(), PENDING);
        return true;
    }

    /**
     * The validation view of a stored request, rebuilt from the JSON the server froze (never from the Worker's files).
     */
    public static EditInput input(Task task, tools.jackson.databind.json.JsonMapper json) {
        var root = json.readTree(task.inputJson());
        List<EditInput.Shot> shots = new java.util.ArrayList<>();
        root.path("shots").forEach(n -> shots.add(json.treeToValue(n, EditInput.Shot.class)));
        List<EditInput.Event> events = new java.util.ArrayList<>();
        root.path("events").forEach(n -> events.add(new EditInput.Event(n.path("id").asString(),
                n.path("shotId").asString(), n.path("frame").isNull() || n.path("frame").isMissingNode() ? null
                        : n.path("frame").asInt(), EditInput.EventStatus.valueOf(n.path("status").asString()),
                n.path("important").asBoolean(false))));
        List<EditInput.Sound> sounds = new java.util.ArrayList<>();
        root.path("sounds").forEach(n -> sounds.add(json.treeToValue(n, EditInput.Sound.class)));
        java.util.Map<String, List<String>> candidates = new java.util.LinkedHashMap<>();
        root.path("candidates").properties().forEach(entry -> {
            List<String> ids = new java.util.ArrayList<>();
            entry.getValue().forEach(id -> ids.add(id.asString()));
            candidates.put(entry.getKey(), List.copyOf(ids));
        });
        return new EditInput(task.inputSha256(), List.copyOf(shots), List.copyOf(events), List.copyOf(sounds),
                candidates, root.path("totalSamples").asLong());
    }

    /** After a rejected plan: the same input again as the next revision, for the next Claude run. */
    public void reissueLocked(long requestId, long rejectedTaskId) {
        Task latest = current(requestId);
        if (latest == null || latest.id() != rejectedTaskId || !"REJECTED".equals(latest.state())) {
            return;
        }
        jdbc.update("""
                INSERT INTO production_edit_task(production_request_id, edit_revision, input_json, input_sha256, state)
                SELECT production_request_id, edit_revision + 1, input_json, input_sha256, 'ISSUED'
                FROM production_edit_task WHERE id = ?
                """, rejectedTaskId);
    }

    /**
     * Why the previous revision of the same input was rejected (server validation or Codex review), or null. It is
     * given to Claude with the next revision as data; it never changes the frozen input or its hash.
     */
    public String feedback(long taskId) {
        List<String> rows = jdbc.queryForList("""
                SELECT p.reject_reason FROM production_edit_task t
                JOIN production_edit_task p ON p.production_request_id = t.production_request_id
                    AND p.edit_revision = t.edit_revision - 1 AND p.state = 'REJECTED'
                    AND BINARY p.input_sha256 = BINARY t.input_sha256
                WHERE t.id = ?
                """, String.class, taskId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public void reject(long taskId, String reason) {
        jdbc.update("""
                UPDATE production_edit_task SET state = 'REJECTED', reject_reason = ?, updated_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND state = 'ISSUED'
                """, reason.length() > 300 ? reason.substring(0, 300) : reason, taskId);
    }

    private void resume(long requestId, String code) {
        if (jdbc.update("""
                UPDATE production_step s JOIN production_request r ON r.id = s.production_request_id
                SET s.last_error_code = NULL, s.retry_at = NULL, s.attempts = GREATEST(s.attempts - 1, 0)
                WHERE r.id = ? AND r.status = 'RUNNING' AND r.cancel_requested_at IS NULL AND (r.lease_until IS NULL OR r.lease_until <= UTC_TIMESTAMP(6))
                  AND s.stage = 'RENDER' AND s.status = 'RETRY_WAIT' AND s.last_error_code = ?
                """, requestId, code) != 1) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "RENDER is not waiting for the edit.");
        }
    }
}
