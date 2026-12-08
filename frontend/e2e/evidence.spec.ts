import { expect, test } from '@playwright/test'
import { installMockApi } from './mockServer'

const endpoint = '/api/v1/production-requests/78'
const stages = ['DISCOVER', 'SELECT', 'RESEARCH', 'SCRIPT', 'SCENES', 'IMAGE', 'TTS', 'SUBTITLE', 'RENDER', 'METADATA', 'QC']
const packs = [
  { candidateId: 1, title: 'Magnet rain over a city', status: 'FAILED', reason: 'NO_PEER_REVIEWED', packSha256: null,
    createdAt: '2026-12-08T03:00:00Z', documents: [] },
  { candidateId: 2, title: 'What if ice sank instead of floating', status: 'READY', reason: null,
    packSha256: 'b'.repeat(64), createdAt: '2026-12-08T03:01:00Z', documents: [
      { documentHash: 'a'.repeat(64), source: 'OPENALEX', tier: 'PEER_REVIEWED', kind: 'ABSTRACT',
        title: 'The density anomaly of water near its freezing point and its consequences for lakes',
        publisher: 'Journal of Water Physics', url: 'https://doi.org/10.1000/very-long-identifier-for-layout-check',
        publishedOn: '2020-01-01', license: 'CC0', retrievedAt: '2026-12-08T03:00:30Z', excerpts: 2 },
      { documentHash: 'c'.repeat(64), source: 'ARXIV', tier: 'PREPRINT', kind: 'ABSTRACT', title: 'Ice phases',
        publisher: 'arXiv', url: 'https://arxiv.org/abs/2101.00001v1', publishedOn: '2021-01-01',
        license: 'arXiv metadata CC0 1.0', retrievedAt: '2026-12-08T03:00:40Z', excerpts: 1 },
    ] },
]

for (const layout of [
  { name: 'light desktop', theme: 'light', width: 1280 },
  { name: 'dark desktop', theme: 'dark', width: 1280 },
  { name: 'dark mobile', theme: 'dark', width: 390 },
] as const) {
  test(`research evidence in ${layout.name}`, async ({ page }) => {
    await page.setViewportSize({ width: layout.width, height: 844 })
    await page.addInitScript((theme) => localStorage.setItem('ai-studio.theme', theme), layout.theme)
    await installMockApi(page, { signedIn: true })
    await page.route((url) => url.pathname.startsWith(endpoint), async (route) => {
      const path = new URL(route.request().url()).pathname
      if (path === endpoint) {
        return route.fulfill({ json: {
          id: '78', channelId: '1', contentType: 'SHORTS', status: 'RUNNING', contentId: '8', runId: '9',
          cancelRequestedAt: null, limitKrw: '3000', reservedKrw: '0', recognizedKrw: '0',
          steps: stages.map((stage) => ({ stage, targetKey: 'video', inputGeneration: 1,
            status: stage === 'DISCOVER' || stage === 'SELECT' ? 'SUCCEEDED' : 'PENDING', attempts: 0,
            lastErrorCode: null })),
        } })
      }
      if (path === `${endpoint}/evidence`) {
        return route.fulfill({ json: packs })
      }
      if (path === `${endpoint}/media`) {
        return route.fulfill({ json: { mode: 'FAKE', qc: { status: 'PENDING' }, assets: [] } })
      }
      return route.fulfill({ status: 404, json: {
        code: 'RESOURCE_NOT_FOUND', message: '없음', traceId: 'test', timestamp: '2026-12-01T00:00:00Z', details: [],
      } })
    })
    await page.goto('/production/78')
    await expect(page.getByRole('link', { name: /The density anomaly of water/ })).toBeVisible()
    await expect(page.getByText('동료 평가 논문', { exact: true })).toBeVisible()
    await expect(page.getByText('사전 공개 논문', { exact: true })).toBeVisible()
    await expect(page.getByText(/동료 평가 논문을 찾지 못했습니다/)).toBeVisible()
    await expect(page.locator('html')).toHaveClass(layout.theme === 'dark' ? /\bdark\b/ : /^(?!.*\bdark\b)/)
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(layout.width)
    await page.screenshot({ path: test.info().outputPath(`evidence-${layout.theme}-${layout.width}.png`), fullPage: true })
  })
}
