package com.aistudio.production.content;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
 *
 * <p>New requests freeze the current pack of a strategy. Earlier pack versions stay bundled with unchanged bytes and
 * are found by their SHA-256, so a request frozen with an earlier version never switches to the current text.
 */
public final class ContentStrategies {
    public static final String IFNOVA = "ifnova";
    static final String ROOT = "/content-intelligence/";

    /** Which bundled files make up a pack and where each one is injected. */
    record Layout(String rules, String master, Map<ProductionStage, List<String>> stages, String review,
            String narration) {
        Layout {
            stages = Map.copyOf(stages);
        }
    }

    /** ifnova-strategy-1: file names and order are part of its frozen SHA-256 and must never change. */
    private static final List<String> IFNOVA_1_FILES = List.of("common/shorts-rules.md", "ifnova/master-prompt.md",
            "ifnova/discovery-strategy.md", "ifnova/selection-strategy.md", "ifnova/research-strategy.md",
            "ifnova/script-strategy.md", "ifnova/direction-strategy.md", "ifnova/audio-strategy.md",
            "ifnova/review-strategy.md", "ifnova/anti-patterns.md", "ifnova/narration-style.md");
    private static final Layout IFNOVA_1 = new Layout("common/shorts-rules.md", "ifnova/master-prompt.md", Map.of(
            ProductionStage.DISCOVER, List.of("ifnova/discovery-strategy.md", "ifnova/selection-strategy.md"),
            ProductionStage.RESEARCH, List.of("ifnova/research-strategy.md"),
            ProductionStage.SCRIPT, List.of("ifnova/script-strategy.md", "ifnova/anti-patterns.md"),
            ProductionStage.SCENES, List.of("ifnova/direction-strategy.md", "ifnova/audio-strategy.md",
                    "ifnova/anti-patterns.md")),
            "ifnova/review-strategy.md", "ifnova/narration-style.md");

    /**
     * ifnova-strategy-2: SCRIPT gets the rewritten script strategy and the script craft (hook candidates, promise and
     * payoff, curiosity chain, action-paired narration); review and anti-patterns are extended. Other files are the
     * same bytes as version 1.
     */
    private static final List<String> IFNOVA_2_FILES = List.of("common/shorts-rules.md", "ifnova/master-prompt.md",
            "ifnova/discovery-strategy.md", "ifnova/selection-strategy.md", "ifnova/research-strategy.md",
            "ifnova/script-strategy-2.md", "ifnova/script-craft-1.md", "ifnova/direction-strategy.md",
            "ifnova/audio-strategy.md", "ifnova/review-strategy-2.md", "ifnova/anti-patterns-2.md",
            "ifnova/narration-style.md");
    private static final Layout IFNOVA_2 = new Layout("common/shorts-rules.md", "ifnova/master-prompt.md", Map.of(
            ProductionStage.DISCOVER, List.of("ifnova/discovery-strategy.md", "ifnova/selection-strategy.md"),
            ProductionStage.RESEARCH, List.of("ifnova/research-strategy.md"),
            ProductionStage.SCRIPT, List.of("ifnova/script-strategy-2.md", "ifnova/script-craft-1.md",
                    "ifnova/anti-patterns-2.md"),
            ProductionStage.SCENES, List.of("ifnova/direction-strategy.md", "ifnova/audio-strategy.md",
                    "ifnova/anti-patterns-2.md")),
            "ifnova/review-strategy-2.md", "ifnova/narration-style.md");

    /** One strategy pack with its version and content hash. */
    public record Pack(String id, String version, String sha256, Map<String, String> files, Layout layout) {
        public Pack {
            files = Map.copyOf(files);
        }

        /** Stage guidance placed before the Worker schema rules: common rules, master, stage strategies. */
        public String stage(ProductionStage stage) {
            List<String> parts = layout.stages().get(stage);
            if (parts == null) {
                throw new IllegalArgumentException("No content strategy for " + stage);
            }
            StringBuilder text = new StringBuilder(files.get(layout.rules())).append('\n')
                    .append(files.get(layout.master()));
            parts.forEach(part -> text.append('\n').append(files.get(part)));
            return text.toString();
        }

        /** Added to the existing independent review section of every stage. */
        public String review() {
            return files.get(layout.review());
        }

        /** Speech style sent with each narration part to the TTS supplier. */
        public String narrationStyle() {
            return files.get(layout.narration()).strip().replaceAll("\\s*\\R\\s*\\R\\s*", " ");
        }
    }

    /** Every bundled version of each strategy; the last one is the current pack frozen into new requests. */
    private static final Map<String, List<Pack>> VERSIONS = Map.of(IFNOVA, List.of(
            load(IFNOVA, "ifnova-strategy-1", IFNOVA_1_FILES, IFNOVA_1),
            load(IFNOVA, "ifnova-strategy-2", IFNOVA_2_FILES, IFNOVA_2)));

    private ContentStrategies() {}

    /** The current pack of a strategy, frozen into new requests. */
    public static Optional<Pack> find(String id) {
        List<Pack> versions = id == null ? null : VERSIONS.get(id);
        return versions == null ? Optional.empty() : Optional.of(versions.getLast());
    }

    /** The bundled pack a request froze: the version of this strategy whose SHA-256 is {@code sha256}. */
    public static Optional<Pack> find(String id, String sha256) {
        List<Pack> versions = id == null ? null : VERSIONS.get(id);
        if (versions == null || sha256 == null) {
            return Optional.empty();
        }
        return versions.stream().filter(pack -> pack.sha256().equals(sha256)).findFirst();
    }

    public static Pack require(String id) {
        return find(id).orElseThrow(() -> new IllegalArgumentException("Unknown content strategy " + id));
    }

    private static Pack load(String id, String version, List<String> names, Layout layout) {
        Map<String, String> files = new LinkedHashMap<>();
        StringBuilder digest = new StringBuilder(version).append('\n');
        for (String name : names) {
            String text = read(name);
            files.put(name, text);
            digest.append(name).append('\n').append(CanonicalJson.sha256Hex(text)).append('\n');
        }
        for (String used : layoutFiles(layout)) {
            if (!files.containsKey(used)) {
                throw new IllegalStateException(version + " uses " + used + " outside its hashed files");
            }
        }
        return new Pack(id, version, CanonicalJson.sha256Hex(digest.toString()), files, layout);
    }

    private static List<String> layoutFiles(Layout layout) {
        List<String> used = new ArrayList<>(List.of(layout.rules(), layout.master(), layout.review(),
                layout.narration()));
        layout.stages().values().forEach(used::addAll);
        return used;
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
