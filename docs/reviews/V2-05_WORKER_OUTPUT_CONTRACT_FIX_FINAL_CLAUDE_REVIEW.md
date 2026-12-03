# V2-05 Worker 출력 계약 수정본 최종 독립 검수

2026-12-01 KST · Claude Code · 대상 `fix/v2-05-worker-output-review` `254977c4fb154a6ec6c2e97fffc13597ce07bbd3` · 기준 `da5bd16`(수정 전), `e53ca9c`(운영 승인 제품)

## 결론

**승인 가능.** 지정 6개 항목에서 새로운 실질적 결함은 없다. 아래 비차단 의견 3건은 운영 문서 명확화 수준이며 승인 조건이 아니다.

- 승인 범위는 제품 수정 `254977c`의 Worker 출력 계약(`worker-output-contract-2`)과 봉투 도구 `tools/worker/worker-envelope.ps1`이다.
- 요청 #1의 실제 재개에는 기존과 같이 별도 사용자 결정이 남는다(§5 참조).
- 검수 범위는 사용자 지정 6개 항목이다. 전체 V2-05 재검수와 전체 테스트는 수행하지 않았다.

## 검수 방법

| 구분 | 내용 |
|---|---|
| 코드 | `git diff da5bd16 254977c`(Java·테스트·CI·봉투 도구·절차서), `WorkerStageAdoption`, `WorkerInstructions`, `ScriptReview`, `DynamicScenePlan.Anchor`, `Findings.list`, `WorkerCommandRunner`, `AiStudioApplication` |
| 표적 테스트 | `gradlew.bat :backend:test --rerun --tests "com.aistudio.production.worker.*" --tests "com.aistudio.production.execution.WorkerStageAdoptionContractTest" --tests "com.aistudio.production.discovery.*" --tests "com.aistudio.production.stage.*"` → 16 스위트, 실패·오류 0, 건너뜀 1(`E2eWorkerAuthorTool`, 환경변수 조건). 아래 probe 1건 포함 167건 |
| null 호환성 probe | 검수 worktree에만 둔 임시 테스트(커밋하지 않음). 4개 단계의 유효 fixture 결과에서 **모든 필드와 배열 원소를 하나씩 null로 바꾸고**(빈 배열에 null 원소 추가 포함) 다음 두 판정을 비교했다. ① 승인 제품의 채택 경로: DTO 역직렬화 → `PlanningJson` 정규 재직렬화 일치 → DISCOVER 검증기 또는 단계 검수 미차단. ② 수정본 `WorkerOutputContract.requireCanonical` |
| 봉투 도구 | `powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\worker\worker-envelope.test.ps1` 통과. 추가로 도구와 같은 엄격 디코더와 C# 정규화기를 PowerShell 5.1에서 경계 입력으로 직접 시험 |
| 운영 자료(읽기 전용) | 집 PC 요청 #1 `requestScript\2-2-2.json`의 `instructionsVersion`, 설치된 `%USERPROFILE%\AI-Studio-Worker\worker-envelope.ps1` 해시와 내용 차이 |
| CI | 사용자 제공 결과 7/7 성공. 이 PC에 `gh`가 없어 run을 직접 조회하지 못했다 |

운영 DB·서버·교환 파일·설정은 변경하지 않았다. 제품 코드는 수정하지 않았다.

## 1. null 허용 규칙과 기존 서버 검증의 호환성 — 적합

수정 후 null 판정은 단계별 명시 목록(`STAGES`의 `nullable`)과 스키마 경로(`a[].b`)로 결정된다. 필드와 배열 원소에 같은 목록을 쓰고, 같은 목록이 `describe()`의 `null 가능`/`원소 null 가능` 표시에도 쓰인다.

probe 결과(112개 스키마 경로):

| 판정 | 결과 |
|---|---|
| 승인 서버가 **최종 채택**하는데 계약이 거부 | 실제 채택 경로 기준 **0건**. probe 단독으로는 `SCENES scenes[].segmentIds[]` 1건이 나왔으나, 채택 경로의 `workerScenes()`가 `scenes[].segmentIds`와 `dynamicPlan.scenes[].segmentIds`의 일치를 요구하고 `dynamicPlan` 쪽 null 원소는 DTO 생성자가 거부한다. 따라서 승인 서버에서도 채택되지 않는다 |
| 계약이 거부하고 서버는 DTO 왕복만 통과(이후 검증기·검수가 차단) | 48건. 계약이 같은 거부를 먼저, 경로 이름과 함께 알려 주는 경우다. 호환성 문제가 아니다. `SCRIPT segments=null`은 승인 서버 검수에서 `ArrayIndexOutOfBoundsException`이 나는 경로를 계약이 먼저 막는다 |
| 계약은 허용, DTO가 거부 | `SCENES …anchor.reference` 1건. fixture의 type이 `SCREEN_EVENT`라 DTO 생성자(`requireText`)가 거부한다. 계약 문구의 조건(SEGMENT·SCREEN_EVENT이면 필수)과 일치한다 |
| DTO 왕복과 계약 모두 null 허용 | RESEARCH 19, SCRIPT 4, SCENES 4. 이 중 출처 `url`·`title`·`documentHash` 등 일부는 조건(RETRIEVED·VERIFIED 등)에 따라 단계 검수가 차단하며, 계약 문구도 그 조건을 적고 있다. 수정 보고서가 보존 대상으로 든 RESEARCH 조사 배열 null 원소, 미검증 단서의 `title`·`supportingExcerpt` 등이 포함된다 |

- `hookSegmentIds[]`의 `원소 null 가능`은 `Findings.list()`가 null 원소를 걸러 내는 기존 검수 동작과 일치한다(아래 의견 N2).
- `@JsonInclude(NON_NULL)`인 `Scenes.dynamicPlan`은 키 생략 시 계약이 `missing`으로 거부한다. 승인 서버도 `workerScenes()`에서 `dynamicPlan == null`을 거부하므로 결과는 같다.
- 계약 밖 필드는 승인 서버에서도 정규 재직렬화 불일치로 거부되므로 새 거부가 아니다.
- `nullRequiredValuesAreRejectedInEveryStage`와 `researchKeepsCanonicalNullsAlreadyAllowedByTheServer`가 양방향을 고정한다.

## 2. 잘못된 UTF-8 입력의 명시적 거부 — 적합

- `Read-Utf8File`은 `UTF8Encoding($false, $true)`(잘못된 바이트에서 예외)로 요청·payload·초안을 디코딩한다. 앞 3바이트 BOM만 건너뛴다. `DecoderFallbackException`이면 `REFUSED: … must be valid UTF-8 (optional UTF-8 BOM).`와 종료 1로 끝난다. 정규화·해시·임시 파일 생성 전에 끝나므로 아무것도 쓰지 않는다.
- 추가 경계 시험(PowerShell 5.1, 같은 디코더): overlong(`C0 AF`), 인코딩된 surrogate(`ED A0 80`), 끝에서 잘린 시퀀스(`E2 82`), U+10FFFF 초과(`F4 90 80 80`), 단독 continuation(`80`)이 모두 거부됐다. 정상 한글은 수락됐다.
- JSON 이스케이프로 들어온 짝 없는 surrogate(`"\ud800"`)는 C# 정규화기가 `unpaired surrogate`로 거부했다. `😀` 쌍과 `\u0000`은 정상 처리됐다.
- 봉투 출력도 같은 엄격 인코더로 쓰므로 해시 대상 바이트와 파일 바이트가 같다.

## 3. SCRIPT·SCENES 출력 계약 문구의 정확성 — 적합

| 문구 | 서버 규칙 | 판정 |
|---|---|---|
| `estimatedDurationMs`: 서버 추정 대비 10% 이내의 제출값. 35000~65000ms 제한과 40000~60000ms 목표는 서버 추정값에 적용 | `ScriptReview`: `abs(제출 − 추정) > 추정 × 0.10`이면 `DURATION_ESTIMATE_MISMATCH`. `duration(estimate)` → `ProductionPlanning.timing`: 35000 미만·65000 초과는 UNSUITABLE(차단), 40000~60000 밖은 조정 권고 | 일치(경계 포함) |
| `anchor.reference`: SEGMENT·SCREEN_EVENT이면 비어 있지 않은 문자열 필수, 그 밖은 문자열 또는 null | `Anchor` 생성자: 두 type에서 `requireText`(null·공백 거부), 그 밖은 검사 없음 | 일치 |
| `segments[].claimIds`, `claims[].evidenceRefs`: 근거가 없으면 권장값은 `[]` | 둘 다 null도 서버가 허용(probe 확인) | 일치. "필수"가 아니라 "권장"으로 바뀐 것이 정확하다 |

## 4. 기존 동결 지시문과 해시 보존 — 적합

- 수정 커밋은 지시문 리소스(`instructions/*.md`)를 바꾸지 않았다. 바뀐 것은 계약 설명 생성(`describe`)과 버전 상수(`worker-instructions-9`, `-10`)뿐이다.
- `WorkerInstructions.OUTPUT_SCHEMA`는 `worker-output-1` 그대로다. 따라서 `unavailable()`이 #1을 `WORKER_OUTPUT_SCHEMA_CHANGED`로 막지 않는다.
- `forSession()`은 프로필이 있는 요청에 대해 **동결된 version·text·sha256을 그대로** 돌려준다. 새 구성을 만들지 않는다. `FrozenPromptsTest`가 4개 Worker 단계 모두에서 구버전 동결본의 version·text·sha256 동일성을 확인한다(기존에는 SCRIPT 1개만 확인).
- 집 PC 요청 #1 봉투 `requestScript\2-2-2.json`: `instructionsVersion=worker-instructions-6+ifnova-strategy-1`, `instructionsSha256=1b1f2141…b926`. 수정본에서도 이 동결본이 그대로 발행된다.

## 5. 요청 #1의 SELECT 이후 재개 절차(절차서 §8) — 적합, 문구 보완 권고 1건

- 명령 형식 `worker run --request 1 --wait-minutes 30`은 `WorkerCommandRunner`의 옵션 파싱과 일치한다. 종료 코드는 0=ADOPTED·ALREADY_APPLIED·SELECTED, 3=TIMED_OUT·INSTRUCTIONS_UNAVAILABLE, 2=REJECTED 등이다.
- Worker CLI는 `WebApplicationType.NONE`으로 기동하므로, 실행 중인 18085 웹 서버와 포트가 충돌하지 않는다.
- `$Draft` 경로 계산(교환 루트\draftScript\같은 파일명)은 도구의 `output` 경로 검사와 일치한다.
- DISCOVER 재실행·새 요청 생성이 없고 기존 교환 파일을 보존한다. RESEARCH 전 검증 원문과 권한 준비를 요구한다. 동결 지시문의 SCENES 자막 요약 문구와 서버의 `subtitleText = narration` 요구가 충돌하는 점을 명시하고, 결정 전 해당 단계 시도를 금지한다. 모두 적절하다.
- 1절 결과에 따라, #1을 수정본 JAR로 재개해도 계약 검사가 승인 서버보다 더 많이 거부하지 않는다. 다른 점은 거부 사유가 경로와 함께 먼저 보고된다는 것뿐이다.

## 6. 외부 `worker-envelope.ps1` 교체 절차(절차서 §6) — 적합

- 절차: 저장소 원본 경로 해석 → 기존 설치본이 있으면 타임스탬프 `.bak` 백업(실패 시 중단) → 복사 → 원본과 설치본 SHA-256 대소문자 구분 비교. 정상이다.
- 기존 요청·초안·검수 봉투를 건드리지 않는다고 명시한다.
- **집 PC 설치본은 교체 대상이다.** `%USERPROFILE%\AI-Studio-Worker\worker-envelope.ps1`(SHA-256 `1ef4be6f…2b0e`, 78줄)은 정규화기와 엄격 디코딩이 없는 이전 판이다. 수정본(`2aff6bdf…bdc`, 336줄)과 비교하면 정규 JSON 변환과 `Read-Utf8File`이 추가되고 디코더가 엄격 모드로 바뀌었다. 신원·계보 검사는 같다.
- 이전 판으로 RESEARCH 이후 봉투를 만들면 payload가 정규 JSON이 아니어서 서버가 거부한다. **Worker 단계를 시작하기 전에 §6대로 교체해야 한다.**

## 비차단 의견

| ID | 내용 | 권고 |
|---|---|---|
| N1 | §8의 "승인된 운영 JAR"은 현재 운영 `e53ca9c`와 이번 수정본 중 어느 것인지 문맥상 모호하다. §4의 `WORKER_OUTPUT_SCHEMA <경로>` 메시지는 수정본 JAR에만 있다 | 수정본 승인과 배포 이후에는 해당 SHA의 JAR로 명시한다. 배포 전에 `e53ca9c`로 재개하면 경로가 붙은 계약 메시지가 나오지 않는다는 점을 적는다 |
| N2 | `hookSegmentIds[]`·`scriptClaimIds[]`·`claims[]` 등의 `원소 null 가능`은 서버가 null을 걸러 내는 관용을 그대로 노출한다. Worker가 의미 없는 null을 쓰도록 유도할 수 있다 | 설계 판단 사항. 이번 수정 목적(기존 서버 허용 보존)과 일치하므로 유지 가능. 향후 계약 3에서 "쓰지 않기를 권장" 문구를 검토한다 |
| N3 | 프로필 없는 요청(`forStage`)은 매 발행 시 현재 번들로 지시문을 구성한다. 버전 상승 시 텍스트가 바뀐다 | 기존 설계(수정 범위 밖). 요청 #1은 프로필이 있어 해당 없음 |

## 미검증·남은 결정

- 수정본 JAR의 운영 배포, `worker run`의 실제 실행, 집 PC 설치 도구 교체, 소재 선택, RESEARCH 검증 원문과 권한 구성은 수행하지 않았다.
- 사용자 결정 사항:
  1. 수정본 승인과 배포 시점
  2. #1의 소재 선택
  3. #1에 §7 계약을 추가로 안내할지, SCENES 자막 문구 충돌 해소 방안
  4. RESEARCH 계정·ACL 구성
- 공통 파일(STATE.md·TASKS.md·DECISIONS.md)은 통합 담당자에게 넘긴다. 이 보고서만 추가했다.
