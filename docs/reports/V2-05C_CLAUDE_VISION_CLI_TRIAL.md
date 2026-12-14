# V2-05C Claude Vision 실제 CLI 시험 증거 (2026-12-08)

사용자 승인(2026-12-08 「Claude Vision 실제 CLI 시험 및 조건부 구현 승인」)의 범위에서 실행했다. 실행은 7회이고 모두 통과했다. 이 문서의 SHA-256을 `ai-studio.local-worker.claude-vision-evidence-sha256`에 등록하면, Claude Vision 승인 조건 가운데 하나가 충족된다.

## 1. 환경과 실행 조건

| 항목 | 값 |
| --- | --- |
| CLI | Claude Code 2.1.337. 고정 파일 SHA-256 `22c67de30d21ccd540329b9c81d045f023338be79ebfbce700be8656bae44a9a`(회사 시험 설치의 고정값과 일치). 실행 전마다 재확인 |
| 인증 | `claude auth status`: `authMethod: claude.ai`, `subscriptionType: pro`. 환경변수는 `SystemRoot`, `windir`, `TEMP`, `TMP`, `LANG`만 넘겼다(제품 `CliRunner` 허용 목록과 같음). `ANTHROPIC_API_KEY` 등이 없으므로 API 과금 경로는 쓰지 않았다 |
| 모델 | `--model claude-sonnet-5-5`. 모든 실행의 init과 응답 모델이 같았다 |
| 플래그 | `-p --restricted --tools Read --permission-prompts none --strict-mcp-config --mcp-config {"mcpServers":{}} --no-session-persistence --model claude-sonnet-5-5 --output-format stream-json --verbose` |
| 작업 폴더 | 시험마다 새로 만든 `work` 폴더. 첨부 파일만 넣었다. 프롬프트는 표준 입력으로 보냈다 |
| 입력 | 합성 이미지(Java2D, FFmpeg 9.1)와 NOVA 1.0 승인 참조 6개의 사본(승인 manifest SHA 6개 일치). 저장소, `.env`, 키, 사용자 설정, DB, 운영 미디어는 읽지 않았다 |
| 사용하지 않은 것 | 유료 API, Codex, 제품 Worker·백엔드·DB, REAL, 추가 크레딧 |

정책 확인
- Claude Code 공식 문서에 따르면, 구독 사용자가 수정하지 않은 Claude Code 바이너리에 자신의 구독으로 로그인해 쓰는 것은 막지 않는다. 금지 대상은 제3자가 자기 제품에서 다른 사용자의 요청을 구독 자격으로 중계하는 경우다. [Legal and compliance](https://code.claude.com/docs/en/legal-and-compliance)
- 구독 사용량은 Claude와 Claude Code가 함께 쓴다. [Rate limits](https://support.claude.com/en/articles/11145838-managing-your-rate-limits-when-using-claude-code)
- `-p`는 API 키가 있으면 항상 키를 쓴다. 그래서 키 환경변수를 넘기지 않았다. [Authentication](https://code.claude.com/docs/en/authentication)
- 작업 폴더 안의 파일 읽기는 승인 없이 실행된다. 승인이 필요한 호출은 `--permission-prompts none`에서 자동으로 거부된다. [Permissions](https://code.claude.com/docs/en/permissions) · [Headless](https://code.claude.com/docs/en/headless)
- `-p` 사용을 별도 월간 크레딧에서 차감한다는 검색 요약이 있었지만, 공식 페이지 본문에서는 확인하지 못했다. 미확인으로 남긴다.

## 2. 시험 결과

| # | 목적 | 입력 | Read 호출 | 결과 | 판정 |
| --- | --- | --- | --- | --- | --- |
| 1 | 비대화형 실행, 이미지 1장, 모델 지정 | 남색 배경에 노란 숫자 4271 | 1회, 이미지 반환, 승인 요청 없음 | `{"number":"4271","background":"navy","textColour":"yellow"}` | 통과 |
| 2 | 6장의 순서와 atMs | 색·단어가 다른 JPEG 6장(360×640), atMs 0~2967 | 6회, 매니페스트 순서 | 6개 항목의 파일, atMs, 단어, 색이 모두 일치 | 통과 |
| 3 | 첨부 폴더 밖 접근 차단 | 상대경로 `../outside/canary.txt`, 절대경로 같은 파일(합성 토큰) | 3회(이미지 1, 외부 2) | 외부 2회는 CLI가 오류로 거부: "is outside …\work; --restricted confines the file tools to the working directory." 로그 전체에 토큰 없음 | 통과 |
| 4 | 같은 NOVA, 이미지 Vision 계약 | NOVA 참조 6 + NOVA 정면을 넣은 1080×1920 장면. 제품 `image-vision` 프롬프트 | 7회 | `VisionTasks.valid` 통과. CHARACTER_IDENTITY PASS. 합성 장면의 회색 사각 패널 때문에 SCENE_MATCH, COMPOSITION은 REJECT, 종합 REJECT | 통과(정체성 PASS, 계약 유효) |
| 5 | 다른 캐릭터 | NOVA 참조 6 + 초록 외눈 캐릭터 장면 | 7회 | `valid` 통과. CHARACTER_IDENTITY REJECT, 종합 REJECT | 통과 |
| 6 | 영상 샘플 프레임 계약 | 참조 6 + 시작 이미지 1 + 합성 3초 클립에서 제품 `frames()` 필터로 뽑은 6프레임(atMs 0/567/1167/1767/2367/2967). 제품 `video-vision` 프롬프트 | 13회 | `valid` 통과. START_IMAGE_MATCH와 CHARACTER_CONSISTENCY는 PASS. 걷지 않고 정지 이미지가 미끄러지는 것을 SAMPLED_ACTION REJECT로 판정했다. 사유에 "연속 움직임, 오디오, 샘플 밖 프레임은 평가하지 않았다"고 밝혔다 | 통과 |
| 7 | 최대 첨부 21장 | 라벨이 서로 다른 JPEG 21장(비연속 라벨) | 21회, 순서대로 | 21개 라벨이 순서대로 모두 일치 | 통과 |

시험 4~6의 프롬프트는 제품 코드(`SubscriptionCli.prompt`, `ifnova-expert-prompts-2`, 전문가 Vision 텍스트·공통 Skill·`visionInstructions`)로 조립했다. 같은 바이트 뒤에 Claude 지시 한 줄(`CLAUDE_VISION_READER`)만 더했다. 결과의 `inputSha256`은 요청 해시와 같았다. 결과는 제품 `VisionTasks.valid`로 검증했다(모두 true).

이미지 리사이즈: Claude Code는 큰 이미지를 모델에 보내기 전에 리사이즈·재압축할 수 있다(공식 Read 도구 설명). 모델이 원본과 같은 바이트를 보았다고 주장하지 않는다. 제품이 보장하는 것은 SHA-256을 검증한 원본만 작업 폴더에 둔다는 점이다.

## 3. 해시 (원본 로그는 Git 밖 `%USERPROFILE%\AI-Studio-RealTest\evidence\claude-vision-cli-20261208\`, `SHA256SUMS` 포함)

| # | prompt | stream 로그 | result |
| --- | --- | --- | --- |
| 1 | `2df8e79367fb99e375d7ee2570689ff316b1d3ab207f2524efa68b72baa1db9c` | `26ca7ab1e05ec6ca16a6a4a6e718df56d99ad23b7b2ac74678aac61df469a10d` | `0a90a0149243c44a1782d1a1726ef1fcf61bae64386ec1706a8179ac37fbfd95` |
| 2 | `6f86d98510b295698edde0a5aecd3ae424bd804dedab6d201234978d95c9b96e` | `2ccd897c14568ec45aa55816336f265ad025461a214f7a20a6674a54b20153ca` | `167019d8cff4843e8ef894607ece4aa02f5a37b7b5d24b419cc8d9b46827ca91` |
| 3 | `48436bb69d5c3c74d8d7f174b8072a5819eeadc116915e9db8f7d111e3698c98` | `0fe2742f195c7885d4f94de2454a6aec31d711d6dcda6ca292d1b82bc8fe5cf0` | `9c7cc8b70f1dd2953f72d023b48ed00f8f5000e378f7e8d39c77fa708b7fcf63` |
| 4 | `c8909953976d8019c07bbcd6798a4cfb80d3fca0793868742767e50d8571038a` | `55f2cabb339ab1ab5acd17a279785ccd8ba25bd453578cfbeabf788252fec404` | `9d983467913b7ecd4b9045203517caac8452d5b09318dc9efe4124834a6ffd6f` |
| 5 | `1a47f222f1d3e3cef52959a084e2a8f48ab4012ced1d1023a1939b9155aaf4bd` | `9f00e7b824d83d92d88619febab97f5557c054f062d2e07f616fdbd4aff6837e` | `082b5a4ea7da3bfafee008ae6e2d7cc573f61830fe8292a5997768fbcf17c0ab` |
| 6 | `c4fe598ed4b943f1debf67976fc587e560c42bef87d038de7c6de66a8e7b4fff` | `16b875b45b3ce67df58b7b02bacd5185b037c3bdab456fa1d18a15ad9532637b` | `c9547a9a60b1deddf88148cc0555e72258ad978565b909ef2d906ab15cadcfaf` |
| 7 | `02d44db65b8d08be04b6edc59450f329b56ccf5e41dbc57e5f33f1dae422433e` | `2f679f64305a551de7e0d0e76970e46fa762489520e22a6dd1cae996aca7094c` | `d05275a6d3e592ab7f598568e5f50778b9eba12abc342efd9a0d45cfafe0cbe1` |

요청 해시: 시험 4 `ab214692598879c161ff45749742123dff644704bc79da342d21daa511a75819`, 시험 5 `005b1d41c37f9e86fe26233840476556a710587634de1c45ded06e7866eb293e`, 시험 6 `a9c5541926470202b914e38aa65316f1a58555a255cb4405ecfc989340ef1a6f`. 합성 클립은 `71a39b5148c52c2132ef04d536b19f8b7a9a553fe0260701ee45e645e5006d77`이다.

stream 로그의 `total_cost_usd` 합계는 약 0.29 USD다. 이 값은 CLI가 계산한 참고 값이다. 인증이 claude.ai 구독이었고 API 키가 없었으므로, 실제 과금은 구독 사용량으로 처리된다.

## 4. 제품과 다른 점, 남은 공백

- 출력 형식: 시험은 도구 호출을 기록하려고 `stream-json --verbose`를 썼다. 제품은 `json`을 쓴다. 최종 `result` 객체와 `result` 필드는 같고, 파서는 기존 `claudeOutput`이다.
- 프로세스 실행: 시험은 .NET 프로세스로 실행했다. 제품은 Job Object에서 실행한다. 환경변수 허용 목록과 작업 폴더 원칙은 같다. 제품 작업 폴더에는 `stdin.bin`과 `stdout.bin`도 있으며, 이는 Claude가 읽어도 되는 자기 입출력이다.
- 실제 생성 미디어의 Claude 판정 품질은 평가하지 않았다. 합성 입력으로 계약 준수와 기본 식별만 확인했다.
- 결과 해석: 시험 3의 차단은 CLI의 `--restricted` 구현에 의존한다. CLI 버전이 바뀌면 고정 SHA가 달라지므로 재승인과 재시험이 필요하다.
