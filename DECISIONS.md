# 결정 기록

## 2026-12-14 · CHANNEL-PRODUCTION-ENGINE · 행동 기반 제작 계약 제안

기준 커밋 `f7f71f8`. 현행 `v2-media-3`은 V33에서 SHORTS만 허용하며, SCRIPT/SCENES의 세그먼트와 TTS PCM·정렬 결과에서 샷 길이를 구한다. EDIT·RENDER·QC는 기존 세로 1080×1920·30fps 입력과 증거에 의존한다. 같은 버전에서 TTS를 생략하거나 필드의 의미를 바꾸면 기존 동결 요청의 해시·단계 재생 계약과 충돌한다.

- 신규 요청만 별도 버전의 제작 프로필·SCENES·렌더 계약에 진입한다. 채널 설정 revision에서 제작 모드, 콘텐츠 형식, 영상 규격, 미디어 모델과 대체 허용 목록, 음향·자막 설정, 캐릭터 버전·승인 참조, 프롬프트를 동결한다. 기존 비용 정책에서 영상당 한도를 동결하고 기간 예산은 기존 예약 시점에 다시 확인한다. 동결 필드가 없는 요청은 기존 실행 경로를 유지한다.
- 행동 계약은 대본 세그먼트 대신 사건과 샷의 ID, 시작·종료 상태, 생성 전 예상 행동 시간, 카메라, 효과음 후보를 참조한다. TTS 단계·오디오 파일을 만들지 않는다. 생성 후 ffprobe 측정치를 동결해 자르기·전환 프레임을 정하고, 실제 행동 근거를 확인한 이벤트만 효과음의 시간 앵커로 쓴다. 영상 규격을 FFmpeg 비율 유지 스케일·크롭/패딩과 최종 QC에 같은 값으로 전달한다. 기존 EDIT 승인과 최종 해시 기반 MYBOX 전달을 재사용한다.
- 공통 시스템·역할·출력 계약, 채널 창작 지침, 캐릭터 자산 revision의 고정 원문, AI의 샷별 동적 요소를 분리한다. fal에는 채널 미디어 지침과 샷에 실제 필요한 캐릭터 고정 문구·샷 문구를 결합해 보낸다. 검수와 렌더는 보존된 발송 입력·출력 및 해시를 참조한다. 문서에 없는 프롬프트 길이 한계나 임의 절단 규칙을 제품에 넣지 않는다.
- 재사용 경계는 `FalQueueSupplier`의 인증·큐·결과 회수·요청 ID 기반 청구 대조와 `EffectAttemptService`의 예약·발송 permit·불명 결과·정산이다. 새 입력 형식과 과금 단위는 SKU별로 구분한다. 대체 모델은 채널의 동결 허용 목록, 현시점 권리·가격 승인, 예약 성공 및 선행 발송 상태를 모두 충족할 때만 선택한다. 접수 여부가 불명인 작업에는 대체 발송을 허용하지 않는다.
- LongCat Distilled I2V 720p 공식 OpenAPI 요청 범위는 `num_frames` 17~961, `fps` 1~60이다. 162와 30은 각각 기본값이다. fal 공개 요금은 30프레임당 $0.01이다. 예상 예약에는 확인된 최대 과금 프레임을 사용하며, 실제 프레임과 요청 프레임 차이 및 청구 수량 반올림에 대한 근거가 없는 동안 유료 SKU를 열지 않는다. 반환 시 MP4·코덱·해상도·프레임 수·시간을 검사한다. 스키마에는 별도 화면비 인자가 없다. [API](https://fal.ai/models/fal-ai/longcat-video/distilled/image-to-video/720p/api) · [가격](https://fal.ai/models/fal-ai/longcat-video/distilled/image-to-video/720p)
- FLUX.3 Klein 양쪽 공식 OpenAPI는 한 변 256~4096px, 16의 배수, 면적 최대 16,777,216px²를 기재한다. Edit의 `image_urls`는 1~10장이다. 출력 가격은 크기 등급별 장당 $0.008/$0.009/$0.011/$0.014/$0.036이다. 임의 크기에서 적용되는 가격 등급을 추정해 예약하지 않는다. LongCat 및 Klein Text/Edit의 공개 OpenAPI에 `prompt.maxLength`가 없다. 공급자 확인 전에는 앱의 내부 상한을 공급자 한계로 취급하지 않는다. [Text API](https://fal.ai/models/blackforestlabs/flux-3/klein/text-to-image/api) · [Edit API](https://fal.ai/models/blackforestlabs/flux-3/klein/edit-image/api) · [Klein 가격](https://fal.ai/models/blackforestlabs/flux-3/klein/edit-image)
- 사용자가 제공한 신규 창작 프롬프트는 [IFNOVA 2D 설정용 원문](docs/v2/channel-presets/ifnova-2d-prompts.json)에 보존한다. 신규 모드의 해당 단계에 연결한다. 기존 V8-3 계약과 프롬프트는 해당 버전의 요청에서 계속 사용한다. 신규 계약의 수용 시험은 모의 16:9 무언극 → EDIT → QC → MYBOX와 기존 내레이션 회귀다.

## 2026-12-14 · V2-05C-BUDGET-CHANNEL · 혼합 미디어와 기존 산출물 승계

- 적용 범위는 새 요청의 설정 한도와 채널 프롬프트 동결, 기존 클립 전용 계약의 예산 검증이다. v2-media-3은 SCENES 스펙, 이미지 이후의 영상 채택, EDIT 입력, 최종 검수에서 정규화된 샷 클립과 그 해시를 함께 요구한다. 기존 스펙의 필드만 추가하면 실행기가 이미지 단독 샷을 발송·렌더·검수할 수 없다.
- 혼합 미디어 구현 제안은 새 SCENES 계약 버전에서 로컬 스틸과 공급자 클립을 명시하고, 기존 FFmpeg 스틸 연출을 재사용해 양쪽의 해시와 타임라인을 EDIT·QC로 전달하는 방식이다. 이미지 재사용은 동일한 승인 이미지 또는 검증된 소스 해시의 참조로 제한한다. 기존 요청은 현재 버전으로 재생한다.
- 기존 RESEARCH·SCRIPT 승계 제안은 원본 요청 및 채택 해시를 새 제작 요청에 연결하고, 새 요청의 예산·프롬프트·비용 원장을 SCENES 이전에 동결하는 방식이다. 승인된 대본 해시와 연구 근거를 검증하고 출처가 없는 수동 본문 복사는 허용하지 않는다. 원본 요청을 다시 열거나 시도 수를 초기화하는 전이는 추가하지 않았다.

## V2-05C RESEARCH 자동 과학 자료 조사 · 승인·구현 (2026-12-08, Claude Code, Codex 검수 필요)

- 사용자 승인(2026-12-08, 구현 승인): 아래 제안을 구현한다. Claude WebSearch·Codex web_search는 구현하지 않는다. 유료 검색 API, 유료 계정 전환, 선불 크레딧, 자동 결제는 금지한다.
- 구현에서 정한 규칙(IMPLEMENTED, [구현 결과](docs/v2/V2-05C_RESEARCH_EVIDENCE_DESIGN.md#8-구현-결과-2026-12-08)):
  - 수집 시점: SELECT 직전, 로컬 Worker 허브가 근거 상태를 확인하고 백그라운드 스레드 1개에서 수집한다. DB 트랜잭션·요청 lease·Worker 클레임 밖이다.
  - 후보 전환: AUTO는 READY 근거가 있는 최상위 적격 후보를 고른다. 최대 2개 후보(전환 1회)까지 시도하고 둘 다 실패하면 `EVIDENCE_UNAVAILABLE`로 보류한다. MANUAL은 사용자가 고른 후보만 수집하고 실패하면 보류한다(대체하지 않음). 시도한 후보와 사유는 `request_evidence_pack`과 로그에 남는다.
  - 상한: 요청당 외부 호출 30회(후보 전환·재시작에도 초기화하지 않음), 후보당 15회, 질문 4개, 질문당 문서 3건, 묶음당 문서 12건, 문서 본문 64K자, 발췌 문서당 2개·각 1,500자, 1회 수집 150초, 호출당 10초, 응답 512KB, 해제 후 2MB.
  - 무료 사용량 보호: 자료원별 일일 상한(OpenAlex·Crossref 300, arXiv·Wikipedia 100). 429·402·403이면 그 UTC 날짜에 다시 호출하지 않는다(429는 5초 이내 Retry-After일 때만 1회 재시도). 자료원 간격 OpenAlex 0.2초, Crossref 1.1초, arXiv 3.1초, Wikipedia 1초.
  - 연락처: User-Agent는 프로젝트 식별 문자열이다. 선택 설정 `contact-url`은 https 프로젝트 페이지만 허용하고 `@`를 거부한다(개인 이메일 금지). Crossref는 mailto 없이 공개 풀을 쓴다. Wikipedia는 `contact-url`이 없으면 켤 수 없다.
  - 근거 등급: OpenAlex 학술지 논문·Crossref journal-article은 PEER_REVIEWED, arXiv·저장소는 PREPRINT, Wikipedia는 REFERENCE다. 대본 핵심 FACT는 PEER_REVIEWED 문서의 발췌로 뒷받침되어야 한다(`CORE_EVIDENCE_TIER`). 초록·발췌 없는 메타데이터만 있는 항목은 문서가 되지 않는다.
  - 계약: 지시문 4(`ifnova-expert-prompts-4`)는 수집이 켜진 상태에서 만든 요청에만 동결된다. 그 요청의 `ResearchInput`에 `evidence`(묶음 해시·문서·발췌)를 싣고 입력 버전 `research-evidence-1`을 쓴다. 기존 요청의 입력·지시문·SHA·결과는 바뀌지 않는다. 검수는 그 묶음 문서와 실제 전달된 발췌만 인정한다.
  - CLI: `.cmd`·`.bat`·`.ps1` 고정은 해시가 맞아도 거부한다(Worker 실행과 서버 게이트 모두). 실행 파일을 바꾸면 고정 SHA를 다시 등록하고 구독 확인을 새로 등록해야 한다.
- 이전 제안 「RESEARCH 검증 원문 전달」은 이 결정으로 대체한다. `research-verified` 수동 가져오기는 기존 요청용으로 그대로 둔다.
- 사용자 승인(2026-12-08, 설계 단계): What If 방향과 DISCOVER A안, RESEARCH 문서 재로딩·Worker 자료 전달 방향. 단, 사람이 소재마다 자료를 찾거나 등록하지 않는 자동 조사를 목표로 한다. 유료 검색 API는 승인하지 않는다.
- 제안: [설계](docs/v2/V2-05C_RESEARCH_EVIDENCE_DESIGN.md).
  - 서버가 무료 구조화 API(OpenAlex, Crossref, arXiv, Wikipedia)에서 `evidencePlan` 질문으로 자료를 검색한다.
  - 원문은 서버가 허용 도메인에서 직접 가져와 해시와 함께 DB(V29)에 저장한다.
  - 요청별 근거 묶음으로 고정한 뒤 RESEARCH Worker 입력(신규 버전)에 싣는다.
  - AI 웹 도구는 원문 근거로 쓰지 않는다. 출처 후보 제안은 선택 기능이며 기본 OFF다.
  - 기존 검수 규칙, 예산, 12개 역할·9개 Skill, What If 방향은 유지한다.
- 함께 제안: Claude CLI 고정 대상을 `claude.cmd`에서 `claude.exe`로 바꾸고, 배치·스크립트 파일 고정을 거부한다. 집 PC Vision은 신규 시험으로 준비한다.
- Codex 검수 범위: V29와 권한, `ResearchInput` 신규 버전, 채택 비교, 네트워크 경계(SSRF·redirect·상한), 실행기 발행 전 준비와 재시작 복구, 지시문 4, CLI 고정 보호.

## V2-05C RESEARCH 검증 원문 전달 · 제안 (2026-12-08, Claude Code, 사용자 결정 필요)

**문제.** 운영 Worker의 RESEARCH는 현재 구조로는 통과할 수 없다.
- `ResearchReview`는 대본에 쓸 FACT 중 서버 보유 문서(`TrustedDocuments`)의 인용으로 뒷받침되는 것을 최소 1개 요구한다(`CORE_EVIDENCE_INSUFFICIENT`).
- 그런데 Worker 요청 `ResearchInput`에는 서버 보유 문서가 없다. 구독 CLI는 빈 폴더에서 도구 없이 실행되므로 문서 해시·URL·제목·본문 인용을 알 수 없다.
- `LocalTrustedDocuments`는 기동할 때 한 번만 읽는다. 선정 소재가 정해진 뒤 등록한 문서는 재기동 전까지 반영되지 않는다.
- 2026-12-01 요청 #1은 사람이 직접 실행한 Worker가 검증 문서 폴더를 읽어 통과했다. 자동 Worker 경로에는 이 단계가 없다.
- 영향: L2 제작은 DISCOVER 다음 RESEARCH에서 차단되어 요청이 실패한다. 근거 규칙 완화나 FACT 자기 승인은 검증 우회이므로 제안하지 않는다.

**최소 수정안(권장, 공통 계약 변경이므로 Codex 조율 필요).**
1. RESEARCH 발행 직전에 서버가 검증 문서 폴더를 다시 읽는다(기동 시 1회 → 발행·채택 시점).
2. 신규 요청부터 RESEARCH Worker 요청에 서버 보유 문서 목록(`documentHash`, `url`, `title`, `publisher`, `text`)을 데이터로 넣는다. 크기 상한을 두고, 입력 해시에 포함하며, 새 입력 버전을 쓴다. 기존 요청과 진행 중인 요청은 기존 입력을 유지한다.
3. 운영 절차: 선정 소재가 확정되면 관리자가 공식 출처 원문 발췌를 `research-verified`에 등록한 뒤 RESEARCH를 진행한다. 자동 선정과 RESEARCH 사이에 멈출 지점이 필요하므로, 우선 선정 방식 「직접 선택」(MANUAL)으로 운영하는 방안을 검토한다.
4. 검수 규칙(인용 일치, VERIFIED 조건, 핵심 FACT 1개 이상)은 그대로 둔다.

**대안.** 서버가 승인된 공식 출처 URL을 직접 내려받아 보관하는 조회 어댑터를 추가한다. 네트워크 허용 목록과 권리 검토가 필요해 범위가 더 크다.

**결정 전 운영.** L1 DISCOVER 단일 시험은 진행할 수 있다. L2 제작 요청은 이 결정과 구현 전에는 시작하지 않는다.

## V2-05C-WHATIF · DISCOVER A안과 IFNOVA What If 방향 · 사용자 승인(2026-12-08)·구현(IMPLEMENTED)

- DISCOVER 출력은 `assertions: []`로 고정한다. 확인할 사실·원리·인과는 `evidencePlan` 조사 질문으로 넘긴다. Skill의 분류 라벨은 내부 사고용으로 한정한다. `DiscoveryPrompt.java`의 모순 문구를 고쳤다. 서버 차단 규칙·점수·출력 스키마는 유지한다. B안(주장 유형 스키마)은 첫 영상 제작 이후로 보류한다.
- IFNOVA는 과학 엔터테인먼트다. 가정의 실현 가능성이나 직접 연구 여부는 선정·차단 조건이 아니다. 결과 추론에 쓴 실제 원리와 인과를 검증한다. 연구의 네 구분(가상 조건 / 검증 사실 / 추론 / 추측)은 기존 `ClaimKind`(SCENARIO / FACT / HYPOTHESIS / HYPOTHESIS·SCENARIO+uncertainty)로 표현한다.
- 신규 버전 `ifnova-expert-prompts-3`(역할 팩 3 + Skill 팩 `ifnova-expert-skills-2`)을 신규 요청부터 동결한다. v1·v2의 바이트와 SHA는 유지한다. [보고서](docs/reports/V2-05C_WHATIF_PROMPTS_3.md)

## V2-05C 공통 전문가 Skill 지침팩 및 Claude/Codex 자동 전환 · 승인(2026-12-08)·구현(IMPLEMENTED)

사용자가 2026-12-08에 묶음 A와 B의 다섯 가지 계약 변경을 승인했다. 묶음 A는 [PR #20](https://github.com/Hjinsu/ai-studio/pull/20)으로, 묶음 B(V28)는 [PR #21](https://github.com/Hjinsu/ai-studio/pull/21)로 구현했다. 아래 제안 원문은 이력으로 남긴다. 구현에서 확정한 사항은 다음과 같다.

- 슬롯 이름(`worker_run.role`)은 역할로 유지하고, 실제 실행 AI는 `engine`에 별도로 기록한다.
- 기존 grant는 HYBRID로 두고, 신규 grant는 AUTO로 시작한다.
- V25 승인 hash는 그대로 유지한다.
- Vision은 Codex에서만 실행한다.
- 사용 한도 자동 감지는 Claude CLI의 문서화된 문구에 한정한다.


외부 Skill 10곳을 커밋 고정본으로 검토했다. 원문을 복제하지 않고 AI Studio용 공통 지침팩 9개를 직접 작성했다. 이 지침팩은 실행 AI와 무관하게 신규 `ifnova-expert-prompts-2`로 동결한다(묶음 A, DB·승인 변경 없음). jwynia(라이선스 불명확)와 humor-comedian(톤 불일치)은 제외한다. 자동 전환(묶음 B)은 다음 변경을 필요로 하므로 승인 전까지 구현하지 않는다: 역할 슬롯과 엔진 분리, 엔진별 실행 게이트, 승인 claim의 모드·엔진, SCRIPT 판정 `reviewer: codex` 고정 완화, 신규 migration. 두 CLI 모두 비대화형 한도 소진 신호가 공식 계약으로 문서화돼 있지 않다. 그래서 운영자의 엔진 가용성 선언을 1차 전환 근거로 삼는다. [제안 보고서](docs/reports/V2-05C_EXPERT_SKILLS_PROPOSAL.md)


## V2-05C 제작 전문가 프롬프트 · 제안

신규 IFNOVA 요청에서 단계·역할별 창작 및 검수 원문을 선택하고 본문·버전·SHA를 동결한다. 기존 40~60초 목표와 공용 초안 수정 지시가 가변 분량·SCRIPT 판정 계약에 충돌하는 문제는 신규 조립 경로에서 해결한다. 진행 요청은 기존 기획·편집·Vision 경로를 사용한다. EditPlan의 승인된 시간·컷·오디오 권한과 자동 품질 판정 계약을 유지하며, 관리자 UI는 첫 제작 이후 검토한다. [현행 원문과 적용 제안](docs/reports/V2-05C_EXPERT_PROMPTS_PROPOSAL.md)


## Foley 원본 분류와 기술 측정 · 사용자 승인

별도 음원 분류 모델의 도입을 중단한다. 제공자의 원본 파일 설명에 행동과 재질이 명확하고, 원본 및 설치 파일의 SHA-256과 재사용 권리 증거를 확인한 경우만 기술 측정 대상으로 삼는다. FFmpeg의 48 kHz 디코딩과 단일 공격 구간 측정으로 충격 위치를 검증한다. 정보가 부족한 음원은 후보에서 제외한다.

`sound-features-1.json`의 `source`는 제공자 증거와 원본 파일 해시에 연결된다. 기존 사람 청취의 `checkedBy`는 기존 사람 검증에만 사용한다. Claude 편집 입력은 서버가 행동·재질로 제한한 후보와 제공자 물체 유형을 포함한다. 사용 가능한 후보가 없으면 기존 영상 제작이 계속된다.

- UCS는 분류 기준이다. 음원 사용 권리는 각 제공자의 증거로 확인한다. [UCS](https://universalcategorysystem.com/)
- 기존 OpenGameArt CC0 원본과 보관된 권리 페이지를 우선한다. Kenney Impact Sounds와 BVKER Foley는 CC0 보충 후보이며, Kenney 파일 다운로드는 이번 환경에서 HTTP 403이었다. [Kenney](https://kenney.nl/assets/impact-sounds) · [BVKER](https://bvker.com/foley-sound-effects/)
- Freesound CC0 음원 권리와 API 이용 허가는 별개다. 상업적 자동 수집에 무료 API를 사용하지 않는다. Sonniss는 상업 영상 동기화를 허용하지만 효과음 라이브러리로의 재배포를 금지하므로 공통 번들 후보에서 제외한다. [Freesound API 조건](https://freesound.org/docs/api/terms_of_use.html) · [Sonniss 번들 라이선스](https://sonniss.com/gdc-bundle-license/)

## MYBOX 자동 전송 조건 · 사용자 승인

최초 계정·대상 폴더를 운영 PC에서 승인한다. 개별 영상의 업로드 확인을 추가하지 않는다. 자동 전송 대상은 요청·실행 성공, 현행 콘텐츠 revision, 승인 대본과 일치하는 manifest, 기술 QC PASS 및 같은 MP4 SHA-256에 대한 최종 Codex Vision PASS를 모두 갖춘 파일이다. 영상 변경 또는 확인 불능에는 발송을 보류한다. YouTube 게시 권한은 부여하지 않는다. 이 결정은 아래의 개별 최종 승인 제안을 대체한다.

## Foley 자동 모델 검증 계약 · 중단된 이력

`sound-features-1.json`의 선택 조건은 비어 있지 않은 사람 확인자 `checkedBy`와 유효한 48 kHz 충격 샘플을 요구한다. 이 필드에는 자동 분석 출처를 넣지 않는다. 머신 증거는 별도 버전에서 분류 근거와 정책을 모델·모델 해시·레이블 집합·입력 파일 해시와 함께 기록한다.

- YAMNet으로 105개 전체의 대분류와 구간 점수를 확인하고, 세부 행동·물체·재질에는 CLAP의 제로샷 비교를 검토한다. PANNs는 필요 시 이벤트 구간에 사용한다. 모델 원점수와 분류별 보정 신뢰도를 구분한다. [YAMNet](https://www.tensorflow.org/tutorials/audio/transfer_learning_audio) · [CLAP](https://github.com/LAION-AI/CLAP) · [PANNs](https://github.com/qiuqiangkong/audioset_tagging_cnn)
- 카탈로그와 기존 측정표의 파생 태그는 같은 출처다. 여기에 독립 모델의 행동·재질 합의와 단일 충격 발생점 검증을 추가한다. 단순 최대 진폭은 충격 위치 확인으로 사용하지 않는다. 분위기와 공간은 근거가 없을 때 미확인으로 둔다.
- 승인 품질은 라이선스가 확인된 비교 데이터에서 클래스별 정밀도와 판단 보류율로 검증한다. 보정 결과가 부족한 클래스, 상충하는 증거, 재질이나 충격 위치가 불명확한 음원은 제외한다. 제품에는 승인된 증거 집합의 해시만 동결하며 기존 제작 단계는 유지한다.

## MYBOX 최종 승인 계약 · 제안

현재 제작 API가 기록하는 대본 승인과 기술 QC로는 최종 MP4의 사람 승인을 증명할 수 없다. 전달의 선행 조건으로 요청 소유 관리자가 승인한 콘텐츠 revision·실행 ID·최종 MP4 SHA-256을 영속화할 것을 제안한다.

1. 요청 소유자가 기술 QC PASS인 최종 MP4를 승인한다. revision, 실행 또는 파일 해시 변경 시 전송 자격을 다시 확인한다. 자산 저장소 검증과 서버 측 정책 조회를 기존 경로에서 재사용한다.
2. revision·파일 SHA-256·목적지가 같은 전달 기록을 하나만 생성한다. MYBOX 현재 계정과 폴더는 운영 PC 설정에 묶고 상태만 제작 화면에 노출한다. 업로드 응답이 불명확하면 대상 조회 및 다운로드 해시 대조 후에 재시도를 허용한다.
3. 생산 단계 및 비용 정산과 분리한 업로드 재시도와 인증 오류를 정의한다. 실계정 시험은 계정·대상 폴더 승인 후 합성 MP4로 별도 수행한다.

최종 승인 기록의 DB/API/UI 설계를 승인한 뒤 자동 전송 연결을 구현한다.

## 2026-12-07 · Windows 운영 및 결과물 전달

- 최종 운영은 Windows다. 집과 회사의 표준 루트는 `C:/AI-Studio`이며, 설치 ID·DB·비밀·DPAPI·승인은 PC별로 유지한다. 회사는 개발·시험, 집은 개발·운영에 사용한다. Linux 이전은 취소한다.
- IFNOVA 최초 제작은 전략 2, en-US 쇼츠, NOVA 1.0, 자막 OFF, 립싱크 없음이다. 길이는 대본과 실제 내레이션에 맞춘다. 시스템 일간 10,000원·월간 100,000원 및 영상당 3,000원 상한을 적용한다. YouTube 자동 업로드는 금지한다.
- 최종 결과 전달 대상은 네이버 MYBOX다. Google Drive 자동 전달 개발은 종료한다.
- **제안** · MYBOX 전달 전용 이력을 기존 제작 요청 및 승인 revision·파일 SHA에 연결한다. QC PASS 및 승인된 최종 MP4를 `AI-Studio/{channelId}/{yyyy-MM}/{contentId}/`에 전달한다. 동일 revision·동일 SHA는 한 번만 전송하고, 전송 결과가 불명확하면 공식 조회 및 다운로드 해시 대조 후 재시도 가능 여부를 결정한다. 원격 ID·크기·검증 결과와 인증 오류를 제작 화면에서 조회할 수 있도록 한다. 상태·저장 계약과 실패 시 처리 방식의 검토가 남아 있다.

## 2026-12-07 · Windows 환경 및 최초 제작

- 양쪽 PC는 `C:/AI-Studio`를 표준 루트로 사용한다. 회사는 개발·분리된 시험, 집은 개발·상시 운영 전용이다. 비밀, DB, DPAPI, 설치 ID와 승인 기록은 각 PC에 남긴다. Linux 이전 V2-06은 취소한다. 회사 시험에서 쇼츠 전체 제작 기간 한도는 3,000원이다. 예약 환율 1,851.3원/USD는 기존 청구 대조의 보수 기준을 따르며 72시간 유효하다.
- 첫 제작은 주제 미지정, IFNOVA 전략 2와 NOVA 1.0을 사용한다. 3,000원 상한, 구독·청구 증거 및 L1/L2 승인 계약을 유지한다.

## V2-05 Worker 출력 계약 최종 승인과 요청 #1 운영 결정 (2026-12-01 KST, 사용자 결정)

**사용자 승인.** 제품 수정 커밋 `254977c4fb154a6ec6c2e97fffc13597ce07bbd3`의 구현을 APPROVED·DONE으로 기록한다.

승인 근거:
- Claude 최종 독립 검수 `6f4aa73f3e1da048406ba3f3be4d8e36d50ad2ad`. 지정 6항목 적합, 신규 실질 결함 0건. [보고서](docs/reviews/V2-05_WORKER_OUTPUT_CONTRACT_FIX_FINAL_CLAUDE_REVIEW.md)
- 표적 테스트: Codex 165/166 통과·1 건너뜀, Claude 재실행 실패 0
- CI 7/7

비차단 의견 처리:
- **N1**: 운영 절차서에 운영 JAR 기준(`254977c` 포함 승인 브랜치)과 배포 전 `e53ca9c`의 메시지 차이를 명시했다.
- **N2 (BACKLOG)**: 서버가 null 원소를 걸러 내는 관용이 계약에 `원소 null 가능`으로 노출된다(`hookSegmentIds[]`, `scriptClaimIds[]`, `claims[]` 등). 다음 계약 개정에서 "쓰지 않기를 권장" 문구나 관용 축소를 검토한다. 기존 서버 허용 범위를 바꾸므로 별도 설계 승인 대상이다.
- **N3 (BACKLOG)**: 프로필이 없는 요청은 `forStage`로 매 발행 시 현재 번들을 구성한다. 버전이 바뀌면 지시문이 달라질 수 있다. 동결 대상 확대를 향후 검토한다.
- 이번에는 제품 코드를 수정하지 않는다.

기존 요청 #1 운영 결정:
- 요청 #1과 저장된 후보 평가 8건을 유지한다. DISCOVER를 재실행하지 않고 SELECT부터 재개한다.
- 동결 지시문 `worker-instructions-6+ifnova-strategy-1`과 그 해시, 출력 스키마 `worker-output-1`을 유지한다.
- **출력 스키마에 한정한 보충 안내를 허용한다.**
  - 승인 제품의 `worker-output-contract-2` 본문에 #1 전용 머리말을 붙였다.
  - 본문과 SHA-256은 [#1 보충 안내](docs/guides/worker-supplements/ifnova-request-1/README.md)에 기록했다.
    - RESEARCH `41cbf1a51e9575511e4190ec06002824b9d69417a6d8b867c8aef3f9333ab8cc`
    - SCRIPT `cfbb6e94402cb89214bbc18382623fd51ef253d3db6dddedcbff38aa3abd607c`
    - SCENES `3db478a5b780c1aa789356b5a8dad46d8acb3fcb87eb2eab471a500edb790bba`
  - 새 콘텐츠 요구사항이나 전략 변경은 넣지 않았다.
- SCENES의 `subtitleText`는 서버 계약에 따라 `narration`과 일치시킨다. IFNOVA 자체 자막 OFF와 실제 자막 미출력 정책은 유지한다.

배포:
- 집 PC 배포·서버 재시작·외부 봉투 도구 교체는 Codex에 인계한다([배포 인계](docs/handoffs/V2-05_WORKER_OUTPUT_CONTRACT_DEPLOY_HANDOFF.md)).
- 유료 발송, 공급자 활성화, 운영 DB 변경, 업로드, main/integration 병합은 별도 승인 대상으로 유지한다.

## V2-05 음원 사전 검증 최종 승인 (2026-12-01 KST)

사용자가 `review/v2-05-audio-final`의 `5f00151592347e4a859f5c1f772847ac4d16f8b0`를 기준으로 음원 사전 검증을 **APPROVED**로 승인했다. AP-R01~03 CLOSED, 실제 JVM 재시작 복구, 157개 카탈로그로 수행한 격리 Fake E2E 11단계, 미해결 예약 0건과 CI 7/7을 근거로 한다. I2V 발송과 브라우저 재검수는 범위 밖이었다. V2-05와 V2-05A의 기존 APPROVED 및 별도 유료 운영 승인 조건을 유지한다.

운영 카탈로그 r2에서는 `oga-run-cloth`와 `oga-room-fridge`를 격리한다. 전자는 OGA-BY 3.0과 저작자 표기 의무를 기록하고 후자는 직접 청취 후 검토한다. 기존 157개와 증빙을 보존한다. [승인 및 정정 보고서](docs/reports/V2-05_AUDIO_PRECHECK_APPROVAL_AND_CATALOG_R2.md)

## V2-05 / V2-05A 구현 최종 승인 (2026-12-01 KST)

**사용자 승인.** 제품 브랜치 `v2/05-final` **`b85e58e3015632ca26d0db98a9069cb5766221e8`**의 Fake 기반 구현을 APPROVED로 기록한다.

승인 근거:

- 최종 CI run 46457123417 7/7 성공
- Claude 독립 최종 확인 커밋 `87d5879`(`review/v2-05-final`)와 [보고서](docs/reviews/V2-05_FINAL_CLAUDE_REVIEW.md)

판정과 처리:

- B01, H01, H02, H03, H03 관련 M01, A-H01, A-H02, A-H03, A-M01, A-M02, A-L01의 CLOSED 판정을 수용한다. 추가 필수 수정 사항은 없다.
- 출시 비차단 BACKLOG는 보고서 §5대로 보존한다.

운영 범위:

- **실제 유료 운영은 허가하지 않는다.** [사전 검증 계획](docs/v2/V2-05_PAID_OPERATION_READINESS_PLAN.md)의 조건 충족과 별도 사용자 승인 전까지 다음을 유지한다.
  - 실제 발송 스위치 `ai-studio.production.media.real-dispatch-enabled=false`
  - 승인 SKU의 `maximumChargeVerified`·`billingReconciled` 미설정
- 숏폼 범위: IFNOVA와 향후 실제 운영 채널은 숏폼으로 운영한다. 전략 없는 기존 채널의 LONGFORM 지원은 제거하지 않는다. V2-02·V2-04 계약 변경은 승인하지 않는다.
- 신규 유료 API, 운영 DB 변경, 무인 Worker, YouTube 업로드, main/integration 병합, V2-06 착수는 각각 별도 승인 대상이다.

## V2-05 / V2-05A 최종 통합 정책 (2026-12-01 KST)

IFNOVA부터 운영하며 en-US, 글로벌 과학 엔터테인먼트 숏폼, 40~60초, 1080×1920 CFR 30fps, 자체 자막 기본 OFF, 3,000원 상한, Gemini Puck 영어 스타일과 MASTER PROMPT 원문을 유지한다. 향후 운영 채널은 숏폼으로 운용하고 전략 없는 기존 채널의 LONGFORM 및 기존 요청 멱등 재생을 보존한다. V2-02·V2-04 계약을 유지한다. 사용자 실행 Worker, 동결 공급자 모드, 기존 접수 작업 정산 및 보호 실행기 계약을 최종 통합에도 적용한다. 독립 최종 확인과 사용자 승인 후에만 상태를 APPROVED로 변경한다.


## V2-05 잔여 통합 착수 기록

동적 선택은 기존 RENDER item에 입력 해시와 함께 고정한다. I2V 공급자 입력에는 채택된 시작 이미지의 해시를 사용한다. 효과음 승인 V16 레코드는 소유자와 현재 대기 상태 및 소스 해시를 트랜잭션에서 대조하며, 승인 이력은 기존 감사 원장에 남긴다.

2026-11-30 KST. 사용자 수용 기준은 `3878310a62768dafcc5c505d942ccbada858ad58`이다. 기존 `mediaEnabled` 요청의 멱등 키 계약을 보존하고, `pipelineVersion: "v2-media-2"`를 명시한 새 Shorts 요청에 사용자 실행 Worker와 동결 프로필을 연결한다. 통합 검증용 요청 생성 설정은 기본 비활성이다. 미디어 자동 실행은 Worker 선행 단계의 성공 이후 기존 실행기와 비용 포트를 사용한다. 청구 대조 및 운영 승인 조건은 기존 V2-05 최종 설계를 따른다.

| ID | 상태 | 결정 |
|---|---|---|
| ADR-001 | 기준선 | 모듈러 모놀리스, DB 큐, Quartz |
| ADR-002 | 기준선 | 승인 revision/hash 일치 시에만 게시 |
| ADR-003 | 기준선 | 이미지+TTS 우선, 비디오 provider 후순위 |
| ADR-004 | 제안 | 영어 과학 채널, 월 30만원 예산 |
| ADR-005 | 기준선 | Claude/Codex 공통 계약, 작업 상태 Git 관리 |
| ADR-006 | 승인(2026-11-25) | Flyway, Java21, Gradle Wrapper, Docker Compose 포함(로컬 Docker 필수 아님), 버전 T01 고정. Modular Monolith 유지, Redis/Kafka/Kubernetes 미도입 |
| ADR-007 | 승인(2026-11-25) | Java 루트 패키지 `com.aistudio`, 메인 클래스 `AiStudioApplication`, 기능 모듈 중심 구조. 빈 패키지 생성 금지 |
| ADR-008 | 승인(2026-11-25) | `/actuator/health`만 인증 없이 노출, show-details/show-components=never. 다른 Actuator 엔드포인트 외부 노출 금지. Actuator 표준 응답(health 본문, health 하위 경로 빈 본문 404)은 공통 오류 형식과 별도 계약(ADR-024) |
| ADR-009 | 승인(2026-11-25) | Flyway `V1__initial_baseline.sql`(도메인 테이블 없음). baselineOnMigrate 비활성. 적용된 migration 수정 금지. ADR-014에 따라 V2는 collation 수정, T02 도메인 테이블은 V3 이후 |
| ADR-010 | 승인(2026-11-25) | 로컬은 기존 설치 MariaDB 11.8 사용, AI Studio 전용 DB(`ai_studio`)만 사용·기존 DB 변경 금지. profile local/test/docker/prod. Docker Desktop/WSL2 설치 강제 금지. Compose/CI는 MariaDB 11.8 검증 패치 버전 고정. 비밀번호/API Key는 환경변수 |
| ADR-011 | 승인(2026-11-25) | GitHub Actions. Docker 필요 테스트는 Linux job. 단위/통합 테스트 분리, 통합 미실행 시 전체 통과로 기록 금지. Java/React 빌드, 타입 검사, ESLint, 테스트 포함. 응답 `{code,message,traceId,timestamp,details}` (docs/04) |
| ADR-012 | 승인(2026-11-25) | 오류 코드: 기존 11개 유지 + POLICY_VIOLATION(422), BUDGET_EXCEEDED(422), INVALID_STATE_TRANSITION(409), PREREQUISITE_NOT_MET(409), DUPLICATE_RESOURCE(409), NOT_ACCEPTABLE(406), PAYLOAD_TOO_LARGE(413), CLIENT_ERROR. 미분류 HTTP 오류는 실제 상태 유지(미분류 4xx→CLIENT_ERROR, 미분류 5xx→INTERNAL_SERVER_ERROR). details는 항상 배열. 내부 예외 메시지 비노출 |
| ADR-013 | 승인(2026-11-25) | 프로젝트 전용 환경변수는 `AI_STUDIO_` 접두사, 이후 추가 변수도 동일. 배경: 로컬 PC의 다른 프로젝트(stock_analysis) OS 변수 DB_URL/DB_PASSWORD가 .env보다 우선 적용될 위험. 기존 DB_* 변수 변경·삭제 금지, DB_* fallback 금지. 필수 변수 누락 시 기동 중단(변수 이름만 출력). 영향: .env.example, application-*.yml, Compose, CI, README, docs/02·10·13 |
| ADR-014 | 승인(2026-11-25) | DB collation `utf8mb4_unicode_ci` 확정. V1 수정 금지, `V2__fix_database_collation.sql` 추가. T02 도메인 테이블은 V3 이후. 이후 DDL은 CHARSET/COLLATE를 모두 생략하거나 `COLLATE=utf8mb4_unicode_ci`를 명시(MariaDB 11.2+는 CHARSET만 지정하면 uca1400 적용 — 2026-11-25 로컬 11.8.2에서 확인). 로컬 MariaDB 11.8.2, CI/Compose 11.8.8 유지. Flyway 12.4.0의 "MariaDB 11.8 미검증" 경고는 조건부 허용하며 숨기지 않음(Flyway 업그레이드 시 재확인) |
| ADR-015 | 승인(2026-11-25) | (I-01) 핵심 조회·검증 대상은 정규화, 원본 AI 응답과 비핵심 설정만 JSON. content_claim, claim_evidence, claim_verification 설계. 구현 T03~T04 |
| ADR-016 | 승인(2026-11-25) | (I-02) media_asset(파일)과 media_asset_usage(revision/scene 참조) 분리. 파일 SHA-256 기반 중복 저장 방지, 참조 중 파일 삭제 금지, 라이선스 관리 및 재사용 정책. 구현 T03~T05 |
| ADR-017 | 승인(2026-11-25) | (I-03) DB 시간 UTC. 채널 예산은 채널별 예산 시간대, 시스템 예산은 기본 Asia/Seoul. 기간 경계(UTC 시작/종료)를 bucket에 저장, 시간대 변경은 다음 기간부터. budget_policy, budget_bucket, budget_reservation, cost_log, exchange_rate. 시스템/채널/콘텐츠 예산 모두 검사, 비용 예약과 예산 검사는 원자적. 원본 통화·금액, 환율, KRW 환산 금액 기록, DECIMAL. 구현 T02 |
| ADR-018 | 승인(2026-11-25) | (I-04) publish_target, publish_job, publish_attempt 분리. 대상별 게시 중복 방지, 시도 이력 보존. 불확실한 업로드 결과 확인 전 재업로드 금지. 구현 T08 |
| ADR-019 | 승인(2026-11-25) | (I-05) 비용 원장 append-only. 유형 RESERVE, RELEASE, PROVISIONAL, CONFIRM, ADJUSTMENT, REFUND. CONFIRM은 잠정-확정 차액 기록. 예약액은 실제 비용에 중복 합산 금지. 기존 unique(request_key, entry_type) 제거, 이벤트별 고유 event_key. 다회 정산 조정, 환불, 중복 이벤트, 예상액 초과 정산 지원. 구현 T02 |
| ADR-020 | 승인(2026-11-25) | (I-06) content.current_revision_id nullable. 콘텐츠 생성·revision 생성·현재 revision 갱신은 한 트랜잭션. 현재 revision이 해당 콘텐츠에 속하도록 DB 제약. 승인된 revision 수정 금지. 구현 T03 |
| ADR-021 | 승인(2026-11-25) | (I-07) OpenAPI 3.1 계약 `docs/api/openapi.yaml` 관리, 프론트 타입 생성(openapi-typescript 우선 후보). Spring 측 라이브러리는 고정 버전 호환성 확인 후 결정. T02 API: 로그인, 로그아웃, CSRF, 사용자 조회, 채널 CRUD, 채널 설정, 예산 정책 CRUD, 예산 사용량, 비용 원장 조회 |
| ADR-022 | 승인(2026-11-25) | (I-08) 콘텐츠·작업·게시 상태 분리, 전체 허용 상태 전이표와 실패 처리 규칙 설계. Quartz는 일정 실행만, 제작 상태는 자체 DB 큐. Quartz JDBC JobStore 스키마는 Flyway로 관리, 운영 자동 스키마 초기화 금지. 구현 T03 |
| ADR-023 | 승인(2026-11-25) | (I-09) Spring Security 세션 기반 관리자 인증. BCrypt, CSRF 활성, HttpOnly, SameSite=Lax, 유휴 만료 30분. local HTTP Secure=false, 운영 HTTPS Secure=true. 개발은 Vite proxy, 운영은 Spring Boot가 React 정적 파일 제공(동일 출처). 로컬 서버 loopback 바인딩(T01 적용). 초기 관리자 비밀번호 하드코딩 금지. 구현 T02 |
| ADR-024 | 승인(2026-11-25) | 전용 DB 검증을 local/docker/prod 모두 적용(URL 사전 검사 + Flyway 직전 실제 연결 DB 검사, 불허 DB면 즉시 중단). 테스트는 격리 전용 DB(`ai_studio_test` 등 Testcontainers)만 허용. Security 등 필터 단계 오류도 공통 오류 형식(`/error` 컨트롤러, T01 적용). Actuator 표준 응답은 별도 계약 |
| ADR-025 | 승인(2026-11-25) | DB 계정: 로컬 전용 DB는 ALL PRIVILEGES 허용. 운영은 migration 계정(`AI_STUDIO_DB_MIGRATION_USER/PASSWORD`, Flyway 전용)과 앱 계정 분리. 변수 이름은 T01 구현 시 ADR-013 규칙으로 정함 |
| ADR-026 | 승인(2026-11-25, D-01) | 비용 데이터: budget_policy, budget_policy_revision, budget_bucket, budget_reservation, budget_reservation_bucket, cost_log, exchange_rate. reservation=현재 상태, cost_log=불변 이벤트, bucket=잠금·집계. 정책 변경 이력 revision 보존. 예약 검사·생성·원장·bucket 갱신 단일 트랜잭션, 일관 잠금 순서, bucket 동시 생성·중복 요청 경쟁 처리, 외부 호출은 트랜잭션 밖. 같은 key+같은 내용은 멱등, 다른 내용은 409. 원장 UPDATE/DELETE 금지, 운영 앱 계정은 원장 SELECT/INSERT만. 정합성 검사 기능 제공 |
| ADR-027 | 승인(2026-11-25, D-02) | 환율: 관리자 수동 등록(유료 API 금지). 예약 시점 유효 환율 고정, 정산도 동일 환율. 유효기간 기본 72시간(설정 가능), KRW=1. 누락·만료 시 신규 외화 예약 PREREQUISITE_NOT_MET. 실제 결제 환율 차이는 별도 정산 이벤트. 환율 등록·조회 API/UI |
| ADR-028 | 승인(2026-11-25, D-03) | 정산: PROVISIONAL 없는 CONFIRM 허용(기존 반영액 0 기준). PROVISIONAL은 비용 인식과 예약액 이동 원자 처리(계산식은 ADR-056으로 대체). CONFIRM은 최종액-기존 반영액 차액 기록 + 남은 예약 해제. ADJUSTMENT/REFUND는 증감 이력. 예약 상태 ACTIVE, RECONCILIATION_REQUIRED, SETTLED, RELEASED. 과금 불명은 자동 해제 금지. 예상 초과 실비용도 기록, 예산 초과 시 신규 제작 차단. 상태·이벤트 허용 조합과 계산식 문서화 |
| ADR-029 | 승인(2026-11-25, D-04) | 콘텐츠 예산 LIFETIME, revision 변경·재생성 시 초기화 금지. T02는 SYSTEM/CHANNEL 실구현 + 콘텐츠 유형별 기본 한도 설정. 존재하지 않는 content_id 정책·예약 불허. 콘텐츠 FK와 콘텐츠 단위 예약은 T03 |
| ADR-030 | 승인(2026-11-25, D-05) | 정밀도: 원본 금액 DECIMAL(24,12), 환율 DECIMAL(24,10), KRW 금액·집계 DECIMAL(24,6), Java BigDecimal. 예약 CEILING(6), 정산 HALF_UP(6). 저장된 금액 기준 집계(반복 환산 금지). REST 금액·환율은 문자열 |
| ADR-031 | 승인(2026-11-25, D-06) | 초기 관리자: 일회성 CLI, 웹 가입 API·기본 비밀번호 금지. 터미널 숨김 입력, 인자·로그 비노출. 최소 12자, BCrypt cost 12(성능 검증), 72바이트 초과 거부(조용한 잘림 금지). 관리자 존재 시 거부, 동시 생성은 DB 제약+트랜잭션. 비밀번호 재설정 CLI |
| ADR-032 | 승인(2026-11-25, D-07) | OpenAPI 3.1 계약 우선, `docs/api/openapi.yaml` 기준, Spring 호환 계약 검증 라이브러리 조사·고정 후 실제 요청/응답 검증. 금액·환율·BIGINT ID 문자열. 목록 기본 20, 최대 100. 오류 19개·공통 규격 유지. 환율·정책 이력·채널 설정 이력 API 포함 |
| ADR-033 | 승인(2026-11-25, D-08) | openapi-typescript로 타입 생성, 생성물 Git 커밋·직접 수정 금지, CI에서 재생성 diff 검사 |
| ADR-034 | 승인(2026-11-25, D-09) | 채널 물리 삭제 금지, 상태 ACTIVE/PAUSED/ARCHIVED, 보관 채널 비용·성과 보존. channel_config는 불변 버전 이력. 채널 optimistic lock 버전과 설정 revision 번호 구분. 핵심 설정 정규화, Provider 옵션만 JSON |
| ADR-035 | 승인(2026-11-25, D-10) | T02 관리자 UI: 로그인/로그아웃, 기본 대시보드, 채널 목록·등록·수정·보관, 채널 설정·이력, 예산 정책, 예산 사용량, 비용 원장, 환율 등록·조회. 제작·장면·검수 화면은 후속 |
| ADR-036 | 승인(2026-11-25, D-11) | 로그인 제한: login+IP 5회/15분, login 10회/15분, IP 30회/15분, 도달 시 15분 차단·429. 단일 인스턴스 메모리(만료·최대 메모리 관리), 재기동 시 초기화는 알려진 한계. 신뢰할 수 없는 전달 헤더를 IP 판정에 쓰지 않음 |
| ADR-037 | 승인(2026-11-25, D-12) | ADMIN 단일 역할. 세션 인증, CSRF, HttpOnly, SameSite=Lax, 유휴 30분. 로그인 시 세션 ID 교체, 로그아웃 시 세션 폐기. 로그인 화면·정적 파일·CSRF 발급·로그인 API·health만 비인증(로그인 API도 CSRF 검증). 로그인/로그아웃 후 CSRF 재취득. 401/403 공통 형식, 계정 존재 여부 비노출 |
| ADR-038 | 승인(2026-11-25, D-13) | 예산 시간대: UTC 저장, 현재 bucket 경계와 기존 예약 연결 불변, 시간대 변경은 다음 기간부터, 전환 시 기간 중복·누락 금지 및 예산 초기화 우회 방지, 정책·시간대 변경 이력 보존 |
| ADR-039 | 승인(2026-11-25, T2-Q1) | 채널 설정에 content_strategy, target_audience, narration_style, visual_style 추가. default_content_type은 기본 선택값. 합성 고지 기본값은 UI 초기값일 뿐 영상별 판단을 대체하지 않음 |
| ADR-040 | 승인(2026-11-25, T2-Q2) | `frontend/tools/openapi-typescript` 격리 도구(TS 5.9.3, openapi-typescript 7.13.0 고정, 자체 lockfile, 상대 경로, npm ci). 프로젝트 TS 6.0.3 유지. --force/--legacy-peer-deps 금지 |
| ADR-041 | 승인(2026-11-25, T2-Q3) | openapi-request-validator-mockmvc 3.0.0(테스트 classpath 전용), Redocly CLI 2.83.0 |
| ADR-042 | 승인(2026-11-25, T2-Q4) | PAUSED/ARCHIVED 신규 예약 차단, 기존 정산 허용. ARCHIVED 종료 상태(복원·수정 금지). 채널 상태 검사는 예약 트랜잭션 안에서 잠금으로 보호 |
| ADR-043 | 승인(2026-11-25, T2-Q5) | 예산 트랜잭션 READ COMMITTED. 데드락·잠금 대기 초과 시 전체 롤백 후 최초 실행 외 최대 3회 재시도(백오프+jitter). 비즈니스 오류 재시도 금지 |
| ADR-044 | 승인(2026-11-25, T2-Q6) | 세션 쿠키 `AI_STUDIO_SESSION`, HttpOnly, SameSite=Lax, Path=/, 유휴 30분, local/docker Secure=false, prod Secure=true |
| ADR-045 | 승인(2026-11-25, T2-Q7) | T02 IP 판정은 remoteAddr만. 신뢰 프록시는 운영 배포 단계. Docker 개발 포트는 127.0.0.1로 제한 |
| ADR-046 | 승인(2026-11-25, T2-Q8) | 환율 effectiveFrom 과거 최대 5분·미래 최대 7일, 기본 유효 72시간. 가장 최근 발효 환율이 만료되면 이전 환율로 fallback 금지 |
| ADR-047 | 승인(2026-11-25, T2-Q9) | T02는 Vite proxy까지. 운영 JAR 정적 파일 패키징은 배포 단계(ADR-023 최종 구조 유지) |
| ADR-048 | 승인(2026-11-25, T2-Q10) | RELEASED→SETTLED(지연 과금) 허용. 근거·사유·event_key·감사 이력 필수, 기존 이벤트 수정 금지 |
| ADR-049 | 승인(2026-11-25, T2-Q11) | 시간대 변경 자투리를 다음 완전한 기간에 합침. 시간대 효력 시각을 revision에 명시 저장해 bucket 생성 여부와 무관하게 유지 |
| ADR-050 | 승인(2026-11-25, T2-Q12) | 운영 binlog ON 트리거 생성 검증은 배포 전 필수. 앱 계정 SUPER 금지 |
| ADR-051 | 승인(2026-11-25, T2-Q13) | 실패 로그인 ID·IP 기록 허용(비밀번호·토큰·세션 ID 금지). 대량 실패 로그 폭증 방지. 기본 90일 보존 정책 설계, 실제 삭제는 별도 관리 정책 |
| ADR-052 | 승인(2026-11-25, T2-Q14) | 대시보드: 채널 수, 시스템 예산(한도·사용·예약·잔여), 정산 확인 필요 건수, 정합성 검사 상태, 지출 허용 여부. SYSTEM·CHANNEL 중복 합산 금지 |
| ADR-053 | 승인(2026-11-25, F-01) | request_key, event_key, fingerprint, password_hash 등 정확 비교 컬럼은 `utf8mb4_bin`. MigrationConventionTest에 컬럼별 의도적 collation 예외 명시, 대소문자 구분·중복 테스트 |
| ADR-054 | 승인(2026-11-25, F-02) | Fail Closed: SYSTEM DAY·MONTH 활성 정책이 없거나 비활성이면 신규 유료 예약 차단. 미등록·비활성·0원을 무제한으로 해석 금지. 정합성 오류 확인 시 신규 예약 차단 |
| ADR-055 | 승인(2026-11-25, F-03) | budget_control 단일 제어 행. 전역 잠금 순서 budget_control → channel → budget_policy → budget_bucket → budget_reservation → 이벤트 INSERT. 필요한 행만, 역순 금지, 외부 호출은 트랜잭션 밖 |
| ADR-056 | 승인(2026-11-25, F-04) | PROVISIONAL: newCost=K(P), newReserved=max(0, E−newCost), costDelta=newCost−oldCost, reserveDelta=newReserved−oldReserved(양수 허용). ADR-028의 PROVISIONAL 식 대체 |
| ADR-057 | 승인(2026-11-25, F-05) | 원본 통화 조정과 KRW 전용 조정 구분. KRW 전용(FX_DIFFERENCE 등)은 recognized_cost_original 불변. 통화별 환불·조정 규칙과 제약 |
| ADR-058 | 승인(2026-11-25, F-06) | admin_bootstrap 운영 최소 권한(SELECT/INSERT), UPDATE/DELETE 금지 |
| ADR-059 | 승인(2026-11-25, F-07) | channel_config revision 생성 시 channel 행 잠금 + baseRevisionNo 검증, 기존 revision 불변 |
| ADR-060 | 승인(2026-11-25, F-08) | JSON 로그인의 세션 인증 전략·SecurityContext 저장·세션 ID 변경·CSRF 무효화 검증. credential_version으로 비밀번호 변경 후 세션 무효화(시각 비교 단독 금지) |
| ADR-061 | 승인(2026-11-25, F-09) | budget_control.spending_enabled 기본 false, 관리자 긴급 지출 차단. 차단 중에도 기존 정산·조회 허용. 실제 provider 호출은 T07 승인 전 금지 |
| ADR-062 | 승인(2026-11-25, P-T02-01) | OpenAPI는 allOf/anyOf 조합 대신 평탄화된 최종 스키마 사용(검증 라이브러리의 unevaluatedProperties 지원 불완전 실측). 공통 필드 일치·미정의 필드 거부를 OpenApiContractTest로 강제. JSON 구조 불변 |
| ADR-063 | 승인(2026-11-25, T02 통합 승인) | 관리자 UI 디자인 시스템과 기술 선택(Tailwind CSS 4, Lucide, Pretendard 로컬 번들, Radix Dialog·Tooltip·Tabs, clsx, tailwind-merge, Playwright E2E). 전문은 아래 "ADR-063 전문" |
| ADR-064 | 승인(2026-11-25, T02 통합 승인) | Codex 백엔드 수정 RV-01~RV-09(`fix/t02-backend` `6a32c64`)와 Claude 교차 리뷰(`docs/reviews/T02_CLAUDE_BACKEND_REVIEW.md`) 승인, PR #1 통합 승인. RV-07 정합성 코드 `RESERVATION_BUCKET_LINK_MISMATCH` 추가 포함. T02 최종 종료·main 병합 승인은 아님 |
| ADR-066 | 승인(2026-11-25, T02-UI-FIX 수정 지시 범위) | 관리자 UI 표시 규칙 보완(Codex UI 리뷰 UI-RV-01~06, 안전 검토 A02·A03): ① 신규 지출 표시는 관리자 설정과 서버 차단(관리자 차단 또는 정합성 ERROR)을 분리하고 허용을 "예약 가능"으로 단정하지 않는다 ② 보호 조회·변경 요청의 401은 한 번만 세션 만료 처리(CSRF·보호 캐시·변경 요청 정리, 자동 재시도 없음), 로그인 자격 증명 401은 폼 오류 ③ 환율·원장 이벤트는 서버 정렬을 보존(문자열 시각 정렬·Number id 비교 금지) ④ 입력 경계 전용 토큰(대비 3:1 이상) ⑤ 정확히 100%는 "한도 소진" ⑥ lazy 라우트 첫 진입 fallback. API·DB 변경 없음. 상세 `docs/reports/T02_UI_FIX_REPORT.md` |
| ADR-065 | 승인(2026-11-25, P-T02-04 조건부 수용) | CR-01(프록시 뒤 로그인 제한)은 **운영 배포 전 해결 조건**, CR-02(정합성 오류 복구 절차 부재)는 **실제 유료 API 연동 전 복구 절차 마련 조건**으로 수용. T03 선행 제약은 `docs/plans/T03_PLAN.md` |

## 미결 설계 이슈 상태
| ID | 결정 | 상태 | 구현 예정 |
|---|---|---|---|
| I-01 | ADR-015 | 결정됨, 테이블 상세 설계 필요 | T03~T04 |
| I-02 | ADR-016 | 결정됨, 테이블 상세 설계 필요 | T03~T05 |
| I-03 | ADR-017 | 결정됨, T02 계획에 상세안(docs/plans/T02_PLAN.md) | T02 |
| I-04 | ADR-018 | 결정됨, 테이블 상세 설계 필요 | T08 |
| I-05 | ADR-019 | 결정됨, T02 계획에 상세안 | T02 |
| I-06 | ADR-020 | 결정됨 | T03 |
| I-07 | ADR-021 | 결정됨, OpenAPI 파일 T02 작성 | T02 |
| I-08 | ADR-022 | 결정됨, 상태 전이표 작성 필요(T03 착수 전) | T03 |
| I-09 | ADR-023 | 결정됨(loopback은 T01 적용) | T02 |

변경 제안 양식: ID / 배경 / 대안 / 영향 문서·DB·API / 마이그레이션 / 승인 여부. 사용자 승인 전 기준선 변경 금지.

## 변경 제안
### P-T02-01 — OpenAPI 조합 스키마와 추가 필드 검증 책임 분리 (2026-11-25 제안 → **승인(2026-11-25, 대안 A 방향)**, 평탄화로 구현)
- 배경: `ChannelConfig = allOf[ChannelConfigSettings, 메타]`인데 `ChannelConfigSettings`가 `additionalProperties: false`를 명시 → 유효한 ChannelConfig가 존재할 수 없음(ChannelIT 실패). 또한 계약 검증 라이브러리(openapi-request-validator 3.0.0)는 additionalProperties가 없는 스키마에 false를 주입하는데 allOf 하위 스키마마다 주입해 `PageMeta + items` 페이지 응답도 거부.
- 승인 조건: unevaluatedProperties 우선 검토·실측, 지원 불완전 시 평탄화 허용, JSON 구조 불변, 백엔드·DB 불필요 변경 금지, 미정의 필드 검증 유지, skip·검증 비활성화 금지, 테스트 헬퍼 재검토.
- 실측 결과(`OpenApiContractTest`): allOf에 `unevaluatedProperties: false`를 두면 조합 최상위 미정의 필드는 거부되지만, 검증기가 조합 하위로 주입을 중단해 **중첩 스키마(페이지 items[]의 Channel 등)의 미정의 필드를 놓친다** → 지원 불완전. 1차 세션의 테스트 헬퍼(`strictAllOf`, 로딩 시 unevaluatedProperties 자동 부착)도 같은 이유로 중첩 위반을 숨기고 있었음 → **제거**.
- 채택: **평탄화**. `allOf` 10곳(*Page 8개, ChannelConfig, ReservationDetail)을 필드를 명시한 단일 object로 변환. `ChannelConfigSettings`는 원래대로 `additionalProperties: false`(요청 전용 사용). 요청·응답 JSON 구조, 백엔드 코드, DB 변경 없음.
- 중복 정의 보호: `OpenApiContractTest.schemasAreFlatAndConsistentWithTheirBases` — allOf/anyOf 금지, *Page ⊇ PageMeta, ChannelConfig ⊇ ChannelConfigSettings, ReservationDetail ⊇ Reservation(속성 정의 동일 + required 포함). `PageMeta`는 기준 스키마로 유지(Redocly no-unused-components 경고 1건 추가, 의도).
- 검증기 동작 테스트: 정상 허용, 최상위·설정·페이지 항목 내부 미정의 필드 거부, 필수 누락(메타·설정·페이지) 거부, 자료형 오류 거부. 변이 확인(ChannelConfig에 additionalProperties: true + required 제거 → 실패 검출).
- 부수: Gradle 테스트 태스크에 `docs/api/openapi.yaml` 입력 선언(명세만 바뀌면 up-to-date로 계약 테스트가 건너뛰어지던 문제).

### P-T02-02 — gitleaks 오탐 처리 방식 (2026-11-25 제안 → **최종 승인(2026-11-25), 기존 fingerprint 두 건에 한함**)
- 배경: CI gitleaks가 커밋 4b29e7b(이미 원격에 푸시된 WIP 커밋)의 정합성 검사 SQL(두 bucket의 subject 컬럼 비교)을 generic-api-key로 탐지. 비밀값 아님. 푸시된 히스토리 재작성은 파괴적이라 배제.
- 적용(PR #1 CI 통과를 위해 작업 브랜치에 반영, 되돌릴 수 있음): 저장소 루트 `.gitleaksignore`에 **fingerprint(커밋:파일:규칙:줄) 단위**로만 예외 등록, 규칙·워크플로 변경 없음. 항목마다 근거 주석, 주석에 탐지 문자열 인용 금지.
- 대안: `.gitleaks.toml` 경로·정규식 allowlist(범위가 넓어 비권장), 코드 줄에 `gitleaks:allow` 주석(히스토리 탐지는 해결 못 함).
- 승인 여부: **승인** — `.gitleaksignore`의 fingerprint 2건(`4b29e7b…:BudgetMapper.java:generic-api-key:485`, `e0ae07e…:.gitleaksignore:generic-api-key:2`)에 한한다. 새 예외는 별도 승인 필요. 범위 검증: Codex·Claude 리뷰(CI run 45525957400·45526405063·45526843601의 탐지 건수 변화)

### P-T02-03 — UI 개선 중 확인한 API 보완 후보 (2026-11-25 제안 → **보류(후속 작업)**, 2026-11-25 결정)
- 채널 목록에 현재 설정 요약(기본 콘텐츠 유형, 설정 revision 시각) 필드 추가 — 현재 UI는 목록 행마다 `GET /channels/{id}/config`를 호출(N+1).
- 예약 상태별 건수 조회 — 상태 필터 배지용. 현재는 대시보드의 정산 확인 필요 건수만 사용.
- 통화별 현재 환율을 한 번에 조회 — 현재 UI는 목록으로 상태를 계산(서버 판단과 같은 규칙, 표시용).
- 일·월 예산 사용 시계열 — 차트(Recharts 등) 도입의 전제.
- 영향: OpenAPI·백엔드 추가(기존 계약 변경 없음). DB 변경 없음.
- 2026-11-25 T02-UI-FIX 지시에서 사용자 확인 항목 UI-F06·F08·F09·F10도 보류(후속 작업)로 결정. 승인된 UI-F01~F05·F07·F11~F13은 표시 문구로 반영(ADR-066).

### P-T02-04 — 백엔드 교차 리뷰 잠재 위험 (2026-11-25 제안 → **조건부 수용, ADR-065**)
- CR-01: 로그인 동시 인증 상한(전체 4, IP 2)과 실패 차단이 `remoteAddr` 기준 — 역방향 프록시 뒤 운영 배포 시 관리자 전체가 한 IP로 묶인다. 운영 배포 설계(신뢰 프록시, ADR-045 후속)와 함께 결정.
- CR-02: `RESERVATION_BUCKET_LINK_MISMATCH` 발생 시 진단·수동 복구 절차가 없다(자동 수정 금지는 유지). 운영 전 복구 절차 ADR 필요.
- T03 제약: 콘텐츠(LIFETIME)·content bucket 연결 시 링크 검사 확장 필수, 재시도 경계는 상위 트랜잭션 안에서 호출 불가(작업 큐와 예산의 원자성은 멱등 키·아웃박스 등으로 별도 설계), `reserve:`·`reserve-v2:` 이벤트 키 접두사 예약.

### P-T02-05 — 정산 응답 유실과 화면 경계 (2026-11-25 조건부 수용)
- T02-UI-FIX-EXT는 같은 화면에서 예약 ID·멱등 키·확정 본문·확인 상태를 유지한다. 원장 조회는 POST와 분리하고, 관리자가 재시도할 때 같은 키와 본문을 사용한다. 원장에 이미 기록된 키를 확인하면 완료 안내를 표시한다.
- 전체 새로고침·화면 이탈·다른 탭 또는 기기에서 응답을 받지 못한 정산을 수동 재입력하면 별개 이벤트가 될 수 있다. 이 잔여 위험은 T02 종료 판정에 한해 조건부 수용한다.
- T03 설계에서는 서버 중심의 영속 요청 식별·처리 결과 조회 및 복구를 검토한다. **실제 비용 발생 및 유료 API 활성화 전 근본 해결을 완료해야 한다.** 정상적으로 반복하는 별개 조정은 각 요청으로 구별한다.

### T02-FINAL-PATCH — RVX-02-CB 보강 승인 (2026-11-25)

- 최종 리뷰에서 RVX-01·03 및 RVX-02 지연 HTTP 응답 차단을 통과로 확정했다. 승인 범위는 RVX-02-CB 보호 mutation 콜백의 인증 세대 경계에 한정하며 나머지 T02 개발 범위를 동결한다.
- CR-01·CR-02, P-T02-03·P-T02-05 및 T03 선행 설계 제약을 유지한다. 실제 비용 발생 및 유료 API 활성화 전 정산 영속 멱등성과 결과 복구가 필요하다.
- T02는 IMPLEMENTED를 유지한다. [최종 리뷰](docs/reviews/T02_FINAL_REVIEW.md) · [보강 보고서](docs/reports/T02_FINAL_PATCH_REPORT.md)

### T02-FINAL-CLOSE — T02 종료 및 main 병합 승인 (2026-11-25)

- RVX-02-CB의 최종 독립 검토 PASS, 표적 회귀 3/3 및 Vitest 73/73, 새 종료 차단 결함 없음으로 T02 종료를 승인했다. 사용자 실행 승인으로 T02는 DONE이며 [PR #1](https://github.com/Hjinsu/ai-studio/pull/1)은 최종 문서 HEAD의 CI 성공과 병합 조건 충족 후 main에 반영한다. [최종 독립 검토](docs/reviews/T02_FINAL_PATCH_REVIEW.md)
- CR-01·CR-02, P-T02-03 보류, P-T02-05 조건부 수용, UI-F06·F08·F09·F10 보류와 T03 선행 설계 제약을 유지한다. 기존 지출 차단을 유지한다. 실제 비용 발생 및 유료 API 활성화 전에 서버 중심 영속 정산 멱등성 및 결과 복구를 해결해야 한다. T03 착수는 별도 설계 승인 사항이다.

### ADR-063 전문 — 관리자 UI 디자인 시스템과 기술 선택 (승인 2026-11-25)
- **배경**: T02 관리자 화면을 상용 관리자 콘솔 수준으로 개선하고, T03~T10 화면이 같은 규칙을 쓰도록 확장 가능한 디자인 시스템이 필요했다. React 19.3.1·TypeScript 6.0.3·Vite 8.3.8은 유지하고 다운그레이드·의존성 충돌 무시 옵션(--force, --legacy-peer-deps)은 쓰지 않는다.
- **결정**:
  1. 스타일은 Tailwind CSS 4(CSS 우선 설정). 색·반경·그림자·타입 스케일을 라이트(`:root`)/다크(`.dark`) CSS 변수 토큰으로 정의하고 `@theme`에 연결한다. 컴포넌트는 토큰 클래스만 사용한다.
  2. 아이콘은 Lucide React, 접근성 프리미티브는 Radix(Dialog·Tooltip·Tabs)만 사용한다. shadcn/ui는 CLI 생성 대신 같은 패턴(Radix + Tailwind 토큰)으로 필요한 컴포넌트만 `frontend/src/ui`에 직접 작성한다.
  3. 서체는 Pretendard(SIL OFL 1.1)를 npm 패키지로 고정해 Vite가 로컬 번들로 제공한다(외부 CDN 없음, 폰트 바이너리 Git 커밋 없음).
  4. 차트 라이브러리(Recharts)는 채택하지 않는다 — 시계열 API가 없고 예산 미터로 충분하다(P-T02-03 이후 재검토).
  5. 금액·환율은 문자열로만 다루며(`frontend/src/lib/decimal.ts`, BigInt 고정소수점) Number 변환을 금지한다.
  6. 브라우저 E2E는 Playwright로 설치된 Edge 채널을 사용하고 API는 브라우저 네트워크 계층 대역으로 대체한다(실제 백엔드 연동 검증과 구분). CI는 windows-2025 러너의 Edge로 실행한다.
- **고정 의존성(버전과 선택 이유)**:
  | 패키지 | 버전 | 범위 | 이유 |
  |---|---|---|---|
  | tailwindcss / @tailwindcss/vite | 4.3.5 / 4.3.5 | dependencies | 토큰 기반 스타일, Vite 8 peer 지원(`^5.2.0 \|\| ^6 \|\| ^7 \|\| ^8`) |
  | lucide-react | 1.79.0 | dependencies | 일관된 선형 아이콘, React 19 peer |
  | pretendard | 1.3.9 | dependencies | 한국어 가독성, OFL-1.1, 동적 서브셋 로컬 번들 |
  | @radix-ui/react-dialog / -tooltip / -tabs | 1.3.1 / 1.4.1 / 1.2.1 | dependencies | 포커스 가두기·키보드·aria 처리(직접 구현 위험 회피), React 19 peer |
  | clsx / tailwind-merge | 2.1.1 / 3.7.1 | dependencies | 조건부 클래스 결합·충돌 정리 |
  | @playwright/test | 1.65.1 | devDependencies | 실제 브라우저 렌더링 E2E(Node ≥20) |
  | react-router(기존 T02) | 8.5.3 | dependencies | 화면 라우팅·route.lazy 코드 분할 |
  | @testing-library/user-event(기존 T02) | 14.6.13 | devDependencies | 사용자 입력 시뮬레이션 |
- **결과**: 규칙 문서 `docs/design/UI_DESIGN_SYSTEM.md`, AGENTS.md UI 규칙 1줄. 새 UI 라이브러리 추가·임의 색 사용은 ADR 제안이 필요하다.

## T03 최종 설계 결정 반영 (2026-11-25)

사용자가 FD-01~16을 승인했다. 신규 ADR은 승인된 원칙과 명시된 기존 계약 변경을 기록한다. [T03 최종 명세](docs/plans/t03-final/README.md)의 ChatGPT 확인, 최종 명세 승인 및 개발 착수 승인은 별도다.

| ID | 제목 | 승인 결정 |
|---|---|---|
| ADR-067 | 콘텐츠 소유권과 산출물 귀속 | FD-01 및 승인 지시 §5. 콘텐츠 3열 대체 키, Revision은 불변 입력, Run은 산출물 소유. T06 승인 키는 revision_id/run_id/manifest_hash(ADR-002 보완), FAKE 제외. |
| ADR-068 | 큐 상태·취소·종료 | FD-05·16. 취소는 Run 단위 cancel_requested_at. terminal job, 비용·operation 해소와 P12 적용 후 R10. 활성 Run 채널 보관 409(ADR-042 보완). |
| ADR-069 | DAG·재시도·Lease | FD-09~11. 최초 포함 자동 3, 수동 2, DB 유효 Lease ≤2. 제한된 EXPANDER/CHILDREN/BARRIER 계약, 동적 장면 확장은 T04~T05. |
| ADR-070 | 비용과 큐의 전역 잠금 | FD-02·03. budget_control에서 비용·큐로 진행, FK/UNIQUE 부모 포함. 채널 상태 변경 control X. 최상위 비용 TX 유지(ADR-055 확장). |
| ADR-071 | 단일 Dispatch와 영속 복구 | FD-04·05. T03 operation당 최대 1, 확정 커밋만 실행 허가, 조회 재발급 금지, 증거·정산 영수증과 P12 추적. |
| ADR-072 | 콘텐츠 LIFETIME과 한도 하향 | FD-07·12. 활성 전역·채널별 정책을 적용해 첫 예약에서 동결. 누적액 유지, 미허가 초과 집행 제한(ADR-029 보완). |
| ADR-073 | 정합성 Fail Closed | FD-14. 검사 미확정·RUNNING·FAILED·ERROR는 신규 예약/허가 차단, 기존 정산 허용. CR-02 승인 복구 및 실측 유지(ADR-054 보완). |
| ADR-074 | 영속 관리자 정산과 API 전환 | FD-06·15. 영속 의도·guard·receipt, 구 쓰기 409 전환. 기존 오류·ID·금액·시간 형식 유지, OpenAPI 초안 별도 검토(P-T02-05). |
| ADR-075 | Quartz 도입 시점 및 T03 스케줄러 | FD-08. ADR-022의 JDBC JobStore T03 도입 시점만 T08로 변경, T09 재사용. Flyway 관리와 자동 초기화 금지 유지. |
| ADR-076 | FAKE 실행과 실제 공급자 게이트 | FD-13. T03 FAKE 전용. T07 별도 승인과 외부 멱등·복구·비용 안전 검증 전 실제 공급자 활성화 금지. |


## V2-00 — 개발 기준 전환 승인 (2026-11-26 KST)

ChatGPT APPROVE 및 사용자 승인. `dab7013c4557ba87d4440dfc86417344bb2c4e1d`에서 새 v2/integration worktree를 시작한다. T01/T02/T03-B 및 V1~V6 원본을 유지하고 C/D는 파일·테스트 단위로 선별한다. 신규 Migration 번호와 V7 이력 호환은 V2-01에서 결정한다.

v2는 고정 단계 실행, 초기 Worker 1개 및 최대 유효 lease 2개로 시작한다. 소재 선정 전에 제작 요청 ID를 만들고 발굴부터 최종 영상까지 동일한 제작 한도로 보호한다. 예산 초과·중복 호출·불명 결과·재시작·게시 중복 방지 결과를 유지한다. 기존 TX1~TX7, FD, C-G, CD-G는 설계 이력과 검증 참고 자료다. 동등한 안전 결과를 입증하는 단순한 구조를 우선한다.

첫 완료는 소재 입력 없이 제작한 실제 IFNOVA 영어 Shorts 40~60초, 1080×1920과 게시 정보·자동 품질 검사 결과다. FAKE는 검증에 사용한다. 비공개 업로드와 공개 전환은 각각 승인한다. 이번 승인은 문서 전환과 v2/integration 커밋·푸시를 포함한다. V2-01 구현은 별도 착수 승인 대상이다.

## V2-Q01 — 콘텐츠 품질·수익화 요구사항 승인 (2026-11-26 KST)

사용자가 [콘텐츠 품질·수익화 요구사항](docs/v2/05_CONTENT_QUALITY_AND_MONETIZATION.md)을 승인했다. V2-00은 DONE을 유지한다. 단계별 인수 조건에 독창성, 사실·출처·권리, 기술 품질 및 사람 검수를 반영한다. 개선 횟수와 점수 기준은 초기 제안이며 실제 샘플에 따라 조정한다. V2-01 제품 착수는 별도 승인한다.

## V2-01 — 공통 계약 및 착수 승인

ChatGPT APPROVE WITH MINOR FIXES 및 사용자 승인. [구현 계획](docs/v2/V2-01_IMPLEMENTATION_PLAN.md)의 고정 11단계, 세 테이블, V9, 요청별 예산, 증거 충돌 및 불변 영수증을 적용한다. 새 v2/common의 검증 커밋을 두 구현 브랜치의 공동 기준으로 사용한다. v2/integration과 기존 C/D는 보존한다.

## V2-01 — 최종 승인 및 v2/integration 병합

2026-11-26 KST · ChatGPT 최종 검토와 별도 Codex 비용 독립 리뷰가 APPROVE로 완료되어 사용자가 종료와 [PR #4](https://github.com/Hjinsu/ai-studio/pull/4) 병합을 승인했다. 승인 SHA `23626c609dd7526666f6d9b0e8c035babbcf433c`의 [CI](https://github.com/Hjinsu/ai-studio/actions/runs/45737242958) 7/7을 재확인하고 merge commit `37308fbd65d7f3a4a3bf61b454faea629f53f1ca`로 통합했다. V2-01은 DONE이며 V2-02는 별도 착수 승인 대상이다. main 병합, 사용자 DB Migration, 실제 유료 호출, 실행기 기본 활성화 및 YouTube 게시는 이번 승인 범위에 포함되지 않는다.

## V2-02 — 최종 승인 및 v2/integration 병합

2026-11-26 KST · ChatGPT 설계·구현 검토와 별도 Codex 독립 재검토 APPROVE, 기존 HOLD 해소 및 P0/P1 없음으로 사용자가 최종 종료와 [PR #5](https://github.com/Hjinsu/ai-studio/pull/5) 병합을 승인했다. 승인 SHA `9acab98483539402ee61e9695a3d3ccf10b66f00`의 [CI](https://github.com/Hjinsu/ai-studio/actions/runs/45758360558) 7/7과 격리 MariaDB 독립 회귀 17건 통과를 확인했다. `v2/integration`의 merge commit `8ca054dc489d55e763a0f91790366df282550b27`은 승인 SHA와 동일한 Git 트리다. V2-02는 DONE이다. V2-03 구현 착수는 별도 사용자 승인 대상이다.

## V2-02 — 설계 및 착수 승인

ChatGPT APPROVE WITH MINOR FIXES 및 사용자 승인. V10의 `production_discovery` 1개, 기본 AUTO와 선택적 MANUAL, 기본 후보 8개(5~10), 결정론적 FAKE와 [R01~R07 및 소유권](docs/v2/V2-02_IMPLEMENTATION_PLAN.md)을 적용한다. 공통 계약의 검증·푸시를 승인했다. 제품과 안전 브랜치는 같은 공통 HEAD를 출발점으로 사용한다. 최종 통합 병합은 별도 승인 대상이다.

## V2 콘텐츠 제작·품질 정책 개정 (2026-11-26 KST)

사용자 지시에 따라 개인용 YouTube 제작·수익 실험에 맞게 [품질 정책](docs/v2/05_CONTENT_QUALITY_AND_MONETIZATION.md)을 개정한다. 후보 5~10개와 소재·최종 품질 각각 6개 항목 및 100점은 유지한다. 실질 중복은 차단하고 독립 가치가 있는 일부 유사 소재는 감점한다. 불확실 후보는 검수 필요로 분류하고 자동 선정에서 제외한다. 소재 단계에서 질문·가설·가상 시나리오·미검증 주장을 구분하고, 미검증 주장은 RESEARCH 검증 대상으로 넘길 수 있다. 허위 출처와 확인된 오류는 차단하며 실제 출처와 주장별 근거는 RESEARCH·SCRIPT에서 검증한다.

최종 점수 75~100은 사용자 검수, 60~74는 문제 부분 개선 최대 2회, 0~59는 재기획 또는 폐기다. 85점 이상은 내부 우수 목표다. 저작권·사실·기술·정책·실질 반복에 따른 게시 차단과 기존 비용·정합성·승인 계약을 유지한다. 초기 실험은 IFNOVA 영어 Shorts 40~60초 30개, 하루 1~2개, 영상당 2,000원 이내, 게시 전 사용자 검수를 권장 목표로 하고 실제 시청 지속률·조회수·시청자 반응·수익으로 보정한다.

현재 문서 변경을 승인한다. Claude 결합 수정 완료 후 V2-02 종료 전 최소 변경은 실질 중복 차단 유지, 독립 가치가 있는 일부 유사 소재 감점, 새 질문과 관점 허용, 불확실 후보의 검수 필요 분류와 자동 선정 제외, UI의 상태·근거 표시다. 기존 DB와 저장 모델을 우선 사용한다. 미검증 주장 인계는 V2-03, 최종 품질 점수와 부분 개선은 V2-05에서 구현한다. 재발굴, 비용 엔진·실행 안전성·기존 Migration 변경, 신규 테이블·범용 정책 엔진은 이번 범위에서 제외한다.

## V2-03 F05 — 콘텐츠 설명과 미디어 출력 규격 분리 (2026-11-26 KST, 사용자 승인)

- 주변 단어와 절 전체를 사용한 화면비 예외는 사실 비율이 콜론·괄호·긴 대시·쉼표로 분리될 때 검수를 우회했다. SCENES의 장면 설명·이미지 프롬프트·연출 지시는 기존 수치 토크나이저로 해당 장면의 대본 근거와 대조한다. FAKE의 공통 스타일과 프롬프트에는 숫자 없는 세로 구도 지시를 사용한다. 실제 화면비와 해상도는 V2-04의 구조화된 미디어 프로필이 소유한다.
- 새 SCENES 입력에 `scenes-prompt-2`, `scenes-rules-2`, `fake-scenes-2`를 기록한다. RESEARCH·SCRIPT 버전, 파이프라인 버전, 스키마는 유지한다. 고정 입력이 있으면 원래 버전과 해시를 그대로 사용한다. 이미 채택된 결과는 기존 검수 기록으로 조회한다.
- 미적용 영수증은 같은 작업의 저장 응답과 비용 증거로 정산·재생하고 현재 안전 규칙으로 검수한다. 버전 1 응답에 대본 근거 없는 수치가 있으면 정산 영수증을 적용하고 `SCENE_NEW_FACT`로 후속 진행을 차단한다. 예약만 있고 발송 이력이 없는 작업에는 기존 단일 발송 조건이 적용되고, 발송이 확인됐거나 증거가 저장된 작업은 같은 공급자에 다시 요청하지 않는다.

## V2-03 — 최종 승인 및 v2/integration 병합

2026-11-27 KST · 사용자가 최종 집중 리뷰 APPROVE를 수용하고 [PR #6](https://github.com/Hjinsu/ai-studio/pull/6) 병합을 승인했다. 승인 SHA `42cbbcfd2762306e3cd6ec7dced8c6b864325cda`의 [CI](https://github.com/Hjinsu/ai-studio/actions/runs/45830743931) 7/7을 확인했다. 병합 커밋 `0aa11d0ea2eec7333cb901bc0ac140a8b414d82d`의 Git 트리가 승인 SHA와 일치한다. V2-03은 DONE이다. 공급자·소재 발굴 문서 병합은 제안의 기록이며 실제 연동과 유료 호출은 별도 승인 대상이다.

## V2-04 공통 계약 착수 및 고정 캐릭터 보류 (2026-11-27 KST)

사용자는 승인 설계 `18c9b9484d6bc6637252732adb0063e7808ca960`에 따라 `715893fa47a955be399492ddc362b169b528dae3`에서 V2-04 공통 계약 구현, 검증, 공통 SHA 커밋·푸시 및 두 후속 브랜치 분기를 승인했다. V13에서만 신규 미디어 DB 계약을 적용한다.

고정 마스코트 모델링, 복수 화자, 레퍼런스 기반 생성, 캐릭터 일관성 검수와 Blender는 BACKLOG다. 캐릭터 프로필이 비어도 제작 가능해야 하며 스토리텔링·농담·상황 코미디·카메라·자막 강조·음악·효과음은 유지한다. [V2-05 요구사항](docs/v2/V2-05_IFNOVA_CONTENT.md)

## V2-05 상세 설계 승인 대기 (2026-11-27 KST)

사용자 확정 요구사항은 IFNOVA ko-KR, 40~60초, 제작비 상한 3,000 KRW, 과학 코미디와 사건 중심 연출, 자연스러운 한국어 낭독, 실제 피사체 운동이다. 혼합 렌더와 I2V/T2V·절차적 애니메이션은 설계 및 비교 대상이다. 번역·더빙은 V2-06에서 검토한다.

신규 요청 v2-media-2, IMAGE 하위 영상 효과, V14 역할·job ID 확장, 동일 job 조회 복구, 청구 증거 검증을 PROPOSED로 기록한다. 고정 단계 순서를 유지하며 초기 공급자·스타일·음성·출력 프로필과 재생성 UI는 미확정이다. 구현 승인과 실제 유료 검증 승인은 별개다. [계약 제안](docs/v2/V2-05_REPOSITORY_DESIGN.md)

## V2-05 동적 연출과 예산 검증 (2026-11-27 KST)

사용자가 콘텐츠 기반 동적 연출을 확정했다. IFNOVA ko-KR, 40~60초, 총 제작비 상한 3,000원을 유지한다. 이미지 장수, AI 영상 초수, 장면 수·길이, 매체 비율 및 공급자별 배분은 소재별로 결정한다. 기존 15초/30초 AI 영상과 미디어 비율은 비용 비교 사례다.

기존 SCENES 후보 검증, 저비용 대안 비교, 부적합 시 발송 전 보류와 사유 표시를 PROPOSED로 구체화했다. 기존 예약·단일 발송·정산·lease·fencing 계약을 적용한다. [상세 계획 D04/D05](docs/v2/V2-05_IMPLEMENTATION_PLAN.md)

## V2-05 최종 통합 설계 · 승인 대기 (2026-11-28 KST)

사용자 공급자 결정은 Claude 구독 Worker와 Codex 검수, Gemini Flash TTS/Puck, fal FLUX Schnell, Wan I2V Flash 우선이다. 사용자 실행 파일 교환을 지원한다. 무인 반복은 이용 조건 확인 전 비활성화하며 예약은 V2-07 범위다. T2V 기본 OFF, Nano Banana 비용 근거 확보 전 OFF, 기타 공급자는 BACKLOG다. IFNOVA 자체 자막은 기본 OFF다.

편당 3,000원, 기존 lease·fencing·ledger·복구를 유지한다. Gemini TTS 출력 cap 1회 관측은 공식 최대 청구 보장이 아니며, Gemini/fal 실청구 대조는 미완료다. 로컬 상업용 음원과 동작 큐 검수를 채택할 계획이다. 공통·제품 구현 및 운영 활성화는 각각 승인 대기다. [최종 설계](docs/v2/V2-05_FINAL_DESIGN.md)

## V2-05 최종 설계 및 공통 착수 승인 (2026-11-28 KST)

사용자는 `ac193284d127d78154777879c5e77da5266dafd2`의 최종 상세 설계를 승인하고 설계 단계를 종료했다. Codex의 공통 계약과 안전장치 구현을 별도 v2/05-common worktree에 승인했다. 기존 worktree의 미스테이지 삭제는 보존한다. V14 테스트는 격리 DB에 한정한다. 실제 유료 발송, Worker 무인 반복, 유료 API 자동 전환은 비활성화하며 main 및 integration 병합은 별도 승인 대상이다.

### V2-05 Worker 결과 귀속 충돌 · 승인 요청

V10의 `ck_pd_response`는 DISCOVER 응답 존재와 유료 provider_operation 연결을 묶는다. SELECT의 `lockForSelection`도 적용된 유료 receipt를 요구한다. V12의 `production_stage_result`는 operation_id가 PK/FK이며 후속 결과 참조도 operation ID를 해시와 함께 사용한다. 수동 구독 Worker에 가짜 비용 operation을 만들면 승인된 원장·결과 귀속 계약과 충돌한다.

제안은 V10 후보·평가·선정의 단일 경로를 보존하면서 작업 결과가 실제 paid operation 또는 이미 채택한 Worker exchange 중 하나에만 귀속되도록 별도 신규 migration에서 상호 배타적 소유 근거를 추가하는 것이다. 계획 결과 참조에는 출처 종류·ID·본문 해시를 고정한다. 기존 유료 행과 SELECT 잠금·지문·receipt 검증은 보존한다. Worker 채택은 현재 request lease에서 소유권·후보/선정 지문·stage/attempt·검증 결과를 같은 트랜잭션에서 대조한다. 기존 결과 저장소의 핵심 소유권 변경이므로 사용자 승인 전 연결을 중단한다. 구독 작업에 비용 원장을 합성하거나 평행 소재 시스템을 만들지 않는다.

### V2-05 Worker 결과 귀속 승인 (2026-11-28 KST)

사용자가 73095da387f42707a21cd0f5127e8010d2a4b65a의 상호 배타적 소유권 변경안을 승인했다. V10·V12·V14를 보존하고 V15로 유료 operation 또는 채택 Worker exchange 소유권을 추가한다. 기존 receipt와 비용 원장, SELECT 및 선정 지문 검증은 유지한다. 이전 epoch의 Worker 결과는 새 lease에서 적용할 수 없다. 테스트 DB 및 Mock 공급자만 사용한다.

### V2-05 장면 연출 제품 인계 범위 (2026-11-29 KST)

캐릭터 행동·표정·시선·물체 상호작용과 장면별 카메라·편집·효과는 기존 씬 연출 필드로 표현한다. 동적 미디어와 실제 동작 기준 음향 큐는 `DynamicScenePlan`을 재사용한다. 이 범위를 제품 인수 기준에 명시했다. [Claude 인수인계](docs/v2/V2-05_FINAL_CLAUDE_HANDOFF.md#장면-연출과-음향의-제품-구현-범위)

### V2-05 통합 인계 중 결정 (2026-11-30 KST, Claude · 사용자 인계 권한 범위)

- **Worker RESEARCH 근거 저장소**: 승인 설계의 "서버가 보유한 검증 문서(TrustedDocuments)"를 운영자 관리 디렉터리(`ai-studio.production.research.verified-documents-root`, 문서별 url·title·publisher·text·verifiedBy·verifiedAt)로 구현했다. Worker는 쓸 수 없고 텍스트 SHA-256으로만 인용한다. 기존 검수 규칙(RETRIEVED/VERIFIED는 비-fixture 문서, `.invalid` 금지, 인용 일치)은 그대로다. 문서 수집·검증 절차의 운영 정책은 후속 검토 대상이다.
- **공급자 큐 대기 재확인**: 접수된 비동기 job은 `MEDIA_SUPPLIER_QUEUED`로 3초 후 같은 job을 조회한다. 불명 결과는 기존 5분 재확인과 재발송 금지를 유지한다.
- **Fake 공급자 전송**: 로컬 E2E 전용, 명시 설정 시에만 활성, 네트워크·실제 키 미사용, 결과·증거에 FAKE 표시. 운영 설정에 넣지 않는다.

### V2-05A IFNOVA 고정 콘텐츠 전략과 글로벌 영어 전환 (2026-11-30 KST, 사용자 결정 반영)

- 사용자가 IFNOVA를 글로벌 영어(en-US) 채널로 전환했다. 이전의 한국어 IFNOVA 요구사항은 대체한다. 관리자 UI는 한국어, 다른 채널의 언어 설정은 유지한다.
- 사용자 제공 IFNOVA SCIENCE CONTENT MASTER PROMPT v1.0을 원문 그대로 고정 전략으로 사용한다. 카테고리 선택 UI·DB는 두지 않고 채널 설정의 `realMedia.contentStrategy`로 전략 묶음을 고정한다.
- 전략 묶음은 요청 생성 시 SHA-256과 함께 프로필에 동결되며, 번들 내용이 바뀌면 진행 중인 요청에는 발행하지 않는다. 비용·안전·사실 검증·출력 스키마 계약이 전략보다 우선한다.
- 참고 채널 분석은 관찰 가설로 별도 문서에 보존하고 주입하지 않는다. 성과 수치는 기록하지 않는다.
- `ai-studio` 스킬은 읽기·테스트 범위만 좁히고, 비용 원장·lease·fencing·복구 작업의 정확성을 위해 모델은 바꾸지 않는다.

### V2-05A 검수 결함 수정 결정 (2026-11-30 KST, 사용자 승인 범위)

- 고정 전략은 제작 언어와 형식을 선언한다(`ifnova` → en-US, SHORTS). 서버가 채널 저장·언어 변경·요청 생성에서 검증한다. 운영 범위는 IFNOVA 한 채널이며 범용 채널·롱폼 경로와 다른 채널 언어는 바꾸지 않는다.
- Worker 단계별 최종 지시문(원문·버전·SHA-256), 출력 스키마 버전, TTS 스타일은 요청 생성 시 요청 프로필에 동결한다. 이후 배포는 실행 중 요청의 지시문을 바꾸지 않는다. 동결본을 쓸 수 없는 요청은 시도·비용 없이 대기하고 사유를 표시한다.
- 이미 동결된 미디어 입력과 발송된 operation은 원래 계보로만 복구·정산하며 전략 변경을 이유로 재발송하지 않는다.

## V2-05 음원 사전 검증 결함 수정과 유료 운영 준비 결정 (2026-12-01 KST, 사용자 결정)

**음원 사전 검증(AP-R01~R03)**: Codex 독립 검수(`7b125c7`, [검수](docs/reviews/V2-05_AUDIO_PRECHECK_CODEX_REVIEW.md))를 수용했다.

- 사전 검증은 RENDER의 `CueSheet.resolve`를 그대로 재사용한다. 동결 프로필의 분위기, 범주, 태그, 큐 순서, 중복 금지, 이미 선택된 음원을 모두 RENDER와 같게 쓴다.
- 승인된 최소안의 "동결 item이 있으면 건너뛴다"를 다음으로 교체한다. **operation이 없는 item(신규 예약·발송이 가능한 유일한 경우)을 예약하기 직전에 검사한다.** operation이 있는 item은 기존 계약대로 조회·정산·UNKNOWN 복구만 한다.
- IMAGE 발송 직전 검사는 TTS 정렬 실측(장면 길이·구간 범위)으로 RENDER와 같은 타임라인을 만든다. 화면 속 행동 시각은 생성 전에 확정할 수 없으므로, 기존 렌더 후 큐 검수 계약을 유지한다.

**비용·권리**(근거는 `v2/05-paid-readiness-review` `aec4255`의 청구 대조·권리 검토 보고서):

- fal 3개 SKU와 Gemini TTS의 **집계 단위 청구 대조 결과를 수용한다.**
  - `billingReconciled`는 "집계 단위 청구 대조" 계약을 충족한 이 SKU들에 대해 **승인 가능**으로 기록한다.
  - 운영 DB와 운영 설정은 바꾸지 않았다. 호출 단위 대조와 세금·수수료는 미확인 범위로 남긴다.
- Gemini TTS `maximumChargeVerified=false`를 유지한다. 공식 문서에 청구 상한 보장 문구가 없다.
- Cloud TTS Chirp 3: HD 신규 연동은 **보류**한다.
- Wan I2V 무음 영상의 25% 과금 근거는 기록한다. 그러나 최대 예약은 요청 초 × 정가 단가로 유지한다.
  - 운영 어댑터 `FalQueueSupplier`는 `generate_audio=false`를 무조건 보낸다(`SupplierContractTest` 검증).
- 공급자 산출물의 상업 이용·외부 게시 근거는 별도 권리 확인 항목으로 유지한다. Gemini는 명시적 허용 문구가 없고, fal 약관 §4(a)와 Wan 라이선스명이 미확인이다.
- Gemini TTS 2027-01-01 단가 2배 인상: 현재 가격 버전의 `validUntil`은 2026-12-31 이전으로 둔다. 2027년 운영에는 새 가격 버전이 필요하다([계획 §3](docs/v2/V2-05_PAID_OPERATION_READINESS_PLAN.md)).

## V2-05 Gemini TTS 제한적 청구 위험 수용과 Wan 요청 길이 (2026-12-01 KST, 사용자 결정)

**Gemini TTS**:

- Gemini TTS의 실제 사용 비용이 낮다는 점을 고려해, 사용자가 **제한적 청구 위험을 수용**했다.
- 기존 `gemini-3.8-flash-tts`와 Puck 음성을 유지한다. **`maximumChargeVerified=false`는 바꾸지 않는다.**
- 공식 최대 청구 보장과 사용자 위험 수용은 별도 정책으로 관리한다.
- 수용 기록(수용자, 시작·종료 시각, 결정 참조)이 있고, 그 기간이 가격 유효 기간 안일 때만 이 SKU의 발송을 허용한다.
- 다른 공급자와 모델로 확대하지 않는다. 사용자 수용은 실제 모델, SKU, 가격 버전과 가격 만료 시각, 승인 범위·결정 참조를 함께 고정한다.
- **유지하는 통제**:
  - 영상당 3,000원 운영 예산, 요청별 보수적 예약, 입력·출력 토큰 제한, 가격 유효 기간 검증
  - 자동 재호출 금지, UNKNOWN 자동 재발송 금지, 실제 사용량·비용 기록
  - 예약 초과 정산 시 후속 유료 발송 차단
  - 위험 수용에 기대어 발송권을 발급할 때 결정과 비용 계약을 기존 불변 감사 원장에 같은 트랜잭션으로 기록한다. 응답 및 자산 증거에도 해당 결정 참조를 사용한다.
- **3,000원은 운영 예산이며, TTS 청구 불확실성을 포함한 절대 보장 상한이 아니다.**
- 최초 운영은 사용자 직접 승인 방식으로 제한한다.
- Chirp 3: HD 신규 연동과 추가 유료 Spike는 하지 않는다.

**Wan I2V**:

- 공식 입력 스키마(`duration` enum 5·10·15)에 맞춰 초기 운영은 **5초와 10초만** 생성 요청한다.
- 필요한 장면 길이와 생성 요청 길이를 분리한다. 생성 클립이 장면보다 길면 편집에서 장면 길이로 자른다.
- 최종 사용자 결정(PP-R03): 필요한 움직임이 5초 이하면 5초, 5초를 초과하고 10초 이하면 10초를 생성한다. 5.1초 장면을 5초 생성과 자동 정지로 대체하지 않는다. 10초를 넘는 움직임은 검토된 장면의 분할 또는 대체 연출을 사용한다. 명시된 정지 연출과 비용 부족 시 기존 대체·대기는 허용한다.
- 견적, 예약, 동결 입력, 실제 payload는 모두 같은 생성 길이를 쓴다. 허용되지 않는 길이는 예약·발송 전에 차단한다(`PROVIDER_VIDEO_DURATION_UNSUPPORTED`).
- `generate_audio=false`를 유지하고, 무음 할인으로 최대 예약을 낮추지 않는다.
- 잘린 부분에만 주된 움직임이 있으면 자동 확정하지 않고, 기존 움직임·큐 검수로 보낸다.

**FLUX·Wan 비용**:

- 공식 가격과 요청 규격을 근거로 보수적 예약을 유지한다.
- 실패·취소 과금이 불확실한 경우를 0원으로 간주하지 않는다(예약 최대액 정산).
- 실제 공급자 활성화 승인은 별도다. 공급자 문의 문안과 공식 근거는 보존한다.

## V2-05 유료 운영 정책 제품 구현 최종 승인 (2026-12-01 KST)

**사용자 승인.** PP-R01~R03 및 Wan 길이 계약의 제품 구현을 APPROVED로 기록한다.

- **운영 기준**: 브랜치 `review/v2-05-paid-policy-final`, 승인 기준 SHA `a5110247065881689c275ed95e84fa7b7802c889`.
  - 제품 코드는 `cb2837b8d39efe70019d4df2817d8b79f97ac5ec`과 동일하다.
  - CI run 46583455926 7/7 성공.
- **근거**:
  - [Claude 최종 독립 검수](docs/reviews/V2-05_PAID_POLICY_FINAL_CLAUDE_REVIEW.md): PP-R01~R03 CLOSED, 출시 차단 결함 없음
  - [Codex 검수](docs/reviews/V2-05_PAID_POLICY_FINAL_CODEX_REVIEW.md), [PP 수정 보고서](docs/reports/V2-05_PAID_POLICY_PP_FIX_REPORT.md)
- **Wan 길이 계약 충족**: 필요 5초 이하는 5초, 5초 초과 10초 이하는 10초를 생성한다. 정지는 명시 연출만 허용한다. 견적·예약·동결·payload가 일치하고, `generate_audio=false`와 정가 예약을 유지한다.
- **운영 DB 리허설**: Codex `1c619d5`(`docs/v2-05-company-db-rehearsal`). 결과는 최종 제품에 유효하다.
  - 리허설 제품 기준 `cb2837b`과 최종 기준 사이에 migration·운영 기동 관련 변경이 없다.
  - 리허설 문서는 운영 기준 브랜치에 보존했다.
- **유지**: 기존 V2-05·V2-05A·음원 사전 검증 APPROVED. Gemini `maximumChargeVerified=false`. 3,000원은 운영 예산이며 절대 상한이 아니다.
- **별도 승인으로 남는 것**: 실제 공급자 권리 승인, 유료 발송(`real-dispatch-enabled`) 승인, 운영 DB migration 적용, FLUX·Wan `maximumChargeVerified`, 업로드, main/integration 병합.
- **BACKLOG(출시 비차단, 보존)**:
  1. 길이 계약 이전 Wan 동결 입력:
     - 미발송 비허용 길이는 견적에서 차단(지출 0)되므로 새 요청으로 진행한다.
     - 이미 접수된 레거시 길이 작업의 끝까지 복구하는 회귀를 보강한다.
  2. 필요 5초를 넘는 슬로모션 장면은 사용 구간과 무관하게 10초를 생성·예약한다. 비용 효율 개선은 별도 정책 결정이다.
  3. JVM 재시작 뒤 승인 감사 유지 시험을 저장소 안 회귀로 옮긴다.

## V2-05B 참조 이미지 기반 영상 제작 설계 제안 (2026-12-02 KST)

**상태: PROPOSED.** 사용자 승인 전이며 구현에 착수하지 않는다. 승인 전까지 [V2-05 최종 상세 설계](docs/v2/V2-05_FINAL_DESIGN.md)와 운영 제품 `254977c`가 유효하다. 상세는 [V2-05B 설계](docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md)에 있다.

- **배경**: 사용자의 Pollo.ai 시험에서 캐릭터 시트를 참조로 쓴 Nano Banana 이미지 → Wan 2.6 Flash I2V 결과가 만족스러웠다. 반면 기존 FLUX.1 Schnell 텍스트 전용 이미지는 캐릭터 외형 불일치와 NOVA 입 없는 디자인 미준수를 보였다.
- **판단**: 영상 엔진이 아니라 시작 이미지 생성 방식을 바꾼다.
- **NOVA v1.0**: 사용자가 2026-12-02 기본 운영 캐릭터로 확정했다. 마스터 레퍼런스는 사용자가 POLLO AI 로고를 제거한 캐릭터 시트다.

| ADR | 결정(제안) | 바뀌는 기존 결정 |
|---|---|---|
| ADR-077 | 새 요청의 시작 이미지는 참조 이미지 입력 모델로 만든다. 우선 검증 대상은 fal `fal-ai/nano-banana-2/edit`이고, `google/nano-banana-2.1/edit`과 Gemini 직접 API는 대안이다. 모델 ID·단가는 승인 SKU 설정에 두고 코드에 하드코딩하지 않는다. FLUX.1 Schnell은 기본 시작 이미지 경로에서 제외하고 기존 요청 재현용으로만 남긴다 | V2-05 최종 설계의 이미지 공급자(fal FLUX Schnell), "Nano Banana 비용 사양 충돌 해소 전 OFF" |
| ADR-078 | 캐릭터 라이브러리(Git 밖, 카탈로그·SHA-256·권리 증빙, 음원 라이브러리 방식)와 캐릭터 프로필을 둔다. NOVA v1.0을 기본 캐릭터로 하고 주제별 선택은 `APPROVED` 캐릭터만 가능하다. 캐릭터 ID·버전·지문은 요청에 동결하고, 시작 이미지 계보에 참조 해시를 남긴다. 입·코 금지는 NOVA 프로필 제약이다 | V2-04·V2-05의 "고정 캐릭터·레퍼런스 기반 생성·캐릭터 일관성 검수는 BACKLOG", "캐릭터 프로필 없이 제작 가능"(캐릭터 없는 장면은 계속 가능) |
| ADR-079 | 시작 이미지 검증 게이트. I2V 발송 전에 결정적 형식 검사를 하고, 캐릭터 일관성·프롬프트 일치는 초기에 사람이 승인한다. 승인은 이미지 SHA-256에 묶인다. 검증 실패·미승인 이미지로는 영상을 발송하지 않는다. 재생성은 사람이 요청한 경우에만 한다 | 없음(신규 단계, 기존 검수 대기 흐름 확장) |
| ADR-080 | 새 프로필에서 로컬 이미지 중첩 애니메이션(`PROCEDURAL_ANIMATION`, 크로마키 피사체)과 립싱크를 쓰지 않는다. 길이 보정 목적으로도 다시 도입하지 않는다. 10초 초과 장면은 샷 분할을 우선하고, 길이 맞춤용 암묵적 속도 조절은 하지 않는다. 기존 enum·과거 데이터는 보존한다 | V2-05의 "실제 AI 클립과 자체 절차적 애니메이션" 혼합 |
| ADR-081 | 기본 영상 Provider는 fal로 유지한다. Pollo.ai는 품질 비교 대상(A/B 4조합)으로만 쓴다. 웹 크레딧 요금과 API 요금을 섞지 않는다. Pollo 운영 연동은 비교 결과 뒤 별도 승인이다 | 없음 |

**유지되는 계약**:

- 비용: T02 원장·예산·예약·정산·멱등성, V2-04·V2-05 비용 계약
- 영상: Wan 5·10초 생성 계약(PP-R03), 무음 생성, 무음 할인으로 최대 예약을 낮추지 않음
- 공급자: Gemini `maximumChargeVerified=false`
- Worker: 기존 요청의 동결 지시문과 출력 계약

**사용자 결정 필요**: 설계 §11의 U1~U12. 예: YouTube Agent Skill의 실체, 우선 이미지 모델, NOVA 로고 제거본과 권리 증빙, 재생성 상한, Pollo 비교 시험의 예산.

### V2-05B 2차 통합 설계 제안 (2026-12-02 KST)

**상태: PROPOSED.** 1차 ADR-077~081을 유지하고 아래를 추가·보완한다. 상세는 [V2-05B 설계(2차 통합본)](docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md)와 [캐릭터 라이브러리 가이드](docs/guides/CHARACTER_LIBRARY_GUIDE.md)에 있다.

**사용자 확정(2026-12-02)**:

- 자동화 운영 목표. 최종 게시 승인은 사용자가 유지한다.
- YouTube Agent Skill 활용
- 대본은 Claude가 작성하고 GPT가 독립 검수한다. 실패하면 Claude가 수정한다.
- Codex는 개발·리뷰 담당이며 제작 런타임에 들어가지 않는다.
- NOVA v1.0 공식 리소스 6종을 확정했다. 재디자인·수정은 금지한다.
- Vision AI 자동 품질 검수: 초기 검증 모드와 자동 운영 모드를 둔다.
- 21단계 제작 순서
- 새 기본 경로에서 제외: 정지 이미지 + 카메라 이동, 길이 보정용 슬로모션, 과도한 정지 프레임
- 재생성 한도 후보: 이미지 +2, 영상 +1

| ADR | 결정(제안) |
|---|---|
| ADR-082 | YouTube Agent Skill(`Jakeschincariol/youtube-agent-skill`, 커밋 `a2feb21`, v1.0.0, MIT, 외부 의존 없음)은 **지침 추출 방식**으로만 쓴다. 채택 지침은 훅·구조(`yt-script`), 제목·썸네일(`yt-package`), 설명·태그(`yt-seo`)다. AI Studio 지침 팩(MIT 고지, 원본 URL·커밋·blob SHA)으로 재구성해 요청마다 동결한다. 우선순위는 공통 규칙 > 채널 전략 > Skill 지침이다. Worker CLI에 Skill을 설치하지 않는다. Claude API Skills·Agent SDK 연동은 보류한다 |
| ADR-083 | 자동 운영용 실행 모드는 기존 `EXPLICIT_LLM_API`다. Claude API로 작성·수정하고 GPT API로 독립 검수한다. 검수 결과는 구조화 계약(`ScriptReview`: verdict·score·criteriaScores·blockingIssues·revisionRequests·evidence·reviewerModel·reviewPolicyVersion·reviewedScriptHash)으로 받는다. 수정 루프는 최대 2회다. 검수 실패·장애·해시 불일치면 유료 미디어 단계를 시작하지 않는다. 기존 서버 결정적 검수는 계속 적용한다. 기존 파일 Worker는 초기 검증과 기존 요청용으로 유지한다 |
| ADR-084 | 시작 이미지·영상은 시스템 검사와 Vision AI로 검수한다. 판정은 생성물 해시·참조 해시·캐릭터 버전·검수 모델·정책 버전에 묶이며, `UNCERTAIN`·오류는 통과로 보지 않는다. 초기 검증 모드(모든 판정을 사람이 확인)에서 판정 일치율을 측정한 뒤 사용자 승인으로 자동 운영 모드로 전환한다. 상위 결과가 바뀌면 영향받는 하위 결과만 무효화한다. 최종 영상 사람 검토와 게시 승인은 유지한다 |
| ADR-085 | 새 기본 경로는 실제 AI 클립만 쓴다(ADR-080 강화: 정지 이미지 장면·길이 보정용 슬로모션·과도한 정지도 제외). 장면은 Claude가 정한 샷으로 나누고, 샷이 부족하면 서버가 프롬프트를 지어내지 않고 보류한다. **비용 충돌**: 50초 예시에서 예약 기준 약 6,100원 이상으로 기존 영상당 3,000원 예산을 넘는다. 예산 재설정 등 사용자 결정이 필요하다 |

**1차 ADR 보완**:

- ADR-078: 참조 방향을 6종으로 확정한다(`MULTI_VIEW`·`FRONT`·`FRONT_THREE_QUARTER`·`SIDE`·`BACK_THREE_QUARTER`·`BACK`).
- ADR-079: 사람 승인 게이트는 초기 검증 모드의 동작이 되고, ADR-084가 이를 포함한다.
- ADR-080: 1차 제안 U8(정지 이미지 + 카메라 이동 유지)은 사용자 확정에 따라 폐기한다.

**충돌과 결정 필요**(설계 §15·§16):

- C1: 자동 운영 모드와 AGENTS.md의 "자동 검수는 사람 검토를 대체할 수 없다"
- C2: 3,000원 예산
- C6: NOVA 안테나 명세는 "별 모양"인데 공식 이미지는 "둥근 발광 구"다.
- U3: NOVA 권리 증빙
- U5: Claude·GPT·Vision 세부 모델

### V2-05B 3차 최종 통합 설계 제안 (2026-12-02 KST)

**상태: PROPOSED.**

- 3차 지시가 1·2차 제안과 충돌하면 3차를 따른다.
- 기존 승인 계약을 바꾸는 항목은 아래 ADR에 영향 범위를 적었다. 상세는 [V2-05B 설계(3차 최종 통합본)](docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md)에 있다.

**사용자 확정 방향(2026-12-02)**:

- Script-First Pipeline과 27단계 순서
- 대본 기반 가변 길이(50초 고정·15~25초 목표 폐기)
- 수익화 이전 저비용 운영. 금액은 초기 후보다.
- YouTube 자동 업로드 제외, 사용자 수동 게시
- 관리자 화면·Google Drive 전달
- U1 Skill 방식 A
- U2 NOVA 안테나는 공식 이미지에 맞춰 둥근 발광 구로 바꾸고, 가슴 별 배지는 유지한다.
- U3 권리 증빙 OPEN
- C1 중간 자동 검수 + 사용자 최종 검토
- 이미지·영상 모델(Nano Banana 2 Edit 우선, Wan 2.6 Flash 720p 무음)

| ADR | 결정(제안) | 바뀌는 기존 계약·영향 |
|---|---|---|
| ADR-086 | **Script-First Pipeline**: 승인·동결된 최종 대본과 그 제작 명세가 모든 제작의 단일 기준이다. 제작 명세는 별도 객체 없이 SCENES `worker-output-2`를 확장한다. 유료 미디어 전에 명세가 승인 대본과 일치하는지 결정적으로 검증한다. 미승인 대본으로는 TTS를 포함한 유료 미디어를 시작하지 않는다 | SCENES 출력 계약(새 요청만). 기존 단계 enum 유지 |
| ADR-087 | **대본 기반 가변 길이**: 길이를 먼저 정하지 않는다. 새 프로필은 고정 40~60초 대신 채널 프로필 최소·최대(기본 최대 180초, YouTube Shorts 3분)를 쓴다. 예상·실제 내레이션, 무음, 장면 필요 길이, 요청·생성·사용·최종 길이를 구분해 기록한다 | `ProductionPlanning.timing`(35~65초 차단), `ScriptReview` 길이 검사, `MediaPlanner` 40~60초, 지시문·IFNOVA 전략의 40~60초 문구. 기존 요청은 동결 규칙 유지 |
| ADR-088 | **수익화 이전 저비용 운영**(초기 후보): 편당 목표 2,000원, 요청 한도 3,000원, 일일 1편·3,000원, 월 90,000원. 3단계 비용 산정(대본 전·대본 승인 후·유료 이미지 전). 초과 시 최적화하고 그래도 넘으면 사용자에게 대안을 표시한다. 무단 상향·핵심 축소·필수 검수 제거 금지. 2차 ADR-085의 "예산 상향 대안"은 폐기한다 | 기존 예약·정산·SYSTEM DAY/MONTH 계약 유지. 일일 1편 제한은 신규 운영 한도 |
| ADR-089 | **YouTube 수동 게시**: 자동 업로드·자동·예약 게시·게시용 OAuth를 현재 구현 범위에서 제외한다. V2-06 게시 설계는 보류(삭제 아님)한다. 게시 자료(제목·설명·태그·썸네일)는 METADATA에서 만든다. 사용자가 게시 정보(URL·videoId·일시·제목·상태·메모)를 등록하는 레코드를 제작 상태와 분리해 둔다 | V2-06 게시 범위 보류. METADATA 범위 확장(기존 구현 주석은 게시 문구를 V2-06 범위로 둠). 게시 기록 새 테이블(migration) |
| ADR-090 | **결과물 전달**: 관리자 화면 + Google Drive 패키지(`AI-Studio/{channelId}/{yyyy-MM}/{contentId}/`, manifest 해시). 초기에는 Drive for Desktop 동기화 폴더로 원자적 내보내기를 한다. `EXPORTED_LOCAL`과 실제 업로드 완료를 구분한다. 전달은 제작과 분리된 재시도 가능 작업이며, 실패해도 유료 작업을 재실행하지 않는다. 새 프로필은 SRT를 항상 생성하고 번인은 채널 설정(IFNOVA OFF)을 따른다 | 새 전달 작업 상태. IFNOVA 자막 OFF 결정은 번인에만 적용 |
| ADR-091 | **AGENTS.md 사람 검토 원칙의 적용**: 이 원칙("자동 검수는 사람 검토 대체 불가")은 게시 승인에 적용된다. 콘텐츠 운영에서는 사용자의 최종 영상 검토와 직접 업로드가 이 사람 검토다. 중간 산출물(대본·이미지·영상)의 AI 자동 판정은 허용한다. 불확실·장애는 자동 통과시키지 않는다. 개발 결과물의 독립 리뷰·CI·사용자 승인 원칙은 바뀌지 않는다 | AGENTS.md 본문은 수정하지 않았다(사용자 승인 시 명확화 문구 추가 제안) |

**보완**:

- ADR-078: NOVA 명세의 안테나를 "둥근 발광 구"로 바꾼다. 공식 이미지 6종이 외형의 최상위 기준이다. 임의 업스케일·재생성은 기본 정책에서 제외한다.
- ADR-085: 비용 충돌 해결은 ADR-088로 대체한다.

**남은 결정**(설계 §20):

- U3 권리 증빙: 확인 전 공개 게시 불가 표시
- U5 세부 모델
- U8 자동 운영 전환 기준
- U9 연출용 짧은 정지
- U12 Pollo 시험 예산
- U15 일일 1편 방식
- U16 Wan 무음 단가 실청구 검증: 3,000원 실현성의 핵심. 정가 기준으로는 재시도 없이 약 25초까지다.
- U17 채널 길이 범위

### V2-05B Codex 독립 리뷰 대응 (2026-12-02 KST)

**상태: PROPOSED.**

- 대상 리뷰: Codex `8b8c7ee`(`review/v2-05b-codex`), CHANGES REQUIRED, HIGH 6 / MEDIUM 4 / LOW 1
- 대응 상세는 [V2-05B 설계 §23~§31](docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md), 대응 매트릭스는 [리뷰 대응 보고서](docs/reviews/V2-05B_CLAUDE_REVIEW_RESPONSE.md)에 있다.
- HIGH 6건의 해결 여부는 Codex가 재검토한다.

| ADR | 결정(제안) | 기존 계약 영향 |
|---|---|---|
| ADR-092 | **비용 증거와 정산 정정**: 일곱 가지 금액을 구분하고 시나리오 A(현행)·B(정가 예약 + 요청별 증거 기반 정정)·C(할인 예약)를 분리한다. 요청별 증거가 없으면 예약 최대액으로 정산하고 `UNRECONCILED`로 기록한다. 증거가 확보되면 기존 `REFUND`/`ADJUSTMENT`로 **차액만** 멱등 정정한다(R2 갱신: 키는 청구 사건 정규 식별자 + 정정 버전의 해시 `brc:<sha256>`, 오래된·상충 버전 격리, §23-4-1. R3 갱신: 잠금은 요청 → bucket → reservation 순서, 제작 예약용 내부 진입점 신설 필요). **B는 U16b 전까지 비활성**이다. 집계 증거는 요청에 배분하지 않는다. B와 C는 별도 승인이다 | **T02 원장 계약 변경 없음**(CONFIRM·REFUND·ADJUSTMENT·지연 과금·BUDGET_OVERRUN 재사용). V2-05 제작 경로에 증거 입력과 정정 작업 추가 |
| ADR-093 | **유료 호출 operation 계약**: (R3 갱신) 기존 effect 키와 요청 전체 미정산 fence를 유지하고, `v2-media-3`에만 근거가 있는 시도 승인을 추가한다(§24-1, **V2-01 세대 계약의 확장**. R4 갱신: 미실행 재시도·품질 재생성·실패 복구·입력 변경의 조건 분리, 현재 채택 판정, 승인 표 하나). 실행 여부는 `execution_basis`로 정산과 분리하고(R4 갱신: 요청 ID·종료 상태만으로 실행을 인정하지 않음, basis·outcome·금액 허용 조합), 근거 없는 발송 operation은 정산하지 않으며 요청 전체 발송을 막는다(§24-2). 원자 예약, `DISPATCHED` 선커밋, 공급자 ID 영속, 증거 선커밋, 조회 전용 reconcile, `UNKNOWN` 격리(자동 재발송 없음)를 따른다. 클라이언트 POST 자동 재시도와 자동 fallback을 금지한다. 필수 후속 비용은 요청 한도에서만 보장하고 DAY·MONTH는 부족 시 보류한다. 최대 비용을 산정할 수 없으면 발송 금지. 애플리케이션은 같은 허가의 중복 발송 금지만 보장하며 공급자 exactly-once는 보장하지 않는다(§24) | V2-04 비용 엔진 상태 재사용, 새 공급자에 확장 |
| ADR-094 | **SCRIPT 승인 영속화와 계약 버전**: `script_revision`·`script_verdict`·하위 상태와 CAS를 둔다. SCRIPT 성공 조건은 `APPROVED`다. 판정 계약 이름은 `script-verdict-1`이다. 봉투 1 유지, 결과 묶음 `worker-output-2`(SCENES `scenes-plan-2`), 실측 샷 배분 `shot-plan-1`. 동결 `outputSchema`로 검증기를 고른다 | 새 프로필의 SCRIPT 단계 종료 조건 변경, 새 migration |
| ADR-095 | **타임라인 모드와 샷 배분**: `WHOLE_SCRIPT_TTS`(대본 단위 재합성), 추정 경계 표시, 절대 프레임 양자화(30 fps), 단일 계산 규칙(§26-2: 절대 프레임, 전환 홀수 프레임은 앞 샷, 0프레임 샷 금지). 샷 경계는 문장 경계 우선, 한 문장을 공유하면 균등 분할로 복원(R3 갱신, §26-0). 버킷은 공칭 + 실제 프레임 검증(규칙 C, margin은 U18 검증 후보, 초기 0). 프레임 부족은 보류. 추정 경계에서는 무음 삽입과 정밀 자막을 금지한다. 재명세 상한 1회(R2 갱신). 새 프로필에서 보정 분기(stillTail·slow·tpad·IMAGE 단독·절차 애니메이션)를 차단한다 | 새 프로필의 렌더 프레임 계산 변경. 기존 요청은 현행 유지 |
| ADR-096 | **의존성·무효화**: 노드·세대 포인터를 둔다. 결과 재사용과 승인 재사용 조건을 분리한다(정책·모델이 바뀌면 재검수). 발송·채택 직전에 재검사한다. (R3 갱신) 전역 정책·권리 세대는 `budget_control` X 아래에서만 바꾸고 요청을 잠그지 않으며, 공통 잠금 순서는 §27-4를 따른다. 최종 사람 승인은 렌더 revision·manifest 해시에 귀속한다. 7열 무효화 매트릭스를 쓴다 | 신규 |
| ADR-097 | **공급자 성공 후 보존·복구**: 증거 선커밋 → staging → FINAL + 채택. (R2 갱신) 기존 V2-04 계약을 그대로 따른다. 확정 복구 불가는 즉시 확정 증거 금액으로 실패 정산하고, 일시 실패는 최초 고정 24시간, 불명은 조사 유지다. `RESULT_UNRECOVERABLE`은 결과 복구 원인 코드이며 원장 상태가 아니다. 이미 있는 receipt는 재사용한다. 공급자 보존 기간은 수집 계획에만 쓰고 내부 기한을 줄이지 않는다(§28) | V2-04 복구 순서 유지, 상태 추가 |

**보완**:

| ADR | 보완 내용 |
|---|---|
| ADR-078 보완 | 참조 상한, 원자 등록, 모든 권리를 포함하는 공개 가능 표시, 안테나·별 배지 검수 항목(RV-09) |
| ADR-082 보완 | 지침 팩 manifest(전체 blob ID), NOTICE, 도구 실행 지시 제외(RV-11) |
| ADR-083·084 보완 | GPT 입력을 데이터로 전달, 서버의 점수·BLOCK 검증, U8 측정 절차(RV-07) |
| ADR-087 보완 | 장면 단위 60초 상한 재확인 |
| ADR-088 보완 | **3차의 "정가 약 25초 / 무음 검증 시 약 45초" 판단 철회**. 3,000원 가능 길이 미확정 |
| ADR-090 보완 | manifest 채택과 내보내기 작업 키(RV-08) |
| ADR-091 보완 | 중간 단계 일괄 해제가 아니며, 채널별 명시 승인 필요(RV-10) |

**Wan 청구 증거 조사**(2026-12-02, 읽기 전용):

- Spike 요청 2건(요청 ID 기록, 720p·5초·무음)을 확인했다.
- 콘솔 CSV는 일·모델 집계(request_id 없음, 수량 2.5, $0.125)이고, 응답에는 비용 필드가 없다.
- **요청별 귀속은 불가하다. U16 OPEN.**

**결정 필요**:

- U16a~d(실청구 확인 → 실비 정산 → 할인 예약 → SKU 가격, 각각 별도)
- U18 버킷 여유
- U19 보존 기간
- U20 참조 상한
- U21 채널별 자동 운영 승인
- U22 경계 방식


### V2-05B 2차 독립 리뷰 대응 (2026-12-02 KST)

**상태: PROPOSED.**

- 대상 리뷰: Codex `72a88db`(`review/v2-05b-codex-2`), CHANGES REQUIRED, R2-01~06(HIGH)
- 재판정: RV-01·07·09·10은 DEFERRED_WITH_GUARD, RV-02~06은 PARTIALLY_RESOLVED, RV-08·11은 RESOLVED
- 이번 대응은 기준 절을 직접 고쳤다: [설계](docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md) §21, §23-4, §24, §25-4, §26, §27, §28. ADR-092·093·095·097 행은 위에서 갱신했다.
- 대응 매트릭스는 [2차 대응 보고서](docs/reviews/V2-05B_CLAUDE_REVIEW_RESPONSE_2.md)에 있다.

| R2 | 수정 요지 |
|---|---|
| R2-01 | 증거 원본과 청구 사건 정체성 분리, 정규 식별자 + 정정 버전, 차액 반영, `STALE`·`CONFLICT` 격리, 해시 키(`brc:`), reservation 잠금 안 원자 적용, 사유 코드 구분. B 기본 비활성 |
| R2-02 | 기존 effect 키·세대·요청 전체 fence 재사용(1차의 약한 키 폐기). `DISPATCHED` 직후·ID 미기록 모두 UNKNOWN. POST 재시도·fallback 금지. 필수 비용은 요청 한도에서만 보장. 호출별 최대 비용 표와 산정 불가 시 차단 |
| R2-03 | `scriptHash`·`ttsInputHash` 도메인 분리. 목소리·스타일 변경 시 새 세대. 배포 fence = 새 파이프라인 ID + 롤백 전 `spending_blocked` 일괄 설정. 배포 시나리오 9종 |
| R2-04 | 단일 계산 규칙(절대 프레임, 전환 홀수 배분, 0프레임 금지, 합계 = `F(T)`). 버킷 규칙 C(margin 0 후보). 부족 시 보류. 추정 경계에서 무음 삽입·정밀 자막 금지. 100ms 확정 표현 폐기 |
| R2-05 | 요청 잠금 + 전역 정책·권리 세대 잠금으로 허가·채택 fence. 허가 = 불가역 경계. 복원은 내용만, 승인은 현재 기준으로 재평가. QC 보고서 바이트가 바뀌면 새 패키지 revision. 매트릭스 행 추가(검수 모델·최종 QC·태그·권리) |
| R2-06 | V2-04 계약 유지(즉시 확정 불가 정산, 24시간 일시 실패, 불명 조사). `RESULT_UNRECOVERABLE`은 결과 원인 코드. receipt 재사용. 보존 기간은 수집 계획에만 사용 |

**기존 승인 계약**:

- T02 원장 계약, V2-04 복구 계약(24시간 포함), 기존 effect 키·fence는 **변경하지 않는다.**
- AGENTS.md도 변경하지 않는다.

### V2-05B 3차 독립 리뷰 대응 (2026-12-02 KST)

**상태: PROPOSED.**

- 대상: Codex `3ffa97d`(`review/v2-05b-codex-3`), CHANGES REQUIRED, R3-01~05(HIGH)
- 기준 절: [설계](docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md) §24-1, §24-2, §25-5, §26-0, §27-4. 근거와 자체 검증은 [3차 대응 보고서](docs/reviews/V2-05B_CLAUDE_REVIEW_RESPONSE_3.md)에 있다.

| R3 | 제안 | 기존 계약과의 관계 |
|---|---|---|
| R3-01 | 근거가 있는 시도 승인, 입력 세대와 시도 번호 분리, 결정표 A~F | **V2-01 세대 계약 확장(승인 필요)**. 기존 파이프라인 SQL 유지 |
| R3-02 | `execution_basis`와 정산 분리, 근거 없는 정산 금지 | V2-01 UNKNOWN 계약 강화. 2차 판의 운영자 해제 규칙 폐기 |
| R3-03 | 접수·허가·프로세스·요청 차단을 확인하는 롤백 절차 | 기존 전역 지출 차단 사용. 운영 도구와 hold 기록은 신규 |
| R3-04 | 샷 절대 경계 규칙 복원과 해시 연결 | 새 프로필의 명세·정렬·렌더 계산 변경 |
| R3-05 | 기존 잠금 순서 보존, 전역 세대는 control X | ADR-055·070·V2-01 순서 유지. 2차 판의 `policy_generation` 행 잠금 폐기 |

**별도로 확인한 기존 제품 동작**(이번에 변경하지 않음): fal·Gemini 어댑터가 비 2xx 응답을 실행 증거와 최대액으로 정산한다. `reconcile`이 발송된 operation의 자유 텍스트 미실행 근거를 허용한다. 처리 여부는 사용자 결정이 필요하다.

**결정 필요**: ADR-093의 V2-01 확장, U7의 미실행 재시도 한도, U23(불명 손실 인식), 위 기존 동작의 별도 작업 배정.

### V2-05B 4차 독립 리뷰 대응 (2026-12-02 KST)

**상태: PROPOSED.** Codex `7d82c57` CHANGES REQUIRED의 R4-01·R4-02만 [설계](docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md) §24-1·§24-2에서 고쳤다. R3-03~05는 RESOLVED이므로 바꾸지 않았다. 근거는 [4차 대응 보고서](docs/reviews/V2-05B_CLAUDE_REVIEW_RESPONSE_4.md)에 있다.

- **ADR-093 승인 대상**: `v2-media-3`에 한해 정상 과금된 품질 탈락 결과의 재생성을 허용하는 V2-01 세대 계약의 확장. 기존 파이프라인은 그대로다.
- **U7 후보**: 이미지 2회, 영상 1회, 미실행 확정 재시도 1회. 승인 전 운영 적용은 0회다.
- **별도 제품 수정(미배정)**: LEGACY-01 fal, LEGACY-02 Gemini TTS는 해당 공급자의 유료 시험 전, LEGACY-03 reconcile은 실제 복구 기능에 연결하기 전.
- U23, 실비 정정, 할인 예약은 비활성이다.

### V2-05B 설계 승인과 fake 구현 결정 (2026-12-02 KST, 사용자)

- **승인**: 설계 `c7a37af`(Codex 5차 `24d334f` APPROVED WITH CONDITIONS). **ADR-093 ACCEPTED**(`v2-media-3`만). 범위는 fake 구현이다.
- **U6** 7항목 100점, 90 통과, 75~89 수정, 수정 최대 2회. **U7** 이미지 2, 영상 1, 미실행 확정 1, 대본 수정 2, UNKNOWN 자동 재시도 0.
- **U13** 현재 승인 제품에서 시작, IFNOVA 전략 2는 실제 운영 전. **U14** 결정적 검사, 위험하면 사람 검토, 유료 AI 검토 없음.
- **U15** 기본 하루 1건, 요청 생성 시 채널 timezone 날짜로 검사, 설정으로 변경. **U17** 최대 180초, 최소 없음.
- **D5** 대본 2, 장면 2, EditPlan 2, 안전한 Worker 실패 재시도 1. 더 엄격한 한도를 적용하고 revision으로 초기화하지 않는다. 종료가 불명확한 CLI는 자동 재실행하지 않는다.
- **비활성 유지**: U23, 실비 정정, 할인 예약, 미승인 운영 가격 변경, 실제 구독 Worker, 실제 유료 공급자, L3.
- 실제 유료 호출, 운영 DB, 공개 게시, main 병합은 승인 범위가 아니다.

### V2-05C-IMPL6-FIX4 · RV4-01 관리자 종결 경로 (2026-12-04 KST)

**상태: APPROVED (2026-12-04 KST, 사용자 승인).** 근거: Codex RV4 `6ddb034`(`docs/reviews/V2-05C_IMPL6_CODEX_RV4.md`) RV4-01. 결정표 E의 조사만 허용하는 UNKNOWN에서 §24-2 규칙 4의 읽기 전용 조회와 규칙 5의 근거 첨부를 수행한다. 공급자가 검증된 실행·청구 증거를 반환한 뒤 기존 원장 계약으로 종결한다.

**기존 경로로 안 되는 이유(코드 확인)**

| 기존 기능 | 막히는 지점 |
|---|---|
| `POST /budget-reservations/{id}/resolve`(V2-04/T03 관리자 확정) | 관리자가 금액을 직접 입력한다. `BudgetReservationService.rejectProductionMutation`이 제작 예약을 거부하며, 이 가드는 유지해야 한다(임의 금액 금지) |
| `POST /production-requests/{id}/hold`(제작 보류 결정, 정확한 subject 승인·감사) | `ProductionExecutor`는 비용이 미정산이면 보류를 기록하지 않고 `RECOVERY_REQUIRED`로 park한다. 설계 결정표 E(UNKNOWN)는 "승인으로 우회 불가"다. 보류로 만들려면 이 불변식을 바꿔야 한다 |
| `attachKnownJob`(§24-2 규칙 4) | HTTP·CLI 호출 경로가 없고 구형 REAL 프로필 전용이다. job ID 연결만 하며 증거·정산은 하지 않는다 |
| 일반 재개(`AttemptMediaWork.resume/queryImage`) | 매번 같은 저장 증거를 다시 검사해 UNKNOWN으로 돌아간다. 항목 증거·기한은 V13 trigger로 불변이다 |

발생 조건: 애플리케이션은 항목 증거를 언제나 operation 자신의 요청 해시·job ID로 쓴다(`AttemptFiles.prove`). 소속 불일치는 DB 수동 변경·손상이나 향후 결함에서만 생긴다. 시험도 trigger·binding 수정으로 주입한다.

**ADR-098 · 소속 불일치 증거의 관리자 청구 재검증 종결**

1. 식별: 저장 증거의 소속 검사 실패로 park할 때 step 코드를 `EFFECT_UNKNOWN` 대신 `EFFECT_PROOF_UNOWNED`로 남긴다(문자열 코드, 스키마 변경 없음).
2. 진입점은 `POST /api/v1/production-requests/{id}/operations/{operationId}/charge-verification`이다. 관리자 세션, CSRF, 기존 형식의 Idempotency-Key를 사용한다. 본문은 `storedProofSha256`, `providerRequestId`, `reason` 세 필드로 제한한다.
3. 서버 검증: 요청 잠금 아래 `v2-media-3`, operation `UNKNOWN`·발송됨·`evidence_hash` 없음, 저장 증거가 실제로 소속 검사에 실패, `storedProofSha256` 일치, `providerRequestId`가 **시도에 기록된 job ID**와 일치(증거의 값이 아님), 발송 binding route가 승인 SKU route와 일치해야 한다. 그 뒤 기존 `NanoBananaSceneImages.charge()`로 상태·Billing Events만 읽는다(GET, POST 0). 새 증거는 `request=<job>`을 포함해야 하고 금액은 공급자 값이며 기존 예약 최대액 검사를 그대로 받는다. 하나라도 다르면 거부하고 아무것도 바꾸지 않는다.
4. 정산: 기존 `prove()`·`settle()`로 `PROVIDER_RESULT` + `EXECUTED_FAILED`, 공급자 금액. **파일은 채택하지 않는다**(기한 전후 모두). 파일 출처 사슬이 불변 항목 증거에 묶여 있어 그 증거가 틀린 이상 결과를 신뢰할 수 없기 때문이다. 최초 기한은 바꾸지 않는다. 이후는 기존 계약대로 적용 → `MEDIA_EXECUTED_FAILED` 보류 → 사람 승인 시 `RECOVERY_RETRY`.
5. 보존: 기존 증거는 `production_media_item.execution_proof_*`에 그대로 둔다(불변 trigger 유지). 새 증거는 operation 정산 증거(`provider_operation.evidence_*`, `basis_sha256`)에 따로 남는다. 감사 `PRODUCTION_EFFECT_CHARGE_VERIFIED`에 기존 증거 SHA, 새 증거 SHA, job ID, 금액, 사유, 관리자를 기록한다.
6. 반복 요청은 같은 멱등 키와 요청 지문이면 204로 재생하고 충돌 시 409다. 다른 키로 같은 증거 소속과 job을 제출하면 이미 확정된 결과를 재생한다. 동시 조회의 새 공급자 증거가 다르면 409다. 청구 확인 명령의 키 해시와 지문은 기존 append-only 감사 기록에 보존한다. 쓰기 트랜잭션만 기존 budget control 잠금으로 직렬화하고 정산·감사·멱등 기록을 함께 커밋한다.

**바뀌는 계약**: OpenAPI 1개 경로 추가, 설계 §24-2 규칙 5("운영자는 증거를 첨부")의 구체화, FIX3 "UNKNOWN으로 관리자에게 넘긴다"의 종결 절차. DB migration은 필요 없다. `resolve` 가드, 결정표 E, 24시간 기한, 3,000원 상한은 바뀌지 않는다.

**대안(권장하지 않음)**: (a) 보류 API 재사용: 미정산 상태의 보류 기록과 결정표 E를 바꿔야 한다. (b) 관리자 CLI 하위 명령: OpenAPI 변경은 없지만 웹 세션·CSRF 권한 모델 밖이다. (c) 자동 재조회: 관리자 판단 없이 잘못된 증거 사례를 자동 정산한다.

관리자 조회는 발송 시각이 포함된 범위에서 유일한 Billing Events 행을 찾는다. 공급자 큐 결과가 만료됐어도 청구를 조회할 수 있으며, 최초 미디어 복구 기한은 그대로 유지한다. [fal Billing Events](https://fal.ai/docs/platform-apis/v1/models/billing-events)

### V2-05C-IMPL7 · 운영 Worker 승인 경계

- 적용 기준은 [V2-05C 설계 §2-1, §3-3, §3-5, §4-6](https://github.com/Hjinsu/ai-studio/blob/c1501b0/docs/v2/V2-05C_LOCAL_WORKER_AND_EDIT_DIRECTOR_DESIGN.md)이다. 등록, 환경 확인, 기동 확인, 요청 작업 승인, 유료 발송 승인은 독립 조건이다.
- 운영 등록 만료의 기본값을 두지 않았다. 등록 시 합의된 명시 만료 시각을 제공한다. 동일 Windows 프로필 복제 위험과 운영 만료 정책은 D7에서 확정한다.
- 실제 구독 실행의 §3-5 D3 및 §4-6 근거가 아직 없다. 운영 L1/L2 및 유료 발송을 해제하는 정책 변경은 이 브랜치에 포함하지 않는다. 기동 확인을 요청별 실행 권한으로 해석하지 않는다.
- 사용자 환경 확정(2026-12-04 KST): 집 PC 한 대에서만 실제 운영한다. 회사 PC는 개발과 Fake·격리 DB 시험 전용이다. 운영 식별자·DPAPI 파일·인증 정보는 집 PC에서만 생성하고 GitHub와 분리한다. L1/L2의 승인 코드와 실제 활성화 권한은 별개다.

### V2-05C-IMPL8 · 실제 Skill 실행 경로 (2026-12-04 KST, Claude Code)

- **Skill 사용 방식(기존 승인 유지)**: ADR-082·V2-05C W3대로 외부 Skill은 설치·실행하지 않고 고정한 원본에서 추출한 지침 팩만 쓴다. 원본 파일은 고정 커밋에서 받아 설계에 기록된 git blob과 일치함을 확인했다(YouTube 5/5, 편집 3/3). 라이선스 파일 blob은 이번에 처음 기록했다.
- **YouTube 지침 범위**: `yt-script`만 추출해 새 `v2-media-3` 요청의 SCRIPT 동결 지시문에 넣는다. 우선순위는 시스템 > 출력 계약 > IFNOVA 채널 전략 > Skill 지침이다. IFNOVA 1~3초 훅과 서버 길이 규칙이 Skill의 15초 훅·분당 150단어를 대신한다. `yt-package`·`yt-seo`는 METADATA 게시 자료가 Worker 단계 밖이라 고정만 했다.
- **편집 지침**: `edit-director-guidance-2` = 기존 `-1` + 고정한 세 편집 Skill 문서의 원칙. 명령·자막·−14 LUFS는 추출하지 않는다(W5 −16 LUFS 유지).
- **Codex EditPlan 검수(작업 지시 §8, 설계 §7-4 보완)**: 설계 §7-4 표는 EDIT를 Claude 단독 결과 1개로 적었다. 이번 사용자 지시에 따라 Codex 검수를 더했다. 교환 봉투·DB·OpenAPI는 바꾸지 않았다.
  - 같은 편집 교환의 두 번째 역할로 Codex를 실행한다.
  - 판정 파일 `edit-review-1`은 계획 바이트 해시에 묶인다. 서버 검증과 Codex `PASS`가 모두 필요하다.
  - 거부는 기존 실패 한도·사람 대기 계약을 쓴다. 무제한 수정 반복은 없다.
- **미확정(실제 구독 실행 전)**: CLI의 사용량 한도·크레딧 소비 응답 형식을 공식 근거로 확인하지 못했다. 그래서 한도를 별도 종료 분류로 구분하지 않고 일반 실패로 센다. 기본 한도 0에서는 첫 실패에 사람 대기다. 설계 §3-5의 "크레딧 소비로 보이는 응답이면 확인 무효화"는 형식 확인 뒤 구현한다. REAL은 계속 닫혀 있다.

### V2-05C-IMPL10 · 운영 Vision U5 변경 영향 (미승인)

승인 설계는 U5에서 실제 Vision 모델·비용을 정하도록 두고, 공급자 비용 표에는 Gemini Vision을 후보로 제시한다. 보호된 Codex 구독 CLI를 이미지 및 영상 프레임 검수에 사용하려면 실행 역할과 입력 파일 범위, 승인 단계, 비용·한도 및 판정 채택 근거를 추가로 승인해야 한다.

- 후보는 비대화형 `codex exec --image`에 승인 참조·생성 이미지 또는 채택된 시작 이미지와 로컬 FFmpeg 샘플을 전달하는 것이다. 보호 실행기에서 요청·단계·원본·샘플·manifest 해시, 모델·정책 버전 및 작업 승인에 고정하고, 입력 파일 읽기 범위·ACL·철회·종료 제어가 유지되는지 검사해야 한다. [Codex CLI 해당 버전](https://github.com/openai/codex/blob/rust-v0.172.0/codex-rs/exec/src/cli.rs)
- D3의 구독 자동화 허용·한도·추가 과금 차단과 U5의 판정 비용·실패·채택 기준이 선행 조건이다. 프레임만으로 검수하지 못한 연속 움직임, 사건 시점, 음성은 사람 검토 또는 기존 객관 검사로 남긴다. 현재 보호 CLI의 역할과 설정은 유지하고, REAL 신규 공급자 발송은 해당 Vision 경로가 준비되기 전 보류한다.
- 편집 합성의 단일 그래프는 유지한다. REAL 클립 정규화가 현재의 손실 인코딩을 쓰므로 공급자 원본부터 최종본까지 로컬 손실 인코딩 1회의 완료 근거는 없다. 기존 설계 §8-2의 무손실 중간본과 원본 직결 후보를 동일 입력에서 비교한 뒤 정규화 계보·복구 영향과 함께 선택한다.

### V2-05C-IMPL11 · U5 연결과 IFNOVA 전략 개정 (2026-12-07 KST)

- Codex 이미지 첨부를 운영 Vision의 우선 경로로 구현한다. 새 `VISION` 교환은 Codex 단독이며, 기존 보호 CLI, 실행 전 승인 재확인, heartbeat, 결과 채택 시 재확인, 불명 종료 보류를 사용한다. 운영 모델을 지정하면 해당 모델과 L2의 Codex Vision 범위를 정책 SHA에 포함한다. 운영 모델·구독 자동화 조건·추가 과금 차단 및 실제 이미지 입력 시험은 별도 실행 전 승인 사항이다.
- 서버가 원본·프레임·정책·승인 입력에 결합한 판정을 한 번 채택한다. 프레임 검수는 연속 움직임·음성·립싱크를 판정하지 않는다. 거부는 기존 장면별 재생성 상한 및 비용 규칙을 사용하고, 불명은 사람 확인으로 보류한다. 최종 시각 검수 거부 시 영상 전달을 보류한다.
- 신규 v2-media-3 클립의 무음 파생본은 영상 스트림 복사로 만들고 최종 편집 그래프에서 스케일·CFR·크롭과 최종 손실 인코딩을 수행한다. 기존 정규화본과 동결된 계획은 저장된 해시로 재개한다.
- 신규 IFNOVA 요청에는 `ifnova-strategy-2`를 사용한다. 전략 1은 기존 동결 요청의 SHA 조회용으로 유지한다. 소재는 과학과 상상에서 자유롭게 발굴하며 조회수·유행 여부를 필수 입력으로 삼지 않는다. YouTube Agent 및 Video Editing 지침과 출력 계약을 유지한다.

### 제안 · D3 구독 CLI 자동 실행의 이용 조건 미확인 (2026-12-07 KST, Claude Code) · 사용자 결정 필요

- 근거(2026-12-07 공식 문서 확인):
  - Anthropic Consumer Terms 3절은 API 키나 Anthropic의 명시 허용이 없는 봇·스크립트 등 자동화 접근을 금지한다.
  - Claude Code [법률·준수](https://code.claude.com/docs/en/legal-and-compliance)에 따르면, 사용자가 수정하지 않은 Claude Code에 본인 구독으로 로그인하는 것은 허용되지만 제품을 만드는 개발자에게는 API 키를 안내한다. 공지된 사용량 한도는 "ordinary, individual usage"를 전제로 한다.
  - `claude -p`는 스크립트·CI용으로 [문서화](https://code.claude.com/docs/en/headless)되어 있다. 그러나 구독 로그인으로 무인 반복 실행해도 된다는 명시는 찾지 못했다.
  - Codex [인증 문서](https://learn.chatgpt.com/docs/auth)는 자동화에 API 키를 기본으로 권장한다. ChatGPT 로그인은 신뢰된 스크립트·스케줄러·비공개 러너용으로 안내한다.
- 영향: 현재 REAL 실행은 백엔드가 구독 로그인 CLI를 자식 프로세스로 무인 실행한다. Codex 쪽은 문서상 경로가 있다. Claude 쪽은 약관상 허용 여부가 미확인이다. `subscription_check`와 `readiness_sha256`에 구독 조건 확인을 기록하기 전에 이 해석을 확정해야 한다.
- 선택지:
  1. 사용자가 Anthropic에 확인하거나 약관 해석을 승인한 뒤 현재 구조를 유지한다.
  2. Claude 역할만 API 키 과금으로 전환한다. 이는 설계 변경이며, 비용 원장과 3,000원 상한에 Claude 호출 비용을 포함해야 한다.
  3. L1을 사람이 지켜보는 한 건 실행으로 제한하고 L2 무인 반복은 보류한다.
- 결정 전까지 L1·L2 승인과 구독 확인 기록을 진행하지 않는다. 코드 변경은 없다.


### V2-05C V8 · 승인 절차를 대체할 자동 검사 (2026-12-10 KST)

사용자가 V8 자동화 구현을 승인했다. 신규 개정 V8 요청은 자동 기동 검사와 V8 계약이 설정된 경우 요청별 자동 정책을 사용한다.

- 자동 검사 후보는 승인된 로컬 Worker 식별자와 실행 파일 버전, 격리 실행 환경, 요청에 동결된 계약 및 활성화 범위, 계정 상태와 예산 조건이다. 증거의 유효기간과 무효화 조건을 확정한 뒤 각 검사 실패 시 발송을 차단한다.
- 종료나 발송 결과가 불명확한 시도는 기존 복구 경로로 격리한다. 이미 완료된 단계, 산출물, 정산 증거·예약·원장은 버전 전환 대상에서 제외한다.
- 자동 정책은 등록된 설치·준비 증거·PC와 실행 환경·엔진별 유효 구독 및 CLI 검사를 다시 적용한다. 등록 만료 또는 증거 변경 시 발송을 차단한다. 기존 승인의 전역 레코드는 유지하고 새 요청별 권한과 정책 해시를 감사에 남긴다.

V8 대본 자동 채택은 기존의 정확한 revision·해시 승인 레코드를 사용한다. 목표 점수에 못 미친 경우 필수 검증을 모두 통과한 후보만 점수순으로 선택하며, 동점은 앞서 저장한 후보를 선택한다. 원래 판정을 보존하고 자동 선택 근거를 별도로 기록한다. V31은 V8의 이전 후보를 다시 선택할 수 있게 하되 자동 선택 판정의 존재를 요구한다.

V8의 확인된 계획 단계 실패는 기존 실패 카운터로 최대 1회 자동 재개한다. 종료 미확인, 공급자 결과 불명 및 미정산 효과는 기존 격리 규칙을 따르고, 성공 단계의 계약 버전과 산출물은 재개에 포함하지 않는다. 실패 단계의 계약 버전 전환용 이력과 재개 조건은 별도 설계가 필요하다.


### V8 · 품질 재생성 및 기존 후보 채택 경계

장면과 편집 단계는 첫 유효 결과를 적용하면 단계를 종료한다. 미디어의 기존 QUALITY_RETRY는 현재 판정이 REJECT라는 근거를 요구한다. PASS지만 80점 미만인 후보를 보존한 채 재생성하고 이후 이전 후보로 돌아가려면 판정과 독립된 점수 근거, 비용 승인과 시도 한도, 원래 적용 증거를 참조하는 별도 채택 기록이 필요하다. 사용자가 V8의 저점 PASS 재생성을 승인했다. IMAGE·VIDEO는 기존 QUALITY_RETRY의 한도·예약 및 현재 판정 소유 조건을 적용하고, 검수 원본 해시에 묶인 점수 기록으로 저점 PASS 근거를 검증한다. SCENES·EDIT는 별도의 후보 보존 및 채택 연결이 남아 있다.

모의 제작의 최종 Vision 증거는 시각·음향 검사 대기 항목을 포함한 fixture 판정이다. MYBOX는 운영 형식의 FINAL Vision PASS 및 정확한 영상 해시를 요구한다. 완전 모의 제작 검증은 운영 형식으로 응답하는 모의 Vision과 모의 MYBOX를 동일 요청에 연결해야 한다. 기존 fixture 판정을 운영 검수 통과로 재해석하지 않는다.


### V8 · SCENES·EDIT 이전 후보의 채택 경계 제안 (2026-12-11 KST)

- 상태 APPROVED. 사용자가 2026-12-11 이 채택 경계를 승인했다. SCENES는 현재 lease와 단계 시도에 발급된 교환만 적용한다. EDIT는 현재 ISSUED revision에 연결된 계획 원본 SHA와 PASS 검수만 적용하고, 적용된 CODEX 실행을 해당 job에서 찾는다. 기존 채택 경로에 이전 결과를 그대로 전달하면 이 조건과 충돌한다. 이전 결과의 ID나 해시를 현재 시도 값으로 바꾸면 원래 검수와의 연결이 끊긴다.
- 현재 권한과 lease 또는 EDIT revision을 최종 결정의 소유자로 유지한다. 유효 후보는 새 결과가 도착했을 때 기존 검증을 거친 뒤 원본 교환 또는 EDIT revision, 입력·결과·검수 해시, 원본 판정과 점수를 변경 없이 저장한다. 동일한 요청·단계·입력 세대에서 현재 정책에 맞는 PASS만 비교한다. 기존 재시도 한도 내에서 80점 목표를 적용하고, 한도 소진 시 최고점(동점은 최초 저장)을 선택한다.
- 후보 선택과 단계 종료를 요청 잠금 아래 원자적으로 기록한다. 이전 후보가 선택되면 새 채택 기록이 원래 후보와 검수 실행을 참조하도록 하고, EDIT 렌더 검증도 해당 참조를 확인하도록 한다. V32의 SCENES 단계 결과 소유권 검사는 현재 lease의 결정 실행과 원본 교환·검수·본문 해시가 모두 일치할 때 이전 교환을 허용한다. 종료 미확인·정산 불명 시 기존 격리를 적용한다. 이 경계를 구현과 회귀 검증의 기준으로 사용한다.


### V8-2 SCRIPT 길이와 과학 검수 (2026-12-11 KST)

사용자가 #12에서 발견한 작성·검수·서버 검증 수정 범위를 승인했다. 새 V8-2는 대본 작성 응답에 예상 시간을 요구하지 않고 계획용 추정은 프로그램에 맡긴다. 대본의 길이 또는 신고값 오차로 새 계약을 차단하지 않는다. 실제 Gemini TTS 내레이션을 기준으로 최종 Shorts 한도와 기존 비용 검사를 적용한다. 과학 오류와 근거 불일치 및 중대한 모순은 필수 수정으로, 창작적인 완성도는 점수와 제안으로 기록한다. 기존 동결 계약과 #12의 후보·검수 이력을 보존한다.
