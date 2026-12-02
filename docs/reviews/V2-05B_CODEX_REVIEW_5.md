# V2-05B-RV5 · 핵심 비용 계약 재검토

**APPROVED WITH CONDITIONS · PROPOSED 유지 · 사용자 승인 별도**

원격 설계 HEAD `c7a37afb3ccddbcc447cb677a5afab4f5b6165d0`, 이전 설계 `21219830b72b48ac920e527d1fa103ef2e5e5711`, 4차 리뷰 `7d82c573aeb729b9e675b6046c3c3bf96e60d0b7`를 확인했다. 집중 diff는 5개 문서이며 제품 코드·OpenAPI 변경은 없다. 설계 §22·§24, ADR-093, Claude 대응 보고서, V2-01_IMPLEMENTATION_PLAN, V2-04_COMMON_CONTRACT, T02 비용 계약과 기존 ProductionCostMapper/ProductionCostService를 대조했다.

## 1. R4-01 품질 재생성 — RESOLVED

- §24-1은 미실행 재시도, 현재 판정의 품질 탈락, 사용자 승인된 실행 실패 복구, 입력 변경을 근거별로 분리했다. 예약 전 변경은 이전 operation이 NULL이어도 새 g와 새 해시를 만들 수 있고, 예약 후 미발송은 기존 미실행 종결·해제·적용을 먼저 거친다. 허가 후 미정산이나 UNKNOWN은 입력을 바꿔도 차단된다.
- from UNIQUE가 NULL 이전 operation도 포함해 한 시도의 후속을 하나로 제한한다. to·previous·basis의 UNIQUE 및 승인→item→operation 연결은 별도로 중복을 막는다. 상위 변경 한 건은 논리 대상별로 사용할 수 있다. 요청 잠금에서 현재 시도와 채택된 판정을 확인하며 낡은 판정·정책·권리·revision과 UNCERTAIN으로 품질 재생성을 승인하지 않는다.
- 종류별 한도를 요청의 동일 논리 대상 전체로 세어 g 변경으로 초기화하지 않는다. 미승인 운영 재시도는 0이고 fake에서는 U7 후보값을 fixture로 사용할 수 있다. 새 유료 시도는 새 예약이 필요하다. §24-3의 필수 QC 비용은 요청 잠금 아래 요청 한도에서 보호하며 SYSTEM DAY/MONTH 부족은 보류한다.
- 기존 ProductionCostMapper.releasedGenerations는 SETTLED·NOT_EXECUTED·applied만 센다. ProductionCostService.reserve의 기존 분기는 유지하고 새 프로필에서만 승인된 품질 시도를 추가하는 설계가 적합하다.

## 2. R4-02 실행 증거 — RESOLVED

- §24-2는 접수 ID, 종료 상태, 증거와 금액을 분리한다. 내부 ID나 Queue 종료 상태 자체로 실행 또는 미실행을 확정할 수 없다. 증거 없는 취소·오류·기한 종료는 UNKNOWN과 예약을 유지한다. 실행이 입증되고 금액만 없을 때에만 예약 최대액을 적용한다. basis·근거 해시·outcome·금액을 코드와 DB에서 검증하고 U23은 비활성으로 둔다.
- 요청 전체에서 정산 여부와 별도로 발송됐으나 basis가 없는 효과를 검사한다. 허가는 자기 미발송 예약 한 건만 outstanding에서 제외한다. 기존 ProductionCostService.permit의 dispatched 조기 분기와 ProductionCostMapper.dispatch의 조건부 갱신을 유지해, 이미 발송된 효과는 증거 유무와 무관하게 다시 허가되지 않는다. receipt 재생과 조회·정산은 새 발송 허가와 구분한다.

## 3. ADR-093 승인 가능 여부

**사용자 승인 권고.** `v2-media-3`에 한해 기존 V2-01 미실행 세대 계약을 확장하는 범위다. 이번 리뷰로 ADR 승인 상태를 변경하지 않았다.

## 4. 실제 구현 차단 사항

두 결함에 대해 추가 설계 수정을 착수 선행으로 요구할 사항은 확인되지 않았다. 핵심 fake 제품 구현은 별도 사용자 승인과 작업 배정 후 착수한다. TASKS의 `V2-05-LEGACY-COST-SAFETY`는 별도 작업으로 유지한다. LEGACY-01·02는 해당 공급자의 실제 유료 시험 전, LEGACY-03은 실제 복구 경로 연결 전에 해결한다. 이 항목들은 독립 fake를 차단하지 않는다.

## 5. 구현 단계 검증

- MariaDB fixture로 동일 from 동시 승인(이전 NULL 포함), 다른 basis의 중복 승인, 상위 변경의 다중 대상, 기존 예약 replay, 낡은 판정과 허가의 경합, 변경된 g의 누적 한도와 필수 QC 비용을 검증한다. 이미 발급된 시도 승인을 재조회/예약/허가할 때 같은 승인 횟수와 예약액을 중복 계상하지 않는다. item 없는 호출은 설계의 직접 authorization→operation 연결을 적용한다.
- 오류·취소·잘못된 2xx·내부 ID·증거 없는 최대액 요청을 UNKNOWN으로 두고, 자신의 정상 예약 허가는 허용하되 발송 재허가 및 요청의 다른 새 발송은 거부하는 양쪽 사례를 검증한다. basis·outcome·금액 불일치 거부, 실행 확인 후 보수 정산, receipt 재생과 레거시 회귀도 포함한다.
- 검토는 정적 diff·소스·SQL과 기존 계약 대조다. diff 검사 및 Gitleaks를 수행했다. 제품·MariaDB 시험, migration, 운영 DB, 유료 호출은 실행하지 않았다. 실제 공급자별 상태 근거는 유료 연결 전 확인한다.

## 6. 지금 착수 가능한 범위

독립 fake fixture 및 별도 배정 후 `v2-media-3`의 승인·예약·허가·증거 분류와 UNKNOWN 격리 구현을 진행할 수 있다. 첫 통합 검증은 가짜 공급자로 한 요청의 정상·품질 탈락·불명 및 재시작을 확인하는 범위다. 실제 유료 경로는 비활성 상태로 유지한다.

## 7. 최종 판정

**APPROVED WITH CONDITIONS.** R4-01과 R4-02는 설계 수준에서 해결됐다. 다음 단계는 사용자 승인·배정과 핵심 fake 구현 및 시험이다. V2-05B는 PROPOSED 상태로 유지한다.
