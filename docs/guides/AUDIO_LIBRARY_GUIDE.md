# 운영용 음원 라이브러리 등록 가이드

2026-12-01 KST · 기준 제품 `b85e58e`(`AudioLibrary`, `CueSheet`, `FixtureCatalog.Rights`) · 작성 Claude Code

이 가이드는 BGM·Foley·SFX 음원을 앱의 실제 렌더에 쓰기 위한 등록 형식과 절차다. 앱 설정 `ai-studio.production.media.audio-library-root`가 가리키는 폴더 하나가 라이브러리 하나다. 음원 파일과 증빙은 Git에 넣지 않는다.

## 1. 앱이 음원을 쓰는 방식

- RENDER 단계에서 SCENES의 소리 사건(범주, 검색 태그, 분위기, 우선순위)마다 라이브러리에서 결정적으로 하나를 고른다.
  - BGM·AMBIENCE는 범주만 맞으면 후보가 되고, 장면 길이에 맞춰 반복·절단된다.
  - 그 외 범주는 **태그가 하나 이상 겹쳐야** 후보가 된다. 길이는 400ms 이상이거나 `loopable=true`여야 한다.
  - 후보 중에서는 태그 일치 수 → 분위기 → 채널 최근 사용 회피 → id 순으로 고른다. 같은 영상 안에서는 같은 효과음을 중복 사용하지 않는다(BGM 제외).
- 맞는 음원이 없을 때:
  - 일반 사건은 생략된다.
  - **CRITICAL 사건은 검수 대기를 거쳐 `MEDIA_AUDIO_UNAVAILABLE`로 렌더가 차단된다.** 이때 TTS·이미지·영상 비용은 이미 쓰인 뒤다.
- 라이브러리를 읽을 때마다 파일 크기와 SHA-256을 다시 검증한다. 하나라도 형식·권리 조건을 어기면 라이브러리 전체가 거부된다(`MEDIA_AUDIO_UNAVAILABLE` 또는 `MEDIA_AUDIO_RIGHTS`).
- 최종 믹스는 48kHz 스테레오 AAC이고, 앱이 변환과 음량 정규화(−16 LUFS 목표)를 한다.

## 2. 폴더 구성

```
<audio-library-root>/
  library.json            ← 카탈로그(최대 1MB)
  bgm/curious-01.wav      ← 음원(WAV만, 개당 최대 16MB)
  sfx/boing-01.wav
  ...
```

- 경로는 `library.json` 기준 상대경로다. 소문자, 숫자, `_./-`만 쓰고 `.wav`로 끝나야 한다. `..`이나 심볼릭 링크는 쓸 수 없다.
- 권장 형식: PCM WAV, 48kHz, 16 또는 24비트(모노·스테레오 모두 가능).
- 폴더는 운영자만 쓸 수 있게 둔다(Worker 계정 쓰기 금지).

## 3. `library.json` 형식(schema 1)

```json
{
  "schemaVersion": 1,
  "libraryId": "ifnova-audio-2026-12",
  "sounds": [
    {
      "id": "sfx-boing-01",
      "category": "COMEDY_SFX",
      "tags": ["boing", "comedy", "bounce"],
      "mood": "playful",
      "durationMs": 820,
      "loopable": false,
      "file": "sfx/boing-01.wav",
      "sha256": "<64자리 소문자 hex>",
      "bytes": 157484,
      "sourceUrl": "https://<구매 또는 배포 페이지>",
      "editAllowed": true,
      "attribution": "<표기 문구 또는 빈 문자열>",
      "rights": {
        "source": "<구매처·제작자>",
        "provider": "<라이선스 제공자>",
        "license": "<라이선스명과 버전>",
        "evidenceRef": "<증빙 파일 경로 또는 주문 번호>",
        "verifiedBy": "<확인자>",
        "verifiedAt": "2026-12-05T09:00:00Z",
        "commercialUse": true,
        "publish": true,
        "redistribution": false,
        "conditions": "<표기 의무·사용 제한, 없으면 빈 문자열>"
      }
    }
  ]
}
```

| 필드 | 규칙 |
|---|---|
| `libraryId` | 소문자·숫자·`-`, 최대 64자. 음원을 바꾸면 새 id로 바꾸기를 권장한다(렌더 계보에 라이브러리 해시가 남는다) |
| `id` | 소문자·숫자·`-`, 1~32자, 중복 금지 |
| `category` | `BGM`, `FOLEY`, `SFX`, `AMBIENCE`, `COMEDY_SFX`, `TRANSITION_SFX` 중 하나(`SILENCE` 금지) |
| `tags` | 1~24개, 각각 소문자·숫자·`-` 1~32자. Worker SCENES의 `searchTags`와 겹쳐야 선택된다 |
| `mood` | 자유 문자열(선택). 분위기 일치 시 우선 |
| `durationMs` | 50~600,000 |
| `loopable` | 반복 재생 가능 여부. BGM·AMBIENCE는 true 권장 |
| `sha256`, `bytes` | 파일 실제 값과 정확히 일치. `bytes`는 45 이상 16MB 이하 |
| `sourceUrl` | `https://`로 시작, 512자 이하. 자체 제작이면 증빙 보관 위치의 https URL 또는 내부 문서 URL |
| `editAllowed` | **반드시 true**(절단·반복·음량 조정이 필수라서) |
| `attribution` | 필수 필드, 512자 이하(표기 의무가 없으면 빈 문자열) |
| `rights` | `source`·`provider`·`license`·`evidenceRef`·`verifiedBy`·`verifiedAt`(ISO-8601)는 비어 있으면 안 되고 각 512자 이하. **`commercialUse`와 `publish`는 반드시 true**, `conditions`는 필수(빈 문자열 허용). `redistribution`은 false여도 된다 |

## 4. 라이선스 증빙 형식

음원마다 다음을 Git 밖 증빙 폴더(예: `%USERPROFILE%\AI-Studio-Audio-Evidence\<id>\`)에 보관하고, 그 위치를 `evidenceRef`에 적는다.

1. 라이선스 원문 또는 해당 페이지의 PDF/스크린샷(확인 날짜가 보이게)
2. 구매 영수증·주문 번호, 또는 무료(CC0 등) 배포 페이지 사본
3. YouTube 수익화 영상에서 사용 가능하다는 조건 확인(상업 사용, 온라인 게시, 편집 허용)
4. 표기 의무가 있으면 정확한 표기 문구(`attribution`과 같게)
5. 자체 제작이면 제작자와 제작일, 사용한 도구·샘플의 권리

다음은 등록하지 않는다:

- 권리가 불분명한 음원(출처 불명 다운로드, "무료"라고만 적힌 사이트)
- 콘텐츠 ID 등록 음원 등 수익화 영상에서 문제가 될 수 있는 음원
- 개인 사용 전용 라이선스

## 5. 등록 절차

1. 음원을 확보해 WAV로 저장한다. 원본과 증빙은 별도 보관한다.
2. 파일 해시와 크기를 계산한다(PowerShell `Get-FileHash -Algorithm SHA256 <파일>`, `(Get-Item <파일>).Length`). 길이는 `ffprobe -v error -show_entries format=duration -of csv=p=0 <파일>`로 확인한다.
3. `library.json`에 항목을 추가한다. 태그는 IFNOVA 장면에서 자주 쓰일 단어(예: `impact`, `whoosh`, `pop`, `boing`, `rumble`, `space`, `lab`, `cartoon`)로 3~6개를 붙인다.
4. 확인자 1명 이상이 항목별 권리 필드와 증빙을 대조하고 `verifiedBy`·`verifiedAt`을 기록한다.
5. 무과금 검증을 한다. Claude·Codex가 지원할 수 있다.
   - 형식·해시·권리를 검사한다(앱의 `AudioLibrary` 규칙과 같음).
   - 기존 보호 렌더 테스트 방식으로 로컬 믹스를 확인한다.
6. 앱 설정 `audio-library-root`를 이 폴더로 지정한다. 운영 중에는 파일을 바꾸지 않는다. 바꾸면 이후 렌더가 해시 불일치로 차단된다. 교체는 새 폴더 또는 새 `libraryId`로 한다.

## 6. 첫 IFNOVA 영상 권장 최소 구성

| 범주 | 최소 수량 | 예시 태그 |
|---|---:|---|
| BGM | 3(분위기별: 호기심, 경쾌, 긴장) | `curious`, `bright`, `tension`, 모두 `loopable` |
| AMBIENCE | 2 | `space`, `lab`, `room` |
| SFX | 6 | `impact`, `flash`, `pop`, `rumble`, `zap`, `click` |
| COMEDY_SFX | 4 | `boing`, `slip`, `honk`, `comedy` |
| TRANSITION_SFX | 3 | `whoosh`, `swipe`, `rise` |
| FOLEY | 4 | `thud`, `step`, `glass`, `paper` |

SCENES의 CRITICAL 사건이 쓰는 태그가 라이브러리에 없으면 렌더가 멈춘다. 첫 영상에서는 Worker 검수 단계에서 CRITICAL 소리 사건의 태그가 이 목록과 맞는지 함께 확인한다.
