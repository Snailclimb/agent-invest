import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'

const source = await readFile(new URL('../src/components/GlobalSettingsDialog.vue', import.meta.url), 'utf8')

test('MCP tools require an explicit local allow decision', () => {
  assert.match(source, /远端只读声明仅供参考/)
  assert.match(source, /allowedTools/)
  assert.match(source, /updateMcpToolPermission/)
  assert.match(source, /setToolPermission/)
  assert.match(source, /min\(720px, 92vw\)/)
  assert.match(source, /允许 Agent 调用/)
})
