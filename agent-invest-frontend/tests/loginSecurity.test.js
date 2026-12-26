import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'
import { resolveConfig } from 'vite'

const source = await readFile(new URL('../src/views/Login.vue', import.meta.url), 'utf8')

test('login form does not ship prefilled credentials', () => {
  assert.match(
    source,
    /const loginForm = reactive\(\{\s*username: '',\s*password: ''\s*\}\)/
  )
  assert.doesNotMatch(source, /password:\s*['"][^'"\r\n]+['"]/)
})

test('login prefill is opt-in and limited to the local development server', async t => {
  const env = process.env
  process.env = { ...env }
  t.after(() => { process.env = env })
  const prefill = async (command, host, mode = 'development') => {
    const config = await resolveConfig({ root: import.meta.dirname + '/..', mode, server: { host } }, command)
    return config.define?.['import.meta.env.LOCAL_LOGIN']
  }
  process.env.VITE_API_PROXY_TARGET = 'http://127.0.0.1:8888'
  process.env.LOCAL_LOGIN_USERNAME = 'test-user'
  process.env.LOCAL_LOGIN_PASSWORD = ''
  assert.equal(await prefill('serve', '127.0.0.1'), undefined)
  process.env.LOCAL_LOGIN_PASSWORD = 'test-only'
  assert.deepEqual(JSON.parse(await prefill('serve', '127.0.0.1')), {
    username: 'test-user', password: 'test-only'
  })
  assert.equal(await prefill('serve', '0.0.0.0'), undefined)
  assert.equal(await prefill('build', '127.0.0.1'), undefined)
  assert.equal(await prefill('build', '127.0.0.1', 'production'), undefined)
  process.env.VITE_API_PROXY_TARGET = 'https://example.org'
  assert.equal(await prefill('serve', '127.0.0.1'), undefined)
})
