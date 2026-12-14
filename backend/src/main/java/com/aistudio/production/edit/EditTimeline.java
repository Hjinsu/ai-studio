package com.aistudio.production.edit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The server's time computation for an {@link EditPlan} (V2-05C design 7-5). Claude chooses which sound goes with
 * which confirmed event; where it lands is computed here from integers only, never from a time Claude wrote.
 *
 * <ol>
 * <li>Event: if {@code u <= f < u + need} then {@code t = S - L + (f - u)}; otherwise the action was cut away and gets
 * no sound.</li>
 * <li>Overlap: at border {@code B} an event of the earlier shot is placed only when {@code t < B}, of the later shot
 * only when {@code t >= B}; the other side is the weak picture of the transition.</li>
 * <li>{@code e = t * 1600}. A sound with its hit {@code h} used from {@code a} for {@code len} samples starts at
 * {@code p = e - (h - a)}; {@code a <= h < a + len} is required.</li>
 * <li>{@code p < 0}: cut the front ({@code a -= p, len += p, p = 0}); the hit stays on {@code e}.</li>
 * <li>{@code p + len > T}: cut the end; when the hit no longer remains, the sound is left out.</li>
 * </ol>
 */
public final class EditTimeline {
    private EditTimeline() {}

    /** Where a sound plays: from {@code startSample} on the final audio, file samples {@code [offset, offset+length)}. */
    public record Placement(String soundId, String eventId, long startSample, long offsetSamples, long lengthSamples,
            int gainDb, int fadeMs, long loopSamples, long loopPhase) {}

    public enum Skip { REMOVED_ACTION, WEAK_SIDE, TIME_UNKNOWN, NOT_CONFIRMED, IMPACT_OUTSIDE, IMPACT_CUT,
        NO_IMPACT_POSITION, IMPORTANT_NEEDS_PERSON }

    public record Skipped(String soundId, String eventId, Skip reason) {}

    public record Result(List<Placement> placements, List<Skipped> skipped) {
        /** Important events whose sound could not be placed automatically go to a person, never silently away. */
        public boolean needsPerson() {
            return skipped.stream().anyMatch(s -> s.reason() == Skip.IMPORTANT_NEEDS_PERSON);
        }
    }

    /** Final-timeline frame of an event, or null when the edit does not show it on its own shot's side. */
    static Integer frame(EditInput.Shot shot, int useStart, int f) {
        if (f < useStart || f >= (long) useStart + shot.need()) {
            return null;
        }
        return shot.startFrame() - shot.lead() + (f - useStart);
    }

    public static Result place(EditInput input, EditPlan plan) {
        Map<String, EditInput.Shot> shots = input.shots().stream()
                .collect(Collectors.toMap(EditInput.Shot::id, Function.identity()));
        Map<String, EditPlan.ShotEdit> uses = plan.shots().stream()
                .collect(Collectors.toMap(EditPlan.ShotEdit::shotId, Function.identity()));
        Map<String, EditInput.Event> events = input.events().stream()
                .collect(Collectors.toMap(EditInput.Event::id, Function.identity()));
        Map<String, EditInput.Sound> sounds = input.sounds().stream()
                .collect(Collectors.toMap(EditInput.Sound::id, Function.identity()));
        List<Placement> placed = new ArrayList<>();
        List<Skipped> skipped = new ArrayList<>();
        for (EditPlan.SoundEdit edit : plan.sounds()) {
            EditInput.Sound sound = sounds.get(edit.soundId());
            if (edit.eventId() == null) {
                var shot = shots.get(edit.anchor().shotId());
                long e = ((long) shot.startFrame() + edit.anchor().frame()) * EditInput.SAMPLES_PER_FRAME;
                long len = edit.loop() ? input.totalSamples() - e
                        : Math.min(edit.lengthSamples(), input.totalSamples() - e);
                if (edit.kind() == EditPlan.Kind.BGM) {
                    for (EditPlan.Range range : plan.mix().bgm()) {
                        long start = Math.max(e, (long) range.startFrame() * EditInput.SAMPLES_PER_FRAME);
                        long end = Math.min(e + len, (long) range.endFrame() * EditInput.SAMPLES_PER_FRAME);
                        if (start < end) {
                            placed.add(anchored(edit, start, end - start, start - e));
                        }
                    }
                } else if (len > 0) {
                    placed.add(anchored(edit, e, len, 0));
                }
                continue;
            }
            EditInput.Event event = events.get(edit.eventId());
            Skip reason = null;
            Long e = null;
            if (event.status() != EditInput.EventStatus.CONFIRMED && event.status() != EditInput.EventStatus.REFINED) {
                reason = Skip.NOT_CONFIRMED;
            } else if (event.frame() == null) {
                reason = Skip.TIME_UNKNOWN;
            } else if (sound.impactSample() == null) {
                reason = Skip.NO_IMPACT_POSITION;
            } else {
                var shot = shots.get(event.shotId());
                Integer t = frame(shot, uses.get(shot.id()).useStartFrame(), event.frame());
                if (t == null) {
                    reason = Skip.REMOVED_ACTION;
                } else if (t < shot.startFrame() || t >= shot.endFrame()) {
                    reason = Skip.WEAK_SIDE; // inside a transition, on the side where the other clip dominates
                } else {
                    e = (long) t * EditInput.SAMPLES_PER_FRAME;
                }
            }
            if (e != null) {
                long h = sound.impactSample();
                long a = edit.offsetSamples();
                long len = edit.lengthSamples();
                if (h < a || h >= a + len) {
                    reason = Skip.IMPACT_OUTSIDE;
                } else {
                    long p = e - (h - a);
                    if (p < 0) {
                        a -= p;
                        len += p;
                        p = 0;
                    }
                    len = Math.min(len, input.totalSamples() - p);
                    if (h - a >= len) {
                        reason = Skip.IMPACT_CUT;
                    } else {
                        placed.add(new Placement(edit.soundId(), edit.eventId(), p, a, len, edit.gainDb(),
                                edit.fadeMs(), 0, 0));
                        continue;
                    }
                }
            }
            if (event.important() && reason != Skip.NOT_CONFIRMED && reason != Skip.REMOVED_ACTION) {
                reason = Skip.IMPORTANT_NEEDS_PERSON;
            }
            skipped.add(new Skipped(edit.soundId(), edit.eventId(), reason));
        }
        for (var event : input.events()) {
            if (!event.important() || event.status() == EditInput.EventStatus.REJECTED
                    || placed.stream().anyMatch(p -> event.id().equals(p.eventId()))
                    || skipped.stream().anyMatch(s -> event.id().equals(s.eventId())
                            && (s.reason() == Skip.REMOVED_ACTION || s.reason() == Skip.IMPORTANT_NEEDS_PERSON))) {
                continue;
            }
            var shot = shots.get(event.shotId());
            if (event.frame() == null || frame(shot, uses.get(shot.id()).useStartFrame(), event.frame()) != null) {
                skipped.add(new Skipped(null, event.id(), Skip.IMPORTANT_NEEDS_PERSON));
            }
        }
        return new Result(List.copyOf(placed), List.copyOf(skipped));
    }

    private static Placement anchored(EditPlan.SoundEdit edit, long start, long length, long elapsed) {
        long loop = edit.loop() ? edit.lengthSamples() : 0;
        return new Placement(edit.soundId(), null, start, edit.offsetSamples() + (loop == 0 ? elapsed : 0), length,
                edit.gainDb(), edit.fadeMs(), loop, loop == 0 ? 0 : elapsed % loop);
    }
}
