package com.aistudio.production.media.product;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.aistudio.audit.AuditService;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.db.LockRetryingTransactions;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
public class MediaCueReviews {
    public record Cue(String key, String sceneId, String category, int fromMs, int toMs, String previewAssetId) {}
    public record Review(String sourceSha256, List<Cue> cues, Map<String, Integer> positions) {}

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final AuditService audit;
    private final LockRetryingTransactions transactions;

    MediaCueReviews(JdbcTemplate jdbc, JsonMapper json, AuditService audit, LockRetryingTransactions transactions) {
        this.jdbc = jdbc;
        this.json = json;
        this.audit = audit;
        this.transactions = transactions;
    }

    Review pending(StepOwner owner, String hash, List<Cue> cues) {
        return transactions.execute(() -> {
            var valid = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM production_request r JOIN production_step s ON s.production_request_id = r.id
                    WHERE r.id = ? AND s.id = ? AND r.pipeline_version IN ('v2-media-2', 'v2-media-3') AND s.stage = 'RENDER'
                      AND s.status = 'RUNNING' AND r.cancel_requested_at IS NULL AND r.lease_epoch = ?
                      AND BINARY r.lease_owner = BINARY ? AND r.lease_until > UTC_TIMESTAMP(6) FOR UPDATE
                    """, Integer.class, owner.requestId(), owner.stepId(), owner.leaseEpoch(), owner.leaseOwner());
            if (valid == null || valid != 1) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            }
            var existing = read(owner.requestId());
            if (existing == null) {
                jdbc.update("""
                        INSERT INTO production_media_cue_review (production_request_id, source_sha256, pending_json)
                        VALUES (?, ?, ?)
                        """, owner.requestId(), hash, json.writeValueAsString(cues));
                return new Review(hash, cues, null);
            }
            return existing;
        });
    }

    public Review get(long requestId, long actor) {
        requireOwner(requestId, actor, false);
        return read(requestId);
    }

    public Review approve(long requestId, long actor, String hash, Map<String, Integer> positions) {
        return transactions.execute(() -> {
            requireOwner(requestId, actor, true);
            var review = read(requestId);
            if (review == null || !review.sourceSha256().equals(hash)) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            if (review.positions() != null) {
                if (review.positions().equals(positions)) {
                    return review;
                }
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            if (positions.size() != review.cues().size() || review.cues().stream().anyMatch(cue -> {
                Integer at = positions.get(cue.key());
                return at == null || at < cue.fromMs() || at > cue.toMs();
            })) {
                throw ApiException.validation("positions", "Choose a position inside each cue's scene.");
            }
            resumeRender(requestId, "MEDIA_CUE_REVIEW_REQUIRED");
            jdbc.update("UPDATE production_media_cue_review SET positions_json = ? WHERE production_request_id = ?",
                    json.writeValueAsString(positions), requestId);
            audit.record(AuditService.Actor.admin(actor), "MEDIA_CUE_APPROVE", "PRODUCTION_REQUEST", requestId,
                    Map.of("sourceSha256", hash, "positions", positions));
            return new Review(hash, review.cues(), Map.copyOf(positions));
        });
    }

    void resumeRender(long requestId, String code) {
        if (jdbc.update("""
                    UPDATE production_step s JOIN production_request r ON r.id = s.production_request_id
                    SET s.last_error_code = NULL, s.retry_at = NULL, s.attempts = GREATEST(s.attempts - 1, 0)
                    WHERE r.id = ? AND r.status = 'RUNNING' AND r.cancel_requested_at IS NULL AND r.lease_owner IS NULL
                      AND s.stage = 'RENDER' AND s.status = 'RETRY_WAIT' AND s.last_error_code = ?
                    """, requestId, code) != 1) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
        }
    }

    Review read(long id) {
        return jdbc.query("""
                SELECT source_sha256, pending_json, positions_json
                FROM production_media_cue_review WHERE production_request_id = ?
                """, (rs, row) -> {
                    var positions = rs.getString(3);
                    return new Review(rs.getString(1), json.readValue(rs.getString(2), new TypeReference<List<Cue>>() {}),
                            positions == null ? null : json.readValue(positions, new TypeReference<Map<String, Integer>>() {}));
                }, id).stream().findFirst().orElse(null);
    }

    void requireOwner(long request, long actor, boolean lock) {
        var ids = jdbc.queryForList("""
                SELECT id FROM production_request WHERE id = ? AND requested_by = ? AND pipeline_version IN ('v2-media-2', 'v2-media-3')
                """ + (lock ? " FOR UPDATE" : ""), Long.class, request, actor);
        if (ids.isEmpty()) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
    }
}
