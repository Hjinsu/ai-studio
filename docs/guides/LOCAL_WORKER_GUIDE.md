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

- **개발과 시험은 FAKE 모드로 진행한다.** Claude·Codex 역할은 내장 fake CLI(`FakeCli`)가 맡는다. 실제 `claude -p`, `codex exec`, 유료 API는 실행 경로 자체가 없다. 실제 구독 CLI(L1·L2)는 설계 §3-3·§3-5의 조건과 별도 승인 뒤의 작업이다.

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

## 5. Claude 최종 편집 감독 (V2-05C-IMPL2)

로컬 Worker가 맡은 요청은 RENDER에서 Claude의 최종 편집(`edit-plan-1`)을 거친다. 다른 요청은 V2-05B 렌더를 그대로 쓴다.

1. **편집 입력 측정**: RENDER가 다음을 `edit-request-1`로 만들고 `MEDIA_EDIT_PLAN_PENDING`으로 대기한다. 대기는 시도 횟수를 쓰지 않는다(채택 시 V2-05B 보류 해제와 같은 방식으로 시도를 돌려준다).
   - 실제 클립 프레임 수
   - 클립 프레임에서 측정한 행동 사건(`motion-events-1`)
   - 음원 후보
   - 승인 대본의 장면 문장
   - 편집 지침 팩(`edit-director-guidance-2`). 고정한 편집 Skill 원본에서 추출한 원칙과 출처별 고지를 담는다. `edit/manifest.json`의 파일 SHA-256과 다르면 RENDER가 보류된다(`MEDIA_EDIT_GUIDANCE`).
2. **Claude 편집**: Worker가 Claude 역할을 실행한다. Claude가 정하는 것은 다음이다.
   - 샷별 사용 구간
   - 색·프레이밍 프리셋
   - 고정된 전환의 모양
   - 사건별 효과음 후보 선택
   - 배경음과 더킹
3. **Codex 검수(IMPL8)**: Claude가 정상 종료한 뒤에만 서버가 Codex 시작을 허가한다. Codex는 계획을 고치지 않고 판정만 돌려준다.
   - 판정: `PASS`·`REVISE`·`BLOCK`, 고정 항목 9개(`NARRATION_TIMELINE`, `CUT_FRAMES`, `TRANSITIONS`, `ASSET_IDS`, `RIGHTS`, `ACTION_SOUND`, `SOUND_TIMING`, `SCHEMA`, `RENDERABLE`)의 `PASS`/`FAIL`, 지적 목록.
   - Worker는 계획을 `editResult/<작업>-<차수>-<실행 회차>.json`에, 판정을 같은 이름의 `editReview/…json`(`edit-review-1`)에 공개한다. 판정 파일에는 Worker가 계산한 계획 파일 바이트의 SHA-256, 요청·차수·입력 해시가 들어간다.
4. **검증·채택**: 백엔드가 두 파일을 직접 읽는다. 알 수 없는 필드가 하나라도 있으면 거부한다. 서버 규칙을 통과하고, Codex 판정이 이 계획 바이트·차수·입력에 묶인 완전한 `PASS`일 때만 한 번 채택한다.
   - 서버 규칙: 제시된 후보만 사용, 구간·음량·전환 규칙, 입력 해시 일치.
   - `REVISE`·`BLOCK`, 다른 계획의 판정, 판정 누락·모순은 거부다. 거부된 계획은 실패로 한 번 센다. 상한 안이면 같은 입력으로 다음 차수를 발행하고 거부 사유를 Claude에게 데이터(`feedback`)로 준다. 상한을 넘으면 사람 확인 대기가 된다. 무제한 수정 반복은 없다.
5. **렌더**: 계획의 사용 구간·프리셋·전환 모양을 V2-05B의 단일 영상 그래프에 넣는다(로컬 손실 인코딩 횟수는 그대로다). 효과음 위치는 서버가 계산한다(설계 §7-5).
   - 잘린 행동과 전환의 약한 쪽에는 효과음을 넣지 않는다.
   - 음원의 측정된 충격 샘플을 사건 프레임에 맞춘다.
   - 믹스·2단계 라우드니스(−16 LUFS)·QC는 기존 그대로다.
6. **QC**: MP4 계보의 편집 계획 해시가 현재 채택본과 같아야 통과한다. 매니페스트에 편집 계획·사건·배치·사용 음원의 권리 기록이 남는다.

**행동·재질 기반 Foley**

- 사건은 두 단계다.
  - 추정: 무슨 행동·물체·재질인지와 대략의 구간. Vision이 맡는다.
  - 측정: 클립 프레임(30fps)에서 착지가 실제로 멈춘 프레임.
  - 측정되지 않은 사건은 `UNCERTAIN`이고 효과음을 붙이지 않는다.
- 이 빌드에는 Vision 공급자가 없다. fake 제작에서는 fake 클립 공급자가 그린 행동("X drops a <물체> onto a <표면>")을 같은 설명에서 읽는다. 실제 Vision 추정은 유료 호출이라 구현하지 않았다(U5).
- 음원 특징은 라이브러리 폴더의 `sound-features-1.json`에 둔다. 음원 SHA-256을 키로 사람이 확인한 행동·재질과 확인자, 48kHz 기준 충격 샘플을 적는다. 발걸음의 재질은 바닥 재질이다. 별도 표면 제약이 있는 소리는 `surfaces`에 기록한다. `library.json`은 바꾸지 않는다.
- 후보 선택: 행동과 재질이 모두 맞는 FOLEY·SFX만 후보가 된다. 재질이 다르거나 모르는 경우는 후보가 없다. 사건당 최대 5개다.
- 기존 155개 라이브러리에는 아직 `sound-features-1.json`이 없다. 파일이 없으면 효과음 후보가 없어 Foley 없이 렌더한다. 청취·측정한 특징 파일 작성은 별도 작업이다(설계 §6-3).

## 6. 보류·재개 화면

- 요청 상세의 "자동 진행 (로컬 Worker)" 카드에 다음을 보여 준다.
  - 상태, 보류 사유, 진행 중 교환
  - 작업별 실패 횟수·자동 한도·사람 승인 횟수
  - 최근 실행 기록, 최종 편집 차수
- 재개(`POST /api/v1/production-requests/{id}/automation/resume`)는 다음 규칙을 따른다.
  - `PAUSED`이고 진행 중 교환이 없을 때만 가능하다.
  - 버전이 다르면 409다.
  - 한도에 도달한 작업에 한 번의 실행을 더 허락할 뿐 실패 횟수는 줄이지 않는다.
  - `WORKER_UNCONFIRMED`·`WORKER_FILE_MISMATCH`는 "이전 실행이 끝났음을 확인" 체크가 있어야 한다.
  - 재개할 수 없으면 사유를 보여 주고 버튼을 숨긴다.
  - 감사 기록 `LOCAL_WORKER_RESUME`가 남는다.
- 배치할 수 없는 중요 효과음은 요청 상세의 기존 제작 보류 카드에서 **효과음 생략** 또는 제작 종료로 판단한다. 생략 결정은 그 EditPlan과 해당 생략 항목에만 적용된다.

## 7. 실제 구독 CLI 보호 장치

- **Windows Job Object**: CLI 자식은 일시정지 상태로 생성되며 생성 시점부터 Job에 들어간다(메모리 2 GiB, KILL_ON_JOB_CLOSE). 환경 블록은 허용 목록만이고, 입출력은 작업 폴더 파일이다. 시간 초과·취소·출력 상한이면 Job 전체를 종료한다. Job이 비었는지 확인하지 못하면 `UNCONFIRMED`로 보고하고, 요청은 `PAUSED:WORKER_UNCONFIRMED`가 되어 자동으로 다시 실행하지 않는다.
- **실제 모드 조건**(`ai-studio.local-worker.mode=REAL`): 다음을 모두 판정하고, 하나라도 없으면 REAL 자식 시작을 대기한다.
  - 실제 실행기 존재
  - 사용자 승인 스위치
  - DB 환경 `PRODUCTION`과 설치 ID 일치
  - 이 PC 계정의 DPAPI로 보호된 활성화 비밀의 해시와 유효한 등록의 일치
  - 이번 기동의 시작 확인
  - Claude·Codex 구독 확인 기록(사용 크레딧 OFF, 자동 충전 OFF, 키 없음, Codex 잔액 0, 설치된 CLI 해시)
  - 금지 환경 변수 없음
  - 절대 경로의 Claude 실행 파일·Codex 진입점·Node 런타임 해시 고정(`cli.claude-*`, `cli.codex-*`, `cli.codex-node-*`)
- REAL 실행 경로는 기본 비활성이며 운영 환경·기동·실행 정책·요청 승인 조건을 모두 검증한다. 집 PC 절차는 [운영 PC 가이드](OPERATING_WORKER_HOME_PC.md)를 따른다.

## 8. Nano 이미지 청구 증거 소속 불일치 복구

IMAGE 단계가 `EFFECT_PROOF_UNOWNED`이면 해당 operation은 UNKNOWN이며 예약은 유지된다. 관리자는 조회 권한으로 제작 요청 ID, 소속 operation ID, 현재 시도의 공급자 job ID, 기존 미디어 증거 SHA-256을 확인한다.

```sql
SELECT o.id AS operation_id, o.provider_request_id, i.execution_proof_sha256
FROM provider_operation o
JOIN production_step s ON s.id = o.production_step_id AND s.production_request_id = o.production_request_id
JOIN production_media_item i ON i.operation_id = o.id AND i.production_request_id = o.production_request_id
WHERE o.production_request_id = ?
  AND s.last_error_code = 'EFFECT_PROOF_UNOWNED'
  AND o.status = 'UNKNOWN';
```

`POST /api/v1/production-requests/{id}/operations/{operationId}/charge-verification`에 관리자 세션 쿠키, CSRF 토큰, Idempotency-Key를 사용한다. 본문은 `storedProofSha256`, `providerRequestId`, `reason`이다. 204는 검증된 청구 금액으로 `EXECUTED_FAILED`가 확정됐거나 이미 확정한 결과가 재생됐다는 뜻이다. 409는 주체 불일치, 해당하지 않는 상태, 키 충돌, 확인 가능한 단일 청구 행 부재 또는 예약 한도 초과를 뜻한다.

정산은 최초 복구 기한 전후 모두 파일을 채택하지 않고 기존 증거와 기한을 보존한다. 다음 실행기 순회에서 확정 영수증을 적용하며, 추가 지출이 필요한 재시도는 기존 사람 승인 절차를 따른다.

## 9. 아직 없는 것

- 실제 Vision 행동 추정(유료), 기존 155개 음원의 `sound-features-1.json`(청취·측정)
- 실제 구독 실행과 운영 활성화 검증, 구독 확인 입력 화면
- 품질 수정 루프의 교환 번호 분리(설계 §4-4). 지금은 기존 step 시도 상한 3을 따른다.
- 비용 화면의 "구독 실행은 원장 미기록" 구분 표시

## V2-05C-IMPL7 집 PC 운영

실제 운영 등록 및 운영 환경과 분리한 회사 PC의 승인된 일회성 실제 제작 시험은 [최초 실제 제작 및 운영 Worker 가이드](OPERATING_WORKER_HOME_PC.md)를 따른다. 이 문서의 실행 예시는 FAKE 및 격리 시험용이다.

## Skill 지침 팩 (IMPL8)

외부 Skill은 설치·실행하지 않는다. 고정한 원본에서 필요한 지침만 추출한 AI Studio 지침 팩을 앱에 넣는다(ADR-082, V2-05C W3).

| 팩 | 쓰는 곳 | 원본(커밋) | 파일 |
|---|---|---|---|
| `yt-agent-guidance-1+a2feb21` | 새 `v2-media-3` 요청의 SCRIPT 동결 지시문(채널 전략 아래) | Jakeschincariol/youtube-agent-skill `a2feb2104981…` v1.0.0, MIT | `content-intelligence/youtube-agent/` |
| `edit-director-guidance-2` | 편집 요청 | iamaanahmad/agents-video-editing-skills `981466bd…`, agenticluke/claude-skill-video-editing-plus `51d66619…`, MIT | `edit/` |

- `manifest.json`에 원본 저장소, 전체 커밋, 원본 파일 경로와 전체 git blob, 라이선스, 추출하지 않은 내용, 번들 파일의 SHA-256(LF 정규화 UTF-8)을 적는다. 하나라도 다르거나 고지(`NOTICE*`)가 없으면 쓰지 않는다.
  - SCRIPT: 요청 생성이 거부된다(`WORKER_GUIDANCE_INTEGRITY`).
  - 편집: RENDER가 보류된다(`MEDIA_EDIT_GUIDANCE`).
- 지침을 바꾸면 버전을 올리고 manifest를 다시 만든다. 이미 만든 요청은 동결된 지시문을 그대로 쓴다.
- Worker는 요청 파일의 `instructions`·`guidance`가 함께 적힌 SHA-256과 다르면 CLI를 실행하지 않는다(`REQUEST_FILE_MISMATCH`).
- yt-package·yt-seo(METADATA 게시 자료)는 고정만 하고 추출하지 않았다.
