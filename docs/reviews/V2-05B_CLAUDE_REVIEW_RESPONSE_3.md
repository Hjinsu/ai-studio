# V2-05B 3차 독립 리뷰 대응 보고서

2026-12-02 KST · 작성 Claude Code · 작업 V2-05B-DESIGN · **PROPOSED**

- 수정 기준: `62cb38893f06686b82385e365a30c2b35e956bfe`
- 대상 리뷰: [V2-05B_CODEX_REVIEW_3.md](https://github.com/Hjinsu/ai-studio/blob/3ffa97db89a6718ab2afbdc6ec0db6a34731488f/docs/reviews/V2-05B_CODEX_REVIEW_3.md)(`3ffa97d`, CHANGES REQUIRED, HIGH 5건)
- 제품 코드 근거: `254977c`(설계 브랜치의 backend는 이와 같다)
- 설계 본문: [V2-05B 설계](../v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md)

아래 "설계 반영"은 작성자의 자체 판단이다. 해결 여부는 Codex 4차 재검토가 판정한다. 줄 번호는 `254977c` 기준이다.

## 1. 요약

| ID | 기준 절 | 자체 판단 | 남은 조건 |
|---|---|---|---|
| R3-01 | §24-1 | 설계 반영 | V2-01 세대 계약 확장의 사용자 승인, U7 |
| R3-02 | §24-2 | 설계 반영 | 공급자별 미실행 보장(U5), 불명 손실 인식(U23) |
| R3-03 | §25-5 | 설계 반영 | 이전 앱 실제 빌드 회귀(미실행) |
| R3-04 | §26-0 | 설계 반영 | 장면당 샷 3개로 부족한 긴 장면은 재명세·사람 확인 |
| R3-05 | §27-4 | 설계 반영 | MariaDB 동시성 시험(미실행) |

**2차 대응판에서 폐기한 것**: 기존 세대 장치로 품질 재생성이 된다는 서술, UNKNOWN의 기록 부재 해제와 최대액 종결, 플래그만으로 롤백 발송 0 보장, 별도 `policy_generation` 행 잠금, reservation 뒤 요청을 갱신하는 정정 순서.

## 2. HIGH별 근거와 계약

### R3-01 품질 재생성

| 항목 | 내용 |
|---|---|
| Java | `ProductionCostService.reserve`(297~363), `executePlanning`(201~237), `ProductionExecutor.applyReceipt`(631~658), `EffectKey.forInput` |
| MyBatis SQL | `ProductionCostMapper.releasedGenerations`(94~101)·`outstanding`(64~70), `MediaWorkMapper.insert`, `ProductionRequestMapper.addStep` |
| DB 제약 | V9 `uk_ps_input`, `effect_key` UNIQUE, `ck_ps_attempts`, 증거 불변 trigger, V13 `uk_pmi_target`·`uk_pmi_operation`, V14 `trg_pmi_insert` |
| 승인 계약 | V2-01 "발송"·"재시도" 계약, ADR-093(PROPOSED) |
| 기존 한계 | `NOT_EXECUTED`만 세대로 인정한다. step 대상과 item 대상을 비교한다. 세대 2를 만드는 제품 경로가 없다. 정상 결과는 검수 전에 step을 끝낸다. Vision 호출은 예약할 수 없다 |
| 변경 계약 | 입력 세대와 시도 번호 분리, `production_effect_authorization`, 결정표 A~F |
| 코드 위치 | §24-1 "변경 예정 위치" |
| 상태 전이 | 탈락 판정 → 승인 → 예약 → 허가. 승인과 예약은 별도 트랜잭션 |
| 트랜잭션 | control S → 요청 X → 하위 행, 예약에서 재검사 |
| 정상·실패·동시·재시작 | §22 R3-01 행. 동시 승인은 요청 잠금과 UNIQUE 3종으로 하나 |

### R3-02 UNKNOWN

| 항목 | 내용 |
|---|---|
| Java | `ProductionCostService.normalize`(1135~1157), `reconcile`(452~508), `quarantine`(1078~1083), `attachKnownJob`(746~785), `recoverReal`(682~743), `FalQueueSupplier.submit`(113~118), `GeminiTtsSupplier`(123~131) |
| MyBatis SQL | `ProductionCostMapper.dispatch`·`unknown`·`settle`·`outstanding` |
| DB 제약 | V9 `ck_po_state`·`ck_po_dispatch`·`ck_po_outcome`·`ck_po_receipt` |
| 승인 계약 | V2-01 "정산·재생"(증거 부족은 UNKNOWN, 미실행 증거가 있을 때만 해제), V2-04 조사 경로 |
| 기존 한계 | 실행 여부를 정산과 따로 저장하지 않는다. 자유 텍스트 미실행 근거를 허용한다. 허가 직후 종료는 `DISPATCHED`에 머문다. 어댑터가 비 2xx를 내부 생성 ID로 실행 증거화한다 |
| 변경 계약 | `execution_basis`, 근거 없는 정산 금지, 정산과 독립인 발송 차단 조건 |
| 코드 위치 | `ProductionCostService`의 예약·허가·정산, `v2-media-3` 어댑터, 새 migration |
| 상태 전이 | §24-2 상태 전이표(비용과 발송 열 분리) |
| 트랜잭션 | basis와 `SETTLED`를 같은 트랜잭션에서 기록 |
| 정상·실패·동시·재시작 | §22 R3-02 행 |

### R3-03 롤백

| 항목 | 내용 |
|---|---|
| Java | `BudgetControlService.setSpending`, `ProductionRequestService.create`(112~183), `ProductionExecutor.claim`·`open`, `ProductionWorkerPool.start`·`stop`(73~85), `ProductionCostService.execute`·`executeReal`, `MediaCleanup.reapWorkspace` |
| MyBatis SQL | `ExecutionMapper.nextClaimable`·`claim`, `ProductionCostMapper.owns`·`dispatch`·`blockSpending` |
| DB 제약 | `spending_blocked`(V9), lease 열 CHECK, Flyway `validate-on-migrate` |
| 승인 계약 | V2-01 "이미 허가된 전송은 회수할 수 없으므로 정산 대상에 남긴다", V2-04 24시간 |
| 기존 한계 | 플래그는 커밋된 허가를 회수하지 못한다. 지출 차단은 접수를 막지 않는다. `stop()`은 종료를 확인하지 않는다. 차단 원인이 기록되지 않는다 |
| 변경 계약 | 10단계 절차, 기동 금지 조건, 안전 정지, 원인 보존 해제 |
| 코드 위치 | 접수 차단 설정, 운영 도구, `production_spending_hold`, 원인 기록(모두 신규) |
| 상태 전이 | §25-5 절차 표 |
| 트랜잭션 | 요청 차단은 control X 아래 한 트랜잭션 |
| 정상·실패·동시·재시작 | §22 R3-03 행. 이전 앱 빌드 회귀는 구현 승인 조건 |

### R3-04 샷 절대 경계

| 항목 | 내용 |
|---|---|
| Java | `ScriptAlignment.build`·`boundaryBasis`·`millis`, `RealMediaWork.measuredScenes`(371~396), `Shots.Plan.frames`(72~74)·`timeline`(340~358), `RealBundles`(126~135) |
| MyBatis SQL | 직접 관련 없음(asset·item 저장은 기존 mapper) |
| DB 제약 | `production_media_item.input_sha256`, asset SHA-256 CHECK |
| 승인 계약 | ADR-095(PROPOSED), 현행 명세 segment 전체 포함 검사 |
| 기존 한계 | 장면당 샷 1개, ms 내림과 샷별 반올림, `startBasis`가 120ms 쉼을 보장하지 않음 |
| 변경 계약 | 16단계 순서, 문장 경계 우선과 한 문장 균등 분할, 병합 보존, 해시 연결, 예약 뒤 변경 처리 |
| 코드 위치 | 새 정렬 스키마, 명세 검증, `Shots`의 새 프로필 계산, 샷 계획 저장 |
| 상태 전이 | 동결 전 유료 미디어 0, 변경 시 새 세대 |
| 트랜잭션 | 샷 계획 저장은 control S → 요청 X → 하위 행 |
| 정상·실패·동시·재시작 | §26-3 검증 사례, §22 R3-04 행 |

### R3-05 잠금

| 항목 | 내용 |
|---|---|
| Java | `BudgetControlLock`, `LockRetryingTransactions.execute`, `BudgetReservationService.doReserve`(149~)·`checkProductionDispatch`(410~)·`doApplyEvent`(490~), `ProductionExecutor.fenced`·`claim`·`open`, `ProductionSelectionService`, `BudgetPolicyService`, `ChannelService` |
| MyBatis SQL | `lockShared`·`lockExclusive`, `lockRequest`, `nextClaimable`, `MediaCostMapper.lock`, `lockSharedById`, `lockActivePolicies`, `lockBuckets`, `lockReservation` |
| DB 범위 | PK 1행 또는 id 순 여러 행. claim과 활성 정책 조회는 검색 범위 잠금. 외래 키 부모 공유 잠금 |
| 승인 계약 | ADR-055, ADR-070, ADR-043, V2-01 공통 잠금 순서 |
| 기존 한계 | 전역 정책·권리 세대가 없다. 공개 원장 정정이 제작 예약을 거부한다 |
| 변경 계약 | 기존 순서 유지, 전역 세대는 control X, 정정은 요청 먼저, 채택은 control S부터 |
| 코드 위치 | 정책·권리 변경 서비스, 채택 트랜잭션, 정정 내부 진입점(모두 신규) |
| 상태 전이 | 세대 비교 → stale 거부 → 지연 무효화 |
| 트랜잭션 | §27-4 경로 표 |
| 정상·실패·동시·재시작 | §22 R3-05 행 |

## 3. 실행한 독립 검증

제품 코드·DB·공급자와 연결되지 않은 일회성 Python 모델이다. 저장소에 추가하지 않았다. **모델은 설계의 축약이며 제품 동작이나 MariaDB 동작의 증명이 아니다.**

| 검증 | 방법 | 결과 | 음성 대조군 |
|---|---|---|---|
| 잠금 순서 | 21개 경로(기존 15, 신규 6)의 S/X·FIFO 대기 전체 교차. 쌍 231, 핵심 11개 경로의 3중 조합 165 | 교착 0 | 2차 정책 행 잠금, 요청을 마지막에 잡는 정정, control을 나중에 잡는 채택 → **모두 교착 검출** |
| 롤백 | 요청 2개와 실행 중인 새 앱의 모든 교차 | 이전 앱 기동 뒤 발송 0, 미차단 요청 0 | 플래그만·프로세스 미정지 → **기동 뒤 발송 검출**. 접수 중단 전 차단 → **미차단 요청 검출** |
| 재생성·UNKNOWN | 시도 3회까지 모든 전이 | 위반 0, 품질 재생성 가능 | 기존 SQL → 품질 재생성 **불가**. 단순 완화 → 판정 없는·통과 결과 재생성 검출. 2차 규칙 → **실행 불명 재발송 검출** |
| 프레임 산술 | §26-3 사례, 24·48kHz, 전환·추정 이동·시작 위치 | 설계 표와 일치 | 무작위 타임라인 20,000개에서 길이별 반올림 **모델**은 9,705개가 `F(T)`와 다름(최대 4프레임), 절대 경계는 0 |

**모델의 한계**:

- 잠금 모델은 갭·인덱스·외래 키 잠금과 실제 대기 정책을 재현하지 않는다.
- 롤백 모델에서 프로세스 정지는 확인 가능한 사건으로 가정했다. 실제 확인은 운영 절차의 책임이다.
- 길이별 반올림 모델은 현행 계산식을 옮긴 것이며 제품 렌더를 실행한 결과가 아니다.
- 작업 중 처음 만든 fixture의 롤백·잠금 검사는 정의상 항상 통과하는 구조여서 **폐기**하고 위 모델로 바꿨다.

**실행하지 않은 것**: 제품 단위·통합 테스트, CI, MariaDB 동시성 시험, 이전 앱 빌드 회귀, 실제 렌더, 유료 호출, migration, 운영 DB 조회.

## 4. 기존 해결 항목

| 항목 | 확인 |
|---|---|
| RV-06 | §28의 V2-04 계약(고정 24시간, 증거 금액, receipt 재사용, 재발송 금지) 유지. 마지막 절의 참조 문구만 §24-1 결정표로 구체화 |
| RV-08 | 해당 절과 행 변경 없음 |
| RV-11 | 해당 절과 행 변경 없음 |
| RV-01·07·09·10 | 조건부 보류와 실행 차단 유지. B·할인 예약 기본 비활성 |

## 5. 남은 사항

**설계상 미확정**

- V2-01 세대 계약 확장(ADR-093)은 승인 전이다.
- 공급자별 문서 보장 미실행 증거(U5)를 확인하기 전에는 UNKNOWN이 해제되기 어려워 요청이 오래 막힐 수 있다. 안전을 우선한 결과다.
- 사용자가 새 요청을 직접 만드는 것은 막지 않는다. 기존 불명 비용의 안내는 화면 설계에서 정한다.
- 정적 추적으로 모든 이전 앱 경로의 부재를 증명하지 못했다.
- 추정 경계 오차는 합계 프레임을 바꾸지 않지만 버킷과 비용을 바꿀 수 있다(U22).

**기존 제품에서 확인한 동작(이번 범위 밖, 미변경)**

- fal·Gemini 어댑터의 비 2xx·해석 불가 응답 최대액 정산
- `reconcile`의 자유 텍스트 미실행 근거 허용(제품 호출 경로는 찾지 못함)

처리 여부는 사용자 결정이 필요하다.

**외부 검증**: U5, U16a~d, U18, U19, U3. 운영 차단 조건은 설계 §21이다.
