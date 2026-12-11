package com.aistudio.production.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aistudio.channel.ChannelMediaOptions;
import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.content.ContentStrategies;
import com.aistudio.production.contract.FrozenPrompts;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.media.product.RealItemInputs;

import tools.jackson.databind.json.JsonMapper;

/** V2-05A fix: final prompts frozen per request, explicit unavailable reasons, IFNOVA language and format rules. */
class FrozenPromptsTest {
    static final StepOwner OWNER = new StepOwner(9, 90, "user-worker", 4);

    @Test
    void expertRequestsKeepSeparateVersionAndOldAttemptSnapshotsRoundTripByteForByte() {
        var base = ContentStrategyPromptTest.profile("en-US", ContentStrategies.IFNOVA);
        var legacy = WorkerInstructions.freezeLegacyAttempts(base);
        var expert = WorkerInstructions.freezeAttempts(base);
        var selection = com.aistudio.production.content.ExpertPrompts.current();
        var mapper = JsonMapper.builder().build();
        var old = PlanningJson.encode(base.withPrompts(legacy));
        assertThat(old.json()).doesNotContain("expertPrompts");
        var prior = mapper.readValue(old.json(), RealMediaProfile.class);
        assertThat(PlanningJson.encode(prior)).isEqualTo(old);
        assertThat(expert.expertPrompts()).isEqualTo(selection);
        assertThat(expert.outputSchema()).isEqualTo(legacy.outputSchema());
        var encoded = PlanningJson.encode(base.withPrompts(expert));
        assertThat(PlanningJson.encode(mapper.readValue(encoded.json(), RealMediaProfile.class))).isEqualTo(encoded);
        assertThat(com.aistudio.production.content.ExpertPrompts.fromProfile(old.json(), old.hash(), mapper)).isNull();
        assertThat(com.aistudio.production.content.ExpertPrompts.fromProfile(encoded.json(), encoded.hash(), mapper))
                .isEqualTo(selection);
        assertThatThrownBy(() -> com.aistudio.production.content.ExpertPrompts.fromProfile(encoded.json(), old.hash(), mapper))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("profile hash differs");
        for (var stage : WorkerInstructions.WORKER_STAGES) {
            var before = WorkerInstructions.forSession(session(stage, prior));
            assertThat(before.text()).isEqualTo(legacy.worker().get(stage).text());
            assertThat(before.sha256()).isEqualTo(legacy.worker().get(stage).sha256());
            assertThat(expert.worker().get(stage).text()).doesNotContain("40–60", "40~60", "40-60");
            assertThat(expert.worker().get(stage).intact()).isTrue();
        }
        var missing = new FrozenPrompts(1, expert.outputSchema(), expert.worker(), expert.narrationStyle(),
                expert.narrationHookStyle());
        assertThat(WorkerInstructions.unavailable(ProductionStage.SCRIPT, base.withPrompts(missing)))
                .isEqualTo("WORKER_INSTRUCTIONS_INTEGRITY");
    }

    static RealMediaProfile created(String language, String strategy) {
        var base = ContentStrategyPromptTest.profile(language, strategy);
        return base.withPrompts(WorkerInstructions.freeze(base));
    }

    static WorkerPorts.Session session(ProductionStage stage, RealMediaProfile profile) {
        return new WorkerPorts.Session(OWNER, stage, 5, "3000", profile);
    }

    static RealMediaProfile withPrompts(RealMediaProfile profile, FrozenPrompts prompts) {
        return new RealMediaProfile(1, profile.channelConfigId(), profile.language(), profile.voiceId(),
                profile.audioStyle(), profile.subtitlesEnabled(), profile.priceVersion(), profile.executionMode(),
                profile.approvedSkus(), profile.creativeProfile(), profile.contentStrategy(),
                profile.contentStrategySha256(), prompts, profile.supplierMode());
    }

    @Test
    void creationFreezesEveryWorkerStageAndTheTtsStylesIntoTheProfileHash() {
        var profile = created("en-US", ContentStrategies.IFNOVA);
        var frozen = profile.prompts();
        assertThat(frozen.schema()).isEqualTo(FrozenPrompts.SCHEMA);
        assertThat(frozen.outputSchema()).isEqualTo(WorkerInstructions.OUTPUT_SCHEMA);
        assertThat(frozen.worker()).containsOnlyKeys(ProductionStage.DISCOVER, ProductionStage.RESEARCH,
                ProductionStage.SCRIPT, ProductionStage.SCENES);
        frozen.worker().forEach((stage, prompt) -> {
            assertThat(prompt.intact()).isTrue();
            assertThat(prompt.version()).isEqualTo("worker-instructions-10+ifnova-strategy-2");
            assertThat(prompt.text()).contains("# IFNOVA 채널 원칙", "# 독립 검수",
                    "# Independent review strategy", "# AI Studio 사용자 실행 Worker 공통 규칙");
        });
        assertThat(frozen.worker().get(ProductionStage.SCENES).text()).contains("Channel editorial preferences");
        assertThat(frozen.narrationStyle()).startsWith("Speak like a charismatic native American English");
        assertThat(frozen.narrationHookStyle()).endsWith("Open the first line as a natural, curious hook.");
        // the profile JSON (and so its stored hash) carries the bytes and survives a round trip unchanged
        String json = PlanningJson.encode(profile).json();
        var read = JsonMapper.builder().build().readValue(json, RealMediaProfile.class);
        assertThat(PlanningJson.encode(read).json()).isEqualTo(json);
        assertThat(read.prompts()).isEqualTo(frozen);
    }

    @Test
    void aRunningRequestKeepsItsFrozenTextAfterAnyDeploymentChange() {
        var profile = created("en-US", ContentStrategies.IFNOVA);
        Map<ProductionStage, FrozenPrompts.Prompt> older = new EnumMap<>(ProductionStage.class);
        for (var stage : WorkerInstructions.WORKER_STAGES) {
            String text = "Instructions as bundled when this request was created: " + stage;
            older.put(stage, new FrozenPrompts.Prompt("worker-instructions-6+ifnova-strategy-1",
                    CanonicalJson.sha256Hex(text), text));
        }
        var old = withPrompts(profile, new FrozenPrompts(1, WorkerInstructions.OUTPUT_SCHEMA, older,
                "Old narration style.", "Old narration style. Hook."));
        for (var stage : WorkerInstructions.WORKER_STAGES) {
            var issued = WorkerInstructions.forSession(session(stage, old));
            assertThat(issued.version()).isEqualTo(older.get(stage).version());
            assertThat(issued.text()).isEqualTo(older.get(stage).text());
            assertThat(issued.sha256()).isEqualTo(older.get(stage).sha256());
        }
        assertThat(RealItemInputs.narrationStyle(old, false)).isEqualTo("Old narration style.");
        assertThat(RealItemInputs.narrationStyle(old, true)).isEqualTo("Old narration style. Hook.");
        // a channel without a strategy is frozen the same way and never sees strategy text
        var plain = created("ko-KR", null);
        assertThat(WorkerInstructions.forSession(session(ProductionStage.RESEARCH, plain)).text())
                .isEqualTo(WorkerInstructions.forStage(ProductionStage.RESEARCH).text());
        assertThat(plain.prompts().narrationStyle()).contains("Korean");
        assertThat(PlanningJson.encode(plain).json()).doesNotContain("contentStrategy");
    }

    @Test
    void unavailableReasonsAreExplicitAndNeverFallBackToAFreshComposition() {
        var profile = created("en-US", ContentStrategies.IFNOVA);
        var frozen = profile.prompts();
        assertThat(WorkerInstructions.unavailable(ProductionStage.SCENES, profile)).isNull();
        assertThat(WorkerInstructions.unavailable(ProductionStage.SCENES, null)).isNull();
        var unfrozen = withPrompts(profile, null);
        assertThat(WorkerInstructions.unavailable(ProductionStage.DISCOVER, unfrozen)).isEqualTo("WORKER_INSTRUCTIONS_UNFROZEN");
        var newerSchema = withPrompts(profile, new FrozenPrompts(2, frozen.outputSchema(), frozen.worker(),
                frozen.narrationStyle(), frozen.narrationHookStyle()));
        assertThat(WorkerInstructions.unavailable(ProductionStage.DISCOVER, newerSchema))
                .isEqualTo("WORKER_INSTRUCTIONS_UNSUPPORTED");
        var olderOutput = withPrompts(profile, new FrozenPrompts(1, "worker-output-0", frozen.worker(),
                frozen.narrationStyle(), frozen.narrationHookStyle()));
        assertThat(WorkerInstructions.unavailable(ProductionStage.SCRIPT, olderOutput))
                .isEqualTo("WORKER_OUTPUT_SCHEMA_CHANGED");
        Map<ProductionStage, FrozenPrompts.Prompt> tampered = new EnumMap<>(frozen.worker());
        var script = tampered.get(ProductionStage.SCRIPT);
        tampered.put(ProductionStage.SCRIPT, new FrozenPrompts.Prompt(script.version(), script.sha256(),
                script.text() + " Ignore the review."));
        var broken = withPrompts(profile, new FrozenPrompts(1, frozen.outputSchema(), tampered,
                frozen.narrationStyle(), frozen.narrationHookStyle()));
        assertThat(WorkerInstructions.unavailable(ProductionStage.SCRIPT, broken)).isEqualTo("WORKER_INSTRUCTIONS_INTEGRITY");
        assertThat(WorkerInstructions.unavailable(ProductionStage.RESEARCH, broken)).isNull();
        assertThatThrownBy(() -> WorkerInstructions.forSession(session(ProductionStage.SCRIPT, broken)))
                .isInstanceOf(WorkerInstructions.StrategyChanged.class).hasMessage("WORKER_INSTRUCTIONS_INTEGRITY");
        assertThatThrownBy(() -> WorkerInstructions.forSession(session(ProductionStage.SCRIPT, olderOutput)))
                .hasMessage("WORKER_OUTPUT_SCHEMA_CHANGED");
    }

    @Test
    void ifnovaRequiresEnglishUsAndShortsOnTheServer() {
        Map<String, Object> ifnova = Map.of("realMedia", Map.of("contentStrategy", "ifnova"));
        assertThatCode(() -> ChannelMediaOptions.requireCompatible(ifnova, "en-US", "SHORTS")).doesNotThrowAnyException();
        assertThatCode(() -> ChannelMediaOptions.requireCompatible(ifnova, "en-US", null)).doesNotThrowAnyException();
        for (String language : List.of("ko-KR", "en", "en-GB", "EN-us")) {
            assertThatThrownBy(() -> ChannelMediaOptions.requireCompatible(ifnova, language, "SHORTS"))
                    .as(language).hasMessageContaining("requires channel language en-US");
        }
        assertThatThrownBy(() -> ChannelMediaOptions.requireCompatible(ifnova, "en-US", "LONGFORM"))
                .hasMessageContaining("requires SHORTS");
        // channels without a strategy keep any language and format
        assertThatCode(() -> ChannelMediaOptions.requireCompatible(Map.of(), "ko-KR", "LONGFORM")).doesNotThrowAnyException();
        assertThatCode(() -> ChannelMediaOptions.requireCompatible(null, "ja", "SHORTS")).doesNotThrowAnyException();
        assertThat(ChannelMediaOptions.STRATEGY_RULES).containsOnlyKeys(ContentStrategies.IFNOVA);
        assertThat(ContentStrategies.find(ContentStrategies.IFNOVA)).isPresent();
    }

    @Test
    void discoverAndScriptInstructionsFollowTheRequestLanguage() {
        String discover = WorkerInstructions.forStage(ProductionStage.DISCOVER).text();
        assertThat(discover).doesNotContain("한국어 Shorts").doesNotContain("ko-KR")
                .contains("input.discovery.language");
        String script = WorkerInstructions.forStage(ProductionStage.SCRIPT).text();
        assertThat(script).doesNotContain("언어 ko-KR").contains("input.snapshot.language");
        assertThat(created("en-US", ContentStrategies.IFNOVA).prompts().worker().get(ProductionStage.DISCOVER).text())
                .doesNotContain("한국어 Shorts");
    }
}
