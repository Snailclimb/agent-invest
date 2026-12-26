<template>
  <ResearchSectionState :state="state" section-title="营收与净利润趋势" empty-text="暂无财务数据" @retry="$emit('refresh')">
    <ResearchChart
      class="financial-chart"
      data-testid="research-financial-chart"
      :rows="rows"
      :create-renderer="createRenderer"
    />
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
import { computed } from 'vue'
import { LineSeries } from 'lightweight-charts'
import ResearchChart from './ResearchChart.vue'
import ResearchSectionState from './ResearchSectionState.vue'
import { toResearchChartTime } from '@/utils/researchWorkbench'

const props = defineProps({ state: { type: Object, required: true } })
defineEmits(['refresh'])

const rows = computed(() => Array.isArray(props.state?.data) ? props.state.data : [])

const createRenderer = chart => {
  const revenueSeries = chart.addSeries(LineSeries, { color: '#409eff', lineWidth: 2, title: '营收' })
  const profitSeries = chart.addSeries(LineSeries, { color: '#e6a23c', lineWidth: 2, title: '净利润' })
  return rows => {
    const sorted = [...rows].reverse()
    revenueSeries.setData(toSeries(sorted, 'totalOperateIncome'))
    profitSeries.setData(toSeries(sorted, 'parentNetprofit'))
  }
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
</script>
