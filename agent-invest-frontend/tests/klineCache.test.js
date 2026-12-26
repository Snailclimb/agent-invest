import assert from 'node:assert/strict'
import test from 'node:test'

import {
  peek,
  fetchKLine,
  refreshSilently,
  configureKLineCache,
  __resetForTest
} from '../src/utils/klineCache.js'

const fetchedAt = new Date().toISOString()
const bar = close => ({ time: '2026-09-30', open: close, high: close, low: close, close })
const result = (close = 1, outcome = 'fresh') => ({ data: close == null ? [] : [bar(close)],
  outcome, stale: outcome === 'stale', source: 'Sina', fetchedAt })
const delay = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
test('fresh 命中：peek 不调用 fetcher，直接返回缓存', async () => {
  __resetForTest()
  let calls = 0
  configureKLineCache(async () => {
    calls++
    return result(9)
  })
  await fetchKLine('a', 'day', 180)

  const hit = peek('a', 'day', 180)

  assert.equal(calls, 1, 'peek 不应触发额外抓取')
  assert.ok(hit, '应命中缓存')
  assert.equal(hit.fresh, true, '应判定为 fresh')
  assert.deepEqual(hit.result.data, [bar(9)])
})

test('同 key 并发去重：fetcher 只调用一次', async () => {
  __resetForTest()
  let calls = 0
  configureKLineCache(async () => {
    calls++
    await delay(20)
    return result(1)
  })

  await Promise.all([
    fetchKLine('b', 'day', 180),
    fetchKLine('b', 'day', 180),
    fetchKLine('b', 'day', 180)
  ])

  assert.equal(calls, 1, '并发同 key 只应抓取一次')
})


test('空结果不缓存，下一次用户请求可以恢复', async () => {
  __resetForTest()
  let calls = 0
  configureKLineCache(async () => ++calls === 1 ? result(null, 'empty') : result(2))
  assert.equal((await fetchKLine('c', 'month', 360)).outcome, 'empty')
  assert.equal(peek('c', 'month', 360), null)
  assert.deepEqual((await fetchKLine('c', 'month', 360)).data, [bar(2)])
  assert.equal(calls, 2)
})

test('后台刷新返回新值给图表，失败保留旧缓存且允许重试', async () => {
  __resetForTest()
  configureKLineCache(async () => result(1))
  await fetchKLine('d', 'day', 180)
  configureKLineCache(async () => { throw new Error('offline') })
  assert.equal(await refreshSilently('d', 'day', 180), null)
  assert.deepEqual(peek('d', 'day', 180).result.data, [bar(1)])
  configureKLineCache(async () => result(2))
  assert.deepEqual((await refreshSilently('d', 'day', 180)).data, [bar(2)])
  assert.deepEqual(peek('d', 'day', 180).result.data, [bar(2)])
})

test('服务端 stale 不在前端变成 fresh，保留原始来源与抓取时间', async () => {
  __resetForTest()
  configureKLineCache(async () => result(1, 'stale'))
  await fetchKLine('e', 'day', 180)
  const hit = peek('e', 'day', 180)
  assert.equal(hit.fresh, false)
  assert.equal(hit.result.source, 'Sina')
  assert.equal(hit.result.fetchedAt, fetchedAt)
})

test('限流结果不缓存为合法空，恢复后可以重新请求', async () => {
  __resetForTest()
  configureKLineCache(async () => result(null, 'rate_limited'))
  assert.equal((await fetchKLine('f', 'day', 180)).outcome, 'rate_limited')
  assert.equal(peek('f', 'day', 180), null)
  configureKLineCache(async () => result(2))
  assert.equal((await fetchKLine('f', 'day', 180)).outcome, 'fresh')
})

test('业务限流刷新保留最后成功数据及原始采集时间', async () => {
  __resetForTest()
  configureKLineCache(async () => result(9))
  await fetchKLine('limited', 'day', 180)
  const fetchedAt = peek('limited', 'day', 180).result.fetchedAt
  configureKLineCache(async () => ({ ...result(null, 'rate_limited'), failureReason: 'upstream_cooldown', retryAt: new Date(Date.now() + 60_000).toISOString() }))
  const refreshed = await refreshSilently('limited', 'day', 180)
  assert.equal(refreshed.outcome, 'stale')
  assert.equal(refreshed.fallbackReason, 'rate_limited')
  assert.equal(peek('limited', 'day', 180).result.fetchedAt, fetchedAt)
  assert.equal(peek('limited', 'day', 180).fresh, false)
  assert.deepEqual(refreshed.data, [bar(9)])
})

test('冷却期内连续重试不重复请求后端', async () => {
  __resetForTest()
  let calls = 0
  configureKLineCache(async () => {
    calls++
    return { ...result(null, 'rate_limited'), retryAt: new Date(Date.now() + 60_000).toISOString() }
  })
  await fetchKLine('cooldown', 'day', 180)
  await fetchKLine('cooldown', 'day', 180)
  assert.equal(calls, 1)
  assert.equal(peek('cooldown', 'day', 180), null)
})

test('冷却结束后允许重新抓取，成功结果清除旧失败原因', async (t) => {
  __resetForTest()
  const now = Date.now()
  configureKLineCache(async () => ({ ...result(null, 'rate_limited'), retryAt: new Date(now + 1000).toISOString() }))
  await fetchKLine('recovered', 'day', 180)
  t.mock.method(Date, 'now', () => now + 1001)
  configureKLineCache(async () => result(3))
  const recovered = await fetchKLine('recovered', 'day', 180)
  assert.equal(recovered.outcome, 'fresh')
  assert.equal(recovered.retryAt, undefined)
})

test('超过七天的旧数据不能因刷新失败重新进入缓存', async () => {
  __resetForTest()
  configureKLineCache(async () => ({ ...result(9), fetchedAt: new Date(Date.now() - 8 * 86400_000).toISOString() }))
  await fetchKLine('expired', 'day', 180)
  configureKLineCache(async () => result(null, 'rate_limited'))
  const refreshed = await refreshSilently('expired', 'day', 180)
  assert.equal(refreshed.outcome, 'rate_limited')
  assert.equal(peek('expired', 'day', 180), null)
})
