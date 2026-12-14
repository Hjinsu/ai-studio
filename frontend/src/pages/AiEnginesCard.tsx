import { useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import type { operations } from '../api/generated/schema'
import { request } from '../api/http'
import { invalidateSessionQueries, useSessionMutation } from '../api/useSessionMutation'
import { ENGINE_MODE, ENGINE_MODE_HELP, ENGINE_REASON, text } from '../lib/labels'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { ConfirmDialog } from '../ui/Dialog'
import { DateTime } from '../ui/Display'
import { DateTimePicker, FormField, Input, Select } from '../ui/Form'
import { InlineNotice, QueryView } from '../ui/States'
import { StatusBadge } from '../ui/StatusBadge'

type Overview = operations['getAiEngines']['responses'][200]['content']['application/json']
type Engine = Overview['engines'][number]
type Mode = Overview['defaultMode']

const key = ['operating-worker', 'ai-engines'] as const
const path = '/api/v1/operating-worker/ai-engines'
const NAMES: Record<string, string> = { CLAUDE: 'Claude', CODEX: 'Codex' }

/** AI 실행 모드와 AI별 사용 가능 상태(V2-05C 자동 전환). 실제 실행·유료 호출 승인과는 별개다. */
export function AiEnginesCard() {
  const query = useQuery({ queryKey: key, queryFn: () => request<Overview>('GET', path) })
  return (
    <Card title="AI 실행">
      <QueryView query={query} rows={3}>
        {(overview) => <Engines overview={overview} />}
      </QueryView>
    </Card>
  )
}

function Engines({ overview }: { overview: Overview }) {
  const waiting = overview.engines.every((engine) => !engine.eligible)
  return (
    <div className="grid gap-5">
      <DefaultMode key={overview.version} overview={overview} />
      {waiting && (
        <InlineNotice tone="warning">사용할 수 있는 AI가 없어 제작이 대기합니다. AI 하나를 복구하면 이어서 진행합니다.</InlineNotice>
      )}
      <ul className="grid gap-3">
        {overview.engines.map((engine) => (
          <EngineRow key={`${engine.engine}-${engine.version}`} engine={engine} />
        ))}
      </ul>
      <p className="text-xs text-muted">
        한도 우회를 위한 계정 변경이나 유료 API 전환은 하지 않습니다. 실제 실행에는 AI별 승인이 따로 필요합니다.
      </p>
    </div>
  )
}

function DefaultMode({ overview }: { overview: Overview }) {
  const client = useQueryClient()
  const [mode, setMode] = useState<Mode>(overview.defaultMode)
  const save = useSessionMutation({
    mutationFn: () => request<Overview>('POST', `${path}/default-mode`, { body: { version: overview.version, mode } }),
    onSuccess: async (_result, _variables, generation) => {
      await invalidateSessionQueries(client, generation, key)
    },
  })
  return (
    <div className="grid gap-2">
      <div className="flex flex-wrap items-end gap-3">
        <FormField label="새 요청의 실행 모드" hint={ENGINE_MODE_HELP[mode]} className="min-w-0 flex-1 basis-64">
          <Select value={mode} onChange={(event) => setMode(event.target.value as Mode)}>
            {Object.keys(ENGINE_MODE).map((value) => (
              <option key={value} value={value}>
                {ENGINE_MODE[value]}
              </option>
            ))}
          </Select>
        </FormField>
        <Button variant="secondary" loading={save.isPending} disabled={mode === overview.defaultMode} onClick={() => save.mutate()}>
          모드 저장
        </Button>
      </div>
      <p className="text-xs text-muted">진행 중인 요청은 시작할 때의 모드를 유지합니다.</p>
      {save.isError && <InlineNotice tone="danger">모드를 저장하지 못했습니다. 화면을 새로 고친 뒤 다시 시도하세요.</InlineNotice>}
    </div>
  )
}

function EngineRow({ engine }: { engine: Engine }) {
  const client = useQueryClient()
  const [open, setOpen] = useState(false)
  const [note, setNote] = useState('')
  const [resetAt, setResetAt] = useState('')
  const name = NAMES[engine.engine] ?? engine.engine
  const done = async (_result: Overview, _variables: void, generation: AbortSignal) => {
    await invalidateSessionQueries(client, generation, key)
    setOpen(false)
  }
  const unavailable = useSessionMutation({
    mutationFn: () =>
      request<Overview>('POST', `${path}/${engine.engine}/unavailable`, {
        body: {
          version: engine.version,
          ...(note.trim() ? { note: note.trim() } : {}),
          ...(resetAt ? { resetAt: new Date(resetAt).toISOString() } : {}),
        },
      }),
    onSuccess: done,
  })
  const restore = useSessionMutation({
    mutationFn: () => request<Overview>('POST', `${path}/${engine.engine}/available`, { body: { version: engine.version } }),
    onSuccess: done,
  })
  const available = engine.state === 'AVAILABLE'
  return (
    <li className="grid gap-2 rounded-lg border border-line p-4">
      <div className="flex flex-wrap items-center gap-2">
        <span className="font-medium text-text">{name}</span>
        <StatusBadge tone={available ? 'success' : engine.eligible ? 'primary' : 'warning'}>
          {available ? '사용 가능' : engine.eligible ? '재설정 시각 지남 · 다음 실행에서 확인' : '사용 불가'}
        </StatusBadge>
        {!available && <span className="text-xs text-muted">{text(ENGINE_REASON, engine.reason)}</span>}
      </div>
      {!available && (
        <dl className="grid gap-1 text-sm">
          <div className="flex flex-wrap gap-2">
            <dt className="text-muted">재설정 시각</dt>
            <dd>
              <DateTime value={engine.resetAt} />
            </dd>
          </div>
          {engine.note && (
            <div className="flex flex-wrap gap-2">
              <dt className="text-muted">메모</dt>
              <dd className="min-w-0 break-words">{engine.note}</dd>
            </div>
          )}
        </dl>
      )}
      <div>
        {available ? (
          <Button variant="secondary" onClick={() => setOpen(true)}>
            사용 불가로 표시
          </Button>
        ) : (
          <Button variant="secondary" loading={restore.isPending} onClick={() => restore.mutate()}>
            사용 가능으로 복구
          </Button>
        )}
      </div>
      {restore.isError && <InlineNotice tone="danger">복구하지 못했습니다. 화면을 새로 고친 뒤 다시 시도하세요.</InlineNotice>}
      <ConfirmDialog
        open={open}
        onCancel={() => setOpen(false)}
        title={`${name}을(를) 사용 불가로 표시하시겠습니까?`}
        confirmLabel="사용 불가로 표시"
        onConfirm={() => unavailable.mutate()}
        busy={unavailable.isPending}
        tone="primary"
      >
        <div className="grid gap-4">
          <p className="text-sm text-muted">
            새로 시작하는 작업부터 다른 AI를 씁니다. 이미 승인된 결과와 생성된 미디어는 그대로 둡니다. 재설정 시각이 지나면 다음 실행에서
            실제로 사용할 수 있는지 다시 확인합니다.
          </p>
          <FormField label="메모" optional>
            <Input value={note} maxLength={200} onChange={(event) => setNote(event.target.value)} />
          </FormField>
          <FormField label="재설정 시각" optional hint="비우면 직접 복구할 때까지 사용하지 않습니다.">
            <DateTimePicker value={resetAt} onChange={(event) => setResetAt(event.target.value)} />
          </FormField>
          {unavailable.isError && <InlineNotice tone="danger">저장하지 못했습니다. 재설정 시각은 미래여야 합니다.</InlineNotice>}
        </div>
      </ConfirmDialog>
    </li>
  )
}
