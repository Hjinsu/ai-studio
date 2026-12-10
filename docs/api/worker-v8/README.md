# V8 Worker 출력 계약

## SCENES 작성과 검수

[SCENES JSON Schema](scenes.schema.json)는 두 역할이 공통으로 사용한다. 작성 답변은 단일 장면 목록으로 검수 역할에 전달한다. 검수 역할도 같은 구조의 최종 장면 답변을 반환한다.

- 장면과 샷의 segmentIds는 동결된 대본의 세그먼트 ID다. 장면 순서는 답변 배열 순서다. 기존 서버 검사가 세그먼트의 순서와 범위, 샷의 범위와 참조, 사실과 위험 표시를 검사한다.
- Java가 장면 ID s1, s2 등과 샷 ID s1-1, s1-2 등을 만든다. thumbnail.shotNumber는 전체 샷을 장면 순서대로 나열한 1부터 시작하는 순번이다.
- Java가 동결 대본에서 대본 해시, 낭독 문장, 자막을 복사한다. 승인 대본의 전체 길이를 SpeechTiming에서 구한 장면별 비중으로 배분한다.
- Java는 단일 목록에서 기존 SpecScenes의 장면 목록, DynamicScenePlan, ProductionSpec을 조립한다. 응답 원문은 기존 Worker 원본 보존 경로에 남긴다.

## SCRIPT 검수

[SCRIPT 검수 JSON Schema](script-review.schema.json)의 criteriaScores는 facts 25, hook 20, storytelling 15, retention 15, delivery 10, originality 10, channelFit 5점을 상한으로 한다. 각 항목은 0 이상의 정수이며 Java가 범위를 검사한 뒤 총점을 합산한다.

blockingIssues에는 차단 사유, revisionRequests에는 필수 수정, suggestions에는 선택 권고를 쓴다. Java는 실제 검수 엔진, 고정 대본의 SHA-256, 동결 RESEARCH 결과의 해시와 정책 버전을 결합하여 기존 ScriptVerdict 봉투 형식으로 제출한다.

필수 검사를 통과한 PASS가 목표 점수 80에 도달하면 즉시 채택한다. 유효한 대본이 목표에 미달하면 자동 수정은 최대 1회다. 접수된 검수 결과로 단계의 수정 한도에 도달하면 필수 검사와 근거 검증을 다시 통과한 후보 중 최고점을 채택한다. 동점이면 먼저 저장된 후보를 채택한다. 차단, 불확실, 재작성 판정, 필수 수정이 남은 후보는 자동 채택에서 제외한다. 자동 채택은 별도 판정으로 남기며 원래 후보와 점수는 보존한다.

## 활성화 조건

IFNOVA 신규 요청에서 `ai-studio.production.worker.v8-prompts`를 명시적으로 활성화하면 공통·역할·TTS 원문의 16개 파일을 검증한 V8 매니페스트를 동결한다. 서버의 연구 근거 수집과 `ai-studio.local-worker.cli.structured-output`이 전제다. 이전 요청의 동결 계약은 해당 버전으로 재생한다.

Vision V8 공통 원문은 도구 호출을 금지한다. Codex의 직접 이미지 첨부를 사용한다. Read 도구가 필요한 Claude Vision은 V8 요청에서 제외한다.

## 품질 순위 계약의 충돌

| 단계 | 대본·과학 | 시각 | 일관성 | 행동·움직임 | 연출 | 음향 |
|---|---:|---:|---:|---:|---:|---:|
| 장면 | 30 | 20 | 15 | 15 | 15 | 5 |
| 이미지 | 25 | 25 | 30 | 10 | 10 | 0 |
| 영상 | 25 | 15 | 20 | 30 | 10 | 0 |
| 편집 | 25 | 10 | 10 | 10 | 20 | 25 |

목표는 80점이다. 장면 검수 원문은 최종 단일 장면 목록만 반환하고 추가 검수 필드를 금지한다. 이미지·영상·편집은 기존 검사 키만 쓰도록 요구한다. 현재 출력은 배점별 점수를 표현하지 못하고 PASS만으로 유효 후보의 순위를 결정할 수 없다. 같은 검수 호출 안에서 점수와 근거를 전달할 별도 봉투 계약이 필요하다. 기존 스키마와 원문을 유지한다.
