# V2-05 Worker 출력 계약 독립 검수 후속 수정

2026-12-01 KST · Codex · V2-05-WORKER-OUTPUT-CONTRACT · IMPLEMENTED

수정 브랜치는 `fix/v2-05-worker-output-review`, 기준은 `da5bd16e29ddda38465ae9b6204e1413fb9fc7de`다. 기존 승인 제품 기준은 `e53ca9c`다. 운영 복원과 분리한 worktree에서 작업했다.

## 수정 결과

| 검수 항목 | 반영 내용 |
| --- | --- |
| WO-R01 · 중간 | DTO 구조에서 경로를 파생하고, 구조 검사와 계약 문서에서 같은 필드·배열 원소 null 목록을 사용한다. 기존 서버가 받아들인 RESEARCH 조사 배열의 null 원소와 근거가 없는 미검증 단서의 null 제목·인용 등을 보존한다. 키 생략과 필수값 null은 거부한다. 검증된 출처·인용, 가설의 불확실성, 효과음 anchor 등 조건에 따라 달라지는 필수값은 기존 DTO 생성자와 서버 검수가 계속 적용한다. |
| WO-R02 · 중간 | 봉투 도구를 `tools/worker/worker-envelope.ps1`으로 옮겨 운영 설치 원본과 테스트 대상을 일치시켰다. 요청·payload·초안에 엄격한 UTF-8 디코딩을 적용하고 UTF-8 BOM을 허용한다. 잘못된 바이트는 대체 문자·봉투·해시를 만들기 전에 거부한다. 정규화와 계보 형식은 이전과 같다. |
| WO-R03 · 낮음 | SCRIPT의 35~65초 범위를 서버 낭독 추정값에 적용하고, 제출값은 서버 추정 대비 ±10%라는 점을 명시했다. SCENES는 SEGMENT·SCREEN_EVENT의 `anchor.reference`에 비어 있지 않은 문자열이 필요하며, 다른 유형은 문자열과 null을 허용한다. |

새 계약 설명을 `worker-output-contract-2`로 구분한다. 새로 동결하는 지시문은 기본 9, 크리에이티브 및 IFNOVA 10이다. 저장된 `worker-output-1` 계약 버전과 기존 동결본을 읽는 경로는 동일하다. 요청 #1의 구버전 지시문·해시, 기존 DISCOVER 결과와 후보 평가 8건에 변경을 가하는 작업은 수행하지 않았다.

## 검증

- Windows 표적 단위·회귀 테스트 및 `bootJar` 성공. `gradlew.bat :backend:test --rerun --tests "com.aistudio.production.worker.*" --tests "com.aistudio.production.execution.WorkerStageAdoptionContractTest" --tests "com.aistudio.production.discovery.*" --tests "com.aistudio.production.stage.*" :backend:bootJar`. JUnit XML 기준 166건 중 165건 통과, 실패·오류 0건, 환경변수 조건의 도구 1건 건너뜀.
- `powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\worker\worker-envelope.test.ps1` 성공. 임시 폴더에서 요청·초안·payload의 잘못된 바이트와 UTF-16을 거부하고, 거부 시 결과·임시 파일·해시 출력이 없는지 확인했다. 정상 UTF-8, UTF-8 BOM, 비ASCII 문자·키 정렬·정수 정규화, 봉투 본문 해시, 다른 epoch 거부와 올바른 초안 계보를 확인했다.
- `git diff --check` 및 변경 커밋 비밀정보 검사. Windows CI에 봉투 테스트를 추가했다. [수정 브랜치 CI 기록](https://github.com/Hjinsu/ai-studio/actions/workflows/ci.yml?query=branch%3Afix%2Fv2-05-worker-output-review).
- 집 PC 운영 DB와 운영 교환 파일은 접근하지 않았다. Flyway 적용 상태를 변경하지 않았고 새 migration은 없다. 운영 실행 및 집 PC 운영 경로의 실제 재개는 미검증이다.

## 인수인계

[Worker 운영 절차서](../guides/V2-05_FIRST_IFNOVA_WORKER_RUNBOOK.md) §6에 외부 도구 백업·복사·SHA-256 대조를, §8에 #1의 SELECT와 이후 단계별 Worker 실행·계보·중단 조건을 기록했다. 요청 #1은 기존 승인 JAR로 저장된 후보를 계속 사용할 수 있다. 운영 담당자가 복원을 확인하고 사용자가 소재를 결정한 뒤 SELECT를 진행한다. RESEARCH 전에는 서버 보유 검증 원문과 권한을 준비한다. 동결 지시문 밖의 계약 안내를 Worker에 제공하는 실행은 사용자 결정이 필요하다.

수정본 배포·운영 도구 교체·소재 선택·운영 DB 작업·실제 Worker 또는 공급자 호출·병합은 이번 작업에서 수행하지 않았다. 다음 작업은 수정 결과 확인과 운영 적용 여부 결정이다. 공통 상태 파일 반영은 통합 담당자에게 넘긴다.
