# 캐릭터 라이브러리 등록·이전 가이드

2026-12-02 KST · 작성 Claude Code · §0은 구현 기준, 나머지 절은 이전 제안(PROPOSED)

## 0. 구현된 등록 방법 (v2-media-3)

- 설정은 `ai-studio.production.media.character-reference-root` 하나다. 이 폴더의 `references.json`만 읽는다(아래 §4의 `characters.json`은 읽지 않는다). 설정이 없으면 어떤 샷에도 캐릭터를 쓸 수 없다.
- **신규 요청의 기본은 NOVA 1.1**([nova-1.1-references.json](nova-1.1-references.json))이다. 앱은 `references.json`에 적힌 것만 신규 요청에 고정하므로 1.1 manifest를 `references.json`으로 설치한 PC에서만 1.1이 기본이 된다.
  - 폴더: `<character-reference-root>/nova/1.1/`
  - 파일 6개: `reference.jpg`(MULTI_VIEW), `front.png`, `front_three_quarter.png`, `side.png`, `back_three_quarter.png`, `back.png`
- NOVA 1.0([nova-1.0-references.json](nova-1.0-references.json))은 이전 버전 기록으로 남긴다. 1.0으로 만든 요청은 `nova/1.0/`의 파일을 계속 쓰므로 그 파일을 지우지 않는다. 1.1 파일의 해시는 1.0과 달라야 정상이다.
- **원본·등록 위치**(PC마다 같은 구조, 저장소 밖):

  | 구분 | 경로(환경변수) | 회사 PC 예 | 집 PC 예 |
  |---|---|---|---|
  | 사용자 원본(무수정 보관) | `%USERPROFILE%\AI-Studio-Assets\characters\nova\<버전>` | `C:\Users\PC-94\AI-Studio-Assets\characters\nova\1.0` | `C:\Users\rlead\AI-Studio-Assets\characters\nova\1.1` |
  | 등록본(`character-reference-root`) | `%USERPROFILE%\AI-Studio-UI-Test\characters` | `C:\Users\PC-94\AI-Studio-UI-Test\characters` | `C:\Users\rlead\AI-Studio-UI-Test\characters` |

  - 원본은 바이트 그대로 복사하고 다시 저장·편집·이름 변경하지 않는다. 원본과 등록본은 Git에 넣지 않는다.
  - 원본 파일 이름은 manifest와 다를 수 있다. 1.0 원본은 `front_three-quarter.png`, `back_three-quarter.png`(하이픈)이고 manifest는 밑줄이다. 그래서 등록은 이름이 아니라 **manifest의 SHA-256으로** 원본을 찾는다.
- **등록(1.0·1.1 공통)**: 저장소 루트에서 실행한다(PowerShell). `$version`만 바꾼다.
  - 원본 폴더에 manifest의 해시와 같은 파일이 하나라도 없으면 아무것도 복사하지 않고 멈춘다.
  - 등록본에 같은 이름의 파일이 이미 있으면 해시가 같을 때만 건너뛰고, 다르면 멈춘다(기존 버전 덮어쓰기 금지).
  - `references.json`은 **1.1일 때만** 설치한다. 1.0만 등록하면 기존 요청의 재현용으로만 쓰이고 신규 요청 기본은 바뀌지 않는다.

  ```powershell
  $version = '1.1'   # 또는 '1.0'
  $source  = Join-Path $env:USERPROFILE "AI-Studio-Assets\characters\nova\$version"
  $root    = Join-Path $env:USERPROFILE 'AI-Studio-UI-Test\characters'
  $manifest = "docs/guides/nova-$version-references.json"
  $refs = (Get-Content $manifest -Raw | ConvertFrom-Json).references
  $byHash = @{}
  Get-ChildItem -LiteralPath $source -File | ForEach-Object {
      $byHash[(Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLower()] = $_.FullName }
  foreach ($r in $refs) {
      if (-not $byHash.ContainsKey($r.sha256)) { throw "Missing or different: $($r.file)" }
      $dest = Join-Path $root $r.file
      if ((Test-Path -LiteralPath $dest) -and (Get-FileHash -LiteralPath $dest -Algorithm SHA256).Hash.ToLower() -ne $r.sha256) {
          throw "Registered file differs, not overwriting: $dest" }
  }
  New-Item -ItemType Directory -Force (Join-Path $root "nova\$version") | Out-Null
  foreach ($r in $refs) {
      $dest = Join-Path $root $r.file
      if (-not (Test-Path -LiteralPath $dest)) { Copy-Item -LiteralPath $byHash[$r.sha256] -Destination $dest } }
  foreach ($r in $refs) {   # 등록본 재확인
      if ((Get-FileHash -LiteralPath (Join-Path $root $r.file) -Algorithm SHA256).Hash.ToLower() -ne $r.sha256) { throw "Copy differs: $($r.file)" } }
  if ($version -eq '1.1') { Copy-Item $manifest (Join-Path $root 'references.json') }
  ```

  - 등록 현황(2026-12-03): 집 PC는 1.1(기본), 회사 PC는 1.0만 등록되어 있다(`references.json` 없음). 회사 PC에서 NOVA로 신규 제작하려면 1.1 원본을 옮긴 뒤 `$version = '1.1'`로 실행한다.

- 요청을 만들 때 모든 파일의 SHA-256을 확인하고 경로·해시·버전·방향을 요청에 고정한다. 파일이 없거나 다르면 요청을 거부한다(`PREREQUISITE_NOT_MET`, 파일명은 앱 로그).
- Worker의 SCENES 지시문에 고정된 참조 목록이 들어간다. 샷은 구도에 맞는 방향을 고르고, 같은 파일이 이미지와 영상 단계에 모두 전달된다.
- 프롬프트에 NOVA(노바)나 등록된 캐릭터를 쓰면서 그 샷의 `characters`에 없으면 명세를 차단한다(`SPEC_REFERENCE_MISSING`).
- 요청 상세의 "제작 명세·캐릭터 참조"에서 고정된 파일과 샷별 사용 파일을 확인한다. 이미지·클립의 계보(`lineage_json`)에도 같은 값이 남는다.

## 0.1 이전 제안

- 아래 절은 [V2-05B 설계 §9](../v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md#9-nova-v10-공식-캐릭터)의 운영 절차 제안이다. §0과 다르면 §0을 따른다.
- 형식은 [음원 라이브러리 가이드](AUDIO_LIBRARY_GUIDE.md)와 같은 원칙을 따른다: Git 밖 보관, 카탈로그, SHA-256, 권리 증빙.

## 1. 원칙

- **경로 설정**:
  - 앱은 설정 `ai-studio.production.media.character-library-root`(제안 이름) 하나로 라이브러리를 찾는다.
  - 값은 PC별 로컬 설정(환경변수 또는 Git에 넣지 않는 로컬 설정 파일)에 둔다. 저장소·코드에 PC 절대 경로를 넣지 않는다.
- **권한**: 폴더는 운영자만 쓸 수 있게 한다. Worker 실행 계정과 앱 실행 계정은 읽기만 한다.
- **버전**:
  - 등록한 버전 폴더의 파일은 **절대 수정하지 않는다.** 바뀌면 새 버전 폴더를 만든다.
  - 과거 요청은 자기 버전의 지문으로 재현된다.
- **이미지 원본**: 캐릭터 이미지를 다시 저장(재인코딩)하거나 편집·리사이즈하지 않는다. 그러면 SHA-256이 바뀐다. 파일을 그대로 복사한다.
- **Git 금지**: 캐릭터 원본 이미지는 Git에 넣지 않는다. 카탈로그 예시와 해시 목록만 문서에 남긴다.

## 2. 폴더 구성(제안)

```
<character-library-root>/            예: %USERPROFILE%\AI-Studio-Assets\characters
  characters.json                    카탈로그(schema 1)
  SHA256SUMS.txt                     전체 파일 해시 목록(이전·백업 검증용)
  nova/
    1.0/
      reference.png
      front.png
      front_three-quarter.png
      side.png
      back_three-quarter.png
      back.png
      evidence/
        source.md                    제작 경위, 원본 폴더, 사용 서비스
        license.md                   서비스별 이용 조건 확인 기록, 상업 이용 판단
```

`%USERPROFILE%\AI-Studio-Assets`는 기존 음원 라이브러리(`audio-2026-12-ifnova-r2`)가 있는 운영 자산 폴더와 같은 위치다.

## 3. NOVA v1.0 등록 대상(2026-12-02 확인값)

원본 위치(사용자 제공): `C:\Users\PC-94\Documents\Codex\2026-12-02\referenced-chatgpt-conversation-this-is-an\outputs`. 이 경로는 이 PC에서의 출처 기록이며 앱 설정이 아니다.

| 파일 | view | 해상도 | 바이트 | SHA-256 |
|---|---|---|---|---|
| reference.png | MULTI_VIEW | 1678×937 | 1611534 | ec145bb246670cfe945449bc31f0edd6a31b1c993c686682aabdb59a8559e841 |
| front.png | FRONT | 328×690 | 313270 | 01a8b94f266fc99cc7f6a714c276cd675aba97b762e534dedfd057382efebb51 |
| front_three-quarter.png | FRONT_THREE_QUARTER | 328×690 | 311631 | b6947a425b7ba801b4c9fa910f14cb49b4352f1c5078d9b7bf8e64885c566bcc |
| side.png | SIDE | 328×690 | 279453 | a88062a0582187e6f689bef8c4658206a46d7c6a808a27470f16e1ed7eb75714 |
| back_three-quarter.png | BACK_THREE_QUARTER | 328×690 | 291423 | 6e5b9f399c6bdce7984d2096d1c074a71caaa8b9bdf46081c5e89447e5a33b86 |
| back.png | BACK | 328×690 | 285352 | 8d23300e528c348e4c68f15557bbb9fcd363cadec321e593be59fed1785975e7 |

**결정 현황**([설계 §20](../v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md#20-사용자-결정-현황)):

- U2 해결(2026-12-02): 안테나는 공식 이미지대로 **둥근 발광 구**다. 가슴 별 배지는 유지한다. 이미지는 수정하지 않는다.
- U3 OPEN: 상업 이용 권리 증빙. 확인 전에는 NOVA 결과물을 공개 게시 가능으로 표시하지 않는다.

## 4. 카탈로그 예시(schema 1, 제안)

```json
{
  "schemaVersion": 1,
  "characters": [
    {
      "characterId": "nova",
      "characterName": "NOVA",
      "characterVersion": "1.0",
      "status": "APPROVED",
      "referenceImages": [
        {"view": "MULTI_VIEW", "path": "nova/1.0/reference.png", "sha256": "ec145bb2...e841", "width": 1678, "height": 937, "bytes": 1611534},
        {"view": "FRONT", "path": "nova/1.0/front.png", "sha256": "01a8b94f...bb51", "width": 328, "height": 690, "bytes": 313270}
      ],
      "appearanceDescription": "Chibi astronaut: round white helmet, glossy black visor, two glowing cyan oval eyes, no mouth and no nose, thin antenna topped with a round glowing orb, orange padded neck ring, white puffy spacesuit, small orange star badge on the chest, teal gloves and teal boots.",
      "styleDescription": "Soft 3D animated style, smooth materials, gentle studio lighting.",
      "mustKeep": ["helmet and visor shape", "cyan oval eyes", "orange neck ring", "orange chest star badge", "teal gloves and boots", "chibi proportions"],
      "mustNotGenerate": ["mouth", "nose", "lips", "teeth", "talking mouth", "lip sync", "logo", "text", "extra characters"],
      "expression": "Emotion only through eye shape and brightness, head tilt and body gesture.",
      "source": "evidence/source.md",
      "licenseEvidence": "evidence/license.md",
      "approvedBy": "<사용자>",
      "approvedAt": "<UTC>"
    }
  ]
}
```

- 실제 파일에는 해시를 생략 없이 64자로 적는다.
- 안테나 문구는 U2 결정에 따라 "round glowing orb"다(별 모양 아님).

## 5. 등록 절차(승인 뒤, 운영자가 실행)

1. 설계 승인을 확인한다. U3(권리 증빙)는 공개 게시 전까지 확정한다.
2. 버전 폴더를 만들고 원본 6개를 **그대로 복사**한다.

   ```powershell
   $root = "$env:USERPROFILE\AI-Studio-Assets\characters"
   $src  = "<원본 폴더>"
   New-Item -ItemType Directory -Force "$root\nova\1.0\evidence" | Out-Null
   Copy-Item -LiteralPath (Join-Path $src 'reference.png'), (Join-Path $src 'front.png'), (Join-Path $src 'front_three-quarter.png'), (Join-Path $src 'side.png'), (Join-Path $src 'back_three-quarter.png'), (Join-Path $src 'back.png') -Destination "$root\nova\1.0\"
   ```

3. 해시를 확인한다. 위 표와 모두 같아야 한다.

   ```powershell
   Get-ChildItem "$root\nova\1.0\*.png" | Get-FileHash -Algorithm SHA256 | Format-Table Hash, Path -AutoSize
   ```

4. `evidence/source.md`와 `evidence/license.md`를 작성하고, `characters.json`을 작성한다.
5. 전체 해시 목록을 만든다(이전·백업 검증용).

   ```powershell
   Get-ChildItem $root -Recurse -File | Where-Object Name -ne 'SHA256SUMS.txt' | ForEach-Object {
     $h = (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLower()
     "$h  $($_.FullName.Substring($root.Length + 1).Replace('\','/'))"
   } | Set-Content -Encoding utf8 "$root\SHA256SUMS.txt"
   ```

6. 폴더 권한을 운영자 쓰기, 앱·Worker 계정 읽기로 설정한다(기존 운영 폴더와 같은 ACL 절차).
7. 앱 로컬 설정에 `character-library-root`를 지정하고 앱의 카탈로그 검증 결과를 확인한다. 이 단계는 구현 뒤에 한다.

## 6. 여러 Windows PC 운영

- **원본 하나, 복사본 여럿**: 회사 PC 라이브러리를 기준본으로 삼는다. 다른 PC에는 폴더 전체를 복사한다. 경로가 달라도 되며, PC마다 로컬 설정만 바꾼다.
- **이전 방법**:
  - 압축 파일(zip)을 개인 저장소(외장 드라이브, 개인 클라우드)로 옮긴다. 회사 보안 정책이 허용하는 수단만 쓴다.
  - 압축을 풀면 해시를 검증한다.

   ```powershell
   $root = "<이 PC의 character-library-root>"
   $bad = Get-Content "$root\SHA256SUMS.txt" | ForEach-Object {
     $hash, $rel = $_ -split '  ', 2
     $p = Join-Path $root $rel
     if (-not (Test-Path -LiteralPath $p) -or (Get-FileHash -LiteralPath $p -Algorithm SHA256).Hash.ToLower() -ne $hash) { $rel }
   }
   if ($bad) { "MISMATCH: $bad" } else { "OK" }
   ```

- **동기화 도구 주의**: 양방향 동기화(클라우드 폴더 자동 동기화)는 실수로 수정한 파일이 기준본으로 퍼질 수 있다. 쓰지 않거나, 읽기 전용 단방향으로만 쓴다.
- **백업**: 새 버전을 등록할 때마다 라이브러리 전체 압축본과 `SHA256SUMS.txt`를 백업 위치에 날짜별로 보관한다. 복원하면 위 검증을 다시 실행한다.
- **불일치 시**:
  - 해시가 다르면 그 PC의 파일을 쓰지 않고, 기준본에서 다시 복사한다.
  - 앱도 로딩할 때 해시를 검증한다. 어긋나면 그 캐릭터를 선택할 수 없고, 동결된 요청은 보류된다.
- **새 버전 배포**: 기준본에 `nova/1.1/`을 추가하고 카탈로그와 `SHA256SUMS.txt`를 갱신한다. 그다음 모든 PC에 같은 압축본을 배포한다. 기존 `1.0` 폴더는 지우지 않는다(과거 요청 재현).

> **V2-05B 리뷰 대응(RV-09, 2026-12-02)**: 카탈로그 구현 전에 다음을 반영한다([설계 §29](../v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md#29-mediumlow-대응)).
> - 불변 카탈로그 manifest
> - 캐릭터→방향→파일·해시 순서
> - 요청당 참조 상한(제안: 캐릭터당 2, 전체 4)
> - 등록 원자성: 버전 폴더를 staging 이름으로 만들고 검증한 뒤 rename하고, 그다음 카탈로그를 갱신한다.
> - 이전 버전 복원용 접근 제어 백업
> - 누락·손상·접근 거절 시 발송 전 차단
> - C2PA는 출처 증거로만 보존하고, 권리 근거는 `license.md`에 별도로 기록한다.
