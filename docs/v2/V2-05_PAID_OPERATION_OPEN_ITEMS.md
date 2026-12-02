# V2-05 유료 운영 미해결 조건 최종 정리

2026-12-01 KST · 작성 Claude Code

- 기준: [유료 운영 계획 §10](V2-05_PAID_OPERATION_READINESS_PLAN.md)의 발송 스위치 활성화 조건, 2026-12-01까지의 결정과 검토 결과
- **결론**: 실제 유료 운영은 아직 시작할 수 없다.
- **갱신(2026-12-01)**: Gemini TTS는 사용자의 제한적 위험 수용으로 B1이 정책상 해소됐다(플래그는 `false` 유지, [계획 §4-1](V2-05_PAID_OPERATION_READINESS_PLAN.md)). Wan 요청 길이는 5·10초 계약으로 수정했다(`v2/05-paid-policy`).

## 1. 제작 차단 (해소 전 발송 불가)

| # | 조건 | 현재 상태 | 해소 방법 | 담당 |
|---|---|---|---|---|
| B1 | Gemini TTS 최대 청구 근거 | **정책상 해소**: 공식 보장은 없고 `false`를 유지한다. 사용자가 제한적 위험을 수용했다(2026-12-01). 운영 설정에 위험 수용 기록을 넣어야 발송된다. 공급자 문의는 **미발송** | [문의 문안 §1](V2-05_PROVIDER_INQUIRIES.md) 발송과 답변, 또는 사용자의 위험 수용 결정. 대체 SKU(Chirp 3: HD)는 보류 | 사용자 |
| B2 | FLUX·Wan `maximumChargeVerified` | 공식 근거는 §6에 정리했다. FLUX는 승인 판단에 필요한 근거를 갖췄다(4xx·취소 과금만 미명시). **Wan은 앱이 2~10초 임의 길이를 요청할 수 있는데 공식 스키마는 5·10·15초만 허용한다**(§6-2) | FLUX: 사용자 결정. Wan: 앱의 요청 길이를 5·10초로 제한하는 수정(별도 승인)과 [문의 §2](V2-05_PROVIDER_INQUIRIES.md) 6번 답변 전에는 승인하지 않는 것을 권고 | 사용자(수정은 Codex·Claude) |
| B3 | `billingReconciled` 운영 설정 반영 | 집계 단위 대조를 수용했고 **승인 가능**으로 기록함. 운영 설정에는 미반영 | 운영 설정 적용 시 반영(사용자 승인 범위) | 사용자·Codex |
| B4 | 공급자 권리 기록 | FLUX: 근거 있음(약관 §4(a) 해석 미확인). Wan: "Commercial use" 배지만 있고 라이선스명 미확인. Gemini: 소유권 비주장, 명시적 허용 문구 없음. 공급자 문의는 **미발송** | [문의 §2](V2-05_PROVIDER_INQUIRIES.md) A항 답변 또는 사용자의 위험 수용. SKU별 `rights*` 기록 확정 | 사용자 |
| B5 | 음원 사전 검증 수정 통합 | **해소.** AP-R01~R03 CLOSED(Codex 최종 재검수), 사용자 구현 승인. 최종 통합 검수 SHA `5f00151592347e4a859f5c1f772847ac4d16f8b0`(`review/v2-05-audio-final`) | 해당 없음. `v2/05-final`·integration 병합은 별도 승인 | 완료 |
| B6 | 운영 음원 카탈로그 확정 | **사용자 결정(2026-12-01)**: `oga-run-cloth`(OGA-BY 3.0, CC0 오기록)와 `oga-room-fridge`(환경 녹음) 격리. 예상 운영 수량 **155개** | Codex가 실제 운영 카탈로그를 확정한다(새 `libraryId`, 해시·권리 기록, `QUARANTINE.json` 반영). `running`·`lab` 태그 음원이 없어지므로 해당 필수 큐는 발송 없이 대기한다 | Codex |
| B7 | 운영 DB migration | 적용·백업 승인 전(V17·V18 포함) | 적용 계획과 백업을 승인하고 실행한다 | 사용자 승인, Codex |
| B8 | 운영 설정 | 미구성. 필요 항목: 키(환경변수), SKU 3개(단가·`priceVersion`·`validUntil`·권리), `audio-library-root`, `verified-documents-root`, `worker.exchange-root`, 보호 실행기(전용 ≤32 GiB scratch, FFmpeg·폰트 해시) | [계획 §6](V2-05_PAID_OPERATION_READINESS_PLAN.md)대로 구성한다. 발송 스위치는 false 유지 | 사용자·Codex |
| B9 | 첫 소재의 검증 자료 | 미준비 | 공식·1차 자료를 확인한 JSON을 Worker가 쓸 수 없는 폴더에 둔다([계획 §8](V2-05_PAID_OPERATION_READINESS_PLAN.md)) | 사용자 |
| B10 | 발송 스위치 활성화와 첫 영상 지출 상한 | 미승인 | B1~B9 해소 후 서면 승인(`real-dispatch-enabled=true`, 최대 3,000원) | 사용자 |

## 2. 제작 직전 확인 (매 세션)

| # | 조건 | 기준 |
|---|---|---|
| S1 | 환율 등록 | 1,851.3원/USD 이상. 세금·수수료 포함, 72시간 이내, 2인 대조. 실효 환율(fal 1,371.6원, Gemini 약 1,342원)보다 높게 유지 |
| S2 | 가격 유효 기간 | Gemini TTS 2026년 단가는 2026-12-31까지다. 2027-01-01부터 2배이므로 새 가격 버전이 필요하다 |
| S3 | 공급자 잔액·자동 충전 | 두 계정 모두 자동결제 OFF 확인됨. fal 잔액은 $19.37(2026-12-01). 세션 직전에 다시 확인 |
| S4 | Worker CLI 과금 차단 | Claude 추가 사용 크레딧 OFF, Codex 추가 크레딧 0과 자동 충전 OFF, API 키 환경변수 없음([Worker 절차 §2](../guides/V2-05_FIRST_IFNOVA_WORKER_RUNBOOK.md)) |
| S5 | 보호 scratch 여유 | `S:` 여유 ≥ 5 GiB + 남은 attempt 디렉터리 수 × 1 GiB. 오래된 디렉터리 정리는 사용자 승인 후 |

## 3. 미확인으로 남기는 범위 (제작을 막지 않음, 기록 유지)

- **청구 대조**: 호출 단위 대조, 세금·수수료, Gemini 카드 결제 8,000원의 성격, 추가 요청 2회의 정체(비용 영향 없음)
- **음원**: 160·157개 모두 Content ID 미등록과 제3자 권리는 공개 자료로 확인할 수 없다. 첫 영상에서 선택된 음원은 사람이 청취한다.
- **Wan I2V 무음 25% 과금**: 근거는 기록했지만 최대 예약에 반영하지 않는다.

## 4. 범위 밖 (별도 승인)

- YouTube 업로드, AI 콘텐츠 고지, OGA-BY 등 표기 의무 음원의 게시 설명 표기(V2-06)
- 무인 Worker 반복 실행
- Cloud TTS Chirp 3: HD 연동(보류)
- 재생성과 두 번째 영상(건별 승인, 요청당 최대 3,000원)

## 5. 권장 진행 순서

1. **병행**:
   - B6 운영 카탈로그 확정(Codex)
   - B1·B2·B4 문의 발송 여부 결정과 발송(사용자)
   - Wan 요청 길이 제한 수정의 승인 여부(사용자)
2. **답변 후**: B1·B2·B4 결정 → B3·B8 운영 설정
3. B7 migration 승인·적용 → B9 검증 자료
4. 2026-12-31 이전 제작을 목표로 하면, 연말 가격 유효 기간(S2)을 고려해 B10 승인 일정을 잡는다.

## 6. FLUX·Wan 최대 청구액 승인에 필요한 공식 근거 (2026-12-01 확인)

앱은 발송 전에 `ProviderInputs.quote`의 최대액을 예약하고, 4xx나 불명확한 결과는 예약 최대액으로 정산한다. `maximumChargeVerified=true`는 공급자의 실제 청구가 이 예약을 넘지 않는다는 근거가 있을 때만 준다.

### 6-1. FLUX Schnell (`fal-ai/flux/schnell`)

| 근거 | 내용 |
|---|---|
| 공식 단가 | [모델 페이지](https://fal.ai/models/fal-ai/flux/schnell): "Your request will cost $0.003 per megapixel." / "Images are billed by rounding up to the nearest megapixel." |
| 앱 최대액 | $0.003 × ceil(가로×세로 / 1,000,000). 어댑터는 `num_images: 1`을 고정하고 요청 크기를 동결 입력에서 보낸다 |
| 실제 청구 대조 | Spike 3회·3MP·$0.009 = fal 사용 CSV와 정확히 일치([청구 대조 §2](../reports/V2-05_BILLING_RECONCILIATION.md)) |
| fal 공통 과금 | 성공 출력만 청구, 서버 오류(≥500)·큐 대기 무료([계획 §3](V2-05_PAID_OPERATION_READINESS_PLAN.md)에 기록된 과금 문서) |
| 남은 공백 | 4xx 거부·취소의 과금이 공식 문서에 없다. 앱은 이 경우 예약 최대액(이미지 1장 값)으로 정산하므로, 앱 기록이 실제 청구보다 작아지지는 않는다 |

**판단 자료**: 단가·올림 규칙·실제 청구가 서로 일치한다. 남은 공백은 4xx·취소 과금 하나다. 승인 여부는 사용자가 결정한다(문의 §2 7·8번 답변을 기다릴지 포함).

### 6-2. Wan 2.6 I2V Flash (`wan/v2.6/image-to-video/flash`)

| 근거 | 내용 |
|---|---|
| 공식 단가 | [모델 페이지](https://fal.ai/models/wan/v2.6/image-to-video/flash): "$0.05 per second for 720p, $0.075 per second for 1080p" |
| 할인 | [API 탭](https://fal.ai/models/wan/v2.6/image-to-video/flash/api): 무음(`generate_audio=False`)은 25%. 앱은 항상 무음·720p로 보내며 최대 예약은 할인 전 정가를 유지한다 |
| 실제 청구 대조 | Spike 2회(각 5초) $0.125 = 10초 × $0.05 × 25%로 CSV와 일치 |
| **공식 길이 제약** | 같은 API 탭의 입력 스키마: `duration`은 `"enum": ["5", "10", "15"]`, "Choose between 5, 10 or 15 seconds." |
| **앱과의 차이** | 앱은 2~10초의 정수 길이를 견적하고 계획에서 고른다(`RealMediaWork` 견적 2~10초, `ProviderInputs.Video` 2~10초 허용, `MediaPlanner`는 장면을 덮는 가장 짧은 길이를 선택). 따라서 3·4·6~9초가 요청될 수 있다 |

**이 차이가 남기는 위험**:

- 공식 스키마 밖의 길이는 거부(4xx)될 가능성이 높다. 그러면 앱은 예약 최대액으로 정산하고, 클립이 없어 단계가 실패한다(비용 기록은 보수적).
- 반대로 공급자가 거부하지 않고 5·10초로 올려 처리하면, 실제 청구가 예약(요청 초 × 단가)을 넘을 수 있다. 예: 3초 예약 $0.15에 5초 청구 $0.25(정가 기준).
- 이 경로는 Spike(5초)와 Fake E2E(I2V 미발송)에서 실행된 적이 없다.

**권고**:

- 별도 승인 후 앱의 I2V 견적·계획 길이를 공식 허용값(5·10초)으로 제한한다. 제품 코드 변경이라 이번에는 하지 않았다.
- [문의 §2](V2-05_PROVIDER_INQUIRIES.md) 6번으로 허용값 밖 요청의 처리와 과금을 확인한다.
- 그 전에는 Wan의 `maximumChargeVerified`를 true로 바꾸지 않는다.
- I2V 없이 정지 이미지만으로 제작하려면 운영 설정의 승인 SKU에서 Wan을 빼는 방법도 있다(앱은 견적이 없으면 I2V를 계획하지 않는다).

## 7. 2026-12-01 정책 변경 반영

| 항목 | 변경 |
|---|---|
| B1 | Gemini TTS 제한적 위험 수용. 운영 설정에 `maximumChargeRisk*` 4개 값을 넣고, 수용 기간은 가격 `validUntil` 이전으로 한다 |
| B2 (Wan) | 생성 요청 길이를 5·10초로 제한하는 수정을 구현했다(견적·예약·동결·payload 일치, 그 밖의 길이는 예약 전 차단). Wan `maximumChargeVerified` 결정은 사용자에게 남아 있다 |
| B2 (FLUX) | 변경 없음. 사용자 결정 대기 |
| 운영 예산 | 3,000원은 운영 예산이며 절대 상한이 아니다(TTS 청구 불확실성). 예약 초과 정산 시 그 요청의 후속 유료 발송이 차단된다 |

## 8. 독립 검수 결과 (2026-12-01)

- 유료 정책 수정 PP-R01~R03이 CLOSED됐다([Claude 최종 독립 검수](../reviews/V2-05_PAID_POLICY_FINAL_CLAUDE_REVIEW.md), 대상 `cb2837b`). 상태는 사용자 최종 승인 대기다.
- **B1**: Gemini TTS 위험 수용을 운영 설정에 넣을 때 다음이 모두 필요하다.
  - `maximumChargeRisk*` 4개 값
  - `maximumChargeRiskContract`(공급자·모델·SKU·가격 버전·가격 만료·범위)
  - 모델이나 가격 버전이 바뀌면 새 승인이 필요하다.
- **B2 (Wan)**: 필요 5초 이하 → 5초, 5초 초과 10초 이하 → 10초 생성. 10초 초과는 명시된 정지 연출(1.5초 이내)이 아니면 I2V 대상에서 빠진다. FLUX·Wan `maximumChargeVerified`는 여전히 사용자 결정이다.

## 8. V2-05B 제안에 따른 추가 미결 사항 (2026-12-02, PROPOSED)

[V2-05B 설계](V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md)가 승인되면 새 요청에 다음이 추가로 필요하다. 기존 B1·B2 항목은 그대로다.

| 항목 | 내용 |
|---|---|
| 이미지 SKU | 참조 이미지 모델 SKU의 가격 버전, 최대 청구 근거, 권리 기록, 실제 청구 대조. FLUX Schnell SKU는 기존 요청 재현용으로만 남는다 |
| NOVA 레퍼런스 | 로고 제거본 등록과 권리 증빙(Pollo 생성물의 상업 이용 조건) |
| Wan 무음 단가 | 무음 할인 여부를 실제 청구로 확인하기 전까지 정가로 예약 |
| Pollo 비교 | 유료 시험이므로 조합·횟수·예산을 사용자가 승인 |

### 8-1. V2-05B 2차 추가 (2026-12-02, PROPOSED)

| 항목 | 내용 |
|---|---|
| 운영 예산 충돌 | AI 클립 전용 기본 경로는 50초 예시에서 예약 기준 약 6,100원 이상(Wan 정가 $0.05/초 + 이미지 10장)이다. 영상당 3,000원 운영 예산을 넘는다. [설계 §13](V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md#13-비용예산과-provider-정책) |
| Wan 무음 단가 | 무음 $0.025/초(720p)는 추정이다. 표시 단가에 25%를 다시 곱하지 않는다. 실청구 확인 전까지 정가로 예약한다 |
| 새 유료 SKU | Claude 작성·수정, GPT 검수, Vision 검수(이미지·영상) |
