export function monitorStatus(component, serverNow) {
  if (component.code === 'DISABLED') return { text: '采样已关闭', type: 'info' }
  if (component.stale || (component.expiresAt && serverNow >= Date.parse(component.expiresAt))) {
    return { text: '状态已过期', type: 'warning' }
  }
  return {
    UP: { text: '正常', type: 'success' },
    DOWN: { text: '访问异常', type: 'danger' },
    DEGRADED: { text: '部分异常', type: 'warning' }
  }[component.status] || { text: '尚未检测', type: 'info' }
}

export function monitorFailure(error) {
  const code = Number(error?.response?.status || error?.code)
  if (code === 401) return { terminal: true, message: '登录已失效，请重新登录后查看监控。' }
  if (code === 403) return { terminal: true, message: '需要管理员权限，无法查看系统监控。' }
  if (code === 429) return { terminal: false, message: '刷新过于频繁，请稍后再试。当前展示上次快照。' }
  return { terminal: false, message: '监控接口暂时不可达。以下如有内容，均为上次快照，不能据此判断当前状态。' }
}
