# V2-05C-WHATIF · DISCOVERY_NO_ELIGIBLE A안과 IFNOVA What If 방향 (`ifnova-expert-prompts-3`)

- 작성: 2026-12-08 KST, Claude Code(집 PC). 사용자 승인: 2026-12-08 「집 PC 최초 영상 제작 준비 및 What If 창작 방향 개선」.
- 기준: `origin/feat/v2-05c-local-worker` `e8b514f`(PR #24 병합). 브랜치 `feat/v2-05c-ifnova-whatif`.
- migration 없음. 서버 차단 규칙(`RuleBasedDiscoveryEvaluator`, `ResearchReview`, `ScriptReview`), 점수 기준, 출력 스키마는 바꾸지 않았다.

## 1. 원인 (요청 #2, 2026-12-08 회사 PC)

DISCOVER 후보 8개가 모두 `UNSUPPORTED_ASSERTION`으로 차단되어 `DISCOVERY_NO_ELIGIBLE`이 되었다. 원인은 세 지침의 충돌이다.

| 위치 | 지시 |
|---|---|
| Skill `scientific-ideation.md`(팩 `ifnova-expert-skills-1`) | 추론 단계마다 known fact / assumption / prediction / open question 라벨을 붙인다 |
| `DiscoveryPrompt.java`(API 경로) | 사실 주장은 `evidenceId: null`로 `assertions`에 넣는다 |
| `RuleBasedDiscoveryEvaluator.unsupported()` | 승인 근거 ID가 없는 assertion은 차단한다. DISCOVER에는 승인 근거가 없으므로 assertion이 하나라도 있으면 차단된다 |

## 2. 새 버전

| 항목 | 값 |
|---|---|
| 신규 요청 동결 버전 | `ifnova-expert-prompts-3` |
| 선택 SHA | `GuidancePacks.sha256("ifnova-expert-prompts-3\n" + 역할 manifest + "\n" + Skill 팩 + "\n")` |
| 역할 팩 | `worker/instructions/ifnova-expert-prompts-3/` 21개, manifest SHA `733aedaa80315beba83ad8f2e14c38d355d735033bd85a7b171647952b5c98cc` |
| Skill 팩 | `content-intelligence/expert-skills-2/` `ifnova-expert-skills-2`, 다이제스트 `e3c44dfe3ad1b68372118222d9cd200703aec79f0ec73a6cf8e9d3c6b81733f5` |
| 유지 | `ifnova-expert-prompts-1`(`7af1277d…`)과 `-2`(`9f2768c5…`, 요청 #2의 동결값)의 파일·SHA는 바이트 단위로 그대로다. 기존 요청은 기존 버전으로 재생된다 |

출처·라이선스: Skill 팩 2는 팩 1과 같은 출처 커밋·blob·라이선스 목록(`sources`, `excluded`, `notExtracted`, `use` 매핑)을 그대로 쓴다. NOTICE는 첫 줄의 팩 이름만 `ifnova-expert-skills-2`로 바뀌고 라이선스 전문은 같다.

Claude와 Codex는 같은 바이트를 받는다. 머리말은 단계와 작성/검수 슬롯에만 의존하고 실행 AI에는 의존하지 않는다(`SubscriptionCliTest.sameSlotSameBytesOnEitherAi`).

## 3. 변경된 프롬프트와 Skill

역할 팩 v3에서 바뀐 10개 파일(나머지 11개는 v1·v2와 같은 바이트):

| 파일 | 변경 |
|---|---|
| `shorts-contract`(IFNOVA 공통 전략) | 과학 엔터테인먼트 정의를 넣었다. 가정은 불가능해도 되고 연구되지 않았어도 된다. 대신 적용한 원리와 인과는 정확해야 한다. 가정은 가정으로, 결과는 추론으로 표현한다 |
| `discover-author` | 상상력이 풍부한 과학자이자 기획자. 자연법칙·중력·시간·공간·크기·능력·물질·환경·우주·극단 상황을 바꾼 What If. 가정의 실현 가능성과 직접 연구 여부는 선정 조건이 아니다. 직관과 원리의 차이, 연쇄 반응, NOVA의 경험, 상황 코미디를 다룬다. 9개 평가 관점은 기존 서버 점수 체계에 대한 참고로만 쓴다 |
| `discover-review` | 불가능한 가정을 이유로 감점하지 않는다. 조사 질문이 원리와 인과를 빠짐없이 묻는지 본다. 최종본은 `assertions: []`이고 라벨·출처 표기가 없다 |
| `discover-contract` | **A안**: `assertions`는 항상 `[]`이다. 확인할 사실·원리·인과는 `evidencePlan.searchQuestion`으로 넘긴다. 가정은 What if·Suppose로, 결과는 might·could·would로 쓴다. 분류 라벨을 출력하지 않는다. 서버 차단어(단정 표현, `Fact:`, 숫자+%, URL·DOI·et al·Journal of·`source:`·`verified`)를 피한다 |
| `research-author` | 가상 세계 연구원. 가정을 전제하고 바뀐 조건과 유지되는 법칙을 구분한다. 원리·모델·유사 현상·규모·비례·사고실험으로 추론한다. 모순이 생기면 추가 가정을 밝힌다. 네 가지(가상 조건 / 검증 사실 / 추론 / 추측)를 구분한다 |
| `research-review` | 불가능한 가정과 잘못된 사실을 같게 취급하지 않는다. 원리·인과·일관성·허위 출처를 엄격히 본다 |
| `research-contract` | 네 구분을 기존 `ClaimKind`에 대응했다. 가상 조건은 SCENARIO, 추론과 추측은 HYPOTHESIS(+`uncertainty`), 검증 사실은 FACT, 미확인 사실은 UNVERIFIED다. 가정 자체에는 직접 근거를 요구하지 않고, 추론에 쓴 원리 FACT만 서버 보유 문서로 뒷받침한다 |
| `script-author` | NOVA가 직접 겪는 이야기. 해결 시도가 새 사건을 만들고 과학 원인이 반전과 웃음의 장치가 된다. 면책 문구를 반복하지 않는다. 미국 영어 정책은 유지한다 |
| `script-review` | 창작의 자유와 과학 정확성을 함께 본다. 추론을 사실로 바꿔 말하는지 확인한다 |
| `script-contract` | 서버 `ScriptReview` 규칙을 지키는 표현법을 넣었다. HYPOTHESIS·SCENARIO만 연결한 segment는 모든 문장에 would·could·if 같은 표현을 쓴다. claimIds가 없는 segment에는 숫자·비교·원인·절대 표현을 쓰지 않는다 |

Skill 팩 2에서 바뀐 4개(나머지 5개는 같은 바이트):

| Skill | 변경 |
|---|---|
| `scientific-ideation` | 라벨 지시를 "내부 사고용, 출력 필드에 쓰지 않음"으로 한정했다(충돌 문구 제거). 가정은 불가능해도 되며, 결과가 기대는 원리는 조사 질문으로 넘긴다 |
| `scientific-research` | 가정을 전제한다. 직접 연구가 없으면 원리·모델·유사 현상·규모·사고실험으로 추론한다. 원리는 근거가 필요한 사실이고, 결과는 추론으로 표시한다. 검수에서 불가능한 가정은 오류가 아니다 |
| `youtube-storytelling` | What If에서 바뀐 규칙은 초반에 한 번 보이게 세우고, 강의 대신 NOVA의 경험으로 결과를 전달한다 |
| `production-quality-assurance` | 상상한 전제 자체는 결함이 아니다. 원리 오류, 인과 단절, 추론의 사실화는 보고한다 |

`DiscoveryPrompt.java`: "assertions에 null evidenceId로 넣어라"를 "assertions는 빈 배열, 확인할 사실·원리·인과는 evidencePlan 조사 질문"으로 고쳤다. JSON 골격도 `"assertions":[]`로 바꿨다. 이 프롬프트는 제품 경로에서 쓰이지 않는다(FAKE 시험만 사용). 입력 해시에 들어가는 `v2-discovery-prompt-1` 버전 문자열은 진행 중인 요청의 해시를 바꾸지 않도록 유지했다.

## 4. 회귀 시험 (실제 실패 후보 기반)

원본 `backend/src/test/resources/discovery/request2/candidates-original.json`은 인수인계 `candidates-response-raw.json`이다. CRLF를 LF로 정규화한 SHA는 `951ec0bb…`이고 원본 바이트 SHA는 `5c6ee158…`이다. 수정본 `candidates-whatif-v3.json`은 v3 계약이 바꾸는 부분만 고쳤다(assertions `[]`, 가정형 angle, 사실을 조사 질문으로 이동). 제목·질문·개요·기존 조사 질문은 그대로다.

| 시험 | 확인 |
|---|---|
| `WhatIfDiscoveryRegressionTest.theRealFailureIsReproduced…` | 원본 8개는 모두 `UNSUPPORTED_ASSERTION` 하나로 차단된다. 점수가 85 이상이어도 차단되고 선정 후보가 없다(재현) |
| `…theSameIdeasUnderTheNewContract…` | 수정본 8개는 차단 없이 적격이고 자동 선정 후보가 존재한다 |
| `…anImpossiblePremise…` | "What If Ice Sank?"와 가상 후보 "NOVA Falls Up"(NOVA에게만 중력 반전)은 적격이다 |
| `…claimsDefinitiveWordingAndInventedSources…` | assertion(근거 null 또는 미승인 ID), `Known fact:`, "Studies show", 숫자+%, doi·Journal of·`verified`·URL은 계속 차단된다 |
| `WhatIfResearchInputTest` | 실제 `PlanningExecutionService.researchInput` 경로에서 선정 후보의 evidencePlan 3개가 RESEARCH `investigationPlan`으로 전달된다. `unverifiedClaims`는 비고, 가정은 question·angle로 전달된다 |
| `WhatIfPlanningReviewTest`(RESEARCH) | 불가능한 가정(SCENARIO)과 결과 추론(HYPOTHESIS)에 서버 보유 문서가 뒷받침하는 원리(FACT)를 더한 연구는 차단이 없다. uncertainty 누락, 미보유 출처의 VERIFIED 표시, 문서에 없는 인용은 계속 차단된다 |
| `WhatIfPlanningReviewTest`(SCRIPT) | 가정 표현(would)으로 쓴 결과와 FACT를 연결한 원리 문장은 통과한다. 단정으로 쓴 가상 결과는 `HYPOTHESIS_AS_FACT`, 연결 없는 원인 문장은 `UNSUPPORTED_ASSERTION`으로 계속 차단된다 |
| `ExpertPromptsTest` | v3가 신규 기본값이다. v1·v2의 바이트·SHA가 유지되고 v2는 요청 #2의 Skill 원문을 그대로 재생한다. v3의 충돌 문구 제거, 팩 2의 출처·라이선스·매핑 동일성을 확인한다 |

## 5. 다른 제작 단계의 계약 점검

| 단계 | 결과 |
|---|---|
| DISCOVER → RESEARCH | A안으로 해결했다. 조사 질문은 `investigationPlan`으로 전달된다(시험 확인) |
| RESEARCH | 가상 조건·추론·추측은 기존 `ClaimKind`(SCENARIO·HYPOTHESIS)로 표현할 수 있다. **다만 실제 운영 Worker에서는 RESEARCH가 구조적으로 통과할 수 없다(§6)** |
| SCRIPT | 기존 계약으로 표현할 수 있다. 서버 규칙이 문장 단위의 가정 표현을 요구하므로 v3 script-contract에 표현법을 명시했다. 판정(script-verdict-1, 90점) 기준은 바꾸지 않았다 |
| SCENES / EDIT / Vision | 과학 주장을 다루지 않는다. "대본에 없는 숫자·사실 금지"는 What If와 충돌하지 않는다. 변경하지 않았다 |

## 6. 발견: RESEARCH 서버 보유 문서가 실제 Worker에 전달되지 않음 (미수정, 결정 필요)

- `ResearchReview`는 대본에 쓸 FACT 중 서버가 보유한 문서(`TrustedDocuments`)의 인용으로 뒷받침되는 것이 최소 1개 있어야 통과한다(`CORE_EVIDENCE_INSUFFICIENT`). 가정의 직접 근거를 요구하는 것이 아니라 추론에 쓴 실제 원리의 근거를 요구하는 것이며, 이 요구는 사용자 방향과 일치한다.
- 그러나 운영 Worker RESEARCH 요청(`ResearchInput`)에는 서버 보유 문서가 없다. 구독 CLI는 빈 작업 폴더에서 도구 없이(`--tools ""`) 실행되므로, 문서의 `documentHash`·URL·제목·본문 인용을 알 방법이 없다. `LocalTrustedDocuments`는 백엔드 기동 시에만 폴더를 읽는다. 집 PC `data/research-verified`는 비어 있다.
- 결과: L2 전체 제작은 DISCOVER를 통과해도 RESEARCH에서 `PLANNING_VALIDATION_BLOCKED [CORE_EVIDENCE_INSUFFICIENT…]`로 멈춘다. 2026-12-01 요청 #1은 사람이 직접 실행한 Worker 계정이 검증 문서 폴더를 읽는 방식이었다.
- 검증을 우회하지 않았다. 최소 수정안은 DECISIONS.md 「V2-05C RESEARCH 검증 원문 전달 · 제안」에 기록했다.

## 7. 제작 시작 화면

- v2-media-3 표시 문구의 "가짜 공급자 시험용"을 "IFNOVA 영상 제작 · 대본 승인(v2-media-3)"으로 바꿨다. 실제·가짜 공급자 여부는 서버의 운영 Worker 모드, 실행 정책(L1·L2), 지출 허용이 정한다는 설명을 함께 표시한다.
- 제작 방식은 미리 선택되지 않는다. 선택하지 않으면 시작 확인 창이 열리지 않는다. 기본 제작(v2-planning-1)과 v2-media-2를 고르면 실제 영상 제작 경로가 아니라는 경고가 나오고, 확인 창에도 같은 안내가 나온다(요청 #1 사례 방지).
- API·서버 동작·과거 요청 데이터는 바꾸지 않았다.

## 8. 실행한 시험

STATE.md의 같은 날짜 항목에 명령과 결과를 기록한다.
