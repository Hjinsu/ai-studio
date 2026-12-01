# V2-05 Spike 실제 청구 대조 보고서

**청구 대조 완료(공급자 계정 단위) · 세금·수수료 미확인 · Gemini TTS 최대 청구 근거 없음** · 2026-12-01 KST · 작성 Claude Code

- 기준: [준비 자료 §1·§2](../v2/V2-05_PAID_READINESS_PREP.md), Spike 원장 `%USERPROFILE%\AI-Studio-V2-05-Spike\{S2,S3,S4}\calls.jsonl`(해시는 `SHA256SUMS-S2-S4.txt`)
- 대조 도구: `…\reconcile\reconcile.mjs`
- 추가 유료 호출 없이 사용자가 이미 확보한 자료와 공개 공식 문서만 사용했다.
- 원본 청구 자료(fal CSV, 콘솔 화면, 카드 명세)는 Git에 넣지 않았다. 원본 fal CSV에는 API 키 식별자와 계정 이메일이 들어 있어 이 보고서와 변환 파일에서 제외했다.

**갱신 이력**

| 일자 | 내용 |
|---|---|
| 2026-12-01 1차 | fal 집계 대조(초과 청구 없음), Gemini 사용량 일치·청구액 미확인 |
| 2026-12-01 2차 | 사용자 최종 결제 정보(fal 충전·카드, Gemini AI 지출 화면·카드) 반영, Wan I2V 청구 수량 원인 확인, Gemini TTS 최대 청구 근거와 대체 SKU 조사 |

## 1. 입력 자료

| 공급자 | 자료 | 내용 |
|---|---|---|
| fal | 원본 사용 CSV(사용자 다운로드 폴더) | 2026-11-27 모델별 집계 3행. 요청 ID 없음 |
| fal | 사용자 결제 정보 | 직접 충전 $10, 이벤트 무료 크레딧 $10, 카드 결제 13,716원, 실제 API 사용 $0.634, 잔액 $19.37, 자동결제 OFF |
| Gemini | 사용자 확인: Google Cloud AI 지출 화면 | 모델 Gemini 3.8 Flash TTS, 프로젝트 Default Gemini Project, 2026년 11월 표시 비용 46.8원, 입력 토큰 670, 출력 토큰 3,837 |
| Gemini | 사용자 결제 정보 | 카드 결제 8,000원, 자동결제 OFF |
| 공통 | 별도 세금·수수료 | **미확인**(자료 없음) |

## 2. fal 대조: 초과 청구 없음

| 모델 | 원장(내부 산정) | fal CSV(2026-11-27 집계) | 판정 |
|---|---|---|---|
| `fal-ai/flux/schnell` | 3회, 3MP, $0.009000 | 3MP, $0.009, 단가 $0.003 | **일치** |
| `wan/v2.6/text-to-video` | 1회, 5초, $0.500000 | 5초, $0.50, 단가 $0.10 | **일치**(출력 5.007초를 6초로 올려 청구하지 않음) |
| `wan/v2.6/image-to-video/flash` | 2회, 10초, $0.500000 | 2.5초, $0.125, 단가 $0.05 | **일치(원인 확인)** · 아래 참조 |
| **합계** | **$1.009000** | **$0.634** | 화면 사용 금액 $0.63, 잔액 $19.37과 일치 |

**Wan I2V 2.5초 청구의 원인**(1차 보고서의 미확인 사항, BACKLOG였음):

- fal 모델 API 페이지([image-to-video/flash/api](https://fal.ai/models/wan/v2.6/image-to-video/flash/api), 2026-12-01 확인)에 다음 문구가 있다. "Audio video (generate_audio=True, default) is billed at half the standard I2V rate; silent video (generate_audio=False) at 25%"
- Spike의 I2V 두 요청은 모두 `generate_audio: false`, 720p, 5초였다(`S4-WANI2V-*/request.json`).
- 10초 × $0.05 × 25% = $0.125, 청구 수량 10초 × 25% = 2.5초다. CSV와 정확히 일치한다.
- 앱의 `FalQueueSupplier`도 `generate_audio=false`를 보낸다. 앱의 최대 예약은 할인 전 정가(초당 $0.05)를 쓰므로 실제 청구보다 크다. **최대 예약 기준은 완화하지 않는다.** 할인율은 공급자가 바꿀 수 있는 문구이고 가격 승인 절차를 거치지 않았기 때문이다.

**원화 실효 환율**:

- 카드 결제 13,716원 ÷ 직접 충전 $10 = **1,371.6원/USD**(유상 충전분 기준)
- 크레딧 $20 중 $10은 이벤트 무료분이다. 어느 크레딧이 먼저 차감되는지 자료가 없으므로, 사용액 전체를 유상 환율로 평가한다(보수적).
- 이 기준으로 Spike 사용액 $0.634 ≈ **870원**이다. 원장 내부 산정은 1,870원(18 + 926 + 926원, 1,851.3원/USD)이다.
- 카드 결제액에 해외 결제 수수료나 부가세가 별도로 붙었는지는 **미확인**이다.

## 3. Gemini 대조: 사용량과 청구액 일치

| 항목 | 원장 | 사용자 확인 | 판정 |
|---|---|---|---|
| 입력 토큰 | 670 | 670 | **일치** |
| 출력(오디오) 토큰 | 3,837 | 3,837 | **일치** |
| 정가 산정 | 670 × $0.50/1M + 3,837 × $9.00/1M = $0.034868(원장 $0.034869, 반올림 차) | – | – |
| 금액 | 내부 산정 67원(1,851.3원/USD) | AI 지출 화면 46.8원(Gemini 3.8 Flash TTS, Default Gemini Project, 2026년 11월) | **청구 ≤ 내부 산정**. 실효 1,342.2원/USD에 해당 |
| 요청 수 | TTS 생성 8회 | 최근 28일 10회 | 토큰 합계가 8회 합계와 정확히 같다. 추가 2회는 청구 토큰이 0이다. **비용 영향 없음**. 정체(사전 점검 조회 등)는 미확인으로 남긴다 |

- 1차 보고서의 "47원 귀속 미확인"은 해소됐다. AI 지출 화면이 모델과 프로젝트를 특정하므로, 46.8원(표시 반올림 47원)은 이 TTS 사용분이다.
- 카드 결제 8,000원은 11월 표시 비용 46.8원보다 크다. 이 결제가 선결제, 충전, 다른 기간 청구 중 무엇인지 보여 주는 문서는 받지 않았다. 따라서 **대조 기준은 AI 지출 화면의 사용 비용**으로 한다. 8,000원의 성격은 비용 상한 판단에 영향을 주지 않는다.
- 46.8원에 부가세가 포함됐는지는 **미확인**이다.

## 4. 환율·세금·수수료

| 공급자 | 실효 환율 | 근거 |
|---|---|---|
| fal | 1,371.6원/USD | 카드 13,716원 ÷ 유상 충전 $10 |
| Gemini | 약 1,342.2원/USD | 46.8원 ÷ $0.034869(부가세 포함 여부 미확인) |
| 등록 환율(유지) | **1,851.3원/USD 이상** | 세금·수수료 포함 보수 규칙([준비 자료 §4](../v2/V2-05_PAID_READINESS_PREP.md)) |

- 두 실효 환율 모두 등록 환율보다 낮다. 등록 환율은 fal 실효 환율보다 약 35% 높다(1,851.3 ÷ 1,371.6 = 1.35).
- 별도 세금·수수료가 미확인이므로 **등록 환율을 낮추지 않는다.**
- fal은 선불 크레딧이고 두 계정 모두 자동결제가 꺼져 있다. 따라서 크레딧이나 선결제 잔액을 넘는 사용은 새 결제 없이는 일어나지 않는다. 다만 Gemini 결제 계정의 후불 청구 방식은 이 자료로 확인하지 않았다.

## 5. Gemini TTS 최대 청구 근거 조사 (2026-12-01)

**결론: 청구된 출력 토큰이 `max_output_tokens`(또는 모델 출력 한도)를 넘지 않는다고 보장하는 공식 문장은 찾지 못했다.** `maximumChargeVerified=false`를 유지한다.

| 공식 자료(확인일 2026-12-01) | 확인한 내용 |
|---|---|
| [Gemini API 가격](https://ai.google.dev/gemini-api/docs/pricing)(→ aistudio.google.com/docs/pricing) | 오디오 토큰은 초당 25토큰. 최대 청구와 출력 한도의 관계 문구 없음 |
| [Gemini 3.8 Flash TTS 모델](https://ai.google.dev/gemini-api/docs/models/gemini-3.8-flash-tts) | 입력 한도 8,192, "Output token limit 16,384 (Gemini API serving limit)". 유료 단가: 입력 $0.50/1M(2026-12-31까지), $1.00(2027-01-01부터). 출력 $9.00/1M(2026-12-31까지), **$18.00(2027-01-01부터)** |
| [음성 생성 가이드](https://ai.google.dev/gemini-api/docs/speech-generation) | `max_output_tokens`, 잘림, 청구에 관한 문구 없음 |
| [토큰](https://ai.google.dev/gemini-api/docs/tokens) | "the cost of a call … is determined in part by the number of input and output tokens". 일반 오디오는 초당 32토큰(가격 페이지의 TTS 25토큰과 다름) |
| [청구](https://ai.google.dev/gemini-api/docs/billing) | 청구 대상은 입력·출력·캐시 토큰 수. `MAX_TOKENS`는 정상 종료로 분류된다(출력 청구). 중단된 스트림은 이미 전달된 토큰을 청구. 프로젝트 지출 상한은 Experimental이고 약 10분 지연 동안 초과될 수 있음 |

**참고 상한(보장 아님)**: 공식 모델 출력 한도 16,384토큰까지만 청구된다고 가정하면 요청당 최대 청구는 다음과 같다. 이 가정 자체에 공식 청구 보장이 없으므로 승인 근거로 쓰지 않는다.

| 기간 | 계산 | USD | 원(1,851.3원/USD) |
|---|---|---|---|
| ~2026-12-31 | 8,192 × $0.50/1M + 16,384 × $9.00/1M | $0.151552 | 약 281원 |
| 2027-01-01~ | 8,192 × $1.00/1M + 16,384 × $18.00/1M | $0.303104 | 약 562원 |

- 앱은 `max_output_tokens` 1,700으로 예약한다. 관측(CAPTEST 상한 250 → 청구 244)과 계정 대조(토큰 정확히 일치)는 "응답 `usage` = 청구 토큰"을 뒷받침한다. 그러나 상한 보장은 아니다.
- **가격 변경 주의**: 2027-01-01부터 단가가 2배가 된다. 승인 SKU의 `validUntil`을 2026-12-31 이전으로 두고, 2027년 가격으로 새 가격 버전을 등록하기 전에는 발송하지 않아야 한다. 가격 변경 시각의 시간대는 문서에 없다.

**대체 TTS SKU 조사**:

| SKU | 청구 단위(공식 문구) | 요청당 최대 청구 | 비고 |
|---|---|---|---|
| Cloud Text-to-Speech **Chirp 3: HD** | [가격](https://cloud.google.com/text-to-speech/pricing): "Price is calculated per character. The total number of characters in the input string are counted for billing purposes, including spaces and newline characters." 월 0~100만 자 무료 이후 $30/1M자 | 입력 글자 수로 **발송 전에 확정**된다. 요청 한도 5,000바이트([할당량](https://docs.cloud.google.com/text-to-speech/quotas))이므로 최대 $0.15(약 278원) | 영어(en-US 등) 지원([Chirp 3 HD](https://docs.cloud.google.com/text-to-speech/docs/chirp3-hd)). 할당량 페이지: "You can use the audio data files you create using Cloud Text-to-Speech in your applications or media in compliance with the Google Cloud Platform Terms of Service" |
| Cloud TTS의 Gemini-TTS | 토큰 단위(가격 페이지). 출력 오디오 약 655초에서 잘림([Gemini-TTS](https://docs.cloud.google.com/text-to-speech/docs/gemini-tts)) | 출력 토큰에 좌우되어 같은 문제가 있음 | 이 페이지는 Gemini 3.8 Flash TTS가 Cloud TTS API에서는 제공되지 않는다고 적는다. 가격 페이지에는 3.8 Flash TTS(Preview)가 표시돼 있어 두 페이지가 일치하지 않는다 |

- Chirp 3: HD는 **최대 청구를 공식 문구로 확정할 수 있는 유일한 후보**다. 다만 앱에 해당 공급자 어댑터가 없다. 음질·발화 평가 Spike, 권리 검토, 설계 승인, 구현이 모두 필요하다. 이번에는 조사만 했고 구현하거나 호출하지 않았다.

## 6. 결론

| 항목 | 결과 |
|---|---|
| fal 3개 SKU | **초과 청구 없음.** FLUX와 T2V 일치, I2V는 무음 25% 과금으로 설명됨. 합계 $0.634, 약 870원(1,371.6원/USD) |
| Gemini TTS 청구 | 사용량·금액 **일치**(46.8원 ≤ 내부 산정 67원). 추가 2회 요청은 비용 영향 없음 |
| 실효 환율 | fal 1,371.6원/USD, Gemini 약 1,342.2원/USD. 세금·수수료는 미확인 |
| 등록 환율 | **1,851.3원/USD 이상 유지** |
| 최대 예약 기준 | 변경하지 않는다 |
| `billingReconciled` | fal 3개 SKU와 Gemini TTS 모두 공급자 계정 단위 대조 근거를 갖췄다. 설정 전환은 사용자 결정이다(이 작업에서는 바꾸지 않음) |
| `maximumChargeVerified`(Gemini TTS) | **false 유지.** 공식 보장 문구 없음 |

## 7. 사용자 결정 기록

**1차(2026-12-01)**:

- fal은 집계 단위 청구 대조 완료로 기록한다. 호출별 대조는 미확인으로 남긴다.
- 기존 최대 비용 예약 기준은 완화하지 않는다.
- 비용 계산 환율은 1,851.3원/USD 이상을 유지한다.
- Gemini 최대 청구 보장은 미해결이고 `maximumChargeVerified=false`를 유지한다.

**2차(2026-12-01)**:

- 최종 결제 정보를 제공했고, 두 계정 모두 자동결제 OFF를 확인했다.
- 별도 세금·수수료는 미확인으로 남긴다.
- 보수적 환율을 유지한다.

## 8. 남은 사용자 결정

1. `billingReconciled` 전환 여부(fal 3개 SKU, Gemini TTS). 근거는 §2·§3이다.
2. Gemini TTS 최대 청구 위험: (a) 미승인 유지, (b) §5의 참고 상한을 근거로 위험 수용, (c) Chirp 3: HD 등 글자 단위 SKU로 전환을 검토하는 별도 Spike와 설계 착수 중 하나를 고른다. 결정 전에는 실제 제작을 시작할 수 없다.
3. 2027-01-01 Gemini TTS 단가 2배 인상에 따른 운영 시작 시점과 가격 버전 갱신 계획.
