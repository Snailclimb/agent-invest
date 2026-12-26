<template>
  <div class="news-page">
    <PageHeader title="市场动态" subtitle="实时市场热点、情绪与公告，列表可按热门或最新排序。" />
    <div class="news-toolbar">
      <div class="toolbar-left">
        <div class="source-badge">
          <Icon icon="mdi:layers-outline" class="source-icon" :width="16" :height="16" />
          <span>多源资讯</span>
        </div>
      </div>
      <div class="toolbar-right">
        <span v-if="lastRefreshTime" class="refresh-time">{{ lastRefreshTime }}</span>
        <el-segmented v-model="activeMode" :options="modeOptions" size="small" />
        <el-button size="small" :loading="loading" @click="manualRefresh">刷新</el-button>
      </div>
    </div>

    <MarketSentimentCard
      :snapshot="marketSentiment"
      :loading="sentimentLoading"
      @refresh="loadMarketSentiment"
    />

    <ListEmpty v-if="!loading && !boards.length" :icon="Document" description="暂无热榜数据" />

    <el-select v-if="boards.length" v-model="selectedBoard" class="mobile-board-select" aria-label="资讯来源"><el-option v-for="board in boards" :key="board.boardId" :label="board.boardName" :value="board.boardId" /></el-select>
    <el-alert v-if="boardError" :title="boardError" type="error" :closable="false" />
    <div v-loading="loading" class="boards-grid">
      <div v-for="board in displayBoards" :key="board.boardId" class="board-card" :class="{ 'mobile-hidden': board.boardId !== (selectedBoard || boards[0]?.boardId) }">
        <div class="board-header">
          <div class="board-title">
            <span class="name">{{ board.boardName }}</span>
            <span class="count">{{ board.items?.length || 0 }}</span>
          </div>
          <span class="time">{{ formatBoardTime(board.updateTime) }}</span>
        </div>

        <div class="board-list">
          <ListEmpty
            v-if="!board.items?.length"
            :icon="Document"
            description="暂无数据"
          />
          <div
            v-for="(item, index) in board.items"
            :key="`${board.boardId}-${index}`"
            class="board-item"
            @click="openNewsItem(board, item)"
          >
            <span class="rank" :class="rankClass(index)">{{ index + 1 }}</span>
            <div class="item-main">
              <a v-if="newsArticleUrl(item.url)" class="title news-title" :href="newsArticleUrl(item.url)" target="_blank" rel="noopener noreferrer" @click.stop>{{ item.title || '--' }}</a>
              <button v-else type="button" class="title news-title" title="查看快讯详情" @click.stop="openNewsItem(board, item)">{{ item.title || '--' }}</button>
              <div v-if="board.boardId === 'stockrank'" class="financial-sub">
                <span class="price">{{ extractPrice(item.subtitle) }}</span>
                <span class="change" :class="getChangeClass(item.subtitle)">{{ extractChange(item.subtitle) }}</span>
              </div>
              <div v-else class="subline">
                <span v-if="newsSummary(item)" class="sub">{{ newsSummary(item) }}</span>
                <span class="item-time">{{ item.time || '' }}</span>
              </div>
            </div>
            <div class="item-right">
              <span v-if="item.heat" class="heat num">{{ formatHeat(item.heat) }}</span>
              <el-button
                size="small"
                link
                type="primary"
                :loading="analyzingKey === `${board.boardId}-${index}`"
                @click.stop="analyzeItem(board, item, index)"
              >
                解读
              </el-button>
            </div>
          </div>
        </div>
      </div>
    </div>

    <el-dialog v-model="newsDetailVisible" title="快讯详情" width="min(720px, calc(100vw - 32px))">
      <h3 class="news-detail-title">{{ selectedNews?.title || '未提供标题' }}</h3>
      <p class="news-detail-meta">{{ selectedNews?.source }} · {{ selectedNews?.time || '时间未提供' }}</p>
      <p class="news-detail-content">{{ selectedNews?.content || '该来源未提供快讯正文。' }}</p>
      <el-alert title="当前快讯未提供可用的原文链接，以上为已获取的快讯内容。" type="info" :closable="false" />
    </el-dialog>

    <el-dialog v-model="insightVisible" title="AI 快讯解读" width="min(720px, calc(100vw - 32px))" destroy-on-close>
      <div class="insight-wrap">
        <h4>{{ currentInsightTitle || '--' }}</h4>
        <div class="insight-markdown">
          <MarkdownRender :is-dark="reportDark" v-if="currentInsightText" :content="currentInsightText" mode="minimal" :final="true" :smooth-streaming="false" :fade="false" />
          <span v-else-if="analyzingKey" class="insight-empty">正在生成解读…</span><el-alert v-else-if="insightError" type="error" :title="insightError" :closable="false" /><span v-else class="insight-empty">暂无解读</span>
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { useTheme } from '@/composables/useTheme'
const { isDark: reportDark } = useTheme()
import { computed, onMounted, onBeforeUnmount, ref } from 'vue'
import { Icon } from '@iconify/vue'
import MarkdownRender from 'markstream-vue'
import { newsArticleUrl } from '@/utils/newsArticleUrl'
import { marketApi } from '@/api/market'
import MarketSentimentCard from '@/components/MarketSentimentCard.vue'
import PageHeader from '@/components/PageHeader.vue'
import ListEmpty from '@/components/ListEmpty.vue'
import { Document } from '@element-plus/icons-vue'
import { getSWRValue, revalidateSWR } from '@/utils/passiveSWR'
import 'markstream-vue/index.css'

const newsDetailVisible = ref(false)
const selectedNews = ref(null)
const selectedBoard = ref('')
const boardError = ref('')
const insightError = ref('')
const loading = ref(false)
const boards = ref([])
const marketSentiment = ref(null)
const sentimentLoading = ref(false)
const activeMode = ref('hot')
const modeOptions = [
  { label: '热门', value: 'hot' },
  { label: '最新', value: 'latest' }
]
const analyzingKey = ref('')
const insightVisible = ref(false)
const currentInsightTitle = ref('')
const currentInsightText = ref('')
const lastRefreshTime = ref('')
const PUBLIC_TTL = 30_000
const BOARD_TTL = 5 * 60_000
let autoRefreshTimer = null
let isMounted = true

const displayBoards = computed(() => {
  const list = boards.value || []
  if (activeMode.value === 'hot') {
    return list
  }
  return list.map(board => {
    const sortedItems = [...(board.items || [])].sort((a, b) => String(b.time || '').localeCompare(String(a.time || '')))
    return {
      ...board,
      items: sortedItems
    }
  })
})

const loadBoards = async (force = false) => {
  loading.value = getSWRValue('market:news:boards:12') === undefined
  try {
    const data = await revalidateSWR({
      key: 'market:news:boards:12', ttl: BOARD_TTL, force,
      loader: async () => (await marketApi.getNewsBoards(12)).data || []
    })
    if (!isMounted) return
    boards.value = data
    if (!data.some(board => board.boardId === selectedBoard.value)) selectedBoard.value = data[0]?.boardId || ''
    boardError.value = ''
    const now = new Date()
    lastRefreshTime.value = now.toLocaleTimeString('zh-CN', { hour12: false })
  } catch (error) {
    boardError.value = error?.message || '热榜加载失败，当前展示已缓存内容'
  } finally {
    loading.value = false
  }
}

const loadMarketSentiment = async (force = false) => {
  sentimentLoading.value = getSWRValue('market:sentiment') === undefined
  try {
    const data = await revalidateSWR({
      key: 'market:sentiment', ttl: PUBLIC_TTL, force,
      loader: async () => (await marketApi.getSentiment()).data || null
    })
    if (!isMounted) return
    marketSentiment.value = data
  } catch (error) {
    if (!isMounted) return
    marketSentiment.value = {
      status: 'UNAVAILABLE',
      message: error?.message || '市场情绪加载失败'
    }
  } finally {
    sentimentLoading.value = false
  }
}

const refreshPublicData = (force = false) => Promise.all([
  loadMarketSentiment(force), loadBoards(force)
])

const manualRefresh = async () => {
  await refreshPublicData(true)
}

const startAutoRefresh = () => {
  stopAutoRefresh()
  if (document.hidden) return
  autoRefreshTimer = setInterval(() => {
    if (document.hidden) return
    refreshPublicData()
  }, 5 * 60 * 1000)
}

const stopAutoRefresh = () => {
  if (!autoRefreshTimer) return
  clearInterval(autoRefreshTimer)
  autoRefreshTimer = null
}

const handleVisibilityChange = () => {
  if (document.hidden) {
    stopAutoRefresh()
    return
  }
  refreshPublicData()
  startAutoRefresh()
}

const formatHeat = (heat) => {
  const value = Number(heat)
  if (!Number.isFinite(value) || value === 0) {
    return '--'
  }
  if (value >= 10000) {
    return `${(value / 10000).toFixed(1)}w`
  }
  return String(Math.round(value))
}

const formatBoardTime = (time) => {
  if (!time) return '--'
  return String(time).replace('T', ' ').slice(0, 16)
}

const openNewsItem = (board, item) => {
  const url = newsArticleUrl(item.url)
  if (url) {
    window.open(url, '_blank', 'noopener,noreferrer')
    return
  }
  selectedNews.value = { title: item.title, content: item.subtitle, time: item.time, source: board.boardName }
  newsDetailVisible.value = true
}

const extractPrice = (subtitle) => {
  if (!subtitle) return ''
  const match = subtitle.match(/[\d.]+/)
  return match ? match[0] : ''
}

const extractChange = (subtitle) => {
  if (!subtitle) return ''
  const match = subtitle.match(/[+-]?[\d.]+%/)
  return match ? match[0] : ''
}

const getChangeClass = (subtitle) => {
  const change = extractChange(subtitle)
  if (!change) return ''
  const value = parseFloat(change)
  if (value > 0) return 'change-up'
  if (value < 0) return 'change-down'
  return 'change-flat'
}

const rankClass = (index) => {
  if (index === 0) return 'rank-1'
  if (index === 1) return 'rank-2'
  if (index === 2) return 'rank-3'
  return ''
}

const newsSummary = (item) => {
  const title = String(item.title || '').trim()
  let summary = String(item.subtitle || '').trim()
  if (summary.startsWith(`【${title}】`)) summary = summary.slice(title.length + 2).trim()
  return summary.replace(/[。！!\s]/g, '') === title.replace(/[。！!\s]/g, '') ? '' : summary
}

const analyzeItem = async (board, item, index) => {
  if (!item?.title) {
    ElMessage.warning('缺少标题，无法分析')
    return
  }
  if (analyzingKey.value) return
  currentInsightTitle.value = `${board.boardName} · ${item.title}`
  currentInsightText.value = ''
  insightError.value = ''
  insightVisible.value = true
  const key = `${board.boardId}-${index}`
  analyzingKey.value = key
  try {
    const res = await marketApi.analyzeNews(item.title, item.subtitle || '')
    if (!isMounted) return
    currentInsightTitle.value = `${board.boardName} · ${item.title}`
    currentInsightText.value = res.data || '暂无解读结果'
  } catch (error) {
    insightError.value = error?.message || 'AI 解读失败'
  } finally {
    analyzingKey.value = ''
  }
}

onMounted(async () => {
  await refreshPublicData()
  document.addEventListener('visibilitychange', handleVisibilityChange)
  startAutoRefresh()
})

onBeforeUnmount(() => {
  isMounted = false
  document.removeEventListener('visibilitychange', handleVisibilityChange)
  stopAutoRefresh()
})
</script>

<style scoped>
.news-page {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

/* ========== Toolbar ========== */
.news-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  padding: 10px 16px;
  background: var(--glass-bg);
  border: 1px solid var(--glass-border);
  border-radius: 12px;
  transition: var(--transition-theme);
}

.toolbar-left,
.toolbar-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.source-badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 10px;
  background: var(--primary-strong);
  border-radius: 12px;
  color: #fff;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.3px;
}

.source-icon {
  opacity: 0.85;
}

.market-time {
  font-size: 12px;
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
}

.refresh-time {
  font-size: 12px;
  color: var(--text-tertiary);
}

/* ========== Boards Grid ========== */
.boards-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 12px;
}

.board-card {
  background: var(--glass-bg);
  border: 1px solid var(--glass-border);
  border-radius: 12px;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  transition: var(--transition-theme), box-shadow 0.2s ease;
  box-shadow: var(--glass-shadow);
}

.board-card:hover {
  box-shadow: var(--shadow-md);
}

.board-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 12px 14px 10px;
  border-bottom: 1px solid var(--border-secondary);
  background: var(--bg-tertiary);
}

.board-title {
  display: flex;
  align-items: center;
  gap: 8px;
}

.board-title .name {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
}

.board-title .count {
  min-width: 20px;
  height: 20px;
  border-radius: 10px;
  background: var(--primary-light);
  color: var(--primary);
  font-size: 12px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-weight: 600;
}

.board-header .time {
  color: var(--text-tertiary);
  font-size: 12px;
}

/* ========== Board List ========== */
.board-list {
  flex: 1;
  overflow-y: auto;
  padding: 2px 10px;
}

.board-item {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 9px 4px;
  border-bottom: 1px solid var(--border-secondary);
  cursor: pointer;
  transition: background 0.12s ease;
  border-radius: 4px;
}

.board-item:hover {
  background: var(--bg-hover);
}

.board-item:hover .title {
  color: var(--primary);
}

.board-item:last-child {
  border-bottom: none;
}

/* ========== Rank Badge ========== */
.rank {
  width: 20px;
  height: 20px;
  line-height: 20px;
  text-align: center;
  font-size: 12px;
  color: var(--text-tertiary);
  font-weight: 600;
  flex-shrink: 0;
  border-radius: 4px;
  margin-top: 1px;
}

.rank-1 {
  background: #ff4d4f;
  color: #fff;
}

.rank-2 {
  background: #ff7a45;
  color: #fff;
}

.rank-3 {
  background: #ffc53d;
  color: #fff;
}

/* ========== Item Content ========== */
.item-main {
  flex: 1;
  min-width: 0;
}

.title {
  color: var(--text-primary);
  font-size: 13px;
  line-height: 1.5;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  transition: color 0.12s ease;
}

.news-title { width:100%; text-align:left; font-family:inherit; font-weight:inherit; padding:0; border:0; background:none; text-decoration:none; cursor:pointer; }
.news-title:focus-visible { outline:2px solid var(--primary-strong); outline-offset:2px; }
.news-detail-title { font-size:16px; line-height:1.5; margin-bottom:8px; }
.news-detail-meta { color:var(--text-secondary); font-size:12px; margin-bottom:16px; }
.news-detail-content { white-space:pre-wrap; overflow-wrap:anywhere; font-size:14px; line-height:1.7; margin-bottom:16px; }

.subline {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  margin-top: 3px;
}

.sub {
  color: var(--text-tertiary);
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.item-time {
  color: var(--text-tertiary);
  font-size: 12px;
  white-space: nowrap;
}

.item-right {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
  flex-shrink: 0;
  padding-top: 2px;
}

.heat {
  color: var(--text-tertiary);
  font-size: 12px;
  font-weight: 500;
}

/* ========== Financial Sub (人气榜) ========== */
.financial-sub {
  display: flex;
  gap: 8px;
  align-items: center;
  margin-top: 3px;
}

.financial-sub .price {
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 500;
}

.financial-sub .change {
  font-size: 12px;
  font-weight: 600;
}

.financial-sub .change-up {
  color: var(--stock-up);
}

.financial-sub .change-down {
  color: var(--stock-down);
}

.financial-sub .change-flat {
  color: var(--text-tertiary);
}

/* ========== Insight Dialog ========== */
.insight-wrap h4 {
  margin: 0 0 12px;
  color: var(--text-primary);
  font-size: 15px;
  line-height: 1.5;
}

.insight-markdown {
  color: var(--text-secondary);
  line-height: 1.8;
  font-size: 14px;
  max-height: 520px;
  overflow-y: auto;
}

.insight-empty {
  color: var(--text-tertiary);
}

.insight-markdown :deep(h1),
.insight-markdown :deep(h2),
.insight-markdown :deep(h3) {
  margin: 10px 0 8px;
  color: var(--text-primary);
}

.insight-markdown :deep(p) {
  margin: 7px 0;
}

.insight-markdown :deep(ul),
.insight-markdown :deep(ol) {
  padding-left: 20px;
  margin: 7px 0;
}

.insight-markdown :deep(strong) {
  color: var(--text-primary);
}

.insight-markdown :deep(code) {
  padding: 2px 5px;
  border-radius: 3px;
  background: var(--code-bg);
  color: var(--code-color);
  font-size: 12px;
}

.insight-markdown :deep(blockquote) {
  margin: 8px 0;
  padding: 6px 12px;
  border-left: 3px solid var(--primary);
  background: var(--primary-lighter);
  color: var(--text-secondary);
}
.mobile-board-select { display:none; }
@media(max-width:768px) { .mobile-board-select { display:block; width:100%; margin:12px 0; } .board-card.mobile-hidden { display:none; } .item-right .el-button { min-height:44px; padding:6px; } }
</style>
