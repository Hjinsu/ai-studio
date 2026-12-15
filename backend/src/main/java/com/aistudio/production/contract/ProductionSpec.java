package com.aistudio.production.contract;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionPlanning.Segment;

/**
 * {@code scenes-plan-2} of {@code v2-media-3} (V2-05B §6, §9): the shots, characters and prompts of an approved script, and
 * the reference images every character shot must use. Checked without an AI before the first paid media call (U14): a
 * broken specification is blocked, a risky one waits for a person.
 */
public record ProductionSpec(String scriptHash, String mood, List<Scene> scenes, List<Pause> pauses,
        List<String> subtitleEmphasis, Thumbnail thumbnail, List<String> riskNotes) {
    public static final int MAX_REFERENCES = 14;
    private static final String OFFICIAL_CHARACTER = "NOVA";
    private static final String OFFICIAL_CHARACTER_KO = "노바";
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,:]\\d+)*");

    public enum View { MULTI_VIEW, FRONT, FRONT_THREE_QUARTER, SIDE, BACK_THREE_QUARTER, BACK }

    public enum Decision { PASS, HOLD_HUMAN, BLOCK }

    public record Character(String characterId, String version, View view, String pose, String action) {}

    public record Action(String eventId, String startState, String endState, int frames, String camera,
            List<String> soundCandidates) {}

    public record Shot(String id, List<String> segmentIds, String imagePrompt, String videoPrompt,
            List<Character> characters, List<String> mustNot, int transitionFrames,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            Action action) {
        public Shot(String id, List<String> segmentIds, String imagePrompt, String videoPrompt,
                List<Character> characters, List<String> mustNot, int transitionFrames) {
            this(id, segmentIds, imagePrompt, videoPrompt, characters, mustNot, transitionFrames, null);
        }

        public Shot {
            segmentIds = copy(segmentIds);
            characters = copy(characters);
            mustNot = copy(mustNot);
        }
    }

    public record Scene(String id, String purpose, List<String> segmentIds, List<Shot> shots) {
        public Scene {
            segmentIds = copy(segmentIds);
            shots = copy(shots);
        }
    }

    public record Pause(String afterSegmentId, int ms, String purpose) {}

    public record Thumbnail(String shotId, String expression, List<String> words) {
        public Thumbnail {
            words = copy(words);
        }
    }

    /** A frozen catalog entry; {@code file} is relative to the library. Only {@code approved} ones may be used. */
    public record Reference(String characterId, String version, View view, String file, String sha256,
            boolean approved) {
        public Reference(String characterId, String version, View view, String sha256, boolean approved) {
            this(characterId, version, view, null, sha256, approved);
        }
    }

    public record Finding(Decision severity, String code, String location) {}

    public record Review(Decision decision, List<Finding> findings) {}

    public ProductionSpec {
        scenes = copy(scenes);
        pauses = copy(pauses);
        subtitleEmphasis = copy(subtitleEmphasis);
        riskNotes = copy(riskNotes);
    }

    /** Deterministic review against the approved script and the frozen reference catalog. */
    public Review review(Script script, String approvedScriptHash, List<Reference> catalog) {
        return review(script, approvedScriptHash, catalog, false);
    }

    public Review review(Script script, String approvedScriptHash, List<Reference> catalog, boolean expertReviewed) {
        Set<Finding> found = new LinkedHashSet<>();
        if (!approvedScriptHash.equals(scriptHash)) {
            block(found, "SPEC_SCRIPT_MISMATCH", "scriptHash");
        }
        List<String> segments = script.segments().stream().map(Segment::id).toList();
        if (scenes.isEmpty() || !segments.equals(scenes.stream().flatMap(s -> s.segmentIds().stream()).toList())) {
            block(found, "SPEC_SEGMENT_COVERAGE", "scenes");
        }
        String narration = String.join(" ", script.segments().stream().map(Segment::narration).toList());
        Set<String> facts = expertReviewed ? Set.of() : numbers(narration);
        Set<String> ids = new HashSet<>();
        for (Scene scene : scenes) {
            if (blank(scene.id()) || !ids.add("scene:" + scene.id()) || blank(scene.purpose())) {
                block(found, "SPEC_SCENE_INCOMPLETE", String.valueOf(scene.id()));
            }
            if (scene.shots().isEmpty() || scene.shots().size() > 3 || !scene.segmentIds().equals(
                    scene.shots().stream().flatMap(s -> s.segmentIds().stream()).distinct().toList())) {
                block(found, "SPEC_SHOT_COVERAGE", String.valueOf(scene.id()));
            }
            for (Shot shot : scene.shots()) {
                String at = String.valueOf(shot.id());
                if (shot.id() == null || !shot.id().matches("[A-Za-z0-9._-]{1,40}") || !ids.add("shot:" + shot.id())
                        || blank(shot.imagePrompt()) || blank(shot.videoPrompt()) || shot.transitionFrames() < 0) {
                    block(found, "SPEC_SHOT_INCOMPLETE", at);
                }
                if (!expertReviewed && (!facts.containsAll(numbers(shot.imagePrompt()))
                        || !facts.containsAll(numbers(shot.videoPrompt())))) {
                    found.add(new Finding(Decision.HOLD_HUMAN, "SPEC_NEW_FACT", at));
                }
                for (Character character : shot.characters()) {
                    if (reference(catalog, character) == null) {
                        block(found, "SPEC_REFERENCE_UNAPPROVED", at);
                    }
                }
                if (!expertReviewed && unreferenced(shot, catalog)) {
                    block(found, "SPEC_REFERENCE_MISSING", at);
                }
                if (shot.characters().size() > MAX_REFERENCES) {
                    block(found, "SPEC_TOO_MANY_REFERENCES", at);
                }
            }
        }
        for (Pause pause : pauses) {
            if (!segments.contains(pause.afterSegmentId()) || pause.ms() < 1 || blank(pause.purpose())) {
                block(found, "SPEC_PAUSE_INVALID", String.valueOf(pause.afterSegmentId()));
            }
        }
        for (String word : subtitleEmphasis) {
            if (blank(word) || !narration.contains(word)) {
                block(found, "SPEC_EMPHASIS_NOT_IN_SCRIPT", String.valueOf(word));
            }
        }
        if (thumbnail != null && (!ids.contains("shot:" + thumbnail.shotId()) || thumbnail.words().size() > 3)) {
            block(found, "SPEC_THUMBNAIL_INVALID", "thumbnail");
        }
        if (!riskNotes.isEmpty()) {
            found.add(new Finding(Decision.HOLD_HUMAN, "SPEC_RISK_DECLARED", "riskNotes"));
        }
        Decision decision = found.stream().anyMatch(f -> f.severity() == Decision.BLOCK) ? Decision.BLOCK
                : found.isEmpty() ? Decision.PASS : Decision.HOLD_HUMAN;
        return new Review(decision, List.copyOf(found));
    }

    public List<Shot> shots() {
        return scenes.stream().flatMap(s -> s.shots().stream()).toList();
    }

    /** Approved reference hashes of the shot in character order; empty without characters, never a substitute. */
    public static List<String> references(Shot shot, List<Reference> catalog) {
        return referenceFiles(shot, catalog).stream().map(Reference::sha256).toList();
    }

    /** The approved references of the shot, in character order. */
    public static List<Reference> referenceFiles(Shot shot, List<Reference> catalog) {
        return shot.characters().stream().map(character -> {
            Reference reference = reference(catalog, character);
            if (reference == null) {
                throw new IllegalStateException("No approved reference for shot " + shot.id());
            }
            return reference;
        }).toList();
    }

    /** Identity of a start image: prompt, forbidden elements and the exact reference files. */
    public static String imageInput(Shot shot, List<Reference> catalog) {
        return CanonicalJson.sha256(Map.of("kind", "image", "prompt", shot.imagePrompt(), "mustNot", shot.mustNot(),
                "references", references(shot, catalog), "characters", shot.characters().stream()
                        .map(c -> c.characterId() + "@" + c.version() + "/" + c.view()).toList()));
    }

    /** Identity of a clip: the adopted start image it animates, its prompt, its length and the same references. */
    public static String videoInput(Shot shot, String imageSha256, int bucketSeconds, List<Reference> catalog) {
        return CanonicalJson.sha256(Map.of("kind", "video", "prompt", shot.videoPrompt(), "mustNot", shot.mustNot(),
                "image", imageSha256, "seconds", bucketSeconds, "references", references(shot, catalog)));
    }

    /** A character named in a prompt but not listed with its reference would be invented from text. */
    private static boolean unreferenced(Shot shot, List<Reference> catalog) {
        String prompts = shot.imagePrompt() + "\n" + shot.videoPrompt();
        Set<String> names = new LinkedHashSet<>(List.of(OFFICIAL_CHARACTER));
        catalog.forEach(reference -> names.add(reference.characterId()));
        return names.stream().filter(name -> shot.characters().stream().noneMatch(c -> name.equals(c.characterId())))
                .anyMatch(name -> named(prompts, name)
                        || OFFICIAL_CHARACTER.equals(name) && named(prompts, OFFICIAL_CHARACTER_KO));
    }

    private static boolean named(String text, String name) {
        return Pattern.compile("(?i)(?<![A-Za-z가-힣])" + Pattern.quote(name) + "(?![A-Za-z])").matcher(text).find();
    }

    private static Reference reference(List<Reference> catalog, Character character) {
        return catalog.stream().filter(r -> r.approved() && r.sha256().matches("[0-9a-f]{64}")
                && r.characterId().equals(character.characterId()) && r.version().equals(character.version())
                && r.view() == character.view()).findFirst().orElse(null);
    }

    private static Set<String> numbers(String text) {
        Set<String> numbers = new HashSet<>();
        Matcher matcher = NUMBER.matcher(text == null ? "" : text);
        while (matcher.find()) {
            numbers.add(matcher.group());
        }
        return numbers;
    }

    private static void block(Set<Finding> found, String code, String location) {
        found.add(new Finding(Decision.BLOCK, code, location));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static <T> List<T> copy(List<T> values) {
        return values == null ? List.of() : List.copyOf(values);
    }
}
