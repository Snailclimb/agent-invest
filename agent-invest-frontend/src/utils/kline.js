const KLINE_QUERIES = Object.freeze({
  day: Object.freeze({ period: 'day', days: 180 }),
  month: Object.freeze({ period: 'month', days: 360 }),
  year: Object.freeze({ period: 'year', days: 50 })
})

export const INDEX_KLINE_PERIODS = Object.freeze([
  Object.freeze({ value: 'day', label: '日K' }),
  Object.freeze({ value: 'month', label: '月K' }),
  Object.freeze({ value: 'year', label: '年K' })
])

export function resolveKLineQuery(period) {
  const query = KLINE_QUERIES[period] || KLINE_QUERIES.day
  return { ...query }
}

export function mapKLineData(items) {
  return (items || [])
    .map(item => {
      const [date, open, high, low, close] = Array.isArray(item)
        ? item
        : [item?.date || item?.time, item?.open, item?.high, item?.low, item?.close]

      if (!date || open == null || high == null || low == null || close == null) {
        return null
      }

      const mapped = {
        time: typeof date === 'string' ? date.slice(0, 10) : date,
        open: Number(open),
        high: Number(high),
        low: Number(low),
        close: Number(close)
      }
      return [mapped.open, mapped.high, mapped.low, mapped.close].every(Number.isFinite)
        ? mapped
        : null
    })
    .filter(Boolean)
    .sort((a, b) => String(a.time).localeCompare(String(b.time)))
}

export function resolveKLineRequestState({ loading = false, error = null, data = [] } = {}) {
  if (loading) return 'loading'
  if (error) return 'error'
  return data.length ? 'ready' : 'empty'
}

export function isLatestKLineRequest(requestId, currentRequestId) {
  return requestId === currentRequestId
}

/** 范围描述仅依据本次响应，不把请求上限当作完整历史覆盖。 */
export function describeKLineCoverage(data, period) {
  if (!data?.length) return ''
  const label = { day: '日 K', month: '月 K', year: '年 K' }[period] || '日 K'
  const range = `${data[0].time} 至 ${data[data.length - 1].time}`
  const note = period === 'day' ? '' : '；首尾日期为各柱最后交易日，末柱可能尚未结束'
  return `本次显示 ${data.length} 根${label} · ${range}（可用范围，非全历史${note}）`
}

const KLINE_OUTCOMES = new Set(['fresh', 'stale', 'empty', 'timeout', 'error', 'interrupted', 'rate_limited', 'busy', 'unavailable', 'invalid_request', 'incompatible_basis'])

export function mapKLineResult(result) {
  if (!result || !Array.isArray(result.data) || !KLINE_OUTCOMES.has(result.outcome)) {
    throw new Error('K 线响应格式异常，请稍后重试')
  }
  const data = mapKLineData(result.data)
  const dates = new Set(data.map(row => row.time))
  const invalidBar = data.some(row => row.low <= 0 || row.low > Math.min(row.open, row.close) ||
    row.high < Math.max(row.open, row.close))
  if (invalidBar || dates.size !== data.length || data.length !== result.data.length ||
      (['fresh', 'stale'].includes(result.outcome) !== (data.length > 0)) ||
      result.stale !== (result.outcome === 'stale')) {
    throw new Error('K 线数据与状态不一致，请稍后重试')
  }
  return { ...result, data }
}

export function kLineOutcomeMessage(outcome, failureReason, retryAt) {
  const remaining = Math.max(0, Math.ceil((Date.parse(retryAt) - Date.now()) / 1000))
  const wait = Number.isFinite(remaining) && remaining > 0
    ? `，约 ${remaining >= 60 ? `${Math.ceil(remaining / 60)} 分钟` : `${remaining} 秒`}后可重试` : '，请稍后重试'
  if (failureReason === 'coordination_unavailable') return '数据服务暂时不可用，请稍后重试'
  if (outcome === 'rate_limited') {
    return (failureReason === 'upstream_cooldown' ? '数据源暂时限制访问' : '请求较频繁') + wait
  }
  return ({
    empty: '数据源未返回可展示的 K 线',
    busy: '数据源繁忙，请稍后重试',
    timeout: '数据源响应超时，请稍后重试',
    unavailable: '当前没有可用的数据源，请稍后重试',
    interrupted: '请求已中断，请重试',
    incompatible_basis: '暂未获取到价格口径兼容的数据，请稍后重试',
    invalid_request: 'K 线请求参数无效',
    error: '数据源请求或数据校验失败，请稍后重试'
  })[outcome] || 'K 线暂时无法更新，请稍后重试'
}

export function describeKLineResult(result) {
  const source = ({ Sina: '新浪', Tencent: '腾讯', EastMoney: '东方财富', BaiduKLine: '百度股市通' })[result.source] || '未知来源'
  const date = result.fetchedAt ? new Date(result.fetchedAt) : null
  const fetched = date && Number.isFinite(date.getTime()) ? date.toLocaleString('zh-CN', { hour12: false }) : '未知'
  const adjustment = ({ UNADJUSTED: '不复权', QFQ: '前复权', INDEX: '指数点位' })[result.adjustment] || '未核验'
  const volumeUnit = ({ SHARE: '股', LOT: '手（100 股）' })[result.volumeUnit] || '未核验'
  return {
    state: result.data.length ? 'ready' : result.outcome === 'empty' ? 'empty' : 'error',
    message: kLineOutcomeMessage(result.outcome, result.failureReason, result.retryAt),
    notice: result.stale ? `正在显示历史缓存；${kLineOutcomeMessage(result.fallbackReason, result.failureReason, result.retryAt)}` : '',
    sourceText: `来源：${source} · 采集于 ${fetched} · 价格口径：${adjustment} · 成交量单位：${volumeUnit}`
  }
}
