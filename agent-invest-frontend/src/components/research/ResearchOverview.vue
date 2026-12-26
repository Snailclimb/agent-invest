<template>
  <div class="overview-sections">
    <section class="research-card">
      <div class="section-heading">
        <span>行情摘要</span>
        <el-button link size="small" @click="$emit('refresh', 'quote')">刷新</el-button>
      </div>
      <ResearchSectionState :state="quoteState" empty-text="暂无行情" @retry="$emit('refresh', 'quote')">
        <div class="metric-grid">
          <div v-for="item in quoteMetrics" :key="item.label" class="metric-cell">
            <span>{{ item.label }}</span>
            <strong :class="item.tone">{{ item.value }}</strong>
          </div>
        </div>
      </ResearchSectionState>
    </section>

    <section class="research-card">
      <div class="section-heading">
        <span>公司画像</span>
        <el-button link size="small" @click="$emit('refresh', 'profile')">刷新</el-button>
      </div>
      <ResearchSectionState :state="profileState" empty-text="暂无公司资料" @retry="$emit('refresh', 'profile')">
        <el-descriptions :column="2" size="small" border>
          <el-descriptions-item label="行业">{{ basic.industry || '-' }}</el-descriptions-item>
          <el-descriptions-item label="上市日期">{{ basic.listDate || '-' }}</el-descriptions-item>
          <el-descriptions-item label="总市值">{{ formatMarketCap(basic.marketCap) }}</el-descriptions-item>
          <el-descriptions-item label="流通市值">{{ formatMarketCap(basic.floatMarketCap) }}</el-descriptions-item>
        </el-descriptions>
        <div class="concept-list">
          <el-tag v-for="concept in conceptTags" :key="concept" size="small" effect="plain">
            {{ concept }}
          </el-tag>
          <span v-if="!conceptTags.length" class="muted">暂无概念标签</span>
        </div>
      </ResearchSectionState>
    </section>

    <section class="research-card">
      <div class="section-heading">
        <span>关键财务摘要</span>
        <el-button link size="small" @click="$emit('refresh', 'financials')">刷新</el-button>
      </div>
      <ResearchSectionState :state="financialState" empty-text="暂无财务数据" @retry="$emit('refresh', 'financials')">
        <div v-if="latestFinancial" class="metric-grid">
          <div class="metric-cell"><span>报告期</span><strong>{{ reportName }}</strong></div>
          <div class="metric-cell"><span>营收</span><strong>{{ formatMoney(latestFinancial.totalOperateIncome) }}</strong></div>
          <div class="metric-cell"><span>净利润</span><strong>{{ formatMoney(latestFinancial.parentNetprofit) }}</strong></div>
          <div class="metric-cell"><span>ROE</span><strong>{{ formatPercent(latestFinancial.roeWeighted) }}</strong></div>
          <div class="metric-cell"><span>毛利率</span><strong>{{ formatPercent(latestFinancial.grossProfitMargin) }}</strong></div>
          <div class="metric-cell"><span>资产负债率</span><strong>{{ formatPercent(latestFinancial.debtAssetRatio) }}</strong></div>
        </div>
      </ResearchSectionState>
    </section>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import ResearchSectionState from './ResearchSectionState.vue'
import { formatChange, formatMarketCap, formatPrice } from '@/utils/format'

const props = defineProps({
  selectedStock: { type: Object, default: null },
  quoteState: { type: Object, required: true },
  profileState: { type: Object, required: true },
  financialState: { type: Object, required: true }
})

defineEmits(['refresh'])

const quote = computed(() => props.quoteState?.data || props.selectedStock || {})
const basic = computed(() => props.profileState?.data?.basic || {})
const conceptTags = computed(() => {
  const concepts = props.profileState?.data?.concepts || {}
  if (Array.isArray(concepts.conceptTags)) return concepts.conceptTags
  if (Array.isArray(concepts.boards)) return concepts.boards.map(item => item.name).filter(Boolean)
  return []
})
const financials = computed(() => Array.isArray(props.financialState?.data) ? props.financialState.data : [])
const latestFinancial = computed(() => financials.value[0] || null)
const reportName = computed(() => latestFinancial.value?.reportDateName || latestFinancial.value?.reportDate || '-')
const quoteMetrics = computed(() => [
  { label: '当前价', value: formatPrice(quote.value.price), tone: tone(quote.value.changePercent) },
  { label: '涨跌幅', value: formatChange(quote.value.changePercent), tone: tone(quote.value.changePercent) },
  { label: '最高', value: formatPrice(quote.value.high) },
  { label: '最低', value: formatPrice(quote.value.low) },
  { label: '成交额', value: formatMoney(quote.value.amount) },
  { label: '换手率', value: formatPercent(quote.value.turnoverRate) }
])

const formatPercent = value => {
  const number = Number(value)
  return Number.isFinite(number) ? `${number.toFixed(2)}%` : '--'
}
const formatMoney = value => {
  const number = Number(value)
  if (!Number.isFinite(number)) return '--'
  const absolute = Math.abs(number)
  if (absolute >= 1e8) return `${(number / 1e8).toFixed(2)}亿`
  if (absolute >= 1e4) return `${(number / 1e4).toFixed(2)}万`
  return number.toFixed(2)
}
const tone = value => Number(value) > 0 ? 'up' : Number(value) < 0 ? 'down' : ''
</script>

<style scoped>
.overview-sections { display: flex; flex-direction: column; gap: 10px; }
.research-card {
  padding: 12px;
  border: 1px solid var(--glass-border);
  border-radius: 10px;
  background: var(--glass-bg);
}
.section-heading {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
  font-size: 13px;
  font-weight: 600;
}
.metric-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}
.metric-cell {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
  padding: 8px;
  border-radius: 8px;
  background: var(--bg-tertiary);
}
.metric-cell span { color: var(--text-secondary); font-size: 11px; }
.metric-cell strong { overflow: hidden; font-size: 13px; text-overflow: ellipsis; white-space: nowrap; }
.concept-list { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 10px; }
.muted { color: var(--text-tertiary); font-size: 12px; }
.up { color: #f56c6c; }
.down { color: #05b195; }
@media (max-width: 768px) { .metric-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
</style>
