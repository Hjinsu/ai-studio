package com.aistudio.production.media.product;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import com.aistudio.production.contract.DynamicScenePlan.Category;

import tools.jackson.databind.json.JsonMapper;

/**
 * Local, rights-verified sound library for real-media productions (BGM, Foley, SFX, ambience, comedy and transition
 * effects). Each entry pins a WAV file by SHA-256, byte length and duration and carries the V2-04 rights record plus
 * the source URL, edit permission and attribution. Entries without complete rights, commercial use, publication and
 * edit permission are rejected when the library loads, so an unverified sound can never be selected. Music is
 * never generated per video.
 */
record AudioLibrary(int schemaVersion, String libraryId, List<Sound> sounds) {
    static final int SCHEMA = 1;

    record Sound(String id, Category category, List<String> tags, String mood, int durationMs, boolean loopable,
            String file, String sha256, long bytes, String sourceUrl, boolean editAllowed, String attribution,
            FixtureCatalog.Rights rights) {}

    record Loaded(AudioLibrary library, Path directory, String librarySha256) {
        /** Reads a sound and re-verifies its pinned hash and length. */
        byte[] read(Sound sound) {
            try {
                Path file = directory.resolve(sound.file()).normalize();
                if (!file.startsWith(directory) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                        || !file.toRealPath().equals(file)) {
                    throw MediaFailure.blocked("MEDIA_AUDIO_UNAVAILABLE", "Sound file is missing or redirected");
                }
                byte[] bytes = FixtureCatalog.readBounded(file, FixtureCatalog.MAX_FILE);
                if (bytes.length != sound.bytes() || !FixtureCatalog.sha256(bytes).equals(sound.sha256())) {
                    throw MediaFailure.blocked("MEDIA_AUDIO_INTEGRITY", "Sound file hash differs from the library");
                }
                return bytes;
            } catch (IOException ex) {
                throw MediaFailure.blocked("MEDIA_AUDIO_UNAVAILABLE", "Sound file is unreadable");
            }
        }
    }

    AudioLibrary {
        sounds = List.copyOf(sounds == null ? List.of() : sounds);
    }

    static Loaded load(Path directory, JsonMapper json) {
        try {
            Path dir = directory.toRealPath();
            byte[] bytes = FixtureCatalog.readBounded(dir.resolve("library.json"), 1024 * 1024);
            AudioLibrary library = json.readValue(bytes, AudioLibrary.class);
            library.validate();
            return new Loaded(library, dir, FixtureCatalog.sha256(bytes));
        } catch (IOException | RuntimeException ex) {
            if (ex instanceof MediaFailure failure) {
                throw failure;
            }
            throw MediaFailure.blocked("MEDIA_AUDIO_UNAVAILABLE", "Sound library is unreadable");
        }
    }

    void validate() {
        if (schemaVersion != SCHEMA || libraryId == null || !libraryId.matches("[a-z0-9][a-z0-9-]{0,63}")) {
            throw MediaFailure.blocked("MEDIA_AUDIO_UNAVAILABLE", "Unsupported sound library");
        }
        Set<String> ids = new HashSet<>();
        for (Sound s : sounds) {
            if (s.id() == null || !s.id().matches("[a-z0-9-]{1,32}") || !ids.add(s.id()) || s.category() == null
                    || s.category() == Category.SILENCE || s.file() == null
                    || !s.file().matches("[a-z0-9][a-z0-9_./-]{0,120}\\.wav") || s.file().contains("..")
                    || s.sha256() == null || !s.sha256().matches("[0-9a-f]{64}") || s.bytes() < 45
                    || s.bytes() > FixtureCatalog.MAX_FILE || s.durationMs() < 50 || s.durationMs() > 600_000
                    || s.tags() == null || s.tags().isEmpty() || s.tags().size() > 24
                    || s.tags().stream().anyMatch(t -> t == null || !t.matches("[a-z0-9-]{1,32}"))
                    || s.sourceUrl() == null || !s.sourceUrl().startsWith("https://") || s.sourceUrl().length() > 512
                    || s.attribution() == null || s.attribution().length() > 512) {
                throw MediaFailure.blocked("MEDIA_AUDIO_UNAVAILABLE", "Invalid sound entry");
            }
            if (s.rights() == null || !s.rights().complete() || !s.editAllowed()) {
                throw MediaFailure.blocked("MEDIA_AUDIO_RIGHTS", "Sound " + s.id() + " lacks verified rights");
            }
        }
    }

    /**
     * Best match by category, tag overlap and mood, avoiding sounds already used in this video and, when possible,
     * recently used by the channel. Deterministic: ties break by id.
     */
    Optional<Sound> find(Category category, List<String> tags, String mood, int minDurationMs, Set<String> usedHere,
            Set<String> recentByChannel) {
        Set<String> wanted = new HashSet<>();
        for (String tag : tags) {
            wanted.add(tag.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9-]", "-"));
        }
        String wantedMood = mood == null ? "" : mood.toLowerCase(Locale.ROOT);
        return sounds.stream()
                .filter(s -> s.category() == category && !usedHere.contains(s.id()))
                .filter(s -> s.durationMs() >= minDurationMs || s.loopable())
                .filter(s -> category == Category.BGM || category == Category.AMBIENCE
                        || s.tags().stream().anyMatch(wanted::contains))
                .max(Comparator.<Sound>comparingInt(s -> (int) s.tags().stream().filter(wanted::contains).count())
                        .thenComparing(s -> s.mood() != null && wantedMood.contains(s.mood().toLowerCase(Locale.ROOT)))
                        .thenComparing(s -> !recentByChannel.contains(s.id()))
                        .thenComparing(Sound::id, Comparator.reverseOrder()));
    }
}
