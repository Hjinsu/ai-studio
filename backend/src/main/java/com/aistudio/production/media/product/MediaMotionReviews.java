package com.aistudio.production.media.product;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.aistudio.audit.AuditService;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.MediaStore;
import com.aistudio.production.media.storage.WorkspaceMediaStore;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.db.LockRetryingTransactions;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
public class MediaMotionReviews {
    public static final String HOLD_CODE = "MEDIA_SUBJECT_MOTION_REVIEW_REQUIRED";

    public record Scene(String sceneId, String assetId, String assetSha256, String direction,
            String visualDescription, String failureCode) {}
    public record Review(String sourceSha256, List<Scene> scenes, Map<String, String> approvals) {}

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final AuditService audit;
    private final LockRetryingTransactions transactions;
    private final MediaCueReviews cueReviews;
    private final String storageRoot;

    MediaMotionReviews(JdbcTemplate jdbc, JsonMapper json, AuditService audit,
            LockRetryingTransactions transactions, MediaCueReviews cueReviews,
            @Value("${ai-studio.production.media.storage-root:}") String storageRoot) {
        this.jdbc = jdbc;
        this.json = json;
        this.audit = audit;
        this.transactions = transactions;
        this.cueReviews = cueReviews;
        this.storageRoot = storageRoot;
    }

    Review pending(StepOwner owner, String hash, List<Scene> scenes) {
        return transactions.execute(() -> {
            var ids = jdbc.queryForList("""
                    SELECT r.id FROM production_request r JOIN production_step s ON s.production_request_id = r.id
                    WHERE r.id = ? AND s.id = ? AND r.pipeline_version IN ('v2-media-2', 'v2-media-3') AND s.stage = 'RENDER'
                      AND s.status = 'RUNNING' AND r.cancel_requested_at IS NULL AND r.lease_epoch = ?
                      AND BINARY r.lease_owner = BINARY ? AND r.lease_until > UTC_TIMESTAMP(6) FOR UPDATE
                    """, Long.class, owner.requestId(), owner.stepId(), owner.leaseEpoch(), owner.leaseOwner());
            if (ids.isEmpty()) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            }
            var current = read(owner.requestId());
            if (current != null && current.sourceSha256().equals(hash)) {
                return current;
            }
            String encoded = json.writeValueAsString(scenes);
            if (current == null) {
                jdbc.update("""
                        INSERT INTO production_media_motion_review
                            (production_request_id, source_sha256, scenes_json, approvals_json) VALUES (?, ?, ?, '{}')
                        """, owner.requestId(), hash, encoded);
            } else {
                jdbc.update("""
                        UPDATE production_media_motion_review SET source_sha256 = ?, scenes_json = ?, approvals_json = '{}'
                        WHERE production_request_id = ?
                        """, hash, encoded, owner.requestId());
            }
            return new Review(hash, scenes, Map.of());
        });
    }

    public Review get(long requestId, long actor) {
        cueReviews.requireOwner(requestId, actor, false);
        var review = read(requestId);
        if (review == null) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        return review;
    }

    public Review approve(long requestId, long actor, String hash, String sceneId, String reason) {
        return transactions.execute(() -> {
            cueReviews.requireOwner(requestId, actor, true);
            var review = read(requestId);
            if (review == null || !review.sourceSha256().equals(hash)) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            var scene = review.scenes().stream().filter(value -> value.sceneId().equals(sceneId)).findFirst()
                    .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_CONFLICT));
            requireCurrentAsset(requestId, scene);
            var previous = review.approvals().get(sceneId);
            if (previous != null) {
                if (previous.equals(reason)) {
                    return review;
                }
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            var waiting = jdbc.queryForList("""
                    SELECT s.id FROM production_request r JOIN production_step s ON s.production_request_id = r.id
                    WHERE r.id = ? AND r.status = 'RUNNING' AND r.cancel_requested_at IS NULL AND r.lease_owner IS NULL
                      AND s.stage = 'RENDER' AND s.status = 'RETRY_WAIT' AND s.last_error_code = ?
                    """, Long.class, requestId, HOLD_CODE);
            if (waiting.isEmpty()) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            }
            var approvals = new HashMap<>(review.approvals());
            approvals.put(sceneId, reason);
            if (approvals.size() == review.scenes().size()) {
                for (var earlier : review.scenes()) {
                    if (!earlier.sceneId().equals(sceneId)) {
                        requireCurrentAsset(requestId, earlier);
                    }
                }
                cueReviews.resumeRender(requestId, HOLD_CODE);
            }
            jdbc.update("UPDATE production_media_motion_review SET approvals_json = ? WHERE production_request_id = ?",
                    json.writeValueAsString(approvals), requestId);
            audit.record(AuditService.Actor.admin(actor), "MEDIA_MOTION_APPROVE", "PRODUCTION_REQUEST", requestId,
                    Map.of("sourceSha256", hash, "sceneId", sceneId, "assetId", scene.assetId(),
                            "assetSha256", scene.assetSha256(), "reason", reason));
            return new Review(hash, review.scenes(), Map.copyOf(approvals));
        });
    }

    private void requireCurrentAsset(long requestId, Scene scene) {
        var assets = jdbc.query("""
                SELECT r.channel_id, r.content_id, r.run_id, a.item_id, a.attempt_no, a.byte_length, a.relative_path
                FROM production_media_asset a JOIN production_media_item i ON i.id = a.item_id
                JOIN production_request r ON r.id = i.production_request_id
                WHERE i.production_request_id = ? AND i.kind = 'IMAGE' AND SUBSTRING_INDEX(i.target_key, '@', 1) = ?
                  AND i.state = 'APPLIED' AND a.state = 'FINAL' AND a.attempt_no = i.attempt_no
                  AND a.role = 'NORMALIZED_VIDEO' AND a.id = ? AND a.sha256 = ?
                """, (rs, row) -> new ReviewAsset(new MediaStore.Attempt(rs.getLong(1), rs.getLong(2), rs.getLong(3),
                        rs.getLong(4), rs.getInt(5)), rs.getLong(6), rs.getString(7)),
                requestId, "video:" + scene.sceneId(), Long.parseLong(scene.assetId()), scene.assetSha256());
        if (assets.size() != 1 || storageRoot.isBlank()) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
        }
        var asset = assets.getFirst();
        var role = MediaStore.Role.NORMALIZED_VIDEO;
        if (!asset.attempt().relativePath(role).equals(asset.relativePath())) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
        }
        try (var verified = new WorkspaceMediaStore(Path.of(storageRoot)).openVerified(asset.attempt(), role,
                new MediaStore.FileIdentity(asset.bytes(), scene.assetSha256()))) {
            // Verification checks the file content before the approval is recorded.
        } catch (IOException | IllegalArgumentException e) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
        }
    }

    private record ReviewAsset(MediaStore.Attempt attempt, long bytes, String relativePath) {}

    Review read(long requestId) {
        return jdbc.query("""
                SELECT source_sha256, scenes_json, approvals_json FROM production_media_motion_review
                WHERE production_request_id = ?
                """, (rs, row) -> new Review(rs.getString(1),
                        json.readValue(rs.getString(2), new TypeReference<List<Scene>>() {}),
                        json.readValue(rs.getString(3), new TypeReference<Map<String, String>>() {})), requestId)
                .stream().findFirst().orElse(null);
    }
}
