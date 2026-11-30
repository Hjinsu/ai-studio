# V2-05A IFNOVA 고정 콘텐츠 전략 구현 보고서

**IMPLEMENTED** · 2026-11-30 KST · 담당 Claude Code · 브랜치 `v2/05-content-strategy`(별도 worktree) · 분기 기준 `v2/05-product` `1f9ea0854900d8969d864710969cb53f79f3b0ed` · [단계별 최종 조합 프롬프트](V2-05A_PROMPTS.md)

V2-05 통합·독립 검수 기준은 그대로다(`v2/05-product`는 변경하지 않았다). 실제 유료 API·운영 DB·무인 Worker·YouTube 업로드·main/integration 병합은 수행하지 않았다.

## 1. 결정 반영

- 사용자 제공 **IFNOVA SCIENCE CONTENT MASTER PROMPT v1.0** 원문을 축약 없이 `master-prompt.md`에 보존했다.
- IFNOVA는 **글로벌 영어(en-US)** 채널로 전환한다. 대본은 영어로 처음부터 작성하고 번역하지 않는다. 관리자 UI는 한국어 유지, 다른 채널의 언어 설정은 그대로다.
- 내레이션은 Gemini Flash TTS·Puck을 유지하고, 사용자 제공 영어 내레이션 프롬프트를 TTS 스타일로 적용한다.
- 관리자가 카테고리·분야·스타일을 매번 고르지 않는다. 채널에 전략 묶음을 한 번 고정하면 모든 Worker 단계에 자동 주입된다.

## 2. 리소스와 적용 위치

경로: `backend/src/main/resources/content-intelligence/`. Git으로 버전 관리하며 Java에 긴 문자열을 넣지 않았다. 해시는 CRLF를 LF로 정규화한 내용 기준이다.

| 파일 | SHA-256(앞 16) | 바이트 | 적용 위치 |
|---|---|---:|---|
| `common/shorts-rules.md` | c462c2dd573c720a | 624 | 모든 단계 맨 앞 |
| `ifnova/master-prompt.md` | dfe3701d9c708740 | 11171 | 모든 단계(1회) — 원문 |
| `ifnova/discovery-strategy.md` | ef3cda39a705eac8 | 1081 | DISCOVER |
| `ifnova/selection-strategy.md` | 60e9bf3d12cf9c6c | 948 | DISCOVER(후보 점수·근거). SELECT는 서버가 기존 점수 계약으로 수행 |
| `ifnova/research-strategy.md` | 7dd66f3bccfad889 | 811 | RESEARCH |
| `ifnova/script-strategy.md` | ce7219c67abc45a7 | 1162 | SCRIPT |
| `ifnova/direction-strategy.md` | 02be110e03b985d6 | 1397 | SCENES |
| `ifnova/audio-strategy.md` | 5832acbdb7a4c801 | 789 | SCENES(기존 장면·오디오 계획 단계) |
| `ifnova/anti-patterns.md` | e371f7cd365a6575 | 623 | SCRIPT, SCENES |
| `ifnova/review-strategy.md` | 261df5bcb871ac36 | 898 | 모든 단계의 기존 Codex 독립 검수 절 뒤 |
| `ifnova/narration-style.md` | b661184a7f6c8734 | 987 | TTS 입력의 part별 `speech_metadata.style` |
| `ifnova/research-evidence.md` | d0ad3fc1f39ba2f3 | 2224 | **주입 안 함**. 참고 채널 관찰 근거(가설), 성과 수치 없음 |

전략 묶음 `ifnova-strategy-1`, 묶음 SHA-256 `7aca9208a35a0cc4c597d82f1f5269f160b701e13fe6431bca0653f3735a64f9`(주입 대상 11개 파일의 이름·해시로 계산).

### 조합 순서 (단계별)

1. 공통 Shorts 제작 제한 → 2. IFNOVA MASTER → 3. 해당 단계 전문 전략 → 4. 채널 창작 프로필(SCRIPT·SCENES, 데이터) → 5. 기존 Worker 공통 규칙·단계 스키마·연출 태그 규칙 → 6. 기존 독립 검수 규칙 → 7. IFNOVA 검수 전략. 실제 요청 정보와 고정 입력은 요청 파일의 `input`으로 함께 전달된다. 새 AI 호출이나 Worker 단계는 추가하지 않았다.

### 동결과 재현성

- 채널 `providerOptions.realMedia.contentStrategy = "ifnova"`로 전략을 고정한다(기존 채널 설정 버전 이력 사용, 신규 DB·카테고리 테이블 없음). 채널 설정 화면의 "실제 미디어 제작" 절에 선택 항목을 추가했다(없음/IFNOVA).
- 제작 요청 생성 시 `RealMediaProfile`에 `contentStrategy`와 묶음 SHA-256을 동결한다. Worker 지시문 발행과 TTS 입력 생성은 현재 번들 묶음의 해시가 동결값과 다르면 거부한다(`WORKER_STRATEGY_CHANGED`, `MEDIA_STRATEGY_CHANGED`). 발행 전에 검사하므로 아무것도 발행되지 않는다.
- 전략이 없는 채널의 프로필 JSON에는 새 필드가 생기지 않는다(기존 요청·다른 채널 바이트 동일). 지시문 버전은 기본 `worker-instructions-3`, 창작 프로필 포함 `worker-instructions-4`, IFNOVA `worker-instructions-4+ifnova-strategy-1`이며 요청 파일에 버전과 SHA-256이 기록된다.

### 한국어 가정 제거

- 기존 Worker `script.md`가 "언어 ko-KR, 한국어 250~350자"를 고정하던 것을 스냅샷 언어 기준으로 바꿨다(영어 분당 150~160단어 / 한국어 250~350자 계획 기준). 이에 따라 기본 지시문 버전을 올렸다.
- TTS 기본 스타일이 언어와 관계없이 "Korean narrator"였던 것을 채널 언어 기준으로 바꿨다. IFNOVA는 영어 내레이션 프롬프트를 쓴다.
- 대본 길이 추정 `SpeechTiming`은 원래 영어 단어 기준(158 wpm)이라 영어에 맞다. 실제 길이는 합성 음성 실측으로 40~60초를 검증한다(변경 없음).
- TTS part 스타일 상한을 600자에서 2,000자로 올렸다(영어 내레이션 프롬프트 987바이트). 입력 토큰 상한은 전송 바이트로 계산되므로 비용 예약에 그대로 반영된다.

## 3. 변경 파일

| 구분 | 파일 |
|---|---|
| 리소스 | `content-intelligence/**`(12), `worker/instructions/script.md` |
| 백엔드 | `production/content/ContentStrategies`(신규), `channel/ChannelMediaOptions`(contentStrategy), `production/contract/RealMediaProfile`(동결 필드), `production/worker/WorkerInstructions`(조합·동결 검사), `UserWorkerFlow`(발행 전 거부), `production/media/product/RealItemInputs`(TTS 스타일), `media/provider/ProviderInputs`(스타일 상한) |
| 프런트 | `pages/channels/settings.ts`, `ChannelSettingsFields.tsx`, `settings.test.ts` |
| 테스트·E2E | `ContentStrategyPromptTest`(신규), `UserWorkerFlowTest`, `E2eWorkerAuthorTool`(스냅샷 언어 태그), `e2e/live-real-media.mjs`(전략·프롬프트 검증) |

공통 계약 파일(`ChannelMediaOptions`, `RealMediaProfile`)은 기존 생성자를 유지하고 필드만 추가했다. migration·OpenAPI 변경 없음.

## 4. 검증

| 항목 | 결과 |
|---|---|
| `ContentStrategyPromptTest` | 5/5: 모든 단계에 MASTER·공통 규칙 1회, 단계 전략은 해당 단계에만, 참고 근거 미주입, 조합 순서, 버전·해시, 동결 해시 불일치 거부, 전략 없는 채널의 지시문·프로필 JSON 유지, 영어/한국어 TTS 스타일 |
| `UserWorkerFlowTest` | 5/5 (전략 변경 시 발행 0·REJECTED 추가) |
| 백엔드 전체 단위·통합·bootJar | §4.1 |
| 프런트 lint·typecheck·vitest | 통과·통과·108/108 |
| 실제 앱 영어 IFNOVA Fake E2E | 아래 |

**실제 앱 E2E**(bootJar, 격리 MariaDB 127.0.0.1:3317, 보호 실행기 `S:\s\app`, OFFLINE FAKE 공급자): 요청 10, 채널 `en-US` + `contentStrategy=ifnova`. Worker CLI로 DISCOVER·SELECT·RESEARCH·SCRIPT·SCENES 채택 → TTS → 이미지·I2V → 효과음 HOLD → UI 승인 → 렌더 재개 → QC → **SUCCEEDED**. 52.4초 1080×1920 CFR30 H.264/AAC, −16.0 LUFS, 자막 없음, 비용 733원/3,000원, 브라우저 재생·seek 확인. 동결 프로필 `language=en-US`, `contentStrategy=ifnova`, 묶음 SHA `7aca9208…`. 대본 언어 `en-US`가 SCRIPT 검수를 통과했고 TTS 입력 스타일은 영어 내레이션 프롬프트 + 훅 문구였다. 이전 요청 8(전략 없음)의 프로필에는 전략 필드가 없다.

| 단계 | 요청 파일 지시문 버전 | SHA-256 | 단계 전략 |
|---|---|---|---|
| DISCOVER | worker-instructions-4+ifnova-strategy-1 | e6deeeedae0e7e22a649a2ab6a9d26723c963b2db89f984c024359a560146461 | DISCOVER, 후보 점수 |
| RESEARCH | 〃 | 9bc47c3ffda6b32fa8942ce5f1be87eae1b1e2950fa5661ad55a610fc11a465d | RESEARCH |
| SCRIPT | 〃 | 8e166093f8e7519280ddc98423095cbece29379484ec910e322a031a6a078202 | SCRIPT, 실패 패턴 |
| SCENES | 〃 | ea5352d5c91176dd27acbcad551c6de973ac5d334541c95c3f21bd6602b74b18 | 연출, 음향, 실패 패턴 |

각 단계 원문은 [V2-05A_PROMPTS.md](V2-05A_PROMPTS.md)에 있다.

### 4.1 백엔드 회귀

명령: `gradlew.bat :backend:test :backend:integrationTest :backend:bootJar` (격리 MariaDB 11.8.2 127.0.0.1:3317, FFmpeg 9.1, V2-04 외부 fixture·font 지정). BUILD SUCCESSFUL 10m31s.

| 범위 | 결과 |
|---|---|
| 단위 | 382건, 실패 0, 건너뜀 2(Linux 전용 1, E2E 도구 1). V2-04 `ProductPipelineFfmpegTest` 2건·V2-05 `RealComposerFfmpegTest` 4건 포함 |
| 통합 | 297건, 실패 0, 건너뜀 1(조건부 live edge). V2-04 `ProductMediaIT` 20/20, `PlanningExecutionIT`(Worker·실제 공급자 수명주기·효과음 검수) 포함 |
| bootJar | 성공 |

회귀에서 발견된 결함은 없다.

## 5. 미검증·한계

- Fake 계획 fixture와 Fake TTS로 흐름·주입·동결을 검증했다. 전략이 실제 영상의 재미·조회 성과를 높이는지는 실제 Worker 대본과 실제 공급자 영상의 사용자 인수·성과로 확인해야 한다.
- 영어 TTS 실제 품질·비용(Gemini Puck + 영어 스타일 프롬프트)은 실제 호출 승인 후 사용자 인수 대상이다. 스타일 텍스트가 part마다 반복되어 입력 토큰이 늘지만 예약 상한에 포함된다.
- 참고 채널 분석은 관찰 가설이며 성과 수치는 기록하지 않았다.
- V2-05 독립 검수(`v2/05-product`)는 여전히 대기 중이며, 이 브랜치도 별도 세션 Codex 검수가 필요하다.

## 6. 다음 재개 위치

Codex 독립 검수(범위 `1f9ea08..v2/05-content-strategy`): 동결 해시 검사가 모든 발행 경로를 덮는지, 전략 없는 채널의 지시문·프로필 호환, 영어 스타일 상한 변경의 비용 예약 영향. 이후 사용자 승인 범위에서 실제 영어 IFNOVA 1편 인수.
