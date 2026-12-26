import assert from 'node:assert/strict'
import test from 'node:test'

import {
  buildQuoteSWRKey,
  clearSWRCache,
  getSWRValue,
  revalidateSWR,
  setSWRValue
} from '../src/utils/passiveSWR.js'

test.beforeEach(() => clearSWRCache())

test('quote keys normalize, deduplicate and sort stock codes', () => {
  assert.equal(
    buildQuoteSWRKey([' SZ000001 ', '600519', 'sz000001']),
    'market:quotes:600519,sz000001'
  )
})

test('fresh cache produces zero loader calls', async () => {
  setSWRValue('market-status', { status: '交易中' }, 1_000)
  let calls = 0

  const value = await revalidateSWR({
    key: 'market-status',
    ttl: 30_000,
    now: 20_000,
    loader: async () => {
      calls += 1
      return { status: '休市' }
    }
  })

  assert.deepEqual(value, { status: '交易中' })
  assert.equal(calls, 0)
})

test('stale value remains readable while one background request refreshes it', async () => {
  setSWRValue('quotes', [{ code: '600519', price: 1_200 }], 1_000)
  let resolveLoader
  let calls = 0
  const loader = () => {
    calls += 1
    return new Promise(resolve => { resolveLoader = resolve })
  }

  const first = revalidateSWR({ key: 'quotes', ttl: 10_000, now: 20_000, loader })
  const second = revalidateSWR({ key: 'quotes', ttl: 10_000, now: 20_000, loader, force: true })

  assert.deepEqual(getSWRValue('quotes'), [{ code: '600519', price: 1_200 }])
  assert.equal(calls, 1)
  assert.equal(first, second)

  resolveLoader([{ code: '600519', price: 1_210 }])
  assert.deepEqual(await first, [{ code: '600519', price: 1_210 }])
  assert.deepEqual(getSWRValue('quotes'), [{ code: '600519', price: 1_210 }])
})

test('failed refresh preserves the last successful snapshot', async () => {
  const stale = { status: 'STALE', asOf: '2026-07-12T10:00:00' }
  setSWRValue('sentiment', stale, 1_000)

  await assert.rejects(() => revalidateSWR({
    key: 'sentiment',
    ttl: 30_000,
    now: 40_000,
    loader: async () => { throw new Error('offline') }
  }), /offline/)

  assert.equal(getSWRValue('sentiment'), stale)
})

test('manual refresh bypasses freshness but still deduplicates in-flight requests', async () => {
  setSWRValue('news', ['old'], 10_000)
  let resolveLoader
  let calls = 0
  const loader = () => {
    calls += 1
    return new Promise(resolve => { resolveLoader = resolve })
  }

  const first = revalidateSWR({ key: 'news', ttl: 30_000, now: 20_000, loader, force: true })
  const second = revalidateSWR({ key: 'news', ttl: 30_000, now: 20_000, loader, force: true })

  assert.equal(calls, 1)
  assert.equal(first, second)
  resolveLoader(['new'])
  assert.deepEqual(await second, ['new'])
})

test('clearing a session prevents an older in-flight response from repopulating cache', async () => {
  let resolveOldRequest
  const oldRequest = revalidateSWR({
    key: 'watchlist:stocks',
    ttl: 30_000,
    loader: () => new Promise(resolve => { resolveOldRequest = resolve })
  })

  clearSWRCache()
  resolveOldRequest([{ stockCode: '600519', owner: 'old-user' }])

  assert.deepEqual(await oldRequest, [{ stockCode: '600519', owner: 'old-user' }])
  assert.equal(getSWRValue('watchlist:stocks'), undefined)
})

test('cache evicts least-recently-used entries beyond the cap', () => {
  for (let i = 0; i < 64; i++) {
    setSWRValue(`k${i}`, i, 1_000)
  }
  // 触摸最旧的条目，使其成为最近使用
  assert.equal(getSWRValue('k0'), 0)
  // 再插入一条应淘汰次旧的 k1，而不是刚被触摸的 k0
  setSWRValue('k64', 64, 1_000)

  assert.equal(getSWRValue('k0'), 0)
  assert.equal(getSWRValue('k1'), undefined)
  assert.equal(getSWRValue('k64'), 64)
})
