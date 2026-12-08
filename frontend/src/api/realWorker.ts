import { ApiError } from './client'
import type { operations } from './generated/schema'

/** 실제 실행(REAL) 정책과 요청별 승인의 조회 타입·키와 화면 점검(V2-05C). 승인 판단은 서버가 한다. */
export type PolicyOverview = operations['getRealWorkerPolicy']['responses'][200]['content']['application/json']
export type PolicyLevel = PolicyOverview['level']
export type EngineName = PolicyOverview['engineStates'][number]['engine']

export const policyKey = ['operating-worker', 'execution-policy'] as const
const NAMES: Record<string, string> = { CLAUDE: 'Claude', CODEX: 'Codex' }

/** 준비 근거 문서의 무결성 상태(서버가 문서를 직접 해시해 등록값과 비교한다). */
export const EVIDENCE: Record<PolicyOverview['evidenceState'], { label: string; ok: boolean; blocks: boolean; problem?: string }> = {
  MATCHES: { label: '등록된 준비 근거와 문서 일치', ok: true, blocks: false },
  UNCONFIGURED: { label: '준비 근거 등록됨(문서 위치 미설정)', ok: true, blocks: false },
  UNREGISTERED: {
    label: '준비 근거 미등록', ok: false, blocks: true,
    problem: '준비 근거가 아직 등록되지 않았습니다. 준비 근거 문서를 확인해 등록한 뒤 승인할 수 있습니다.',
  },
  MISSING: {
    label: '준비 근거 문서를 읽을 수 없음', ok: false, blocks: true,
    problem: '준비 근거 문서를 찾거나 읽을 수 없습니다. 문서 위치를 확인하세요.',
  },
  CHANGED: {
    label: '등록 이후 문서가 변경됨', ok: false, blocks: true,
    problem: '준비 근거 문서가 등록 이후 변경되었습니다. 변경 내용을 확인해 다시 등록한 뒤 승인하세요.',
  },
}

/** 선택한 값으로 서버가 거부할 사유(서버 판단과 같은 조건을 화면에서 미리 점검한다). */
export function policyProblems(policy: PolicyOverview, level: PolicyLevel, expires: string, engines: EngineName[]): string[] {
  const problems: string[] = []
  const evidence = EVIDENCE[policy.evidenceState]
  if (!policy.readinessSha256 || evidence.blocks) problems.push(evidence.problem ?? EVIDENCE.UNREGISTERED.problem!)
  if (!policy.environmentReady) {
    problems.push('실행 환경이 준비되지 않았습니다. 이번 기동 확인, 운영 PC 등록, 구독 확인과 CLI 고정을 확인하세요.')
  }
  if (!expires || !(Date.parse(expires) > Date.now())) problems.push('만료 시각은 지금보다 뒤여야 합니다.')
  if (engines.length === 0) problems.push('승인할 AI를 하나 이상 고르세요.')
  for (const engine of engines) {
    if (!policy.engineStates.find((state) => state.engine === engine)?.ready) {
      problems.push(`${NAMES[engine]}의 구독 확인 또는 CLI 고정이 유효하지 않습니다.`)
    }
  }
  if (level === 'L2' && !(policy.level === 'L1' && policy.active && policy.trialCompleted)) {
    problems.push('L2는 현재 L1 정책에서 단일 시험이 성공한 뒤에만 승인할 수 있습니다.')
  }
  return problems
}

/** 서버 거부를 한국어로 바꾼다. 선행 조건 거부는 화면에서 점검한 사유를 함께 보여 준다. */
export function policyErrorText(error: unknown): string {
  if (error instanceof ApiError) {
    const code = error.body?.code
    // PREREQUISITE_NOT_MET도 409로 오므로 코드부터 본다
    if (code === 'PREREQUISITE_NOT_MET') return '선행 조건을 충족하지 않아 승인하지 못했습니다. 아래 점검 항목을 확인하세요.'
    if (code === 'RESOURCE_CONFLICT') return '다른 곳에서 정책이 바뀌었습니다. 화면을 새로 고친 뒤 다시 시도하세요.'
    if (error.status === 400) return '입력 형식이 올바르지 않습니다. 만료 시각을 확인하세요.'
    if (error.status === 403) return '관리자만 실행 정책을 바꿀 수 있습니다.'
  }
  return '실행 정책을 저장하지 못했습니다. 잠시 후 다시 시도하세요.'
}

export type RealGrant = operations['getRealWorkerRequestGrant']['responses'][200]['content']['application/json']

export const realGrantKey = (id: string) => ['production-request', id, 'real-grant'] as const
export const realGrantPath = (id: string) => `/api/v1/operating-worker/requests/${id}/real-grant`

