package com.aistudio.production.media.process;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;

import com.aistudio.production.contract.MediaProcessRunner;
import com.aistudio.production.media.storage.MediaCleanup;

/** Uses the production Job Object process boundary for opt-in FFmpeg tests. */
public final class ProtectedRenderFixture {
    private ProtectedRenderFixture() {}

    public static MediaProcessRunner windows(Path bins, Path scratch, Path workspace, Path font) throws Exception {
        Path ffmpeg = bins.resolve("ffmpeg.exe");
        Path ffprobe = bins.resolve("ffprobe.exe");
        return new ProtectedMediaProcessRunner(ffmpeg.toString(), hash(ffmpeg), ffprobe.toString(), hash(ffprobe),
                scratch.toString(), workspace.toString(), font.toString(), hash(font), "Noto Sans KR", 600, 30,
                120, 60, "", false, org.mockito.Mockito.mock(MediaCleanup.class));
    }

    private static String hash(Path path) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        try (var in = new DigestInputStream(Files.newInputStream(path), digest)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
