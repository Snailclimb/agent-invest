import { isDuringTradingHours } from './market.js'

const DEFAULT_INTERVAL_MS = 30_000

/**
 * 创建页面级行情轮询器。
 *
 * 首次启动和页面重新可见时立即刷新一次；常驻定时器只在交易时段访问行情接口，
 * 盘前启动的页面也能在开盘后自动恢复刷新。
 */
export const createMarketQuotePoller = ({
  refresh,
  onTick = () => {},
  intervalMs = DEFAULT_INTERVAL_MS,
  isTrading = isDuringTradingHours,
  isHidden = () => typeof document !== 'undefined' && document.hidden,
  addVisibilityListener = handler => document.addEventListener('visibilitychange', handler),
  removeVisibilityListener = handler => document.removeEventListener('visibilitychange', handler),
  setIntervalFn = (callback, delay) => window.setInterval(callback, delay),
  clearIntervalFn = timer => window.clearInterval(timer)
}) => {
  if (typeof refresh !== 'function') {
    throw new TypeError('refresh must be a function')
  }

  let started = false
  let timer = null

  const clearTimer = () => {
    if (timer == null) return
    clearIntervalFn(timer)
    timer = null
  }

  const invokeRefresh = () => {
    try {
      Promise.resolve(refresh()).catch(() => {})
    } catch {
      // 刷新失败由调用方维护旧快照；轮询器继续等待下一次重试。
    }
  }

  const runInterval = () => {
    if (!started || isHidden()) return
    onTick()
    if (isTrading()) invokeRefresh()
  }

  const restart = () => {
    clearTimer()
    if (!started || isHidden()) return
    onTick()
    invokeRefresh()
    timer = setIntervalFn(runInterval, intervalMs)
  }

  const handleVisibilityChange = () => restart()

  const start = () => {
    if (!started) {
      started = true
      addVisibilityListener(handleVisibilityChange)
    }
    restart()
  }

  const stop = () => {
    if (!started) return
    started = false
    removeVisibilityListener(handleVisibilityChange)
    clearTimer()
  }

  return { start, stop }
}
