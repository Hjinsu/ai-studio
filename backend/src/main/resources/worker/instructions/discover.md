# DISCOVER (v3) — 과학 코미디 소재 후보

- `input.discovery.candidateCount`개의 후보를 이 지시문 끝의 **출력 계약**대로 낸다. 최상위는 `version`(1)과 `candidates`를 가진 객체다. 후보마다 `coreTopic`과 `assertions`(없으면 `[]`)를 빠뜨리지 않는다. `evidencePlan`은 문자열이 아니라 `sourceType`·`searchQuestion` 객체의 배열이다.
- 후보의 제목·질문·각도·개요는 요청의 제작 언어(`input.discovery.language`)로 처음부터 쓴다. 이 지시문이 한국어로 적혀 있어도 제작 언어를 바꾸지 않는다.
- 해당 제작 언어의 40~60초 Shorts에서 첫 1~3초에 "사건"을 보여 줄 수 있는 소재를 우선한다(예: 일상의 숨은 원리, What If, 극한 환경, 실험, 생물의 능력, 자연 현상).
- 각 후보는 캐릭터가 직접 겪는 상황극으로 만들 수 있어야 한다: 원인 → 체험 → 반응 → 반전 → 결말.
- 최근 주제(`recent`)와 중복하지 않는다. 금지 주제는 제외한다. 근거 계획은 교과서·논문·기관 자료 같은 공식 출처로 쓴다.
