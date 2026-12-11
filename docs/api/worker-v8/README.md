# V8 Worker 출력 계약

## SCENES 작성과 검수

[SCENES JSON Schema](scenes.schema.json)는 두 역할이 공통으로 사용한다. 작성 답변은 단일 장면 목록으로 검수 역할에 전달한다. 검수 역할도 같은 구조의 최종 장면 답변을 반환한다.

- 장면과 샷의 segmentIds는 동결된 대본의 세그먼트 ID다. 장면 순서는 답변 배열 순서다. 기존 서버 검사가 세그먼트의 순서와 범위, 샷의 범위와 참조, 사실과 위험 표시를 검사한다.
- Java가 장면 ID s1, s2 등과 샷 ID s1-1, s1-2 등을 만든다. thumbnail.shotNumber는 전체 샷을 장면 순서대로 나열한 1부터 시작하는 순번이다.
- Java가 동결 대본에서 대본 해시, 낭독 문장, 자막을 복사한다. 승인 대본의 전체 길이를 SpeechTiming에서 구한 장면별 비중으로 배분한다.
- Java는 단일 목록에서 기존 SpecScenes의 장면 목록, DynamicScenePlan, ProductionSpec을 조립한다. 응답 원문은 기존 Worker 원본 보존 경로에 남긴다.

## SCRIPT 작성과 검수

신규 요청의 `ifnova-expert-prompts-8-2` SCRIPT 작성 스키마에는 `estimatedDurationMs`가 없다. Worker가 낭독문에서 제작 계획용 추정치를 계산해 기존 저장 형식에 넣는다. 작성과 검수 입력에서 목표 시간과 작성자가 입력할 길이 값은 제외한다. 이 계약의 대본 검증에는 길이 하한·목표·상한과 신고 길이 오차 규칙을 적용하지 않는다. 제작 단계는 실제 정규화 TTS 샘플로 길이를 계산하며 기존 최종 Shorts 한도와 비용 검사를 적용한다.

[SCRIPT 검수 JSON Schema](script-review.schema.json)의 criteriaScores는 facts 25, hook 20, storytelling 15, retention 15, delivery 10, originality 10, channelFit 5점을 상한으로 한다. 각 항목은 0 이상의 정수이며 Java가 범위를 검사한 뒤 총점을 합산한다.

blockingIssues에는 차단 사유, revisionRequests에는 필수 수정, suggestions에는 선택 권고를 쓴다. Java는 실제 검수 엔진, 고정 대본의 SHA-256, 동결 RESEARCH 결과의 해시와 정책 버전을 결합하여 기존 ScriptVerdict 봉투 형식으로 제출한다.

필수 검사를 통과한 PASS가 목표 점수 80에 도달하면 즉시 채택한다. 유효한 대본이 목표에 미달하면 자동 수정은 최대 1회다. 접수된 검수 결과로 단계의 수정 한도에 도달하면 필수 검사와 근거 검증을 다시 통과한 후보 중 최고점을 채택한다. 동점이면 먼저 저장된 후보를 채택한다. 차단, 불확실, 재작성 판정, 필수 수정이 남은 후보는 자동 채택에서 제외한다. 자동 채택은 별도 판정으로 남기며 원래 후보와 점수는 보존한다.

## 활성화 조건

IFNOVA 신규 요청에서 `ai-studio.production.worker.v8-prompts`를 명시적으로 활성화하면 공통·역할·TTS 원문의 16개 파일을 검증한 V8 매니페스트를 동결한다. 서버의 연구 근거 수집과 `ai-studio.local-worker.cli.structured-output`이 전제다. 이전 요청의 동결 계약은 해당 버전으로 재생한다.

신규 요청은 V8 개정판 `ifnova-expert-prompts-8-2`를 동결한다. V8 및 V8-1에 동결된 요청은 당시 SCRIPT 계약을 계속 사용한다. Vision 원문이 허용하는 읽기 전용 첨부 열람을 Claude가 사용할 수 있으며, 기존 엔진 준비 상태와 전환 정책을 적용한다. 기존 V8 동결 요청에는 원래 공통 문구 및 Codex 제한이 적용된다.

## 품질 점수 봉투

| 단계 | 대본·과학 | 시각 | 일관성 | 행동·움직임 | 연출 | 음향 |
|---|---:|---:|---:|---:|---:|---:|
| 장면 | 30 | 20 | 15 | 15 | 15 | 5 |
| 이미지 | 25 | 25 | 30 | 10 | 10 | 0 |
| 영상 | 25 | 15 | 20 | 30 | 10 | 0 |
| 편집 | 25 | 10 | 10 | 10 | 20 | 25 |

목표는 80점이다. 개정판의 장면·이미지·영상·최종 Vision·편집 검수는 같은 응답에 result와 quality를 반환한다. result는 기존 단계 스키마의 객체다. quality의 키는 science, visual, consistency, motion, direction, sound이며 각 값은 points와 reason을 갖는다. 관찰할 수 없거나 최대 배점이 0인 항목은 points를 null로 기록한다. 최종 Vision은 영상 배점을 사용한다. Java가 관찰 항목의 점수 합을 해당 항목의 최대점 합으로 나누고 100을 곱해 반올림한다. 관찰 가능한 항목이 없으면 총점은 null이다.

Worker는 기존 서버 검증기에 result를 전달하고 원 응답과 정규화한 점수·근거를 Worker 응답 보존 위치에 기록한다. 서버는 채택 트랜잭션에서 결과 해시를 대조하고 점수·근거를 다시 계산해 별도 감사 기록을 남긴다. SCENES와 EDIT는 검증을 통과한 결과를 요청·입력·검수 정책에 묶어 저장한다. 80점 미만 PASS에는 기존 자동 재시도 여유를 적용한다. 목표에 도달하거나 재시도 한도에 도달하면 유효 후보 중 최고점, 동점이면 최초 저장 후보를 선택한다. 점수를 계산할 수 없는 후보는 점수가 있는 유효 후보 뒤에 둔다.

SCENES는 현재 lease와 교환을 확인하고 선택된 원본 교환을 단계 결과에 연결한다. EDIT는 같은 입력과 현재 revision 안에서 새 실행을 요청하고 선택된 계획의 원본 바이트와 PASS 검수를 렌더에 연결한다. 후보 및 채택 기록은 V32에 저장한다. 기존 실패 격리와 실행 승인, 정산 한도를 적용한다.
