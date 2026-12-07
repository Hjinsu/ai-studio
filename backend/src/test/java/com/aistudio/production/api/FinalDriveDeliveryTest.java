package com.aistudio.production.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aistudio.production.contract.MediaStore.FileIdentity;

class FinalDriveDeliveryTest {
    @TempDir Path workspace;

    @Test
    void copiesVerifiedBytesOnceAndNeverOverwritesAConflict() throws Exception {
        String fixture = System.getenv("AI_STUDIO_SYNTHETIC_MP4");
        Path sourcePath = fixture == null
                ? Files.write(workspace.resolve("source.mp4"), new byte[] {1, 2, 3, 4})
                : Path.of(fixture);
        byte[] bytes = Files.readAllBytes(sourcePath);
        var identity = new FileIdentity(bytes.length, HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(bytes)));
        Path staging = Files.createDirectory(workspace.resolve("staging")).toRealPath();
        Path drive = Files.createDirectory(workspace.resolve("drive")).toRealPath();
        Path target = drive.resolve("final.mp4");

        try (var source = FileChannel.open(sourcePath)) {
            FinalDriveDelivery.copy(source, staging, target, identity);
        }
        assertThat(Files.readAllBytes(target)).isEqualTo(bytes);
        var initialTime = Files.getLastModifiedTime(target);
        try (var source = FileChannel.open(sourcePath)) {
            FinalDriveDelivery.copy(source, staging, target, identity);
            assertThat(source.position()).isZero();
        }
        assertThat(Files.getLastModifiedTime(target)).isEqualTo(initialTime);

        byte[] conflict = bytes.clone();
        conflict[0] ^= 1;
        Files.write(target, conflict);
        try (var source = FileChannel.open(sourcePath)) {
            assertThatThrownBy(() -> FinalDriveDelivery.copy(source, staging, target, identity))
                    .isInstanceOf(IOException.class);
        }
        assertThat(Files.readAllBytes(target)).isEqualTo(conflict);
        assertThat(Files.readAllBytes(sourcePath)).isEqualTo(bytes);
        try (var entries = Files.list(staging)) {
            assertThat(entries).isEmpty();
        }
    }
}
