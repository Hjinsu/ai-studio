# V2-05 Worker 출력 스키마 계약 결함 수정 보고서

2026-12-01 KST · 작성 Claude Code · 상태 **IMPLEMENTED**(독립 검수·사용자 승인 전)

- **작업**: V2-05-WORKER-OUTPUT-CONTRACT. IFNOVA 첫 제작 요청 #1의 DISCOVER 결과가 서버 스키마 오류로 거부된 결함을 수정한다.
- **브랜치**: `v2/05-worker-output-contract`. 기준은 운영 배포 기준 `review/v2-05-paid-policy-final` `e53ca9c`다.
- **변경하지 않은 것**:
  - 서버 결과 DTO, migration, OpenAPI, 출력 스키마 버전(`worker-output-1`), IFNOVA 전략 팩(`ifnova-strategy-1`)과 마스터 프롬프트
  - 운영 중인 앱, 요청 #1, 운영 DB
- 유료 호출, 공급자 활성화, 무인 Worker 실행, 병합은 하지 않았다.

## 1. 원인

| 구분 | 확인 결과 |
|---|---|
| 지시문 | 단계 지시문이 `ProductionDiscovery.Response 스키마`처럼 **스키마 이름만** 적었다. 필드, 필수 여부, 중첩 구조를 주지 않았다. Worker는 서버 코드를 볼 수 없으므로 `version`, `coreTopic`, `assertions`를 빠뜨렸다. `evidencePlan`은 문자열 배열로 추측했다 |
| 같은 지시문 공유 | Claude 초안과 Codex 검수는 같은 `requestScript` 지시문을 읽는다. 그래서 두 결과 모두 같은 불완전한 계약의 영향을 받았다 |
| 지시문과 서버의 모순 1 | `common.md`가 "키 순서는 자유"라고 했다. 그러나 서버는 payload가 **정규 JSON 문자열 그 자체**여야 채택한다(`readCanonical`의 문자열 일치) |
| 모순 1의 근거 | 이 요구는 설계상 의도된 것이다. 교환 기록의 파일 해시(`worker_exchange.result_sha256`)와 단계 결과 해시(`response_hash`·`body_hash`)가 같아야 계보 조인(`ProductionDiscoveryMapper`, `PlanningResultMapper`)이 성립한다 |
| 모순 1의 결과 | 스키마를 맞춰도 들여쓰기나 다른 키 순서로 쓴 결과는 거부된다. 기존 봉투 도구는 payload를 그대로 넣었다 |
| 지시문과 서버의 모순 2 | `scenes.md`는 `subtitleText`에 "내레이션 요약"을 적으라고 했다. 그러나 서버 검수(`SCENE_TEXT_MISMATCH`)는 `subtitleText`가 낭독과 **정확히 같기**를 요구한다 |
| 오류 메시지 | 거부 사유가 Jackson 역직렬화나 "canonical schema 불일치" 수준이라, 어느 필드를 고쳐야 하는지 알기 어려웠다 |

## 2. 수정

### 2-1. 단일 기준의 출력 계약: `WorkerOutputContract`

서버 결과 레코드(`ProductionDiscovery.Response`, `ProductionPlanning.Research`·`Script`·`Scenes`, `DynamicScenePlan`)를 리플렉션으로 읽는다. 같은 레코드에서 다음 두 가지를 만든다.

- **`describe(stage)`**: 지시문에 들어가는 계약 문서를 만든다.
  - 레코드에서 직접 읽는 것: 필드 트리, JSON 자료형, 배열 원소 구조, 중첩 객체, enum 허용 값, 필수 키, null 허용 여부
  - 각 필드 주석: 기존 검증기 상수를 그대로 참조한다
    - DISCOVER: `DiscoveryRules`의 길이, 개수, 점수 범위, sourceType과 evidenceId 정규식
    - SCRIPT: `ScriptReview`의 segment 수와 길이 허용 오차, `SpeechTiming.RULE_VERSION`
    - SCENES: `ScenesReview`의 장면 수와 합계 오차
  - 그 밖의 의미 규칙도 주석으로 적는다(입력 질문 유지, VERIFIED 조건, 낭독·자막 일치 등).
  - 주석 경로가 레코드에 없으면 테스트가 실패한다. 계약 문서가 서버보다 오래되는 것을 막는다.
- **`canonical(stage, payload)` / `requireCanonical`**: 채택 직전의 구조 검사다. 처음 실패한 위치를 `WORKER_OUTPUT_SCHEMA <경로>: <문제>`로 알린다.
  - 누락 키, 계약 밖 필드, 자료형, 중첩 객체·배열 형식, enum, primitive의 null, NON_NULL 필드의 null, 정수 범위, 중복 키, 크기를 검사한다.
  - 한 객체의 누락 키를 먼저 알린 뒤 하위 필드를 검사한다. 예: `$.version: missing`, `$.candidates[0].evidencePlan[0]: must be an object`
  - 내용은 맞지만 정규 JSON이 아니면 별도 사유로 거부한다(`... not canonical JSON ...`).

### 2-2. 서버 검증은 완화하지 않았다

`WorkerStageAdoption`은 교환 트랜잭션 안에서 단계 결과를 쓰기 전에 `requireCanonical`을 먼저 실행한다. 그 뒤의 기존 검사는 그대로다.

- 정규 문자열 일치(`readCanonical`)
- `DiscoveryResponseValidator`, `PlanningReview`(RESEARCH·SCRIPT·SCENES)
- 입력 해시, 선택 해시, 계보(`verifyLineage`) 검증

| 비교 | 결과 |
|---|---|
| 새 검사가 거부하는 payload | 기존 경로에서도 정규 문자열 불일치, Jackson 오류 또는 검수 차단으로 거부되던 것이다. 더 일찍, 더 구체적인 사유로 거부할 뿐이다 |
| 새 검사가 통과시키는 payload | 이후의 기존 검사를 모두 다시 통과해야 한다 |
| 서버의 payload 재작성 | 하지 않는다. 처음에는 서버에서 정규화하는 방법도 검토했다. 그러나 교환 해시와 결과 해시를 같게 유지하는 계보 설계를 바꿔야 해서 채택하지 않았다 |

### 2-3. 지시문(새 요청부터 적용)

- 모든 Worker 지시문 끝에 `describe(stage)` 계약을 붙였다. 위치는 공통 규칙·전략·단계 규칙·검수 규칙 다음이다. Claude 초안과 Codex 검수가 **같은 계약 문서**를 읽는다.
- 버전: `worker-instructions-5/6` → `-7/8`. IFNOVA 채널은 `worker-instructions-8+ifnova-strategy-1`이다.
- 단계 파일 수정:
  - `discover.md`: 최상위 구조, `coreTopic`·`assertions` 필수, `evidencePlan` 객체 배열을 명시했다.
  - `research.md`, `script.md`, `scenes.md`: 스키마 이름 대신 출력 계약을 가리킨다.
  - `scenes.md`: 자막 "요약" 문구를 서버 규칙(낭독과 정확히 같음)으로 고쳤다.
  - `common.md`: "키 순서 자유" 문구를 삭제했다. 계약의 모든 키를 쓰고, 봉투 도구를 사용하도록 했다.
  - `review.md`: Codex가 같은 계약을 따르고, 초안의 계약 위반을 최종본에서 고치도록 했다.
- **동결 유지**: 요청에 동결된 지시문은 바꾸지 않는다. `OUTPUT_SCHEMA`(`worker-output-1`)와 결과 DTO가 그대로라서 기존 요청(요청 #1 포함)은 계속 **자기 동결 지시문**으로 발행된다. 기존 `aRunningRequestKeepsItsFrozenTextAfterAnyDeploymentChange` 테스트가 이를 확인한다.

### 2-4. 봉투 도구 `worker-envelope.ps1`(절차서 §6)

- 결과 JSON을 엄격하게 파싱한 뒤 서버 `CanonicalJson`과 같은 정규 JSON으로 바꿔 payload에 넣는다. Windows PowerShell 5.1에서 `Add-Type`의 C#으로 구현했다.
  - 키를 코드포인트 순으로 정렬하고, 문자열 밖 공백을 없앤다.
  - 정수만 허용한다. 문자열은 Jackson과 같은 방식으로 이스케이프한다.
- 값은 바꾸지 않는다. 고치는 대신 거부하는 경우: 중복 키, 소수·지수, 코드 블록, JSON 뒤 텍스트, 짝 없는 surrogate
- 기존 계약 8항목(요청 ID, 신원, 동결 입력 해시, 스키마 버전, 초안 무결성, 덮어쓰기 금지, 원자적 생성, API 키 거부)은 그대로다.
- 절차서 §7에 단계별 계약 요약과 거부 사유 읽는 법을 추가했다.

## 3. 검증

### 3-1. 표적 테스트(로컬, 유료 호출 없음)

명령:

```
./gradlew :backend:test --rerun --tests "com.aistudio.production.worker.*" --tests "com.aistudio.production.execution.WorkerStageAdoptionContractTest" --tests "com.aistudio.production.discovery.*" --tests "com.aistudio.production.stage.*"
```

결과: 15개 클래스, **163건 성공**, 실패 0, 건너뜀 1(환경변수가 있을 때만 도는 E2E 작성 도구).

| 요구 검증 | 테스트(`WorkerOutputContractTest` 외) |
|---|---|
| 거부된 DISCOVER 회귀 | `theRejectedDiscoverShapeIsRejectedWithItsPathAndEachDefectIsNamed`: 보고된 4개 결함을 가진 결과를 재구성했다. `$.version` 누락 → `coreTopic` 누락 → `assertions` 누락 → `evidencePlan[0]` 객체 아님 순서로 결함마다 경로를 확인한다. 실제 거부 파일은 운영 교환 폴더에 있어 열람하지 않았다 |
| 수정된 DISCOVER 통과 | `theCorrectedDiscoverResultPassesTheContractAndTheExistingValidator`: 계약 검사와 기존 `DiscoveryResponseValidator`를 모두 통과 |
| 모든 단계 정상 출력 | `aValidResultOfEveryWorkerStagePassesAndKeepsItsCanonicalBytes`(4단계)와 `theFixturePlanningResultsAlsoPassTheUnchangedSemanticReview`(기존 검수 차단 0건) |
| 필수 필드 누락 | `missingRequiredFieldsAreRejectedInEveryStage`(4단계, null 허용 필드의 키 생략 포함) |
| 잘못된 자료형 | `wrongTypesAreRejected`: 문자열 정수, 소수, 객체 자리의 배열, 문자열 boolean, 범위 초과, primitive null |
| 중첩 객체 형식 오류 | `malformedNestedObjectsAreRejected`: 점수 객체, 근거 객체 배열, `anchor`, `dynamicPlan` null, 계약 밖 필드 |
| 잘못된 enum | `invalidEnumValuesAreRejected`: `kind`, `media`, 소문자 `category` |
| JSON 형식 | `notJsonDuplicateKeysAndOversizeAreRejected`, `formattingIsNamedButNeverRewrittenByTheServer`(4단계) |
| 계약 문서와 서버 일치 | `theContractTextNamesEveryFieldAndEnumOfTheServerRecord`(4단계, 모든 레코드 경로와 enum, 낡은 주석 없음) |
| Claude·Codex 같은 계약, IFNOVA 유지 | `newInstructionsForClaudeAndCodexEndWithTheSameContractAndKeepTheIfnovaStrategy`(4단계): 동결 지시문과 새 조합이 같고, 전략·검수 문구를 포함하며, 모순 문구가 없다 |
| 채택 전 거부, 적용 0 | `WorkerStageAdoptionContractTest`: 계약 위반·비정규 payload는 교환 트랜잭션 안에서 거부되고, 발견·계획·단계 상태 쓰기가 0건이다 |
| 입력 해시·계보·동결 유지 | 기존 `UserWorkerFlowTest`, `FrozenPromptsTest`, `ContentStrategyPromptTest` 통과. 버전 기대값만 `-8`로 갱신했고, 예전 동결 프롬프트 픽스처는 `-6`으로 유지했다 |

### 3-2. 봉투 도구 상호 운용(로컬 1회, 커밋하지 않은 임시 검사)

- Java가 실제 `WorkerEnvelopes.request`로 요청 파일을 만들었다. PowerShell 5.1에서 새 도구로 초안(들여쓰기)과 검수본(BOM·CRLF)을 작성했다. 둘 다 종료 0이다.
- Java가 이 봉투를 `WorkerEnvelopes.draft/review`, `verifyLineage`, `requireCanonical`로 읽어 통과했다. payload는 서버 `CanonicalJson` 결과와 바이트 단위로 같았다.
- 경계 사례 4건이 바이트 단위로 일치했다: 보조 평면 키 정렬, 제어문자 이스케이프, 한글·이모지, 큰 정수·`-0`.
- 거부 6건은 모두 종료 1이고 파일 생성 0건이다.
- 임시 검사 코드는 삭제했다. 절차서의 도구 본문이 검사한 파일과 같음을 확인했다.

### 3-3. CI

이 브랜치를 CI 대상에 추가했다. 제품 커밋 `54cd9e1`의 CI run 46611355689가 **7/7 성공**했다(Backend Linux unit+integration, Backend Windows, Frontend ubuntu·windows, Frontend E2E, OpenAPI, gitleaks).

## 4. 운영 영향과 남은 일

- **요청 #1**:
  - 이번 수정으로 바뀌지 않는다. 동결 지시문은 예전 판(계약 없음)이고, 서버 수정은 배포 전이다.
  - 수정 배포 뒤에도 요청 #1은 예전 지시문을 받는다. 다만 거부 사유가 경로 단위로 나오고, 새 봉투 도구로 정규 JSON을 만들 수 있으며, 절차서 §7을 기준으로 출력을 맞출 수 있다.
  - 요청 #1을 계속 쓸지 새 요청으로 시작할지는 사용자가 결정한다. 새 요청은 새 지시문(`worker-instructions-8+ifnova-strategy-1`)을 동결한다.
- **봉투 도구 교체**: 저장소 밖에 설치한 기존 `worker-envelope.ps1`은 payload를 정규화하지 않는다. 절차서 §6 본문으로 교체해야 한다. 교체하지 않으면 스키마가 맞아도 `not canonical JSON`으로 거부될 수 있다.
- **배포**: 운영 앱에 반영하려면 이 브랜치의 독립 검수, 사용자 승인, 배포가 필요하다. 이번 작업은 배포하지 않았다.
- **검수 요청**: Codex 독립 검수에서 다음을 봐 주기를 요청한다.
  - 계약 문서의 주석이 의미 검증 규칙과 맞는지(특히 RESEARCH의 null 허용 목록)
  - C# 정규화기가 Jackson 출력과 같은지
- **관찰(범위 밖, 수정 안 함)**: RESEARCH에서 VERIFIED 근거는 서버 보유 검증 문서(`research.verified-documents-root`)를 인용해야만 인정된다. 검증 문서가 없으면 DISCOVER를 통과해도 RESEARCH가 `CORE_EVIDENCE_INSUFFICIENT`로 막힌다. 첫 제작 전에 해당 주제의 검증 문서를 준비해야 한다.

## 5. 변경 파일

- 제품:
  - `backend/src/main/java/com/aistudio/production/worker/WorkerOutputContract.java`(신규)
  - `WorkerInstructions.java`(계약 첨부, 버전)
  - `execution/WorkerStageAdoption.java`(채택 전 계약 검사)
  - `DiscoveryResponseValidator`·`ScriptReview`·`ScenesReview`: 상수 공개만 했고, 값과 동작은 같다
  - `resources/worker/instructions/*.md` 6개
- 테스트: `WorkerOutputContractTest`(신규, 24건), `WorkerStageAdoptionContractTest`(신규), `FrozenPromptsTest`·`ContentStrategyPromptTest`(버전 기대값)
- 문서: `docs/guides/V2-05_FIRST_IFNOVA_WORKER_RUNBOOK.md`(§4 안내, §6 도구 교체·재검증, §7 계약 요약), 이 보고서, `STATE.md`, `TASKS.md`
- CI: `.github/workflows/ci.yml`(브랜치 추가)
