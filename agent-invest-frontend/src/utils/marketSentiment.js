const STATUS_META = {
  READY: { label: '实时可用', type: 'success', realtime: true },
  WARMING_UP: { label: '开盘预热', type: 'warning', realtime: false },
  CLOSED: { label: '收盘快照', type: 'info', realtime: false },
  PARTIAL: { label: '部分可用', type: 'warning', realtime: false },
  STALE: { label: '已过期', type: 'info', realtime: false },
  UNAVAILABLE: { label: '暂不可用', type: 'info', realtime: false }
}

const COMPONENT_META = [
  { key: 'breadth', label: '市场宽度' },
  { key: 'limit', label: '强势封板' },
  { key: 'averageChange', label: '平均涨跌' },
  { key: 'extreme', label: '极端行情' },
  { key: 'trend', label: '趋势' }
]

export const MARKET_SENTIMENT_CALCULATION_HINT = {
  title: '综合温度如何计算？',
  summary: '这是基于行情结构的量化观察，不是新闻情绪或个股推荐。',
  factors: [
    '市场宽度 50%：上涨与下跌家数的差异',
    '强势封板 25%：涨停与跌停数量的差异',
    '极端行情 25%：强势上涨与强势下跌家数的差异'
  ],
  note: '封板家数优先采用东方财富涨跌停池，按原名单统计，不额外过滤 ST。缺少有效名单时按涨跌分布估算。收盘后展示最近交易日快照。'
}

/* 数据源内部标识到展示名的映射；未识别的标识按可读格式回退，原始值保留在 title 提示中。 */
const SOURCE_LABELS = {
  'market-breadth': '市场广度',
  'eastmoney-distribution': '东方财富涨跌分布',
  'eastmoney': '东方财富'
}

export function formatSentimentSource(raw) {
  const value = String(raw || '').trim()
  if (!value) return ''
  if (SOURCE_LABELS[value]) return SOURCE_LABELS[value]
  const parts = value.split(':')
  if (parts.length > 1) {
    const labels = parts
      .map(part => SOURCE_LABELS[part] || part)
      .filter(Boolean)
    return labels.join(' · ')
  }
  return value
}

export function formatMarketSentiment(snapshot) {
  const source = snapshot || { status: 'UNAVAILABLE' }
  const status = STATUS_META[source.status] || STATUS_META.UNAVAILABLE
  const score = Number(source.score)
  const hasScore = source.score !== null && source.score !== undefined && Number.isFinite(score)

  return {
    statusLabel: status.label,
    statusType: status.type,
    realtime: status.realtime,
    unavailable: source.status === 'UNAVAILABLE' || !hasScore,
    scoreText: hasScore ? String(Math.round(score)) : '--',
    scoreTone: scoreTone(score),
    labelText: source.label || (hasScore ? '市场观察中' : '等待首个市场快照'),
    confidenceText: hasScore ? `${Math.round(clamp(source.confidence, 0, 1) * 100)}%` : '--',
    asOfText: formatTime(source.asOf),
    limits: formatLimitCounts(source.limits),
    sourceText: formatSentimentSource(source.source) || '--',
    sourceRaw: String(source.source || ''),
    message: resolveMessage(source, hasScore),
    components: COMPONENT_META
      .filter(({ key }) => hasComponentValue(source.components?.[key]))
      .map(({ key, label }) => ({
        key,
        label,
        value: Math.round(Number(source.components[key]) * 100)
      }))
  }
}

function formatLimitCounts(limits) {
  if (!limits || ![limits.up, limits.down].every(n => Number.isInteger(n) && n >= 0)) return null
  const precise = limits.source === 'eastmoney-limit-pools' && limits.estimated === false
  const estimated = limits.source === 'eastmoney-distribution' && limits.estimated === true
  if ((!precise && !estimated) || !limits.tradeDate || !limits.sampledAt) return null
  return {
    ...limits,
    label: precise ? '东财封板池' : '东财涨跌分布估算',
    time: formatTime(limits.sampledAt)
  }
}

export function matchesLimitPools(limits, pools) {
  return Boolean(limits && !limits.estimated && pools &&
    pools.tradeDate === limits.tradeDate && pools.sampledAt === limits.sampledAt &&
    ['up', 'down'].every(side => Array.isArray(pools[side]) && pools[side].length === limits[side]))
}

function resolveMessage(snapshot, hasScore) {
  if (snapshot.status === 'UNAVAILABLE' || !hasScore) {
    const reason = String(snapshot.message || '').toLowerCase()
    if (reason.includes('disabled')) {
      return '市场情绪功能暂未启用'
    }
    if (!reason || reason.includes('no market sentiment snapshot')) {
      return '首次市场快照生成中，请稍候'
    }
    if (reason.includes('expired') || reason.includes('stale')) {
      return '市场广度快照已过期，等待下一次刷新'
    }
    return '市场广度数据源刷新失败，请稍后重试'
  }
  if (snapshot.status === 'WARMING_UP' || snapshot.originalStatus === 'WARMING_UP') {
    return '开盘早段样本仍在收敛，暂不作为稳定结论'
  }
  if (snapshot.status === 'CLOSED') {
    return '市场已收盘，展示最近交易日收盘快照'
  }
  if (snapshot.status === 'PARTIAL') {
    return '部分数据源不可用，展示最后一次可用快照'
  }
  if (snapshot.status === 'STALE') {
    return '快照已过期，仅供回看，不应作为实时结论'
  }
  return '基于市场广度的结构化观察，不包含文本舆情判断'
}

function scoreTone(score) {
  if (!Number.isFinite(score)) return 'muted'
  if (score >= 80) return 'hot'
  if (score >= 60) return 'warm'
  if (score <= 20) return 'cold'
  if (score <= 40) return 'cool'
  return 'neutral'
}

function formatTime(value) {
  if (!value) return '--'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '--'
  return date.toLocaleString('zh-CN', {
    timeZone: 'Asia/Shanghai',
    hour12: false,
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit'
  })
}

function clamp(value, min, max) {
  const number = Number(value)
  if (!Number.isFinite(number)) return min
  return Math.min(max, Math.max(min, number))
}

function hasComponentValue(value) {
  return value !== null && value !== undefined && Number.isFinite(Number(value))
}
