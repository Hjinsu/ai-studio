package com.aistudio.production.media.product;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.DynamicScenePlan.Priority;

/**
 * Checks, before a paid stage sends anything new, that the reviewed scene plan can be scored with the configured
 * library. It does not select sounds itself: it builds the cue inputs RENDER builds (the frozen channel mood via
 * {@link CueSheet#withChannelMood}, categories, tags, scene and event order, scene start and length, narration
 * segment ranges) and runs RENDER's own {@link CueSheet#resolve}, which owns ranking, the effect length minimum
 * and the no-repeat rule. The library's schema and rights are checked by {@link AudioLibrary#load}; every selected
 * file is re-read against its pinned hash.
 *
 * <p>Before narration the scene lengths are the plan's estimates; before images they are the measured narration
 * lengths and segment ranges from the TTS alignment, exactly as RENDER lays out the timeline. A cue whose moment
 * only the final picture can confirm (an on-screen action) is placed at its scene start for this check, the way a
 * reviewed cue is re-resolved at RENDER. That makes the check never more permissive than RENDER: every cue RENDER
 * can place is placed here too, so a sound RENDER would use is never left for a later critical cue. The timing of
 * those cues is still confirmed after RENDER by the existing cue review.
 */
final class AudioReadiness {
    static final String CRITICAL_MISSING = "MEDIA_AUDIO_CRITICAL_MISSING";
    private static final Logger log = LoggerFactory.getLogger(AudioReadiness.class);

    private AudioReadiness() {}

    /**
     * The cue inputs RENDER would resolve for this plan. {@code directions} are the reviewed scenes' directions in
     * plan order. {@code sceneMs} holds measured scene lengths (missing: the plan's estimate, held inside the shot
     * limits only while it is an estimate). {@code segmentsMs} holds measured narration ranges (empty before TTS).
     */
    static List<CueSheet.SceneAudio> scenes(DynamicScenePlan plan, List<Direction> directions, String musicStyle,
            String audioStyle, Map<String, Integer> sceneMs, Map<String, int[]> segmentsMs) {
        var intents = plan.scenes();
        if (directions.size() != intents.size()) {
            throw MediaFailure.blocked("MEDIA_PLAN_INCOMPLETE", "Scene directions differ from the reviewed plan");
        }
        var scenes = new ArrayList<CueSheet.SceneAudio>();
        int start = 0;
        for (int i = 0; i < intents.size(); i++) {
            var intent = intents.get(i);
            var direction = directions.get(i);
            Integer measured = sceneMs.get(intent.id());
            int length = measured != null ? measured
                    : Math.max(500, Math.min(60_000, intent.estimatedDurationMs()));
            var shot = new Shots.Plan(intent.id(), Shots.Kind.STILL, direction, start, length, 0, 1.0, 0, 0, 0,
                    i == intents.size() - 1 ? null : direction.transition());
            var ranges = new LinkedHashMap<String, int[]>();
            for (String segment : intent.segmentIds()) {
                int[] range = segmentsMs.get(segment);
                if (range != null) {
                    ranges.put(segment, range);
                }
            }
            scenes.add(new CueSheet.SceneAudio(shot, CueSheet.withChannelMood(intent.soundEvents(), musicStyle,
                    audioStyle), ranges, null, null));
            start += length;
        }
        return scenes;
    }

    /** RENDER's resolution of these cues, with every cue the picture would have to confirm placed at scene start. */
    static CueSheet.Resolution resolution(List<CueSheet.SceneAudio> scenes, AudioLibrary library) {
        var first = CueSheet.resolve(scenes, Map.of(), library, Set.of());
        Map<String, Integer> sceneStart = new LinkedHashMap<>();
        scenes.forEach(scene -> sceneStart.put(scene.plan().sceneId(), scene.plan().startMs()));
        Map<String, Integer> positions = new LinkedHashMap<>();
        for (var cue : first.cues()) {
            if (cue.startMs() < 0) {
                positions.put(cue.key(), sceneStart.get(cue.sceneId()));
            }
        }
        return positions.isEmpty() ? first : CueSheet.resolve(scenes, positions, library, Set.of());
    }

    /** @return the blocking code, or {@code null} when every critical sound is available and intact */
    static String problem(List<CueSheet.SceneAudio> scenes, AudioLibrary.Loaded library) {
        var cues = resolution(scenes, library.library());
        for (var cue : cues.cues()) {
            if (cue.status() == CueSheet.Status.NEEDS_REVIEW && cue.priority() == Priority.CRITICAL) {
                log.warn("Critical sound {} ({}) has no library match", cue.key(), cue.category());
                return CRITICAL_MISSING;
            }
        }
        Set<String> selected = new LinkedHashSet<>();
        cues.cues().stream().filter(cue -> cue.soundId() != null).forEach(cue -> selected.add(cue.soundId()));
        for (var sound : library.library().sounds()) {
            if (!selected.contains(sound.id())) {
                continue;
            }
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
