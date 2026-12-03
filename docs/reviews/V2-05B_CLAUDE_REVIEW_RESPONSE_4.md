# V2-05B 4차 독립 리뷰 대응 보고서

2026-12-02 KST · 작성 Claude Code · 작업 V2-05B-FIX4 · **PROPOSED**

- 수정 기준: `21219830b72b48ac920e527d1fa103ef2e5e5711`
- 대상 리뷰: [V2-05B_CODEX_REVIEW_4.md](https://github.com/Hjinsu/ai-studio/blob/7d82c573aeb729b9e675b6046c3c3bf96e60d0b7/docs/reviews/V2-05B_CODEX_REVIEW_4.md)(`7d82c57`, CHANGES REQUIRED)
- 범위: R4-01, R4-02. R3-03~05(RESOLVED)와 다른 절의 계약은 바꾸지 않았다.
- "반영"은 문서 수정 완료이며 해결 판정은 Codex가 한다.

## R4-01 시도 승인 (§24-1)

| 지적 | 반영 |
|---|---|
| 예약 전 `INPUT_CHANGE`가 조건·의사코드와 모순 | 네 종류(`UNEXECUTED_RETRY`, `QUALITY_RETRY`, `RECOVERY_RETRY`, `INPUT_CHANGE`)의 이전 상태·`to`·입력·근거를 표로 분리. 입력 변경은 예약 전 / 예약 뒤 허가 전 / 허가 뒤로 구분. 의사코드 교체 |
| NULL 이전 operation은 UNIQUE로 막히지 않음 | `UNIQUE(대상, from_g, from_k)` 추가. 예약·허가는 **현재 시도**에만 가능 |
| 다른 판정 ID가 PASS·FAIL을 낸 경우 | 현재 채택 판정을 (결과 해시, revision, 정책 세대, 모델)로 하나로 정하고 예약·허가에서 재확인. `UNCERTAIN`은 탈락이 아님 |
| 상위 변경 하나를 여러 샷이 사용 | 근거 UNIQUE에 논리 대상을 포함 |
| 승인·item·operation 연결 | `authorization_id` UNIQUE로 1:1 |
| 한도·QC 예산 | 종류별, 논리 대상 전체로 세고 세대 변경으로 초기화하지 않음. 필수 QC 최대액을 남김 |

**추가로 찾은 오류**: 판정 대상 키에 입력 세대가 없어 다음 세대의 판정과 충돌했다. `g`와 `k`를 모두 넣었다.

새로 추가하는 표는 시도 승인 하나다. 별도 승인 시스템은 만들지 않는다.

## R4-02 실행 증거 (§24-2)

| 지적 | 반영 |
|---|---|
| 요청 ID·종료 상태를 실행으로 분류 | 요청 ID, 종료 상태, 실행 근거, 금액을 따로 저장. 검증된 결과·사용량 또는 공급자 문서가 보장하는 상태만 `PROVIDER_RESULT` |
| 취소·오류의 분류 | 문서 근거가 없으면 UNKNOWN, 예약 유지, 요청 전체 차단 |
| 허용 조합 강제 | basis·outcome·금액 조합표. 그 밖은 DB와 코드가 거부 |
| 허가에서 자기 예약 제외 | 미발송 자기 예약 한 건만 제외. 발송 뒤 basis가 없으면 자기 자신도 재허가 금지 |

U23, 실비 정정, 할인 예약은 비활성이다.

## 기존 계약

- 기존 파이프라인의 세대 SQL, T02, V2-04, V2-05B의 롤백·샷 경계·잠금·복구 계약은 변경하지 않았다.
- `v2-media-3`의 품질 재생성은 **V2-01 세대 계약의 확장**이므로 ADR-093 승인이 필요하다.

## LEGACY(별도 작업)

| ID | 처리 시점 |
|---|---|
| LEGACY-01 fal, LEGACY-02 Gemini TTS | 해당 공급자의 실제 유료 시험 전 |
| LEGACY-03 reconcile | 실제 복구 기능에 연결하기 전 |

TASKS의 `V2-05-LEGACY-COST-SAFETY`(미배정)에 기록했다. 이번에 제품 코드를 변경하지 않았다.

## 구현 때 확인할 것

MariaDB 제약·동시성, 이전 앱 빌드 회귀, 공급자별 종료 상태 문서(U5). 설계 모델을 추가로 만들지 않았다. 시험 목록은 설계 §22의 R4 행이다.

## 실행 기록

실행: 문서 링크·절 참조·표·ADR·diff·Gitleaks. 미실행: 제품 테스트·CI·MariaDB 시험·이전 앱 빌드 회귀·유료 호출·migration·운영 DB.
