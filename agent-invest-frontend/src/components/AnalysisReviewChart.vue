<template>
  <div>
    <div ref="chartContainer" class="review-chart" />
    <div v-if="selectedDayEvents.length" class="day-events" aria-label="当日分析记录">
      <span>当日 {{ selectedDayEvents.length }} 条分析</span>
      <el-button v-for="event in selectedDayEvents" :key="event.sessionId" text @click="$emit('select-event', event)">
        {{ event.analysisTime || event.time }} · {{ { BULLISH: '看多', BEARISH: '看空', NEUTRAL: '中性' }[event.stance] || '未提取' }} · 查看
      </el-button>
    </div>
  </div>
</template>

<script setup>
import { ref, watch, onMounted, onBeforeUnmount, nextTick } from 'vue'
import { buildReviewMarkers, selectReviewDayEvents } from '@/utils/reviewChartEvents'
import { useTheme } from '@/composables/useTheme'
import { chartThemeOptions } from '@/theme/chartTheme'
import { createChart, CandlestickSeries, createSeriesMarkers } from 'lightweight-charts'

const props = defineProps({
  klineData: { type: Array, default: () => [] },
  events: { type: Array, default: () => [] },
  loading: { type: Boolean, default: false }
})

const emit = defineEmits(['select-event'])

const { isDark: darkTheme, palette } = useTheme()
const selectedDayEvents = ref([])
let resizeObserver
const chartContainer = ref(null)
let chartInstance = null
let candleSeries = null
let seriesMarkers = null
let resizeHandler = null

function initChart() {
  if (!chartContainer.value) return
  if (chartInstance) { chartInstance.remove(); chartInstance = null }

  const appearance = chartThemeOptions()
  chartInstance = createChart(chartContainer.value, {
    width: chartContainer.value.clientWidth,
    height: 400,
    ...appearance,
    layout: { ...appearance.layout, fontSize: 12 },
    timeScale: { ...appearance.timeScale, timeVisible: false }
  })

  candleSeries = chartInstance.addSeries(CandlestickSeries, {
    upColor: '#f56c6c',
    downColor: '#05b195',
    borderVisible: false,
    wickUpColor: '#f56c6c',
    wickDownColor: '#05b195'
  })

  seriesMarkers = createSeriesMarkers(candleSeries, [])

  chartInstance.subscribeClick(param => {
    if (!param.point || !candleSeries) return
    selectedDayEvents.value = selectReviewDayEvents(props.events, param)
    if (selectedDayEvents.value.length === 1) emit('select-event', selectedDayEvents.value[0])
  })

  resizeHandler = () => {
    if (chartInstance && chartContainer.value) {
      chartInstance.applyOptions({ width: chartContainer.value.clientWidth })
    }
  }
  resizeObserver?.disconnect()
  resizeObserver = new ResizeObserver(resizeHandler)
  resizeObserver.observe(chartContainer.value)
}

function renderData() {
  if (!chartInstance || !candleSeries) return

  if (props.klineData?.length) {
    const data = props.klineData
      .map(k => ({
        time: k.time,
        open: Number(k.open),
        high: Number(k.high),
        low: Number(k.low),
        close: Number(k.close)
      }))
      .filter(d => d.time)
      .sort((a, b) => a.time.localeCompare(b.time))
    candleSeries.setData(data)
  } else {
    candleSeries.setData([])
  }

  const markers = buildReviewMarkers(props.events)
  if (markers.length) {
    seriesMarkers.setMarkers(markers.sort((a, b) => a.time.localeCompare(b.time)))
  } else {
    seriesMarkers.setMarkers([])
  }

  chartInstance.timeScale().fitContent()
}

watch([() => props.klineData, () => props.events], () => {
  nextTick(() => renderData())
}, { deep: true })

watch([darkTheme, palette], () => { chartInstance?.applyOptions(chartThemeOptions()) })
watch(() => props.events, () => { selectedDayEvents.value = [] })

onMounted(async () => {
  await nextTick()
  initChart()
  renderData()
})

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  if (chartInstance) { chartInstance.remove(); chartInstance = null }
})
</script>

<style scoped>
.review-chart {
  width: 100%;
  min-height: 400px;
}
.day-events { display:flex; flex-wrap:wrap; gap:8px; font-size:12px; padding-top:8px; }
</style>
