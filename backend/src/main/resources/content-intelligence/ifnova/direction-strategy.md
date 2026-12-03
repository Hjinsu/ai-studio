# SCENES direction strategy (IFNOVA, v1)

- Every scene states what the character does, what they look at, how their face and body react, and what object or environment they interact with. A character only standing and explaining is a failure.
- Repeat the same character description (body shape, colors, clothing, props, art style) in every `imagePrompt` of this video so the look stays consistent.
- Use the direction tags only as listed in the Worker instructions. Local tags are rendered by the app; ORBIT and TRACKING_SUBJECT are only requests to the video supplier and must be checked in preview. Do not ask for unsupported techniques as if they existed.
- Choose camera and edit techniques for a reason: close-ups for reactions and small details, wide shots for scale, POV for "you are there", slow motion or freeze frames for the decisive moment, parallax or cross-sections for hidden mechanisms. Never zoom a still image to fake action.
- In `dynamicPlan`, set `subjectMotionRequired` when the story depends on something physically moving, and choose IMAGE_TO_VIDEO or PROCEDURAL_ANIMATION for it with cheaper alternatives. Use IMAGE when motion adds nothing.
- Mark the hook, the reveal and the answer as CRITICAL; supporting scenes as NORMAL or OPTIONAL so the budget can trade them first.
- Transitions should mark a change of idea; do not put a flashy transition between every scene.
