const normalizeStockCode = (value) => String(value || '')
  .trim()
  .replace(/^(sh|sz|bj)/i, '')

export const MARKET_INDICES = [
  { code: 'sh000001', name: '上证指数' },
  { code: 'sz399001', name: '深证成指' },
  { code: 'sz399006', name: '创业板指' },
  { code: 'sh000688', name: '科创50' },
  { code: 'sh000300', name: '沪深300' },
  { code: 'sh000985', name: '中证全指' }
]

export const OVERVIEW_SECTION_ROWS = Object.freeze([
  Object.freeze(['watchlist', 'news']),
  Object.freeze(['alerts', 'analyses'])
])

const OVERVIEW_SECTIONS = new Set(OVERVIEW_SECTION_ROWS.flat())

export function overviewSectionClass(section) {
  return OVERVIEW_SECTIONS.has(section) ? `overview-section--${section}` : ''
}

const normalizeQuoteCode = (value) => String(value || '').trim().toLowerCase()

export function groupWatchlistStocks(groups = [], stocks = []) {
  const grouped = Object.fromEntries(
    groups.filter(Boolean).map(group => [String(group.id), []])
  )
  for (const stock of stocks || []) {
    if (!stock) continue
    const groupId = String(stock.groupId ?? '')
    if (Object.hasOwn(grouped, groupId)) grouped[groupId].push(stock)
  }
  return grouped
}

export function mergeWatchlistQuotes(stocks = [], quotes = []) {
  const quotesByCode = new Map(
    quotes
      .filter(Boolean)
      .map(quote => [normalizeStockCode(quote.stockCode || quote.code), quote])
      .filter(([stockCode]) => stockCode)
  )

  return stocks
    .filter(Boolean)
    .map(stock => {
      const stockCode = normalizeStockCode(stock.stockCode || stock.code)
      const quote = quotesByCode.get(stockCode) || {}
      return {
        ...stock,
        ...quote,
        ...(stock.code ? { code: stock.code } : {}),
        ...(stock.name ? { name: stock.name } : {}),
        stockCode,
        stockName: stock.stockName || stock.name || quote.stockName || quote.name || stockCode
      }
    })
}

export function buildWatchlistSummary(stocks = [], moverLimit = 5) {
  const list = stocks.filter(Boolean)
  const changes = list
    .map(stock => ({ stock, changePercent: Number(stock.changePercent) }))
    .filter(({ changePercent }) => Number.isFinite(changePercent))

  return {
    total: list.length,
    up: changes.filter(({ changePercent }) => changePercent > 0).length,
    down: changes.filter(({ changePercent }) => changePercent < 0).length,
    flat: changes.filter(({ changePercent }) => changePercent === 0).length,
    movers: changes
      .sort((left, right) => Math.abs(right.changePercent) - Math.abs(left.changePercent))
      .slice(0, Math.max(0, moverLimit))
      .map(({ stock }) => ({
        stockCode: normalizeStockCode(stock.stockCode || stock.code),
        stockName: stock.stockName || stock.name || normalizeStockCode(stock.stockCode || stock.code),
        price: stock.price,
        changePercent: Number(stock.changePercent)
      }))
  }
}

export function normalizeMarketIndices(quotes = []) {
  const quotesByCode = new Map(
    quotes
      .filter(Boolean)
      .map(quote => [normalizeQuoteCode(quote.stockCode || quote.code), quote])
      .filter(([code]) => code)
  )

  return MARKET_INDICES.map(index => {
    const quote = quotesByCode.get(index.code)
    const price = Number(quote?.price)
    const changePercent = Number(quote?.changePercent)
    const available = Number.isFinite(price) && price > 0 && Number.isFinite(changePercent)
    return {
      ...index,
      price: available ? price : null,
      changePercent: available ? changePercent : null,
      available
    }
  })
}

export function flattenNewsBoards(boards = [], limit = 5) {
  const items = []
  for (const board of boards || []) {
    for (const item of board?.items || []) {
      const title = String(item?.title || '').trim()
      if (!title) continue
      items.push({
        title,
        subtitle: item.subtitle || '',
        time: item.time || '',
        boardName: board.boardName || '市场动态'
      })
      if (items.length >= Math.max(0, limit)) return items
    }
  }
  return items
}

export function normalizeOverviewNews(snapshot, limit = 4) {
  const source = snapshot || {}
  const items = (source.items || [])
    .filter(Boolean)
    .map(item => ({
      title: String(item.title || '').trim(),
      subtitle: item.subtitle || item.summary || '',
      time: item.time || item.publishedAt || '',
      boardName: item.boardName || item.source || '市场动态'
    }))
    .filter(item => item.title)
    .slice(0, Math.max(0, limit))

  return {
    status: source.status || (items.length ? 'READY' : 'UNAVAILABLE'),
    asOf: source.asOf || null,
    items
  }
}

export function normalizeOverviewSentiment(snapshot) {
  if (!snapshot) return null
  const statusMap = {
    READY: 'READY',
    WARMING_UP: 'READY',
    CLOSED: 'CLOSED',
    PARTIAL: 'STALE',
    STALE: 'STALE',
    UNAVAILABLE: 'UNAVAILABLE'
  }
  return {
    ...snapshot,
    status: statusMap[snapshot.status] || 'UNAVAILABLE',
    ...(snapshot.status === 'WARMING_UP' ? { originalStatus: 'WARMING_UP' } : {})
  }
}
