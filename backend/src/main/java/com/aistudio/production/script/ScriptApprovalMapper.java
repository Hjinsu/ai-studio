package com.aistudio.production.script;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface ScriptApprovalMapper {
    /** @param exchange what the script was submitted with; @param reviewer who was asked under which policy */
    record Revision(long id, int revisionNo, String bodySha256, String evidenceSha256, Long causeVerdictId, String state,
            String exchange, String reviewer, String policyVersion) {}

    record Verdict(long id, String decision, String payloadSha256) {}

    String REVISION = "SELECT id, revision_no, body_sha256, evidence_sha256, cause_verdict_id, state, exchange_ref AS "
            + "exchange, reviewer, policy_version FROM production_script_revision WHERE production_request_id = #{requestId}";

    /** Serialises with every other change of the request and proves the caller's lease. */
    @Select("""
            SELECT pipeline_version FROM production_request WHERE id = #{requestId} AND cancel_requested_at IS NULL
                AND BINARY lease_owner = BINARY #{owner} AND lease_epoch = #{epoch}
                AND lease_until > UTC_TIMESTAMP(6) FOR UPDATE
            """)
    String lockOwned(@Param("requestId") long requestId, @Param("owner") String owner, @Param("epoch") long epoch);

    @Select("""
            SELECT COUNT(*) > 0 FROM production_step WHERE id = #{stepId} AND production_request_id = #{requestId}
                AND stage = 'SCRIPT' AND status = 'RUNNING'
            """)
    boolean scriptRunning(@Param("requestId") long requestId, @Param("stepId") long stepId);

    @Select(REVISION + " ORDER BY revision_no DESC LIMIT 1")
    Revision latest(long requestId);

    @Select(REVISION + " AND exchange_ref = #{exchange}")
    Revision byExchange(@Param("requestId") long requestId, @Param("exchange") String exchange);

    @Insert("""
            INSERT INTO production_script_revision (production_request_id, production_step_id, revision_no, body_json,
                body_sha256, evidence_sha256, cause_verdict_id, state, exchange_ref, reviewer, policy_version)
            VALUES (#{requestId}, #{stepId}, #{no}, #{body}, #{hash}, #{evidence}, #{cause}, 'CANDIDATE',
                #{issued.exchange}, #{issued.reviewer}, #{issued.policyVersion})
            """)
    int insertRevision(@Param("requestId") long requestId, @Param("stepId") long stepId, @Param("no") int no,
            @Param("body") String body, @Param("hash") String hash, @Param("evidence") String evidence,
            @Param("cause") Long cause, @Param("issued") ScriptVerdict.Issued issued);

    @Update("UPDATE production_script_revision SET state = #{to} WHERE id = #{id} AND state = #{from}")
    int move(@Param("id") long id, @Param("from") String from, @Param("to") String to);

    @Select("""
            SELECT id, decision, payload_sha256 FROM production_script_verdict
            WHERE script_revision_id = #{revisionId} AND policy_version = #{policy} AND reviewer = #{reviewer}
            """)
    Verdict verdict(@Param("revisionId") long revisionId, @Param("policy") String policy,
            @Param("reviewer") String reviewer);

    @Select("""
            SELECT id, decision, payload_sha256 FROM production_script_verdict WHERE script_revision_id = #{revisionId}
                AND decision = 'REVISION_REQUIRED'
            """)
    Verdict revisionVerdict(long revisionId);

    @Insert("""
            INSERT INTO production_script_verdict (script_revision_id, policy_version, reviewer, decision, score,
                payload_json, payload_sha256)
            VALUES (#{revisionId}, #{policy}, #{reviewer}, #{decision}, #{score}, #{json}, #{hash})
            """)
    int insertVerdict(@Param("revisionId") long revisionId, @Param("policy") String policy,
            @Param("reviewer") String reviewer, @Param("decision") String decision, @Param("score") int score,
            @Param("json") String json, @Param("hash") String hash);

    @Insert("""
            INSERT INTO production_script_approval (production_request_id, script_revision_id, verdict_id, body_sha256)
            VALUES (#{requestId}, #{revisionId}, #{verdictId}, #{hash})
            """)
    int approve(@Param("requestId") long requestId, @Param("revisionId") long revisionId,
            @Param("verdictId") long verdictId, @Param("hash") String hash);

    @Select("SELECT body_sha256 FROM production_script_approval WHERE production_request_id = #{requestId}")
    String approved(long requestId);

    record History(int revisionNo, String state, String scriptHash, String reviewer, String decision, Integer score,
            String verdictJson) {}

    @Select("SELECT body_json FROM production_script_revision WHERE id = #{id}")
    String body(long id);

    @Select("""
            SELECT payload_json FROM production_script_verdict
            WHERE script_revision_id = #{revisionId} AND decision <> 'NOT_APPLIED' ORDER BY id DESC LIMIT 1
            """)
    String decidingVerdict(long revisionId);

    @Select("""
            SELECT r.revision_no, r.state, r.body_sha256 AS script_hash, v.reviewer, v.decision, v.score,
                   v.payload_json AS verdict_json
            FROM production_script_revision r LEFT JOIN production_script_verdict v ON v.script_revision_id = r.id
            WHERE r.production_request_id = #{requestId} ORDER BY r.revision_no, v.id
            """)
    java.util.List<History> history(long requestId);

    record Fallback(long revisionId, long verdictId, String exchange, String state, String scriptJson,
            String scriptHash, String verdictJson) {}

    @Select("""
            SELECT r.id AS revision_id, v.id AS verdict_id, r.exchange_ref AS exchange, r.state,
                   r.body_json AS script_json, r.body_sha256 AS script_hash, v.payload_json AS verdict_json
            FROM production_script_revision r JOIN production_script_verdict v
                ON v.script_revision_id = r.id AND v.policy_version = r.policy_version AND v.reviewer = r.reviewer
            WHERE r.production_request_id = #{requestId} AND r.production_step_id = #{stepId}
                AND r.policy_version = 'script-verdict-3' AND r.evidence_sha256 = #{evidence}
                AND r.state IN ('SUPERSEDED', 'HOLD_HUMAN')
                AND v.decision IN ('REVISION_REQUIRED', 'HOLD_HUMAN')
            ORDER BY v.score DESC, r.revision_no ASC
            """)
    java.util.List<Fallback> fallbacks(@Param("requestId") long requestId, @Param("stepId") long stepId,
            @Param("evidence") String evidence);

    @Select("SELECT COUNT(cause_verdict_id) FROM production_script_revision WHERE production_request_id = #{requestId}")
    int revisions(long requestId);
}
