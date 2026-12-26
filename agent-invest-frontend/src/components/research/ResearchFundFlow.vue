<template>
  <ResearchSectionState :state="state" empty-text="暂无资金流数据" @retry="$emit('refresh')">
    <div class="section-toolbar">
      <span class="section-period">日级资金流</span>
      <el-button link size="small" @click="$emit('refresh')">刷新</el-button>
    </div>
    <div ref="chartContainer" class="fund-flow-chart" data-testid="research-fund-flow-chart" />
    <el-table :data="displayRows" size="small" max-height="260" stripe>
      <el-table-column prop="time" label="时间" min-width="100" />
      <el-table-column label="主力净流入" min-width="120" align="right">
        <template #default="{ row }"><span :class="numberTone(row.mainNet)">{{ formatMoney(row.mainNet) }}</span></template>
      </el-table-column>
      <el-table-column label="大单净流入" min-width="120" align="right">
        <template #default="{ row }"><span :class="numberTone(row.largeNet)">{{ formatMoney(row.largeNet) }}</span></template>
      </el-table-column>
    </el-table>
  </ResearchSectionState>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { createChart, LineSeries, HistogramSeries } from 'lightweight-charts'
import ResearchSectionState from './ResearchSectionState.vue'
import { useTheme } from '@/composables/useTheme'
import { chartThemeOptions } from '@/theme/chartTheme'
import {
  getDailyFundFlowPoints,
  mapFundFlowSeries,
  toResearchChartTime
} from '@/utils/researchWorkbench'

const props = defineProps({ state: { type: Object, required: true } })
defineEmits(['refresh'])

const chartContainer = ref(null)
let chart = null
const { isDark, palette } = useTheme()
watch([isDark, palette], () => { chart?.applyOptions(chartThemeOptions()) })
let mainSeries = null
let largeSeries = null
let resizeHandler = null

const seriesRows = computed(() => mapFundFlowSeries(getDailyFundFlowPoints(props.state?.data)))
const displayRows = computed(() => [...seriesRows.value].slice(-60).reverse())

const initChart = () => {
  if (!chartContainer.value || chart) return
  const appearance = chartThemeOptions()
  chart = createChart(chartContainer.value, {
    width: chartContainer.value.clientWidth,
    height: 230,
    ...appearance,
    timeScale: { ...appearance.timeScale, timeVisible: false, secondsVisible: false }
  })
  mainSeries = chart.addSeries(LineSeries, { color: '#409eff', lineWidth: 2, title: '主力' })
  largeSeries = chart.addSeries(HistogramSeries, { color: '#e6a23c', title: '大单', priceScaleId: '' })
  resizeHandler = () => chart?.applyOptions({ width: chartContainer.value?.clientWidth || 480 })
  window.addEventListener('resize', resizeHandler)
}

const renderChart = async () => {
  await nextTick()
  initChart()
  if (!chart || !mainSeries || !largeSeries) return
  const points = seriesRows.value.map((point, index) => ({
    ...point,
    chartTime: toResearchChartTime(point.time, index)
  }))
  mainSeries.setData(points.map(point => ({ time: point.chartTime, value: point.mainNet })))
  largeSeries.setData(points
    .filter(point => point.largeNet !== null)
    .map(point => ({
      time: point.chartTime,
      value: point.largeNet,
      color: point.largeNet >= 0 ? 'rgba(245,108,108,.55)' : 'rgba(5,177,149,.55)'
    })))
  chart.timeScale().fitContent()
}

const formatMoney = value => {
  const number = Number(value)
  if (!Number.isFinite(number)) return '--'
  const absolute = Math.abs(number)
  if (absolute >= 1e8) return `${(number / 1e8).toFixed(2)}亿`
  if (absolute >= 1e4) return `${(number / 1e4).toFixed(2)}万`
  return number.toFixed(2)
}
const numberTone = value => Number(value) > 0 ? 'up' : Number(value) < 0 ? 'down' : ''

watch(seriesRows, renderChart, { deep: true })
onMounted(renderChart)
onBeforeUnmount(() => {
  if (resizeHandler) window.removeEventListener('resize', resizeHandler)
  chart?.remove()
  chart = null
})
</script>

<style scoped>
.section-toolbar { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; }
.section-period { color: var(--text-secondary); font-size: 12px; font-weight: 600; }
.fund-flow-chart { width: 100%; height: 230px; margin-bottom: 8px; }
.up { color: #f56c6c; }
.down { color: #05b195; }
</style>
