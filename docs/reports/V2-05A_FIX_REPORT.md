# V2-05A 독립 검수 결함 수정 보고서

**IMPLEMENTED · 재검수 대기** · 2026-11-30 KST · 담당 Claude Code · 브랜치 `v2/05a-fix`(별도 worktree) · 기준 제품 `bc0810657c9b64c8b7c694ad76d777dd48eef7b0`, 검수 보고서 `8d0083d97bbd329ecf3ca87a339accf96270dfc5` · [검수 보고서](../reviews/V2-05A_CODEX_REVIEW.md)

`v2/05-content-strategy`·`v2/05-product`·Codex의 `v2/05-fix`는 변경하지 않았다. V2-05의 B01·H01~H03(비용·공급자·실행·복구)은 Codex 담당이며 이번 범위가 아니다. 실제 유료 API·운영 DB·무인 Worker·업로드·main/integration 병합 없음. MASTER PROMPT 원문은 수정하지 않았다.

## 1. 발견 사항별 처리

| ID | 판정 | 처리 |
|---|---|---|
| A-H01 언어 불일치 | 수정 | 전략 규칙 `ifnova → en-US, SHORTS`를 서버에 두고 채널 생성·설정 개정·채널 언어 변경·제작 요청 생성에서 모두 검증한다. UI 값만으로 통과할 수 없다. DB에서 채널 언어가 바뀐 경우에도 요청 생성이 `POLICY_VIOLATION`으로 거부된다. 기존 요청 스냅샷·전략 없는 채널 언어는 그대로다 |
| A-H02 최종 프롬프트 동결 | 수정 | 요청 생성 시 단계별 **최종 조합 지시문 원문·버전·SHA-256**, Worker 출력 스키마 버전(`worker-output-1`), TTS 스타일(일반·훅)을 `FrozenPrompts`로 요청 프로필에 넣는다. 프로필은 기존 불변 트리거와 해시로 보호된다. 발행과 TTS 입력은 이 바이트만 사용하며 배포·재시작 후에도 새 조합을 쓰지 않는다 |
| A-H03 불일치 시 시도 소진 | 수정 | Worker 세션은 lease·시도 변경 전에 동결 지시문을 검증하고, 실패하면 트랜잭션 전체를 롤백한다(시도·epoch·발행 0). 상태 API는 `INSTRUCTIONS_UNAVAILABLE`을 표시하고 Worker 명령은 대기(종료 코드 3)로 끝낸다. 동결 전 요청의 전략 묶음이 바뀌었으면 TTS는 시작 전 검사에서 `RETRY_WAIT`(`MEDIA_STRATEGY_CHANGED`)로 대기하며 시도·예약·발송·item 동결이 없다. 일치하면 정상 재개한다. 이미 동결된 TTS item과 발송된 operation은 원래 계보로만 복구하고 재발송하지 않는다 |
| A-M01 DISCOVER 한국어 고정 | 수정 | `discover.md`를 요청 제작 언어(`input.discovery.language`) 기준으로 변경. 기본 지시문 버전 `worker-instructions-5`, 창작·전략 포함 `-6` |
| A-M02 초기 운영 경계 | 수정·문서화 | 서버 정책: 고정 전략 채널은 en-US·SHORTS만 저장된다. 운영 범위는 IFNOVA 한 채널(전략 `ifnova`)이다. 범용 채널·롱폼 경로는 그대로 두며 일괄 변경하지 않는다. 카테고리 선택·유아 채널은 추가하지 않았다 |
| A-L01 스킬 문구 | 수정(별도 커밋) | 전체 실행 이후 원장·lease·fencing·복구·공급자 경계 코드를 바꾸면 영향 스위트를 다시 실행하고, AGENTS.md 요건이 우선함을 명시 |
| BACKLOG | 유지 | 참고 채널 가설의 성과 검증, 실제 영어 발음·코미디 리듬 사용자 인수, 유아 채널 |

### 동결 정책

- **동결 시점**: 제작 요청 생성(비용·소재 조사 전). 단계별 동적 입력(`input`)은 기존대로 각 단계 발행 시 확정되며 지시문 바이트는 요청에 고정된 것을 사용한다.
- **대기 사유 코드**: `WORKER_INSTRUCTIONS_UNFROZEN`(동결 이전에 만들어진 요청), `WORKER_INSTRUCTIONS_UNSUPPORTED`(알 수 없는 동결 스키마), `WORKER_OUTPUT_SCHEMA_CHANGED`(출력 계약이 바뀐 앱), `WORKER_INSTRUCTIONS_INTEGRITY`(원문과 해시 불일치), TTS `MEDIA_STRATEGY_CHANGED`.
- 대기 중인 요청은 같은 출력 계약을 지원하는 앱으로 되돌리거나 새 요청을 만들어 처리한다. 대기 자체는 시도·비용을 쓰지 않는다.
- 이미 생성된 V2-05A 시험 요청(동결 이전)은 Worker 단계에서 `INSTRUCTIONS_UNAVAILABLE`로 대기한다. 운영 요청은 아직 없다.

## 2. 변경 파일

| 구분 | 파일 | 소유·사유 |
|---|---|---|
| 공통 계약 | `channel/ChannelMediaOptions`(전략 규칙·검증), `channel/ChannelService`(저장 시 검증), `production/contract/RealMediaProfile`(`prompts` 필드), `production/contract/FrozenPrompts`(신규) | 사용자 승인 범위의 공통 필드 추가. 기존 생성자·JSON(전략 없는 채널) 유지 |
| 실행기 | `execution/ProductionExecutor`(세션 열기 전 검증, TTS 시작 전 대기), `execution/ExecutionMapper.deferStep`(시도 증가 없는 대기), `execution/MediaFlow.narrationUnavailable` | **Codex `v2/05-fix`와 충돌 가능** — 아래 §4 |
| API | `production/api/ProductionRequestService`(생성 시 검증·동결, 대기 사유), `ProductionRequestController.WorkerReason` + `docs/api/openapi.yaml` + 생성 타입 | `INSTRUCTIONS_UNAVAILABLE` 1개 추가 |
| 제품 | `worker/WorkerInstructions`(동결·사유·발행), `UserWorkerFlow`, `WorkerCommandRunner`, `media/product/RealItemInputs`, `resources/worker/instructions/discover.md` | |
| 프런트 | `ProductionRequestDetailPage`(대기 사유 문구), `channels/ChannelSettingsFields`(서버 검증 안내·오류 표시) | |
| 테스트 | `FrozenPromptsTest`(신규 5), `ContentStrategyPromptTest`, `UserWorkerFlowTest`(+1), `PlanningExecutionIT`(+3) | |
| 스킬 | `.claude/skills/ai-studio/SKILL.md` | 별도 커밋 |

migration 변경 없음(프로필 JSON 컬럼 재사용).

## 3. 테스트

| 항목 | 결과 |
|---|---|
| `FrozenPromptsTest` 5 | 동결 범위·해시·왕복, 배포 변경 후에도 동결 원문 사용(지시문·TTS), 사유 코드 5종, en-US·SHORTS 규칙과 타 채널 호환, DISCOVER/SCRIPT 언어 |
| `ContentStrategyPromptTest` 5, `UserWorkerFlowTest` 6 | 주입 조합 유지, 동결 없는 프로필·세션 거부 시 대기·발행 0 |
| `PlanningExecutionIT.ifnovaChannelsAndRequestsRequireEnglishUsOnTheServer` | 격리 DB: ko-KR+전략 생성 거부, LONGFORM 거부, 기존 ko-KR 채널에 전략 추가 거부, 전략 채널 언어 변경 거부, en-US 요청의 동결 프로필, DB 우회 언어 변경 후 생성 422, 기존 스냅샷·타 채널 보존 |
| `…unavailableWorkerInstructionsWaitWithoutSpendingAttemptsAndResumeWhenRestored` | 동결 이전 프로필로 5회 열기 → 시도 0·PENDING·lease 없음·epoch 불변·교환 0·사유 INSTRUCTIONS_UNAVAILABLE. 동결본 복원 후 시도 1로 정상 시작 |
| `…changedStrategyBeforeNarrationWaitsWithoutAttemptOrDispatchAndResumesAfterRestore` | Worker 5단계 채택 후 묶음 해시 불일치 → TTS `RETRY_WAIT`·시도 0·operation 0·TTS item 0·요청 RECOVERY_REQUIRED 아님·Worker 결과 3건 보존. 복원 후 TTS 1회 SUCCEEDED, operation 1 |
| 백엔드 전체·V2-04 회귀 | §3.1 |
| 프런트 lint·typecheck·vitest·build | 통과·통과·108/108·성공 |
| OpenAPI lint·생성 타입 일치 | 통과(기존 경고 2) |

### 3.1 전체 회귀

명령: `gradlew.bat :backend:test :backend:integrationTest :backend:bootJar`(격리 MariaDB 11.8.2 127.0.0.1:3317, FFmpeg 9.1, V2-04 외부 fixture·font). BUILD SUCCESSFUL 13m25s.

| 범위 | 결과 |
|---|---|
| 단위 | 388건, 실패 0, 건너뜀 2(Linux 전용, E2E 도구). V2-04 `ProductPipelineFfmpegTest` 2/2 포함 |
| 통합 | 300건, 실패 0, 건너뜀 1(조건부 live edge). `PlanningExecutionIT` 53건(신규 3 포함), V2-04 `ProductMediaIT` 20/20 |
| bootJar | 성공 |

### 3.2 실제 앱 영어 IFNOVA Fake E2E (수정 빌드)

bootJar 앱, 격리 DB, 보호 실행기 `S:\s\app`, OFFLINE FAKE 공급자. 요청 11(채널 en-US + `ifnova`): Worker CLI 5단계 채택 → TTS → 이미지·I2V → 효과음 HOLD → UI 승인 → 렌더 재개 → QC → **SUCCEEDED**. 52.4초 1080×1920 CFR30, −16.0 LUFS, 비용 733원/3,000원, 브라우저 재생·seek 확인. 프로필에 `language=en-US`, `outputSchema=worker-output-1`, 단계별 SHA(DISCOVER `1b1f2141…`, RESEARCH `9bc47c3f…`, SCRIPT `8e166093…`, SCENES `ea5352d5…`)가 동결되었고, 실제 발행된 요청 파일 4개의 버전 `worker-instructions-6+ifnova-strategy-1`과 SHA가 동결값과 일치했다. TTS 입력 스타일은 동결된 영어 내레이션 프롬프트였다. DISCOVER 해시는 A-M01 문구 변경으로 이전(`e6deeeed…`)과 달라졌고 나머지 3개 단계는 동일하다.

## 4. 통합 시 주의사항

- **Codex `v2/05-fix`와의 충돌 가능 지점**: `ProductionExecutor.open`(세션 열기 검증 블록), `ProductionExecutor.runMediaStage`(TTS 시작 전 검사, `start()` 직전), `ExecutionMapper`(신규 `deferStep`만 추가), `MediaFlow`(신규 메서드만 추가), `PlanningExecutionIT`(파일 끝 근처에 테스트 3개와 헬퍼 추가). 기존 줄의 의미 변경은 없고 추가 위주다. Codex의 비용·공급자 수정과 합칠 때 `runMediaStage`의 시도 증가(`start`) 전후 순서를 유지해야 한다.
- 병합 순서는 검수 권고대로 V2-05 수정 제품 HEAD를 먼저 승인한 뒤, 별도 통합 브랜치에서 V2-05A·이 수정을 합치고 영어 Fake 전체 제작과 재시작·가격·lease 회귀를 다시 확인한다.
- 동결 프로필이 커졌다(단계별 지시문 4개, 요청당 약 70 KB). 프로필은 JSON(LONGTEXT) 컬럼이고 해시·불변 트리거는 그대로다.
- 운영 IFNOVA 채널 설정: 언어 `en-US`, 기본 유형 쇼츠, `realMedia.contentStrategy=ifnova`. 이 외 채널은 변경하지 않는다.

## 5. 미검증

- 실제 영어 TTS 품질·비용, 실제 Worker 대본의 전략 효과, 사용자 영상 인수(유료 승인 후).
- 독립 재검수.
