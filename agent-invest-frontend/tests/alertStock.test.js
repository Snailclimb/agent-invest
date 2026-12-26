import assert from 'node:assert/strict'
import test from 'node:test'

import { mergeSelectedStockQuote } from '../src/utils/alertStock.js'

test('keeps the selected stock identity when quote code and name use another format', () => {
  const merged = mergeSelectedStockQuote({
    stockCode: 'sh600519',
    stockName: '贵州茅台',
    fromWatchlist: false
  }, {
    code: '600519.SH',
    name: '茅台',
    price: 1468.88
  })

  assert.equal(merged.stockCode, 'sh600519')
  assert.equal(merged.stockName, '贵州茅台')
  assert.equal(merged.price, 1468.88)
})

test('uses quote name only when a code-only prefill needs enrichment', () => {
  const merged = mergeSelectedStockQuote({
    stockCode: 'sh600519',
    stockName: 'sh600519'
  }, {
    code: '600519.SH',
    name: '贵州茅台',
    price: 1468.88
  })

  assert.equal(merged.stockCode, 'sh600519')
  assert.equal(merged.stockName, '贵州茅台')
})
