import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'

const source = await readFile(new URL('../src/views/Login.vue', import.meta.url), 'utf8')

test('login form does not ship prefilled credentials', () => {
  assert.match(
    source,
    /const loginForm = reactive\(\{\s*username: '',\s*password: ''\s*\}\)/
  )
  assert.doesNotMatch(source, /password:\s*['"][^'"\r\n]+['"]/)
})
