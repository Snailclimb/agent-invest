const { default: playwright } = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
import fs from 'node:fs'
import { fileURLToPath } from 'node:url'

const out = process.env.SCREENSHOT_DIR || fileURLToPath(new URL('../../../screenshots/20261026-analysis-resume', import.meta.url))
fs.mkdirSync(out, { recursive: true })
const browser = await playwright.chromium.launch({ channel: 'chrome', headless: true })
const page = await browser.newPage()
const url = 'http://127.0.0.1:3000/tests/browser/research.html'
const checks = []
const errors = []
page.on('pageerror', error => errors.push(error.message))
page.on('console', message => { if (['error', 'warning'].includes(message.type())) errors.push(message.text()) })
page.on('requestfailed', request => errors.push(`${request.method()} ${request.url()}: ${request.failure()?.errorText}`))
page.on('response', response => { if (response.status() >= 400) errors.push(`${response.status()} ${response.url()}`) })
const event = (name, data = {}) => page.evaluate(([n, d]) => window.researchFixture.event(n, d), [name, data])
const stats = () => page.evaluate(() => window.researchFixture.stats())
const check = (name, pass, detail) => {
  checks.push({ name, pass, detail })
  if (!pass) console.log('FAIL', name, detail)
}
const outputText = () => page.locator('.role-output').first().innerText()

for (const [width, height] of [[1440, 900], [1024, 768], [390, 844]]) {
  await page.setViewportSize({ width, height })
  await page.goto(url)
  await page.getByRole('button', { name: '开始分析', exact: true }).click()
  await event('agent-message', { role: 'RESEARCHER', content: '固定A' })
  await page.evaluate(() => window.researchFixture.disconnect())
  check(`disconnect-lock-${width}`, await page.getByText('连接中断，正在自动恢复…', { exact: true }).count() === 1 && await page.evaluate(() => window.researchFixture.busy()), '断线后保持原任务和发起锁')
  await event('agent-message', { role: 'RESEARCHER', content: '固定B' })
  await event('agent-message', { role: 'RESEARCHER', content: '固定C' })
  await page.waitForFunction(() => window.researchFixture.stats().resumes === 1)
  await page.waitForFunction(() => document.querySelector('.role-output')?.innerText.includes('固定A固定B固定C'))
  check(`resume-exact-${width}`, (await outputText()).includes('固定A固定B固定C') && (await stats()).initiates === 1, await stats())

  await page.evaluate(() => window.researchFixture.disconnect())
  await event('agent-message', { role: 'RESEARCHER', content: '固定D' })
  await page.waitForFunction(() => window.researchFixture.stats().resumes === 2)
  await page.waitForFunction(() => document.querySelector('.role-output')?.innerText.includes('固定A固定B固定C固定D'))
  await page.evaluate(() => window.researchFixture.duplicateLatest())
  await page.waitForTimeout(150)
  const repeatedText = await outputText()
  check(`repeat-resume-${width}`, repeatedText.includes('固定A固定B固定C固定D') && !repeatedText.includes('固定D固定D') && (await stats()).initiates === 1, await stats())
  await page.screenshot({ path: `${out}/analysis-resume-${width}.png`, animations: 'disabled' })

  await page.evaluate(() => window.researchFixture.disconnect())
  await event('agent-message', { role: 'PORTFOLIO_MANAGER', content: '固定最终结论', contentOverride: true })
  await event('session-complete')
  await page.waitForFunction(() => window.researchFixture.stats().resumes === 3)
  await page.waitForFunction(() => document.querySelector('.run-main-body')?.innerText.trim() === '固定最终结论')
  check(`complete-offline-${width}`, !await page.evaluate(() => window.researchFixture.busy()) && (await page.locator('.run-main-body').innerText()).trim() === '固定最终结论' && (await stats()).initiates === 1, await stats())
  check(`layout-${width}`, await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), '页面无横向溢出')
  await page.screenshot({ path: `${out}/analysis-resume-complete-${width}.png`, animations: 'disabled' })
}

fs.writeFileSync(`${out}/results.json`, JSON.stringify({ url, fixedOutput: true, mock: true, checks, errors }, null, 2))
await browser.close()
console.log(JSON.stringify({ checks, errors }))
if (errors.length || checks.some(check => !check.pass)) process.exitCode = 1
