# 설계 문서 목차

현재 제품 및 개발 기준은 [AI Studio v2](v2/README.md)다. 아래 T03 문서는 과거 설계·검증 이력이며, 기존 코드·안전 결과를 검토할 때 참고한다. 현재 착수 순서는 [v2 로드맵](v2/03_ROADMAP.md)을 따른다.

- [01_REQUIREMENTS](01_REQUIREMENTS.md)
- [02_ARCHITECTURE](02_ARCHITECTURE.md)
- [03_DATABASE](03_DATABASE.md)
- [04_API_SPEC](04_API_SPEC.md)
- [05_AI_PROVIDER](05_AI_PROVIDER.md)
- [06_VIDEO_PIPELINE](06_VIDEO_PIPELINE.md)
- [07_PROMPT_DESIGN](07_PROMPT_DESIGN.md)
- [08_AUTOMATION](08_AUTOMATION.md)
- [09_COST_MANAGEMENT](09_COST_MANAGEMENT.md)
- [10_YOUTUBE_INTEGRATION](10_YOUTUBE_INTEGRATION.md)
- [11_MONETIZATION](11_MONETIZATION.md)
- [12_FRONTEND](12_FRONTEND.md)
- [13_SECURITY](13_SECURITY.md)
- [14_TEST_PLAN](14_TEST_PLAN.md)
- [15_ROADMAP](15_ROADMAP.md)
- [16_SOURCES](16_SOURCES.md)
- 보고서: [reports/T01_REPORT](reports/T01_REPORT.md)
- 계획: [plans/T02_PLAN](plans/T02_PLAN.md), [plans/T03_PLAN](plans/T03_PLAN.md) (T03 선행 조건·필수 설계 제약만, 미착수)
- T02 설계: [design/T02_DATA_MODEL](design/T02_DATA_MODEL.md), [design/T02_BUDGET_LEDGER](design/T02_BUDGET_LEDGER.md), [design/T02_AUTH](design/T02_AUTH.md), [design/T02_DDL_DRAFT.sql](design/T02_DDL_DRAFT.sql), [api/openapi.yaml](api/openapi.yaml), [design/UI_DESIGN_SYSTEM](design/UI_DESIGN_SYSTEM.md) (관리자 UI 디자인 시스템, ADR-063)
- 보고서: [reports/T02_DESIGN_REPORT](reports/T02_DESIGN_REPORT.md), [reports/T02_REPORT](reports/T02_REPORT.md), [reports/T02_CODEX_FIX_REPORT](reports/T02_CODEX_FIX_REPORT.md), [reports/T02_CODEX_EXT_FIX_REPORT](reports/T02_CODEX_EXT_FIX_REPORT.md), [reports/T02_UI_FIX_REPORT](reports/T02_UI_FIX_REPORT.md) (Codex UI 리뷰 결함·사용자 확인 항목 수정)
- 리뷰: [reviews/T02_CODEX_REVIEW](reviews/T02_CODEX_REVIEW.md) (Codex 최초 리뷰, 기준 fa32535), [reviews/T02_CLAUDE_BACKEND_REVIEW](reviews/T02_CLAUDE_BACKEND_REVIEW.md) (Claude 교차 리뷰, fa32535..6a32c64), [reviews/T02_CODEX_FRONTEND_REVIEW](reviews/T02_CODEX_FRONTEND_REVIEW.md) (Codex UI 독립 리뷰, fa32535..8319672)
- 표적 UI 교차 리뷰와 후속 수정: [reviews/T02_CODEX_UI_FIX_REVIEW](reviews/T02_CODEX_UI_FIX_REVIEW.md), [reports/T02_UI_EXT_FIX_REPORT](reports/T02_UI_EXT_FIX_REPORT.md)
- 최종 독립 리뷰와 콜백 경계 보강: [reviews/T02_FINAL_REVIEW](reviews/T02_FINAL_REVIEW.md), [reports/T02_FINAL_PATCH_REPORT](reports/T02_FINAL_PATCH_REPORT.md)
- T02 DONE (2026-11-25): [최종 보강 독립 검토](reviews/T02_FINAL_PATCH_REVIEW.md), [종료 기록](reports/T02_REPORT.md#15-t02-final-close--종료-승인-및-main-반영-2026-11-25)
- 가이드: [guides/LOCAL_TEST_GUIDE](guides/LOCAL_TEST_GUIDE.md) (Docker 없는 PC의 임시 MariaDB 통합 테스트, 프론트·계약 검사), [guides/LOCAL_RUN_GUIDE](guides/LOCAL_RUN_GUIDE.md) (로컬 서버 실행), [guides/T02_USER_VERIFICATION](guides/T02_USER_VERIFICATION.md) (T02 최종 사용자 검증·읽기 전용 DB 점검), [guides/CODEX_COLLABORATION](guides/CODEX_COLLABORATION.md) (Claude Code/Codex 협업)
- 작업 배정: [../TASKS.md](../TASKS.md)

공통 계약은 ../AGENTS.md, 결정 변경은 ../DECISIONS.md, 진행 상태는 ../STATE.md, 작업 배정은 ../TASKS.md. 이 문서는 구현 전 기준선이며 기존 대화의 상세 FR 번호 체계는 아래 문서에서 새로 묶었다. 구현 시 변경 이력 관리.

- T03 확정 구현 명세(ChatGPT APPROVE, T03-B만 조건부 착수 승인): [t03-final](plans/t03-final/README.md), [A5 통합 리뷰](reviews/T03_INTEGRATED_DESIGN_REVIEW.md). 기존 초안과 A3/A4는 검토 이력.
- T03-B (ChatGPT 최종 APPROVE 및 사용자 종료·병합 승인): [제품 OpenAPI](api/openapi.yaml), [통합 보고서](reports/T03_B_INTEGRATION_REPORT.md), [독립 리뷰](reviews/T03_B_CODEX_REVIEW.md), [표적 재리뷰](reviews/T03_B_FIX_CODEX_REVIEW.md), [PR #3 최종 검사 및 병합](https://github.com/Hjinsu/ai-studio/pull/3), [T03-C 착수 배정 준비](plans/t03-final/T03_IMPLEMENTATION_HANDOFF.md#t03-c-착수-배정-준비).

- V2-05B(PROPOSED, 2026-12-02): [참조 이미지 기반 영상 제작 설계](v2/V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md), 결정 ADR-077~081은 [DECISIONS.md](../DECISIONS.md)에 있다.

- V2-05B 2차(PROPOSED): [캐릭터 라이브러리 등록·이전 가이드](guides/CHARACTER_LIBRARY_GUIDE.md), ADR-082~085

- V2-05B 3차(PROPOSED): Script-First·가변 길이·저비용 운영·수동 게시·Drive 전달, ADR-086~091
