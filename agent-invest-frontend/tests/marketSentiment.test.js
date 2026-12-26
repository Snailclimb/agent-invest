import assert from 'node:assert/strict'
import test from 'node:test'

import {
  MARKET_SENTIMENT_CALCULATION_HINT,
  formatMarketSentiment,
  matchesLimitPools
} from '../src/utils/marketSentiment.js'

test('explains that the score comes from market breadth rather than news sentiment', () => {
  assert.equal(MARKET_SENTIMENT_CALCULATION_HINT.title, '综合温度如何计算？')
  assert.match(MARKET_SENTIMENT_CALCULATION_HINT.summary, /不是新闻情绪/)
  assert.deepEqual(MARKET_SENTIMENT_CALCULATION_HINT.factors, [
    '市场宽度 50%：上涨与下跌家数的差异',
    '强势封板 25%：涨停与跌停数量的差异',
    '极端行情 25%：强势上涨与强势下跌家数的差异'
  ])
})

test('formats a ready market sentiment snapshot for display', () => {
  const view = formatMarketSentiment({
    status: 'READY',
    score: 70,
    label: '偏暖',
    confidence: 0.86,
    asOf: '2026-07-12T02:40:00Z',
    source: 'market-breadth:eastmoney-distribution',
    components: {
      breadth: 0.2,
      limit: 0.64,
      averageChange: null,
      extreme: 0.57,
      trend: null
    }
  })

  assert.equal(view.statusLabel, '实时可用')
  assert.equal(view.statusType, 'success')
  assert.equal(view.scoreText, '70')
  assert.equal(view.confidenceText, '86%')
  assert.equal(view.components.length, 3)
  assert.equal(view.components[0].value, 20)
  assert.equal(view.components.some(({ key }) => key === 'averageChange'), false)
})

test('formats an unavailable snapshot without inventing a neutral score', () => {
  const view = formatMarketSentiment({
    status: 'UNAVAILABLE',
    score: null,
    label: null,
    confidence: 0,
    message: 'no market sentiment snapshot is available'
  })

  assert.equal(view.statusLabel, '暂不可用')
  assert.equal(view.scoreText, '--')
  assert.equal(view.labelText, '等待首个市场快照')
  assert.equal(view.message, '首次市场快照生成中，请稍候')
})

test('explains when the last market snapshot has expired', () => {
  const view = formatMarketSentiment({
    status: 'UNAVAILABLE',
    score: null,
    message: 'last known market sentiment snapshot expired'
  })

  assert.equal(view.message, '市场广度快照已过期，等待下一次刷新')
})

test('explains when the market breadth refresh failed', () => {
  const view = formatMarketSentiment({
    status: 'UNAVAILABLE',
    score: null,
    message: 'upstream unavailable'
  })

  assert.equal(view.message, '市场广度数据源刷新失败，请稍后重试')
})

test('marks stale data as last known rather than real time', () => {
  const view = formatMarketSentiment({
    status: 'STALE',
    score: 58,
    label: '中性',
    confidence: 0.8
  })

  assert.equal(view.statusLabel, '已过期')
  assert.equal(view.realtime, false)
  assert.equal(view.scoreText, '58')
})

test('shows an available closing snapshot after market close', () => {
  const view = formatMarketSentiment({
    status: 'CLOSED',
    score: 31,
    label: '偏冷',
    confidence: 0.92,
    asOf: '2026-07-13T07:05:00Z',
    source: 'market-breadth:eastmoney-distribution',
    components: { breadth: -0.4, limit: -0.2, extreme: -0.3 }
  })

  assert.equal(view.statusLabel, '收盘快照')
  assert.equal(view.realtime, false)
  assert.equal(view.unavailable, false)
  assert.equal(view.scoreText, '31')
  assert.equal(view.message, '市场已收盘，展示最近交易日收盘快照')
})

test('maps internal source ids to readable display names and keeps the raw value', () => {
  const view = formatMarketSentiment({
    status: 'READY',
    score: 70,
    confidence: 0.8,
    source: 'market-breadth:eastmoney-distribution'
  })
  assert.equal(view.sourceText, '市场广度 · 东方财富涨跌分布')
  assert.equal(view.sourceRaw, 'market-breadth:eastmoney-distribution')
})

test('shows the pool sample time in Shanghai and only opens matching details', () => {
  const sample = { tradeDate: '2026-12-25', sampledAt: '2026-12-25T07:04:02Z' }
  const limits = { ...sample, source: 'eastmoney-limit-pools', estimated: false, up: 0, down: 1 }
  const details = { ...sample, up: [], down: [{ code: 'sh600519' }] }
  const view = formatMarketSentiment({ status: 'CLOSED', score: 42, limits })
  assert.match(view.limits.time, /15:04/)
  assert.equal(matchesLimitPools(view.limits, details), true)
  assert.equal(matchesLimitPools(view.limits, { ...details, down: [] }), false)
  assert.equal(matchesLimitPools(view.limits, { ...details, sampledAt: '2026-12-25T07:04:04Z' }), false)
  assert.equal(matchesLimitPools(view.limits, { ...details, tradeDate: '2026-12-24' }), false)
  const estimate = { ...limits, estimated: true, source: 'eastmoney-distribution' }
  assert.match(formatMarketSentiment({ limits: estimate }).limits.label, /估算/)
  assert.equal(matchesLimitPools(estimate, details), false)
  assert.equal(formatMarketSentiment({}).limits, null)
  assert.equal(formatMarketSentiment({ limits: { ...limits, down: null } }).limits, null)
})
