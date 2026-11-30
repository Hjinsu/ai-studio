package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.DynamicScenePlan.Anchor;
import com.aistudio.production.contract.DynamicScenePlan.AnchorType;
import com.aistudio.production.contract.DynamicScenePlan.Category;
import com.aistudio.production.contract.DynamicScenePlan.Media;
import com.aistudio.production.contract.DynamicScenePlan.Priority;
import com.aistudio.production.contract.DynamicScenePlan.SoundEvent;

/** Pre-dispatch sound readiness follows the RENDER selection contract and the library's own validation. */
class AudioReadinessTest {
    @TempDir
    Path dir;

    record Entry(String id, String category, String tags, int ms, boolean loopable, boolean commercial) {}

    static byte[] wav(int ms) {
        int frames = 48 * ms;
        var buffer = ByteBuffer.allocate(44 + frames * 2).order(ByteOrder.LITTLE_ENDIAN);
        buffer.put("RIFF".getBytes()).putInt(36 + frames * 2).put("WAVEfmt ".getBytes()).putInt(16)
                .putShort((short) 1).putShort((short) 1).putInt(48_000).putInt(96_000).putShort((short) 2)
                .putShort((short) 16).put("data".getBytes()).putInt(frames * 2);
        return buffer.array();
    }

    AudioLibrary.Loaded library(Path root, Entry... entries) throws Exception {
        Files.createDirectories(root);
        var json = new ArrayList<String>();
        for (var e : entries) {
            byte[] bytes = wav(e.ms());
            Files.write(root.resolve(e.id() + ".wav"), bytes);
            json.add("{\"id\":\"" + e.id() + "\",\"category\":\"" + e.category() + "\",\"tags\":[\""
                    + String.join("\",\"", e.tags().split(",")) + "\"],\"mood\":\"\",\"durationMs\":" + e.ms()
                    + ",\"loopable\":" + e.loopable() + ",\"file\":\"" + e.id() + ".wav\",\"sha256\":\""
                    + FixtureCatalog.sha256(bytes) + "\",\"bytes\":" + bytes.length
                    + ",\"sourceUrl\":\"https://example.org/" + e.id() + "\",\"editAllowed\":true,\"attribution\":\"\","
                    + "\"rights\":" + RealComposerFfmpegTest.rights(e.commercial()) + "}");
        }
        Files.writeString(root.resolve("library.json"),
                "{\"schemaVersion\":1,\"libraryId\":\"test-audio\",\"sounds\":[" + String.join(",", json) + "]}");
        return AudioLibrary.load(root, ProductTestKit.JSON);
    }

    static SoundEvent event(String id, Category category, Priority priority, String... tags) {
        return new SoundEvent(id, category, "action " + id, "playful", List.of(tags),
                new Anchor(AnchorType.SCENE_START, null), 0, null, null, priority, DynamicScenePlan.Portrayal.STYLISTIC);
    }

    static DynamicScenePlan plan(List<SoundEvent>... scenes) {
        var list = new ArrayList<DynamicScenePlan.Scene>();
        for (int i = 0; i < scenes.length; i++) {
            list.add(new DynamicScenePlan.Scene("s" + (i + 1), List.of("seg" + (i + 1)), 8_000, Media.IMAGE, List.of(),
                    false, Priority.NORMAL, scenes[i]));
        }
        return new DynamicScenePlan(1, list);
    }

    final Entry bgm = new Entry("bgm-a", "BGM", "bright", 2_000, true, true);
    final Entry boing = new Entry("sfx-boing", "COMEDY_SFX", "boing,comedy", 800, false, true);
    final Entry hit = new Entry("sfx-hit", "SFX", "impact,flash", 500, false, true);

    @Test
    void criticalSoundsWithMatchingTagsAndIntactFilesAreReady() throws Exception {
        var lib = library(dir.resolve("ok"), bgm, boing, hit);
        var plan = plan(List.of(event("bed", Category.BGM, Priority.CRITICAL, "anything"),
                event("pop", Category.COMEDY_SFX, Priority.CRITICAL, "boing")),
                List.of(event("bang", Category.SFX, Priority.CRITICAL, "impact"),
                        event("bed2", Category.BGM, Priority.CRITICAL, "other")));
        assertThat(AudioReadiness.problem(plan, Map.of(), lib)).isNull();
    }

    @Test
    void aCriticalSoundWithoutTagOverlapOrCategoryBlocks() throws Exception {
        var lib = library(dir.resolve("tags"), bgm, boing, hit);
        assertThat(AudioReadiness.problem(plan(List.of(event("pop", Category.COMEDY_SFX, Priority.CRITICAL, "honk"))),
                Map.of(), lib)).isEqualTo(AudioReadiness.CRITICAL_MISSING);
        assertThat(AudioReadiness.problem(plan(List.of(event("step", Category.FOLEY, Priority.CRITICAL, "impact"))),
                Map.of(), lib)).isEqualTo(AudioReadiness.CRITICAL_MISSING);
        // a non-critical miss is omitted at RENDER and does not block
        assertThat(AudioReadiness.problem(plan(List.of(event("step", Category.FOLEY, Priority.NORMAL, "impact"))),
                Map.of(), lib)).isNull();
    }

    @Test
    void effectsAreNotRepeatedWithinAVideoAndShortEffectsMustLoop() throws Exception {
        var lib = library(dir.resolve("reuse"), bgm, boing, new Entry("sfx-tick", "SFX", "click", 200, false, true));
        // RENDER never places the same effect twice in one video (beds may repeat)
        var twice = plan(List.of(event("a", Category.COMEDY_SFX, Priority.NORMAL, "boing")),
                List.of(event("b", Category.COMEDY_SFX, Priority.CRITICAL, "boing")));
        assertThat(AudioReadiness.problem(twice, Map.of(), lib)).isEqualTo(AudioReadiness.CRITICAL_MISSING);
        // an effect shorter than RENDER's 400 ms minimum is eligible only when loopable
        var tick = plan(List.of(event("t", Category.SFX, Priority.CRITICAL, "click")));
        assertThat(AudioReadiness.problem(tick, Map.of(), lib)).isEqualTo(AudioReadiness.CRITICAL_MISSING);
        var looped = library(dir.resolve("loop"), new Entry("sfx-tick", "SFX", "click", 200, true, true));
        assertThat(AudioReadiness.problem(tick, Map.of(), looped)).isNull();
    }

    @Test
    void unverifiedRightsAndChangedFilesAreRejected() throws Exception {
        assertThatThrownBy(() -> library(dir.resolve("rights"), new Entry("sfx-hit", "SFX", "impact", 500, false, false)))
                .isInstanceOfSatisfying(MediaFailure.class, f -> assertThat(f.code()).isEqualTo("MEDIA_AUDIO_RIGHTS"));
        var lib = library(dir.resolve("hash"), bgm, hit);
        Files.write(dir.resolve("hash").resolve("sfx-hit.wav"), wav(501));
        var plan = plan(List.of(event("bang", Category.SFX, Priority.CRITICAL, "impact")));
        assertThat(AudioReadiness.problem(plan, Map.of(), lib)).isEqualTo("MEDIA_AUDIO_INTEGRITY");
        // a selected non-critical sound would also fail RENDER's read, so it is verified too
        var optional = plan(List.of(event("bang", Category.SFX, Priority.OPTIONAL, "impact")));
        assertThat(AudioReadiness.problem(optional, Map.of(), lib)).isEqualTo("MEDIA_AUDIO_INTEGRITY");
    }

    @Test
    void measuredSceneLengthsDoNotChangeEligibilityUnderTheCurrentContract() throws Exception {
        var lib = library(dir.resolve("lengths"), bgm, boing, hit);
        var plan = plan(List.of(event("bed", Category.BGM, Priority.CRITICAL, "x"),
                event("pop", Category.COMEDY_SFX, Priority.CRITICAL, "boing")),
                List.of(event("bang", Category.SFX, Priority.CRITICAL, "impact")));
        for (int ms : new int[] {500, 8_000, 30_000}) {
            assertThat(AudioReadiness.problem(plan, Map.of("s1", ms, "s2", ms), lib)).as("scene %d ms", ms).isNull();
        }
    }

    @Test
    void verdictMatchesRenderCueResolutionForConfirmedAnchors() throws Exception {
        var lib = library(dir.resolve("compat"), bgm, boing, hit);
        var d = Direction.parse("[STATIC] scene", null);
        var events1 = List.of(event("bed", Category.BGM, Priority.NORMAL, "bright"),
                event("pop", Category.COMEDY_SFX, Priority.CRITICAL, "boing"));
        var events2 = List.of(event("bang", Category.SFX, Priority.CRITICAL, "impact"),
                event("pop2", Category.COMEDY_SFX, Priority.NORMAL, "boing"));
        var scenes = List.of(
                new CueSheet.SceneAudio(new Shots.Plan("s1", Shots.Kind.STILL, d, 0, 8_000, 0, 1.0, 0, 0, 0, null),
                        events1, Map.of(), null, "a".repeat(64)),
                new CueSheet.SceneAudio(new Shots.Plan("s2", Shots.Kind.STILL, d, 8_000, 8_000, 0, 1.0, 0, 0, 0, null),
                        events2, Map.of(), null, "b".repeat(64)));
        var render = CueSheet.resolve(scenes, Map.of(), lib.library(), java.util.Set.of());
        boolean renderBlocks = render.cues().stream().anyMatch(c -> c.basis() == CueSheet.Basis.NO_SOUND
                && c.status() == CueSheet.Status.NEEDS_REVIEW);
        assertThat(renderBlocks).isFalse();
        assertThat(AudioReadiness.problem(plan(events1, events2), Map.of(), lib)).isNull();

        // remove the only impact effect: RENDER would wait on a missing critical sound, the precheck blocks first
        var without = library(dir.resolve("compat2"), bgm, boing);
        var render2 = CueSheet.resolve(scenes, Map.of(), without.library(), java.util.Set.of());
        assertThat(render2.cues().stream().anyMatch(c -> c.basis() == CueSheet.Basis.NO_SOUND
                && c.status() == CueSheet.Status.NEEDS_REVIEW)).isTrue();
        assertThat(AudioReadiness.problem(plan(events1, events2), Map.of(), without))
                .isEqualTo(AudioReadiness.CRITICAL_MISSING);
    }
}
