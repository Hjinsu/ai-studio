# 작업 상태

## 2026-12-16 · CHANNEL-PRODUCTION-ENGINE · IMPLEMENTED

- 사용자 배정, Codex. feat/channel-production-engine 기준 8fd7fd3 → 673d50d → 83d30c4, 별도 worktree channel-production-engine. 기존 fix/v2-05c-impl8-compatibility 트리의 변경은 유지했다.
- 변경 파일은 git diff --name-only 8fd7fd3..83d30c4 참조. backend/src의 채널 설정, 요청 동결, Worker 계획·실행·비용·미디어 및 LocalWorkerE2eIT, RealAttemptSuppliersTest와 frontend/src/pages의 채널·제작 요청 화면, frontend/e2e/{admin.spec.ts,mockServer.ts}, ShotTimelineTest다. 기존 프리셋 파일과 DB migration은 수정하지 않았다.
- 채널 설정 버전에서 자동 제작 → 무언극을 선택하고 채널 설정에서 쇼츠 영상 한도와 기간 정책을 확인한다. 무언극 제작 요청 → 쇼츠 → v2-media-3 → 자동 선택으로 시작한다. 활성 Worker, 승인 참조, 검증된 음향 라이브러리와 별도 MYBOX 설정이 필요하다. 새 프로필 v2는 action-1 대본과 샷별 행동 프레임을 사용하고 TTS 단계를 만들지 않는다. 기존 동결 요청에는 소급하지 않는다.
- Java 21, 임시 MariaDB 11.8(127.0.0.1 포트 3379), FFmpeg에서 gradlew.bat :backend:integrationTest --tests '*LocalWorkerE2eIT.pantomimeToMybox' 통과. 가로 이미지 검수·모의 캐릭터 참조·모션 검사 실패를 수정했다. :backend:test --tests '*RealAttemptSuppliersTest' 6건 통과. frontend에서 npm run lint, npm run typecheck, npm test -- --maxWorkers=2(129건), npm run build, npm run e2e -- --grep pantomime 통과. 변경분 gitleaks 검사 통과.
- 모의 호출만 사용했다. 실제 과금·운영 DB 변경·실계정 전송 없음. 신규 migration 없음. 기본 프리셋은 NOVA 1.1, 가로 1280×720 30fps, Klein Text, LongCat이며 자동 대체는 없다. 설치된 승인 참조의 ID와 버전에 맞춰 설정한다. 673d50d 중간 개발 버전의 ID 없는 무언극 설정은 호환되지 않는다. 기준 커밋에는 이런 요청이 없었다.
- 673d50d 전체 gradlew.bat :backend:test :backend:integrationTest :backend:bootJar --continue 실행 결과 단위 701 통과·4 건너뜀, 통합 412 통과·1 건너뜀·1 초기화 실패. ProductMediaIT의 시험 자료 경로 누락을 바로잡아 아래와 같이 재검증했다. [CI 7개 통과](https://github.com/Hjinsu/ai-studio/actions/runs/49581214917).
- [독립 리뷰](docs/reviews/CHANNEL-PRODUCTION-ENGINE_CODEX_REVIEW.md)에서 확인한 승인 참조 버전, 샷 여유 프레임, QuickTime 컨테이너 검증 문제를 83d30c4에서 수정했다. 별도 세션에서 변경분 재검토로 세 건의 재현 조건 차단을 확인했다.
- 83d30c4에서 AI_STUDIO_IT_DB_*는 격리 DB, AI_STUDIO_TEST_FFMPEG_DIR는 FFmpeg 경로, AI_STUDIO_TEST_FIXTURE_ROOT와 AI_STUDIO_TEST_FONT는 V2-04 인수 폴더의 fixtures 및 downloads/font/NotoSansKR-Bold.otf로 지정했다. gradlew.bat :backend:test --tests '*RealAttemptSuppliersTest' --tests '*ShotTimelineTest' --tests '*ProductPipelineFfmpegTest' :backend:integrationTest --tests '*LocalWorkerE2eIT' --tests '*ProductMediaIT' :backend:bootJar --continue 단위 27/27·통합 23/23 통과 및 JAR 생성. 신규 무언극과 기존 내레이션 2경로에서 QC까지 확인하고 모의 MYBOX에서 최종 바이트를 대조했다. 프론트 lint·build와 관리 화면 무언극 생성 확인 대화상자부터 POST까지 확장한 Playwright 시험 통과.
- 다음 확인은 [Draft PR #43](https://github.com/Hjinsu/ai-studio/pull/43)의 최종 HEAD CI와 사용자 검증, ChatGPT 최종 검토 및 승인이다. main 병합과 실비 지출은 승인 범위 밖이다.

## 2026-12-14 - CHANNEL-PRODUCTION-ENGINE - Partial implementation

- Branch `feat/channel-production-engine`, base `c06f9bc`. Added fal Klein Text/Edit and LongCat I2V input, quote and retrieval contracts. Quotes require verified prices by size or verified maximum billable frames by request. Existing reservation and settlement gates remain in place.
- Added landscape animation composition to the existing FFmpeg renderer. The action test drives clip ranges and audio placements from a validated EDIT plan and confirmed event frames. Legacy portrait composition is kept on the existing path.
- Local FFmpeg and JVM verification uses `:backend:test --tests '*RealComposerFfmpegTest' --tests '*EditTimelineTest' --tests '*SupplierContractTest' --tests '*PaidOperationPolicyTest' :backend:bootJar`. Separate, isolated MariaDB runs passed `:backend:integrationTest --tests '*RealWorkerApprovalsIT' --tests '*PlanningExecutionIT.reviewedWorkerPlanningHandsOffToNarration'` and `:backend:integrationTest --tests '*LocalWorkerE2eIT'`.
- No production DB, paid calls or migration. Pending product work includes the new frozen request and channel profile, actual planning and Worker integration of action timing, stage-specific IFNOVA prompts, and a new animation-to-MYBOX acceptance test. Draft PR #43 tracks the partial implementation.

## 2026-12-14 · CHANNEL-PRODUCTION-ENGINE · IFNOVA 2D 프롬프트 원문 수령

- 기준 `7552d3e`, 브랜치 `feat/channel-production-engine`. 사용자가 제공한 채널 공통·IMAGE·VIDEO·EDIT·AUDIO·VISION과 NOVA 2D 캐릭터 문구를 [설정용 원문](docs/v2/channel-presets/ifnova-2d-prompts.json)에 보존했다. 장면 생성·개발 지시와 분리하고 캐릭터 문구는 별도 항목으로 유지했다.
- UTF-8 JSON 파싱, 일곱 원문의 입력 문자열 대조와 기존 채널 텍스트 길이 상한을 확인했다. 제품 테스트와 CI는 이 원문 수록 변경에서 실행하지 않았다. 채널 설정 revision, 캐릭터 자산, DB, 기존 요청 및 V8 전문가 원문 변경 없음.
- 이 파일은 신규 모드에 적재할 설정 원문이다. 현행 화면은 기획 단계의 채널 공통·DISCOVER·RESEARCH·SCRIPT·SCENES 지침을 적용하며, 행동 기반 제작과 IMAGE·VIDEO·EDIT·AUDIO·VISION 및 캐릭터 원문의 실행 연결은 미구현이다. 2D 승인 참조 이미지나 캐릭터 버전 ID는 이번 제공 범위에 포함되지 않았다. 다음은 신규 동결 계약과 행동 타임라인에 원문을 연결하는 작업이다.

## 2026-12-14 · CHANNEL-PRODUCTION-ENGINE · 기준선 검증 및 계약 제안

- 사용자 배정. 기준 `f7f71f8`(PR #42), 작업 브랜치 `feat/channel-production-engine`, 작업 트리 `C:/AI-Studio/app-channel-engine`. 제품 구현 착수 전 기존 TTS·Shorts 동결 계약 충돌 및 확인된 fal 규격을 DECISIONS.md에 기록했다. 첨부에서 지정한 신규 창작 프롬프트 원문은 제공되지 않았다.
- Java 21 `gradlew.bat :backend:test --tests '*ShotTimelineTest' --tests '*RealAttemptSuppliersTest' --tests '*WorkerStageAdoptionContractTest' --tests '*MyboxDeliveryTest' :backend:bootJar` 단위 27건 및 빌드 통과. 별도 임시 MariaDB 11.8(포트 3339)와 로컬 FFmpeg에서 `:backend:integrationTest --tests '*LocalWorkerE2eIT' :backend:bootJar` 2건 통과. 기존 낭독 기반 모의 Worker 제작·편집 및 MYBOX 경로 기준선 검증이다. 신규 무언극 모의 시험과 신규 변경 CI는 미실행이다.
- 변경 파일은 DECISIONS.md와 이 기록이며 신규 Flyway migration, 운영 DB 변경 및 유료 호출 없음. 다음 작업은 원문 확보 후 기존 요청을 보존하는 신규 동결 제작 모드와 무음 샷 타임라인 계약 연결이다. fal 공개 규격에서 확인하지 못한 프롬프트 제한과 과금 최대치는 SKU 등록 전에 확인한다.

## 2026-12-14 · V2-05C-BUDGET-CHANNEL · SCENES 후보 비용 재검증

- **IMPLEMENTED**. 사용자 배정, Codex, PR #42 작업 브랜치 `feat/v2-05c-budget-channel`, 수정 기준 `183948e`. 동일 요청·입력·정책의 저장 후보를 점수 내림차순, 동점이면 저장 순서로 검증한다. 기존 후보가 최신 단가·환율에서 한도를 넘거나 견적을 확인할 수 없으면 다음 후보를 검사한다. 후보 선택과 결과 채택은 현재 lease에서 검증을 통과한 동일 후보에만 적용한다.
- `WorkerStageAdoption`, `UserWorkerFlow`, `LocalWorkerHub`, `PlanningCandidates`에 정상 제출·저장 후보 복구 공통 선택 조건을 연결했다. `RealMediaWork`는 시도 기반 TTS 발송과 동일한 현재 SKU에서 가격을 구하고, 동결된 대본·낭독 스타일·요청 예산을 사용한다. 발송 시 예약·중복 방지, 기존 승인·해시·시도 한도는 유지한다.
- Windows Java 21에서 표적 단위 14건, 격리 MariaDB 11.8 통합 2건, bootJar 통과. 관련 테스트는 `WorkerStageAdoptionContractTest`, `RealAttemptSuppliersTest`, `UserWorkerFlowTest`, `RealWorkerApprovalsIT`, `PlanningExecutionIT.selectsAnEarlierScenesExchangeOnlyThroughTheCurrentLease`다. 단가·환율 상승, 견적 만료, 신규 후보 채택, 저장 후보 복구와 현재 lease를 검증했다. 실제 유료 호출·운영 DB 변경·새 migration 없음.
- 혼합 미디어 전환 및 기존 산출물 승계는 사용자 지시에 따라 범위에서 제외했다. 후속 검증은 PR #42 최신 HEAD의 CI와 별도 세션 독립 리뷰다.

## 2026-12-14 · V2-05C-BUDGET-CHANNEL · 제작비와 채널 프롬프트

- 상태 **부분 IMPLEMENTED**. Codex, 사용자 직접 배정. 기준 `2054e38`, 브랜치 `feat/v2-05c-budget-channel`, 별도 작업 트리 `C:/AI-Studio/app-budget-channel`.
- 제작 요청·비용 계약·V33: 기존 채널/콘텐츠 유형의 활성 설정을 영상당 한도로 동결한다. 기존 일간·월간 원장, 발송 permit, 정산·중복 방지를 유지한다. 동결 Worker 프롬프트에는 요청 당시 남은 기간 예산과 공급자 단가·가격 버전·환율이 포함된다. 새 REAL SCENES는 최소 첫 생성 예약액이 예산을 넘으면 채택하지 않고 기존 시도 제한을 적용한다. 확정 길이는 실제 TTS 측정 및 미디어 예약 게이트에서 검증한다.
- 채널 설정·UI: 공통 창작 지침 및 DISCOVER·RESEARCH·SCRIPT·SCENES별 추가/재정의를 채널 설정 revision에 저장한다. 기존 시스템·출력 계약과 IFNOVA 전문가 원문을 보존했다. IFNOVA 전략 미선택 채널은 NOVA 라이브러리 참조를 상속하지 않는다. 설정 후속 수정이 기존 요청의 저장 프로필이나 프롬프트 해시를 변경하지 않는 회귀를 검증했다. 로컬 Worker는 새 동결 지시문의 해시를 확인한 뒤 작성·검수 역할 지시문에 한 번만 삽입한다.
- 단가: Nano Banana 2 1K Text/Edit $0.08/장, Wan 2.6 I2V Flash 앱 예약 기준 720p $0.05/초(앱은 5·10초, 공급자 문서는 5·10·15초), Gemini 3.8 Flash TTS 표준 입력 $0.50·출력 $9.00/백만 토큰(2026-12-31까지). 과거 예약 환율 1,851.3원/USD 가정 시 5초 Wan+이미지 610.929원으로 4개는 2,443.716원, 5개는 3,054.645원이다. TTS와 재시도 비용은 별도이며 운영 환율로 간주하지 않는다.
- #8 읽기 전용 증거: 교환 22의 RESEARCH 결과 SHA, 교환 25의 SCRIPT 입력 내 RESEARCH SHA, 교환 25 대본 검수의 대본 SHA 및 교환 26~28의 SCENES 입력에 포함된 동일 대본 SHA를 확인했다. 현재 보관된 SCENES 검수본의 장면/샷은 6/8, 6/8, 8/8이다. TASKS/STATE 이력의 SCENES 3회 소진 판정과 V4 동결을 기준으로 기존 방식의 비파괴 재개는 불가하다. 사용자 제공 수치 17/39에 해당하는 교환은 이 PC 보관본에서 확인하지 못했다.
- Java 21 표적 단위 Gradle 테스트 42건, 격리 MariaDB 11.8 통합 19건, bootJar 통과. 앞선 실행에서 LocalWorkerE2eIT 2건 통과, migration 기대 개수 5건 수정 후 해당 모음 재검증 통과. 프런트 lint·typecheck·build, 페이지 테스트 31건, Edge 라이트 데스크톱과 다크 모바일 2건 통과.
- V33은 격리 테스트 DB에만 적용했다. 실제 유료 호출·운영 DB 변경·배포·게시 없음. 미완료는 v2-media-3의 이미지 단독/재사용/로컬 애니메이션 납품 경로와 SHA로 검증한 기존 RESEARCH·SCRIPT를 새 요청으로 승계하는 제품 흐름이다. 다음 검증은 작업 브랜치 CI와 별도 세션 독립 리뷰다.

## 2026-12-12 · PR #41 · V8-3 SELECT 호환성 수정

- Linux 통합 재실행의 실패 15건은 기존 프로필을 V8용 `RealMediaProfile`로 읽은 SELECT 회귀에서 파생됐다. 기존 프로필의 `subtitlesEnabled` 누락이 원시 boolean 역직렬화를 차단했다. SELECT는 시도 기반 파이프라인에서만 전문가 프로필을 읽으며, 종전 요청은 기존 선택 경로를 유지한다.
- 기존 실패 15건과 대본·장면 검증 및 SCENES 채택 경계 3건을 격리 MariaDB에서 재실행했다. 총 18건 통과, 실패·건너뜀 0건. 백엔드 bootJar 빌드 통과. 기존 단언, 프롬프트, DB migration 변경 없음.

## 2026-12-12 · V2-05C V8-3 · Java 검증과 AI 전문가 검수 분리

- 상태 **IMPLEMENTED**. Codex, `fix/v8-ai-validation-boundary`, 운영 기준 `cc3e6be`. 신규 V8 요청은 `ifnova-expert-prompts-8-3`를 동결한다. 기존 프롬프트 매니페스트, 검증 정책과 기존 데이터는 그대로 사용한다.
- DISCOVER는 전문가가 검수한 최종 후보와 구성 점수로 순위를 계산한다. RESEARCH의 질문·각도 단순 문구 일치, SCRIPT의 수치·가설·인과·근거 없는 표현·유사 대본 검사, SCENES·미디어 재검사의 새 숫자·실제 증거 표현·캐릭터 이름 추측은 신규 계약에서 제외했다. 기존 검수 프롬프트와 단계별 AI 호출을 사용하고 Java는 구조·참조·인용 무결성·명시적 위험·시간·비용·미디어 기술 조건을 검사한다. 기존 후보 채택·재시도·지출 정책을 유지한다. 관련 계약은 `docs/api/worker-v8/README.md`에 기록했다.
- Java 21 Gradle 표적 단위 테스트 98건 및 격리 MariaDB 통합 3건 통과(실패·skip 0). 통합은 이전 SCENES 후보의 현재 lease 승계 1건 및 로컬 FAKE Worker·FFmpeg 2건이다. `:backend:bootJar`, diff 검사와 gitleaks 통과.
- 집 PC #7 저장 수정본·RESEARCH·검수 해시를 대조하고 오프라인에서 82점 PASS를 재평가했다. 동결 V8-2는 차단 4건 및 BLOCKED, 신규 V8-3 규칙의 비교 실행은 차단 0건 및 APPROVED. #7 운영 행은 V8-2에 고정되어 있으며 실패 상태·기존 승인 경계를 보존하므로 현행 상태 전이로는 재개할 수 없다.
- 신규 migration·운영 배포·운영 DB 변경·AI/유료 호출 없음. 다음 단계는 PR CI와 독립 검토다.

## 2026-12-11 · V2-05C V8 · #12 SCRIPT_BLOCKED 수정

- 상태 **IMPLEMENTED**. Codex, `C:/AI-Studio/app-v8`, `fix/v8-script-contract`, 운영 병합 기준 `c657562`. 새 요청은 `ifnova-expert-prompts-8-2`를 동결한다. 기존 V8/V8-1 리소스와 요청 호환은 보존한다.
- 새 SCRIPT 작성 스키마에서 `estimatedDurationMs`를 제거했다. Worker가 Java 추정치를 내부 제작 계획 형식에 채운다. AI 입력에는 목표 시간과 계산된 길이 값이 노출되지 않는다. 새 계약의 대본 길이 규칙과 오차 차단을 제거하고, 실제 TTS 샘플 기준의 최종 Shorts 길이 제한·비용 검사를 유지했다.
- 사용자 승인 문구를 새 `script-author.md`, `script-review.md`에 반영하고 충돌하는 시간 및 필수 수정 문구를 교체했다. V8 점수·자동 수정 1회·후보 채택 조건, AI 전환, IMAGE/VIDEO/EDIT 점수 채택, MYBOX 경로를 유지한다.
- 새 SCRIPT 서버 검증에서 영어 복합 수치를 근거의 숫자와 같은 방식으로 정규화한다. 비수량 지시대명사와 근거 수치가 있는 제한된 가정의 생략 표현, 단순 허구 행동을 과학 단정으로 오판하던 사례를 보완했다. 새로운 수치와 검증되지 않은 과학적 결론은 차단한다.
- #12의 저장 입력·대본 해시를 대조해 오프라인 재검증했다. 최초본은 차단 9→3건, 수정본의 `DURATION_ESTIMATE_MISMATCH`는 새 계약에서 해소됐다. 수정본의 기존 검수 판정은 84점 `REVISE` 및 필수 수정 2건이므로 자동 채택할 근거가 없고, #12는 V8-1 동결 계약과 실패 기록을 유지해 새 계약으로 직접 재개할 수 없다.
- Java 21 `gradlew.bat :backend:test --tests '*ScriptReviewTest' --tests '*WorkerV8PlanningTest' --tests '*ContentStrategyPromptTest' --tests '*WorkerStageAdoptionContractTest' --tests '*SubscriptionCliTest' --tests '*ShotTimelineTest' :backend:bootJar` 관련 단위 73건 통과. 추가 과학 오탐 수정 뒤 `gradlew.bat :backend:test --tests '*ScriptReviewTest' :backend:bootJar` 27건 통과. 점수 기반 미디어 후보 통합 테스트는 V8-1과 V8-2를 모두 검증하도록 구성했다. 최신 HEAD 검사 결과는 Draft PR의 Checks 참조.
- 변경 범위는 Worker·프롬프트 매니페스트·대본 검증·V8 점수 정책 버전 분기와 관련 회귀 테스트 및 계약 문서다. 신규 DB migration, 운영 적용, AI 재호출 및 실제 유료 호출 없음. 다음 단계는 리뷰 후 제품 배포와 신규 요청이다.

## 2026-12-11 · V2-05C V8 · PR #39 독립 리뷰 HIGH 3건 수정

- 상태 **IMPLEMENTED**. Codex, `C:/AI-Studio/app-v8`, `feat/v2-05c-v8-automation`, 기준 `cc9cab7`. 이 항목이 포함된 커밋이 수정 인수점이다.
- `EditTasks`와 `LocalWorkerHub`는 EDIT 대기열을 나눠 조회하고 각 REAL 작업을 제시하기 전에 요청에 적용되는 승인과 준비 상태를 검사한다. 전역 OFF·만료일 NULL의 V8 요청은 유효한 요청별 승인으로 진행한다. 기존 전역 승인 요청도 기존 권한 검사를 거친다.
- `LocalWorkerMapper`는 동일 EDIT 실행·revision의 저장된 후보가 확인된 `PUBLISHED` 상태를 재시작 미확인 판정에서 제외한다. 다음 시도는 같은 입력·revision에서 진행하고 최고점의 원본 검수를 유지한다.
- `LocalWorkerHub`는 REAL DISCOVER·RESEARCH·SCRIPT의 작성·검수 엔진 가용성을 lease 획득과 시도 증가 전에 확인한다.
- 격리 MariaDB에서 `gradlew.bat :backend:integrationTest --tests '*RealWorkerApprovalsIT' --tests '*LocalWorkerFailureIT' :backend:bootJar` 성공(6건, 실패·건너뜀 0). REAL 승인 작업의 전역 OFF, 안전 검사 미충족, 저점 후보 저장 후 재시작, 양쪽 엔진 중단·복구를 재현했다. 엔진 전환 테스트의 `claimable` 호출 규약도 갱신했다. 전체 로컬 테스트 및 ProductMediaIT 미실행. 변경분 비밀정보 검사 통과.
- 신규 migration과 운영 DB 적용 없음. 전문가 프롬프트 변경·실제 제작·유료 호출·운영 배포·PR 병합 없음. 최신 HEAD 결과는 [PR Checks](https://github.com/Hjinsu/ai-studio/pull/39/checks)에서 확인한다. 다음 단계는 수정분 독립 재검토 및 사용자 최종 승인이다.

## 2026-12-11 · V2-05C V8 · SCENES·EDIT 자동 채택 및 MYBOX 모의 종단 간 검증

- 상태 **IMPLEMENTED**. Codex, `C:/AI-Studio/app-v8`, `feat/v2-05c-v8-automation`, 기준 `9bcee4e`, [Draft PR #39](https://github.com/Hjinsu/ai-studio/pull/39). 이 항목이 포함된 커밋이 회사 PC 구현 인수점이다.
- `LocalWorkerHub`, `PlanningCandidates`, `UserWorkerFlow`, `WorkerStageAdoption`, `ManualWorkerExchange`와 mapper, `EditTasks`에서 SCENES·EDIT의 검증된 결과를 저장하고, 기존 재시도 범위 내 80점 목표를 적용한다. 목표 도달 또는 한도 소진 시 최고점(동점이면 최초 저장)을 채택한다. SCENES는 현재 lease의 최종 결정이 원본 교환을 참조하고, EDIT는 동일 revision 안에서 선택된 계획 원문 해시와 PASS 검수 실행을 렌더에 연결한다.
- `V32__v8_planning_candidates.sql`과 DB 권한 템플릿에서 원본 검수와 현재 채택 실행의 연결을 추가했다. SCENES의 이전 교환은 현재 lease·입력·선택·결과 해시를 대조하는 추가 조건을 충족해야 한다. 기존 migration 파일과 전문가 프롬프트 변경 없음. V32는 격리 MariaDB에만 적용했다.
- `LocalWorkerE2eIT`, 모의 FINAL Vision·MYBOX 도우미, `MyboxDeliveryTest`에서 소재 발굴부터 동일 요청의 FFmpeg 합성 MP4와 모의 MYBOX 저장까지 확인했다. 운영 형식 모의 Vision은 같은 영상 해시의 샘플 입력으로 응답한다. 실제 MYBOX 전송 없이 중복 실행 시 한 번만 전달하는지 검증했다.
- Java 21 `gradlew.bat :backend:test :backend:integrationTest :backend:bootJar`의 전체 단위 686건 중 682 통과·4 건너뜀. 초기 전체 통합 412건 중 404 통과·7 실패·1 건너뜀. 6건은 V32 기대값 및 SCENES 참조 회귀 검증을 수정했고, 1건은 구형 `ProductMediaIT` 초기화에 필요한 별도 V2-04 미디어 fixture가 회사 PC에 없어 발생했다.
- 최종 수정 뒤 `gradlew.bat :backend:test --tests '*MigrationConventionTest' :backend:integrationTest --tests '*DatabaseUpgradeIT' --tests '*DatabaseBootstrapIT' --tests '*ContentUpgradeIT' --tests '*PlanningExecutionIT.selectsAnEarlierScenesExchangeOnlyThroughTheCurrentLease' --tests '*RealWorkerApprovalsIT' --tests '*LocalWorkerE2eIT' :backend:bootJar` 성공. 격리 MariaDB 통합 19건 통과. 변경분 비밀정보 검사와 diff 검사 통과.
- 최신 CI는 [PR Checks](https://github.com/Hjinsu/ai-studio/pull/39/checks)에서 해당 커밋 기준으로 확인한다. 다음 단계는 별도 세션 독립 리뷰와 사용자 최종 승인이다. 운영 DB 변경·실제 제작·유료 호출·공개 게시·배포·PR 병합 없음.

## 2026-12-11 · V2-05C V8 · 회사 PC 인수 및 Windows CI 수정

- 상태 **부분 구현**. Codex. Draft PR #39의 원격 HEAD `9bcee4e`, `feat/v2-05c-v8-automation`. 깨끗한 `C:/AI-Studio/app-v8`을 `05ffe33`에서 fast-forward했다. 기존 운영 worktree의 로컬 변경을 보존했다.
- 기준 HEAD CI는 7개 중 6개 성공. Windows 백엔드의 `MyboxDeliveryTest`가 임시 경로의 미디어 저장소 검증에서 IOException으로 실패했다. 테스트의 `WorkspaceMediaStore`와 `MyboxDelivery` 양쪽에 같은 실제 경로를 전달했다.
- Java 21 `gradlew.bat :backend:test --tests '*MyboxDeliveryTest'` 성공(2건). 수정본 원격 CI 및 전체 최종 테스트는 미실행. 신규 migration 없음. 운영 DB 접근, 실제 제작 및 외부 공급자 호출 없음.
- SCENES의 현재 lease·시도 제한과 EDIT의 현재 revision·검수 해시 제한을 유지하면서 이전 후보를 채택하려면 별도의 원본 참조가 필요하다. 제안을 DECISIONS.md에 남겼다. 승인 후 SCENES·EDIT 후보 저장 및 선택과 회귀 테스트를 구현하고, 운영 형식 모의 Vision과 모의 MYBOX를 한 제작 요청에 연결해 검증한 뒤 전체 테스트와 최신 HEAD CI를 확인한다.
- 이 인수 변경은 worktree에 보존했다. 요청에서 커밋·푸시 시점을 작업 완료 또는 사용량 소진으로 지정했다.

## 2026-12-11 · V2-05C V8 · IMAGE·VIDEO 점수 기반 재생성과 채택

- 상태 **부분 구현**. 기준 `138f502`, Draft PR #39, `feat/v2-05c-v8-automation`, 작업 트리 `C:/AI-Studio/app-v8`. 앞 세션의 계약 전환과 모의 MYBOX 전송 테스트 변경을 보존했다.
- `VisionTasks`는 채택된 결과 및 입력 해시와 일치하는 서버 감사 근거에서 점수를 읽는다. `EffectAttemptService`와 `EffectAttemptMapper`는 V8 개정 프로필의 PASS 판정에 점수와 증거를 붙이고, 80점 미만 PASS에 기존 QUALITY_RETRY 한도 및 예약 검사를 적용한다. 판정 자체를 REJECT로 바꾸지 않는다.
- `AttemptMediaWork`는 80점 이상 PASS를 채택한다. 더 생성할 수 없을 때 같은 요청·단계·입력 세대·입력 해시·현재 검수 정책에서 정산 및 적용된 PASS 중 최고점, 동점이면 최초 시도를 채택한다. 재사용한 후보의 파일을 다시 검사하고 저장 검수 근거를 불러오므로 후보 선택을 위한 추가 Vision 호출은 없다. 적용할 후보가 없으면 기존 불확실성 격리를 보존하면서 V8의 한도 소진 단계는 실패로 기록한다. 점수 자체가 없는 PASS는 기존 채택 동작을 쓴다.
- 격리 MariaDB 대상 `EffectAttemptIT` 및 `RealWorkerApprovalsIT` 24건 통과. 마지막 적용 상태 필터 반영 뒤 V8 동점·시도 한도·정산 테스트 1건 재실행 통과. `AttemptMediaWork`, `VisionTasks`, `WorkerQualityReview`, `MyboxDelivery`, `UserWorkerFlow` 대상 단위 테스트 및 bootJar 통과. 새 migration 없음. 최신 커밋 CI는 푸시 후 확인한다.
- 다음 작업은 SCENES 및 EDIT의 채택 전 후보 저장·점수순 선택, 적용 대상과 유효성 증명 연결이다. 단일 요청의 소재 발굴부터 MYBOX까지 모의 검증은 남았다. 운영 DB 변경, 실제 제작·유료 호출·운영 배포·PR 병합 없음.


## V2-05C V8 · 실패한 계획 단계 계약 전환 및 MYBOX 모의 전달

- 상태 **부분 구현**. 기준 `138f502`, Draft PR #39, `feat/v2-05c-v8-automation`, `C:/AI-Studio/app-v8`. 세 항목 완료 후 커밋·푸시하라는 지시에 따라 이번 변경은 로컬에 보존했다.
- `LocalWorkerHub`, `LocalWorkerMapper`, `RealWorkerApprovals`, `UserWorkerFlow`, `WorkerInstructions`는 종료가 확인된 계획 CLI 실패에 대해 동일 단계의 다음 시도에 한해 V8에서 V8-1로 전환한다. 감사 이벤트를 요청·단계·실패 시도·프로필 해시에 묶으며 동일 실패를 중복 기록하지 않는다. 동결된 전체 프로필, 완료 단계, 산출물, 기존 시도 및 원장은 수정하지 않는다. 이전 계약이 없거나 다음 계약이 없으면 기존 복구를 따른다.
- `MyboxDeliveryTest`에서 운영의 요청/승인/영상 해시 대조 및 저장 스케줄러를 그대로 사용하고 DB 응답과 MYBOX 클라이언트를 모의했다. 같은 요청을 두 차례 처리해 정확한 영상 바이트가 한 번만 업로드되는지 검증했다. 기존 소재 발굴부터 모의 영상 제작 테스트와 이번 전달 테스트는 별도다.
- Java 21 `gradlew.bat :backend:test --tests '*MyboxDeliveryTest' --tests '*UserWorkerFlowTest' :backend:integrationTest --tests '*RealWorkerApprovalsIT'` 성공. 신규 감사 증거의 동일 단계·다음 시도·멱등 및 프로필 해시 보존을 임시 MariaDB에서 검증했다. 대상 bootJar 성공. 신규 migration, 운영 DB 변경 및 실제 제작·유료 호출·MYBOX 외부 통신·PR 병합·운영 배포 없음.
- 다음 구현은 점수 목표 아래의 PASS 후보를 기존 REJECT 판정과 구분하고, 나중에 채택할 수 있도록 결과·검수·비용 참조를 저장하는 것이다. 현행 발송/시도 계약을 확대해야 하는 지점은 DECISIONS.md에 남겼다. 전환이 가능한 다음 계약이 없는 단계와, 운영 형식 모의 Vision부터 MYBOX까지 단일 요청 검증도 남았다.


## 2026-12-10 · V2-05C V8 · 요청별 자동 정책, 서버 품질 기록, 재시작 재생

- 상태 **부분 구현**, 담당 Codex. 기준 `d15d327`, 브랜치 `feat/v2-05c-v8-automation`, Draft PR #39, 작업 트리 `C:/AI-Studio/app-v8`.
- `RealWorkerApprovals`는 V8 개정 신규 요청에서 V8 프롬프트와 자동 기동 검사 설정이 모두 켜져 있으면 전역 L1/L2 수동 전환과 기동 확인을 거치지 않고 등록·준비 증거·설치 환경·엔진별 구독 및 CLI 근거로 요청별 실행 정책을 계산한다. 만료·증거 불일치·엔진 미준비 시 실행을 차단한다. 기존 예산 및 정산 계약을 재사용한다.
- `SubscriptionCli`와 `LocalWorkerMain`은 실제 제출할 결과 해시와 점수 근거를 교환 폴더에 전달한다. `LocalWorkerHub`는 채택 시 결과 해시를 대조하고 점수·근거를 다시 계산한 뒤 교환 ID 및 시도 정보와 함께 감사 원장에 저장한다. Vision의 정상 판정 계약, EDIT 필수 검사, SCENES의 기존 서버 검증을 사용한다.
- 재시작 시 V8의 종료 확인된 EDIT·Vision 파일을 기존 승인과 채택 경계로 재생한다. 불완전 파일과 종료 미확인 실행은 기존 격리 정책에 따라 처리한다. DB migration이나 전문가 프롬프트 변경 없음.
- 검증. Java 21 전체 단위 685건 중 673 통과·12 건너뜀. 격리 MariaDB에서 `RealWorkerApprovalsIT`, `AttemptProductionE2eIT`, `LocalWorkerE2eIT` 6건 통과. FFmpeg 경로를 지정해 모의 공급자 제작 결과를 렌더하고 재생 가능성을 테스트했다. 엔진 전환 통합 테스트도 이전 대상 실행에서 통과했다. 이후 기동 복구 예외 처리 수정분 대상 단위 테스트와 bootJar 통과. CI와 별도 독립 리뷰는 최신 PR HEAD 기준으로 확인해야 한다.
- 다음 구현은 SCENES·이미지·영상·EDIT의 유효 후보 이력과 대상 해시를 연결하여 점수순 채택 및 80점 목표 정책을 적용하는 것이다. 실패 단계 계약 버전 이력과 안전한 전환, MYBOX까지의 무인 종단 간 검증이 남았다. 운영 DB·JAR 접근, 실제 제작·유료 호출·운영 배포·PR 병합 없음.


## 2026-12-10 · V2-05C V8 · Vision 전환과 품질 점수 봉투

- 상태 **부분 구현**, 담당 Codex. 기준 `9f62ae1`, Draft PR #39 브랜치 `feat/v2-05c-v8-automation`, 작업 트리 `C:/AI-Studio/app-v8`.
- V8 개정 팩 `ifnova-expert-prompts-8-1`의 공통 문장만 사용자 원문으로 교체했다. 매니페스트는 변경한 공통 문구와 기존 15개 자산의 해시를 묶는다. 새 요청은 개정 팩을 동결하고, 기존 V8 이하 요청은 원래 계약을 사용한다. 개정 팩의 Vision은 기존 Claude/Codex 전환을 복원했다.
- `WorkerQualityReview`와 `SubscriptionCli`에 기존 결과와 항목별 점수·근거를 함께 받는 구조화 봉투를 추가했다. Java가 관찰 가능 배점으로 정규화한다. 원 응답과 점수 근거는 Worker 응답 보존 경로에 기록하고 서버 검증기는 원래 결과를 검사한다. 추가 AI 호출·신규 migration 없음.
- Java 21 대상 테스트 41건과 bootJar 성공. 실제 구독 CLI 및 MYBOX 전체 경로는 미검증이다. 운영 DB 접근·실제 제작·유료 호출·운영 배포 없음.
- 남은 범위는 점수 근거를 서버의 후보 이력에 영속화하고 필수 검사를 통과한 후보 중 최고점을 선택하는 경로, L1/L2 증거 자동 발급, 실패 단계 계약 버전 전환 및 MYBOX까지의 검증이다. 기존 불명 실행/청구 격리와 원장 보존을 유지한다.


## 2026-12-10 · V2-05C V8 · 전문가 원문 및 구조화 출력 연결

- 상태 **부분 구현**, 담당 Codex. 브랜치 `feat/v2-05c-v8-automation`, 기준 커밋 `3bf3dce`, Draft PR #39. 작업 트리 `C:/AI-Studio/app-v8`.
- `IFNOVA_V8_EXPERT_PROMPTS.md`에서 공통·역할 13종·TTS 2종을 추출했다. 16개 원문 섹션의 문자를 대조했고, Markdown 섹션 경계의 빈 줄과 줄바꿈 형식만 정규화했다. 원본 입력 파일은 로컬에 보존했다. 배포 자산은 `backend/src/main/resources/worker/instructions/ifnova-expert-prompts-8/` 및 고정 매니페스트 SHA-256 `9ea781a5ce86f989a7762ef8cc125f2789ce9318773d7bb7614c7bdc8dd53c34`다.
- 전문가 팩·신규 IFNOVA 요청 동결·TTS·Worker의 계획/편집/Vision 경로를 연결했다. 활성화는 `ai-studio.production.worker.v8-prompts=true`, 조사 근거 수집과 구조화 출력 설정을 요구한다. V8의 SCENES와 SCRIPT 검수만 신규 스키마를 사용한다. 이전 Skill 전문 대신 서버 기술 규칙을 제공하며 V7 이전 팩·Skill 원본·라이선스는 보존했다.
- Vision 공통 원문의 도구 호출 금지와 Claude Vision의 Read 요구가 충돌한다. V8 Vision은 직접 이미지 첨부가 가능한 Codex로 제한했다. 각 단계의 100점 배점은 `docs/api/worker-v8/README.md`에 기록했다. 현재 SCENES 원문은 검수 필드 추가를 금지하며 EDIT·Vision은 기존 검사 키를 강제하므로 동일 호출의 점수·근거를 담을 별도 봉투 계약을 확정해야 한다. 기존 스키마나 역할 원문을 변경하지 않았다.
- Java 21 전체 단위 테스트 683건 중 671 통과·12 건너뜀. 이후 V8 Vision 라우팅 수정분의 SubscriptionCli·RealCliGate 대상 테스트 26건과 bootJar 성공. 실제 구독 CLI·MYBOX 및 전체 통합 테스트는 이번 변경에서 미실시. staged gitleaks와 git diff --check 통과.
- 기존 AUTO 소재 선택과 조건부 MYBOX 예약 전송 경로를 확인했다. L1/L2 증거 자동 발급, 실패 단계 계약 버전 전환, 대본 외 순위 및 MYBOX까지의 전체 검증은 미완료다. 새 migration은 없으며 V31 운영 적용도 없다. 실제 제작·유료 호출·운영 배포 및 운영 DB 접근 없음.


## 2026-12-10 · V2-05C V8 · 기동 자동 검사 및 PR 갱신

- 상태 **부분 구현**, 담당 Codex, `feat/v2-05c-v8-automation`, Draft PR #39. 기준 HEAD `05ffe33`, 작업 트리 `C:/AI-Studio/app-v8`.
- `OperatingWorkerApproval`, `RealWorkerApprovals`, `LocalWorkerHub`에 V8 기동 자동 검사를 연결했다. 기본값 OFF인 `ai-studio.local-worker.v8-automatic-boot-check` 설정이 필요하다. 검증된 V8 요청과 활성 L2 정책에만 적용되며, 등록된 준비 증거 문서·설치 식별자·보호된 PC 활성화 정보·환경 지문·구독 검사·고정 실행 파일이 모두 일치해야 한다. 기존 수동 확인 상태는 별도로 관리한다. 승인된 V8 원문 팩이 아직 없어 실제 V8 요청으로 이 경로를 활성화할 수 없다.
- 후보 확인 결과. SCENES는 최종 장면 구조의 서버 검증을, 이미지·영상은 Vision PASS/REJECT/UNCERTAIN 및 기존 비용·재생성 한도를, EDIT는 PASS/REVISE/BLOCK을 사용한다. 이미지·영상 및 편집은 통과한 첫 결과를 채택할 수 있다. 현재 계약으로는 통과한 후보들의 순위를 판단할 수 없다. 비교 가능 점수, 후보의 소속 증거 및 원장·파일 보존과 양립하는 채택 규칙 확정이 필요하다.
- 남은 범위는 L1/L2 승인에 대응할 증거 발급·무효화 규칙, 실패 단계 버전 전환 및 재시도 소진 처리, 각 산출물의 후보 순위 계약, V8 원문 등록이다. 종료 미확인과 미정산 효과의 기존 격리 규칙을 유지한다. 업로드만 수동인 흐름은 미완료다.
- 이번 변경 검증은 Java 21 `gradlew.bat :backend:test --tests '*RealCliGateTest' --tests '*WorkerV8PlanningTest' :backend:bootJar` 8건 통과와 JAR 빌드 성공이다. 새 기동 경로의 V8 팩 통합 검증과 실제 구독 CLI 검증은 미실시다. 이전 변경의 통합 테스트 결과는 아래 항목에 보존했다. 신규 DB migration은 직전 작업의 V31뿐이며 운영 적용 없음.
- 실제 제작·유료 호출·운영 배포 없음. 운영 DB 및 기존 산출물 접근 없음.


## 2026-12-10 · V2-05C V8 · Worker 계약과 대본 후보 선택

- 상태 **부분 구현**, 담당 Codex. `C:/AI-Studio/app-v8`, `feat/v2-05c-v8-automation`, PR #39 원격 HEAD `05ffe33`. 이번 변경은 로컬 작업 트리에 있다.
- `SubscriptionCli`와 `WorkerV8Planning`에서 V8 동결 계약용 SCENES·SCRIPT 검수 스키마와 기존 Worker 봉투 조립을 연결했다. SCENES 작성 답변은 단일 목록으로 검수에 전달하고 최종 답변은 `SpecScenes`로 조립한다. SCRIPT 검수는 항목 점수·판정·필수 수정·선택 권고를 받고 Java가 합계·해시·엔진·정책을 결합한다. `docs/api/worker-v8/`에서 JSON Schema와 조립 규칙을 제공한다.
- `WorkerStageAdoption`, `ScriptApprovalService`, `ScriptApprovalMapper`, `ScriptVerdict`에 SCRIPT 수정 최대 1회 및 유효 후보 최고점 채택을 연결했다. 서버가 선택한 후보를 다시 검증하고 원래 Worker 교환과 승인 해시를 연결한다. 원래 판정과 후보는 보존한다. 유효 후보가 없는 대본은 실패로 끝난다. 새 migration V31은 V8의 이전 후보를 자동 선택 증거와 함께 승인할 때만 전이를 추가한다.
- `RealWorkerApprovals`는 검증된 V8 프로필의 신규 계획 단계에 기존 실패 한도 1을 부여한다. 확인된 실패만 이 경로에서 충당한다. 종료 미확인, 미정산, 공급자 결과 불명은 기존 격리 규칙을 따른다.
- 다음 작업은 ChatGPT의 13개 역할 원문과 매니페스트 수신 후 V8 프로필 동결 경로를 연결하고 나머지 단계 계약 및 검수를 확정하는 것이다. 기존 승인 절차에 대응할 자동 증거와 실패 단계 계약 버전 전환 이력이 필요하다. 해당 부분은 `DECISIONS.md`에 기록했다. 업로드만 수동으로 남는 전체 흐름은 미완료다.
- Java 21 `gradlew.bat :backend:test :backend:integrationTest :backend:bootJar` 실행. 단위 680건 중 668 통과·12 건너뜀, bootJar 성공. 격리 MariaDB 통합 Gradle 집계 411건 중 403 통과·7 건너뜀·1 실패(V5 이력 기대값). 기대값을 V31에 맞춘 뒤 새 임시 MariaDB에서 `:backend:integrationTest --tests '*ContentUpgradeIT'` 재실행 성공. V31은 임시 MariaDB에만 적용했고 테스트 서버는 종료했다. 변경 범위 gitleaks와 git diff --check 통과.
- 운영 DB·기존 제작 요청·산출물 접근 없음. 실제 제작·유료 호출·운영 배포 없음. 실제 구독 CLI·CI·독립 리뷰 미실시.


## 2026-12-10 · V2-05C V8 · SCENES 단일 출력 형식

- 상태 **부분 구현**, 담당 Codex. Draft PR #39의 원격 브랜치 `feat/v2-05c-v8-automation`(코드 기준 `5aed09f`, 인수인계 HEAD `05ffe33`)에서 `C:/AI-Studio/app-v8`을 별도 worktree로 만들었다. 변경은 이 작업 트리에 있다.
- `WorkerScenesAnswer.java`와 `WorkerOutputContract.java`에 단일 SCENES 구조와 기존 `SpecScenes` 조립을 추가했다. 장면·샷 ID, 장면 순서, 대본 해시, 낭독·자막을 Java에서 만들고, 승인 대본 길이를 기존 SpeechTiming의 비율로 장면에 배분한다. 썸네일은 답변 내 1부터 시작하는 샷 순번으로 지정한다. 기존 서버 검증기는 그대로이며 V8 변환은 Worker 실행 경로 연결 전이다.
- `WorkerScenesAnswerTest.java`는 산출물 조립, 기존 ProductionSpec 검사 통과, 외부 해시와 알 수 없는 참조 거부를 검증했다. Java 21 `gradlew.bat :backend:test :backend:bootJar` 성공, 총 677건 중 665 통과·12 건너뜀·실패 0. 변경 코드 경로 gitleaks 및 git diff --check 통과. 이번 변경의 통합 테스트·CI·독립 리뷰·실제 구독 CLI 검증은 미실시다.
- 신규 Flyway migration 및 DB 적용 없음. 운영 DB·기존 요청·산출물 접근 없음. 실제 제작 및 유료 호출, 운영 배포 없음.
- 다음 작업은 검수의 판정·점수·수정 지시 및 나머지 단계의 간소화된 출력 계약을 확정하고, ChatGPT가 공급하는 13개 역할 원문을 별도 V8 자산으로 연결하는 것이다. 이후 기존 Worker 적용 경로에서 의미 검증을 거쳐 후보 보존·채택(대본 자동 수정 최대 1회)을 구현한다. 승인 경계와 실패 단계 버전 전환은 DECISIONS.md의 자동 검사 제안을 확정한 후 연결한다.


## 2026-12-10 · V2-05C V8 · 집 PC 인수인계

- 상태 **부분 구현**. 작업 브랜치 `feat/v2-05c-v8-automation`, 운영 기준 `28c7fb2`, 제품 코드 커밋 `5aed09f`, [초안 PR #39](https://github.com/Hjinsu/ai-studio/pull/39). 회사 PC 격리 작업 트리는 `C:/AI-Studio/app-v8`이다.
- 완료: 기존 DISCOVER·RESEARCH·SCRIPT·SCENES·EDIT·Vision 형식의 JSON Schema를 Java에서 생성하고 Claude `--json-schema`와 Codex `--output-schema`에 연결했다. V7 계약에서 명시적으로 켜는 옵션이며 기본값은 OFF다. 기존 응답 원본 보존, 정규화, 서버 검증과 요청의 동결 버전을 유지했다.
- 검증: 코드 커밋 `5aed09f`의 대상 단위 테스트 54건과 격리 `:backend:bootJar` 빌드가 성공했고, [CI 7/7](https://github.com/Hjinsu/ai-studio/actions/runs/48499519667)을 확인했다. 이번 문서 전용 인수인계에서는 테스트와 CI를 실행하지 않는다. 실제 구독 CLI의 스키마 수용과 모델 출력은 미검증이다. 새 migration과 운영 적용은 없다.
- 회사 PC의 V7 프롬프트 추출본과 #11 SCENES 원본은 별도 작업 트리 `C:/AI-Studio/app/docs/reports/`의 미추적 파일이다. Git으로 동기화되지 않는다. 필요할 때 승인된 경로로 옮긴다. #11 원본은 문자 위치 23,493에서 파싱에 실패했으며, 기존 요청·결과·비용 기록은 보존했다.

집 PC 작업 순서

1. `git fetch origin`으로 동기화하고 `origin/feat/v2-05c-v8-automation`에서 작업 브랜치와 이 문서를 확인한다. 기존 작업이 있는 경우 별도 worktree를 사용한다.
2. V8 단계별 출력 스키마를 확정한다. SCENES 단일 구조, 검수의 판정·점수·수정 지시, ID·해시·시간·출처 등 Java 조립을 연결하고 기존 의미 검증을 유지한다.
3. ChatGPT가 작성한 13개 역할 원문을 기술 스키마와 분리해 V8로 연결한다. 기존 동결 프롬프트와 Skill 원본·라이선스를 보존한다.
4. 필수 검증을 통과한 후보와 점수를 보존하고, 목표 달성 시 채택하거나 한도 소진 시 유효 최고점 후보를 채택한다. 자동 대본 수정은 최대 1회다. 유효 후보가 없으면 실패 처리한다.
5. L1/L2·기동 확인·수동 승인과 재시도 흐름을 자동 안전 검사와 복구로 교체한다. 실패 단계만 버전을 전환할 수 있도록 이력을 남기고 성공 단계·기존 산출물·원장·예약을 보존한다.
6. 변경분 회귀 테스트와 필수 CI·독립 리뷰를 진행한다. 실제 CLI 검증은 별도 승인 전까지 미검증으로 기록한다.

## 2026-12-10 · V2-05C V8 · 구조화 출력 호환성 작업

- 상태 **부분 구현**. 운영 기준 `28c7fb2`, 격리 작업 트리 `C:/AI-Studio/app-v8`, 브랜치 `feat/v2-05c-v8-automation`. 별도 PR #38의 진단 문구 변경은 이 브랜치에 포함하지 않았다.
- `WorkerOutputContract`에서 현행 DISCOVER·RESEARCH·SCRIPT·SCENES의 구조를 생성한다. `SubscriptionCli`는 실험 옵션 `ai-studio.local-worker.cli.structured-output=true`와 V7 계약이 함께 선택된 경우 Claude에는 `--json-schema`, Codex에는 작업 디렉터리의 고정 파일과 `--output-schema`를 전달한다. EDIT 및 Vision도 기존 타입과 검사 목록으로 스키마를 구성한다. 옵션 기본값은 OFF다. 원본 보존 및 서버 의미 검증은 기존 경로를 사용한다.
- Java 21 `:backend:test --tests '*SubscriptionCliTest' --tests '*WorkerOutputContractTest' --tests '*AiJsonTest' :backend:bootJar` 성공, 54건 통과. 빌드는 격리 작업 트리에서 실행했다. CLI의 실제 스키마 지원과 모델 출력은 미검증이다.
- #11 원본은 저장소 밖 작업 트리 변경으로 보존한다. 원문 23,493자 위치에서 JSON 파싱에 실패했다. 재처리로 채택하지 않았으며 요청·시도·산출물·DB·비용을 변경하지 않았다. 신규 migration 및 운영 적용 없음.
- 남은 범위는 V8의 간결한 단계별 스키마 및 Java 변환, 13개 역할의 승인 원문 연결, 후보·점수 보존과 자동 채택, 운영 승인 및 재시도 흐름 교체, 버전 이력과 단계 재개다. V8 원문 도착 전 V7 및 기존 동결 요청에서 해당 새 동작을 활성화하지 않는다.

## 2026-12-10 오후 · CLI 응답 JSON 처리·원본 보존·프롬프트 v7 (브랜치 `fix/v2-05c-cli-json-output`)

- 배경: 요청 #11(v6, 비용 0) RESEARCH가 Claude 출력 형식 때문에 2회 실패. 1차(14:31~14:36)는 JSON 대신 도구 호출 흉내 텍스트(`<invoke …>`, 34,790자), 2차(14:38~14:40)는 ```json 코드 블록으로 감싼 결과(22,217자)를 당시 단일 래퍼 규칙이 읽지 못함. 두 번 모두 Codex 검수는 취소. 단계 시도 2/3 사용, 마지막 1회는 사용자 승인 대기로 보존.
- 사용자 승인(근본 수정): 구조화 출력 확인, 공통 JSON 처리, 원본 보존·재처리, 수동 실행 지침 제거(신규 버전). #11·마지막 시도 보존, 신규 요청·AI 시험 호출·유료 호출·DB 강제 변경 금지.
- 구조화 출력: 설치본 Claude CLI 2.1.337 `--json-schema`, Codex CLI 0.172.0 `exec --output-schema`(도움말로만 확인). 단계별 JSON Schema 생성·적용은 실제 CLI 호출 없이 검증할 수 없어 이번 변경에 넣지 않았다(사용자 결정 필요).
- 공통 JSON 처리(`localworker/AiJson`, `SubscriptionCli`의 Claude·Codex 출력 모두): JSON 인식 스캔+엄격 파싱으로 최상위 객체를 찾는다. 정확히 1개만 사용, 0개·2개 이상·빈 객체·중복 키·JSON 배열·객체 밖 도구 호출 표기는 거부. 코드 블록·앞뒤 설명·문자열 안 백틱 처리. 내용 수정·보충 없음. 찾은 객체는 서버와 같은 `CanonicalJson`으로 정규화(소수 등 정규화 불가 값은 원문 그대로, 서버가 판단). 서버 스키마·필수 필드·해시·근거·비용 검증 불변.
- 원본 보존: Worker가 CLI 표준 출력을 읽기 전에 `<exchange-root>/workerAnswers/<요청>-<job>-<attempt>-<epoch>-<역할>-<엔진>-<시각>-<해시12>.txt`로 보존(원자적 기록, 덮어쓰기 없음, 실패해도 실행은 계속). `SubscriptionCli.read`로 AI 재호출 없이 다시 읽을 수 있다.
- 프롬프트 `ifnova-expert-prompts-7`: 역할·계약·Skill 원문은 v6과 동일(같은 매니페스트·Skill 팩), 출력 계약에서 수동 실행 문장("결과 JSON은 읽기 쉬운 형식으로 저장해도 된다. 봉투는 … worker-envelope.ps1로 만든다. payload를 손으로 봉투에 붙여 넣지 않는다.")만 제거(SCENES 계약 포함). 신규 요청부터 v7, v6 이하 동결 요청은 바이트 불변.
- #11 재처리: 불가. 두 실패 응답 원문이 남아 있지 않음(Claude CLI `--no-session-persistence`, 당시 Worker는 응답을 저장하지 않음, 로그에는 앞뒤 일부 1,330자만). 마지막 재시도는 배포 후 사용자가 직접 실행한다. 배포 후에는 새 파서가 적용되고 응답 원본이 보존된다(동결 프롬프트는 v6 그대로).
- 테스트: 백엔드 단위 673(실패 0, 건너뜀 12; 신규 `AiJsonTest` 7건, `SubscriptionCliTest.everyAnswerIsKeptBeforeItIsReadAndCanBeReadAgain`, `ExpertPromptsTest.versionSevenOnlyLeavesTheManualRunLinesOutOfTheOutputContract`, `WorkerOutputContractTest.theAutomatedContractDropsOnlyTheManualRunLines`; 기존 코드 블록 테스트는 새 규칙으로 갱신, Vision 라우팅 테스트의 가짜 응답 `{}`는 빈 객체 거부에 맞춰 실제 형태로 변경). 통합(임시 MariaDB 3307, bootJar는 임시 폴더로 빌드) 415(실패 0, 건너뜀 12). 프런트 변경 없음.
- 미결: PR·CI·독립 리뷰 후 배포(배포 시 jar 재빌드 필요, 운영 `backend/build/libs` jar는 13:46 배포본 그대로 — 통합 테스트는 bootJar를 임시 폴더로 빌드). 구조화 출력 적용 여부 결정. 일일 한도 3(오늘 상향) → 첫 영상 후 1 복구. Codex 독립 리뷰 미실시.

## 2026-12-10 · V2-05C V6 Codex 인수인계 및 독립 리뷰

- 상태 **IMPLEMENTED**. 작업 브랜치 `feat/v2-05c-expert-prompts-6`, Claude 기준 `5271d82`, PR 대상 `feat/v2-05c-local-worker`(`55b5506`). 아래 Claude 기록의 테스트는 당시 결과다.
- 대본 승인: `ScriptApprovalService`와 `ScriptVerdict`에서 V6 자동 수정 횟수를 필수 검사 실패에도 1회로 제한했다. 낮은 창작 점수는 직접 승인할 수 있다. 필수 수정이 남거나 검수 결과가 근거 부족을 알리면 승인 API가 거절하며, `WorkerStageAdoption`과 `ProductionHoldReview.tsx`에서 사유를 표시한다. 기존의 해시 대조, 서버 재검증 및 유료 단계의 승인·권리·가격·한도 검사를 확인했다.
- 영상 길이: `WorkerStageAdoption`의 V6 서버 추정치 상한 작업을 마무리하고 `WorkerOutputContract`에 제출값과 추정값의 상한을 명시했다. `ShotTimeline`, `AttemptRender`, `RealQc`에서 짧은 영상의 길이 하한을 제거하고, 180초 상한은 실제 낭독 샘플과 렌더 결과에서 확인한다. 40~60초 검사는 이전 제작 파이프라인에 남아 있다. V5 이하 동결 프롬프트 및 대본 판정 버전은 유지했다.
- 로컬 Worker: `FakeCli`와 `FakeWorkerAuthor`가 V6 동결 요청의 `script-verdict-2`를 생성한다. 변경 작업은 추적 파일만 포함한다. 기존 미추적 작업은 보존했다.
- 로컬 검증: Java 21 `:backend:test` 대상 단위 56건, 임시 MariaDB `:backend:integrationTest --tests '*ScriptApprovalIT'` 8건, `:backend:bootJar` 통과. 프런트 `npm.cmd run lint`, `npm.cmd run typecheck`, `npm.cmd test -- src/pages/ProductionRequest.test.tsx` 23건, `npm.cmd run build` 통과. gitleaks 검사 통과.
- 코드 커밋 `4c0be3b`를 푸시했다. [PR #35](https://github.com/Hjinsu/ai-studio/pull/35)의 [코드 변경 CI](https://github.com/Hjinsu/ai-studio/actions/runs/48470040025) 7/7 통과. 상태 기록 커밋을 포함한 최신 검사는 [PR Checks](https://github.com/Hjinsu/ai-studio/pull/35/checks)에서 확인한다.
- 이 작업의 신규 Flyway migration 및 운영 DB 적용 없음. 다음 단계는 별도 세션의 Codex 수정분 리뷰, ChatGPT 최종 검토 및 사용자 병합 승인이다.

## 2026-12-10 오후 · V6 전문가 프롬프트·프로그램 정합성 (브랜치 `feat/v2-05c-expert-prompts-6`)

- 범위(사용자 지시): 13개 역할·Skill 9종·공통/계약·Vision·편집 프롬프트를 서버 검사·렌더러·채택 경로와 맞춘 `ifnova-expert-prompts-6`, Skill 팩 `ifnova-expert-skills-4`. 신규 요청만 v6을 고정하고, 기존 요청(v5 이하)은 고정된 프롬프트·해시·검수 정책(script-verdict-1)을 그대로 쓴다.
- 프롬프트: 대본 작성자에게 서버 필수 검사(가정 표현 목록 = `Statements.HEDGE`, couldn't 불인정)와 100점 기준표 제공, 최소 길이 제거·180초 최대. 검수자는 필수 수정(`revisionRequests`)과 선택 권고(`suggestions`)를 구분하고 장면·카메라·사운드 문제는 대본 사유에서 제외. YouTube Agent 지침 대신 IFNOVA용 `script-opening`(출처 표기). DISCOVER·RESEARCH·SCENES 검수자는 채택되는 최종본을 쓰는 역할로 수정(기존 문구는 의견 보고). SCENES: NOVA 없는 샷 허용(characters 빈 배열 → 기존 text-to-image), imagePrompt=시작 상태·구도, videoPrompt=행동·카메라·종료 상태. Vision: 심각한 결함만 REJECT(`vision-contract`). 편집: 렌더러 지원 값 목록, 다듬기 수준은 실패 아님. TTS 낭독 스타일은 ifnova 전략 팩 해시에 묶여 있어 불변.
- 프로그램: `ScriptVerdict` script-verdict-2(`suggestions`, 80점·필수 수정 없음 → 자동 승인, 창작 자동 수정 1회 후 사람 검토, 서버 검사 실패는 승인 불가). 정책은 요청 프로필의 고정 프롬프트 버전으로 결정(`WorkerStageAdoption.verdictPolicy`). v6 출력 계약은 최소 길이 문구 없음. 대본 보류 화면은 서버 필수 검사 실패를 `requiredChecks`로 보여주고 승인 불가(OpenAPI `ProductionHold.requiredChecks`, 생성 타입 갱신). Vision 캐릭터 검사는 캐릭터 샷만(`OperationalVision.checks`). DB migration 없음(`policy_version` VARCHAR, V30 전이 그대로). 숫자 규칙·HEDGE·비용 상한·공급자·렌더러 불변.
- 테스트: 백엔드 단위 662(실패 0, 건너뜀 12). 신규 `ScriptVerdictPolicyTest`, `ProductionHoldsScriptTest`, `SubscriptionCliExpertSixTest`, `OperationalVisionChecksTest`, `ScriptContractHedgeAlignmentTest`, `WorkerOutputContractTest.theVariableLengthScriptContractDropsOnlyTheMinimum`, `ExpertPromptsTest` v6 2건, `ScriptApprovalIT` v2 흐름 1건. 통합 테스트(임시 MariaDB 3307, 작업 DB 미사용): 410건 중 실패 1(신규 v2 IT의 입력이 REVISE였음 — v2 규칙은 PASS·80점 이상·필수 수정 없음일 때 자동 승인이므로 입력을 PASS로 정정) → `ScriptApprovalIT` 8/8 재실행 통과, 나머지 409 통과·건너뜀 7. 프런트 lint·typecheck·vitest 129/129·build 통과.
- 기존 요청 영향: #10(v5)은 script-verdict-1 유지. 보류 화면이 서버 필수 검사 실패 사유를 보여주고 승인 버튼이 없어진다(이전에도 승인 시 같은 검사로 거부됨).
- 미결: Codex 독립 리뷰 미실시(연기). PR 병합·배포 미승인. Fake 작성자는 v2 판정을 만들지 않는다(FAKE 경로는 v1 정책 문구 기준). 서버 검사 실패로 시도가 소진된 v2 대본은 보류되지만 승인 불가로 표시된다(종료만 가능). 첫 영상 후 일일 한도 1 복구.

## 2026-12-10 오전 · 대본 시도 소진 시 사람 검토(V30) (브랜치 `fix/script-hold-after-attempts`)

- 회사 PC 요청 #9(L2, 비용 0): SCRIPT 1차 교환이 `Worker payload must match its canonical stage schema`로 거부(시도 1 소모, 원인 상세 미조사) → 2·3차가 수정본 1·2(REVISE 75·86, 차단 사유 없음). 수정본 2가 `REVISION_REQUIRED`인데 단계 시도 3/3 소진 → 재작성도 사람 검토도 불가(#7과 같은 빈틈).
- 사용자 승인(2번안): 시도 소진 후 REVISE는 사람 검토로. 변경: `ScriptApprovalService.decide`에 `attemptsLeft`(마지막 시도의 REVISE는 CANDIDATE→HOLD_HUMAN, 마이그레이션 불필요), `holdUnrewritable`(이미 REVISION_REQUIRED인 최신 수정본 → HOLD_HUMAN), `WorkerStageAdoption.holdUnrewritableScript`(단계 `RETRY_WAIT`·`SCRIPT_HUMAN_REVIEW_REQUIRED` 보류 기록, 기존 HOLD_HUMAN 처리와 동일), `ProductionExecutor.openWorker`에서 SCRIPT RUNNING·시도 소진 시 한 번 보류. V30: `trg_psv_update`에 REVISION_REQUIRED→HOLD_HUMAN만 추가. 자동 승인·검수 결과 변경 없음, 사람 승인 시 기존대로 서버 검사 재실행.
- 테스트: `ScriptApprovalIT.aScriptThatCanNoLongerBeRewrittenGoesToAPerson`(신규, CI), `MigrationConventionTest`(V30 고정), `DatabaseBootstrapIT`·`DatabaseUpgradeIT` 버전 30. 로컬 `production.execution.*`·`production.script.*`·`MigrationConventionTest` 통과.
- 배포: 진행 작업·예약 0 확인 → 백업 → 정지 → bootJar → Flyway V30 1회(마이그레이션 계정) → 기동. 기동 후 Worker가 #9을 열려 할 때 대본이 사람 검토로 바뀐다.

## 2026-12-10 오전 · 회사 PC 제작 준비: Gemini 키 형식·Nano Text SKU (브랜치 `fix/gemini-key-dot`)

- 회사 PC에 PR #32(`c2af544`)까지 반영(신규 migration 없음, 진행 중 작업·예약 0, health UP·화면 200). 점검 중 차단 원인 2건 발견.
- 원인 1: 회사 `gemini.key`가 `AQ.`로 시작하는 점(`.`) 포함 키인데 `GeminiTtsSupplier`가 `[A-Za-z0-9_-]{20,128}`만 허용 → TTS가 호출 전 `PROVIDER_CREDENTIAL_UNAVAILABLE`(집 PC 음성 오류와 같은 원인으로 판단). 사용자 승인 최소 수정: 허용 문자에 `.`만 추가(길이 20~128·공백/콜론/슬래시 등 거부 유지). 회귀 테스트 `SupplierContractTest.ttsAcceptsADottedGoogleKeyAndStillRefusesMalformedKeys`, `SupplierContractTest` 24/24 통과.
- 원인 2: 회사 설정에 Nano Banana 2 Text-to-Image SKU가 없어 캐릭터 없는 샷이 `MEDIA_REFERENCE_REQUIRED`로 보류. 사용자 승인: 백업 `.pre-nano-text-20261210` 후 `skus[4]`(`fal-ai/nano-banana-2`, USD 0.08/IMAGE, price-version·valid-until·권리 조건은 Edit SKU와 같음) 추가. 청구 대조는 같은 fal 계정·엔드포인트·SKU·가격인 12-10 집 PC Billing Events 근거를 재사용(기존 Gemini·Wan 근거 재사용과 같은 방식). PC별 운영 승인 기록(L1/L2·기동 확인 등)은 복제하지 않음.
- fal 미디어 키: 집 PC의 새 키(Text-to-Image 권한)를 사용자가 `C:\AI-Studio\config\secrets\fal.key`에 직접 넣는다(청구 조회 키 `fal-billing.key`는 유지). 키 원문은 기록하지 않는다.
- 남은 순서: 사용자가 지출 스위치 OFF·fal 키 교체 → PR 병합·배포(정지 → bootJar → 기동) → 무료 조회로 서버 프로세스의 Gemini·fal·청구 조회 인증 확인 → 사용자가 기동 확인 후 제작 시작. 비용 상한·프롬프트 v5·일일 한도 1 불변. 환율 만료 12-10 14:26 KST.

## 2026-12-10 새벽 · Nano Banana 2 Text-to-Image 청구 검증 (집 PC)

- 사용자 승인: 실제 유료 검증 호출 1건(1K·1장·$0.08), 청구 대조 성공 시 `billing-reconciled=true`. 추가 호출·자동 재시도·코드 수정·신규 요청 금지. 1차 승인 호출은 기존 fal 키가 모델 권한 없음(HTTP 403 `resource_restricted`, 청구 0건 확인)으로 거부 → 사용자가 새 fal 미디어 키 발급·교체(`fal.key`, 청구 조회 키 유지) 후 1건 재승인.
- 절차: 12-08 Edit 검증과 같은 앱 외부 1회 호출. 요청 형식은 앱(`FalQueueSupplier` ImageText, `NanoBananaSceneImages.prompt`)과 같고 #5 s1-a 프롬프트 사용. POST 1회, 재시도 없음.
- 결과: 요청 `01a25baf-e8d5-7882-8aab-512f1c724590`, 엔드포인트 `fal-ai/nano-banana-2`, Billing Events 1행 1 images·단가 $0.08·할인 0·합계 $0.08(nanoUSD 80,000,000) → 요청 ID·엔드포인트·금액 일치. 출력 PNG 768x1376. 증거 `%USERPROFILE%\AI-Studio-RealTest\evidence\nano-banana-text-billing-20261210\`(SHA256SUMS, 1차 거부분 포함).
- 지출: **앱 원장 밖 $0.08(예약 환율 1,851.3원 기준 약 148원)** — 오늘 실제 지출에 포함해 계산한다. 결과 이미지는 앱 발송 기록이 없어 정책상 #5에 재사용하지 않는다.
- 설정: 백업 `application-source.properties.pre-reconciled-20261210` 후 `skus[3].billing-reconciled=true`. 정지 → `start-production.ps1`(health UP, 01:44 KST). 사용자 기동 확인 필요. #5는 TTS `MEDIA_REFERENCE_REQUIRED`·비용 0 그대로이며 화면 "계속"으로 재개한다.

## 2026-12-10 새벽 · MEDIA_REFERENCE_REQUIRED 계속 허용 (집 PC, 브랜치 `fix/v2-05c-reference-hold-resume`)

- PR #29(text-to-image) 배포 기록: CI 7/7 통과 후 병합 `e06563c`. 집 PC 진행 중 작업 0건(RUNNING 단계·열린 예약 0) 확인 → 정지 → 작업 트리 ff → `bootJar` → `start-production.ps1`(health UP, 00:59 KST 기동). 설정 백업 `application-source.properties.pre-nano-text-20261210`, `skus[3]`(`fal-ai/nano-banana-2`, USD 0.08/IMAGE) 추가. 주의: `start-production.ps1`은 `-Build` 없이는 빌드하지 않으므로 `bootJar`를 먼저 실행한다. 첫 시도에서 서버가 정지되지 않은 채 옛 jar로 재기동되어 다시 정지 후 기동했다.
- 사용자 승인: `MEDIA_REFERENCE_REQUIRED` 보류에서 화면 "계속"으로 미디어 사전 검증부터 재개하는 최소 수정. 검증·비용 안전장치 우회 금지, 중복 발송·예약 방지, 실제 청구 대조 없는 `billing-reconciled`는 기존 정책대로(허위 검증 금지). #5 취소·신규 요청·DB 직접 수정·유료 시험 금지. 다른 보류 코드·프롬프트·비용 정책 불변.
- 변경: `ProductionHolds.RETRY`에 `MEDIA_REFERENCE_REQUIRED` 추가(승인 기록 없이 단계만 `RETRY_WAIT`→재실행, 시도 수 되돌림은 기존 `resume`과 동일; 한도 증가 없음). 재실행하면 `AttemptMediaWork.run`이 기존 순서대로 발송 결과 정리 → 사전 검사를 다시 하고, 열린·발송된 시도는 기존 효과 기록으로만 조회·정산해 중복 발송·예약이 없다. `NanoBananaSceneImages.textApproved`는 SKU 존재가 아니라 `MediaSuppliers.dispatchable`(가격 기간·최대 청구·청구 대조·권리 모든 발송 게이트 통과)로 판단 → text SKU가 `billing-reconciled=false`면 캐릭터 없는 샷은 TTS 비용 발생 전에 다시 보류. 프런트 `HOLD_CODES`·오류 문구에 코드 추가.
- 운영 설정(기존 정책 적용): text SKU는 실제 청구 대조 근거가 없으므로 `skus[3].billing-reconciled=false`로 둔다(`PROVIDER_BILLING_UNRECONCILED`, 발송 불가). 근거 확보 방법(실제 청구 대조)은 사용자 결정 사항이다.
- 테스트: `ProductionHoldsReferenceResumeTest` 2/2(신규), `NanoBananaSceneImagesTest` 20/20(미대조 SKU 1개 추가), `AttemptMediaWorkReferenceCheckTest` 2/2, 프런트 tsc·vitest 127/127.
- 미결: Codex 독립 리뷰 미실시. text SKU 청구 대조 전에는 #5가 계속을 눌러도 같은 보류로 돌아온다(비용 0). 첫 영상 후 일일 한도 1 복구.
- 배포(PR #30): CI 7/7 통과 후 병합 `c68b9ad`. 진행 중 작업 0·열린 예약 0·#5 provider_operation 0 확인 → 정지 → ff → `bootJar` → 설정 백업 `.pre-unreconciled-20261210` 후 `skus[3].billing-reconciled=false` → `start-production.ps1`(health UP, 01:15 KST 기동, 프런트 200). #5 상태 불변(TTS `RETRY_WAIT`·`MEDIA_REFERENCE_REQUIRED`). PR #30에 실수로 포함된 빌드 산출물 `frontend/tsconfig.tsbuildinfo`는 후속 문서 PR에서 제거.

## 2026-12-10 · NOVA 미등장 샷 Nano Banana 2 Text-to-Image (집 PC, 브랜치 `fix/v2-05c-nano-text-image`)

- 원인: 요청 #5(L2) TTS 단계가 `MEDIA_REFERENCE_REQUIRED`로 정지. 스펙 샷 `s1-a`는 등장인물이 없어 참조 이미지가 없는데, REAL 경로는 모든 샷에 참조를 요구하고 Nano Edit만 지원했다. 비용 0(provider_operation 0).
- 사용자 승인 범위: NOVA 등장 샷은 기존 Edit(`fal-ai/nano-banana-2/edit`)·참조 방식 유지, 미등장 샷은 `fal-ai/nano-banana-2` Text-to-Image. SKU·요청 형식·비용 예약·청구 대조 최소 변경만. 참조 사전 검증은 캐릭터 샷에만 적용. 프롬프트 v5 불변, Flux·신규 공급자 없음, 비용 상한 불변. #5 취소·신규 요청·유료 시험·DB 강제 변경은 미승인.
- 변경: `ProviderInputs`(`NANO_BANANA_TEXT`, `ImageText`, 견적 IMAGE 단가), `FalQueueSupplier`(두 Nano 엔드포인트 공통 큐 경로 `fal-ai/nano-banana-2`, text 요청 본문 = Edit 필드에서 `image_urls`만 제외: 9:16·1K·png·웹/이미지 검색 off, Billing Events `endpoint_id`=SKU 엔드포인트), `MediaSuppliers`(`nanoImage`/`nanoImageEstimate` 엔드포인트별), `NanoBananaSceneImages`(캐릭터 없는 샷은 text SKU·라우트 `fal:fal-ai/nano-banana-2`, 참조 보존 문장 없는 프롬프트; 청구·파일·소유 증거는 dispatch 라우트로 SKU 결정; 보관 최대액 = 두 SKU 중 큰 값), `AttemptMediaWork`(REAL 사전 검사 `referencesMissing`: 캐릭터 샷은 참조 필수, 미등장 샷은 text SKU 승인 시에만 통과; FAKE 경로 불변).
- 테스트: `NanoBananaSceneImagesTest` 19/19(신규 4: text 발송 본문·URI·라우트, SKU 없음/캐릭터 샷 참조 없음 차단, text Billing Events 대조, 최대액), `AttemptMediaWorkReferenceCheckTest` 2/2(신규), `com.aistudio.production.media.provider.*` 통과. 통합 테스트는 CI에서 확인.
- 운영 설정: 집 PC에 `skus[3]` text SKU(USD 0.08/IMAGE, 공식 가격 페이지 1K 기준, 권리 = 같은 fal 상업 이용 조건) 추가 필요(배포 시 백업 후).
- #5 재개: 정상 경로 없음. `MEDIA_REFERENCE_REQUIRED` 보류는 `ProductionHolds`의 승인 가능 코드(SUBJECT/RETRY)가 아니어서 화면에서는 "종료"만 가능하고, 실행기는 보류 단계가 있는 요청을 가져가지 않는다. 대본·장면(SCRIPT/SCENES SUCCEEDED)은 보존. 재개하려면 이 코드를 "다시 확인" 보류(RETRY)로 허용하는 변경이 필요 → 사용자 승인 대기.
- 미결: Codex 독립 리뷰 미실시. 첫 영상 후 일일 한도 1 복구.

## 2026-12-09 저녁 · 프롬프트 v5 병합·회사 PC 배포와 종료 (인수인계)

- 사용자 승인: 대체 표현 추가 3개·희극 Skill 변경·v5 적용 범위 유지, CI 확인 후 PR 병합(`fix/worker-failure-diagnostics` → `feat/v2-05c-local-worker`), 회사 PC 배포.
- 배포 전 확인: 진행 중 worker_run 0, provider_operation 0, budget_reservation 0, production_provider_job 0, production_spending_hold 0.
- 설정: `daily-request-limit=1`로 복구(백업 `.pre-limit1-20261209`). CLI 타임아웃 PT7M·L2 정책·비용 상한 3,000/10,000/100,000원 불변.
- 지출 스위치: 배포 시점 ON(12-09 01:47 "영상제작 시작"). 관리자 화면에서만 바꿀 수 있어(감사 기록, DB 직접 수정 금지) **사용자가 웹에서 OFF** 하도록 남김.
- 배포 절차: 서버 정지 → 작업 트리를 `feat/v2-05c-local-worker` 최신으로 → bootJar → `start-production.ps1`. 기동 후 화면의 기동 확인은 사용자 몫.
- 요청 상태: #8은 SCENES 시도 소진으로 복구 불가(RUNNING·권한 PAUSED, 취소 여부 미결정). #4·#6·#7은 취소 후 RECOVERY_REQUIRED(비용 0). 첫 영상은 아직 완성되지 않았다.
- 집 PC 다음 작업: `git fetch` 후 `feat/v2-05c-local-worker` 최신 커밋으로 이어가기. 미결: Codex 독립 리뷰(#20~#27과 이번 PR, V2-03 숫자 규칙 재개방 포함), USAGE_LIMIT 오분류, V30 HOLD_HUMAN 빈틈, 실패 화면·재시도 버튼, #8 취소 여부, 통합 테스트(Docker) 미실행분 확인.

## 2026-12-09 오후 · Worker 실패 진단 기록 (회사 PC, 브랜치 `fix/worker-failure-diagnostics`)

- 경과: 요청 #4 SCRIPT/SCENES TIMEOUT(2분 기본값) → `cli-timeout=PT7M`. 사용자가 정책을 L1으로 바꿔 #4 권한 REVOKED(정책 변경은 ACTIVE/PAUSED 권한 일괄 철회). 정식 절차: 한도 4(오늘만, 백업 `.pre-limit4-20261209`) → #5 L1 시험 성공·검증 → L2 v6 → #6 제작. #4·#5는 취소되지 않고 RUNNING으로 남음.
- #6 RESEARCH: 시도 1 작성 FAILED, 2 검수 FAILED, 3 작성 FAILED(82~184초, 타임아웃 아님). 사용자 재개 3회로 단계 시도 3/`MAX_ATTEMPTS`=3 소진 → `ATTEMPTS_EXHAUSTED`, 더 이상 교환 발행 없음(화면 복구 불가). 오늘 한도 4건 소진.
- FAILED 원인: Worker가 실패 출력을 버려 기록 없음. #6 RESEARCH 입력(`requestScript/15-3-6.json`)으로 Worker 같은 경로(SubscriptionCli→JobObjectCli, 같은 플래그·환경)로 1회 재현 → OK(86초, 1턴, end_turn, 출력 ~9,950토큰, 깨끗한 JSON). **재현 안 됨, 원인 미확정 → 원인 수정 없음.**
- 변경(사용자 승인 "진단 최소 수정"): `localworker/CliDiagnostics.java`(신규), `CliRunner`·`JobObjectCli`(종료 코드≠0 시), `SubscriptionCli`(응답 해석 실패 시)에서 `LOCAL_WORKER_CLI_FAILED` 한 줄을 Worker stderr→`data/logs/backend.stdout.log`에 기록: 종료 코드, type/subtype/is_error/stop_reason/num_turns, 파싱 오류, 결과 앞 600·뒤 300자(키·토큰 형태 마스킹). Worker 결과·한도·안전장치 불변. 테스트 `CliDiagnosticsTest` 4개 신규, `com.aistudio.localworker.*` 26/26 통과. bootJar → 재시작(health UP).
- 이후(사용자 승인): 일일 한도 5(오늘만, 백업 `.pre-limit5-20261209`), 재시작. #4·#5·#6은 실행 중 Worker 작업·provider_operation·provider_job·예산 예약 0건 확인 후 사용자가 화면에서 정상 취소. L2 정책(v6)·타임아웃 7분·비용 상한 유지.
- 진단 결과(요청 #7 SCRIPT): 13:58 작성 FAILED = Claude 구독 5시간 사용 한도(exit 1, "You've hit your 5-hour limit", USAGE_LIMIT로 분류되지 않음 → 첫 영상 후 제안). 14:28 검수 FAILED = Claude 검수가 JSON을 ```json 블록으로 감쌈. 승인된 최소 수정 `5962789`: `SubscriptionCli.unfence`가 응답 전체를 감싼 단일 코드 블록만 제거(내용·서버 검증 불변). 테스트 `com.aistudio.localworker.*` 27/27. bootJar·재시작, #7 SCRIPT 시도 2/3·PAUSED·L2 v6·비용 0건 유지 확인.
- #7 재개 후 대본 작성·검수 OK, 판정 REVISE(78) → REVISION_REQUIRED인데 단계 시도 3/3 소진으로 정지(수정 횟수 2회와 단계 시도 3회가 따로 계산되는 빈틈). HOLD_HUMAN 전환은 V21 트리거가 REVISION_REQUIRED→HOLD_HUMAN을 막아 V30 필요 → 사용자 보류. 사용자 승인: #7 취소(화면), 한도 6(오늘만, 백업 `.pre-limit6-20261209`), 재시작. 타임아웃은 PT7M 그대로(사용자 메시지의 "10분"은 확인 필요).
- #8: 대본 수정 2회 후 HOLD_HUMAN(87점). 사람 승인 시 "The script fails a required server check" — `SpeechTiming`이 지침의 `<short pause>`/`<long pause>`를 단어로 세어 66.9초로 추정(선언 57초, 오차 10% 초과). 승인된 수정: 태그를 단어에서 제외하고 short 150ms·long 350ms를 태그마다 1회 더함(기존 기준 불변). `SpeechTimingTest` 2개 추가, `com.aistudio.production.stage.*` 통과. #8 실제 입력·대본으로 서버 검사 1회 확인: 추정 63,040ms, blocked=false(권고 HOOK_TOO_LONG만). bootJar·재시작.
- #8 SCENES 1·2차 거부 `SCENE_NEW_FACT`: Claude가 이미지 프롬프트에 `stylized 3D …, vertical 9:16`, 연출에 `Shot 1:`·`double-take`를 씀(공통 지침의 "vertical 1080 x 1920, 30 FPS" 문구 영향). 승인된 최소 수정(`ScenesReview.withoutFormatTerms`): 닫힌 화풍·형식 어휘로만 된 문장 안의 2D/3D·화면비·해상도·FPS, `Shot N:` 라벨, 고정 표현 `double-take`만 숫자 검사 제외. V2-03 우회 사례 테스트 전부 유지(형식 지시 단독 문장 8개만 기대값 변경). `com.aistudio.production.stage.*` 92/92. #8 실제 결과로 확인: 1차는 `;`로 내용과 이어져 계속 차단(V2-03 우회 유형이라 의도적), 2차는 스펙 검토 HOLD_HUMAN(위험 메모)·순서 정렬·장면 검사 blocked=false. 거부된 이전 교환을 재채택하는 기존 기능 없음(`recordLate`는 증거 기록만) → 개발 안 함, 마지막 3차 시도는 새로 실행. Codex 독립 리뷰 필요(V2-03 결정 재개방).
- #8 SCENES 3차도 거부(`Stylized 3D animated still`, `in under three seconds`) → 시도 3/3 소진. **사용자 결정: 서버 예외 추가 중단, 원인인 고정 프롬프트 수정.** 변경: (1) `a1b4be1`의 `ScenesReview`·`ScenesReviewTest`를 그 이전 규칙으로 복구(예외 전부 제거). (2) 신규 프롬프트 `ifnova-expert-prompts-5` = v4에서 `shorts-contract`(해상도·화면비·FPS 문구 삭제, "programme settings fix the video format; never write it into an output"), `scenes-author`(NOVA 1.0 → NOVA 참조, 숫자 금지 지시), `scenes-review`(숫자·형식 표기를 결함으로 기록), `scenes-contract`(숫자 규칙·형식 금지·샷 번호 금지·시간은 빠르기로·금지→대체 표현 목록·view/version은 `characters`에만)만 변경. (3) Skill `ifnova-expert-skills-3` = skills-2에서 `situational-comedy.md`의 `double-take` → `startled reaction`만 변경(같은 파일을 SCRIPT도 받음). (4) `ExpertPrompts.current(true)` → v5, `collectsResearch`(v4·v5)로 `ResearchEvidence.required` 판단. v1~v4 바이트·digest 불변, 기존 요청의 동결 프롬프트 불변, 수집 비활성 요청은 v3 유지.
- 검증: #8 실패 결과 3개(교환 26·27·28)를 복구된 원래 규칙으로 임시 테스트(미커밋, 삭제) → 원본은 모두 `SCENE_NEW_FACT` 차단. 목록의 대체 표현만 적용하면 3개 모두 장면 검사 blocked=false, 스펙 검토는 위험 메모 HOLD_HUMAN만. 이 과정에서 발견한 추가 숫자 원천 `front three-quarter view`(참조 view 이름), `the approved 1.0 reference`(버전), `3D animation`을 목록에 추가. `ExpertPromptsTest`(v5·skills-3 고정 테스트 2개 추가), 전체 단위 테스트 637개 통과(skipped 12). 통합 테스트는 Docker 없음으로 미실행(`ResearchEvidenceIT` 기대값만 v5로 변경). bootJar는 실행 중 jar를 덮지 않도록 임시 폴더로 빌드해 v5 리소스 포함 확인. **회사 PC 반영(정지→bootJar→기동) 전이라 실행 중 서버는 아직 v4로 동결.**
- 다음: 사용자 기동 확인. 다음 FAILED 발생 시 로그 `LOCAL_WORKER_CLI_FAILED` 줄로 원인 확정 후 그 원인만 최소 수정. #6 재진행·신규 요청·한도 변경·화면 개선·단계 재실행은 미승인. 첫 영상 후 한도 1 복구. 커밋·PR·Codex 리뷰 미실시.

## 2026-12-09 · PR #27 병합과 회사 PC 반영 (RESEARCH 자동 수집)

- PR #27: `ResearchEvidenceIT` 픽스처를 실제 Worker DISCOVER 경로(실행 중 단계 → 적용된 교환 → 채택 응답 → 5개 평가)로 고쳐 CI 7/7 통과(`ddd365e`), 병합 `e49412c`. 제품 코드·제약 변경 없음. Codex 독립 리뷰는 계속 연기.
- 회사 PC: 앱·DB 정지 상태(재부팅)에서 DB만 기동 → 백업 `C:\AI-Studio\backup\db-20261209-094350-1743ac73` → 작업 트리 ff `e49412c`(미커밋 STATE/DECISIONS는 원격에 모두 포함됨을 확인, 사본 `backup\company-worktree-20261209`) → bootJar → V29 1회 적용(실행기·Worker·발송·수집 OFF 상태) → V29 앱 권한 5줄 적용·확인 → `start-production.ps1`. health 200, API 401, 화면 200.
- 설정(백업 `.pre-research-20261209`): `research.collection.enabled=true`(자료원 기본 OpenAlex·Crossref·arXiv), `daily-request-limit=2`(사용자 승인 12-09 한정, **첫 영상 완성 후 1로 복구**).
- 확인: PC 등록(~12-21), Claude 구독 확인(~12-15 16:32 KST, CLI SHA 일치), 준비 근거 문서 일치, real-cli-approved, CLAUDE_ONLY, Claude Vision 설정, 지출 OFF, 예산 3,000/10,000/100,000원, 환율 1,851.3(만료 12-10 14:26 KST). 실행 정책은 L1 v1(시험 사용됨) → 사용자가 L1 재승인 필요.
- 다음(사용자, 웹): 기동 확인 → L1 재승인 → v2-media-3 요청 → L1 단일 시험 → L2 → 지출 허용 → 제작 요청.

## 2026-12-08 · V2-05C RESEARCH 자동 자료 수집 (IMPLEMENTED, 집 PC)

- 작업: 사용자 구현 승인(2026-12-08). 브랜치 `feat/v2-05c-research-evidence`, 기준 `71c5463`(PR #26 병합 후), worktree `ai-studio-v2-05c-whatif`. 규칙은 DECISIONS.md, 상세는 [설계 §8](docs/v2/V2-05C_RESEARCH_EVIDENCE_DESIGN.md#8-구현-결과-2026-12-08).
- 변경:
  - V29 `research_document`·`request_evidence_pack`·`request_evidence_item`·`request_evidence_budget`·`research_provider_usage`와 앱 권한(문서·묶음은 SELECT/INSERT만).
  - `production/research/`: `SafeHttp`·`AddressPolicy`(SSRF·DNS 재바인딩·redirect·크기·시간), 자료원 4개, `EvidenceText`, `EvidenceCollector`, `ResearchEvidence`, 설정.
  - 지시문 `ifnova-expert-prompts-4`(RESEARCH 작성·검수·계약만 변경, manifest `428889ba…`). 수집이 켜진 상태에서 만든 요청에만 동결된다.
  - `ResearchInput.evidence`와 입력 버전 `research-evidence-1`. `ResearchReview`는 묶음 문서·전달 발췌만 인정하고 핵심 FACT에 동료 평가 문서를 요구한다.
  - 실행기·허브 SELECT: READY 근거 후보만 선택, AUTO 1회 전환, MANUAL 보류.
  - API `GET /production-requests/{id}/evidence`, Worker 사유 `EVIDENCE_COLLECTING`·`EVIDENCE_UNAVAILABLE`, 요청 상세 「자료 조사 근거」.
  - CLI 고정: `.cmd`·`.bat`·`.ps1` 거부(`CliExecutables`).
- 시험(집 PC, Docker 없음):
  - 백엔드 단위 전체 628건 통과(건너뜀 12, 실패 0).
  - 신규 단위: `SafeHttpTest`, `ResearchSourcesTest`, `EvidenceCollectorTest`, `EvidencePackReviewTest`, `ExpertPromptsTest` v4, `SubscriptionCliTest` 스크립트 고정.
  - 프론트엔드: typecheck·eslint 통과, vitest 127/127, Playwright 근거 화면 3종(라이트·다크·모바일) 통과.
  - OpenAPI redocly 유효(기존 경고 2), 생성 타입 최신.
  - 통합 시험(`ResearchEvidenceIT`, `DatabaseUpgradeIT` V29, `DatabaseBootstrapIT`, `ProductionGrantsIT`)은 Docker가 필요해 로컬에서 실행하지 않았다. CI 결과로 확인한다.
- 미검증: 실제 자료원 응답(집 PC 최소 무료 조회 예정), Codex 독립 리뷰(미수행), 실제 L1/L2.
- DB migration: 집 PC 3320은 아직 V28이다. PR 병합 후 백업하고 V29와 권한을 적용한다.
- 다음:
  1. CI 확인 후 PR 병합.
  2. 집 PC: 백업 → V29·권한 → 설정(수집 ON, 자료원) → 자료원별 최소 무료 조회 → `claude.exe` 재고정·구독 확인 재등록 → Vision 7종 시험.
  3. 사용자가 웹에서 L1·L2를 시작한다.

## 2026-12-08 · PR #25 병합과 집 PC 반영 (L1 준비)

- [PR #25](https://github.com/Hjinsu/ai-studio/pull/25): CI 7/7 통과 후 병합(`e89b863`). Codex 독립 리뷰는 아직 없다.
- 집 PC `C:\AI-Studio\app`: `82637f8`(조상)에서 새 로컬 브랜치 `ops/home-first-real-20261208`로 `e89b863`을 받았다. bootJar와 `npm ci`를 실행했다.
- DB 3320:
  - 백업 `C:\AI-Studio\backup\db-20261208-224221-bb7e726b`.
  - Flyway V26→V28 성공(검증 26, 실패 0). 마이그레이션 계정으로 1회 실행했다.
  - V27 MYBOX·V28 앱 권한을 적용하고 `SHOW GRANTS`로 확인했다.
  - 요청 #1(SUCCEEDED), 지출 OFF, 정책 OFF, PC 등록(만료 2027-01-06)은 그대로다. `ai_engine_setting`은 AUTO, 두 AI는 AVAILABLE이다. 3306은 접근하지 않았다.
- 설정·스크립트: [가이드](docs/guides/OPERATING_WORKER_HOME_PC.md) 첫 절 참조.
  - `start-production.ps1`, `register-readiness.ps1`을 추가했다.
  - `config\readiness-evidence.md`는 집 PC 초안이다. 미체크 항목은 사용자가 확인한다.
- 확인:
  - CLI 고정 SHA 3개가 실제 파일과 일치한다.
  - Claude는 구독 로그인(pro) 상태이고, 금지 변수가 없다.
  - `RealCliGate`는 AI별로 판정하므로 Codex가 없어도 CLAUDE_ONLY는 막히지 않는다. 정책 화면에서 Claude만 고르면 된다.
- 기동(`start-production.ps1`): health UP, 화면 200, 미인증 API 401. Worker 대기, 실행기 1개 시작, 경고 없음.
- 미설정(L2 전에 결정):
  - 공급자 SKU·`real-dispatch-enabled`.
  - Claude Vision: CLI 버전이 달라 재시험 또는 버전 일치가 필요하다.
  - RESEARCH 검증 원문 전달 제안.
- 다음(사용자, 웹):
  1. `real-cli-approved=true`를 추가하고 재기동한다.
  2. 기동을 확인한다.
  3. 기본 모드를 CLAUDE_ONLY로 바꾼다.
  4. 구독 확인을 등록한다.
  5. 준비 근거를 등록한다.
  6. L1(Claude)을 승인한다.
  7. v2-media-3 요청을 만들고 L1 단일 시험을 진행한다.

## 2026-12-08 · V2-05C-WHATIF 지시문 3·What If 방향 (IMPLEMENTED, 집 PC)

- 작업: 사용자 승인 A안 + IFNOVA What If 방향. 브랜치 `feat/v2-05c-ifnova-whatif`(기준 `e8b514f`, worktree `ai-studio-v2-05c-whatif`). 기존 worktree의 STATE/TASKS 미커밋 변경은 그대로 두었다.
- 변경:
  - 신규 지시문 `ifnova-expert-prompts-3`(manifest `733aedaa…`)과 Skill 팩 `ifnova-expert-skills-2`(digest `e3c44dfe…`, 출처·라이선스 유지).
  - 신규 요청은 v3로 동결된다. v1·v2 바이트와 SHA는 그대로다(요청 #2 SHA `9f2768c5…` 고정 시험).
  - `DiscoveryPrompt` 모순 문구를 고쳤다.
  - 제작 시작 화면: 제작 방식을 직접 고르게 했다. v2-media-3의 "가짜 공급자 시험용" 표기를 제거하고, 기본·v2-media-2 선택 시 경고를 띄운다.
  - 차단 규칙·점수·스키마는 바꾸지 않았다. migration 없음.
- 시험:
  - 대상 125건 통과. `:backend:test` 600건, 실패 0, 건너뜀 12.
  - 프런트: typecheck OK, eslint 전체 통과, vitest 124건 통과, build 통과.
  - 통합 시험(Testcontainers)은 이 PC에 Docker가 없어 실행하지 못했다. CI에서 확인한다.
- 회귀: 요청 #2 실제 후보 8개 원본(`candidates-original.json`)으로 실패가 재현됨을 확인했다. 보정본(`candidates-whatif-v3.json`)은 8개 모두 선정 가능하다. 불가능한 가정도 선정 가능하며, 허위 출처와 단정 표현은 계속 차단된다.
- **미해결(차단)**: RESEARCH는 서버 보유 검증 문서 인용이 필요하다. 그런데 Worker 요청에는 문서가 전달되지 않고, 집 PC의 `data/research-verified`는 비어 있다. 따라서 L2는 RESEARCH에서 차단된다. DECISIONS.md에 제안을 남겼다. 규칙 우회는 하지 않았다.
- 다음: PR → CI 통과 후 병합 → 집 PC `C:\AI-Studio\app` 반영. 반영 절차는 DB 3320 백업, V27·V28 적용(3306 접근 금지), 설정 확인 순이다. 이후 사용자가 웹에서 L1 시험을 진행한다.

## 2026-12-08 · 실제 L1 시험 결과와 집 PC 인수인계

- 사용자 직접 추가: `real-cli-approved=true`(실행 환경 미준비의 유일한 원인이었음). 재기동 후 사용자가 기동 확인 → L1 v1(Claude만) 승인.
- 요청 #1: 제작 방식 "기본 제작"(v2-planning-1) 선택 → EFFECT_REJECTED. CLI·비용 없음. 일일 한도 집계 제외.
- 요청 #2(v2-media-3): L1 단일 시험으로 Claude가 DISCOVER를 실행(작성·검수 Claude, 구독). 후보 8개가 모두 `UNSUPPORTED_ASSERTION`(승인 근거 없는 assertion) → `DISCOVERY_NO_ELIGIBLE`. 시험 승인 COMPLETED·미검증 = 시험 실패, L2 불가. 원인은 Skill `scientific-ideation.md`의 known-fact 라벨 지시와 discovery rule v1의 불일치. A안(지시문만 수정, 차단 규칙 유지)은 사용자 승인 대기.
- 회사 PC DB·요청 변경 없음. 지출 스위치 OFF. `daily-request-limit=2`는 아직 1로 복구하지 않음.
- 인수인계: `C:\AI-Studio\handoff\20261208-company-to-home\HANDOFF.md`, ZIP `C:\AI-Studio\handoff\AI-Studio-Handoff-20261208.zip`.

## 2026-12-08 · PR #24 실행 정책·L1 단일 시험 화면 연결 및 회사 PC 반영 (IMPLEMENTED)

- PR #24(`feat/v2-05c-execution-policy-ui`) CI 7/7 통과 후 병합: `e8b514f`. Codex 독립 리뷰는 계속 연기(미완료).
- 내용: 운영 Worker 실행 정책 카드(L1·L2 승인·끄기, AI 선택, Vision 상태), 요청 상세 L1 단일 시험·철회. 준비 근거 SHA는 서버가 `ai-studio.local-worker.readiness-evidence-path` 문서를 직접 해시해 등록값과 비교·자동 적용(불일치·누락 시 L1·L2 거부). 읽기 전용 API `GET .../requests/{id}/real-grant` 추가. migration 없음.
- 회사 PC: stop → `C:\AI-Studio\app` ff `e8b514f` → bootJar → `start-production.ps1`. health 200, 정책 API 401(미로그인), 프론트 200. 재기동이므로 사이트에서 이번 기동 확인 필요.
- 설정(백업 `application-source.properties.pre-limit2-20261208`): `readiness-evidence-path=C:/AI-Studio/config/readiness-evidence.md`, `daily-request-limit=2`(사용자 승인, 오늘 한정: L1 시험 요청 1 + L2 최초 제작 요청 1). **첫 제작 이후 1로 복구할 것.**
- 확인 값: 준비 근거 문서 SHA = 등록값(f334601b…), 정책 OFF v0, CLAUDE·CODEX 구독 확인 유효(만료 2026-12-15 07:32 UTC), AI 모드 CLAUDE_ONLY, Claude Vision 모델 설정, 지출 스위치 OFF, 예산 3,000/10,000/100,000원 변경 없음.
- 보류(사용자 결정): 준비 근거·구독 등록의 웹 이전과 DB 권한 변경은 첫 실제 제작 이후로 보류.
- 다음: 사용자가 사이트에서 L1 승인 → 단일 시험 → L2 승인 → 지출 ON → 제작. 첫 제작 후 일일 한도 1 복구 및 재기동.

## 2026-12-08 · 공급자 증거 등록, 실제 발송 활성화, 운영 준비

- Claude Code · 사용자 승인(상업적 이용 3개 SKU, Nano Banana 청구 검증 1회 $0.08, 증거 등록과 paid dispatch 활성화, 최초 모드 CLAUDE_ONLY, 재시작).
- Nano Banana 청구 검증: 앱과 같은 요청 형식(NOVA 1.0 front.png 참조, 1K, 1장)으로 1회만 호출했다. 요청 `01a2547d-133b-7a51-a898-265b93b90630`의 fal Billing Events는 1 images, $0.08, 할인 0으로 일치했다. 앱 원장 밖 지출 $0.08이다. 증거는 `%USERPROFILE%\AI-Studio-RealTest\evidence\nano-banana-billing-20261208\`(SHA256SUMS)에 있다.
- 설정(백업 `application-source.pre-dispatch-20261208.properties`):
  - Gemini TTS·Wan·Nano Banana SKU는 enabled, billing-reconciled, rights-*를 기록했다. Gemini·Wan의 청구 대조는 2026-12-01 근거를 재사용했다.
  - Wan·Nano Banana는 maximum-charge-verified=true, Gemini는 false다(위험 수용 기록 유지). Flux는 비활성이다.
  - real-dispatch-enabled=true. 예약 환율 1,851.3원은 유지했다.
- [PR #23](https://github.com/Hjinsu/ai-studio/pull/23)(CI 7/7, 병합 `3c48347`): CLAUDE_ONLY 설명의 "Vision 대기" 문구를 현재 구현에 맞췄다. 회사 작업 트리에 반영했다(화면 자동 갱신, 백엔드 JAR는 `00bf98f` 빌드 그대로이며 이 변경은 프런트 문구뿐이다).
- 재시작(start-production.ps1): health UP, 화면 200, 미인증 API 401, 경고 없음.
- `config\readiness-evidence.md`: SKU 승인과 Nano Banana 청구 대조를 근거와 함께 체크했다. 사용자 서명, 계정 재확인, 독립 확인 항목은 비워 두었다.
- 사용자 작업으로 남김: 기본 모드 CLAUDE_ONLY 지정(관리자 로그인과 감사 기록이 필요하다), 구독 확인과 준비 근거 등록, 기동 확인, L1·L2, 지출 스위치.
- Codex 독립 리뷰(PR #20~#23)는 연기 상태이며 완료되지 않았다.

## 2026-12-08 · PR #20·#21·#22 병합 및 회사 PC V28 설치

- Claude Code · 사용자 지시(Codex 독립 리뷰는 사용량 초기화 이후로 연기, 순차 병합, 회사 PC 반영). CI 7/7 확인 후 `feat/v2-05c-local-worker`에 #20(`7f4f689`), #21(`da8a9b8`), #22(`00bf98f`) 순서로 병합했다. 최종 트리는 시험한 `9c0f915`와 같다. 독립 리뷰는 아직 없다.
- 회사 PC `C:\AI-Studio\app`(`ops/company-first-real-20261208`)를 `00bf98f`로 fast-forward했다. 로컬 문서 변경은 보존했다. 내용이 다른 미추적 `V2-05C_EXPERT_SKILLS_PROPOSAL.md`는 `C:\AI-Studio\backup\company-handoff-20261208-pre-v28\`로 옮겼다.
- 백업 `C:\AI-Studio\backup\db-20261208-154034-62e792a9`(184,689 B, SHA-256 `13538E38…683D`). 설치 전 요청·예약·Worker 실행은 0건이었다. 설치 전 스냅숏은 `backup\pre-v28-snapshot-20261208`에 있다.
- Flyway V27→V28 성공(검증 26, 실패 0). 마이그레이션 계정 비밀번호는 `AI_STUDIO_DB_MIGRATION_PASSWORD`로 넘겼다(첫 시도는 이 값이 없어 인증 거부로 끝났고 DDL 없음). V28 권한 9줄을 적용하고 `SHOW GRANTS`로 확인했다. `ai_engine_setting`은 AUTO, 두 AI는 AVAILABLE이다.
- 설정 `config\secrets\application-source.properties`(백업 `.pre-v28-20261208`): Claude Vision 두 값을 추가했다. 폰트 경로가 없어진 Downloads 파일을 가리켜 미디어 실행기 준비가 실패했으므로, 같은 SHA의 `C:/AI-Studio/assets/fonts/noto-sans-kr/NotoSansKR-Bold.otf`로 바꿨다. SKU 4개 `enabled=false`, `real-dispatch-enabled=false`는 그대로다.
- 시작 스크립트 `scripts\start-production.ps1`을 추가했다. `start.ps1`에서 Worker·발송·실행기 자동 시작을 강제로 끄는 인자만 빼고, API 키 계열 환경변수를 지운다. `scripts\register-readiness.ps1`은 RealTest 스크립트를 표준 경로로 옮긴 사본이다. 준비 근거 초안은 `config\readiness-evidence.md`(체크 없음)다.
- 확인: health UP, 화면 200, 미인증 API 401, 미디어 실행기 경고 없음. 예산·환율·채널·PC 등록·보호 파일은 설치 전과 같다. 실행 정책 OFF, 지출 스위치 OFF, readiness·구독 확인 미등록. 제작·REAL·유료 호출은 실행하지 않았다.
- 같은 날 운영 점검(무료 조회만): `fal.key` 가격 조회 200, `fal-billing.key` billing-events 200(Nano Banana 이벤트 0건). Claude·Codex 구독 로그인과 CLI SHA 확인. `subscription_check`는 0건이라 등록이 필요하다. 사이트 실행 정책 화면은 engines를 보내지 않으므로 두 AI의 구독 확인이 모두 있어야 L1·L2를 승인할 수 있다. 상업적 사용 근거와 확인된 항목은 `config\readiness-evidence.md`에 정리했다. 화면의 CLAUDE_ONLY 설명 문구("Vision은 대기")는 PR #22 이전 문구다. 동작은 Claude Vision을 쓴다.
- 실제 제작 전에 남은 사용자 항목: SKU 권리·청구 대조 결정 후 설정 반영, 준비 근거 체크와 등록, 구독 확인 등록, 화면의 기동 확인, L1 단일 시험과 L2 승인, 지출 스위치, 환율 만료(12-10 14:26 KST) 전 갱신.

## 2026-12-08 · V2-05C 공통 Skill V2 및 Claude/Codex 자동 전환 구현

- Claude Code · 사용자 승인(2026-12-08 「공통 Skill V2 및 AI 자동 전환 구현 승인」) 범위의 구현이다. 상태는 IMPLEMENTED이며, 독립 리뷰와 사용자 승인을 기다린다. 이 회사 브랜치 `ops/company-first-real-20261208`(`8c25653`)의 제품 코드는 바꾸지 않았다. 구현은 별도 worktree `C:/AI-Studio/app-skills2`, `C:/AI-Studio/app-autoswitch`에서 했다.
- Skill V2: [PR #20](https://github.com/Hjinsu/ai-studio/pull/20)
  - 브랜치 `feat/v2-05c-expert-skills-2`, HEAD `eae0d97`, base `feat/v2-05c-local-worker`, CI 7/7 통과.
  - 신규 요청은 `ifnova-expert-prompts-2`(Skill 팩 9개, 다이제스트 `7e44e0e9…`)를 동결한다. v1 요청은 지시문 머리말 SHA 13개를 유지한다.
  - migration은 없다. 단위 시험 580개 중 실패 0이다.
  - [보고서](docs/reports/V2-05C_EXPERT_SKILLS_IMPLEMENTATION.md)는 PR 브랜치에 있다.
- 자동 전환: [PR #21](https://github.com/Hjinsu/ai-studio/pull/21)
  - 브랜치 `feat/v2-05c-ai-engine-switch`, HEAD `2de7edf`, base는 PR #20 브랜치다. CI 7/7 통과(통합 시험 포함).
  - V28: `worker_run.engine`, `engine_mode`(기존 행은 HYBRID, 신규 기본 AUTO), AI별 승인 `engines`, `ai_engine_status`/`ai_engine_setting`.
  - 단위 시험 585개 중 실패 0이다. 프런트 vitest 117개와 e2e(라이트·다크·390px)가 통과했다.
  - 통합 시험(`AiEngineSwitchIT`, V27→V28 업그레이드)은 이 PC에 Docker가 없어 CI에서 확인했다. 설치 시 V28과 함께 `infra/mariadb/prod-app-grants.sql`의 V28 권한을 반영해야 한다.
  - [보고서](docs/reports/V2-05C_AI_ENGINE_SWITCH_IMPLEMENTATION.md)는 PR 브랜치에 있다.
- 회사 DB는 V27 그대로이며 V28은 적용하지 않았다. 실제 Worker·구독 CLI·모델·유료 API·REAL·게시는 실행하지 않았다.
- 후속(같은 날): PR #21에 문서 커밋 `a85df3b`를 추가했다. 문서 [V2-05C_REVIEW_INSTALL_AND_CLAUDE_VISION.md](docs/reports/V2-05C_REVIEW_INSTALL_AND_CLAUDE_VISION.md)는 PR 브랜치에 있으며 리뷰 요점, 병합 순서, 설치 9단계, Claude Vision 호환성 확인을 담았다. 제품 코드 리뷰 기준은 `2de7edf` 그대로다.
  - Claude CLI에는 이미지 첨부 플래그가 없다. 문서로 확인되는 경로는 Read 도구뿐이다.
  - `-p`에서 Read 도구가 승인 없이 실행되는지는 확인되지 않았다. 그래서 Claude Vision은 미지원 상태로 유지했다.
  - 최소 구현안과 실제 구독 CLI 시험 6회 제안은 사용자 승인 대기다.
- Claude Vision(같은 날, 사용자 승인 「Claude Vision 실제 CLI 시험 및 조건부 구현 승인」): [PR #22](https://github.com/Hjinsu/ai-studio/pull/22)
  - 브랜치 `feat/v2-05c-claude-vision`, `9c0f915`, base는 PR #21 브랜치다. migration은 없다.
  - 실제 CLI 시험은 7회 모두 통과했다. 고정 Claude Code 2.1.337, Pro 구독, `claude-sonnet-5-5`로 실행했다. 증거 문서 `docs/reports/V2-05C_CLAUDE_VISION_CLI_TRIAL.md`의 SHA-256은 `50d2122e576b108a88775630b173a2b72ac586acb0ea940dcf3d7073dc0852ae`(LF)다. 원본 로그는 Git 밖 `%USERPROFILE%\AI-Studio-RealTest\evidence\claude-vision-cli-20261208\`에 있다.
  - 구현 조건: Claude는 Read 도구만 쓴다. 실행 폴더에는 다시 해시한 첨부만 둔다. 장당 7 MiB 이하로 제한한다. 모델과 증거 SHA는 설정과 정책 승인에 묶이며, 이 설정이 없으면 기존처럼 Codex만 Vision을 맡는다.
  - 시험 결과: 단위 588 실패 0. 통합 403 실패 0. 격리 MariaDB 3307에서 실행했고 종료했다. ProductMediaIT는 처음에 미디어 환경변수가 빠져 실패했으나 다시 실행해 20/20 통과했다.
  - CI: PR #22(`9c0f915`) 7/7 통과. PR #21(`a85df3b`)은 처음에 Linux 작업이 Maven Central 429로 실패했고, 실패 작업만 재실행해 7/7 통과했다.
  - PR #16(초안)은 `V27__final_drive_delivery.sql`을 추가하므로, #18에서 병합된 V27과 버전이 충돌한다. #20~#22와는 5개 파일이 겹친다. 진행하려면 재기준화와 새 migration 번호가 필요하다.
- 다음 작업: Codex 독립 리뷰(PR #20, #21, #22 순), 사용자 병합 승인, 회사 PC 설치(V28 적용과 Claude Vision 설정 두 값), REAL 정책 재승인 순으로 진행한다. 그 뒤 최초 실제 제작 승인 여부를 정한다.
  - 예약 환율은 12월 10일 14:26 KST에 만료된다.
  - Claude Vision이 승인되면 Codex 사용량을 소진해도 AUTO 모드에서 Claude가 작성·검수·Vision을 모두 맡을 수 있다.


## 2026-12-08 · V2-05C 전문가 프롬프트 구현 및 회사 PC 반영

- Codex · IMPLEMENTED 및 사용자 승인에 따라 회사 PC 반영. 기준 `04fcd26`, [PR #19](https://github.com/Hjinsu/ai-studio/pull/19) HEAD `ce4ce58f9ad6a66ff15fc0e0eddc5ee15807d97b`, [CI 7/7](https://github.com/Hjinsu/ai-studio/actions/runs/47958687225), 병합·설치 기준 `8c25653c6ae2421603b6076adc7adb9f14e1e797`, 회사 브랜치 `ops/company-first-real-20261208`. 기존 로컬 문서 변경은 별도로 보존했다.
- [적용 보고서](docs/reports/V2-05C_EXPERT_PROMPTS_IMPLEMENTATION.md)와 템플릿 21개 manifest를 반영했다. 신규 IFNOVA 전략 2 요청의 `ifnova-expert-prompts-1` 동결과 기존 기획·EDIT·Vision 호환을 오프라인에서 확인했다. 배포 JAR manifest SHA-256은 `7af1277d0ca21db0308a4a84eae0a6843b770fc04f0a86ca20ab725598339397`다. Claude 작성 5단계·Codex 전문가 검수 7단계의 직렬화 예시 및 FINAL Vision을 포함해 총 13개 요청을 `backend/build/reports/expert-prompts`에 생성하고 SHA와 바이트 수를 확인했다.
- `:backend:test :backend:bootJar` 성공(577건, 실패·오류 0, 건너뜀 12), `npm run build`, 변경분 비밀정보 검사, 백엔드 health UP, 프런트 200, 미인증 API 401을 확인했다. 격리 MariaDB 통합 테스트는 최신 CI에서 통과했다. 회사 MariaDB를 재시작하지 않았고 Flyway는 V27 그대로다. API 키·MYBOX·Worker 보호 파일 해시와 DB 관리자·채널·예산·환율·실행 상태를 배포 전후 대조했다.
- 운영 제작 요청은 0건이다. 호환성은 동결 fixture로 검증했고 실제 Worker·모델·유료 API는 실행하지 않았다. 실제 제작 및 지출은 별도 승인과 공급자 검증을 기다린다.


## 2026-12-08 · V2-05C 제작 전문가 프롬프트 설계

- 사용자 배정 설계 검토. 기준 제품 `04fcd2644c6863fe184bbb99c99f9be1aaf77ad3`, 회사 브랜치 `ops/company-first-real-20261208`. [현행 원문·신규 고정 원문·적용 제안](docs/reports/V2-05C_EXPERT_PROMPTS_PROPOSAL.md)을 작성했다.
- Git 기준 diff와 오프라인 SHA-256 재계산으로 기획 조립 원문 4개 및 EDIT 지침을 대조했다. 제안 원문의 UTF-8 크기를 측정했다. 제품 테스트와 Worker 실행은 수행하지 않았다. DB 적용 작업은 없으며 이 작업 시작 시 회사 DB 기준은 V27이었다.
- 다음은 사용자 설계 승인 후 신규 IFNOVA 요청에서만 프롬프트를 선택하도록 구현하고, 동일 fixture로 기존 요청의 본문·해시 호환과 기존 검수 계약을 검증하는 일이다. 최초 실제 제작 전 검증이 끝나지 않으면 기존 제품 프롬프트를 사용한다.


## 2026-12-08 ? V2-05C ?? PC ?? ? ? ?? ?? ??

- Codex ? ?? ?? ??? `ops/company-first-real-20261208`, ?? `04fcd2644c6863fe184bbb99c99f9be1aaf77ad3`. PR #17? `88f935c`?? ????. PR #18? V27 ?? ?? ??? `e50f161`?? ????, ???? ??? ???? ?? ? ????. [?? HEAD CI](https://github.com/Hjinsu/ai-studio/actions/runs/47952066676) 7? ??. ?? ?? ??? ? ?? `STATE.md` ??? ?? MYBOX Java ??? `backup/company-handoff-20261208-091339`? ????.
- ?? ?? ?? `backup/db-20261208-091342-e5a1b67b`? ?? ???SHA-256? ??? ACL? ????. ?? MariaDB 13320? ??? ????, ???? ?? DB 3320? ?? migration ???? Flyway V27? ????. ? ??? V26/V27 ??? MYBOX ???? ? ?? ??? ????. ?? ????? ????.
- ?? `:backend:bootJar`, `npm run build`, ??? health UP, ??? HTTP 200, ??? ??? API HTTP 401 ??. ?? DB ?? ?? ???? ??? 1?, IFNOVA en-US ??? ?? OFF, ACTIVE ??? 3,000???? 10,000???? 100,000?, 1,851.3?/USD? ?? 12? 10? 14:26:17 KST, ?? PC ?? 1?? ????. ?? Worker??? ????? ??? ?? ???? OFF?? DB ?? ?????? OFF?.
- ???? ?? 184?? Foley ?? ?? 10?? SHA-256 ????. ?? 11?? ???? ?? ??? 0???. Foley 155? ? 150? ?? ?? ? `oga-7-61` ??? WAV SHA? ????. ?? ZIP?? ?? ??? OGG 4?? ?? ZIP??? SHA? ???? `data/output/foley-review-20261207/source-based/wood-footstep-candidates`? ??? ????. ?? ??? ???? ????. ???? ?? ? ?? `82637f8`? ??? ??? PR #18 ???? ????.
- ?? MYBOX PAT? ?? DACL? ???? ?? ???? ????. ?? ?? ??? ?? ??? ? PC? 4,482??? ?? MP4 ?????? ????. ?? ??? ?? ID? ?? ?? ?? ??? ????. ?? ?? ?? ? ?? ?? 0???, ?? QC ?? ??? ??? ? ???? ????.
- ??? 10:00 KST ??? ?? ?? ??? ?? ?????? ?? ?? ??, D3 ?? ??? ?? ?? ??, L1 ? ? ?? ? ?? L2 ????. [Claude ??? ???? ??](https://support.claude.com/en/articles/15036540-use-the-claude-agent-sdk-with-your-claude-plan)? [Codex ???? ??](https://learn.chatgpt.com/docs/non-interactive-mode)? ????. ?? DB? ?? ?? ?? ?? ?? ??? ?????. ??? ?? ?????? ?? ??? Gemini TTS ?? ?? ??? ?? ?? SKU 4?? ?????. ??? ?? ??? ???? ??? ?? ??? REAL??? ?? ??? ????. ?? ???Claude Worker?YouTube? ???? ???.

## 2026-12-07 · V2-05C 첫 실제 제작 운영 설정

- PR #15 `304b356`의 회사 시험 설치에서 관리자 API로 시스템 DAY 10,000원·MONTH 100,000원 정책을 생성했다. MariaDB 3320에서 두 정책과 기존 쇼츠 3,000원 정책이 모두 ACTIVE임을 확인했다. 실제 지출 스위치는 OFF이며 1,851.3원/USD 예약 환율은 기존 유효기간을 그대로 사용한다.
- 사용자 확인 증거: Claude 주간 초기화 시각 확인, 추가 사용·자동 충전 OFF, Codex 추가 크레딧 0·자동 충전 OFF. 계정별 제품 자동 실행 허용 근거는 여전히 미확인이다.
- 회사 PC에 관리자 CLI로 Windows DPAPI 등록을 완료했다. 첫 등록 때 표준 시작 스크립트와 scratch 경로가 달랐다. 보호 설정을 표준 경로와 일치시킨 후 초기 등록을 철회하고 재등록했다. MariaDB에서 활성 등록 1건과 기동 확인 기록을 검증했다. 백엔드 재시작 후 health UP, 실행 정책 OFF, 준비 증거 미등록, 실제 발송 차단을 확인했다.
- 실제 ChatGPT 로그인 Codex CLI에 `gpt-6.2-sol`로 NOVA 1.0 참조 1장과 기존 시험 영상 프레임 3장을 첨부했다. 로컬 시험 교환 폴더 `data/exchange/vision-local-test-20261207`의 입력 SHA, JSON 응답과 완료 이벤트를 검증했다. 참조·프레임 가독성 PASS, 단색 프레임에서 캐릭터가 없어 일관성 및 종합 REJECT. 별도 시험은 운영 L1/L2의 자동 교환 승인 단계를 실행하지 않았다. 유료 공급자 API, Claude, REAL 또는 YouTube를 실행하지 않았다.
- Google LLC 서명 설치 파일로 Drive for Desktop 134.0.1.0을 설치했다. 로그인 상태의 `G:/내 드라이브/AI-Studio/1/2026-12/sync-test-20261207`에 합성 색상 막대 MP4만 복사했고 로컬 원본과 마운트 사본 해시가 일치했다. 브라우저의 두 로그인 프로필 검색에서 파일이 표시되지 않아 클라우드 반영은 미확인이다. PR #15는 QC 통과 MP4 다운로드와 수동 복사 경로를 제공한다.
- 기존 카탈로그 내 Foley/SFX 105개를 48kHz로 디코딩해 피크·RMS와 청취 위치를 측정하고 기존 태그 기반 15개 행동 후보를 정리했다. 작업 자료는 `data/output/foley-review-20261207`에 있다. 사람 검증 후에만 `checkedBy` 및 실제 `impactSample`을 승인 sidecar에 반영한다.
- 다음 단계: Drive 마운트에 연결된 계정의 웹 동기화 확인, Foley 후보 청취 검증, 구독 자동 실행의 공식 허용 근거와 준비 증거, L1 지정 요청 시험 후 별도 L2 승인, 공급자 생성·청구 시험과 실제 지출 및 REAL 승인. 집 PC에는 별도 운영 보충 사항을 기록했으며 코드·migration·설치 스크립트와 번들은 유지했다.

## 2026-12-07 · V2-05C 회사 PC 첫 실제 제작 준비

- 제품 기준 `304b356` (PR #15), 브랜치 `feat/v2-05c-local-worker`. MariaDB 3320의 회사 시험 DB에 기존 로컬 UUID와 일치하는 `app_installation` 행을 생성했다. 유형은 Worker 등록 계약에 따른 `PRODUCTION`이다. 조회 결과 UUID 일치, 기동 ID 미생성, 지출 OFF. DPAPI 파일과 활성 Worker 등록은 아직 없다. 기존 CLI 경로·해시 설정을 재사용한다. 등록은 대상 Windows 계정의 숨은 관리자 암호 입력이 필요하며, 등록 후 관리자 화면에서 이번 기동을 확인한다.
- 로컬 보호 설정의 Vision 모델을 `gpt-6.2-sol`로 지정했다. 같은 계정의 모델 캐시에서 이미지 입력 지원, `codex login status`에서 ChatGPT 로그인, CLI 0.172.0 `exec --help`에서 `--image <FILE>...`를 확인했다. 실행 중인 백엔드는 재시작하지 않았다. 향후 승인된 이미지 1장과 로컬 FFmpeg 영상 프레임 입력 확인 후 L2 준비 근거에 결과를 포함한다. 현재 백엔드 health UP 및 Worker·실제 발송·실행기 자동 시작 차단 확인.
- 회사 PC에서 Google Drive for Desktop 설치 흔적을 찾지 못했다. 기존 앱의 QC 통과 MP4를 내려받아 승인된 revision을 Drive의 `AI-Studio/1/{yyyy-MM}/{contentId}/`로 수동 전달한다. 대상 계정과 공유 폴더는 사용자 확인이 남았다.
- 기존 구독 확인 기록은 Claude 추가 사용 OFF, Codex 추가 크레딧 0 및 자동 충전 OFF다. 이번 계정 화면에서 Claude 주간 초기화 시각·추가 사용·자동 충전과 Codex 크레딧·자동 충전은 미확인이다. 해당 계정의 제품 자동 실행 공식 허용 범위도 미확인이다. D3 근거, 기동 확인, 요청 1건의 L1 성공과 별도 L2 승인은 후속이다.
- 음원 특징 파일은 없다. 기존 카탈로그에서 청취·실측할 발걸음 후보 `oga-7-9`, `oga-7-12`와 충돌 후보 `oga-7-24`, `oga-7-25`를 확인했다. 기존 권리 자료는 재사용하며, 사람이 확인한 행동·재질·48kHz 충격 샘플과 확인자 근거가 없어 운영 sidecar를 만들지 않았다. Foley 생략 경로로 첫 제작 가능하다.
- 쇼츠당 3,000원 유지. 시스템 DAY·MONTH 활성 정책은 조회 결과 없으며 한도 결정을 기다린다. 1,851.3원/USD 예약 환율은 12월 10일 14:26 KST까지 유효하다. 유료 생성권한·청구 검증은 별도 시험이다. 공통 운영 가이드와 집 PC 번들은 보존했다. 코드·migration 변경, 제품 테스트, 모델 호출, REAL 활성화 또는 게시 작업은 없었다.

## 2026-12-07 · V2-05C Foley 원본 메타데이터 전환

- 기존 155개 CC0 음원의 제공자·권리 기록을 조사했고 150개의 보관된 원본 파일명·SHA를 연결했다. 설치본의 원본 증거 `foley-source-evidence-1.json`과 운영 `sound-features-1.json`을 배치했다. OpenGameArt 공식 원본 ZIP과 집 PC WAV 해시 및 FFmpeg 타이밍을 대조해 `oga-7-61`(목재 타격, 48 kHz 샘플 720)을 등록했다. 금속 타격은 단일 충격 측정 조건을 통과하지 못했다. 추가 목재 발걸음 원본 4개를 집 PC 후보 폴더에만 보관했다.
- 모델 추론 결과는 방향 전환 전의 로컬 이력이다. 모델 코드나 가중치를 제품에 포함하지 않는다. 사람 청취 결과를 기록한 항목은 없다. Claude 편집 후보의 물체 정보와 원본 증거를 연결했다. 회사의 자산 적용은 공통 증거 배포 후 진행한다.
- 배정 V2-05C, PR #18. 백엔드 표적 단위 테스트와 bootJar, 격리 MariaDB의 V27 신규·업그레이드 테스트, 프런트 타입 검사와 미디어 테스트 6건, OpenAPI 생성 일치 확인을 통과했다. 운영 DB는 V26이며 새 기능은 배포 전이다. 다음은 최신 PR CI 및 독립 검토, V27 운영 적용과 승인 루트 설정이다.

## 2026-12-07 · V2-05C Foley 로컬 추론 및 MYBOX 전달

- 사용자 승인으로 PR #17을 제품 브랜치에 병합했다(`88f935c`). 제품 코드는 `C:/AI-Studio/app`에서 PR #18로 관리한다. 이 세션의 기본 경로인 `wt-17`과 원본 Git 루트는 백업되어 있으며 경로 사용 종료 후 정리한다.
- 격리 Python 3.12.16 CPU 환경에서 Google YAMNet v1/TensorFlow 2.22.0, LAION CLAP `8fa0f1c6d0433df6e97c127f64b2a1d6c0dcda8a`/Transformers 4.57.6/PyTorch 2.15.0 CPU로 105개를 모두 추론했다. 두 모델의 공개 모델 카드 라이선스는 Apache-2.0이다. 모델 식별자·해시, 점수, 분류별 결과는 `data/output/foley-review-20261207`에 보관했다.
- 보수적인 YAMNet 상위 레이블 매핑 기준 행동 일치 0건·재질 일치 1건이다. 카탈로그와 CLAP에서 행동·재질이 모두 일치한 건은 0건이다. 검증된 충격 위치 및 클래스별 보정 정밀도가 없는 파일도 제외한다. 사람이 확인했다고 기록한 음원은 없다. 운영 `sound-features-1.json`은 빈 승인 목록으로 생성했다. 기존 사람 승인과 해시로 연결된 자동 승인 증거는 편집에서 구분한다.
- MYBOX PAT는 보호된 로컬 secrets에만 저장했다. 승인된 `/AI-Studio/smoke-test`에 합성 MP4 1개를 전달하고 API의 파일 ID·4,482바이트와 다운로드 SHA-256 일치를 확인했다. 실제 제작 결과물은 보내지 않았다.
- 제품의 MYBOX 기능은 성공한 최신 콘텐츠 revision, 승인 대본, 기술 QC와 최종 Codex Vision PASS, MP4 해시의 일치를 요구한다. V27에서 전달 상태와 원격 파일을 분리해 기록한다. 새로 등록한 요청만 대상이며 계정과 루트 폴더 ID를 고정한다. 사전 실패는 재시도하고 전송 결과를 알 수 없으면 원격 검증만 수행한다. 제작 화면에 상태를 표시한다. Worker 제작과 REAL·지출은 OFF다.

## 2026-12-07 · V2-05C 집 PC 운영 확인 완료 및 후속

- 관리자 인증, 영상당 3,000원·시스템 일간 10,000원·월간 100,000원, API 키 3종 읽기 전용 HTTP 200, PowerShell DACL 및 웹 세션 수정, Java Properties 경로 수정, 보호 FFmpeg 검증, DPAPI 등록 및 기동 확인은 완료다. 이전 확인 결과를 인수했으며 재시험하지 않았다. REAL 및 지출은 OFF다.
- 다음 Codex 세션의 작업 폴더는 `C:/AI-Studio/app`이다. 독립 Git 백업의 승인 목록에 남은 기존 경로는 `wt-17`(현재 세션 작업 경로)과 `wt-00`(공통 Git 루트)이다. 세션 이동과 두 경로의 사용 종료를 확인한 뒤 백업 이후 변경을 비교하고, `wt-17`부터 정리한다.
- Foley는 사용자 지시에 따라 자동화 경로를 우선한다. `py -3.15 tools/analyze-foley-evidence.py`로 기존 105개(FOLEY 42·SFX 63)의 파일 해시·카탈로그·48 kHz 측정값을 대조했다. 행동과 재질 후보가 모두 있는 음원은 8개다. 독립 모델 근거 및 충격 검증이 없어 105개 모두 자동 선택 제외로 기록했다. 오디오 재디코딩, 모델 추론, 운영 sidecar 갱신은 수행하지 않았다.
- MYBOX PAT 숨김 입력 스크립트를 준비했다. 실제 업로드와 제작 화면 연동은 최종 승인 계약 및 계정·폴더 확인 대기다.

## 2026-12-07 · V2-05C 집 PC 보호 FFmpeg 등록 사전점검

- 기존 관리자 암호로 DPAPI 등록을 완료했다. 해당 설치의 활성 등록 1건과 보호된 DPAPI 파일을 확인했다. 관리자 API 기동 확인이 성공했고 DB에 이번 기동 ID가 기록됐다. 지출은 OFF다.

- 후속 등록 시 글꼴 경로에 남은 홑 역슬래시를 Java Properties가 이스케이프로 해석해 준비 검사가 실패했다. 경로 구분자를 슬래시로 정규화하고, 기존 JAR의 Spring 컨텍스트가 실제 설치 설정을 로드한 상태에서 보호 실행기 준비 검사를 통과했다. Windows 공통 가이드에 경로 표기 규칙을 기록했다.

- 등록과 표준 기동 모두 같은 로컬 Spring 설정을 읽는다. 집 PC에 보호 미디어 실행기 활성 설정 및 승인 글꼴 경로·해시가 빠져 있었다. 기존 승인 Noto Sans KR Bold OTF와 라이선스의 SHA-256을 확인해 표준 자산 경로에 배치했다. FFmpeg/ffprobe 실행 파일은 기존 해시와 일치했다.
- `S:/s/ai-studio-home`는 생성 저장소와 별도인 NTFS 볼륨이고 총 16 GiB, 약 13 GiB 여유와 쓰기 접근을 확인했다. 제품 JAR의 보호 실행기로 Windows Job Object, 자막 렌더링, H.264 인코딩·디코딩 사전점검을 통과했다. Worker·REAL·자동 실행·지출은 OFF다. DB migration이나 유료 호출은 없다.

## 2026-12-07 · V2-05C Windows 운영 스크립트 수정

- `tools/windows/common.ps1`은 DACL만 적용한다. 비승격 Windows PowerShell 5.1.19041.6456에서 기존 secrets 폴더에 두 번 적용해 현재 사용자와 SYSTEM만 허용되고 소유자·그룹이 유지됨을 확인했다. PowerShell 7.7.0 x64 임시 실행본에서도 별도 디렉터리의 DACL과 관리자 웹 세션 초기화·재사용을 검증했다.
- 공통 `configure-home-admin.ps1`은 Utility 모듈과 `-SessionVariable`로 관리자 API 세션을 초기화한다. 기존 관리자 로그인, 시스템 DAY 10,000원·MONTH 100,000원, 쇼츠 3,000원, 지출 OFF를 확인했다. 회사의 1,851.3원/USD 예약 환율을 만료 시각 2026-12-10 14:26 KST 그대로 3320의 V26 DB에 감사 기록과 함께 이전했다. 원본 증거 및 이전 절차는 집 PC의 보호된 백업에 있다.
- `enter-provider-keys.ps1`은 미등록 키만 숨김 입력으로 받아 기존 환경 확인 스크립트의 비과금 조회를 실행한다. 제품 JAR·DB 스키마 변경 없이 설치본 스크립트만 동기화했다.
- 공급자 키 3종을 보호된 경로에 등록했다. fal 일반 키 입력을 정정한 뒤 Gemini 모델 조회·fal Assets·fal Billing Events가 HTTP 200, fal 무인증 대조가 401이었다. 지출 승인 및 생성 시험은 수행하지 않았다.
- 승인된 worktree 20개 중 18개를 삭제했다. 3개의 긴 경로는 첫 삭제 후 남은 파일을 독립 백업과 SHA-256으로 대조해 제거했다. `wt-17`은 현재 Codex 작업 공간이고 `wt-00`은 그 Git 메타데이터를 보관하므로 유지한다. 두 작업 경로의 정리는 표준 저장소에서 세션을 재개하고 기존 경로 사용이 끝난 뒤 진행한다.
- 집 PC에서 DPAPI 등록과 기동 확인, 사용자의 Foley 청취 결과, 최종 영상의 사람 승인과 파일 SHA를 연결하는 MYBOX 전달 계약은 후속이다. 현재 제품에 존재하는 대본 승인과 기술 QC는 서로 다른 승인 기록이다.

## 2026-12-07 · V2-05C 집 PC Windows 표준화 · Codex

- 표준 저장소는 `C:/AI-Studio/app`, 작업 브랜치는 `chore/windows-home-handoff`, 제품 기준은 PR #15의 `304b3565ffb080b3612c6ad5b3a340745d4f1fc3`이다. 원격 제품 브랜치와 번들의 REVISION을 대조했다. 회사 작업 문서에서 시스템 예산, 별도 시험 PC 등록 및 Vision 입력 결과, Foley와 Drive 시험 기록을 인수했다. 별도 회사 소스나 MYBOX 구현은 발견되지 않았다.
- 집 PC MariaDB 3306의 `ai_studio`만 논리 덤프해 SHA-256을 기록했다. 표준 설치의 독립 3320에 복원하고 기존 DEFINER 및 앱 권한을 복구했다. 복원본에 V19~V26을 적용하고 Flyway 검증과 누락 DEFINER 0건을 확인했다. 기존 서비스와 원본은 보존했다.
- `:backend:bootJar`, `npm ci`, MariaDB ping, 백엔드 health UP, 프런트엔드 HTTP 200을 확인했다. 3320의 기본 시간대를 UTC로 설정하고 표준 재기동을 확인했다. 기존 관리자·채널·제작 요청 각각 1건 및 DB가 참조하는 작업 파일 29개 SHA-256 일치를 확인했다.
- IFNOVA en-US 쇼츠, 자막 OFF, `ifnova` 전략 선택, 영상당 3,000원 정책을 확인했다. 제품 `304b356`은 새 IFNOVA 요청에 전략 2를 적용한다. 기존 요청의 동결 전략은 유지한다. 관리자 숨김 입력 전에는 시스템 정책이 일간 6,000원·월간 186,000원이다. 회사의 1,851.3원/USD 유효기간은 12월 10일 14:26 KST이다. 집 DB에는 12월 4일에 만료된 이전 기록만 있어 회사 유효기간을 보존하는 등록이 필요하다. 3종 공급자 키의 저장본은 발견되지 않았다.
- NOVA 1.0 이미지 6개와 CC0 음원 155개를 설치 및 검증했다. 회사의 Foley 측정 105개와 청취 후보 15개를 `data/output/foley-review-20261207`에 보존했다. 후보 해시 15/15 일치. 한글이 깨진 원본 HTML은 보존하고 라벨을 정정한 `listen-ko.html`을 추가했다. 청취자 확인과 실제 충격 위치 승인 기록은 자료에 없다.
- Git 미러와 worktree 20개의 HEAD·파일·변경 패치를 보호된 `backup/home-git`에 저장했다. 미러와 표준 저장소의 `git fsck --full` 통과. 기존 worktree 삭제는 일괄 승인 대기다.
- 집 PC 설치 UUID, Vision 모델 및 실행 파일 해시를 기록했다. DPAPI 등록과 기동 확인은 별도 운영 단계다. Worker, REAL, 자동 제작 실행과 지출은 OFF다. 유료 공급자·Claude 작업·게시·MYBOX 업로드는 실행하지 않았다.
- MYBOX 공식 개인 PAT, 폴더 생성·파일 업로드 및 다운로드 계약을 확인했고 로컬 합성 MP4와 해시를 준비했다. 제품 자동 전달과 계정 인증은 미완료다.
- 다음 작업은 관리자 로그인·예산 적용, 비과금 인증, 집 PC DPAPI 등록과 기동 확인이다. MYBOX에서는 승인과 QC 상태를 연결하는 전달 기록과 원격 검증 계약을 검토한다. 문서 변경은 로컬 브랜치에 보존하며 `git diff --check` 및 Gitleaks 문서 diff 검사 통과.

## 2026-12-07 · V2-05C Windows 표준화

- 제품 원격 HEAD `3a4cc621728a0b00465390181ef73e669172fc30` (PR #14). 로컬 준비 브랜치 `chore/v2-05c-first-real-prep`의 `a0b38d3`를 인수하고 새 fal 키 형식 호환 변경을 적용했다.
- 회사 환경 `C:/AI-Studio`로 이전. 원본 및 복원 DB는 Flyway V26, 관리자·채널·요청·미디어 각각 0건. 3,000원 채널 정책 행도 0건. MariaDB 3320, 백엔드 18090 UP, 화면 5180 HTTP 200. bootJar 및 npm ci 성공.
- NOVA 1.0 승인 이미지 6개, CC0 카탈로그 155개 SHA-256 일치. 특징 파일 미확인. 원본 및 49개 worktree 보존, 21개 승인 대기 후보 약 2.15 GiB. 설치의 backup 폴더 참조.
- 이전 전후 Gemini 모델 200, fal Assets 200 및 무인증 401, Billing Events 200. 생성 권한, Allowed models, 요율·청구, 구독·Vision·Drive 및 실행 승인은 별도 확인 대상이다.
- 회사 시험 DB에서 `admin` 활성화와 최초 웹 로그인 기록을 확인했다. IFNOVA 전략 2(en-US 쇼츠, 자막 끔), 쇼츠당 3,000원 활성 정책, 보수적 예약 환율 1,851.3원/USD(72시간)를 회사 시험 UI에서 등록했다. 시스템 지출은 차단 상태다. 시험 PC 등록 및 기동 확인은 기존 승인 절차를 따른다. Worker와 REAL은 비활성이다. [실행 가이드](docs/guides/OPERATING_WORKER_HOME_PC.md)

기준선: v0.1 설계 패키지 + ADR-006~066 승인(2026-11-25). 실제 계정 및 API 미연동.
현재 상태: T02 DONE (2026-11-25 최종 승인). T03-A6 최종 명세 승인(ChatGPT APPROVE). FD-01~16 유지, T03-B만 FV-01~06을 조건으로 착수 승인. [T02 통합 보고서](docs/reports/T02_REPORT.md), [최종 독립 검토](docs/reviews/T02_FINAL_PATCH_REVIEW.md).
| ID | 상태 | 작업 |
|---|---|---|
| T01 | DONE (2026-11-25 승인, 커밋 55e33ec, CI run 45440907314) | 프로젝트 bootstrap, 버전 고정, DB/Flyway, CI, health check |
| T02 | DONE (2026-11-25 최종 승인, 제품 `55ea852`, [PR #1](https://github.com/Hjinsu/ai-studio/pull/1), 사용자 검증 14/14·최종 재확인 6/6) | 인증, 채널, 설정, 비용 원장 |
| T03 | B DONE (PR #3의 최종 HEAD 전체 CI 성공 및 t03/integration 병합 시 효력; 병합 전 IMPLEMENTED), C~F BLOCKED | 콘텐츠 revision, DB 큐, lease, 재시도 |
| T04 | TODO | fake provider, 조사/대본/스토리보드 |
| T05 | TODO | 이미지/TTS/자막/FFmpeg 로컬 렌더링 |
| T06 | TODO | 검수/승인/관리자 UI |
| T07 | TODO | 실제 provider 소액 검증 (허가 필요) |
| T08 | TODO | OAuth/private upload/예약 (허가 필요) |
| T09 | TODO | 성과 분석, 단일 채널 실험 |
| T10 | TODO | 트렌드 및 멀티채널 확장 |
## 인수인계 기록

### V2-05C 최초 실제 제작 준비 · 회사 PC 시험 설치 (2026-12-07 KST, Claude Code)

- PR #14 병합 확인. 제품 HEAD `3a4cc62`(`feat/v2-05c-local-worker`). 작업 브랜치 `chore/v2-05c-first-real-prep`(기준 `3a4cc62`). 제품 코드 변경 없음.
- **Worker 검증 공백 4건 종결.** 근거는 [IMPL3 보고서](docs/reports/V2-05C_IMPL3_READINESS.md)의 RV1 수정·회귀 대응표와 아래 표적 시험이다. 시험은 격리 임시 MariaDB 11.8(127.0.0.1:3357)에서 실행했고 FFmpeg 9.1을 썼다. 결과는 단위 41/41, 통합 11/11, 건너뜀 0이다.
  - RV1 5건: `CliRunnerTest` 4, `LocalWorkerServerTest` 6, `EditTimelineTest` 16, `LocalWorkerFailureIT` 5. 미확인 종료·grant 보류 원자성, 큰 입력의 기한, 범위·넘침 거부, 재생·역순 호출 거부와 만료 lease, 후보 페이지 탐색을 다룬다.
  - V22→V23: 기존에는 데이터가 있는 V22 업그레이드 시험이 없었다. `DatabaseUpgradeIT.upgradesV22WorkerAutomationKeepingPausesCountersAndRuns`를 추가했다. 보류 grant, 증가한 카운터, ADOPTED·UNCONFIRMED 실행 행이 V23~V26 적용 뒤 그대로 남는다. 새 열의 기본값과 넓어진 실행 키의 중복 거부도 확인한다.
  - 응답 유실·재시작: `LocalWorkerFailureIT`의 `restartRollsBackTheUnconfirmedRunWhenTheGrantCannotBePaused`, `restartPausesAnExitedEditWhenAdoptionIsUnconfirmed`와 `LocalWorkerE2eIT` 2(claim 응답 유실 재통지 포함). 재시작 뒤 미채택 결과는 자동 재채택하지 않고 사람 확인으로 보류한다. 이는 설계 §4-4의 안전 동작이며 결함이 아니다.
  - Windows Job Object: `WindowsJobProcessTest` 6. 실제 Windows Job에서 소유 job 생성, 기한 종료 확인, 취소 범위, 런처 JVM 강제 종료 시 job 닫힘, commit 한도, 외부 job 비호환 거부를 확인한다. `CliRunnerTest`에서 허용 환경과 트리 종료도 확인한다. 실제 구독 CLI를 Job 안에서 실행하는 것은 L1 실행 때 처음 확인된다.
- **회사 PC 시험 설치.** 위치·주소·시작 명령은 [최초 제작 가이드](docs/guides/OPERATING_WORKER_HOME_PC.md)의 "회사 PC 실제 제작 시험 설치" 절에 있다.
  - 별도 MariaDB `127.0.0.1:3320`에 DB `ai_studio`와 migration·앱 계정을 분리했다. V1~V26(24건)을 적용하고 앱 권한 템플릿(105 권한)을 넣었다. 실행 정책은 OFF다.
  - worktree `ai-studio-v2-05c-real-test`(`3a4cc62`)의 JAR로 백엔드 `127.0.0.1:18090`(health UP)과 화면 `127.0.0.1:5180`을 기동했다. REAL Worker 자식은 0개다(미등록이라 대기).
  - 설치 UUID와 CLI·Node·FFmpeg 경로·해시를 설정에 고정했다: Claude Code 2.1.337, Codex 0.172.0, Node 24.21.0.
- **누락 자산(사용자 제공 필요).**
  - NOVA 1.1 승인 원본 6개: 이 PC에서 승인 SHA와 일치하는 파일을 찾지 못했다. 1.0만 있다.
  - 등록본 `%USERPROFILE%\AI-Studio-UI-Test\characters
ova.1\{reference.jpg,front.png,front_three_quarter.png,side.png,back_three_quarter.png,back.png}`, `%USERPROFILE%\AI-Studio-UI-Test\characters
eferences.json`.
  - `%USERPROFILE%\AI-Studio-Assetsudio-2026-12-ifnova-r2\sound-features-1.json`.
  - 음원 155개는 파일·SHA가 모두 일치한다.
- **구독·공급자 확인.** 공식 문서 기준 결과와 미확인 항목은 DECISIONS.md "D3 구독 CLI 자동 실행의 이용 조건 미확인" 제안에 기록했다. 공급자 요율:
  - Gemini TTS `gemini-3.8-flash-tts`: 백만 토큰당 입력 $0.50·출력 $9.00(2026-12-31까지). 2027-01-01부터 $1.00·$18.00.
  - Nano Banana 2 Edit: 1K $0.08/장.
  - Wan 2.6 i2v flash: 720p $0.05/초.
  - fal Billing Events에는 `BILLING` 프리셋 키가 필요하다. 잔액이 잠금 기준 아래로 떨어지면 요청이 거부된다.
  - 모든 SKU 발송에는 `billing-reconciled=true`, 권리 증거 5항목, 최대 청구 검증(Gemini는 기존 위험 수용)이 필요하다. 현재 모두 미기재다.
- **실제 제작 전 남은 차단.**
  - D3 이용 조건 결정.
  - 관리자 생성, IFNOVA 채널·예산 정책·환율 등록(새 DB).
  - 누락 자산.
  - 공급자 키와 SKU 권리·청구 증거·활성화.
  - 운영 PC 등록·기동 확인.
  - `subscription_check` 2건과 `readiness_sha256` 등록(관리 연결).
  - U5 Vision 모델 지정과 실제 이미지 입력 시험.
  - L1 → L2 → `real-dispatch-enabled=true`.
- 실제 유료 호출·구독 Worker 실행·운영 DB 변경·PR 병합은 하지 않았다. 브랜치는 로컬 커밋까지만 했고 푸시는 사용자 승인 대기다.
- **후속(같은 날): 구독 방식 유지와 환경 준비.**
  - 사용자는 Claude·Codex 구독 로그인 자동 실행을 유지하기로 했다. 약관상 자동 실행 허용은 "미확인" 그대로 `readiness-evidence.md` 초안과 DECISIONS.md 제안에 남긴다. 허용됐다고 등록하지 않는다.
  - 설치 폴더에 세 파일을 추가했다(Git 밖).
    - `set-provider-key.ps1`: 키를 화면에 표시하지 않고 저장한다.
    - `register-readiness.ps1`: 사용자가 항목마다 y로 확인할 때만 `subscription_check`와 `readiness_sha256`을 쓴다. `account_sha256`은 소문자 계정 이메일의 SHA-256, `arguments_sha256`은 `SubscriptionCli` 고정 인자 한 줄의 SHA-256으로 정했다(코드는 이 두 값을 비교하지 않는다).
    - `readiness-evidence.md`: 준비 근거 초안.
  - NOVA 1.0: 원본·등록본 6개가 `nova-1.0-references.json`의 SHA와 일치한다. 등록본은 `AI-Studio-UI-Test\characters
ova.0`이다. `references.json`은 사용자 확인 전이라 설치하지 않았다. 코드는 버전을 고정하지 않으며, manifest에 적힌 파일만 신규 요청에 고정한다.
  - `sound-features-1.json`: 어디에도 없다. 승인 생성 도구도 없다(사람 청취 설계). 없으면 Foley 없이 렌더하므로 차단 사유가 아니다.
  - Drive for Desktop은 회사 PC에 설치돼 있지 않다.
  - 관리자 생성은 콘솔 숨은 입력(`System.console()`)이 필요해 사용자가 실행해야 한다. 채널·예산·환율은 관리자 로그인 뒤 화면에서 등록한다. 채널 설정의 "콘텐츠 전략 = IFNOVA"와 "자체 자막 꺼짐"이 전략 2와 v2-media-3 조건이다.
- **후속 2(같은 날): 키·캐릭터·보호 실행기.**
  - 키 파일 3개를 확인했다. 무료 조회만으로 점검했고 생성·과금 호출은 없다.
    - Gemini 200. `gemini-3.8-flash-tts` 조회 가능.
    - FAL_BILLING_KEY 200.
    - **FAL_KEY 401**: `:` 이후 secret이 없는 형식이다. 사용자 재입력이 필요하다.
  - NOVA 1.0 manifest를 `AI-Studio-UI-Test\characters
eferences.json`으로 설치했다. 해시는 원본과 일치한다.
  - scratch가 C:에 있어 보호 FFmpeg 실행기가 "Media execution preparation failed"로 거부했다(전용 32 GiB 이하 볼륨 필요). 기존 전용 볼륨 `S:\s
ealtest-v205c`(AISCRATCH 16 GB)로 옮긴 뒤 경고가 사라졌다.
  - CLI 상태: Claude는 Pro 구독 로그인(만료 2026-12-19~22), Codex는 ChatGPT 로그인이다. API 키 계열 환경변수는 없다.
  - `codex debug models` 12개 모델이 모두 이미지 입력을 지원한다. 후보는 `gpt-6.2-sol`이며 설정에는 주석으로만 남겼다.
  - SKU 조건 초안은 `AI-Studio-RealTest\sku-evidence-draft.md`에 정리했다. Nano Banana 청구 대조 근거가 없고, 권리(B4)는 세 SKU 모두 미결이다.


### V2-05C-IMPL11 · 운영 Vision, 단일 손실 인코딩, IFNOVA 전략 2 (2026-12-07 KST, Codex)

- [PR #13](https://github.com/Hjinsu/ai-studio/pull/13)의 병합 HEAD `800abefb10f5925ef8182d9525b5ba1b612fe6f4`에서 `feat/v2-05c-real-vision`을 생성했다. 운영 Vision 교환·미디어 제작·전략 지침·V26·앱 권한 템플릿·표적 시험과 문서를 변경했다.
- REAL 신규 발송은 여전히 운영 Vision 준비 검사를 거친다. 기존 L2 정책에 운영 모델과 Codex 시각 검수 범위를 고정하고 이미지·클립·최종 영상의 원본 SHA와 프레임 목록, 승인 대본/장면·편집·QC 근거를 입력에 결합한다. 채택 결과는 같은 입력 해시와 정책에 묶인다. 프레임이 보증할 수 없는 음성·연속 움직임 등은 미검수 상태다. 품질 거부·불명·복구와 비용 3,000원 상한을 유지한다.
- 신규 `v2-media-3` 클립은 공급자 원본과 무음 영상 스트림 복사본을 저장한다. 최종 편집 그래프에서 스케일·CFR·편집과 로컬 영상 손실 인코딩을 한 번 수행하고 마지막 mux는 영상 스트림을 복사한다. 기존 정규화본 및 해시 참조는 재생성하지 않는다.
- 신규 IFNOVA 요청의 `ifnova-strategy-2`가 자유로운 과학·상상 소재 발굴, 근거 검증, NOVA의 상황 체험과 예산 안의 제작을 안내한다. 주제 입력 없이 제작 요청을 시작하는 기존 흐름과 동결된 전략 1, 두 Skill 지침 및 출력 JSON 계약을 유지한다. [프롬프트 확인](docs/reports/V2-05C_IMPL11_PROMPTS.md)
- `gradlew.bat :backend:test`에서 `VisionTasksTest`, `SubscriptionCliTest`, `ContentStrategyPromptTest`, `FrozenPromptsTest`, `MigrationConventionTest` 표적 단위 25/25를 확인했다. `:backend:integrationTest`의 `LocalWorkerE2eIT`, `AttemptPipelineRequestIT`, `RealWorkerApprovalsIT`, `DatabaseUpgradeIT`, `DatabaseBootstrapIT`, `ContentUpgradeIT`가 통과했다. Vision 채택 fixture에서 L2 Codex 단독, 한 번의 시작·채택, 승인 해시 일치와 미디어 발송 0건을 확인했다. V26은 loopback 임시 MariaDB에만 적용했다. Fake MP4는 38.77초·1080×1920·30fps이며, 클립 12개에서 복사 전후 영상 패킷 SHA가 일치했다. FFmpeg에서 프레임 6장 추출, OpenAPI 생성 타입 일치도 확인했다.
- 실제 제작 전 운영 모델·구독 이용 조건·추가 과금 차단, 계정별 공급자 요율 및 실제 청구 증거, 기존 Worker 검증 공백, L1 및 L2 실행 범위 확인이 필요하다. 자산과 격리 시험 설치 요구는 [최초 제작 가이드](docs/guides/OPERATING_WORKER_HOME_PC.md)에 있다. 실제 유료 호출·구독 Worker·운영 DB 변경을 하지 않았다.
- **마무리(2026-12-07 KST, Claude Code 인수):** `d9ff073`의 [CI](https://github.com/Hjinsu/ai-studio/actions/runs/47730261225)는 6/7이었고 Windows 백엔드 단위의 `SubscriptionCliTest.visionAttachesOnlyHashBoundImagesThroughThePinnedCodexChild` 1건이 실패했다. 원인은 시험이다. Windows runner의 `@TempDir`는 8.3 짧은 경로(`RUNNER~1`)인데 `VisionTasks.attachments`는 실제 경로가 아닌 이미지 폴더를 거부한다. 운영 `LocalWorkerMain`은 `--exchange-root`를 `toRealPath()`로 해석하므로 제품 동작은 맞다. 시험만 실제 경로를 쓰도록 수정했고 제품 코드는 바꾸지 않았다. 로컬 `gradlew :backend:test --tests '*SubscriptionCliTest'` 9/9 통과. 수정 커밋의 CI는 PR #14 해당 HEAD에서 확인한다. 기존 시험 결과는 인정하고 전체 재시험·전체 리뷰는 하지 않았다.
- **실제 제작까지 남은 항목.** IMPL11 범위의 프로그램 구현은 완료다. 아래는 승인·환경 항목이며 코드 변경이 아니다.
  - 기존 Worker 검증 공백 확인: RV1 종결, V22→V23 보존, 응답 유실·재시작, Windows Job Object. 확인 중 결함이 나오면 그 결함만 수정한다.
  - D3: 구독 자동화 이용 조건, 사용량 한도, 추가 과금 OFF 확인. 운영 관리 연결에서 `readiness_sha256` 등록.
  - U5: 운영 계정의 Codex 모델을 `ai-studio.local-worker.vision-model`에 지정하고 실제 이미지 입력을 1회 시험한다. 실제 시험은 승인 후에만 한다.
  - 공급자 키(`GEMINI_API_KEY`, `FAL_KEY`, `FAL_BILLING_KEY`), 승인 SKU, 환율, 계정별 실제 청구 증거.
  - 대상 설치: 격리 MariaDB에 V1~V26 적용과 권한 템플릿, `PRODUCTION` 설치 UUID, 운영 PC 등록, 이번 기동 확인.
  - 자산: NOVA 1.1 원본·등록본 6개와 `references.json`, 음원 155개와 `sound-features-1.json`.
  - 실행 승인: L1(요청 1건 지정 교환) → 성공 후 L2 → 유료 발송 허용. 제작비 상한 3,000원은 유지한다.
- PR #14 병합, 실제 유료 호출·구독 Worker 실행, 운영 DB 변경은 사용자 별도 승인 사항이다. 참고: 가이드가 링크한 `V2-05_FIRST_IFNOVA_WORKER_RUNBOOK.md`는 수동 `worker run`·`v2-media-2` 기준의 이전 절차다. 현재 흐름은 가이드 §승인 후 시작을 따른다.

### V2-05C-IMPL10 · REAL 공급자 연결 · IMPLEMENTED (2026-12-07 KST, Codex)

- [PR #12](https://github.com/Hjinsu/ai-studio/pull/12) 병합과 IMPL9 제품 승인 확인. 원격 제품 기준 `c736d5c962e66078b0b9bb31d23081d3340f71bf`에서 `feat/v2-05c-real-production`을 생성했다. 변경은 Attempt 미디어 연결·Wan 복구, 표적 시험, [운영 가이드](docs/guides/OPERATING_WORKER_HOME_PC.md) 및 [프롬프트 보고서](docs/reports/V2-05C_IMPL10_PROMPTS.md)다.
- `RealAttemptConfiguration`에서 기존 Gemini TTS와 Wan, Nano Banana를 `AttemptMediaWork`에 연결한다. TTS에는 승인 대본과 동결 스타일·음성 프로필을 쓰고, Wan에는 채택된 정규화 시작 이미지의 바이트·SHA와 동결 장면 프롬프트를 쓴다. TTS의 공급자 WAV를 48 kHz PCM과 측정 타임라인으로 변환한다. Wan은 원 예약 통화·가격 버전 및 발송 경로로 동일 작업의 청구 증거를 커밋하고, 그 증거로 파일을 회수한다. 회수 중에는 재발송하거나 청구를 다시 조회하지 않는다. 기존 DB migration, 요청 상한 3,000원, 편집 역할 및 비용 원장 계약은 유지한다.
- REAL bean은 기본 비활성이며, U5의 실제 Vision과 D3가 승인·구현되기 전 실제 신규 작업은 `MEDIA_VISION_UNAPPROVED`로 보류한다. 기존 증거의 복구 경로를 보류 검사 전에 실행한다. Codex 이미지 첨부 방식의 설계 영향은 DECISIONS.md 제안에 기록했다. 승인되지 않은 실제 Vision CLI·API나 의미 판정은 없다.
- `gradlew.bat :backend:bootJar :backend:test --tests '*RealAttemptSuppliersTest' --tests '*SupplierContractTest' --tests '*SubscriptionCliTest' :backend:integrationTest --tests '*NanoBananaAttemptIT' --tests '*AttemptPipelineExecutionIT.aRejectedImageIsRegeneratedAndAnExhaustedClipWaitsForAPerson'`으로 단위 34/34, 통합 5/5 통과. V1~25는 loopback 임시 MariaDB에만 적용했고 새 migration은 없다. Mock HTTP, 보호 CLI 대역 및 원가·재시도를 검증했으며 실제 공급자·구독 Worker·운영 DB는 호출하지 않았다. 회사 PC의 전용 시험 DB 및 자산 목록은 [운영 가이드](docs/guides/OPERATING_WORKER_HOME_PC.md)에 있다.
- 실제 제작 전 U5 모델·비용·판정 채택과 D3 구독 조건·추가 과금, 계정별 공급자 요율·청구, 기존 Worker 검증 공백, 설치별 L1 및 후속 승인 범위가 남았다. Windows 환경 표준화는 TASKS.md 후속 작업이다. Linux 이전, main 반영, 실제 호출은 별도 승인 사항이다.

### V2-05C-IMPL9 통합 및 최초 실제 제작 준비 (2026-12-07 KST, Codex)

- 대상 `feat/v2-05c-local-worker`의 원격 기준 `6f1fabebdddd56ec50256d89348bc8be7aaefcbd`, 구현 `4322bada5bc23fb2dddfce26d17f74982336a918`. [Draft PR #12](https://github.com/Hjinsu/ai-studio/pull/12)를 생성했다. 이전 단위 3/3·통합 3/3을 유지하고 로컬에서 재실행하지 않았다. 최신 HEAD의 CI는 PR 체크에서 확인한다. 병합은 사용자 별도 승인 대상이다.
- `tools/worker/prepare-vision-frames.ps1`과 [최초 제작 가이드](docs/guides/OPERATING_WORKER_HOME_PC.md)를 반영했다. FFmpeg 9.1로 기존 Fake MP4에서 기본 프레임 6장을 추출해 각 SHA를 확인했고, 기대 SHA 불일치 및 결과 폴더 충돌을 거부했다. 실제 Vision과 음성·연속 움직임은 미검수로 표시한다. migration, API 및 앱 제품 경로 변경은 없다.
- 사용자 정책에 따라 회사 PC를 운영과 분리한 실제 제작 시험 후보로 준비한다. 회사 PC에서 JDK 21 toolchain, Node 24.21.0, MariaDB 11.8 설치, FFmpeg/ffprobe 9.1, Codex CLI 0.172.0 및 Claude Code 2.1.336을 확인했다. 지정 후보 경로의 음원 카탈로그 155개 및 기존 catalog hash는 일치했다. NOVA 1.1 원본·등록 manifest와 음원 특징 파일은 표준 경로에서 발견되지 않았다. 현재 작업 트리의 전용 .env 및 확인한 프로세스의 직접 API 키 설정도 없었다. 로그인·Drive 계정·공급자 권리·요율·청구 조회는 미검증이다.
- 실제 제작 차단은 REAL `v2-media-3`의 `AttemptStageWork` 및 실제 Vision 채택 연결, 승인 설계 U5 모델·비용과 D3 과금 차단, 기존 Worker 검증 공백 및 공급자 청구 증거다. L1은 지정 교환 한 건의 승인이고 전체 무인 제작은 후속 별도 승인 범위다. 다음 작업은 이 계약을 확정해 REAL 구성·미디어 품질 검수 경로를 연결하고 시험 설치 승인 근거를 준비하는 것이다. 회사/집 어느 PC에서도 실제 호출·Worker·DB 변경·REAL 활성화는 하지 않았다. Linux 서버는 V2-06으로 보류한다.

### V2-05C-IMPL9 · 누적 품질 교환 및 Fake Vision · IMPLEMENTED (2026-12-07 KST, Codex)

- 사용자가 IMPL6~8 제품 반영을 승인했다. 원격 `feat/v2-05c-local-worker`의 [PR #11](https://github.com/Hjinsu/ai-studio/pull/11) 병합 HEAD `6f1fabebdddd56ec50256d89348bc8be7aaefcbd`에서 `feat/v2-05c-quality-vision`을 생성했다. 승인된 [V2-05C §6·§7](https://github.com/Hjinsu/ai-studio/blob/c1501b0/docs/v2/V2-05C_LOCAL_WORKER_AND_EDIT_DIRECTOR_DESIGN.md)과 V2-05B §11의 기술·의미 검수 분리, 동결 계보 및 시도 제한을 적용했다.
- 보관된 정규화 이미지·클립 바이트로 Fake 판정을 생성한다. 판정 모델, 대상·시작 이미지 SHA, 승인 대본·명세, 참조 버전·SHA, 음성 기반 타임라인 및 시도 ID·정책 세대를 동결 계획에서 편집 요청과 최종 manifest까지 전달한다. 적용된 EditPlan 해시와 Codex 채택 실행 ID, 최종 MP4 해시와 기술 QC 및 Fake 판정도 연결한다. 이전 판정과 계획은 기존 형식으로 재개한다. DB·API·비용 상한 변경은 없으며 품질 탈락은 기존 시도·승인·비용 계약을 사용한다.
- 기술 검수는 기존 FFmpeg·ffprobe 경로를 사용한다. Fake 판정은 고정 미디어의 해시·형식을 시험하며 의미 검수 미실행 항목을 명시한다. 고정 영상의 행동·음원 시험과 실제 의미 기반 Vision 검수는 별개다. 비용 상한은 영상당 3,000원이다.
- 변경 파일은 `VisionQuality`, `FakeAttemptSuppliers`, `AttemptMediaWork`, `AttemptRender`, `EditDirector`, `EditTasks`, `VisionQualityTest`, `LocalWorkerE2eIT`, `STATE.md`, `TASKS.md`다. `gradlew.bat :backend:test --tests '*VisionQualityTest' :backend:integrationTest --tests '*LocalWorkerE2eIT' --tests '*AttemptPipelineExecutionIT.aRejectedImageIsRegeneratedAndAnExhaustedClipWaitsForAPerson'`에서 단위 3/3, 통합 3/3을 확인했다. 최초 E2E에서 기술 QC 소수값의 정규화 오류가 발생해 JSON 바이트 해시로 수정했다. V1~V25는 임시 MariaDB 11.8에서만 적용했으며 새 migration은 없다.
- Fake 최신·구형 지침 E2E 2건에서 동결 입력, 요청 재개, 이미지→클립→편집→최종 파일 계보, 원장 보존 및 3,000원 이내를 확인했다. 이미지 탈락 재생성과 영상 재시도 한도 도달 시 사람 대기도 통과했다. 최종 Fake MP4는 38.77초, 1080×1920, 30fps H.264 및 AAC 48 kHz 스테레오였고, SHA-256은 `6748a37f81209287e5e0de036c6c8dbf12d01adf1b516918df4682893ed385ae`다. 무자막 스트림을 확인했다. 전체 CI·전체 리뷰는 이번 검증 범위에 포함하지 않았다.
- 회사 PC에서 `codex.cmd exec --help`의 이미지 첨부 옵션(Codex CLI 0.172.0)과 Claude Code 2.1.336의 버전·도움말을 확인했다. Claude 비대화형 미디어 입력과 두 CLI의 영상 직접 입력은 미확인이다. 운영 검증 시 원본 해시·프레임 좌표를 묶은 FFmpeg 프레임 입력을 검토하되 프레임 간 현상이나 음향에 대한 근거가 부족하면 사람 검토로 보낸다. 실제 구독 실행·추가 과금·Vision 결과 계약은 운영 전 확인한다. [Codex CLI 소스](https://github.com/openai/codex/blob/main/codex-rs/exec/src/cli.rs) · [Claude Code CLI](https://code.claude.com/docs/en/cli-reference)
- 운영 활성화는 집 Windows PC에서 별도 승인 후 진행한다. 기존 Worker 검증 공백(RV1 종결, V22→V23, 응답 유실·재시작, Windows Job Object), 실제 Vision·계정·권리·청구·미디어 검증 차단 항목은 이전 인수인계와 보고서를 따른다. 회사 PC에서는 Fake와 격리 DB만 사용한다. Linux 이전은 프로그램 완성과 첫 실제 영상 제작 이후 V2-06에서 검토하며, 집 PC 없는 Linux 단독 운영을 향후 선택지로 남긴다. 기존 Stock Analysis 서버 변경은 이번 범위 밖이다.

### V2-05C-IMPL6~8 최종 통합 준비 · IMPLEMENTED (2026-12-07 KST, Codex)

- 최종 통합 후보는 [Draft PR #11](https://github.com/Hjinsu/ai-studio/pull/11)이다. 대상은 `feat/v2-05c-local-worker`의 `9ec3446a85cda366f7add909760d7c9a72643f59`이며, 시작 시 회사 PC 작업 트리는 깨끗했고 로컬·원격 후보는 `279ac721181f94023c527da5653f042d30b41df9`로 일치했다. [PR #10](https://github.com/Hjinsu/ai-studio/pull/10)은 `1585056`에서 열려 있으며 미병합이다.
- `git merge-base --is-ancestor`로 `9ec3446 → 1585056 → 3687d9c → 482242c → e9b4491 → 26ee451 → e3dda27 → db30767 → 279ac72` 계보를 확인했다. IMPL8 최종 수정 `e3dda279b3a068f0dd277f5387ae06997278c960`이 포함된다. `git patch-id --stable`에서 `625556d`와 `e9b4491`이 동일한 패치로 확인되어 추가 적용을 생략했다.
- `gh pr view 11` 및 `gh run list`로 기술 기준 `279ac72`의 [CI 47538310777](https://github.com/Hjinsu/ai-studio/actions/runs/47538310777) 7/7을 확인했다. 이전 `db30767`의 Linux 백엔드 CI 실패 이후 `279ac72`에서 신규 설치·V5 업그레이드 시험의 V24·V25 기대값을 보완했다. 이번 세션 변경은 `STATE.md`와 `TASKS.md`이며, 문서 갱신 커밋의 CI는 PR #11에서 해당 HEAD로 확인한다. 기존 로컬 제품 시험은 재실행하지 않았다.
- IMPL9 기술 착수 기준은 `279ac721181f94023c527da5653f042d30b41df9`로 고정한다. 사용자 승인 전까지 IMPL9는 BLOCKED다. 이번 통합 준비 범위는 Git 계보와 최신 CI 확인이며, 사용자 결정에 따라 추가 전체 코드 리뷰·교차 검증은 생략했다. PR 병합은 별도 승인 사항이다.
- 운영 활성화 전에는 [기존 검증 보고서](https://github.com/Hjinsu/ai-studio/blob/abe19679497ef02cc46a43a92c510caee02a7a01/docs/reviews/V2-05C_IMPL6_8_CODEX_REVIEW.md)의 Worker `cd42deb..9ec3446` 검증 공백(RV1 종결, V22→V23, 응답 유실·재시작, Windows Job Object)과 실제 운영 차단 사항을 확인한다. 회사 PC는 개발·Fake 전용이고 실제 운영은 집 PC에서만 한다. 이번 작업에서 운영 DB migration 적용, 운영 PC 등록, 실제 구독 Worker 실행, 유료 API 호출 및 REAL 활성화는 없었다. 제작비 상한은 3,000원이다.

### V2-05C-IMPL8-FIX · 동결 지침 호환성과 철회 시험 격리 · IMPLEMENTED (2026-12-06 KST, Codex)

- 기준 `26ee451f7f415a5ae85f532db648578cae66b2e5`, 브랜치 `fix/v2-05c-impl8-compatibility`, 제품·시험 수정 `e3dda279b3a068f0dd277f5387ae06997278c960`. [독립 검증 RV678-01·02](https://github.com/Hjinsu/ai-studio/blob/abe19679497ef02cc46a43a92c510caee02a7a01/docs/reviews/V2-05C_IMPL6_8_CODEX_REVIEW.md)
- RV678-01: 기존 RENDER 재개와 QC는 저장된 편집 입력 SHA를 확인하고 그 입력에 적힌 버전의 배포 원문·SHA를 검증한다. 같은 버전으로 현재 미디어 입력을 재구성해 동결 SHA를 대조한다. 최초 발행에 v2를 사용한다. 지원하지 않거나 원문이 검증되지 않은 편집 지침은 `MEDIA_EDIT_GUIDANCE`로 보류하며 Worker도 해당 지침으로 CLI를 시작하지 않는다. 기존 입력·계획·미디어 및 비용 원장을 보존한다. 구버전 원문은 파일 변경 없이 기존 지침 manifest에 해시를 추가했다. 변경 제품 파일은 `LocalWorkerMain`, `GuidancePacks`, `EditDirector`, `AttemptRender`, 편집 manifest다.
- RV678-02: 철회 시험의 직접 Hub 호출은 정상 서버 handshake를 우회해 이전 교환을 남겼다. 철회·채택 불가 단언 뒤 실제 handshake의 `forgetInstance` 정리를 실행하고 이전 요청의 busy 해제, Codex 취소 상태, 열린 교환 0건을 확인한다. PASS의 기존 개수 단언과 동일 토큰 재생을 유지했다. 같은 제품 인스턴스의 기존 quiet 회수 계약을 유지한다.
- **수정 전**: 별도 detached worktree의 `26ee451`에 v1 저장 데이터 fixture만 적용하고 `./gradlew.bat :backend:integrationTest --tests '*LocalWorkerE2eIT' --tests '*LocalWorkerEditReviewIT'` 실행. 4/6 통과, 2 실패. v1 적용 뒤 RENDER가 최신 입력으로 덮으려다 `ck_pet_plan`에 걸려 `MEDIA_INTERRUPTED`로 대기했다. 철회 시험 다음 PASS 시험의 `hub.open()`은 기대 0, 실제 1이었다.
- **수정 후**: Windows JDK 21·격리 MariaDB 11.8·로컬 FFmpeg. `./gradlew.bat :backend:test --tests '*EditDirectorGuidanceTest' --tests '*MigrationConventionTest' --tests '*UserWorkerFlowTest' --tests '*EditReviewTest' --tests '*SkillGuidanceTest' --tests '*SubscriptionCliTest' :backend:integrationTest --tests '*DatabaseUpgradeIT' --tests '*LocalWorkerEditReviewIT' --tests '*LocalWorkerFailureIT' --tests '*LocalWorkerE2eIT' --tests '*OperatingWorkerApprovalIT' --tests '*RealWorkerApprovalsIT'` 성공. 단위 30/30, 통합 17/17. EDIT 묶음 4/4, 신규 v2·기존 v1 Fake MP4 2/2. 동결 SHA·revision·MP4 계보·공급자 operation과 비용 보존을 확인했고 기존 migration·Worker 시험 수정 6건을 유지했다.
- **시험 경계**: v1 원문으로 인코딩한 기존 ISSUED 행과 만료 lease를 격리 DB에 준비한 저장 데이터 호환성 시험이다. 실제 Fake 작성·검수·FFmpeg RENDER·QC·최종 다운로드를 거친다. 두 앱 바이너리의 교체와 운영 환경은 미검증이다. SQL migration 변경 없음. V24·V25는 임시 MariaDB에서만 적용하고 서버 종료. `git diff --check`와 gitleaks 통과.
- **다음**: `26ee451..e3dda27` 한정 독립 재검증 후 최신 후보로 Draft PR을 열어 CI 7/7을 확인한다. PR #10은 `1585056`에서 열려 있고 미병합이다. 사용자 별도 통합 승인 시 조상을 보존하는 순서 `1585056 → 3687d9c → 482242c → e9b4491 → 26ee451 → e3dda27 → 문서 HEAD`로 반영한다. `625556d` 패치는 후보에 이미 포함됐다. 이전 Worker 독립 검증 공백 `cd42deb..9ec3446`의 RV1 종결·V22→V23·응답 유실/재시작·Windows Job Object, 실제 검증 차단 사항과 IMPL9 보류는 위 검증 보고서를 따른다. 제품 승인 상태 변경 없음.

### V2-05C-IMPL7-TEST-FIX · 기존 시험 실패 6건 · IMPLEMENTED (2026-12-05~06 KST, 집 PC, Codex)

- **기준과 체크포인트**: 원격 IMPL6 `1585056`, IMPL7 `3687d9c`, IMPL8 `482242c` 확인. IMPL7 수정 `625556d`는 `fix/v2-05c-impl7-test-regressions`에 푸시했다. IMPL8 기준에서 분기한 `fix/v2-05c-impl8-impl7-regressions`에는 `git cherry-pick -x 625556d`로 동일한 시험 수정 `e9b4491`을 적용했다. 이후 IMPL8 반영은 승인 시 원격 HEAD를 재확인한 뒤 후보의 검증된 커밋을 적용한다. HEAD가 `482242c`이면 후보로 fast-forward할 수 있다.
- **원인과 변경 파일**: `MigrationConventionTest.java`에 V24·V25의 LF 기준 SHA-256과 두 migration이 명시한 해시 열 5개의 `ascii_bin` 허용을 등록했다. `DatabaseUpgradeIT.java`는 V1에서 시작한 이력에 V24·V25를 추가하고, V11→V25의 적용 건수를 12→14, V20→V25의 적용 건수를 3→5로 갱신했다. `UserWorkerFlowTest.java`는 이전 4인자 `adopt`를 모킹해 실제 6인자 호출이 Mockito 기본값 `false`를 반환하고 `ALREADY_APPLIED`가 됐다. 6인자 호출을 모킹하고 정확히 한 번 호출되는지 확인한다. 제품 코드 및 기존 migration SQL의 diff는 없다.
- **수정 전**: 두 기준에서 `gradlew.bat :backend:test --tests '*MigrationConventionTest' --tests '*UserWorkerFlowTest'`는 11건 중 3건 실패, `gradlew.bat :backend:integrationTest --tests '*DatabaseUpgradeIT'`는 3건 모두 실패했다.
- **수정 후 IMPL7**: `gradlew.bat :backend:test`는 548건 중 통과 544·실패 0·조건부 건너뜀 4. `gradlew.bat :backend:integrationTest`에 `--tests`로 `*DatabaseUpgradeIT`, `*OperatingWorkerApprovalIT`, `*RealWorkerApprovalsIT`, `*LocalWorkerE2eIT`, `*LocalWorkerFailureIT`를 지정해 12/12 통과했다. 이 중 업그레이드 3/3과 Fake 최종 MP4 E2E 1/1을 확인했다.
- **수정 후 IMPL8 후보**: `gradlew.bat :backend:test`는 561건 중 통과 557·실패 0·조건부 건너뜀 4. 두 브랜치의 건너뜀은 Linux 전용 1, 미설정 FFmpeg fixture 2, 수동 실행용 fixture 생성 도구 1이다. IMPL7과 동일한 통합 시험은 12/12 통과했다. 같은 실행에서 추가한 `*LocalWorkerEditReviewIT`는 3/4 통과했다. PASS 채택 시험의 마지막 `hub.open()` 단언에서 기대 0, 실제 1을 기록했다. `gradlew.bat :backend:integrationTest --tests '*LocalWorkerEditReviewIT'` 단독 재실행은 원본 `482242c`와 후보 모두 4/4 통과했다. 묶음 실행에서 관측된 교환 정리 타이밍은 IMPL8 독립 검증 항목으로 남긴다.
- **집 PC 및 DB**: S: scratch, Temurin 21.0.13(Gradle 실행에 지정), Node 24.19.0, FFmpeg/FFprobe 9.1, MariaDB 11.8.2, NOVA 1.1 원본·등록본 경로 및 `ifnova-audio-2026-12-ops-r2` 155개 확인. 새 loopback 임시 MariaDB에서만 Flyway V25까지 적용했다. 기존 UI 시험 DB는 V21 checksum 갱신만으로 backfill이 보장되지 않아 재사용하지 않았다. 운영 DB에는 접속하지 않았다.
- **다음 검증**: IMPL6 ADR-098 독립 검증 후 IMPL7과 이 시험 수정을 별도 세션에서 검토한다. IMPL7은 등록·기동 확인, 승인 범위와 단건 소비, 철회와 채택 경합, 재시작 안전성이 대상이다. IMPL8은 지침 팩 동결, Codex 검수와 Claude EditPlan, Fake MP4 경로를 검토한다. 최신 PR HEAD CI와 사용자 제품 승인 후 순차 통합한다. 실제 구독 CLI와 REAL 실행 검증은 별도 승인 범위다.

### V2-05C-IMPL8 · Claude·Codex 실제 Skill 실행 경로 · IMPLEMENTED (2026-12-04 KST, 회사 PC, Claude Code)

**상태: IMPLEMENTED(Fake·L0 범위).** 독립 검증·사용자 제품 승인 대기. 실제 구독 실행(L1/L2 REAL)은 열지 않았다. IMPL6·IMPL7 승인 상태는 바꾸지 않았다.

- 브랜치 `feat/v2-05c-real-skill-execution`(Codex 중단분 인수, 기준 `3687d9c`). 체크포인트 `27a90bc`(지침 팩), `84b7274`(Codex EditPlan 검수), 이 기록 커밋.
- **Skill 원본**(설치·실행 없음, ADR-082·W3). 고정 커밋에서 받아 설계의 git blob과 대조했다(YouTube 5/5, 편집 3/3).
  - YouTube Agent: `Jakeschincariol/youtube-agent-skill` `a2feb2104981a375ffd4f87ee04f4f5344ac43c6`, v1.0.0, MIT → `backend/src/main/resources/content-intelligence/youtube-agent/`(`script.md`, `NOTICE`, `manifest.json`).
  - 편집: `iamaanahmad/agents-video-editing-skills` `981466bd…`(audio-mixing, video-qa), `agenticluke/claude-skill-video-editing-plus` `51d66619…`(skill/SKILL.md), MIT → `backend/src/main/resources/edit/`(`edit-director-guidance-2.md`, `NOTICE-video-editing`, `manifest.json`).
  - `GuidancePacks`가 manifest(전체 커밋·blob, 라이선스, 파일 SHA-256)와 다르거나 고지가 없으면 팩을 쓰지 않는다.
- **Claude YouTube 지침 연결**: 새 `v2-media-3` 요청의 SCRIPT 동결 지시문에만 `script.md`를 넣는다. 위치는 채널 전략 아래이고, 버전 `…+yt-agent-guidance-1+a2feb21`이 동결 해시에 포함된다. DISCOVER·RESEARCH·SCENES와 기존 요청은 그대로다. 장면 프롬프트·캐릭터 동작·재질·타임라인은 기존 SCENES 계약(`scenes-plan-2`, SoundEvent)을 그대로 쓴다.
- **Codex 대본·장면 검수**: 기존 계약(`script-verdict-1`, 제한된 REVISE, 보류)을 그대로 쓴다. 변경은 REAL 어댑터의 역할별 지시문뿐이다.
- **Claude 편집 Skill**: `edit-director-guidance-2` = 기존 `-1` + 추출 원칙. 명령·자막·−14 LUFS는 제외하고 −16 LUFS를 유지한다.
- **Codex EditPlan 검수(신규)**:
  - EDIT 교환이 Claude → Codex 두 역할이 됐다. 같은 claim·lease·L1/L2·begin/ended·실패 계산을 쓰고, Codex는 Claude 정상 종료 뒤에만 시작한다.
  - Codex는 판정만 낸다(`PASS|REVISE|BLOCK`, 고정 9항목, 지적). Worker가 계획 바이트 SHA-256에 묶은 `edit-review-1`을 `editReview/`에 쓴다.
  - 서버 검증과 그 계획에 묶인 완전한 PASS가 모두 있어야 채택한다.
  - 거부되면 같은 입력의 다음 차수에 사유를 `feedback`으로 주고, 한도를 넘으면 사람 대기가 된다.
- **실행 안전성**: IMPL7 계약(등록·기동 확인·L1/L2·철회·만료·해시·서명 loopback·lease·Job Object·환경 허용 목록·감사)은 바꾸지 않았다.
  - 추가: Worker는 요청 파일의 `instructions`/`guidance`가 적힌 SHA-256과 다르면 CLI를 실행하지 않는다.
  - Claude `is_error` 결과(사용량 한도 포함)는 결과가 아니라 실패다.
- **API·DB·OpenAPI**: 변경 없음(migration 없음). loopback claim 응답에 선택 필드 `feedback`, Worker 옵션 `--fake-edit-verdict`, 설정 `ai-studio.local-worker.fake-edit-verdict`가 추가됐다.
- **시험**(격리 MariaDB 11.8.2 127.0.0.1:3307, scratch, 종료함; FFmpeg 9.1; Git 밖 V2-04 fixture):
  - 신규 단위: `SkillGuidanceTest` 4, `EditReviewTest` 5, `SubscriptionCliTest` +4(총 8). 모두 통과.
  - 신규 통합: `LocalWorkerEditReviewIT` 4/4. PASS 1회 채택·응답 유실 재전송, REVISE→feedback→BLOCK→사람 대기, 다른 계획 판정·판정 누락 거부, 실행 중 grant 철회 시 Codex 시작 거부·채택 없음.
  - 회귀 통합: `LocalWorkerE2eIT` 1/1(DISCOVER→MP4, Codex PASS 판정 파일과 계획 바이트 일치 확인), `LocalWorkerFailureIT` 5/5, `RealWorkerApprovalsIT` 1/1, `OperatingWorkerApprovalIT` 2/2, `AttemptPipelineRequestIT` 4/4, `AttemptPipelineExecutionIT` 25/25, `AttemptProductionE2eIT` 3/3, `ScriptApprovalIT` 6/6.
  - 전체 단위 561: 실패 3, 건너뜀 2. **실패 3건은 기준 `3687d9c`에서도 같다**(별도 체크아웃으로 확인): `UserWorkerFlowTest.scriptRoundTrip…`(ALREADY_APPLIED), `MigrationConventionTest` 2건(V24·V25 미등록, `operating_pc_registration.environment_sha256` collation). `DatabaseUpgradeIT` 3건도 V24·V25 기대값 미갱신으로 실패한다. IMPL7 잔여이며 IMPL8에서 고치지 않았다.
- **실제 구독 실행 전 차단**:
  - 설계 §3-5 D3: 추가 과금 차단 근거와 사용자 수용.
  - §4-6 Windows 격리 근거.
  - CLI 사용량 한도·크레딧 응답 형식의 공식 확인(지금은 일반 실패로 센다).
  - 실제 CLI 경로·해시 등록(집 PC).
  - 이미지·영상 첨부 지원 미확인(§7-2). 편집 입력은 JSON만이다.
  - 위 IMPL7 잔여 시험 실패 수정.
- **IMPL9 전 필수**: IMPL6(PR #10)·IMPL7·IMPL8 독립 검증과 제품 승인, 위 시험 실패 해소, 브랜치 통합 순서 결정.
- **독립 검증 대상**: `3687d9c..HEAD`.
  - `GuidancePacks`와 두 manifest·NOTICE(원본 blob 대조 포함), `WorkerInstructions.freezeAttempts/youtubeAgent`, `EditDirector.guidance`
  - `LocalWorkerHub`(EDIT 역할·`submittedEdit`·`feedback`), `EditReview`, `EditTasks.feedback`
  - `LocalWorkerMain.edit/guidanceIntact/reviewEnvelope`, `SubscriptionCli.instructions`, `FakeCli`
- **재개 방법**: 격리 MariaDB 3307과 `AI_STUDIO_IT_DB_*`, `AI_STUDIO_TEST_FFMPEG_DIR`·`FIXTURE_ROOT`·`FONT`를 설정한다. 그다음 `./gradlew :backend:integrationTest --tests '*LocalWorkerEditReviewIT' --tests '*LocalWorkerE2eIT' --tests '*LocalWorkerFailureIT'`를 실행한다.

### V2-05C-IMPL7 · 운영 Worker 실행 승인 구현 (2026-12-04 KST, Codex)

**상태: IMPLEMENTED · 독립 검증 및 사용자 제품 승인 대기.**

- 구현자 표적 시험은 고유 기준 백엔드 단위·계약 27/27과 통합 28/28을 통과했다. 통합은 `DiscoveryExecutionIT` 17, 운영 등록·기동 2, 운영 권한 2, Fake 제작 E2E 1, Fake 실패·재시작 5, REAL 승인 fixture 1이다. 최신 수정 후 signed session 6건과 REAL 승인·Fake E2E·실패 회귀 7건을 다시 실행했다. 실패·skip 0이다.
- 명령: `gradlew.bat :backend:test --tests '*LocalWorker*Test' --tests '*RealCliGateTest' --tests '*SubscriptionCliTest' --tests '*CliRunnerTest' --tests '*OpenApiContractTest'` 및 `:backend:integrationTest`에 위 통합 클래스 필터를 적용했다. 격리 MariaDB 11.8에만 V25를 적용했고 사용한 인스턴스를 종료했다.
- OpenAPI lint(기존 경고 2건), 생성 타입 일치, 프런트 typecheck·lint, staged gitleaks 통과. 새 구현 브랜치는 원격에 푸시한다. 기존 `CI` 워크플로의 push 대상 목록에는 이 브랜치가 없어 새 브랜치 CI를 실행하지 않았다.

브랜치 `feat/v2-05c-production-worker`, 기준 `15850564490b3574726bcf24bac299eb8daad513`, 등록·기동 확인 체크포인트 `dee6de0811f9f5590f5c986c45c949dd237ef392`. 승인된 체크포인트는 원격에 반영했다. IMPL6의 승인·PR #10은 기존 상태를 유지한다.

- 집 PC를 유일한 운영 PC로 확정했다. 회사 PC에서는 개발, Fake 및 루프백 임시 DB만 사용했다. 집 PC에서 생성할 설치 UUID·DPAPI 파일·운영 자격 증명은 운영 가이드에 절차만 남겼다. [집 PC 최초 운영 등록](docs/guides/OPERATING_WORKER_HOME_PC.md)
- V25는 기존 요청 grant와 Worker 실행에 승인 버전·스코프를 추가하고 REAL 기능 정책을 기본 OFF로 설치한다. L1은 버전별 한 요청·한 작업이며 최초 begin의 교환·시도·lease에 묶인다. 유효한 L1 결과 채택과 별도 L2 정책 승인이 있어야 새 사용자 제작 시작에서 L2 grant를 만든다.
- 기존 signed loopback과 lease를 재사용한다. 기능 및 요청 철회·만료, 범위, 운영 설치·현재 기동, 포맷·파일 무결성을 확인한다. AUTHORIZED→STARTING은 DB 잠금과 상태 비교로 1회만 허용한다. 최신 권한을 실행 직전에 재확인하고, heartbeat에서 취소하고, 채택 트랜잭션에서 검증한다. 실행 시작과 철회 사이 OS 경계의 불확실성은 기존 종료·미확정 보류 처리로 관리한다.
- 관리자 정책·단건 승인·철회 API, OpenAPI/생성 타입, 최소 SQL 권한, 감사가 추가됐다. readiness 근거는 앱 계정으로 수정할 수 없다. 운영 실제 구독, 유료 API, 운영 DB 변경 및 REAL 활성화는 수행하지 않았다.
- 독립 검증 초점은 잠금 순서, L1 단건 소비와 L2 사용자 시작, 부팅과 grant 독립성, 공유 DB의 모드 격리, 결과 채택의 철회 경합, 재시작 안전성이다. 실제 운용은 IMPL6 통합·제품 승인, D3 근거, 별도 사용 승인 이후에만 진행한다.

### V2-05C-IMPL7 · 운영 PC 등록 및 시작 확인 (2026-12-04 KST, Codex)

브랜치 `feat/v2-05c-production-worker`, 기준 `15850564490b3574726bcf24bac299eb8daad513`. IMPL6 독립 검증·제품 승인은 PR #10에서 별도로 남아 있다.

- 관리자 CLI `register-worker-pc`·`revoke-worker-pc`와 운영 Worker 시작 확인 API/화면을 구현했다. 지정된 운영 설치만 등록할 수 있으며 DPAPI 파일을 현재 Windows 계정에 묶는다. V24에는 등록 시 확인한 실행 환경의 SHA-256만 추가한다.
- 실행 경로·해시, Java 21, FFmpeg/ffprobe 보호 실행 준비, 교환 및 scratch 쓰기, 음원과 캐릭터 카탈로그 읽기 조건을 검증한다. 시작 확인은 관리자 세션과 CSRF를 요구하며 boot ID에 묶인다. 철회 및 다른 기동의 확인은 기존 기동의 권한을 해제한다.
- 기존 Fake 자동 진행, lease와 loopback 핸드셰이크를 재사용한다. 현재 제품의 REAL 실행기는 닫혀 있다. 설계 §3-5 D3의 허용·과금 차단·권한 증거가 확정되지 않아 운영 L1/L2 정책 입력, 요청별 승인과 REAL begin/heartbeat/채택 연결은 남아 있다. 시작 확인을 작업 승인으로 사용하지 않는다.
- 기존 보안 기술 부채: 프런트엔드 잠금 및 설치의 `cross-spawn@7.0.6` (eslint@10.15.0)은 개발 의존성 경로에 있으며 보안 감사에서 critical로 보고됐다. 프런트엔드 설치·빌드·테스트 및 CI 도구 경로가 점검 대상이다. 운영 배포 전에 수정 버전과 의존 경로를 검증하고 별도 변경으로 갱신한다.
- 구현자 검증: 백엔드 단위·OpenAPI 계약 20/20 및 격리 MariaDB 통합 10/10. 통합 대상은 운영 등록·시작 2, Fake 제작 E2E 1, Fake Worker 실패·재시작 5, 운영 DB 권한 2다. Flyway V24는 임시 DB에만 적용하고 서버를 종료했다. 프런트 typecheck·lint·build, Vitest 117/117, 운영 Worker Edge E2E 3/3(라이트·다크·모바일, 응답 유실 재조회) 및 생성 타입 일치·gitleaks 통과. 신규 브랜치 원격 CI와 독립 검증은 미실행.

### V2-05C-IMPL6-FIX4 · RV4-01 관리자 종결 경로 (2026-12-04 KST, Codex)

**상태: IMPLEMENTED · Claude 독립 검증 및 사용자 제품 승인 대기.**

사용자가 ADR-098과 FIX4 착수를 승인하고 구현을 Codex에 이관했다. 기준 `b084589404337dadec965abdfcb6c572c257eaec`, 이전 제품 검증 `10e6b8d`, 독립 RV4 `6ddb034`. 구현 브랜치는 `integ/v2-05c-legacy-billing`, [PR #10](https://github.com/Hjinsu/ai-studio/pull/10)이다.

- 결정표 E 및 §24-2 규칙 4·5의 조사·공급자 증거 계약에 맞춰 `EFFECT_PROOF_UNOWNED`에서만 관리자 종결을 허용한다. `ProductionChargeRecoveryController`가 관리자 세션/CSRF 및 키 형식을 재사용한다. API는 `POST /api/v1/production-requests/{id}/operations/{operationId}/charge-verification`이다.
- `AttemptMediaWork`, `NanoBananaSceneImages`, `FalQueueSupplier`, `EffectAttemptService`와 비용 mapper에서 시도 소속·요청 해시·발송 binding·저장 SHA·job을 확인한다. 잠금 밖의 Billing Events 조회 결과를 잠금 아래 다시 대조하고 유일한 실제 청구액만 기존 예약 한도 안에서 정산한다. `EXECUTED_FAILED` 영수증 수립 뒤 Worker가 적용하고 기존 사람 승인으로만 재시도를 허용한다.
- 항목의 기존 증거와 최초 기한을 보존한다. 새 증거는 operation에 기록하고 감사에는 두 SHA, job, 금액, 사유, 관리자, 결과를 남긴다. 감사 기록의 명령 키 해시와 지문으로 재생한다. 기존 원장 event key를 유지하고 증거·정산·감사를 단일 트랜잭션으로 확정한다. 미디어 채택과 신규 발송은 0회다.
- `NanoBananaRecoveryIT`, OpenAPI 및 생성 타입, 오류 라벨, Worker 가이드를 갱신했다. DB migration 변경 없이 격리 MariaDB에서 기존 V23까지 적용한다. 운영 DB 변경, 실제 유료 API/구독 Worker 실행, REAL 활성화 및 PR 병합은 범위 밖이다.
- 수정 전 `b084589` 별도 worktree의 격리 통합 재현은 UNKNOWN 상태에서 관리자 API의 기대 204에 대해 실제 404였다.
- 구현자 표적 검증: `gradlew.bat :backend:test --tests '*NanoBananaSceneImagesTest' --tests '*OpenApiContractTest' :backend:integrationTest --tests '*NanoBananaRecoveryIT' --tests '*EffectAttemptIT' --tests '*ProductionCostIT' --tests '*ProductionGrantsIT' --tests '*NanoBananaAttemptIT'` 성공. 단위/계약 23/23, 통합 55/55(Nano 복구 18, EffectAttempt 22, ProductionCost 9, 운영 권한 2, Nano 연결 4), 실패·skip 0. MariaDB 11.8 루프백 격리 인스턴스를 종료했다. 전체 로컬 스위트는 반복하지 않았다.
- OpenAPI 린트, 생성 타입 일치, 프런트엔드 typecheck·lint, diff 검사 및 gitleaks 통과. OpenAPI 린트에는 기존 경고 2개가 남아 있다. `npm audit`는 변경하지 않은 프런트엔드 의존성 `cross-spawn`의 critical 1건을 보고했다. 최신 CI는 [PR #10 checks](https://github.com/Hjinsu/ai-studio/pull/10/checks)에서 구현 커밋을 기준으로 확인한다.
- 다음 검증은 구현에 참여하지 않은 Claude 세션에서 실시한다. 관리자 권한과 금액 입력 거부, 증거 소속·만료 경계, 동시 요청/Worker 경합, 원장·감사 롤백 및 멱등성, 기존 비용 가드와 최신 PR CI를 검토한다. 제품 승인 상태는 그대로 유지한다.

### V2-05C-IMPL6-FIX3 · RV3-01·Linux CI 수정 · IMPLEMENTED (2026-12-04 KST, 집 PC 구현 → 회사 PC 검증 완료)

**상태: IMPLEMENTED.** 독립 재검증·사용자 승인 전이며 승인 상태는 바꾸지 않았다. 기준 `a780983`, Codex 리뷰 `835e59c`(`review/v2-05c-impl6-codex-rv3`, `docs/reviews/V2-05C_IMPL6_CODEX_RV3.md`), 코드 커밋 `bbebaeb`(집 PC 체크포인트), PR #10(base `feat/v2-05c-local-worker`, 병합 금지). 스키마·migration·OpenAPI·프런트 변경은 없다.

- RV3-01 수정(코드 완료, 로컬 테스트 통과): 저장된 청구 증거를 신뢰하기 전의 소속 검증을 공통화했다.
  - `EffectAttemptService.ownProof()`가 증거 JSON 무결성, 발송된 시도 소속, 운영 요청 해시, 시도의 공급자 job ID를 확인한다. `proved()`와 `recoverFiles()`(로컬 staged 복구·기한 경과·취소·observe 뒤 채택과 정산 트랜잭션)가 모두 이것을 쓴다. 소속이 아니면 `unowned()`로 operation을 UNKNOWN(관리자 복구 대상)으로 두고 아무것도 채택·정산·다운로드하지 않는다. 증거는 삭제하거나 바꾸지 않고, 재발송도 없다.
  - Nano 전용으로 발송 binding 경로(`fal:fal-ai/nano-banana-2/edit`)와 증거 문구 `request=<job>`을 확인한다(`NanoBananaSceneImages.ownsProof()`). `AttemptMediaWork.queryImage()`는 PROVEN이면 이 검사를 로컬 복구·기한 처리(`recoverFiles`)보다 먼저 한다. `charge()`는 binding 경로가 다르면 청구를 기록하지 않는다(`FAL_ROUTE_UNPROVED`).
  - FIX2와 달라진 점: 저장 증거가 소속 검증에 실패하면 Billing Events 재조회로 넘어가지 않고 UNKNOWN으로 관리자에게 넘긴다. 재조회 결과가 그 잘못된 증거로 정산되는 경로를 막기 위해서다. 리뷰어 확인이 필요하다.
- RV3-01 회귀 테스트: `NanoBananaRecoveryIT` +2(총 14), `NanoBananaSceneImagesTest` +1(총 15).
  - (1) 요청 해시가 다른 증거, (2) job ID가 다른 증거, (3) binding이 다른 증거를 각각 기한 경과와 함께 시험했다. 결과는 `EFFECT_UNKNOWN`, USD operation `UNKNOWN`, USD 정산 0, 인식 100원(나레이션만), 증거·기한 불변, FINAL 자산 0, 다운로드 추가 0, POST 1이었다.
  - (4) 잘못된 증거로 로컬 staged 파일 복구: 채택 0, 정산 0이었다.
  - 정상 증거의 기한 경과(1회 정산 200.5원)와 일반 복구는 기존 시험으로 유지된다.
  - 수정 전 `a780983`에서는 (1)이 `MEDIA_EXECUTED_FAILED`로 정산되고(Codex 재현) (4)는 채택되어 2건 실패한다. 수정 후 14/14 통과다. (1)이 루프 첫 사례라 (2)·(3)의 수정 전 결과는 따로 확인하지 않았다.
- Linux CI 실패(ProductionGrantsIT 2건) 원인과 수정:
  - 집 PC에서는 Actions 로그를 인증 문제로 읽지 못해 로컬 재현으로 원인을 찾았다(아래).
  - 같은 서버 옵션(`--max-connections=300`, CI 컨테이너와 동일)의 로컬 전체 통합 실행에서 같은 2건이 실패했다. 최하위 원인은 `ProductionGrantsIT`의 정적 `TestDatabases.create()`에서 난 `java.sql.SQLException: Too many connections`였다. 서버 상태는 `Max_used_connections=301`, `Connection_errors_max_connections=81`이었다.
  - 원인 분석: IT 클래스 37개가 각자 DB를 만들어 거의 모두 별도 Spring 테스트 컨텍스트가 된다. Spring 기본 컨텍스트 캐시는 32개를 열어 두고, 각 컨텍스트의 Hikari 풀이 기본 10개 연결을 유지한다. 그래서 늦게 실행되는 클래스가 연결을 거부당한다. 이번 브랜치의 `NanoBananaRecoveryIT` 추가로 한도를 넘었다.
  - 수정: 테스트 전용 `backend/src/test/resources/spring.properties`에 `spring.test.context.cache.maxSize=8`을 두었다. 쫓겨난 컨텍스트는 닫히고 풀도 닫힌다. 운영 설정, DB 권한, 연결 한도, 테스트 assertion은 바꾸지 않았다.
  - 수정 후 같은 조건의 전체 실행(집 PC): 단위 547(건너뜀 2), 통합 406(건너뜀 1: 라이브 Edge) 통과. ProductionGrantsIT 2/2 포함.
  - **측정 재실행(회사 PC, `bbebaeb`)**: 새로 초기화한 격리 MariaDB 11.8.2(127.0.0.1:3307, scratch datadir, `--max-connections=300`, utf8mb4_unicode_ci, UTC; 3306 작업 DB 미사용). 시작 직후 `Max_used_connections=1`. `./gradlew :backend:integrationTest --rerun-tasks --continue`(FFmpeg 9.1, Git 밖 V2-04 fixture·NotoSansKR 글꼴) → BUILD SUCCESSFUL 20분 36초. 통합 406, 실패 0, 오류 0, 건너뜀 1(`PlanningExecutionIT.liveEdgeConnectsTheFrontendToTheActualServer`, 기존과 동일). `NanoBananaRecoveryIT` 14/14, `ProductionGrantsIT` 2/2. 종료 후 `Max_used_connections=90`(수정 전 301), `Connection_errors_max_connections=0`, `Aborted_connects=0`.
- PR #10 CI(HEAD `bbebaeb`, run 47149932763): **7/7 통과**. Backend Linux(unit+integration) 5분 33초 — `:backend:integrationTest`가 캐시 없이 실행되어 BUILD SUCCESSFUL. Backend Windows, Frontend ubuntu/windows, Frontend E2E Edge, OpenAPI, gitleaks 모두 통과. 이 기록 커밋(문서만)으로 새 CI가 다시 돈다.
- 실행·미실행 구분:
  - 완료: Nano 단위 15/15, `NanoBananaRecoveryIT` 14/14, 수정 전 대조(`a780983`, 2건 실패), 전체 단위 547(집 PC), 전체 통합 406 측정 실행(회사 PC), PR #10 CI 7/7.
  - 미실행: 회사 PC 전체 단위 재실행(코드 변경 없음, CI Linux·Windows 단위 통과로 갈음), 표적 IT 별도 실행(전체 실행에 포함), (2)·(3)의 수정 전 결과, gitleaks 외 보안 검사. 실제 유료 호출·운영 DB·REAL·구독 Worker는 실행하지 않았다. NOVA 원본은 쓰지 않았고 기존 fixture만 썼다.
- 독립 재검증 범위: `a780983..bbebaeb`. `EffectAttemptService.ownProof/owned/unowned/recoverFiles`, `NanoBananaSceneImages.charge/ownsProof/files`, `AttemptMediaWork.query/queryImage`, `backend/src/test/resources/spring.properties`, `NanoBananaRecoveryIT`·`NanoBananaSceneImagesTest`. 특히 저장 증거 소속 불일치 시 Billing Events 재조회 없이 UNKNOWN으로 넘기는 FIX2 대비 변경의 타당성.
- 다음 작업: Codex 독립 재검증(RV3-01·CI 원인), 그 뒤 사용자 승인. PR #10 병합 금지.
- 다른 PC 재개 시: 격리 MariaDB 3307을 `docs/guides/LOCAL_TEST_GUIDE.md` §2대로 띄우고 `AI_STUDIO_IT_DB_*`, `AI_STUDIO_TEST_FFMPEG_DIR`, `AI_STUDIO_TEST_FIXTURE_ROOT`(`<V2-04 acceptance root>/fixtures`), `AI_STUDIO_TEST_FONT`(`<root>/downloads/font/NotoSansKR-Bold.otf`)를 지정해 `./gradlew :backend:integrationTest`.

### V2-05C-IMPL6-FIX2 · RV-01a/RV-01b 수정 · IMPLEMENTED (2026-12-03 KST, 집 PC)

- 기준 `57bb3c0`, Codex 독립 리뷰 `8231bea`(`review/v2-05c-impl6-codex-final`, `docs/reviews/V2-05C_IMPL6_CODEX_FINAL_REVIEW.md`). 두 결함만 수정했다. 스키마·migration·OpenAPI·프런트 변경은 없고, 승인 상태는 바꾸지 않았다.
- RV-01a(HIGH, 첫 다운로드 전 청구 증거 미커밋): Nano 조회를 두 단계로 나눴다.
  - `NanoBananaSceneImages.charge()`는 상태와 Billing Events만 조회하고, 묶음 없는 `Produced`를 반환한다.
  - `AttemptMediaWork.queryImage()`가 이를 기존 `EffectAttemptService.observe`(자체 트랜잭션, `AttemptFiles.prove`)로 커밋한다. 24시간 기한도 이때 고정된다.
  - 커밋이 끝난 뒤에만 `files()`가 결과 JSON과 파일을 읽는다. 외부 HTTP 동안 DB 트랜잭션이나 잠금을 잡지 않는다.
  - 커밋이 실패하면 예외로 그 실행이 끝나고 파일을 읽지 않는다. 파일 처리 실패나 중단은 이미 커밋된 증거를 되돌리지 않는다.
- RV-01b(MEDIUM, 저장된 증거가 있어도 청구 재조회 필요): 증거가 커밋된 시도는 `EffectAttemptService.proved()`로 저장 증거를 재사용한다. Billing Events는 다시 조회하지 않는다.
  - 재사용 조건: 같은 시도, 저장 증거 JSON 무결성, 운영 요청 해시, 시도의 공급자 job ID가 모두 일치해야 한다. 발송 binding 경로(`fal:fal-ai/nano-banana-2/edit`)도 같아야 하고, 증거 문구의 `request=<job>`도 확인한다.
  - 조건이 맞을 때만 그 job의 결과만 읽는다. 맞지 않으면 기존 청구 조회 계약을 쓴다(다른 증거면 기존 충돌 차단).
  - 청구액과 발송 당시 가격 버전은 저장값 그대로다. 증거 재기록·재발송·이중 정산은 없다. 기한이 지나면 기존 계약대로 늦게 온 파일을 채택하지 않는다.
- 변경 파일: `AttemptMediaWork`(`queryImage`), `NanoBananaSceneImages`(`poll` → `charge`·`files`), `EffectAttemptService`(`Proved`·`proved()`, `dispatchedPriceVersion()` → `dispatchPrice()`), `NanoBananaSceneImagesTest`(12→14), `NanoBananaRecoveryIT`(7→12).
- 커밋 경계 검증: 첫 파일 GET이 들어온 순간 테스트 전용 별도 연결(root DataSource, 앱 풀과 분리)로 조회했다. 커밋된 증거, 기한, `PROVEN`을 확인했다. 같은 트랜잭션 안의 값으로 판단하지 않았다.
  - 증거 UPDATE를 트리거로 실패시키면 다운로드 0, 증거 없음, 인식 100원이다. 다음 실행에서 커밋·채택되며 POST 1, 정산 1이다.
  - 다운로드 중 중단을 주입하면 증거와 `PROVEN`이 유지된다. 재개하면 같은 기한·같은 증거로 채택되고, 청구 조회 1회다.
- 저장 증거 재사용 검증: 증거 커밋 후 파일 503 → 파일 200·청구 503에서 IMAGE `SUCCEEDED`였다. 청구 조회는 계속 1회, POST 1, USD 정산 1, 합계 640.5원이었고 기한 불변, 계보는 발송 당시 가격 버전이었다. 다른 job·다른 요청 문구·다른 경로·binding 없음·증거 없음이면 아무것도 읽지 않는다(단위). 기한 경과 후에는 파일 200이어도 `MEDIA_EXECUTED_FAILED`, 200.5원, 다운로드 추가 0, FINAL 자산 0이었다.
- 수정 전후: 신규 IT 5건을 `57bb3c0` 코드(저장소 밖 추출)에서 실행하면 4건이 실패한다(첫 GET 시 증거 null, 커밋 실패에도 다운로드 1, 중단 후 증거 null, 청구 503에서 `RECOVERY_REQUIRED`). 기한 경과 시험은 수정 전에도 통과한다(기존 보호의 회귀 고정용). 수정 후 12/12 통과다.
- 테스트(JDK 21, 임시 MariaDB 127.0.0.1:3307, 작업 DB 미사용): 단위 64/64(`NanoBananaSceneImagesTest` 14, `SupplierContractTest` 22, `PaidOperationPolicyTest` 18, `RealBundlesTest` 4, `RealPaidItemsTest` 6), 통합 81/81(`NanoBananaRecoveryIT` 12, `NanoBananaAttemptIT` 4, `EffectAttemptIT` 22, `AttemptPipelineExecutionIT` 25, `AttemptPipelineRequestIT` 4, `AttemptProductionE2eIT` 3, `ProductionCostIT` 9, `ProductionGrantsIT` 2). 전체 스위트·프런트는 실행하지 않았다(표적 지시). gitleaks 검출 없음.
- CI: Draft PR(base `feat/v2-05c-local-worker` ← `integ/v2-05c-legacy-billing`)은 `gh`가 없어 만들지 못했다. 사용자가 브라우저에서 만들면 `ci.yml`의 `pull_request`로 실행된다. 결과는 미확인이다.
- 독립 검증 범위: `57bb3c0..`(이 작업의 두 커밋). 잔여: Codex 재검증, PR HEAD CI, ChatGPT 최종 검토, 사용자 승인.

### V2-05C-IMPL6-FIX · RV-01~03 수정 · IMPLEMENTED (2026-12-03 KST, 집 PC)

- 브랜치 `integ/v2-05c-legacy-billing`(worktree `../ai-studio-v2-05c-legacy-integ`), 기준 `d2a9cca`(제품 코드 `a1a69bf`). 리뷰 보고서 `docs/reviews/V2-05C_IMPL6_CLAUDE_REVIEW.md`(브랜치 `review/v2-05c-impl6-claude`)의 RV-01~03만 고쳤다. 승인 제품 브랜치·main에는 병합하지 않았다. 스키마·migration·OpenAPI·프런트 변경 없음.
- RV-01(청구 증거 우선): `NanoBananaSceneImages.poll()`은 Billing Events로 청구가 확인되면 파일을 읽기 전에 항상 `Produced`(청구액·증거)를 반환한다. 증거는 기존 `AttemptFiles.prove`로 한 번 기록되고 24시간 복구 기한이 그때 고정된다. 파일 결과는 `FalQueueSupplier.referenceOutput()`이 분류한다.
  - 다시 받을 수 있음(결과·파일 읽기 미완료, 5xx, 응답 유실, 로컬 인코딩 실패): 묶음 없음(null). 기존 계약대로 PENDING을 유지하고, 기한이 지나면 FAILED가 된다.
  - 쓸 수 없음(PNG 아님, 720×1280 미만, 손상, 결과 404·파일 404/410(만료), 이미지 수 1이 아님, 승인되지 않은 호스트): 빈 묶음. 기존 계약대로 즉시 `EXECUTED_FAILED`로 청구액을 한 번 정산하고 `MEDIA_EXECUTED_FAILED` 사람 판단으로 넘긴다.
  - 결정이 끝난 작업은 다시 조회하거나 내려받지 않는다. 재조회 때 증거 해시가 같아 이중 기록·이중 정산이 없고 재발송도 없다. 새 비용 처리 경로는 만들지 않았다.
- RV-02(채택 이미지 재사용): 시도 입력을 가격이 빠진 장면 이미지 정체성(`SceneImage`: 샷·프롬프트·참조 해시)으로 바꿨다. 가격 버전은 공급자 입력과 발송 기록에만 들어간다. `AttemptMediaWork`는 대상마다 가격을 정한다.
  - 이미 발송되었거나 종결된 시도: 그 예약(통화·최대액)을 그대로 쓴다(`EffectAttemptService.reserved`). 견적·예약·발송은 새로 하지 않는다.
  - 새 발송(첫 시도·승인된 재생성): `prepare()`가 현재 가격·권리·자격·참조 파일·환율을 다시 검증한다. 재시도 승인은 같은 입력을 요구하므로 가격이 갱신되어도 승인된 재생성이 막히지 않는다.
  - 이후 필수 비용 계산의 Nano 최대액은 승인 단가 기준 추정이다(견적 만료로 막히지 않음).
  - 재사용 이미지는 Wan 시작 전에 저장 파일 검증 읽기를 거친다. 변조되면 `MEDIA_INPUT_INTEGRITY`로 보류한다.
- RV-03(동결 가격 버전): Nano 발송은 dispatch를 확정하는 같은 트랜잭션에서 V2-04 `production_provider_binding`에 모드·경로·가격 버전을 기록한다. 복구된 결과 계보는 이 값을 쓴다. 기록이 없으면 결과를 채택하지 않고 기한까지 대기한다. 정산액은 청구 행 기준이라 변하지 않는다.
- 변경 파일: `FalQueueSupplier`(`referenceOutput`·`ReferenceOutput`, 다운로드 공통부 분리, LEGACY `download()` 동작 동일), `MediaSuppliers.referenceImageEstimate`, `NanoBananaSceneImages`, `AttemptMediaWork`(대상별 `Pricing`, Nano 시작 프레임 검증 읽기), `EffectAttemptService`(`Call.price`·`DispatchPrice`·`Reserved`, `reserved()`·`dispatchedPriceVersion()`, dispatch 트랜잭션의 binding 기록). 테스트: `NanoBananaSceneImagesTest`(8→12), 신규 `NanoBananaRecoveryIT` 7건.
- 수정 전후: 신규 `NanoBananaRecoveryIT` 7건을 수정 전 코드(`d2a9cca`를 저장소 밖에 추출)에서 실행하면 7/7 실패한다(`EFFECT_UNKNOWN`, 증거 미기록, 가격 변경 시 IMAGE `RECOVERY_REQUIRED`, 재발송 0, 변조 미검출). 수정 후에는 7/7 통과한다.
- 증거·정산 검증(IT): 다운로드 실패 후 4회 조회 동안 증거 해시와 복구 기한이 그대로였고 인식 비용 0, POST 1이었다. 재전달되면 0.067 USD(100.5원)를 한 번 정산하고 합계 640.5원이었다. 이후 조회에서는 다운로드·발송·정산이 없었다. 형식 불량·크기 미달·손상·파일 만료·결과 만료는 각각 200.5원(나레이션+청구액)으로 한 번 정산되고 `MEDIA_EXECUTED_FAILED`였으며, 재실행해도 다운로드·POST가 늘지 않았다. 기한이 지난 경우도 200.5원 한 번이다.
- 재사용 검증(IT): 채택 후 가격 버전 변경·견적 만료에서 IMAGE `SUCCEEDED`, USD 시도 1건, POST 1, 640.5원이었고 재사용 이미지가 Wan 시작 프레임이었다. 대기 중 SKU 변경 후 복구된 결과의 계보와 binding은 발송 당시 버전이었고 예약은 0.08 USD였다. 검수 탈락 뒤 재생성은 새 가격(0.09 USD 예약, binding 새 버전)으로 1회 발송되었고 합계 751원이었다. 만료 SKU의 새 요청은 `PROVIDER_PRICE_EXPIRED`로 발송하지 않았다. 변조된 저장 이미지는 `MEDIA_INPUT_INTEGRITY`로 막혔다.
- 테스트(JDK 21, 임시 MariaDB 127.0.0.1:3307, 작업 DB 3306 미사용, 한글 경로 worktree, FFmpeg 9.1·V2-04 fixture·글꼴):
  - 단위 87/87: `NanoBananaSceneImagesTest` 12, `SupplierContractTest` 22, `PaidOperationPolicyTest` 18, `RealBundlesTest` 4, `RealPaidItemsTest` 6, `RealProductionContractsTest` 4, `FakeProviderHttpTest` 1, `WorkspaceMediaStoreTest` 3, `MediaStagesTest` 9, `MoneyTest` 4, `AttemptShotMergeTest` 1, `JavaArgumentFileTest` 3.
  - 통합 113/113: `NanoBananaRecoveryIT` 7, `NanoBananaAttemptIT` 4, `EffectAttemptIT` 22, `AttemptPipelineExecutionIT` 25(고정 기한·receipt 재사용), `AttemptPipelineRequestIT` 4, `AttemptProductionE2eIT` 3(Fake E2E), `ProductionCostIT` 9(LEGACY 복구), `ProductionPortsIT` 11, `ProductMediaIT` 20, `LocalWorkerE2eIT` 1, `LocalWorkerFailureIT` 5, `ProductionGrantsIT` 2.
  - 전체 스위트와 프런트는 실행하지 않았다(표적 실행 지시). gitleaks 변경 파일 검출 없음. CI는 이 브랜치 push에서 실행되지 않는다(`gh` 미설치로 Draft PR 미생성).
- 독립 리뷰 범위: `d2a9cca..`(이 커밋). 특히 `EffectAttemptService.permit`의 binding 기록, `reserved()` 재사용 조건(발송 또는 종결된 시도만), `NanoBananaSceneImages.poll/files`의 분류, `AttemptMediaWork.sceneImage`를 본다.
- 잔여: 발송 전 예약만 된 시도(reserve 후 dispatch 전 중단)에서 가격이 바뀌면 기존 공통 동작대로 `RESOURCE_CONFLICT`(MEDIA_INTERRUPTED)가 난다. 이번 RV 범위 밖이며 보고만 한다. Codex 독립 리뷰, 사용자 승인, 운영 Nano SKU 등록·실제 소액 청구 대조, REAL 구성은 별도 승인 대상이다. 승인 상태는 바꾸지 않았다.

### V2-05C-IMPL6 종료 · 한글 경로 수정 · LEGACY 통합 준비 · IMPLEMENTED (2026-12-03 KST, 집 PC)

- 푸시: `codex/v2-05c-takeover`에 `ea412b4`(Nano 연결)와 `6fad178`(한글 경로 수정)을 올렸다. 통합 검증 브랜치는 `integ/v2-05c-legacy-billing`(worktree `../ai-studio-v2-05c-legacy-integ`)이고, 병합 커밋은 `a1a69bf`(= `6fad178` + `origin/feat/v2-05-legacy-cost-safety` `6d5ba55`)다. 승인 제품 브랜치·`v2/integration`·main에는 병합하지 않았다.
- 한글 경로 실패 9건(단위 5, 통합 4)의 원인: Java 런처는 `java @인자파일`을 OS 기본 인코딩(`native.encoding`, MS949)으로 읽는다. 그런데 클래스패스 인자 파일을 UTF-8로 써서 `바탕 화면`이 깨졌고, 자식 JVM이 main 클래스를 찾지 못했다. 단위 테스트 실패는 테스트 도우미(`CliRunnerTest`, `SubscriptionCliTest`)가 같은 방식으로 파일을 쓴 탓이다. 통합 테스트 실패는 제품 코드 `LocalWorkerLauncher.classPathFile()` 때문이다(Worker 자식 미시작). 이 결함은 `9ec3446` 이전부터 있었고, WIP `84962c0`도 영문 경로에서만 통과했다. Node·명령 인자·파일 경로 API는 원인이 아니다.
- 수정(`6fad178`): `JavaArgumentFile`이 클래스패스를 기본 인코딩으로 쓰고, 그 인코딩으로 표현할 수 없는 경로는 깨진 채 실행하지 않고 `IOException`으로 거부한다. 제품 1곳과 테스트 2곳이 이를 사용한다. 회귀 테스트 `JavaArgumentFileTest` 3건을 추가했다(UTF-8로 되돌리면 실패하는 것을 확인). 환경 안내는 `docs/guides/LOCAL_TEST_GUIDE.md` §3에 있다.
- 충돌 해결(`FalQueueSupplier`·`MediaSuppliers`·`STATE.md`, 그 밖은 자동 병합): 청구 조회를 `billing(id, currency)` 하나로 통일했다. 요청 ID·endpoint 단일 일치, 정수 nanoUSD, 별도 `FAL_BILLING_KEY`를 요구하며 FLUX·Wan·Nano가 함께 쓴다. HTTP 거절은 모든 fal SKU에서 UNKNOWN이며 최대액 정산은 제거했다(LEGACY). FAKE 운송이 아니면 발송 전에 청구 키를 확인한다. Nano 경로 `ImageEdit`·`retrieveReferenceEdit`는 유지했다. 짧은 생성자의 청구 키 기본값은 LEGACY대로 API 키다(운영 구성은 `FAL_BILLING_KEY`를 명시). Nano 테스트를 위해 `MediaSuppliers`의 7인자 생성자는 public을 유지했다. receipt 재사용, 단일 dispatch, 고정 복구 기한 코드는 바꾸지 않았다. 3,000원 상한 설정은 그대로다.
- 통합 테스트(`a1a69bf`, 임시 MariaDB 127.0.0.1:3307, FFmpeg 9.1, V2-04 인수 fixture·글꼴):
  - 한글 경로: 단위 540/540(건너뜀 4: Linux 전용·FFmpeg 파이프라인 2·수동 도구), 통합 372 통과·1 건너뜀(라이브 Edge). `ProductMediaIT`는 fixture·글꼴 환경변수를 빠뜨려 첫 실행에서 초기화에 실패했고, 지정 후 20/20 통과했다.
  - 영문 경로(`S:\s\integ-ascii`): 단위 540/540, 통합 392건 중 389 통과·1 건너뜀·`ProductionGrantsIT` 2건 실패. 실패 원인은 임시 DB `max-connections=300` 소진("Too many connections")이고, 단독 재실행에서 2/2 통과했다.
  - 표적: `SupplierContractTest` 22, `PaidOperationPolicyTest` 18(Gemini 위험 수용 포함), `FakeProviderHttpTest` 1, `NanoBananaSceneImagesTest` 8, `NanoBananaAttemptIT` 4, `AttemptPipelineExecutionIT`, `AttemptProductionE2eIT`, `LocalWorkerE2eIT`·`LocalWorkerFailureIT`(두 경로 모두 통과).
  - 프런트 테스트는 변경이 없어 실행하지 않았다.
- 독립 검증 범위: `9ec3446..a1a69bf`. 특히 `FalQueueSupplier`(통합 청구 계약·거절 UNKNOWN), `NanoBananaSceneImages`, `AttemptMediaWork`의 Nano 분기·시작 프레임·`shotCost`, `EffectAttemptService.isUsdImage/imageJob`, `JavaArgumentFile`·`LocalWorkerLauncher`를 본다.
- 남은 필수 차단: 독립 검증과 사용자 승인. 운영 Nano SKU 등록(단가·권리 공식 재확인), 실제 소액 청구 대조, REAL v2-media-3 구성은 별도 승인 대상이다. FAKE 운송은 Nano·Billing Events를 모사하지 않는다. 전체 IT를 한 번에 돌릴 때는 임시 DB의 연결 한도를 늘리거나 FFmpeg 스위트를 나눠 실행한다.

### V2-05C-IMPL6 · Nano Banana 제품 연결 · IMPLEMENTED (2026-12-03 KST, 집 PC)

- 기준 WIP `84962c0`(작업 브랜치 `codex/v2-05c-takeover`), 원 구현 기준 `9ec3446`. WIP 코드를 유지하고 이어서 완성했다. 캐릭터가 있는 샷은 `fal-ai/nano-banana-2/edit`로 장면 이미지를 새로 생성한다. 동결된 참조 이미지(최대 14장, 각 8 MiB·합계 12 MiB)는 SHA-256을 다시 검증한 뒤 data URI로 보낸다. 프롬프트는 장면별 이미지 프롬프트와 외형 보존·입/코/문자 금지·mustNot 제약으로 구성한다. 옵션은 1장·9:16·1K·PNG·웹/이미지 검색 OFF다. 캐릭터가 없는 샷은 기존 이미지 경로를 유지한다.
- 비용: USD 견적(SKU `IMAGE` 단가)을 요청 한도에 예약하고 이후 필수 비용 계산에 Nano 최대액을 반영한다. 발송은 단일 dispatch로 한 번만 한다. 비2xx·응답 유실·승인되지 않은 큐 URL은 UNKNOWN이며 최대액 정산이나 재발송을 하지 않는다. 완료된 작업은 LEGACY와 같은 Billing Events(요청 ID·endpoint 단일 일치, 정수 nanoUSD, 별도 `FAL_BILLING_KEY`) 근거가 있을 때만 정산하며, 그 전에는 결과를 내려받지 않고 UNKNOWN을 유지한다. 오류 종료도 UNKNOWN이다.
- 결과: 단일 PNG만 받아 원본과 정규화 PNG(1080×1920)를 저장한다. 계보에는 요청 ID·endpoint·입력 해시(참조 해시 포함)를 남기고 이미지 검수를 거친다. 채택된 정규화 이미지 해시가 Wan 시작 프레임 입력과 영상 계보에 들어간다.
- 이번 보완: SKU 미설정 시 캐릭터 없는 요청이 보류되지 않도록 했다(캐릭터 샷은 `MEDIA_PROVIDER_UNAPPROVED`). 환율이 없으면 `MEDIA_EXCHANGE_RATE_MISSING`, 권리 기록이 사라진 뒤의 조회는 UNKNOWN으로 처리한다. 중복 import를 정리했다. 스키마·OpenAPI·프런트 변경 없음.
- 테스트(JDK 21 toolchain, S: 임시 MariaDB 127.0.0.1:3307, 작업 DB 3306 미사용): 신규 `NanoBananaSceneImagesTest` 8/8, `NanoBananaAttemptIT` 4/4. 기존 `SupplierContractTest` 19/19, `PaidOperationPolicyTest` 18/18 통과. 전체 실행은 단위 534건 중 5건, 통합 379건 중 4건 실패했다. 실패는 모두 localworker의 하위 Java/CLI 프로세스 시험이며, 작업 폴더 경로(`OneDrive\바탕 화면`, 비ASCII)에서만 재현된다. 같은 변경을 ASCII worktree(`S:\s\impl6-base`)에 적용하면 `CliRunnerTest`·`SubscriptionCliTest` 8/8, `LocalWorkerFailureIT` 5/5, FFmpeg 사용 `LocalWorkerE2eIT` 1/1, `AttemptPipelineExecutionIT` 25/25, `AttemptProductionE2eIT` 3/3이 통과한다. gitleaks 변경 파일 검출 없음.
- 미검증·잔여: 실제 fal 호출과 실제 청구 대조, NOVA 1.1 원본을 사용한 화면 시험, REAL v2-media-3 `AttemptStageWork` 구성. 운영 설정에는 `ai-studio.production.media.providers.skus`에 `fal-ai/nano-banana-2/edit`(output IMAGE, queueAppPath `fal-ai/nano-banana-2`, `unitPrices.IMAGE`, 권리·검증 플래그)가 필요하지만 아직 없다. 실제 SKU 단가와 권리는 연동 직전에 공식 문서로 재확인한다. FAKE 운송(`FakeProviderHttp`)은 Nano와 Billing Events를 흉내 내지 않는다. 현재 FAKE 제작 경로는 이 연결을 쓰지 않는다. 유료 호출·구독 Worker·운영 DB·REAL 활성화 없음. 제작비 총한도 3,000원 설정은 변경하지 않았다.
- LEGACY 반영: `origin/feat/v2-05-legacy-cost-safety`(`6d5ba55`)와 병합하면 `FalQueueSupplier`·`MediaSuppliers`·`STATE.md`가 충돌한다. 양쪽 모두 `billingKey`를 추가했다. 충돌 해소 시 LEGACY의 Flux/Wan Billing Events 정산과 HTTP 거절 UNKNOWN을 유지한다. Nano 경로의 `ImageEdit` 분기와 `retrieveReferenceEdit`도 유지한다. 중복된 `billing()`·`Billing`·`billingCredential()`은 LEGACY 시그니처 하나로 합친다. 그 뒤 `SupplierContractTest`·`NanoBanana*`를 다시 실행한다.
- 다음 작업: 독립 리뷰. 사용자 승인 뒤 LEGACY 통합, 원 구현 브랜치 반영, 운영 SKU 등록과 소액 실제 검증을 별도 승인으로 진행한다.


### V2-05C-IMPL5 · IN_PROGRESS (2026-12-03 KST)

- 기준 `e1e61f2c7ae601f68479e58a9756979b3993e37a`, PR #9. `SubscriptionCli`를 Worker의 역할 실행 경계에 연결했다. Windows 네이티브 Claude/Codex와 Node 파일을 절대 경로·SHA-256으로 확인한다. 고정 옵션, 파일 기반 표준입력, 기존 Job Object와 환경 허용 목록을 사용한다. Claude의 결과 JSON 및 Codex의 완료 이벤트를 기존 Worker payload로 변환한다.
- Worker가 지정한 REAL만으로 실행할 수 없다. 루프백 세션이 같은 모드를 승인해야 하며 서버는 현재 FAKE만 발급한다. 운영 PC 등록·시작/작업별 승인과 실제 구독 로그인 파일의 최소 권한 연결이 다음 작업이다. 이 PC에서 설치 메타데이터 Claude 2.1.335, Codex 0.172.0을 확인했다. 실제 제품 CLI 호출, 모델 호출, 운영 DB 사용 없음.
- `SubscriptionCliTest`·`CliRunnerTest`·`RealCliGateTest`·`LocalWorkerServerTest` 18/18, Windows 격리 MariaDB `LocalWorker*IT` 6/6. 대역 프로세스·권한 불일치·해시 불일치·미완료 이벤트 및 Fake MP4를 검증했다. 실제 구독 응답, Codex의 EditPlan 별도 검수, 운영 권한과 결과 스키마 전용 CLI 플래그 결합은 미검증이다.
- Nano Banana 제품 연결, 운영 Vision 및 누적 품질 교환, 재시작 후 미채택 파일 자동 복구는 남았다. LEGACY의 Billing Events 구현은 별도 브랜치에서 검증한다. 양쪽 커밋을 독립 검증하기 전 통합 또는 실제 운영 활성화를 하지 않는다.


### V2-05C-IMPL4 · IN_PROGRESS (2026-12-03 KST)

- 기준 `30e9045e4b93c422444a88e35d46708f268943d0`, PR #9. 인수 worktree에서 EDIT claim 재전달, 채택 응답 멱등성, EditPlan과 실행 기록의 원자적 채택, 미확정 결과의 재시작 보류를 구현했다.
- JDK 21·FFmpeg·별도 MariaDB에서 단위 40건, Worker와 EffectAttempt 통합 27건 통과. Windows Fake MP4는 claim 응답 유실 모의 후 EDIT 실행 한 건, FINAL 해시 일치, 비용 대조를 검증했다. 추가 재시작 보류 fixture는 별도 실행으로 1/1 통과. 스키마·프런트·OpenAPI 변경 없음.
- REAL CLI 어댑터·운영 PC 등록/시작/작업 승인, 누적 품질 교환, 운영 Vision은 잔여다. [IMPL4 인수인계](docs/reports/V2-05C_IMPL4_READINESS.md). 실제 구독 CLI·공급자 및 운영 DB 사용 없음.
- LEGACY 변경과 검증은 별도 `feat/v2-05-legacy-cost-safety` 브랜치의 STATE/TASKS 참조. 독립 검증 및 사용자 승인 전 IN_PROGRESS.

### V2-05-LEGACY-COST-SAFETY · IMPL5 · IN_PROGRESS (2026-12-03 KST)

- 기준 `b35827cd1048ef4f16435c327d8075b32c4efe6e`. fal 큐의 성공 상태 이후 [Billing Events](https://fal.ai/docs/platform-apis/v1/models/billing-events)를 별도 `FAL_BILLING_KEY`로 조회한다. 키는 fal API 프로세스에만 공급한다. Worker로 전달하지 않는다.
- 동일 요청 ID·endpoint·USD의 유일한 청구 행과 정수 nano-USD를 요구한다. 정확한 할인 후 금액과 응답 해시를 기존 proof에 기록한다. 누락·불일치·중복/페이지 잔여·권한 오류는 정산하지 않고 기존 복구 경로에 둔다. 견적·예약 최대액은 기존대로 동결한다. 판정은 fixture로 검증했으며 실제 계정에서 조회 권한·이벤트 도착 시각·원본 보존은 아직 검증하지 않았다. 하위 단위가 기존 원장 정밀도보다 세밀하면 증거를 반올림하여 정산하지 않는다.
- 기존 Gemini TTS 승인 SKU·Interactions·위험 수용을 보존했다. 시험은 `SupplierContractTest`, `FakeProviderHttpTest`, `PaidOperationPolicyTest`, `ProductionCostIT`, `PlanningExecutionIT.reviewedWorkerPlanningHandsOffToNarration`을 격리 MariaDB와 HTTP fixture로 실행했다. 공급자 단위 41/41 및 통합 14/14 통과. 청구 미확정은 UNKNOWN, 같은 ID 재조회 후 receipt를 재사용하고 추가 발송은 없음을 검증했다. 실제 공급자 호출 및 운영 DB 사용 없음.


### V2-05-LEGACY-COST-SAFETY · IN_PROGRESS (2026-12-03 KST)

- 기준 `30e9045`, 분리 브랜치 `feat/v2-05-legacy-cost-safety`. 리뷰 `7d82c57` 기준으로 fal 제출·조회 오류와 Gemini의 실행/사용량 증거 부족 응답을 미확정으로 유지한다. Gemini 위험 수용은 유지하며 증거 없는 최대액 정산을 제거했다. 이전 fixture의 성공 TTS 응답에 실제 어댑터가 요구하는 사용량을 추가했다.
- 발송 후 증거 없는 미확정 미디어에 공용 reconcile로 자유 텍스트를 넣어 새 정산을 만드는 경로를 차단했다. 공급자 ID와 승인된 근거를 사용하는 기존 복구 경로를 유지한다. 발송 전 허가·권한, 기존 receipt와 실제 운영 원장은 변경하지 않았다.
- `:backend:test` 공급자 표적과 `:backend:integrationTest` PlanningExecutionIT의 증거 제한 및 ProductionCostIT를 실행했다. 최종 공급자 단위 39/39, 격리 MariaDB 통합 14/14 통과. 초기 단위 실패는 예약액 정산을 기대하던 assertion을 새 계약에 맞게 고쳤고, 초기 통합 2건은 성공 fixture의 usage 누락을 확인했다. 확대 회귀 PlanningExecutionIT·ProductionPortsIT·ProductionCostIT는 첫 실행의 위험 수용 fixture 3건을 보완한 뒤 94건 중 93 통과·1 건너뜀. fal 성공의 요청 단위 청구 증거 연결, 독립 검증 및 사용자 승인 잔여.


### V2-05C-IMPL3 · IN_PROGRESS (2026-12-03 KST)

- 기준은 PR #9의 ddca97cd787a5983ae4ec6dcc47c5d7adb4a88cb, 독립 리뷰는 cd42deb 및 3e1a995. 이전 리뷰 5건의 수정 커밋·코드·회귀 근거는 [실제 제작 준비 보고서](docs/reports/V2-05C_IMPL3_READINESS.md)에 기록했다. Codex 인수 worktree에서 구현했다.
- 분류된 행동 접촉 시점 정밀화, 바닥·접촉 재질과 확인된 충격 샘플 대조, 중요 효과음 생략 승인과 편집별 감사, REAL 진단의 실행 파일 3종 경로·해시 검사를 추가했다. 기존 보류·재개와 편집·비용 계약을 재사용했다. 스키마와 OpenAPI 계약 변경 없음.
- 운영 음원 155개 해시와 크기 일치, FFprobe 길이 오차 최대 1ms. 미확인 의미·재질·권리·Content ID는 승인하지 않았다.
- 로컬 표적 단위 40/40, 프런트 lint·typecheck·test 117/117·build, Edge 효과음 생략 승인 fixture, OpenAPI 검사(기존 경고 2), gitleaks 통과. 첫 통합 실행 51/55. 새 시험의 임시 요청이 다른 테스트의 실행 후보가 되는 문제를 수정했다. 수정 후 Windows 격리 MariaDB 통합 54/55로 기존 미디어 3건이 통과했고, Worker E2E는 루프백 타임아웃 뒤 추가 EDIT 실행 기록이 남아 실패했다. 직전 실행에서는 같은 E2E가 통과했다. PR #9 제품 SHA 4739e9abe2708d8b9821e4fd7a2b4b81321e0bc5.
- 운영 Vision 연결, 실제 구독 CLI 실행 어댑터와 운영 등록·승인 입력, 누적 품질 교환은 잔여다. LEGACY 비용 안전성은 별도 작업이다. 운영 DB, 유료 Provider, 실제 구독 CLI는 사용하지 않았다. REAL은 시작 차단 상태이며 독립 검증 및 사용자 승인 대기다.

### V2-05C-IMPL · Codex 인수인계 · IN_PROGRESS (2026-12-03 KST)

- 구현 브랜치 `feat/v2-05c-local-worker`, 인수 기준 `faffb35a6a1cd388b683e6581fbb9e7d3f81e27d`, 독립 리뷰 `3e1a995`, 작업 worktree `ai-studio-v2-05c-takeover`. 당시 PR #9 CI 7개 성공(47051341456). Claude의 구현 worktree는 깨끗했고 별도로 보존했다. Claude 프로세스가 실행 중이어서 기존 세션의 종료는 단정하지 않았다.
- 기존 IMPL2의 EditPlan 렌더 연결, 움직임 기반 낙하 Foley, 보류·재개 화면/API, V23 및 Windows Job Object를 인수했다. REAL은 실행기 부재로 계속 기동 거부한다.
- 리뷰 결함: 종료 미확인·grant 보류를 같은 트랜잭션에서 적용하고 진행 중 실행을 후보에서 제외했다. 성공 종료 전에는 다음 역할·채택을 금지한다. plain CLI는 Windows 경로와 같이 파일 기반 입력을 사용한다. 계획의 프레임·샘플 합산을 검증하고 BGM의 구간·반복·더킹을 렌더에 연결했다. 인증 검증과 디스패치를 직렬화하고, 시작 허가를 요청·grant 잠금과 묶었다. 만료 token 및 이전 편집 회차 파일은 재사용하지 않으며, 후보 페이지를 넘겨 탐색하고 수동 재선택 대기는 유지한다.
- 제품 수정 커밋 `5c5b3aedc900249a2110402c34d82af1e24aeed8`. JDK 21·임시 MariaDB 11.8(3351)에서 `:backend:test` 518건(506 통과, 12 건너뜀), FFmpeg 지정 표적 `:backend:integrationTest` 68/68 통과(Worker E2E·장애, V23 설치/업그레이드, 기존 V2-05B 승인·비용·파일 복구). 수정 도중 편집 파일명 변경에 따른 파싱 불일치로 첫 E2E가 대기 상태에서 실패했고, 수정 후 MP4까지 통과했다. 마지막 음원 반복 허용 필드 보완 후 Worker·EditPlan 표적 재실행(단위 24/24, 통합 5/5)도 통과했다. 별도 후속 패치로 RENDER 대기 중 만료된 lease 소유자 정보가 남아 있어도 편집을 재개하도록 했으며, 만료 lease를 넣은 FFmpeg 자동 제작 E2E와 Worker 장애 통합 5/5가 통과했다.
- 프런트 lint·typecheck·test 116/116·build, OpenAPI 검사(기존 경고 2) 및 생성 타입, gitleaks 통과. npm audit은 개발 의존성 쪽의 기존 간접 `cross-spawn` 항목을 보고했다. lockfile은 수정하지 않았다.
- Edge 실제 앱·Windows 보호 렌더러·fixture로 요청 2 성공. 수동 Worker 0회, H.264 1080×1920 30fps 38.766667초, 다운로드 해시 일치, seek·디코딩 통과, 다크·모바일 가로 넘침 0, 페이지 오류 0. 편집 revision 1, 금속/종이 충격 41,600·574,400샘플, 배경음 `calm-bed`, 비용 ₩1,680=원장, 잔여 예약 0. 통합 E2E는 컷 프레임·두 효과음 에너지·무행동 샷의 효과음 부재를 대조했다. 별도 Edge 요청 3은 실패 보류에서 화면으로 한 번 재개 후 재보류됐고 실패 횟수 2, 승인 재시도 1을 확인했다. 세션·원본·다운로드 산출물은 Git에 넣지 않았다.
- 남은 범위: 검증된 운영 음원 특징 자료, Vision 기반 실제 행동 추정, 운영 등록·구독 확인 입력과 실제 CLI 실행기·승인, 중요 효과음 수동 결정 및 설계의 누적 품질 교환 루프. 실제 Provider와 구독 CLI는 호출하지 않았다. V22·V23은 임시 MariaDB에서만 적용했다. 독립 검증 전이며 PR 병합 없음.

### V2-05C-IMPL2 · IMPLEMENTED(fake) · 독립 리뷰 전 (2026-12-03 KST)

- **기준**: 브랜치 `feat/v2-05c-local-worker`, 이전 `cd42deb`(Codex가 별도 worktree에서 리뷰 중, 이 커밋은 그 이후). 설계 `c1501b0` §6·§7·§2-1·§3-5·§4-4·§4-6.
- **Claude 최종 편집 → 실제 렌더**
  - 로컬 Worker가 맡은 요청만 대상이다. RENDER가 편집 입력(`edit-request-1`)을 측정해 발행하고 `MEDIA_EDIT_PLAN_PENDING`으로 대기한다. 대기는 시도를 쓰지 않는다.
  - 편집 입력: 실제 클립 프레임 수, 클립 프레임에서 측정한 사건, 사건별 음원 후보, 승인 대본 장면, 지침 팩 `edit-director-guidance-1`.
  - Worker가 Claude 역할만 실행해 `edit-plan-1`을 공개한다. 백엔드는 알 수 없는 필드가 있으면 거부하는 엄격한 파싱과 서버 검증을 거쳐 한 번만 채택한다(V23 `production_edit_task`).
  - RENDER는 채택된 계획의 사용 구간·색·프레이밍·전환 모양을 V2-05B 단일 영상 그래프에 넣고(손실 인코딩 횟수 불변), 서버가 계산한 위치에 음원을 믹스한다(음원 내 사용 구간, 충격 위치 정렬).
  - QC는 MP4 계보의 계획 해시가 현재 채택본일 때만 통과한다. 매니페스트에 편집·사건·배치·음원 권리를 남긴다.
  - 다른 요청은 V2-05B 렌더 그대로다.
- **행동·재질 Foley**
  - `motion-events-1`: 추정(행동·물체·재질·표면, 구간)과 클립 30fps 프레임에서 측정한 착지 프레임으로 이뤄진다. 측정 못 하면 `UNCERTAIN`이고 효과음이 없다.
  - Vision 공급자는 없어 fake 제작에서는 fake 클립이 그린 행동을 같은 설명에서 읽는다.
  - `sound-features-1.json`(음원 SHA-256 키)로 행동·재질이 모두 맞는 후보만 제시한다. 재질 불일치·불명은 후보 없음이다.
- **보류·재개**: `GET/POST /api/v1/production-requests/{id}/automation[/resume]`(OpenAPI·생성 타입), 요청 상세 "자동 진행 (로컬 Worker)" 카드.
  - 버전 충돌 409, 진행 중 교환이 있으면 거부, 종료 미확인은 확인 체크 필수.
  - 한도에 도달한 작업에 1회 실행만 허락하고 실패 횟수는 줄이지 않는다(`worker_task.approved_retries`). 감사 기록 `LOCAL_WORKER_RESUME`.
- **보호 장치**
  - CLI 자식 Windows Job Object(`JobObjectCli`): 일시정지 생성·생성 시 Job 편입, 허용 목록 환경 블록, 파일 입출력, 메모리 2 GiB, 시간·취소·출력 상한 시 Job 종료. Job이 빈 것을 확인하지 못하면 `UNCONFIRMED` → `PAUSED:WORKER_UNCONFIRMED`.
  - 실제 모드 조건 판정(`RealCliGate`): 실행기, 승인, `PRODUCTION`·설치 ID, DPAPI 활성화 비밀·등록, 시작 확인, 구독 확인 2건, 금지 변수, CLI 해시. V23 `app_installation`·`operating_pc_registration`·`subscription_check`(앱 계정 SELECT만).
  - **실제 실행기가 없어 `mode=REAL`은 항상 기동 거부.** 실제 구독 CLI·유료 호출 0.
- **Fake E2E**(`LocalWorkerE2eIT`, 격리 MariaDB 11.8 loopback 3349, FFmpeg 9.1): 제작 시작부터 MP4까지 사람이 실행한 Worker 명령 0회, 83초.
  - 실행 흐름: Worker 교환 4건(Claude·Codex 8회) → TTS·IMAGE·SUBTITLE → RENDER 대기 → Claude 편집 1회 채택 → 렌더·QC.
  - 사건: 금속 렌치/돌바닥 clip 프레임 77, 종이 노트/나무 탁자 clip 프레임 129, 모두 `REFINED`. 행동이 없는 샷은 사건 0.
  - 배치: `metal-clank` 충격 41,600샘플(0.866초), `paper-flop` 574,400샘플(11.966초), `calm-bed` 배경음. 나무·유리 음원은 미사용.
  - 오디오 실측: 각 충격 주파수 에너지가 충격 시점에서 직전 대비 10⁶배 이상이다. 행동 없는 샷 구간에서는 두 주파수가 기준의 1/20 미만이다.
  - 화면 실측: 계획이 클립 67프레임부터 쓰게 한 샷의 최종 프레임 차이는 계획 프레임 대비 1.54, 편집 전 대비 8.81이다.
  - RENDER 시도 1(대기 무소비), 비용 원장 합계 = 확정 비용, 남은 예약 0.
  - MP4: H.264 1080×1920 30fps, AAC 48kHz 2ch, 38.77초, −16.0 LUFS, TP −8.3 dBTP, 디코딩 오류 0.
- **테스트**
  - 전체 단위 516(실패 0, skip 12), 통합 370(실패 0, skip 11, FFmpeg 변수 없이).
  - FFmpeg 포함 `LocalWorkerE2eIT` 1/1, `LocalWorkerFailureIT` 1/1(실패 → 보류 → 오래된 버전 409 → 재개 → 다시 실패 시 failure_no 2·재보류).
  - `ActionEventsTest` 8, `EditTimelineTest` 14, `RealCliGateTest` 4(DPAPI 포함), `CliRunnerTest` 3(Windows Job 경로).
  - 프론트 lint·typecheck·test 116·build, OpenAPI lint 오류 0(기존 경고 2)·생성 타입 일치.
- **DB**: V23 신규. 운영·기존 DB 미적용. V22·V23은 격리 DB에만 적용했다.
- **미완료**
  - 실제 Vision 추정, 실제 구독 CLI 실행기, 운영 PC 등록·구독 확인 입력과 시작 확인 화면.
  - 기존 155개 음원의 `sound-features-1.json`(청취·측정 필요). 없으면 실제 라이브러리에서는 Foley 후보 0.
  - `MEDIA_EDIT_REVIEW_REQUIRED` 수동 결정 화면, 품질 루프 교환 번호 분리, 회사 PC의 실제 브라우저 시험.
- **다음**: Codex 독립 리뷰(`cd42deb..HEAD`), 사용자 화면 확인.

### V2-05C-IMPL 1단계 · IMPLEMENTED(fake) · 독립 리뷰 전 (2026-12-03 KST)

- **기준**: 브랜치 `feat/v2-05c-local-worker`(기준 `4ed431e` = V2-05B 승인 기록). 설계 `c1501b0`, Codex 3차 `e62bd17`(APPROVED WITH CONDITIONS). 사용자 착수 승인 2026-12-03.
- **로컬 Worker 자동 진행(설계 §3-3, §4-2~4-4)**
  - 제작 시작에서 fake 공급자 `v2-media-3` 요청을 만들면 같은 트랜잭션에서 FAKE grant와 논리 작업(DISCOVER·RESEARCH·SCRIPT·SCENES, 장애 상한 동결)이 생긴다.
  - 백엔드가 Worker를 별도 프로세스로 시작한다(`LocalWorkerMain`, 데이터소스·키 없음, 허용 목록 환경). 1회용 비밀은 표준 입력으로만 전달한다.
  - 인증 루프백 API(`127.0.0.1` 임의 포트, 서명·순번·시각·Host·Origin 검사): `claim`·`begin`·`ended`·`submitted`·`renew`·`defer`.
  - Worker가 fake Claude(작성)·Codex(검수) CLI를 자식으로 실행하고 봉투를 공개한다. 백엔드가 파일을 직접 읽어 기존 교환 규칙으로 한 번만 채택한다. SELECT는 서버가 한다. TTS 이후는 기존 앱 실행기다.
  - 실패: 확인된 실패는 한 번만 세고, 상한(기본 0)을 넘으면 `PAUSED:WORKER_FAILED`. 종료를 확인하지 못한 실행은 `PAUSED:WORKER_UNCONFIRMED`로 두고 자동 재실행하지 않는다. 백엔드 재시작 시 `AUTHORIZED`는 취소, `STARTING`은 미확인 처리한다.
  - V22: `request_automation_grant`, `worker_task`, `worker_run`. 운영 권한 템플릿 추가. 운영·기존 DB 미적용.
  - 실제 구독 CLI·유료 호출 경로 없음(`mode`는 `FAKE`만, 그 외 값이면 기동 거부). 기본 OFF.
- **`edit-plan-1`(설계 §7-5)**: 계약(`EditPlan`), 고정 입력(`EditInput`), 서버 시간 계산(`EditTimeline`), 검증(`EditPlanValidator`). 설계의 12개 사례와 금지 규칙을 테스트한다. **렌더 연결은 아직 없다.**
- **기타**: `UserWorkerFlow`를 발행(`prepare`)과 채택(`adoptPublished`)으로 나눴다(`worker run` 동작 동일). fake 답안 로직을 제품 쪽 `FakeWorkerAuthor`로 옮기고 `E2eWorkerAuthorTool`이 이를 쓴다. `DiscoveryFixtures`를 main으로 옮겼다(같은 패키지). 미디어 보류 사유를 로그에 남긴다.
- **테스트**(격리 MariaDB 11.8 loopback 3349, JDK 21, FFmpeg 9.1)
  - `LocalWorkerE2eIT` 1/1: 실제 Worker 프로세스로 DISCOVER→SCENES가 각 1회 시도로 채택된다(실행 8건 `ADOPTED:OK`). 이어 앱 실행기로 MP4까지 간다. H.264 1080×1920 30fps, AAC 48kHz 2ch, 38.77초, 디코딩 오류 0, 다운로드 해시=저장 해시, grant `COMPLETED`.
  - `LocalWorkerFailureIT` 1/1: 실패 1회 → `PAUSED:WORKER_FAILED`, 재실행 0, 유료 operation 0.
  - `LocalWorkerServerTest` 5/5(서명·재생·순번·시각·인스턴스·Origin·Host·두 번째 세션 거부), `CliRunnerTest` 3/3(환경 허용 목록, 실패·시간 초과·취소·시작 실패, 출력 상한), `EditTimelineTest` 14/14.
  - 전체 단위 490(실패 0, skip 12), 통합 370 중 V22로 migration 개수가 바뀐 5건을 고친 뒤 재실행해 통과(FFmpeg 변수 없이 전체 실행, skip 11). 프론트 변경 없음.
- **미완료(다음 순서)**
  1. EditPlan 렌더 연결: `EDIT_PLAN` 교환, RENDER의 `MEDIA_EDIT_PLAN_PENDING` 대기(시도 미소비), fake Claude EditPlan, 계획 적용 믹스(충격 위치 정렬·구간 사용·게인).
  2. MotionEvent(`motion-events-1`)·`sound-features-1`과 행동·재질 기반 Foley 매칭. 효과음은 지금도 V2-05B 규칙(확인된 움직임에만, 불확실하면 생략·검토)이다.
  3. `PAUSED` 재개 API·화면, 요청 상세의 자동 진행 상태 표시(OpenAPI 변경, Codex 조율).
  4. CLI 자식의 Windows Job Object 묶음, 품질 루프의 교환 번호 분리(§4-4), 운영 활성화(§2-1), 구독 확인(§3-5): 실제 L1 전 필수.
- **다음**: Codex 독립 리뷰(`4ed431e..HEAD`), 사용자 fake 화면 확인([로컬 Worker 가이드](docs/guides/LOCAL_WORKER_GUIDE.md)).

### V2-05B-FINAL · APPROVED · DONE (2026-12-03 KST)

- **승인**: 사용자가 V2-05B 구현과 독립 검증 결과, 구형 개발 요청을 자동 변환하지 않는 방침, V21 처리 방침을 승인했다. main·`v2/integration` 병합은 별도 승인 범위다.
- **최종 SHA**: 제품 `a97f465`(FIX3). 문서 `70ce6c2`(캐릭터 가이드). 브랜치 `feat/v2-05b-fake-core`.
- **CI**: [PR #8](https://github.com/Hjinsu/ai-studio/pull/8)(`feat/v2-05b-fake-core` → `v2/integration`, 미병합) HEAD `70ce6c2`, [run 47039049309](https://github.com/Hjinsu/ai-studio/actions/runs/47039049309) 7/7 성공(Linux 단위·통합, Windows 단위, 프론트 2종, Edge E2E, OpenAPI, gitleaks).
- **독립 검증**: Codex `48f87f3`(II-RV-01~05 해결), Claude `90d69b7`(III-RV-01 해결, 별도 JVM 잠금 검증, 단위 17/17, 통합 58/58, V20→V21 업그레이드).
- **캐릭터 가이드**(`70ce6c2`): §0의 원본 경로 제어문자(개행, U+0001) 제거, 회사·집 PC 경로와 `%USERPROFILE%` 경로 표기, 1.0·1.1 공통 해시 기반 등록 절차(이름이 달라도 manifest 해시로 찾고, 다른 내용의 등록 파일은 덮어쓰지 않으며, `references.json`은 1.1일 때만 설치). 회사 PC에서 실제 실행으로 1.0 재확인·1.1 원본 없음 중단·충돌 중단·빈 폴더 등록을 확인했다.
- **NOVA**: 회사 PC는 1.0만 등록(`%USERPROFILE%\AI-Studio-UI-Test\characters
ova.0`, 6개 해시 일치, `references.json` 없음). 신규 제작 기본은 NOVA 1.1 유지(집 PC).
- **V21 개발 DB 인수인계**: 집 PC의 UI 시험 DB(3318)는 옛 V21을 적용한 뒤 **체크섬만 갱신**됐다. `repair`는 backfill을 실행하지 않으므로 이 DB의 V20 revision(`exchange_ref`·`reviewer`·`policy_version`)이 채워졌다고 보지 않는다. 계속 쓰기 전에 백업 → 복제본에서 Flyway 이력·체크섬·V21 DDL·revision 데이터·승인·receipt·원장을 확인한다. 폐기 가능하면 새 격리 DB를 우선한다. 사용자 승인 없이 삭제·초기화하지 않는다. 운영 DB는 V19~V21 미적용이며 변경하지 않는다.
- **남은 별도 작업**: LEGACY 비용 안전성 수정(실제 공급자 시험 전 필수), 통합 브랜치 병합 승인.

### V2-05B-IMPL-FIX3 · IMPLEMENTED · 독립 검증 전 (2026-12-03 KST)

- **담당과 범위**: Codex, `feat/v2-05b-fake-core`, 기준 `67ab807`, 3차 리뷰 `48f87f3`. 변경은 `AttemptFiles`, `MediaCostMapper`, `WorkspaceMediaStore`, 관련 테스트 네 파일 및 이 상태·배정 기록이다.
- **III-RV-01**: 파일을 쓰다 중단되거나 파일 쓰기 후 DB 등록이 롤백되면 고정 `.partial`이 남아 같은 시도의 `CREATE_NEW`를 막았다. 동일 시도의 저장소 잠금으로 검사·정리·쓰기·DB 등록을 직렬화한다. 요청 행을 잠근 상태에서 현재 lease, PROVEN 상태, 미취소·기한 내, DB에 등록된 자산 부재를 확인한 뒤 해당 role의 partial만 정리한다. 다운로드 동안 요청 행 잠금을 해제하고 등록 직전에 조건을 재검사한다. FINAL·receipt·비용·원래 기한을 보존한다.
- **기존 진행 요청**: 구형 참조 JSON의 버전·방향·해시는 읽히지만 `file`은 null이라 참조 사용이 거절된다. 참조 없는 샷도 새 영상 입력 해시와 기존 값이 달라 이미 발급된 operation의 재개는 충돌한다. 원래 해시의 receipt 재사용과 중복 발송 차단을 검증했다. 운영 V19~V21 미적용 기록과 알려진 v2-media-3 시험이 가짜 공급자 격리 DB였다는 기록에 근거해 구형 개발 요청 변환은 추가하지 않았다. 보존할 활성 요청이 발견되면 DB·파일·receipt를 보존하고 해당 버전과의 재개 호환성을 격리 복제본에서 먼저 확인한다.
- **옛 V21 적용 DB**: 운영 미적용 근거는 이 문서의 구현 이력과 `origin/main`의 V21 이력 부재다. 운영 DB와 기존 격리 DB에는 접속하지 않았다. 옛 V21 성공 체크섬은 `1362780466`, 수정본은 `286377727`이다. 양쪽은 같은 최종 DDL을 목표로 하나 수정본만 V20 revision의 `exchange_ref`, `reviewer`, `policy_version`을 backfill한다.
  - **폐기 가능한 격리 DB**: 옛 인스턴스를 건드리지 않고 새 격리 DB에서 V1~V21을 적용한다. 구형 데이터 회귀에는 V20 복제본 또는 검증된 fixture를 쓴다.
  - **보존이 필요한 DB**: DB와 파일을 먼저 백업하고 격리 복제본에서 Flyway 이력의 성공·체크섬, V21 DDL·제약·트리거, 빈 `exchange_ref` 등 V20 revision 데이터, 승인·receipt·원장을 확인한다. 옛 V21 성공 및 스키마 일치가 확인돼도 체크섬 정합과 데이터 보정을 별도 검증한다. 데이터 보정이 필요하면 기존 적용 이력을 유지하고 승인된 후속 migration 경로를 검토한다. 실패 이력 또는 일부 DDL만 적용됐다면 승인된 V20 백업 복원 경로를 우선 검토한다. `repair`는 backfill을 실행하지 않으며, 기록 정합 조치도 복제본 검증과 별도 승인 뒤에만 적용한다.
- **실행 결과**: 기준 코드에서 `aOneBytePartialDoesNotPreventRedeliveryOfTheSameAttempt`가 재전달 뒤 미정산 상태(KRW 0)로 실패했다. 별도 Windows JVM 두 개는 동일 시도 쓰기 중 두 번째 JVM의 잠금 획득과 삭제가 차단되고 첫 JVM이 원래 2바이트를 쓰는 것을 확인했다.
  - JDK 21에서 `gradlew.bat :backend:test --tests '*WorkspaceMediaStoreTest' --tests '*CharacterReferencesTest' --tests '*ProductionSpecTest' --tests '*MigrationConventionTest'`로 17건 통과. 기존 FINAL, 쓰는 중인 partial, 다른 요청·시도 파일과 구형 참조 JSON을 검증했다.
  - `gradlew.bat :backend:integrationTest --tests '*AttemptPipelineExecutionIT' --tests '*EffectAttemptIT' --tests '*AttemptProductionE2eIT' --tests '*DatabaseUpgradeIT' --tests '*ScriptApprovalIT' --no-build-cache`를 새 임시 MariaDB 11.8(loopback 3348)·FFmpeg 환경에서 실행했다. 58건 통과. 1바이트 중단과 DB 등록 전 롤백의 재전달, 만료 lease·만료 기한 차단, 원래 receipt 및 정산 재사용, 가짜 공급자 1회 dispatch, 기존 대본 승인과 V20 업그레이드를 포함한다. bootJar 빌드도 통과했다.
  - 임시 DB에서 옛 V21을 적용한 뒤 수정본 Flyway 검증으로 `CHECKSUM_MISMATCH`를 재현했다. 양쪽 DB의 revision·spending hold·media item·media asset 테이블 DDL도 일치했다. 기존 DB의 repair·clean·체크섬 변경은 실행하지 않았다.
- **다음**: FIX3 HEAD 독립 검증과 사용자 승인. 운영 기본값, 유료 공급자, 구독 Worker, NOVA 원본·UI 및 V2-05C 제품 통합에 변경 없음.

### V2-05B-IMPL-FIX2 · IMPLEMENTED · 재검토 전 (2026-12-02 KST)

- **브랜치**: `feat/v2-05b-fake-core`(기준 `7dde3f8`). Codex 2차 구현 리뷰(`9c3f991`) II-RV-01~05 수정, NOVA 1.1 등록, 실제 브라우저 시험.
- **결함**
  - II-RV-01 `728f1a5`: 움직임 판정과 효과음 위치를 편집에 실제로 쓰는 샷 자신의 프레임(`before`부터 `frames`개)으로만 계산한다. 이웃 샷과 겹치는 전환 여분은 근거로 쓰지 않는다. 회귀: `RealComposerFfmpegTest`, `AttemptProductionE2eIT.motionThatTheEditRemovesIsNotTheRequiredMotion`(수정 전 코드에서 실패 확인).
  - II-RV-02 `939f3de`: 정산 뒤 파일 유실. 내용이 다르거나 시도 폴더는 있는데 파일이 없으면 확정 유실, 저장소에 닿지 않으면 최초 24시간 기한까지 대기한다. 확정 유실은 receipt·비용을 유지하고 item만 FAILED, `MEDIA_RESULT_UNRECOVERABLE` 보류로 사람이 결정한다(승인하면 새 예약으로 재생성). 취소는 파일 검증 없이 종료한다.
  - II-RV-03 `939f3de`: 기한이 지난 뒤 도착하거나 기한을 넘겨 끝난 다운로드는 채택하지 않는다(기한 시각 자체 포함). 기한 안에 staging한 파일과 발급된 receipt는 계속 쓴다.
  - II-RV-04 `939f3de`: `subtitlesEnabled=true` 채널의 `v2-media-3` 접수를 `POLICY_VIOLATION`으로 거부한다. 다른 파이프라인은 바꾸지 않았다.
  - II-RV-05 `e0cf9c4`: V21이 기존 revision에 `v20:<id>`를 채운 뒤 고유 키를 만든다. V21은 운영 미적용이라 직접 고치고 해시를 재등록했다. UI 시험 DB(3318)의 checksum 한 행을 갱신했다. 기존 격리 DB 처리 기준은 위 FIX3 기록을 따른다.
- **NOVA 1.1**(`9f4c2c1`): manifest `docs/guides/nova-1.1-references.json`. 원본 `%USERPROFILE%\AI-Studio-Assets\characters\nova\1.1`(무수정), 등록 `C:\Users\rlead\AI-Studio-UI-Test\characters\nova\1.1`. 신규 요청의 기본이며 1.0 기록은 유지한다. 다른 PC 등록은 `CHARACTER_LIBRARY_GUIDE.md` §0. 원본 특이점: 226×433 저해상도·회색 배경, `back_three_quarter.png` 왼쪽 끝에 이웃 그림 조각, 통합 시트는 JPG.
- **실제 앱**: 요청 4(격리 DB 3318, 보호 실행기 `S:`, Edge, 가짜 공급자)가 대본 보류·화면 승인·제작·재생·다운로드까지 통과. H.264 1080×1920 30fps 38.77초, AAC 48kHz 2ch, 디코딩 오류 0, 다운로드 해시=저장 해시, 확정 ₩1,680=원장 합계, 남은 예약 0. 6개 샷 모두 NOVA 1.1 파일·해시가 이미지·클립 계보에 남았다. 이전 요청 1~3은 STANDIN 1.0 그대로다. 증거 `C:\Users\rlead\AI-Studio-UI-Test\evidence\nova-1.1-1`. 가짜 제작의 성공은 실제 AI 품질 검증이 아니다.
- **테스트**: 단위 479(실패 0, skip 2: Linux 전용 1, 수동 도구 1), 보호 렌더 `RealComposerFfmpegTest` 7/7, 통합 378(실패 0, skip 1: Live Edge; `ProductMediaIT` 20/20 포함). 첫 전체 실행은 fixture 경로를 잘못 줘 단위 2·통합 20건이 `MEDIA_FIXTURE_UNAVAILABLE`로 실패했고 경로를 고쳐 전체를 재실행했다. 프론트 lint·typecheck·test 113·build, OpenAPI lint(오류 0, 경고 2)·생성 타입, gitleaks 0건.
- **미실행**: CI(이 브랜치는 push 대상이 아니고 PR이 없다), 실제 공급자·구독 Worker, §25-5 이전 앱 롤백 리허설, 효과음이 배치된 `v2-media-3` 브라우저 제작(이번 요청의 효과음 0개).
- **남은 관찰**: `WorkspaceMediaStore.stage`는 쓰기가 중간에 끊기면 `.partial`을 남기고 다음 시도가 `CREATE_NEW`에서 막힌다(24시간 뒤 실패 정산으로 끝남). 이번 5건 밖이라 고치지 않았다.
- **다음**: 사용자 화면 확인, Codex 재검토(`eb335d4..HEAD`). V2-05C와 LEGACY 비용 안전성은 별도 작업이다.

### V2-05B-UI-TEST · IMPLEMENTED · NOVA 파일 대기 (2026-12-02 KST)

- **브랜치**: `feat/v2-05b-fake-core`. 기준 `eb335d4`(Codex 리뷰 대상, 변경 없음) 위의 후속 커밋. 작업은 별도 worktree `ai-studio-v2-05b-ui-test`에서 했다.
- **캐릭터 참조**: 요청에 파일 경로·해시·버전·방향을 고정하고, SCENES 지시문에 목록을 넣고, 같은 파일을 이미지·영상 공급자에 전달한다. 로컬 가짜 공급자는 그 파일의 픽셀을 그대로 그린다. 프롬프트에만 등장하는 캐릭터는 `SPEC_REFERENCE_MISSING`으로 차단한다. 등록 방법은 `docs/guides/CHARACTER_LIBRARY_GUIDE.md` §0.
- **화면**: 제작 시작의 `v2-media-3` 선택(서버 스위치는 기본 OFF), 제작 명세·캐릭터 참조 카드, 채택 결과 우선 표시와 미채택 이력.
- **실제 앱**: 격리 MariaDB(3318), bootJar, 보호 미디어 실행기(`S:` 16 GiB, 전용 하위 폴더), Vite, Edge로 요청 → Worker 파일 교환 → 대본 보류·화면 승인 → 생성 → 재생·seek·다운로드 해시 → 비용 원장까지 통과. 다크·모바일 가로 넘침 0, 페이지 오류 0.
- **정정**: IMPL2 기록의 "전용 scratch 볼륨이 이 PC에는 없다"는 확인하지 않은 잘못된 기록이었다. `S:`(AISCRATCH, 16 GiB)가 있고 그대로 쓸 수 있다. 시스템 설정은 바꾸지 않았다.
- **테스트**: 단위 477(실패 0, skip 11), 통합 356(실패 0, skip 9, 격리 MariaDB 3317, FFmpeg 변수 없이). FFmpeg 변수를 주고 `AttemptProductionE2eIT`·`AttemptPipelineExecutionIT` 17건 통과. 프론트 lint·typecheck·test 113·build, OpenAPI lint·생성 타입 일치. 단위 첫 실행에서 `WindowsJobProcessTest` 1건이 JUnit 임시 폴더 삭제 실패로 떨어졌고 재실행에서 통과했다. 통합 첫 실행은 DB를 `--max-connections=300` 없이 띄운 실행 실수로 실패해 가이드 옵션으로 다시 실행했다.
- **미검증**
  - **NOVA 외형**: NOVA 원본 6개가 이 PC에 없고 작업 지시에도 첨부되지 않았다. 위 시험은 NOVA가 아닌 대역 그림(STANDIN)으로 했다. NOVA 파일을 등록한 뒤 `LIVE_CHARACTER=NOVA`로 다시 실행해야 한다.
  - 미채택 결과의 브라우저 표시: 가짜 검수는 모두 통과하므로 실제 앱에서 생기지 않는다. 통합 테스트(조회)와 컴포넌트 테스트(화면)로 확인했다.
  - 실제 공급자·구독 Worker, CI.
- **DB**: migration 변경 없음.
- **다음**: 사용자의 NOVA 파일 등록과 화면 확인, Codex 독립 리뷰.

### V2-05B-IMPL2 · IMPLEMENTED · 독립 리뷰 전 (2026-12-02 KST)

- **브랜치**: `feat/v2-05b-fake-core`(푸시됨). `bca8a14`(I-RV-01~04), `797ec05`(로컬 제작·복구·E2E), `77f4f60`(보류 API·화면), 롤백 도구와 이 기록 커밋.
- **구현**
  - Codex 1차 구현 리뷰(`0370dc2`) I-RV-01~04 수정과 회귀 테스트.
  - Worker 교환의 대본 검수·승인, 제작 명세 채택, TTS·IMAGE·SUBTITLE·RENDER·METADATA·QC, 증거 → 파일 → 채택, 24시간 고정 기한 복구, receipt 재사용.
  - 사용자 보류·재개: `GET/POST /api/v1/production-requests/{id}/hold`, 제작 상세 화면, OpenAPI와 생성 타입.
  - §25-5 롤백 도구: `java -jar backend.jar rollback status | block --id <id> --max-request <id> | release --id <id>`. 4·6·7·8단계와 해제만 맡는다. 1~3·5·9·10단계(접수 중단, 프로세스 확인 등)는 운영자 절차다. 전역 지출 차단과 lease 0을 DB에서 확인하지 못하면 거부한다.
  - fake 공급자는 `ai-studio.production.media.attempt-fake-suppliers=true`일 때만 배선한다(기본 OFF). 접수 스위치도 기본 OFF다.
- **E2E**: `AttemptProductionE2eIT`가 파일 교환(DISCOVER→SCENES, 대본 REVISE 후 PASS)부터 MP4까지 실행한다. 생성된 MP4는 H.264 1080×1920, 38.77초, 1163프레임, 전체 디코딩 오류 0. API 다운로드 해시와 확정 비용(원장 합계)이 일치한다.
- **테스트**(격리 MariaDB 3317): 단위 475(실패 0, skip 11), 통합 356(실패 0, skip 9, FFmpeg 변수 없이). `AttemptProductionE2eIT` 2건은 FFmpeg 변수를 주고 따로 통과했다. 프론트 lint·typecheck·test 110·build 통과, OpenAPI lint·생성 타입 일치. 빌드된 jar의 `rollback`을 빈 임시 DB에서 실행해 종료 코드를 확인했다.
- **미검증**
  - 실제 앱 기동으로 만드는 제작과 브라우저 화면(라이트·다크·모바일). (정정: 전용 scratch 볼륨 `S:`는 있다. V2-05B-UI-TEST 참고.) E2E는 보호 장치 없이 FFmpeg를 직접 실행하는 테스트 실행기를 썼다.
  - §25-5 이전 앱 실제 빌드 회귀와 롤백 리허설, CI, `ProductMediaIT`(fixture·폰트 환경 없음), 실제 공급자·구독 Worker.
  - 제작 시작 화면에는 `v2-media-3` 선택이 없다(API `pipelineVersion`으로만 생성).
  - 검수 탈락으로 다시 만든 이미지·클립도 미디어 목록에 함께 보인다.
- **DB**: V19~V21은 운영 DB에 적용하지 않았다. V21은 이 브랜치에만 있으며 적용 전이면 바꿀 수 있다(바꾸면 `MigrationConventionTest` 해시 재등록).
- **다른 PC에서 재개**: 격리 MariaDB를 띄우고 `AI_STUDIO_IT_DB_HOST/PORT/USER/PASSWORD`를 설정한 뒤 `./gradlew :backend:integrationTest`. MP4 E2E는 `AI_STUDIO_TEST_FFMPEG_DIR`(ffmpeg·ffprobe 폴더)을, 파일을 남기려면 `AI_STUDIO_TEST_MEDIA_OUT`을 추가하고 `--tests '*AttemptProductionE2eIT'`로 실행한다. 이 변수만 준 채 전체를 돌리면 `ProductMediaIT`가 fixture·폰트 환경이 없어 실패한다.
- **다음**: Codex 독립 리뷰. LEGACY 비용 안전성 수정은 별도 작업이다.

### V2-05B-FAKE-CORE · IMPLEMENTED(부분) (2026-12-02 KST)

- **브랜치**: `feat/v2-05b-fake-core`(기준 `c7a37af`, 미푸시). `fd6820b`, `f1adc4a`, `603533b`, `0b77165`, `16969e0`, `5457650`과 이 기록 커밋.
- **구현**: 시도 승인·실행 증거(V19), 대본 승인(V20), 실측 정렬·`shot-plan-1`, 제작 명세·참조 이미지 계약, `v2-media-3` 접수(U15), TTS·IMAGE 실행기 연결. 공급자는 fake뿐이며 기본 배선이 없어 운영에서 실행되지 않는다.
- **테스트**(격리 MariaDB 3317): 단위 474(실패 0, skip 11), 통합 345(실패 0, skip 8).
- **미실행**: 프론트 검사(이 worktree에 node_modules 없음), CI, FFmpeg 조건부 시험(skip), 실제 공급자·구독 Worker. 운영 DB에 V19·V20 미적용.
- **남은 구현**: 기획 단계 Worker 교환의 `v2-media-3` 연결(SCRIPT·SCENES 결과를 승인·명세로 채택), 검수 공급자 연결, 결과 파일 staging→FINAL과 24시간 복구, SUBTITLE~QC, 사람 보류 해제 화면·API, 프로필 동결, §25-5 롤백 도구, V2-05C 시험.
- **다음**: 독립 리뷰 → 위 남은 구현.

### V2-05B-DESIGN · PROPOSED · Codex 4차 리뷰 대응 (2026-12-02 KST)

- **기준·리뷰**: 설계 `2121983`, Codex `7d82c57`(CHANGES REQUIRED). R4-01·02만 수정했다.
- **변경 파일**: [설계](docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md) §24-1·§24-2(관련 §20~§22 행), DECISIONS.md, TASKS.md, STATE.md, [4차 대응 보고서](docs/reviews/V2-05B_CLAUDE_REVIEW_RESPONSE_4.md)
- **미실행**: 제품 테스트·CI·MariaDB 시험·유료 호출·migration·운영 DB
- **다음**: Codex 재검토(`2121983..HEAD`) → ADR-093·U7 사용자 결정 → fake 구현 배정. LEGACY 수정은 별도 배정.

### V2-05B-DESIGN · PROPOSED · Codex 3차 리뷰 대응 (2026-12-02 KST)

- **기준·리뷰**: 설계 `62cb388`, Codex 3차 리뷰 `3ffa97d`(CHANGES REQUIRED, R3-01~05). 리뷰 브랜치 미병합, 원문 미수정.
- **변경 파일**: [설계](docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md) §24-1·§24-2·§25-5·§26-0·§27-4와 참조 절, DECISIONS.md, TASKS.md, STATE.md, [3차 대응 보고서](docs/reviews/V2-05B_CLAUDE_REVIEW_RESPONSE_3.md)(신규)
- **실행한 검증**: 제품과 연결되지 않은 일회성 fixture(프레임 산술, 시도 승인·UNKNOWN 상태 탐색, 잠금 모델, 롤백 모델, 각각 음성 대조군 포함), 문서 링크·ADR·비밀정보 검사
- **미실행**: 제품 테스트·CI·MariaDB 동시성 시험·이전 앱 빌드 회귀·유료 호출·migration·운영 DB·Drive·NOVA
- **확인한 기존 제품 동작(미변경)**: fal·Gemini 어댑터의 비 2xx 응답 최대액 정산, `reconcile`의 자유 텍스트 미실행 근거 허용
- **다음**: Codex 4차 재검토(`62cb388..HEAD`) → 사용자 결정 → 단계 A. 승인 전 구현하지 않는다.

### V2-05B-DESIGN · PROPOSED · Codex 2차 리뷰 대응 (2026-12-02 KST)

- **기준·리뷰**: 설계 `46adef1`, Codex 2차 리뷰 `72a88db`(CHANGES REQUIRED, R2-01~06). 리뷰 브랜치는 병합하지 않았고 원문도 수정하지 않았다.
- **수정**:
  - 기준 절을 직접 고쳤다: §21(단계별 차단 조건 A~F), §23-4(청구 사건 정체성·차액 정정, B 비활성), §24, §25-4, §26, §27, §28
  - ADR-092·093·095·097 행 갱신, R2 절 추가
  - [2차 대응 보고서](docs/reviews/V2-05B_CLAUDE_REVIEW_RESPONSE_2.md)
- **폐기한 1차 대응 내용**:
  - 약한 operation 키 → 기존 effect 키·세대·요청 fence 재사용
  - 해시 등식
  - 100ms 확정 여유
  - "기한 뒤 최대액 정산"
- **미실행**: 제품 코드·테스트·CI·유료 호출·migration·원장 데이터·Drive·NOVA, 승인 상태 변경
- **다음**: Codex 3차 재검토(비교 `46adef1..HEAD`) → 사용자 결정 → 단계 A 승인 → 단계 B(fake 구현).

### V2-05B-DESIGN · PROPOSED · Codex 독립 리뷰 대응 (2026-12-02 KST)

- **기준·리뷰**: 설계 `ca27f5a`, Codex 리뷰 `8b8c7ee`(CHANGES REQUIRED, H6/M4/L1). 리뷰 브랜치는 병합하지 않았고 원문도 수정하지 않았다.
- **대응**: 11건 모두 설계를 수정했다. 근거 위치는 [대응 보고서](docs/reviews/V2-05B_CLAUDE_REVIEW_RESPONSE.md)에 있다.
  - 신규 §23~§31
  - 교체: §12, §13-4, §13-5, §20~§22
  - ADR-092~097, 보완 7건
- **철회**: 3차의 "3,000원으로 정가 약 25초 / 무음 약 45초 가능" 판단(ADR-088 보완). 가능 길이는 확정하지 않는다.
- **Wan 증거 조사**: Spike 요청 2건 ID와 파라미터를 확인했다. 콘솔은 일 단위 집계(request_id 없음, 수량 2.5, $0.125)이고 응답에 비용이 없다. **요청별 귀속 불가, U16 OPEN.**
- **원장 판단**: T02 원장 계약은 변경하지 않는다(CONFIRM·REFUND·ADJUSTMENT 재사용). 제작 경로에 증거 기반 정정을 추가한다(ADR-092).
- **미실행**: 제품 코드·테스트·CI·유료 호출·migration·Drive·OAuth·NOVA 등록, 승인 상태 변경
- **다음**: Codex 재검토(비교 `ca27f5a..HEAD`) → 사용자 결정 → 구현 분할(설계 §21).

### V2-05B-DESIGN · PROPOSED · 3차 최종 통합 설계 (2026-12-02 KST)

- **범위**: 설계·문서만 변경했다.
  - 다음은 하지 않았다: 제품 코드·Worker 리소스 변경, Skill 설치·실행, 유료 호출, Drive 연동·OAuth, migration, NOVA 수정·등록, 승인 상태 변경
- **브랜치**: `docs/v2-06-reference-image-pipeline`(기준 `ab5019d`, 1차 `0e8649a`, 2차 `a41b199`).
- **반영**:
  - Script-First Pipeline과 27단계(기존 단계에 매핑, 단계 enum 추가 없음)
  - 제작 명세 = SCENES `worker-output-2` 확장
  - 대본 기반 가변 길이(기존 40~60초 규칙과 충돌 C9)
  - 저비용 운영 후보(편당 3,000원, 일 1편, 월 90,000원)와 길이별 비용표
  - U2 안테나 해결(둥근 발광 구)
  - C1 해석(ADR-091)
  - 관리자 화면·Drive for Desktop 전달
  - 수동 게시와 게시 기록
  - YouTube 공식 정책 체크리스트
  - ADR-086~091
- **핵심 수치**: 3,000원 한도 안에서 가능한 길이
  - 정가 정산 기준: 재시도 없이 약 25초, 예비비를 포함하면 약 15초
  - 무음 단가가 검증되면: 약 45초, 예비비를 포함하면 약 35초
- **다음**: Codex 독립 검수(비교 `ab5019d..HEAD`, 3차만 `a41b199..HEAD`) → 사용자 결정·승인 → 구현 분할(설계 §21).

### V2-05B-DESIGN · PROPOSED · 2차 통합 설계 (2026-12-02 KST)

- **범위**: 설계·문서만 변경했다.
  - 제품 코드·Worker 리소스 변경, 외부 Skill 설치·실행, 유료 호출, migration, 운영 캐릭터 등록·복사, 승인 상태 변경은 없다.
- **브랜치**: `docs/v2-06-reference-image-pipeline`(기준 `ab5019d`, 1차 `0e8649a`).
- **조사**:
  - YouTube Agent Skill: 커밋 `a2feb21`, v1.0.0, MIT, 스킬 11개·도구 6개, 외부 의존 없음. 읽기 전용으로만 확인했다.
  - NOVA 리소스 6종: 해상도·크기·무결성·SHA-256·외형 확인. 로고·글자 없음.
  - **안테나 모양이 명세(별)와 다르다(둥근 구).**
- **문서**:
  - [V2-05B 설계 2차 통합본](docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md)
  - ADR-082~085와 077~081 보완
  - [캐릭터 라이브러리 가이드](docs/guides/CHARACTER_LIBRARY_GUIDE.md)
  - 로드맵·공급자·출처·미결·품질 정책·V2-06·색인 주석
- **결정 필요**:
  - C1: 자동 운영 모드와 사람 검토 원칙
  - C2: AI 클립 전용 경로와 3,000원 예산 충돌(50초 예시 예약 약 6,100원+)
  - U2: 안테나
  - U3: 권리 증빙
  - U5: 세부 모델
  - U13: IFNOVA 적용 순서
- **다음**: Codex 독립 검수(비교 `ab5019d..HEAD`) → 사용자 결정·승인 → 구현 작업 분할(설계 §19).

### V2-05B-DESIGN · PROPOSED · 참조 이미지 기반 영상 제작 설계 (2026-12-02 KST)

- **범위**: 설계·문서 변경만 했다. 제품 코드, migration, 유료 호출, 공급자 연동, 승인 상태 변경은 없다.
- **브랜치**: `docs/v2-06-reference-image-pipeline`, 기준 `ab5019d`(운영 제품 `254977c`).
- **문서**:
  - 핵심 설계: [V2-05B 설계](docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md)
  - ADR-077~081: 참조 이미지 모델, 캐릭터 라이브러리와 NOVA v1.0, 시작 이미지 검증 게이트, 절차적 애니메이션·립싱크 제외와 길이 정책, Pollo 비교 전용
  - 기존 문서 주석: V2-05 최종 설계, IFNOVA 요구사항, 06 공급자, 로드맵, 미결 사항, 운영 계획, 출처, 색인, 프로젝트 스킬
- **공식 출처 확인(2026-12-02)**: fal Nano Banana 2 Edit·2.1 Edit, Wan 2.6 Flash I2V. Pollo API 요금은 미확정이다.
- **사용자 결정 필요**: 설계 §11 U1~U12. YouTube Agent Skill의 실체, NOVA 로고 제거본·권리 증빙, 우선 이미지 모델, 재생성 상한, Pollo 비교 예산 등이다.
- **다음**: Codex 독립 검수 → 사용자 승인 → 구현 작업 배정. 구현은 승인 전 착수하지 않는다.

### V2-05-WORKER-OUTPUT-CONTRACT · APPROVED · DONE · 최종 승인 (2026-12-01 KST)

- **사용자 최종 승인**: 제품 수정 `254977c4fb154a6ec6c2e97fffc13597ce07bbd3`(`fix/v2-05-worker-output-review`)의 구현. Claude 최종 독립 검수 `6f4aa73f3e1da048406ba3f3be4d8e36d50ad2ad`의 결과를 수용했다. [검수 보고서](docs/reviews/V2-05_WORKER_OUTPUT_CONTRACT_FIX_FINAL_CLAUDE_REVIEW.md)
- **이력**: Claude 구현 `54cd9e1` → Codex 독립 검수 WO-R01~R03 → Codex 수정 `254977c` → Claude 최종 검수(신규 실질 결함 0, 비차단 N1~N3).
- **테스트**:
  - Codex 표적 166건 중 165 통과, 실패·오류 0, 건너뜀 1
  - Claude 표적 재실행(worker·discovery·stage·`WorkerStageAdoptionContractTest`) 실패 0, 건너뜀 1
  - 봉투 도구 테스트 통과
- **CI**: `254977c` 7/7 성공.
- **변경 없음**: migration·프런트엔드·빌드 설정 변경 0건(`e53ca9c` 대비).
- **비차단 의견 처리**:
  - N1은 [운영 절차서](docs/guides/V2-05_FIRST_IFNOVA_WORKER_RUNBOOK.md) 머리말과 §8에 반영했다(운영 JAR 기준 명시).
  - N2·N3은 향후 개선으로 `DECISIONS.md`에 기록했다. 제품 코드는 수정하지 않았다.
- **요청 #1 운영 결정**:
  - #1과 저장된 평가 8건을 유지하고 DISCOVER는 재실행하지 않는다. SELECT부터 재개한다.
  - 동결 지시문 `worker-instructions-6+ifnova-strategy-1`과 해시를 유지한다.
  - 출력 스키마에 한정한 [#1 전용 보충 안내](docs/guides/worker-supplements/ifnova-request-1/README.md)를 쓴다. SHA-256은 다음과 같다.
    - RESEARCH `41cbf1a5…ab8cc`
    - SCRIPT `cfbb6e94…bd607c`
    - SCENES `3db478a5…790bba`
  - SCENES의 `subtitleText = narration`. IFNOVA 자체 자막 OFF를 유지한다.
- **배포 상태**: **미배포**. 집 PC 운영은 아직 `e53ca9c`(백엔드 18085, 관리자 화면 5174)다. Codex가 집 PC 운영 환경과 ACL을 설정 중이므로, 배포·서버 재시작·외부 봉투 도구 교체는 [배포 인계](docs/handoffs/V2-05_WORKER_OUTPUT_CONTRACT_DEPLOY_HANDOFF.md)로 Codex에 넘겼다.
- **다음 작업**:
  1. Codex 배포와 배포 후 확인
  2. 봉투 도구 교체
  3. 사용자의 #1 소재 선택
  4. SELECT
  5. RESEARCH 검증 원문·권한 준비 후 RESEARCH
- **별도 승인 유지**: 유료 발송, 공급자 활성화, 운영 DB 변경, 업로드, main/integration 병합.
- 이번 기록에서 한 것: 문서와 보충 안내 추가만. 하지 않은 것: 제품 코드 수정, 전체 회귀, 운영 DB 변경, 유료 호출, 병합.

### V2-05-WORKER-OUTPUT-CONTRACT · IMPLEMENTED · Worker 출력 스키마 계약 결함 수정 (2026-12-01 KST)

- **배경**: IFNOVA 요청 #1의 DISCOVER 결과가 서버 스키마 오류로 거부됐다(`version`·`coreTopic`·`assertions` 누락, `evidencePlan` 문자열 배열).
- **원인**: 지시문에 스키마 이름만 있고 필드 구조가 없었다. "키 순서 자유" 문구는 서버의 정규 JSON 요구와 모순됐고, `subtitleText` "요약" 문구는 서버 검수와 모순됐다.
- **브랜치**: `v2/05-worker-output-contract`, 기준 `e53ca9c`(운영 배포 기준).
- **수정**:
  - `WorkerOutputContract`: 서버 결과 레코드에서 계약 문서를 생성하고, 채택 전에 경로별 구조 검사(`WORKER_OUTPUT_SCHEMA <경로>`)를 한다.
  - 새 요청의 지시문 끝에 계약을 첨부한다(`worker-instructions-8+ifnova-strategy-1`). 단계 지시문의 모순 문구를 고쳤다.
  - 봉투 도구가 정규 JSON을 만든다(절차서 §6·§7).
- **유지**:
  - 서버 검증(정규 문자열 일치, 기존 검수기, 입력·계보 해시), 결과 DTO, `worker-output-1`, IFNOVA 전략·마스터 프롬프트
  - 기존 요청의 동결 지시문
  - migration·OpenAPI 변경 없음
- **테스트**: worker·discovery·stage 패키지와 `WorkerStageAdoptionContractTest`의 표적 실행에서 163건 성공, 실패 0, 건너뜀 1. PowerShell 5.1 봉투 도구와 서버 `CanonicalJson`의 바이트 일치를 로컬 1회 확인했다.
- **CI**: 제품 커밋 `54cd9e1`, run 46611355689 7/7 성공. 집 PC 재개 절차는 [인수인계](docs/handoffs/V2-05_WORKER_SCHEMA_HOME_RESUME.md)에 있다.
- **미배포**: 운영 앱과 요청 #1은 바꾸지 않았다. 설치된 봉투 도구 교체, 배포, 요청 #1 계속 여부는 사용자가 결정한다.
- **다음**: Codex 독립 검수 → 사용자 승인 → 배포. 첫 제작 전에 RESEARCH용 서버 보유 검증 문서를 준비한다([보고서 §4](docs/reports/V2-05_WORKER_OUTPUT_CONTRACT_FIX_REPORT.md)).
- 유료 호출, 운영 DB 변경, 공급자 활성화, 무인 Worker 실행, 병합은 하지 않았다.

### V2-05-PAID-POLICY · APPROVED · 제품 구현 최종 승인 (2026-12-01 KST)

- **사용자 최종 승인**: PP-R01~R03 및 Wan 길이 계약 제품 구현. PP-R01~R03는 CLOSED를 유지하고, Wan 길이 계약 충족을 기록한다.
- **운영 기준 브랜치**: `review/v2-05-paid-policy-final`. 승인 기준 SHA `a5110247065881689c275ed95e84fa7b7802c889`(제품 코드 = `cb2837b`), CI 46583455926 7/7.
- 기존 V2-05·V2-05A·음원 사전 검증 APPROVED를 유지한다. 운영 음원은 `ifnova-audio-2026-12-ops-r2`, 155개다.
- **운영 DB 리허설**: Codex `1c619d5`의 문서 2건을 이 브랜치에 병합해 보존했다.
  - [리허설 보고서](docs/reports/V2-05_COMPANY_DB_MIGRATION_REHEARSAL.md): 백업, 격리 복원, V6·V9~V18 적용, prod 기동
  - [회사 PC 운영 준비](docs/guides/V2-05_COMPANY_OPERATIONS_PREPARATION.md)
  - 리허설 제품 `cb2837b`과 최종 기준 사이의 차이는 CI 대상·STATE·문서뿐이다. migration·`backend/src/main`·빌드·`infra`·프런트 변경은 0건이다.
- **유지**: Gemini `maximumChargeVerified=false`.
- **별도 승인**: 공급자 권리, 유료 발송, 운영 DB 변경, FLUX·Wan `maximumChargeVerified`, 업로드, main/integration 병합.
- **BACKLOG 3건**: 레거시 Wan 길이 접수 건 복구 회귀, 슬로모션 10초 버킷 비용, JVM 재시작 감사 시험의 저장소 내 회귀화(`DECISIONS.md`).
- 이번 기록은 문서만 변경했다. 제품 코드, 테스트 재실행, 운영 DB, 유료 호출, 공급자 활성화, 업로드, 병합은 없다.

### V2-05-PAID-POLICY · Claude 최종 독립 검수 · PP-R01~R03 CLOSED · 최종 승인 가능(사용자 승인 대기) (2026-12-01 KST)

- 대상 `v2/05-paid-policy-fix` `cb2837b`(CI 46562969240, 7/7). [독립 검수](docs/reviews/V2-05_PAID_POLICY_FINAL_CLAUDE_REVIEW.md)
- PP-R01·R02·R03 CLOSED, Wan 길이 계약 충족(5초 이하 → 5초, 5초 초과 10초 이하 → 10초, 정지는 명시 연출만). 출시 차단 결함은 없다.
- 표적 재실행(격리 MariaDB 3431, 보호 FFmpeg):
  - 단위 56: `PaidOperationPolicyTest` 18, `SupplierContractTest` 19, `MediaPlannerTest` 7, `RealComposerFfmpegTest` 6, `RealPaidItemsTest` 6
  - `PlanningExecutionIT` 표적 16
- migration 변경 0건(`827dfac`·`c58585f`·`v2/05-final` 대비). 기존 APPROVED 기록과 운영 준비 문서를 보존했다.
- 통합 후보: `review/v2-05-paid-policy-final`. `cb2837b` 위에 검수 문서·STATE·CI 대상만 추가했다. APPROVED 전환은 사용자 최종 승인 후다.
- 하지 않은 것: 제품 코드 수정, 운영 DB, 유료 호출, 공급자 활성화, 무인 Worker, 업로드, main/integration 병합.

### V2-05-PAID-POLICY-FIX · IMPLEMENTED · Claude 독립 검수 대기 (2026-12-01 KST)

- PP-R01~03 및 Wan 5.1초 정책을 별도 브랜치 `v2/05-paid-policy-fix`에서 구현했다. 제품 기반 `827dfac`, 검수 `787af3d`. 실제 모델·가격 계약에 결합된 TTS 수용, 신규 발송 전 불변 감사 기록, 실제 편집 구간 움직임 검사 및 5/10초 생성 버킷을 반영했다.
- 관련 단위·보호 FFmpeg 66/66 및 격리 통합 16/16, bootJar 성공. 실제 별도 JVM의 UNKNOWN 복구에서도 같은 감사 근거가 남고 공급자 재호출이 없음을 확인했다. 운영 DB·migration 적용 변경 없음.
- [수정 보고서](docs/reports/V2-05_PAID_POLICY_PP_FIX_REPORT.md). 다음은 최신 SHA CI 및 Claude의 독립 변경 검수다. 기존 승인 상태를 유지한다.

### V2-05-PAID-POLICY · TTS 제한적 위험 수용·Wan 5/10초 · IMPLEMENTED · 검수 대기 (2026-12-01 KST, 회사 PC)

- Claude Code. 브랜치 `v2/05-paid-policy`, 기준 `review/v2-05-audio-final` `c58585f`에 운영 준비 문서 `5b9e528`을 병합했다(`c937678`). [수정 보고서](docs/reports/V2-05_PAID_POLICY_FIX_REPORT.md), 결정은 `DECISIONS.md`.
- **Gemini TTS**: `maximumChargeVerified=false`를 유지한다. 사용자 위험 수용 기록(`maximumChargeRisk*`)이 있고 가격 기간 안일 때만 발송한다.
  - 대상은 `gemini-3.8-flash-tts`로 코드에서 고정했다. 다른 SKU는 `OUT_OF_SCOPE`다.
  - 원장 증빙과 자산 계보에 결정 참조를 남긴다.
  - 예약 초과 정산 시 그 요청의 후속 유료 발송을 차단하는 기존 동작을 IT로 확인했다.
  - 3,000원은 운영 예산이며 절대 상한이 아니라고 명시했다.
- **Wan**: 생성 요청 길이를 5·10초로 제한했다(견적·예약·동결·payload 일치, 그 밖의 길이는 예약 전 차단). 생성 길이와 편집 길이를 분리했다.
  - 잘린 부분에만 움직임이 있으면 기존 움직임·큐 검수로 보낸다.
  - 5.1초 장면은 기존 정지 정책으로 5초 생성 + 0.1초 정지가 된다(사용자 확인 필요).
- **테스트**: 격리 MariaDB 11.8.2, 보호 FFmpeg, `--rerun-tasks` 전체 회귀:
  - 단위 418(건너뜀 2), 통합 314(건너뜀 1), 실패 0, bootJar 성공
  - `PaidOperationPolicyTest` 13, `PlanningExecutionIT` 67, `ProductMediaIT` 20/20
- 하지 않은 것: 유료 호출, 운영 DB 변경, 공급자 활성화, 무인 Worker, 업로드, main/integration 병합, migration·OpenAPI 변경, Chirp 3: HD.
- **다음**: CI 확인 → 독립 검수 → 사용자 승인.

### V2-05-AUDIO-PRECHECK · APPROVED · 사용자 최종 승인 (2026-12-01 KST)

- 승인 기준 `review/v2-05-audio-final` `5f00151592347e4a859f5c1f772847ac4d16f8b0`. AP-R01~03 CLOSED, 실제 JVM 재시작 복구, 운영 카탈로그 Fake E2E 11단계, 미해결 예약 0건, 기준 CI 7/7을 수용했다. I2V 발송과 브라우저 재검수는 범위 밖이었다.
- 기존 V2-05·V2-05A APPROVED를 유지한다. 운영 카탈로그 r2에서 두 음원을 격리해 155개를 검증했다. 기존 카탈로그, 원본 및 증빙을 보존했다.
- 운영 DB와 Flyway 변경 없음. Scratch 6개는 보존했다. 실제 운영 DB 준비 시 lease와 비용 예약을 재확인한다. 부족한 태그는 확정 SCENES에서 필요할 때 보완한다. [최종 승인 및 카탈로그 검증](docs/reports/V2-05_AUDIO_PRECHECK_APPROVAL_AND_CATALOG_R2.md)

### V2-05-PAID-READINESS · 결정 반영·Worker 도구 계약 검증·문의 채널 확인 (2026-12-01 KST, 회사 PC)

- **음원 사전 검증**: AP-R01~R03 CLOSED(Codex 최종 재검수), 사용자 구현 승인. 최종 통합 검수 SHA `5f00151592347e4a859f5c1f772847ac4d16f8b0`(`review/v2-05-audio-final`). `v2/05-final`·integration 병합은 별도 승인.
- **음원**: `oga-run-cloth`·`oga-room-fridge` 격리를 결정했다. 운영 예상 155개, 실제 카탈로그 확정은 Codex가 맡는다.
- **비용**: Gemini `maximumChargeVerified=false`를 유지한다. FLUX·Wan 최대 청구 근거는 [미해결 조건 §6](docs/v2/V2-05_PAID_OPERATION_OPEN_ITEMS.md)에 정리했다.
  - **발견**: Wan 공식 스키마의 `duration`은 5·10·15초만 허용한다. 그런데 앱은 2~10초 임의 길이를 견적·요청할 수 있다. 수정 승인과 공급자 답변 전에는 Wan 승인을 보류하도록 권고했다. 제품 코드는 바꾸지 않았다.
- **Worker 도구**([Runbook §6](docs/guides/V2-05_FIRST_IFNOVA_WORKER_RUNBOOK.md)): 도구가 다음을 강제한다.
  - 요청 ID·attempt·job·epoch 일치, 동결 입력 해시, 스키마 1, 초안 무결성, 덮어쓰기 금지, 원자적 생성, API 키 환경변수 거부
  - 채택 권한은 서버에 그대로 남는다.
  - 시험: 정상 2건(앱 코드로 해석·계보 검증 통과), 거부 8건(종료 1, 파일 생성 0), 임시 파일 잔존 0
- **공급자 문의**: 미발송을 유지한다. 공식 채널을 확인했다: Google은 Cloud Billing Support(결제 계정 관리자 권한), fal은 이용약관 §18의 `support@fal.ai`. [문안](docs/v2/V2-05_PROVIDER_INQUIRIES.md)
- 하지 않은 것: 제품 코드, 전체 회귀, 유료 호출, 외부 문의 발송, DB, 공급자 활성화, 무인 Worker, 업로드.

### V2-05-PAID-READINESS · 신규 음원·문의 문안·미해결 조건·Worker 절차 (2026-12-01 KST, 회사 PC)

- Claude Code. 문서만 작성했다. 제품 코드, 유료 호출, 외부 문의 발송, DB, 공급자 활성화, 무인 Worker, 업로드는 0건이다.
- **[권리 검토 §8](docs/reports/V2-05_AUDIO_RIGHTS_REVIEW.md)**: `ifnova-audio-2026-12-ops` 157개(150개 유지, 10개 격리, 7개 추가)
  - 신규 7개의 원본 해시·현재 배포본·파형 대응은 7/7 일치한다.
  - **`oga-run-cloth`는 OGA-BY 3.0인데 CC0로 오기록됐다** → 격리하고 정정한다(`running` 태그는 이것 하나뿐).
  - `oga-room-fridge`는 실제 매장 환경 녹음이라 청취 전까지 보류한다.
  - 나머지 5개는 CC0를 확인했다.
- **[공급자 문의 문안](docs/v2/V2-05_PROVIDER_INQUIRIES.md)**: Google(Gemini TTS 최대 청구), fal(산출물 상업 이용·YouTube 수익화·과금). 사용자가 직접 발송한다.
- **[미해결 조건](docs/v2/V2-05_PAID_OPERATION_OPEN_ITEMS.md)**: 차단 조건 B1~B10, 세션 확인 S1~S5. 핵심은 Gemini TTS `maximumChargeVerified=false`(유지).
- **[첫 IFNOVA Worker 절차](docs/guides/V2-05_FIRST_IFNOVA_WORKER_RUNBOOK.md)**: 봉투 작성 PowerShell 도구를 포함한다. 앱의 실제 `WorkerEnvelopes`·`verifyLineage`로 형식 검증을 통과했다.
- **다음**: 문의 발송과 답변(사용자), 라이브러리 정정·음원 사전 검증 수정 통합(Codex), 이후 B1·B2·B4 결정.

### V2-05-AUDIO-PRECHECK · 최종 독립 재검수 및 검증 브랜치 통합 (2026-12-01 KST)

- Codex. AP-R01~03 CLOSED. 사용자 지시로 별도 검증 브랜치에만 통합했다. V2-05와 V2-05A APPROVED 상태를 유지한다.
- 카탈로그 157개를 사용한 격리 Fake 시험에서 신규 IMAGE 직전 차단과 보완 후 렌더·QC 성공을 확인했다. 실제 두 JVM의 동결 TTS 회복에서 신규 예약 0과 복원 후 한 번만 발송됨을 확인했다.
- 운영 DB 스키마·migration 변경 없음. scratch 6개 삭제 없음. 읽기 전용으로 현재 lease·예약을 확정하지 못했다. 제품 승인 판단과 증거는 [최종 독립 재검수](docs/reviews/V2-05_AUDIO_PRECHECK_FINAL_CODEX_REVIEW.md)에 남겼다.

### V2-05-AUDIO-PRECHECK-FIX · IMPLEMENTED · 재검수 대기 (2026-12-01 KST, 회사 PC)

- Claude Code. 브랜치 `v2/05-audio-precheck`, 기준 제품 `20b7ca7`, Codex 독립 검수 `7b125c7`(fast-forward로 포함).
- **[수정 보고서](docs/reports/V2-05_AUDIO_PRECHECK_FIX_REPORT.md)**
  - AP-R01: 사전 검증이 RENDER의 `CueSheet.resolve`와 채널 분위기 결합(`CueSheet.withChannelMood`)을 그대로 재사용한다. Codex boing 재현 회귀를 추가했다.
  - AP-R02: operation이 없는 첫 item을 예약하기 직전에 검사한다. 동결 후 재시작한 단계도 신규 비용·발송 0건으로 대기하고, 접수된 item은 계속 조회·정산한다.
  - AP-R03: IMAGE 발송 직전 검사는 TTS 정렬 실측(장면 길이·구간 범위)으로 RENDER와 같은 타임라인을 쓴다. 현재 계약에서 후보 자격은 길이와 무관하다는 점을 보고서에 함께 적었다.
- **테스트**: 격리 MariaDB 11.8.2(127.0.0.1:3431), 보호 FFmpeg, `S:\s\apr-20261201-1`. `--rerun-tasks :backend:test :backend:integrationTest :backend:bootJar` 결과:
  - 단위 403(건너뜀 2), 통합 313(건너뜀 1), 실패 0, bootJar 성공
  - `PlanningExecutionIT` 66, `ProductMediaIT` 20/20, 보호 FFmpeg 7/7
  - 발송 직전 검사를 비활성화하자 새 IT 3건이 실패함을 확인한 뒤 원복했다.
  - 프런트는 변경하지 않았다.
- **결정 기록**(`DECISIONS.md`):
  - 집계 단위 청구 대조를 수용하고 `billingReconciled`를 승인 가능으로 기록했다(운영 설정은 미변경).
  - TTS `maximumChargeVerified=false` 유지, Chirp 3: HD 보류.
  - Wan 무음 25% 근거를 기록하되 최대 예약은 유지한다. `generate_audio=false`를 확인했다.
  - 공급자 권리는 별도 확인 항목으로 유지한다. 2027 TTS 단가 변경은 `validUntil`에 반영한다.
  - 근거 보고서는 `v2/05-paid-readiness-review` `aec4255`에 보존돼 있다.
- **CI**: 코드 커밋 `6b7a7d3`에서 run [46553886893](https://github.com/Hjinsu/ai-studio/actions/runs/46553886893) 7/7 성공.
- **다음**: Codex 재검수(`7b125c7..`6b7a7d3``) → 사용자 승인 → `v2/05-final` 병합 여부 결정.
- 하지 않은 것: 유료 호출, 운영 DB 변경, 공급자 활성화, 무인 Worker, 업로드, 병합, migration·OpenAPI 변경.

### V2-05-AUDIO-PRECHECK · IMPLEMENTED · 독립 검수 대기 (2026-12-01 KST)

- Claude Code. 브랜치 `v2/05-audio-precheck`(별도 worktree), 기준 `v2/05-final` `f1e33f1`.
- 문서: [구현 보고서](docs/reports/V2-05_AUDIO_PRECHECK_REPORT.md), **[재개 인수인계](docs/handoffs/V2-05_CLAUDE_RESUME.md)**
- **변경 내용**: 승인된 최소 수정안. 첫 유료 TTS와 IMAGE 발송 전에 다음을 RENDER와 같은 선택 계약으로 검사한다.
  - 음원 라이브러리 스키마
  - 상업 이용·게시·편집 권리
  - CRITICAL 음원의 존재와 태그 일치
  - 파일 해시
- **실패 시**: `deferStep`으로 대기한다. 시도·예약·발송은 0이다. 라이브러리를 보완하면 같은 요청이 재개된다.
- **유지한 것**: 기존 접수 작업의 조회·정산, RENDER 검증, TTS 프롬프트 사전 검증
- **추가하지 않은 것**: 새 테이블, migration, OpenAPI. 라이브러리 스키마도 바꾸지 않았다.
- **CI**: run 46468844931 7/7 성공(`85aab92`). **다음**: Codex 독립 검수 → 사용자 승인 후 `v2/05-final` 병합 여부 결정. 테스트 결과는 보고서 §4에 있다.

### V2-05-PAID-READINESS · 운영 준비 최종 자료 검증 (2026-12-01 KST, 회사 PC)

- Claude Code. 브랜치 `v2/05-paid-readiness-review`(기준 `v2/05-final` `f1e33f1`)에서 문서만 바꿨다.
- 음원 사전 검증 브랜치 `v2/05-audio-precheck`는 Codex 독립 검수 중이므로 건드리지 않았다.
- **[청구 대조 보고서](docs/reports/V2-05_BILLING_RECONCILIATION.md) 2차 갱신**
  - fal 실효 1,371.6원/USD(카드 13,716원 ÷ 유상 $10). Wan I2V 2.5초 청구는 무음 25% 과금으로 원인을 확인했다.
  - Gemini 46.8원(Gemini 3.8 Flash TTS, Default Gemini Project)이 사용량과 일치한다(실효 약 1,342원/USD). 추가 2회 요청은 비용 영향이 없다.
  - 세금·수수료는 미확인이다. 등록 환율 1,851.3원/USD 이상을 유지한다.
- **Gemini TTS 최대 청구**
  - "청구 ≤ max_output_tokens"를 보장하는 공식 문구는 없다. `maximumChargeVerified=false`를 유지한다.
  - 모델 출력 한도 16,384 기준 참고 상한은 약 281원/요청(보장 아님)이다.
  - 2027-01-01부터 단가가 2배가 된다.
  - 글자 단위로 청구되는 대체 SKU는 Cloud TTS Chirp 3: HD다(조사만 함).
- **[음원 독립 권리 검토](docs/reports/V2-05_AUDIO_RIGHTS_REVIEW.md)**
  - 대상: `audio-2026-12-company` 160개
  - 원본 해시 160/160, 변환 대응 160/160, 게시물 15/15 CC0를 다시 확인했다.
  - 격리 후보 4개: Dark Sci-Fi 3개, JRPG 1개.
  - 제3자 권리와 Content ID는 미확인이다. 환경 녹음 6개는 청취가 필요하다.
- **[공급자 권리 검토](docs/reports/V2-05_PROVIDER_RIGHTS_REVIEW.md)**: FLUX는 근거 있음. Wan I2V는 배지만 있음. Gemini는 소유권 비주장이고 명시적 허용 문구가 없다.
- 하지 않은 것: 제품 코드 변경, 유료 호출, 운영 DB 변경, 공급자 활성화, 무인 Worker, 업로드, 병합. 라이브러리 파일(Codex 산출물)은 수정하지 않았다.
- **다음**: 사용자 결정. 근거는 각 보고서의 "남은 사용자 결정"에 있다.
  - `billingReconciled` 전환
  - TTS 위험 처리
  - 격리 후보 적용
  - fal 서면 확인

### V2-05-PAID-READINESS · Spike 청구 대조(부분)·음원 사전 검증 제안 (2026-12-01 KST)

- [청구 대조 보고서](docs/reports/V2-05_BILLING_RECONCILIATION.md)
  - fal: 사용자 CSV를 모델별 일자 합계로 대조했다. FLUX와 T2V는 일치, Wan I2V는 2.5초·$0.125로 원장보다 낮다. 합계 $0.634 ≤ 원장 $1.009이고 초과 청구는 없다. 선불 크레딧 $20이며 원화 실효 환율은 미확인이다.
  - Gemini: 토큰 670/3,837이 원장과 일치한다. 청구액, 귀속, 요청 2회 추가분은 미확인이다.
- 최대 예약 기준은 완화하지 않았다. TTS `maximumChargeVerified=false`와 세금·수수료 포함 환율 규칙을 유지한다.
- [음원 사전 검증 제안](docs/v2/V2-05_AUDIO_PRECHECK_PROPOSAL.md)은 PROPOSED이며 제품 코드는 바꾸지 않았다. TTS·IMAGE 발송 전에 라이브러리, 필수 음원, 태그, 무결성, 권리를 검사하고 실패하면 `deferStep`으로 대기하게 하는 안이다. 코드 반영 전에는 SCENES 검수 시 수동으로 대조한다.
- 하지 않은 것: 유료 호출, 운영 DB 변경, 공급자 활성화, 무인 Worker, 업로드, V2-06 착수. 원본 청구 자료(키 식별자, 계정 이메일 포함)는 Git 밖에 둔다.

### V2-05-PAID-READINESS · 준비 자료 PREPARED (2026-12-01 KST)

- Claude Code. 문서와 Git 밖 대조 도구만 만들었다.
- **하지 않은 것**: 제품 코드 변경, 유료 API 호출, 운영 DB 변경, 공급자 활성화, 무인 Worker, 업로드, V2-06 착수
- **문서**:
  - [준비 자료](docs/v2/V2-05_PAID_READINESS_PREP.md): Spike 14회 호출별 대조표, 청구 자료 입력 형식, 환율 규칙 검토, 첫 영상 사용자 작업 12단계
  - [음원 라이브러리 가이드](docs/guides/AUDIO_LIBRARY_GUIDE.md)
  - [사전 검증 계획](docs/v2/V2-05_PAID_OPERATION_READINESS_PLAN.md): TTS 위험 미승인 반영
- **대조 도구**: `C:\Users\rlead\AI-Studio-V2-05-Spike\reconcile\` 폴더(Git 밖)
  - `reconcile.mjs`, `ledger-calls.csv`, 입력 템플릿 2종
  - 원장 합계 14회, $1.043869, 1,937원을 재현했다.
  - 가상 입력으로 초과 청구, 누락, 카드 실효 환율 판정을 확인했다.
- **사용자 결정**: 공식 최대 청구 근거가 없는 Gemini TTS의 위험은 미승인이다. TTS SKU의 `maximumChargeVerified=false`를 유지하므로 실제 영상 제작은 시작되지 않는다.
- **환율 검토**: 예약과 정산이 같은 등록 환율을 쓰므로, 등록 환율 ≥ 실효 환율(부가세·수수료·결제 시점 변동 포함)이면 3,000원 상한이 보호된다. 코드가 하한을 강제하지 않으므로 운영 규칙(산식 + 2인 대조)으로 보완한다. 코드 보강은 BACKLOG다.
- **다음**: 사용자의 청구 자료(fal Usage, Gemini Billing, 카드 명세) 제공 → `node reconcile/reconcile.mjs console.csv card.csv` → `docs/reports/V2-05_BILLING_RECONCILIATION.md` 작성. 자료 제공 전에는 추가 유료 실험이 없다.

### V2-05 / V2-05A · APPROVED · 개발 종료 (2026-12-01 KST)

- **승인 범위**: Fake 기반 구현을 사용자가 최종 승인했다.
  - 제품 승인 SHA `b85e58e3015632ca26d0db98a9069cb5766221e8`(`v2/05-final`, 통합 코드 `ccb0bfa`)
  - 기록: [DECISIONS](DECISIONS.md#v2-05--v2-05a-구현-최종-승인-2026-12-01-kst)
- **실제 유료 운영은 별도 승인 대기다.**
- **결함 판정**: 다음이 모두 CLOSED다. 필수 수정은 없다.
  - B01, H01, H02, H03, M01
  - A-H01, A-H02, A-H03, A-M01, A-M02, A-L01
- **승인 근거**:
  - [독립 최종 확인](docs/reviews/V2-05_FINAL_CLAUDE_REVIEW.md)(원본 `review/v2-05-final` `87d5879`, 이 브랜치에 문서 그대로 반영)
  - [최종 통합 보고서](docs/reports/V2-05_FINAL_INTEGRATION_REPORT.md)
- **테스트 증빙**(Codex 최종 회귀, 독립 확인에서 재확인):
  - CI run 46457123417 7/7 성공
  - Windows 단위 391건, 실패 0
  - 격리 MariaDB 통합 307건, 실패 0, 건너뜀 1
  - V2-04 `ProductMediaIT` 20/20
  - 보호 FFmpeg 5/5
  - 프런트 Vitest 108/108
  - 실제 bootJar 영어 IFNOVA Fake 요청 1 SUCCEEDED
- **E2E 증거 영구 보관**: `%USERPROFILE%\AI-Studio-V2-05-Acceptance`, 29개 파일, `SHA256SUMS.txt` 전수 일치, Gitleaks 유출 없음.
  - 최종 MP4: SHA-256 `499b8312…f9417f`, 52.4초, 1080×1920 CFR30, −16.0 LUFS
  - 원장·감사·operation 스냅샷 3종, 동결 지시문
  - 독립 확인 시 ffprobe·EBU R128 출력을 추가했다.
  - 인증 파일, 설정, DB 덤프, 원시 로그는 보관하지 않았다.
- **이번 기록 작업**: 승인 문서만 변경했다(독립 확인 보고서 반영, STATE·TASKS·DECISIONS, 사전 검증 계획). 제품 코드 변경과 전체 테스트 재실행은 없다. 문서 diff 검사와 Gitleaks만 수행했다.
- **BACKLOG**(비차단, 보고서 §5):
  - 공급자 모드 대기 사유 라벨
  - RENDER 복구 재진입 직후 HOLD 시 로컬 재시도 1회 증가
  - 견적 만료 후 결과 채택 회귀
  - 움직임 검수 빈도 관측
  - V2-05 M02·L01
  - `ProductionMediaBudget.maximumKrw`의 세금·수수료 인자 미사용. 현재는 환율 등록값에 세금·수수료를 포함하는 운영 규칙으로 대체한다([사전 검증 계획](docs/v2/V2-05_PAID_OPERATION_READINESS_PLAN.md) §3).
- **다음**: [실제 유료 운영 사전 검증 계획](docs/v2/V2-05_PAID_OPERATION_READINESS_PLAN.md)의 사용자 확인 항목(R0)과 승인.
  - 실제 발송 스위치는 기본 false를 유지한다.
  - 신규 유료 호출, 운영 DB 변경, 무인 Worker, 업로드, main/integration 병합, V2-06 착수는 하지 않는다.

### V2-05-FINAL · IMPLEMENTED (2026-12-01 KST)

- 별도 `v2/05-final` worktree에서 승인된 두 수정본을 통합했다. 제품 코드 기준 `ccb0bfa152665cf322376674b18875a7ebf10d54`. 공급자 모드·동결 프롬프트·취소 정산·움직임 검수 경계를 함께 유지한다.
- 실앱 격리 Fake 요청 1의 Worker 사용자 실행, TTS·동적 미디어, 효과음·움직임 승인, JVM 재기동, 렌더·QC, 52.4초 MP4 다운로드와 재생을 확인했다. 진행 위치는 동일 SHA의 독립 최종 확인 및 사용자 승인이다. 운영 DB 및 유료 공급자 사용 없음. [최종 통합 보고서](docs/reports/V2-05_FINAL_INTEGRATION_REPORT.md)

작업 ID / 상태 / 변경 파일 / 테스트 명령 및 실제 결과 / 미해결 문제 / 다음 작업 / 필요 환경변수. 커밋 해시는 생성된 경우만 기록.

### V2-05A-FIX — 독립 검수 결함 수정 · IMPLEMENTED (2026-11-30 KST)

- Claude Code. 브랜치 `v2/05a-fix`(별도 worktree), 기준 `8d0083d`(제품 `bc08106`). [수정 보고서](docs/reports/V2-05A_FIX_REPORT.md), [검수](docs/reviews/V2-05A_CODEX_REVIEW.md)
- A-H01 IFNOVA en-US·SHORTS 서버 강제(채널 저장·언어 변경·요청 생성). A-H02 단계별 최종 지시문·출력 스키마 버전·TTS 스타일을 요청 프로필에 동결. A-H03 세션 열기 전 검증·롤백으로 시도 미소진, TTS 시작 전 대기(`RETRY_WAIT`), 대기 사유 `INSTRUCTIONS_UNAVAILABLE`. A-M01 DISCOVER 언어 기준. A-M02 서버 정책·운영 범위 문서화. A-L01 스킬 재검증 예외(별도 커밋).
- 공통 실행기 추가 지점(`ProductionExecutor.open`·`runMediaStage`, `ExecutionMapper.deferStep`, `MediaFlow`)은 Codex `v2/05-fix`와 충돌 가능. 보고서 §4. migration 없음, OpenAPI 대기 사유 1개 추가.
- 테스트: 단위 388(실패 0, 건너뜀 2), 통합 300(실패 0, 건너뜀 1, 신규 3 포함), V2-04 `ProductMediaIT` 20/20, 프런트 108, 실제 앱 영어 IFNOVA Fake E2E 요청 11 SUCCEEDED(발행 해시 = 동결 해시). 다음: 독립 재검수, V2-05 수정 승인 후 별도 통합 브랜치에서 결합.

### V2-05A — IFNOVA 고정 콘텐츠 전략 · IMPLEMENTED (2026-11-30 KST)

- Claude Code. 브랜치 `v2/05-content-strategy`(별도 worktree), 분기 `1f9ea08`. `v2/05-product`는 변경하지 않았다. [구현 보고서](docs/reports/V2-05A_CONTENT_STRATEGY_REPORT.md), [단계별 최종 프롬프트](docs/reports/V2-05A_PROMPTS.md)
- IFNOVA MASTER PROMPT v1.0 원문과 단계별 전략을 `content-intelligence/` 리소스로 추가했다. 채널 `realMedia.contentStrategy=ifnova`를 요청 프로필에 묶음 SHA-256과 함께 동결하고, Worker 지시문은 단계별로 공통 규칙·MASTER·해당 전략·창작 프로필·기존 스키마·검수(+IFNOVA 검수 전략)를 조합한다. 동결 해시가 다르면 발행·TTS 입력을 거부한다.
- IFNOVA를 en-US로 전환. 영어 내레이션 프롬프트를 TTS 스타일로 적용. 기본 SCRIPT 지시문의 ko-KR 고정과 TTS 기본 스타일의 한국어 고정을 채널 언어 기준으로 수정. 전략 없는 채널의 프로필 JSON·지시문은 유지.
- 테스트: 단위 382(실패 0, 건너뜀 2), 통합 297(실패 0, 건너뜀 1), V2-04 `ProductMediaIT` 20/20, 프런트 108, 실제 앱 영어 IFNOVA Fake E2E SUCCEEDED(요청 10). migration·OpenAPI 변경 없음.
- 별도 커밋으로 `ai-studio` 스킬의 시작 시 읽기 범위와 테스트 실행 범위를 좁혔다(모델·검증 수준 변경 없음).
- 미검증: 실제 영어 TTS 품질·비용, 실제 Worker 대본의 전략 효과, 별도 세션 독립 검수. 다음: Codex 독립 검수(`1f9ea08..v2/05-content-strategy`).

### V2-05-INTEGRATION — Claude 인계 · IMPLEMENTED (2026-11-30 KST)

- Codex 사용량 제한으로 사용자가 잔여 통합을 Claude에 인계(이번 인계에 한해 공통 코드 수정 권한). 착수 기준 `72304349`, 미커밋 변경 없음, Codex 커밋 보존. [통합 보고서 Claude 인계 절](docs/reports/V2-05_INTEGRATION_REPORT.md#claude-인계-통합-2026-11-30-kst)
- 사용자가 V2-04 절차로 16 GiB VHDX `S:`를 준비. 보호 실행기 혼합 렌더 4/4 통과. 보호 조건 변경 없음.
- 실제 앱 Fake 공급자 E2E 통과: 제작 요청 → Worker CLI 5단계 → TTS → 이미지·I2V → 효과음 HOLD → UI 승인 → 렌더 재개 → QC → SUCCEEDED. MP4 1080×1920 CFR30 H.264/AAC 52.4초, −16.0 LUFS, 자막 OFF, 비용 733원 ≤ 3,000원, 중복 발송·UNKNOWN 0. 접수 job 직후 JVM 강제 종료 시 재발송 없이 UNKNOWN 격리.
- 수정 결함: Worker RESEARCH 검증 문서 저장소 부재, 공급자 큐 대기 5분 정지, v2-media-2 QC 화면 크래시. 추가: Fake 전송(기본 OFF), 거부 사유 코드, E2E 스크립트·작성 도구.
- 테스트: 단위 376(실패 0, 건너뜀 4), 통합 297(실패 0, 건너뜀 1), V2-04 렌더 회귀 2/2·`ProductMediaIT` 20/20, 프런트 107, Gitleaks·diff 통과. 신규 migration 없음.
- 미검증: 실제 유료 공급자·청구 대조, 한국어 실제 낭독, 사용자 영상 인수, 별도 세션 독립 검수, Linux 보호 경로. 다음: Codex 독립 검수(`72304349..HEAD`).

### V2-05-INTEGRATION / REVIEW — IN_PROGRESS (2026-11-30 KST)

- 수용 기준 `996d7dc`의 CI는 Linux·프런트·OpenAPI·Gitleaks 통과, Windows 백엔드 단계 실패다. 로컬 단위 산출물 374건 중 373건 통과, 조건부 1건 건너뜀을 확인했다. 이전 전체 통합 산출물은 선택 실행 보고서로 대체되어 총계 확인 불가다.
- 실측 동적 계획·IMAGE/I2V 실행, 자막 OFF와 혼합 렌더/QC, 효과음 검수/승인 및 채널 창작 프로필 사용을 연결했다. V16을 격리 MariaDB에서 적용했다. 상태는 IN_PROGRESS. 다음 검증은 Fake FLUX·Wan·음원 fixture를 앱의 보호 실행기까지 연결해 최종 MP4를 생성하는 것이다.
- 격리 IT 58건 중 57건 통과(조건부 1건 건너뜀). 효과음 UI Edge 대역 검증 라이트·다크 데스크톱과 다크 모바일 3건 통과. 보호 렌더 준비 검사는 전용 scratch 볼륨 조건에서 중단됐다. 관리자 권한으로 별도 32 GiB 이하 테스트 볼륨을 준비한 뒤 보호 렌더와 앱 Fake 전체 경로를 검증한다.

- 사용자 수용 기준 `3878310`에서 잔여 통합을 재개했다. 명시적 `v2-media-2` API 생성·프로필 동결·선행 단계 claim 제한과 비용 경계 안의 TTS 실행을 연결했다. 설정 `ai-studio.production.media.real-pipeline-enabled`는 기본 false다. 다음 구현은 PCM과 원장 잔액 기반 장면 선택의 동결 및 I2V 앞 프레임·효과음 검수·렌더 연결이다. 신규 migration 없음.
- 격리 MariaDB에서 Worker 계획 인계 및 Gemini 모의 42초 TTS 비용·자산 채택을 확인했다. 프런트 제작 시작 UI의 변경 후 lint·107개 테스트·빌드가 통과했다. 보호 혼합 렌더와 최종 MP4를 포함하는 앱 전체 E2E는 미실행이다.

- Codex. 작업 브랜치 `v2/05-product`, 제품 인계 `e6e4465`, 공통 `5f859a8`, 스파이크 `d4d42e1`. 체크포인트 `5cb5d20`으로 제품 브랜치 CI를 켰다. [CR별 통합 보고서](docs/reports/V2-05_INTEGRATION_REPORT.md)
- 요청별 Worker lease, 파일 교환, CLI 실행 경계, Worker 상태 및 계획 계보 API/OpenAPI/화면을 연결했다. 채널 창작 설정을 스냅샷에 넣는 형식을 마련했다.
- V2-04 외부 자산 SHA-256 39/39. FFmpeg·fixture·font를 지정한 기준선 단위 374건 중 373건 통과, Linux 1건 건너뜀. 격리 MariaDB 전체 통합 293건 중 292건 통과, 조건부 live edge 1건 건너뜀. V2-04 `ProductMediaIT` 20건 및 렌더 회귀 2건 통과. 코드 `c2633ca`에서 Worker 관련 격리 IT 47건 중 46건 통과, 조건부 1건 건너뜀. FFmpeg 혼합 렌더 포함 관련 단위 12건 통과. 프런트 107건, lint·타입 검사·빌드, OpenAPI 검사, bootJar, diff·Gitleaks 통과. 신규 migration 없음.
- 다음 작업은 CR-01~03의 명시적 요청 생성·실행기 및 TTS→실측 계획→이미지→클립·렌더/QC를 기존 원장에 연결하는 것이다. CR-07의 PTS 큐 검수·HOLD, Fake 앱 전체 경로, CI, 별도 세션 독립 검수 및 실제 영상 사용자 인수는 남았다.

### V2-05-DESIGN — 상세 설계 (2026-11-27 KST, PROPOSED)

- 담당 Codex. 브랜치 `v2/05-design`, 설계 착수 기준 `9ca44233b402c6a26e5708c4182453b97d3f2045`. `origin/v2/integration` `e51e64971a9e16251b38f86e23f7c778e7eb11eb`과 V2-04 DONE, 최종 B01·B02 수정의 조상 포함 관계를 확인했다.
- 변경: [상세 계획](docs/v2/V2-05_IMPLEMENTATION_PLAN.md), [저장소 대조](docs/v2/V2-05_REPOSITORY_DESIGN.md), [공급자·스파이크](docs/v2/V2-05_PROVIDER_SPIKE.md), IFNOVA 요구사항·기존 공급자 조사·v2 색인, TASKS·DECISIONS·STATE. 문서 범위.
- 검증: Git 원격 SHA·조상 확인, staged diff check 및 Gitleaks. 제품 테스트 미실행, Migration 생성·적용 없음. 실제 청구·공급자 장애 복구·Linux 제품 경로는 미검증이다.
- 다음: 사용자 설계 승인과 구현 배정 후 공통 브랜치에서 모의 공급자와 격리 MariaDB 검증을 착수한다. 실제 호출은 공급자·SKU·권리·최대 지출을 별도 승인받은 스파이크로 한정한다.

- 동적 연출 후속 설계는 `v2/05-design`의 `9e94a28ed0b4441f67954bc6e222700f8bb16b38`에서 시작했다. 상세 계획·저장소 대조·공급자 스파이크·IFNOVA·기존 공급자 조사·DECISIONS·STATE를 갱신했다. 문서 검증은 변경 범위·로컬 링크·staged diff check·Gitleaks로 수행하며 제품 테스트 및 Migration 실행은 범위 밖이다. 다음은 설계 검토와 구현 및 유료 실험의 별도 승인이다.

- 최종 검토 R01~R06은 설계 SHA `e327f20317d2335aa342eae001818ccf6cf7a12d`에서 보완했다. 변경은 상세 계획·저장소 대조·공급자 스파이크와 이 인수 기록이다. 문서 범위·링크·staged diff·Gitleaks를 검증한다. 제품 테스트 미실행, Migration 미생성·미적용. 다음은 무과금 S0 준비, 별도 승인 후 유료 S1~S4다. 제품 구현과 최초 실제 영상은 별도 승인 대기다.

- 사용자 수용 설계 `5d6fa55ffafa09dc29b33950bdffe7c6ac64700d`의 [Claude S0~S4 인수인계](docs/v2/V2-05_SPIKE_CLAUDE_HANDOFF.md)를 문서로 작성했다. 다음 작업은 Claude의 무과금 S0다. 유료 S1~S4는 별도 승인 대기이며 공통 계약·제품은 결과와 최종 설계 승인 이후 착수한다. 제품 테스트 및 Migration 실행 없음.

- 구독 기반 외부 AI Worker를 별도 검증 작업으로 검토했다. 기준 `45398488236427d84c49397a4ba235c1babe045b`. [검토 보고](docs/v2/V2-05_EXTERNAL_AI_WORKER_REVIEW.md)에 공식 조건, 기존 단계 통합, 운영 복구와 S1 대체 범위를 기록했다. 설계는 PROPOSED. 다음은 허용 범위 확인과 별도 작업 승인이다. 제품 테스트·CLI 모델 호출·DB 변경 없음. 기존 상세 설계 파일의 로컬 삭제 상태는 보존했다.

- 외부 Worker의 별도 검증 방향 수용을 [검증 계획서](docs/v2/V2-05_EXTERNAL_AI_WORKER_VALIDATION_PLAN.md)에 기록했다. 로컬·원격 설계 SHA와 Claude 스파이크 SHA가 각각 일치하며, 기존 설계 파일은 양쪽 커밋에 있고 로컬 미스테이지 삭제만 확인했다. 다음은 별도 작업 배정과 W01 공식 조건 확인이다. 제품·DB·스케줄러 변경, CLI 호출, 무인 실행 및 파일 복구 없음.

- 외부 Worker 1차 검증. 문서 푸시 기준 `3979d624f2cfb3162d8c6f68d62cda401a52a3d5`. 별도 임시 폴더에서 `codex login status`는 ChatGPT(72ms), `claude auth status`는 claude.ai Pro/firstParty(637ms)로 확인. 계정별 추가 크레딧 소비·자동 충전 차단은 미입증이며 무인 운영의 이용 조건도 미확정이다. 실제 모델 실행을 보류해 초안·검수 품질/시간/구독 사용량은 미측정, 이번 검증의 유료 API·모델 호출은 0건이다.
- 기존 S1 TOPIC-A/B 원문으로 임시 PowerShell 파일 왕복을 모의 검증했다(126ms). 요청·모의 초안·모의 검수본 JSON의 같은 폴더 내 임시 쓰기·flush·이동, ID/버전 및 SHA-256 계보 일치, 표본 원문 해시 보존을 확인했다. 실제 CLI 파일 작업, 장애 복구와 제품 테스트는 미검증이다. 다음은 계정별 추가 과금 차단을 증명한 뒤 승인 범위의 일회성 생성/검수를 진행하는 것이다. 기존 미스테이지 삭제, DB·Migration·제품 코드 및 스케줄러 상태를 유지했다.

- [외부 Worker 2차 검증](docs/reports/V2-05_EXTERNAL_AI_WORKER_ROUND2.md)은 계정별 추가 과금 차단 미확인으로 실제 실행 보류. 모델 호출·유료 API·제품 테스트·Migration 실행 없음. 다음은 동일 CLI 계정의 크레딧 차단 근거 확인 뒤 S1 표본 2개 일회성 검증이다.

- 외부 Worker 2차 재개에서 사용자 제공 과금 설정을 기록하고 Claude S1 초안 2건 및 요청-초안 해시 검증을 완료했다. Codex 기본 구독 연결의 내부 재시도 차단 방법 미확인으로 독립 검수는 보류했다. [재개 결과 및 증거](docs/reports/V2-05_EXTERNAL_AI_WORKER_ROUND2.md). 제품 테스트·DB·Migration 실행 없음. 다음은 Codex 재시도 차단 방법 확인과 검수 완료다.

- 사용자 승인으로 구독 CLI 내부 재시도를 허용한 뒤 기존 Claude 초안 2건의 Codex 일회성 검수를 완료했다. 스크립트 재호출 0, resultScript 스키마·해시 및 원본 보존 확인. [결과](docs/reports/V2-05_EXTERNAL_AI_WORKER_ROUND2.md). 제품 테스트·DB·Migration 없음. 무인 반복 및 제품 통합은 별도 승인 대기다.

- 사용자가 [외부 Worker 소재 발굴 확장 방향](docs/v2/V2-05_EXTERNAL_AI_WORKER_DISCOVERY_REVIEW.md)을 승인했다. 상태는 PROPOSED. 기존 DISCOVER·SELECT, 파일 Worker, MariaDB 상태·fencing을 재사용한다. 독립 검수 2건은 결과 파일 해시를 재확인했다. 다음은 Claude S2~S4 완료 후 전체 결과의 V2-05 최종 설계 반영이다. 무인 반복 실행 보류, 제품 테스트·모델/API 호출·DB·Migration 없음. 기존 상세 설계 파일의 미스테이지 삭제를 보존했다.

- 2026-11-28 V2-05 오디오 연출 개선을 PROPOSED 설계에 반영했다. 설계 기준 8e945e6c2952dc73ee0d5aa0b38434714bf4e117, S2~S4 근거 d4d42e154e119ba0e732a6b3947edd6d1636b76c. 변경은 저장소 설계·IFNOVA 요구사항·STATE. 기존 상세 계획 파일의 미스테이지 삭제를 보존했다. 문서 diff와 비밀정보를 검사했다. 제품 테스트·DB·Migration·유료 API 미실행. 다음은 최종 설계 검토와 구현 승인이다.

- 2026-11-28 V2-05 최종 통합 설계와 착수 준비를 PROPOSED로 정리했다. 설계 브랜치 기준 8e945e6, 원격 V2-04 통합 e51e649, Claude S2~S4 d4d42e1. 변경 문서는 [최종 설계](docs/v2/V2-05_FINAL_DESIGN.md), 공통 계획, Claude 인수인계, 오디오/IFNOVA 계약, v2 색인, STATE·TASKS·DECISIONS다. 기존 상세 계획은 양쪽 커밋에 같은 blob으로 남고 로컬 미스테이지 삭제를 보존했다. 이번 구현 기준은 새 최종 설계 문서다.
- 정적 Git 범위·링크·diff 및 Gitleaks 검증. 제품 테스트, DB 변경·Migration 실행, 추가 스파이크 및 API 호출 없음. 실제 청구 대조 및 보호 렌더 인수 미완료. 다음은 사용자 최종 설계·착수 승인 후 Codex 공통 계약 구현, 공통 SHA 동결 후 Claude 제품 작업이다.

### V2-05-COMMON · IN_PROGRESS (2026-11-28 KST)

- 사용자 승인 기준 ac193284d127d78154777879c5e77da5266dafd2에서 별도 v2/05-common worktree로 착수했다. 설계 단계 종료 및 승인 기록을 갱신했다. 기존 v2/05-design worktree의 상세 계획 미스테이지 삭제를 보존했다.
- 1차 공통 변경은 v2-media-2 순서·채널 오디오/자막 옵션, 미디어 어댑터·동적 장면/오디오 타입, 수동 Worker 입력/초안/검수 lineage와 원자 파일 발행, 현재 lease에서 DB 중복 적용 방지, V14의 요청 상한·영상 자산·작업 ID 저장 및 제한된 앱 권한이다.
- 제품 공통 기준 SHA는 아직 확정하지 않았다. 다음은 기존 discovery/planning 결과 채택 경로에 수동 교환을 연결하고 신규 프로필의 발행·수집 API 및 유료 어댑터 permit/receipt·조회/UNKNOWN 복구를 통합하는 일이다. 신규 프로필의 공개 활성화, 외부 Worker 무인 반복, 실제 유료 API, 운영 DB 적용은 하지 않았다.
- Java 21과 별도 loopback MariaDB에서 Worker reclaim/stale/rollback/중복 적용 집중 통합 테스트 PASS. 로컬 전체 FFmpeg 실행은 집중 테스트와 출력 폴더가 겹쳐 결과 집계 실패. CI Windows 초기 fixture 경로 실패를 실제 경로 사용으로 수정했으며 제품의 경로 가드는 유지했다. 사용자 운영 DB, main 및 integration 병합은 범위 밖이다.
- 코드 검증 기준 dc8fb3b574d7399ed6889f14a07d71af6ecd4988. 로컬 FFmpeg fixture를 사용한 B01 기간 만료 미발송 종료와 B02 마지막 QC 재시작 복구 2/2 통과. [GitHub CI](https://github.com/Hjinsu/ai-studio/actions/runs/46031716233)의 Linux 단위·격리 통합과 Windows 단위, OpenAPI·Gitleaks 및 프런트 검증 통과를 확인했다. 전체 워크플로 상태는 실행 기록을 참조한다.
- V10 DISCOVER 및 V12 계획 결과의 유료 receipt 필수 귀속과 무과금 Worker의 연결에는 핵심 소유권 변경이 필요하다. DECISIONS의 상호 배타적 소유 근거 제안에 대한 승인 전 SELECT/계획 채택 연결은 보류한다. 아직 공통 완료 및 Claude 착수 기준 SHA를 발급하지 않았다.

- 잔여 공통 구현 승인 기준 73095da387f42707a21cd0f5127e8010d2a4b65a. V15 유료/Worker 배타 소유권, DISCOVER/SELECT·계획 결과 채택, 3,000원 상한, 공급자 permit/receipt와 기존 job의 UNKNOWN 증거 연결을 추가했다. 초기 단위와 격리 MariaDB 집중 테스트에서 V15 업그레이드, DISCOVER→SELECT, 지문 변경, 부분 롤백, mock 발송 및 동일 ID 복구를 확인했다. 전체 V2-04/FFmpeg 독립 회귀 및 최종 CI 확인 후 공통 SHA를 확정한다. 제품 구현·운영 DB·유료 호출·무인 실행 없음.

### V2-05-COMMON · IMPLEMENTED (2026-11-29 KST)

- `v2/05-common`의 재개 기준은 로컬·원격이 일치한 `7855c7241ee703b7bb3d4c526f193421e0b9f784`다. 이번 커밋은 `PlanningExecutionIT.java`의 DISCOVER → SELECT → RESEARCH → SCRIPT → SCENES 및 배타적 귀속·중복 적용 회귀와 STATE·TASKS·DECISIONS·공통 계획·Claude 인수인계 변경을 포함한다.
- 자체 자막 OFF, Gemini TTS Puck, FLUX Schnell, Wan I2V Flash를 제품 기본값으로 인계한다. 캐릭터 중심 연출, 동적 미디어와 실제 동작 기준 음향 큐는 [Claude 인수인계](docs/v2/V2-05_FINAL_CLAUDE_HANDOFF.md)에 기록했다.
- Java 21 `gradlew.bat :backend:test :backend:integrationTest :backend:bootJar --rerun-tasks --no-build-cache`의 Windows 단위 334건 통과, Linux 전용 1건 환경상 생략. 단위 결과에는 두 소재 FFmpeg 렌더가 포함된다. 초기 Worker 통합 실패는 실제 Worker에서 fixture 근거가 거부된 경우였고, 서버 보유 문서를 모의한 뒤 `:backend:integrationTest --tests '*PlanningExecutionIT.reviewedWorkerDiscoveryUsesExistingSelectWithoutCreatingCostEvidence'` 집중 검증이 통과했다.
- 전체 통합 재실행 명령은 `gradlew.bat :backend:integrationTest :backend:bootJar --no-build-cache`다. 다른 실행과 분리된 DB·작업 트리·FFmpeg 결과 경로에서 수행했다. 결과 경로는 로컬 임시 디렉터리 `v205-final-2d510625ec5e4a40a5fdc00c43a2e76b`의 `final.log`와 `verified/backend/build/test-results/integrationTest`다. 최신 원격 CI 결과는 이 커밋의 [공통 브랜치 CI](https://github.com/Hjinsu/ai-studio/actions?query=branch%3Av2%2F05-common)에서 확인한다. 로컬 staged diff와 Gitleaks 검사 통과.
- V14·V15는 격리 테스트 DB에서 검증했다. 운영 DB 접속·유료 호출·무인 Worker 실행·main/integration 병합 없이 진행했으며 설계 worktree의 미스테이지 삭제를 보존했다. 다음은 공통 SHA 인계와 사용자 승인 후 별도 worktree에서 Claude 제품·어댑터 구현이다. 독립 리뷰와 사용자 최종 승인은 후속 단계다.

### V2-04-BLOCKING-FIXES — 독립 리뷰 B01·B02 수정 (2026-11-27 KST, DONE)

- Claude Code(Codex 사용량 제한으로 위임). 기준 `v2/04-integration` `b9669aae508c71fec7fabeefaab7d1adade09fe0`, 브랜치 `v2/04-blocking-fixes`. 상세·재현 명령: [수정 보고서](docs/reports/V2-04_BLOCKING_FIXES_REPORT.md).
- B01: 예약+바인딩 커밋 후 발송 허가 전 중단 시 RECOVERY_REQUIRED 고착. `EffectStages`가 ACTIVE 바인딩 item을 execute로 재제시해 같은 operation·효과 키로 기존 permit이 단일 발송/미발송 종료/불명 유지를 판단한다. `ProductionCostService.recover`는 발송 금지 모드 permit으로 취소·기간 만료를 미발송 영수증으로 닫는다. B02: QC 3차 결과 커밋 후 성공 커밋 전 중단 시 `INTERRUPTED` 실패. `StepPlanner`가 영속 APPLIED 결과가 있는 중단 로컬 step을 시도 증가 없이 Recover하고, 기존 `verifyQc` 해시 재검증 뒤 기존 성공 트랜잭션으로 확정한다.
- 테스트: 수정 전 기준 SHA에서 새 테스트 8건 실패 재현. 수정 후 `--rerun-tasks` 단위 총 331·통과 330·실패 0·SKIP 1(Linux 전용), 격리 MariaDB 11.8.2·FFmpeg 9.1 통합 총 277·통과 276·실패 0·SKIP 1(기존 liveEdge 게이트), bootJar 성공. diff --check·변경 파일 Gitleaks 통과.
- Migration·OpenAPI·공통 계약·scratch 보호 변경 없음. 사용자 DB·유료 호출·게시 없음. 미검증: OS 수준 JVM kill(영속 상태 기반 주입으로 대체, 보고서 §4), Linux 실행.
- 잔여 B01(Codex 재검증 UNRESOLVED): fixture 준비 전에 fixture 없는 recover(may-not-send)로 취소·만료 미발송 예약을 먼저 종료하도록 `EffectStages`만 수정. 수정 전 신규 14건 중 8건 실패, 수정 후 집중·관련 통합 총 82·통과 81·SKIP 1, 단위 총 331·통과 328·SKIP 3(환경·OS 게이트). 보고서 §9.
- Codex 최종 독립 검증 **APPROVE** (32bcff9f3995ed4c18b0145086400e95b71a548d). B01·B02 RESOLVED, 신규 BLOCKING 없음. 사용자가 검증 결과를 수용했고 v2/04-integration에 fast-forward로 통합했다.
- B01·B02 수정과 최종 독립 리뷰 APPROVE를 사용자 최종 인수에서 확인했다.

### V2-04-INTEGRATION — 제품·안전성 결합 (2026-11-27 KST, DONE)

- `v2/04-integration` / `../ai-studio-v2-04-integration`에 Safety `5c303a2aebe87222df6d2b5b8aad182cf70a0716`와 최신 Product `925d736225828c720f11bc95569f84a6a17165f3`를 결합했다. 병합 커밋 `c187b76e68e655a66278b6f2212cce928336c1c6`. Safety IMPLEMENTED, Product DONE.
- 충돌 해결, 제품 설정, 검증 절차, Windows Job 경계 테스트, V2-05·V2-06 요구사항과 전체 기술 결과를 [통합 보고서](docs/reports/V2-04_INTEGRATION_REPORT.md)에 기록했다. 기존 V13·OpenAPI·생성 타입은 공통 SHA와 일치하며 V13 적용은 격리 DB로 제한했다.
- 사용자 최종 인수 및 병합 승인에 따라 `fb0e004ba76becc41e78ca8aa6c34267b1046afa`를 `v2/integration`에 반영했다. 최종 독립 리뷰 APPROVE, B01·B02 RESOLVED, 신규 BLOCKING 없음. Linux의 실제 배포 제품 렌더와 B01·B02의 OS 수준 JVM 강제 종료는 미검증이다.

### V2-04-SAFETY — Scratch 예약 및 정리 결함 (2026-11-27 KST, DONE)

- 사용자 승인 범위는 `v2/04-safety`의 scratch 예약·정리 수명주기다. 기준 Safety `59f22c8ab026029fe2a6c2eb20e2666f6c0a51ec`, Common `d7bec5f9aadcc423d7b2a987ac31d810367b4604`, Product `1c526763d3b14b5f5721bb451e2bc09c6f669a2a`.
- `MediaProcessRunner`, `ProductionExecutor`, `MediaFlow`, `MediaAvailability`, `ProtectedMediaProcessRunner`, `MediaCleanup`에 단계 경계·활성 예약·검증된 scratch 정리를 연결했다. `PlanningExecutionIT`에 해시·삭제 실패·lease 보호·취소 시 증거 보존 회귀를 추가했다. 변경된 수명주기와 집중 검증은 [안전 보고서](docs/reports/V2-04_SAFETY_REPORT.md#scratch-예약-수명주기-수정-2026-11-27-kst)에 기록했다.
- `gradlew.bat :backend:test :backend:integrationTest :backend:bootJar` 단위 298건, 격리 DB 통합 260건 통과. Windows Linux 전용 테스트와 기존 선택 Live Edge 테스트 각 1건 건너뜀. 16 GiB의 `S:/s/v204-verify`에서 제품 소스를 임시 조합한 최종 bootJar로 3개 채널의 영상 5편을 연속 제작했다. 요청 사이 수동 scratch 삭제 없이 5건 모두 11단계 첫 시도에 성공했다.
- Migration 변경 없음. V13은 격리 MariaDB 11.8.2에만 적용했다. 다음 작업은 원격 safety HEAD 기준의 별도 독립 리뷰와 사용자 승인 범위의 제품 결합 검증이다.

### V2-04-PRODUCT — 제품 기술 검증·사용자 인수 완료 (2026-11-27 KST, DONE)

- Claude Code, 공통 SHA `d7bec5f9aadcc423d7b2a987ac31d810367b4604`, 브랜치 `v2/04-product`. 상세·재현: [진행 보고 §0](docs/reports/V2-04_PRODUCT_REPORT.md). 사용자 지시로 이 브랜치 STATE.md에 직접 기록(통합 시 정리).
- 완료(체크포인트 `0920437`): `backend/.../production/media/product/`, 프런트 미디어 미리보기, fixture 생성기. 회사 PC 재개 세션에서 `frontend/e2e/live-media.mjs`(실제 앱 인수 스크립트, npm test 제외)를 추가했다. 제품 코드·공통 계약·migration·OpenAPI 변경 없음.
- 테스트(회사 PC, 격리 MariaDB 3307): `:backend:test` 324/324, `:backend:integrationTest` 259 통과·실패 0·건너뜀 1(기존 환경 게이트 liveEdge), `:backend:bootJar` PASS. frontend lint·typecheck·Vitest 102/102·build PASS. Gitleaks no leaks.
- **실제 앱 E2E PASS**: bootJar + 공통 보호 실행기(Windows Job Object, 16 GiB 전용 VHDX `S:\s`) + Vite + Edge. 로그인 → 발굴 → UI 소재 선택 → 11단계 각 1회 SUCCEEDED → QC 32/32 → 재생·seek 30 s(206)·장면 이미지/낭독·MP4/SRT 다운로드(목록 SHA 일치)·라이트/다크·모바일. MP4(Git 밖 `C:\Users\PC-94\Downloads\AI-Studio-V2-04-Acceptance\output-pc94-e2e\`): neutron-star `16f7d2da0713288b715b6964a0ed3c91c4ea0bd42121698dfbcaaf445590c4c6`, venus-day `fcf8d4d8d1092d12fd6193a65e2e70b9730fc80683cc6abf6a90805e8eb6cb33`.
- Scratch 누적 결함은 Safety 기준 SHA에서 해결했다. 제품 보고서 §0.5의 재현은 이력이다.
- 사용자가 실제 MP4 두 편의 낭독·자막·배경음악·효과음과 자산 권리 근거를 모두 PASS로 확인했다. 정지 이미지 중심 표현은 V2-04 범위로 수용했고, 실제 움직임과 콘텐츠 재미 개선은 V2-05로 이관했다. Product `925d736225828c720f11bc95569f84a6a17165f3`. [Claude 제품 보고서 §0.6](https://github.com/Hjinsu/ai-studio/blob/925d736225828c720f11bc95569f84a6a17165f3/docs/reports/V2-04_PRODUCT_REPORT.md#06-기술-qc와-사용자-확인-2026-11-27-kst)
- 후속(범위 밖): V2-05 IMAGE_TO_VIDEO·TEXT_TO_VIDEO 검토, V2-06 AI 콘텐츠 고지·실제 게시 정책 검증. 실제 게시·유료 API 호출 미승인.
- 통합 SHA의 CI와 최종 독립 리뷰를 통과했고 사용자 최종 병합 승인에 따라 종료했다.

### V2-04-COMMON — 공통 계약 구현 (2026-11-27 KST, DONE)

- 사용자 착수 승인 기준 `715893fa47a955be399492ddc362b169b528dae3`, 설계 승인 `18c9b9484d6bc6637252732adb0063e7808ca960`, Codex `v2/04-common` / `../ai-studio-v2-04-common`. 공통 검증 커밋은 `origin/v2/04-common`에서 확인한다.
- V13 및 격리 스키마 테스트, 캐릭터 없는 PROFILE snapshot, 미디어 port·저장·실행/정산·복구, Windows Job Object, HTTP Range 및 OpenAPI 생성 타입을 추가했다. 주요 경로는 `backend/src/main/java/com/aistudio/production/{api,contract,cost,execution,media,planning}`, 신규 migration 및 권한 템플릿, `docs/api/openapi.yaml`, `frontend/src/api/generated/schema.d.ts`, 대응 테스트다. 미디어 기능은 기본 비활성이다.
- `gradlew.bat :backend:test :backend:integrationTest :backend:bootJar` 및 `AI_STUDIO_REVIEW_EDGE=true`: 단위 296건, 격리 MariaDB 11.8 통합 257건, 실패·건너뜀 0. V13 신규·기존 스키마, 운영 최소권한, 기본 11단계, 캐릭터 없는 옵트인, FAKE 파일 저장 실패 뒤 렌더 준비 불가 상태의 한 번 정산, HTTP 206/416/HEAD/401, 실제 Edge 회귀를 확인했다. Windows Job Object의 생성·출력, timeout 종료, JVM 강제 종료 후 자식 종료를 확인했다.
- 프런트 lint/typecheck/Vitest 97건/build, Edge 모의 E2E 14건, OpenAPI lint/생성 타입 일치 및 `git diff --cached --check`·Gitleaks 통과. OpenAPI의 기존 CSRF 4XX·미사용 PageMeta 경고 2건 유지. V13은 격리 테스트 DB에만 적용했다. 기존 Migration 변경, 사용자 DB 접속, 실제 유료 호출, 게시, 통합 병합 없음.
- 다음 worktree는 동일 공통 SHA의 Codex `v2/04-safety` / `../ai-studio-v2-04-safety`, Claude `v2/04-product` / `../ai-studio-v2-04-product`다. Codex는 Linux 보호 검증 및 안전 회귀를 이어가고, Claude는 [착수 지시서](docs/v2/V2-04_CLAUDE_HANDOFF.md)에 따라 실제 렌더·제품 QC·미리보기를 구현한다. Linux 미디어 실행은 안전 차단 상태다. 권리 확인된 실제 낭독·글꼴·FFmpeg로 서로 다른 두 편을 만드는 제품 인수와 독립 리뷰는 후속이다.
- 최신 제품 결정에 따라 고정 캐릭터 모델링·복수 화자·캐릭터 레퍼런스 생성·일관성 검수·Blender는 [V2-05 BACKLOG](docs/v2/V2-05_IFNOVA_CONTENT.md)에 기록했다.

### V2-03 — 최종 승인 및 종료 (2026-11-27 KST, DONE)

- 사용자가 최종 집중 리뷰 APPROVE를 수용하고 [PR #6](https://github.com/Hjinsu/ai-studio/pull/6) 병합을 승인했다. 승인 SHA `42cbbcfd2762306e3cd6ec7dced8c6b864325cda`의 [CI](https://github.com/Hjinsu/ai-studio/actions/runs/45830743931) 7/7과 병합 가능 상태를 확인했다. Draft 해제 후 `v2/integration`에 `0aa11d0ea2eec7333cb901bc0ac140a8b414d82d`로 병합했고 Git 트리가 승인 SHA와 일치한다.
- 기존 집중 리뷰의 단위 30건과 승인 SHA의 격리 MariaDB 통합 255건(실제 API Edge 포함)을 근거로 종료했다. 이번 종료 단계에서는 리뷰·통합 테스트를 반복하지 않았다. Migration 파일은 승인 트리와 동일하고 추가 DB 적용은 없다.
- 비차단 후속: V2-05에서 실제 AI의 사실 주장·의미상 중복 검증. OpenAPI 문서 정비에서 CSRF GET의 4XX 응답 미정의와 미사용 `PageMeta` 경고를 검토한다.
- `origin/docs/v2-provider-discovery`의 문서 변경 `9c07d0e`를 별도 병합 커밋 `eb35c36236753abccef118230baa02b1c8438756`으로 반영했다. 공급자·소재 발굴 설계는 PROPOSED다. 다음 작업은 별도 승인 범위의 V2-04 설계·착수 확인이다.

### V2-03 — F05 화면비 수치 예외 제거 (2026-11-26 KST, HOLD)

- `v2/review-v2-03` 기준 `e0083695192c1a01253e1e1d138ba4ed0bc6864c`. `ScenesReview`, `PlanningExecutionService`, `FakePlanningProvider`, SCENES fixture, 관련 백엔드·프론트 테스트와 화면 레이블을 갱신했다. 설계 승인은 `DECISIONS.md`와 V2-03 구현 계획, 검증과 인수인계는 `TASKS.md`, `docs/NEXT_SESSION.md` 및 결합 보고서에 기록했다.
- 새 SCENES 입력만 버전을 올렸다. 구버전 영수증은 저장 증거로 재생하며, 미적용 상태에서 재검수할 때 대본 근거가 없는 수치는 비용을 정산한 뒤 차단한다.
- 단위 293건, 격리 MariaDB 11.8.2 통합 255건(실제 API Edge 포함), bootJar, 프론트 lint·typecheck·build, Vitest 97건, Mock Edge 14건, OpenAPI 검사 및 생성 타입 일치, Gitleaks, diff 검사 통과. 두 소재별 전체 11단계 완료, 버전 1 영수증 두 경로 및 F01~F04·F06을 검증했다. V12는 격리 DB에만 적용했고 기존 Migration 파일은 기준과 동일하다.
- 다음 작업은 [Draft PR #6 최신 HEAD의 CI](https://github.com/Hjinsu/ai-studio/pull/6/checks)와 SHA를 확인한 별도 읽기 전용 독립 리뷰다. 사용자 승인까지 HOLD를 유지한다. [결합 검증](docs/reports/V2-03_INTEGRATION_REPORT.md#f05-화면비-수치-예외-제거-2026-11-26-kst)

### V2-03 — F05 최종 수정 검증 (2026-11-26 KST, HOLD)

- 기준 `eabf980780d06474767f6195895c3b0df84a926b`에 Claude `1d31f5046bce52cc70a6fb4236b7b05abc079b5c`를 별도 `ai-studio-v2-review-03` worktree의 `v2/review-v2-03`에서 fast-forward했다. 변경 제품 파일은 `ScenesReview.java`, `ScenesReviewTest.java`다. 인수 문서는 `STATE.md`, `TASKS.md`, `docs/NEXT_SESSION.md`, `docs/reports/V2-03_INTEGRATION_REPORT.md`다.
- 이전 HOLD 사례 여섯 개는 수치 검수에서 차단됐다. 콜론·괄호·긴 대시·쉼표가 사실 비율을 화면비 지시처럼 분리하는 신규 반례 네 개가 재현됐다. 다음 작업은 Claude 담당 F05 경계 보완과 회귀 추가, 결합 및 최신 HEAD의 CI 확인, 별도 독립 재검토다.
- 백엔드 단위 293건(ScenesReviewTest 22건), 격리 MariaDB 11.8.2 통합 253건(실제 API Edge 1건 포함)과 bootJar 통과. V12는 격리 DB에만 적용했고 임시 서버의 정상 종료를 확인했다. Vitest 97건, Mock Edge 14건, 프론트 lint·typecheck·build, OpenAPI lint(기존 경고 2건)와 생성 타입 검사, 게시 이력 Gitleaks, diff 검사 통과. Migration 파일은 기준과 동일하다. [결합 보고서](docs/reports/V2-03_INTEGRATION_REPORT.md#f05-최종-수정-결합-및-검증-2026-11-26-kst) · [Draft PR #6 검사](https://github.com/Hjinsu/ai-studio/pull/6/checks)

### V2-03 — 독립 리뷰 HOLD 수정 (2026-11-26 KST)

- 독립 리뷰 기준 `54ffea3c09246b61a057c427e6210591af20cccb`, 수정 브랜치 `v2/review-v2-03`, [Draft PR #6](https://github.com/Hjinsu/ai-studio/pull/6). 사용자가 HOLD를 수용했다. 별도 독립 리뷰 APPROVE와 사용자 승인 전까지 병합·DONE을 보류한다.
- F01은 UTF-8 저장 크기·지적 수·필드 길이를 제한하고 차단 지적을 우선 보존한다. F02는 공급자 응답 반환 후 형식 검사를 결과 불명과 분리한다. F03은 SCRIPT 비교 목록을 한 번 읽어 예약과 재생에 사용한다. F04는 요청 생성과 claim에 같은 공급자 준비 조건을 적용한다.
- 변경 경로는 planning 서비스·검수 기록·준비 상태, 비용 서비스, 요청 API·실행기 설정, 격리 DB와 실행기 테스트, 실제 API Edge 스크립트다. Codex 커밋은 `ec10c07`이다.
- Claude F05 `5f8dfe3`와 F06 `a6fa744`를 `e139cef`에서 결합했다. F05 후속 `8fd969a`를 `9b952e6`에서 인수했고, `782b6d5`에서 `vertical 9:16 ratio of the tower` 등 사실 비율과 프레이밍 표현이 붙은 경우도 검수 대상으로 유지했다.
- `e139cef`에서 `AI_STUDIO_REVIEW_EDGE=true`와 `gradlew.bat --no-build-cache :backend:test :backend:bootJar :backend:integrationTest --rerun-tasks`로 단위 287건, 격리 MariaDB 11.8.2 통합 253건(실제 API Edge 1건 포함), 실패·오류·건너뜀 0건, bootJar 성공. 정산 영수증 새 lease 적용, SCENES 형식 오류·로컬 소켓 타임아웃 분리, 대본 21개 이상에서 최초 20개 고정·재생, V11 기존 데이터 보존, 제한 운영 계정 11단계, 소유자 200·다른 인증 사용자 404·미인증 401, LONGFORM 및 길이 범위를 변경한 SHORTS를 확인했다.
- 최종 코드 `782b6d5` 재실행에서 단위 292건, 격리 통합 253건(실제 API Edge 포함), Vitest 97건, Mock Edge 14건이 통과했다. 다음 작업은 [Draft PR #6 최신 HEAD의 CI](https://github.com/Hjinsu/ai-studio/pull/6/checks)를 확인한 별도 독립 리뷰다. F05의 괄호 화면비 표현은 검수 대상이 될 수 있고 비영어 화면비 표현은 지원 범위 밖이다. 일반 자연어 의미 검증은 V2-05에서 다룬다. [최종 결합 검증](docs/reports/V2-03_INTEGRATION_REPORT.md#hold-수정-결합)
- V12 적용은 격리 테스트 DB로 제한했다. 기존 migration, OpenAPI 및 생성 타입에는 변경이 없다.

### V2-03 — 제품·안전성 결합 검증 후보 (2026-11-26 KST)

- `v2/review-v2-03`, 통합 기준 `c4832b7`, 공통 `610b9f8`, 제품 `5694941`, 안전성 `4299c69`. 두 브랜치의 이력을 병합 `c1fdff1`로 보존했다. [변경 파일과 검증 결과](docs/reports/V2-03_INTEGRATION_REPORT.md)
- 실제 저장·비용 포트로 AUTO/MANUAL 11단계, 장애·비용·품질 차단을 확인했다. 백엔드 단위 279건, 격리 통합 241건, 선택 실행 실제 API Edge 1건, Vitest 97건, Mock API Edge 14건 통과. V12는 격리 DB에만 적용했다. V1~V12 파일·OpenAPI·생성 타입은 공통 기준과 동일하다.
- 다음 작업은 최신 Draft PR HEAD와 CI를 확인한 뒤 별도 세션 독립 리뷰다. 사용자 최종 승인 후 종료와 병합을 검토한다.

### V2-02 — 최종 승인 및 종료 (2026-11-26 KST, DONE)

- ChatGPT 설계·구현 검토와 별도 Codex 독립 재검토 APPROVE, P0/P1 없음, 사용자 최종 종료·병합 승인. 검증 SHA `9acab98483539402ee61e9695a3d3ccf10b66f00`의 [CI 45758360558](https://github.com/Hjinsu/ai-studio/actions/runs/45758360558) 7/7 통과.
- [PR #5](https://github.com/Hjinsu/ai-studio/pull/5)를 Ready로 전환하고 `v2/integration`에 merge commit `8ca054dc489d55e763a0f91790366df282550b27`으로 병합했다. 병합 Git 트리 전체가 승인 SHA와 일치한다.
- HOLD 해소: 최초 수동 확인 뒤 별도 트랜잭션에서 추가된 검수 근거로 선택을 무효화했다. 링크 없이 SELECT 재대기 및 lease 반납, 최초·최신 평가 보존, 오래된 토큰 거부, 명시적 재확인 후 단일 링크, 발굴 재호출·추가 비용 없음이 검증됐다. 기존 동시 SELECT 락 경합 회귀도 통과했다.
- 별도 독립 실행 `gradlew.bat :backend:integrationTest --tests '*DiscoveryExecutionIT' --rerun-tasks`는 격리 MariaDB 11.8.2에서 17건 통과, 실패·오류·건너뜀 0건. 구현 세션의 전체 테스트 결과와 격리 DB migration 이력은 아래 기록을 참조한다. 종료 작업은 문서 변경으로 제품 테스트를 재실행하지 않았다.
- P2 규칙 기반 사실 주장 탐지·의미상 중복 판정 한계, P3 FAKE 완료 문구는 [로드맵](docs/v2/03_ROADMAP.md)의 비차단 후속 항목이다. 다음 작업은 별도 사용자 착수 승인 후 V2-03 설계를 최신 `origin/v2/integration`과 대조하는 것이다.

### V2-02-HOLD-FIX — 수동 검수 재확인 경합 검증 (2026-11-26, 구현 인수인계)

- 기준 `735fb60576fc531e4b4f77fbf210d56abe9e9088`, 대상 Draft PR #5의 `v2/review-v2-02`. 별도 detached worktree에서 회귀 테스트와 로드맵을 변경했으며 제품 코드·API·기존 migration은 변경하지 않았다.
- `DiscoveryExecutionIT.manualReviewMustBeConfirmedAgainWhenAnotherContentAddsANewUncertainComparison`: 실제 평가기·저장·비용·선정 포트와 격리 MariaDB, 스크립트 FAKE 공급자를 사용한다. 최초 검수 근거 확인 후 다른 콘텐츠와 revision을 별도 서비스 트랜잭션으로 커밋하고 SELECT를 실행하여 새 검수 사유·선택 무효화·재대기·재확인·최종 연결 및 발굴 비용 보존을 확인한다. 실행 순서를 고정한 트랜잭션 경계 검증이며 두 트랜잭션이 동시에 잠금을 경합하는 테스트는 아니다.
- 신규 테스트는 기존 제품 코드에서 통과했다. `gradlew.bat :backend:test :backend:integrationTest :backend:bootJar --rerun-tasks`는 단위 210건·통합 223건(실패·건너뜀 0) 통과했다. 격리 MariaDB 11.8.2, 127.0.0.1:3397, binlog ON을 사용했으며 기존 수동 선정·동시성 및 V2-01 비용 회귀가 포함된다. 프론트 lint·typecheck·build 및 Vitest 89건 통과. 최신 PR HEAD CI는 푸시 후 확인한다. 기존 FAKE UI 문구 및 사실 주장·의미 중복의 규칙 기반 판단 한계는 `docs/v2/03_ROADMAP.md`에 후속 항목으로 기록했다.
- DB: 사용자 DB 미접속. 격리 MariaDB에 V1~V11 적용, 기존 migration 수정 없음. 실제 공급자·게시 미사용. 다음 작업은 새 PR HEAD의 CI 확인과 별도 독립 리뷰 세션의 재검토다. 최종 종료 및 병합은 별도 승인 대상이다.

### T03-B-CLOSE — 종료 및 통합 승인

- ChatGPT 최종 APPROVE 및 사용자 종료·병합 승인. 제품 수정 `b5ffc73`의 RV-B-01~06과 계약 통합 `8cfe8a0`의 OpenAPI A1~A8을 수용했다. 로컬 단위 151건, 격리 MariaDB 통합 153건, 프론트엔드 73건 및 계약 통합 CI 7/7 성공을 확인했다. [검증 CI 45637703367](https://github.com/Hjinsu/ai-studio/actions/runs/45637703367)
- 종료 문서 HEAD는 [Draft PR #3 검사](https://github.com/Hjinsu/ai-studio/pull/3/checks)에서 독립 검증한다. 해당 HEAD의 CI 전체 성공과 병합이 모두 성립하면 통합 브랜치의 T03-B 상태는 DONE이다. 검증 또는 병합 실패 시 IMPLEMENTED가 유효하다. [PR #3 병합 및 SHA 기록](https://github.com/Hjinsu/ai-studio/pull/3)
- V6 일회성 예외와 LF SHA-256, 운영 binlog 트리거 배포 게이트, D 완료 후 budgetSummary required 전환 및 C/D 장애·비용 복구 검증을 종료 후에도 추적한다. [통합 보고서](docs/reports/T03_B_INTEGRATION_REPORT.md)
- C~F는 BLOCKED. T03-C의 착수 기준은 PR #3 병합으로 생성된 t03/integration SHA이며, 별도 사용자의 착수 승인 후 배정한다. [작업 범위 및 C-G01~10](docs/plans/t03-final/T03_IMPLEMENTATION_HANDOFF.md#t03-c-착수-배정-준비)

### T03-B-INT — 제품 계약 통합

- 독립 리뷰와 표적 재리뷰를 보존했다. 제품 기준 `b5ffc73`에서 RV-B-01~06 수정 검증을 완료했다(CONDITIONAL_APPROVE).
- Topic·Content·Revision 제품 OpenAPI 10개 작업 및 타입 생성, 제품 계약 검증과 C-G01~10 인수 조건은 [통합 보고서](docs/reports/T03_B_INTEGRATION_REPORT.md)에 기록한다.
- B는 IMPLEMENTED 상태로 사용자 종료·병합 승인을 기다린다. C~F는 별도 착수 승인 전 BLOCKED다.

### T03-A6 — 최종 구현 명세 작성 (2026-11-25)

- 기준 main 47ef697. FD-01~16 승인 사항을 ADR-067~076과 [최종 명세](docs/plans/t03-final/README.md)에 반영했다. SQL·OpenAPI는 검토 초안이다.
- 변경 범위는 최종 패키지, DECISIONS.md, TASKS.md, STATE.md 및 문서 인덱스다. 실제 migration과 OpenAPI 계약, 사용자 DB 적용은 수행하지 않았다.
- Git 상태·diff, 문서·JSON 구문/참조 정적 확인. 구현·DDL 적용·통합/성능 테스트·CI는 미실행.
- 최종 승인 기록(2026-11-25). ChatGPT APPROVE 및 사용자 명세 승인. T03-B만 조건부 착수 가능, C~F는 BLOCKED. Claude Code의 다음 작업은 별도 worktree의 t03/b-domain에서 V6과 도메인 계층을 구현·검증하는 것이다. [배정 및 FV-01~06](docs/plans/t03-final/T03_IMPLEMENTATION_HANDOFF.md).

### T02-FINAL-CLOSE — 종료 승인 및 main 반영 (2026-11-25, DONE)
- RVX-02-CB 독립 검토 PASS, 종료 권고 APPROVE, 새 종료 차단 결함 없음. 최종 검토 원문과 사용자 검증 14/14·최종 재확인 6/6을 보존했다.
- 제품 `55ea852`, 종료 전 기준 HEAD `49334bc`의 CI [45578405327](https://github.com/Hjinsu/ai-studio/actions/runs/45578405327) 7/7. [PR 병합 및 최신 검사 기록](https://github.com/Hjinsu/ai-studio/pull/1/checks).
- 백엔드 단위 133건·격리 MariaDB 통합 97건은 기존 T02 기록, 프론트엔드 Vitest 73건·Edge Mock API E2E 10건은 최종 보강 기록을 근거로 한다. 실제 백엔드 연결 브라우저 E2E 미실행. 종료 작업에서 제품·API·DB·migration 변경 없음.
- CR-01·CR-02, P-T02-03·P-T02-05, UI-F06·F08·F09·F10 보류 및 T03 선행 제약 유지. 지출 차단을 유지하며 실제 비용 발생과 유료 API 활성화 전에 영속 정산 멱등성과 결과 복구가 필요하다. T03은 별도 설계 승인 전 미착수.

### T02-FINAL-PATCH — RVX-02-CB 최종 보강 (2026-11-25, IMPLEMENTED)
- Draft PR #1 제품 커밋 `55ea852`. 보호 mutation의 캐시 조회와 토스트를 요청 세대에 결합하고 후속 UI 처리 전에 세대를 재확인했다. [최종 리뷰 원문](docs/reviews/T02_FINAL_REVIEW.md), [보강 및 검증 기록](docs/reports/T02_FINAL_PATCH_REPORT.md).
- 기존 Vitest 70건에 표적 회귀 3건을 추가했다. 기존 Edge Mock API E2E 10건을 유지했다. API·백엔드·DB·migration 변경 없음. 개발 DB 미사용.
- 사용자 보고 화면 검증 14/14 및 최종 변경 화면 재확인 6/6을 유지한다. 다음 단계는 변경된 콜백 경계의 별도 세션 확인 및 최종 종료 승인이다.

### T02-UI-FIX-EXT — 세션 경계 및 정산 안전성 — Codex (2026-11-25, IMPLEMENTED)
- Draft PR #1의 통합 브랜치에서 `7256fe1`을 기준으로 제품 커밋 `53b305b`에 RVX-01~03을 반영했다. [표적 교차 리뷰](docs/reviews/T02_CODEX_UI_FIX_REVIEW.md)와 기존 검토 참조를 보존했다.
- 프론트엔드 인증 세대·정산 확인 흐름 및 해당 회귀 테스트를 변경했다. Vitest 70건과 Edge Mock API E2E 10건, lint·typecheck·build, OpenAPI lint 및 생성 타입 비교, gitleaks 결과는 [후속 수정 보고서](docs/reports/T02_UI_EXT_FIX_REPORT.md)에 기록했다.
- DB 및 마이그레이션 적용 상태 변경 없음. 개발 DB 3306, 실제 백엔드 브라우저 E2E, 유료 API 미사용.
- 다음 단계는 최신 Draft PR HEAD 기준 독립 교차 검토와 사용자 재확인·종료 승인이다. P-T02-05의 근본 해결은 실제 비용 발생 및 유료 API 활성화의 선행 조건이다. main 병합·DONE 전환·T03 착수는 별도 승인 대상이다.

### T02-UI-FIX — Codex UI 리뷰 결함·사용자 확인 항목 수정 — Claude Code (2026-11-25, IMPLEMENTED, DONE 아님)
요구사항: 사용자 지시(UI-RV-01~06 전체 수정, UI-F01·F02·F03·F04·F05·F07·F11·F12·F13, 안전 검토 A01·A02·A03). 리뷰 [T02_CODEX_FRONTEND_REVIEW](docs/reviews/T02_CODEX_FRONTEND_REVIEW.md), 결과 [T02_UI_FIX_REPORT](docs/reports/T02_UI_FIX_REPORT.md), ADR-066, 제안 P-T02-05.
- 브랜치 `wip/t02-implementation-checkpoint-2026-11-25`(Draft PR #1). 수정 전 HEAD `6f4589f`. 커밋 `646179a` "fix(T02-UI): resolve Codex UI review UI-RV-01..06 and approved UI-F items" → PR #1 푸시. GitHub Actions run [45567226915](https://github.com/Hjinsu/ai-studio/actions/runs/45567226915) **7/7 job success**(Backend Linux unit+integration, Backend Windows, Frontend ubuntu·windows, Frontend E2E Edge, gitleaks, OpenAPI·생성 타입). 이후 커밋은 기록용 문서만.
- 변경: `frontend/` 화면·공통 컴포넌트·테스트, 문서. **API·OpenAPI·생성 타입·백엔드·DB·Flyway 변경 없음**, 새 의존성 없음.
- 실제 결과: frontend lint·typecheck·build 통과, vitest **60/60**(기존 39 유지), Playwright E2E **10/10**(Edge, **Mock API** — 실제 백엔드 연동 아님, 3회 연속 통과), OpenAPI lint 유효(기존 경고 2)·생성 타입 일치, 백엔드 단위 **133/133**·통합 **97/97**(격리 임시 MariaDB 11.8.2 `127.0.0.1:3307`, 종료함)·bootJar 성공. 수정 전 코드(`6f4589f`)에 새 테스트를 적용하면 vitest 16건·E2E 3건 실패(재현 확인, 임시 worktree는 제거).
- 이전 CI 재실행: `6f4589f` run 45558365457 — 1차 Maven Central HTTP 429로 Backend Linux 실패, 2차 시도 7/7 성공.
- 사용자 검증(사용자 보고): 통합 UI 주요 화면 확인, 관리자·IFNOVA·예산 정책 6개·테스트 환율·지출 차단 보존, 정합성 검사 정상, 예약·원장 비어 있음 정상, 서버 상태 정상, 실제 유료 예약·정산 미실행.
- 미해결: A01 새로고침 후 수동 재입력 중복 가능성(P-T02-05, 실제 비용 발생 전 해결 또는 명시적 수용), UI-F06·F08·F09·F10 보류, 실제 백엔드 대상 브라우저 E2E 미실행, CR-01·CR-02(ADR-065).
- DB: 사용자 개발 DB(3306) 미사용·미변경, 새 migration 없음.
- 다음 작업: Codex 표적 교차 리뷰(TASKS `T02-UI-FIX-RV`) → 사용자 재확인 → 최종 종료 승인. main 병합·T02 DONE·T03 착수 금지(별도 승인).

### T02-INT — PR #1에 PR #2 통합 및 최종 검증 — Claude Code (2026-11-25, IMPLEMENTED, DONE 아님)
요구사항: 사용자 T02 조건부 통합 승인(ADR-063·064·065, P-T02-02 승인, P-T02-03 보류, P-T02-04 조건부 수용). 상세: [T02_REPORT §11](docs/reports/T02_REPORT.md).
- 브랜치 `wip/t02-implementation-checkpoint-2026-11-25`(Draft PR #1, base main). 통합 전 HEAD `862a300`, PR #2 승인 HEAD `6a32c64`(이후 새 커밋 없음 확인).
- 커밋: 협업 문서 `67d50b9` → 병합 `07f8963`(`--no-ff`, 충돌 없음) → UI 통합 보완 `8319672` → 문서(이 기록).
- 검증(통합 HEAD): 백엔드 단위 133/133, 통합 97/97(격리 MariaDB 3307), bootJar, 생성 타입 재생성 diff 없음·check 일치, 프론트 lint·typecheck·vitest 39/39·build, Playwright E2E 8/8(**Mock API**, 실제 백엔드 연동 아님).
- **CI**: 통합 HEAD `ab68286` → run **45557933535 전 7개 job 성공**(Backend Linux unit+Testcontainers integration+bootJar+image, Backend Windows, Frontend ubuntu/windows, Frontend E2E Edge, OpenAPI contract, gitleaks). 이후 커밋은 이 기록만 갱신하는 문서 커밋.
- PR #2: PR #1 브랜치를 대상으로 하므로 통합 푸시 후 GitHub가 **MERGED로 자동 표시**(2026-11-25T06:04:28Z). main 병합 아님, 브랜치·worktree 삭제 없음.
- 미완료: Codex UI 독립 리뷰(TASKS `T02-UI-RV`, 기준 `8319672`), 사용자 실제 화면 검증([T02_USER_VERIFICATION](docs/guides/T02_USER_VERIFICATION.md)), 최종 승인. T03 선행 제약은 [T03_PLAN](docs/plans/T03_PLAN.md)(착수 금지).
- DB: 사용자 개발 DB(3306) 미사용·미변경. 새 migration 없음(V1~V5 그대로). 임시 인스턴스만 사용 후 종료.
- 다음 작업: Codex UI 리뷰 결과 반영 여부 결정 → 사용자 실제 화면 검증 → 최종 승인 → (별도 지시) main 병합·PR #2·worktree 정리.

### T02-UI · T02 교차 리뷰 — Claude Code (2026-11-25, IMPLEMENTED, DONE 아님)
작업 ID: T02-UI(통합 UI 개선·디자인 시스템), T02-RV-X 교차 리뷰(Codex 백엔드 `fa32535..6a32c64`). 브랜치 `wip/t02-implementation-checkpoint-2026-11-25`(worktree `C:/Users/PC-94/Desktop/ai-studio`, Draft PR #1). Codex는 별도 worktree `../ai-studio-t02-fix`, 브랜치 `fix/t02-backend`(Draft PR #2, HEAD `6a32c64`) — 읽기 전용으로만 참조, 수정하지 않음.

**완료**
- UI: 커밋 `5d53065` — 디자인 토큰(라이트/다크), 공통 컴포넌트(`frontend/src/ui`, `frontend/src/layout`, `frontend/src/lib`), T02 전 화면 개편, 화면별 코드 분할, Playwright E2E(`frontend/e2e`, 설치된 Edge), CI job `frontend-e2e`. 문서 `docs/design/UI_DESIGN_SYSTEM.md`, ADR-063, API 보완 후보 P-T02-03. API 계약·생성 타입·백엔드 변경 없음.
- 교차 리뷰: `docs/reviews/T02_CLAUDE_BACKEND_REVIEW.md` — RV-01~09 해결, 신규 확인 결함 없음, 잠재 위험 CR-01·CR-02(P-T02-04), T03 제약, P-T02-02 범위 적절.

**실제 테스트 결과**
| 대상 | 결과 |
|---|---|
| UI(`5d53065`) lint·typecheck·vitest·build·E2E·생성 타입 check | 통과, vitest 36/36, E2E 8/8 |
| PR #1 CI run 45554314696 | 7/7 success(Backend Linux/Windows, Frontend ×2, Frontend E2E, OpenAPI, gitleaks) |
| 검토 worktree `../ai-studio-review-6a32c64`(detached `6a32c64`) + 임시 MariaDB 3307: `:backend:test :backend:integrationTest :backend:bootJar --no-build-cache --rerun-tasks` | 단위 133/133, 통합 97/97, bootJar 성공 |
| 같은 worktree에 UI(`5d53065` frontend) + Codex 생성 타입 결합 | lint·typecheck 통과, vitest 36/36, build, E2E 8/8, 생성 타입 일치 |
| `git merge-tree` UI ↔ `6a32c64` | 충돌 없음, 공통 수정 파일 0개 |

**미검증**: 개선된 UI의 사용자 실제 화면 재검증, 실제 백엔드 대상 브라우저 E2E, 통합 HEAD CI(통합 전), 로그인 부하·구버전 데이터 업그레이드 경합(CR-01·02).

**DB**: 3306 작업 DB 미사용·미변경. 임시 인스턴스(3307, scratch)만 사용 후 종료.

**공통 파일 주의**: 작업 트리의 `AGENTS.md`·`CLAUDE.md` 협업 규칙 수정, `TASKS.md`, `docs/guides/CODEX_COLLABORATION.md`, `docs/guides/LOCAL_RUN_GUIDE.md`, `docs/reviews/T02_CODEX_REVIEW.md`는 사용자/Codex가 추가한 미커밋 파일이다. Claude 커밋에 포함하지 않았다(AGENTS.md·CLAUDE.md에는 UI 디자인 시스템 규칙 줄만 별도 반영, TASKS.md는 작업 트리에서 갱신만). `T02_CODEX_REVIEW.md`는 `6a32c64`와 Codex worktree에 없다.

**다음 작업(사용자 승인 필요)**: (1) 통합 승인 → UI 브랜치에 `fix/t02-backend` 병합, `CHECK_CODE`에 `RESERVATION_BUCKET_LINK_MISMATCH`("예산 예약 연결 불일치") 추가, 통합 HEAD 전체 검증·CI (2) 사용자 UI 재검증 (3) P-T02-02·P-T02-04·ADR-063 결정 → 최종 승인 후 T02 DONE. T03 시작 금지.

### T02 — 관리자 CLI 결함 수정 (2026-11-25, IMPLEMENTED 유지, DONE 아님)
요구사항: 사용자 검증 결함(`java -jar ... admin create --login admin` → BeanCreationException), ADR-031. 상세: [T02_REPORT §8](docs/reports/T02_REPORT.md).
- **원인**: (1) `AdminCommandRunner` 생성자 2개에 `@Autowired` 없음 → Spring이 기본 생성자 탐색 실패. (2) Spring `ApplicationArguments`는 `--login admin`(공백)을 옵션 값으로 인식하지 않아 문서대로의 명령이 항상 "사용법" 거부.
- **변경 파일**: `backend/src/main/java/com/aistudio/security/AdminCommandRunner.java`(`@Autowired` 생성자 + `ObjectProvider<PasswordPrompt>`, 엄격 인자 해석 `parse`), `backend/src/main/java/com/aistudio/AiStudioApplication.java`(`adminCli()` 비웹 빌더 분리), `backend/build.gradle.kts`(integrationTest → bootJar 의존, jar 경로 전달), 테스트 `security/AdminCliIT.java`·`security/AdminCliJarIT.java`(신규), `AdminCommandRunnerTest.java`(+2).
- **실제 결과**: 단위 127/127, 통합 71/71(임시 MariaDB 3307). 실제 bootJar + local profile CLI 실행: create/reset-password/`--login=` → 컨텍스트 정상·웹 서버 없음·콘솔 없음 거부(종료 2), 인자 누락 → 사용법(종료 2). 변이 2종(`@Autowired` 제거, 이전 인자 해석) 모두 검출.
- **미검증**: 대화형 콘솔 숨김 입력 성공 경로의 실제 터미널 실행(이 환경에 TTY 없음) → 사용자 터미널에서 `java -jar backend/build/libs/backend-0.1.0-SNAPSHOT.jar admin create --login <id>` 재확인 필요. 3306 작업 DB 미사용·미변경.
- **CI**: 수정 커밋 `6d5cccd` → run 45530093712 전 job 통과(Backend Linux에서 bootJar → integrationTest 순서 확인, AdminCliJarIT 포함). Draft PR #1 유지, 병합 없음.
- **다음 작업**: 사용자 터미널 재확인 → 설계 담당 최종 검토 → T02 DONE 여부. T03 착수 금지.

### T02 — 2차 재개 세션: 설계 승인 반영·검증 완료 (2026-11-25, IMPLEMENTED, DONE 아님)
요구사항: P-T02-01 승인(→ADR-062), T02 미완료 항목(T02_PLAN §2 단계 7~10), 예산 필수 검증 14항목, ADR-035 관리자 UI. T03 미착수. 브랜치 `wip/t02-implementation-checkpoint-2026-11-25`(커밋·푸시 승인, main 병합 금지).

**커밋**: `77b4680`(OpenAPI 평탄화·계약 검증기 테스트·예산 IT), `b64fa3e`(예산 동시성·시간·롤백 IT, 운영 권한 IT), `6677f38`(관리자 UI·생성 타입 도구·CI job), `beb7e8f`(보고서·가이드), `e0ae07e`·`93bbde3`(gitleaks 오탐 예외), CI 결과 기록 커밋(`git log`로 확인).

**구현·변경**
- OpenAPI: allOf 10곳 평탄화(ADR-062, JSON 구조 불변). `unevaluatedProperties` 방식은 검증기의 중첩 스키마 미정의 필드 누락을 실측해 기각. 이전 테스트 헬퍼의 명세 변형(`strictAllOf`) 제거.
- 테스트(백엔드): `OpenApiContractTest`(단위 4), `budget/BudgetConcurrencyIT`(11), `budget/BudgetTimeIT`(5, MutableClock), `security/ProductionGrantsIT`(2), 이전 세션 추가분 `BudgetFailClosedIT`(1)·`BudgetLedgerIT`(6). Gradle 테스트 입력에 `docs/api/openapi.yaml`, `infra/mariadb/prod-app-grants.sql` 선언.
- 프론트: `frontend/tools/openapi-typescript`(격리 도구, 자체 lockfile), `src/api/generated/schema.d.ts`(생성물), `src/api/{http,admin}.ts`, `src/ui/*`, `src/pages/*`(T02 화면 전체), `routes.tsx`, `Layout.tsx`, `queryClient.ts`, 테스트 3파일. react-router 8.5.3, @testing-library/user-event 14.6.13 고정.
- CI: `openapi-contract` job(Redocly lint + 생성 타입 diff).
- 문서: DECISIONS(ADR-062, P-T02-01 승인), docs/reports/T02_REPORT.md, docs/guides/LOCAL_TEST_GUIDE.md(임시 DB 실행·종료 절차), docs/16_SOURCES.md, docs/00_INDEX.md, .gitignore(`backend/bin/`).

**실제 테스트 결과**
| 명령 | 결과 |
|---|---|
| `./gradlew.bat :backend:test :backend:integrationTest --rerun-tasks` (임시 MariaDB 11.8.2 :3307) | 단위 125/125, 통합 69/69, 실패·skip 0 |
| frontend `npm run lint`·`typecheck`·`test`·`build` | 성공, vitest 26/26 |
| tools/openapi-typescript `npm ci`·`lint:openapi`·`check` | Redocly 유효(경고 2, 의도), 생성 타입 일치 |
| 백엔드(임시 인스턴스의 `ai_studio`)+Vite 프록시 API 스모크 | 전 단계 기대대로(T02_REPORT §5) |
| 변이 검사 4종 | 모두 검출, 원복 확인 |
| 비밀정보 | gitleaks 로컬 미설치(다운로드는 권한 정책으로 미실행) → 수동 패턴 검사(누수 없음), CI gitleaks job에 위임. 커밋 대상에 `.env`·node_modules·dist·빌드 산출물 없음 |

**미검증**: GitHub Actions(아래), Docker/Testcontainers 경로, 실제 브라우저 조작, 운영 DB(prod profile, binlog ON 트리거).

**CI**: Draft PR [#1](https://github.com/Hjinsu/ai-studio/pull/1)(main 대상, 사용자 승인, **병합 금지**, 워크플로 트리거 미변경)로 실행. run 45525957400·45526405063은 gitleaks 오탐으로 실패(상세 T02_REPORT §7) → `.gitleaksignore` fingerprint 예외(커밋 e0ae07e, 93bbde3, DECISIONS P-T02-02 승인 대기) → **run 45526843601(93bbde3) 전 job 통과**(Backend Linux unit+Testcontainers integration+image, Windows, Frontend ×2, OpenAPI contract, gitleaks). CI 통합 테스트 개수는 로그에 출력되지 않아 미확인.

**DB 상태**: 3306 작업 DB `ai_studio`는 변경하지 않음(여전히 migration 미적용). 임시 인스턴스(3307, 세션 scratchpad)는 테스트 종료 후 정상 종료. 절차: [docs/guides/LOCAL_TEST_GUIDE.md](docs/guides/LOCAL_TEST_GUIDE.md).

**주의(이 PC)**: vitest는 대문자 드라이브 경로(`C:\...`)에서 실행해야 한다(소문자 `c:\` 작업 경로에서는 모듈 이중 로드로 전 파일 실패). IDE의 Java 오류 표시는 `backend/bin` 오래된 classpath 기준이라 무시(Gradle 빌드 기준).

**다음 작업**: (1) 설계 담당 최종 검토(T02_REPORT, ADR-062, P-T02-02) → 승인 시 T02 DONE·PR 병합 여부 결정 (2) T03은 승인 전 시작 금지.

### T02 — 1차 재개 세션 (2026-11-25, 다른 PC, 당시 IN_PROGRESS)
요구사항: T02_PLAN §2 단계 6 검증·§4 테스트, ADR-026~061, T02_BUDGET_LEDGER §2~§6. T03 미착수. 커밋 없음(사용자 지시 대기). 브랜치 `wip/t02-implementation-checkpoint-2026-11-25`(origin에서 checkout, 4b29e7b 기준).

**환경 (이 PC)**: Windows 11, Gradle JDK 17.0.8 + toolchain JDK 21.0.13, Node 24.21.0, MariaDB 11.8.2 서비스(3306), Docker 없음. 루트 `.env` 존재(필수 변수 3개 설정). 로컬 `ai_studio` DB: 비어 있음(`flyway_schema_history` 없음, collation `utf8mb4_unicode_ci`, 계정 `ai_studio`@localhost ALL on ai_studio). **V1~V5 미적용 — 의도적**: P-T02-01 결정 전 migration을 로컬 DB에 적용하지 않음(적용 후 수정 금지 규칙). 적용은 `./gradlew.bat :backend:bootRun`(local profile) 시 자동.

**통합 테스트 실행 방법 (Docker 없는 PC)**: 작업 DB 서버가 아닌 **임시 MariaDB 인스턴스**를 띄우고 `AI_STUDIO_IT_DB_*`로 지정한다(TestDatabases가 `ai_studio_test_*` DB 생성).
```
"C:/Program Files/MariaDB 11.8/bin/mariadb-install-db.exe" --datadir=<임시폴더>/itdb --port=3307 --password=<임시>
"C:/Program Files/MariaDB 11.8/bin/mariadbd.exe" --defaults-file=<임시폴더>/itdb/my.ini --bind-address=127.0.0.1 --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci --default-time-zone=+00:00 --max-connections=300 --console
AI_STUDIO_IT_DB_HOST=127.0.0.1 AI_STUDIO_IT_DB_PORT=3307 AI_STUDIO_IT_DB_USER=root AI_STUDIO_IT_DB_PASSWORD=<임시> ./gradlew.bat :backend:integrationTest
```
(이번 세션은 세션 scratchpad에 생성, 저장소 밖. 사용 후 프로세스 종료·폴더 삭제 가능.)

**ChannelIT 실패 원인 분석 (이전 기록의 2건)**
- 두 건 모두 500이 아니라 **OpenAPI 계약 검증 실패**였다(이전 기록의 "500"은 이 PC에서 재현되지 않음, line 97은 contract matcher).
- (1) `createListGetAndUpdateChannelWithContract`: 검증 라이브러리(openapi-request-validator 3.0.0)가 응답 스키마에 `additionalProperties:false`를 자동 주입하는데 `allOf[PageMeta, {items}]` 하위 스키마마다 주입되어 정상 페이지 응답을 거부. `withResolveCombinators(true)`는 3.1 스펙에서 효과 없음(확인). 1차 조치였던 테스트 헬퍼 `strictAllOf`는 중첩 위반을 숨기는 것으로 확인되어 **제거**(P-T02-01). → 명세 평탄화로 해결, 통과.
- (2) `configRevisionsAreImmutableHistoryWithOptimisticBase`: **스펙 자체 모순** — `ChannelConfigSettings`가 `additionalProperties:false`를 명시하므로 `ChannelConfig`(allOf) 응답이 어떤 경우에도 유효할 수 없음. DECISIONS.md `P-T02-01` 제안 → **승인(ADR-062)** → `openapi.yaml` 평탄화(allOf 10곳 제거, JSON 구조 불변)로 해결, 통과. 상세는 DECISIONS P-T02-01.

**추가한 테스트 (예산 DB 통합, 이전 기록 "다음 작업 2")**
- `budget/BudgetFailClosedIT`(1): 지출 차단 기본값→POLICY_VIOLATION, SYSTEM 정책 없음/DAY만/MONTH 비활성, 환율 없음, PAUSED 채널→PREREQUISITE_NOT_MET, 0원 정책→BUDGET_EXCEEDED, SYSTEM 한도 초과·한도와 같은 금액 허용, 정합성 ERROR 시 차단·OK 후 해제, 지출 차단 중 정산 허용. 실패 시 예약·원장·bucket 기록 0건 확인.
- `budget/BudgetLedgerIT`(6): 설계 §2 USD 계산 예시 전체 단계 값 일치(PROVISIONAL 증감, CONFIRM 초과+BUDGET_OVERRUN audit, KRW 전용 ADJUSTMENT 후 C₀ 유지, 원본 REFUND), 연결 bucket 동일 반영, 불변식 위반 422 무기록, SETTLED→PROVISIONAL 409 / PROVISIONAL 없는 CONFIRM, RELEASE, 지연 과금(근거 필수, LATE_CHARGE), 비용 인식 후 RELEASE 거부, RECONCILIATION_REQUIRED 자동 해제 없음 / request_key 대소문자 구분·같은 키 다른 내용 409·event_key 멱등 / 20스레드 동시 예약(한도 1000, 100원씩) → 정확히 10건 성공·bucket 1개·reserved=1000, 같은 key 10스레드 동시 → 1건 / SYSTEM 사용량 중복 합산 없음, 대시보드·사용량·정책 목록·정합성 검사·환율 등록 API 계약 / cost_log·budget_reservation_bucket·exchange_rate·budget_policy_revision·budget_control 트리거 차단. 각 테스트 끝 정합성 검사 0건.
- 변이 확인: `BudgetReservationService` 한도 검사를 임시 무력화 → 2건 실패 검출 → `git checkout`으로 원복(diff 없음 확인).

**변경 파일**: `backend/src/test/java/com/aistudio/ApiTestSupport.java`(수정), `backend/src/test/java/com/aistudio/budget/{BudgetFailClosedIT,BudgetLedgerIT}.java`(신규), `DECISIONS.md`(P-T02-01 제안), `STATE.md`. main 코드·migration·openapi.yaml 변경 없음.

**실행한 테스트 (실제 결과)**
| 명령 | 결과 |
|---|---|
| `./gradlew.bat :backend:test` | 121 tests, 실패 0, skip 0 |
| `./gradlew.bat :backend:integrationTest`(임시 MariaDB 11.8.2 :3307) | **51 tests, 실패 1**(ChannelIT config revision — P-T02-01 대기), 나머지 50 통과: ActuatorExposureIT 13, DatabaseBootstrapIT 8, DatabaseUpgradeIT 1, ErrorDispatchIT 5, AdminBootstrapIT 2, AuthIT 9, ChannelIT 5/6, BudgetFailClosedIT 1, BudgetLedgerIT 6 |
- 미실행: CI(push 안 함), Docker/Testcontainers 경로, 프론트(변경 없음), gitleaks(미설치 — 변경은 테스트 코드·문서뿐이며 비밀값 없음, 임시 DB 비밀번호는 저장소 밖).

**미해결**
- P-T02-01 승인 필요 → 승인 시 openapi.yaml 대안 A 반영 후 ChannelIT 재실행.
- 예산 미검증 항목(T02_PLAN §4): 정책 revision/시간대 변경·채널 일시정지·지출 차단과 예약의 **동시** 실행, 예약 도중 강제 예외 rollback, 운영 앱 계정 권한(`prod-app-grants.sql`) 적용 계정 검증, 환율 만료 시 fallback 없음(DB IT), 채널 설정 revision 동시 생성.
- IDE(Eclipse/VS Code Java) 진단은 `backend/bin`의 오래된 classpath 기준이라 오류 표시가 실제 Gradle 빌드와 다름(`backend/bin/` untracked, 커밋 금지).

**다음 작업**: (1) P-T02-01 결정 (2) 위 예산 미검증 항목 IT 추가 (3) 서버 검증 완료 후 T02_PLAN §2 단계 7(관리자 UI)·8(타입 생성 도구). T03 시작 금지.

### T02 — WIP 인수인계 (2026-11-25 02:54 KST, IN_PROGRESS 유지)
이번 작업은 인수인계·저장만 수행했으며 신규 기능 코드는 수정하지 않았다. T02는 DONE이 아니고 T03는 시작하지 않았다.

**구현 확인 (코드 존재 기준, 완료 승인 아님)**
- 단계 2~3: Flyway V3~V5 신규 파일, `MigrationConventionTest` 해시 등록, Clock/lock retry/page response/audit 공통 코드가 작업 트리에 있다. V1·V2 파일은 변경되지 않았다.
- 단계 4: 관리자 CLI, 세션/CSRF 인증, rate limit, credential version 검증, audit 코드와 단위·통합 테스트가 있다.
- 단계 5: 채널 CRUD·상태 전이·설정 revision 및 `ChannelIT`가 있다.
- 단계 6: 환율·정책·예산 bucket/예약·정산·원장·정합성 검사·대시보드 백엔드와 계산 단위 테스트가 있다. 다만 예산 DB 통합 테스트는 아직 없다.
- 검증/기반: API 오류 처리 변경, OpenAPI 검증 테스트 의존성 및 일부 인증·채널 contract test가 있다.

**미완료 / 미검증**
- T02_PLAN.md §2 단계 7~10: 관리자 UI, 격리된 OpenAPI 타입 생성 도구·CI 검사, 전체 계약 검증, T02_REPORT 및 전체 CI 결과가 없다. 프론트엔드 파일은 이번 작업에서 변경되지 않았다.
- `ChannelIT` 최근 결과 XML(2026-11-25 02:48): 6건 중 4건 통과, 2건 실패. `configRevisionsAreImmutableHistoryWithOptimisticBase`는 응답의 `channelId`가 OpenAPI schema에 정의되지 않았다는 contract 오류. `createListGetAndUpdateChannelWithContract`는 요청 중 예상 200 대신 500. 원인 해결 전 통합 테스트 통과로 간주하지 않는다.
- 이외 AuthIT/AdminBootstrapIT/DatabaseUpgradeIT 및 예산 동시성·정산 DB 통합 검증은 성공 결과가 확인되지 않았다. 통합 테스트용 격리 DB 환경변수는 설정되지 않았고 Docker 명령도 사용할 수 없어 이번 인수인계 중 통합 테스트를 재실행하지 않았다.
- 현재 로컬 `ai_studio` DB는 MariaDB 11.8.2, Flyway V1·V2 성공 이력만 확인했다(읽기 전용 JDBC 조회). V3~V5는 미적용이며 이후에도 migration 파일을 수정하지 않는다.
- 실행한 명령: `.\gradlew.bat :backend:test` — 121 tests, 실패 0, 오류 0, skipped 0; 컴파일 포함 BUILD SUCCESSFUL.
- 민감정보/산출물: gitleaks는 설치되지 않았다. 변경 소스의 비밀키·일반적인 credential 패턴 수동 검색 결과 없음. 스테이징 목록 재확인에서도 `.env`, 인증 파일, build/node_modules/dist, 로그, 미디어, DB dump는 없었다. `.env`와 build/node_modules/dist는 Git ignore 처리되어 있다.

**현재 변경 및 저장**
- 기반 브랜치 `main`은 원격 `origin/main`보다 1개 커밋 앞서 있고, 그 커밋 `e1cef2c`는 T02 설계 기준선이다. 기존 작업 변경은 backend T02 코드·테스트와 V3~V5 migration이다.
- 변경은 별도 브랜치 `wip/t02-implementation-checkpoint-2026-11-25`에 커밋 메시지 `wip: checkpoint T02 implementation`으로 저장·푸시한다. `.env`, 인증 비밀정보, 빌드 산출물은 포함하지 않는다.
- 다음 작업자는 해당 브랜치를 checkout/pull하고 이 기록 및 `docs/plans/T02_PLAN.md`를 먼저 확인한다.

**정확한 다음 작업**
1. `ChannelIT`의 위 두 실패를 재현해 원인을 해결한다(contract schema의 `channelId` 누락 여부와 500 발생 경로를 각각 확인).
2. 예산 정책·예약 동시성·정산/원장·정합성 검사를 격리 MariaDB 기반 통합 테스트로 추가하고 `.\gradlew.bat :backend:integrationTest`를 실행한다. 로컬 `ai_studio`를 테스트 대상으로 사용하지 않는다.
3. 인증·관리자 생성·V2→V5 upgrade 통합 테스트 결과까지 확인한 뒤, 서버 측 검증이 끝나면 T02_PLAN.md §2 단계 7(관리자 UI)을 이어간다. 그 전에는 T03를 시작하지 않는다.

### T02 — IN_PROGRESS (2026-11-25 구현 승인, ADR-039~061 반영)
설계 기준선: ADR-026~061, docs/design/*, docs/api/openapi.yaml, docs/plans/T02_PLAN.md, infra/mariadb/prod-app-grants.sql.

#### (이전 기록) 설계 단계
요구사항: ADR-026~038(D-01~D-13). 이번 단계는 설계 문서·DDL 초안·OpenAPI 초안만 작성, **도메인 코드 없음**. 커밋 없음.
- 산출물: docs/design/{T02_DATA_MODEL.md, T02_DDL_DRAFT.sql, T02_BUDGET_LEDGER.md, T02_AUTH.md}, docs/api/openapi.yaml, docs/plans/T02_PLAN.md(갱신), docs/reports/T02_DESIGN_REPORT.md, DECISIONS.md(ADR-026~038), docs/00, 03, 04, 09, 12, 13, 14, 16
- 검증(scratchpad, 저장소에 코드·도구 추가 없음):
  - DDL: 별도 임시 MariaDB 11.8.2(127.0.0.1:3307, scratch datadir, 기존 서버·데이터 미사용, 검증 후 삭제)에 V1→V2→초안 적용, 제약·트리거 42/42, 권한 분리(앱 계정 원장 UPDATE/DELETE 거부) 확인
  - OpenAPI: `@redocly/cli@2.83.0 lint` 유효(경고 1, 의도)
  - 계약 검증: `openapi-request-validator(-mockmvc) 3.0.0` + Boot 4.1.3 BOM 스파이크 17/17
  - 타입 생성: `openapi-typescript@7.13.0`은 frontend 설치 시 ERESOLVE(peer TS ^5), TS 5.9.3 격리 생성물은 TS 6.0.3 strict 통과
- 미해결: T2-Q1~Q14(T02_PLAN 5절), 동시성·Flyway 경유 적용은 구현 시 검증
- 다음 작업: T02_PLAN 2절 순서로 구현

### T01 — DONE (2026-11-25 설계 담당 승인)
완료 승인 근거: 커밋 55e33ec, GitHub Actions run 45440907314 전 job 성공. 유지되는 한계: CI job 로그를 독립적으로 확인하지 못함(인증 필요), 실제 운영 DB(prod profile·migration 계정 분리·binlog ON 트리거) 미검증.
요구사항: ADR-006~014, ADR-023(loopback), ADR-024, ADR-025, docs/02, 03, 04, 13, 14, 15. 설계 검토용 보고서: [docs/reports/T01_REPORT.md](docs/reports/T01_REPORT.md).

**커밋·CI**
- 커밋 `55e33ecb94b00e5384b10e04f7f88a7b918fb0fe` "feat: complete T01 foundation and design hardening"(82개 파일, `gradlew` 100755) → origin/main 푸시.
- 커밋 전 검사: 스테이징 대상에 `.env`·build·node_modules·dist·로그·영상·덤프 없음, `.env` 비밀번호 문자열 미포함, `gitleaks git --staged` 누수 없음.
- GitHub Actions run [45440907314](https://github.com/Hjinsu/ai-studio/actions/runs/45440907314) (2026-11-24T16:45:55Z~16:48:51Z UTC) **전 job success**:
  | job | 단계 결과 |
  |---|---|
  | Backend (Linux, unit + integration) | Unit tests ✓, Integration tests(Testcontainers MariaDB) ✓ 23초, Build boot jar ✓, Validate Docker Compose ✓, Build backend image ✓ |
  | Backend (Windows, unit only) | `gradlew.bat :backend:test :backend:bootJar` ✓ |
  | Frontend (ubuntu-24.04) / (windows-2025) | npm ci, lint, typecheck, test, build ✓ |
  | Secret scan (gitleaks) | ✓ |
- 한계: job 로그는 GitHub 인증이 필요해(API 403) 테스트별 개수를 직접 확인하지 못함. 통합 단계 성공은 Gradle 9가 테스트 미발견 시 실패하는 동작과 단계 소요(23초)로 DatabaseBootstrapIT·DatabaseUpgradeIT 실행을 간접 확인. 필요 시 Actions 화면에서 로그 확인.
- 커밋 이후 변경(미커밋): 이 CI 결과 기록, T02 설계 문서 일체.

**3차 변경 (설계 확정 반영)**
- 오류 처리(ADR-012, 024): ErrorCode 19개, `ErrorCode.fromStatus`(미분류 상태 유지), `ErrorResponses`(JSON Content-Type 고정 → 406도 본문), `ApiErrorController`(`/error`: 필터·sendError 오류 공통 형식), `GlobalExceptionHandler` 수정
- DB 보호(ADR-024, 025): `DatabaseGuardConfiguration`(구 LocalDatabaseGuardConfiguration, 모든 profile에서 Flyway 직전 검사), `RequiredDatabaseEnvironmentPostProcessor`(local/docker/prod, prod는 migration 계정 필수, expected-database 미설정 시 중단), profile별 expected-database(local/docker/prod=`ai_studio`, test=`ai_studio_test`), prod Flyway 계정 분리 설정
- `V2__fix_database_collation.sql`(ADR-014), local `server.address=127.0.0.1`(ADR-023), Vite 프록시 기본값 `127.0.0.1:8080`, Compose `--collation-server=utf8mb4_unicode_ci`
- CI: Windows backend job을 `shell: cmd` + `gradlew.bat`으로 변경(pwsh에서 POSIX `gradlew` 실행 불가 문제)
- 테스트 추가: ErrorDispatchTest, DatabaseGuardConfigurationTest, MigrationConventionTest, DatabaseUpgradeIT, TestDatabases, DatabaseGuardTestAccess. 수정: ErrorCodeTest, GlobalExceptionHandlerTest, RequiredDatabaseEnvironmentPostProcessorTest, DatabaseBootstrapIT
- 문서: DECISIONS.md(ADR-012 승인, 014~025, 이슈 상태표), docs/00, 02, 03, 04, 06, 07, 08, 09, 10, 12, 13, 14, README, .env.example, docs/plans/T02_PLAN.md(신규), docs/reports/T01_REPORT.md

**전체 변경 파일 (T01 누적)**
- 빌드: settings.gradle.kts, gradle.properties, gradle/libs.versions.toml, gradle/wrapper/*, gradlew, gradlew.bat, backend/build.gradle.kts
- 백엔드 main: com/aistudio/AiStudioApplication.java, shared/api/{ErrorCode,ErrorDetail,ErrorResponse,ErrorResponses,ApiException,ApiErrorController,TraceIdFilter,GlobalExceptionHandler}.java, shared/db/{DatabaseTarget,RequiredDatabaseEnvironmentPostProcessor,DatabaseGuardConfiguration}.java, resources/META-INF/spring.factories, resources/application{,-local,-test,-docker,-prod}.yml, resources/db/migration/V1__initial_baseline.sql, V2__fix_database_collation.sql
- 백엔드 test: ActuatorExposureTest, ErrorDispatchTest, DatabaseBootstrapIT, DatabaseUpgradeIT, TestDatabases, shared/api/{ErrorCodeTest,TraceIdFilterTest,GlobalExceptionHandlerTest}, shared/db/{DatabaseTargetTest,RequiredDatabaseEnvironmentPostProcessorTest,DatabaseGuardConfigurationTest,MigrationConventionTest,DatabaseGuardTestAccess}
- 프론트: frontend/{package.json, package-lock.json, .nvmrc, tsconfig.json, tsconfig.node.json, vite.config.ts, eslint.config.js, index.html}, src/{main.tsx, App.tsx, api/client.ts, api/health.ts, pages/HealthPage.tsx, pages/HealthPage.test.tsx, test/setup.ts}
- 인프라/CI: infra/docker-compose.yml, infra/backend.Dockerfile, infra/mariadb/create-local-database.sql, .dockerignore, .github/workflows/ci.yml, .gitignore, .gitattributes
- 로컬 전용(Git 제외): `.env`

**실행한 테스트 (2026-11-25, Windows 10, Gradle JDK 17 + toolchain JDK 21.0.13, Node 24.19.0, 로컬 MariaDB 11.8.2)**
| 명령 | 결과 |
|---|---|
| `./gradlew :backend:test --rerun-tasks` (커밋 직전) | 성공. 단위 103개 실패 0, skip 0 (ActuatorExposure 13, ErrorDispatch 5, ErrorCode 18, GlobalExceptionHandler 35, TraceIdFilter 2, DatabaseGuardConfiguration 6, DatabaseTarget 11, MigrationConvention 4, RequiredDatabaseEnvironmentPostProcessor 9). deprecation 경고 없음 |
| MigrationConventionTest 변이 확인(임시 V99 CHARSET-only 파일 추가 후 실행, 즉시 삭제) | 규칙 위반·미등록 검출로 실패 확인 → 삭제 후 통과. 이 과정에서 `classpath:` 스캔 누락 버그 발견·수정(`classpath*:`) |
| 로컬 V1 DB 업그레이드: `./gradlew :backend:bootRun`(local) | `Verified connected database 'ai_studio'` → `Current version: 1` → `Migrating ... "2 - fix database collation"` → `now at version v2`. DB 기본 collation `utf8mb4_unicode_ci` 확인, history v1·v2 success |
| 재기동 | `Current version: 2`, `up to date`, health UP |
| DDL 규칙 확인(로컬 임시 테이블) | CHARSET/COLLATE 생략 → unicode_ci, `DEFAULT CHARSET=utf8mb4`만 → **uca1400**, COLLATE 명시 → unicode_ci |
| loopback 바인딩 | LISTEN `127.0.0.1:8080`만, LAN IP 접속 실패(000) 확인 |
| Vite 프록시 E2E(dev server 127.0.0.1:5173 → backend) | `/actuator/health` 200 UP, `/api/v1/nope` 404 |
| `cd frontend && npm run lint / typecheck / test / build` | 모두 exit 0, vitest 4/4 |
| `actionlint` 1.7.12 | 오류 없음 |
| `gitleaks dir`(커밋 대상) / `gitleaks git` v8.30.1 | 누수 없음. `.env` ignored 확인 |
| `git ls-files -s gradlew` | `100755`(staged) |

**로컬 미실행 → CI에서 실행된 테스트**
- `./gradlew :backend:integrationTest` — 로컬은 Docker 없음으로 실패. **CI Linux job에서 성공**(DatabaseBootstrapIT, DatabaseUpgradeIT; 테스트별 개수는 로그 인증 필요로 미확인).
- `docker build` / `docker compose config` — 로컬 미실행, **CI에서 성공**. Compose 실제 기동(up)은 미실행.
- GitHub Actions — run 45440907314 전 job 성공(Windows `gradlew.bat` 포함).
- prod profile(migration 계정 분리) — 단위 테스트만, 실제 운영 DB 미검증. 검증 범위: (1) 기동 전 URL의 DB 이름(두 계정 공통 URL) (2) Flyway 직전 migration 계정 `SELECT DATABASE()` (3) 계정이 분리된 경우 애플리케이션 계정 `SELECT DATABASE()`도 Flyway 전에 확인(DatabaseGuardConfigurationTest 6).

**미해결 / 주의**
- Flyway 12.4.0 "MariaDB 11.8 미검증(11.7까지)" 경고 — 조건부 허용(ADR-014), 로그에 그대로 출력.
- `flyway_schema_history` 테이블 collation: 로컬 unicode_ci. CI 컨테이너도 collation-server=unicode_ci로 맞춤(통합 테스트에서 미검증).
- 사용자 로컬 `.env`의 `AI_STUDIO_BACKEND_URL`은 이전 값(localhost) — Vite는 OS 환경변수만 읽으므로 영향 없음.
- Actuator health 하위 경로는 빈 본문 404(ADR-024 별도 계약).

**다음 작업**: 없음(T01 완료). T02 진행.

**필요 환경변수 (ADR-013, `AI_STUDIO_` 접두사만)**: 필수(local/docker/prod) `AI_STUDIO_DB_URL`, `AI_STUDIO_DB_USER`, `AI_STUDIO_DB_PASSWORD`; prod 추가 필수 `AI_STUDIO_DB_MIGRATION_USER`, `AI_STUDIO_DB_MIGRATION_PASSWORD`; 선택 `AI_STUDIO_BACKEND_URL`(기본 `http://127.0.0.1:8080`). 선행 조건: 루트 `.env`, JDK 17+, 인터넷(최초 JDK 21/의존성), Node 24 LTS, MariaDB 11.8 + 전용 DB/계정, Docker(선택).

## V2-00 기준 전환 — 2026-11-26 KST

- **DONE · ChatGPT APPROVE 및 사용자 승인.** v2/integration 분기 원점 `dab7013c4557ba87d4440dfc86417344bb2c4e1d`. 위 T03 상태는 과거 기록이다. 원격 C/D WIP와 기존 로컬 변경을 보존한다.
- 변경 범위는 루트 개발 규칙·상태·결정·목차·협업 가이드, `docs/v2/` 및 [회사 PC 인수인계](docs/NEXT_SESSION.md)다. 문서 공백·링크·비밀 패턴 검사를 수행하고 V1~V6 및 제품 경로가 기준 SHA와 일치함을 확인했다. 제품 테스트·DB 접근·Migration 적용·CI 현행 결과 확인은 미실행이다.
- 다음 배정은 V2-01이며 별도 착수 승인 후 진행한다. 첫 경계는 소재 전 제작 요청 ID와 한도 귀속이다. [작업 배정](TASKS.md)

## V2-Q01 — 콘텐츠 품질·수익화 문서 반영 (2026-11-26 KST)

- V2-00 DONE 유지. [품질·수익화 요구사항](docs/v2/05_CONTENT_QUALITY_AND_MONETIZATION.md)과 제품·로드맵·인수인계 문서 갱신. 제품 테스트·DB 접속·Migration 적용 미수행.
- 다음 작업은 V2-01 공통 계약 설계 검토 및 제품 착수 승인이다. FFmpeg·FFprobe 준비는 V2-04에 배정했다.

## V2-01 — 공통 계약 인수인계

- 상태 IN_PROGRESS, 사용자 착수 승인. 공통 기준은 `v2/common`의 공통 계약 커밋이며 `v2/product`와 `v2/safety`는 같은 SHA에서 시작한다.
- 변경 범위는 V9의 세 테이블과 권한, Java 공통 포트·상태·효과 키, 제작 요청 생성·조회·취소 API, OpenAPI·생성 타입 및 계약 테스트다. V1~V6 원본과 C/D WIP는 보존한다.
- 다음 작업은 Claude의 실행·lease·취소·복구와 Codex의 소재 연결·비용 포트·정산 구현이다. FAKE로 결합 검증한 뒤 독립 리뷰와 사용자 검토를 진행한다. [계약 및 착수 지시](docs/v2/V2-01_IMPLEMENTATION_PLAN.md)
- JDK 21.0.13에서 `gradlew.bat :backend:test :backend:integrationTest :backend:bootJar` 성공. 단위 151/151, 격리 MariaDB 11.8.2 통합 154/154. V9은 격리 DB에서만 적용했으며 새 DB 및 기존 기준 업그레이드를 검증했다. OpenAPI lint(기존 경고 2건), 생성 타입 일치, diff 및 일반 비밀정보 패턴 검사 통과.
- V7 이력 DB 이관과 실행·비용 결합 검증은 보류다. 사용자 DB 적용 이력은 조회하지 않았다.

## V2-01 — 최종 승인 및 종료

- 2026-11-26 KST · **DONE**. ChatGPT 최종 설계·구현 검토, Claude 실행기 독립 리뷰, 별도 Codex 세션의 비용 엔진 리뷰(`6675f86a8a996ff314b7316436e489d2d2445502`) 및 사용자 종료·병합 승인을 확인했다.
- [PR #4](https://github.com/Hjinsu/ai-studio/pull/4)를 v2/integration에 기존 이력을 보존하는 merge commit `37308fbd65d7f3a4a3bf61b454faea629f53f1ca`로 병합했다. 검증 SHA `23626c609dd7526666f6d9b0e8c035babbcf433c`와 병합 커밋의 전체 Git 트리가 일치한다.
- [CI Run 45737242958](https://github.com/Hjinsu/ai-studio/actions/runs/45737242958) 7/7 성공. 격리 전체 백엔드 단위 165건·통합 200건, bootJar, binlog ON 핵심 18건, 실제 비용·선정 포트 FAKE 11단계, 효과 8건·확정 KRW 8 확인. 프론트 단위 73건·Edge E2E 10건, OpenAPI 생성 타입 확인. OpenAPI 경고 2건은 공통 기준부터 유지된 항목이다. [실행기 보고서](docs/reports/V2-01_EXECUTION_REPORT.md) · [비용 검증](docs/v2/V2-01_SAFETY_HANDOFF.md)
- V9 적용 검증은 격리 DB에서 수행했다. 이번 종료 세션은 Git·문서 검증만 수행했으며 사용자 DB에는 접속하거나 V9을 적용하지 않았다. 실행기 기본값은 비활성이다. 실제 유료 호출과 YouTube 게시는 각각 별도 승인 범위다.
- 다음 배정은 **V2-02 소재 자동 발굴 및 선정**이다. 기술 선행 조건은 충족했으며 사용자 착수 승인 대기 상태다.

## V2-02 — 설계 및 공통 계약 착수

- ChatGPT APPROVE WITH MINOR FIXES 및 사용자 착수 승인. `91c3e9ad1394b1c9b122231a60b8acc5a8d873b8`에서 `v2/02-common`을 시작했다. [구현 계획과 R01~R07](docs/v2/V2-02_IMPLEMENTATION_PLAN.md)
- V10은 제작 요청별 소재 묶음 테이블 1개를 추가한다. 신규 SHORTS 요청은 스냅샷을 저장하고 제품 실행기가 준비될 때까지 대기한다. 기존 요청은 이전 경로를 실행한다.
- 다음 작업은 공통 계약 HEAD에서 `v2/02-product`와 `v2/02-safety`의 담당 구현 및 결합 검증이다.

- 격리 MariaDB 11.8.2에서 `gradlew.bat :backend:test :backend:bootJar :backend:integrationTest --rerun-tasks --no-build-cache`를 실행했다. 단위 165건과 통합 202건이 통과했다. V10 설치·업그레이드, V9 요청 멱등 재생, 기존 실행기의 새 파이프라인 제외, 평가 조회·수동 선택의 차단 및 재생을 확인했다.
- OpenAPI lint와 생성 타입 일치가 통과했다. 공통 기준부터 존재한 경고 2건을 확인했다. V1~V9 원본은 동일하며 사용자 DB에 V10을 적용하지 않았다.
- 생성·평가·선정·UI, 응답과 영수증 장애 복구, 실제 동시 SELECT와 잠금 순서의 V2-02 결합 검증은 역할별 구현 후 진행한다.

## V2 콘텐츠 제작·품질 정책 개정 (2026-11-26 KST)

- 정책 문서 반영 완료. 변경 파일은 `docs/v2/`의 `01_PRODUCT.md`, `03_ROADMAP.md`, `05_CONTENT_QUALITY_AND_MONETIZATION.md`, `V2-02_IMPLEMENTATION_PLAN.md` 및 루트 `DECISIONS.md`, `STATE.md`다.
- 차이 분석 기준은 임시 결합 SHA `463c3c0dd56911b69dfd6e1f475e92726391ff38`이다. 현재 `SIMILARITY_UNCERTAIN`과 `UNSUPPORTED_ASSERTION`은 부적격 처리를 하며 적격 후보가 없으면 추가 발굴 없이 실패한다. 새 검수 분류, 미검증 주장 인계, 최종 점수 구간은 정책에만 반영했다.
- Claude는 결합 수정 커밋 `a820a42`를 `v2/02-product-fix`에 제출했다. 제품 보고서 기준 백엔드 단위 210건·격리 통합 222건, 프론트 단위 88건이 통과했다. Codex 결합 검증 브랜치는 `463c3c0`이며 수정 커밋의 반영과 독립 검증이 남아 있다.
- 종료 전 최소 수정 범위는 실질 중복 차단 유지, 독립 가치가 있는 일부 유사 소재 감점, 동일 분야 새 질문·관점 허용, 불확실 후보의 검수 필요 분류 및 자동 선정 제외, UI의 차단·감점·검수 필요와 근거 표시다. 기존 평가 JSON·비교 근거·묶음 버전을 우선 쓰고 기존 결합 검증에 해당 회귀를 추가한다. 이 커밋은 검증 브랜치에 이식할 문서 변경만 담는다.
- 미검증 주장 인계는 V2-03, 최종 품질 점수 및 부분 개선은 V2-05에 배정한다. 재발굴과 비용·실행 안전성·기존 Migration 변경은 제외한다.
- 문서 변경 범위와 공백은 `git diff --name-only`, `git diff --check`로 확인했다. 코드 테스트, 사용자 DB 접속, Migration 적용, 실제 유료 API 호출은 수행하지 않았다.

## V2-02 — Final validation candidate

- `v2/review-v2-02` fast-forwarded to Claude's `a820a42` and includes the policy documentation commit as `991aaec`.
- Existing evaluation JSON stores the comparison reasons. Substantive duplicates remain blocked, independently valuable overlap reduces originality, and uncertain overlap is shown as review required. AUTO excludes uncertain candidates. MANUAL requires confirmation tied to the current batch token and rechecks for new reasons before linking.
- The isolated MariaDB 11.8.2 instance at loopback 3323 used binlog ON. The complete backend rerun passed 210 unit and 222 integration tests and bootJar after the manual confirmation regression was extended and the mode read was moved inside the fenced transaction.
- Frontend typecheck, lint, build, The final Vitest run passed 89 tests, including review-only batches and explicit confirmation. The 13-test Edge E2E suite passed on the preceding candidate. Live Edge used actual frontend/backend and FAKE effects against a separate database on the same isolated instance. AUTO 8, MANUAL 5 and 10, reload, history, cancellation, failure, and light/dark/mobile passed. The policy badge and confirmation display case used seeded evaluation fixtures read through the real API.
- OpenAPI lint and generated type check passed with two pre-existing lint warnings. V1–V11 were applied to isolated databases only and match the safety baseline. The next step is independent review at the final validation commit and final user approval.

## V2 후속 설계 제안 문서 — PROPOSED

- 문서 전용 브랜치 `docs/v2-provider-discovery`, 기준 `c4832b7eca2cbf89893bce92fa2b980263cf695e`. [공급자 및 제작 원가](docs/v2/06_AI_PROVIDER_AND_PRICING.md)와 [소재 발굴 및 데이터 API](docs/v2/07_TOPIC_DISCOVERY_AND_API.md)를 추가하고 README·제품·기술·로드맵·품질 문서에 연결했다.
- V2-05·07·08 후속 범위에 기존 비용 보호와 데이터 이용 조건을 적용한다. V2-03은 승인된 FAKE/FIXTURE 범위를 따른다. API 가격·권리는 해당 단계에서 활성화 직전에 재검증한다.
- Markdown 링크·Git 공백·비밀정보 패턴을 정적으로 검사했다. 코드 테스트, DB 변경, migration 적용 또는 실제 API 호출은 수행하지 않았다. 다음 작업은 문서 전용 커밋·푸시와 제안 검토다.
