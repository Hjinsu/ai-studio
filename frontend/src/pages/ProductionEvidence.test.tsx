import { screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { channels, csrf, error, health, me, mockApi, on, page, renderApp } from '../test/mockApi'

const allChannels = on('GET', '/api/v1/channels', 200, { ...page(channels), size: 100 })
const stages = ['DISCOVER', 'SELECT', 'RESEARCH', 'SCRIPT', 'SCENES', 'IMAGE', 'TTS', 'SUBTITLE', 'RENDER', 'METADATA', 'QC']

function detail(reason: string | null) {
  return {
    id: '42', channelId: '5', contentType: 'SHORTS', status: 'RUNNING', contentId: null, runId: null,
    cancelRequestedAt: null, limitKrw: '3000.000000', reservedKrw: '0', recognizedKrw: '0',
    steps: stages.map((stage) => ({
      stage, targetKey: 'video', inputGeneration: 1, status: stage === 'DISCOVER' ? 'SUCCEEDED' : 'PENDING',
      attempts: 0, lastErrorCode: null,
    })),
    worker: reason ? { stage: 'SELECT', reason } : null,
  }
}

const HASH = 'a'.repeat(64)
const packs = [
  { candidateId: 1, title: 'Magnet rain', status: 'FAILED', reason: 'NO_PEER_REVIEWED', packSha256: null,
    createdAt: '2026-12-08T03:00:00Z', documents: [] },
  { candidateId: 2, title: 'Floating ice', status: 'READY', reason: null, packSha256: 'b'.repeat(64),
    createdAt: '2026-12-08T03:01:00Z', documents: [
      { documentHash: HASH, source: 'OPENALEX', tier: 'PEER_REVIEWED', kind: 'ABSTRACT', title: 'Density anomaly of water',
        publisher: 'Journal of Water', url: 'https://doi.org/10.1/x', publishedOn: '2020-01-01', license: 'CC0',
        retrievedAt: '2026-12-08T03:00:30Z', excerpts: 1 },
    ] },
]

function api(reason: string | null, evidence: unknown, status = 200) {
  mockApi(me, csrf, health, allChannels,
    on('GET', '/api/v1/production-requests/42', 200, detail(reason)),
    on('GET', '/api/v1/production-requests/42/discovery', 404, error('RESOURCE_NOT_FOUND', 'none')),
    on('GET', '/api/v1/production-requests/42/evidence', status, evidence))
}

describe('Research evidence (V2-05C)', () => {
  it('lists the frozen documents with their tier and the reason a candidate was skipped', async () => {
    api(null, packs)
    renderApp('/production/42')
    const section = await screen.findByText('자료 조사 근거')
    const card = section.closest('section') ?? document.body
    expect(await within(card as HTMLElement).findByRole('link', { name: 'Density anomaly of water' }))
      .toHaveAttribute('href', 'https://doi.org/10.1/x')
    expect(screen.getByText('동료 평가 논문')).toBeInTheDocument()
    expect(screen.getByText(/동료 평가 논문을 찾지 못했습니다/)).toBeInTheDocument()
    expect(screen.getByText('근거 준비됨')).toBeInTheDocument()
    expect(screen.getByText('근거 없음')).toBeInTheDocument()
  })

  it('explains collection and a hold without offering another topic', async () => {
    api('EVIDENCE_COLLECTING', [])
    const first = renderApp('/production/42')
    expect(await screen.findByText(/자료를 수집하고 있습니다/)).toBeInTheDocument()
    first.unmount()

    api('EVIDENCE_UNAVAILABLE', packs.slice(0, 1))
    renderApp('/production/42')
    expect(await screen.findByText(/근거 자료를 확보하지 못해 요청을 보류했습니다/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /다른 소재/ })).not.toBeInTheDocument()
  })

  it('shows nothing for requests without automatic research and a retryable error otherwise', async () => {
    api(null, [])
    const first = renderApp('/production/42')
    expect(await screen.findByText('제작 요청 #42')).toBeInTheDocument()
    expect(screen.queryByText('자료 조사 근거')).not.toBeInTheDocument()
    first.unmount()

    api('EVIDENCE_COLLECTING', error('SERVICE_UNAVAILABLE', 'busy'), 503)
    renderApp('/production/42')
    expect(await screen.findByRole('button', { name: '다시 시도' }, { timeout: 8000 })).toBeInTheDocument()
  }, 15_000)
})
