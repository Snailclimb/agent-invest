const { default: playwright } = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
import { fileURLToPath } from 'node:url'
import fs from 'node:fs'
const out = process.env.SCREENSHOT_DIR || fileURLToPath(new URL('../../../screenshots/20261006-snapshot-history', import.meta.url))
const url = process.env.HISTORY_FIXTURE_URL || 'http://127.0.0.1:3000/tests/browser/history.html'
fs.mkdirSync(out, { recursive: true })
const browser = await playwright.chromium.launch({ channel: 'chrome', headless: true })
const page = await browser.newPage({ timezoneId: 'Asia/Shanghai' })
const errors = [], results = []
page.on('pageerror', e => errors.push(e.message))
page.on('console', m => { if (['warning', 'error'].includes(m.type())) errors.push(m.text()) })
page.on('requestfailed', r => errors.push(`${r.method()} ${r.url()}: ${r.failure()?.errorText}`))
page.on('response', r => { if (r.status() >= 400) errors.push(`${r.status()} ${r.url()}`) })
await page.addInitScript(() => localStorage.setItem('agentinvest-theme', 'light'))
for (const [width, height] of [[1440, 900], [1024, 768], [390, 844]]) {
  await page.setViewportSize({ width, height })
  await page.goto(url)
  for (const [name, label] of [['不完整记录', '执行证据不完整'], ['完整记录', '记录范围内证据完整'], ['实时报价记录', '记录范围内证据完整'], ['旧记录', '未记录执行快照'], ['新版本记录', '暂不支持此快照版本']]) {
    await page.getByRole('button', { name, exact: true }).click()
    await page.getByRole('button', { name: '详情', exact: true }).filter({ visible: true }).first().click()
    const dialog = page.getByRole('dialog', { name: '会话详情' })
    await dialog.getByText(label, { exact: true }).waitFor()
    await page.waitForTimeout(350)
    if (name === '不完整记录') {
      await dialog.getByText('调用用量记录不完整', { exact: true }).waitFor()
      await dialog.getByText('其他缺失原因：FUTURE_REASON', { exact: true }).waitFor()
      const summary = dialog.locator('.execution-snapshot summary')
      await summary.focus(); await page.keyboard.press('Enter')
      await dialog.getByText('提示词 1 · 技能 1 · 模型调用 1', { exact: true }).waitFor()
      if (!(await summary.evaluate(el => el.matches(':focus-visible')))) throw Error('Keyboard focus not visible')
    }
    if (name === '完整记录' || name === '实时报价记录') {
      await dialog.locator('.analysis-quality summary').click()
      const quality = dialog.locator('.analysis-quality')
      if (name === '完整记录') {
        const missing = quality.getByRole('listitem').filter({ hasText: '模型 18 / 证据 18' })
        await missing.getByText('对应的工具证据未保存或不可用', { exact: true }).waitFor()
        if (await missing.getByRole('button').count()) {
          throw Error('缺失的 PE 证据仍显示入口')
        }
        for (const [field, id, text] of [
          ['现价（元）', 'RESEARCHER:quote-1', '研究员的价格证据'],
          ['涨跌幅（%）', 'TECHNICAL_ANALYST:quote-1', '技术分析师的涨跌幅证据'],
          ['PE（倍）', 'RESEARCHER:quote-1', '研究员的价格证据'],
          ['参考价（元）', 'RESEARCHER:quote-1', '研究员的价格证据']
        ]) {
          const link = quality.getByRole('button', { name: `查看${field}的工具证据`, exact: true })
          await link.focus()
          await page.keyboard.press('Enter')
          const target = dialog.locator(`[data-evidence-id="${id}"]`)
          await target.getByText(text, { exact: true }).waitFor()
          await page.waitForFunction(id => document.activeElement?.dataset.evidenceId === id, id)
        }
        await page.screenshot({ path: `${out}/history-evidence-target-${width}x${height}.png` })
      } else {
        await quality.getByText('行情来源 Sina · 报价时间 2026-10-06 10:00:00', { exact: false }).waitFor()
        if (await quality.getByRole('button', { name: /工具证据/ }).count()) throw Error('实时报价错误关联工具证据')
      }
      await quality.scrollIntoViewIfNeeded()
    }
    const noOverflow = await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)
    const fits = await dialog.locator('.execution-snapshot').evaluate(el => el.scrollWidth <= el.clientWidth)
    results.push({ width, scenario: name, noOverflow, fits })
    await page.screenshot({ path: `${out}/history-${name}-${width}.png` })
    await dialog.getByRole('button', { name: 'Close this dialog' }).click()
  }
  await page.getByRole('button', { name: '完整记录', exact: true }).click()
  await page.evaluate(() => window.historyEvidenceFixture.defer())
  const detailButton = page.getByRole('button', { name: '详情', exact: true }).filter({ visible: true }).first()
  const evidenceDialog = page.getByRole('dialog', { name: '会话详情' })
  const closeEvidence = evidenceDialog.getByRole('button', { name: 'Close this dialog' })
  for (const count of [1, 2, 3]) {
    await detailButton.click()
    await page.waitForFunction(count => window.historyEvidenceFixture.count() === count, count)
    if (count < 3) {
      await closeEvidence.click()
      await evidenceDialog.waitFor({ state: 'hidden' })
    }
  }
  await evidenceDialog.locator('.analysis-quality summary').click()
  const evidenceLoadingText = evidenceDialog.getByText('正在加载工具证据', { exact: true }).first()
  await evidenceLoadingText.waitFor()
  await page.evaluate(() => window.historyEvidenceFixture.settle(1, 'error'))
  const loadingPreserved = await evidenceLoadingText.isVisible()
  const obsoleteWarning = await page.getByText('旧证据请求失败', { exact: true }).count()
  await page.evaluate(() => window.historyEvidenceFixture.settle(2, 'result'))
  const latestEvidenceLink = evidenceDialog.getByRole('button', { name: '查看现价（元）的工具证据', exact: true })
  await latestEvidenceLink.waitFor()
  await page.evaluate(() => window.historyEvidenceFixture.settle(0, 'empty'))
  if (!loadingPreserved || obsoleteWarning || !(await latestEvidenceLink.isVisible())) {
    throw Error('重复打开同一记录时，旧请求影响了当前证据')
  }
  await latestEvidenceLink.click()
  await evidenceDialog.getByText('研究员的价格证据', { exact: true }).waitFor()
  const noOverflow = await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)
  const fits = await evidenceDialog.locator('.detail-metadata').evaluate(el => el.scrollWidth <= el.clientWidth)
  results.push({ width, scenario: '同一记录证据响应乱序', noOverflow, fits })
  await page.screenshot({ path: `${out}/history-evidence-reopen-${width}x${height}.png` })
  await closeEvidence.click()
  await evidenceDialog.waitFor({ state: 'hidden' })
  await page.evaluate(() => window.historyEvidenceFixture.resume())
  for (const [fixture, reason, canRetry] of [
    ['限流记录', '行情查询限流', true],
    ['口径记录', '行情口径不匹配', true],
    ['普通用户', '行情查询限流', false]
  ]) {
    await page.getByRole('button', { name: fixture, exact: true }).click()
    await page.getByRole('button', { name: '详情', exact: true }).filter({ visible: true }).first().click()
    const dialog = page.getByRole('dialog', { name: '会话详情' })
    await dialog.getByText('查看会话信息、观点验证与工具证据', { exact: true }).click()
    const reasonText = dialog.getByText(reason, { exact: false })
    await reasonText.waitFor()
    const diagnostics = dialog.locator('.verification-diagnostics')
    await diagnostics.getByText('首次失败', { exact: true }).waitFor()
    await diagnostics.getByText('2026-10-06 08:00:00', { exact: true }).first().waitFor()
    const [source, latestFailureAt, retryAt] = {
      '限流记录': ['EastMoney', '2026-10-06 08:00:15', '2026-10-06 08:01:00'],
      '口径记录': ['Sina', '2026-10-06 08:00:00', '未记录'],
      '普通用户': ['未记录', '未记录', '未记录']
    }[fixture]
    const valueFor = label => diagnostics.locator('dt', { hasText: label }).locator('xpath=following-sibling::dd[1]')
    if (await valueFor('行情来源').textContent() !== source) throw Error(`行情来源错误: ${fixture}`)
    if (await valueFor('最近失败').textContent() !== latestFailureAt) throw Error(`最近失败时间错误: ${fixture}`)
    if (await valueFor('建议重试时间').textContent() !== retryAt) throw Error(`重试时间错误: ${fixture}`)
    if (fixture === '限流记录') await diagnostics.getByText('本地令牌桶限流', { exact: true }).waitFor()
    await diagnostics.scrollIntoViewIfNeeded()
    const retry = dialog.getByRole('button', { name: '补跑验证', exact: true })
    if ((await retry.count()) !== Number(canRetry)) throw Error(`补跑入口可见性错误: ${fixture}`)
    if (fixture !== '普通用户') {
      await page.screenshot({ path: `${out}/history-retry-${fixture}-${width}x${height}.png` })
    }
    if (fixture === '限流记录') {
      await retry.click()
      await diagnostics.getByText('上游限流或冷却', { exact: true }).waitFor()
      await diagnostics.getByText('BaiduKLine', { exact: true }).waitFor()
      await diagnostics.getByText('2026-10-06 08:03:00', { exact: true }).waitFor()
      await diagnostics.getByText('2026-10-06 08:05:00', { exact: true }).waitFor()
      await page.screenshot({ path: `${out}/history-upstream-${width}x${height}.png` })
      await retry.click()
      await dialog.getByText('已验证', { exact: true }).waitFor()
      await dialog.getByText('-10.00%', { exact: true }).waitFor()
      if (await dialog.getByText(reason, { exact: false }).count()) throw Error('补跑成功后仍显示旧原因')
      if (await diagnostics.count()) throw Error('补跑成功后仍显示旧诊断')
      if (await retry.count()) throw Error('已验证记录仍可补跑')
      await page.getByText('验证已完成', { exact: true }).waitFor({ state: 'hidden' })
    }
    const noOverflow = await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)
    const fits = await dialog.locator('.detail-metadata').evaluate(el => el.scrollWidth <= el.clientWidth)
    results.push({ width, scenario: fixture, noOverflow, fits })
    await dialog.getByRole('button', { name: 'Close this dialog' }).click()
  }
  await page.getByRole('button', { name: '明暗切换', exact: true }).click()
  await page.getByRole('button', { name: '不完整记录', exact: true }).click()
  await page.getByRole('button', { name: '详情', exact: true }).filter({ visible: true }).first().click()
  await page.waitForTimeout(400)
  await page.screenshot({ path: `${out}/history-dark-${width}.png` })
  await page.reload()
  await page.getByRole('button', { name: '详情', exact: true }).filter({ visible: true }).first().waitFor()
}
fs.writeFileSync(`${out}/results.json`, JSON.stringify({ url, mock: true, results, errors }, null, 2))
await browser.close()
console.log(JSON.stringify({ results, errors }))
if (errors.length || results.some(r => !r.noOverflow || !r.fits)) process.exitCode = 1
