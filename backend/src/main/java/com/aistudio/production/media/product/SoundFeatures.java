package com.aistudio.production.media.product;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.aistudio.production.contract.DynamicScenePlan.Category;

import tools.jackson.databind.json.JsonMapper;

/**
 * {@code sound-features-1.json} next to the library (V2-05C design 6-4): measured and person-checked facts about each
 * sound, keyed by the sound's SHA-256 because {@code library.json} is pinned and is not changed. A feature for a hash the
 * library does not hold is ignored; without the file only the library's own tags exist and no hit can be placed
 * precisely.
 */
record SoundFeatures(String schema, List<Feature> sounds) {
    static final String SCHEMA = "sound-features-1";
    static final String FILE = "sound-features-1.json";

    /** {@code impactSample}: the hit inside the file at 48 kHz, null when the sound has no single hit. */
    record Feature(String sha256, List<ActionEvents.Action> actions, List<ActionEvents.Material> materials,
            Long impactSample, String checkedBy, List<ActionEvents.Material> surfaces) {}

    /** A library sound offered for one event, with what makes it fit. */
    record Candidate(AudioLibrary.Sound sound, Feature feature) {}

    record Loaded(Map<String, Feature> bySha, String sha256) {
        static final Loaded NONE = new Loaded(Map.of(), "");

        /**
         * Sounds for an action on a material: the action must be listed, and the material must be the event's own one;
         * a sound of another material is never offered (a wooden knock for a glass break). Unknown material offers
         * nothing for a hit. At most five, deterministic.
         */
        List<Candidate> forEvent(AudioLibrary library, ActionEvents.Event event) {
            if (event.frame() == null || !Set.of("CONFIRMED", "REFINED").contains(event.status())) {
                return List.of();
            }
            var material = event.action() == ActionEvents.Action.FOOTSTEP ? event.surface() : event.material();
            if (material == null || material == ActionEvents.Material.UNKNOWN) {
                return List.of();
            }
            List<Candidate> out = new ArrayList<>();
            for (AudioLibrary.Sound sound : library.sounds()) {
                Feature f = bySha.get(sound.sha256());
                if (f == null || (sound.category() != Category.FOLEY && sound.category() != Category.SFX)
                        || f.checkedBy() == null || f.checkedBy().isBlank()
                        || f.impactSample() == null || f.impactSample() < 0
                        || f.impactSample() >= sound.durationMs() * 48L
                        || !f.actions().contains(event.action()) || !f.materials().contains(material)
                        || (f.surfaces() != null && !f.surfaces().isEmpty()
                                && (event.surface() == null || event.surface() == ActionEvents.Material.UNKNOWN
                                        || !f.surfaces().contains(event.surface())))) {
                    continue;
                }
                out.add(new Candidate(sound, f));
            }
            out.sort(Comparator.comparing(c -> c.sound().id()));
            return List.copyOf(out.subList(0, Math.min(5, out.size())));
        }
    }

    static Loaded load(Path libraryDirectory, AudioLibrary library, JsonMapper json) {
        Path file = libraryDirectory.resolve(FILE);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            return Loaded.NONE;
        }
        try {
            byte[] bytes = FixtureCatalog.readBounded(file, 1024 * 1024);
            SoundFeatures features = json.readValue(bytes, SoundFeatures.class);
            if (!SCHEMA.equals(features.schema()) || features.sounds() == null) {
                throw MediaFailure.blocked("MEDIA_AUDIO_UNAVAILABLE", "Unsupported sound features");
            }
            Set<String> held = library.sounds().stream().map(AudioLibrary.Sound::sha256).collect(Collectors.toSet());
            Map<String, Feature> bySha = features.sounds().stream()
                    .filter(f -> f.sha256() != null && held.contains(f.sha256()) && f.actions() != null
                            && f.materials() != null && (f.impactSample() == null || f.impactSample() >= 0))
                    .collect(Collectors.toMap(Feature::sha256, Function.identity(), (a, b) -> {
                        throw MediaFailure.blocked("MEDIA_AUDIO_UNAVAILABLE", "Duplicate sound feature");
                    }));
            return new Loaded(Map.copyOf(bySha), FixtureCatalog.sha256(bytes));
        } catch (IOException | RuntimeException e) {
            if (e instanceof MediaFailure failure) {
                throw failure;
            }
            throw MediaFailure.blocked("MEDIA_AUDIO_UNAVAILABLE", "Sound features are unreadable");
        }
    }
}
