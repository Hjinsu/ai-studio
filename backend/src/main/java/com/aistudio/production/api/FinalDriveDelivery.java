package com.aistudio.production.api;

import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HexFormat;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aistudio.production.contract.MediaStore.Attempt;
import com.aistudio.production.contract.MediaStore.FileIdentity;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.ProductionStatus;
import com.aistudio.production.media.storage.WorkspaceMediaStore;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;

@Service
class FinalDriveDelivery {
    record Status(String state, String revisionId, String assetId, String cloudSync, String error) {}
    private record Revision(long id, String timezone) {}
    private record Approval(long revision, long asset, String sha256, String month, String status, String error) {}

    private final JdbcTemplate jdbc;
    private final ProductionRequestMapper requests;
    private final MediaReadMapper media;
    private final Clock clock;
    private final String sourceRoot;
    private final String driveRoot;
    private final String stagingRoot;

    FinalDriveDelivery(JdbcTemplate jdbc, ProductionRequestMapper requests, MediaReadMapper media, Clock clock,
            @Value("${ai-studio.production.media.storage-root:}") String sourceRoot,
            @Value("${ai-studio.production.drive.root:}") String driveRoot,
            @Value("${ai-studio.production.drive.staging-root:}") String stagingRoot) {
        this.jdbc = jdbc;
        this.requests = requests;
        this.media = media;
        this.clock = clock;
        this.sourceRoot = sourceRoot;
        this.driveRoot = driveRoot;
        this.stagingRoot = stagingRoot;
    }

    Status status(ProductionRequestMapper.Request request) {
        if (driveRoot.isBlank()) {
            return new Status("DISABLED", null, null, null, null);
        }
        Revision revision = revision(request, false);
        var asset = finalAsset(request);
        if (revision == null || asset == null) {
            return new Status("NOT_ELIGIBLE", null, null, null, null);
        }
        return status(revision, asset, approval(request.id()));
    }

    @Transactional
    public Status deliver(long requestId, long actor, long revisionId, long assetId, String sha256,
            boolean confirmCloud) {
        var request = requests.lock(requestId);
        if (request == null || request.requestedBy() != actor) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        Revision revision = revision(request, true);
        var asset = finalAsset(request);
        if (driveRoot.isBlank() || revision == null || asset == null || revision.id() != revisionId
                || asset.id() != assetId || !asset.sha256().equals(sha256)) {
            throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET);
        }
        Approval approval = approval(requestId);
        if (confirmCloud) {
            if (approval == null || !matches(approval, revision, asset)
                    || !("COPIED".equals(approval.status()) || "SYNC_CONFIRMED".equals(approval.status()))) {
                throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET);
            }
            jdbc.update("UPDATE production_drive_delivery SET status = 'SYNC_CONFIRMED' WHERE request_id = ?", requestId);
            return new Status("SYNC_CONFIRMED", Long.toString(revisionId), Long.toString(assetId),
                    "USER_CONFIRMED", null);
        }
        if (approval == null) {
            String month = YearMonth.now(clock.withZone(ZoneId.of(revision.timezone()))).toString();
            jdbc.update("""
                    INSERT INTO production_drive_delivery
                    (request_id, revision_id, asset_id, sha256, approved_by, approved_at, target_month, status)
                    VALUES (?, ?, ?, ?, ?, UTC_TIMESTAMP(6), ?, 'PENDING')
                    """, requestId, revisionId, assetId, sha256, actor, month);
            approval = new Approval(revisionId, assetId, sha256, month, "PENDING", null);
        }
        if (!matches(approval, revision, asset)) {
            throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET);
        }
        var identity = new FileIdentity(asset.byteLength(), sha256);
        var attempt = new Attempt(request.channelId(), request.contentId(), request.runId(),
                asset.itemId(), asset.attemptNo());
        String error = "SOURCE_INVALID";
        try {
            if (sourceRoot.isBlank() || !attempt.relativePath(Role.MP4).equals(asset.relativePath())) {
                throw new IOException("Invalid final video source");
            }
            try (FileChannel source = new WorkspaceMediaStore(Path.of(sourceRoot))
                    .openVerified(attempt, Role.MP4, identity)) {
                error = "DRIVE_COPY_FAILED";
                Path root = directory(Path.of(driveRoot).toAbsolutePath().normalize());
                Path staging = directory(Path.of(stagingRoot).toAbsolutePath().normalize());
                if (stagingRoot.isBlank() || staging.startsWith(root)) {
                    throw new IOException("Staging must be outside Drive");
                }
                Path destination = root;
                for (String name : new String[] {"AI-Studio", Long.toString(request.channelId()),
                        approval.month(), Long.toString(request.contentId()), "rev-" + revisionId}) {
                    Path child = destination.resolve(name);
                    try {
                        Files.createDirectory(child);
                    } catch (java.nio.file.FileAlreadyExistsException ignored) {
                        // Validate existing directories before using them.
                    }
                    destination = directory(child);
                }
                copy(source, staging, destination.resolve("final-" + sha256 + ".mp4"), identity);
            }
            error = null;
        } catch (IOException | IllegalArgumentException ex) {
            // Keep the approved source and any existing destination intact.
        }
        String state = error == null ? ("SYNC_CONFIRMED".equals(approval.status()) ? approval.status() : "COPIED") : "FAILED";
        jdbc.update("UPDATE production_drive_delivery SET status = ?, error_code = ? WHERE request_id = ?",
                state, error, requestId);
        return new Status(state, Long.toString(revisionId), Long.toString(assetId),
                cloudSync(state), error);
    }

    private Revision revision(ProductionRequestMapper.Request request, boolean lock) {
        if (request.status() != ProductionStatus.SUCCEEDED || request.contentId() == null || request.runId() == null) {
            return null;
        }
        return jdbc.query("""
                SELECT r.content_revision_id, ch.timezone
                FROM content c JOIN content_run r ON r.content_id = c.id
                JOIN channel ch ON ch.id = c.channel_id
                WHERE c.id = ? AND r.id = ? AND r.status = 'SUCCEEDED'
                  AND c.status <> 'ARCHIVED' AND c.current_revision_id = r.content_revision_id
                """ + (lock ? " FOR UPDATE" : ""),
                (rs, n) -> new Revision(rs.getLong(1), rs.getString(2)), request.contentId(), request.runId())
                .stream().findFirst().orElse(null);
    }

    private MediaReadMapper.Asset finalAsset(ProductionRequestMapper.Request request) {
        if (request.status() != ProductionStatus.SUCCEEDED) {
            return null;
        }
        var finals = media.list(request.id()).stream()
                .filter(a -> a.role() == Role.MP4 && "video/mp4".equals(a.mimeType())).toList();
        return finals.size() == 1 ? finals.getFirst() : null;
    }

    private Approval approval(long requestId) {
        return jdbc.query("""
                SELECT revision_id, asset_id, sha256, target_month, status, error_code
                FROM production_drive_delivery WHERE request_id = ?
                """, (rs, n) -> new Approval(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6)), requestId).stream().findFirst().orElse(null);
    }

    private static boolean matches(Approval approval, Revision revision, MediaReadMapper.Asset asset) {
        return approval.revision() == revision.id() && approval.asset() == asset.id()
                && approval.sha256().equals(asset.sha256());
    }

    private static Status status(Revision revision, MediaReadMapper.Asset asset, Approval approval) {
        if (approval != null && !matches(approval, revision, asset)) {
            return new Status("NOT_ELIGIBLE", null, null, null, null);
        }
        String state = approval == null ? "AWAITING_APPROVAL" : approval.status();
        return new Status(state, Long.toString(revision.id()), Long.toString(asset.id()),
                cloudSync(state), approval == null ? null : approval.error());
    }

    private static String cloudSync(String state) {
        return switch (state) {
            case "COPIED" -> "UNVERIFIED";
            case "SYNC_CONFIRMED" -> "USER_CONFIRMED";
            default -> null;
        };
    }

    private static Path directory(Path path) throws IOException {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || !path.toRealPath().equals(path)) {
            throw new IOException("Unsafe or unavailable Drive directory");
        }
        return path;
    }

    static void copy(FileChannel source, Path staging, Path destination, FileIdentity identity) throws IOException {
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            verify(destination, identity);
            return;
        }
        if (!Files.getFileStore(staging).equals(Files.getFileStore(destination.getParent()))) {
            throw new IOException("Drive staging requires the same filesystem");
        }
        Path temp = Files.createTempFile(staging, "ai-studio-final-", ".partial");
        try {
            try (var output = FileChannel.open(temp, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                Channels.newInputStream(source).transferTo(Channels.newOutputStream(output));
                output.force(true);
            }
            verify(temp, identity);
            try {
                Files.createLink(destination, temp);
            } catch (FileAlreadyExistsException ignored) {
                // Another delivery has published a file. Adopt it only if the bytes match.
            } catch (UnsupportedOperationException unsupported) {
                throw new IOException("Drive staging cannot publish atomically on this filesystem", unsupported);
            }
            verify(destination, identity);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void verify(Path file, FileIdentity identity) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().equals(file)
                || Files.size(file) != identity.bytes()) {
            throw new IOException("Unexpected Drive file");
        }
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            var digest = MessageDigest.getInstance("SHA-256");
            input.transferTo(new java.security.DigestOutputStream(java.io.OutputStream.nullOutputStream(), digest));
            if (!HexFormat.of().formatHex(digest.digest()).equals(identity.sha256())) {
                throw new IOException("Drive file hash mismatch");
            }
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
