<template>
  <div class="portfolio-page">
    <PageHeader title="持仓看板" subtitle="基于自选股成本价与实时行情的只读收益总览，不涉及任何交易。">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="loadOverview">刷新</el-button>
      </template>
    </PageHeader>

    <el-alert
      v-if="loadState === 'error'"
      class="status-alert"
      type="error"
      :closable="false"
      show-icon
      :title="contentState === 'stale' ? '刷新失败，当前展示上次成功加载的数据' : '持仓总览加载失败'"
      :description="loadError"
    />

    <el-alert
      v-if="quoteCoverage.incomplete"
      class="status-alert"
      type="warning"
      :closable="false"
      show-icon
      title="部分持仓行情不可用"
      :description="`已获取 ${quoteCoverage.available}/${quoteCoverage.total} 笔持仓行情。组合汇总、集中度和收益贡献仅统计行情可用持仓，未计入成本已单独披露。`"
    />

    <el-alert
      v-else-if="todayProfitCoverage.incomplete"
      class="status-alert"
      type="warning"
      :closable="false"
      show-icon
      title="部分昨收数据不可用"
      :description="`已计算 ${todayProfitCoverage.available}/${todayProfitCoverage.total} 笔持仓的今日盈亏，组合今日盈亏暂不汇总。`"
    />

    <el-alert
      v-if="riskDataQuality.incomplete"
      class="status-alert"
      type="warning"
      :closable="false"
      show-icon
      :title="riskDataQuality.title"
    >
      <p>{{ riskDataQuality.description }}</p>
      <div class="risk-alert-actions">
        <el-button link type="primary" @click="showRiskDetails">查看数据状态</el-button>
        <el-button link type="primary" :loading="loading" @click="loadOverview">重新获取</el-button>
      </div>
    </el-alert>

    <section class="overview-cards glass-card" v-loading="loading">
      <div class="stat-card">
        <span class="stat-label">总市值</span>
        <strong class="stat-value num">{{ formatMoney(overview.totalMarketValue) }}</strong>
      </div>
      <div class="stat-card">
        <span class="stat-label">总成本</span>
        <strong class="stat-value num">{{ formatMoney(overview.totalCost) }}</strong>
        <span v-if="hasUnavailableCost" class="stat-note">
          另有 {{ formatMoney(overview.unavailableCost) }} 行情不可用未计入
        </span>
      </div>
      <div class="stat-card">
        <span class="stat-label">浮动盈亏</span>
        <strong class="stat-value num" :class="priceTone(overview.floatingProfit)">
          {{ formatMoney(overview.floatingProfit, true) }}
        </strong>
      </div>
      <div class="stat-card">
        <span class="stat-label">浮盈亏率</span>
        <strong class="stat-value num" :class="priceTone(overview.floatingProfitRate)">
          {{ formatChange(overview.floatingProfitRate) }}
        </strong>
      </div>
      <div class="stat-card">
        <span class="stat-label">今日盈亏</span>
        <strong class="stat-value num" :class="priceTone(overview.todayProfit)">
          {{ formatMoney(overview.todayProfit, true) }}
        </strong>
      </div>
      <div class="stat-card">
        <span class="stat-label">最大单票仓位</span>
        <strong class="stat-value num">{{ formatRatio(overview.maxPositionRatio) }}</strong>
      </div>
    </section>

    <section class="holding-section glass-card" v-loading="loading">
      <div class="section-heading">
        <div>
          <h2>持仓明细</h2>
        </div>
        <span class="section-meta">仅统计已设置成本价和持仓量的自选股</span>
      </div>

      <div v-if="items.length" class="holding-mobile">
        <article v-for="row in items" :key="row.stockCode" class="holding-mobile-card">
          <router-link class="stock-link" :to="{ name: 'StockResearch', query: { stockCode: row.stockCode, stockName: row.stockName } }"><strong>{{ row.stockName || row.stockCode }}</strong> <small>{{ row.stockCode }}</small> · 研究</router-link>
          <div class="holding-mobile-grid">
            <div>最新价<strong>{{ row.quoteAvailable ? formatPrice(row.currentPrice) : '行情不可用' }}</strong><small v-if="row.stale">缓存行情</small></div>
            <div>持仓市值<strong>{{ formatMoney(row.marketValue) }}</strong></div>
            <div>浮动盈亏<strong :class="priceTone(row.floatingProfit)">{{ formatMoney(row.floatingProfit, true) }}</strong></div>
            <div>浮盈亏率<strong :class="priceTone(row.floatingProfitRate)">{{ formatChange(row.floatingProfitRate) }}</strong></div>
          </div>
          <details><summary>成本与持仓明细</summary><div class="holding-mobile-grid">
            <div>成本价<strong>{{ formatPrice(row.costPrice) }}</strong></div><div>持仓量<strong>{{ formatShares(row.volume) }}</strong></div>
            <div>持仓成本<strong>{{ formatMoney(row.positionCost) }}</strong></div><div>仓位占比<strong>{{ formatRatio(row.positionRatio) }}</strong></div>
            <div>今日盈亏<strong :class="priceTone(row.todayProfit)">{{ formatMoney(row.todayProfit, true) }}</strong></div>
          </div></details>
        </article>
      </div>
      <el-table v-if="items.length" :data="items" class="holding-table" :row-class-name="rowClassName">
        <el-table-column label="股票" min-width="140" fixed>
          <template #default="{ row }">
            <router-link class="stock-cell stock-link" :to="{ name: 'StockResearch', query: { stockCode: row.stockCode, stockName: row.stockName } }">
              <strong>{{ row.stockName }}</strong>
              <span>{{ row.stockCode }}</span>
            </router-link>
          </template>
        </el-table-column>
        <el-table-column label="成本价" width="100" align="right">
          <template #default="{ row }"><span class="num">{{ formatPrice(row.costPrice) }}</span></template>
        </el-table-column>
        <el-table-column label="持仓量" width="110" align="right">
          <template #default="{ row }"><span class="num">{{ formatShares(row.volume) }}</span></template>
        </el-table-column>
        <el-table-column label="最新价" width="110" align="right">
          <template #default="{ row }">
            <span v-if="row.quoteAvailable" class="num">
              {{ formatPrice(row.currentPrice) }}
              <el-tag v-if="row.stale" size="small" effect="plain" type="info" class="stale-tag">缓存</el-tag>
            </span>
            <el-tag v-else size="small" effect="plain" type="info">行情不可用</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="持仓成本" width="120" align="right">
          <template #default="{ row }"><span class="num">{{ formatMoney(row.positionCost) }}</span></template>
        </el-table-column>
        <el-table-column label="持仓市值" width="120" align="right">
          <template #default="{ row }"><span class="num">{{ formatMoney(row.marketValue) }}</span></template>
        </el-table-column>
        <el-table-column label="浮动盈亏" width="120" align="right">
          <template #default="{ row }">
            <span class="num" :class="priceTone(row.floatingProfit)">{{ formatMoney(row.floatingProfit, true) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="浮盈亏率" width="110" align="right">
          <template #default="{ row }">
            <span class="num" :class="priceTone(row.floatingProfitRate)">{{ formatChange(row.floatingProfitRate) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="今日盈亏" width="120" align="right">
          <template #default="{ row }">
            <span class="num" :class="priceTone(row.todayProfit)">{{ formatMoney(row.todayProfit, true) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="仓位占比" width="100" align="right">
          <template #default="{ row }"><span class="num">{{ formatRatio(row.positionRatio) }}</span></template>
        </el-table-column>
      </el-table>
      <ListEmpty
        v-else-if="contentState === 'empty'"
        :icon="Wallet"
        description="暂无有效持仓，在自选股中设置成本价和持仓量后即可查看收益"
      />
      <div v-else-if="contentState === 'error'" class="load-error">
        <ListEmpty :icon="Wallet" description="持仓数据加载失败，请检查网络或稍后重试" />
        <el-button type="primary" :icon="Refresh" @click="loadOverview">重新加载</el-button>
      </div>
    </section>

    <div v-if="contentState === 'content' || contentState === 'stale'" class="insight-grid">
      <section class="insight-section glass-card" v-loading="loading">
        <div class="section-heading">
          <div>
            <h2>收益贡献</h2>
          </div>
          <span class="section-meta">按浮动盈亏排序，最多展示前 5</span>
        </div>
        <div v-if="topContributions.length" class="contribution-list">
          <div v-for="(entry, index) in topContributions" :key="entry.stockCode" class="contribution-item">
            <span class="contribution-rank num">{{ index + 1 }}</span>
            <div class="contribution-stock">
              <strong>{{ entry.stockName }}</strong>
              <span>{{ entry.stockCode }}</span>
            </div>
            <div class="contribution-bar-track">
              <div
                class="contribution-bar"
                :class="priceTone(entry.floatingProfit)"
                :style="{ width: contributionBarWidth(entry.floatingProfit) }"
              />
            </div>
            <span class="contribution-profit num" :class="priceTone(entry.floatingProfit)">
              {{ formatMoney(entry.floatingProfit, true) }}
            </span>
            <span class="contribution-ratio num">{{ formatRatio(entry.contributionRatio) }}</span>
          </div>
        </div>
        <ListEmpty v-else-if="!loading" :icon="TrendCharts" description="暂无可用行情的持仓，无法计算收益贡献" />
      </section>

      <section class="insight-section glass-card" v-loading="loading">
        <div class="section-heading">
          <div>
            <h2>风险概览</h2>
          </div>
          <span class="section-meta">基于最近 60 个交易日</span>
        </div>
        <div class="risk-cards">
          <div class="stat-card">
            <span class="stat-label">风险等级</span>
            <el-tag v-if="overview.riskLevel" :type="riskLevelTagType" effect="dark" class="risk-level-tag">
              {{ riskLevelText }}
            </el-tag>
            <strong v-else class="risk-unavailable">{{ portfolioRiskUnavailableText(overview) }}</strong>
            <span v-for="reason in overview.riskLevelReasons || []" :key="reason" class="stat-note">{{ riskLevelReasonText(reason) }}</span>
          </div>
          <div class="stat-card">
            <span class="stat-label">年化波动率</span>
            <strong class="stat-value num">{{ formatRatio(overview.annualizedVolatility) }}</strong>
          </div>
          <div class="stat-card">
            <span class="stat-label">最大回撤</span>
            <strong class="stat-value num">{{ formatRatio(overview.maxDrawdown) }}</strong>
          </div>
          <div class="stat-card">
            <span class="stat-label">历史 VaR 95%</span>
            <strong class="stat-value num">{{ formatRatio(overview.var95) }}</strong>
          </div>
          <div class="stat-card">
            <span class="stat-label">HHI 集中度</span>
            <strong class="stat-value num">{{ formatHhi(overview.hhi) }}</strong>
          </div>
          <div class="stat-card">
            <span class="stat-label">前三大持仓占比</span>
            <strong class="stat-value num">{{ formatRatio(overview.top3Concentration) }}</strong>
          </div>
        </div>
        <div class="risk-footnote">
          <span v-if="riskInsufficient">历史风险指标暂不可用（需至少 21 个共同交易日的有效样本）</span>
          <span v-else>
            风险样本：{{ overview.riskTradingDays }} 个交易日
            <template v-if="overview.riskAsOf">，数据截至 {{ overview.riskAsOf }}</template>
          </span>
          <span v-if="overview.riskEligibleHoldingCount != null">
            风险覆盖：{{ overview.riskCoveredHoldingCount || 0 }}/{{ overview.riskEligibleHoldingCount || 0 }} 笔
            <template v-if="overview.riskCoverageRatio != null">（{{ formatRatio(overview.riskCoverageRatio) }}）</template>
          </span>
          <span v-if="excludedCodes.length" class="risk-warning">
            以下股票 K 线数据缺失，未参与风险计算：{{ excludedCodes.join('、') }}
          </span>
          <span v-if="staleRiskCodes.length" class="risk-warning">
            以下股票的历史风险基于上次成功数据：{{ staleRiskCodes.join('、') }}
          </span>
          <span v-if="riskDataQuality.incomplete">
            当前数据不足以支持低风险或中风险结论；已识别的高风险信号仍会提示。
          </span>
        </div>
        <details ref="riskDetailsRef" class="risk-data-details" :open="riskDetailsOpen" @toggle="riskDetailsOpen = $event.target.open">
          <summary>逐只持仓的数据状态</summary>
          <PortfolioRiskDataDetails :rows="riskDetails" />
        </details>
      </section>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { Refresh, TrendCharts, Wallet } from '@element-plus/icons-vue'
import { portfolioApi } from '@/api/portfolio'
import { formatChange, formatPrice } from '@/utils/format'
import {
  portfolioRiskDetails, portfolioRiskUnavailableText, riskLevelReasonText,
  resolvePortfolioContentState,
  summarizeQuoteCoverage,
  summarizeRiskDataQuality,
  summarizeTodayProfitCoverage
} from '@/utils/portfolioViewState'
import PageHeader from '@/components/PageHeader.vue'
import ListEmpty from '@/components/ListEmpty.vue'
import PortfolioRiskDataDetails from '@/components/PortfolioRiskDataDetails.vue'

const loading = ref(false)
const loadState = ref('idle')
const loadError = ref('')
const overview = ref({})
const items = ref([])
const contentState = computed(() => resolvePortfolioContentState(loadState.value, items.value.length))
const quoteCoverage = computed(() => summarizeQuoteCoverage(items.value))
const todayProfitCoverage = computed(() => summarizeTodayProfitCoverage(items.value))

let activeRequest = null
let disposed = false
const riskDetailsOpen = ref(false)
const riskDetailsRef = ref(null)
const riskDetails = computed(() => portfolioRiskDetails(overview.value))
const showRiskDetails = async () => {
  riskDetailsOpen.value = true
  await nextTick()
  const details = riskDetailsRef.value
  if (!details) return
  const header = details.closest('.portfolio-page')?.querySelector('.page-header')
  details.style.scrollMarginTop = `${(header?.getBoundingClientRect().height || 0) + 20}px`
  details.scrollIntoView({ block: 'start', behavior: 'auto' })
}
onBeforeUnmount(() => { disposed = true; activeRequest?.abort() })

const loadOverview = async () => {
  if (loading.value || disposed) return
  const request = new AbortController()
  activeRequest = request
  loading.value = true
  loadState.value = 'loading'
  loadError.value = ''
  try {
    const res = await portfolioApi.getOverview({ signal: request.signal })
    if (disposed || activeRequest !== request) return
    overview.value = res.data || {}
    items.value = overview.value.items || []
    loadState.value = 'success'
  } catch (error) {
    if (disposed || request.signal.aborted || activeRequest !== request) return
    loadError.value = error?.message || '加载持仓总览失败'
    loadState.value = 'error'
    ElMessage.error(loadError.value)
  } finally {
    if (activeRequest === request) { activeRequest = null; loading.value = false }
  }
}

const hasUnavailableCost = computed(() => Number(overview.value.unavailableCost) > 0)

const topContributions = computed(() => (overview.value.profitContributions || []).slice(0, 5))

const excludedCodes = computed(() => overview.value.riskExcludedStockCodes || [])
const staleRiskCodes = computed(() => overview.value.riskStaleStockCodes || [])
const riskDataQuality = computed(() =>
  summarizeRiskDataQuality(overview.value, quoteCoverage.value.incomplete))

const riskInsufficient = computed(() =>
  items.value.length > 0 && overview.value.annualizedVolatility == null)

const maxAbsContribution = computed(() => {
  const profits = topContributions.value.map(c => Math.abs(Number(c.floatingProfit) || 0))
  return Math.max(...profits, 0)
})

const contributionBarWidth = (profit) => {
  const abs = Math.abs(Number(profit) || 0)
  if (!maxAbsContribution.value || !abs) return '0%'
  return `${Math.max(4, (abs / maxAbsContribution.value) * 100).toFixed(1)}%`
}

const RISK_LEVEL_MAP = {
  LOW: { text: '低风险', type: 'success' },
  MEDIUM: { text: '中风险', type: 'warning' },
  HIGH: { text: '高风险', type: 'danger' }
}
const riskLevelText = computed(() => RISK_LEVEL_MAP[overview.value.riskLevel]?.text || '--')
const riskLevelTagType = computed(() => RISK_LEVEL_MAP[overview.value.riskLevel]?.type || 'info')

const priceTone = (value) => Number(value) > 0 ? 'up' : Number(value) < 0 ? 'down' : ''

const formatMoney = (value, signed = false) => {
  if (value === '' || value == null) return '--'
  const num = Number(value)
  if (!Number.isFinite(num)) return '--'
  const sign = signed && num > 0 ? '+' : ''
  const abs = Math.abs(num)
  if (abs >= 1e8) return `${sign}${(num / 1e8).toFixed(2)}亿`
  if (abs >= 1e4) return `${sign}${(num / 1e4).toFixed(2)}万`
  return `${sign}${num.toFixed(2)}`
}

const formatRatio = (value) => {
  if (value === '' || value == null) return '--'
  const num = Number(value)
  if (!Number.isFinite(num)) return '--'
  return `${num.toFixed(2)}%`
}

const formatHhi = (value) => {
  if (value === '' || value == null) return '--'
  const num = Number(value)
  if (!Number.isFinite(num)) return '--'
  return String(Number(num.toFixed(2)))
}

const formatShares = (value) => {
  const num = Number(value)
  if (!Number.isFinite(num)) return '--'
  return num.toLocaleString('zh-CN')
}

const rowClassName = ({ row }) => row.quoteAvailable ? '' : 'row-unavailable'

onMounted(loadOverview)
</script>

<style scoped>
.risk-alert-actions { display: flex; gap: 16px; margin-top: 8px; }
.risk-unavailable { font-size: 14px; line-height: 1.6; color: var(--text-secondary); }
.risk-data-details { margin-top: 16px; border-top: 1px solid var(--border-primary); padding-top: 12px; scroll-margin-top: 16px; }
.risk-data-details > summary { cursor: pointer; color: var(--text-primary); font-size: 13px; padding: 8px 0; }
.risk-data-details > summary:focus-visible { outline: 2px solid var(--primary); outline-offset: 3px; }

.stock-link { color: inherit; text-decoration: none; }
.stock-link:hover strong { color: var(--primary); text-decoration: underline; }
.stock-link:focus-visible { outline: 2px solid var(--primary); outline-offset: 3px; }
.portfolio-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.status-alert {
  border-radius: 10px;
}

.overview-cards {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 12px;
  padding: 16px;
}

.stat-card {
  display: flex;
  flex-direction: column;
  min-width: 0;
  gap: 6px;
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--bg-secondary, rgba(146, 179, 255, 0.05));
  border: 1px solid rgba(146, 179, 255, 0.1);
}

.stat-label {
  font-size: 12px;
  color: var(--text-secondary, #8b9cc4);
}

.stat-value {
  font-size: 20px;
  font-weight: 700;
  color: var(--text-primary, #ecf3ff);
}

.stat-note {
  font-size: 11px;
  color: var(--text-secondary, #8b9cc4);
  line-height: 1.3;
}

.stat-value.up, .num.up { color: var(--stock-up); }
.stat-value.down, .num.down { color: var(--stock-down); }

.holding-section, .insight-section {
  padding: 16px;
}

.section-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.section-kicker {
  display: block;
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.9px;
  color: rgba(146, 179, 255, 0.45);
}

.section-heading h2 {
  margin: 2px 0 0;
  font-size: 16px;
  color: var(--text-primary, #ecf3ff);
}

.section-meta {
  font-size: 12px;
  color: var(--text-secondary, #8b9cc4);
}

.stock-cell {
  display: flex;
  flex-direction: column;
  line-height: 1.3;
}

.stock-cell span {
  font-size: 12px;
  color: var(--text-secondary, #8b9cc4);
}

.stale-tag {
  margin-left: 4px;
}

.holding-table :deep(.row-unavailable) {
  opacity: 0.6;
}

.insight-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
}

.contribution-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.contribution-item {
  display: grid;
  grid-template-columns: 22px minmax(90px, 130px) 1fr auto 64px;
  align-items: center;
  gap: 10px;
}

.contribution-rank {
  font-size: 13px;
  font-weight: 700;
  color: var(--text-secondary, #8b9cc4);
  text-align: center;
}

.contribution-stock {
  display: flex;
  flex-direction: column;
  line-height: 1.25;
  min-width: 0;
}

.contribution-stock strong {
  font-size: 13px;
  color: var(--text-primary, #ecf3ff);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.contribution-stock span {
  font-size: 11px;
  color: var(--text-secondary, #8b9cc4);
}

.contribution-bar-track {
  height: 8px;
  border-radius: 4px;
  background: rgba(146, 179, 255, 0.12);
  overflow: hidden;
}

.contribution-bar {
  height: 100%;
  border-radius: 4px;
}

.contribution-bar.up { background: var(--stock-up); }
.contribution-bar.down { background: var(--stock-down); }

.contribution-profit {
  font-size: 13px;
  font-weight: 600;
}

.contribution-ratio {
  font-size: 12px;
  color: var(--text-secondary, #8b9cc4);
  text-align: right;
}

.risk-cards {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 12px;
}

.risk-level-tag {
  width: fit-content;
  font-size: 14px;
}

.risk-footnote {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-top: 12px;
  font-size: 12px;
  color: var(--text-secondary, #8b9cc4);
}

.risk-warning {
  color: var(--el-color-warning, #e6a23c);
}

.load-error {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding-bottom: 20px;
}

@media (max-width: 1440px) {
  .overview-cards {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .insight-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 768px) {
  .overview-cards {
    grid-template-columns: repeat(2, 1fr);
    padding: 12px;
  }

  .stat-value {
    font-size: 17px;
  }

  .risk-cards {
    grid-template-columns: repeat(2, 1fr);
  }

  .contribution-item {
    grid-template-columns: 18px minmax(72px, 96px) 1fr auto;
  }

  .contribution-ratio {
    display: none;
  }
}
.holding-mobile { display:none; } .holding-mobile-card { border-bottom:1px solid var(--border-primary); padding:14px 0; }
.holding-mobile-grid { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:12px; margin:12px 0; font-size:12px; color:var(--text-secondary); }
.holding-mobile-grid strong { display:block; font-size:14px; font-variant-numeric:tabular-nums; color:var(--text-primary); overflow-wrap:anywhere; }
.holding-mobile summary { cursor:pointer; color:var(--primary-text); font-size:13px; padding:8px 0; }
@media(max-width:768px) { .holding-table { display:none; } .holding-mobile { display:block; } }
.holding-mobile-grid strong.up { color:var(--stock-up); }
.holding-mobile-grid strong.down { color:var(--stock-down); }
</style>
