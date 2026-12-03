package com.aistudio.production.stage.fake;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.edit.EditInput;
import com.aistudio.production.edit.EditPlan;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FAKE stand-in for Claude's final edit (V2-05C design 7): reads an {@code edit-request-1} and writes an
 * {@code edit-plan-1}. It follows the edit guidance the way the real editor is asked to: the used part of each clip
 * keeps its measured action inside the shot's own frames, a sound is chosen only from the candidates offered for a
 * REFINED event, uncertain events and shots without action stay silent, and a music bed sits under the narration.
 * No model, account or network is used.
 */
public final class FakeEditor {
    private final JsonMapper json;

    public FakeEditor(JsonMapper json) {
        this.json = json;
    }

    public String plan(String requestText, String inputSha256, int revision) {
        JsonNode request = json.readTree(requestText);
        long requestId = request.path("requestId").asLong();
        Map<String, JsonNode> sounds = new HashMap<>();
        request.path("sounds").forEach(s -> sounds.put(s.path("id").asString(), s));
        Map<String, List<JsonNode>> eventsByShot = new HashMap<>();
        request.path("events").forEach(e -> eventsByShot.computeIfAbsent(e.path("shotId").asString(),
                k -> new ArrayList<>()).add(e));
        List<EditPlan.ShotEdit> shots = new ArrayList<>();
        List<EditPlan.SoundEdit> placed = new ArrayList<>();
        int index = 0;
        for (JsonNode shot : request.path("shots")) {
            String id = shot.path("id").asString();
            int start = shot.path("startFrame").asInt();
            int end = shot.path("endFrame").asInt();
            int in = shot.path("transitionIn").asInt();
            int out = shot.path("transitionOut").asInt();
            int clip = shot.path("clipFrames").asInt();
            int lead = in / 2;
            int need = end - start + lead + (out + 1) / 2;
            int slack = Math.max(0, clip - need);
            JsonNode refined = eventsByShot.getOrDefault(id, List.of()).stream()
                    .filter(e -> "REFINED".equals(e.path("status").asString())).findFirst().orElse(null);
            int use;
            String reason;
            if (refined != null) {
                // the hit in the middle of the shot's own frames
                int f = refined.path("frame").asInt();
                use = Math.clamp(f - lead - (end - start) / 2, 0, slack);
                reason = "keeps the " + refined.path("action").asString().toLowerCase(java.util.Locale.ROOT)
                        + " of the " + refined.path("object").asString() + " inside the shot";
                List<String> offered = new ArrayList<>();
                request.path("candidates").path(refined.path("id").asString()).forEach(c -> offered.add(c.asString()));
                if (!offered.isEmpty()) {
                    JsonNode sound = sounds.get(offered.getFirst());
                    long impact = sound.path("impactSample").asLong();
                    long length = Math.min(sound.path("lengthSamples").asLong(), impact + 28_800);
                    placed.add(new EditPlan.SoundEdit(EditPlan.Kind.valueOf(sound.path("kind").asString()),
                            sound.path("id").asString(), refined.path("id").asString(), null, 0, length, -8, 0, false,
                            "the " + refined.path("material").asString().toLowerCase(java.util.Locale.ROOT)
                                    + " hit on the measured landing"));
                }
            } else {
                use = slack; // no action to keep: the later, livelier part of the clip
                reason = "no measured action; the later part of the clip keeps the movement";
            }
            shots.add(new EditPlan.ShotEdit(id, use, index == 0 ? EditPlan.ColorPreset.WARM : EditPlan.ColorPreset.NONE,
                    EditPlan.Framing.FULL, out == 0 ? EditPlan.TransitionShape.CUT : EditPlan.TransitionShape.FADE,
                    reason));
            index++;
        }
        long total = request.path("totalSamples").asLong();
        List<EditPlan.Range> bgm = new ArrayList<>();
        JsonNode beds = request.path("candidates").path(EditInput.EDIT_POINTS);
        if (!beds.isEmpty()) {
            JsonNode bed = sounds.get(beds.get(0).asString());
            long length = Math.min(bed.path("lengthSamples").asLong(), total);
            placed.add(new EditPlan.SoundEdit(EditPlan.Kind.BGM, bed.path("id").asString(), null,
                    new EditPlan.Anchor(request.path("shots").get(0).path("id").asString(), 0), 0, length, -24, 400,
                    false, "a quiet bed under the narration"));
            bgm.add(new EditPlan.Range(0, (int) (length / EditInput.SAMPLES_PER_FRAME)));
        }
        var plan = new EditPlan(EditPlan.SCHEMA, requestId, revision, inputSha256, shots, placed,
                new EditPlan.Mix(bgm, EditPlan.Ducking.STANDARD, List.of()));
        return PlanningJson.encode(plan).json();
    }
}
