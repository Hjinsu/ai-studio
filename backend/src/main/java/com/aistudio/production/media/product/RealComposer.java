package com.aistudio.production.media.product;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.aistudio.production.contract.DynamicScenePlan.Category;
import com.aistudio.production.contract.MediaProcessRunner.Purpose;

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

    record Output(byte[] mp4, String mp4Sha256, Map<String, Object> report) {}

    private final MediaTools tools;
    private final JsonMapper json;

    RealComposer(MediaTools tools, JsonMapper json) {
        this.tools = tools;
        this.json = json;
    }

    /** Frame-difference analysis of a supplier clip (or any rendered shot) before cues are resolved. */
    MotionProbe.Result probe(String alias, byte[] media, Shots.Plan shot) {
        tools.write(alias, media);
        String out = alias.replace('.', '-') + "-motion.gray";
        tools.delete(out);
        tools.ffmpeg(Purpose.DECODE_QC, MotionProbe.arguments(alias, out, shot));
        return MotionProbe.analyze(tools.read(out, MotionProbe.MAX_BYTES));
    }

    Output compose(List<ShotMedia> shots, byte[] narrationPcm, CueSheet.Resolution cues, AudioLibrary.Loaded library) {
        if (cues.awaitingReview()) {
            throw MediaFailure.blocked("MEDIA_CUE_REVIEW_REQUIRED", "A critical cue waits for review");
        }
        List<Shots.Plan> plans = shots.stream().map(ShotMedia::plan).toList();
        int totalMs = plans.getLast().startMs() + plans.getLast().durationMs();
        int frames = Math.round(totalMs * Shots.FPS / 1000f);
        long samples = frames * (long) (MixGraphs.RATE / Shots.FPS);
        renderShots(shots);
        assemble(plans);
        Map<String, Object> loudness = mix(narrationPcm, cues, library, samples);
        tools.ffmpeg(Purpose.RENDER, List.of("-hide_banner", "-i", VIDEO, "-i", NORMALIZED, "-map", "0:v:0",
                "-map", "1:a:0", "-c:v", "copy", "-c:a", "aac", "-profile:a", "aac_low", "-b:a", "192k", "-ar", "48000",
                "-ac", "2", "-movflags", "+faststart", "-shortest", OUTPUT));
        Map<String, Object> probe = verify(OUTPUT, totalMs);
        byte[] mp4 = tools.read(OUTPUT, 100L * 1024 * 1024);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("schemaVersion", 1);
        report.put("durationMs", totalMs);
        report.put("frames", frames);
        report.put("cueSheetSha256", cues.sha256());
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
        library.library().sounds().forEach(s -> byId.put(s.id(), s));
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
        tools.write("mix.txt", MixGraphs.mix(samples, layers, silences).getBytes(StandardCharsets.UTF_8));
        args.addAll(List.of("-/filter_complex", "mix.txt", "-map", "[aout]", "-c:a", "pcm_f32le", "-ar", "48000", MIX));
        tools.ffmpeg(Purpose.RENDER, args);
        JsonNode first = loudnorm(tools.ffmpeg(Purpose.LOUDNESS, List.of("-hide_banner", "-i", MIX, "-af",
                "loudnorm=" + FilterGraphs.LOUDNORM + ":print_format=json", "-f", "null", "-")));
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
        if (streams.size() != 2 || video == null || audio == null
                || !"h264".equals(video.path("codec_name").asString("")) || video.path("width").asInt() != 1080
                || video.path("height").asInt() != 1920 || !"30/1".equals(video.path("r_frame_rate").asString(""))
                || !"30/1".equals(video.path("avg_frame_rate").asString(""))
                || !"yuv420p".equals(video.path("pix_fmt").asString(""))
                || !"aac".equals(audio.path("codec_name").asString(""))
                || !"48000".equals(audio.path("sample_rate").asString("")) || audio.path("channels").asInt() != 2
                || Math.abs(duration * 1000 - expectedMs) > 100) {
            throw MediaFailure.blocked("MEDIA_OUTPUT_SPEC", "Rendered MP4 does not match the output profile");
        }
        Map<String, Object> probe = new LinkedHashMap<>();
        probe.put("video", "h264 1080x1920 30/1 yuv420p");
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
