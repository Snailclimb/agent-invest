import assert from 'node:assert/strict'
import { mkdir } from 'node:fs/promises'
import { join } from 'node:path'
import { loadEnv } from 'vite'

const { chromium } = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
const base = process.env.FRONTEND_URL || 'http://127.0.0.1:3000'
const local = ['127.0.0.1', 'localhost', '[::1]'].includes(new URL(base).hostname)
const login = local ? loadEnv('development', join(import.meta.dirname, '../..'), 'LOCAL_LOGIN_') : {}
const out = process.env.SCREENSHOT_DIR
if (out) await mkdir(out, { recursive: true })
const browser = await chromium.launch({ channel: 'chrome' })
try {
  for (const [width, height] of [[1440, 900], [1024, 768], [390, 844]]) {
    const page = await browser.newPage({ viewport: { width, height } })
    const errors = []
    page.on('pageerror', e => errors.push(e.message))
    page.on('console', m => { if (['warning', 'error'].includes(m.type())) errors.push(m.text()) })
    page.on('requestfailed', r => errors.push(r.url()))
    page.on('response', r => { if (r.status() >= 400) errors.push(r.url()) })
    await page.goto(base + '/login')
    const username = await page.getByPlaceholder('请输入用户名').inputValue()
    const password = await page.getByPlaceholder('请输入密码').inputValue()
    if (username || password) {
      assert.ok(local && await page.locator('script[src="/@vite/client"]').count(), '仅本地开发服务允许预填')
      assert.ok(username && password && username === login.LOCAL_LOGIN_USERNAME && password === login.LOCAL_LOGIN_PASSWORD,
        '预填内容必须与本地配置一致')
    }
    if (out) await page.screenshot({ path: join(out, 'login-' + width + 'x' + height + '.png') })
    await page.addInitScript(() => localStorage.setItem('token', 'history-test-only'))
    const pending = []
    const row = (name, status = 'COMPLETED') => ({
      id: 'session-' + name, stockName: name, stockCode: '600000', sessionStatus: status,
      createdAt: '2026-12-01T10:00:00', analysisMode: 'PIPELINE'
    })
    await page.route(url => url.pathname.startsWith('/api/'), async route => {
      const url = new URL(route.request().url())
      let data
      switch (url.pathname) {
        case '/api/auth/me': data = { role: 'USER' }; break
        case '/api/market/status': data = { trading: false }; break
        case '/api/analysis/history': {
          if (url.searchParams.get('stockCode') === 'A' || url.searchParams.get('pageNum') === '2') {
            pending.push(route)
            return
          }
          const name = url.searchParams.get('stockCode')
          data = { list: name === 'B' ? Array.from({ length: 20 }, (_, i) => row('B' + i)) : [row('活动记录', 'RUNNING')] }
          break
        }
        default: throw Error('未声明的请求 ' + url.pathname)
      }
      await route.fulfill({ json: { code: 200, data } })
    })
    await page.goto(base + '/history')
    const filter = page.getByPlaceholder('股票代码', { exact: true })
    const visibleText = value => page.getByText(value, { exact: true }).filter({ visible: true }).first()
    await visibleText('活动记录').waitFor()
    await page.getByRole('button', { name: '更多', exact: true }).filter({ visible: true }).first().click()
    await page.getByRole('menuitem', { name: '导出' }).waitFor()
    assert.equal(await page.getByRole('menuitem', { name: '删除' }).count(), 0)
    await page.keyboard.press('Escape')
    const search = async name => { await filter.fill(name); await filter.press('Enter') }
    const waitRequest = async (text, action) => {
      await Promise.all([page.waitForRequest(r => r.url().includes(text)), action()])
    }
    await waitRequest('stockCode=A', () => search('A'))
    await search('B')
    await visibleText('B0').waitFor()
    const finishOld = async name => {
      const route = pending.shift()
      assert.ok(route)
      await Promise.all([page.waitForEvent('requestfinished', r => r.url() === route.request().url()),
        route.fulfill({ json: { code: 200, data: { list: [row(name)] } } })])
      await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))))
      assert.equal(await visibleText(name).count(), 0)
    }
    await finishOld('过时筛选')
    await waitRequest('pageNum=2', () => page.getByRole('button', { name: '加载更多' }).click())
    await search('C')
    await visibleText('活动记录').waitFor()
    await finishOld('过时翻页')
    await page.reload()
    await visibleText('活动记录').waitFor()
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
    if (out) await page.screenshot({ path: join(out, 'history-' + width + 'x' + height + '.png') })
    await page.goto(base + '/tests/browser/research.html')
    await page.waitForFunction(() => typeof window.researchFixture?.restore === 'function')
    const cacheKey = 'agentinvest:chat-cache:test-owner:E2E-FIXTURE'
    await page.evaluate(async key => {
      localStorage.setItem('userId', 'test-owner')
      await window.researchFixture.restore()
      localStorage.setItem(key, JSON.stringify({ sessionId: 'other-tab', phase: 'running' }))
      const { analysisApi } = await import('/src/api/analysis.js')
      analysisApi.deleteHistoryByStockCode = async () => ({ data: 1 })
      analysisApi.listHistory = async () => ({ data: { list: [{ id: 'other-tab', sessionStatus: 'RUNNING' }] } })
    }, cacheKey)
    await page.getByRole('button', { name: '更多操作' }).click()
    await page.getByRole('menuitem', { name: '删除该股票分析历史' }).click()
    await page.getByRole('button', { name: '删除', exact: true }).click()
    await page.getByText('已删除 1 条已结束的分析记录').waitFor()
    await page.waitForFunction(() => window.researchFixture.stats().resumes === 1)
    assert.equal(await page.evaluate(key => JSON.parse(localStorage.getItem(key)).sessionId, cacheKey), 'other-tab')
    if (out) await page.screenshot({ path: join(out, 'chat-history-' + width + 'x' + height + '.png') })
    assert.deepEqual(errors, [])
    await page.close()
    console.log(width + 'x' + height + ' passed')
  }
} finally {
  await browser.close()
}
