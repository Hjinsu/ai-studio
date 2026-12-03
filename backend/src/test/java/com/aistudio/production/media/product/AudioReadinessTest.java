package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.DynamicScenePlan.Anchor;
import com.aistudio.production.contract.DynamicScenePlan.AnchorType;
import com.aistudio.production.contract.DynamicScenePlan.Category;
import com.aistudio.production.contract.DynamicScenePlan.Media;
import com.aistudio.production.contract.DynamicScenePlan.Priority;
import com.aistudio.production.contract.DynamicScenePlan.SoundEvent;

/**
 * Pre-dispatch sound readiness runs RENDER's own cue resolution ({@link CueSheet#resolve}) on the inputs RENDER
 * builds, so both select the same sounds (AP-R01), and uses the measured narration timeline before IMAGE (AP-R03).
 */
class AudioReadinessTest {
    static final String MUSIC = "CURIOUS_SCIENCE";
    static final String CHANNEL_AUDIO = "CINEMATIC_COMEDY";
    static final Direction STATIC = Direction.parse("[STATIC] scene", null);

    @TempDir
    Path dir;

    record Entry(String id, String category, String tags, int ms, boolean loopable, boolean commercial, String mood) {
        Entry(String id, String category, String tags, int ms, boolean loopable, boolean commercial) {
            this(id, category, tags, ms, loopable, commercial, "");
        }
    }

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
                    + String.join("\",\"", e.tags().split(",")) + "\"],\"mood\":\"" + e.mood() + "\",\"durationMs\":"
                    + e.ms() + ",\"loopable\":" + e.loopable() + ",\"file\":\"" + e.id() + ".wav\",\"sha256\":\""
                    + FixtureCatalog.sha256(bytes) + "\",\"bytes\":" + bytes.length
                    + ",\"sourceUrl\":\"https://example.org/" + e.id() + "\",\"editAllowed\":true,\"attribution\":\"\","
                    + "\"rights\":" + RealComposerFfmpegTest.rights(e.commercial()) + "}");
        }
        Files.writeString(root.resolve("library.json"),
                "{\"schemaVersion\":1,\"libraryId\":\"test-audio\",\"sounds\":[" + String.join(",", json) + "]}");
        return AudioLibrary.load(root, ProductTestKit.JSON);
    }

    static SoundEvent event(String id, Category category, Priority priority, String... tags) {
        return at(new Anchor(AnchorType.SCENE_START, null), id, category, priority, tags);
    }

    static SoundEvent at(Anchor anchor, String id, Category category, Priority priority, String... tags) {
        return new SoundEvent(id, category, "action " + id, "playful", List.of(tags), anchor, 0, null, null, priority,
                DynamicScenePlan.Portrayal.STYLISTIC);
    }

    @SafeVarargs
    static DynamicScenePlan plan(List<SoundEvent>... scenes) {
        var list = new ArrayList<DynamicScenePlan.Scene>();
        for (int i = 0; i < scenes.length; i++) {
            list.add(new DynamicScenePlan.Scene("s" + (i + 1), List.of("seg" + (i + 1)), 8_000, Media.IMAGE, List.of(),
                    false, Priority.NORMAL, scenes[i]));
        }
        return new DynamicScenePlan(1, list);
    }

    static List<CueSheet.SceneAudio> inputs(DynamicScenePlan plan, Map<String, Integer> sceneMs,
            Map<String, int[]> segmentsMs) {
        return AudioReadiness.scenes(plan, Collections.nCopies(plan.scenes().size(), STATIC), MUSIC, CHANNEL_AUDIO,
                sceneMs, segmentsMs);
    }

    static String check(DynamicScenePlan plan, AudioLibrary.Loaded lib) {
        return AudioReadiness.problem(inputs(plan, Map.of(), Map.of()), lib);
    }

    /** The cue inputs RENDER builds for a laid-out timeline: same mood function, real shot plans. */
    static List<CueSheet.SceneAudio> renderInputs(DynamicScenePlan plan, List<Shots.Plan> shots) {
        var scenes = new ArrayList<CueSheet.SceneAudio>();
        for (int i = 0; i < shots.size(); i++) {
            scenes.add(new CueSheet.SceneAudio(shots.get(i), CueSheet.withChannelMood(plan.scenes().get(i).soundEvents(),
                    MUSIC, CHANNEL_AUDIO), Map.of(), null, "a".repeat(64)));
        }
        return scenes;
    }

    static boolean renderWaitsOnMissingSound(CueSheet.Resolution cues) {
        return cues.cues().stream().anyMatch(c -> c.basis() == CueSheet.Basis.NO_SOUND
                && c.status() == CueSheet.Status.NEEDS_REVIEW);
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
        assertThat(check(plan, lib)).isNull();
    }

    @Test
    void aCriticalSoundWithoutTagOverlapOrCategoryBlocks() throws Exception {
        var lib = library(dir.resolve("tags"), bgm, boing, hit);
        assertThat(check(plan(List.of(event("pop", Category.COMEDY_SFX, Priority.CRITICAL, "honk"))), lib))
                .isEqualTo(AudioReadiness.CRITICAL_MISSING);
        assertThat(check(plan(List.of(event("step", Category.FOLEY, Priority.CRITICAL, "impact"))), lib))
                .isEqualTo(AudioReadiness.CRITICAL_MISSING);
        // a non-critical miss is omitted at RENDER and does not block
        assertThat(check(plan(List.of(event("step", Category.FOLEY, Priority.NORMAL, "impact"))), lib)).isNull();
    }

    @Test
    void effectsAreNotRepeatedWithinAVideoAndShortEffectsMustLoop() throws Exception {
        var lib = library(dir.resolve("reuse"), bgm, boing, new Entry("sfx-tick", "SFX", "click", 200, false, true));
        // RENDER never places the same effect twice in one video (beds may repeat)
        var twice = plan(List.of(event("a", Category.COMEDY_SFX, Priority.NORMAL, "boing")),
                List.of(event("b", Category.COMEDY_SFX, Priority.CRITICAL, "boing")));
        assertThat(check(twice, lib)).isEqualTo(AudioReadiness.CRITICAL_MISSING);
        // an effect shorter than RENDER's 400 ms minimum is eligible only when loopable
        var tick = plan(List.of(event("t", Category.SFX, Priority.CRITICAL, "click")));
        assertThat(check(tick, lib)).isEqualTo(AudioReadiness.CRITICAL_MISSING);
        var looped = library(dir.resolve("loop"), new Entry("sfx-tick", "SFX", "click", 200, true, true));
        assertThat(check(tick, looped)).isNull();
    }

    @Test
    void unverifiedRightsAndChangedFilesAreRejected() throws Exception {
        assertThatThrownBy(() -> library(dir.resolve("rights"), new Entry("sfx-hit", "SFX", "impact", 500, false, false)))
                .isInstanceOfSatisfying(MediaFailure.class, f -> assertThat(f.code()).isEqualTo("MEDIA_AUDIO_RIGHTS"));
        var lib = library(dir.resolve("hash"), bgm, hit);
        Files.write(dir.resolve("hash").resolve("sfx-hit.wav"), wav(501));
        var plan = plan(List.of(event("bang", Category.SFX, Priority.CRITICAL, "impact")));
        assertThat(check(plan, lib)).isEqualTo("MEDIA_AUDIO_INTEGRITY");
        // a selected non-critical sound would also fail RENDER's read, so it is verified too
        var optional = plan(List.of(event("bang", Category.SFX, Priority.OPTIONAL, "impact")));
        assertThat(check(optional, lib)).isEqualTo("MEDIA_AUDIO_INTEGRITY");
    }

    /**
     * AP-R01 (Codex repro): two critical cues in one scene compete for the same effect. RENDER ranks a tie with the
     * channel mood first, so "cartoon" takes the cinematic boing and the later "boing" cue has nothing left. The
     * previous precheck ranked with the raw event mood, picked the neutral sound first and passed.
     */
    @Test
    void channelMoodDecidesWhichCriticalCueGetsTheSharedEffectExactlyAsRender() throws Exception {
        var lib = library(dir.resolve("mood"),
                new Entry("a-comic", "COMEDY_SFX", "cartoon", 800, false, true, "neutral"),
                new Entry("b-boing", "COMEDY_SFX", "cartoon,boing", 800, false, true, "cinematic"));
        var plan = plan(List.of(event("first", Category.COMEDY_SFX, Priority.CRITICAL, "cartoon"),
                event("second", Category.COMEDY_SFX, Priority.CRITICAL, "boing")));
        var shots = List.of(new Shots.Plan("s1", Shots.Kind.STILL, STATIC, 0, 8_000, 0, 1.0, 0, 0, 0, null));

        var render = CueSheet.resolve(renderInputs(plan, shots), Map.of(), lib.library(), Set.of());
        assertThat(render.cues()).extracting(CueSheet.Cue::soundId).containsExactly("b-boing", null);
        assertThat(renderWaitsOnMissingSound(render)).isTrue();
        // the raw event mood (the previous precheck input) would have assigned both and passed
        var raw = CueSheet.resolve(List.of(new CueSheet.SceneAudio(shots.getFirst(),
                plan.scenes().getFirst().soundEvents(), Map.of(), null, "a".repeat(64))), Map.of(), lib.library(), Set.of());
        assertThat(raw.cues()).extracting(CueSheet.Cue::soundId).containsExactly("a-comic", "b-boing");

        assertThat(AudioReadiness.resolution(inputs(plan, Map.of(), Map.of()), lib.library()).cues())
                .extracting(CueSheet.Cue::soundId).containsExactly("b-boing", null);
        assertThat(check(plan, lib)).isEqualTo(AudioReadiness.CRITICAL_MISSING);

        // with a second boing both critical cues get distinct sounds, the same ones RENDER uses
        var enough = library(dir.resolve("mood2"),
                new Entry("a-comic", "COMEDY_SFX", "cartoon", 800, false, true, "neutral"),
                new Entry("b-boing", "COMEDY_SFX", "cartoon,boing", 800, false, true, "cinematic"),
                new Entry("c-boing", "COMEDY_SFX", "boing", 800, false, true, "cinematic"));
        var renderOk = CueSheet.resolve(renderInputs(plan, shots), Map.of(), enough.library(), Set.of());
        assertThat(renderOk.cues()).extracting(CueSheet.Cue::soundId).containsExactly("b-boing", "c-boing");
        assertThat(AudioReadiness.resolution(inputs(plan, Map.of(), Map.of()), enough.library()).cues())
                .extracting(CueSheet.Cue::soundId).containsExactlyElementsOf(
                        renderOk.cues().stream().map(CueSheet.Cue::soundId).toList());
        assertThat(check(plan, enough)).isNull();
    }

    @Test
    void verdictAndSelectionMatchRenderForConfirmedAnchors() throws Exception {
        var lib = library(dir.resolve("compat"), bgm, boing, hit);
        var plan = plan(List.of(event("bed", Category.BGM, Priority.NORMAL, "bright"),
                event("pop", Category.COMEDY_SFX, Priority.CRITICAL, "boing")),
                List.of(event("bang", Category.SFX, Priority.CRITICAL, "impact"),
                        event("pop2", Category.COMEDY_SFX, Priority.NORMAL, "boing")));
        var shots = List.of(new Shots.Plan("s1", Shots.Kind.STILL, STATIC, 0, 8_000, 0, 1.0, 0, 0, 0, null),
                new Shots.Plan("s2", Shots.Kind.STILL, STATIC, 8_000, 8_000, 0, 1.0, 0, 0, 0, null));
        var render = CueSheet.resolve(renderInputs(plan, shots), Map.of(), lib.library(), Set.of());
        assertThat(renderWaitsOnMissingSound(render)).isFalse();
        assertThat(AudioReadiness.resolution(inputs(plan, Map.of(), Map.of()), lib.library()).cues())
                .extracting(CueSheet.Cue::soundId)
                .containsExactlyElementsOf(render.cues().stream().map(CueSheet.Cue::soundId).toList());
        assertThat(check(plan, lib)).isNull();

        // remove the only impact effect: RENDER would wait on a missing critical sound, the precheck blocks first
        var without = library(dir.resolve("compat2"), bgm, boing);
        assertThat(renderWaitsOnMissingSound(CueSheet.resolve(renderInputs(plan, shots), Map.of(), without.library(),
                Set.of()))).isTrue();
        assertThat(check(plan, without)).isEqualTo(AudioReadiness.CRITICAL_MISSING);
    }

    /**
     * A cue only the final picture can confirm (on-screen action) is placed for this check, the way RENDER places a
     * reviewed cue, so it can use up the sound a later critical cue needs. The precheck therefore never passes a plan
     * that RENDER would block once the cue is confirmed.
     */
    @Test
    void cuesTheFinalPictureMustConfirmStillReserveTheirSound() throws Exception {
        var lib = library(dir.resolve("screen"), bgm, boing);
        var screen = new Anchor(AnchorType.SCREEN_EVENT, "impact");
        var plan = plan(List.of(at(screen, "splat", Category.COMEDY_SFX, Priority.NORMAL, "boing")),
                List.of(event("pop", Category.COMEDY_SFX, Priority.CRITICAL, "boing")));
        var cues = AudioReadiness.resolution(inputs(plan, Map.of(), Map.of()), lib.library());
        assertThat(cues.cues()).extracting(CueSheet.Cue::soundId).containsExactly("sfx-boing", null);
        assertThat(check(plan, lib)).isEqualTo(AudioReadiness.CRITICAL_MISSING);
        // the same cues, confirmed by the cue review at RENDER, block there too
        var shots = List.of(new Shots.Plan("s1", Shots.Kind.STILL, STATIC, 0, 8_000, 0, 1.0, 0, 0, 0, null),
                new Shots.Plan("s2", Shots.Kind.STILL, STATIC, 8_000, 8_000, 0, 1.0, 0, 0, 0, null));
        var reviewed = CueSheet.resolve(renderInputs(plan, shots), Map.of("s1/splat", 1_000), lib.library(), Set.of());
        assertThat(renderWaitsOnMissingSound(reviewed)).isTrue();
    }

    /**
     * AP-R03: before IMAGE the check lays the cues on the measured narration timeline, as RENDER does: measured scene
     * starts and lengths, measured segment ranges for segment anchors, and the measured bed length.
     */
    @Test
    void measuredNarrationTimelineIsWhatTheCheckResolves() throws Exception {
        var lib = library(dir.resolve("measured"), bgm, boing, hit);
        var plan = plan(List.of(event("bed", Category.BGM, Priority.CRITICAL, "x"),
                at(new Anchor(AnchorType.SEGMENT, "seg1"), "pop", Category.COMEDY_SFX, Priority.CRITICAL, "boing")),
                List.of(event("bang", Category.SFX, Priority.CRITICAL, "impact"),
                        event("bed2", Category.BGM, Priority.CRITICAL, "y")));

        // before narration: estimates (8 s each), the segment moment is not known yet and is placed at scene start
        var estimated = AudioReadiness.resolution(inputs(plan, Map.of(), Map.of()), lib.library());
        assertThat(cue(estimated, "s1/bed").durationMs()).isEqualTo(8_000);
        assertThat(cue(estimated, "s1/pop").startMs()).isZero();
        assertThat(cue(estimated, "s1/pop").basis()).isEqualTo(CueSheet.Basis.USER);
        assertThat(cue(estimated, "s2/bang").startMs()).isEqualTo(8_000);

        // before images: measured lengths 21.4 s and 19.6 s, and the measured segment range of seg1
        var measuredMs = Map.of("s1", 21_400, "s2", 19_600);
        var ranges = Map.of("seg1", new int[] {300, 21_400}, "seg2", new int[] {21_400, 41_000});
        var measured = AudioReadiness.resolution(inputs(plan, measuredMs, ranges), lib.library());
        assertThat(cue(measured, "s1/bed").durationMs()).isEqualTo(21_400);
        assertThat(cue(measured, "s1/pop").startMs()).isEqualTo(300);
        assertThat(cue(measured, "s1/pop").basis()).isEqualTo(CueSheet.Basis.EDIT);
        assertThat(cue(measured, "s2/bang").startMs()).isEqualTo(21_400);
        assertThat(cue(measured, "s2/bed2").durationMs()).isEqualTo(19_600);

        // RENDER over the same measured timeline resolves the identical cue sheet
        var shots = List.of(new Shots.Plan("s1", Shots.Kind.STILL, STATIC, 0, 21_400, 0, 1.0, 0, 0, 0, null),
                new Shots.Plan("s2", Shots.Kind.STILL, STATIC, 21_400, 19_600, 0, 1.0, 0, 0, 0, null));
        var renderScenes = new ArrayList<CueSheet.SceneAudio>();
        for (int i = 0; i < 2; i++) {
            renderScenes.add(new CueSheet.SceneAudio(shots.get(i), CueSheet.withChannelMood(
                    plan.scenes().get(i).soundEvents(), MUSIC, CHANNEL_AUDIO),
                    Map.of("seg" + (i + 1), ranges.get("seg" + (i + 1))), null, null));
        }
        assertThat(CueSheet.resolve(renderScenes, Map.of(), lib.library(), Set.of()).cues())
                .isEqualTo(measured.cues());
        assertThat(AudioReadiness.problem(inputs(plan, measuredMs, ranges), lib)).isNull();
    }

    /**
     * AP-R03: a measured scene RENDER cannot lay out (shorter than a shot's 500 ms minimum) stops images before any
     * spend, while the same plan's estimate alone does not block narration.
     */
    @Test
    void aMeasuredSceneRenderCannotLayOutBlocksBeforeImages() throws Exception {
        var lib = library(dir.resolve("short"), bgm, boing, hit);
        var plan = plan(List.of(event("pop", Category.COMEDY_SFX, Priority.CRITICAL, "boing")),
                List.of(event("bang", Category.SFX, Priority.CRITICAL, "impact")));
        assertThat(check(plan, lib)).isNull();
        assertThatThrownBy(() -> AudioReadiness.problem(inputs(plan, Map.of("s1", 420, "s2", 9_000), Map.of()), lib))
                .isInstanceOfSatisfying(MediaFailure.class, f -> assertThat(f.code()).isEqualTo("MEDIA_SHOT_INVALID"));
    }

    @Test
    void theEffectChoiceDoesNotDependOnSceneLengthUnderTheCurrentContract() throws Exception {
        var lib = library(dir.resolve("lengths"), bgm, boing, hit);
        var plan = plan(List.of(event("bed", Category.BGM, Priority.CRITICAL, "x"),
                event("pop", Category.COMEDY_SFX, Priority.CRITICAL, "boing")),
                List.of(event("bang", Category.SFX, Priority.CRITICAL, "impact")));
        for (int ms : new int[] {500, 8_000, 30_000}) {
            var cues = AudioReadiness.resolution(inputs(plan, Map.of("s1", ms, "s2", ms), Map.of()), lib.library());
            assertThat(cues.cues()).as("scene %d ms", ms).extracting(CueSheet.Cue::soundId)
                    .containsExactly("bgm-a", "sfx-boing", "sfx-hit");
        }
    }

    static CueSheet.Cue cue(CueSheet.Resolution resolution, String key) {
        return resolution.cues().stream().filter(c -> c.key().equals(key)).findFirst().orElseThrow();
    }
}
