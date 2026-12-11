import { expect, test } from '@playwright/test'
import { installMockApi } from './mockServer'

const endpoint = '/api/v1/operating-worker'
const bootId = '63027ed5-eec9-4b59-9885-afefe4f15d05'

for (const layout of [
  { theme: 'light', width: 1280 },
  { theme: 'dark', width: 1280 },
  { theme: 'dark', width: 390 },
] as const) {
  test(`operating worker confirmation in ${layout.theme} at ${layout.width}px`, async ({ page }) => {
    await page.setViewportSize({ width: layout.width, height: 844 })
    await page.addInitScript((theme) => localStorage.setItem('ai-studio.theme', theme), layout.theme)
    await installMockApi(page, { signedIn: true })
    let environmentReady = false
    let startConfirmed = false
    let approvals = 0
    const engines = {
      defaultMode: 'AUTO',
      version: 0,
      engines: [
        { engine: 'CLAUDE', state: 'AVAILABLE', reason: null, note: null, resetAt: null, version: 0, eligible: true },
        { engine: 'CODEX', state: 'AVAILABLE', reason: null, note: null, resetAt: null, version: 0, eligible: true },
      ],
    }
    const engineCalls: string[] = []
    await page.route((url) => url.pathname.startsWith(`${endpoint}/ai-engines`), async (route) => {
      const request = route.request()
      const codex = engines.engines[1]
      if (request.method() === 'POST') {
        expect(request.headers()['x-xsrf-token']).toBeTruthy()
        const body = request.postDataJSON()
        engineCalls.push(`${new URL(request.url()).pathname.slice(endpoint.length)} ${JSON.stringify(body)}`)
        if (request.url().endsWith('/CODEX/unavailable')) {
          Object.assign(codex, { state: 'UNAVAILABLE', reason: 'OPERATOR', note: body.note ?? null, eligible: false })
        } else if (request.url().endsWith('/CODEX/available')) {
          Object.assign(codex, { state: 'AVAILABLE', reason: null, note: null, eligible: true })
        }
        codex.version++
      }
      return route.fulfill({ json: engines })
    })
    await page.route((url) => url.pathname.startsWith(endpoint) && !url.pathname.startsWith(`${endpoint}/ai-engines`), async (route) => {
      if (route.request().method() === 'POST') {
        expect(route.request().postDataJSON()).toEqual({ bootId })
        expect(route.request().headers()['x-xsrf-token']).toBeTruthy()
        approvals++
        startConfirmed = true
        if (layout.width === 390) {
          return route.abort()
        }
      }
      return route.fulfill({ json: { bootId, environmentReady, startConfirmed } })
    })
    const readiness = 'a'.repeat(64)
    const policy = {
      level: 'OFF', version: 2, policySha256: null as string | null, expiresAt: null as string | null, active: false,
      engines: ['CLAUDE', 'CODEX'], readinessSha256: readiness, evidenceState: 'MATCHES', documentSha256: readiness, environmentReady: true,
      engineStates: [
        { engine: 'CLAUDE', ready: true, visionModel: 'claude-sonnet-5-5' },
        { engine: 'CODEX', ready: false, visionModel: 'gpt-6.2-sol' },
      ],
      trialGranted: false, trialCompleted: false,
    }
    const policyCalls: unknown[] = []
    await page.route((url) => url.pathname === `${endpoint}/execution-policy`, async (route) => {
      const request = route.request()
      if (request.method() === 'POST') {
        expect(request.headers()['x-xsrf-token']).toBeTruthy()
        const body = request.postDataJSON()
        policyCalls.push(body)
        Object.assign(policy, { level: body.level, version: policy.version + 1, policySha256: 'b'.repeat(64),
          expiresAt: body.expiresAt, active: true, engines: body.engines })
      }
      return route.fulfill({ json: policy })
    })

    await page.goto('/system/worker')
    const button = page.getByRole('button', { name: '이번 기동 확인', exact: true })
    await expect(button).toBeDisabled()
    await expect(page.locator('html')).toHaveClass(layout.theme === 'dark' ? /\bdark\b/ : /^(?!.*\bdark\b)/)
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(layout.width)

    environmentReady = true
    await page.reload()
    await button.click()
    const dialog = page.getByRole('alertdialog')
    await dialog.getByRole('button', { name: '기동 확인', exact: true }).click()
    if (layout.width === 390) {
      await expect(dialog.getByText('시작 확인에 실패했습니다. 환경을 다시 확인하세요.')).toBeVisible()
      await page.reload()
    }
    await expect(page.getByText('이번 기동 확인됨')).toBeVisible()
    await expect(button).toBeDisabled()
    expect(approvals).toBe(1)

    // AI 실행: Codex를 사용 불가로 표시하고 복구한다(모드·상태만 바꾸며 실행이나 유료 호출은 없다)
    const engineCard = page.locator('section', { has: page.getByText('AI 실행', { exact: true }) })
    await expect(engineCard.getByText('자동 전환').first()).toBeAttached()
    await expect(engineCard.getByText('사용 가능', { exact: true })).toHaveCount(2)
    await engineCard.getByRole('button', { name: '사용 불가로 표시' }).nth(1).click()
    const engineDialog = page.getByRole('alertdialog')
    await engineDialog.getByLabel('메모').fill('weekly usage used up')
    await engineDialog.getByRole('button', { name: '사용 불가로 표시', exact: true }).click()
    await expect(engineCard.getByText('사용 불가', { exact: true })).toBeVisible()
    await expect(engineCard.getByText('weekly usage used up')).toBeVisible()
    await engineCard.getByRole('button', { name: '사용 가능으로 복구' }).click()
    await expect(engineCard.getByText('사용 가능', { exact: true })).toHaveCount(2)
    expect(engineCalls).toEqual([
      '/ai-engines/CODEX/unavailable {"version":0,"note":"weekly usage used up"}',
      '/ai-engines/CODEX/available {"version":1}',
    ])

    // 실행 정책: Claude만 골라 L1을 승인한다(준비되지 않은 Codex는 고르면 승인 버튼이 막힌다)
    const policyCard = page.locator('section', { has: page.getByText('실행 정책', { exact: true }) })
    await expect(policyCard.getByText('Vision 승인 · claude-sonnet-5-5')).toBeVisible()
    await expect(policyCard.getByText('등록된 준비 근거와 문서 일치')).toBeVisible()
    const approve = policyCard.getByRole('button', { name: 'L1 승인…' })
    await policyCard.getByRole('checkbox', { name: /Codex/ }).check()
    await expect(policyCard.getByText('Codex의 구독 확인 또는 CLI 고정이 유효하지 않습니다.')).toBeVisible()
    await expect(approve).toBeDisabled()
    await policyCard.getByRole('checkbox', { name: /Codex/ }).uncheck()
    await approve.click()
    await page.getByRole('alertdialog').getByRole('button', { name: '승인', exact: true }).click()
    await expect(policyCard.getByText('L1 단일 시험', { exact: true }).first()).toBeVisible()
    await expect(policyCard.getByText(/요청 상세의 자동 진행 카드에서 L1 단일 시험을 시작하세요/)).toBeVisible()
    expect(policyCalls).toHaveLength(1)
    expect(policyCalls[0]).toMatchObject({ version: 2, level: 'L1', readinessSha256: readiness, engines: ['CLAUDE'] })
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(layout.width)
  })
}
