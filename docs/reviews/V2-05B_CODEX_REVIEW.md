# V2-05B 최종 통합 설계 독립 기술 리뷰

**CHANGES REQUIRED · CRITICAL 0 / HIGH 6 / MEDIUM 4 / LOW 1**
2026-12-02 KST · Codex · 구현 착수 보류 · 최종 승인 권한은 사용자에게 있다.

## 기준 및 검토 범위

- 작업 ID V2-05B-DESIGN 독립 리뷰. 원격 `Hjinsu/ai-studio`의 `docs/v2-06-reference-image-pipeline` HEAD와 검토 worktree의 시작점은 `ca27f5a09ecaf69438ed6dd6c73fcfc415986be2`로 일치했다.
- 전체 비교는 `ab5019de3803c3730c141827beb32bf8dfb240c0..ca27f5a09ecaf69438ed6dd6c73fcfc415986be2`. 1차 `0e8649ac375b87c35904edf393b12a16636b9530`, 2차 `a41b199434443bb69866a5aaba88d04b176050a2`, 3차 `ca27f5a...`의 연속 이력이다. 17개 문서·프로젝트 지침 변경, 제품 변경 0. 승인 제품 기준은 `254977c4fb154a6ec6c2e97fffc13597ce07bbd3`.
- 검토 문서군은 README, AGENTS, CLAUDE, TASKS, STATE, DECISIONS(ADR-077~091 및 선행 비용 규칙), 협업 가이드, 프로젝트 Skill, V2-05B 본문, 캐릭터 가이드, 로드맵·품질·Provider·출처·색인, V2-05 최종 설계·IFNOVA·유료 운영 계획/미결·청구 대조, V2-06 게시 보류, T02_BUDGET_LEDGER, V2-04_COMMON_CONTRACT, OpenAPI다. 아래의 **설계**는 `docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md`를 가리킨다.
- 제품 확인 경로는 `backend/src/main/java/com/aistudio/production/` 아래 WorkerInstructions, FrozenPrompts, WorkerOutputContract, ProductionStage, ProductionPlanning, ScriptReview, ScenesReview, DynamicScenePlan, MediaFlow, ProductionCostService, FalQueueSupplier, GeminiTtsSupplier, RealMediaWork, MediaPlanner, RealBundles, ScriptAlignment, Alignment, Shots, RealComposer, SubtitleTrack, RealQc 및 오디오 선행 검사다. 기존 회귀 후보는 WorkerOutputContractTest, FrozenPromptsTest, WorkerStageAdoptionContractTest, PlanningExecutionIT, ProductionCostIT, SupplierContractTest, PaidOperationPolicyTest, RealPaidItemsTest, MediaTimingAndGraphTest, RealComposerFfmpegTest다.

## 발견 사항 및 Claude 수정 요청

### RV-01 · HIGH · Wan 청구 증거 해석과 예약·정산 시나리오

- 설계 384–430, STATE 35–38, 유료 운영 미결 §8-2, `docs/reports/V2-05_BILLING_RECONCILIATION.md` §2 및 FalQueueSupplier 114–117, 199–245.
- **확인된 불일치. 구현 전 해결 필요.** 공식 요율에서 720p $0.025/초를 산출하는 계산은 맞다. 기존 2026-11-27 CSV 요약에는 720p 무음 5초 2건, 10초 요청에 **$0.125**와 청구 수량 2.5가 기록됐다. 단순 유효 단가는 $0.0125/요청초다. 문서가 제시한 원인은 Flash 표시 단가에 표준 I2V 할인율을 적용한 해석으로 공식 설명과 충돌한다. 요청 ID가 없는 집계이며 원본 CSV와 계정은 이 리뷰에서 직접 확인하지 않았다. 과거 프로모션·수량 가중·청구 기간·요율 변경도 UNKNOWN이다. 이 수치를 신규 단가로 채택하면 이후 요율에서 과소 예약할 수 있다.
- **수정 요청.** 집계 관측과 원인 가설을 명시적으로 구분하고, A/B/C/D를 비용표·STATE·미결 문서에 함께 반영한다. 현 어댑터는 결과 증거를 예약 최대액으로 작성한다. B는 T02/V2-04의 증거 기반 정산 원칙에 부합할 수 있지만, 현재 fal 정상 결과의 실행 경로만으로는 불가하다. 요청 단위 실비 증거 정산과 정정/재생을 설계한다. C는 예약 자체를 낮추므로 해당 SKU·해상도·무음 설정·만료에 대한 최대 청구 근거와 사용자 승인이 별도로 필요하다. [fal API](https://fal.ai/models/wan/v2.6/image-to-video/flash/api) · [모델 표시 요율](https://fal.ai/models/wan/v2.6/image-to-video/flash)

### RV-02 · HIGH · 신규 유료·구독 호출과 재시도에 영속 실행 계약 부재

- 설계 136–155, 307–381, 544–610. T02_BUDGET_LEDGER 34·65–81·83–95·115, V2-04_COMMON_CONTRACT 14–24, ADR-070~074, ProductionCostService 및 PaidOperationPolicyTest.
- **설계 누락. 구현 전 해결 필요.** ‘모든 유료 호출 전에 기존 계약’만으로는 Claude/GPT/Vision별 dispatch·UNKNOWN·실비 증거·재조회 경로를 구현할 수 없다. 예를 들어 검수 응답 수신 후 DB 쓰기 실패 시 동일 검수 요청을 다시 발송하면 이중 청구가 가능하다. 상세 산정에서 예약과 이미 정산된 동일 시도를 동시에 합산하면 허위 예산 초과가 발생하고, 외부 구독 Worker의 호출을 API 예약 경로로 오인하면 비용·실행 추적이 빠진다. 대본 최적화와 TTS를 반복한 뒤 필수 검수 잔여분이 없어질 수도 있다.
- **수정 요청.** 실행 모드별 책임과 SKU/토큰·프레임 상한, operation 키(요청·단계·하위 작업·입력 버전·시도), 예약→단일 발송→공급자 ID/불명→증거→정산 영수증→저장·재채택을 계약화한다. 같은 operation의 상태 조회와 새 유료 시도를 구별하고 예약은 요청·SYSTEM DAY/MONTH에 원자적으로 반영한다. 남은 필요액에 이미 열린 예약을 중복 포함하지 않는다. 가격·환율·권리·위험 승인 스냅샷 및 검수 실패 비용을 남기고, 상한 초과 후 지출 차단과 정산 재생을 보존한다. Provider ID가 발급되기 전 불명은 운영자 확인까지 격리한다. 예산 최적화 루프는 다음 유료 호출 전에 필수 후속 비용을 포함해 재검사한다.

### RV-03 · HIGH · SCRIPT 내부 승인과 Worker 계약 전환

- 설계 37–72, 130–187, 544–610. WorkerOutputContract.java:45, WorkerInstructions/FrozenPrompts, ProductionStage, ScriptReview 및 ScenesReview, OpenAPI, 승인된 요청 #1 출력 계약 보충 안내.
- **설계 누락 및 이름 혼동. 구현 전 해결 필요.** 현 출력 봉투 식별자는 `worker-output-contract-2`다. 제안 `worker-output-2`가 봉투인지 SCENES 결과 스키마인지 명시되지 않았다. SCRIPT 후보 채택 직후 단계가 끝나면 기존 전이에 의해 SCENES/TTS가 열린다. 검수 도중 재시작·lease 상실 또는 늦은 GPT PASS가 다른 대본에 붙을 수 있다. 별도 검수 DTO를 기존 결정적 `ScriptReview` 클래스와 동일 개념으로 취급하면 역할도 섞인다.
- **수정 요청.** 새 단계 enum 없이도 가능하다. SCRIPT 내부에 후보/검수 대기/수정 대기/승인/차단을 영속화하고 사용자 Worker 제출 및 GPT 채택의 CAS·lease·version 조건을 정의한다. 해시는 모델 응답을 신뢰하지 않고 서버가 계산하며 근거 번들 해시, 리뷰 정책·모델, 후보 revision에 결합한다. 구조화 점수·차단의 우선순위를 검증하고 장애와 불확실 판정은 fail closed한다. 봉투 버전과 stage payload 버전을 분리하고 요청 생성 시 정책 스냅샷에 고정한다. 기존 요청과 동결 안내, 서버 생성 스키마, 입력·결과·오류 OpenAPI, 이전 payload 읽기 및 호환 테스트를 명문화한다. SCENES를 버전된 명세의 원본으로 재사용할 수 있다. 실제 TTS 이후의 샷 배분은 기존 FrozenPlan과 같은 별도 불변 파생 결과로 기록한다.

### RV-04 · HIGH · 실측 음성과 샷 타임라인의 계약

- 설계 168–187, 189–222, 261–268, 317–329. ProductionPlanning 92–95, MediaPlanner 28–29, DynamicScenePlan 34·62, ProductionRequestController 82, ScriptAlignment 15–66, RealMediaWork 205–277·372–396, Shots 231–288, RealComposer 179–202.
- **확인된 현재 제약과 설계 누락. 구현 전 해결 필요.** 전체 PCM 길이는 실측이다. 문장 경계는 pause 검색 또는 비례 추정이고, 기존 TTS는 한 대본 묶음으로 실행된다. 따라서 문장 한 개만 재합성·교체한다는 표는 현재 산출물과 호환되지 않는다. 샷별 anchor/배분 규칙 없는 3샷 목록은 17초 장면의 생성 버킷과 전환 길이를 확정하지 못한다. 기존 렌더 그래프에는 슬로모션과 복제 프레임이 남아 있다. 60초 상한은 길이 평가 외 계약 및 API에도 있다.
- **수정 요청.** 신규 프로필의 타임라인 모드를 고정하고, 문장 ID/샷 anchor·시간 배분·실측 오차 처리·10초 초과 분할과 재명세 상한을 정의한다. 초기에는 대본 단위 재합성 및 해시 기반 파생물 재평가가 실제 경로에 맞는다. segment별 재합성은 저장 단위, 음색/호흡/경계 품질, 재합성 비용까지 입증한 뒤 적용한다. 샘플 기준 누적 경계를 절대 프레임 번호로 한 번씩 양자화하고 전환 겹침을 포함한다. 실제 길이가 부족하면 유료 재시도를 새로 승인하거나 보류한다. 신규 경로는 기존 still fallback·slow/tpad 꼬리를 명시 차단하고 승인된 짧은 연출 정지만 별도 기록한다. 전체 및 개별 스트림 길이, 시작 PTS, 음성 단절과 드리프트, 180초 경계, 자막 동일성을 테스트한다. [YouTube Shorts 상한](https://support.google.com/youtube/answer/15424877)

### RV-05 · HIGH · 하위 결과 선택과 검수·게시 승인 무효화

- 설계 244–260, 289–329, 459–469, 489–525. AGENTS.md:11, ADR-078/084/086/089/091, RealMediaWork의 SCENES·ALIGNMENT 해시 고정.
- **설계 누락. 구현 전 해결 필요.** 제목 변경 시 영상 파일 재사용은 타당하지만 최종 품질 판정 및 게시 패키지 승인까지 유지될 수 있다. 검수 정책만 변경하거나 권리 상태가 하락한 경우도 발송 전 승인 조건이 바뀐다. 이미지 PASS와 영상 발송 사이 이미지/참조 해시가 변경되면 해당 승인이 다른 입력에 전이될 수 있다.
- **수정 요청.** 입력·결과·검수·게시의 의존성 그래프와 세대별 현재 포인터를 정의한다. artifact, 입력, 참조, 검수 정책/모델 및 근거 해시를 채택과 발송 시 재검사한다. 캐릭터 버전·참조/프롬프트 변경 → 이미지부터 하위, 영상 프롬프트 → 영상부터, 목소리/말투 → TTS·실측 계획·자막·렌더, BGM/자막 → 편집·QC, 제목/썸네일 → 의미 일치 QC·패키지/게시 승인, 검수 정책 → 관련 판정과 그 승인을 다시 계산한다. 동일 버킷에서도 시각·행동 의미가 변경되면 기존 영상은 재검토한다. 수정 취소·실패 시 기존 결과·비용 증거는 불변 보관하고 최신 후보의 승인만 분리한다. 최종 사람 승인은 revision과 manifest의 정확한 파일 해시에 귀속한다. 직접 업로드 행위만으로 사람 검토를 추론하지 않는다.

### RV-06 · HIGH · 공급자 성공 후 보존·복구 기간

- 설계 248–268, 299–330, 614–635. FalQueueSupplier 199–245, V2-04 공통 계약 및 기존 비용 복구.
- **설계 누락. 구현 전 해결 필요.** 같은 job을 재조회해도 결과 URL 만료·권한 오류·원격 데이터 삭제 시 파일을 가져오지 못할 수 있다. 성공 비용은 이미 발생한다. 실패로 분류해 자동 재발송하면 이중 비용이 발생한다.
- **수정 요청.** 현행 V2-04의 24시간 최초 고정 복구 기한과 공급자 보존 기간을 대조한다. 사용 가능한 보존 기간 입력과 계정 기본값, 요청 ID·값이 삭제된 응답 증거·현지 파일 hash를 보관하고, 수집 시 원자 저장·검증한다. 만료·삭제는 정산 상태와 별도의 복구 불가 상태로 처리한다. 같은 job 조회 재생은 비과금, 유실 뒤 새 생성은 별도 operation·예약·승인으로 처리한다. 취소 요청의 수락과 작업 미실행/무과금을 구분한다. [fal Queue](https://fal.ai/docs/api-reference/inference-api/queue/submit-path) · [보존 정책](https://fal.ai/docs/documentation/model-apis/media-expiration)

### RV-07 · MEDIUM · 자동 검수 기준 및 U14

- 설계 136–155, 182–187, 281–305. ScriptReview, ScenesReview, RealQc 및 ADR-083/084.
- **개선과 구현 전 운영 조건.** segment 범위·숫자·문자열 검증은 새 사실이나 시각적 함의를 모두 차단하지 못한다. 점수 90과 사용자 일치율만으로 사실성, 조회수, 수익화 또는 영상 결함 탐지율을 보장할 수 없다. 명세가 원문의 장면을 뒷받침하더라도 반대 의미를 묘사하는 영상 사례를 검증해야 한다.
- **수정 요청.** GPT에 버전된 문서·주장·증거를 데이터로 제공하고 검수 근거는 출처 ID 및 대본 구간으로 받는다. scorer와 BLOCK을 독립 검증한다. U14는 결정적 검사를 매번 수행하고, 신규 사실·민감 묘사·대본과 프롬프트 의미 불일치는 위험 기반 사람 검토 또는 한도 있는 의미 검수로 보낸다. U8은 채널·모델·정책별 블라인드 대조, 정상·경계·치명 불량이 섞인 고정 표본, 위험한 오통과/오차단·판정불가율·비용·지연을 측정한다. 예로 치명 결함 표본 60건에서 오통과 0건이면 단측 95% 상한은 약 4.9%다. 허용률은 사용자 결정이며 모델/정책 변경 시 재검증한다. [Gemini 영상 이해](https://ai.google.dev/gemini-api/docs/video-understanding) · [OpenAI Vision](https://developers.openai.com/api/docs/guides/images-vision)

### RV-08 · MEDIUM · Drive 내보내기 재생과 로컬 파일 경계

- 설계 449–487, ADR-090. 재현 조건은 이름 변경 직후 DB 상태 기록 전 종료, 동일 revision 동시 내보내기, 다른 PC의 sync 충돌이다.
- **설계 누락. 전달 구현 전 해결 필요.** 이름이 이미 존재하면 항상 rev-n을 늘리는 동작은 재시도를 신규 버전으로 만들 수 있다. 같은 볼륨이어도 가상/스트리밍 파일시스템에서 원자 이동은 별도 검증이 필요하다. 동기화 폴더에 임시 파일을 쓰면 Drive가 부분 파일도 감지할 수 있다.
- **수정 요청.** 고유 키(request/revision/manifest/target)와 영속 작업, 목적지의 기존 동일 manifest 채택, 서로 다른 revision에만 rev-n 할당, 같은 볼륨의 비동기화 임시 위치 및 원자 rename 가능성 검사를 정의한다. 경로 이탈·재분석 지점·ACL, 부족한 용량, 권한 오류, lock, crash 직후 재시작을 검증한다. 관리자에서 로컬 복사·사용자 클라우드 확인·수동 게시 신고를 각각 표시한다. 실제 업로드/공개 상태의 서버 검증 여부는 별도 표시한다. Drive for Desktop 초기 경로에 API/OAuth 의존성은 없다. [Drive 동기화 상태](https://support.google.com/drive/answer/10838124)

### RV-09 · MEDIUM · 캐릭터 카탈로그의 승인·재현 상태

- 설계 224–246·317–329, `docs/guides/CHARACTER_LIBRARY_GUIDE.md` 및 ADR-078. 기존 tracked tree에 해당 PNG 원본이 없으며 실제 원본 파일·해시·외형을 독립 검증하지 않았다.
- **설계 보완. 카탈로그 구현 전 해결 필요.** 방향별 해시와 ID/버전 고정, NOVA 전용 외형 제약, 미등장 장면 및 다른 캐릭터 지원은 방향이 맞다. 서로 다른 PC에서 승인된 버전의 파일이 누락되거나 여러 캐릭터의 참조가 뒤바뀌면 품질 또는 게시 권리 판정이 깨진다.
- **수정 요청.** 불변 카탈로그 manifest, 캐릭터→방향→파일·해시·참조 순서, 후보 참조 상한, 정책과 권리 범위를 정의한다. 여러 캐릭터의 prompt 순서/역할 대응을 시험하고 누락/손상/접근 거절은 발송 전 차단한다. 기존 버전 복원용 접근 제어 백업과 등록 원자성을 명시한다. 공개 가능 표시는 NOVA 외 사용 캐릭터·음원·이미지 권리도 포함한다. C2PA는 출처 증거로 보존하고 권리 근거는 별도 기록한다. 둥근 발광 구 안테나와 가슴 별 배지를 검수 항목으로 분리한다.

### RV-10 · MEDIUM · 사람 검토의 범위와 운영 절차

- 설계 272–289·489–525, AGENTS.md:11·19–33, DECISIONS.md:515.
- **승인 조건. 자동 운영 전 해결 필요.** AGENTS의 문장 배치는 ADR-091의 게시 맥락 해석을 뒷받침하지만 자동 운영 전환이나 기존에 요구된 사람 검토를 일괄 해제하는 명시 승인이 아니다. 초기 모드와 자동 모드에서 어떤 전이가 사람 판단을 요구하는지 저장 상태가 필요하다.
- **수정 요청.** 개발 CI·독립 리뷰, 설계 승인, 중간 자동 판정, 사람 최종 확인, 외부 수동 게시 기록을 서로 다른 권한/상태로 정한다. 기존 승인 이력과 V2-06 설계 원문 보존은 적절하다. 기존 사람이 확인하던 중간 승인 단계가 바뀌면 ADR-091 및 해당 채널 정책을 사용자가 명시 승인한다. 최종 사람 확인 전에는 자료 열람과 게시 준비 완료를 구분한다.

### RV-11 · LOW · 외부 Skill 복제 지침 및 문서 링크

- 설계 104–128, V2-06_YOUTUBE_LOCALIZATION 말미, V2-05_PAID_OPERATION_OPEN_ITEMS §8~8-2. 원본 tree와 IFNOVA 코드 확인.
- **문서 보완. 첫 지침 팩 적용 전 해결 필요.** 방식 A는 Java Worker의 동결 지시문에 적합하다. 원본 도구는 Python 3 런타임을 전제로 하므로 외부 의존 없음은 추출된 텍스트의 실행 범위로 한정한다. 선행 주석에는 V2-06 업로드와 로고 제거본 요구가 최신 제안과 병존한다.
- **수정 요청.** 전체 파일 경로·full blob ID·추출본 SHA-256을 manifest에 기록하고 MIT 전문과 고지를 배포물에 포함한다. 외부 문서의 도구 실행·다운로드 지시와 내용 데이터는 런타임 지시로 승격하지 않는다. 도구 권한 없이 구조화 출력만 사용하고, IFNOVA 1~3초 훅 및 새 길이 규칙 우선순위를 테스트한다. 앞선 이력은 남기고 현 적용안과 문서 앵커를 명확히 한다. [공식 원본](https://github.com/Jakeschincariol/youtube-agent-skill/tree/a2feb2104981a375ffd4f87ee04f4f5344ac43c6)

## 확인한 기존 구현과 신규 계약

| 영역 | 기준 제품에서 확인 | V2-05B 적용 |
|---|---|---|
| DISCOVER~SCENES | 고정 stage와 사용자 Worker, 동결 지시문, 입력 참조 및 서버 생성 구조 계약. ScriptReview의 근거·숫자·형식 검사와 ScenesReview의 대본 일치 검증 | 재사용. 일반 상식·영상 속 의미까지 완전 검증하는 구조는 아니다. GPT 검수·수정 루프·버전된 승인 기록 추가 |
| TTS | Gemini 3.8 Flash TTS, 원문과 speech_metadata 분리, PCM 길이·alignment 저장, 보수적 최대 비용 및 위험 승인 | 재사용. 문장별 delivery 합성 효과와 문장 경계는 실제 검증. 모델·SKU 바꾸면 승인 재검사 |
| IMAGE/VIDEO | FLUX, FalQueueSupplier의 PNG data URI, Wan 무음·단일 샷·5/10초 정책. 기존 계획의 40~60초 제한 | 이전 프로필 유지. Nano Banana·검수·다중 샷 배분·신규 정책 분기 추가 |
| RENDER/QC | 자막, 음원 라이브러리 및 AudioReadiness, FFmpeg 트림·합성, 단일 AAC/영상 스트림 및 포맷 길이 검사, 일부 모션 검증 | 재사용. 기존 패딩/슬로모션 분기 격리, 시작 이미지/원본 클립의 오디오 스트림 정책 및 각 트랙 시간 검증 추가 |
| 비용 | 요청 비용 서비스, 기존 예약 및 정산 증거, 정산 재생·지출 차단, 유료 발송 전 확인 및 Wan job 재조회 | 비용 서비스 우회 없이 하위 작업에 연결. 새 SKU 및 실행 모드별 증거·복구와 실패 기록 계약 필요 |
| API·DB | 기존 OpenAPI와 스키마에 V2-05B 결과/검수/내보내기/수동 게시 변경 없음 | 신규 적용 프로필·payload, 승인·검수·내보내기·수동 게시 상태, 오류·보류 사유 및 관리자 권한을 계약화. 신규 migration으로만 적용. API 생성 타입 및 legacy row 테스트 |

## 공식 Provider 계약 확인

| 대상 | 공식 확인과 남은 검증 |
|---|---|
| fal Nano Banana | `fal-ai/nano-banana-2/edit`의 `image_urls`와 data URI, 모델 페이지 최대 14장, 9:16, 1K/2K/4K. 1K $0.08, 2K 1.5배, 4K 2배의 표시 단가. 참조 없는 장면은 `fal-ai/nano-banana-2` 별도 SKU. 정확한 전체 HTTP 본문 최대·9:16 실측 픽셀·참조별 부가요금·신규 옵션과 실패별 실청구 UNKNOWN. 2.1은 별도 모델/가격이며 기본 대체를 자동화할 근거 없음. [Edit API](https://fal.ai/models/fal-ai/nano-banana-2/edit/api) · [모델 가격 상세](https://fal.ai/models/fal-ai/nano-banana-2/edit) · [fal 가격표](https://fal.ai/pricing) |
| fal Wan Flash I2V | `wan/v2.6/image-to-video/flash`, `image_url` public URL 또는 data URI(치수 240~7680), `generate_audio=false`, `multi_shots=false`, `enable_prompt_expansion=false`, `negative_prompt` 최대 500자, 720p/1080p, 공급자 5/10/15초와 앱 5/10초를 구분한다. `audio_url` 생략 및 수신 오디오 스트림 검사 필요. [Wan API](https://fal.ai/models/wan/v2.6/image-to-video/flash/api) |
| fal Queue/비용 | submit ID와 status/result/cancel URL, COMPLETED에 실패·취소 포함, Provider의 내부 재시도와 앱 재호출은 다르다. 대기/서버 오류 비과금, 실행된 일부 422 청구 가능. 결과 CDN URL 보존 설정 지원, 계정·모델의 복구 가능 기간과 요청별 비용/정산 거래 연결의 실제 가용성 UNKNOWN. 가격·Usage/Analytics API와 대시보드 집계가 있어도 자동 확정 정산은 검증 필요. [Queue](https://fal.ai/docs/api-reference/inference-api/queue/submit-path) · [가격·Usage](https://fal.ai/docs/documentation/model-apis/pricing) · [보존](https://fal.ai/docs/documentation/model-apis/media-expiration) |
| Gemini TTS/직접 이미지 | 기존 3.8 Flash TTS의 2026년 말 단가 입력 $0.50/1M·오디오 출력 $9/1M 토큰. 2027-01-01 변경 예정이어서 가격 만료 필요. 기존 최대 청구 위험 승인을 이미지·Vision에 전이할 수 없다. 직접 이미지 API는 참조와 모델 옵션을 사용하지만 토큰/결제 모델·정산 경로를 별도 구축해야 한다. fal 경로를 우선 검증하는 방향과 양립한다. [Gemini 가격](https://ai.google.dev/gemini-api/docs/pricing) · [이미지 생성](https://ai.google.dev/gemini-api/docs/image-generation) |
| Gemini Vision | 영상 직접 입력과 기본 1 FPS, 메타데이터에서 FPS 조절. 공식 영상 가이드의 인라인 입력은 100 MB 미만, Files API는 유료 20 GB·무료 2 GB를 표시한다. 선택 API의 별도 전체 요청 한도도 확인한다. 모델별 컨텍스트/파일 수·길이·토큰 비용 제한을 선택 SKU 기준으로 재확인한다. 짧은 외형 변형/빠른 컷은 누락 가능. 구조화 출력은 모델 및 스키마 지원 확인 후 적용한다. [영상 이해](https://ai.google.dev/gemini-api/docs/video-understanding) · [구조화 출력](https://ai.google.dev/gemini-api/docs/structured-output) |
| GPT Vision | 비교 계약은 타임스탬프가 있는 이미지 프레임 입력. 일반 이미지 문서 기준 최대 512 MB/1,500장, 모델별 resize·토큰/컨텍스트가 먼저 제한할 수 있다. 샘플 사이 연속 움직임은 관측되지 않는다. 이미지 입력 토큰+검수 출력 비용을 예약하고 선택 모델의 구조화 출력과 refusal/불완전 응답을 검증한다. [이미지 입력](https://developers.openai.com/api/docs/guides/images-vision) · [구조화 출력](https://developers.openai.com/api/docs/guides/structured-outputs) |
| Pollo | 웹 구독 가격과 API 크레딧을 분리한다. 공식 API Skill 카탈로그에 Nano Banana 2 Lite 및 Wan 2.6 Flash가 보이지만 공식 모델 예시에는 taskId 기반 상태 조회가 있다. 계정 가용성·정확한 API 옵션/가격·실패 과금·외부 이미지 접수는 UNKNOWN이다. API 약관 §5–6은 출력 보유와 제3자 권리 준수 의무를 명시한다. 실제 NOVA 파일의 생성 상품·권리 증빙은 별도 확인한다. 운영 fallback 제외. [API](https://api.pollo.ai/) · [공식 기능 목록](https://github.com/polloaiofficial/skills) · [API 가격](https://api.pollo.ai/pricing) · [API 약관](https://api.pollo.ai/terms-of-service) |

### 외부 Skill 독립 검증

bare clone 및 객체 조회로 `a2feb2104981a375ffd4f87ee04f4f5344ac43c6`의 README, LICENSE 및 tree를 확인했다. Skill 11개와 Python 도구 6개, MIT 및 2026 Jake Schincariol 고지를 검증했다. `yt-script`는 21개 훅과 대본/시청 지속 구성, `yt-package`는 제목·썸네일 짝과 린트, `yt-seo`는 설명·태그·검색어 지침이다. 설계의 5개 blob 접두어가 원본과 일치한다. 원본 설치·도구 실행 없이 단계별 텍스트를 선별하는 구성에 동의한다. Skill의 15초 훅·말속도·도구 호출은 IFNOVA 및 Worker 계약과 충돌할 수 있어 추출 과정에서 제외하거나 우선순위를 명시한다.

## 독립 비용 재계산

환율 **1,851.3 KRW/USD**. 시작 이미지 **1K $0.08/장**. 720p 영상 **표시 $0.05/생성초**, **무음 공식 문구로부터 $0.025/생성초 추정**. 1080p는 **$0.075 / $0.0375**. 계산은 생성 초와 실측 내레이션 초가 같은 이상적 클립 구성으로, TTS 출력 $0.000225/초(약 25원/분)만 더했다. 원 단위 반올림. 45초는 10×4+5, 35초는 10×3+5를 가정했다. 실제 타임라인이 27초라도 생성 10+10+10이면 영상 비용은 30초다.

| 실측/생성 초 | 이미지 | 이미지+TTS 출력 | A 정가 | B 실비 추정 / C 할인 예약 가정 | D 정가 재시도 | D 무음 추정 재시도 |
|---:|---:|---:|---:|---:|---:|---:|
| 15 | 2 | 302 | 1691 | 997 | 2765 | 1608 |
| 20 | 2 | 305 | 2156 | 1230 | 3230 | 1841 |
| 25 | 3 | 455 | 2769 | 1612 | 3843 | 2223 |
| 30 | 6 | 901 | 3678 | 2290 | 4752 | 2901 |
| 30 | 3 | 457 | 3234 | 1845 | 4308 | 2456 |
| 40 | 4 | 609 | 4312 | 2460 | 5385 | 3071 |
| 45 | 5 | 759 | 4925 | 2842 | 5998 | 3453 |
| 50 | 5 | 761 | 5390 | 3075 | 6463 | 3686 |
| 60 | 6 | 914 | 6468 | 3691 | 7541 | 4301 |
| 35 | 4 | 607 | 3847 | 2227 | 4921 | 2838 |

- A는 표시 요율로 예약·정산하는 현 fal 동작의 영상 부분이다. B는 예약에 A 측 정가를 먼저 사용하므로, 표의 30초(10초×3)처럼 정산 추정 1,845원이어도 정가 3,234원이면 전체 잔여 계획 게이트에서 차단될 수 있다. 이미 확보한 실제 정산 차액을 후속 요청에 반영하는 경로도 영속 증거가 선행한다. C는 요율·상한 승인 뒤에만 가능하다. D는 이미지 1장과 영상 10초 1건 추가로 정가 **1,074원**, 무음 추정 **611원**이며 검수 재비용은 미포함이다.
- 설계의 근사 숫자는 반올림 범위에서 재현된다. 45초 2,842원은 검수 등 나머지 전체에 158원만 남기고, 35초 D 추정은 2,838원으로 162원만 남긴다. 25초 A도 231원만 남는다. 따라서 3,000원으로 실제 가능한 길이는 아직 확정할 수 없다.
- 표 제외 항목은 TTS 입력, Claude 조사·대본 작성, Claude 수정, Claude 장면 연출, GPT 대본 검수/재검수, Vision 이미지 검수, Vision 영상/최종 검수, 게시 메타데이터, D 외 재생성, 실행된 실패 비용, 세금·결제 수수료·외부 저장 및 전송이다. 각 API는 버전 고정 모델별 실제 입력/출력 토큰 또는 미디어 단위×단가로 예산 상한과 증거를 산정한다. 구독 Worker는 요청당 API 추가 과금과 구독 비용/사용량 한도/운영 시간의 관계를 별도 표시한다. Drive 방식은 추가 API 개발 없이 시작할 수 있지만 저장 용량·요금과 운영비가 항상 0원인 것은 아니다.
- 실패비용·품질 불합격을 포함한 모든 시도를 동일 요청 원장에 연결한다. 총비용 비교는 실패 샷을 제외한 단순 평균 대신 각 조합의 실제 총비용÷사용 승인 산출물 수로 계산한다. Pollo+Pollo, fal+fal, Pollo 이미지→fal, fal 이미지→Pollo는 외부 이미지 입력/권리/최대 크기와 video 시작 프레임 속성이 확인돼야 성립한다. 같은 prompt/참조·비율·duration을 동결하고 사람 품질·재시도율·실패율을 함께 기록한다. 결과 이름으로 품질 동등성을 추론하지 않는다.

### U16 최소 비용 실청구 검증 계획

1. 먼저 승인된 기존 CSV·S4 요청/응답·기간·프로모션 자료에서 두 요청을 식별할 수 있는지 확인한다. 원본은 Git 밖에 두고 개인정보·키 식별자를 제거한 집계와 SHA-256 연결만 남긴다. 요청 수준 연결이 확보되면 새 호출 필요성을 다시 평가한다.
2. 해결되지 않으면 별도 승인으로 **공개 권리 확인한 시작 이미지 하나**와 720p/5초/무음/단일 샷 요청 **1건**만 허용한다. 사전 정가 예약은 $0.25(약 463원), 공식 추정은 $0.125, 기존 집계에서 산출된 비교 후보는 $0.0625다. 동시 발생 비용 없는 분리된 계정 프로젝트·시간대를 사용하고 재호출 금지. 1080p/10초 확대 또는 유음 대조는 별도 승인을 적용한다.
3. 요청 ID, SKU 옵션 및 가격 페이지 확인 시각, 응답 길이/오디오 스트림, API 사용량과 콘솔/거래 원본의 청구 단위·USD·크레딧·세금·환율을 연결한다. 한 건을 분리해 확인할 수 없으면 UNKNOWN으로 둔다. 차감 확인 전 취소/잔액 변화만으로 성공 청구를 추론하지 않는다. 단일 정상 청구 결과만으로 실패 포함 최대 과금 상한을 승인하지 않는다.

## 추가 테스트와 구현 순서

- **계약과 상태** — 기존 요청 #1 봉투 및 정규 JSON/UTF-8, v1 처리 중 배포와 v2 읽기, lease 만료 후 리뷰 도착, 잘못된 해시·schema/score·refusal, 근거 문서·외부 지침의 명령 삽입, 승인 전에 미디어 예약/발송 불가, 같은 SCRIPT 후보 재채택과 실패 후 상태 복구.
- **타임라인** — 40초 미만과 60초 초과, 180초 경계, 5초/10초 직전·직후, 3샷 부족, 무음이 없는 PCM과 비례 경계, 드문 정지 연출 및 슬로모션 fallback 불가, VFR/오디오 혼입/짧은 영상/경계 드리프트, SRT와 정규화된 문장·PCM 일치, 번인 OFF 및 별도 SRT.
- **비용·저장** — DAY/MONTH/요청 경합과 날짜 경계, price snapshot 만료, 정가 예약으로 차단되나 예상 실비는 한도 내, 실비·예약·취소·실패·품질 불합격 별 비용, 작업별 청구 증거 중복·상충, 응답 전/후 crash, 파일 저장 실패·URL 만료, 재시작에서 중복 생성/정산 방지, 대본 최적화 후 필수 검수 비용 보존.
- **검수·권리** — 잘못된 참조 방향, 멀티 캐릭터, PC 이동/ACL/파일 손상, 짧은 영상의 샘플 사이 외형·텍스트 변형, 정책 변경 후 기존 PASS 재사용 거부, 권리 미확인/취소, 제목 변경 후 기존 게시 승인 거부.
- **전달·호환** — 디스크 부족, 부분 복사, 폴더 이름 충돌, 클라이언트 동기화 실패, Windows 스트리밍 폴더의 move, 성공 직후 프로세스 종료·다른 PC 동시 내보내기. 수동 신고/실제 상태 구분, 자동/예약 게시나 OAuth 경로 호출 0회.
- **권장 순서** — (1) 대상 제품 기준과 IFNOVA 적용 순서, 정책·API 실행 모드, 비용 증거/가격·권리 계약부터 고정. (2) legacy 스키마 보존, 테스트용 SKU와 fake Provider로 영속 실행·Worker 승인 게이트 및 타임라인 계약 검증. (3) 캐릭터·Nano Banana·Vision·Wan와 편집 및 QC를 fake/replay 경로로 통합. (4) 내보내기 및 사람 검토 상태. (5) 별도 승인 시 최소 U16 및 모델/실사용 품질 시험. U16 준비/기존 증거 확인은 초기 단계와 병행하며, 운영 가격·dispatch 활성화는 결과와 승인에 종속한다.
- `origin/v2/05a-fix`는 대상 HEAD의 조상으로 확인했다. `origin/feat/v2-05-ifnova-strategy-2` `f78b67c`와의 `git merge-tree --write-tree`는 TASKS.md 충돌을 보고했다. 실제 병합 없이 확인했다. 문서 충돌 정리와 별개로, WorkerInstructions·MediaFlow·RealItemInputs의 전략 동결 계약을 기준으로 새 프로필의 SCRIPT/TTS 선택 테스트를 먼저 추가한다. 기존 동결 요청에 새 전략을 소급 적용하지 않는다.

## 사용자 결정과 인수인계

- U3 권리 증빙, U5 세부 이미지/Vision 모델, U8 검수 전환 허용 오판율, U9 짧은 연출 정지, U12 Pollo 시험, U14 위험 기반 의미 검수, U15 일일 정책 및 timezone, U16 실청구 시험·이후 가격 승인, U17 채널 길이 및 실행 모드/비용 상한, ADR-091 정책 범위 승인이 남아 있다. 초기 2,000/3,000/90,000원과 일 1편은 후보 설정으로 다룬다.
- Claude는 RV-01~06을 먼저 해소하고, RV-07~11의 적용 조건을 계약·테스트 표에 반영한 다음 동일 기준으로 재검토를 요청한다. 실제 구현 착수와 운영 발송은 각각 승인 항목이다.
- 검증 범위는 Git 참조·문서 diff 및 whitespace, 소스·테스트 정적 확인, 원본 Skill 객체 조회, 공식 공개 문서, 비용 산술이다. 제품 테스트·CI·유료 호출·DB migration·실제 Drive/YouTube·NOVA 원본 검증은 미실행이다. DB 적용 작업은 없으며 운영 DB 상태를 조회하지 않았다. 공유 상태 대신 이 리뷰 보고서에 기록한다. 변경 범위는 이 보고서 한 파일이며 리뷰 브랜치는 `review/v2-05b-codex`다.
