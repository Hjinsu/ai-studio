package com.aistudio.production.api;

import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.aistudio.production.contract.MediaStore.Attempt;
import com.aistudio.production.contract.MediaStore.FileIdentity;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.media.storage.WorkspaceMediaStore;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@EnableScheduling
@ConditionalOnWebApplication
@ConditionalOnProperty(name = "ai-studio.mybox.enabled", havingValue = "true")
class MyboxDelivery {
    private static final String ELIGIBLE = """
            FROM production_request p
            JOIN content c ON c.id = p.content_id AND c.channel_id = p.channel_id
            JOIN content_run r ON r.id = p.run_id AND r.content_id = c.id
                AND r.content_revision_id = c.current_revision_id
            JOIN channel ch ON ch.id = p.channel_id
            JOIN production_script_approval a ON a.production_request_id = p.id
            WHERE p.status = 'SUCCEEDED' AND r.status = 'SUCCEEDED' AND c.status <> 'ARCHIVED'
                AND p.pipeline_version = 'v2-media-3' AND p.created_at >= ?
                AND EXISTS (SELECT 1 FROM production_step qc WHERE qc.production_request_id = p.id
                    AND qc.stage = 'QC' AND qc.status = 'SUCCEEDED')
            """;
    private final JdbcTemplate jdbc;
    private final MediaReadMapper media;
    private final JsonMapper json;
    private final WorkspaceMediaStore storage;
    private final Path token;
    private final String rootId;
    private final Timestamp start;

    record View(String status, String remoteId, String remoteBytes) {}
    record Target(long request, long revision, long channel, long content, long run, String scriptSha,
            String month) {}
    record Delivery(long revision, long asset, String sha, String root, String folder) {}

    MyboxDelivery(JdbcTemplate jdbc, MediaReadMapper media, JsonMapper json,
            @Value("${ai-studio.production.media.storage-root}") String storageRoot,
            @Value("${ai-studio.mybox.token-file}") String token,
            @Value("${ai-studio.mybox.root-id}") String rootId,
            @Value("${ai-studio.mybox.enrolled-after}") String start) throws IOException {
        if (rootId.isBlank() || rootId.length() > 128) {
            throw new IllegalArgumentException("Approved MYBOX root ID is required");
        }
        this.jdbc = jdbc;
        this.media = media;
        this.json = json;
        this.storage = new WorkspaceMediaStore(Path.of(storageRoot));
        this.token = Path.of(token);
        this.rootId = rootId;
        this.start = Timestamp.from(Instant.parse(start));
    }

    View status(long id) {
        return jdbc.query("""
                SELECT status, remote_id, remote_bytes FROM production_mybox_delivery WHERE production_request_id = ?
                """, (rs, n) -> new View(rs.getString(1), rs.getString(2), rs.getString(3)), id)
                .stream().findFirst().orElse(new View("WAITING", null, null));
    }

    @Scheduled(fixedDelayString = "${ai-studio.mybox.poll-ms:60000}", initialDelay = 10000)
    void process() {
        var ids = jdbc.queryForList("SELECT p.id " + ELIGIBLE + """
                AND NOT EXISTS (SELECT 1 FROM production_mybox_delivery d WHERE d.production_request_id = p.id
                    AND (d.status IN ('DELIVERED', 'INELIGIBLE')
                         OR d.updated_at > UTC_TIMESTAMP(6) - INTERVAL 5 MINUTE))
                ORDER BY p.id LIMIT 10
                """, Long.class, start);
        for (long id : ids) {
            try {
                deliver(id);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception failed) {
                // Signed transfer URLs, PATs, and provider response bodies are never logged.
                LoggerFactory.getLogger(MyboxDelivery.class).warn("MYBOX delivery {} deferred ({})", id,
                        failed.getClass().getSimpleName());
            }
        }
    }

    private void deliver(long id) throws IOException, InterruptedException {
        var target = target(id);
        if (target == null) {
            return;
        }
        var assets = media.list(id);
        var video = single(assets, Role.MP4);
        if (video == null || !"video/mp4".equals(video.mimeType())) {
            return;
        }
        jdbc.update("""
                INSERT IGNORE INTO production_mybox_delivery
                    (production_request_id,revision_id,asset_id,sha256,root_id,status,updated_at)
                VALUES (?,?,?,?,?,'RETRYABLE',UTC_TIMESTAMP(6))
                """, id, target.revision(), video.id(), video.sha256(), rootId);
        var row = jdbc.query("""
                SELECT revision_id,asset_id,sha256,root_id,folder_id
                FROM production_mybox_delivery WHERE production_request_id=?
                """, (rs,n) -> new Delivery(rs.getLong(1),rs.getLong(2),rs.getString(3),rs.getString(4),
                        rs.getString(5)), id).getFirst();
        if (row.revision() != target.revision() || row.asset() != video.id() || !row.sha().equals(video.sha256())
                || !row.root().equals(rootId)) {
            return;
        }
        if (!approved(target, video, assets)) {
            state(id, "INELIGIBLE");
            return;
        }
        boolean pending = row.folder() != null;
        state(id, pending ? "VERIFY_PENDING" : "RETRYABLE");
        try {
            if (!Files.isRegularFile(token, LinkOption.NOFOLLOW_LINKS) || Files.size(token) > 2048) {
                state(id, "AUTH_REQUIRED");
                return;
            }
            String pat = Files.readString(token).strip();
            if (!pat.matches("mbx_pat_[!-~]+")) {
                state(id, "AUTH_REQUIRED");
                return;
            }
            var client = new MyboxClient(json, pat);
            if (!rootId.equals(client.rootFolder("AI-Studio"))) {
                state(id, "AUTH_REQUIRED");
                return;
            }
            var folder = row.folder();
            if (folder == null) {
                folder = client.folder(rootId, Long.toString(target.channel()));
                folder = client.folder(folder, target.month());
                folder = client.folder(folder, Long.toString(target.content()));
            }
            String name = "final-" + video.sha256() + ".mp4";
            var found = client.findVerified(folder, name, video.byteLength(), video.sha256());
            if (found == null && !pending && target.equals(target(id))) {
                try (var source = open(target, video)) {
                    var upload = client.prepareUpload(folder, name, video.byteLength(), source);
                    if (!target.equals(target(id))) {
                        return;
                    }
                    // Commit before sending bytes. A restart or a timeout can only reconcile this upload.
                    if (jdbc.update("""
                            UPDATE production_mybox_delivery SET folder_id=?,status='VERIFY_PENDING',updated_at=UTC_TIMESTAMP(6)
                            WHERE production_request_id=? AND status='RETRYABLE'
                            """, folder, id) != 1) {
                        return;
                    }
                    client.upload(upload);
                }
                found = client.findVerified(folder, name, video.byteLength(), video.sha256());
            }
            if (found != null) {
                jdbc.update("""
                        UPDATE production_mybox_delivery SET folder_id=?,remote_id=?,remote_bytes=?,status='DELIVERED',
                            updated_at=UTC_TIMESTAMP(6) WHERE production_request_id=?
                        """, folder, found.id(), found.bytes(), id);
            }
        } catch (MyboxClient.Rejected remote) {
            if (remote.status == 401 || remote.status == 403) {
                state(id, "AUTH_REQUIRED");
            }
            throw remote;
        }
    }

    private boolean approved(Target target, MediaReadMapper.Asset video, List<MediaReadMapper.Asset> assets)
            throws IOException {
        var manifest = single(assets, Role.MANIFEST);
        var report = single(assets, Role.QC_REPORT);
        if (manifest == null || report == null) {
            return false;
        }
        return passesReview(target.scriptSha(), video.sha256(), metadata(target, manifest), metadata(target, report));
    }

    static boolean passesReview(String scriptSha, String mp4Sha, JsonNode entry, JsonNode report) {
        var vision = entry.path("finalVision");
        return report.path("pass").isBoolean() && report.path("pass").asBoolean(false)
                && scriptSha.equals(entry.path("scriptSha256").asText())
                && mp4Sha.equals(entry.path("mp4Sha256").asText())
                && mp4Sha.equals(vision.path("input").path("mediaSha256").asText())
                && "QC".equals(vision.path("input").path("stage").asText())
                && "FINAL".equals(vision.path("input").path("kind").asText())
                && "PASS".equals(vision.path("result").path("verdict").asText());
    }

    private JsonNode metadata(Target target, MediaReadMapper.Asset item) throws IOException {
        if (item.byteLength() > 1024 * 1024) {
            throw new IOException("MYBOX metadata exceeded limit");
        }
        try (var channel = open(target, item)) {
            return json.readTree(Channels.newInputStream(channel));
        }
    }

    private FileChannel open(Target target, MediaReadMapper.Asset item) throws IOException {
        var attempt = new Attempt(target.channel(), target.content(), target.run(), item.itemId(), item.attemptNo());
        if (!attempt.relativePath(item.role()).equals(item.relativePath())) {
            throw new IOException("MYBOX asset path differs");
        }
        return storage.openVerified(attempt, item.role(), new FileIdentity(item.byteLength(), item.sha256()));
    }

    private Target target(long id) {
        return jdbc.query("""
                SELECT p.id,c.current_revision_id,p.channel_id,p.content_id,p.run_id,a.body_sha256,ch.timezone,r.finished_at
                """ + ELIGIBLE + " AND p.id=?", (rs,n) -> new Target(rs.getLong(1),rs.getLong(2),rs.getLong(3),
                        rs.getLong(4),rs.getLong(5),rs.getString(6),
                        DateTimeFormatter.ofPattern("uuuu-MM").withZone(ZoneId.of(rs.getString(7)))
                                .format(rs.getTimestamp(8).toInstant())), start, id).stream().findFirst().orElse(null);
    }

    private static MediaReadMapper.Asset single(List<MediaReadMapper.Asset> assets, Role role) {
        var found = assets.stream().filter(asset -> asset.role() == role && "ADOPTED".equals(asset.adoption())).toList();
        return found.size() == 1 ? found.getFirst() : null;
    }

    private void state(long id, String state) {
        jdbc.update("UPDATE production_mybox_delivery SET status=?,updated_at=UTC_TIMESTAMP(6) WHERE production_request_id=?",
                state, id);
    }
}
