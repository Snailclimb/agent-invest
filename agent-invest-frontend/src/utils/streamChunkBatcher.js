const DEFAULT_FLUSH_INTERVAL_MS = 50
const STREAM_MERGE_MIN = 12

const mergeStreamingChunk = (previous, chunk) => {
  if (!chunk) return previous || ''
  const text = previous || ''
  if (chunk.length >= STREAM_MERGE_MIN && text.length >= chunk.length && text.endsWith(chunk)) {
    return text
  }
  const maxCheck = Math.min(text.length, chunk.length, 2000)
  for (let length = maxCheck; length >= STREAM_MERGE_MIN; length -= 1) {
    if (text.slice(-length) === chunk.slice(0, length)) {
      return text + chunk.slice(length)
    }
  }
  return text + chunk
}

const appendStreamingChunk = (previous, chunk) => mergeStreamingChunk(previous, chunk)

export function createStreamChunkBatcher({
  onFlush,
  flushIntervalMs = DEFAULT_FLUSH_INTERVAL_MS,
  schedule = callback => setTimeout(callback, flushIntervalMs),
  cancelSchedule = handle => clearTimeout(handle)
}) {
  if (typeof onFlush !== 'function') {
    throw new TypeError('onFlush must be a function')
  }

  const pendingByRole = new Map()
  let scheduledHandle = null
  let active = true

  const cancelPendingSchedule = () => {
    if (scheduledHandle === null) return
    cancelSchedule(scheduledHandle)
    scheduledHandle = null
  }

  const takeEntry = role => {
    const pending = pendingByRole.get(role)
    if (!pending) return null
    pendingByRole.delete(role)
    return {
      role,
      content: pending.content,
      reasoningContent: pending.reasoningContent,
      ...(pending.sequenced ? { sequenced: true } : {})
    }
  }

  const flushRoles = roles => {
    const batch = roles.map(takeEntry).filter(Boolean)
    if (batch.length > 0) onFlush(batch)
  }

  const flushAll = () => {
    cancelPendingSchedule()
    flushRoles([...pendingByRole.keys()])
  }

  const scheduleFlush = () => {
    if (scheduledHandle !== null) return
    scheduledHandle = schedule(() => {
      scheduledHandle = null
      flushRoles([...pendingByRole.keys()])
    }, flushIntervalMs)
  }

  const enqueue = ({ role, content = '', reasoningContent = '', sequenced = false } = {}) => {
    if (!active || !role || (!content && !reasoningContent)) return
    if (pendingByRole.has(role) && pendingByRole.get(role).sequenced !== sequenced) flushRoles([role])
    const pending = pendingByRole.get(role) || { content: '', reasoningContent: '', sequenced }
    pending.content = sequenced ? pending.content + content : appendStreamingChunk(pending.content, content)
    pending.reasoningContent = sequenced ? pending.reasoningContent + reasoningContent : appendStreamingChunk(pending.reasoningContent, reasoningContent)
    pendingByRole.set(role, pending)
    scheduleFlush()
  }

  const flushRole = role => {
    if (!role) return
    flushRoles([role])
    if (pendingByRole.size === 0) cancelPendingSchedule()
  }

  const dispose = () => {
    if (!active) return
    flushAll()
    active = false
  }

  return { enqueue, flushRole, flushAll, dispose }
}
