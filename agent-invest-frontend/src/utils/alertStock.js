export const mergeSelectedStockQuote = (selectedStock, quote = {}) => {
  if (!selectedStock) return null
  const stockCode = String(selectedStock.stockCode || selectedStock.code || '').trim()
  const selectedName = String(selectedStock.stockName || selectedStock.name || '').trim()
  const quoteName = String(quote.stockName || quote.name || '').trim()
  const needsNameEnrichment = !selectedName || selectedName.toLowerCase() === stockCode.toLowerCase()

  return {
    ...selectedStock,
    ...quote,
    stockCode,
    stockName: needsNameEnrichment ? (quoteName || stockCode) : selectedName,
    price: quote.price ?? selectedStock.price,
    fromWatchlist: Boolean(selectedStock.fromWatchlist)
  }
}
