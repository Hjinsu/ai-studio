# 로컬 테스트 가이드 (Docker 없는 Windows PC 포함)
작성 2026-11-25 · 근거: ADR-011, ADR-024, AGENTS.md(작업 DB·업무 DB 변경 금지)

## 1. 원칙
- 통합 테스트는 **격리된 테스트 전용 DB**만 사용한다. 기본은 Testcontainers(Docker, CI Linux job).
- Docker가 없으면 **작업용 MariaDB(3306)와 별개의 임시 MariaDB 인스턴스**(예: 127.0.0.1:3307, 임시 데이터 폴더)를 띄워 `AI_STUDIO_IT_DB_*`로 지정한다. 테스트가 `ai_studio_test_*` DB와 테스트 계정을 직접 만든다.
- 3306 작업 DB(`ai_studio`)와 다른 업무용 DB를 테스트 대상으로 지정하지 않는다. 임시 인스턴스 비밀번호는 임시값으로 하고 저장소에 기록하지 않는다.
- 이미 적용된 Flyway migration은 수정하지 않는다(새 V 파일 추가).

## 2. 임시 MariaDB 실행 (Windows, MariaDB 11.8 설치 기준)
경로는 예시다. `<TMP>`는 저장소 밖 임시 폴더, `<PW>`는 임시 비밀번호.
```bash
BIN="/c/Program Files/MariaDB 11.8/bin"
mkdir -p <TMP>
"$BIN/mariadb-install-db.exe" --datadir=<TMP>/itdb --port=3307 --password=<PW>
"$BIN/mariadbd.exe" --defaults-file=<TMP>/itdb/my.ini --bind-address=127.0.0.1 \
  --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci \
  --default-time-zone=+00:00 --max-connections=300 --console      # 백그라운드로 실행
"$BIN/mariadb.exe" -h 127.0.0.1 -P 3307 -u root -p<PW> -e "SELECT VERSION(), @@collation_server, @@time_zone"
```
서버 옵션(문자셋·collation·UTC·연결 수)은 CI 컨테이너(`TestDatabases`)와 같다.

## 3. 테스트 실행
```bash
# 단위(DB 불필요)
./gradlew.bat :backend:test
# 통합(임시 인스턴스 지정)
AI_STUDIO_IT_DB_HOST=127.0.0.1 AI_STUDIO_IT_DB_PORT=3307 AI_STUDIO_IT_DB_USER=root AI_STUDIO_IT_DB_PASSWORD=<PW> \
  ./gradlew.bat :backend:integrationTest
```
- `integrationTest`는 `bootJar`를 먼저 만든다(AdminCliJarIT가 실제 jar로 관리자 CLI를 실행).
- 결과 XML: `backend/build/test-results/{test,integrationTest}/`. 명세(`docs/api/openapi.yaml`)·운영 권한 템플릿(`infra/mariadb/prod-app-grants.sql`)은 Gradle 테스트 입력으로 선언되어 바뀌면 다시 실행된다.
- 프론트(대문자 드라이브 경로에서 실행): PowerShell `Set-Location 'C:\...\ai-studio\frontend'; npm run lint; npm run typecheck; npm test; npm run build`.
  소문자 드라이브(`c:\...`)를 작업 경로로 vitest를 실행하면 vitest 모듈이 두 번 로드되어 "failed to find the current suite"로 모든 파일이 실패한다(환경 문제, 코드와 무관).
- 한글 등 비ASCII 경로(예: `OneDrive\바탕 화면`): Java 런처는 `java @인자파일`을 UTF-8이 아니라 OS 기본 인코딩(`native.encoding`, 한국어 Windows는 MS949)으로 읽는다. 로컬 Worker와 그 테스트는 클래스패스 인자 파일을 이 인코딩으로 쓴다(`JavaArgumentFile`, 2026-12-03 수정 전에는 UTF-8이라 한글 경로에서 Worker 자식 프로세스가 시작되지 않았다). 기본 인코딩으로 표현할 수 없는 경로(예: 영어 Windows의 cp1252에서 한글 폴더)는 깨진 경로로 실행하지 않고 오류로 거부한다. 이 경우 영문 경로의 worktree에서 실행한다. 확인: `java -XshowSettings:properties -version`의 `native.encoding`.
- OpenAPI 계약·생성 타입: `cd frontend/tools/openapi-typescript && npm ci && npm run lint:openapi && npm run check`. 명세 변경 후에는 `npm run generate`로 `frontend/src/api/generated/schema.d.ts`를 재생성해 커밋한다(직접 수정 금지).

## 4. 백엔드+프론트 연동 확인(선택)
작업 DB에 migration을 적용하지 않으려면 임시 인스턴스에 `ai_studio` DB를 만들고 환경변수로 `.env` 값을 덮어쓴다(OS 환경변수가 `.env`보다 우선).
```bash
"$BIN/mariadb.exe" -h 127.0.0.1 -P 3307 -u root -p<PW> -e "CREATE DATABASE ai_studio CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"
AI_STUDIO_DB_URL=jdbc:mariadb://127.0.0.1:3307/ai_studio AI_STUDIO_DB_USER=root AI_STUDIO_DB_PASSWORD=<PW> ./gradlew.bat :backend:bootRun
cd frontend && npx vite --host 127.0.0.1 --port 5173      # 프록시 → 127.0.0.1:8080
```
관리자는 대화형 터미널(cmd/PowerShell)에서 `java -jar backend/build/libs/<jar> admin create --login <id>`(또는 `--login=<id>`, 콘솔 숨김 입력, ADR-031)로 만든다. 콘솔이 없는 실행(IDE 출력 창, 파이프)은 거부된다(종료 코드 2).

## 5. 종료·정리
```bash
"$BIN/mariadb-admin.exe" -h 127.0.0.1 -P 3307 -u root -p<PW> shutdown   # 정상 종료
rm -rf <TMP>/itdb                                                         # 필요 시 데이터 삭제
```
bootRun·vite 프로세스도 종료하고 8080·5173 포트가 비었는지 확인한다(`Get-NetTCPConnection -State Listen -LocalPort 8080,5173`).

## V2-05B 실제 앱 화면 시험 (v2-media-3, 가짜 공급자)

- V2-04와 같은 격리 DB(`ai_studio`), 전용 scratch 볼륨의 하위 폴더, FFmpeg·글꼴 해시 설정을 쓴다. 추가 설정(모두 기본 OFF 또는 빈 값):
  - `ai-studio.production.executor.enabled=true`, `ai-studio.production.planning-enabled=true`, `ai-studio.production.media.enabled=true`
  - `ai-studio.production.media.attempt-pipeline-enabled=true`, `ai-studio.production.media.attempt-fake-suppliers=true`
  - `ai-studio.production.media.character-reference-root=<캐릭터 폴더>`([등록 방법](CHARACTER_LIBRARY_GUIDE.md))
  - `ai-studio.production.worker.exchange-root`, `ai-studio.production.research.verified-documents-root`
- 조사 문서와 Worker 답안은 `E2eWorkerAuthorTool`이 쓴다(`AI_STUDIO_E2E_MODE=docs|answer`). `AI_STUDIO_E2E_VERDICT=UNCERTAIN`이면 대본이 사용자 확인을 기다린다.
- 화면 전체 흐름: `frontend`에서 `node e2e/live-attempt.mjs`(환경변수는 파일 머리말).

## V2-05C 로컬 Worker 자동 진행 (fake)

사람이 단계마다 `worker run`을 실행하거나 답안 도구를 돌리지 않는다. 제작 시작 뒤 DISCOVER부터 MP4까지 자동으로 진행된다. 자세한 동작과 상태는 [로컬 Worker 가이드](LOCAL_WORKER_GUIDE.md)를 본다.

- 위 V2-05B 설정에 두 줄을 더한다: `ai-studio.local-worker.enabled=true`, `ai-studio.local-worker.mode=FAKE`. 앱 실행기의 자동 시작(`ai-studio.production.executor.auto-start`, 기본 true)을 켜 둔다.
- 조사 문서는 지금처럼 `AI_STUDIO_E2E_MODE=docs`로 한 번 만든다. `answer` 모드는 필요 없다.
- 화면의 제작 시작에서 `v2-media-3`을 고르고 시작한다. 요청 상세에서 단계가 차례로 성공하는지 본다.
- 자동 시험: `AI_STUDIO_TEST_FFMPEG_DIR`를 주고 `./gradlew :backend:integrationTest --tests '*LocalWorkerE2eIT' --tests '*LocalWorkerFailureIT'`.

## V2-04 실제 앱 검증

- 위 절차로 loopback 격리 MariaDB에 `ai_studio`를 만들고 V13까지 적용한다. 업무 앱과 겹치지 않는 앱·Vite 포트를 선택한다. 실제 앱용 jar와 FFmpeg·ffprobe·글꼴·카탈로그의 실행 인수는 [제품 보고서 §6](../reports/V2-04_PRODUCT_REPORT.md)를 따른다. 기존 Workspace와 분리된 최대 32 GiB 전용 scratch 볼륨에서 검증용 하위 디렉터리를 사용한다.
- 관리자 CLI는 대화형 숨김 입력 환경에서 실행한다. 비대화형 인수에서 CLI가 종료 코드 2를 반환하면 격리 DB에만 앱과 같은 BCrypt(12) 해시로 테스트 관리자 행을 만들어 실제 로그인 경로를 검증할 수 있다. 임시 비밀번호 파일과 산출물은 Git 밖에 둔다.
- `AI_STUDIO_BACKEND_URL`로 Vite의 백엔드를 지정한다. `frontend`에서 `LIVE_URL`, `LIVE_PASSWORD_FILE`, `LIVE_OUT`을 지정해 `node e2e/live-media.mjs`를 실행한다. 두 소재 전체 실행 두 번과 `LIVE_TOPICS=neutron-star` 실행 한 번으로 다섯 편을 확인한다. 결과 디렉터리는 배치마다 고유하게 둔다. 소재 선택 뒤 11개 단계, 브라우저 재생·seek·다운로드 SHA, QC와 scratch 잔존을 확인한다. 검증 사이에는 앱이 정상 정리하도록 둔다.
