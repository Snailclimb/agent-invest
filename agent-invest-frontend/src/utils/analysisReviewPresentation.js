export const stanceClass = (stance) => {
  if (stance === 'BULLISH') return 'text-danger'
  if (stance === 'BEARISH') return 'text-success'
  return 'text-muted'
}

export const formatRate = (value, hasSamples = true) => {
  if (!hasSamples || value == null) return '-'
  return `${(Number(value) * 100).toFixed(1)}%`
}

export const formatScore = (value, hasSamples = true) => {
  if (!hasSamples || value == null) return '-'
  return String(Number(value))
}
