# V2-05B-IMPL-RV1 · 핵심 구현 독립 코드 리뷰

**CHANGES REQUIRED · CRITICAL 0 / HIGH 3 / MEDIUM 1 / LOW 0**

제품 `545765039fb8fe7b9364193d199ef6e9833fb222`, 기준 `c7a37afb3ccddbcc447cb677a5afab4f5b6165d0`. 보고서의 부모는 문서 HEAD `20e36b3139b2bb9eaa5b5c81bdd12a007974fa81`이며 `origin/feat/v2-05b-fake-core`가 이 문서 HEAD를 가리킴을 확인했다. 마지막 커밋의 변경은 DECISIONS/STATE/TASKS뿐이다. 후속 구현은 포함하지 않았다. 2026-12-02 KST.

## 결함 및 수정 필요 사항

### I-RV-01 · HIGH · 철회된 품질 재생성이 일반 미실행 재시도로 재발송될 수 있음

- **근거:** `EffectAttemptService.java:239–258, 313–347, 524–566, 574–579`, `AttemptMediaWork.java:190–211`. 승인된 ADR-093은 현재 품질 판정이 유효할 때만 품질 재생성을 허가한다.
- **재현 조건(정적):** P1 판정 탈락으로 품질 재생성 k2를 승인·예약한 뒤, 발송 허가 전에 정책을 P2로 바꾼다. `permit`은 k2를 `SUPERSEDED_BEFORE_DISPATCH` 및 NOT_EXECUTED로 종료한다. 하지만 실행 루프는 모든 NOT_EXECUTED를 적용한 뒤 `UNEXECUTED_RETRY`를 승인한다. 활성 미실행 재시도 여유가 있으면 k3가 된다. k3의 `valid`는 유형이 QUALITY_RETRY가 아니라는 이유로 P2의 현재 탈락 판정을 요구하지 않는다. k2의 발송은 막혔지만 같은 품질 재생성을 k3가 이어서 보낼 수 있다. 기존 수신 결과/예약을 다시 쓰는 이중 발송과는 다른 문제이며, 현재 fake 단계에서는 추가 fake 호출 및 원장 지출, 실제 공급자 배선 후에는 불필요한 유료 호출이 된다.
- **테스트 경계:** `EffectAttemptIT.aStaleVerdictRevisionOrPolicyStopsTheRetryBeforeReservationAndBeforeDispatch`와 정책 경쟁 테스트는 k2의 무발송과 예약 해제를 검사한다. k2 종결 영수증을 실제 호출 루프가 소비한 뒤의 k3는 검사하지 않는다. 추가 경로는 런타임 미재현이다.
- **수정:** 권한 만료/상위 변경에 따른 미발송 종결을 재시도 가능한 미실행과 구분한다. 무효가 된 품질 재생성은 현재 입력·판정으로 재계획 또는 보류한다. 최소 회귀는 유효 k2 예약→정책 변경→실행 루프→후속 발송 0과 정상 미실행 재시도 허용이다. **ADR-093 연결 완료 판정 전 필수.**

### I-RV-02 · HIGH · 비동기 검수 정책 변경 시 낡은 판정을 채택하거나 회수를 놓침

- **근거:** `AttemptMediaWork.java:165–185, 190–225`, `EffectAttemptService.java:152–186, 476–489`, 승인된 §27 세대 계약.
- **재현 조건(정적):** 검수 대상 키는 시작 시점의 정책 번호를 포함하지만 `recordVerdict`는 완료된 검수 operation의 정책을 받지 않고 현재 정책 및 reviewer를 다시 읽어 기록한다. 정책 변경이 이미 허가된 검수의 응답 전에 일어나면 P1 검수 결과가 P2 판정으로 기록돼 PASS가 후속 영상 요청을 열 수 있다. 반대로 P1 검수가 Accepted/UNKNOWN으로 대기한 뒤 재진입하면 P2 검수 키로 변경된다. 요청 전체 outstanding 검사로 P2 예약이 막혀도 P1 operation을 조회할 기회가 없다. 현재 `query`는 방금 실행한 키의 operation ID가 있을 때만 호출한다. 두 경로 모두 결과 파일 복구 구현을 요구하는 것이 아니라 현재 구현된 검수 조회 및 채택의 정책 귀속 문제다.
- **테스트 경계:** 기존 `AttemptPipelineExecutionIT`의 Accepted/UNKNOWN 재개는 같은 키, `EffectAttemptIT`의 정책 경쟁은 발송 허가 대상이다. 정책 변경을 사이에 둔 검수 응답·재개는 런타임 미재현이다.
- **수정:** 이미 발송된 검수는 동결 ID로 먼저 조회·정산·적용하고 현재 판정 승격은 당시 정책/리뷰어·revision과 현행 값이 일치할 때만 허용한다. P1 결과는 P1 증거로 보존한다. 동기 응답과 비동기 재진입 두 경우에 P2 오채택 0, P1의 새 발송 0, 정산 회수 가능을 테스트한다. **다음 검수 및 실행기 통합 전 필수.**

### I-RV-03 · HIGH · 이전 대본 판정이 동일 본문의 새 revision에 귀속될 수 있음

- **근거:** `ScriptApprovalService.java:43–67, 77–112`, `ScriptApprovalMapper.java:34–36`, `ScriptVerdict.java`, ADR-094. 제출은 바로 직전과 같은 해시를 재생 처리하지만 더 이전과 같은 본문으로 돌아가는 것은 가능하다. 판정에는 revision ID가 없고 조회가 본문·근거 해시 일치 행 중 최신을 선택한다.
- **재현 조건(정적):** 동일 RESEARCH 근거 아래 r1(A)·r2(B)가 각각 수정 판정 뒤 r3(A)를 제출한다. 아직 결론이 없던 별도 r1 검수의 늦은 PASS를 현재 합법 lease로 재수신하면 `reviewed`가 r3를 반환하고 r3의 별도 검수 없이 승인할 수 있다. 동일 lease 안에서 늦은 응답이 와도 hash 쌍은 같다. reviewer/policy는 출력 값의 비어 있음/길이만 확인하므로 승인된 검수 컨텍스트를 고정하는 경계가 이 서비스에 없다. 이 문제는 신규 외부 Worker가 이미 붙었다는 주장이 아니라, 호출할 승인 서비스의 현재 계약 결함이다.
- **테스트 경계:** `ScriptApprovalIT`의 늦은 판정, 다른 해시와 stale lease 검사는 관계가 다른 입력을 확인한다. A→B→A에서 원래 검수 요청의 revision을 확인하지 않는다. 런타임 미재현이다.
- **수정:** 판정을 서버가 발행한 정확한 revision/교환과 동결 검수 정책·reviewer에 결합한 뒤 적용한다. 이전 판정은 자기 revision에만 기록한다. A→B→A와 잘못된 정책/리뷰어를 회귀시킨다. **SCRIPT Worker 연결 전 필수.**

### I-RV-04 · MEDIUM · 짧은 샷 병합에서 필수 행동이 사라질 수 있음

- **근거:** `ProductionSpec.java:25–28`는 캐릭터별 action을 저장한다. `ShotTimeline.java:225–233`은 유지되는 샷에 필수 요소가 없으면 보류하지만 `AttemptMediaWork.java:265–271`은 캐릭터 ID와 썸네일만 전달한다. §26-0은 제거될 샷의 필수 행동을 보존하거나 재명세하도록 한다.
- **재현 조건(정적):** 짧은 샷의 NOVA가 물건을 떨어뜨리고 바로 다음 샷에서 같은 NOVA가 이를 바라보는 명세는 캐릭터 ID가 같으므로 병합된다. 생성 호출은 유지되는 샷 ID만으로 프롬프트를 찾는다. 그 결과 승인된 행동이 사라진 파생 계획으로 비용 예약/영상 생성이 진행될 수 있다. 런타임 미재현.
- **수정:** 이미 구조화된 행동을 병합의 필수 요소에 반영하거나 구별되는 행동이 있으면 재명세한다. 일반 프롬프트 유사도를 새로 도입할 필요는 없다. 타임라인 단위 검증에 이어 명세→실행 어댑터의 한 사례를 추가한다.

## 확인한 구현과 범위

- 요청·step·lease 및 현행 가용 예산을 통과한 뒤 DB에서 단일 permit을 선커밋하고 공급자 호출은 트랜잭션 밖에서 한다. 신규 operation의 UNKNOWN은 발송 및 basis를 별도로 검사한다. 신규 경로의 기존 reconciliation 오용 차단, 승인 근거 UNIQUE 및 누적 횟수, V19/V20의 구버전 식별 및 운영 권한 SQL을 점검했다. 정상 동일 operation의 이중 POST를 입증하는 경로는 발견하지 않았다.
- `AttemptMediaWork`는 정확한 승인 대본 해시와 승인된 참조 이미지 명세를 검사한다. PCM 절대 프레임·5/10초 버킷·1프레임 부족 시 보류는 새 프로필 경계에 있다. 기본 접수 OFF, 제품 내 `AttemptStageWork` 런타임 빈과 실제 공급자 연결 없음. 통합 테스트는 전용 fixture 빈과 가짜 공급자를 사용하므로 이 커밋을 실행 가능한 실운영 파이프라인으로 해석할 수 없다.
- 미완성 Worker, 24시간 파일 복구, 렌더/QC 연결, 해제 UI, 롤백, V2-05C, LEGACY 자체는 발견 건수에서 제외했다. **독립 작업은 계속할 수 있으나** 위 HIGH를 사용하는 통합 경계는 수정과 재검증 뒤 계속한다. 실제 유료 시험·운영 승인으로 해석하지 않는다.

## 실행한 테스트

- `gradlew.bat --no-build-cache :backend:test :backend:integrationTest` 종료 코드 0. 격리된 임시 MariaDB 11.8.2에서 통합 테스트 345건 중 337건 성공, 8건 건너뜀, 실패 0건. `EffectAttemptIT` 19건, `AttemptPipelineExecutionIT` 9건, `ScriptApprovalIT` 5건, `AttemptPipelineRequestIT` 4건, `DatabaseUpgradeIT` 2건 모두 성공. 이 실행에서 전체 단위 테스트 작업은 최신 상태로 처리되었다.
- `gradlew.bat --no-build-cache :backend:test --tests '*ProductionSpecTest' --tests '*ShotTimelineTest' --tests '*MigrationConventionTest'` 재실행 27건 성공. 발견 사항 4건은 코드 경로로 확인했으며 별도 재현 테스트는 실행하지 않았다.
- `git diff --check c7a37af..20e36b3` 통과.
