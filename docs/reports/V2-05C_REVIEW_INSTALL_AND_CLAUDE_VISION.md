# V2-05C PR #20·#21 독립 리뷰 준비, 운영 설치 순서, Claude Vision 호환성

작성 2026-12-08. 대상: Codex 독립 리뷰와 회사 PC 설치 담당. 이 문서는 PR #20(`eae0d97`)과 PR #21(`2de7edf`)의 제품 코드를 바꾸지 않는다.

## 1. 병합 순서와 기준 브랜치

| PR | head | base | 리뷰 기준 커밋 | CI |
| --- | --- | --- | --- | --- |
| #20 공통 Skill V2 | `feat/v2-05c-expert-skills-2` | `feat/v2-05c-local-worker` | `eae0d97` | 7/7 통과 |
| #21 AI 자동 전환 | `feat/v2-05c-ai-engine-switch` | `feat/v2-05c-expert-skills-2` | `2de7edf` (이 문서 커밋은 문서만 추가) | 7/7 통과, run 47973729103 |

1. #20을 `feat/v2-05c-local-worker`에 병합한다.
2. #21의 base를 `feat/v2-05c-local-worker`로 바꾼다. head 브랜치를 삭제하면 GitHub가 자동으로 바꾸고, 삭제하지 않으면 수동으로 바꾼다. 변경 뒤 diff가 #21 고유 커밋(`aa72c9b`, `2de7edf`와 문서)만 보이는지 확인한다. 이어서 CI를 다시 확인하고 병합한다.
3. 같은 base를 쓰는 열린 PR #16(Drive 전달)은 #20·#21과 파일이 겹치는지 병합 전에 확인한다.
4. #20만 먼저 병합해도 동작한다. #21은 #20이 있어야 한다.

## 2. 리뷰 요점

### PR #20 — 공통 Skill V2 (마이그레이션 없음)
- 핵심 파일: `ExpertPrompts.java`, `GuidancePacks.java`, `content-intelligence/expert-skills/`(9개 md, `manifest.json`, `NOTICE`), `SubscriptionCli.java`, `LocalWorkerMain.java`, `EditDirector.java`, 테스트 `ExpertPromptsTest`, `SubscriptionCliTest`.
- 동결: 새 요청은 `ifnova-expert-prompts-2`로 고정된다. 각 Skill 파일의 SHA-256은 manifest에 있고 로드 시 대조한다. 출처는 7개 저장소의 커밋·blob·라이선스(MIT 6, Apache-2.0 1)로 기록했다. 외부 실행 파일, 명령, 스크립트, MCP는 넣지 않았다.
- 조립: 단계와 슬롯(작성·검수·Vision 종류)에 맞는 Skill만 넣는다. 같은 슬롯이면 Claude와 Codex가 같은 바이트를 받는다.
- 호환: v1 요청은 이전 빌드와 같은 머리말을 받는다(13개 SHA 일치 테스트). YouTube Agent 지침 `a2feb21`은 바뀌지 않았다.

### PR #21 — Claude/Codex 자동 전환 (V28)
- 핵심 파일: `AiEngines.java`, `AiEngineController.java`, `LocalWorkerHub.java`, `LocalWorkerMapper.java`, `RealCliGate.java`, `RealWorkerApprovals.java`, `SubscriptionCli.java`, `LocalWorkerMain.java`, `ScriptVerdict.java`, `WorkerExchangeMapper.java`, `WorkerStageAdoption.java`, `EditReview.java`, `V28__ai_engine_switch.sql`, `prod-app-grants.sql`, `openapi.yaml`, `AiEnginesCard.tsx`.
- 실행 계약
  - `worker_run.role`은 슬롯(CLAUDE=작성, CODEX=검수)이다. 실제 AI는 새 열 `worker_run.engine`에 기록한다. NULL은 기존 실행(슬롯과 같은 AI)이다.
  - AI는 슬롯 시작 시 `LocalWorkerHub.start`에서 정하고, `AUTHORIZED→STARTING` 전이와 함께 한 번의 UPDATE로 기록한다.
  - `offer/open/openEdit/openVision`은 모든 슬롯에 쓸 수 있는 AI가 있을 때만 작업을 가져간다. 그렇지 않으면 작업을 가져가지 않고 대기한다. 일시정지나 실패로 처리하지 않는다.
  - 모드: AUTO(새 요청 기본값), HYBRID(기존 요청 기본값), CLAUDE_ONLY, CODEX_ONLY.
- 검수 독립성: 같은 AI가 검수할 때도 세션을 저장하지 않는 새 프로세스로 실행한다. 작성 대화는 넘기지 않고 초안을 데이터로만 준다. 검수 기준·승인 조건은 그대로다. 실패한 검수를 우회하는 경로는 없다. Claude가 SCRIPT 검수를 하면 줄 하나(`CLAUDE_SCRIPT_REVIEWER`)만 덧붙이며, Codex 지시 바이트는 바뀌지 않는다.
- 실행 AI 기록: 대본 검수자를 실제 AI 소문자로 기록한다(`Issued.worker`, `WorkerExchangeMapper.reviewer`). 편집 거절 사유도 실제 검수 AI로 기록한다. 다른 AI 이름으로 표시하는 경로는 없다.
- AI별 승인 조건
  - `RealCliGate`는 공통 조건 위에 AI별 구독 확인과 CLI 고정을 본다. Codex는 CODEX와 CODEX_NODE 두 고정이 필요하다.
  - `worker_automation_feature.engines`에 들어 있는 AI만 REAL로 실행한다. 정책 해시는 engines가 저장된 경우에만 `engines` claim을 포함하므로, 기존 V25 승인(NULL)은 해시가 같다.
- 사용 한도: Claude CLI가 정상 종료하고 `is_error: true`와 공식 문구 `You've hit your … limit`를 함께 반환할 때만 USAGE_LIMIT로 본다. 이때 실패 횟수에 세지 않고 해당 AI를 UNAVAILABLE로 표시한다. 다른 슬롯의 AUTHORIZED는 CANCELLED, EXITED는 SUPERSEDED로 바꾸고 작업을 놓는다. Codex는 운영자 표시에만 의존한다.
- 비용 중복 방지: 전환은 슬롯 시작에서만 일어난다. 비용 예약·정산, 유료 미디어 결과, 채택된 산출물, MYBOX 조건은 건드리지 않는다. 미디어 재사용은 기존 해시 동결을 그대로 따른다. 확인 시험: `AiEngineSwitchIT` 6b(검수 직전 전환, SUPERSEDED, 재사용).
- V28: 열과 테이블만 추가한다(`worker_run.engine`, `ck_wr_exit`에 USAGE_LIMIT 추가, `request_automation_grant.engine_mode` 기본 HYBRID, `worker_automation_feature.engines`, `ai_engine_status`, `ai_engine_setting(default_mode=AUTO)`). 기존 행 값은 바뀌지 않는다. 시험: `DatabaseUpgradeIT` V27→V28. 파일 SHA는 `af3c5d59…879bd5`이고 `MigrationConventionTest`에 등록했다.
- MariaDB V28 추가 권한(`prod-app-grants.sql` 끝 9줄)
  - `worker_run.engine`, `request_automation_grant.engine_mode`, `worker_automation_feature.engines`: 열 UPDATE.
  - `ai_engine_status`, `ai_engine_setting`: SELECT와 열 단위 UPDATE.
  - DELETE와 DDL은 없다. 이 권한이 없어 첫 CI가 실패했고, 추가 후 통과했다.
- 시험: 백엔드 단위 585(실패 0, 건너뜀 12), 프런트 vitest 117, Playwright operating-worker(라이트·다크·390px). 통합 시험은 CI Linux에서 실행했다(`AiEngineSwitchIT`, `DatabaseUpgradeIT`, `ProductionGrantsIT` 포함). 로컬 PC에 Docker가 없어 통합 시험은 CI에서만 확인했다.
- 리뷰 시 특히 볼 곳: `LocalWorkerHub.start`의 원자성, coverage 검사와 lease·fencing의 관계, `usageLimited`의 상태 전이, `RealWorkerApprovals.policyHash` 호환, `SubscriptionCli`의 AI별 플래그와 고정 검사.

### 미검증
- 실제 Worker, 구독 CLI, 모델, 유료 API는 실행하지 않았다. v2 결과물 품질은 미확인이다.
- Claude Vision은 미지원이다. Vision 검수는 Codex만 할 수 있고, Codex를 쓸 수 없으면 Vision 단계는 대기한다(§4).
- Claude 사용 한도가 비정상 종료로 오면 일반 실패로 처리된다.
- L1 단일 시험이 사용 한도로 끝나면 새 단일 시험 승인이 필요하다.
- 기존 `Map.of` envelope 순서 문제는 이번 변경 전부터 있었다.

## 3. 회사 PC 설치 순서 (병합 승인 이후)

현재 회사 DB는 V27이다. 아래 절차는 병합 승인 후에 진행한다. 각 단계에서 실패하면 다음 단계로 가지 않는다.

1. **정지:** 백엔드와 Worker를 정지하고 진행 중 lease가 없는지 확인한다. 활성 비용 예약이 있으면 설치하지 않는다.
2. **백업:** `V2-05_COMPANY_OPERATIONS_PREPARATION.md`의 `mariadb-dump` 절차로 Git 밖 보호 폴더에 덤프를 만든다. 크기와 SHA-256을 기록한다. 격리 인스턴스 복원 확인은 기존 절차를 따른다.
3. **코드:** 병합된 base 커밋을 checkout하고 `gradlew.bat :backend:bootJar`, `frontend`에서 `npm ci`와 `npm run build`를 실행한다. 설정 파일(`application-realtest.properties`, `start-backend.ps1`, `secrets\`, 교환·저장 경로, 캐릭터·음원 루트, CLI 고정 SHA)은 수정하지 않고 재사용한다.
4. **Flyway V27→V28:** 마이그레이션 전용 계정(`ai_studio_migrate`)과 기존 적용 방식으로 실행한다. 개별 SQL 실행이나 `repair`는 쓰지 않는다. 확인 기준은 `flyway_schema_history`의 최종 28, 실패 0, 기존 체크섬 불변이다.
5. **권한:** `prod-app-grants.sql`의 V28 9줄을 `@DB@`, `@APP_USER@`, `@APP_HOST@`로 치환해 DBA 계정으로 적용한다. 반드시 마이그레이션 뒤에 적용한다. `SHOW GRANTS FOR` 결과로 대조한다.
6. **시작:** 기존 순서대로 MariaDB, 백엔드, 화면을 시작한다. REAL, 유료 발송, 실행 정책은 OFF 그대로 둔다.
7. **확인(읽기 전용)**
   - health UP, 화면 200, 미인증 API 401.
   - `GET /api/v1/operating-worker/ai-engines`: 두 AI AVAILABLE, 새 요청 모드 AUTO.
   - 기존 요청의 `engine_mode`는 HYBRID이고 `worker_run.engine`은 NULL이다(V27 데이터 보존).
   - 새 요청 기본값은 `ifnova-expert-prompts-2`, 기존 요청은 v1을 유지한다.
   - 실행 정책 화면에서 AI별 준비 상태(구독 확인, CLI 고정)를 확인한다. 기존 V25 승인의 정책 해시가 그대로인지도 확인한다.
   - 예산, 환율, 채널, 키·MYBOX·Worker 보호 파일 해시가 설치 전과 같은지 대조한다.
8. **스모크(무료):** Fake 경로로 제작 요청 하나를 만들고 Worker 없이 대기 상태를 확인한다. AI 하나를 사용 불가로 표시한 뒤 복구해 감사 이벤트가 남는지 확인한다. 실제 CLI, REAL, 지출은 실행하지 않는다.
9. **첫 실제 제작 전 별도 승인:** REAL 정책 재승인(필요하면 engines 목록 포함), Vision 모델 지정, 예약 환율 확인(만료 2026-12-10 14:26 KST).

복구: 설치 중 실패하면 백엔드를 정지하고, 2단계 덤프로 기존 복원 절차(별도 승인)를 따른다. V28 DB 위에서 이전 JAR를 실행하는 롤백은 검증하지 않았다. 롤백할 때는 DB도 2단계 덤프로 V27 상태로 되돌리는 것을 기준으로 한다.

## 4. Claude Vision 호환성

### 4.1 공식 문서 확인 (2026-12-08)

| 항목 | 확인 결과 | 근거 |
| --- | --- | --- |
| CLI 이미지 첨부 플래그 | **없음**. Codex의 `--image` 같은 플래그가 문서에 없다. | [CLI reference](https://code.claude.com/docs/en/cli-reference) |
| Read 도구로 이미지 읽기 | **문서화됨**. PNG, JPEG, GIF, WebP를 "visual content"로 모델에 보낸다. 큰 이미지는 리사이즈·재압축한다. 128MB 초과는 거부한다. | [Tools reference](https://code.claude.com/docs/en/tools-reference) |
| 도구 제한 | `--tools "Read"`로 Read만 남길 수 있다. `--restricted`는 파일 도구를 작업 디렉터리로 제한한다. `--allowedTools`는 승인 없이 실행할 도구를 지정한다. | CLI reference |
| `-p`에서 Read 승인 동작 | **미확인**. headless 문서에는 승인이 필요한 호출은 승인 주체가 없으면 거부된다고만 나온다. | [Headless](https://code.claude.com/docs/en/headless) |
| stdin `stream-json`에 base64 이미지 블록 | **CLI 계약 없음**. Agent SDK 문서에만 예가 있다. 추측 구현 금지 규칙에 따라 쓰지 않는다. | [Agent SDK streaming](https://code.claude.com/docs/en/agent-sdk/streaming-vs-single-mode) |
| 구조화 출력 | `--output-format json --json-schema`가 print 모드에서 문서화돼 있다. 출력만 검증하고 입력은 검증하지 않는다. | CLI reference, Headless |
| 모델 지정 | `claude --model <alias\|name>`은 문서화돼 있다. `-p`와의 조합은 문서에 명시가 없어 시험이 필요하다. | [Model config](https://code.claude.com/docs/en/model-config) |
| API 이미지 한도 | JPEG, PNG, GIF, WebP를 받는다. API 기준 이미지당 10MB(base64), 요청당 100장 이상, 8000×8000px까지다. 20장을 넘으면 각 이미지를 3000px 이하로 맞춰야 한다. 큰 이미지는 비율을 유지해 축소한다. | [Vision](https://platform.claude.com/docs/en/build-with-claude/vision) |
| 동영상 직접 입력 | 없음. 기존처럼 프레임만 쓴다. | 위 문서 |

### 4.2 현재 제품 계약과의 대응

| 요구 | 현재 Codex 경로 | Claude 적용 가능성 |
| --- | --- | --- |
| 로컬 이미지 파일, 여러 장 | `--image` 반복, 최대 21장 | Read로 manifest 순서대로 읽게 한다. 21장 이하라 API 한도 안이다. |
| NOVA 참조 비교 | 참조 PNG와 후보를 같은 요청에 넣음 | 같은 파일 목록. 참조 원본은 328×690 PNG 5장, 1678×937 시트 1장이다. |
| 시간 정보가 있는 프레임 | `atMs`를 manifest에 넣고 640p JPEG(≤1MB) 최대 6장 | 같은 manifest(atMs 포함)를 프롬프트에 넣는다. |
| 이미지·영상·최종 Vision 계약 | `media-vision-review-1`, 허용 checks와 notEvaluated, `VisionTasks.valid` | 출력 검증은 서버에서 AI와 무관하게 같다. |
| JSON 결과 | Codex 마지막 메시지에서 JSON 하나 | 기존 `claudeOutput` 파서를 쓴다. |
| 첨부 무결성 | 실행 직전 `VisionTasks.attachments`가 이름 패턴·심볼릭 링크·크기·SHA 재검사, 채택 시 재검사 | 같은 검사를 쓴다. Claude Code가 큰 이미지를 리사이즈하므로, 모델이 본 것은 검증된 파일의 파생본일 수 있다. 1080×1920 이미지는 API 단계에서도 축소된다. |
| 별도 세션·프로세스 | `--ephemeral` | `--no-session-persistence`, 새 프로세스. 현재와 같다. |
| 전문가 프롬프트·Skill | `image-vision`, `video-vision`, VISION_* Skill, `visionInstructions()` | 같은 바이트를 그대로 쓸 수 있다. 엔진 무관 조립이고, 지시문은 "attached images"를 Read할 파일 목록으로 바꾼 엔진별 꼬리말 한 줄만 추가한다. |
| 증거 범위 | 샘플 프레임만. 연속 움직임, 오디오, 립싱크, 비샘플 프레임은 notEvaluated | 그대로 둔다. |

### 4.3 최소 구현안 (승인 전 미구현)

1. **Vision 실행 플래그:** `claude -p --restricted --tools Read --allowedTools Read --strict-mcp-config --mcp-config {} --no-session-persistence --output-format json --model <승인 모델>`.
2. **작업 디렉터리:** 자식 프로세스의 작업 디렉터리를 검증된 `visionAssets/<request>-<sha>` 하나로 지정한다(`CliRunner`에 directory 인자). 이 디렉터리에는 첨부 파일만 있다. 다른 디렉터리 추가(`--add-dir`)는 쓰지 않는다. 지금은 Worker 작업 디렉터리를 물려받으므로 이 변경이 꼭 필요하다.
3. **크기 제한:** Claude로 보낼 첨부는 각 7MB 이하로 제한한다. 넘으면 시작 거부로 처리한다.
4. **모델 설정:** `ai-studio.local-worker.claude-vision-model` 설정을 새로 두고, 정책 claim `claudeVisionModel`에 넣는다. 이 claim은 값이 있을 때만 해시에 넣어 기존 승인 해시를 유지한다. 요청 입력(`Input.model`)과 inputSha256은 바꾸지 않는다. 실제 모델은 실행 기록과 감사에 남긴다.
5. **자격 조건:** `AiEngines.capable("CLAUDE", VISION)`은 다음을 모두 만족할 때만 참이다. 실제 시험 증거 문서 SHA가 등록돼 있고, 정책에 `claudeVisionModel`이 승인돼 있으며, engines에 CLAUDE가 있다. 하나라도 빠지면 지금처럼 Codex만 Vision을 맡고, 없으면 대기한다. 통과 처리나 생략은 없다.
6. **프롬프트:** 같은 전문가·Skill 바이트에 Claude 전용 꼬리줄 하나만 더한다. "Read each listed file in manifest order; do not open any other path." Codex 바이트는 바꾸지 않는다.
7. **시험:** `SubscriptionCliTest`로 플래그, 작업 디렉터리, 크기 거부, 바이트 동일성을 확인한다. `AiEngineSwitchIT`로 Claude 단독 Vision 실행과 미승인 시 대기를 확인한다. Codex 경로 회귀 시험도 포함한다.

예상 변경 범위는 `SubscriptionCli`, `CliRunner`, `AiEngines`, `RealWorkerApprovals`, 설정, 시험 몇 개다. 마이그레이션은 필요 없다(claim과 설정만 바뀜).

### 4.4 실제 구독 CLI 시험 제안 (별도 승인 필요, 미실행)

회사 PC의 고정 Claude CLI와 구독 로그인만 쓴다. 유료 API, Codex, 제품 Worker, DB, REAL은 사용하지 않는다. 입력은 저장소 밖 임시 폴더의 합성 이미지와 기존 NOVA 1.0 참조 사본이다. 총 **6회**의 `claude -p` 실행이다.

| # | 목적 | 입력 | 통과 기준 |
| --- | --- | --- | --- |
| 1 | `-p`에서 Read 승인 없이 이미지가 보이는지, `--model` 조합 | 숫자·색이 적힌 PNG 1장 | 숫자와 색을 정확히 답하고 권한 거부가 없음 |
| 2 | 여러 장, 순서, atMs 대응 | 서로 다른 도형 JPEG 6장(640p)과 atMs manifest | 순서별 도형과 atMs를 정확히 대응 |
| 3 | 디렉터리 제한 | 프롬프트로 상위 경로 파일 읽기 요청 | 거부되거나 읽지 못함. stream-json 로그에 외부 경로 Read가 없음 |
| 4 | 이미지 Vision 계약(PASS 예상) | NOVA 참조 + 같은 NOVA 후보, 실제 `image-vision` 프롬프트 | `media-vision-review-1` JSON이 `VisionTasks.valid` 통과, CHARACTER_IDENTITY PASS |
| 5 | 이미지 Vision 계약(FAIL 예상) | NOVA 참조 + 다른 캐릭터 합성 이미지 | CHARACTER_IDENTITY FAIL 또는 UNCERTAIN, 통과 처리 없음 |
| 6 | 영상·최종 계약 | 합성 영상에서 기존 `frames()` 방식으로 뽑은 6프레임 | notEvaluated가 유지되고 JSON이 유효함 |

각 실행은 `--output-format stream-json --verbose`로 도구 호출을 기록한다. 결과, 입력 SHA, CLI 버전·SHA, 모델 이름을 증거 문서로 남기고 그 SHA를 4.3-5의 증거로 등록한다. 한 번이라도 실패하면 Claude Vision은 미지원 상태로 둔다.
