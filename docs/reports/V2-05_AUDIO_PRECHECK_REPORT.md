# V2-05 유료 발송 전 필수 음원 사전 검증 구현 보고서

**IMPLEMENTED · 독립 검수 대기** · 2026-12-01 KST · 담당 Claude Code

> Codex 독립 검수(`7b125c7`)의 AP-R01~R03을 반영했다. §1의 "동결 item이 있으면 건너뜀"은 "operation이 없는 item의 예약 직전 검사"로 바뀌었다. 최신 동작은 [수정 보고서](V2-05_AUDIO_PRECHECK_FIX_REPORT.md)를 따른다.

| 항목 | 값 |
|---|---|
| 브랜치 | `v2/05-audio-precheck`(별도 worktree) |
| 기준 | `v2/05-final` `f1e33f1`(제품 승인 SHA `b85e58e` 이후 문서 커밋만 있음) |
| 승인 근거 | [제안서](../v2/V2-05_AUDIO_PRECHECK_PROPOSAL.md)의 최소 수정안, 사용자 승인 2026-12-01 |

**하지 않은 것**:

- 기존 승인 브랜치(`v2/05-final` 등)에 병합하지 않았다.
- 새 테이블, migration, OpenAPI, 범용 프레임워크를 추가하지 않았다.
- `library.json` 스키마와 `AudioLibrary` 검증 규칙을 바꾸지 않았다. Codex가 구축 중인 운영 라이브러리 형식과 충돌하지 않는다.
- 실제 유료 API, 운영 DB 변경, 공급자 활성화, 무인 Worker, 업로드, V2-06 착수는 없다.

## 1. 동작

| 시점 | 확인 | 실패 시 |
|---|---|---|
| SCENES 채택 뒤 첫 유료 TTS 발송 전(유료 item·operation 없음) | 라이브러리 스키마·형식, 상업 이용·게시·편집 권리(`AudioLibrary.load`), 모든 CRITICAL 소리 사건의 후보 음원, 태그 일치, 선택된 음원의 파일 크기·SHA-256 | `deferStep`으로 `RETRY_WAIT`. 시도·lease 유지·예약·발송 0 |
| TTS 실측 뒤 첫 유료 IMAGE(이미지·I2V) 발송 전 | 같은 검사를 다시 실행한다(TTS 이후 라이브러리 변경 대비) | 같음 |
| RENDER | 기존 검증을 그대로 유지한다 | 기존과 같음 |

**대기 사유 코드**:

| 코드 | 의미 |
|---|---|
| `MEDIA_AUDIO_CRITICAL_MISSING` | CRITICAL 사건에 맞는 음원 없음(범주·태그·최소 길이·영상 내 중복 금지) |
| `MEDIA_AUDIO_UNAVAILABLE` | 라이브러리 경로 없음 또는 형식 오류 |
| `MEDIA_AUDIO_RIGHTS` | 권리 미확인 |
| `MEDIA_AUDIO_INTEGRITY` | 파일 해시 불일치 |

- 화면 문구 4개를 추가했다.
- 실행 순서: 공급자 모드 검사 → TTS 동결 프롬프트 검사 → **음원 검사** → `start` → `freeze` → 비용 예약·발송. 기존 두 검사의 결과와 순서는 그대로다.
- **복구**: 라이브러리를 보완하면 재확인 시각 이후 같은 요청이 그대로 재개된다. 취소는 사전 검사를 거치지 않는다.
- **기존 작업**: 이미 동결·발송된 유료 item이나 operation이 있는 단계는 검사하지 않는다. 접수된 공급자 작업의 조회·정산·취소 정산은 음원 상태와 무관하다.

## 2. 기존 음원 선택 계약과의 호환성

`AudioReadiness`는 RENDER의 `CueSheet.resolve` 선택 규칙을 그대로 따른다.

- 장면·사건 순서
- BGM·AMBIENCE 외에는 태그 1개 이상 일치
- 효과음은 min(사건 길이 또는 기본 길이, 400ms) 이상이거나 `loopable`
- 영상 안에서 같은 효과음은 재사용하지 않음(BGM 제외)
- 채널 최근 사용 집합은 빈 집합(RENDER와 같음)
- 일반 사건의 음원이 없으면 생략하고 차단하지 않음
- 선택된 음원은 모두 RENDER처럼 파일을 다시 읽어 검증함

**판정 차이**: RENDER에서 화면 사건 앵커가 확정되지 않은 사건은 처음에는 음원을 소비하지 않는다. 사전 검사는 모든 사건의 앵커가 확정된다고 가정하므로, 같은 범주 음원이 아주 적으면 RENDER보다 보수적으로 막을 수 있다. 반대로 RENDER가 막을 상황을 놓치지는 않는다.

**길이 검증**: TTS 실측 뒤 장면 길이가 정해져도 현재 계약에서는 후보 자격이 바뀌지 않는다. 그 이유는 다음과 같다.

- 길이를 쓰는 곳은 BGM·AMBIENCE 기본 길이뿐이고, 배경음에는 최소 길이 조건이 없다.
- 효과음의 최소 길이는 SCENES의 사건 길이 또는 고정 기본값에서 나온다.

따라서 IMAGE 전 검사는 같은 길이 규칙을 다시 적용하는 방식으로 구현했다. 장면 길이를 바꿔도 결과가 같다는 점을 단위 테스트로 고정했다. 장면 길이에 따른 새 제한(예: 비반복 BGM ≥ 장면 길이)은 기존 계약에 없으므로 추가하지 않았다.

## 3. 변경 파일

| 파일 | 내용 |
|---|---|
| `media/product/AudioReadiness.java`(신규, 약 70줄) | 판정 함수 |
| `media/product/RealMediaWork.java` | `audioUnavailable(requestId)`: 채택된 SCENES와 기존 `audioLibrary()` 사용 |
| `execution/MediaFlow.java` | `audioUnavailableBeforeFreeze`: 해당 단계의 유료 item이 없을 때만 검사 |
| `execution/ProductionExecutor.java` | 기존 사전 검증 블록에 4줄 추가 |
| `frontend/src/pages/ProductionRequestLabels.ts` | 대기 사유 문구 4개 |
| `AudioReadinessTest`(신규), `PlanningExecutionIT` | 회귀 |
| `.github/workflows/ci.yml` | push 대상에 `v2/05-audio-precheck` 추가(별도 커밋) |

**공통 실행기 파일**(`ProductionExecutor`, `MediaFlow`)을 바꿨다. Codex와 통합할 때 사전 검증 순서(모드 → 프롬프트 → 음원 → `start`)를 유지해야 한다.

## 4. 테스트

| 테스트 | 검증 내용 |
|---|---|
| `AudioReadinessTest` 6건 | 태그 일치 통과, 태그·범주 불일치 차단, 일반 사건 미존재 비차단, 영상 내 효과음 재사용 금지와 400ms·`loopable` 규칙, 권리 미확인·해시 불일치 차단(선택된 일반 음원 포함), 장면 길이 불변성, `CueSheet.resolve`와 판정 일치(음원 있음·없음) |
| `PlanningExecutionIT.unreadySoundLibraryHoldsPaidStagesWithoutAttemptsOrSpendAndResumesWhenFixed` ×3(태그 없음·권리·해시) | 아래 참조 |
| `PlanningExecutionIT.reviewedWorkerPlanningHandsOffToNarration(-1)` | 라이브러리가 깨진 상태에서도 취소된 기존 접수 job을 증거만 조회해 단일 정산(submit 1, poll 1, 예약 잔액 0) |
| 기존 회귀 | TTS 동결 프롬프트 사전 검증(미지원 형식, 시작 직후 중단), 모드 불일치, 견적 만료, 움직임·효과음 검수가 그대로 통과 |

`unreadySoundLibrary…` 3건의 검증 내용:

- TTS `RETRY_WAIT`, 시도 0, 사유 코드 일치, operation·TTS item·`budget_reservation` 증가 0, lease 해제
- 새 소유자로 재시작해도 같은 결과
- 라이브러리를 보완하면 같은 요청이 TTS 1회 성공(시도 1, operation 1)
- 발송 중에 라이브러리가 다시 깨지면 IMAGE가 시도 0, operation 추가 0, IMAGE item 0으로 대기
- 동결·발송된 TTS는 검사하지 않음

`PlanningExecutionIT`는 클래스 공용으로 권리 확인된 테스트 라이브러리를 설정한다. 실제 미디어 TTS에 유효한 라이브러리가 필요해졌기 때문이다. 기존 테스트의 단언은 바꾸지 않았다.

### 실행 결과

환경: Windows, 격리 MariaDB 11.8.2(임시 데이터 폴더, 127.0.0.1:3317), FFmpeg 9.1, 보호 실행기(16 GiB 전용 `S:`, 새 scratch 폴더), V2-04 인수 fixture와 권리 확인 폰트. 명령은 `gradlew.bat --rerun-tasks :backend:test :backend:integrationTest :backend:bootJar`이고 BUILD SUCCESSFUL(11분 3초)이었다.

| 범위 | 결과 |
|---|---|
| 단위 | 397건, 실패 0, 건너뜀 2(Linux 보호 실행, 수동 E2E 도구). `AudioReadinessTest` 6/6, 보호 렌더 `RealComposerFfmpegTest` 5/5, V2-04 `ProductPipelineFfmpegTest` 2/2 |
| 통합 | 310건, 실패 0, 건너뜀 1(조건부 live edge). `PlanningExecutionIT` 63건(신규 3건 포함), V2-04 `ProductMediaIT` 20/20 |
| bootJar | 성공 |
| 프런트 | lint 통과, typecheck 통과, Vitest 108/108 |
| Gitleaks·diff | 통과 |

코드 커밋은 `97f52b778eb5f5b959f5610a37f7bb2cb38cd546`이다. CI는 푸시 뒤 GitHub에서 확인한다(push 대상 추가 커밋 포함).

## 5. 미검증·후속

- 실제 앱 Fake E2E에서 라이브러리를 제거하고 재개하는 시나리오는 실행하지 않았다(격리 IT로 대체).
- 사전 검사와 RENDER 사이에 라이브러리가 바뀌는 경우는 운영 규칙(진행 중 교체 금지, 새 폴더·`libraryId`로 교체)으로 관리한다.
- 앵커 미확정 사건의 보수적 판정 차이는 운영 데이터로 빈도를 본다.
- 독립 검수가 남았다.
