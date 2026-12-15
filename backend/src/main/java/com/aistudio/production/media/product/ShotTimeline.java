package com.aistudio.production.media.product;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.aistudio.content.command.CanonicalJson;

/**
 * {@code shot-plan-1}: the deterministic shot plan of {@code v2-media-3} (V2-05B §26). Every boundary is an absolute
 * sample position of the stored PCM, converted to a frame once, with integers only, so shot frames always add up to the
 * frames of the whole narration. Shots map to script segments as the reviewed plan declares; nothing is re-split, padded,
 * frozen or slowed down to fit a supplier bucket. A plan that does not fit is held for a new plan.
 */
final class ShotTimeline {
    static final int FPS = 30;
    static final int MIN_SHOT = 30;
    static final int BUCKET_SHORT = 150;
    static final int BUCKET_LONG = 300;
    static final int MAX_FRAMES = 180 * FPS;
    static final String VERSION = "shot-plan-1";

    /** @param musts plan elements (characters, required actions, thumbnail) that a merge may not silently drop */
    record Shot(String id, List<String> segmentIds, int transitionFrames, Set<String> musts) {
        Shot {
            segmentIds = List.copyOf(segmentIds);
            musts = Set.copyOf(musts);
        }
    }

    record Scene(String id, List<String> segmentIds, List<Shot> shots) {
        Scene {
            segmentIds = List.copyOf(segmentIds);
            shots = List.copyOf(shots);
        }
    }

    /** Silence the plan asks for after a segment; only a measured boundary can take it. */
    record Pause(String afterSegmentId, int ms) {}

    record Inputs(String scenesSha256, String ttsInputSha256, String pcmSha256, String alignmentSha256,
            int bucketMarginFrames) {}

    /**
     * @param need frames the clip must deliver, transition overlaps included; @param bucketSeconds requested clip length
     * @param estimated the shot starts at an estimated sentence boundary
     */
    record PlannedShot(String id, String sceneId, List<String> segmentIds, long startSample, long endSample, int startFrame,
            int endFrame, int frames, int overlapBefore, int overlapAfter, int need, int bucketSeconds, boolean estimated,
            List<String> mergedFrom) {}

    record Plan(String version, int sampleRate, long samples, int frames, Inputs inputs, List<PlannedShot> shots,
            List<String> insertedPauses, String sha256) {
        int clipSeconds() {
            return shots.stream().mapToInt(PlannedShot::bucketSeconds).sum();
        }
    }

    private ShotTimeline() {}

    static int frame(long sample, int rate) {
        return Math.toIntExact((sample * FPS + rate / 2) / rate);
    }

    static Plan plan(MeasuredAlignment alignment, List<Scene> scenes, List<Pause> pauses, Inputs inputs) {
        int rate = alignment.sampleRate();
        if (inputs.bucketMarginFrames() < 0 || inputs.bucketMarginFrames() >= MIN_SHOT) {
            throw new IllegalArgumentException("Invalid bucket margin");
        }
        Map<String, long[]> ranges = new HashMap<>();
        Set<String> estimated = new LinkedHashSet<>();
        List<String> inserted = new ArrayList<>();
        long total = shift(alignment, pauses, ranges, estimated, inserted);
        if (total > (long) MAX_FRAMES * rate / FPS) {
            throw MediaFailure.blocked("MEDIA_DURATION_EXCEEDED", "The narration is longer than 180 seconds");
        }
        requireCover(alignment, scenes);
        List<Draft> drafts = new ArrayList<>();
        for (Scene scene : scenes) {
            List<Draft> shots = merge(boundaries(scene, ranges, rate, estimated), rate);
            drafts.addAll(shots);
        }
        List<PlannedShot> planned = new ArrayList<>();
        for (int i = 0; i < drafts.size(); i++) {
            Draft draft = drafts.get(i);
            int in = i == 0 ? 0 : drafts.get(i - 1).transition;
            int out = i == drafts.size() - 1 ? 0 : draft.transition;
            int frames = draft.frames(rate);
            if (frames - (in + 1) / 2 - out / 2 < 1) {
                throw insufficient(draft.id + " is covered by its transitions");
            }
            int before = in / 2;
            int after = (out + 1) / 2;
            int need = frames + before + after;
            int margin = inputs.bucketMarginFrames();
            if (need > BUCKET_LONG - margin) {
                throw insufficient(draft.id + " needs " + need + " frames");
            }
            planned.add(new PlannedShot(draft.id, draft.sceneId, List.copyOf(draft.segments), draft.start, draft.end,
                    frame(draft.start, rate), frame(draft.end, rate), frames, before, after, need,
                    need <= BUCKET_SHORT - margin ? 5 : 10, draft.estimated, List.copyOf(draft.merged)));
        }
        int frames = frame(total, rate);
        if (planned.stream().mapToInt(PlannedShot::frames).sum() != frames) {
            throw new IllegalStateException("Shot frames do not add up to the narration");
        }
        Map<String, Object> hashed = new LinkedHashMap<>();
        hashed.put("version", VERSION);
        hashed.put("sampleRate", rate);
        hashed.put("samples", total);
        hashed.put("scenes", inputs.scenesSha256());
        hashed.put("ttsInput", inputs.ttsInputSha256());
        hashed.put("pcm", inputs.pcmSha256());
        hashed.put("alignment", inputs.alignmentSha256());
        hashed.put("margin", inputs.bucketMarginFrames());
        hashed.put("pauses", inserted);
        hashed.put("shots", planned.stream().map(ShotTimeline::fields).toList());
        return new Plan(VERSION, rate, total, frames, inputs, List.copyOf(planned), List.copyOf(inserted),
                CanonicalJson.sha256(hashed));
    }

    static Plan actions(com.aistudio.production.contract.ProductionSpec spec, String specHash, int margin) {
        if (margin < 0 || margin >= MIN_SHOT) {
            throw new IllegalArgumentException("Invalid bucket margin");
        }
        var events = new java.util.HashSet<String>();
        List<PlannedShot> shots = new ArrayList<>();
        int start = 0;
        int in = 0;
        for (var scene : spec.scenes()) {
            for (var shot : scene.shots()) {
                var action = shot.action();
                int out = shot.transitionFrames();
                if (action == null || java.util.stream.Stream.of(action.eventId(), action.startState(),
                        action.endState(), action.camera()).anyMatch(s -> s == null || s.isBlank())
                        || !events.add(action.eventId()) || action.soundCandidates() == null
                        || action.frames() < MIN_SHOT || action.frames() > BUCKET_LONG
                        || action.frames() <= (in + 1) / 2 + out / 2) {
                    throw insufficient("Invalid action " + shot.id());
                }
                int end = start + action.frames();
                int need = action.frames() + in / 2 + (out + 1) / 2;
                if (end > MAX_FRAMES || need > BUCKET_LONG - margin) {
                    throw insufficient("Action exceeds clip or timeline " + shot.id());
                }
                shots.add(new PlannedShot(shot.id(), scene.id(), shot.segmentIds(), start * 1600L, end * 1600L,
                        start, end, action.frames(), in / 2, (out + 1) / 2, need,
                        need <= BUCKET_SHORT - margin ? 5 : 10, true, List.of(shot.id())));
                start = end;
                in = out;
            }
        }
        if (shots.isEmpty() || in != 0) {
            throw insufficient("Missing final action cut");
        }
        return new Plan("action-plan-1", 48000, start * 1600L, start, null, List.copyOf(shots), List.of(),
                com.aistudio.production.contract.PlanningJson.encode(Map.of("spec", specHash, "shots", shots)).hash());
    }

    /** One frame short is short: the clip is held, never stretched, frozen or padded. */
    static void requireClip(PlannedShot shot, int actualFrames, int firstFrame) {
        if (firstFrame < 0 || actualFrames - firstFrame < shot.need()) {
            throw MediaFailure.blocked("MEDIA_CLIP_SHORT", shot.id() + " needs " + shot.need() + " frames, got "
                    + (actualFrames - Math.max(0, firstFrame)));
        }
    }

    // ---------------------------------------------------------------- samples
    /** Inserts the planned silence and moves every later boundary; returns the final sample count. */
    private static long shift(MeasuredAlignment alignment, List<Pause> pauses, Map<String, long[]> ranges,
            Set<String> estimated, List<String> inserted) {
        Map<String, Pause> byId = new HashMap<>();
        for (Pause pause : pauses) {
            if (pause.ms() < 1 || pause.ms() > 5_000 || byId.put(pause.afterSegmentId(), pause) != null) {
                throw MediaFailure.blocked("MEDIA_PLAN_INCOMPLETE", "Invalid planned pause");
            }
        }
        long offset = 0;
        var segments = alignment.segments();
        for (int i = 0; i < segments.size(); i++) {
            var segment = segments.get(i);
            if (i > 0 && !segment.measured()) {
                estimated.add(segment.segmentId());
            }
            long start = segment.startSample() + offset;
            Pause pause = byId.remove(segment.segmentId());
            if (pause != null) {
                if (i == segments.size() - 1 || !segments.get(i + 1).measured()) {
                    throw MediaFailure.blocked("MEDIA_BOUNDARY_UNVERIFIED",
                            "Planned silence needs a measured pause after " + segment.segmentId());
                }
                offset += ((long) pause.ms() * alignment.sampleRate() + 500) / 1000;
                inserted.add(segment.segmentId() + ":" + pause.ms());
            }
            // inserted silence belongs to the shot that holds the segment before it
            ranges.put(segment.segmentId(), new long[] {start, segment.endSample() + offset});
        }
        if (!byId.isEmpty()) {
            throw MediaFailure.blocked("MEDIA_PLAN_INCOMPLETE", "Planned pause refers to an unknown segment");
        }
        return alignment.sampleCount() + offset;
    }

    private static void requireCover(MeasuredAlignment alignment, List<Scene> scenes) {
        List<String> covered = new ArrayList<>();
        scenes.forEach(scene -> covered.addAll(scene.segmentIds()));
        if (!covered.equals(alignment.segments().stream().map(MeasuredAlignment.Segment::segmentId).toList())) {
            throw MediaFailure.blocked("MEDIA_ALIGNMENT_INVALID", "Scenes do not cover the script in order");
        }
    }

    private static List<Draft> boundaries(Scene scene, Map<String, long[]> ranges, int rate, Set<String> estimated) {
        List<Draft> drafts = new ArrayList<>();
        List<String> covered = new ArrayList<>();
        var shots = scene.shots();
        for (int i = 0; i < shots.size();) {
            Shot shot = shots.get(i);
            if (shot.segmentIds().isEmpty() || shot.transitionFrames() < 0 || shot.transitionFrames() > FPS) {
                throw insufficient(shot.id() + " has no segment or an invalid transition");
            }
            int sharing = 1;
            if (shot.segmentIds().size() == 1) {
                while (i + sharing < shots.size() && shots.get(i + sharing).segmentIds().equals(shot.segmentIds())) {
                    sharing++;
                }
            }
            long start = range(ranges, shot.segmentIds().getFirst())[0];
            long end = range(ranges, shot.segmentIds().getLast())[1];
            for (int part = 0; part < sharing; part++) {
                Shot current = shots.get(i + part);
                drafts.add(new Draft(current, scene.id(), start + (end - start) * part / sharing,
                        start + (end - start) * (part + 1) / sharing,
                        part == 0 && estimated.contains(shot.segmentIds().getFirst())));
            }
            covered.addAll(shot.segmentIds());
            i += sharing;
        }
        if (!covered.equals(scene.segmentIds())) {
            throw insufficient("Shots of " + scene.id() + " do not partition its segments in order");
        }
        return drafts;
    }

    private static long[] range(Map<String, long[]> ranges, String id) {
        long[] range = ranges.get(id);
        if (range == null) {
            throw insufficient("Unknown segment " + id);
        }
        return range;
    }

    /** A shot under one second joins the next shot of its scene (the last one the previous), keeping that shot's plan. */
    private static List<Draft> merge(List<Draft> drafts, int rate) {
        for (int i = 0; drafts.size() > 1 && i < drafts.size(); i++) {
            Draft small = drafts.get(i);
            if (small.frames(rate) >= MIN_SHOT) {
                continue;
            }
            boolean last = i == drafts.size() - 1;
            Draft keep = drafts.get(last ? i - 1 : i + 1);
            if (!keep.musts.containsAll(small.musts)) {
                throw insufficient("Merging " + small.id + " would drop required elements");
            }
            if (last) {
                keep.end = small.end;
                keep.transition = small.transition; // outgoing transition of the later shot
                keep.add(keep.segments.size(), small.segments);
            } else {
                keep.start = small.start;
                keep.estimated = small.estimated;
                keep.add(0, small.segments);
            }
            keep.merged.add(small.id);
            keep.merged.addAll(small.merged);
            drafts.remove(i);
            i = -1;
        }
        return drafts;
    }

    private static Map<String, Object> fields(PlannedShot s) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("id", s.id());
        f.put("scene", s.sceneId());
        f.put("segments", s.segmentIds());
        f.put("startSample", s.startSample());
        f.put("endSample", s.endSample());
        f.put("startFrame", s.startFrame());
        f.put("endFrame", s.endFrame());
        f.put("before", s.overlapBefore());
        f.put("after", s.overlapAfter());
        f.put("need", s.need());
        f.put("bucket", s.bucketSeconds());
        f.put("estimated", s.estimated());
        f.put("merged", s.mergedFrom());
        return f;
    }

    private static MediaFailure insufficient(String detail) {
        return MediaFailure.blocked("MEDIA_SHOT_PLAN_INSUFFICIENT", detail);
    }

    private static final class Draft {
        final String id;
        final String sceneId;
        final List<String> segments;
        final Set<String> musts;
        final List<String> merged = new ArrayList<>();
        long start;
        long end;
        int transition;
        boolean estimated;

        Draft(Shot shot, String sceneId, long start, long end, boolean estimated) {
            this.id = shot.id();
            this.sceneId = sceneId;
            this.segments = new ArrayList<>(shot.segmentIds());
            this.musts = shot.musts();
            this.transition = shot.transitionFrames();
            this.start = start;
            this.end = end;
            this.estimated = estimated;
        }

        void add(int at, List<String> ids) {
            segments.addAll(at, ids.stream().filter(id -> !segments.contains(id)).toList());
        }

        int frames(int rate) {
            return frame(end, rate) - frame(start, rate);
        }
    }
}
