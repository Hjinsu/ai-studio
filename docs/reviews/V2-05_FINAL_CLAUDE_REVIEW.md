# V2-05 / V2-05A 최종 통합 독립 확인

2026-12-01 KST · 검수 Claude Code · **구현 승인 가능 · 실제 유료 운영은 별도 승인 전까지 차단**

## 검수 대상

| 항목 | 값 |
|---|---|
| 검수 SHA | `v2/05-final` **`b85e58e3015632ca26d0db98a9069cb5766221e8`** (원격과 일치) |
| 통합 커밋 | `ccb0bfa`. 부모는 V2-05 `9c415c2`, V2-05A `89ff134` |
| 통합 보고서 | `docs/reports/V2-05_FINAL_INTEGRATION_REPORT.md` |
| CI | run [`46457123417`](https://github.com/Hjinsu/ai-studio/actions/runs/46457123417). `head_sha`가 검수 SHA와 일치하며 7/7 성공 |
| 통합 코드 커밋 CI | run `46453996212`, 7/7 성공 |

## 확인 방식

- 범위는 통합으로 영향을 받은 계약과 신규 움직임 검수(`2bf0efa..9c415c2`)로 한정했다. 전체 시스템을 다시 검수하지 않았다.
- 별도 worktree(`review/v2-05-final`)에서 다음을 정적으로 검토했다.
  - 통합 커밋의 두 부모 대비 diff
  - 충돌 해소 파일
  - 실행 순서
  - 관련 회귀 테스트
- 보존된 실제 앱 Fake E2E 증거 디렉터리를 직접 대조했다.
- Codex의 전체 회귀와 E2E는 반복하지 않았다. 의심 결함이 없어 선별 재현 테스트도 실행하지 않았다.
- 제품 코드 수정, 유료 API, 운영 DB, 무인 Worker, 업로드, 병합은 수행하지 않았다.

## 1. 결함별 최종 판정

| ID | 판정 | 통합 후 확인 근거 |
|---|---|---|
| B01 Fake/Real 격리 | **CLOSED** | 아래 참조 |
| H01 취소 후 정산 | **CLOSED** | 아래 참조 |
| H02 견적 만료 후 복구 | **CLOSED** | 통합 diff에서 `cost`, `media/provider` 경로의 변경은 V2-05A의 TTS 스타일 길이 상한(600→2000)뿐이다. `RecoveryCharge` 기반 조회는 그대로다 |
| H03 피사체 움직임 | **CLOSED** | 아래 참조 |
| M01(H03 관련) 마지막 시도 재개 | **CLOSED** | 아래 참조 |
| A-H01 IFNOVA en-US | **CLOSED** | 아래 참조 |
| A-H02 최종 지시문 동결 | **CLOSED** | 아래 참조 |
| A-H03 발송 전 검증·복구 | **CLOSED** | 아래 참조 |
| A-M01 DISCOVER 언어 | **CLOSED** | 지시문 리소스와 `WorkerInstructions` 모두 통합 diff 0이다 |
| A-M02 숏폼 경계 | **CLOSED** | A-H01과 같은 경계로 닫힌다. 전략 없는 채널의 LONGFORM 보존은 사용자 결정(2026-12-01)과 일치한다 |
| A-L01 스킬 문구 | **CLOSED** | `.claude/skills` 통합 diff 0 |

### B01 · Fake/Real 격리

- 신규 프로필은 `fromChannel(..., realMedia.supplierMode())`로 모드를 동결한다. 이어서 `withPrompts`가 `supplierMode`를 보존한 채 프롬프트를 더한다.
- 통합 후 실행기에서 item이 없는 신규 유료 단계는 `start` 이전에 모드를 확인한다(`supplierModeUnavailableBeforeFreeze`). 불일치하거나 모드가 없으면 시도·예약 없이 대기한다.
- item이 있는 단계는 기존대로 `MediaFlow.run`에서 공급자를 바인딩하지 않고 RECOVERY_REQUIRED로 처리한다.
- 비용 포트의 V17 귀속 검사는 변경되지 않았다.
- 테스트 헬퍼 `legacy`·`unsupportedPrompts`도 원본 `supplierMode`를 보존한다.

### H01 · 취소 후 정산

취소 경로는 사전 검증을 건너뛰고(`!recoveryOnly`) `recoverCosts(context, realMedia)`로 증거만 조회해 정산한다. 회귀 `-1` 시나리오가 다음을 함께 검증한다.

- 현재 프로필을 **미지원 동결 형식으로 바꾼 상태**에서 정산이 진행된다.
- submit 1회, poll 1회, 증거 전용 retrieve 1회
- 인정 비용 1, 예약 잔액 0

### H03 · 피사체 움직임

`MediaMotionReviews`와 V18이 장면별 검수 경로를 제공한다(상세는 §2).

### M01 · 마지막 시도 재개

- `resumeRender`는 합성 이전에 HOLD된 시도를 반환한다(`attempts-1`). 효과음 검수와 움직임 검수가 이 경로를 함께 쓴다.
- HOLD에서는 scratch 예약을 먼저 해제한다. `finishStage`는 예약이 없으면 반환하므로 중복 호출해도 안전하다.
- 회귀: RENDER 시도 3에서 HOLD → 최종 승인 → 시도 2로 재개.

### A-H01 · IFNOVA en-US

- 통합된 `ProductionRequestService.create`의 처리 순서: 멱등 재생 → 채널 활성 → **전략 정책(모든 경로)** → 예산 → INSERT → 단일 프로필 동결
- `ifnovaPolicyAppliesToEveryNewRequestPathAndKeepsStoredRequests`가 유지된다.

### A-H02 · 최종 지시문 동결

`FrozenPrompts`, `WorkerInstructions`, 지시문 리소스, 전략 묶음 모두 V2-05A 대비 통합 diff가 0이다. 보존된 E2E에서 다음이 프로필 동결값과 일치했다.

- 발행 원문 4건의 SHA
- 전략 SHA `7aca9208…`
- 출력 스키마 `worker-output-1`

### A-H03 · 발송 전 검증·복구

- 실행 순서: 모드 사전 검증 → TTS 동결 프롬프트 사전 검증 → `start` → `freeze` → 취소 정산 또는 `run`
- `deferStep`의 item 존재 조건은 PROFILE을 제외하도록 보정됐다(`i.kind <> 'PROFILE'`). 조회 대상은 유료 item과 operation이다.
- 미지원 형식과 시작 직후 중단 회귀 3건이 유지된다.

## 2. 통합 및 신규 움직임 검수 확인

| 확인 항목 | 결과 |
|---|---|
| 두 수정본의 필수 계약 보존 | 충돌 4곳(CI, `ProductionRequestService`, `RealMediaProfile`, 프런트 라벨) 모두 양쪽 계약을 유지했다. 비용 원장, V17, 보호 실행기, `MotionProbe`는 `9c415c2` 대비 변경 0이다 |
| `supplierMode`와 동결 프롬프트의 단일 불변 프로필 | 레코드 한 개에 둘 다 있고 프로필 해시에 포함된다. E2E 프로필에 `FAKE`, `en-US`, `Puck`, 단계별 SHA가 동시에 존재한다 |
| 신규 TTS 사전 검증과 기존 조회·정산의 순서 | §1 A-H03. 기존 item과 operation은 원래 permit, 귀속, 원장으로만 복구한다 |
| IFNOVA 모든 신규 경로의 en-US·SHORTS | §1 A-H01 |
| 움직임 검수 승인과 기존 미디어 재사용 | 아래 참조 |
| JVM 재시작 후 승인 상태 복구 | 승인은 `production_media_motion_review`에 영속된다. E2E에서 JVM 3개(정지·재개)를 거쳐 저장된 승인으로 RENDER·QC가 완료됐다 |
| 마지막 렌더 시도 승인 후 재개 | §1 M01. 실제 앱에서 마지막 시도로 끝까지 재생한 E2E는 없고, 상태 전이 IT로 확인했다(§4) |
| 파일 해시 불일치·취소 시 재개 차단 | 승인 시 저장소에서 파일을 재검증한다. 마지막 승인에서는 앞서 승인한 장면도 다시 확인한다. 위·변조 파일은 409다. 취소 요청에서는 대기 step 조건(`cancel_requested_at IS NULL`)으로 409이고, IT가 검증한다 |
| 승인 이후 다른 필수 QC 우회 금지 | 사람 승인은 CLIP의 피사체 움직임 항목만 대체한다. 형식, 길이, 음량, 자막 스트림, 음원 권리 검사는 그대로다. 정지 이미지 또는 영상이 없는 필수 움직임 장면은 `MEDIA_SUBJECT_MOTION_MISSING`으로 차단된다. 보호 FFmpeg 테스트가 승인 후에도 39초 규격 실패와 정지 장면 실패를 검출한다 |
| 기존 V2-04 안전 계약 | 보호 실행기, scratch, 원본 오디오 제거, 자막 OFF 코드에 통합 변경이 없다. Codex 회귀에서 `ProductMediaIT` 20/20, `ProductPipelineFfmpegTest` 2/2. E2E 계보에 `sourceAudio=DROPPED`, 자막 자산·스트림 0이다 |

**움직임 검수 승인과 기존 미디어 재사용**

- 승인 기준은 장면, 자산 ID, 파일 SHA-256에 결합된 검수 해시다. 검수 해시에는 계획 해시와 장면 본문 해시가 들어간다.
- 입력이 바뀌면 승인이 초기화된다(`pending`이 approvals를 비운다).
- 재개 후에는 같은 자산으로 RENDER가 진행되고 공급자 재발송은 없다. 근거는 다음과 같다.
  - IT에서 operation 0건
  - E2E에서 승인 전·재시작 후·완료 후 operation 스냅샷이 동일(MD5 일치)
- QC에서는 렌더 계보의 `motionReviewSha256`과 일치해야 한다.

## 3. 보존 증거 직접 대조

증거 위치: `%TEMP%/ai-studio-v205-final-acceptance-4e739a62…/evidence`

| 항목 | 대조 결과 |
|---|---|
| `final.mp4` SHA-256 | `499b8312…f9417f`. 보고서 및 API 자산과 일치 |
| operation 스냅샷 3종 | 승인 전, 재시작 후, 완료 후 파일이 바이트 단위로 같다. 6건 모두 `SETTLED`와 `FAKE`이고 job ID는 5건(TTS 동기 1건 제외) |
| 금액 | 16.5326 + 4.2×4 + 700 = **733.3326원**(모의 비용). 예약 잔액 0 |
| 감사 이벤트 | `MEDIA_CUE_APPROVE` 1건, `MEDIA_MOTION_APPROVE` 1건(scene-1, 자산 SHA, 근거 포함) |
| 프로필 | `en-US`, `FAKE`, `Puck`, 자막 0, `worker-output-1`, 전략 SHA, 단계별 지시문 SHA |
| `failure.png`, `restart-harness-first-attempt.json` | 첫 재기동 도구가 Windows 경로 비교 오류(`Unexpected app process`)로 실패할 때 남은 기록이다. 캡처 화면은 정상 대시보드다. 보고서대로 도구를 고친 뒤 같은 요청을 이어갔으며 제품 결함이 아니다 |

## 4. 미검증 범위

- **HTTP 호출별 원시 카운터**: 수집되지 않았다. 다음 증거로 "중복 발송 없음"과 "승인·재시작으로 인한 신규 발송 0"은 충분히 입증된다고 판단한다.
  - DB operation이 item당 1건이고, 세 시점 스냅샷이 동일하다.
  - job ID가 5건이다.
  - `SupplierContractTest`가 Fake·fal 경로의 HTTP 메서드 순서를 단언한다.
  - B01 IT가 REAL 어댑터의 submit·poll·retrieve 0회를 단언한다.

  다만 공급자 측 실제 요청 수(poll 횟수 등)의 직접 계수는 미검증이다.
- **마지막 RENDER 시도에서 승인 후 실제 합성까지**: 같은 실제 앱 E2E로 이어서 실행하지는 않았다. 상태 전이 IT와 보호 FFmpeg의 승인 적용 렌더 테스트를 조합해 확인했다.
- 실제 공급자의 청구 대조, 최대 청구 근거, 영어 음성 품질, 최초 영상 사용자 인수
- Linux 보호 실행 현장 검증

## 5. 판정

### 구현 승인

**가능.** B01·H01·H02·H03·M01과 A-H01~A-L01이 모두 CLOSED다. 통합 충돌 해소로 인한 계약 누락이나 실행 순서 역전은 발견되지 않았다. 정확한 SHA의 CI는 7/7이고, 보존된 Fake E2E 증거는 보고서와 일치한다.

### 실제 유료 운영 승인

**불가(별도 승인 전까지 차단).** 남은 조건은 다음과 같다.

1. 실제 공급자 청구 대조와 SKU별 최대 청구 근거
2. 실제 발송 스위치(`real-dispatch-enabled`)의 명시적 사용자 승인과 지출 한도 확인
3. 최초 IFNOVA 영어 영상의 사용자 인수(음성, 연출, 사실 정확도)

### 필수 수정 사항

없음.

### 출시 비차단 BACKLOG

- 단계 오류 문구에 `MEDIA_SUPPLIER_MODE_MISMATCH`·`MEDIA_SUPPLIER_MODE_UNVERIFIED` 라벨이 없다. 화면에 원문 코드가 표시된다.
- `resumeRender`는 HOLD한 시도를 항상 1 반환한다. RENDER가 증가 없이 재진입(복구 경로)한 직후 HOLD되면 로컬 재시도 기회가 1회 늘 수 있다. 비용 영향은 없다.
- 견적 만료 후 취소되지 않은 job의 결과 채택(`evidenceOnly=false`) 회귀가 없다.
- `MotionProbe`가 보수적이라 실제 I2V에서 움직임 검수 HOLD가 자주 발생할 수 있다. 이제 검수 경로가 있으므로 운영 부담 문제이며, 실제 운영 데이터로 빈도를 확인한다.
- 기존 V2-05 M02(신뢰 문서 루트의 쓰기 주체 분리)와 L01(대기 주기 기한 회귀)은 BACKLOG 유지

### 실제 공급자 청구 검증 잔여

- 실제 fal·Gemini 청구와 원장 인정액의 대조
- UNKNOWN 수동 `reconcile` 절차의 실제 증거 확보
- 공급자 측 요청 수 계수
- 견적 만료·가격 변경 시 실제 청구 검증
