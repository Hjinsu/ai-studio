# V2-05 회사 PC 운영 적용 기록

2026-12-01 KST. 작업 범위는 승인 제품의 운영 배포다. 앱과 Flyway 접속 환경 변수 다섯 개가 설정됐다. 앱 사용자명의 호스트 접미사를 제거한 뒤 다시 확인한 결과, Flyway 계정은 운영 DB에 연결됐고 앱 계정은 MariaDB 접근 거부를 반환했다. 앱 계정의 JDBC 접속을 확인할 때까지 운영 migration과 서버 기동을 보류한다.

## 승인 기준 및 사전 확인

- 승인 브랜치 `review/v2-05-paid-policy-final`, 최종 승인 기록 `e53ca9c5fc1f665c9bfd759bcbb699987bde27f5`, 독립 검수 기준 `a5110247065881689c275ed95e84fa7b7802c889`. 두 기준 간 변경은 문서에 한정된다. 검수 기준의 CI `46583455926`은 성공했다.
- 리허설 제품 `cb2837b8d39efe70019d4df2817d8b79f97ac5ec`과 승인 기록 사이 `backend frontend gradle infra/mariadb .env.example`의 Git diff는 비어 있다. migration, Flyway와 DB 연결, 실행기 시작 및 공급자 제어 설정에 같은 리허설 결과를 적용할 수 있다. [운영 준비 가이드](../guides/V2-05_COMPANY_OPERATIONS_PREPARATION.md) · [격리 리허설](V2-05_COMPANY_DB_MIGRATION_REHEARSAL.md)
- 운영 worktree는 기본 저장소와 같은 상위 폴더의 `ai-studio-v2-05-company-ops`, 문서 브랜치는 `docs/v2-05-company-ops`다.
- 대상은 루프백의 MariaDB 3306에 있는 AI Studio 전용 `ai_studio` 스키마다. Flyway V1~V5 성공 5건, 실패 0건이다. 테이블 14개, 관리자 1건, 채널 1건, 채널 설정 3건, 예산 정책 6건, 비용과 예약 각각 0건을 확인했다. MariaDB 서비스와 8080의 기존 Java 프로세스는 계속 실행 중이다.
- 재개 시점에 운영 migration 전용 환경 변수 두 개가 프로세스에 설정되어 있었다. MariaDB 클라이언트로 루프백 3306의 `ai_studio`에 인증했고, 해당 스키마 범위의 `ALL PRIVILEGES`, binlog OFF, V1~V5 성공 5건을 읽기 전용으로 확인했다. 기존 배포 사전 점검 백업의 SHA-256도 기록과 일치했다.
- 승인 SHA의 CI 기준은 사용자 제공 run `46591714558` 성공 7/7이다. 로컬 운영 브랜치 참조는 승인 SHA와 일치했고, 문서 브랜치와 승인 SHA의 차이는 이 배포 기록 파일이었다.
- 재개 후 JDBC 접속 대상이 루프백 3306의 `ai_studio`이며 앱 계정과 migration 계정이 서로 다름을 확인했다. Flyway 계정의 JDBC 연결, 스키마 범위 권한, V1~V5 성공과 실패 0건을 다시 확인했다. 앱 계정은 MariaDB CLI에서 SSPI 자격 증명 없음(1105), JDBC에서 GSSAPI 인증 실패(SQLState 28000, 1045)를 반환했다.
- 사용자명 정정 후 호스트 접미사와 앞뒤 공백이 없는 상태에서 Java 21과 MariaDB JDBC로 재검증했다. 앱 계정은 GSSAPI 오류 없이 접근 거부(SQLState 28000, 1045)를 반환했다. MariaDB CLI에서도 1045를 반환했다. Flyway 계정의 JDBC 연결과 V1~V5 성공 및 실패 0건은 재확인했다.
- 다음 단계는 배포 세션에서 운영 앱 계정의 JDBC 인증을 해결하고 동일 스키마 접속을 확인하는 것이다. 그 직후 신규 백업부터 적용을 재개한다. 이번 확인에서 운영 DB 쓰기, 신규 백업, migration, 기동 및 전체 회귀 테스트는 실행하지 않았다.

## 최신 백업

- 경로는 `%USERPROFILE%\AI-Studio-Backups\2026-12-01\ai-studio-v5-predeploy-cdc4492d1a54495ba5f11bb1d4eb635c.sql`이다.
- 2026-12-01 15:36:19 KST, 51,494바이트, SHA-256 `47ed040731396feb927209646d0a921ae70d552dc8559b859f10059dd8efea85`.
- `mariadb-dump`의 단일 트랜잭션과 스트리밍 옵션을 사용했다. 덤프 완료 시각 주석만 제외하면 격리 복원에 성공했던 리허설 백업과 바이트가 일치했다. 이 백업은 생성 시점의 상태를 보존한다. 실제 적용 직전 대상과 작업 상태를 다시 확인하고 새 백업을 별도 파일에 만든다.

## 기동 준비 및 남은 검증

- `gradlew.bat :backend:bootJar`, `npm.cmd ci --no-audit --no-fund`, `npm.cmd run build` 성공. 백엔드 health, V18 validate, 관리자 로그인·화면은 기동 후 확인해야 한다.
- 로컬 운영 설정 파일은 `%USERPROFILE%\AI-Studio-Operations\application-company-no-dispatch.properties`다. 루프백 18085, 계획 및 실행기 자동 시작 OFF, 실제·Fake 발송 OFF, 실제 미디어 파이프라인 OFF이며 API 키를 주입하지 않았다. 런타임 확인은 기동 후 수행한다.
- 음원 설정 경로는 `%USERPROFILE%\AI-Studio-Assets\audio-2026-12-ifnova-r2`다. 카탈로그의 ID `ifnova-audio-2026-12-ops-r2`, 155개 및 SHA-256 `16aba4f74b9072755caffe12b8b89195308791eb8154cd8f8c8bd9123c4bae29`를 확인했다. 앱 로딩은 기동 후 확인한다.
- Worker 교환 경로 `%USERPROFILE%\AI-Studio-Operations\worker` 아래 `requestScript`, `draftScript`, `resultScript`를 준비하고 광범위한 사용자 그룹에 허용된 ACL이 없는 것을 확인했다. 실행 전 [사용자 실행형 Worker Runbook](../guides/V2-05_FIRST_IFNOVA_WORKER_RUNBOOK.md)을 따른다. 실제 제작 요청은 생성하지 않았다.
- 보호 scratch는 별도 `S:\s\company-ops-v205`를 사용한다. 기존 후보 `r5-i37-a1`, `r5-i38-a1`, `r5-i39-a1`, `r5-i40-a1`, `r5-i41-a1`, `r5-i43-a1`는 보존했다. 운영 V18의 lease 및 비용 예약 대조가 남아 있어 삭제 여부를 판정할 수 없다.
- IFNOVA의 저장된 세부 설정은 관리자 화면에서 확인한다. 비교 기준은 `en-US`, SHORTS, 40~60초, 1080×1920, 자체 자막 OFF, 영상당 3,000원, TEXT_TO_VIDEO 기본 OFF다. Gemini Puck, FLUX Schnell, Wan I2V Flash는 예정 모델이며 공급자 활성화와 권리 승인에는 별도 사용자 결정이 필요하다.

## 운영 재개

앱 계정과 별도 Flyway 계정을 비밀 저장소에서 실행 프로세스에 주입한다. `AI_STUDIO_DB_URL`과 계정 접속 대상이 모두 동일한 운영 전용 스키마인지 확인한다. 리허설 보고서의 권한 및 트리거 요구사항을 확인하고 최신 검증 백업을 확보한 후 실행한다.

```powershell
Set-Location (Join-Path $env:USERPROFILE 'Desktop/ai-studio/ai-studio-v2-05-company-ops')
$Jar = (Resolve-Path './backend/build/libs/backend-0.1.0-SNAPSHOT.jar').Path
$Config = Join-Path $env:USERPROFILE 'AI-Studio-Operations/application-company-no-dispatch.properties'
$ConfigUri = ([uri]$Config).AbsoluteUri
& java -jar $Jar --spring.profiles.active=prod "--spring.config.additional-location=$ConfigUri" --spring.flyway.enabled=true --spring.flyway.validate-on-migrate=true --ai-studio.production.executor.enabled=false
```

V6 및 V9~V18 적용 직후 성공 이력 16건, 최종 V18, 실패 0건, Flyway 재시작 validate, 기존 행 수와 관리자·참조 무결성을 확인한다. 기동 터미널에서 Ctrl+C로 종료한다. 권한이 검증된 앱 계정으로 다시 기동할 때 Flyway를 끄고 migration 계정 변수를 제거한다.

```powershell
Remove-Item Env:AI_STUDIO_DB_MIGRATION_USER,Env:AI_STUDIO_DB_MIGRATION_PASSWORD -ErrorAction SilentlyContinue
& java -jar $Jar --spring.profiles.active=prod "--spring.config.additional-location=$ConfigUri" --spring.flyway.enabled=false
```

별도 터미널에서 프런트엔드를 실행하고 기존 관리자 계정으로 확인한다. 접속 예정 주소는 백엔드 `http://127.0.0.1:18085`, 프런트엔드 `http://127.0.0.1:5173`이다. 종료는 각 기동 터미널에서 Ctrl+C를 사용한다.

```powershell
Set-Location (Join-Path $env:USERPROFILE 'Desktop/ai-studio/ai-studio-v2-05-company-ops/frontend')
$env:AI_STUDIO_BACKEND_URL = 'http://127.0.0.1:18085'
npm.cmd run dev -- --host 127.0.0.1 --port 5173 --strictPort
```

적용 실패 시 후속 기동과 쓰기를 중단하고 오류 및 Flyway 이력을 보존한다. 최신 백업 해시를 확인한 후 별도 복구 대상에 복원하고 정합성을 검증한다. 실제 DB 전환은 복구 대상 검증 및 사용자 승인 후 진행한다. 운영 스키마 삭제·덮어쓰기와 Flyway repair, baseline, clean은 실행 절차에 포함하지 않는다.
