import { useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { approveMotionReview, getMotionReview, mediaUrl, productionKey, type MediaMotionReview } from '../api/production'
import { invalidateSessionQueries, useSessionMutation } from '../api/useSessionMutation'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { FormField, Textarea } from '../ui/Form'
import { ErrorState, QueryView } from '../ui/States'

export function ProductionMotionReview({ requestId }: { requestId: string }) {
  const query = useQuery({
    queryKey: ['production-motion-review', requestId],
    queryFn: () => getMotionReview(requestId),
  })
  return (
    <Card title="피사체 움직임 검수" description="모든 대상 장면을 승인하면 기존 영상으로 렌더링을 재개합니다.">
      <QueryView query={query} rows={2}>
        {(review) => review.scenes.map((scene) => (
          <SceneReview key={`${review.sourceSha256}/${scene.sceneId}`} requestId={requestId} review={review} scene={scene} />
        ))}
      </QueryView>
    </Card>
  )
}

function SceneReview({ requestId, review, scene }: {
  requestId: string
  review: MediaMotionReview
  scene: MediaMotionReview['scenes'][number]
}) {
  const [reason, setReason] = useState('')
  const [deferred, setDeferred] = useState(false)
  const client = useQueryClient()
  const approval = useSessionMutation({
    mutationFn: () => approveMotionReview(requestId, {
      sourceSha256: review.sourceSha256, sceneId: scene.sceneId, reason: reason.trim(),
    }),
    onSuccess: async (_result, _input, generation) => {
      await invalidateSessionQueries(client, generation, productionKey(requestId), ['production-motion-review', requestId])
    },
  })
  const approved = review.approvals[scene.sceneId]
  return (
    <section className="grid gap-2">
      <h3>{scene.sceneId}</h3>
      <video controls playsInline preload="metadata" className="w-full max-w-48 rounded-md"
        aria-label={`${scene.sceneId} 검수 클립`} src={mediaUrl(requestId, scene.assetId)} />
      <p>원래 장면 계획 · {scene.visualDescription}</p>
      {scene.direction && <p>연출 · {scene.direction}</p>}
      <p>자동 검수 · 배경과 구분되는 피사체 움직임을 확인할 근거가 부족합니다.</p>
      {approved ? <p>승인됨 · {approved}</p> : deferred ? (
        <Button variant="secondary" onClick={() => setDeferred(false)}>보류한 장면 다시 검수</Button>
      ) : (
        <form className="grid gap-2" onSubmit={(event) => {
          event.preventDefault()
          if (reason.trim()) approval.mutate()
        }}>
          <FormField label={`${scene.sceneId} 승인 근거`}>
            <Textarea required maxLength={500} value={reason} onChange={(event) => setReason(event.target.value)} />
          </FormField>
          {approval.error && <ErrorState compact error={approval.error} />}
          <div className="flex flex-wrap gap-2">
            <Button type="submit" loading={approval.isPending} disabled={!reason.trim()}>움직임 승인</Button>
            <Button type="button" variant="secondary" disabled={approval.isPending}
              onClick={() => setDeferred(true)}>승인 보류</Button>
          </div>
        </form>
      )}
    </section>
  )
}
