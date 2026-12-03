# V2-05 Claude 작업 재개 인수인계

작성 2026-12-01 KST · Claude Code · 다음 작업 장소: 회사 PC

AGENTS.md, CLAUDE.md, 프로젝트 스킬 `ai-studio`를 그대로 적용한다. 이 문서만으로 재개할 수 있게 썼다. 대화 기록에 의존하지 않는다.

> **갱신(2026-12-01, 회사 PC)**: 독립 검수 결함 AP-R01~R03을 수정했다. 상태는 IMPLEMENTED · 재검수 대기다. 최신 상태와 다음 작업은 `STATE.md`의 "V2-05-AUDIO-PRECHECK-FIX"와 [수정 보고서](../reports/V2-05_AUDIO_PRECHECK_FIX_REPORT.md)를 따른다. 회사 PC의 외부 자료는 `%USERPROFILE%` 아래에 복원돼 있다. 운영용 음원 라이브러리는 `AI-Studio-Assetsudio-2026-12-company`다.

## 1. 현재 상태 요약

| 항목 | 상태 |
|---|---|
| V2-05 / V2-05A 구현 | **APPROVED**(Fake 기반). 제품 승인 SHA `v2/05-final` `b85e58e3015632ca26d0db98a9069cb5766221e8` |
| 실제 유료 운영 | **차단 유지.** 사전 검증 준비 단계 |
| 음원 사전 검증(승인된 최소 수정안) | **IMPLEMENTED · 독립 검수 대기**. 브랜치 `v2/05-audio-precheck`, 최종 SHA는 §2 |
| Gemini TTS 최대 청구 위험 | 미승인. `maximumChargeVerified=false` 유지 |
| 청구 대조 | fal은 집계 단위 대조 완료(초과 청구 없음). Gemini는 사용량만 일치하고 청구액은 미확인 |
| 비용 계산용 환율 | 1,851.3원/USD 이상 유지(세금·수수료 포함 규칙) |

**승인되지 않은 작업**(계속 금지): 실제 유료 API 호출, 운영 DB 변경, 실제 공급자 활성화(`real-dispatch-enabled`), 무인 Worker, YouTube 업로드, V2-06 착수, 기존 승인 브랜치로의 임의 병합.

## 2. 브랜치와 커밋

| 브랜치 | HEAD | 용도 |
|---|---|---|
| `v2/05-audio-precheck` | 코드 커밋 **`97f52b778eb5f5b959f5610a37f7bb2cb38cd546`**. 그 뒤에 CI push 대상 추가 커밋과 문서 커밋(이 문서 포함)이 이어진다. 원격 HEAD는 `git log origin/v2/05-audio-precheck -1`로 확인한다 | 음원 사전 검증 구현과 이 인수인계 문서. 기준 `v2/05-final` `f1e33f1` |
| `v2/05-final` | `f1e33f1` | 승인된 통합 제품과 승인·준비 문서. 음원 사전 검증은 아직 병합하지 않음 |
| `review/v2-05-final` | `87d5879` | Claude 독립 최종 확인 보고서(원본) |
| `v2/05-fix`, `v2/05a-fix`, `v2/05-product`, `v2/05-content-strategy` | 변경 없음 | 보존 |

## 3. 회사 PC에서 코드 받기(PowerShell)

```powershell
git clone https://github.com/Hjinsu/ai-studio.git ai-studio   # 이미 있으면 git fetch origin
cd ai-studio
git fetch origin
git worktree add ..\ai-studio-v2-05-audio-precheck v2/05-audio-precheck
cd ..\ai-studio-v2-05-audio-precheck
git log --oneline -3      # §2의 SHA와 일치하는지 확인
git status --short        # 비어 있어야 한다
```

- 준비물: JDK 21(Gradle toolchain), Node 24, MariaDB 11.8(임시 격리 인스턴스), FFmpeg 9.1(보호 렌더 테스트용)
- 프런트 의존성: `cd frontend; npm ci`

## 4. Git 밖 자료(이 PC에만 있음)

회사 PC에는 없다. 필요한 작업에서만 사용자가 복사한다. 비밀정보·원본 청구 자료는 Git에 넣지 않는다.

| 자료 | 이 PC 위치 | 필요한 작업 |
|---|---|---|
| V2-05 최종 E2E 증거(29개 파일, `SHA256SUMS.txt`) | `%USERPROFILE%\AI-Studio-V2-05-Acceptance` | 참고용. 재검증 불필요 |
| Spike 원장·청구 대조 도구 | `%USERPROFILE%\AI-Studio-V2-05-Spike`(`reconcile\reconcile.mjs`, `ledger-calls.csv`, 입력 템플릿, `fal-console-2026-11.csv`) | Gemini·카드 청구 자료 대조 |
| fal 원본 사용 CSV(키 식별자·이메일 포함, 공유 금지) | `%USERPROFILE%\Downloads\fal-ai-usage-2026-11-…csv` | 재대조할 때만 |
| V2-04 인수 fixture·폰트 | `%USERPROFILE%\Downloads\AI-Studio-V2-04-Acceptance\{fixtures,downloads\font}` | `ProductMediaIT`, 보호 렌더 테스트 |
| 보호 scratch 볼륨 | `S:`(16 GiB VHDX). 회사 PC는 [V2-04 절차](../reports/V2-04_PRODUCT_REPORT.md)로 별도 준비 | 보호 렌더 테스트 |

## 5. 테스트 환경변수(값은 기록하지 않음)

```powershell
$env:AI_STUDIO_IT_DB_HOST='127.0.0.1'; $env:AI_STUDIO_IT_DB_PORT='<임시 포트>'
$env:AI_STUDIO_IT_DB_USER='root';      $env:AI_STUDIO_IT_DB_PASSWORD='<임시 비밀번호>'
$env:AI_STUDIO_TEST_FFMPEG_DIR='<ffmpeg bin>'
$env:AI_STUDIO_TEST_FIXTURE_ROOT='<V2-04 인수 폴더>\fixtures'
$env:AI_STUDIO_TEST_FONT='<V2-04 인수 폴더>\downloads\font\NotoSansKR-Bold.otf'   # 시스템 폰트는 권리 검사에서 거부됨
$env:AI_STUDIO_TEST_PROTECTED_MEDIA='true'; $env:AI_STUDIO_TEST_MEDIA_SCRATCH='S:\s\<매번 새 폴더>'
```

- 임시 MariaDB 실행 방법은 [로컬 테스트 가이드](../guides/LOCAL_TEST_GUIDE.md) §2를 따른다. 작업 DB(3306)는 쓰지 않는다.
- 이전에 쓴 scratch 폴더를 재사용하면 FFmpeg가 `-17`(파일 존재) 오류를 낸다. 실행마다 새 폴더를 쓴다.

## 6. 마지막 완료 지점과 테스트 결과

**마지막 완료 지점**: 음원 사전 검증 구현 완료. 전체 회귀 통과, 커밋·푸시 완료. 남은 일은 CI 확인과 독립 검수다(§7).

| 검증 | 결과(이 PC, 2026-12-01) |
|---|---|
| 단위 | 397건, 실패 0, 건너뜀 2 |
| 통합(격리 MariaDB) | 310건, 실패 0, 건너뜀 1. `PlanningExecutionIT` 63건, V2-04 `ProductMediaIT` 20/20 |
| 보호 FFmpeg | `RealComposerFfmpegTest` 5/5, `ProductPipelineFfmpegTest` 2/2 |
| 프런트 | lint·typecheck 통과, Vitest 108/108 |
| bootJar, Gitleaks, diff | 통과 |

위 테스트는 코드가 바뀌지 않는 한 다시 실행하지 않는다. 회사 PC에서는 CI 결과만 확인하면 된다.

**이 세션의 이전 완료 작업**(모두 푸시됨):

- V2-05 수정 독립 재검수(`review/v2-05-fix` `91edae7`)
- V2-05A 2차 수정(`v2/05a-fix` `89ff134`)
- 최종 통합 독립 확인(`review/v2-05-final` `87d5879`)
- 승인 기록과 유료 운영 준비 문서·청구 대조(`v2/05-final` `8d869d8`·`ac8db7f`·`f1e33f1`)

## 7. 다음 작업(순서대로)

1. **CI 확인 완료**: `85aab92`(코드 `97f52b7` 포함)에서 run [46468844931](https://github.com/Hjinsu/ai-studio/actions/runs/46468844931)이 7/7 성공했다. 이후 커밋은 이 문서 갱신뿐이다. 다시 실행할 필요는 없고, 원격 HEAD의 CI 성공 여부만 확인한다.
2. **독립 검수 요청**: Codex 독립 검수 범위는 `f1e33f1..origin/v2/05-audio-precheck`(코드는 `97f52b7`)이고, 보고서는 [V2-05_AUDIO_PRECHECK_REPORT.md](../reports/V2-05_AUDIO_PRECHECK_REPORT.md)다. 결함이 나오면 Claude가 같은 브랜치에서 고친다.
3. **사용자 입력 대기 항목**(받으면 처리):
   - Gemini 결제 계정, 2026-11-27 TTS 청구액(크레딧 차감 전), 47원의 구성 → [청구 대조 보고서](../reports/V2-05_BILLING_RECONCILIATION.md) 갱신
   - fal 크레딧 $20 충전 시 카드 원화액·수수료·부가세 → 실효 환율 계산 후 환율 규칙 재검토(1,851.3원 미만으로 내리려면 근거 필요)
   - Gemini TTS 최대 청구 보장 근거 또는 사용자 위험 수용 결정
   - 운영용 음원 라이브러리(Codex 구축 중)를 [음원 가이드](../guides/AUDIO_LIBRARY_GUIDE.md) 형식으로 받으면 무과금으로 형식·해시·권리를 검증
4. **병합**: 사용자가 검수 결과를 승인하고 지시할 때만 `v2/05-final`로 병합한다. 직접 병합하지 않는다.

## 8. 참고 문서

- 승인 기록: `DECISIONS.md`의 "V2-05 / V2-05A 구현 최종 승인"
- [유료 운영 사전 검증 계획](../v2/V2-05_PAID_OPERATION_READINESS_PLAN.md), [준비 자료(첫 영상 사용자 작업 12단계)](../v2/V2-05_PAID_READINESS_PREP.md)
- [음원 사전 검증 제안(승인)](../v2/V2-05_AUDIO_PRECHECK_PROPOSAL.md), [구현 보고서](../reports/V2-05_AUDIO_PRECHECK_REPORT.md)
- [독립 최종 확인](../reviews/V2-05_FINAL_CLAUDE_REVIEW.md)
- 보고는 한국어로 쓴다. IFNOVA 영어 콘텐츠 프롬프트와 내레이션은 영어를 유지한다.
