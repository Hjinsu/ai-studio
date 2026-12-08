# V2-05C Claude Vision 조건부 구현

작성 2026-12-08. 사용자 승인(「Claude Vision 실제 CLI 시험 및 조건부 구현 승인」)에 따른 후속 구현이다. 필수 시험 7회가 모두 통과해 구현했다. 시험 근거는 [실제 CLI 시험 증거](V2-05C_CLAUDE_VISION_CLI_TRIAL.md)에 있다. PR #21 브랜치 위의 후속 브랜치 `feat/v2-05c-claude-vision`이며, DB 마이그레이션은 없다.

## 1. 동작

- **활성화 조건:** Claude가 Vision을 검수하려면 다음 셋이 모두 필요하다.
  - `ai-studio.local-worker.claude-vision-model`: 모델 이름. 시험한 모델은 `claude-sonnet-5-5`다.
  - `ai-studio.local-worker.claude-vision-evidence-sha256`: 증거 문서의 SHA-256(LF, Git 저장본 기준).
  - 이 두 값이 포함된 REAL 실행 정책 승인. engines를 지정한 경우 그 목록에 CLAUDE가 있어야 한다.
  - 하나라도 없으면 지금처럼 Codex만 Vision을 맡는다. Codex도 쓸 수 없으면 대기한다.
- **정책 해시:** 두 값이 있을 때만 claim `claudeVisionModel`, `claudeVisionEvidence`, `claudeVisionScope: L2-CLAUDE-READ`를 넣는다. 설정하지 않은 설치의 정책 해시와 기존 승인은 그대로다.
- **AI 선택:** Vision 검수 자리도 다른 검수와 같이 모드를 따른다. AUTO는 Codex 다음 Claude 순이고, CLAUDE_ONLY와 CODEX_ONLY는 해당 AI만 쓴다. 다만 각 AI는 자기 Vision 모델이 승인됐을 때만 후보가 된다. Codex Vision 모델이 없으면 Codex는 Vision을 맡지 않는다.
- **입력 기록:** `media-vision-review-1`의 `model`은 Codex 승인 모델이 있으면 그 값, 없으면 Claude 승인 모델이다. 실제 실행 AI는 `worker_run.engine`에 기록한다. REAL 실행 감사(`REAL_WORKER_RUN_AUTHORIZED`)에는 `engine`과 `model`을 기록한다.
- **모델 전달:** 백엔드가 begin 응답에 그 AI의 승인 Vision 모델(`model`)을 넣고, Worker는 그 값만 쓴다.
- **Claude 실행 방식:**
  - 플래그는 시험과 같다: `-p --restricted --tools Read --permission-prompts none --strict-mcp-config --mcp-config {"mcpServers":{}} --no-session-persistence --model <승인 모델> --output-format json`.
  - Worker는 매니페스트의 이름 패턴, 링크, 크기, SHA를 검사한다. 이어서 각 파일을 읽은 바이트로 SHA를 다시 계산하고, 그 바이트만 CLI의 새 작업 폴더에 `image-NN.png|jpg`로 쓴다. Claude가 보는 폴더에는 검증된 첨부와 CLI 자신의 입출력 파일만 있다.
  - 장당 7 MiB를 넘거나, 모델이 없거나 형식이 틀리거나, 파일을 놓을 수 없는 실행기면 시작하지 않는다(START_FAILED).
- **프롬프트:** 전문가 Vision 텍스트, 공통 Skill, `visionInstructions`는 Codex와 같은 바이트다. Claude에는 `CLAUDE_VISION_READER` 한 줄만 더한다. Codex의 바이트와 플래그(`--image`)는 바뀌지 않았다.
- **결과 처리:** 결과 계약, `VisionTasks.valid`, 채택, MYBOX 조건(최종 Vision PASS와 MP4 SHA 결합)은 바뀌지 않았다. MYBOX는 실행 AI를 보지 않는다. Claude의 REJECT도 그대로 채택하며, 다른 AI에게 다시 맡기지 않는다.

## 2. 변경 파일

- `SubscriptionCli`: Claude Vision 경로, `Child`의 파일 배치 실행, `CLAUDE_VISION_READER`, `CLAUDE_MAX_IMAGE`.
- `CliRunner`: 검증된 파일을 자식 작업 폴더에 배치. 이름은 첨부 패턴만 허용한다. 비Windows에서는 파일이 있을 때만 작업 폴더를 지정한다.
- `LocalWorkerMain`: begin 응답의 `model`을 작업에 전달하고 `Child.of(runner)`를 쓴다.
- `RealWorkerApprovals`: `withClaudeVision`, `visionModel(engine)`, 정책 claim, Vision 허가 조건, 감사 `model`.
- `AiEngines`: Vision 가능 여부를 승인된 모델로 판단.
- `LocalWorkerHub`: AI 선택에 반영하고 `visionModel(instance, token, engine)`를 추가.
- `LocalWorkerServer`: begin 응답에 `model` 추가.
- `VisionTasks`: 준비 조건, 입력 모델, eligible 비교를 Claude 단독 승인에도 맞춤.
- 시험: `SubscriptionCliTest`, `CliRunnerTest`, `AiEnginesTest`, `VisionTasksTest`, `RealWorkerApprovalsIT`.

## 3. 모의 검증 (실제 Worker, CLI, 유료 호출 없음)

| 시나리오 | 시험 |
| --- | --- |
| AUTO: Claude 작성, Codex 검수 | `AiEngineSwitchIT` (1) |
| Codex 불가: Claude가 작성·검수 | `AiEngineSwitchIT` (2), (5), (6b) |
| Claude 불가: Codex가 작성·검수 | `AiEngineSwitchIT` (4), (6) |
| 이미지 Vision: Codex 실행 | `RealWorkerApprovalsIT` 첫 Vision 교환 |
| 영상 Vision: Codex 불가 → Claude 실행, Claude 모델 전달·감사, REJECT 채택 후 재검수 없음 | `RealWorkerApprovalsIT.verifyClaudeVision` |
| 두 AI 모두 불가: 최종 Vision 대기 후 복구 시 Codex 실행 | 같은 시험 |
| Claude만 승인(Codex 모델 없음): 입력 모델과 eligible | `VisionTasksTest` |
| 미승인 Claude Vision 거부, 크기, 위조, 모델 누락, 파일 배치 불가 | `SubscriptionCliTest`, `AiEnginesTest`, `CliRunnerTest` |
| 유료 공급자 호출 없음 | 위 IT에서 `provider_operation` 0 |
| 생성 미디어 재사용, 비용 중복 방지, MYBOX 조건 | 전환은 검수 슬롯 시작에서만 일어나며 미디어·비용 경로를 건드리지 않음. 기존 시험 전체 회귀로 확인 |

## 4. 설치와 활성화 (별도 승인 후)

1. PR #20, #21, 이 PR을 병합하고 V28과 V28 권한을 적용한다([설치 순서](V2-05C_REVIEW_INSTALL_AND_CLAUDE_VISION.md)).
2. 회사 시험 설정에 두 값을 넣는다.
   - `ai-studio.local-worker.claude-vision-model=claude-sonnet-5-5`
   - `ai-studio.local-worker.claude-vision-evidence-sha256=<Git에 저장된 시험 증거 문서의 SHA-256>`
3. REAL 실행 정책을 다시 승인한다. 정책 해시가 바뀌므로 기존 승인은 무효가 된다. Claude 단독으로 운영하려면 engines에 CLAUDE를 포함한다.
4. Claude CLI를 업데이트하면 고정 SHA가 바뀐다. 이때는 시험을 다시 하고 다시 승인해야 한다.

## 5. 미검증

- 실제 생성 미디어에 대한 Claude 판정 품질.
- 제품 Job Object 경로에서의 실제 Claude Vision 실행. 시험은 같은 플래그와 환경으로 별도 실행했다.
- `-p` 사용량 차감 방식의 최신 공식 근거.
