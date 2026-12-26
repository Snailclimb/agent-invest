<template>
  <div class="overview-page">
    <PageHeader title="市场总览" subtitle="先判断市场环境，再进入个股研究。">
      <template #actions>
        <el-button :icon="Refresh" :loading="overviewRefreshing" @click="refreshOverview">刷新</el-button>
        <el-button type="primary" :icon="Search" @click="openResearch()">开始研究</el-button>
      </template>
    </PageHeader>

    <section class="market-indices" v-loading="resourceStates.indices.loading">
      <div class="section-heading">
        <h2>主要指数</h2>
        <div class="indices-meta">
          <el-tag v-if="resourceLabel(resourceStates.indices)" size="small" effect="plain" :type="resourceTagType(resourceStates.indices)">
            {{ resourceLabel(resourceStates.indices) }}
          </el-tag>
          <span>约 60 秒更新</span>
        </div>
      </div>
      <div class="index-grid">
        <button
          v-for="index in marketIndices"
          :key="index.code"
          :data-testid="`index-kline-${index.code}`"
          class="index-card"
          :class="[index.available ? priceTone(index.changePercent) : '', { unavailable: !index.available }]"
          type="button"
          @click="openIndexKLine(index)"
        >
          <div class="index-name-row">
            <strong>{{ index.name }}</strong>
            <span>{{ index.code.slice(2) }}</span>
          </div>
          <template v-if="index.available">
            <div class="index-price num">{{ formatIndexPrice(index.price) }}</div>
            <div class="index-change num">{{ formatChange(index.changePercent) }}</div>
          </template>
          <div v-else class="index-unavailable">暂无数据</div>
        </button>
      </div>
    </section>

    <IndexKLineDialog
      v-if="selectedIndex"
      :model-value="indexKLineVisible"
      :index="selectedIndex"
      @update:model-value="indexKLineVisible = $event"
    />

    <MarketSentimentCard
      :snapshot="marketSentiment"
      :loading="sentimentLoading"
      @refresh="refreshSentiment"
    />

    <section class="overview-content-grid">
      <section
        class="watchlist-summary overview-section"
        :class="overviewSectionClass('watchlist')"
        v-loading="resourceStates.watchlist.loading"
      >
        <div class="section-heading">
          <div>
            <h2>今日关注</h2>
          </div>
          <el-tag v-if="resourceLabel(resourceStates.watchlist)" size="small" effect="plain" :type="resourceTagType(resourceStates.watchlist)">
            {{ resourceLabel(resourceStates.watchlist) }}
          </el-tag>
          <el-button link type="primary" @click="openResearch()">查看自选</el-button>
        </div>
        <div class="summary-stats">
          <div><strong class="num">{{ watchlistSummary.total }}</strong><span>自选</span></div>
          <div class="up"><strong class="num">{{ watchlistSummary.up }}</strong><span>上涨</span></div>
          <div class="down"><strong class="num">{{ watchlistSummary.down }}</strong><span>下跌</span></div>
          <div><strong class="num">{{ watchlistSummary.flat }}</strong><span>平盘</span></div>
        </div>
        <div v-if="watchlistSummary.movers.length" class="mover-list">
          <button
            v-for="stock in watchlistSummary.movers.slice(0, 3)"
            :key="stock.stockCode"
            class="mover-item"
            type="button"
            @click="openResearch(stock)"
          >
            <span class="mover-name">{{ stock.stockName }}</span>
            <span class="mover-code">{{ stock.stockCode }}</span>
            <span class="mover-change" :class="priceTone(stock.changePercent)">{{ formatChange(stock.changePercent) }}</span>
          </button>
        </div>
        <ListEmpty v-else :icon="Star" description="添加自选股后将在这里显示异动" />
      </section>

      <section
        class="overview-section"
        :class="overviewSectionClass('news')"
        v-loading="resourceStates.news.loading"
      >
        <div class="section-heading">
          <div>
            <h2>市场热点</h2>
          </div>
          <el-tag v-if="resourceLabel(resourceStates.news)" size="small" effect="plain" :type="resourceTagType(resourceStates.news)">{{ resourceLabel(resourceStates.news) }}</el-tag>
          <el-button link type="primary" @click="router.push('/news')">查看市场动态</el-button>
        </div>
        <div v-if="hotNews.length" class="timeline-list">
          <button
            v-for="item in hotNews"
            :key="`${item.boardName}-${item.title}`"
            class="timeline-item news-item"
            type="button"
            @click="router.push('/news')"
          >
            <span class="news-source">{{ item.boardName }}</span>
            <span class="timeline-main">
              <strong>{{ item.title }}</strong>
              <small>{{ item.subtitle || '市场实时更新' }}</small>
            </span>
            <time>{{ item.time || '' }}</time>
          </button>
        </div>
        <ListEmpty v-else :icon="Document" description="暂无热点数据" />
      </section>

      <section
        class="overview-section"
        :class="overviewSectionClass('alerts')"
        v-loading="resourceStates.alerts.loading"
      >
        <div class="section-heading">
          <div>
            <h2>最新预警</h2>
          </div>
          <el-tag v-if="resourceLabel(resourceStates.alerts)" size="small" effect="plain" :type="resourceTagType(resourceStates.alerts)">{{ resourceLabel(resourceStates.alerts) }}</el-tag>
          <el-button link type="primary" @click="router.push('/alerts')">进入预警中心</el-button>
        </div>
        <div v-if="alertEvents.length" class="timeline-list">
          <button
            v-for="event in alertEvents"
            :key="event.id"
            class="timeline-item"
            type="button"
            @click="router.push('/alerts')"
          >
            <span class="event-dot" :class="eventTone(event.severity)"></span>
            <span class="timeline-main">
              <strong>{{ event.title || event.stockName || event.stockCode || '市场预警' }}</strong>
              <small>{{ event.message || event.ruleType || '查看预警详情' }}</small>
            </span>
            <time>{{ formatDateTime(event.createdAt) }}</time>
          </button>
        </div>
        <ListEmpty v-else :icon="Bell" description="暂无待关注预警" />
      </section>

      <section
        class="overview-section"
        :class="overviewSectionClass('analyses')"
        v-loading="resourceStates.analyses.loading"
      >
        <div class="section-heading">
          <div>
            <h2>最近分析</h2>
          </div>
          <el-tag v-if="resourceLabel(resourceStates.analyses)" size="small" effect="plain" :type="resourceTagType(resourceStates.analyses)">{{ resourceLabel(resourceStates.analyses) }}</el-tag>
          <el-button link type="primary" @click="router.push('/history')">全部记录</el-button>
        </div>
        <div v-if="recentAnalyses.length" class="timeline-list">
          <button
            v-for="analysis in recentAnalyses"
            :key="analysis.sessionId || analysis.id"
            class="timeline-item"
            type="button"
            @click="openResearch(analysis)"
          >
            <span class="analysis-icon"><el-icon><TrendCharts /></el-icon></span>
            <span class="timeline-main">
              <strong>{{ analysis.stockName || analysis.stockCode || '个股分析' }}</strong>
              <small>{{ analysis.userQuery || statusLabel(analysis.sessionStatus || analysis.status) }}</small>
            </span>
            <time>{{ formatDateTime(analysis.updatedAt || analysis.createdAt) }}</time>
          </button>
        </div>
        <ListEmpty v-else :icon="TrendCharts" description="完成一次个股研究后会出现在这里" />
      </section>
    </section>
  </div>
</template>

<script setup>
import { createMarketQuotePoller } from '@/utils/marketQuotePoller'
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Bell, Document, Refresh, Search, Star, TrendCharts } from '@element-plus/icons-vue'
import { alertApi } from '@/api/alert'
import { analysisApi } from '@/api/analysis'
import { marketApi } from '@/api/market'
import { watchlistApi } from '@/api/watchlist'
import MarketSentimentCard from '@/components/MarketSentimentCard.vue'
import PageHeader from '@/components/PageHeader.vue'
import ListEmpty from '@/components/ListEmpty.vue'
import { formatChange } from '@/utils/format'
import {
  buildWatchlistSummary,
  MARKET_INDICES,
  mergeWatchlistQuotes,
  normalizeMarketIndices,
  normalizeOverviewNews,
  normalizeOverviewSentiment,
  overviewSectionClass
} from '@/utils/marketOverview'
import { buildQuoteSWRKey, getSWRValue, revalidateSWR } from '@/utils/passiveSWR'

// 异步加载 K 线弹窗，避免把 lightweight-charts 相关代码计入市场总览首屏包
const IndexKLineDialog = defineAsyncComponent(() => import('@/components/IndexKLineDialog.vue'))

const router = useRouter()
const route = useRoute()
const METADATA_TTL = 30_000
const QUOTE_TTL = 10_000
const INDEX_QUOTE_TTL = 60_000
const overviewRefreshing = ref(false)
const sentimentLoading = ref(false)
const hotNews = ref([])
const marketSentiment = ref(null)
const marketIndices = ref(normalizeMarketIndices())
const selectedIndex = ref(null)
const indexKLineVisible = ref(false)
const watchlistStocks = ref([])
const alertEvents = ref([])
const recentAnalyses = ref([])
const resourceStates = reactive({
  status: { loading: false, refreshing: false, error: '', hasData: false },
  indices: { loading: false, refreshing: false, error: '', hasData: false },
  sentiment: { loading: false, refreshing: false, error: '', hasData: false },
  news: { loading: false, refreshing: false, error: '', hasData: false, status: '' },
  watchlist: { loading: false, refreshing: false, error: '', hasData: false },
  alerts: { loading: false, refreshing: false, error: '', hasData: false },
  analyses: { loading: false, refreshing: false, error: '', hasData: false }
})
let isMounted = true
let indexPoller = null

const watchlistSummary = computed(() => buildWatchlistSummary(watchlistStocks.value))

const loadResource = async ({ key, state, ttl = METADATA_TTL, loader, apply, force = false }) => {
  const cached = getSWRValue(key)
  state.hasData = cached !== undefined
  if (state.hasData) apply(cached)
  state.loading = cached === undefined
  state.refreshing = cached !== undefined
  state.error = ''
  try {
    const value = await revalidateSWR({ key, ttl, loader, force })
    if (isMounted) {
      apply(value)
      state.hasData = true
    }
    return value
  } catch (error) {
    if (isMounted) state.error = error?.message || '暂时无法更新'
    throw error
  } finally {
    if (isMounted) {
      state.loading = false
      state.refreshing = false
    }
  }
}

const loadStatus = (force = false) => loadResource({
  key: 'market:status', state: resourceStates.status, force,
  loader: async () => (await marketApi.getStatus()).data || {},
  // 市场状态展示已由全局顶栏接管；这里仅维持 SWR 缓存预热与资源加载态。
  apply: () => {}
})

const loadIndices = (force = false) => loadResource({
  key: buildQuoteSWRKey(MARKET_INDICES.map(index => index.code)),
  state: resourceStates.indices,
  ttl: INDEX_QUOTE_TTL,
  force,
  loader: async () => normalizeMarketIndices((await marketApi.getQuotes(MARKET_INDICES.map(index => index.code))).data || []),
  apply: data => {
    marketIndices.value = data
    resourceStates.indices.status = data.some(index => index.available) ? '' : 'UNAVAILABLE'
  }
})

const loadSentiment = async (force = false) => {
  sentimentLoading.value = force || getSWRValue('overview:market:sentiment') === undefined
  try {
    return await loadResource({
      key: 'overview:market:sentiment', state: resourceStates.sentiment, force,
      loader: async () => normalizeOverviewSentiment((await marketApi.getSentiment()).data),
      apply: data => { marketSentiment.value = data }
    })
  } catch (error) {
    const cached = getSWRValue('overview:market:sentiment')
    if (cached && isMounted) marketSentiment.value = { ...cached, status: 'STALE' }
    throw error
  } finally {
    if (isMounted) sentimentLoading.value = false
  }
}

const loadNews = (force = false) => loadResource({
  key: 'market:news:overview:4', state: resourceStates.news, force,
  loader: async () => normalizeOverviewNews((await marketApi.getNewsOverview(4)).data, 4),
  apply: snapshot => {
    hotNews.value = snapshot.items || []
    resourceStates.news.status = snapshot.status || ''
  }
})

const loadWatchlist = async (force = false) => {
  const stocks = await loadResource({
    key: 'watchlist:stocks', state: resourceStates.watchlist, force,
    loader: async () => (await watchlistApi.getAllStocks()).data || [],
    apply: data => { watchlistStocks.value = mergeWatchlistQuotes(data, []) }
  })
  const codes = stocks.map(stock => stock.stockCode || stock.code).filter(Boolean)
  if (!codes.length) return
  const quotes = await loadResource({
    key: buildQuoteSWRKey(codes), state: resourceStates.watchlist, ttl: QUOTE_TTL, force,
    loader: async () => (await marketApi.getQuotes(codes)).data || [],
    apply: data => { watchlistStocks.value = mergeWatchlistQuotes(stocks, data) }
  })
  watchlistStocks.value = mergeWatchlistQuotes(stocks, quotes)
}

const loadAlerts = (force = false) => loadResource({
  key: 'alerts:recent:3', state: resourceStates.alerts, force,
  loader: async () => (await alertApi.listRecentEvents(3)).data || [],
  apply: data => { alertEvents.value = data.list || data }
})

const loadAnalyses = (force = false) => loadResource({
  key: 'analysis:summary:3', state: resourceStates.analyses, force,
  loader: async () => (await analysisApi.listHistorySummary(3)).data || [],
  apply: data => { recentAnalyses.value = data.list || data }
})

const loadOverview = (force = false) => Promise.allSettled([
  loadStatus(force),
  loadIndices(force),
  loadSentiment(force),
  loadNews(force),
  loadWatchlist(force),
  loadAlerts(force),
  loadAnalyses(force)
])

const refreshOverview = async () => {
  overviewRefreshing.value = true
  try { await loadOverview(true) } finally { overviewRefreshing.value = false }
}

const refreshSentiment = () => loadSentiment(true).catch(() => {})

const openIndexKLine = (index) => {
  selectedIndex.value = index
  indexKLineVisible.value = true
}

const resourceLabel = state => {
  if (state.error) return state.hasData ? '旧数据' : '暂不可用'
  if (state.status === 'STALE') return '旧数据'
  if (state.status === 'UNAVAILABLE') return '暂不可用'
  if (state.refreshing) return '更新中'
  return ''
}
const resourceTagType = state => state.error ? 'warning' : 'info'

const openResearch = (stock = {}) => {
  const stockCode = stock.stockCode || stock.code
  router.push({
    name: 'StockResearch',
    query: stockCode ? { stockCode } : undefined
  })
}

const formatDateTime = (value) => {
  if (!value) return '--'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value).replace('T', ' ').slice(0, 16)
  return date.toLocaleString('zh-CN', {
    hour12: false,
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit'
  })
}

const priceTone = (value) => Number(value) > 0 ? 'up' : Number(value) < 0 ? 'down' : ''
const formatIndexPrice = (value) => {
  if (value === '' || value == null) return '--'
  const number = Number(value)
  if (!Number.isFinite(number)) return '--'
  return Number.isInteger(number) ? number.toFixed(0) : number.toFixed(2)
}
const eventTone = (severity) => severity === 'HIGH' ? 'danger' : severity === 'MEDIUM' ? 'warning' : 'info'
const statusLabel = (status) => ({ COMPLETED: '已完成', RUNNING: '运行中', FAILED: '分析失败', CANCELLED: '已取消' }[status] || '分析记录')

onMounted(() => {
  const stockCode = Array.isArray(route.query.stockCode)
    ? route.query.stockCode[0]
    : route.query.stockCode
  if (stockCode) {
    router.replace({ name: 'StockResearch', query: { stockCode } })
    return
  }
  loadOverview()
  indexPoller = createMarketQuotePoller({ refresh: () => loadIndices(true), intervalMs: INDEX_QUOTE_TTL })
  indexPoller.start()
})

onBeforeUnmount(() => {
  isMounted = false
  indexPoller?.stop()
})
</script>

<style scoped>
.overview-page { display: flex; flex-direction: column; gap: 24px; min-width: 0; }
.section-heading, .summary-stats, .timeline-item { display: flex; align-items: center; }
.market-indices { padding: 0 0 24px; border-bottom: 1px solid var(--border-primary); }
.indices-meta { display: flex; align-items: center; gap: 8px; color: var(--text-secondary); font-size: var(--fs-aux); white-space: nowrap; }
.index-grid { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: 0; }
.index-card { min-width: 0; padding: 4px 20px; border: 0; border-right: 1px solid var(--border-primary); border-radius: 0; background: var(--bg-secondary); color: inherit; cursor: pointer; font: inherit; text-align: left; transition: background-color 0.15s ease; }
.index-card:first-child { padding-left: 0; }
.index-card:last-child { border-right: 0; }
.index-card:hover { background: var(--bg-hover); }
.index-card:focus-visible { outline: 2px solid var(--primary); outline-offset: 2px; }
.index-name-row { display: flex; flex-wrap: wrap; align-items: baseline; gap: 6px; color: var(--text-primary); }
.index-name-row strong { overflow: hidden; font-size: 13px; text-overflow: ellipsis; white-space: nowrap; }
.index-name-row span { flex: 0 0 auto; color: var(--text-secondary); font-size: var(--fs-aux); font-variant-numeric: tabular-nums; }
.index-price { margin-top: 12px; color: var(--text-primary); font-size: 26px; font-weight: 500; line-height: 1; }
.index-change { margin-top: 6px; color: var(--stock-flat); font-size: 13px; }
.index-unavailable { margin-top: 14px; color: var(--text-tertiary); font-size: 12px; }

.index-card.up .index-change { color: var(--stock-up); }
.index-card.down .index-change { color: var(--stock-down); }
.index-card.unavailable { color: var(--text-secondary); }
.watchlist-summary, .overview-section { padding: 0; min-width: 0; }
.section-heading { justify-content: space-between; gap: 12px; margin-bottom: 20px; }
.section-heading h2 { margin-top: 0; color: var(--text-primary); font-size: var(--fs-section-title); font-weight: 600; }
.summary-stats { justify-content: space-between; gap: 8px; padding-bottom: 12px; border-bottom: 1px solid var(--border-secondary); }
.summary-stats div { display: flex; flex: 1; flex-direction: column; gap: 2px; }
.summary-stats strong { color: var(--text-primary); font-size: 24px; font-weight: 500; }
.summary-stats span { color: var(--text-secondary); font-size: var(--fs-aux); }
.summary-stats .up strong, .mover-change.up { color: var(--stock-up); }
.summary-stats .down strong, .mover-change.down { color: var(--stock-down); }
.mover-list { display: flex; flex-direction: column; margin-top: 4px; }
.mover-item { display: grid; grid-template-columns: minmax(0, 1fr) auto auto; align-items: center; gap: 8px; width: 100%; padding: 10px 0; border: 0; border-bottom: 1px solid var(--border-secondary); background: transparent; color: var(--text-primary); cursor: pointer; text-align: left; }
.mover-item:last-child { border-bottom: 0; }
.mover-item:hover { color: var(--primary); }
.mover-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 14px; font-weight: 500; }
.mover-code, .timeline-item time { color: var(--text-secondary); font-size: var(--fs-aux); font-variant-numeric: tabular-nums; }
.mover-change { min-width: 56px; color: var(--stock-flat); font-size: 14px; font-variant-numeric: tabular-nums; text-align: right; }
.overview-content-grid {
  display: grid;
  grid-template-areas:
    'watchlist news'
    'alerts analyses';
  grid-template-columns: minmax(0, 0.95fr) minmax(0, 1.05fr);
  gap: 32px;
  align-items: start;
}
.overview-section--watchlist { grid-area: watchlist; }
.overview-section--news { grid-area: news; }
.overview-section--alerts { grid-area: alerts; padding-top: 24px; border-top: 1px solid var(--border-primary); }
.overview-section--analyses { grid-area: analyses; padding-top: 24px; border-top: 1px solid var(--border-primary); }
.timeline-list { display: flex; flex-direction: column; }
.timeline-item { gap: 10px; width: 100%; min-height: 56px; padding: 8px 0; border: 0; border-bottom: 1px solid var(--border-secondary); background: transparent; color: var(--text-primary); cursor: pointer; text-align: left; }
.timeline-item:last-child { border-bottom: 0; }
.timeline-item:hover strong { color: var(--primary); }
.timeline-main { display: flex; flex: 1; flex-direction: column; min-width: 0; gap: 3px; }
.timeline-main strong, .timeline-main small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.timeline-main strong { font-size: 14px; font-weight: 500; }
.timeline-main small { color: var(--text-secondary); font-size: var(--fs-aux); }
.event-dot { width: 8px; height: 8px; border-radius: 50%; background: var(--info); }
.event-dot.warning { background: var(--warning); }
.event-dot.danger { background: var(--danger); }
.news-source { flex: 0 0 auto; max-width: 76px; overflow: hidden; color: var(--text-secondary); font-size: var(--fs-aux); text-overflow: ellipsis; white-space: nowrap; }
.analysis-icon { display: flex; align-items: center; justify-content: center; width: 18px; height: 18px; color: var(--text-secondary); }
@media (min-width: 481px) and (max-width: 1180px) { .index-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); row-gap: 16px; } .index-card:nth-child(3n) { border-right: 0; } .index-card:nth-child(3n + 1) { padding-left: 0; } }
@media (max-width: 768px) {
  .overview-content-grid {
    grid-template-areas:
      'watchlist'
      'news'
      'alerts'
      'analyses';
    grid-template-columns: minmax(0, 1fr);
  }
}
@media (max-width: 480px) { .market-indices { padding: 0 0 20px; } .overview-section { padding: 0; } .overview-section + .overview-section { border-top: 1px solid var(--border-primary); padding-top: 20px; } .index-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px 0; } .index-card { padding: 8px 12px; } .index-card:nth-child(2n + 1) { padding-left: 0; } .index-card:nth-child(2n) { border-right: 0; } .index-price { font-size: 22px; } .summary-stats strong { font-size: 20px; } .news-source { display: none; } }
</style>
