const COLORS = { BULLISH: '#f56c6c', BEARISH: '#05b195', NEUTRAL: '#909399' }

export function reviewDay(time) {
  if (typeof time === 'string') return time.slice(0, 10)
  if (time && typeof time === 'object' && time.year && time.month && time.day) {
    return `${time.year}-${String(time.month).padStart(2, '0')}-${String(time.day).padStart(2, '0')}`
  }
  return null
}

export function buildReviewMarkers(events = []) {
  const groups = new Map()
  for (const event of events) {
    const day = reviewDay(event.time)
    if (!day) continue
    if (!groups.has(day)) groups.set(day, [])
    groups.get(day).push(event)
  }
  return [...groups.entries()].sort(([a], [b]) => a.localeCompare(b)).map(([time, entries]) => ({
    time,
    position: 'aboveBar',
    shape: 'circle',
    color: entries.length === 1 ? (COLORS[entries[0].stance] || COLORS.NEUTRAL) : COLORS.NEUTRAL,
    text: entries.length > 1 ? `${entries.length}条` : '·',
    id: entries[0].sessionId
  }))
}

export function selectReviewDayEvents(events, click) {
  // A holiday marker can be attached to an adjacent trading bar. Its ID is authoritative.
  const markerEvent = events.find(event => event.sessionId != null && event.sessionId === click.hoveredObjectId)
  const day = reviewDay(markerEvent?.time ?? click.time)
  return day ? events.filter(event => reviewDay(event.time) === day) : []
}
