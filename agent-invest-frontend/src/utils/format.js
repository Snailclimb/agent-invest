export const formatPrice = (price) => {
  const value = Number(price)
  if (!Number.isFinite(value)) return '--'
  return value.toFixed(2)
}

export const formatChange = (change) => {
  if (change === '' || change == null) return '--'
  const value = Number(change)
  if (!Number.isFinite(value)) return '--'
  const sign = value >= 0 ? '+' : ''
  return `${sign}${value.toFixed(2)}%`
}

export const formatMarketCap = (marketCap) => {
  const num = Number(marketCap)
  if (!Number.isFinite(num) || num <= 0) return '--'
  if (num >= 1e12) return `${(num / 1e12).toFixed(2)}万亿`
  if (num >= 1e8) return `${(num / 1e8).toFixed(2)}亿`
  if (num >= 1e4) return `${(num / 1e4).toFixed(2)}万`
  return `${num.toFixed(2)}`
}

export const formatVolume = (volume) => {
  const num = Number(volume)
  if (!Number.isFinite(num) || num <= 0) return '--'
  if (num >= 100000000) return `${(num / 100000000).toFixed(2)}亿`
  if (num >= 10000) return `${(num / 10000).toFixed(2)}万`
  return `${num.toFixed(0)}`
}

export const formatAmount = (amount) => {
  const num = Number(amount)
  if (!Number.isFinite(num) || num <= 0) return '--'
  if (num >= 100000000) return `${(num / 100000000).toFixed(2)}亿`
  if (num >= 10000) return `${(num / 10000).toFixed(2)}万`
  return `${num.toFixed(2)}`
}

export const formatAmplitude = (stock) => {
  const high = Number(stock?.high)
  const low = Number(stock?.low)
  const preClose = Number(stock?.preClose)
  if (!Number.isFinite(high) || !Number.isFinite(low) || !Number.isFinite(preClose) || preClose <= 0) return '--'
  const amplitude = ((high - low) / preClose) * 100
  return `${amplitude.toFixed(2)}%`
}

export const formatQuoteUpdateTime = (rawTime) => {
  if (!rawTime) return '--'
  const date = new Date(rawTime)
  if (Number.isNaN(date.getTime())) return String(rawTime).replace('T', ' ').slice(0, 19)
  return date.toLocaleString('zh-CN', { hour12: false })
}
