# 요청 #1 전용 출력 계약 보충 안내 — SCENES

이 안내는 **IFNOVA 요청 #1의 SCENES 단계에만** 사용한다. 다른 요청과 다른 단계에는 쓰지 않는다.

- 작업 기준은 요청 파일(requestScript)의 `input`과 동결 지시문(`instructionsVersion` `worker-instructions-6+ifnova-strategy-1`, `instructionsSha256`)이다. 이 안내는 동결 지시문을 바꾸거나 대체하지 않는다.
- 콘텐츠 전략, 소재, 사실·근거 기준, 연출 요구는 동결 지시문 그대로다. 이 안내는 새 콘텐츠 요구사항을 추가하지 않는다.
- 이 안내는 **출력 JSON의 형식**(필드 이름, 필수 키, 자료형, null 허용, enum, 정규 JSON)만 보충한다. 동결 지시문의 출력 형식 문구와 이 안내가 다르면 **출력 형식에 한해** 이 안내를 따른다. 서버가 채택하는 형식이 이 안내다.
- 동결 지시문의 "키 순서는 자유" 문구: 결과 파일의 키 순서는 봉투 도구가 정규화하므로 자유다. 다만 아래 계약의 모든 키를 쓴다.
- 동결 지시문의 "subtitleText는 내레이션 요약" 문구 대신 `subtitleText`에는 그 장면의 `narration`과 **정확히 같은 문자열**을 쓴다(요약·수정 금지). 이것은 서버 계약을 위한 데이터 값이다. IFNOVA 자체 자막은 계속 OFF이며 화면에 자막을 넣지 않는다.

## 출력 계약 (worker-output-contract-2, 서버 결과 스키마에서 생성)

Claude 초안과 Codex 최종본은 모두 아래 계약을 그대로 따른다. 서버는 이 계약과 다른 결과를 채택하지 않는다.

- payload는 JSON 객체 하나다. 마크다운·설명·코드 블록을 붙이지 않는다.
- 서버는 정규 JSON만 받는다. 모든 깊이에서 키를 코드포인트 순으로 정렬하고, 문자열 밖에 공백·줄바꿈을 두지 않는다. 결과 JSON은 읽기 쉬운 형식으로 저장해도 된다. 봉투는 반드시 정규화 기능이 있는 봉투 도구(worker-envelope.ps1)로 만든다. payload를 손으로 봉투에 붙여 넣지 않는다.
- 아래 필드는 **모두 필수 키**다. 키를 생략하지 않는다. `null 가능`으로 표시된 필드나 배열 원소만 값이 없을 때 `null`을 쓴다.
- 아래에 없는 필드는 쓰지 않는다(예: hook, difficulty, notes 같은 필드를 임의로 추가하지 않는다).
- 정수는 소수점·따옴표 없이 쓴다. enum은 표시된 값 중 하나를 대문자 그대로 쓴다. 객체 배열에 문자열을 넣지 않는다.
- 정규 JSON으로 바꾼 payload는 131072바이트 이하다.

필드:
- `visualStyle`: 문자열, null 금지. 비어 있지 않은 공통 화풍. 채널 visualStyle과 vertical(세로) 구도를 포함한다
- `scenes`: 배열(원소: 객체), null 금지, 원소 null 금지. 1~20개. 모든 script segment를 대본 순서대로 정확히 한 번씩 덮는다
  각 원소 객체의 필드:
    - `id`: 문자열, null 금지. 비어 있지 않은 고유 ID
    - `order`: 정수, null 금지. 1부터 재생 순서대로 1씩 증가
    - `segmentIds`: 배열(원소: 문자열), null 금지, 원소 null 금지. 1개 이상, 대본 순서
    - `estimatedDurationMs`: 정수, null 금지. 양의 정수. 모든 장면 합계가 `input.script.estimatedDurationMs`와 ±500ms 이내
    - `narration`: 문자열, null 금지. 장면 segment들의 narration을 공백 하나로 이어 붙인 문자열과 정확히 같다
    - `visualDescription`: 문자열, null 금지. 비어 있지 않음. 낭독에 없는 숫자·사실을 추가하지 않는다
    - `imagePrompt`: 문자열, null 금지. 비어 있지 않음. 생성 이미지를 실제 사진·영상처럼 표현하지 않는다
    - `direction`: 문자열, null 금지. 비어 있지 않음. 앞쪽 대괄호 태그 + 연출 설명
    - `transition`: 문자열, null 가능. 다음 장면 전환(비우지 않기를 권장)
    - `subtitleText`: 문자열, null 금지. `narration`과 정확히 같은 문자열(요약 금지)
- `dynamicPlan`: 객체, null 금지. Worker SCENES에서는 필수(생략·null 금지)
  객체 필드:
    - `schemaVersion`: 정수, null 금지. 반드시 1
    - `scenes`: 배열(원소: 객체), null 금지, 원소 null 금지. `scenes`와 같은 개수·순서, 같은 id·segmentIds
      각 원소 객체의 필드:
        - `id`: 문자열, null 금지
        - `segmentIds`: 배열(원소: 문자열), null 금지, 원소 null 금지
        - `estimatedDurationMs`: 정수, null 금지. 1~60000
        - `media`: enum IMAGE | IMAGE_TO_VIDEO | TEXT_TO_VIDEO | PROCEDURAL_ANIMATION, null 금지. TEXT_TO_VIDEO는 비활성이므로 쓰지 않는다
        - `alternatives`: 배열(원소: enum IMAGE | IMAGE_TO_VIDEO | TEXT_TO_VIDEO | PROCEDURAL_ANIMATION), null 금지, 원소 null 금지. 비용이 낮은 대안 media. 없으면 `[]`
        - `subjectMotionRequired`: true/false, null 금지
        - `priority`: enum OPTIONAL | NORMAL | CRITICAL, null 금지
        - `soundEvents`: 배열(원소: 객체), null 금지, 원소 null 금지. 장면 안에서 id가 겹치지 않는다. 없으면 `[]`
          각 원소 객체의 필드:
            - `id`: 문자열, null 금지. 비어 있지 않은 문자열
            - `category`: enum BGM | FOLEY | SFX | AMBIENCE | COMEDY_SFX | TRANSITION_SFX | SILENCE, null 금지
            - `subjectAction`: 문자열, null 금지. 비어 있지 않은 문자열(예: impact, arrival, pop)
            - `mood`: 문자열, null 가능
            - `searchTags`: 배열(원소: 문자열), null 금지, 원소 null 금지. 비어 있지 않은 문자열의 배열
            - `anchor`: 객체, null 금지
              객체 필드:
                - `type`: enum SCENE_START | SCENE_END | SEGMENT | TRANSITION | SCREEN_EVENT, null 금지
                - `reference`: 문자열, null 가능. type이 SEGMENT·SCREEN_EVENT이면 비어 있지 않은 문자열 필수. 그 밖의 type은 문자열 또는 null
            - `estimatedOffsetMs`: 정수, null 금지. 0~60000(참고값)
            - `durationMs`: 정수, null 가능. 1~60000. SILENCE이면 필수
            - `suggestedGainDb`: 정수, null 가능. -60~0
            - `priority`: enum OPTIONAL | NORMAL | CRITICAL, null 금지
            - `portrayal`: enum REALISTIC | STYLISTIC, null 금지
