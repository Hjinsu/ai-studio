# CHANNEL-PRODUCTION-ENGINE 독립 검토

별도 Codex 세션이 8fd7fd3..673d50d를 읽기 전용으로 검토하고 673d50d..83d30c4 수정분을 재검토했다. 기준은 DECISIONS.md의 2026-12-14 행동 기반 제작 계약이다. 아래 경로는 backend/src/main/java/com/aistudio 기준이다.

| ID | 심각도 | 재현 조건과 영향 | 수정과 재검토 근거 |
|---|---|---|---|
| CPE-01 | HIGH | 캐릭터 v2를 선택해도 샷에 승인된 v1을 지정하면 참조와 문구가 섞였다. | production/api/ProductionRequestService.java:267에서 승인 ID·버전으로 한정하고 production/execution/WorkerStageAdoption.java:234에서 불일치를 거부한다. channel/AnimationProfile.java:64에서 해당 캐릭터가 등장할 때만 원문을 넣는다. |
| CPE-02 | MEDIUM | 필요 148프레임에 여유 5프레임이면 사전 견적은 5초, 실제 예약은 10초가 돼 예산 적합 판단이 달라졌다. | production/api/ProductionRequestService.java:273에서 서버 여유를 동결한다. production/media/product/RealMediaWork.java:170 및 AttemptMediaWork.java:237에서 동일한 여유로 계산한다. 한도 우회는 확인되지 않았다. |
| CPE-03 | MEDIUM | QuickTime MOV와 MP4가 FFprobe의 공통 포맷 이름을 사용해 MOV도 채택될 수 있었다. | production/media/product/AttemptBundles.java:60에서 ftyp과 MP4 major brand를 확인하고 QuickTime 브랜드를 거부한다. |

재검토에서 세 재현 조건이 차단된 것을 확인했다. 리뷰 세션은 테스트를 재실행하지 않았다. 구현 세션의 시험 기록은 STATE.md에 있다. 중간 개발 커밋 673d50d에서만 생성할 수 있던 캐릭터 ID 없는 무언극 데이터는 83d30c4에서 읽을 수 없다. 기준 커밋 8fd7fd3에는 이 형식이 없었고 기존 내레이션 요청의 형식은 유지된다. 운영 데이터와 유료 공급자는 검증 대상에 포함하지 않았다.
