# 유료 발송 전 필수 음원 사전 검증 제안

**APPROVED(2026-12-01, 최소 수정안) · 구현 `v2/05-audio-precheck`** · 2026-12-01 KST · 작성 Claude Code · 기준 제품 `b85e58e`

## 1. 현재 동작과 문제

| 순서 | 단계 | 비용 | 음원 확인 |
|---|---|---|---|
| 1 | Worker SCENES 채택. 장면별 `soundEvents`(범주, 검색 태그, 분위기, 우선순위)가 확정된다 | 구독 Worker | 없음 |
| 2 | TTS(Gemini) | 유료 | 없음 |
| 3 | IMAGE(FLUX, Wan I2V). 가장 비싸다 | 유료 | 없음 |
| 4 | RENDER: `AudioLibrary.load`가 형식·권리를 검증하고 `CueSheet.resolve`가 사건별 음원을 선택한 뒤 `read`가 파일 해시를 검증한다 | 로컬 | **여기서 처음 확인** |

**문제**:

- CRITICAL 소리 사건에 맞는 음원이 없거나(범주와 태그가 하나도 겹치지 않음), 라이브러리가 형식·해시·권리 검증에 실패하면 RENDER가 `MEDIA_AUDIO_UNAVAILABLE`/`MEDIA_AUDIO_RIGHTS`/`MEDIA_AUDIO_INTEGRITY`로 차단된다.
- 이때 TTS·이미지·영상 비용(최대 3,000원)은 이미 쓰인 뒤다.

**현재 설정으로 막을 수 있는지**:

- 아니다. 발송 스위치를 끄거나 SKU 플래그를 미설정하면 TTS 시작 시 `ProviderBlocked`로 TTS 단계가 `BLOCKED` 처리되고 요청이 끝난다(정적 확인).
- 따라서 "SCENES 뒤 멈춤" 용도로 쓸 수 없다.

## 2. 사전 검증 가능성

SCENES가 채택된 직후에는 RENDER의 선택 입력 대부분이 이미 확정되어 있다.

| 확인 항목 | 사전 확인 | 근거 |
|---|---|---|
| 라이브러리 존재·형식 | 가능 | `AudioLibrary.load` + `validate`(schema, id, 범주, 경로, 크기, 길이, 태그, https 출처) |
| 상업 이용 권리 | 가능 | 같은 `validate`가 `rights.complete()`(`commercialUse`·`publish` true, 확인자, 확인일)와 `editAllowed`를 검사한다 |
| 필수 음원 존재와 태그 적합성 | 대부분 가능 | SCENES의 CRITICAL 사건마다 `AudioLibrary.find`를 RENDER와 같은 규칙(범주 일치, BGM·AMBIENCE 외에는 태그 1개 이상 일치, 같은 영상 내 중복 금지)으로 미리 실행한다 |
| 파일 무결성 | 가능 | 선택된 음원마다 `Loaded.read`로 크기와 SHA-256을 재검증한다 |
| 길이 조건 | 일부 | 장면 길이는 TTS 실측 뒤에 정해진다. 사전에는 RENDER의 최소 기준(효과음 400ms 이상 또는 `loopable`)만 적용한다. BGM·AMBIENCE는 길이와 무관하다 |
| 채널 최근 사용 회피 | 해당 없음 | 선택 순서에만 영향을 준다. 후보 유무는 바뀌지 않는다 |

남는 공백:

- 사전 검증 뒤 라이브러리 파일이나 `library.json`이 바뀌면 RENDER에서 다시 차단될 수 있다.
- 운영 규칙으로 "진행 중인 요청이 있을 때 라이브러리 교체 금지"를 두고, 교체는 새 폴더나 새 `libraryId`로 한다.

## 3. 최소 수정 방안

기존 A-H03 사전 검증과 같은 지점·방식을 재사용한다. 새 테이블, migration, API는 필요 없다.

1. **판정 함수 추가**(`media.product`, 약 60줄): `AudioReadiness.problem(requestId)`
   - 채택된 SCENES의 `DynamicScenePlan`에서 CRITICAL 사건을 모은다.
   - `AudioLibrary.load(audio-library-root)`로 라이브러리를 읽는다. 실패하면 `MEDIA_AUDIO_LIBRARY_UNREADY`를 반환한다.
   - 사건 순서대로 `find(…, 효과음 400ms, 사용한 음원 집합, 빈 최근 집합)`를 실행한다. 후보가 없으면 `MEDIA_AUDIO_CRITICAL_MISSING`을 반환한다.
   - 선택된 음원은 `read`로 무결성을 확인한다. 실패하면 `MEDIA_AUDIO_INTEGRITY`를 반환한다.
   - 모두 통과하면 `null`을 반환한다.
   - 상세 사유(장면 ID, 사건 ID, 범주, 태그)는 로그로 남긴다. 단계 오류 코드는 기존 형식(`[A-Z0-9_]{1,64}`)을 지킨다.
2. **실행기 연결**(`ProductionExecutor.runMediaStage`, 기존 사전 검증 블록에 몇 줄 추가):
   - 실제 미디어 요청이고 복구 전용이 아니며 TTS 또는 IMAGE 단계에 유료 item과 operation이 없을 때, 기존 모드 검사와 동결 프롬프트 검사 다음에 `AudioReadiness`를 호출한다.
   - 실패하면 기존 `deferStep`으로 대기한다. 시도, lease, 예약, 발송은 모두 0이다.
   - IMAGE에도 거는 이유: TTS 뒤 라이브러리가 바뀌는 경우에도 가장 비싼 단계 전에 다시 막기 위해서다.
   - 이미 item이나 operation이 있는 단계는 검사하지 않는다. 기존 접수 작업의 조회와 정산은 그대로다.
3. **복구 경로**: 운영자가 음원을 추가하거나 고친 뒤 재확인 시각이 지나면 같은 요청이 그대로 재개된다. 고칠 수 없으면 요청을 취소한다(취소는 사전 검증을 거치지 않는다).
4. **화면**: 단계 오류 문구 3개를 추가한다(`ProductionRequestLabels.ts`). OpenAPI 변경은 없다.
5. **회귀 테스트**(격리 MariaDB와 기존 음원 테스트 라이브러리):

   | 시나리오 | 기대 결과 |
   |---|---|
   | CRITICAL 태그 불일치 | TTS `RETRY_WAIT`, operation·예약 0, 시도 0 |
   | 음원 추가 후 | TTS 정상 발송 1회 |
   | 권리 누락 또는 해시 변조 | 대기 |
   | TTS 뒤 라이브러리 손상 | IMAGE 대기, 발송 0 |
   | 동결·발송된 item이 있는 경우 | 검사하지 않고 복구 진행 |
   | 취소 | 사전 검증 없이 정산 |

**영향 범위**:

- 공통 실행기 파일(`ProductionExecutor`, `MediaFlow`)을 바꾸므로 Codex와 조율해야 한다.
- 비용 원장, lease, fencing 경로는 바꾸지 않는다. 대기 처리는 기존 `deferStep`을 그대로 쓴다.

**선택 보강(최소안 밖, 별도 판단)**:

- SCENES 지시문에 라이브러리 태그 목록을 넣어 Worker가 맞는 태그를 쓰게 하는 방안. 동결 프롬프트 형식이 바뀌므로 이번 최소안에서 제외했다.
- 사전 검증 시점의 라이브러리 해시를 RENDER 입력에 고정하는 방안.

## 4. 코드 수정 전 임시 운영 절차(무과금)

1. 첫 실제 영상의 SCENES 검수 단계(사용자가 Codex로 검수본을 만들기 전)에서 초안의 CRITICAL `soundEvents`를 운영 라이브러리의 범주·태그 목록과 대조한다.
   - BGM·AMBIENCE 외에는 태그가 하나 이상 겹쳐야 한다.
   - 같은 범주의 CRITICAL 사건 수만큼 서로 다른 음원이 있어야 한다.
2. 맞지 않으면 검수본에서 태그를 라이브러리에 있는 단어로 고치거나, 사건을 CRITICAL이 아닌 우선순위로 낮추거나, 음원을 먼저 추가한다.
3. 라이브러리는 사전에 형식·해시·권리 검사를 통과시킨다([음원 가이드](../guides/AUDIO_LIBRARY_GUIDE.md) §5). 진행 중인 요청이 있을 때는 교체하지 않는다.

이 절차는 사람의 확인에 의존한다. 실제 유료 운영을 반복하기 전에는 §3의 코드 보강을 권장한다.
