# V2-05C-RV · 로컬 구독 Worker와 최종 편집 감독 독립 리뷰

**CHANGES REQUIRED · CRITICAL 0 / HIGH 7 / MEDIUM 3 / LOW 0**
2026-12-02 KST · V2-05C 상태 PROPOSED · 사용자 승인 별도

## 기준과 범위

- `Hjinsu/ai-studio`, 원격 `docs/v2-05c-edit-director-extension` HEAD `a294a5e8f196169768063b94d3d6fa95e9d695a6`. 비교 기준 `21219830b72b48ac920e527d1fa103ef2e5e5711`. diff는 V2-05C 설계 한 파일이다. 이하 ‘설계’는 `docs/v2/V2-05C_LOCAL_WORKER_AND_EDIT_DIRECTOR_DESIGN.md`다.
- AGENTS/CLAUDE/협업 지침, DECISIONS·STATE·TASKS, V2-05B 본문 및 최근 R3 대응, ADR-083, T02_BUDGET_LEDGER, V2-04_COMMON_CONTRACT, V2-05 승인 제품 Worker/영상 계약, 음원 카탈로그 정정 보고서와 정적 코드·SQL을 대조했다. V2-05B `2121983`은 이 브랜치의 부모이며 PROPOSED다. 이 리뷰는 V2-05B 승인이나 4차 리뷰를 대신하지 않는다.
- 아래 결함은 정적 검토로 식별했다. 실제 실행, 장애 또는 계정 변경을 재현한 결과는 없다.

## 발견 사항

### C-RV-01 · HIGH · L2 실행 권한·재시작 계약 부재

- **근거:** 설계 108–117, 181–190, 277–281, 592–603, 647. `WorkerCommandRunner`, `UserWorkerFlow`, `AiStudioApplication.workerCli`. 현재 JAR은 사용자가 지정한 요청에서 단계 하나를 실행하고 종료한다. L2는 신규 기능이다. §3은 L2 별도 승인을 요구하지만 MVP 표는 L1과 유료 시험만으로 최초 자동 제작을 연다.
- **시나리오·영향:** 이전 단건 시험 뒤 백엔드 재기동 또는 새 요청 감지 시 승인된 실행 범위를 복원할 정보가 없다. 주기 조회가 실행 권한으로 오인되거나 L1 승인으로 L2가 활성화될 수 있다.
- **수정:** 서버 측 사용자 시작 증거, 요청 범위 L1 1회 승인과 명시적인 L2 승인, 중단/철회/재시작 검증, 역할·단계·승인 정책 allowlist를 계약화한다. L2는 기존 사람 판단과 유료 승인에서 HOLD하고 그 외 단계에서 프롬프트·이동 자동화를 수행한다. 요청 생성·예약·다음 영상 시작은 L2 서비스의 권한에서 제외한다. 승인 정보를 읽을 수 없으면 OFF. MVP 순서에 별도 L2 합격/승인 행을 넣는다. **자동 실행 통합 전 필수.** 승인·철회·재기동·L3 거부를 fake로 검증한다.

### C-RV-02 · HIGH · 같은 계정의 자식 프로세스 권한과 DB 경계

- **근거:** 설계 150–166, 206–245, 431–435. `WindowsJobProcess.java:101–134`는 Job 종료/3GiB 메모리 한도와 부모 환경 상속, NUL 입력을 사용한다. `AiStudioApplication.workerCli`는 web·executor 시작을 끄지만 전체 앱 컨텍스트 기반이다. 기존 DB 세션은 backend 트랜잭션이다.
- **시나리오·영향:** 작업 디렉터리, `Read` 도구 허용, 환경 변수 삭제만으로 같은 일반 사용자 토큰의 다른 파일·설정·인증 접근이 차단되지 않는다. 잘못된 링크·Hook·MCP·사용자 설정 또는 자식으로 원본·DB 설정 접근, 비밀 노출이나 운영 데이터 변경이 가능하다. Job Object는 생명주기 제어다. 별도 DB 계정도 CLI가 읽을 수 있는 DB 비밀번호 파일의 보안을 대신하지 못한다.
- **수정:** D-2 인증 루프백 WorkerPorts를 기본으로 고정한다. 같은 JAR 포장은 가능하되 Worker의 전용 bootstrap은 datasource·Flyway·유료 Provider·웹 관리자·생산 scheduler 빈을 로드하지 않도록 분리한다. 루프백 바인딩에 더해 짧은 수명의 역할/요청/lease 한정 권한, 서버 소유 전이, 재생 방어를 적용한다. 자식에 broker 토큰·DB·Provider 비밀을 전달하지 않는다. D-1은 단순 테이블 쓰기 GRANT로 요청/행 한정을 구현하기 어렵다. 제한 프로시저와 권한 부정 테스트를 입증할 때만 검토하며 기존 앱 DB 계정 공유는 부적합하다.
- **Windows 대안:** 도구 0개와 stdin/검증된 공식 이미지 입력 경로를 우선한다. 읽기 도구가 필요하면 같은 계정 안에서 검증 가능한 제한 토큰/샌드박스와 승인된 인증 접근 범위를 검토한다. 파일 사본·reparse point 거부·열린 핸들 기반 실제 경로 확인, 프로세스 트리 종료 후 claim, 네트워크 범위·Hook/MCP 차단을 시험한다. 읽기/쓰기 제한이 강제되지 않는 단계는 L1/L2에서 차단한다. **통합 권한 계약과 실제 활성화 전 필수.** [Microsoft 제한 토큰](https://learn.microsoft.com/en-us/windows/win32/secauthz/restricted-tokens)

### C-RV-03 · HIGH · 구독 인증과 추가 크레딧 보호의 유효기간 미정

- **근거:** 설계 75–117, 206–222, 261–265, 558–568, D3. Claude 비대화형과 Codex exec는 공식 기능이다. Claude --bare는 일반 구독 로그인을 사용하지 않는다는 문서상 제약이 있고, 향후 기본 동작 변화가 설계에 반영돼 있다. Codex의 포함량 이후 크레딧 소비와 자동 충전은 다른 동작이다. 자동 충전 OFF여도 기존 공유 크레딧은 소비될 수 있다. 로컬 버전/로그인 행은 Claude 보고이며 독립 실제 실행 성공을 입증하지 않는다.
- **시나리오·영향:** 제작 세션 시작 후 계정 전환·크레딧 추가·다른 클라이언트의 사용·충전 설정 변경·CLI 교체가 발생할 수 있다. 계정 상태의 원자적 조회/잠금 기능이 확인되지 않아 사람 확인으로 ‘제로 추가 과금’을 강제할 수 없다. 기술 문서의 명령 지원만으로 개인 플랜의 L1/L2 적합성을 확정하기도 어렵다.
- **수정:** 계정/플랜·CLI 정확한 바이너리와 실행 인자·인증 방법에 묶인 짧은 확인 유효기간, 만료/계정·설정·버전/모드 변경·재시작 시 무효화, 실행 직전 재검사를 명시한다. Claude 추가 사용 OFF, Codex 크레딧 0 및 자동 충전 OFF, 키·helper·대체 공급자 우선순위 검증을 모두 적용한다. --bare 변경 시 공식 구독 경로가 불명하면 중단한다. 미지원 과금 조회를 추측하거나 약관을 우회하지 않는다. 이 수준에서도 동시 변경 위험이 남는다. **추가 과금 차단이 사용자 요구이므로 강제 방법/허용 조건이 확인될 때까지 실제 L1/L2 차단.** fake 계약 시험은 가능하다. [Claude 비대화형](https://code.claude.com/docs/en/headless) · [Claude 인증](https://code.claude.com/docs/en/authentication) · [Anthropic 개인 약관](https://www.anthropic.com/legal/consumer-terms) · [Codex 비대화형](https://learn.chatgpt.com/docs/non-interactive-mode) · [OpenAI 개인 약관](https://openai.com/policies/terms-of-use/) · [Codex 크레딧](https://help.openai.com/en/articles/12642688-using-credits-for-flexible-usage-in-chatgpt-plus-pro)

### C-RV-04 · HIGH · 환경 ID 복제 및 사전검사와 유료 허가의 간격

- **근거:** 설계 57–71. `DatabaseGuardConfiguration.java:35–54`의 Flyway 경로는 SELECT DATABASE와 설정 연결을 확인한다. application-local/prod/docker 모두 `ai_studio`다. 환경 일치 검사와 최종 발송을 묶는 제품 구현은 없다.
- **시나리오·영향:** 개발 PC에 운영 DB 사본과 설정을 복사하면 DB 환경과 설치 ID 둘 다 일치한다. 다른 실행 경로가 세션 사전검사를 건너뛰거나, 검증 뒤 설정·연결 대상이 바뀌면 자동 실행이나 유료 허가가 열린다.
- **수정:** DB 식별에 더해 운영 PC에 별도 프로비저닝한 복제되지 않는 운영 활성화 권한을 요구한다. 실제 예약·허가를 처리하는 연결, 현재 실행 모드 및 DB 설치 ID를 서버 권한 경계에서 대조한다. DB/설정 사본에 유료 자격·활성화 권한을 포함하지 않는다. 복원은 오프라인/유료 OFF → 개발 식별값·개발 계정·경로 재발급 → 차단 상태 확인 순서로 정의한다. 일부만 복제, 두 값 모두 복제, 재연결/환경 불일치, 운영 두 인스턴스를 검증한다. **실제 모드 통합 전 필수.**

### C-RV-05 · HIGH · 교환 시도·품질·시스템 실패와 CLI 단일 실행의 영속 상태

- **근거:** 설계 183–204·249–275. `ProductionExecutor.java:213–244`가 lease와 step 시도를 얻고 V9 `ck_ps_attempts`는 0~3, V14 `trg_pwe_insert` 및 V15 결과 소유권 트리거는 같은 attempt와 epoch에 의존한다. `ManualWorkerExchange`는 채택 갱신/해시 및 lease 확인을 한다.
- **시나리오·영향:** worker 재시작 후 DB claim과 자식 실행 사이에서 종료되거나 자식이 살아 있는 동안 lease가 만료되면 새 CLI가 시작될 수 있다. 과거 결과 채택 거부는 구독 사용량 재소비를 막지 않는다. 상대 시도를 차감/재사용하면 stale 파일·트리거와 충돌한다. 표는 시작 후 인증/한도와 결과 누락을 안전하게 구분할 실패 분류·CAS를 정의하지 않는다.
- **수정:** 교환/실행 번호는 증가·불변으로 두고 품질 수정과 장애 재시도 카운터를 따로 원자 갱신한다. DB/파일 공개, 시작 의도·자식 종료 확인, 결과 출판과 채택의 재시작 상태를 정의한다. 같은 PC에서 종료 확인 전 새 자식 금지, 새 lease의 재생/구 결과 차단, 결과 채택 1회의 별도 보장을 테스트한다. 사전 인증/버전/한도는 모델 실행 없이 보류. 실행 후 인증/한도는 증빙할 수 있는 경우에만 품질 예산 비소모, 각각 운영 재시도 상한 적용. 시작 실패·강제 종료·timeout·결과 없음/손상·스키마/의미 실패는 횟수와 사람 보류를 명시하고, 대본·EditPlan 품질 탈락은 별도 카운터로 처리한다. 소비된 구독 사용량은 되돌리지 않는다. **MVP-1 자동화 전 필수.** 구 요청과 V14/V15 트리거 호환을 새 migration으로 테스트한다.

### C-RV-06 · HIGH · RENDER 하위 편집 교환과 판정 채택 계약 불완전

- **근거:** 설계 148·181–190·441–493. 기존 `WorkerEnvelopes`, `ManualWorkerExchange.apply`, `WorkerStageAdoption`, `ExecutionMapper` 및 V14/V15는 DISCOVER/RESEARCH/SCRIPT/SCENES와 구 제품 payload·stage 소유권에 묶인다. 기존 Codex는 초안과 같은 형식의 최종 payload를 제출하며 V2-05B의 `script-verdict-1`은 별개다.
- **시나리오·영향:** 편집 대기 중 상위 RENDER가 기존 재시도에서 RUNNING으로 돌아가거나 worker apply가 상위 단계를 성공 처리해 QC를 조기에 열 수 있다. 렌더 재시도 때 편집 호출을 다시 수행하거나 Script verdict를 기존 결과 교환으로 잘못 채택할 수 있다.
- **수정:** 봉투 1 아래 교환 종류·역할별 payload, 1/2 파일 검증과 수정 루프를 각각 고정한다. 승인 대본·클립·PCM·MotionEvent·정책/지침·권리 해시까지 포함한 서버 계산 입력으로 RENDER 하위 EDIT_REQUIRED→CLAIMED→VALIDATED/APPLIED 또는 HOLD를 저장한다. EditPlan 적용은 렌더 준비 조건이고 RENDER 완료는 검증된 파일의 저장 후다. 같은 입력의 승인 EditPlan을 렌더 재시도에서 재사용하며 다른 revision은 격리한다. 필수 편집 실패를 BASIC_COMPOSITE 검토용으로만 노출한다. Migration 범위에는 V15 소유권과 새 pipeline/프로필의 롤백 차단, 정산·이전 기록 보존을 포함한다. **SCRIPT 자동 심사 및 MVP-2 채택 구현 전 필수.**

### C-RV-07 · HIGH · EditPlan 전환 변경과 Foley 타임라인의 충돌

- **근거:** 설계 453–478, V2-05B §26-0·26-2. 동결 `shotPlanHash`에는 절대 샷 경계와 전환으로 인한 필요 프레임이 연관된다. V2-05C는 전환 길이를 편집 모델에 다시 선택하게 하며 사건 공식은 좌측 overlap을 빼지 않는다.
- **시나리오·영향:** 전환이 0→9프레임이면 앞 샷 +5, 뒤 샷 +4가 필요하다. nominal shot start가 프레임 150이고 뒤 샷 사용 구간이 146부터 겹친다면 원본 첫 사건은 146에 보이는데 식은 150을 반환한다. 필요 프레임 증가를 무시하면 클립 부족 또는 화면과 Foley 불일치가 발생한다. 음원의 사용 시작을 잘랐을 때도 원본 충격 오프셋을 그대로 빼면 소리가 어긋난다.
- **수정:** 초기 EditPlan의 전환 길이·배분을 동결하고 허용된 프리셋과 소스 구간만 선택하게 한다. 길이 변경은 승인된 재명세 및 비용 게이트로 보낸다. 결정적 렌더 타임라인에서 trim→겹침→최종 프레임 매핑 및 보이는 사건/믹스 정책을 계산한다. 음원 배치는 사용 구간 기준 `충격 샘플 − 오디오 trim 시작 샘플`을 적용한다. 음수·구간 밖·반복·가려진 행동은 명시적으로 생략/검토하고 시각 추정치를 실측으로 표시하지 않는다. **MVP-2 계획·렌더 구현 전 필수.** 홀수 overlap, 양쪽 전환, 제거된 행동 및 오디오 충격 trim 검증을 추가한다.

### C-RV-08 · MEDIUM · Foley 분류와 검수 정확도·비용 분리

- **근거:** 설계 311–392·558–568. 기존 `MotionProbe`는 움직임 시점, `CueSheet`는 배치를 지원한다. 움직임 최대점은 재질이나 충돌의 실제 시각을 확정하지 않는다.
- **영향·수정:** 공동 Vision 호출은 PASS와 MotionEvent의 오류를 분리해 검증하고, 둘 중 하나가 실패할 때 기존 QC를 희석하지 않는다. 별도 분석은 새로운 승인 SKU/예약·필수 QC 예산을 지킨다. 이벤트 출처/클립 해시/프레임 좌표와 `sound-features-1` 자체 해시를 EditPlan 계보에 동결한다. 후보 재질 불일치 또는 충격 위치 불명에서 정밀 배치를 금지하고 중요도에 따라 생략/사람 HOLD. 고정 평가 표본과 탐색 표본을 분리하고 이벤트 짝짓기·허용창·사람 불일치 처리법을 정의한다. 두 명의 프레임 표기와 사람 청취는 실현 가능하나 실제 정확도·비용은 미검증이다. **W6 품질 인수 전 필요**, MVP-1 기존 Foley 보존.

### C-RV-09 · MEDIUM · 1회 인코딩의 전체 경로와 scratch 검증

- **근거:** 설계 504–534, `RealBundles.java:177`, `RealComposer.java:62·107·120·160–165`, `RealQc.java:67–73`, V2-04 공통 계약. 실제 RealComposer는 샷과 결합에서 두 번 H.264를 쓰고 최종 mux는 영상 복사한다. 별도 소스 정규화에도 H.264가 있어 대상 경로에서 그 산출물이 사용되는지 세어야 한다.
- **영향·수정:** “최종 합성 단계 1회”와 “Provider 소스부터 최종본까지 로컬 손실 인코딩 1회”를 구분한다. 무손실 중간본/단일 그래프/기준본을 입력 hash 기준으로 비교한다. 승인 scratch 예약·용량 하한과 3GiB Job, Windows 파일 잠금/정리/재시작, 30fps·색 범위, 실제 AAC 디코드의 음량/피크 및 sync를 측정한다. 허용 범위 **−18~−14 LUFS, ≤−1dBTP**, 목표 **−16 LUFS/−1.5dBTP**는 유지하고 IFNOVA 번인·텍스트·립싱크를 차단한다. **인코딩 변경 인수 전 필요**, MVP-1 독립.

### C-RV-10 · MEDIUM · 지침 전달 증거와 실행·준수 증거 분리

- **근거:** 설계 396–435. 원본 Git 객체로 `iamaanahmad/agents-video-editing-skills` `981466bde5d5044d08cb5af391770bfd16f9c4e4`의 audio-mixing·video-qa 두 blob과 `agenticluke/claude-skill-video-editing-plus` `51d66619b38ee8bde53f222a50afb29e4a4d1014`의 `skill/SKILL.md` blob이 설계와 일치함을 확인했다. 원본에는 각 LICENSE/NOTICE.md 또는 UPSTREAM_LICENSE 파일이 있다. 원본은 더킹·점검·EDL 원칙이며 AI Studio용 행동 Foley와 동결 EditPlan 실행기는 제공하지 않는다.
- **영향·수정:** full SHA·실제 경로·출처별 고지·추출 해시를 manifest에 남기고 도구 호출·스크립트·-14 LUFS 예제·자막 등을 실행 지침으로 편입하지 않는다. 콘텐츠·모델 출력·파일 메타데이터는 데이터로 처리하고 사용자가 승인한 프롬프트/정책을 우선한다. 실제 자식에게 건넨 바이트 해시와 결정적 renderer/QC의 준수 검증을 각각 기록한다. 해시만으로 모델이 영상을 보았거나 지침을 따른 사실을 입증하지 못한다. Claude 프레임 입력이 권한 시험 또는 지원 확인을 통과하지 못하면 해당 L1/MVP-2 기능은 보류한다. [iamaanahmad 원본](https://github.com/iamaanahmad/agents-video-editing-skills/tree/981466bde5d5044d08cb5af391770bfd16f9c4e4) · [agenticluke 원본](https://github.com/agenticluke/claude-skill-video-editing-plus/tree/51d66619b38ee8bde53f222a50afb29e4a4d1014)

## 재사용, 비용 및 품질 증거

| 구분 | 검증 결과 |
|---|---|
| 변경 없이 재사용 | 요청/초안/결과 폴더, 정규 JSON과 해시, WorkerExchangeFiles의 임시 파일·하드링크 공개/덮어쓰기 차단, 단일 요청 lease와 결과 채택, 기존 cue·MotionProbe·오디오 사전 검사·믹서·QC. 폴더 이벤트는 조회 신호로만 사용한다. |
| 수정 필요 | 새 요청 유형의 envelope 검증/역할 분리와 RENDER 하위 저장, epoch fencing, 배포 및 rollback, Job Object의 명시 환경·stdin/출력 한도. 현재 same JAR 구 CLI의 one-shot 초기화/종료는 지속 Worker 런타임이 아니다. |
| 신규 및 승인 대상 | L0 runner, 영속 L1/L2 gate와 broker, 인증·크레딧 및 Windows 효과 시험, 환경 binding, 교환/시도 migration, MotionEvent·EditPlan. ADR-083의 API 기반 제안을 로컬 구독 기본으로 사용자 승인 후 명시 보완한다. 자동 단계 진행은 기존 사람 승인/U8·U21 해제가 아니다. |
| 비용 계약 | 구독 Worker에 가상 API 비용을 적지 않는다. 별도 계정 크레딧 소비·구독료·중복 실행 지표를 표시한다. T02 요청·SYSTEM DAY/MONTH, 허가·UNKNOWN·증거·정산, V2-04 최초 24시간 및 receipt를 유지한다. 추가 Vision이 있으면 예약·필수 QC 비용 보호를 적용한다. 편집/렌더/전달 실패가 기존 유료 이미지·영상·TTS를 재생성하지 않도록 동일 hash 자산 재사용과 실패 경계를 테스트한다. U16a~d 차단 유지. ‘비용 영향 없음’은 기존 계약을 변경하지 않는 방향이며 Vision 비용이 없다는 뜻으로 해석할 수 없다. |
| 음원 실측 | 로컬 `ifnova-audio-2026-12-ops-r2`, manifest SHA-256 `16aba4f74b9072755caffe12b8b89195308791eb8154cd8f8c8bd9123c4bae29`. BGM 18 / Foley 42 / SFX 63 / 환경음 16 / 코미디 6 / 전환음 10. **155/155 크기·SHA-256 일치.** CC0 기록과 실제 라이선스/제3자 권리·Content ID, 청취 품질, 태그와 충격 샘플 정확도는 다른 검증이다. 실제 파일 확인을 라이선스나 품질 합격으로 간주하지 않는다. |

대본 중심, 가변 실측 TTS, Nano Banana·무음 Wan, IFNOVA 영상 내 자막 미사용(별도 SRT 가능), 수동 게시·AI Studio 비용 확인·Drive 전달 방향은 유지된다. 3,000원은 운영 후보이며 제작 가능 길이를 확정하지 않았다. 기존 승인 자산·회계 증거·게시 기록을 유지하고 음원/편집만 바뀌면 믹스·렌더·QC·패키지부터 새로 계산한다.

## D1~D6 추천과 단계별 착수 판단

| 결정 | 권고 및 사용자 승인 범위 |
|---|---|
| D1 | 사용자 시작 후 L2 자동 진행 목표 유지. 승인된 L1 결과 후 L2를 별도로 승인한다. 기존 사람 승인·유료 게이트 유지. L3 권한은 범위 밖. |
| D2 | D-2 전용 bootstrap과 인증 루프백. Worker DB 직접 권한 0. 서버만 lease·정책·승인·비용·타 요청 전이를 관리한다. |
| D3 | 계정·실행 환경에 묶인 유효기간 및 무효화 요건을 운영 정책으로 승인한다. 현시점에서 확인되지 않은 원자적 ‘추가 과금 0’ 보장은 주장할 수 없다. |
| D4 | 실제 권리 확인 영상·음원으로 측정 후 허용 오차·합격률 승인. 공동 Vision 품질과 Foley 별도 채점. |
| D5 | 품질별·시스템 장애별 상한과 미확인 종료 처리, 기존 계약/마이그레이션 승인. 자동 무한 반복 금지. |
| D6 | 문의 초안 유지. 실제 발송은 사용자 결정. |

- **설계 승인**은 HIGH 7건 수정과 V2-05B 핵심 계약 승인 뒤 재판정한다. **독립 L0 fake CLI**는 운영 DB·모델·유료 키·실제 신청에 연결하지 않는 격리 시험으로 별도 작업 배정/승인 후 가능하다. W1/W2 실증을 기다릴 필요가 없다. **MVP-1 핵심 fake 통합**은 V2-05B 구현과 C-RV-01·02·04·05·06의 해당 계약을 선행한다. 기존 CueSheet와 MotionProbe를 보존한다.
- **L1**은 공식 실행/이용 조건·실제 권한·추가 과금 제어 검증과 단건 승인 후다. **L2**는 L1 통과 후 승인된 사용자 요청 범위의 자동 진행과 재시작/보류 시험을 별도 승인한다. **유료 Provider 시험**은 T02·V2-04·V2-05B와 실제 SKU·권리·상한 승인에 따르고 L1 승인을 전용하지 않는다.
- **MVP-2**의 독립 시간 매핑 fixture는 별도 승인 가능하다. 제품의 행동 Foley·편집 감독은 MVP-1 기반과 HIGH 편집 계약, W6 청취/정확도 검증이 필요하다. Drive 증분 전달, 예약 제작은 MVP-1 선행에서 제외한다. 실제 운영과 공개는 운영 PC 권한, 최종 사람 확인·제작 revision 권리, 사용자 직접 게시, 필요한 클라우드 전달 검증 후다.

## 수행 내역과 다음 담당

정확한 Git 참조, diff, 핵심 제품 코드·스키마·기존 테스트 경로, Git 객체 기반 외부 원본, 공개 공급자 문서, 로컬 음원 크기/해시를 읽기 전용으로 확인했다. 제품 테스트·CI, 실제 CLI 실행/계정 설정 조회, 음원 청취·다운로드, 운영 DB, migration, 유료 호출, Skill 설치, Drive·Windows 변경은 미실행이다. DB migration 적용 상태는 조회하지 않았다. 분리 worktree의 `review/v2-05c-codex`에서 이 보고서 한 파일만 작성했다. 다음 작업은 Claude가 HIGH 계약을 수정하고 설계 재검토를 요청하는 것이다.
