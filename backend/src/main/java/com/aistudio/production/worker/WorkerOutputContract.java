package com.aistudio.production.worker;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.ProductionDiscovery;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.discovery.DiscoveryResponseValidator;
import com.aistudio.production.discovery.DiscoveryRules;
import com.aistudio.production.stage.ScenesReview;
import com.aistudio.production.stage.ScriptReview;
import com.aistudio.production.stage.SpeechTiming;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The exact output contract of the user-run Worker stages, derived from the server result records so the issued
 * instructions and the adoption check cannot drift apart.
 *
 * <ul>
 * <li>{@link #describe} writes the field tree of the stage result (names, JSON types, enum values, required keys
 * and nullability) from the records, annotated with the limits of the existing server validators.</li>
 * <li>{@link #canonical} checks a Worker payload against the same records and names the first failing path
 * (missing or unknown key, wrong type, invalid enum value, null in a non-null field), then returns its canonical
 * JSON. {@link #requireCanonical} additionally requires the payload to already be that canonical text: the exchange
 * hash of the file is the stored result hash, so the server never rewrites a payload.</li>
 * </ul>
 * Adoption still runs the existing canonical comparison and the semantic validators of each stage afterwards.
 */
public final class WorkerOutputContract {
    public static final String VERSION = "worker-output-contract-2";
    /** Prefix of every structural rejection; the rest names the JSON path and the problem. */
    public static final String REJECTED = "WORKER_OUTPUT_SCHEMA";

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    /** A payload that does not match the stage result record. Nothing is adopted. */
    public static final class Violation extends IllegalArgumentException {
        private final String path;

        Violation(String path, String problem) {
            super(REJECTED + " " + path + ": " + problem);
            this.path = path;
        }

        public String path() {
            return path;
        }
    }

    private record Stage(Class<?> type, int maxBytes, Set<String> nullable, Map<String, String> notes) {}

    private static final String TEXT = "비어 있지 않은 한 줄 문자열(앞뒤 공백·줄바꿈·제어문자 없음)";

    // Explicit nulls kept by the DTO round trip and allowed by the existing stage rules.
    // Context-dependent requirements still belong to the DTO constructors and stage reviewers.
    private static final Map<ProductionStage, Stage> STAGES = Map.of(
            ProductionStage.DISCOVER, new Stage(ProductionDiscovery.Response.class, DiscoveryRules.MAX_RESPONSE_BYTES,
                    Set.of("candidates[].assertions[].evidenceId"), discoverNotes()),
            ProductionStage.RESEARCH, new Stage(ProductionPlanning.Research.class, ProductionPlanning.MAX_BODY_BYTES,
                    Set.of("investigations", "investigations[]", "investigations[].requestedEvidence",
                            "investigations[].status", "claims[]", "claims[].evidenceRefs", "claims[].evidenceRefs[]",
                            "claims[].evidenceRefs[].locator", "claims[].evidenceRefs[].supportingExcerpt",
                            "claims[].uncertainty", "sources[]", "sources[].url", "sources[].title", "sources[].publisher",
                            "sources[].checkedAtUtc", "sources[].documentHash", "limitations", "limitations[]",
                            "scriptClaimIds[]"),
                    researchNotes()),
            ProductionStage.SCRIPT, new Stage(ProductionPlanning.Script.class, ProductionPlanning.MAX_BODY_BYTES,
                    Set.of("segments[].claimIds", "segments[].claimIds[]", "hookSegmentIds[]", "editorialIntent"),
                    scriptNotes()),
            ProductionStage.SCENES, new Stage(ProductionPlanning.Scenes.class, ProductionPlanning.MAX_BODY_BYTES,
                    Set.of("scenes[].transition", "dynamicPlan.scenes[].soundEvents[].anchor.reference",
                            "dynamicPlan.scenes[].soundEvents[].durationMs",
                            "dynamicPlan.scenes[].soundEvents[].suggestedGainDb",
                            "dynamicPlan.scenes[].soundEvents[].mood"),
                    scenesNotes()));

    /** scenes-plan-2 (v2-media-3): the same scenes with the production specification. */
    private static final Stage SPEC_SCENES = new Stage(ProductionPlanning.SpecScenes.class, ProductionPlanning.MAX_BODY_BYTES,
            specNullable(), scenesNotes());

    private static Set<String> specNullable() {
        Set<String> nullable = new java.util.HashSet<>(STAGES.get(ProductionStage.SCENES).nullable());
        nullable.addAll(Set.of("spec.thumbnail", "spec.mood"));
        return Set.copyOf(nullable);
    }

    private WorkerOutputContract() {}

    public static void requireSpecScenes(String payload) {
        if (!canonical(SPEC_SCENES, payload).equals(payload)) {
            throw new Violation("$", "valid fields but not canonical JSON");
        }
    }

    static String describeSpecScenes() {
        return describe(SPEC_SCENES);
    }

    /** {@link #describeSpecScenes()} without the manual-run lines when the Worker writes the envelope (version 7). */
    static String describeSpecScenes(boolean automated) {
        return automated ? withoutManualRun(describeSpecScenes()) : describeSpecScenes();
    }

    /** Server limits whose field names are shared by the compact and persisted scene contracts. */
    static String describeExpertDiscovery() {
        Stage legacy = STAGES.get(ProductionStage.DISCOVER);
        var notes = new java.util.LinkedHashMap<>(legacy.notes());
        notes.put("candidates[].suggestedScores", "전문가 검수 점수. 서버는 점수 범위를 검사하고 총점과 순위를 계산한다");
        return withoutManualRun(describe(new Stage(legacy.type(), legacy.maxBytes(), legacy.nullable(), notes)));
    }

    static String describeV8ScenesRules(boolean expertReviewed) {
        return "Server checks: 1 to " + ScenesReview.MAX_SCENES + " scenes in script order; "
                + "cover every frozen segment once in the scene list and cover each scene with its shots. "
                + "Use at most three shots per scene and only supplied character versions and reference views. "
                + (expertReviewed ? "" : "Do not introduce numbers or unsupported claims in visual text, "
                        + "or depict generated media as real evidence. ")
                + "TEXT_TO_VIDEO is disabled. Sound anchors of type SEGMENT or SCREEN_EVENT require a reference.\n";
    }

    static String describeUntimedScript() {
        var current = stage(ProductionStage.SCRIPT);
        var notes = new LinkedHashMap<>(current.notes());
        notes.remove("estimatedDurationMs");
        return withoutManualRun(describe(new Stage(WorkerV8Planning.ScriptAnswer.class,
                current.maxBytes(), current.nullable(), notes)))
                .replace("Claude 초안과 Codex 최종본은 모두 아래 계약을 그대로 따른다. 서버는 이 계약과 다른 결과를 채택하지 않는다.",
                        "작성 역할은 아래 계약을 따른다. 검수 역할은 검수 지침의 출력 계약을 따른다.");
    }

    /** Structural JSON Schema for the existing planning wire shape. Semantic review still runs on adoption. */
    public static Map<String, Object> planningSchema(ProductionStage stage, boolean author) {
        return planningSchema(stage, author, false);
    }

    public static Map<String, Object> planningSchema(ProductionStage stage, boolean author, boolean animation) {
        if (stage == ProductionStage.SCRIPT && !author) {
            return recordSchema(com.aistudio.production.script.ScriptVerdict.class, Set.of(),
                    Map.of("criteriaScores", com.aistudio.production.script.ScriptVerdict.MAXIMUM.keySet()));
        }
        Stage contract = stage == ProductionStage.SCENES ? SPEC_SCENES : stage(stage);
        return recordSchema(contract.type(), contract.nullable(), animation
                ? Map.of("spec.scenes[].shots[].action", Set.of()) : Map.of());
    }

    /** Strict object schemas used by both CLI transports. Maps have closed, explicitly supplied keys. */
    public static Map<String, Object> recordSchema(Class<?> record, Set<String> nullable,
            Map<String, Set<String>> mapKeys) {
        return schema(record, "", nullable, mapKeys);
    }

    private static Map<String, Object> schema(Type type, String path, Set<String> nullable,
            Map<String, Set<String>> mapKeys) {
        Class<?> raw = raw(type);
        Map<String, Object> shape;
        if (raw.isRecord()) {
            Map<String, Object> properties = new LinkedHashMap<>();
            for (RecordComponent component : raw.getRecordComponents()) {
                String name = component.getName();
                String field = path.isEmpty() ? name : path + "." + name;
                if (action(component) && !mapKeys.containsKey(field)) {
                    continue;
                }
                properties.put(name, schema(component.getGenericType(), field, nullable, mapKeys));
            }
            shape = objectSchema(properties);
        } else if (raw == List.class) {
            Type element = ((ParameterizedType) type).getActualTypeArguments()[0];
            shape = Map.of("type", "array", "items", schema(element, path + "[]", nullable, mapKeys));
        } else if (raw == Map.class) {
            Set<String> keys = mapKeys.get(path);
            if (keys == null || keys.isEmpty()) {
                throw new IllegalArgumentException("No allowed keys for " + path);
            }
            Type value = ((ParameterizedType) type).getActualTypeArguments()[1];
            Map<String, Object> properties = new LinkedHashMap<>();
            keys.stream().sorted().forEach(key -> properties.put(key, schema(value, path + "." + key, nullable, mapKeys)));
            shape = objectSchema(properties);
        } else if (raw.isEnum()) {
            shape = Map.of("type", "string", "enum", Arrays.stream(raw.getEnumConstants())
                    .map(value -> ((Enum<?>) value).name()).toList());
        } else if (raw == int.class || raw == Integer.class || raw == long.class || raw == Long.class) {
            shape = Map.of("type", "integer");
        } else if (raw == boolean.class || raw == Boolean.class) {
            shape = Map.of("type", "boolean");
        } else if (raw == String.class) {
            shape = Map.of("type", "string");
        } else {
            throw new IllegalArgumentException("Unsupported schema type: " + type);
        }
        return nullable.contains(path) ? Map.of("anyOf", List.of(shape, Map.of("type", "null"))) : shape;
    }

    private static Map<String, Object> objectSchema(Map<String, Object> properties) {
        return Map.of("type", "object", "properties", properties, "additionalProperties", false,
                "required", List.copyOf(properties.keySet()));
    }

    /** The result record of a Worker stage. */
    public static Class<?> type(ProductionStage stage) {
        return stage(stage).type();
    }

    /**
     * Checks a Worker payload against the stage result record and returns its canonical JSON.
     *
     * @throws Violation naming the first failing path
     */
    public static String canonical(ProductionStage stage, String payload) {
        return canonical(stage(stage), payload);
    }

    static String canonicalRecord(Class<?> type, Set<String> nullable, String payload) {
        return canonical(new Stage(type, ProductionPlanning.MAX_BODY_BYTES, nullable, Map.of()), payload);
    }

    private static String canonical(Stage contract, String payload) {
        if (payload == null || payload.isBlank()) {
            throw new Violation("$", "payload is empty");
        }
        if (payload.getBytes(StandardCharsets.UTF_8).length > contract.maxBytes()) {
            throw new Violation("$", "payload exceeds " + contract.maxBytes() + " bytes");
        }
        Object root;
        try {
            root = JSON.readValue(payload, Object.class);
        } catch (RuntimeException e) {
            throw new Violation("$", "not a single valid JSON value without duplicate keys");
        }
        check("$", "", root, contract.type(), contract.nullable());
        String canonical = CanonicalJson.write(root);
        if (canonical.getBytes(StandardCharsets.UTF_8).length > contract.maxBytes()) {
            throw new Violation("$", "canonical payload exceeds " + contract.maxBytes() + " bytes");
        }
        return canonical;
    }

    /**
     * {@link #canonical} plus the requirement that the payload is exactly its canonical text (keys sorted by code
     * point at every level, no whitespace outside strings, explicit nulls).
     */
    public static void requireCanonical(ProductionStage stage, String payload) {
        if (!canonical(stage, payload).equals(payload)) {
            throw new Violation("$", "valid fields but not canonical JSON (sort keys at every level, remove whitespace"
                    + " outside strings); create the envelope with the canonicalizing envelope tool");
        }
    }

    private static boolean action(RecordComponent field) {
        return field.getType() == com.aistudio.production.contract.ProductionSpec.Action.class;
    }

    private static void check(String path, String schemaPath, Object value, Type type, Set<String> nullable) {
        Class<?> raw = raw(type);
        if (value == null) {
            if (!nullable.contains(schemaPath)) {
                throw new Violation(path, "must not be null");
            }
            return;
        }
        if (raw == int.class || raw == Integer.class) {
            if (value instanceof Long || value instanceof BigInteger) {
                throw new Violation(path, "integer out of range");
            }
            if (!(value instanceof Integer)) {
                throw new Violation(path, "must be an integer (no fraction, not a string)");
            }
        } else if (raw == boolean.class || raw == Boolean.class) {
            if (!(value instanceof Boolean)) {
                throw new Violation(path, "must be true or false");
            }
        } else if (raw == String.class) {
            if (!(value instanceof String)) {
                throw new Violation(path, "must be a string");
            }
        } else if (raw.isEnum()) {
            List<String> names = enumNames(raw);
            if (!(value instanceof String text) || !names.contains(text)) {
                throw new Violation(path, "must be one of " + names);
            }
        } else if (raw == List.class) {
            if (!(value instanceof List<?> list)) {
                throw new Violation(path, "must be an array");
            }
            Type element = ((ParameterizedType) type).getActualTypeArguments()[0];
            for (int i = 0; i < list.size(); i++) {
                check(path + "[" + i + "]", schemaPath + "[]", list.get(i), element, nullable);
            }
        } else if (raw.isRecord()) {
            if (!(value instanceof Map<?, ?> map)) {
                throw new Violation(path, "must be an object");
            }
            RecordComponent[] components = raw.getRecordComponents();
            Set<String> names = Arrays.stream(components).map(RecordComponent::getName).collect(Collectors.toSet());
            for (Object key : map.keySet()) {
                if (!names.contains(key)) {
                    throw new Violation(path + "." + key, "unknown field; allowed fields are " + names.stream().sorted().toList());
                }
            }
            // every key of this object first, so a missing sibling is named before a nested type error
            for (RecordComponent component : components) {
                String child = path + "." + component.getName();
                if (!map.containsKey(component.getName()) && !action(component)) {
                    throw new Violation(child, "missing (every field is required; write null only where allowed)");
                }
            }
            for (RecordComponent component : components) {
                String name = component.getName();
                if (action(component) && !map.containsKey(name)) {
                    continue;
                }
                String field = schemaPath.isEmpty() ? name : schemaPath + "." + name;
                check(path + "." + name, field, map.get(name), component.getGenericType(), nullable);
            }
        } else {
            throw new IllegalStateException("Unsupported contract type " + raw);
        }
    }

    /** The output contract text of a stage, issued inside the frozen Worker instructions. */
    public static String describe(ProductionStage stage) {
        return describe(stage(stage));
    }

    /** SCRIPT of v2-media-3 with the length rule it is reviewed under (no minimum, 180 s maximum). */
    private static final Stage VARIABLE_SCRIPT = new Stage(ProductionPlanning.Script.class,
            ProductionPlanning.MAX_BODY_BYTES, STAGES.get(ProductionStage.SCRIPT).nullable(), scriptNotes(true));

    /**
     * @param variableLength the request is reviewed under the v2-media-3 length rule; requests frozen before
     *        {@code ifnova-expert-prompts-6} keep the text they received
     */
    public static String describe(ProductionStage stage, boolean variableLength) {
        return variableLength && stage == ProductionStage.SCRIPT ? describe(VARIABLE_SCRIPT) : describe(stage);
    }

    /**
     * @param automated the Worker writes the envelope itself (requests frozen with {@code ifnova-expert-prompts-7},
     *        2026-12-10): the manual-run lines about saving files and the envelope tool are left out, nothing else
     */
    public static String describe(ProductionStage stage, boolean variableLength, boolean automated) {
        String text = describe(stage, variableLength);
        return automated ? withoutManualRun(text) : text;
    }

    private static String withoutManualRun(String text) {
        if (!text.contains(MANUAL_RUN)) {
            throw new IllegalStateException("The output contract lost its manual-run lines");
        }
        return text.replace(MANUAL_RUN, "");
    }

    /** The manual-run lines of the contract: a person saved the result file and ran the envelope tool. */
    static final String MANUAL_RUN = "결과 JSON은 읽기 쉬운 형식으로 저장해도 된다. 봉투는 반드시 정규화 기능이 있는 봉투 도구(worker-envelope.ps1)로 만든다. "
            + "payload를 손으로 봉투에 붙여 넣지 않는다.";

    private static String describe(Stage contract) {
        StringBuilder text = new StringBuilder();
        text.append("## 출력 계약 (").append(VERSION).append(", 서버 결과 스키마에서 생성)\n\n")
                .append("Claude 초안과 Codex 최종본은 모두 아래 계약을 그대로 따른다. 서버는 이 계약과 다른 결과를 채택하지 않는다.\n\n")
                .append("- payload는 JSON 객체 하나다. 마크다운·설명·코드 블록을 붙이지 않는다.\n")
                .append("- 서버는 정규 JSON만 받는다. 모든 깊이에서 키를 코드포인트 순으로 정렬하고, 문자열 밖에 공백·줄바꿈을 두지 않는다. ")
                .append("결과 JSON은 읽기 쉬운 형식으로 저장해도 된다. 봉투는 반드시 정규화 기능이 있는 봉투 도구(worker-envelope.ps1)로 만든다. ")
                .append("payload를 손으로 봉투에 붙여 넣지 않는다.\n")
                .append("- 아래 필드는 **모두 필수 키**다. 키를 생략하지 않는다. `null 가능`으로 표시된 필드나 배열 원소만 값이 없을 때 `null`을 쓴다.\n")
                .append("- 아래에 없는 필드는 쓰지 않는다(예: hook, difficulty, notes 같은 필드를 임의로 추가하지 않는다).\n")
                .append("- 정수는 소수점·따옴표 없이 쓴다. enum은 표시된 값 중 하나를 대문자 그대로 쓴다. 객체 배열에 문자열을 넣지 않는다.\n")
                .append("- 정규 JSON으로 바꾼 payload는 ").append(contract.maxBytes()).append("바이트 이하다.\n\n")
                .append("필드:\n");
        tree(text, "", contract.type(), "", contract);
        return text.toString();
    }

    /** Every JSON path of a stage result, with {@code []} for array elements; used to keep the notes complete. */
    static List<String> paths(ProductionStage stage) {
        List<String> paths = new ArrayList<>();
        collect(paths, "", stage(stage).type());
        return paths;
    }

    static Set<String> notedPaths(ProductionStage stage) {
        Set<String> noted = new java.util.HashSet<>(stage(stage).notes().keySet());
        noted.addAll(stage(stage).nullable());
        return noted;
    }

    private static void collect(List<String> paths, String prefix, Class<?> record) {
        for (RecordComponent component : record.getRecordComponents()) {
            if (action(component)) {
                continue;
            }
            String path = prefix + component.getName();
            paths.add(path);
            Type type = component.getGenericType();
            Class<?> raw = raw(type);
            if (raw == List.class) {
                Class<?> element = raw(((ParameterizedType) type).getActualTypeArguments()[0]);
                paths.add(path + "[]");
                if (element.isRecord()) {
                    collect(paths, path + "[].", element);
                }
            } else if (raw.isRecord()) {
                collect(paths, path + ".", raw);
            }
        }
    }

    private static void tree(StringBuilder text, String prefix, Class<?> record, String indent, Stage contract) {
        for (RecordComponent component : record.getRecordComponents()) {
            if (action(component)) {
                continue;
            }
            String path = prefix + component.getName();
            Type type = component.getGenericType();
            Class<?> raw = raw(type);
            boolean nullable = contract.nullable().contains(path);
            text.append(indent).append("- `").append(component.getName()).append("`: ").append(typeName(type))
                    .append(nullable ? ", null 가능" : ", null 금지");
            if (raw == List.class) {
                text.append(contract.nullable().contains(path + "[]") ? ", 원소 null 가능" : ", 원소 null 금지");
            }
            String note = contract.notes().get(path);
            if (note != null) {
                text.append(". ").append(note);
            }
            text.append('\n');
            if (raw == List.class) {
                Class<?> element = raw(((ParameterizedType) type).getActualTypeArguments()[0]);
                if (element.isRecord()) {
                    text.append(indent).append("  각 원소 객체의 필드:\n");
                    tree(text, path + "[].", element, indent + "    ", contract);
                }
            } else if (raw.isRecord()) {
                text.append(indent).append("  객체 필드:\n");
                tree(text, path + ".", raw, indent + "    ", contract);
            }
        }
    }

    private static String typeName(Type type) {
        Class<?> raw = raw(type);
        if (raw == int.class || raw == Integer.class) {
            return "정수";
        }
        if (raw == boolean.class || raw == Boolean.class) {
            return "true/false";
        }
        if (raw == String.class) {
            return "문자열";
        }
        if (raw.isEnum()) {
            return "enum " + String.join(" | ", enumNames(raw));
        }
        if (raw == List.class) {
            Class<?> element = raw(((ParameterizedType) type).getActualTypeArguments()[0]);
            return "배열(원소: " + (element.isRecord() ? "객체" : typeName(element)) + ")";
        }
        if (raw.isRecord()) {
            return "객체";
        }
        throw new IllegalStateException("Unsupported contract type " + raw);
    }

    private static List<String> enumNames(Class<?> type) {
        return Arrays.stream(type.getEnumConstants()).map(constant -> ((Enum<?>) constant).name()).toList();
    }

    private static Class<?> raw(Type type) {
        if (type instanceof Class<?> c) {
            return c;
        }
        if (type instanceof ParameterizedType p) {
            return (Class<?>) p.getRawType();
        }
        throw new IllegalStateException("Unsupported contract type " + type);
    }

    private static Stage stage(ProductionStage stage) {
        Stage contract = STAGES.get(stage);
        if (contract == null) {
            throw new IllegalArgumentException("No Worker output contract for " + stage);
        }
        return contract;
    }

    private static Map<String, String> discoverNotes() {
        Map<String, String> n = new LinkedHashMap<>();
        n.put("version", "반드시 " + DiscoveryRules.RESPONSE_VERSION);
        n.put("candidates", "정확히 `input.discovery.candidateCount`개");
        n.put("candidates[].coreTopic", TEXT + ", " + DiscoveryRules.CORE_TOPIC_MAX + "자 이하. 후보의 핵심 소재를 짧게 쓴다");
        n.put("candidates[].centralQuestion", TEXT + ", " + DiscoveryRules.QUESTION_MAX + "자 이하");
        n.put("candidates[].title", TEXT + ", " + DiscoveryRules.TITLE_MAX + "자 이하");
        n.put("candidates[].angle", TEXT + ", " + DiscoveryRules.ANGLE_MAX + "자 이하");
        n.put("candidates[].outline", DiscoveryRules.OUTLINE_MIN + "~" + DiscoveryRules.OUTLINE_MAX + "개. 각 원소는 "
                + TEXT + ", " + DiscoveryRules.BEAT_MAX + "자 이하");
        n.put("candidates[].evidencePlan", DiscoveryRules.EVIDENCE_MIN + "~" + DiscoveryRules.EVIDENCE_MAX
                + "개. 문자열이 아니라 `{\"sourceType\":…,\"searchQuestion\":…}` 객체의 배열이다");
        n.put("candidates[].evidencePlan[].sourceType", "정규식 `" + DiscoveryResponseValidator.SOURCE_TYPE_REGEX
                + "`의 대문자 코드. 근거 점수를 받는 값: " + DiscoveryRules.KNOWN_SOURCE_TYPES.stream().sorted()
                        .collect(Collectors.joining(", ")));
        n.put("candidates[].evidencePlan[].searchQuestion", TEXT + ", " + DiscoveryRules.SEARCH_QUESTION_MAX + "자 이하");
        n.put("candidates[].assertions", "0~" + DiscoveryRules.ASSERTIONS_MAX
                + "개. 주장이 없으면 빈 배열 `[]`을 쓴다(키 생략 금지)");
        n.put("candidates[].assertions[].assertion", TEXT + ", " + DiscoveryRules.ASSERTION_MAX + "자 이하");
        n.put("candidates[].assertions[].evidenceId", "근거 ID가 없으면 `null`. 있으면 정규식 `"
                + DiscoveryResponseValidator.EVIDENCE_ID_REGEX + "`");
        n.put("candidates[].suggestedScores", "참고용 점수. 총점과 적격 여부는 서버가 계산한다");
        n.put("candidates[].suggestedScores.interest", "0~" + DiscoveryRules.INTEREST_MAX);
        n.put("candidates[].suggestedScores.channelFit", "0~" + DiscoveryRules.CHANNEL_FIT_MAX);
        n.put("candidates[].suggestedScores.originality", "0~" + DiscoveryRules.ORIGINALITY_MAX);
        n.put("candidates[].suggestedScores.visualPotential", "0~" + DiscoveryRules.VISUAL_MAX);
        n.put("candidates[].suggestedScores.evidencePotential", "0~" + DiscoveryRules.EVIDENCE_POTENTIAL_MAX);
        n.put("candidates[].suggestedScores.costEfficiency", "0~" + DiscoveryRules.COST_MAX);
        n.put("candidates[].rationale", TEXT + ", " + DiscoveryRules.RATIONALE_MAX + "자 이하");
        return n;
    }

    private static Map<String, String> researchNotes() {
        Map<String, String> n = new LinkedHashMap<>();
        n.put("question", "`input.question`과 같은 질문(표기만 다를 수 있음)");
        n.put("angle", "`input.angle`과 같은 설명 각도");
        n.put("investigations", "`input.investigationPlan`의 searchQuestion마다 하나씩 결과를 남긴다(권장)");
        n.put("investigations[].id", "비어 있지 않은 고유 ID");
        n.put("investigations[].question", "비어 있지 않은 문자열. 계획의 searchQuestion을 그대로 쓰면 대응이 확인된다");
        n.put("claims[].id", "비어 있지 않은 고유 ID");
        n.put("claims[].text", "비어 있지 않은 문자열. 숫자·단위는 원문 표기를 유지한다");
        n.put("claims[].evidenceRefs", "근거가 없으면 권장값은 빈 배열 `[]`");
        n.put("claims[].evidenceRefs[].sourceId", "`sources[].id` 중 하나");
        n.put("claims[].evidenceRefs[].supportingExcerpt",
                "서버 보유 문서를 참조하면 본문에 있는 인용문이 필수(대소문자·공백 차이만 허용). "
                        + "보유 문서가 없는 단서는 null 가능하며 근거로 인정되지 않는다");
        n.put("claims[].uncertainty", "HYPOTHESIS·SCENARIO이면 필수(전제와 불확실성)");
        n.put("sources[].id", "비어 있지 않은 고유 ID");
        n.put("sources[].origin", "서버 보유 문서를 인용하면 RETRIEVED, 확인하지 못한 단서는 MODEL_HINT. FAKE·FIXTURE는 쓰지 않는다");
        n.put("sources[].status", "VERIFIED는 RETRIEVED이면서 서버 보유 문서(documentHash)와 checkedAtUtc가 있을 때만. 그 밖은 UNVERIFIED");
        n.put("sources[].url", "공개 http(s) 주소. RETRIEVED는 서버 보유 문서의 url과 같아야 한다");
        n.put("sources[].title", "RETRIEVED는 서버 보유 문서의 title과 같아야 한다. 미검증 단서는 null 가능");
        n.put("sources[].documentHash", "서버 보유 문서 본문의 SHA-256(소문자 16진수)");
        n.put("scriptClaimIds", "`claims[].id` 중 대본에 쓸 ID. 근거(SUPPORTS)가 있는 FACT가 하나 이상 있어야 하며 UNVERIFIED는 넣지 않는다");
        return n;
    }

    private static Map<String, String> scriptNotes() {
        return scriptNotes(false);
    }

    /** @param variableLength the v2-media-3 rule: no minimum length, blocked above 180 seconds */
    private static Map<String, String> scriptNotes(boolean variableLength) {
        Map<String, String> n = new LinkedHashMap<>();
        n.put("language", "`input.snapshot.language`와 정확히 같은 값");
        n.put("segments", "1~" + ScriptReview.MAX_SEGMENTS + "개");
        n.put("segments[].id", "비어 있지 않은 고유 ID");
        n.put("segments[].narration", "비어 있지 않은 낭독 문장");
        n.put("segments[].claimIds", "`input.research.scriptClaimIds`에 있는 ID만. 사실을 말하는 문장에는 필수, 없으면 권장값은 `[]`");
        n.put("hookSegmentIds", "맨 앞 segment ID부터 순서대로(전체 segment 수보다 적게)");
        n.put("estimatedDurationMs", "서버 추정(" + SpeechTiming.RULE_VERSION + ")과 "
                + Math.round(ScriptReview.ESTIMATE_TOLERANCE * 100) + "% 이내의 제출값. "
                + (variableLength ? "최소 길이는 없고, 제출값 또는 서버의 낭독 추정값이 180000ms를 넘으면 차단된다"
                        : "35000~65000ms 제한과 40000~60000ms 목표는 서버가 낭독을 바탕으로 계산한 추정값에 적용한다"));
        n.put("timingRuleVersion", "반드시 \"" + SpeechTiming.RULE_VERSION + "\"");
        n.put("editorialIntent", "이 설명의 차별점과 결말 의도(비우지 않기를 권장)");
        return n;
    }

    private static Map<String, String> scenesNotes() {
        Map<String, String> n = new LinkedHashMap<>();
        n.put("visualStyle", "비어 있지 않은 공통 화풍. 채널 visualStyle과 vertical(세로) 구도를 포함한다");
        n.put("scenes", "1~" + ScenesReview.MAX_SCENES + "개. 모든 script segment를 대본 순서대로 정확히 한 번씩 덮는다");
        n.put("scenes[].id", "비어 있지 않은 고유 ID");
        n.put("scenes[].order", "1부터 재생 순서대로 1씩 증가");
        n.put("scenes[].segmentIds", "1개 이상, 대본 순서");
        n.put("scenes[].estimatedDurationMs", "양의 정수. 모든 장면 합계가 `input.script.estimatedDurationMs`와 ±"
                + ScenesReview.TOTAL_TOLERANCE_MS + "ms 이내");
        n.put("scenes[].narration", "장면 segment들의 narration을 공백 하나로 이어 붙인 문자열과 정확히 같다");
        n.put("scenes[].visualDescription", "비어 있지 않음. 낭독에 없는 숫자·사실을 추가하지 않는다");
        n.put("scenes[].imagePrompt", "비어 있지 않음. 생성 이미지를 실제 사진·영상처럼 표현하지 않는다");
        n.put("scenes[].direction", "비어 있지 않음. 앞쪽 대괄호 태그 + 연출 설명");
        n.put("scenes[].transition", "다음 장면 전환(비우지 않기를 권장)");
        n.put("scenes[].subtitleText", "`narration`과 정확히 같은 문자열(요약 금지)");
        n.put("dynamicPlan", "Worker SCENES에서는 필수(생략·null 금지)");
        n.put("dynamicPlan.schemaVersion", "반드시 1");
        n.put("dynamicPlan.scenes", "`scenes`와 같은 개수·순서, 같은 id·segmentIds");
        n.put("dynamicPlan.scenes[].estimatedDurationMs", "1~60000");
        n.put("dynamicPlan.scenes[].media", "TEXT_TO_VIDEO는 비활성이므로 쓰지 않는다");
        n.put("dynamicPlan.scenes[].alternatives", "비용이 낮은 대안 media. 없으면 `[]`");
        n.put("dynamicPlan.scenes[].soundEvents", "장면 안에서 id가 겹치지 않는다. 없으면 `[]`");
        n.put("dynamicPlan.scenes[].soundEvents[].id", "비어 있지 않은 문자열");
        n.put("dynamicPlan.scenes[].soundEvents[].subjectAction", "비어 있지 않은 문자열(예: impact, arrival, pop)");
        n.put("dynamicPlan.scenes[].soundEvents[].searchTags", "비어 있지 않은 문자열의 배열");
        n.put("dynamicPlan.scenes[].soundEvents[].anchor.reference", "type이 SEGMENT·SCREEN_EVENT이면 비어 있지 않은 문자열 필수. 그 밖의 type은 문자열 또는 null");
        n.put("dynamicPlan.scenes[].soundEvents[].estimatedOffsetMs", "0~60000(참고값)");
        n.put("dynamicPlan.scenes[].soundEvents[].durationMs", "1~60000. SILENCE이면 필수");
        n.put("dynamicPlan.scenes[].soundEvents[].suggestedGainDb", "-60~0");
        return n;
    }
}
