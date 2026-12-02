# V2-05B 3차 독립 기술 리뷰

**CHANGES REQUIRED** · 2026-12-02 KST · V2-05B-DESIGN · PROPOSED

## 리뷰 기준

원격 설계 브랜치 `docs/v2-06-reference-image-pipeline`에서 **`62cb38893f06686b82385e365a30c2b35e956bfe`**를 검토했다. 집중 범위는 `46adef177677d019165c3138a20fd70fa992420b..62cb38893f06686b82385e365a30c2b35e956bfe`, 전체 정합성 범위는 `ab5019d..62cb388`다. 이전 리뷰 원문은 각각 `8b8c7ee52e3648a04a33ccc251e7b1432f665c51`, `72a88dbc6cb2c5847a4556ee19fde210c27c506f`에서 확인했다. 집중 diff 5개 파일과 전체 변경 경로를 확인했다. 전체 범위에서 backend, frontend, OpenAPI diff는 없다.

검토 자료는 설계 본문, Claude 대응 보고서 2, 이전 Codex 리뷰 1·2, DECISIONS·STATE·TASKS, AGENTS와 협업 규칙, T02_BUDGET_LEDGER, V2-04_COMMON_CONTRACT 및 제품 `254977c`의 ProductionCostService, ProductionCostMapper, MediaCostMapper, BudgetReservationService, FalQueueSupplier, ExecutionMapper, WorkerInstructions, ScriptAlignment·Shots 관련 코드와 기존 ProductionCostIT·ProductionPortsIT·PlanningExecutionIT·RealPaidItemsTest 등 회귀 테스트 경로다. 아래 **설계**는 `docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md`다.

## R2-01~06 재판정

| ID | 상태 | 판정 근거 및 경계 |
|---|---|---|
| R2-01 | **DEFERRED_WITH_GUARD** | §23-4의 B 기본 OFF, C·운영 가격 차단, 파일/사건 분리, 버전·차액·STALE/CONFLICT, 68자 키는 적절하다. 기존 T02 환불·조정·지연 과금 및 원래 버킷/고정 환율을 보존한다. 실제 청구 행 ID/버전/금액 최종성 및 R3-05 확인 전 B 차단. A와 fake 정정 fixture를 막지 않는다. |
| R2-02 | **PARTIALLY_RESOLVED** | §24의 요청 내 원자 검사, DAY/MONTH 부족 시 보류, POST 재시도·fallback 금지, ID 없는 장애의 UNKNOWN, 비용 상한 미산정 차단은 개선됐다. 기존 SQL을 품질 재생성에 그대로 적용할 수 없고 UNKNOWN 해제 규칙이 증거 계약을 약화한다(R3-01/02). |
| R2-03 | **PARTIALLY_RESOLVED** | §25-4의 대본·명세 입출력·TTS 입력·Worker 입력·검수 식별자 분리가 해결됐다. 음성/스타일/모델 변경이 별도 TTS identity를 바꾼다. 구 앱 롤백 절차는 일부 차단 실패와 기존 허가를 처리하지 않는다(R3-03). |
| R2-04 | **PARTIALLY_RESOLVED** | §26의 12개 경계 사례, 100ms 폐기, 공칭 버킷+실출력 검증, 추정 경계 무음 차단·cue 합침, 최종 오차 기준이 개선됐다. 비용 발송 전 명세를 절대 샷 경계로 바꾸는 규칙이 이번 수정에서 빠졌다(R3-04). |
| R2-05 | **PARTIALLY_RESOLVED** | §27의 세대 잠금, 허가 시점 선택, 구 세대 비용 귀속, 복원 시 정책·권리 재평가, QC 바이트 변경 후 패키지·사람 확인 갱신이 개선됐다. 기존 전역 비용 순서와 새 전역 정책 변경 경로를 합친 잠금 계약이 빠졌다(R3-05). |
| R2-06 | **RESOLVED** | §28·ADR-097은 최초 고정 24시간, 일시 403 재조회, 확정 유실 즉시 증거 금액 정산, UNKNOWN 조사, receipt 재사용과 유료 재발송 금지를 복원했다. RESULT_UNRECOVERABLE은 결과 원인 코드다. 실제 어댑터 변경 및 회귀가 필요하다(아래). |

기존 RV 최종 상태는 **RESOLVED** RV-06·08·11, **PARTIALLY_RESOLVED** RV-02·03·04·05, **DEFERRED_WITH_GUARD** RV-01·07·09·10이다. RV-08의 동일 manifest 재채택·별도 전달·로컬/클라우드 구분과 RV-11의 원본 식별·NOTICE·도구 제외에 변경이 없다. RV-07은 U8/U14 및 불확실 판정 보류, RV-09는 실제 참조 해시·ACL·권리 검증 및 미승인 공개 차단, RV-10은 사람 최종 확인과 채널별 명시 승인으로 차단 조건을 유지한다.

## 잔여 결함 및 신규 회귀

### R3-01 · HIGH · 품질 재생성의 기존 SQL 재사용 불가

설계 §24-1:825–834, ProductionCostService.java:317–343, ProductionCostMapper.java:62–70·92–101, V9의 step unique key를 대조했다. 기존 `releasedGenerations`는 **SETTLED + NOT_EXECUTED + applied**인 이전 상위 step 세대만 센다. 설계는 이전 operation이 정산·해제되면 품질 재생성이 가능하다고 한다. 시작 이미지가 정상 과금·적용된 뒤 Vision이 불합격을 반환해 같은 대상의 세대 2를 요청하면 이전 receipt가 NOT_EXECUTED가 아니므로 수가 0이다. 미디어 하위 대상과 상위 step target이 다르면 기존 쿼리의 대상도 다르다. SCRIPT 작성/검수의 같은 단계 내 다중 하위 작업도 현재 step 기준 검증만으로 표현되지 않는다.

**수정 필요:** 상위 step 세대와 하위 효과 시도를 구분하고, 동일 논리 대상의 이전 실행 성공/실패·receipt 적용·불명 여부에 따른 새 시도 가능 상태를 계약화한다. 재생성 허용으로 기존 보호를 완화하지 않도록 승인·retry 상한·새 예약과 요청 전체 outstanding을 동일 트랜잭션에서 대조한다. 정상·실패 과금 후 재생성, 다른 하위 target, 응답 불명 후 공급자/해시/시도 변경을 모두 테스트한다. 비용 실행기와 재생성 구현을 차단한다.

### R3-02 · HIGH · UNKNOWN을 기록 부재나 증거 없는 최대액으로 종결

설계 §24-2:850–855가 §23-4:747–748 및 §28:1181–1187과 충돌한다. ID 미기록 또는 응답 유실 뒤 사용량 지연·조회 권한 부족·일별 집계만 존재할 수 있다. 시간 창에 행이 없다는 이유로 RELEASE하거나, 섞여 있는 다른 과금 행으로 CONFIRM하거나, 판단할 수 없다는 이유로 최대액 CONFIRM하면 원래 효과의 실행 불확실성이 남아 있는데 새 세대를 허용한다. ProductionCostService.java:1133–1152는 실행 판정에 발송 및 externalRef, 양식화된 근거를 요구한다. 예약 상한은 증빙된 실행의 보수적 금액으로 쓸 수 있다.

**수정 필요:** 확정 실행 또는 미실행에 귀속되는 근거를 요구한다. 완전성과 범위가 확인되지 않은 조회 부재는 UNKNOWN 상태·예약·재발송 차단을 유지한다. 운영상 불확실한 손실을 인식해야 한다면 정산과 재실행 허가를 구분하고 승인된 별도 계약으로 다룬다. 이 항목은 외부 증거 부족과 별개의 구현 차단 결함이다.

### R3-03 · HIGH · 롤백 전 일괄 플래그만으로 유료 발송 0을 보장하지 못함

설계 §25-4:970–987. 기존 reserve는 새 예약에서 `spending_blocked`를 보고, 이전 effect 재조회는 플래그 검사보다 먼저 반환한다. permit은 기존 receipt·증거·dispatched 처리를 먼저 하고 신규 허가 직전에 플래그를 검사하며, SQL도 lease 및 플래그를 대조한다(ProductionCostService.java:321–341·374–411, ProductionCostMapper.java:108–117). 새 pipeline ID는 구 앱의 Worker/스케줄러·일부 실제 미디어 경로에서 유용한 보조 차단이지만 공통 reserve가 모든 알 수 없는 pipeline을 일괄 차단하는 형태는 아니다.

**재현:** 구 앱 시작 전에 일부 행만 플래그 갱신해 중간 실패하거나, 대상 스캔 뒤 새 앱이 새 요청을 받거나, 새 앱이 플래그 직전에 이미 permit을 커밋하고 네트워크를 나중에 호출한다. 행 플래그는 기존 커밋된 허가를 회수하지 못한다.

**수정 필요:** 신규 admission·스케줄/Worker claim·발송을 먼저 닫고 기존 sender/lease를 중지·배수하거나 불명으로 격리한다. 차단 대상 집합과 결과를 DB에서 검증하고 일부 실패·새 요청 감지 시 구 앱 기동을 중단한다. 재배포 시 신규 호환 및 운영 승인 확인 후 롤백 때문에 올린 플래그만 해제하도록 이전 원인/상태를 보존한다. 구 빌드로 기존 lease·예약·이미 커밋된 허가·UNKNOWN·백그라운드 복구·부분 플래그·신규 admission 경쟁과 신규 발송 0을 확인한다. 조회·정산 복구는 유지한다. 운영 시험에 앞서 설계가 먼저 필요하다.

### R3-04 · HIGH · 타임라인 수식에 들어갈 절대 샷 경계가 미정

설계 §6의 `shots[]` 필드, §26-2:1017–1031, §26-3:1041·1048. 이번 개정은 이전 §26의 ‘segment 경계 우선, 없으면 균등 분할’ 규칙을 제거했고 새 절은 샷 경계 `bᵢ`를 입력으로만 받는다. 대본의 연속 segment 길이를 알고 있어도 14초 장면의 두 샷을 7+7로 할당하면 10+10초, 4+10으로 할당하면 5+10초가 된다. 화질뿐 아니라 예약액·샷별 승인 대상이 달라진다. 짧은 샷의 병합 뒤 어느 프롬프트와 전환을 남기는지, 전환 누적이 중앙 샷 전체를 덮을 때 처리도 필요하다.

**수정 필요:** 실측 segment를 명세 샷과 매핑하는 선택 순서·기본 경계·병합의 입력/전환 보존 규칙과 재명세 조건을 명확히 한다. 샷 계획 hash를 계산한 후에만 해당 예산·발송을 결정한다. 추정 경계에서 cue를 합치는 방식은 기존 자막 출력에 확장 가능하나 길이·가독성 한도 위반 시 조용히 텍스트를 잃지 않도록 보류하거나 사람 검토를 정의한다. 샷 계획 구현 차단이다.

### R3-05 · HIGH · 기존 비용 잠금과 새 정책/정정 잠금의 전체 순서 미정

설계 §24-1:830, §27-2:1106–1118, §23-4-1:772–792. 현재 reserve/permit의 순서는 `budget_control S → production_request X → step/item → 예산 정책·버킷·예약` 계열이다(ProductionCostService.java:297–301·374–377·1096, BudgetReservationService.java:156–188·409–416). §27의 request→policy만으로는 check/permit/채택·권리 변경의 모든 경로가 기존 순서를 공유하는지 확인할 수 없다. 전역 변경이 policy X를 잡고 대상 request를 일괄 무효화한다면 request X 뒤 policy S를 기다리는 허가와 순환한다. §23-4-1은 정정이 bucket/reservation 잠금 뒤 `spending_blocked`를 갱신하는 것으로 읽혀, request X 뒤 같은 bucket을 기다리는 예약과 순환할 수 있다. 이는 문서가 허용하는 경쟁 시나리오로 실제 제품에서 교착을 재현한 결과는 아니다.

**수정 필요:** control·request·policy generation·step/item·bucket/reservation·증거 기록 순서를 기존 진입점에 맞춰 명시한다. 전역 정책 갱신은 policy 잠금 아래 요청 잠금을 역으로 획득하지 않게 하고 현재 세대 비교로 stale 채택·발송을 차단한다. B 정정이 request를 바꿀 경우 기존 request→bucket 순서에 넣는다. 정책 갱신·reserve/permit·채택·정정의 동시 실행과 역순 실패를 실제 MariaDB fixture로 검증한다. 허가 후 구 세대는 비용·증거·receipt 적용을 마쳐 outstanding을 닫되 신규 포인터에 붙이지 않는다. 정책 fence 구현 차단이며, B 경로 자체는 OFF로 보류할 수 있다.

## 프레임 검산 및 복구 대조

- 24kHz, 시작 0, 전환·margin 0으로 산술을 독립 실행했다. 4.90/4.95/5.00/5.10/9.90/9.95/10.00/10.10초는 각각 147/149/150/153/297/299/300/303프레임이다. 버킷은 5/5/5/10/10/10/10/분할이다. 0.2초는 6프레임으로 병합 또는 장면 보류 대상이다. 홀수 9프레임 전환은 앞 +5·뒤 +4이며 전환 차감 후 합이 원래 합이다. 예제 절대 샘플 경계 0/3800/7850/17390에서 5+5+12=22프레임으로 끝점과 일치했다.
- 샷 하나라도 필요한 프레임보다 1프레임 부족하면 보류한다. 실제 출력 프레임 수는 공급자 보장으로 가정하지 않는다. 연출 정지는 U9 승인 전 OFF, U18 초기 fake margin은 0이며 실제 운영 안전 여유는 미확정이다. 연속 추정 경계의 cue 병합/오디오 무음 삽입 제한과 AAC priming 보정은 프레임 산술과 별도의 테스트 대상이다.
- §28은 V2-04_COMMON_CONTRACT:20–24와 일치한다. MediaCostMapper.java:46이 최초 proof에서 24시간을 설정하고 ProductionCostService.java:825–841은 소유 operation의 proof를 기록한다. **현 fal 어댑터는** 완료 결과를 읽고 CDN 바이트까지 내려받은 뒤 proof를 호출자에게 반환한다(FalQueueSupplier.java:199–245). §28을 신규 경로에서 만족하려면 완료 실행 근거 영속화와 파일 fetch를 분리해야 한다. 이는 합의된 계약을 구현할 작업이며 단순 어댑터 재사용으로 검증 완료할 수 없다. 일시 오류·확정 삭제·파일만 유실된 기존 receipt·미커밋 proof와 재시작에서 24시간을 재설정하지 않는 회귀를 포함한다.

## 요구사항, 승인 및 인수인계

- Script-First, Claude·YouTube Agent Skill, GPT 독립 검수, 대본 기반 장면 연출, 실제 Gemini TTS 길이, NOVA 등 공식 참조와 Nano Banana, Wan 2.6 Flash 무음, Vision·FFmpeg, AI Studio/Drive 전달, 사람의 YouTube 게시 방향을 유지한다. 기존 정지 이미지 중첩·립싱크·자동 업로드나 고정 길이 목표의 신규 도입을 확인하지 않았다. 편당 3,000원은 후보이며 가능한 길이는 미확정이다.
- **설계 승인 보류.** R3-01~05에서 안전한 공통 실행·롤백·샷 계획·승인 경합을 확정한 뒤 사용자 설계/착수 승인을 받는다. 이 계약에 의존하는 fake 본구현도 보류한다. 독립 fixture·산술 검증은 U3·U16 실증 없이 가능하다. fake 착수 전 §21의 U13 기준 제품/IFNOVA 순서, U15 일일 카운트·timezone, U17 동결 길이 정책, U6 검수 기준/수정 상한, U7 재생성 한도, U14 명세 결정 검사·위험 시 사람 보류를 고정한다.
- **유료/공개 게이트.** U5 모델·SKU·상한, U10·U20 참조 방식/상한, U11 동시성, U19 원격 보존, 개별 유료 시험 승인이 필요하다. U16a는 기존 요청별 청구 증거 우선, U16b는 증거+검증된 정정 계약 승인, U16c는 독립 최대 청구 근거 및 할인 예약 승인, U16d는 운영 가격 반영 승인이다. 공개 전 U3 자산 권리 및 정확한 manifest 사람 확인, 자동 운영 전 U8·U21 채널별 승인 및 초기 사람 검증을 유지한다.
- **Claude 인계.** 위 다섯 결함을 기준 절에 반영하고, 특히 품질 세대 SQL과 UNKNOWN 해제 규칙을 먼저 고친다. 롤백 runbook의 실패 시 기동 금지와 전역 잠금 순서를 계약에 넣고 샷 경계를 다시 정의한다. B의 외부 증거가 없으면 OFF 유지가 적절하다.

## 실행 기록

`git fetch --no-tags origin`, 원격 SHA 대조, 집중 diff와 전체 변경 경로·제품 diff 확인, 정적 소스/SQL/테스트 검토, 프레임 산술, 문서 diff 검사 및 Gitleaks를 수행했다. 제품/DB 테스트, 실제 롤백, 유료 호출, DB 조회·migration·원장 변경, Drive/NOVA 실제 연동은 미실행이다. 운영 DB 상태는 조회하지 않았다. 분리 worktree의 `review/v2-05b-codex-3`에서 이 보고서 한 파일만 작성했다. 다음 작업은 Claude 설계 수정 후 재검토다.
