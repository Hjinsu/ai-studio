# V2-05C IMPL10 프롬프트와 출력 계약

예시 주제는 **만약 지구의 중력이 2배가 된다면?**이다. [조립 원문](V2-05C_IMPL10_PROMPTS_RAW.md)은 컴파일한 제품 조립기에서 추출했다. 예시 제목·대본·샷·편집 데이터는 설명용 입력이며, 실제 요청의 승인 상태나 모델 산출물을 재현하지 않는다. HTTP·구독 CLI를 호출하지 않았고 파일 첨부는 fixture 바이트를 본문 표시에서 제외했다.

| 단계 | 조립 위치와 지침 | 동적 입력 및 첨부 | 출력 계약 |
| --- | --- | --- | --- |
| DISCOVER | [WorkerInstructions](../../backend/src/main/java/com/aistudio/production/worker/WorkerInstructions.java) 및 IFNOVA 공통·발굴·선정 지침 | 채널·요청의 후보 발굴 제약. 예시 주제가 검색 결과나 선정 결과를 보장하지 않는다. 파일 첨부 없음. | [WorkerOutputContract](../../backend/src/main/java/com/aistudio/production/worker/WorkerOutputContract.java)의 후보 계약과 Worker draft/review 봉투 |
| RESEARCH | 같은 조립기의 IFNOVA 조사·공통 지침, 검수 규칙 | 서버가 선택한 소재 및 사용 가능한 근거. 파일 첨부 없음. | `ProductionPlanning.Research` 및 독립 검수 결과 |
| SCRIPT | 같은 조립기의 대본·금지 패턴, `attempt-script.md`, 검증된 YouTube Agent `script.md` | 연구 결과와 논거, 언어·채널·타이밍, 재검수 시 이전 판정. 파일 첨부 없음. | `ProductionPlanning.Script`. 채택 뒤 대본·SHA 동결 |
| SCENES | 같은 조립기의 장면·오디오·금지 패턴, `attempt-scenes.md`, 출력 명세 | 승인 대본, 샷·전환 제약, 승인된 NOVA 참조의 버전·뷰 목록. 현재 참조 픽셀을 CLI에 첨부하지 않는다. | `scenes-plan-2`와 `ProductionSpec` |
| Codex 대본 검수 | [SubscriptionCli](../../backend/src/main/java/com/aistudio/localworker/SubscriptionCli.java)의 검수 머리말과 SCRIPT 동결 지침 | 같은 요청의 `request`와 Claude `draft`. 봉투의 draft hash와 승인 결과를 결합한다. | `script-verdict-1`의 verdict·점수·근거와 대본 해시. [ScriptVerdict](../../backend/src/main/java/com/aistudio/production/script/ScriptVerdict.java) |
| Nano Banana | [NanoBananaSceneImages](../../backend/src/main/java/com/aistudio/production/media/product/NanoBananaSceneImages.java)와 [FalQueueSupplier](../../backend/src/main/java/com/aistudio/production/media/provider/FalQueueSupplier.java) | 승인 장면 이미지 프롬프트와 금지 요소, SHA 일치 참조 이미지의 data URI 배열. 9:16·1K·1장, 검색 비활성 | `ProviderInputs.ImageEdit`, fal queue 응답, 청구 후 PNG 원본·정규화본 |
| Wan | [RealItemInputs](../../backend/src/main/java/com/aistudio/production/media/product/RealItemInputs.java)의 `attemptVideo` 및 FalQueueSupplier | 채택된 이미지 SHA와 바이트, 장면 행동 프롬프트, 5·10초 720p. 음성·프롬프트 확장·다중 샷 OFF | `ProviderInputs.Video`, 동일 fal job과 청구 증거, 원본·정규화 영상 |
| Gemini TTS | RealItemInputs와 [GeminiTtsSupplier](../../backend/src/main/java/com/aistudio/production/media/provider/GeminiTtsSupplier.java) | 동결 대본 문장, 훅/일반 음성 스타일, 언어·Puck, 최대 토큰 수. 음성 생성 이전 파일 첨부 없음. | `ProviderInputs.Narration` → 사용량 및 WAV → 48 kHz PCM·측정 정렬 |
| Claude EditPlan | [EditDirector](../../backend/src/main/java/com/aistudio/production/media/product/EditDirector.java), `edit-director-guidance-2`, SubscriptionCli 작성 머리말 | 동결 씬·음성 타임라인, 실제 클립 프레임 수·SHA, 채택된 품질 기록, 제시된 음원 및 사건. Claude CLI에는 이 메타데이터가 전달된다. 실제 미디어 첨부는 미확인이다. | `edit-request-1` → `edit-plan-1`, 서버 validator 검사 |
| Codex EditPlan 검수 | 같은 편집 요청과 SubscriptionCli 검수 머리말 | 같은 요청과 Claude plan 원문. 영상·음성의 직접 감상을 보증하지 않는다. | `edit-review-1`에 plan SHA·revision 바인딩. 검사 9개 모두 PASS이며 이슈 0건이어야 채택 |
| 실제 이미지 및 영상 Vision | U5 미승인. 실제 CLI 프롬프트 조립 경로는 없다. | 승인 참조·생성 이미지, 영상 시작 프레임 및 SHA가 검증된 샘플은 향후 입력 후보. 프레임 추출만으로 모델 검수 또는 음성 검수는 성립하지 않는다. | 기존 Fake `vision-quality-1`과 운영 판정은 별개. [결정 기록](../../DECISIONS.md) |

Worker의 실제 요청 봉투는 [WorkerEnvelopes](../../backend/src/main/java/com/aistudio/production/worker/WorkerEnvelopes.java)가 만든다. 조립 원문의 stage 및 SCRIPT 동적 데이터는 예시이며, 운영에서 쓰는 승인된 소재·근거·대본·결과의 원문은 해당 요청의 교환 파일에서 확인한다. 토큰·API 키·비밀번호는 이 보고서에 없다.
