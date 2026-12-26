import test from 'node:test'
import assert from 'node:assert/strict'
import { monitorStatus, monitorFailure } from '../src/utils/monitorState.js'

test('过期快照覆盖正常状态，未知不显示健康', () => {
  assert.equal(monitorStatus({ status: 'UP', expiresAt: '2026-10-04T00:00:00Z' }, Date.parse('2026-10-04T00:01:00Z')).text, '状态已过期')
  assert.equal(monitorStatus({ status: 'UNKNOWN' }, 0).text, '尚未检测')
  assert.equal(monitorStatus({ status: 'UNKNOWN', code: 'DISABLED' }, 0).text, '采样已关闭')
})
test('HTTP 或业务鉴权失败清除快照，网络失败仅保留旧快照', () => {
  assert.equal(monitorFailure({ code: 403 }).terminal, true)
  assert.equal(monitorFailure({ response: { status: 401 } }).terminal, true)
  assert.equal(monitorFailure({ response: { status: 503 } }).terminal, false)
  assert.equal(monitorFailure(new Error('offline')).terminal, false)
  assert.match(monitorFailure({ code: 429 }).message, /刷新过于频繁/)
})
