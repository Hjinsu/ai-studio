package com.aistudio.production.media.product;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Sentence boundaries of the stored narration PCM for {@code v2-media-3}. The search is the one of
 * {@link ScriptAlignment}; unlike its stored basis, a boundary counts as measured only when the pause that was found is
 * kept with it. A proportional guess that happens to fall on a quiet instant stays an estimate.
 */
record MeasuredAlignment(int schemaVersion, int sampleRate, long sampleCount, String pcmSha256, String scriptSha256,
        List<Segment> segments) {
    static final int SCHEMA = 2;

    /** @param pauseStart start of the measured pause before this segment, null for an estimate or the first segment */
    record Segment(String segmentId, long startSample, long endSample, Long pauseStart, Long pauseEnd) {
        boolean measured() {
            return pauseStart != null;
        }
    }

    MeasuredAlignment {
        segments = List.copyOf(segments);
    }

    /** @param parts segment id → spoken text, in script order */
    static MeasuredAlignment build(short[] pcm, int rate, String pcmSha256, String scriptSha256,
            List<Map.Entry<String, String>> parts) {
        if (parts.isEmpty() || rate < 1 || pcm.length < rate) {
            throw MediaFailure.blocked("MEDIA_ALIGNMENT_INVALID", "Narration is too short to align");
        }
        long total = pcm.length;
        long weight = parts.stream().mapToLong(MeasuredAlignment::weight).sum();
        long window = (long) rate * ScriptAlignment.SEARCH_MS / 1000;
        List<Segment> segments = new ArrayList<>();
        long cumulative = 0;
        long start = 0;
        long[] before = null;
        for (int i = 0; i < parts.size(); i++) {
            long end = total;
            long[] pause = null;
            if (i < parts.size() - 1) {
                cumulative += weight(parts.get(i));
                long expected = total * cumulative / weight;
                pause = ScriptAlignment.longestPause(pcm, rate, Math.max(start + rate / 10, expected - window),
                        Math.min(total - rate / 10, expected + window));
                end = pause != null ? (pause[0] + pause[1]) / 2
                        : Math.max(start + 1, Math.min(total - 1, expected));
            }
            segments.add(new Segment(parts.get(i).getKey(), start, end, before == null ? null : before[0],
                    before == null ? null : before[1]));
            start = end;
            before = pause;
        }
        return new MeasuredAlignment(SCHEMA, rate, total, pcmSha256, scriptSha256, segments);
    }

    private static long weight(Map.Entry<String, String> part) {
        return Math.max(1, part.getValue().codePointCount(0, part.getValue().length()));
    }
}
