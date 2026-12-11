package com.aistudio.production.execution;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionStage;

@Mapper
interface WorkerExchangeMapper {
    record Exchange(long id, ProductionStage stage, int attemptNo, long issuedEpoch, String inputJson, String inputSha256, String selectionSha256,
            String draftSha256, String resultSha256, boolean applied) {}

    @Select("""
            SELECT w.id, s.stage, w.attempt_no, w.issued_epoch, w.input_json, w.input_sha256, w.selection_sha256,
                w.draft_sha256, w.result_sha256, w.applied_at IS NOT NULL AS applied
            FROM production_worker_exchange w JOIN production_step s ON s.id = w.production_step_id
            WHERE w.production_step_id = #{owner.stepId} AND w.production_request_id = #{owner.requestId}
                AND s.attempts = w.attempt_no
            """)
    Exchange latest(@Param("owner") StepOwner owner);

    @Insert("""
            INSERT INTO production_worker_exchange (production_request_id, production_step_id,
                attempt_no, issued_epoch, schema_version, input_json, input_sha256, selection_sha256)
            SELECT r.id, s.id, s.attempts, r.lease_epoch, 1, #{inputJson}, #{inputHash}, r.selection_hash
            FROM production_request r JOIN production_step s ON s.production_request_id = r.id
            WHERE r.id = #{owner.requestId} AND s.id = #{owner.stepId}
                AND r.lease_owner = #{owner.leaseOwner} AND r.lease_epoch = #{owner.leaseEpoch}
                AND r.lease_until > UTC_TIMESTAMP(6) AND r.cancel_requested_at IS NULL
            """)
    int issue(@Param("owner") StepOwner owner, @Param("inputJson") String inputJson,
            @Param("inputHash") String inputHash);

    /** Issued under an earlier lease or attempt and never adopted. */
    @Select("""
            SELECT w.id, s.stage, w.attempt_no, w.issued_epoch, w.input_json, w.input_sha256, w.selection_sha256,
                w.draft_sha256, w.result_sha256, FALSE AS applied
            FROM production_worker_exchange w JOIN production_step s ON s.id = w.production_step_id
            WHERE w.production_step_id = #{owner.stepId} AND w.production_request_id = #{owner.requestId}
                AND w.applied_at IS NULL AND w.issued_epoch < #{owner.leaseEpoch} AND w.result_sha256 IS NULL
            ORDER BY w.id
            """)
    java.util.List<Exchange> earlier(@Param("owner") StepOwner owner);

    /** Arrival of a late result: its hashes are kept, nothing is applied. */
    @Update("""
            UPDATE production_worker_exchange SET draft_sha256 = #{draftHash}, result_sha256 = #{resultHash}
            WHERE id = #{jobId} AND production_request_id = #{owner.requestId} AND applied_at IS NULL
                AND result_sha256 IS NULL AND issued_epoch < #{owner.leaseEpoch}
            """)
    int recordLate(@Param("owner") StepOwner owner, @Param("jobId") long jobId, @Param("draftHash") String draftHash,
            @Param("resultHash") String resultHash);

    /** The adopted exchange, if its draft is this script. */
    @Select("""
            SELECT w.id, s.stage, w.attempt_no, w.issued_epoch, w.input_json, w.input_sha256, w.selection_sha256,
                w.draft_sha256, w.result_sha256, TRUE AS applied
            FROM production_worker_exchange w JOIN production_step s ON s.id = w.production_step_id
            WHERE w.production_step_id = #{stepId} AND w.production_request_id = #{requestId}
                AND w.applied_at IS NOT NULL AND w.id = #{jobId} AND w.draft_sha256 = #{hash}
            """)
    Exchange applied(@Param("requestId") long requestId, @Param("stepId") long stepId, @Param("jobId") long jobId,
            @Param("hash") String hash);

    /** Called after stage validation, in the same request-locked transaction as domain result application. */
    @Update("""
            UPDATE production_worker_exchange w
            JOIN production_request r ON r.id = w.production_request_id
            JOIN production_step s ON s.id = w.production_step_id AND s.production_request_id = r.id
            SET w.draft_sha256 = #{draftHash}, w.result_sha256 = #{resultHash}, w.applied_at = UTC_TIMESTAMP(6)
            WHERE w.id = #{jobId} AND r.id = #{owner.requestId} AND s.id = #{owner.stepId}
                AND r.lease_owner = #{owner.leaseOwner} AND r.lease_epoch = #{owner.leaseEpoch}
                AND r.lease_until > UTC_TIMESTAMP(6) AND r.cancel_requested_at IS NULL
                AND s.status IN ('RUNNING','RECOVERY_REQUIRED') AND s.attempts = w.attempt_no
                AND w.issued_epoch = r.lease_epoch
                AND (r.selection_hash <=> w.selection_sha256) AND w.applied_at IS NULL
            """)
    int apply(@Param("owner") StepOwner owner, @Param("jobId") long jobId, @Param("draftHash") String draftHash,
            @Param("resultHash") String resultHash);

    @Update("""
            UPDATE production_worker_exchange w
            JOIN production_worker_exchange current_job ON current_job.id = #{currentJob}
                AND current_job.production_step_id = w.production_step_id
                AND current_job.production_request_id = w.production_request_id
            JOIN production_request r ON r.id = w.production_request_id
            JOIN production_step s ON s.id = w.production_step_id
            SET w.draft_sha256 = #{draftHash}, w.result_sha256 = #{resultHash}, w.applied_at = UTC_TIMESTAMP(6)
            WHERE w.id = #{selectedJob} AND r.id = #{owner.requestId} AND s.id = #{owner.stepId}
              AND s.stage = 'SCENES' AND s.status = 'RUNNING' AND s.attempts = current_job.attempt_no
              AND r.lease_owner = #{owner.leaseOwner} AND r.lease_epoch = #{owner.leaseEpoch}
              AND current_job.issued_epoch = r.lease_epoch
              AND r.lease_until > UTC_TIMESTAMP(6) AND r.cancel_requested_at IS NULL
              AND w.attempt_no <= current_job.attempt_no AND w.applied_at IS NULL
              AND BINARY w.input_sha256 = BINARY current_job.input_sha256
              AND (w.selection_sha256 <=> r.selection_hash) AND (current_job.selection_sha256 <=> r.selection_hash)
              AND (w.result_sha256 IS NULL OR BINARY w.result_sha256 = #{resultHash})
              AND (w.draft_sha256 IS NULL OR BINARY w.draft_sha256 = #{draftHash})
            """)
    int selectScenes(@Param("owner") StepOwner owner, @Param("currentJob") long currentJob,
            @Param("selectedJob") long selectedJob, @Param("draftHash") String draftHash,
            @Param("resultHash") String resultHash);

    /** The AI that ran the review slot of a local Worker exchange, lower case; null without a recorded run (V28). */
    @Select("""
            SELECT LOWER(COALESCE(engine, role)) FROM worker_run WHERE exchange_kind = 'STAGE' AND job_id = #{jobId}
              AND exchange_attempt = #{attempt} AND lease_epoch = #{epoch} AND role = 'CODEX'
            """)
    String reviewer(@org.apache.ibatis.annotations.Param("jobId") long jobId,
            @org.apache.ibatis.annotations.Param("attempt") int attempt,
            @org.apache.ibatis.annotations.Param("epoch") long epoch);
}
