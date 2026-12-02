# V2-05B-RV4 · 4차 독립 기술 리뷰

**CHANGES REQUIRED · CRITICAL 0 / HIGH 4 / MEDIUM 1 / LOW 0**
2026-12-02 KST · PROPOSED 유지 · 사용자 승인 별도

## 기준과 검증 범위

- 원격 `Hjinsu/ai-studio`의 `docs/v2-06-reference-image-pipeline`와 리뷰 worktree 시작점은 `21219830b72b48ac920e527d1fa103ef2e5e5711`이다. 집중 범위 `62cb38893f06686b82385e365a30c2b35e956bfe..21219830b72b48ac920e527d1fa103ef2e5e5711` 5개 문서 및 전체 `ab5019d..2121983`을 확인했다. 3차 리뷰 ref는 `3ffa97db89a6718ab2afbdc6ec0db6a34731488f`다. 전체 설계 범위의 backend/frontend/OpenAPI diff는 없다.
- 설계 본문, Claude 3차 대응 보고서, 이전 리뷰, DECISIONS/STATE/TASKS, T02_BUDGET_LEDGER, V2-01 세대·증거·잠금 및 V2-04_COMMON_CONTRACT를 대조했다. 제품 검증 기준은 `254977c`에서 이어진 소스와 SQL이다. 아래 ‘설계’는 `docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md`를 가리킨다. V2-05C는 V2-05B의 승인·비용 관문을 우회할 수 없으며 별도 리뷰 상태를 유지한다.

## R3-01~05 판정

| 항목 | 판정 | 근거 |
|---|---|---|
| R3-01 품질 세대 | **PARTIALLY RESOLVED** | §24-1은 기존 `releasedGenerations`의 SETTLED/NOT_EXECUTED/applied와 새 프로필 품질 시도를 구분했다. A~F의 분기 및 UNIQUE 3종은 유효한 방향이다. 다만 초기값·직전 없는 입력 변경, 현행 판정 선택 및 소비 조건이 불완전하다(R4-01). |
| R3-02 UNKNOWN | **PARTIALLY RESOLVED** | §24-2는 청구 부재·최대액·시간 창 일치로 불명을 해제하는 규칙을 폐기했고 U23도 OFF다. 실행 여부 fence는 회계와 별도다. 공급자 ID·종료 상태를 실제 실행과 동일시하는 기준은 남았다(R4-02). |
| R3-03 롤백 | **RESOLVED** | §25-5의 10단계는 admission·lease·전역 지출 차단, 기존 permit 조사, 실제 호스트별 종료, 불명 격리, 원자 hold, 재확인 뒤 구 앱 기동을 요구한다. 미완료면 정지하며 차단 사유를 보존한다. 구 앱 빌드 및 migration 호환 시험은 릴리스 조건이다. |
| R3-04 절대 샷 경계 | **RESOLVED** | §26-0에서 16단계, 문장별 매핑·한 문장 내 균등 분할, 병합과 전환 조건, 계획/비용 해시와 예약 후 변경 처리, 추정 경계 및 부족 시 HOLD를 정의했다. 실제 렌더 회귀는 구현 완료 조건이다. |
| R3-05 잠금 | **RESOLVED** | §27-4는 control→request→하위→channel→policy→bucket→reservation→기록 순서를 정의하며 전역 상태는 control X에서 request 없이 갱신한다. B의 요청 선행 잠금·내부 정정 진입점 및 외부 호출 제외가 명시됐다. InnoDB 실제 교착 회귀는 구현 완료 조건이다. |

## 추가 설계 발견

### R4-01 · HIGH · 시도 승인 규칙과 근거 소비의 정합성

설계 §24-1:864–936, ProductionCostMapper.java:92–101, V9 step UNIQUE 및 V13 item UNIQUE. 기존 A는 미실행 확정·예약 해제·receipt 적용 이후 세대만 인정한다. 신규 B(통과)는 품질 재생성 금지, C(탈락)는 별도 승인 기록·한도·새 예약, D(실행 실패/복구 불가)는 사용자 승인, E/F(불명/미정산)는 요청 전체 차단이 맞다. U7 미실행 재시도 미확정 시 0회도 명시됐다.

- `INPUT_CHANGE`는 이전 미예약일 때 previous ID를 NULL로 허용한다. 동시에 모든 공통 조건에 이전 SETTLED/applied/basis를 요구하고, 의사코드는 항상 이전 operation을 조회해 미디어 item을 `g,k+1`과 같은 입력으로 만든다. 예컨대 g1 계획이 승인됐으나 예약 전에 바뀌면, 규칙대로는 g2를 발급할 수도 없고 의사코드대로면 새 입력 세대 대신 이전 입력의 시도를 만든다. 예약 이후 변경의 허가 전 미실행 종결과도 구별이 필요하다.
- UNIQUE(next), UNIQUE(previous), UNIQUE(basis type/id)는 동일 다음 시도, 동일 비NULL 이전 operation, 동일 근거의 중복 INSERT를 각각 막는다. SQL NULL 복수 허용과 의미 검증은 별개다. 서로 다른 판정 ID가 같은 결과에 PASS/FAIL을 낸 경우 한 행만 들어간다는 사실은 올바른 판정이 선택됐음을 뜻하지 않는다. §27의 현재 포인터/정책 일치에 더해 해당 생성물의 **현재 채택된 판정**과 결과·revision·검수 정책의 귀속을 지정하고 예약·permit 시 재검사해야 한다. 한 상위 변경이 여러 샷에 적용될 때도 근거 ID를 대상별로 분리하거나 어떤 소비 범위인지 정의해야 한다.
- **수정 및 차단:** 기존 미실행 세대 SQL은 legacy에 유지한다. 신규 승인에 이전 미예약 INPUT_CHANGE, 미실행 재시도, 품질 재생성, 실패 복구 각각의 조건과 `to(g,k)`·새 input hash를 명시한다. 동일 요청 잠금 아래 current verdict와 이전 비용 증거를 고정하고 정확한 승인→item→operation을 유일하게 연결한다. 공통 QC 예산, 동시 승인·다른 판정·늦은 결과·동일 basis·NULL 이전 operation 등을 격리 MariaDB에서 검증한다. **공통 재생성 fake 본구현 차단, ADR-093 승인 보류.**

### R4-02 · HIGH · ‘종료 상태’와 ‘실행 근거’의 분류 기준

설계 §24-2:974–1015. 새 불명 fence는 송신 전후 crash, 허가 직후 종료, 응답 유실, ID 저장 실패, 과금 지연을 동일한 미확정 경계로 취급한다. 최대액은 실행 확인 뒤 금액만 모를 때 사용하며 미실행은 귀속 가능한 근거가 있어야 한다. 입력·시도·사용자 승인으로 우회하지 않고 영구 불명은 예약을 유지한다. U23 손실 인식이 향후 승인되어도 새 발송은 별도 fence로 막는 방향을 유지한다.

- 다만 `PROVIDER_RESULT` 표는 ‘응답의 요청·결과 ID, 또는 공급자 ID로 조회한 종료 상태’를 실행 근거로 분류한다. fal의 Queue `COMPLETED`에는 실패·취소도 포함되며, 대기열 제거와 실행 중 취소 시그널은 다르다. 요청 ID가 있는 취소/기한 종료를 일괄 실행으로 판정하면 현재 legacy의 문제를 신규 모델에서도 재현할 수 있다. [fal Queue 제출](https://fal.ai/docs/api-reference/inference-api/queue/submit-path) · [fal Queue 취소](https://fal.ai/docs/api-reference/inference-api/queue/cancel)
- **수정 및 차단:** 요청 ID/접수, 최종 상태, 실행·미실행 증거, 금액을 별도 필드로 본다. 검증된 결과/사용량 또는 공급자별 문서로 실행을 입증하는 상태만 `PROVIDER_RESULT`를 허용한다. 취소·오류의 실행/미실행 분류를 확인할 수 없으면 UNKNOWN으로 남긴다. `basis`·근거 hash·outcome·금액의 허용 조합을 강제한다. `outstanding`을 허가에서 사용할 때 기존처럼 **자기 예약 1건만** 제외하고, 발송 후 basis 없는 효과는 자기 재허가도 금지한다. **신규 공통 분류 계약과 유료 활성화 전 필수.**

## LEGACY · 기존 제품 비용 안전성 별도 판정

### LEGACY-01 · HIGH · fal 제출 오류의 내부 ID와 최대액 정산

`FalQueueSupplier.submit`:100–130은 transport `Indeterminate`를 UNKNOWN으로 반환하지만 HTTP 비 2xx는 `fal-op-<op>`와 `rejected-<op>`로 실행 proof를 만들어 최대액의 Completed로 반환한다. 이 값은 실제 제출 성공에서 검증하는 `request_id/status_url`과 다른 내부 식별자다. `MediaSuppliers.java:69–70`에서 Fal은 IMAGE/I2V에 선택되고 `ProductionCostService.executeReal`:630–662 → `completeReal`:789–805에서 빈 payload를 실패 정산한다. 실 발송 플래그는 기본 false다. 실모드·승인 SKU·자격·예산과 permit이 충족되면 도달 가능한 제품 분기이며 현재 운영 설정은 조회하지 않았다.

공식 fal FAQ는 서버 오류 500+ 비과금, 일부 422는 runner가 일한 경우 과금 가능이라고 한다. 이 사실은 모든 422의 과금이나 모든 5xx의 미실행을 입증하지 않는다. 인증/입력/한도/시간 초과 응답은 해당 SKU·Queue 계약의 근거가 있을 때만 분류해야 한다. HTTP 응답 자체와 timeout/응답 유실은 구별한다. 정상 accepted 응답의 잘못된 ID/URL/JSON도 신규 제출 근거가 될 수 없다. [fal 과금 FAQ](https://fal.ai/docs/documentation/model-apis/faq) · [Queue 제출](https://fal.ai/docs/api-reference/inference-api/queue/submit-path)

실행 증거가 부족한데 요청 및 DAY/MONTH에 최대액 비용이 확정될 수 있다. 이후 `EffectStages`:96–104는 receipt를 적용하고 비채택을 BLOCKED로 처리한다. 동일 효과 자동 재발송은 확인되지 않았고, 기존 `releasedGenerations`는 EXECUTED_FAILED가 후속 미실행 세대를 열지 못하도록 한다. 다만 false settlement로 request outstanding이 해소될 수 있어 새 복구/운영 경로에는 위험하다. **실제 재현과 기존 데이터 오기록 여부는 미검증. 실제 fal 시험 및 자동 제작 전 별도 수정 필수. 독립 fixture와 이 공급자를 연결하지 않는 fake는 가능.**

### LEGACY-02 · HIGH · Gemini TTS HTTP·파싱 오류를 실행 실패로 확정

`GeminiTtsSupplier.java:82–94·117–152`는 연결 불명을 UNKNOWN으로 반환하지만 비 2xx 또는 파싱 예외에는 `gemini-op-<op>`와 예약 최대액을 기록한다. 구조화 완료/불완전 응답의 유효 usage 또는 결과가 있는 경우와, 비 2xx/손상/비정상 JSON으로 증거를 판단할 수 없는 경우를 구분하지 않는다. 텍스트가 유효 JSON이지만 예상 상호작용 스키마가 아닌 경우도 `status/audio` 검사에서 실패 정산으로 이어질 수 있다. 이 어댑터는 NARRATION과 Interactions API에서 선택되며 `store:false`라 복구 가능 조회 능력은 별도 문제다. 실모드·Gemini 승인 SKU 및 해당 위험 승인/갱신과 실제 permit 조건이 충족될 때 도달한다. [Gemini Interactions](https://ai.google.dev/gemini-api/docs/interactions) · [Gemini 문제 해결](https://ai.google.dev/gemini-api/docs/troubleshooting)

오류 응답이 권위 있는 미실행 또는 실행·비용을 보장하는지를 endpoint별로 확인한다. 일반 토큰 과금 설명을 모든 TTS 오류의 미실행 증거로 전용할 수 없다. 최대액 위험 승인은 실행 증거를 면제하지 않는다. 정산 후 기존 단계는 BLOCKED이며 동일 operation 자동 재호출은 확인되지 않았다. false settlement/잔여 예산 및 향후 재생성 정책 위험은 LEGACY-01과 같다. **실재하는 코드 결함, 실제 호출/정산 재현 및 기존 데이터 영향 미확인. 실제 TTS 시험 및 자동 제작 전 별도 수정 필수. 관련 없는 fake를 차단하지 않는다.**

### LEGACY-03 · MEDIUM · 외부 진입점 미확인인 reconcile 미실행 계약

`ProductionCostPort.reconcile`를 구현한 Spring Bean `ProductionCostService`:448–508·1133–1157은 이미 발송된 operation에서 금액 0·자유 텍스트로 NOT_EXECUTED를 받아들일 수 있다. 기존 미디어 proof가 있으면 일부 차단하고 상충 증거에는 요청 차단을 설정한다. 그 외 이 포트 호출에는 actor 인자가 없다. `finish`:1065–1075는 원장에 시스템 actor로 예약 해제와 receipt를 반영할 수 있다. 기존 테스트 `ProductionCostIT`:187–196 및 `PlanningExecutionIT`:3079–3080은 내부 호출을 보이지만 이번에 실행하지 않았다.

제품 Controller·관리 API·CLI·설정·포트 참조와 메서드명을 확인했다. 내부 fake 응답 overload와 테스트가 확인됐고, 실제 사용자 입력을 public reconcile로 전달하는 경로는 확인하지 못했다. `attachKnownJob`은 별도의 관리자 검증·근거 해시·감사 경로로, 자유 텍스트 미실행 API를 의미하지 않는다. Bean 주입 가능성은 현재 운영 도달을 증명하지 않는다. 공개되거나 내부 실 경로에 연결되면 허위 해제→NOT_EXECUTED 적용→후속 세대 승인 위험이 있으며 세대 생성 자체가 현행 제품에서 자동 수행된다고 확인되지 않았다. **잠재적 위험 코드, 실제 악용·제품 접근 경로·기존 데이터 영향·재현 미확인.** 실 조정/복구 경로를 연결하기 전에 actor·권위 있는 증거로 제한하고 공개 경로 부재를 회귀로 확인한다. 독립 fake나 이 포트를 노출하지 않는 별도 유료 시험에 단독 차단을 부과하지 않는다. 제품 안전성 수정에 함께 배정하는 것을 권고한다.

## 독립 fixture와 계약 검산

- 작성자의 철회 수치와 임시 파일을 사용하지 않았다. 자체 JavaScript 축약 검증 **35개 단언**을 실행했다. 프레임/버킷, 합계, 전환·부족, 요청 fence, 실패한 롤백 조건, 잠금 순서 역방향 2노드 순환, UNIQUE 및 A~F 허용/거부를 검사했다. 동일 이전 ID·다음 시도·basis의 중복 각각을 거부하는 대조와 NULL 이전 ID 두 개가 별도 next/basis라 허용되는 대조가 있다. 미실행 한도 0, PASS, 사용자 승인 없는 복구 실패, UNKNOWN, 미정산은 거부한다. 자기 정상 예약은 허가에서 제외하며 타 효과가 정산됐어도 발송 basis가 없으면 차단되는 대조를 확인했다.
- 48kHz, 시작 오프셋 0, 전환 없음, margin 0에서 4.95/5.00/5.10/9.95/10.00/10.10초는 149/150/153/299/300/303프레임, 5/5/10/10/10/보류·재명세다. 14초의 4+10과 7+7은 모두 420프레임이며 청구 요청은 각각 15초와 20초다. 같은 14초에서도 경계 추정이 4초에서 3.96초로 당겨지면 뒤 샷이 10.04초로 약 301프레임이 되어 10초 버킷을 넘는다. 절대 경계의 차 합은 마지막 F(T)와 같다. 0.2+2.8초는 90프레임으로 필요 요소를 보존하는 경우 병합된다. 9프레임 전환은 앞 +5, 뒤 +4다. 실제 149/필요 150은 보류이며 정지/슬로모션/패딩으로 채우지 않는다.
- 저장 `PAUSE`의 구간은 음성 검출 결과이며 정확한 문장 발화 경계나 삽입 무음 길이의 보장이 아니다. §26은 PCM 샘플·실측 쉼 범위와 추정을 별도로 동결한다. 추정 경계엔 무음 삽입을 금지한다. 동결 후 변경은 새 shotPlan/costPlan, 미발송 예약 해제 또는 기존 결과/영수증 보존 후 재승인이다. 화면·음성 품질이나 실제 FFmpeg A/V 오차 검증은 미실행이다.
- 롤백 축약 모델은 일부 hold 실패·미종료 호스트·신규 접수/lease·전역 지출 차단 실패·재확인 실패 각각에서 구 앱 기동을 거부했다. 실제 구현은 시작 전 실패 상태를 영속화하고 호스트/서비스 자동 재시작을 방지해야 한다. 구 앱의 request/lease 필터는 보조 경계이며 새 migration을 적용한 실제 구 앱 시작, 기존 허가의 전송 0, 24시간 연장 없음과 다른 원인의 hold 보존은 승인 전 실제 구 빌드 회귀로 남긴다.
- 잠금 검토는 ADR-055·070, `ProductionCostService.reserve/permit/reconcile`, `BudgetReservationService.doReserve/checkProductionDispatch/doApplyEvent`, `ExecutionMapper`, `LockRetryingTransactions`를 대조했다. 기존 일부 request-only 경로는 이후 control을 요구하지 않는다. 전역 정책/권리 변경은 control X 뒤 요청을 잡지 않고, B 정정은 request 뒤 bucket/reservation을 잡는다. 기존 공개 원장 API는 제작 예약을 거부한다. 외부 POST는 허가 커밋 이후이고 deadlock 재시도 범위는 READ COMMITTED DB 트랜잭션이다. 순환 대조는 고정된 간단 모델이다. 실제 InnoDB 인덱스·범위/갭·외래 키·정책/채택/정정 동시성과 트랜잭션 경계는 구현 MariaDB 회귀 필요.
- V2-04 최초 고정 24시간·확정 증거 금액·receipt 재사용(RV-06), 별도 전달/matching manifest(RV-08), 지침 출처·NOTICE(RV-11)는 후퇴 없음. RV-01은 B/C 비활성·U16a~d 별도 승인, RV-07은 U8/U14와 불확실 보류, RV-09는 실제 해시·ACL·권리, RV-10은 최종 사람 확인 및 채널 전환 승인을 유지한다. 구독 모드/편집의 V2-05C는 이 게이트들을 변경하지 않는다.

## 승인 범위와 인계

| 범위 | 판정 |
|---|---|
| V2-05B 설계·ADR-093 | **보류.** R4-01/02 해결 후 신규 프로필 only 세대 확장의 사용자 승인 필요. 기존 승인 계약 및 어댑터 변경을 묵시 승인하지 않는다. |
| 독립 fixture·산술 | 가능. 실제 요율·권리 증거가 선행하지 않는다. |
| 핵심 fake 구현·제품 통합 fake | 결함에 의존하는 승인·증거 계약을 확정하고 배정 받은 뒤 진행한다. 테스트는 UNKNOWN/미실행/정산 증거, MariaDB UNIQUE/잠금, 이전 앱 rollback을 포함한다. 유료 LEGACY의 외부 시험을 fake 내부 개발의 전면 선행 조건으로 두지 않는다. |
| 기존 제품 안전성 수정 | 별도 배정 권고. LEGACY-01/02의 실행/미실행/불명 분류를 우선하고 LEGACY-03 포트 제한/접근 회귀를 함께 검토한다. 기존 영수증·원장 데이터의 확인과 변경은 별도 승인. |
| 실제 유료 Provider 시험·자동 영상 제작 | 관련 LEGACY-01/02 해결, R4 승인·테스트, SKU 최대액과 요청별 증거·운영 승인 선행. LEGACY-03을 실 복구 경로에서 쓸 경우 선행 수정. U16a는 실제 추가 호출 전에 승인된 기존 청구 조회를 우선한다. |
| 공개 게시·자동 운영 | 자산 권리·정확한 manifest 사람 확인·사용자 직접 게시가 필요하다. 자동 운영은 초기 검증과 U8·U21 채널 승인 추가. 유료 시험 승인을 공개나 반복 실행에 전용하지 않는다. |

사용자 결정은 ADR-093 확장과 U7(미실행 재시도 기본 0, 품질 상한 별도), LEGACY 수정 배정, U23(비활성 유지 권고), U16a~d 및 실제 유료/채널 운영 승인이다. 기존 §21의 사용자 결정(U6·U13·U14·U15·U17 등)은 관련 fake 착수 시 확정한다.

## 실행 및 범위 제한

Git fetch, 원격 SHA 확인, 문서·Java·MyBatis·SQL·기존 테스트 정적 검사, 공식 fal/Gemini 공개 문서 조회, 독립 fixture 35개 단언, diff 검사 및 Gitleaks를 수행했다. MariaDB/제품 테스트·CI, 실제 구 앱 롤백, 유료 Provider 호출, 운영 DB 조회/변경·migration·원장 변경 및 실제 Worker는 미실행이다. 별도 `review/v2-05b-codex-4` worktree에서 이 보고서 한 파일만 변경했다. 승인과 설계 원문을 유지하며 다음 작업은 R4 설계 수정 및 별도 제품 안전성 배정이다.
