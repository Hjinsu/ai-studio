package com.aistudio.production.media.product;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Frame-difference analysis of a rendered or supplier clip ({@code signalstats} YDIF per frame). It decides whether
 * the subject really moves (camera fixed by prompt; a camera move over a still is never analysed as subject motion)
 * and where the strongest visual event is, as a candidate PTS for an action cue. A weak or ambiguous peak is
 * reported as not confident, so a critical cue waits for review instead of trusting an estimate.
 */
final class MotionProbe {
    /** Mean YDIF below this is treated as no visible subject motion (spike clips measured 1.4–1.9). */
    static final double MOTION_MEAN = 0.8;
    static final double PEAK_RATIO = 2.0;
    static final double PEAK_MIN = 2.5;
    private static final Pattern FRAME = Pattern.compile("frame:(\\d+)\\s+pts:(\\d+)\\s+pts_time:([0-9.]+)");
    private static final Pattern YDIF = Pattern.compile("lavfi\\.signalstats\\.YDIF=([0-9.]+)");

    record Result(int frames, double meanYdif, double maxYdif, int peakMs, boolean motion, boolean confidentPeak) {}

    private MotionProbe() {}

    /** Parses {@code metadata=print} output: a frame header line followed by its YDIF value. */
    static Result parse(String metadata) {
        List<double[]> samples = new ArrayList<>();
        double time = -1;
        for (String line : metadata.split("\\R")) {
            Matcher f = FRAME.matcher(line);
            if (f.find()) {
                time = Double.parseDouble(f.group(3));
                continue;
            }
            Matcher y = YDIF.matcher(line);
            if (y.find() && time >= 0) {
                samples.add(new double[] {time, Double.parseDouble(y.group(1))});
                time = -1;
            }
        }
        if (samples.size() < 3) {
            throw MediaFailure.blocked("MEDIA_MOTION_PROBE", "Clip has too few frames for motion analysis");
        }
        // the first frame has no predecessor; YDIF there is 0 by definition
        double[] values = samples.stream().skip(1).mapToDouble(s -> s[1]).toArray();
        double mean = Arrays.stream(values).average().orElse(0);
        double[] smooth = new double[values.length];
        for (int i = 0; i < values.length; i++) {
            double sum = 0;
            int n = 0;
            for (int k = Math.max(0, i - 1); k <= Math.min(values.length - 1, i + 1); k++) {
                sum += values[k];
                n++;
            }
            smooth[i] = sum / n;
        }
        int strongest = 0;
        for (int i = 1; i < smooth.length; i++) {
            if (smooth[i] > smooth[strongest]) {
                strongest = i;
            }
        }
        // the action cue belongs to the onset of the main event: the first frame reaching 80 % of the strongest change
        int peak = strongest;
        for (int i = 0; i < strongest; i++) {
            if (smooth[i] >= 0.8 * smooth[strongest]) {
                peak = i;
                break;
            }
        }
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        double median = sorted[sorted.length / 2];
        double max = sorted[sorted.length - 1];
        boolean motion = mean >= MOTION_MEAN;
        boolean confident = motion && smooth[peak] >= PEAK_MIN && smooth[peak] >= PEAK_RATIO * Math.max(median, 0.05);
        int peakMs = (int) Math.round(samples.get(peak + 1)[0] * 1000);
        return new Result(samples.size(), mean, max, peakMs, motion, confident);
    }

    /** FFmpeg arguments that write per-frame YDIF of {@code input} to {@code output} (both scratch aliases). */
    static List<String> arguments(String input, String output) {
        return List.of("-hide_banner", "-v", "error", "-i", input, "-an", "-vf",
                "signalstats,metadata=mode=print:key=lavfi.signalstats.YDIF:file=" + output, "-f", "null", "-");
    }
}
