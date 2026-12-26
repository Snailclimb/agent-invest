<template>
  <el-dialog
    :model-value="modelValue"
    width="min(920px, calc(100vw - 32px))"
    class="index-kline-dialog"
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <template #header>
      <div class="dialog-title">
        <div>
          <span class="dialog-kicker">INDEX K-LINE</span>
          <h2>{{ index?.name || '指数' }}</h2>
        </div>
        <span class="index-code">{{ index?.code?.slice(2) }}</span>
      </div>
    </template>

    <el-radio-group v-model="activePeriod" size="small" aria-label="K线周期">
      <el-radio-button
        v-for="period in INDEX_KLINE_PERIODS"
        :key="period.value"
        :value="period.value"
      >
        {{ period.label }}
      </el-radio-button>
    </el-radio-group>

    <div v-if="requestState === 'ready'" class="chart-details" role="status">
      <p>{{ coverageText }}</p>
      <p>{{ sourceText }}</p>
      <p v-if="resultNotice">{{ resultNotice }} <el-button link size="small" @click="reloadKLine">重试更新</el-button></p>
    </div>
    <section class="chart-stage" :data-state="requestState" data-testid="index-kline-chart">
      <div ref="chartRef" class="kline-chart" :class="{ 'is-obscured': requestState !== 'ready' }"></div>
      <div v-if="requestState === 'loading'" class="chart-status" role="status">正在加载{{ periodLabel }}数据…</div>
      <div v-else-if="requestState === 'empty'" class="chart-status" role="status">
        <strong>暂无{{ periodLabel }}数据</strong>
        <p>数据源暂未返回该指数的有效 K 线</p>
      </div>
      <div v-else-if="requestState === 'error'" class="chart-status is-error" role="alert">
        <strong>K 线加载失败</strong>
        <p>{{ requestErrorMessage }}</p>
        <el-button size="small" type="primary" @click="reloadKLine">重试</el-button>
      </div>
    </section>
  </el-dialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { useTheme } from '@/composables/useTheme'
import { chartThemeOptions } from '@/theme/chartTheme'
import { peek, fetchKLine, refreshSilently } from '@/utils/klineCache'
import {
  INDEX_KLINE_PERIODS,
  isLatestKLineRequest,
  describeKLineResult,
  describeKLineCoverage,
  resolveKLineQuery,
  resolveKLineRequestState
} from '@/utils/kline'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  index: { type: Object, default: null }
})

defineEmits(['update:modelValue'])

const activePeriod = ref('day')
const chartRef = ref(null)
const requestState = ref('idle')
const requestErrorMessage = ref('请稍后重试')
const sourceText = ref('')
const resultNotice = ref('')
const coverageText = ref('')
const periodLabel = computed(() => INDEX_KLINE_PERIODS.find(item => item.value === activePeriod.value)?.label || '日K')
let requestSequence = 0
let chartInstance = null
const { isDark, palette } = useTheme()
watch([isDark, palette], () => { chartInstance?.applyOptions(chartThemeOptions()) })
let candleSeries = null
let resizeObserver = null
let chartModulePromise = null

const loadChartModule = () => {
  if (!chartModulePromise) chartModulePromise = import('lightweight-charts')
  return chartModulePromise
}

const initializeChart = async () => {
  if (!chartRef.value || chartInstance) return
  const { createChart, CandlestickSeries } = await loadChartModule()
  if (!chartRef.value || chartInstance) return

  chartInstance = createChart(chartRef.value, {
    width: chartRef.value.clientWidth || 840,
    height: chartRef.value.clientHeight || 420,
    ...chartThemeOptions()
  })
  candleSeries = chartInstance.addSeries(CandlestickSeries, {
    upColor: '#f56c6c',
    downColor: '#05b195',
    borderVisible: false,
    wickUpColor: '#f56c6c',
    wickDownColor: '#05b195'
  })
  resizeObserver = new ResizeObserver(() => {
    if (!chartRef.value || !chartInstance) return
    chartInstance.applyOptions({
      width: chartRef.value.clientWidth || 840,
      height: chartRef.value.clientHeight || 420
    })
  })
  resizeObserver.observe(chartRef.value)
}

const applyResult = result => {
  const presentation = describeKLineResult(result)
  requestState.value = presentation.state
  requestErrorMessage.value = presentation.message
  sourceText.value = presentation.sourceText
  resultNotice.value = presentation.notice
  coverageText.value = describeKLineCoverage(result.data, activePeriod.value)
  candleSeries?.setData(result.data)
  if (result.data.length) chartInstance?.timeScale().fitContent()
}

const loadKLine = async (forceRefresh = false) => {
  const code = props.index?.code
  if (!props.modelValue || !code) return
  const requestId = ++requestSequence
  const query = resolveKLineQuery(activePeriod.value)
  const cached = peek(code, query.period, query.days)
  requestState.value = resolveKLineRequestState({ loading: !cached, data: cached?.result.data || [] })
  requestErrorMessage.value = '请稍后重试'
  resultNotice.value = ''
  await nextTick()

  try {
    await initializeChart()
    if (!isLatestKLineRequest(requestId, requestSequence)) return
    if (cached) {
      applyResult(cached.result)
      if (cached.fresh && !forceRefresh) return
      resultNotice.value = '正在展示缓存，后台更新中…'
      const result = await refreshSilently(code, query.period, query.days)
      if (!isLatestKLineRequest(requestId, requestSequence)) return
      if (result?.data.length) applyResult(result)
      else resultNotice.value = `更新未成功，正在保留上次数据；${result ? describeKLineResult(result).message : '请检查网络后重试'}`
      return
    }
    candleSeries?.setData([])
    const result = await fetchKLine(code, query.period, query.days)
    if (!isLatestKLineRequest(requestId, requestSequence)) return
    applyResult(result)
  } catch (error) {
    if (!isLatestKLineRequest(requestId, requestSequence)) return
    candleSeries?.setData([])
    requestErrorMessage.value = error?.response?.data?.message || error?.message || '请稍后重试'
    requestState.value = resolveKLineRequestState({ error, data: [] })
  }
}

const reloadKLine = () => { loadKLine(true) }

watch(
  () => [props.modelValue, props.index?.code, activePeriod.value],
  ([visible, code]) => {
    requestSequence += 1
    if (!visible || !code) {
      requestState.value = 'idle'
      return
    }
    loadKLine()
  },
  { immediate: true }
)

onBeforeUnmount(() => {
  requestSequence += 1
  resizeObserver?.disconnect()
  chartInstance?.remove()
  chartInstance = null
  candleSeries = null
})
</script>

<style scoped>
.dialog-title { display: flex; align-items: end; justify-content: space-between; gap: 12px; padding-right: 28px; }
.dialog-kicker { color: var(--primary); font-size: 10px; font-weight: 700; letter-spacing: 1.1px; }
.dialog-title h2 { margin: 3px 0 0; color: var(--text-primary); font-size: 18px; }
.index-code { color: var(--text-tertiary); font-size: 12px; font-variant-numeric: tabular-nums; }
.chart-details { margin-top: 12px; font-size: 12px; color: var(--text-secondary); overflow-wrap: anywhere; }
.chart-details p { margin: 4px 0; }
.chart-stage { position: relative; height: min(56vh, 480px); min-height: 300px; margin-top: 14px; overflow: hidden; border: 1px solid var(--border-secondary); border-radius: 8px; background: var(--bg-secondary); }
.kline-chart { width: 100%; height: 100%; padding: 4px 8px 8px; transition: opacity 0.2s ease; }
.kline-chart.is-obscured { opacity: 0; }
.chart-status { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8px; padding: 24px; color: var(--text-tertiary); text-align: center; background: var(--bg-secondary); }
.chart-status strong { color: var(--text-primary); font-size: 15px; }
.chart-status p { margin: 0; font-size: 13px; }
.chart-status.is-error { color: var(--el-color-danger); }
@media (max-width: 480px) { .chart-stage { height: 360px; min-height: 260px; } }
</style>
