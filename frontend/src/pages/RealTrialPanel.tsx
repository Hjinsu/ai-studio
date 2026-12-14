import { useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { ApiError } from '../api/client'
import { request } from '../api/http'
import { automationKey, productionKey } from '../api/production'
import { invalidateSessionQueries, useSessionMutation } from '../api/useSessionMutation'
import { POLICY_LEVEL, type Tone } from '../lib/labels'
import { Button } from '../ui/Button'
import { ConfirmDialog } from '../ui/Dialog'
import { DateTime } from '../ui/Display'
import { InlineNotice } from '../ui/States'
import { StatusBadge } from '../ui/StatusBadge'
import { policyKey, realGrantKey, type RealGrant } from '../api/realWorker'

const TRIAL_TASKS = ['DISCOVER', 'RESEARCH', 'SCRIPT', 'SCENES', 'EDIT']
const STEP: Record<string, string> = {
  DISCOVER: '소재 발굴', RESEARCH: '조사', SCRIPT: '대본', SCENES: '장면 구성', EDIT: '최종 편집',
}

/** 이 요청의 실제 실행 승인 상태(L1 시험 / L2 제작)와 시험 결과. */
function grantStatus(grant: NonNullable<RealGrant['grant']>): { label: string; tone: Tone } {
  if (grant.level === 'L1') {
    if (grant.state === 'COMPLETED') {
      return grant.verified ? { label: '시험 성공', tone: 'success' } : { label: '시험 실패(결과 미검증)', tone: 'danger' }
    }
    if (grant.state === 'REVOKED') return { label: '시험 철회됨', tone: 'neutral' }
    if (grant.state === 'PAUSED') return { label: '시험 중 사람 확인 대기', tone: 'warning' }
    return { label: '시험 진행 중', tone: 'primary' }
  }
  if (grant.state === 'REVOKED') return { label: '제작 승인 철회됨', tone: 'neutral' }
  if (grant.state === 'COMPLETED') return { label: '제작 승인 완료', tone: 'success' }
  if (grant.state === 'PAUSED') return { label: '제작 중 사람 확인 대기', tone: 'warning' }
  return { label: '제작 승인됨', tone: 'primary' }
}

function trialErrorText(error: unknown): string {
  if (error instanceof ApiError) {
    const code = error.body?.code
    if (code === 'INVALID_STATE_TRANSITION' || error.status === 409) {
      return '시험을 승인하지 못했습니다. 이 정책 version에서 이미 다른 요청에 시험을 승인했거나, 현재 단계가 바뀌었거나, Worker가 이 요청을 처리 중입니다. 화면을 새로 고친 뒤 확인하세요.'
    }
    if (error.status === 403) return '관리자만 시험을 승인할 수 있습니다.'
    if (error.status === 404) return '요청을 찾을 수 없습니다.'
  }
  return '요청을 처리하지 못했습니다. 잠시 후 다시 시도하세요.'
}

/** 제작 요청 상세의 실제 실행 승인: L1 단일 시험 시작, 결과, 요청 승인 철회(V2-05C). 판단은 서버가 한다. */
export function RealTrialPanel({ requestId, real }: { requestId: string; real: RealGrant }) {
  const client = useQueryClient()
  const [asking, setAsking] = useState<'trial' | 'revoke' | null>(null)
  const done = async (_result: unknown, _variables: void, generation: AbortSignal) => {
    await invalidateSessionQueries(client, generation, realGrantKey(requestId), automationKey(requestId), productionKey(requestId), policyKey)
    setAsking(null)
  }
  const trial = useSessionMutation({
    mutationFn: () =>
      request('POST', `/api/v1/operating-worker/requests/${requestId}/single-trial`, {
        body: { task: real.currentTask, featureVersion: real.policyVersion, expiresAt: real.policyExpiresAt },
      }),
    onSuccess: done,
  })
  const revoke = useSessionMutation({
    mutationFn: () => request('POST', `/api/v1/operating-worker/requests/${requestId}/revoke`),
    onSuccess: done,
  })
  const grant = real.grant
  const step = real.currentTask ? (STEP[real.currentTask] ?? real.currentTask) : '없음'
  const trialable = real.policyLevel === 'L1' && real.policyActive && !grant && real.realProfile
    && real.currentTask !== null && TRIAL_TASKS.includes(real.currentTask) && real.policyExpiresAt !== null
  const status = grant ? grantStatus(grant) : null

  return (
    <div className="grid gap-3 rounded-lg border border-line p-4">
      <div className="flex flex-wrap items-center gap-2">
        <span className="text-sm text-muted">실행 정책</span>
        <StatusBadge tone={real.policyActive && real.policyLevel !== 'OFF' ? 'success' : 'neutral'}>
          {POLICY_LEVEL[real.policyLevel] ?? real.policyLevel}
          {real.policyLevel !== 'OFF' && !real.policyActive ? ' · 만료됨' : ''}
        </StatusBadge>
        <span className="text-sm text-muted">이 요청</span>
        <StatusBadge tone="neutral">
          {grant ? (grant.level === 'L1' ? 'L1 시험 요청' : 'L2 제작 요청') : '실제 실행 승인 없음'}
        </StatusBadge>
        {status && <StatusBadge tone={status.tone}>{status.label}</StatusBadge>}
      </div>
      <dl className="grid gap-1 text-sm">
        <div className="flex flex-wrap gap-2">
          <dt className="text-muted">현재 단계</dt>
          <dd>{step}</dd>
        </div>
        {grant?.level === 'L1' && (
          <div className="flex flex-wrap gap-2">
            <dt className="text-muted">시험 단계</dt>
            <dd>{grant.task ? (STEP[grant.task] ?? grant.task) : '-'}</dd>
          </div>
        )}
        {grant?.expiresAt && (
          <div className="flex flex-wrap gap-2">
            <dt className="text-muted">승인 만료</dt>
            <dd>
              <DateTime value={grant.expiresAt} />
            </dd>
          </div>
        )}
      </dl>
      {grant?.level === 'L1' && (
        <InlineNotice tone={grant.state === 'COMPLETED' && grant.verified ? 'primary' : 'neutral'}>
          {grant.state === 'COMPLETED' && grant.verified
            ? 'L2 승인에 필요한 시험이 끝났습니다. 운영 Worker 화면에서 L2를 승인하세요. L2는 이후 새로 시작한 요청에 적용됩니다.'
            : 'L2 승인에는 이 시험의 성공이 필요합니다.'}
        </InlineNotice>
      )}
      {!grant && real.policyLevel === 'L2' && real.policyActive && (
        <InlineNotice tone="neutral">L2 승인 이전에 시작한 요청입니다. L2 제작은 새로 시작한 요청에만 적용됩니다.</InlineNotice>
      )}
      {!grant && real.policyLevel === 'L1' && real.policyActive && !trialable && (
        <InlineNotice tone="warning">
          현재 단계({step})는 단일 시험 대상이 아니거나 요청이 진행 중이 아닙니다. 소재 발굴·조사·대본·장면 구성·최종 편집 단계에서만 시험할 수 있습니다.
        </InlineNotice>
      )}
      <div className="flex flex-wrap gap-2">
        {trialable && (
          <Button variant="primary" onClick={() => { trial.reset(); setAsking('trial') }}>
            L1 단일 시험 시작…
          </Button>
        )}
        {grant && (grant.state === 'ACTIVE' || grant.state === 'PAUSED') && (
          <Button variant="danger" onClick={() => { revoke.reset(); setAsking('revoke') }}>
            이 요청의 승인 철회…
          </Button>
        )}
      </div>
      <ConfirmDialog
        open={asking === 'trial'}
        onCancel={() => setAsking(null)}
        title={`${step} 단계를 L1 단일 시험으로 실행할까요?`}
        confirmLabel="시험 시작"
        tone="primary"
        busy={trial.isPending}
        onConfirm={() => trial.mutate()}
      >
        <p className="text-sm text-muted">
          이 요청의 {step} 단계 하나만 승인된 AI로 실제 실행합니다. 같은 정책 version에서 시험은 한 번만 승인할 수 있습니다.
        </p>
        {trial.isError && <InlineNotice tone="danger">{trialErrorText(trial.error)}</InlineNotice>}
      </ConfirmDialog>
      <ConfirmDialog
        open={asking === 'revoke'}
        onCancel={() => setAsking(null)}
        title="이 요청의 실제 실행 승인을 철회할까요?"
        confirmLabel="승인 철회"
        tone="danger"
        busy={revoke.isPending}
        onConfirm={() => revoke.mutate()}
      >
        <p className="text-sm text-muted">철회한 승인은 다시 살릴 수 없습니다. 실행 중이던 작업의 결과는 채택하지 않습니다.</p>
        {revoke.isError && <InlineNotice tone="danger">{trialErrorText(revoke.error)}</InlineNotice>}
      </ConfirmDialog>
    </div>
  )
}
