package com.aistudio.production.content;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Guidance packs extracted from pinned external Skills (V2-05B §4, ADR-082; V2-05C §7-1, W3). The Skills themselves are
 * never installed or run: a pack is AI Studio text bundled with the app, and its {@code manifest.json} names the source
 * repository, commit, version, license and the git blob of every source file it was extracted from, plus the SHA-256 of
 * every bundled file. A pack is used only when every bundled file matches its manifest; anything else fails closed.
 */
public final class GuidancePacks {
    public static final String SCHEMA = "guidance-pack-1";
    /** YouTube Agent Skill guidance; SCRIPT receives {@code script.md}. */
    public static final String YOUTUBE_AGENT = "/content-intelligence/youtube-agent/";
    /** Final-edit guidance for the Claude edit director. */
    public static final String EDIT_DIRECTOR = "/edit/";

    public static final String CURRENT_EDIT_VERSION = "edit-director-guidance-2";

    public record EditGuidance(String version, String text) {
        public boolean matches(String frozenText, String frozenHash) {
            return text.equals(frozenText) && sha256(text).equals(frozenHash);
        }
    }

    public static EditGuidance editGuidance(String version) {
        if (ExpertPrompts.VERSION_8.equals(version)) {
            String existing = ExpertPrompts.text(ExpertPrompts.forVersion(ExpertPrompts.VERSION_7), "edit-contract");
            return new EditGuidance(version, existing.lines().findFirst().orElseThrow() + "\n");
        }
        if (ExpertPrompts.isVersion(version)) {
            return new EditGuidance(version, ExpertPrompts.text(ExpertPrompts.forVersion(version), "edit-contract"));
        }
        if (!CURRENT_EDIT_VERSION.equals(version) && !"edit-director-guidance-1".equals(version)) {
            throw new Invalid("Unsupported frozen edit guidance version");
        }
        try {
            return new EditGuidance(version, load(EDIT_DIRECTOR).file(version + ".md"));
        } catch (tools.jackson.core.JacksonException unreadable) {
            throw new Invalid("Unreadable edit guidance manifest");
        }
    }

    /** A bundled pack that matched its manifest. @param sha256 digest of the version and every file hash */
    public record Pack(String id, String version, String sha256, Map<String, String> files, List<Source> sources) {
        public Pack {
            files = Map.copyOf(files);
            sources = List.copyOf(sources);
        }

        public String file(String name) {
            String text = files.get(name);
            if (text == null) {
                throw new Invalid("Guidance pack " + id + " has no " + name);
            }
            return text;
        }
    }

    public record Source(String repository, String commit, String version, String license, Map<String, String> blobs) {
        public Source {
            blobs = Map.copyOf(blobs);
        }
    }

    /** The pack is missing, changed or its manifest does not pin its sources. */
    public static final class Invalid extends IllegalStateException {
        public Invalid(String message) {
            super(message);
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private GuidancePacks() {}

    /** Loads and verifies the pack under a class-path root such as {@link #YOUTUBE_AGENT}. */
    public static Pack load(String root) {
        JsonNode manifest = JSON.readTree(read(root + "manifest.json"));
        if (!SCHEMA.equals(manifest.path("schema").asString(""))) {
            throw new Invalid("Unsupported guidance manifest " + root);
        }
        String id = text(manifest, "id");
        String version = text(manifest, "version");
        List<Source> sources = new ArrayList<>();
        for (JsonNode source : manifest.path("sources")) {
            Map<String, String> blobs = new LinkedHashMap<>();
            for (JsonNode file : source.path("files")) {
                String blob = text(file, "blob");
                if (!blob.matches("[0-9a-f]{40}")) {
                    throw new Invalid("Guidance source file is not pinned by its full git blob");
                }
                blobs.put(text(file, "path"), blob);
            }
            String commit = text(source, "commit");
            if (!commit.matches("[0-9a-f]{40}") || blobs.isEmpty()) {
                throw new Invalid("Guidance source is not pinned by its full commit");
            }
            sources.add(new Source(text(source, "repository"), commit, source.path("version").asString(null),
                    text(source, "license"), blobs));
        }
        if (sources.isEmpty()) {
            throw new Invalid("Guidance pack " + id + " names no source");
        }
        Map<String, String> files = new LinkedHashMap<>();
        StringBuilder digest = new StringBuilder(SCHEMA).append('\n').append(id).append('\n').append(version).append('\n');
        var expected = manifest.path("files");
        if (!expected.isObject() || expected.isEmpty()) {
            throw new Invalid("Guidance pack " + id + " lists no file");
        }
        for (var entry : expected.properties()) {
            String name = entry.getKey();
            if (!name.matches("[A-Za-z0-9._-]{1,80}")) {
                throw new Invalid("Unsafe guidance file name");
            }
            String text = read(root + name);
            String sha = sha256(text);
            if (!sha.equals(entry.getValue().asString(""))) {
                throw new Invalid("Guidance file " + id + "/" + name + " differs from its manifest");
            }
            files.put(name, text);
            digest.append(name).append('\n').append(sha).append('\n');
        }
        if (files.keySet().stream().noneMatch(name -> name.startsWith("NOTICE"))) {
            throw new Invalid("Guidance pack " + id + " carries no license notice");
        }
        return new Pack(id, version, sha256(digest.toString()), files, sources);
    }

    /** SHA-256 of the UTF-8 text with line ends normalized to LF, as bundled files are hashed in the manifest. */
    public static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).asString("");
        if (value.isBlank()) {
            throw new Invalid("Guidance manifest misses " + field);
        }
        return value;
    }

    private static String read(String path) {
        try (InputStream in = GuidancePacks.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new Invalid("Missing guidance resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new Invalid("Unreadable guidance resource " + path);
        }
    }
}
