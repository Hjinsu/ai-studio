# V2-05 공급자 문의 문안 (발송 전 초안)

2026-12-01 KST · 작성 Claude Code · **상태: 미발송.** 사용자가 직접 검토하고 발송한다. Claude는 외부 문의를 보내지 않았다.

## 0. 발송 전 확인

- **보내지 말 것**: API 키, 키 식별자, 카드 정보, 청구서 원본, 개인 이메일 주소. 계정이나 프로젝트를 특정해야 하면 공급자가 요청할 때만 필요한 범위로 알린다.
- **발송 채널**(2026-12-01 공식 페이지에서 확인): 공개 포럼에는 계정 정보를 올리지 않는다.

  | 공급자 | 채널 | 근거 | 조건 |
  |---|---|---|---|
  | Google (Gemini 청구) | Cloud Billing Support: [https://console.cloud.google.com/support/chat](https://console.cloud.google.com/support/chat) 또는 콘솔 "Help and support"의 케이스 생성 | [Gemini API 청구 문서](https://ai.google.dev/gemini-api/docs/billing) "Where can I get help with billing?" → [Get Cloud Billing support](https://cloud.google.com/support/billing): "All Google Cloud accounts get free billing and payments support." | Google 로그인과 해당 결제 계정의 **Billing Account Administrator** 권한이 필요하다. 권한이 없으면 [Support Contact Troubleshooter](https://support.google.com/cloud/troubleshooter/9664343)를 쓴다(이 페이지는 직접 열어 보지 않았다). 무료 |
  | fal (약관·과금) | 이메일 **support@fal.ai** | [fal 이용약관](https://fal.ai/legal/terms-of-service)(Last Updated: September 8, 2026) §18에 공식 주소로 게시됨 | fal 공식 사이트에서 확인한 연락처는 이 주소뿐이다. `fal.ai/support`, `fal.ai/contact`는 404였다. 대시보드에 지원 메뉴가 있으면 그것을 써도 된다 |
- **답변 보관**: `%USERPROFILE%` 아래 증빙 폴더에 원문과 받은 날짜를 보관한다. 보고서에는 요지와 날짜만 옮긴다.
- **답변에 따른 처리**:
  - 답변이 공식 문서 링크나 서면 확약이면 권리·최대 청구 근거로 기록할 수 있다.
  - 상담원의 비공식 의견이면 "참고"로만 기록한다.
  - `maximumChargeVerified`나 권리 기록을 바꿀지는 답변을 받은 뒤 사용자가 결정한다.

## 1. Google: Gemini 3.8 Flash TTS 최대 청구액

**요지**:

- `max_output_tokens`로 출력 오디오 토큰 청구가 제한되는지 묻는다.
- `MAX_TOKENS`나 incomplete 종료 때의 청구를 묻는다.
- 모델 출력 한도 16,384가 청구 상한인지 묻는다.
- 실패 응답과 연결이 끊긴 경우의 청구를 묻는다.
- `usage` 값과 청구 수량이 일치하는지 묻는다.

**배경**: 공식 가격·모델·음성 생성·토큰·청구 문서(2026-12-01 확인)에 상한 보장 문구가 없다. 그래서 `maximumChargeVerified=false`를 유지하고 있다.

```text
Subject: Billing question – upper bound of billed output tokens for gemini-3.8-flash-tts (paid tier)

Hello,

We use the Gemini API on the paid tier (a Cloud project linked to an active billing account) to generate
English narration with the model gemini-3.8-flash-tts. Each request is a single synchronous call with
a fixed text input and an explicit output limit (max_output_tokens, for example 1,700). We do not stream,
batch or retry automatically.

Before we run this in production we must reserve the maximum possible charge of every request in advance.
Your pricing page lists $0.50 per 1M input text tokens and $9.00 per 1M output audio tokens until
2026-12-31 (and $1.00 / $18.00 from 2027-01-01), and the model page lists an output token limit of 16,384.
We could not find a statement on how max_output_tokens relates to the billed amount, so we would like
to ask:

1. For gemini-3.8-flash-tts, can the number of billed output (audio) tokens of one request ever exceed the
   max_output_tokens value set in that request?
2. If the response ends because the limit was reached (finish reason MAX_TOKENS / status "incomplete"),
   is the request billed for exactly the output tokens reported in its usage metadata, and never more?
3. If max_output_tokens is not set, is the billed output of one request capped by the model's output
   token limit (16,384)?
4. Are any output tokens billed when the request fails (HTTP 4xx/5xx), is blocked by safety filters,
   or when the client connection is closed before the response is received?
5. Is the usage metadata returned in the response (input and output token counts) the same quantity
   that appears on the Cloud Billing report for that request?
6. Is there an official document we can cite for the answers above? If the behavior is not guaranteed,
   please let us know as well.

Thank you for your help.
```

**사용자 확인 후 기록할 것**:

- 질문 1~3에 "넘지 않는다"는 서면 확약이나 문서 링크를 받으면 → `maximumChargeVerified` 결정 근거가 된다(전환은 사용자 결정).
- 질문 4에 "실패 시 출력 무과금"을 확인하면 → 앱의 "HTTP 오류는 예약 최대액으로 정산" 방식이 보수적임을 확인한 것이다. 코드는 바꾸지 않는다.

## 2. fal: 생성물 상업 이용, YouTube 수익화, 과금 확인

**요지**:

- 약관 §4(a)의 "personal or internal business use"가 산출물의 외부 게시를 제한하는지 묻는다.
- FLUX Schnell과 Wan 2.6 I2V Flash 산출물의 소유와 상업 이용, YouTube 수익화 영상 게시가 가능한지 묻는다.
- Wan 2.6의 적용 라이선스와 "Partner" 표시의 의미를 묻는다.
- 표기·AI 고지 의무가 있는지 묻는다.
- 과금 규칙을 확인한다: 무음 25%, 4xx, 취소, 요청 길이와 출력 길이.

**배경**: 2026-12-01 [공급자 권리 검토](../reports/V2-05_PROVIDER_RIGHTS_REVIEW.md) §3·§4, [청구 대조](../reports/V2-05_BILLING_RECONCILIATION.md) §2.

```text
Subject: Commercial use of outputs and billing rules – fal-ai/flux/schnell and wan/v2.6/image-to-video/flash

Hello,

We are preparing to use two models through the fal API in a small production workflow that creates
short science-entertainment videos. The finished videos would be published on YouTube with
monetization enabled. Before we start, we would like written confirmation on the points below.

A. Use of outputs
1. Your Terms of Service (Last Updated: September 8, 2026), Section 4(a), grant access to the Services
   "for your own personal or internal business use". Does this wording restrict publishing the generated
   images and videos externally, for example in monetized YouTube videos? Or does it only describe the
   use of the platform itself?
2. Do we, as the customer, own or have the right to use commercially the outputs generated by
   fal-ai/flux/schnell and wan/v2.6/image-to-video/flash, including editing them and publishing them in
   monetized videos?
3. Which license or terms govern the outputs of wan/v2.6/image-to-video/flash (for example, terms of the
   model provider)? The model page shows "Commercial use" and "Partner" badges. Could you share the
   applicable terms or explain what the "Partner" badge means for output rights?
4. For fal-ai/flux/schnell, do Black Forest Labs' terms (or the Apache-2.0 license of FLUX.1 [schnell])
   apply in addition to fal's terms?
5. Are there any attribution, watermark or AI-disclosure requirements from fal or from the model providers
   when the outputs are published?

B. Billing (to set correct maximum reservations)
6. The image-to-video/flash API page states that silent video (generate_audio=False) is billed at 25% of
   the standard rate. Is this rate guaranteed for the duration of a price version, and is the billed
   duration always the requested duration (5 or 10 seconds) rather than the output length?
   The input schema lists duration values "5", "10" and "15" only. If a request asks for another value
   (for example "7"), is it rejected, or is it processed and billed as a different duration?
7. Are requests that are rejected with HTTP 4xx, or jobs cancelled by the client before completion,
   ever billed?
8. For fal-ai/flux/schnell, is billing always "price per megapixel, rounded up to the nearest megapixel"
   of the requested image size, with no other charges for a successful request?

If there is an official document for any of these answers, a link would be very helpful.

Thank you.
```

**사용자 확인 후 기록할 것**:

- **A항**: 답변 원문과 날짜를 권리 기록(`rightsEvidenceRef`, `rightsConditions`)의 근거로 쓴다. Wan의 라이선스명을 확인하지 못하면 사용자가 위험 수용 여부를 결정한다.
- **B항**: 답변으로 최대 예약을 완화하지 않는다(사용자 결정 2026-12-01). 기록만 한다.
