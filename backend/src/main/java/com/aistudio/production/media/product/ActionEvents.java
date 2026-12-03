package com.aistudio.production.media.product;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code motion-events-1} (V2-05C design 6-2). An event has two parts of different strength: an estimate of what
 * happens and roughly when (from vision), and the frame where it really happens, measured on the clip's own frames.
 * Only a measured frame makes an event {@code REFINED}; an estimate alone stays {@code UNCERTAIN} and gets no precisely
 * placed sound. Nothing is taken from the script or the prompt as proof that an action is on screen.
 *
 * <p>This build has no vision supplier: {@link #fakeVision} stands in for it in FAKE production, reading the action the
 * fake clip supplier drew from the same shot description. A real vision estimate is a paid call (design 6-2, U5) and is
 * not implemented.
 */
final class ActionEvents {
    static final String SCHEMA = "motion-events-1";
    static final String POLICY = "impact-refine-1";

    enum Action { FALL_IMPACT, HIT, FOOTSTEP, TEAR }

    enum Material { METAL, WOOD, STONE, GLASS, PAPER, CLOTH, PLASTIC, UNKNOWN }

    /** What vision estimates; the interval is in clip frames and is not a timing anchor. */
    record Estimate(Action action, String object, Material material, Material surface, int fromFrame, int toFrame,
            boolean important) {
        Estimate(Action action, String object, Material material, Material surface, int fromFrame, int toFrame) {
            this(action, object, material, surface, fromFrame, toFrame, false);
        }
    }

    /** One event of {@code motion-events-1}. {@code frame} is null unless it was measured. */
    record Event(String id, String shotId, String clipSha256, Action action, String object, Material material,
            Material surface, int fromFrame, int toFrame, Integer frame, String status, String method, boolean important) {}

    private static final Map<String, Material> MATERIALS = Map.ofEntries(Map.entry("metal", Material.METAL),
            Map.entry("steel", Material.METAL), Map.entry("wrench", Material.METAL), Map.entry("wood", Material.WOOD),
            Map.entry("wooden", Material.WOOD), Map.entry("stone", Material.STONE), Map.entry("glass", Material.GLASS),
            Map.entry("paper", Material.PAPER), Map.entry("notebook", Material.PAPER), Map.entry("cloth", Material.CLOTH),
            Map.entry("plastic", Material.PLASTIC));

    private ActionEvents() {}

    /**
     * FAKE vision: the fake clip supplier animates "X drops a <object> onto a <surface>" as a fall that lands; this
     * reports that action over the whole clip, as an estimate. Other descriptions give no event.
     */
    static List<Estimate> fakeVision(String videoPrompt, int clipFrames) {
        String text = videoPrompt == null ? "" : videoPrompt.toLowerCase(Locale.ROOT);
        int drop = text.indexOf(" drops ");
        if (drop < 0) {
            return List.of();
        }
        int onto = text.indexOf(" onto ", drop);
        String object = (onto < 0 ? text.substring(drop + 7) : text.substring(drop + 7, onto)).replaceFirst("^(a|an|the) ", "")
                .strip();
        String surface = onto < 0 ? "" : text.substring(onto + 6).replaceFirst("^(a|an|the) ", "").strip();
        return List.of(new Estimate(Action.FALL_IMPACT, object, material(object), material(surface), 0, clipFrames));
    }

    static Material material(String words) {
        for (String word : words.split("[^a-z]+")) {
            Material found = MATERIALS.get(word);
            if (found != null) {
                return found;
            }
        }
        return Material.UNKNOWN;
    }

    /** Missed frames inside one movement. */
    static final int GAP = 2;

    /** Below this peak strength the interval has no measurable action. */
    static final double MIN_PEAK = 2.0;

    /**
     * The landing of a fall inside the estimated interval. Movement is what exceeds 25% of the interval's peak (so
     * encoding noise in still parts does not count). The texture tracker misses single frames of a moving object, so
     * gaps of up to {@link #GAP} frames stay inside one movement; the movement with the most moving frames (at least
     * three) is the fall, and it must stop: the three frames after it stay under half that level. {@code strength[i]} spans frames
     * {@code i..i+2}, so the object is down at frame {@code i + 2}. Null when no such stop exists: the event stays
     * uncertain.
     */
    static Integer impactFrame(double[] strengths, int fromFrame, int toFrame) {
        int last = Math.min(toFrame - 2, strengths.length) - 1;
        int first = Math.max(fromFrame, 0);
        double peak = 0;
        for (int i = first; i <= last; i++) {
            peak = Math.max(peak, strengths[i]);
        }
        if (peak < MIN_PEAK) {
            return null;
        }
        double moving = peak * 0.25;
        int bestEnd = -1;
        int bestCount = 0;
        for (int i = first; i <= last; i++) {
            if (strengths[i] <= moving) {
                continue;
            }
            int end = i;
            int count = 1;
            for (int j = i + 1; j <= last && j - end <= GAP + 1; j++) {
                if (strengths[j] > moving) {
                    end = j;
                    count++;
                }
            }
            if (count > bestCount) {
                bestCount = count;
                bestEnd = end;
            }
            i = end;
        }
        if (bestCount < 3 || bestEnd + 3 > last) {
            return null;
        }
        for (int k = 1; k <= 3; k++) {
            if (strengths[bestEnd + k] > moving / 2) {
                return null; // it does not stop: no landing to sound
            }
        }
        return bestEnd + 2;
    }

    /** Refines a classified contact only when nearby clip frames isolate a single short motion onset. */
    static Integer contactFrame(double[] strengths, int fromFrame, int toFrame) {
        if (fromFrame < 0 || toFrame <= fromFrame || toFrame > (long) strengths.length + 2) {
            return null;
        }
        int first = Math.max(1, fromFrame);
        int limit = Math.min(strengths.length - 1, toFrame - 2);
        if (first >= limit) {
            return null;
        }
        double peak = 0;
        for (int i = first; i < limit; i++) {
            peak = Math.max(peak, strengths[i]);
        }
        if (!Double.isFinite(peak) || peak < MIN_PEAK) {
            return null;
        }
        double threshold = peak / 2;
        int onset = -1;
        int last = -1;
        for (int i = first; i < limit; i++) {
            if (strengths[i] >= threshold) {
                if (last >= 0 && i != last + 1) {
                    return null;
                }
                if (onset < 0) {
                    onset = i;
                }
                last = i;
            }
        }
        if (onset < 0 || last == onset || last - onset > 5 || strengths[onset - 1] >= threshold
                || strengths[last + 1] >= threshold) {
            return null;
        }
        return onset + 1; // first observed change, the middle frame of the three-frame motion sample
    }

    static List<Event> events(String shotId, String clipSha256, List<Estimate> estimates, double[] strengths) {
        List<Event> out = new ArrayList<>();
        for (int i = 0; i < estimates.size(); i++) {
            Estimate e = estimates.get(i);
            Integer frame = switch (e.action()) {
                case FALL_IMPACT -> impactFrame(strengths, e.fromFrame(), e.toFrame());
                case HIT, FOOTSTEP, TEAR -> contactFrame(strengths, e.fromFrame(), e.toFrame());
            };
            out.add(new Event(shotId + "#" + (i + 1), shotId, clipSha256, e.action(), e.object(), e.material(),
                    e.surface(), e.fromFrame(), e.toFrame(), frame, frame == null ? "UNCERTAIN" : "REFINED",
                    frame == null ? "NONE" : e.action() == Action.FALL_IMPACT ? POLICY : "contact-refine-1",
                    e.important()));
        }
        return out;
    }
}
