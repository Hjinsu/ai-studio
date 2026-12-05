# V2-05C IMPL6~8 통합 독립 검증

2026-12-06 KST. 이전 구현 세션과 분리된 동일 모델 Codex 세션에서 소스, Git 이력, 시험 XML 및 CI 결과를 직접 확인했다. 제품 검토는 읽기 전용으로 진행했다.

| 단계 | 고정 SHA | 판정 |
| --- | --- | --- |
| IMPL6-FIX4 | `15850564490b3574726bcf24bac299eb8daad513` | ADR-098 제품 승인 가능. PR #10 CI 7/7 |
| IMPL7 | `3687d9c7c8f9488945e4a96c1f7517d2ff4c02f1` | 코드·Fake 상태 전이는 승인 가능. CI 및 사용자 승인 대기. REAL 운영은 별도 |
| IMPL7 시험 수정 | `625556d7f9e0281798975653d1f55b998005b8d5` → `e9b44913cec2b2c1c7b569455606a3243f995448` | 반영 적합 |
| IMPL8 | `482242ce21d5c52e052815f32bf2ea90078b7894` | 변경 요청. 진행 중 요청의 업데이트 호환성과 묶음 시험 실패를 해결한 뒤 재검증 |
| 묶음 시험 후보 | `26ee451f7f415a5ae85f532db648578cae66b2e5` | 통합 보류. IMPL9 착수 보류 |

## 실제 시험

별도 리뷰 worktree의 위 시험 후보에서 Windows JDK 21, 신규 loopback 격리 MariaDB 11.8(포트 33487), Fake Worker·공급자 대역과 로컬 FFmpeg를 사용했다. MariaDB는 시험 종료 후 중지했다. V24·V25는 시험 DB에만 적용했다. 모든 시험은 기존 시험 그대로 실행했다.

```powershell
./gradlew.bat :backend:test --tests '*MigrationConventionTest' --tests '*UserWorkerFlowTest' --tests '*EditReviewTest' --tests '*SkillGuidanceTest' --tests '*SubscriptionCliTest' :backend:integrationTest --tests '*DatabaseUpgradeIT' --tests '*NanoBananaRecoveryIT' --tests '*LocalWorkerEditReviewIT' --tests '*OperatingWorkerApprovalIT' --tests '*RealWorkerApprovalsIT' --tests '*LocalWorkerE2eIT' --tests '*LocalWorkerFailureIT' --console=plain
```

- 단위 **28/28**. MigrationConvention 5, UserWorkerFlow 6, EditReview 5, SkillGuidance 4, SubscriptionCli 8건 통과.
- 통합 **33/34**, 실패 1, 건너뜀 0. DatabaseUpgrade 3/3, NanoBananaRecovery 18/18, OperatingWorkerApproval 2/2, RealWorkerApprovals 1/1, LocalWorkerE2e 1/1, LocalWorkerFailure 5/5, LocalWorkerEditReview 3/4. Gradle 명령 전체는 실패했다.
- 시험 XML은 리뷰 worktree의 `backend/build/test-results/{test,integrationTest}`에 있다. 별도 전체 테스트, 새 후보의 Linux CI, 프런트 화면 및 실제 앱 운영 경로는 이번 세션에서 재실행하지 않았다.
- `git diff --check b084589..26ee451` 및 `gitleaks git --redact --log-opts=b084589..26ee451` 통과.

## IMPL6-FIX4 · ADR-098

검토 범위 `b084589..1585056`. 관리 경로와 이 경로에 연결된 회귀에 집중했다. 표적 시험은 후보에서 실행했고 이후 커밋에서 청구 복구 구현과 NanoBananaRecoveryIT가 바뀌지 않았음을 확인했다. 정확한 PR HEAD의 CI run 47270859895도 7/7 성공했다. [PR #10 CI](https://github.com/Hjinsu/ai-studio/actions/runs/47270859895)

- `ProductionChargeRecoveryController`와 `NanoBananaSceneImages.resolveUnownedProof`는 관리자 세션·CSRF·형식이 고정된 Idempotency-Key를 요구한다. 입력은 기존 증거 SHA, 기록된 provider job ID, 사유다. 임의 금액과 타 요청·operation·증거는 거부된다.
- `EffectAttemptService.checkUnownedCharge`는 발송된 USD 이미지 UNKNOWN, 살아 있는 예약, 정산 증거 미확정, `EFFECT_PROOF_UNOWNED`와 실제 소속 검증 실패, 원본 증거 SHA·시도 job·REAL route binding을 확인한다. 잠금 밖 공급자 모의 GET은 endpoint·job이 일치하는 유일 청구 행을 요구한다. 정산 시 잠금 아래 요청 해시·binding·발송 시각을 다시 대조한다. 빈 응답, 중복, 불일치, 일시 장애, 예약액 초과는 UNKNOWN과 예약을 유지했다.
- 기존 고정 복구 기한과 원본 증거를 보존한다. 재검증 증거는 operation에 기록된다. 기한 전후 모두 다운로드·FINAL 채택 0건, 최초 POST 1건, USD 정산 1건을 확인했다. 감사 쓰기 실패를 주입하면 정산도 롤백됐다. 같은 키 성공 재생, 다른 지문의 같은 키 충돌, 다른 키 성공 재생, 두 관리자와 일반 복구의 경합을 시험했다.
- 관리자 정산 뒤 기존 적용 경로가 `MEDIA_EXECUTED_FAILED`를 만들었다. 후속 유료 재시도는 기존 사람 승인과 `RECOVERY_RETRY` 및 제작비 상한을 거친다. 관리자 명령이 예약액·제작 한도 ₩3,000을 늘리는 경로는 발견하지 않았다. 관리자 종결 후 사람이 실제로 재승인하고 새 작업을 시작하는 조합은 소스 확인이며 이번 표적 묶음에서 별도 실행하지 않았다. 공급자 실청구는 미검증이다.
- 신규 필수 수정 및 비차단 개선 사항 없음.

## IMPL7 · 등록·기동·작업 승인

검토 범위 `1585056..3687d9c`. 제품과 뒤이어 적용된 시험 수정의 근거를 함께 확인했다.

- 등록 코드는 Windows 사용자 DPAPI의 보호 파일과 PRODUCTION 설치 UUID, 등록 만료와 철회, 환경 지문을 확인한다. Claude·Codex·Node와 Java·FFmpeg·ffprobe의 설정 경로 및 SHA를 비교한다. 설정과 운영 자격이 없는 PC는 준비 조건을 통과할 수 없고 회사 PC별 값은 제품 코드에 들어 있지 않다. OperatingWorkerApprovalIT는 등록 검증 조건, 파일 변경, 시작 확인의 관리자·CSRF, 시작 ID 교체와 구 시작 인스턴스의 무효화를 시험했다. 실제 관리자 등록 명령으로 이 PC를 등록하지 않았다.
- 기동 확인은 작업 승인을 만들지 않는다. L1은 작업·요청을 고정하고 첫 `begin`에서 교환·시도·lease epoch를 소비한다. 같은 역할의 중복 `begin`은 CAS로 거부된다. 같은 정책의 검증된 L1 완료 및 별도 기능 변경 뒤 L2를 열고, L2는 사용자 시작 트랜잭션의 새 REAL 요청에만 부여된다. 승인 만료, 범위 이탈, 철회, 결과 채택 경쟁, provider operation 0건과 실행·거부 감사를 대역으로 시험했다.
- `LocalWorkerHub.begin`·`renew`·채택 가드는 control S → 요청 잠금 순서를 사용한다. 정책 변경·부팅 ID 교체는 control X를 사용한다. `LocalWorkerMain`은 REAL `begin` 직후 재확인하고 heartbeat로 철회를 감지한다. OS 자식 생성까지의 경합은 승인 설계대로 Job 종료와 채택 차단으로 처리된다. 이미 시작된 자식의 사용량 소모까지 없애는 보장은 없다. Job 내 일시정지 생성, 재개 직전 취소 확인, 종료 미확인 처리의 소스를 검토했다. 실제 OS 생성 경합과 구독 자식 종료는 이번 Fake 시험으로 검증되지 않았다.
- 기본 OFF 및 운영·정책·작업 요건과 공급자 발송 요건의 분리를 확인했다. 실제 구독 이용 조건, 추가 과금, 사용량 출력, 보호 환경, 이미지·영상 입력, 운영 Vision과 실제 청구 검증은 운영 개방의 기존 선행 조건이다. 현재 범위에서 신규 필수 수정은 발견하지 않았다. 철회 후 남은 교환의 빠른 정리는 아래 비차단 개선 사항이다.

### 시험 수정 6건

`625556d`와 `e9b4491`의 stable patch-id는 모두 `1e43cd38f6addc20abf9467de92dad5040a0c55f`다. 변경은 MigrationConventionTest, DatabaseUpgradeIT, UserWorkerFlowTest 세 파일에 한정된다. 제품 코드와 SQL은 동일하다.

- 실제 파일 SHA-256은 V24 `163bba3353cade64a5133a59fedfd84690affd750fa4e63b2d7221be9b05694e`, V25 `cf3b28e6ed865c631f26e9a3ff23c268854b15e9a7f4e9e1bf848157091f40b6`로 고정값과 일치했다. V24 환경 SHA 1개와 V25 준비·정책·프로필 SHA 4개의 ascii_bin 예외는 SQL과 일치한다.
- 최신 이력은 V1~V6, V9~V25다. V11→V25 14건, V20→V25 5건 및 데이터 보존·Flyway 검증 단언을 유지했다.
- `UserWorkerFlow`의 제품 호출은 6인자 `adopt`다. 모킹 서명을 맞추고 `verify(adoption)`의 기본 정확히 1회 검증을 추가했다. 기존 입력·폴링·종료 단언 유지, 시험 제외 없음. MigrationConvention 5건, UserWorkerFlow 6건, DatabaseUpgrade 3건이 모두 통과했다.

## IMPL8 · 지침 및 작성·검수·렌더

검토 범위 `3687d9c..482242c`. 후보의 추가 제품 차이는 없다.

- ADR-082·W3에 따라 설치 없이 추출한 텍스트를 사용한다. 고정 commit `a2feb2104981a375ffd4f87ee04f4f5344ac43c6`, `981466bde5d5044d08cb5af391770bfd16f9c4e4`, `51d66619b38ee8bde53f222a50afb29e4a4d1014`의 공개 원본 바이트로 git blob 12개를 재계산해 일치를 확인했다. 두 manifest의 지침·NOTICE 네 항목 모두 LF 기준 SHA-256이 일치했다. MIT와 편집 업스트림 고지를 확인했다. 파일 내용만 변경한 팩, 고지 누락, 비고정 원본, 지시문 불일치의 사용 차단은 코드와 관련 시험을 확인했다. 런타임 비교의 기준은 배포된 manifest와 서버 교환 해시다.
- SCRIPT 동결은 시스템·출력 계약·IFNOVA 전략을 우선한다. 기존 동결 프롬프트의 입력 해시를 사용하며, Claude 초안과 Codex 검수는 별도 역할이다. 편집은 Claude 정상 종료 후 Codex가 실행된다. 검수는 정확한 편집안 바이트 SHA, 요청 ID, revision, 입력 SHA, 9개 검사와 판정의 일관성을 요구한다. 서버 정책 검사와 PASS가 모두 통과해야 RENDER 대기를 풀며, 누락·다른 바이트·REVISE·BLOCK은 채택되지 않는다. 수정 반복은 동결 한도와 사람 확인을 따른다.
- 새 요청의 Fake E2E에서 실제 FFmpeg로 MP4·QC와 다운로드 해시를 확인했다. 편집이 적용되고 두 역할이 채택된 기록과, 손실 영상 인코딩이 최종 단계에서 한 번인 기존 그래프, 음성 길이 기반 프레임 수, 무자막·무립싱크, −16 LUFS 계약을 확인했다. OS 수준 구독 실행과 실제 CLI 사용량 제한 응답은 미검증이다. 취소·만료·오류의 분류는 소스 및 대역 시험에 한정된다.
- 동일 서버 교환에서 채택 응답 유실 후 같은 토큰을 재통지하는 경로는 통과했다. 교환의 미확정 종료·재시작 보류는 LocalWorkerFailureIT가 통과했다. 재시작 뒤 미채택 결과의 자동 재채택은 검증되지 않았다.

### RV678-01 · 필수 · 동결된 v1 편집 입력의 QC 업그레이드 회귀

`EditDirector.java:26`에서 지침 버전이 v1에서 v2로 바뀌고 `EditDirector.request`가 버전·본문 해시·본문을 요청에 넣는다. `AttemptRender.edited`는 QC에서도 현재 지침으로 요청을 다시 만들고, 재계산한 해시를 기존 APPLIED 입력 SHA와 비교한다. 다른 입력이 모두 같아도 지침 버전이 바뀌므로 v1에서 RENDER가 완료되고 QC가 남은 요청은 업데이트 후 `MEDIA_RENDER_INPUT_CHANGED`로 막힌다. RENDER가 남은 APPLIED v1 요청도 `EditTasks.issue`의 다른 입력 분기로 들어가 기존 revision을 대체한다. 현재 E2E는 신규 v2 요청으로 시작해 이 경계를 다루지 않는다.

소스 상태 전이로 확인했고 구버전과 신버전 앱을 교대로 실행하는 재현은 이번 세션에서 하지 않았다. 필수 수정은 이미 발행·채택된 편집 요청의 동결 입력을 계속 검증해 사용할 방법을 마련하거나, 이전 요청 처리 방침을 명시적으로 승인받고 정상 종료 경로를 제공하는 것이다. 최소 회귀는 v1 APPLIED 및 RENDER 완료·QC 대기 요청을 v2에서 이어가면서 입력·계획·MP4 계보와 채택·정산 횟수를 확인해야 한다.

### RV678-02 · 필수 시험 수정 · 철회 시험의 교환 잔존

기존 묶음 명령에서 재현했다. XML의 순서는 `aWithdrawnGrantStopsCodexAndNoResultIsAdopted` → `aPassBoundToThePlanAppliesItOnceAndBothRunsAreAdopted`다. 두 번째 시험은 `ADOPTED`와 유실 응답 재통지, APPLIED, 두 역할 ADOPTED까지 통과하고 122행에서 `expected: 0 but was: 1`로 실패했다.

두 메서드는 같은 Spring context의 Hub를 공유한다. 철회 시험은 Claude 종료 후 Codex 시작 거부를 확인하고 제출한다. Hub는 아직 Codex가 `EXITED_OK`가 아니므로 권한 분기보다 먼저 `RESULT_INVALID`로 반환하며 그 토큰을 제거하지 않는다. `renew`의 취소 안내도 해제 동작을 하지 않는다. 시험은 실제 Worker의 다음 종료 절차나 quiet 만료를 진행시키지 않은 채 끝난다. 이어지는 시험은 새 인스턴스 UUID로 Hub를 직접 호출하며 서버 handshake의 이전 인스턴스 정리를 거치지 않는다. 정상 채택은 락 아래 자기 토큰을 동기 제거한 뒤 응답한다. 따라서 `open()`에 잡힌 것은 PASS의 미완료 정리가 아니라 이전 철회 교환이다. 실제 메모리 잔존과 공유 상태의 시험 결합이 확인됐으며, PASS 결과 중복 채택이나 열린 제작 lease의 근거는 없다. EDIT 교환은 기획 세션 lease를 보유하지 않는다.

철회 시험에서 검증을 마친 뒤 지원되는 종료·정리 경로를 명시적으로 실행하고 자기 교환 제거를 확인하거나, 두 시험이 Hub를 공유하지 않도록 격리해야 한다. 기존 PASS의 전체 열린 교환 0 단언을 유지하고 묶음에서 재실행한다. 시간 지연 증가나 단독 재실행 성공으로 종결할 수 없다. 비차단 제품 개선으로는 승인 거부로 두 번째 역할을 시작하지 못할 때 이미 종료가 확인된 교환을 명시적으로 반납하는 방법이 있다. 현재 같은 Worker 인스턴스에서는 quiet 기본 45초 또는 새 서버 handshake까지 다음 claim이 밀릴 수 있다.

## 이전 Worker 변경의 검증 공백

기존 독립 RV1 `3e1a995`의 제품 HEAD는 `cd42deb902809b62e98e9cac40a59344b8383e9b`다. 표적 근거가 있는 Nano·LEGACY 범위는 이번에 반복 리뷰하지 않았다. 이후 Worker의 `cd42deb..9ec3446a85cda366f7add909760d7c9a72643f59` 전체에 대해 별도 세션 최종 승인 기록을 찾지 못했다. 특히 `faffb35`~`5c5b3ae`의 RV1 5건 및 V22→V23 데이터 보존·보류/재개, `ddca97c`의 만료 lease, `4739e9a`의 Foley·사람 결정, `e1e61f2`의 응답 유실·미확정 재시작, `9ec3446`의 CLI 보호 어댑터가 대상이다. 이번 E2E·장애·SubscriptionCli 시험은 그 중 정상 MP4, 후보 페이지, 만료 lease, 실패 집계, 시작 시 상태 복구, 종료된 편집의 미확정 채택, 대역 CLI 출력을 재확인했다. 과거 RV1 전체의 재검토, 응답 유실 전 구간, Windows Job Object의 실제 격리와 보호 앱 화면 흐름은 별도 근거가 필요하다.

## CI와 통합 순서

GitHub Actions API의 제품 SHA 조회에서 IMPL7, IMPL8, 최종 시험 후보의 run은 각각 0건이었다. 원격 조회로 PR #10 HEAD 및 네 제품·시험 브랜치가 지정 SHA와 일치함을 확인했다. 조상 순서는 `9ec3446 → 1585056 → 3687d9c → 482242c → e9b4491 → 26ee451`이다. `625556d`는 `3687d9c`에서 갈라졌고 후보의 직접 조상은 아니지만 패치가 들어 있다. 다시 cherry-pick하지 않는다. 이번에는 리뷰 보고서 브랜치만 푸시한다.

1. IMPL6 승인 시 PR #10 제품 이력을 먼저 보존한다. PR 대상 브랜치의 SHA가 여전히 `9ec3446`이고 승인 범위가 일치할 때 fast-forward를 사용한다. 현재 리뷰에서는 실행하지 않았다.
2. IMPL7을 별도로 승인·반영할 경우 제품 커밋 `3687d9c`까지 fast-forward한다. 시험 수정만 별도 승인할 수 있으나 `625556d` 자체로 중간 통합 브랜치를 전진시키면 최종 후보와 조상이 갈린다. IMPL8 승인 후 한 번에 통합할 때는 후보에 이미 든 `e9b4491`을 그대로 사용한다. 중간 브랜치 생성이나 중복 패치 적용은 필요 없다.
3. IMPL8 필수 사항이 해결된 새 후보를 `26ee451`의 후손으로 만든다. `.github/workflows/ci.yml`의 push 목록에 후보 브랜치가 없으므로, 승인된 통합 대상에 Draft PR을 열어 `pull_request` CI를 실행한다. 해당 PR의 head SHA 및 테스트한 base를 대조한다. Linux 백엔드 단위·통합, Windows 백엔드, 양 OS 프런트, Windows Edge E2E, OpenAPI, gitleaks 7/7과 묶음 시험 통과 확인 후에만 최종 승인을 요청한다.

아래는 별도 병합 승인 후 실행할 명령이다. 승인된 대상 브랜치의 전용 작업 트리에서 로컬과 원격의 시작 SHA가 일치하는지 확인하고, 실패 시 중단한다. 최종 후보 SHA 자리는 실제 CI가 통과한 새 SHA로 대체한다.

```powershell
git fetch origin
git switch feat/v2-05c-local-worker
git status --short --branch
git rev-parse HEAD origin/feat/v2-05c-local-worker
git merge --ff-only 15850564490b3574726bcf24bac299eb8daad513
# IMPL7 별도 반영 승인 시
git merge --ff-only 3687d9c7c8f9488945e4a96c1f7517d2ff4c02f1
# IMPL8 수정, 최종 CI 7/7 및 승인 후
git merge --ff-only <approved-final-candidate-sha>
git push origin feat/v2-05c-local-worker
```

제품 승인 상태와 구현 브랜치는 그대로다. IMPL8 필수 수정 → 표적 묶음 재검증 → 새 후보 CI → 사용자 승인·통합이 남아 있어 IMPL9는 보류한다.
