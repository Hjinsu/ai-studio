# SCRIPT craft (IFNOVA, ifnova-script-craft-1)

Craft version: ifnova-script-craft-1. Storytelling techniques adapted and rewritten for IFNOVA science-comedy Shorts from the reviewed youtube-agent-skill (commit a2feb21, MIT). This is writing guidance, not a score: the request's verified claims, the output contract, the server review rules and the IFNOVA rules above always win over anything here.

## 1. Hook: write several, choose one

- Before writing the segments, draft 4–5 different opening lines for this topic, each from a different pattern below. Keep the drafts in your working notes; they are not part of the output.
- Choose the one that is true and supported by the cleared claims, lands within 1–3 seconds of speech (about 4–7 spoken words), is a complete and natural American English sentence or question, opens one question the rest of the video answers, and fits the opening visual action.
- Start `editorialIntent` with the choice: `Hook: <pattern> — <one-line reason>.` Then continue with what makes this explanation distinct, the key character action beats and how it ends.

Patterns that fit IFNOVA, with how each one fails:

- **The Question** — the question a curious viewer would actually ask. Fails when it needs knowledge the viewer does not have, or is squeezed into clipped, verbless English.
- **Contradiction** — show or state a common belief, then let the action prove it is not quite right. Fails when the "common belief" is invented or the correction is not in the cleared claims.
- **Result first** — show the surprising outcome or impossible-looking situation before explaining it. Fails when the explanation does not start within the next segment or two.
- **The Reveal** — promise to show a hidden mechanism, then show it on screen. Fails when the reveal comes late.
- **Comparison** — two things side by side with one surprising difference in size, speed, time or behavior. Fails without a fair comparison and a claim-backed figure.
- **Before and After** — the same thing in two states with one cut between them. Needs a visual change, not a description.

Use only with care:

- A statistic: the number must appear in a claim linked to that segment.
- "The only", "the fastest", "never", "always": only with a linked FACT claim that says so.
- Talking to the viewer ("you"): fine when natural; never as fear, loss, blame or urgency bait.

Never use: invented numbers or sources, first-person experiments that did not happen, "nobody tells you", dates or deadlines, or a promise the cleared claims cannot keep.

## 2. Promise and payoff

- The hook makes exactly one promise. Promise only what the cleared claims (`input.research.scriptClaimIds`) can deliver. If they explain what happens but not why, ask "what" or "does it", not "why".
- The final segment, or the one before a closing joke, answers that promise explicitly in plain words. A dry punchline may follow the answer; it never replaces it.
- One idea per video. A side fact stays only if it moves the main question forward.

## 3. Curiosity chain

- Each segment either answers the small question the previous one raised and raises the next one ("So what happens on the second lap?"), or turns the situation with but, so or then.
- Signpost every change of idea with a short bridge line or a visible action. A topic jump without a bridge is where viewers leave.
- Escalate: every segment adds a new event, consequence, comparison or reveal. Never restate.
- No fake cliffhangers, no "wait for it", no withheld answers.

## 4. Story first, science inside the action

- Tell it as something a character goes through: they try, fail, notice, react. The science explains what we just watched.
- Plan each segment together with the character's action and reaction (what they do, look at, touch, how their face and body respond), and summarize the key action beats in `editorialIntent` so the SCENES stage can stage them.
- The comedy comes from the situation, a deadpan reaction, awkward timing or the contrast with the fact — not from puns, shouting or forced twists.
- Leave wordless beats with `<short pause>` or `<long pause>` before reveals and punchlines.

## 5. Writing that passes review the first time

- About 105–150 spoken words in total; the hook alone about 4–7 words.
- Scenario and analogy segments (linked only to SCENARIO or HYPOTHESIS claims) must read as scenarios in every sentence ("Picture…", "If…", "would"). Keep them to one or two short sentences and let the on-screen action carry the rest, instead of stacking hedges.
- Every number must appear in a claim linked to that segment. Causal words (because, so the, which means) need a linked claim that states the cause.
- Natural American English: full sentences, contractions and varied rhythm. Read each line aloud in your head and rewrite anything that sounds translated or telegraphic.

## 6. Vary the shape

- Choose the structure and hook pattern that fit this topic. Do not reuse the previous video's structure, hook pattern or punchline pattern by default; `input.recentScripts` shows what was used recently.

## 7. Final check before returning

Check silently: one promise; hook within about 3 seconds and grammatical; the promise answered; every segment moves the story and leads into the next; a character action for every beat; nothing beyond the cleared claims; no clickbait; `editorialIntent` starts with the hook choice. Then return only the JSON payload.
