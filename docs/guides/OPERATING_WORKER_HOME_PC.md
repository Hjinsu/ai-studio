# 최초 실제 IFNOVA 제작 및 운영 Worker 가이드

MYBOX 제품 전달은 `ai-studio.mybox.enabled` 기본 OFF이며 V27 적용과 전용 앱 계정 권한 반영이 필요하다. `token-file`은 보호된 PAT 파일, `root-id`는 실계정 시험에서 확인한 `AI-Studio` 폴더 ID, `enrolled-after`는 전송 적용 시점의 ISO-8601 UTC 시간이다. 활성화 전 기존 요청이 대상에서 제외되는지 확인한다. 합성 파일 검증 기록의 ID 및 계정 정보는 Git에 넣지 않는다.

제작 화면의 MYBOX 전달 상태를 확인한다. PAT 만료에는 로컬 토큰을 교체하면 다음 조회에서 인증을 재확인한다. 결과 불명 전송은 중복 업로드를 막기 위해 동일 경로의 파일 ID·크기·다운로드 해시만 대조한다. 영상 원본은 보존한다. 이 기능은 YouTube로 게시하지 않는다.

`application-source.properties`의 Windows 경로는 `C:/AI-Studio/...`처럼 슬래시로 적는다. Java Properties는 홑 역슬래시를 이스케이프 문자로 해석한다. 보호 FFmpeg 오류를 재현할 때는 실행 파일 직접 호출에 더해 Spring이 실제 설정 파일을 읽은 상태에서 보호 미디어 실행기의 준비 상태를 확인한다.

Windows 설치 스크립트 수정본은 `tools/windows`에서 관리한다. 기존 설치에서는 해당 스크립트만 `C:/AI-Studio/scripts`에 반영한다. `enter-provider-keys.ps1`은 미등록 키의 숨김 입력과 비과금 조회를 진행한다. `configure-home-admin.ps1`은 설치의 관리자 암호를 숨김 입력으로 받아 시스템 일간·월간 정책을 적용하고 지출 OFF를 확인한다. 스크립트는 secrets 디렉터리의 소유자나 감사 설정을 수정하지 않는다.

Worker를 등록하기 전 두 PC 모두 `config/secrets/application-source.properties`에 `ai-studio.production.media.enabled=true`와 FFmpeg, ffprobe, 글꼴 각각의 절대 경로 및 SHA-256을 설정한다. 글꼴 속성은 `ai-studio.production.media.font-path`, `font-sha256`, `font-family`다. 기존 승인 글꼴은 Noto Sans KR Bold OTF 및 SIL OFL 라이선스이며 해시는 [V2-04 검증 기록](../reports/V2-04_PRODUCT_REPORT.md)에 있다. 등록과 표준 기동 모두 같은 설정 파일 및 `config/installation.json`의 scratch 경로를 사용한다. 보호 실행기는 전용 볼륨과 Windows Job Object에서 도구 기능, 자막 렌더링, H.264 인코딩·디코딩을 검증한다. 이 단계에서 Worker 자동 실행, REAL 발송, 제작 자동 시작 및 지출은 OFF로 둔다.

## 집 PC 최초 제작 준비 · 2026-12-08

`C:\AI-Studio\app`은 `e89b863`(PR #25)의 로컬 브랜치 `ops/home-first-real-20261208`이다. DB 3320은 V28이다(적용 전 백업 `backup\db-20261208-224221-bb7e726b`). 3306은 쓰지 않는다. 아래 설치 폴더 스크립트는 Git 밖에 있다.

| 스크립트 | 용도 |
|---|---|
| `scripts\start-production.ps1` | `start.ps1`에서 Worker·실행기·발송을 강제로 끄는 인자만 뺐다. 시작 전에 API 키 계열 환경변수(`ANTHROPIC_`·`OPENAI_`·`CODEX_API` 등)를 지운다. 실제 실행 여부는 설정과 서버 게이트가 정한다. |
| `scripts\register-readiness.ps1` | 사용자가 항목마다 y로 답할 때만 마이그레이션 계정으로 쓴다. 인자 없이 실행하면 CLAUDE `subscription_check` 1건(7일)을 등록한다. `-Readiness`는 `config\readiness-evidence.md`의 SHA-256을 등록한다. 고정 CLI SHA가 실제 파일과 다르면 중단한다. |

설정(백업 `application-source.properties.pre-home-l1-20261208`):
- 추가한 값: `executor.enabled=true`, `local-worker.enabled=true`, `mode=REAL`, `readiness-evidence-path`, `daily-request-limit=2`(오늘 한정, 첫 제작 후 1로 복구).
- `real-cli-approved`는 사용자가 직접 추가한다.
- `real-dispatch-enabled`, SKU, Claude Vision은 설정하지 않았다. 회사 Vision 증거는 Claude Code 2.1.337 기준이고 집 PC는 2.1.332이므로 재사용하지 않는다.

## 집 PC 설치 및 MYBOX · 2026-12-07

표준 앱은 `C:/AI-Studio/app`, 운영 설정은 `config`, 승인 자산은 `assets`, 결과는 `data`에 둔다. `scripts/start.ps1`은 MariaDB 3320, 백엔드 18090, 화면 5180을 loopback에서 시작한다. 집 PC DB는 V26이고 원본 3306과 분리돼 있다. 논리 백업은 `backup/home-db-v18`, Git 미러와 worktree 백업은 `backup/home-git`에 있다. Foley 청취 자료는 `data/output/foley-review-20261207/listen-ko.html`에서 열 수 있다. 15개 후보의 행동·재질·표면, 48kHz 임팩트 샘플과 확인자를 기록한 뒤 승인 스키마에 옮긴다.

MYBOX 웹에서 **설정 → 계정 및 개인 액세스 토큰 관리 → 토큰 생성**으로 발급한다. 토큰 유효기간은 30·60·90·180일이다. 운영 토큰 보관 위치는 보호된 `C:/AI-Studio/config/secrets/mybox.key`를 사용한다. API는 계정 소유 일반 폴더를 지원하며 공유받은 폴더와 암호 폴더는 지원 범위에서 제외된다. [공식 시작 안내](https://developers.mybox.naver.com/getting-started)

설치의 `scripts/set-mybox-token.ps1`을 실행하면 PAT를 숨김 입력으로 받아 저장한다. 이 스크립트는 기존 토큰이 있는 경우 중단한다. 파일을 쓰는 동안 네트워크 요청은 하지 않는다.

Foley 등록은 `tools/build-source-foley.py`로 카탈로그·보관된 원본 메타데이터·기존 FFmpeg 측정 TSV·공식 원본 ZIP을 대조한다. 승인된 음원의 `sound-features-1.json`과 해당 해시의 `foley-source-evidence-1.json`을 음원 루트에 함께 배치한다. 제공자 근거는 기존 사람 확인 필드인 `checkedBy`에 기록하지 않는다.

이 설치는 합성 시험 MP4와 SHA-256을 `data/output/mybox-smoke`에 준비했다. 승인된 계정 및 폴더에서 공식 API로 업로드하고, 원격 ID 및 크기 확인 뒤 공식 다운로드로 SHA-256을 대조하는 것이 시험 범위다. 제품의 자동 전달은 아직 구현되지 않았다. [파일 업로드](https://developers.mybox.naver.com/docs/files_upload) · [파일 다운로드](https://developers.mybox.naver.com/docs/files_download)

## 현재 Windows 표준 설치 · 2026-12-07

회사 시험과 집 운영의 공통 루트는 `C:/AI-Studio`다. 회사는 3320(MariaDB, ai_studio), 18090(백엔드), 5180(화면) loopback에서 동작한다. 아래에 남은 옛 경로 및 NOVA 1.1 안내는 인수 이력이다. 현재 제작 자산은 NOVA 1.0이다. Linux 이전은 취소됐다.

설치 ZIP을 풀고 그 폴더에서 아래 명령을 실행한다. ZIP의 `REVISION`에 기록된 GitHub 커밋을 내려받고, 승인 리소스의 해시를 확인한 뒤 해당 PC의 MariaDB 논리 백업을 복원하고 백엔드와 화면을 시작한다. CLI는 실행하지 않는다.

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\install.ps1 -SourceEnvironment $source -DatabaseBackup $backup -ScratchRoot $scratch
```

`$source`는 해당 PC에 있는 기존 환경 루트, `$backup`은 그 PC에서 `backup.ps1`로 만든 논리 백업 폴더, `$scratch`는 보호 실행 계약을 만족하는 전용 소형 볼륨의 디렉터리다. 원본이 별도 포트에서 실행 중이면 `-DatabaseBackup` 대신 `-SourceDatabasePort`를 지정하면 된다. 표준 3320·18090·5180을 다른 프로세스가 사용하면 설치는 중단한다. 기존 설치의 전용 관리 절차로 포트를 확보한다.

공통 파일은 스크립트, 승인 NOVA 1.0 PNG 6개, CC0 음원 155개, 음원 카탈로그·권리 증거, 해시 manifest다. 자산은 `assets/characters/nova/1.0/`, `assets/audio/`에 있다. 해시는 [캐릭터 manifest](nova-1.0-references.json) 및 [음원 manifest](../../tools/windows/ifnova-audio.sha256)를 참조한다. 키, DB 및 백업, DPAPI, 등록·승인 정보와 설치 ID는 각 PC의 로컬 자료다. JDK 21, Node 24, MariaDB 11.8, FFmpeg/ffprobe 9.1과 Git을 사용한다. 이후 `start.ps1`로 시작하며 화면은 http://127.0.0.1:5180 이다.

회사 전용 시험 DB에서 관리자 로그인, IFNOVA 전략 2(en-US 쇼츠, 자막 끔), 콘텐츠 한 편당 3,000원 활성 정책을 확인했다. [V2-05 청구 대조](../reports/V2-05_BILLING_RECONCILIATION.md)의 보수적 예약 기준 1,851.3원/USD를 등록했다. 발효 후 72시간에 만료하므로 실제 발송 전에 갱신한다. 시스템 전체 일간·월간 예산 및 지출 제어는 생산 승인 전에 확인한다. 실제 계정의 Allowed models, 요율·청구 증거, Foley 특징 및 청취, Drive, 실제 Vision·구독 및 추가 과금 조건, Worker PC 등록·기동 확인, L1/L2 승인도 확인한다. 표준 시작은 Worker 및 REAL을 비활성으로 유지한다.

집 Windows PC는 상시 운영 후보이고, 회사 Windows PC는 개발 및 승인된 일회성 실제 제작 시험 후보이다. 회사 PC의 시험과 집 PC 운영에는 별도 Windows 계정·설치 UUID·MariaDB·비밀 설정·교환 폴더·scratch·결과물 경로를 사용한다. 집 PC의 등록 파일과 운영 DB를 회사 시험에 복제하지 않는다. 회사 PC의 실제 시험도 아래 실행 승인과 청구·품질 근거가 준비된 후 수행한다.

## 시작 전 환경 준비

1. 병합 승인 후 `git fetch origin`으로 승인 제품 브랜치 `origin/feat/v2-05c-local-worker`의 SHA를 확인한다. 승인 SHA를 별도 작업 트리에 체크아웃한다. 개발 및 무과금 회귀에는 [로컬 테스트 가이드](LOCAL_TEST_GUIDE.md)를 적용한다.
2. Java 21, Node 24 LTS, FFmpeg·ffprobe와 MariaDB 11.8을 확인한다. `java -version`, `node --version`, `ffmpeg -version`, `ffprobe -version`을 확인하고 Gradle에서 받은 JDK는 해당 프로세스에 지정한다. `AI_STUDIO_DB_URL`, `AI_STUDIO_DB_USER`, `AI_STUDIO_DB_PASSWORD`는 대상 설치 전용 DB로 설정하고 운영 migration 및 앱 계정을 구분한다. 승인 전에는 시험용 MariaDB에만 migration을 적용한다.
3. 프로젝트 루트에서 `gradlew.bat :backend:bootRun`을 실행하고 `/actuator/health`를 확인한다. 별도 터미널의 `frontend`에서 `npm.cmd ci`와 `npm.cmd run dev`를 실행한다. 운영 배포·계정·권한은 [로컬 실행 가이드](LOCAL_RUN_GUIDE.md)와 아래 등록 절차를 함께 따른다.
4. `claude.cmd --version`, `codex.cmd --version` 및 실행 파일의 승인된 경로·해시를 확인한다. 실행 Windows 계정에서 `claude.cmd auth status`, `codex.cmd login status`로 구독 로그인 방식과 상태를 확인한다. 로그인 상태만으로 구독 자동화 허용, 사용량 한도 또는 추가 과금 차단을 승인하지 않는다. 시험 계정의 실제 키와 토큰은 이 문서나 Git에 넣지 않는다.
5. NOVA 1.1 승인 원본 6개와 `references.json`을 별도 캐릭터 루트에 등록하고 파일별 SHA와 버전을 확인한다. CC0 라이브러리 `ifnova-audio-2026-12-ops-r2` 155개는 별도 음원 루트에 등록하고 사용 파일의 권리·해시·청취 및 실제 Foley 후보에 필요한 `sound-features-1.json`을 확인한다. [캐릭터 등록](CHARACTER_LIBRARY_GUIDE.md) · [음원 등록](AUDIO_LIBRARY_GUIDE.md)
6. Gemini TTS와 fal의 Nano Banana·Wan에는 백엔드 프로세스 전용 `GEMINI_API_KEY`, `FAL_KEY`를 사용한다. 기본 이름은 `ai-studio.production.media.providers.{gemini-key-env,fal-key-env}`에서 지정할 수 있다. fal Billing Events 조회용 `FAL_BILLING_KEY`의 권한은 별도로 확인한다. `ai-studio.production.media.providers.skus`에 승인된 endpoint, 모델, 단가·통화·과금 단위와 유효기간을 등록하기 전 공식 문서와 계정을 대조한다. 환율과 실패·재시도 비용을 포함해 요청별 최대치를 예약하고, 실제 발송 전에 TTS 상한 근거 및 Billing Events의 요청 ID 귀속을 확인한다. [공급자와 청구 준비](../v2/V2-05_PAID_OPERATION_READINESS_PLAN.md)
7. Drive for Desktop의 별도 폴더와 대상 계정·공유 권한을 확인한다. 현재 앱에서 최종 파일을 내려받고, 승인된 파일만 `AI-Studio/{channelId}/{yyyy-MM}/{contentId}/`에 수동 전달한다. 동일 콘텐츠의 새 revision은 별도 하위 폴더를 사용한다. 로컬 복사와 실제 Drive 동기화 완료를 별도로 확인한다. 제품의 자동 Drive 전달 및 OAuth는 최초 MP4 생성의 선행 조건이 아니다. [전달 설계](../v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md)

2026-12-07 공개 요율 확인값은 `gemini-3.8-flash-tts` 백만 토큰당 입력 $0.50·출력 $9.00(12월 31일까지), `fal-ai/nano-banana-2/edit` 기본 장당 $0.08, `wan/v2.6/image-to-video/flash` 720p 초당 $0.05다. 예약 산정에는 계정·유효기간·환율·실제 청구 증거를 별도로 확인하고 Wan의 무음 할인은 승인된 최대 예약 산정에 반영하지 않는다. [Gemini 요율](https://ai.google.dev/gemini-api/docs/pricing#gemini-3.8-flash-tts) · [Nano Banana 요율](https://fal.ai/models/fal-ai/nano-banana-2/edit) · [Wan 요율](https://fal.ai/models/wan/v2.6/image-to-video/flash)

## 첫 실제 제작의 현재 차단 항목

| 연결 | 현재 상태 |
| --- | --- |
| Claude 작성·Codex 검수, Script/Scenes 동결, Claude EditPlan·Codex 검수 | 기존 Worker 경로와 REAL 권한 경계가 있다. 실제 구독 조건·격리·해당 설치 실행 증거가 필요하다. |
| Nano Banana·Wan·Gemini TTS, 음성 타임라인 | `v2-media-3` REAL 경로가 기존 어댑터를 사용한다. 승인된 Vision 모델과 운영 승인 근거가 없으면 신규 작업을 `MEDIA_VISION_UNAPPROVED`로 보류한다. REAL 공급자와 유료 발송은 기본 OFF다. |
| 이미지·영상 Vision 및 최종 시각 QC | L2의 모델 고정 Codex 교환을 구현했다. 이미지/샘플을 SHA에 묶고 승인된 검수 항목만 채택한다. 실제 운영 계정의 모델 입력, 구독 조건·추가 과금과 기존 Worker 검증 공백은 확인 대기다. |
| 로컬 음원·FFmpeg·전달 | 신규 클립 무음 파생본은 스트림 복사로 만든다. 최종 그래프가 해상도·CFR·편집과 로컬 영상 손실 인코딩을 한 번 수행한다. 기존 파일은 동결된 해시로 재사용한다. 운영 음원 특징·권리 및 수동 Drive 전달은 확인 대상이다. |

회사 PC의 실제 제작 시험 준비 파일과 설정은 다음과 같다. V26은 승인된 격리 시험 설치에 먼저 적용하고 `infra/mariadb/prod-app-grants.sql`의 Vision 테이블 권한을 사용한다.

| 준비물 | 설치 위치 및 확인 |
| --- | --- |
| NOVA 1.1 원본 6개 | `%USERPROFILE%\AI-Studio-Assets\characters\nova\1.1\`. 원본 이름과 무관하게 [승인 manifest](nova-1.1-references.json)의 SHA가 일치해야 한다. |
| NOVA 1.1 등록본 | `%USERPROFILE%\AI-Studio-UI-Test\characters\nova\1.1\`에 `reference.jpg`, `front.png`, `front_three_quarter.png`, `side.png`, `back_three_quarter.png`, `back.png`. 캐릭터 루트 바로 아래에 승인 manifest를 `references.json`으로 둔다. |
| 음원 특징 자료 | `%USERPROFILE%\AI-Studio-Assets\audio-2026-12-ifnova-r2\sound-features-1.json`. 기존 `library.json`과 CC0 파일을 보존하고 청취·확인된 자료를 사용한다. |
| 시험 DB·설정·키 | 별도 MariaDB의 DB·전용 계정과 회사 시험 설치의 보호된 로컬 설정을 제공한다. `AI_STUDIO_DB_URL`, `AI_STUDIO_DB_USER`, `AI_STUDIO_DB_PASSWORD`, `GEMINI_API_KEY`, `FAL_KEY`, `FAL_BILLING_KEY`를 백엔드 프로세스에서만 제공한다. 운영 DB·DPAPI·비밀을 복사하지 않는다. |
| Google Drive | 시험용 대상 계정·공유 권한·동기화 폴더 경로를 확인한다. 초기 사용은 승인된 최종 파일의 수동 전달이다. |

### 회사 PC 실제 제작 시험 설치 (2026-12-07 준비, 제품 `3a4cc62`)

| 항목 | 위치·상태 |
| --- | --- |
| 작업 트리 | `C:\Users\PC-94\Desktop\ai-studio\ai-studio-v2-05c-real-test` (`3a4cc62` detached). JAR는 `backend\build\libs\backend-0.1.0-SNAPSHOT.jar` |
| 시험 MariaDB | `127.0.0.1:3320`, 데이터 `%USERPROFILE%\AI-Studio-RealTest\mariadb`. DB `ai_studio`, 계정 `ai_studio_migrate`(DDL)·`ai_studio_app`(권한 템플릿). V1~V26 적용, 실행 정책 OFF. 작업 DB(3306)·운영 DB와 분리 |
| 설정·시작 | `%USERPROFILE%\AI-Studio-RealTest\application-realtest.properties`(비밀 없음), `start-backend.ps1`. 비밀은 `secrets\`(사용자 전용 ACL)의 `db-*.pw`, `gemini.key`, `fal.key`, `fal-billing.key`에서 백엔드 프로세스에만 넘긴다. `ANTHROPIC_`·`OPENAI_`·`CODEX_API` 등 금지 접두사 환경변수는 시작 시 제거한다 |
| 교환·저장 | `%USERPROFILE%\AI-Studio-RealTest\{exchange,storage,research-verified}`. scratch는 전용 볼륨 `S:\s
ealtest-v205c`(32 GiB 이하 전용 볼륨이어야 보호 FFmpeg 실행기가 준비된다) |
| 사용자 입력 도구 | `set-provider-key.ps1 <gemini, fal, fal-billing 중 하나>`(키를 화면에 표시하지 않고 `secrets\*.key`에 저장). `register-readiness.ps1`: 관리 연결로 `subscription_check`를 등록한다. 사용자가 항목마다 y로 확인한 경우에만 쓴다. `-Readiness`는 준비 근거 문서 해시를 등록한다. `readiness-evidence.md`는 준비 근거 초안이며, 약관상 자동 실행 허용은 "미확인"으로 적는다 |
| 캐릭터 | 회사 PC에는 NOVA 1.0만 있다(6개 SHA가 `nova-1.0-references.json`과 일치, 328×690 PNG 5장과 1678×937 통합 시트). 1.1은 226×433 저해상도에 회색 배경이다. 사용자가 1.0 사용을 확인하면 `docs/guides/nova-1.0-references.json`을 `%USERPROFILE%\AI-Studio-UI-Test\characters\references.json`으로 복사한다. 그러면 신규 요청이 1.0을 고정한다. 파일명·버전은 바꾸지 않는다 |
| 음원 특징 | `sound-features-1.json`은 어느 worktree·데이터 폴더에도 없고 승인된 자동 생성 도구도 없다(사람이 청취·확인해 `checkedBy`를 기록하는 설계). 파일이 없으면 행동 효과음 없이 배경음만으로 렌더한다. 제작 차단 사유는 아니다 |
| Google Drive | 회사 PC에 Drive for Desktop이 설치돼 있지 않다. 설치·로그인하거나, 승인된 최종 MP4를 브라우저로 `AI-Studio/{channelId}/{yyyy-MM}/{contentId}/`에 수동 업로드한다 |
| 주소 | 백엔드 `http://127.0.0.1:18090`, 화면 `http://127.0.0.1:5180`(Vite, `AI_STUDIO_BACKEND_URL=http://127.0.0.1:18090`) |
| 닫힌 지출 경로 | SKU 4개 `enabled=false`, `billing-reconciled`·권리 미기재, `real-dispatch-enabled=false`, `vision-model` 비어 있음(신규 미디어 작업은 `MEDIA_VISION_UNAPPROVED` 보류), 설치 등록·기동 확인·`subscription_check`·`readiness_sha256` 없음 |

시작: MariaDB `"C:\Program Files\MariaDB 11.8\bin\mariadbd.exe" --defaults-file=%USERPROFILE%\AI-Studio-RealTest\mariadb\my.ini --bind-address=127.0.0.1 --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci --default-time-zone=+00:00 --max-connections=300 --console` → 백엔드 `powershell -File %USERPROFILE%\AI-Studio-RealTest\start-backend.ps1` → 화면 `frontend`에서 `$env:AI_STUDIO_BACKEND_URL='http://127.0.0.1:18090'; npm.cmd run dev -- --host 127.0.0.1 --port 5180 --strictPort`. 관리자 생성과 PC 등록은 같은 스크립트에 인자를 붙인다(`start-backend.ps1 admin create --login admin`, `start-backend.ps1 admin register-worker-pc --login admin`, 콘솔 대화형).

현재 코드가 조립하는 원문과 출력 형식은 [IMPL11 프롬프트 보고서](../reports/V2-05C_IMPL11_PROMPTS.md)에 있다.

### 실제 Vision 입력 준비

- Codex CLI 0.172.0의 비대화형 `exec --image <FILE>...`는 이미지 한 장 또는 여러 장을 받는다. Claude Code의 이미지 파일 참조 안내는 일반 세션 기능이며, 현재 보호된 `claude -p` 실행 경로에 이미지 여러 장이 실제로 전달되는지는 시험이 필요하다. 두 CLI의 직접 동영상 첨부를 지원하는 공식 계약은 이번 확인 범위에서 찾지 못했다. [Codex CLI 해당 버전](https://github.com/openai/codex/blob/rust-v0.172.0/codex-rs/exec/src/cli.rs) · [Claude Code CLI](https://code.claude.com/docs/en/cli-reference) · [Claude Code 파일 참조](https://code.claude.com/docs/en/common-workflows)
- 운영 경로는 로컬 FFmpeg에서 30fps 기준으로 프레임을 샘플링하고 각 시각·SHA를 교환에 붙인다. `prepare-vision-frames.ps1`은 운영 실행과 별개인 로컬 입력 확인 도구다.
- 검증을 끝낸 뒤 `ai-studio.local-worker.vision-model`에 운영 계정에서 확인한 Codex 모델을 지정한다. 해당 모델과 L2의 Vision 범위를 준비 근거와 실행 정책 SHA에 묶어 승인한다. L1은 기존 지정 단계 검증용이며 Vision 신규 승인 범위는 L2다. 실제 운영 전까지 REAL 모드·유료 발송 설정을 활성화하지 않는다.
- 판정은 승인 입력과 이미지 해시가 같은 경우에만 채택한다. 연속 움직임, 깜빡임, 립싱크, 내레이션·효과음의 타이밍과 청취 품질은 정지 샘플만으로 통과 처리하지 않는다. 기술 QC는 기존 FFmpeg/ffprobe를 사용하고 근거가 부족한 의미 판정은 사람 확인으로 넘긴다.

## 해당 설치의 등록 승인 뒤 등록

1. 승인된 대상 설치의 MariaDB에 승인 migration과 권한 템플릿을 적용한다. 별도 관리 연결의 `app_installation`에 제품이 요구하는 `PRODUCTION` 유형과 해당 설치 전용 UUID를 준비한다. 같은 UUID를 로컬 `ai-studio.installation-id`에 둔다. 회사 시험 설치의 이 유형은 제품의 REAL 등록 계약에 필요한 값이며 실제 운영 DB와 분리한다.
2. 대상 PC에서 Claude, Codex, Node, Java 21, FFmpeg 및 ffprobe를 준비하고 확인한 경로와 해시를 설정한다. 교환 폴더, scratch, 캐릭터 및 음원 경로도 해당 설치에 지정한다. 유지관리 연결의 권한과 프로세스·자산 검사 기준은 [로컬 Worker 가이드](LOCAL_WORKER_GUIDE.md)를 따른다.
3. Worker와 유료 발송을 비활성으로 둔 상태에서, 대상 Windows 계정으로 `admin register-worker-pc --login <관리자>`를 실행한다. 대화형 숨은 입력으로 비밀번호를 확인하고 해당 계정에 새 Windows DPAPI 활성화 파일을 만든다. 인증 정보, DPAPI 파일, API 키 및 DB 데이터는 로컬에 보관한다.
4. 백엔드를 시작하고 **시스템 → 운영 Worker**에서 환경 확인 결과를 보고 이번 기동을 확인한다. 재시작할 때마다 새 확인이 필요하다. `admin revoke-worker-pc`는 해당 등록과 기동 확인을 무효화한다.

등록과 철회는 일반 백엔드와 분리한 해당 설치의 유지관리 연결에서 수행한다. 등록은 `operating_pc_registration`의 INSERT, 철회는 `revoked_at` UPDATE와 설치의 `boot_id` UPDATE가 필요하다. 두 명령 모두 해당 행의 조회와 감사 쓰기 권한이 필요하다. 일반 백엔드는 등록 해시 조회와 `boot_id` 갱신 권한만 사용한다.

`ai-studio.local-worker.cli.{claude,codex,codex-node}-{path,sha256}` 및 `ai-studio.production.media.{ffmpeg,ffprobe}-{path,sha256}`을 운영 PC에 설정한다. `ai-studio.local-worker.activation-file`은 운영 Windows 계정 보호 폴더의 새 파일 경로이고, `ai-studio.local-worker.registration-expires-at`은 합의한 UTC 만료 시각이다. 등록을 갱신할 때는 기존 등록을 먼저 철회한다. 등록 명령 결과를 받지 못하면 DB에 등록이 커밋됐는지와 보호 파일이 만들어졌는지 확인한 뒤 재시도한다.

## 실행 승인 경계

| 승인 | 효과 |
| --- | --- |
| 운영 PC 등록 | 운영 설치·Windows 계정과 실행 환경을 확인할 수 있게 한다. |
| 이번 기동 확인 | 등록된 설치의 현재 백엔드 프로세스만 확인한다. |
| 실행 정책 L1 | 독립 검증된 준비 근거와 유효기간을 바탕으로 요청 하나의 지정 작업을 승인할 수 있게 한다. |
| 실행 정책 L2 | 같은 준비 근거의 L1 성공 후 별도 승인한다. 이후 사용자가 새로 제작을 시작한 요청만 승인된다. |
| 유료 미디어 발송 | 기존 공급자·예약·지출 가드를 별도로 거친다. 기존 3,000원 제작 상한을 적용한다. |

D3의 이용 조건·추가 과금 차단, 구독 확인 및 Windows 격리 근거는 실제 활성화 승인 전에 별도로 검증한다. 운영 앱 계정은 `worker_automation_feature.readiness_sha256`를 읽을 수 있고 쓸 권한은 없다. 독립 검증 및 사용자 승인 후 운영 관리 연결에서 해당 증거를 등록하는 일은 별도 운영 작업이다. 값이 비어 있거나 환경·구독·해시 또는 현재 기동 확인이 유효하지 않으면 REAL launcher가 대기한다.

승인 API는 관리자 세션과 CSRF를 사용한다.

- `GET /api/v1/operating-worker/execution-policy`로 정책과 버전을 조회한다.
- `POST /api/v1/operating-worker/execution-policy`로 현재 버전을 제출한다. L1·L2에는 준비 근거 SHA와 명시 만료 시각을 함께 제출한다. OFF 전환은 기존 활성 grant를 철회한다.
- `POST /api/v1/operating-worker/requests/{id}/single-trial`로 L1 작업 단계, 현재 정책 버전과 만료를 기록한다. 같은 정책 버전에서 다른 요청에 두 번째 L1 grant를 발급할 수 없다. 시작 허가를 받은 L1은 해당 교환·시도·lease에 고정된다.
- `POST /api/v1/operating-worker/requests/{id}/revoke`로 해당 요청의 REAL grant를 철회한다. 이전 grant는 다시 활성화되지 않는다.

승인은 활성 신청에만 적용된다. 실행기가 `begin` 및 직전 재확인, heartbeat, 결과 채택에서 만료·철회·정책 변경·파일 변조를 검사한다. 철회와 OS 프로세스 생성 사이의 짧은 간격은 남으므로, 이미 시작했을 가능성이 있으면 자식을 종료하고 결과 채택을 차단한다. 상태가 불명확한 실행은 기존 수동 확인 및 lease 안전 절차를 따른다.

## 승인 후 시작, 정산 및 중단

1. RV1 종결, V22→V23 보존, 응답 유실·재시작, Windows Job Object의 기존 검증 공백과 D3·U5·공급자 청구 증거를 먼저 확인한다. 회사 PC 시험 승인과 집 PC 운영 승인을 구분한다.
2. 전용 설치에서 이번 기동을 확인하고 공급자 최대 예약과 요청 제작비 3,000원 상한을 확인한다. L1은 요청 한 건의 지정 교환에 한정한다. 전체 자동 제작 권한은 L1에 포함되지 않으며, 이후 L2 또는 사용자가 지정한 단계별 별도 승인 범위를 따른다. 승인된 백엔드 launcher가 Worker 자식을 시작한다. 별도 REAL Worker 프로세스를 직접 실행하는 단계는 없다. 종료 시 먼저 grant와 지출 상태를 정리하고 백엔드를 정상 종료한 뒤 자식이 종료됐는지 확인한다. [로컬 Worker 가이드](LOCAL_WORKER_GUIDE.md)
3. 관리자 화면에서 IFNOVA 제작 버튼을 누르고 요청 ID와 비용 상한을 확인한다. 신규 전략은 주제를 입력하지 않아도 DISCOVER에서 후보를 발굴한다. 승인된 대본과 실제 음성으로 길이를 정하고 필요한 승인·불명 결과·비용 가드에서는 보류한다. 자막과 립싱크를 사용하지 않는다. 사람이 단계마다 `worker run`을 실행하는 이전 `v2-media-2` [절차](V2-05_FIRST_IFNOVA_WORKER_RUNBOOK.md)는 사용하지 않는다.
4. MP4 해시와 기술·의미 QC, 원장 합계와 통화, 공급자 요청 ID와 실제 Billing Events, 미결 예약을 대조한다. 승인된 최종 결과만 Drive로 전달한다. YouTube 게시 경로는 수동이다.
5. 오류나 불명 결과가 생기면 해당 grant를 철회하고 필요 시 실행 정책 OFF와 별도 지출 차단을 적용한 뒤 Worker를 종료한다. 공급자 요청의 실행·청구를 확인할 때까지 재발송하지 않는다. 기존 요청 ID와 확정된 파일을 유지한 채 기존 복구 절차를 이용한다.

Linux 이전은 첫 실제 제작 검증 이후 V2-06에서 검토한다. 목표는 집 PC 없이 전체 파이프라인을 실행하는 것이다. 현재 서버의 Ubuntu 24.04.5 LTS, 2 vCPU, RAM 1.9 GiB, 디스크 58 GB 중 가용 52 GB, MariaDB 10.11.14, Java 17, Node/Nginx 미설치를 이후 호환성·렌더 용량 산정에 사용한다.
