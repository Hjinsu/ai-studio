# V2-05 공급자 상업 이용·게시 권리 검토

**명시적 근거: FLUX Schnell 강함 · Wan I2V Flash 약함 · Gemini TTS 소유권 비주장(명시적 허용 문구 없음)** · 2026-12-01 KST · 검토 Claude Code

- 범위: 승인 후보 SKU 3개(Gemini 3.8 Flash TTS, fal `fal-ai/flux/schnell`, fal `wan/v2.6/image-to-video/flash`)
- 공개 공식 문서만 읽었고 유료 호출은 하지 않았다. 모든 확인일은 **2026-12-01**이다.
- 이 문서는 법률 자문이 아니다. "근거 있음"은 공급자 문서에 그 문구가 있다는 뜻이다.

## 1. 요약

| SKU | 산출물 소유·이용 근거 | 상업 이용·게시 | 남는 불확실성 | 판정 |
|---|---|---|---|---|
| Gemini 3.8 Flash TTS | 약관: 생성 콘텐츠의 소유권을 Google이 주장하지 않음 | 명시적 허용 문구 **없음**, 금지 문구도 없음. 서비스 자체는 업무용 | 수익화 영상 게시 허용을 직접 밝힌 문구 없음 | **조건부**(사용자 판단) |
| FLUX Schnell (fal) | 모델 페이지 "Commercial use", "Commercial usage rights included"; 가중치 Apache-2.0 | 근거 있음 | fal 약관의 "personal or internal business use" 문구와 관계 | **근거 있음**(약관 해석 1건 확인 권고) |
| Wan 2.6 I2V Flash (fal) | 모델 페이지 "Commercial use" 배지만 있음 | 배지 외 라이선스명·조건 **없음** | 기반 모델 라이선스(Alibaba)·"Partner" 배지 의미 미확인 | **조건부**(서면 확인 권고) |

세 SKU 모두 산출물이 독창적이라는 보증은 없다. 비슷한 결과가 다른 이용자에게도 생성될 수 있다. 따라서 생성물이 제3자 저작물과 닮지 않았는지 사람이 검수하는 기존 규칙(자동 검수는 사람 검토를 대체하지 않음)을 유지한다.

## 2. Gemini 3.8 Flash TTS

| 자료 | 확인 내용 |
|---|---|
| [Gemini API 추가 약관](https://ai.google.dev/gemini-api/terms)(→ aistudio.google.com/docs/terms, "Effective March 23, 2026") | "Google won't claim ownership over that content." / "You're responsible for your use of generated content, and for the use of that content by anyone you share it with." / "Use discretion before relying on, publishing, or otherwise using content provided by the Services." / "Google may generate the same or similar content for others" / 서비스는 "for professional or business purposes" / 18세 이상 / 경쟁 모델 개발 금지 |
| 같은 약관(유료·무료 구분) | 유료(결제 계정이 연결된 Cloud 프로젝트)에서는 프롬프트·응답을 제품 개선에 쓰지 않음. 무료에서는 사용함 |
| [생성형 AI 금지 정책](https://policies.google.com/terms/generative-ai/use-policy)("Last Modified: December 17, 2024") | "Impersonating an individual (living or dead) without explicit disclosure, in order to deceive." / "Misrepresenting the provenance of generated content by claiming it was created solely by a human, in order to deceive." / 타인의 지식재산·프라이버시 침해 금지 |
| [음성 생성 가이드](https://ai.google.dev/gemini-api/docs/speech-generation) | 상업 이용·게시 관련 문구 없음. 사전 제작 음성 사용. 음성 복제 기능은 "reference and consent audio" 필요 |

- 판정: 소유권을 주장하지 않고 이용 책임을 사용자에게 두는 구조다. **수익화 영상 게시를 명시적으로 허용하는 문구는 찾지 못했다.** 이를 허용으로 볼지는 사용자가 판단한다.
- 운영 조건:
  - 결제 계정이 연결된 유료 프로젝트만 쓴다. 11월 청구로 유료 연결은 확인됐다.
  - 사전 제작 음성만 쓴다. 실존 인물 음성 복제나 사칭을 하지 않는다.
  - 합성 음성을 사람 녹음이라고 표시하지 않는다. YouTube의 AI 콘텐츠 고지는 V2-06 범위다.

## 3. FLUX Schnell (fal)

| 자료 | 확인 내용 |
|---|---|
| [fal 모델 페이지](https://fal.ai/models/fal-ai/flux/schnell) | 배지 "Commercial use". "suitable for personal and commercial use", "Commercial usage rights included". 가격 "$0.003 per megapixel", "billed by rounding up to the nearest megapixel" |
| [Hugging Face 가중치](https://huggingface.co/black-forest-labs/FLUX.1-schnell) | "License: apache-2.0". "can be used for personal, scientific, and commercial purposes" |
| [BFL 개발자 약관](https://bfl.ai/legal/developer-terms-of-service)("Last Revised on August 4, 2026") | "As between you and us, you own all right, title, and interest in and to Output." 산출물의 개인·상업 이용 허용. 단 이 약관이 fal을 통한 이용에 적용되는지는 문서상 불명확 |
| [fal 이용약관](https://fal.ai/legal/terms-of-service)("Last Updated: September 8, 2026") | §4: "Output Content may not be unique across users." 독창성 미보증, "Customers' use of the AI Features is at their own risk." §4(a): 서비스 이용권을 "for your own personal or internal business use"로 부여. §16: "USE OF SUCH OUTPUT CONTENT IS AT CUSTOMER'S SOLE RISK." 산출물 소유권 조항 없음. 수익 활동을 명시적으로 금지하는 조항은 읽은 범위에서 없음 |

- 판정: 모델 라이선스와 모델 페이지 문구로 상업 이용 근거가 있다.
- §4(a)의 "internal business use"는 서비스 접근권에 대한 문구다. 산출물을 외부에 게시하는 것까지 제한하는지는 약관만으로 확정되지 않는다. 사용자가 fal 지원에 서면 확인을 받는 것을 권고한다(필수 여부는 사용자 결정).

## 4. Wan 2.6 Image-to-Video Flash (fal)

| 자료 | 확인 내용 |
|---|---|
| [fal 모델 페이지](https://fal.ai/models/wan/v2.6/image-to-video/flash) | 배지 "Inference", "Commercial use", "Partner". 라이선스명 없음. 가격 "$0.05 per second for 720p, $0.075 per second for 1080p" |
| [API 탭](https://fal.ai/models/wan/v2.6/image-to-video/flash/api) | "silent video (generate_audio=False) at 25%" 과금(청구 대조 보고서 §2와 일치) |
| [fal API 서비스 약관](https://fal.ai/legal/api-services) | 제3자 API 모델이면 입력이 그 제3자에게 전달된다고 명시. 제3자 모델 조건이 산출물에 적용되는지는 명시하지 않음 |
| fal 이용약관 | §3과 같음 |

- 판정: 상업 이용 근거가 "Commercial use" 배지 하나뿐이다. 기반 모델의 라이선스명, 공급 경로("Partner"), 산출물 조건이 문서로 확인되지 않는다.
- 유료 운영 전에 fal에 라이선스·산출물 조건을 서면으로 확인받거나, 사용자가 배지 근거로 위험을 수용하는 결정이 필요하다.
- 참고: [T2V 페이지](https://fal.ai/models/wan/v2.6/text-to-video)도 같은 배지 구성이다.

## 5. 남은 사용자 결정

1. Gemini TTS: 명시적 허용 문구 없이 "소유권 비주장 + 이용자 책임" 구조로 수익화 게시를 진행할지 정한다.
2. FLUX Schnell: fal 약관 §4(a) 해석에 대해 fal 서면 확인을 요청할지 정한다.
3. Wan I2V Flash: fal 서면 확인을 받을지, 배지 근거로 위험을 수용할지 정한다.
