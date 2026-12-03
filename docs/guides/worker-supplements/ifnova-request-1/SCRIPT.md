# 요청 #1 전용 출력 계약 보충 안내 — SCRIPT

이 안내는 **IFNOVA 요청 #1의 SCRIPT 단계에만** 사용한다. 다른 요청과 다른 단계에는 쓰지 않는다.

- 작업 기준은 요청 파일(requestScript)의 `input`과 동결 지시문(`instructionsVersion` `worker-instructions-6+ifnova-strategy-1`, `instructionsSha256`)이다. 이 안내는 동결 지시문을 바꾸거나 대체하지 않는다.
- 콘텐츠 전략, 소재, 사실·근거 기준, 연출 요구는 동결 지시문 그대로다. 이 안내는 새 콘텐츠 요구사항을 추가하지 않는다.
- 이 안내는 **출력 JSON의 형식**(필드 이름, 필수 키, 자료형, null 허용, enum, 정규 JSON)만 보충한다. 동결 지시문의 출력 형식 문구와 이 안내가 다르면 **출력 형식에 한해** 이 안내를 따른다. 서버가 채택하는 형식이 이 안내다.
- 동결 지시문의 "키 순서는 자유" 문구: 결과 파일의 키 순서는 봉투 도구가 정규화하므로 자유다. 다만 아래 계약의 모든 키를 쓴다.

## 출력 계약 (worker-output-contract-2, 서버 결과 스키마에서 생성)

Claude 초안과 Codex 최종본은 모두 아래 계약을 그대로 따른다. 서버는 이 계약과 다른 결과를 채택하지 않는다.

- payload는 JSON 객체 하나다. 마크다운·설명·코드 블록을 붙이지 않는다.
- 서버는 정규 JSON만 받는다. 모든 깊이에서 키를 코드포인트 순으로 정렬하고, 문자열 밖에 공백·줄바꿈을 두지 않는다. 결과 JSON은 읽기 쉬운 형식으로 저장해도 된다. 봉투는 반드시 정규화 기능이 있는 봉투 도구(worker-envelope.ps1)로 만든다. payload를 손으로 봉투에 붙여 넣지 않는다.
- 아래 필드는 **모두 필수 키**다. 키를 생략하지 않는다. `null 가능`으로 표시된 필드나 배열 원소만 값이 없을 때 `null`을 쓴다.
- 아래에 없는 필드는 쓰지 않는다(예: hook, difficulty, notes 같은 필드를 임의로 추가하지 않는다).
- 정수는 소수점·따옴표 없이 쓴다. enum은 표시된 값 중 하나를 대문자 그대로 쓴다. 객체 배열에 문자열을 넣지 않는다.
- 정규 JSON으로 바꾼 payload는 131072바이트 이하다.

필드:
- `language`: 문자열, null 금지. `input.snapshot.language`와 정확히 같은 값
- `segments`: 배열(원소: 객체), null 금지, 원소 null 금지. 1~30개
  각 원소 객체의 필드:
    - `id`: 문자열, null 금지. 비어 있지 않은 고유 ID
    - `narration`: 문자열, null 금지. 비어 있지 않은 낭독 문장
    - `claimIds`: 배열(원소: 문자열), null 가능, 원소 null 가능. `input.research.scriptClaimIds`에 있는 ID만. 사실을 말하는 문장에는 필수, 없으면 권장값은 `[]`
- `hookSegmentIds`: 배열(원소: 문자열), null 금지, 원소 null 가능. 맨 앞 segment ID부터 순서대로(전체 segment 수보다 적게)
- `estimatedDurationMs`: 정수, null 금지. 서버 추정(speech-estimate-1)과 10% 이내의 제출값. 35000~65000ms 제한과 40000~60000ms 목표는 서버가 낭독을 바탕으로 계산한 추정값에 적용한다
- `timingRuleVersion`: 문자열, null 금지. 반드시 "speech-estimate-1"
- `editorialIntent`: 문자열, null 가능. 이 설명의 차별점과 결말 의도(비우지 않기를 권장)
