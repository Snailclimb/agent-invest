// Canvas 图表也从同一套主题变量取色，避免切换配色后留下旧背景。
export function chartThemeOptions() {
  const style = getComputedStyle(document.documentElement)
  const color = key => style.getPropertyValue(key).trim()
  return {
    layout: { textColor: color('--text-secondary'), background: { type: 'solid', color: color('--bg-secondary') } },
    grid: { vertLines: { color: color('--border-secondary') }, horzLines: { color: color('--border-secondary') } },
    rightPriceScale: { borderColor: color('--border-primary') },
    timeScale: { borderColor: color('--border-primary') },
  }
}
