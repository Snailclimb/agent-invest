/**
 * 将模型流式输出整理为更接近 CommonMark 的文本，便于 markstream-vue 渲染。
 *
 * 为何存在：LLM 常省略「标题前空行」「# 后空格」「列表独立成行」等；解析器按规范会整段当正文。
 * 长期更优解：提示词约束 + JSON/分节结构化输出，再映射到组件，而不是无限堆正则。
 *
 * 规则需与后端 {@code com.agentinvest.agent.util.MarkdownOutputNormalizer} 保持语义一致（终稿走 Java）。
 * 后端现已添加 {@code StreamMarkdownNormalizer} 处理流式增量规范化，前端作为兜底。
 *
 * @param {string|null|undefined} raw
 * @returns {string}
 */

const normalizeCache = new Map()
const MAX_CACHE_SIZE = 200
const MALFORMED_TABLE_MIN_RUN = 2

function normalizeMarkdownForRenderImpl(raw) {
  if (raw == null || raw === '') return ''
  let s = String(raw)

  s = normalizeFullwidthHashAndSpacesAfterHeadingMarks(s)
  s = normalizeAtxHeadings(s)
  s = normalizeListItems(s)
  s = normalizeOrderedListWithParens(s)
  s = normalizeUnorderedListBullet(s)
  s = normalizeStarBullet(s)
  s = normalizeDanglingListMarkers(s)
  s = normalizeMalformedTableLines(s)
  s = normalizeToolCallSummaryBullet(s)
  s = normalizeChineseBracketSections(s)
  s = normalizeCoreThesisTags(s)

  return s
}

export function normalizeMarkdownForRender(raw) {
  const key = raw ?? ''
  const cached = normalizeCache.get(key)
  if (cached !== undefined) return cached

  const result = normalizeMarkdownForRenderImpl(raw)

  if (normalizeCache.size >= MAX_CACHE_SIZE) {
    const firstKey = normalizeCache.keys().next().value
    normalizeCache.delete(firstKey)
  }
  normalizeCache.set(key, result)
  return result
}

function normalizeFullwidthHashAndSpacesAfterHeadingMarks(s) {
  s = s.replace(/＃/g, '#')
  s = s.replace(/(#{2,6})[\u3000\uFEFF]+(?=\S)/g, '$1 ')
  return s
}

function normalizeAtxHeadings(s) {
  s = s.replace(/(^|\n)(#{2,6})([^\s#\n\r][^\n]*)/gm, (m, p1, hashes, rest) => `${p1}${hashes} ${rest}`)
  const midHeadingRe = /([^\n#])(#{2,6})([^\s#\n\r][^\n]*)/g
  s = s.replace(midHeadingRe, '$1\n\n$2 $3')
  s = s.replace(/([^\n#])(#{1,6})(\s+)/g, '$1\n\n$2$3')
  return s
}

/**
 * 规范化列表项：确保列表符号前有换行
 * 处理类似 "文字- 列表项" 的情况
 */
function normalizeListItems(s) {
  s = s.replace(/([。；;！!？?\.])\s*([-*+])\s+/g, '$1\n\n$2 ')
  s = s.replace(/([。；;！!？?\.])\s*(\d+\.)\s+/g, '$1\n\n$2 ')
  return s
}

/**
 * 行首 `1)` / `1）` 等括号写法的有序列表统一为 `1.`。
 * 半角 `1)` 必须后跟空白以避免误伤 `Step 1)Note`；全角 `1）` 因中文常无空格，放宽为 0+。
 */
function normalizeOrderedListWithParens(s) {
  s = s.replace(/(^|\n)(\s*)(\d+)\)\s+/g, '$1$2$3. ')
  s = s.replace(/(^|\n)(\s*)(\d+)\uFF09\s*/g, '$1$2$3. ')
  return s
}

/** 行首 `·` / `•` 装饰符号统一为标准 `- `。 */
function normalizeUnorderedListBullet(s) {
  return s.replace(/(^|\n)(\s*)[·•∙][\s\u3000]+/g, '$1$2- ')
}

/**
 * 行首 `*` / `+` 转 `- `。
 * 用负向断言 `(?!\*)` 避开 `**bold**` 的开头。
 */
function normalizeStarBullet(s) {
  return s.replace(/(^|\n)(\s*)[*+](?!\*)\s+/g, '$1$2- ')
}

/**
 * 清理模型常见的"空列表项"：
 * - 单独一行 `-` 多半是分隔符残留，删掉避免渲染成空 bullet。
 * - 单独一行 `1.` / `2.` 通常是编号和正文被换断，尽量并到下一行。
 */
function normalizeDanglingListMarkers(s) {
  const lines = s.split('\n')
  const out = []
  const standaloneBulletRe = /^\s*[-*+]\s*$/
  const standaloneOrderedRe = /^(\s*)(\d+)[.)]\s*$/
  const blockStartRe = /^\s*(#{1,6}\s|[-*+]\s+|\d+[.)]\s+|>\s|```|\|)/

  for (let i = 0; i < lines.length; i++) {
    const line = lines[i]

    if (standaloneBulletRe.test(line)) {
      if (out.length > 0 && out[out.length - 1] !== '') {
        out.push('')
      }
      continue
    }

    const ordered = line.match(standaloneOrderedRe)
    if (ordered) {
      let nextIndex = i + 1
      while (nextIndex < lines.length && lines[nextIndex].trim() === '') {
        nextIndex++
      }

      const nextLine = lines[nextIndex]
      if (
        nextLine != null
        && nextLine.trim() !== ''
        && !standaloneBulletRe.test(nextLine)
        && !standaloneOrderedRe.test(nextLine)
        && !blockStartRe.test(nextLine)
      ) {
        out.push(`${ordered[1]}${ordered[2]}. ${nextLine.trim()}`)
        i = nextIndex
      } else if (out.length > 0 && out[out.length - 1] !== '') {
        out.push('')
      }
      continue
    }

    out.push(line)
  }

  return out.join('\n')
}

/**
 * 处理"半残表格"：模型输出 `|PE 16.76倍` 这种行首单 `|`、又没有写表头分隔行 `|---|---|` 的内容时，
 * 渲染器无法识别为表格，会把 `|` 显示为普通字符。在确认所在块"不是真表格"后转为列表项。
 *
 * 与后端 {@code MarkdownOutputNormalizer.normalizeMalformedTableLines} 保持一致。
 */
function normalizeMalformedTableLines(s) {
  const lines = s.split('\n')
  const pipeLikeRe = /^(\s*)([-*+]\s+)?\|+\s*(.*?)\s*\|*\s*$/
  const separatorRe = /^\s*\|?\s*:?-{3,}:?\s*(?:\|\s*:?-{3,}:?\s*)+\|?\s*$/
  const isPipeLike = lines.map(line => {
    const m = line.match(pipeLikeRe)
    return Boolean(m && m[3].trim() && !separatorRe.test(line))
  })
  const isSeparator = lines.map(line => separatorRe.test(line))

  const out = []
  let i = 0
  while (i < lines.length) {
    if (isPipeLike[i]) {
      let runEnd = i
      let hasSeparator = false
      let hasListMarker = false
      while (runEnd < lines.length && (isPipeLike[runEnd] || isSeparator[runEnd])) {
        if (isSeparator[runEnd]) hasSeparator = true
        if (isPipeLike[runEnd] && lines[runEnd].match(pipeLikeRe)?.[2]) hasListMarker = true
        runEnd++
      }
      const runLength = runEnd - i
      const shouldRewrite = !hasSeparator && (runLength >= MALFORMED_TABLE_MIN_RUN || hasListMarker)
      for (let j = i; j < runEnd; j++) {
        if (shouldRewrite && isPipeLike[j]) {
          out.push(formatPipeLikeLine(lines[j], pipeLikeRe))
        } else {
          out.push(lines[j])
        }
      }
      i = runEnd
    } else {
      out.push(lines[i])
      i++
    }
  }
  return out.join('\n')
}

function formatPipeLikeLine(line, pipeLikeRe) {
  const m = line.match(pipeLikeRe)
  if (!m) return line
  const indent = m[1] || ''
  const marker = m[2] || '- '
  const text = m[3]
    .split('|')
    .map(part => part.trim())
    .filter(Boolean)
    .join(' ')
  return text ? `${indent}${marker}${text}` : ''
}

function normalizeToolCallSummaryBullet(s) {
  return s.replace(
    /(工具调用结果摘要)(-\s+)(实时行情)([:：\uFF1A]?)/g,
    '$1\n\n- $3$4'
  )
}

function normalizeChineseBracketSections(s) {
  return s.replace(/([^\n\s])(【)/g, '$1\n\n$2')
}

function normalizeCoreThesisTags(s) {
  s = s.replace(/<\s*core_thesis\s*>/gi, '### 核心论点\n\n')
  s = s.replace(/<\s*\/\s*core_thesis\s*>/gi, '')
  return s
}
