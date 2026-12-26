// Shared configuration + helpers for the "edit + 更多" compact row actions
// used by the 预警规则 and 我的技能 lists. Kept free of row data and API
// calls so it stays unit-testable without mounting a component.

// Shared primary action for both lists.
export const editRowAction = Object.freeze({ command: 'edit', label: '编辑' })

// Menu actions for an alert rule row. 重置触发状态 stays disabled until the
// rule has actually triggered; 删除 is segregated at the end via `divided`.
export const alertRuleMenuActions = (row = {}) => [
  { command: 'backtest', label: '回测' },
  { command: 'reset', label: '重置触发状态', disabled: !row.triggered },
  { command: 'delete', label: '删除', divided: true, danger: true }
]

export const ruleMonitorStateText = (row = {}) => {
  if (!row.enabled) return '已停用'
  if (!row.repeatable && row.triggered) return '已完成'
  return '监控中'
}

// Static menu actions for a user skill row.
export const skillMenuActions = Object.freeze([
  { command: 'history', label: '版本历史' },
  { command: 'stats', label: '使用统计' },
  { command: 'delete', label: '删除', divided: true, danger: true }
])

// Reverts the *live* rule's `enabled` after a failed optimistic toggle.
// `rules` is the authoritative list (rules.value); `ruleId` comes from the
// (possibly stale) closure capture, but only the id is read. Returns true
// when a live row was found and reverted, false when the row is gone.
export const revertRuleEnabled = (rules, ruleId, attemptedEnabled) => {
  const live = rules.find(rule => rule.id === ruleId)
  if (!live) return false
  live.enabled = !attemptedEnabled
  return true
}
