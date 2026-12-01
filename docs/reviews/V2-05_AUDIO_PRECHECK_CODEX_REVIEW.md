# V2-05 음원 사전 검증 독립 검수

2026-12-01 KST · Codex · V2-05-AUDIO-PRECHECK · **수정 후 재검수, 현재 승인 보류**

기준은 `f1e33f1..20b7ca75f98c011a9dff5cef2d0c787617a18f56`, 제품 변경은 `97f52b7`이다. 별도 worktree와 `review/v2-05-audio-precheck`에서 음원 사전 검사와 직접 연결된 비용·발송·복구 경계를 확인했다. [기준 HEAD CI 46469788564](https://github.com/Hjinsu/ai-studio/actions/runs/46469788564) 7/7 성공을 확인했다.

## 필수 수정 및 확인

### AP-R01 · HIGH · 사전 검증과 렌더의 분위기 입력 차이로 필수 효과음 누락

`AudioReadiness.java:39–51`은 원본 `event.mood()`를 전달한다. `RealMediaWork.java:444–451`은 동결 프로필의 `audioStyle` 또는 `creativeProfile.musicStyle`을 같은 값 앞에 붙인다. `AudioLibrary.find`는 태그 일치 수가 같을 때 분위기로 순위를 정한다. BGM을 제외한 음원은 한 영상에서 재사용할 수 없으므로 순위 변경이 이후 CRITICAL 큐의 후보 유무까지 바꾼다.

제품 bootJar 클래스와 실제 WAV를 사용했다. 검수용 메모리 카탈로그의 `a-comic`은 cartoon/neutral, `b-boing`은 cartoon+boing/cinematic이다. 첫 큐는 cartoon, 둘째는 boing을 요구하며 두 큐를 SCENE_START에 배치했다. 사전 검증은 a-comic을 먼저 배정해 PASS한다. 채널 분위기 CINEMATIC COMEDY를 적용한 `CueSheet.resolve`는 b-boing을 먼저 배정하고 둘째를 `NO_SOUND`로 판정했다. TTS와 IMAGE 비용을 지출한 뒤 RENDER에서 `MEDIA_AUDIO_UNAVAILABLE`로 막힐 수 있다. 실제 160개 운영 카탈로그와 파일은 수정하지 않았다.

동결된 동일 프로필을 이용해 양쪽이 같은 분위기와 후보 선택 규칙을 적용하도록 맞추고, 두 CRITICAL 큐가 같은 후보를 두고 경쟁하는 회귀를 추가한다.

### AP-R02 · HIGH · 동결 뒤 종료된 단계에서 첫 발송 전 검사 우회

`MediaFlow.java:76–80`은 동결 아이템이 하나라도 있으면 검사를 생략한다. `ProductionExecutor.java:409–418`의 동결과 실제 비용 작업은 별개 경계다. TTS 입력이 동결된 뒤 예약 전에 JVM이 종료되고 라이브러리가 손상되면, 재시작 시 동결 아이템으로 검사 우회가 가능하다. `RealPaidItems.java:91–95`에서 작업 ID가 없는 아이템은 신규 `executeReal`로 가며 `ProductionCostService.java:601–631`에서 예약·발송 권한 확보·공급자 호출로 이어진다. IMAGE에도 같은 동결 경계가 있다. `RealMediaWork.java:244–245`의 기존 검사는 형식·권리 로드만 하므로 선택된 파일의 해시 손상은 여기서 걸러지지 않는다. 기존 접수 건과 미발송 건이 같은 단계에 섞일 때도 단계 전체 생략을 적용한다. 근거는 코드 경계 추적이며 발송이나 JVM 강제 종료로 재현하지 않았다.

승인된 최소안에는 동결 item이 있으면 건너뛴다는 문구가 있다. 이번 검수 기준인 최초 발송 및 신규 비용 차단을 충족하려면 미발송과 접수를 구분하도록 계약을 명확히 해야 한다. 미발송 아이템에는 신규 예약 전에 검사를 적용하고, 기존 작업 ID의 조회·정산은 유지한다. 기존 `deferStep`은 item 또는 operation이 존재하면 적용되지 않으므로 별도 대기 전이도 확인해야 한다. 동결 직후 JVM 종료·재시작과 접수+미발송 혼합을 격리 테스트로 검증한다.

### AP-R03 · 요구사항 미충족 · IMAGE 전 실측 장면 길이 미사용

`RealMediaWork.java:87–98`은 TTS와 IMAGE 모두 `Map.of()`로 호출한다. TTS 실측 정렬을 사용한 `measuredScenes`는 이후 `images`에서 실행된다(`RealMediaWork.java:180–196`). 따라서 IMAGE 전에 같은 검사를 다시 하는 것은 확인했지만 검사가 실측 길이를 입력받지는 않는다. 현재 규칙에서 BGM·AMBIENCE 후보의 최소 길이는 0이고 효과음은 이벤트 길이 또는 범주 기본값을 사용한다. 확인한 두 길이에서도 음원 판정은 동일했다. 이 차이가 현재 규칙에서 별도 후보 누락을 유발한다는 증거는 없다. 실측값을 현재 규칙에 연결하거나, 동일 검사 재실행을 실측 검수 조건으로 수용할지 사용자 결정을 기록해야 한다.

## 필수 항목별 근거

| 항목 | 결과 |
|---|---|
| 최초 TTS·IMAGE 전 검사 | 새 단계의 공급자 모드 → 기존 TTS 프롬프트 → 음원 검사 → start/freeze 순서 확인. 동결 후 첫 발송은 AP-R02, 실측은 AP-R03. |
| CRITICAL 부족, 권리, 해시 | 새 단계의 `RETRY_WAIT`와 오류 코드 확인. 카탈로그의 상업·게시·편집 허용 및 권리 필수 필드, 선택된 WAV의 크기·SHA-256을 검사한다. 증빙의 법적 내용과 청취는 별도 작업이다. |
| 태그와 선택 | 카테고리·태그 교집합·길이·중복 제외는 공유 `find`를 사용한다. 분위기 입력에서 AP-R01 확인. |
| 실패 시 시도·예약·발송 | 동결 전 실패는 start 전에 DB 시각으로 대기시키고 lease를 해제한다. 기존 표적 IT의 세 가지 오류에서 TTS 시도·item·operation·예약 증가 0, 후속 IMAGE 시도·item·operation 증가 0을 확인하는 단언을 검토했다. 새 발송 경계의 예외는 AP-R02. |
| 보완 후 재개·JVM | 기존 IT에서 동일 요청 TTS가 시도 1, operation 1로 성공한다. 두 번째 owner도 동일 대기 결과를 확인하지만 동일 앱 프로세스에서 실행한다. 별도 JVM 두 개에서 로더와 판정 결과는 동일했다. DB·앱을 포함한 실제 재시작, 동결 이후 재시작, IMAGE 보완 뒤 신규 발송 1회는 별도 표적 검증이 남았다. |
| 기존 접수 조회·정산 | 현재 검사에서 제외된다. 기존 IT는 라이브러리 손상 중 취소된 접수 TTS의 조회 1회·단일 정산·예약 잔액 0을 확인한다. AP-R02 보강 후에도 이 계약을 유지해야 한다. |
| TTS 프롬프트·Fake/Real | 동결 프롬프트 검사가 음원 검사보다 앞에 있다. 기존 공급자 모드 검사, 동결 모드와 비용 포트의 binding 비교는 유지된다. `v2-media-1`은 새 검사에 들어가지 않는다. |
| V2-04 호환성 | 이전 fixture 파이프라인 경로 및 계약에 변경이 없다. 기존 보호 테스트 7/7과 V2-04 격리 ProductMediaIT 20/20은 구현 보고서의 결과로 확인했다. 반복 실행은 생략했다. |

## 회사 PC 운영 카탈로그

`%USERPROFILE%/AI-Studio-Assets/audio-2026-12-company`를 사용했다. bootJar에서 추출한 제품 클래스로 `AudioLibrary.load`, 160개 `Loaded.read`, `AudioReadiness.problem`을 실행했다. 카탈로그 SHA-256은 `0ae6370c086cee6146c4cdadff271a2a9d164780a61b6a3528017822bbd78b43`이다. 여섯 범주(comedy, Footstep, splash, rain, boing, whoosh)의 표본 CRITICAL 계획이 통과했다. 동일 영상의 두 번째 boing 및 FOLEY/running은 `MEDIA_AUDIO_CRITICAL_MISSING`이었다. 순수 판정용 JVM을 두 번 새로 띄워 같은 결과를 얻었다. 형식·경로·카탈로그 권리 필드·해시·대표 큐 호환성을 확인했다. 실제 음향 품질, 원권리·Content ID 및 첫 영상의 확정 큐는 별도 검증 항목이다.

## 보호 scratch

`S:/s`의 요청 5 디렉터리 6개를 읽기 전용으로 조사했다. 별도로 있는 `v204-final`과 `v204-verify`는 과거 인수·복구 증거로 이번 정리 후보에서 제외했다. 현지 프로세스 조회에서 해당 scratch를 참조하는 앱과 FFmpeg/FFprobe는 발견되지 않았다. 보관된 요청 5는 SUCCEEDED이고 11단계 완료 기록이 있다. 현재 보호 scratch 예약은 프로세스의 메모리 맵이며 디렉터리 자체에 영속 예약 레코드가 없다(`ProtectedMediaProcessRunner.java:50, 149–193`). 과거 디렉터리 수를 예약으로 셌던 증상은 당시 인수 보고서에 기록되어 있다. 별도의 현재 앱 메모리나 DB lease·비용 예약 행은 조회하지 않았다.

| 사용자 승인 시 정리 후보 | 확인한 근거 |
|---|---|
| `r5-i37-a1`, `r5-i38-a1`, `r5-i39-a1` | 빈 폴더 |
| `r5-i40-a1` | 완료 요청의 자막 측정 중간 파일 3개 |
| `r5-i41-a1` | 렌더 중간 파일 16개. `out.mp4`는 별도 보관 MP4와 SHA-256 일치 |
| `r5-i43-a1` | QC 중간 파일 6개. `qc.mp4`도 같은 SHA-256이며 QC 요약·manifest는 별도 보관 |

보존 위치는 `%USERPROFILE%/Downloads/AI-Studio-V2-04-Acceptance/output-pc94-e2e/venus-day`다. MP4, SRT, QC, manifest, ffprobe, 브라우저 및 요청 증거의 체크섬 11/11을 확인했다. 기존 폴더 삭제 없음. 참조 문서는 [V2-04 제품 보고서](../reports/V2-04_PRODUCT_REPORT.md)와 [V2-04 안전 보고서](../reports/V2-04_SAFETY_REPORT.md)다.

## BACKLOG 및 실행 기록

- 화면 동작 앵커를 미리 모두 해소된 것으로 보는 보수적 가정은 운영 중 사용 빈도를 확인한다. 이 가정만으로 발생하는 과잉 대기는 AP-R01의 분위기 차이와 별개다.
- 사전 검사 이후 카탈로그 해시를 렌더 입력에 고정하는 방안, Worker의 태그 안내는 승인된 최소안 밖이다.
- 로컬 명령 `gradlew.bat :backend:test --tests "*AudioReadinessTest" :backend:bootJar` 성공. 표적 단위 6/6. 별도 Java 21 프로세스에서 bootJar 클래스 및 실제 카탈로그 스모크 2회 성공. 전체 회귀를 재실행하지 않았다.
- 제품 코드 및 migration 변경 없음. DB 연결·변경, 유료 호출·구매, 공급자 활성화, Worker 실행, 업로드 및 병합 없음. 다음은 AP-R01·AP-R02 수정 및 AP-R03 계약 확인 후 최신 제품 SHA와 격리 재개 시나리오 재검수다.
