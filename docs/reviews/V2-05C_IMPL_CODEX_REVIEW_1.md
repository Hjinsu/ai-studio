# V2-05C-IMPL-RV1 독립 검증

2026-12-03 KST · Codex · `review/v2-05c-impl-codex-1`

- 기준 `4ed431eb04aedd06d50b3e7de803ec2967dad9fa`, 리뷰 HEAD `cd42deb902809b62e98e9cac40a59344b8383e9b`. 원격 구현 브랜치와 PR #9의 base·head가 각각 일치했다.
- 판정 **CHANGES REQUESTED**. 정상 fake 제작과 설계의 EditPlan 시간 사례는 통과했다. 종료 미확인 작업의 재실행을 막는 상태 전이와 EditPlan 범위 검증을 먼저 수정해야 한다. 승인된 설계 기준은 `c1501b0`의 §4와 §7-5를 사용했다. [PR #9](https://github.com/Hjinsu/ai-studio/pull/9)

## 발견 사항

### C-IMPL-RV-01 · HIGH · 종료 미확인 실행과 자동 진행 보류가 분리 커밋된다

- 위치: `LocalWorkerHub.java:78–84,207–235,309–344`, `LocalWorkerMapper.java:34–40,105–117`. §4-4의 종료 확인 전 자동 재실행 금지와 관련된다.
- 재시작 및 quiet 회수는 우선 실행을 `UNCONFIRMED`로 변경하고 별도 DB 호출에서 grant를 `PAUSED`로 바꾼다. 그 사이 프로세스가 종료되면 다음 기동에서 복구 쿼리는 `STARTING/RUNNING`만 찾고 후보 쿼리는 아직 `ACTIVE`인 grant를 허용한다. 기존 lease가 끝나면 종료 확인 없이 새 실행이 열릴 수 있다. 기본 재시도 상한 0도 이 경로를 막지 못한다. 실패 카운터는 이 경로에서 증가하지 않는다.
- 상태 전이에도 같은 문제가 있다. `ended`는 `STARTING → EXITED` CAS 성공 여부를 사용하지 않고 실패 처리를 호출한다. `submitted`도 아직 실행이 끝나지 않은 상태를 확정 실패로 보내고 lease를 놓는다. 실패 판정이 `STARTING`을 보류로 전환하지 않아 재시도 상한이 양수인 경우 다음 실행이 열린다. 제출과 Codex 시작 전제는 성공 exit가 아닌 `EXITED` 상태만 확인한다. 정상 순서의 연속 호출에서 단일 token과 CAS가 동작하는 시험은 이 부분 커밋·실행 중 상태를 재현하지 않는다.
- 근거: 정적 검증. 현재 범위에서 fake 실행 중복과 실행 이력 불일치가 발생할 수 있다. 최소 수정은 미확인 전이와 grant 보류를 한 트랜잭션에서 반영하고, 미해결 실행 자체도 claim에서 제외하는 것이다. 실패 카운터는 동일 run의 성공한 종결 전이에 귀속하고, 제출은 두 역할의 정상 종료를 요구한다. 커밋 경계 중단 후 재시작 및 순서가 맞지 않는 통지에서 새 실행과 중복 실패 카운트가 생기지 않는 회귀가 필요하다.

### C-IMPL-RV-02 · HIGH · 자식의 표준 입력이 막히면 실행 기한과 취소 확인이 작동하지 않는다

- 위치: `CliRunner.java:49–76,95–103`, `LocalWorkerMain.java:126–184`. §4의 실행 기한·종료 확인 경계다.
- **실제 재현.** 빌드된 내장 fake CLI의 `hang` 동작과 128 KiB의 테스트 입력을 사용했다. 설정된 기한은 500 ms였으며 4초 뒤에도 반환하지 않았다. 임시 재현 코드가 내장 fake 자식만 종료하고 정리했다. 기존 hang 테스트의 입력은 0바이트다.
- 동기 `stdin.write`가 끝나야 기한을 계산하고 취소를 확인한다. Worker의 갱신 스레드는 그동안 계속 작동할 수 있어 실행기가 작업을 회수하지 못한다. 종료 요청 뒤 유한 시간 내 종료됐는지도 `kill`이 반환값으로 확인하지 않으므로 실패를 확정하기 전에 실제 종료를 확인해야 한다.
- 최소 수정은 stdin 전송·프로세스 대기·출력 회수를 같은 실행 기한과 취소에 묶고, 종료 확인이 안 되면 확정 실패 대신 미확인 상태로 보내는 것이다. 이 결함은 Windows Job Object의 미구현과 별개다.

### C-IMPL-RV-03 · HIGH · EditPlan이 실제 클립·음원 범위 밖의 값을 승인한다

- 위치: `EditPlanValidator.java:45,98–100`, `EditTimeline.java:66–70,95–116`. §7-5 불변 규칙 2·6에 해당한다.
- **실제 재현.** 고정 150프레임을 쓰는 160프레임 클립에 대해 큰 양의 프레임 시작값을 줬을 때 검증 오류가 0건이었다. 24,000샘플 음원에서도 범위를 넘는 양의 오프셋과 짧은 사용 길이가 오류 0건으로 통과했고, 기준점 배치가 그 잘못된 오프셋을 그대로 반환했다.
- 끝 위치를 계산하는 `int`·`long` 덧셈이 넘치면 비교를 통과한다. 현재 렌더 영향은 없으며, 그대로 연결하면 범위 밖 절단·잘못된 오디오 배치·렌더 실패가 가능하다. 최소 수정은 시작과 길이를 각 상한으로 먼저 제한한 뒤 남은 길이와 비교하는 것이다. 순서가 동결된 샷은 검증기가 집합으로만 확인하므로, 적용 시 동결 입력 순서를 사용하는 것도 계약 시험에서 명시해야 한다.

### C-IMPL-RV-04 · MEDIUM · 인증 순번과 부작용 순서, lease 검사와 시작 허가가 각각 분리된다

- 위치: `LocalWorkerServer.java:132–160,166–209`, `LocalWorkerHub.java:195–205,225–266,291–299,327–332`. §4-2·§4-4를 검토했다.
- 정적 검증. 두 HTTP 스레드의 인증 단계에서 순번은 한 번씩 증가하지만 Hub 동작은 인증 잠금 밖에서 호출한다. 정상 클라이언트는 호출을 직렬화하나 앞 호출이 통신 기한을 넘겨 서버에 남으면 순번과 실제 전이 순서의 결합은 보장되지 않는다. 또한 grant와 현재 lease 검사, `AUTHORIZED → STARTING` 변경은 별도 SQL 호출이어서 요청 취소·lease 만료가 중간에 발생해도 시작 허가가 발행될 수 있다. `renew`는 조용한 기간이 이미 지난 token인지 검사하기 전에 갱신하고, quiet 회수는 감시 tick 및 claim에만 의존한다.
- 허가를 기록하는 트랜잭션에서 grant·취소·lease를 확인하고, 호출 순서와 token 만료를 전이 시점에 검사한다. 기존 교환의 DB 채택 fence는 이전 epoch 결과의 채택을 막는다. 이 방어는 자식 실행의 선행 허가까지 보호하지 않는다.

### C-IMPL-RV-05 · MEDIUM · 진행 가능하지 않은 요청이 자동 진행을 차단한다

- 위치: `LocalWorkerMapper.java:34–40`, `LocalWorkerHub.java:101–114,131–139`, `ProductionExecutor.java:218–227,878–889,937–948`. 정적 검증이다.
- 후보의 앞 20건은 grant·요청 상태·lease만 필터링한다. 첫 작업이 수동 선택 대기·사람 보류·미래 재시도·후속 미디어인 요청이 이 범위를 채우면 `sessions.open`은 이들을 건너뛰고 다음 poll에서도 같은 집합을 받는다. 한 PC에서 앞 요청들이 대기하는 동안 뒤의 정상 요청이 진행되지 않을 수 있다.
- 이미 선택한 수동 후보가 재평가에서 무효화되고 다른 후보가 남으면, 기존 SELECT는 정상적으로 재선택을 기다린다. Hub는 SELECT가 즉시 성공하지 않은 이 상태도 `WORKER_SELECT_INCOMPLETE`로 grant를 멈춘다. 현재 수동 선택을 다시 완료해도 grant가 자동 복귀하지 않는다. 일반 대기와 확정 실패를 분리하고 후보 탐색이 미진행 행에 갇히지 않게 해야 한다. 예정된 재개 UI를 전제로 정상 대기를 실패 처리할 이유는 없다.

## 확인한 계약

- 제작 생성은 요청·프로필 동결과 FAKE grant·4개 논리 작업을 같은 `LockRetryingTransactions` 블록에 쓴다. FAKE 공급자 `v2-media-3` 접수만 해당된다. 구현은 기본 OFF이고 런처가 받아들이는 모드는 FAKE다. 기존 요청을 소급 등록하는 V22 데이터 변경은 없다.
- Worker와 CLI 자식에 새 환경 허용 목록을 적용한다. argv는 런타임·교환 위치·fake 설정을 전달하고, 시작 비밀은 부모의 stdin 파이프를 통해 전달한다. 테스트는 CLI 자식에 DB/Provider 환경이 전달되지 않는 것을 확인했다. 상위 Worker에 대한 판정은 런처의 환경 구성 검토에 근거한다.
- 별도 루프백 리스너, 정확한 Host·Origin 검사, 일회 시작 비밀, 인스턴스별 HMAC, 본문·경로·순번·시각 바인딩을 확인했다. 기존 테스트는 서명 오류, 재생·순번 역행, 만료 시각, 타 인스턴스, Host·Origin을 거부했다. 실제 전이 시점 경합은 RV-04에 해당한다.
- 정상 경로는 실제 자식 프로세스로 DISCOVER·RESEARCH·SCRIPT·SCENES를 처리하며 SELECT는 기존 서버가 수행한다. SCRIPT 본문은 Claude 역할의 draft이고 Codex 역할은 같은 대본 해시와 조사 근거의 verdict만 돌려준다. 기존 채택 서비스가 승인·보류와 참조·명세를 검증한다. 나머지 단계의 fake 검수는 받은 초안을 반환하는 대역이다.
- EditPlan DTO는 프리셋과 승인 후보 ID만 표현하며 FFmpeg 인자·경로·자막·텍스트·오버레이 명령 필드는 없다. 미연결 교환의 JSON 진입점에서 미지 필드를 명시적으로 거부하는 동작은 검증 범위에 없다. 렌더 연결 시 DTO 검증을 반드시 먼저 적용해야 한다. 12개 시간 사례는 정수 프레임·샘플, 잘려 나간 행동, 홀수 전환 양쪽 약한 구간, 반복 사건, 음원 충격 위치와 앞·뒤 절단을 확인한다.
- 기존 V2-05B 예약·single dispatch·불명 격리·receipt·24시간 파일 복구를 처리하는 구현은 변경 범위에 없다. 관련 비용·파일 회귀를 실행했고 SCENES까지 provider operation이 0인 E2E 단언을 확인했다.

## Migration과 실행 결과

- V22는 새 자동화 테이블 세 개와 제한된 앱 권한을 추가한다. 기존 V1~V21 SQL과 원장 스키마는 동일하다. 새 MariaDB 11.8 격리 인스턴스(loopback 3349)에서 V22 신규 설치를 확인했다. 별도 임시 스키마에 V21까지 적용하고 V22 한 건만 적용해 Flyway 검증과 기존 `budget_control` 행 일치, 자동화 테이블 3개의 빈 초기 상태를 확인했다. 기존 통합 테스트는 이전 요청·콘텐츠·대본 revision과 검수·승인 이력 보존도 검증했다.
- JDK 21, `gradlew.bat :backend:test --tests '*CliRunnerTest' --tests '*LocalWorkerServerTest' --tests '*EditTimelineTest' --tests '*MigrationConventionTest' --tests '*WorkspaceMediaStoreTest'` **30/30 통과**. EditPlan 시간·검증 14, 루프백 5, 자식 실행 3, migration 규칙 5, 저장소 3건.
- `gradlew.bat :backend:integrationTest --tests '*LocalWorker*IT' --tests '*DatabaseBootstrapIT' --tests '*DatabaseUpgradeIT' --tests '*ContentUpgradeIT' --tests '*AttemptPipelineExecutionIT' --tests '*EffectAttemptIT' --tests '*ScriptApprovalIT' --no-build-cache` **66/66 통과**, 건너뜀 0. 실제 로컬 Worker 프로세스가 기획을 진행했고, FFmpeg를 사용하는 기존 미디어 경로에서 MP4 다운로드 해시와 FINAL 해시가 일치했다. 이 E2E는 백엔드에서 미디어 실행기를 직접 호출하고 FFmpeg 보호 경계 대신 테스트 대역을 쓴다. 실패 시험은 fake 실행 실패가 한 번 집계되고 기본 상한에서 재발송 없이 보류되는 것을 확인했다.
- 범위 검사와 stdin 기한 결함은 저장소 밖의 독립 재현으로 확인했다. 나머지 발견 사항은 소스와 SQL 상태 전이에 근거하며 실행 재현을 하지 않았다.

- 정확한 HEAD의 PR #9 CI는 Linux 백엔드, Windows 백엔드, Linux·Windows 프런트, Edge E2E, OpenAPI, gitleaks 7개 작업 성공이었다. 로컬 `git diff --check 4ed431e..cd42deb` 및 `gitleaks git --redact --log-opts=4ed431e..cd42deb` 통과. [CI 실행](https://github.com/Hjinsu/ai-studio/actions/runs/47043164820)
- 실제 유료 Provider·Claude/Codex 구독 CLI 호출 0건. 운영 DB 접속·migration·변경 0건. 제품 코드는 읽기 전용으로 검토했고 이 보고서만 변경했다.

## 후속 편집 구현에 대한 판정

EditPlan 적용 전 RV-03의 경계 검증을 수정한다. EDIT 교환을 현재 자동 Worker로 실행하려면 RV-01·02·04의 종료·기한·허가 계약을 먼저 수정하고, RV-05의 정상 대기와 작업 선택을 검증한다. 실제 렌더 연결, 행동 사건 추출·Foley, 자동 Worker 재개 화면·API, Windows Job Object, 실제 구독 CLI 활성화는 1단계의 알려진 미완료 범위로 유지한다.
