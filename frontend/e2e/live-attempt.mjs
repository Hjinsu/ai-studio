import { createHash } from 'node:crypto'
import { spawn, spawnSync } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { chromium, expect as playwrightExpect } from '@playwright/test'

/**
 * V2-05B real-app check of `v2-media-3` with fake suppliers (not part of `npm test`): browser login, the start form,
 * user-run Worker steps through the real `worker run` command (the E2E author tool writes the files), a script hold
 * decided on the screen, the character references, media, playback, download, cost ledger, and dark mobile layout.
 *
 * Env: LIVE_URL, LIVE_LOGIN, LIVE_PASSWORD_FILE, LIVE_OUT, LIVE_JAVA, LIVE_JAR, LIVE_CONFIG, LIVE_DB_URL,
 * LIVE_DB_PASSWORD_FILE, LIVE_EXCHANGE, LIVE_REPO, LIVE_CHARACTER (expected characterId), LIVE_CHARACTER_VERSION,
 * LIVE_FFMPEG_DIR, LIVE_BROWSER (default msedge).
 */
const expect = playwrightExpect.configure({ timeout: 20_000 })
const env = (name) => {
  const value = process.env[name]
  if (!value) throw new Error(`${name} is required`)
  return value
}
const origin = env('LIVE_URL')
const out = env('LIVE_OUT')
const exchange = env('LIVE_EXCHANGE')
const character = env('LIVE_CHARACTER')
const results = { steps: [] }
const log = (...args) => console.log(new Date().toISOString(), ...args)
mkdirSync(out, { recursive: true })

const browser = await chromium.launch({ channel: process.env.LIVE_BROWSER ?? 'msedge' })
const context = await browser.newContext({ acceptDownloads: true, locale: 'ko-KR', timezoneId: 'Asia/Seoul' })
const page = await context.newPage()
const problems = []
page.on('pageerror', (e) => problems.push(String(e)))

async function api(method, path, body, headers = {}) {
  const csrf = await (await page.request.get(origin + '/api/v1/auth/csrf')).json()
  const response = await page.request.fetch(origin + path, {
    method, data: body, headers: { [csrf.headerName]: csrf.token, 'Content-Type': 'application/json', ...headers },
  })
  const text = await response.text()
  if (!response.ok()) throw new Error(`${method} ${path} -> ${response.status()} ${text}`)
  return text ? JSON.parse(text) : null
}
const get = async (path) => {
  const response = await page.request.get(origin + path)
  if (!response.ok()) throw new Error(`GET ${path} -> ${response.status()}`)
  return response.json()
}
const shot = (name, target = page) => target.screenshot({ path: join(out, name), fullPage: true })

async function workerStep(id, verdict) {
  const requests = join(exchange, 'requestScript')
  const list = () => (existsSync(requests) ? readdirSync(requests) : [])
  const before = new Set(list())
  const cli = spawn(env('LIVE_JAVA'), ['-jar', env('LIVE_JAR'), 'worker', 'run', '--request', String(id),
    '--wait-minutes', '5', `--spring.config.additional-location=file:${env('LIVE_CONFIG')}`], { env: { ...process.env,
    AI_STUDIO_DB_URL: env('LIVE_DB_URL'), AI_STUDIO_DB_USER: 'root',
    AI_STUDIO_DB_PASSWORD: readFileSync(env('LIVE_DB_PASSWORD_FILE'), 'utf8').trim() } })
  let output = ''
  cli.stdout.on('data', (d) => { output += d })
  cli.stderr.on('data', (d) => { output += d })
  let ended = false
  const exited = new Promise((resolve) => cli.on('exit', (code) => { ended = true; resolve(code) }))
  let answered = false
  while (!ended) {
    await new Promise((r) => setTimeout(r, 1000))
    if (!answered && list().some((f) => !before.has(f))) {
      const tool = spawnSync(`"${join(env('LIVE_REPO'), 'gradlew.bat')}" :backend:test --rerun --tests *E2eWorkerAuthorTool -q`,
        { shell: true, cwd: env('LIVE_REPO'), encoding: 'utf8', env: { ...process.env, AI_STUDIO_E2E_MODE: 'answer',
          AI_STUDIO_E2E_EXCHANGE: exchange, AI_STUDIO_E2E_VERDICT: verdict } })
      if (tool.status !== 0) throw new Error(`author tool failed: ${tool.stdout}${tool.stderr}`)
      answered = true
    }
  }
  const line = output.split(/\r?\n/).filter((l) => /^(ADOPTED|ALREADY_APPLIED|SELECTED|TIMED_OUT|REJECTED|REVISION_REQUIRED|HELD|LEASE_UNAVAILABLE|NOT_A_WORKER_STAGE|FILE_ERROR|ENDED|INSTRUCTIONS_UNAVAILABLE|usage)/.test(l)).join(' | ')
  return { code: await exited, line, tail: output.slice(-1500) }
}

try {
  await page.goto(origin)
  await page.getByLabel('아이디').fill(env('LIVE_LOGIN'))
  await page.getByLabel('비밀번호', { exact: true }).fill(readFileSync(env('LIVE_PASSWORD_FILE'), 'utf8').trim())
  await page.getByRole('button', { name: '로그인' }).click()
  await expect(page.getByRole('heading', { name: '대시보드' })).toBeVisible()
  log('login ok')

  const channelName = `v205b-ui-${Date.now()}`
  const channel = await api('POST', '/api/v1/channels', {
    name: channelName, language: 'en', timezone: 'Asia/Seoul',
    initialConfig: { defaultContentType: 'SHORTS', shortsMinSeconds: 40, shortsMaxSeconds: 60, longformMinSeconds: 480,
      longformMaxSeconds: 720, syntheticDisclosureDefault: true,
      contentStrategy: 'Science comedy Shorts for a global English-speaking audience, character-led',
      targetAudience: 'Curious teens and adults', narrationStyle: 'Deadpan', visualStyle: 'Cinematic comedy' },
  })
  for (const periodType of ['DAY', 'MONTH']) {
    try {
      await api('POST', '/api/v1/budget-policies', { scope: 'SYSTEM', periodType, limitKrw: '100000', timezone: 'UTC' })
    } catch (e) {
      if (!String(e).includes('DUPLICATE_RESOURCE')) throw e
    }
  }
  await api('POST', '/api/v1/budget-policies', { scope: 'CONTENT_TYPE', channelId: channel.id, contentType: 'SHORTS',
    periodType: 'LIFETIME', limitKrw: '3000', timezone: 'UTC' })
  const control = await get('/api/v1/budget/control')
  if (!control.spendingEnabled) {
    await api('POST', '/api/v1/budget/control/spending', { enabled: true, reason: 'V2-05B isolated fake UI test', version: control.version })
  }

  // The production button.
  await page.goto(`${origin}/production`)
  await expect(page.getByLabel('채널').getByRole('option', { name: channelName })).toBeAttached()
  await page.getByLabel('채널').selectOption({ label: channelName })
  await page.getByLabel('제작 방식').selectOption('v2-media-3')
  await page.getByLabel('후보 수').selectOption('5')
  await page.getByRole('button', { name: '제작 시작…' }).click()
  await expect(page.getByRole('alertdialog')).toBeVisible()
  await shot('01-start-confirm.png')
  await page.getByRole('alertdialog').getByRole('button', { name: '제작 시작' }).click()
  await page.waitForURL(/\/production\/\d+$/)
  const id = page.url().split('/').pop()
  results.requestId = id
  const base = `/api/v1/production-requests/${id}`
  log('request', id)
  await expect(page.getByRole('list', { name: '캐릭터 참조 파일' })).toBeVisible()
  await shot('02-created.png')

  let held = false
  for (let i = 0; i < 8; i++) {
    const step = await workerStep(id, held ? 'PASS' : 'UNCERTAIN')
    results.steps.push(step.line)
    log('worker', step.code, step.line)
    if (step.line.startsWith('HELD')) {
      await page.goto(`${origin}/production/${id}`)
      await expect(page.getByText('확인할 대본')).toBeVisible()
      await shot('03-hold.png')
      await page.getByLabel('결정 근거').fill('화면 시험: 대본을 읽고 승인')
      await page.getByRole('button', { name: '확인하고 계속…' }).click()
      await page.getByRole('alertdialog').getByRole('button', { name: '승인하고 계속' }).click()
      await expect(page.getByText('확인할 대본')).toHaveCount(0)
      held = true
      results.resumed = true
    } else if (step.code !== 0) {
      throw new Error(`worker: ${step.tail}`)
    }
    const detail = await get(base)
    if (detail.steps.find((s) => s.stage === 'SCENES').status === 'SUCCEEDED') break
  }
  if (!held) throw new Error('the script hold did not happen')

  let detail
  for (const started = Date.now(); ;) {
    detail = await get(base)
    if (['SUCCEEDED', 'FAILED', 'CANCELLED'].includes(detail.status)) break
    if (Date.now() - started > 15 * 60_000) throw new Error(`Timed out: ${JSON.stringify(detail.steps)}`)
    if (!results.progress && detail.steps.some((s) => s.stage === 'IMAGE' && s.status === 'RUNNING')) {
      await page.goto(`${origin}/production/${id}`)
      await expect(page.getByRole('heading', { name: '진행 단계' })).toBeVisible()
      await shot('04-generating.png')
      results.progress = true
    }
    await page.waitForTimeout(2000)
  }
  results.status = detail.status
  results.stepsFinal = detail.steps.map((s) => `${s.stage}:${s.status}:${s.lastErrorCode ?? ''}`)
  results.cost = { limitKrw: detail.limitKrw, reservedKrw: detail.reservedKrw, recognizedKrw: detail.recognizedKrw }
  log('status', detail.status, JSON.stringify(results.cost))
  if (detail.status !== 'SUCCEEDED') throw new Error(results.stepsFinal.join(' '))

  const planning = await get(`${base}/planning`)
  results.references = planning.references
  results.shots = planning.shots.map((s) => ({ id: s.id, characters: s.characters.map((c) => `${c.characterId} ${c.version} ${c.view}`) }))
  const version = env('LIVE_CHARACTER_VERSION')
  if (!results.shots.every((s) => s.characters.length === 1 && s.characters[0].startsWith(`${character} ${version} `))) {
    throw new Error(`a shot without ${character}: ${JSON.stringify(results.shots)}`)
  }
  results.referenceUse = planning.shots.map((s) => {
    const used = s.characters[0]
    const file = planning.references.find((r) => r.characterId === used.characterId && r.version === used.version && r.view === used.view)
    return { shot: s.id, view: used.view, file: file.file, sha256: file.sha256 }
  })
  const media = await get(`${base}/media`)
  results.adoption = media.assets.map((a) => `${a.role} ${a.target} ${a.adoption}`)
  for (const asset of media.assets.filter((a) => a.role === 'NORMALIZED_IMAGE')) {
    writeFileSync(join(out, `${asset.target.replaceAll(/[:@]/g, '_')}.png`),
      await (await page.request.get(`${origin}${base}/media/${asset.id}`)).body())
  }

  await page.goto(`${origin}/production/${id}`)
  const video = page.getByLabel('최종 영상 미리보기')
  await expect(video).toBeVisible()
  results.playback = await video.evaluate(async (v) => {
    v.muted = true
    if (v.readyState < 1) await new Promise((resolve) => v.addEventListener('loadedmetadata', resolve, { once: true }))
    await v.play()
    const until = Date.now() + 10_000
    while (v.currentTime < 1 && Date.now() < until) await new Promise((r) => setTimeout(r, 100))
    const played = v.currentTime
    v.currentTime = 20
    await new Promise((resolve) => v.addEventListener('seeked', resolve, { once: true }))
    v.pause()
    return { duration: v.duration, played, afterSeek: v.currentTime, width: v.videoWidth, height: v.videoHeight, error: v.error?.code ?? null }
  })
  expect(results.playback).toMatchObject({ width: 1080, height: 1920, error: null })
  expect(results.playback.played).toBeGreaterThanOrEqual(1)
  const downloading = page.waitForEvent('download')
  await page.getByRole('link', { name: '영상 다운로드' }).click()
  const file = join(out, 'final.mp4')
  await (await downloading).saveAs(file)
  const bytes = readFileSync(file)
  results.download = { bytes: bytes.length, sha256: createHash('sha256').update(bytes).digest('hex'),
    listed: media.assets.find((a) => a.role === 'MP4').sha256 }
  expect(results.download.sha256).toBe(results.download.listed)
  const ffmpeg = env('LIVE_FFMPEG_DIR')
  results.probe = JSON.parse(spawnSync(join(ffmpeg, 'ffprobe'), ['-v', 'error', '-show_entries',
    'format=duration:stream=codec_type,codec_name,width,height,r_frame_rate,sample_rate,channels', '-of', 'json', file],
  { encoding: 'utf8' }).stdout)
  const decode = spawnSync(join(ffmpeg, 'ffmpeg'), ['-v', 'error', '-xerror', '-i', file, '-f', 'null', '-'], { encoding: 'utf8' })
  const volume = spawnSync(join(ffmpeg, 'ffmpeg'), ['-hide_banner', '-i', file, '-af', 'volumedetect', '-vn', '-f', 'null', '-'], { encoding: 'utf8' })
  results.decode = { code: decode.status, errors: decode.stderr.trim() }
  results.meanVolume = /mean_volume: (.*)/.exec(volume.stderr)?.[1]
  expect(results.decode).toEqual({ code: 0, errors: '' })
  expect(results.probe.streams.map((s) => s.codec_name).sort()).toEqual(['aac', 'h264'])
  expect(Number.parseFloat(results.meanVolume)).toBeGreaterThan(-50)
  // The channel is new, so its ledger is the ledger of this request.
  const units = (text) => {
    const [whole, fraction = ''] = text.replace('-', '').split('.')
    const value = BigInt(whole) * 10n ** 10n + BigInt(fraction.padEnd(10, '0'))
    return text.startsWith('-') ? -value : value
  }
  const ledger = await get(`/api/v1/cost-ledger?channelId=${channel.id}&size=100`)
  expect(ledger.totalElements).toBe(ledger.items.length)
  const total = (field) => ledger.items.reduce((sum, entry) => sum + units(entry[field]), 0n)
  results.ledger = { entries: ledger.items.length, costKrw: `${total('costDeltaKrw') / 10n ** 10n}`,
    equalsScreenCost: total('costDeltaKrw') === units(detail.recognizedKrw), openReservation: `${total('reserveDeltaKrw')}` }
  expect(results.ledger).toMatchObject({ equalsScreenCost: true, openReservation: '0' })
  expect(units(detail.reservedKrw)).toBe(0n)
  await expect(page.getByRole('list', { name: '캐릭터 참조 파일' })).toContainText(character)
  await shot('05-finished-light.png')

  await page.goto(`${origin}/cost-ledger`)
  await expect(page.getByRole('heading', { name: '비용 원장' })).toBeVisible()
  await expect(page.getByRole('table')).toBeVisible()
  await shot('06-cost-ledger.png')

  const dark = await browser.newContext({ locale: 'ko-KR', storageState: await context.storageState(), viewport: { width: 390, height: 844 } })
  const mobile = await dark.newPage()
  await mobile.addInitScript(() => window.localStorage.setItem('ai-studio.theme', 'dark'))
  results.mobileOverflowPx = {}
  for (const path of [`/production/${id}`, '/production']) {
    await mobile.goto(origin + path)
    await expect(mobile.getByRole('heading', { level: 1 })).toBeVisible()
    await expect(mobile.locator('html')).toHaveClass(/dark/)
    results.mobileOverflowPx[path] = await mobile.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
    await shot(path === '/production' ? '08-start-dark-mobile.png' : '07-finished-dark-mobile.png', mobile)
  }
  await dark.close()
  results.pageErrors = problems
  log('PASS')
} catch (e) {
  results.error = String(e)
  await shot('failure.png').catch(() => {})
  throw e
} finally {
  writeFileSync(join(out, 'live-result.json'), JSON.stringify(results, null, 2))
  await browser.close()
}
