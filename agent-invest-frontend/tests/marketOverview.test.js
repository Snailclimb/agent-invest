import assert from 'node:assert/strict'
import test from 'node:test'

import {
  buildWatchlistSummary,
  flattenNewsBoards,
  groupWatchlistStocks,
  mergeWatchlistQuotes,
  normalizeMarketIndices,
  normalizeOverviewNews,
  normalizeOverviewSentiment,
  OVERVIEW_SECTION_ROWS,
  overviewSectionClass
} from '../src/utils/marketOverview.js'

test('批量自选结果按已有分组归档且忽略未知分组', () => {
  assert.deepEqual(groupWatchlistStocks(
    [{ id: 1 }, { id: 2 }],
    [
      { id: 11, groupId: 2, stockCode: '000001' },
      { id: 12, groupId: 1, stockCode: '600519' },
      { id: 13, groupId: 999, stockCode: '300750' }
    ]
  ), {
    1: [{ id: 12, groupId: 1, stockCode: '600519' }],
    2: [{ id: 11, groupId: 2, stockCode: '000001' }]
  })
})

test('自选股摘要合并实时行情，并优先展示绝对涨跌幅最大的股票', () => {
  const stocks = [
    { stockCode: '600519', stockName: '贵州茅台' },
    { stockCode: '000858', stockName: '五粮液' },
    { stockCode: '300750', stockName: '宁德时代' }
  ]
  const quotes = [
    { stockCode: 'sh600519', price: 1200, changePercent: 1.2 },
    { stockCode: 'sz000858', price: 118, changePercent: -3.6 },
    { stockCode: 'sz300750', price: 180, changePercent: 0 }
  ]

  const summary = buildWatchlistSummary(mergeWatchlistQuotes(stocks, quotes), 2)

  assert.deepEqual(summary, {
    total: 3,
    up: 1,
    down: 1,
    flat: 1,
    movers: [
      { stockCode: '000858', stockName: '五粮液', price: 118, changePercent: -3.6 },
      { stockCode: '600519', stockName: '贵州茅台', price: 1200, changePercent: 1.2 }
    ]
  })
})

test('自选股摘要忽略无效涨跌幅，但仍保留股票总数', () => {
  const summary = buildWatchlistSummary([
    { stockCode: '600000', stockName: '浦发银行', changePercent: 'bad' },
    { stockCode: '600001', stockName: '示例', changePercent: 0.01 }
  ])

  assert.equal(summary.total, 2)
  assert.equal(summary.up, 1)
  assert.equal(summary.down, 0)
  assert.equal(summary.flat, 0)
  assert.equal(summary.movers.length, 1)
})

test('行情合并兼容代码别名，并在名称缺失时回退至行情名称或代码', () => {
  const merged = mergeWatchlistQuotes([
    null,
    { code: 'bj430047', name: '测试北交' },
    { stockCode: '600010' }
  ], [
    null,
    { code: '430047', price: 12.5, changePercent: 2.1 },
    { stockCode: 'sh600010', name: '包钢股份', price: 1.8, changePercent: -0.5 }
  ])

  assert.deepEqual(merged, [
    { code: 'bj430047', name: '测试北交', price: 12.5, changePercent: 2.1, stockCode: '430047', stockName: '测试北交' },
    { stockCode: '600010', name: '包钢股份', price: 1.8, changePercent: -0.5, stockName: '包钢股份' }
  ])
})

test('自选股摘要支持负数展示上限和名称回退', () => {
  const summary = buildWatchlistSummary([
    null,
    { code: 'sz000001', name: '平安银行', price: 10, changePercent: 3 }
  ], -1)

  assert.equal(summary.total, 1)
  assert.equal(summary.movers.length, 0)
})

test('市场热点按看板展平、去除空标题并限制展示数', () => {
  const news = flattenNewsBoards([
    {
      boardName: '财经热榜',
      items: [
        { title: '政策发布', subtitle: '宏观', time: '10:30' },
        { title: '', subtitle: '忽略' }
      ]
    },
    {
      boardName: '股市热榜',
      items: [
        { title: '板块异动', subtitle: '市场', time: '10:28' },
        { title: '公司公告', subtitle: '个股', time: '10:20' }
      ]
    }
  ], 2)

  assert.deepEqual(news, [
    { title: '政策发布', subtitle: '宏观', time: '10:30', boardName: '财经热榜' },
    { title: '板块异动', subtitle: '市场', time: '10:28', boardName: '股市热榜' }
  ])
})

test('市场热点对空看板使用默认来源，并在未达到展示上限时返回全部有效项', () => {
  const news = flattenNewsBoards([
    null,
    { items: [null, { title: '  独家快讯  ' }] }
  ], 5)

  assert.deepEqual(news, [
    { title: '独家快讯', subtitle: '', time: '', boardName: '市场动态' }
  ])
})

test('总览新闻快照保留来源和快照状态', () => {
  assert.deepEqual(normalizeOverviewNews({
    status: 'STALE',
    asOf: '2026-07-12T10:00:00',
    items: [{ title: '  政策发布  ', source: '财联社', summary: '宏观' }]
  }, 4), {
    status: 'STALE',
    asOf: '2026-07-12T10:00:00',
    items: [{ title: '政策发布', subtitle: '宏观', time: '', boardName: '财联社' }]
  })
})

test('总览情绪状态按约定收敛，并保留预热原始状态', () => {
  assert.deepEqual(normalizeOverviewSentiment({ status: 'WARMING_UP', score: 42 }), {
    status: 'READY',
    originalStatus: 'WARMING_UP',
    score: 42
  })
  assert.equal(normalizeOverviewSentiment({ status: 'PARTIAL' }).status, 'STALE')
  assert.equal(normalizeOverviewSentiment({ status: 'CLOSED' }).status, 'CLOSED')
  assert.equal(normalizeOverviewSentiment({ status: 'UNAVAILABLE' }).status, 'UNAVAILABLE')
})

test('市场总览将今日关注和市场热点放在首行，预警和最近分析放在次行', () => {
  assert.deepEqual(OVERVIEW_SECTION_ROWS, [
    ['watchlist', 'news'],
    ['alerts', 'analyses']
  ])
  assert.equal(overviewSectionClass('watchlist'), 'overview-section--watchlist')
  assert.equal(overviewSectionClass('analyses'), 'overview-section--analyses')
})

test('首页指数按固定顺序合并批量行情，并保留缺失项占位', () => {
  const indices = normalizeMarketIndices([
    { code: 'sz399006', price: 3842, changePercent: -4.37 },
    { stockCode: 'sh000001', price: 3996, changePercent: -1 },
    { stockCode: 'sh000300', price: 4780, changePercent: -1.96 },
    { stockCode: 'sh000985', price: 0, changePercent: 0 }
  ])

  assert.deepEqual(indices, [
    { code: 'sh000001', name: '上证指数', price: 3996, changePercent: -1, available: true },
    { code: 'sz399001', name: '深证成指', price: null, changePercent: null, available: false },
    { code: 'sz399006', name: '创业板指', price: 3842, changePercent: -4.37, available: true },
    { code: 'sh000688', name: '科创50', price: null, changePercent: null, available: false },
    { code: 'sh000300', name: '沪深300', price: 4780, changePercent: -1.96, available: true },
    { code: 'sh000985', name: '中证全指', price: null, changePercent: null, available: false }
  ])
})
