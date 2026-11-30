import { expect, test } from '@playwright/test'
import { installMockApi } from './mockServer'

const endpoint = '/api/v1/production-requests/77'
const sourceSha256 = 'b'.repeat(64)
const cue = { key: 's1/hit', sceneId: 's1', category: 'FOLEY', fromMs: 100, toMs: 1000 }

for (const layout of [
  { name: 'light desktop', theme: 'light', width: 1280 },
  { name: 'dark desktop', theme: 'dark', width: 1280 },
  { name: 'dark mobile', theme: 'dark', width: 390 },
] as const) {
  test(`cue position approval in ${layout.name}`, async ({ page }) => {
    await page.setViewportSize({ width: layout.width, height: 844 })
    await page.addInitScript((theme) => localStorage.setItem('ai-studio.theme', theme), layout.theme)
    await installMockApi(page, { signedIn: true })
    let approved = false
    await page.route((url) => url.pathname.startsWith(endpoint), async (route) => {
      const path = new URL(route.request().url()).pathname
      if (path === endpoint) {
        return route.fulfill({ json: {
          id: '77', channelId: '1', contentType: 'SHORTS', status: 'RUNNING',
          contentId: '8', runId: '9', cancelRequestedAt: null, limitKrw: '3000',
          reservedKrw: '0', recognizedKrw: '10',
          steps: [{ stage: 'RENDER', targetKey: 'video', inputGeneration: 1,
            status: approved ? 'RUNNING' : 'RETRY_WAIT', attempts: 1,
            lastErrorCode: approved ? null : 'MEDIA_CUE_REVIEW_REQUIRED' }],
        } })
      }
      if (path === `${endpoint}/cue-review`) {
        if (route.request().method() === 'POST') {
          expect(route.request().postDataJSON()).toEqual({ sourceSha256, positions: { 's1/hit': 500 } })
          approved = true
        }
        return route.fulfill({ json: {
          sourceSha256, cues: [cue], positions: approved ? { 's1/hit': 500 } : null,
        } })
      }
      return route.fulfill({ status: 404, json: {
        code: 'RESOURCE_NOT_FOUND', message: '없음', traceId: 'test', timestamp: '2026-11-30T00:00:00Z', details: [],
      } })
    })
    await page.goto('/production/77')
    const position = page.getByRole('spinbutton', { name: /s1\/hit/ })
    await expect(position).toBeVisible()
    await expect(page.locator('html')).toHaveClass(layout.theme === 'dark' ? /\bdark\b/ : /^(?!.*\bdark\b)/)
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(layout.width)
    await position.fill('500')
    await page.getByRole('button', { name: '위치 승인 및 렌더 재개' }).click()
    await expect(position).toHaveCount(0)
    expect(approved).toBe(true)
  })
}
