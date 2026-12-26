<template>
  <ResearchSectionState :state="state" section-title="日级资金流" empty-text="暂无资金流数据" @retry="$emit('refresh')">
    <ResearchChart
      class="fund-flow-chart"
      data-testid="research-fund-flow-chart"
      :rows="seriesRows"
      :create-renderer="createRenderer"
    />
    <el-table :data="displayRows" size="small" max-height="260" stripe>
      <el-table-column prop="time" label="时间" min-width="90" />
      <el-table-column label="主力净流入" min-width="110" align="right">
        <template #default="{ row }"><span :class="numberTone(row.mainNet)">{{ formatMoney(row.mainNet) }}</span></template>
      </el-table-column>
      <el-table-column label="大单净流入" min-width="110" align="right">
        <template #default="{ row }"><span :class="numberTone(row.largeNet)">{{ formatMoney(row.largeNet) }}</span></template>
      </el-table-column>
    </el-table>
  </ResearchSectionState>
</template>

<script setup>
import { computed } from 'vue'
import { LineSeries, HistogramSeries } from 'lightweight-charts'
import ResearchChart from './ResearchChart.vue'
import ResearchSectionState from './ResearchSectionState.vue'
import {
  getDailyFundFlowPoints,
  mapFundFlowSeries,
  toResearchChartTime
} from '@/utils/researchWorkbench'

const props = defineProps({ state: { type: Object, required: true } })
defineEmits(['refresh'])

const seriesRows = computed(() => mapFundFlowSeries(getDailyFundFlowPoints(props.state?.data)))
const displayRows = computed(() => seriesRows.value.slice(-60).reverse())

const createRenderer = chart => {
  const mainSeries = chart.addSeries(LineSeries, { color: '#409eff', lineWidth: 2, title: '主力' })
  const largeSeries = chart.addSeries(HistogramSeries, { color: '#e6a23c', title: '大单', priceScaleId: '' })
  return rows => {
    const points = rows.map((point, index) => ({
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
  }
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
</script>

<style scoped>
.up { color: #f56c6c; }
.down { color: #05b195; }
</style>
