# V2-05C-IMPL6 검증 보고서: Nano Banana 연결 · LEGACY 청구 통합 · Windows 한글 경로

- 작성 2026-12-03 KST, Claude Code, 집 PC. 리뷰 브랜치 `review/v2-05c-impl6-claude`(worktree `ai-studio-v2-05c-impl6-review`)
- **독립성 한계**: 같은 Claude Code가 구현과 검증을 모두 맡았다. 이 보고서는 셀프 검증이며, AGENTS.md가 정한 Codex 독립 리뷰를 대체하지 않는다.
- 제품 코드는 수정하지 않았다. 재현용 임시 시험은 실행 후 삭제했으며 커밋하지 않았다.

## 1. 대상

| 구분 | 브랜치 | 전체 SHA |
|---|---|---|
| 기존 제품 기준 | `feat/v2-05c-local-worker` | `9ec3446a85cda366f7add909760d7c9a72643f59` |
| Nano 작업 | `codex/v2-05c-takeover` | `7fd517fac63a9ccf6d1afda109cc418544371e42` |
| LEGACY | `feat/v2-05-legacy-cost-safety` | `6d5ba550c4ea5dd5649af441cb73a9ea96156716` |
| 통합 검증 | `integ/v2-05c-legacy-billing` | `d2a9cca8d1dc24588ec709960812ebb08268216c` |
| 통합 제품 코드 | — | `a1a69bf743ffe725186a5f882c914f3153e81802` |

검증 범위는 `9ec3446..a1a69bf`이다. 원격에서 SHA를 확인한 뒤 위 값으로 고정했다. CI는 두 브랜치 모두 `ci.yml`의 push 대상이 아니고 PR도 없어 실행 이력이 없다. 이 PC에는 `gh`가 없어 별도 조회도 하지 못했다.

## 2. 결론

| 항목 | 결과 |
|---|---|
| Nano Banana 연결 | 핵심 경로 정상. 결함 2건(RV-01, RV-02, 중간)과 경미 1건(RV-03) |
| LEGACY 통합 비용 안전성 | 누락 없음. Flux·Wan·Nano가 같은 `billing(id, currency)` 계약을 사용 |
| 한글 경로 수정 | 정상. 보안 계약 약화 없음 |
| 실제 비용 손실·중복 발송 | 발견하지 못함 |
| 통합 브랜치 | 조건부 승인 가능(§7) |

## 3. Nano Banana 연결 검증

확인 결과(코드와 `NanoBananaSceneImagesTest` 8건, `NanoBananaAttemptIT` 4건):

- **동결 참조 이미지**: `ProductionSpec.referenceFiles(shot, catalog)`의 승인된 참조만 쓴다. `ImageEdit` 입력이 참조 SHA-256 목록을 담으므로 참조가 바뀌면 다른 입력이 된다.
- **발송 직전 해시 확인**: `prepare()`가 `validateReferenceFiles()`로 요청 본문을 미리 만든다. 이때 `startFrame()`이 각 파일의 SHA-256(장당 8 MiB 이하)과 PNG/JPEG 시그니처, 합계 12 MiB를 검사한다. `submit()`도 같은 검사를 다시 거친다. 불일치하면 예약 전에 `PROVIDER_START_FRAME_UNAVAILABLE` 보류가 된다(IT로 확인, 발송 0, 예약 0).
- **장면 프롬프트 연결**: `shot.imagePrompt()` + 외형 보존·금지 지시 + `mustNot`. `image_urls`는 참조의 data URI다. 1장·9:16·1K·PNG·검색 OFF.
- **참조 원본과 생성 이미지 구분**: 저장되는 `SOURCE_IMAGE`는 fal 출력이고, 정규화본은 그 출력에서 파생된다. IT에서 정규화 해시가 참조 해시·원 출력 해시와 다름을 확인했다.
- **원본·정규화본 저장과 기존 QC**: `AttemptBundles.image` → `ImageNormalizer`(720×1280 이상, 확대 2.0 이하, 단일 프레임) → 기존 이미지 Vision 검수(`reviewed`).
- **Wan 시작 프레임**: 채택된(`reviewed`가 PASS 또는 사람 승인으로 반환한) 결과의 `NORMALIZED_IMAGE` 해시가 `videoInput`과 클립 호출에 들어간다. 탈락한 결과는 반환되지 않아 클립에 쓰이지 않는다.
- **캐릭터 없는 샷**: 참조가 없으면 기존 `providers.image` 경로를 그대로 쓴다(IT로 확인).
- **예산·환율**: Nano 최대액(USD→KRW 올림)이 이후 필수 비용에 반영된다. 부족하면 TTS부터 `EFFECT_REJECTED`(IT). 환율이 없으면 `MEDIA_EXCHANGE_RATE_MISSING`(단위 테스트).
- **권리**: `quote()`의 `dispatchBlocker`가 권리 기록이 없으면 거부한다. 저장 권리 기록은 `ApprovedSku.rightsRecord`와 같은 값(상업 이용·게시 허용, 재배포 불가)이다.
- HTTP fixture 결과는 실제 AI 생성 품질의 근거가 아니다.

### RV-01 · 중간 · 청구 확인 후 파일이 쓸 수 없으면 증거가 기록되지 않고 영구 UNKNOWN

- **위치**: `NanoBananaSceneImages.poll()` → `FalQueueSupplier.retrieveReferenceEdit()`
- **원인**: 기존 계약(§28, `AttemptFiles.prove`)은 "실행 증거를 먼저 기록하고 파일은 그 뒤"다. 증거가 기록되면 복구 기한이 고정되고, 파일 실패는 `EXECUTED_FAILED`와 사람 판단으로 끝난다. Nano 경로는 청구를 확인한 뒤 다운로드·PNG 검사·정규화까지 모두 성공해야 `Produced`를 반환한다. 그 사이 어느 단계에서든 예외가 나면 `query()`가 `Unknown(POLL_FAILED)`로 바꾼다.
- **재현**(임시 IT, 청구 행은 있고 출력은 400×400 PNG): 4회 실행 후 IMAGE `RECOVERY_REQUIRED/EFFECT_UNKNOWN`, 작업 `UNKNOWN`, 예약 120원 유지, 인식 비용 0(실제 청구 0.067 USD = 100.5원 미기록), 미디어 항목 증거 없음·복구 기한 없음, 조회마다 재다운로드(3회).
- **영향**: 중복 발송이나 과소 예약은 없다(최대액 예약 유지). 다만 청구가 확인된 비용이 원장에 반영되지 않는다. 요청은 자동 종료나 사람 판단 경로 없이 멈추고, 결과 URL 만료·형식 불량에도 같은 상태가 된다.
- **수정 방향**(설계 변경 없음): 청구 확인 시점에 증거를 담은 `Produced`를 반환한다. 다운로드·검사·정규화는 기존 파일 경로(`AttemptFiles.adopt`)에서 실패하게 해서 고정 기한과 `EXECUTED_FAILED`로 이어지게 한다. 회귀 시험을 추가한다.

### RV-02 · 중간 · 채택된 이미지가 있어도 매 실행 현재 SKU로 다시 견적해 요청이 멈춤

- **위치**: `AttemptMediaWork.shots()`가 샷마다 `nanoImages.prepare()`를 호출한다. `ImageEdit` 입력은 `priceVersion`을 포함하고, `prepare()`는 `quote()`(유효기간 검사)를 거친다.
- **재현**(임시 IT: 샷 A 이미지 채택, 클립 A 대기 중 SKU 변경):
  - 가격 버전 갱신: 같은 키에 다른 입력 해시가 생겨 `EffectAttemptService.reserve`가 `RESOURCE_CONFLICT`("The effect request changed")를 낸다. 실행기가 `MEDIA_INTERRUPTED`로 보류하고 재시도해도 계속 실패한다.
  - 유효기간 만료: 새로 보낼 이미지가 없는데도 `PROVIDER_PRICE_EXPIRED`로 보류된다.
  - 두 경우 모두 Nano 재발송은 0이고 미정산 작업도 0이다.
- **영향**: 비용 손실은 없다. 다만 사람 보류(예: `MEDIA_REVIEW_UNCERTAIN`)로 며칠 대기하는 사이 SKU 갱신이나 만료가 일어나면, 진행 중인 요청이 SKU를 되돌리기 전까지 진행할 수 없다. 기존 Flux 경로는 입력에 가격 버전이 없어 이 문제가 없다.
- **수정 방향**: 이미 채택되었거나 발송된 시도에는 견적과 재구성 없이 기록된 입력을 사용한다. 견적은 새 발송이 필요할 때만 낸다. 또는 장면 입력 해시에서 가격 정보를 분리하고, 가격은 예약 요청 해시로만 묶는다. 어느 쪽이든 회귀 시험을 추가한다.

### RV-03 · 경미 · 복구 결과 계보의 가격 버전이 발송 당시가 아닌 현재 SKU 값

`poll()`은 `retrieveReferenceEdit(identity, sku.priceVersion(), …)`에 현재 SKU를 넘긴다. SKU 갱신 뒤 복구된 결과는 계보에 새 가격 버전이 기록된다. 정산 금액은 청구 행 기준이라 비용에는 영향이 없다.

## 4. LEGACY 통합 비용 안전성

`6d5ba55` 대비 `a1a69bf`의 차이는 Nano 추가분과 `MediaSuppliers` 7인자 생성자 공개 범위뿐이다(diff 확인). `ProductionCostService`, `GeminiTtsSupplier`, `FakeProviderHttp`, `AttemptFiles`는 LEGACY와 동일하고 migration 변경은 없다.

- **공통 청구 계약**: `billing(id, currency)` 하나만 남았다. USD 외 통화는 거부한다. 별도 `FAL_BILLING_KEY`(운영 구성)로 `endpoint_id`·`request_id`·`limit=2`를 조회한다. 행은 정확히 1개, `has_more=false`, `next_cursor` 없음, 요청 ID·endpoint 일치, 0 이상의 정수 `cost_estimate_nano_usd`를 요구한다. 금액은 nanoUSD÷10⁹이며 증거에 응답 SHA-256을 남긴다. Nano도 같은 메서드를 쓴다.
- **중복·불명 행, 증거 없음**: 예외를 던지면 `query()`가 Unknown으로 처리해 UNKNOWN을 유지한다. 오류 종료도 UNKNOWN이다. 청구 행이 없으면 다운로드도 하지 않는다(IT: 청구 도착 후 정산).
- **HTTP 거절·응답 유실**: 모든 fal SKU에서 `Unknown`이다. 최대액 정산 분기는 제거되었다.
- **중복 발송·receipt 재사용·고정 복구 기한**: `EffectAttemptService`의 예약·허가·`permit` 재생과 `AttemptFiles`는 변경되지 않았다. Nano 시험에서 응답 유실·거절·재조회 후 POST는 1회였다. 기존 `AttemptPipelineExecutionIT` 25건(고정 기한·receipt 재사용 포함)이 통과했다.
- **Gemini TTS**: `PaidOperationPolicyTest` 18건과 `SupplierContractTest` 22건이 통과했다.
- **복구 관리자 경로**: `ProductionCostIT` 9건이 통과했다.
- **3,000원 총한도**: 채널 정책 데이터이며 이번 변경은 이를 건드리지 않는다.
- **청구 기록 도착 전 복구**: UNKNOWN을 유지하다가 청구 행이 도착하면 정산과 채택이 된다(IT). 단 청구 확인 뒤 파일이 실패하는 경우는 RV-01이다.

## 5. Windows 한글 경로

- **인코딩 일치**: JDK 21 런처는 인자 파일을 OS 기본 인코딩으로 읽는다. 이 PC 기준 `native.encoding`=`sun.jnu.encoding`=MS949다. UTF-8로 쓰면 자식이 `C:\Users\…\諛뷀깢 �솕硫�\…`를 받고, MS949로 쓰면 원래 경로를 받는 것을 직접 실행으로 확인했다. 따라서 `JavaArgumentFile.charset()`(`native.encoding`)은 런처와 일치한다.
- **회귀 시험**: `JavaArgumentFileTest` 3건은 한글 폴더를 실제 자식 JVM으로 확인한다. 구현자 보고대로 UTF-8로 되돌리면 실패한다.
- **특수문자**: `바탕 화면 #1 & (x) 'q' 한글`, `C++ [v2] 50% x`, 영문 경로 모두 자식 JVM이 같은 경로를 받았다. `;`가 든 폴더는 직접 `-cp`로 넘겨도 실패한다. Windows 클래스패스 구분자의 제약이라 이번 변경과 무관하다.
- **표현 불가 문자**: 인코더가 `REPORT`이면 `IOException`으로 거부하고 파일을 쓰지 않는다(단위 테스트). Worker 기동은 `IllegalStateException`으로 실패한다(fail-closed).
- **보안 계약**: `LocalWorkerLauncher` 변경은 인자 파일 쓰기 1줄뿐이다. 환경 허용 목록(`CliRunner.ALLOWED_ENVIRONMENT`), 비밀값 파이프 전달, `CliRunner`·`LocalWorkerMain`은 변경되지 않았다.

## 6. 테스트

### 구현자 실행 기록 확인(STATE.md)

- 통합본 한글 경로: 단위 540/540, 통합 372 통과·1 건너뜀. `ProductMediaIT`는 첫 실행에서 초기화에 실패했다. 원인은 `ProductMediaIT.java:111`의 `Path.of(System.getenv("AI_STUDIO_TEST_FIXTURE_ROOT"))` NPE다. 이 클래스는 FFmpeg 변수만으로 활성화되지만(`@EnabledIfEnvironmentVariable`) Javadoc(68행)에 fixture·글꼴 변수도 요구한다. 지정 후 20/20 통과했다.
- 영문 경로: 단위 540/540, 통합 389 통과·1 건너뜀, `ProductionGrantsIT` 2건 실패. 실패는 "Too many connections"(임시 DB `max-connections=300`, FFmpeg 스위트까지 한 JVM에서 실행해 캐시된 컨텍스트가 늘어난 상태)이고 단독 재실행에서 통과했다. 구현자 worktree가 삭제되어 원본 XML은 남아 있지 않다. 본 검증에서 FFmpeg 스위트와 함께 다시 실행해 통과를 확인했다(아래).

### 본 검증 실행(리뷰 worktree, 한글 경로, 통합 HEAD `d2a9cca` = 제품 코드 `a1a69bf`)

환경: JDK 21 toolchain, 임시 MariaDB 11.8 127.0.0.1:3307(작업 DB 3306 미사용), FFmpeg 9.1, V2-04 인수 fixture·글꼴.

| 구분 | 결과 |
|---|---|
| 단위: `CliRunnerTest` 4, `JavaArgumentFileTest` 3, `SubscriptionCliTest` 4, `NanoBananaSceneImagesTest` 8, `SupplierContractTest` 22, `PaidOperationPolicyTest` 18, `FakeProviderHttpTest` 1 | 60/60 |
| 통합: `NanoBananaAttemptIT` 4, `LocalWorkerE2eIT` 1, `LocalWorkerFailureIT` 5, `AttemptPipelineExecutionIT` 25, `AttemptProductionE2eIT` 3, `ProductionGrantsIT` 2, `ProductMediaIT` 20, `ProductionCostIT` 9, `PlanningExecutionIT` 74 | 142 통과·1 건너뜀(라이브 Edge) |
| 재현 임시 IT 2건(RV-01, RV-02) | 결함 재현, 삭제 |
| 특수문자 경로 직접 실행(Python + JDK 21) | §5 |

영문 경로 전체 실행과 프런트 테스트는 이번 검증에서 다시 실행하지 않았다(구현자 실행 기록만 확인).

## 7. 판단

- **실제 결함**: RV-01(중간), RV-02(중간), RV-03(경미). 실제 비용 손실, 중복 발송, 보안 약화는 발견하지 못했다.
- **현재 제품에서의 영향**: 제품 구성 중 `NanoBananaSceneImages`를 `AttemptMediaWork`에 연결하는 곳이 없다. FAKE 구성은 기존 7인자 생성자를 쓰고, REAL v2-media-3 구성은 없다. 따라서 RV-01·02는 운영 Nano SKU를 등록하고 REAL 구성을 연결하기 전에는 실행되지 않는다.
- **통합 브랜치 승인**: 조건부 승인 가능. LEGACY 계약 통합과 한글 경로 수정은 승인 가능하다. RV-01·RV-02는 Nano SKU 등록이나 REAL 연결 전에 반드시 수정과 회귀 시험을 거쳐야 한다. 제품 브랜치 반영 전에 고칠지는 사용자가 결정한다.
- **기존 제품 브랜치 반영**: 사용자 승인과 Codex 독립 리뷰 후 가능하다. 이 보고서만으로는 반영하지 않는다.
- **운영 PC 등록 작업 착수**: 이번 결함은 Nano 경로에 한정되어 운영 PC 등록·실행 승인 작업과 겹치지 않는다. 사용자 승인 시 착수 가능하다.
- **남은 필수 차단**: Codex 독립 리뷰, RV-01·RV-02 수정(Nano 활성화 전), 사용자 승인. 운영 Nano SKU의 단가·권리 공식 재확인과 실제 소액 청구 대조는 별도 승인 대상이다.
