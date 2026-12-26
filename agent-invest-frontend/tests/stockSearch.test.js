import assert from 'node:assert/strict'
import test from 'node:test'

import {
  mergeStockSearchResults,
  normalizeStockSearchResult
} from '../src/utils/stockSearch.js'

test('normalizes stock search aliases and quote fields', () => {
  assert.deepEqual(normalizeStockSearchResult({
    code: 'sh600519',
    name: '贵州茅台',
    price: 1468.88,
    changePercent: 1.25,
    marketCap: 1845000000000
  }), {
    stockCode: 'sh600519',
    stockName: '贵州茅台',
    fromWatchlist: false,
    price: 1468.88,
    changePercent: 1.25,
    marketCap: 1845000000000
  })
})

test('drops incomplete market search results', () => {
  assert.equal(normalizeStockSearchResult({ code: '', name: '无效股票' }), null)
  assert.equal(normalizeStockSearchResult({ code: 'sh600519', name: '' }), null)
})

test('deduplicates by code and keeps the reactive watchlist quote', () => {
  const results = mergeStockSearchResults(
    [{
      stockCode: 'SH600519',
      stockName: '贵州茅台',
      price: 1470.12,
      changePercent: 0.86,
      marketCap: 1850000000000
    }],
    [{
      code: 'sh600519',
      name: '贵州茅台',
      price: 1468.88,
      changePercent: 0.75,
      marketCap: 1845000000000
    }]
  )

  assert.equal(results.length, 1)
  assert.equal(results[0].fromWatchlist, true)
  assert.equal(results[0].price, 1470.12)
})

test('returns all normalized results without applying a shared limit', () => {
  const marketResults = Array.from({ length: 12 }, (_, index) => ({
    code: `sz0000${String(index).padStart(2, '0')}`,
    name: `测试股票${index}`
  }))

  assert.equal(mergeStockSearchResults([], marketResults).length, 12)
})
