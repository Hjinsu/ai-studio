# V2-05 회사 PC 운영 준비와 최초 IFNOVA 영상 체크리스트

2026-12-01 KST · Codex · 기준 v2/05-paid-policy-fix, cb2837b8d39efe70019d4df2817d8b79f97ac5ec · Claude 독립 검수 대기

> **최종 제품과의 관계(2026-12-01 확인)**: 이 리허설의 제품 기준 `cb2837b`과 최종 승인 기준 `a511024` 사이의 변경은 `.github/workflows/ci.yml`의 CI 대상 한 줄, `STATE.md`, 검수·미해결 조건 문서뿐이다. `backend/src/main`(migration V1~V18 포함), 빌드 설정, `infra`, 프런트 소스에는 변경이 없다. 따라서 이 리허설 결과(V6·V9~V18 적용, prod 기동)는 최종 제품에 그대로 유효하다. 운영 DB 적용은 별도 승인 대상이다.

[유료 운영 계획](../v2/V2-05_PAID_OPERATION_READINESS_PLAN.md)과 [사용자 실행 Worker 절차](V2-05_FIRST_IFNOVA_WORKER_RUNBOOK.md)를 재사용한다. 이번 작업은 읽기 전용 DB 점검과 문서 작성으로 한정했다. 아래 명령은 승인 후 사용자가 실행한다.

## DB 현황과 migration

MariaDB Windows 서비스가 실행 중이고 전용 ai_studio 스키마에 로컬 연결됐다. 서버 11.8.2, utf8mb4 / utf8mb4_unicode_ci, 확인한 테이블 14개는 모두 InnoDB다. 기본 시간대는 SYSTEM(한국 표준시)이며 앱은 연결 세션을 UTC로 설정한다. 점검 계정에 보이는 트리거 15개, 루틴·이벤트 각 0개다. 업무 데이터와 자격 증명은 출력하지 않았다.

Flyway **V1~V5 성공 5건, 실패 0건**. SQL 파일 체크섬과 이력의 체크섬이 모두 일치했다. 기준 제품에 필요한 **미적용 11개**는 다음 순서다.

| 버전 | 파일 |
|---|---|
| V6 | V6__create_content_domain.sql |
| V9 | V9__create_production_contract.sql |
| V10 | V10__create_production_discovery.sql |
| V11 | V11__preserve_discovery_rechecks.sql |
| V12 | V12__create_production_stage_result.sql |
| V13 | V13__create_production_media.sql |
| V14 | V14__real_production_contract.sql |
| V15 | V15__production_result_ownership.sql |
| V16 | V16__media_cue_review.sql |
| V17 | V17__production_provider_binding.sql |
| V18 | V18__media_motion_review.sql |

V7·V8은 기준 브랜치에 없고, PP-R01~03은 기존 감사 원장을 사용해 신규 migration을 추가하지 않았다. 현재 production_request 테이블이 없으므로 최신 제품의 운영 제작과 scratch 6개의 lease·비용 예약 확인은 보류한다.

독립 검수와 적용 SHA 확인 후 사용자가 백업, 격리 복원 및 운영 적용을 승인한다. 운영 적용은 prod profile과 별도 Flyway 계정 환경변수 AI_STUDIO_DB_MIGRATION_USER / AI_STUDIO_DB_MIGRATION_PASSWORD를 쓴다. 배포 전 격리 사본에서 리허설하고, 운영 적용 후 Flyway 이력의 성공 16건·최종 V18을 읽기 전용으로 확인한다. SQL 개별 실행·Flyway repair·DB 삭제를 적용 절차로 사용하지 않는다. Scratch는 운영 DB 준비 후 현재 lease·비용 예약을 별도 확인한다.

## 백업과 격리 복원 명령

사용자가 백업을 승인한 뒤, 쓰기와 DDL을 중지한 유지보수 창에서 실행한다. 대상은 전용 스키마 하나다. 백업 권한과 Git 외부의 접근 제한 저장 위치를 먼저 준비한다. -p는 콘솔 입력을 사용한다. 덤프는 미디어 Workspace와 음원 파일을 포함하지 않는다. [MariaDB 백업 및 덤프 옵션](https://mariadb.com/docs/server/clients-and-utilities/backup-restore-and-import-clients/mariadb-dump)

~~~powershell
$Bin = Join-Path $env:ProgramFiles 'MariaDB 11.8\bin'
$BackupDir = Read-Host '승인된 Git 외부 백업 폴더의 절대경로'
$BackupUser = Read-Host '백업 계정'
$Dump = Join-Path (Resolve-Path -LiteralPath $BackupDir).Path ("ai-studio-" + [guid]::NewGuid().ToString('N') + ".sql")
& "$Bin\mariadb-dump.exe" --no-defaults --protocol=TCP --host=127.0.0.1 --port=3306 "--user=$BackupUser" -p --single-transaction --quick --triggers --routines --events --hex-blob --default-character-set=utf8mb4 --skip-add-drop-table "--result-file=$Dump" ai_studio
if ($LASTEXITCODE -ne 0 -or !(Test-Path -LiteralPath $Dump) -or (Get-Item -LiteralPath $Dump).Length -eq 0) { throw '백업 실패. 이 파일로 복원이나 적용을 진행하지 마십시오.' }
Get-FileHash -LiteralPath $Dump -Algorithm SHA256
~~~

복원 대상은 DBA가 별도 루프백 MariaDB 인스턴스에 준비한 빈 ai_studio_restore_check다. 덤프를 같은 터미널의 $Dump로 지정하거나 검증된 경로를 다시 입력한다. 운영 3306으로 복원하지 않는다. 복원 후 이력과 테이블·트리거를 원본과 대조한다. 실제 운영 복구는 별도 승인과 유지보수 창에서 진행한다. [MariaDB 복원 절차](https://mariadb.com/docs/server/mariadb-quickstart-guides/mariadb-restore-guide)

~~~powershell
$RestorePort = [int](Read-Host '승인된 격리 MariaDB 포트')
if ($RestorePort -le 0 -or $RestorePort -gt 65535 -or $RestorePort -eq 3306) { throw '격리 포트를 확인하십시오.' }
$RestoreUser = Read-Host '격리 복원 계정'
$Target = @('--no-defaults','--protocol=TCP','--host=127.0.0.1',"--port=$RestorePort","--user=$RestoreUser",'-p','--database=ai_studio_restore_check')
$Objects = & "$Bin\mariadb.exe" @Target --batch --skip-column-names --execute='SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()'
if ($LASTEXITCODE -ne 0 -or $Objects -ne '0') { throw '격리 복원 스키마가 비어 있지 않거나 연결 실패' }
$Source = (Resolve-Path -LiteralPath $Dump).Path.Replace('\','/')
& "$Bin\mariadb.exe" @Target "--execute=SOURCE $Source"
if ($LASTEXITCODE -ne 0) { throw '복원 실패' }
& "$Bin\mariadb.exe" @Target --batch --execute='SELECT version,script,checksum,success FROM flyway_schema_history ORDER BY installed_rank'
~~~

## 공급자 비활성 실행 구성

회사 PC 기본 java는 17이지만 Gradle toolchain에 Java 21이 있고 Node 24가 설치돼 있다. 아래는 적용 후 회사 PC 루프백 확인용 local profile이다. 실제 HTTPS 운영 profile은 기존 운영 계획을 따른다. 현재 V5 DB에 최신 앱을 기동하지 않았다.

사용자 승인 후 Git 밖 %USERPROFILE%/AI-Studio-Operations/application-no-dispatch.properties를 다음과 같이 준비한다. 제안 폴더는 현재 없었다. 운영 DB 자격 증명 세 가지(AI_STUDIO_DB_URL, AI_STUDIO_DB_USER, AI_STUDIO_DB_PASSWORD)는 비밀 저장소에서 프로세스 환경으로 주입한다. prod profile은 별도 migration 계정을 사용한다.

~~~properties
spring.flyway.enabled=false
server.address=127.0.0.1
ai-studio.production.planning-enabled=false
ai-studio.production.executor.enabled=false
ai-studio.production.executor.auto-start=false
ai-studio.production.media.enabled=false
ai-studio.production.media.real-pipeline-enabled=false
ai-studio.production.media.real-dispatch-enabled=false
ai-studio.production.media.providers.fake-transport=false
ai-studio.production.media.providers.fake-dispatch-enabled=false
ai-studio.production.media.providers.gemini-key-env=GEMINI_API_KEY
ai-studio.production.media.providers.fal-key-env=FAL_KEY
ai-studio.production.media.audio-library-root=${user.home}/AI-Studio-Assets/audio-2026-12-ifnova-r2
~~~

GEMINI_API_KEY와 FAL_KEY는 어댑터가 프로세스 환경에서 읽는 기본 이름이다. 비활성 점검 시 주입하지 않는다. 공급자 활성화 승인 후 지정된 백엔드 프로세스 환경으로만 주입하고 새 프로세스에서 적용한다. 값은 파일·명령 인수·보고서·Git에 쓰지 않는다. Worker 터미널에는 공급자 키와 ANTHROPIC_API_KEY·OPENAI_API_KEY 없이 구독 로그인으로 실행한다.

공급자 활성화가 별도 승인된 경우에만, 승인된 백엔드 기동 명령을 실행할 **같은 터미널**에서 다음 입력 절차를 사용한다. 이 블록은 시스템 환경 변수를 저장하지 않으며 휴대 터미널을 종료하기 전에 아래 마지막 줄로 정리한다. 공급자 발송 스위치는 이 블록이 변경하지 않는다.

~~~powershell
foreach ($Name in 'GEMINI_API_KEY','FAL_KEY') {
  $Secret = Read-Host "$Name (표시하지 않음)" -AsSecureString
  $Pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Secret)
  try { [Environment]::SetEnvironmentVariable($Name,[Runtime.InteropServices.Marshal]::PtrToStringBSTR($Pointer),'Process') }
  finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($Pointer); $Secret.Dispose() }
}
# 이 터미널에서 승인된 백엔드를 실행한다. 백엔드 종료 후:
Remove-Item Env:GEMINI_API_KEY,Env:FAL_KEY -ErrorAction SilentlyContinue
~~~

승인된 제품 worktree 루트에서 백엔드를 준비한다. 운영 schema 적용과 기동 승인을 받은 뒤 실행한다.

~~~powershell
.\gradlew.bat :backend:bootJar
if ($LASTEXITCODE -ne 0) { throw 'bootJar 빌드 실패' }
$Java = Get-ChildItem "$env:USERPROFILE\.gradle\jdks\eclipse_adoptium-21-*\bin\java.exe" | Select-Object -First 1 -ExpandProperty FullName
if (!$Java) { throw 'Java 21 실행 파일을 지정하십시오.' }
& $Java -version
$Jar = (Get-Item .\backend\build\libs\backend-0.1.0-SNAPSHOT.jar).FullName
$Ops = Join-Path $env:USERPROFILE 'AI-Studio-Operations'
$Config = Join-Path $Ops 'application-no-dispatch.properties'
$ConfigUri = ([uri](Get-Item -LiteralPath $Config).FullName).AbsoluteUri
& $Java -jar $Jar --spring.profiles.active=local "--spring.config.additional-location=$ConfigUri" --spring.flyway.enabled=false --server.address=127.0.0.1 --server.port=8080 --ai-studio.production.executor.auto-start=false --ai-studio.production.media.real-dispatch-enabled=false --ai-studio.production.media.providers.fake-dispatch-enabled=false
~~~

같은 제품 worktree의 별도 터미널에서 프런트를 실행하고, 승인된 백엔드 시작 뒤 health를 확인한다.

~~~powershell
Set-Location .\frontend
$env:AI_STUDIO_BACKEND_URL = 'http://127.0.0.1:8080'
npm.cmd ci
if ($LASTEXITCODE -ne 0) { throw '의존성 설치 실패' }
npm.cmd run dev -- --host 127.0.0.1
# health 확인은 별도 터미널에서
Invoke-RestMethod 'http://127.0.0.1:8080/actuator/health'
~~~

## 최종 음원 및 사용자 실행 Worker

음원 경로는 %USERPROFILE%/AI-Studio-Assets/audio-2026-12-ifnova-r2다. ID ifnova-audio-2026-12-ops-r2, 155개, library.json SHA-256 16aba4f74b9072755caffe12b8b89195308791eb8154cd8f8c8bd9123c4bae29. 회사 PC 파일과 기존 audio-library.properties의 경로가 일치했다. 카탈로그 전체 검증은 반복하지 않았다.

교환 경로는 $Ops/worker 제안이다. 관리자 승인 후 기존 실경로와 ACL을 확정한다. 사용자와 서버 계정만 필요한 접근을 주고, ai-studio.production.research.verified-documents-root는 Worker가 수정할 수 없는 검증 자료 폴더로 지정한다. claude 및 codex 명령은 회사 PC에 존재한다. 구독 로그인 계정과 추가 크레딧·자동 충전 설정은 사용자가 확인한다.

아래 명령은 사용자 승인 후 한 단계씩 실행한다. DISCOVER·RESEARCH·SCRIPT·SCENES마다 동일 요청 파일과 식별자로 Claude 초안, Codex 검수, 서버 채택을 진행한다. SELECT는 서버가 선택한다. 원시 JSON은 교환 폴더 밖에 두고 runbook §6의 봉투 도구를 사용한다. 실패·타임아웃은 사용자 판단으로 처리한다. 이 명령은 채택 상태를 DB에 기록하므로 현재 읽기 전용 작업에서는 실행하지 않았다. [Worker 단계 및 봉투 작성 상세](V2-05_FIRST_IFNOVA_WORKER_RUNBOOK.md)

~~~powershell
# 위 $Ops, $Java, $Jar, $ConfigUri를 같은 값으로 준비한 별도 터미널
$Exchange = Join-Path $Ops 'worker'
'requestScript','draftScript','resultScript' | ForEach-Object { New-Item -ItemType Directory -Path (Join-Path $Exchange $_) -Force | Out-Null }
$RequestId = [long](Read-Host '사용자가 승인한 요청 ID')
if ($RequestId -lt 1) { throw '요청 ID를 확인하십시오.' }
& $Java -jar $Jar worker run --request $RequestId --wait-minutes 30 --spring.profiles.active=local "--spring.config.additional-location=$ConfigUri" "--ai-studio.production.worker.exchange-root=$Exchange" --spring.flyway.enabled=false --ai-studio.production.planning-enabled=true --ai-studio.production.executor.enabled=true --ai-studio.production.executor.auto-start=false --ai-studio.production.media.real-dispatch-enabled=false --ai-studio.production.media.providers.fake-dispatch-enabled=false
~~~

## 최초 영상 제작 전 사용자 체크리스트

- [ ] Claude 독립 검수 완료와 제품 SHA 승인. 운영 DB 백업·격리 복원·migration 각각 승인 및 V18 확인. 이후 scratch 6개의 lease·비용 예약을 재확인한다.
- [ ] 공급자 발송·실행기 자동 시작 OFF로 기본 화면과 health 확인. 미디어 Workspace, 전용 scratch, FFmpeg·FFprobe·폰트 권리와 승인 해시를 기존 계획 §6대로 준비. S:는 마운트됐으며 운영 권한과 연결은 미적용이다.
- [ ] IFNOVA en-US SHORTS, 40~60초, 1080×1920 CFR, 자막 OFF, Puck, 동결 지시문과 가격 버전을 대조. 운영 REAL 요청과 이전 Fake 요청의 계보 구분.
- [ ] Gemini·fal 자동 충전 OFF, SKU 권리·청구 대조·가격 만료 확인. Gemini 최대 청구 검증 플래그 false 및 모델·가격에 고정한 사용자 수용 기록 확인. FLUX·Wan의 미해결 최대 청구·권리 확인은 기존 계획에 따라 해소. 기존 환율 하한·72시간 유효 및 영상당 3,000원 운영 예산 확인. 첫 영상 지출과 실제 공급자 활성화는 별도 사용자 승인.
- [ ] Worker를 사용자가 단계별 실행하고 채택 결과를 확인. 확정 SCENES의 CRITICAL 카테고리·태그·중복·동작을 155개 목록으로 검토하고 선택 음원을 청취. 필요한 정확 태그만 보완. Wan은 필요 움직임이 5초를 넘고 10초 이하면 10초 생성 견적과 예약을 확인.
- [ ] UNKNOWN·예산 초과·동작 검수 HOLD는 기존 대기·복구·사람 검수로 처리. 최종 영상의 사실·움직임·음향과 원장·정산을 확인. YouTube 업로드는 별도 승인.
