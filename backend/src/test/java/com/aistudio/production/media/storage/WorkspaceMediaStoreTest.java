package com.aistudio.production.media.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aistudio.production.contract.MediaStore.Attempt;
import com.aistudio.production.contract.MediaStore.Role;

class WorkspaceMediaStoreTest {
    @TempDir
    Path root;

    @Test
    void onlyTheLockedAttemptCanReclaimItsPartialWhileOtherFilesRemainIntact() throws Exception {
        var store = new WorkspaceMediaStore(root.toRealPath());
        var competingStore = new WorkspaceMediaStore(root.toRealPath());
        var attempt = new Attempt(1, 2, 3, 4, 1);
        var otherAttempt = new Attempt(1, 2, 3, 4, 2);
        var otherRequest = new Attempt(1, 2, 5, 6, 1);
        var role = Role.MP4;
        byte[] bytes = {1, 2};
        for (var other : new Attempt[] {otherAttempt, otherRequest}) {
            store.stage(other, role, new ByteArrayInputStream(bytes), bytes.length);
        }
        var writerStarted = new CountDownLatch(1);
        var finishWriting = new CountDownLatch(1);
        try (var workers = Executors.newSingleThreadExecutor()) {
            var writer = workers.submit(() -> store.tryWithStagingLock(attempt, () ->
                    store.stage(attempt, role, new ByteArrayInputStream(bytes) {
                        @Override
                        public int read(byte[] buffer) throws IOException {
                            if (pos == 1) {
                                writerStarted.countDown();
                                try {
                                    if (!finishWriting.await(10, TimeUnit.SECONDS)) {
                                        throw new IOException("Test writer timed out");
                                    }
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                    throw new IOException(e);
                                }
                            }
                            return super.read(buffer, 0, 1);
                        }
                    }, bytes.length)));
            try {
                assertThat(writerStarted.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(competingStore.tryWithStagingLock(attempt, () -> {
                    competingStore.discardUnregisteredPartial(attempt, role);
                    return true;
                })).isEmpty();
                assertThat(Files.readAllBytes(partial(attempt, role))).containsExactly(1);
            } finally {
                finishWriting.countDown();
            }
            assertThat(writer.get(10, TimeUnit.SECONDS)).isPresent();
        }
        assertThat(Files.readAllBytes(partial(attempt, role))).isEqualTo(bytes);
        assertThat(competingStore.tryWithStagingLock(attempt, () -> {
            competingStore.discardUnregisteredPartial(attempt, role);
            return true;
        })).contains(true);
        assertThat(partial(attempt, role)).doesNotExist();
        assertThat(Files.readAllBytes(partial(otherAttempt, role))).isEqualTo(bytes);
        assertThat(Files.readAllBytes(partial(otherRequest, role))).isEqualTo(bytes);
    }

    @Test
    void recoveryPreservesFinalAndItsLeftoverStagingLink() throws Exception {
        var store = new WorkspaceMediaStore(root.toRealPath());
        var attempt = new Attempt(1, 2, 3, 4, 1);
        var role = Role.MP4;
        byte[] bytes = {1, 2};
        var identity = store.stage(attempt, role, new ByteArrayInputStream(bytes), bytes.length);
        var target = root.resolve(attempt.relativePath(role));
        Files.createLink(target, partial(attempt, role)); // stopped after atomic publication
        assertThatThrownBy(() -> store.tryWithStagingLock(attempt, () -> {
            store.discardUnregisteredPartial(attempt, role);
            return true;
        })).isInstanceOf(IOException.class);
        assertThat(Files.isSameFile(target, partial(attempt, role))).isTrue();
        store.commit(attempt, role, identity);
        assertThat(Files.readAllBytes(target)).isEqualTo(bytes);
    }

    private Path partial(Attempt attempt, Role role) {
        var target = root.resolve(attempt.relativePath(role));
        return target.resolveSibling(target.getFileName() + ".partial");
    }

    @Test
    void wrongFinalFileCannotBeOverwrittenAndSameFileCanBeReplayed() throws Exception {
        var store = new WorkspaceMediaStore(root.toRealPath());
        var attempt = new Attempt(1, 2, 3, 4, 1);
        var role = Role.MP4;
        var bytes = "expected".getBytes(StandardCharsets.UTF_8);
        var identity = store.stage(attempt, role, new ByteArrayInputStream(bytes), 32);
        var target = root.resolve(attempt.relativePath(role));
        Files.writeString(target, "injected");
        assertThatThrownBy(() -> store.commit(attempt, role, identity)).isInstanceOf(IOException.class);
        assertThat(Files.readString(target)).isEqualTo("injected");
        Files.delete(target);
        store.commit(attempt, role, identity);
        store.commit(attempt, role, identity);
        assertThat(Files.readAllBytes(target)).isEqualTo(bytes);
    }
}
