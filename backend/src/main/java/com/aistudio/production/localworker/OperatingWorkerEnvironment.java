package com.aistudio.production.localworker;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.core.env.Environment;

import com.aistudio.content.command.CanonicalJson;

final class OperatingWorkerEnvironment {
    private static final String WORKER = "ai-studio.local-worker.";
    private static final String MEDIA = "ai-studio.production.media.";

    private OperatingWorkerEnvironment() {}

    static String fingerprint(Environment config, boolean probeWrites) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (String name : List.of("claude", "codex", "codex-node")) {
            file(config, values, WORKER + "cli." + name);
        }
        file(config, values, MEDIA + "ffmpeg");
        file(config, values, MEDIA + "ffprobe");
        String javaPath = LocalWorkerLauncher.javaPath();
        String javaSha = RealCliFacts.configuredFileSha256(javaPath);
        if (javaSha == null || Runtime.version().feature() != 21) {
            throw new IllegalStateException("Java 21 executable is required");
        }
        values.put("java", List.of(javaPath, javaSha));
        Path exchange = directory(config, "ai-studio.production.worker.exchange-root", true, probeWrites);
        Path scratch = directory(config, MEDIA + "scratch-root", true, probeWrites);
        Path characters = directory(config, MEDIA + "character-reference-root", false, false);
        Path audio = directory(config, MEDIA + "audio-library-root", false, false);
        verifyAssetCatalogs(characters, audio);
        var roots = List.of(exchange, scratch, characters, audio);
        for (Path a : roots) {
            for (Path b : roots) {
                if (a != b && a.startsWith(b)) {
                    throw new IllegalStateException("Worker and asset roots must be separate");
                }
            }
        }
        values.put("roots", roots.stream().map(Path::toString).toList());
        return CanonicalJson.sha256(values);
    }

    private static void verifyAssetCatalogs(Path characters, Path audio) {
        try (var catalogs = Files.find(characters, 3,
                (path, attrs) -> attrs.isRegularFile() && "references.json".equals(path.getFileName().toString()))) {
            if (!readableFile(audio.resolve("library.json")) || catalogs.noneMatch(OperatingWorkerEnvironment::readableFile)) {
                throw new IllegalStateException("The audio or character catalog is unavailable");
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException("The audio or character catalog is unavailable", e);
        }
    }

    private static boolean readableFile(Path path) {
        try {
            return Files.isReadable(path) && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                    && path.equals(path.toRealPath());
        } catch (java.io.IOException e) {
            return false;
        }
    }

    private static void file(Environment config, Map<String, Object> values, String key) {
        String path = config.getProperty(key + "-path", "");
        String expected = config.getProperty(key + "-sha256", "");
        String hash = RealCliFacts.configuredFileSha256(path);
        if (hash == null || !hash.equals(expected)) {
            throw new IllegalStateException("Missing or changed worker file: " + key);
        }
        values.put(key, List.of(path, hash));
    }

    private static Path directory(Environment config, String key, boolean writable, boolean probeWrites) {
        try {
            Path path = Path.of(config.getProperty(key, ""));
            if (!path.isAbsolute() || !path.normalize().equals(path.toRealPath())
                    || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(path)
                    || (writable && !Files.isWritable(path))) {
                throw new IllegalStateException("Invalid worker directory: " + key);
            }
            if (probeWrites) {
                Files.delete(Files.createTempFile(path, ".worker-access-", ".tmp"));
            }
            return path;
        } catch (java.io.IOException | IllegalArgumentException e) {
            throw new IllegalStateException("Invalid worker directory: " + key, e);
        }
    }
}
