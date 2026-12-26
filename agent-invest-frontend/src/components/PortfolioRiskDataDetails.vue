<template>
  <div class="risk-data-list">
    <article v-for="(row, index) in rows" :key="`${row.stockCode}-${index}`" class="risk-data-item">
      <header>
        <span><strong>{{ row.stockName || row.stockCode }}</strong> <span class="stock-code">{{ row.stockCode }}</span></span>
        <el-tag size="small" effect="plain" :type="row.status === 'FRESH' ? 'success' : row.status === 'STALE' ? 'warning' : 'info'">{{ riskDataStatusText(row.status) }}</el-tag>
      </header>
      <dl>
        <div><dt>数据截至</dt><dd>{{ row.asOf || '暂未提供' }}</dd></div>
        <div><dt>成功采集于</dt><dd>{{ formatRiskTime(row.fetchedAt) }}</dd></div>
        <div><dt>所用数据来源</dt><dd>{{ riskDataSourceText(row.source) }}</dd></div>
        <div v-if="row.status !== 'FRESH'"><dt>本次未更新原因</dt><dd>{{ riskDataReasonText(row.reason) }}</dd></div>
        <div v-if="row.status !== 'FRESH' && row.retryAt"><dt>建议重试时间</dt><dd>{{ formatRiskTime(row.retryAt) }}</dd></div>
      </dl>
    </article>
    <p class="risk-data-note">来源与采集时间属于当前展示的数据。建议重试时间不代表数据源一定恢复。</p>
  </div>
</template>
<script setup>
import { formatRiskTime, riskDataReasonText, riskDataSourceText, riskDataStatusText } from '@/utils/portfolioViewState'
defineProps({ rows: { type: Array, default: () => [] } })
</script>
<style scoped>
.risk-data-list { margin-top: 8px; }
.risk-data-item { padding: 14px 0; border-bottom: 1px solid var(--border-secondary); }
.risk-data-item header { display: flex; gap: 10px; justify-content: space-between; align-items: center; flex-wrap: wrap; font-size: 14px; }
.stock-code { margin-left: 4px; font-size: 12px; color: var(--text-secondary); }
dl { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px 16px; margin: 12px 0 0; font-size: 13px; }
dt { color: var(--text-secondary); font-size: 12px; margin-bottom: 3px; }
dd { color: var(--text-primary); margin: 0; overflow-wrap: anywhere; }
.risk-data-note { font-size: 12px; line-height: 1.7; color: var(--text-secondary); margin: 12px 0 0; }
@media (max-width: 560px) { dl { grid-template-columns: 1fr; } }
</style>
