import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { channels, csrf, error, health, me, mockApi, on, page, renderApp } from '../test/mockApi'

const readiness = 'a'.repeat(64)
const future = '2099-01-01T00:00:00Z'

function policy(overrides: Record<string, unknown> = {}) {
  return {
    level: 'OFF', version: 4, policySha256: null, expiresAt: null, active: false, engines: ['CLAUDE', 'CODEX'],
    readinessSha256: readiness, evidenceState: 'MATCHES', documentSha256: readiness, environmentReady: true,
    engineStates: [
      { engine: 'CLAUDE', ready: true, visionModel: 'claude-sonnet-5-5' },
      { engine: 'CODEX', ready: false, visionModel: null },
    ],
    trialGranted: false, trialCompleted: false, ...overrides,
  }
}

const engines = {
  defaultMode: 'CLAUDE_ONLY', version: 1,
  engines: [
    { engine: 'CLAUDE', state: 'AVAILABLE', reason: null, note: null, resetAt: null, version: 0, eligible: true },
    { engine: 'CODEX', state: 'AVAILABLE', reason: null, note: null, resetAt: null, version: 0, eligible: true },
  ],
}

function workerApi(...more: Parameters<typeof mockApi>) {
  return mockApi(me, csrf, health, ...more,
    on('GET', '/api/v1/operating-worker', 200, { bootId: '63027ed5-eec9-4b59-9885-afefe4f15d05', environmentReady: true, startConfirmed: true }),
    on('GET', '/api/v1/operating-worker/ai-engines', 200, engines))
}

describe('Execution policy card (V2-05C)', () => {
  it('approves L1 for Claude only with the registered readiness hash', async () => {
    let current = policy()
    const calls = workerApi((call) => {
      if (call.url === '/api/v1/operating-worker/execution-policy') {
        if (call.method === 'POST') {
          current = policy({ level: 'L1', version: 5, policySha256: 'b'.repeat(64), expiresAt: future, active: true, engines: ['CLAUDE'] })
          return { status: 200, body: current }
        }
        return { status: 200, body: current }
      }
      return undefined
    })
    renderApp('/system/worker')
    const card = (await screen.findByText('실행 정책', { selector: 'h2' })).closest('section') as HTMLElement
    expect(await within(card).findByText('Vision 승인 · claude-sonnet-5-5')).toBeInTheDocument()
    expect(within(card).getByText('Vision 미승인')).toBeInTheDocument()
    expect(within(card).getByText('등록된 준비 근거와 문서 일치')).toBeInTheDocument()
    expect(within(card).queryByRole('textbox')).not.toBeInTheDocument()
    const user = userEvent.setup()
    await user.click(within(card).getByRole('button', { name: 'L1 승인…' }))
    await user.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '승인' }))
    expect(await within(card).findByText(/요청 상세의 자동 진행 카드에서 L1 단일 시험을 시작하세요/)).toBeInTheDocument()
    const body = calls.find((call) => call.method === 'POST')?.body as Record<string, unknown>
    expect(body).toMatchObject({ version: 4, level: 'L1', readinessSha256: readiness, engines: ['CLAUDE'] })
    expect(Date.parse(String(body.expiresAt))).toBeGreaterThan(Date.now())
  })

  it('blocks approval while the readiness document differs from the registered evidence', async () => {
    workerApi(on('GET', '/api/v1/operating-worker/execution-policy', 200,
      policy({ level: 'L1', version: 5, policySha256: 'b'.repeat(64), expiresAt: future, active: true, engines: ['CLAUDE'],
        evidenceState: 'CHANGED', documentSha256: 'c'.repeat(64) })))
    renderApp('/system/worker')
    const card = (await screen.findByText('실행 정책', { selector: 'h2' })).closest('section') as HTMLElement
    expect(await within(card).findByText('등록 이후 문서가 변경됨')).toBeInTheDocument()
    expect(within(card).getByText(/다시 등록하고 실행 정책을 다시 승인하세요/)).toBeInTheDocument()
    expect(within(card).getByText(/변경 내용을 확인해 다시 등록한 뒤 승인하세요/)).toBeInTheDocument()
    expect(within(card).getByRole('button', { name: 'L1 승인…' })).toBeDisabled()
  })

  it('blocks L2 until the L1 trial completed and explains a refused approval in Korean', async () => {
    workerApi(
      on('GET', '/api/v1/operating-worker/execution-policy', 200,
        policy({ level: 'L1', version: 5, policySha256: 'b'.repeat(64), expiresAt: future, active: true, engines: ['CLAUDE'], trialGranted: true })),
      on('POST', '/api/v1/operating-worker/execution-policy', 409, error('PREREQUISITE_NOT_MET', 'A completed L1 trial is required.')),
    )
    renderApp('/system/worker')
    const card = (await screen.findByText('실행 정책', { selector: 'h2' })).closest('section') as HTMLElement
    expect(await within(card).findByText(/L1 단일 시험이 진행 중입니다/)).toBeInTheDocument()
    const user = userEvent.setup()
    await user.selectOptions(within(card).getByLabelText('승인 단계'), 'L2')
    expect(within(card).getByText(/L2는 현재 L1 정책에서 단일 시험이 성공한 뒤에만/)).toBeInTheDocument()
    expect(within(card).getByRole('button', { name: 'L2 승인…' })).toBeDisabled()
    await user.selectOptions(within(card).getByLabelText('승인 단계'), 'L1')
    await user.click(within(card).getByRole('button', { name: 'L1 승인…' }))
    await user.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '승인' }))
    expect(await screen.findByText(/선행 조건을 충족하지 않아 승인하지 못했습니다/)).toBeInTheDocument()
  })
})

const stages = ['DISCOVER', 'SELECT', 'RESEARCH', 'SCRIPT', 'SCENES', 'TTS', 'IMAGE', 'SUBTITLE', 'RENDER', 'METADATA', 'QC']
const detail = {
  id: '42', channelId: '5', contentType: 'SHORTS', status: 'QUEUED', contentId: '8', runId: '9', cancelRequestedAt: null,
  limitKrw: '3000.000000', reservedKrw: '0', recognizedKrw: '0',
  steps: stages.map((stage) => ({ stage, targetKey: 'video', inputGeneration: 1, status: 'PENDING', attempts: 0, lastErrorCode: null })),
}
const none = {
  state: 'NONE', reason: null, version: 0, mode: null, workerEnabled: true, busy: false, tasks: [], runs: [], edit: null,
  resumable: false, blockedReason: null, confirmationRequired: false,
}
function realGrant(overrides: Record<string, unknown> = {}) {
  return {
    policyLevel: 'L1', policyVersion: 5, policyExpiresAt: future, policyActive: true, currentTask: 'DISCOVER', realProfile: true,
    grant: null, ...overrides,
  }
}

function requestApi(...more: Parameters<typeof mockApi>) {
  return mockApi(me, csrf, health, ...more, on('GET', '/api/v1/channels', 200, { ...page(channels), size: 100 }),
    on('GET', '/api/v1/production-requests/42', 200, detail),
    on('GET', '/api/v1/production-requests/42/automation', 200, none))
}

describe('Request REAL approval (V2-05C)', () => {
  it('starts the L1 single trial on the current step of a request the local Worker does not carry yet', async () => {
    let granted = false
    const calls = requestApi((call) => {
      if (call.method === 'POST' && call.url === '/api/v1/operating-worker/requests/42/single-trial') {
        granted = true
        return { status: 200 } // the server answers 204; the fetch stub cannot build a 204 with a body
      }
      return call.method === 'GET' && call.url === '/api/v1/operating-worker/requests/42/real-grant'
        ? { status: 200, body: granted
          ? realGrant({ grant: { level: 'L1', task: 'DISCOVER', state: 'ACTIVE', featureVersion: 5, expiresAt: future, verified: false } })
          : realGrant() }
        : undefined
    })
    renderApp('/production/42')
    const panel = (await screen.findByText('실제 실행 승인 없음')).closest('div.rounded-lg') as HTMLElement
    expect(within(panel).getByText('소재 발굴')).toBeInTheDocument()
    const user = userEvent.setup()
    await user.click(screen.getByRole('button', { name: 'L1 단일 시험 시작…' }))
    await user.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '시험 시작' }))
    expect(await screen.findByText('L1 시험 요청')).toBeInTheDocument()
    expect(screen.getByText('시험 진행 중')).toBeInTheDocument()
    expect(screen.getByText('L2 승인에는 이 시험의 성공이 필요합니다.')).toBeInTheDocument()
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ task: 'DISCOVER', featureVersion: 5, expiresAt: future })
  })

  it('shows a successful trial, tells an L2 request apart and revokes it', async () => {
    requestApi(on('GET', '/api/v1/operating-worker/requests/42/real-grant', 200,
      realGrant({ grant: { level: 'L1', task: 'DISCOVER', state: 'COMPLETED', featureVersion: 5, expiresAt: future, verified: true } })))
    renderApp('/production/42')
    expect(await screen.findByText('시험 성공')).toBeInTheDocument()
    expect(screen.getByText(/L2 승인에 필요한 시험이 끝났습니다/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'L1 단일 시험 시작…' })).not.toBeInTheDocument()
  })

  it('revokes an L2 production grant after confirmation', async () => {
    let revoked = false
    const calls = requestApi((call) => {
      if (call.method === 'POST' && call.url === '/api/v1/operating-worker/requests/42/revoke') {
        revoked = true
        return { status: 200 } // the server answers 204; the fetch stub cannot build a 204 with a body
      }
      return call.method === 'GET' && call.url === '/api/v1/operating-worker/requests/42/real-grant'
        ? { status: 200, body: realGrant({ policyLevel: 'L2', grant: { level: 'L2', task: null, state: revoked ? 'REVOKED' : 'ACTIVE', featureVersion: 6, expiresAt: future, verified: false } }) }
        : undefined
    })
    renderApp('/production/42')
    expect(await screen.findByText('L2 제작 요청')).toBeInTheDocument()
    const user = userEvent.setup()
    await user.click(screen.getByRole('button', { name: '이 요청의 승인 철회…' }))
    await user.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '승인 철회' }))
    expect(await screen.findByText('제작 승인 철회됨')).toBeInTheDocument()
    expect(calls.filter((call) => call.method === 'POST').map((call) => call.url)).toEqual(['/api/v1/operating-worker/requests/42/revoke'])
  })
})
