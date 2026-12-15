package com.aistudio.production.worker;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionPlanning.ScenesInput;
import com.aistudio.production.contract.ProductionPlanning.SpecScenes;
import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.stage.SpeechTiming;

import tools.jackson.databind.json.JsonMapper;

/** Converts a V8 scene answer to the existing artifact for server review. */
public final class WorkerScenesAnswer {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    record Answer(String visualStyle, String mood, List<Scene> scenes, List<ProductionSpec.Pause> pauses,
            List<String> subtitleEmphasis, Thumbnail thumbnail, List<String> riskNotes) {}

    record Scene(List<String> segmentIds, String purpose, String visualDescription, String direction,
            String transition, DynamicScenePlan.Media media, List<DynamicScenePlan.Media> alternatives,
            boolean subjectMotionRequired, DynamicScenePlan.Priority priority, List<DynamicScenePlan.SoundEvent> soundEvents,
            List<Shot> shots) {}

    record Shot(List<String> segmentIds, String imagePrompt, String videoPrompt,
            List<ProductionSpec.Character> characters, List<String> mustNot, int transitionFrames,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            ProductionSpec.Action action) {}

    /** One-based shot ordinal across the answer, in scene and shot order. */
    record Thumbnail(int shotNumber, String expression, List<String> words) {}

    private static final Set<String> NULLABLE = Set.of("mood", "thumbnail", "scenes[].transition",
            "scenes[].soundEvents[].anchor.reference", "scenes[].soundEvents[].durationMs",
            "scenes[].soundEvents[].suggestedGainDb", "scenes[].soundEvents[].mood");

    private WorkerScenesAnswer() {}

    public static Map<String, Object> schema() {
        return schema(false);
    }

    public static Map<String, Object> schema(boolean animation) {
        return WorkerOutputContract.recordSchema(Answer.class, NULLABLE,
                animation ? Map.of("scenes[].shots[].action", Set.of()) : Map.of());
    }

    static String canonical(String payload) {
        return WorkerOutputContract.canonicalRecord(Answer.class, NULLABLE, payload);
    }

    public static SpecScenes assemble(ScenesInput input, String payload) {
        String canonical = canonical(payload);
        Answer answer = JSON.readValue(canonical, Answer.class);
        Map<String, ProductionPlanning.Segment> segments = input.script().segments().stream()
                .collect(Collectors.toMap(ProductionPlanning.Segment::id, segment -> segment));
        List<ProductionPlanning.Scene> scenes = new ArrayList<>();
        List<DynamicScenePlan.Scene> intents = new ArrayList<>();
        List<ProductionSpec.Scene> specs = new ArrayList<>();
        List<String> shotIds = new ArrayList<>();
        boolean animation = "action-1".equals(input.script().timingRuleVersion());
        int scriptWeight = animation ? 1 : SpeechTiming.estimateMs(input.script().segments());
        if (scriptWeight <= 0 || input.script().estimatedDurationMs() <= 0) {
            throw new IllegalArgumentException("The approved script has no positive narration duration");
        }
        long elapsedWeight = 0;
        int elapsedMs = 0;
        for (Scene scene : answer.scenes()) {
            if (scene.shots().isEmpty()) {
                throw new IllegalArgumentException("A scene must contain a shot");
            }
            int order = scenes.size() + 1;
            String id = "s" + order;
            List<ProductionPlanning.Segment> selected = scene.segmentIds().stream().map(segments::get).toList();
            if (selected.contains(null)) {
                throw new IllegalArgumentException("Scene references an unknown script segment");
            }
            String narration = selected.stream().map(ProductionPlanning.Segment::narration)
                    .collect(Collectors.joining(" "));
            // Round at scene boundaries so a complete partition preserves the approved total.
            elapsedWeight += animation ? scene.shots().stream().mapToLong(s -> s.action().frames()).sum()
                    : SpeechTiming.estimateMs(selected);
            int endMs = animation ? Math.toIntExact(Math.round(elapsedWeight * 1000d / 30))
                    : Math.toIntExact(elapsedWeight * input.script().estimatedDurationMs() / scriptWeight);
            int duration = endMs - elapsedMs;
            elapsedMs = endMs;
            List<ProductionSpec.Shot> shots = new ArrayList<>();
            for (Shot shot : scene.shots()) {
                String shotId = id + "-" + (shots.size() + 1);
                shots.add(new ProductionSpec.Shot(shotId, shot.segmentIds(), shot.imagePrompt(), shot.videoPrompt(),
                        shot.characters(), shot.mustNot(), shot.transitionFrames(), shot.action()));
                shotIds.add(shotId);
            }
            scenes.add(new ProductionPlanning.Scene(id, order, scene.segmentIds(), duration, narration,
                    scene.visualDescription(), shots.getFirst().imagePrompt(), scene.direction(), scene.transition(), narration));
            intents.add(new DynamicScenePlan.Scene(id, scene.segmentIds(), duration, scene.media(), scene.alternatives(),
                    scene.subjectMotionRequired(), scene.priority(), scene.soundEvents()));
            specs.add(new ProductionSpec.Scene(id, scene.purpose(), scene.segmentIds(), shots));
        }
        ProductionSpec spec = new ProductionSpec(input.scriptRef().bodyHash(), answer.mood(), specs, answer.pauses(),
                answer.subtitleEmphasis(), thumbnail(answer.thumbnail(), shotIds), answer.riskNotes());
        return new SpecScenes(answer.visualStyle(), scenes, new DynamicScenePlan(1, intents), spec);
    }

    private static ProductionSpec.Thumbnail thumbnail(Thumbnail thumbnail, List<String> shotIds) {
        if (thumbnail == null) {
            return null;
        }
        if (thumbnail.shotNumber() < 1 || thumbnail.shotNumber() > shotIds.size()) {
            throw new IllegalArgumentException("Thumbnail references an unknown shot");
        }
        return new ProductionSpec.Thumbnail(shotIds.get(thumbnail.shotNumber() - 1),
                thumbnail.expression(), thumbnail.words());
    }
}
