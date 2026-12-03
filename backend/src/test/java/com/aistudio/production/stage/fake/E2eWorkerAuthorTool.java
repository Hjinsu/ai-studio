package com.aistudio.production.stage.fake;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.DynamicScenePlan.Anchor;
import com.aistudio.production.contract.DynamicScenePlan.AnchorType;
import com.aistudio.production.contract.DynamicScenePlan.Category;
import com.aistudio.production.contract.DynamicScenePlan.Media;
import com.aistudio.production.contract.DynamicScenePlan.Portrayal;
import com.aistudio.production.contract.DynamicScenePlan.Priority;
import com.aistudio.production.contract.DynamicScenePlan.SoundEvent;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionDiscovery;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.contract.ProductionSpec.View;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.WorkerDiscoveryRequest;
import com.aistudio.production.contract.WorkerExchange;
import com.aistudio.production.discovery.DiscoveryFixtures;
import com.aistudio.production.script.ScriptVerdict;
import com.aistudio.production.worker.WorkerEnvelopes;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Local E2E helper, not a regression test: it plays the user's role in the file exchange (Claude draft and Codex
 * review) with the bundled FAKE planning fixtures, so a real app run can go from request to MP4 offline. Skipped
 * unless {@code AI_STUDIO_E2E_MODE} is set. Modes: {@code docs} writes server-held copies of the fixture documents
 * to {@code AI_STUDIO_E2E_DOCS}; {@code answer} answers every request file under {@code AI_STUDIO_E2E_EXCHANGE}
 * that has no draft yet. The answer for SCENES carries the directing tags, dynamic media plan and sound events.
 */
@Tag("e2e-tool")
class E2eWorkerAuthorTool {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String SUFFIX = "\nServer-held copy imported for local E2E.";
    static final String TARGET = "Why is a day on Venus longer than its year?";

    final PlanningFixtures fixtures = PlanningFixtures.bundled();
    final FakePlanningProvider provider = new FakePlanningProvider(fixtures, new FakeResearchEvidenceProvider(fixtures));

    @Test
    void run() throws Exception {
        String mode = System.getenv("AI_STUDIO_E2E_MODE");
        assumeTrue(mode != null, "E2E author tool not requested");
        if ("docs".equals(mode)) {
            Path out = Files.createDirectories(Path.of(System.getenv("AI_STUDIO_E2E_DOCS")));
            for (var topic : fixtures.topics()) {
                for (var doc : topic.documents()) {
                    Map<String, Object> file = new LinkedHashMap<>();
                    file.put("url", url(topic.key(), doc));
                    file.put("title", doc.title());
                    file.put("publisher", doc.publisher());
                    file.put("text", doc.text() + SUFFIX);
                    file.put("verifiedBy", "local-e2e");
                    file.put("verifiedAt", "2026-11-30T00:00:00Z");
                    Files.writeString(out.resolve(topic.key() + "-" + doc.id() + ".json"), JSON.writeValueAsString(file));
                }
            }
            return;
        }
        Path root = Path.of(System.getenv("AI_STUDIO_E2E_EXCHANGE"));
        try (var files = Files.list(root.resolve("requestScript"))) {
            for (Path request : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                Path draft = root.resolve("draftScript").resolve(request.getFileName());
                if (!Files.exists(draft)) {
                    answer(root, request);
                }
            }
        }
    }

    private void answer(Path root, Path requestFile) throws Exception {
        JsonNode request = JSON.readTree(Files.readString(requestFile, StandardCharsets.UTF_8));
        JsonNode id = request.path("identity");
        var identity = new WorkerExchange.Identity(id.path("schemaVersion").asInt(), id.path("jobId").asLong(),
                id.path("requestId").asLong(), id.path("stepId").asLong(),
                ProductionStage.valueOf(id.path("stage").asString()), id.path("attempt").asInt(),
                id.path("epoch").asLong(), id.path("inputSha256").asString(),
                id.path("selectionSha256").isNull() ? null : id.path("selectionSha256").asString());
        String input = request.path("input").asString();
        String instructions = request.path("instructions").asString();
        Object body = switch (identity.stage()) {
            case DISCOVER -> discover(JSON.readValue(input, WorkerDiscoveryRequest.class));
            case RESEARCH -> research(JSON.readValue(input, ProductionPlanning.ResearchInput.class));
            case SCRIPT -> script(JSON.readValue(input, ProductionPlanning.ScriptInput.class));
            case SCENES -> {
                var planned = JSON.readValue(input, ProductionPlanning.ScenesInput.class);
                yield instructions.contains("scenes-plan-2") ? specScenes(planned, scenes(planned), instructions)
                        : scenes(planned);
            }
            default -> throw new IllegalArgumentException(identity.stage().name());
        };
        String payload = PlanningJson.encode(body).json();
        String review = payload;
        if (identity.stage() == ProductionStage.SCRIPT && instructions.contains(ScriptVerdict.POLICY)) {
            review = PlanningJson.encode(verdict(JSON.readValue(input, ProductionPlanning.ScriptInput.class),
                    CanonicalJson.sha256Hex(payload))).json();
        }
        Files.createDirectories(root.resolve("draftScript"));
        Files.createDirectories(root.resolve("resultScript"));
        String name = requestFile.getFileName().toString();
        Files.writeString(root.resolve("draftScript").resolve(name), WorkerEnvelopes.writeDraft(identity, payload, JSON));
        Files.writeString(root.resolve("resultScript").resolve(name),
                WorkerEnvelopes.writeReview(identity, CanonicalJson.sha256Hex(payload), review, JSON));
        System.out.println("answered " + identity.stage() + " " + name);
    }

    /** v2-media-3: the reviewer's verdict; {@code AI_STUDIO_E2E_VERDICT=UNCERTAIN} leaves the decision to a person. */
    private static ScriptVerdict verdict(ProductionPlanning.ScriptInput input, String scriptHash) {
        var word = ScriptVerdict.Word.valueOf(System.getenv().getOrDefault("AI_STUDIO_E2E_VERDICT", "PASS"));
        boolean pass = word == ScriptVerdict.Word.PASS;
        var scores = new java.util.HashMap<>(ScriptVerdict.MAXIMUM);
        if (!pass) {
            scores.put("facts", 5);
        }
        return new ScriptVerdict(word, scores.values().stream().mapToInt(i -> i).sum(), scores, List.of(),
                pass ? List.of() : List.of("A person should read the ending."), ScriptVerdict.REVIEWER,
                ScriptVerdict.POLICY, scriptHash, input.researchRef().bodyHash());
    }

    /** v2-media-3: one or two shots per segment; every shot shows the first listed character, its view by composition. */
    private static ProductionPlanning.SpecScenes specScenes(ProductionPlanning.ScenesInput input,
            ProductionPlanning.Scenes plan, String instructions) {
        var listed = java.util.regex.Pattern.compile("(?m)^- (\\S+) / (\\S+) / (\\S+)$").matcher(instructions).results()
                .toList();
        String id = listed.isEmpty() ? null : listed.getFirst().group(1);
        var views = listed.stream().filter(m -> m.group(1).equals(id)).map(m -> View.valueOf(m.group(3)))
                .filter(view -> view != View.MULTI_VIEW).toList();
        Map<String, ProductionPlanning.Segment> segments = new LinkedHashMap<>();
        input.script().segments().forEach(segment -> segments.put(segment.id(), segment));
        List<ProductionSpec.Scene> scenes = new ArrayList<>();
        int count = 0;
        for (var scene : plan.scenes()) {
            List<ProductionSpec.Shot> shots = new ArrayList<>();
            for (String segment : scene.segmentIds()) {
                int parts = scene.segmentIds().size() == 1 && segments.get(segment).narration().length() > 120 ? 2 : 1;
                for (int part = 0; part < parts; part++) {
                    List<ProductionSpec.Character> characters = List.of();
                    String action = "the subject moves";
                    if (!views.isEmpty()) {
                        View view = views.get(count % views.size());
                        characters = List.of(new ProductionSpec.Character(id, listed.getFirst().group(2), view, "stands",
                                "moves through the scene"));
                        action = id + " moves through the scene, seen from " + view;
                    }
                    shots.add(new ProductionSpec.Shot(scene.id() + "." + segment + (part == 0 ? "" : "b"), List.of(segment),
                            "a quiet stage for the explanation", action, characters,
                            List.of("logo not in the reference", "text", "mouth", "nose", "changed outfit"),
                            count == 0 ? 9 : 0));
                    count++;
                }
            }
            scenes.add(new ProductionSpec.Scene(scene.id(), "explain", scene.segmentIds(), shots));
        }
        List<DynamicScenePlan.Scene> intents = plan.scenes().stream().map(scene -> new DynamicScenePlan.Scene(scene.id(),
                scene.segmentIds(), scene.estimatedDurationMs(), Media.IMAGE_TO_VIDEO, List.of(), scene.order() == 1,
                Priority.NORMAL, List.of())).toList();
        return new ProductionPlanning.SpecScenes(plan.visualStyle(), plan.scenes(), new DynamicScenePlan(1, intents),
                new ProductionSpec(input.scriptRef().bodyHash(), "calm", scenes, List.of(), List.of(), null, List.of()));
    }

    /** The English fixture script, tagged with the snapshot language (for example en-US) as the Worker writes it. */
    private ProductionPlanning.Script script(ProductionPlanning.ScriptInput input) {
        var script = provider.writeScript(input);
        String language = input.snapshot().language();
        if (language == null || !language.startsWith(script.language())) {
            return script;
        }
        return new ProductionPlanning.Script(language, script.segments(), script.hookSegmentIds(),
                script.estimatedDurationMs(), script.timingRuleVersion(), script.editorialIntent());
    }

    private ProductionDiscovery.Response discover(WorkerDiscoveryRequest request) {
        var target = DiscoveryFixtures.candidate("Venus rotation", TARGET, "A Day on Venus Outlasts Its Year",
                "Use a what-if thought experiment with a stranded astronaut.");
        List<ProductionDiscovery.Candidate> list = new ArrayList<>(List.of(target));
        for (var filler : DiscoveryFixtures.fillers(10)) {
            if (list.size() < request.discovery().candidateCount() && !filler.centralQuestion().contains("Venus")) {
                list.add(filler);
            }
        }
        return new ProductionDiscovery.Response(com.aistudio.production.discovery.DiscoveryRules.RESPONSE_VERSION, list);
    }

    private ProductionPlanning.Research research(ProductionPlanning.ResearchInput input) {
        var sample = provider.research(input);
        var sources = sample.sources().stream().map(source -> {
            var doc = fixtures.topics().stream().flatMap(t -> t.documents().stream())
                    .filter(d -> d.hash().equals(source.documentHash())).findFirst().orElseThrow();
            String topic = fixtures.topics().stream().filter(t -> t.documents().contains(doc)).findFirst().orElseThrow().key();
            String url = url(topic, doc);
            return new ProductionPlanning.Source(source.id(), ProductionPlanning.SourceOrigin.RETRIEVED,
                    ProductionPlanning.SourceStatus.VERIFIED, url, source.title(), source.publisher(),
                    "2026-11-30T00:00:00Z", CanonicalJson.sha256Hex(doc.text() + SUFFIX));
        }).toList();
        return new ProductionPlanning.Research(sample.question(), sample.angle(), sample.investigations(),
                sample.claims(), sources, sample.limitations(), sample.scriptClaimIds());
    }

    /** Character-led directing over the fixture scenes, with a mixed media plan and action-anchored sound. */
    private ProductionPlanning.Scenes scenes(ProductionPlanning.ScenesInput input) {
        var plan = provider.planScenes(input);
        var script = input.script();
        String[] tags = {"[CLOSE_UP][STATIC][FREEZE_HIT][IMPACT_FLASH][T_FLASH] ",
                "[WIDE][PUSH_IN][DROP][T_WHIP] ", "[TRACK_RIGHT][VIGNETTE][T_FADE] ", "[SLOW_MOTION][T_SLIDE] ",
                "[CRASH_ZOOM][COLOR_POP] "};
        List<ProductionPlanning.Scene> scenes = new ArrayList<>();
        List<DynamicScenePlan.Scene> intents = new ArrayList<>();
        for (int i = 0; i < plan.scenes().size(); i++) {
            var draft = plan.scenes().get(i);
            String narration = script.segments().stream().filter(s -> draft.segmentIds().contains(s.id()))
                    .map(ProductionPlanning.Segment::narration).collect(java.util.stream.Collectors.joining(" "));
            String tag = tags[Math.min(i, tags.length - 1)];
            scenes.add(new ProductionPlanning.Scene(draft.id(), draft.order(), draft.segmentIds(),
                    draft.estimatedDurationMs(), narration, draft.visualDescription(), draft.imagePrompt(),
                    tag + draft.direction(), draft.transition(), narration));
            List<SoundEvent> sounds = new ArrayList<>();
            Media media;
            boolean motion;
            Priority priority = Priority.NORMAL;
            switch (i) {
                case 0 -> {
                    media = Media.IMAGE_TO_VIDEO;
                    motion = true;
                    priority = Priority.CRITICAL;
                    sounds.add(sound("bgm", Category.BGM, new Anchor(AnchorType.SCENE_START, null), Priority.NORMAL,
                            List.of("comedy"), -18, null));
                    sounds.add(sound("burst", Category.SFX, new Anchor(AnchorType.SCREEN_EVENT, "burst"),
                            Priority.CRITICAL, List.of("impact"), -6, 400));
                }
                case 1 -> {
                    media = Media.PROCEDURAL_ANIMATION;
                    motion = true;
                    sounds.add(sound("thud", Category.FOLEY, new Anchor(AnchorType.SCREEN_EVENT, "impact"),
                            Priority.CRITICAL, List.of("thud"), -6, 500));
                    sounds.add(sound("whoosh", Category.TRANSITION_SFX, new Anchor(AnchorType.TRANSITION, null),
                            Priority.OPTIONAL, List.of("whoosh"), -12, 600));
                }
                case 2 -> {
                    media = Media.IMAGE;
                    motion = false;
                    sounds.add(sound("room", Category.AMBIENCE, new Anchor(AnchorType.SCENE_START, null),
                            Priority.OPTIONAL, List.of("room"), -26, null));
                    // a still has no measurable action: this critical cue must wait for the user's position
                    sounds.add(sound("gasp", Category.COMEDY_SFX, new Anchor(AnchorType.SCREEN_EVENT, "reaction"),
                            Priority.CRITICAL, List.of("boing"), -8, 800));
                }
                case 3 -> {
                    media = Media.IMAGE_TO_VIDEO;
                    motion = true;
                }
                default -> {
                    media = Media.IMAGE;
                    motion = false;
                    if (i == plan.scenes().size() - 1) {
                        sounds.add(sound("hush", Category.SILENCE, new Anchor(AnchorType.SCENE_START, null),
                                Priority.NORMAL, List.of("pause"), 0, 900));
                        sounds.add(sound("boing", Category.COMEDY_SFX, new Anchor(AnchorType.SCREEN_EVENT, "zoom"),
                                Priority.CRITICAL, List.of("boing"), -8, 800));
                    }
                }
            }
            intents.add(new DynamicScenePlan.Scene(draft.id(), draft.segmentIds(), draft.estimatedDurationMs(), media,
                    media == Media.IMAGE ? List.of() : List.of(Media.PROCEDURAL_ANIMATION, Media.IMAGE), motion,
                    priority, sounds));
        }
        return new ProductionPlanning.Scenes(plan.visualStyle(), scenes, new DynamicScenePlan(1, intents));
    }

    /** Server-held copies get an ordinary public address; the reserved .invalid name is for offline fixtures only. */
    static String url(String topic, PlanningFixtures.Document doc) {
        return "https://example.org/e2e/" + topic + "-" + doc.id();
    }

    static SoundEvent sound(String id, Category category, Anchor anchor, Priority priority, List<String> tags, int gain,
            Integer duration) {
        return new SoundEvent(id, category, "character action " + id, "playful", tags, anchor, 0, duration, gain,
                priority, Portrayal.STYLISTIC);
    }
}
