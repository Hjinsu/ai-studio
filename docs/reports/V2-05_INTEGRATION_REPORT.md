# V2-05 제품 통합 보고서

2026-11-30 KST · V2-05-INTEGRATION / REVIEW · IN_PROGRESS · `v2/05-product`

착수 시 작업 트리는 깨끗했다. 로컬과 원격의 `v2/05-common`은 `5f859a8a3a3b23319a79041f71e2a3ce57bee0ed`, `v2/05-product`는 `e6e44658292cbe581722342ea246575967d71bed`, `v2/05-spike`는 `d4d42e154e119ba0e732a6b3947edd6d1636b76c`로 일치했다.

| 요청 | 진행 상태 |
|---|---|
| CR-01 | 명시적 `pipelineVersion: "v2-media-2"`를 제작 시작 UI와 API에서 선택할 수 있다. 생성 시 프로필과 3,000원 상한을 동결한다. `ai-studio.production.media.real-pipeline-enabled` 기본값은 false다. 기존 실행기는 프로필과 선행 5단계 성공이 있는 요청을 미디어 단계에 전달한다. |
| CR-02 | 실측 TTS 장면 구간과 원장에 남은 예산으로 기존 `MediaPlanner`를 실행한다. 선택과 소스 해시를 RENDER 입력으로 동결하고 예산에 맞는 선택이 없으면 공급자 호출 전에 HOLD한다. I2V 입력은 이미지가 채택되고 파일·해시가 확인된 후 동결한다. |
| CR-03 | 기존 `RealPaidItems`, `RealComposer`, `RealQc`를 IMAGE·RENDER·QC에 연결했다. 자막 OFF 결과를 저장하며, 보호 렌더를 검증하려면 `ai-studio.production.media.audio-library-root`에 권리 확인 음원 카탈로그를 지정한다. 앱에서 Fake 이미지/I2V부터 최종 MP4까지는 미검증이다. |
| CR-04 | 특정 요청의 Worker lease·단계 시작·heartbeat·해제를 연결했다. 공통 budget_control 잠금, lease 상한, epoch를 공유한다. |
| CR-05 | 기존 `WorkerExchangeFiles`를 파일 포트로 연결했다. `ai-studio.production.worker.exchange-root`에 사용자와 서버가 접근하는 기존 ACL 제한 디렉터리를 지정한다. |
| CR-06 | 공통 풀에서 사용자 Worker CLI를 자동 실행 제외 대상으로 인식한다. |
| CR-07 | 위치 판단이 어려운 핵심 큐에서 RENDER를 HOLD한다. 위치 승인은 요청 소유권과 소스 해시·구간을 확인한 뒤 감사 이벤트와 함께 저장하고 렌더만 재개한다. 앱에서 동작 검출부터 승인과 실제 재렌더까지의 통합 검증은 남았다. |
| CR-08 | 기존 `Direction` enum 태그와 Worker 채택 스키마를 유지한다. 구조화 연출 필드 도입은 버전·채택 해시 변경이 필요하며 별도 설계 검토 항목에 둔다. |
| CR-09 | 동결된 창작 프로필을 SCRIPT·SCENES Worker 지시문, 이미지·동영상 프롬프트, BGM 및 효과음 후보 선택에 사용한다. 실제 영상 연출 결과는 사용자 인수 전이다. |
| CR-10 | 기존 CI workflow의 push 브랜치에 제품 브랜치를 추가했다. `5cb5d20`에 첫 제품 브랜치 실행이 시작됐다. [CI 실행](https://github.com/Hjinsu/ai-studio/actions/runs/46372109438) |

Claude 제품 범위의 변경은 Worker CLI 옵션 해석·파일 공개 시점 알림·SELECT 결과 표시, 채널 옵션 보존, 보호 실행기 계약 및 정상화 입력 검증 수정이다. Worker 명령은 문서에 표시한 공백 구분과 기존 등호 구분을 모두 읽는다. 파일이 공개될 때 사용자에게 이름을 표시한다. 실제 SELECT 완료 상태로 종료 결과를 계산한다. 동작 검출은 FFmpeg 디코딩 작업으로 요청한다. I2V 정상화는 첫 번째 이후의 비디오 스트림을 거부한다.

### 검증

- `996d7dc` CI에서 Linux 백엔드, 프런트, OpenAPI, Gitleaks는 통과했고 Windows 백엔드 단계가 실패했다. Windows job 상세 로그 API는 403을 반환했다. 이전 로컬 전체 IT 총계는 선택 실행 산출물로 대체되어 다시 확인할 수 없었다.
- 동적 계획·큐 승인 변경의 격리 테스트는 `PlanningExecutionIT` 50건 중 49건, `DatabaseBootstrapIT` 8건 모두 통과했다. 42초 음성 다음 단계의 예산 초과 HOLD와 재청구 차단, 61초 음성 거부, 승인 소스 해시 불일치, 동일 승인 재전송과 감사 1회 기록을 확인했다. V16은 격리 DB에만 적용했다.
- Edge API 대역 검증에서 효과음 입력·승인을 라이트 데스크톱, 다크 데스크톱, 다크 모바일 3개 구성으로 확인했다. 앱 전체 E2E와 별도 결과로 집계한다.
- 보호 실행기 혼합 렌더는 `AI_STUDIO_TEST_PROTECTED_MEDIA=true`에서 준비 검사로 중단됐다. 이 PC의 드라이브는 모두 약 931 GiB이며 실행기는 작업공간과 다른 32 GiB 이하 전용 scratch 볼륨을 요구한다. 현재 권한은 관리자 그룹 deny-only다. V2-04 인수 절차의 16 GiB 테스트 VHDX가 준비되면 `AI_STUDIO_TEST_MEDIA_SCRATCH`에 해당 경로를 지정하고 `:backend:test --tests '*RealComposerFfmpegTest'`를 재실행한다.

- 잔여 통합 기준 `3878310`의 CI 성공을 확인했다. `e6dea80`에서 새 앱 생성 요청을 사용자 Worker 계약으로 인계하고 격리 MariaDB에서 실제 실행기의 TTS 단계까지 검증했다. 42초 PCM fixture를 반환하는 Gemini 모의 전송이 기존 예약·영수증·자산 채택을 한 번 거쳤다. 61초 PCM은 이미지 생성 전에 차단됐다. `PlanningExecutionIT` 49건 중 48건 통과, 조건부 1건 건너뜀. 실제 네트워크 공급자 호출은 없다.
- `v2-media-2` 요청과 비용 포트가 공통 저장소·보호 실행기 준비 조건을 직접 사용하도록 분리했다. V2-04 전용 fixture 카탈로그와 음성 설정은 기존 경로의 준비 조건이다.
- 제작 시작 옵션 추가 후 프런트 lint·테스트 107건·빌드가 통과했다. 최신 전체 V2-04 및 V2-05 영상 E2E는 이 체크포인트의 통과 결과에 포함하지 않는다.

- 회사 PC의 기존 V2-04 외부 인수 자산을 공식 인수 절차로 확인했다. `EXTERNAL_ASSETS_SHA256.txt` 39/39 일치. 입력 자산 29개는 인수 자산 루트에서, 산출물 10개는 같은 루트의 `output/`에서 대조했다.
- 제품 기준선에서 FFmpeg·fixture·font 환경을 지정한 `:backend:test`는 374건, 실패 0, Linux 전용 1건 건너뜀. V2-04 `ProductPipelineFfmpegTest` 2건과 V2-05 `RealComposerFfmpegTest` 4건이 포함됐다. 기존 프런트 lint·타입 검사·106개 테스트·Vite 빌드도 통과했다.
- 격리 MariaDB 11.8.2를 임시 데이터 디렉터리 및 loopback 3319에서 시작했다. FFmpeg·fixture·font를 지정한 `:backend:integrationTest :backend:bootJar`는 293건 중 292건 통과, 조건부 live edge 1건 건너뜀. 기존 V2-04 `ProductMediaIT` 20건 모두 통과. 이 실행은 최신 Worker 상태와 파일 왕복 테스트 추가 이전의 빌드로 진행됐다. 신규 migration 없음.
- 최신 코드에서 `RealComposerFfmpegTest`, `RealBundlesTest`, `UserWorkerFlowTest` 12건 통과. 수정 후 격리 3325에서 `:backend:integrationTest --tests '*PlanningExecutionIT' :backend:bootJar` 47건 중 46건 통과, 조건부 live edge 1건 건너뜀. Worker 경쟁 lease, 파일 왕복·채택, Worker 상태 응답, 계획 조회와 자산 target key를 확인했다.
- 변경 프런트 lint·타입 검사·테스트 107건·빌드 통과. 최신 OpenAPI lint는 기존 경고 2개와 함께 통과했고 생성 타입 일치 및 Git diff 검사와 Gitleaks를 확인했다.
- 제품 브랜치 첫 CI `5cb5d20` 성공. `1767464` Linux IT 실패 뒤 Worker 결과 조회 조건 및 동적 장면 OpenAPI 스키마를 보완했다. 코드 검증 기준 `c2633ca`의 원격 결과는 [제품 브랜치 CI](https://github.com/Hjinsu/ai-studio/actions/runs/46373707928)에서 확인한다.

### 출시 차단 및 후속 검토

- 현재 `v2-media-2`는 출시 차단 상태다. 기존 보호 실행기와 Fake FLUX·Wan을 사용하는 앱 전체 E2E에서 효과음 보류·승인·재개, 비용과 장애 복구, 최종 MP4를 확인해야 한다. 현재 IT의 효과음 검수는 DB에 보류 상태를 만들고 승인 API를 검증하는 범위다.
- 실제 공급자 청구 대조·최대 청구 입증 및 IFNOVA 최초 영상 사용자 인수는 미검증이다. 이번 통합에서 실제 유료 API와 업로드는 실행하지 않았다.
- 최신 통합 SHA의 Linux CI, UI 라이트·다크·모바일, 별도 세션 독립 검수는 남았다. 구조화 연출 필드와 창작 옵션의 구조화 입력은 후속 검토 대상으로 기록했다.
