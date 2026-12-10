package com.aistudio.production.worker;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.aistudio.content.command.CanonicalJson;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Binds optional observations to a single required review result. */
public final class WorkerQualityReview {
    public enum Kind {
        SCENES(30, 20, 15, 15, 15, 5),
        IMAGE(25, 25, 30, 10, 10, 0),
        VIDEO(25, 15, 20, 30, 10, 0),
        EDIT(25, 10, 10, 10, 20, 25);

        private final List<Integer> maxima;

        Kind(Integer... maxima) {
            this.maxima = List.of(maxima);
        }
    }

    record Observation(Integer points, String reason) {}
    record Quality(Observation science, Observation visual, Observation consistency, Observation motion,
            Observation direction, Observation sound) {
        List<Observation> observations() {
            return List.of(science, visual, consistency, motion, direction, sound);
        }
    }

    public record Scored(String result, String assessment, Integer score) {}

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> CRITERIA = List.of("science", "visual", "consistency", "motion", "direction", "sound");
    private static final Set<String> NULLABLE = CRITERIA.stream().map(name -> name + ".points")
            .collect(java.util.stream.Collectors.toUnmodifiableSet());

    private WorkerQualityReview() {}

    public static Map<String, Object> schema(Map<String, Object> result) {
        return Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of("result", result, "quality",
                        WorkerOutputContract.recordSchema(Quality.class, NULLABLE, Map.of())),
                "required", List.of("result", "quality"));
    }

    public static String instructions(Kind kind) {
        return "\nTechnical output contract: return an envelope with result and quality. "
                + "Put the requested role output unchanged in result. In quality, give each criterion its integer points "
                + "and a reason grounded in the supplied evidence. Never infer unobserved quality. Use null points and "
                + "explain what cannot be observed, including criteria with zero maximum. Do not add up the scores. "
                + "Maximum points in criterion order " + CRITERIA + " are " + kind.maxima + ".\n";
    }

    public static Scored read(Kind kind, String payload) {
        JsonNode envelope = JSON.readTree(payload);
        if (!envelope.isObject() || envelope.size() != 2 || !envelope.path("result").isObject()
                || !envelope.path("quality").isObject()) {
            throw new IllegalArgumentException("A scored review must contain result and quality only");
        }
        String qualityJson = WorkerOutputContract.canonicalRecord(Quality.class, NULLABLE, envelope.path("quality").toString());
        var observations = JSON.readValue(qualityJson, Quality.class).observations();
        int points = 0;
        int observedMax = 0;
        for (int index = 0; index < observations.size(); index++) {
            var observation = observations.get(index);
            int maximum = kind.maxima.get(index);
            if (observation.reason().isBlank()) {
                throw new IllegalArgumentException("Every quality criterion needs an evidence reason");
            }
            if (observation.points() != null) {
                if (maximum == 0 || observation.points() < 0 || observation.points() > maximum) {
                    throw new IllegalArgumentException("Points outside the permitted range: " + CRITERIA.get(index));
                }
                observedMax += maximum;
                points += observation.points();
            }
        }
        Integer score = observedMax == 0 ? null : (100 * points + observedMax / 2) / observedMax;
        return new Scored(CanonicalJson.write(JSON.treeToValue(envelope.path("result"), Object.class)), qualityJson, score);
    }
}
