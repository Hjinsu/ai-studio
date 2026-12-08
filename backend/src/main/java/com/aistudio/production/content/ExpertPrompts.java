package com.aistudio.production.content;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaProfile;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Identifies immutable, bundled role text selected by a production request. */
public final class ExpertPrompts {
    public static final String VERSION = "ifnova-expert-prompts-1";
    public static final String FIELD = "expertPrompts";
    private static final String ROOT = "/worker/instructions/" + VERSION + "/";
    private static final String MANIFEST_SHA = "37a2c99e37188aa4654699af652d892b45c35f62ceb4d9527628355b0d5ebced";
    private static final String YOUTUBE_SHA = "1dfc3dcbfebd0a574947049a2e1f1383a703c231571305cde5e1651e5a1cd51a";

    public record Selection(String version, String sha256) {}

    private ExpertPrompts() {}

    public static Selection current() {
        return new Selection(VERSION, MANIFEST_SHA);
    }

    public static Selection require(Selection selection) {
        if (!current().equals(selection)) {
            throw new IllegalArgumentException("Unsupported or changed expert prompt set");
        }
        return selection;
    }

    public static Selection fromEnvelope(JsonNode request) {
        if (!request.has(FIELD)) {
            return null;
        }
        var value = request.path(FIELD);
        return require(new Selection(value.path("version").asString(""), value.path("sha256").asString("")));
    }

    public static Selection fromProfile(RealMediaProfile profile) {
        if (profile == null || profile.prompts() == null) {
            return null;
        }
        var chosen = profile.prompts().expertPrompts();
        boolean expertStage = profile.prompts().worker().values().stream()
                .anyMatch(prompt -> VERSION.equals(prompt.version()));
        if ((chosen != null) != expertStage) {
            throw new IllegalArgumentException("Expert prompt selection and frozen stages differ");
        }
        return chosen == null ? null : require(chosen);
    }

    public static Selection fromProfile(String profile, String sha, JsonMapper json) {
        if (profile == null) {
            return null;
        }
        var prompts = json.readTree(profile).path("prompts");
        boolean expertStage = prompts.path("worker").properties().stream()
                .anyMatch(entry -> VERSION.equals(entry.getValue().path("version").asString("")));
        if (!prompts.has(FIELD) && !expertStage) {
            return null;
        }
        if (!PlanningJson.matches(profile, sha)) {
            throw new IllegalArgumentException("Expert prompt profile hash differs");
        }
        return fromProfile(json.readValue(profile, RealMediaProfile.class));
    }

    public static String stage(ProductionStage stage) {
        return stage.name().toLowerCase(Locale.ROOT);
    }

    public static String text(Selection selection, String key) {
        require(selection);
        String text = Pack.TEXT.get(key);
        if (text == null) {
            throw new IllegalArgumentException("Missing expert prompt: " + key);
        }
        return text;
    }

    public static String youtube(Selection selection) {
        require(selection);
        String text = GuidancePacks.load(GuidancePacks.YOUTUBE_AGENT).file("script.md");
        if (!YOUTUBE_SHA.equals(GuidancePacks.sha256(text))) {
            throw new IllegalArgumentException("Expert YouTube guidance hash differs");
        }
        return text.substring(text.indexOf("## The opening"));
    }

    private static final class Pack {
        private static final Map<String, String> TEXT = load();

        private static Map<String, String> load() {
            String manifest = read("manifest.sha256");
            if (!MANIFEST_SHA.equals(GuidancePacks.sha256(manifest))) {
                throw new IllegalStateException("Expert prompt manifest hash differs");
            }
            Map<String, String> files = new HashMap<>();
            for (String entry : manifest.lines().toList()) {
                if (!entry.matches("[a-z-]+ [0-9a-f]{64}")) {
                    throw new IllegalStateException("Invalid expert prompt manifest entry");
                }
                String[] pair = entry.split(" ");
                String text = read(pair[0] + ".md");
                if (!pair[1].equals(GuidancePacks.sha256(text)) || files.putIfAbsent(pair[0], text) != null) {
                    throw new IllegalStateException("Expert prompt hash differs: " + pair[0]);
                }
            }
            return Map.copyOf(files);
        }

        private static String read(String name) {
            try (var stream = ExpertPrompts.class.getResourceAsStream(ROOT + name)) {
                if (stream == null) {
                    throw new IllegalStateException("Missing expert prompt resource: " + name);
                }
                return new String(stream.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
            } catch (IOException failure) {
                throw new IllegalStateException("Cannot read expert prompt resource: " + name, failure);
            }
        }
    }
}
