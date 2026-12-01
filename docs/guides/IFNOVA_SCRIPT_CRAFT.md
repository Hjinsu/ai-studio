# IFNOVA 대본 작성 기법(ifnova-strategy-2) 적용 안내

2026-12-02 KST · 작성 Claude Code · 상태: **IMPLEMENTED, 운영 미배포**

## 1. 무엇이 바뀌나

IFNOVA 전략 팩을 `ifnova-strategy-2`로 올렸다. 외부 YouTube Agent Skill에서 검토한 대본 작성 기법을 IFNOVA Shorts 조건에 맞게 다시 써서 SCRIPT 단계 지시문에 넣었다. 검토 근거는 [도입 검토 보고서](../reviews/IFNOVA_YT_SKILL_ADOPTION_REVIEW.md)다.

| 파일(`backend/src/main/resources/content-intelligence/ifnova/`) | 단계 | 내용 |
|---|---|---|
| `script-craft-1.md` (신규) | SCRIPT | 훅 후보 4~5개 작성 후 선택(IFNOVA에 맞는 패턴과 각 패턴의 실패 조건), 약속-결말 정합, 장면 간 호기심 연결과 연결 문장, 캐릭터 행동과 낭독의 연계, 서버 검수 규칙에 맞는 작성법, 구조 다양화 |
| `script-strategy-2.md` (신규) | SCRIPT | v1 대본 전략 + 훅 선택, 장면 연결, 행동 연계, 명시적 결말 |
| `anti-patterns-2.md` (신규) | SCRIPT, SCENES | v1 + 잘린 훅, 약속 초과, 공포·손실 훅, 근거 없는 최상급, 가정 표지 남발, 연결 없는 우회 |
| `review-strategy-2.md` (신규) | 모든 단계 검수 | v1 + SCRIPT 전용 점검 7개(훅 문장·기록, 약속-결말, 연결, 가정 장면, 유도 기법, 반복) |

v1 파일은 바이트 그대로 남는다.

- **유지**: Worker 출력 계약(`worker-output-contract-2`), 서버 검수 규칙(ScriptReview), 자막 OFF, 예산 상한, 프롬프트 동결 방식.
- **제외**: 외부 Skill 설치, `hookscore.py` 점수, 장편용 규칙(15초 훅, 9~24단어 훅).

## 2. 자동 적용 방식

- 새 제작 요청은 생성 시점의 현재 팩(v2)으로 4개 Worker 단계 지시문을 만들어 요청 프로필에 **동결**한다.
- `worker run`이 발행하는 SCRIPT 요청 파일의 `instructions`에 이 기법이 들어간다. 따라서 Claude 초안과 Codex 검수가 별도 설정 없이 같은 지시를 받는다.
- 요청 파일의 `instructionsVersion`은 `worker-instructions-10+ifnova-strategy-2`가 된다.
- 지시문에는 `Craft version: ifnova-script-craft-1.` 표식이 한 번 들어간다.
- 초안과 최종본은 `editorialIntent`를 `Hook: <패턴> — <이유>.`로 시작하도록 지시받는다. 이 필드는 기존 계약의 문자열이므로 계약 변경이 없다.
- 외부 Skill을 Worker 계정에 설치하지 않는다. 설치하면 동결 지시문 밖의 지시가 끼어들 수 있다.

## 3. 버전과 해시

| 항목 | 값 |
|---|---|
| `ifnova-strategy-1` 팩 SHA-256 (요청 #1 프로필에 저장된 값, 운영 DB 읽기 전용으로 확인) | `7aca9208a35a0cc4c597d82f1f5269f160b701e13fe6431bca0653f3735a64f9` |
| `ifnova-strategy-2` 팩 SHA-256 | `03ac242489c9639f0cc6b93824f87e6da2d8cc39f76fe94a4615822eea0ed913` |
| `script-craft-1.md` | `845c2198214e368d4c8878a721d2b81ab60591734a06abcfaf01a54e55940a5b` |
| `script-strategy-2.md` | `1509b15e31b1b1d8897f002a444c152f8e27eda85620ff43e1b901fcd06ac0b4` |
| `review-strategy-2.md` | `2292718a785457ffcf955a61b824a46e69cfc5e29354f5853b189a40fbc22989` |
| `anti-patterns-2.md` | `482a5ec717aea391109e07ade6a3b807eb959f66dd42c39fb252827fce962d8e` |
| 외부 출처(참고만, 런타임 의존 없음) | `jakeschincariol/youtube-agent-skill` 커밋 `a2feb2104981a375ffd4f87ee04f4f5344ac43c6`(MIT) |

두 팩 해시는 `ContentStrategyVersionsTest`가 고정한다. v2 파일을 수정하려면 제자리에서 고치지 않고 `ifnova-strategy-3`를 새로 만든다.

## 4. 기존 요청 보호(요청 #1)

- 요청 #1은 `worker-instructions-6+ifnova-strategy-1` 지시문과 TTS 스타일이 프로필에 동결되어 있다. Worker 발행과 TTS는 동결 바이트만 쓴다(`WorkerInstructions.forSession`, `RealItemInputs.narrationStyle`).
- 프롬프트 동결 이전 방식의 요청은 팩을 **자신의 해시로** 찾는다(`ContentStrategies.find(id, sha256)`). v1 해시를 가진 요청은 배포 후에도 v1 문서를 받는다. 이전 코드는 현재 팩 해시와 다르면 차단했다.
- 이 변경은 DB migration, 운영 DB, 기존 요청 파일, 봉투를 바꾸지 않는다.

## 5. 적용 확인 방법(읽기 전용)

```powershell
# 저장소 루트에서. 요청 파일만 주면 지시문 적용 여부, 둘 다 주면 훅 선택 기록까지 확인한다.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\worker\script-craft-check.ps1 `
    -Request "$env:USERPROFILE\AI-Studio-Operations\worker\requestScript\<요청-단계-시도>.json" `
    -Result  "$env:USERPROFILE\AI-Studio-Operations\worker\resultScript\<요청-단계-시도>.json"
```

| 종료 코드 | 의미 |
|---|---|
| 0 `APPLIED` | v2 지시문 적용(그리고 훅 선택 기록 있음) |
| 1 `INVALID` | 읽기 실패, 엄격 UTF-8 아님, 지시문 해시 불일치, 다른 요청의 결과 |
| 2 `NOT_APPLIED` / `NOT_APPLICABLE` | v1 동결 요청 또는 SCRIPT가 아닌 파일 |
| 3 `HOOK_RECORD_MISSING` | 지시문은 적용됐지만 결과의 `editorialIntent`에 훅 선택 기록 없음 → Codex 검수에서 보완 |

출력에는 `instructionsVersion`, `strategyVersion`, `craftVersion`, `hookPattern`이 나온다. 실행 기록에 남긴다.

- 2026-12-02 확인: 요청 #1의 `requestScript/5-2-6.json`은 `NOT_APPLIED`(v1)이고 지시문 해시는 일치한다. 파일은 변경되지 않았다.
- 도구는 쓰기 작업을 하지 않는다. 시험(`script-craft-check.test.ps1`)은 임시 폴더만 쓴다.

## 6. 배포와 적용 시점(미수행)

1. 승인 후 이 브랜치의 백엔드 JAR로 교체한다. Flyway OFF, 발송 OFF 조건은 기존 배포 인계와 같다.
2. 배포 **이후 생성되는** IFNOVA 요청(#2부터)이 v2를 동결한다. 배포 전에 만든 요청은 v1을 유지한다.
3. 요청 #2의 첫 SCRIPT 요청 파일에서 5절 명령으로 `APPLIED`와 `craftVersion=ifnova-script-craft-1`을 확인한다.

**롤백**: 이전 JAR로 되돌린다.
- 그 사이 v2로 만든 요청은 Worker 지시문과 TTS 스타일이 모두 프로필에 동결되어 있다. 이전 JAR에서도 동결 바이트로 계속 발행·합성된다.
- 프롬프트 동결 이전 방식의 요청만 팩을 다시 찾는데, 이전 JAR는 v2 해시를 몰라 `MEDIA_STRATEGY_CHANGED`로 대기한다. 현재 운영 중인 IFNOVA 요청(#1)은 동결 방식이라 해당하지 않는다.

## 7. 알려진 한계

- **동결 프로필 크기**: 저장 한도 128KB 중 약 105KB를 쓴다(테스트가 90% 이하 유지를 검사). 채널 창작 프로필이 크게 늘면 한도에 가까워진다.
- **훅 선택 기록**: 서버 차단 규칙이 아니라 지시와 Codex 검수로 확보한다. 서버 검수 규칙을 추가하려면 별도 승인이 필요하다.
- **품질 확인**: 이 기법이 실제 대본 품질을 높이는지는 요청 #2 이후 결과물로 확인해야 한다. 휴리스틱 점수로 판정하지 않는다.
