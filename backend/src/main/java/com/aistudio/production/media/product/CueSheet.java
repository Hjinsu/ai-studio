package com.aistudio.production.media.product;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.DynamicScenePlan.AnchorType;
import com.aistudio.production.contract.DynamicScenePlan.Category;
import com.aistudio.production.contract.DynamicScenePlan.Priority;
import com.aistudio.production.contract.DynamicScenePlan.SoundEvent;

/**
 * Resolves planned {@code soundEvents} to output times on the final timeline.
 *
 * <ul>
 * <li>Edit-defined anchors (scene start/end, segment, transition) are exact on the edited timeline.</li>
 * <li>Screen events use the real picture: a procedural preset's known event, an edit event (freeze, crash zoom),
 * or the strongest motion peak of a supplier clip mapped through trim, slow motion and freeze to output PTS.
 * An AI-estimated offset alone is never adopted as a real action.</li>
 * <li>A critical cue that cannot be confirmed waits for user review; a non-critical one is omitted (the scene
 * keeps its bed/ambience or silence). A user-confirmed position replaces the estimate and is recorded.</li>
 * <li>Every placed effect needs a rights-verified library sound; a missing critical sound also waits.</li>
 * </ul>
 * The sheet hash covers the shots (including clip hashes) and all cue decisions, so changing a clip or cut
 * invalidates previously accepted cue positions.
 */
final class CueSheet {
    enum Status { CONFIRMED, PLACED, NEEDS_REVIEW, OMITTED }

    enum Basis { EDIT, PRESET, MOTION_PEAK, USER, ESTIMATE_REJECTED, NO_SOUND }

    record Cue(String sceneId, String eventId, Category category, int startMs, int durationMs, double gainDb,
            Priority priority, Status status, Basis basis, String soundId) {
        String key() {
            return sceneId + "/" + eventId;
        }
    }

    record Resolution(List<Cue> cues, boolean awaitingReview, String sha256) {
        Resolution {
            cues = List.copyOf(cues);
        }

        List<Cue> placed() {
            return cues.stream().filter(c -> c.status() == Status.CONFIRMED || c.status() == Status.PLACED).toList();
        }
    }

    /** Inputs for one scene: its plan, sound intents, segment output ranges and clip analysis (CLIP only). */
    record SceneAudio(Shots.Plan plan, List<SoundEvent> events, Map<String, int[]> segmentsMs,
            MotionProbe.Result probe, String mediaSha256) {}

    private CueSheet() {}

    /**
     * The sound intents RENDER resolves for one scene: the frozen channel music style (BGM) or audio style (every
     * other category) leads the event's own mood, so a library tie is broken toward the channel's sound. The
     * pre-dispatch audio check uses this same function, so both rank candidates identically.
     */
    static List<SoundEvent> withChannelMood(List<SoundEvent> events, String musicStyle, String audioStyle) {
        return events.stream().map(event -> {
            String preferred = event.category() == Category.BGM ? musicStyle : audioStyle;
            String mood = preferred.replace('_', ' ') + " " + java.util.Objects.toString(event.mood(), "");
            return new SoundEvent(event.id(), event.category(), event.subjectAction(), mood, event.searchTags(),
                    event.anchor(), event.estimatedOffsetMs(), event.durationMs(), event.suggestedGainDb(),
                    event.priority(), event.portrayal());
        }).toList();
    }

    static Resolution resolve(List<SceneAudio> scenes, Map<String, Integer> userPositions, AudioLibrary library,
            Set<String> recentByChannel) {
        List<Cue> cues = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (SceneAudio scene : scenes) {
            Shots.Plan plan = scene.plan();
            int sceneStart = plan.startMs();
            int sceneEnd = sceneStart + plan.durationMs();
            for (SoundEvent event : scene.events()) {
                String key = plan.sceneId() + "/" + event.id();
                int duration = event.durationMs() == null ? defaultDuration(event.category(), plan.durationMs())
                        : event.durationMs();
                double gain = event.suggestedGainDb() == null ? defaultGain(event.category()) : event.suggestedGainDb();
                Integer at;
                Basis basis;
                Integer user = userPositions.get(key);
                if (user != null) {
                    if (user < sceneStart || user > sceneEnd) {
                        throw MediaFailure.blocked("MEDIA_CUE_ADJUSTMENT_INVALID", "Adjusted cue is outside its scene");
                    }
                    at = user;
                    basis = Basis.USER;
                } else {
                    var anchored = anchor(scene, event, duration);
                    at = anchored == null ? null : anchored[0];
                    basis = anchored == null ? Basis.ESTIMATE_REJECTED : Basis.values()[anchored[1]];
                }
                if (at == null) {
                    cues.add(new Cue(plan.sceneId(), event.id(), event.category(), -1, duration, gain, event.priority(),
                            event.priority() == Priority.CRITICAL ? Status.NEEDS_REVIEW : Status.OMITTED, basis, null));
                    continue;
                }
                int start = Math.max(0, Math.min(at, sceneEnd - 1));
                if (event.category() == Category.SILENCE) {
                    cues.add(new Cue(plan.sceneId(), event.id(), Category.SILENCE, start,
                            Math.min(duration, sceneEnd - start), 0, event.priority(), Status.PLACED, basis, null));
                    continue;
                }
                boolean bed = event.category() == Category.BGM || event.category() == Category.AMBIENCE;
                int needed = bed ? Math.max(1, sceneEnd - start) : duration;
                var sound = library == null ? null : library.find(event.category(), event.searchTags(), event.mood(),
                        bed ? 0 : Math.min(needed, 400), event.category() == Category.BGM
                                ? Set.of() : used, recentByChannel).orElse(null);
                if (sound == null) {
                    cues.add(new Cue(plan.sceneId(), event.id(), event.category(), start, needed, gain, event.priority(),
                            event.priority() == Priority.CRITICAL ? Status.NEEDS_REVIEW : Status.OMITTED,
                            Basis.NO_SOUND, null));
                    continue;
                }
                used.add(sound.id());
                int length = bed ? needed : Math.min(needed, sound.loopable() ? needed : sound.durationMs());
                Status status = basis == Basis.EDIT ? Status.PLACED : Status.CONFIRMED;
                cues.add(new Cue(plan.sceneId(), event.id(), event.category(), start, length, gain, event.priority(),
                        status, basis, sound.id()));
            }
        }
        boolean waiting = cues.stream().anyMatch(c -> c.status() == Status.NEEDS_REVIEW);
        return new Resolution(cues, waiting, hash(scenes, cues));
    }

    /** @return {outputMs, basis ordinal} or {@code null} when the moment cannot be confirmed from the picture */
    private static int[] anchor(SceneAudio scene, SoundEvent event, int duration) {
        Shots.Plan plan = scene.plan();
        int start = plan.startMs();
        int end = start + plan.durationMs();
        var anchor = event.anchor();
        return switch (anchor.type()) {
            case SCENE_START -> new int[] {start + event.estimatedOffsetMs(), Basis.EDIT.ordinal()};
            case SCENE_END -> new int[] {Math.max(start, end - duration - event.estimatedOffsetMs()), Basis.EDIT.ordinal()};
            case TRANSITION -> new int[] {Math.max(start, end - Shots.TRANSITION_MS / 2 - duration / 4), Basis.EDIT.ordinal()};
            case SEGMENT -> {
                int[] range = scene.segmentsMs().get(anchor.reference());
                yield range == null ? null : new int[] {range[0] + event.estimatedOffsetMs(), Basis.EDIT.ordinal()};
            }
            case SCREEN_EVENT -> screen(scene, anchor.reference());
        };
    }

    private static int[] screen(SceneAudio scene, String reference) {
        Shots.Plan plan = scene.plan();
        switch (plan.kind()) {
            case SPRITE -> {
                Integer at = Shots.spriteEvents(plan.direction().subject(), plan.durationMs()).get(reference);
                return at == null ? null : new int[] {plan.startMs() + at, Basis.PRESET.ordinal()};
            }
            case CLIP -> {
                MotionProbe.Result probe = scene.probe();
                if (probe == null || !probe.motion() || !probe.confidentPeak()) {
                    return null;
                }
                return new int[] {plan.outputMs(probe.peakMs()), Basis.MOTION_PEAK.ordinal()};
            }
            default -> {
                Integer hit = Shots.hitShotMs(plan);
                return hit == null ? null : new int[] {plan.startMs() + hit, Basis.EDIT.ordinal()};
            }
        }
    }

    static int defaultDuration(Category category, int sceneMs) {
        return switch (category) {
            case BGM, AMBIENCE -> sceneMs;
            case TRANSITION_SFX -> 600;
            case COMEDY_SFX, SFX -> 900;
            case FOLEY -> 700;
            case SILENCE -> 800;
        };
    }

    static double defaultGain(Category category) {
        return switch (category) {
            case BGM -> -16;
            case AMBIENCE -> -24;
            case FOLEY -> -10;
            case SFX, COMEDY_SFX -> -8;
            case TRANSITION_SFX -> -12;
            case SILENCE -> 0;
        };
    }

    private static String hash(List<SceneAudio> scenes, List<Cue> cues) {
        List<Object> shots = new ArrayList<>();
        for (SceneAudio scene : scenes) {
            Map<String, Object> s = new LinkedHashMap<>();
            var p = scene.plan();
            s.put("scene", p.sceneId());
            s.put("kind", p.kind().name());
            s.put("start", p.startMs());
            s.put("duration", p.durationMs());
            s.put("clip", p.clipMs());
            s.put("slow", Shots.fmt(p.slowFactor()));
            s.put("hit", p.hitMs());
            s.put("freeze", p.freezeMs());
            s.put("tail", p.stillTailMs());
            s.put("transition", p.transitionOut() == null ? "END" : p.transitionOut().name());
            s.put("media", scene.mediaSha256() == null ? "" : scene.mediaSha256());
            shots.add(s);
        }
        List<Object> decisions = new ArrayList<>();
        for (Cue c : cues) {
            decisions.add(List.of(c.key(), c.category().name(), c.startMs(), c.durationMs(), Shots.fmt(c.gainDb()),
                    c.status().name(), c.basis().name(), c.soundId() == null ? "" : c.soundId()));
        }
        return CanonicalJson.sha256(Map.of("shots", shots, "cues", decisions));
    }

    static boolean anchoredToScreen(SoundEvent event) {
        return event.anchor().type() == AnchorType.SCREEN_EVENT;
    }

    static DynamicScenePlan.Anchor screen(String reference) {
        return new DynamicScenePlan.Anchor(AnchorType.SCREEN_EVENT, reference);
    }
}
