# AI Studio — 작업 배정표

## CHANNEL-PRODUCTION-ENGINE · 채널별 무언극 제작

- **IMPLEMENTED** · Codex, feat/channel-production-engine, 8fd7fd3 기반. 채널 설정·요청 동결, 무언극 Worker와 fal 검증, 모의 MYBOX 종단 시험과 내레이션 회귀, PR #43 CI 및 독립 리뷰. 운영 DB와 유료 호출 제외.

## V2-05C · 집 PC Windows 표준화

- **IMPLEMENTED** · PR #15 제품 기준 설치, 집 PC V18 논리 백업·복원 및 V26 migration, 서비스 스모크, 자산·Foley 자료 이전, worktree 20개 백업.
- **IMPLEMENTED** · Windows DACL·웹 세션 수정, 관리자 인증과 집 PC 예산 적용, 기존 환율 유효기간 반영, 3종 API 키 비과금 인증. 사용자 승인으로 worktree 18개 삭제.
- **DONE** · 집 PC Worker DPAPI, 기동 확인, 보호 FFmpeg 검증 및 Java Properties 경로 수정. 이 항목의 완료는 집 PC 운영 확인 범위다.
- **IN PROGRESS** · 활성 Codex 작업 공간과 그 공통 Git 메타데이터를 가진 worktree 2개는 경로 사용 종료 후 정리. Foley는 원본 메타데이터 기반 검증과 부족 분류 보충을 진행한다.
- **BLOCKED** · 최초 실제 제작. Foley 청취와 준비 증거, 구독 자동 실행 조건, L1/L2, 공급자 실제 생성·청구 증거, REAL·지출 승인이 필요하다.
- **PROPOSED** · 재시도 및 원격 검증을 포함한 MYBOX 자동 전달. 공식 PAT 계약 확인과 합성 MP4 준비 완료. 최종 승인 기록 설계와 MYBOX 실계정 시험이 남았다.

## 현재 우선 작업 · Windows 표준화

- **IMPLEMENTED** · 회사 `C:/AI-Studio` 이전 및 스모크, 원본과 worktree 보존, 집 PC 설치 번들 제공.
- **BLOCKED** · 실제 제작. 회사 시험 관리자 로그인, IFNOVA 전략 2, 쇼츠당 3,000원 정책, 예약 환율 등록 완료. 시스템 일간·월간 한도, 환율 유효기간, Foley 특징, Drive, 모델 권한·요율·청구, 구독·Vision 및 실행 승인이 남았다.
- 아래 과거 표의 Windows 정리 일정 및 NOVA 버전은 현재 상태로 대체한다. NOVA 1.0과 3,000원 상한 사용. Linux 이전 V2-06 취소.

> 사용자 승인 후 사용. 현재 실제 Git 상태와 배정 여부를 확인하여 갱신한다. 단계별 공식 진행 상태는 STATE.md, 설계 결정은 DECISIONS.md를 기준으로 한다.

## 상태 정의

`TODO` 대기 · `IN_PROGRESS` 작업 중 · `BLOCKED` 중단/승인 대기 · `IMPLEMENTED` 구현 완료/검증 대기 · `REVIEW` 검토 중 · `DONE` 최종 승인 완료.

## v2 현재 배정

| ID | 담당 | 상태 | 범위와 선행 조건 |
|---|---|---|---|
| V2-00 | Codex | DONE · 사용자 승인 | v2 문서 전용 기준선. 분기 원점 `dab7013c4557ba87d4440dfc86417344bb2c4e1d`. [검토](docs/v2/V2-00_REPOSITORY_REVIEW.md) |
| V2-01 | Claude Code 실행 / Codex 비용·공통 계약 | DONE · 사용자 최종 승인 | FAKE 11단계와 비용 안전성 검증, 설계·실행기·비용 독립 리뷰 완료. [PR #4](https://github.com/Hjinsu/ai-studio/pull/4)로 v2/integration 병합. [종료 기록](STATE.md#v2-01--최종-승인-및-종료) |
| V2-02 | Claude Code 생성·평가·선정·UI / Codex 저장·계약·비용·검증 | DONE · 사용자 최종 승인 | 독립 재검토 APPROVE 및 HOLD 해소. [PR #5](https://github.com/Hjinsu/ai-studio/pull/5)로 v2/integration 병합. [종료 기록](STATE.md#v2-02--최종-승인-및-종료-2026-11-26-kst-done) |
| V2-03 | Claude Code 제품 / Codex 공통·안전성·결합·F05 | DONE · 사용자 최종 승인 | [PR #6](https://github.com/Hjinsu/ai-studio/pull/6)을 `v2/integration`에 `0aa11d0`으로 병합했다. [종료 및 비차단 후속](STATE.md#v2-03--최종-승인-및-종료-2026-11-27-kst-done) |
| V2-04-COMMON | Codex | DONE | `v2/04-common`, V13 및 공통 계약. [검증·인수 기록](STATE.md) |
| V2-04-SAFETY | Codex | DONE | `v2/04-safety`. Linux 보호, 장애 안전성 및 scratch 예약 수명주기. [검증 보고서](docs/reports/V2-04_SAFETY_REPORT.md) |
| V2-04-PRODUCT | Claude Code | DONE | 실제 앱 기술 검증 및 사용자 인수 PASS. Product `925d736225828c720f11bc95569f84a6a17165f3`. [보고서](docs/reports/V2-04_PRODUCT_REPORT.md) |
| V2-04-INTEGRATION | Codex | DONE | v2/04-integration. B01·B02 RESOLVED, 독립 리뷰 APPROVE. 최종 CI 통과 및 사용자 인수·병합 승인으로 v2/integration에 반영. [통합 보고서](docs/reports/V2-04_INTEGRATION_REPORT.md) |
| V2-05-DESIGN | Codex | DONE · 사용자 승인 | 승인 기준 ac193284d127d78154777879c5e77da5266dafd2. [최종 상세 설계](docs/v2/V2-05_FINAL_DESIGN.md) |
| V2-05-SPIKE | Claude Code / Codex | IMPLEMENTED | S2~S4 14회 실행, Nano 3회 보류. S1 구독 Worker 일회성 완료. 실제 청구 대조와 사용자 최종 영상 인수 남음(V2-05-PAID-READINESS에서 처리). [검증 근거](docs/v2/V2-05_FINAL_DESIGN.md#기준과-적용-범위) |
| V2-05-COMMON | Codex | IMPLEMENTED | v2/05-common. 계약·V15 구현 및 Worker 계획 채택 회귀 추가. [공통 계획](docs/v2/V2-05_FINAL_COMMON_PLAN.md) |
| V2-05-ADAPTER / V2-05-PRODUCT | Claude Code | APPROVED (2026-12-01, `v2/05-final`에 통합) | 제품·어댑터 `e6e4465`, 통합 인계 후 앱 Fake E2E 통과. [제품 보고서](docs/reports/V2-05_PRODUCT_REPORT.md) |
| V2-05-INTEGRATION / REVIEW | Codex → Claude Code(2026-11-30 인계) / 검수 Codex·Claude | APPROVED (2026-12-01, `v2/05-final`에 통합) | B01·H01~H03·M01 CLOSED. [통합 보고서](docs/reports/V2-05_INTEGRATION_REPORT.md) |
| V2-05-FINAL | Codex 통합 / Claude 독립 확인 | **APPROVED (2026-12-01, Fake 기반 구현)** · 실제 유료 운영은 별도 승인 대기 | 제품 승인 SHA `b85e58e3015632ca26d0db98a9069cb5766221e8`, CI run 46457123417 7/7. [최종 통합 보고서](docs/reports/V2-05_FINAL_INTEGRATION_REPORT.md) · [독립 최종 확인](docs/reviews/V2-05_FINAL_CLAUDE_REVIEW.md) |
| V2-05A | Claude Code | **APPROVED (2026-12-01, `v2/05-final`에 통합)** | IFNOVA 고정 콘텐츠 전략(en-US). [구현 보고서](docs/reports/V2-05A_CONTENT_STRATEGY_REPORT.md) |
| V2-05A-FIX | Claude Code | **APPROVED (2026-12-01, `v2/05-final`에 통합)** | A-H01~A-H03·A-M01·A-M02·A-L01 CLOSED. [1차](docs/reports/V2-05A_FIX_REPORT.md) · [2차 수정 보고서](docs/reports/V2-05A_FIX_ROUND2_REPORT.md) |
| V2-05-AUDIO-PRECHECK | Claude Code 구현 · Codex 독립 검수 · 사용자 승인 | **APPROVED (2026-12-01)** | 기준 `5f00151`, AP-R01~03 CLOSED, JVM 복구·Fake E2E 11단계·미해결 예약 0건·CI 7/7. I2V 발송과 브라우저 재검수 범위 밖. [최종 승인](docs/reports/V2-05_AUDIO_PRECHECK_APPROVAL_AND_CATALOG_R2.md) |
| V2-05-PAID-POLICY | Claude Code 구현 · Codex PP 수정 · Claude·Codex 독립 검수 · 사용자 승인 | **APPROVED (2026-12-01, 제품 구현)** · 공급자 권리·유료 발송·운영 DB 변경 승인은 별도 | 운영 기준 `review/v2-05-paid-policy-final`, 승인 기준 `a511024`(제품 `cb2837b`), CI 46583455926 7/7. PP-R01~R03 CLOSED, Wan 5·10초 길이 계약 충족, Gemini `maximumChargeVerified=false` 유지. [Claude 최종 검수](docs/reviews/V2-05_PAID_POLICY_FINAL_CLAUDE_REVIEW.md) · [DB 리허설](docs/reports/V2-05_COMPANY_DB_MIGRATION_REHEARSAL.md) |
| V2-05-WORKER-OUTPUT-CONTRACT | Claude Code 구현 · Codex 독립 검수·수정 · Claude 최종 검수 · 사용자 승인 | **APPROVED · DONE (2026-12-01)** · 집 PC 배포는 Codex 인계(미배포) | 승인 제품 `254977c`(`fix/v2-05-worker-output-review`), 최종 검수 `6f4aa73`, CI 7/7. 서버 결과 레코드에서 생성한 출력 계약(`worker-output-contract-2`)과 채택 전 경로별 구조 검사, 정규 JSON·엄격 UTF-8 봉투 도구. 요청 #1은 동결 지시문 유지와 출력 스키마 전용 보충 안내로 SELECT부터 재개한다. [최종 검수](docs/reviews/V2-05_WORKER_OUTPUT_CONTRACT_FIX_FINAL_CLAUDE_REVIEW.md) · [배포 인계](docs/handoffs/V2-05_WORKER_OUTPUT_CONTRACT_DEPLOY_HANDOFF.md) · [#1 보충 안내](docs/guides/worker-supplements/ifnova-request-1/README.md) |
| V2-05-WORKER-OUTPUT-DEPLOY | Codex | TODO · 선행: 집 PC 운영 환경·ACL 작업 완료 | 승인 제품의 집 PC 백엔드 교체(Flyway OFF, 발송 OFF), 배포 후 확인, 외부 봉투 도구 교체. 소재 선택·Worker 실행·유료 호출 제외. [배포 인계](docs/handoffs/V2-05_WORKER_OUTPUT_CONTRACT_DEPLOY_HANDOFF.md) |
| V2-05B-DESIGN | Claude Code 설계 · Codex 4차 리뷰(`7d82c57`) R4-01·02 대응 제출 · 재검토 대기 | **APPROVED (2026-12-02, fake 구현)** · 구현은 V2-05B-FAKE-CORE | 브랜치 `docs/v2-06-reference-image-pipeline`(기준 `ab5019d`, 직전 `2121983`). [설계](docs/v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md) §24-1·§24-2, [4차 대응](docs/reviews/V2-05B_CLAUDE_REVIEW_RESPONSE_4.md). 결정 필요: ADR-093, U7, 그 밖은 설계 §20 |
| V2-05B-FINAL | 사용자 승인 | **APPROVED · DONE (2026-12-03)** · main·통합 브랜치 병합은 별도 승인 | 최종 제품 `a97f465`, 문서 `70ce6c2`. [PR #8](https://github.com/Hjinsu/ai-studio/pull/8)(→ `v2/integration`, 미병합) HEAD `70ce6c2` CI 7/7. 독립 검증 Codex `48f87f3`, Claude `90d69b7`([보고서](https://github.com/Hjinsu/ai-studio/blob/90d69b7/docs/reviews/V2-05B_IMPL_CLAUDE_REVIEW_4.md)). 구형 개발 요청 미변환·V21 처리 방침 승인 |
| V2-05C-BUDGET-CHANNEL | Codex · 사용자 직접 배정 | **부분 IMPLEMENTED** | 기준 `2054e38`. 설정 한도·채널 프롬프트 동결, SCENES 비용 하한 검증, #8 보관 증거 확인. v2-media-3 혼합 미디어 및 산출물 승계 경로 미완료. [기록](STATE.md#2026-12-14--v2-05c-budget-channel--제작비와-채널-프롬프트) |
| V2-05C-RESEARCH-EVIDENCE | Claude Code | **IMPLEMENTED** · 서버 자동 자료 수집(OpenAlex·Crossref·arXiv·Wikipedia), V29, 지시문 4, 근거 묶음 검수, 요청 상세 근거 목록, CLI 스크립트 고정 거부. Codex 독립 리뷰 대기(미수행) | 기준 `71c5463`, `feat/v2-05c-research-evidence`. [설계·구현 결과](docs/v2/V2-05C_RESEARCH_EVIDENCE_DESIGN.md), DECISIONS.md. 집 PC 반영(V29·설정·claude.exe 재고정·Vision 시험)은 STATE.md. |
| V2-05C-WHATIF | Claude Code | **IMPLEMENTED** · DISCOVER A안·IFNOVA What If 방향, `ifnova-expert-prompts-3`/`ifnova-expert-skills-2`, 제작 방식 화면 보호. RESEARCH 검증 원문 전달은 DECISIONS.md 제안(사용자 결정·Codex 조율 필요) | 기준 `e8b514f`, `feat/v2-05c-ifnova-whatif`. [보고서](docs/reports/V2-05C_WHATIF_PROMPTS_3.md). 결정 전에는 L2 제작이 RESEARCH에서 차단된다. |
| V2-05C-IMPL6~8 통합 | Codex | **DONE** · 사용자 제품 반영 승인, PR #11 병합 확인 | [PR #11](https://github.com/Hjinsu/ai-studio/pull/11) → `feat/v2-05c-local-worker`의 `6f1fabebdddd56ec50256d89348bc8be7aaefcbd`. 최종 후보 `85ca5de`의 [CI](https://github.com/Hjinsu/ai-studio/actions/runs/47720402810) 7/7. 운영 전 확인 사항은 STATE.md 참조. |
| V2-05C-IMPL9 | Codex | **DONE** · 사용자 제품 승인 및 PR #12 병합 | 최종 후보 `93c857f`, [CI 7/7](https://github.com/Hjinsu/ai-studio/actions/runs/47724635770), 제품 병합 HEAD `c736d5c962e66078b0b9bb31d23081d3340f71bf`. |
| V2-05C-IMPL10 | Codex | **DONE** · 사용자 승인 및 PR #13 병합 | 최종 후보 `33ca3f6`, [CI 7/7](https://github.com/Hjinsu/ai-studio/actions/runs/47727233064), 병합 HEAD `800abefb10f5925ef8182d9525b5ba1b612fe6f4`. |
| V2-05C-IMPL11 | Codex · 마무리 Claude Code | **IMPLEMENTED** · Codex 시각 검수 교환, 신규 클립 스트림 복사, IFNOVA 전략 2. Windows CI 시험 경로 수정 포함. 사용자 승인·PR #14 병합 대기 | 기준 `800abefb10f5925ef8182d9525b5ba1b612fe6f4`, `feat/v2-05c-real-vision`, [Draft PR #14](https://github.com/Hjinsu/ai-studio/pull/14). 운영 모델·구독 조건·비용 증거·기존 Worker 검증 공백은 실제 실행 승인 전에 확인한다(STATE.md 남은 항목). |
| V2-05C Windows 환경 정리 | 사용자 승인 후 배정 | **TODO** · 최초 실제 영상 검증 후 | 양쪽 PC의 소스·도구 버전·폴더·리소스 이름을 표준 경로 후보 `C:\AI-Studio`로 정리한다. 비밀·설치 ID·실행 데이터는 설치별로 분리한다. 현재 worktree는 유지한다. Linux 단독 운영은 V2-06. |
| V2-05C 최초 실제 제작 준비 | Codex · 회사 PC 준비 Claude Code | **BLOCKED** · Worker 검증 공백 4건 종결, 회사 PC 시험 설치(DB 3320 V1~V26, 백엔드 18090, 화면 5180) 준비 완료. 사용자 결정·승인·자산만 남음 | D3 이용 조건 결정(DECISIONS.md 제안), 관리자·IFNOVA 채널·예산·환율 등록, NOVA 1.1·`sound-features-1.json`, 공급자 키·SKU 권리·청구 증거, PC 등록·기동 확인, 구독 확인·readiness 등록, U5 모델·이미지 입력 시험, L1→L2→유료 발송(STATE.md). [실행 가이드](docs/guides/OPERATING_WORKER_HOME_PC.md) |
| V2-05C-IMPL8-FIX | Codex | **IMPLEMENTED** · RV678-01 동결 지침 버전 호환성, RV678-02 철회 교환 시험 격리. 최종 통합 후보에 포함, 사용자 승인 대기 | `fix/v2-05c-impl8-compatibility`, 기준 `26ee451`, 제품·시험 `e3dda27`. Windows 격리 DB 단위 30/30, 통합 17/17. STATE.md 참조. |
| V2-05C-IMPL8 | Claude Code(Codex 중단분 인수) | **IMPLEMENTED** · Fake·L0 범위. YouTube·편집 Skill 지침 팩(고정 원본·manifest), SCRIPT 동결, Codex EditPlan 검수. REAL 닫힘. 독립 검증·제품 승인 대기 | `feat/v2-05c-real-skill-execution`, 기준 `3687d9c`, 제품 체크포인트 `482242c`. IMPL7 시험 수정은 별도 반영 후보 `fix/v2-05c-impl8-impl7-regressions`에서 검증(STATE.md). |
| V2-05C-IMPL7-TEST-FIX | Codex | **IMPLEMENTED** · migration 기대값 5건 및 Worker 채택 시험 모킹 1건 수정. 독립 검증 대기. | `fix/v2-05c-impl7-test-regressions`, 기준 `3687d9c`, 시험 수정 `625556d`. IMPL8 후보 적용 `e9b4491`. 검증 및 반영 절차는 STATE.md 참조. |
| V2-05C-IMPL7 | Codex | **IMPLEMENTED** · 운영 PC 등록·기동 확인, L1/L2 실행 승인, 요청 Scope, 만료·철회·실행/채택 경합 및 감사. 독립 검증·제품 승인 대기. | `feat/v2-05c-production-worker`, 기준 `1585056`. 집 PC만 운영으로 사용. REAL 비활성. IMPL6 독립 검증·제품 승인과 통합은 별도. |
| V2-05C-IMPL | Codex · IMPL6 기본 구현 Claude Code · FIX4 구현 Codex | **IN_PROGRESS** · IMPL6 Nano Banana 제품 연결·한글 경로 수정 및 LEGACY 통합 검증 브랜치 `integ/v2-05c-legacy-billing`. FIX3(`bbebaeb`) RV3-01과 CI 연결 한도 해결, Codex RV4(`6ddb034`)에서 RV4-01 발견. FIX4 ADR-098 관리자 청구 종결 **IMPLEMENTED**, 별도 Claude 독립 검증·사용자 제품 승인 대기. PR #10 병합 금지. | IMPL5 REAL 역할 어댑터 및 FAKE/REAL 세션 합의 연결. IMPL6 `fal-ai/nano-banana-2/edit` 참조 장면 이미지·Billing Events 정산·Wan 시작 프레임 연결(STATE.md). 운영 등록·승인, Nano 운영 SKU·실제 검증, LEGACY 통합, 품질 교환·Vision·재시작 복구, 독립 검증 잔여. |
| V2-05B-IMPL-FIX3 | Codex | **DONE (2026-12-03)** · V2-05B-FINAL | 브랜치 `feat/v2-05b-fake-core`(기준 `67ab807`). III-RV-01 partial 재전달 수정, III-RV-02 구형 개발 요청 재개 제한 검증, 옛 V21 DB 처리 기준 기록. 독립 검증 및 사용자 승인 대기. |
| V2-05B-IMPL-FIX2 | Claude Code | **IMPLEMENTED · 3차 독립 검증 완료** | 브랜치 `feat/v2-05b-fake-core`(기준 `7dde3f8`). II-RV-01~05 해결 확인(`48f87f3`), NOVA 1.1 등록과 브라우저 fake 제작(요청 4). 잔여 항목은 FIX3 참조. |
| V2-05B-UI-TEST | Claude Code | **IMPLEMENTED** · NOVA 확인은 IMPL-FIX2 | 브랜치 `feat/v2-05b-fake-core`(기준 `eb335d4` 이후). 캐릭터 참조 파일 연결, 제작 시작 화면, 채택·미채택 표시, 실제 앱 브라우저 시험(대역 그림). NOVA 원본 등록 뒤 외형 확인이 남았다(STATE.md) |
| V2-05B-IMPL2 | Claude Code | **IMPLEMENTED · 독립 리뷰 전** | 브랜치 `feat/v2-05b-fake-core`. I-RV-01~04 수정, Worker 교환부터 fake MP4까지 E2E, 24시간 복구, 보류·재개 API와 화면, §25-5 롤백 도구. 실제 앱 기동·브라우저·이전 앱 회귀·CI는 미검증(STATE.md) |
| V2-05B-FAKE-CORE | Claude Code | **IMPLEMENTED(부분) · 독립 리뷰 전** | 브랜치 `feat/v2-05b-fake-core`(기준 `c7a37af`). V19·V20, 시도 승인·실행 증거, 대본 승인, `shot-plan-1`, 제작 명세, 접수, TTS·IMAGE 실행기 연결. 남은 작업은 STATE.md |
| V2-05-LEGACY-COST-SAFETY | Codex | **IN_PROGRESS** | fal 요청별 Billing Events 청구 증거 연결. 실제 읽기 키·원본 보존·독립 검증 및 통합 승인 잔여. Gemini 위험 수용과 UNKNOWN 유지. |
| V2-05-PAID-READINESS | 사용자 승인 / Claude Code·Codex 준비 | PLANNED · 사용자 승인 대기 | 실제 유료 운영 사전 검증. 신규 유료 호출·발송 스위치·운영 DB 변경 없음. [사전 검증 계획](docs/v2/V2-05_PAID_OPERATION_READINESS_PLAN.md) |

[품질·수익화 요구사항](docs/v2/05_CONTENT_QUALITY_AND_MONETIZATION.md)은 V2-02~08의 단계별 인수 기준에 적용한다. V2-01은 검수·재생성까지 동일 제작 요청 비용 경계를 제공한다. FFmpeg·FFprobe 준비는 V2-04에 포함한다.

T02/T03 표는 과거 배정 기록이다. T03-C/D는 WIP로 보존한다.

## T02 배정 이력

| ID | 작업 | 담당 제안 | 상태 | 수정 범위 | 선행 조건 |
|---|---|---|---|---|---|
| T02-UI | 통합 UI 개선·디자인 시스템 | Claude Code | IMPLEMENTED (UI `5d53065`, 통합 보완 `8319672`, 승인 2026-11-25, 사용자 재검증 대기) | frontend, UI 디자인 문서 | 기존 UI 개선 지시 승인 |
| T02-RV | 백엔드 독립 리뷰 및 gitleaks 예외 검토 | Codex | 완료(사용자 보고, 기준 `fa32535`) | 리뷰 보고서만 | 검토 대상 커밋 지정 |
| T02-RV-X | 백엔드 수정 교차 리뷰(`fa32535..6a32c64`) | Claude Code | 완료 — `docs/reviews/T02_CLAUDE_BACKEND_REVIEW.md`, 통합 승인 권고(조건부) | 리뷰 보고서만 | T02-FIX 완료 |
| T02-FIX | 리뷰 결함 수정(RV-01~09) | Codex | IMPLEMENTED(사용자 보고: `fix/t02-backend` `6a32c64`, PR #2, CI 45549256094 6/6) | 백엔드·계약 | 결함 및 수정 범위 승인 |
| T02-INT | PR #1에 PR #2(`6a32c64`) 통합·협업 문서 반영·통합 검증 | Claude Code | IMPLEMENTED (병합 `07f8963`, 협업 문서 `67d50b9`, UI 보완 `8319672`; 통합 HEAD `ab68286` CI 45557933535 7/7) | 통합·문서·UI 보완 | ADR-064 통합 승인 |
| T02-UI-RV | 통합 후보 UI 독립 리뷰 | Codex | 완료 — `docs/reviews/T02_CODEX_FRONTEND_REVIEW.md`(Git 참조 `refs/reviews/t02-ui-rv`), 기준 `8319672`, UI-RV-01~06 | 리뷰 보고서만 | 통합 완료 |
| T02-UI-FIX | UI-RV-01~06·UI-F01/F02/F03/F04/F05/F07/F11/F12/F13 수정, 안전 검토 A01~A03 | Claude Code | IMPLEMENTED — `docs/reports/T02_UI_FIX_REPORT.md`, 기준 `6f4589f`, 커밋 `646179a`, CI run 45567226915 7/7 | `frontend/`, 문서(API·DB 변경 금지) | 사용자 수정 승인(2026-11-25) |
| T02-UI-FIX-RV | T02-UI-FIX 표적 교차 리뷰 | Codex | 완료 — `6f4589f..646179a`, RVX-01~03 보고, `docs/reviews/T02_CODEX_UI_FIX_REVIEW.md` 및 `refs/reviews/t02-ui-fix-rv` | 리뷰 보고서 | T02-UI-FIX 커밋·CI |
| T02-UI-FIX-EXT | 세션 경계 및 정산 안전성(RVX-01~03) | Codex | IMPLEMENTED — `53b305b` 독립 검토에서 RVX-01·03과 RVX-02 지연 HTTP 통과, RVX-02-CB 후속 배정 | 프론트엔드 및 보고·결정 문서 | 사용자 승인 |
| T02-FINAL-PATCH | RVX-02-CB mutation 콜백 세대 보강 | Codex | DONE — `55ea852`, 별도 검토 PASS 및 최종 승인 | 직접 관련 프론트엔드 및 보고·결정 문서 | MEDIUM 잔여 위험 보강 승인 |
| T02-VERIFY | 통합·회귀·CI 및 사용자 검증 | 사용자 | 사용자 보고 화면 14/14 및 최종 변경 화면 재확인 6/6 완료 | 테스트 및 보고서 | UI 및 결함 수정 완료 |
| T02-FINAL-CLOSE | 최종 승인 기록 및 PR #1 병합 | 사용자 승인 · Codex 실행 | DONE — 2026-11-25 최종 종료 승인. [PR #1](https://github.com/Hjinsu/ai-studio/pull/1)에서 병합과 검사 추적 | 상태·결정·보고서, PR 및 Git 정리 | 최종 독립 검토 및 문서 HEAD CI 성공 후 병합 |
## T03 배정 이력

| ID | 작업 | 담당 | 상태 | 산출물·선행 조건 |
|---|---|---|---|---|
| T03-A1 | 도메인·작업 엔진 설계 검토 | Claude Code | 검토 완료 | [리뷰](docs/reviews/T03_CLAUDE_DESIGN_REVIEW.md) |
| T03-A2 | 비용 안전성·데이터 정합성 설계 검토 | Codex | 검토 완료 | [리뷰](docs/reviews/T03_CODEX_DESIGN_REVIEW.md) |
| T03-A3 | 도메인·작업 엔진 설계 수정안 | Claude Code | 수정안 작성 완료 | [수정안](docs/plans/t03-revision/T03_DOMAIN_ENGINE_REVISION.md), Claude Code의 마지막 설계 작업 |
| T03-A4 | 비용 안전성·영속 복구 설계 수정안 | Codex | 수정안 작성 완료 | [수정안](docs/plans/t03-revision/T03_COST_RECOVERY_REVISION.md) |
| T03-A5 | 통합 설계 검토 | ChatGPT · Codex | 저장소 검증 완료, FD-01~16 승인 | [통합 리뷰](docs/reviews/T03_INTEGRATED_DESIGN_REVIEW.md) |
| T03-A6 | 최종 구현 명세 및 착수 준비 | Codex | DONE (ChatGPT APPROVE, 사용자 최종 명세 승인) | [최종 명세](docs/plans/t03-final/README.md) |
| T03-B | 콘텐츠·도메인 DB | Claude Code | DONE (PR #3의 최종 HEAD 전체 CI 성공 및 t03/integration 병합 시 효력; 병합 전 IMPLEMENTED) | V6 및 RV-B-01~06 수정 검증 완료. [제품 보고](docs/reports/T03_B_FIX_REPORT.md), [재리뷰](docs/reviews/T03_B_FIX_CODEX_REVIEW.md) |
| T03-B-INT | 제품 OpenAPI, 생성 타입 및 인수인계 | Codex | 검증 완료 및 종료 승인 | [통합 보고](docs/reports/T03_B_INTEGRATION_REPORT.md), PR #3 |
| T03-B-CLOSE | 종료 문서·검증·병합 | Codex | 사용자 승인 | [최종 HEAD 검사 및 병합](https://github.com/Hjinsu/ai-studio/pull/3) |
| T03-C | 작업 실행 엔진 | Claude Code | BLOCKED | V7, Claude Code, 제안 브랜치 `t03/c-queue` 및 별도 worktree. B 참조 키·D 인터페이스, [C-G01~10](docs/plans/t03-final/T03_IMPLEMENTATION_HANDOFF.md#t03-c-필수-인수-조건), 착수 승인 |
| T03-D | 비용 안전성·영속 복구 | Codex | BLOCKED | B/C 참조 키와 인터페이스, 착수 승인 |
| T03-E | 관리자 UI | Claude Code | BLOCKED | OpenAPI 및 타입 계약, 착수 승인 |
| T03-F | 독립 리뷰·통합 검증 | Codex | BLOCKED | B~E 검증 가능한 HEAD, Codex 구현분은 별도 리뷰 세션 |

A3·A4 완료 표시는 수정안 작성 상태에 한정된다. 설계와 제품 구현 착수에는 각각 사용자 승인이 필요하다.

## 작업 상세 템플릿

- 작업 ID:
- 담당:
- 상태:
- 목표 및 완료 조건:
- 기준 커밋 / 브랜치 / worktree:
- 수정 허용 경로:
- 수정 금지 경로:
- 선행 작업 및 승인 ADR:
- 테스트 계획:
- 결과 보고서:
- 마지막 커밋 / PR / CI:
- 미해결 사항 / 다음 작업:

## 운영 규칙

한 작업의 구현 담당은 Claude Code 또는 Codex 한 명으로 지정한다. Codex가 Claude Code 구현을 독립 리뷰한다. Codex 구현은 구현 세션과 분리된 Codex 세션에서 리뷰한다. 병렬 작업은 별도 worktree와 겹치지 않는 수정 범위를 사용한다. 공통 파일 수정은 통합 담당자가 관리한다. 작업을 시작하기 전에 배정 및 기준 커밋을 기록하고, 작업 종료 시 결과와 인수인계를 갱신한다. 사용자 승인 없이 TODO를 DONE으로 바꾸지 않는다.
