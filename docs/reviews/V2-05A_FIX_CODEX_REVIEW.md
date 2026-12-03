# V2-05A 수정본 독립 재검수

2026-11-30 KST · **HOLD · 구현 승인 보류**

검수 브랜치 `v2/05a-fix`, 대상 `5734708dcbeb26d5fb79c878cfe8999aaf02a13e`, 범위 `8d0083d..5734708`. 착수 시 로컬·원격 HEAD가 일치했고 worktree는 깨끗했다. 통합 상대는 `v2/05-fix`의 `2bf0efa29825fe4a94986ada3cf8e7ee90827b95`다. [기존 검수](V2-05A_CODEX_REVIEW.md) · [수정 보고서](../reports/V2-05A_FIX_REPORT.md)

| 기존 결함 | 판정 | 근거 |
| --- | --- | --- |
| A-H01 · IFNOVA en-US | **OPEN · HIGH** | 채널 생성·설정 개정·언어 변경과 v2-media-2 요청에서는 서버 검증이 동작한다. 같은 채널의 기존 제작 경로는 요청 단계에서 언어·형식 검증을 건너뛴다. |
| A-H02 · 최종 지시문 동결 | **CLOSED** | 최종 Worker 지시문 원문·버전·SHA-256에 스키마 지시와 공통·전문 검수 지침이 포함된다. 불변 프로필에 TTS 일반·훅 스타일을 저장하고 같은 원문을 사용한다. 현재 검증기와의 호환을 확인했다. 미지원 동결 버전의 TTS 동작은 A-H03에 기록했다. |
| A-H03 · 발송 전 검증과 복구 | **OPEN · HIGH** | Worker 검증은 lease·epoch·시도 변경 전 수행된다. 신규 TTS의 구형 전략 불일치는 시도·예약 없이 대기하지만, 미지원 동결 버전과 TTS 시작 직후 중단 경로에 공백이 남는다. |
| A-M01 · DISCOVER 언어 | **CLOSED** | 한국어 Shorts 고정 요구를 `input.discovery.language` 기준으로 바꿨다. 발행 지시문과 단위 테스트를 확인했다. |
| A-M02 · 운영 채널·숏폼 경계 | **OPEN · MEDIUM** | 운영 채널 설정 문서와 전략 채널 기본 형식 검증은 추가됐다. 기존 요청 생성 경로를 통한 LONGFORM 요청을 재현했다. A-H01 서버 경계 수정으로 함께 닫을 수 있다. |
| A-L01 · 스킬 테스트 우선순위 | **CLOSED** | 안전 경계 수정 뒤 영향 범위 재실행과 AGENTS.md 우선 적용을 명시했다. |
| BACKLOG | 유지 | 영어 음성·연출 사용자 인수, 참고 전략의 실제 성과, 유아 채널. |

## 출시 차단 재현

- **A-H01 / A-M02 · 전략 채널의 기존 제작 경로 우회.** `ChannelService.java:58,107–118,220`은 전략 채널 저장을 검증한다. 그러나 `ProductionRequestService.java:148–179`에서 요청 정책을 `if (real)` 안에서만 적용한다. 격리 MariaDB에서 en-US 전략 채널에 LONGFORM 한도 정책을 부여하고 `pipelineVersion`을 생략해 `v2-fixed-1` 요청 생성이 성공함을 확인했다. 채널 언어가 DB에서 ko-KR로 어긋난 상태에서 v2-media-2는 422를 반환했지만, 기존 SHORTS 요청은 생성됐고 DISCOVER 언어가 ko-KR였다. 기존 IT는 채널 저장 거부와 v2-media-2의 422만 검증한다. 신규 요청의 공통 경계에서 전략 채널의 언어·형식을 확인하고, 기존 요청 멱등 재생과 전략 없는 타 채널을 보존해야 한다.
- **A-H03 · 미지원 동결 버전의 신규 TTS 발송.** `MediaFlow.java:70–82`는 `prompts()!=null`이면 동결 버전 지원 여부와 무관하게 통과한다. `RealItemInputs.java:36–40`은 그 스타일을 그대로 소비한다. SCENES 채택 이후 기존 동결 스키마와 같은 JSON 형태로 `schema=2`인 불변 프로필을 격리 DB에 준비했다. Worker 검사는 `WORKER_INSTRUCTIONS_UNSUPPORTED`를 반환했지만, 실행기에서 TTS 시도 1회, 모의 공급자 operation 1건, TTS 성공을 재현했다. 기존 테스트는 Worker의 미지원 사유와 구형 전략 해시 변경만 다룬다. 신규 TTS 입력 생성 전에 해당 스냅샷 형식의 지원을 검증해야 한다. 이미 접수된 작업 조회·정산에는 이 검사를 소급하지 않는다.
- **A-H03 · TTS 시작 직후 중단한 요청의 복구 분류.** `ProductionExecutor.java:388–412`는 신규 실행에서만 사전 검증하고, 시작과 동결은 분리돼 있다. 시작 직후 프로세스가 종료돼 RUNNING이지만 item·operation이 없고 그 사이 구형 전략이 달라지면, 복구가 사전 검증을 생략한다. `MediaFlow.freeze`가 입력을 다시 만들다 구형 전략 불일치를 내면 기존 일반 예외의 `MEDIA_INTERRUPTED` 및 `RECOVERY_REQUIRED`로 처리된다. 정적 확인이며 기존 IT는 중단 없이 PENDING에서 시작한다. 복구 여부 대신 영속화한 동결 item·발송 여부를 기준으로 사전 검증 적용을 결정하고, 기존 시도 수를 보존해야 한다.

## 통합 시 주의사항

`git merge-tree --write-tree --name-only 2bf0efa 5734708`의 읽기 전용 사전 비교에서 `.github/workflows/ci.yml`, `ProductionRequestService.java`, `RealMediaProfile.java` 세 파일의 내용 충돌을 확인했다. 실제 merge나 브랜치 이동은 수행하지 않았다. CI push 대상 두 브랜치를 보존하고, 요청 생성과 `withPrompts`가 같은 불변 프로필에 `supplierMode`, 전략 버전·해시, `FrozenPrompts`를 모두 유지하도록 해결해야 한다.

- `ProductionExecutor.open`의 Worker 검증은 `claimLocked` 및 단계 시도 증가 전에 유지한다. `runMediaStage`의 신규 TTS 검사는 `start`, 동결, 비용 예약 앞에 둔다. `ExecutionMapper.deferStep`은 PENDING·RETRY_WAIT에 한정돼 있어, 이전 RUNNING 중단 케이스에는 별도 조건과 fencing 검증이 필요하다.
- `MediaFlow`의 취소 시 `recoverCosts(context, realMedia)`와 모드 불일치 차단 경로는 사전 비교 트리에 모두 보존됐다. 알려진 operation에는 원래 바인딩과 원장 값을 사용하고, 전략 불일치를 이유로 조회·정산을 막거나 새로 발송하지 않게 한다. V2-05A 단독 브랜치의 접수 작업 테스트는 V2-05의 새 모드 귀속과 취소 조회 조합을 검증하지 않는다.
- `PlanningExecutionIT`는 텍스트 충돌이 없었지만 동결 프로필을 복제하거나 교체하는 헬퍼가 `supplierMode`를 보존하도록 조정해야 한다. 통합 후보에서 신규 TTS 미지원·시작 직후 중단, 동결 완료 미발송, 원래 모드의 접수 작업에 대한 전략 변경·취소·견적 만료, Fake→Real 전환 0회 발송·조회, 기존 원장·자산 보존을 검증한다.
- 기존 프로필에는 동결 프롬프트 또는 공급자 모드가 없을 수 있다. 허용 여부를 설정값으로 추정하지 않고 Worker 대기 또는 운영 증거 기반 정산을 유지한다. 현재 스키마는 정합하지만 `worker-output-1`은 검증기와 자동으로 연동되는 값이 아니다. 출력 검증 계약 변경 시 버전을 갱신하고 이전 요청의 대기를 검증한다.

## 검증 근거

- 대상 SHA의 GitHub CI **7/7** 성공. 원본 SHA 스냅샷에서 `FrozenPromptsTest` 5건, `ContentStrategyPromptTest` 5건, `UserWorkerFlowTest` 6건 통과. 임시 스냅샷의 격리 MariaDB 재현 2건에서 위 실제 동작을 단언했다. diff 및 Gitleaks 통과. 전체 회귀는 이번 세션에서 반복하지 않았다. [대상 SHA CI](https://github.com/Hjinsu/ai-studio/actions/runs/46441000916)
- MASTER PROMPT 번들은 변경되지 않았으며, 사용자 원본과 줄바꿈 정규화 후 본문 11,122자가 일치했다. 보존된 앱 Fake 요청 11의 발행 원문 4건 SHA-256, 고정 단계 11건 성공, 예약 0원·인식 733.332600원, 자막 0건 및 MP4 해시를 대조했다. 영어 음성 품질이나 두 수정 브랜치의 통합 E2E는 이 증빙의 범위 밖이다.
- 실제 공급자·운영 DB·무인 Worker·업로드 없이 검수했다. 수정 커밋과 최신 CI를 기준으로 OPEN 항목을 다시 확인한 뒤 통합 승인을 판단한다. 실청구 대조, 최대 청구 근거, 최초 영어 IFNOVA 영상 사용자 인수는 별도 운영 승인 조건이다.
