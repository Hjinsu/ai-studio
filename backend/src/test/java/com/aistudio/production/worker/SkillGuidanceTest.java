package com.aistudio.production.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.aistudio.production.content.ContentStrategies;
import com.aistudio.production.content.GuidancePacks;
import com.aistudio.production.contract.ProductionStage;

/**
 * Skill guidance packs (V2-05B §4 ADR-082, V2-05C §7-1 W3): pinned sources, license notices and file integrity, and
 * the YouTube guidance frozen into SCRIPT only.
 */
class SkillGuidanceTest {
    @Test
    void youtubeAgentPackIsPinnedToTheApprovedSkillCommitAndBlobs() {
        var pack = GuidancePacks.load(GuidancePacks.YOUTUBE_AGENT);
        assertThat(pack.version()).isEqualTo("yt-agent-guidance-1+a2feb21");
        var source = pack.sources().getFirst();
        assertThat(source.repository()).isEqualTo("https://github.com/Jakeschincariol/youtube-agent-skill");
        assertThat(source.commit()).isEqualTo("a2feb2104981a375ffd4f87ee04f4f5344ac43c6");
        assertThat(source.version()).isEqualTo("1.0.0");
        assertThat(source.blobs()).containsEntry("skills/yt-script/SKILL.md", "4b41cf186df4371dea7d8f8326dffc2e1cef2058")
                .containsEntry("skills/yt-script/hooks.json", "767e0b0203e5674a919b8f86f95822764e4a3f49")
                .containsEntry("LICENSE", "ac31f09aba721de8d139c7bef3d5024421426472");
        assertThat(pack.file("NOTICE")).contains("MIT License", "Copyright (c) 2026 Jake Schincariol");
        // extracted text only: no tool, voice profile, or the skill's own timing rules as instructions
        assertThat(pack.file("script.md")).doesNotContain("hookscore", "python3", "voice.md")
                .contains("IFNOVA hook (an event in the first 1-3 seconds) replaces")
                .contains("Do not plan with 150 words per minute");
    }

    @Test
    void editPackNamesEachPinnedSourceAndKeepsItsNotice() {
        var pack = GuidancePacks.load(GuidancePacks.EDIT_DIRECTOR);
        assertThat(pack.version()).isEqualTo("edit-director-guidance-2");
        assertThat(pack.sources()).extracting(GuidancePacks.Source::commit).containsExactly(
                "981466bde5d5044d08cb5af391770bfd16f9c4e4", "51d66619b38ee8bde53f222a50afb29e4a4d1014");
        assertThat(pack.sources().get(0).blobs())
                .containsEntry("skills/audio-mixing/SKILL.md", "029406afa211b8c298df12f0df36a4f67c4a8026")
                .containsEntry("skills/video-qa/SKILL.md", "58a0713f07c740f7a421189e61f3160da23803e9");
        assertThat(pack.sources().get(1).blobs()).containsEntry("skill/SKILL.md", "dfc209e7286b4918684cf796e824328c8d94458f");
        assertThat(pack.file("NOTICE-video-editing")).contains("Copyright (c) 2024 Digital Samba",
                "Copyright (c) 2026 agenticluke", "agents-video-editing-skills contributors");
        String guidance = pack.file("edit-director-guidance-2.md");
        assertThat(guidance).startsWith("# edit-director-guidance-2")
                .contains("Sound only what is really on screen").doesNotContain("ffmpeg -i", "-14 LUFS", "loudnorm");
    }

    @Test
    void aChangedUnpinnedOrUnnoticedPackIsNeverUsed() {
        assertThatThrownBy(() -> GuidancePacks.load("/guidance-test/changed/"))
                .isInstanceOf(GuidancePacks.Invalid.class).hasMessageContaining("differs from its manifest");
        assertThatThrownBy(() -> GuidancePacks.load("/guidance-test/unpinned/"))
                .isInstanceOf(GuidancePacks.Invalid.class).hasMessageContaining("full git blob");
        assertThatThrownBy(() -> GuidancePacks.load("/guidance-test/nonotice/"))
                .isInstanceOf(GuidancePacks.Invalid.class).hasMessageContaining("license notice");
        assertThatThrownBy(() -> GuidancePacks.load("/guidance-test/absent/"))
                .isInstanceOf(GuidancePacks.Invalid.class);
    }

    @Test
    void legacyAttemptAssemblyStillReproducesItsPinnedYoutubeGuidance() {
        var profile = ContentStrategyPromptTest.profile("ko-KR", ContentStrategies.IFNOVA);
        var frozen = WorkerInstructions.freezeLegacyAttempts(profile);
        String skill = GuidancePacks.load(GuidancePacks.YOUTUBE_AGENT).file("script.md");
        var script = frozen.worker().get(ProductionStage.SCRIPT);
        assertThat(script.text()).contains(skill);
        assertThat(script.version()).endsWith("+yt-agent-guidance-1+a2feb21");
        assertThat(script.intact()).isTrue();
        // the channel strategy keeps precedence and stays in the same frozen text
        assertThat(script.text().indexOf(ContentStrategies.require(ContentStrategies.IFNOVA).stage(ProductionStage.SCRIPT)))
                .isLessThan(script.text().indexOf(skill));
        for (ProductionStage stage : new ProductionStage[] {ProductionStage.DISCOVER, ProductionStage.RESEARCH,
                ProductionStage.SCENES}) {
            assertThat(frozen.worker().get(stage).text()).doesNotContain(skill);
            assertThat(frozen.worker().get(stage).version()).doesNotContain("yt-agent-guidance");
        }
        // the earlier pipeline keeps its instructions
        assertThat(WorkerInstructions.freeze(profile).worker().get(ProductionStage.SCRIPT).text()).doesNotContain(skill);
    }
}
