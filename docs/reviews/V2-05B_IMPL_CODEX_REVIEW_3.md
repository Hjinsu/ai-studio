# V2-05B-IMPL-RV3 잔여 결함 최종 검증

2026-12-03 KST · Codex 독립 리뷰 · `review/v2-05b-impl-codex-3`

- 구현 기준 `67ab8073bd17ab404241706b6f11afcb7a91979c` (`origin/feat/v2-05b-fake-core`와 일치).
- 검토 범위 `eb335d46fe3f0218dd8b8933a578750493b45bac..67ab807`. 이전 판정은 `9c3f991aa78bfaffab0d93698e1419e1ae5d26d6`의 `docs/reviews/V2-05B_IMPL_CODEX_REVIEW_2.md`를 기준으로 대조했다.
- 기존 다섯 결함의 수정 경로를 확인했다. 제작 자산의 재전달을 막는 잔여 결함을 재현했다. 그 결함을 수정하고 기존 요청의 호환 범위를 확인할 때까지 V2-05B 승인과 V2-05C 착수를 보류한다.

## 기존 결함 판정

| ID | 판정 | 검증 근거 |
|---|---|---|
| II-RV-01 | 해결 | `AttemptRender`가 `RealComposer.ExactShot`을 구성한다. QC의 움직임과 화면 효과음 위치는 `[before, before + frames)`에서 PTS를 0으로 다시 맞춘 결과를 쓴다. 합성과 QC가 스케일·크롭·30 fps 변환 경로를 공유한다. 회귀는 실제 FFmpeg에서 컷 밖 움직임만 있는 영상이 움직임 요건을 충족하지 못함을 확인한다. |
| II-RV-02 | 해결 | `AttemptFiles.stored`에서 파일 누락·내용 불일치는 즉시 실패로 분류하고, 저장소 접근 실패는 고정 기한까지만 대기한다. `EffectAttemptService.apply`는 정산 receipt·원장을 유지하면서 미디어를 실패 상태로 닫는다. `AttemptMediaWork`는 `MEDIA_RESULT_UNRECOVERABLE` 보류로 보내고 정확한 operation에 대한 승인 뒤 새 예약을 거친다. 취소는 파일 없이 종료된다. |
| II-RV-03 | 해결 | DB의 `deadline <= UTC_TIMESTAMP(6)`으로 경계 시각을 포함한다. 다운로드 후 lease 아래 DB staging 직전에 기한을 다시 읽는다. 기한 내 DB에 staging한 자산은 기한이 지나도 검증·게시할 수 있다. 지연 도착, 다운로드 중 만료, 경계 시각, 기한 내 staging의 회귀가 각각 존재한다. |
| II-RV-04 | 해결 | `ProductionRequestService.create`가 `v2-media-3`에서 채널의 영상 내 자막 설정을 비용 한도 조회·작업 생성 전에 `POLICY_VIOLATION`으로 거부한다. 회귀는 제작 요청과 예약이 생성되지 않는 것을 확인한다. |
| II-RV-05 | 해결 | V21이 기존 revision의 ID로 `v20:<id>`를 먼저 채우고 요청별 exchange 고유 키를 만든다. 업그레이드 회귀는 V20의 요청 2개·revision 6개의 본문·해시·판정·승인·불변성과 새 고유 제약을 검증한다. 기존 V21 적용 DB의 체크섬은 아래와 같다. |

## III-RV-01 · HIGH · 미완료 staging 파일이 정상 재전달을 차단

- 위치: `WorkspaceMediaStore.java:50` 및 `AttemptFiles.java:112`, `:210`. `WorkspaceMediaStore.stage`는 역할별 고정 `.partial` 경로를 `CREATE_NEW`로 연다. 스트림·디스크 쓰기·flush 실패나 프로세스 종료가 발생하면 파일이 남는다. 여러 역할을 쓰다가 뒤쪽 역할에서 실패하거나 파일 쓰기와 DB staging 사이에 종료된 경우, 앞 역할의 파일이 완전해도 같은 문제가 생긴다.
- 재현: 리뷰 SHA에서 빌드한 실제 `WorkspaceMediaStore`에 임시 경로를 지정하고 MP4 스트림이 1바이트 후 `IOException`을 던지게 했다. FINAL 부재와 1바이트 partial을 확인했다. 같은 attempt·role의 정상 스트림 호출은 `FileAlreadyExistsException`으로 실패했다. 이 실험은 저장 경계 재현이며 24시간 결과는 DB 분기를 추적한 판단이다.
- 영향: DB에 역할이 등록되기 전에 실패하면 다음 복구가 동일 경로에서 막힌다. 공급자가 같은 결과를 다시 전달하고 디스크 문제가 해소돼도 복구되지 않는다. v2-media-3의 유료 효과 staging은 기한 후 실행 실패로 정산되고 승인 전에는 재제작하지 않는다. 이미 실행한 작업의 결과를 쓰지 못한 채 비용이 남을 수 있으며 승인 후 재생성은 별도 비용이다. 자동 중복 dispatch나 FINAL 덮어쓰기는 확인되지 않았다. 공유 저장소 호출자의 재시도에도 같은 충돌 조건이 있다.
- 최소 수정: DB staging이 없는 동일 시도의 잔존 파일만 lease와 쓰기 경쟁을 확인한 상태에서 정리하고, 해당 delivery를 다시 쓸 수 있게 한다. 현재 호출이 생성한 미완성 파일의 예외 정리도 포함한다. DB에 staging된 증거와 FINAL의 무결성 검사 및 원자적 no-replace 게시는 유지한다. 중간 읽기 실패 및 파일 쓰기 직후 DB 반영 전 재시작을 같은 operation으로 재현해 한 번만 정산되는지 확인한다.

## NOVA 1.1과 기존 요청

- 등록은 가이드의 1.1 manifest를 로컬 `references.json`으로 설치하는 방식이다. 저장소 manifest의 6개 방향 항목과 상대경로·승인·SHA-256 형식을 확인했다. 요청 접수 시 원본 해시를 확인한 뒤 파일명·버전·방향·해시를 동결하고 SCENES 지시문에 같은 목록을 넣는다. 샷의 캐릭터 ID·버전·방향이 일치하는 승인 참조를 이미지·영상에 전달하며 파일 사용 시 해시를 재검증한다. 테스트용 이미지에서 버전 변경·변조 거부와 방향별 픽셀 및 이미지·클립 계보를 확인하는 회귀가 있다.
- 회사 PC의 가이드 경로에 NOVA 원본 6개가 없어 실제 원본 바이트·외형을 독립 대조하지 못했다. `STATE.md` 요청 4의 실브라우저 결과는 구현자 기록이다. 등록 가이드 §0의 사용자 원본 경로에 개행 및 제어문자가 들어 있으므로 전송 시 `%USERPROFILE%\AI-Studio-Assets\characters\nova\1.1`을 기준으로 한다.
- **III-RV-02 · MEDIUM · 구버전에서 진행 중인 요청에 한정.** 이전 형식으로 저장된 비어 있지 않은 참조 프로필에는 `file` 필드가 없다. `ProductionSpec.Reference`는 이를 null로 읽을 수 있지만 `CharacterReferences.read`는 `resolve(reference.file())`에서 실패한다. 참조 유무와 별개로 `ProductionSpec.videoInput`에 새 필드 `references`가 추가되어 이전 해시로 이미 생성된 영상 operation의 재개는 `EffectAttemptService.java:641`의 입력 일치 검사에서 차단된다. 카탈로그 교체 전후 신형 프로필을 읽는 회귀와 이전 앱에서 저장한 요청 재개는 다른 경로다. 이 조건은 코드 추적으로 확인했으며 기존 DB의 해당 요청 존재 여부는 확인하지 않았다. 완료된 요청의 기존 MP4 조회에는 이 경로가 실행되지 않는다. 기존 활성 격리 요청을 이어갈 경우 이전 형식의 파일·해시 호환을 검증한다. 신규 또는 종료된 요청만 쓰는 격리 인수에는 해당 결함의 발생 조건이 없다.

## 브라우저와 비용·보호 경계

- 제작 시작에서 `v2-media-3` 선택과 확인을 거쳐 접수한다. 상세 화면은 동결 목록과 샷 디렉션을 표시한다. 미디어 조회는 요청 소유자와 FINAL/APPLIED 및 QC 성공 조건을 확인한다. 프런트의 최종 영상 플레이어는 같은 출처 미디어 URL을 사용하고 다운로드는 같은 자산 ID를 사용한다. 서버는 경로와 저장 길이·해시를 검증하고 Range·다운로드 헤더를 제공한다.
- `frontend/e2e/live-attempt.mjs`의 대본 보류·화면 승인, 재생과 seek, 다운로드 해시 대조, 원장과 확정액 및 예약 잔액 대조를 확인했다. 브라우저 재실행은 이 리뷰에서 수행하지 않았다. 구현자 기록은 Edge·보호 실행기·가짜 공급자에서 다운로드 해시 일치, 디코딩 오류 0, 원장 및 확정 ₩1,680 일치, 예약 잔액 0을 보고한다.
- 수정 경로에서도 지급 전 예약, lease와 dispatch 기록, 불명 결과의 조회 전용 처리, 동일 receipt 재적용, 승인 기반 재생성 경계를 확인했다. 가짜 공급자 및 attempt 파이프라인 기본값은 OFF다. FFmpeg 합성과 QC는 기존 `MediaTools` 실행 경계를 사용한다.

## V21 적용 안전성

- `STATE.md`는 V19~V21 운영 미적용과 V21의 기존 격리 화면 DB 적용 이력을 기록한다. 원격 `main`에는 해당 V21 경로 이력이 없었다. 운영 미적용 판단은 이 기록 및 Git 이력에 근거하며 운영 DB 이력은 직접 조회하지 않았다.
- 기존 V21과 새 V21의 최종 DDL 구조는 같으나 새 버전은 기존 revision의 backfill을 추가한다. Flyway 방식으로 파일의 줄을 이어 계산한 CRC32는 기존 `1362780466`에서 새 `286377727`로 달라진다. 임시 DB의 성공 이력에서 새 값 `286377727`을 확인했다. 기존 성공 이력이 있으면 validation에서 checksum mismatch가 발생한다. 체크섬만 바꿔도 과거 SQL의 backfill이 재실행되지는 않는다. `STATE.md`의 3318 이력은 구현자 환경의 조치 기록이다. 회사 PC 기존 격리 DB에는 먼저 history와 데이터 상태를 확인해야 하며, 재현용 DB는 빈 새 인스턴스를 사용했다.
- 기존 격리 DB와 운영 DB에는 접속·변경하지 않았다. Flyway repair를 실행하지 않았다.

## 실행 결과 및 인수인계

- JDK 21, MariaDB 11.8.2(loopback 3347 새 임시 인스턴스), FFmpeg 9.1에서 `gradlew.bat :backend:integrationTest --tests '*DatabaseUpgradeIT' --tests '*AttemptPipelineExecutionIT' --tests '*AttemptProductionE2eIT' --tests '*EffectAttemptIT' --tests '*ScriptApprovalIT' --no-build-cache`로 **55/55 통과**(각 3, 22, 3, 21, 6건, 건너뜀 0). 첫 실행은 같은 worktree의 병렬 컴파일과 출력 디렉터리가 충돌해 테스트 전 실패했으며 재실행에서 통과했다. V20 데이터 업그레이드와 실제 FFmpeg E2E가 포함된다. E2E는 OS 보호 대신 동일 명령을 직접 실행하는 테스트 대역을 쓴다.
- `gradlew.bat :backend:test --tests '*ProductionSpecTest' --tests '*CharacterReferencesTest' --tests '*MigrationConventionTest' --tests '*RealComposerFfmpegTest' --tests '*WorkspaceMediaStoreTest' --rerun --no-build-cache`로 **21/21 통과**, 건너뜀 0. 렌더 7건은 별도 S: scratch 볼륨·Windows 보호 실행기·해시를 대조한 Noto Sans KR Bold를 사용해 다시 통과했다.
- 프런트 `npm run lint`, `npm run typecheck`, `npm test -- --maxWorkers=1` **113/113**, `npm run build` 통과. 첫 병렬 테스트는 111/113이었다. 두 테스트가 초기 로딩 화면에서 요소 조회 기한을 넘겼고 워커 1개 실행에서는 재현되지 않았다. `node --check frontend/e2e/live-attempt.mjs`도 통과했다.
- OpenAPI lint 오류 0·기존 경고 2(CSRF 4XX, 미사용 PageMeta), 생성 타입 일치. `git diff --check eb335d4 67ab807`, `gitleaks git --redact --log-opts=eb335d4..67ab807` 통과. 기준 SHA의 PR 또는 Actions 실행을 조회했으나 확인되지 않았다.

- 다음 작업은 III-RV-01 수정 및 회귀 확인, 기존 활성 요청을 이어갈 환경의 III-RV-02 호환 범위 확정이다. 실제 NOVA 원본을 사용할 환경의 사용자 화면 확인, 최신 HEAD CI와 최종 검토도 남아 있다. 기존 앱으로 돌아가는 격리 롤백 리허설은 수행하지 않았다.
- 이번 리뷰에서 변경한 파일은 이 보고서 하나다. 제품 코드·공통 상태 문서, 운영 DB, main에 변경이 없으며 실제 유료 API·구독 Worker 호출은 0건이다.
