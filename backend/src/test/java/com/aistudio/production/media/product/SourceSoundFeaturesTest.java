package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aistudio.production.contract.DynamicScenePlan.Category;

import tools.jackson.databind.json.JsonMapper;

class SourceSoundFeaturesTest {
    @TempDir Path root;

    @Test
    void providerAndMeasuredEvidenceMakesFoleyAvailableWithoutAListener() throws Exception {
        var json = JsonMapper.builder().build();
        String sha = "a".repeat(64);
        String original = "b".repeat(64);
        String url = "https://example.invalid/source";
        var rights = new FixtureCatalog.Rights("source", "provider", "CC0-1.0", "license",
                "source verification", "2026-12-07", true, true, true, "CC0");
        var sound = new AudioLibrary.Sound("knock", Category.FOLEY, List.of("wood"), "", 100,
                false, "wood.wav", sha, 100, url, true, "", rights);
        var library = new AudioLibrary(1, "fixture", List.of(sound));
        byte[] evidence = """
                {"schema":"foley-source-evidence-1","sounds":[{"sha256":"%s","eligible":true,
                  "originalSha256":"%s","object":"wood object","action":"HIT","material":"WOOD",
                  "timing":{"impactSample":720}}]}
                """.formatted(sha, original).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var source = new SoundFeatures.Source("foley-source-onset-1", FixtureCatalog.sha256(evidence),
                original, url, "CC0-1.0", "wood object", null);
        var feature = new SoundFeatures.Feature(sha, List.of(ActionEvents.Action.HIT),
                List.of(ActionEvents.Material.WOOD), 720L, null, List.of(), source);
        Files.write(root.resolve(SoundFeatures.SOURCE_EVIDENCE_FILE), evidence);
        Files.write(root.resolve(SoundFeatures.FILE),
                json.writeValueAsBytes(new SoundFeatures(SoundFeatures.SCHEMA, List.of(feature))));
        var event = new ActionEvents.Event("e", "s", sha, ActionEvents.Action.HIT, "table",
                ActionEvents.Material.WOOD, null, 0, 4, 2, "CONFIRMED", "fixture", true);
        assertThat(SoundFeatures.load(root, library, json).forEvent(library, event)).hasSize(1);

        Files.writeString(root.resolve(SoundFeatures.SOURCE_EVIDENCE_FILE), "{}");
        assertThat(SoundFeatures.load(root, library, json).forEvent(library, event)).isEmpty();
    }
}
