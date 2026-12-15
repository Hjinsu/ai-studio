package com.aistudio.production.media.product;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.aistudio.production.contract.DynamicScenePlan.Category;
import com.aistudio.production.contract.MediaProcessRunner.Purpose;

import com.aistudio.production.edit.EditInput;
import com.aistudio.production.edit.EditPlan;
import com.aistudio.production.edit.EditPlanValidator;
import com.aistudio.production.edit.EditTimeline;
import com.aistudio.production.contract.PlanningJson;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Real-media composition with the shared process runner: each shot is rendered from its image, keyed sprite or
 * supplier clip into a silent 1080×1920 CFR 30 intermediate, the shots are assembled with fixed transitions, the
 * app mix (narration, beds, effects) is normalised in two passes, and the final MP4 maps only the app mix. Supplier
 * clip audio is never decoded into the mix. The output is verified by ffprobe before it is returned.
 */
final class RealComposer {
    static final String VIDEO = "video.mp4";
    static final String MIX = "mix.wav";
    static final String NORMALIZED = "norm.wav";
    static final String OUTPUT = "out.mp4";
    static final String NARRATION = "narration.wav";

    /** Media of one shot. {@code sprite} only for SPRITE shots, {@code clip} only for CLIP shots. */
    record ShotMedia(Shots.Plan plan, byte[] image, byte[] sprite, byte[] clip) {}

    /** A clip cut to exactly {@code before + frames + after} frames; overlaps are shared with the neighbouring shots. */
    record ExactShot(byte[] clip, int frames, int before, int after) {
        int rendered() {
            return before + frames + after;
        }

        /** The frames the edit shows as this shot: what was cut off and what only fades into a neighbour is left out. */
        String own() {
            return own(PORTRAIT);
        }

        String own(Format format) {
            return source(before, before + frames, format) + ",setpts=PTS-STARTPTS,";
        }

        private static String source(int from, int to, Format format) {
            String size = format.width() + ":" + format.height();
            String fit = PORTRAIT.equals(format)
                    ? "increase:flags=lanczos,crop=" + size
                    : "decrease:flags=lanczos,pad=" + size + ":(ow-iw)/2:(oh-ih)/2";
            return "setpts=PTS-STARTPTS,scale=" + size + ":force_original_aspect_ratio=" + fit
                    + ",setsar=1,fps=" + format.fps() + ",trim="
                    + (from == 0 ? "" : "start_frame=" + from + ":") + "end_frame=" + to;
        }
    }

    /** Frozen output parameters for the frame-based renderer. */
    record Format(int width, int height, int fps) {
        Format {
            if (width < 16 || height < 16 || width > 4096 || height > 4096
                    || width % 2 != 0 || height % 2 != 0 || fps < 1 || fps > 60
                    || (long) width * 9 != (long) height * 16 && (long) width * 16 != (long) height * 9) {
                throw new IllegalArgumentException("Invalid animation output format");
            }
        }

        int durationMs(int frames) {
            return Math.toIntExact(Math.round(frames * 1000d / fps));
        }
    }

    private static final Format PORTRAIT = new Format(1080, 1920, 30);

    record Output(byte[] mp4, String mp4Sha256, Map<String, Object> report) {}

    private final MediaTools tools;
    private final JsonMapper json;

    RealComposer(MediaTools tools, JsonMapper json) {
        this.tools = tools;
        this.json = json;
    }

    /** Frame-difference analysis of a supplier clip (or any rendered shot) before cues are resolved. */
    MotionProbe.Result probe(String alias, byte[] media, Shots.Plan shot) {
        return probe(alias, media, shot == null ? "" : Shots.clipSource(shot) + ",");
    }

    /** Motion of exactly the frames {@link #composeExact} shows as this shot, timed from the start of the shot. */
    MotionProbe.Result probe(String alias, ExactShot shot) {
        return probe(alias, shot.clip(), shot.own());
    }

    MotionProbe.Result probe(String alias, ExactShot shot, Format format) {
        return probe(alias, shot.clip(), shot.own(format));
    }

    private MotionProbe.Result probe(String alias, byte[] media, String source) {
        tools.write(alias, media);
        String out = alias.replace('.', '-') + "-motion.gray";
        tools.delete(out);
        tools.ffmpeg(Purpose.DECODE_QC, MotionProbe.arguments(alias, out, source));
        return MotionProbe.analyze(tools.read(out, MotionProbe.MAX_BYTES));
    }

    Output compose(List<ShotMedia> shots, byte[] narrationPcm, CueSheet.Resolution cues, AudioLibrary.Loaded library) {
        if (cues.awaitingReview()) {
            throw MediaFailure.blocked("MEDIA_CUE_REVIEW_REQUIRED", "A critical cue waits for review");
        }
        List<Shots.Plan> plans = shots.stream().map(ShotMedia::plan).toList();
        int totalMs = plans.getLast().startMs() + plans.getLast().durationMs();
        int frames = Math.round(totalMs * Shots.FPS / 1000f);
        renderShots(shots);
        assemble(plans);
        return finish(narrationPcm, cues, library, frames, totalMs);
    }

    /** v2-media-3: clips are trimmed to their planned frames and joined; nothing is stretched, frozen or padded. */
    Output composeExact(List<ExactShot> shots, byte[] narrationPcm, CueSheet.Resolution cues, AudioLibrary.Loaded library,
            int frames) {
        if (cues.awaitingReview()) {
            throw MediaFailure.blocked("MEDIA_CUE_REVIEW_REQUIRED", "A critical cue waits for review");
        }
        video(shots, null, frames, PORTRAIT);
        return finish(narrationPcm, cues, library, frames, AttemptRender.ms(frames));
    }

    /** A placed library sound of an edit plan. */
    record PlacedSound(String soundId, MixGraphs.Layer layer) {}

    /**
     * V2-05C: the same single video graph with Claude's validated choices (used part, look preset, transition shape) and
     * the server-placed sounds of the edit plan. Still one local lossy video encode; the mix and the two-pass loudness
     * are the V2-05B ones.
     */
    Output composeEdited(List<ExactShot> shots, List<EditDirector.EditedShot> edits, byte[] narrationPcm,
            List<PlacedSound> sounds, List<MixGraphs.Silence> silences, AudioLibrary.Loaded library, int frames,
            com.aistudio.production.edit.EditPlan.Ducking ducking) {
        video(shots, edits, frames, PORTRAIT);
        long samples = frames * (long) (MixGraphs.RATE / Shots.FPS);
        tools.write(NARRATION, narrationPcm);
        List<String> args = new ArrayList<>(List.of("-hide_banner", "-i", NARRATION));
        List<MixGraphs.Layer> layers = editSounds(args, sounds, library);
        Map<String, Object> loudness = mixAndNormalize(args, layers, silences, samples,
                ducking == com.aistudio.production.edit.EditPlan.Ducking.STRONG);
        return mux(loudness, frames, AttemptRender.ms(frames), "edit-plan-1");
    }

    /**
     * Render a measured animation cut with only the supplied library sounds. Lavfi silence provides a
     * sample clock to the existing mixer; no narration file or speech result is created.
     */
    Output composeAnimation(long requestId, int revision, Map<String, byte[]> clips, EditInput input,
            EditPlan plan, AudioLibrary.Loaded library, Format format) {
        if (format.fps() != EditInput.FPS || input.shots().isEmpty()
                || !EditPlanValidator.validate(input, requestId, revision, plan).isEmpty()) {
            throw MediaFailure.blocked("MEDIA_EDIT_PLAN_INVALID", "Invalid animation edit");
        }
        List<ExactShot> shots = new ArrayList<>();
        int frames = 0;
        int transition = 0;
        for (EditInput.Shot shot : input.shots()) {
            if (shot.startFrame() != frames || shot.endFrame() <= frames || shot.transitionIn() != transition
                    || shot.transitionOut() < 0) {
                throw MediaFailure.blocked("MEDIA_EDIT_PLAN_INVALID", "Animation shot borders are inconsistent");
            }
            shots.add(new ExactShot(require(clips.get(shot.id())), shot.endFrame() - frames, shot.lead(), shot.tail()));
            frames = shot.endFrame();
            transition = shot.transitionOut();
        }
        if (transition != 0 || input.totalSamples() != (long) frames * EditInput.SAMPLES_PER_FRAME) {
            throw MediaFailure.blocked("MEDIA_EDIT_PLAN_INVALID", "Animation length differs from the edit input");
        }
        var placed = EditTimeline.place(input, plan);
        if (placed.needsPerson()) {
            throw MediaFailure.blocked("MEDIA_CUE_REVIEW_REQUIRED", "A critical action cue waits for review");
        }
        Map<String, EditInput.Sound> offered = new LinkedHashMap<>();
        input.sounds().forEach(sound -> offered.put(sound.id(), sound));
        var layers = EditDirector.layers(placed, offered);
        List<PlacedSound> sounds = new ArrayList<>();
        for (int i = 0; i < layers.size(); i++) {
            String id = placed.placements().get(i).soundId();
            if (library == null || library.library().sounds().stream().noneMatch(sound ->
                    sound.id().equals(id) && sound.sha256().equals(offered.get(id).sha256()))) {
                throw MediaFailure.blocked("MEDIA_AUDIO_UNAVAILABLE", "An offered sound no longer matches the audio library");
            }
            sounds.add(new PlacedSound(id, layers.get(i)));
        }
        video(shots, EditDirector.shots(input.shots(), plan), frames, format);
        List<String> args = new ArrayList<>(List.of("-hide_banner", "-f", "lavfi", "-i",
                "anullsrc=r=48000:cl=mono"));
        var audio = editSounds(args, sounds, library);
        var loudness = mixAndNormalize(args, audio, EditDirector.silences(plan), input.totalSamples(), false, true);
        return mux(loudness, frames, format.durationMs(frames), PlanningJson.encode(plan).hash(), format);
    }

    private List<MixGraphs.Layer> editSounds(List<String> args, List<PlacedSound> sounds, AudioLibrary.Loaded library) {
        List<MixGraphs.Layer> layers = new ArrayList<>();
        for (PlacedSound placed : sounds) {
            AudioLibrary.Sound sound = library.library().sounds().stream().filter(s -> s.id().equals(placed.soundId()))
                    .findFirst().orElseThrow(() -> MediaFailure.blocked("MEDIA_AUDIO_UNAVAILABLE",
                            "Edit sound is not in the library"));
            String alias = "snd-" + sound.id() + ".wav";
            if (!tools.exists(alias)) {
                tools.write(alias, library.read(sound));
            }
            args.addAll(List.of("-i", alias));
            layers.add(placed.layer());
        }
        return layers;
    }

    private void video(List<ExactShot> shots, List<EditDirector.EditedShot> edits, int frames, Format format) {
        String timebase = "settb=1/" + format.fps();
        if (shots.isEmpty() || edits != null && edits.size() != shots.size()) {
            throw MediaFailure.blocked("MEDIA_EDIT_INPUT", "Clip and edit counts must match");
        }
        if (shots.stream().mapToInt(ExactShot::frames).sum() != frames) {
            throw MediaFailure.blocked("MEDIA_SHOT_PLAN_INSUFFICIENT", "Shots do not add up to the timeline");
        }
        List<String> args = new ArrayList<>(List.of("-hide_banner"));
        StringBuilder graph = new StringBuilder();
        for (int i = 0; i < shots.size(); i++) {
            String name = "shot%02d.mp4".formatted(i + 1);
            tools.write("src-" + name, require(shots.get(i).clip()));
            args.addAll(List.of("-an", "-i", "src-" + name));
            int start = edits == null ? 0 : edits.get(i).useStartFrame();
            graph.append("[").append(i).append(":v]").append(ExactShot.source(start, start + shots.get(i).rendered(), format))
                    .append(edits == null ? "" : EditDirector.look(edits.get(i).edit(), format.width(), format.height()))
                    .append(",").append(timebase).append(",setpts=PTS-STARTPTS,format=yuv420p[s").append(i).append("];\n");
        }
        String current = "s0";
        int length = shots.getFirst().rendered();
        for (int i = 1; i < shots.size(); i++) {
            int overlap = shots.get(i - 1).after() + shots.get(i).before();
            String next = "j" + i;
            graph.append("[").append(current).append("][s").append(i).append("]");
            if (overlap == 0) {
                graph.append("concat=n=2:v=1:a=0,").append(timebase).append("[");
            } else {
                String shape = edits == null ? "fade" : edits.get(i - 1).transitionOut();
                if (shape == null) {
                    throw MediaFailure.blocked("MEDIA_EDIT_INPUT", "A frozen transition has no shape");
                }
                graph.append("xfade=transition=").append(shape).append(":duration=").append(seconds(overlap, format.fps()))
                        .append(":offset=")
                        .append(seconds(length - overlap, format.fps())).append(",").append(timebase).append("[");
            }
            graph.append(next).append("];\n");
            length += shots.get(i).rendered() - overlap;
            current = next;
        }
        if (length != frames) {
            throw MediaFailure.blocked("MEDIA_SHOT_PLAN_INSUFFICIENT", "Transitions do not match the shot plan");
        }
        graph.append("[").append(current).append("]trim=end_frame=").append(frames)
                .append(",scale=out_color_matrix=bt709:out_range=tv,format=yuv420p,")
                .append("setparams=range=tv:color_primaries=bt709:color_trc=bt709:colorspace=bt709[vout]\n");
        tools.write("assemble.txt", graph.toString().getBytes(StandardCharsets.UTF_8));
        args.addAll(List.of("-/filter_complex", "assemble.txt", "-map", "[vout]", "-an", "-c:v", "libx264",
                "-preset", "medium", "-crf", "20", "-profile:v", "high", "-pix_fmt", "yuv420p", "-color_range", "tv",
                "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-r", Integer.toString(format.fps()), "-fps_mode",
                "cfr", "-g", Integer.toString(2 * format.fps()), VIDEO));
        tools.ffmpeg(Purpose.RENDER, args);
        int actual = frames(VIDEO);
        if (actual != frames) {
            throw MediaFailure.blocked("MEDIA_OUTPUT_FRAMES", "Rendered " + actual + " of " + frames + " frames");
        }
    }

    /** Decoded video frames of a scratch file. */
    int frames(String alias) {
        String count = tools.ffprobe(List.of("-v", "error", "-select_streams", "v:0", "-count_frames", "-show_entries",
                "stream=nb_read_frames", "-of", "csv=p=0", alias)).output().strip().replaceAll("[^0-9].*", "");
        return count.isEmpty() ? 0 : Integer.parseInt(count);
    }

    private static String seconds(int frames, int fps) {
        return java.math.BigDecimal.valueOf(frames).divide(java.math.BigDecimal.valueOf(fps), 6,
                java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private Output finish(byte[] narrationPcm, CueSheet.Resolution cues, AudioLibrary.Loaded library, int frames,
            int totalMs) {
        long samples = frames * (long) (MixGraphs.RATE / Shots.FPS);
        Map<String, Object> loudness = mix(narrationPcm, cues, library, samples);
        return mux(loudness, frames, totalMs, cues.sha256());
    }

    private Output mux(Map<String, Object> loudness, int frames, int totalMs, String cueSheetSha256) {
        return mux(loudness, frames, totalMs, cueSheetSha256, PORTRAIT);
    }

    private Output mux(Map<String, Object> loudness, int frames, int totalMs, String cueSheetSha256, Format format) {
        tools.ffmpeg(Purpose.RENDER, List.of("-hide_banner", "-i", VIDEO, "-i", NORMALIZED, "-map", "0:v:0",
                "-map", "1:a:0", "-c:v", "copy", "-c:a", "aac", "-profile:a", "aac_low", "-b:a", "192k", "-ar", "48000",
                "-ac", "2", "-movflags", "+faststart", "-shortest", OUTPUT));
        Map<String, Object> probe = verify(OUTPUT, totalMs, format);
        byte[] mp4 = tools.read(OUTPUT, 100L * 1024 * 1024);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("schemaVersion", 1);
        report.put("durationMs", totalMs);
        report.put("frames", frames);
        report.put("cueSheetSha256", cueSheetSha256);
        report.put("loudness", loudness);
        report.put("probe", probe);
        report.put("subtitles", "OFF");
        report.put("sourceClipAudio", "EXCLUDED");
        return new Output(mp4, FixtureCatalog.sha256(mp4), report);
    }

    private void renderShots(List<ShotMedia> shots) {
        for (int i = 0; i < shots.size(); i++) {
            ShotMedia shot = shots.get(i);
            Shots.Plan plan = shot.plan();
            String prefix = "shot%02d".formatted(i + 1);
            List<String> args = new ArrayList<>(List.of("-hide_banner"));
            String graph;
            switch (plan.kind()) {
                case STILL -> {
                    tools.write(prefix + "-img.png", require(shot.image()));
                    args.addAll(List.of("-i", prefix + "-img.png"));
                    graph = Shots.still(plan);
                }
                case SPRITE -> {
                    tools.write(prefix + "-img.png", require(shot.image()));
                    tools.write(prefix + "-spr.png", require(shot.sprite()));
                    args.addAll(List.of("-i", prefix + "-img.png", "-loop", "1", "-framerate", "30", "-t",
                            Shots.fmt(plan.renderedMs() / 1000.0 + 0.2), "-i", prefix + "-spr.png"));
                    graph = Shots.sprite(plan);
                }
                case CLIP -> {
                    tools.write(prefix + "-src.mp4", require(shot.clip()));
                    tools.write(prefix + "-img.png", require(shot.image()));
                    args.addAll(List.of("-an", "-i", prefix + "-src.mp4", "-i", prefix + "-img.png"));
                    graph = Shots.clip(plan);
                }
                default -> throw new IllegalStateException();
            }
            tools.write(prefix + ".txt", graph.getBytes(StandardCharsets.UTF_8));
            args.addAll(List.of("-/filter_complex", prefix + ".txt", "-map", "[vout]", "-an", "-c:v", "libx264",
                    "-preset", "veryfast", "-crf", "16", "-pix_fmt", "yuv420p", "-r", "30", "-fps_mode", "cfr",
                    "-frames:v", Integer.toString(plan.frames()), prefix + ".mp4"));
            tools.ffmpeg(Purpose.RENDER, args);
        }
    }

    private void assemble(List<Shots.Plan> plans) {
        List<String> args = new ArrayList<>(List.of("-hide_banner"));
        for (int i = 0; i < plans.size(); i++) {
            args.addAll(List.of("-i", "shot%02d.mp4".formatted(i + 1)));
        }
        tools.write("assemble.txt", Shots.assemble(plans).getBytes(StandardCharsets.UTF_8));
        args.addAll(List.of("-/filter_complex", "assemble.txt", "-map", "[vout]", "-an", "-c:v", "libx264",
                "-preset", "medium", "-crf", "20", "-profile:v", "high", "-pix_fmt", "yuv420p", "-color_range", "tv",
                "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-r", "30", "-fps_mode",
                "cfr", "-g", "60", VIDEO));
        tools.ffmpeg(Purpose.RENDER, args);
    }

    private Map<String, Object> mix(byte[] narrationPcm, CueSheet.Resolution cues, AudioLibrary.Loaded library,
            long samples) {
        tools.write(NARRATION, narrationPcm);
        List<String> args = new ArrayList<>(List.of("-hide_banner", "-i", NARRATION));
        List<MixGraphs.Layer> layers = new ArrayList<>();
        List<MixGraphs.Silence> silences = new ArrayList<>();
        Map<String, AudioLibrary.Sound> byId = new LinkedHashMap<>();
        if (library != null) { // a plan without sound events needs no library
            library.library().sounds().forEach(s -> byId.put(s.id(), s));
        }
        for (CueSheet.Cue cue : cues.placed()) {
            long start = (long) cue.startMs() * MixGraphs.RATE / 1000;
            if (cue.category() == Category.SILENCE) {
                silences.add(new MixGraphs.Silence(start, (long) cue.durationMs() * MixGraphs.RATE / 1000));
                continue;
            }
            AudioLibrary.Sound sound = byId.get(cue.soundId());
            if (sound == null) {
                throw MediaFailure.blocked("MEDIA_AUDIO_UNAVAILABLE", "Cue sound is not in the library");
            }
            String alias = "snd-" + sound.id() + ".wav";
            if (!tools.exists(alias)) {
                tools.write(alias, library.read(sound));
            }
            boolean bed = cue.category() == Category.BGM || cue.category() == Category.AMBIENCE;
            int length = bed ? cue.durationMs() + MixGraphs.BED_FADE_MS : cue.durationMs();
            if (sound.loopable() && length > sound.durationMs()) {
                args.addAll(List.of("-stream_loop", "-1"));
            }
            args.addAll(List.of("-i", alias));
            layers.add(new MixGraphs.Layer(cue.category(), start, (long) length * MixGraphs.RATE / 1000, cue.gainDb()));
        }
        return mixAndNormalize(args, layers, silences, samples, false);
    }

    private Map<String, Object> mixAndNormalize(List<String> args, List<MixGraphs.Layer> layers,
            List<MixGraphs.Silence> silences, long samples, boolean strongDucking) {
        return mixAndNormalize(args, layers, silences, samples, strongDucking, false);
    }

    private Map<String, Object> mixAndNormalize(List<String> args, List<MixGraphs.Layer> layers,
            List<MixGraphs.Silence> silences, long samples, boolean strongDucking, boolean allowSilence) {
        tools.write("mix.txt", MixGraphs.mix(samples, layers, silences, strongDucking).getBytes(StandardCharsets.UTF_8));
        args.addAll(List.of("-/filter_complex", "mix.txt", "-map", "[aout]", "-c:a", "pcm_f32le", "-ar", "48000", MIX));
        tools.ffmpeg(Purpose.RENDER, args);
        JsonNode first = loudnorm(tools.ffmpeg(Purpose.LOUDNESS, List.of("-hide_banner", "-i", MIX, "-af",
                "loudnorm=" + FilterGraphs.LOUDNORM + ":print_format=json", "-f", "null", "-")));
        if (allowSilence && "-inf".equals(text(first, "input_i"))) {
            tools.ffmpeg(Purpose.RENDER, List.of("-hide_banner", "-i", MIX, "-c:a", "pcm_s24le", NORMALIZED));
            String normalization = "-inf".equals(text(first, "input_tp")) ? "SILENCE" : "BELOW_MEASUREMENT";
            return Map.of("normalization", normalization, "layers", layers.size(), "silenceWindows", silences.size());
        }
        var measured = new FilterGraphs.Measured(text(first, "input_i"), text(first, "input_tp"),
                text(first, "input_lra"), text(first, "input_thresh"), text(first, "target_offset"));
        JsonNode second = loudnorm(tools.ffmpeg(Purpose.LOUDNESS, List.of("-hide_banner", "-i", MIX, "-af",
                FilterGraphs.loudnormSecondPass(measured, samples), "-c:a", "pcm_s24le", NORMALIZED)));
        Map<String, Object> loudness = new LinkedHashMap<>();
        loudness.put("target", FilterGraphs.LOUDNORM);
        loudness.put("measuredI", measured.inputI());
        loudness.put("measuredTp", measured.inputTp());
        loudness.put("outputI", text(second, "output_i"));
        loudness.put("outputTp", text(second, "output_tp"));
        loudness.put("normalization", text(second, "normalization_type"));
        loudness.put("layers", layers.size());
        loudness.put("silenceWindows", silences.size());
        return loudness;
    }

    /** ffprobe: one H.264 1080×1920 CFR 30 video stream and one AAC 48 kHz stereo stream of the expected length. */
    Map<String, Object> verify(String alias, int expectedMs) {
        return verify(alias, expectedMs, PORTRAIT);
    }

    Map<String, Object> verify(String alias, int expectedMs, Format format) {
        var result = tools.ffprobe(List.of("-v", "error", "-show_entries",
                "stream=codec_type,codec_name,width,height,r_frame_rate,avg_frame_rate,pix_fmt,sample_rate,channels"
                        + ":format=duration", "-of", "json", alias));
        JsonNode root = json.readTree(result.output());
        JsonNode streams = root.path("streams");
        JsonNode video = null;
        JsonNode audio = null;
        for (JsonNode s : streams) {
            if ("video".equals(s.path("codec_type").asString(""))) {
                video = video == null ? s : null;
            } else if ("audio".equals(s.path("codec_type").asString(""))) {
                audio = audio == null ? s : null;
            }
        }
        double duration = root.path("format").path("duration").asDouble(-1);
        String frameRate = format.fps() + "/1";
        if (streams.size() != 2 || video == null || audio == null
                || !"h264".equals(video.path("codec_name").asString("")) || video.path("width").asInt() != format.width()
                || video.path("height").asInt() != format.height() || !frameRate.equals(video.path("r_frame_rate").asString(""))
                || !frameRate.equals(video.path("avg_frame_rate").asString(""))
                || !"yuv420p".equals(video.path("pix_fmt").asString(""))
                || !"aac".equals(audio.path("codec_name").asString(""))
                || !"48000".equals(audio.path("sample_rate").asString("")) || audio.path("channels").asInt() != 2
                || Math.abs(duration * 1000 - expectedMs) > 100) {
            throw MediaFailure.blocked("MEDIA_OUTPUT_SPEC", "Rendered MP4 does not match the output profile");
        }
        Map<String, Object> probe = new LinkedHashMap<>();
        probe.put("video", "h264 " + format.width() + "x" + format.height() + " " + frameRate + " yuv420p");
        probe.put("audio", "aac 48000 2ch");
        probe.put("durationMs", (int) Math.round(duration * 1000));
        return probe;
    }

    private JsonNode loudnorm(com.aistudio.production.contract.MediaProcessRunner.Result result) {
        String log = result.output() + "\n" + result.diagnosticTail();
        int end = log.lastIndexOf('}');
        int start = end < 0 ? -1 : log.lastIndexOf('{', end);
        if (start < 0) {
            throw MediaFailure.retry("MEDIA_LOUDNESS_INVALID", "loudnorm did not report a measurement", null);
        }
        return json.readTree(log.substring(start, end + 1));
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).asString("");
        if (value.isBlank() || value.length() > 16) {
            throw MediaFailure.blocked("MEDIA_LOUDNESS_INVALID", "loudnorm field " + field + " is missing");
        }
        return value.strip();
    }

    private static byte[] require(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw MediaFailure.blocked("MEDIA_INPUT_INCOMPLETE", "Shot media is missing");
        }
        return bytes;
    }
}
