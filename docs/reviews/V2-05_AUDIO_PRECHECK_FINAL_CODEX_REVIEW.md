# V2-05 음원 사전 검증 최종 독립 재검수

2026-12-01 KST · Codex · **AP-R01~03 CLOSED · 별도 검증 브랜치 통합**

기준은 `v2/05-final` `f1e33f1`, 제품 수정 `6b7a7d3`, 문서 `0842e7a`, 운영 준비 문서 `aec4255`다. 검수 범위는 `7b125c7..6b7a7d3`이며, [제품 수정 CI 46553886893](https://github.com/Hjinsu/ai-studio/actions/runs/46553886893) 7/7을 확인했다. 종전 V2-05와 V2-05A의 APPROVED 상태를 유지했다.

| 항목 | 판정과 근거 |
|---|---|
| AP-R01 | **CLOSED.** 동일한 `CueSheet.resolve` 및 `withChannelMood`를 사용한다. 장면·큐 순서, 순위 및 중복 제외가 같은 코드에서 수행된다. 기존 반례는 공통 선택으로 두 번째 큐를 발송 전에 차단하며 대체 후보가 추가되면 두 큐가 통과한다. `AudioReadinessTest`의 boing 경합 회귀를 재실행했다. |
| AP-R02 | **CLOSED.** `RealPaidItems.run`의 신규 견적·예약 경계에서 검사한다. operation 연결 항목은 `recoverReal`로 조회·정산하며 UNKNOWN도 신규 발송 경로에 들어가지 않는다. 혼합 단계의 기존 접수 정산은 `RealPaidItemsTest`와 접수 취소 통합 회귀로 확인했다. 동결 후 중단은 별도 두 JVM과 동일 격리 DB로 재현했다. |
| AP-R03 | **CLOSED.** 시작 전은 추정 타임라인, 새 IMAGE 전은 실행 lease 아래 읽은 TTS 정렬의 실측 타임라인을 사용한다. 실측 장면 길이·시작과 SEGMENT 앵커, 배경음 길이를 공통 큐 해석에 반영한다. 레이아웃 불가 실측 길이가 `MEDIA_SHOT_INVALID`로 내려가는 단위 회귀, 이 검사가 실제 신규 IMAGE 경계에 연결된 통합 결과를 함께 확인했다. 후보 자격과 RENDER 음원 선택 정책은 기존 규칙을 유지한다. |

## 사용자 최종 승인

2026-12-01 KST 사용자 승인으로 기준 `review/v2-05-audio-final` `5f00151592347e4a859f5c1f772847ac4d16f8b0`의 음원 사전 검증을 **APPROVED**로 기록한다. I2V 발송과 브라우저 재검수는 이 검수 범위 밖이었다. [최종 승인 및 카탈로그 r2](../reports/V2-05_AUDIO_PRECHECK_APPROVAL_AND_CATALOG_R2.md)

## 운영 카탈로그 격리 Fake 검증

- 카탈로그 `%USERPROFILE%/AI-Studio-Assets/audio-2026-12-ifnova`, `ifnova-audio-2026-12-ops`, 157개. `library.json` SHA-256 `0c6817cd1925bc924ced14d7682c1109d23e7fb41c5043a27134c7920c6e7f77`을 대조했다. 원본 폴더를 복제해 시험했고, 원본에는 변경을 가하지 않았다.
- 임시 MariaDB 11.8의 루프백 포트 3457, Spring 실제 앱 테스트 컨텍스트, 제품 `FakeProviderHttp`, Windows 보호 FFmpeg를 사용했다. Worker 산출물은 통합 테스트의 표본 교환·채택 경로로 넣었고, 실행기는 테스트에서 한 번씩 호출했다. 브라우저 UI 재검수는 하지 않았다. 기존 fixture의 IMAGE SKU가 3,001원/MP여서 HOLD됐던 조건을 시험용 합성 견적 4원/MP로 바꿨다. 예산 상한·정책·permit·예약·정산은 제품 코드를 그대로 썼다. DB 재확인 시각만 테스트에서 도래 처리했다.
- **IMAGE 경계**: TTS 완료 후 유료 IMAGE item이 동결된 시점에 격리 카탈로그가 실제로 선택한 `oga-boing-2.wav`만 손상시켰다. 예상대로 IMAGE는 시도 1에서 `RECOVERY_REQUIRED / MEDIA_AUDIO_INTEGRITY`, 해당 단계의 신규 operation 0이었다. 파일 복원 후 동일 요청의 11단계가 모두 성공했고 IMAGE 시도는 1이었다. 모의 TTS 1건·IMAGE 3건이 모두 FAKE로 정산·적용됐으며 예약 잔액이 남은 건은 0이다. I2V 발송 자체는 이 E2E에서 실행하지 않았고, 클립에 연결된 동일 gate는 코드 및 기존 회귀로 검토했다.
- **부족과 실제 JVM 재시작**: 예약 없는 동결 TTS를 격리 DB에 남긴 JVM 3316을 시험 코드로 종료했다(exit 42 의도). 새 JVM 10696에서 같은 DB에 재접속해 격리 카탈로그 사본에서 boing 두 항목을 제외했다. `MEDIA_AUDIO_CRITICAL_MISSING`, 시도 1 유지, 신규 operation·예약 0을 단언했다. 사본을 복원하니 동일 TTS item에서 공급자 operation 1건으로 성공했다.
- **산출물**: 52.4초, H.264 1080×1920 30fps, AAC 48kHz 스테레오. MP4 SHA-256 `9e93d4a526038b26b4d0a0d73175a7d9b88c0113ff5ba880fdc1984f92315829`. 청취 품질과 음원 권리는 별도다. 테스트 전용 변경은 Git 밖에 보존하고 추적 파일을 복구했다.
- 원본 기준 로컬에서 `AudioReadinessTest` 10건, `RealPaidItemsTest` 6건, bootJar를 통과했다. `PlanningExecutionIT`의 동결 복구 및 접수 조회·정산 표적 회귀도 통과했다. 기존 V2-05 전체 결함을 재검수하지 않았다.

## Scratch 확인

후보는 `r5-i37-a1`, `r5-i38-a1`, `r5-i39-a1`, `r5-i40-a1`, `r5-i41-a1`, `r5-i43-a1`이다. 실행 프로세스의 참조는 관측되지 않았고, 기존 검수에서 요청 5의 성공 증거 11/11 및 scratch MP4 2개의 보존본 일치를 확인했다. 대상 PC의 설정된 MariaDB에 읽기 전용 트랜잭션으로 요청 5의 상태만 확인하려 했으나 `ai_studio.production_request`가 없어 첫 SELECT가 실패했다. 실제 과거 인수 DB의 실행 인스턴스를 확인할 수 없었으므로 현재 lease와 비용 예약은 미확인이고 정리 승인은 보류다. 폴더 삭제나 DB 변경은 수행하지 않았다.

## 통합과 운영 상태

검증 브랜치 `review/v2-05-audio-final`에 음원 사전 검증 구현과 운영 준비 문서(청구 대조, 음원·공급자 권리 검토)를 함께 보존했다. `STATE.md` 충돌은 두 작업 이력을 결합해 해소했다. CI push 대상에 검증 브랜치만 추가했다. 제품·migration 변경은 검수 추가분에 없으며 운영 DB의 Flyway를 실행하지 않았다. 사전 검증은 독립 검수에서 승인 가능으로 판단한다. 실제 유료 운영 조건은 별도이며 유료 호출, 실제 공급자 활성화, 무인 Worker, 업로드 및 main/integration 병합은 없었다.
