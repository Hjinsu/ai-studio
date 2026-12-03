# V2-05 유료 운영 정책 PP-R01~R03 최종 독립 검수 (Claude)

2026-12-01 KST · Claude Code(구현 세션 `827dfac`과 분리된 검수) · **PP-R01~R03 CLOSED · Wan 길이 계약 충족 · 출시 차단 결함 없음 · 최종 승인 가능(사용자 승인 대기)**

> **최종 승인(2026-12-01, 사용자)**: PP-R01~R03 및 Wan 길이 계약의 제품 구현 APPROVED. 운영 기준 브랜치 `review/v2-05-paid-policy-final`, 승인 기준 SHA `a5110247065881689c275ed95e84fa7b7802c889`(제품 코드 `cb2837b`과 동일), CI 46583455926 7/7. 공급자 권리·유료 발송·운영 DB 변경 승인은 별도다.

| 항목 | 값 |
|---|---|
| 검수 대상 | `v2/05-paid-policy-fix` `cb2837b8d39efe70019d4df2817d8b79f97ac5ec` |
| 비교 기준 | 수정 전 `827dfac`, 이전 검수 `787af3d`([Codex 검수](V2-05_PAID_POLICY_FINAL_CODEX_REVIEW.md)), 음원 사전 검증 승인 `c58585f` |
| 수정 보고서 | [PP 수정 보고서](../reports/V2-05_PAID_POLICY_PP_FIX_REPORT.md) |
| CI | 대상 SHA run 46562969240 **7/7 성공** |
| 검수 방식 | `827dfac..cb2837b` 제품 diff 정독. 필요한 표적 테스트만 재실행. Codex 증거(표적 66/66, 격리 통합 16/16, JVM 재시작 확인)를 활용 |

## 1. 판정

| ID | 판정 | 근거 |
|---|---|---|
| PP-R01 | **CLOSED** | 아래 §2 |
| PP-R02 | **CLOSED** | 아래 §3 |
| PP-R03 | **CLOSED** | 아래 §4 |
| Wan 길이 계약 | **충족** | 아래 §5 |
| 출시 차단 결함 | **없음** | 운영 실패·비용 계약 위반·데이터 손상·발송 안전성 위반 없음 |

## 2. PP-R01 · 위험 수용 계약 고정

- `ApprovedSku.dispatchBlocker`의 판정 조건(`ApprovedSku.java`):
  - 검증 플래그가 `false`이고 수용 기록이 없으면 `PROVIDER_MAX_CHARGE_UNVERIFIED`다.
  - 수용 기록이 있어도 아래가 모두 맞아야 통과한다.
    1. 대상 SKU(gemini / `gemini-3.8-flash-tts` / NARRATION)이고, **endpoint(실제 모델 ID)가 SKU와 같다.**
    2. 수용 기록의 `RiskScope(provider, model, sku, priceVersion, priceValidUntil, scope)`가 현재 설정과 **완전히 같다.**
    3. 기록이 완전하고, 수용 기간 안이며, 가격 만료를 넘지 않는다.
  - 모델이나 가격 버전 또는 가격 만료가 바뀌면 이전 수용은 `PROVIDER_RISK_ACCEPTANCE_INVALID`로 재사용되지 않는다.
- 견적(`ProviderInputs.quote`)이 신규 발송마다 이 판정을 다시 적용한다. 그래서 **이미 동결됐지만 발송되지 않은 입력**도 현재 계약으로 다시 검사된다. 또한 `require`가 동결 입력의 SKU·가격 버전 일치를 요구한다.
- 견적 유효 시각은 수용 종료 시각으로 줄어든다.
- `maximumChargeVerified`는 어디서도 true로 바뀌지 않는다. FLUX·Wan과 다른 Gemini 모델은 `OUT_OF_SCOPE`다.
- **표적 재실행**: `PaidOperationPolicyTest` 18/18. 다음 케이스가 포함된다.
  - `existingApprovalCannotBeAppliedToAnotherModelPriceVersionOrPriceWindow`
  - `riskAcceptanceNeverSpreadsToAnotherSupplierOrModel`
  - `everyOtherGateStillAppliesUnderAnAcceptance`
- 영상당 3,000원 운영 예산(계획 §5)과 요청별 보수적 예약은 바뀌지 않았다.

## 3. PP-R02 · 발송 당시 승인 근거 영속화

- `ProductionCostService.executeReal`은 발송 permit을 확정하는 트랜잭션에서 두 가지를 함께 저장한다.
  - 기존 공급자 바인딩
  - `audit_event`(`PRODUCTION_PROVIDER_RISK_ACCEPTED`, operation ID 연결): 승인 계약, 승인자·기간·결정 참조, 원본 입력 해시, 예약 ID, 통화·최대액, 모드·라우트, 견적 만료
- `AuditService.record`는 별도 트랜잭션을 열지 않는다. 그래서 바인딩과 원자적으로 커밋되고, 공급자 호출보다 먼저 존재한다.
- permit 확정이 실패하면 함께 롤백되어 발송도 없다.
- `GeminiTtsSupplier`는 현재 설정이 아니라 **permit 견적의 승인**을 사용한다.
  - HTTP 오류(429·503 등), 파싱 실패, 정상 응답 모두 증빙에 결정 참조를 남긴다.
  - 연결 소실·UNKNOWN은 공급자 결과가 없으므로, 호출 전에 저장된 감사 레코드로 추적한다.
- `SupplierChecks`는 permit 견적의 승인과 현재 견적의 승인이 같은지 확인한다. 다르면 전송하지 않는다.
- 복구 경로(`recoverReal`)는 견적을 다시 만들지 않는다. 기존 접수 작업의 조회·정산과 UNKNOWN 자동 재발송 금지는 그대로다.
- **표적 재실행**: `PlanningExecutionIT.riskApprovalAuditExistsBeforeSendAndSurvivesRecovery` ×4(200/429/503/연결 소실), `PaidOperationPolicyTest.failuresRetainTheApprovalInTheirProof`. 모두 통과.
- 별도 JVM 재시작 확인은 Codex 증거를 인용한다(저장소 밖 시험 코드). 재구성 금지는 코드로 확인했다: 정산·복구 경로가 감사 레코드를 현재 설정으로 다시 쓰지 않는다.

## 4. PP-R03 · 편집에 쓰이는 프레임만으로 움직임 판정

- `Shots.clipSource`(시간 원점 정규화 → `trim=start=0:end=<clipMs>`, 끝 미포함 → 원점 재정규화 → 렌더와 같은 크기·fps 정규화)를 렌더(`Shots.clip`)와 움직임 프로브(`MotionProbe.arguments`)가 공유한다.
- 따라서 컷 이후 프레임과 컷을 가로지르는 비교는 판정에 들어가지 않는다.
- 프로브의 `peakMs`는 잘린 원본 시각이다. 슬로모션·정지는 기존 원본→편집 시각 변환(`withHit`, `outputMs`)으로 반영된다.
- 사용 구간이 정지 상태면 `motion=false`가 되어 자동 통과하지 않는다. 기존 사람 움직임 검수(`SUBJECT_MOTION_UNCERTAIN`)로 간다.
- 유료 재생성 경로는 추가되지 않았다.
- 프로브는 15fps라 최소 사용 구간 500ms에서도 약 7프레임이다. 분석 하한 4프레임을 충족한다.
- **표적 재실행**: `RealComposerFfmpegTest` 6/6(보호 FFmpeg). 그중 `motionAfterTheExclusiveEditCutDoesNotPassQc`는 전체 클립에서는 움직임을 감지하지만, 잘린 구간에서는 감지하지 않고 QC 자동 통과도 없음을 확인한다.

## 5. Wan 길이 계약

| 확인 항목 | 결과 |
|---|---|
| 0 < 필요 ≤ 5초 → 5초, 5 < 필요 ≤ 10초 → 10초 | `MediaPlanner.clip`이 움직임 필요 시간으로 생성 버킷을 고른다. 테스트 기대값 2.3/5/**5.1**/7/10초 → 5/5/**10**/10/10초 |
| 5초 / 5.1초 경계 | 5,000ms는 5초, 5,100ms는 10초(`movingMs <= 5_000`) |
| 편집 길이와 요청 길이 분리 | `videoSeconds`(견적·예약·동결·payload)와 `clipMs`(편집 사용) 분리 |
| 부족한 움직임을 정지로 자동 대체하지 않음 | 정지는 `FREEZE_HIT`·`FREEZE_END`가 명시된 경우에만, 10초 초과분 1.5초 이내로만 허용한다. 정지 이미지 꼬리는 0이다. 그 밖의 10초 초과는 I2V 후보에서 빠져 기존 대체 연출로 가거나 `MOTION_UNSATISFIABLE`로 대기한다 |
| 더 싼 5초로 대체 금지 | `cheaperFiveSecondClipCannotSubstituteForRequiredMotionPastFiveSeconds`: 예산이 모자라면 `BUDGET_NO_FIT`로 대기한다 |
| 견적·예약·동결·payload 일치 | `acceptedClipLengthIsQuotedReservedAndSentUnchanged`, `PlanningExecutionIT.wanFakeReservationMatchesFrozenLength`(5·10초, 실제 원장 예약 = payload 길이) |
| 지원하지 않는 길이 차단 | 견적 단계에서 `PROVIDER_VIDEO_DURATION_UNSUPPORTED`. 7초는 operation·전송 0건(IT) |
| `generate_audio=false`, 정가 예약 | 유지. 무음 할인 미반영 |
| 과거 접수 작업 복구 | 레코드 검증(2~10초)을 유지해 바인딩·조회·정산이 가능하다. 복구는 견적을 거치지 않는다 |

**표적 재실행**: `MediaPlannerTest` 7/7, `SupplierContractTest` 19/19, `RealPaidItemsTest` 6/6, `PlanningExecutionIT` 표적 16/16. 표적 16건에 포함된 기존 회귀: 동결 TTS 재시작, 예약 초과 후 후속 차단, Worker→TTS 인계 5종.

## 6. 기존 승인·문서·migration 보존

- **조상 관계**: `c58585f`(음원 사전 검증 APPROVED), `5b9e528`(운영 준비 문서), `827dfac`, `787af3d`가 모두 `cb2837b`의 조상이다.
- **보존된 기록**: STATE의 V2-05·V2-05A·음원 사전 검증 APPROVED 기록, 운영 카탈로그 r2(`ifnova-audio-2026-12-ops-r2`, 155개) 보고서, 청구 대조·권리 검토·공급자 문의·Worker 절차 문서가 모두 있다. 음원 자체는 다시 검증하지 않았다.
- **migration**:

  | 비교 | 결과 |
  |---|---|
  | `827dfac`→`cb2837b` | 변경 0 |
  | `c58585f`→`cb2837b` | 변경 0 |
  | `origin/v2/05-final`과 비교 | 동일 |
  | `origin/v2/integration` 대비 | V14~V18 5개가 추가로 존재. 기존 승인된 V2-05 제품에 이미 포함된 파일이며 이번 작업에서 생긴 것이 아니다 |

## 7. BACKLOG (출시 비차단)

1. 레거시 Wan 동결 입력 처리:
   - 미발송인 2~10초 비허용 길이 항목은 견적에서 BLOCKED로 끝난다(지출 0). 운영에서는 새 요청으로 진행한다.
   - 이미 접수된 레거시 길이 작업의 끝까지 복구하는 회귀는 Codex 지적대로 보강 항목으로 둔다.
2. 슬로모션 장면(필요 5초 초과)은 사용 구간이 5초여도 10초 버킷으로 예약·생성한다(정책상 버킷을 낮추지 않음). 비용 효율 개선은 별도 정책 결정 대상이다.
3. JVM 재시작 감사 유지 시험이 저장소 밖에 있다. 저장소 안 회귀로 옮기는 것을 권고한다.
4. 기존 BACKLOG를 유지한다: 무음 할인 실청구 검증, 호출 단위 청구 대조, 세금·수수료.

## 8. 결론과 범위

- PP-R01~R03는 CLOSED이고 Wan 길이 계약을 충족한다. 출시 차단 결함은 없다. **최종 승인 가능** 상태로 기록한다.
- 상태를 APPROVED로 바꾸는 것은 사용자의 최종 승인 후다.
- **통합 후보**: `review/v2-05-paid-policy-final`. 이 문서와 STATE 기록, CI push 대상 한 줄만 `cb2837b` 위에 추가했다. 제품 코드는 수정하지 않았다.
- **하지 않은 것**: 운영 DB 접속·변경, 유료 호출, 공급자 활성화, 무인 Worker, 업로드, main/integration 병합. 격리 MariaDB(127.0.0.1:3431)만 사용했다.
