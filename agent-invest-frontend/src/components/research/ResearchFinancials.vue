<template>
  <ResearchSectionState :state="state" empty-text="暂无财务数据" @retry="$emit('refresh')">
    <div class="section-toolbar">
      <span class="section-title">营收与净利润趋势</span>
      <el-button link size="small" @click="$emit('refresh')">刷新</el-button>
    </div>
    <div ref="chartContainer" class="financial-chart" data-testid="research-financial-chart" />
    <el-table :data="rows" size="small" max-height="330" stripe>
      <el-table-column label="报告期" prop="reportDateName" min-width="110">
        <template #default="{ row }">{{ row.reportDateName || String(row.reportDate || '').slice(0, 10) }}</template>
      </el-table-column>
      <el-table-column label="营收" min-width="105" align="right">
        <template #default="{ row }">{{ formatMoney(row.totalOperateIncome) }}</template>
      </el-table-column>
      <el-table-column label="净利润" min-width="105" align="right">
        <template #default="{ row }">{{ formatMoney(row.parentNetprofit) }}</template>
      </el-table-column>
      <el-table-column label="营收同比" min-width="90" align="right">
        <template #default="{ row }">{{ formatPercent(row.totalOperateIncomeYoy) }}</template>
      </el-table-column>
      <el-table-column label="净利同比" min-width="90" align="right">
        <template #default="{ row }">{{ formatPercent(row.parentNetprofitYoy) }}</template>
      </el-table-column>
      <el-table-column label="ROE" min-width="75" align="right">
        <template #default="{ row }">{{ formatPercent(row.roeWeighted) }}</template>
      </el-table-column>
      <el-table-column label="毛利率" min-width="80" align="right">
        <template #default="{ row }">{{ formatPercent(row.grossProfitMargin) }}</template>
      </el-table-column>
      <el-table-column label="负债率" min-width="80" align="right">
        <template #default="{ row }">{{ formatPercent(row.debtAssetRatio) }}</template>
      </el-table-column>
    </el-table>
  </ResearchSectionState>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { createChart, LineSeries } from 'lightweight-charts'
import ResearchSectionState from './ResearchSectionState.vue'
import { useTheme } from '@/composables/useTheme'
import { chartThemeOptions } from '@/theme/chartTheme'
import { toResearchChartTime } from '@/utils/researchWorkbench'

const props = defineProps({ state: { type: Object, required: true } })
defineEmits(['refresh'])

const chartContainer = ref(null)
let chart = null
const { isDark, palette } = useTheme()
watch([isDark, palette], () => { chart?.applyOptions(chartThemeOptions()) })
let revenueSeries = null
let profitSeries = null
let resizeHandler = null
const rows = computed(() => Array.isArray(props.state?.data) ? props.state.data : [])

const renderChart = async () => {
  await nextTick()
  if (!chartContainer.value) return
  if (!chart) {
    chart = createChart(chartContainer.value, {
      width: chartContainer.value.clientWidth,
      height: 230,
      ...chartThemeOptions()
    })
    revenueSeries = chart.addSeries(LineSeries, { color: '#409eff', lineWidth: 2, title: '营收' })
    profitSeries = chart.addSeries(LineSeries, { color: '#e6a23c', lineWidth: 2, title: '净利润' })
    resizeHandler = () => chart?.applyOptions({ width: chartContainer.value?.clientWidth || 480 })
    window.addEventListener('resize', resizeHandler)
  }
  const sorted = [...rows.value].reverse()
  revenueSeries.setData(toSeries(sorted, 'totalOperateIncome'))
  profitSeries.setData(toSeries(sorted, 'parentNetprofit'))
  chart.timeScale().fitContent()
}

const toSeries = (items, field) => items
  .map((item, index) => ({ time: reportTime(item, index), value: Number(item[field]) }))
  .filter(item => Number.isFinite(item.value))

const reportTime = (item, index) => {
  const value = String(item.reportDate || '').slice(0, 10)
  return toResearchChartTime(value, index)
}

const formatMoney = value => {
  const number = Number(value)
  if (!Number.isFinite(number)) return '--'
  const absolute = Math.abs(number)
  if (absolute >= 1e8) return `${(number / 1e8).toFixed(2)}亿`
  if (absolute >= 1e4) return `${(number / 1e4).toFixed(2)}万`
  return number.toFixed(2)
}
const formatPercent = value => Number.isFinite(Number(value)) ? `${Number(value).toFixed(2)}%` : '--'

watch(rows, renderChart, { deep: true })
onMounted(renderChart)
onBeforeUnmount(() => {
  if (resizeHandler) window.removeEventListener('resize', resizeHandler)
  chart?.remove()
  chart = null
})
</script>

<style scoped>
.section-toolbar { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; }
.section-title { font-size: 13px; font-weight: 600; }
.financial-chart { width: 100%; height: 230px; margin-bottom: 8px; }
</style>
