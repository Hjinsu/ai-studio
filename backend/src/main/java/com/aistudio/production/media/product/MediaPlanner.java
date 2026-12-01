package com.aistudio.production.media.product;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.aistudio.production.contract.DynamicScenePlan;
import com.aistudio.production.contract.DynamicScenePlan.Media;
import com.aistudio.production.contract.DynamicScenePlan.Priority;

/**
 * Chooses the media of each scene after TTS, from the measured narration length of the scene and the remaining
 * request budget (D: dynamic plan). No fixed scene, image, clip or ratio count is imposed: each scene keeps its
 * preferred media unless the budget forces a cheaper acceptable alternative, lowest priority first.
 *
 * <ul>
 * <li>A scene that requires subject motion is only satisfied by a supplier clip or by a procedural sprite
 * animation; a camera move over a still never counts.</li>
 * <li>Text-to-video stays disabled unless explicitly enabled.</li>
 * <li>When no acceptable plan fits, or the measured narration is outside 40–60 s, the plan is held before any
 * image or clip is sent.</li>
 * </ul>
 */
public final class MediaPlanner {
    public static final int MIN_NARRATION_MS = 40_000;
    public static final int MAX_NARRATION_MS = 60_000;
    /** A clip may hold its last frame this long to cover the narration; longer gaps use a still tail. */
    static final int MAX_FREEZE_MS = 1_500;
    /** Slow motion never stretches a clip by more than this factor (no excessive time warping). */
    static final double MAX_SLOW_FACTOR = 2.0;

    public enum Status { READY, HOLD }

    /** Maximum KRW of one image and of one supplier clip of each approved duration (all-in, after FX). */
    public record Prices(BigDecimal imageKrw, Map<Integer, BigDecimal> videoKrwBySeconds, boolean textToVideoEnabled) {
        public Prices {
            Objects.requireNonNull(imageKrw);
            videoKrwBySeconds = Map.copyOf(videoKrwBySeconds);
        }
    }

    public record SceneInput(DynamicScenePlan.Scene intent, Direction direction, int narrationMs) {}

    public record Choice(String sceneId, Media media, int images, int videoSeconds, int clipMs, double slowFactor,
            int freezeMs, int stillTailMs, int narrationMs, boolean subjectMotion, boolean previewMotionCheck,
            BigDecimal costKrw, boolean downgraded) {}

    public record Plan(Status status, List<Choice> choices, BigDecimal totalKrw, List<String> reasons) {
        public Plan {
            choices = List.copyOf(choices);
            reasons = List.copyOf(reasons);
        }
    }

    private MediaPlanner() {}

    public static Plan plan(List<SceneInput> scenes, Prices prices, BigDecimal remainingKrw) {
        List<String> reasons = new ArrayList<>();
        int total = scenes.stream().mapToInt(SceneInput::narrationMs).sum();
        if (total < MIN_NARRATION_MS || total > MAX_NARRATION_MS) {
            reasons.add("NARRATION_OUT_OF_RANGE");
        }
        List<List<Choice>> options = new ArrayList<>();
        for (SceneInput scene : scenes) {
            List<Choice> acceptable = options(scene, prices);
            if (acceptable.isEmpty()) {
                reasons.add((scene.intent().subjectMotionRequired() ? "MOTION_UNSATISFIABLE:" : "NO_MEDIA:")
                        + scene.intent().id());
            }
            options.add(acceptable);
        }
        if (!reasons.isEmpty()) {
            return new Plan(Status.HOLD, List.of(), BigDecimal.ZERO, reasons);
        }
        int[] index = new int[scenes.size()];
        while (sum(options, index).compareTo(remainingKrw) > 0) {
            int best = -1;
            BigDecimal bestSaving = BigDecimal.ZERO;
            for (int i = 0; i < scenes.size(); i++) {
                if (index[i] + 1 >= options.get(i).size()) {
                    continue;
                }
                BigDecimal saving = options.get(i).get(index[i]).costKrw().subtract(options.get(i).get(index[i] + 1).costKrw());
                if (best < 0 || rank(scenes.get(i)) < rank(scenes.get(best))
                        || (rank(scenes.get(i)) == rank(scenes.get(best)) && saving.compareTo(bestSaving) > 0)) {
                    best = i;
                    bestSaving = saving;
                }
            }
            if (best < 0) {
                return new Plan(Status.HOLD, List.of(), sum(options, index), List.of("BUDGET_NO_FIT"));
            }
            index[best]++;
        }
        List<Choice> chosen = new ArrayList<>();
        for (int i = 0; i < scenes.size(); i++) {
            Choice c = options.get(i).get(index[i]);
            chosen.add(index[i] == 0 ? c : new Choice(c.sceneId(), c.media(), c.images(), c.videoSeconds(), c.clipMs(),
                    c.slowFactor(), c.freezeMs(), c.stillTailMs(), c.narrationMs(), c.subjectMotion(),
                    c.previewMotionCheck(), c.costKrw(), true));
        }
        return new Plan(Status.READY, chosen, sum(options, index), List.of());
    }

    /** Acceptable options in preference order, then by falling cost; options that cost more than an earlier one are dropped. */
    static List<Choice> options(SceneInput scene, Prices prices) {
        var intent = scene.intent();
        LinkedHashSet<Media> preference = new LinkedHashSet<>();
        preference.add(intent.media());
        preference.addAll(intent.alternatives());
        // The cheapest local fallbacks always stay available as last resorts, if they satisfy the scene.
        preference.add(Media.PROCEDURAL_ANIMATION);
        preference.add(Media.IMAGE);
        List<Choice> result = new ArrayList<>();
        for (Media media : preference) {
            Choice choice = choice(scene, media, prices);
            if (choice == null || (intent.subjectMotionRequired() && !choice.subjectMotion())) {
                continue;
            }
            if (!result.isEmpty() && choice.costKrw().compareTo(result.getLast().costKrw()) >= 0) {
                continue;
            }
            result.add(choice);
        }
        return result;
    }

    private static Choice choice(SceneInput scene, Media media, Prices prices) {
        String id = scene.intent().id();
        int ms = scene.narrationMs();
        Direction direction = scene.direction();
        return switch (media) {
            case IMAGE -> new Choice(id, media, 1, 0, 0, 1.0, 0, ms, ms, false, false, prices.imageKrw(), false);
            case PROCEDURAL_ANIMATION -> {
                if (direction.subject() == null) {
                    yield null; // a camera move alone is not procedural subject motion
                }
                yield new Choice(id, media, 2, 0, 0, 1.0, 0, ms, ms, true, true,
                        prices.imageKrw().multiply(BigDecimal.TWO), false);
            }
            case IMAGE_TO_VIDEO -> clip(scene, prices, media, prices.imageKrw());
            case TEXT_TO_VIDEO -> prices.textToVideoEnabled() ? clip(scene, prices, media, BigDecimal.ZERO) : null;
        };
    }

    /**
     * Smallest approved clip length that covers the scene with at most a short freeze or allowed slow motion. The
     * generated length ({@code videoSeconds}, what is quoted, reserved and requested) is separate from the edited
     * length ({@code clipMs}): a clip longer than the scene is trimmed to the scene, so edit lengths stay free.
     */
    private static Choice clip(SceneInput scene, Prices prices, Media media, BigDecimal startFrameKrw) {
        int ms = scene.narrationMs();
        boolean slow = scene.direction().edits().contains(Direction.Edit.SLOW_MOTION);
        var durations = prices.videoKrwBySeconds().keySet().stream().sorted().toList();
        if (durations.isEmpty()) {
            return null;
        }
        for (int seconds : durations) {
            int clipMs = seconds * 1000;
            double factor = slow ? Math.min(MAX_SLOW_FACTOR, Math.max(1.0, (double) ms / clipMs)) : 1.0;
            int covered = (int) Math.round(clipMs * factor);
            int gap = Math.max(0, ms - covered);
            if (gap <= MAX_FREEZE_MS || seconds == durations.getLast()) {
                int freeze = Math.min(gap, MAX_FREEZE_MS);
                int still = gap - freeze;
                int usedMs = covered > ms ? ms : clipMs; // factor is 1 here: slow motion only stretches short clips
                if (usedMs < 1_000) {
                    return null; // too short to edit as a clip
                }
                return new Choice(scene.intent().id(), media, media == Media.IMAGE_TO_VIDEO ? 1 : 0, seconds, usedMs,
                        factor, freeze, still, ms, true, true,
                        startFrameKrw.add(prices.videoKrwBySeconds().get(seconds)), false);
            }
        }
        return null;
    }

    private static int rank(SceneInput scene) {
        Priority priority = scene.intent().priority();
        return switch (priority) {
            case OPTIONAL -> 0;
            case NORMAL -> 1;
            case CRITICAL -> 2;
        };
    }

    private static BigDecimal sum(List<List<Choice>> options, int[] index) {
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < index.length; i++) {
            total = total.add(options.get(i).get(index[i]).costKrw());
        }
        return total;
    }
}
