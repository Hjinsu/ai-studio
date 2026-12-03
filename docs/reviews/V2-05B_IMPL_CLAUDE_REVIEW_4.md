# V2-05B-IMPL-RV4 FIX3 독립 검증

2026-12-03 KST · Claude Code 독립 검증 · `review/v2-05b-impl-claude-4`

- 구현 기준: `a97f465b4dd4eeddd82073c1ed1329c0440acf3b`. `origin/feat/v2-05b-fake-core`와 일치한다.
- 검증 범위: `67ab807..a97f465`(FIX3). 이전 리뷰는 `48f87f3`의 `docs/reviews/V2-05B_IMPL_CODEX_REVIEW_3.md`다. 이미 해결된 결함과 설계는 다시 보지 않았다.
- 별도 worktree에서 읽기 전용으로 검증했다. 제품 코드는 바꾸지 않았다.
- 구현 worktree(`ai-studio-v2-05b-fake-core`)에는 이전 Claude 세션이 고친 `docs/guides/CHARACTER_LIBRARY_GUIDE.md`가 커밋되지 않은 채 남아 있다. 이 리뷰는 그 파일을 건드리지 않았다. 아래 판정은 커밋된 `a97f465`의 내용만 기준으로 한다.

## 판정 요약

| 항목 | 판정 |
|---|---|
| III-RV-01 HIGH | **해결** |
| III-RV-02 MEDIUM 처리 방침 | **승인 가능**(구형 요청 변환을 추가하지 않는 방침) |
| V21 처리 방침 | **타당** |
| 캐릭터 가이드 | 문서 결함 2건. 제품 판정에는 영향 없음 |
| 남은 필수 결함 | **없음** |

## III-RV-01 · 해결

`AttemptFiles.adopt`는 시도별 저장소 잠금(`tryWithStagingLock`) 아래에서 검사·정리·쓰기·DB 등록을 실행한다. 잠금은 같은 JVM 안에서는 정적 맵으로, JVM 사이에서는 `.staging.lock`의 OS 잠금으로 건다. 잠금을 얻지 못하면 `PENDING`이다.

| 확인 항목 | 근거 |
|---|---|
| 1바이트 중단 뒤 같은 시도의 정상 재전달 | `aOneBytePartialDoesNotPreventRedeliveryOfTheSameAttempt`: 1바이트 partial이 남은 뒤 재전달로 RESULT_ADOPTED, 원래 기한, TTS 발송 1회, 정산 100→640 |
| 파일 잠금과 현재 lease | `canStage`가 요청 행 잠금 아래 lease를 확인한다. 만료된 소유자(`stale`, epoch 1)는 `lease is not current`로 거부되고 partial은 1바이트로 남는다(같은 테스트) |
| DB에 없는 같은 시도의 partial만 정리 | `canStage`가 PROVEN, 같은 operation·시도, 기한 내, 미취소, `registered(item, attemptNo)=false`를 확인한 뒤에만 해당 role의 partial을 지운다 |
| DB 등록 직전 재검증 | 다운로드 동안 행 잠금을 풀고, 등록 트랜잭션에서 `canStage`를 다시 실행한다. 기한이 지났으면 등록하지 않는다 |
| 다른 요청·다른 시도 파일 보호 | `onlyTheLockedAttemptCanReclaimItsPartialWhileOtherFilesRemainIntact`: 다른 시도와 다른 요청의 partial은 그대로다 |
| 쓰는 중인 파일 보호 | 같은 테스트(같은 JVM)와 아래 별도 JVM 검증 |
| FINAL 보호 | `discardUnregisteredPartial`은 FINAL이 있으면 `IOException`으로 멈춘다. `recoveryPreservesFinalAndItsLeftoverStagingLink`가 hard link가 유지되는지 확인한다 |
| 최초 24시간 기한 유지 | 재전달 뒤 `deadline(id)`가 처음 값과 같다 |
| 기존 receipt 재사용 | receipt 행(id, event, outcome)이 재실행 전후로 같다 |
| 중복 정산·재발송 방지 | 발송 1회, 정산 640 한 번. `completePartialsLeftBeforeDatabaseRegistrationCanBeRedelivered`(DB 등록 trigger 실패 뒤 완전한 partial 남음)도 발송 1회, 640 |

**별도 Windows JVM 검증(이번 리뷰에서 직접 실행)**

Codex가 커밋한 단위 테스트는 같은 JVM 안의 두 저장소 인스턴스만 다룬다. 그 경우 정적 맵이 먼저 막으므로 OS 잠금은 시험되지 않는다. 그래서 `a97f465`의 빌드된 `WorkspaceMediaStore`로 JDK 21 프로세스 두 개를 띄워 따로 확인했다. 하네스는 저장소 밖 임시 폴더에 두었다.

- **쓰는 중인 JVM과 경쟁:** 1바이트를 쓴 채 잠금을 쥔 JVM이 있으면, 다른 JVM의 `tryWithStagingLock`은 `LOCK_BUSY`이고 partial은 1바이트로 남는다. 잠금 없이 `discardUnregisteredPartial`을 부르면 `IllegalStateException`으로 거부된다. 첫 JVM이 끝나면 2바이트가 완성되고, 그 뒤에야 다른 JVM이 정리할 수 있다.
- **쓰는 JVM의 강제 종료:** 잠금을 쥔 JVM을 `taskkill /F`로 종료하면 OS 잠금이 풀린다. 다음 JVM이 1바이트 partial을 정리하고 3바이트를 새로 쓴다. 종료 전에는 `LOCK_BUSY`였다.

**영향 범위 확인**

- `.staging.lock`은 역할 이름이 아니므로 `MediaCleanup.reapWorkspace`가 무시한다.
- II-RV-02의 확정 유실 판정(`stored`)은 FINALIZED 항목만 보므로 잠금 파일이 판정을 바꾸지 않는다.
- 저장소 루트는 `toRealPath`와 같아야 하므로, 같은 폴더가 다른 경로 키로 잠기는 경우는 없다.

**범위 밖(기존 상태, 필수 아님):** V2-04 경로의 `ProductionCostService.stageMedia`와 `LocalMediaAssets`는 아직 잠금 없이 같은 `CREATE_NEW` staging을 쓴다. 3차 리뷰도 "공유 저장소 호출자"로 언급했다. v2-media-3 FIX3의 대상이 아니므로 이번 판정에 넣지 않았다.

## III-RV-02 · 처리 방침 승인 가능

- **구형 요청은 안전하게 차단된다.**
  - `file`이 없는 구형 참조는 버전·방향·해시는 그대로 읽히지만, `CharacterReferences.read`가 `MEDIA_REFERENCE_INTEGRITY`로 막는다(`aPreFileReferenceKeepsItsIdentityButCannotBeReadAsANewReference`).
  - 참조를 읽는 곳은 가짜 공급자(`FakeAttemptSuppliers`) 하나뿐이다. 이 브랜치에는 실제 유료 공급자 배선이 없다.
- **receipt·비용은 보존되고 재발송·중복 정산이 없다.**
  - 구형 영상 입력 해시로 발급된 operation에 새 해시로 재개하면 `ApiException`으로 거부된다.
  - 원래 해시로 다시 부르면 같은 receipt가 그대로 돌아오고, 발송은 1회다(`preReferenceVideoInputDoesNotOverwriteOrResendAnExistingReceipt`).
- **운영 미적용 근거는 충분하다.**
  - V19~V21은 `feat/v2-05b-fake-core`와 그 리뷰 브랜치에만 있다. `origin/main`은 V5, `origin/v2/integration`은 V13까지다.
  - 배포 대상 승인 제품 `254977c`(V2-05-WORKER-OUTPUT-CONTRACT)와 그 최종 검수 `6f4aa73`도 V18까지다.
  - `STATE.md`는 v2-media-3 시험이 가짜 공급자를 쓴 격리 DB에서만 이뤄졌다고 기록한다.
  - 운영 DB에는 접속하지 않았다.
- **결론:** 운영 데이터가 없으므로 과거 개발 버전을 변환하는 기능은 요구하지 않는다. 보존할 활성 요청이 발견되면 격리 복제본에서 먼저 확인한다는 `STATE.md`의 조건을 유지한다.

## V21 처리 방침 · 타당

- 이번 리뷰에서 Flyway 방식(BOM 제거, 줄 단위 UTF-8 CRC32)으로 직접 계산했다. 옛 V21(`e0cf9c4^`)은 `1362780466`, 현재 V21은 `286377727`로 Codex 기록과 같다.
- **신규 DB와 V20→V21 업그레이드:** `DatabaseUpgradeIT` 3/3이 통과했다. 이 테스트는 새 임시 DB를 쓰고 V20 revision 데이터를 업그레이드한다.
- **폐기 가능한 옛 격리 DB:** 새 인스턴스로 재구성하는 것이 맞다. 체크섬만 맞추면 backfill 없이 최종 상태가 달라질 수 있다.
- **보존이 필요한 DB:** 백업한 뒤 복제본에서 이력·DDL·데이터를 따로 확인하는 절차가 적절하다.
- **repair 안내:** "`repair`는 체크섬과 실패 이력만 정리할 뿐 SQL을 다시 실행하지 않으므로 backfill이 일어나지 않는다"는 안내는 Flyway 동작과 맞다.
- **남은 기록 문제:** FIX2 기록에 있던 "옛 V21 DB는 `flyway repair`가 필요하다"는 문구는 FIX3에서 FIX3 기준을 따르도록 바뀌었다. 다만 UI 시험 DB(3318)는 이미 checksum만 갱신된 상태다. 이 DB를 계속 쓴다면 위 "보존이 필요한 DB" 절차로 V20 revision backfill 여부를 확인해야 한다. 이 리뷰는 3318에 접속하지 않았다.
- 기존 DB와 운영 DB에는 접속하지 않았고 repair도 실행하지 않았다.

## 캐릭터 가이드 · 문서 결함(제품 판정과 분리)

`a97f465`의 `docs/guides/CHARACTER_LIBRARY_GUIDE.md` §0에서 확인했다.

1. **원본 경로의 제어문자:** 사용자 원본 경로가 `characters` 뒤에서 개행(`\n`)으로 끊기고, `1.1` 앞에 제어문자 `U+0001`이 들어 있다. 화면에는 `characters⏎ova.1`처럼 보인다. 등록 스크립트는 `$source` 자리표시자를 쓰므로 스크립트 실행에는 영향이 없다. 다만 본문 경로를 복사해 쓰면 잘못된 폴더를 가리킨다. 올바른 값은 `%USERPROFILE%\AI-Studio-Assets\characters\nova\1.1`이다.
2. **1.0 원본 파일명:** 1.0 원본 두 파일은 `front_three-quarter.png`, `back_three-quarter.png`(하이픈)이고 manifest는 밑줄이다. §0 스크립트는 manifest 파일명(`Split-Path -Leaf`)으로 원본을 찾으므로, `nova-1.0-references.json`에 그대로 쓰면 `Missing`으로 멈춘다. 잘못 등록되지는 않고 멈출 뿐이다. 1.1 원본은 파일명이 manifest와 같아 영향이 없다.
   - 회사 PC의 1.0 등록은 manifest 해시로 원본을 찾아 manifest 이름으로 복사했다. 6개 모두 해시가 일치했다.
   - `references.json`은 만들지 않아 기본 버전(1.1)을 바꾸지 않았다.

두 건 모두 가이드 문서만 고치면 된다. 구현 worktree에 남은 미커밋 가이드 수정이 이 두 건을 다루지만, 경로 교정은 반영되지 않은 상태다. 담당자가 확인한 뒤 커밋할지 정한다.

## 실행한 테스트

- **환경:** JDK 21.0.13(Gradle toolchain), MariaDB 11.8.2(loopback 3349, UTC, `--max-connections=300`, scratchpad 데이터 폴더의 새 인스턴스, 종료함), FFmpeg 9.1.
- **단위:** `gradlew.bat :backend:test --tests '*WorkspaceMediaStoreTest' --tests '*CharacterReferencesTest' --tests '*ProductionSpecTest' --tests '*MigrationConventionTest' --rerun --no-build-cache`. **17/17 통과**, 건너뜀 0.
- **통합:** `gradlew.bat :backend:integrationTest --tests '*AttemptPipelineExecutionIT' --tests '*EffectAttemptIT' --tests '*AttemptProductionE2eIT' --tests '*DatabaseUpgradeIT' --tests '*ScriptApprovalIT' --rerun --no-build-cache`. `AI_STUDIO_TEST_FFMPEG_DIR`를 지정했다. **58/58 통과**, 건너뜀 0. 내역: AttemptPipelineExecutionIT 24, EffectAttemptIT 22, ScriptApprovalIT 6, DatabaseUpgradeIT 3, AttemptProductionE2eIT 3.
- **별도 JVM 검증 2건:** 위 III-RV-01 절. 통과.
- **V21 체크섬 계산:** 위 V21 절.
- **미실행:**
  - 수정 전 코드(`67ab807`)에서 새 회귀 테스트가 실패하는지 다시 확인하지 않았다. Codex 기록에 의존한다.
  - 전체 단위·통합, 프론트, CI(브랜치에 PR·Actions 실행 없음), 실제 공급자·구독 Worker, 브라우저 시험(회사 PC에 NOVA 1.1 원본 없음).

## 결론

- **남은 필수 결함:** 없다. 가이드의 문서 결함 2건만 남았다.
- **V2-05B 최종 승인:** 가능하다고 판단한다. 단, AGENTS.md의 DONE 조건인 최신 HEAD CI, ChatGPT 최종 검토, 사용자 승인이 남아 있다. 사용자 화면 확인은 NOVA 1.1 원본이 있는 집 PC 기준이다.
- **V2-05C 구현 착수:** FIX3 측면에서 막는 결함은 없다. 착수는 V2-05B 최종 승인 뒤 사용자 승인으로 정한다.
- **변경 파일:** 이 보고서 하나. 제품 코드, `STATE.md`, `TASKS.md`, 운영 DB, main은 바꾸지 않았다. 실제 유료 API·구독 Worker 호출은 0건이다.
