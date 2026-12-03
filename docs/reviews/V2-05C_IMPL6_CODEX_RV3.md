# V2-05C-IMPL6-RV3 최종 잔여 결함 재검증

2026-12-04 KST · Codex · `review/v2-05c-impl6-codex-rv3`

원격 `integ/v2-05c-legacy-billing`의 HEAD `a78098336be8d7758f4bbe70a383043d480143b9`를 별도 worktree에 고정했다. 범위는 `57bb3c0..a780983`이다. 수정 커밋 `5ed2d86d1f7def3053ba0683c641557744326b75`와 이전 독립 리뷰 `8231bea444f637da31e3b0d95be98c1b4b9c925b`를 확인했다.

## RV-01a · 해결

기존 통합 시험을 독립 실행했다. 첫 파일 GET의 fixture에서 앱 풀과 분리된 DB 연결로 이미 커밋된 청구 증거·복구 기한·PROVEN 상태를 읽었다. proof 기록을 트리거에서 거부하면 다운로드 0회였고, 다운로드 중단을 주입한 뒤에도 저장 증거와 최초 기한이 유지됐다. 청구·결과·파일 HTTP fixture 진입에서 Spring의 실제 트랜잭션 활성 여부를 검사한 두 추가 실행도 통과했다. `AttemptMediaWork.queryImage`의 증거 기록과 조회 트랜잭션은 HTTP 진입 전에 반환되며 해당 실행의 트랜잭션 잠금을 HTTP 완료까지 보유하는 경로는 확인되지 않았다.

## RV-01b · 부분 해결

정상 증거는 Billing Events를 503으로 바꾼 상태에서도 같은 job의 파일을 복구했다. 청구 조회 1회, POST 1회, USD 정산 1건이 유지됐고, 기존 기한과 발송 당시 계보를 보존했다. 정상 증거에서 기한이 지난 뒤 도착한 파일은 추가 다운로드·채택 없이 실패 정산됐다.

일반 복구에서 해시가 유효하지만 요청 해시 또는 job ID가 다른 증거, 그리고 발송 route binding 불일치를 각각 주입했다. 세 경우 모두 정상 파일 응답을 설정해도 파일을 요청하거나 다시 발송·정산하지 않았고, 증거 검증 실패 후 청구 재확인이 503으로 끝나면서 복구 대기를 유지했다. 그러나 기한 경과 경로는 소속 검사를 건너뛴다.

## 필수 결함 · RV3-01 · HIGH

`AttemptMediaWork.java:345`–`:353`은 PROVEN 존재만 확인한 뒤 `recoverFiles(owner, operationId, null)`을 먼저 호출한다. 이 호출이 종결 결과를 반환하면 `NanoBananaSceneImages.java:149`의 소속·binding 검사에 진입하지 않는다. `EffectAttemptService.java:508`–`:534`의 실패 정산은 저장 JSON 해시를 확인한 proof의 금액을 직접 사용하지만 proof의 요청 해시와 현재 operation을 대조하지 않는다. 같은 순서는 로컬 staged 복구에도 적용된다. 이 보고서의 실행 재현은 기한 만료 경로에 한정한다.

재현은 격리 MariaDB에서 최초 proof가 기록될 때 `requestHash`를 64자리 0으로 바꾸고 전체 JSON 해시를 재계산하는 방법으로 수행했다. 복구 기한 2초를 주입해 PROVEN을 확인하고, 경과 후 파일 200·청구 503 상태로 실제 실행기를 재개했다. **기대 USD 정산 0건, 실제 1건**이었다. 외부 과금은 발생하지 않았다. 잘못 귀속된 내부 청구 증거로 원장 정산이 가능하므로 승인 차단이다.

ADR-097의 증거·정산 계약에 따라 Nano 소속 및 binding 검증을 로컬 복구·기한 경과·취소에 의한 종결보다 앞에 적용하고, 잘못된 증거가 원장 확정에 사용되지 않도록 해야 한다. 기한 경과와 로컬 복구에서 잘못된 증거가 정산 및 채택을 허가하지 않는 회귀 시험이 필요하다.

## 독립 실행

| 명령 또는 범위 | 결과 |
| --- | --- |
| `gradlew.bat :backend:test --tests '*NanoBananaSceneImagesTest'` | 14/14 통과 |
| `gradlew.bat :backend:integrationTest --tests '*NanoBananaRecoveryIT' --tests '*NanoBananaAttemptIT'` | 16/16 통과. 기존 복구 12건, Nano 연결 4건 |
| 임시 fixture 검증 6건 | 트랜잭션 경계 2건 및 소속 불일치 일반 복구 3건 통과, 소속 불일치 기한 경과 1건 실패로 RV3-01 재현 |
| `git diff --check`, gitleaks 범위 검사 | 통과 |

Temurin 21과 루프백 격리 MariaDB 11.8(34319, Flyway V23)을 사용했다. 임시 시험 변경은 원복했고 DB 인스턴스는 종료했다. 실제 유료 API, 구독 Worker, 운영 DB, REAL은 사용하지 않았다.

## CI 및 판정

[PR #10](https://github.com/Hjinsu/ai-studio/pull/10)은 열린 일반 PR(`draft=false`)이며 base는 `feat/v2-05c-local-worker`, HEAD는 검증한 `a78098336be8d7758f4bbe70a383043d480143b9`다. [CI run 47141382767](https://github.com/Hjinsu/ai-studio/actions/runs/47141382767)은 보고서 작성 시점에 6개 job이 성공했고 Linux 백엔드 단위·통합 job은 진행 중이어서 전체 CI는 미완료였다.

- **통합 승인 보류.** RV3-01을 수정하고 해당 재현과 영향 범위 회귀 및 최신 PR HEAD CI를 확인한다.
- **기존 제품 브랜치 반영 보류.** 수정·검증 뒤 사용자 승인으로 반영한다.
- **IMPL7 순차 착수 보류.** IMPL6 종료 후 별도 착수 승인이 필요하다.
