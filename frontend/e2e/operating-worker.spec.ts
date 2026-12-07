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
    await page.route((url) => url.pathname.startsWith(endpoint), async (route) => {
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
  })
}
