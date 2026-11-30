# V2-05 독립 검수 결함 수정

2026-11-30 KST · V2-05-FIX · `v2/05-fix`

제품 기준 `1f9ea0854900d8969d864710969cb53f79f3b0ed`, 검수 기준 `acaefbe40171da91552e395cbd71a4adf9a15a84`. 제품 기준에서 별도 worktree를 만들었다. [검수 보고서](https://github.com/Hjinsu/ai-studio/blob/acaefbe40171da91552e395cbd71a4adf9a15a84/docs/reviews/V2-05_CODEX_REVIEW.md)

| 결함 | 수정과 검증 경로 |
| --- | --- |
| B01 · Fake/Real 격리 | 새 `v2-media-2` 요청의 프로필에 `supplierMode`를 저장한다. 비용 포트가 동결 프로필과 전송 모드를 확인하고, 발송 허가와 같은 트랜잭션에서 mode·route·price version을 operation에 귀속한다. 조회는 그 귀속까지 일치해야 한다. Fake 계정과 전송은 별도로 활성화하며 로컬 loopback 테스트 DB만 허용한다. 회귀 테스트는 저장된 Fake 요청에 별도 Real 어댑터를 제시해 submit·poll·retrieve가 전부 0건인지 검사하고, 새 실행기 lease에서 불일치 사유가 저장되는지 확인한다. |
| H01 · 취소 이후 정산 | 취소 상태의 실행기가 기존 접수 job의 조회만 허용한다. fal은 완료 상태의 비용 증거를 돌려주며 다운로드·자산 채택을 건너뛴다. 단일 정산과 receipt 적용 뒤 요청을 취소 종료한다. 실행기 IT에서 제출 1회, poll 1회, 비용 1원, 예약 잔액 0원, 채택 자산 0건을 확인한다. |
| H02 · 견적 만료 이후 복구 | 발송 시점의 원장 원통화·최대 예약액과 operation의 가격 버전을 조회 입력으로 사용한다. 신규 견적의 유효기간과 승인 플래그는 신규 발송에 적용된다. 고정 시계 기반 fal 테스트는 만료 전 접수, 만료 후 신규 견적 차단과 기존 job의 원래 금액 복구를 검사한다. 형상·안전·음원 권리 검사는 기존 자산 검증대로 유지한다. |
| H03 · 실제 피사체 움직임 | 보호 FFmpeg에서 제한된 그레이스케일 프레임을 추출한다. 네 구역의 배경 기준점이 충분히 유지되고 내부에 국소 변위가 여러 번 검출될 때 움직임 증거를 인정한다. 전역 밝기 변화와 카메라 이동·줌·흔들림은 테스트에서 거부된다. 필수 움직임의 근거가 부족하면 `MEDIA_SUBJECT_MOTION_REVIEW_REQUIRED`로 RENDER를 HOLD한다. 핵심 효과음은 신뢰할 수 있는 국소 사건이 없으면 기존 검수 경로에 남긴다. |

기존 3,000원 상한, 단일 발송 허가, lease·epoch, 가격 초과 차단과 UNKNOWN 예약을 유지한다. V17은 operation 귀속 테이블을 추가한다. 기존 migration은 유지한다. 모드나 귀속이 없는 기존 요청은 추정해서 발송하거나 조회하지 않으며, 저장된 증거와 receipt는 로컬 재생·정산이 가능하다. 이미 접수됐으나 새 귀속이 없는 작업은 독립 공급자 증거를 확보한 뒤 기존 내부 `reconcile` 계약으로 처리한다. 신규 요청의 모드 설정을 되돌리면 동일 귀속의 job만 조회한다. Fake 어댑터가 재시작 후 기억하지 못하는 job의 404는 기존처럼 UNKNOWN과 예약을 유지한다.

Fake 앱 재현은 `local` 프로필, loopback의 `ai_studio_test_*` 또는 `ai_studio_e2e_*` 스키마와 일치하는 `ai-studio.datasource.expected-database`, `ai-studio.production.media.providers.fake-transport=true`, `ai-studio.production.media.providers.fake-dispatch-enabled=true`를 사용한다. 실제 발송 스위치는 기본값 false다. 지정 스키마와 프로필 검사는 DB 연결 전에 수행한다. 보호 scratch는 작업공간과 별개인 32 GiB 이하 볼륨 조건을 유지한다.

## 검증 및 독립 재검수

- 브랜치 CI는 기존 검사 항목을 유지하고 push 대상에 `v2/05-fix`를 추가했다. 업그레이드 테스트 기대값을 고친 `87bfcbfd9e50740c4f69523524fd3bc4b6eac0b3`의 CI는 7/7 통과했다. [확인한 CI](https://github.com/Hjinsu/ai-studio/actions/runs/46439268293) · [브랜치 CI](https://github.com/Hjinsu/ai-studio/actions/workflows/ci.yml?query=branch%3Av2%2F05-fix)
- 모드 전환 IT는 동일 DB의 요청·operation에 새 어댑터와 새 lease를 제시했고, Real 어댑터의 submit·poll·retrieve가 각각 0회임을 단언한다. 별도 실제 JVM 재기동에서도 격리 MariaDB의 접수 Fake 작업을 사용했다. Fake로 기동한 JVM 종료 뒤 Real 설정의 JVM에서 `MEDIA_SUPPLIER_MODE_MISMATCH`가 기록되었고 operation ID·상태, job ID, FAKE 모드, 예약액이 동일했다. 실제 공급자 키는 사용하지 않았다.
- Windows 보호 실행기 테스트는 16 GiB 전용 scratch와 FFmpeg 9.1을 사용했다. 백엔드 단위 379건 가운데 377건 통과, 실패 0건. Linux 보호기 1건과 수동 E2E 도구 1건을 건너뛰었다. 그중 V2-05 보호 혼합 렌더 5/5, V2-04 렌더 2/2다.
- 후속 선별 실행에서 보호 렌더 5/5와 DB 접속 가드 10/10이 통과했다. 보호 렌더에는 카메라 흔들림·이동과 줌을 조합한 클립 및 줌만 적용한 클립을 별도로 넣었다. 격리 MariaDB 선별 통합 8/8은 `DatabaseUpgradeIT` 2건, `ContentUpgradeIT` 1건, `PlanningExecutionIT.reviewedWorkerPlanningHandsOffToNarration` 5건이다. V17 추가 뒤 어긋난 두 업그레이드 테스트의 migration 개수 기대값을 정정하고 재실행했다.
- 움직임 검사는 범위가 제한된 시각 증거다. 배경까지 크게 움직이거나 기준점이 적은 장면은 자동 승인 범위에서 제외된다. 사용자 연출 품질 인수는 별도다.
- M01의 마지막 RENDER 시도 이후 큐 승인, M02의 RESEARCH 신뢰 문서 운영 경계 및 L01의 3초·UNKNOWN 재확인 기한 추가 회귀는 비차단 후속으로 남겼다. BACKLOG와 실제 청구 대조·최대 청구 입증·최초 IFNOVA 영상 사용자 인수는 기존 승인 조건을 따른다.

## V2-05A 인수인계

`RealMediaProfile`의 `supplierMode`와 V2-05A의 언어·프롬프트 전략 필드를 함께 보존해야 한다. `ProductionRequestService`의 요청 생성 시 두 계약을 같은 프로필에 동결한다. `RealMediaWork`, `MediaFlow`, `ExecutionMapper`, `PlanningExecutionIT`의 변경 순서를 확인하고 V2-05A의 전략 불일치 HOLD가 모드 검사·기존 접수 job 복구보다 우회 경로를 만들지 않도록 검증한다. 두 브랜치의 CI push 대상은 모두 유지한다. V17과 충돌하는 migration 번호가 있으면 적용 여부를 확인한 뒤 후행 신규 migration 번호를 정한다. 제품과 전략 브랜치의 수정분은 별도 통합 검증과 사용자 승인 후 병합한다.
