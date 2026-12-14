- `spec.scriptHash`는 `input`의 scriptRef.bodyHash와 같다. `spec.scenes`의 id와 순서는 `scenes`와 같다.
- 장면마다 샷 1~3개. 샷의 `segmentIds`를 이어 붙이면 장면의 `segmentIds`와 같다. 샷 길이는 10초를 넘지 않게 나눈다.
- 샷마다 `imagePrompt`와 `videoPrompt`를 쓴다. 대본에 없는 숫자·사실을 넣지 않는다.
- 캐릭터는 아래 승인된 참조가 있는 것만 쓴다. 등장할 필요가 없으면 빈 배열로 둔다.
- 프롬프트에 캐릭터를 쓰면 그 샷의 `characters`에 같은 `characterId`·`version`과 구도에 맞는 `view`를 적는다. 모든 샷에서 같은 캐릭터와 버전을 유지한다.
- 캐릭터의 외형을 글로 새로 만들거나 바꾸지 않는다. 비율·색상·의상·안테나·눈 모양과 입·코가 없는 얼굴은 참조 파일을 그대로 따른다. 글에는 자세·동작·구도·배경만 적는다.
- 캐릭터 샷의 `mustNot`에는 참조 파일에 없는 로고·문양·글자·입·코와 외형 변형을 적는다.
- `pauses`, `subtitleEmphasis`, `riskNotes`는 없으면 빈 배열, `thumbnail`은 없으면 null이다. 민감하거나 불확실한 점은 `riskNotes`에 적는다.
Keep scene IDs, order and segment IDs aligned with dynamicPlan. Keep narration and subtitleText equal to the approved segment text joined by single spaces; subtitleText is a compatibility field and does not enable captions. Preserve the existing dynamicPlan, priority, alternatives and soundEvents contract. Use SCREEN_EVENT for visible actions and mark stylized sounds in scientifically silent environments. Do not request procedural animation or unsupported provider options in the attempt pipeline. Use direction framing and transitions only where supported by the contract.
