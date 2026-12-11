package com.aistudio.production.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.aistudio.production.content.ContentStrategies;
import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.DynamicScenePlan.Anchor;
import com.aistudio.production.contract.DynamicScenePlan.AnchorType;
import com.aistudio.production.contract.DynamicScenePlan.Category;
import com.aistudio.production.contract.DynamicScenePlan.Media;
import com.aistudio.production.contract.DynamicScenePlan.Portrayal;
import com.aistudio.production.contract.DynamicScenePlan.Priority;
import com.aistudio.production.contract.DynamicScenePlan.SoundEvent;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionDiscovery.EvidencePlan;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionPlanning.InputVersion;
import com.aistudio.production.contract.ProductionPlanning.ResearchInput;
import com.aistudio.production.contract.ProductionPlanning.ResultRef;
import com.aistudio.production.contract.ProductionPlanning.Scene;
import com.aistudio.production.contract.ProductionPlanning.Scenes;
import com.aistudio.production.contract.ProductionPlanning.ScenesInput;
import com.aistudio.production.contract.ProductionPlanning.Script;
import com.aistudio.production.contract.ProductionPlanning.ScriptInput;
import com.aistudio.production.contract.ProductionPlanning.Snapshot;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.discovery.DiscoveryFixtures;
import com.aistudio.production.discovery.DiscoveryResponseValidator;
import com.aistudio.production.stage.PlanningReview;
import com.aistudio.production.stage.fake.FakePlanningProvider;
import com.aistudio.production.stage.fake.FakeResearchEvidenceProvider;
import com.aistudio.production.stage.fake.FixtureDocuments;
import com.aistudio.production.stage.fake.PlanningFixtures;

import tools.jackson.databind.json.JsonMapper;

/**
 * The Worker output contract (V2-05 request #1 regression): the rejected DISCOVER shape, valid results of every
 * Worker stage, and the structural rejections, all checked against the same server records the instructions are
 * generated from.
 */
class WorkerOutputContractTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String HASH = "a".repeat(64);
    static final String QUESTION = "How heavy would a teaspoon of neutron star be?";
    static final PlanningFixtures FIXTURES = PlanningFixtures.bundled();
    static final FakePlanningProvider PROVIDER = new FakePlanningProvider(FIXTURES,
            new FakeResearchEvidenceProvider(FIXTURES));
    static final PlanningReview REVIEW = new PlanningReview(new FixtureDocuments(FIXTURES));

    // --- request #1: the shape the Worker produced and the server rejected --------------------------------------

    /** Reconstructed from the reported rejection: no version, no coreTopic or assertions, plan items as strings. */
    static String rejectedDiscover() {
        List<Object> candidates = new ArrayList<>();
        for (var candidate : DiscoveryFixtures.response(5).candidates()) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("title", candidate.title());
            c.put("centralQuestion", candidate.centralQuestion());
            c.put("angle", candidate.angle());
            c.put("outline", candidate.outline());
            c.put("evidencePlan", candidate.evidencePlan().stream().map(EvidencePlan::searchQuestion).toList());
            c.put("suggestedScores", Map.of("interest", 20, "channelFit", 16, "originality", 16, "visualPotential", 12,
                    "evidencePotential", 12, "costEfficiency", 4));
            c.put("rationale", candidate.rationale());
            candidates.add(c);
        }
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(Map.of("candidates", candidates));
    }

    @Test
    void planningOutputSchemasAreClosedAndScriptReviewUsesItsOwnRequiredFields() {
        for (var stage : java.util.List.of(ProductionStage.DISCOVER, ProductionStage.RESEARCH,
                ProductionStage.SCRIPT, ProductionStage.SCENES)) {
            for (boolean author : new boolean[] {true, false}) {
                var schema = WorkerOutputContract.planningSchema(stage, author);
                assertThat(schema).containsEntry("type", "object").containsEntry("additionalProperties", false);
            }
        }
        assertThat(WorkerOutputContract.planningSchema(ProductionStage.SCRIPT, false).get("required"))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(String.class))
                .contains("criteriaScores", "suggestions", "reviewedScriptHash", "evidenceHash")
                .doesNotContain("segments");
    }

    @Test
    void theRejectedDiscoverShapeIsRejectedWithItsPathAndEachDefectIsNamed() {
        String rejected = rejectedDiscover();
        assertThatThrownBy(() -> WorkerOutputContract.canonical(ProductionStage.DISCOVER, rejected))
                .isInstanceOf(WorkerOutputContract.Violation.class)
                .hasMessage("WORKER_OUTPUT_SCHEMA $.version: missing (every field is required; write null only where allowed)");

        Map<String, Object> root = tree(rejected);
        root.put("version", 1);
        assertThatThrownBy(() -> canonical(ProductionStage.DISCOVER, root)).hasMessageContaining("$.candidates[0].coreTopic: missing");
        candidates(root).forEach(c -> c.put("coreTopic", "Neutron star density"));
        assertThatThrownBy(() -> canonical(ProductionStage.DISCOVER, root)).hasMessageContaining("$.candidates[0].assertions: missing");
        candidates(root).forEach(c -> c.put("assertions", List.of()));
        assertThatThrownBy(() -> canonical(ProductionStage.DISCOVER, root))
                .hasMessageContaining("$.candidates[0].evidencePlan[0]: must be an object");
    }

    @Test
    void theCorrectedDiscoverResultPassesTheContractAndTheExistingValidator() {
        String payload = PlanningJson.encode(DiscoveryFixtures.response(5)).json();
        assertThat(WorkerOutputContract.canonical(ProductionStage.DISCOVER, payload)).isEqualTo(payload);
        WorkerOutputContract.requireCanonical(ProductionStage.DISCOVER, payload);
        var response = JSON.readValue(payload, com.aistudio.production.contract.ProductionDiscovery.Response.class);
        DiscoveryResponseValidator.validate(DiscoveryFixtures.input(1, 5), response);
        assertThat(payload).contains("\"version\":1", "\"coreTopic\":", "\"assertions\":[]",
                "\"evidencePlan\":[{\"searchQuestion\":");
    }

    // --- valid results of every Worker stage ---------------------------------------------------------------------

    static Snapshot snapshot() {
        return new Snapshot(1, 2, 3, HASH, 4, HASH, "en", "Curious science", "Teens and adults", "Energetic, clear",
                "Clean infographic", 50);
    }

    static final InputVersion VERSION = new InputVersion("planning-prompt-1", "planning-rules-1", "fake-planning-1");

    static ResearchInput researchInput() {
        return new ResearchInput(snapshot(), VERSION, 1, HASH, QUESTION,
                "Compare the effect against familiar everyday scales to make it intuitive.",
                List.of("Hook: pose the question", "Close with one open question"),
                List.of(new EvidencePlan("TEXTBOOK", "What do current sources say about " + QUESTION + "?")), List.of());
    }

    static ProductionPlanning.Research research() {
        return PROVIDER.research(researchInput());
    }

    static ScriptInput scriptInput() {
        return new ScriptInput(snapshot(), VERSION, new ResultRef(10, ProductionStage.RESEARCH, HASH), research(), List.of());
    }

    static Script script() {
        return PROVIDER.writeScript(scriptInput());
    }

    static ScenesInput scenesInput() {
        return new ScenesInput(snapshot(), VERSION, new ResultRef(11, ProductionStage.SCRIPT, HASH), script());
    }

    /** Scenes as a Worker writes them: fixed narration and subtitle text plus an aligned dynamic plan. */
    static Scenes scenes() {
        Script script = script();
        var plan = PROVIDER.planScenes(scenesInput());
        List<Scene> scenes = new ArrayList<>();
        List<DynamicScenePlan.Scene> intents = new ArrayList<>();
        for (var draft : plan.scenes()) {
            String words = String.join(" ", draft.segmentIds().stream().map(id -> script.segments().stream()
                    .filter(s -> s.id().equals(id)).findFirst().orElseThrow().narration()).toList());
            scenes.add(new Scene(draft.id(), draft.order(), draft.segmentIds(), draft.estimatedDurationMs(), words,
                    draft.visualDescription(), draft.imagePrompt(), "[MEDIUM][PUSH_IN] " + draft.direction(),
                    draft.transition(), words));
            intents.add(new DynamicScenePlan.Scene(draft.id(), draft.segmentIds(), draft.estimatedDurationMs(),
                    Media.IMAGE, List.of(), false, Priority.NORMAL, List.of(new SoundEvent("pop", Category.SFX, "pop",
                            null, List.of("pop"), new Anchor(AnchorType.SCREEN_EVENT, "pop"), 0, null, -6,
                            Priority.NORMAL, Portrayal.STYLISTIC))));
        }
        return new Scenes(plan.visualStyle(), scenes, new DynamicScenePlan(1, intents));
    }

    static Object result(ProductionStage stage) {
        return switch (stage) {
            case DISCOVER -> DiscoveryFixtures.response(5);
            case RESEARCH -> research();
            case SCRIPT -> script();
            case SCENES -> scenes();
            default -> throw new IllegalArgumentException();
        };
    }

    @ParameterizedTest
    @EnumSource(value = ProductionStage.class, names = { "DISCOVER", "RESEARCH", "SCRIPT", "SCENES" })
    void aValidResultOfEveryWorkerStagePassesAndKeepsItsCanonicalBytes(ProductionStage stage) {
        String payload = PlanningJson.encode(result(stage)).json();
        assertThat(WorkerOutputContract.canonical(stage, payload)).isEqualTo(payload);
        WorkerOutputContract.requireCanonical(stage, payload);
        // the stage record reads it back to the same canonical text (the adoption backstop)
        assertThat(PlanningJson.encode(JSON.readValue(payload, WorkerOutputContract.type(stage))).json()).isEqualTo(payload);
    }

    @Test
    void theFixturePlanningResultsAlsoPassTheUnchangedSemanticReview() {
        assertThat(REVIEW.review(ProductionStage.RESEARCH, researchInput(), research()).blocked()).isFalse();
        assertThat(REVIEW.review(ProductionStage.SCRIPT, scriptInput(), script()).blocked()).isFalse();
        assertThat(REVIEW.review(ProductionStage.SCENES, scenesInput(), scenes()).blocked()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = ProductionStage.class, names = { "DISCOVER", "RESEARCH", "SCRIPT", "SCENES" })
    void formattingIsNamedButNeverRewrittenByTheServer(ProductionStage stage) {
        String payload = PlanningJson.encode(result(stage)).json();
        String pretty = JSON.writerWithDefaultPrettyPrinter().writeValueAsString(JSON.readValue(payload, Object.class));
        assertThat(pretty).isNotEqualTo(payload);
        // same values: the canonical text is identical, but adoption requires the file payload to be that text
        assertThat(WorkerOutputContract.canonical(stage, pretty)).isEqualTo(payload);
        assertThatThrownBy(() -> WorkerOutputContract.requireCanonical(stage, pretty))
                .hasMessageStartingWith("WORKER_OUTPUT_SCHEMA $: valid fields but not canonical JSON");
    }

    // --- structural rejections -------------------------------------------------------------------------------------

    @Test
    void missingRequiredFieldsAreRejectedInEveryStage() {
        expect(ProductionStage.DISCOVER, root -> candidates(root).getFirst().remove("rationale"),
                "$.candidates[0].rationale: missing");
        expect(ProductionStage.RESEARCH, root -> root.remove("scriptClaimIds"), "$.scriptClaimIds: missing");
        expect(ProductionStage.SCRIPT, root -> root.remove("timingRuleVersion"), "$.timingRuleVersion: missing");
        expect(ProductionStage.SCENES, root -> root.remove("dynamicPlan"), "$.dynamicPlan: missing");
        // an explicit null that the server allows still has to be written as a key
        expect(ProductionStage.DISCOVER, root -> candidates(root).getFirst().put("assertions",
                List.of(Map.of("assertion", "Neutron stars are dense."))), "$.candidates[0].assertions[0].evidenceId: missing");
    }

    @Test
    void wrongTypesAreRejected() {
        expect(ProductionStage.DISCOVER, root -> root.put("version", "1"), "$.version: must be an integer");
        expect(ProductionStage.DISCOVER, root -> scores(root).put("interest", 20.5), "$.candidates[0].suggestedScores.interest: must be an integer");
        expect(ProductionStage.SCRIPT, root -> root.put("estimatedDurationMs", "50000"), "$.estimatedDurationMs: must be an integer");
        expect(ProductionStage.SCRIPT, root -> root.put("segments", Map.of()), "$.segments: must be an array");
        expect(ProductionStage.SCENES, root -> intents(root).getFirst().put("subjectMotionRequired", "false"),
                "$.dynamicPlan.scenes[0].subjectMotionRequired: must be true or false");
        expect(ProductionStage.DISCOVER, root -> root.put("version", 4_000_000_000L), "$.version: integer out of range");
        expect(ProductionStage.SCRIPT, root -> root.put("estimatedDurationMs", null), "$.estimatedDurationMs: must not be null");
    }

    @Test
    void researchKeepsCanonicalNullsAlreadyAllowedByTheServer() {
        var base = research();
        var investigations = new ArrayList<>(base.investigations());
        investigations.add(null);
        var sources = new ArrayList<>(base.sources());
        sources.add(new ProductionPlanning.Source("lead", ProductionPlanning.SourceOrigin.MODEL_HINT,
                ProductionPlanning.SourceStatus.UNVERIFIED, null, null, null, null, null));
        var claims = new ArrayList<>(base.claims());
        claims.add(new ProductionPlanning.Claim("lead-claim", ProductionPlanning.ClaimKind.UNVERIFIED, "A lead",
                Arrays.asList(new ProductionPlanning.EvidenceRef("lead", null, null,
                        ProductionPlanning.Relation.INSUFFICIENT), null), null));
        var result = new ProductionPlanning.Research(base.question(), base.angle(), investigations, claims,
                sources, null, base.scriptClaimIds());
        String payload = PlanningJson.encode(result).json();
        var decoded = JSON.readValue(payload, ProductionPlanning.Research.class);

        assertThat(PlanningJson.encode(decoded).json()).isEqualTo(payload);
        assertThat(REVIEW.review(ProductionStage.RESEARCH, researchInput(), decoded).blocked()).isFalse();
        WorkerOutputContract.requireCanonical(ProductionStage.RESEARCH, payload);
        assertThat(WorkerOutputContract.describe(ProductionStage.RESEARCH))
                .contains("null 가능, 원소 null 가능", "보유 문서가 없는 단서는 null 가능");
    }

    @Test
    void nullRequiredValuesAreRejectedInEveryStage() {
        expect(ProductionStage.DISCOVER, root -> candidates(root).getFirst().put("coreTopic", null),
                "$.candidates[0].coreTopic: must not be null");
        expect(ProductionStage.RESEARCH, root -> claims(root).getFirst().put("kind", null),
                "$.claims[0].kind: must not be null");
        expect(ProductionStage.SCRIPT, root -> root.put("language", null), "$.language: must not be null");
        expect(ProductionStage.SCENES, root -> sounds(root).getFirst().put("anchor", null),
                "$.dynamicPlan.scenes[0].soundEvents[0].anchor: must not be null");
    }

    @Test
    void timingAndAnchorGuidanceMatchTheServerRules() {
        assertThat(WorkerOutputContract.describe(ProductionStage.SCRIPT))
                .contains("10% 이내의 제출값", "35000~65000ms 제한과 40000~60000ms 목표는 서버가 낭독을 바탕으로 계산한 추정값에 적용");
        assertThat(WorkerOutputContract.describe(ProductionStage.SCENES))
                .contains("SEGMENT·SCREEN_EVENT이면 비어 있지 않은 문자열 필수. 그 밖의 type은 문자열 또는 null");
        var anchor = new Anchor(AnchorType.SCENE_START, "marker");
        assertThat(anchor.reference()).isEqualTo("marker");
        assertThatThrownBy(() -> new Anchor(AnchorType.SEGMENT, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void malformedNestedObjectsAreRejected() {
        expect(ProductionStage.DISCOVER, root -> candidates(root).getFirst().put("suggestedScores", List.of(20)),
                "$.candidates[0].suggestedScores: must be an object");
        expect(ProductionStage.RESEARCH, root -> claims(root).getFirst().put("evidenceRefs", List.of("doc-1")),
                "$.claims[0].evidenceRefs[0]: must be an object");
        expect(ProductionStage.SCENES, root -> sounds(root).getFirst().put("anchor", "SCREEN_EVENT"),
                "$.dynamicPlan.scenes[0].soundEvents[0].anchor: must be an object");
        expect(ProductionStage.SCENES, root -> root.put("dynamicPlan", null), "$.dynamicPlan: must not be null");
        expect(ProductionStage.DISCOVER, root -> candidates(root).getFirst().put("hook", "A teaspoon weighs a mountain"),
                "$.candidates[0].hook: unknown field");
    }

    @Test
    void invalidEnumValuesAreRejected() {
        expect(ProductionStage.RESEARCH, root -> claims(root).getFirst().put("kind", "FACTUAL"),
                "$.claims[0].kind: must be one of [FACT, HYPOTHESIS, SCENARIO, UNVERIFIED]");
        expect(ProductionStage.SCENES, root -> intents(root).getFirst().put("media", "VIDEO"),
                "$.dynamicPlan.scenes[0].media: must be one of [IMAGE, IMAGE_TO_VIDEO, TEXT_TO_VIDEO, PROCEDURAL_ANIMATION]");
        expect(ProductionStage.SCENES, root -> sounds(root).getFirst().put("category", "sfx"),
                "$.dynamicPlan.scenes[0].soundEvents[0].category: must be one of");
    }

    @Test
    void notJsonDuplicateKeysAndOversizeAreRejected() {
        assertThatThrownBy(() -> WorkerOutputContract.canonical(ProductionStage.SCRIPT, "```json\n{}\n```"))
                .hasMessageContaining("$: not a single valid JSON value");
        assertThatThrownBy(() -> WorkerOutputContract.canonical(ProductionStage.DISCOVER,
                "{\"version\":1,\"version\":1,\"candidates\":[]}")).hasMessageContaining("duplicate keys");
        assertThatThrownBy(() -> WorkerOutputContract.canonical(ProductionStage.DISCOVER,
                "{\"pad\":\"" + "x".repeat(33 * 1024) + "\"}")).hasMessageContaining("payload exceeds 32768 bytes");
    }

    // --- the issued instructions ---------------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = ProductionStage.class, names = { "DISCOVER", "RESEARCH", "SCRIPT", "SCENES" })
    void theContractTextNamesEveryFieldAndEnumOfTheServerRecord(ProductionStage stage) {
        String text = WorkerOutputContract.describe(stage);
        List<String> paths = WorkerOutputContract.paths(stage);
        for (String path : paths) {
            String name = path.substring(path.lastIndexOf('.') + 1).replace("[]", "");
            assertThat(text).as(path).contains("- `" + name + "`: ");
        }
        // no stale note: every annotated path exists in the record
        assertThat(paths).containsAll(WorkerOutputContract.notedPaths(stage));
        assertThat(text).contains(WorkerOutputContract.VERSION, "모두 필수 키", "정규 JSON", "worker-envelope.ps1");
        if (stage == ProductionStage.DISCOVER) {
            assertThat(text).contains("`version`: 정수, null 금지. 반드시 1", "`coreTopic`: 문자열", "`assertions`: 배열(원소: 객체)",
                    "`evidencePlan`: 배열(원소: 객체)", "`evidenceId`: 문자열, null 가능", "`sourceType`: 문자열");
        }
        if (stage == ProductionStage.SCENES) {
            assertThat(text).contains("enum IMAGE | IMAGE_TO_VIDEO | TEXT_TO_VIDEO | PROCEDURAL_ANIMATION",
                    "enum BGM | FOLEY | SFX | AMBIENCE | COMEDY_SFX | TRANSITION_SFX | SILENCE", "`subtitleText`");
        }
    }

    @ParameterizedTest
    @EnumSource(value = ProductionStage.class, names = { "DISCOVER", "RESEARCH", "SCRIPT", "SCENES" })
    void newInstructionsForClaudeAndCodexEndWithTheSameContractAndKeepTheIfnovaStrategy(ProductionStage stage) {
        String contract = WorkerOutputContract.describe(stage);
        assertThat(WorkerInstructions.forStage(stage).text()).endsWith(contract);
        var pack = ContentStrategies.require(ContentStrategies.IFNOVA);
        var frozen = WorkerInstructions.freeze(ContentStrategyPromptTest.profile("en-US", ContentStrategies.IFNOVA));
        String ifnova = frozen.worker().get(stage).text();
        assertThat(WorkerInstructions.forProfile(stage, ContentStrategyPromptTest.profile("en-US", ContentStrategies.IFNOVA))
                .text()).isEqualTo(ifnova);
        assertThat(ifnova).endsWith(contract).contains(pack.stage(stage), pack.review(), "# 독립 검수");
        // the review file tells Codex to repair contract violations of the draft
        assertThat(ifnova).contains("초안과 같은 **출력 계약**", "최종본에서 계약대로 고친다");
        assertThat(ifnova).doesNotContain("`ProductionDiscovery.Response` 스키마", "키 순서는 자유", "내레이션 요약을 적되");
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    static void expect(ProductionStage stage, Consumer<Map<String, Object>> change, String message) {
        Map<String, Object> root = tree(PlanningJson.encode(result(stage)).json());
        change.accept(root);
        assertThatThrownBy(() -> canonical(stage, root)).isInstanceOf(WorkerOutputContract.Violation.class)
                .hasMessageContaining(message);
    }

    static String canonical(ProductionStage stage, Map<String, Object> root) {
        return WorkerOutputContract.canonical(stage, JSON.writeValueAsString(root));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> tree(String json) {
        return JSON.readValue(json, LinkedHashMap.class);
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> candidates(Map<String, Object> root) {
        return (List<Map<String, Object>>) root.get("candidates");
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> scores(Map<String, Object> root) {
        return (Map<String, Object>) candidates(root).getFirst().get("suggestedScores");
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> claims(Map<String, Object> root) {
        return (List<Map<String, Object>>) root.get("claims");
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> intents(Map<String, Object> root) {
        return (List<Map<String, Object>>) ((Map<String, Object>) root.get("dynamicPlan")).get("scenes");
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> sounds(Map<String, Object> root) {
        return (List<Map<String, Object>>) intents(root).getFirst().get("soundEvents");
    }

    /** 2026-12-10 (V6): a version 6 SCRIPT contract has no minimum length; earlier versions keep their bytes. */
    @Test
    void theVariableLengthScriptContractDropsOnlyTheMinimum() {
        String fixed = WorkerOutputContract.describe(ProductionStage.SCRIPT);
        String variable = WorkerOutputContract.describe(ProductionStage.SCRIPT, true);
        assertThat(WorkerOutputContract.describe(ProductionStage.SCRIPT, false)).isEqualTo(fixed);
        assertThat(fixed).contains("35000~65000ms");
        assertThat(variable).doesNotContain("35000", "40000~60000ms").contains("최소 길이는 없고", "180000ms");
        assertThat(WorkerOutputContract.describe(ProductionStage.SCENES, true))
                .isEqualTo(WorkerOutputContract.describe(ProductionStage.SCENES));
    }
    /** 2026-12-10 (version 7): the automated contract drops only the manual-run lines; the others keep their bytes. */
    @Test
    void theAutomatedContractDropsOnlyTheManualRunLines() {
        for (var stage : List.of(ProductionStage.DISCOVER, ProductionStage.RESEARCH, ProductionStage.SCRIPT)) {
            String manual = WorkerOutputContract.describe(stage, true);
            String automated = WorkerOutputContract.describe(stage, true, true);
            assertThat(WorkerOutputContract.describe(stage, true, false)).isEqualTo(manual);
            assertThat(manual).contains("worker-envelope.ps1");
            assertThat(automated).doesNotContain("worker-envelope.ps1", "봉투", "저장해도")
                    .isEqualTo(manual.replace(WorkerOutputContract.MANUAL_RUN, ""))
                    .contains("서버는 정규 JSON만 받는다", "모두 필수 키");
        }
        assertThat(WorkerOutputContract.describeSpecScenes(false)).isEqualTo(WorkerOutputContract.describeSpecScenes());
        assertThat(WorkerOutputContract.describeSpecScenes(true)).doesNotContain("worker-envelope.ps1")
                .isEqualTo(WorkerOutputContract.describeSpecScenes().replace(WorkerOutputContract.MANUAL_RUN, ""));
    }
}
