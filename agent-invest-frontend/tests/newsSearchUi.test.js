import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'

const settingsSource = await readFile(
  new URL('../src/components/GlobalSettingsDialog.vue', import.meta.url),
  'utf8'
)
const newsSource = await readFile(new URL('../src/views/News.vue', import.meta.url), 'utf8')

test('provider test stops when saving the edited configuration fails', () => {
  assert.match(
    settingsSource,
    /const saved = await saveSearchConfig\(\)\s+if \(!saved\) return\s+const res = await searchConfigApi\.testProvider/
  )
})

test('news page describes the hot and latest switch as sorting, not source selection', () => {
  assert.match(newsSource, /列表可按热门或最新排序/)
  assert.doesNotMatch(newsSource, /数据来源可在右上角切换/)
})
