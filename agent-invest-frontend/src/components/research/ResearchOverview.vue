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

    <section class="research-card" data-testid="research-profile">
      <div class="section-heading">
        <span>公司画像</span>
        <el-button link size="small" :loading="profileRefreshing" @click="refreshProfile">刷新</el-button>
      </div>
      <ResearchSectionState
        :state="profileBasicState"
        :show-while-loading="Number(quoteState.data?.marketCap) > 0"
        empty-text="暂无公司资料"
        data-testid="research-profile-basic"
        @retry="$emit('refresh', 'profile-basic')"
      >
        <el-descriptions :column="2" size="small" border>
          <el-descriptions-item v-for="item in basicFields" :key="item.label" :label="item.label">
            <span v-if="item.pending" class="field-loading" aria-label="加载中"></span>
            <template v-else>{{ item.value }}</template>
          </el-descriptions-item>
        </el-descriptions>
      </ResearchSectionState>
      <!-- 概念板块独立于基础资料加载，加载、失败、空态和降级都只影响这一块 -->
      <div class="concept-block" data-testid="research-profile-concepts" :data-state="conceptState">
        <div class="concept-heading">
          <span>概念板块</span>
          <el-button
            v-if="conceptAction"
            :type="conceptAction.primary ? 'primary' : ''"
            link
            size="small"
            @click="refreshConcepts"
          >
            {{ conceptAction.label }}
          </el-button>
          <span v-else class="concept-status" role="status">
            <el-icon class="is-loading" :size="14" aria-hidden="true"><Loading /></el-icon>
            {{ conceptState === 'refreshing' ? '更新中' : '加载中' }}
          </span>
        </div>
        <el-alert
          v-if="conceptState === 'error'"
          :title="conceptError"
          type="error"
          show-icon
          :closable="false"
        />
        <template v-else>
          <el-alert
            v-if="conceptState === 'degraded'"
            :title="conceptDegradedMessage"
            type="warning"
            show-icon
            :closable="false"
          />
          <div v-if="conceptTags.length" class="concept-list">
            <el-tag v-for="concept in conceptTags" :key="concept" size="small" effect="plain">
              {{ concept }}
            </el-tag>
          </div>
          <span v-else-if="!conceptPending" class="muted">暂无概念标签</span>
        </template>
      </div>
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
import { Loading } from '@element-plus/icons-vue'
import ResearchSectionState from './ResearchSectionState.vue'
import { formatChange, formatMarketCap, formatPrice } from '@/utils/format'
import { resolveResearchSectionState } from '@/utils/researchWorkbench'

const props = defineProps({
  selectedStock: { type: Object, default: null },
  quoteState: { type: Object, required: true },
  profileBasicState: { type: Object, required: true },
  profileConceptsState: { type: Object, required: true },
  financialState: { type: Object, required: true }
})

const emit = defineEmits(['refresh'])

const quote = computed(() => props.quoteState?.data || props.selectedStock || {})
const basic = computed(() => props.profileBasicState?.data?.basic || {})
const basicState = computed(() => resolveResearchSectionState(props.profileBasicState || {}))
const basicFields = computed(() => {
  // 行情先到时即可展示总市值，补全资料仍以画像接口为准。
  const pending = ['idle', 'loading'].includes(basicState.value)
  return [
    { label: '行业', value: basic.value.industry || '-', pending },
    { label: '上市日期', value: basic.value.listDate || '-', pending },
    { label: '总市值', value: formatMarketCap(basic.value.marketCap ?? props.quoteState.data?.marketCap) },
    { label: '流通市值', value: formatMarketCap(basic.value.floatMarketCap), pending }
  ]
})
const conceptState = computed(() => resolveResearchSectionState(props.profileConceptsState || {}))
const profileRefreshing = computed(() => [basicState.value, conceptState.value].includes('refreshing'))
// 尚未发起、加载和刷新中都只显示一行状态，不占用骨架屏。
const conceptPending = computed(() => ['idle', 'loading', 'refreshing'].includes(conceptState.value))
const conceptAction = computed(() => {
  if (conceptState.value === 'error') return { label: '重试', primary: true }
  if (conceptState.value === 'empty') return { label: '重新加载' }
  return conceptPending.value ? null : { label: '刷新' }
})
const conceptSources = computed(() =>
  Array.isArray(props.profileConceptsState?.sources) ? props.profileConceptsState.sources : [])
const conceptTags = computed(() => {
  const concepts = props.profileConceptsState?.data?.concepts || {}
  if (Array.isArray(concepts.conceptTags)) return concepts.conceptTags
  if (Array.isArray(concepts.boards)) return concepts.boards.map(item => item.name).filter(Boolean)
  return []
})
const conceptError = computed(() => props.profileConceptsState?.errorMessage || '概念板块加载失败')
// 降级时展示服务端缓存的概念，并标明缓存采集时间。
const conceptDegradedMessage = computed(() => {
  const cached = conceptSources.value.find(source => source.stale && source.fetchedAt)
  if (!cached) return '部分数据源暂时不可用，以下为可用的概念板块数据'
  const time = new Date(cached.fetchedAt).toLocaleString('zh-CN', { hour12: false })
  return `概念板块更新失败，当前显示 ${time} 采集的缓存数据`
})
const refreshProfile = () => emit('refresh', 'profile')
const refreshConcepts = () => emit('refresh', 'profile-concepts')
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
.field-loading {
  display: inline-block;
  width: 5em;
  height: 0.85em;
  border-radius: 3px;
  background: var(--el-fill-color);
}
.concept-block {
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--border-secondary);
}
.concept-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 600;
}
.concept-status { display: flex; align-items: center; gap: 4px; font-weight: 400; }
.concept-block :deep(.el-alert) { margin-bottom: 8px; }
.concept-list { display: flex; flex-wrap: wrap; gap: 6px; }
.muted { color: var(--text-tertiary); font-size: 12px; }
.up { color: #f56c6c; }
.down { color: #05b195; }
@media (max-width: 768px) { .metric-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
</style>
