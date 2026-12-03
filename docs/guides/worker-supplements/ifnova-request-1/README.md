# IFNOVA 요청 #1 전용 출력 계약 보충 안내

2026-12-01 KST · 작성 Claude Code · 근거: `DECISIONS.md` "V2-05 Worker 출력 계약 최종 승인과 요청 #1 운영 결정"

## 대상과 범위

- **대상**: 기존 IFNOVA 요청 #1의 RESEARCH, SCRIPT, SCENES Worker 단계.
- **#1의 기존 동결본(유지)**:
  - 지시문 `worker-instructions-6+ifnova-strategy-1`과 출력 스키마 `worker-output-1`은 유지한다. 요청 파일의 `instructionsSha256`이 동결 해시다.
  - 저장된 후보 평가 8건도 유지한다. DISCOVER는 다시 실행하지 않는다.
- **보충 범위**: 출력 JSON 형식만 보충한다(필수 키, 자료형, null, enum, 정규 JSON). 새 콘텐츠 요구사항과 전략 변경은 없다.
- **본문 출처**: 승인 제품 `254977c`의 `WorkerOutputContract.describe(stage)`가 생성한 `worker-output-contract-2` 본문이다. 머리말만 덧붙였다.
- **SCENES 예외 문구**: 동결 지시문의 "subtitleText는 내레이션 요약" 문구 대신, 서버 계약대로 `subtitleText = narration`을 쓴다. IFNOVA 자체 자막 OFF와 실제 자막 미출력 정책은 유지한다.

## 파일과 SHA-256

파일은 UTF-8(BOM 없음), LF 줄바꿈이다(`.gitattributes`의 `eol=lf`).

| 단계 | 파일 | 바이트 | SHA-256 |
|---|---|---|---|
| RESEARCH | `RESEARCH.md` | 5342 | `41cbf1a51e9575511e4190ec06002824b9d69417a6d8b867c8aef3f9333ab8cc` |
| SCRIPT | `SCRIPT.md` | 3411 | `cfbb6e94402cb89214bbc18382623fd51ef253d3db6dddedcbff38aa3abd607c` |
| SCENES | `SCENES.md` | 6393 | `3db478a5b780c1aa789356b5a8dad46d8acb3fcb87eb2eab471a500edb790bba` |

## 사용 전 확인

저장소 루트에서 아래 명령을 실행한다. 하나라도 다르면 실행하지 않는다.

```powershell
$Expected = @{
    'RESEARCH.md' = '41cbf1a51e9575511e4190ec06002824b9d69417a6d8b867c8aef3f9333ab8cc'
    'SCRIPT.md'   = 'cfbb6e94402cb89214bbc18382623fd51ef253d3db6dddedcbff38aa3abd607c'
    'SCENES.md'   = '3db478a5b780c1aa789356b5a8dad46d8acb3fcb87eb2eab471a500edb790bba'
}
foreach ($name in $Expected.Keys) {
    $path = Join-Path '.\docs\guides\worker-supplements\ifnova-request-1' $name
    $actual = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actual -ne $Expected[$name]) { throw "$name SHA-256 mismatch: $actual" }
}
'supplement hashes OK'
```

## 사용 방법

1. `worker run --request 1`로 해당 단계의 요청 파일이 발행되면, 다음 두 가지를 확인한다.
   - `identity.stage`가 이 파일의 단계와 같은지
   - `instructionsVersion`이 `worker-instructions-6+ifnova-strategy-1`인지
2. Claude 초안 실행에 다음 두 파일을 준다.
   - 요청 파일(`input`과 동결 `instructions`)
   - 같은 단계의 보충 안내 파일 하나
3. Codex 검수 실행에도 같은 요청 파일, 같은 보충 안내 파일, 초안 payload를 준다.
4. 실행 기록에 남길 것: 요청 파일 이름, 사용한 보충 안내 파일 이름, 그 SHA-256.
5. 보충 안내는 요청 파일·봉투·DB에 기록되지 않는다. 요청 파일과 동결 지시문을 수정하지 않는다.

제품 계약이 바뀌면 이 파일을 갱신하지 않는다. #1에는 이 고정본만 쓴다. 다른 요청은 자신의 동결 지시문에 포함된 계약을 따른다.
