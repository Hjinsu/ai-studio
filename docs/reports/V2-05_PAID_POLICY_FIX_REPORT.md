# V2-05 유료 운영 정책 조정과 Wan 요청 길이 수정 보고서

**IMPLEMENTED · 독립 검수 대기** · 2026-12-01 KST · 담당 Claude Code

> **최종 승인(2026-12-01, 사용자)**: PP-R01~R03 및 Wan 길이 계약의 제품 구현 APPROVED. 운영 기준 브랜치 `review/v2-05-paid-policy-final`, 승인 기준 SHA `a5110247065881689c275ed95e84fa7b7802c889`(제품 코드 `cb2837b`과 동일), CI 46583455926 7/7. 공급자 권리·유료 발송·운영 DB 변경 승인은 별도다.

| 항목 | 값 |
|---|---|
| 브랜치 | `v2/05-paid-policy`(별도 worktree) |
| 기준 | `review/v2-05-audio-final` `c58585f`(음원 사전 검증 승인) + 운영 준비 문서 `v2/05-paid-readiness-review` `5b9e528`(병합 `c937678`) |
| 결정 | [DECISIONS.md](../../DECISIONS.md) "V2-05 Gemini TTS 제한적 청구 위험 수용과 Wan 요청 길이", [유료 운영 계획 §4-1·§5](../v2/V2-05_PAID_OPERATION_READINESS_PLAN.md) |
| 하지 않은 것 | 새 migration·OpenAPI·테이블·프레임워크·공급자, Chirp 3: HD, 유료 호출, 운영 DB 변경, 공급자 활성화, 무인 Worker, 업로드, main/integration 병합 |

> 이 문서는 `827dfac`의 구현 기록이다. PP-R01~03 수정과 5.1초 정책 확정은 [후속 수정 보고서](V2-05_PAID_POLICY_PP_FIX_REPORT.md)를 따른다.

## 1. Gemini TTS 제한적 청구 위험 수용

**방식**: 기존 승인 SKU 설정에 **사용자 위험 수용 기록을 별도로 추가**했다. `maximumChargeVerified`는 그대로 `false`다.

| 변경 | 내용 |
|---|---|
| `ApprovedSku` | `RiskAcceptance(acceptedBy, acceptedAt, acceptedUntil, decisionRef)`를 선택 필드로 추가했다. 기존 생성자는 그대로 둬서 다른 코드와 테스트가 바뀌지 않는다 |
| `dispatchBlocker` | 검증 플래그가 `false`일 때 다음 순서로 판정한다. 그 밖의 검사(사용 여부, 가격 만료, 청구 대조, 권리)는 그대로다 |
| 범위 고정 | `riskAcceptable`: `gemini` / `gemini-3.8-flash-tts` / NARRATION만. 코드에 고정돼 있어 설정으로 넓힐 수 없다 |
| `ProviderProperties.Sku` | `maximumChargeRiskAcceptedBy`, `…AcceptedAt`, `…AcceptedUntil`, `…DecisionRef`를 운영 설정에서 받는다 |
| `GeminiTtsSupplier` | 위험 수용에 기대어 보낸 건은 정산 증빙(원장 proof)에 `maximum charge unverified, user risk accepted (<decisionRef>)`를 남긴다. 음성 자산 계보에도 `maximumCharge: USER_RISK_ACCEPTED`와 결정 참조를 남긴다 |

**`dispatchBlocker`의 판정 순서**:

1. 수용 기록이 없으면 → `PROVIDER_MAX_CHARGE_UNVERIFIED`(기존과 같음)
2. 대상 SKU가 아니면 → `PROVIDER_RISK_ACCEPTANCE_OUT_OF_SCOPE`
3. 기록이 불완전하거나, 유효 기간 밖이거나, 가격 `validUntil`을 넘으면 → `PROVIDER_RISK_ACCEPTANCE_INVALID`

**새 코드 없이 기존 구현이 이미 충족하는 조건**:

| 조건 | 기존 구현 |
|---|---|
| 요청별 보수적 예약 | `ProviderInputs.quote`: (입력 상한 + `max_output_tokens`) × 단가. 위험 수용으로 줄어들지 않는다(테스트로 확인) |
| 입력·출력 토큰 제한 | `Narration` 입력 상한 검사, 요청마다 `max_output_tokens` 지정 |
| 가격 유효 기간 | `validUntil` 만료 시 `PROVIDER_PRICE_EXPIRED`. 위험 수용도 가격 기간을 넘을 수 없다 |
| 자동 재호출·UNKNOWN 재발송 금지 | 기존 계약(`lostTtsReplyIsUnknownAndNeverResent`, 재시작 회귀) |
| 실제 사용량 기록 | 응답 `usage`로 계산한 금액을 정산한다. 예약액이 아니다 |
| 초과 시 후속 차단 | 정산 금액 > 예약이면 `spending_blocked`. 이후 같은 요청의 예약·발송이 거부된다 |

**운영 예산 표기**: 3,000원은 운영 예산이며 절대 상한이 아니라고 계획 §5와 DECISIONS에 명시했다.

## 2. Wan I2V 생성 요청 길이

**근거**: fal API 탭의 입력 스키마는 `duration`을 `"enum": ["5", "10", "15"]`로 정한다. 그런데 앱은 2~10초를 견적·요청할 수 있었다.

| 변경 | 내용 |
|---|---|
| `ProviderInputs.VIDEO_SECONDS = [5, 10]` | 초기 운영에서 허용하는 생성 길이 |
| `ProviderInputs.quote` | 그 밖의 길이는 `PROVIDER_VIDEO_DURATION_UNSUPPORTED`로 **예약·발송 전에** 차단한다. 레코드 검증(2~10초)은 유지했다. 그래서 이전에 동결된 입력도 읽을 수 있고, 이미 접수된 작업은 기존대로 조회·정산된다(`bind`는 견적을 하지 않는다) |
| `RealMediaWork` | 계획용 견적을 2~10초가 아니라 `VIDEO_SECONDS`로만 만든다. 그래서 계획이 고를 수 있는 길이도 5·10초뿐이다 |
| `MediaPlanner.clip` | 생성 길이(`videoSeconds`: 견적·예약·동결·payload)와 편집 길이(`clipMs`)를 분리했다. 생성 클립이 장면보다 길면 장면 길이로 자른다(기존 `trim=end`). 1초 미만은 클립 대상에서 뺀다 |
| `RealMediaWork.usedFootage` | 잘린 클립에서 최대 움직임이 잘려 나간 부분에 있으면 움직임 근거를 확정하지 않는다. 기존 움직임 검수(`SUBJECT_MOTION_UNCERTAIN`)와 효과음 큐 검수로 넘긴다. 자르지 않은 클립은 기존과 같다 |

**장면별 생성 길이**: 기존 계획 정책은 가장 짧은 허용 길이 + 정지 ≤1.5초다.

| 필요 장면 | 생성(예약·요청) | 편집 사용 | 정지 / 정지 이미지 |
|---|---|---|---|
| 2.3초 | 5초 | 2.3초 | 0 / 0 |
| 5초 | 5초 | 5초 | 0 / 0 |
| 5.1초 | **5초** | 5초 | 0.1초 / 0 |
| 7초 | 10초 | 7초 | 0 / 0 |
| 10초 | 10초 | 10초 | 0 / 0 |
| 12초 | 10초 | 10초 | 1.5초 / 0.5초 |
| 7초 + `SLOW_MOTION` | 5초 | 5초(1.4배) | 0 / 0 |

**5.1초 장면의 판단**:

- 지시는 "5초 초과 10초 이하 필요 → 10초"였다. 그러나 기존 승인 계획 정책은 "덮을 수 있는 가장 짧은 클립 + 1.5초 이하 정지"다. 그래서 필요한 영상 분량은 5초이고 생성 요청도 5초다.
- 기존 승인 기능을 바꾸지 않는다는 조건에 따라 이 정책을 유지했다. 비용도 더 낮다.
- 0.1초 정지 대신 10초 생성을 원하면 `MAX_FREEZE_MS` 정책 변경이 필요하다(별도 결정).

**변경하지 않은 것**:

- `generate_audio=false`
- 720p
- 무음 할인 미반영(정가 예약)
- 10초 초과 장면의 기존 정지·정지 이미지 꼬리 정책

## 3. FLUX·Wan 비용 정책

- 코드는 바꾸지 않았다. 실패·4xx·불명확한 결과는 기존대로 예약 최대액으로 정산한다(0원으로 간주하지 않는다).
- 공급자 활성화 승인, 공급자 문의 문안, 공식 근거는 그대로 보존했다([미해결 조건 §6·§7](../v2/V2-05_PAID_OPERATION_OPEN_ITEMS.md), [문의 문안](../v2/V2-05_PROVIDER_INQUIRIES.md)).

## 4. 테스트

| 요구 | 테스트 |
|---|---|
| 승인된 위험 수용 범위 | `PaidOperationPolicyTest.recordedRiskAcceptanceOpensOnlyTheGeminiTtsSkuWithItsFlagStillFalse`(플래그 `false` 유지, 예약 최대액은 검증 SKU와 같음) |
| 위험 수용 미승인 시 기존 차단 | 같은 테스트, `propertiesBindTheAcceptanceSeparatelyFromTheVerificationFlag`, 기존 `SupplierContractTest.ttsDispatchIsBlocked…` |
| 다른 공급자·모델로 전파 금지 | `riskAcceptanceNeverSpreadsToAnotherSupplierOrModel`(FLUX, Wan, 다른 Gemini TTS 모델 → OUT_OF_SCOPE, FLUX 견적 차단) |
| 수용 기간·가격 기간·필수값 | `anAcceptanceOutsideItsWindowOrBeyondThePriceVersionIsInvalid` |
| 가격 만료·청구 대조·권리·비활성 | `everyOtherGateStillAppliesUnderAnAcceptance` |
| 실제 사용량과 감사 기록 | `aSendUnderTheAcceptanceRecordsActualUsageAndTheDecision`(usage 금액 정산, proof·계보의 결정 참조) |
| 예산 초과 시 후속 차단 | `PlanningExecutionIT.narrationBilledAboveItsReservationIsRecordedAndBlocksFurtherPaidDispatch`(실제 앱 실행기·비용·DB로 확인한 항목은 아래 참조), 기존 `ProductionCostIT.overrunsAreRecordedAndBlockSubsequentSpending`(후속 효과 REJECTED) |
| UNKNOWN 자동 재발송 금지 | 기존 `lostTtsReplyIsUnknownAndNeverResent`, `dispatchedMediaOperationWithoutEvidenceIsNeverResentAfterRestart` |
| Wan 2.3·5·5.1·7·10(·12)초 | `MediaPlannerTest.generatedClipLengthIsAnAcceptedSupplierValueAndTheEditFollowsTheScene`(생성·편집·정지 길이, 비용=생성 길이, 타임라인 유효, 슬로모션) |
| 견적·예약·payload 일치 | `acceptedClipLengthIsQuotedReservedAndSentUnchanged` ×2(5·10초: 견적 = 초 × 정가, payload `duration` 동일, `generate_audio=false`) |
| 잘못된 길이 차단 | `anUnacceptedClipLengthIsBlockedBeforeReservationButStillBindsForRecovery` ×5(2·3·6·7·9초: 견적 차단, 전송 0, 바인딩은 유지) |
| 잘린 클립의 움직임 근거 | `MediaPlannerTest.motionEvidenceCountsOnlyForTheEditedFootage` |
| 기존 동결·접수 복구, V2-05·V2-04 호환 | 전체 회귀(아래) |

`narrationBilledAboveItsReservation…`에서 실제 앱 실행기·비용·DB로 확인한 것:

- 인정 비용 ≥ 50원으로 예약보다 크고, 예약 잔액은 0이다.
- `spending_blocked`가 설정된다.
- IMAGE 등 후속 operation은 0건이다.

### 실행 결과

환경: Windows, 격리 MariaDB 11.8.2(127.0.0.1:3431, binlog ON), FFmpeg 9.1, 보호 실행기(`S:\s\pol-20261201-1`), V2-04 인수 fixture.

명령: `gradlew.bat --no-build-cache --rerun-tasks :backend:test :backend:integrationTest :backend:bootJar` → BUILD SUCCESSFUL(11분 39초)

| 범위 | 결과 |
|---|---|
| 단위 | 418건, 실패 0, 건너뜀 2(Linux 보호 실행, 수동 E2E 도구). `PaidOperationPolicyTest` 13, `MediaPlannerTest` 7, `SupplierContractTest` 19, 보호 FFmpeg 7/7 |
| 통합 | 314건, 실패 0, 건너뜀 1(조건부 live Edge). `PlanningExecutionIT` 67(신규 1), `ProductMediaIT` 20/20, `ProductionCostIT` 9 |
| bootJar | 성공 |
| 프런트 | 변경 없음 |

CI: 이 브랜치를 push 대상에 추가했다(`.github/workflows/ci.yml`). 결과는 STATE에 기록한다.

## 5. 운영 설정 예시 (값은 운영 환경에서 결정)

```yaml
ai-studio.production.media.providers.skus[0]:
  namespace: gemini
  sku: gemini-3.8-flash-tts
  maximum-charge-verified: false          # 바꾸지 않는다
  maximum-charge-risk-accepted-by: <승인자>
  maximum-charge-risk-accepted-at: <ISO-8601 UTC>
  maximum-charge-risk-accepted-until: <ISO-8601 UTC, valid-until 이전>
  maximum-charge-risk-decision-ref: "DECISIONS.md#V2-05 Gemini TTS 제한적 청구 위험 수용"
```

## 6. 남은 사항

- **독립 검수**: 이 변경의 독립 검수(Codex)와 사용자 승인이 필요하다.
- **사용자 결정**:
  - 5.1초 장면의 정지 정책(위 §2)
  - FLUX·Wan `maximumChargeVerified`
- **IT 범위 밖**: 실제 Wan 발송과 잘린 클립 렌더는 IT에 없다(fixture가 fal을 호출하지 않음). 단위·계약 테스트와 기존 렌더 회귀로 대체했다.
