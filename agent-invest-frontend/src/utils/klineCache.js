/** 会话内 K 线缓存：同 key 去重、过期后台刷新。只加载用户选择的周期。 */
import { mapKLineResult } from './kline.js'

const TTL_MS = 120_000 // fresh 窗口（< 后端 Redis 300s，确保前端先 revalidate）

// key → { result, updatedAt, promise? }
const cache = new Map()
const retryResults = new Map()
const MAX_STALE_MS = 7 * 24 * 60 * 60 * 1000
const MAX_ENTRIES = 500

function trim(map) {
  while (map.size > MAX_ENTRIES) map.delete(map.keys().next().value)
}

function usable(entry) {
  const fetchedAt = Date.parse(entry?.result?.fetchedAt)
  return !!entry?.result?.data?.length && Number.isFinite(fetchedAt) &&
    fetchedAt <= Date.now() && Date.now() - fetchedAt < MAX_STALE_MS
}

let fetcher = null // 可注入；默认惰性动态导入

async function defaultFetcher(code, period, days) {
  const { marketApi } = await import('@/api/market')
  const res = await marketApi.getKLineResult(code, period, days)
  return res.data
}

const resolveFetcher = () => fetcher || defaultFetcher

/** 注入抓取器（测试用）。生产环境默认惰性导入，无需调用。 */
export function configureKLineCache(fn) {
  if (typeof fn === 'function') fetcher = fn
}

const keyOf = (code, period, days) => `kline:${code}:${period}:${days}`
const isFresh = (entry) => !!entry && !!entry.result && !entry.result.stale && Date.now() - entry.updatedAt < TTL_MS

/**
 * 核心抓取：同 key 去重（复用 in-flight promise）、写缓存。
 * 已有 stale data 时保留旧值直到新值就绪（SWR）。
 */
function fetchIntoCache(code, period, days) {
  const key = keyOf(code, period, days)
  const existing = cache.get(key)
  if (existing?.promise) return existing.promise
  const blocked = retryResults.get(key)
  if (blocked && Date.parse(blocked.retryAt) > Date.now()) {
    if (!blocked.data.length || usable({ result: blocked })) return Promise.resolve(blocked)
  }
  retryResults.delete(key)

  const promise = Promise.resolve().then(() => resolveFetcher()(code, period, days))
    .then(mapKLineResult)
    .then((result) => {
      if (result.data.length) {
        cache.set(key, { result, updatedAt: Date.now(), promise: null })
      } else if (usable(existing)) {
        result = { ...existing.result, outcome: 'stale', stale: true, cacheTier: 'browser-stale',
          fallbackReason: result.outcome, failureReason: result.failureReason, retryAt: result.retryAt }
        cache.set(key, { ...existing, result, promise: null })
      } else {
        cache.delete(key)
      }
      if (Date.parse(result.retryAt) > Date.now()) retryResults.set(key, result)
      trim(cache)
      trim(retryResults)
      return result
    })
    .catch((err) => {
      // 清掉在途标记，使后续调用可重试
      const cur = cache.get(key)
      if (cur) cur.promise = null
      throw err
    })

  if (existing) {
    existing.promise = promise // 保留 existing.result（stale）供 SWR 期间返回
  } else {
    cache.set(key, { result: null, updatedAt: 0, promise })
  }
  return promise
}

/**
 * 同步窥探：fresh 或 stale 命中返回 { result, fresh }，否则 null。
 * 供渲染层“命中即直接画图、不转圈”使用。
 */
export function peek(code, period, days) {
  const entry = cache.get(keyOf(code, period, days))
  if (!usable(entry)) {
    if (!entry?.promise) cache.delete(keyOf(code, period, days))
    return null
  }
  return { result: entry.result, fresh: isFresh(entry) }
}

/** miss 时异步获取（带同 key 去重）。返回保留元信息的结果。 */
export function fetchKLine(code, period, days) {
  return fetchIntoCache(code, period, days)
}

/** stale 时后台静默刷新（best-effort，不抛错）。 */
export function refreshSilently(code, period, days) {
  return fetchIntoCache(code, period, days).catch(() => null)
}

/** 测试辅助：清空缓存。 */
export function __resetForTest() {
  cache.clear()
  retryResults.clear()
  fetcher = null
}
