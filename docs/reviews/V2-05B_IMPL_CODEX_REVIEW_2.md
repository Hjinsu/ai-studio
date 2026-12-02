# V2-05B-IMPL-RV2 · 전체 Fake 파이프라인 독립 코드 리뷰

**CHANGES REQUIRED · HIGH 2 / MEDIUM 3**

2026-12-02 KST · 담당 Codex · 브랜치 `review/v2-05b-impl-codex-2`

원격 `refs/heads/feat/v2-05b-fake-core`를 조회하고 fetch하여 `eb335d46fe3f0218dd8b8933a578750493b45bac`에 고정했다. 이전 제품 `545765039fb8fe7b9364193d199ef6e9833fb222`와 이전 보고서 `0370dc2d7e87978dcfe99988c37ec7f4fead567c`를 대조했다. 구현 검토 커밋은 `bca8a14d6e24afd59c06ae64ca21ae6707d91f6e`, `797ec05004058c4f814ac2f5f344f4a1742c06c4`, `77f4f603f16e76ebf5d60a656b9eebdbd3b680e6`, `eb335d46fe3f0218dd8b8933a578750493b45bac`다. 아래 코드 위치는 고정 SHA 기준이다.

## 이전 발견 사항

| ID | 판정 | 수정 및 회귀 근거 |
|---|---|---|
| I-RV-01 | 해결 | `EffectAttemptService`가 무효화된 미발송 품질 재생성을 일반 미실행 재시도 근거에서 제외하고 재시도 계보에 원래 권한을 유지한다. `EffectAttemptIT.aRegenerationThatLostItsRejectionIsNeverRetriedAsUnexecuted`가 정책 변경 뒤 후속 발송 차단을 검사한다. |
| I-RV-02 | 해결 | 실행 operation에 귀속된 정책·명세·검수자 기준으로 판정을 승격한다. `AttemptMediaWork.resume`이 이전 operation을 ID로 먼저 회수한다. `EffectAttemptIT.aReviewCountsOnlyUnderTheConditionsItWasDispatchedWith` 및 `AttemptPipelineExecutionIT`의 동기·대기 정책 변경 시험이 이를 검사한다. |
| I-RV-03 | 해결 | `ScriptApprovalService`가 발행 exchange·reviewer·policy와 revision을 일치시킨다. `ScriptApprovalIT.aVerdictOfAnEarlierRevisionNeverCountsForALaterOneWithTheSameText`가 A→B→A 및 이전 판정의 비채택을 검사한다. |
| I-RV-04 | 해결 | `AttemptMediaWork.musts`가 구조화된 캐릭터 행동도 필수 요소로 전달한다. `AttemptShotMergeTest.aShortShotWithItsOwnActionIsHeldAndOneWithTheSameActionMerges`가 행동이 다른 경우의 보류와 같은 경우의 병합을 검사한다. |

## 신규 발견 사항

### II-RV-01 · HIGH · 최종 QC가 편집에서 잘려 나간 움직임을 통과 근거로 사용

`AttemptRender.java:149–175,226,244–246`, `RealComposer.java:32–35,49–54,82–86`, `RealQc.java:31–35,90–94` · V2-05B §13 최종 결과 검수, V2-05의 편집 구간 검수 계약.

RENDER와 QC는 모두 `composer.probe(..., null)`로 공급자 클립 전체를 분석한다. 실제 조립은 `before + frames + after` 프레임으로 잘라낸다. 필요한 피사체 움직임이 잘린 꼬리에만 있으면 장면이 사람 검토 없이 통과할 수 있다. 같은 분석값으로 효과음 위치도 계산하므로 잘린 이벤트가 큐 배치 근거가 될 수 있다. 기존 `RealComposerFfmpegTest.motionAfterTheExclusiveEditCutDoesNotPassQc`는 같은 파일에서 전체 클립은 움직임 있음, 컷 구간은 움직임 없음이라는 차이를 검증한다. 새 파이프라인 전체에서의 오통과는 코드 추적으로 확인했다. 승인 판단과 큐 분석에 렌더에 실제 사용되는 범위를 적용하고, 클립 꼬리에만 움직임이 있는 `v2-media-3` 케이스를 회귀시켜야 한다.

### II-RV-02 · HIGH · 정산과 적용 사이에 FINAL 파일이 유실되면 요청이 계속 복구 대기

`AttemptFiles.java:166–180`, `EffectAttemptService.java:522–539`, `AttemptMediaWork.java:140–156`, `ProductionExecutor.java:555–561` · V2-05B §28-2 receipt 재사용.

파일 FINAL 및 정산 커밋 뒤 receipt 적용 전에 앱을 종료하고 FINAL 파일을 잃으면, 재개 시 기존 SETTLED operation을 읽고 `files.verify`에서 실패한다. 예외가 `costs.apply` 전에 발생하므로 적용되지 않은 receipt가 남고 실행기는 계속 `MEDIA_INTERRUPTED`로 복구 대기한다. 취소에도 같은 검증이 먼저 실행된다. 기존 receipt 재사용 시험은 이 정확한 커밋 경계에서 중단을 주입하지만 파일을 보존한다. 영구 유실 분기는 정적 확인이며 별도 런타임 재현은 수행하지 않았다. 확정 유실은 파일 실패 사유로 기록하고, 같은 receipt를 유지해 요청 종료 또는 승인된 복구 판단을 가능하게 해야 한다. 회귀에서 정산·발송 증가 0건과 정상 종료 또는 보류 상태를 확인해야 한다.

### II-RV-03 · MEDIUM · 24시간 경계 뒤 도착한 새 파일을 채택할 수 있음

`MediaCostMapper.java:24–25,55–58`, `AttemptFiles.java:111–139`, `EffectAttemptService.java:492–519`, `AttemptMediaWork.java:281–301` · V2-05B §28-1·28-2.

만료 직전 기존 staging 확인이 PENDING이고 조회 응답이 만료 직후 도착하면, `AttemptFiles.adopt`는 `expired=true`여도 새 payload를 staging하고 성공 시 READY를 반환한다. 기존 만료 시험은 파일 쓰기가 계속 실패하는 경우만 검증한다. 코드 경로에서 확인했으며 경계 시각의 실제 공급자 응답은 재현하지 않았다. 새 다운로드가 기한을 넘겨 채택되지 않도록 검사하고, 기한 내 받은 staging과 이미 발급된 receipt의 재생을 별도로 회귀시켜야 한다.

### II-RV-04 · MEDIUM · 자막이 켜진 요청이 접수와 공급자 처리 뒤 SUBTITLE에서 실패

`ProductionRequestService.java:148–152,194–208`, `RealMediaProfile.java:66–73`, `AttemptRender.java:92–116` · V2-05B §14.

채널의 유효한 `subtitlesEnabled=true`를 그대로 프로필에 동결해 접수하지만, 실행은 대본·TTS·이미지·클립·검수 뒤 SUBTITLE에서 `MEDIA_REAL_SUBTITLE_UNSUPPORTED`로 종료한다. 이 SHA의 공급자와 비용은 fake다. 기본 OFF의 성공 E2E에는 이 구성이 없으며 실패 경로는 코드에서 확인했다. 지원되는 자막 계약으로 연결하거나, 현재 fake 검증에서 지원 범위를 OFF로 한정한다면 접수 전에 명시적으로 거부해야 한다. OFF 경로는 빈 자산으로 SUBTITLE을 완료하므로 별도 SRT 전달까지 검증됐다고 볼 수 없다.

### II-RV-05 · MEDIUM · V20 대본 리비전이 남아 있는 DB에서 V21 적용 실패

`V21__attempt_pipeline_connection.sql:45–49`, `DatabaseUpgradeIT.java:29` · Flyway 기존 데이터 업그레이드 계약.

V21이 기존 행에 `NOT NULL` 문자열 세 개를 추가하면서 `(production_request_id, exchange_ref)` 고유 키를 즉시 만든다. V20에서 같은 요청에 저장한 두 revision은 모두 빈 exchange 값이 되어 충돌한다. 별도 임시 MariaDB에서 두 기존 행과 V21의 동일 ALTER 문으로 **ERROR 1062, Duplicate entry '1-' for key 'uk_psv_exchange'**를 재현했다. 전체 Flyway 업그레이드 런의 재현과 구분한다. V19·V20은 운영 미적용으로 인계되어 영향은 현재 부분 구현 DB에 한정된다. 지원하는 V20 DB의 리비전 이력을 보존하며 이관할 수 있어야 하며, 같은 요청에 복수 revision을 넣은 V20→V21 업그레이드로 확인한다.

## 검토한 제품 경로와 인수 범위

- `AttemptProductionE2eIT`는 운영 권한 템플릿으로 구성한 DB 계정으로 요청 생성 API, Worker 파일 교환, 소재 선택, 대본 REVISE→PASS, SCENES·명세 채택, 실제 실행기 상태 전이를 거친다. 모든 중간 단계 완료는 제품 코드가 기록한다. SQL은 승인·단계·원장 상태 단언에 사용한다. 기획 응답과 권리 확인 문서는 테스트에서 제공한다. 앱의 `FakeAttemptSuppliers`를 사용하고 FFmpeg 실행 경계는 직접 실행 대역으로 교체한다. 다운로드는 API에서 받아 DB의 FINAL 해시와 비교하고 FFmpeg로 전체 프레임을 디코드한다. 비용은 API 확정액과 원장 합계 및 예약 잔액 0을 대조한다. 보류 시험은 잘못된 해시 거부, 정확한 승인 후 SCRIPT와 SCENES 진행을 확인한다.
- 정책 변경 전 발송된 결과는 기존 operation으로 회수한다. 새 파이프라인의 증거·파일 staging·FINAL·receipt 적용, 동결 프로필과 참조·대본·명세 해시, 보류 요청의 소유자·코드·대상 해시 및 감사 이력, 비용 표시를 추적했다. 정상 경로에서 같은 operation의 중복 dispatch 또는 중복 정산을 발견하지 않았다.
- V21이 마지막 신규 migration이다. 갱신 트리거와 새 테이블 권한, 기존 Worker 및 미디어 버전 분기를 검토했다. 롤백 명령은 non-web 모드에서 자동 실행기를 끄며, 전역 지출 차단·lease·요청 ID 상한을 확인한 후 불명 격리와 원인별 차단을 한 트랜잭션으로 적용한다. 서비스 회귀 테스트를 확인했다. 새 앱 종료·자동 재기동 확인과 이전 앱 실행은 운영 절차다.
- v2-media-3 선택 부재와 검수 탈락 미디어 동시 노출은 기존 인수인계 항목이다. 개별 신규 결함 집계에서는 제외했다. 이 PC에서 `S:`의 NTFS AISCRATCH 전용 볼륨(17,177,767,936 B, 가용 약 16.5 GB)을 확인했다. 기존 보호 계약은 작업공간과 다른 최대 32 GiB 볼륨, 5 GiB 보존 하한, ASCII scratch 경로 및 Windows Job Object를 요구한다. Windows의 VHDX 방식은 이미 프로젝트에서 검증한 배치다. [V2-04 제품 검증](../reports/V2-04_PRODUCT_REPORT.md)

## 테스트 결과

- Java 21, 임시 MariaDB 11.8(loopback 3339)에서 `gradlew.bat :backend:test :backend:integrationTest --rerun-tasks --no-build-cache` 통과. 통합은 356건 중 347건 통과, 9건 건너뜀, 실패 0건이다. `EffectAttemptIT` 21/21, `ScriptApprovalIT` 6/6, `AttemptPipelineExecutionIT` 15/15 및 DB 업그레이드 회귀가 포함된다. 건너뛴 항목은 `ProductMediaIT` 7건, FFmpeg 미지정 E2E 1건, `PlanningExecutionIT`의 Live Edge 1건이다.
- 단위 테스트 XML은 보호 렌더 표적 실행과 겹쳐 전체 단위를 별도로 `gradlew.bat :backend:test --no-build-cache`로 재실행해 집계했다. 475건 중 464건 통과, 11건 건너뜀, 실패 0건이었다. 건너뛴 항목은 Linux 전용 1건, FFmpeg 미지정 9건, 수동 E2E 응답 도구 1건이다. `AttemptShotMergeTest` 1/1 통과.
- `AI_STUDIO_TEST_FFMPEG_DIR`를 지정한 `gradlew.bat :backend:integrationTest --tests '*AttemptProductionE2eIT' --no-build-cache` 2/2 통과. 직접 FFmpeg 실행 대역에서 H.264 1080×1920, 30 fps, 38.77초, 1,163프레임 MP4를 확인했다. 저장된 MP4의 독립 `ffmpeg -v error -xerror -i <MP4> -f null -` 디코딩도 종료 코드 0이었다. 이 결과는 Windows 보호 실행기를 거친 전체 제품 시험과 별개다.
- `ProductMediaIT`의 첫 표적 실행은 Windows 설치 글꼴을 지정해 20건 중 5건에서 SUBTITLE의 `MEDIA_RIGHTS_INCOMPLETE`가 발생했다. 같은 조건에서 이전 구현 SHA도 동일한 5건이 실패했다. V2-04 인수 카탈로그와 등록된 Noto Sans KR Bold OTF의 SHA-256을 검증하고, 임시 MariaDB에서 `gradlew.bat :backend:integrationTest --tests '*ProductMediaIT' --no-build-cache`를 다시 실행해 **20/20 통과**했다. 이 레거시 회귀는 직접 FFmpeg 실행 대역을 사용한다.

- Windows 보호 실행기 검증은 `AI_STUDIO_TEST_PROTECTED_MEDIA=true`와 기존 `S:` 전용 볼륨의 새 디렉터리, Noto Sans KR을 지정한 `gradlew.bat :backend:test --tests '*RealComposerFfmpegTest' --no-build-cache`로 6/6 통과했다. 제품 Windows Job Object 실행기 준비 검사, FFmpeg 혼합 렌더, 컷 밖 움직임의 QC 회귀를 포함한다.
- 현재 bootJar로 별도 빈 격리 DB(loopback 3340)에서 `rollback status`의 종료 코드 0과 빈 상태 출력, 활성 hold 없는 `rollback release --id review-missing`의 거절 코드 2를 확인했다. 데이터가 있는 차단·원인별 해제는 `AttemptPipelineExecutionIT`가 검증한다.
- 프론트엔드 `npm run lint`, `npm run typecheck`, `npm test`(110/110), `npm run build` 통과. OpenAPI lint는 오류 0, 경고 2(CSRF 4xx 응답 정의, 미사용 PageMeta)였으며 생성 타입 일치 검사 통과.
- 현재 SHA의 CI는 실행하지 않았다. 해당 SHA의 PR head를 원격에서 확인하지 못했고 기본 CI의 push 대상에 구현·리뷰 브랜치가 없다. 실제 보호 실행기를 쓰는 `v2-media-3` bootJar 전체 시험과 브라우저(라이트·다크·모바일), 이전 앱 롤백 리허설은 실행하지 않았다. 실제 유료 API 및 구독 CLI 호출은 0건이다.
- 제품 diff에서 `git diff --check`와 `gitleaks git --redact --log-opts=5457650..eb335d4` 통과. 격리 DB에서 V21까지 적용했다. V20 기존 행의 업그레이드 제약은 별도 임시 DB의 DDL 재현으로 확인했다.

## 인수 판정

실제 화면으로 제작 시작부터 검증하기 전에 II-RV-01~03을 수정하고 회귀를 확인한다. 접수 설정과 자막 허용 범위를 일치시켜 II-RV-04를 해결하고, 기존 V20 데이터가 있는 DB로 시험하는 경우 II-RV-05를 먼저 해결한다. 제작 시작 화면에서 사용자 접수를 시험하려면 기존에 보고된 프로필 선택 부재도 해소되어야 한다. 관리자 상세 화면의 조기 점검은 이미 지원하는 API 접수 경로에서 `pipelineVersion=v2-media-3`로 시작할 수 있다. 격리 앱은 `ai-studio.production.media.attempt-pipeline-enabled=true`와 `ai-studio.production.media.attempt-fake-suppliers=true`를 지정하고, C: 작업공간과 별도로 기존 S: 볼륨의 새 scratch 디렉터리를 사용한다.

**V2-05C 구현 착수 보류.** 위 필수 수정과 회귀를 거쳐 Windows 보호 실행기·격리 DB·실제 브라우저에서 승인 및 재개, 재생·다운로드 해시와 원장을 검증한다. 이전 앱 롤백은 격리 리허설에서 별도로 확인한다. 후속 단계의 착수는 사용자 승인 대상이다. LEGACY 비용 안전성은 별도 작업에 남긴다.

검토 결과와 인수인계는 이 문서에 남겼다. 제품 코드와 공통 상태 문서, 운영 DB와 승인 상태에 변경을 가하지 않았다.
