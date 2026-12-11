# V2-05C 공통 Skill V2(`ifnova-expert-prompts-2`) 제품 적용

2026-12-08 KST · 기준 `8c25653c6ae2421603b6076adc7adb9f14e1e797` · 브랜치 `feat/v2-05c-expert-skills-2` · 구현 Claude Code · 사용자 승인 범위: [제안](V2-05C_EXPERT_SKILLS_PROPOSAL.md)

## 등록된 Skill

[Skill 팩](../../backend/src/main/resources/content-intelligence/expert-skills/)은 기존 `GuidancePacks`(guidance-pack-1) 형식으로 등록했다. [manifest](../../backend/src/main/resources/content-intelligence/expert-skills/manifest.json)에는 다음 항목을 기록했다.

- 원본 저장소 7곳의 전체 커밋과 파일별 git blob, 라이선스
- 단계별 `use` 매핑, 제외 자료(`excluded`), 미추출 항목(`notExtracted`)
- 파일별 SHA-256

[NOTICE](../../backend/src/main/resources/content-intelligence/expert-skills/NOTICE)는 MIT 6곳의 원문과 Apache-2.0 원문, 그리고 변경 고지를 담고 있다. 팩 버전은 `ifnova-expert-skills-1`이며, 팩 다이제스트는 `7e44e0e9e2588d9d279689d7d9b8d599c2f551bd03b4e1a620280cd9697cc55f`이다.

| 파일 | 주 출처 |
|---|---|
| scientific-ideation | K-Dense brainstorming·hypothesis, g0dam story-lab |
| scientific-research | K-Dense hypothesis·critical-thinking·literature-review, documentary fact-check |
| youtube-storytelling | documentary engaging-scripting, fal storytelling, g0dam story-lab (기존 YouTube Agent `a2feb21` 팩은 그대로 두고 그 위에 추가) |
| situational-comedy | sw-sitcom-comedy(일반 기법만 재작성) |
| narration-direction | AI Studio 작성, documentary voiceover와 교차 확인 |
| character-continuity | g0dam asset-bible·shotboard·render-kit, sb-dev reference-frames·motion-limits |
| cinematography | fal cinematography·shot-language |
| video-sound-editing | kmilo editing-videos, documentary sound-design |
| production-quality-assurance | sb-dev video-evaluate, g0dam release-qa, kmilo review-checklist |

다음 자료는 제외했다.

- jwynia 두 Skill: 라이선스 원문과 저작권자가 없다.
- humor-comedian: 정치·모욕 코미디 위주라 채널 톤에 맞지 않는다.

외부 자료의 명령어·스크립트·업로드·모델 라우팅·API 키·유료 호출·고정 길이·음량 수치도 넣지 않았다. 시험에서 이 금지 문구가 들어오지 않는지 확인한다.

전문가 역할·계약 문장과 겹치는 Skill 문장은 Skill 쪽에서 지웠다. 예를 들면 다음과 같다.

- 진지한 내레이션과 우스운 화면의 대비
- 사실·추론·예상의 구분
- 이미지·영상 프롬프트의 역할 분리
- 코미디 정적을 음악 여백으로 표현하는 원칙
- 샘플 프레임의 증거 한계

v1 역할 원문 21개는 한 바이트도 바꾸지 않았다.

## 조립 경로

[`ExpertPrompts`](../../backend/src/main/java/com/aistudio/production/content/ExpertPrompts.java)를 버전 레지스트리로 바꿨다.

- `ifnova-expert-prompts-1`: 기존 manifest SHA `7af1277…`를 그대로 쓴다.
- `ifnova-expert-prompts-2`: SHA는 `SHA-256("ifnova-expert-prompts-2\n" + v1 manifest SHA + "\n" + Skill 팩 다이제스트 + "\n")`이다.
- 신규 요청(`freezeAttempts`)은 v2를 동결한다. 기존 v1 요청은 동결된 버전으로 다시 조립한다.
- v2를 처음 쓸 때 Skill 팩 전체를 manifest와 고정 다이제스트에 대조한다. 한 글자라도 다르면 시작하지 않는다.

CLI 머리말([`SubscriptionCli`](../../backend/src/main/java/com/aistudio/localworker/SubscriptionCli.java))은 다음 순서로 조립한다.

1. `common`
2. 전문가 역할
3. **단계 Skill**
4. 기존 단계 지침(YouTube Agent / script-verdict / review-compat)
5. 서버가 동결한 요청 JSON

EDIT은 `common`, 역할, Skill, 검수 계약 순서다. Vision은 역할, Skill, Vision 공통 지침 순서다.

Skill 본문은 단계와 작성·검수 자리로만 정해지고 실행 AI에는 의존하지 않는다. 따라서 Claude와 Codex는 같은 자리에서 같은 바이트를 받는다. EDIT 계약 원문(`edit-contract`), Vision 검사 키, SCRIPT 판정 계약, 출력 스키마, 비용·승인·공급자·MYBOX 조건은 바꾸지 않았다. DB 마이그레이션은 없다.

| 사용처 | 작성 | 검수 |
|---|---|---|
| DISCOVER | scientific-ideation | scientific-ideation, production-quality-assurance |
| RESEARCH | scientific-research | scientific-research, production-quality-assurance |
| SCRIPT | youtube-storytelling, situational-comedy, narration-direction | scientific-research, youtube-storytelling, situational-comedy, narration-direction, production-quality-assurance |
| SCENES | character-continuity, cinematography, situational-comedy | 같은 3개 + production-quality-assurance |
| EDIT | video-sound-editing | video-sound-editing, production-quality-assurance |
| IMAGE·VIDEO Vision | — | character-continuity, production-quality-assurance |
| FINAL Vision | — | production-quality-assurance |

## 프롬프트 길이(동일 fixture, 실제 CLI 직렬화)

| 요청 | v1 → v2 바이트 | 증가 |
|---|---:|---:|
| DISCOVER 작성/검수 | 7,867 / 8,051 → 9,180 / 10,503 | +1,313 / +2,452 |
| RESEARCH | 8,375 / 8,721 → 9,698 / 11,183 | +1,323 / +2,462 |
| SCRIPT | 10,257 / 8,357 → 13,799 / 14,361 | +3,542 / +6,004 |
| SCENES | 13,338 / 13,465 → 17,477 / 18,743 | +4,139 / +5,278 |
| EDIT | 4,971 / 4,997 → 5,882 / 7,047 | +911 / +2,050 |
| IMAGE·VIDEO·FINAL Vision | 1,815 · 1,708 · 1,274 → 4,569 · 4,462 · 2,413 | +2,754 · +2,754 · +1,139 |

v1 이전 공용 프롬프트(최대 26,953 B)보다는 여전히 작다.

`gradlew.bat :backend:test --tests "*SubscriptionCliTest"`를 실행하면 `backend/build/reports/expert-prompts/`에 v2 요청 13개와 `sizes.tsv`가 생성되고, `v1/`에 v1 요청 13개가 생성된다.

## 기존 요청 호환

`SubscriptionCliTest`는 v1 선택으로 동결한 요청을 현재 코드로 다시 조립한다. 그런 다음 지시문 머리말(직렬화된 job 앞의 모든 바이트)의 SHA-256 13개를 비교한다. 비교 대상은 병합본 `8c25653`이 같은 fixture로 만든 값이며, 13개 모두 일치했다.

전체 프롬프트 SHA를 비교하지 않은 이유는 기존 결함 때문이다. 직렬화된 job의 JSON 키 순서가 JVM 실행마다 달라지는데, 원인은 `WorkerEnvelopes`의 `output`과 시험 fixture가 쓰는 `Map.of`이다. 이 부분은 이번 변경과 무관해 수정하지 않았다(아래 미해결).

## 시험

| 시험 | 결과 |
|---|---|
| 신규 `ExpertPromptsTest`(3) | v2 기본·v1 재생, 역할 원문의 버전 간 동일성, 팩 다이제스트·manifest `use` 매핑·출처·NOTICE, 금지 문구, 단계별 Skill 분리 |
| `SubscriptionCliTest`(10) | v1 머리말 SHA 13개 일치, v2 단계마다 매핑 Skill 1회 포함, 실행 명령 문구 부재 |
| `FrozenPromptsTest`, `EditDirectorGuidanceTest`, `SkillGuidanceTest`, `VisionTasksTest` | 통과 |
| 전체 `:backend:test` | STATE.md 기록 참조 |

## 미해결

- `WorkerEnvelopes.request`의 `output`이 `Map.of`라서 요청 봉투의 키 순서가 JVM 실행마다 달라질 수 있다. 봉투는 매 교환마다 새로 만들고 동결 지시문 SHA는 따로 검증하므로 이번 시험에서 오동작은 확인하지 못했다. 순서를 고정할지는 별도 판단으로 남긴다.
- 실제 Worker·모델 호출로 v2의 품질을 확인하지는 않았다. 실제 제작과 지출은 별도 승인이 필요하다.
