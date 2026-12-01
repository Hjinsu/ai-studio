# V2-05 음원 사전 검증 독립 검수 결함 수정 보고서

**IMPLEMENTED · 재검수 대기** · 2026-12-01 KST · 담당 Claude Code

| 항목 | 값 |
|---|---|
| 브랜치 | `v2/05-audio-precheck` |
| 기준 | 제품 `20b7ca7`, 독립 검수 `7b125c7`([검수 문서](../reviews/V2-05_AUDIO_PRECHECK_CODEX_REVIEW.md)) |
| 범위 | AP-R01, AP-R02, AP-R03 |
| 하지 않은 것 | 새 migration·OpenAPI·테이블·프레임워크, 유료 호출, 운영 DB 변경, 공급자 활성화, 무인 Worker, 업로드, 병합 |

> 2026-12-01 KST 사용자 최종 승인으로 **APPROVED**. 아래는 수정 당시 기록이다. 후속 재검수에서 실제 두 JVM의 복구 및 운영 카탈로그 Fake E2E 11단계를 확인했다. I2V 발송과 브라우저 재검수는 범위 밖이었다. [최종 승인 및 카탈로그 r2](V2-05_AUDIO_PRECHECK_APPROVAL_AND_CATALOG_R2.md)

## 1. AP-R01 · 사전 검증과 RENDER의 음원 선택 일치

**원인**: 사전 검증은 사건의 원래 분위기(`event.mood()`)를 썼고, RENDER는 동결 프로필의 채널 분위기를 그 앞에 붙였다. 태그 일치 수가 같으면 분위기로 순위가 갈리므로 두 단계의 선택이 달라졌다. 효과음은 한 영상에서 재사용하지 않으므로, 먼저 선택된 음원이 달라지면 뒤의 필수 큐에 남는 후보도 달라졌다.

**수정**: 별도 선택 로직을 두지 않고 RENDER의 것을 재사용한다.

- RENDER의 분위기 결합 코드를 `CueSheet.withChannelMood`로 옮겼다. RENDER(`RealMediaWork.renderOrVerify`)와 사전 검증이 같은 함수를 쓴다.
- `AudioReadiness`는 직접 음원을 고르지 않는다.
  - RENDER와 같은 `CueSheet.SceneAudio` 입력을 만든다: 장면 순서, 장면 시작·길이, 구간 범위, 분위기가 결합된 사건.
  - **`CueSheet.resolve`를 그대로 호출한다.** 범주·태그 교집합, 효과음 최소 길이, 영상 내 재사용 금지, 이미 선택된 음원 집합, 큐 순서, 필수 큐 판정이 모두 RENDER 코드에서 나온다.
- **화면으로만 확정되는 큐**(SCREEN_EVENT 등):
  - 1차 해석에서 시각을 확정하지 못한 큐는 장면 시작 위치로 다시 해석한다. RENDER가 큐 검수 후 사용자 위치로 다시 해석하는 경로와 같다.
  - 따라서 사전 검증은 RENDER가 배치할 수 있는 모든 큐를 배치한다. RENDER보다 관대해지지 않는다. RENDER에서 실제로 배치되는 큐는 사전 검증에서 배치한 큐의 부분집합이고, 같은 탐욕 선택 규칙에서는 사전 검증의 사용 음원 집합이 항상 RENDER의 사용 음원 집합을 포함하기 때문이다.
  - 실제 시각은 기존 렌더 후 큐 검수가 확정한다.

## 2. AP-R02 · 동결 후 중단된 단계의 신규 발송 전 검증

**원인**: 동결 item이 하나라도 있으면 검사를 생략했다. 동결과 비용 예약 사이에 JVM이 종료되면 재시작 후 검사 없이 새 예약과 발송으로 이어질 수 있었다.

**수정**: 판단 기준을 "동결 여부"에서 "실제 operation 유무"로 바꿨다.

- `RealPaidItems.run`의 item 순회에서, **operation이 없는 첫 item을 견적·예약하기 직전에** 음원 검사를 한 번 실행한다.
  - operation이 없는 item만 `executeReal`로 예약·발송에 도달한다.
  - operation이 있는 item은 `recoverReal`로만 처리된다. 예약만 있고 발송되지 않은 operation도 여기서 다시 발송되지 않는다.
- 검사가 실패하면 그 자리에서 `RECOVERY_REQUIRED`와 오류 코드를 반환한다. 실행기는 기존 `park`로 단계를 재확인 대기에 둔다.
  - 신규 예약·permit·공급자 호출은 0건이다.
  - 재시작한 복구 실행은 시도 수를 늘리지 않는다.
  - 음원을 보완하면 같은 item이 한 번 발송된다.
  - `deferStep`은 item이 있으면 적용되지 않으므로 이 대기 전이를 쓴다.
- **혼합 단계**: 앞쪽의 접수된 item은 기존대로 조회·정산·적용된다. 검사는 신규 발송 지점에서만 멈춘다. operation만 있는 단계에서는 검사를 호출하지 않는다. 그래서 기존 접수 작업의 조회·정산과 UNKNOWN 복구가 현재 라이브러리 상태에 좌우되지 않는다.
- TTS, IMAGE 정지 이미지, IMAGE 클립의 세 발송 지점에 모두 적용했다.
- IMAGE의 기존 "라이브러리 로드만 확인" 코드는 제거했다. 동결 후 라이브러리가 깨진 경우 단계를 FAILED로 끝내지 않고 위 대기로 처리하기 위해서다.
- 시작 전 검사(`MediaFlow.audioUnavailableBeforeFreeze`)는 유지한다. 동결 전 실패는 이전처럼 시도 0, `RETRY_WAIT`로 대기한다.

## 3. AP-R03 · IMAGE 발송 전 TTS 실측 길이 반영

**수정**: IMAGE의 신규 발송 직전 검사(`RealMediaWork.audioUnavailable(Context)`)는 다음을 수행한다.

1. 실행 중 lease로 TTS 정렬 자산을 읽고 무결성을 검증한다.
2. RENDER와 같은 `measuredScenes`로 장면별 실측 길이를 만든다.
3. 장면 시작, 장면 길이, 구간 범위(`SEGMENT` 앵커)를 RENDER와 같은 타임라인으로 `CueSheet.resolve`에 넣는다.

| 실측 값 | 판단에 쓰이는 곳 |
|---|---|
| 장면 시작·길이 | 큐 시작·`SCENE_END` 위치, 배경음 필요 길이, RENDER의 장면 길이 한도(500~60,000ms) 검증. 실측 장면이 RENDER 배치 한도를 벗어나면 `MEDIA_SHOT_INVALID`로 이미지 발송 전에 멈춘다 |
| 구간 범위 | `SEGMENT` 앵커 큐가 실제 내레이션 구간 시작에 놓인다(추정 단계에서는 확정할 수 없어 장면 시작으로 둔다) |
| 결과 | 실측 타임라인에서 사전 검증의 큐 시트가 RENDER의 큐 시트와 **동일**하다(단위 테스트에서 레코드 전체 비교) |

**현재 계약상의 한계(그대로 보고)**:

- 현재 선택 규칙에서 음원 **후보 자격**은 장면 길이에 좌우되지 않는다. 배경음은 최소 길이가 없고, 효과음 최소 길이는 사건 길이나 범주 기본값에서 나온다.
- 따라서 실측 길이가 바꾸는 것은 큐 위치·길이와 레이아웃 가능 여부다. 현재 라이브러리에서 고르는 음원 자체는 바뀌지 않는다. 이를 확인하는 테스트도 유지했다.
- 길이에 따른 새 제한(예: 반복 불가 BGM ≥ 장면 길이)은 RENDER 계약에 없는 신규 규칙이라 추가하지 않았다. 필요하면 RENDER와 함께 바꾸는 별도 결정이 필요하다.

**시작 전 검사와의 관계**:

- 실측 정렬은 실행 중 media lease로만 읽을 수 있다(`LocalMediaAssets`는 step이 RUNNING일 때만 lease를 인정한다).
- 그래서 IMAGE 시작 전 검사는 계획 추정값으로 하고, **발송 전 최종 검사는 실측값으로** 한다.
- 시작 전 검사를 실측으로 바꾸려면 저장소 lease 계약을 바꿔야 하므로 하지 않았다.
- 실측 검사만 실패하는 경우는 계획 저장 이후의 `RECOVERY_REQUIRED` 대기가 되며, 발송·예약은 0건이다.

## 4. 변경 파일

| 파일 | 내용 |
|---|---|
| `media/product/CueSheet.java` | `withChannelMood`(RENDER 분위기 결합, 공용) |
| `media/product/AudioReadiness.java` | RENDER 입력 구성 + `CueSheet.resolve` 재사용, 미확정 큐 2차 해석, 선택 음원 해시 검증 |
| `media/product/RealMediaWork.java` | 시작 전(추정) / 발송 직전(실측) 검사, 세 발송 지점에 검사 연결, RENDER의 분위기 결합을 공용 함수로 교체 |
| `media/product/RealPaidItems.java` | operation이 없는 첫 item 앞의 발송 직전 검사 |
| `execution/MediaFlow.java`, `execution/ProductionExecutor.java` | 시작 전 검사가 동결 프로필을 쓰도록 변경, 주석 |
| 테스트 | `AudioReadinessTest` 10, `RealPaidItemsTest` +2, `PlanningExecutionIT` +3과 기존 테스트 보강 |
| 문서 | 이 보고서, `DECISIONS.md`, [유료 운영 계획 §4](../v2/V2-05_PAID_OPERATION_READINESS_PLAN.md), `STATE.md` |

## 5. 회귀 검증

| 요구 | 테스트 |
|---|---|
| 동일 입력·선택 결과 | `AudioReadinessTest.verdictAndSelectionMatchRenderForConfirmedAnchors`, `measuredNarrationTimelineIsWhatTheCheckResolves`(RENDER 큐 시트와 레코드 동일) |
| Codex boing 재현, 두 필수 큐 배정 | `channelMoodDecidesWhichCriticalCueGetsTheSharedEffectExactlyAsRender`: 채널 분위기로 RENDER와 같이 `b-boing`→`NO_SOUND` → 차단. 이전 입력(원래 분위기)으로는 통과하던 것을 같은 테스트에서 대조. 음원 보강 시 두 큐에 RENDER와 같은 서로 다른 음원 배정 |
| 화면 확정 큐의 보수성 | `cuesTheFinalPictureMustConfirmStillReserveTheirSound` |
| 동결 직후 중단·재시작, 미발송 검증, 비용 0건, 보완 후 재개 | `PlanningExecutionIT.narrationFrozenBeforeARestartIsCheckedBeforeItsFirstDispatch` ×3(누락·권리·해시) |
| 기존 접수 작업 조회·정산 | `RealPaidItemsTest.acceptedItemsSettleWhileTheDispatchCheckHoldsOnlyNewItems`, 기존 `reviewedWorkerPlanningHandsOffToNarration(-1)` |
| TTS 실측 길이 기반 검증 | `AudioReadinessTest.measuredNarrationTimeline…`, `aMeasuredSceneRenderCannotLayOutBlocksBeforeImages`, `PlanningExecutionIT.unreadySoundLibrary…` |
| 공급자 모드 격리, 프롬프트 동결 | 기존 `PlanningExecutionIT` 회귀(모드 불일치, 동결 프롬프트, 전략 변경) |
| V2-04 호환 | `ProductMediaIT` 20/20, `ProductPipelineFfmpegTest` 2/2, `RealComposerFfmpegTest` 5/5 |

`unreadySoundLibrary…` IT에서 확인한 것:

- 실행 중 IMAGE lease로 실측 정렬을 읽어 판정한다.
- lease가 끝난 문맥으로는 정렬을 읽을 수 없다.
- 보완 후 IMAGE가 음원 대기를 벗어난다. 이 fixture에서는 이후 예산으로 `MEDIA_PLAN_HOLD`가 되며, operation 추가는 0건이다.

**변이 확인**: 발송 직전 검사를 임시로 비활성화하자 새 IT 3건이 모두 실패했다(`PlanningExecutionIT.java:806`, 발송 1건 발생). 확인 후 원복했다.

### 실행 결과

환경: Windows, 격리 MariaDB 11.8.2(임시 데이터 폴더, 127.0.0.1:3431, binlog ON), FFmpeg 9.1, 보호 실행기(`S:` 16 GiB, 새 scratch `S:\s\apr-20261201-1`), V2-04 인수 fixture와 권리 확인 폰트.

명령: `gradlew.bat --no-build-cache --rerun-tasks :backend:test :backend:integrationTest :backend:bootJar` → BUILD SUCCESSFUL(12분 5초)

| 범위 | 결과 |
|---|---|
| 단위 | 403건, 실패 0, 건너뜀 2(Linux 보호 실행, 수동 E2E 도구). `AudioReadinessTest` 10/10, `RealPaidItemsTest` 6/6, 보호 FFmpeg 7/7 |
| 통합 | 313건, 실패 0, 건너뜀 1(조건부 live Edge). `PlanningExecutionIT` 66건(신규 3건), `ProductMediaIT` 20/20 |
| bootJar | 성공 |
| 프런트 | 변경 없음. CI에서 확인 |
| CI | 코드 커밋 `6b7a7d3`, run [46553886893](https://github.com/Hjinsu/ai-studio/actions/runs/46553886893) 7/7 성공(Gitleaks, Linux 통합, Edge E2E, OpenAPI 포함) |

## 6. 남은 사항

- **실제 앱 Fake E2E 미실행**: 라이브러리를 제거한 뒤 재개하는 시나리오는 격리 IT로 대체했다.
- **IMAGE 이미지 발송까지 도달하는 IT 없음**: 이 fixture는 예산 때문에 `MEDIA_PLAN_HOLD`에서 멈춘다. IMAGE 발송 직전 검사의 연결은 `RealPaidItemsTest`(검사 지점)와 IMAGE lease 판정 IT로 확인했다.
- **BACKLOG 유지**: 사전 검사 이후 카탈로그 해시를 렌더 입력에 고정하는 방안.
- 다음: Codex 재검수 → 사용자 승인 → 병합 여부 결정.
