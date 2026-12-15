package com.aistudio.production.media.product;

import com.aistudio.production.edit.EditInput;
import com.aistudio.production.edit.EditPlan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import com.aistudio.production.contract.DynamicScenePlan.Anchor;
import com.aistudio.production.contract.DynamicScenePlan.AnchorType;
import com.aistudio.production.contract.DynamicScenePlan.Category;
import com.aistudio.production.contract.DynamicScenePlan.Media;
import com.aistudio.production.contract.DynamicScenePlan.Portrayal;
import com.aistudio.production.contract.DynamicScenePlan.Priority;
import com.aistudio.production.contract.DynamicScenePlan.SoundEvent;
import com.aistudio.production.contract.MediaProcessRunner.Scratch;
import com.aistudio.production.contract.MediaProcessRunner;
import com.aistudio.production.media.process.ProtectedRenderFixture;

/**
 * Mixed real-media render with a locally installed FFmpeg: supplier-style clips (one with a hard on-screen event and
 * a loud source tone), a procedural keyed-sprite shot and camera-moved stills, assembled with transitions, mixed
 * with narration, ducked beds, PTS-placed effects and an intentional silence. Requires AI_STUDIO_TEST_FFMPEG_DIR;
 * skipped otherwise. AI_STUDIO_TEST_MEDIA_OUT keeps the MP4 for listening and viewing.
 */
@Tag("media")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RealComposerFfmpegTest {

    Path temp;
    Path ffmpeg;
    Path fixtures;
    MediaTools tools;
    RealComposer composer;
    MediaProcessRunner runner;
    AudioLibrary.Loaded library;
    byte[] still;
    byte[] sprite;
    byte[] eventClip;
    byte[] plainClip;
    byte[] staticClip;
    byte[] brightnessClip;
    byte[] cameraClip;
    byte[] zoomClip;
    byte[] narration;

    @BeforeAll
    void fixtures(@TempDir Path dir0) throws Exception {
        temp = dir0;
        String dir = System.getenv("AI_STUDIO_TEST_FFMPEG_DIR");
        assumeTrue(dir != null, "real FFmpeg media environment not configured");
        ffmpeg = Path.of(dir);
        fixtures = Files.createDirectories(temp.resolve("fixtures"));
        still = generate("still.png", "-f", "lavfi", "-i", "testsrc2=s=720x1280:d=1", "-frames:v", "1");
        sprite = generate("sprite.png", "-f", "lavfi", "-i",
                "color=c=0x00FF00:s=400x400:d=1,drawbox=x=90:y=90:w=220:h=220:color=red:t=fill", "-frames:v", "1");
        // A patterned object moves against fixed background references starting at 2.5 s.
        // the clip carries a loud 7 kHz tone that must never reach the final mix
        eventClip = generate("event.mp4", "-f", "lavfi", "-i",
                "color=c=gray:s=720x1280:r=30:d=5,drawgrid=w=71:h=71:t=7:c=white[bg];"
                        + "color=c=navy:s=240x240:r=30:d=5,drawgrid=w=57:h=57:t=12:c=yellow[b];"
                        + "[bg][b]overlay=x='180+min(max(t-2.5\\,0)\\,0.5)*220':y=530:eval=frame",
                "-f", "lavfi", "-i", "sine=f=7000:r=48000:d=5", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac",
                "-shortest");
        plainClip = generate("plain.mp4", "-f", "lavfi", "-i",
                "color=c=teal:s=720x1280:r=30:d=5[bg];"
                        + "color=c=navy:s=240x240:r=30:d=5,drawgrid=w=57:h=57:t=12:c=yellow[b];"
                        + "[bg][b]overlay=x='150+mod(t*150\\,150)':y=530:eval=frame",
                "-c:v", "libx264", "-pix_fmt", "yuv420p");
        staticClip = generate("static.mp4", "-f", "lavfi", "-i", "color=c=blue:s=720x1280:r=30:d=5",
                "-c:v", "libx264", "-pix_fmt", "yuv420p");
        brightnessClip = generate("brightness.mp4", "-f", "lavfi", "-i",
                "color=gray:s=720x1280:r=30:d=2,drawgrid=w=71:h=71:t=7:c=white,"
                        + "eq=brightness='0.28*sin(t*7)':eval=frame", "-c:v", "libx264", "-pix_fmt", "yuv420p");
        cameraClip = generate("camera.mp4", "-f", "lavfi", "-i",
                "color=gray:s=980x1600:r=30:d=3,drawgrid=w=71:h=58:t=7:c=white,"
                        + "crop=900:1600:x='40+38*sin(t*10)':y=0,"
                        + "zoompan=z='1.1+on/900':x='iw/2-iw/zoom/2':y='ih/2-ih/zoom/2':d=1:s=720x1280:fps=30",
                "-c:v", "libx264", "-pix_fmt", "yuv420p");
        zoomClip = generate("zoom.mp4", "-f", "lavfi", "-i",
                "color=gray:s=980x1600:r=30:d=2,drawgrid=w=71:h=58:t=7:c=white,"
                        + "zoompan=z='1+on/200':x='iw/2-iw/zoom/2':y='ih/2-ih/zoom/2':d=1:s=720x1280:fps=30",
                "-c:v", "libx264", "-pix_fmt", "yuv420p");
        narration = generate("narration.wav", "-f", "lavfi", "-i",
                "aevalsrc=0.5*sin(2*PI*220*t)*(0.6+0.4*sin(2*PI*0.7*t)):s=48000:d=42", "-ac", "1", "-c:a", "pcm_s16le");
        Path lib = Files.createDirectories(temp.resolve("library"));
        List<String> entries = new ArrayList<>();
        entries.add(sound(lib, "bgm-bright", "BGM", "bright,comedy", "playful", true,
                "aevalsrc=0.3*sin(2*PI*330*t)+0.3*sin(2*PI*440*t):s=48000:d=20"));
        entries.add(sound(lib, "amb-room", "AMBIENCE", "room,space", "calm", true, "anoisesrc=color=brown:a=0.3:r=48000:d=10"));
        entries.add(sound(lib, "foley-thud", "FOLEY", "impact,thud", "", false,
                "aevalsrc=0.9*sin(2*PI*80*t)*exp(-8*t):s=48000:d=0.5"));
        entries.add(sound(lib, "sfx-boing", "COMEDY_SFX", "boing,comedy", "", false,
                "aevalsrc=0.8*sin(2*PI*(200+600*t)*t)*exp(-3*t):s=48000:d=0.8"));
        entries.add(sound(lib, "sfx-whoosh", "TRANSITION_SFX", "whoosh", "", false,
                "anoisesrc=color=brown:a=0.6:r=48000:d=0.6,afade=t=in:d=0.2,afade=t=out:st=0.3:d=0.3"));
        entries.add(sound(lib, "sfx-hit", "SFX", "impact,flash", "", false,
                "aevalsrc=0.9*sin(2*PI*150*t)*exp(-10*t):s=48000:d=0.4"));
        Files.writeString(lib.resolve("library.json"), "{\"schemaVersion\":1,\"libraryId\":\"it-sfx-1\",\"sounds\":["
                + String.join(",", entries) + "]}");
        library = AudioLibrary.load(lib, ProductTestKit.JSON);
        String keepScratch = System.getenv("AI_STUDIO_TEST_MEDIA_SCRATCH");
        Path scratch = Files.createDirectories(keepScratch != null ? Path.of(keepScratch) : temp.resolve("scratch"));
        if ("true".equals(System.getenv("AI_STUDIO_TEST_PROTECTED_MEDIA"))) {
            assertThat(keepScratch).as("AI_STUDIO_TEST_MEDIA_SCRATCH must name a dedicated protected scratch volume")
                    .isNotBlank();
            runner = ProtectedRenderFixture.windows(ffmpeg, scratch,
                    Files.createDirectory(temp.resolve("workspace")), Path.of(System.getenv("AI_STUDIO_TEST_FONT")));
            assertThat(runner.ready()).as("Windows media process protection").isTrue();
        } else {
            runner = ProductTestKit.directRunner(ffmpeg, scratch);
        }
        tools = MediaTools.open(runner, new Scratch(1, 1, 1), () -> false);
        composer = new RealComposer(tools, ProductTestKit.JSON);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void rendersALandscapeAnimationWithOrWithoutAConfirmedActionSound(boolean withSound) {
        var tools = MediaTools.open(runner, new Scratch(1, withSound ? 2 : 3, 1), () -> false);
        var composer = new RealComposer(tools, ProductTestKit.JSON);
        var format = new RealComposer.Format(640, 360, 30);
        var opening = new EditInput.Shot("opening", 0, 48, 0, 0, 150);
        var outro = new EditInput.Shot("outro", 48, 84, 0, 0, 150);
        var thud = library.library().sounds().stream().filter(sound -> sound.id().equals("foley-thud"))
                .findFirst().orElseThrow();
        String inputHash = FixtureCatalog.sha256(new byte[]{1});
        var editInput = new EditInput(inputHash, List.of(opening, outro),
                withSound ? List.of(new EditInput.Event("impact", "opening", 78, EditInput.EventStatus.CONFIRMED, true))
                        : List.of(),
                List.of(new EditInput.Sound(thud.id(), thud.sha256(), EditPlan.Kind.FOLEY, 0L, 24_000, -12, 0)),
                Map.of("impact", List.of(thud.id())), 84L * EditInput.SAMPLES_PER_FRAME);
        var plan = new EditPlan(EditPlan.SCHEMA, 1, 1, inputHash, List.of(
                new EditPlan.ShotEdit("opening", 48, EditPlan.ColorPreset.NONE, EditPlan.Framing.PUSH_IN_SLIGHT,
                        EditPlan.TransitionShape.CUT, "Keep the action in frame"),
                new EditPlan.ShotEdit("outro", 0, EditPlan.ColorPreset.NONE, EditPlan.Framing.FULL,
                        EditPlan.TransitionShape.CUT, "Show the resolution")),
                withSound ? List.of(new EditPlan.SoundEdit(EditPlan.Kind.FOLEY, thud.id(), "impact", null, 0,
                        12_000, -3, 0, false, "Mark the confirmed hit")) : List.of(),
                new EditPlan.Mix(List.of(), EditPlan.Ducking.STANDARD, List.of()));
        var output = composer.composeAnimation(1, 1, Map.of("opening", eventClip, "outro", plainClip),
                editInput, plan, withSound ? library : null, format);
        var loudness = ProductTestKit.JSON.valueToTree(output.report()).path("loudness");
        assertThat(loudness.path("layers").asInt()).isEqualTo(withSound ? 1 : 0);
        assertThat(loudness.path("normalization").asString().equals("SILENCE")).isEqualTo(!withSound);
        assertThat(tools.exists(RealComposer.NARRATION)).isFalse();
        assertThat(output.report()).containsEntry("frames", 84).containsEntry("durationMs", 2800);
        assertThat(ProductTestKit.JSON.valueToTree(output.report()).path("probe").path("video").asString())
                .isEqualTo("h264 640x360 30/1 yuv420p");
        assertThat(composer.frames(RealComposer.OUTPUT)).isEqualTo(84);
    }

    @Test
    void motionProbeSeparatesSubjectMotionFromAStaticClipAndFindsTheEvent() {
        var event = composer.probe("probe-event.mp4", eventClip, null);
        assertThat(event.motion()).isTrue();
        assertThat(event.confidentPeak()).isTrue();
        assertThat(event.peakMs()).isBetween(2500, 3000);
        var still = composer.probe("probe-static.mp4", staticClip, null);
        assertThat(still.motion()).isFalse();
        assertThat(still.confidentPeak()).isFalse();
    }

    @Test
    void motionAfterTheExclusiveEditCutDoesNotPassQc() {
        var cut = new Shots.Plan("s1", Shots.Kind.CLIP, Direction.parse("", null), 4_000, 2_300,
                2_300, 1.0, 0, 0, 0, null);
        var full = composer.probe("probe-whole-event.mp4", eventClip, null);
        var cropped = composer.probe("probe-event-prefix.mp4", eventClip, cut);
        assertThat(full.motion()).isTrue();
        assertThat(cropped.motion()).isFalse();
        assertThat(RealQc.subjectMotion(new RealQc.SceneEvidence("s1", true, Shots.Kind.CLIP, cropped))).isFalse();
    }

    /** II-RV-01: the clip moves from 2.5 s to 3.0 s; only a cut that shows it counts, and its time is the shot's own. */
    @Test
    void motionOutsideTheExactFramesOfTheEditIsNeverEvidence() {
        var removedTail = composer.probe("exact-tail.mp4", new RealComposer.ExactShot(eventClip, 60, 0, 10));
        var onlyFading = composer.probe("exact-fade.mp4", new RealComposer.ExactShot(eventClip, 74, 0, 16));
        var removedHead = composer.probe("exact-head.mp4", new RealComposer.ExactShot(eventClip, 40, 100, 0));
        for (var probe : List.of(removedTail, onlyFading, removedHead)) {
            assertThat(RealQc.subjectMotion(new RealQc.SceneEvidence("s1", true, Shots.Kind.CLIP, probe))).isFalse();
            assertThat(probe.confidentPeak()).isFalse();
        }
        var whole = composer.probe("exact-whole.mp4", eventClip, (Shots.Plan) null);
        var shown = composer.probe("exact-shown.mp4", new RealComposer.ExactShot(eventClip, 90, 30, 0));
        assertThat(shown.motion()).isTrue();
        assertThat(shown.peakMs()).isCloseTo(whole.peakMs() - 1_000, org.assertj.core.data.Offset.offset(70));
    }

    @Test
    void rejectsGlobalBrightnessAndCameraOnlyMovement() {
        var brightness = composer.probe("probe-light.mp4", brightnessClip, null);
        var camera = composer.probe("probe-camera.mp4", cameraClip, null);
        var zoom = composer.probe("probe-zoom.mp4", zoomClip, null);
        for (var probe : List.of(brightness, camera, zoom)) {
            assertThat(RealQc.subjectMotion(new RealQc.SceneEvidence("s1", true, Shots.Kind.CLIP, probe))).isFalse();
            assertThat(probe.confidentPeak()).isFalse();
        }
    }

    @Test
    void rendersMixedMediaWithPtsCuesAndOnlyTheAppMix() throws Exception {
        var d1 = Direction.parse("[CLOSE_UP][STATIC][FREEZE_HIT][IMPACT_FLASH][T_FLASH] panel bursts in", null);
        var d2 = Direction.parse("[WIDE][PUSH_IN][DROP][T_WHIP] the mug drops", null);
        var d3 = Direction.parse("[TRACK_RIGHT][VIGNETTE][T_FADE]", null);
        var d4 = Direction.parse("[SLOW_MOTION][T_SLIDE]", null);
        var d5 = Direction.parse("[CRASH_ZOOM][COLOR_POP]", null);
        var choices = List.of(
                new MediaPlanner.Choice("s1", Media.IMAGE_TO_VIDEO, 1, 5, 5000, 1.0, 1200, 0, 6200, true, true, null, false),
                new MediaPlanner.Choice("s2", Media.PROCEDURAL_ANIMATION, 2, 0, 0, 1.0, 0, 8000, 8000, true, true, null, false),
                new MediaPlanner.Choice("s3", Media.IMAGE, 1, 0, 0, 1.0, 0, 9000, 9000, false, false, null, false),
                new MediaPlanner.Choice("s4", Media.IMAGE_TO_VIDEO, 1, 5, 5000, 1.7, 0, 0, 8500, true, true, null, false),
                new MediaPlanner.Choice("s5", Media.IMAGE, 1, 0, 0, 1.0, 0, 10300, 10300, false, false, null, false));
        var plans = new ArrayList<>(Shots.timeline(choices, List.of(d1, d2, d3, d4, d5)));
        var probe1 = composer.probe("probe-s1.mp4", eventClip, null);
        var probe4 = composer.probe("probe-s4.mp4", plainClip, null);
        assertThat(probe4.motion()).isFalse();
        plans.set(0, plans.get(0).withHit(probe1.peakMs()));

        var events1 = List.of(event("bgm", Category.BGM, new Anchor(AnchorType.SCENE_START, null), Priority.NORMAL,
                        List.of("comedy"), -18, null),
                event("burst", Category.SFX, new Anchor(AnchorType.SCREEN_EVENT, "burst"), Priority.CRITICAL,
                        List.of("impact"), -6, 400));
        var events2 = List.of(event("thud", Category.FOLEY, new Anchor(AnchorType.SCREEN_EVENT, "impact"),
                        Priority.CRITICAL, List.of("thud"), -6, 500),
                event("whoosh", Category.TRANSITION_SFX, new Anchor(AnchorType.TRANSITION, null), Priority.OPTIONAL,
                        List.of("whoosh"), -12, 600));
        var events3 = List.of(event("room", Category.AMBIENCE, new Anchor(AnchorType.SCENE_START, null), Priority.OPTIONAL,
                List.of("room"), -26, null));
        var events4 = List.of(event("swing", Category.FOLEY, new Anchor(AnchorType.SCREEN_EVENT, "swing"),
                Priority.OPTIONAL, List.of("impact"), -10, 400));
        var events5 = List.of(event("hush", Category.SILENCE, new Anchor(AnchorType.SCENE_START, null), Priority.NORMAL,
                        List.of("pause"), 0, 900),
                event("boing", Category.COMEDY_SFX, new Anchor(AnchorType.SCREEN_EVENT, "zoom"), Priority.CRITICAL,
                        List.of("boing"), -8, 800),
                event("bgm2", Category.BGM, new Anchor(AnchorType.SCENE_START, null), Priority.NORMAL,
                        List.of("comedy"), -18, null));
        List<CueSheet.SceneAudio> audio = List.of(
                new CueSheet.SceneAudio(plans.get(0), events1, Map.of(), probe1, FixtureCatalog.sha256(eventClip)),
                new CueSheet.SceneAudio(plans.get(1), events2, Map.of(), null, FixtureCatalog.sha256(sprite)),
                new CueSheet.SceneAudio(plans.get(2), events3, Map.of(), null, FixtureCatalog.sha256(still)),
                new CueSheet.SceneAudio(plans.get(3), events4, Map.of(), probe4, FixtureCatalog.sha256(plainClip)),
                new CueSheet.SceneAudio(plans.get(4), events5, Map.of(), null, FixtureCatalog.sha256(still)));
        var cues = CueSheet.resolve(audio, Map.of(), library.library(), Set.of());
        assertThat(cues.awaitingReview()).isFalse();
        var byKey = new java.util.HashMap<String, CueSheet.Cue>();
        cues.cues().forEach(c -> byKey.put(c.key(), c));
        // The subject starts moving at 2.5 s. The freeze and its cue share the measured onset.
        assertThat(byKey.get("s1/burst").basis()).isEqualTo(CueSheet.Basis.MOTION_PEAK);
        assertThat(byKey.get("s1/burst").startMs()).isBetween(2400, 2600);
        // the procedural drop lands 700 ms into scene 2 (starts at 6.2 s)
        assertThat(byKey.get("s2/thud").basis()).isEqualTo(CueSheet.Basis.PRESET);
        assertThat(byKey.get("s2/thud").startMs()).isEqualTo(6900);
        // crash zoom of scene 5 at 40 % of the shot
        assertThat(byKey.get("s5/boing").startMs()).isEqualTo(31700 + Math.round(10300 * 0.4f));
        // an optional cue on a continuous-motion clip without a clear peak is omitted, not guessed
        assertThat(byKey.get("s4/swing").status()).isIn(CueSheet.Status.OMITTED, CueSheet.Status.CONFIRMED);
        assertThat(byKey.get("s5/hush").status()).isEqualTo(CueSheet.Status.PLACED);

        var media = List.of(new RealComposer.ShotMedia(plans.get(0), still, null, eventClip),
                new RealComposer.ShotMedia(plans.get(1), still, sprite, null),
                new RealComposer.ShotMedia(plans.get(2), still, null, null),
                new RealComposer.ShotMedia(plans.get(3), still, null, plainClip),
                new RealComposer.ShotMedia(plans.get(4), still, null, null));
        var output = composer.compose(media, narration, cues, library);
        assertThat(output.report().get("durationMs")).isEqualTo(42000);
        assertThat(output.report().get("subtitles")).isEqualTo("OFF");
        var evidence = List.of(new RealQc.SceneEvidence("s1", true, Shots.Kind.CLIP, probe1),
                new RealQc.SceneEvidence("s2", true, Shots.Kind.SPRITE, null),
                new RealQc.SceneEvidence("s3", false, Shots.Kind.STILL, null),
                new RealQc.SceneEvidence("s4", true, Shots.Kind.CLIP, probe4),
                new RealQc.SceneEvidence("s5", false, Shots.Kind.STILL, null));
        assertThat(RealQc.check(tools, composer, RealComposer.OUTPUT, 42000, evidence, cues).failures())
                .containsExactly("QC_SUBJECT_MOTION_MISSING:s4");
        var qc = RealQc.check(tools, composer, RealComposer.OUTPUT, 42000, evidence, cues, Set.of("s4"));
        assertThat(qc.measurements().get("manuallyApprovedMotion")).isEqualTo(List.of("s4"));
        assertThat(RealQc.check(tools, composer, RealComposer.OUTPUT, 39000, evidence, cues, Set.of("s4")).failures())
                .contains("QC_DURATION_OUT_OF_RANGE", "QC_OUTPUT_SPEC");
        assertThat(qc.failures()).isEmpty();
        assertThat(qc.pass()).isTrue();
        assertThat((Double) qc.measurements().get("integratedLufs")).isBetween(-18.0, -14.0);
        var stillAsMotion = new ArrayList<>(evidence);
        stillAsMotion.set(2, new RealQc.SceneEvidence("s3", true, Shots.Kind.STILL, null));
        assertThat(RealQc.check(tools, composer, RealComposer.OUTPUT, 42000, stillAsMotion, cues, Set.of("s3", "s4")).failures())
                .containsExactly("QC_SUBJECT_MOTION_MISSING:s3");
        Path mp4 = temp.resolve("final.mp4");
        Files.write(mp4, output.mp4());

        // decoded AAC loudness and true peak of the delivered file
        String ebur = run("-hide_banner", "-nostats", "-i", mp4.toString(), "-af", "ebur128=peak=true", "-f", "null", "-");
        double integrated = last(ebur, "I:\\s+(-?[0-9.]+) LUFS");
        double peak = last(ebur, "Peak:\\s+(-?[0-9.]+) dBFS");
        assertThat(integrated).isBetween(-18.0, -14.0);
        assertThat(peak).isLessThanOrEqualTo(-1.0);
        // the supplier clip's 7 kHz tone is not in the mix
        String band = run("-hide_banner", "-nostats", "-i", mp4.toString(), "-af",
                "bandpass=f=7000:width_type=q:w=20,astats=metadata=0:reset=0", "-f", "null", "-");
        assertThat(last(band, "RMS level dB:\\s+(-?[0-9.]+|-inf)")).isLessThan(-50.0);

        String keep = System.getenv("AI_STUDIO_TEST_MEDIA_OUT");
        if (keep != null) {
            Path out = Files.createDirectories(Path.of(keep, "real-composer"));
            Files.write(out.resolve("mixed.mp4"), output.mp4());
            Files.writeString(out.resolve("report.json"), ProductTestKit.JSON.writeValueAsString(output.report()));
        }
    }

    @Test
    void criticalCueWithoutConfirmedPictureWaitsAndAUserPositionResolvesIt() {
        var d = Direction.parse("[STATIC]", null);
        var plan = new Shots.Plan("s1", Shots.Kind.CLIP, d, 0, 5000, 5000, 1.0, 0, 0, 0, null);
        var weak = new MotionProbe.Result(150, 0.2, 0.4, 1200, false, false);
        var event = event("hit", Category.SFX, new Anchor(AnchorType.SCREEN_EVENT, "hit"), Priority.CRITICAL,
                List.of("impact"), -8, 400);
        var scene = List.of(new CueSheet.SceneAudio(plan, List.of(event), Map.of(), weak, "a".repeat(64)));
        var waiting = CueSheet.resolve(scene, Map.of(), library.library(), Set.of());
        assertThat(waiting.awaitingReview()).isTrue();
        assertThat(waiting.cues().getFirst().status()).isEqualTo(CueSheet.Status.NEEDS_REVIEW);
        assertThatThrownBy(() -> composer.compose(List.of(new RealComposer.ShotMedia(plan, still, null, staticClip)),
                narration, waiting, library)).isInstanceOfSatisfying(MediaFailure.class,
                        e -> assertThat(e.code()).isEqualTo("MEDIA_CUE_REVIEW_REQUIRED"));
        var adjusted = CueSheet.resolve(scene, Map.of("s1/hit", 1800), library.library(), Set.of());
        assertThat(adjusted.awaitingReview()).isFalse();
        assertThat(adjusted.cues().getFirst().basis()).isEqualTo(CueSheet.Basis.USER);
        assertThat(adjusted.cues().getFirst().startMs()).isEqualTo(1800);
        assertThat(adjusted.sha256()).isNotEqualTo(waiting.sha256());
        var otherClip = CueSheet.resolve(List.of(new CueSheet.SceneAudio(plan, List.of(event), Map.of(), weak,
                "b".repeat(64))), Map.of("s1/hit", 1800), library.library(), Set.of());
        assertThat(otherClip.sha256()).isNotEqualTo(adjusted.sha256());
        assertThatThrownBy(() -> CueSheet.resolve(scene, Map.of("s1/hit", 9000), library.library(), Set.of()))
                .isInstanceOf(MediaFailure.class);
    }

    @Test
    void libraryRejectsUnverifiedRightsAndHashDrift() throws IOException {
        Path bad = Files.createDirectories(temp.resolve("bad-library"));
        Files.write(bad.resolve("x.wav"), Files.readAllBytes(fixtures.resolve("narration.wav")));
        String sha = FixtureCatalog.sha256(Files.readAllBytes(bad.resolve("x.wav")));
        long bytes = Files.size(bad.resolve("x.wav"));
        String entry = "{\"id\":\"x\",\"category\":\"SFX\",\"tags\":[\"x\"],\"mood\":\"\",\"durationMs\":1000,"
                + "\"loopable\":false,\"file\":\"x.wav\",\"sha256\":\"" + sha + "\",\"bytes\":" + bytes
                + ",\"sourceUrl\":\"https://example.org/x\",\"editAllowed\":true,\"attribution\":\"\",\"rights\":"
                + rights(false) + "}";
        Files.writeString(bad.resolve("library.json"),
                "{\"schemaVersion\":1,\"libraryId\":\"bad\",\"sounds\":[" + entry + "]}");
        assertThatThrownBy(() -> AudioLibrary.load(bad, ProductTestKit.JSON)).isInstanceOfSatisfying(MediaFailure.class,
                e -> assertThat(e.code()).isEqualTo("MEDIA_AUDIO_RIGHTS"));
        var sound = library.library().sounds().getFirst();
        Path file = library.directory().resolve(sound.file());
        byte[] original = Files.readAllBytes(file);
        try {
            byte[] tampered = original.clone();
            tampered[tampered.length - 1] ^= 1;
            Files.write(file, tampered);
            assertThatThrownBy(() -> library.read(sound)).isInstanceOfSatisfying(MediaFailure.class,
                    e -> assertThat(e.code()).isEqualTo("MEDIA_AUDIO_INTEGRITY"));
        } finally {
            Files.write(file, original);
        }
    }

    static SoundEvent event(String id, Category category, Anchor anchor, Priority priority, List<String> tags,
            int gain, Integer duration) {
        return new SoundEvent(id, category, "action " + id, "playful", tags, anchor, 0, duration, gain, priority,
                Portrayal.STYLISTIC);
    }

    static String rights(boolean commercial) {
        return "{\"source\":\"synthetic test tone\",\"provider\":\"ai-studio test\",\"license\":\"CC0-1.0\","
                + "\"evidenceRef\":\"generated in test\",\"verifiedBy\":\"test\",\"verifiedAt\":\"2026-11-29T00:00:00Z\","
                + "\"commercialUse\":" + commercial + ",\"publish\":true,\"redistribution\":true,\"conditions\":\"\"}";
    }

    private String sound(Path lib, String id, String category, String tags, String mood, boolean loop, String source)
            throws Exception {
        String file = id + ".wav";
        run("-y", "-f", "lavfi", "-i", source, "-ac", "2", "-ar", "48000", "-c:a", "pcm_s16le", lib.resolve(file).toString());
        byte[] bytes = Files.readAllBytes(lib.resolve(file));
        long frames = (bytes.length - 44) / 4;
        int ms = (int) (frames * 1000 / 48000);
        StringBuilder tagJson = new StringBuilder();
        for (String t : tags.split(",")) {
            tagJson.append(tagJson.isEmpty() ? "" : ",").append('"').append(t).append('"');
        }
        return "{\"id\":\"" + id + "\",\"category\":\"" + category + "\",\"tags\":[" + tagJson + "],\"mood\":\"" + mood
                + "\",\"durationMs\":" + ms + ",\"loopable\":" + loop + ",\"file\":\"" + file + "\",\"sha256\":\""
                + FixtureCatalog.sha256(bytes) + "\",\"bytes\":" + bytes.length
                + ",\"sourceUrl\":\"https://example.org/" + id + "\",\"editAllowed\":true,\"attribution\":\"\","
                + "\"rights\":" + rights(true) + "}";
    }

    private byte[] generate(String name, String... args) throws Exception {
        List<String> all = new ArrayList<>(List.of("-y"));
        all.addAll(List.of(args));
        all.add(fixtures.resolve(name).toString());
        run(all.toArray(String[]::new));
        return Files.readAllBytes(fixtures.resolve(name));
    }

    private String run(String... args) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(ffmpeg.resolve("ffmpeg.exe").toString());
        command.add("-nostdin");
        command.addAll(List.of(args));
        Path log = Files.createTempFile(temp, "ff-", ".log");
        Process p = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        assertThat(p.waitFor(5, TimeUnit.MINUTES)).isTrue();
        String output = Files.readString(log, StandardCharsets.UTF_8);
        assertThat(p.exitValue()).as(output).isZero();
        return output;
    }

    private static double last(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        String value = null;
        while (m.find()) {
            value = m.group(1);
        }
        assertThat(value).as("pattern " + regex).isNotNull();
        return "-inf".equals(value) ? Double.NEGATIVE_INFINITY : Double.parseDouble(value);
    }
}
