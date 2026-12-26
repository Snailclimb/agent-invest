<template>
  <div ref="pageRef" class="analysis-page" :class="[`layout-${layoutMode}`, { 'focus-mode': focusMode }]">
    <div v-show="!focusMode" class="research-navigation">
      <el-button :disabled="analyzing" @click="stockDrawerVisible = true">选择股票</el-button>
      <el-radio-group v-model="activePanel" size="small" aria-label="研究面板">
        <el-radio-button v-if="layoutMode === 'single'" value="market">行情</el-radio-button>
        <el-radio-button value="chat">AI 研究</el-radio-button>
        <el-radio-button value="data">研究资料</el-radio-button>
      </el-radio-group>
    </div>
    <div class="research-panels">
    <StockListSidebar
      v-if="layoutMode === 'triple' && !focusMode"
      class="desktop-watchlist"
      :selected-stock="selectedStock"
      @select-stock="selectStock"
    />

    <div v-show="!focusMode && (layoutMode !== 'single' || activePanel === 'market')" class="market-slot">
    <KLineChartPanel
      ref="chartPanelRef"
      :selected-stock="selectedStock"
      :active-chart-period="activeChartPeriod"
      :quote-metrics="quoteMetrics"
      :latest-price-text="latestPriceText"
      :latest-change-text="latestChangeText"
      :selected-price-class="selectedPriceClass"
      :market-status-text="marketStatusText"
      :quote-update-time-text="quoteUpdateTimeText"
      :analyzing="analyzing"
      @period-change="activeChartPeriod = $event"
      @start-analysis="startAnalysis"
      @open-research="openResearchWorkbench"
    />

    </div>
    <div v-show="focusMode || (layoutMode !== 'single' ? activePanel !== 'data' : activePanel === 'chat')" class="chat-slot">
    <AgentChatPanel
      ref="chatPanelRef"
      :focus-mode="focusMode"
      @toggle-focus="toggleFocus"
      :selected-stock="selectedStock"
      :strategies="strategies"
      :selected-strategy-id="selectedStrategyId"
      :analyzing="analyzing"
      @analysis-start="handleAnalysisStart"
      @analysis-complete="analyzing = false"
      @strategy-change="selectedStrategyId = $event"
    />

    </div>
    <div v-show="!focusMode && activePanel === 'data'" class="data-slot">
    <KeepAlive>
      <StockResearchWorkbenchPanel
        v-if="researchWorkbenchVisible"
        :visible="researchWorkbenchVisible"
        :selected-stock="selectedStock"
        :analyzing="analyzing"
        @close="activePanel = 'chat'"
        @start-analysis="startAnalysisFromWorkbench"
        @create-alert="openAlertCenter"
        @open-review="openAnalysisReview"
      />
    </KeepAlive>
    </div>
    </div>
    <el-drawer v-model="stockDrawerVisible" title="选择股票" size="min(360px, 100vw)" direction="ltr" destroy-on-close>
      <StockListSidebar v-if="stockDrawerVisible && (layoutMode !== 'triple' || focusMode)" variant="drawer" :selected-stock="selectedStock" @select-stock="selectStock" />
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, computed, defineAsyncComponent, onBeforeUnmount, onMounted, watch } from 'vue'
import { useRoute, useRouter, onBeforeRouteUpdate } from 'vue-router'
import { strategyApi } from '@/api/strategy'
import { marketApi } from '@/api/market'
import StockListSidebar from '@/components/StockListSidebar.vue'
import KLineChartPanel from '@/components/KLineChartPanel.vue'
import AgentChatPanel from '@/components/AgentChatPanel.vue'
import { formatPrice, formatChange, formatVolume, formatAmount, formatAmplitude, formatQuoteUpdateTime } from '@/utils/format'
import { resolveMarketStatus } from '@/utils/market'
import { buildAlertQuery } from '@/utils/alertNavigation'
import { createLatestRequestGuard } from '@/utils/latestRequestGuard'
import { createMarketQuotePoller } from '@/utils/marketQuotePoller'

const StockResearchWorkbenchPanel = defineAsyncComponent(
  () => import('@/components/research/StockResearchWorkbenchPanel.vue')
)

const selectedStock = ref(null)
const strategies = ref([])
const selectedStrategyId = ref(null)
const analyzing = ref(false)
const activeChartPeriod = ref('day')
const activePanel = ref('chat')
const researchWorkbenchVisible = computed(() => !focusMode.value && activePanel.value === 'data')
const focusMode = ref(false)
const stockDrawerVisible = ref(false)
const pageRef = ref(null)
const contentWidth = ref(0)
const layoutMode = computed(() => contentWidth.value >= 1320 ? 'triple' : contentWidth.value >= 1000 ? 'dual' : 'single')
// A narrow-screen market selection has no separate tab in the side-by-side layout.
watch(layoutMode, mode => {
  if (mode !== 'single' && activePanel.value === 'market') activePanel.value = 'chat'
})
let layoutObserver
const toggleFocus = () => {
  focusMode.value = !focusMode.value
  activePanel.value = 'chat'
}


const chartPanelRef = ref(null)
const chatPanelRef = ref(null)
const route = useRoute()
const router = useRouter()
const quoteRequestGuard = createLatestRequestGuard()

const normalizeStockItem = (item, fromWatchlist = false) => {
  if (!item) return { stockCode: '', stockName: '', fromWatchlist }
  return {
    ...item,
    stockCode: item.stockCode || item.code || '',
    stockName: item.stockName || item.name || '',
    fromWatchlist
  }
}

// Computed
const quoteMetrics = computed(() => {
  const stock = selectedStock.value
  if (!stock) return []
  const preClose = Number(stock.preClose)
  const resolveTone = (value) => {
    const num = Number(value)
    if (!Number.isFinite(num) || !Number.isFinite(preClose) || preClose <= 0) return ''
    if (num > preClose) return 'up'
    if (num < preClose) return 'down'
    return ''
  }
  // 当前价与涨跌幅已在顶部 price-hero 大号展示；市场状态/更新时间已移至 header，这里只留数值指标。
  return [
    { label: '昨收', value: formatPrice(stock.preClose), tone: '', numeric: true },
    { label: '最高', value: formatPrice(stock.high), tone: resolveTone(stock.high), numeric: true },
    { label: '最低', value: formatPrice(stock.low), tone: resolveTone(stock.low), numeric: true },
    { label: '振幅', value: formatAmplitude(stock), tone: '', numeric: true },
    { label: '成交量', value: formatVolume(stock.volume), tone: '', numeric: true },
    { label: '成交额', value: formatAmount(stock.amount), tone: '', numeric: true }
  ]
})

const latestPriceText = computed(() => formatPrice(selectedStock.value?.price ?? selectedStock.value?.preClose))
const latestChangeText = computed(() => formatChange(selectedStock.value?.changePercent))
const selectedPriceClass = computed(() => {
  const change = Number(selectedStock.value?.changePercent)
  if (!Number.isFinite(change)) return ''
  if (change > 0) return 'up'
  if (change < 0) return 'down'
  return ''
})
// 市场状态与更新时间放入 header 展示（完整时间，不再进数据行被截断）。
const marketStatusText = ref(resolveMarketStatus())
const quoteUpdateTimeText = computed(() => formatQuoteUpdateTime(selectedStock.value?.time))

// Methods
const refreshSelectedQuote = async (reportError = false) => {
  const stockCode = selectedStock.value?.stockCode
  if (!stockCode) return
  const normalizedCode = String(stockCode).trim().toLowerCase()
  const requestVersion = quoteRequestGuard.issue()

  try {
    const res = await marketApi.getQuote(stockCode)
    const currentCode = String(selectedStock.value?.stockCode || '').trim().toLowerCase()
    if (res.data && quoteRequestGuard.isCurrent(requestVersion) && currentCode === normalizedCode) {
      selectedStock.value = { ...selectedStock.value, ...res.data }
    }
  } catch (error) {
    if (reportError) console.error('获取行情失败', error)
  }
}

const quotePoller = createMarketQuotePoller({
  refresh: () => refreshSelectedQuote(),
  onTick: () => { marketStatusText.value = resolveMarketStatus() }
})

const selectStock = async (stock) => {
  if (analyzing.value || chatPanelRef.value?.isSessionBusy) {
    ElMessage.info('当前研究进行中，完成后可切换股票')
    return
  }
  stockDrawerVisible.value = false
  selectedStock.value = normalizeStockItem(stock, stock.fromWatchlist !== false)
  const selectedCode = selectedStock.value.stockCode
  const restore = chatPanelRef.value?.restoreConversation(selectedCode)
  await refreshSelectedQuote(true)
  if (selectedStock.value?.stockCode !== selectedCode) return

  if (chatPanelRef.value) {
    await restore
  }
  if (selectedStock.value?.stockCode !== selectedCode) return
  if (chartPanelRef.value) {
    await chartPanelRef.value.renderChartByPeriod(selectedCode)
  }
}

const triggerAnalysis = (query) => {
  if (analyzing.value || chatPanelRef.value?.isSessionBusy) return
  if (!selectedStock.value) {
    ElMessage.warning('请先选择一只股票')
    return
  }
  if (!chatPanelRef.value) return

  const chatPanel = chatPanelRef.value
  const queryText = query ?? (chatPanel.userQuery || '')
  const { cleanedQuery, targetRoles } = chatPanel.parseMentionRoles(queryText)

  if (targetRoles.length === 0 && queryText.trim() && !chatPanel.hasAnalysisKeyword(queryText)) {
    ElMessage.info('我是股票分析助手，主要用于对选定股票进行深度分析。如需分析，请在问题中包含分析相关内容，或清空输入框后点击"开始分析"。')
    return
  }

  activePanel.value = 'chat'
  analyzing.value = true
  chatPanel.startSSEAnalysis({
    cleanedQuery: cleanedQuery || '请分析这只股票的投资价值',
    targetRoles,
    analyzingRef: analyzing
  })
}

const startAnalysis = () => triggerAnalysis(null)
const handleAnalysisStart = ({ userQuery: query }) => triggerAnalysis(query)

const openAlertCenter = () => {
  if (!selectedStock.value) {
    ElMessage.warning('请先选择一只股票')
    return
  }
  router.push({ name: 'Alerts', query: buildAlertQuery(selectedStock.value) })
}

const openResearchWorkbench = () => {
  if (!selectedStock.value) {
    ElMessage.warning('请先选择一只股票')
    return
  }
  focusMode.value = false
  activePanel.value = 'data'
}

const startAnalysisFromWorkbench = () => {
  activePanel.value = 'chat'
  startAnalysis()
}

const openAnalysisReview = () => {
  if (!selectedStock.value?.stockCode) return
  router.push({
    name: 'AnalysisReviewDetail',
    params: { stockCode: selectedStock.value.stockCode }
  })
}

onBeforeRouteUpdate(to => {
  const code = Array.isArray(to.query.stockCode) ? to.query.stockCode[0] : to.query.stockCode
  if (!code || code === selectedStock.value?.stockCode) return
  if (analyzing.value || chatPanelRef.value?.isSessionBusy) {
    ElMessage.info('当前研究进行中，完成后可切换股票')
    return false
  }
  void selectStock({ stockCode: code, stockName: typeof to.query.stockName === 'string' ? to.query.stockName : '', fromWatchlist: false })
})

onMounted(async () => {
  layoutObserver = new ResizeObserver(([entry]) => { contentWidth.value = entry.contentRect.width })
  layoutObserver.observe(pageRef.value)
  try {
    const strategyRes = await strategyApi.list()
    if (strategyRes.data) {
      strategies.value = strategyRes.data
      if (strategies.value.length > 0) {
        selectedStrategyId.value = strategies.value[0].id
      }
    }
  } catch (e) {
    console.error('加载策略失败', e)
  }

  quotePoller.start()

  const queryStockCode = Array.isArray(route.query.stockCode)
    ? route.query.stockCode[0]
    : route.query.stockCode
  if (queryStockCode) {
    await selectStock({
      stockCode: queryStockCode,
      stockName: typeof route.query.stockName === 'string' ? route.query.stockName : '',
      fromWatchlist: false
    })
  }
})

onBeforeUnmount(() => {
  layoutObserver?.disconnect()
  quoteRequestGuard.invalidate()
  quotePoller.stop()
})
</script>

<style scoped>
.analysis-page { display: flex; flex-direction: column; height: 100%; min-height: 0; gap: 10px; min-width: 0; }
.research-navigation { display:flex; align-items:center; justify-content:space-between; gap:8px; flex-shrink:0; }
.research-panels { display:flex; gap:12px; flex:1; min-height:0; min-width:0; }
.market-slot { flex:1 1 50%; min-width:0; min-height:0; display:flex; }
.chat-slot, .data-slot { flex:1 1 46%; min-width:0; min-height:0; }
.data-slot { display:flex; }
.data-slot :deep(.research-workbench) { width:100%; min-width:0; }
.layout-single .market-slot, .layout-single .chat-slot, .layout-single .data-slot { flex:1 1 100%; }
.desktop-watchlist { flex:0 0 240px; width:240px; min-width:0; }
.layout-triple:not(.focus-mode) .research-navigation > .el-button { visibility:hidden; }
.focus-mode :deep(.agent-chat > div:first-child) { max-width:800px; margin:0 auto; }
@media(max-width:768px) { .research-panels { gap:0; } .research-navigation { flex-wrap:wrap; } }
</style>
