// Dev-only fixture: all imported API methods are denied unless explicitly mocked below.
import { createApp, h, ref } from 'vue'
import { createRouter, createMemoryHistory } from 'vue-router'
import ElementPlus, { ElMessage } from 'element-plus'
import 'element-plus/dist/index.css'
import '../../src/style.css'
import News from '../../src/views/News.vue'
import Login from '../../src/views/Login.vue'
import Settings from '../../src/components/GlobalSettingsDialog.vue'
import ReviewChart from '../../src/components/AnalysisReviewChart.vue'
import { useTheme } from '../../src/composables/useTheme'
import { marketApi } from '../../src/api/market'
import { authApi } from '../../src/api/auth'
import { modelConfigApi } from '../../src/api/modelConfig'
import { memoryConfigApi } from '../../src/api/memoryConfig'
import { notificationConfigApi } from '../../src/api/notificationConfig'
import { searchConfigApi } from '../../src/api/searchConfig'
import { mcpApi } from '../../src/api/mcp'

window.ElMessage = ElMessage
for (const api of [marketApi, authApi, modelConfigApi, memoryConfigApi, notificationConfigApi, searchConfigApi, mcpApi]) {
  for (const method of Object.keys(api)) api[method] = async () => { throw Error('隔离验收：未允许此操作') }
}
let resolveInsight, rejectInsight, rejectLogin
let insightMode = 'success'
marketApi.getNewsBoards = async () => ({ data: [
  { boardId: 'mock', boardName: '模拟来源', items: [{ title: '模拟新闻', subtitle: '【模拟新闻】补充内容', time: '2026-10-02' }] },
  { boardId: 'empty', boardName: '空来源', items: [] }
] })
marketApi.getSentiment = async () => ({ data: { status: 'UNAVAILABLE', message: '模拟数据不可用' } })
marketApi.analyzeNews = () => new Promise((resolve, reject) => {
  resolveInsight = resolve; rejectInsight = reject
  setTimeout(() => insightMode === 'success' ? resolve({ data: report.repeat(4) }) : reject(Error('模拟解读失败')), 1500)
})
authApi.login = () => new Promise((_, reject) => { rejectLogin = reject })
modelConfigApi.listProviders = async () => ({ data: [] })
modelConfigApi.getUsageQuality = async () => ({ data: [] })
memoryConfigApi.getConfig = searchConfigApi.getConfig = notificationConfigApi.getConfig = async () => ({ data: {} })
mcpApi.list = async () => ({ data: [] })
const report = '# 模拟解读\n\n这里只验证排版与状态。\n\n- 保留风险提示\n- 不访问模型\n\n| 项目 | 数值 |\n| --- | --- |\n| 模拟 | 1 |\n'
const reviewEvents = [{ time: '2026-10-01', sessionId: 'a', stance: 'BULLISH', analysisTime: '09:00' }, { time: '2026-10-01', sessionId: 'b', stance: 'BEARISH', analysisTime: '15:00' }]
const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/', component: { render: () => null } }] })
createApp({ setup() {
  const surface = ref('news'), settings = ref(false), selected = ref('')
  const { toggleTheme } = useTheme()
  const button = (label, action) => h('button', { onClick: action, style: 'margin:3px;padding:6px' }, label)
  return () => h('div', [
    h('div', { style: 'position:relative;z-index:10;font-size:12px;padding:8px' }, [
      '隔离界面验收 ', button('资讯', () => surface.value = 'news'), button('登录', () => surface.value = 'login'),
      button('设置', () => settings.value = true), button('复盘', () => surface.value = 'review'), button('明暗切换', toggleTheme),
      button('解读成功', () => { insightMode = 'success'; resolveInsight?.({ data: report.repeat(4) }) }),
      button('解读失败', () => { insightMode = 'failure'; rejectInsight?.(Error('模拟解读失败')) }),
      button('登录失败', () => rejectLogin?.(Error('模拟账号或密码错误')))
    ]),
    surface.value === 'news' ? h(News) : surface.value === 'login' ? h(Login) : h('div', { style: 'padding:20px' }, [
      h(ReviewChart, { klineData: [{ time: '2026-09-30', open: 10, high: 12, low: 9, close: 11 }, { time: '2026-10-01', open: 11, high: 13, low: 10, close: 12 }], events: reviewEvents, onSelectEvent: event => selected.value = event.sessionId }), h('p', `选中会话：${selected.value || '无'}`)
    ]),
    h(Settings, { modelValue: settings.value, 'onUpdate:modelValue': value => settings.value = value })
  ])
} }).use(ElementPlus).use(router).mount('#app')
