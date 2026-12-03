# 요청 #1 전용 출력 계약 보충 안내 — RESEARCH

이 안내는 **IFNOVA 요청 #1의 RESEARCH 단계에만** 사용한다. 다른 요청과 다른 단계에는 쓰지 않는다.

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
- `question`: 문자열, null 금지. `input.question`과 같은 질문(표기만 다를 수 있음)
- `angle`: 문자열, null 금지. `input.angle`과 같은 설명 각도
- `investigations`: 배열(원소: 객체), null 가능, 원소 null 가능. `input.investigationPlan`의 searchQuestion마다 하나씩 결과를 남긴다(권장)
  각 원소 객체의 필드:
    - `id`: 문자열, null 금지. 비어 있지 않은 고유 ID
    - `question`: 문자열, null 금지. 비어 있지 않은 문자열. 계획의 searchQuestion을 그대로 쓰면 대응이 확인된다
    - `requestedEvidence`: 문자열, null 가능
    - `status`: 문자열, null 가능
- `claims`: 배열(원소: 객체), null 금지, 원소 null 가능
  각 원소 객체의 필드:
    - `id`: 문자열, null 금지. 비어 있지 않은 고유 ID
    - `kind`: enum FACT | HYPOTHESIS | SCENARIO | UNVERIFIED, null 금지
    - `text`: 문자열, null 금지. 비어 있지 않은 문자열. 숫자·단위는 원문 표기를 유지한다
    - `evidenceRefs`: 배열(원소: 객체), null 가능, 원소 null 가능. 근거가 없으면 권장값은 빈 배열 `[]`
      각 원소 객체의 필드:
        - `sourceId`: 문자열, null 금지. `sources[].id` 중 하나
        - `locator`: 문자열, null 가능
        - `supportingExcerpt`: 문자열, null 가능. 서버 보유 문서를 참조하면 본문에 있는 인용문이 필수(대소문자·공백 차이만 허용). 보유 문서가 없는 단서는 null 가능하며 근거로 인정되지 않는다
        - `relation`: enum SUPPORTS | CONTRADICTS | INSUFFICIENT, null 금지
    - `uncertainty`: 문자열, null 가능. HYPOTHESIS·SCENARIO이면 필수(전제와 불확실성)
- `sources`: 배열(원소: 객체), null 금지, 원소 null 가능
  각 원소 객체의 필드:
    - `id`: 문자열, null 금지. 비어 있지 않은 고유 ID
    - `origin`: enum RETRIEVED | MODEL_HINT | FAKE | FIXTURE, null 금지. 서버 보유 문서를 인용하면 RETRIEVED, 확인하지 못한 단서는 MODEL_HINT. FAKE·FIXTURE는 쓰지 않는다
    - `status`: enum VERIFIED | UNVERIFIED | FIXTURE, null 금지. VERIFIED는 RETRIEVED이면서 서버 보유 문서(documentHash)와 checkedAtUtc가 있을 때만. 그 밖은 UNVERIFIED
    - `url`: 문자열, null 가능. 공개 http(s) 주소. RETRIEVED는 서버 보유 문서의 url과 같아야 한다
    - `title`: 문자열, null 가능. RETRIEVED는 서버 보유 문서의 title과 같아야 한다. 미검증 단서는 null 가능
    - `publisher`: 문자열, null 가능
    - `checkedAtUtc`: 문자열, null 가능
    - `documentHash`: 문자열, null 가능. 서버 보유 문서 본문의 SHA-256(소문자 16진수)
- `limitations`: 배열(원소: 문자열), null 가능, 원소 null 가능
- `scriptClaimIds`: 배열(원소: 문자열), null 금지, 원소 null 가능. `claims[].id` 중 대본에 쓸 ID. 근거(SUPPORTS)가 있는 FACT가 하나 이상 있어야 하며 UNVERIFIED는 넣지 않는다
