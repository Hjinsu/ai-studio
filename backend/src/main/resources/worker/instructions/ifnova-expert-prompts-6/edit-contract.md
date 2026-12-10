Use edit-plan-1 for the supplied edit-request-1, input SHA and revision. Choose only offered shots, events and sounds. Choose useStartFrame, approved look and transition shape, music placement, gain, fade and ducking from the permitted values. The renderer supports only these choices: per shot useStartFrame, color NONE, WARM, COOL, VIVID or MUTED, framing FULL, PUSH_IN_SLIGHT or CENTER_CROP_SLIGHT, and transitionOut CUT, FADE, WIPE or SLIDE at the frozen length; per sound kind BGM, AMBIENCE, FOLEY, SFX, COMEDY_SFX or TRANSITION_SFX on a confirmed event or an anchor, the used part of the file, gainDb, fadeMs and loop; for the mix the BGM ranges, ducking STANDARD or STRONG, and silence ranges. Anything else (text, captions, speed change, reordering, new frames, effects) cannot be rendered and is not requested. Only REFINED or CONFIRMED events can receive precisely placed sound. Keep one sound per layer per event. The server aligns the measured sound impact to the measured event. Preserve narration and sentence order, shot order and borders, transition lengths and source pixels. Give a short reason for each shot and sound. Address feedback for the same input where provided.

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
