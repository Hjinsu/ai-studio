# V2-05 회사 PC 종료 및 집 PC 재개

2026-12-01 KST · 운영 제품은 `review/v2-05-paid-policy-final`의 `e53ca9c5fc1f665c9bfd759bcbb699987bde27f5`다. 회사 PC 운영 기록은 `docs/v2-05-company-ops`에서 관리한다. 백업과 외부 폴더 압축은 사용자가 수행한다.

## 최신 상태 — IFNOVA 제작 잠정 보류 (2026-12-02 KST)

아래의 2026-12-01 회사 PC 기록은 이전 시점의 이력이다. 현재 보류 지점은 사용자 확인 기준으로 다음과 같다.

| 항목 | 보존 상태 |
| --- | --- |
| 운영 제품 | `254977c4fb154a6ec6c2e97fffc13597ce07bbd3` (`fix/v2-05-worker-output-review`) |
| 제작 요청 #1 | `TTS PENDING`. 채택된 `SCRIPT` 및 `SCENES` 보존 |
| 운영 차단 | 공급자 발송 및 신규 지출 차단 유지 |
| 보존 대상 | 기존 코드, 운영 DB, 채택된 결과와 외부 운영 자료 |

IFNOVA를 다시 진행하려면 사용자의 재개 지시를 기다린다. 그 전까지 아래의 실행·복원·단계 진행 절차를 적용하지 않는다. 재개 지시를 받으면 먼저 운영 제품, 요청 #1의 TTS 상태와 채택 결과, 발송·지출 차단 상태를 읽기 전용으로 확인한다. 발송 및 지출 허용에는 별도 승인이 필요하다.

향후 개발 방향은 **유아용 애니메이션 자동 제작 채널**이다. 이번에는 방향만 기록했다. 제품 개발, 유료 호출, 운영 DB 접속·변경 및 Flyway 적용은 수행하지 않았다.

## 중단 지점

| 항목 | 회사 PC 확인 결과 |
| --- | --- |
| DB | `ai_studio`, Flyway V18, 실패 0건 |
| IFNOVA | 요청 #1이 채널 설정 r5를 참조, 언어 `en-US`, 고정 전략 `ifnova`는 기존 운영 기록 기준 |
| 요청 #1 | 전체 `RUNNING`, `DISCOVER SUCCEEDED`, 평가 8건, `SELECT PENDING`, 수동 선택, 선택된 소재 없음 |
| 채택 기록 | 첫 시도 `1-1-1.json` 미채택, 두 번째 `2-2-2.json` 채택. 서버 결과 SHA-256 `53dd8fea541ab9e278cce647b8fe231aab8d05a24b6a003f3031a00838c85e77` |
| 안전 상태 | 영상 예산 3,000원, 유효 lease·예약·비용 원장·공급자 operation 각각 0건. 신규 지출, 실제 및 Fake 발송, 자동 실행 OFF |
| 파일 작업 | 두 번의 목록·SHA-256 확인에서 Worker 교환 파일 6개가 동일했다. 운영 workspace와 별도 scratch에서 파일이 관찰되지 않았고 활성 Worker 작업을 나타내는 lease가 없었다. |
| 서버 종료 | 관리자 세션의 Java PID 33036(18085), Node PID 2608(5173)에 대한 현재 세션의 종료 요청은 Windows 접근 거부. 두 서버를 띄운 터미널에서 각각 Ctrl+C 후 아래 명령으로 확인한다. MariaDB 3306은 유지한다. |

```powershell
Get-NetTCPConnection -LocalPort 18085,5173,3306 -State Listen -ErrorAction SilentlyContinue |
    Select-Object LocalPort,OwningProcess
```

Worker 봉투는 `%USERPROFILE%\AI-Studio-Operations\worker\{requestScript,draftScript,resultScript}` 안에 있고 각 폴더에 `1-1-1.json`과 `2-2-2.json`이 있다. 원본 Claude/Codex JSON과 복구 기록은 `%USERPROFILE%\AI-Studio-Worker` 및 그 아래 `discover-recovery-d4235bda\RECOVERY.md`에 있다. 봉투·복구 파일은 기존 이름과 내용을 유지해 옮기고 새 봉투로 재발행하지 않는다. 복구 기록 파일 SHA-256은 `bd2978161582ed7ef80aa06ebd53d1a0cf45827ea293c09611a310eb6a7dc850`이다.

## 집 PC 복원과 실행

1. 집 PC 저장소에서 아래 명령으로 승인 제품 전용 worktree를 만든다. 이미 해당 SHA의 정리된 worktree가 있으면 재사용한다. 별도로 문서 브랜치에서 이 기록과 [운영 절차](../reports/V2-05_COMPANY_OPERATIONS_DEPLOYMENT.md)를 읽는다.
2. 집 PC DB에 데이터가 있으면 별도 백업하고 충돌을 확인한다. 기존 DB 덮어쓰기는 별도 사용자 결정이 필요하다. 사용자 관리 V18 백업을 승인된 대상에 복원하고, 첫 기동 전 Flyway V18·실패 0건, 채널 r5, #1의 채택·평가 8건과 지출 차단을 읽기 전용으로 확인한다.
3. 이전한 `AI-Studio-Operations`, `AI-Studio-Worker`, `AI-Studio-Assets`는 새 Windows 사용자 프로필 기준으로 배치한다. Git 밖 운영 properties에서 `media.storage-root`, `media.scratch-root`, `media.audio-library-root`, `worker.exchange-root`, FFmpeg·FFprobe·폰트 경로와 각 실행 파일 또는 폰트의 SHA-256을 집 PC 기준으로 확인한다. 보호 scratch는 쓰기 ACL을 확인한 `S:\s` 하위 전용 폴더를 사용한다. 기존 요청 봉투를 덮어쓰지 않는다.
4. 음원은 `%USERPROFILE%\AI-Studio-Assets\audio-2026-12-ifnova-r2`, `ifnova-audio-2026-12-ops-r2`, 155개, 카탈로그 SHA-256 `16aba4f74b9072755caffe12b8b89195308791eb8154cd8f8c8bd9123c4bae29`다.
5. 집 PC의 DB URL과 앱 계정, prod 프로필이 요구하는 별도 Flyway 계정 환경변수를 비밀 저장소에서 실행 세션에만 설정한다. 공급자 API 키는 주입하지 않는다. 복원된 V18로 실행할 때 Flyway와 자동 실행, 실제·Fake 발송, Fake 전송을 끈다.
6. 관리자 화면에서 요청 #1의 후보 8건과 미선택 상태를 확인한다. 사용자 결정 후 수동 소재 선택을 진행한다.

```powershell
# 집 PC 저장소 루트
git fetch origin
git worktree add --detach ../ai-studio-company-approved e53ca9c5fc1f665c9bfd759bcbb699987bde27f5
Set-Location ../ai-studio-company-approved
.\gradlew.bat :backend:bootJar
if ($LASTEXITCODE -ne 0) { throw 'Backend build failed' }
$Java = (Get-Command java -ErrorAction Stop).Source  # Java 21 경로 사용
$Jar = (Resolve-Path ./backend/build/libs/backend-0.1.0-SNAPSHOT.jar).Path
$Config = Join-Path $env:USERPROFILE 'AI-Studio-Operations/application-company-no-dispatch.properties'
$ConfigUri = ([uri](Get-Item -LiteralPath $Config).FullName).AbsoluteUri
& $Java -jar $Jar --spring.profiles.active=prod "--spring.config.additional-location=$ConfigUri" --spring.flyway.enabled=false --server.address=127.0.0.1 --server.port=18085 --ai-studio.production.executor.auto-start=false --ai-studio.production.media.real-dispatch-enabled=false --ai-studio.production.media.providers.fake-dispatch-enabled=false --ai-studio.production.media.providers.fake-transport=false
```

```powershell
# 승인 worktree의 별도 터미널
Set-Location ./frontend
npm.cmd ci --no-audit --no-fund
if ($LASTEXITCODE -ne 0) { throw 'Frontend dependency install failed' }
$env:AI_STUDIO_BACKEND_URL = 'http://127.0.0.1:18085'
npm.cmd run dev -- --host 127.0.0.1 --port 5173 --strictPort
```

백엔드는 `http://127.0.0.1:18085`, 관리자 화면은 `http://127.0.0.1:5173`이다. 각 터미널의 Ctrl+C로 서버를 종료한다.

## RESEARCH와 미승인 Worker 수정

- RESEARCH를 발행하기 전에 검증 문서 관리 계정과 Worker 실행 계정을 분리한다. 문서 관리 계정만 원문을 쓰고, 백엔드에는 읽기를 부여하며 Worker 계정에는 검증 원문 쓰기를 허용하지 않는다. 선정된 소재의 원문을 등록하고 서버 읽기와 Worker 쓰기 거부를 확인한 뒤 `ai-studio.production.research.verified-documents-root`를 연결한다. 기존 회사 PC 경로는 비어 있고 운영 설정에 연결되지 않았다.
- Claude 구현은 `v2/05-worker-output-contract`, 제품 수정 `54cd9e174380fcfebeec333c578ece3d472450a9`, 최신 인수인계 `da5bd16e29ddda38465ae9b6204e1413fb9fc7de`다. 독립 검수 및 사용자 승인 전까지 운영 적용을 보류한다. [Claude 인수인계](https://github.com/Hjinsu/ai-studio/blob/da5bd16e29ddda38465ae9b6204e1413fb9fc7de/docs/handoffs/V2-05_WORKER_SCHEMA_HOME_RESUME.md)
- 집 PC의 별도 검수 worktree에서 단계별 출력 스키마와 실제 역직렬화·검증의 일치, 초안과 검수본의 canonical JSON·계보, 점수 및 null과 enum 계약, 기존 요청과 신규 요청의 지시문 동결을 확인한다. #1의 기존 지시문 버전 `worker-instructions-6+ifnova-strategy-1`과 출력 스키마 `worker-output-1` 및 제작 프로필이 보존되는지 확인한다. 기존 요청에는 새 지시문이 자동 적용되지 않는다는 Claude의 판단을 독립 검수하고, #1의 계속 진행 방법은 사용자가 결정한다.
- 이번 인수인계에서 제품 코드 변경, 테스트, DB 변경, 백업·압축, 소재 선택 및 새 요청 생성은 수행하지 않았다.
