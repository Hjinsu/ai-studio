# IFNOVA YouTube 대본 Skill 도입 검토 (jakeschincariol/youtube-agent-skill)

2026-12-01 KST · 작성 Claude Code · 상태: **조사·설계 검토만 수행(PROPOSED)**

## 0. 조사 기준과 수행 범위

### 조사 대상

| 항목 | 값 |
|---|---|
| 외부 저장소 | `https://github.com/jakeschincariol/youtube-agent-skill` |
| 커밋 | `a2feb2104981a375ffd4f87ee04f4f5344ac43c6` (2026-09-16, 저장소 전체 이력 1커밋, 태그·서명 없음) |
| 파일 | 24개, 68,271바이트. 전부 ASCII이며 전부 읽었다. |

핵심 파일 SHA-256:

| 파일 | SHA-256 |
|---|---|
| `skills/yt-script/SKILL.md` | `be590f3e0645708309f8a87782da47cf79d1ff21d02b31275b35ad095eab660f` |
| `skills/yt-script/hooks.json` | `aaca94a00ab265be1ae922bd5ff4c1fce181336f61a70c3c4c24bdf1ff1df204` |
| `skills/yt-script/hookscore.py` | `70e53442f72bf52a1ee5da3dc8d6af8e4618766bbaac40e72e9d0035e9502d93` |

### AI Studio 비교 기준

- 승인 제품 `254977c`의 다음 파일:
  - IFNOVA 전략 `ifnova-strategy-1`: `master-prompt.md`, `script-strategy.md`, `anti-patterns.md`, `review-strategy.md`, `direction-strategy.md`, `narration-style.md`
  - Worker 지시문: `script.md`, `review.md`
  - 출력 계약·검수 코드: `WorkerOutputContract`, `ScriptReview`, `Statements`, `SpeechTiming`
- 요청 #1의 운영 교환 파일(읽기만 했다):
  - `requestScript/5-2-6.json`
  - 채택 SCRIPT `resultScript/5-2-6.json`
  - 채택 SCENES `resultScript/6-1-7.json`

### 하지 않은 것

- 외부 Skill 설치와 외부 Python 도구 실행. 아래 점수는 모두 소스를 보고 수동으로 계산했다.
- 제품 코드 변경, 운영 DB 변경, 기존 요청 변경, 유료 호출.

## 1. 외부 Skill의 실제 기능

구성: 11개 SKILL.md, 6개 Python 도구(표준 라이브러리만 사용), voice.md 템플릿. Claude Code 플러그인 마켓플레이스 매니페스트를 포함한다.

### 1.1 yt-script (SKILL.md)

- **사전 작업**
  - `~/.claude/youtube/voice.md`를 읽는다.
  - 파일이 없으면 사용자에게 **자기 영상 3개**를 요청해 voice.md를 **직접 작성**한다.
  - 숫자·결과·출처를 지어내지 않는다.
- **구조(장편 기준)**
  1. Hook: 처음 15초가 세 가지 일을 한다(클릭 확인, 닫을 수 없는 질문, 보상의 존재 증명). 훅 5개를 21개 공식으로 쓰고 `hookscore.py`로 점수를 매겨 상위 2개를 제시한다. 1개만 주지 않는다.
  2. The turn: 0:15~0:45에 무엇을 할지 한 문장으로 말하고 바로 시작한다. 채널 인트로와 구독 요청은 금지한다.
  3. Body: 한 beat에 한 아이디어. 모든 beat에 `[ON SCREEN: …]`을 단다.
  4. Payoff: 훅이 약속한 것을 명시적으로 전달한다.
  5. Close: 요청은 하나만.
- **산출물**
  - 상위 훅 2개와 점수 패널
  - beat별 대본
  - 150wpm 기준 길이
  - 우승 공식과 그 공식을 고른 이유 한 줄
  - 마지막 줄 "ship it, or change it?"

### 1.2 hooks.json (21개 공식)

- 공통 규칙 5개:
  - 첫 문장에서 제목을 확인한다.
  - 한 훅에 약속은 하나만 담는다.
  - 큰 말보다 구체적인 말을 쓴다.
  - 약속한 결과물을 20초 안에 보여 준다.
  - 자기소개로 시작하지 않는다.
- 각 공식은 `shape`, `example`, `fails_when`(실패 조건)과 분류용 정규식 `match`를 가진다.

| # | 공식 | IFNOVA 적합성 | 판단 근거 |
|---|---|---|---|
| 1 | The Statistic | 조건부 | 숫자는 RESEARCH 주장에 있어야 한다(서버 `NUMBER_MISMATCH` 차단) |
| 2 | Someone Else's Result | 부적합 | 크리에이터 성과 서사. 과학 콘텐츠와 무관 |
| 3 | The Mistake | 조건부 | "흔한 오해" 형태로만. 시청자를 탓하는 톤 금지 |
| 4 | Contrarian Flip | **적합** | 마스터의 "상식과의 모순"과 같다. "everyone says"처럼 검증 불가한 일반화 대신 오해 자체를 제시 |
| 5 | The Reveal | **적합** | 숨은 메커니즘의 시각적 공개(마스터 원칙 4, 8) |
| 6 | The Superlative | 조건부 | `the only/fastest`는 `Statements.ABSOLUTE`. 근거 주장이 없는 문장이면 서버가 차단 |
| 7 | The Clock | 조건부 | 40~60초 영상에서 시간 약속은 효과가 작다 |
| 8 | I Tried It | 부적합 | 1인칭 실험 주장. "AI 시뮬레이션을 실제 실험으로 제시 금지"와 충돌 |
| 9 | The Question | **적합** | 마스터 훅 기법과 서버 `HOOK_WEAK` 기준에 이미 있다 |
| 10 | Before and After | **적합** | 시각 대비. 캐릭터 연출과 잘 맞는다 |
| 11 | The Teardown | 부적합 | 타 영상 분해. 원본성 규칙과 거리가 멀다 |
| 12 | The Stack | 부적합 | 도구 조합 홍보형 |
| 13 | The Warning | 조건부 | 안전 관련 소재에 한한다. 위험 실험 유도 금지 |
| 14 | The List | 조건부 | "사실 나열 금지"(anti-patterns)와 긴장 관계 |
| 15 | The Receipt | 부적합 | 실제 화면 증거 전제. 생성 이미지로는 성립하지 않는다 |
| 16 | The Insider | 부적합 | 내부 정보 주장 |
| 17 | The Impossible Claim | **적합** | 마스터의 "불가능해 보이는 상황"과 같다. 증명이 즉시 시작되어야 한다 |
| 18 | The Comparison | **적합** | 크기·속도·시간 대비(마스터 원칙 5) |
| 19 | The Origin | 부적합 | 채널 자신에 대한 폭로 |
| 20 | The Deadline | 부적합 | 날짜 기반. 상록 과학 콘텐츠와 무관 |
| 21 | The Direct Address | 조건부 | 시청자 범위를 좁히는 형태. 전 세계 일반 시청자 전략과 상충 소지 |

집계: 적합 6, 조건부 7, 부적합 8. 공식 대부분이 **크리에이터 경제·장편 토크** 용도이고, 과학 상황 코미디에 바로 맞는 것은 6개다.

### 1.3 hookscore.py (점수 계산의 실제 동작)

문자열 하나를 소문자 단어 정규식으로 처리하는 **어휘 기반 휴리스틱**이다. 의미 분석은 하지 않는다.

| 속성 | 계산(0~100으로 자름) |
|---|---|
| SPECIFICITY | 34 + 숫자·단위 22×n − VAGUE 어휘 16×n − FILLER 어휘 5×n + 문장 첫 단어가 아닌 대문자 단어 6×n(최대 18) |
| ADDRESS | 26 + "you/your" 20×n + 첫 6단어에 you가 있으면 30 |
| STAKES | 22 + 손실어(lose, fail, die, never, stop, before 등) 26×n + 숫자가 있으면 14 |
| CURIOSITY | 24 + 의문어(why, how, but, nobody 등) 17×n + 물음표로 끝나면 18 − 자기해소어(because, so that, which means)가 있으면 18 |
| BREVITY | 9~24단어 100, 짧으면 −11/단어(최저 30), 길면 −7/단어(최저 10) |

- **종합 판정**: `0.6 × 평균 + 0.4 × 최저값`. 72 이상 STRONG, 55 이상 WORKABLE, 그 밖은 WEAK.
- **공식 분류**: 21개 공식의 `match` 정규식이 가장 많이 맞는 공식을 고른다. 동점이면 목록 앞쪽이 이긴다.
- **작성자 자체 고지**: 실제 숏폼 훅 74개로 보정했다. 일부러 나쁘게 쓴 훅은 잘 걸러 내지만, 같은 크리에이터의 히트작과 실패작은 **거의 구분하지 못한다**. 보정 데이터는 저장소에 없어 검증할 수 없다.
- **관찰된 결함**
  - `actually`가 FILLER(감점)와 CURIOSITY(가점)에 동시에 있다.
  - `not because`처럼 부정문에 쓰인 because도 "자기해소"로 감점한다.
  - "us/we"는 ADDRESS로 인정하지 않는다.
  - 영어 전용이고 곧은 아포스트로피만 인식한다. `you’re`처럼 굽은 따옴표가 들어가면 일치하지 않는다.
  - `open()`에 인코딩을 지정하지 않는다. 한국어 Windows(Python 3.14 이하)에서는 UTF-8 입력 파일을 cp949로 읽는다.

### 1.4 나머지 Skill

| Skill | 실제 기능 | IFNOVA 관련성 |
|---|---|---|
| yt-viral (`swipe.py`) | 사용자가 모은 영상 JSON을 채널 자기 중앙값 대비 배수로 정렬하고, 제목을 21개 공식으로 분류한다. 수집 방법으로 `yt-dlp` 사용을 권한다. | DISCOVER와 겹친다. "미확인 트렌드 생성 금지" 정책 때문에 수집은 별도 설계가 필요하다. 배수 개념은 V2-07 참고용이다. |
| yt-package (`title.py`) | 제목과 썸네일 문구를 한 쌍으로 검사한다: 60자/40자 잘림, 대문자 남용, 막연한 형용사, 숫자 유무, 썸네일과 제목의 단어 중복, 썸네일 3단어 이하. | V2-06 게시 단계에 유용하다. 현재 SCRIPT 범위 밖이다. |
| yt-retention (`retention.py`) | YouTube Studio 시청 지속 CSV에서 첫 30초 이탈률, 급락 지점 상위 5개, 중간 구간의 평균 감소율을 계산한다. 자막 파일을 주면 급락 지점의 대사를 보여 준다. | 게시 후 피드백 루프(V2-06·07). 아직 데이터가 없다. "급락은 신호 없는 주제 전환" 진단은 지금도 대본 원칙으로 쓸 수 있다. |
| yt-shorts | 장편에서 20~55초 구간을 골라 쇼츠로 자른다. 첫 줄을 새로 쓰고, 첫 2초 화면 문구를 넣고, 마지막 줄이 첫 줄로 이어지는 루프 지점을 만든다. | 자르기 기능은 무관하다(IFNOVA는 쇼츠 전용 제작). **루프 지점**은 활용할 수 있다. 화면 문구는 자막 OFF 정책과 충돌할 수 있어 결정이 필요하다. |
| yt-edit, yt-chapters | 녹화본의 무음·필러·재시작 편집 목록, 챕터 생성 | 무관하다(TTS 제작, 40~60초) |
| yt-seo, yt-plan, yt-comment, yt-audit | 설명란·태그, 주간 계획, 댓글 답변, 채널 진단 | V2-06·07 이후 참고용 |

### 1.5 라이선스, 의존성, 보안

**정적 검토 결과**

| 항목 | 결과 |
|---|---|
| 라이선스 | MIT(2026 Jake Schincariol). 실질적 부분을 복제하면 저작권·허가 고지를 포함해야 한다. |
| 외부 의존성 | 없음. Python 3 표준 라이브러리(json, re, csv, statistics, os, sys)만 쓴다. |
| 네트워크 | 도구 코드 6개 모두 없다(socket, urllib, http, subprocess 없음). yt-viral 지시문은 `yt-dlp` 실행을 권한다. |
| 파일 접근(도구) | 인자로 받은 경로와 같은 폴더의 `hooks.json`을 읽기만 한다. 파일을 쓰지 않는다. |
| 파일 접근(지시문) | 모든 작성형 Skill이 `~/.claude/youtube/voice.md`를 읽는다. 파일이 없으면 **새로 쓰라고** 지시한다. |
| 명령 실행 | `python3 …` 실행을 지시하지만 `allowed-tools` 제한이 없다. |
| 코드 경로 주입 | `retention.py`와 `chapters.py`가 `sys.path.insert`로 옆 폴더의 `deadair.py`를 import한다. 설치 폴더에 쓰기 권한이 있는 계정이 있으면 코드를 바꿔치기할 수 있다. |
| 숨은 지시 | 발견되지 않았다(모든 텍스트를 읽음). |

**운영상 위험**

1. **자동 발동**
   - yt-script의 description은 "what should I say", "hook", "opening line" 같은 넓은 표현으로 발동한다.
   - Worker 계정에 전역 설치하면, SCRIPT 단계의 Claude 실행에서 이 Skill이 **동결되지 않은 지시**로 끼어들 수 있다.
   - 그러면 voice.md를 읽거나 쓰고, 영상 3개를 요청하고, "ship it?"으로 끝나는 마크다운을 출력할 수 있다.
   - 결과: JSON 단일 payload 계약 위반과 프롬프트 재현성 훼손.
2. **공급망**
   - 커밋 1개, 태그·서명이 없다.
   - 플러그인 마켓플레이스로 설치하면 원격 변경이 그대로 반영될 수 있다.
   - README는 "URL을 붙여 넣고 Claude에게 설치하라"는 에이전트 주도 설치를 권한다.
3. **Windows 호환**
   - Windows에는 보통 `python3` 명령이 없다.
   - `open()`에 인코딩이 지정되지 않았다.
   - 현재 Worker 계정에 Python이 설치되어 있는지 확인되지 않았다.

## 2. 기존 AI Studio와 비교

| 구분 | 항목 | 비고 |
|---|---|---|
| **중복** | 인사·채널 인트로·구독 요청 금지 | master HOOK DESIGN, anti-patterns, 서버 `BRANDING` |
| | 숫자·출처를 지어내지 않음 | IFNOVA가 더 강하다: claimIds 연결 필수, 서버 `NUMBER_MISMATCH`·`UNSUPPORTED_ASSERTION` 차단 |
| | beat별 화면 지시 | SCENES 단계가 더 상세하다(characterAction, direction 태그, dynamicPlan) |
| | 훅이 던진 질문에 답하기 | master "Resolve the curiosity", anti-patterns "Clickbait that never answers", review-strategy |
| | 150wpm 기준 길이 | IFNOVA가 더 강하다: `speech-estimate-1` 서버 추정, 10% 오차, 35~65초 차단 |
| | 목소리 정의 | master NARRATION, narration-style(TTS), creativeProfile(요청에 동결) |
| **부족했던 것** | 훅 **복수 후보 비교 후 선택** | IFNOVA SCRIPT는 훅을 하나만 쓴다. 비교 단계가 없다. |
| | 훅 기법별 **실패 조건**(`fails_when`) | master는 기법 8개를 나열만 한다. |
| | **훅 약속과 결말의 대응 추적** | 서버는 마지막 segment의 길이(6단어 미만)만 본다. 약속한 질문에 답했는지는 검사하지 않는다. |
| | 이탈 지점 진단 어휘 | "신호 없는 주제 전환 = 급락", "한 beat에 한 아이디어", "중간 감소 = 속도 문제"가 명시되어 있지 않다. |
| | 루프 지점 | 쇼츠 반복 재생을 위한 마지막 줄 → 첫 줄 연결이 없다. |
| | 게시 후 지속률 피드백, 제목·썸네일 검사 | V2-06 게시 이전이라 수단이 없다. |
| **활용 가능** | 적합·조건부 공식 13개의 shape와 실패 조건 | IFNOVA 용어로 다시 쓴다 |
| | "5개 쓰고 2개 비교" 절차 | Claude 초안 단계 |
| | 약속-결말 점검 | Codex 검수 항목 |
| | 루프 지점 | |
| | hookscore 속성 중 CURIOSITY의 "자기해소" 개념과 SPECIFICITY | 진단 참고용 |
| | title.py, retention.py | V2-06·07 |
| **충돌** | voice.md 읽기·쓰기, 영상 3개 요청(대화형) | 비대화형 Worker, 동결 creativeProfile |
| | 마크다운 산출물과 "ship it?" 마지막 줄 | `worker-output-contract-2`: JSON 객체 하나, 계약 밖 필드 금지 |
| | hookscore의 ADDRESS·STAKES 가중 | 2인칭·손실·공포 어휘에 보상한다. 최저값 40% 가중이라 이 두 속성이 판정을 지배한다. IFNOVA는 3인칭 캐릭터 상황 코미디, 건조한 톤, "오해를 부르는 훅 금지"다. |
| | Superlative·Impossible 공식의 `the only/never/every` | 서버 `Statements.ABSOLUTE`에 걸린다. 근거 주장이 없는 문장이면 `UNSUPPORTED_ASSERTION` 차단 |
| | I Tried It, Receipt, Insider 등 | 실험·증거·내부 접근을 주장한다. 과학 무결성 규칙과 충돌 |
| | yt-viral 수집(yt-dlp) | DISCOVER 근거 규칙, 미확인 트렌드 금지 |
| | 전역 설치와 원격 갱신 | 요청별 동결 프롬프트와 SHA-256 재현성 |
| **40~60초 쇼츠에 부적합** | "처음 15초가 훅" | 15초는 영상의 25~37%다. IFNOVA와 서버는 1~3초(`HOOK_MS=3000`, 약 7단어 이내) |
| | BREVITY 9~24단어 만점 | 서버 3초 훅 기준이면 9단어부터 `HOOK_TOO_LONG` 권고(9 × 380ms ≈ 3.4초) |
| | "the turn 0:15~0:45" | 영상 길이 대부분이다 |
| | 마지막 "요청 하나"(구독 등) | IFNOVA는 행동 유도를 쓰지 않는다 |
| | yt-edit, yt-chapters, yt-plan의 장편 기준 | |

## 3. 적용 방안 비교

| 기준 | A. 외부 Skill 설치 | B. 검토한 지시문을 IFNOVA 프롬프트에 통합 | C. 훅 평가와 전략을 Worker 파이프라인에 통합 |
|---|---|---|---|
| 동결·재현성 | ✗ 요청 동결본 밖에서 지시가 끼어든다. 원격 갱신 가능 | ✓ 새 전략 팩 버전(`ifnova-strategy-2`)의 SHA-256이 요청에 동결된다 | △ 서버 검수 규칙의 버전 관리가 필요하다 |
| 출력 계약 | ✗ 마크다운, 대화형 질문 | ✓ 변경 없음. 선택한 공식과 이유는 기존 `editorialIntent` 문자열에 쓸 수 있다 | △ 후보·점수를 저장하려면 `worker-output-contract-3`이 필요하다(계약 변경) |
| Worker 계정·ACL | ✗ 스킬 폴더, voice.md 쓰기, Python 설치 필요. 별도 Windows 계정 설계와 상충 | ✓ 추가 권한 없음 | △ Java로 이식하면 Worker 변경은 없다. Python으로 실행하면 Worker에 실행 환경이 필요하다 |
| 구독 CLI 실행 | ✗ 자동 발동이 비대화형 실행을 깨뜨릴 수 있다 | ✓ 요청 파일 + 동결 지시문 구조 그대로 | ✓ 서버에서 실행 |
| V2-07 자동화 | ✗ 무인 반복에서 재현과 감사가 불가능하다 | ✓ 요청별 프롬프트 해시로 감사 가능 | ○ 지속률 데이터가 생기면 보정 근거가 된다 |
| 예측력 | 작성자 스스로 "히트와 실패 구분 거의 못 함"이라고 밝혔다 | 해당 없음(지침) | 같은 한계. 차단 규칙으로 쓰면 품질보다 어휘 맞추기를 유도한다 |
| 변경 규모 | 작음, 그러나 위험이 크다 | 리소스 문서 3~4개, 팩 버전, 테스트 | 서버 코드, 검수 결과, 테스트, (선택) 계약·UI |

**버전 고정과 재현성 방안(B, C 공통)**

- 외부 저장소는 **런타임 의존성이 아니라 참고 출처**로만 쓴다.
- 출처 커밋 `a2feb21…`과 위 파일 SHA-256을 설계 문서에 기록한다.
- IFNOVA 문구는 직접 다시 쓴다. 원문을 상당량 복제하면 MIT 고지를 리소스에 포함한다.
- 새 문구는 `ContentStrategies` 팩 파일에 넣는다. 그러면 팩 SHA-256이 요청 프로필에 동결되고, `forSession`은 동결 바이트만 발행하므로 진행 중 요청은 영향을 받지 않는다.
- **확인 필요**: `PACKS`가 IFNOVA 버전 하나만 들고 있다. 팩을 v2로 바꾸면 v1 동결 요청(#1 포함)이 다시 조합되는 경로가 정말 없는지 확인해야 한다.
  - 해당 경로: `forProfile`의 `WORKER_STRATEGY_CHANGED`, narrationStyle 경로
  - 회귀 테스트로 고정할 것: 동결 TTS 스타일이 계속 쓰이는지, 채널 설정을 검증할 때 팩 해시를 비교하는지

**추천: B를 주 방식으로 하고, C는 V2-06 이후 축소된 형태로만 진행한다. A는 채택하지 않는다.**

C의 범위:
- 차단 규칙이 아닌 `recommend` 수준
- hookscore 점수가 아니라 구조 점검
  - 훅에 쓰인 단어 수와 3초 기준의 정합성
  - 훅 질문과 결말 segment 사이의 연결
- 실제 지속률 데이터로 보정한 뒤 진행

## 4. 기존 대본 비교: 달의 동주기 자전(요청 #1, 수정하지 않음)

### 4.1 현재 채택 SCRIPT (`resultScript/5-2-6.json`, 59,000ms 선언)

| seg | 낭독 | 연결 주장 |
|---|---|---|
| s1(훅) | Why the same Moon face? | c1, c5 |
| s2 | Imagine our stargazer draws a crater on a ball and carries it around a toy Earth, keeping the crater pointed inward. | c8(SCENARIO) |
| s3 | What would toy Earth see? Same face, if the crater stays pointed inward. … One full turn, if you're watching from the room. | c8 |
| s4 | Imagine another lap with the crater fixed on the window. … Toy Earth would get a look at the back. | c8 |
| s5 | Slide the ball between the lamp and toy Earth. That's new moon. The far side gets sunlight while our side is having its night. | c10, c4 |
| s6 | A little apparent wobble called libration lets us glimpse around the edges. | c5 |
| s7 | One turn per orbit keeps the same face pointed our way. … Very committed to eye contact. | c1 |

### 4.2 진단(외부 Skill 관점과 IFNOVA 기준을 함께 적용)

1. **훅이 문법적으로 잘린 영어다.**
   - "Why the same Moon face?"에는 동사가 없다.
   - master가 금지한 "번역투"이고, "같은 면"이라는 사전 지식을 요구한다.
   - Codex 검수 메모의 원안은 "Why does the Moon keep showing us nearly the same face?"(11단어)였다.
   - 서버 `HOOK_MS=3000`(약 7단어) 권고를 피하려고 압축된 것으로 보인다.
   - hookscore 수동 계산: 33(WEAK). 최저 속성은 STAKES 22, ADDRESS 26. 공식 분류는 The Question.
   - 이 점수가 낮은 주된 이유는 IFNOVA가 의도적으로 피하는 2인칭·손실 어휘가 없기 때문이다. **점수 자체는 개선 지표로 부적절하다.**
2. **훅 약속과 결말이 어긋난다(Skill의 핵심 규칙 "payoff = hook의 약속").**
   - 훅은 "Why(왜)"를 묻는다.
   - 결말 s7은 "한 바퀴 돌 때 한 번 자전한다"는 **무엇(현상)**으로 답한다.
   - 이유에 해당하는 조석 고정 메커니즘(c2)은 RESEARCH에서 대본용 주장에서 제외되었다.
   - c1에 "tidal locking"이 있지만 낭독에 나오지 않는다.
   - 따라서 훅을 "도는가?"(현상)로 바꾸거나, 결말에서 c1의 "tidal locking"을 명명해 약속 범위를 맞춰야 했다.
3. **가정 표지 반복으로 리듬이 무너진다.**
   - c8이 SCENARIO라서 서버 `HYPOTHESIS_AS_FACT`가 모든 문장에 `imagine/would/if` 표지를 요구한다.
   - 그래서 s2~s4는 "Imagine… What would… if… if… Imagine… would"가 이어진다.
   - SCENARIO segment는 **표지 한 문장 + 무언의 화면 행동**으로 줄이는 것이 낫다. master도 "말하지 않는 순간"을 권장한다.
4. **한 영상에 우회 주제가 두 개다.**
   - s5(신월에 뒷면이 낮)와 s6(칭동)이 별도 beat로 들어가 있다.
   - 연결 문장이 없는 주제 전환은 yt-retention 기준의 전형적 급락 지점이다.
   - 59초 선언으로 상한(60초)에 붙어 있어 여유도 없다.
5. **좋은 점(유지할 것)**
   - 마지막 줄 "Very committed to eye contact."는 IFNOVA의 건조한 상황 코미디에 정확히 맞는다.
   - SCENES 7개 모두 캐릭터 행동(엿보기 실패, 몸을 기울임, 크레이터와 눈싸움)이 있다.
   - Skill이 말하는 "말하는 머리만 있는 장면" 문제는 없다.

### 4.3 Skill을 IFNOVA 방식으로 적용했을 때의 작성 방식(예시, 운영 미사용)

변경점은 문구를 더 자극적으로 바꾸는 것이 아니다. 다음 네 가지다.
- 훅 후보 비교
- 약속-결말 정합
- beat 하나에 전개 하나
- 루프 지점

**1. 훅 후보(Claude 초안이 3~5개를 쓰고, 선택 이유를 `editorialIntent`에 기록)**

| 후보 | 공식 | 서버 판정(추정) | 비고 |
|---|---|---|---|
| "The Moon does spin. So where's its back?" | Contrarian Flip + Question | c1(FACT) 연결 시 통과. 8단어라 3초를 조금 넘을 수 있어 `HOOK_TOO_LONG` 권고 가능 | 오해를 뒤집고, 결말 "한 바퀴에 한 번"이 정확히 답한다 |
| (화면) 망원경을 들고 달 뒤를 엿보려 도는 캐릭터. "Nope. Same face." | Before/After + Reveal(결과 먼저) | 근거 없는 단정이 없어 차단 없음. `HOOK_WEAK` 권고 가능(서버의 훅 유형 인식이 좁다) | 시각 개그가 훅이다 |
| "You've never seen the back of the Moon. Why?" | Question(+Impossible) | hookscore 수동 계산 약 55(WORKABLE) | **부정확하다.** 뒷면 사진은 널리 공개되어 있다. 점수를 쫓으면 정확성이 깨지는 반례다 |

**2. beat 재구성(같은 주장 c1, c4, c5, c8, c10만 사용)**

| beat | 내용 |
|---|---|
| 훅 | 오해 제시. 3초 이내 |
| lap 1 | "Picture this:" 한 문장. 나머지는 무언의 회전 화면과 방향 표지(창문 → 문 → 창문) |
| lap 2(반전) | 고정 방향으로 돌리면 뒷면이 보인다. 짧은 가정 문장 한 줄 |
| 결말 | "So it does spin — once per trip around us. That's tidal locking."(c1) 훅의 질문에 직접 답한다 |
| 덤 + 루프 | 칭동은 결말 문장에 "nearly"로 흡수한다(c5). 뒷면 낮(c4)은 "And the side we don't see? Not dark."로 짧게 넣는다. 마지막에 크레이터와 눈싸움하는 장면이 첫 장면의 엿보기로 이어지게 한다 |

## 5. 결론

### 5.1 외부 Skill의 실제 기능

- 장편 YouTube 크리에이터용 프롬프트 모음과 표준 라이브러리 Python 휴리스틱 도구 6개다.
- 가치의 중심은 hooks.json의 공식 분류·실패 조건과 "5개 쓰고 비교" 절차다.
- hookscore는 어휘 계수 휴리스틱이다. 작성자도 예측력이 낮다고 밝혔다.

### 5.2 IFNOVA 도입 가치

- **중간**이다.
- 사실 검증, 길이, 인트로 금지는 IFNOVA가 이미 더 엄격하다.
- 새로 얻는 것은 다음 세 가지다.
  - 훅 후보 비교 절차와 실패 조건
  - 약속-결말 정합 점검
  - beat 전개와 루프 지점 원칙
- #1 진단에서 실제로 드러난 약점(훅 번역투, 약속-결말 불일치, 우회 beat)과 정확히 겹친다.

### 5.3 적용 추천

- 적합 공식 6개와 조건부 공식 일부를 IFNOVA 용어로 재작성한다. 조건부 공식의 사용 조건을 명시한다.
- 초안 단계: 훅 3~5개를 쓰고 1개를 선택한다. 선택한 공식과 이유는 `editorialIntent`에 쓴다.
- Codex 검수 항목:
  - 훅이 던진 질문과 결말의 대응
  - 오해를 부르는 훅
  - 신호 없는 주제 전환
- SCENARIO segment를 짧게 쓰고 무언의 행동을 활용한다.
- 루프 지점을 만든다.
- V2-06 이후: 제목·썸네일 검사(title.py 개념), 지속률 진단(retention.py 개념).

### 5.4 제외 추천

- 외부 Skill 설치(전역, 프로젝트, 플러그인 모두)
- voice.md 흐름
- "ship it?" 출력 형식
- hookscore 점수를 판정·차단 기준으로 쓰는 것
- ADDRESS·STAKES 가중
- 부적합 공식 8개
- 15초 훅과 9~24단어 기준
- yt-viral 수집(yt-dlp)
- 장편 편집과 챕터 도구

### 5.5 통합 방식과 예상 변경 범위

통합 방식은 **B**다. 별도 후속 작업으로 배정해야 하며 핵심 설계 변경이므로 사용자 승인이 필요하다.

예상 변경 범위:

| 영역 | 변경 |
|---|---|
| 프롬프트 리소스 | `content-intelligence/ifnova/` 아래 `script-strategy.md`, `review-strategy.md`, `anti-patterns.md`. 선택으로 `hook-patterns.md` 신설 |
| 팩 버전 | `ifnova-strategy-2`. `ContentStrategies`의 버전 문자열과 파일 목록 변경 |
| 테스트 | `ContentStrategyPromptTest`, `FrozenPromptsTest`, v1 동결 요청 불변 회귀 테스트 |
| 문서 | DECISIONS에 출처 커밋, SHA-256, 라이선스 판단 기록 |

변경이 없는 영역: migration, 출력 계약, 프런트엔드, Worker 계정·ACL.

### 5.6 보안·운영 주의점

- Worker 계정(`ais-worker`)의 `~/.claude/skills`, 플러그인, 마켓플레이스에 외부 Skill을 두지 않는다. 자동 발동은 동결 프롬프트 밖의 지시다.
- 원문을 참고만 하고 런타임에서 가져오지 않는다. 출처 커밋 SHA와 파일 SHA-256을 문서에 고정한다.
- 생성 문구에 2인칭·공포·최상급을 넣으려는 압력이 생기지 않게 한다. 서버 `ABSOLUTE`, `NUMBER_MISMATCH`, `HYPOTHESIS_AS_FACT` 규칙은 유지한다.
- 화면 문구(yt-shorts의 첫 2초 텍스트)는 자막 OFF·자막 미출력 정책과 충돌할 수 있다. 쓰려면 별도 결정이 필요하다.

### 5.7 V2-05 즉시 적용 여부

**즉시 적용하지 않는다.**

이유:
- #1은 SCRIPT와 SCENES가 이미 채택되었고 `worker-instructions-6+ifnova-strategy-1`로 동결되어 있다.
- 전략 변경은 핵심 설계 변경이다.

권고:
- #1 완료 후, V2-07 자동화 이전에 후속 작업(가칭 `V2-05B-IFNOVA-HOOK-STRATEGY`)으로 B를 진행한다.
- C(서버 권고 점검)는 V2-06 게시 후 실제 지속률 데이터가 쌓인 뒤 재평가한다.
