# V2-05C-IMPL4 인수인계

2026-12-03 KST. 기준 `30e9045e4b93c422444a88e35d46708f268943d0`, PR #9. 독립 검증은 아직 진행되지 않았다.

## Windows Fake Worker

- 기존 Windows E2E는 편집 대기 lease를 준비하는 동안 hub 모니터를 보유한다. 그 사이 claim HTTP 응답이 시간 초과되면 서버의 뒤늦은 EDIT 권한 발급은 DB에 남을 수 있고, 이전 코드는 같은 Worker에 빈 응답을 주다가 만료 후 새 행을 만들었다. null 종료 값은 실행 완료 증거가 아니다.
- 같은 인스턴스에 아직 시작하지 않은 EDIT의 동일 토큰과 파일을 다시 돌려준다. 시작 허가는 한 번만 소비한다. 같은 결과 알림은 새 서명 순번으로 재전달하고, 같은 서버 세션에서 채택이 끝난 토큰은 기존 결과를 돌려준다. EditPlan 및 실행 상태의 채택은 한 트랜잭션이다. 재시작·만료 시 종료는 확인됐지만 채택하지 않은 편집은 보류한다. 세션을 넘어 미채택 파일을 자동 채택하는 경로는 잔여다.
- Windows 21·FFmpeg·격리 MariaDB에서 `LocalWorkerE2eIT`, `LocalWorkerFailureIT`, `EffectAttemptIT`와 관련 단위 시험을 실행한다. E2E는 claim 응답 유실을 모의하고, 만료 lease를 남긴 뒤 EDIT 1회, 결과 재통지, FINAL MP4 해시·정산 대조를 검사한다.

## 실제 실행 전 차단

- REAL은 OFF다. 구독 CLI 어댑터와 운영 PC 등록·시작 승인·작업별 승인 입력은 잔여다. 사용자는 운영 PC 로그인과 계정의 비대화형 자동화 허용 근거, Claude 추가 사용량 비활성, Codex 크레딧 잔액 0과 자동 충전 비활성, API 키 미사용을 직접 확인해야 한다. [Claude 구독 안내](https://support.claude.com/en/articles/11145838-use-claude-code-with-your-pro-max-or-ultra-plan) · [Claude 크레딧](https://support.claude.com/en/articles/12429409-manage-usage-credits-for-paid-claude-plans) · [Codex 크레딧](https://help.openai.com/en/articles/12642688-using-credits-for-flexible-usage-in-chatgpt-plus-pro)
- 누적 품질 교환과 운영 Vision 포트 연결은 잔여다. 음원 155개에 대한 이전 해시·크기·길이 및 권리 기록을 활용한다. 검증된 후보부터 사용하며 중요 음원의 생략은 기존 승인을 쓴다. 새 음원 검증이나 실제 AI 영상 의미 검증은 이번에 수행하지 않았다.
- LEGACY 작업은 `feat/v2-05-legacy-cost-safety`로 분리했다. fal 제출 오류, Gemini의 실행·사용량 증거 없는 응답을 UNKNOWN으로 남기고, 발송된 미확정 미디어의 자유 텍스트 reconcile을 차단한다. fal의 조회 후 실제 청구 연결과 운영자 승인 증거 경로는 별도 검증이 필요하다.

## 유료 단건 시험 초안

| 항목 | SKU·경로 및 현재 코드 | 후보 비용과 증거 |
|---|---|---|
| Gemini TTS | `gemini-3.8-flash-tts`, `POST https://generativelanguage.googleapis.com/v1beta/interactions`, `store=false`. 기존 어댑터 경로 | 공식 표준 공개 단가는 2026-12-31까지 USD 0.50/백만 텍스트 입력 토큰과 USD 9.00/백만 오디오 출력 토큰이다. 시험일 재확인 및 승인 SKU 대조가 필요하다. 기존 계약은 텍스트 상한·오디오 상한·가격 버전으로 예약하고 `maximumChargeVerified=false`와 유효한 별도 위험 수용 기록을 요구한다. 사용량 원본·반환 상호작용 ID를 보관하고 프로젝트 청구 자료와 대조한다. 응답을 잃으면 조회로 복구할 수 있다고 가정하지 않는다. [모델](https://aistudio.google.com/docs/models/gemini-3.8-flash-tts) · [가격](https://aistudio.google.com/docs/pricing) · [Interactions](https://ai.google.dev/gemini-api/docs/interactions) |
| Nano Banana 참조 생성 | `fal-ai/nano-banana-2/edit`, `POST https://queue.fal.run/fal-ai/nano-banana-2/edit`. 현재 실 이미지 어댑터는 Flux로 고정돼 있어 후보 SKU 연결은 미완료 | 참조 1장·1K·출력 1개·추가 옵션 OFF의 공개 표시 단가는 USD 0.08. 권리와 청구 상한 승인 후 큐 ID별 청구 자료를 원본 출력과 대조한다. [모델 API](https://fal.ai/models/fal-ai/nano-banana-2/edit/api) · [fal 가격](https://fal.ai/pricing) |
| Wan 무음 | `wan/v2.6/image-to-video/flash`, `POST https://queue.fal.run/wan/v2.6/image-to-video/flash`. 기존 어댑터에서 720p·5초·`generate_audio=false` 사용 | 기존 보수적 예약 가설은 USD 0.25(USD 0.05/초 × 5초). 무음 할인은 최대 예약에 반영하지 않는다. 큐 ID와 요청 단위 청구 이벤트를 대조한다. [fal Wan 모델](https://fal.ai/wan-2.6) · [무음 API 계약](https://fal.ai/models/wan/v2.6/image-to-video/flash/api) |

각 시험은 단일 발송 허가를 사용한다. 원화 지출 승인액은 동결 환율과 승인 최대액을 이용해 확정한다. 제작 요청 전체 한도는 3,000원이다. 시험별 원화 승인액은 아직 미정이다. 증거가 부족하면 해당 요청을 UNKNOWN으로 격리하고 재발송하지 않는다. 정상 결과는 보호 저장소·SHA-256·receipt 재사용과 최초 복구 기한 계약을 따른다. 요청 단위 청구 자료가 부족하면 별도 비용 승인 전까지 발송을 보류한다.
