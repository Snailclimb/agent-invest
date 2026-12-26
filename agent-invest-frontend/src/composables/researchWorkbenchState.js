import {
  normalizeResearchStockCode,
  shouldUseResearchCache
} from '../utils/researchWorkbench.js'

const DEFAULT_CACHE_TTL_MS = 30_000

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
  createRequestGuard,
  now = Date.now,
  cacheTtlMs = DEFAULT_CACHE_TTL_MS
}) {
  const inflight = new Map()
  const guards = new Map()

  const entryKey = (stockCode, section) =>
    `${normalizeResearchStockCode(stockCode)}:${section}`

  const getEntry = (stockCode, section) => {
    const key = entryKey(stockCode, section)
    if (!entries[key]) entries[key] = createSectionEntry()
    return entries[key]
  }

  const getGuard = key => {
    if (!guards.has(key)) guards.set(key, createRequestGuard())
    return guards.get(key)
  }

  const loadSection = (stockCode, section, options = {}) => {
    const normalizedCode = normalizeResearchStockCode(stockCode)
    if (!normalizedCode) return Promise.resolve(null)
    const key = entryKey(normalizedCode, section)
    const entry = getEntry(normalizedCode, section)
    if (!options.force && shouldUseResearchCache(entry, now(), cacheTtlMs)) {
      return Promise.resolve(entry)
    }
    if (inflight.has(key)) return inflight.get(key)

    const guard = getGuard(key)
    const requestVersion = guard.issue()
    entry.status = entry.data ? 'refreshing' : 'loading'
    entry.errorMessage = ''

    let sourceRequest
    try {
      sourceRequest = Promise.resolve(getResearchSnapshot(normalizedCode, section))
    } catch (error) {
      sourceRequest = Promise.reject(error)
    }
    const request = sourceRequest
      .then(response => {
        const responseCode = normalizeResearchStockCode(response.data?.stockCode)
        if (!guard.isCurrent(requestVersion) || responseCode !== normalizedCode) return entry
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
        if (guard.isCurrent(requestVersion)) {
          entry.status = 'FAILED'
          entry.errorMessage = error?.response?.data?.message
            || error?.message
            || '研究数据加载失败'
          entry.loadedAt = null
        }
        return entry
      })
      .finally(() => {
        if (inflight.get(key) === request) inflight.delete(key)
      })
    inflight.set(key, request)
    return request
  }

  const refreshSection = (stockCode, section) =>
    loadSection(stockCode, section, { force: true })

  const invalidateStock = stockCode => {
    const prefix = `${normalizeResearchStockCode(stockCode)}:`
    guards.forEach((guard, key) => {
      if (key.startsWith(prefix)) guard.invalidate()
    })
  }

  return { getEntry, loadSection, refreshSection, invalidateStock }
}

function resolveSourceError(sources) {
  const failed = sources.find(source => source.status === 'FAILED')
  return failed?.message || '数据源暂时不可用'
}
