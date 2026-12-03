# V2-05 Worker 출력 스키마 수정: 집 PC 재개 인수인계

2026-12-01 KST · 작성 Claude Code (회사 PC 작업 종료 시점)

## 1. 한눈에 보기

| 항목 | 값 |
|---|---|
| 작업 ID | V2-05-WORKER-OUTPUT-CONTRACT |
| 상태 | **IMPLEMENTED**: 구현, 표적 테스트, CI 성공. Codex 독립 검수와 사용자 승인 전이다 |
| 브랜치 | `v2/05-worker-output-contract`(원격 푸시 완료) |
| 기준 | `review/v2-05-paid-policy-final` `e53ca9c`(운영 배포 기준) |
| 제품 수정 커밋 | `54cd9e174380fcfebeec333c578ece3d472450a9` |
| 최종 CI(제품 커밋) | run **46611355689**, **7/7 성공** |
| 이 인수인계 커밋 | 문서만 추가한다. 브랜치 최신 SHA는 `git log -1 origin/v2/05-worker-output-contract`로 확인한다 |
| 미커밋 변경 | **없음**. 작업 트리가 깨끗한 상태에서 이 문서만 커밋했다 |
| 운영 반영 | **안 함**. 운영 앱(`e53ca9c`)과 요청 #1은 그대로다 |

CI job별 결과(run 46611355689):

- Backend (Linux, unit + integration): 성공
- Backend (Windows, unit only): 성공
- Frontend (ubuntu-24.04): 성공
- Frontend (windows-2025): 성공
- Frontend E2E (Edge, windows-2025): 성공
- OpenAPI contract and generated types: 성공
- Secret scan (gitleaks): 성공

## 2. 완료와 미완료

**완료**:

- 원인 분석: 지시문에 스키마 이름만 있었다. 또 지시문의 두 문구가 서버와 모순됐다("키 순서 자유", "자막 요약").
- `WorkerOutputContract`(신규): 서버 결과 레코드에서 계약 문서와 경로별 구조 검사를 생성한다.
- 새 요청의 Worker 지시문 끝에 계약을 첨부했다(`worker-instructions-8+ifnova-strategy-1`). 단계 지시문 6개를 수정했다.
- 채택 전에 구조 검사를 한다. 기존 서버 검증은 완화하지 않았다.
- 봉투 도구 `worker-envelope.ps1`에 정규 JSON 변환을 넣었다(절차서 §6). 절차서 §7에 계약 요약을 추가했다.
- 표적 테스트: 163건 성공, 실패 0, 건너뜀 1. 봉투 도구와 서버 사이의 바이트 일치를 로컬에서 1회 확인했다.
- CI 7/7 성공. [수정 보고서](../reports/V2-05_WORKER_OUTPUT_CONTRACT_FIX_REPORT.md), `STATE.md`, `TASKS.md`를 갱신했다.

**미완료**(다음 담당 또는 사용자 결정):

1. Codex 독립 검수(§5)
2. 사용자 승인과 운영 배포 결정. 배포하지 않으면 운영 앱은 계속 예전 지시문으로 새 요청을 만든다.
3. 저장소 밖에 설치한 봉투 도구를 절차서 §6 본문으로 교체
4. 요청 #1 처리 방법 결정(§6)
5. 첫 제작 전에 RESEARCH용 서버 보유 검증 문서 준비(보고서 §4 관찰)
6. 브랜치 병합. 이번 작업 범위가 아니다.

## 3. 단계별 출력 계약 변경

**공통**:

- 결과 DTO와 출력 스키마 버전(`worker-output-1`)은 **바뀌지 않았다**. 서버가 받는 결과는 전과 같다. 이번에 바뀐 것은 다음 세 가지다.
  - 그 계약을 Worker에게 **정확히 알려 주는 것**
  - 어긋날 때 **경로 단위로 거부 사유를 알려 주는 것**
  - 정규 JSON을 **도구가 만들어 주는 것**
- 계약의 모든 키는 필수다. 값이 없을 수 있는 필드도 키를 쓰고 `null`을 넣는다. 계약 밖 필드는 넣지 않는다.
- 정수만 허용하고, enum은 표시된 대문자 값만 허용한다.
- 서버는 정규 JSON(모든 깊이의 키를 코드포인트 순 정렬, 문자열 밖 공백 없음)만 채택한다. 이 형식은 봉투 도구가 만든다.
- 거부 사유 형식: `WORKER_OUTPUT_SCHEMA <경로>: <문제>`. 예: `$.version: missing`

| 단계 | 지시문에 새로 명시된 내용 |
|---|---|
| DISCOVER | 최상위 `{version: 1, candidates}`. 후보 수는 `input.discovery.candidateCount`와 같다 |
| DISCOVER(후보) | 후보마다 `coreTopic`(≤120자), `centralQuestion`(≤200), `title`(≤100), `angle`(≤300), `outline`(2~5개, 각 ≤200), `rationale`(≤500)을 쓴다 |
| DISCOVER(근거·점수) | `evidencePlan`: 1~5개 `{sourceType(대문자 코드), searchQuestion}` **객체**. `assertions`: 0~5개 `{assertion, evidenceId(null 가능)}`, 없으면 `[]`. `suggestedScores`: 정수 6개와 각 범위 |
| RESEARCH | `{question, angle, investigations, claims, sources, limitations, scriptClaimIds}`. enum은 `kind`, `relation`, `origin`, `status` |
| RESEARCH(규칙) | null 허용 필드를 명시했다. `question`·`angle`은 입력 그대로 쓴다. VERIFIED는 서버 보유 문서(`documentHash`)를 인용한 RETRIEVED 출처만 허용한다. 인용문은 문서 본문과 일치해야 한다 |
| SCRIPT | `{language, segments, hookSegmentIds, estimatedDurationMs, timingRuleVersion, editorialIntent}`. `language`는 스냅샷 값, `timingRuleVersion`은 `speech-estimate-1` |
| SCRIPT(규칙) | segment는 1~30개, 길이는 서버 추정의 ±10%이고 35~65초, hook은 맨 앞 segment들이다 |
| SCENES | `{visualStyle, scenes, dynamicPlan}`. `narration`·`subtitleText`는 대본 낭독을 **그대로** 이어 붙인 문자열이다(지시문의 "요약" 문구를 고쳤다) |
| SCENES(dynamicPlan) | `dynamicPlan`은 필수다. `scenes`와 순서·id·segmentIds가 같다. 효과음 필드의 범위, enum, null 허용(`anchor.reference`, `durationMs`, `suggestedGainDb`, `mood`)을 명시했다 |

검수 지시(`review.md`): Codex 최종본도 같은 계약을 따른다. 초안이 계약을 어기면 최종본에서 고친다. Claude 초안과 Codex 검수는 같은 `requestScript`의 같은 계약 문서를 읽는다.

## 4. 테스트

**표적 테스트**(회사 PC, 2026-12-01):

```
./gradlew :backend:test --rerun --tests "com.aistudio.production.worker.*" --tests "com.aistudio.production.execution.WorkerStageAdoptionContractTest" --tests "com.aistudio.production.discovery.*" --tests "com.aistudio.production.stage.*"
```

- 결과: 15개 클래스, 163건 성공, 실패 0, 건너뜀 1(환경변수가 있을 때만 도는 E2E 작성 도구).
- 주요 신규 테스트:
  - `WorkerOutputContractTest`(24건): 거부된 DISCOVER 회귀, 4단계 정상 출력, 누락·자료형·중첩·enum·형식 거부, 계약 문서와 레코드 일치, IFNOVA 유지
  - `WorkerStageAdoptionContractTest`: 채택 전 거부, 적용 0
- 봉투 도구와 서버의 상호 운용은 커밋하지 않은 임시 검사로 1회 확인했다.
  - 초안(들여쓰기)과 검수본(BOM·CRLF) 모두 서버 `CanonicalJson`과 바이트가 같았다.
  - 경계 사례 4건이 일치했고, 거부 6건은 모두 종료 1이며 파일을 쓰지 않았다.
- CI: run 46611355689, 7/7 성공(§1). 전체 회귀는 CI가 수행했고 로컬에서는 반복하지 않았다.

## 5. Codex 독립 검수 범위

기준 커밋은 `54cd9e1`(제품)이다. 제품 코드는 읽기 전용으로 검토하고, 보고서는 `docs/reviews/`에 둔다.

1. **완화 여부**: `WorkerStageAdoption`에 추가한 `requireCanonical`이 기존에 거부되던 payload를 통과시키지 않는지 본다. 이후 `readCanonical`, `DiscoveryResponseValidator`, `PlanningReview`, 계보 검증이 그대로 실행되는지 본다.
2. **계약 정확성**:
   - `WorkerOutputContract`의 필수 키와 null 허용 판단을 본다. 레코드 컴포넌트, `@JsonInclude(NON_NULL)` 접근자, primitive가 기준이다.
   - 문서용 null 허용 목록과 단계별 주석이 의미 검증 규칙과 맞는지 본다. 특히 RESEARCH의 `investigations`, `sources`, `evidenceRefs`, 그리고 SCENES의 효과음 필드를 본다.
3. **동결 보장**: 기존 요청이 자기 동결 지시문을 계속 받는지 본다(`OUTPUT_SCHEMA` 불변, `WorkerInstructions.forSession`). 새 요청만 `-8` 지시문을 동결하는지도 본다.
4. **지시문 문구**: 단계 지시문 6개 수정이 IFNOVA 전략·마스터 프롬프트와 충돌하지 않는지, 남은 모순 문구가 없는지 본다.
5. **봉투 도구**(절차서 §6):
   - C# 정규화기가 Jackson과 같은 결과를 내는지 본다. 확인할 것은 이스케이프 규칙, 키 정렬, 정수, `-0`, 중복 키와 짝 없는 surrogate 거부다.
   - 기존 계약 8항목이 유지되는지, 파일이 ASCII 전용인지 본다.
6. **테스트 충분성**: 거부된 DISCOVER 재구성이 보고된 결함 4개를 대표하는지 본다. 4단계 정상·거부 사례가 충분한지 본다.
7. 범위 밖 관찰: RESEARCH 검증 문서 준비 필요성(보고서 §4)

## 6. IFNOVA 요청 #1과의 호환성

> 집 PC 독립 검수 이후 갱신. #1은 DISCOVER가 채택됐고 후보 평가 8건이 저장돼 있다. 아래 회사 PC의 DISCOVER 재시도 및 새 요청 권장은 현재 상태에 적용하지 않는다. [요청 #1의 SELECT 이후 절차](../guides/V2-05_FIRST_IFNOVA_WORKER_RUNBOOK.md#8-기존-ifnova-요청-1을-select부터-재개)를 따른다.

코드를 읽어 판단한 내용이다. 운영 DB와 운영 교환 폴더는 열람하지 않았다. 그래서 요청 #1의 실제 attempt 수와 파일 상태는 확인하지 않았다.

| 질문 | 판단 |
|---|---|
| 수정된 서버가 요청 #1을 계속 발행할 수 있나 | **예.** 요청 #1의 동결 지시문(`worker-instructions-6+ifnova-strategy-1`)과 출력 스키마(`worker-output-1`)가 그대로 유효하다. `WorkerInstructions.unavailable`가 차단하지 않는다 |
| 요청 #1이 새 계약 문서를 받나 | **아니오.** 동결 지시문은 바꾸지 않는다(이번 작업의 제약). 요청 #1은 계약이 없는 예전 지시문과 모순 문구를 계속 받는다 |
| 요청 #1에서 올바른 결과를 채택할 수 있나 | **예.** 결과 DTO와 서버 검증이 바뀌지 않았으므로, 계약대로 쓴 정규 JSON이면 현재 운영 앱(`e53ca9c`)에서도 수정된 앱에서도 채택된다 |
| 다시 시도할 수 있나 | 남은 attempt가 있으면 가능하다. 아래 표 참조 |

시도 횟수 규칙(`ProductionExecutor`):

| 규칙 | 내용 |
|---|---|
| attempt 증가 | `worker run`을 실행할 때마다 step attempt가 1 올라간다. 새 `jobId-attempt-epoch` 요청 파일이 발행된다 |
| 시간 초과 | 시간 초과(`TIMED_OUT`)도 1회로 센다 |
| 상한 | step당 최대 3회(`MAX_ATTEMPTS`) |
| 거부된 파일 | 이미 거부된 attempt의 파일은 다시 쓰이지 않는다. 증거로 남는다 |
| 소진 시 | 3회를 모두 쓰면 그 요청의 DISCOVER는 더 진행할 수 없다 |

**요청 #1을 이어서 사용할 수 있는가**:

- **기술적으로는 조건부로 가능하다.** 조건은 세 가지다.
  - DISCOVER attempt가 남아 있다(요청 상세 화면에서 확인한다).
  - 새 봉투 도구를 설치했다.
  - Claude와 Codex가 절차서 §7과 보고서의 계약 기준으로 출력을 맞춘다.
- 새 봉투 도구는 운영 앱을 다시 배포하지 않아도 현재 앱과 함께 쓸 수 있다. 봉투 형식은 바뀌지 않았다.
- **동결 원칙 위반 소지**: 이 방법은 요청 #1의 동결 지시문 밖에서 계약 정보를 덧붙여 Worker를 실행하는 것이다. "요청은 동결된 지시문만 받는다"는 원칙에서 벗어나므로 **사용자 결정**이 필요하다.
- **권장안**은 Codex 검수와 승인을 거쳐 수정을 배포한 뒤, **새 요청**으로 첫 제작을 시작하는 것이다.
  - 새 요청은 계약이 들어간 지시문을 동결한다.
  - Worker 단계는 사용자 구독 CLI로 실행되므로, 요청 #1의 DISCOVER 단계에서 공급자 지출은 없다.
  - 요청 #1의 취소나 보존은 사용자가 결정한다.

## 7. 집 PC에서 재개하는 명령

전제는 다음과 같다. 집 PC 경로는 예시이며 실제 위치에 맞춘다.

- 저장소가 이미 클론돼 있다.
- Git, GitHub CLI(`gh`), Java 21이 있다. Gradle 툴체인이 JDK 21을 자동으로 받을 수도 있다.

```powershell
# 1. 저장소 루트로 이동해 최신 원격 상태를 받는다
cd <집 PC의 ai-studio 저장소 루트>
git status
git fetch origin

# 2. 수정 브랜치용 작업 트리를 만든다(로컬에 같은 브랜치가 없을 때)
git worktree add --track -b v2/05-worker-output-contract ..\ai-studio-v2-05-worker-contract origin/v2/05-worker-output-contract
#    이미 로컬 브랜치가 있으면:
#    git worktree add ..\ai-studio-v2-05-worker-contract v2/05-worker-output-contract
#    cd ..\ai-studio-v2-05-worker-contract ; git pull --ff-only

# 3. 상태와 기준 커밋을 확인한다
cd ..\ai-studio-v2-05-worker-contract
git log --oneline -3          # 54cd9e1과 이 인수인계 커밋이 보여야 한다
git status                    # 깨끗해야 한다

# 4. CI 결과를 다시 확인한다
gh run view 46611355689 --json conclusion,jobs -q ".conclusion"
gh run list --branch v2/05-worker-output-contract --limit 3

# 5. (선택) 표적 테스트를 다시 실행한다. 유료 호출과 DB 접속이 없다
.\gradlew.bat :backend:test --rerun --tests "com.aistudio.production.worker.*" --tests "com.aistudio.production.execution.WorkerStageAdoptionContractTest" --tests "com.aistudio.production.discovery.*" --tests "com.aistudio.production.stage.*"
```

**다음에 할 일**: Codex 독립 검수를 배정한다(§5). 검수 결과를 받은 뒤 사용자가 배포와 요청 #1 처리를 결정한다(§6).

**금지 유지**: 운영 DB 변경, 유료 API 호출, 공급자 활성화, 무인 Worker 실행, 브랜치 병합, 승인 없는 배포.
