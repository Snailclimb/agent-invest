// Dev-only: real chart component, no external data requests or user mutations.
import { createApp, h, ref, nextTick, onMounted } from 'vue'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import '../../src/style.css'
import KLineChartPanel from '../../src/components/KLineChartPanel.vue'
import { configureKLineCache, __resetForTest } from '../../src/utils/klineCache'

const mode = ref('fresh'), calls = ref(0)
const bars = [
  { date: '2026-09-29', open: 10, high: 12, low: 9, close: 11 },
  { date: '2026-09-30', open: 11, high: 13, low: 10, close: 12 }
]
function configure() {
  configureKLineCache(async () => {
    calls.value++
    if (mode.value === 'offline') throw Error('隔离测试：网络断开')
    return { data: ['fresh', 'stale', 'adjusted'].includes(mode.value) ? bars : [], outcome: mode.value === 'adjusted' ? 'fresh' : mode.value,
      stale: mode.value === 'stale', fallbackReason: mode.value === 'stale' ? 'timeout' : null,
      source: 'Sina', fetchedAt: '2026-09-30T08:00:00Z', requestedBars: 180, returnedBars: 2,
      adjustment: mode.value === 'adjusted' ? 'QFQ' : 'UNKNOWN', volumeUnit: mode.value === 'adjusted' ? 'LOT' : 'UNKNOWN' }
  })
}
configure()
createApp({ setup() {
  const panel = ref(null), period = ref('day'), version = ref(0)
  const render = async () => { await nextTick(); await panel.value?.renderChartByPeriod('sh600519', true) }
  onMounted(render)
  const choose = async value => {
    mode.value = value; __resetForTest(); configure(); version.value++; await render()
  }
  return () => h('div', { style: 'height:100dvh;padding:12px;display:flex;flex-direction:column;gap:12px' }, [
    h('div', { style: 'display:flex;flex-wrap:wrap;gap:8px' }, [
      ...Object.entries({ fresh: '正常', adjusted: '前复权与手', empty: '合法空', error: '来源失败', rate_limited: '限流',
        timeout: '超时', stale: '陈旧回退', offline: '断网' }).map(([key, label]) =>
        h('button', { onClick: () => choose(key) }, label)),
      h('button', { onClick: () => { mode.value = 'fresh' } }, '恢复来源（点击重试）'),
      h('span', { 'data-testid': 'calls' }, `请求次数 ${calls.value}`)
    ]),
    h(KLineChartPanel, { key: version.value, ref: panel, selectedStock: { stockCode: 'sh600519', stockName: '隔离样本' },
      activeChartPeriod: period.value, 'onPeriod-change': value => { period.value = value } })
  ])
} }).use(ElementPlus).mount('#app')
