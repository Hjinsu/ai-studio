# 로컬 Worker 자동 진행 가이드 (V2-05C, fake)

2026-12-03 KST · 작성 Claude Code · 구현 기준 [V2-05C 설계](../v2/V2-05C_LOCAL_WORKER_AND_EDIT_DIRECTOR_DESIGN.md) §3-3·§4

## 1. 무엇이 바뀌었나

- **이전**: 사람이 단계마다 `java -jar backend.jar worker run --request <id>`를 실행했다. 그리고 Claude·Codex 답안 파일을 직접 만들거나 `E2eWorkerAuthorTool`로 만들었다.
- **지금**: 제작 시작에서 `v2-media-3`을 고르면 아래 단계가 사람 개입 없이 이어진다. 사람이 하는 일은 기존 검토(대본 `UNCERTAIN`, 효과음·움직임 검토 등)뿐이다.

| 순서 | 누가 | 하는 일 |
|---|---|---|
| DISCOVER·RESEARCH·SCRIPT·SCENES | 로컬 Worker → Claude(작성) → Codex(검수) | 요청 파일을 받아 두 역할을 차례로 실행하고, 결과 파일을 교환 폴더에 공개한다 |
| SELECT | 백엔드 | 기존 서버 선택 규칙 |
| 채택 | 백엔드 | 백엔드가 결과 파일을 **직접 읽어** 기존 규칙으로 한 번만 채택한다. Worker의 보고는 근거가 아니다 |
| TTS부터 QC까지 | 앱 실행기 | 기존 V2-05B 경로(가짜 공급자) |

- **이 빌드에는 fake 모드만 있다.** Claude·Codex 역할은 내장 fake CLI(`FakeCli`)가 맡는다. 실제 `claude -p`, `codex exec`, 유료 API는 실행 경로 자체가 없다. 실제 구독 CLI(L1·L2)는 설계 §3-3·§3-5의 조건과 별도 승인 뒤의 작업이다.

## 2. 켜는 방법 (개발 PC)

V2-05B fake 설정([로컬 시험 가이드](LOCAL_TEST_GUIDE.md))에 두 줄을 더한다. 기본값은 모두 OFF다.

```properties
ai-studio.local-worker.enabled=true
ai-studio.local-worker.mode=FAKE
```

| 설정 | 기본 | 뜻 |
|---|---|---|
| `ai-studio.local-worker.mode` | 없음 | `FAKE` 외의 값이면 앱이 시작하지 않는다 |
| `ai-studio.local-worker.failure-retries` | `0` | 논리 작업별 자동 장애 재시도 상한(0~3). 사용자 승인 전 운영값은 0이다(설계 §4-4 D5) |
| `ai-studio.local-worker.poll` | `PT5S` | Worker의 `claim` 주기 |
| `ai-studio.local-worker.cli-timeout` | `PT2M` | CLI 자식 하나의 시간 상한 |
| `ai-studio.local-worker.quiet` | `PT45S` | Worker가 이 시간 동안 갱신하지 않으면 그 교환을 회수한다 |
| `ai-studio.local-worker.fake-verdict` | `PASS` | fake Codex의 대본 판정. `UNCERTAIN`이면 대본이 사람 확인을 기다린다 |

- 필요한 기존 설정: `ai-studio.production.worker.exchange-root`, 앱 실행기 사용(`ai-studio.production.executor.enabled=true`), `v2-media-3` 접수(`attempt-pipeline-enabled`, `attempt-fake-suppliers`).
- 관리자·`worker run`·롤백 명령 실행 안에서는 시작하지 않는다.

## 3. 구조와 안전 경계

- **프로세스**: 백엔드가 Worker를 자식 프로세스로 시작한다(`LocalWorkerMain`). Worker에는 데이터소스·Flyway·공급자 빈·키가 없다. Worker의 환경 변수는 허용 목록(`SystemRoot`, `windir`, `TEMP`, `TMP`, `LANG`)만 새로 만든다. CLI 자식도 같은 목록만 받는다. API 키·계정·DB 변수는 전달되지 않는다.
- **루프백 API**: 관리자 웹과 다른 리스너로 `127.0.0.1`의 임의 포트를 쓴다. 1회용 시작 비밀은 Worker의 표준 입력으로만 전달하며, 비밀과 세션 키는 통신에 실리지 않는다. 모든 호출을 세션 키로 서명하고, 다음은 거부한다.
  - 다른 키, 바뀐 본문, 오래된 시각(±60초), 같거나 작은 순번(재생)
  - 다른 인스턴스, 브라우저 `Origin`, 다른 `Host`
  - 같은 비밀로 여는 두 번째 세션
- **권한**: Worker는 `claim`·`begin`·`ended`·`submitted`·`renew`·`defer`만 부를 수 있다. 원장·예약·승인·정책·다른 요청을 바꾸는 API는 없다.
- **lease**: 교환 하나를 백엔드가 기존 lease로 잡고, Worker가 갱신하는 동안 유지한다. 역할마다 시작 직전에 grant·lease·취소 여부를 다시 확인한다(`begin`).
- **fake와 실제를 섞지 않는다**: grant는 fake 공급자로 만든 `v2-media-3` 요청에만, 요청 생성과 같은 트랜잭션에서 만든다.

## 4. 상태 (`request_automation_grant`)

| 상태·사유 | 뜻 | 다음 |
|---|---|---|
| `ACTIVE` | 자동 진행 중 | — |
| `PAUSED:WORKER_FAILED` | CLI 실패·결과 검증 실패가 상한을 넘었다 | 사람이 원인을 확인한다. 자동 재실행은 없다 |
| `PAUSED:WORKER_UNCONFIRMED` | 실행 중이던 CLI의 종료를 확인하지 못했다(Worker 무응답, 백엔드 재시작) | 사람 확인. **자동 재실행하지 않는다**(설계 §4-4) |
| `PAUSED:WORKER_FILE_MISMATCH` | 요청 파일 이름·해시가 서버 값과 다르다 | 교환 폴더 변조 여부 확인 |
| `PAUSED:INSTRUCTIONS_UNAVAILABLE` | 동결 지시문을 전달할 수 없다 | 기존 V2-05B 규칙 |
| `COMPLETED` | 요청이 끝났다 | — |

- 실행 기록은 `worker_run`(역할별 `AUTHORIZED → STARTING → EXITED → PUBLISHED → ADOPTED`, 실패 시 `REJECTED`·`CANCELLED`·`UNCONFIRMED`·`SUPERSEDED`)에 남는다.
- 장애 카운터는 `worker_task.failure_no`에 남으며 줄거나 초기화되지 않는다. 상한은 요청 시작 때 동결된다.
- 기존 대본 보류(`UNCERTAIN`)·효과음·움직임 검토는 그대로 사람이 처리한다. 승인하면 자동 진행이 이어진다.

## 5. 아직 없는 것

- `PAUSED` 요청을 화면에서 재개하는 기능이 없다. 그동안은 기존 `worker run`으로 사람이 이어 갈 수 있다.
- 요청 상세 화면에 자동 진행 상태가 표시되지 않는다. 지금은 DB로 확인한다.
- CLI 자식은 `ProcessBuilder`로 실행하고 프로세스 트리를 종료한다. Windows Job Object 묶음은 실제 CLI(L1) 전에 적용한다.
- 품질 수정 루프의 교환 번호 분리(설계 §4-4, step 시도와 분리)는 하지 않았다. 지금은 기존 step 시도 상한 3을 따른다.
- 실제 구독 CLI 실행, 운영 활성화(§2-1), 구독 확인 기록(§3-5).
