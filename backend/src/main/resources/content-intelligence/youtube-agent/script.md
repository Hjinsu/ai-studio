# YouTube Agent script guidance (yt-agent-guidance-1, extracted from yt-script)

Extracted from Jake Schincariol's youtube-agent-skill `skills/yt-script/SKILL.md` and `skills/yt-script/hooks.json`
(commit a2feb21, MIT; see NOTICE). Only writing guidance is kept. You have no tools here: nothing is scored by a
program, no file is read, nothing is asked of the user.

Order of authority: system policy > AI Studio output contract > channel strategy (IFNOVA) > this guidance.
Where they differ the earlier one wins. In particular:
- The IFNOVA hook (an event in the first 1-3 seconds) replaces this guidance's "first 15 seconds" timing.
- Length follows the request's own rule (no minimum, at most the stated maximum) and the server's time estimate.
  Do not plan with 150 words per minute.
- There is no channel intro, subscribe pitch, on-screen text, caption or title card in this pipeline.
- Return only the output contract. Do not add hook panels, scores, alternatives or a closing question.

## The opening
The opening does three jobs, or viewers leave: it confirms what the title and topic promised, it opens a question the
viewer cannot close on their own, and it shows that the answer is coming. An opening that only summarises leaks.
- One idea. An opening that carries two promises keeps neither.
- Specific beats big: an exact, verified figure or a concrete event beats "massive" or "incredible".
- Never invent a number, result, name or source. If a figure would help and the verified material does not have it,
  write the line without it.

Pick the opening shape that fits the verified material. Each shape fails in a known way:
- Statistic: a number the viewer did not know, then its consequence. Fails if the number is vague or unverified.
- Mistake: the error the viewer is probably making. Fails unless it is common and checkable at once.
- Contrarian flip: the accepted idea, then why it is wrong. Fails without evidence right after it.
- Reveal: promise a specific thing will be shown, then show it early. Fails if the showing comes late.
- Superlative: the single most extreme of a kind. Fails unless you name what it beat.
- Clock: bound the payoff in time. Fails if the bound is not true.
- Question: the exact question a curious viewer would ask. Fails if it is your question, not theirs.
- Before/after: two states and one cut between them. Fails without a picture of both states.
- Warning: a cost the viewer is about to pay. Fails if the cost is small.
- List: a counted set, the count stated first. Fails unless the count is exact and every item differs in kind.
- Impossible: something that sounds untrue, then the proof. Fails if the proof does not start almost at once.
- Comparison: two named options and one winner. Fails if the losing option is not said.
- Deadline: something changes on a date. Fails unless the date is real and checkable.
- Direct address: name the exact viewer at once. Fails if it addresses everybody.
Shapes that need a named person's result, insider access, the creator's own experiment, a screenshot or a product
stack do not fit this channel's narration; do not use them.

## The shape of the script
1. Opening: as above.
2. The turn: say in one sentence what the video will do, and start doing it. No preamble.
3. The body: one idea per beat. Every beat says what is on screen, not only what is spoken, so each scene has
   something to watch.
4. The payoff: deliver explicitly what the opening promised.
5. The close: one ending, not three.

Before returning, name for yourself which opening shape you used and why it fits this topic; do not write that note
into the output unless the output contract has a field for it.
