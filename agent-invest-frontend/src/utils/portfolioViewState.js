const normalizeCount = (value) => {
  const count = Number(value)
  return Number.isFinite(count) && count > 0 ? Math.floor(count) : 0
}

const summarizeCoverage = (items, predicate) => {
  const rows = Array.isArray(items) ? items : []
  const available = rows.filter(predicate).length
  const total = rows.length

  return {
    total,
    available,
    unavailable: total - available,
    incomplete: total > 0 && available < total
  }
}

export const resolvePortfolioContentState = (loadState, itemCount) => {
  const count = normalizeCount(itemCount)
  if (count > 0) return loadState === 'error' ? 'stale' : 'content'
  if (loadState === 'error') return 'error'
  if (loadState === 'success') return 'empty'
  return 'loading'
}

export const summarizeQuoteCoverage = (items) =>
  summarizeCoverage(items, item => item?.quoteAvailable === true)

export const summarizeTodayProfitCoverage = (items) =>
  summarizeCoverage(items, item => item?.quoteAvailable === true && item?.todayProfit != null)

export const summarizeRiskDataQuality = (overview, quoteCoverageIncomplete = false) => {
  const data = overview && typeof overview === 'object' ? overview : {}
  const eligible = normalizeCount(data.riskEligibleHoldingCount)
  const covered = normalizeCount(data.riskCoveredHoldingCount)
  const excluded = Array.isArray(data.riskExcludedStockCodes) ? data.riskExcludedStockCodes.length : 0
  const stale = Array.isArray(data.riskStaleStockCodes) ? data.riskStaleStockCodes.length : 0
  const coverageIncomplete = eligible > 0 && covered < eligible
  const freshnessIncomplete = stale > 0
  const concentrationIncomplete = quoteCoverageIncomplete === true
  const incomplete = eligible > 0 && data.riskDataComplete !== true

  if (!incomplete) {
    return { incomplete: false, title: '', description: '' }
  }

  const title = coverageIncomplete
    ? '部分持仓未纳入历史风险计算'
    : freshnessIncomplete
      ? '历史风险数据暂未更新'
      : concentrationIncomplete
        ? '风险集中度数据不完整'
        : '风险数据可信度不足'

  let description = coverageIncomplete
    ? `历史风险已覆盖 ${covered}/${eligible} 笔持仓，${excluded || eligible - covered} 笔暂未取得可用历史数据。`
    : freshnessIncomplete && stale === eligible
      ? `${covered}/${eligible} 笔持仓使用上次成功获取的数据，历史风险指标仅供参考。`
      : `历史风险已覆盖 ${covered}/${eligible} 笔持仓${freshnessIncomplete ? `，其中 ${stale} 笔使用上次数据` : ''}。`
  if (concentrationIncomplete) description += '实时行情覆盖不完整，集中度仅反映可用持仓。'
  if (!freshnessIncomplete && !concentrationIncomplete && !coverageIncomplete) description += '暂无法完整评估组合风险。'

  return { incomplete, title, description }
}


export const riskDataReasonText = reason => ({
  LOCAL_RATE_LIMIT: '请求额度暂时用尽', UPSTREAM_COOLDOWN: '数据源限制访问，正在冷却',
  BUSY: '数据服务繁忙', TIMEOUT: '获取数据超时',
  COORDINATION_UNAVAILABLE: '请求协调服务暂不可用', NO_DATA: '未返回可用历史数据',
  INCOMPATIBLE_BASIS: '暂未取得兼容的价格口径', FETCH_FAILED: '数据请求或校验失败',
  INTERRUPTED: '本次请求已中断', UNKNOWN: '暂未提供具体原因'
})[reason] || '暂未提供具体原因'

export const riskDataStatusText = status => ({
  FRESH: '已更新', STALE: '使用上次数据', UNAVAILABLE: '暂不可用'
})[status] || '状态待确认'

export const riskDataSourceText = source => ({
  Sina: '新浪', Tencent: '腾讯', EastMoney: '东方财富', BaiduKLine: '百度股市通'
})[source] || '暂未提供'

export const formatRiskTime = value => {
  if (!value) return '暂未提供'
  const time = new Date(value)
  return Number.isFinite(time.getTime()) ? time.toLocaleString('zh-CN', { hour12: false }) : '暂未提供'
}

export const portfolioRiskDetails = overview => {
  if (Array.isArray(overview?.riskDataDetails) && overview.riskDataDetails.length) return overview.riskDataDetails
  const stale = new Set(overview?.riskStaleStockCodes || [])
  const excluded = new Set(overview?.riskExcludedStockCodes || [])
  return (overview?.items || []).map(item => ({
    stockCode: item.stockCode, stockName: item.stockName,
    status: excluded.has(item.stockCode) ? 'UNAVAILABLE' : stale.has(item.stockCode) ? 'STALE'
      : overview.riskDataComplete === true ? 'FRESH' : 'UNKNOWN',
    // 组合最早截止日不是逐票日期，旧接口不据此猜测。
    asOf: null, fetchedAt: null, source: null, reason: 'UNKNOWN', retryAt: null
  }))
}

export const portfolioRiskUnavailableText = overview => {
  if (overview?.riskCoveredHoldingCount === 0 && overview?.riskEligibleHoldingCount > 0) return '历史风险数据暂不可用'
  if (overview?.riskDataComplete === false) return '暂无法完整评估'
  if (overview?.annualizedVolatility == null) return '历史样本不足'
  return '暂无法完整评估'
}

export const riskLevelReasonText = reason => ({
  HIGH_CONCENTRATION: '检测到高集中度', HIGH_VOLATILITY: '已观察到高波动'
})[reason] || ''
