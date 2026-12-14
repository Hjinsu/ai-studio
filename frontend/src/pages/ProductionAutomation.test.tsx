import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { channels, csrf, health, me, mockApi, on, page, renderApp } from '../test/mockApi'

const stages = ['DISCOVER', 'SELECT', 'RESEARCH', 'SCRIPT', 'SCENES', 'TTS', 'IMAGE', 'SUBTITLE', 'RENDER', 'METADATA', 'QC']
const detail = {
  id: '42', channelId: '5', contentType: 'SHORTS', status: 'RUNNING', contentId: '8', runId: '9', cancelRequestedAt: null,
  limitKrw: '2000.000000', reservedKrw: '0', recognizedKrw: '0',
  steps: stages.map((stage) => ({ stage, targetKey: 'video', inputGeneration: 1, status: 'PENDING', attempts: 0, lastErrorCode: null })),
}

function automation(overrides: Record<string, unknown>) {
  return {
    state: 'PAUSED', reason: 'WORKER_UNCONFIRMED', version: 3, mode: 'FAKE', workerEnabled: true, busy: false,
    tasks: [{ task: 'SCRIPT', failureNo: 1, failureLimit: 0, approvedRetries: 0, exhausted: true }],
    runs: [{ kind: 'STAGE', jobId: 7, attempt: 1, role: 'CLAUDE', state: 'UNCONFIRMED', exitClass: null, updatedAt: null }],
    edit: null, resumable: true, blockedReason: null, confirmationRequired: true, ...overrides,
  }
}

function api(body: unknown, ...more: ReturnType<typeof on>[]) {
  return mockApi(me, csrf, health, on('GET', '/api/v1/channels', 200, { ...page(channels), size: 100 }),
    on('GET', '/api/v1/production-requests/42', 200, detail),
    on('GET', '/api/v1/production-requests/42/automation', 200, body), ...more)
}

describe('Local Worker automation (V2-05C)', () => {
  it('resumes an unconfirmed run only after the person confirms it ended', async () => {
    let resumed = false
    const after = automation({ state: 'ACTIVE', reason: null, version: 4, resumable: false, confirmationRequired: false })
    const calls = mockApi(me, csrf, health, on('GET', '/api/v1/channels', 200, { ...page(channels), size: 100 }),
      on('GET', '/api/v1/production-requests/42', 200, detail),
      (call) => {
        if (call.method === 'POST' && call.url === '/api/v1/production-requests/42/automation/resume') {
          resumed = true
          return { status: 200, body: after }
        }
        return call.method === 'GET' && call.url === '/api/v1/production-requests/42/automation'
          ? { status: 200, body: resumed ? after : automation({}) } : undefined
      })
    renderApp('/production/42')
    expect(await screen.findByText('사람 확인 대기')).toBeInTheDocument()
    expect(screen.getByText(/끝났는지 확인하지 못했습니다/)).toBeInTheDocument()
    expect(screen.getByText('한도 도달')).toBeInTheDocument()
    const user = userEvent.setup()
    await user.click(screen.getByRole('button', { name: '자동 진행 재개…' }))
    const dialog = await screen.findByRole('alertdialog')
    const confirm = within(dialog).getByRole('button', { name: '재개' })
    expect(confirm).toBeDisabled()
    await user.click(within(dialog).getByRole('checkbox', { name: /이전 실행\(CLI 프로세스\)이 끝났음을 확인/ }))
    await user.click(confirm)
    expect(await screen.findByText('자동 진행 중')).toBeInTheDocument()
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ version: 3, confirmEnded: true })
  })

  it('shows why a paused request cannot be resumed and offers no button', async () => {
    api(automation({ resumable: false, confirmationRequired: false, blockedReason: 'WORKER_BUSY' }))
    renderApp('/production/42')
    expect(await screen.findByText(/Worker가 이 요청의 교환을 처리하고 있습니다/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '자동 진행 재개…' })).not.toBeInTheDocument()
  })

  it('stays hidden for a request the local Worker does not carry', async () => {
    api({ ...automation({}), state: 'NONE', reason: null, tasks: [], runs: [], resumable: false, confirmationRequired: false })
    renderApp('/production/42')
    expect(await screen.findByRole('table', { name: '진행 단계' })).toBeInTheDocument()
    expect(screen.queryByText('자동 진행 (로컬 Worker)')).not.toBeInTheDocument()
  })
})
