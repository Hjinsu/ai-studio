package com.aistudio.production.edit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The server's rules for a returned {@link EditPlan} (V2-05C design 7-5 invariants). A plan with any violation is
 * rejected as a whole; nothing in it is applied. Times are not validated here because they are not Claude's: see
 * {@link EditTimeline}.
 */
public final class EditPlanValidator {
    /** Upper bounds so a plan cannot pile up sound (design 8-1 "음량 보호"). */
    public static final int MAX_SOUNDS = 64;
    public static final int MAX_FADE_MS = 2_000;
    public static final int MAX_REASON = 300;

    private EditPlanValidator() {}

    public static List<String> validate(EditInput input, long requestId, int editRevision, EditPlan plan) {
        if (plan == null || plan.shots() == null || plan.sounds() == null) {
            return List.of("plan, shots and sounds are required");
        }
        List<String> errors = new ArrayList<>();
        if (!EditPlan.SCHEMA.equals(plan.schema())) {
            errors.add("schema");
        }
        if (plan.requestId() != requestId || plan.editRevision() != editRevision) {
            errors.add("identity");
        }
        if (!input.inputSha256().equals(plan.inputSha256())) {
            errors.add("inputSha256"); // any changed input makes the plan stale
        }
        Map<String, EditInput.Shot> shots = input.shots().stream()
                .collect(Collectors.toMap(EditInput.Shot::id, Function.identity()));
        Set<String> planned = new HashSet<>();
        for (EditPlan.ShotEdit edit : plan.shots()) {
            if (edit == null) {
                errors.add("null shot");
                continue;
            }
            EditInput.Shot shot = shots.get(edit.shotId());
            if (shot == null || !planned.add(edit.shotId())) {
                errors.add("shot " + edit.shotId());
                continue;
            }
            if (edit.useStartFrame() < 0 || (long) edit.useStartFrame() + shot.need() > shot.clipFrames()) {
                errors.add("shot " + edit.shotId() + " use exceeds its clip"); // no slow motion, freeze or padding
            }
            if (edit.color() == null || edit.framing() == null || edit.transitionOut() == null) {
                errors.add("shot " + edit.shotId() + " preset");
            }
            if ((shot.transitionOut() == 0) != (edit.transitionOut() == EditPlan.TransitionShape.CUT)) {
                errors.add("shot " + edit.shotId() + " transition"); // its length is frozen: only the shape is chosen
            }
            reason(errors, "shot " + edit.shotId(), edit.reason());
        }
        if (!planned.equals(shots.keySet())) {
            errors.add("shots"); // every frozen shot, in the frozen order and borders, and nothing else
        }
        Map<String, EditInput.Sound> sounds = input.sounds().stream()
                .collect(Collectors.toMap(EditInput.Sound::id, Function.identity()));
        Map<String, EditInput.Event> events = input.events().stream()
                .collect(Collectors.toMap(EditInput.Event::id, Function.identity()));
        List<EditPlan.SoundEdit> edits = plan.sounds();
        if (edits.size() > MAX_SOUNDS) {
            errors.add("sounds");
        }
        Map<String, Set<EditPlan.Kind>> layers = new HashMap<>();
        for (EditPlan.SoundEdit edit : edits) {
            if (edit == null) {
                errors.add("null sound");
                continue;
            }
            EditInput.Sound sound = sounds.get(edit.soundId());
            String name = "sound " + edit.soundId();
            if (sound == null || edit.kind() != sound.kind()) {
                errors.add(name + " is not an offered candidate of that kind");
                continue;
            }
            if ((edit.eventId() == null) == (edit.anchor() == null)) {
                errors.add(name + " needs one event or one edit point");
            } else if (edit.eventId() != null) {
                EditInput.Event event = events.get(edit.eventId());
                if (event == null) {
                    errors.add(name + " event");
                } else if (!input.candidates().getOrDefault(edit.eventId(), List.of()).contains(edit.soundId())) {
                    errors.add(name + " was not offered for its event");
                } else if (!layers.computeIfAbsent(edit.eventId(), id -> new HashSet<>()).add(edit.kind())) {
                    errors.add(name + " repeats a layer of its event");
                }
                if ((edit.kind() == EditPlan.Kind.FOLEY || edit.kind() == EditPlan.Kind.SFX)
                        && sound.impactSample() == null) {
                    errors.add(name + " has no measured hit for an action");
                }
            } else {
                EditInput.Shot shot = shots.get(edit.anchor().shotId());
                if (shot == null || edit.anchor().frame() < 0
                        || edit.anchor().frame() >= shot.endFrame() - shot.startFrame()) {
                    errors.add(name + " edit point");
                }
                if (edit.kind() == EditPlan.Kind.FOLEY) {
                    errors.add(name + " Foley belongs to an action"); // never on a place without an action
                } else if (!input.candidates().getOrDefault(EditInput.EDIT_POINTS, List.of()).contains(edit.soundId())) {
                    errors.add(name + " was not offered for edit points");
                }
            }
            if (edit.offsetSamples() < 0 || edit.lengthSamples() < 1
                    || edit.offsetSamples() > sound.lengthSamples()
                    || edit.lengthSamples() > sound.lengthSamples() - edit.offsetSamples()) {
                errors.add(name + " range");
            }
            if (edit.gainDb() < sound.minGainDb() || edit.gainDb() > sound.maxGainDb()) {
                errors.add(name + " gain");
            }
            if (edit.fadeMs() < 0 || edit.fadeMs() > MAX_FADE_MS) {
                errors.add(name + " fade");
            }
            if (edit.loop() && (!sound.loopable() || (edit.kind() != EditPlan.Kind.BGM && edit.kind() != EditPlan.Kind.AMBIENCE))) {
                errors.add(name + " loop");
            }
            reason(errors, name, edit.reason());
        }
        long frames = input.totalSamples() / EditInput.SAMPLES_PER_FRAME;
        if (plan.mix() == null || plan.mix().ducking() == null || plan.mix().bgm() == null) {
            errors.add("mix");
        } else {
            long beds = edits.stream().filter(edit -> edit != null && edit.kind() == EditPlan.Kind.BGM).count();
            if (edits.size() - beds + beds * plan.mix().bgm().size() > MAX_SOUNDS) {
                errors.add("mix expands beyond the layer limit");
            }
            int priorEnd = 0;
            for (var range : plan.mix().bgm()) {
                if (range != null && range.startFrame() < priorEnd) {
                    errors.add("bgm ranges overlap or are out of order");
                }
                if (range != null) {
                    priorEnd = range.endFrame();
                }
            }
            for (var range : concat(plan.mix().bgm(), plan.mix().silence())) {
                if (range == null || range.startFrame() < 0 || range.endFrame() <= range.startFrame() || range.endFrame() > frames) {
                    errors.add("mix range");
                }
            }
        }
        return List.copyOf(errors);
    }

    private static List<EditPlan.Range> concat(List<EditPlan.Range> a, List<EditPlan.Range> b) {
        List<EditPlan.Range> all = new ArrayList<>(a == null ? List.of() : a);
        all.addAll(b == null ? List.of() : b);
        return all;
    }

    private static void reason(List<String> errors, String name, String reason) {
        if (reason == null || reason.isBlank() || reason.length() > MAX_REASON) {
            errors.add(name + " reason");
        }
    }
}
