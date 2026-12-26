<template>
  <div ref="container" class="research-chart" />
</template>

<script setup>
import { onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { createChart } from 'lightweight-charts'
import { useTheme } from '@/composables/useTheme'
import { chartThemeOptions } from '@/theme/chartTheme'

const props = defineProps({
  rows: { type: Array, required: true },
  createRenderer: { type: Function, required: true }
})

const container = ref(null)
const size = shallowRef(null)
const { isDark, palette } = useTheme()
let chart
let renderRows
let renderedRows

// 隐藏的标签页和暂时移出页面的工作台没有可用宽度，等容器可见再绘制。
const observer = new ResizeObserver(([{ contentRect }]) => {
  const width = Math.floor(contentRect.width)
  const height = Math.floor(contentRect.height)
  size.value = width && height ? { width, height } : null
})

onMounted(() => observer.observe(container.value))
onBeforeUnmount(() => {
  observer.disconnect()
  chart?.remove()
})

watch([size, () => props.rows], ([bounds, rows], [previousBounds]) => {
  if (!bounds) return
  if (!chart) {
    chart = createChart(container.value, { ...bounds, ...chartThemeOptions() })
    renderRows = props.createRenderer(chart)
  } else if (bounds !== previousBounds) {
    chart.resize(bounds.width, bounds.height)
  }
  if (rows !== renderedRows) {
    renderRows(rows)
    renderedRows = rows
  }
  chart.timeScale().fitContent()
}, { flush: 'post' })

watch([isDark, palette], () => chart?.applyOptions(chartThemeOptions()))
</script>

<style scoped>
.research-chart { width: 100%; height: 230px; margin-bottom: 8px; }
</style>
