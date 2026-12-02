# V2-05 실제 유료 운영 사전 검증 계획

**PLANNED · 사용자 승인 대기** · 2026-12-01 KST · 작성 Claude Code

- 기준: 제품 승인 SHA `v2/05-final` `b85e58e3015632ca26d0db98a9069cb5766221e8`([승인 기록](../../DECISIONS.md#v2-05--v2-05a-구현-최종-승인-2026-12-01-kst))
- 이 계획은 실제 유료 운영을 허가하지 않는다. 각 단계(R0~R5)는 사용자 승인으로만 진행한다.
- 승인 전까지 다음을 유지한다.
  - 실제 발송 스위치 `real-dispatch-enabled=false`
  - 승인 SKU의 `maximumChargeVerified`·`billingReconciled` 미설정(앱이 `PROVIDER_MAX_CHARGE_UNVERIFIED`·`PROVIDER_BILLING_UNRECONCILED`로 발송 거부)
  - 운영 DB 변경, 무인 Worker, 업로드 없음
- 기존 증거와 공식 자료를 우선 쓰고 새 유료 실험은 계획하지 않는다. 추가 지출이 필요한 경우는 §10에 따로 표시한다.
- 준비 자료: [청구 대조·환율 검토·첫 영상 작업 순서](V2-05_PAID_READINESS_PREP.md), [음원 라이브러리 가이드](../guides/AUDIO_LIBRARY_GUIDE.md)

## 1. 기존 Spike 호출 내역

출처: [S2~S4 보고서](https://github.com/Hjinsu/ai-studio/blob/d4d42e1/docs/reports/V2-05_SPIKE_S2-S4_REPORT.md)(`v2/05-spike` `d4d42e1`). 원장 `C:\Users\rlead\AI-Studio-V2-05-Spike\{S2,S3,S4}\calls.jsonl`, 해시 `SHA256SUMS-S2-S4.txt`.

| 실험 | 공급자·SKU | 호출 | 산정 비용(원장) | 비고 |
|---|---|---:|---:|---|
| S2 TTS | Gemini `gemini-3.8-flash-tts`, Puck | 8 | 67원 | 토큰 사용량 기록. CAPTEST 1회로 `max_output_tokens` 상한에서 잘림(`incomplete`)과 청구 토큰 ≤ 상한 관측 |
| S3 이미지 | fal `fal-ai/flux/schnell` 720×1280 | 3 | 18원 | 1MP 올림 청구 |
| S4 영상 | fal `wan/v2.6/image-to-video/flash` 5s 720p | 2 | 926원 | 실제 피사체 움직임 합격 |
| S4 영상 | fal `wan/v2.6/text-to-video` 5s | 1 | 926원 | 비추천(지시 준수 낮음, 오디오 강제) |
| 합계 | | **14** | **1,937원** | 환율·부가세·수수료 포함 가정 1,851.3원/USD. 실패·재시도 0. Nano Banana 3회 보류 |

- S1(대본)은 구독 기반 사용자 실행 Worker로 수행했다. API 과금 대상이 아니다.
- **콘솔 실제 청구액 대조는 아직 하지 않았다**(Gemini AI Studio Billing, fal Usage). §2의 R1이 이것을 처리한다.

## 2. 실제 청구와 내부 계산 비용 대조(R1, 추가 지출 0원)

**사용자가 할 일**: 두 콘솔에서 2026-11-27~28(UTC) 사용 내역을 내보낸다(CSV 또는 화면 캡처). 결제 영수증과 카드 청구서(원화 결제액, 해외 결제 수수료)도 함께 준비한다. 계정 정보와 카드번호는 가린다.

**대조 방법**(Claude·Codex가 원장과 비교):

1. 호출 단위 대조
   - Gemini: 원장의 입력·출력 토큰 × 단가와 콘솔의 SKU별 사용량·금액
   - fal: request ID별 `unit`(megapixels/seconds)·수량·금액
2. 통화 단위 대조: USD 청구 합계와 원장 USD 합계의 차이. 허용 오차는 공급자 표시 반올림 범위다.
3. 원화 환산 대조: 카드 원화 결제액 ÷ USD 청구액으로 실효 환율을 계산하고, §4의 등록 환율 규칙과 비교한다.

**판정**:

| 결과 | 조치 |
|---|---|
| 모든 SKU에서 실제 청구 ≤ 원장 산정, 실효 환율 ≤ 등록 환율 | 해당 SKU에 `billingReconciled=true` 근거 확보 |
| 내역 단위가 거칠어(일 합계 등) 호출별 대조가 불가능 | 합계 대조로 갈음할지 사용자가 결정한다. 갈음하지 않으면 §10의 선택적 보정 호출로 판단 |
| 초과 청구 | 해당 SKU 운영 보류. 원인(단가 변경, 무음 할인 미적용, 4xx 과금 등)을 기록하고 재승인 |

결과 문서: `docs/reports/V2-05_BILLING_RECONCILIATION.md`. 원본 청구 증빙은 Git 밖에 보관한다.

## 3. 현재 사용할 SKU별 공식 가격

공식 페이지 재확인: 2026-12-01 KST. 운영 직전에 다시 확인하고 `priceVersion`과 `validUntil`에 반영한다.

| 역할 | SKU | 공식 단가(USD) | 청구 단위·특이사항 |
|---|---|---|---|
| 내레이션 | Gemini `gemini-3.8-flash-tts`(Standard) | 입력 $0.50 / 출력(오디오) $9.00 per 1M 토큰. **2027-01-01부터 $1.00 / $18.00(2배)** | 오디오 25토큰/초. Batch·Flex는 사용하지 않는다(동기 단일 호출). [가격](https://aistudio.google.com/docs/pricing) |
| 정지 이미지 | fal `fal-ai/flux/schnell` | $0.003 / 메가픽셀 | 메가픽셀 단위 올림. 720×1280 = 1MP. [모델](https://fal.ai/models/fal-ai/flux/schnell) |
| AI 영상 | fal `wan/v2.6/image-to-video/flash` | 720p $0.05/초, 1080p $0.075/초 | 요청 길이(5·10초) × 초 단가. 운영은 720p. [모델](https://fal.ai/models/wan/v2.6/image-to-video/flash) |

- fal 공통 과금 규칙: 성공 출력만 청구된다. 서버 오류(HTTP ≥500)와 큐 대기는 무료다. 4xx와 취소의 과금은 공식 문서에 명시가 없다. [과금](https://fal.ai/docs/documentation/model-apis/pricing)
- 앱은 4xx 거부나 불명확한 결과를 **예약 최대액으로 정산**한다(보수적 처리).
- Gemini TTS 가격 버전의 `validUntil`은 2026-12-31 이전으로 둔다. 2027년 운영에는 2배 단가의 새 가격 버전이 필요하다.
- Spike 승인 단가는 KST 2026-12-30 19:00 전에 끝나는 호출에만 유효했다.

## 4. SKU별 최대 청구 근거와 환율·세금·수수료

앱이 발송 전에 예약하는 최대액(`ProviderInputs.quote`)은 다음과 같다.

| SKU | 최대액 공식(원통화) | 근거 | 남은 공백 |
|---|---|---|---|
| Gemini TTS | (입력 상한 × 입력 단가 + `max_output_tokens` 1,700 × 출력 단가) / 1M. 입력 상한 = 요청 UTF-8 바이트 + 256(토큰 수 ≤ 바이트 수) | `max_output_tokens`를 항상 지정한다. CAPTEST에서 상한 도달 시 `incomplete`와 청구 ≤ 상한을 1회 관측했다 | **공식 문서에 "청구 ≤ max_output_tokens" 보장 문구가 없다.** R1 청구 대조로 관측 근거를 보강한다. **사용자 결정(2026-12-01): 위험 미승인** → `maximumChargeVerified=false` 유지([준비 자료 §3](V2-05_PAID_READINESS_PREP.md)). 2026-12-01 공식 문서 재조사(가격·모델·음성 생성·토큰·청구)에서도 보장 문구 없음. 사용량·청구액은 계정 집계로 일치. 글자 단위 대체 SKU(Cloud TTS Chirp 3: HD) 연동은 보류. **사용자 결정(2026-12-01, 변경): 이 SKU에 한해 제한적 청구 위험을 수용**한다. 플래그는 `false` 그대로이고, 위험 수용은 별도 기록(`maximumChargeRisk*`)으로 발송을 허용한다(§4-1) |
| FLUX schnell | $0.003 × ceil(가로×세로/1,000,000) | 공식 페이지의 올림 규칙 | 4xx 과금 여부 미명시(예약 최대액으로 정산) |
| Wan I2V flash | $0.05 × 생성 요청 초(5 또는 10만 허용) | 공식 초 단가, Spike 2회 | 확인(2026-12-01): 무음 영상(`generate_audio=false`)은 정가의 25%로 청구된다([API 탭](https://fal.ai/models/wan/v2.6/image-to-video/flash/api)). Spike 2.5초·$0.125와 일치. 운영 어댑터는 항상 `generate_audio=false`를 보낸다. **최대 예약은 할인 전 정가를 유지**(할인은 승인 가격에 포함되지 않음) |

**환율·세금·수수료 규칙**:

- 현재 앱의 원화 예약은 원통화 최대액 × 등록 환율(올림)이다. 세금·수수료를 별도로 더하는 인자(`ProductionMediaBudget.maximumKrw`)는 아직 실행 경로에 연결되어 있지 않다(BACKLOG).
- 따라서 **환율을 등록할 때 세금과 수수료를 포함한 보수적 값**을 넣는다. 예시 산식은 `시장 환율 × (1 + 부가세 10%) × (1 + 카드 해외결제 수수료) + 여유분`이다. R1에서 확인한 실효 환율 이상이어야 한다.
- Spike에서 쓴 1,851.3원/USD를 하한 참고값으로 쓴다.
- 환율 유효기간은 72시간(`exchange-rate-validity`)이다. 제작 세션마다 관리자 화면에서 다시 등록한다. 만료되면 신규 예약이 거부된다.
- 실제 부가세 과세 여부(Google, fal)와 카드 수수료율은 R1의 청구서로 확정한다.

**SKU별 예시 최대액**(1,950원/USD로 가정한 계산값이며 승인값이 아니다):

| 항목 | 2026년 단가 | 2027년 단가 |
|---|---:|---:|
| TTS 1회(입력 약 1.3만 토큰 가정) | 약 43원 | 약 86원 |
| FLUX 1장 | 약 6원 | 약 6원 |
| Wan I2V 5초 | 약 488원 | 약 488원 |
| Wan I2V 10초 | 약 975원 | 약 975원 |

## 4-1. Gemini TTS 제한적 청구 위험 수용 정책 (사용자 결정 2026-12-01)

| 항목 | 내용 |
|---|---|
| 대상 | **Gemini `gemini-3.8-flash-tts`(NARRATION) 하나.** 기존 모델과 Puck 음성을 유지한다 |
| 검증 플래그 | `maximumChargeVerified=false`를 유지한다. 위험 수용은 이 플래그를 바꾸지 않고 별도 기록으로 관리한다 |
| 수용 기록 | SKU 설정의 `maximumChargeRiskAcceptedBy`, `maximumChargeRiskAcceptedAt`, `maximumChargeRiskAcceptedUntil`, `maximumChargeRiskDecisionRef`(이 결정의 `DECISIONS.md` 항목). 하나라도 없거나, 유효 기간 밖이거나, 가격 `validUntil`을 넘으면 발송이 차단된다(`PROVIDER_RISK_ACCEPTANCE_INVALID`) |
| 범위 제한 | 다른 공급자·모델에 기록해도 효력이 없다(`PROVIDER_RISK_ACCEPTANCE_OUT_OF_SCOPE`). 대상 SKU는 코드에 고정돼 있다 |
| 유지되는 통제 | 가격 유효 기간, 청구 대조(`billingReconciled`), 권리 기록, 요청별 보수적 예약(입력 상한 + `max_output_tokens` × 출력 단가), 입력·출력 토큰 제한, 영상당 3,000원 운영 예산, 자동 재호출 금지, UNKNOWN 자동 재발송 금지, 실제 사용량 기록, 예약 초과 시 후속 유료 발송 차단 |
| 감사 기록 | 위험 수용에 기대어 보낸 TTS는 정산 증빙(원장 proof)에 `maximum charge unverified, user risk accepted (<decisionRef>)`를 남긴다. 결과 음성 자산의 계보에도 `maximumCharge: USER_RISK_ACCEPTED`와 결정 참조를 남긴다. 발송 permit과 같은 트랜잭션에 결정·비용 계약을 저장하므로 오류 또는 UNKNOWN에도 추적 가능하다 |
| 최초 운영 | 사용자 직접 승인 방식으로 제한한다: 사용자 실행 Worker, 발송 스위치·첫 영상 지출 승인, 짧은 수용 기간(제작 세션 단위 권장) |
| 하지 않는 것 | Chirp 3: HD 등 대체 TTS 연동, 추가 유료 Spike |

## 5. 영상당 3,000원 운영 예산

**3,000원은 보수적으로 관리하는 운영 예산이며, 실제 비용의 절대 상한을 보장하지 않는다.** Gemini TTS는 공식 최대 청구 보장이 없으므로(§4), 공급자가 예약보다 많이 청구하면 실제 비용이 3,000원을 넘을 수 있다. 이 경우 실제 사용량이 비용으로 기록되고, 그 요청의 후속 유료 발송은 차단된다(아래 마지막 항목).


- 요청 생성 시 한도는 `min(채널 예산, 3,000원)`이다(`ProductionMediaBudget.requestLimit`).
- 발송마다 같은 요청 잠금 안에서 `인정 비용 + 미확정 노출(UNKNOWN 등) + 이번 최대액 ≤ 한도`를 확인한다(`permits`). 넘으면 발송하지 않는다.
- 미디어 계획은 TTS 실측 뒤 남은 잔액 안에서 I2V·이미지 조합을 고른다. 적합한 조합이 없으면 발송 없이 `MEDIA_PLAN_HOLD`로 대기한다.
- 실패나 4xx는 예약 최대액으로 정산된다. UNKNOWN은 예약을 유지한 채 격리되고 자동 재발송하지 않는다. 그 결과 남은 잔액이 줄어 후속 발송이 보수적으로 막힌다.
- 재생성은 새 요청(새 3,000원 한도)이므로 건별 사용자 승인이 필요하다.
- 정산 금액이 예약 최대액을 넘으면 그 요청의 지출이 즉시 차단된다(`spending_blocked`). 이후 같은 요청의 어떤 유료 단계도 예약·발송하지 않는다.

## 6. 최초 영어 IFNOVA 영상 제작 설정(R3)

| 항목 | 값 |
|---|---|
| 채널 | 언어 `en-US`, 기본 유형 SHORTS, `realMedia.contentStrategy=ifnova`(서버가 en-US·SHORTS를 강제), 자막 OFF, 예산 정책 SHORTS ≥ 3,000원 |
| 요청 | `pipelineVersion: "v2-media-2"`. 프로필에 언어, 전략 해시, 동결 지시문, Puck 스타일, `supplierMode=REAL`이 동결된다 |
| 앱 설정(Git 밖) | 다음을 설정한다. 키 값은 환경변수로만 넣고 저장소·로그에 남기지 않는다. |
| 보호 실행기 | Windows 전용 32 GiB 이하 scratch 볼륨(`S:`), FFmpeg/FFprobe 해시 고정, 폰트 해시 |
| DB | 운영 DB 적용은 별도 승인 항목이다. V17·V18을 포함한 migration 적용 계획과 백업을 먼저 승인받는다 |

앱 설정 항목:

- `real-pipeline-enabled=true`
- `real-dispatch-enabled=false`(R5에서만 true)
- `providers.skus[]` 3개: 단가, `priceVersion`, `validUntil`, 권리 기록(`rightsLicense`·`rightsEvidenceRef`·`rightsVerifiedBy`·`rightsVerifiedAt`·`rightsConditions`)
- Gemini TTS SKU에만 위험 수용 기록(§4-1): `maximumChargeRiskAcceptedBy`, `maximumChargeRiskAcceptedAt`, `maximumChargeRiskAcceptedUntil`(가격 `validUntil` 이전), `maximumChargeRiskDecisionRef`, `maximumChargeRiskContract`(공급자·실제 모델·SKU·가격 버전·가격 만료·승인 범위). `maximumChargeVerified`는 `false`로 둔다
- `audio-library-root`
- `research.verified-documents-root`
- `GEMINI_API_KEY`, `FAL_KEY`(`key_id:key_secret` 형식)

## 7. BGM·Foley·SFX 음원 라이브러리 준비 상태

- **준비 안 됨.** 지금까지의 E2E는 테스트용 합성 음원 라이브러리만 사용했다.
- 형식: `library.json` schema 1. 음원마다 다음을 기록한다.
  - `category`(BGM·FOLEY·SFX·AMBIENCE·COMEDY_SFX·TRANSITION_SFX), 태그, 길이, `file`, `sha256`, `bytes`
  - `sourceUrl`, `editAllowed`, `attribution`
  - 권리(`source`, `provider`, `license`, `evidenceRef`, `verifiedBy`, `verifiedAt`, `commercialUse`, `publish`, `redistribution`, `conditions`)
- 읽을 때마다 파일 해시를 검증한다. 권리가 미완성이거나 필요한 범주가 없으면 렌더가 `MEDIA_AUDIO_UNAVAILABLE`로 차단된다(발송 비용은 이미 발생한 뒤일 수 있다).
- **사용자가 할 일**: 상업 사용과 YouTube 게시가 허용된 음원(자체 제작, CC0, 구매 라이선스)을 범주별로 최소 수 개씩 확보하고 라이선스 증빙을 보관한다. Claude·Codex가 `library.json` 작성과 해시·권리 검증을 지원한다(무과금).

## 8. RESEARCH 검증 자료 공급 절차

1. 운영자가 소재별 공식·1차 자료(NASA, ESA, 대학, 동료 심사 논문 등)를 직접 확인한다.
2. 문서마다 JSON 1개를 `verified-documents-root`에 둔다. 필드는 `url`(https), `title`, `publisher`, `text`(인용할 원문), `verifiedBy`, `verifiedAt`(ISO-8601)이다.
3. 이 폴더는 **Worker 계정이 쓸 수 없는 위치**여야 한다(V2-05 M02 BACKLOG: 앱이 아니라 설치 권한으로 분리한다).
4. 앱을 재시작하면 문서가 적재된다. Worker는 본문 SHA-256으로만 인용할 수 있고, 서버 검수가 인용문을 원문과 대조한다.
5. 저작권: 원문 `text`는 인용과 검증에 필요한 범위로 제한하고 출처를 유지한다.

## 9. 사용자 실행형 Claude·Codex Worker 절차

- 명령은 `java -jar backend.jar worker run --request <id> [--wait-minutes 30]`이다. 한 번 실행하면 한 단계만 처리하고 종료한다. 무인 반복 실행은 금지다.
- 단계 순서: DISCOVER → (서버 SELECT) → RESEARCH → SCRIPT → SCENES
  1. 앱이 동결 지시문(`request…json`)을 공개한다.
  2. 사용자가 Claude CLI로 초안(`draft…`)을 작성한다.
  3. 사용자가 Codex CLI로 독립 검수본(`result…`)을 작성한다.
  4. 앱이 해시·스키마·검수를 확인한 뒤 1회 채택한다.
- 구독 CLI의 추가 과금 차단 설정을 확인한 상태로 실행한다([외부 Worker 검증](../reports/V2-05_EXTERNAL_AI_WORKER_ROUND2.md)). 자동 재시도는 끈다.
- 거부나 대기(`INSTRUCTIONS_UNAVAILABLE`, 해시 불일치, 검수 차단)가 나오면 파일을 증거로 남기고 사용자 판단으로 다시 실행한다.

## 10. 실제 공급자 발송 스위치 활성화 조건(R5)

아래 조건을 모두 충족하고 사용자가 서면으로 승인해야 `real-dispatch-enabled=true`로 바꾼다.

1. R1 청구 대조 완료. SKU별 `billingReconciled=true` 근거 문서화
2. 최대 청구: FLUX·Wan은 근거 확정 후 `maximumChargeVerified=true`. Gemini TTS는 `false`를 유지하고 사용자 위험 수용 기록(§4-1)으로 발송한다
3. SKU별 권리 기록 완성(공급자 약관, 상업 사용 조건, 검증자, 검증일)
4. 오늘 날짜 기준 유효한 `priceVersion`(2027-01-01 이후에는 TTS 2배 단가)과 72시간 이내 환율 등록(세금·수수료 포함)
5. 음원 라이브러리(§7)와 검증 자료(§8) 준비. 보호 실행기 준비 검사 통과
6. 운영 DB migration 적용·백업 승인과 실행 완료
7. 공급자 콘솔의 자동 충전 OFF와 잔액 상한 확인(Spike와 같은 방식)
8. 첫 영상의 지출 상한(3,000원) 승인

**추가 지출 구분**:

| 구분 | 내용 | 예상 최대 |
|---|---|---:|
| R1 청구 대조 | 기존 Spike 청구서만 사용 | **0원** |
| 선택적 보정 호출 | R1에서 호출별 대조가 불가능하고 사용자가 원할 때만 진행. TTS 1회 + FLUX 1장 + Wan I2V 5초 1회, 각 1회 발송, 재시도 없음 | **약 550원**(1,950원/USD 가정, 승인 시 재산정) |
| 최초 영상 1편 | 실제 앱 요청 1건 | **최대 3,000원**(앱 한도로 강제). 예상 약 1,000~2,000원 |
| 재생성 | 건별 승인. 1건당 최대 3,000원 | 승인 전 0원 |

선택적 보정을 포함한 이번 계획의 최대 추가 지출은 **약 3,550원**이다. 보정이 필요 없으면 **3,000원**이다.

## 11. 실제 영상 제작 중단·복구 절차

- **즉시 중단**: 요청 상세의 취소 버튼(기존 API)을 누른다.
  - 신규 발송이 즉시 멈춘다.
  - 이미 접수된 fal job은 같은 job ID로 증거만 조회해 정산하고, 결과는 채택하지 않는다.
  - TTS는 동기 호출이라 진행 중인 1건만 정산한다.
- **전체 차단**: 다음 중 하나 이상을 한다. 기존 요청의 조회·정산은 계속된다.
  - `real-dispatch-enabled=false`로 바꾸고 앱을 재시작한다.
  - 관리자 지출 제어에서 신규 지출을 차단한다.
- **JVM 중단이나 재시작**: 재시작 후 실행기가 같은 operation·job으로만 복구한다. job ID가 없는 발송은 UNKNOWN으로 격리되고 예약이 유지되며, 자동 재발송하지 않는다.
- **UNKNOWN 처리**: 운영자가 공급자 콘솔에서 독립 증거(request ID, 금액)를 확인한 뒤 기존 `reconcile`(known job 연결) 절차로 정산한다. 증거가 없으면 예약을 유지한 채 보고한다.
- **모드 불일치**(`MEDIA_SUPPLIER_MODE_MISMATCH`/`UNVERIFIED`): 설정을 요청 당시 모드로 되돌리거나 요청을 취소한다. 다른 모드로 발송하지 않는다.
- **HOLD**: 효과음·움직임 검수 화면에서 승인하거나 취소한다.
  - 움직임 승인은 클립의 피사체 움직임 항목만 대체한다. 다른 QC는 그대로 적용된다.
  - `MEDIA_PLAN_HOLD`는 잔액 부족을 뜻한다. 해당 요청은 끝내고 새 요청으로 진행한다.
- **사후 기록**: operation, 원장, 감사 기록을 내보내 `%USERPROFILE%` 아래 증거 폴더에 보관하고 청구서와 대조한다.

## 12. 단계 요약

| 단계 | 내용 | 지출 | 담당 |
|---|---|---|---|
| R0 | 이 계획 승인. 콘솔 자동 충전 OFF와 잔액 확인 | 0 | 사용자 |
| R1 | Spike 청구 대조(§2) | 0 | 사용자 자료 제공, Claude·Codex 대조 |
| R2 | 권리 기록, 음원 라이브러리, 검증 자료 준비(§7·§8) | 0 | 사용자, Claude·Codex 지원 |
| R3 | 운영 설정과 운영 DB migration 계획 승인·적용(§6) | 0 | 사용자 승인, Codex |
| R4 | (선택) 보정 호출(§10) | ≤ 약 550원 | 별도 승인 |
| R5 | 발송 스위치 활성화와 최초 영상 1편, 사용자 인수(음성, 연출, 사실 정확도) | ≤ 3,000원 | 별도 승인, 사용자 실행 Worker |

YouTube 업로드는 이 계획의 범위가 아니다(별도 승인).

> **V2-05B 제안(2026-12-02, PROPOSED)**: 승인되면 새 요청의 시작 이미지 SKU가 FLUX Schnell에서 참조 이미지 모델로 바뀐다. 이 문서의 FLUX 단가·예약 계산은 현재 승인 설계와 기존 요청 기준으로 유효하다. 새 SKU의 단가와 최대 청구 근거는 [V2-05B 설계 §13](V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md#13-수익화-이전-저비용-운영)에 따라 별도로 확정한다.
