# V2-05A 잔여 검수 결함 최종 수정 보고서

**IMPLEMENTED · 재검수 대기** · 2026-12-01 KST · 담당 Claude Code · 브랜치 `v2/05a-fix`

- 기준 제품: `5734708dcbeb26d5fb79c878cfe8999aaf02a13e`
- 독립 재검수: `e9e44949a4cdc035efe5ae6b415642d14e1f9271`([V2-05A_FIX_CODEX_REVIEW.md](../reviews/V2-05A_FIX_CODEX_REVIEW.md))
- 1차 수정 보고: [V2-05A_FIX_REPORT.md](V2-05A_FIX_REPORT.md)

## 범위

- 이번 수정 대상은 OPEN으로 남은 A-H01, A-H03, A-M02뿐이다. A-H02, A-M01, A-L01은 CLOSED이며 다시 설계하지 않았다.
- MASTER PROMPT 원문, migration, OpenAPI는 변경하지 않았다. 신규 기능도 추가하지 않았다.
- 다음 브랜치는 변경하지 않았다: `v2/05-product`, `v2/05-content-strategy`, Codex의 `v2/05-fix`.
- 실제 유료 API, 운영 DB, 무인 Worker, 업로드, main/integration 병합은 수행하지 않았다.

## 1. 결함별 처리와 증거

### A-H01 / A-M02 · 기존 제작 경로의 정책 우회

**재현 조건**(Codex):

- en-US 전략 채널에서 `pipelineVersion`을 생략한 LONGFORM 요청(`v2-fixed-1`)이 생성됐다.
- 채널 언어를 DB에서 ko-KR로 바꾼 뒤 기존 SHORTS 요청이 생성되었고, 그 DISCOVER 언어가 ko-KR였다.

**원인**: `ProductionRequestService.create`가 전략 정책 검증을 `if (real)`(v2-media-2) 안에서만 수행했다.

**수정**:

- 검증 위치를 옮겼다. 채널 활성 확인 직후, 예산 정책 조회와 요청 INSERT 이전에 모든 신규 요청에 대해 `ChannelMediaOptions.requireCompatible(options, channel.language(), type)`을 한 번 수행한다.
- 적용 경로: `v2-fixed-1`, `v2-discovery-*`, `v2-media-1`, `v2-media-2`.
- 신규 요청의 유일한 생성 경로가 `POST /api/v1/production-requests` → `ProductionRequestService.create`임을 확인했다. UI, API, 내부 호출이 모두 이 경계를 지나며, 같은 공통 검증 함수를 쓴다.
- 채널 저장 검증(생성, 설정 개정, 언어 변경)은 1차 수정 그대로다.

**보존한 동작**:

- 멱등 재생은 검증 이전에 저장된 요청을 그대로 반환한다.
- 기존 요청의 동결 언어와 설정은 변경하지 않는다.
- 전략이 없는 채널은 언어, 형식, 경로가 모두 그대로다.

**증거**: `PlanningExecutionIT.ifnovaPolicyAppliesToEveryNewRequestPathAndKeepsStoredRequests`(격리 MariaDB)

| 단언 | 결과 |
|---|---|
| en-US 전략 채널에서 LONGFORM + 기존 경로 요청 | 422 `POLICY_VIOLATION`, 요청 0건 |
| en-US SHORTS 요청(기존 경로, v2-media-2) | 생성됨, DISCOVER 언어 `en-US` |
| DB에서 채널 언어를 ko-KR로 변경한 뒤 SHORTS 요청(기존 경로, 소재 옵션 포함, v2-media-2)과 LONGFORM 요청 | 전부 422, 요청 수 변화 없음, en-US가 아닌 DISCOVER 0건 |
| 언어 변경 이전에 저장된 요청의 멱등 재생 | 200, 같은 ID, 저장 언어 유지 |
| 전략 없는 ko-KR 채널 | SHORTS, LONGFORM 모두 201 |

기존 `ifnovaChannelsAndRequestsRequireEnglishUsOnTheServer`(v2-media-2 검증, 채널 저장 거부)도 그대로 통과한다.

**숏폼 정책**:

- 고정 전략 채널(IFNOVA)은 서버가 SHORTS만 허용한다.
- 전략 없는 기존 채널의 LONGFORM 경로는 호환성 보존 지시에 따라 코드로 막지 않았다. 따라서 "모든 채널의 향후 신규 콘텐츠는 숏폼" 원칙은 운영 범위(운영 채널은 IFNOVA 하나)로 유지된다.
- 전체 채널에 서버 차단을 적용하려면 기존 LONGFORM 회귀와 V2-02/V2-04 계약을 바꾸는 설계 변경이 필요하다. 사용자 승인 대상이라 이번에는 반영하지 않았다(DECISIONS 제안 후보).

### A-H03 · 신규 TTS 발송 전 검증 누락

**재현 조건 1**(Codex): Worker는 `WORKER_INSTRUCTIONS_UNSUPPORTED`로 대기하는데, `schema=2`인 동결 프로필에서 TTS 시도 1회, operation 1건, TTS 성공이 발생했다.

**재현 조건 2**(Codex, 정적): TTS 시작 직후 중단되어 step이 RUNNING이고 item·operation이 없을 때, 복구 경로가 사전 검증을 생략했다. 이후 `freeze` 안의 불일치가 `MEDIA_INTERRUPTED` RECOVERY_REQUIRED로 잘못 분류됐다.

**수정**:

- **`FrozenPrompts.supported`**: 이 앱이 아는 동결 형식(`schema == 1`)만 사용한다.
- **`MediaFlow.narrationUnavailable`**: TTS item이 없을 때만 검사하며, 판정은 다음과 같다.

  | 상태 | 판정 |
  |---|---|
  | 동결 프롬프트 있음, 미지원 형식 | `MEDIA_PROMPTS_UNSUPPORTED` |
  | 동결 이전 요청, 전략 묶음 해시 불일치 | `MEDIA_STRATEGY_CHANGED`(기존) |
  | 그 외 | 통과 |

- **`ProductionExecutor.runMediaStage`**: 사전 검증 조건을 `!recover`에서 `!recoveryOnly`로 바꿨다. 최초 실행과 중단 후 복구 모두에서 `start`(시도 증가), `freeze`(item 동결), 비용 예약, 발송 이전에 같은 검증을 적용한다. 취소 중이거나 준비가 안 된 복구 전용 실행은 기존대로 비용 복구만 한다.
- **`ExecutionMapper.deferStep`**: 해당 step에 `production_media_item`과 `provider_operation`이 모두 없을 때만 대기를 기록한다. fencing은 기존 `fenced()` 트랜잭션을 쓴다.

  | step 상태 | 대기 처리 |
  |---|---|
  | PENDING, RETRY_WAIT | RETRY_WAIT로 대기 |
  | 중단된 RUNNING, RECOVERY_REQUIRED | 상태와 시도 수를 유지한 채 `last_error_code`와 `retry_at`만 기록 |

  복구 가능한 상태가 유지되므로 원인이 해소되면 기존 복구 경로로 증가 없이 재개한다. lease는 해제된다.
- **`RealItemInputs.narrationStyle`**: 미지원 형식이면 `MEDIA_PROMPTS_UNSUPPORTED`로 차단한다(2차 방어).
- **화면**: 단계 오류 문구에 `MEDIA_STRATEGY_CHANGED`와 `MEDIA_PROMPTS_UNSUPPORTED`를 추가했다. Worker 단계의 `INSTRUCTIONS_UNAVAILABLE` 대기 사유는 그대로다.

**증거**(격리 MariaDB):

- **`unsupportedFrozenPromptsNeverDispatchNarrationAndResumeOnceRestored`**: Codex 재현 1과 같은 형태의 `schema=2` 프로필을 사용했다.
  - 실행기 3회: TTS RETRY_WAIT, `MEDIA_PROMPTS_UNSUPPORTED`, 시도 0, operation 0, TTS item 0, `budget_reservation` 증가 0, lease 해제, 요청 RECOVERY_REQUIRED 아님.
  - 지원 형식 복원 후: TTS SUCCEEDED, 시도 1, operation 1(단일 발송).
- **`narrationInterruptedBeforeFreezingIsRecheckedOnRecoveryAndKeepsItsAttempt`**(전략 변경과 미지원 형식, 2건):
  - 조건: TTS RUNNING, 시도 1, item·operation 없음(재현 2).
  - 재시작 후: 상태 RUNNING 유지, 시도 1 유지, 해당 사유 코드, `retry_at` 설정, operation·item·예약 증가 0, 요청 RECOVERY_REQUIRED 아님(`MEDIA_INTERRUPTED` 오분류 없음), 재확인 시각 전에는 claim 0.
  - 원인 복원 후: SUCCEEDED, 시도 1(중단 시도를 이어 씀), operation 1, item 1.
  - 동결·발송 이후 프로필을 미지원 형식으로 바꿔도 `narrationUnavailable`은 null이고, `deferStep`은 0행이다. 기존 작업의 복구는 차단되지 않는다.
- **`changedStrategyBeforeNarrationWaitsWithoutAttemptOrDispatchAndResumesAfterRestore`**: 기존 회귀이며 공통 준비 헬퍼로 정리한 뒤 그대로 통과한다.

## 2. 공급자 복구 경계(§3)

- 사전 검증은 **신규 TTS 입력 동결과 신규 발송**에만 적용한다. 판정 기준은 영속화된 TTS item과 operation의 존재 여부다. 기준이 이것뿐이라 조회·정산에는 소급하지 않는다.
  - item이 하나라도 있으면 검증을 건너뛰고, 기존 동결 입력과 operation 계보로만 복구한다.
  - IMAGE·I2V의 접수 작업 복구, 취소 복구(`recoverCosts`), 원장 정산 경로는 변경하지 않았다.
- UNKNOWN operation은 기존대로 격리와 예약 유지이며, 자동 재발송 경로는 추가하지 않았다.
- 동결된 공급자 모드와 operation 귀속(V17 `production_provider_binding`)은 Codex `v2/05-fix`의 계약이다. 통합 후에도 아래 순서가 보존되어야 한다.

## 3. 통합 시 실행 순서와 충돌 파일

`git merge-tree --write-tree --name-only 2bf0efa <이 브랜치 최종 SHA>`(읽기 전용) 결과, 내용 충돌은 다음 3개 파일이다.

| 파일 | 해결 기준 |
|---|---|
| `.github/workflows/ci.yml` | push 대상 `v2/05-fix`, `v2/05a-fix`를 모두 유지 |
| `ProductionRequestService.java` | 요청 생성 트랜잭션 순서: ① 멱등 재생 → ② 채널 활성 → ③ **전략 정책 검증(모든 경로)** → ④ 예산 정책 → ⑤ INSERT → ⑥ 프로필에 `supplierMode`(V2-05)와 `prompts`·전략 해시(V2-05A)를 함께 동결 |
| `RealMediaProfile.java` | `supplierMode`와 `contentStrategy`·`contentStrategySha256`·`prompts`를 모두 보존. `withPrompts`가 `supplierMode`를 유지하는지 확인 |

자동 병합되지만 의미 확인이 필요한 파일은 `ProductionExecutor`, `ExecutionMapper`, `MediaFlow`, `PlanningExecutionIT`다. `runMediaStage`의 실행 순서는 다음과 같아야 한다.

1. 복구 전용 판정(`recoveryOnly`: 취소 또는 준비 안 됨)
2. **V2-05A 신규 TTS 사전 검증**(TTS item·operation 없음 + 복구 전용 아님) → 실패 시 `deferStep` 후 lease 해제(시도, 예약, 발송 0)
3. `start`(시도 증가) → `freeze`(item 동결)
4. 취소면 `recoverCosts`. V2-05의 취소 job 증거 조회와 정산은 원래 모드 귀속과 원장으로 수행한다.
5. 일반 실행 `MediaFlow.run`. V2-05의 모드 불일치 확인과 `MEDIA_SUPPLIER_MODE_MISMATCH`/`UNVERIFIED`가 여기서 동작한다. 이후 비용 예약과 발송이 진행된다.

추가 확인 사항:

- `ExecutionMapper.nextClaimable`의 HOLD 목록(V2-05의 `MEDIA_SUBJECT_MOTION_REVIEW_REQUIRED`)과 이 브랜치의 `deferStep` 변경은 다른 구문이라 둘 다 유지한다.
- `PlanningExecutionIT`의 `legacy`, `unsupportedPrompts` 헬퍼는 `RealMediaProfile` 생성자를 직접 호출한다. 통합 시 `supplierMode` 인자를 원본 프로필 값으로 넘기도록 조정해야 한다.

통합 후보에서 다시 검증할 항목:

- 신규 TTS 미지원 형식과 시작 직후 중단
- 동결은 됐으나 미발송인 상태
- 원래 모드의 접수 작업에 대한 전략 변경, 취소, 견적 만료
- Fake→Real 전환 시 발송·조회 0회
- 기존 원장과 자산 보존

## 4. 테스트

| 항목 | 결과 |
|---|---|
| `PlanningExecutionIT` 전체(격리 MariaDB 11.8.2, 127.0.0.1:3317) | 57건, 실패 0, 건너뜀 1(조건부 live edge). 신규 4건(A-H01 1, A-H03 3) 포함 |
| 변경 패키지 단위(`worker.*`, `media.product.*`, `execution.*`) | 통과 |
| 프런트 lint, typecheck, vitest | 통과, 통과, 108/108 |
| 백엔드 전체 회귀 | §4.1 |
| CI, Gitleaks, diff 검사 | §4.2 |

### 4.1 전체 회귀

환경: 격리 MariaDB 11.8.2(127.0.0.1:3317, 임시 데이터 폴더), FFmpeg 9.1, Windows 보호 실행기(16 GiB 전용 `S:`, 실행마다 새 scratch 폴더), V2-04 인수 fixture와 권리 확인 폰트.

| 범위 | 결과 |
|---|---|
| 단위 `:backend:test --rerun-tasks` | 388건, 실패 0, 건너뜀 4(Linux 전용, E2E 도구 등) |
| 통합 `:backend:integrationTest --rerun-tasks` | 304건 실행. `ProductMediaIT`를 뺀 284건은 실패 0, 건너뜀 1(조건부 live edge) |
| `ProductMediaIT` 재실행 | 20/20 통과 |
| bootJar | 성공 |

실행 중 실패와 원인. 모두 환경 설정 문제이고 제품 코드와 무관하다.

| 실패 | 원인 | 조치 |
|---|---|---|
| 1차: `RealComposerFfmpegTest` 1건, FFmpeg 종료 코드 −17(`EEXIST`) | 재사용한 scratch 폴더에 이전 실행 파일이 남아 있었다 | 새 폴더에서 4/4 통과 |
| 2차: `ProductMediaIT` 초기화 실패 | V2-04 fixture 경로 환경변수 누락 | 경로 지정 |
| 3차: `ProductMediaIT` 5건, SUBTITLE `MEDIA_RIGHTS_INCOMPLETE` | 권리 카탈로그에 없는 시스템 폰트를 지정했다 | 인수 폰트로 20/20 통과 |

### 4.2 CI · 비밀정보 · diff

- **CI**: 수정 커밋을 포함한 `7c3018071f75816b964d3d39a2c731674cb6d63b`에서 run [`46450912457`](https://github.com/Hjinsu/ai-studio/actions/runs/46450912457)이 7/7 성공했다(Linux 단위·통합, Windows 백엔드, 프런트 2개, Edge E2E, OpenAPI, Gitleaks). 이 보고서 갱신 커밋은 문서만 변경한다.
- **Gitleaks**: 로컬에서 `gitleaks git --redact --log-opts "e9e4494..HEAD"`를 실행했다. 2개 커밋, 유출 없음.
- **diff 검사**: `git diff --check` 통과.

## 5. 미검증

- 두 수정 브랜치를 통합한 뒤의 영어 Fake 전체 제작과 재시작·가격·lease 회귀(통합 단계)
- 실제 영어 TTS 품질과 비용, 사용자 영상 인수(유료 승인 후)
- 독립 재검수
