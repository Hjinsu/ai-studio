package com.aistudio.production.media.product;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Segment timing of a whole-script narration (one TTS call, H03). Boundaries are placed in the longest pause near
 * the position expected from the cumulative text length; when no pause is found in the search window the boundary
 * stays at the proportional estimate and is marked so. The scene timeline uses these measured sample ranges, never
 * the planned estimates.
 */
record ScriptAlignment(int schemaVersion, int sampleRate, long sampleCount, String scriptSha256,
        List<Segment> segments, int estimatedBoundaries) {
    static final int SCHEMA = 1;
    static final int SEARCH_MS = 1_500;
    static final int MIN_PAUSE_MS = 120;

    enum Basis { START, PAUSE, PROPORTIONAL, END }

    record Segment(String segmentId, long startSample, long endSample, Basis startBasis) {}

    ScriptAlignment {
        segments = List.copyOf(segments);
    }

    /** @param parts segment id → spoken text, in script order */
    static ScriptAlignment build(short[] pcm, int rate, List<Map.Entry<String, String>> parts) {
        if (parts.isEmpty() || pcm.length < rate) {
            throw MediaFailure.blocked("MEDIA_ALIGNMENT_INVALID", "Narration is too short to align");
        }
        long total = pcm.length;
        long weight = parts.stream().mapToLong(p -> Math.max(1, p.getValue().codePointCount(0, p.getValue().length()))).sum();
        List<Long> boundaries = new ArrayList<>();
        int estimated = 0;
        long cumulative = 0;
        long previous = 0;
        for (int i = 0; i < parts.size() - 1; i++) {
            cumulative += Math.max(1, parts.get(i).getValue().codePointCount(0, parts.get(i).getValue().length()));
            long expected = total * cumulative / weight;
            long window = (long) rate * SEARCH_MS / 1000;
            long[] pause = longestPause(pcm, rate, Math.max(previous + rate / 10, expected - window),
                    Math.min(total - rate / 10, expected + window));
            long boundary;
            if (pause != null) {
                boundary = (pause[0] + pause[1]) / 2;
            } else {
                boundary = Math.max(previous + 1, Math.min(total - 1, expected));
                estimated++;
            }
            boundaries.add(boundary);
            previous = boundary;
        }
        List<Segment> segments = new ArrayList<>();
        long start = 0;
        for (int i = 0; i < parts.size(); i++) {
            long end = i < boundaries.size() ? boundaries.get(i) : total;
            Basis basis = i == 0 ? Basis.START : boundaryBasis(pcm, rate, start);
            segments.add(new Segment(parts.get(i).getKey(), start, end, basis));
            start = end;
        }
        StringBuilder script = new StringBuilder();
        parts.forEach(p -> script.append(p.getKey()).append('\n').append(p.getValue()).append('\n'));
        return new ScriptAlignment(SCHEMA, rate, total,
                FixtureCatalog.sha256(script.toString().getBytes(StandardCharsets.UTF_8)), segments, estimated);
    }

    private static Basis boundaryBasis(short[] pcm, int rate, long at) {
        int window = rate / 100;
        long from = Math.max(0, at - window);
        long to = Math.min(pcm.length, at + window);
        return rms(pcm, from, to) < threshold() ? Basis.PAUSE : Basis.PROPORTIONAL;
    }

    /** Longest run of 10 ms windows below −40 dBFS inside [from, to), at least {@link #MIN_PAUSE_MS}. */
    static long[] longestPause(short[] pcm, int rate, long from, long to) {
        int window = rate / 100;
        long bestStart = -1;
        long bestEnd = -1;
        long runStart = -1;
        long limit = Math.min(pcm.length, to);
        long s = Math.max(0, from);
        for (; s + window <= limit; s += window) {
            boolean quiet = rms(pcm, s, s + window) < threshold();
            if (quiet && runStart < 0) {
                runStart = s;
            } else if (!quiet && runStart >= 0) {
                if (s - runStart > bestEnd - bestStart) {
                    bestStart = runStart;
                    bestEnd = s;
                }
                runStart = -1;
            }
        }
        if (runStart >= 0 && s - runStart > bestEnd - bestStart) {
            bestStart = runStart;
            bestEnd = s;
        }
        return bestStart >= 0 && (bestEnd - bestStart) * 1000 / rate >= MIN_PAUSE_MS ? new long[] {bestStart, bestEnd}
                : null;
    }

    private static double threshold() {
        return 32768 * Math.pow(10, -40 / 20.0);
    }

    private static double rms(short[] pcm, long from, long to) {
        double sum = 0;
        for (long i = from; i < to; i++) {
            double v = pcm[(int) i];
            sum += v * v;
        }
        return Math.sqrt(sum / Math.max(1, to - from));
    }

    /** Output ranges in milliseconds keyed by segment id. */
    Map<String, int[]> millis() {
        Map<String, int[]> out = new LinkedHashMap<>();
        for (Segment s : segments) {
            out.put(s.segmentId(), new int[] {(int) (s.startSample() * 1000 / sampleRate),
                    (int) (s.endSample() * 1000 / sampleRate)});
        }
        return out;
    }

    int durationMs() {
        return (int) (sampleCount * 1000 / sampleRate);
    }
}
