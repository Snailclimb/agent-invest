const STREAM_MERGE_MIN = 12

export const mergeStreamingChunk = (prev, chunk) => {
  if (!chunk) return prev || ''
  const p = prev || ''
  if (chunk.length >= STREAM_MERGE_MIN && p.length >= chunk.length && p.endsWith(chunk)) {
    return p
  }
  const maxCheck = Math.min(p.length, chunk.length, 2000)
  for (let len = maxCheck; len >= STREAM_MERGE_MIN; len--) {
    if (p.slice(-len) === chunk.slice(0, len)) {
      return p + chunk.slice(len)
    }
  }
  return p + chunk
}
