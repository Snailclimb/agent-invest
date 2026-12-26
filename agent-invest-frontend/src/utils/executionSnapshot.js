const REASONS = {
  CONTENT_TRUNCATED: '部分内容已截断', EVIDENCE_LIMIT: '证据数量达到保存上限',
  TOOL_EVIDENCE_LIMIT: '工具证据达到保存上限', TOOL_EVIDENCE_TRUNCATED: '工具输入或输出已截断',
  PROMPTS_NOT_FROZEN: '提示词版本未冻结', MODELS_NOT_FROZEN: '模型配置未冻结',
  CODE_VERSION_UNKNOWN: '未记录代码版本', MODEL_PARAMETERS_UNKNOWN: '模型生成参数未知',
  CUSTOM_MODEL_OPTIONS_NOT_CAPTURED: '部分自定义模型参数未记录',
  FALLBACK_REASON_UNKNOWN: '模型切换原因未知', USAGE_INCOMPLETE: '调用用量记录不完整',
  SKILL_LOAD_FAILED: '技能加载失败', MEMORY_RECALL_FAILED: '历史记忆召回失败',
}

export function executionSnapshotSummary(snapshot) {
  if (!snapshot || typeof snapshot !== 'object' || Array.isArray(snapshot)) {
    return { status: 'missing', label: '未记录执行快照', reasons: [] }
  }
  if (snapshot.schemaVersion !== 1) {
    return { status: 'unsupported', label: '暂不支持此快照版本', reasons: [] }
  }
  const codes = Array.isArray(snapshot.incompleteReasons)
    ? [...new Set(snapshot.incompleteReasons.filter(code => typeof code === 'string'))] : []
  const validReasons = Array.isArray(snapshot.incompleteReasons) && snapshot.incompleteReasons.every(code => typeof code === 'string')
  const complete = snapshot.complete === true && validReasons && codes.length === 0
  const reasons = codes.map(code => REASONS[code] || `其他缺失原因：${code}`)
  if (!complete && reasons.length === 0) reasons.push('服务端未确认完整性，或未提供具体原因')
  const evidence = snapshot.evidence && typeof snapshot.evidence === 'object' ? snapshot.evidence : {}
  const count = prefix => Object.keys(evidence).filter(key => key.startsWith(prefix)).length
  return {
    status: complete ? 'complete' : 'incomplete', label: complete ? '记录范围内证据完整' : '执行证据不完整', reasons,
    codeVersion: typeof snapshot.codeVersion === 'string' ? snapshot.codeVersion : 'UNKNOWN',
    capturedAt: typeof snapshot.capturedAt === 'string' ? snapshot.capturedAt : '未记录',
    prompts: count('prompt:'), skills: count('skill:'), modelCalls: count('model:'),
    roles: Array.isArray(snapshot.executedRoles) ? snapshot.executedRoles.filter(role => typeof role === 'string') : [],
  }
}
