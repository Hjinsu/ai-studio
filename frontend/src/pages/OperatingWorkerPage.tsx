import { useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import type { operations } from '../api/generated/schema'
import { request } from '../api/http'
import { invalidateSessionQueries, useSessionMutation } from '../api/useSessionMutation'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { ConfirmDialog } from '../ui/Dialog'
import { PageHeader } from '../ui/PageHeader'
import { InlineNotice, QueryView } from '../ui/States'
import { StatusBadge } from '../ui/StatusBadge'
import { AiEnginesCard } from './AiEnginesCard'
import { ExecutionPolicyCard } from './ExecutionPolicyCard'

type WorkerStatus = operations['getOperatingWorkerStatus']['responses'][200]['content']['application/json']

const key = ['operating-worker'] as const
const path = '/api/v1/operating-worker'

export function OperatingWorkerPage() {
  const query = useQuery({ queryKey: key, queryFn: () => request<WorkerStatus>('GET', path) })

  return (
    <div className="grid gap-5">
      <PageHeader title="운영 Worker" description="등록된 운영 PC의 실행 환경, 이번 기동의 시작 확인, 작업에 쓸 AI와 실제 실행 정책을 관리합니다." />
      <Card title="시작 확인">
        <QueryView query={query} rows={2}>
          {(status) => <Startup key={status.bootId} status={status} />}
        </QueryView>
      </Card>
      <AiEnginesCard />
      <ExecutionPolicyCard />
    </div>
  )
}

function Startup({ status }: { status: WorkerStatus }) {
  const client = useQueryClient()
  const [open, setOpen] = useState(false)
  const confirmation = useSessionMutation({
    mutationFn: () => request<WorkerStatus>('POST', `${path}/start-confirmation`, { body: { bootId: status.bootId } }),
    onSuccess: async (_result, _variables, generation) => {
      await invalidateSessionQueries(client, generation, key)
      setOpen(false)
    },
  })
  return (
    <div className="grid gap-3">
      <div className="flex flex-wrap items-center gap-2">
        <StatusBadge tone={status.environmentReady ? 'success' : 'warning'}>
          {status.environmentReady ? '실행 환경 확인됨' : '운영 환경 확인 필요'}
        </StatusBadge>
        <StatusBadge tone={status.startConfirmed ? 'success' : 'neutral'}>
          {status.startConfirmed ? '이번 기동 확인됨' : '시작 확인 대기'}
        </StatusBadge>
      </div>
      {!status.environmentReady && <InlineNotice tone="warning">운영 PC 등록과 설정된 파일 및 저장소를 확인하세요.</InlineNotice>}
      <div>
        <Button disabled={!status.environmentReady || status.startConfirmed} onClick={() => setOpen(true)}>
          이번 기동 확인
        </Button>
      </div>
      <ConfirmDialog
        open={open}
        onCancel={() => setOpen(false)}
        title="이번 기동을 확인하시겠습니까?"
        confirmLabel="기동 확인"
        onConfirm={() => confirmation.mutate()}
        busy={confirmation.isPending}
        tone="primary"
      >
        <p className="text-sm text-muted">현재 운영 PC의 기동만 확인합니다. 작업 실행 및 유료 발송에는 각각 별도의 승인이 필요합니다.</p>
        {confirmation.isError && <InlineNotice tone="danger">시작 확인에 실패했습니다. 환경을 다시 확인하세요.</InlineNotice>}
      </ConfirmDialog>
    </div>
  )
}
