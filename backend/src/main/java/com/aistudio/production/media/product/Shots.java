package com.aistudio.production.media.product;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import com.aistudio.production.media.product.Direction.Camera;
import com.aistudio.production.media.product.Direction.Edit;
import com.aistudio.production.media.product.Direction.Effect;
import com.aistudio.production.media.product.Direction.Shot;
import com.aistudio.production.media.product.Direction.Subject;
import com.aistudio.production.media.product.Direction.Transition;

/**
 * Fixed FFmpeg templates for real-media shots (1080×1920, CFR 30, yuv420p, no audio). Every value placed in a
 * graph is a range-checked number or an enum-selected template; no AI text or path is interpolated.
 *
 * <p>Shots are rendered one by one and then assembled. Each shot has a nominal output start and duration derived
 * from its measured narration; a shot with a non-cut outgoing transition is rendered longer by the overlap, and the
 * next shot fades in at its own nominal start, so transitions never move later shots off the narration.
 */
final class Shots {
    static final int FPS = 30;
    static final int TRANSITION_MS = 300;
    static final int FLASH_MS = 160;

    enum Kind { STILL, SPRITE, CLIP }

    /**
     * @param startMs nominal output start; {@code durationMs} nominal length (narration)
     * @param clipMs source clip length (CLIP only); {@code slowFactor} ≥ 1 stretches it
     * @param freezeMs frames held at the hit (FREEZE_HIT, at {@code hitMs} source time) or at the clip end
     * @param stillTailMs remaining time shown as a still of the start frame after the clip
     */
    record Plan(String sceneId, Kind kind, Direction direction, int startMs, int durationMs, int clipMs,
            double slowFactor, int hitMs, int freezeMs, int stillTailMs, Transition transitionOut) {
        Plan {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(direction);
            if (startMs < 0 || durationMs < 500 || durationMs > 60_000 || slowFactor < 1.0
                    || slowFactor > MediaPlanner.MAX_SLOW_FACTOR || freezeMs < 0 || freezeMs > 3_000
                    || stillTailMs < 0 || hitMs < 0) {
                throw MediaFailure.blocked("MEDIA_SHOT_INVALID", "Shot timing is out of range");
            }
            if (kind == Kind.CLIP && (clipMs < 500 || clipMs > 10_000
                    || Math.round(clipMs * slowFactor) + freezeMs + stillTailMs != durationMs)) {
                throw MediaFailure.blocked("MEDIA_SHOT_INVALID", "Clip timing does not cover the narration");
            }
            if (kind == Kind.SPRITE && direction.subject() == null && direction.camera() != Camera.PARALLAX) {
                throw MediaFailure.blocked("MEDIA_SHOT_INVALID", "Sprite shot needs a subject preset or parallax");
            }
        }

        int overlapMs() {
            return transitionOut == null || transitionOut == Transition.CUT ? 0 : TRANSITION_MS;
        }

        /** Rendered length: the nominal duration plus the outgoing transition overlap. */
        /** Same shot with the freeze point moved to the clip's measured action peak. */
        Plan withHit(int sourceMs) {
            return new Plan(sceneId, kind, direction, startMs, durationMs, clipMs, slowFactor,
                    Math.max(0, Math.min(sourceMs, clipMs)), freezeMs, stillTailMs, transitionOut);
        }

        int renderedMs() {
            return durationMs + overlapMs();
        }

        int frames() {
            return Math.round(renderedMs() * FPS / 1000f);
        }

        /** Output time (ms from video start) of a moment of the shot's source (clip time or shot-local time). */
        int outputMs(int sourceMs) {
            if (kind != Kind.CLIP) {
                return startMs + Math.min(sourceMs, durationMs);
            }
            if (sourceMs < 0 || sourceMs > clipMs) {
                throw MediaFailure.blocked("MEDIA_CUE_OUT_OF_CLIP", "Event time is outside the clip");
            }
            int t = (int) Math.round(sourceMs * slowFactor);
            if (direction.edits().contains(Edit.FREEZE_HIT) && sourceMs > hitMs) {
                t += freezeMs;
            }
            return startMs + t;
        }
    }

    private Shots() {}

    // ------------------------------------------------------------------ still / sprite background

    /** Zoompan camera of a still, with optional close-up reframing. Input 0 is the normalized image. */
    static String still(Plan plan) {
        return "[0:v]scale=2160:3840:force_original_aspect_ratio=increase:flags=lanczos,crop=2160:3840,setsar=1,"
                + "zoompan=" + camera(plan.direction().camera(), plan.direction().shot(), plan.frames())
                + ":d=" + plan.frames() + ":s=1080x1920:fps=30,setsar=1,format=yuv420p[bg];\n"
                + "[bg]" + effects(plan, false) + "settb=1/30,setpts=PTS-STARTPTS[vout]\n";
    }

    static String camera(Camera camera, Shot shot, int frames) {
        int n = Math.max(1, frames - 1);
        String t = "(on/" + n + ")";
        String ease = "(" + t + "*" + t + "*(3-2*" + t + "))";
        String base = switch (shot) {
            case CLOSE_UP -> "1.35";
            case EXTREME_CLOSE_UP -> "1.7";
            default -> "1";
        };
        String cx = "iw/2-(iw/zoom/2)";
        String cy = "ih/2-(ih/zoom/2)";
        String travelX = "(iw-iw/zoom)";
        String travelY = "(ih-ih/zoom)";
        return switch (camera) {
            case STATIC, ORBIT, TRACKING_SUBJECT -> "z='" + base + "':x='" + cx + "':y='" + cy + "'";
            case PUSH_IN -> "z='" + base + "*(1+0.15*" + ease + ")':x='" + cx + "':y='" + cy + "'";
            case PULL_OUT -> "z='" + base + "*(1.15-0.15*" + ease + ")':x='" + cx + "':y='" + cy + "'";
            case TRACK_LEFT -> "z='" + base + "*1.15':x='" + travelX + "*(1-" + ease + ")':y='" + cy + "'";
            case TRACK_RIGHT -> "z='" + base + "*1.15':x='" + travelX + "*" + ease + "':y='" + cy + "'";
            case TILT_UP -> "z='" + base + "*1.15':x='" + cx + "':y='" + travelY + "*(1-" + ease + ")'";
            case TILT_DOWN -> "z='" + base + "*1.15':x='" + cx + "':y='" + travelY + "*" + ease + "'";
            case PARALLAX -> "z='" + base + "*1.12':x='" + travelX + "*(0.35+0.3*" + ease + ")':y='" + cy + "'";
            case CRASH_ZOOM -> {
                int p = Math.max(1, (int) Math.round(frames * 0.4));
                yield "z='" + base + "*if(lt(on," + p + "),1,min(1.4,1+0.4*(on-" + p + ")/5))':x='" + cx
                        + "':y='" + cy + "'";
            }
            case SHAKE -> "z='" + base + "*1.08':x='" + cx + "+14*sin(on*1.9)+9*sin(on*3.7)':y='" + cy
                    + "+12*cos(on*2.3)+7*sin(on*4.1)'";
        };
    }

    // ------------------------------------------------------------------ procedural sprite animation

    /** Sprite subject geometry: width 46% of the frame, resting centre at 55% height. */
    static final int SPRITE_W = 500;
    static final int REST_Y = 1056;

    /**
     * Background still (input 0) plus a chroma-keyed sprite (input 1, looped for the shot length) moving with a
     * fixed procedural preset. The sprite's key event (impact, apex, arrival) is known exactly from the preset.
     */
    static String sprite(Plan plan) {
        var d = plan.direction();
        double seconds = plan.renderedMs() / 1000.0;
        StringBuilder g = new StringBuilder();
        g.append("[0:v]scale=2160:3840:force_original_aspect_ratio=increase:flags=lanczos,crop=2160:3840,setsar=1,")
                .append("zoompan=").append(camera(d.camera(), d.shot(), plan.frames())).append(":d=")
                .append(plan.frames()).append(":s=1080x1920:fps=30,setsar=1,format=yuva420p[bg];\n");
        g.append("[1:v]format=rgba,colorkey=0x00FF00:0.32:0.08,scale=").append(SPRITE_W)
                .append(":-2:flags=lanczos,setsar=1,fps=30,trim=end_frame=").append(plan.frames())
                .append(",setpts=PTS-STARTPTS");
        Subject subject = d.subject();
        if (subject == Subject.SPIN) {
            g.append(",rotate=a='2*PI*t/1.6':c=none:ow='hypot(iw,ih)':oh='hypot(iw,ih)'");
        } else if (subject == Subject.WOBBLE) {
            g.append(",rotate=a='0.18*sin(2*PI*t*1.2)':c=none:ow='hypot(iw,ih)':oh='hypot(iw,ih)'");
        } else if (subject == Subject.POP) {
            g.append(",scale=w='trunc(iw*if(lt(t,0.25),max(0.05,t/0.25*1.12),if(lt(t,0.4),1.12-0.12*(t-0.25)/0.15,1))/2)*2'")
                    .append(":h=-2:eval=frame");
        } else if (subject == Subject.SQUASH) {
            g.append(",scale=w='trunc(iw*(1+0.16*sin(2*PI*t*1.4))/2)*2':h='trunc(ih*(1-0.16*sin(2*PI*t*1.4))/2)*2'")
                    .append(":eval=frame");
        }
        g.append("[sp];\n[bg][sp]overlay=x='").append(spriteX(subject, seconds)).append("':y='")
                .append(spriteY(subject, seconds)).append("':eval=frame:format=auto,format=yuv420p[comp];\n");
        g.append("[comp]").append(effects(plan, false)).append("settb=1/30,setpts=PTS-STARTPTS[vout]\n");
        return g.toString();
    }

    /** Shot-local time (ms) of the preset's key event, used as an exact screen-event anchor. */
    static Map<String, Integer> spriteEvents(Subject subject, int durationMs) {
        Map<String, Integer> events = new LinkedHashMap<>();
        if (subject == null) {
            return events;
        }
        switch (subject) {
            case DROP -> events.put("impact", 700);
            case BOUNCE -> {
                events.put("impact", 0);
                events.put("bounce", 625);
            }
            case SLIDE_IN -> events.put("arrival", 600);
            case POP -> events.put("pop", 250);
            case SPIN, FLOAT, SQUASH, ORBIT_PATH, WOBBLE -> events.put("start", 0);
        }
        events.replaceAll((k, v) -> Math.min(v, durationMs));
        return events;
    }

    private static String spriteX(Subject subject, double seconds) {
        String centre = "(main_w-overlay_w)/2";
        if (subject == null) {
            // two-layer parallax: the foreground drifts against the background
            return centre + "-90*(t/" + fmt(seconds) + ")";
        }
        return switch (subject) {
            case SLIDE_IN -> "if(lt(t,0.6),main_w-(main_w-" + centre + ")*(1-pow(1-t/0.6,3))," + centre + ")";
            case ORBIT_PATH -> centre + "+260*cos(2*PI*t/3)";
            default -> centre;
        };
    }

    private static String spriteY(Subject subject, double seconds) {
        String rest = "(" + REST_Y + "-overlay_h/2)";
        if (subject == null) {
            return rest;
        }
        return switch (subject) {
            // gravity drop over 0.7 s from above the frame onto the resting line
            case DROP -> "if(lt(t,0.7),-overlay_h+(" + rest + "+overlay_h)*pow(t/0.7,2)," + rest + ")";
            case BOUNCE -> rest + "-320*abs(sin(PI*t/0.625))*exp(-1.1*t)";
            case FLOAT -> rest + "+28*sin(2*PI*t/2.4)";
            case ORBIT_PATH -> rest + "+120*sin(2*PI*t/3)";
            default -> rest;
        };
    }

    // ------------------------------------------------------------------ supplier clip

    /**
     * Input 0 is the supplier clip, input 1 the start frame (for a still tail). The clip's own audio is never
     * mapped. Slow motion stretches timestamps (bounded), freezes hold a frame, and the still tail continues on the
     * start frame with a slow push-in.
     */
    static String clipSource(Plan plan) {
        // Normalize the time origin before trimming. The end is exclusive and precedes resampling.
        return "setpts=PTS-STARTPTS,trim=start=0:end=" + fmt(plan.clipMs() / 1000.0)
                + ",setpts=PTS-STARTPTS,scale=1080:1920:force_original_aspect_ratio=increase:flags=lanczos,"
                + "crop=1080:1920,setsar=1,fps=30,format=yuv420p";
    }

    static String clip(Plan plan) {
        var d = plan.direction();
        StringBuilder g = new StringBuilder("[0:v]").append(clipSource(plan));
        if (plan.slowFactor() > 1.0) {
            g.append(",setpts=").append(fmt(plan.slowFactor())).append("*PTS,fps=30");
        }
        boolean hit = d.edits().contains(Edit.FREEZE_HIT) && plan.freezeMs() > 0;
        if (hit) {
            double at = Math.round(plan.hitMs() * plan.slowFactor()) / 1000.0;
            g.append(",split=2[ca][cb];\n[ca]trim=end=").append(fmt(at)).append(",setpts=PTS-STARTPTS,tpad=stop_mode=clone:")
                    .append("stop_duration=").append(fmt(plan.freezeMs() / 1000.0)).append("[c1];\n[cb]trim=start=")
                    .append(fmt(at)).append(",setpts=PTS-STARTPTS[c2];\n[c1][c2]concat=n=2:v=1:a=0");
        } else if (plan.freezeMs() > 0) {
            g.append(",tpad=stop_mode=clone:stop_duration=").append(fmt(plan.freezeMs() / 1000.0));
        }
        g.append(",settb=1/30,setpts=PTS-STARTPTS[clip];\n");
        String last = "clip";
        int tail = plan.stillTailMs() + plan.overlapMs();
        if (tail > 0) {
            int frames = Math.max(1, Math.round(tail * FPS / 1000f));
            g.append("[1:v]scale=2160:3840:force_original_aspect_ratio=increase:flags=lanczos,crop=2160:3840,setsar=1,")
                    .append("zoompan=").append(camera(Camera.PUSH_IN, Shot.MEDIUM, frames)).append(":d=").append(frames)
                    .append(":s=1080x1920:fps=30,setsar=1,format=yuv420p,settb=1/30,setpts=PTS-STARTPTS[tail];\n")
                    .append("[clip][tail]concat=n=2:v=1:a=0[joined];\n");
            last = "joined";
        }
        g.append("[").append(last).append("]").append(effects(plan, true)).append("trim=end_frame=")
                .append(plan.frames()).append(",settb=1/30,setpts=PTS-STARTPTS[vout]\n");
        return g.toString();
    }

    // ------------------------------------------------------------------ effects and assembly

    private static String effects(Plan plan, boolean clip) {
        StringBuilder g = new StringBuilder();
        var d = plan.direction();
        Integer hit = hitShotMs(plan);
        if (d.effects().contains(Effect.IMPACT_FLASH) && hit != null) {
            double at = hit / 1000.0;
            g.append("eq=eval=frame:brightness='0.55*exp(-pow((t-").append(fmt(at)).append(")*14,2))',");
        }
        if (d.effects().contains(Effect.COLOR_POP)) {
            g.append("eq=saturation=1.35:contrast=1.06,");
        }
        if (d.effects().contains(Effect.DREAM_BLUR)) {
            g.append("gblur=sigma=3,");
        }
        if (d.effects().contains(Effect.VIGNETTE)) {
            g.append("vignette=angle=PI/5,");
        }
        if (d.edits().contains(Edit.FREEZE_END) && !clip) {
            int keep = Math.max(1, plan.frames() - Math.round(Math.min(900, plan.durationMs() / 3) * FPS / 1000f));
            g.append("trim=end_frame=").append(keep).append(",tpad=stop_mode=clone:stop=")
                    .append(plan.frames() - keep).append(",");
        }
        return g.toString();
    }

    /** Shot-local time of the main hit: the sprite event, the clip freeze point, or the crash-zoom moment. */
    static Integer hitShotMs(Plan plan) {
        var d = plan.direction();
        if (plan.kind() == Kind.SPRITE && d.subject() != null) {
            return spriteEvents(d.subject(), plan.durationMs()).values().stream().findFirst().orElse(null);
        }
        if (plan.kind() == Kind.CLIP && d.edits().contains(Edit.FREEZE_HIT)) {
            return (int) Math.round(plan.hitMs() * plan.slowFactor());
        }
        if (d.camera() == Camera.CRASH_ZOOM) {
            return (int) Math.round(plan.renderedMs() * 0.4);
        }
        return null;
    }

    /** Joins rendered shots (inputs 0..n-1): cuts concatenate, other transitions use xfade at the next start. */
    static String assemble(List<Plan> plans) {
        StringBuilder g = new StringBuilder();
        for (int i = 0; i < plans.size(); i++) {
            // decoded intermediates carry the muxer time base; xfade and concat need identical parameters
            g.append("[").append(i).append(":v]fps=30,settb=1/30,setpts=PTS-STARTPTS,setsar=1,format=yuv420p[s")
                    .append(i).append("];\n");
        }
        String current = "s0";
        for (int i = 1; i < plans.size(); i++) {
            Plan previous = plans.get(i - 1);
            String next = "j" + i;
            if (previous.overlapMs() == 0) {
                g.append("[").append(current).append("][s").append(i).append("]concat=n=2:v=1:a=0,settb=1/30[")
                        .append(next).append("];\n");
            } else {
                g.append("[").append(current).append("][s").append(i).append("]xfade=transition=")
                        .append(previous.transitionOut().xfade).append(":duration=").append(fmt(TRANSITION_MS / 1000.0))
                        .append(":offset=").append(fmt(plans.get(i).startMs() / 1000.0)).append(",settb=1/30[")
                        .append(next).append("];\n");
            }
            current = next;
        }
        int total = plans.getLast().startMs() + plans.getLast().durationMs();
        g.append("[").append(current).append("]trim=end_frame=").append(Math.round(total * FPS / 1000f))
                .append(",scale=out_color_matrix=bt709:out_range=tv,format=yuv420p,")
                .append("setparams=range=tv:color_primaries=bt709:color_trc=bt709:colorspace=bt709[vout]\n");
        return g.toString();
    }

    /** Builds consecutive shot plans from media choices; the last shot never has an outgoing transition. */
    static List<Plan> timeline(List<MediaPlanner.Choice> choices, List<Direction> directions) {
        List<Plan> plans = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < choices.size(); i++) {
            var c = choices.get(i);
            var d = directions.get(i);
            Transition out = i == choices.size() - 1 ? null : d.transition();
            Kind kind = switch (c.media()) {
                case IMAGE_TO_VIDEO, TEXT_TO_VIDEO -> Kind.CLIP;
                case PROCEDURAL_ANIMATION -> Kind.SPRITE;
                case IMAGE -> Kind.STILL;
            };
            int clipMs = kind == Kind.CLIP ? c.clipMs() : 0;
            int hit = kind == Kind.CLIP && d.edits().contains(Edit.FREEZE_HIT) ? clipMs / 2 : 0;
            plans.add(new Plan(c.sceneId(), kind, d, start, c.narrationMs(), clipMs, c.slowFactor(), hit,
                    c.freezeMs(), c.stillTailMs(), out));
            start += c.narrationMs();
        }
        return plans;
    }

    static String fmt(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
