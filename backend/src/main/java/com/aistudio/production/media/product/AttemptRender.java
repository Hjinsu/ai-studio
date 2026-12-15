package com.aistudio.production.media.product;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonInclude;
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
            List<Shot> shots, @JsonInclude(JsonInclude.Include.NON_NULL) List<VisionQuality.Adopted> quality) {
        public Plan(int schemaVersion, String scriptSha256, String specSha256, String shotPlanSha256, int frames,
                String narrationTarget, String pcmSha256, List<Silence> silences, Map<String, int[]> segmentsMs,
                List<Shot> shots) {
            this(schemaVersion, scriptSha256, specSha256, shotPlanSha256, frames, narrationTarget, pcmSha256, silences,
                    segmentsMs, shots, null);
        }
    }

    private final StageSupport support;
    private final AttemptMedia media;
    private final LocalMediaAssets assets;
    private final MediaWorkMapper items;
    private final PlanningResultMapper planning;
    private final MediaCueReviews cueReviews;
    private final MediaMotionReviews motionReviews;
    private final JsonMapper json;
    private final String audioRoot;
    private final com.aistudio.production.edit.EditTasks edits;
    private final com.aistudio.production.execution.ProductionHolds holds;
    private final OperationalVision vision;

    AttemptRender(StageSupport support, AttemptMedia media, LocalMediaAssets assets, MediaWorkMapper items,
            PlanningResultMapper planning, MediaCueReviews cueReviews, MediaMotionReviews motionReviews, JsonMapper json,
            @Value("${ai-studio.production.media.audio-library-root:}") String audioRoot,
            com.aistudio.production.edit.EditTasks edits, com.aistudio.production.execution.ProductionHolds holds,
            OperationalVision vision) {
        this.edits = edits;
        this.holds = holds;
        this.vision = vision;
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
            if (EditDirector.GUIDANCE_UNAVAILABLE.equals(failure.code())) {
                return new Result(Outcome.HOLD, failure.code());
            }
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
        if (plan.schemaVersion() != (profile.animation() == null ? 1 : 2)) {
            return blocked("MEDIA_PLAN_INTEGRITY");
        }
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
        if (plan.quality() != null) {
            base.put("quality", plan.quality());
        }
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
            String alias = "motion" + i + ".mp4";
            var settings = profile.animation();
            probes.put(shot.id(), settings == null ? composer.probe(alias, cut)
                    : composer.probe(alias, cut, new RealComposer.Format(settings.width(), settings.height(), settings.fps())));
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
        if (profile.animation() != null || edits.directed(context.owner().requestId())) {
            // V2-05C: the local Worker carries this request; Claude's validated edit plan owns every sound.
            Motion motion = motion(context, base, uncertain);
            return motion.stop() != null ? motion.stop()
                    : edited(context, plan, base, scenes, profile, composer, tools, exact, clips, evidence, motion);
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
        Motion motion = motion(context, base, uncertain);
        if (motion.stop() != null) {
            return motion.stop();
        }
        String motionHash = motion.hash();
        Set<String> approvals = motion.approvals();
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
        var qc = RealQc.check(tools, composer, RealComposer.OUTPUT, ms(plan.frames()), ms(1),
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
        return publishQc(context, plan, profile, tools, video, qc, manifest, base);
    }

    /** The subject-motion review of V2-05B: its hash and approvals, or the result that stops the stage. */
    private record Motion(Result stop, String hash, Set<String> approvals) {}

    private Motion motion(Context context, Map<String, Object> base, List<MediaMotionReviews.Scene> uncertain) {
        if (uncertain.isEmpty()) {
            return new Motion(null, "", Set.of());
        }
        String motionHash = PlanningJson.encode(Map.of("plan", base.get("planSha256"), "targets", uncertain)).hash();
        var review = context.stage() == ProductionStage.RENDER
                ? motionReviews.pending(context.owner(), motionHash, uncertain)
                : motionReviews.read(context.owner().requestId());
        if (review == null || !motionHash.equals(review.sourceSha256()) || !review.approvals().keySet()
                .containsAll(uncertain.stream().map(MediaMotionReviews.Scene::sceneId).toList())) {
            return new Motion(context.stage() == ProductionStage.RENDER
                    ? new Result(Outcome.HOLD, MediaMotionReviews.HOLD_CODE) : blocked("MEDIA_MOTION_REVIEW_STALE"),
                    motionHash, Set.of());
        }
        return new Motion(null, motionHash, review.approvals().keySet());
    }

    /**
     * V2-05C design 7-4: RENDER measures the edit input (real clip lengths, events on the clip frames, offered sounds)
     * and waits until Claude's plan for exactly that input is validated and applied; then it renders that plan. QC
     * accepts only the MP4 of the applied plan.
     */
    private Result edited(Context context, Plan plan, Map<String, Object> base, ProductionPlanning.SpecScenes scenes,
            RealMediaProfile profile, RealComposer composer, MediaTools tools, List<RealComposer.ExactShot> exact,
            Map<String, Stored> clips, List<RealQc.SceneEvidence> evidence, Motion motion) throws IOException {
        long id = context.owner().requestId();
        var animation = profile.animation();
        var format = animation == null ? null
                : new RealComposer.Format(animation.width(), animation.height(), animation.fps());
        var task = edits.current(id);
        if (context.stage() == ProductionStage.QC && (task == null || !"APPLIED".equals(task.state()))) {
            return blocked("MEDIA_RENDER_INPUT_CHANGED");
        }
        var guidance = EditDirector.guidance(task,
                com.aistudio.production.content.ExpertPrompts.fromProfile(profile), json);
        AudioLibrary.Loaded library = audioRoot.isBlank() ? null : library();
        SoundFeatures.Loaded features = library == null ? SoundFeatures.Loaded.NONE
                : SoundFeatures.load(library.directory(), library.library(), json);
        var spec = EditDirector.specShots(scenes);
        boolean fake = profile.supplierMode() == RealMediaProfile.SupplierMode.FAKE;
        Map<String, Integer> clipFrames = new LinkedHashMap<>();
        Map<String, String> clipSha = new LinkedHashMap<>();
        List<ActionEvents.Event> events = new ArrayList<>();
        for (int i = 0; i < plan.shots().size(); i++) {
            Shot shot = plan.shots().get(i);
            String alias = "events" + i + ".mp4";
            tools.write(alias, exact.get(i).clip());
            String out = "events" + i + ".gray";
            tools.delete(out);
            tools.ffmpeg(com.aistudio.production.contract.MediaProcessRunner.Purpose.DECODE_QC,
                    MotionProbe.clipFrames(alias, out));
            double[] strengths = MotionProbe.frameStrengths(tools.read(out, MotionProbe.MAX_CLIP_BYTES));
            clipFrames.put(shot.id(), strengths.length + 2);
            clipSha.put(shot.id(), clips.get(shot.id()).identity().sha256());
            var described = spec.get(shot.id());
            List<ActionEvents.Estimate> estimates = fake && described != null
                    ? ActionEvents.fakeVision(described.videoPrompt(), strengths.length + 2) : List.of();
            events.addAll(ActionEvents.events(shot.id(), clipSha.get(shot.id()), estimates, strengths));
        }
        var request = EditDirector.request(id, plan, (String) base.get("planSha256"), scenes, clipFrames, clipSha,
                events, library, features, guidance, animation);
        String requestHash = PlanningJson.encode(request).hash();
        if (task != null && !requestHash.equals(task.inputSha256())) {
            return blocked("MEDIA_RENDER_INPUT_CHANGED");
        }
        if (context.stage() == ProductionStage.RENDER) {
            if (task == null) {
                task = edits.issue(id, request);
            }
            if (!"APPLIED".equals(task.state())) {
                return new Result(Outcome.HOLD, com.aistudio.production.edit.EditTasks.PENDING);
            }
            var editPlan = json.readValue(task.planJson(), com.aistudio.production.edit.EditPlan.class);
            var input = EditDirector.input(request, task.inputSha256());
            if (!com.aistudio.production.edit.EditPlanValidator.validate(input, id, task.revision(), editPlan).isEmpty()) {
                return blocked("MEDIA_EDIT_PLAN_INVALID");
            }
            var placed = com.aistudio.production.edit.EditTimeline.place(input, editPlan);
            if (placed.needsPerson()) {
                String code = com.aistudio.production.edit.EditTasks.REVIEW;
                String decisionHash = PlanningJson.encode(Map.of("planSha256", task.planSha256(),
                        "skipped", placed.skipped())).hash();
                String eventsForReview = placed.skipped().stream()
                        .filter(skip -> skip.reason() == com.aistudio.production.edit.EditTimeline.Skip.IMPORTANT_NEEDS_PERSON)
                        .map(com.aistudio.production.edit.EditTimeline.Skipped::eventId).distinct()
                        .collect(java.util.stream.Collectors.joining(", "));
                String label = eventsForReview.substring(0, Math.min(72, eventsForReview.length()));
                String subject = "edit-foley:" + decisionHash + ":" + label;
                if (holds.approval(id, code, subject) == null) {
                    return new Result(Outcome.HOLD, code, subject);
                }
            }
            Map<String, com.aistudio.production.edit.EditInput.Sound> offered = new LinkedHashMap<>();
            request.sounds().forEach(sound -> offered.put(sound.id(), sound));
            var layers = EditDirector.layers(placed, offered);
            List<RealComposer.PlacedSound> sounds = new ArrayList<>();
            for (int i = 0; i < layers.size(); i++) {
                var p = placed.placements().get(i);
                sounds.add(new RealComposer.PlacedSound(p.soundId(), layers.get(i)));
            }
            if (!sounds.isEmpty() && library == null) {
                return blocked("MEDIA_AUDIO_UNAVAILABLE");
            }
            Map<String, byte[]> sources = new LinkedHashMap<>();
            if (animation != null) {
                for (int i = 0; i < plan.shots().size(); i++) {
                    sources.put(plan.shots().get(i).id(), exact.get(i).clip());
                }
            }
            var output = animation != null
                    ? composer.composeAnimation(id, task.revision(), sources, input, editPlan, library, format)
                    : composer.composeEdited(exact, EditDirector.shots(request.shots(), editPlan),
                    narration(context, plan), sounds, EditDirector.silences(editPlan), library, plan.frames(),
                    editPlan.mix().ducking());
            var lineage = new LinkedHashMap<String, Object>(base);
            lineage.put("mix", output.report());
            lineage.put("cueSheetSha256", "");
            lineage.put("audioLibrarySha256", library == null ? "" : library.librarySha256());
            lineage.put("motionReviewSha256", motion.hash());
            lineage.put("edit", editLineage(task, request, editPlan, placed));
            assets.publish(context, List.of(payload(Role.MP4, output.mp4(), lineage)));
            return applied();
        }
        var video = support.inputs(context, ProductionStage.RENDER, Role.MP4, 1).getFirst();
        var lineage = json.readTree(assets.lineage(context, video));
        if (!task.planSha256().equals(lineage.path("edit").path("planSha256").asString(""))
                || !base.get("planSha256").equals(lineage.path("planSha256").asString())
                || !motion.hash().equals(lineage.path("motionReviewSha256").asString(""))) {
            return blocked("MEDIA_RENDER_INPUT_CHANGED");
        }
        tools.copy(RealComposer.OUTPUT, support.open(context, video));
        var none = CueSheet.resolve(List.of(), Map.of(), null, Set.of());
        var qc = RealQc.check(tools, composer, RealComposer.OUTPUT, ms(plan.frames()), ms(1),
                ms(ShotTimeline.MAX_FRAMES), evidence, none, motion.approvals(), format);
        if (!qc.pass()) {
            return blocked("MEDIA_QC_FAILED");
        }
        var manifest = new LinkedHashMap<String, Object>(base);
        manifest.put("mp4Sha256", video.identity().sha256());
        manifest.put("motionReviewSha256", motion.hash());
        manifest.put("narrationSha256", plan.pcmSha256());
        manifest.put("shots", plan.shots());
        manifest.put("edit", lineage.path("edit"));
        if (library != null) {
            var used = new java.util.HashSet<String>();
            lineage.path("edit").path("placements").forEach(p -> used.add(p.path("soundId").asString()));
            manifest.put("sounds", library.library().sounds().stream().filter(sound -> used.contains(sound.id()))
                    .map(sound -> Map.of("id", sound.id(), "sha256", sound.sha256(), "rights", sound.rights(),
                            "source", sound.sourceUrl(), "attribution", sound.attribution())).toList());
        }
        return publishQc(context, plan, profile, tools, video, qc, manifest, base);
    }

    boolean operationalFinalVision(Context context, RealMediaProfile profile) {
        return profile.supplierMode() == RealMediaProfile.SupplierMode.REAL;
    }

    private Result publishQc(Context context, Plan plan, RealMediaProfile profile, MediaTools tools, Stored video,
            RealQc.Report qc, Map<String, Object> manifest, Map<String, Object> base) throws IOException {
        Object report = qc;
        boolean operational = operationalFinalVision(context, profile);
        if (!operational && plan.quality() != null && profile.supplierMode() == RealMediaProfile.SupplierMode.FAKE) {
            String qcHash = FixtureCatalog.sha256(support.encode(qc));
            String inputHash = PlanningJson.encode(Map.of("renderPlan", base.get("planSha256"),
                    "technicalQc", qcHash, "edit", FixtureCatalog.sha256(
                            support.encode(manifest.getOrDefault("edit", Map.of()))))).hash();
            var input = new VisionQuality.Input(VisionQuality.Kind.FINAL, "final", video.identity().sha256(),
                    plan.scriptSha256(), plan.specSha256(), List.of(), plan.pcmSha256(), inputHash);
            var vision = VisionQuality.fixture(input, tools.read(RealComposer.OUTPUT, 100L * 1024 * 1024));
            if (vision.verdict() != com.aistudio.production.cost.EffectAttemptService.Review.PASS) {
                return new Result(Outcome.HOLD, "MEDIA_QC_FAILED", vision.reason());
            }
            manifest.put("technicalQcSha256", qcHash);
            manifest.put("finalVision", vision);
            report = Map.of("pass", qc.pass(), "failures", qc.failures(), "measurements", qc.measurements(),
                    "vision", vision);
        } else if (operational) {
            if (!vision.ready(context)) {
                return new Result(Outcome.HOLD, RealAttemptSuppliers.VISION_UNAPPROVED);
            }
            long id = context.owner().requestId();
            var script = planning.accepted(id, ProductionStage.SCRIPT);
            var scenes = planning.accepted(id, ProductionStage.SCENES);
            if (script == null || scenes == null || !plan.scriptSha256().equals(script.bodyHash())
                    || !PlanningJson.matches(script.bodyJson(), script.bodyHash())
                    || !PlanningJson.matches(scenes.bodyJson(), scenes.bodyHash())) {
                return blocked("MEDIA_PLANNING_MISMATCH");
            }
            var edit = edits.current(id);
            if (edit == null || !"APPLIED".equals(edit.state()) || !PlanningJson.matches(edit.planJson(), edit.planSha256())) {
                return blocked("MEDIA_RENDER_INPUT_CHANGED");
            }
            var reviewed = vision.finalVideo(context, tools, video.identity().sha256(), plan.frames(),
                    Map.of("approvedScript", script.bodyJson(), "approvedScenes", scenes.bodyJson(), "timeline", plan.segmentsMs(),
                            "renderPlanSha256", base.get("planSha256"), "narrationSha256", plan.pcmSha256(),
                            "acceptedEditPlan", edit.planJson(), "editPlanSha256", edit.planSha256(),
                            "previousQuality", plan.quality() == null ? List.of() : plan.quality(),
                            "technicalQc", support.encodeText(qc)));
            if (reviewed == null) {
                return new Result(Outcome.HOLD, com.aistudio.production.localworker.VisionTasks.PENDING);
            }
            String subject = "vision:" + reviewed.result().inputSha256();
            if ("REJECT".equals(reviewed.result().verdict())) {
                return new Result(Outcome.HOLD, "MEDIA_FINAL_VISION_REJECTED", subject);
            }
            if ("UNCERTAIN".equals(reviewed.result().verdict())
                    && holds.approval(id, "MEDIA_REVIEW_UNCERTAIN", subject) == null) {
                return new Result(Outcome.HOLD, "MEDIA_REVIEW_UNCERTAIN", subject);
            }
            manifest.put("finalVision", reviewed);
            report = Map.of("pass", qc.pass(), "failures", qc.failures(), "measurements", qc.measurements(),
                    "vision", reviewed);
        }
        assets.publish(context, List.of(payload(Role.QC_REPORT, support.encode(report), base),
                payload(Role.MANIFEST, support.encode(manifest), base)));
        return applied();
    }

    private Map<String, Object> editLineage(com.aistudio.production.edit.EditTasks.Task task,
            EditDirector.Request request, com.aistudio.production.edit.EditPlan plan,
            com.aistudio.production.edit.EditTimeline.Result placed) {
        Map<String, Object> edit = new LinkedHashMap<>();
        edit.put("schema", com.aistudio.production.edit.EditPlan.SCHEMA);
        edit.put("taskId", task.id());
        edit.put("revision", task.revision());
        edit.put("inputSha256", task.inputSha256());
        edit.put("planSha256", task.planSha256());
        if (request.quality() != null) {
            var review = edits.adoptedReview(task);
            if (review != null) {
                edit.put("codexReview", Map.of("verdict", "PASS", "run", review, "planSha256", task.planSha256()));
            }
        }
        edit.put("guidance", request.guidanceVersion() + ":" + request.guidanceSha256());
        edit.put("soundFeaturesSha256", request.featuresSha256());
        edit.put("shots", plan.shots());
        edit.put("events", request.events());
        edit.put("placements", placed.placements());
        edit.put("skipped", placed.skipped());
        return edit;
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
