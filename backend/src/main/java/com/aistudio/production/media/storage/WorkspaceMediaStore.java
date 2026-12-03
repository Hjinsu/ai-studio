package com.aistudio.production.media.storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.aistudio.production.contract.MediaStore;

/** Files are kept below a deployment-owned root, with a unique directory per attempt. */
public final class WorkspaceMediaStore implements MediaStore {
    private static final Object COMMIT_LOCK = new Object();
    private static final Map<Path, Thread> STAGING_LOCKS = new ConcurrentHashMap<>();
    private final Path root;

    public WorkspaceMediaStore(Path root) throws IOException {
        this.root = root.toAbsolutePath().normalize();
        requireDirectory(this.root);
    }

    public void verifyPublicationSupport() throws IOException {
        Path temporary = Files.createTempDirectory(root, ".media-readiness-");
        Path source = temporary.resolve("staged");
        Path target = temporary.resolve("asset");
        try {
            Files.writeString(source, "media");
            Files.createLink(target, source);
            if (!Files.isSameFile(source, target)) {
                throw new IOException("Media filesystem did not preserve identity");
            }
        } catch (UnsupportedOperationException ex) {
            throw new IOException("Media filesystem lacks atomic no-replace publication", ex);
        } finally {
            Files.deleteIfExists(target);
            Files.deleteIfExists(source);
            Files.deleteIfExists(temporary);
        }
    }

    @FunctionalInterface
    public interface StagingWork<T> {
        T run() throws IOException;
    }

    /** Serializes cleanup, writing and DB registration for one attempt, including across JVMs. */
    public <T> Optional<T> tryWithStagingLock(Attempt attempt, StagingWork<T> work) throws IOException {
        Path path = assetPath(attempt, Role.MANIFEST, true).resolveSibling(".staging.lock");
        // Avoid opening a second channel for the same OS lock in this JVM. Keep the lock file at a stable path.
        if (STAGING_LOCKS.putIfAbsent(path, Thread.currentThread()) != null) {
            return Optional.empty();
        }
        try (var channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS); var lock = channel.tryLock()) {
            return lock == null ? Optional.empty() : Optional.of(work.run());
        } finally {
            STAGING_LOCKS.remove(path);
        }
    }

    /** Caller holds the staging lock and has verified the lease and absence of a registered bundle. */
    public void discardUnregisteredPartial(Attempt attempt, Role role) throws IOException {
        Path target = assetPath(attempt, role, true);
        Path partial = sibling(target);
        if (STAGING_LOCKS.get(target.resolveSibling(".staging.lock")) != Thread.currentThread()) {
            throw new IllegalStateException("Staging lock is required");
        }
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Cannot confirm that the published media file is absent");
        }
        try {
            if (!Files.readAttributes(partial, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile()) {
                throw new IOException("Invalid staging file");
            }
        } catch (NoSuchFileException absent) {
            return;
        }
        Files.delete(partial);
    }

    @Override
    public FileIdentity stage(Attempt attempt, Role role, InputStream source, long byteLimit) throws IOException {
        if (byteLimit < 1) {
            throw new IllegalArgumentException("Invalid media byte limit");
        }
        Path staged = sibling(assetPath(attempt, role, true));
        MessageDigest hash = sha256();
        long count = 0;
        try (FileChannel channel = FileChannel.open(staged, StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            byte[] buffer = new byte[64 * 1024];
            for (int n; (n = source.read(buffer)) != -1;) {
                if (n > byteLimit - count) {
                    throw new IOException("Media asset exceeds its byte limit");
                }
                count += n;
                hash.update(buffer, 0, n);
                ByteBuffer bytes = ByteBuffer.wrap(buffer, 0, n);
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
            }
            if (count == 0) {
                throw new IOException("Media asset is empty");
            }
            channel.force(true);
        }
        return new FileIdentity(count, HexFormat.of().formatHex(hash.digest()));
    }

    @Override
    public void commit(Attempt attempt, Role role, FileIdentity expected) throws IOException {
        synchronized (COMMIT_LOCK) {
            commitVerified(attempt, role, expected);
        }
    }

    private void commitVerified(Attempt attempt, Role role, FileIdentity expected) throws IOException {
        Path target = assetPath(attempt, role, false);
        Path staged = sibling(target);
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            try (FileChannel ignored = verified(staged, expected)) {
                // The staging file has already been flushed.
            }
            try {
                // Atomic publication without replacement, including across JVMs on the same filesystem.
                Files.createLink(target, staged);
            } catch (FileAlreadyExistsException ignored) {
                // Recovery may have published this input already. Verify the existing target below.
            } catch (UnsupportedOperationException ex) {
                throw new IOException("Media storage cannot publish without replacement", ex);
            }
        }
        try (FileChannel ignored = verified(target, expected)) {
            if (Files.isRegularFile(staged, LinkOption.NOFOLLOW_LINKS) && Files.isSameFile(staged, target)) {
                Files.deleteIfExists(staged);
            }
        }
    }

    @Override
    public FileChannel openVerified(Attempt attempt, Role role, FileIdentity expected) throws IOException {
        return verified(assetPath(attempt, role, false), expected);
    }

    private Path assetPath(Attempt attempt, Role role, boolean createParents) throws IOException {
        Path relative = Path.of(attempt.relativePath(role));
        Path parent = root;
        requireDirectory(parent);
        for (Path part : relative.getParent()) {
            parent = parent.resolve(part);
            if (createParents) {
                try {
                    Files.createDirectory(parent);
                } catch (java.nio.file.FileAlreadyExistsException ignored) {
                    // All traversed directories are validated below.
                }
            }
            requireDirectory(parent);
        }
        return parent.resolve(relative.getFileName());
    }

    private static void requireDirectory(Path path) throws IOException {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || !path.toRealPath().equals(path)) {
            throw new IOException("Unsafe media directory");
        }
    }

    private static Path sibling(Path target) {
        return target.resolveSibling(target.getFileName() + ".partial");
    }

    private static FileChannel verified(Path path, FileIdentity expected) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile() || !path.toRealPath().equals(path)) {
            throw new IOException("Invalid media file");
        }
        if (attributes.size() != expected.bytes()) {
            throw new DamagedMediaException("Media length changed");
        }
        FileChannel channel = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        boolean valid = false;
        try {
            MessageDigest hash = sha256();
            ByteBuffer bytes = ByteBuffer.allocate(64 * 1024);
            long size = 0;
            for (int n; (n = channel.read(bytes)) != -1;) {
                size += n;
                if (size > expected.bytes()) {
                    throw new IOException("Media length changed");
                }
                bytes.flip();
                hash.update(bytes);
                bytes.clear();
            }
            if (size != expected.bytes() || !expected.sha256().equals(HexFormat.of().formatHex(hash.digest()))) {
                throw new DamagedMediaException("Media integrity check failed");
            }
            var after = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!after.isRegularFile() || after.size() != expected.bytes()
                    || !Objects.equals(attributes.fileKey(), after.fileKey())
                    || !attributes.lastModifiedTime().equals(after.lastModifiedTime())
                    || !path.toRealPath().equals(path)) {
                throw new IOException("Media file changed during verification");
            }
            channel.position(0);
            valid = true;
            return channel;
        } finally {
            if (!valid) {
                channel.close();
            }
        }
    }

    /** The file is readable and its content is not the stored one. */
    public static final class DamagedMediaException extends IOException {
        private DamagedMediaException(String message) {
            super(message);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
