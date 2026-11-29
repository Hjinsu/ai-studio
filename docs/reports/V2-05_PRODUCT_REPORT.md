# V2-05-PRODUCT · V2-05-ADAPTER 제품 구현 보고서

**IN_PROGRESS** · 담당 Claude Code · 브랜치 `v2/05-product` · 공통 기준 `5f859a8a3a3b23319a79041f71e2a3ce57bee0ed`

공통 파일(STATE·TASKS·DECISIONS·OpenAPI·migration·빌드 설정)은 통합 담당 Codex가 갱신한다. 이 보고서가 Claude 작업의 진행 기록과 인수인계다.

## 1. 진행 상태 (재개 위치)

| 단위 | 상태 | 경로 | 검증 |
|---|---|---|---|
| A. 공급자 어댑터 | 구현 · 단위 통과 | `production/media/provider` | `SupplierContractTest` 18건 |

## 2. 구현 내용

### A. 공급자 어댑터 (`production/media/provider`)

- `GeminiTtsSupplier` · S2 형식(`v1beta/interactions`, `user_input`, part별 `speech_metadata.style`, `speech_config[{voice}]`, `max_output_tokens`, `store:false`). 동기 호출. 타임아웃·전송 오류는 `Unknown`이며 재발송하지 않는다. `incomplete`·오디오 없음은 청구 사용량으로 실패 정산(자동 재생성 없음). HTTP 오류는 예약 최댓값으로 실패 정산(무과금 문서는 실제 청구 대조 전이라 사용하지 않음). `store:false`로 공급자 측 job이 없어 poll은 UNKNOWN, retrieve는 거부.
- `FalQueueSupplier` · FLUX Schnell(IMAGE), Wan 2.6 I2V Flash(IMAGE_TO_VIDEO). 제출 응답의 `status_url`·`response_url`이 승인 큐 호스트·앱 경로와 정확히 같을 때만 job을 수락하고, 다르면 `Unknown`(운영 증거 연결 대상). 조회는 같은 request id만, 결과 다운로드는 HTTPS `*.fal.media`만, 자격 증명 미전송, 크기 상한. 422 등 거절은 예약 최댓값으로 실패 정산. Wan은 검증된 시작 프레임(SHA-256 재확인)을 data URI로 보내고 `generate_audio:false`, `enable_prompt_expansion:false`, `multi_shots:false`, `720p`, 정수 초.
- `ProviderInputs` · 동결 입력 스키마. 청구를 바꾸는 상한(입력 토큰 = 전송 텍스트 UTF-8 바이트+256 이상, 출력 토큰, MP 올림, 요청 초)이 입력에 명시되고 최대 청구액은 동결 입력만으로 계산한다.
- `ApprovedSku`/`ProviderProperties` · 공급자·모델·단가·가격 유효기간·권리 근거는 설정에서 읽는다(기본 비어 있음). 발송 차단 사유: 비활성, 가격 만료, **최대 청구 근거 미확인**, **실제 청구 대조 미완료**, 권리 미확인. Gemini 출력 상한의 1회 관측은 최대 청구 근거로 취급하지 않으므로 운영자가 근거를 등록하기 전까지 견적 자체가 거부된다.
- `MediaSuppliers` · 동결 입력에 묶인 어댑터를 만든다. T2V·미승인 SKU(Nano Banana 포함)는 거부. 실제 발송은 공통 `real-dispatch-enabled`(기본 OFF)와 공통 permit을 그대로 따른다.

## 3. 테스트 명령과 결과

| 명령 | 결과 |
|---|---|
| `gradlew.bat :backend:test --tests '*SupplierContractTest'` | 18/18 통과 (모의 HTTP, 네트워크 0) |

## 4. 공통 계약 관련 보고 (Codex 조율 필요)

(작성 중)

## 5. 미검증·남은 일

- 실제 유료 호출, Gemini/fal 실제 청구 대조는 수행하지 않았다(금지 범위).
