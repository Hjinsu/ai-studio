package com.aistudio.production.media.product;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.aistudio.production.content.GuidancePacks;
import com.aistudio.production.content.GuidancePacks.EditGuidance;
import com.aistudio.production.contract.DynamicScenePlan.Category;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.edit.EditInput;
import com.aistudio.production.edit.EditPlan;
import com.aistudio.production.edit.EditTasks;
import com.aistudio.production.edit.EditTimeline;

import tools.jackson.databind.json.JsonMapper;

/**
 * Claude's final edit for a {@code v2-media-3} request carried by the local Worker (V2-05C design 7). RENDER measures
 * what the edit may use (real clip lengths, events measured on the clip frames, offered library sounds) and issues it as
 * an {@code edit-request-1}; the returned {@code edit-plan-1} is validated by the server and becomes the render input.
 * Claude decides; FFmpeg only executes the server's fixed templates for the allowed operations.
 */
final class EditDirector {
    static final String SCHEMA = "edit-request-1";
    static final String GUIDANCE_UNAVAILABLE = "MEDIA_EDIT_GUIDANCE";

    /** Everything Claude sees and everything the plan is bound to. Its canonical hash is the edit input hash. */
    record Request(String schema, long requestId, String guidanceVersion, String guidanceSha256, String guidance,
            String renderPlanSha256, String pcmSha256, String librarySha256, String featuresSha256,
            List<Map<String, Object>> scenes, Map<String, int[]> segmentsMs, List<EditInput.Shot> shots,
            Map<String, String> clipSha256, List<ActionEvents.Event> events, List<EditInput.Sound> sounds,
            Map<String, List<String>> candidates, long totalSamples,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            List<VisionQuality.Adopted> quality) {}

    /** One shot as the composer cuts it. */
    record EditedShot(int useStartFrame, EditPlan.ShotEdit edit, String transitionOut) {}

    private EditDirector() {}

    static EditGuidance guidance(EditTasks.Task task, JsonMapper json) {
        return guidance(task, null, json);
    }

    static EditGuidance guidance(EditTasks.Task task,
            com.aistudio.production.content.ExpertPrompts.Selection expert, JsonMapper json) {
        if (task != null && !PlanningJson.matches(task.inputJson(), task.inputSha256())) {
            throw MediaFailure.blocked("MEDIA_RENDER_INPUT_CHANGED", "The frozen edit input hash differs");
        }
        var frozen = task == null ? null : json.readTree(task.inputJson());
        String initialVersion = expert == null ? GuidancePacks.CURRENT_EDIT_VERSION : expert.version();
        String version = frozen == null ? initialVersion : frozen.path("guidanceVersion").asString("");
        try {
            if (expert != null ? !expert.version().equals(version)
                    : com.aistudio.production.content.ExpertPrompts.isVersion(version)) {
                throw new GuidancePacks.Invalid("Edit guidance differs from the request profile");
            }
            var guidance = GuidancePacks.editGuidance(version);
            if (frozen != null && !guidance.matches(frozen.path("guidance").asString(""),
                    frozen.path("guidanceSha256").asString(""))) {
                throw new GuidancePacks.Invalid("The frozen edit guidance differs from its source");
            }
            return guidance;
        } catch (GuidancePacks.Invalid invalid) {
            throw MediaFailure.blocked(GUIDANCE_UNAVAILABLE, "The frozen edit guidance is unavailable or changed");
        }
    }

    /** Gain ranges per kind (design 8-1 sound protection), in dB before the programme loudness normalisation. */
    static int[] gains(Category category) {
        return switch (category) {
            case BGM -> new int[] {-30, -12};
            case AMBIENCE -> new int[] {-36, -18};
            case FOLEY, SFX -> new int[] {-24, -4};
            case COMEDY_SFX -> new int[] {-24, -6};
            case TRANSITION_SFX -> new int[] {-24, -8};
            default -> throw new IllegalArgumentException(category.name());
        };
    }

    static Request request(long requestId, AttemptRender.Plan plan, String planSha256,
            ProductionPlanning.SpecScenes scenes, Map<String, Integer> clipFrames, Map<String, String> clipSha,
            List<ActionEvents.Event> events, AudioLibrary.Loaded library, SoundFeatures.Loaded features,
            EditGuidance guidance, com.aistudio.channel.AnimationProfile animation) {
        List<EditInput.Shot> shots = new ArrayList<>();
        var planned = plan.shots();
        for (int i = 0; i < planned.size(); i++) {
            var shot = planned.get(i);
            int in = i == 0 ? 0 : planned.get(i - 1).after() + shot.before();
            int out = i == planned.size() - 1 ? 0 : shot.after() + planned.get(i + 1).before();
            var edit = new EditInput.Shot(shot.id(), shot.startFrame(), shot.startFrame() + shot.frames(), in, out,
                    clipFrames.get(shot.id()));
            if (edit.lead() != shot.before() || edit.tail() != shot.after()) {
                throw MediaFailure.blocked("MEDIA_EDIT_INPUT", "Shot overlaps differ from the frozen transitions");
            }
            shots.add(edit);
        }
        List<EditInput.Sound> sounds = new ArrayList<>();
        Map<String, List<String>> candidates = new LinkedHashMap<>();
        Map<String, EditInput.Sound> offered = new LinkedHashMap<>();
        if (library != null) {
            for (ActionEvents.Event event : events) {
                if (!"REFINED".equals(event.status()) && !"CONFIRMED".equals(event.status())) {
                    continue;
                }
                List<String> ids = new ArrayList<>();
                for (var candidate : features.forEvent(library.library(), event)) {
                    offered.computeIfAbsent(candidate.sound().id(), id -> sound(candidate.sound(),
                            candidate.feature().impactSample(), candidate.feature().source() == null
                                    ? null : candidate.feature().source().object()));
                    ids.add(candidate.sound().id());
                }
                candidates.put(event.id(), List.copyOf(ids));
            }
            List<String> beds = library.library().sounds().stream().filter(s -> s.category() == Category.BGM)
                    .map(AudioLibrary.Sound::id).sorted().limit(3).toList();
            for (String id : beds) {
                var sound = library.library().sounds().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
                offered.computeIfAbsent(id, key -> sound(sound, null, null));
            }
            candidates.put(EditInput.EDIT_POINTS, beds);
        }
        sounds.addAll(offered.values());
        List<Map<String, Object>> sceneText = new ArrayList<>();
        for (var scene : scenes.scenes()) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("id", scene.id());
            s.put("segmentIds", scene.segmentIds());
            if (animation == null) {
                s.put("narration", scene.narration());
            } else {
                s.put("actions", scenes.spec().scenes().stream().filter(item -> item.id().equals(scene.id()))
                        .findFirst().orElseThrow().shots().stream().map(shot -> Map.of("shotId", shot.id(),
                                "event", shot.action(), "description", shot.videoPrompt())).toList());
                if (sceneText.isEmpty()) {
                    s.put("channelDirection", animation.channel().common());
                    s.put("editDirection", animation.channel().edit());
                    s.put("audioDirection", animation.channel().audio());
                }
            }
            s.put("direction", scene.direction());
            sceneText.add(s);
        }
        return new Request(SCHEMA, requestId, guidance.version(), GuidancePacks.sha256(guidance.text()),
                guidance.text(), planSha256, plan.pcmSha256(), library == null ? "" : library.librarySha256(), features.sha256(),
                sceneText, plan.segmentsMs(), shots, clipSha, events, sounds, candidates,
                (long) plan.frames() * EditInput.SAMPLES_PER_FRAME, plan.quality());
    }

    private static EditInput.Sound sound(AudioLibrary.Sound sound, Long impact, String object) {
        int[] range = gains(sound.category());
        return new EditInput.Sound(sound.id(), sound.sha256(), EditPlan.Kind.valueOf(sound.category().name()), impact,
                (long) sound.durationMs() * MixGraphs.RATE / 1000, range[0], range[1], sound.loopable(), object);
    }

    /** The validation view of a request: what the server checks a plan against. */
    static EditInput input(Request request, String inputSha256) {
        List<EditInput.Event> events = request.events().stream().map(e -> new EditInput.Event(e.id(), e.shotId(),
                e.frame(), EditInput.EventStatus.valueOf(e.status()), e.important())).toList();
        return new EditInput(inputSha256, request.shots(), events, request.sounds(), request.candidates(),
                request.totalSamples());
    }

    /** Server templates of the presets: fixed strings, never text from the plan. */
    static String look(EditPlan.ShotEdit shot) {
        return look(shot, 1080, 1920);
    }

    static String look(EditPlan.ShotEdit shot, int width, int height) {
        String color = switch (shot.color()) {
            case NONE -> "";
            case WARM -> ",colorbalance=rs=0.06:bs=-0.06";
            case COOL -> ",colorbalance=rs=-0.06:bs=0.06";
            case VIVID -> ",eq=saturation=1.15";
            case MUTED -> ",eq=saturation=0.85";
        };
        String scale = ",scale=" + width + ":" + height + ":flags=lanczos,setsar=1";
        String framing = switch (shot.framing()) {
            case FULL -> "";
            case PUSH_IN_SLIGHT -> ",crop=iw*0.95:ih*0.95" + scale;
            case CENTER_CROP_SLIGHT -> ",crop=iw*0.9:ih*0.9" + scale;
        };
        return framing + color;
    }

    static String transition(EditPlan.TransitionShape shape) {
        return switch (shape) {
            case CUT -> null;
            case FADE -> "fade";
            case WIPE -> "wipeleft";
            case SLIDE -> "slideleft";
        };
    }

    static List<EditedShot> shots(List<EditInput.Shot> frozen, EditPlan plan) {
        Map<String, EditPlan.ShotEdit> byId = new LinkedHashMap<>();
        plan.shots().forEach(s -> byId.put(s.shotId(), s));
        return frozen.stream().map(shot -> {
            var edit = byId.get(shot.id());
            return new EditedShot(edit.useStartFrame(), edit, transition(edit.transitionOut()));
        }).toList();
    }

    /** Mix layers of the placements; each keeps its used part of the file and its fade. */
    static List<MixGraphs.Layer> layers(EditTimeline.Result placed, Map<String, EditInput.Sound> sounds) {
        List<MixGraphs.Layer> out = new ArrayList<>();
        for (var p : placed.placements()) {
            Category category = Category.valueOf(sounds.get(p.soundId()).kind().name());
            out.add(new MixGraphs.Layer(category, p.startSample(), p.lengthSamples(), p.gainDb(), p.offsetSamples(),
                    p.fadeMs(), p.loopSamples(), p.loopPhase()));
        }
        return out;
    }

    static List<MixGraphs.Silence> silences(EditPlan plan) {
        return plan.mix().silence() == null ? List.of() : plan.mix().silence().stream()
                .map(r -> new MixGraphs.Silence((long) r.startFrame() * EditInput.SAMPLES_PER_FRAME,
                        (long) (r.endFrame() - r.startFrame()) * EditInput.SAMPLES_PER_FRAME)).toList();
    }

    /** Spec shots by id, for the descriptions the fake vision reads. */
    static Map<String, ProductionSpec.Shot> specShots(ProductionPlanning.SpecScenes scenes) {
        Map<String, ProductionSpec.Shot> out = new LinkedHashMap<>();
        scenes.spec().scenes().forEach(scene -> scene.shots().forEach(shot -> out.put(shot.id(), shot)));
        return out;
    }
}
