# V2-05C-IMPL3 실제 제작 준비

2026-12-03 KST · 구현 기준 `ddca97cd787a5983ae4ec6dcc47c5d7adb4a88cb` · PR #9 · 독립 리뷰 기준 `cd42deb902809b62e98e9cac40a59344b8383e9b`, 보고서 `3e1a995`.

## 이전 리뷰 결함과 회귀 근거

기준 커밋의 PR CI 7개 및 Windows 격리 통합 시험이 통과했다. 아래는 구현자 검증 근거다. [기준 CI](https://github.com/Hjinsu/ai-studio/actions/runs/47056336248)

| 결함 | 수정 커밋과 위치 | 통과한 회귀 |
|---|---|---|
| RV-01 | `5c5b3ae`, `LocalWorkerHub.recoverOnStart/expire/ended` | `LocalWorkerFailureIT.restartRollsBackTheUnconfirmedRunWhenTheGrantCannotBePaused`, 정상 실패 1회 계수 |
| RV-02 | `5c5b3ae`, `CliRunner.plain/runPlain` | `CliRunnerTest.aChildIgnoringLargeInputStillTimesOutInThePlainRunner`와 Job Object·취소·출력 상한 시험 |
| RV-03 | `5c5b3ae`, `EditPlanValidator.validate`, `EditTimeline` | `EditTimelineTest.theValidatorRefusesWhatTheContractDoesNotAllow`의 최대 정수 경계 및 `LocalWorkerE2eIT` |
| RV-04 | `5c5b3ae` 및 `ddca97c`, `LocalWorkerServer.dispatchSigned`, `LocalWorkerHub.begin`, `EditTasks.apply` | `LocalWorkerServerTest.aReplayedOrReorderedCallIsRefused`, `LocalWorkerFailureIT.anExpiredLeaseDoesNotAuthorizeAChildOrAcceptItsResult`, 만료 렌더 lease 후 E2E |
| RV-05 | `5c5b3ae`, `LocalWorkerMapper.candidates`, `LocalWorkerHub.claim/open` | `LocalWorkerFailureIT.requestsWaitingForRetryDoNotHideAnEligibleRequestAfterTheFirstPage` |

## Foley 입력과 판정

- 회사 PC의 `audio-2026-12-ifnova-r2/library.json`을 읽기 전용 대조했다. 155/155개 파일의 SHA-256과 크기가 일치하고, FFprobe 실측 길이와 등록 길이의 최대 차이는 1ms였다. 파일 경로·카테고리·실측 오디오 형식·등록 권리 내역은 Git 밖 `%TEMP%/ai-05c-impl3/audio-inventory.csv`에 남겼다.
- 등록된 권리·태그를 이력으로 보존했다. 운영 라이브러리에 `sound-features-1.json`이 없다. 행동 의미, 물체·바닥 재질, 충격 샘플, Content ID의 확인 칸은 비워 두었다. 청취와 실측을 거친 후보만 기존 해시 기반 sidecar에 등록한다.
- 분류된 발걸음·충돌·찢기 후보에서 좁은 구간에 고립된 접촉 프레임이 관측될 때만 시점을 정밀화한다. 움직임 수치로 행동 종류나 재질을 판정하지 않는다. 발걸음은 바닥 재질을 기준으로 맞추고, 명시된 충돌 표면 제약과 사람 확인 기록 및 음원 내부의 충격 샘플을 검사한다. 운영 Vision 출력 연결과 실제 영상의 의미·시점 검출 품질은 별도 공급자 시험 항목이다.
- 생략할 중요 사건은 편집 계획 및 생략 목록의 해시에 귀속해 기존 RENDER 보류·감사 API로 보낸다. 승인 시 해당 편집의 해당 효과음을 생략하고 계속한다. 잘려 나간 행동에는 소리를 배치하지 않는다. 누적 품질 재교환과 운영 Vision의 중요도 입력 연결은 별도 잔여 항목이다.

## REAL 시작 조건

- FAKE가 기존 실행 경로다. Windows Job Object의 시작·기한·취소·종료 확인을 재사용한다. REAL 시작 진단은 읽을 수 있는 절대 경로 파일의 SHA-256을 요구하며 Claude 실행 파일, Codex 진입점, Node 런타임을 각각 고정한다. 실제 구독 CLI 연결은 미완료이며 REAL 시작은 차단된다.
- 공개 문서는 비대화형 실행과 계정별 포함 사용량·추가 크레딧의 존재를 설명한다. 이 PC 계정의 실제 허용 범위와 비용 설정은 확인되지 않았다. 계정별 제품 자동화 허용 근거, 로그인 방식, Claude 추가 사용량 비활성, Codex 크레딧 잔액 0·자동 충전 비활성, API 키 미사용 및 교체 시 무효화되는 바이너리 해시 확인서를 기록한다. DPAPI가 일치하는 Windows 운영 PC 등록, 시작 단위 관리자 승인과 작업별 승인 범위를 확인한다. [Claude 비대화형 안내](https://support.claude.com/en/articles/14554922-claude-code-user-faq) · [Claude 사용 크레딧](https://support.claude.com/en/articles/12429409-manage-usage-credits-for-paid-claude-plans) · [Codex 크레딧과 자동 충전](https://help.openai.com/en/articles/12642688-using-credits-for-flexible-usage-in-chatgpt-plus-pro)

## 실제 공급자 단건 시험 경계

- **LEGACY는 별도 작업으로 TODO**다. LEGACY-01은 fal 제출 오류에서 내부 ID를 공급자의 실행 증거로 대체하는 경로를 제거한다. LEGACY-02는 Gemini TTS의 비정상 응답을 실행 실패로 일괄 확정하는 경로를 분리한다. 두 작업은 endpoint별 실행 확인·권위 있는 미실행·불명을 구별해 불명은 조회 전용으로 격리하고, 근거 없이 정산하거나 재발송하지 않는 회귀를 갖춰야 한다. LEGACY-03은 reconcile 연결 전 외부 진입점 권한과 결론별 증거 계약을 검증한다. 기존 운영 원장 수정은 별도 승인이다.
- **Gemini TTS**는 LEGACY-02 완료가 선행한다. 기존 정책대로 `maximumChargeVerified=false`를 유지한다. 상한 보증이 없는 동안에는 시험 SKU·가격 버전·유효 기간·시험 범위에 일치하는 사용자 위험 수용 기록과 청구 대조 증거가 필요하다. 공급자 활성화와 단건 발송은 별도 승인이다. [승인된 청구 정책 §4-1](../v2/V2-05_PAID_OPERATION_READINESS_PLAN.md)
- **Nano Banana와 Wan**은 fal 경로 사용 시 LEGACY-01을 선행한다. 모델·endpoint·권리·과금 단위와 해당 길이·참조 옵션을 실제 연동 직전에 공식 문서에서 확인한다. 각 단건의 요청 ID·원화 한도·최대 원가·환율·단일 dispatch·공급자 ID/증거·불명 조회·결과 해시·원장 대조를 시험 대상으로 고정한다. Wan의 승인된 5·10초 길이 계약을 유지한다.
- 실제 시험은 사용자 승인, 독립 검증, SKU별 예상액과 최대액 및 지출 상한을 확정한 뒤 별도 실행한다. NOVA 기본 버전은 기존 1.1을 사용하며 원본이 없는 PC에서는 fixture를 유지한다.
