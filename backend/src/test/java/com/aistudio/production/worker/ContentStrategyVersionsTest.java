package com.aistudio.production.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.content.ContentStrategies;
import com.aistudio.production.contract.FrozenPrompts;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.media.product.RealItemInputs;

/**
 * IFNOVA strategy 2 (script craft) for new requests, with version 1 kept byte-identical for the requests that froze
 * it. The version 1 hash is the value stored in the profile of the first operating IFNOVA request.
 */
class ContentStrategyVersionsTest {
    static final String V1_SHA256 = "7aca9208a35a0cc4c597d82f1f5269f160b701e13fe6431bca0653f3735a64f9";
    /** Pinned on adoption: changing any version 2 file needs a new pack version, never an edit in place. */
    static final String V2_SHA256 = "03ac242489c9639f0cc6b93824f87e6da2d8cc39f76fe94a4615822eea0ed913";
    static final String CRAFT_MARKER = "Craft version: ifnova-script-craft-1.";

    static RealMediaProfile frozenWith(String strategySha256) {
        var base = ContentStrategyPromptTest.profile("en-US", ContentStrategies.IFNOVA);
        return new RealMediaProfile(1, base.channelConfigId(), base.language(), base.voiceId(), base.audioStyle(),
                base.subtitlesEnabled(), base.priceVersion(), base.executionMode(), base.approvedSkus(),
                base.creativeProfile(), ContentStrategies.IFNOVA, strategySha256, null, base.supplierMode());
    }

    @Test
    void versionOneStaysBundledWithItsOperatingHashAndComposition() throws Exception {
        var v1 = ContentStrategies.find(ContentStrategies.IFNOVA, V1_SHA256).orElseThrow();
        assertThat(v1.version()).isEqualTo("ifnova-strategy-1");
        String rules = ContentStrategyPromptTest.resource("/content-intelligence/common/shorts-rules.md");
        String master = ContentStrategyPromptTest.resource("/content-intelligence/ifnova/master-prompt.md");
        String script = ContentStrategyPromptTest.resource("/content-intelligence/ifnova/script-strategy.md");
        String anti = ContentStrategyPromptTest.resource("/content-intelligence/ifnova/anti-patterns.md");
        assertThat(v1.stage(ProductionStage.SCRIPT)).isEqualTo(rules + "\n" + master + "\n" + script + "\n" + anti);
        assertThat(v1.review())
                .isEqualTo(ContentStrategyPromptTest.resource("/content-intelligence/ifnova/review-strategy.md"));
        assertThat(v1.stage(ProductionStage.SCRIPT)).doesNotContain(CRAFT_MARKER);
    }

    @Test
    void newRequestsFreezeVersionTwoWithTheScriptCraftOnlyInTheScriptStage() {
        var current = ContentStrategies.require(ContentStrategies.IFNOVA);
        assertThat(current.version()).isEqualTo("ifnova-strategy-2");
        assertThat(current.sha256()).isEqualTo(V2_SHA256);
        var created = FrozenPromptsTest.created("en-US", ContentStrategies.IFNOVA);
        assertThat(created.contentStrategySha256()).isEqualTo(current.sha256());
        for (ProductionStage stage : WorkerInstructions.WORKER_STAGES) {
            var prompt = created.prompts().worker().get(stage);
            assertThat(prompt.version()).isEqualTo("worker-instructions-10+ifnova-strategy-2");
            assertThat(ContentStrategyPromptTest.count(prompt.text(), CRAFT_MARKER)).as(stage + " craft")
                    .isEqualTo(stage == ProductionStage.SCRIPT ? 1 : 0);
            assertThat(prompt.text()).as(stage + " review").contains("# Independent review strategy (IFNOVA, v2)");
        }
        String script = created.prompts().worker().get(ProductionStage.SCRIPT).text();
        // craft before the Worker schema rules; the exact output contract stays last
        assertThat(script.indexOf(CRAFT_MARKER)).isLessThan(script.indexOf("# AI Studio 사용자 실행 Worker 공통 규칙"));
        assertThat(script).endsWith(WorkerOutputContract.describe(ProductionStage.SCRIPT))
                .contains("Start `editorialIntent` with the choice: `Hook: <pattern> — <one-line reason>.`");
    }

    @Test
    void theFrozenProfileWithVersionTwoKeepsHeadroomUnderTheStoredBodyLimit() {
        var created = FrozenPromptsTest.created("en-US", ContentStrategies.IFNOVA);
        int bytes = com.aistudio.production.contract.PlanningJson.encode(created).json()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        // about 105 KB on adoption (2026-12-02); the stored profile body must stay below 128 KB
        assertThat(bytes).isLessThan(com.aistudio.production.contract.ProductionPlanning.MAX_BODY_BYTES * 9 / 10);
    }

    @Test
    void aProfileThatFrozeVersionOneKeepsVersionOneText() {
        var v1 = frozenWith(V1_SHA256);
        var instruction = WorkerInstructions.forProfile(ProductionStage.SCRIPT, v1);
        assertThat(instruction.version()).isEqualTo("worker-instructions-10+ifnova-strategy-1");
        assertThat(instruction.text()).contains("# SCRIPT strategy (IFNOVA, v1)").doesNotContain(CRAFT_MARKER);
        assertThat(RealItemInputs.narrationStyle(v1, false))
                .isEqualTo(ContentStrategies.require(ContentStrategies.IFNOVA).narrationStyle());
        assertThatThrownBy(() -> WorkerInstructions.forProfile(ProductionStage.SCRIPT, frozenWith("2".repeat(64))))
                .isInstanceOf(WorkerInstructions.StrategyChanged.class).hasMessage("WORKER_STRATEGY_CHANGED");
        assertThatThrownBy(() -> RealItemInputs.narrationStyle(frozenWith("2".repeat(64)), false))
                .hasMessageContaining("frozen pack");
    }

    @Test
    void aRunningRequestWithFrozenVersionOnePromptsIsIssuedItsOwnBytes() {
        // shape of the operating request 1: version 1 strategy hash and prompts frozen by worker-instructions-6
        Map<ProductionStage, FrozenPrompts.Prompt> frozen = new EnumMap<>(ProductionStage.class);
        for (var stage : WorkerInstructions.WORKER_STAGES) {
            String text = "Frozen at creation of the running request: " + stage;
            frozen.put(stage, new FrozenPrompts.Prompt("worker-instructions-6+ifnova-strategy-1",
                    CanonicalJson.sha256Hex(text), text));
        }
        var running = FrozenPromptsTest.withPrompts(frozenWith(V1_SHA256), new FrozenPrompts(1,
                WorkerInstructions.OUTPUT_SCHEMA, frozen, "Frozen narration.", "Frozen narration. Hook."));
        for (var stage : List.of(ProductionStage.RESEARCH, ProductionStage.SCRIPT, ProductionStage.SCENES)) {
            assertThat(WorkerInstructions.unavailable(stage, running)).isNull();
            var issued = WorkerInstructions.forSession(FrozenPromptsTest.session(stage, running));
            assertThat(issued.text()).isEqualTo(frozen.get(stage).text());
            assertThat(issued.version()).isEqualTo("worker-instructions-6+ifnova-strategy-1");
        }
        assertThat(RealItemInputs.narrationStyle(running, false)).isEqualTo("Frozen narration.");
    }
}
