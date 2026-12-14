package com.aistudio.localworker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aistudio.channel.ChannelMediaOptions;
import com.aistudio.production.content.ExpertPrompts;
import com.aistudio.production.content.GuidancePacks;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionDiscovery;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.contract.WorkerExchange;
import com.aistudio.production.contract.WorkerDiscoveryRequest;
import com.aistudio.production.localworker.VisionTasks;
import com.aistudio.production.worker.WorkerEnvelopes;
import com.aistudio.production.worker.WorkerInstructions;

import tools.jackson.databind.json.JsonMapper;

class SubscriptionCliTest {
    @TempDir Path root;

    /**
     * SHA-256 of the instruction header (every byte before the serialized job) that the merged
     * ifnova-expert-prompts-1 build (8c25653) produced for the same fixtures. The serialized job is compared as JSON:
     * its map key order is not fixed between JVM runs.
     */
    static final Map<String, String> VERSION_1_HEADER_SHA = Map.ofEntries(
            Map.entry("discover-claude", "a3f4c2c2db6f55f40d821d90a5f1d441cef9a44cb1ac3958d36777d78c73b4b5"),
            Map.entry("discover-codex", "e48a96655f2c10764f2b9188c4622fa0c9e5e8190241ea05c89390cc65a205df"),
            Map.entry("edit-claude", "39f7df50bd972ffae2c356c994f87a329437f852c9d91eb24d673cecde7cc394"),
            Map.entry("edit-codex", "5bac0245cc9a0f37ca3268d3c11d4e4a04a504a2ceedeabec3dec7a2a178e9c2"),
            Map.entry("final-vision", "aa85ec67ca242f0079cbe6fd1f906865e6d937307db5f110f8a9f28a6dd6a259"),
            Map.entry("image-vision", "ebad34b7226544aefb2441667099031fed9d42259ff8ddf72364c769734920d9"),
            Map.entry("research-claude", "9231b0139c84373d4f4a946d74d4221cf9bb21febc69ea67090d9a117c54bcae"),
            Map.entry("research-codex", "5f673e681db734d7260b65976316a0b4b53a006aef3d75cfcdcd6d0e704d8340"),
            Map.entry("scenes-claude", "8470ae782766b114d8c8c4fefcb7e24f61c4ced72bfa0f58933e5e7d53c0fcd7"),
            Map.entry("scenes-codex", "0b6608e9e242a889a1840be1dfdf45b1da25554ab553ed963820fe5ade8f6b77"),
            Map.entry("script-claude", "9a1210885e1b0f8b3254dddc30eb4aa945fbc17e508cf71083a072f037e7f58f"),
            Map.entry("script-codex", "f5ee35258c04b1322707a680c93c9f1c7d0b1063f528373442d1b73413bbcfb3"),
            Map.entry("video-vision", "0158ec22e209a04ad0dccf8179cceb6856b60f02d97c4329911d18bd6c8411eb"));

    @Test
    void composedChannelAndBudgetInstructionsReachBothRolesAsGuidance() {
        var json = JsonMapper.builder().build();
        var cli = new SubscriptionCli(json, null, null, null, null);
        String instructions = "Keep related actions together. Available KRW: 4500.";
        String hash = LocalWorkerProtocol.sha256(instructions.getBytes(StandardCharsets.UTF_8));
        var request = json.createObjectNode().put("instructionComposition", "channel-budget-1")
                .put("instructions", instructions).put("instructionsSha256", hash);
        for (boolean author : List.of(true, false)) {
            String prompt = new String(cli.prompt(author, false, false, Map.of("request", request.toString())),
                    StandardCharsets.UTF_8);
            assertThat(prompt).containsOnlyOnce(instructions)
                    .contains("server-issued frozen production instructions", "Job payload follows.");
        }
        request.put("instructions", "A modified instruction");
        assertThatThrownBy(() -> cli.prompt(true, false, false, Map.of("request", request.toString())))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid composed production instructions");
    }

    @Test
    void expertPromptsUseTheActualCliSerializerAndKeepTheLegacyContract() throws Exception {
        var profile = RealMediaProfile.fromChannel(7, "en-US", "Puck", "fixture-price",
                RealMediaProfile.ExecutionMode.USER_FILE_WORKER, List.of("fixture-tts"),
                ChannelMediaOptions.from(Map.of("realMedia", Map.of("contentStrategy", "ifnova"))),
                RealMediaProfile.SupplierMode.FAKE);
        var frozen = WorkerInstructions.freezeAttempts(profile);
        assertThat(frozen.expertPrompts()).isEqualTo(ExpertPrompts.current());
        assertThat(frozen.expertPrompts().version()).isEqualTo(ExpertPrompts.VERSION_3);
        // A request frozen by the v1 build carried the same stage text under the v1 version and selection.
        var v1Stages = new java.util.EnumMap<ProductionStage, com.aistudio.production.contract.FrozenPrompts.Prompt>(
                ProductionStage.class);
        frozen.worker().forEach((stage, prompt) -> v1Stages.put(stage,
                new com.aistudio.production.contract.FrozenPrompts.Prompt(ExpertPrompts.VERSION_1, prompt.sha256(),
                        prompt.text())));
        var v1 = new com.aistudio.production.contract.FrozenPrompts(frozen.schema(), frozen.outputSchema(), v1Stages,
                frozen.narrationStyle(), frozen.narrationHookStyle(), ExpertPrompts.forVersion(ExpertPrompts.VERSION_1));
        Path examples = Path.of("build/reports/expert-prompts");
        var previous = examples(v1, examples.resolve("v1"));
        assertThat(previous.keySet()).isEqualTo(VERSION_1_HEADER_SHA.keySet());
        previous.forEach((name, bytes) -> assertThat(LocalWorkerProtocol.sha256(header(bytes))).as(name)
                .isEqualTo(VERSION_1_HEADER_SHA.get(name)));
        var current = examples(frozen, examples);
        var sizes = new java.util.ArrayList<>(List.of("path\tv1Bytes\tv2Bytes\tdelta\tv2SHA256"));
        for (var name : new java.util.TreeSet<>(current.keySet())) {
            byte[] next = current.get(name);
            String text = new String(next, StandardCharsets.UTF_8);
            assertThat(text).doesNotContain("genmedia", "image_gen", "OPENROUTER", "pip install", "npx ");
            sizes.add(name + "\t" + previous.get(name).length + "\t" + next.length + "\t"
                    + (next.length - previous.get(name).length) + "\t" + LocalWorkerProtocol.sha256(next));
        }
        Files.write(examples.resolve("sizes.tsv"), sizes, StandardCharsets.UTF_8);
    }

    /**
     * V28: the instructions, roles and Skill text depend on the slot, never on the AI that runs it. Only a Claude-run
     * script review adds the one line naming its reviewer; a Codex-run slot keeps the exact bytes it had before V28.
     */
    private static void sameSlotSameBytesOnEitherAi(SubscriptionCli cli, boolean author, Map<String, ?> job,
            boolean scriptReview) {
        byte[] onCodex = cli.prompt(author, false, false, job, "CODEX");
        byte[] onClaude = cli.prompt(author, false, false, job, "CLAUDE");
        assertThat(cli.prompt(author, false, false, job)).isEqualTo(author ? onClaude : onCodex);
        if (!scriptReview) {
            assertThat(onClaude).isEqualTo(onCodex);
            return;
        }
        assertThat(new String(header(onClaude), StandardCharsets.UTF_8))
                .isEqualTo(new String(header(onCodex), StandardCharsets.UTF_8) + SubscriptionCli.CLAUDE_SCRIPT_REVIEWER);
        assertThat(new String(onClaude, StandardCharsets.UTF_8)).containsOnlyOnce("set `reviewer` to `claude`");
        assertThat(new String(onCodex, StandardCharsets.UTF_8)).doesNotContain("`claude`");
    }

    private static byte[] header(byte[] prompt) {
        String text = new String(prompt, StandardCharsets.UTF_8);
        return text.substring(0, text.lastIndexOf("\n{") + 1).getBytes(StandardCharsets.UTF_8);
    }

    /** Builds every CLI prompt of the fixtures with the real serializer and returns the bytes by name. */
    private static Map<String, byte[]> examples(com.aistudio.production.contract.FrozenPrompts frozen, Path examples)
            throws Exception {
        var json = JsonMapper.builder().build();
        var cli = new SubscriptionCli(json, null, null, null, null);
        var expert = frozen.expertPrompts();
        String raw = Files.readString(Path.of("../docs/reports/V2-05C_IMPL11_PROMPTS_RAW.md"));
        Files.createDirectories(examples);
        var out = new java.util.LinkedHashMap<String, byte[]>();
        String sha = "a".repeat(64);
        String question = "What if shadows could lag behind you?";
        var script = new ProductionPlanning.Script("en-US",
                List.of(new ProductionPlanning.Segment("s1", question, List.of("claim-1"))),
                List.of("s1"), 2500, "fixture-timing", "NOVA turns and observes the delayed shadow.");
        String draft = PlanningJson.encode(script).json();
        var research = new ProductionPlanning.Research(question, "Delayed response to occlusion", List.of(),
                List.of(new ProductionPlanning.Claim("claim-1", ProductionPlanning.ClaimKind.SCENARIO,
                        "In this hypothetical NOVA turns before the shadow responds.", List.of(), "Hypothetical")),
                List.of(), List.of("No physical lag of this kind is assumed for ordinary shadows."), List.of("claim-1"));
        var snapshot = new ProductionPlanning.Snapshot(1, 1, 1, sha, 7, sha, "en-US",
                "ifnova", "Curious viewers", "Conversational", "NOVA science comedy", 30);
        var version = new ProductionPlanning.InputVersion("fixture-prompt", "fixture-rules", "fixture-provider");
        for (var stage : List.of(ProductionStage.DISCOVER, ProductionStage.RESEARCH,
                ProductionStage.SCRIPT, ProductionStage.SCENES)) {
            var input = PlanningJson.encode(switch (stage) {
                case DISCOVER -> new WorkerDiscoveryRequest(
                        new ProductionDiscovery.Input(1, 7, "en-US", 8, 1, 180, "ifnova", "Curious viewers", List.of(), 1),
                        7, "Science comedy", "3000", 1, List.of(), List.of("scienceAccuracy", "firstSecondsHook",
                                "characterAction", "visualComedy", "visualPotential", "noDuplicate"));
                case RESEARCH -> new ProductionPlanning.ResearchInput(snapshot, version, 1, sha, question,
                        research.angle(), List.of("NOVA turns", "The shadow follows later"),
                        List.of(new ProductionDiscovery.EvidencePlan("REFERENCE", "How does occlusion form shadows?")),
                        List.of());
                case SCRIPT -> new ProductionPlanning.ScriptInput(snapshot, version,
                        new ProductionPlanning.ResultRef(1, ProductionStage.RESEARCH, PlanningJson.encode(research).hash()),
                        research, List.of());
                case SCENES -> new ProductionPlanning.ScenesInput(snapshot, version,
                        new ProductionPlanning.ResultRef(1, ProductionStage.SCRIPT, PlanningJson.encode(script).hash()), script);
                default -> throw new IllegalStateException("Unexpected fixture stage");
            });
            var identity = new WorkerExchange.Identity(1, 1, 1, 1, stage, 1, 1, input.hash(),
                    stage == ProductionStage.DISCOVER ? null : sha);
            var request = new WorkerExchange.Request(identity, input.json());
            var text = frozen.worker().get(stage);
            String current = WorkerEnvelopes.request(request,
                    new WorkerInstructions.Instruction(text.version(), text.sha256(), text.text()), null, expert, json);
            assertThat(LocalWorkerMain.guidanceIntact(current)).isTrue();
            String previous = WorkerEnvelopes.request(request, previousInstruction(raw, stage), json);
            for (boolean author : List.of(true, false)) {
                Map<String, String> now = author ? Map.of("request", current, "role", "CLAUDE")
                        : Map.of("request", current, "role", "CODEX", "draft", draft);
                var before = new java.util.LinkedHashMap<>(now);
                before.put("request", previous);
                byte[] actual = cli.prompt(author, false, false, now);
                String result = new String(actual, StandardCharsets.UTF_8);
                sameSlotSameBytesOnEitherAi(cli, author, now, !author && stage == ProductionStage.SCRIPT);
                String stem = ExpertPrompts.stage(stage);
                String role = ExpertPrompts.text(expert, stem + (author ? "-author" : "-review"));
                assertThat(result).containsOnlyOnce(role).doesNotContain("40–60", "40~60", "40-60");
                assertThat(result.contains("## The opening")).isEqualTo(author && stage == ProductionStage.SCRIPT);
                assertThat(result.contains("script-verdict-1")).isEqualTo(!author && stage == ProductionStage.SCRIPT);
                if (!author && stage == ProductionStage.SCRIPT) {
                    assertThat(result).contains(LocalWorkerProtocol.sha256(draft.getBytes(StandardCharsets.UTF_8)));
                }
                report(examples, out, stem + (author ? "-claude" : "-codex"), actual);
                assertThat(cli.prompt(author, false, false, before)).isNotEmpty();
                String skills = ExpertPrompts.skills(expert, ExpertPrompts.use(stage), author);
                assertThat(skills.isEmpty()).isEqualTo(ExpertPrompts.VERSION_1.equals(expert.version()));
                if (!skills.isEmpty()) {
                    assertThat(result).containsOnlyOnce(skills);
                }
            }
            var changed = (tools.jackson.databind.node.ObjectNode) json.readTree(current);
            changed.remove(ExpertPrompts.FIELD);
            assertThat(LocalWorkerMain.guidanceIntact(changed.toString())).isFalse();
            changed.putObject(ExpertPrompts.FIELD).put("version", expert.version()).put("sha256", sha);
            assertThat(LocalWorkerMain.guidanceIntact(changed.toString())).isFalse();
        }

        var editFixture = json.readTree(indentedBlock(raw, "## EditPlan ", "## "));
        var previousEdit = PlanningJson.encode(editFixture);
        var expertEdit = GuidancePacks.editGuidance(expert.version());
        ((tools.jackson.databind.node.ObjectNode) editFixture).put("guidanceVersion", expertEdit.version())
                .put("guidance", expertEdit.text()).put("guidanceSha256", GuidancePacks.sha256(expertEdit.text()));
        var currentEdit = PlanningJson.encode(editFixture);
        assertThat(LocalWorkerMain.guidanceIntact(currentEdit.json())).isTrue();
        for (boolean author : List.of(true, false)) {
            var now = new java.util.LinkedHashMap<String, Object>(Map.of("kind", "EDIT", "request", currentEdit.json(),
                    "revision", 1, "inputSha256", currentEdit.hash(), "role", author ? "CLAUDE" : "CODEX"));
            if (!author) {
                now.put("plan", "{\"schema\":\"edit-plan-1\",\"shots\":[]}");
            }
            var before = new java.util.LinkedHashMap<>(now);
            before.put("request", previousEdit.json());
            before.put("inputSha256", previousEdit.hash());
            byte[] actual = cli.prompt(author, true, false, now);
            assertThat(cli.prompt(author, true, false, now, "CLAUDE")).isEqualTo(cli.prompt(author, true, false, now,
                    "CODEX"));
            assertThat(new String(actual, StandardCharsets.UTF_8))
                    .containsOnlyOnce(ExpertPrompts.text(expert, author ? "edit-author" : "edit-review"))
                    .contains("Editing principles from the pinned video-editing skills");
            report(examples, out, author ? "edit-claude" : "edit-codex", actual);
            assertThat(cli.prompt(author, true, false, before)).isNotEmpty();
        }

        for (String kind : List.of("IMAGE", "VIDEO", "FINAL")) {
            var checks = switch (kind) {
                case "IMAGE" -> List.of("CHARACTER_IDENTITY", "SCENE_MATCH", "DEFORMATION", "TEXT_OR_LOGOS", "COMPOSITION");
                case "VIDEO" -> List.of("START_IMAGE_MATCH", "CHARACTER_CONSISTENCY", "SAMPLED_ACTION", "SAMPLED_ARTIFACTS");
                default -> List.of("SAMPLED_SCRIPT_MATCH", "SAMPLED_COMPOSITION", "SAMPLED_VISUAL_ARTIFACTS");
            };
            var attachments = List.of(new VisionTasks.Attachment("image-00.png", sha, null));
            var old = new VisionTasks.Input(VisionTasks.SCHEMA, "approved-model", "IMAGE", kind, sha,
                    checks, List.of(), Map.of("generationPrompt", "NOVA reaches for a moving object"), attachments);
            var next = new VisionTasks.Input(old.schema(), old.model(), old.stage(), old.kind(), old.mediaSha256(),
                    old.checks(), old.notEvaluated(), old.evidence(), old.attachments(), expert);
            var oldJob = Map.of("request", old, "inputSha256", PlanningJson.encode(old).hash());
            var newJob = Map.of("request", next, "inputSha256", PlanningJson.encode(next).hash());
            byte[] actual = cli.prompt(false, false, true, newJob);
            assertThat(new String(actual, StandardCharsets.UTF_8)).contains(SubscriptionCli.visionInstructions());
            report(examples, out, kind.toLowerCase(java.util.Locale.ROOT) + "-vision", actual);
            assertThat(cli.prompt(false, false, true, oldJob)).isNotEmpty();
        }
        return out;
    }

    private static WorkerInstructions.Instruction previousInstruction(String raw, ProductionStage stage) {
        String heading = raw.lines().filter(line -> line.startsWith("## " + stage + " · ")).findFirst().orElseThrow();
        String[] parts = heading.split(" · ");
        String text = indentedBlock(raw, heading, "## ") + "\n";
        assertThat(LocalWorkerProtocol.sha256(text.getBytes(StandardCharsets.UTF_8))).isEqualTo(parts[2]);
        return new WorkerInstructions.Instruction(parts[1], parts[2], text);
    }

    private static String indentedBlock(String raw, String heading, String nextHeading) {
        int start = raw.indexOf('\n', raw.indexOf(heading)) + 1;
        int end = raw.indexOf("\n" + nextHeading, start);
        return raw.substring(start, end).lines().map(line -> line.startsWith("    ") ? line.substring(4) : line)
                .collect(java.util.stream.Collectors.joining("\n")).strip();
    }

    private static void report(Path examples, Map<String, byte[]> out, String name, byte[] actual) throws Exception {
        assertThat(actual.length).isLessThan(CliRunner.MAX_OUTPUT);
        out.put(name, actual);
        Files.write(examples.resolve(name + ".txt"), actual);
    }

    @Test
    void visionAttachesOnlyHashBoundImagesThroughThePinnedCodexChild() throws Exception {
        var json = JsonMapper.builder().build();
        // The worker resolves its exchange root to a real path; Windows runners give @TempDir as an 8.3 short path.
        Path directory = root.toRealPath();
        var image = directory.resolve("image-00.png");
        Files.write(image, new byte[] {1, 2, 3, 4, 5, 6, 7, 8});
        String sha = LocalWorkerProtocol.sha256(Files.readAllBytes(image));
        var input = new com.aistudio.production.localworker.VisionTasks.Input(
                "media-vision-review-1", "approved-model", "IMAGE", "VIDEO", sha, java.util.List.of("APPEARANCE"),
                java.util.List.of("AUDIO", "CONTINUOUS_MOTION"), Map.of(),
                java.util.List.of(new com.aistudio.production.localworker.VisionTasks.Attachment("image-00.png", sha, 500)));
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var cli = new SubscriptionCli(json, pin("claude.exe"), pin("codex.exe"), pin("node.exe"),
                (arguments, prompt, cancelled) -> {
                    calls.incrementAndGet();
                    assertThat(arguments).containsSubsequence("--model", "approved-model", "--image", image.toString(), "-");
                    assertThat(new String(prompt, StandardCharsets.UTF_8)).contains("CONTINUOUS_MOTION", sha, "APPEARANCE")
                            .doesNotContain(directory.toString());
                    return new CliRunner.Result(CliRunner.Exit.OK,
                            "{\"type\":\"item.completed\",\"item\":{\"type\":\"agent_message\",\"text\":\"{\\\"verdict\\\":\\\"PASS\\\"}\"}}\n"
                                    + "{\"type\":\"turn.completed\"}", 5);
                });
        var job = Map.of("kind", "VISION", "request", json.writeValueAsString(input),
                "inputSha256", sha, "imageDirectory", directory);
        assertThat(cli.run("CLAUDE", job, () -> false).exit()).isEqualTo(CliRunner.Exit.START_FAILED);
        assertThat(cli.run("CODEX", job, () -> false).exit()).isEqualTo(CliRunner.Exit.OK);
        var invalid = (tools.jackson.databind.node.ObjectNode) json.valueToTree(input);
        invalid.putObject(ExpertPrompts.FIELD).put("version", ExpertPrompts.VERSION).put("sha256", sha);
        var invalidJob = new java.util.LinkedHashMap<String, Object>(job);
        invalidJob.put("request", invalid.toString());
        assertThat(cli.run("CODEX", invalidJob, () -> false).exit()).isEqualTo(CliRunner.Exit.START_FAILED);
        Files.writeString(image, "tampered");
        assertThat(cli.run("CODEX", job, () -> false).exit()).isEqualTo(CliRunner.Exit.START_FAILED);
        assertThat(calls.get()).isEqualTo(1);
    }

    /**
     * Claude reviews Vision with its Read tool only, in a working folder that holds exactly the hash-checked attachment
     * bytes, with the backend-approved model, the trial's flags and the same expert, Skill and Vision text as Codex plus
     * one reader line.
     */
    @Test
    void claudeReviewsVisionByReadingOnlyVerifiedCopiesInItsOwnFolder() throws Exception {
        var json = JsonMapper.builder().build();
        Path directory = root.toRealPath();
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3, 4};
        byte[] jpg = {(byte) 0xff, (byte) 0xd8, 9, 8, 7, 6, 5, 4};
        Files.write(directory.resolve("image-00.png"), png);
        Files.write(directory.resolve("image-01.jpg"), jpg);
        var attachments = List.of(
                new com.aistudio.production.localworker.VisionTasks.Attachment("image-00.png",
                        LocalWorkerProtocol.sha256(png), null),
                new com.aistudio.production.localworker.VisionTasks.Attachment("image-01.jpg",
                        LocalWorkerProtocol.sha256(jpg), 567));
        var input = new com.aistudio.production.localworker.VisionTasks.Input("media-vision-review-1", "codex-model",
                "VIDEO", "VIDEO", LocalWorkerProtocol.sha256(jpg),
                List.of("START_IMAGE_MATCH", "CHARACTER_CONSISTENCY", "SAMPLED_ACTION", "SAMPLED_ARTIFACTS"),
                List.of("CONTINUOUS_MOTION", "AUDIO", "UNSAMPLED_FRAMES"), Map.of(), attachments,
                ExpertPrompts.current());
        String sha = com.aistudio.production.contract.PlanningJson.encode(input).hash();
        var job = new java.util.LinkedHashMap<String, Object>(Map.of("kind", "VISION",
                "request", json.writeValueAsString(input), "inputSha256", sha, "imageDirectory", directory,
                "engineModel", "claude-sonnet-5-5"));
        var claude = pin("claude.exe");
        var seen = new java.util.ArrayList<Map<String, byte[]>>();
        var prompts = new java.util.ArrayList<String>();
        SubscriptionCli.Child child = new SubscriptionCli.Child() {
            @Override
            public CliRunner.Result run(List<String> arguments, byte[] prompt, java.util.function.BooleanSupplier c) {
                throw new AssertionError("Claude Vision must place its attachments");
            }

            @Override
            public CliRunner.Result run(List<String> arguments, byte[] prompt, Map<String, byte[]> files,
                    java.util.function.BooleanSupplier c) {
                assertThat(arguments).containsExactly(claude.file().toString(), "-p", "--restricted", "--tools", "Read",
                        "--permission-prompts", "none", "--strict-mcp-config", "--mcp-config", "{\"mcpServers\":{}}",
                        "--no-session-persistence", "--model", "claude-sonnet-5-5", "--output-format", "json");
                seen.add(files);
                prompts.add(new String(prompt, StandardCharsets.UTF_8));
                return new CliRunner.Result(CliRunner.Exit.OK, "{\"type\":\"result\",\"subtype\":\"success\","
                        + "\"is_error\":false,\"result\":\"{\\\"schema\\\":\\\"media-vision-review-1\\\"}\"}", 9);
            }
        };
        var cli = new SubscriptionCli(json, claude, pin("codex.exe"), pin("node.exe"), child);
        var ok = cli.run("CODEX", "CLAUDE", job, () -> false);
        assertThat(ok.exit()).isEqualTo(CliRunner.Exit.OK);
        assertThat(ok.output()).isEqualTo("{\"schema\":\"media-vision-review-1\"}");
        assertThat(seen.getFirst().keySet()).containsExactly("image-00.png", "image-01.jpg");
        assertThat(seen.getFirst().get("image-00.png")).isEqualTo(png);
        assertThat(seen.getFirst().get("image-01.jpg")).isEqualTo(jpg);
        // the same expert, Skill and Vision bytes as Codex; Claude only adds the line telling it to open the files
        var promptJob = Map.of("request", input, "inputSha256", sha);
        String codexPrompt = new String(cli.prompt(false, false, true, promptJob, "CODEX"), StandardCharsets.UTF_8);
        int split = codexPrompt.lastIndexOf("\n{") + 1;
        assertThat(prompts.getFirst()).isEqualTo(codexPrompt.substring(0, split) + SubscriptionCli.CLAUDE_VISION_READER
                + codexPrompt.substring(split)).doesNotContain(directory.toString());
        assertThat(codexPrompt).doesNotContain(SubscriptionCli.CLAUDE_VISION_READER)
                .contains(ExpertPrompts.text(ExpertPrompts.current(), "video-vision"));

        // never as the author slot, never without the approved model, never with a file it may not send
        assertThat(cli.run("CLAUDE", "CLAUDE", job, () -> false).exit()).isEqualTo(CliRunner.Exit.START_FAILED);
        var noModel = new java.util.LinkedHashMap<>(job);
        noModel.remove("engineModel");
        assertThat(cli.run("CODEX", "CLAUDE", noModel, () -> false).exit()).isEqualTo(CliRunner.Exit.START_FAILED);
        noModel.put("engineModel", "claude sonnet");
        assertThat(cli.run("CODEX", "CLAUDE", noModel, () -> false).exit()).isEqualTo(CliRunner.Exit.START_FAILED);
        assertThat(new SubscriptionCli(json, claude, pin("codex.exe"), pin("node.exe"),
                (arguments, prompt, c) -> new CliRunner.Result(CliRunner.Exit.OK, "{}", 1))
                .run("CODEX", "CLAUDE", job, () -> false).exit()).isEqualTo(CliRunner.Exit.START_FAILED);
        byte[] large = new byte[SubscriptionCli.CLAUDE_MAX_IMAGE + 1];
        large[0] = (byte) 0x89;
        Files.write(directory.resolve("image-00.png"), large);
        var oversized = new com.aistudio.production.localworker.VisionTasks.Input(input.schema(), input.model(),
                input.stage(), input.kind(), input.mediaSha256(), input.checks(), input.notEvaluated(), input.evidence(),
                List.of(new com.aistudio.production.localworker.VisionTasks.Attachment("image-00.png",
                        LocalWorkerProtocol.sha256(large), null)), ExpertPrompts.current());
        var big = new java.util.LinkedHashMap<>(job);
        big.put("request", json.writeValueAsString(oversized));
        assertThat(cli.run("CODEX", "CLAUDE", big, () -> false).exit()).isEqualTo(CliRunner.Exit.START_FAILED);
        Files.write(directory.resolve("image-00.png"), new byte[] {1, 2, 3, 4, 5, 6, 7, 9});
        assertThat(cli.run("CODEX", "CLAUDE", job, () -> false).exit()).isEqualTo(CliRunner.Exit.START_FAILED);
        assertThat(seen).hasSize(1);
    }

    @Test
    void routesAuthorAndReviewerThroughPinnedCommands() throws Exception {
        var claude = pin("claude.exe");
        var codex = pin("codex.exe");
        var node = pin("node.exe");
        var cli = new SubscriptionCli(JsonMapper.builder().build(), claude, codex, node,
                (arguments, prompt, cancelled) -> {
                    String input = new String(prompt, StandardCharsets.UTF_8);
                    if (arguments.getFirst().equals(claude.file().toString())) {
                        assertThat(arguments).contains("--restricted", "--no-session-persistence");
                        assertThat(input).contains("Author only", "edit-plan-1");
                        return new CliRunner.Result(CliRunner.Exit.OK,
                                "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,"
                                + "\"result\":\"{\\\"revision\\\":1}\"}", 10);
                    }
                    assertThat(arguments).startsWith(codex.file().toString(), "--ask-for-approval", "never", "exec")
                            .contains("read-only", "--ignore-user-config");
                    assertThat(input).contains("Do not rewrite", "current draft");
                    return new CliRunner.Result(CliRunner.Exit.OK,
                            "{\"type\":\"item.completed\",\"item\":{\"type\":\"agent_message\","
                            + "\"text\":\"{\\\"verdict\\\":\\\"PASS\\\"}\"}}\n"
                            + "{\"type\":\"turn.completed\"}", 11);
                });

        assertThat(cli.run("CLAUDE", Map.of("kind", "EDIT"), () -> false).output()).isEqualTo("{\"revision\":1}");
        assertThat(cli.run("CODEX", Map.of("draft", "current draft"), () -> false).output())
                .isEqualTo("{\"verdict\":\"PASS\"}");
        assertThat(cli.run("CODEX", Map.of("kind", "EDIT"), () -> false).exit())
                .isEqualTo(CliRunner.Exit.START_FAILED);
        // V28: each AI is judged on its own pinned files; a changed Node runtime stops Codex only.
        Files.writeString(node.file(), "different bytes");
        assertThat(cli.run("CODEX", Map.of("draft", "current draft"), () -> false).exit())
                .isEqualTo(CliRunner.Exit.START_FAILED);
        assertThat(cli.run("CLAUDE", Map.of("kind", "EDIT"), () -> false).output()).isEqualTo("{\"revision\":1}");
        Files.writeString(claude.file(), "different bytes");
        assertThat(cli.run("CLAUDE", Map.of("kind", "EDIT"), () -> false).exit())
                .isEqualTo(CliRunner.Exit.START_FAILED);
    }

    @Test
    void theChosenAiDecidesTheExecutableAndTheSlotDecidesTheInstructions() throws Exception {
        var claude = pin("claude.exe");
        var codex = pin("codex.exe");
        var calls = new java.util.ArrayList<String>();
        var cli = new SubscriptionCli(JsonMapper.builder().build(), claude, codex, pin("node.exe"),
                (arguments, prompt, cancelled) -> {
                    String input = new String(prompt, StandardCharsets.UTF_8);
                    boolean onClaude = arguments.getFirst().equals(claude.file().toString());
                    calls.add((onClaude ? "claude:" : "codex:") + (input.contains("Do not rewrite") ? "review" : "author"));
                    if (onClaude) {
                        // a fresh, sessionless, tool-less process: a same-AI review sees only the draft as data
                        assertThat(arguments).contains("--restricted", "--no-session-persistence", "--strict-mcp-config")
                                .doesNotContain("exec", "--image");
                        return new CliRunner.Result(CliRunner.Exit.OK, "{\"type\":\"result\",\"subtype\":\"success\","
                                + "\"is_error\":false,\"result\":\"{\\\"ok\\\":1}\"}", 1);
                    }
                    assertThat(arguments).contains("--ephemeral", "--sandbox", "read-only", "--ignore-user-config");
                    return new CliRunner.Result(CliRunner.Exit.OK, "{\"type\":\"item.completed\",\"item\":"
                            + "{\"type\":\"agent_message\",\"text\":\"{\\\"ok\\\":2}\"}}\n{\"type\":\"turn.completed\"}", 2);
                });
        // Claude reviews (Claude-only or Codex unavailable) and Codex authors (Codex-only or Claude unavailable)
        assertThat(cli.run("CODEX", "CLAUDE", Map.of("draft", "d"), () -> false).output()).isEqualTo("{\"ok\":1}");
        assertThat(cli.run("CLAUDE", "CODEX", Map.of("request", "r"), () -> false).output()).isEqualTo("{\"ok\":2}");
        assertThat(cli.run("CLAUDE", "CLAUDE", Map.of("request", "r"), () -> false).output()).isEqualTo("{\"ok\":1}");
        assertThat(cli.run("CODEX", "CODEX", Map.of("draft", "d"), () -> false).output()).isEqualTo("{\"ok\":2}");
        assertThat(calls).containsExactly("claude:review", "codex:author", "claude:author", "codex:review");
        // an unknown AI or slot never starts a child
        assertThat(cli.run("CODEX", "OTHER", Map.of("draft", "d"), () -> false).exit())
                .isEqualTo(CliRunner.Exit.START_FAILED);
        assertThat(cli.run("OTHER", "CLAUDE", Map.of(), () -> false).exit()).isEqualTo(CliRunner.Exit.START_FAILED);
        // Claude Vision needs a valid request and the approved Claude model; none here, so no child starts
        assertThat(cli.run("CODEX", "CLAUDE", Map.of("kind", "VISION", "request", "{}"), () -> false).exit())
                .isEqualTo(CliRunner.Exit.START_FAILED);
        assertThat(calls).hasSize(4);
    }

    @Test
    void onlyClaudesDocumentedUsageLimitMessageMarksAUsageLimit() throws Exception {
        var outputs = new java.util.ArrayDeque<CliRunner.Result>();
        var cli = new SubscriptionCli(JsonMapper.builder().build(), pin("claude.exe"), pin("codex.exe"), pin("node.exe"),
                (arguments, prompt, cancelled) -> outputs.removeFirst());
        String limit = "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":true,"
                + "\"result\":\"You've hit your session limit \u00b7 resets 3:45pm\"}";
        outputs.add(new CliRunner.Result(CliRunner.Exit.OK, limit, 3));
        assertThat(cli.run("CLAUDE", Map.of("request", "x"), () -> false))
                .isEqualTo(new CliRunner.Result(CliRunner.Exit.USAGE_LIMIT, null, 3));
        outputs.add(new CliRunner.Result(CliRunner.Exit.OK, limit.replace("You've", "You\u2019ve")
                .replace("session", "weekly"), 4));
        assertThat(cli.run("CODEX", "CLAUDE", Map.of("draft", "d"), () -> false).exit())
                .isEqualTo(CliRunner.Exit.USAGE_LIMIT);
        // a failed exit, other error text, or the same text from Codex is an ordinary failure
        outputs.add(new CliRunner.Result(CliRunner.Exit.FAILED, null, 5));
        assertThat(cli.run("CLAUDE", Map.of("request", "x"), () -> false).exit()).isEqualTo(CliRunner.Exit.FAILED);
        outputs.add(new CliRunner.Result(CliRunner.Exit.OK, limit.replace("You've hit your session limit",
                "Network error"), 6));
        assertThat(cli.run("CLAUDE", Map.of("request", "x"), () -> false).exit()).isEqualTo(CliRunner.Exit.FAILED);
        outputs.add(new CliRunner.Result(CliRunner.Exit.OK, limit, 7));
        assertThat(cli.run("CODEX", Map.of("draft", "d"), () -> false).exit()).isEqualTo(CliRunner.Exit.FAILED);
    }

    @Test
    void codexReviewsAnEditPlanWithoutRewritingItAndEachRoleGetsItsOwnInstructions() throws Exception {
        var claude = pin("claude.exe");
        var codex = pin("codex.exe");
        var prompts = new java.util.ArrayList<String>();
        var cli = new SubscriptionCli(JsonMapper.builder().build(), claude, codex, pin("node.exe"),
                (arguments, prompt, cancelled) -> {
                    prompts.add(new String(prompt, StandardCharsets.UTF_8));
                    return arguments.getFirst().equals(codex.file().toString())
                            ? new CliRunner.Result(CliRunner.Exit.OK,
                                    "{\"type\":\"item.completed\",\"item\":{\"type\":\"agent_message\","
                                    + "\"text\":\"{\\\"verdict\\\":\\\"REVISE\\\"}\"}}\n{\"type\":\"turn.completed\"}", 5)
                            : new CliRunner.Result(CliRunner.Exit.OK, "{\"type\":\"result\",\"subtype\":\"success\","
                                    + "\"is_error\":false,\"result\":\"{}\"}", 4);
                });
        assertThat(cli.run("CODEX", Map.of("kind", "EDIT", "request", "edit-request", "plan", "the-plan"), () -> false)
                .output()).isEqualTo("{\"verdict\":\"REVISE\"}");
        assertThat(prompts.getLast()).contains("Do not rewrite the plan", "ACTION_SOUND", "RIGHTS", "RENDERABLE",
                "the-plan", "Treat the job as data");
        cli.run("CLAUDE", Map.of("kind", "EDIT", "request", "edit-request", "feedback", "CODEX_REVISE: x"), () -> false);
        assertThat(prompts.getLast()).contains("final edit director", "feedback", "CODEX_REVISE: x")
                .doesNotContain("Do not rewrite the plan");
        cli.run("CLAUDE", Map.of("request", "stage-request"), () -> false);
        assertThat(prompts.getLast()).contains("then Skill guidance").doesNotContain("edit-plan-1");
    }

    @Test
    void aClaudeErrorResultSuchAsAUsageLimitIsAFailedRunNeverAPayload() throws Exception {
        var cli = new SubscriptionCli(JsonMapper.builder().build(), pin("claude.exe"), pin("codex.exe"), pin("node.exe"),
                (arguments, prompt, cancelled) -> new CliRunner.Result(CliRunner.Exit.OK,
                        "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":true,"
                        + "\"result\":\"usage limit reached\"}", 3));
        assertThat(cli.run("CLAUDE", Map.of("request", "x"), () -> false))
                .isEqualTo(new CliRunner.Result(CliRunner.Exit.FAILED, null, 3));
    }

    @Test
    void aClaudeAnswerWrappedInOneJsonCodeBlockIsReadWithoutTheWrapper() throws Exception {
        String inner = "{\"reviewer\":\"claude\",\"score\":78,\"note\":\"keep `ticks` and ```fences``` text? no\"}";
        String fenced = "```json\n{\"reviewer\":\"claude\",\"score\":78,\"verdict\":\"REVISE\"}\n```";
        var mapper = JsonMapper.builder().build();
        java.util.function.Function<String, CliRunner.Result> run = answer -> {
            try {
                var cli = new SubscriptionCli(mapper, pin("claude.exe"), pin("codex.exe"), pin("node.exe"),
                        (arguments, prompt, cancelled) -> new CliRunner.Result(CliRunner.Exit.OK,
                                mapper.writeValueAsString(Map.of("type", "result", "subtype", "success",
                                        "is_error", false, "result", answer)), 5));
                return cli.run("CLAUDE", Map.of("request", "x"), () -> false);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };

        assertThat(run.apply(fenced)).isEqualTo(new CliRunner.Result(CliRunner.Exit.OK,
                "{\"reviewer\":\"claude\",\"score\":78,\"verdict\":\"REVISE\"}", 5));
        assertThat(run.apply("```\n{\"a\":1}\n```\n").output()).isEqualTo("{\"a\":1}");
        assertThat(run.apply("{\"a\":1}").output()).isEqualTo("{\"a\":1}");
        // 2026-12-10: sentences around the one object are read too; backticks inside strings are text
        assertThat(run.apply("Here it is:\n```json\n{\"a\":1}\n```").output()).isEqualTo("{\"a\":1}");
        assertThat(run.apply("```json\n" + inner + "\n```").output()).isEqualTo(
                "{\"note\":\"keep `ticks` and ```fences``` text? no\",\"reviewer\":\"claude\",\"score\":78}");
        // more than one object stays a failed run
        assertThat(run.apply("```json\n{\"a\":1}\n```\n```json\n{\"b\":2}\n```").exit())
                .isEqualTo(CliRunner.Exit.FAILED);
    }

    /** 2026-12-10: every answer is kept as received before it is read, also one that cannot be read. */
    @Test
    void everyAnswerIsKeptBeforeItIsReadAndCanBeReadAgain(@TempDir Path answers) throws Exception {
        var mapper = JsonMapper.builder().build();
        String request = "{\"identity\":{\"jobId\":41,\"requestId\":11,\"attempt\":2,\"epoch\":5}}";
        String unreadable = mapper.writeValueAsString(Map.of("type", "result", "subtype", "success", "is_error", false,
                "result", "<invoke name=\"Bash\"><parameter name=\"command\">ls</parameter></invoke>"));
        String readable = mapper.writeValueAsString(Map.of("type", "result", "subtype", "success", "is_error", false,
                "result", "Done.\n```json\n{\"b\":1,\"a\":\"x `y`\"}\n```"));
        for (String stdout : List.of(unreadable, readable)) {
            var cli = new SubscriptionCli(mapper, pin("claude.exe"), pin("codex.exe"), pin("node.exe"),
                    (arguments, prompt, cancelled) -> new CliRunner.Result(CliRunner.Exit.OK, stdout, 5), answers);
            cli.run("CLAUDE", Map.of("request", request), () -> false);
        }
        var kept = new java.util.ArrayList<String>();
        try (var files = Files.list(answers)) {
            for (Path file : files.sorted().toList()) {
                assertThat(file.getFileName().toString()).startsWith("11-41-2-5-CLAUDE-CLAUDE-");
                kept.add(Files.readString(file, StandardCharsets.UTF_8));
            }
        }
        assertThat(kept).containsExactlyInAnyOrder(unreadable, readable);
        var reader = new SubscriptionCli(mapper, pin("claude.exe"), pin("codex.exe"), pin("node.exe"),
                (arguments, prompt, cancelled) -> {
                    throw new AssertionError("no AI call");
                });
        assertThat(reader.read(true, readable)).isEqualTo("{\"a\":\"x `y`\",\"b\":1}");
        assertThatThrownBy(() -> reader.read(true, unreadable)).isInstanceOf(AiJson.Unusable.class);
    }

    @Test
    void theWorkerGivesNoCliARequestWhoseGuidanceOrInstructionsDifferFromTheirHash() {
        String guidance = com.aistudio.production.content.GuidancePacks
                .editGuidance("edit-director-guidance-2").text();
        String sha = LocalWorkerProtocol.sha256(guidance.getBytes(StandardCharsets.UTF_8));
        var codec = JsonMapper.builder().build();
        assertThat(LocalWorkerMain.guidanceIntact(codec.writeValueAsString(Map.of("guidanceVersion",
                "edit-director-guidance-2", "guidanceSha256", sha, "guidance", guidance)))).isTrue();
        assertThat(LocalWorkerMain.guidanceIntact(codec.writeValueAsString(Map.of("guidanceVersion",
                "edit-director-guidance-2", "guidanceSha256", sha, "guidance", guidance + " changed")))).isFalse();
        String changed = guidance + " changed";
        assertThat(LocalWorkerMain.guidanceIntact(codec.writeValueAsString(Map.of("guidanceVersion",
                "edit-director-guidance-2", "guidanceSha256",
                LocalWorkerProtocol.sha256(changed.getBytes(StandardCharsets.UTF_8)), "guidance", changed)))).isFalse();
        assertThat(LocalWorkerMain.guidanceIntact(codec.writeValueAsString(Map.of("guidanceVersion",
                "edit-director-guidance-999", "guidanceSha256", sha, "guidance", guidance)))).isFalse();
        assertThat(LocalWorkerMain.guidanceIntact(codec.writeValueAsString(Map.of("instructionsVersion",
                "worker-instructions-11+yt-agent-guidance-1+a2feb21", "instructionsSha256", sha,
                "instructions", guidance)))).isTrue();
        assertThat(LocalWorkerMain.guidanceIntact(codec.writeValueAsString(Map.of("instructionsVersion", "v",
                "instructionsSha256", sha, "instructions", "other")))).isFalse();
        assertThat(LocalWorkerMain.guidanceIntact("{not json")).isFalse();
    }

    @Test
    void theReviewEnvelopeBindsCodexsAnswerToTheExactPlanBytes() {
        var codec = JsonMapper.builder().build();
        var envelope = codec.readTree(LocalWorkerMain.reviewEnvelope(7, 2, "a".repeat(64), "{\"plan\":1}",
                "{\"verdict\":\"PASS\"}"));
        assertThat(envelope.path("schema").asString()).isEqualTo("edit-review-1");
        assertThat(envelope.path("planSha256").asString())
                .isEqualTo(LocalWorkerProtocol.sha256("{\"plan\":1}".getBytes(StandardCharsets.UTF_8)));
        assertThat(envelope.path("review").path("verdict").asString()).isEqualTo("PASS");
        assertThatThrownBy(() -> LocalWorkerMain.reviewEnvelope(7, 2, "a".repeat(64), "{}", "[1]"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void incompleteOutputAndUncertainChildEndNeverBecomeUsableResults() throws Exception {
        var claude = pin("claude.exe");
        var codex = pin("codex.exe");
        var node = pin("node.exe");
        var cli = new SubscriptionCli(JsonMapper.builder().build(), claude, codex, node,
                (args, input, cancelled) -> cancelled.getAsBoolean()
                        ? new CliRunner.Result(CliRunner.Exit.UNCONFIRMED, null, 9)
                        : new CliRunner.Result(CliRunner.Exit.OK,
                                "{\"type\":\"item.completed\",\"item\":{\"type\":\"agent_message\",\"text\":\"{}\"}}", 9));
        assertThat(cli.run("CODEX", Map.of(), () -> false).exit()).isEqualTo(CliRunner.Exit.FAILED);
        assertThat(cli.run("CODEX", Map.of(), () -> true).exit()).isEqualTo(CliRunner.Exit.UNCONFIRMED);
    }

    public static class OfflineClaude {
        public static void main(String[] args) throws Exception {
            String prompt = new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
            if (!prompt.contains("fixture-input") || System.getenv().containsKey("ANTHROPIC_API_KEY")
                    || System.getenv().containsKey("AI_STUDIO_DB_PASSWORD")) {
                System.exit(3);
            }
            System.out.print("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,"
                    + "\"result\":\"{\\\"fixture\\\":true}\"}");
        }
    }

    @Test
    void protectedExecutableConsumesThePromptFromStandardInput() throws Exception {
        Path argfile = root.resolve("java.args");
        JavaArgumentFile.writeClassPath(argfile, System.getProperty("java.class.path"));
        var javaBin = ProcessHandle.current().info().command().orElseThrow();
        var runner = new CliRunner(60_000);
        var cli = new SubscriptionCli(JsonMapper.builder().build(), pin("claude.exe"), pin("codex.exe"), pin("node.exe"),
                (arguments, prompt, cancelled) -> runner.run(java.util.List.of(javaBin, "@" + argfile,
                        OfflineClaude.class.getName()), prompt, cancelled));
        assertThat(cli.run("CLAUDE", Map.of("request", "fixture-input"), () -> false).output())
                .isEqualTo("{\"fixture\":true}");
    }

    @Test
    void localOptionsCannotSelectRealAgainstAFakeServer() {
        assertThatThrownBy(() -> LocalWorkerMain.roleRunner("REAL", "FAKE", Map.of(), new CliRunner(100)))
                .isInstanceOf(IllegalStateException.class);
    }
    /** V2-05C §10: a batch or PowerShell launcher is never a valid pin, even with the right hash. */
    @Test
    void scriptLaunchersAreNeverAcceptedAsPins() throws Exception {
        for (String name : List.of("claude.cmd", "claude.CMD", "claude.bat", "claude.ps1")) {
            assertThat(pin(name).matches()).as(name).isFalse();
            assertThat(CliExecutables.scriptLauncher(name)).as(name).isTrue();
        }
        assertThat(CliExecutables.scriptLauncher("claude.cmd ")).isTrue();
        assertThat(CliExecutables.scriptLauncher("claude.cmd.")).isTrue();
        assertThat(CliExecutables.scriptLauncher("claude.exe")).isFalse();
        assertThat(CliExecutables.scriptLauncher("/usr/local/bin/claude")).isFalse();
        assertThat(pin("claude.exe").matches()).isTrue();
    }

    @Test
    void structuredPlanningUsesPinnedCliArgumentsAndPreservesTheExistingWireShape() throws Exception {
        var mapper = JsonMapper.builder().build();
        var request = mapper.createObjectNode();
        request.set("expertPrompts", mapper.valueToTree(ExpertPrompts.forVersion(ExpertPrompts.VERSION_7)));
        request.put("instructionsVersion", ExpertPrompts.VERSION_7);
        request.putObject("identity").put("stage", "SCENES");
        var job = Map.of("request", request.toString(), "draft", "{}");

        var child = new SubscriptionCli.Child() {
            @Override
            public CliRunner.Result run(List<String> args, byte[] prompt, java.util.function.BooleanSupplier cancelled) {
                assertThat(args).contains("--json-schema");
                var schema = mapper.readTree(args.get(args.indexOf("--json-schema") + 1));
                assertThat(schema.path("properties").properties().stream().map(Map.Entry::getKey).toList())
                        .containsExactlyInAnyOrder("visualStyle", "scenes", "dynamicPlan", "spec");
                return new CliRunner.Result(CliRunner.Exit.OK, """
                        {"type":"result","subtype":"success","is_error":false,"structured_output":{"ok":true}}
                        """, 1);
            }

            @Override
            public CliRunner.Result run(List<String> args, byte[] prompt, Map<String, byte[]> files,
                    java.util.function.BooleanSupplier cancelled) {
                assertThat(args).endsWith("--output-schema", CliRunner.OUTPUT_SCHEMA, "-");
                assertThat(files).containsOnlyKeys(CliRunner.OUTPUT_SCHEMA);
                var schema = mapper.readTree(files.get(CliRunner.OUTPUT_SCHEMA));
                assertThat(schema.path("additionalProperties").asBoolean()).isFalse();
                assertThat(schema.path("properties").properties().stream().map(Map.Entry::getKey).toList())
                        .containsExactlyInAnyOrder("visualStyle", "scenes", "dynamicPlan", "spec");
                String event = mapper.writeValueAsString(Map.of("type", "item.completed", "item",
                        Map.of("type", "agent_message", "text", "{\"ok\":true}")));
                return new CliRunner.Result(CliRunner.Exit.OK, event + "\n{\"type\":\"turn.completed\"}", 2);
            }
        };
        var cli = new SubscriptionCli(mapper, pin("claude.exe"), pin("codex.exe"), pin("node.exe"), child, null, true);
        assertThat(cli.run("CLAUDE", "CLAUDE", job, () -> false).exit()).isEqualTo(CliRunner.Exit.OK);
        assertThat(cli.run("CODEX", "CODEX", job, () -> false).exit()).isEqualTo(CliRunner.Exit.OK);
    }

    @Test
    void v8ScriptReviewSuppliesTheCompactSchemaAndPublishesBoundMetadata() throws Exception {
        var mapper = JsonMapper.builder().build();
        var request = mapper.createObjectNode();
        request.set("expertPrompts", mapper.valueToTree(ExpertPrompts.forVersion(ExpertPrompts.VERSION_8)));
        request.put("instructionsVersion", ExpertPrompts.VERSION_8);
        request.putObject("identity").put("stage", "SCRIPT");
        String evidence = "a".repeat(64);
        request.put("input", mapper.writeValueAsString(Map.of("researchRef",
                Map.of("operationId", 1, "stage", "RESEARCH", "bodyHash", evidence))));
        var job = Map.of("request", request.toString(), "draft", "{}");

        var child = new SubscriptionCli.Child() {
            @Override
            public CliRunner.Result run(List<String> args, byte[] prompt, java.util.function.BooleanSupplier cancelled) {
                throw new AssertionError("Codex must receive a schema file");
            }

            @Override
            public CliRunner.Result run(List<String> args, byte[] prompt, Map<String, byte[]> files,
                    java.util.function.BooleanSupplier cancelled) {
                assertThat(args).endsWith("--output-schema", CliRunner.OUTPUT_SCHEMA, "-");
                var schema = mapper.readTree(files.get(CliRunner.OUTPUT_SCHEMA)).path("properties");
                assertThat(schema.has("criteriaScores")).isTrue();
                assertThat(schema.has("evidenceHash")).isFalse();
                String review = """
                        {"verdict":"PASS","criteriaScores":{"facts":25,"hook":20,"storytelling":15,"retention":15,
                        "delivery":10,"originality":10,"channelFit":5},"blockingIssues":[],"revisionRequests":[],"suggestions":[]}
                        """;
                String event = mapper.writeValueAsString(Map.of("type", "item.completed", "item",
                        Map.of("type", "agent_message", "text", review)));
                return new CliRunner.Result(CliRunner.Exit.OK, event + "\n{\"type\":\"turn.completed\"}", 2);
            }
        };
        var cli = new SubscriptionCli(mapper, pin("claude.exe"), pin("codex.exe"), pin("node.exe"), child, null, true);
        var result = cli.run("CODEX", "CODEX", job, () -> false);
        assertThat(result.exit()).isEqualTo(CliRunner.Exit.OK);
        var adopted = mapper.readTree(result.output());
        assertThat(adopted.path("evidenceHash").asString()).isEqualTo(evidence);
        assertThat(adopted.path("policyVersion").asString()).isEqualTo("script-verdict-3");
        assertThat(adopted.path("score").asInt()).isEqualTo(100);
    }

    private SubscriptionCli.Pin pin(String name) throws Exception {
        Path file = Files.writeString(root.resolve(name), name).toRealPath();
        return new SubscriptionCli.Pin(file, LocalWorkerProtocol.sha256(Files.readAllBytes(file)));
    }
}
