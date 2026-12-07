package com.aistudio.production.content;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.ProductionStage;

/**
 * Fixed channel content strategies bundled as versioned resources under {@code content-intelligence/}. A strategy is
 * bound to a channel through its real-media options and frozen into each request profile with its SHA-256, so a
 * request keeps the exact prompt text it started with. Each Worker stage receives the common Shorts rules, the
 * channel master prompt and only the strategies of that stage; the review strategy joins the existing independent
 * review section. Research evidence notes are kept as documentation and are never injected.
 */
public final class ContentStrategies {
    public static final String IFNOVA = "ifnova";
    static final String ROOT = "/content-intelligence/";

    /** Files whose bytes define a pack version; any change gives a new pack SHA-256. */
    private static final List<String> IFNOVA_FILES = List.of("common/shorts-rules.md", "ifnova/master-prompt.md",
            "ifnova/discovery-strategy.md", "ifnova/selection-strategy.md", "ifnova/research-strategy.md",
            "ifnova/script-strategy.md", "ifnova/direction-strategy.md", "ifnova/audio-strategy.md",
            "ifnova/review-strategy.md", "ifnova/anti-patterns.md", "ifnova/narration-style.md");

    /** One strategy pack with its version and content hash. */
    public record Pack(String id, String version, String sha256, Map<String, String> files) {
        public Pack {
            files = Map.copyOf(files);
        }

        /** Stage guidance placed before the Worker schema rules: common rules, master, stage strategies. */
        public String stage(ProductionStage stage) {
            List<String> parts = switch (stage) {
                case DISCOVER -> List.of("ifnova/discovery-strategy.md", "ifnova/selection-strategy.md");
                case RESEARCH -> List.of("ifnova/research-strategy.md");
                case SCRIPT -> List.of("ifnova/script-strategy.md", "ifnova/anti-patterns.md");
                case SCENES -> List.of("ifnova/direction-strategy.md", "ifnova/audio-strategy.md",
                        "ifnova/anti-patterns.md");
                default -> throw new IllegalArgumentException("No content strategy for " + stage);
            };
            StringBuilder text = new StringBuilder(files.get("common/shorts-rules.md")).append('\n')
                    .append(files.get("ifnova/master-prompt.md"));
            parts.forEach(part -> text.append('\n').append(files.get(part)));
            return text.toString();
        }

        /** Added to the existing independent review section of every stage. */
        public String review() {
            return files.get("ifnova/review-strategy.md");
        }

        /** Speech style sent with each narration part to the TTS supplier. */
        public String narrationStyle() {
            return files.get("ifnova/narration-style.md").strip().replaceAll("\\s*\\R\\s*\\R\\s*", " ");
        }
    }

    private static final Pack LEGACY = load(IFNOVA, "ifnova-strategy-1", Map.of());
    private static final Pack CURRENT = load(IFNOVA, "ifnova-strategy-2", Map.of(
            "ifnova/master-prompt.md", "ifnova-v2/master-prompt.md",
            "ifnova/discovery-strategy.md", "ifnova-v2/discovery-strategy.md",
            "ifnova/selection-strategy.md", "ifnova-v2/selection-strategy.md",
            "ifnova/research-strategy.md", "ifnova-v2/research-strategy.md",
            "ifnova/script-strategy.md", "ifnova-v2/script-strategy.md",
            "ifnova/direction-strategy.md", "ifnova-v2/direction-strategy.md"));

    private ContentStrategies() {}

    public static Optional<Pack> find(String id) {
        return IFNOVA.equals(id) ? Optional.of(CURRENT) : Optional.empty();
    }

    public static Optional<Pack> find(String id, String sha256) {
        if (IFNOVA.equals(id) && LEGACY.sha256().equals(sha256)) {
            return Optional.of(LEGACY);
        }
        return find(id).filter(pack -> pack.sha256().equals(sha256));
    }

    public static Pack require(String id) {
        return find(id).orElseThrow(() -> new IllegalArgumentException("Unknown content strategy " + id));
    }

    private static Pack load(String id, String version, Map<String, String> replacements) {
        Map<String, String> files = new LinkedHashMap<>();
        StringBuilder digest = new StringBuilder(version).append('\n');
        for (String name : IFNOVA_FILES) {
            String text = read(replacements.getOrDefault(name, name));
            files.put(name, text);
            digest.append(name).append('\n').append(CanonicalJson.sha256Hex(text)).append('\n');
        }
        return new Pack(id, version, CanonicalJson.sha256Hex(digest.toString()), files);
    }

    private static String read(String name) {
        try (InputStream in = ContentStrategies.class.getResourceAsStream(ROOT + name)) {
            if (in == null) {
                throw new IllegalStateException("Missing content strategy resource " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
