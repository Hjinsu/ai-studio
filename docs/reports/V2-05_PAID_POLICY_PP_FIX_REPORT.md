# V2-05 유료 운영 정책 PP-R01~R03 수정

2026-12-01 KST · Codex · **IMPLEMENTED · Claude 독립 검수 대기**

> **최종 승인(2026-12-01, 사용자)**: PP-R01~R03 및 Wan 길이 계약의 제품 구현 APPROVED. 운영 기준 브랜치 `review/v2-05-paid-policy-final`, 승인 기준 SHA `a5110247065881689c275ed95e84fa7b7802c889`(제품 코드 `cb2837b`과 동일), CI 46583455926 7/7. 공급자 권리·유료 발송·운영 DB 변경 승인은 별도다.

기준 제품 `827dfac21a0f8a6b599b25bb2b5918cdfc8d3a55`, 독립 검수 `787af3d0c1299a188da62bec251336ec6c97398c`. 수정 브랜치 `v2/05-paid-policy-fix`. 기존 음원 사전 검증 및 V2-05·V2-05A 승인과 운영 준비 문서를 보존했다. [독립 검수](../reviews/V2-05_PAID_POLICY_FINAL_CODEX_REVIEW.md)

## 변경

| 항목 | 구현 |
|---|---|
| PP-R01 | Gemini TTS 사용자 수용은 설정의 명시적 계약과 업체·실제 모델·SKU·가격 버전·가격 만료·수용 범위가 모두 같은 경우만 적용한다. 모델 ID 검사와 계약 대조는 견적에서 다시 적용되므로 이전 동결 입력도 보호된다. 수용 종료 시각에 발송 견적도 만료된다. `maximumChargeVerified=false`는 별도로 유지하고 FLUX·Wan에는 적용하지 않는다. |
| PP-R02 | `ProductionCostService.executeReal`이 발송권과 공급자 바인딩을 기록하는 트랜잭션에서 기존 불변 `audit_event`에 `PRODUCTION_PROVIDER_RISK_ACCEPTED`를 operation ID로 연결한다. 수용자·기간·결정 참조·계약, 원본 입력 해시, 예약 ID·통화·최대액, 모드·라우트·견적 만료를 포함한다. 공급자 호출 전에 커밋된다. 오류 응답의 proof도 발송 permit의 결정 참조를 사용한다. 연결 소실, UNKNOWN, 취소, 재시작, 정산은 저장된 감사 이벤트를 통해 추적하며 현재 설정에서 과거 결정을 재구성하지 않는다. |
| PP-R03 | `Shots.clipSource`를 렌더와 움직임 검사에서 공유한다. 정규화된 소스의 원점을 맞춘 뒤 실제 사용 구간을 종료 시각 미포함으로 자르고, 같은 정규화를 적용한 프레임에서 움직임을 계산한다. 큐는 기존 소스 시각→편집 시각 변환으로 슬로모션·정지를 반영한다. 잘린 프레임의 움직임으로 자동 통과하지 않으며 기존 사람 검수·승인 흐름을 유지한다. |

필요한 움직임이 5초 이하면 5초, 5초 초과 10초 이하면 10초를 생성한다. 5.1초는 10초를 예약·동결·요청하고 5.1초를 편집에 사용한다. 슬로모션 지정은 사용 구간을 바꾸되 생성 버킷을 줄이지 않는다. 10초 초과는 기존 검토된 대체 연출 또는 대기를 사용하며, 명시적 FREEZE_HIT/FREEZE_END가 있고 1.5초 이내의 여분은 정지로 사용할 수 있다. 기존 500ms 미만 장면의 렌더 배치 제한을 유지한다. 자동 장면 분할이나 유료 재생성은 추가하지 않았다. `generate_audio=false`, 정가 최대 예약 및 영상당 3,000원 운영 예산은 유지한다.

## 검증

- Gradle 표적 단위·보호 FFmpeg 66/66 통과. `PaidOperationPolicyTest` 18, `MediaPlannerTest` 7, `SupplierContractTest` 19, `AudioReadinessTest` 10, `RealPaidItemsTest` 6, `RealComposerFfmpegTest` 6. 실제 5초 시험 영상의 움직임이 2.3초 사용 구간 밖에서만 발생하는 경우, 전체에서는 움직임을 감지하고 사용 구간만 검사하면 QC 자동 통과를 차단했다.
- 격리 MariaDB `PlanningExecutionIT` 표적 16/16 및 bootJar 통과. 정상·429·503·연결 소실에서 호출 전에 감사 레코드가 보이는지 확인했다. 정산 뒤와 UNKNOWN 취소·복구 뒤에도 같은 레코드가 남았다. 동결 TTS 복구, 접수 건 조회·정산과 모드 변경, 예약 초과 후 후속 비용 차단도 재확인했다.
- 격리 Fake Wan 5초·10초는 실제 원장의 예약 25원·50원, 동결 길이와 전송 payload가 일치했다. `generate_audio=false`이며 신규 7초는 견적 단계에서 차단해 operation과 전송이 0건이었다. 시험 단가 5원/초를 사용했다.
- 별도 JVM을 의도적으로 종료한 뒤 동일 격리 DB에서 다시 시작했다. UNKNOWN 항목의 감사 근거는 동일했고 복구 중 공급자 재호출은 없었다. 운영 설정 없이 새 어댑터를 구성해 당시 감사 기록을 검증했다.
- 로컬에서는 관련 테스트만 실행했다. 이 브랜치는 기존 GitHub CI 대상으로 추가했다. 운영 DB·Flyway 변경, 유료 호출, 공급자 활성화, 무인 Worker, 업로드 및 main/integration 병합 없음. 독립 검수와 최종 승인은 별도다.

## 설정 인수인계

기존 수용 필드(`maximum-charge-risk-accepted-by`, `-at`, `-until`, `-decision-ref`)에 아래 계약을 함께 설정한다. 실제 운영 값이나 발송 스위치를 이 작업에서 적용하지 않았다.

```yaml
maximum-charge-verified: false
maximum-charge-risk-contract:
  provider: gemini
  model: gemini-3.8-flash-tts
  sku: gemini-3.8-flash-tts
  price-version: <승인된 가격 버전>
  price-valid-until: <승인된 가격 만료 ISO-8601>
  scope: UNVERIFIED_MAXIMUM_CHARGE_NARRATION
```
