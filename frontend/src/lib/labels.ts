/** 화면 표시용 한국어 레이블. API 값(영문 enum)은 그대로 두고 표시만 바꾼다. */
export type Tone = 'neutral' | 'primary' | 'success' | 'warning' | 'danger'

export interface Label {
  text: string
  tone: Tone
}

const of = (text: string, tone: Tone): Label => ({ text, tone })

export const CHANNEL_STATUS: Record<string, Label> = {
  ACTIVE: of('운영 중', 'success'),
  PAUSED: of('일시정지', 'warning'),
  ARCHIVED: of('보관됨', 'neutral'),
}

export const POLICY_STATUS: Record<string, Label> = {
  ACTIVE: of('활성', 'success'),
  DISABLED: of('비활성', 'neutral'),
}

export const SCOPE: Record<string, string> = {
  SYSTEM: '시스템 전체',
  CHANNEL: '채널별',
  CONTENT_TYPE: '콘텐츠 유형',
}

export const PERIOD: Record<string, string> = {
  DAY: '일간',
  MONTH: '월간',
  LIFETIME: '콘텐츠당',
}

export const CONTENT_TYPE: Record<string, string> = {
  SHORTS: '쇼츠',
  LONGFORM: '롱폼',
}

export const RESERVATION_STATUS: Record<string, Label> = {
  ACTIVE: of('예약 진행 중', 'primary'),
  RECONCILIATION_REQUIRED: of('정산 확인 필요', 'danger'),
  SETTLED: of('정산 완료', 'success'),
  RELEASED: of('예약 해제', 'neutral'),
}

export const CONSISTENCY: Record<string, Label> = {
  UNKNOWN: of('미검사', 'neutral'),
  OK: of('정상', 'success'),
  ERROR: of('오류', 'danger'),
}

/** 원장 이벤트 유형과 의미(예약·비용 관계 설명). */
export const ENTRY_TYPE: Record<string, Label & { help: string }> = {
  RESERVE: { ...of('예약', 'primary'), help: '예상 비용만큼 예산을 미리 잡아 둡니다.' },
  PROVISIONAL: { ...of('잠정 비용', 'warning'), help: '확정 전 비용입니다. 남은 예약과 비용 사이에서 금액이 옮겨집니다.' },
  CONFIRM: { ...of('확정 비용', 'success'), help: '최종 비용을 기록하고 남은 예약을 비웁니다.' },
  RELEASE: { ...of('예약 해제', 'neutral'), help: '과금되지 않아 남은 예약을 돌려놓습니다.' },
  ADJUSTMENT: { ...of('조정', 'warning'), help: '정산 후 비용을 늘리거나 줄입니다.' },
  REFUND: { ...of('환불', 'success'), help: '정산 후 환불받은 금액을 비용에서 뺍니다.' },
}

/** 내레이션·시각 스타일 값의 한국어 표시(입력값은 그대로 저장). 미등록 값은 원문 표시. */
export const STYLE: Record<string, string> = {
  DOCUMENTARY: '다큐멘터리',
  CINEMATIC: '시네마틱',
}

const LANGUAGE: Record<string, string> = {
  ko: '한국어',
  en: '영어',
  ja: '일본어',
  zh: '중국어',
  es: '스페인어',
  fr: '프랑스어',
  de: '독일어',
}

/** 언어 코드 표시: "영어(en)", "영어(en-US)". 모르는 코드는 코드 그대로. */
export function languageLabel(code: string): string {
  const name = LANGUAGE[code.split('-')[0].toLowerCase()]
  return name ? `${name}(${code})` : code
}

export const ACTOR: Record<string, string> = {
  ADMIN: '관리자',
  CLI: '관리 명령',
  SYSTEM: '시스템',
}

export const REASON: Record<string, string> = {
  OUTCOME_CONFIRMED: '과금 확인',
  NOT_CHARGED: '미과금 확인',
  LATE_CHARGE: '지연 과금',
  FX_DIFFERENCE: '환율 차이',
  PROVIDER_INVOICE: '공급사 청구서',
  MANUAL_CORRECTION: '수동 정정',
}

export const CHECK_CODE: Record<string, string> = {
  RESERVATION_RESERVED_MISMATCH: '예약의 남은 예약액이 원장 합계와 다릅니다.',
  RESERVATION_COST_MISMATCH: '예약의 인식 비용이 원장 합계와 다릅니다.',
  RESERVATION_ORIGINAL_COST_MISMATCH: '예약의 원본 통화 비용이 원장 합계와 다릅니다.',
  BUCKET_RESERVED_MISMATCH: '기간 예산의 예약액이 연결된 원장 합계와 다릅니다.',
  BUCKET_SPENT_MISMATCH: '기간 예산의 지출액이 연결된 원장 합계와 다릅니다.',
  BUCKET_OVERLAP: '같은 정책의 기간이 겹칩니다.',
  BUCKET_REVISION_MISMATCH: '기간 예산의 한도가 정책 버전과 다릅니다.',
  CLOSED_RESERVATION_HAS_RESERVE: '종료된 예약에 남은 예약액이 있습니다.',
  MISSING_RESERVE_EVENT: '예약 이벤트가 없는 예약이 있습니다.',
  RESERVATION_BUCKET_LINK_MISMATCH: '예산 예약 연결 불일치',
}

/** 정합성 오류의 추가 설명(필요한 코드만). */
export const CHECK_DETAIL: Record<string, string> = {
  RESERVATION_BUCKET_LINK_MISMATCH:
    '비용 예약에 필요한 예산 연결이 누락되었거나 올바르지 않습니다. 신규 비용 예약이 차단되었습니다.',
}

/** 실제 실행(REAL) 정책 단계(V2-05C). */
export const POLICY_LEVEL: Record<string, string> = {
  OFF: '꺼짐',
  L1: 'L1 단일 시험',
  L2: 'L2 제작',
}

/** AI 실행 모드(V28). 역할(작성·검수)과 실제 실행 AI는 따로 기록된다. */
export const ENGINE_MODE: Record<string, string> = {
  AUTO: '자동 전환',
  HYBRID: '고정 혼합(Claude 작성 · Codex 검수)',
  CLAUDE_ONLY: 'Claude만 사용',
  CODEX_ONLY: 'Codex만 사용',
}

export const ENGINE_MODE_HELP: Record<string, string> = {
  AUTO: '둘 다 가능하면 Claude가 작성하고 Codex가 검수합니다. 한쪽을 쓸 수 없으면 남은 AI가 작성과 검수를 모두 맡고, 둘 다 쓸 수 없으면 제작이 대기합니다.',
  HYBRID: '항상 Claude가 작성하고 Codex가 검수합니다. 어느 한쪽을 쓸 수 없으면 제작이 대기합니다.',
  CLAUDE_ONLY: 'Claude가 작성과 검수를 모두 맡습니다. 이미지·영상 검수(Vision)는 Claude Vision 모델과 시험 증거가 실행 정책에 승인된 경우 Claude가 맡고, 승인되지 않았으면 대기합니다.',
  CODEX_ONLY: 'Codex가 작성과 검수를 모두 맡습니다.',
}

export const ENGINE_REASON: Record<string, string> = {
  OPERATOR: '운영자 지정',
  USAGE_LIMIT: '사용 한도 응답',
}

export function label(map: Record<string, Label>, value: string): Label {
  return map[value] ?? of(value, 'neutral')
}

export function text(map: Record<string, string>, value: string | null | undefined): string {
  if (value === null || value === undefined) {
    return '—'
  }
  return map[value] ?? value
}
