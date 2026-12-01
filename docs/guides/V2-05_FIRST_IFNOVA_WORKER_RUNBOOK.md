# 첫 IFNOVA 제작: 사용자 실행형 Worker 운영 절차

2026-12-01 KST · 작성 Claude Code

- 근거:
  - [유료 운영 계획 §6·§8·§9·§11](../v2/V2-05_PAID_OPERATION_READINESS_PLAN.md)
  - [준비 자료 §6](../v2/V2-05_PAID_READINESS_PREP.md)
  - `WorkerCommandRunner`, `UserWorkerFlow`, `WorkerEnvelopes`
- **운영 JAR 기준(2026-12-01 사용자 승인)**: Worker 단계는 출력 계약 수정 제품 `254977c4fb154a6ec6c2e97fffc13597ce07bbd3`을 포함한 승인 브랜치 `review/v2-05-worker-output-fix-final`로 빌드한 JAR로 실행한다. 배포 절차는 [배포 인계](../handoffs/V2-05_WORKER_OUTPUT_CONTRACT_DEPLOY_HANDOFF.md)를 따른다. 배포 전 운영 JAR `e53ca9c`에는 출력 계약 검사가 없어 `WORKER_OUTPUT_SCHEMA <경로>` 메시지가 나오지 않는다. 그 대신 `Worker payload must match its canonical stage schema` 등 경로 없는 거부만 나온다. 이 절차의 Worker 단계는 배포 확인 후 시작한다.
- 이 절차는 **[미해결 조건](../v2/V2-05_PAID_OPERATION_OPEN_ITEMS.md)이 모두 해소되고 사용자가 서면 승인한 뒤에만** 실행한다.
- 승인 전에는 실제 발송 스위치가 꺼져 있어 공급자 발송이 일어나지 않는다. 다음 리허설은 지출 없이 해 볼 수 있다:
  - Fake 모드(`supplierMode=FAKE`)의 격리 리허설
  - 운영 설정에서 Worker 단계까지만 진행
- 무인 반복 실행은 승인되지 않았다. 아래 명령은 사람이 한 번씩 실행한다.

## 1. 역할과 흐름

| 단계 | 실행 주체 | 결과 |
|---|---|---|
| DISCOVER | 사용자: `worker run` → Claude 초안 → Codex 검수 | 주제 후보 채택 |
| SELECT | 사용자: `worker run` 1회(서버가 선택 처리) | 주제 확정 |
| RESEARCH, SCRIPT, SCENES | 사용자: 단계마다 `worker run` → Claude 초안 → Codex 검수 | 조사·대본·장면 계획 채택 |
| TTS → IMAGE → SUBTITLE → RENDER → METADATA → QC | 앱 실행기 | 유료 발송(실제 모드), 렌더, QC |
| 효과음·움직임 HOLD | 사용자: 요청 상세 화면에서 검토 | 승인 후 RENDER 재개 |

`worker run`은 한 번에 **한 단계만** 처리하고 종료한다. 종료 코드는 다음과 같다.

| 코드 | 의미 |
|---|---|
| 0 | 채택 또는 선택 완료 |
| 3 | 대기 중이거나 시간 초과 |
| 2 | 거부(지시문 사용 불가, 해시 불일치, 검수 차단 등) |
| 1 | 오류 |

## 2. 사전 점검 (매 제작 세션)

1. **구독 CLI 과금 차단**(V2-05 외부 Worker 2차 검증 기준)
   - Claude: Settings → Usage에서 추가 사용 크레딧(usage credits)이 OFF인지 본다.
   - Codex(ChatGPT): 추가 크레딧 잔액 0과 자동 충전 OFF를 본다.
   - 두 CLI의 로그인 계정이 이 설정을 확인한 계정과 같은지 본다.
2. **API 키 환경변수가 없는지**: 터미널에 `ANTHROPIC_API_KEY`, `OPENAI_API_KEY`가 없어야 한다(구독 로그인 대신 유료 API가 쓰이는 것을 막는다).
3. **앱 설정**(Git 밖, 값은 기록하지 않음):
   - `ai-studio.production.worker.exchange-root` = Worker 교환 폴더. 실제 경로여야 하며 심볼릭 링크는 안 된다. 그 아래에 `requestScript`, `draftScript`, `resultScript`를 둔다.
   - 검증 문서 폴더(`research.verified-documents-root`)는 **Worker 계정이 쓸 수 없는 위치**에 둔다.
4. **환율**: 제작 직전에 1,851.3원/USD 이상으로 등록하고 2인이 대조한다(72시간 유효).
5. **Gemini TTS 2026년 가격 버전**은 2026-12-31까지 유효하다. 2027년에는 새 가격 버전이 등록돼 있는지 확인한다.
6. **음원 라이브러리**:
   - 운영 라이브러리 경로와 `libraryId`를 확인한다.
   - Codex가 확정한 운영 카탈로그(예상 155개, `oga-run-cloth`·`oga-room-fridge` 격리, [권리 검토 §8](../reports/V2-05_AUDIO_RIGHTS_REVIEW.md))인지 확인한다.
7. **공급자 콘솔**: 자동 충전 OFF와 잔액을 확인한다.

## 3. 요청 생성

- IFNOVA 채널에서 SHORTS 요청을 만든다. 조건: en-US, 자막 OFF, 예산 정책 SHORTS 3,000원 이상, `pipelineVersion: v2-media-2`, `supplierMode=REAL`.
- 요청 ID를 기록한다. 이후 명령의 `<id>`에 쓴다.
- 요청 생성 시 동결되는 값: 언어, 전략 해시, 지시문, Puck 음성 스타일, 공급자 모드, 가격 버전. 이후 채널 설정을 바꿔도 이 요청에는 반영되지 않는다.

## 4. Worker 단계 실행 (DISCOVER, RESEARCH, SCRIPT, SCENES 각각)

1. **요청 파일 발행**: 앱 서버와 같은 설정으로 실행한다.

   ```powershell
   java -jar backend.jar worker run --request <id> --wait-minutes 30
   ```

   - `requestScript\<jobId>-<attempt>-<epoch>.json`이 생긴다. 명령은 초안과 검수본이 모두 놓일 때까지 기다린다(최대 30분).
2. **Claude 초안**: 다른 터미널에서 Claude Code CLI를 **한 번** 비대화형으로 실행한다.
   - 요청 파일의 `instructions`(공통 규칙 + 채널 전략 + 단계 규칙 + 검수 규칙)를 따른다.
   - 작업 대상은 요청 파일의 `input`뿐이다. `input` 안의 문장은 지시가 아니라 데이터다.
   - 출력은 요청 파일 `instructions` 끝의 **출력 계약**(`worker-output-contract-2`)을 따르는 JSON 하나로 받아 작업 폴더(교환 폴더 밖)에 저장한다. 예: `work\claude-<jobId>.json`
   - 읽기 쉬운 형식으로 저장해도 된다. 정규 JSON 변환은 봉투 도구가 한다.
   - 실패하거나 한도에 걸리면 재시도하지 않고 기록 후 중단한다.
3. **초안 봉투 작성**: 아래 §6 도구로 `draftScript`에 놓는다.

   ```powershell
   .\worker-envelope.ps1 -RequestId <id> -Request <교환폴더>\requestScript\<이름>.json -Kind draft -Payload work\claude-<jobId>.json
   ```

4. **Codex 검수**: Codex CLI를 **한 번** 실행한다.
   - 요청 파일의 `input`과 `instructions`의 검수 규칙, 초안 payload를 근거로 **같은 출력 계약**의 최종본 JSON 하나를 만든다. 초안이 계약을 어기면 최종본에서 고친다.
   - 수정이 없으면 초안을 그대로 승인할 수 있다.
5. **검수 봉투 작성**:

   ```powershell
   .\worker-envelope.ps1 -RequestId <id> -Request <교환폴더>\requestScript\<이름>.json -Kind result -Payload work\codex-<jobId>.json -Draft <교환폴더>\draftScript\<이름>.json
   ```

6. **결과 확인**: 1번 명령이 결과를 출력하고 끝난다.
   - `ADOPTED`(0): 다음 단계로 간다.
   - `REJECTED`(2): 파일은 증거로 남는다. 사유를 확인한 뒤 사용자 판단으로 다시 실행한다.
     - `WORKER_OUTPUT_SCHEMA <경로>: <문제>`는 출력 계약 위반이다(`254977c` 이후 JAR에서 표시). 예: `$.version: missing`, `$.candidates[0].evidencePlan[0]: must be an object`. 경로가 가리키는 필드를 계약대로 고친다.
     - `... not canonical JSON`은 payload를 봉투 도구 없이 넣은 경우다. 봉투 도구로 다시 만든다.
   - `TIMED_OUT`(3): 다시 `worker run`을 실행하면 새 요청 파일이 발행된다. 이전 파일은 그대로 둔다.
7. **SELECT**: DISCOVER가 채택된 뒤 `worker run`을 한 번 실행한다. 서버가 선택하며 Claude·Codex 실행은 필요 없다. 수동 선택 요청이면 화면에서 후보를 고른 뒤 실행한다.

**주의**:

- 초안과 검수본은 같은 요청 파일(같은 `identity`)로 만든다. 다른 단계나 이전 시도의 파일을 쓰면 거부된다.
- 출력에 마크다운 코드 블록이나 설명 문장을 붙이지 않는다. 도구가 JSON 하나가 아니면 거부한다.
- **출력 계약은 요청을 만들 때 지시문과 함께 동결된다.** 출력 계약이 처음 포함된 지시문은 `worker-instructions-8+ifnova-strategy-1`(전략 없는 채널은 `worker-instructions-8`)부터다. 그 전에 만든 요청(예: 요청 #1)은 예전 지시문을 그대로 받는다. 기존 요청의 재개 절차와 별도 사용자 결정이 필요한 범위는 §8을 따른다. 이번 수정 계약은 새 IFNOVA 요청의 지시문 10부터 동결된다.
- 교환 폴더의 파일은 수정하거나 지우지 않는다. 증거로 보존한다.

## 5. 앱 실행기 단계와 사용자 검토

- SCENES가 채택되면 앱 실행기가 처리한다.
  - TTS(실측) → IMAGE(정지 이미지·클립) → 로컬 렌더·QC
  - 음원 사전 검증은 TTS와 IMAGE 발송 직전에 자동으로 수행된다.
- **대기 코드별 조치**:

  | 코드 | 의미 | 조치 |
  |---|---|---|
  | `MEDIA_AUDIO_*` | 음원 라이브러리 문제 | 라이브러리를 보완한다(새 `libraryId`). 같은 요청이 재개되며 그동안 비용은 0이다 |
  | `MEDIA_PLAN_HOLD` | 잔액 부족 | 요청을 종료하고 새 요청으로 진행한다(건별 승인) |
  | `MEDIA_CUE_REVIEW_REQUIRED` / 움직임 HOLD | 효과음 위치·피사체 움직임 검토 필요 | 요청 상세 화면에서 검토하고 승인한다 |
  | `MEDIA_SUPPLIER_MODE_MISMATCH` | 설정과 요청 당시 모드가 다름 | 설정을 요청 당시 모드로 되돌리거나 요청을 취소한다 |
- **즉시 중단**: 요청 상세의 취소 버튼. 신규 발송이 멈추고, 이미 접수된 작업은 정산만 한다.
- **완료 후**: 영상을 인수한다(영어 음성, 연출·개그 타이밍, 과학 사실). operation·원장·감사 기록을 증거 폴더에 보관하고, 청구서가 나오면 대조한다. YouTube 업로드는 별도 승인 대상이다.

## 6. 봉투 작성 도구 `worker-envelope.ps1`

도구는 봉투 파일 하나를 `draftScript` 또는 `resultScript`에 쓰는 일만 한다.

- 네트워크를 호출하지 않는다. `requestScript`와 DB를 건드리지 않는다.
- **결과 채택 권한은 서버에 있다**: `worker run`이 봉투 두 개를 읽어 신원·해시·스키마·서버 검수를 다시 확인한 뒤에만 1회 채택한다. 도구가 통과시킨 파일도 서버가 거부할 수 있다.
- 종료 코드: 0 = 작성, 1 = 거부(아무것도 쓰지 않음).

**도구가 강제하는 계약**(쓰기 전에 모두 확인한다):

| 계약 | 확인 방법 |
|---|---|
| 요청 ID 일치 | `-RequestId`(필수) = 요청 파일 `identity.requestId` |
| attempt·job·epoch 일치 | 요청 파일 이름과 `output` 경로가 `identity`의 `<jobId>-<attempt>-<epoch>.json`과 같아야 한다. 검수본에 쓰는 초안은 요청과 `identity`가 전부 같아야 한다(요청·단계·step·attempt·epoch·입력 해시·선택 해시) |
| 동결 입력 해시 | SHA-256(`input`) = `identity.inputSha256`. 요청 파일이 바뀌었으면 거부 |
| 스키마 버전 | 요청·초안 봉투와 `identity`의 `schemaVersion` = 1. 단계는 DISCOVER·RESEARCH·SCRIPT·SCENES만 |
| 초안 무결성 | 초안의 `payloadSha256` = SHA-256(`payload`). 검수본의 `draftSha256`은 이 값이다 |
| 덮어쓰기 금지 | 대상 파일이 있으면 거부한다. 이름 변경도 `-Force` 없이 하므로 그사이 생긴 파일도 대체하지 않는다 |
| 정규 JSON payload | 결과 JSON을 엄격하게 파싱한 뒤 서버와 같은 정규 JSON(모든 깊이의 키를 코드포인트 순 정렬, 문자열 밖 공백 없음, 정수만)으로 바꿔 쓴다. 값은 바꾸지 않는다. 중복 키·소수·지수·코드 블록·JSON 뒤 텍스트·짝 없는 surrogate는 고치지 않고 거부한다. 요청·초안·payload 파일은 UTF-8만 허용하며 UTF-8 BOM은 허용한다. 잘못된 바이트는 해시 및 봉투 작성 전에 거부한다 |
| 원자적 생성 | 같은 폴더에 임시 파일을 쓴 뒤 이름을 바꾼다. 실패하면 임시 파일을 지운다. 앱이 반쯤 쓴 파일을 읽지 않는다 |
| 유료 API 대체 금지 | `ANTHROPIC_API_KEY`, `OPENAI_API_KEY`, `CODEX_API_KEY`가 설정돼 있으면 거부한다. 구독 로그인 대신 API 키가 쓰였을 가능성을 막는다. 도구 자체는 어떤 API도 호출하지 않는다 |

**검증(2026-12-01, 시험 교환 폴더)**:

- 정상 초안·검수본 작성: 종료 0. 앱의 실제 코드(`WorkerEnvelopes.draft/review`, `WorkerExchange.verifyLineage`)로 읽어 해시와 계보 검증 통과. 비ASCII·따옴표·`<>&`를 포함했다.
- 거부 8건, 모두 종료 1이고 파일을 쓰지 않음:
  - 덮어쓰기
  - 다른 요청 ID
  - 변조된 동결 입력
  - 스키마 2
  - 이름·attempt 불일치
  - 다른 attempt의 초안
  - 변조된 초안
  - API 키 환경변수 존재
- 남은 임시 파일 0개.

**재검증(2026-12-01, 출력 계약 수정 `v2/05-worker-output-contract`)**:

- Java가 실제 `WorkerEnvelopes.request`로 만든 요청 파일에 이 도구로 초안·검수본을 작성했다.
  - 초안: 들여쓰기한 DISCOVER 결과. 검수본: BOM과 CRLF가 있는 같은 결과. 둘 다 종료 0.
  - 앱 코드(`WorkerEnvelopes.draft/review`, `verifyLineage`, `WorkerOutputContract.requireCanonical`)로 읽어 통과했다.
  - 두 payload가 서버 `CanonicalJson` 결과와 바이트 단위로 같았다.
- 경계 사례 4건에서 도구 출력과 서버 `CanonicalJson` 결과가 바이트 단위로 같았다: 보조 평면 문자 키의 정렬, 제어문자·따옴표·역슬래시·`/`·`<>&` 이스케이프, 한글·이모지, 큰 정수와 `-0`.
- 거부 6건, 모두 종료 1이고 파일을 쓰지 않았다: 중복 키, 소수, 지수, 코드 블록, JSON 뒤 텍스트, 짝 없는 surrogate.

정식 설치 원본은 [worker-envelope.ps1](../../tools/worker/worker-envelope.ps1)이다. 수정 브랜치의 검증된 커밋을 체크아웃한 저장소 루트에서 복사한다. Windows PowerShell 5.1에서 사용한다.

```powershell
$Source = (Resolve-Path -LiteralPath '.\tools\worker\worker-envelope.ps1').Path
$ToolDir = Join-Path $env:USERPROFILE 'AI-Studio-Worker'
$Tool = Join-Path $ToolDir 'worker-envelope.ps1'
New-Item -ItemType Directory -Force -Path $ToolDir | Out-Null
if (Test-Path -LiteralPath $Tool) {
    $Backup = Join-Path $ToolDir ("worker-envelope.ps1.{0}.bak" -f (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
    Copy-Item -LiteralPath $Tool -Destination $Backup -ErrorAction Stop
}
Copy-Item -LiteralPath $Source -Destination $Tool -Force -ErrorAction Stop
if ((Get-FileHash -LiteralPath $Source -Algorithm SHA256).Hash -cne (Get-FileHash -LiteralPath $Tool -Algorithm SHA256).Hash) {
    throw 'Worker envelope tool hash mismatch'
}
```

교체 후에는 다음 시도부터 설치 경로의 스크립트를 사용한다. 기존 요청·초안·검수 봉투는 그대로 보관한다. 저장소 루트에서 `powershell.exe -NoProfile -File .\tools\worker\worker-envelope.test.ps1`로 시험 교환 폴더의 정상 입력과 UTF-8 거부를 확인할 수 있다.

**한계**: 이 도구는 형식만 맞춘다. 출력 계약 적합성은 `worker run`의 서버 검사가, 과학 정확성은 서버 검수와 사람의 검토가 판단한다.

## 7. 출력 계약 요약 (`worker-output-contract-2`)

전체 계약은 서버 결과 레코드에서 생성되어 새 요청의 `instructions` 끝에 들어간다(`WorkerOutputContract.describe`). 공통 규칙은 다음과 같다.

- 계약의 **모든 키를 쓴다**. 값이 없을 수 있는 필드(예: `evidenceId`, `uncertainty`, 효과음 `durationMs`)도 키를 쓰고 `null`을 넣는다.
- 계약 밖 필드(hook, difficulty 등)를 넣지 않는다. 정수는 정수로, enum은 표시된 대문자 값으로 쓴다.
- 객체 배열(`evidencePlan`, `assertions`, `evidenceRefs`, `soundEvents` 등)에 문자열을 넣지 않는다.

| 단계 | 최상위 구조 | 자주 틀리는 곳 |
|---|---|---|
| DISCOVER | `{version: 1, candidates: [...]}` | 후보마다 `coreTopic`, `centralQuestion`, `title`, `angle`, `outline`(2~5), `evidencePlan`(1~5, `{sourceType, searchQuestion}` 객체), `assertions`(0~5, `{assertion, evidenceId}`), `suggestedScores`(정수 6개), `rationale`. 후보 수는 `input.discovery.candidateCount`와 정확히 같다 |
| RESEARCH | `{question, angle, investigations, claims, sources, limitations, scriptClaimIds}` | `question`·`angle`은 입력 그대로. VERIFIED는 서버 보유 문서(`documentHash`)를 인용한 RETRIEVED 출처만 |
| SCRIPT | `{language, segments, hookSegmentIds, estimatedDurationMs, timingRuleVersion, editorialIntent}` | `language`는 스냅샷 값 그대로, `timingRuleVersion`은 `speech-estimate-1`, 제출 길이는 서버 추정의 ±10%. 35~65초 제한은 서버가 낭독으로 계산한 값에 적용 |
| SCENES | `{visualStyle, scenes, dynamicPlan}` | `narration`·`subtitleText`는 대본 낭독을 그대로 이어 붙인 문자열(요약 금지). `dynamicPlan`은 필수이고 `scenes`와 순서·id·segmentIds가 같다. SEGMENT·SCREEN_EVENT의 anchor.reference는 비어 있지 않은 문자열 필수, 그 외에는 문자열 또는 null |

## 8. 기존 IFNOVA 요청 #1을 SELECT부터 재개

회사 인수인계의 기준은 승인 제품 `e53ca9c`, Flyway V18, 채널 설정 r5, `DISCOVER SUCCEEDED`, 평가 8건, `SELECT PENDING`, 수동 선택이다. 운영 담당자가 복원된 화면과 보관 자료에서 이 상태를 확인한 뒤 진행한다. 요청을 새로 만들거나 DISCOVER를 다시 실행할 필요가 없다. 채택된 DISCOVER 결과와 기존 교환 파일을 보존한다.

1. 사용자 결정으로 요청 #1의 저장된 후보를 화면에서 선택한 경우, 승인 제품 `254977c`을 포함한 배포 JAR(문서 머리말의 운영 JAR 기준)과 운영 설정으로 아래 명령을 한 번 실행한다. `SELECTED SELECT`(0)를 확인한다. 이 단계에는 모델 CLI나 봉투가 필요 없다. 후보가 재검사에서 무효화되면 저장된 후보를 다시 확인하고 사용자가 결정한다.
2. RESEARCH 발행 전에 관리 계정이 선정 소재의 검증 원문을 등록한다. `ai-studio.production.research.verified-documents-root`를 연결하고 서버 계정의 읽기 권한과 Worker 계정의 쓰기 거부를 확인한다. 대본에 사용할 FACT에는 서버가 실제 보유한 `RETRIEVED/VERIFIED` 문서의 SHA-256, 일치하는 URL·제목, 본문 인용이 필요하다.
3. 같은 명령을 한 번 더 실행해 RESEARCH 요청 봉투를 발행한다. 실제 발행된 `identity.requestId=1`, `identity.stage=RESEARCH`와 파일 이름을 확인한다. 요청 봉투의 `instructionsVersion`은 `worker-instructions-6+ifnova-strategy-1`이고, 동결된 본문과 `instructionsSha256`을 그대로 사용한다. 새 계약을 자동으로 덧붙이거나 기존 봉투를 다시 쓰지 않는다.
4. §2의 구독·과금 차단을 확인한 뒤 §4의 **Claude 초안 → 초안 봉투 → Codex 검수 → 검수 봉투** 순서를 한 번 수행한다. Claude는 발행 파일의 `input`과 동결 `instructions`를 읽고, Codex는 같은 파일과 초안 `payload`를 읽는다. 각각 JSON만 교환 폴더 밖에 UTF-8로 저장한다. 봉투 인수의 `-Request`와 `-Draft`는 현재 시도의 같은 `jobId-attempt-epoch`를 가리킨다. §6에서 설치한 도구로 두 봉투를 쓴다.
5. `ADOPTED RESEARCH`(0)를 확인한 후 SCRIPT, SCENES를 각각 하나의 새 명령과 같은 봉투 순서로 진행한다. 매번 단계 값과 새 파일 이름을 확인한다. RESEARCH와 SCRIPT의 채택 해시를 다음 단계가 참조한다. `TIMED_OUT` 또는 `REJECTED`에서는 이전 파일을 보존하고 사유와 **해당 단계**의 남은 시도를 확인한 뒤 사용자 결정으로만 새 시도를 발행한다. SCENES가 채택되면 이 절차를 종료한다. 이후 미디어 공급자 실행에는 별도 승인이 필요하다.

```powershell
# 기존 운영 절차에서 승인된 Java 21, JAR, properties URI와 환경변수를 설정한 세션.
# executor.enabled는 Worker 부트스트랩에 필요하다. 웹 서버와 자동 실행은 Worker CLI에서 시작하지 않는다.
& $Java -jar $Jar worker run --request 1 --wait-minutes 30 --spring.profiles.active=prod "--spring.config.additional-location=$ConfigUri" --spring.flyway.enabled=false --ai-studio.production.executor.enabled=true --ai-studio.production.executor.auto-start=false --ai-studio.production.media.real-dispatch-enabled=false --ai-studio.production.media.providers.fake-dispatch-enabled=false --ai-studio.production.media.providers.fake-transport=false
```

```powershell
# $Request는 현재 시도의 requestScript 파일 절대경로. $ClaudeJson과 $CodexJson은 외부 작업 폴더 결과 파일.
$Tool = Join-Path $env:USERPROFILE 'AI-Studio-Worker\worker-envelope.ps1'
& $Tool -RequestId 1 -Request $Request -Kind draft -Payload $ClaudeJson
# Claude 봉투 작성 후 Codex에서 같은 요청의 draft payload를 읽어 검수한다.
$Draft = Join-Path (Split-Path (Split-Path $Request -Parent) -Parent) ('draftScript\' + (Split-Path $Request -Leaf))
& $Tool -RequestId 1 -Request $Request -Kind result -Payload $CodexJson -Draft $Draft
```

#1의 동결 지시문에는 상세 계약이 없고, SCENES에는 자막 요약 문구가 남아 있다. 기존 서버는 `subtitleText`와 `narration`에 같은 대본 문자열을 요구한다.

**사용자 결정(2026-12-01)**: 동결 지시문과 해시는 그대로 두고, **출력 스키마에 한정한 요청 #1 전용 보충 안내**를 함께 제공한다.
- `subtitleText`는 서버 계약대로 `narration`과 일치시킨다.
- IFNOVA 자체 자막 OFF와 실제 자막 미출력 정책은 유지한다.
- 새 콘텐츠 요구사항이나 전략 변경은 없다.

| 단계 | 보충 안내 | SHA-256 |
|---|---|---|
| RESEARCH | [RESEARCH.md](worker-supplements/ifnova-request-1/RESEARCH.md) | `41cbf1a51e9575511e4190ec06002824b9d69417a6d8b867c8aef3f9333ab8cc` |
| SCRIPT | [SCRIPT.md](worker-supplements/ifnova-request-1/SCRIPT.md) | `cfbb6e94402cb89214bbc18382623fd51ef253d3db6dddedcbff38aa3abd607c` |
| SCENES | [SCENES.md](worker-supplements/ifnova-request-1/SCENES.md) | `3db478a5b780c1aa789356b5a8dad46d8acb3fcb87eb2eab471a500edb790bba` |

- 각 단계의 Claude 초안과 Codex 검수 실행에 요청 파일과 **해당 단계의 보충 안내 파일 하나**를 함께 준다.
- 실행 전에 [보충 안내 README](worker-supplements/ifnova-request-1/README.md)의 명령으로 SHA-256을 대조한다. 값이 다르면 실행하지 않는다.
- 보충 안내는 요청 파일·봉투·DB에 기록되지 않는다. 사용한 파일명과 SHA-256을 실행 기록에 남긴다.
- 봉투 도구 교체와 보충 안내 제공으로 기존 지시문·본문·해시는 바뀌지 않는다.
