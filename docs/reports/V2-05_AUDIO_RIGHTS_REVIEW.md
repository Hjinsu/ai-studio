# V2-05 운영용 음원 독립 권리 검토 보고서

**CC0 근거·원본 대응 확인 156개 · 격리 후보 4개 · 제3자 권리와 Content ID는 미확인** · 2026-12-01 KST · 검토 Claude Code(구축 담당 Codex와 별도)

| 항목 | 값 |
|---|---|
| 대상 | `%USERPROFILE%\AI-Studio-Assets\audio-2026-12-company`, `libraryId` `ifnova-audio-2026-12-company`, 음원 160개 |
| 구성 | SFX 62, Foley 45, BGM 21, Ambience 18, Transition 10, Comedy 4 |
| 출처 | OpenGameArt 게시물 15개, 업로더 9명 |
| 증빙 | `licenses/*.html`(게시물 스냅샷 15개, CC0 법률 문서), `ASSET_METADATA.json`, `library.json`, `SHA256SUMS.txt` |
| 범위 밖 | 청취(무가사·음성 혼입·적합성), 법률 자문 |

음원 파일과 증빙은 Git에 넣지 않는다. 이 보고서에는 비밀정보가 없다. 업로더 이름은 게시물에 공개된 제작자 표기다.

## 1. 결론

| 판정 | 수량 | 의미 |
|---|---:|---|
| **CC0 근거·원본 대응 확인** | 156 | 게시물 라이선스 CC0, 업로더 본인 게시, 현재 배포 원본과 해시 일치, 변환 WAV가 원본에서 나온 것 확인 |
| **격리 후보** | 4 | 권리 근거는 있으나 출처 신뢰나 Content ID 노출이 불확실 → 첫 영상에서 쓰지 않는 것을 권고 |
| 검증 완료로 표시하지 않은 항목 | 160 전체 | **제3자 권리 부재**와 **Content ID 미등록**은 공개 자료로 확인할 수 없다 |

- `library.json`의 `rights` 필드(commercialUse·publish·redistribution = true, `verifiedBy` Codex)는 **CC0 라이선스 범위**에서 이 검토와 일치한다.
- 다만 이 필드가 제3자 권리·Content ID까지 보장하는 것으로 읽으면 안 된다. 실제로 `conditions` 필드도 "no asset-level Content ID clearance. Third-party rights unaffected."라고 적고 있다.

## 2. 검증 방법과 결과

| 검증 | 방법 | 결과 |
|---|---|---|
| 파일 무결성 | `SHA256SUMS.txt` 184개, `library.json` 160개의 SHA-256·바이트 | 전부 일치 |
| 원본 대응 | 원본 24개 파일을 현재 OpenGameArt에서 다시 내려받음. zip은 풀지 않고 해당 멤버만 해시. `ASSET_METADATA.json`의 `originalSha256`과 대조 | **160/160 일치** |
| 변환 대응 | 원본과 등록 WAV를 FFmpeg로 4kHz 모노로 디코드해 앞 5초 정규화 상관 비교(짧은 음원 5개는 짧은 창으로 재검사) | **160/160 상관 ≥ 0.95** |
| 게시물 현재 상태 | 15개 게시물을 다시 조회해 저장된 스냅샷과 라이선스·업로더·파일 목록 비교 | **15/15 동일**, 라이선스 필드는 모두 CC0 |
| 법률 문서 | `licenses/cc0-legalcode.html` | CC0 1.0 Universal 법률 문서 원문(§4 포함) |
| 분쟁 흔적 | 게시물 본문·댓글에서 AI·샘플·도용·저작권·Content ID 관련 단어 검색 | 권리 분쟁을 시사하는 댓글 없음 |

## 3. 게시물별 검토

게시물 라이선스는 모두 **CC0**이다. 업로더는 모두 해당 게시물의 Author 필드에 표시된 계정이다.

| 게시물 | 업로더 | 게시일(UTC) | 수량 | 제작 근거(게시물 문구) | 판정 |
|---|---|---|---:|---|---|
| [100 CC0 SFX #2](https://opengameart.org/content/100-cc0-sfx-2) | rubberduck | 2018-10-26 | 36 | 본인 제작 팩 | 확인 |
| [40 CC0 water / splash / slime SFX](https://opengameart.org/content/40-cc0-water-splash-slime-sfx) | rubberduck | 2018-07-29 | 17 | "I created…", 일부 직접 녹음 | 확인 |
| [25 CC0 bang / firework SFX](https://opengameart.org/content/25-cc0-bang-firework-sfx) | rubberduck | 2019-01-05 | 5 | "I recorded…" | 확인 |
| [50 RPG sound effects](https://opengameart.org/content/50-rpg-sound-effects) | Kenney | 2014-03-17 | 24 | Kenney 공식 계정. "Credit … is not mandatory" | 확인 |
| [Sci-Fi Sounds](https://opengameart.org/content/sci-fi-sounds) | Kenney | 2020-10-11 | 34 | 같음 | 확인 |
| [Interface Sounds](https://opengameart.org/content/interface-sounds) | Kenney | 2020-02-26 | 8 | 같음 | 확인 |
| [Swishes Sound Pack](https://opengameart.org/content/swishes-sound-pack) | artisticdude | 2011-01-05 | 10 | FOSS RPG용 제작 | 확인 |
| [Footsteps](https://opengameart.org/content/footsteps-0) | GboxMikeFozzy | 2022-04-14 | 4 | 지하철에서 직접 녹음. "None at all, use freely" | 확인 · 청취 조건(§5) |
| [BOING!](https://opengameart.org/content/boing) | Aeva | 2022-07-17 | 1 | 신시사이저로 제작 | 확인 |
| [Short Loops Background Music Pack](https://opengameart.org/content/short-loops-background-music-pack) | hernandack | 2018-12-11 | 4 | "composed entirely by hernandack". itch.io에도 배포 | 확인 |
| [Music loop, strong, downtempo, seamless](https://opengameart.org/content/music-loop-strong-downtempo-seamless) | Nostromo | 2021-12-07 | 1 | "Public domain, use it anywhere … commercially or not" | 확인 |
| [Music loop variations](https://opengameart.org/content/music-loop-variations) | obscure music | 2014-04-29 | 6 | "Released under public domain" | 확인 |
| [music loops](https://opengameart.org/content/music-loops-0) | drakzlin | 2020-10-18 | 6 | 설명 최소("Simple music loops") | 확인 |
| [JRPG Trailer / Theme](https://opengameart.org/content/jrpg-trailer-theme) | SubspaceAudio(Juhani Junkala) | 2017-05-24 | 1 | 유료 "400 Indie Game Music Loops"(itch.io)에 포함된 곡 | **격리 후보** |
| [Dark Sci-Fi Audio Pack](https://opengameart.org/content/dark-sci-fi-audio-pack) | SRG774 | 2026-05-17 | 3 | 게임용 제작이라고만 적음. 제작 방법 미기재 | **격리 후보** |

**공통 라이선스 근거**: [CC0 1.0 법률 문서](https://creativecommons.org/publicdomain/zero/1.0/legalcode.en)(2026-12-01 확인)

- 저작권과 관련 권리를 포기하므로 상업 이용, 편집·가공, YouTube 수익화 영상과의 합성·게시, 재배포에 허락이 필요 없고 표기 의무도 없다.
- 단, §4가 남기는 한계가 있다.
  - "No trademark or patent rights held by Affirmer are waived"
  - "Affirmer offers the Work as-is and makes no representations or warranties of any kind"
  - "Affirmer disclaims responsibility for clearing rights of other persons that may apply to the Work"
- 따라서 **CC0는 업로더가 실제 권리자일 때만 유효하다.** 제3자 권리(샘플, 녹음에 섞인 음악·음성, 타인 작품 도용)는 CC0로 해소되지 않는다.

## 4. 격리 후보 (첫 영상에서 쓰지 않을 것을 권고)

| ID | 분류 | 게시물 | 사유 | 해제 조건 |
|---|---|---|---|---|
| `oga-6-1` | BGM | Dark Sci-Fi Audio Pack(`sector.ogg`) | 2026-05 게시. 계정 이력이 짧고(사용자 번호 155107, 프로필 게시물 소수) 제작 방법(직접 작곡·AI 생성 등)이 미기재. 실제 권리자 여부를 독립적으로 확인할 근거가 부족하다 | 업로더에게 제작 방법·권리 확인을 받거나 다른 음원으로 대체 |
| `oga-6-3` | BGM | 같음(`urgent.ogg`) | 같음 | 같음 |
| `oga-6-4` | BGM | 같음(`victory.ogg`) | 같음 | 같음 |
| `oga-jrpg-1` | BGM | JRPG Trailer / Theme | 권리 근거는 유효하다(작곡자 본인 계정의 CC0). 다만 같은 곡이 유료 음악 팩으로 널리 재배포되어 **제3자의 Content ID 오등록에 노출될 가능성**이 다른 음원보다 높다 | 비공개 업로드 사전 확인 등으로 Content ID 상태를 확인할 수 있을 때 |

- 격리 후보 4개는 모두 BGM이다. 제외해도 BGM 17개가 남는다. adventure, calm, comedy, curiosity, discovery, exploration, mystery, playful, retro, space, tension, wonder 태그는 유지된다.
- **`uplifting` 태그는 격리 후보에만 있다.** 제외하면 이 태그의 BGM이 없어진다. 이 분위기가 필요하면 다른 음원을 보강해야 한다.
- 라이브러리 파일과 `library.json`은 Codex 산출물이고 해시로 봉인돼 있어 수정하지 않았다. 격리를 적용하려면 새 `libraryId`의 라이브러리로 교체해야 한다([음원 가이드](../guides/AUDIO_LIBRARY_GUIDE.md)의 교체 규칙).

## 5. 사용 조건 (격리 후보가 아닌 음원)

1. **청취 확인**: 사람이 전곡을 듣지 않았다(Codex 보고서도 같음). 다음은 실제 환경 녹음이라 제3자 음악·음성이 섞였는지 들어 봐야 한다.
   - `oga-subway-1~4`(지하철 녹음)
   - `oga-7-32`(construction), `oga-7-33`(highway)
   - 혼입이 들리면 사용하지 않는다.
2. **Content ID**:
   - YouTube는 Content ID 참조 등록에 배타적 권리를 요구한다. 근거: [Qualify for Content ID](https://support.google.com/youtube/answer/1311402) "Copyright owners must have the exclusive rights to the material that's evaluated."
   - 따라서 CC0 음원은 정당하게 등록될 수 없다. 그러나 오등록 여부는 공개 수단으로 조회할 수 없다.
   - 청구가 들어오면 "Having all the necessary rights to the content in your video."를 근거로 이의 제기할 수 있다([Dispute a copyright claim](https://support.google.com/youtube/answer/2797454)). 이를 위해 게시물 스냅샷과 해시를 보관한다.
   - 업로드 전 저작권 검사(Checks) 절차를 설명하는 공식 페이지는 이번 조사에서 특정하지 못했다.
   - **결론: 160개 모두 Content ID 미등록을 확인하지 못했다.**
3. **수익화 정책**:
   - [채널 수익 창출 정책](https://support.google.com/youtube/answer/1311392)의 "reused content"는 저작권이나 허락과 무관하게 채널 전체에 적용된다.
   - 음원은 배경·효과로 쓰고 영상의 주된 가치는 원본 콘텐츠여야 한다. 음악만 모은 영상이나 음정·속도만 바꾼 곡은 허용되지 않는다.
4. **표기**: 법적 의무는 없다. Kenney는 "Credit … is not mandatory"라고 적었다. 출처 기록은 이 보고서와 `ASSET_METADATA.json`으로 유지한다.
5. **상표**: CC0는 상표를 포기하지 않는다. 음원 이름이나 팩 이름을 영상 제목·홍보에 쓰지 않는다.

## 6. 구축 자료와의 차이 (정정 권고, 비차단)

- Codex의 `ASSET_REPORT.md`는 합계 159개, 코미디 효과음 3개로 적고 있다. 실제 `library.json`은 160개, Comedy 4개다(`oga-boing-1`가 나중에 추가됨). 다음 라이브러리 갱신 때 보고서 수치를 맞추면 된다.
- 이전 라이브러리 `%USERPROFILE%\AI-Studio-Assets\audio`(`ifnova-audio-2026-12`, 159개)는 이번 검토 대상이 아니다. 회사 PC의 앱 설정은 이 라이브러리의 `audio-library.properties`(`audio-2026-12-company` 경로)를 쓴다.

## 7. 공급자 권리 검토

[공급자 권리 검토 보고서](V2-05_PROVIDER_RIGHTS_REVIEW.md)에 분리했다.

## 8. 추가 검토: 운영 라이브러리 `ifnova-audio-2026-12-ops`의 신규 음원 7개 (2026-12-01)

**대상**: `%USERPROFILE%\AI-Studio-Assets\audio-2026-12-ifnova`(157개)

- §4의 격리 후보 4개와 §5의 청취 대상 6개, 합계 10개를 빼고(`QUARANTINE.json`) 7개를 추가한 구성이다.
- 기존 150개는 원본 URL·파일명·WAV 해시·태그·범주가 이전 검토본과 같다.
- `SHA256SUMS.txt` 188개 일치. 신규 7개 WAV의 해시와 크기도 `library.json`과 일치한다.

**검증 방법**(§2와 같음):

1. 게시물 스냅샷과 현재 게시물을 대조했다(라이선스, 업로더).
2. 현재 배포 원본을 다시 내려받아, `originals/` 사본과 `originalSha256`, zip 멤버 해시와 대조했다. 7/7 일치.
3. 등록 WAV와 원본의 파형 상관을 확인했다. 7/7, 1.0.

| ID | 범주·태그 | 게시물(업로더, 게시일) | 게시물 라이선스 | 판정 |
|---|---|---|---|---|
| `oga-run-cloth` | FOLEY running·footsteps·cloth | [Footsteps Leather, Cloth, Armor](https://opengameart.org/node/6197)(HaelDB, 2011-12-02) | **OGA-BY 3.0** | **격리**: 아래 참조 |
| `oga-slip-ice` | COMEDY_SFX slip·ice·cartoon | [Various Sound Effects](https://opengameart.org/content/various-sound-effects-0)(Spring Spring, 2024-10-06) | CC0 | 확인 |
| `oga-fall-1` | FOLEY fall·falling | 같음 | CC0 | 확인 |
| `oga-boing-2` | COMEDY_SFX boing·spring·cartoon | 같음 | CC0 | 확인 |
| `oga-fireplace` | SFX fire·crackle·fireplace | [Fireplace Sound loop](https://opengameart.org/content/fireplace-sound-loop)(PagDev, 2021-03-13) | CC0 | 확인(청취 권장) |
| `oga-room-fridge` | AMBIENCE room·lab·laboratory·appliance·hum | [The Shop](https://opengameart.org/content/the-shop)(LEGIT Audio, 2020-11-01) | CC0(OGA 배포본에 한함) | **청취 전 보류** |
| `oga-banana-track` | BGM uplifting·upbeat·playful | [Banana Track](https://opengameart.org/content/banana-track)(skrjablin, 2017-05-10) | CC0 | 확인(Content ID 일반 주의) |

**`oga-run-cloth`: 라이선스 오기록 (격리, 필수 정정)**

- 게시물의 라이선스 필드는 스냅샷과 현재 페이지 모두 **OGA-BY 3.0**이다. CC0가 아니다.
- 그런데 `library.json`은 `rights.license`를 `CC0-1.0`, `attribution`을 `""`, `conditions`를 "CC0; attribution optional"로 기록했다.
- OGA-BY 3.0은 상업 이용과 편집을 허용하지만 **저작자 표시가 의무**다. 현재 기록대로 쓰면 표시 의무를 지키지 못한다.
- 앱은 `attribution`을 계보 기록에 남기지만, YouTube 게시 설명에 표시하는 절차는 아직 없다(V2-06 범위).
- **권고**: 이번 라이브러리에서 격리하고, 새 `libraryId`로 교체한다. 다시 쓰려면 다음이 필요하다.
  - 라이선스 `OGA-BY-3.0`, 표시 문구(예: "Footsteps by HaelDB (OpenGameArt), OGA-BY 3.0"), 증빙을 정정한다.
  - 게시 설명에 표시하는 절차를 확정한다.
- **영향**: 라이브러리에서 `running` 태그 음원이 이것 하나뿐이다. 격리하면 `running` 필수 큐는 `MEDIA_AUDIO_CRITICAL_MISSING`으로 대기한다. 이 상태는 안전하다(발송 0건).

**`oga-room-fridge`: 환경 녹음 (청취 전 보류)**

- 실제 편의점 음료 냉장고 드론 녹음이다. 게시물에 "authentic real-world ambiances"라고 적혀 있다.
- §5와 Codex의 `QUARANTINE.json` 기준("Environmental recording pending human review")을 똑같이 적용하면, 매장 음악이나 안내 방송이 섞였는지 사람이 들어 보기 전에는 쓰지 않는 것이 일관된다.
- 같은 소리가 유료 팩("The Shop")에 포함된 판매 음원이다. CC0는 OpenGameArt 배포본에만 적용된다고 게시물에 적혀 있는데, 이번 사본은 OpenGameArt 배포본이다.
- `lab`·`laboratory`·`room`·`hum` 태그는 이 음원 하나뿐이다. Codex 메모대로 실제 실험실 녹음이 아니므로 연출용 실내 소음으로만 쓴다.

**나머지 5개**:

- **Spring Spring 3개**: 작성자 본인의 "오래된 미완성 프로젝트 조각" 모음이다. 제작 방법은 적혀 있지 않다. 원본 해시 일치와 CC0 게시 외의 추가 근거는 없다.
  - `oga-boing-2`는 원본(약 0.72초) 뒤에 무음을 붙여 0.8초로 늘렸다. 그런데 `ASSET_METADATA.json`의 `processing`이 비어 있다. 메타데이터 보완을 권고한다(비차단).
- **`oga-fireplace`**: 장작 연소 루프다. 사람 목소리나 음악이 섞였는지 청취 확인을 권장한다(비차단).
- **`oga-banana-track`**: 작곡자 본인의 CC0 곡이다. 음악은 Content ID 오등록 위험이 효과음보다 높다(§5-2와 같은 일반 주의). 이 곡은 격리했던 BGM들이 빠지면서 사라졌던 `uplifting` 태그를 다시 채운다.

**결론**: 157개 중 CC0 근거가 확인된 것은 156개다.

- **필수 정정 1건**: `oga-run-cloth` 격리.
- **청취 전 보류 1건**: `oga-room-fridge`.
- Content ID 미등록과 제3자 권리는 이전과 같이 미확인이다.
- 라이브러리 파일은 Codex 산출물이라 수정하지 않았다.

**사용자 결정(2026-12-01)**:

- `oga-run-cloth`와 `oga-room-fridge`를 모두 격리한다. 운영용 음원 예상 수량은 **155개**다.
- 실제 운영 카탈로그 확정(새 `libraryId`, 해시·권리 기록, 격리 목록)은 Codex가 담당한다.
