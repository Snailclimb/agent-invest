// Real research view and router with deterministic offline APIs. No paid or destructive operations.
import { createApp, h } from 'vue'
import { createRouter, createWebHashHistory, RouterView } from 'vue-router'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import 'element-plus/dist/index.css'
import '../../src/style.css'
import Analysis from '../../src/views/Analysis.vue'
import { marketApi } from '../../src/api/market'
import { analysisApi } from '../../src/api/analysis'
import { watchlistApi } from '../../src/api/watchlist'
import { strategyApi } from '../../src/api/strategy'
window.ElMessage = ElMessage; window.ElMessageBox = ElMessageBox
for (const api of [marketApi, analysisApi, watchlistApi, strategyApi]) for (const key of Object.keys(api)) api[key] = async () => { throw Error(`Unmocked API ${key}`) }
const stocks = [{ id: 1, groupId: 1, stockCode: 'sh600000', stockName: '样本 A' }, { id: 2, groupId: 1, stockCode: 'sh600001', stockName: '样本 B' }]
const quote = code => ({ stockCode: code, stockName: code === 'sh600000' ? '样本 A' : '样本 B', price: 10, changePercent: 1, open: 10, high: 11, low: 9, volume: 1000 })
watchlistApi.getGroups = async () => ({ data: [{ id: 1, name: '测试自选', isDefault: true }] })
watchlistApi.getAllStocks = async () => ({ data: stocks })
strategyApi.list = async () => ({ data: [{ id: 1, name: '模拟流水线', analysisMode: 'PIPELINE' }] })
marketApi.getQuote = async code => ({ data: quote(code) })
marketApi.getQuotes = async codes => ({ data: codes.map(quote) })
marketApi.getKLineResult = async () => ({ data: { outcome: 'fresh', stale: false, source: 'fixture', data: Array.from({ length: 50 }, (_, i) => ({ date: new Date(Date.UTC(2026, 6, 1 + i)).toISOString().slice(0, 10), open: 10, high: 12, low: 9, close: 10 + i / 100, volume: 1000 })) } })
let holdFundFlow = false
let resolveFundFlow
marketApi.getResearchSnapshot = async (stockCode, section) => {
  if (section !== 'fund-flow') {
    return { data: { stockCode, sections: { [section]: { status: 'EMPTY', data: null } } } }
  }
  // 让测试控制返回时机，确保切股时旧图表确实被加载占位替换。
  if (holdFundFlow) await new Promise(resolve => { resolveFundFlow = resolve })
  const daily = [
    { time: '2026-07-09', mainNet: 200, largeNet: 60 },
    { time: '2026-07-10', mainNet: stockCode === '600000' ? 350 : -150, largeNet: 80 }
  ]
  return { data: { stockCode, sections: { [section]: { status: 'SUCCESS', data: { daily } } } } }
}
let stream, starts = 0, streams = 0, closed = 0
const historyWaiters = new Map(), historySlow = new Set()
analysisApi.listHistory = async ({ stockCode }) => historySlow.has(stockCode) ? new Promise(resolve => historyWaiters.set(stockCode, resolve)) : ({ data: { list: [] } })
analysisApi.initiate = async () => ({ data: { meetingId: `fixture-${++starts}`, ticket: 'mock' } })
class FixtureEventSource {
  constructor() { this.handlers = {}; streams++; stream = this }
  addEventListener(name, handler) { this.handlers[name] = handler }
  close() { closed++ }
}
window.EventSource = FixtureEventSource
const router = createRouter({ history: createWebHashHistory(), routes: [{ path: '/research', component: Analysis }, { path: '/', redirect: '/research?stockCode=sh600000&stockName=样本 A' }] })
window.researchPageFixture = {
  holdFundFlow: enabled => { holdFundFlow = enabled },
  resolveFundFlow: () => { resolveFundFlow(); resolveFundFlow = null },
  stats: () => ({ starts, streams, closed, stock: router.currentRoute.value.query.stockCode }),
  switchStock: stockCode => router.push({ path: '/research', query: { stockCode, stockName: stockCode === 'sh600000' ? '样本 A' : '样本 B' } }),
  event: (name, data = {}) => stream?.handlers[name]?.({ data: JSON.stringify(data) }),
  slowHistory: stockCode => historySlow.add(stockCode),
  resolveHistory: (stockCode, list) => { historySlow.delete(stockCode); historyWaiters.get(stockCode)?.({ data: { list } }) },
  waitingHistory: stockCode => historyWaiters.has(stockCode),
}
createApp({ render: () => h('main', { style: 'height:100dvh;padding:12px;box-sizing:border-box' }, [h(RouterView)]) }).use(ElementPlus).use(router).mount('#app')
