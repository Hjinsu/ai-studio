# V2-05 음원 사전 검증 최종 승인 및 운영 카탈로그 r2

2026-12-01 KST · Codex · **APPROVED (사용자 최종 승인)**

사용자가 `review/v2-05-audio-final`의 기준 SHA `5f00151592347e4a859f5c1f772847ac4d16f8b0`를 승인했다. AP-R01~R03 CLOSED, 실제 JVM 재시작 복구, 운영 카탈로그 157개를 사용한 격리 Fake E2E 11단계 완료, 미해결 예약 0건, 기준 HEAD CI 7/7이 근거다. I2V 발송과 브라우저 재검수는 범위 밖이었다. 기존 V2-05·V2-05A APPROVED를 유지한다. [독립 재검수](../reviews/V2-05_AUDIO_PRECHECK_FINAL_CODEX_REVIEW.md) · [승인 기준 CI](https://github.com/Hjinsu/ai-studio/actions/runs/46555851078)

## 운영 카탈로그 r2

- 경로 `%USERPROFILE%/AI-Studio-Assets/audio-2026-12-ifnova-r2`, ID `ifnova-audio-2026-12-ops-r2`. `library.json` SHA-256 `16aba4f74b9072755caffe12b8b89195308791eb8154cd8f8c8bd9123c4bae29`.
- 기존 157개를 보존했다. `oga-run-cloth`와 `oga-room-fridge`를 격리해 155개가 남았다. BGM 18, Foley 42, SFX 63, Ambience 16, Comedy 6, Transition 10개다. 기존 목록 188/188 및 새 체크섬 183/183이 일치했다.
- `oga-run-cloth`의 CC0 오기재를 격리 기록에서 OGA-BY 3.0으로 정정했다. 재사용 시 HaelDB, 원본 제목, 출처, 라이선스 및 편집 내역을 표기한다. `oga-room-fridge`는 사람의 직접 청취 전까지 격리한다. WAV, 원본 ZIP 및 멤버 해시와 배포 증빙을 보존·대조했다. [원본 배포 페이지](https://opengameart.org/node/6197) · [OGA-BY 3.0 원문](https://static.opengameart.org/OGA-BY-3.0.txt)
- 운영 음원 155개의 제작자·URL과 CC0 배포 페이지 15개를 연결해 확인했다. 개별 Content ID 및 제3자 권리는 미확인이다. 카탈로그, 메타데이터, 격리 기록, SHA256SUMS, 로컬 설정 및 ASSET_REPORT는 Git 밖에 있다.
- 승인 기준 bootJar 클래스 및 Java 21로 로컬 설정이 가리키는 경로에서 실제 `AudioLibrary.load`와 `Loaded.read` 155/155를 검증했다. 격리 ID와 `running`, `lab`, `laboratory`, `room` 정확 태그는 없다. AMBIENCE 범주 폴백, `boing` 두 후보의 중복 제한, `uplifting` 매칭을 확인했다. 부족한 태그는 실제 SCENES에서 필요할 때 보완한다.
- 추가 음원 수집, 전체 Fake E2E 및 전체 제품 회귀 재실행, 운영 앱 설정 적용, 제품 코드와 Flyway 변경, 유료 호출, 공급자 활성화, 무인 Worker, 업로드, main/integration 병합 없음.

## Scratch

`r5-i37-a1`, `r5-i38-a1`, `r5-i39-a1`, `r5-i40-a1`, `r5-i41-a1`, `r5-i43-a1`을 보존했다. 직전 읽기 전용 조회에서 연결된 로컬 DB에 `production_request` 테이블이 없어 lease와 비용 예약을 확인하지 못했다. 실제 운영 DB 준비 시 확인한다. 이번 작업 중 DB 접근 및 변경은 없다.
