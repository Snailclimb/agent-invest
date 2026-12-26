const DEBATE_TAGS = ['stance', 'confidence', 'core_argument']

const STANCE_LABELS = {
  BULLISH: '看多',
  BEARISH: '看空',
  NEUTRAL: '中性'
}

const escapeRegExp = (value) => value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')

const tagBlockPattern = (tagName) => new RegExp(
  `\\\\?<\\s*${escapeRegExp(tagName)}(?:\\s+[^>]*)?>([\\s\\S]*?)\\\\?<\\s*\\/\\s*${escapeRegExp(tagName)}\\s*>`,
  'i'
)

const anyTagPattern = new RegExp(
  `\\\\?<\\s*\\/?\\s*(?:${DEBATE_TAGS.join('|')})(?:\\s+[^>]*)?>`,
  'gi'
)

const extractTag = (raw, tagName) => {
  const matched = String(raw || '').match(tagBlockPattern(tagName))
  return matched?.[1]?.trim() || ''
}

const removeTagBlock = (raw, tagName) => String(raw || '')
  .replace(tagBlockPattern(tagName), '')

const formatConfidence = (value) => {
  const confidence = Number(value)
  if (!Number.isFinite(confidence) || confidence < 0 || confidence > 1) return ''
  const percentage = Math.round(confidence * 1000) / 10
  return `${Number.isInteger(percentage) ? percentage.toFixed(0) : percentage.toFixed(1)}%`
}

/**
 * 将辩手的 XML 结构化协议转换为面向用户的 Markdown。
 *
 * 兼容部分模型输出的 `\\<core_argument>` 转义标签，也兼容历史会话中
 * 已持久化的原始输出。未包含辩论标签时保持原文不变。
 */
export function formatDebaterOutputForDisplay(raw) {
  const source = String(raw || '')
  if (!source || !anyTagPattern.test(source)) {
    anyTagPattern.lastIndex = 0
    return source.trim()
  }
  anyTagPattern.lastIndex = 0

  const stance = extractTag(source, 'stance').toUpperCase()
  const confidence = formatConfidence(extractTag(source, 'confidence'))
  const coreArgument = extractTag(source, 'core_argument')

  let body = source
  for (const tagName of DEBATE_TAGS) {
    body = removeTagBlock(body, tagName)
  }
  body = body.replace(anyTagPattern, '').trim()
  anyTagPattern.lastIndex = 0

  const sections = []
  const stanceLabel = STANCE_LABELS[stance]
  const headline = [
    stanceLabel ? `立场：${stanceLabel}（${stance}）` : (stance ? `立场：${stance}` : ''),
    confidence ? `置信度：${confidence}` : ''
  ].filter(Boolean).join(' · ')

  if (headline) sections.push(`**${headline}**`)
  if (coreArgument) sections.push(`**核心观点**\n\n${coreArgument}`)
  if (body) sections.push(body)

  return sections.join('\n\n').trim()
}
