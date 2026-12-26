const cache = new Map()
const inFlight = new Map()
let generation = 0

// 单进程缓存上限。watchlist 变动会持续产生新的 quote key，
// 无上限时长会话会单调增长；超出上限时按 LRU 淘汰最久未访问的条目。
const MAX_CACHE_ENTRIES = 64

export function buildQuoteSWRKey(codes = []) {
  const normalized = [...new Set(codes
    .map(code => String(code || '').trim().toLowerCase())
    .filter(Boolean))]
    .sort()
  return `market:quotes:${normalized.join(',')}`
}

export function getSWRValue(key) {
  const entry = cache.get(key)
  if (entry === undefined) return undefined
  // 访问即续期：移到末尾，避免热 key 被 FIFO 误淘汰
  cache.delete(key)
  cache.set(key, entry)
  return entry.value
}

export function setSWRValue(key, value, updatedAt = Date.now()) {
  if (cache.has(key)) {
    // 已存在：先删后插，刷新为最近使用
    cache.delete(key)
  } else if (cache.size >= MAX_CACHE_ENTRIES) {
    // 新增且超上限：淘汰最久未访问的条目（Map 迭代为插入序，首项即最旧）
    cache.delete(cache.keys().next().value)
  }
  cache.set(key, { value, updatedAt })
  return value
}

export function clearSWRCache() {
  generation += 1
  cache.clear()
  inFlight.clear()
}

export function revalidateSWR({
  key,
  ttl,
  loader,
  force = false,
  now = Date.now()
}) {
  const cached = cache.get(key)
  if (!force && cached && now - cached.updatedAt < ttl) {
    return Promise.resolve(cached.value)
  }

  const pending = inFlight.get(key)
  if (pending) return pending
  const requestGeneration = generation

  let loaded
  try {
    loaded = loader()
  } catch (error) {
    loaded = Promise.reject(error)
  }

  const request = Promise.resolve(loaded)
    .then(value => {
      if (requestGeneration === generation) setSWRValue(key, value, now)
      return value
    })
    .finally(() => {
      if (inFlight.get(key) === request) inFlight.delete(key)
    })
  inFlight.set(key, request)
  return request
}
