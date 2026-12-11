package com.aistudio.production.localworker;

import java.util.List;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface LocalWorkerMapper {
    /** @param engineMode which AIs may run the two slots (V28); grants before V28 are HYBRID */
    record Grant(long requestId, String mode, String state, String reason, int version, String engineMode) {}

    record Task(long id, long requestId, String task, int failureNo, int waitNo, int failureLimit, int approvedRetries,
            int version) {
        /** Confirmed failures beyond the frozen limit and the runs a person allowed: the task waits for a person. */
        boolean exhausted() {
            return failureNo > failureLimit + approvedRetries;
        }
    }

    @Insert("""
            INSERT INTO request_automation_grant(production_request_id, mode, state, started_by, engine_mode)
            VALUES (#{requestId}, 'FAKE', 'ACTIVE', #{actorId},
                    (SELECT default_mode FROM ai_engine_setting WHERE id = 1))
            """)
    int grant(long requestId, long actorId);

    @Select("""
            SELECT production_request_id AS requestId, mode, state, reason, version, engine_mode AS engineMode
            FROM request_automation_grant
            WHERE production_request_id = #{requestId}
            """)
    Grant read(long requestId);

    @Select("""
            SELECT production_request_id AS requestId, mode, state, reason, version, engine_mode AS engineMode
            FROM request_automation_grant
            WHERE production_request_id = #{requestId} FOR UPDATE
            """)
    Grant lock(long requestId);

    /** Requests the Worker may look at now: an active grant, a live request and no valid lease. */
    @Select("""
            SELECT r.id FROM request_automation_grant g JOIN production_request r ON r.id = g.production_request_id
            WHERE g.state = 'ACTIVE' AND g.mode = #{mode} AND r.status IN ('QUEUED', 'RUNNING') AND r.cancel_requested_at IS NULL
              AND (r.lease_until IS NULL OR r.lease_until <= UTC_TIMESTAMP(6))
              AND r.id > #{after}
              AND NOT EXISTS (SELECT 1 FROM worker_run w WHERE w.production_request_id = r.id
                              AND w.state IN ('STARTING', 'RUNNING'))
            ORDER BY r.id LIMIT 20
            """)
    List<Long> candidates(long after, String mode);

    @Update("""
            UPDATE request_automation_grant g JOIN production_request r ON r.id = g.production_request_id
            SET g.state = 'COMPLETED', g.reason = NULL, g.version = g.version + 1, g.updated_at = UTC_TIMESTAMP(6)
            WHERE g.state IN ('ACTIVE', 'PAUSED') AND r.status IN ('SUCCEEDED', 'FAILED', 'CANCELLED')
            """)
    int completeEnded();

    @Update("""
            UPDATE request_automation_grant SET state = 'PAUSED', reason = #{reason}, version = version + 1,
                updated_at = UTC_TIMESTAMP(6)
            WHERE production_request_id = #{requestId} AND state = 'ACTIVE'
            """)
    int pause(long requestId, String reason);

    @Update("""
            UPDATE request_automation_grant SET state = 'ACTIVE', reason = NULL, version = version + 1,
                updated_at = UTC_TIMESTAMP(6)
            WHERE production_request_id = #{requestId} AND state = 'PAUSED'
            """)
    int resume(long requestId);

    @Select("SELECT id FROM production_request WHERE id = #{requestId} FOR UPDATE")
    Long lockRequest(long requestId);

    /** The lease of a claimed exchange is still this holder's and the request was not cancelled. */
    @Select("""
            SELECT COUNT(*) FROM production_request WHERE id = #{requestId} AND lease_owner = #{owner}
              AND lease_epoch = #{epoch} AND lease_until > UTC_TIMESTAMP(6) AND cancel_requested_at IS NULL
              AND status IN ('QUEUED', 'RUNNING')
            """)
    int leaseHeld(long requestId, String owner, long epoch);

    @Select("""
            SELECT EXISTS(SELECT 1 FROM production_request r
                JOIN production_step s ON s.production_request_id = r.id AND s.stage = 'RENDER'
                WHERE r.id = #{requestId} AND r.status = 'RUNNING' AND r.cancel_requested_at IS NULL
                  AND (r.lease_until IS NULL OR r.lease_until <= UTC_TIMESTAMP(6)) AND s.status = 'RETRY_WAIT'
                  AND s.last_error_code = 'MEDIA_EDIT_PLAN_PENDING')
            """)
    boolean editWaiting(long requestId);

    @Insert("""
            INSERT INTO worker_task(production_request_id, task, failure_limit)
            VALUES (#{requestId}, #{task}, #{failureLimit})
            """)
    int addTask(long requestId, String task, int failureLimit);

    @Select("""
            SELECT id, production_request_id AS requestId, task, failure_no AS failureNo, wait_no AS waitNo,
                   failure_limit AS failureLimit, approved_retries AS approvedRetries, version
            FROM worker_task WHERE production_request_id = #{requestId} AND task = #{task}
            """)
    Task task(long requestId, String task);

    /** Counts one confirmed failure once: a compare-and-set on the task version. */
    @Update("""
            UPDATE worker_task SET failure_no = failure_no + 1, version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int countFailure(long id, int version);

    @Insert("""
            INSERT INTO worker_run(production_request_id, worker_task_id, exchange_kind, job_id, exchange_attempt,
                                   lease_epoch, role, worker_instance, state, approval_version)
            VALUES (#{requestId}, #{taskId}, #{kind}, #{jobId}, #{attempt}, #{epoch}, #{role}, #{instance}, 'AUTHORIZED', #{approvalVersion})
            """)
    int authorize(long requestId, long taskId, String kind, long jobId, int attempt, long epoch, String role,
            String instance, Integer approvalVersion);

    @Select("""
            SELECT approval_version FROM worker_run WHERE exchange_kind = #{kind} AND job_id = #{jobId}
              AND exchange_attempt = #{attempt} AND lease_epoch = #{epoch} AND role = #{role}
            """)
    Integer approvalVersion(String kind, long jobId, int attempt, long epoch, String role);

    @Update("""
            UPDATE worker_run SET state = #{to}, exit_class = COALESCE(#{exit}, exit_class), updated_at = UTC_TIMESTAMP(6)
            WHERE exchange_kind = #{kind} AND job_id = #{jobId} AND exchange_attempt = #{attempt}
              AND lease_epoch = #{epoch} AND role = #{role} AND state = #{from}
            """)
    int move(String kind, long jobId, int attempt, long epoch, String role, String from, String to, String exit);

    @Select("""
            SELECT COUNT(DISTINCT lease_epoch) FROM worker_run
            WHERE exchange_kind = #{kind} AND job_id = #{jobId} AND exchange_attempt = #{attempt}
            """)
    int claims(String kind, long jobId, int attempt);

    /** Runs left open by an earlier backend process. */
    @Update("""
            UPDATE worker_run w JOIN request_automation_grant g ON g.production_request_id = w.production_request_id
            SET w.state = 'CANCELLED', w.updated_at = UTC_TIMESTAMP(6)
            WHERE w.state = 'AUTHORIZED' AND g.mode = #{mode}
            """)
    int cancelAuthorized(String mode);

    @Select("""
            SELECT id, production_request_id AS requestId, task, failure_no AS failureNo, wait_no AS waitNo,
                   failure_limit AS failureLimit, approved_retries AS approvedRetries, version
            FROM worker_task WHERE production_request_id = #{requestId} ORDER BY id
            """)
    List<Task> tasks(long requestId);

    /** A person allows one more run of a paused task; the failure counter is kept. */
    @Update("""
            UPDATE worker_task SET approved_retries = approved_retries + 1, version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int approveRetry(long id, int version);

    record Run(String kind, long jobId, int attempt, String role, String engine, String state, String exitClass,
            java.time.LocalDateTime updatedAt) {}

    @Select("""
            SELECT exchange_kind AS kind, job_id AS jobId, exchange_attempt AS attempt, role, engine, state,
                   exit_class AS exitClass, updated_at AS updatedAt
            FROM worker_run WHERE production_request_id = #{requestId} ORDER BY id DESC LIMIT 12
            """)
    List<Run> runs(long requestId);

    @Select("""
            SELECT DISTINCT w.production_request_id FROM worker_run w
            JOIN request_automation_grant g ON g.production_request_id = w.production_request_id
            WHERE g.mode = #{mode} AND (w.state IN ('STARTING', 'RUNNING')
               OR (w.exchange_kind = 'VISION' AND w.exit_class = 'OK' AND w.state IN ('EXITED', 'PUBLISHED')
                   AND EXISTS (SELECT 1 FROM production_vision_task t WHERE t.id = w.job_id AND t.result_json IS NULL))
               OR (w.exchange_kind = 'EDIT' AND w.exit_class = 'OK' AND w.state IN ('EXITED', 'PUBLISHED')
                   AND EXISTS (SELECT 1 FROM production_edit_task t
                               WHERE t.id = w.job_id AND t.production_request_id = w.production_request_id
                                 AND t.state = 'ISSUED')
                   AND NOT (w.state = 'PUBLISHED' AND EXISTS (
                       SELECT 1 FROM v8_planning_candidate c JOIN worker_run review ON review.id = c.review_run_id
                       WHERE c.scope_id = w.job_id AND c.selected_by_run_id IS NULL
                         AND review.production_request_id = w.production_request_id
                         AND review.exchange_kind = w.exchange_kind AND review.job_id = w.job_id
                         AND review.exchange_attempt = w.exchange_attempt AND review.lease_epoch = w.lease_epoch
                         AND review.role = 'CODEX' AND review.state = 'PUBLISHED' AND review.exit_class = 'OK'
                   ))))
            """)
    List<Long> unconfirmedRequests(String mode);

    @Update("""
            UPDATE worker_run SET state = 'UNCONFIRMED', updated_at = UTC_TIMESTAMP(6)
            WHERE state IN ('STARTING', 'RUNNING') AND production_request_id = #{requestId}
            """)
    int unconfirm(long requestId);

    @Select("SELECT attempts FROM production_step WHERE production_request_id = #{requestId} AND id = #{stepId}")
    int stageAttempt(long requestId, long stepId);

    record Recoverable(String kind, long requestId, long jobId, int attempt, long epoch) {}

    @Select("""
            SELECT w.exchange_kind AS kind, w.production_request_id AS request_id, w.job_id,
                   w.exchange_attempt AS attempt, w.lease_epoch AS epoch
            FROM worker_run w JOIN request_automation_grant g ON g.production_request_id = w.production_request_id
            WHERE g.mode = 'REAL' AND g.state = 'ACTIVE' AND w.role = 'CODEX'
              AND w.exit_class = 'OK' AND w.state = 'EXITED'
              AND NOT EXISTS (SELECT 1 FROM worker_run u WHERE u.production_request_id = w.production_request_id
                              AND u.state IN ('STARTING', 'RUNNING', 'UNCONFIRMED'))
              AND ((w.exchange_kind = 'VISION' AND EXISTS (
                     SELECT 1 FROM production_vision_task t WHERE t.id = w.job_id
                         AND t.production_request_id = w.production_request_id AND t.result_json IS NULL))
                OR (w.exchange_kind = 'EDIT' AND EXISTS (
                     SELECT 1 FROM production_edit_task t WHERE t.id = w.job_id
                         AND t.production_request_id = w.production_request_id AND t.state = 'ISSUED')
                    AND EXISTS (SELECT 1 FROM worker_run a WHERE a.exchange_kind = w.exchange_kind
                         AND a.job_id = w.job_id AND a.exchange_attempt = w.exchange_attempt AND a.lease_epoch = w.lease_epoch
                         AND a.role = 'CLAUDE' AND a.state = 'EXITED' AND a.exit_class = 'OK')))
            ORDER BY w.id DESC
            """)
    List<Recoverable> recoverableResults();

    /** The AUTHORIZED slot starts on the chosen AI; the AI is recorded with the start, once. */
    @Update("""
            UPDATE worker_run SET state = 'STARTING', engine = #{engine}, updated_at = UTC_TIMESTAMP(6)
            WHERE exchange_kind = #{kind} AND job_id = #{jobId} AND exchange_attempt = #{attempt}
              AND lease_epoch = #{epoch} AND role = #{role} AND state = 'AUTHORIZED' AND engine IS NULL
            """)
    int start(String kind, long jobId, int attempt, long epoch, String role, String engine);

    /** The AI that ran a slot; a run recorded before V28 ran on its slot's own AI. */
    @Select("""
            SELECT COALESCE(engine, role) FROM worker_run WHERE exchange_kind = #{kind} AND job_id = #{jobId}
              AND exchange_attempt = #{attempt} AND lease_epoch = #{epoch} AND role = #{role}
            """)
    String engine(String kind, long jobId, int attempt, long epoch, String role);

    @Select("""
            SELECT CASE WHEN state = 'EXITED' AND exit_class = 'OK' THEN 'EXITED_OK' ELSE state END FROM worker_run WHERE exchange_kind = #{kind} AND job_id = #{jobId}
              AND exchange_attempt = #{attempt} AND lease_epoch = #{epoch} AND role = #{role}
            """)
    String runState(String kind, long jobId, int attempt, long epoch, String role);
}
