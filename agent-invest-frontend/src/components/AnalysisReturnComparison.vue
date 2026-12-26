<template>
  <section v-if="comparison" class="return-comparison">
    <h4>收益比较口径</h4>
    <p>{{ comparison.comparisonReason || '尚无可核对的收益比较口径。' }}</p>
    <dl>
      <dt>严格超额收益</dt><dd>{{ comparable ? formatPct(verification.excessReturnPct) : '—' }}</dd>
      <template v-if="comparison.comparisonStatus === 'LEGACY_UNKNOWN'">
        <dt>旧版收益差值</dt><dd>{{ formatPct(verification.excessReturnPct) }}（仅保留原值）</dd>
      </template>
      <template v-if="comparison.stockWindowEndDate">
        <dt>日 K 验证窗口</dt><dd>{{ comparison.stockWindowStartDate }} 至 {{ comparison.stockWindowEndDate }}</dd>
        <dt>参考报价时间</dt><dd>{{ comparison.referencePriceTime || '未记录' }}</dd>
        <dt>参考报价来源</dt><dd>{{ comparison.referencePriceSource || '未知' }}</dd>
        <dt>基准起止日</dt><dd>{{ comparison.benchmarkStartDate || '缺失' }} 至 {{ comparison.benchmarkEndDate || '缺失' }}</dd>
        <dt>基准区间收益</dt><dd>{{ formatPct(verification.benchmarkReturnPct) }}（{{ comparison.benchmarkStockCode }}）</dd>
      </template>
    </dl>
    <p v-if="comparison.stockWindowEndDate" class="note">标的收益仍以分析时冻结的参考价计算；日 K 验证窗口从分析日后的第一根开始。基准以分析日或之前最后一根收盘价为起点，两者起点和复权口径尚未证明一致。</p>
  </section>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({ verification: { type: Object, required: true } })
const comparison = computed(() => props.verification.returnComparison)
const comparable = computed(() => comparison.value?.calculationVersion === 'ALIGNED_WINDOW_V2'
  && comparison.value?.comparisonStatus === 'COMPARABLE')
const formatPct = value => value == null ? '—' : `${Number(value).toFixed(2)}%`
</script>

<style scoped>
.return-comparison { margin-top: 12px; padding: 12px; border: 1px solid var(--el-border-color-lighter); border-radius: 6px; font-size: 13px; line-height: 1.6; overflow-wrap: anywhere; }
h4 { margin: 0 0 8px; color: var(--el-text-color-primary); }
p { margin: 8px 0; color: var(--el-text-color-regular); }
dl { display: grid; grid-template-columns: 100px minmax(0, 1fr); gap: 6px 10px; margin: 10px 0; }
dt, .note { color: var(--el-text-color-secondary); }
dd { margin: 0; }
</style>
