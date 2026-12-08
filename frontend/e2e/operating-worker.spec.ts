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
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(layout.width)
  })
}
