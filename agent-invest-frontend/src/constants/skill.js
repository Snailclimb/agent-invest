/**
 * 技能相关共享常量
 */

/** 角色 code → 中文名 */
export const ROLE_NAME_MAP = {
  RESEARCHER: '研究员',
  TECHNICAL_ANALYST: '技术分析师',
  SENTIMENT_ANALYST: '舆情分析师',
  PORTFOLIO_MANAGER: '投资经理'
}

/** 角色 code → 标签颜色 */
export const ROLE_TAG_TYPE = {
  RESEARCHER: 'primary',
  TECHNICAL_ANALYST: 'success',
  SENTIMENT_ANALYST: 'warning',
  PORTFOLIO_MANAGER: 'danger'
}

/** 技能缺失原因 code → 中文标签 */
export const MISSING_REASON_MAP = {
  OUTPUT_NOT_REFERENCED: '输出未体现',
  SKILL_BOX_NOT_LOADED: '未触发加载',
  SKILL_LOAD_FAILED: 'Skill 加载失败'
}

/** 缺失原因中文标签 */
export const missingReasonLabel = (reason) => MISSING_REASON_MAP[reason] || reason || '-'

/** 角色中文名 */
export const roleLabel = (code) => ROLE_NAME_MAP[code] || code || '-'
