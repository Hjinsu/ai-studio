import { expect, test } from '@playwright/test'
import { installMockApi } from './mockServer'

const endpoint = '/api/v1/production-requests/77'
const sourceSha256 = 'a'.repeat(64)
const scenes = ['s1', 's2'].map((sceneId, index) => ({
  sceneId, assetId: String(index + 1), assetSha256: 'b'.repeat(64), direction: '물체를 들어 올린다',
  visualDescription: '캐릭터가 장애물을 넘는다', failureCode: 'SUBJECT_MOTION_UNCERTAIN',
}))

for (const layout of [
  { name: 'light desktop', theme: 'light', width: 1280 },
  { name: 'dark desktop', theme: 'dark', width: 1280 },
  { name: 'dark mobile', theme: 'dark', width: 390 },
] as const) {
  test(`scene motion review in ${layout.name}`, async ({ page }) => {
    await page.setViewportSize({ width: layout.width, height: 844 })
    await page.addInitScript((theme) => localStorage.setItem('ai-studio.theme', theme), layout.theme)
    await installMockApi(page, { signedIn: true })
    const approvals: Record<string, string> = {}
    await page.route((url) => url.pathname.startsWith(endpoint), async (route) => {
      const path = new URL(route.request().url()).pathname
      if (path === endpoint) {
        const complete = Object.keys(approvals).length === scenes.length
        return route.fulfill({ json: {
          id: '77', channelId: '1', contentType: 'SHORTS', status: 'RUNNING',
          contentId: '8', runId: '9', cancelRequestedAt: null, limitKrw: '3000',
          reservedKrw: '0', recognizedKrw: '10',
          steps: [{ stage: 'RENDER', targetKey: 'video', inputGeneration: 1,
            status: complete ? 'RUNNING' : 'RETRY_WAIT', attempts: 3,
            lastErrorCode: complete ? null : 'MEDIA_SUBJECT_MOTION_REVIEW_REQUIRED' }],
        } })
      }
      if (path === `${endpoint}/motion-review`) {
        if (route.request().method() === 'POST') {
          const body = route.request().postDataJSON()
          expect(body).toEqual({ sourceSha256, sceneId: body.sceneId, reason: '피사체의 움직임을 확인했습니다.' })
          expect(scenes.some((scene) => scene.sceneId === body.sceneId)).toBe(true)
          approvals[body.sceneId] = body.reason
        }
        return route.fulfill({ json: { sourceSha256, scenes, approvals } })
      }
      if (path === `${endpoint}/media`) {
        return route.fulfill({ json: { mode: 'FAKE', qc: { status: 'PENDING' }, assets: [] } })
      }
      return route.fulfill({ status: 404, json: {
        code: 'RESOURCE_NOT_FOUND', message: '없음', traceId: 'test', timestamp: '2026-12-01T00:00:00Z', details: [],
      } })
    })
    await page.goto('/production/77')
    const first = page.locator('section').filter({ has: page.getByRole('heading', { name: 's1', exact: true }) }).last()
    await expect(first.getByLabel('s1 검수 클립')).toHaveAttribute('src', `${endpoint}/media/1`)
    await expect(first.getByText('연출 · 물체를 들어 올린다')).toBeVisible()
    await expect(page.locator('html')).toHaveClass(layout.theme === 'dark' ? /\bdark\b/ : /^(?!.*\bdark\b)/)
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(layout.width)
    await first.getByRole('button', { name: '승인 보류' }).click()
    expect(approvals).toEqual({})
    await first.getByRole('button', { name: '보류한 장면 다시 검수' }).click()
    await first.getByRole('textbox', { name: 's1 승인 근거' }).fill('피사체의 움직임을 확인했습니다.')
    await first.getByRole('button', { name: '움직임 승인', exact: true }).click()
    await expect(first.getByText('승인됨 · 피사체의 움직임을 확인했습니다.')).toBeVisible()
    await page.reload()
    await expect(first.getByText('승인됨 · 피사체의 움직임을 확인했습니다.')).toBeVisible()
    await page.getByRole('textbox', { name: 's2 승인 근거' }).fill('피사체의 움직임을 확인했습니다.')
    await page.getByRole('button', { name: '움직임 승인', exact: true }).click()
    await expect(page.getByRole('heading', { name: '피사체 움직임 검수' })).toHaveCount(0)
    expect(Object.keys(approvals)).toEqual(['s1', 's2'])
  })
}
