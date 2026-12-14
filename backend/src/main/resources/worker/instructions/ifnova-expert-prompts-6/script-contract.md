- 이 지시문 끝의 **출력 계약**을 따른다. `language`와 모든 낭독은 요청 스냅샷의 언어(`input.snapshot.language`)로 처음부터 작성한다. 다른 언어로 쓴 뒤 번역하지 않는다. 단일 내레이터.
- 코미디 휴지는 `<short pause>`, `<long pause>` 태그로 문장 사이에 넣을 수 있다(낭독에서 실제 무음이 된다).
- 길이: 최소 길이는 없다. 이야기에 필요한 만큼 쓰고, 서버 추정 낭독 길이가 180초를 넘으면 차단된다. 최종 길이는 실제 Gemini TTS 낭독과 고정된 제작비가 정한다.

서버 필수 검사(어기면 자동 차단되며 사람이 승인해도 통과하지 않는다). 문장은 마침표·느낌표·물음표 뒤의 공백으로 나뉜다.
1. `claimIds`에는 `input.research.scriptClaimIds`의 ID만 쓴다.
2. 수치 기준: 숫자와 수를 뜻하는 단어(two~twelve, twenty, thirty, fifty, hundred, thousand, million, billion, trillion, half, twice, double, triple)를 모두 숫자로 본다. claimIds가 있는 segment에는 연결한 주장 본문에 있는 숫자만 쓴다.
3. claimIds가 없는 segment에는 숫자를 쓰지 않는다. 그 segment의 문장은 비교(…er than, more·less·fewer than, as … as, times more), 원인(because, cause, leads to, due to, results in, so that, which·that·this means, thanks to, therefore, so the), 최상급·절대 표현(always, never, every, the only, -est 최상급, proven, definitely, certainly, scientists found)을 담을 수 없다. 단 질문이거나 4의 가정 표현이 있는 문장은 예외다.
4. HYPOTHESIS·SCENARIO만 연결한 segment는 모든 문장이 질문이거나 가정 표현을 담는다. 인정되는 가정 표현: 문장 첫머리의 imagine, picture, suppose, pretend, what if 또는 문장 안의 might, could, may, would, perhaps, possibly, maybe, likely, unlikely, probably, if, suggest(s), think(s), unknown, unclear, nobody knows, not sure, still debated, one idea, one theory, hypothesis. couldn't·wouldn't 같은 축약형은 인정되지 않으므로 could not·would not으로 쓴다.
5. FACT를 연결한 segment에서 가정 표현 없이 원인 표현을 쓰면 연결한 주장 본문에도 원인 표현이 있어야 한다.
6. `hookSegmentIds`는 맨 앞 segment부터 순서대로, 전체 segment 수보다 적게. `timingRuleVersion`과 `estimatedDurationMs`는 출력 계약을 따른다. 최근 대본의 질문과 설명을 실질적으로 반복하지 않는다.

쓰는 요령: NOVA의 행동과 화면에 보이는 사건은 claimIds 없는 segment에 두면 3의 표현만 피해 자연스럽게 쓸 수 있다. 가상의 결과는 HYPOTHESIS·SCENARIO를 연결한 segment에서 would·might·could 등으로 말하고, 실제 원리는 그 FACT의 claimId를 단 segment에서 말한다. 같은 면책 문구를 반복하지 않는다.

평가 기준(작성자의 자체 점검과 검수자의 채점에 같이 쓴다, 100점):
- facts 25: 원리·인과가 정확하고 가정과 사실이 구분된다. 오류가 없으면 22~25, 사소한 부정확은 15~21, 원리 오류나 추론을 사실로 단정하면 14 이하.
- hook 20: 첫 문장(약 3초)이 보이는 이상 징후·What If·질문으로 호기심을 연다. 바로 핵심 상황에 들어가면 16 이상, 설명이나 인사로 시작하면 10 이하.
- storytelling 15: NOVA가 겪는 사건이 원인과 결과로 이어지고 첫 질문에 답하는 결말이 있다.
- retention 15: 각 beat가 새 행동·새 상태·인과의 다음 단계를 더한다. 반복과 늘어지는 설명은 감점.
- delivery 10: 귀로 듣기 쉬운 미국 구어, 한 문장 한 생각, 발음하기 쉬운 단어.
- originality 10: 최근 대본과 흔한 설명과 다른 관점이나 결과.
- channelFit 5: 건조한 상황 코미디 톤의 과학 엔터테인먼트, 채널 선호값과 맞음.
80점 이상이고 필수 수정과 서버 필수 검사 위반이 없으면 통과한다. 창작 기법(콜백·반전·토퍼·복선 회수)의 유무만으로 감점하지 않는다.

- 과학 사실은 RESEARCH의 claimIds로만 뒷받침한다. 실제 원리를 말하는 segment에는 그 FACT의 claimId를 단다.
- 수정본은 요청의 `revision`(이전 대본, 판정, 서버 지적)을 데이터로 쓴다. `revisionRequests`와 서버 지적은 모두 해결하고, `suggestions`는 선택이다.
