import assert from 'node:assert/strict'
import { mkdir } from 'node:fs/promises'
import { join } from 'node:path'
import { setTimeout as delay } from 'node:timers/promises'
import { monitorFixtureData } from './monitorFixtureData.js'

const { chromium } = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
const url = new URL('/system/monitor', process.env.FRONTEND_URL || 'http://127.0.0.1:3000').href
const browser = await chromium.launch({ channel: 'chrome' })
try {
  for (const [width, height] of [[1440, 900], [1024, 768], [390, 844]]) {
    const page = await browser.newPage({ viewport: { width, height } })
    const errors = []
    const overviewPath = '/api/system/monitor/overview'
    let mode = 'success'
    page.on('pageerror', error => errors.push(error.message))
    page.on('console', message => {
      if (!['warning', 'error'].includes(message.type())) return
      if (new URL(message.location().url || url).pathname === overviewPath && ['offline', 'httpError'].includes(mode)) return
      errors.push(message.text())
    })
    page.on('requestfailed', request => {
      if (new URL(request.url()).pathname !== overviewPath || mode !== 'offline') errors.push(request.url())
    })
    page.on('response', response => {
      if (response.status() >= 400 && !(response.status() === 503 && new URL(response.url()).pathname === overviewPath && mode === 'httpError')) {
        errors.push(response.status() + ' ' + response.url())
      }
    })
    await page.addInitScript(() => localStorage.setItem('token', 'monitor-fixture'))
    await page.route('**/api/auth/me', route => route.fulfill({ json: { code: 200, data: { role: 'ADMIN' } } }))
    await page.route('**/api/market/status', route => route.fulfill({ json: { code: 200, data: { trading: false } } }))
    await page.route('**' + overviewPath, async route => {
      if (mode === 'offline') return route.abort('internetdisconnected')
      if (mode === 'httpError') return route.fulfill({ status: 503, json: { message: 'unavailable' } })
      if (mode === 'businessError') return route.fulfill({ json: { code: 429, message: 'rate limited' } })
      await delay(50)
      const { data } = monitorFixtureData()
      data.components[0].elapsedMs = 7
      return route.fulfill({ json: { code: 200, data } })
    })

    await page.goto(url)
    const timing = page.getByText(/^本次请求耗时 \d+ ms$/)
    const refresh = page.getByRole('button', { name: '刷新状态' })
    await timing.waitFor()
    assert.ok(Number((await timing.innerText()).match(/\d+/)[0]) >= 45)
    await page.getByText('7 ms', { exact: true }).waitFor()
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
    if (process.env.SCREENSHOT_DIR) {
      await mkdir(process.env.SCREENSHOT_DIR, { recursive: true })
      await page.screenshot({ path: join(process.env.SCREENSHOT_DIR, 'system-monitor-' + width + 'x' + height + '.png') })
    }
    for (const failureMode of ['businessError', 'httpError', 'offline']) {
      mode = failureMode
      await refresh.click()
      await page.waitForFunction(() => !document.querySelector('.monitor-actions button').disabled)
      await page.getByText(mode === 'businessError' ? /刷新过于频繁/ : /监控接口暂时不可达/).waitFor()
      assert.equal(await timing.count(), mode === 'offline' ? 0 : 1)
      await page.getByText('7 ms', { exact: true }).waitFor()
    }
    mode = 'success'
    await refresh.click()
    await timing.waitFor()
    await page.getByText(/监控接口暂时不可达/).waitFor({ state: 'hidden' })
    await page.reload()
    await timing.waitFor()
    assert.deepEqual(errors, [])
    await page.close()
    console.log(width + 'x' + height + ' passed')
  }
} finally {
  await browser.close()
}
