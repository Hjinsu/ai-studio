# V2-05C-IMPL6-RV4 최종 독립 재검증

2026-12-04 KST · Codex · `review/v2-05c-impl6-codex-rv4`

## 판정

**RV3-01의 잘못된 자동 정산·결과 채택은 해결됐다. PR #10 병합 승인과 IMPL7 착수는 보류한다.** FIX3가 잘못된 저장 증거를 UNKNOWN으로 격리하는 방향은 타당하다. 격리된 v2-media-3 시도를 검증된 증거로 종결할 관리자 실행 경로가 확인되지 않아 필수 결함 RV4-01을 남긴다.

| 항목 | 고정 SHA |
| --- | --- |
| PR #10 및 원격 `integ/v2-05c-legacy-billing` HEAD | `10e6b8d8b36505c34fd9aa8f44f88ca001d7b51a` |
| 제품 수정 범위 | `a78098336be8d7758f4bbe70a383043d480143b9..bbebaebbb61af41c33432f9aa369d756c4d66f26` |
| 이전 독립 리뷰 | `835e59c23c3747ab4443d14032ca40d1f741036a` |

`bbebaeb..10e6b8d`에서 바뀐 파일은 `STATE.md`와 `TASKS.md`다. 검증용 worktree는 PR HEAD에서 분기했다.

## RV3-01 및 UNKNOWN 처리

- 일반 복구는 `AttemptMediaWork.java:340–411`에서 저장 증거의 존재에 따라 분기한다. 저장 증거가 있으면 `NanoBananaSceneImages.java:151–183`에서 작업 ID, 발송 route binding 및 증거 본문의 요청 ID를 확인하고 로컬 복구와 기한 처리를 진행한다. 증거가 없는 경우에는 발송 route를 확인하고 Billing Events에서 청구 증거를 확보한다.
- `EffectAttemptService.java:508–541,659–700`에서 로컬 파일 채택 전에 JSON 무결성, 시도 소속과 발송 여부, operation 요청 해시와 job ID를 검사한다. 정산 증거 확정 트랜잭션에서도 같은 공통 검사를 거친다. 승인된 Nano 복구 흐름은 route 검사까지 통과한 뒤 이 서비스에 진입한다.
- 요청 해시·job ID·route binding 불일치를 각각 주입한 기한 만료 시험에서 USD 정산 0건, FINAL 자산 0건, 다운로드 추가 0회, POST 총 1회다. 잘못된 요청 해시를 가진 로컬 staged 파일의 채택과 정산도 각각 0건이다. 기한 만료 시험은 증거와 최초 기한이 그대로 남는지 검사한다. 소속 검사 실패 분기는 Billing Events 호출 전에 `unowned()`로 반환한다. 실패 사례의 Billing Events 호출 수는 이 통합 테스트에서 별도 assertion으로 계수하지 않아 코드 흐름으로 확인했다.
- 정상 증거는 기존과 같이 청구 조회를 반복하지 않고 복구한다. 정상 파일의 복구와 복구 불가·기한 경과의 실패 정산, 최초 고정 기한 유지, 중복 정산 및 재발송 방지는 기존 표적 회귀를 포함해 확인했다. 관리자 복구 결함이 있는 동안에도 자동 격리는 유지되어야 한다.

## RV4-01 · HIGH · 격리된 Nano operation의 관리자 종결 경로 부재

**발생 조건 및 영향.** ADR-097의 불명 조사 상태에서, 이미 저장한 증거의 요청 해시·job ID·binding이 현재 시도와 다르면 FIX3는 operation을 UNKNOWN으로 두고 증거를 보존한다. 이후 결제 여부를 확인할 수 있는 독립 증거를 관리자가 확보하더라도 현재 v2-media-3 경로로는 해당 operation을 확정할 수 없다. 미확정 예약과 후속 제작 진행 차단이 남을 수 있다.

**재현 및 근거.** `NanoBananaRecoveryIT.aProofThatIsNotThisEffectsOwnIsNeverSettledAtItsDeadline`로 격리 진입과 두 차례 재개 후 UNKNOWN을 확인한다. 관리자 종결 가능성은 아래 실행 경로와 가드를 소스에서 대조했다.

- `AttemptMediaWork.java:156–174,372–385`의 재개는 같은 저장 증거를 다시 검사한다. `V13__create_production_media.sql:102–105`는 최초 증거와 기한을 고정한다.
- `ProductionCostService.java:453–469,570–574`의 `reconcile`은 v2-media-3를 거부한다. `758–795`의 관리자 `attachKnownJob`은 구형 REAL 미디어 프로필에만 적용되고, job 연결 계약만 제공한다.
- `BudgetReservationService.java:374–377,507`의 일반 관리자 예약 해소는 제작 소유 예약에 대한 직접 변경을 막는다. 이 가드는 올바르게 유지되어야 한다. v2-media-3 UNKNOWN에 새 검증 증거를 제출해 확정하거나 예약을 해소할 별도 관리자 진입점을 찾지 못했다.

**해결 조건.** 기존 운영 권한으로 실행할 수 있는 검증·종결 경로를 제시하고, 이 UNKNOWN 사례에 대한 성공 및 중복 요청 회귀를 확인해야 한다. 기존 경로가 없다면 별도 승인 범위에서 보존된 증거와 새 관리자 증거를 감사할 수 있는 해소 방법을 정한다. 잘못된 증거를 자동으로 바꾸거나 비용 가드를 우회하는 방식은 허용하지 않는다.

## DB 연결 및 CI

- `backend/src/test/resources/spring.properties`의 `spring.test.context.cache.maxSize=8`은 테스트 클래스패스에서만 적용된다. DB별 테스트 컨텍스트를 캐시에 과다 보존하던 문제를 LRU 퇴거 시 컨텍스트와 Hikari 풀을 닫는 방식으로 해소한다. 실제 생성한 bootJar에는 이 파일이 없다. 변경 범위에서 테스트 생략·assertion 완화·권한 SQL·운영 설정·CI 워크플로 변경을 확인하지 못했다. 기존 `ProductionGrantsIT`의 허용 및 권한 거부 검사는 그대로 실행했다.
- 구현자가 동일 `max_connections=300`에서 기록한 수정 전/후 최대 연결 301/90, 수정 후 거부 0건, 전체 통합 406건 중 실패 0·skip 1은 `STATE.md`의 측정 결과다. RV4에서는 전체 부하 측정을 반복하지 않았다. 수정 전 CI 로그는 `ProductionGrantsIT` 2건 실패를 확인해 주며, SQL 최하위 원인은 구현자의 격리 재현 기록에 근거한다.
- 제품 수정 커밋은 7/7 성공했다. Linux job 로그에서 `:backend:integrationTest`가 캐시 재사용 없이 실행됐고 `BUILD SUCCESSFUL in 2m 56s`를 확인했다. [CI run 47149932763](https://github.com/Hjinsu/ai-studio/actions/runs/47149932763) · [Linux job](https://github.com/Hjinsu/ai-studio/actions/runs/47149932763/job/144408257428)
- 최신 PR HEAD도 7/7 성공했다. Linux job 로그에서 같은 Testcontainers MariaDB 통합 명령이 실제 실행됐고 `BUILD SUCCESSFUL in 2m 56s`를 확인했다. 7개 job은 Linux·Windows 백엔드, Linux·Windows 프런트엔드, Windows Edge E2E, OpenAPI, gitleaks다. [PR #10](https://github.com/Hjinsu/ai-studio/pull/10) · [CI run 47257399416](https://github.com/Hjinsu/ai-studio/actions/runs/47257399416) · [Linux job](https://github.com/Hjinsu/ai-studio/actions/runs/47257399416/job/144788056532)

## 독립 실행 및 인수인계

Temurin 21과 루프백 임시 MariaDB 11.8(56548, 연결 한도 300), HTTP fixture로 표적 40건을 실행했다. 실패·skip은 0건이다. 표적 실행 최대 연결 31, 연결 한도 초과 거부 0건을 확인했다. 임시 DB에 기존 Flyway migration을 적용했고 실행 후 DB 서버를 종료했다.

| 명령 또는 범위 | 결과 |
| --- | --- |
| `gradlew.bat :backend:test --tests '*NanoBananaSceneImagesTest'` | 15/15 |
| `gradlew.bat :backend:integrationTest --tests '*NanoBananaRecoveryIT' --tests '*ProductionGrantsIT' --tests '*ProductionCostIT'` | 25/25. 각각 14/14, 2/2, 9/9 |
| `git diff --check`, 제품 범위 및 보고서 gitleaks | 통과 |

제품 코드, 공통 상태 파일과 migration 변경 없이 이 보고서만 커밋한다. 운영 DB·실제 유료 API·실제 구독 Worker·REAL 활성화·PR 병합은 수행하지 않았다. 다음 작업은 RV4-01의 관리자 해소 경로 확인 또는 별도 수정 배정과 재검증이다. IMPL7 착수는 IMPL6 승인과 별도 사용자 승인 후 진행한다.
