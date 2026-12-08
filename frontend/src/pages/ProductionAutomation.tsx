import { useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { ApiError } from '../api/client'
import { assertSession, request } from '../api/http'
import {
  automationKey,
  getProductionAutomation,
  productionKey,
  resumeProductionAutomation,
  type ProductionAutomation as Automation,
} from '../api/production'
import { invalidateSessionQueries, useSessionMutation } from '../api/useSessionMutation'
import type { Tone } from '../lib/labels'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { ConfirmDialog } from '../ui/Dialog'
import { DateTime } from '../ui/Display'
import { ErrorState, InlineNotice, QueryView } from '../ui/States'
import { StatusBadge } from '../ui/StatusBadge'
import { useToast } from '../ui/toast-context'
import { realGrantKey, realGrantPath, type RealGrant } from '../api/realWorker'
import { RealTrialPanel } from './RealTrialPanel'

const STATE: Record<string, { label: string; tone: Tone }> = {
  ACTIVE: { label: '자동 진행 중', tone: 'primary' },
  PAUSED: { label: '사람 확인 대기', tone: 'warning' },
  COMPLETED: { label: '완료', tone: 'success' },
  REVOKED: { label: '철회됨', tone: 'neutral' },
}

const REASON: Record<string, string> = {
  WORKER_FAILED: 'Worker 실행이 실패해 자동 재시도 한도에 도달했습니다.',
  WORKER_UNCONFIRMED: '실행 중이던 CLI가 끝났는지 확인하지 못했습니다. 자동으로 다시 실행하지 않습니다.',
  WORKER_FILE_MISMATCH: '교환 폴더의 요청 파일이 서버 값과 다릅니다. 폴더 변경 여부를 확인하세요.',
  INSTRUCTIONS_UNAVAILABLE: '동결된 지시문을 전달할 수 없어 대기합니다.',
  WORKER_SELECT_INCOMPLETE: '소재 선택을 끝내지 못했습니다.',
  EVIDENCE_UNAVAILABLE: '근거 자료를 확보하지 못해 보류했습니다. 소재를 바꾸지 않으며 자동으로 다시 조회하지 않습니다.',
  EVIDENCE_COLLECTION_OFF: '자동 자료 수집이 꺼져 있어 근거가 필요한 이 요청을 진행할 수 없습니다.',
}

const BLOCKED: Record<string, string> = {
  REQUEST_ENDED: '요청이 이미 끝났거나 취소되었습니다.',
  LOCAL_WORKER_OFF: '이 앱에서 로컬 Worker가 꺼져 있습니다.',
  WORKER_BUSY: 'Worker가 이 요청의 교환을 처리하고 있습니다. 끝난 뒤 다시 확인하세요.',
}

const RUN_STATE: Record<string, string> = {
  AUTHORIZED: '허가됨', STARTING: '실행 중', RUNNING: '실행 중', EXITED: '종료', PUBLISHED: '결과 공개',
  ADOPTED: '채택', REJECTED: '거부', SUPERSEDED: '대체됨', CANCELLED: '취소', UNCONFIRMED: '종료 미확인',
}

const TASK: Record<string, string> = {
  DISCOVER: '소재 발굴', RESEARCH: '조사', SCRIPT: '대본', SCENES: '장면 구성', EDIT: '최종 편집', VISION: '시각 검수',
}

/** 로컬 Worker의 자동 진행 상태와, 보류된 자동 진행의 재개(V2-05C). */
export function ProductionAutomation({ requestId }: { requestId: string }) {
  const query = useQuery({
    queryKey: automationKey(requestId),
    queryFn: () => getProductionAutomation(requestId),
    retry: (failures, error) => !(error instanceof ApiError && error.status === 404) && failures < 2,
  })
  const real = useQuery({
    queryKey: realGrantKey(requestId),
    queryFn: () => request<RealGrant>('GET', realGrantPath(requestId)),
    retry: (failures, error) => !(error instanceof ApiError && error.status === 404) && failures < 2,
  })
  // not shown until known: most requests are not carried by the local Worker
  const hidden = query.isPending || query.data?.state === 'NONE'
    || (query.error instanceof ApiError && query.error.status === 404)
  // a live REAL request shows its execution approval even before any grant (to start the L1 single trial)
  const realView = real.data && (real.data.realProfile || real.data.grant) ? real.data : null
  if (hidden && !realView) {
    return null
  }
  return (
    <Card title="자동 진행 (로컬 Worker)" description="승인된 AI가 작성·검수·편집을 로컬 Worker로 이어서 실행합니다.">
      <div className="grid gap-4">
        {realView && <RealTrialPanel requestId={requestId} real={realView} />}
        {!hidden && (
          <QueryView query={query} rows={2}>
            {(automation) => <Body key={automation.version} requestId={requestId} automation={automation} />}
          </QueryView>
        )}
      </div>
    </Card>
  )
}

function Body({ requestId, automation }: { requestId: string; automation: Automation }) {
  const client = useQueryClient()
  const toast = useToast()
  const [asking, setAsking] = useState(false)
  const [confirmed, setConfirmed] = useState(false)
  const resume = useSessionMutation({
    mutationFn: () => resumeProductionAutomation(requestId, { version: automation.version, confirmEnded: confirmed }),
    onSuccess: async (_result, _variables, generation) => {
      assertSession(generation)
      setAsking(false)
      toast.success('자동 진행을 재개했습니다. 실패 횟수는 그대로 남습니다.', generation)
      await invalidateSessionQueries(client, generation, automationKey(requestId), productionKey(requestId))
    },
  })
  const state = STATE[automation.state] ?? { label: automation.state, tone: 'neutral' as Tone }
  const blocked = automation.blockedReason
  return (
    <section className="grid min-w-0 gap-3">
      <div className="flex flex-wrap items-center gap-2">
        <StatusBadge tone={state.tone}>{state.label}</StatusBadge>
        {automation.mode && <StatusBadge tone="neutral">{automation.mode === 'FAKE' ? 'fake 모드' : automation.mode}</StatusBadge>}
        {automation.busy && <StatusBadge tone="primary">교환 처리 중</StatusBadge>}
        {automation.edit && (
          <span className="text-sm text-muted">최종 편집 {automation.edit.revision}차 · {automation.edit.state}</span>
        )}
      </div>
      {automation.reason && (
        <InlineNotice tone="warning">{REASON[automation.reason] ?? automation.reason}</InlineNotice>
      )}
      <ul className="grid gap-1 text-sm" aria-label="작업별 실패 횟수">
        {automation.tasks.map((task) => (
          <li key={task.task} className="flex flex-wrap gap-2">
            <span className="w-24 shrink-0">{TASK[task.task] ?? task.task}</span>
            <span className="num text-muted">
              실패 {task.failureNo} · 자동 한도 {task.failureLimit} · 사람 승인 {task.approvedRetries}
            </span>
            {task.exhausted && <StatusBadge tone="warning">한도 도달</StatusBadge>}
          </li>
        ))}
      </ul>
      {automation.runs.length > 0 && (
        <details className="text-sm">
          <summary className="cursor-pointer">최근 실행 {automation.runs.length}건</summary>
          <ul className="mt-1 grid gap-1">
            {automation.runs.map((run) => (
              <li key={`${run.kind}-${run.jobId}-${run.attempt}-${run.role}-${run.state}`} className="num break-words text-muted">
                {run.kind === 'EDIT' ? '편집' : '교환'} #{run.jobId}/{run.attempt} · {run.role === 'CLAUDE' ? '작성' : '검수'}
                {run.engine ? ` (${run.engine === 'CLAUDE' ? 'Claude' : 'Codex'} 실행)` : ''} · {RUN_STATE[run.state] ?? run.state}
                {run.exitClass ? ` · ${run.exitClass}` : ''}
                {run.updatedAt && <> · <DateTime value={run.updatedAt} seconds /></>}
              </li>
            ))}
          </ul>
        </details>
      )}
      {automation.state === 'PAUSED' && (blocked ? (
        <InlineNotice tone="danger">
          지금은 재개할 수 없습니다: {BLOCKED[blocked] ?? (blocked.startsWith('NOT_RESUMABLE') ? '이 사유는 화면에서 재개할 수 없습니다.' : blocked)}
        </InlineNotice>
      ) : (
        <div className="flex flex-wrap gap-2">
          <Button variant="primary" onClick={() => { resume.reset(); setConfirmed(false); setAsking(true) }}>
            자동 진행 재개…
          </Button>
        </div>
      ))}
      <ConfirmDialog
        open={asking}
        title="자동 진행을 재개할까요?"
        confirmLabel="재개"
        tone="risk"
        busy={resume.isPending}
        confirmDisabled={automation.confirmationRequired && !confirmed}
        onConfirm={() => resume.mutate()}
        onCancel={() => setAsking(false)}
      >
        <p>한도에 도달한 작업은 한 번 더 실행됩니다. 실패 횟수는 줄지 않고 다시 실패하면 다시 멈춥니다.</p>
        {automation.confirmationRequired && (
          <label className="mt-3 flex items-start gap-2.5 text-base">
            <input
              type="checkbox"
              className="mt-1 size-4 accent-[var(--c-primary)]"
              checked={confirmed}
              onChange={(event) => setConfirmed(event.target.checked)}
            />
            <span>이전 실행(CLI 프로세스)이 끝났음을 확인했습니다.</span>
          </label>
        )}
        {resume.error && <ErrorState error={resume.error} compact />}
      </ConfirmDialog>
    </section>
  )
}
