package com.aistudio.production.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.aistudio.channel.ChannelMediaOptions;
import com.aistudio.production.content.ContentStrategies;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.media.product.RealItemInputs;

/** V2-05A: fixed IFNOVA strategy injection, freezing and compatibility of the Worker prompts. */
class ContentStrategyPromptTest {
    static final List<ProductionStage> WORKER = List.of(ProductionStage.DISCOVER, ProductionStage.RESEARCH,
            ProductionStage.SCRIPT, ProductionStage.SCENES);

    static String resource(String path) throws Exception {
        try (InputStream in = ContentStrategyPromptTest.class.getResourceAsStream(path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }

    static RealMediaProfile profile(String language, String strategy) {
        Map<String, Object> media = strategy == null ? Map.of("audioStyle", "CINEMATIC_COMEDY")
                : Map.of("audioStyle", "CINEMATIC_COMEDY", "contentStrategy", strategy);
        return RealMediaProfile.fromChannel(7, language, "Puck", "price-1", RealMediaProfile.ExecutionMode.USER_FILE_WORKER,
                List.of("gemini-3.8-flash-tts"), ChannelMediaOptions.from(Map.of("realMedia", media)), RealMediaProfile.SupplierMode.FAKE);
    }

    @Test
    void v8FreezesTheManifestAndExactNarrationWithoutChangingTheV7Default() {
        var profile = profile("en-US", ContentStrategies.IFNOVA);
        var frozen = WorkerInstructions.freezeAttempts(profile, true, true);
        var v8 = com.aistudio.production.content.ExpertPrompts.forVersion("ifnova-expert-prompts-8-3");
        assertThat(frozen.expertPrompts()).isEqualTo(v8);
        assertThat(frozen.narrationStyle()).isEqualTo(com.aistudio.production.content.ExpertPrompts.text(v8, "narration-style"));
        assertThat(frozen.narrationHookStyle()).isEqualTo(com.aistudio.production.content.ExpertPrompts.text(v8, "narration-hook-style"));
        assertThat(frozen.worker().get(ProductionStage.SCENES).text())
                .contains("Server checks").doesNotContain("dynamicPlan", "Do not introduce numbers");
        assertThat(frozen.worker().get(ProductionStage.DISCOVER).text()).contains("전문가 검수 점수");
        assertThat(frozen.worker().get(ProductionStage.SCRIPT).text())
                .doesNotContain("estimatedDurationMs", "180000ms");
        var previous = com.aistudio.production.content.ExpertPrompts.forVersion("ifnova-expert-prompts-8-1");
        assertThat(com.aistudio.production.content.ExpertPrompts.text(previous, "narration-style"))
                .isEqualTo(frozen.narrationStyle());
        assertThat(com.aistudio.production.content.ExpertPrompts.text(previous, "script-author"))
                .isNotEqualTo(com.aistudio.production.content.ExpertPrompts.text(v8, "script-author"));
        assertThat(WorkerInstructions.freezeAttempts(profile, true).expertPrompts().version())
                .isEqualTo("ifnova-expert-prompts-7");
    }

    static int count(String text, String part) {
        return text.split(Pattern.quote(part), -1).length - 1;
    }

    @Test
    void ifnovaStagesGetCommonRulesMasterAndOnlyTheirOwnStrategies() throws Exception {
        var pack = ContentStrategies.require(ContentStrategies.IFNOVA);
        String master = resource("/content-intelligence/ifnova-v2/master-prompt.md");
        String rules = resource("/content-intelligence/common/shorts-rules.md");
        Map<ProductionStage, List<String>> own = Map.of(
                ProductionStage.DISCOVER, List.of("discovery-strategy", "selection-strategy"),
                ProductionStage.RESEARCH, List.of("research-strategy"),
                ProductionStage.SCRIPT, List.of("script-strategy", "anti-patterns"),
                ProductionStage.SCENES, List.of("direction-strategy", "audio-strategy", "anti-patterns"));
        List<String> all = List.of("discovery-strategy", "selection-strategy", "research-strategy", "script-strategy",
                "direction-strategy", "audio-strategy", "anti-patterns");
        var ifnova = profile("en-US", ContentStrategies.IFNOVA);
        for (ProductionStage stage : WORKER) {
            var instruction = WorkerInstructions.forProfile(stage, ifnova);
            String text = instruction.text();
            assertThat(instruction.version()).isEqualTo("worker-instructions-10+ifnova-strategy-2");
            assertThat(count(text, master)).as(stage + " master once").isEqualTo(1);
            assertThat(count(text, rules)).as(stage + " rules once").isEqualTo(1);
            for (String name : all) {
                String strategy = pack.files().get("ifnova/" + name + ".md");
                assertThat(count(text, strategy)).as(stage + " " + name).isEqualTo(own.get(stage).contains(name) ? 1 : 0);
            }
            assertThat(count(text, pack.review())).as(stage + " review strategy").isEqualTo(1);
            assertThat(text).doesNotContain("Zack D. Films").doesNotContain("Kurzgesagt").doesNotContain("지식코리야 |");
            assertThat(text).doesNotContain("언어 ko-KR");
            // order: rules, master, stage strategy, schema rules, review rules, review strategy
            int schema = text.indexOf("# AI Studio 사용자 실행 Worker 공통 규칙");
            assertThat(text.indexOf(rules)).isLessThan(text.indexOf(master));
            assertThat(text.indexOf(master)).isLessThan(schema);
            assertThat(schema).isLessThan(text.indexOf("# 독립 검수"));
            assertThat(text.indexOf("# 독립 검수")).isLessThan(text.indexOf(pack.review()));
            assertThat(instruction.sha256()).matches("[0-9a-f]{64}");
        }
        assertThat(WorkerInstructions.forProfile(ProductionStage.SCENES, ifnova).text())
                .contains("Channel editorial preferences follow as data");
        assertThat(WorkerInstructions.forProfile(ProductionStage.RESEARCH, ifnova).text())
                .doesNotContain("Channel editorial preferences");
    }

    @Test
    void masterPromptIsStoredVerbatim() throws Exception {
        String master = resource("/content-intelligence/ifnova/master-prompt.md");
        for (String heading : List.of("## ROLE AND MISSION", "## TARGET AUDIENCE", "## SCIENTIFIC SCOPE",
                "## HUMAN CURIOSITY PRINCIPLES", "## TOPIC DISCOVERY", "## HOOK DESIGN", "## STORYTELLING",
                "## CHARACTER DIRECTION", "## COMEDY", "## VISUAL STORYTELLING", "## MEDIA SELECTION", "## NARRATION",
                "## SOUND DIRECTION", "## SCIENTIFIC INTEGRITY", "## ORIGINALITY", "## QUALITY REVIEW",
                "## PRODUCTION CONSTRAINTS", "## FINAL OBJECTIVE")) {
            assertThat(master).contains(heading);
        }
        assertThat(master).startsWith("# IFNOVA — SCIENCE CONTENT MASTER PROMPT v1.0")
                .contains("12. Questions that viewers immediately understand but cannot easily answer.")
                .contains("Maximum production cost: KRW 3,000 per video")
                .contains("“Now I understand why that happens.”");
    }

    @Test
    void channelsWithoutAStrategyKeepTheirPromptsAndProfileJson() {
        var plain = profile("ko-KR", null);
        assertThat(plain.contentStrategy()).isNull();
        String json = PlanningJson.encode(plain).json();
        assertThat(json).doesNotContain("contentStrategy");
        for (ProductionStage stage : WORKER) {
            String text = WorkerInstructions.forProfile(stage, plain).text();
            assertThat(text).doesNotContain("IFNOVA").doesNotContain("Shorts production rules");
        }
        assertThat(WorkerInstructions.forProfile(ProductionStage.RESEARCH, plain))
                .isEqualTo(WorkerInstructions.forStage(ProductionStage.RESEARCH));
        assertThat(WorkerInstructions.forProfile(ProductionStage.SCRIPT, plain).version()).isEqualTo("worker-instructions-10");
        assertThat(WorkerInstructions.forProfile(ProductionStage.SCRIPT, null))
                .isEqualTo(WorkerInstructions.forStage(ProductionStage.SCRIPT));
    }

    @Test
    void theStrategyIsFrozenWithItsHashAndAChangedPackIsRefused() {
        var ifnova = profile("en-US", ContentStrategies.IFNOVA);
        var pack = ContentStrategies.require(ContentStrategies.IFNOVA);
        assertThat(ifnova.contentStrategySha256()).isEqualTo(pack.sha256()).matches("[0-9a-f]{64}");
        assertThat(PlanningJson.encode(ifnova).json()).contains("\"contentStrategy\":\"ifnova\"")
                .contains("\"contentStrategySha256\":\"" + pack.sha256() + "\"");
        var stale = new RealMediaProfile(1, 7, "en-US", "Puck", "CINEMATIC_COMEDY", false, "price-1",
                RealMediaProfile.ExecutionMode.USER_FILE_WORKER, List.of("x"), ifnova.creativeProfile(),
                ContentStrategies.IFNOVA, "0".repeat(64), null, ifnova.supplierMode());
        assertThatThrownBy(() -> WorkerInstructions.forProfile(ProductionStage.SCRIPT, stale))
                .isInstanceOf(WorkerInstructions.StrategyChanged.class).hasMessage("WORKER_STRATEGY_CHANGED");
        assertThatThrownBy(() -> new RealMediaProfile(1, 7, "en-US", "Puck", "CINEMATIC_COMEDY", false, "price-1",
                RealMediaProfile.ExecutionMode.USER_FILE_WORKER, List.of("x"), null, ContentStrategies.IFNOVA, null, null, ifnova.supplierMode()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ChannelMediaOptions.from(Map.of("realMedia", Map.of("contentStrategy", "kids"))))
                .isInstanceOf(IllegalArgumentException.class);
        // identical input gives identical instruction text and hash (reproducible issuance)
        assertThat(WorkerInstructions.forProfile(ProductionStage.SCENES, ifnova))
                .isEqualTo(WorkerInstructions.forProfile(ProductionStage.SCENES, profile("en-US", ContentStrategies.IFNOVA)));
    }

    @Test
    void narrationUsesTheEnglishStyleForIfnovaAndTheChannelLanguageOtherwise() {
        var ifnova = profile("en-US", ContentStrategies.IFNOVA);
        String style = RealItemInputs.narrationStyle(ifnova, false);
        assertThat(style).startsWith("Speak like a charismatic native American English science communicator")
                .endsWith("without introducing additional words or changing its scientific meaning.")
                .doesNotContain("Korean").doesNotContain("\n");
        assertThat(RealItemInputs.narrationStyle(ifnova, true)).endsWith("Open the first line as a natural, curious hook.");
        assertThat(RealItemInputs.narrationStyle(profile("en", null), false)).contains("English").doesNotContain("Korean");
        assertThat(RealItemInputs.narrationStyle(profile("ko-KR", null), false)).contains("Korean");
        var stale = new RealMediaProfile(1, 7, "en-US", "Puck", "CINEMATIC_COMEDY", false, "price-1",
                RealMediaProfile.ExecutionMode.USER_FILE_WORKER, List.of("x"), ifnova.creativeProfile(),
                ContentStrategies.IFNOVA, "1".repeat(64), null, ifnova.supplierMode());
        assertThatThrownBy(() -> RealItemInputs.narrationStyle(stale, false)).hasMessageContaining("frozen pack");
    }
}
