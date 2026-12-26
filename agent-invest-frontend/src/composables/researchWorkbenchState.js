import {
  normalizeResearchStockCode,
  shouldUseResearchCache
} from '../utils/researchWorkbench.js'

const DEFAULT_CACHE_TTL_MS = 30_000
const OVERVIEW_DELAY_MS = 350

// 公司画像拆成两个分区：基础资料先展示，概念板块在基础返回后再异步补充。
const PROFILE_SECTIONS = ['profile-basic', 'profile-concepts']

function createSectionEntry() {
  return {
    status: 'idle',
    data: null,
    sources: [],
    loadedAt: null,
    errorMessage: ''
  }
}

export function createResearchWorkbenchState({
  entries,
  getResearchSnapshot,
  now = Date.now,
  cacheTtlMs = DEFAULT_CACHE_TTL_MS
}) {
  const inflight = new Map()
  // 概览里“画像基础返回后再拉概念”的后续步骤，离开概览、切股或销毁时一并取消。
  const overviewSchedules = new Set()

  const entryKey = (stockCode, section) =>
    `${normalizeResearchStockCode(stockCode)}:${section}`

  const getEntry = (stockCode, section) => {
    const key = entryKey(stockCode, section)
    if (!entries[key]) entries[key] = createSectionEntry()
    return entries[key]
  }

  const loadSection = (stockCode, section, options = {}) => {
    const normalizedCode = normalizeResearchStockCode(stockCode)
    if (!normalizedCode) return Promise.resolve(null)
    const key = entryKey(normalizedCode, section)
    const entry = getEntry(normalizedCode, section)
    if (!options.force && shouldUseResearchCache(entry, now(), cacheTtlMs)) {
      return Promise.resolve(entry)
    }
    const background = !options.force && options.background === true
    const pending = inflight.get(key)
    if (pending) {
      if (!pending.background || background) return pending.request
      // 切到财务或手动刷新时，改用前台请求提升服务端排队优先级。
      pending.controller.abort()
    }

    const controller = new AbortController()
    const { signal } = controller
    entry.status = entry.data ? 'refreshing' : 'loading'
    entry.errorMessage = ''

    let sourceRequest
    try {
      sourceRequest = Promise.resolve(getResearchSnapshot(normalizedCode, section, signal, !!options.force, background))
    } catch (error) {
      sourceRequest = Promise.reject(error)
    }
    const request = sourceRequest
      .then(response => {
        if (signal.aborted) return entry
        const responseCode = normalizeResearchStockCode(response.data?.stockCode)
        if (responseCode !== normalizedCode) throw new Error('研究数据与当前股票不匹配，请重试')
        const sectionData = response.data?.sections?.[section]
        if (!sectionData) throw new Error('工作台响应缺少请求分区')
        entry.status = sectionData.status
        entry.data = sectionData.data ?? null
        entry.sources = Array.isArray(sectionData.sources) ? sectionData.sources : []
        entry.loadedAt = now()
        entry.errorMessage = sectionData.status === 'FAILED'
          ? resolveSourceError(entry.sources)
          : ''
        return entry
      })
      .catch(error => {
        if (!signal.aborted) {
          entry.status = 'FAILED'
          entry.errorMessage = error?.response?.data?.message
            || error?.message
            || '研究数据加载失败'
          entry.loadedAt = null
        }
        return entry
      })
      .finally(() => {
        if (inflight.get(key)?.request === request) inflight.delete(key)
      })
    inflight.set(key, { request, controller, background })
    return request
  }

  // 短暂停留后并行加载财务和基础资料，快速切走时不发后台请求。
  // 概念与基础资料共用限流，等基础请求结束再补拉，基础失败也不影响概念。
  const loadOverview = stockCode => {
    loadSection(stockCode, 'quote')
    const schedule = { key: entryKey(stockCode, 'overview'), timer: null }
    schedule.cancel = () => {
      clearTimeout(schedule.timer)
      overviewSchedules.delete(schedule)
    }
    overviewSchedules.add(schedule)
    schedule.timer = setTimeout(() => {
      loadSection(stockCode, 'financials', { background: true })
      loadSection(stockCode, 'profile-basic', { background: true }).then(() => {
        if (!overviewSchedules.delete(schedule)) return
        loadSection(stockCode, 'profile-concepts', { background: true })
      })
    }, OVERVIEW_DELAY_MS)
    return schedule.cancel
  }

  const refreshSection = (stockCode, section) =>
    loadSection(stockCode, section, { force: true })

  // 公司画像的手动刷新同时更新基础资料和概念板块，并改为前台请求。
  const refreshProfile = stockCode =>
    Promise.all(PROFILE_SECTIONS.map(section => loadSection(stockCode, section, { force: true })))

  const cancelPending = prefix => {
    inflight.forEach(({ controller }, key) => {
      if (!key.startsWith(prefix)) return
      // 切回原股票时不能复用已取消但尚未进入 finally 的请求。
      inflight.delete(key)
      controller.abort()
    })
    // 概览后续步骤按“代码:overview”登记，与分区请求共用同一前缀。
    for (const schedule of overviewSchedules) {
      if (schedule.key.startsWith(prefix)) schedule.cancel()
    }
  }

  const invalidateStock = stockCode => cancelPending(`${normalizeResearchStockCode(stockCode)}:`)
  const cancelAll = () => cancelPending('')

  return {
    getEntry,
    loadSection,
    loadOverview,
    refreshSection,
    refreshProfile,
    invalidateStock,
    cancelAll
  }
}

function resolveSourceError(sources) {
  const failed = sources.find(source => source.status === 'FAILED')
  return failed?.message || '数据源暂时不可用'
}
