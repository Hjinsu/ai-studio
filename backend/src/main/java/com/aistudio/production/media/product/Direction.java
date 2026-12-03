package com.aistudio.production.media.product;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Machine-readable directing vocabulary for real-media scenes. A scene's {@code direction} may start with
 * bracketed tags, e.g. {@code [CLOSE_UP][PUSH_IN][DROP][FREEZE_HIT] The mug hovers...}. Only listed enum names are
 * accepted; the free text after the tags is editorial and only ever reaches a supplier prompt, never a filter graph
 * or command line.
 *
 * <p>Every tag states how it is realised: {@link Realization#LOCAL} is rendered by the app's fixed FFmpeg templates,
 * {@link Realization#PROMPT} is only a prompt instruction to the image or video supplier (the result must be checked
 * in preview), and {@link Realization#UNSUPPORTED} is recorded as a finding and never claimed as implemented.
 */
public record Direction(Shot shot, Camera camera, Subject subject, Set<Edit> edits, Transition transition,
        Set<Effect> effects, String text, List<String> findings) {

    public enum Realization { LOCAL, PROMPT, UNSUPPORTED }

    /** Composition. Framing comes from the image prompt; close-ups can additionally be reframed locally. */
    public enum Shot {
        WIDE(Realization.PROMPT, "wide shot, full body and environment visible"),
        MEDIUM(Realization.PROMPT, "medium shot, waist up"),
        CLOSE_UP(Realization.LOCAL, "close-up on the face and hands"),
        EXTREME_CLOSE_UP(Realization.LOCAL, "extreme close-up on a single detail"),
        POV(Realization.PROMPT, "first-person point of view"),
        OVER_SHOULDER(Realization.PROMPT, "over-the-shoulder shot"),
        LOW_ANGLE(Realization.PROMPT, "low angle looking up"),
        HIGH_ANGLE(Realization.PROMPT, "high angle looking down"),
        TOP_DOWN(Realization.PROMPT, "top-down overhead view");

        final Realization realization;
        final String prompt;

        Shot(Realization realization, String prompt) {
            this.realization = realization;
            this.prompt = prompt;
        }
    }

    /** Camera movement. On stills these are local reframing moves; on supplier clips they are prompt hints. */
    public enum Camera {
        STATIC(Realization.LOCAL, "locked-off static camera"),
        PUSH_IN(Realization.LOCAL, "slow dolly in"),
        PULL_OUT(Realization.LOCAL, "slow dolly out"),
        TRACK_LEFT(Realization.LOCAL, "camera tracks left"),
        TRACK_RIGHT(Realization.LOCAL, "camera tracks right"),
        TILT_UP(Realization.LOCAL, "camera tilts up"),
        TILT_DOWN(Realization.LOCAL, "camera tilts down"),
        CRASH_ZOOM(Realization.LOCAL, "sudden crash zoom"),
        SHAKE(Realization.LOCAL, "handheld camera shake"),
        PARALLAX(Realization.LOCAL, "layered parallax drift"),
        ORBIT(Realization.PROMPT, "camera orbits around the subject"),
        TRACKING_SUBJECT(Realization.PROMPT, "camera follows the moving subject");

        final Realization realization;
        final String prompt;

        Camera(Realization realization, String prompt) {
            this.realization = realization;
            this.prompt = prompt;
        }
    }

    /** Procedural subject motion of a keyed sprite layer, rendered locally. */
    public enum Subject { DROP, BOUNCE, SPIN, SLIDE_IN, FLOAT, POP, SQUASH, ORBIT_PATH, WOBBLE }

    /** Editing techniques applied locally to the assembled shot. */
    public enum Edit {
        SLOW_MOTION(Realization.LOCAL), FREEZE_HIT(Realization.LOCAL), FREEZE_END(Realization.LOCAL),
        SPEED_RAMP(Realization.UNSUPPORTED), REVERSE(Realization.UNSUPPORTED);

        final Realization realization;

        Edit(Realization realization) {
            this.realization = realization;
        }
    }

    /** Transition into the next shot (fixed xfade templates). */
    public enum Transition {
        CUT("none"), FADE("fade"), FLASH("fadewhite"), WHIP("hblur"), SLIDE("slideleft"), ZOOM("zoomin"),
        IRIS("circleopen");

        final String xfade;

        Transition(String xfade) {
            this.xfade = xfade;
        }
    }

    /** Local visual effects. */
    public enum Effect { IMPACT_FLASH, VIGNETTE, COLOR_POP, DREAM_BLUR }

    private static final Pattern TAG = Pattern.compile("\\G\\s*\\[([A-Z_]{2,24})\\]");

    public Direction {
        edits = edits.isEmpty() ? Set.of() : Set.copyOf(edits);
        effects = effects.isEmpty() ? Set.of() : Set.copyOf(effects);
        findings = List.copyOf(findings);
    }

    /** Parses the leading tags. Unknown or conflicting tags become findings; nothing is guessed. */
    public static Direction parse(String direction, String transitionText) {
        String source = direction == null ? "" : direction;
        Matcher m = TAG.matcher(source);
        Shot shot = null;
        Camera camera = null;
        Subject subject = null;
        Set<Edit> edits = EnumSet.noneOf(Edit.class);
        Set<Effect> effects = EnumSet.noneOf(Effect.class);
        Transition transition = null;
        List<String> findings = new ArrayList<>();
        int end = 0;
        while (m.find()) {
            String tag = m.group(1);
            end = m.end();
            Optional<Shot> s = lookup(Shot.class, tag);
            Optional<Camera> c = lookup(Camera.class, tag);
            Optional<Subject> p = lookup(Subject.class, tag);
            Optional<Edit> e = lookup(Edit.class, tag);
            Optional<Effect> f = lookup(Effect.class, tag);
            Optional<Transition> t = lookup(Transition.class, tag.startsWith("T_") ? tag.substring(2) : "");
            if (s.isPresent()) {
                shot = once(shot, s.get(), findings, "SHOT");
            } else if (c.isPresent()) {
                camera = once(camera, c.get(), findings, "CAMERA");
            } else if (p.isPresent()) {
                subject = once(subject, p.get(), findings, "SUBJECT");
            } else if (e.isPresent()) {
                if (e.get().realization == Realization.UNSUPPORTED) {
                    findings.add("DIRECTION_UNSUPPORTED_" + tag);
                } else {
                    edits.add(e.get());
                }
            } else if (f.isPresent()) {
                effects.add(f.get());
            } else if (t.isPresent()) {
                transition = once(transition, t.get(), findings, "TRANSITION");
            } else {
                findings.add("DIRECTION_UNKNOWN_TAG");
            }
        }
        if (edits.contains(Edit.FREEZE_END) && edits.contains(Edit.FREEZE_HIT)) {
            findings.add("DIRECTION_CONFLICT_FREEZE");
        }
        if (transition == null) {
            transition = fromText(transitionText);
        }
        return new Direction(shot == null ? Shot.MEDIUM : shot, camera == null ? Camera.STATIC : camera, subject,
                edits, transition, effects, source.substring(end).trim(), findings);
    }

    /** Legacy free-text transitions keep their V2-04 meaning: fade when the text says so, otherwise a cut. */
    static Transition fromText(String text) {
        if (text == null) {
            return Transition.CUT;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("fade") || lower.contains("디졸브") || lower.contains("페이드") ? Transition.FADE
                : Transition.CUT;
    }

    /** Prompt hint for the supplier (image or I2V). Contains only fixed English phrases plus editorial text. */
    public String videoPrompt() {
        String base = text.isBlank() ? "" : text + " ";
        return (base + camera.prompt + ". No text, no logos.").trim();
    }

    public String imagePromptHint() {
        return shot.prompt;
    }

    /** True when the shot needs a keyed sprite layer (procedural subject motion or true two-layer parallax). */
    public boolean needsSprite() {
        return subject != null || camera == Camera.PARALLAX;
    }

    private static <T> T once(T current, T next, List<String> findings, String kind) {
        if (current != null && current != next) {
            findings.add("DIRECTION_CONFLICT_" + kind);
            return current;
        }
        return next;
    }

    private static <E extends Enum<E>> Optional<E> lookup(Class<E> type, String name) {
        for (E value : type.getEnumConstants()) {
            if (value.name().equals(name)) {
                return Optional.of(value);
            }
        }
        return Optional.empty();
    }
}
