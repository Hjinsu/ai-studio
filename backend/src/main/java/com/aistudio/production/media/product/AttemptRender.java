package com.aistudio.production.media.product;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.MediaAssets.Stored;
import com.aistudio.production.contract.MediaEffectPort.Payload;
import com.aistudio.production.contract.MediaProcessRunner.Scratch;
import com.aistudio.production.contract.MediaStageWork.Context;
import com.aistudio.production.contract.MediaStageWork.Outcome;
import com.aistudio.production.contract.MediaStageWork.Result;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.media.storage.LocalMediaAssets;
import com.aistudio.production.media.storage.MediaWorkMapper;
import com.aistudio.production.planning.PlanningResultMapper;

import tools.jackson.databind.json.JsonMapper;

/**
 * SUBTITLE, RENDER, METADATA and QC of {@code v2-media-3} from the plan frozen at the end of IMAGE. It uses the existing
 * composer, mix, cue, review and QC code. Clips are cut to the exact planned frames: no still tail, freeze, slow motion or
 * padding. A clip or narration that differs from the plan stops the stage.
 */
@Component
public class AttemptRender {
    /** A planned pause: {@code samples} of silence at {@code atSample} of the stored PCM. */
    public record Silence(long atSample, long samples) {}

    public record Shot(String id, String sceneId, int startFrame, int frames, int before, int after, int need,
            String imageTarget, String imageSha256, String clipTarget, String clipSha256) {}

    /** The input of RENDER; the other local stages are bound to its hash. */
    public record Plan(int schemaVersion, String scriptSha256, String specSha256, String shotPlanSha256, int frames,
            String narrationTarget, String pcmSha256, List<Silence> silences, Map<String, int[]> segmentsMs,
            List<Shot> shots) {}

    private final StageSupport support;
    private final AttemptMedia media;
    private final LocalMediaAssets assets;
    private final MediaWorkMapper items;
    private final PlanningResultMapper planning;
    private final MediaCueReviews cueReviews;
    private final MediaMotionReviews motionReviews;
    private final JsonMapper json;
    private final String audioRoot;

    AttemptRender(StageSupport support, AttemptMedia media, LocalMediaAssets assets, MediaWorkMapper items,
            PlanningResultMapper planning, MediaCueReviews cueReviews, MediaMotionReviews motionReviews, JsonMapper json,
            @Value("${ai-studio.production.media.audio-library-root:}") String audioRoot) {
        this.support = support;
        this.media = media;
        this.assets = assets;
        this.items = items;
        this.planning = planning;
        this.cueReviews = cueReviews;
        this.motionReviews = motionReviews;
        this.json = json;
        this.audioRoot = audioRoot;
    }

    public Result run(Context context) {
        try {
            return local(context);
        } catch (MediaFailure failure) {
            return new Result(failure.kind() == MediaFailure.Kind.RETRY ? Outcome.RETRY : Outcome.BLOCKED, failure.code());
        } catch (IOException failure) {
            return new Result(Outcome.RETRY, "MEDIA_PUBLISH_FAILED");
        }
    }

    private Result local(Context context) throws IOException {
        if (context.items().size() != 1) {
            return blocked("MEDIA_INPUT_INCOMPLETE");
        }
        var item = context.items().getFirst();
        if ("APPLIED".equals(item.state())) {
            return applied();
        }
        var profile = json.readValue(context.profileJson(), RealMediaProfile.class);
        if (profile.subtitlesEnabled()) {
            return blocked("MEDIA_REAL_SUBTITLE_UNSUPPORTED");
        }
        var rows = items.items(context.owner().requestId(), ProductionStage.RENDER);
        if (rows.size() != 1 || !PlanningJson.matches(rows.getFirst().inputJson(), rows.getFirst().inputSha256())) {
            return blocked("MEDIA_PLAN_INTEGRITY");
        }
        String planHash = rows.getFirst().inputSha256();
        var plan = json.readValue(rows.getFirst().inputJson(), Plan.class);
        if (context.stage() != ProductionStage.RENDER
                && !planHash.equals(json.readTree(item.inputJson()).path("planSha256").asString(""))) {
            return blocked("MEDIA_PLAN_INTEGRITY");
        }
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("schemaVersion", 1);
        base.put("planSha256", planHash);
        base.put("scriptSha256", plan.scriptSha256());
        base.put("specSha256", plan.specSha256());
        base.put("shotPlanSha256", plan.shotPlanSha256());
        base.put("profileSha256", context.profileHash());
        base.put("subtitles", "OFF");
        switch (context.stage()) {
            case SUBTITLE -> assets.publish(context, List.of());
            case METADATA -> {
                Map<String, Object> metadata = new LinkedHashMap<>(base);
                metadata.put("durationMs", ms(plan.frames()));
                metadata.put("shots", plan.shots());
                assets.publish(context, List.of(payload(Role.MEDIA_METADATA, support.encode(metadata), base)));
            }
            case RENDER, QC -> {
                return renderOrVerify(context, plan, base, profile);
            }
            default -> {
                return blocked("MEDIA_STAGE_UNSUPPORTED");
            }
        }
        return applied();
    }

    private Result renderOrVerify(Context context, Plan plan, Map<String, Object> base, RealMediaProfile profile)
            throws IOException {
        var accepted = planning.accepted(context.owner().requestId(), ProductionStage.SCENES);
        if (accepted == null || !PlanningJson.matches(accepted.bodyJson(), accepted.bodyHash())) {
            return blocked("MEDIA_PLANNING_MISMATCH");
        }
        var scenes = json.readValue(accepted.bodyJson(), ProductionPlanning.SpecScenes.class);
        if (scenes.spec() == null || !PlanningJson.encode(scenes.spec()).hash().equals(plan.specSha256())) {
            return blocked("MEDIA_PLANNING_MISMATCH");
        }
        var tools = MediaTools.open(support.runner(), new Scratch(context.owner().requestId(),
                context.items().getFirst().id(), context.attemptNo()), context.cancelled());
        var composer = new RealComposer(tools, json);
        List<RealComposer.ExactShot> exact = new ArrayList<>();
        Map<String, Stored> clips = new LinkedHashMap<>();
        Map<String, MotionProbe.Result> probes = new LinkedHashMap<>();
        List<RealQc.SceneEvidence> evidence = new ArrayList<>();
        for (int i = 0; i < plan.shots().size(); i++) {
            Shot shot = plan.shots().get(i);
            Stored clip = media.stored(context, ProductionStage.IMAGE, shot.clipTarget(), Role.NORMALIZED_VIDEO);
            Stored image = media.stored(context, ProductionStage.IMAGE, shot.imageTarget(), Role.NORMALIZED_IMAGE);
            if (!clip.identity().sha256().equals(shot.clipSha256())
                    || !image.identity().sha256().equals(shot.imageSha256())) {
                return blocked("MEDIA_RENDER_INPUT_CHANGED");
            }
            byte[] bytes = support.read(context, clip);
            clips.put(shot.id(), clip);
            var cut = new RealComposer.ExactShot(bytes, shot.frames(), shot.before(), shot.after());
            probes.put(shot.id(), composer.probe("motion" + i + ".mp4", cut)); // what the edit shows, never a removed part
            exact.add(cut);
        }
        // Subject motion is planned per scene; the scene's first shot stands for it in the existing motion review.
        List<MediaMotionReviews.Scene> uncertain = new ArrayList<>();
        for (var intent : scenes.dynamicPlan().scenes()) {
            var own = plan.shots().stream().filter(shot -> shot.sceneId().equals(intent.id())).toList();
            if (own.isEmpty()) {
                return blocked("MEDIA_PLANNING_MISMATCH");
            }
            Shot first = own.getFirst();
            var moving = own.stream().map(shot -> probes.get(shot.id())).filter(MotionProbe.Result::motion).findFirst()
                    .orElse(probes.get(first.id()));
            evidence.add(new RealQc.SceneEvidence(first.id(), intent.subjectMotionRequired(), Shots.Kind.CLIP, moving));
            if (intent.subjectMotionRequired() && !moving.motion()) {
                var reviewed = scenes.scenes().stream().filter(s -> s.id().equals(intent.id())).findFirst().orElseThrow();
                uncertain.add(new MediaMotionReviews.Scene(first.id(), Long.toString(clips.get(first.id()).id()),
                        clips.get(first.id()).identity().sha256(), java.util.Objects.toString(reviewed.direction(), ""),
                        java.util.Objects.toString(reviewed.visualDescription(), ""), "SUBJECT_MOTION_UNCERTAIN"));
            }
        }
        List<CueSheet.SceneAudio> sceneAudio = sceneAudio(plan, scenes, profile, probes, clips);
        boolean sounds = sceneAudio.stream().flatMap(scene -> scene.events().stream())
                .anyMatch(event -> event.category() != DynamicScenePlan.Category.SILENCE);
        AudioLibrary.Loaded library = sounds ? library() : null;
        String librarySha = library == null ? "" : library.librarySha256();
        var cues = CueSheet.resolve(sceneAudio, Map.of(), library == null ? null : library.library(), Set.of());
        if (cues.awaitingReview()) {
            var waiting = cues.cues().stream().filter(cue -> cue.status() == CueSheet.Status.NEEDS_REVIEW).toList();
            if (waiting.stream().anyMatch(cue -> cue.basis() == CueSheet.Basis.NO_SOUND)) {
                return blocked("MEDIA_AUDIO_UNAVAILABLE");
            }
            var required = waiting.stream().map(cue -> {
                var audio = sceneAudio.stream().filter(a -> a.plan().sceneId().equals(cue.sceneId())).findFirst().orElseThrow();
                return new MediaCueReviews.Cue(cue.key(), cue.sceneId(), cue.category().name(), audio.plan().startMs(),
                        audio.plan().startMs() + audio.plan().durationMs() - 1, null);
            }).toList();
            String hash = PlanningJson.encode(Map.of("plan", base.get("planSha256"), "cues", cues.sha256(),
                    "library", librarySha)).hash();
            var review = context.stage() == ProductionStage.RENDER
                    ? cueReviews.pending(context.owner(), hash, required) : cueReviews.read(context.owner().requestId());
            if (review == null || !hash.equals(review.sourceSha256())) {
                return blocked("MEDIA_CUE_REVIEW_STALE");
            }
            if (review.positions() == null) {
                return new Result(Outcome.HOLD, "MEDIA_CUE_REVIEW_REQUIRED");
            }
            cues = CueSheet.resolve(sceneAudio, review.positions(), library == null ? null : library.library(), Set.of());
            if (cues.awaitingReview()) {
                return blocked("MEDIA_AUDIO_UNAVAILABLE");
            }
        }
        String motionHash = "";
        Set<String> approvals = Set.of();
        if (!uncertain.isEmpty()) {
            motionHash = PlanningJson.encode(Map.of("plan", base.get("planSha256"), "targets", uncertain)).hash();
            var review = context.stage() == ProductionStage.RENDER
                    ? motionReviews.pending(context.owner(), motionHash, uncertain)
                    : motionReviews.read(context.owner().requestId());
            if (review == null || !motionHash.equals(review.sourceSha256()) || !review.approvals().keySet()
                    .containsAll(uncertain.stream().map(MediaMotionReviews.Scene::sceneId).toList())) {
                return context.stage() == ProductionStage.RENDER
                        ? new Result(Outcome.HOLD, MediaMotionReviews.HOLD_CODE) : blocked("MEDIA_MOTION_REVIEW_STALE");
            }
            approvals = review.approvals().keySet();
        }
        if (context.stage() == ProductionStage.RENDER) {
            var output = composer.composeExact(exact, narration(context, plan), cues, library, plan.frames());
            var lineage = new LinkedHashMap<String, Object>(base);
            lineage.put("mix", output.report());
            lineage.put("cueSheetSha256", cues.sha256());
            lineage.put("audioLibrarySha256", librarySha);
            lineage.put("motionReviewSha256", motionHash);
            assets.publish(context, List.of(payload(Role.MP4, output.mp4(), lineage)));
            return applied();
        }
        var video = support.inputs(context, ProductionStage.RENDER, Role.MP4, 1).getFirst();
        var lineage = json.readTree(assets.lineage(context, video));
        if (!base.get("planSha256").equals(lineage.path("planSha256").asString())
                || !motionHash.equals(lineage.path("motionReviewSha256").asString(""))
                || !cues.sha256().equals(lineage.path("cueSheetSha256").asString())
                || !librarySha.equals(lineage.path("audioLibrarySha256").asString(""))) {
            return blocked("MEDIA_RENDER_INPUT_CHANGED");
        }
        tools.copy(RealComposer.OUTPUT, support.open(context, video));
        var qc = RealQc.check(tools, composer, RealComposer.OUTPUT, ms(plan.frames()), 1_000,
                ms(ShotTimeline.MAX_FRAMES), evidence, cues, approvals);
        if (!qc.pass()) {
            return blocked("MEDIA_QC_FAILED");
        }
        var manifest = new LinkedHashMap<String, Object>(base);
        manifest.put("mp4Sha256", video.identity().sha256());
        manifest.put("motionReviewSha256", motionHash);
        manifest.put("cueSheetSha256", cues.sha256());
        manifest.put("audioLibrarySha256", librarySha);
        manifest.put("narrationSha256", plan.pcmSha256());
        manifest.put("shots", plan.shots());
        if (library != null) {
            var used = cues.placed().stream().map(CueSheet.Cue::soundId).filter(java.util.Objects::nonNull)
                    .collect(java.util.stream.Collectors.toSet());
            manifest.put("sounds", library.library().sounds().stream().filter(sound -> used.contains(sound.id()))
                    .map(sound -> Map.of("id", sound.id(), "sha256", sound.sha256(), "rights", sound.rights(),
                            "source", sound.sourceUrl(), "attribution", sound.attribution())).toList());
        }
        assets.publish(context, List.of(payload(Role.QC_REPORT, support.encode(qc), base),
                payload(Role.MANIFEST, support.encode(manifest), base)));
        return applied();
    }

    /** The adopted narration with its planned pauses inserted at the measured boundaries. */
    private byte[] narration(Context context, Plan plan) {
        Stored stored = media.stored(context, ProductionStage.TTS, plan.narrationTarget(), Role.PCM_AUDIO);
        if (!stored.identity().sha256().equals(plan.pcmSha256())) {
            throw MediaFailure.blocked("MEDIA_RENDER_INPUT_CHANGED", "The narration differs from the frozen plan");
        }
        byte[] bytes = support.read(context, stored);
        if (plan.silences().isEmpty()) {
            return bytes;
        }
        Wav wav = Wav.parse(bytes);
        short[] pcm = wav.mono();
        int extra = Math.toIntExact(plan.silences().stream().mapToLong(Silence::samples).sum());
        short[] out = new short[pcm.length + extra];
        int from = 0;
        int to = 0;
        for (Silence silence : plan.silences()) {
            int length = Math.toIntExact(silence.atSample()) - from;
            System.arraycopy(pcm, from, out, to, length);
            from += length;
            to += length + Math.toIntExact(silence.samples());
        }
        System.arraycopy(pcm, from, out, to, pcm.length - from);
        return new Wav(wav.sampleRate(), 1, out).encode();
    }

    /** Cue inputs per reviewed scene. Only a scene of one shot has a picture position for its on-screen events. */
    private List<CueSheet.SceneAudio> sceneAudio(Plan plan, ProductionPlanning.SpecScenes scenes, RealMediaProfile profile,
            Map<String, MotionProbe.Result> probes, Map<String, Stored> clips) {
        List<CueSheet.SceneAudio> result = new ArrayList<>();
        for (int i = 0; i < scenes.dynamicPlan().scenes().size(); i++) {
            var intent = scenes.dynamicPlan().scenes().get(i);
            var reviewed = scenes.scenes().get(i);
            var own = plan.shots().stream().filter(shot -> shot.sceneId().equals(intent.id())).toList();
            int start = ms(own.getFirst().startFrame());
            int length = ms(own.getLast().startFrame() + own.getLast().frames()) - start;
            boolean single = own.size() == 1 && length <= 10_000;
            var direction = Direction.parse(reviewed.direction(), reviewed.transition());
            var shot = single
                    ? new Shots.Plan(intent.id(), Shots.Kind.CLIP, direction, start, length, length, 1.0, 0, 0, 0, null)
                    : new Shots.Plan(intent.id(), Shots.Kind.STILL, direction, start, length, 0, 1.0, 0, 0, 0, null);
            var ranges = new LinkedHashMap<String, int[]>();
            intent.segmentIds().forEach(segment -> ranges.put(segment, plan.segmentsMs().get(segment)));
            result.add(new CueSheet.SceneAudio(shot, CueSheet.withChannelMood(intent.soundEvents(),
                    profile.creativeProfile().musicStyle(), profile.audioStyle()), ranges,
                    single ? probes.get(own.getFirst().id()) : null, clips.get(own.getFirst().id()).identity().sha256()));
        }
        return result;
    }

    private AudioLibrary.Loaded library() {
        if (audioRoot.isBlank()) {
            throw MediaFailure.blocked("MEDIA_AUDIO_UNAVAILABLE", "No rights-verified audio library configured");
        }
        return AudioLibrary.load(Path.of(audioRoot), json);
    }

    private Payload payload(Role role, byte[] bytes, Map<String, ?> lineage) {
        String rights = support.encodeText(FixtureCatalog.rightsRecord(
                FixtureCatalog.derived(java.time.Instant.now().toString()), "", List.of()));
        return new Payload(role, role == Role.MP4 ? "video/mp4" : "application/json", bytes.length,
                support.encodeText(lineage), rights, () -> new java.io.ByteArrayInputStream(bytes));
    }

    static int ms(int frames) {
        return Math.round(frames * 1000f / ShotTimeline.FPS);
    }

    private static Result applied() {
        return new Result(Outcome.APPLIED, null);
    }

    private static Result blocked(String code) {
        return new Result(Outcome.BLOCKED, code);
    }
}
