<template>
  <div class="center-panel">
    <div class="chart-container" v-if="selectedStock">
      <div class="chart-header">
        <div class="header-top">
          <div class="chart-title-wrap">
            <h2>
              <span v-if="selectedStock.stockName && selectedStock.stockName !== selectedStock.stockCode" class="stock-title-name">{{ selectedStock.stockName || selectedStock.stockCode }}</span>
              <span class="stock-title-code">{{ selectedStock.stockCode }}</span>
            </h2>
            <div class="price-row" :class="selectedPriceClass">
              <span class="price-main num">{{ latestPriceText }}</span>
              <span class="change-chip">{{ latestChangeText }}</span>
              <el-tag v-if="selectedStock.costPrice" size="small" type="info" class="position-tag">
                持仓 {{ Number(selectedStock.costPrice).toFixed(2) }}
                <span v-if="positionPnl !== null" :class="positionPnl >= 0 ? 'up' : 'down'">
                  {{ positionPnl >= 0 ? '+' : '' }}{{ positionPnl.toFixed(2) }}%
                </span>
              </el-tag>
            </div>
          </div>
          <div class="header-actions">
            <el-button data-testid="open-research-workbench" size="small" @click="$emit('open-research')">
              研究工作台
            </el-button>
            <el-button type="primary" size="small" @click="$emit('start-analysis')" :loading="analyzing">
              开始分析
            </el-button>
          </div>
        </div>
        <div class="header-bottom">
          <div class="stock-meta">
            <span class="meta-status">{{ marketStatusText }}</span>
            <span class="meta-sep" aria-hidden="true">·</span>
            <span class="meta-time num">{{ quoteUpdateTimeText }}</span>
            <a
              v-if="xueqiuUrl"
              :href="xueqiuUrl"
              target="_blank"
              rel="noopener noreferrer"
              class="stock-external-link"
              :title="`在雪球查看 ${selectedStock.stockName}`"
              data-testid="xueqiu-link"
            >
              <Icon icon="mdi:open-in-new" :width="12" :height="12" />
              雪球
            </a>
          </div>
          <el-radio-group :model-value="activeChartPeriod" @update:model-value="$emit('period-change', $event)" size="small" class="period-switch">
            <el-radio-button value="day">日K</el-radio-button>
            <el-radio-button value="month">月K</el-radio-button>
            <el-radio-button value="year">年K</el-radio-button>
          </el-radio-group>
        </div>
      </div>
      <div class="quote-overview" v-if="quoteMetrics.length">
        <div
          v-for="item in quoteMetrics"
          :key="item.label"
          class="metric-item"
          :title="item.title || item.value"
        >
          <span class="metric-label">{{ item.label }}</span>
          <span class="metric-value" :class="[item.tone, { num: item.numeric }]">{{ item.value }}</span>
        </div>
      </div>
      <div v-if="requestState === 'ready'" class="chart-coverage" role="status">
        <p>{{ coverageText }}</p>
        <p>{{ sourceText }}</p>
        <p v-if="resultNotice" class="chart-notice">{{ resultNotice }} <el-button link size="small" @click="retryKLine">重试更新</el-button></p>
      </div>
      <div class="chart-stage" :data-state="requestState">
        <div
          ref="chartRef"
          class="kline-chart"
          :class="{ 'is-obscured': requestState !== 'ready' }"
        ></div>
        <div v-if="requestState === 'loading'" class="chart-status" role="status">
          <Icon icon="mdi:loading" :width="34" :height="34" class="status-spinner" />
          <p>正在加载{{ activePeriodLabel }}数据…</p>
        </div>
        <div v-else-if="requestState === 'empty'" class="chart-status" role="status">
          <Icon icon="mdi:chart-line-variant" :width="42" :height="42" />
          <strong>暂无{{ activePeriodLabel }}数据</strong>
          <p>{{ requestErrorMessage }}</p>
          <el-button size="small" @click="retryKLine">重新加载</el-button>
        </div>
        <div v-else-if="requestState === 'error'" class="chart-status is-error" role="alert">
          <Icon icon="mdi:alert-circle-outline" :width="42" :height="42" />
          <strong>K 线加载失败</strong>
          <p>{{ requestErrorMessage }}</p>
          <el-button type="primary" size="small" @click="retryKLine">重试</el-button>
        </div>
      </div>
    </div>
    <div v-else class="empty-state">
      <Icon icon="mdi:chart-box-outline" :width="60" :height="60" />
      <p>请从左侧选择一只股票</p>
    </div>
  </div>
</template>

<script setup>
import { useTheme } from '@/composables/useTheme'
import { chartThemeOptions } from '@/theme/chartTheme'
import { ref, watch, nextTick, onBeforeUnmount, computed } from 'vue'
import { Icon } from '@iconify/vue'
import {
  isLatestKLineRequest,
  resolveKLineQuery,
  describeKLineCoverage,
  describeKLineResult,
  resolveKLineRequestState
} from '@/utils/kline'
import { peek, fetchKLine, refreshSilently } from '@/utils/klineCache'
import { buildXueqiuUrl } from '@/utils/externalStockLinks'

const props = defineProps({
  selectedStock: { type: Object, default: null },
  activeChartPeriod: { type: String, default: 'day' },
  quoteMetrics: { type: Array, default: () => [] },
  latestPriceText: { type: String, default: '--' },
  latestChangeText: { type: String, default: '--' },
  selectedPriceClass: { type: String, default: '' },
  analyzing: { type: Boolean, default: false },
  marketStatusText: { type: String, default: '--' },
  quoteUpdateTimeText: { type: String, default: '--' }
})

const emit = defineEmits(['period-change', 'start-analysis', 'open-research'])

const positionPnl = computed(() => {
  const stock = props.selectedStock
  if (!stock?.costPrice || !stock?.price) return null
  const cost = Number(stock.costPrice)
  const price = Number(stock.price)
  if (!Number.isFinite(cost) || cost <= 0 || !Number.isFinite(price)) return null
  return (price - cost) / cost * 100
})

const xueqiuUrl = computed(() => buildXueqiuUrl(props.selectedStock?.stockCode))

const activePeriodLabel = computed(() => ({
  day: '日 K',
  month: '月 K',
  year: '年 K'
})[props.activeChartPeriod] || '日 K')

const { isDark: darkTheme, palette } = useTheme()
watch([darkTheme, palette], () => { chartInstance?.applyOptions(chartThemeOptions()) })
const chartRef = ref(null)
const requestState = ref('idle')
const coverageText = ref('')
const sourceText = ref('')
const resultNotice = ref('')
const requestErrorMessage = ref('请稍后重试')
let chartInstance = null
let candleSeries = null
let lineSeries = null
let chartResizeObserver
let chartResizeHandler = null
let isMounted = true
let requestSequence = 0
let chartModulePromise = null

const loadChartModule = () => {
  if (!chartModulePromise) chartModulePromise = import('lightweight-charts')
  return chartModulePromise
}

const initChart = async () => {
  if (!chartRef.value || chartInstance) return
  const { createChart, CandlestickSeries, LineSeries } = await loadChartModule()
  if (!isMounted || !chartRef.value || chartInstance) return

  const width = chartRef.value.clientWidth || 900
  const height = chartRef.value.clientHeight || 460
  chartInstance = createChart(chartRef.value, {
    width,
    height,
    ...chartThemeOptions(),
    timeScale: { ...chartThemeOptions().timeScale, timeVisible: true, secondsVisible: false }
  })

  candleSeries = chartInstance.addSeries(CandlestickSeries, {
    upColor: '#f56c6c',
    downColor: '#05b195',
    borderVisible: false,
    wickUpColor: '#f56c6c',
    wickDownColor: '#05b195'
  })

  lineSeries = chartInstance.addSeries(LineSeries, {
    color: '#00c0a5',
    lineWidth: 2,
    priceLineVisible: true
  })

  chartResizeHandler = () => {
    if (!chartRef.value || !chartInstance) return
    chartInstance.applyOptions({
      width: chartRef.value.clientWidth || width,
      height: chartRef.value.clientHeight || height
    })
  }
  chartResizeObserver = new ResizeObserver(() => {
    if (chartRef.value?.clientWidth > 0 && chartRef.value?.clientHeight > 0) chartResizeHandler()
  })
  chartResizeObserver.observe(chartRef.value)
}


// 把数据画到图上并更新请求状态
const applyChartData = (result) => {
  const chartData = result.data
  const presentation = describeKLineResult(result)
  sourceText.value = presentation.sourceText
  resultNotice.value = presentation.notice
  requestErrorMessage.value = presentation.message
  candleSeries?.setData([])
  lineSeries?.setData([])
  chartInstance?.applyOptions({
    timeScale: {
      timeVisible: false,
      secondsVisible: false
    }
  })
  coverageText.value = describeKLineCoverage(chartData, props.activeChartPeriod)
  requestState.value = presentation.state
  if (!chartData.length) {
    candleSeries?.setData([])
    return
  }
  candleSeries?.setData(chartData)
  chartInstance?.timeScale().fitContent()
}

const renderChartByPeriod = async (stockCode, forceRefresh = false) => {
  if (!stockCode) {
    requestState.value = 'idle'
    return
  }
  const requestId = ++requestSequence
  requestErrorMessage.value = '请稍后重试'
  coverageText.value = ''
  const query = resolveKLineQuery(props.activeChartPeriod)

  // 1) 缓存命中（fresh 或 stale）：直接渲染、不转圈
  const cached = peek(stockCode, query.period, query.days)
  if (cached) {
    await initChart()
    if (!isMounted || !isLatestKLineRequest(requestId, requestSequence)) return
    applyChartData(cached.result)
    if (!cached.fresh || forceRefresh) {
      // stale：后台静默刷新（SWR）
      resultNotice.value = '正在展示缓存，后台更新中…'
      refreshSilently(stockCode, query.period, query.days).then(result => {
        if (!isMounted || !isLatestKLineRequest(requestId, requestSequence)) return
        if (result?.data.length) applyChartData(result)
        else resultNotice.value = `更新未成功，正在保留上次数据；${result ? describeKLineResult(result).message : '请检查网络后重试'}`
      })
    }
    return
  }

  // 2) miss：转圈 + 经缓存去重抓取
  requestState.value = resolveKLineRequestState({ loading: true })
  await nextTick()
  if (!isMounted || !isLatestKLineRequest(requestId, requestSequence)) return

  try {
    await initChart()
    if (!isMounted || !isLatestKLineRequest(requestId, requestSequence)) return
    const chartData = await fetchKLine(stockCode, query.period, query.days)
    if (!isMounted || !isLatestKLineRequest(requestId, requestSequence)) return
    applyChartData(chartData)
  } catch (error) {
    if (!isMounted || !isLatestKLineRequest(requestId, requestSequence)) return
    candleSeries?.setData([])
    requestErrorMessage.value = error?.response?.data?.message || error?.message || '请稍后重试'
    requestState.value = resolveKLineRequestState({ error, data: [] })
    console.error('加载K线失败', error)
    ElMessage.warning('K线数据加载失败')
  }
}

const retryKLine = () => {
  if (props.selectedStock?.stockCode) {
    renderChartByPeriod(props.selectedStock.stockCode, true)
  }
}

// Watch period changes
watch(() => props.activeChartPeriod, async () => {
  if (props.selectedStock?.stockCode) {
    await renderChartByPeriod(props.selectedStock.stockCode)
  }
})

// Expose render method for parent
defineExpose({ renderChartByPeriod, initChart })

onBeforeUnmount(() => {
  chartResizeObserver?.disconnect()
  isMounted = false
  requestSequence += 1
  if (chartResizeHandler) {
    window.removeEventListener('resize', chartResizeHandler)
    chartResizeHandler = null
  }
  if (chartInstance) {
    chartInstance.remove()
    chartInstance = null
    candleSeries = null
    lineSeries = null
  }
})
</script>

<style scoped>
.chart-coverage p { margin: 0; }
.chart-notice { color: var(--text-primary); border-left: 3px solid var(--warning); background: var(--warning-light); padding: 4px 8px; }
.chart-coverage {
  margin: 0;
  padding: 6px 12px;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.center-panel {
  flex: 1 1 680px;
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.chart-container {
  flex: 1;
  display: flex;
  flex-direction: column;
  background: var(--bg-secondary);
  border: 1px solid var(--glass-border);
  border-radius: 12px;
  box-shadow: var(--glass-shadow);
  overflow: hidden;
  transition: var(--transition-theme);
  min-height: 0;
}

.chart-header {
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  border-bottom: 1px solid var(--border-secondary);
  background: var(--bg-tertiary);
  transition: var(--transition-theme);
}

.header-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  min-width: 0;
}

.chart-title-wrap {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.chart-title-wrap h2 {
  margin: 0;
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
  font-size: 18px;
  font-weight: 600;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.stock-title-name {
  overflow: hidden;
  text-overflow: ellipsis;
}

.stock-title-code {
  flex-shrink: 0;
  color: var(--text-tertiary);
  font-size: 12px;
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}

.stock-external-link {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 1px 6px;
  border-radius: 5px;
  font-size: 12px;
  font-weight: 500;
  color: var(--text-tertiary);
  text-decoration: none;
  background: var(--bg-secondary);
  transition: color 0.15s ease, background 0.15s ease;
}

.stock-external-link:hover {
  color: var(--el-color-primary);
  background: var(--bg-tertiary);
}

.price-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  min-width: 0;
}

.price-main {
  font-size: 22px;
  line-height: 1.1;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--text-primary);
}

.change-chip {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 58px;
  padding: 2px 8px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  background: var(--bg-secondary);
  color: var(--text-tertiary);
}

.price-row.up .price-main {
  color: var(--stock-up);
}

.price-row.down .price-main {
  color: var(--stock-down);
}

.price-row.up .change-chip {
  color: var(--stock-up);
  background: var(--stock-up-bg);
}

.price-row.down .change-chip {
  color: var(--stock-down);
  background: var(--stock-down-bg);
}

.header-actions {
  display: flex;
  align-items: center;
  flex-shrink: 0;
  gap: 8px;
}

.header-bottom {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 16px;
}

.stock-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  color: var(--text-tertiary);
  font-size: 12px;
}

.stock-meta .meta-status {
  color: var(--text-secondary);
  font-weight: 500;
}

.stock-meta .meta-sep {
  opacity: 0.55;
}

.stock-meta .meta-time {
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
}

.period-switch {
  width: fit-content;
}

.quote-overview {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border-secondary);
  background: var(--bg-secondary);
  transition: var(--transition-theme);
}

.metric-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--bg-tertiary);
}

.metric-label {
  color: var(--text-tertiary);
  font-size: 11px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.metric-value {
  color: var(--text-primary);
  font-size: 14px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.metric-value.up {
  color: var(--stock-up);
}

.metric-value.down {
  color: var(--stock-down);
}

.chart-stage {
  flex: 1;
  position: relative;
  min-height: 440px;
  overflow: hidden;
}

.kline-chart {
  width: 100%;
  height: 100%;
  padding: 4px 8px 8px;
  transition: opacity 0.2s ease;
}

.kline-chart.is-obscured {
  opacity: 0;
}

.chart-status {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 24px;
  color: var(--text-tertiary);
  text-align: center;
  background: var(--bg-secondary);
}

.chart-status strong {
  color: var(--text-primary);
  font-size: 15px;
}

.chart-status p {
  margin: 0;
  font-size: 13px;
}

.chart-status.is-error {
  color: var(--el-color-danger);
}

.status-spinner {
  animation: status-spin 0.9s linear infinite;
}

@keyframes status-spin {
  to { transform: rotate(360deg); }
}

.empty-state {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  color: var(--text-tertiary);
  background: var(--bg-secondary);
  border: 1px dashed var(--border-primary);
  border-radius: var(--radius-lg);
  font-size: 14px;
  transition: var(--transition-theme);
}

@media (max-width: 1280px) {
  .chart-title-wrap h2 {
    font-size: 16px;
  }

  .price-main {
    font-size: 20px;
  }
}

@media (max-width: 1024px) {
  .center-panel {
    min-width: 0;
  }

  .chart-header {
    padding: 12px;
    gap: 8px;
  }

  .header-top {
    gap: 12px;
  }

  .chart-title-wrap h2 {
    font-size: 15px;
  }

  .price-main {
    font-size: 18px;
  }

  .chart-stage {
    min-height: 340px;
  }
}

@media (max-width: 768px) {
  .center-panel {
    flex: 0 0 auto;
    min-height: 480px;
  }

  .chart-header {
    gap: 6px;
  }

  .header-top {
    flex-wrap: wrap;
    gap: 10px;
  }

  .chart-title-wrap {
    flex: 1 1 100%;
  }

  .header-actions {
    flex-wrap: wrap;
    justify-content: flex-end;
  }

  .header-bottom {
    flex-direction: column;
    align-items: flex-start;
    gap: 6px;
  }

  .quote-overview {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 4px 8px;
  }

  .chart-stage {
    min-height: 260px;
  }
}

.position-tag {
  flex-shrink: 0;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: normal;
}

.position-tag .up { color: var(--stock-up, #d84a4a); }
.position-tag .down { color: var(--stock-down, #06a17e); }
.center-panel { height:100%; min-height:0; flex:1; }
.chart-stage { min-height:160px; }
.quote-value { text-overflow:clip; }
</style>
