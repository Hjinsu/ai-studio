package com.aistudio.production.cost;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** All writes happen under the request lock (or, for the policy generation, under budget_control X). */
@Mapper
interface EffectAttemptMapper {
    /** ADR-094: no effect after SCRIPT is reserved before the script of the request is approved. */
    @Select("SELECT COUNT(*) > 0 FROM production_script_approval WHERE production_request_id = #{requestId}")
    boolean scriptApproved(long requestId);

    /** Why spending of the request is blocked; a rollback release never lifts this cause (V2-05B §25-5). */
    @Insert("""
            INSERT IGNORE INTO production_spending_hold (production_request_id, cause, rollback_id, previous_blocked)
            VALUES (#{id}, 'COST_EVIDENCE', '', TRUE)
            """)
    int holdCostEvidence(long id);

    record Pointer(String revisionSha256, String reviewer) {}

    record Authorization(long id, String kind, int fromGeneration, int fromRetry, int toGeneration, int toRetry,
            String inputSha256, Long previousOperationId, String basisType, String basisId, String basisSha256,
            String revisionSha256, long policyGeneration) {}

    record Attempt(long id, long requestId, long stepId, String logicalTarget, int inputGeneration, int retryNo,
            String inputSha256, Long authorizationId, long policyGeneration, String status, boolean dispatched,
            boolean applied, boolean reservationOpen, String receiptOutcome, String executionBasis, String basisSha256,
            String evidenceHash, String providerRequestId, long reservationId) {}

    record Verdict(long id, long operationId, String resultSha256, String revisionSha256, long policyGeneration,
            String reviewer, String outcome, String detailSha256) {}

    String ATTEMPT = """
            SELECT o.id, o.production_request_id AS request_id, o.production_step_id AS step_id, o.logical_target,
                   o.input_generation, o.retry_no, o.input_sha256, o.authorization_id, o.policy_generation, o.status,
                   o.dispatched_at IS NOT NULL AS dispatched, o.applied_at IS NOT NULL AS applied,
                   (r.status NOT IN ('SETTLED', 'RELEASED') OR r.reserved_remaining_krw <> 0) AS reservation_open,
                   o.receipt_outcome, o.execution_basis, o.basis_sha256, o.evidence_hash, o.provider_request_id,
                   o.reservation_id
            FROM provider_operation o JOIN budget_reservation r ON r.id = o.reservation_id
            """;

    String AUTHORIZATION = """
            SELECT id, kind, from_generation, from_retry, to_generation, to_retry, input_sha256,
                   previous_operation_id, basis_type, basis_id, basis_sha256, revision_sha256, policy_generation
            FROM production_effect_authorization
            """;

    String TARGET = """
             WHERE production_request_id = #{requestId} AND production_step_id = #{stepId}
               AND logical_target = #{target}
            """;

    @Select("SELECT generation FROM media_policy_generation WHERE id = 1")
    long policyGeneration();

    @Update("UPDATE media_policy_generation SET generation = generation + 1, updated_at = UTC_TIMESTAMP(6) WHERE id = 1")
    int advancePolicyGeneration();

    @Select("SELECT revision_sha256, reviewer FROM production_effect_pointer WHERE production_request_id = #{id}")
    Pointer pointer(long id);

    @Insert("""
            INSERT INTO production_effect_pointer (production_request_id, revision_sha256, reviewer)
            VALUES (#{id}, #{revision}, #{reviewer})
            """)
    int insertPointer(@Param("id") long id, @Param("revision") String revision, @Param("reviewer") String reviewer);

    @Update("""
            UPDATE production_effect_pointer SET revision_sha256 = #{revision}, reviewer = #{reviewer},
                version = version + 1
            WHERE production_request_id = #{id}
            """)
    int movePointer(@Param("id") long id, @Param("revision") String revision, @Param("reviewer") String reviewer);

    @Select(AUTHORIZATION + TARGET + " ORDER BY to_generation DESC, to_retry DESC LIMIT 1")
    Authorization latest(@Param("requestId") long requestId, @Param("stepId") long stepId,
            @Param("target") String target);

    @Select(AUTHORIZATION + TARGET + " AND from_generation = #{generation} AND from_retry = #{retry}")
    Authorization byFrom(@Param("requestId") long requestId, @Param("stepId") long stepId,
            @Param("target") String target, @Param("generation") int generation, @Param("retry") int retry);

    @Select(AUTHORIZATION + TARGET + " AND to_generation = #{generation} AND to_retry = #{retry}")
    Authorization byTo(@Param("requestId") long requestId, @Param("stepId") long stepId,
            @Param("target") String target, @Param("generation") int generation, @Param("retry") int retry);

    @Select("SELECT COUNT(*) FROM production_effect_authorization" + TARGET + " AND kind = #{kind}")
    int used(@Param("requestId") long requestId, @Param("stepId") long stepId, @Param("target") String target,
            @Param("kind") String kind);

    @Insert("""
            INSERT INTO production_effect_authorization (production_request_id, production_step_id, logical_target,
                kind, from_generation, from_retry, to_generation, to_retry, input_sha256, previous_operation_id,
                basis_type, basis_id, basis_sha256, revision_sha256, policy_generation, retry_limit)
            VALUES (#{requestId}, #{stepId}, #{target}, #{a.kind}, #{a.fromGeneration}, #{a.fromRetry},
                #{a.toGeneration}, #{a.toRetry}, #{a.inputSha256}, #{a.previousOperationId}, #{a.basisType},
                #{a.basisId}, #{a.basisSha256}, #{a.revisionSha256}, #{a.policyGeneration}, #{limit})
            """)
    int authorize(@Param("requestId") long requestId, @Param("stepId") long stepId, @Param("target") String target,
            @Param("a") Authorization authorization, @Param("limit") int limit);

    @Select(ATTEMPT + """
             WHERE o.production_request_id = #{requestId} AND o.production_step_id = #{stepId}
               AND o.logical_target = #{target} AND o.input_generation = #{generation} AND o.retry_no = #{retry}
            """)
    Attempt attempt(@Param("requestId") long requestId, @Param("stepId") long stepId, @Param("target") String target,
            @Param("generation") int generation, @Param("retry") int retry);

    @Select(ATTEMPT + " WHERE o.id = #{id}")
    Attempt byId(long id);

    @Select("SELECT last_error_code FROM production_step WHERE id = #{id}")
    String stepError(long id);

    @Select("SELECT dispatched_at FROM provider_operation WHERE id = #{id}")
    java.time.Instant dispatchedAt(long id);

    @Select("""
            SELECT JSON_UNQUOTE(JSON_EXTRACT(details_json, '$.fingerprint'))
            FROM audit_event WHERE entity_type = 'production_charge_command' AND entity_id = #{keyHash}
              AND action IN ('PRODUCTION_EFFECT_CHARGE_VERIFIED', 'PRODUCTION_EFFECT_CHARGE_REPLAYED')
            LIMIT 1
            """)
    String chargeCommandFingerprint(String keyHash);

    /** The newest applied, adopted result of a logical target of the request, whichever step produced it. */
    @Select(ATTEMPT + """
             WHERE o.production_request_id = #{requestId} AND o.logical_target = #{target}
               AND o.status = 'SETTLED' AND o.receipt_outcome = 'RESULT_ADOPTED' AND o.applied_at IS NOT NULL
               AND NOT EXISTS (SELECT 1 FROM production_media_item i WHERE i.operation_id = o.id AND i.state = 'FAILED')
             ORDER BY o.input_generation DESC, o.retry_no DESC LIMIT 1
            """)
    Attempt adopted(@Param("requestId") long requestId, @Param("target") String target);

    @Select("""
            SELECT id AS operation_id, logical_target AS target, dispatched_at IS NOT NULL AS dispatched,
                   status = 'SETTLED' AS settled
            FROM provider_operation WHERE production_request_id = #{requestId} AND production_step_id = #{stepId}
              AND logical_target IS NOT NULL AND applied_at IS NULL
            ORDER BY id
            """)
    java.util.List<EffectAttemptService.Open> open(@Param("requestId") long requestId, @Param("stepId") long stepId);

    /** Independent of the ledger: a dispatched effect without a basis blocks the request even if it looks settled. */
    @Select("""
            SELECT COUNT(*) FROM provider_operation WHERE production_request_id = #{id}
              AND logical_target IS NOT NULL AND dispatched_at IS NOT NULL AND execution_basis IS NULL
            """)
    int undetermined(long id);

    @Insert("""
            INSERT INTO provider_operation (production_request_id, production_step_id, effect_key, request_hash,
                reservation_id, status, logical_target, input_generation, retry_no, input_sha256, authorization_id,
                policy_generation)
            VALUES (#{requestId}, #{stepId}, #{key}, #{hash}, #{reservationId}, 'RESERVED', #{target}, #{generation},
                #{retry}, #{input}, #{authorizationId}, #{policyGeneration})
            """)
    int reserve(@Param("requestId") long requestId, @Param("stepId") long stepId, @Param("key") String key,
            @Param("hash") String hash, @Param("reservationId") long reservationId, @Param("target") String target,
            @Param("generation") int generation, @Param("retry") int retry, @Param("input") String input,
            @Param("authorizationId") Long authorizationId, @Param("policyGeneration") long policyGeneration);

    @Update("""
            UPDATE provider_operation SET provider_request_id = COALESCE(provider_request_id, #{providerRequestId}),
                provider_state = #{state}
            WHERE id = #{id} AND logical_target IS NOT NULL
              AND (provider_request_id IS NULL OR provider_request_id = #{providerRequestId})
            """)
    int observed(@Param("id") long id, @Param("providerRequestId") String providerRequestId,
            @Param("state") String state);

    @Update("""
            UPDATE provider_operation SET evidence_hash = #{hash}, evidence_json = #{json},
                execution_basis = #{basis}, basis_sha256 = #{basisHash}
            WHERE id = #{id} AND logical_target IS NOT NULL AND evidence_hash IS NULL AND execution_basis IS NULL
            """)
    int saveEvidence(@Param("id") long id, @Param("hash") String hash, @Param("json") String json,
            @Param("basis") String basis, @Param("basisHash") String basisHash);

    @Insert("""
            INSERT INTO production_effect_verdict (operation_id, result_sha256, revision_sha256, policy_generation,
                reviewer, outcome, detail_sha256)
            VALUES (#{v.operationId}, #{v.resultSha256}, #{v.revisionSha256}, #{v.policyGeneration}, #{v.reviewer},
                #{v.outcome}, #{v.detailSha256})
            """)
    int insertVerdict(@Param("v") Verdict verdict);

    @Select("""
            SELECT id, operation_id, result_sha256, revision_sha256, policy_generation, reviewer, outcome, detail_sha256
            FROM production_effect_verdict
            WHERE operation_id = #{operationId} AND result_sha256 = #{result} AND revision_sha256 = #{revision}
              AND policy_generation = #{policy} AND reviewer = #{reviewer}
            """)
    Verdict verdict(@Param("operationId") long operationId, @Param("result") String result,
            @Param("revision") String revision, @Param("policy") long policy, @Param("reviewer") String reviewer);

    @Select("""
            SELECT EXISTS(SELECT 1 FROM production_media_item WHERE production_request_id = #{requestId}
                AND kind = 'PROFILE' AND BINARY input_sha256 = BINARY SHA2(input_json,256)
                AND BINARY JSON_VALUE(input_json,'$.prompts.expertPrompts.version') IN (BINARY 'ifnova-expert-prompts-8-1', BINARY 'ifnova-expert-prompts-8-2'))
            """)
    boolean scoredV8(long requestId);

    @Select("""
            SELECT CAST(JSON_VALUE(details_json, '$.score') AS SIGNED)
            FROM audit_event WHERE entity_type = 'production_effect_grade' AND entity_id = #{verdictId}
                AND actor_type = 'SYSTEM' AND action = 'V8_EFFECT_QUALITY'
            ORDER BY id LIMIT 1
            """)
    Integer grade(long verdictId);

    @Select("""
            SELECT v.operation_id, JSON_VALUE(a.details_json, '$.evidence') AS evidence,
                   v.detail_sha256 FROM production_effect_verdict v
            JOIN provider_operation p ON p.id = v.operation_id
            JOIN audit_event a ON a.entity_type = 'production_effect_grade' AND a.entity_id = CAST(v.id AS CHAR)
                AND a.actor_type = 'SYSTEM' AND a.action = 'V8_EFFECT_QUALITY'
            WHERE p.production_request_id = #{requestId} AND p.production_step_id = #{stepId}
                AND p.logical_target = #{target} AND p.input_generation = #{generation}
                AND p.status = 'SETTLED' AND p.receipt_outcome = 'RESULT_ADOPTED' AND p.applied_at IS NOT NULL
                AND v.outcome = 'PASS' AND v.revision_sha256 = #{revision} AND v.policy_generation = #{policy}
                AND v.reviewer = #{reviewer} AND p.input_sha256 = #{input}
            ORDER BY CAST(JSON_VALUE(a.details_json, '$.score') AS SIGNED) DESC, p.retry_no ASC
            """)
    java.util.List<Rated> rankedQuality(long requestId, long stepId, String target, int generation,
            String revision, long policy, String reviewer, String input);
    record Rated(long operationId, String evidence, String detailSha256) {}
}
