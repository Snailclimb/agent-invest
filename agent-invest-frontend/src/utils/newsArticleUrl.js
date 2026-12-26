// Cached snapshots may still contain missing links or Baidu's internal document loc.
export function newsArticleUrl(value) {
  if (typeof value !== 'string' || !value.trim()) return ''
  try {
    const url = new URL(value.trim())
    if (!['https:', 'http:'].includes(url.protocol) || url.username || url.password || url.hostname === 'dps.baidu.com') return ''
    return url.href
  } catch {
    return ''
  }
}
