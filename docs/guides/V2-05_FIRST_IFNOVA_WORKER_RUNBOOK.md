# 첫 IFNOVA 제작: 사용자 실행형 Worker 운영 절차

2026-12-01 KST · 작성 Claude Code

- 근거:
  - [유료 운영 계획 §6·§8·§9·§11](../v2/V2-05_PAID_OPERATION_READINESS_PLAN.md)
  - [준비 자료 §6](../v2/V2-05_PAID_READINESS_PREP.md)
  - `WorkerCommandRunner`, `UserWorkerFlow`, `WorkerEnvelopes`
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
   - 출력은 **스키마 JSON 하나**로 받아 작업 폴더(교환 폴더 밖)에 저장한다. 예: `work\claude-<jobId>.json`
   - 실패하거나 한도에 걸리면 재시도하지 않고 기록 후 중단한다.
3. **초안 봉투 작성**: 아래 §6 도구로 `draftScript`에 놓는다.

   ```powershell
   .\worker-envelope.ps1 -RequestId <id> -Request <교환폴더>\requestScript\<이름>.json -Kind draft -Payload work\claude-<jobId>.json
   ```

4. **Codex 검수**: Codex CLI를 **한 번** 실행한다.
   - 요청 파일의 `input`과 `instructions`의 검수 규칙, 초안 payload를 근거로 같은 스키마의 최종본 JSON 하나를 만든다.
   - 수정이 없으면 초안을 그대로 승인할 수 있다.
5. **검수 봉투 작성**:

   ```powershell
   .\worker-envelope.ps1 -RequestId <id> -Request <교환폴더>\requestScript\<이름>.json -Kind result -Payload work\codex-<jobId>.json -Draft <교환폴더>\draftScript\<이름>.json
   ```

6. **결과 확인**: 1번 명령이 결과를 출력하고 끝난다.
   - `ADOPTED`(0): 다음 단계로 간다.
   - `REJECTED`(2): 파일은 증거로 남는다. 사유를 확인한 뒤 사용자 판단으로 다시 실행한다.
   - `TIMED_OUT`(3): 다시 `worker run`을 실행하면 새 요청 파일이 발행된다. 이전 파일은 그대로 둔다.
7. **SELECT**: DISCOVER가 채택된 뒤 `worker run`을 한 번 실행한다. 서버가 선택하며 Claude·Codex 실행은 필요 없다. 수동 선택 요청이면 화면에서 후보를 고른 뒤 실행한다.

**주의**:

- 초안과 검수본은 같은 요청 파일(같은 `identity`)로 만든다. 다른 단계나 이전 시도의 파일을 쓰면 거부된다.
- 출력에 마크다운 코드 블록이나 설명 문장을 붙이지 않는다. 도구가 JSON 하나가 아니면 거부한다.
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

저장소 밖(예: `%USERPROFILE%\AI-Studio-Worker\worker-envelope.ps1`)에 저장한다. 문자 깨짐을 막기 위해 ASCII만 쓴다.

```powershell
# AI Studio user-run Worker envelope helper (Windows PowerShell 5.1). Keep outside the repository.
# It only writes one envelope file into draftScript/ or resultScript/. It makes no network call, never
# touches requestScript/ or the database, and never adopts anything: the server ("worker run") checks
# and adopts the pair. Exit codes: 0 written, 1 refused (nothing written).
# draft : .\worker-envelope.ps1 -RequestId <id> -Request <requestScript file> -Kind draft  -Payload <Claude output JSON>
# result: .\worker-envelope.ps1 -RequestId <id> -Request <requestScript file> -Kind result -Payload <Codex output JSON> -Draft <draftScript file>
param(
    [Parameter(Mandatory = $true)][long]$RequestId,
    [Parameter(Mandatory = $true)][string]$Request,
    [Parameter(Mandatory = $true)][ValidateSet('draft', 'result')][string]$Kind,
    [Parameter(Mandatory = $true)][string]$Payload,
    [string]$Draft
)
$ErrorActionPreference = 'Stop'
$utf8 = New-Object System.Text.UTF8Encoding($false)
$sha256 = [Security.Cryptography.SHA256]::Create()
function Get-Sha([string]$text) {
    ([BitConverter]::ToString($sha256.ComputeHash($utf8.GetBytes($text)))).Replace('-', '').ToLowerInvariant()
}
function Fail([string]$message) { [Console]::Error.WriteLine("REFUSED: " + $message); exit 1 }

# No paid API fallback: the Claude/Codex runs must use the subscription login, not API keys.
foreach ($name in 'ANTHROPIC_API_KEY', 'OPENAI_API_KEY', 'CODEX_API_KEY') {
    if ([Environment]::GetEnvironmentVariable($name)) { Fail "$name is set. Unset it and rerun the CLI with the subscription login." }
}

$requestPath = (Resolve-Path -LiteralPath $Request).Path
$req = [IO.File]::ReadAllText($requestPath, $utf8) | ConvertFrom-Json
$id = $req.identity
if ($req.schemaVersion -ne 1 -or $req.type -ne 'requestScript' -or $null -eq $id -or $id.schemaVersion -ne 1) {
    Fail 'Not a schema 1 requestScript file.'
}
if ([long]$id.requestId -ne $RequestId) { Fail "Request file is for request $($id.requestId), not $RequestId." }
if ('DISCOVER', 'RESEARCH', 'SCRIPT', 'SCENES' -notcontains $id.stage) { Fail "Not a Worker stage: $($id.stage)" }
if ([long]$id.jobId -lt 1 -or [long]$id.stepId -lt 1 -or [int]$id.attempt -lt 1 -or [long]$id.epoch -lt 1) {
    Fail 'Invalid identity in the request file.'
}
$name = '{0}-{1}-{2}.json' -f $id.jobId, $id.attempt, $id.epoch
if ((Split-Path $requestPath -Leaf) -ne $name -or $req.output.draft -ne "draftScript/$name" -or $req.output.review -ne "resultScript/$name") {
    Fail 'Request file name or output paths do not match its identity (job, attempt, epoch).'
}
if ((Get-Sha ([string]$req.input)) -ne $id.inputSha256) { Fail 'Frozen input hash mismatch: the request file was changed.' }

$body = [IO.File]::ReadAllText((Resolve-Path -LiteralPath $Payload).Path, $utf8).Trim()
try { $null = $body | ConvertFrom-Json } catch { Fail 'Payload is not a single JSON value (remove code fences and commentary).' }
$hash = Get-Sha $body
$envelope = [ordered]@{ schemaVersion = 1 }
if ($Kind -eq 'draft') {
    $envelope.type = 'draftScript'
} else {
    if (-not $Draft) { Fail '-Draft <draftScript file> is required for a result.' }
    $d = [IO.File]::ReadAllText((Resolve-Path -LiteralPath $Draft).Path, $utf8) | ConvertFrom-Json
    if ($d.schemaVersion -ne 1 -or $d.type -ne 'draftScript') { Fail 'Not a schema 1 draftScript file.' }
    if (($d.identity | ConvertTo-Json -Compress) -ne ($id | ConvertTo-Json -Compress)) {
        Fail 'The draft belongs to another request, step, attempt or input.'
    }
    if ((Get-Sha ([string]$d.payload)) -ne $d.payloadSha256) { Fail 'The draft payload does not match its hash.' }
    $envelope.type = 'resultScript'
    $envelope.draftSha256 = $d.payloadSha256
}
$envelope.identity = $id
$envelope.payload = $body
$envelope.payloadSha256 = $hash
$folder = if ($Kind -eq 'draft') { 'draftScript' } else { 'resultScript' }
$root = Split-Path (Split-Path $requestPath -Parent) -Parent
$target = Join-Path (Join-Path $root $folder) $name
if (Test-Path -LiteralPath $target) { Fail "Already exists, not overwritten: $target" }
$temp = Join-Path (Split-Path $target -Parent) ('.envelope-' + [Guid]::NewGuid().ToString('N') + '.tmp')
try {
    [IO.File]::WriteAllText($temp, ($envelope | ConvertTo-Json -Depth 10 -Compress), $utf8)
    # Same-folder rename without -Force: atomic, and it fails instead of replacing an existing file.
    Move-Item -LiteralPath $temp -Destination $target
} catch {
    Fail "Not written: $($_.Exception.Message)"
} finally {
    if (Test-Path -LiteralPath $temp) { Remove-Item -LiteralPath $temp -Force }
}
Write-Output "$target  payloadSha256=$hash"
```

**한계**: 이 도구는 형식만 맞춘다. 내용의 과학 정확성과 스키마 적합성은 앱의 서버 검수와 사람의 검토가 판단한다.
