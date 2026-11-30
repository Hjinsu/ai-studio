package com.aistudio.production.media.product;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.DynamicScenePlan.Category;
import com.aistudio.production.contract.DynamicScenePlan.Priority;

/**
 * Checks, before a paid stage freezes or sends anything, that the reviewed scene plan can be scored with the
 * configured library under the same selection contract RENDER uses ({@link CueSheet#resolve}): category, tag
 * overlap except for beds, the minimum length of an effect, no repeat of an effect within one video, and no
 * channel-history preference. The library's schema and rights are checked by {@link AudioLibrary#load}; every
 * selected file is re-read against its pinned hash. RENDER keeps its own checks; this only moves the failure
 * ahead of the spend.
 */
final class AudioReadiness {
    static final String CRITICAL_MISSING = "MEDIA_AUDIO_CRITICAL_MISSING";
    private static final Logger log = LoggerFactory.getLogger(AudioReadiness.class);

    private AudioReadiness() {}

    /**
     * @param sceneMs scene length per scene id; a missing entry uses the plan's estimate. Under the current
     *                contract only the bed default depends on it, and beds have no minimum length.
     * @return the blocking code, or {@code null} when every critical sound is available and intact
     */
    static String problem(DynamicScenePlan plan, Map<String, Integer> sceneMs, AudioLibrary.Loaded library) {
        Set<String> used = new HashSet<>();
        Map<String, AudioLibrary.Sound> selected = new LinkedHashMap<>();
        for (var scene : plan.scenes()) {
            int length = sceneMs.getOrDefault(scene.id(), scene.estimatedDurationMs());
            for (var event : scene.soundEvents()) {
                if (event.category() == Category.SILENCE) {
                    continue;
                }
                boolean bed = event.category() == Category.BGM || event.category() == Category.AMBIENCE;
                int duration = event.durationMs() == null ? CueSheet.defaultDuration(event.category(), length)
                        : event.durationMs();
                var sound = library.library().find(event.category(), event.searchTags(), event.mood(),
                        bed ? 0 : Math.min(duration, 400), event.category() == Category.BGM ? Set.of() : used,
                        Set.of()).orElse(null);
                if (sound == null) {
                    if (event.priority() == Priority.CRITICAL) {
                        log.warn("Critical sound {}/{} ({}, tags {}) has no library match", scene.id(), event.id(),
                                event.category(), event.searchTags());
                        return CRITICAL_MISSING;
                    }
                    continue;
                }
                used.add(sound.id());
                selected.put(sound.id(), sound);
            }
        }
        for (var sound : selected.values()) {
            try {
                library.read(sound);
            } catch (MediaFailure failure) {
                log.warn("Library sound {} failed verification: {}", sound.id(), failure.code());
                return failure.code();
            }
        }
        return null;
    }
}
