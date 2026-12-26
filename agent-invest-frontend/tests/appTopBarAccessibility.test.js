import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'

const source = await readFile(new URL('../src/components/AppTopBar.vue', import.meta.url), 'utf8')

test('icon-only top-bar actions expose stable accessible names', () => {
  assert.match(source, /aria-label="预警中心"/)
  assert.match(source, /aria-label="全局设置"/)
  assert.match(source, /:aria-label="isDark \? '切换浅色模式' : '切换深色模式'"/)
})

test('top bar maps every sidebar route to a title and shares the mobile breakpoint', () => {
  for (const title of ['市场总览', '个股研究', '持仓看板', '分析记录', '预警中心', '市场动态', '分析策略', 'Agent 能力']) {
    assert.ok(source.includes(`'${title}'`), `missing title ${title}`)
  }
  assert.match(source, /isMobileViewport\(window\.innerWidth\)/)
  assert.doesNotMatch(source, /innerWidth\s*>=\s*768/)
})
