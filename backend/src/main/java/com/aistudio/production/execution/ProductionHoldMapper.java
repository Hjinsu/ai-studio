package com.aistudio.production.execution;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import com.aistudio.production.contract.ProductionStage;

@Mapper
interface ProductionHoldMapper {
    record Hold(long stepId, ProductionStage stage, String code, String subjectSha256, String subjectRef) {}

    record Request(long id, long requestedBy, boolean cancelled, boolean leased, String status) {}

    @Select("""
            SELECT id, requested_by, cancel_requested_at IS NOT NULL AS cancelled,
                   COALESCE(lease_until > UTC_TIMESTAMP(6), FALSE) AS leased, status
            FROM production_request WHERE id = #{id} AND pipeline_version = 'v2-media-3' FOR UPDATE
            """)
    Request lock(long id);

    /** The held step, if the recorded hold is still what it waits for. */
    @Select("""
            SELECT s.id AS step_id, s.stage, h.hold_code AS code, h.subject_sha256, h.subject_ref
            FROM production_hold h JOIN production_step s ON s.id = h.production_step_id
            WHERE h.production_request_id = #{requestId} AND s.status = 'RETRY_WAIT' AND s.retry_at IS NULL
              AND s.last_error_code = h.hold_code
            """)
    Hold current(long requestId);

    @Select("""
            SELECT a.id FROM production_media_asset a JOIN production_media_item i ON i.id = a.item_id
            WHERE i.production_request_id = #{requestId} AND i.operation_id = #{operationId} AND i.state = 'APPLIED'
              AND a.state = 'FINAL' AND a.attempt_no = i.attempt_no
              AND a.role IN ('NORMALIZED_IMAGE', 'NORMALIZED_VIDEO', 'PCM_AUDIO')
            ORDER BY a.id
            """)
    java.util.List<Long> assets(@Param("requestId") long requestId, @Param("operationId") long operationId);

    @Select("SELECT COUNT(*) FROM production_hold WHERE production_request_id = #{requestId}")
    int exists(long requestId);

    @Insert("""
            INSERT INTO production_hold (production_request_id, production_step_id, hold_code, subject_sha256, subject_ref)
            VALUES (#{requestId}, #{stepId}, #{code}, #{hash}, #{ref})
            """)
    int insert(@Param("requestId") long requestId, @Param("stepId") long stepId, @Param("code") String code,
            @Param("hash") String hash, @Param("ref") String ref);

    @Update("""
            UPDATE production_hold SET production_step_id = #{stepId}, hold_code = #{code}, subject_sha256 = #{hash},
                subject_ref = #{ref}, created_at = UTC_TIMESTAMP(6)
            WHERE production_request_id = #{requestId}
            """)
    int replace(@Param("requestId") long requestId, @Param("stepId") long stepId, @Param("code") String code,
            @Param("hash") String hash, @Param("ref") String ref);

    @Insert("""
            INSERT INTO production_hold_decision (production_request_id, hold_code, subject_sha256, decision, actor_id, reason)
            VALUES (#{requestId}, #{code}, #{hash}, #{decision}, #{actor}, #{reason})
            """)
    int decide(@Param("requestId") long requestId, @Param("code") String code, @Param("hash") String hash,
            @Param("decision") String decision, @Param("actor") long actor, @Param("reason") String reason);

    @Select("""
            SELECT id FROM production_hold_decision WHERE production_request_id = #{requestId} AND hold_code = #{code}
                AND subject_sha256 = #{hash} AND decision = 'APPROVE'
            """)
    Long approval(@Param("requestId") long requestId, @Param("code") String code, @Param("hash") String hash);

    /** The held attempt is given back: a person's decision is not a failed attempt. */
    @Update("""
            UPDATE production_step SET last_error_code = NULL, retry_at = NULL, attempts = GREATEST(attempts - 1, 0)
            WHERE id = #{stepId} AND status = 'RETRY_WAIT' AND retry_at IS NULL AND last_error_code = #{code}
            """)
    int resume(@Param("stepId") long stepId, @Param("code") String code);

    @Update("""
            UPDATE production_step SET status = 'FAILED', last_error_code = #{code}, finished_at = UTC_TIMESTAMP(6)
            WHERE id = #{stepId} AND status = 'RETRY_WAIT' AND retry_at IS NULL
            """)
    int end(@Param("stepId") long stepId, @Param("code") String code);

    @Update("""
            UPDATE production_step SET status = 'SUCCEEDED', result_ref = #{ref}, last_error_code = NULL,
                finished_at = UTC_TIMESTAMP(6)
            WHERE id = #{stepId} AND stage = 'SCRIPT' AND status = 'RETRY_WAIT' AND retry_at IS NULL
            """)
    int succeedScript(@Param("stepId") long stepId, @Param("ref") String ref);
}
