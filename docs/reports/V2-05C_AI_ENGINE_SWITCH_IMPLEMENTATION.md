# V2-05C Claude/Codex 자동 전환 구현

2026-12-08 KST · 기준 `eae0d97`(PR #20, Skill V2) · 브랜치 `feat/v2-05c-ai-engine-switch` · 구현 Claude Code
사용자 승인: 2026-12-08 「공통 Skill V2 및 AI 자동 전환 구현 승인」의 계약 변경 다섯 가지(AI별 실행 조건, 실행 모드와 AI별 승인 범위, 같은 AI의 작성·검수 허용, 운영자 사용 불가 선언에 따른 전환, 신규 마이그레이션)

## 설계 요약

Worker의 두 자리는 그대로 둔다. `worker_run.role`의 `CLAUDE`는 작성 자리, `CODEX`는 검수 자리다. 자리를 실제로 실행한 AI는 새 열 `worker_run.engine`에 따로 기록한다.

- 기존 행은 바꾸지 않는다. `engine`이 NULL이면 V28 이전 실행이며, 그 자리의 AI가 실행한 것이다.
- 전문가 역할(작성·검수)은 자리가 정하고, 실행 AI는 기록만 다르다.
- Skill 본문은 단계와 자리로만 정해진다. 따라서 Claude와 Codex는 같은 자리에서 같은 바이트를 받는다. 예외는 Claude가 실행하는 SCRIPT 검수다. 이 경우 `reviewer`를 `claude`로 쓰라는 한 줄이 더해진다.

AI 선택은 자리가 시작되는 순간(`begin`)에 한 번 한다. 선택한 AI는 `AUTHORIZED→STARTING` 전이와 같은 문장으로 기록한다. 이 선택 지점이 안전한 전환 경계다.

- 작성이 끝난 뒤 검수 전에 AI가 바뀌어도 이미 끝난 작성은 그대로 둔다.
- 이미 시작된 자식 프로세스는 건드리지 않는다.
- 교환을 열 때(`offer`)에는 두 자리를 모두 실행할 AI가 있는지 확인한다. 없으면 요청을 가져가지 않는다. 요청은 일시정지 없이 대기하고, AI가 하나 복구되면 다음 poll에서 이어간다.

| 모드 | 작성 자리 | 검수 자리 |
|---|---|---|
| AUTO(신규 기본) | Claude → 불가 시 Codex | Codex → 불가 시 Claude |
| HYBRID(V27 이전 요청) | Claude만 | Codex만 |
| CLAUDE_ONLY | Claude | Claude |
| CODEX_ONLY | Codex | Codex |

어떤 AI를 쓸 수 있으려면 다음을 모두 만족해야 한다.

1. `ai_engine_status`가 사용 가능이다. 사용 불가라도 재설정 시각이 지났으면 다음 실행에서 다시 확인한다.
2. 모드가 그 AI를 허용한다.
3. 그 AI가 작업을 할 수 있다. Vision은 Codex만 가능하다.
4. REAL 실행이면 사람이 그 AI를 승인했고, 그 AI 자신의 구독 확인과 CLI pin이 유효하다.

## 변경 사항

| 영역 | 내용 |
|---|---|
| [V28](../../backend/src/main/resources/db/migration/V28__ai_engine_switch.sql) | 아래 "V28 마이그레이션" 참조. 기존 행의 값은 바꾸지 않는다 |
| [운영 앱 권한](../../infra/mariadb/prod-app-grants.sql) | V28 열·테이블의 최소 권한(SELECT, 필요한 열 UPDATE). DELETE·DDL 없음. 회사 PC 설치 시 V28 적용 뒤 이 권한을 함께 반영해야 한다 |
| [`AiEngines`](../../backend/src/main/java/com/aistudio/production/localworker/AiEngines.java) | 모드별 선호 순서, 능력, 선택(순수 함수). 상태 조회. 운영자 선언·복구, 기본 모드, 요청별 모드(낙관적 버전 + 감사). 문서화된 사용 한도 기록 |
| [`AiEngineController`](../../backend/src/main/java/com/aistudio/production/localworker/AiEngineController.java) | `GET /api/v1/operating-worker/ai-engines`, `POST …/default-mode`, `POST …/{engine}/unavailable`, `POST …/{engine}/available`, `POST …/requests/{id}/mode`. 변경은 관리자만 할 수 있다 |
| [`LocalWorkerHub`](../../backend/src/main/java/com/aistudio/production/localworker/LocalWorkerHub.java) | `start`: 자리 시작 시 AI를 선택·기록하고 Worker에 알린다. `offer`·`open`: 모든 자리에 실행 가능한 AI가 있어야 교환을 연다. `USAGE_LIMIT` 종료는 실패로 세지 않는다. AI를 사용 불가로 두고, 교환을 끝내고, 다음 교환에서 다른 AI를 쓴다. 편집 거절 사유에 실제 검수 AI를 표시한다 |
| [`RealCliGate`](../../backend/src/main/java/com/aistudio/production/localworker/RealCliGate.java) | `SUBSCRIPTION_*`와 `CLI_PINNED_CLAUDE`·`CLI_PINNED_CODEX`(Codex 실행 파일 + Node)를 AI별로 판단한다. 공통 조건이 하나라도 어긋나면 두 AI 모두 막는다. `allowed()`는 공통 조건과 AI 하나 이상 준비를 뜻한다 |
| [`RealWorkerApprovals`](../../backend/src/main/java/com/aistudio/production/localworker/RealWorkerApprovals.java) | 아래 "AI별 승인" 참조 |
| [`SubscriptionCli`](../../backend/src/main/java/com/aistudio/localworker/SubscriptionCli.java) | 실행 파일, 고정 플래그, 출력 해석은 AI로 정하고 지시문은 자리로 정한다. 필요한 pin만 검사한다. 사용 한도 감지(아래). Vision을 Claude로 실행하지 않는다 |
| [`LocalWorkerMain`](../../backend/src/main/java/com/aistudio/localworker/LocalWorkerMain.java) | `begin` 응답의 `engine`을 실행기에 넘긴다. V28 이전 서버는 `engine`을 보내지 않으므로 그 자리의 AI로 실행한다 |
| [`ScriptVerdict`](../../backend/src/main/java/com/aistudio/production/script/ScriptVerdict.java), [`WorkerStageAdoption`](../../backend/src/main/java/com/aistudio/production/execution/WorkerStageAdoption.java) | 대본 검수 발급자를 `worker_run`의 실제 검수 AI(`codex`/`claude`)로 정한다. 기록이 없는 교환(사용자 실행 Worker)은 기존대로 `codex`다. 검수 기준과 점수 규칙은 바꾸지 않았다 |
| [`LocalWorkerAutomation`](../../backend/src/main/java/com/aistudio/production/localworker/LocalWorkerAutomation.java) | 요청 자동화 조회에 `engineMode`와 실행별 `engine`을 추가했다 |
| [OpenAPI](../../docs/api/openapi.yaml), 생성 타입 | 위 API, `engines`, `engineMode`, `engine` |
| [`AiEnginesCard`](../../frontend/src/pages/AiEnginesCard.tsx) | 운영 Worker 화면의 「AI 실행」 카드. 새 요청 모드, AI별 상태·사유·재설정 시각·메모, 사용 불가 표시(확인 대화상자), 복구. 공통 컴포넌트와 토큰만 쓴다 |
| [`ProductionAutomation`](../../frontend/src/pages/ProductionAutomation.tsx) | 실행 목록을 "작성/검수 (실제 AI 실행)"으로 표시한다 |

### V28 마이그레이션

- `worker_run.engine`: NULL 가능. CHECK로 값은 CLAUDE와 CODEX만 허용한다.
- `exit_class`: `USAGE_LIMIT`를 허용한다.
- `request_automation_grant.engine_mode`: 기존 행은 기본값 `HYBRID`다. 신규 grant는 `ai_engine_setting.default_mode`를 쓰며 초기값은 `AUTO`다.
- `worker_automation_feature.engines`: NULL은 V25의 "둘 다" 승인이다.
- 신규 테이블: `ai_engine_status`(두 행 모두 AVAILABLE), `ai_engine_setting`.

### AI별 승인

- 승인한 AI 목록 `engines`를 정책에 저장하고 정책 hash claims에 넣는다.
- `engines`가 NULL인 V25 승인은 claims가 그대로이므로 기존 hash가 유지된다.
- 승인하려는 AI는 지금 준비되어 있어야 한다.
- `engineUsable(engine)` = 승인 여부 + 그 AI의 준비 여부.
- 실행 감사에 실제 AI를 남긴다.

## 안전 계약 유지

다음 사항은 그대로다.

- 비용 예약·정산
- 공급자 경계
- 승인 버전
- L1 단일 실행 바인딩
- UNCONFIRMED 격리
- 재시작 복구
- MYBOX 조건
- 프롬프트 동결과 SHA

유료 미디어 단계는 Worker AI와 무관한 서버 공급자 경로이므로, AI를 전환해도 다시 호출되지 않는다. 시험은 이 경로에서 `provider_operation` 0건을 확인한다.

사용 한도를 이유로 다른 계정, 크레딧 구매, 유료 LLM API로 전환하는 경로는 없다. 금지 환경변수 검사(`NO_API_KEYS`)는 공통 조건으로 남겨 두 AI 모두 막는다.

같은 AI가 검수할 때도 기존과 같은 새 프로세스로 실행한다. 지시문, 초안 데이터, 검수 계약도 기존과 같다.

- Claude: `--no-session-persistence --restricted --tools ""`, 빈 MCP 구성
- Codex: `--ephemeral --sandbox read-only`

작성 대화는 넘기지 않는다. 검수 기준과 서버 판정은 바뀌지 않았다. 같은 AI가 검수했는지 다른 AI가 검수했는지는 두 자리의 `engine`으로 구분한다.

실패한 검수(REVISE·BLOCK·검증 실패)는 기존 실패 규칙을 그대로 따른다. AI 전환은 실패로 세지 않는 경로를 하나만 더한다. 문서화된 사용 한도 응답으로 내용이 없을 때다.

사용 한도로 판단하는 경우는 Claude CLI가 정상 종료하면서 결과 JSON이 `is_error: true`이고, 본문이 문서에 나온 "You've hit your … limit" 형식일 때뿐이다(Claude Code errors 문서).

- 실패 종료, 그 밖의 오류 문구, 네트워크·인증·출력·검수 실패는 모두 일반 실패다.
- Codex는 `exec --json`의 사용 한도 이벤트 형식이 문서화되어 있지 않다. 따라서 Codex 사용 한도는 운영자가 사용 불가로 선언해 처리한다.

## 시험

| 시험 | 결과(로컬) |
|---|---|
| `AiEnginesTest`(3) | 모드별 선택: 둘 다/Claude만/Codex만/둘 다 불가, 고정 모드, Vision 능력 |
| `SubscriptionCliTest`(12, 신규 2) | AI별 실행 파일과 자리별 지시문, 4가지 조합, 알 수 없는 AI·자리, Claude Vision 거부. 문서화된 한도 문구만 `USAGE_LIMIT`. AI별 pin(Node 변경은 Codex만 차단). 같은 자리는 AI와 무관하게 같은 바이트(Claude SCRIPT 검수의 한 줄 제외). v1 머리말 SHA 13개 유지 |
| `RealCliGateTest`(5) | AI별 조건, 공통 조건은 둘 다 차단 |
| `MigrationConventionTest`, `ExpertPromptsTest`, `LocalWorkerServerTest`, `EditReviewTest`, `OpenApiContractTest`, `ProductionAutomation.test.tsx` | 통과 |
| 프런트 `tsc`, `eslint`, `vitest`(117), Playwright `operating-worker.spec.ts`(라이트·다크·390px) | 통과 |
| 전체 `:backend:test`(통합 제외) | 585개 중 실패 0, 건너뜀 12(기존과 같은 OS·Docker 조건) |
| `AiEngineSwitchIT`(신규, 2) | CI 대상. 이 PC에는 Docker가 없어 실행하지 못했다 |
| `DatabaseUpgradeIT`(V27→V28 신규 1, 횟수 갱신), `DatabaseBootstrapIT`, `ContentUpgradeIT` | CI 대상. 이 PC에는 Docker가 없어 실행하지 못했다 |

`AiEngineSwitchIT`가 다루는 시나리오는 다음과 같다.

- 혼합 실행
- Codex 불가 시 Claude가 작성·검수
- 둘 다 불가 시 가져가지 않음(일시정지·실행 기록 없음)
- 복구 후 같은 요청 계속
- 작성 후 검수 전 전환
- Claude 사용 한도: 실패 0, 다음 교환은 Codex
- 재설정 시각 경과 후 재확인
- HYBRID 대기와 요청별 모드 변경
- 기본 모드는 신규 요청에만 적용
- 관리자 권한
- REAL에서 Claude만 승인하면 Codex가 준비되어도 쓰지 않음
- 정책 hash에 AI 목록 포함(V25 hash와 구분)
- 감사에 실제 AI 기록
- 유료 공급자 호출 0건

## 미검증·미구현

- **통합 시험은 CI에서만 실행된다.** 이 PC에 Docker가 없어 Testcontainers 시험(`AiEngineSwitchIT`, `DatabaseUpgradeIT` V27→V28 등)을 로컬에서 실행하지 못했다.
- **Claude Vision은 미지원으로 둔다.** Claude CLI로 이미지 첨부를 검수하는 경로는 검증하지 않았다. CLAUDE_ONLY 모드이거나 Codex를 쓸 수 없으면 Vision 작업은 대기한다.
- **Claude 사용 한도 감지는 CLI가 정상 종료한 경우에만 동작한다.** 현재 실행기는 실패 종료 시 출력을 버리고, `-p` 모드에서 한도에 걸렸을 때의 종료 코드·형식도 문서화되어 있지 않다. 이 경우는 일반 실패로 남고, 운영자가 사용 불가로 선언해야 한다. 재설정 시각은 문구에서 해석하지 않는다.
- **Codex 사용 한도는 자동으로 감지하지 않는다.** 공식 신호가 없어 운영자 선언에 의존한다.
- **L1 단일 실행 grant에는 제약이 있다.** 첫 실행이 사용 한도로 끝나면 바인딩된 단일 실행이 소진된다. 다른 AI로 다시 하려면 새 단일 실행 승인이 필요하다(fail-closed).
- **검수 자리가 사용 한도로 끝나면 작성 결과를 쓰지 않는다.** 작성 실행은 `SUPERSEDED`로 남겨 미확인 채택으로 오인되지 않게 하고, 다음 교환에서 작성부터 다시 한다. 유료 호출은 없다.
- **실제 Worker, 구독 CLI, 모델 호출은 하지 않았다.** REAL 활성화와 유료 지출은 별도 승인 대상이다.
- **기존 결함 하나는 변경 범위 밖이라 그대로 두었다.** `WorkerEnvelopes.request`가 `Map.of`를 써서 키 순서가 JVM 실행마다 바뀐다.
