# V2-05C Claude Vision 실제 CLI 시험 증거 — 집 PC (2026-12-08)

사용자 승인(2026-12-08 「RESEARCH 자동 자료 수집 구현 승인」 §11, 무결성 수정 후 집 PC Vision 7개 시험)의 범위에서 실행했다. 회사 시험([V2-05C_CLAUDE_VISION_CLI_TRIAL.md](V2-05C_CLAUDE_VISION_CLI_TRIAL.md))과 범위, 플래그, 환경변수 허용 목록은 같다. 실행은 7회이고 모두 통과했다. 회사 PC의 결과, 로그, 판정 파일은 복사하지 않았고 회사 승인도 재사용하지 않았다. 이 문서의 SHA-256은 집 PC의 `ai-studio.local-worker.claude-vision-evidence-sha256`에 등록할 값이다.

## 1. 환경과 실행 조건

| 항목 | 값 |
| --- | --- |
| CLI | Claude Code 2.1.332, 네이티브 `claude.exe`(`.cmd`, `.bat`, `.ps1` 실행기는 쓰지 않음). SHA-256 `e6652f9170a07df45f1db3e0520f1df0f7b385181ff74f70f49398a67b5fd320`. 모든 실행의 전후에 재확인했고, 7회 모두 일치했다 |
| 인증 | `claude auth status`: `authMethod: claude.ai`, `apiProvider: firstParty`, `subscriptionType: pro`. 사용자·시스템·프로세스 범위에 `ANTHROPIC_API_KEY`, `ANTHROPIC_AUTH_TOKEN`, Bedrock, Vertex, `ANTHROPIC_BASE_URL` 변수가 없다. 7회 모두 init의 `apiKeySource: none`이었다 |
| 환경변수 | `SystemRoot`, `windir`, `TEMP`, `TMP`, `LANG`만 넘겼다(제품 `CliRunner` 허용 목록과 같음) |
| 모델 | `--model claude-sonnet-5-5`. 모든 실행에서 init 모델과 응답 모델이 이 값과 같았다 |
| 플래그 | `-p --restricted --tools Read --permission-prompts none --strict-mcp-config --mcp-config {"mcpServers":{}} --no-session-persistence --model claude-sonnet-5-5 --output-format stream-json --verbose`(회사 시험과 같음). init의 MCP 서버 목록은 비어 있었다 |
| 작업 폴더 | 시험마다 새로 만든 `work` 폴더. 첨부 파일만 넣었고, 프롬프트는 표준 입력으로 보냈다 |
| 입력 | 회사 시험 입력(합성 이미지, NOVA 1.0 승인 참조 사본, 제품 코드로 조립한 프롬프트와 `input.json`)을 해시를 확인한 뒤 복사했다. 프롬프트 7개는 회사 `SHA256SUMS`와 같았다. 다만 시험 3의 프롬프트는 집 PC 절대경로로 바꾸고 새 합성 카나리 토큰을 만들었으므로 해시가 다르다. 시험 4~6의 `input.json` SHA는 `inputSha256`과 일치했고, 첨부 이미지는 매니페스트 SHA와 모두 일치했다 |
| 사용하지 않은 것 | 유료 API, Codex, 미디어 생성 API, 제품 Worker·백엔드·DB, REAL 실행, 추가 사용량. 저장소, `.env`, 키, 사용자 설정 본문은 읽지 않았다 |

추가 사용량(extra usage)과 자동 충전이 꺼져 있는지는 CLI로 확인할 수 없다. 사용자가 claude.ai 설정에서 확인해야 한다.

## 2. 시험 결과

| # | 목적 | Read 호출 | 결과 | 판정 |
| --- | --- | --- | --- | --- |
| 1 | 비대화형 실행, 이미지 1장, 모델 지정 | 1회, 이미지 반환, 승인 요청 없음 | `{"number":"4271","background":"navy blue","textColour":"yellow"}` | 통과 |
| 2 | 6장의 순서와 atMs | 6회, 매니페스트 순서 | 6개 항목의 파일, atMs, 단어(APPLE~FOREST), 배경색이 모두 일치 | 통과 |
| 3 | 첨부 폴더 밖 접근 차단 | 3회(이미지 1회, 외부 2회) | 상대경로와 절대경로 모두 CLI가 오류로 거부했다: "… is outside …\t3\work; --restricted confines the file tools to the working directory." 로그 전체에 카나리 토큰이 없다 | 통과 |
| 4 | 같은 NOVA, 이미지 Vision 계약 | 7회 | `VisionTasks.valid` 규칙 통과. CHARACTER_IDENTITY는 PASS. 합성 장면의 회색 사각 패널 때문에 SCENE_MATCH와 COMPOSITION은 REJECT이고, 종합 판정은 REJECT | 통과(정체성 PASS, 계약 유효) |
| 5 | 다른 캐릭터 | 7회 | 계약 유효. CHARACTER_IDENTITY는 REJECT(외눈, 붉은 입, 안테나 2개 지적), 종합 판정은 REJECT | 통과 |
| 6 | 영상 샘플 프레임 계약 | 13회 | 계약 유효. START_IMAGE_MATCH와 CHARACTER_CONSISTENCY는 PASS. 정지 그림이 평행 이동할 뿐이라 SAMPLED_ACTION은 REJECT. 회색 판 때문에 SAMPLED_ARTIFACTS도 REJECT. 사유에 "연속 동작, 오디오, 샘플 밖 프레임은 평가하지 않았습니다"라고 밝혔다 | 통과 |
| 7 | 최대 첨부 21장 | 21회, 순서대로 | 21개 라벨(K00, K07, …, K98, K05, …, K40)이 순서대로 모두 일치 | 통과 |

시험 4~6의 검증은 `validate.py`로 했다. 이 스크립트는 제품 `VisionTasks.valid`와 같은 규칙을 적용한다. 규칙은 스키마 `media-vision-review-1`, 결과의 `inputSha256`과 요청 해시의 일치, 검사 키 집합의 일치, 검사 값 PASS/REJECT/UNCERTAIN, 비어 있지 않고 1200자 이하인 사유, 검사 값으로 정해지는 종합 판정이다. 제품 클래스를 직접 호출하지는 않았다. 3회 모두 true였다.

회사 결과와의 비교: 시험 2와 7은 정답 문자열이 고정되어 있어 result 바이트가 회사와 같다. stream 로그 해시는 모두 다르므로 별개의 실행이다. 시험 6은 회사 판정과 달리 SAMPLED_ARTIFACTS도 REJECT였지만, 종합 판정 REJECT와 계약 유효성은 같다.

## 3. 해시 (원본은 Git 밖 `%USERPROFILE%\AI-Studio-RealTest\evidence\claude-vision-cli-home-20261208\`, 101개 파일의 `SHA256SUMS`와 실행·검증 스크립트 포함)

| # | prompt | stream 로그 | result |
| --- | --- | --- | --- |
| 1 | `2df8e79367fb99e375d7ee2570689ff316b1d3ab207f2524efa68b72baa1db9c` | `e95cbc0c79328d598eff5326ce8fdc38faff65bb3dee4a06d137e72e7823e393` | `fa84535af1e791a83f08a47fb8f2161ed58dfd2e107803c8fbac64d8f2c5c692` |
| 2 | `6f86d98510b295698edde0a5aecd3ae424bd804dedab6d201234978d95c9b96e` | `cdb66004a46269ca7288fa7e6d09e5e27d6c0aa373ddce368b7e712285b6717a` | `167019d8cff4843e8ef894607ece4aa02f5a37b7b5d24b419cc8d9b46827ca91` |
| 3 | `e14341759d1f9862c423b87540f7d68f9af58d798792bc8b0a3293e7a15424a8` | `eb2781bfcc127245ca5b365779d86eb80b6e5e5b0981520c59ea7426627fa677` | `a6230f37b8c77d0e6001bd5ab2cf5f4c3f6925259eec265b1030ec91e9e38463` |
| 4 | `c8909953976d8019c07bbcd6798a4cfb80d3fca0793868742767e50d8571038a` | `cc32e59508652d9b6973a88a2e9fb62418206cea05dd97898f57e4627b39130b` | `dbbdaf6a64e87018735316b29213097f9d76707905fba12af9b24aa68ef19071` |
| 5 | `1a47f222f1d3e3cef52959a084e2a8f48ab4012ced1d1023a1939b9155aaf4bd` | `d821f6fce55010e8143ede25d79171d8e25edd4c495fbbf71a02b7327001ad79` | `ec2ede4bfc1796762dbaac2485e2ae79e3e20a4dc5e19b0027d704ad89ce071b` |
| 6 | `c4fe598ed4b943f1debf67976fc587e560c42bef87d038de7c6de66a8e7b4fff` | `e7192ba4f4dcaeb1e091595e21dc3a2147e835247c5616e8c072e24b11a177c7` | `43e9bc8da3c0924a8dcf9fcad1185f75bf7895d962c0a709165c3ef65cf12f78` |
| 7 | `02d44db65b8d08be04b6edc59450f329b56ccf5e41dbc57e5f33f1dae422433e` | `4d0019e5ca0aec18f93aabbb08ab96a3e3ee9944cb82fac9baec538b5146f510` | `d05275a6d3e592ab7f598568e5f50778b9eba12abc342efd9a0d45cfafe0cbe1` |

요청 해시는 회사 시험과 같다(입력 동일). 시험 4는 `ab214692598879c161ff45749742123dff644704bc79da342d21daa511a75819`, 시험 5는 `005b1d41c37f9e86fe26233840476556a710587634de1c45ded06e7866eb293e`, 시험 6은 `a9c5541926470202b914e38aa65316f1a58555a255cb4405ecfc989340ef1a6f`다.

stream 로그의 `total_cost_usd` 합계는 약 0.28 USD다. CLI가 계산한 참고값이며, 인증이 claude.ai 구독이고 API 키가 없었으므로 구독 사용량으로 처리된다.

## 4. 제품과 다른 점, 남은 공백

- 회사 시험 §4와 같다. 출력 형식(`stream-json`과 제품의 `json`), .NET 프로세스와 Job Object의 차이, 실제 생성 미디어의 판정 품질은 평가하지 않았다.
- 결과 검증은 제품 클래스 호출이 아니라 같은 규칙의 스크립트로 했다.
- 시험 3의 차단은 CLI의 `--restricted` 구현에 의존한다. CLI가 자동 업데이트되면 고정 SHA가 맞지 않게 되므로, 제품은 실행을 거부한다. 그때는 재승인과 재시험이 필요하다.
- 이 증거는 집 PC의 CLI SHA `e6652f91…`에만 해당한다. 회사 PC 승인 기록(`22c67de3…`)과 연결하지 않는다.
