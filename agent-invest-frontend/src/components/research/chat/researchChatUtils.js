export const ROLE_ORDER = [
  'RESEARCHER',
  'TECHNICAL_ANALYST',
  'SENTIMENT_ANALYST',
  'DEBATER_1',
  'DEBATER_2',
  'DEBATER_3',
  'PORTFOLIO_MANAGER'
]

export const ROLE_TITLES = {
  RESEARCHER: '研究结果',
  TECHNICAL_ANALYST: '技术分析结果',
  SENTIMENT_ANALYST: '舆情分析结果',
  PORTFOLIO_MANAGER: '研究结论',
  DEBATER_1: '辩手观点',
  DEBATER_2: '辩手观点',
  DEBATER_3: '辩手观点'
}

export const BUSY_PHASES = ['initiating', 'running', 'saving', 'reconnecting']

export const isSessionBusyPhase = (phase) => BUSY_PHASES.includes(phase)

const hasContent = (msg) => Boolean(msg && (msg.content || msg.reasoningContent || (msg.toolCalls?.length)))

const roleSortIndex = (role) => {
  const index = ROLE_ORDER.indexOf(role)
  return index === -1 ? ROLE_ORDER.length : index
}

/**
 * 一次任务的主输出选择：
 * - 定向分析：本次指定角色的输出即主输出，不等待不存在的投资经理结论；
 * - 完整流水线 / 辩论：投资经理（仲裁）结论为主输出；
 * - 恢复的历史视图没有任务上下文时，优先投资经理，缺失则按角色顺序全部作为主输出。
 */
export function selectMainOutputs(messages, { targetRoles = null, active = false, debate = false } = {}) {
  const list = Array.isArray(messages) ? messages.filter(hasContent) : []
  if (!list.length) return []

  const byRole = new Map()
  for (const msg of list) {
    if (!byRole.has(msg.role)) byRole.set(msg.role, msg)
  }

  let mainRoles = null
  if (Array.isArray(targetRoles) && targetRoles.length > 0) {
    mainRoles = [...new Set(targetRoles)]
  } else if (byRole.has('PORTFOLIO_MANAGER')) {
    mainRoles = ['PORTFOLIO_MANAGER']
  } else if (active) {
    return []
  } else {
    mainRoles = [...byRole.keys()].sort((a, b) => roleSortIndex(a) - roleSortIndex(b))
  }

  return mainRoles
    .filter(role => byRole.has(role))
    .map(role => ({ role, msg: byRole.get(role), title: (debate && role === 'PORTFOLIO_MANAGER' ? '仲裁裁决' : ROLE_TITLES[role]) || `${role} 结果` }))
}

export function selectProcessOutputs(messages, mainEntries) {
  const mainIds = new Set(mainEntries.map(entry => entry.msg?.id).filter(Boolean))
  const mainRoles = new Set(mainEntries.map(entry => entry.role))
  return (Array.isArray(messages) ? messages : [])
    .filter(msg => hasContent(msg))
    .map(msg => (msg.id ? mainIds.has(msg.id) : mainRoles.has(msg.role)) ? { ...msg, content: '', reasoningContent: '' } : msg)
    .filter(msg => hasContent(msg))
    .sort((a, b) => roleSortIndex(a.role) - roleSortIndex(b.role))
    .map(msg => ({ role: msg.role, msg }))
}

const PHASE_TEXT = {
  idle: '',
  initiating: '正在发起分析',
  running: '分析进行中',
  saving: '结果已生成，正在保存',
  reconnecting: '连接中断，正在自动恢复…',
  completed: '分析完成',
  cancelled: '分析已取消',
  failed: '本次分析失败',
  disconnected: '连接中断，任务结果待确认'
}

export function phaseStatusText(phase) {
  return PHASE_TEXT[phase] || ''
}

export const READING_DENSITY_KEY = 'agentinvest-reading-density'

export function normalizeReadingDensity(raw) {
  return raw === 'comfortable' ? 'comfortable' : 'compact'
}

export function loadReadingDensity(storage) {
  try {
    return normalizeReadingDensity(storage?.getItem(READING_DENSITY_KEY))
  } catch {
    return 'compact'
  }
}
