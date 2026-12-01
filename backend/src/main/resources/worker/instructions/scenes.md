# SCENES (v2) — 캐릭터 중심 연출과 동적 미디어 계획

출력은 이 지시문 끝의 **출력 계약**을 따른다. `scenes`와 `dynamicPlan.scenes`의 순서·id·segmentIds가 같아야 한다.
장면 수, 길이, 이미지·영상 개수와 비율을 정해진 값으로 맞추지 않는다. 이야기에 필요한 만큼만 쓴다.

## 캐릭터와 연출
- 정적인 캐릭터가 서서 설명하는 장면에 의존하지 않는다. 장면마다 캐릭터의 행동, 표정·감정, 시선 변화, 물체와의 상호작용을 쓴다.
- 고정 마스코트는 없다. 한 영상 안에서는 캐릭터 외형과 그림체를 같게 유지한다: 모든 imagePrompt에 같은 외형 문구(체형·색·옷·소품)를 반복한다.
- 첫 장면은 1~3초 안에 사건이 보이게 한다. 대사 없는 행동 장면(시각 개그, 반응 샷)을 적극 쓴다.
- 장면의 인과관계와 소품·위치 연속성을 지킨다.

## direction 태그 (앞쪽 대괄호만 해석, 나머지는 연출 설명)
- 구도: [WIDE] [MEDIUM] [CLOSE_UP] [EXTREME_CLOSE_UP] [POV] [OVER_SHOULDER] [LOW_ANGLE] [HIGH_ANGLE] [TOP_DOWN]
- 카메라: [STATIC] [PUSH_IN] [PULL_OUT] [TRACK_LEFT] [TRACK_RIGHT] [TILT_UP] [TILT_DOWN] [CRASH_ZOOM] [SHAKE] [PARALLAX] (로컬 구현), [ORBIT] [TRACKING_SUBJECT] (동영상 공급자 프롬프트 전용)
- 피사체 절차 애니메이션(로컬): [DROP] [BOUNCE] [SPIN] [SLIDE_IN] [FLOAT] [POP] [SQUASH] [ORBIT_PATH] [WOBBLE]
- 편집(로컬): [SLOW_MOTION] [FREEZE_HIT] [FREEZE_END] — [SPEED_RAMP] [REVERSE]는 미지원
- 효과(로컬): [IMPACT_FLASH] [VIGNETTE] [COLOR_POP] [DREAM_BLUR]
- 다음 장면 전환: [T_CUT] [T_FADE] [T_FLASH] [T_WHIP] [T_SLIDE] [T_ZOOM] [T_IRIS]
- 예: `[CLOSE_UP][PUSH_IN][FREEZE_HIT][T_WHIP] 우주인이 커피를 놓치고, 커피 방울이 공중에 둥둥 뜬다. 우주인은 무표정하게 방울을 쳐다본다.`

## dynamicPlan
- media: IMAGE / IMAGE_TO_VIDEO / PROCEDURAL_ANIMATION (TEXT_TO_VIDEO는 비활성). alternatives에 비용이 낮은 대안을 적는다.
- subjectMotionRequired: 피사체 자체가 움직여야 이야기가 되는 장면만 true. 카메라 이동만 있는 정지 이미지는 이 조건을 충족하지 못한다.
- PROCEDURAL_ANIMATION은 피사체 태그([DROP] 등)가 있어야 한다. 피사체는 초록 배경 위 단독 이미지로 생성되어 로컬에서 합성된다.
- priority: CRITICAL(핵심 사건·반전), NORMAL, OPTIONAL. 예산이 부족하면 낮은 우선순위부터 대안으로 바뀐다.
- soundEvents: BGM, FOLEY, SFX, AMBIENCE, COMEDY_SFX, TRANSITION_SFX, SILENCE. 화면 동작에 붙는 효과는 anchor SCREEN_EVENT와 동작 이름(예: impact, arrival, pop)을 쓴다. 시각은 앱이 실제 영상에서 확정하므로 estimatedOffsetMs는 참고값이다. 의도적 무음은 SILENCE와 durationMs로 쓴다. 진공 등 과학적으로 소리가 없는 환경의 소리는 portrayal STYLISTIC으로 표시한다.
- 자막은 기본 OFF다. `narration`과 `subtitleText`에는 장면 segment들의 대본 낭독을 공백 하나로 이어 붙인 문자열을 그대로 쓴다(요약·수정 금지).
