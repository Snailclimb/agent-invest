const CACHEABLE_STATUSES = new Set(['SUCCESS', 'EMPTY', 'DEGRADED'])

export function normalizeResearchStockCode(code) {
  return String(code || '').trim().toLowerCase().replace(/^(sh|sz)/, '')
}

export function resolveResearchSectionState(section = {}) {
  const status = section.status || 'idle'
  if (status === 'SUCCESS') return 'success'
  if (status === 'EMPTY') return 'empty'
  if (status === 'DEGRADED') return 'degraded'
  if (status === 'FAILED') return 'error'
  return status
}

export function shouldUseResearchCache(entry, now = Date.now(), ttlMs = 30_000) {
  if (!entry || !CACHEABLE_STATUSES.has(entry.status)) return false
  const loadedAt = Number(entry.loadedAt)
  return Number.isFinite(loadedAt) && now - loadedAt <= ttlMs
}

export function mapFundFlowSeries(points) {
  if (!Array.isArray(points)) return []
  const uniquePoints = new Map()
  points
    .map(point => ({
      time: String(point?.time || ''),
      mainNet: toFiniteNumber(point?.mainNet),
      largeNet: toFiniteNumber(point?.largeNet)
    }))
    .filter(point => point.time && point.mainNet !== null)
    .forEach(point => uniquePoints.set(point.time, point))
  return [...uniquePoints.values()].sort((a, b) => a.time.localeCompare(b.time))
}

export function toResearchChartTime(raw, fallbackIndex = 0) {
  const value = String(raw || '').trim()
  if (/^\d{2}:\d{2}/.test(value)) {
    const [hours, minutes] = value.split(':').map(Number)
    return Math.floor(Date.UTC(2020, 0, 1, hours, minutes) / 1000)
  }
  if (/^\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}/.test(value)) {
    const timestamp = new Date(`${value.replace(' ', 'T').slice(0, 16)}:00+08:00`).getTime()
    if (Number.isFinite(timestamp)) return Math.floor(timestamp / 1000)
  }
  const date = value.slice(0, 10)
  if (/^\d{4}-\d{2}-\d{2}$/.test(date)) {
    const [year, month, day] = date.split('-').map(Number)
    return Math.floor(Date.UTC(year, month - 1, day) / 1000)
  }
  return Math.floor(Date.UTC(2020, 0, fallbackIndex + 1) / 1000)
}

export function getDailyFundFlowPoints(data) {
  return Array.isArray(data?.daily) ? data.daily : []
}

export function isSafeResearchUrl(rawUrl) {
  if (!rawUrl) return false
  try {
    const url = new URL(rawUrl)
    return url.protocol === 'http:' || url.protocol === 'https:'
  } catch {
    return false
  }
}

function toFiniteNumber(value) {
  if (value === '' || value == null) return null
  const number = Number(value)
  return Number.isFinite(number) ? number : null
}
