<template>
  <div class="page-container">
    <PageHeader
      :title="stockCode + ' ' + (reviewData?.stockName || '') + ' 分析复盘'"
    >
      <template #actions>
        <el-button @click="$router.push('/history')">返回分析记录</el-button>
      </template>
    </PageHeader>
    <!-- 过滤区 -->
    <el-card class="filter-card">
      <div class="filter-row">
        <el-space wrap>
          <el-date-picker
            v-model="filters.dateRange"
            type="daterange"
            range-separator="至"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            style="width: 240px"
            clearable
            value-format="YYYY-MM-DD"
            @change="loadData"
          />
          <el-select v-model="filters.stance" placeholder="观点" style="width: 100px" clearable @change="loadData">
            <el-option label="看多" value="BULLISH" />
            <el-option label="看空" value="BEARISH" />
            <el-option label="中性" value="NEUTRAL" />
          </el-select>
          <el-select v-model="filters.verificationStatus" placeholder="验证状态" style="width: 110px" clearable @change="loadData">
            <el-option label="待验证" value="PENDING" />
            <el-option label="已验证" value="VERIFIED" />
            <el-option label="数据不足" value="SKIPPED" />
            <el-option label="验证异常" value="FAILED" />
          </el-select>
        </el-space>
      </div>
    </el-card>

    <!-- 概览指标 -->
    <div v-if="reviewData" class="summary-cards">
      <div class="summary-card">
        <div class="summary-value">{{ summary.analysisCount }}</div>
        <div class="summary-label">分析次数</div>
      </div>
      <div class="summary-card">
        <div class="summary-value">{{ summary.verifiedCount }}</div>
        <div class="summary-label">已验证</div>
      </div>
      <div class="summary-card">
        <div class="summary-value">{{ formatRate(summary.directionHitRate, summary.verifiedCount > 0) }}</div>
        <div class="summary-label">方向命中率</div>
      </div>
      <div class="summary-card">
        <div class="summary-value" :class="returnClass(summary.avgReturnPct)">{{ formatPct(summary.avgReturnPct) }}</div>
        <div class="summary-label">平均收益率</div>
      </div>
      <div class="summary-card">
        <div class="summary-value">{{ formatScore(summary.avgScore, summary.verifiedCount > 0) }}</div>
        <div class="summary-label">平均评分</div>
      </div>
      <div class="summary-card">
        <div class="summary-value">
          <span v-if="summary.latestStance" :class="stanceClass(summary.latestStance)">
            {{ stanceLabel(summary.latestStance) }}
          </span>
          <span v-else>-</span>
        </div>
        <div class="summary-label">最新观点</div>
      </div>
      <el-tag v-if="summary.sampleWarning && summary.verifiedCount > 0" type="warning" size="small" class="sample-tag">
        样本较少
      </el-tag>
    </div>

    <el-alert
      v-if="summary.excessReturnSummary"
      title="严格超额收益统计"
      type="info"
      :closable="false"
      style="margin-bottom: 16px"
    >
      平均值 {{ formatPct(summary.excessReturnSummary.avgExcessReturnPct) }}；
      可比样本 {{ summary.excessReturnSummary.comparableCount }} 条，
      排除 {{ summary.excessReturnSummary.excludedCount }} 条
      （含口径未知的旧记录 {{ summary.excessReturnSummary.legacyCount }} 条）。缺值不按零计入。
    </el-alert>

    <!-- 空状态 -->
    <el-card v-if="!loading && reviewData && reviewData.events?.length === 0">
      <el-empty description="暂无可复盘分析记录" :image-size="80" />
    </el-card>

    <!-- 加载中 -->
    <el-card v-if="loading" v-loading="true" style="min-height: 200px" />

    <!-- K 线 + 分析标记 -->
    <el-card v-if="reviewData" class="chart-card">
      <template #header><span>价格走势与分析标记</span></template>
      <AnalysisReviewChart
        :kline-data="reviewData.kline || []"
        :events="reviewData.events || []"
        :loading="loading"
        @select-event="onSelectEvent"
      />
    </el-card>

    <!-- 分布条 -->
    <el-card v-if="reviewData?.distributions" class="dist-card">
      <template #header><span>结果分布</span></template>
      <div class="dist-row">
        <div class="dist-item">
          <div class="dist-label">观点分布</div>
          <div class="dist-bar">
            <div v-for="(count, key) in reviewData.distributions.stance" :key="key"
                 class="dist-segment" :class="'seg-' + key.toLowerCase()"
                 :style="{ width: distPct(count, reviewData.distributions.stance) }">
              <span v-if="count > 0" class="dist-seg-text">{{ distStanceLabel(key) }} {{ count }}</span>
            </div>
          </div>
        </div>
        <div class="dist-item">
          <div class="dist-label">验证状态</div>
          <div class="dist-bar">
            <div v-for="(count, key) in reviewData.distributions.status" :key="key"
                 class="dist-segment" :class="'seg-status-' + key.toLowerCase()"
                 :style="{ width: distPct(count, reviewData.distributions.status) }">
              <span v-if="count > 0" class="dist-seg-text">{{ distStatusLabel(key) }} {{ count }}</span>
            </div>
          </div>
        </div>
        <div class="dist-item">
          <div class="dist-label">方向命中</div>
          <div class="dist-bar">
            <div class="dist-segment seg-hit" :style="{ width: distPct(reviewData.distributions.hit?.HIT || 0, reviewData.distributions.hit) }">
              <span v-if="(reviewData.distributions.hit?.HIT || 0) > 0" class="dist-seg-text">命中 {{ reviewData.distributions.hit?.HIT || 0 }}</span>
            </div>
            <div class="dist-segment seg-miss" :style="{ width: distPct(reviewData.distributions.hit?.MISS || 0, reviewData.distributions.hit) }">
              <span v-if="(reviewData.distributions.hit?.MISS || 0) > 0" class="dist-seg-text">未中 {{ reviewData.distributions.hit?.MISS || 0 }}</span>
            </div>
          </div>
        </div>
      </div>
    </el-card>

    <el-card v-if="reviewData?.strategySummaries?.length || reviewData?.analysisModeSummaries?.length" class="performance-card">
      <template #header><span>策略与模式表现</span></template>
      <div class="performance-grid">
        <div v-if="reviewData?.strategySummaries?.length" class="performance-section">
          <div class="section-title">策略表现</div>
          <el-table :data="reviewData.strategySummaries" size="small" border>
            <el-table-column prop="label" label="策略" min-width="120" />
            <el-table-column prop="analysisCount" label="样本" width="70" align="center" />
            <el-table-column prop="verifiedCount" label="已验证" width="80" align="center" />
            <el-table-column label="命中率" width="90" align="right">
              <template #default="{ row }">{{ formatRate(row.directionHitRate, row.verifiedCount > 0) }}</template>
            </el-table-column>
            <el-table-column label="平均收益" width="100" align="right">
              <template #default="{ row }">
                <span :class="returnClass(row.avgReturnPct)">{{ formatPct(row.avgReturnPct) }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="avgScore" label="评分" width="80" align="right" />
          </el-table>
        </div>

        <div v-if="reviewData?.analysisModeSummaries?.length" class="performance-section">
          <div class="section-title">分析模式</div>
          <el-table :data="reviewData.analysisModeSummaries" size="small" border>
            <el-table-column prop="label" label="模式" min-width="120" />
            <el-table-column prop="analysisCount" label="样本" width="70" align="center" />
            <el-table-column prop="verifiedCount" label="已验证" width="80" align="center" />
            <el-table-column label="命中率" width="90" align="right">
              <template #default="{ row }">{{ formatRate(row.directionHitRate, row.verifiedCount > 0) }}</template>
            </el-table-column>
            <el-table-column label="平均收益" width="100" align="right">
              <template #default="{ row }">
                <span :class="returnClass(row.avgReturnPct)">{{ formatPct(row.avgReturnPct) }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="avgScore" label="评分" width="80" align="right" />
          </el-table>
        </div>
      </div>
    </el-card>

    <el-card v-if="reviewData?.debateSummaries?.length" class="performance-card">
      <template #header><span>辩手归因表现</span></template>
      <el-table :data="reviewData.debateSummaries" size="small" border>
        <el-table-column prop="debaterId" label="辩手" min-width="110" />
        <el-table-column prop="providerLabel" label="展示名" min-width="110" show-overflow-tooltip />
        <el-table-column prop="providerId" label="Provider" min-width="110" show-overflow-tooltip />
        <el-table-column prop="modelName" label="模型名称" min-width="140" show-overflow-tooltip />
        <el-table-column prop="analysisCount" label="样本" width="70" align="center" />
        <el-table-column prop="verifiedCount" label="已验证" width="80" align="center" />
        <el-table-column prop="adoptedCount" label="采纳" width="70" align="center" />
        <el-table-column prop="rejectedCount" label="驳回" width="70" align="center" />
        <el-table-column label="命中率" width="90" align="right">
          <template #default="{ row }">{{ formatRate(row.directionHitRate, row.verifiedCount > 0) }}</template>
        </el-table-column>
        <el-table-column label="平均收益" width="100" align="right">
          <template #default="{ row }">
            <span :class="returnClass(row.avgReturnPct)">{{ formatPct(row.avgReturnPct) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="avgScore" label="评分" width="80" align="right" />
        <el-table-column label="提示" width="90" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.sampleWarning" type="warning" size="small">样本少</el-tag>
            <span v-else>-</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 观点时间线 -->
    <el-card v-if="reviewData?.events?.length" class="timeline-card">
      <template #header><span>观点变化时间线</span></template>
      <AnalysisReviewTimeline
        :events="reviewData.events || []"
        :selected-session-id="selectedSessionId"
        @select-event="onSelectEvent"
      />
    </el-card>

    <!-- 详情抽屉 -->
    <AnalysisReviewDrawer v-model="drawerVisible" :event="selectedEvent" />
  </div>
</template>

<script setup>
import { onBeforeUnmount, watch, reactive, ref, computed } from 'vue'
import { useRoute } from 'vue-router'
import { analysisApi } from '@/api/analysis'
import PageHeader from '@/components/PageHeader.vue'
import AnalysisReviewChart from '@/components/AnalysisReviewChart.vue'
import AnalysisReviewTimeline from '@/components/AnalysisReviewTimeline.vue'
import AnalysisReviewDrawer from '@/components/AnalysisReviewDrawer.vue'
import { formatRate, formatScore, stanceClass } from '@/utils/analysisReviewPresentation'
import { createLatestRequestGuard } from '@/utils/latestRequestGuard'

const route = useRoute()
const stockCode = computed(() => route.params.stockCode || '')
const loading = ref(false)
const reviewData = ref(null)
const selectedEvent = ref(null)
const selectedSessionId = ref(null)
const drawerVisible = ref(false)
const requestGuard = createLatestRequestGuard()

const filters = reactive({
  dateRange: null,
  stance: '',
  verificationStatus: ''
})

const summary = computed(() => reviewData.value?.summary || {
  analysisCount: 0, verifiedCount: 0, pendingCount: 0,
  directionHitRate: 0, targetHitRate: 0, avgReturnPct: 0, avgScore: 0,
  sampleWarning: true
})

const STANCE_LABEL = { BULLISH: '看多', BEARISH: '看空', NEUTRAL: '中性' }
const VERIFY_LABEL = { PENDING: '待验证', VERIFIED: '已验证', SKIPPED: '数据不足', FAILED: '验证异常' }

const stanceLabel = (s) => STANCE_LABEL[s] || s || '-'
const verifyStatusLabel = (s) => VERIFY_LABEL[s] || '-'
const verifyStatusType = (s) => {
  if (s === 'VERIFIED') return 'success'
  if (s === 'PENDING') return 'warning'
  if (s === 'FAILED') return 'danger'
  return 'info'
}
const returnClass = (v) => Number(v) > 0 ? 'text-danger' : Number(v) < 0 ? 'text-success' : 'text-muted'
const formatPct = (v) => v == null ? '-' : (Number(v) > 0 ? '+' : '') + Number(v).toFixed(2) + '%'

const distPct = (count, dist) => {
  const total = Object.values(dist || {}).reduce((a, b) => a + b, 0)
  return total === 0 ? '0%' : (count / total * 100) + '%'
}
const distStanceLabel = (k) => ({ BULLISH: '看多', BEARISH: '看空', NEUTRAL: '中性' }[k] || k)
const distStatusLabel = (k) => ({ PENDING: '待验证', VERIFIED: '已验证', SKIPPED: '数据不足', FAILED: '验证异常' }[k] || k)

const onSelectEvent = (event) => {
  selectedEvent.value = event
  selectedSessionId.value = event?.sessionId || null
  drawerVisible.value = true
}

const loadData = async () => {
  const request = requestGuard.issue()
  if (!stockCode.value) {
    loading.value = false
    return
  }
  loading.value = true
  try {
    const params = { klineDays: 240 }
    if (filters.dateRange?.length === 2) {
      params.startTime = filters.dateRange[0]
      params.endTime = filters.dateRange[1]
    }
    if (filters.stance) params.stance = filters.stance
    if (filters.verificationStatus) params.verificationStatus = filters.verificationStatus

    const res = await analysisApi.getReview(stockCode.value, params)
    if (!requestGuard.isCurrent(request)) return
    reviewData.value = res.data
  } catch (e) {
    if (!requestGuard.isCurrent(request)) return
    console.error('load review failed', e)
    reviewData.value = null
  } finally {
    if (requestGuard.isCurrent(request)) loading.value = false
  }
}

watch(stockCode, () => {
  reviewData.value = null
  drawerVisible.value = false
  selectedEvent.value = null
  selectedSessionId.value = null
  loadData()
}, { immediate: true })

onBeforeUnmount(() => requestGuard.invalidate())
</script>

<style scoped>
.filter-card { margin-bottom: 12px; }
.filter-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}
.filter-left {
  display: flex;
  align-items: center;
  gap: 12px;
}

.summary-cards {
  display: flex;
  gap: 12px;
  margin-bottom: 12px;
  flex-wrap: wrap;
  align-items: center;
}
.summary-card {
  background: var(--glass-bg);
  border: 1px solid var(--glass-border);
  border-radius: 10px;
  padding: 10px 16px;
  text-align: center;
  min-width: 90px;
  box-shadow: var(--glass-shadow);
}
.summary-value {
  font-size: 18px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.summary-label {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-top: 4px;
}
.sample-tag {
  align-self: center;
}

.events-card { margin-bottom: 12px; }
.chart-card { margin-bottom: 12px; }
.timeline-card { margin-bottom: 12px; }
.dist-card { margin-bottom: 12px; }
.performance-card { margin-bottom: 12px; }
.performance-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
  gap: 12px;
}
.section-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-primary);
  margin-bottom: 8px;
}

.dist-row { display: flex; flex-direction: column; gap: 12px; }
.dist-item { }
.dist-label { font-size: 12px; color: var(--el-text-color-secondary); margin-bottom: 4px; }
.dist-bar {
  display: flex;
  height: 24px;
  border-radius: 4px;
  overflow: hidden;
  background: var(--el-fill-color-lighter);
}
.dist-segment {
  display: flex;
  align-items: center;
  justify-content: center;
  min-width: 0;
  transition: width 0.3s;
}
.dist-seg-text { font-size: 11px; color: #fff; white-space: nowrap; padding: 0 4px; }
.seg-bullish { background: #f56c6c; }
.seg-bearish { background: #05b195; }
.seg-neutral { background: #909399; }
.seg-status-verified { background: #67c23a; }
.seg-status-pending { background: #e6a23c; }
.seg-status-skipped { background: #909399; }
.seg-status-failed { background: #f56c6c; }
.seg-hit { background: #67c23a; }
.seg-miss { background: #f56c6c; }

.text-danger { color: #f56c6c; }
.text-success { color: #67c23a; }
.text-muted { color: #909399; }
.summary-card { padding:12px; }
</style>
