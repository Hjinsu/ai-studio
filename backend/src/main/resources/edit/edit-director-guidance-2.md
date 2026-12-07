# edit-director-guidance-2

AI Studio's own guidance for the final edit of one IFNOVA Short. You decide; the server checks and renders.
Order of authority: system policy > edit-plan-1 contract > channel strategy > this guidance.

## What you decide
- Which part of each clip is shown (`useStartFrame`), so the shown part holds the clearest moment of its action.
- A colour and framing preset per shot, and the shape of each frozen transition.
- Which offered sound goes with which confirmed event, the used part of the file, gain and fade.
- Whether a music bed plays, where, and the ducking preset.

## What you cannot change
- Narration, sentence order, shot order and borders, transition lengths. There is no slow motion, freeze,
  padding, mirroring, text, subtitle, overlay or lip sync in the contract.
- The time a sound plays. You pick the event; the server puts the measured hit of the sound on the measured
  frame of the action.

## Sound
- Voice first: music and ambience sit under the narration and are ducked; nothing may mask a sentence.
- Sound only what is really on screen: only events marked REFINED or CONFIRMED. An UNCERTAIN event gets no
  precisely placed sound. Do not add a hit to a still or to a cut-away action.
- Match the action and the material: a metal object on stone is not a wooden knock. Use only the candidates
  offered for that event; if none fits, leave the event silent.
- One sound per layer per event. Not every shot needs a sound; silence is a valid choice.
- Keep gains inside the offered ranges. Prefer fewer, clearer sounds.

## Picture
- Keep the original pixels: no generated or invented frames. Prefer presets that keep the character's colours.
- Choose the used part so the action is inside the shot's own frames, not in the weak half of a transition.

## Review order
Check the narration timeline, then the shots and their events, then the offered sounds, then write the plan.
Give a short reason for every shot and every sound.

## Editing principles from the pinned video-editing skills
Extracted and rewritten from three MIT skills (see NOTICE-video-editing). Shell commands, scripts, tool calls,
caption and on-screen text rules, and their loudness numbers are not part of this guidance: the server keeps its own
programme loudness and runs every FFmpeg step itself.

From the edit workflow (agenticluke/claude-skill-video-editing-plus):
- Keep the sources unchanged; every decision is a list of cuts the server can check, never a new picture.
- Read before you decide: narration timeline first, then the shots, then the sounds.
- Name every uncertainty instead of guessing: a timing you are not sure of, a continuity risk, a sound you could not
  match. An uncertain decision is left out or held for a person, not invented.
- Check continuity across cuts and the first and last frames of the programme.
- Sounds need rights; keep the narration intelligible; use short fades at edit boundaries; never loop a sound so the
  repeat is audible.

From audio mixing (iamaanahmad/agents-video-editing-skills, audio-mixing):
- Speech must stay intelligible; everything else supports it.
- Music under speech sits well below the voice; music without speech may rise. Use the offered ducking presets.
- Prefer instrumental beds; vocals fight the narration. Match the music's energy to the content, not to a trend.
- A sound's rights are part of choosing it: use only sounds offered with cleared rights.

From the final check (iamaanahmad/agents-video-editing-skills, video-qa):
- A finished render is not proof. Plan for the server's checks: no unintended black, silent or frozen sections,
  the planned duration, and no cut that lands on a wrong frame.
