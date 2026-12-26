const CACHE_PREFIX = 'agentinvest:chat-cache:'
const CLEAR_PREFIX = 'agentinvest:chat-cleared:'

const storageKey = (prefix, userId, stockCode) => {
  const normalizedUserId = String(userId ?? '').trim()
  const normalizedStockCode = String(stockCode ?? '').trim()
  if (!normalizedUserId || !normalizedStockCode) return null
  return `${prefix}${normalizedUserId}:${normalizedStockCode}`
}

export const conversationCacheKey = (userId, stockCode) => (
  storageKey(CACHE_PREFIX, userId, stockCode)
)

export const conversationClearKey = (userId, stockCode) => (
  storageKey(CLEAR_PREFIX, userId, stockCode)
)

export const readConversationCache = (storage, key) => {
  try {
    return key ? JSON.parse(storage.getItem(key)) : null
  } catch {
    return null
  }
}

export const removeSessionCache = (storage, key, sessionId) => {
  if (sessionId && readConversationCache(storage, key)?.sessionId === sessionId) storage.removeItem(key)
}

export const clearConversationStorage = (storage) => {
  if (!storage) return
  for (let index = storage.length - 1; index >= 0; index -= 1) {
    const key = storage.key(index)
    if (key?.startsWith(CACHE_PREFIX) || key?.startsWith(CLEAR_PREFIX)) {
      storage.removeItem(key)
    }
  }
}

export const createLatestRequestGuard = () => {
  let currentRequestId = 0
  return {
    next: () => ++currentRequestId,
    isCurrent: (requestId) => requestId === currentRequestId
  }
}
