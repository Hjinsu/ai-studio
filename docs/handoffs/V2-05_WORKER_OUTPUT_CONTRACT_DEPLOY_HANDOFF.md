# V2-05 Worker 출력 계약 승인 제품 집 PC 배포 인계 (Claude → Codex)

2026-12-01 KST · 작성 Claude Code · 상태: **배포 미수행**. Codex가 집 PC 운영 환경과 ACL 작업을 진행 중이므로, Claude는 실제 배포, 서버 중단·재시작, 외부 봉투 도구 교체를 하지 않았다.

## 1. 승인 기준

| 항목 | 값 |
|---|---|
| 승인 제품 커밋 | `254977c4fb154a6ec6c2e97fffc13597ce07bbd3` (`fix/v2-05-worker-output-review`, Codex 수정) |
| 최종 독립 검수 | `6f4aa73f3e1da048406ba3f3be4d8e36d50ad2ad` ([보고서](../reviews/V2-05_WORKER_OUTPUT_CONTRACT_FIX_FINAL_CLAUDE_REVIEW.md)) |
| 배포 브랜치 | `review/v2-05-worker-output-fix-final`. `6f4aa73` 이후 커밋은 승인 기록 문서뿐이다(아래 확인 명령) |
| 테스트 | Codex 표적 165/166 통과·1 건너뜀, Claude 표적 재실행 실패 0(검수 probe 포함 167건 중 1 건너뜀), 봉투 도구 테스트 통과 |
| CI | `254977c` 7/7 성공(사용자 제공 결과) |
| 현재 집 PC 운영 | `e53ca9c`. worktree `../ai-studio-home-ops`, 백엔드 127.0.0.1:18085, 관리자 화면 127.0.0.1:5174 |

`e53ca9c` → `254977c` 변경 범위: 다음 경로의 변경은 0건이다.
- `backend/src/main/resources/db`(migration)
- `frontend`, `gradle`, `infra`, 빌드 스크립트, `.env.example`

따라서 Flyway 작업과 프런트엔드 재빌드가 필요 없다. 백엔드 JAR만 교체한다.

## 2. 배포 전 확인

```powershell
# 기본 저장소 루트에서
git fetch origin
$Sha = git rev-parse origin/review/v2-05-worker-output-fix-final
git diff --stat 254977c4fb154a6ec6c2e97fffc13597ce07bbd3 $Sha -- backend frontend gradle infra build.gradle.kts settings.gradle.kts .env.example
# 출력이 비어 있어야 한다(승인 기록은 문서만 바꿨다).
```

- 운영 DB의 #1 상태를 읽기 전용으로 확인한다(`%USERPROFILE%\AI-Studio-Operations\tools\Test-AiStudioDbReadOnly.ps1 -Account App`). 확인할 값:
  - Flyway V18, 실패 0
  - #1 `RUNNING`, `DISCOVER SUCCEEDED`, `SELECT PENDING`
  - 평가 8건, `chosen_candidate_id` NULL
  - `spending_enabled=0`
  - 예약·원장·operation·job 0
- Codex의 ACL 작업이 백엔드 실행 계정의 다음 경로 접근에 영향을 주지 않았는지 확인한다: `worker`, `workspace`, 음원, `S:` scratch, `secrets` 읽기.

## 3. 배포 절차

```powershell
# 1) 승인 worktree 생성(기존 ../ai-studio-home-ops는 롤백용으로 보존)
git worktree add --detach ../ai-studio-home-wo $Sha
Set-Location ../ai-studio-home-wo
.\gradlew.bat :backend:bootJar
if ($LASTEXITCODE -ne 0) { throw 'Backend build failed' }

# 2) 현재 백엔드 종료(관리자 화면 5174는 유지 가능: 프런트엔드 코드 변경 없음)
Get-NetTCPConnection -LocalPort 18085 -State Listen | Select-Object LocalPort, OwningProcess
# 해당 PID가 승인 JAR(ai-studio-home-ops) 프로세스인지 확인한 뒤 종료한다.

# 3) 승인 제품으로 기동: 실행 스크립트의 worktree·기대 SHA 인자만 바꾼다.
& "$env:USERPROFILE\AI-Studio-Operations\tools\Start-AiStudioHomeBackend.ps1" `
    -Worktree (Resolve-Path ../ai-studio-home-wo).Path -ExpectedHead $Sha
```

`Start-AiStudioHomeBackend.ps1`가 실행 전에 확인·적용하는 것:
- 사전 확인: worktree HEAD = 기대 SHA, 작업 트리 깨끗함, 18085 비어 있음, Java 21(`%USERPROFILE%\.gradle\jdks\eclipse_adoptium-21-amd64-windows.2`)
- 키 제거: `GEMINI_API_KEY`·`FAL_KEY`·`ANTHROPIC_API_KEY`·`OPENAI_API_KEY`
- DB 연결: DPAPI 저장 계정으로 `AI_STUDIO_DB_*` 5개를 프로세스에만 설정한다.
- 실행 옵션: prod, `--spring.flyway.enabled=false`, 실행기 자동 시작 OFF, 실제·Fake 발송 OFF, Fake 전송 OFF

## 4. 배포 후 확인

- `http://127.0.0.1:18085/actuator/health` UP
- 5174를 거친 health UP, `/api/v1/auth/csrf` 200, 비인증 세션 조회 401
- 로그에 WARN/ERROR 없음
- #1 상태가 배포 전과 같음(2절 읽기 전용 확인 재실행)
- 관리자 화면에서 #1의 후보 8건과 미선택 상태를 확인한다. **선택하지 않는다.**

## 5. 외부 봉투 도구 교체

[절차서 §6](../guides/V2-05_FIRST_IFNOVA_WORKER_RUNBOOK.md)의 명령을 승인 worktree 루트에서 실행한다.

| 구분 | 경로 | SHA-256 |
|---|---|---|
| 현재 설치본(교체 대상, 정규화·엄격 UTF-8 없음) | `%USERPROFILE%\AI-Studio-Worker\worker-envelope.ps1` | `1ef4be6f29c60d354803832363625bfa384bffe1e547bad837ed1db1e51f2b0e` |
| 교체본 | `tools/worker/worker-envelope.ps1` | `2aff6bdf7bf9da859aafe0a62c4e7cc2b676ea0bc84daf9b0d57c4ee98ed9bdc` |

- 교체 후 설치본 SHA-256이 교체본과 같은지 확인한다.
- 백업 `.bak`과 기존 봉투(`1-1-1`, `2-2-2`)는 보존한다.
- `powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\worker\worker-envelope.test.ps1`로 시험한다. 이 시험은 운영 교환 폴더가 아니라 임시 폴더를 쓴다.

## 6. 요청 #1 보충 안내

- [보충 안내 README](../guides/worker-supplements/ifnova-request-1/README.md)의 SHA-256 대조 명령으로 3개 파일을 확인한다.
- 소재 선택, `worker run`, Claude·Codex 실행은 이 인계 범위 밖이며 사용자 결정 후 진행한다.

## 7. 롤백

1. 새 백엔드를 종료한다.
2. 기존 worktree로 다시 기동한다: `Start-AiStudioHomeBackend.ps1 -Worktree <../ai-studio-home-ops 절대경로> -ExpectedHead e53ca9c5fc1f665c9bfd759bcbb699987bde27f5`
3. 봉투 도구는 `.bak`으로 되돌린다.

DB 변경이 없으므로 DB 롤백은 없다.

## 8. 알려진 사항

- **Flyway 계정 접속 실패**: 저장된 Flyway 계정(`AI_STUDIO_DB_MIGRATION_*`)은 집 PC에서 접근 거부(1045)였다.
  - 이번 배포는 Flyway OFF이고 prod 검사기는 변수의 존재만 확인하므로 기동에는 영향이 없다.
  - 향후 migration 전에는 계정 정리가 필요하다(사용자 결정).
- **S: scratch**: `S:\s` 상위에 Authenticated Users 수정 권한이 상속되어 있다. scratch를 `S:\` 직하의 보호 폴더로 옮길지는 Codex의 ACL 작업과 함께 결정한다.
- **실행 위치**: 운영 스크립트와 자격 증명 파일은 Git 밖 `%USERPROFILE%\AI-Studio-Operations\tools`, `secrets`에 있다. 비밀번호 값은 어디에도 기록하지 않았다.
- **금지 작업**: 유료 호출, 공급자 활성화, 운영 DB 쓰기, 무인 Worker, 병합은 이 인계 범위에 없다.
