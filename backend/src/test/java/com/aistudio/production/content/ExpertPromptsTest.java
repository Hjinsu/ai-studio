package com.aistudio.production.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class ExpertPromptsTest {
    private static final List<String> SKILLS = List.of("scientific-ideation.md", "scientific-research.md",
            "youtube-storytelling.md", "situational-comedy.md", "character-continuity.md", "cinematography.md",
            "narration-direction.md", "video-sound-editing.md", "production-quality-assurance.md");

    @Test
    void newRequestsUseVersionTwoAndVersionOneStaysReplayable() {
        assertThat(ExpertPrompts.current().version()).isEqualTo(ExpertPrompts.VERSION_2);
        var v1 = ExpertPrompts.forVersion(ExpertPrompts.VERSION_1);
        assertThat(v1.sha256()).isEqualTo("7af1277d0ca21db0308a4a84eae0a6843b770fc04f0a86ca20ab725598339397");
        var v2 = ExpertPrompts.current();
        for (var use : ExpertPrompts.SkillUse.values()) {
            assertThat(ExpertPrompts.skills(v1, use, false)).isEmpty();
            assertThat(ExpertPrompts.skills(v2, use, false)).startsWith("## Skill: ");
        }
        // Role and contract text are the same bytes in both versions.
        for (String key : List.of("common", "discover-author", "script-review", "scenes-author", "edit-contract")) {
            assertThat(ExpertPrompts.text(v2, key)).isEqualTo(ExpertPrompts.text(v1, key));
        }
        assertThatThrownBy(() -> ExpertPrompts.require(new ExpertPrompts.Selection(ExpertPrompts.VERSION_2,
                v1.sha256()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExpertPrompts.forVersion("ifnova-expert-prompts-3"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExpertPrompts.skills(v2, ExpertPrompts.SkillUse.VISION_IMAGE, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theSkillPackIsPinnedSourcedAndMatchesTheApprovedMapping() throws Exception {
        var pack = GuidancePacks.load(ExpertPrompts.SKILLS);
        assertThat(pack.version()).isEqualTo(ExpertPrompts.SKILLS_VERSION);
        assertThat(pack.sha256()).isEqualTo(ExpertPrompts.SKILLS_SHA);
        assertThat(ExpertPrompts.VERSION_2_SHA).isEqualTo(GuidancePacks.sha256(ExpertPrompts.VERSION_2 + "\n"
                + ExpertPrompts.forVersion(ExpertPrompts.VERSION_1).sha256() + "\n" + ExpertPrompts.SKILLS_SHA + "\n"));
        assertThat(pack.files().keySet()).containsExactlyInAnyOrderElementsOf(
                concat(SKILLS, List.of("NOTICE")));
        assertThat(pack.sources()).extracting(GuidancePacks.Source::license)
                .containsOnly("MIT", "Apache-2.0");
        assertThat(pack.sources()).extracting(GuidancePacks.Source::repository).doesNotContain(
                "https://github.com/jwynia/agent-skills", "https://github.com/Yukkione/skills-humor-comedian-SKILL.md");
        String notice = pack.file("NOTICE");
        assertThat(notice.split("Permission is hereby granted", -1)).hasSize(7);
        assertThat(notice).contains("Apache License", "Version 2.0");

        var manifest = JsonMapper.builder().build().readTree(read(ExpertPrompts.SKILLS + "manifest.json"));
        var used = new LinkedHashSet<String>();
        for (var use : ExpertPrompts.SkillUse.values()) {
            var entry = manifest.path("use").path(use.name());
            assertThat(names(entry.path("review"))).isEqualTo(ExpertPrompts.REVIEW_SKILLS.get(use));
            assertThat(names(entry.path("author"))).isEqualTo(
                    ExpertPrompts.AUTHOR_SKILLS.getOrDefault(use, List.of()));
            used.addAll(ExpertPrompts.REVIEW_SKILLS.get(use));
            used.addAll(ExpertPrompts.AUTHOR_SKILLS.getOrDefault(use, List.of()));
        }
        assertThat(used).containsExactlyInAnyOrderElementsOf(SKILLS);

        for (String name : SKILLS) {
            assertThat(pack.file(name)).as(name)
                    .doesNotContainIgnoringCase("genmedia")
                    .doesNotContain("image_gen", "API key", "OPENROUTER", "pip install", "npx ", "curl ", "LUFS",
                            "40-60", "40–60", "Seedance", "seconds per", "words per minute");
        }
    }

    @Test
    void stagesOnlyReceiveTheirMappedSkills() {
        var v2 = ExpertPrompts.current();
        String discover = ExpertPrompts.skills(v2, ExpertPrompts.SkillUse.DISCOVER, true);
        assertThat(discover).contains("## Skill: scientific ideation").doesNotContain("## Skill: cinematography",
                "## Skill: video and sound editing", "## Skill: production quality assurance");
        String edit = ExpertPrompts.skills(v2, ExpertPrompts.SkillUse.EDIT, true);
        assertThat(edit).contains("## Skill: video and sound editing").doesNotContain("## Skill: scientific");
        String finalVision = ExpertPrompts.skills(v2, ExpertPrompts.SkillUse.VISION_FINAL, false);
        assertThat(finalVision).contains("## Skill: production quality assurance")
                .doesNotContain("## Skill: character and scene continuity");
        assertThat(ExpertPrompts.skills(v2, ExpertPrompts.SkillUse.SCRIPT, false))
                .contains("## Skill: scientific research", "## Skill: situational comedy",
                        "## Skill: production quality assurance");
    }

    private static List<String> names(tools.jackson.databind.JsonNode array) {
        var out = new ArrayList<String>();
        array.forEach(node -> out.add(node.asString()));
        return out;
    }

    private static List<String> concat(List<String> a, List<String> b) {
        var out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private static String read(String path) throws Exception {
        try (InputStream in = ExpertPromptsTest.class.getResourceAsStream(path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
