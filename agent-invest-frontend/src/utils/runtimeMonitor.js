const labels = { SUCCESS: '成功', EMPTY: '空结果', PARTIAL: '部分完成', STALE: '旧数据回退', FAILED: '失败', TIMEOUT: '超时', RATE_LIMITED: '上游限流', REJECTED: '准入拒绝', CANCELLED: '取消', SKIPPED: '跳过', INCOMPATIBLE: '口径不兼容', INVALID_DATA: '数据校验失败', UNKNOWN: '暂无近期观测' }
export function signalStatus(item, now, minutes = 15) {
  if (item.active > 0) return { text: `运行中 · ${item.active}`, type: 'primary' }
  const expired = !item.observedAt || now >= Date.parse(item.observedAt) + minutes * 60000
  const code = expired ? 'UNKNOWN' : item.status
  return { text: labels[code] || '未知', type: ['FAILED', 'TIMEOUT', 'INVALID_DATA'].includes(code) ? 'danger' : ['PARTIAL', 'STALE', 'INCOMPATIBLE', 'RATE_LIMITED'].includes(code) ? 'warning' : code === 'SUCCESS' ? 'success' : 'info' }
}
export function measurementText(item) {
  if (item?.value == null || !Number.isFinite(item.value)) return '未知'
  if (item.unit === 'bytes') return `${(item.value / 1048576).toFixed(1)} MB`
  if (item.unit === 'ratio') return `${(item.value * 100).toFixed(1)}%`
  return Math.round(item.value).toLocaleString('zh-CN')
}
export function qualityText(q, expectedDate) {
  if (!q) return '暂无数据样本'
  if (q.stale) return '已回退旧缓存'
  if (q.period !== 'day') return '仅展示实际数据时间，未判定完整覆盖'
  if (!q.dataDate || !expectedDate) return '交易日历或数据日期不足，无法判断'
  return q.dataDate < expectedDate ? '末柱早于最近已收盘交易日；需核对停牌等原因' : '末柱日期已覆盖最近已收盘交易日'
}
export function trendPoints(history, id) {
  const values = history.map(p => p.measurements.find(m => m.id === id)?.value)
  const finite = values.filter(v => v != null && Number.isFinite(v))
  if (finite.length < 2) return []
  const max = Math.max(...finite, 1)
  // Separate segments at unknown samples; do not draw through missing observations.
  const segments = []; let segment = []
  values.forEach((value, i) => {
    if (value == null || !Number.isFinite(value)) { if (segment.length) segments.push(segment.join(' ')); segment = []; return }
    segment.push(`${i * 600 / Math.max(1, values.length - 1)},${110 - value / max * 100}`)
  })
  if (segment.length) segments.push(segment.join(' '))
  return segments
}
