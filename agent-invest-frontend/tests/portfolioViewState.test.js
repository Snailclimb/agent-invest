import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

import {
  portfolioRiskDetails, portfolioRiskUnavailableText, riskDataReasonText, formatRiskTime,
  resolvePortfolioContentState,
  summarizeQuoteCoverage,
  summarizeRiskDataQuality,
  summarizeTodayProfitCoverage
} from '../src/utils/portfolioViewState.js'

const portfolioViewSource = readFileSync(
  new URL('../src/views/Portfolio.vue', import.meta.url),
  'utf8'
)

test('only a successful empty response is rendered as an empty portfolio', () => {
  assert.equal(resolvePortfolioContentState('loading', 0), 'loading')
  assert.equal(resolvePortfolioContentState('success', 0), 'empty')
  assert.equal(resolvePortfolioContentState('error', 0), 'error')
})

test('failed refresh with existing rows is explicitly marked as stale data', () => {
  assert.equal(resolvePortfolioContentState('error', 2), 'stale')
  assert.equal(resolvePortfolioContentState('success', 2), 'content')
})

test('quote coverage reports partial data instead of presenting it as complete', () => {
  assert.deepEqual(summarizeQuoteCoverage([
    { quoteAvailable: true },
    { quoteAvailable: false }
  ]), {
    total: 2,
    available: 1,
    unavailable: 1,
    incomplete: true
  })
})

test('today profit coverage detects a missing previous close', () => {
  assert.deepEqual(summarizeTodayProfitCoverage([
    { quoteAvailable: true, todayProfit: 100 },
    { quoteAvailable: true, todayProfit: null }
  ]), {
    total: 2,
    available: 1,
    unavailable: 1,
    incomplete: true
  })
})

test('full risk coverage with stale fallbacks is described as a freshness issue', () => {
  assert.deepEqual(summarizeRiskDataQuality({
    riskEligibleHoldingCount: 3,
    riskCoveredHoldingCount: 3,
    riskStaleStockCodes: ['sh600519', 'sz000001'],
    riskDataComplete: false
  }, false), {
    incomplete: true,
    title: '历史风险数据暂未更新',
    description: '历史风险已覆盖 3/3 笔持仓，其中 2 笔使用上次数据。'
  })
})

test('missing risk series is described as a coverage issue', () => {
  assert.deepEqual(summarizeRiskDataQuality({
    riskEligibleHoldingCount: 3,
    riskCoveredHoldingCount: 1,
    riskExcludedStockCodes: ['sh600519', 'sz000001'],
    riskDataComplete: false
  }, false), {
    incomplete: true,
    title: '部分持仓未纳入历史风险计算',
    description: '历史风险已覆盖 1/3 笔持仓，2 笔暂未取得可用历史数据。'
  })
})

test('complete risk data does not produce a quality warning', () => {
  assert.deepEqual(summarizeRiskDataQuality({
    riskEligibleHoldingCount: 3,
    riskCoveredHoldingCount: 3,
    riskDataComplete: true
  }, false), {
    incomplete: false,
    title: '',
    description: ''
  })
})

test('missing quote coverage is described as a concentration issue', () => {
  assert.deepEqual(summarizeRiskDataQuality({
    riskEligibleHoldingCount: 3,
    riskCoveredHoldingCount: 3,
    riskDataComplete: false
  }, true), {
    incomplete: true,
    title: '风险集中度数据不完整',
    description: '历史风险已覆盖 3/3 笔持仓。实时行情覆盖不完整，集中度仅反映可用持仓。'
  })
})

test('portfolio page wires loading, empty, error, and stale states into the rendered view', () => {
  assert.match(portfolioViewSource, /resolvePortfolioContentState/)
  assert.match(portfolioViewSource, /const loadState = ref\('idle'\)/)
  assert.match(portfolioViewSource, /contentState === 'stale'/)
  assert.match(portfolioViewSource, /contentState === 'error'/)
  assert.match(portfolioViewSource, /contentState === 'empty'/)
})

test('portfolio overview wraps into three columns at the standard desktop viewport', () => {
  assert.match(portfolioViewSource, /@media \(max-width: 1440px\)/)
  assert.match(portfolioViewSource, /grid-template-columns: repeat\(3, minmax\(0, 1fr\)\)/)
})

test('portfolio risk section discloses coverage, stale K-line data, and as-of date', () => {
  assert.match(portfolioViewSource, /riskCoveredHoldingCount/)
  assert.match(portfolioViewSource, /riskEligibleHoldingCount/)
  assert.match(portfolioViewSource, /riskCoverageRatio/)
  assert.match(portfolioViewSource, /riskStaleStockCodes/)
  assert.match(portfolioViewSource, /riskAsOf/)
  assert.match(portfolioViewSource, /v-if="overview\.riskEligibleHoldingCount != null"/)
})


test('all stale holdings retain full coverage and say history reference', () => {
  assert.equal(summarizeRiskDataQuality({riskEligibleHoldingCount:3,riskCoveredHoldingCount:3,
    riskStaleStockCodes:['a','b','c'],riskDataComplete:false}).description,
    '3/3 笔持仓使用上次成功获取的数据，历史风险指标仅供参考。')
})
test('legacy per-stock details do not borrow portfolio dates or invent fresh states', () => {
  const details=portfolioRiskDetails({items:[{stockCode:'a'},{stockCode:'b'},{stockCode:'c'}],
    riskStaleStockCodes:['a'],riskExcludedStockCodes:['b'],riskAsOf:'2026-10-29',riskDataComplete:false})
  assert.deepEqual(details.map(row=>row.status), ['STALE','UNAVAILABLE','UNKNOWN'])
  assert.ok(details.every(row=>row.asOf===null&&row.fetchedAt===null))
  assert.equal(riskDataReasonText('server-secret'), '暂未提供具体原因')
  assert.equal(formatRiskTime('invalid'), '暂未提供')
})
test('new details preserve actual metadata and unknown level is explained', () => {
  const rows=[{stockCode:'a',status:'STALE',fetchedAt:'2026-10-29T07:00:00Z'}]
  assert.equal(portfolioRiskDetails({riskDataDetails:rows}), rows)
  assert.equal(portfolioRiskUnavailableText({riskCoveredHoldingCount:0,riskEligibleHoldingCount:3}), '历史风险数据暂不可用')
  assert.equal(portfolioRiskUnavailableText({riskDataComplete:false}), '暂无法完整评估')
  assert.equal(portfolioRiskUnavailableText({riskDataComplete:true,annualizedVolatility:null}), '历史样本不足')
})
