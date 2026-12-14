package com.aistudio.production.content;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaProfile;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Identifies immutable, bundled role text selected by a production request.
 *
 * <p>{@code ifnova-expert-prompts-1} is the role pack alone. {@code ifnova-expert-prompts-2} keeps the same role pack
 * byte for byte and adds the common Skill pack {@code ifnova-expert-skills-1}: each stage and slot receives only the
 * Skill files mapped to it. The text depends on the stage and on the author or reviewer slot, never on which AI runs
 * it, so Claude and Codex receive the same bytes. A request keeps the version it was created with.
 *
 * <p>{@code ifnova-expert-prompts-3} is the what-if science entertainment direction (V2-05C-WHATIF): its own role pack
 * {@code ifnova-expert-prompts-3} (DISCOVER returns no assertions and turns facts to check into research questions;
 * RESEARCH, SCRIPT and their reviews separate the imagined premise from real principles) and the Skill pack
 * {@code ifnova-expert-skills-2}. Versions 1 and 2 keep their bytes and digests.
 *
 * <p>{@code ifnova-expert-prompts-4} (V2-05C-RESEARCH-EVIDENCE) is version 3 with only the RESEARCH author, review
 * and contract changed: RESEARCH cites only the evidence the server collected for the request. Only requests created
 * while automatic research collection is enabled freeze it; the others keep version 3.
 *
 * <p>{@code ifnova-expert-prompts-5} (2026-12-09, user-approved) is version 4 with only the common Shorts contract
 * and the SCENES author, review and contract changed, plus the Skill pack {@code ifnova-expert-skills-3}: the video
 * format is left to the programme settings and scene and shot text carries no number the narration lacks, with the
 * forbidden expressions and their replacements listed. It replaces version 4 for requests created while research
 * collection is enabled; requests that froze version 4 keep it.
 *
 * <p>{@code ifnova-expert-prompts-6} (2026-12-10, user-approved) aligns every role with the server contracts: the
 * SCRIPT author and reviewer share one rubric and the server's required checks, the reviewer separates required fixes
 * from suggestions under {@code script-verdict-2}, reviewers of the other stages return the final copy the server
 * adopts, scenes may leave NOVA out, Vision rejects only serious defects and the edit texts name only renderable
 * choices. It adds {@code script-opening} (replacing the YouTube Agent excerpt) and {@code vision-contract}, with the
 * Skill pack {@code ifnova-expert-skills-4}. It replaces version 5 for new requests; frozen requests keep theirs.
 *
 * <p>{@code ifnova-expert-prompts-7} (2026-12-10, user-approved) keeps every role, contract and Skill text of version 6
 * and leaves only the manual-run lines (saving files, the envelope tool) out of the output contract, as the automated
 * Worker writes the envelope itself. It replaces version 6 for new requests; frozen requests keep theirs.
 */
public final class ExpertPrompts {
    public static final String VERSION_1 = "ifnova-expert-prompts-1";
    public static final String VERSION_2 = "ifnova-expert-prompts-2";
    public static final String VERSION_3 = "ifnova-expert-prompts-3";
    public static final String VERSION_4 = "ifnova-expert-prompts-4";
    public static final String VERSION_5 = "ifnova-expert-prompts-5";
    public static final String VERSION_6 = "ifnova-expert-prompts-6";
    public static final String VERSION_7 = "ifnova-expert-prompts-7";
    public static final String VERSION_8 = "ifnova-expert-prompts-8";
    public static final String VERSION_8_1 = "ifnova-expert-prompts-8-1";
    public static final String VERSION_8_3 = "ifnova-expert-prompts-8-3";
    private static final String MANIFEST_8_3_SHA = "20449eefd807b2fdd21a4f415f7676f3b67d6c39aa0d32fa65f05b8653980606";
    public static final String VERSION_8_2 = "ifnova-expert-prompts-8-2";
    private static final String MANIFEST_8_2_SHA = "440ac3be2433f8968e14b82bcb7321fb8c81dba80fd4e387b2982a85839a1870";
    private static final String MANIFEST_8_1_SHA = "037c4c8af184336f2a0814f430059fb5381ab3836389844567a9b3a0941720d9";
    private static final String MANIFEST_8_SHA = "9ea781a5ce86f989a7762ef8cc125f2789ce9318773d7bb7614c7bdc8dd53c34";
    /** The version new requests freeze when the server does not collect research evidence. */
    public static final String VERSION = VERSION_3;
    public static final String FIELD = "expertPrompts";
    private static final String ROOT = "/worker/instructions/" + VERSION_1 + "/";
    private static final String ROOT_3 = "/worker/instructions/" + VERSION_3 + "/";
    private static final String ROOT_4 = "/worker/instructions/" + VERSION_4 + "/";
    private static final String ROOT_5 = "/worker/instructions/" + VERSION_5 + "/";
    private static final String ROOT_6 = "/worker/instructions/" + VERSION_6 + "/";
    private static final String MANIFEST_SHA = "7af1277d0ca21db0308a4a84eae0a6843b770fc04f0a86ca20ab725598339397";
    static final String MANIFEST_3_SHA = "733aedaa80315beba83ad8f2e14c38d355d735033bd85a7b171647952b5c98cc";
    static final String MANIFEST_4_SHA = "428889ba8d8f812237711adbb10ed02714fa3336e1b29a6897ee3600c3476c98";
    static final String MANIFEST_5_SHA = "3488065a9a29c4394fc3ed08bba6b37fe3454238ebd2095829f7a05a17a820f2";
    static final String MANIFEST_6_SHA = "483c821f11f3a0bc2bc0a50602d351fca4e5aba4026d005f011ca6b5ff2d9fbf";
    private static final String YOUTUBE_SHA = "1dfc3dcbfebd0a574947049a2e1f1383a703c231571305cde5e1651e5a1cd51a";
    public static final String SKILLS = "/content-intelligence/expert-skills/";
    static final String SKILLS_VERSION = "ifnova-expert-skills-1";
    static final String SKILLS_SHA = "7e44e0e9e2588d9d279689d7d9b8d599c2f551bd03b4e1a620280cd9697cc55f";
    public static final String SKILLS_2 = "/content-intelligence/expert-skills-2/";
    static final String SKILLS_2_VERSION = "ifnova-expert-skills-2";
    static final String SKILLS_2_SHA = "e3c44dfe3ad1b68372118222d9cd200703aec79f0ec73a6cf8e9d3c6b81733f5";
    public static final String SKILLS_3 = "/content-intelligence/expert-skills-3/";
    static final String SKILLS_3_VERSION = "ifnova-expert-skills-3";
    static final String SKILLS_3_SHA = "75d0766e7a48ab359f7ecab2732ee3d2fff404423cd2fe7550234a1e4c26f359";
    public static final String SKILLS_4 = "/content-intelligence/expert-skills-4/";
    static final String SKILLS_4_VERSION = "ifnova-expert-skills-4";
    static final String SKILLS_4_SHA = "473c61991fe11828c03dcc9b5af779cda49c9a60d77bcdab148b07ae5052f857";
    /** Version 2 binds the role manifest and the Skill pack digest. */
    static final String VERSION_2_SHA = GuidancePacks.sha256(VERSION_2 + "\n" + MANIFEST_SHA + "\n" + SKILLS_SHA + "\n");
    /** Version 3 binds its own role manifest and the second Skill pack digest. */
    static final String VERSION_3_SHA = GuidancePacks.sha256(VERSION_3 + "\n" + MANIFEST_3_SHA + "\n" + SKILLS_2_SHA
            + "\n");
    /** Version 4 binds its own role manifest and the second Skill pack digest. */
    static final String VERSION_4_SHA = GuidancePacks.sha256(VERSION_4 + "\n" + MANIFEST_4_SHA + "\n" + SKILLS_2_SHA
            + "\n");
    /** Version 5 binds its own role manifest and the third Skill pack digest. */
    static final String VERSION_5_SHA = GuidancePacks.sha256(VERSION_5 + "\n" + MANIFEST_5_SHA + "\n" + SKILLS_3_SHA
            + "\n");
    /** Version 6 binds its own role manifest and the fourth Skill pack digest. */
    static final String VERSION_6_SHA = GuidancePacks.sha256(VERSION_6 + "\n" + MANIFEST_6_SHA + "\n" + SKILLS_4_SHA
            + "\n");
    /** Version 7 binds the version 6 role manifest and the fourth Skill pack digest under its own name. */
    static final String VERSION_7_SHA = GuidancePacks.sha256(VERSION_7 + "\n" + MANIFEST_6_SHA + "\n" + SKILLS_4_SHA
            + "\n");

    /** Where Skill text is used: a planning stage, EDIT, or one Vision kind. */
    public enum SkillUse { DISCOVER, RESEARCH, SCRIPT, SCENES, EDIT, VISION_IMAGE, VISION_VIDEO, VISION_FINAL }

    /** The approved stage mapping; the pack manifest records the same mapping as {@code use}. */
    static final Map<SkillUse, List<String>> AUTHOR_SKILLS = Map.of(
            SkillUse.DISCOVER, List.of("scientific-ideation.md"),
            SkillUse.RESEARCH, List.of("scientific-research.md"),
            SkillUse.SCRIPT, List.of("youtube-storytelling.md", "situational-comedy.md", "narration-direction.md"),
            SkillUse.SCENES, List.of("character-continuity.md", "cinematography.md", "situational-comedy.md"),
            SkillUse.EDIT, List.of("video-sound-editing.md"));
    static final Map<SkillUse, List<String>> REVIEW_SKILLS = Map.of(
            SkillUse.DISCOVER, List.of("scientific-ideation.md", "production-quality-assurance.md"),
            SkillUse.RESEARCH, List.of("scientific-research.md", "production-quality-assurance.md"),
            SkillUse.SCRIPT, List.of("scientific-research.md", "youtube-storytelling.md", "situational-comedy.md",
                    "narration-direction.md", "production-quality-assurance.md"),
            SkillUse.SCENES, List.of("character-continuity.md", "cinematography.md", "situational-comedy.md",
                    "production-quality-assurance.md"),
            SkillUse.EDIT, List.of("video-sound-editing.md", "production-quality-assurance.md"),
            SkillUse.VISION_IMAGE, List.of("character-continuity.md", "production-quality-assurance.md"),
            SkillUse.VISION_VIDEO, List.of("character-continuity.md", "production-quality-assurance.md"),
            SkillUse.VISION_FINAL, List.of("production-quality-assurance.md"));

    public record Selection(String version, String sha256) {}

    private ExpertPrompts() {}

    /** The selection new requests freeze. */
    public static Selection current() {
        return forVersion(VERSION);
    }

    /** The selection a new request freezes: version 7 when the server collects research evidence for it. */
    public static Selection current(boolean researchEvidence) {
        return forVersion(researchEvidence ? VERSION_7 : VERSION);
    }

    /** Whether a request that froze {@code version} receives server-collected RESEARCH evidence. */
    public static boolean collectsResearch(String version) {
        return VERSION_4.equals(version) || VERSION_5.equals(version) || VERSION_6.equals(version)
                || VERSION_7.equals(version) || v8(version);
    }

    /**
     * Whether {@code version} uses the version 6 contracts: {@code script-verdict-2}, the IFNOVA opening guidance in
     * place of the YouTube Agent excerpt and the Vision severity contract.
     */
    public static boolean aligned(String version) {
        return VERSION_6.equals(version) || VERSION_7.equals(version) || v8(version);
    }

    /** Whether {@code version} leaves the manual-run lines out of the output contract (version 7). */
    public static boolean automated(String version) {
        return VERSION_7.equals(version) || v8(version);
    }

    /** Whether {@code version} names a bundled expert prompt set. */
    public static boolean v8(String version) {
        return VERSION_8.equals(version) || scoredV8(version);
    }

    public static boolean scoredV8(String version) {
        return VERSION_8_1.equals(version) || untimedV8(version);
    }

    public static boolean untimedV8(String version) {
        return VERSION_8_2.equals(version) || expertReviewed(version);
    }

    public static boolean expertReviewed(String version) {
        return VERSION_8_3.equals(version);
    }

    public static boolean isVersion(String version) {
        return VERSION_1.equals(version) || VERSION_2.equals(version) || VERSION_3.equals(version)
                || VERSION_4.equals(version) || VERSION_5.equals(version) || VERSION_6.equals(version)
                || VERSION_7.equals(version) || v8(version);
    }

    /** The bundled selection of a version; EDIT requests carry only the version and resolve it here. */
    public static Selection forVersion(String version) {
        if (VERSION_1.equals(version)) {
            return new Selection(VERSION_1, MANIFEST_SHA);
        }
        if (VERSION_2.equals(version)) {
            return new Selection(VERSION_2, VERSION_2_SHA);
        }
        if (VERSION_3.equals(version)) {
            return new Selection(VERSION_3, VERSION_3_SHA);
        }
        if (VERSION_4.equals(version)) {
            return new Selection(VERSION_4, VERSION_4_SHA);
        }
        if (VERSION_5.equals(version)) {
            return new Selection(VERSION_5, VERSION_5_SHA);
        }
        if (VERSION_6.equals(version)) {
            return new Selection(VERSION_6, VERSION_6_SHA);
        }
        if (VERSION_7.equals(version)) {
            return new Selection(VERSION_7, VERSION_7_SHA);
        }
        if (VERSION_8.equals(version)) {
            return new Selection(VERSION_8, MANIFEST_8_SHA);
        }
        if (expertReviewed(version)) {
            return new Selection(VERSION_8_3, MANIFEST_8_3_SHA);
        }
        if (VERSION_8_2.equals(version)) {
            return new Selection(VERSION_8_2, MANIFEST_8_2_SHA);
        }
        if (VERSION_8_1.equals(version)) {
            return new Selection(VERSION_8_1, MANIFEST_8_1_SHA);
        }
        throw new IllegalArgumentException("Unsupported expert prompt set");
    }

    public static Selection require(Selection selection) {
        if (selection == null || !isVersion(selection.version()) || !forVersion(selection.version()).equals(selection)) {
            throw new IllegalArgumentException("Unsupported or changed expert prompt set");
        }
        skillPack(selection.version());
        roles(selection.version());
        return selection;
    }

    /** The Skill pack of a version, verified when first loaded; {@code null} for version 1. */
    private static GuidancePacks.Pack skillPack(String version) {
        return switch (version) {
            case VERSION_2 -> Skills.PACK;
            case VERSION_3, VERSION_4 -> Skills2.PACK;
            case VERSION_5 -> Skills3.PACK;
            case VERSION_6, VERSION_7 -> Skills4.PACK;
            default -> null;
        };
    }

    /** Role and contract text of a version, verified against its pinned manifest when first loaded. */
    private static Map<String, String> roles(String version) {
        return switch (version) {
            case VERSION_3 -> Pack3.TEXT;
            case VERSION_4 -> Pack4.TEXT;
            case VERSION_5 -> Pack5.TEXT;
            case VERSION_6, VERSION_7 -> Pack6.TEXT;
            case VERSION_8 -> Pack8.TEXT;
            case VERSION_8_1 -> Pack8Revision.TEXT;
            case VERSION_8_2 -> Pack8ScriptRevision.TEXT;
            case VERSION_8_3 -> Pack8ExpertReview.TEXT;
            default -> Pack.TEXT;
        };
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
        var versions = profile.prompts().worker().values().stream()
                .map(prompt -> prompt.version()).filter(ExpertPrompts::isVersion).distinct().toList();
        if ((chosen != null) == versions.isEmpty()
                || chosen != null && !versions.equals(List.of(chosen.version()))) {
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
                .anyMatch(entry -> isVersion(entry.getValue().path("version").asString("")));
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

    public static SkillUse use(ProductionStage stage) {
        return SkillUse.valueOf(stage.name());
    }

    /** Role and contract text; versions 1 and 2 share the same bytes, version 3 has its own role pack. */
    public static String text(Selection selection, String key) {
        require(selection);
        String text = roles(selection.version()).get(key);
        if (text == null) {
            throw new IllegalArgumentException("Missing expert prompt: " + key);
        }
        return text;
    }

    /** The Skill text for one use and slot in mapping order; empty for version 1. Authors have no Vision use. */
    public static String skills(Selection selection, SkillUse use, boolean author) {
        require(selection);
        var pack = skillPack(selection.version());
        if (pack == null) {
            return "";
        }
        var files = (author ? AUTHOR_SKILLS : REVIEW_SKILLS).get(use);
        if (files == null) {
            throw new IllegalArgumentException("No Skill mapping for " + use + (author ? " author" : " review"));
        }
        StringBuilder text = new StringBuilder();
        for (String file : files) {
            text.append(pack.file(file)).append('\n');
        }
        return text.toString();
    }

    /** The opening guidance a SCRIPT author receives: the IFNOVA text of version 6, else the YouTube Agent excerpt. */
    public static String scriptGuidance(Selection selection) {
        return aligned(selection.version()) ? text(selection, "script-opening") : youtube(selection);
    }

    public static String youtube(Selection selection) {
        require(selection);
        String text = GuidancePacks.load(GuidancePacks.YOUTUBE_AGENT).file("script.md");
        if (!YOUTUBE_SHA.equals(GuidancePacks.sha256(text))) {
            throw new IllegalArgumentException("Expert YouTube guidance hash differs");
        }
        return text.substring(text.indexOf("## The opening"));
    }

    /** Loading a holder verifies every Skill file against the manifest and the pinned digest. */
    private static final class Skills {
        private static final GuidancePacks.Pack PACK = loadSkills(SKILLS, SKILLS_VERSION, SKILLS_SHA);
    }

    private static final class Skills2 {
        private static final GuidancePacks.Pack PACK = loadSkills(SKILLS_2, SKILLS_2_VERSION, SKILLS_2_SHA);
    }

    private static final class Skills3 {
        private static final GuidancePacks.Pack PACK = loadSkills(SKILLS_3, SKILLS_3_VERSION, SKILLS_3_SHA);
    }

    private static final class Skills4 {
        private static final GuidancePacks.Pack PACK = loadSkills(SKILLS_4, SKILLS_4_VERSION, SKILLS_4_SHA);
    }

    private static GuidancePacks.Pack loadSkills(String root, String version, String sha) {
        var pack = GuidancePacks.load(root);
        if (!version.equals(pack.version()) || !sha.equals(pack.sha256())) {
            throw new IllegalStateException("Expert Skill pack differs from its pinned digest");
        }
        return pack;
    }

    private static final class Pack {
        private static final Map<String, String> TEXT = loadRoles(ROOT, MANIFEST_SHA);
    }

    private static final class Pack3 {
        private static final Map<String, String> TEXT = loadRoles(ROOT_3, MANIFEST_3_SHA);
    }

    private static final class Pack4 {
        private static final Map<String, String> TEXT = loadRoles(ROOT_4, MANIFEST_4_SHA);
    }

    private static final class Pack5 {
        private static final Map<String, String> TEXT = loadRoles(ROOT_5, MANIFEST_5_SHA);
    }

    private static final class Pack6 {
        private static final Map<String, String> TEXT = loadRoles(ROOT_6, MANIFEST_6_SHA);
    }

    private static final class Pack8 {
        private static final Map<String, String> TEXT =
                loadRoles("/worker/instructions/" + VERSION_8 + "/", MANIFEST_8_SHA);
    }

    private static final class Pack8Revision {
        private static final String ROOT = "/worker/instructions/" + VERSION_8_1 + "/";
        private static final Map<String, String> TEXT = loadRoles(ROOT, MANIFEST_8_1_SHA,
                key -> "common".equals(key) ? read(ROOT, "common.md") : Pack8.TEXT.get(key));
    }

    private static final class Pack8ScriptRevision {
        private static final String ROOT = "/worker/instructions/" + VERSION_8_2 + "/";
        private static final Map<String, String> TEXT = loadRoles(ROOT, MANIFEST_8_2_SHA,
                key -> key.startsWith("script-") ? read(ROOT, key + ".md") : Pack8Revision.TEXT.get(key));
    }

    private static final class Pack8ExpertReview {
        private static final String ROOT = "/worker/instructions/" + VERSION_8_3 + "/";
        private static final Map<String, String> TEXT = loadRoles(ROOT, MANIFEST_8_3_SHA, key -> switch (key) {
            case "discover-review", "script-author", "scenes-author", "scenes-review" -> read(ROOT, key + ".md");
            default -> Pack8ScriptRevision.TEXT.get(key);
        });
    }

    private static Map<String, String> loadRoles(String root, String manifestSha) {
        return loadRoles(root, manifestSha, key -> read(root, key + ".md"));
    }

    private static Map<String, String> loadRoles(String root, String manifestSha,
            java.util.function.Function<String, String> load) {
        String manifest = read(root, "manifest.sha256");
        if (!manifestSha.equals(GuidancePacks.sha256(manifest))) {
            throw new IllegalStateException("Expert prompt manifest hash differs");
        }
        Map<String, String> files = new HashMap<>();
        for (String entry : manifest.lines().toList()) {
            if (!entry.matches("[a-z-]+ [0-9a-f]{64}")) {
                throw new IllegalStateException("Invalid expert prompt manifest entry");
            }
            String[] pair = entry.split(" ");
            String text = load.apply(pair[0]);
            if (!pair[1].equals(GuidancePacks.sha256(text)) || files.putIfAbsent(pair[0], text) != null) {
                throw new IllegalStateException("Expert prompt hash differs: " + pair[0]);
            }
        }
        return Map.copyOf(files);
    }

    private static String read(String root, String name) {
        try (var stream = ExpertPrompts.class.getResourceAsStream(root + name)) {
            if (stream == null) {
                throw new IllegalStateException("Missing expert prompt resource: " + name);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read expert prompt resource: " + name, failure);
        }
    }
}
