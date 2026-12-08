# V2-05C 전문가 프롬프트 제품 적용

기준 `04fcd2644c6863fe184bbb99c99f9be1aaf77ad3` · 신규 요청 버전 `ifnova-expert-prompts-1`

## 실제 원문

아래 파일은 제품이 읽는 UTF-8 원문이다. [manifest](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/manifest.sha256)는 파일별 SHA-256을 기록한다. 동결하는 manifest SHA-256은 `37a2c99e37188aa4654699af652d892b45c35f62ceb4d9527628355b0d5ebced`다.

| 단계 | Claude 작성 | Codex 검수 |
|---|---|---|
| DISCOVER | [과학자·기획자](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/discover-author.md) | [콘텐츠 기획 책임자](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/discover-review.md) |
| RESEARCH | [과학 연구원](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/research-author.md) | [과학 검수자](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/research-review.md) |
| SCRIPT | [드라마·코미디 작가](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/script-author.md) | [제작 책임자](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/script-review.md) |
| SCENES | [애니메이션 감독](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/scenes-author.md) | [장면 연출 감독](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/scenes-review.md) |
| EDIT | [편집 감독·사운드 디자이너](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/edit-author.md) | [최종 제작 책임자](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/edit-review.md) |
| Vision | — | [이미지 아트 디렉터](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/image-vision.md) · [영상 품질 검수](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/video-vision.md) · [FINAL 공통 머리말](../../backend/src/main/java/com/aistudio/localworker/SubscriptionCli.java) |

## 적용 및 호환성

- 신규 IFNOVA 전략 2의 `v2-media-3` 요청에서만 전문가 묶음을 선택한다. 계획 단계에는 전문가 역할, 전략 2의 공통 원칙, 단계별 기술 계약, 관련 채널 설정 및 동결된 입력을 전달한다. 공용 40~60초 목표, 기존 마스코트 미지정·절차 애니메이션 지침, 공용 초안 직접 수정 지시와 중복 장면 스키마를 이 경로에서 제외했다. 기존 프롬프트 파일은 보존했다.
- SCRIPT의 Claude는 검증된 [YouTube Agent 원본](../../backend/src/main/resources/content-intelligence/youtube-agent/script.md)의 훅·전개·보상 부분을 받는다. EDIT는 [편집 계약과 Video Editing 원칙](../../backend/src/main/resources/worker/instructions/ifnova-expert-prompts-1/edit-contract.md)을 받는다. 음원·컷·청취 관련 판단은 제공된 입력의 증거 범위 안에서 수행한다.
- SCRIPT와 EDIT는 Codex가 판정과 수정 요청을 반환하는 기존 승인·재검수 흐름을 유지한다. SCRIPT의 Codex 입력에는 서버 채택 계약과 같은 초안 SHA가 제공된다. DISCOVER·RESEARCH·SCENES는 기존 검수 결과 JSON 채택 방식이다. 새 판정 필드 및 재시도 흐름은 추가하지 않았다.
- 기존 프로필의 직렬화에는 전문가 선택 필드가 생기지 않는다. 기존 기획 동결 본문·SHA를 재사용한다. EDIT의 전역 기본 지침은 v2 그대로이며, 신규 요청에 한해서만 프로필에 고정된 버전으로 편집 입력을 만든다. Vision 입력은 신규 선택을 추가하여 해시에 묶고, 구버전은 기존 입력 형식 및 첨부·검사 키를 유지한다. FINAL Vision의 검사 원문·키와 기술 QC·MYBOX 전달 조건을 유지했다.
- 비용, 승인, 외부 요청, 공급자 본문, FFmpeg, 자막·립싱크·게시 계약을 바꾸지 않았다. DB 마이그레이션과 관리자 UI 변경은 없다.

## 오프라인 재현

`gradlew.bat :backend:test --tests "*SubscriptionCliTest" --rerun-tasks`를 저장소 루트에서 실행하면 `backend/build/reports/expert-prompts/`에 실제 CLI 조립기의 전체 입력 13개와 `sizes.tsv`가 생성된다. UTF-8 길이는 직렬화된 봉투·역할 머리말·해시를 포함한다. 예시는 오프라인 확인을 위한 데이터이며 실제 승인이나 모델 결과를 포함하지 않는다. Vision 이미지 바이트는 CLI 본문에 포함되지 않고 별도 첨부로 전달된다.

`FrozenPromptsTest`, `SkillGuidanceTest`, `EditDirectorGuidanceTest`, `VisionTasksTest`, `SubscriptionCliTest`가 이전 요청 본문·해시, 신규 원문 선택, 역할 격리, 출처 및 변경 차단을 확인한다. 전체 바이트 수는 구독 토큰 차감량으로 환산하지 않는다.

| 동일 입력 예시 | 기존 → 신규 Claude | 기존 → 신규 Codex |
|---|---:|---:|
| DISCOVER | 12,541 → 7,782 B | 12,831 → 7,966 B |
| RESEARCH | 12,021 → 8,290 B | 12,311 → 8,636 B |
| SCRIPT | 17,882 → 10,172 B | 18,172 → 8,272 B |
| SCENES | 26,663 → 13,253 B | 26,953 → 13,380 B |
| EDIT | 5,396 → 4,886 B | 5,566 → 4,912 B |
| IMAGE Vision | — | 1,151 → 1,815 B |
| VIDEO Vision | — | 1,153 → 1,708 B |
| FINAL Vision | — | 1,144 → 1,274 B |
