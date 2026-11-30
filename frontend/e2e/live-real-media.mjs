import { createHash } from 'node:crypto'
import { spawn, spawnSync } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { chromium, expect as playwrightExpect } from '@playwright/test'

/**
 * V2-05 real-app acceptance with the OFFLINE FAKE supplier transport (not part of `npm test`). Drives the actual
 * bootJar backend through the Vite proxy in Edge: browser login, API setup with the browser session, a
 * `v2-media-2` request, each user-run Worker step through the real `worker run` command (the user's draft/review
 * files are written by the local E2E author tool), the executor's TTS → IMAGE → RENDER, the critical-cue HOLD and
 * its approval in the UI, QC, then playback, seek, download hash and the dark mobile layout.
 *
 * Env: LIVE_URL (Vite origin), LIVE_LOGIN, LIVE_PASSWORD_FILE, LIVE_OUT (Git-external evidence dir),
 * LIVE_JAVA, LIVE_JAR, LIVE_CONFIG, LIVE_DB_URL, LIVE_DB_PASSWORD_FILE, LIVE_EXCHANGE, LIVE_REPO, LIVE_FFPROBE_DIR.
 */
const expect = playwrightExpect.configure({ timeout: 20_000 })
const env = (name) => {
  const value = process.env[name]
  if (!value) throw new Error(`${name} is required`)
  return value
}
const origin = env('LIVE_URL')
const out = env('LIVE_OUT')
const password = readFileSync(env('LIVE_PASSWORD_FILE'), 'utf8').trim()
const exchange = env('LIVE_EXCHANGE')
const sha256 = (bytes) => createHash('sha256').update(bytes).digest('hex')
const log = (...args) => console.log(new Date().toISOString(), ...args)
mkdirSync(out, { recursive: true })

const browser = await chromium.launch({ channel: 'msedge' })
const context = await browser.newContext({ acceptDownloads: true, locale: 'ko-KR', timezoneId: 'Asia/Seoul' })
const page = await context.newPage()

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

/** One user-run Worker step: the real command waits for files; the author tool plays the user's role. */
async function workerStep(id) {
  const javaEnv = { ...process.env, AI_STUDIO_DB_URL: env('LIVE_DB_URL'), AI_STUDIO_DB_USER: 'root',
    AI_STUDIO_DB_PASSWORD: readFileSync(env('LIVE_DB_PASSWORD_FILE'), 'utf8').trim() }
  const before = new Set(existsSync(join(exchange, 'requestScript')) ? readdirSync(join(exchange, 'requestScript')) : [])
  const cli = spawn(env('LIVE_JAVA'), ['-jar', env('LIVE_JAR'), 'worker', 'run', '--request', String(id),
    '--wait-minutes', '5', `--spring.config.additional-location=file:${env('LIVE_CONFIG')}`], { env: javaEnv })
  let output = ''
  cli.stdout.on('data', (d) => { output += d })
  cli.stderr.on('data', (d) => { output += d })
  const exited = new Promise((resolve) => cli.on('exit', resolve))
  let answered = false
  for (let i = 0; i < 240; i++) {
    const done = await Promise.race([exited.then(() => true), new Promise((r) => setTimeout(() => r(false), 1000))])
    if (done) break
    const now = existsSync(join(exchange, 'requestScript')) ? readdirSync(join(exchange, 'requestScript')) : []
    if (!answered && now.some((f) => !before.has(f))) {
      const tool = spawnSync(`"${join(env('LIVE_REPO'), 'gradlew.bat')}" :backend:test --rerun --tests *E2eWorkerAuthorTool -q`,
        { shell: true, cwd: env('LIVE_REPO'), env: { ...process.env, AI_STUDIO_E2E_MODE: 'answer',
        AI_STUDIO_E2E_EXCHANGE: exchange }, encoding: 'utf8' })
      if (tool.status !== 0) throw new Error(`author tool failed: ${tool.stdout}${tool.stderr}`)
      answered = true
    }
  }
  const code = await exited
  const line = output.split(/\r?\n/).filter((l) => /^(ADOPTED|ALREADY_APPLIED|SELECTED|TIMED_OUT|REJECTED|LEASE_UNAVAILABLE|NOT_A_WORKER_STAGE|FILE_ERROR|WORKER_|PUBLISHED|usage)/.test(l))
  return { code, lines: line, tail: output.slice(-1500) }
}

const results = { steps: [] }
try {
  await page.goto(origin)
  await page.getByLabel('아이디').fill(process.env.LIVE_LOGIN ?? 'e2e-admin')
  await page.getByLabel('비밀번호', { exact: true }).fill(password)
  const login = page.waitForResponse((r) => r.url().endsWith('/api/v1/auth/login'))
  await page.getByRole('button', { name: '로그인' }).click()
  if (!(await login).ok()) throw new Error('Login failed')
  await expect(page.getByRole('heading', { name: '대시보드' })).toBeVisible()
  log('login ok')

  const creative = { humorStyle: 'SLAPSTICK_AND_DRY', humorIntensity: 4, narrationTone: 'DEADPAN',
    storytellingStyle: 'WHAT_IF', editingPace: 'FAST', visualStyle: 'PASTEL_3D_COMEDY', musicStyle: 'PLAYFUL_PIZZICATO' }
  const channel = await api('POST', '/api/v1/channels', {
    name: `ifnova-v205-live-${Date.now()}`, language: process.env.LIVE_LANGUAGE ?? 'en', timezone: 'Asia/Seoul',
    initialConfig: {
      defaultContentType: 'SHORTS', shortsMinSeconds: 40, shortsMaxSeconds: 60, longformMinSeconds: 480,
      longformMaxSeconds: 720, syntheticDisclosureDefault: true,
      contentStrategy: 'Science comedy Shorts for a global English-speaking audience, character-led',
      targetAudience: 'Curious teens and adults', narrationStyle: 'Deadpan', visualStyle: 'Cinematic comedy',
      providerOptions: { realMedia: { subtitlesEnabled: false, audioStyle: 'CINEMATIC_COMEDY', ...creative,
        ...(process.env.LIVE_STRATEGY ? { contentStrategy: process.env.LIVE_STRATEGY } : {}) } },
    },
  })
  const channelId = channel.id
  for (const periodType of ['DAY', 'MONTH']) {
    try {
      await api('POST', '/api/v1/budget-policies', { scope: 'SYSTEM', periodType, limitKrw: '10000', timezone: 'UTC' })
    } catch (e) {
      if (!String(e).includes('DUPLICATE_RESOURCE')) throw e
    }
  }
  await api('POST', '/api/v1/budget-policies',
    { scope: 'CONTENT_TYPE', channelId, contentType: 'SHORTS', periodType: 'LIFETIME', limitKrw: '3000', timezone: 'UTC' })
  try {
    await api('POST', '/api/v1/exchange-rates', { baseCurrency: 'USD', rate: '1400', note: 'local FAKE E2E' })
  } catch (e) {
    log('exchange rate', String(e).slice(0, 200))
  }
  const control = await get('/api/v1/budget/control')
  if (!control.spendingEnabled) {
    await api('POST', '/api/v1/budget/control/spending',
      { enabled: true, reason: 'V2-05 isolated real-app acceptance (OFFLINE FAKE suppliers)', version: control.version })
  }
  log('setup ok channel', channelId)

  // LIVE_REUSE_ID re-verifies an already finished request of this app instance instead of producing a new one.
  const reuse = process.env.LIVE_REUSE_ID
  const created = reuse ? { id: reuse } : await api('POST', '/api/v1/production-requests',
    { channelId, contentType: 'SHORTS', selectionMode: 'AUTO', candidateCount: 5, pipelineVersion: 'v2-media-2' },
    { 'Idempotency-Key': `v205-live-${Date.now()}` })
  const id = created.id
  results.requestId = id
  log('request', id, reuse ? 'reused' : 'created')

  for (let i = 0; i < 8 && !reuse; i++) {
    const step = await workerStep(id)
    results.steps.push(step.lines.join(' | '))
    log('worker', step.code, step.lines.join(' | '))
    if (step.lines.some((l) => l.startsWith('NOT_A_WORKER_STAGE')) || (step.code !== 0 && step.code !== 3)) {
      if (!step.lines.some((l) => l.startsWith('NOT_A_WORKER_STAGE'))) throw new Error(`worker failed: ${step.tail}`)
      break
    }
    const detail = await get(`/api/v1/production-requests/${id}`)
    if (detail.steps.filter((s) => ['DISCOVER', 'SELECT', 'RESEARCH', 'SCRIPT', 'SCENES'].includes(s.stage))
      .every((s) => s.status === 'SUCCEEDED')) break
  }

  // Executor media stages; a critical cue on a still waits for the user's position.
  let detail
  let approved = false
  const started = Date.now()
  for (;;) {
    detail = await get(`/api/v1/production-requests/${id}`)
    if (['SUCCEEDED', 'FAILED', 'CANCELLED'].includes(detail.status)) break
    if (!approved) {
      const review = await page.request.get(`${origin}/api/v1/production-requests/${id}/cue-review`)
      if (review.ok()) {
        const body = await review.json()
        if (body.cues?.length && !body.positions) {
          results.cueReview = body.cues
          await page.goto(`${origin}/production/${id}`)
          const card = page.getByText('효과음 위치 검수').locator('xpath=ancestor::section[1]')
          await page.screenshot({ path: join(out, 'cue-review-light.png'), fullPage: true })
          for (const cue of body.cues) {
            await page.getByLabel(new RegExp(`${cue.sceneId} · ${cue.key}`)).fill(String(Math.round((cue.fromMs + cue.toMs) / 2)))
          }
          await page.getByRole('button', { name: '위치 승인 및 렌더 재개' }).click()
          await expect(page.getByRole('button', { name: '위치 승인 및 렌더 재개' })).toHaveCount(0)
          approved = true
          log('cue review approved in UI', body.cues.map((c) => c.key).join(','), await card.count())
        }
      }
    }
    if (Date.now() - started > 25 * 60_000) throw new Error(`Timed out: ${JSON.stringify(detail.steps)}`)
    await page.waitForTimeout(3000)
  }
  results.status = detail.status
  results.stepsFinal = detail.steps.map((s) => `${s.stage}:${s.status}:${s.attempts}:${s.lastErrorCode ?? ''}`)
  results.cost = { limitKrw: detail.limitKrw, reservedKrw: detail.reservedKrw, recognizedKrw: detail.recognizedKrw }
  // V2-05A: the Worker request files of this request carry the frozen strategy prompts.
  results.prompts = []
  for (const name of readdirSync(join(exchange, 'requestScript'))) {
    const file = JSON.parse(readFileSync(join(exchange, 'requestScript', name), 'utf8'))
    if (String(file.identity.requestId) !== String(id)) continue
    results.prompts.push({ stage: file.identity.stage, version: file.instructionsVersion, sha256: file.instructionsSha256,
      master: file.instructions.includes('# IFNOVA — SCIENCE CONTENT MASTER PROMPT v1.0'),
      rules: file.instructions.includes('# Shorts production rules'),
      review: file.instructions.includes('# Independent review strategy'),
      own: file.instructions.match(/^# (DISCOVER strategy|Candidate scoring guidance|RESEARCH strategy|SCRIPT strategy|SCENES direction strategy|Sound planning strategy|Anti-patterns to avoid)/gm) ?? [] })
    writeFileSync(join(out, `prompt-${file.identity.stage.toLowerCase()}.txt`), file.instructions)
  }
  writeFileSync(join(out, 'request-detail.json'), JSON.stringify(detail, null, 2))
  log('status', detail.status, results.stepsFinal.join(' '))
  if (detail.status !== 'SUCCEEDED') throw new Error(`not succeeded: ${JSON.stringify(results.stepsFinal)}`)

  const media = await get(`/api/v1/production-requests/${id}/media`)
  writeFileSync(join(out, 'media.json'), JSON.stringify(media, null, 2))
  for (const asset of media.assets) {
    if (asset.contentType === 'application/json') {
      const r = await page.request.get(`${origin}/api/v1/production-requests/${id}/media/${asset.id}`)
      writeFileSync(join(out, `${asset.stage}-${asset.role}-${asset.id}.json`.toLowerCase()), await r.body())
    }
  }
  const listed = media.assets.find((a) => a.role === 'MP4')
  const mp4Response = await page.request.get(`${origin}/api/v1/production-requests/${id}/media/${listed.id}`)
  const mp4 = await mp4Response.body()
  writeFileSync(join(out, 'final.mp4'), mp4)
  results.mp4 = { bytes: mp4.length, sha256: sha256(mp4), listedSha256: listed.sha256 }
  if (results.mp4.sha256 !== listed.sha256) throw new Error('MP4 hash differs from the listed asset')
  results.srtAssets = media.assets.filter((a) => a.role === 'SRT' || a.role === 'ASS').length

  const probe = spawnSync(join(env('LIVE_FFPROBE_DIR'), 'ffprobe.exe'), ['-v', 'error', '-show_entries',
    'stream=codec_type,codec_name,width,height,r_frame_rate,avg_frame_rate,sample_rate,channels:format=duration',
    '-of', 'json', join(out, 'final.mp4')], { encoding: 'utf8' })
  results.ffprobe = JSON.parse(probe.stdout)
  const loud = spawnSync(join(env('LIVE_FFPROBE_DIR'), 'ffmpeg.exe'), ['-hide_banner', '-nostats', '-i',
    join(out, 'final.mp4'), '-af', 'ebur128=peak=true', '-f', 'null', '-'], { encoding: 'utf8' })
  results.loudness = { integrated: [...loud.stderr.matchAll(/I:\s+(-?[\d.]+) LUFS/g)].pop()?.[1],
    truePeak: [...loud.stderr.matchAll(/Peak:\s+(-?[\d.]+) dBFS/g)].pop()?.[1] }

  await page.goto(`${origin}/production/${id}`)
  await page.waitForLoadState('networkidle')
  const video = page.getByLabel('최종 영상 미리보기')
  await expect(video).toBeVisible()
  const state = await video.evaluate(async (element) => {
    const v = element
    v.muted = true
    if (v.readyState < 1) await new Promise((resolve, reject) => {
      v.addEventListener('loadedmetadata', resolve, { once: true })
      v.addEventListener('error', () => reject(new Error(`media error ${v.error?.code}`)), { once: true })
    })
    await v.play()
    const until = Date.now() + 10_000
    while (v.currentTime < 1 && Date.now() < until) await new Promise((r) => setTimeout(r, 100))
    const played = v.currentTime
    v.currentTime = 30
    await new Promise((resolve) => v.addEventListener('seeked', resolve, { once: true }))
    v.pause()
    return { duration: v.duration, played, afterSeek: v.currentTime, width: v.videoWidth, height: v.videoHeight,
      error: v.error?.code ?? null }
  })
  results.playback = state
  expect(state.error).toBeNull()
  expect(state.width).toBe(1080)
  expect(state.height).toBe(1920)
  expect(state.duration).toBeGreaterThan(40)
  expect(state.duration).toBeLessThan(60)
  await page.screenshot({ path: join(out, 'detail-light.png'), fullPage: true })

  const darkContext = await browser.newContext({ locale: 'ko-KR', timezoneId: 'Asia/Seoul', storageState: await context.storageState() })
  const mobile = await darkContext.newPage()
  await mobile.addInitScript(() => window.localStorage.setItem('ai-studio.theme', 'dark'))
  await mobile.setViewportSize({ width: 390, height: 844 })
  await mobile.goto(`${origin}/production/${id}`)
  await expect(mobile.getByLabel('최종 영상 미리보기')).toBeVisible()
  await expect(mobile.locator('html')).toHaveClass(/dark/)
  results.mobileOverflowPx = await mobile.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
  await mobile.screenshot({ path: join(out, 'detail-dark-mobile.png'), fullPage: true })
  await mobile.goto(`${origin}/channels/${channelId}`)
  await mobile.screenshot({ path: join(out, 'channel-dark-mobile.png'), fullPage: true })
  await darkContext.close()
  await page.goto(`${origin}/channels/${channelId}`)
  await page.screenshot({ path: join(out, 'channel-light.png'), fullPage: true })

  writeFileSync(join(out, 'live-result.json'), JSON.stringify(results, null, 2))
  log('PASS', results.mp4.sha256)
} catch (e) {
  writeFileSync(join(out, 'live-result.json'), JSON.stringify({ ...results, error: String(e) }, null, 2))
  await page.screenshot({ path: join(out, 'failure.png'), fullPage: true }).catch(() => {})
  throw e
} finally {
  await browser.close()
}
