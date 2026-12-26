<template>
  <div class="page-container">
    <PageHeader title="分析记录" subtitle="查看研究结果与验证记录。" />
    <el-card class="history-card">
      <template #header>
        <div class="header-row">
          <el-space class="filter-bar" wrap>
            <el-input
              v-model="filters.stockCode"
              class="stock-filter"
              placeholder="股票代码"
              clearable
              @keyup.enter="handleSearch"
              @clear="handleSearch"
            />
            <el-select
              v-model="filters.sessionStatus"
              class="status-filter"
              placeholder="状态"
              clearable
              @change="handleSearch"
            >
              <el-option label="运行中" value="RUNNING" />
              <el-option label="已完成" value="COMPLETED" />
              <el-option label="分析失败" value="FAILED" />
              <el-option label="已取消" value="CANCELLED" />
            </el-select>
            <el-date-picker
              v-model="filters.dateRange"
              class="date-filter"
              type="daterange"
              range-separator="至"
              start-placeholder="开始日期"
              end-placeholder="结束日期"
              clearable
              value-format="YYYY-MM-DD"
              @change="handleSearch"
            />
            <el-button type="primary" @click="handleSearch">查询</el-button>
            <el-button @click="resetFilters">重置</el-button>
          </el-space>
        </div>
      </template>

      <el-table ref="tableRef" v-loading="loading" class="history-table" :data="historyRows" border>
        <el-table-column label="股票" min-width="145"><template #default="{ row }"><strong>{{ row.stockName || row.stockCode }}</strong><div class="text-muted">{{ row.stockCode }}</div></template></el-table-column>
        <el-table-column prop="sessionStatus" label="状态" width="100" align="center" header-align="center">
          <template #default="{ row }">
            <el-tag :type="statusType(row.sessionStatus)" size="small">
              {{ statusLabel(row.sessionStatus) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createdAt" label="创建时间" width="150">
          <template #default="{ row }">
            {{ formatDateTime(row.createdAt) }}
          </template>
        </el-table-column>
        <el-table-column label="观点" width="80" align="center" header-align="center">
          <template #default="{ row }">
            <span v-if="row.verificationSummary?.stance" :class="stanceClass(row.verificationSummary.stance)">
              {{ stanceLabel(row.verificationSummary.stance) }}
            </span>
            <span v-else class="text-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="验证" width="80" align="center" header-align="center">
          <template #default="{ row }">
            <el-tag v-if="row.verificationSummary" :type="verifyStatusType(row.verificationSummary.verificationStatus)" size="small">
              {{ verifyStatusLabel(row.verificationSummary.verificationStatus) }}
            </el-tag>
            <span v-else class="text-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="标的区间收益" width="90" align="right" header-align="center">
          <template #default="{ row }">
            <span v-if="row.verificationSummary?.returnPct != null" :class="returnClass(row.verificationSummary.returnPct)">
              {{ formatReturn(row.verificationSummary.returnPct) }}
            </span>
            <span v-else class="text-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="评分" width="70" align="center" header-align="center">
          <template #default="{ row }">
            <span v-if="row.verificationSummary?.score != null">{{ row.verificationSummary.score }}</span>
            <span v-else class="text-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="170" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="goReview(row)">复盘</el-button>
            <CompactRowActions :primary-action="{ label: '详情', command: 'detail' }" :menu-actions="historyMenuActions(row)" @select="command => handleHistoryAction(command, row)" />
          </template>
        </el-table-column>
      </el-table>

      <div v-loading="loading" class="history-list">
        <div v-for="row in historyRows" :key="row.id" class="history-list-item">
          <div class="history-list-main">
            <div class="stock-line">
              <span class="stock-name">{{ row.stockName || '-' }}</span>
              <span class="stock-code">{{ row.stockCode || '-' }}</span>
            </div>
            <el-tag :type="statusType(row.sessionStatus)" size="small">
              {{ statusLabel(row.sessionStatus) }}
            </el-tag>
          </div>

          <div class="history-list-sub">
            <span>{{ shortSessionId(row.id) }}</span>
            <span>{{ formatDateTime(row.createdAt) }}</span>
          </div>

          <div class="summary-grid">
            <div class="summary-item">
              <span class="summary-label">观点</span>
              <span v-if="row.verificationSummary?.stance" :class="stanceClass(row.verificationSummary.stance)">
                {{ stanceLabel(row.verificationSummary.stance) }}
              </span>
              <span v-else class="text-muted">-</span>
            </div>
            <div class="summary-item">
              <span class="summary-label">验证</span>
              <el-tag
                v-if="row.verificationSummary"
                :type="verifyStatusType(row.verificationSummary.verificationStatus)"
                size="small"
              >
                {{ verifyStatusLabel(row.verificationSummary.verificationStatus) }}
              </el-tag>
              <span v-else class="text-muted">-</span>
            </div>
            <div class="summary-item">
              <span class="summary-label">收益率</span>
              <span
                v-if="row.verificationSummary?.returnPct != null"
                :class="returnClass(row.verificationSummary.returnPct)"
              >
                {{ formatReturn(row.verificationSummary.returnPct) }}
              </span>
              <span v-else class="text-muted">-</span>
            </div>
            <div class="summary-item">
              <span class="summary-label">提取</span>
              <el-tag
                v-if="row.verificationSummary?.extractionStatus"
                :type="extractionStatusType(row.verificationSummary.extractionStatus)"
                size="small"
              >
                {{ extractionStatusLabel(row.verificationSummary.extractionStatus) }}
              </el-tag>
              <span v-else class="text-muted">-</span>
            </div>

          </div>

          <div class="history-actions">
            <el-button link type="primary" @click="goReview(row)">复盘</el-button>
            <CompactRowActions :primary-action="{ label: '详情', command: 'detail' }" :menu-actions="historyMenuActions(row)" @select="command => handleHistoryAction(command, row)" />
          </div>
        </div>
        <ListEmpty v-if="!loading && historyRows.length === 0" :icon="Clock" description="暂无历史记录" />
      </div>

      <div class="scroll-status">
        <template v-if="loadingMore">
          <el-icon class="is-loading"><Loading /></el-icon> 加载中...
        </template>
        <el-button v-else-if="hasMore && !loading" text @click="loadMore">加载更多</el-button>
        <template v-else-if="historyRows.length > 0">
          已加载全部记录
        </template>
      </div>
    </el-card>

    <!-- 详情弹窗 -->
    <el-dialog
      v-model="detailVisible"
      class="history-detail-dialog"
      width="min(880px, calc(100vw - 32px))"
      title="会话详情"
      destroy-on-close
    >
      <p class="detail-overview"><strong>{{ currentRow?.stockName || currentRow?.stockCode }}</strong> · {{ statusLabel(currentRow?.sessionStatus) }} · {{ formatDateTime(currentRow?.createdAt) }}</p>
      <AnalysisQualityNotice compact :quality="currentRow?.verificationSummary?.qualityCheck">
        <template #evidence="{ check, index }">
          <div class="quality-evidence">
            <small v-if="qualityEvidence[index].source">
              {{ qualityEvidence[index].source }} · {{ qualityEvidence[index].timeLabel }}
              {{ qualityEvidence[index].time ? formatDateTime(qualityEvidence[index].time, 'YYYY-MM-DD HH:mm:ss') : '未记录' }}
            </small>
            <el-button
              v-if="qualityEvidence[index].item"
              type="primary"
              link
              :aria-label="`查看${qualityFieldLabel(check.field)}的工具证据`"
              @click="jumpToEvidence(qualityEvidence[index].item)"
            >查看工具证据</el-button>
            <small v-else-if="qualityEvidence[index].toolExpected">{{ missingToolEvidenceText }}</small>
            <small v-else-if="!qualityEvidence[index].source">证据来源未记录</small>
          </div>
        </template>
      </AnalysisQualityNotice>
      <ExecutionSnapshotNotice :snapshot="currentRow?.outputs?.executionSnapshot" />
      <el-alert
        v-if="currentRow?.outputs?.errorMessage"
        :title="currentRow.outputs.errorMessage"
        type="error"
        show-icon
        :closable="false"
        class="session-outcome-notice"
      />
      <el-alert
        v-else-if="currentRow?.sessionStatus === 'COMPLETED' && !currentRow?.verificationSummary"
        :title="currentRow?.outputs?.requestedRoles?.length && !currentRow.outputs.requestedRoles.includes('PORTFOLIO_MANAGER')
          ? '本次为定向角色分析，不生成投资经理观点及价格验证任务。'
          : '分析已完成，结构化观点尚未生成或仍在处理中。'"
        type="info"
        show-icon
        :closable="false"
        class="session-outcome-notice"
      />



      <el-divider>模型原文（未做全文核验）</el-divider>

      <div v-if="agentOutputList.length" class="agent-output-list">
        <el-collapse v-model="openedRoles" accordion>
          <el-collapse-item
            v-for="item in agentOutputList"
            :key="item.role"
            :name="item.role"
          >
            <template #title>
              <div class="output-title">
                <span class="role-badge" :style="{ background: roleColor(item.role) }">
                  {{ item.roleLabel }}
                </span>
                <el-tag v-if="item.status === 'FAILED'" type="danger" size="small">分析失败</el-tag>
                <span class="output-preview">{{ item.preview }}</span>
              </div>
            </template>
            <div class="output-markdown">
              <MarkdownRender :is-dark="reportDark" :content="item.content || ''" mode="minimal" :final="true" :smooth-streaming="false" :fade="false" />
            </div>
          </el-collapse-item>
        </el-collapse>
      </div>
      <ListEmpty v-else :icon="Document" description="暂无分析输出" />

      <details ref="detailMetadata" class="detail-metadata"><summary>查看会话信息、观点验证与工具证据</summary>
      <el-descriptions :column="mobileViewport ? 1 : 2" border size="small">
        <el-descriptions-item label="会话ID" :span="2">
          <span class="desc-id">{{ currentRow?.id || '-' }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag :type="statusType(currentRow?.sessionStatus)" size="small">
            {{ statusLabel(currentRow?.sessionStatus) }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="股票">
          {{ currentRow?.stockName }} ({{ currentRow?.stockCode }})
        </el-descriptions-item>
        <el-descriptions-item label="创建时间">{{ formatDateTime(currentRow?.createdAt) }}</el-descriptions-item>
        <el-descriptions-item label="完成时间">{{ formatDateTime(currentRow?.completedAt) }}</el-descriptions-item>
        <el-descriptions-item v-if="currentRow?.userQuery" label="分析问题" :span="2">
          <span class="user-query-text">{{ currentRow.userQuery }}</span>
        </el-descriptions-item>
      </el-descriptions>

      <!-- 观点验证区块 -->
      <template v-if="currentRow?.verificationSummary">
        <el-divider>观点验证</el-divider>
        <el-descriptions :column="mobileViewport ? 1 : 3" border size="small">
          <el-descriptions-item label="方向">
            <span :class="stanceClass(currentRow.verificationSummary.stance)">
              {{ stanceLabel(currentRow.verificationSummary.stance) }}
            </span>
          </el-descriptions-item>
          <el-descriptions-item label="动作">{{ currentRow.verificationSummary.action || '-' }}</el-descriptions-item>
          <el-descriptions-item label="采纳的置信度">{{ currentRow.verificationSummary.confidence ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="周期">{{ currentRow.verificationSummary.horizonDays ? currentRow.verificationSummary.horizonDays + ' 根日 K' : '-' }}</el-descriptions-item>
          <el-descriptions-item label="参考价">{{ currentRow.verificationSummary.entryPrice ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="提取状态">
            <el-tag :type="extractionStatusType(currentRow.verificationSummary.extractionStatus)" size="small">
              {{ extractionStatusLabel(currentRow.verificationSummary.extractionStatus) }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item
            v-if="currentRow.verificationSummary.extractionError"
            label="提取说明"
            :span="2"
          >
            <span class="text-muted">{{ currentRow.verificationSummary.extractionError }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="验证状态">
            <el-tag :type="verifyStatusType(currentRow.verificationSummary.verificationStatus)" size="small">
              {{ verifyStatusLabel(currentRow.verificationSummary.verificationStatus) }}
            </el-tag>
            <el-button
              v-if="isAdmin && ['FAILED', 'SKIPPED'].includes(currentRow.verificationSummary.verificationStatus)"
              type="primary"
              link
              class="verification-retry"
              :loading="retryingSessionId === currentRow.id"
              :disabled="Boolean(retryingSessionId)"
              @click="retryVerification(currentRow)"
            >补跑验证</el-button>
          </el-descriptions-item>
          <el-descriptions-item v-if="verificationFailureText" label="验证原因" :span="2">
            {{ verificationFailureText }}
            <dl v-if="verificationFailureDetails.length" class="verification-diagnostics">
              <template v-for="[label, value] in verificationFailureDetails" :key="label">
                <dt>{{ label }}</dt>
                <dd>{{ value }}</dd>
              </template>
            </dl>
          </el-descriptions-item>
          <el-descriptions-item v-if="currentRow.verificationSummary.returnPct != null" label="标的区间收益">
            <span :class="returnClass(currentRow.verificationSummary.returnPct)">
              {{ formatReturn(currentRow.verificationSummary.returnPct) }}
            </span>
          </el-descriptions-item>
          <el-descriptions-item v-if="currentRow.verificationSummary.directionHit != null" label="方向命中">
            <el-tag :type="currentRow.verificationSummary.directionHit ? 'success' : 'danger'" size="small">
              {{ currentRow.verificationSummary.directionHit ? '命中' : '未命中' }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item v-if="currentRow.verificationSummary.score != null" label="评分">
            {{ currentRow.verificationSummary.score }}
          </el-descriptions-item>
        </el-descriptions>
        <AnalysisReturnComparison :verification="currentRow.verificationSummary" />
      </template>

      <el-divider>工具证据快照</el-divider>
      <div ref="evidencePanel" v-loading="evidenceLoading" class="evidence-panel">
        <template v-if="evidenceSnapshot?.items?.length">
          <div class="evidence-summary">
            <el-tag type="info">工具调用 {{ evidenceSnapshot.totalCalls }}</el-tag>
            <el-tag type="success">成功 {{ evidenceSnapshot.succeededCalls }}</el-tag>
            <el-tag v-if="evidenceSnapshot.failedCalls" type="danger">
              失败 {{ evidenceSnapshot.failedCalls }}
            </el-tag>
            <el-tag v-if="evidenceSnapshot.incompleteCalls" type="warning">
              未完成 {{ evidenceSnapshot.incompleteCalls }}
            </el-tag>
            <el-tag :type="evidenceSnapshot.replayReady ? 'success' : 'warning'">
              {{ evidenceSnapshot.replayReady ? '回放就绪' : '回放条件不足' }}
            </el-tag>
          </div>
          <el-collapse v-model="openedEvidence" class="evidence-list">
            <el-collapse-item
              v-for="item in evidenceSnapshot.items"
              :key="evidenceKey(item)"
              :name="evidenceKey(item)"
            >
              <template #title>
                <div class="evidence-title">
                  <span class="role-badge" :style="{ background: roleColor(item.roleCode) }">
                    {{ roleLabel(item.roleCode) }}
                  </span>
                  <code>{{ item.toolName || '未知工具' }}</code>
                  <el-tag :type="evidenceStatusType(item.status)" size="small">
                    {{ evidenceStatusLabel(item.status) }}
                  </el-tag>
                  <span class="evidence-duration">{{ formatDuration(item.durationMs) }}</span>
                  <el-tag
                    v-if="item.inputTruncated || item.outputTruncated"
                    type="warning"
                    size="small"
                  >
                    内容已截断
                  </el-tag>
                </div>
              </template>
              <div class="evidence-content" :data-evidence-id="evidenceKey(item)" tabindex="-1">
                <section>
                  <div class="evidence-content-label">输入</div>
                  <pre>{{ item.input || '无输入' }}</pre>
                </section>
                <section>
                  <div class="evidence-content-label">
                    输出
                    <span v-if="item.outputHash">SHA-256 {{ shortHash(item.outputHash) }}</span>
                  </div>
                  <pre>{{ item.output || '无输出' }}</pre>
                </section>
              </div>
            </el-collapse-item>
          </el-collapse>
        </template>
        <ListEmpty
          v-else-if="!evidenceLoading"
          :icon="Document"
          description="该会话暂无工具证据；新分析会自动记录脱敏快照"
        />
      </div>

      <!-- 技能使用复盘区块 -->
      <template v-if="skillReview && skillReview.totalSkills > 0">
        <el-divider>技能使用复盘</el-divider>
        <el-descriptions :column="mobileViewport ? 1 : 3" border size="small" style="margin-bottom: 12px">
          <el-descriptions-item label="涉及技能">{{ skillReview.totalSkills }}</el-descriptions-item>
          <el-descriptions-item label="直注模式">{{ skillReview.directPromptCount }}</el-descriptions-item>
          <el-descriptions-item label="SkillBox模式">{{ skillReview.skillBoxCount }}</el-descriptions-item>
          <el-descriptions-item label="真实加载">{{ skillReview.loadedCount }}</el-descriptions-item>
          <el-descriptions-item label="输出体现">{{ skillReview.referencedCount }}</el-descriptions-item>
          <el-descriptions-item label="加载率">{{ skillReview.totalSkills > 0 ? Math.round((skillReview.loadedCount / skillReview.totalSkills) * 100) + '%' : '-' }}</el-descriptions-item>
        </el-descriptions>
        <el-table :data="skillReview.audits" border size="small">
          <el-table-column prop="skillName" label="技能名称" min-width="140" />
          <el-table-column prop="skillVersion" label="版本" width="60" align="center">
            <template #default="{ row }">v{{ row.skillVersion }}</template>
          </el-table-column>
          <el-table-column prop="roleCode" label="角色" width="100">
            <template #default="{ row }">{{ roleLabel(row.roleCode) }}</template>
          </el-table-column>
          <el-table-column prop="injectionMode" label="注入方式" width="100">
            <template #default="{ row }">{{ row.injectionMode === 'DIRECT_PROMPT' ? '直注' : 'SkillBox' }}</template>
          </el-table-column>
          <el-table-column label="已加载" width="80" align="center">
            <template #default="{ row }">
              <el-tag v-if="row.injectionMode === 'DIRECT_PROMPT'" type="info" size="small">N/A</el-tag>
              <el-tag v-else-if="row.loadRequested" :type="row.loadSucceeded ? 'success' : 'danger'" size="small">
                {{ row.loadSucceeded ? '是' : '失败' }}
              </el-tag>
              <el-tag v-else type="warning" size="small">否</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="输出引用" width="80" align="center">
            <template #default="{ row }">
              <el-tag v-if="row.referencedInOutput" type="success" size="small">是</el-tag>
              <el-tag v-else type="warning" size="small">否</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="应用步骤" min-width="140">
            <template #default="{ row }">
              <span v-if="row.appliedSteps?.length">{{ row.appliedSteps.join('、') }}</span>
              <span v-else class="text-muted">-</span>
            </template>
          </el-table-column>
          <el-table-column prop="missingReason" label="缺失原因" min-width="140">
            <template #default="{ row }">
              <el-tag v-if="row.missingReason" type="danger" size="small">{{ missingReasonLabel(row.missingReason) }}</el-tag>
              <span v-else class="text-muted">-</span>
            </template>
          </el-table-column>
        </el-table>
      </template>

      </details>
      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
        <el-button type="primary" @click="downloadMarkdown(currentRow)">导出 Markdown</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { useMobileViewport } from '@/composables/useMobileViewport'
const mobileViewport = useMobileViewport()
import { useTheme } from '@/composables/useTheme'
const { isDark: reportDark } = useTheme()
import AnalysisReturnComparison from '@/components/AnalysisReturnComparison.vue'
import AnalysisQualityNotice from '@/components/AnalysisQualityNotice.vue'
import ExecutionSnapshotNotice from '@/components/ExecutionSnapshotNotice.vue'
import { onMounted, onBeforeUnmount, reactive, ref, computed, inject, nextTick } from 'vue'
import { useRouter } from 'vue-router'
import { Clock, Document, Loading } from '@element-plus/icons-vue'
import dayjs from 'dayjs'
import MarkdownRender from 'markstream-vue'
import PageHeader from '@/components/PageHeader.vue'
import CompactRowActions from '@/components/CompactRowActions.vue'
import ListEmpty from '@/components/ListEmpty.vue'
import 'markstream-vue/index.css'
import { analysisApi } from '@/api/analysis'
import { MISSING_REASON_MAP, missingReasonLabel, ROLE_NAME_MAP } from '@/constants/skill'
import { stanceClass } from '@/utils/analysisReviewPresentation'
import { qualityFieldLabel } from '@/utils/analysisQuality'
import { conversationCacheKey, removeSessionCache } from '@/utils/conversationState'
import { formatDebaterOutputForDisplay } from '@/utils/debaterOutputPresentation'
import { createLatestRequestGuard } from '@/utils/latestRequestGuard'

const router = useRouter()
const loading = ref(false)
const loadingMore = ref(false)
const hasMore = ref(true)
const historyRows = ref([])
const detailVisible = ref(false)
const currentRow = ref(null)
const isAdmin = inject('isAdmin', false)
const retryingSessionId = ref('')
const klineFailureText = {
  timeout: '日 K 查询超时。',
  error: '日 K 查询出错。',
  interrupted: '日 K 查询中断。',
  busy: '行情查询繁忙。',
  unavailable: '日 K 行情暂不可用。'
}
const verificationFailureText = computed(() => {
  const summary = currentRow.value?.verificationSummary
  switch (summary?.failureReason) {
    case 'RATE_LIMITED': return '行情查询限流，未能取得用于验证的日 K。'
    case 'INCOMPATIBLE_BASIS': return '行情口径不匹配，未能取得可与原参考价比较的不复权日 K。'
    default:
      return klineFailureText[summary?.failureDiagnostics?.outcome]
        || (summary?.verificationStatus === 'FAILED' ? '验证未完成，暂无可展示的具体原因。' : '')
  }
})
const verificationFailureDetails = computed(() => {
  const diagnostics = currentRow.value?.verificationSummary?.failureDiagnostics
  if (!diagnostics) return []

  const formatDiagnosticTime = value => value ? formatDateTime(value, 'YYYY-MM-DD HH:mm:ss') : '未记录'
  const rows = [['行情来源', diagnostics.source || '未记录']]
  if (diagnostics.outcome === 'rate_limited') {
    const rateLimitText = {
      local_rate_limit: '本地令牌桶限流',
      upstream_cooldown: '上游限流或冷却'
    }
    rows.push(['限流来源', rateLimitText[diagnostics.reason] || '未记录'])
  } else if (diagnostics.reason === 'coordination_unavailable') {
    rows.push(['诊断原因', '行情配额协调暂不可用'])
  }
  return rows.concat([
    ['首次失败', formatDiagnosticTime(diagnostics.firstFailureAt)],
    ['最近失败', formatDiagnosticTime(diagnostics.latestFailureAt)],
    ['建议重试时间', formatDiagnosticTime(diagnostics.suggestedRetryAt)]
  ])
})
const baseHistoryActions = [{ label: '重新分析', command: 'analyze' }, { label: '导出', command: 'export' }]
const deleteAction = { label: '删除', command: 'delete', danger: true, divided: true }
const historyMenuActions = row => ['COMPLETED', 'FAILED', 'CANCELLED'].includes(row.sessionStatus)
  ? [...baseHistoryActions, deleteAction] : baseHistoryActions
const handleHistoryAction = (command, row) => ({ detail: showDetail, analyze: goAnalysis, export: downloadMarkdown, delete: handleDelete })[command]?.(row)
const resetFilters = () => { filters.stockCode = ''; filters.sessionStatus = ''; filters.dateRange = []; handleSearch() }
const openedRoles = ref([])
const openedEvidence = ref([])
const detailMetadata = ref(null)
const evidencePanel = ref(null)
const tableRef = ref(null)
const skillReview = ref(null)
const evidenceSnapshot = ref(null)
const evidenceLoading = ref(false)
const evidenceLoadFailed = ref(false)
const evidenceRequestGuard = createLatestRequestGuard()
const evidenceKey = item => `${item.roleCode}:${item.toolCallId}`
const missingToolEvidenceText = computed(() => {
  if (evidenceLoading.value) return '正在加载工具证据'
  if (evidenceLoadFailed.value) return '工具证据加载失败'
  return '对应的工具证据未保存或不可用'
})
const qualityEvidence = computed(() => {
  const summary = currentRow.value?.verificationSummary
  const items = (evidenceSnapshot.value?.items || []).filter(item =>
    item.roleCode && item.toolCallId && item.toolName === 'get_stock_quote' &&
    item.status === 'SUCCESS' && !item.outputTruncated && item.output
  )
  const quotes = new Map(items.map(item => [evidenceKey(item), item]))
  return (summary?.qualityCheck?.checks || []).map(check => {
    if (check.evidenceValue == null) return {}
    const frozen = check.field === 'entryPrice' && check.evidenceId === 'frozen-reference'
    const reference = frozen ? summary.referenceQuote : null
    const id = frozen ? reference?.evidenceId : check.evidenceId
    const item = quotes.get(id)
    if (reference && reference.source !== 'toolEvidence') {
      const source = reference.source && reference.source !== 'UNKNOWN'
        ? `行情来源 ${reference.source}` : '行情来源未记录'
      return { source, time: reference.quotedAt, timeLabel: '报价时间' }
    }
    return {
      item,
      source: item || reference ? '来源 行情工具快照' : null,
      time: reference?.capturedAt || item?.completedAt,
      timeLabel: '采集时间',
      toolExpected: Boolean(id || reference)
    }
  })
})

const jumpToEvidence = async (item) => {
  const id = evidenceKey(item)
  detailMetadata.value.open = true
  openedEvidence.value = [id]
  await nextTick()
  const target = Array.from(evidencePanel.value?.querySelectorAll('[data-evidence-id]') || [])
    .find(element => element.dataset.evidenceId === id)
  target?.focus({ preventScroll: true })
  target?.scrollIntoView({ block: 'start' })
}

let pageNum = 1
const pageSize = 20

const filters = reactive({
  stockCode: '',
  sessionStatus: '',
  dateRange: null
})

const STATUS_LABEL_MAP = {
  CREATED: '等待连接',
  RUNNING: '运行中',
  COMPLETED: '已完成',
  FAILED: '失败',
  CANCELLED: '已取消'
}

const ROLE_COLOR_MAP = {
  RESEARCHER: '#409eff',
  TECHNICAL_ANALYST: '#67c23a',
  SENTIMENT_ANALYST: '#9c4fe4',
  PORTFOLIO_MANAGER: '#909399'
}

const statusLabel = (status) => STATUS_LABEL_MAP[status] || status || '-'
const statusType = (status) => {
  if (status === 'COMPLETED') return 'success'
  if (status === 'FAILED') return 'danger'
  if (status === 'RUNNING') return 'warning'
  return 'info'
}
const roleColor = (role) => ROLE_COLOR_MAP[role] || '#909399'

const STANCE_LABEL_MAP = { BULLISH: '看多', BEARISH: '看空', NEUTRAL: '中性' }
const stanceLabel = (s) => STANCE_LABEL_MAP[s] ?? (s ?? '-')

const VERIFY_STATUS_MAP = { PENDING: '待验证', VERIFIED: '已验证', SKIPPED: '数据不足', FAILED: '验证异常' }
const verifyStatusLabel = (s) => VERIFY_STATUS_MAP[s] ?? (s ?? '-')
const verifyStatusType = (s) => {
  const MAP = { VERIFIED: 'success', PENDING: 'warning', FAILED: 'danger', SKIPPED: 'info' }
  return MAP[s] ?? 'info'
}

const EXTRACTION_STATUS_MAP = { SUCCESS: '已提取', PARTIAL: '部分提取', FAILED: '提取失败' }
const extractionStatusLabel = (s) => EXTRACTION_STATUS_MAP[s] ?? (s ?? '-')
const extractionStatusType = (s) => {
  const MAP = { SUCCESS: 'success', PARTIAL: 'warning', FAILED: 'danger' }
  return MAP[s] ?? 'info'
}

const returnClass = (pct) => {
  const n = Number(pct)
  if (!Number.isFinite(n) || n === 0) return 'text-muted'
  return n > 0 ? 'text-success' : 'text-danger'
}
const formatReturn = (pct) => {
  const n = Number(pct)
  if (!Number.isFinite(n)) return '-'
  return (n > 0 ? '+' : '') + n.toFixed(2) + '%'
}
const formatDateTime = (value, pattern = 'YYYY-MM-DD HH:mm') => {
  if (!value) return '-'
  const date = dayjs(value)
  return date.isValid() ? date.format(pattern) : value
}
const shortSessionId = (id) => {
  if (!id) return '-'
  if (id.length <= 18) return id
  return `${id.slice(0, 10)}...${id.slice(-6)}`
}

const roleLabel = (code) => ROLE_NAME_MAP[code] || code || '-'
const EVIDENCE_STATUS_MAP = { SUCCESS: '成功', FAILED: '失败', RUNNING: '未完成' }
const evidenceStatusLabel = (status) => EVIDENCE_STATUS_MAP[status] || status || '-'
const evidenceStatusType = (status) => {
  if (status === 'SUCCESS') return 'success'
  if (status === 'FAILED') return 'danger'
  return 'warning'
}
const formatDuration = (durationMs) => {
  const value = Number(durationMs)
  if (!Number.isFinite(value)) return '-'
  return value >= 1000 ? `${(value / 1000).toFixed(1)}s` : `${value}ms`
}
const shortHash = (hash) => hash ? `${hash.slice(0, 12)}…` : '-'

const ROLE_ORDER = [
  'PORTFOLIO_MANAGER',
  'RESEARCHER',
  'TECHNICAL_ANALYST',
  'SENTIMENT_ANALYST',
  'DEBATER_1',
  'DEBATER_2',
  'DEBATER_3'
]

const isDebaterRole = (role) => /^DEBATER_[1-3]$/.test(String(role || '').trim().toUpperCase())

const agentOutputList = computed(() => {
  const outputs = currentRow.value?.outputs?.agentOutputs
  if (!outputs || typeof outputs !== 'object') return []
  return Object.entries(outputs).map(([role, output]) => {
    const rawContent = output?.fullOutput || output?.content || output?.coreThesis || output?.errorMessage || ''
    const content = isDebaterRole(role)
      ? formatDebaterOutputForDisplay(rawContent)
      : rawContent
    const preview = (content || '').replace(/[#*`>\n]/g, ' ').replace(/\s+/g, ' ').slice(0, 60)
    return {
      role,
      roleLabel: ROLE_NAME_MAP[role] || role,
      status: output?.status,
      content,
      preview: preview ? `${preview}…` : '暂无内容'
    }
  })
  .filter(item => item.content)
  .sort((a, b) => {
    const ia = ROLE_ORDER.indexOf(a.role)
    const ib = ROLE_ORDER.indexOf(b.role)
    return (ia === -1 ? 99 : ia) - (ib === -1 ? 99 : ib)
  })
})

const buildParams = () => {
  const params = {
    pageNum: 1,
    pageSize,
    stockCode: filters.stockCode || undefined,
    sessionStatus: filters.sessionStatus || undefined
  }
  if (filters.dateRange?.length === 2) {
    params.startTime = filters.dateRange[0]
    params.endTime = filters.dateRange[1]
  }
  return params
}

const historyRequestGuard = createLatestRequestGuard()
let activeQuery

const loadHistory = async () => {
  const request = historyRequestGuard.issue()
  activeQuery = { request, params: buildParams() }
  loading.value = true
  loadingMore.value = false
  pageNum = 1
  hasMore.value = false
  historyRows.value = []
  try {
    const res = await analysisApi.listHistory(activeQuery.params)
    if (!historyRequestGuard.isCurrent(request)) return
    const list = res.data?.list || []
    historyRows.value = list
    hasMore.value = list.length >= pageSize
  } catch (error) {
    if (historyRequestGuard.isCurrent(request)) ElMessage.error(error.message || '加载历史记录失败')
  } finally {
    if (historyRequestGuard.isCurrent(request)) loading.value = false
  }
}

const loadMore = async () => {
  if (loading.value || loadingMore.value || !hasMore.value || !activeQuery) return
  const { request, params } = activeQuery
  const nextPage = pageNum + 1
  loadingMore.value = true
  try {
    const res = await analysisApi.listHistory({ ...params, pageNum: nextPage })
    if (!historyRequestGuard.isCurrent(request)) return
    const list = res.data?.list || []
    historyRows.value = [...historyRows.value, ...list]
    pageNum = nextPage
    hasMore.value = list.length >= pageSize
  } catch (error) {
    if (historyRequestGuard.isCurrent(request)) ElMessage.error(error.message || '加载更多失败')
  } finally {
    if (historyRequestGuard.isCurrent(request)) loadingMore.value = false
  }
}

const handleSearch = () => {
  loadHistory()
}

let scrollEl = null
let isMounted = true

const onTableScroll = () => {
  if (!scrollEl || loadingMore.value || !hasMore.value) return
  const { scrollTop, clientHeight, scrollHeight } = scrollEl
  if (scrollTop + clientHeight >= scrollHeight - 100) {
    loadMore()
  }
}

const setupScrollListener = () => {
  nextTick(() => {
    if (!isMounted) return
    const wrapper = tableRef.value?.$el?.querySelector('.el-table__body-wrapper')
    if (!wrapper) return
    teardownScrollListener()
    scrollEl = wrapper
    scrollEl.addEventListener('scroll', onTableScroll, { passive: true })
  })
}

const teardownScrollListener = () => {
  if (scrollEl) {
    scrollEl.removeEventListener('scroll', onTableScroll)
    scrollEl = null
  }
}

const showDetail = async (row) => {
  currentRow.value = row
  openedRoles.value = []
  openedEvidence.value = []
  skillReview.value = null
  evidenceSnapshot.value = null
  evidenceLoadFailed.value = false
  detailVisible.value = true
  // 默认展开第一个角色
  const first = row.outputs?.agentOutputs
  if (first) {
    const keys = Object.keys(first)
    if (keys.length > 0) openedRoles.value = keys.includes('PORTFOLIO_MANAGER') ? 'PORTFOLIO_MANAGER' : keys[0]
  }
  void loadSkillReview(row.id)
  void loadEvidence(row.id)
}

const retryVerification = async (row) => {
  if (retryingSessionId.value) return
  retryingSessionId.value = row.id
  try {
    const { data } = await analysisApi.retryVerification(row.id)
    const summary = {
      ...row.verificationSummary,
      verificationStatus: data.status,
      failureReason: data.failureReason,
      failureDiagnostics: data.failureDiagnostics,
      returnPct: data.returnPct,
      benchmarkReturnPct: data.benchmarkReturnPct,
      excessReturnPct: data.excessReturnPct,
      returnComparison: data.returnComparison,
      directionHit: data.directionHit,
      score: data.score
    }
    const listed = historyRows.value.find(item => item.id === row.id)
    if (listed) listed.verificationSummary = summary
    if (currentRow.value?.id === row.id) currentRow.value.verificationSummary = summary
    if (data.status === 'VERIFIED') {
      ElMessage.success('验证已完成')
    } else {
      ElMessage.info(`本次补跑结果为「${verifyStatusLabel(data.status)}」`)
    }
  } catch (error) {
    ElMessage.error(error.message || '补跑验证失败')
  } finally {
    retryingSessionId.value = ''
  }
}

const loadSkillReview = async (sessionId) => {
  try {
    const res = await analysisApi.getSkillReview(sessionId)
    if (currentRow.value?.id === sessionId && res.data?.totalSkills > 0) {
      skillReview.value = res.data
    }
  } catch {
    // 技能审计是可选信息，加载失败不影响主流程
  }
}

const loadEvidence = async (sessionId) => {
  const request = evidenceRequestGuard.issue()
  const isCurrent = () => detailVisible.value && evidenceRequestGuard.isCurrent(request) &&
    currentRow.value?.id === sessionId
  evidenceLoading.value = true
  try {
    const res = await analysisApi.getEvidence(sessionId)
    if (isCurrent()) {
      evidenceSnapshot.value = res.data || null
    }
  } catch (error) {
    if (isCurrent()) {
      evidenceLoadFailed.value = true
      ElMessage.warning(error.message || '工具证据加载失败')
    }
  } finally {
    if (isCurrent()) {
      evidenceLoading.value = false
    }
  }
}

const goAnalysis = (row) => {
  if (!row.stockCode) {
    ElMessage.warning('缺少股票代码')
    return
  }
  router.push({ name: 'StockResearch', query: { stockCode: row.stockCode } })
}

const goReview = (row) => {
  if (!row.stockCode) {
    ElMessage.warning('缺少股票代码')
    return
  }
  router.push({ name: 'AnalysisReviewDetail', params: { stockCode: row.stockCode } })
}

const downloadMarkdown = async (row) => {
  if (!row?.id) return
  try {
    const res = await analysisApi.exportMarkdownReport(row.id)
    const content = res.data || ''
    const blob = new Blob([content], { type: 'text/markdown;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `${row.stockCode || 'analysis'}-${row.id}.md`
    link.click()
    URL.revokeObjectURL(url)
  } catch (error) {
    ElMessage.error(error.message || '导出失败')
  }
}

const handleDelete = async (row) => {
  if (!row?.id) return
  const cacheKey = conversationCacheKey(localStorage.getItem('userId'), row.stockCode)
  try {
    await ElMessageBox.confirm(
      `确定删除该分析记录（${row.stockCode} · ${row.id.slice(0, 8)}...）？此操作不可恢复。`,
      '删除确认',
      { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消', confirmButtonClass: 'el-button--danger' }
    )
  } catch {
    return
  }
  try {
    await analysisApi.deleteSession(row.id)
    removeSessionCache(localStorage, cacheKey, row.id)
    ElMessage.success('已删除')
    teardownScrollListener()
    await loadHistory()
    setupScrollListener()
  } catch (error) {
    ElMessage.error(error.message || '删除失败')
  }
}

onMounted(async () => {
  await loadHistory()
  setupScrollListener()
})

onBeforeUnmount(() => {
  historyRequestGuard.invalidate()
  isMounted = false
  evidenceRequestGuard.invalidate()
  teardownScrollListener()
})
</script>

<style scoped>
.session-outcome-notice { margin-top: 16px; }
.history-card {
  min-height: calc(100vh - 40px);
}

.history-table :deep(.el-table__cell) {
  padding: 6px 0;
}

.history-table :deep(.el-table__header .el-table__cell) {
  padding: 8px 0;
}

.header-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.filter-bar {
  justify-content: flex-end;
}

.stock-filter {
  width: 130px;
}

.status-filter {
  width: 120px;
}

.date-filter {
  width: 240px;
}

.history-table {
  width: 100%;
}

.session-id-text {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 12px;
  color: var(--text-secondary);
}

.history-list {
  display: none;
}

.desc-id {
  font-size: 12px;
  color: var(--text-tertiary);
  font-family: monospace;
}

.verification-retry { margin-inline-start: 8px; }

.verification-diagnostics {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  gap: 3px 12px;
  margin: 6px 0 0;
}

.verification-diagnostics dt { color: var(--text-secondary); }
.verification-diagnostics dd { margin: 0; overflow-wrap: anywhere; }

.user-query-text {
  color: var(--text-primary);
  font-size: 13px;
}

.evidence-panel {
  min-height: 72px;
}

.evidence-summary {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 12px;
}

.evidence-title {
  display: flex;
  align-items: center;
  min-width: 0;
  gap: 8px;
}

.evidence-title code {
  overflow: hidden;
  color: var(--text-primary);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.evidence-duration {
  color: var(--text-tertiary);
  font-size: 12px;
}

.evidence-content {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}

.quality-evidence {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 12px;
  color: var(--el-text-color-secondary);
}

.evidence-content:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: -2px;
}

.evidence-content section {
  min-width: 0;
}

.evidence-content-label {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
  color: var(--text-secondary);
  font-size: 12px;
}

.evidence-content-label span {
  color: var(--text-tertiary);
  font-family: monospace;
}

.evidence-content pre {
  max-height: 260px;
  margin: 0;
  padding: 10px;
  overflow: auto;
  border: 1px solid var(--border-color-light);
  border-radius: 8px;
  background: var(--bg-secondary);
  color: var(--text-primary);
  font: 12px/1.5 ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.agent-output-list {
  margin-top: 4px;
}

.agent-output-list :deep(.el-collapse-item__title) {
  min-width: 0;
  overflow: hidden;
}

.output-title {
  display: flex;
  min-width: 0;
  flex: 1;
  align-items: center;
  gap: 10px;
  overflow: hidden;
}

.role-badge {
  display: inline-block;
  padding: 2px 8px;
  border-radius: 4px;
  font-size: 12px;
  color: #fff;
  white-space: nowrap;
  flex-shrink: 0;
}

.output-preview {
  min-width: 0;
  flex: 1;
  font-size: 13px;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.output-markdown {
  padding: 10px 4px;
  line-height: 1.75;
  font-size: 13px;
  color: var(--text-primary);
  overflow: visible;
}

.output-markdown :deep(h1),
.output-markdown :deep(h2),
.output-markdown :deep(h3),
.output-markdown :deep(h4) {
  margin: 10px 0 8px;
  color: var(--text-primary);
}

.output-markdown :deep(p) {
  margin: 6px 0;
}

.output-markdown :deep(ul),
.output-markdown :deep(ol) {
  padding-left: 20px;
  margin: 6px 0;
}

.output-markdown :deep(code) {
  padding: 2px 5px;
  border-radius: 4px;
  background: var(--code-bg);
  color: var(--code-color);
  font-size: 12px;
}

.output-markdown :deep(pre) {
  padding: 10px 12px;
  background: var(--pre-bg);
  color: var(--pre-color);
  border-radius: 8px;
  overflow-x: auto;
  margin: 8px 0;
}

.output-markdown :deep(pre code) {
  background: transparent;
  color: inherit;
  padding: 0;
}

.output-markdown :deep(blockquote) {
  margin: 8px 0;
  padding: 6px 12px;
  border-left: 3px solid var(--primary);
  background: var(--primary-lighter);
  color: var(--text-secondary);
}

.output-markdown :deep(table) {
  width: 100%;
  border-collapse: collapse;
  margin: 8px 0;
}

.output-markdown :deep(th),
.output-markdown :deep(td) {
  border: 1px solid var(--border-primary);
  padding: 5px 8px;
  text-align: left;
}

.output-markdown :deep(th) {
  background: var(--bg-tertiary);
}

:deep(.el-collapse-item__header) {
  font-weight: 500;
  color: var(--text-primary);
}

.scroll-status {
  display: flex;
  justify-content: center;
  align-items: center;
  gap: 6px;
  padding: 12px 0;
  font-size: 13px;
  color: var(--text-secondary, #909399);
}

.text-success { color: #67c23a; font-weight: 500; }
.text-danger { color: #f56c6c; font-weight: 500; }
.text-muted { color: #909399; }

@media (max-width: 1180px) {
  .header-row {
    align-items: flex-start;
  }

  .filter-bar {
    justify-content: flex-start;
  }

  .history-table {
    display: none;
  }

  .history-list {
    display: flex;
    flex-direction: column;
    border-top: 1px solid var(--border-secondary);
  }

  .history-list-item {
    padding: 14px 0;
    border-bottom: 1px solid var(--border-secondary);
  }

  .history-list-main {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
  }

  .stock-line {
    display: flex;
    align-items: baseline;
    gap: 8px;
    min-width: 0;
  }

  .stock-name {
    overflow: hidden;
    color: var(--text-primary);
    font-size: 15px;
    font-weight: 600;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .stock-code {
    color: var(--text-tertiary);
    font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
    font-size: 12px;
    white-space: nowrap;
  }

  .history-list-sub {
    display: flex;
    flex-wrap: wrap;
    gap: 6px 12px;
    margin-top: 6px;
    color: var(--text-tertiary);
    font-size: 12px;
  }

  .summary-grid {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 10px;
    margin-top: 12px;
  }

  .summary-item {
    min-width: 0;
    padding: 9px 10px;
    border: 1px solid var(--glass-border);
    border-radius: 10px;
    background: var(--glass-bg);
    color: var(--text-primary);
    font-size: 13px;
  }

  .summary-label {
    display: block;
    margin-bottom: 4px;
    color: var(--text-tertiary);
    font-size: 12px;
  }

  .history-actions {
    display: flex;
    flex-wrap: wrap;
    gap: 4px 12px;
    margin-top: 10px;
  }

  .history-actions :deep(.el-button) {
    margin-left: 0;
  }
}

@media (max-width: 768px) {
  .history-card {
    min-height: calc(100vh - 24px);
  }

  .header-row {
    gap: 10px;
  }

  .filter-bar {
    width: 100%;
  }

  .stock-filter,
  .status-filter,
  .date-filter {
    width: 100%;
  }

  .filter-bar :deep(.el-space__item) {
    width: 100%;
  }

  .filter-bar :deep(.el-button) {
    width: 100%;
    margin-left: 0;
  }

  .summary-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .history-actions {
    gap: 2px 10px;
  }

  .evidence-content {
    grid-template-columns: 1fr;
  }

  .evidence-title {
    flex-wrap: wrap;
    padding: 6px 0;
  }
}

@media (max-width: 420px) {
  .page-container {
    padding: 0;
  }

  .summary-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .stock-line {
    flex-direction: column;
    align-items: flex-start;
    gap: 2px;
  }
}
.detail-metadata { margin-top:16px; } .detail-metadata summary { cursor:pointer; padding:12px 0; color:var(--primary-text); font-weight:600; }
.summary-item { min-height:0; padding:8px; } .history-list-sub { flex-wrap:wrap; }
@media(max-width:768px) { .filter-bar :deep(.el-space__item) { width:auto; flex:1 1 40%; } .filter-bar :deep(.el-space__item:nth-child(3)) { flex-basis:100%; } }
@media(max-width:768px) { .filter-bar :deep(.el-date-editor) { width:100%; min-width:0; box-sizing:border-box; } .filter-bar :deep(.el-space__item) { min-width:0; } }
</style>
