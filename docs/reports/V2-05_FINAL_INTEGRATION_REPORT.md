# V2-05 / V2-05A 최종 통합 및 인수 검증

2026-12-01 KST · `v2/05-final` · **IMPLEMENTED · 독립 최종 확인 및 사용자 승인 대기**

## 기준과 정책

V2-05 `9c415c242f4186e6776aa2737cf617d3766873e1`에서 별도 worktree를 만들고 V2-05A `89ff1349821673f47661d878218dbd8d4f066ee1`를 통합했다. 통합 코드 커밋은 `ccb0bfa152665cf322376674b18875a7ebf10d54`다. 제품·수정·검수 브랜치를 보존했다. [V2-05 움직임 수정](V2-05_H03_MOTION_REVIEW_REPORT.md) · [V2-05 Claude 재검수](https://github.com/Hjinsu/ai-studio/blob/91edae7/docs/reviews/V2-05_FIX_CLAUDE_REVIEW.md) · [V2-05A 2차 수정](V2-05A_FIX_ROUND2_REPORT.md) · [V2-05A 독립 재검수](../reviews/V2-05A_FIX_CODEX_REVIEW.md)

IFNOVA는 `en-US` 글로벌 영어 과학 엔터테인먼트 숏폼이다. 40~60초, 1080×1920 CFR 30fps, 자체 자막 OFF, 최대 3,000원 및 Gemini Puck 영어 스타일을 유지한다. 운영은 IFNOVA부터 시작하고 향후 운영 채널도 숏폼으로 운용한다. 전략 없는 기존 채널의 LONGFORM·언어와 기존 요청의 멱등 재생을 보존한다. 관리자 카테고리 선택과 유아 채널은 이번 범위에 포함하지 않았다. MASTER PROMPT의 Git blob은 V2-05A 기준과 일치한다.

## 충돌 해소와 회귀 근거

- 실제 텍스트 충돌은 CI, `ProductionRequestService`, `RealMediaProfile`, 프런트 오류 라벨 네 곳이었다. CI는 기존 검증 및 push 브랜치를 보존하고 `v2/05-final`을 추가했다. 프런트에는 움직임 검수와 전략·동결 스키마 대기 사유를 모두 남겼다.
- 신규 제작 요청은 저장된 멱등 응답 재생, 채널 활성 상태, 전략 채널의 en-US·SHORTS 정책, 예산 검사 순서로 처리한다. 새 불변 프로필에는 공급자 모드, 전략 이름·해시, 버전이 붙은 단계별 지시문 원문·해시, 출력 스키마, TTS 스타일과 창작 설정을 함께 저장한다. `withPrompts`와 테스트의 legacy·unsupported 복제는 원본 공급자 모드를 보존한다.
- `ProductionExecutor.open`은 Worker 지시문 검증 뒤 lease와 시도를 변경한다. 신규 유료 단계는 item이 없을 때 발송 모드부터 검사한다. 신규 TTS 및 시작 직후 중단된 TTS는 모드가 일치하면 동결 프롬프트를 검사한다. 검증 실패 시 시도·예약 없이 대기한다. `ExecutionMapper.deferStep`은 IMAGE에 귀속된 PROFILE을 유료 작업 item과 구별한다.
- 기존 item·operation은 원래의 permit·모드 귀속·원장 근거를 따른다. 취소된 접수 job의 조회·정산을 현재 동결 프롬프트가 미지원 상태인 테스트에 결합했다. 기존 견적 만료, Fake→Real 격리, UNKNOWN, 단일 발송 회귀와 H03·M01을 유지했다. 비용 원장·V17·V18과 보호 scratch 제약을 변경하지 않았다.
- `PlanningExecutionIT`는 기존 LONGFORM/ko-KR 우회와 멱등 재생, 미지원 동결 형식·시작 직후 중단의 비소진 대기, 원인 복원 이후 단일 발송, 접수 작업 정산, 부분 승인·파일 변경·취소·중복 및 마지막 시도 재개를 검증한다. 보호 FFmpeg는 승인 적용 후에도 별도 규격 오류가 차단됨을 검증한다.

## 실제 bootJar Fake 인수 · PASS

격리 MariaDB `127.0.0.1:3348/ai_studio_e2e_v205_final`, Windows 보호 scratch `S:/s/v205-final-app`, OFFLINE FAKE, 실제 발송 비활성으로 실행했다. Edge 관리자 세션에서 IFNOVA 요청 1을 생성했다. 독립 증거는 `$env:TEMP/ai-studio-v205-final-acceptance-4e739a62143f48d2b3b9430833ab3259/evidence`에 저장했다. 설정·비밀정보·영상은 Git에 추가하지 않았다.

- 사용자가 Worker CLI를 단계마다 직접 실행했다. DISCOVER·RESEARCH·SCRIPT·SCENES 파일 4쌍이 채택됐고 SELECT는 기존 서버 단계로 성공했다. 발행 원문의 SHA-256이 동결 프로필과 일치했다. 동결 언어 `en-US`, 모드 `FAKE`, 음성 `Puck`, 출력 스키마 `worker-output-1`, 자막 OFF 및 전략 SHA `7aca9208a35a0cc4c597d82f1f5269f160b701e13fe6431bca0653f3735a64f9`를 확인했다. 증거는 `request-profile-and-counts.tsv`, `prompt-*.txt`, `isolated-ledger-and-audit.tsv`에 있다.
- Fake TTS에 영어 대본과 동결 Puck 일반·훅 스타일을 사용했다. 실측 PCM은 48kHz에서 2,516,000샘플(52.4167초)이다. 예산 계획은 10초 I2V 1장면, 로컬 프로시저 애니메이션 1장면, 정지 이미지 1장면을 선택했다. 생성 영상 원본 오디오 제거를 정규화 자산 계보 `sourceAudio=DROPPED`에서 확인했다. 증거는 `tts-alignment.json`, `media-plan-and-lineage.tsv`에 있다.
- 효과음 두 건을 관리자 UI에서 승인했다. 자동 움직임 결과가 불확실한 `scene-1`에서 RENDER가 HOLD됐다. 클립 미리보기(HTTP 206)를 확인하고 관리자 UI에서 해당 장면을 승인했다. 승인 감사에는 요청, 장면, 자산 13, SHA-256, 승인자·시각·근거가 남았다. 같은 DB와 저장소에서 JVM `28472 → 26116(실행기 정지) → 26244(재개)`로 바뀌었고, 재기동한 앱이 저장된 승인을 읽어 기존 자산으로 RENDER·QC를 완료했다. 고정 단계 11건 성공, RENDER 최종 시도 1이다. 재기동 도구의 Windows 경로 비교를 수정하고 동일 요청에서 이어갔다. 증거는 `cue-review-light.png`, `motion-review-light.png`, `isolated-ledger-and-audit.tsv`, `live-result.json`과 인접 `app-*-pause.log`, `app-*-resume.log`에 있다.
- DB에서 발송 6건(TTS 1, 이미지 4, I2V 1), 접수된 동일 비동기 job 5건, 정산 6건, 모두 FAKE, 인정 733.332600원·예약 잔액 0원을 확인했다. 승인 전·재기동 후·완료 후 operation 스냅샷은 동일하다. Fake 어댑터 코드의 성공 경로상 job마다 상태 확인 2회·결과 조회 1회·파일 조회 1회에 해당한다. HTTP 호출별 원시 계수는 별도로 수집하지 않았다. 승인을 위해 새로 발송한 operation은 0건이다. Fake 장부 금액은 모의 비용이다. 증거는 `operations-before-approval.tsv`, `operations-after-restart.tsv`, `operations-final.tsv`, `isolated-ledger-and-audit.tsv`에 있다.
- 다운로드한 MP4는 52.4초, H.264 1080×1920 CFR 30fps와 AAC 48kHz 스테레오이며, 비디오 패킷 1,572개의 duration이 모두 512다. 자막 자산·스트림 0건, −16.0 LUFS 및 true peak −4.2dBTP다. Edge 재생, 30초 탐색, 어두운 모바일 레이아웃의 수평 넘침 0px을 확인했다. MP4 SHA-256 `499b831272d6775553450e6a8f3bf7675ac90209ec72ff84cf74e89cc8f9417f`는 API 자산과 일치한다. 증거는 `final.mp4`, `live-result.json`, `cfr-packet-durations.json`, `qc-*.json`이다.

## 전체 회귀 및 상태

| 검증 | 결과 |
| --- | --- |
| Windows 백엔드 단위 | 391건 실행, 실패 0, 건너뜀 2(Linux 보호 환경, 수동 E2E 도구) |
| Windows 격리 MariaDB 통합 | 307건 실행, 실패 0, 건너뜀 1(조건부 live edge). `PlanningExecutionIT` 60건 중 59건 통과 |
| V2-04 | `ProductMediaIT` 20/20, `ProductPipelineFfmpegTest` 2/2 |
| V2-05 보호 FFmpeg | `RealComposerFfmpegTest` 5/5, 16GiB 독립 scratch |
| 프런트 | lint·typecheck·빌드 통과, Vitest 108/108 |
| 패키징·계약 | bootJar, OpenAPI lint(기존 경고 2건), 생성 타입 일치, Gitleaks, diff 통과 |
| GitHub CI | 제품 코드 커밋 7/7 통과. 보고서 포함 HEAD는 브랜치 CI에서 확인한다. [제품 코드 CI](https://github.com/Hjinsu/ai-studio/actions/runs/46453996212) · [통합 브랜치 CI](https://github.com/Hjinsu/ai-studio/actions/workflows/ci.yml?query=branch%3Av2%2F05-final) |

구현 및 Fake 인수는 IMPLEMENTED로 기록했다. 독립 최종 확인과 사용자 승인 뒤 APPROVED를 판단한다. 실제 공급자의 영어 음성 품질·청구·최대 청구 근거와 최초 영상 사용자 인수는 별도 운영 조건이다. 실제 유료 API, 운영 DB, 무인 Worker, YouTube 업로드 및 main/integration 병합은 수행하지 않았다.
