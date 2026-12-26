import test from 'node:test'
import assert from 'node:assert/strict'
import { signalStatus, measurementText, qualityText, trendPoints } from '../src/utils/runtimeMonitor.js'
test('expired observations become unknown and running work remains visible', () => {
  const now = Date.now()
  const item = { status: 'SUCCESS', observedAt: new Date(now - 900000).toISOString(), active: 0 }
  assert.equal(signalStatus(item, now).text, '暂无近期观测')
  assert.equal(signalStatus({ ...item, active: 2 }, now).text, '运行中 · 2')
  assert.equal(signalStatus({ status: 'SUCCESS' }, now).type, 'info')
})
test('unknown values and market calendar gaps are never rendered healthy', () => {
  assert.equal(measurementText({ value: null }), '未知')
  assert.equal(measurementText({ value: NaN }), '未知')
  assert.match(qualityText({ period: 'day', dataDate: '2026-09-30' }, null), /无法判断/)
  assert.match(qualityText({ period: 'day', dataDate: '2026-09-30' }, '2026-09-30'), /已覆盖/)
  assert.match(qualityText({ period: 'day', dataDate: '2026-09-29' }, '2026-09-30'), /停牌/)
  assert.match(qualityText({ stale: true }, '2026-09-30'), /旧缓存/)
})
test('trend segments stop at missing samples', () => {
  const points = trendPoints([1, 2, null, 3, 4].map(value => ({ measurements: [{ id: 'heap', value }] })), 'heap')
  assert.equal(points.length, 2)
  assert.equal(trendPoints([{ measurements: [] }], 'heap').length, 0)
})
