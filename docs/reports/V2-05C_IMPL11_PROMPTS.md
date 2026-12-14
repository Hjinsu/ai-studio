# V2-05C IMPL11 프롬프트 변경

[제품 조립 원문](V2-05C_IMPL11_PROMPTS_RAW.md)은 먼저 컴파일한 조립기에 예시 주제를 전달해 고정 지침과 예시 봉투를 추출한 것이다. 예시는 제작 요청의 필수 입력이나 기본 소재로 저장하지 않는다. 첨부 바이트 표기는 fixture만 사용하고 모델·공급자·구독 Worker는 호출하지 않았다.

- DISCOVER와 선정 전략은 과학 원리, 가상 전제, 독창성, 시각적 표현 가능성과 제작비를 기준으로 후보를 발굴한다. 최신 유행 및 인기 영상 조회를 선행 조건으로 요구하지 않는다. 기존 후보 유사도와 이력 비교가 적용된다. [발굴 지침](../../backend/src/main/resources/content-intelligence/ifnova-v2/discovery-strategy.md) · [선정 지침](../../backend/src/main/resources/content-intelligence/ifnova-v2/selection-strategy.md)
- RESEARCH는 사실·가상 조건·추론과 근거를 구분한다. SCRIPT는 질문·행동·예상 밖 과학적 결과를 구성한다. SCENES는 승인 대본을 유지하면서 NOVA가 상황을 직접 체험하는 행동·반응과 재질에 맞는 음원을 계획한다. YouTube Agent와 Video Editing 팩, 출력 규격은 유지한다. [전략 리소스](../../backend/src/main/resources/content-intelligence/ifnova-v2)
- 운영 Vision 프롬프트는 보호 Codex CLI가 입력 SHA와 첨부 순서를 전달하고, 서버가 정의한 각 시각 검사의 `PASS`·`REJECT`·`UNCERTAIN`을 반환하게 한다. 미검수 항목은 서버가 기록한다. 기존 Claude·Codex 기획 및 편집 역할, 공급자 입력과 출력 계약의 정의는 이전 보고서와 동일한 진입점을 사용한다. [IMPL10 계약](V2-05C_IMPL10_PROMPTS.md)
