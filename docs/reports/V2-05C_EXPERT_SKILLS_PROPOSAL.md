# V2-05C 공통 전문가 Skill 지침팩 및 Claude/Codex 자동 전환 제안

2026-12-08 KST · 기준 제품 `8c25653c6ae2421603b6076adc7adb9f14e1e797`(PR #19 병합) · 작성 Claude Code · **사용자 승인(2026-12-08)** · 구현 기록: [Skill V2](V2-05C_EXPERT_SKILLS_IMPLEMENTATION.md)

> 승인 후 구현에서는 팩 이름을 승인 목록대로 `youtube-storytelling`, `production-quality-assurance`로 확정했다. 전문가 역할과 겹치는 문장은 제거했다. 초안 폴더 대신 제품 리소스 `backend/src/main/resources/content-intelligence/expert-skills/`가 기준이다. 아래 크기는 제안 당시 추정이며, 실측은 구현 기록에 있다.

## 1. 요약

- PR #19의 `ifnova-expert-prompts-1`은 `8c25653`으로 병합됐고, 이 PC에도 반영돼 있다. 전문가 역할 12종과 창작 방향은 그대로 유지하며 다시 구현하지 않는다.
- 후보 저장소 10곳(9개 지정 + 기존 YouTube Agent)의 실제 SKILL.md와 참조 문서를 커밋 고정본으로 읽었다. **9개 공통 지침팩 초안**([제품 리소스](../../backend/src/main/resources/content-intelligence/expert-skills/))을 직접 다시 작성했다. 원문은 복제하지 않았다.
- 지침팩은 Claude·Codex 공용이며 실행 AI와 무관하게 같은 버전·SHA가 적용된다. 단계별로 필요한 팩만 전달한다. 증가량은 요청당 1.4~7.1 KB다(§6).
- **자동 전환은 지금 구현하면 안 된다.** 현재 제품은 역할 이름 `CLAUDE`/`CODEX`가 곧 실행 AI다. 실행 게이트가 두 구독을 모두 요구하고, SCRIPT 판정은 `reviewer: codex`만 채택한다. 이를 바꾸는 것은 실행 승인과 검수 계약의 변경이므로 사용자 승인이 필요하다(§7). 또한 두 CLI 모두 비대화형 한도 소진 신호가 공식 계약으로 문서화돼 있지 않다(§7.2).
- 최초 실제 제작은 현행 `ifnova-expert-prompts-1`로 가능하다. 지침팩과 자동 전환은 최초 제작의 선행 조건이 아니다. 다만 현행 구조에서는 Codex 사용량이 제작 1건을 끝까지 감당해야 한다(§9).

## 2. 조사 대상 · 커밋 · 라이선스

모두 2026-12-08 기본 브랜치 HEAD를 커밋으로 고정해 GitHub API로 내려받았다. 외부 스크립트, 설치 명령과 MCP는 실행하지 않았다.

| 저장소 | 커밋 | 라이선스 | 검토 경로(blob) | 기존 적용 | 판정 |
|---|---|---|---|---|---|
| K-Dense-AI/scientific-agent-skills | `06ce43d059369d7e1d7c3dad9f9df57c120f9368` | MIT (K-Dense Inc.) | scientific-brainstorming `487a1a0`, hypothesis-generation `cac00e1`, scientific-critical-thinking `2a2fc15`, literature-review `5178dce` | 없음 | 부분 채택 |
| Jakeschincariol/youtube-agent-skill | `a2feb2104981a375ffd4f87ee04f4f5344ac43c6` | MIT | yt-script `4b41cf1` | **적용됨** (`yt-agent-guidance-1+a2feb21`) | 고정 유지. HEAD도 같은 커밋이다. |
| developer-shanawar/documentary-video-skill | `e480abe04d0c22c324516a85c6c8371ba5aacace` | MIT (Shanawar) | engaging-scripting `a0c0033`, fact-check-checklist `0bb624f`, sound-design `842a85d` | 없음 | 부분 채택 |
| g0dam/video-studio-skills | `a99151bc42f8de7a73a6ca3caa2ab10a6a653a46` | MIT (g0dam) | video-story-lab `ef51736`, video-asset-bible `78b7d12`, video-shotboard-director `029d48b`, video-render-kit `a062883`, video-release-qa `ef3613d` | 없음 | 부분 채택 |
| fal-ai-community/skills | `e3419a0ee8942cdd178dcb3aebee9b24e5f34a3f` | MIT (fal.ai) | storytelling `ca6f29c`, cinematography `6fdbf93`, shot-language `28bc9b3` | 없음 | 부분 채택 |
| jtydhr88/screenwriting-skills | `81110874ee98d4415f86efb8310e06b0e778e2d9` | MIT (Terry Jia) | sw-sitcom-comedy `07707e0` | 없음 | 원칙만 부분 채택 |
| jwynia/agent-skills | `e02ec7e226a6e4f8419fd3b88a1d8e472d421b32` | **불명확**: 저장소에 LICENSE 파일과 저작권자 표기가 없다. 개별 SKILL.md 머리말에만 `license: MIT`가 있다. | joke-engineering, document-to-narration | 없음 | **제외**: 원문 미포함, 참조 출처로도 쓰지 않음 |
| Yukkione/skills-humor-comedian-SKILL.md | `c6e91efe6ff7a8ada201fea23200526be347b2fa` | MIT (저작권 표기는 MiniMax) | skills/humor-comedian | 없음 | **제외** |
| sb-dev/video-production-skills | `5e82bb9a188d3cfc83cae0979cc39737011411b9` | Apache-2.0, NOTICE 파일 없음 | video-evaluate `cdad408`, continuity `a0985c7`, generated-motion-limits `ae06d9f`, reference-frames `db7edf6` | 없음 | 부분 채택 |
| kmilo93sd/agent-video-editor | `8e32c0aff64c445ef1e2b87bc04408a34d68c973` | MIT (텍스트), CC0 (음원·그래픽) | editing-videos `8ddcbe0`, review-checklist `1195a20`, audio-and-sfx `27a7ce7` | 없음 | 부분 채택 |

이미 적용된 편집 지침 출처(iamaanahmad/agents-video-editing-skills `981466b`, agenticluke/claude-skill-video-editing-plus `51d6661`)는 `edit-director-guidance-2`와 `edit-contract`에 그대로 두고 중복 추가하지 않는다. 저장소의 Star 수는 판단 근거로 쓰지 않았다(sb-dev 4, g0dam 1, Yukkione 0).

## 3. 채택 · 제외 판단

### 채택한 원칙과 반영 위치

| 원칙 | 출처 | 반영 팩 |
|---|---|---|
| 사실·가정·예측·미확인 구분, 경쟁 결과 명시, 표현이 비슷해도 같은 아이디어가 아님, 검색 범위 밖의 독창성은 주장하지 않음 | K-Dense brainstorming·hypothesis | scientific-ideation |
| 영상이어야 하는 이유, 실천 행동, 읽히는 모순, 기억할 마지막 이미지 등 전제 검증 기준 | g0dam story-lab, sitcom(예측 가능한 곤경 구조) | scientific-ideation |
| 발췌가 주장을 실제로 뒷받침할 때만 근거로 인정, 인과 표현의 조건, 별개 원인을 합치지 않음, 수치·단위 일관성, 이견 병기, 심각도별 지적 | K-Dense critical-thinking·literature-review, documentary fact-check | scientific-research |
| 매 비트의 가시적 변화, 열린 질문 하나, 증거가 해석보다 먼저, 복선과 회수, 대사와 화면 일치 | documentary engaging-scripting, fal storytelling | story-structure |
| 곤경이 웃음을 만든다, 누적 확대, 평범한 설정 뒤의 예상 밖 회수, 회수는 마지막에, topper는 최대 2회, callback 2~3회, 웃기지 않으면 설정을 고침, 웃음·이야기·호감 세 조건 | sw-sitcom-comedy | situational-comedy |
| 귀로 듣기 좋은 문장, 약어·기호 풀어 쓰기, 핵심 단어를 문장 끝에, 휴지 태그의 목적 | documentary voiceover(교차 확인), AI Studio 자체 작성 | narration-direction |
| 마스터 고정, 시작-행동 하나-종료, 변화분만 기술, 컷 종류와 이유 선언, 물체 상태 추적, 동작 중인 시작 이미지, 생성 약점을 피하는 연출, 화면 내 문자 금지 | g0dam asset-bible·shotboard·render-kit, sb-dev reference-frames·motion-limits | character-continuity |
| 프롬프트 기술 순서, 목적에 맞는 화면 크기, 이유 있는 카메라 이동(무표정 코미디는 고정 화면), 렌즈·각도·조명의 일관성 | fal cinematography·shot-language | cinematography |
| 모든 컷의 이유, 코미디 타이밍과 의도된 정적, 효과음은 화면 사건을 확인할 때만·핵심 단어 위 금지·3회 연속 금지, 음악은 선택적으로 사용, 회수 대사가 들리게 | kmilo editing-videos, documentary sound-design | video-sound-editing |
| 승인된 상위 산출물 기준, 결함 분류(기술·창작·연속성·생성), 최소 수정, 샘플 프레임의 증거 한계, 예쁜 프레임이 곧 합격은 아님, 비용 때문에 기준을 낮추지 않음 | sb-dev video-evaluate, g0dam release-qa, kmilo checklist | production-qa |

### 제외 · 제거

- **실행과 외부 연결**: genmedia 명령, 업로드, 모델 라우팅(gpt-image-2·Seedance·Kling 등), `image_gen` 호출, OpenRouter·Parallel API, pip·npx 설치, Python·TypeScript 스크립트, 인용 시 arXiv 조회 지시. 공급자 자동 전환과 유료 호출을 유발할 수 있다.
- **충돌하는 고정 규칙**: 10초 비트, 1분 파트, 15초 훅, 장면 길이 4~15초, 단어 속도, 페이지당 2~4개 농담, 시트콤 페이지 수·막 구조, -14 LUFS·덕킹 dB 수치(서버의 -16 LUFS 유지), Seedance 비율, 자막·화면 텍스트·썸네일·SEO·업로드.
- **다른 캐릭터 고정 스타일**: documentary의 sticky-man 호스트·Roman Urdu·데이트 필 등은 NOVA와 충돌한다. 참조 시트·새 캐릭터 이미지 생성 지침은 NOVA 1.0 승인 원칙과 충돌한다.
- **Yukkione humor-comedian 전체**: 정치 풍자, 블랙 코미디, 모욕 코미디가 중심이고 구체 기법이 없다. 과학 채널 톤과 맞지 않는다.
- **jwynia 두 Skill**: 라이선스 원문과 저작권자가 없다. joke-engineering의 진단 상태, document-to-narration의 구어 변환표와 로컬 TTS·Whisper 파이프라인을 원문 복제나 참조 출처에 포함하지 않는다. 같은 영역은 MIT 출처와 자체 작성으로 대체했다.
- **sw-sitcom-comedy의 서적 요약 부분**: 원문이 상용 서적의 쪽수·인용을 요약하고 있다. 서적 문장, 사례, 대사 공식을 옮기지 않았고 일반적인 기법 원칙만 직접 다시 썼다.
- **연구 프로세스**: 사전등록, 위험편향 도구(GRADE·RoB 2), PRISMA, 실험 설계, 표본 크기는 제작 과정과 무관하다.

## 4. 공통 지침팩 초안

구현 원문: [expert-skills](../../backend/src/main/resources/content-intelligence/expert-skills/). 제품 경로·manifest·NOTICE는 승인 후 만든다. 요청한 9개 후보 이름 중 `scientific-ideation`, `scientific-research`, `situational-comedy`, `narration-direction`, `character-continuity`, `cinematography`, `video-sound-editing`은 그대로 쓰고, 기존 팩과 겹치는 두 개만 이름과 범위를 바꿨다.

- `youtube-storytelling` → **story-structure**: 훅 유형은 이미 고정된 YouTube Agent 지침(SCRIPT)에 있다. 새 팩은 겹치지 않는 구조 원칙만 담는다. 기존 팩은 갱신하지 않는다.
- `production-quality-assurance` → **production-qa**.
- 편집은 기존 `edit-contract` 원칙에 없는 항목만 `video-sound-editing`에 추가했다.

| 팩 | UTF-8 바이트 | SHA-256 앞 16자 |
|---|---:|---|
| scientific-ideation | 2,112 | `af80a94e21c39f84` |
| scientific-research | 1,826 | `0ebd8f593f78a055` |
| story-structure | 1,408 | `a4802680b85d4dd7` |
| situational-comedy | 1,973 | `2e40d3cfb3f3061f` |
| narration-direction | 1,236 | `16b50df03b25684c` |
| character-continuity | 1,862 | `96dcb4c2c38194a1` |
| cinematography | 1,243 | `f8c870cc928dc789` |
| video-sound-editing | 1,423 | `81032dfc5e8d5b2c` |
| production-qa | 1,643 | `f7c5e380a570cdd1` |

## 5. 단계별 매핑

| 단계 | 작성 역할 | 검수 역할 |
|---|---|---|
| DISCOVER | scientific-ideation (코미디·이야기 전제 기준 포함) | scientific-ideation, production-qa |
| RESEARCH | scientific-research | scientific-research, production-qa |
| SCRIPT | (기존 YouTube Agent) + story-structure, situational-comedy, narration-direction | scientific-research, story-structure, situational-comedy, production-qa |
| SCENES | character-continuity, cinematography, situational-comedy(시각 타이밍 포함) | 같은 3개 + production-qa |
| EDIT | (기존 edit-contract) + video-sound-editing(편집 타이밍 포함) | video-sound-editing, production-qa |
| IMAGE · VIDEO Vision | — | character-continuity, production-qa |
| FINAL Vision | — | production-qa(프레임으로는 음향을 판단할 수 없음을 명시) |

FINAL QC의 음향 판정은 서버 측정이 맡는다. Vision이 음원을 들었다고 주장하지 않게 했다.

## 6. 조립 구조와 프롬프트 길이

조립 순서는 다음과 같다.

1. 시스템 계약 `common`
2. 전문가 역할(`*-author`/`*-review`, v1 원문 유지)
3. **단계 Skill 팩**
4. 기존 단계 지침(YouTube·verdict·review-compat)
5. 서버가 동결한 채널 전략·캐릭터·승인 입력·출력 계약(요청 JSON)
6. AI별 CLI 실행 어댑터

공통 창작 지침은 3번까지다. Claude·Codex의 차이는 6번(실행 인자, 출력 파싱)에만 둔다.

| 단계 | 작성 v1 → 제안 | 검수 v1 → 제안 |
|---|---:|---:|
| DISCOVER | 7,867 → 9,979 B | 8,051 → 11,806 B |
| RESEARCH | 8,375 → 10,201 B | 8,721 → 12,190 B |
| SCRIPT | 10,257 → 14,874 B | 8,357 → 15,207 B |
| SCENES | 13,338 → 18,416 B | 13,465 → 20,186 B |
| EDIT | 4,971 → 6,394 B | 4,997 → 8,063 B |
| IMAGE · VIDEO Vision | — | 1,815 · 1,708 → 5,320 · 5,213 B |
| FINAL Vision | — | 1,274 → 2,917 B |

v1 값은 [PR #19 보고서](V2-05C_EXPERT_PROMPTS_IMPLEMENTATION.md)의 동일 예시 요청 크기다. 제안 값은 거기에 매핑된 팩 바이트를 더한 추정이며, 실제 조립기 측정은 구현 후 다시 한다. v1 도입 전(최대 26,953 B)보다는 여전히 작다. 구독 토큰 차감량으로 환산하지 않는다.

**동결 방식(구현 시)**: 새 버전 `ifnova-expert-prompts-2`로 v1 원문 21개와 팩 9개, NOTICE를 manifest SHA로 고정한다. 신규 요청만 v2를 선택한다. 기존 v1·구형 요청은 본문·SHA를 그대로 재생한다. 요청에 동결된 버전은 실행 AI가 바뀌어도 유지한다.

현재 `ExpertPrompts.VERSION` 단일 상수가 약 10곳(`SubscriptionCli`, `WorkerInstructions`, `GuidancePacks`, `EditDirector`, `LocalWorkerMain`)의 문자열 비교에 쓰이고 있다. 따라서 v1·v2를 동시에 지원하도록 버전 레지스트리로 바꾸는 리팩터링이 필요하다. DB 마이그레이션, 상태 전이, 승인 체계는 바뀌지 않는다.

## 7. Claude/Codex 자동 전환

### 7.1 현재 제품의 고정점(변경 필요)

| 위치 | 현재 계약 | 전환에 필요한 변경 |
|---|---|---|
| `LocalWorkerHub.roles()`, run 상태 키 | 역할 `CLAUDE`(작성)·`CODEX`(검수). CODEX는 CLAUDE `EXITED_OK` 후에만 시작. Vision은 CODEX만 | 역할 슬롯(AUTHOR/REVIEWER)과 실행 AI를 분리. 시도마다 선택한 AI를 기록 → **신규 migration**(run 행 `engine` 열, 기존 행은 역할 이름으로 채움) |
| `SubscriptionCli.run` | `CLAUDE` → claude 실행 파일, `CODEX` → codex 실행 파일로 고정 | 슬롯과 엔진의 조합에 따라 어댑터 선택. 작성·검수 모두 새 프로세스·임시 세션 유지(`--no-session-persistence`, `--ephemeral`) |
| `RealCliGate` | 두 구독 확인(`SUBSCRIPTION_CLAUDE`, `SUBSCRIPTION_CODEX`)이 **모두** 유효해야 실행 | 엔진별 조건으로 분리. 사용하는 엔진의 확인만 요구 → **실행 게이트 계약 변경** |
| `RealWorkerApprovals` | 승인 claim `roles: [CLAUDE, CODEX]`, `visionScope: L2-CODEX` | 승인할 때 허용 엔진·모드(AUTO/HYBRID/CLAUDE_ONLY/CODEX_ONLY)를 명시 → **실행 승인 체계 변경**(L1/L2 재승인 필요) |
| `script-verdict-contract` | `reviewer`는 반드시 `codex`여야 채택 | `reviewer` 값과 `reviewMode: CROSS_ENGINE \| SAME_ENGINE`을 기록. 같은 엔진 검수도 채택할지 → **검수 계약 변경** |
| Vision | Codex `--image`만 검증됨(2026-12-07 시험) | Claude CLI의 이미지 첨부는 현재 `--tools ""` 실행 방식에서 미검증. 검증 전에는 Codex 소진 시 Vision 단계 **안전 중지** |

### 7.2 한도 소진 신호(공식 문서 확인 결과)

- **Claude Code**(code.claude.com, 2026-12-08 확인)
  - 문서화된 것: 오류 문구 "You've hit your session limit · resets …" / "weekly limit"(errors.md), 재시도 이벤트의 `system/api_retry` 오류 분류 `rate_limit`·`authentication_failed`·`billing_error` 등(headless.md), Agent SDK의 `/usage` → `usage_report.rate_limits`(agent-sdk/typescript.md).
  - 문서화되지 않은 것: `claude -p --output-format json` 최종 결과에서 한도 소진에 해당하는 `subtype`, `terminal_reason`, 종료 코드. 메시지 문구 매칭은 계약이 아니다.
- **Codex**(learn.chatgpt.com, openai/codex 문서)
  - `codex exec --json`의 `turn.failed`·`error` 이벤트는 필드가 문서화돼 있지 않다. 한도 소진 코드도 없다.
  - 잔여량은 app-server `account/rateLimits/read`에만 있고, `/status`·`/usage`는 대화형 전용이다.
- 따라서 현재 실행 방식에서 "한도 소진"을 자동으로 확정할 공식 신호가 없다. 네트워크·인증·출력 오류·검수 불합격을 소진으로 오인하지 않으려면 다음 방식을 제안한다.
  1. **1차(필수)**: 운영자가 엔진별 "사용 불가 + 초기화 시각"을 관리자 CLI/API로 선언하고 감사 기록을 남긴다. AUTO는 이 선언만 근거로 다음 **시도 경계**에서 엔진을 바꾼다.
  2. **2차(장기)**: CLI 실패 출력이 문서화된 한도 문구나 `rate_limit` 분류와 일치하면 `LIMIT_SUSPECTED`로 시도를 실패 처리한다. 재호출하지 않고 운영자 확인을 요청한다. 자동 확정은 실측 증거를 등록한 뒤 별도 승인으로 결정한다.
  3. Claude 잔여량의 사전 조회는 Agent SDK `/usage`가 공식이지만 현재 제품은 CLI를 쓴다. 이 조회를 도입하면 새 의존이 생기므로 장기 과제로 둔다.

### 7.3 모드와 전환 규칙(제안)

| 모드 | 정상 | Claude 불가 | Codex 불가 | 둘 다 불가 |
|---|---|---|---|---|
| AUTO(기본) | Claude 작성 + Codex 검수 | Codex 작성 + Codex 검수 | Claude 작성 + Claude 검수, Vision은 Claude 검증 전까지 중지 | 안전 중지 |
| HYBRID | 고정: Claude 작성 + Codex 검수, 불가 시 중지 | 중지 | 중지 | 중지 |
| CLAUDE_ONLY / CODEX_ONLY | 해당 엔진만 사용 | — | — | 중지 |

- 전환은 Worker 시도 경계에서만 한다. 진행 중이거나 `UNCONFIRMED`인 시도는 기존 격리·복구 계약을 먼저 끝낸다. 결과가 불명확하면 재발송하지 않는다.
- 기존 승인 결과, revision, 파일 SHA, 요청 ID, 비용 예약·정산, 동결 프롬프트·Skill 버전은 바뀌지 않는다. 유료 미디어 단계(Nano Banana 2 Edit, Wan 2.6 Flash, Gemini TTS)는 서버 공급자 경로이며 AI 전환과 무관하다. 기존 산출물을 재사용하고 사용량 제한을 이유로 유료 요청을 다시 보내지 않는다.
- 같은 AI가 작성과 검수를 모두 맡을 때는 새 CLI 프로세스를 쓴다. 작성 대화는 넘기지 않고 초안·근거·승인 입력·검수 지침·출력 계약만 전달한다. 결과에 `reviewMode`를 기록하며, 기존 불합격 판정을 무효화하거나 우회하지 않는다.
- DISCOVER·RESEARCH·SCENES(검수 JSON 채택)와 SCRIPT·EDIT(판정·재검수) 계약 차이는 그대로 유지한다.
- 크레딧 구매, 자동 충전, API 키 경로는 기존 `NO_API_KEYS`·구독 확인 조건으로 계속 차단한다.

## 8. 구현 범위 추정

| 묶음 | 내용 | 계약 영향 | 규모 |
|---|---|---|---|
| A. Skill 팩 v2 | 팩 9개, manifest·NOTICE(MIT 6곳·Apache-2.0 1곳 원문과 변경 고지), `ExpertPrompts` 버전 레지스트리, 단계별 조립, v1 재생 호환 시험, 13개 오프라인 요청 재생성 | 프롬프트 버전 추가만. DB·승인·상태 변경 없음 | 약 1일 + Codex 리뷰 |
| B. 자동 전환 | 슬롯/엔진 분리, 신규 migration(run `engine`), 엔진별 게이트, 승인 claim의 모드·엔진, 운영자 가용성 선언 API·감사, verdict `reviewMode`, 모의 CLI 시나리오 12종 | **실행 게이트·승인·검수 계약과 migration 변경** | 약 3~5일 + Codex 독립 리뷰 + L1/L2 재승인 |
| C. 장기 | Claude Vision 첨부 검증, 한도 신호 실측 등록, SDK 사용량 조회 | 별도 승인 | 미정 |

모의 CLI 시나리오(B 구현 시 시험 목록): 정상 혼합, Claude 소진, Codex 소진, 양쪽 소진, 작성 단계 전환, 검수 단계 전환, Vision 전환(Claude 미검증 시 중지), 중단 후 재개, 기존 유료 미디어 재사용, Skill 버전·SHA 보존, 두 AI에 동일 지침 바이트 전달, 허용되지 않은 유료 실행 차단.

## 9. 기존 요청 영향과 최초 실제 제작

- 기존 요청: 영향 없음. v1 동결 본문과 SHA를 그대로 재생하고, 운영 제작 요청은 0건이다.
- 최초 실제 제작: 현행 v1로 진행할 수 있으며 A·B는 선행 조건이 아니다. 남은 선행 조건은 STATE.md의 기존 항목(구독 자동 실행 근거, L1/L2, 공급자 청구 증거, REAL·지출 승인)이다.
- **주의**: 현행 구조에서 Codex는 DISCOVER~EDIT 검수 5회(재검수 포함)와 이미지·영상·FINAL Vision을 모두 맡는다. Codex 주간 사용량 "5%"가 남은 비율이라면 첫 제작 도중 소진될 수 있다. 이 경우 현행 제품은 안전 중지된다. 초기화(약 2일 6시간 후) 뒤 착수하는 것이 안전하다.

## 10. 검증

- 수행: 10개 저장소 원문 정독(핵심 SKILL.md·참조), 커밋·blob·라이선스 확인, 위험 지시 검색(API 키·설치·업로드·외부 호출), 초안 UTF-8 크기·SHA 측정, 제품 코드의 역할·게이트·승인 고정점 대조, Claude·Codex 공식 문서 확인.
- 미수행: 제품 코드는 변경하지 않았으므로 Gradle 시험과 CI를 실행하지 않았다. 실제 Worker, 모델, 유료 API는 호출하지 않았다. §6의 크기는 조립기 실측이 아닌 합산 추정이다.

## 11. 승인 요청

1. 지침팩 9개 초안의 내용과 단계 매핑을 승인하면 묶음 A를 `ifnova-expert-prompts-2`로 구현한다.
2. 자동 전환(묶음 B)의 계약 변경을 결정해 주세요. 결정할 사항:
   - 엔진별 실행 게이트
   - 승인 claim의 모드·엔진
   - 같은 엔진 검수 결과의 채택 여부
   - 운영자 선언 기반 전환
   - 신규 migration
3. 최초 실제 제작을 v1 그대로 진행할지, A 구현 뒤에 진행할지 정해 주세요.
