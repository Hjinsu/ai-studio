import { useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { approveCueReview, getCueReview, mediaUrl, productionKey, type MediaCueReview } from '../api/production'
import { invalidateSessionQueries, useSessionMutation } from '../api/useSessionMutation'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { FormField, Input } from '../ui/Form'
import { ErrorState, QueryView } from '../ui/States'

export function ProductionCueReview({ requestId }: { requestId: string }) {
  const query = useQuery({
    queryKey: ['production-cue-review', requestId],
    queryFn: () => getCueReview(requestId),
  })
  return (
    <Card title="효과음 위치 검수">
      <QueryView query={query} rows={2}>
        {(review) => <ReviewForm key={review.sourceSha256} requestId={requestId} review={review} />}
      </QueryView>
    </Card>
  )
}

function ReviewForm({ requestId, review }: { requestId: string; review: MediaCueReview }) {
  const [values, setValues] = useState<Record<string, string>>({})
  const queryClient = useQueryClient()
  const approval = useSessionMutation({
    mutationFn: (positions: Record<string, number>) =>
      approveCueReview(requestId, { sourceSha256: review.sourceSha256, positions }),
    onSuccess: async (_result, _positions, generation) => {
      await invalidateSessionQueries(queryClient, generation, productionKey(requestId),
        ['production-cue-review', requestId])
    },
  })
  return (
    <form className="grid gap-4" onSubmit={(event) => {
      event.preventDefault()
      approval.mutate(Object.fromEntries(review.cues.map((cue) => [cue.key, Number(values[cue.key])])))
    }}>
      {review.cues.map((cue) => (
        <div key={cue.key} className="grid gap-2">
          {cue.previewAssetId && (
            <video controls playsInline preload="metadata" className="w-full max-w-48 rounded-md"
              aria-label={`${cue.sceneId} 원본 클립`} src={mediaUrl(requestId, cue.previewAssetId)} />
          )}
          <FormField label={`${cue.sceneId} · ${cue.key} · ${cue.category}`}
            hint={`영상 시작부터 ${cue.fromMs}~${cue.toMs}ms 사이를 입력하세요.`}>
            <Input type="number" required min={cue.fromMs} max={cue.toMs} step={1}
              disabled={!!review.positions || approval.isPending}
              value={review.positions?.[cue.key] ?? values[cue.key] ?? ''}
              onChange={(event) => setValues({ ...values, [cue.key]: event.target.value })} />
          </FormField>
        </div>
      ))}
      {approval.error && <ErrorState compact error={approval.error} />}
      {!review.positions && <Button type="submit" loading={approval.isPending}>위치 승인 및 렌더 재개</Button>}
    </form>
  )
}
