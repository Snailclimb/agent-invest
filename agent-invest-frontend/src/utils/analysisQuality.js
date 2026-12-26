const STATUS = {
  MATCHED: ['声明的行情字段一致', 'success'],
  CONFLICT: ['行情事实存在冲突', 'error'],
  INCOMPLETE: ['输入或证据不完整', 'warning'],
  UNVERIFIED: ['尚未核验', 'info']
}
export const qualityPresentation = (quality) => {
  const [title, type] = STATUS[quality?.status] || STATUS.UNVERIFIED
  return { title, type }
}
export const qualityRoleLabel = (role) => ({
  RESEARCHER: '研究员', TECHNICAL_ANALYST: '技术分析师', SENTIMENT_ANALYST: '舆情分析师'
}[role] || role)
export const qualityFieldLabel = (field) => ({
  entryPrice: '参考价（元）', price: '现价（元）', changePercent: '涨跌幅（%）', pe: 'PE（倍）'
}[field] || '不支持的声明')
export const qualityCheckLabel = (status) => ({
  MATCH: '一致', MISMATCH: '冲突', UNSUPPORTED: '无法核对'
}[status] || '无法核对')
