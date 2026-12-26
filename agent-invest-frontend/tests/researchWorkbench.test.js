import assert from 'node:assert/strict'
import test from 'node:test'

import {
  getDailyFundFlowPoints,
  isSafeResearchUrl,
  mapFundFlowSeries,
  resolveResearchSectionState,
  shouldUseResearchCache,
  toResearchChartTime
} from '../src/utils/researchWorkbench.js'
import { createResearchWorkbenchState } from '../src/composables/researchWorkbenchState.js'
import { createLatestRequestGuard } from '../src/utils/latestRequestGuard.js'

test('研究分区状态覆盖加载、刷新、成功、空、降级和错误', () => {
  assert.equal(resolveResearchSectionState({ status: 'idle' }), 'idle')
  assert.equal(resolveResearchSectionState({ status: 'loading' }), 'loading')
  assert.equal(resolveResearchSectionState({ status: 'refreshing' }), 'refreshing')
  assert.equal(resolveResearchSectionState({ status: 'SUCCESS' }), 'success')
  assert.equal(resolveResearchSectionState({ status: 'EMPTY' }), 'empty')
  assert.equal(resolveResearchSectionState({ status: 'DEGRADED' }), 'degraded')
  assert.equal(resolveResearchSectionState({ status: 'FAILED' }), 'error')
})

test('仅在可缓存状态且未超过 TTL 时复用研究结果', () => {
  const now = Date.parse('2026-07-11T10:30:00+08:00')
  assert.equal(shouldUseResearchCache({ status: 'SUCCESS', loadedAt: now - 29_000 }, now, 30_000), true)
  assert.equal(shouldUseResearchCache({ status: 'SUCCESS', loadedAt: now - 30_000 }, now, 30_000), true)
  assert.equal(shouldUseResearchCache({ status: 'EMPTY', loadedAt: now - 30_001 }, now, 30_000), false)
  assert.equal(shouldUseResearchCache({ status: 'FAILED', loadedAt: now - 1_000 }, now, 30_000), false)
})

test('资金流映射过滤非法点并按时间升序', () => {
  assert.deepEqual(mapFundFlowSeries([
    { time: '10:00', mainNet: '20', largeNet: '8' },
    { time: '10:00', mainNet: '21', largeNet: '9' },
    { time: '', mainNet: 10 },
    { time: '09:30', mainNet: '-5', largeNet: null },
    { time: '09:45', mainNet: 'bad' }
  ]), [
    { time: '09:30', mainNet: -5, largeNet: null },
    { time: '10:00', mainNet: 21, largeNet: 9 }
  ])
})

test('图表时间始终归一为 UNIX 秒', () => {
  assert.equal(toResearchChartTime('2026-07-10', 0), 1783641600)
  assert.equal(toResearchChartTime('2026-07-10 15:00', 0), 1783666800)
  assert.equal(typeof toResearchChartTime('bad-time', 2), 'number')
})

test('资金工作台只读取日级数据', () => {
  const daily = [{ time: '2026-07-10' }]
  assert.deepEqual(getDailyFundFlowPoints({
    minute: [{ time: '15:00' }],
    daily
  }), daily)
  assert.deepEqual(getDailyFundFlowPoints({ minute: [{ time: '15:00' }] }), [])
})

test('研究资讯链接只允许 http 和 https', () => {
  assert.equal(isSafeResearchUrl('https://example.com/report'), true)
  assert.equal(isSafeResearchUrl('http://example.com/news'), true)
  assert.equal(isSafeResearchUrl('javascript:alert(1)'), false)
  assert.equal(isSafeResearchUrl('file:///tmp/report'), false)
  assert.equal(isSafeResearchUrl('/relative/report'), false)
  assert.equal(isSafeResearchUrl(''), false)
})

test('同一规范化股票分区复用同一个 Promise 和网络请求', async () => {
  const pending = deferred()
  let calls = 0
  const state = createState(() => {
    calls += 1
    return pending.promise
  })

  const first = state.loadSection('SH600519', 'quote')
  const second = state.loadSection('600519', 'quote')
  assert.equal(first, second)
  assert.equal(calls, 1)

  pending.resolve(snapshot('600519', 'quote', 'SUCCESS', { price: 1200 }))
  await first
  assert.equal(state.getEntry('sh600519', 'quote').data.price, 1200)
})

test('切股失效后旧响应不会写回', async () => {
  const pending = deferred()
  const state = createState(() => pending.promise)
  const request = state.loadSection('600519', 'quote')

  state.invalidateStock('sh600519')
  pending.resolve(snapshot('600519', 'quote', 'SUCCESS', { price: 1200 }))
  await request

  assert.equal(state.getEntry('600519', 'quote').data, null)
  assert.equal(state.getEntry('600519', 'quote').status, 'loading')
})

test('有效缓存跨股票代码格式复用且失败结果立即重试', async () => {
  let calls = 0
  const responses = [
    snapshot('600519', 'quote', 'SUCCESS', { price: 1200 }),
    snapshot('600519', 'events', 'FAILED', null),
    snapshot('600519', 'events', 'SUCCESS', [{ title: '恢复' }])
  ]
  const state = createState(() => Promise.resolve(responses[calls++]))

  await state.loadSection('600519', 'quote')
  await state.loadSection('sh600519', 'quote')
  assert.equal(calls, 1)

  await state.loadSection('600519', 'events')
  await state.loadSection('600519', 'events')
  assert.equal(calls, 3)
  assert.equal(state.getEntry('600519', 'events').status, 'SUCCESS')
})

function createState(getResearchSnapshot) {
  return createResearchWorkbenchState({
    entries: {},
    getResearchSnapshot,
    createRequestGuard: createLatestRequestGuard,
    now: () => Date.parse('2026-07-11T10:30:00+08:00')
  })
}

function deferred() {
  let resolve
  const promise = new Promise(done => { resolve = done })
  return { promise, resolve }
}

function snapshot(stockCode, section, status, data) {
  return {
    data: {
      stockCode,
      sections: { [section]: { status, data, sources: [] } }
    }
  }
}
