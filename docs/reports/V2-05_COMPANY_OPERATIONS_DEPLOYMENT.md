# V2-05 회사 PC 운영 적용 기록

2026-12-01 KST. 승인 제품의 운영 DB에 V18을 적용하고 서버를 기동했다. 기존 관리자의 로그인 성공을 사용자가 직접 확인했고 운영 감사 기록에서도 확인했다.

## 운영 적용 및 인수 확인

- 별도 앱 및 Flyway 계정이 모두 JDBC로 운영 전용 스키마에 연결됐다. 적용 직전 기존 백업 해시를 대조하고 같은 백업 폴더에 `ai-studio-v5-immediate-e0cbfa006730407791865bed92867f3b.sql`을 신규 생성했다. 52,048바이트, SHA-256 `5e984bea7a972093ce2ec69cb771ffb34040388a2f5adefbbb13b857704966da`. 덤프 완료 표식과 ACL을 확인했다. 기존 백업과 내용 차이가 있어 별도 파일로 보존했다.
- 16:49 KST에 승인 JAR에 포함된 Flyway와 SQL로 V6·V9~V18 11개를 적용했다. 적용 후 Flyway validate 16/16 성공, 최종 V18, 실패 0건. 총 31개 테이블, 기존 13개 테이블의 적용 전후 확장 체크섬 일치, FK 55개 고아 행 0건. 기존 관리자 1명 보존. MariaDB는 V6의 명명된 기본 키 이름을 무시한다는 경고를 냈고 적용은 성공했다.
- 운영 프런트엔드 `http://127.0.0.1:5173/` HTTP 200, 백엔드 `http://127.0.0.1:18085/actuator/health` UP, 프런트엔드 경유 health도 UP. CSRF HTTP 200, 비인증 세션 조회 HTTP 401, 배포 후 관리자 로그인 성공 감사 1건. 두 서버는 루프백에서 계속 실행 중이다.
- prod 환경 검사기는 Flyway가 꺼져도 migration 변수를 요구한다. 첫 기동은 해당 변수를 제거한 상태에서 이 검사에 걸려 종료했다. 검증 후 운영 런타임은 Flyway OFF로 기동했고 배포 세션에서 주입된 변수는 프로세스 환경에만 있다. 앱 계정에는 현재 스키마 범위 권한이 있으며 권한 조정은 수행하지 않았다.
- 제품 JAR의 `AudioLibrary.load`를 운영 경로에 호출해 `ifnova-audio-2026-12-ops-r2` 음원 155개를 로딩했다. 이 경로는 실제 제작 단계에서 지연 로딩된다.
- IFNOVA는 ACTIVE, 최신 설정 revision 3, `SHORTS` 40~60초다. 저장 언어는 `en`, 기존 전략 텍스트는 있다. `realMedia.contentStrategy`와 자체 자막 플래그는 미설정이다. 이 배포에서 채널 설정은 수정하지 않았다.
- Worker 교환 디렉터리 3개와 prod Worker CLI의 사용법 출력을 확인했다. 제작 요청, Worker 교환, 비용 예약 및 비용 원장은 각각 0건이다. 실제 Worker 작업이나 유료 공급자 호출은 실행하지 않았다.
- 실제·Fake 발송, Fake 전송, 실행기 자동 시작, 실제 미디어 파이프라인, 무인 Worker 및 YouTube 업로드는 비활성이다. 실제 공급자 키를 주입하지 않았다. Gemini의 `maximumChargeVerified=false`와 FLUX·Wan의 최대 청구 검증 상태를 변경하지 않았다. 제품 빌드와 전체 회귀·독립 검수·리허설은 다시 실행하지 않았다.

## 승인 기준 및 사전 확인

- 승인 브랜치 `review/v2-05-paid-policy-final`, 최종 승인 기록 `e53ca9c5fc1f665c9bfd759bcbb699987bde27f5`, 독립 검수 기준 `a5110247065881689c275ed95e84fa7b7802c889`. 두 기준 간 변경은 문서에 한정된다. 검수 기준의 CI `46583455926`은 성공했다.
- 리허설 제품 `cb2837b8d39efe70019d4df2817d8b79f97ac5ec`과 승인 기록 사이 `backend frontend gradle infra/mariadb .env.example`의 Git diff는 비어 있다. migration, Flyway와 DB 연결, 실행기 시작 및 공급자 제어 설정에 같은 리허설 결과를 적용할 수 있다. [운영 준비 가이드](../guides/V2-05_COMPANY_OPERATIONS_PREPARATION.md) · [격리 리허설](V2-05_COMPANY_DB_MIGRATION_REHEARSAL.md)
- 운영 worktree는 기본 저장소와 같은 상위 폴더의 `ai-studio-v2-05-company-ops`, 문서 브랜치는 `docs/v2-05-company-ops`다.
- 대상은 루프백의 MariaDB 3306에 있는 AI Studio 전용 `ai_studio` 스키마다. Flyway V1~V5 성공 5건, 실패 0건이다. 테이블 14개, 관리자 1건, 채널 1건, 채널 설정 3건, 예산 정책 6건, 비용과 예약 각각 0건을 확인했다. MariaDB 서비스와 8080의 기존 Java 프로세스는 계속 실행 중이다.
- 재개 시점에 운영 migration 전용 환경 변수 두 개가 프로세스에 설정되어 있었다. MariaDB 클라이언트로 루프백 3306의 `ai_studio`에 인증했고, 해당 스키마 범위의 `ALL PRIVILEGES`, binlog OFF, V1~V5 성공 5건을 읽기 전용으로 확인했다. 기존 배포 사전 점검 백업의 SHA-256도 기록과 일치했다.
- 승인 SHA의 CI 기준은 사용자 제공 run `46591714558` 성공 7/7이다. 로컬 운영 브랜치 참조는 승인 SHA와 일치했고, 문서 브랜치와 승인 SHA의 차이는 이 배포 기록 파일이었다.
- 재개 후 JDBC 접속 대상이 루프백 3306의 `ai_studio`이며 앱 계정과 migration 계정이 서로 다름을 확인했다. Flyway 계정의 JDBC 연결, 스키마 범위 권한, V1~V5 성공과 실패 0건을 다시 확인했다. 앱 계정은 MariaDB CLI에서 SSPI 자격 증명 없음(1105), JDBC에서 GSSAPI 인증 실패(SQLState 28000, 1045)를 반환했다.
- 사용자명 정정 후 호스트 접미사와 앞뒤 공백이 없는 상태에서 Java 21과 MariaDB JDBC로 재검증했다. 앱 계정은 GSSAPI 오류 없이 접근 거부(SQLState 28000, 1045)를 반환했다. MariaDB CLI에서도 1045를 반환했다. Flyway 계정의 JDBC 연결과 V1~V5 성공 및 실패 0건은 재확인했다.
- 이 두 사전 확인에서는 운영 DB 쓰기, 신규 백업, migration, 기동 및 전체 회귀 테스트를 실행하지 않았다.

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

V6 및 V9~V18 적용 직후 성공 이력 16건, 최종 V18, 실패 0건, Flyway validate, 기존 데이터 및 참조 무결성을 확인한다. 기동 터미널에서 Ctrl+C로 종료한다. 앱 계정으로 다시 기동할 때 Flyway를 끈다. 승인 제품의 prod 환경 검사는 Flyway 비활성 상태에서도 migration 변수를 요구한다.

```powershell
& java -jar $Jar --spring.profiles.active=prod "--spring.config.additional-location=$ConfigUri" --spring.flyway.enabled=false
```

별도 터미널에서 프런트엔드를 실행하고 기존 관리자 계정으로 확인한다. 접속 예정 주소는 백엔드 `http://127.0.0.1:18085`, 프런트엔드 `http://127.0.0.1:5173`이다. 종료는 각 기동 터미널에서 Ctrl+C를 사용한다.

```powershell
Set-Location (Join-Path $env:USERPROFILE 'Desktop/ai-studio/ai-studio-v2-05-company-ops/frontend')
$env:AI_STUDIO_BACKEND_URL = 'http://127.0.0.1:18085'
npm.cmd run dev -- --host 127.0.0.1 --port 5173 --strictPort
```

적용 실패 시 후속 기동과 쓰기를 중단하고 오류 및 Flyway 이력을 보존한다. 최신 백업 해시를 확인한 후 별도 복구 대상에 복원하고 정합성을 검증한다. 실제 DB 전환은 복구 대상 검증 및 사용자 승인 후 진행한다. 운영 스키마 삭제·덮어쓰기와 Flyway repair, baseline, clean은 실행 절차에 포함하지 않는다.
