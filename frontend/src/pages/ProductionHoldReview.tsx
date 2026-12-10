import { useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { ApiError } from '../api/client'
import { assertSession } from '../api/http'
import {
  decideProductionHold,
  getProductionHold,
  holdKey,
  mediaUrl,
  planningKey,
  productionKey,
  type ProductionHold,
} from '../api/production'
import { invalidateSessionQueries, useSessionMutation } from '../api/useSessionMutation'
import { text } from '../lib/labels'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { ConfirmDialog } from '../ui/Dialog'
import { FormField, Textarea } from '../ui/Form'
import { ErrorState, InlineNotice, QueryView } from '../ui/States'
import { useToast } from '../ui/toast-context'
import { STAGE, STEP_ERROR } from './ProductionRequestLabels'

const TITLE = '사용자 확인 대기'

/** 사람의 결정을 기다리는 v2-media-3 요청. 화면에 보인 대상(해시) 하나에만 결정이 적용된다. */
export function ProductionHoldReview({ requestId }: { requestId: string }) {
  const query = useQuery({
    queryKey: holdKey(requestId),
    queryFn: () => getProductionHold(requestId),
    retry: (failures, error) => !(error instanceof ApiError && error.status === 404) && failures < 2,
  })
  if (query.error instanceof ApiError && query.error.status === 404) {
    return null
  }
  return (
    <Card title={TITLE} description="아래 대상에 대한 결정만 적용됩니다. 한도와 재시도 횟수는 늘어나지 않습니다.">
      <QueryView query={query} rows={2}>
        {(hold) => <Decision key={`${hold.code}/${hold.subjectSha256}`} requestId={requestId} hold={hold} />}
      </QueryView>
    </Card>
  )
}

function Decision({ requestId, hold }: { requestId: string; hold: ProductionHold }) {
  const client = useQueryClient()
  const toast = useToast()
  const [reason, setReason] = useState('')
  const [asking, setAsking] = useState<'continue' | 'end' | null>(null)
  const decision = useSessionMutation({
    mutationFn: (approve: boolean) => decideProductionHold(requestId, {
      code: hold.code, subjectSha256: hold.subjectSha256, approve, reason: reason.trim(),
    }),
    onSuccess: async (_result, approve, generation) => {
      assertSession(generation)
      setAsking(null)
      toast.success(approve ? '결정을 기록했습니다. 제작을 이어서 진행합니다.' : '제작 요청을 종료했습니다.', generation)
      await invalidateSessionQueries(client, generation, productionKey(requestId), holdKey(requestId),
        planningKey(requestId))
    },
  })
  const ask = (next: 'continue' | 'end') => {
    decision.reset()
    setAsking(next)
  }
  const omitFoley = hold.code === 'MEDIA_EDIT_REVIEW_REQUIRED'
  return (
    <section className="grid min-w-0 gap-3">
      <InlineNotice tone="warning">
        {text(STAGE, hold.stage)} · {STEP_ERROR[hold.code] ?? hold.code}
      </InlineNotice>
      {omitFoley && (
        <p className="break-words text-sm">생략 검토 대상 {hold.subject.split(':').slice(2).join(':')}</p>
      )}
      <p className="num text-xs break-all text-muted">{hold.subject} · SHA-256 {hold.subjectSha256}</p>
      {hold.script && (
        <div className="grid gap-1 text-sm">
          <h3 className="font-medium">확인할 대본</h3>
          <ol className="list-decimal pl-5">
            {hold.script.segments.map((segment) => <li key={segment.id} className="break-words">{segment.narration}</li>)}
          </ol>
        </div>
      )}
      {hold.requiredChecks.length > 0 && (
        <InlineNotice tone="danger">
          <span className="font-medium">필수 서버 검사를 통과하지 못해 승인할 수 없습니다.</span>
          <ul className="mt-1 list-disc pl-5">
            {hold.requiredChecks.map((check, index) => <li key={index} className="break-words">{check}</li>)}
          </ul>
        </InlineNotice>
      )}
      <Findings verdict={hold.verdict} />
      {hold.assetIds.map((assetId) => (
        <a key={assetId} className="text-sm underline" href={mediaUrl(requestId, assetId)} target="_blank" rel="noreferrer">
          확인할 파일 #{assetId} 열기
        </a>
      ))}
      <FormField label="결정 근거">
        <Textarea required maxLength={500} value={reason} onChange={(event) => setReason(event.target.value)} />
      </FormField>
      <div className="flex flex-wrap gap-2">
        {hold.approvable && (
          <Button variant="primary" disabled={!reason.trim()} onClick={() => ask('continue')}>{omitFoley ? '효과음 생략…' : '확인하고 계속…'}</Button>
        )}
        <Button variant="danger" disabled={!reason.trim()} onClick={() => ask('end')}>제작 종료…</Button>
      </div>
      <ConfirmDialog
        open={asking != null}
        title={asking === 'end' ? '이 제작을 종료할까요?' : omitFoley ? '효과음을 생략하고 계속할까요?' : '이 대상을 승인하고 계속할까요?'}
        confirmLabel={asking === 'end' ? '제작 종료' : omitFoley ? '생략하고 계속' : '승인하고 계속'}
        tone={asking === 'end' ? 'danger' : 'risk'}
        busy={decision.isPending}
        onConfirm={() => asking && decision.mutate(asking === 'continue')}
        onCancel={() => setAsking(null)}
      >
        <p>
          {asking === 'end'
            ? '되돌릴 수 없습니다. 이미 발생한 비용은 그대로 남습니다.'
            : omitFoley ? '현재 편집 계획에서 배치할 수 없는 중요 효과음을 생략합니다.'
            : '남은 제작 한도 안에서 다음 작업 비용이 예약될 수 있습니다.'}
        </p>
        {decision.error && <ErrorState error={decision.error} compact />}
      </ConfirmDialog>
    </section>
  )
}

function Findings({ verdict }: { verdict: ProductionHold['verdict'] }) {
  if (!verdict) {
    return null
  }
  const items = (value: unknown) => (Array.isArray(value) ? value.map(String) : [])
  const required = [...items(verdict.blockingIssues), ...items(verdict.revisionRequests)]
  const suggestions = items(verdict.suggestions)
  return (
    <div className="grid gap-1 text-sm">
      <h3 className="font-medium">검수 판정 · {String(verdict.verdict ?? '—')} {String(verdict.score ?? '')}</h3>
      <FindingList title={suggestions.length > 0 || 'suggestions' in verdict ? '필수 수정' : undefined} items={required} />
      <FindingList title="선택 개선 권고" items={suggestions} />
    </div>
  )
}

function FindingList({ title, items }: { title?: string; items: string[] }) {
  if (items.length === 0) {
    return null
  }
  return (
    <>
      {title && <p className="text-muted">{title}</p>}
      <ul className="list-disc pl-5">
        {items.map((finding, index) => <li key={index} className="break-words">{finding}</li>)}
      </ul>
    </>
  )
}
