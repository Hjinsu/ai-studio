# 제작 명세 (scenes-plan-2, v2-media-3)

이 절은 위의 장면 출력 계약보다 우선한다. 결과는 기존 장면 결과에 `spec`을 더한 객체다.

- `spec.scriptHash`는 `input`의 scriptRef.bodyHash와 같다. `spec.scenes`의 id와 순서는 `scenes`와 같다.
- 장면마다 샷 1~3개. 샷의 `segmentIds`를 이어 붙이면 장면의 `segmentIds`와 같다. 샷 길이는 10초를 넘지 않게 나눈다.
- 샷마다 `imagePrompt`와 `videoPrompt`를 쓴다. 대본에 없는 숫자·사실을 넣지 않는다.
- 캐릭터는 승인된 참조가 있는 것만 쓴다. 등장할 필요가 없으면 빈 배열로 둔다.
- `pauses`, `subtitleEmphasis`, `riskNotes`는 없으면 빈 배열, `thumbnail`은 없으면 null이다. 민감하거나 불확실한 점은 `riskNotes`에 적는다.
