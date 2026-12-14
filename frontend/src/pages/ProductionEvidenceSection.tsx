import { useQuery } from '@tanstack/react-query'
import { ApiError } from '../api/client'
import {
  evidenceKey,
  getProductionEvidence,
  isTerminal,
  type EvidenceDocument,
  type ProductionEvidencePack,
  type ProductionRequestDetail,
} from '../api/production'
import { Card } from '../ui/Card'
import { DataTable } from '../ui/DataTable'
import { DateTime } from '../ui/Display'
import { EmptyState, ErrorState, InlineNotice, LoadingSkeleton } from '../ui/States'
import { StatusBadge } from '../ui/StatusBadge'

const POLL_MS = 5_000

const TIER: Record<EvidenceDocument['tier'], { text: string; tone: 'success' | 'warning' | 'neutral' }> = {
  PEER_REVIEWED: { text: '동료 평가 논문', tone: 'success' },
  PREPRINT: { text: '사전 공개 논문', tone: 'warning' },
  REFERENCE: { text: '참고 자료', tone: 'neutral' },
  OTHER: { text: '기타', tone: 'neutral' },
}

const SOURCE: Record<EvidenceDocument['source'], string> = {
  OPENALEX: 'OpenAlex',
  CROSSREF: 'Crossref',
  ARXIV: 'arXiv',
  WIKIPEDIA: 'Wikipedia',
  OPERATOR: '운영자 등록',
}

const REASON: Record<string, string> = {
  NO_DOCUMENTS: '질문에 맞는 자료를 찾지 못했습니다.',
  NO_PEER_REVIEWED: '동료 평가 논문을 찾지 못했습니다. 사전 공개 논문이나 참고 자료만으로는 진행하지 않습니다.',
  REQUEST_CALL_LIMIT: '이 요청의 외부 조회 한도(30회)에 도달했습니다.',
  CANDIDATE_CALL_LIMIT: '이 후보의 외부 조회 한도에 도달했습니다.',
  CANDIDATE_LIMIT: '시도할 수 있는 후보 수(2개)에 도달했습니다.',
  CANDIDATE_MISSING: '후보 정보를 읽지 못했습니다.',
  TIME_LIMIT: '조회 시간 한도를 넘었습니다.',
  INTERRUPTED: '앱이 종료되어 조회가 중단되었습니다.',
}

/**
 * 자료 조사 근거(V2-05C, 읽기 전용): 서버가 무료 공개 학술 API에서 직접 수집해 이 요청에 고정한 문서 목록이다.
 * 후보마다 수집 결과(준비 또는 실패 사유)를 보여 주며, 문서 본문은 표시하지 않는다.
 */
export function EvidenceSection({ request }: { request: ProductionRequestDetail }) {
  const collecting = request.worker?.reason === 'EVIDENCE_COLLECTING'
  const expected = collecting || request.worker?.reason === 'EVIDENCE_UNAVAILABLE'
  const evidence = useQuery({
    queryKey: evidenceKey(request.id),
    queryFn: () => getProductionEvidence(request.id),
    retry: (failures, error) => !(error instanceof ApiError && error.status === 404) && failures < 2,
    refetchInterval: () => (isTerminal(request.status) || !collecting ? false : POLL_MS),
  })
  if (evidence.isPending) {
    return expected ? (
      <Card title="자료 조사 근거">
        <LoadingSkeleton rows={2} />
      </Card>
    ) : null
  }
  if (evidence.isError) {
    if (evidence.error instanceof ApiError && evidence.error.status === 404) {
      return null // 근거 묶음이 없는 이전 방식의 요청
    }
    return (
      <Card title="자료 조사 근거">
        <ErrorState error={evidence.error} onRetry={() => void evidence.refetch()} compact />
      </Card>
    )
  }
  const packs = evidence.data
  if (packs.length === 0 && !collecting && request.worker?.reason !== 'EVIDENCE_UNAVAILABLE') {
    return null // 자동 자료 수집을 쓰지 않는 요청
  }
  return (
    <Card title="자료 조사 근거" description="서버가 공개 학술 자료에서 직접 수집해 이 요청에 고정한 문서입니다. 인용은 이 문서에서만 허용됩니다.">
      <div className="grid grid-cols-1 gap-4">
        {collecting && <InlineNotice tone="primary">자료를 수집하고 있습니다. 끝나면 소재 선택이 이어집니다.</InlineNotice>}
        {request.worker?.reason === 'EVIDENCE_UNAVAILABLE' && (
          <InlineNotice tone="warning">
            근거 자료를 확보하지 못해 요청을 보류했습니다. 다른 소재로 바꾸지 않으며 자동으로 다시 조회하지 않습니다. 새 제작 요청을 만들거나 취소해 주세요.
          </InlineNotice>
        )}
        {packs.length === 0 && !collecting && <EmptyState title="수집된 근거가 없습니다" />}
        {packs.map((pack) => <PackView key={pack.candidateId} pack={pack} />)}
      </div>
    </Card>
  )
}

function PackView({ pack }: { pack: ProductionEvidencePack }) {
  const ready = pack.status === 'READY'
  return (
    <section aria-label={`후보 ${pack.candidateId} 근거`} className="grid grid-cols-1 gap-2">
      <div className="flex flex-wrap items-center gap-2">
        <StatusBadge tone={ready ? 'success' : 'danger'}>{ready ? '근거 준비됨' : '근거 없음'}</StatusBadge>
        <span className="font-medium">후보 {pack.candidateId}{pack.title ? ` · ${pack.title}` : ''}</span>
        <span className="text-xs text-muted"><DateTime value={pack.createdAt} /></span>
      </div>
      {!ready && <p className="text-sm text-muted">{REASON[pack.reason ?? ''] ?? pack.reason}</p>}
      {ready && (
        <DataTable<EvidenceDocument>
          caption={`후보 ${pack.candidateId} 근거 문서`}
          rows={pack.documents}
          rowKey={(document) => document.documentHash}
          columns={[
            {
              key: 'title',
              header: '문서',
              cell: (document) => (
                <a href={document.url} target="_blank" rel="noopener noreferrer" className="break-all text-primary underline">
                  {document.title}
                </a>
              ),
            },
            { key: 'tier', header: '등급', cell: (document) => <StatusBadge tone={TIER[document.tier].tone}>{TIER[document.tier].text}</StatusBadge> },
            { key: 'publisher', header: '발행처', hideBelow: 'md', cell: (document) => document.publisher },
            { key: 'source', header: '수집처', hideBelow: 'lg', cell: (document) => SOURCE[document.source] },
            { key: 'retrieved', header: '수집 시각', hideBelow: 'lg', cell: (document) => <DateTime value={document.retrievedAt} /> },
            { key: 'excerpts', header: '발췌', align: 'right', cell: (document) => <span className="num">{document.excerpts}개</span> },
          ]}
        />
      )}
    </section>
  )
}
