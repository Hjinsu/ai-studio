# V2-05 수정 독립 재검수

2026-11-30 KST · V2-05-FIX / RE-REVIEW · 검수 Claude Code · **HOLD · 최종 승인 불가(H03 잔여)**

- 검수 대상: `v2/05-fix` **`2bf0efa29825fe4a94986ada3cf8e7ee90827b95`**(원격 HEAD와 일치). 수정 커밋 `21cbf65`·`87bfcbf`·`2bf0efa`, 제품 기준 `1f9ea08`.
- 기준 검수: `acaefbe`의 [V2-05_CODEX_REVIEW.md](https://github.com/Hjinsu/ai-studio/blob/acaefbe40171da91552e395cbd71a4adf9a15a84/docs/reviews/V2-05_CODEX_REVIEW.md), 수정 보고 `docs/reports/V2-05_FIX_REPORT.md`.
- 방식: 별도 worktree(`review/v2-05-fix`)에서 `git diff 1f9ea08 2bf0efa`의 제품 코드 33개 파일과 회귀 테스트를 정적으로 검토했다. 필요한 근거 하나만 실행했다(§3). 제품 코드와 `v2/05-fix`는 변경하지 않았다. 실제 유료 API, 운영 DB, 무인 Worker, 업로드와 병합은 수행하지 않았다.

## 1. 판정 요약

| ID | 판정 | 근거 요약 |
|---|---|---|
| B01 Fake/Real 격리 | **CLOSED** | 모드 동결, 발송 시점의 귀속, 복구 시 일치 검사, 재시작 회귀 |
| H01 취소 후 정산 | **CLOSED** | 취소 요청도 기존 job을 증거 전용으로 조회해 단일 정산하고 자산은 채택하지 않음 |
| H02 견적 만료 후 복구 | **CLOSED** | 발송 시점의 금액·통화·가격 버전으로 조회하며 신규 견적에 의존하지 않음 |
| H03 피사체 움직임 | **OPEN(부분 해결)** | 오판 통과는 차단됨. 불확실 HOLD를 해제할 경로가 없어 요청이 영구 정지함(§2.4) |
| M01 마지막 RENDER 시도의 큐 승인 | **OPEN** | 수정 범위 밖으로 남김(보고서에 명시). 비차단 |
| M02 신뢰 문서 루트 경계 | **OPEN** | 수정 범위 밖으로 남김. 비차단, 운영 경계 검증 필요 |
| L01 대기 주기 기한 회귀 | **OPEN** | 회귀 미추가. 비차단 |

**정확한 SHA의 CI**: run [`46440249690`](https://github.com/Hjinsu/ai-studio/actions/runs/46440249690)에서 `head_sha=2bf0efa…` 7/7 성공을 확인했다(Linux 단위·통합, Windows 백엔드, 프런트 2개, Edge E2E, OpenAPI, Gitleaks).

## 2. 결함별 검토

### 2.1 B01 · CLOSED

- **모드 동결**: `ProductionRequestService`가 `v2-media-2` 요청을 만들 때 현재 전송 모드를 `RealMediaProfile.supplierMode`에 넣는다. 프로필은 기존 불변 트리거와 해시로 보호된다. `fromChannel`은 null 모드를 거부한다.
- **재시작 후 격리**:
  - `MediaFlow.run`은 유료 단계에서 프로필 모드와 현재 공급자 모드를 비교한다. 다르면 공급자 호출 없이 `MEDIA_SUPPLIER_MODE_MISMATCH`로 RECOVERY_REQUIRED가 된다. 모드가 없는 경우는 `MEDIA_SUPPLIER_MODE_UNVERIFIED`다.
  - 같은 검사가 비용 포트에서 한 번 더 이뤄진다. `executeReal`은 예약 트랜잭션 안에서 `matchesSupplierMode`를 검사하고 불일치면 REJECTED를 반환한다. `recoverReal`은 dispatched 여부, 프로필 모드, 귀속 행의 mode·route·priceVersion이 모두 일치해야 조회한다.
- **발송 시점 귀속**:
  - `production_provider_binding` 행은 permit과 같은 트랜잭션에서 INSERT된다(`decision.send() != null`일 때).
  - 앱 권한은 SELECT·INSERT만이다(`prod-app-grants.sql`). 이 범위에서 귀속 행은 앱이 바꿀 수 없다.
- **Fake 실행 경계**:
  - Fake 발송은 `fake-dispatch-enabled`로 별도 활성화한다. 실제 발송 스위치는 `real-dispatch-enabled`이며 기본값 false다.
  - `fake-transport=true`이면 DB 연결 전에 `local & !prod & !docker` 프로필, loopback 주소, `ai_studio_(test|e2e)_*` 스키마를 요구한다.
- **회귀**:
  - `reviewedWorkerPlanningHandsOffToNarration(-2)`는 Fake로 접수한 operation에 REAL 어댑터를 제시한다. 이때 submit·poll·retrieve는 각각 0회이고, 미발송 item은 REJECTED, 귀속은 FAKE 유지, operation은 1건이다.
  - 새 lease로 실행하면 `MEDIA_SUPPLIER_MODE_MISMATCH`가 저장된다.
  - DB 가드는 `RequiredDatabaseEnvironmentPostProcessorTest`가 검증한다.
- **모드 증거 없는 작업**:
  - V17 이전 요청(프로필 모드 null)은 발송·조회하지 않는다.
  - 귀속 행이 없는 기존 dispatched operation은 `recoverReal`에서 RECOVERY_REQUIRED가 된다. 추정 발송은 없다. 보고서대로 독립 증거와 기존 `reconcile`로만 처리할 수 있다.
- **V17·기존 데이터**: 신규 테이블만 추가했고 기존 행은 변경하지 않는다. FK와 CHECK(`FAKE`/`REAL`)가 있다. 업그레이드 IT의 migration 수 기대값을 정정했고(`87bfcbf`) CI 통합 테스트로 확인된다. 기존 migration은 수정하지 않았다.

### 2.2 H01 · CLOSED

- `MediaFlow.recoverCosts`는 취소된 실제 미디어 요청에서 `RealPaidItems.recoverCosts`를 부른다. 이 메서드는 일반 `recover`가 RECOVERY_REQUIRED인 item에 대해서만, 동결 입력으로 바인딩한 공급자로 `recoverReal`을 호출한다.
- `recoverReal`은 `request.cancelled()`를 `evidenceOnly`로 전달한다.
  - fal은 다운로드 없이 증거만 반환하고, `RealBundles`도 이를 가공하지 않는다.
  - `completeReal`은 payload가 비었으면 자산 채택 없이 `EXECUTED_FAILED`로 정산한다.
- 공급자 작업이 아직 진행 중이면 `MEDIA_SUPPLIER_QUEUED`/`MEDIA_EFFECT_PENDING`으로 대기한다. 이 경우 submit 경로는 없다.
- 실행기 IT(`-1`)가 다음을 단언한다.
  - 접수 → 취소 → `runOnce` → CANCELLED
  - submit 1, poll 1, retrieve 1(증거 전용, 원래 금액·가격 버전·통화)
  - 인정 비용 1, 예약 잔액 0, 채택 자산 0
- UNKNOWN이고 job이 없는 operation은 기존대로 격리·예약 유지다.

### 2.3 H02 · CLOSED

- `FalQueueSupplier.retrieve`는 더 이상 `quote()`를 호출하지 않는다. SKU 일치만 확인하고, `RecoveryCharge`의 금액·통화·가격 버전으로 증거를 만든다.
  - 금액·통화는 operation의 `estimateOriginal`·`originalCurrency`, 가격 버전은 귀속 행의 값이다.
- 신규 발송은 여전히 신규 견적의 유효기간과 승인 플래그를 따른다.
- `SupplierContractTest.acceptedFalJobSettlesAfterExpiryUsingTheOriginalMaximum`의 고정 시계 회귀가 다음을 검사한다: 만료 전 접수, 만료 후 `PROVIDER_PRICE_EXPIRED`, 기존 job은 원래 최대 금액·통화로 복구, HTTP는 POST 1·GET 2.
  - 이 회귀는 `evidenceOnly=true`만 다룬다. 만료 후 결과 채택(`false`)은 코드상 같은 금액 경로지만 회귀가 없다(BACKLOG).
- 기존 3,000원 상한, 단일 permit, lease·epoch, UNKNOWN 예약 유지 경로에서 변경이나 우회는 확인되지 않았다.

### 2.4 H03 · OPEN(부분 해결)

**해결된 부분: 오판 통과 차단**

- `MotionProbe`는 YDIF를 버렸다. 대신 96×160·15 fps 그레이스케일을 쓰고, 다음 조건을 모두 만족할 때만 사건으로 인정한다.
  - 가장자리 네 구역에 텍스처 있는 정지 기준점이 모두 있다.
  - 불안정한 가장자리 타일이 1개 이하다.
  - 내부 변위 타일이 2개 이상이고, 변경 타일이 20개 이하다.
- 밝기 변화, 카메라 이동·흔들림, 줌에 대해 `motion=false`와 `confidentPeak=false`를 테스트한다(`rejectsGlobalBrightnessAndCameraOnlyMovement`).
- 효과음 자동 앵커는 `confidentPeak`일 때만 적용한다. 그렇지 않으면 기존 큐 검수 경로가 유지된다.
- RENDER는 필수 움직임 장면이 증거를 얻지 못하면 합성 전에 HOLD한다.

**남은 결함: 불확실 HOLD에 해제·검수 경로가 없음**

원 검수의 수정 조건 "판단이 불가능하면 장면별 검수로 보낸다"를 충족하지 못한다.

- **위치**:
  - `RealMediaWork.java:463–466`(HOLD `MEDIA_SUBJECT_MOTION_REVIEW_REQUIRED`)
  - `ExecutionMapper.java:100–103`(해당 사유의 RETRY_WAIT를 claim에서 제외)
  - `MediaCueReviews.java:80–89`(승인 API는 `MEDIA_CUE_REVIEW_REQUIRED`만 해제)
  - 프런트에는 해당 코드의 문구·조치 UI가 없다.
- **재현 조건**: `subjectMotionRequired=true`인 장면이 I2V CLIP으로 계획되고, 클립이 다음 중 하나에 해당하면 된다.
  1. 배경이 매끄럽다(그라데이션, 아웃포커스, 하늘 등).
  2. 카메라가 미세하게 이동한다.
  3. 피사체가 느리게 움직인다.
  4. 피사체 표면에 텍스처가 적다.
- **경과**: IMAGE·I2V 비용이 이미 쓰인 뒤 RENDER가 HOLD에 들어간다. 이후 실행기는 요청을 claim하지 않는다. 승인·재생성 API가 없으므로 요청은 RUNNING으로 남고, 사용자에게 가능한 조치는 취소뿐이다.
- **실측(§3)**: 실제로 국소 피사체가 움직이는 합성 클립 9종 중 5종이 `motion=false`였다.
  - 미검출: 회색 격자 배경 위 60 px/s 이동(720p 기준), 매끄러운 그라데이션 배경, 흐린 배경, 배경이 12 px/s로 미세하게 흐르는 경우, 무늬 없는 피사체.
  - 검출: 격자 배경 위 120·220 px/s 이동.
  - 따라서 실제 Wan I2V(파스텔 3D 등 부드러운 배경) 클립에서 HOLD가 자주 발생할 가능성이 높다.
- **영향**: 비용 안전성 문제는 아니다(추가 발송·재발송 없음). 유료 산출물이 쓰인 요청이 해제할 수 없는 상태로 멈추는 운영 결함이다. 수정 보고서도 "기준점이 적은 장면은 자동 승인 범위에서 제외"라고 인정하지만 대체 경로를 제공하지 않는다.
- **수정 권고**(택1 이상, 설계 승인 필요):
  1. 큐 검수와 같은 해시 결합 장면별 승인 API·UI(미리보기 포함)를 추가한다. 승인 시 해당 장면을 사람 검토 근거로 QC에 기록한다.
  2. 사용자가 해당 장면을 I2V 재생성이나 다른 대안으로 바꾸도록 명시적 HOLD 사유와 조치를 제공한다. 재생성은 신규 비용 예약·한도를 따른다.
  3. 최소한 HOLD 사유 문구와 "취소 외 조치 없음"을 UI에 표시한다.
- **필요 회귀**:
  - 매끄러운 배경의 실제 움직임 클립이 HOLD → 장면 승인 → RENDER 재개 → QC 기록되는 실행기 IT
  - 승인 해시가 바뀌면 무효화되는지
  - 마지막 RENDER 시도에서도 재개되는지(M01과 같은 문제)

### 2.5 M01 · M02 · L01 · OPEN(비차단)

수정 보고서에 비차단 후속으로 남긴다고 명시되어 있고, 해당 코드에는 변경이 없다. M01은 H03 잔여 결함과 같은 계열(HOLD 이후 재개 보장)이므로 함께 처리하기를 권한다.

## 3. 이번 검수에서 실행한 근거

| 항목 | 결과 |
|---|---|
| CI | run `46440249690`, `head_sha` 정확히 일치, 7/7 성공 |
| `MotionProbe` 실측 | 검수 worktree에 임시 JUnit을 두고 FFmpeg 9.1로 합성 클립 9종을 만들었다. 제품과 같은 `MotionProbe.arguments`/`analyze`로 측정했다. 커밋하지 않았고 실행 뒤 삭제했다. 결과는 아래 표와 같다 |
| 전체 회귀 | 반복하지 않음. 수정 보고서의 단위 377/379(실패 0)와 선별 통합 8/8은 CI 결과로 갈음 |

| 합성 클립(5 s, 720×1280, 무늬 피사체 240 px) | motion | confidentPeak |
|---|---|---|
| 격자 배경 + 120 px/s 이동 | true | true |
| 격자 배경 + 220 px/s 이동 | true | true |
| 기존 테스트 `plainClip` 유형 | true | true |
| 격자 배경 + 60 px/s 이동 | **false** | false |
| 그라데이션 배경 + 60·220 px/s 이동 | **false** | false |
| 흐린 testsrc2 배경 + 60 px/s 이동 | **false** | false |
| 격자 배경 12 px/s 미세 이동 + 피사체 이동 | **false** | false |
| 격자 배경 + 무늬 없는 피사체 | **false** | false |

밝기·카메라·줌 부정 사례가 거부된다는 것은 수정 테스트로 확인된다. 위 결과는 그 대가로 실제 움직임의 미검출(HOLD)이 넓다는 것을 보여준다. 오판 통과보다 안전한 방향이므로 HOLD 자체는 타당하다. 결함은 해제 경로가 없다는 점이다.

## 4. 새 안전성 문제 검토

수정으로 새 비용·발송 안전 문제가 생긴 경로는 확인되지 않았다.

- 단일 dispatch: 귀속 INSERT가 permit과 같은 트랜잭션에 있고, 불일치 시 REJECTED·RECOVERY_REQUIRED만 반환한다.
- UNKNOWN 격리: job이 없는 UNKNOWN은 그대로 예약 유지다. Fake가 재시작 후 job을 잊어 404를 반환하는 경우도 UNKNOWN을 유지한다.
- 보호 실행기·scratch 계약: `ProtectedRunner`, scratch 볼륨 조건, Job Object 코드는 변경되지 않았다. `RealComposer.probe`는 기존 `DECODE_QC` 목적과 `tools.read` 상한(`MotionProbe.MAX_BYTES`)을 사용하고, 출력 파일을 먼저 지운다.
- 자막 OFF, 원본 오디오 제거, 음원 권리 검사는 변경되지 않았다.

## 5. BACKLOG

- `MEDIA_SUPPLIER_MODE_MISMATCH`·`MEDIA_SUPPLIER_MODE_UNVERIFIED`와 귀속 없는 기존 operation은 RECOVERY_REQUIRED로 안전하게 멈춘다. 다만 운영자 화면 문구와 처리 안내(설정 복원 또는 `reconcile`)가 없다. 프런트 라벨을 추가한다.
- 귀속 route에 현재 설정의 endpoint·queue 경로가 포함된다. 설정만 바뀌어도 기존 job 조회가 정지하므로(안전 방향) 운영 문서에 명시한다.
- 복구 시점에 SKU 권리가 불완전하면 증거만 정산하고 결과를 버린다(`EXECUTED_FAILED`). 보수적인 처리지만 비용이 쓰인 결과를 잃으므로 사유를 화면에 남긴다.
- 견적 만료 후 취소되지 않은 job이 결과 채택까지 원래 금액으로 정산되는 회귀(`evidenceOnly=false`)를 추가한다.
- V2-05A 통합 시 `RealMediaProfile`(`supplierMode` + `prompts`·전략 필드), `ExecutionMapper` HOLD 목록, `MediaFlow`·`ProductionExecutor`에서 충돌하는 지점을 맞춘다. 모드 검사가 전략 HOLD·`deferStep`보다 먼저 실행되는지 통합 회귀로 확인한다.

## 6. 최종 판정

- **최종 승인 불가.** 검수 SHA는 `2bf0efa29825fe4a94986ada3cf8e7ee90827b95`다.
- B01·H01·H02는 CLOSED다. 비용·발송·복구 경계는 승인 가능한 수준으로 판단한다.
- H03은 오판 통과를 막았으나 불확실 HOLD를 해제할 경로가 없어 OPEN이다. 실제 I2V 제작에서 유료 산출물이 쓰인 요청이 취소 외에는 끝나지 않을 수 있다.
- 다음 단계:
  1. 구현 담당자가 H03 잔여(장면별 검수 또는 대체 경로) 설계안을 제출하고 사용자 승인을 받는다.
  2. 회귀(§2.4)를 추가하고, 새 SHA에서 H03과 M01만 재검수한다.
  3. CLOSED 항목은 해당 경계 코드가 다시 바뀌지 않는 한 재검수하지 않는다.
