import { useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { policyErrorText, policyKey, policyProblems, type EngineName, type PolicyLevel as Level, type PolicyOverview } from '../api/realWorker'
import { request } from '../api/http'
import { invalidateSessionQueries, useSessionMutation } from '../api/useSessionMutation'
import { POLICY_LEVEL } from '../lib/labels'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { ConfirmDialog } from '../ui/Dialog'
import { DateTime } from '../ui/Display'
import { DateTimePicker, FormField, Input, Select } from '../ui/Form'
import { InlineNotice, QueryView } from '../ui/States'
import { StatusBadge } from '../ui/StatusBadge'

const path = '/api/v1/operating-worker/execution-policy'
const NAMES: Record<string, string> = { CLAUDE: 'Claude', CODEX: 'Codex' }

/** datetime-local 입력값(브라우저 시간대). */
function localInput(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`
}

/** 실제 실행(REAL) 정책 L1·L2의 조회와 승인(V2-05C). 승인 판단은 서버가 하고, 화면은 거부 사유를 미리 보여 준다. */
export function ExecutionPolicyCard() {
  const query = useQuery({ queryKey: policyKey, queryFn: () => request<PolicyOverview>('GET', path) })
  return (
    <Card title="실행 정책" description="실제 AI 실행(REAL)을 L1 단일 시험 → L2 제작 순서로 승인합니다. 유료 발송은 지출 제어와 예산이 따로 막습니다.">
      <QueryView query={query} rows={4}>
        {(policy) => <Policy key={policy.version} policy={policy} />}
      </QueryView>
    </Card>
  )
}

function Policy({ policy }: { policy: PolicyOverview }) {
  const client = useQueryClient()
  const ready = policy.engineStates.filter((state) => state.ready).map((state) => state.engine)
  const [level, setLevel] = useState<Level>(policy.level === 'L1' && policy.trialCompleted ? 'L2' : 'L1')
  const [sha, setSha] = useState(policy.readinessSha256 ?? '')
  const [expires, setExpires] = useState(() =>
    localInput(policy.active && policy.expiresAt ? new Date(policy.expiresAt) : new Date(Date.now() + 6 * 24 * 3600 * 1000)),
  )
  const [engines, setEngines] = useState<EngineName[]>(policy.level !== 'OFF' ? policy.engines : ready.length ? ready : ['CLAUDE'])
  const [asking, setAsking] = useState<'approve' | 'off' | null>(null)
  const done = async (_result: unknown, _variables: void, generation: AbortSignal) => {
    await invalidateSessionQueries(client, generation, policyKey)
    setAsking(null)
  }
  const approve = useSessionMutation({
    mutationFn: () =>
      request('POST', path, {
        body: { version: policy.version, level, readinessSha256: sha, expiresAt: new Date(expires).toISOString(), engines },
      }),
    onSuccess: done,
  })
  const off = useSessionMutation({
    mutationFn: () => request('POST', path, { body: { version: policy.version, level: 'OFF' } }),
    onSuccess: done,
  })
  const problems = policyProblems(policy, level, sha, expires, engines)
  const live = policy.level !== 'OFF' && policy.active
  const toggle = (engine: EngineName, on: boolean) =>
    setEngines((current) => (on ? [...current.filter((e) => e !== engine), engine] : current.filter((e) => e !== engine)))

  return (
    <div className="grid gap-5">
      <dl className="grid gap-2 text-sm @xl:grid-cols-2">
        <div className="flex flex-wrap items-center gap-2">
          <dt className="text-muted">현재 정책</dt>
          <dd className="flex flex-wrap gap-2">
            <StatusBadge tone={live ? 'success' : policy.level === 'OFF' ? 'neutral' : 'warning'}>
              {POLICY_LEVEL[policy.level] ?? policy.level}
              {policy.level !== 'OFF' && !policy.active ? ' · 만료됨' : ''}
            </StatusBadge>
            <span className="num text-muted">version {policy.version}</span>
          </dd>
        </div>
        <div className="flex flex-wrap gap-2">
          <dt className="text-muted">만료</dt>
          <dd>{policy.expiresAt ? <DateTime value={policy.expiresAt} /> : '없음'}</dd>
        </div>
        <div className="flex flex-wrap gap-2">
          <dt className="text-muted">승인된 AI</dt>
          <dd>{policy.level === 'OFF' ? '없음' : policy.engines.map((e) => NAMES[e] ?? e).join(', ')}</dd>
        </div>
        <div className="flex flex-wrap gap-2">
          <dt className="text-muted">실행 환경</dt>
          <dd>
            <StatusBadge tone={policy.environmentReady ? 'success' : 'warning'}>
              {policy.environmentReady ? '준비됨' : '준비 안 됨'}
            </StatusBadge>
          </dd>
        </div>
        <div className="flex min-w-0 flex-wrap gap-2 @xl:col-span-2">
          <dt className="text-muted">등록된 준비 근거</dt>
          <dd className="num min-w-0 break-all">{policy.readinessSha256 ?? '등록되지 않음'}</dd>
        </div>
      </dl>

      <ul className="grid gap-2 text-sm" aria-label="AI별 준비 상태">
        {policy.engineStates.map((state) => (
          <li key={state.engine} className="flex flex-wrap items-center gap-2">
            <span className="w-16 shrink-0 font-medium">{NAMES[state.engine] ?? state.engine}</span>
            <StatusBadge tone={state.ready ? 'success' : 'warning'}>{state.ready ? '구독 확인·CLI 고정 유효' : '실행 준비 안 됨'}</StatusBadge>
            <StatusBadge tone={state.visionModel ? 'success' : 'neutral'}>
              {state.visionModel ? `Vision 승인 · ${state.visionModel}` : 'Vision 미승인'}
            </StatusBadge>
          </li>
        ))}
      </ul>

      {policy.level === 'L1' && (
        <InlineNotice tone={policy.trialCompleted ? 'primary' : 'neutral'}>
          {policy.trialCompleted
            ? 'L1 단일 시험이 성공했습니다. 이제 L2를 승인할 수 있습니다.'
            : policy.trialGranted
              ? 'L1 단일 시험이 진행 중입니다. 시험이 성공하면 L2를 승인할 수 있습니다.'
              : '제작 요청 하나를 만든 뒤, 요청 상세의 자동 진행 카드에서 L1 단일 시험을 시작하세요.'}
        </InlineNotice>
      )}

      <div className="grid gap-4 rounded-lg border border-line p-4">
        <div className="grid gap-4 @xl:grid-cols-2">
          <FormField label="승인 단계" hint="L1은 요청 하나의 한 단계만, L2는 이후 새로 시작한 요청 전체를 승인합니다.">
            <Select value={level} onChange={(event) => setLevel(event.target.value as Level)}>
              <option value="L1">{POLICY_LEVEL.L1}</option>
              <option value="L2">{POLICY_LEVEL.L2}</option>
            </Select>
          </FormField>
          <FormField label="만료 시각" hint="구독 확인 만료보다 늦지 않게 정합니다.">
            <DateTimePicker value={expires} onChange={(event) => setExpires(event.target.value)} />
          </FormField>
        </div>
        <FormField label="준비 근거 SHA-256" hint="register-readiness가 출력한 값입니다. 등록된 값이 있으면 미리 채웁니다.">
          <Input value={sha} spellCheck={false} autoComplete="off" maxLength={64} onChange={(event) => setSha(event.target.value.trim().toLowerCase())} />
        </FormField>
        <fieldset className="grid gap-2">
          <legend className="mb-1 text-sm font-medium">승인할 AI</legend>
          {policy.engineStates.map((state) => (
            <label key={state.engine} className="flex items-center gap-2.5 text-base">
              <input
                type="checkbox"
                className="size-4 accent-[var(--c-primary)]"
                checked={engines.includes(state.engine)}
                onChange={(event) => toggle(state.engine, event.target.checked)}
              />
              <span>{NAMES[state.engine] ?? state.engine}</span>
              {!state.ready && <span className="text-xs text-muted">실행 준비 안 됨</span>}
            </label>
          ))}
          <p className="text-xs text-muted">승인하지 않은 AI는 실제 실행에 쓰이지 않습니다. Claude만 쓰려면 Claude만 고르세요.</p>
        </fieldset>
        {problems.length > 0 && (
          <InlineNotice tone="warning">
            <ul className="grid gap-1">
              {problems.map((problem) => (
                <li key={problem}>{problem}</li>
              ))}
            </ul>
          </InlineNotice>
        )}
        <div className="flex flex-wrap gap-2">
          <Button variant="risk" disabled={problems.length > 0} onClick={() => { approve.reset(); setAsking('approve') }}>
            {level === 'L2' ? 'L2 승인…' : 'L1 승인…'}
          </Button>
          {policy.level !== 'OFF' && (
            <Button variant="danger" onClick={() => { off.reset(); setAsking('off') }}>
              정책 끄기…
            </Button>
          )}
        </div>
      </div>

      <ConfirmDialog
        open={asking === 'approve'}
        onCancel={() => setAsking(null)}
        title={`실행 정책을 ${POLICY_LEVEL[level]}(으)로 승인하시겠습니까?`}
        confirmLabel="승인"
        tone="risk"
        busy={approve.isPending}
        onConfirm={() => approve.mutate()}
      >
        <p className="text-sm text-muted">
          {level === 'L2'
            ? '승인 이후 새로 시작한 제작 요청은 사람의 단계별 승인 없이 끝까지 실제 AI로 진행합니다. 유료 발송은 지출 제어와 예산 한도를 그대로 따릅니다.'
            : 'L1은 제작 요청 하나의 지정한 단계 하나만 실제 AI로 실행할 수 있게 합니다.'}
        </p>
        <p className="mt-2 text-sm">승인 AI: {engines.map((e) => NAMES[e] ?? e).join(', ')}</p>
        {approve.isError && <InlineNotice tone="danger">{policyErrorText(approve.error)}</InlineNotice>}
      </ConfirmDialog>
      <ConfirmDialog
        open={asking === 'off'}
        onCancel={() => setAsking(null)}
        title="실행 정책을 끄시겠습니까?"
        confirmLabel="정책 끄기"
        tone="danger"
        busy={off.isPending}
        onConfirm={() => off.mutate()}
      >
        <p className="text-sm text-muted">진행 중인 실제 실행 승인을 모두 철회합니다. 다시 켜려면 L1부터 새로 승인해야 합니다.</p>
        {off.isError && <InlineNotice tone="danger">{policyErrorText(off.error)}</InlineNotice>}
      </ConfirmDialog>
    </div>
  )
}
