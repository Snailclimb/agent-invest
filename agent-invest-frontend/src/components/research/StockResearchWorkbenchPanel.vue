<template>
  <aside class="research-workbench" data-testid="research-workbench">
    <header class="workbench-header">
      <div class="stock-heading">
        <div>
          <strong>{{ displayStockName }}</strong>
          <span>{{ selectedStock?.stockCode || selectedStock?.code || '' }}</span>
        </div>
        <div class="price-line" :class="priceTone">
          <strong>{{ formatPrice(currentQuote.price) }}</strong>
          <span>{{ formatChange(currentQuote.changePercent) }}</span>
        </div>
      </div>
      <el-button link aria-label="关闭研究工作台" @click="$emit('close')">
        <Icon icon="mdi:close" :width="20" />
      </el-button>
    </header>

    <div class="workbench-actions">
      <el-button size="small" @click="$emit('open-review')">分析复盘</el-button>
      <el-button size="small" @click="$emit('create-alert')">创建预警</el-button>
      <el-button size="small" type="primary" :loading="analyzing" @click="$emit('start-analysis')">
        开始分析
      </el-button>
    </div>

    <el-empty v-if="!stockCode" description="请选择股票查看研究资料" />
    <el-tabs v-else v-model="activeTab" class="workbench-tabs" stretch>
      <el-tab-pane label="概览" name="overview">
        <ResearchOverview
          :selected-stock="selectedStock"
          :quote-state="quoteState"
          :profile-basic-state="profileBasicState"
          :profile-concepts-state="profileConceptsState"
          :financial-state="financialState"
          @refresh="refresh"
        />
      </el-tab-pane>
      <el-tab-pane label="资金" name="fund-flow" lazy>
        <ResearchFundFlow :state="fundFlowState" @refresh="refresh('fund-flow')" />
      </el-tab-pane>
      <el-tab-pane label="财务" name="financials" lazy>
        <ResearchFinancials :state="financialState" @refresh="refresh('financials')" />
      </el-tab-pane>
      <el-tab-pane label="股东" name="ownership" lazy>
        <ResearchOwnership :state="ownershipState" @refresh="refresh('ownership')" />
      </el-tab-pane>
      <el-tab-pane label="事件" name="events" lazy>
        <ResearchEvents :state="eventsState" @refresh="refresh('events')" />
      </el-tab-pane>
    </el-tabs>
  </aside>
</template>

<script setup>
import { computed, onActivated, onDeactivated, ref, watch } from 'vue'
import { Icon } from '@iconify/vue'
import { formatChange, formatPrice } from '@/utils/format'
import { useResearchWorkbench } from '@/composables/useResearchWorkbench'
import ResearchEvents from './ResearchEvents.vue'
import ResearchFinancials from './ResearchFinancials.vue'
import ResearchFundFlow from './ResearchFundFlow.vue'
import ResearchOverview from './ResearchOverview.vue'
import ResearchOwnership from './ResearchOwnership.vue'

const props = defineProps({
  visible: { type: Boolean, default: false },
  selectedStock: { type: Object, default: null },
  analyzing: { type: Boolean, default: false }
})

defineEmits(['close', 'start-analysis', 'create-alert', 'open-review'])

const activeTab = ref('overview')
const active = ref(true)
onActivated(() => { active.value = true })
onDeactivated(() => { active.value = false })
const {
  getEntry,
  loadSection,
  loadOverview,
  refreshSection,
  refreshProfile,
  invalidateStock
} = useResearchWorkbench()

const stockCode = computed(() => props.selectedStock?.stockCode || props.selectedStock?.code || '')
const quoteState = computed(() => getEntry(stockCode.value, 'quote'))
const profileBasicState = computed(() => getEntry(stockCode.value, 'profile-basic'))
const profileConceptsState = computed(() => getEntry(stockCode.value, 'profile-concepts'))
const financialState = computed(() => getEntry(stockCode.value, 'financials'))
const fundFlowState = computed(() => getEntry(stockCode.value, 'fund-flow'))
const ownershipState = computed(() => getEntry(stockCode.value, 'ownership'))
const eventsState = computed(() => getEntry(stockCode.value, 'events'))
const currentQuote = computed(() => quoteState.value?.data || props.selectedStock || {})
const displayStockName = computed(() => currentQuote.value?.name
  || currentQuote.value?.stockName
  || props.selectedStock?.stockName
  || props.selectedStock?.name
  || '个股研究')
const priceTone = computed(() => Number(currentQuote.value.changePercent) > 0
  ? 'up'
  : Number(currentQuote.value.changePercent) < 0 ? 'down' : '')

// 公司画像的整卡刷新同时更新基础资料和概念板块；子分区只刷新自己这一块。
const refresh = section => {
  if (!stockCode.value) return
  if (section === 'profile') refreshProfile(stockCode.value)
  else refreshSection(stockCode.value, section)
}

watch(
  [() => props.visible && active.value, stockCode, activeTab],
  ([visible, code, tab], [, previousCode], onCleanup) => {
    if (previousCode && previousCode !== code) invalidateStock(previousCode)
    if (!visible || !code) return
    if (tab === 'overview') onCleanup(loadOverview(code))
    else loadSection(code, tab)
  },
  { immediate: true }
)
</script>

<style scoped>
.research-workbench {
  flex: 0 0 clamp(480px, 32vw, 560px);
  min-width: 460px;
  max-width: 560px;
  height: 100%;
  overflow: hidden;
  border: 1px solid var(--glass-border);
  border-radius: 12px;
  background: var(--bg-secondary);
  box-shadow: var(--glass-shadow);
  backdrop-filter: blur(var(--glass-blur));
  -webkit-backdrop-filter: blur(var(--glass-blur));
}
.workbench-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  padding: 11px 12px;
  border-bottom: 1px solid var(--border-secondary);
  background: var(--bg-tertiary);
}
.stock-heading { display: flex; flex: 1; align-items: center; justify-content: space-between; gap: 12px; min-width: 0; }
.stock-heading > div:first-child { display: flex; flex-direction: column; min-width: 0; }
.stock-heading strong { overflow: hidden; color: var(--text-primary); font-size: 15px; text-overflow: ellipsis; white-space: nowrap; }
.stock-heading span { color: var(--text-secondary); font-size: 12px; }
.price-line { display: flex; align-items: baseline; gap: 6px; white-space: nowrap; }
.price-line strong { font-size: 18px; }
.price-line.up strong, .price-line.up span { color: #f56c6c; }
.price-line.down strong, .price-line.down span { color: #05b195; }
.workbench-actions { display: flex; justify-content: flex-end; gap: 6px; padding: 9px 12px 0; }
.workbench-tabs { display: flex; height: calc(100% - 96px); flex-direction: column; padding: 0 12px 12px; }
.workbench-tabs :deep(.el-tabs__content) { flex: 1; min-height: 0; overflow-y: auto; }
.workbench-tabs :deep(.el-tab-pane) { min-width: 0; }
@media (max-width: 768px) {
  .research-workbench {
    flex: none;
    width: 100%;
    min-width: 0;
    max-width: none;
    height: 70vh;
    min-height: 540px;
  }
}
.research-workbench { display:flex; flex-direction:column; flex:1; width:100%; min-width:0; max-width:none; min-height:0; height:100%; }
.workbench-tabs { flex:1; min-height:0; height:auto; }
</style>
