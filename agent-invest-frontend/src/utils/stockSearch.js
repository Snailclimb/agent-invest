export const normalizeStockSearchResult = (item, fromWatchlist = false) => {
  if (!item) return null
  const stockCode = String(item.stockCode || item.code || '').trim()
  const stockName = String(item.stockName || item.name || '').trim()
  if (!stockCode || !stockName) return null

  return {
    stockCode,
    stockName,
    fromWatchlist,
    price: item.price,
    changePercent: item.changePercent,
    marketCap: item.marketCap
  }
}

export const mergeStockSearchResults = (localStocks = [], marketStocks = []) => {
  const merged = new Map()
  const normalizedLocal = localStocks
    .map(item => normalizeStockSearchResult(item, true))
    .filter(Boolean)
  const normalizedMarket = marketStocks
    .map(item => normalizeStockSearchResult(item, false))
    .filter(Boolean)

  for (const item of [...normalizedLocal, ...normalizedMarket]) {
    const key = item.stockCode.toLowerCase()
    if (!merged.has(key)) merged.set(key, item)
  }
  return Array.from(merged.values())
}
