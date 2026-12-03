# V2-05-PRODUCT · V2-05-ADAPTER 제품 구현 보고서

**IMPLEMENTED** (2026-11-30 통합 인계 후 앱 Fake E2E 통과 — [통합 보고서](V2-05_INTEGRATION_REPORT.md#claude-인계-통합-2026-11-30-kst)) · 담당 Claude Code · 브랜치 `v2/05-product` · 공통 기준 `5f859a8a3a3b23319a79041f71e2a3ce57bee0ed`

공통 파일(STATE·TASKS·DECISIONS·OpenAPI·migration·빌드 설정·lockfile)은 수정하지 않았다. 이 보고서가 Claude 작업의 진행 기록·인수인계·공통 변경 요청이다. 통합 담당 Codex가 공통 파일에 반영한다.

## 1. 진행 상태와 재개 위치

| 단위 | 상태 | 경로 | 커밋 | 검증 |
|---|---|---|---|---|
| A. 공급자 어댑터 | 완료 | `production/media/provider` | `5653cb2` | `SupplierContractTest` 18 |
| B. 동적 미디어 계획·샷 렌더·PTS 큐·믹스·음원 라이브러리 | 완료 | `production/media/product` | `106babd` | `MediaPlannerTest` 5, `RealComposerFfmpegTest` 4(실제 FFmpeg) |
| C. 결과 묶음(PCM·정렬·정규화)·유료 item 실행 | 완료 | `RealBundles`, `ScriptAlignment`, `RealPaidItems`, `RealItemInputs` | `fce10ae` | `RealBundlesTest` 4, `RealPaidItemsTest` 4 |
| D. 사용자 실행 Worker 명령·단계 지시문 | 완료(포트 구현 대기) | `production/worker`, `resources/worker/instructions` | `418767e` | `UserWorkerFlowTest` 4 |
| E. 채널 실제 미디어 설정 UI | 완료 | `frontend/src/pages/channels` | `a719c97` | vitest 106, lint, typecheck, build |
| F. 실제 미디어 기술 QC·동작 시작점 | 완료 | `RealQc`, `MotionProbe` | `7fc2776` | FFmpeg 테스트에 포함 |
| G. 실행기 v2-media-2 연결, 큐 검수·Worker 상태 UI | **차단: 공통 계약** | §4 | — | — |

**다음 세션 시작 위치**: §4 공통 변경 요청의 Codex 응답 확인 → 승인된 포트 구현이 오면 `WorkerPorts.Sessions/Files`와 `RealPaidItems`·`RealComposer`·`RealQc`를 v2-media-2 단계 실행에 연결하고 격리 MariaDB IT를 추가한다.

## 2. 구현 내용

### A. 공급자 어댑터 (`production/media/provider`)

- `GeminiTtsSupplier` · S2 형식(`v1beta/interactions`, `user_input`, part별 `speech_metadata.style`, `speech_config[{voice}]`, `max_output_tokens`, `store:false`). 동기 호출. 타임아웃·전송 오류는 `Unknown`이며 재발송하지 않는다. `incomplete`·오디오 없음은 청구 사용량으로 실패 정산(자동 재생성 없음). HTTP 오류는 예약 최댓값으로 실패 정산(무과금 문서는 실제 청구 대조 전이라 쓰지 않음). `store:false`로 공급자 job이 없어 poll=UNKNOWN, retrieve 거부.
- `FalQueueSupplier` · FLUX Schnell(IMAGE), Wan 2.6 I2V Flash(IMAGE_TO_VIDEO). 제출 응답의 `status_url`·`response_url`이 승인 큐 호스트·앱 경로와 정확히 같을 때만 job 수락, 다르면 `Unknown`(운영 증거 연결 대상). 조회는 같은 request id만, 결과는 HTTPS `*.fal.media`에서만 받고 자격 증명을 보내지 않는다. 422 등 거절은 예약 최댓값으로 정산. Wan은 SHA-256을 재확인한 시작 프레임 data URI, `generate_audio:false`, `enable_prompt_expansion:false`, `multi_shots:false`, `720p`, 정수 초.
- `ProviderInputs` · 동결 입력. 청구를 바꾸는 상한(입력 토큰 ≥ 전송 텍스트 UTF-8 바이트+256, 출력 토큰, MP 올림, 요청 초)이 입력에 있고 최대 청구액은 동결 입력만으로 계산한다.
- `ApprovedSku`/`ProviderProperties` · 공급자·모델·단가·가격 유효기간·권리 근거는 설정(`ai-studio.production.media.providers.skus`, 기본 비어 있음)에서 읽는다. 발송 차단 사유: 비활성, 가격 만료, **최대 청구 근거 미확인**, **실제 청구 대조 미완료**, 권리 미확인. Gemini 출력 상한의 1회 관측은 최대 청구 근거로 쓰지 않는다. 운영자가 근거를 등록하기 전까지 견적이 거부되고 예약도 일어나지 않는다.
- `MediaSuppliers` · 동결 입력에 묶인 어댑터 생성. T2V·미승인 SKU(Nano Banana 포함) 거부. 실제 발송은 공통 `real-dispatch-enabled`(기본 OFF)와 공통 permit을 그대로 따른다.

### B. 동적 연출·렌더·음향 (`production/media/product`)

- `Direction` · 장면 `direction` 앞쪽 대괄호 태그만 enum으로 해석하고 나머지는 공급자 프롬프트 문장으로만 쓴다(FFmpeg·셸 입력 금지). 태그마다 구현 방식 표시.

| 구분 | 로컬 구현(FFmpeg 고정 템플릿) | 공급자 프롬프트 전용 | 미지원(발견 사항으로 기록) |
|---|---|---|---|
| 구도 | CLOSE_UP, EXTREME_CLOSE_UP(로컬 리프레이밍 + 프롬프트) | WIDE, MEDIUM, POV, OVER_SHOULDER, LOW/HIGH_ANGLE, TOP_DOWN | — |
| 카메라 | STATIC, PUSH_IN(Dolly in), PULL_OUT, TRACK_LEFT/RIGHT, TILT_UP/DOWN, CRASH_ZOOM, SHAKE, PARALLAX(키잉 스프라이트 2층) | ORBIT, TRACKING_SUBJECT | — |
| 피사체 절차 애니메이션 | DROP, BOUNCE, SPIN, SLIDE_IN, FLOAT, POP, SQUASH, ORBIT_PATH, WOBBLE (초록 배경 스프라이트 colorkey 합성) | — | — |
| 편집 | SLOW_MOTION(≤2배), FREEZE_HIT, FREEZE_END | — | SPEED_RAMP, REVERSE |
| 전환·효과 | CUT, FADE, FLASH, WHIP(hblur), SLIDE, ZOOM, IRIS / IMPACT_FLASH, VIGNETTE, COLOR_POP, DREAM_BLUR | — | — |

- `MediaPlanner` · TTS 실측 장면 길이와 남은 한도로 장면별 IMAGE / IMAGE_TO_VIDEO / PROCEDURAL_ANIMATION을 고른다. 장면 수·미디어 수·비율 고정 없음. 피사체 움직임 필수 장면은 I2V 또는 절차 애니메이션만 허용(정지 이미지+카메라 이동 불인정). 예산 초과 시 OPTIONAL→NORMAL→CRITICAL 순으로 더 싼 허용 대안으로 바꾸고, 맞는 안이 없거나 낭독이 40~60초 밖이면 이미지·클립 발송 전에 HOLD. T2V는 명시 활성화 전 제외. 클립이 낭독보다 짧으면 ≤1.5초 정지 후 시작 프레임 정지 꼬리.
- `Shots` · 1080×1920 CFR30 무음 중간 샷 렌더(스틸 카메라, 스프라이트, 클립 정규화·슬로모션·정지)와 xfade 조립. 전환 겹침은 앞 샷을 늘려 처리하므로 뒤 샷이 낭독 시각에서 밀리지 않는다.
- `MotionProbe` · signalstats YDIF로 피사체 움직임 유무와 주 사건 시작점을 판정. 약하거나 모호하면 확신 없음.
- `CueSheet` · soundEvents를 출력 시각으로 확정. 편집 앵커(장면 시작·끝, segment, 전환)는 편집 타임라인 기준, 화면 사건은 절차 애니메이션의 알려진 사건, 편집 사건(정지·크래시 줌), I2V 클립의 실제 움직임 시작점을 trim·슬로모션·정지 반영 출력 PTS로 매핑. AI 추정 시각만으로는 채택하지 않는다. 확인 못한 CRITICAL 큐는 검수 대기(렌더 차단), 나머지는 생략. 사용자 지정 위치는 USER 근거로 기록. 큐 시트 해시는 샷·클립 해시·모든 큐 결정을 포함해 클립·컷 변경 시 바뀐다.
- `MixGraphs`/`RealComposer` · 내레이션 + BGM·앰비언스(페이드, 800ms 겹침 크로스페이드, 무음 구간 게이트, sidechain ducking) + Foley·SFX·코미디·전환 효과(샘플 위치) → 리미터 → 기존 2-pass loudnorm(I −16, TP −1.5). 최종 MP4는 앱 믹스만 매핑하고 공급자 클립 오디오는 입력 단계부터 제외. 자체 자막 없음. ffprobe로 출력 규격 검증.
- `AudioLibrary` · 로컬 권리 확인 음원 카탈로그(`library.json`): 범주·태그·분위기·길이·루프·SHA-256·바이트·출처 URL·편집 허용·저작자 표시·V2-04 권리 레코드. 권리·상업 이용·게시·편집 허용이 없으면 로드 자체를 거부, 읽을 때마다 해시 재확인. 같은 영상 안 효과음 반복 회피, 채널 최근 사용 회피(이력은 manifest에서 공급). 편당 음악 생성 호출 없음.

### C. 결과 묶음과 유료 item

- `RealBundles` · 공급자 결과를 공통 저장 계약 묶음으로 변환: 내레이션 → 원본 WAV + 48 kHz mono PCM + 전체 대본 정렬(`ScriptAlignment`: 텍스트 비율 위치 ±1.5초 안 가장 긴 무음의 중앙), 이미지 → 원본 + 정규화 PNG, I2V → 원본 + 길이·형태 검사 후 1080×1920 CFR30 무음 H.264. 사용 불가 결과는 payload 없이 증거만 반환해 실행 실패로 정산(재발송·재생성 없음).
- `RealPaidItems` · item 순서대로 실행. 예약 전에 견적으로 모든 게이트를 확인(차단 시 예약·발송 0), 공통 `RealMediaEffectPort.executeReal`로만 발송, operation이 있는 item은 `recoverReal`(조회·영수증 재생)만. 취소 요청 시 새 item 시작 안 함.
- `RealItemInputs` · v2-media-2 동결 입력 생성: `narration`(전체 대본 1회, 출력 1,700토큰), `image:<scene>`, `sprite:<scene>`(초록 배경), `video:<scene>`(시작 프레임 SHA). 이미지 seed는 요청·장면에서 결정적.

### D. 사용자 실행 Worker

- `java -jar backend.jar worker run --request <id> [--wait-minutes 30]` · 한 번에 한 단계. 요청 lease를 교환 전체 동안 보유(공통 채택은 같은 lease epoch에서 발행된 결과만 허용하기 때문), `ManualWorkerExchange.issue`로 발행, `requestScript/<job>-<attempt>-<epoch>.json` 공개, 사용자가 Claude CLI로 `draftScript`, Codex CLI로 `resultScript`를 만들 때까지 대기, `WorkerStageAdoption.adopt`로 1회 채택. SELECT 단계는 기존 서버 SELECT(`ProductionExecutor.selectWorker`). stale·해시 불일치·스키마·검수 차단은 거부되고 파일은 증거로 남는다. CLI·계정 토큰·유료 API를 호출하지 않으며 단계·요청 반복이 없다. Worker CLI 컨텍스트는 실행기 자동 시작을 최상위 우선순위로 끈다.
- 지시문 `worker-instructions-1`(해시가 요청 파일에 동결): 공통 안전 규칙, DISCOVER, RESEARCH, 사건 중심 과학 코미디 SCRIPT, 캐릭터 행동·표정·시선·물체 상호작용·시각 개그·첫 1~3초 후킹·외형/그림체 일관성(고정 마스코트 없음)·direction 태그·dynamicPlan·soundEvents를 규정한 SCENES, Codex 독립 검수.

### E. 채널 설정 UI

채널 설정 폼에 "실제 미디어 제작" 섹션: 자체 자막(기본 꺼짐), 오디오 스타일. 기존 채널 API의 `providerOptions.realMedia`(서버 `ChannelMediaOptions` 검증)만 쓰고 다른 키는 보존. 고급 JSON이 깨지면 구조화 입력을 비활성화하고 이유 표시. 설정 비교 이력에 표시. 공통 토큰·컴포넌트만 사용.

### F. 기술 QC (`RealQc`)

출력 규격(H.264 1080×1920 CFR30 yuv420p, AAC 48 kHz 2ch), 40~60초, 디코딩 AAC −18~−14 LUFS·≤−1 dBTP, 움직임 필수 장면의 실측 움직임(정지 이미지 불인정), 검수 대기 큐 없음, 자막 스트림 없음. 자동 QC는 사람 검토를 대체하지 않는다.

## 3. 테스트 명령과 결과 (2026-11-30 KST, 이 PC, Java 21 toolchain, FFmpeg 9.1)

| 명령 | 결과 |
|---|---|
| `AI_STUDIO_TEST_FFMPEG_DIR=<ffmpeg bin> gradlew.bat :backend:test` | **374 tests, 실패 0, 건너뜀 3**(Linux 전용 1, V2-04 fixture 카탈로그 필요 2) |
| `gradlew.bat :backend:integrationTest :backend:bootJar` (격리 MariaDB 11.8.2, loopback 3317, 임시 데이터 폴더) | §3.1 참조 |
| `npm run lint` / `npm run typecheck` / `npx vitest run` / `npm run build` | 통과 / 통과 / **106/106** / 성공 |
| `git diff --cached --check`, `gitleaks protect --staged` (커밋마다) | 통과, 누출 없음 |

- 실제 FFmpeg 혼합 렌더(`RealComposerFfmpegTest`): 클립(사건 패널·7 kHz 원본 오디오) → 화이트 플래시 → 스프라이트 DROP → 트래킹 스틸+비네트 → 1.7배 슬로모션 클립 → 크래시 줌. 42.0초 1260프레임, 검증 규격 통과, 출력 −15.97 LUFS, 디코딩 측정 −18~−14·TP ≤ −1, 7 kHz 대역 RMS < −50 dB(원본 클립 오디오 제외 확인), 사건 효과음 2.5초(움직임 시작점), DROP 착지 6.9초, 크래시 줌 35.82초, 무음 구간 적용.
- V2-04 회귀: V2-04 단위 스위트(`MediaStagesTest`, `MediaTimingAndGraphTest`, `MediaPrimitivesTest`) 통과. `ProductPipelineFfmpegTest`(V2-04 fixture 카탈로그 렌더)는 이 PC에 Git 외부 카탈로그 `AI-Studio-V2-04-Acceptance`가 없어 건너뜀 — **미검증**. 기존 SUBTITLE/ASS/SRT·QC 코드는 변경하지 않았다.

### 3.1 통합 테스트

- `AI_STUDIO_IT_DB_*`(격리 MariaDB 11.8.2, 127.0.0.1:3317, 스크래치 임시 데이터) + `AI_STUDIO_TEST_FFMPEG_DIR` 설정 상태: 27 suites, **274건 중 실패 1, 건너뜀 1**. 실패는 `ProductMediaIT` initializationError(NPE): 이 V2-04 테스트는 FFmpeg 변수만 보고 fixture·font 변수도 있다고 가정해 Git 외부 카탈로그 경로에서 NPE. 이번 변경과 무관한 환경 문제이며 코드 수정하지 않았다(Codex 테스트 소유). 건너뜀 1은 기존 `liveEdgeConnectsTheFrontendToTheActualServer` 게이트.
- FFmpeg 변수 없이 `--tests '*ProductMediaIT'` 재실행: 7건 모두 설계대로 건너뜀, 실패 0. 따라서 나머지 26 suites 전부 통과(`PlanningExecutionIT`의 v2-media-2 Worker·실제 공급자 수명주기 포함)로 새 Spring 빈(`ProviderConfiguration`, 조건부 `WorkerCommandRunner`)이 기존 컨텍스트를 깨지 않음을 확인.
- `:backend:bootJar` 별도 실행 성공.
- 권고(Codex): `ProductMediaIT`의 환경 게이트를 세 변수 모두 확인하도록 보강.

## 4. 공통 계약 변경 요청 (Codex 조율 · 사용자 승인 필요)

공통 소유 파일은 수정하지 않았다. 아래가 없으면 v2-media-2 제품 동작이 앱 실행 경로에서 동작하지 않는다.

| ID | 요청 | 근거 | 영향 |
|---|---|---|---|
| CR-01 | 실행기가 `v2-media-2`를 인식·구동: `ExecutionMapper.RequestRow.media()`가 v2-media-1만 참, `nextClaimable`에 v2-media-2 없음 | 현재 v2-media-2 요청은 실행기가 claim하지 않는다 | 미디어 단계(TTS→IMAGE→RENDER→METADATA→QC) 미실행 |
| CR-02 | `MediaFlow.freeze`의 v2-media-2 순서: TTS 먼저 `narration` item 1개 동결(`RealItemInputs.narration`), TTS 후 `MediaPlanner` READY일 때만 IMAGE item(`image:`/`sprite:`/`video:`) 동결, HOLD면 사유 기록 후 보류 | 현재 freeze는 IMAGE 단계에서 이미지·TTS item을 함께 만들고 TTS 단계에서는 예외 | 실측 낭독 기반 동적 계획 불가 |
| CR-03 | v2-media-2 미디어 단계 위임: TTS·IMAGE → `RealPaidItems.run`, RENDER → `RealComposer`(+`CueSheet`), QC → `RealQc`, SUBTITLE → 자막 OFF 검증 생략 결과 | 제품 클래스는 준비됨. 입력 자산 조회 시 item target key(장면) 연결 필요(`MediaAssets.Stored`에 item/target 정보 없음) | 연결 전 실제 경로 미동작 |
| CR-04 | `WorkerPorts.Sessions` 구현: 특정 요청의 lease를 기존 claim 규칙(budget_control, lease 상한, epoch 증가)으로 취득, 사용자 실행 단계 시작/재개, 교환 중 heartbeat, 종료 시 해제 | `ExecutionMapper.claim`·`start`가 패키지 비공개. 채택이 발행 epoch와 같아야 함 | Worker 명령이 `WORKER_UNAVAILABLE`로 거부됨 |
| CR-05 | `WorkerPorts.Files` 구현: 기존 `WorkerExchangeFiles`(원자 no-replace 공개) 공개 또는 위 포트 어댑터, 루트 경로 설정 | 클래스가 패키지 비공개 | 동일 |
| CR-06 | `ProductionExecutionConfiguration.productionWorkerPool`이 `ai-studio.cli.worker`도 CLI로 취급 | 제품 쪽은 Worker CLI에서 auto-start=false를 최상위로 강제해 위험은 막았으나 공통 규칙 일원화 필요 | 한 줄 |
| CR-07 | API/OpenAPI: 큐 검수(검수 대기 큐 목록, 사용자 위치 기록 → `CueSheet` userPositions, 감사), Worker 단계 상태·대기 사유, 동적 계획 HOLD 사유 조회 | 공통 계획의 "제한된 오디오 큐 검수와 WAIT 사유만 추가 제안"과 일치 | 해당 UI 미구현 |
| CR-08 | `DynamicScenePlan.Scene`에 구조화 연출 필드(shot, cameraMotion, subjectMotion preset, edits, videoPrompt, requestedDuration) 추가 검토 | 현재는 `direction` 앞 태그 문법으로 대체(엄격 enum, 미지 태그는 발견 사항) | 스키마 버전 변경 필요 시 채택 해시 영향 |
| CR-09 | 채널 프로필 확장(humorStyle, humorIntensity, narrationTone, storytellingStyle, editingPace, visualStyle, musicStyle)을 `ChannelMediaOptions`/`RealMediaProfile`에 | IFNOVA 요구사항 | 현재 audioStyle·subtitlesEnabled만 |
| CR-10 | CI `push.branches`에 `v2/05-product` 없음 → 이 브랜치 push로 CI가 돌지 않음. PR 생성 또는 브랜치 추가 필요 | `.github/workflows/ci.yml` | 원격 CI 결과 없음 |

## 5. Codex 독립 검수 인수인계

- 범위: `5f859a8..HEAD`(`v2/05-product`). 공통 파일 무변경, migration 무변경, OpenAPI 무변경. 변경: `production/media/provider/*`, `production/media/product/{AudioLibrary,CueSheet,Direction,MediaPlanner,MixGraphs,MotionProbe,RealBundles,RealComposer,RealItemInputs,RealPaidItems,RealQc,ScriptAlignment,Shots}.java`, `production/worker/*`, `resources/worker/instructions/*`, `AiStudioApplication`(worker CLI 분기), 프런트 채널 설정 3파일+테스트.
- 중점 검토: (1) 어댑터의 단일 발송·Unknown 처리·fal URL 검증·다운로드 호스트 제한, (2) 견적 게이트가 예약 전에 실행되는지, (3) `RealBundles`가 공급자 재호출을 만들 수 없는지, (4) CueSheet가 추정 시각을 실제 동작으로 채택하지 않는지, (5) 필터 그래프에 외부 텍스트가 들어가지 않는지(`Direction.text`는 프롬프트에만), (6) Worker CLI가 무인 반복·자동 실행을 만들지 않는지, (7) 실행기 auto-start 차단.
- 재현: §3 명령. FFmpeg 테스트는 `AI_STUDIO_TEST_FFMPEG_DIR` 필요(없으면 건너뜀). 산출물 보존 `AI_STUDIO_TEST_MEDIA_OUT`, scratch 보존 `AI_STUDIO_TEST_MEDIA_SCRATCH`.

## 6. 미검증·남은 일

- 실제 유료 호출, Gemini/fal 실제 청구 대조, 최대 청구 근거 확보: 미수행(금지 범위). 해당 SKU는 근거 등록 전 발송 차단 상태로 인계.
- 실제 Gemini WAV 헤더 변형(스트리밍형 크기 필드) 대응은 스파이크 파일로 검증하지 않았다(`Wav.parse` 엄격).
- 앱 실행 경로의 v2-media-2 전체 흐름, 격리 DB 기반 실제 어댑터+원장 IT, 보호 실행기(Windows Job) 경유 실제 렌더: CR-01~05 이후.
- 프런트 새 섹션의 라이트·다크·모바일 브라우저 확인: 미수행(공통 컴포넌트·토큰만 사용). 큐 검수·Worker 상태 UI: CR-07 이후.
- 40~60초 실제 IFNOVA 영상의 첫 3초·청취·연출 재미 사용자 인수: 실제 공급자 승인 후.
- V2-04 fixture 렌더 회귀(`ProductPipelineFfmpegTest`): 외부 카탈로그가 있는 PC에서 재실행 필요.
