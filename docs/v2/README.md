# AI Studio v2 개발 기준

2026-11-26 KST · V2-00 기준선 및 재사용 계획 승인 완료

| 문서 | 기준 |
|---|---|
| [01_PRODUCT](01_PRODUCT.md) | 자동 소재 발굴부터 실제 Shorts MP4까지의 제품 인수 기준 |
| [02_TECHNICAL](02_TECHNICAL.md) | 코드·DB 재사용, 단일 PC 구조, 비용·복구·게시 안전 |
| [03_ROADMAP](03_ROADMAP.md) | V2-00~08 작업 범위와 완료 조건 |
| [04_AGENT_HANDOFF](04_AGENT_HANDOFF.md) | 검토 당시 에이전트 지시와 분기 제안 기록 |
| [05_CONTENT_QUALITY_AND_MONETIZATION](05_CONTENT_QUALITY_AND_MONETIZATION.md) | 독창성·품질·검수·수익화 요구사항 |
| [06_AI_PROVIDER_AND_PRICING](06_AI_PROVIDER_AND_PRICING.md) | PROPOSED · 실제 공급자 후보 및 제작 원가 검증 |
| [07_TOPIC_DISCOVERY_AND_API](07_TOPIC_DISCOVERY_AND_API.md) | PROPOSED · 소재 발굴, 검색 및 분석 데이터 활용 |
| [V2-00 저장소 검토](V2-00_REPOSITORY_REVIEW.md) | 승인된 기준선 및 재사용 판단 |

[V2-01 구현 계획](V2-01_IMPLEMENTATION_PLAN.md)은 승인된 실행·비용·공통 계약 기준이다.

현재 회사 PC 재개 절차는 [확정 NEXT_SESSION](../NEXT_SESSION.md)을 따른다. 핵심 설계 변경과 V2-01 착수는 각각 승인 범위를 확인한다.

V2-04는 [상세 설계](V2-04_IMPLEMENTATION_PLAN.md), [공통 계약](V2-04_COMMON_CONTRACT.md), [Claude 착수 지시서](V2-04_CLAUDE_HANDOFF.md)를 적용한다. [V2-05 최종 상세 설계](V2-05_FINAL_DESIGN.md)과 [V2-05 요구사항](V2-05_IFNOVA_CONTENT.md)에 한국어 기본값과 움직임 검토 및 캐릭터 BACKLOG를 기록한다. [V2-06 요구사항](V2-06_YOUTUBE_LOCALIZATION.md)은 YouTube 번역·더빙과 게시 전 확인을 다룬다.

[V2-05B 참조 이미지 기반 영상 제작 설계](V2-05B_REFERENCE_IMAGE_VIDEO_DESIGN.md)(PROPOSED, 2026-12-02)는 NOVA v1.0 기본 캐릭터, 참조 이미지 시작 프레임과 검증 게이트, 절차적 애니메이션 제외를 제안한다. 승인 전까지 V2-05 최종 설계가 유효하다.

V2-05B 2차 통합본(2026-12-02, PROPOSED)은 다음을 다룬다. 등록·이전 절차는 [캐릭터 라이브러리 가이드](../guides/CHARACTER_LIBRARY_GUIDE.md)에 있다.

- YouTube Agent Skill 지침
- Claude 작성·GPT 검수
- NOVA v1.0 공식 리소스
- Vision 자동 검수 모드
- AI 클립 전용 편집

V2-05B 3차 최종 통합본(2026-12-02, PROPOSED)은 다음을 다룬다.

- Script-First Pipeline(승인 대본 단일 기준)
- 대본 기반 가변 길이
- 수익화 이전 저비용 운영
- 관리자 화면·Google Drive 전달
- 사용자 수동 YouTube 게시
