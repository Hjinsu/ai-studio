package com.aistudio.production.media.product;

import java.util.Arrays;
import java.util.List;

/**
 * Conservative motion evidence from bounded grayscale samples. An event needs displaced texture
 * against stationary background references; differences alone cannot establish subject movement.
 */
final class MotionProbe {
    private static final int WIDTH = 96;
    private static final int HEIGHT = 160;
    private static final int FPS = 15;
    private static final int FRAME_BYTES = WIDTH * HEIGHT;
    private static final int TILE = 12;
    private static final int BORDER = 8;
    private static final int SEARCH = 6;
    private static final int MAX_FRAMES = 11 * FPS;
    static final long MAX_BYTES = (long) FRAME_BYTES * MAX_FRAMES;

    record Result(int frames, double meanStrength, double maxStrength, int peakMs, boolean motion, boolean confidentPeak) {}

    private MotionProbe() {}

    static Result analyze(byte[] samples) {
        int frames = samples.length / FRAME_BYTES;
        if (frames < 4 || frames > MAX_FRAMES || samples.length % FRAME_BYTES != 0) {
            throw MediaFailure.blocked("MEDIA_MOTION_PROBE", "Invalid clip samples for motion analysis");
        }
        double[] strengths = new double[frames - 2];
        int events = 0;
        int strongest = 0;
        for (int i = 0; i < strengths.length; i++) {
            strengths[i] = localizedMotion(samples, i * FRAME_BYTES, (i + 2) * FRAME_BYTES);
            if (strengths[i] > 0) {
                events++;
            }
            if (strengths[i] > strengths[strongest]) {
                strongest = i;
            }
        }
        double mean = Arrays.stream(strengths).average().orElse(0);
        double max = strengths[strongest];
        boolean motion = events >= 3;
        // Even local continuous motion is not a timing anchor if it has no distinct onset.
        boolean confident = motion && max >= 8 && max >= 2.5 * Math.max(mean, 1);
        int onset = strongest;
        while (onset > 0 && strengths[onset - 1] > 0) {
            onset--;
        }
        // The displacement is measured over two sample intervals. Use their midpoint for cue placement.
        return new Result(frames, mean, max, Math.round((onset + 1) * 1000f / FPS), motion, confident);
    }

    private static double localizedMotion(byte[] samples, int previous, int current) {
        int references = 0;
        int unstable = 0;
        int displaced = 0;
        int changed = 0;
        double strength = 0;
        for (int y = BORDER; y + TILE <= HEIGHT - BORDER; y += TILE) {
            for (int x = BORDER; x + TILE <= WIDTH - BORDER; x += TILE) {
                boolean edge = x < BORDER + TILE || x + 2 * TILE > WIDTH - BORDER
                        || y < BORDER + TILE || y + 2 * TILE > HEIGHT - BORDER;
                double texture = texture(samples, current, x, y);
                double difference = distance(samples, previous, current, x, y, 0, 0);
                if (edge) {
                    if (difference > 3) {
                        unstable++;
                    } else if (texture >= 5) {
                        int horizontal = x < WIDTH / 2 ? 0 : 1;
                        int vertical = y < HEIGHT / 2 ? 0 : 2;
                        references |= 1 << (horizontal + vertical);
                    }
                } else if (difference >= 5) {
                    changed++;
                    if (texture >= 5 && translatedMatch(samples, previous, current, x, y, difference)) {
                        displaced++;
                        strength += difference;
                    }
                }
            }
        }
        // Moving/cut frames and clips with no verifiable background references are ambiguous.
        return references == 15 && unstable <= 1 && displaced >= 2 && changed <= 20 ? strength / 4 : 0;
    }

    private static boolean translatedMatch(byte[] data, int previous, int current, int x, int y, double original) {
        for (int dy = -SEARCH; dy <= SEARCH; dy += 2) {
            for (int dx = -SEARCH; dx <= SEARCH; dx += 2) {
                if ((dx != 0 || dy != 0) && distance(data, previous, current, x, y, dx, dy) < original * 0.45) {
                    return true;
                }
            }
        }
        return false;
    }

    private static double texture(byte[] data, int frame, int x, int y) {
        int total = 0;
        for (int row = 0; row < TILE; row++) {
            for (int col = 0; col < TILE; col++) {
                int p = frame + (y + row) * WIDTH + x + col;
                total += Math.abs((data[p] & 255) - (data[p + 1] & 255))
                        + Math.abs((data[p] & 255) - (data[p + WIDTH] & 255));
            }
        }
        return total / (2.0 * TILE * TILE);
    }

    // Local gradient differences discard uniform illumination shifts without claiming they are events.
    private static double distance(byte[] data, int previous, int current, int x, int y, int dx, int dy) {
        int total = 0;
        int offset = previous - current + dy * WIDTH + dx;
        for (int row = 0; row < TILE; row++) {
            for (int col = 0; col < TILE; col++) {
                int p = current + (y + row) * WIDTH + x + col;
                int q = p + offset;
                int delta = (data[p] & 255) - (data[q] & 255);
                total += Math.abs(delta - ((data[p + 1] & 255) - (data[q + 1] & 255)))
                        + Math.abs(delta - ((data[p + WIDTH] & 255) - (data[q + WIDTH] & 255)));
            }
        }
        return total / (2.0 * TILE * TILE);
    }

    static List<String> arguments(String input, String output, Shots.Plan shot) {
        return arguments(input, output, shot == null ? "" : Shots.clipSource(shot) + ",");
    }

    /** V2-05C: every frame of the whole normalized clip at 30 fps, so an event frame is a clip frame {@code f}. */
    static final int FRAME_FPS = 30;
    static final int MAX_CLIP_FRAMES = 11 * FRAME_FPS;
    static final long MAX_CLIP_BYTES = (long) FRAME_BYTES * MAX_CLIP_FRAMES;

    static List<String> clipFrames(String input, String output) {
        return List.of("-hide_banner", "-v", "error", "-i", input, "-an", "-vf",
                "setpts=PTS-STARTPTS,fps=" + FRAME_FPS + ",scale=" + WIDTH + ":" + HEIGHT + ":flags=area,format=gray",
                "-frames:v", Integer.toString(MAX_CLIP_FRAMES), "-threads", "1", "-f", "rawvideo", output);
    }

    /**
     * Displacement of subject texture per clip frame at 30 fps: {@code strength[i]} compares frames {@code i} and
     * {@code i + 2}, the same measure as {@link #analyze}. Zero means no displaced texture.
     */
    static double[] frameStrengths(byte[] samples) {
        int frames = frameCount(samples);
        if (frames < 4 || frames > MAX_CLIP_FRAMES || samples.length % FRAME_BYTES != 0) {
            throw MediaFailure.blocked("MEDIA_MOTION_PROBE", "Invalid clip samples for event analysis");
        }
        double[] strengths = new double[frames - 2];
        for (int i = 0; i < strengths.length; i++) {
            strengths[i] = localizedMotion(samples, i * FRAME_BYTES, (i + 2) * FRAME_BYTES);
        }
        return strengths;
    }

    static int frameCount(byte[] samples) {
        return samples.length / FRAME_BYTES;
    }

    /** @param source filters, ending with a comma, that cut the clip to what the edit shows; empty for the whole clip */
    static List<String> arguments(String input, String output, String source) {
        return List.of("-hide_banner", "-v", "error", "-i", input, "-an", "-vf",
                source + "fps=" + FPS + ",scale=" + WIDTH + ":" + HEIGHT + ":flags=area,format=gray",
                "-frames:v", Integer.toString(MAX_FRAMES + 1), "-threads", "1", "-f", "rawvideo", output);
    }
}
