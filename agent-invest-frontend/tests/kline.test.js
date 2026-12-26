import assert from 'node:assert/strict'
import test from 'node:test'

import {
  INDEX_KLINE_PERIODS,
  describeKLineCoverage,
  describeKLineResult,
  mapKLineResult,
  isLatestKLineRequest,
  mapKLineData,
  resolveKLineQuery,
  resolveKLineRequestState
} from '../src/utils/kline.js'

test('指数 K 线仅开放日K、月K和年K三个周期', () => {
  assert.deepEqual(INDEX_KLINE_PERIODS, [
    { value: 'day', label: '日K' },
    { value: 'month', label: '月K' },
    { value: 'year', label: '年K' }
  ])
})

test('周期查询直接使用后端聚合并应用展示上限', () => {
  assert.deepEqual(resolveKLineQuery('day'), { period: 'day', days: 180 })
  assert.deepEqual(resolveKLineQuery('month'), { period: 'month', days: 360 })
  assert.deepEqual(resolveKLineQuery('year'), { period: 'year', days: 50 })
  assert.deepEqual(resolveKLineQuery('unknown'), { period: 'day', days: 180 })
})

test('K 线映射过滤非法数据并按日期升序', () => {
  const result = mapKLineData([
    { date: '2026-07-10', open: '12', high: '13', low: '11', close: '12.5' },
    { date: null, open: 1, high: 1, low: 1, close: 1 },
    ['2026-07-09', 10, 11, 9, 10.5],
    { date: '2026-07-08', open: 'bad', high: 11, low: 9, close: 10 }
  ])

  assert.deepEqual(result, [
    { time: '2026-07-09', open: 10, high: 11, low: 9, close: 10.5 },
    { time: '2026-07-10', open: 12, high: 13, low: 11, close: 12.5 }
  ])
})

test('请求状态覆盖 loading、empty、error 和 ready', () => {
  assert.equal(resolveKLineRequestState({ loading: true, data: [] }), 'loading')
  assert.equal(resolveKLineRequestState({ error: new Error('boom'), data: [] }), 'error')
  assert.equal(resolveKLineRequestState({ data: [] }), 'empty')
  assert.equal(resolveKLineRequestState({ data: [{ time: '2026-07-10' }] }), 'ready')
})

test('仅接受当前请求序号的响应', () => {
  assert.equal(isLatestKLineRequest(7, 7), true)
  assert.equal(isLatestKLineRequest(6, 7), false)
})

test('覆盖范围来自实际响应，不将请求上限当作已返回数量', () => {
  assert.equal(describeKLineCoverage([], 'month'), '')
  const text = describeKLineCoverage([{ time: '2023-01-31' }, { time: '2026-09-30' }], 'month')
  assert.match(text, /2 根月 K/)
  assert.match(text, /2023-01-31 至 2026-09-30/)
  assert.match(text, /非全历史/)
  assert.match(text, /末柱可能尚未结束/)
})

test('合法空、失败和 stale 分别映射为不同的界面状态', () => {
  for (const outcome of ['empty', 'error', 'timeout', 'rate_limited', 'busy', 'unavailable']) {
    const result = mapKLineResult({ data: [], outcome, stale: false })
    assert.equal(describeKLineResult(result).state, outcome === 'empty' ? 'empty' : 'error')
  }
  const result = mapKLineResult({ data: [{ date: '2026-09-30', open: 10, high: 11, low: 9, close: 10 }],
    outcome: 'stale', stale: true, source: 'Sina', fetchedAt: '2026-09-30T08:00:00Z', fallbackReason: 'timeout' })
  assert.equal(describeKLineResult(result).state, 'ready')
  assert.match(describeKLineResult(result).notice, /历史缓存.*超时/)
  assert.match(describeKLineResult(result).sourceText, /新浪/)
})

test('未知协议和数据状态冲突不能伪装成合法空或成功', () => {
  for (const result of [null, [], { data: [], outcome: 'fresh', stale: false },
    { data: [], outcome: 'future', stale: false }, { data: [], outcome: 'empty', stale: true }]) {
    assert.throws(() => mapKLineResult(result))
  }
})

test('新结果契约拒绝重复柱或坏 OHLC，不返回残缺图表', () => {
  const row = { date: '2026-09-30', open: 10, high: 11, low: 9, close: 10 }
  for (const data of [[row, row], [row, { ...row, date: '2026-09-29', low: 12 }]]) {
    assert.throws(() => mapKLineResult({ data, outcome: 'fresh', stale: false }))
  }
})

test('价格和成交量口径按元数据展示，未知值不推断为未复权或股', () => {
  const data = [{ date: '2026-09-30', open: 10, high: 11, low: 9, close: 10 }]
  const describe = (adjustment, volumeUnit) => describeKLineResult(mapKLineResult({
    data, outcome: 'fresh', stale: false, adjustment, volumeUnit
  })).sourceText
  assert.match(describe('QFQ', 'LOT'), /价格口径：前复权.*成交量单位：手（100 股）/)
  assert.match(describe('UNADJUSTED', 'SHARE'), /价格口径：不复权.*成交量单位：股/)
  assert.match(describe('INDEX', 'UNKNOWN'), /价格口径：指数点位.*成交量单位：未核验/)
  assert.match(describe('future', undefined), /价格口径：未核验.*成交量单位：未核验/)
  const failed = describeKLineResult(mapKLineResult({ data: [], outcome: 'incompatible_basis', stale: false }))
  assert.equal(failed.state, 'error')
})

test('限流提示区分本地频率、上游冷却和协调服务故障', () => {
  const message = (failureReason, retryAt) => describeKLineResult({data: [], outcome: 'rate_limited', failureReason, retryAt}).message
  assert.match(message('local_rate_limit', new Date(Date.now() + 5000).toISOString()), /请求较频繁.*秒/)
  assert.match(message('upstream_cooldown', new Date(Date.now() + 1800000).toISOString()), /数据源暂时限制访问.*分钟/)
  assert.match(message('coordination_unavailable'), /数据服务暂时不可用/)
})
