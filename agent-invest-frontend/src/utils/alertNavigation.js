export function buildAlertQuery(stock) {
  const query = { stockCode: stock.stockCode, stockName: stock.stockName }
  const price = Number(stock.price)
  if (Number.isFinite(price) && price > 0) query.price = price.toFixed(2)
  return query
}
