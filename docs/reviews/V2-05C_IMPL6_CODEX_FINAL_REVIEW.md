# V2-05C-IMPL6-RV2 최종 독립 검증

2026-12-03 KST · Codex · `review/v2-05c-impl6-codex-final`

## 1. 리뷰 대상

| 구분 | 전체 SHA |
| --- | --- |
| 원격 통합 HEAD `integ/v2-05c-legacy-billing` | `57bb3c0f9a8779118a6de89930dc80b9b8db148c` |
| 원격 제품 기준 `feat/v2-05c-local-worker` | `9ec3446a85cda366f7add909760d7c9a72643f59` |
| LEGACY 기준 | `6d5ba550c4ea5dd5649af441cb73a9ea96156716` |
| 통합 제품 코드 | `a1a69bf743ffe725186a5f882c914f3153e81802` |
| 집중 검증 기준 | `d2a9cca8d1dc24588ec709960812ebb08268216c` |
| RV 수정 | `b04664eeecccb9439759146725ef2219b8947e1f` |
| 구현자 리뷰 보고서 | `5685150e70cd6a30764fdadc56ace27a9fa31b19` |

원격 브랜치를 확인하고 지정 SHA에서 별도 리뷰 worktree를 만들었다. 전체 범위는 `9ec3446..57bb3c0`, 집중 범위는 `d2a9cca..57bb3c0`이다. 구현자 보고서와 수정 후 STATE.md의 시험 기록을 대조했다.

## 2. RV-01~03

| 항목 | 판정 | 근거 |
| --- | --- | --- |
| RV-01 청구 증거 우선 보존 | **부분 해결, 승인 차단** | 정상적으로 반환된 503은 PROVEN 상태와 예약을 유지하며 인식 비용은 파일 결정까지 증가하지 않는다. 손상·만료는 확정 청구액으로 실패 정산한다. 고정 기한 경과, receipt 재사용, 중복 정산·재발송·종결 후 다운로드 방지는 기존 회귀 시험에서 통과했다. 최초 파일 GET 전 영속화 및 저장된 증거로 파일만 복구하는 경로는 아래 두 시험에서 실패했다. |
| RV-02 기존 결과 재사용 | **해결** | 같은 장면·프롬프트·참조 버전·방향·해시가 같은 이미지 정체성을 유지한다. 이미 발송되거나 종결된 시도는 기존 예약을 재사용한다. 가격 갱신·견적 만료 후 정상 채택 결과 재사용, 정규화 이미지 변조 차단, Wan 프레임 연결, 승인된 재생성의 새 가격 적용을 회귀 시험에서 확인했다. 새 발송에는 현행 가격·권리·환율과 예산 검사가 적용된다. |
| RV-03 발송 당시 가격 버전 | **해결** | `EffectAttemptService.java:404`의 permit 트랜잭션에서 dispatch와 binding을 기록하며 binding 실패는 트랜잭션을 롤백한다(`:772`~`:777`). 공급자 호출은 커밋 후다. 레지스트리 가격 변경 뒤 복구해도 발송 당시 binding과 이미지 계보의 가격 버전 및 기존 예약이 일치하고, 정산에는 정확히 한 번 실제 청구 금액을 쓴다. |

## 3. Nano Banana 연결

`ProductionSpec.referenceFiles`가 동결된 카탈로그에서 장면의 캐릭터 버전 및 방향을 선택한다. NOVA 1.1 fixture에서 요청의 `image_urls` data URI를 디코딩해 해시를 대조했다. 실제 발송 직전 요청 본문 구성에서도 참조 바이트의 SHA-256과 파일 형식 및 크기를 검사한다. 장면별 프롬프트와 외형 보존 제약이 전달되며 출력은 1장, 세로, 1K PNG로 요청한다. [fal 모델 입력·출력 스키마](https://fal.ai/models/fal-ai/nano-banana-2/edit/api)

fixture의 생성 원본과 정규화본을 각각 저장했다. 기존 이미지 크기·형식 검사와 검수를 거쳐 채택된 정규화 이미지만 Wan 시작 프레임으로 이어졌다. 검수 탈락 후 승인된 재생성 결과가 사용됐으며 캐릭터가 없는 장면은 기존 이미지 경로를 이용했다. 참조 변조·예산 부족·환율 누락·권리 미충족에서 발송 차단을 확인했다. 운영 REAL 연결과 등록된 실물 NOVA 파일, 실제 생성 품질, 실제 청구 대조는 미검증이다.

## 4. LEGACY 통합 비용 안전성

Flux·Wan·Nano는 동일한 `billing(id, currency)`를 쓴다. USD, 정확히 한 행, 요청 ID·endpoint 일치, 추가 페이지 없음, 음이 아닌 정수 nanoUSD를 검증하고 응답 해시를 기록한다. 정수에 소수점 9자리를 적용해 할인 후 USD를 보존한다. 제품 구성은 요청 키와 별도인 `FAL_BILLING_KEY`를 사용한다. 청구 증거 부재·오류 종료·HTTP 거절·응답 유실은 UNKNOWN을 유지하며 최대액 확정과 재발송을 차단한다. [fal Billing Events 계약](https://fal.ai/docs/platform-apis/v1/models/billing-events)

`6d5ba55..57bb3c0`에서 Gemini TTS, 공통 `AttemptFiles`, 관리자 복구를 처리하는 `ProductionCostService`가 동일하다. 증거 재생, 관리자 검증을 포함한 기존 복구 소유권, 3,000원 상한의 계약 상수와 V19 DB 제약을 확인했다. 공급자 계약·정책, 원장 복구 및 receipt 회귀 시험을 독립 실행했다. Nano 특화 복구의 잔여 예외는 §7 참조.

## 5. Windows 한글 경로

Windows의 Temurin 21.0.13에서 `native.encoding`과 `sun.jnu.encoding`이 모두 MS949였다. `JavaArgumentFileTest` 3건이 통과했다. 별도 자식 JVM에서 영문·공백, 한글·공백과 `# & ( ) '`, 영문과 `+ [ ] %` 경로의 클래스가 로드되고 정확한 클래스패스가 반환됐다. 표현 불가 문자는 인코더가 파일 작성 전에 거부한다. `LocalWorkerE2eIT`와 `LocalWorkerFailureIT`에서 FAKE Worker 기동을 확인했다. 런처 변경은 인자 파일 작성에 국한되며 환경 허용 목록과 비밀값 파이프 전달 계약을 유지한다.

## 6. 시험 및 재현

- 독립 단위 **63/63**, Gradle `:backend:test`. `CliRunnerTest` 4, `JavaArgumentFileTest` 3, `SubscriptionCliTest` 4, `NanoBananaSceneImagesTest` 12, `PaidOperationPolicyTest` 18, `SupplierContractTest` 22.
- 독립 통합 **51/51**, Gradle `:backend:integrationTest`. `NanoBananaRecoveryIT` 7, `NanoBananaAttemptIT` 4, `AttemptPipelineExecutionIT` 25, `ProductionCostIT` 9, `LocalWorkerE2eIT` 1, `LocalWorkerFailureIT` 5. 독립 실행 두 과제 모두 실패 및 건너뜀 0건. boot jar 산출과 FAKE Worker 기동을 확인했다.
- 별도 임시 회귀 시험 **2건 모두 결함 재현**, Gradle `:backend:integrationTest --tests '*NanoBananaRecoveryIT.reviewProbe*'`. 기존 HTTP fixture에 DB 조회 및 청구 오류를 주입했고 실행 후 시험 소스를 복원했다. 재현 조건과 관측값은 §7에 기록했다.
- 구현자 기록의 단위 87/87, 통합 113/113, 회귀 7건 수정 전 모두 실패 및 수정 후 모두 통과를 확인했다. 구현자 수치는 STATE.md 기록이며 독립 실행 수치와 구별했다. 독립 검증에서는 수정 후 7건을 재실행했다.
- 한글 경로 review worktree, JDK 21, FFmpeg 9.1, 별도 임시 MariaDB 11.8 두 인스턴스(루프백 34317 및 34318)를 사용했다. 격리 DB에 Flyway V23까지 적용됐으며 시험 후 인스턴스를 종료했다. 제품 DB 및 migration 파일 변경은 없으며 실제 유료 호출, 구독 Worker 호출, REAL 활성화 없이 실행했다. `git diff --check` 및 범위 gitleaks 검사 통과.

## 7. 신규 재현과 심각도

### RV-01a · HIGH · 첫 다운로드 전에 청구 증거 미커밋

- 근거는 ADR-097과 §28의 증거 선커밋 계약이다. `NanoBananaSceneImages.java:139–143`은 Java에서 `supplier.referenceOutput(identity)`와 이미지 처리를 먼저 평가한 뒤 `Produced`를 반환한다. `AttemptMediaWork.java:362`가 그 뒤 `observe`를 호출하고 `EffectAttemptService.java:459`에서 proof를 기록한다.
- 재현은 accepted → Billing Events 200 → 첫 CDN GET 순서에서 GET fixture 진입 즉시 JDBC로 `image:A`의 proof를 조회하는 방식이다. 기대는 커밋된 proof이지만 실제는 **null**이었다. 기존 7건은 GET이 반환된 뒤에 DB를 조회해 이 구간을 검사하지 않는다.
- 이 구간에서 JVM이 종료되거나 처리되지 않은 예외가 나면 확인한 청구 정보와 24시간 기산점이 사라진다. 이후 Billing Events가 재조회되지 않으면 예약은 남고 확정 비용이 원장에 반영되지 않을 수 있다. 재현에서 실제 과금이나 중복 발송은 발생하지 않았다.

### RV-01b · MEDIUM · 이미 보존한 청구 증거가 있어도 파일 복구에 청구 API 성공이 다시 필요

- `AttemptMediaWork.java:345–355`의 PROVEN 경로는 로컬 staged 파일을 복구하지 못하면 전체 Nano poll을 재호출한다. `NanoBananaSceneImages.java:132–143`은 큐 완료 상태와 Billing Events 성공 뒤에만 파일을 읽는다.
- 재현은 첫 다운로드에 503을 반환해 DB proof가 존재하는 것을 확인한 뒤, 파일 응답을 200으로 바꾸고 청구 조회만 503으로 만드는 방식이다. 기대는 IMAGE `SUCCEEDED`이지만 실제는 **`RECOVERY_REQUIRED`**였다. 같은 상태로 기한이 지나면 다운로드가 가능한 결과도 기존 청구액으로 실패 정산된다. 공식 Billing Events의 기본 조회 시작이 24시간 전인 점도 재조회 의존의 영향을 키운다. [fal Billing Events 조회 범위](https://fal.ai/docs/platform-apis/v1/models/billing-events)

## 8. 남은 필수 수정

첫 Billing Events 응답에서 청구 증거와 복구 기한을 커밋한 뒤 파일 GET과 정규화를 시작한다. PROVEN 재개에서는 저장된 증거를 사용하고 동일 job의 파일만 복구한다. 이번에 재현한 두 경계를 회귀 시험에 추가하고 기존 7건의 고정 기한·실패 정산·영수증 재사용·POST 단일성을 유지한다.

## 9. 통합 승인

**보류.** RV-01 수정 후 두 재현 시험과 영향받은 회귀 시험, 최신 통합 PR HEAD CI, ChatGPT 최종 검토 및 사용자 승인으로 종료한다.

## 10. 기존 제품 브랜치 반영

현재 제품 커밋이 통합 HEAD의 조상이므로 Git 계보상 반영 가능하다. 현재 SHA의 반영은 보류한다. 수정본과 CI 검증을 같은 통합 브랜치 PR에서 확인한 뒤 사용자 승인으로 제품 브랜치에 반영한다.

## 11. IMPL7 착수

운영 PC 등록 및 실행 승인 기능 자체는 RV-01의 파일 복구 경로와 분리돼 있다. IMPL6 최종 종료에 따른 순차 착수 판정은 보류한다. IMPL7 착수에는 별도 사용자 승인이 필요하다.

## 12. CI 최소 절차

`.github/workflows/ci.yml`은 해당 통합·리뷰 브랜치 push를 목록에 포함하지 않으며 `pull_request`를 구독한다. 현재 통합 SHA에 대응하는 원격 PR head는 조회되지 않았다. [GitHub 비교 화면](https://github.com/Hjinsu/ai-studio/compare/feat/v2-05c-local-worker...integ/v2-05c-legacy-billing)에서 base `feat/v2-05c-local-worker`, compare `integ/v2-05c-legacy-billing`으로 Draft PR을 열면 기존 CI가 시작된다. PR Checks에서 수정 후 최신 head와 필수 검사 결과를 확인한다. 이번 작업은 리뷰 보고서만 커밋·푸시하는 범위다. [Draft PR 생성](https://docs.github.com/en/pull-requests/how-tos/create-pull-requests/creating-a-pull-request) · [pull_request 실행 조건](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#pull_request)
