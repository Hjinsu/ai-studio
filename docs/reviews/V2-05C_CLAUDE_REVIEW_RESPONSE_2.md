# V2-05C 2차 독립 리뷰 대응 보고서

2026-12-02 KST · 작성 Claude Code · 작업 V2-05C-FIX2 · **PROPOSED**

- 수정 기준: `45a73ff6e10d31ffae91bfc5511d6647b130788a`
- 대상: [V2-05C_CODEX_REVIEW_2.md](https://github.com/Hjinsu/ai-studio/blob/612f71606f1d0190f8e966d4cf0de38e74059941/docs/reviews/V2-05C_CODEX_REVIEW_2.md)(`612f716`, APPROVED WITH CONDITIONS)
- 범위: **C-RV-05 한 건**. RESOLVED 8건은 바꾸지 않았고 C-RV-03은 DEFERRED WITH GUARD를 유지한다. 해결 판정은 Codex가 한다.

## C-RV-05 누적 수정 횟수

| 항목 | 내용 |
|---|---|
| 지적 | `worker_task` 키에 revision·입력 세대가 있어 새 revision의 `quality_no`가 0에서 시작한다 |
| 수정 절 | [V2-05C](../v2/V2-05C_LOCAL_WORKER_AND_EDIT_DIRECTOR_DESIGN.md) §4-4와 이를 참조하는 §7-4·§7-6·§8-3·§13-2·§14의 행 |
| 변경 전 | `(요청, 단계, 역할·작업 키, 입력 세대)` UNIQUE |
| 변경 후 | `(요청, 논리 작업)` UNIQUE. revision·입력은 `worker_run`과 교환에만 둔다. 세 카운터 모두 revision으로 초기화되지 않는다 |
| 원자성 | 탈락 적용, +1, 다음 revision 생성을 요청 X 아래 한 트랜잭션 |
| 중복 방지 | 다음 revision의 원인 판정 ID UNIQUE, 행 버전 CAS |
| 상한 | 증가·새 revision 없이 `QUALITY_LIMIT_REACHED` 사용자 검토 |
| 초기화 | 사용자가 새 제작 요청을 시작할 때만 |
| 재사용 | 이미 제안한 `worker_task`·`worker_run`·교환, 요청 잠금. **새 표 없음** |
| migration | 미적용 제안 안의 키 변경. 별도 추가 없음 |
| 남은 확인 | 실제 MariaDB 동시성은 구현 시험 |

장애 재시도 카운터도 같은 행에 있으므로 새 revision으로 초기화되지 않는다. 따라서 장애 재시도 후보 1회는 **논리 작업별** 누적이다.

후보 횟수는 대본 2, 명세 2, EditPlan 2, 장애 1이며 승인 전 운영 적용은 0이다. 이전 문서의 EditPlan 후보 1회는 사용자 제시 후보 2회로 바꿨다.

## 최소 확인

메모리 SQLite로 다섯 사례를 확인했다. 제품·MariaDB 시험이 아니다.

| 사례 | 결과 |
|---|---|
| r1·r2 탈락 뒤 r3 탈락(상한 2) | 새 revision 없음, 카운터 2 |
| 같은 판정 재제출 | 카운터 한 번만 증가 |
| 삽입 실패 시 롤백 | 카운터 증가 없음 |
| 새 제작 요청 | 0에서 시작 |
| 대조군: revision별 키 | 상한을 넘어 계속 수정됨 |

## 실행 기록

실행: 위 확인, 문서 링크·절·표, diff, Gitleaks. 미실행: 제품 테스트·CI·MariaDB·Worker·CLI·유료 호출·migration. V2-05B와 공통 문서는 변경하지 않았다.
