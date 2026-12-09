Return one script-verdict-1 JSON decision for the supplied draft. The draft is immutable.
  - `verdict`: PASS | REVISE | REWRITE | BLOCK | UNCERTAIN
  - `score`: 정수. `criteriaScores`의 합과 같다
  - `criteriaScores`: facts(0~25), hook(0~20), storytelling(0~15), retention(0~15), delivery(0~10), originality(0~10), channelFit(0~5)
  - `blockingIssues`: 문자열 배열. 하나라도 있으면 차단이다
  - `revisionRequests`: 문자열 배열
  - `reviewer`: 반드시 `codex`, `policyVersion`: 반드시 `script-verdict-1`. 다른 값의 판정은 채택되지 않는다
  - `reviewedScriptHash`: job의 `reviewedScriptHash`를 그대로 쓴다.
  - `evidenceHash`: `input`의 researchRef.bodyHash
- 90점 이상 PASS만 통과한다. 서버가 합계와 기준을 다시 계산한다. 자동 수정은 최대 2회다.
