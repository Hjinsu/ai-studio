package com.aistudio.production.media.product;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.aistudio.production.contract.MediaProcessRunner.Purpose;

/**
 * Technical QC of a real-media MP4 before human review. Automatic checks never replace the user's content
 * acceptance; they only block a file that misses the delivery profile or the safety evidence.
 *
 * <ul>
 * <li>Delivery profile (ffprobe): H.264 1080×1920 CFR 30 yuv420p, AAC 48 kHz stereo, 40–60 s.</li>
 * <li>Decoded AAC loudness −18…−14 LUFS and true peak ≤ −1 dBTP (ebur128 on the delivered file).</li>
 * <li>Every scene that requires subject motion shows measured motion (supplier clip probe or procedural preset).</li>
 * <li>No critical cue is waiting for review; every placed sound is rights-verified (library-loaded).</li>
 * <li>Own subtitles OFF: no subtitle stream in the file.</li>
 * </ul>
 */
final class RealQc {
    static final double LUFS_MIN = -18.0;
    static final double LUFS_MAX = -14.0;
    static final double TRUE_PEAK_MAX = -1.0;

    record SceneEvidence(String sceneId, boolean motionRequired, Shots.Kind kind, MotionProbe.Result probe) {}

    static boolean subjectMotion(SceneEvidence scene) {
        return switch (scene.kind()) {
            case SPRITE -> true; // A procedural preset moves the subject by construction.
            case CLIP -> scene.probe() != null && scene.probe().motion();
            case STILL -> false;
        };
    }

    record Report(boolean pass, List<String> failures, Map<String, Object> measurements) {
        Report {
            failures = List.copyOf(failures);
        }
    }

    private static final Pattern INTEGRATED = Pattern.compile("I:\\s+(-?[0-9.]+) LUFS");
    private static final Pattern PEAK = Pattern.compile("Peak:\\s+(-?[0-9.]+|-inf) dBFS");

    private RealQc() {}

    static Report check(MediaTools tools, RealComposer composer, String mp4Alias, int expectedMs,
            List<SceneEvidence> scenes, CueSheet.Resolution cues) {
        return check(tools, composer, mp4Alias, expectedMs, scenes, cues, java.util.Set.of());
    }

    static Report check(MediaTools tools, RealComposer composer, String mp4Alias, int expectedMs,
            List<SceneEvidence> scenes, CueSheet.Resolution cues, java.util.Set<String> approvedMotion) {
        return check(tools, composer, mp4Alias, expectedMs, MediaPlanner.MIN_NARRATION_MS,
                MediaPlanner.MAX_NARRATION_MS + 500, scenes, cues, approvedMotion);
    }

    /** @param minMs shortest and @param maxMs longest length the request's pipeline delivers */
    static Report check(MediaTools tools, RealComposer composer, String mp4Alias, int expectedMs, int minMs, int maxMs,
            List<SceneEvidence> scenes, CueSheet.Resolution cues, java.util.Set<String> approvedMotion) {
        return check(tools, composer, mp4Alias, expectedMs, minMs, maxMs, scenes, cues, approvedMotion, null);
    }

    static Report check(MediaTools tools, RealComposer composer, String mp4Alias, int expectedMs, int minMs, int maxMs,
            List<SceneEvidence> scenes, CueSheet.Resolution cues, java.util.Set<String> approvedMotion,
            RealComposer.Format animation) {
        List<String> failures = new ArrayList<>();
        Map<String, Object> measured = new LinkedHashMap<>();
        boolean exceedsMaxDuration = expectedMs > maxMs;
        try {
            var probe = animation == null ? composer.verify(mp4Alias, expectedMs)
                    : composer.verify(mp4Alias, expectedMs, animation);
            measured.put("probe", probe);
            exceedsMaxDuration |= ((Number) probe.get("durationMs")).intValue() > maxMs;
        } catch (MediaFailure e) {
            failures.add("QC_OUTPUT_SPEC");
        }
        if (expectedMs < minMs || exceedsMaxDuration) {
            failures.add("QC_DURATION_OUT_OF_RANGE");
        }
        var loudness = tools.ffmpeg(Purpose.DECODE_QC, List.of("-hide_banner", "-nostats", "-i", mp4Alias, "-map", "0:a:0",
                "-af", "ebur128=peak=true", "-f", "null", "-"));
        String log = loudness.output() + "\n" + loudness.diagnosticTail();
        Double lufs = last(INTEGRATED, log);
        Double peak = last(PEAK, log);
        measured.put("integratedLufs", lufs);
        measured.put("truePeakDbtp", peak);
        if (lufs == null || lufs < LUFS_MIN || lufs > LUFS_MAX) {
            failures.add("QC_LOUDNESS");
        }
        if (peak == null || peak > TRUE_PEAK_MAX) {
            failures.add("QC_TRUE_PEAK");
        }
        for (SceneEvidence scene : scenes) {
            if (!scene.motionRequired()) {
                continue;
            }
            if (!subjectMotion(scene) && !(scene.kind() == Shots.Kind.CLIP && approvedMotion.contains(scene.sceneId()))) {
                failures.add("QC_SUBJECT_MOTION_MISSING:" + scene.sceneId());
            }
        }
        if (cues.awaitingReview()) {
            failures.add("QC_CUE_REVIEW_PENDING");
        }
        var streams = tools.ffprobe(List.of("-v", "error", "-show_entries", "stream=codec_type", "-of", "csv=p=0", mp4Alias));
        if (streams.output().contains("subtitle")) {
            failures.add("QC_SUBTITLE_STREAM_PRESENT");
        }
        measured.put("manuallyApprovedMotion", approvedMotion.stream().sorted().toList());
        measured.put("cueSheetSha256", cues.sha256());
        measured.put("placedCues", cues.placed().size());
        return new Report(failures.isEmpty(), failures, measured);
    }

    private static Double last(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        String value = null;
        while (m.find()) {
            value = m.group(1);
        }
        if (value == null) {
            return null;
        }
        return "-inf".equals(value) ? Double.NEGATIVE_INFINITY : Double.parseDouble(value);
    }
}
