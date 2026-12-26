<template>
  <div class="alerts-page">
    <PageHeader title="预警中心" subtitle="价格、技术指标和自选股监控任务会复用通知设置推送到飞书或企业微信，并记录每次投递结果。">
      <template #actions>
        <el-button type="primary" @click="openCreateDialog()">新建预警</el-button>
      </template>
    </PageHeader>

    <section class="toolbar">
      <el-input
        v-model="stockFilter"
        :placeholder="stockFilterPlaceholder"
        clearable
        :disabled="stockFilterDisabled"
        style="width: 220px"
        @change="resetFilters"
      />
      <el-button @click="loadAll">刷新</el-button>
    </section>

    <el-tabs v-model="activeTab" class="alerts-tabs">
      <el-tab-pane label="预警规则" name="rules">
        <el-table v-loading="rulesLoading" :data="rules" class="data-table rule-table" empty-text="暂无预警规则">
          <el-table-column prop="stockName" label="股票" min-width="120">
            <template #default="{ row }">
              <div class="stock-cell">
                <span>{{ row.stockName || row.stockCode }}</span>
                <small>{{ row.stockCode }}</small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="条件" min-width="150">
            <template #default="{ row }">
              <el-tag size="small" :type="row.ruleType === 'TECHNICAL' ? 'primary' : 'success'">
                {{ row.ruleType === 'TECHNICAL' ? '技术' : '价格' }}
              </el-tag>
              <span class="condition-text">{{ conditionText(row.conditionType) }} {{ targetText(row) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="重复" width="90">
            <template #default="{ row }">
              <el-tag v-if="row.repeatable" type="info" size="small">{{ repeatText(row) }}</el-tag>
              <span v-else class="muted">仅一次</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="140">
            <template #default="{ row }">
              <div class="rule-status-cell">
                <div class="rule-monitor-state">
                  <el-switch
                    v-model="row.enabled"
                    size="small"
                    :loading="Boolean(ruleToggleLoading[row.id])"
                    @change="(enabled) => toggleRule(row, enabled)"
                  />
                  <span>{{ row.enabled ? '已启用' : '已停用' }}</span>
                </div>
                <el-tag v-if="row.triggered" type="warning" size="small">{{ ruleMonitorStateText(row) }}</el-tag>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="triggeredValue" label="触发价" width="90">
            <template #default="{ row }">{{ row.triggeredValue != null ? formatNumber(row.triggeredValue) : '-' }}</template>
          </el-table-column>
          <el-table-column prop="triggeredAt" label="触发时间" min-width="150">
            <template #default="{ row }">{{ formatTime(row.triggeredAt) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="128" fixed="right" align="center" header-align="center">
            <template #default="{ row }">
              <CompactRowActions
                :primary-action="editRowAction"
                :menu-actions="alertRuleMenuActions(row)"
                @select="(command) => handleRuleAction(command, row)"
              />
            </template>
          </el-table-column>
        </el-table>

        <div v-loading="rulesLoading" class="rule-list">
          <article v-for="row in rules" :key="row.id" class="rule-list-item">
            <div class="rule-list-main">
              <div class="rule-stock-line">
                <span class="rule-stock-name">{{ row.stockName || row.stockCode }}</span>
                <span class="rule-stock-code">{{ row.stockCode }}</span>
              </div>
              <div class="rule-card-badges">
                <el-tag size="small" :type="row.ruleType === 'TECHNICAL' ? 'primary' : 'success'">
                  {{ row.ruleType === 'TECHNICAL' ? '技术' : '价格' }}
                </el-tag>
                <el-tag v-if="row.triggered" type="warning" size="small">{{ ruleMonitorStateText(row) }}</el-tag>
              </div>
            </div>

            <div class="rule-list-sub">
              {{ conditionText(row.conditionType) }} {{ targetText(row) }}
            </div>

            <div class="rule-summary-grid">
              <div class="rule-summary-item">
                <span class="rule-summary-label">重复策略</span>
                <span>{{ repeatText(row) }}</span>
              </div>
              <div class="rule-summary-item">
                <span class="rule-summary-label">触发值</span>
                <span>{{ row.triggeredValue != null ? formatNumber(row.triggeredValue) : '-' }}</span>
              </div>
              <div class="rule-summary-item">
                <span class="rule-summary-label">触发时间</span>
                <span>{{ formatTime(row.triggeredAt) }}</span>
              </div>
            </div>

            <div class="rule-card-footer">
              <div class="rule-monitor-state">
                <el-switch
                  v-model="row.enabled"
                  size="small"
                  :loading="Boolean(ruleToggleLoading[row.id])"
                  @change="(enabled) => toggleRule(row, enabled)"
                />
                <span>{{ row.enabled ? '已启用' : '已停用' }}</span>
              </div>
              <CompactRowActions
                :primary-action="editRowAction"
                :menu-actions="alertRuleMenuActions(row)"
                @select="(command) => handleRuleAction(command, row)"
              />
            </div>
          </article>
          <ListEmpty
            v-if="!rulesLoading && rules.length === 0"
            :icon="Bell"
            description="暂无预警规则"
          />
        </div>
        <el-pagination
          v-model:current-page="rulesPage"
          class="list-pagination"
          :page-size="pageSize"
          :total="rulesTotal"
          :pager-count="5"
          :disabled="rulesLoading"
          size="small"
          layout="total, prev, pager, next"
          @current-change="loadRules"
        />
      </el-tab-pane>

      <el-tab-pane label="定时通知" name="scheduled">
        <div v-loading="scheduledLoading" class="scheduled-list">
          <div v-for="task in scheduledNotifications" :key="task.taskId" class="scheduled-item">
            <div class="scheduled-main">
              <div class="scheduled-title-row">
                <span class="scheduled-title">{{ task.taskName }}</span>
                <el-tag size="small" :type="readinessTag(task.readinessStatus)">
                  {{ readinessShortText(task.readinessStatus) }}
                </el-tag>
              </div>
              <p>{{ task.description }}</p>
              <div class="scheduled-meta">
                <span>计划：{{ task.scheduleText }}</span>
                <span>时区：{{ task.timezone }}</span>
                <span>下次：{{ task.enabled && task.nextRunAt ? formatTime(task.nextRunAt) : '-' }}</span>
              </div>
              <div class="scheduled-meta">
                <span>{{ task.readinessText }}</span>
                <span>最近：{{ lastScheduledEventText(task.lastEvent) }}</span>
              </div>
            </div>
            <div class="scheduled-actions">
              <div class="scheduled-switch">
                <el-switch
                  v-model="task.enabled"
                  :loading="Boolean(scheduledToggleLoading[task.taskId])"
                  @change="(value) => toggleScheduledTask(task, value)"
                />
                <span>下次运行生效，不会立即补发</span>
              </div>
              <el-button text size="small" @click="openScheduledRecords">查看记录</el-button>
            </div>
          </div>
          <ListEmpty
            v-if="!scheduledLoading && scheduledNotifications.length === 0"
            :icon="AlarmClock"
            description="暂无定时通知任务"
          />
        </div>
      </el-tab-pane>

      <el-tab-pane label="通知记录" name="events">
        <div class="event-toolbar">
          <el-segmented
            v-model="eventScope"
            :options="eventScopeOptions"
            @change="resetEventPage"
          />
        </div>
        <div v-loading="eventsLoading" class="event-list">
          <div v-for="row in events" :key="row.id" class="event-item">
            <div class="event-stock">
              <el-tag class="event-type-tag" size="small" :type="eventTypeTag(row.ruleType)">
                {{ eventTypeText(row.ruleType) }}
              </el-tag>
              <span class="name">{{ eventDisplayName(row) }}</span>
              <span class="code">{{ row.stockCode }}</span>
            </div>
            <div class="event-body">
              <span class="event-title">{{ row.title }}</span>
              <span class="event-message" :class="{ 'event-message-watchlist': isWatchlistEvent(row.ruleType) }">
                {{ row.message }}
              </span>
            </div>
            <div class="event-meta">
              <el-tag :type="severityTag(row.severity)" size="small">{{ severityText(row.severity) }}</el-tag>
              <el-tag :type="deliverySummaryTag(row.deliveryStatus)" size="small">
                {{ deliverySummaryText(row.deliveryStatus) }}
              </el-tag>
              <span class="event-time">{{ formatTime(row.createdAt) }}</span>
              <el-button text size="small" @click="openEventDetail(row)">内容</el-button>
              <el-button text size="small" @click="openDeliveryLogs(row)">明细</el-button>
              <el-button
                text
                type="danger"
                size="small"
                :loading="Boolean(eventDeleteLoading[row.id])"
                @click="deleteEvent(row)"
              >
                删除
              </el-button>
            </div>
          </div>
          <ListEmpty v-if="!eventsLoading && events.length === 0" :icon="Bell" description="暂无通知记录" />
        </div>
        <el-pagination
          v-model:current-page="eventsPage"
          class="list-pagination"
          :page-size="pageSize"
          :total="eventsTotal"
          :pager-count="5"
          :disabled="eventsLoading"
          size="small"
          layout="total, prev, pager, next"
          @current-change="loadEvents"
        />
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="dialogVisible" :title="editingRule ? '编辑预警' : '新建预警'" width="min(460px, calc(100vw - 24px))">
      <el-form :model="form" :label-position="isMobileView ? 'top' : 'left'" :label-width="isMobileView ? undefined : '90px'">
        <el-form-item label="预警类型">
          <el-segmented
            v-model="form.ruleType"
            :options="[
              { label: '价格', value: 'PRICE' },
              { label: '技术指标', value: 'TECHNICAL' }
            ]"
            @change="onRuleTypeChange"
          />
        </el-form-item>
        <el-form-item label="股票">
          <StockSearchSelect
            :model-value="selectedStock"
            @update:model-value="onStockSelected"
          />
        </el-form-item>
        <el-form-item label="触发条件">
          <el-select v-model="form.conditionType" style="width: 100%" @change="onConditionChange">
            <el-option
              v-for="item in conditionOptions"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="targetInputLabel">
          <el-input-number
            v-model="form.targetValue"
            :min="0.01"
            :precision="2"
            :step="0.1"
            style="width: 100%"
            :placeholder="form.ruleType === 'TECHNICAL' ? 'RSI 可留空使用默认值' : ''"
            @change="markTargetAsManual"
          />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="form.enabled" />
        </el-form-item>
        <el-form-item label="重复触发">
          <div class="repeat-row">
            <el-switch v-model="form.repeatable" />
            <el-input-number
              v-model="form.cooldownMinutes"
              :min="1"
              :max="240"
              size="small"
              :disabled="!form.repeatable"
            />
            <span class="muted">分钟冷却</span>
          </div>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" placeholder="可选" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveRule">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="deliveryDialogVisible"
      :title="selectedEvent ? `${selectedEvent.stockName || selectedEvent.stockCode} 投递明细` : '投递明细'"
      width="min(640px, 92vw)"
    >
      <el-table v-loading="deliveryLogsLoading" :data="deliveryLogs" empty-text="暂无投递记录">
        <el-table-column prop="channelId" label="渠道" width="120">
          <template #default="{ row }">{{ channelText(row.channelId) }}</template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="deliveryStatusTag(row.status)">{{ deliveryStatusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="attempts" label="尝试" width="80" />
        <el-table-column prop="errorMessage" label="失败原因" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">{{ row.errorMessage || '-' }}</template>
        </el-table-column>
        <el-table-column prop="deliveredAt" label="送达时间" min-width="160">
          <template #default="{ row }">{{ formatTime(row.deliveredAt) }}</template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <el-dialog
      v-model="eventDetailDialogVisible"
      :title="selectedEventDetail ? selectedEventDetail.title : '通知内容'"
      width="min(680px, 92vw)"
    >
      <div v-if="selectedEventDetail" class="event-detail">
        <div class="event-detail-meta">
          <el-tag size="small" :type="eventTypeTag(selectedEventDetail.ruleType)">
            {{ eventTypeText(selectedEventDetail.ruleType) }}
          </el-tag>
          <span>{{ eventDisplayName(selectedEventDetail) }}</span>
          <span>{{ formatTime(selectedEventDetail.createdAt) }}</span>
        </div>
        <pre>{{ selectedEventDetail.message || '-' }}</pre>
      </div>
    </el-dialog>

    <el-dialog
      v-model="backtestDialogVisible"
      :title="selectedRule ? `${selectedRule.stockName || selectedRule.stockCode} 规则回测` : '规则回测'"
      width="min(760px, 92vw)"
    >
      <div v-loading="backtestLoading">
        <el-alert
          v-if="backtestResult && !backtestResult.supported"
          type="warning"
          :closable="false"
          :title="backtestResult.message || '当前规则暂不支持回测'"
        />
        <template v-else-if="backtestResult">
          <div class="backtest-summary">
            <div class="summary-item">
              <span>样本数</span>
              <strong>{{ backtestResult.sampleCount }}</strong>
            </div>
            <div class="summary-item">
              <span>触发次数</span>
              <strong>{{ backtestResult.triggerCount }}</strong>
            </div>
            <div class="summary-item">
              <span>1日均收益</span>
              <strong :class="returnClass(backtestResult.averageReturns?.d1)">{{ formatReturn(backtestResult.averageReturns?.d1) }}</strong>
            </div>
            <div class="summary-item">
              <span>5日均收益</span>
              <strong :class="returnClass(backtestResult.averageReturns?.d5)">{{ formatReturn(backtestResult.averageReturns?.d5) }}</strong>
            </div>
          </div>
          <el-table :data="backtestResult.triggers || []" empty-text="无历史触发">
            <el-table-column prop="date" label="触发日期" width="110" />
            <el-table-column prop="close" label="收盘价" width="100">
              <template #default="{ row }">{{ formatNumber(row.close) }}</template>
            </el-table-column>
            <el-table-column prop="triggerValue" label="触发值" width="100">
              <template #default="{ row }">{{ formatNumber(row.triggerValue) }}</template>
            </el-table-column>
            <el-table-column label="1日" width="90">
              <template #default="{ row }"><span :class="returnClass(row.forwardReturns?.d1)">{{ formatReturn(row.forwardReturns?.d1) }}</span></template>
            </el-table-column>
            <el-table-column label="3日" width="90">
              <template #default="{ row }"><span :class="returnClass(row.forwardReturns?.d3)">{{ formatReturn(row.forwardReturns?.d3) }}</span></template>
            </el-table-column>
            <el-table-column label="5日" width="90">
              <template #default="{ row }"><span :class="returnClass(row.forwardReturns?.d5)">{{ formatReturn(row.forwardReturns?.d5) }}</span></template>
            </el-table-column>
            <el-table-column label="10日" width="90">
              <template #default="{ row }"><span :class="returnClass(row.forwardReturns?.d10)">{{ formatReturn(row.forwardReturns?.d10) }}</span></template>
            </el-table-column>
          </el-table>
        </template>
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { alertApi } from '@/api/alert'
import PageHeader from '@/components/PageHeader.vue'
import ListEmpty from '@/components/ListEmpty.vue'
import { AlarmClock, Bell } from '@element-plus/icons-vue'
import { marketApi } from '@/api/market'
import CompactRowActions from '@/components/CompactRowActions.vue'
import StockSearchSelect from '@/components/StockSearchSelect.vue'
import {
  editRowAction,
  alertRuleMenuActions,
  ruleMonitorStateText,
  revertRuleEnabled
} from '@/utils/rowActions'
import {
  isAutoFilledAlertTarget,
  shouldAutofillAlertTarget,
  shouldResetAlertTarget,
  toPositivePrice
} from '@/utils/alertTarget'
import { mergeSelectedStockQuote } from '@/utils/alertStock'
import { createLatestRequestGuard } from '@/utils/latestRequestGuard'
import { isMobileViewport } from '@/utils/breakpoint'

const route = useRoute()
const activeTab = ref('rules')
const stockFilter = ref('')
const rulesLoading = ref(false)
const eventsLoading = ref(false)
const scheduledLoading = ref(false)
const saving = ref(false)
const rules = ref([])
const events = ref([])
const pageSize = 50
const rulesPage = ref(1)
const rulesTotal = ref(0)
const eventsPage = ref(1)
const eventsTotal = ref(0)
const rulesRequestGuard = createLatestRequestGuard()
const eventsRequestGuard = createLatestRequestGuard()
const scheduledNotifications = ref([])
const eventScope = ref('ALL')
const deliveryLogs = ref([])
const backtestResult = ref(null)
const dialogVisible = ref(false)
const deliveryDialogVisible = ref(false)
const eventDetailDialogVisible = ref(false)
const backtestDialogVisible = ref(false)
const editingRule = ref(null)
const selectedEvent = ref(null)
const selectedEventDetail = ref(null)
const selectedRule = ref(null)
const selectedStock = ref(null)
const autoFilledTargetPrice = ref(null)
const previousConditionType = ref('ABOVE')
const deliveryLogsLoading = ref(false)
const backtestLoading = ref(false)
const ruleToggleLoading = reactive({})
const scheduledToggleLoading = reactive({})
const eventDeleteLoading = reactive({})
const quoteRequestGuard = createLatestRequestGuard()

const form = reactive({
  stockCode: '',
  stockName: '',
  ruleType: 'PRICE',
  conditionType: 'ABOVE',
  targetValue: null,
  enabled: true,
  repeatable: false,
  cooldownMinutes: 30,
  remark: ''
})

const priceConditions = [
  { label: '高于目标价', value: 'ABOVE' },
  { label: '低于目标价', value: 'BELOW' },
  { label: '向上突破', value: 'CROSS_UP' },
  { label: '向下跌破', value: 'CROSS_DOWN' },
  { label: '日内涨幅达到', value: 'CHANGE_PERCENT_UP' },
  { label: '日内跌幅达到', value: 'CHANGE_PERCENT_DOWN' },
  { label: '成交量放大', value: 'VOLUME_SURGE' }
]

const technicalConditions = [
  { label: 'RSI 超买', value: 'RSI_OVERBOUGHT' },
  { label: 'RSI 超卖', value: 'RSI_OVERSOLD' },
  { label: 'MACD 金叉', value: 'MACD_GOLDEN_CROSS' },
  { label: 'MACD 死叉', value: 'MACD_DEATH_CROSS' },
  { label: 'MA5 上穿 MA10', value: 'MA5_CROSS_MA10_UP' },
  { label: 'MA5 下穿 MA10', value: 'MA5_CROSS_MA10_DOWN' },
  { label: 'KDJ 金叉', value: 'KDJ_GOLDEN_CROSS' },
  { label: 'KDJ 死叉', value: 'KDJ_DEATH_CROSS' },
  { label: 'KDJ 超买', value: 'KDJ_OVERBOUGHT' },
  { label: 'KDJ 超卖', value: 'KDJ_OVERSOLD' },
  { label: 'BOLL 触及上轨', value: 'BOLL_UPPER_TOUCH' },
  { label: 'BOLL 触及下轨', value: 'BOLL_LOWER_TOUCH' },
  { label: 'BOLL 突破上轨', value: 'BOLL_BREAK_UPPER' },
  { label: 'BOLL 跌破下轨', value: 'BOLL_BREAK_LOWER' }
]

const eventScopeOptions = [
  { label: '全部', value: 'ALL' },
  { label: '预警触发', value: 'ALERT' },
  { label: '自选股监控', value: 'WATCHLIST' }
]

const conditionOptions = computed(() => form.ruleType === 'TECHNICAL' ? technicalConditions : priceConditions)
const stockFilterDisabled = computed(() => (
  activeTab.value === 'scheduled' || (activeTab.value === 'events' && eventScope.value === 'WATCHLIST')
))
const stockFilterPlaceholder = computed(() => (
  activeTab.value === 'scheduled'
    ? '定时通知不按股票筛选'
    : (stockFilterDisabled.value ? '自选股监控不按股票筛选' : '按股票代码筛选')
))
const percentConditions = new Set(['CHANGE_PERCENT_UP', 'CHANGE_PERCENT_DOWN'])
const targetInputLabel = computed(() => {
  if (form.ruleType === 'TECHNICAL') return '指标阈值'
  if (form.conditionType === 'VOLUME_SURGE') return '放量倍数'
  return percentConditions.has(form.conditionType) ? '涨跌幅阈值' : '目标价格'
})
const repeatText = row => row.repeatable ? `${row.cooldownMinutes || 30}分钟` : '仅一次'

const conditionText = (condition) => ({
  ABOVE: '高于',
  BELOW: '低于',
  CROSS_UP: '向上突破',
  CROSS_DOWN: '向下跌破',
  CHANGE_PERCENT_UP: '日内涨幅达到',
  CHANGE_PERCENT_DOWN: '日内跌幅达到',
  VOLUME_SURGE: '成交量放大',
  RSI_OVERBOUGHT: 'RSI 超买',
  RSI_OVERSOLD: 'RSI 超卖',
  MACD_GOLDEN_CROSS: 'MACD 金叉',
  MACD_DEATH_CROSS: 'MACD 死叉',
  MA5_CROSS_MA10_UP: 'MA5 上穿 MA10',
  MA5_CROSS_MA10_DOWN: 'MA5 下穿 MA10',
  KDJ_GOLDEN_CROSS: 'KDJ 金叉',
  KDJ_DEATH_CROSS: 'KDJ 死叉',
  KDJ_OVERBOUGHT: 'KDJ 超买',
  KDJ_OVERSOLD: 'KDJ 超卖',
  BOLL_UPPER_TOUCH: 'BOLL 触及上轨',
  BOLL_LOWER_TOUCH: 'BOLL 触及下轨',
  BOLL_BREAK_UPPER: 'BOLL 突破上轨',
  BOLL_BREAK_LOWER: 'BOLL 跌破下轨'
}[condition] || condition)

const targetText = (row) => {
  if (!row.targetValue) return row.ruleType === 'TECHNICAL' ? '(默认阈值)' : '-'
  const suffix = percentConditions.has(row.conditionType)
    ? '%'
    : (row.conditionType === 'VOLUME_SURGE' ? '倍' : '')
  return `${formatNumber(row.targetValue)}${suffix}`
}

const formatNumber = (value) => {
  const n = Number(value)
  return Number.isFinite(n) ? n.toFixed(2) : '-'
}

const formatTime = (value) => {
  if (!value) return '-'
  return String(value).replace('T', ' ').slice(0, 19)
}

const formatReturn = (value) => {
  const n = Number(value)
  return Number.isFinite(n) ? `${n.toFixed(2)}%` : '-'
}

const returnClass = (value) => {
  const n = Number(value)
  if (!Number.isFinite(n)) return ''
  if (n > 0) return 'up'
  if (n < 0) return 'down'
  return ''
}

const channelText = (channelId) => ({
  feishu: '飞书',
  wecom: '企业微信',
  dispatcher: '通知配置'
}[channelId] || channelId || '-')

const eventTypeText = (ruleType) => ({
  PRICE: '价格预警',
  TECHNICAL: '技术预警',
  WATCHLIST_DAILY_REPORT: '自选股日报',
  WATCHLIST_RISK_SCAN: '风险扫描'
}[ruleType] || ruleType || '-')

const eventTypeTag = (ruleType) => {
  if (ruleType === 'WATCHLIST_RISK_SCAN') return 'warning'
  if (ruleType === 'WATCHLIST_DAILY_REPORT') return 'primary'
  if (ruleType === 'TECHNICAL') return 'success'
  return 'info'
}

const eventDisplayName = (row) => {
  if (isWatchlistEvent(row.ruleType)) {
    return '自选股'
  }
  return row.stockName || row.stockCode
}

const isWatchlistEvent = (ruleType) => (
  ruleType === 'WATCHLIST_DAILY_REPORT' || ruleType === 'WATCHLIST_RISK_SCAN'
)

const severityText = (severity) => ({
  HIGH: '高风险',
  MEDIUM: '中风险',
  INFO: '信息'
}[severity] || severity || '-')

const severityTag = (severity) => {
  if (severity === 'HIGH') return 'danger'
  if (severity === 'MEDIUM') return 'warning'
  return 'info'
}

const deliveryStatusText = (status) => ({
  SENT: '已送达',
  FAILED: '失败',
  SKIPPED: '已跳过'
}[status] || status || '-')

const deliveryStatusTag = (status) => {
  if (status === 'SENT') return 'success'
  if (status === 'FAILED') return 'danger'
  return 'info'
}

const deliverySummaryText = (status) => ({
  SENT: '已送达',
  FAILED: '失败',
  SKIPPED: '已跳过',
  NOT_SENT: '未送达'
}[status] || status || '-')

const deliverySummaryTag = (status) => {
  if (status === 'SENT') return 'success'
  if (status === 'FAILED') return 'danger'
  return 'info'
}

const readinessTag = (status) => {
  if (status === 'READY') return 'success'
  if (status === 'DISABLED') return 'info'
  return 'warning'
}

const readinessShortText = (status) => ({
  READY: '已就绪',
  DISABLED: '已关闭',
  NO_NOTIFICATION_CONFIG: '未配置通知',
  NO_CHANNEL: '无可用渠道',
  NO_WATCHLIST: '无自选股'
}[status] || status || '-')

const lastScheduledEventText = (event) => {
  if (!event) return '从未发送'
  return `${formatTime(event.createdAt)} · ${event.delivered ? '已送达' : '未送达'}`
}

const loadRules = async () => {
  const request = rulesRequestGuard.issue()
  rulesLoading.value = true
  try {
    const res = await alertApi.listRules({
      stockCode: stockFilter.value || undefined,
      pageNum: rulesPage.value,
      pageSize
    })
    if (!rulesRequestGuard.isCurrent(request)) return
    rulesTotal.value = res.data?.total || 0
    const lastPage = Math.max(1, Math.ceil(rulesTotal.value / pageSize))
    if (rulesPage.value > lastPage) {
      rulesPage.value = lastPage
      return await loadRules()
    }
    rules.value = res.data?.list || []
  } catch (e) {
    if (!rulesRequestGuard.isCurrent(request)) return
    ElMessage.error(e.message || '加载预警规则失败')
  } finally {
    if (rulesRequestGuard.isCurrent(request)) rulesLoading.value = false
  }
}

const loadEvents = async () => {
  const request = eventsRequestGuard.issue()
  eventsLoading.value = true
  try {
    const eventStockFilter = eventScope.value === 'WATCHLIST'
      ? undefined
      : stockFilter.value || undefined
    const res = await alertApi.listEvents({
      stockCode: eventStockFilter,
      eventScope: eventScope.value === 'ALL' ? undefined : eventScope.value,
      pageNum: eventsPage.value,
      pageSize
    })
    if (!eventsRequestGuard.isCurrent(request)) return
    eventsTotal.value = res.data?.total || 0
    const lastPage = Math.max(1, Math.ceil(eventsTotal.value / pageSize))
    if (eventsPage.value > lastPage) {
      eventsPage.value = lastPage
      return await loadEvents()
    }
    events.value = res.data?.list || []
  } catch (e) {
    if (!eventsRequestGuard.isCurrent(request)) return
    ElMessage.error(e.message || '加载通知记录失败')
  } finally {
    if (eventsRequestGuard.isCurrent(request)) eventsLoading.value = false
  }
}

const loadScheduledNotifications = async () => {
  scheduledLoading.value = true
  try {
    const res = await alertApi.listScheduledNotifications()
    scheduledNotifications.value = res.data || []
  } catch (e) {
    ElMessage.error(e.message || '加载定时通知失败')
  } finally {
    scheduledLoading.value = false
  }
}

const loadAll = async () => {
  await Promise.all([loadRules(), loadEvents(), loadScheduledNotifications()])
}

const resetFilters = () => {
  rulesPage.value = 1
  eventsPage.value = 1
  loadAll()
}

const resetEventPage = () => {
  eventsPage.value = 1
  loadEvents()
}

const resetForm = () => {
  quoteRequestGuard.invalidate()
  selectedStock.value = null
  autoFilledTargetPrice.value = null
  previousConditionType.value = 'ABOVE'
  Object.assign(form, {
    stockCode: '',
    stockName: '',
    ruleType: 'PRICE',
    conditionType: 'ABOVE',
    targetValue: null,
    enabled: true,
    repeatable: false,
    cooldownMinutes: 30,
    remark: ''
  })
}

const autofillTargetPrice = value => {
  const price = toPositivePrice(value)
  if (price && shouldAutofillAlertTarget({
    editing: Boolean(editingRule.value),
    ruleType: form.ruleType,
    conditionType: form.conditionType,
    targetValue: form.targetValue
  })) {
    form.targetValue = price
    autoFilledTargetPrice.value = price
  }
}

const markTargetAsManual = () => {
  autoFilledTargetPrice.value = null
}

const resolveSelectedStockQuote = async (stockCode, lookupVersion) => {
  try {
    const response = await marketApi.getQuote(stockCode)
    if (!quoteRequestGuard.isCurrent(lookupVersion) || form.stockCode !== stockCode) return

    const quote = response.data || {}
    const enrichedStock = mergeSelectedStockQuote(selectedStock.value, quote)
    selectedStock.value = enrichedStock
    form.stockCode = enrichedStock.stockCode
    form.stockName = enrichedStock.stockName
    autofillTargetPrice(enrichedStock.price)
  } catch {
    // The selected stock remains valid even when the optional quote enrichment fails.
  }
}

const onStockSelected = stock => {
  const lookupVersion = quoteRequestGuard.issue()
  if (isAutoFilledAlertTarget(form.targetValue, autoFilledTargetPrice.value)) {
    form.targetValue = null
  }
  autoFilledTargetPrice.value = null
  if (!stock) {
    selectedStock.value = null
    form.stockCode = ''
    form.stockName = ''
    return
  }

  const stockCode = String(stock.stockCode || stock.code || '').trim()
  if (!stockCode) return
  const stockName = String(stock.stockName || stock.name || stockCode).trim()
  selectedStock.value = {
    ...stock,
    stockCode,
    stockName
  }
  form.stockCode = stockCode
  form.stockName = stockName
  autofillTargetPrice(stock.price)

  if (!toPositivePrice(stock.price)) {
    resolveSelectedStockQuote(stockCode, lookupVersion)
  }
}

const onRuleTypeChange = () => {
  form.conditionType = form.ruleType === 'TECHNICAL' ? 'RSI_OVERBOUGHT' : 'ABOVE'
  previousConditionType.value = form.conditionType
  autoFilledTargetPrice.value = null
  form.targetValue = null
  autofillTargetPrice(selectedStock.value?.price)
}

const onConditionChange = conditionType => {
  const shouldReset = shouldResetAlertTarget(
    form.ruleType,
    previousConditionType.value,
    conditionType
  )
  previousConditionType.value = conditionType
  if (!shouldReset) return

  autoFilledTargetPrice.value = null
  if (percentConditions.has(conditionType)) {
    form.targetValue = 5
  } else if (conditionType === 'VOLUME_SURGE') {
    form.targetValue = 2
  } else {
    form.targetValue = null
    autofillTargetPrice(selectedStock.value?.price)
  }
}

const openCreateDialog = (prefill = null) => {
  editingRule.value = null
  resetForm()
  if (prefill?.stockCode) {
    onStockSelected(prefill)
  }
  dialogVisible.value = true
}

const openCreateDialogFromRoute = () => {
  const stockCode = Array.isArray(route.query.stockCode) ? route.query.stockCode[0] : route.query.stockCode
  if (!stockCode) return

  const stockName = Array.isArray(route.query.stockName) ? route.query.stockName[0] : route.query.stockName
  const priceValue = Array.isArray(route.query.price) ? route.query.price[0] : route.query.price
  const price = Number(priceValue)
  stockFilter.value = stockCode
  openCreateDialog({
    stockCode,
    stockName: stockName || stockCode,
    price: Number.isFinite(price) && price > 0 ? Number(price.toFixed(2)) : 0
  })
}

const editRule = (rule) => {
  quoteRequestGuard.invalidate()
  editingRule.value = rule
  autoFilledTargetPrice.value = null
  previousConditionType.value = rule.conditionType
  selectedStock.value = {
    stockCode: rule.stockCode,
    stockName: rule.stockName || rule.stockCode
  }
  Object.assign(form, {
    stockCode: rule.stockCode,
    stockName: rule.stockName,
    ruleType: rule.ruleType || 'PRICE',
    conditionType: rule.conditionType,
    targetValue: rule.targetValue === null || rule.targetValue === undefined ? null : Number(rule.targetValue),
    enabled: rule.enabled,
    repeatable: Boolean(rule.repeatable),
    cooldownMinutes: rule.cooldownMinutes || 30,
    remark: rule.remark || ''
  })
  dialogVisible.value = true
}

const saveRule = async () => {
  if (!form.stockCode) {
    ElMessage.warning('请先选择股票')
    return
  }
  if (!form.conditionType || (form.ruleType === 'PRICE' && !form.targetValue)) {
    ElMessage.warning('请填写触发条件和目标值')
    return
  }
  saving.value = true
  try {
    const payload = {
      ...form,
      targetValue: form.targetValue === null || form.targetValue === undefined || form.targetValue === ''
        ? null
        : Number(form.targetValue)
    }
    if (editingRule.value) {
      await alertApi.updateRule(editingRule.value.id, payload)
    } else {
      await alertApi.createRule(payload)
    }
    ElMessage.success('已保存')
    dialogVisible.value = false
    await loadRules()
  } catch (e) {
    ElMessage.error(e.message || '保存失败')
  } finally {
    saving.value = false
  }
}

const toggleRule = async (rule, enabled) => {
  ruleToggleLoading[rule.id] = true
  try {
    await alertApi.toggleRule(rule.id, enabled)
    ElMessage.success(enabled ? '已启用' : '已停用')
    await loadRules()
  } catch (e) {
    revertRuleEnabled(rules.value, rule.id, enabled)
    ElMessage.error(e.message || '操作失败')
  } finally {
    delete ruleToggleLoading[rule.id]
  }
}

const handleRuleAction = (command, rule) => {
  if (command === 'edit') {
    editRule(rule)
  } else if (command === 'backtest') {
    openBacktest(rule)
  } else if (command === 'reset') {
    resetRule(rule)
  } else if (command === 'delete') {
    deleteRule(rule)
  }
}

const toggleScheduledTask = async (task, enabled) => {
  scheduledToggleLoading[task.taskId] = true
  try {
    const res = await alertApi.toggleScheduledNotification(task.taskId, enabled)
    const index = scheduledNotifications.value.findIndex(item => item.taskId === task.taskId)
    if (index >= 0) {
      scheduledNotifications.value[index] = res.data
    }
    ElMessage.success(enabled ? '已开启，下次运行生效' : '已关闭')
  } catch (e) {
    task.enabled = !enabled
    ElMessage.error(e.message || '操作失败')
  } finally {
    delete scheduledToggleLoading[task.taskId]
  }
}

const openScheduledRecords = async () => {
  activeTab.value = 'events'
  eventScope.value = 'WATCHLIST'
  stockFilter.value = ''
  eventsPage.value = 1
  await loadEvents()
}

const resetRule = async (rule) => {
  try {
    await alertApi.resetRule(rule.id)
    ElMessage.success('已重置，规则将重新进入监控')
    await loadRules()
  } catch (e) {
    ElMessage.error(e.message || '重置失败')
  }
}

const deleteRule = async (rule) => {
  try {
    await ElMessageBox.confirm(`确认删除 ${rule.stockName || rule.stockCode} 的预警？`, '删除预警', {
      type: 'warning'
    })
    await alertApi.deleteRule(rule.id)
    ElMessage.success('已删除')
    await loadRules()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(e.message || '删除失败')
  }
}

const openDeliveryLogs = async (event) => {
  selectedEvent.value = event
  deliveryDialogVisible.value = true
  deliveryLogsLoading.value = true
  try {
    const res = await alertApi.listDeliveryLogs(event.id)
    deliveryLogs.value = res.data || []
  } catch (e) {
    deliveryLogs.value = []
    ElMessage.error(e.message || '加载投递明细失败')
  } finally {
    deliveryLogsLoading.value = false
  }
}

const openEventDetail = (event) => {
  selectedEventDetail.value = event
  eventDetailDialogVisible.value = true
}

const deleteEvent = async (event) => {
  try {
    await ElMessageBox.confirm(
      `确认删除“${event.title}”这条通知记录？关联的投递明细也会一并删除。`,
      '删除通知记录',
      {
        type: 'warning',
        confirmButtonText: '删除',
        cancelButtonText: '取消'
      }
    )
    eventDeleteLoading[event.id] = true
    await alertApi.deleteEvent(event.id)
    if (selectedEvent.value?.id === event.id) {
      deliveryDialogVisible.value = false
      selectedEvent.value = null
      deliveryLogs.value = []
    }
    if (selectedEventDetail.value?.id === event.id) {
      eventDetailDialogVisible.value = false
      selectedEventDetail.value = null
    }
    ElMessage.success('通知记录已删除')
    await loadEvents()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') {
      ElMessage.error(e.message || '删除通知记录失败')
    }
  } finally {
    delete eventDeleteLoading[event.id]
  }
}

const openBacktest = async (rule) => {
  selectedRule.value = rule
  backtestDialogVisible.value = true
  backtestLoading.value = true
  backtestResult.value = null
  try {
    const res = await alertApi.backtestRule(rule.id, { days: 250 })
    backtestResult.value = res.data
  } catch (e) {
    ElMessage.error(e.message || '回测失败')
  } finally {
    backtestLoading.value = false
  }
}

const isMobileView = ref(isMobileViewport(window.innerWidth))
const onViewportResize = () => { isMobileView.value = isMobileViewport(window.innerWidth) }

onMounted(() => {
  window.addEventListener('resize', onViewportResize)
  openCreateDialogFromRoute()
  loadAll()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onViewportResize)
  rulesRequestGuard.invalidate()
  eventsRequestGuard.invalidate()
  quoteRequestGuard.invalidate()
})

watch(() => route.query.stockCode, () => {
  openCreateDialogFromRoute()
  resetFilters()
})
</script>

<style scoped>
.list-pagination {
  margin-top: 16px;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 4px;
}

.alerts-page {
  min-height: 100%;
  color: var(--text-primary);
}

.toolbar {
  display: flex;
  gap: 10px;
  align-items: center;
  margin-bottom: 12px;
}

.alerts-tabs {
  background: var(--bg-secondary);
  border: 1px solid var(--border-primary);
  border-radius: 12px;
  padding: 12px;
}

.data-table {
  width: 100%;
}

.rule-list {
  display: none;
}

.rule-status-cell,
.rule-monitor-state,
.rule-card-badges {
  display: flex;
  align-items: center;
  gap: 7px;
}

.rule-status-cell {
  flex-wrap: wrap;
}

.rule-monitor-state {
  color: var(--text-secondary);
  font-size: 12px;
  white-space: nowrap;
}

.rule-list-main {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.rule-stock-line {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}

.rule-stock-name {
  overflow: hidden;
  color: var(--text-primary);
  font-size: 15px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rule-stock-code {
  color: var(--text-tertiary);
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 12px;
  white-space: nowrap;
}

.rule-card-badges {
  flex-shrink: 0;
  flex-wrap: wrap;
  justify-content: flex-end;
}

.rule-list-sub {
  margin-top: 7px;
  color: var(--text-secondary);
  font-size: 13px;
}

.rule-summary-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin-top: 12px;
}

.rule-summary-item {
  min-width: 0;
  padding: 9px 10px;
  border: 1px solid var(--glass-border);
  border-radius: 10px;
  background: var(--glass-bg);
  color: var(--text-primary);
  font-size: 13px;
}

.rule-summary-label {
  display: block;
  margin-bottom: 4px;
  color: var(--text-tertiary);
  font-size: 12px;
}

.rule-card-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 12px;
}

.event-toolbar {
  display: flex;
  justify-content: flex-start;
  margin-bottom: 10px;
}

/* ---------- Scheduled notification tasks ---------- */
.scheduled-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.scheduled-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 14px 12px;
  border: 1px solid var(--border-secondary);
  border-radius: 8px;
  background: var(--bg-secondary);
}

.scheduled-main {
  min-width: 0;
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 7px;
}

.scheduled-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.scheduled-title {
  color: var(--text-primary);
  font-size: 14px;
  font-weight: 700;
}

.scheduled-main p {
  margin: 0;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.5;
}

.scheduled-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 14px;
  color: var(--text-tertiary);
  font-size: 12px;
}

.scheduled-actions {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-shrink: 0;
}

.scheduled-switch {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--text-tertiary);
  font-size: 12px;
  white-space: nowrap;
}

/* ---------- Compact Flex List (events) ---------- */
.event-list {
  display: flex;
  flex-direction: column;
}

.event-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  border-bottom: 1px solid var(--border-secondary);
  transition: background 0.12s ease;
  border-radius: 4px;
}

.event-item:hover {
  background: var(--bg-hover);
}

.event-item:last-child {
  border-bottom: none;
}

.event-stock {
  min-width: 128px;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.event-type-tag {
  align-self: flex-start;
}

.event-stock .name {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
}

.event-stock .code {
  font-size: 11px;
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
}

.event-body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.event-title {
  font-size: 13px;
  color: var(--text-primary);
  font-weight: 500;
}

.event-message {
  font-size: 12px;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.event-message-watchlist {
  display: -webkit-box;
  white-space: pre-line;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
}

.event-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.event-time {
  font-size: 11px;
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.stock-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.stock-cell small {
  color: var(--text-tertiary);
  font-size: 12px;
}

.condition-text {
  margin-left: 8px;
}

.repeat-row {
  display: flex;
  align-items: center;
  gap: 10px;
}

.muted {
  color: var(--text-tertiary);
  font-size: 12px;
}

.event-detail {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.event-detail-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  color: var(--text-secondary);
  font-size: 12px;
}

.event-detail pre {
  margin: 0;
  padding: 12px;
  color: var(--text-primary);
  background: var(--bg-secondary);
  border: 1px solid var(--border-secondary);
  border-radius: 8px;
  white-space: pre-wrap;
  word-break: break-word;
  font-family: inherit;
  font-size: 13px;
  line-height: 1.7;
}

.backtest-summary {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 14px;
}

.summary-item {
  border: 1px solid var(--border-primary);
  border-radius: 10px;
  padding: 10px;
  background: var(--bg-secondary);
}

.summary-item span {
  display: block;
  font-size: 12px;
  color: var(--text-secondary);
  margin-bottom: 4px;
}

.summary-item strong,
.up {
  color: var(--stock-up);
}

.down {
  color: var(--stock-down);
}

@media (max-width: 1180px) {
  .rule-table {
    display: none;
  }

  .rule-list {
    display: flex;
    flex-direction: column;
    border-top: 1px solid var(--border-secondary);
  }

  .rule-list-item {
    padding: 14px 0;
    border-bottom: 1px solid var(--border-secondary);
  }
}

@media (max-width: 640px) {
  .toolbar,
  .event-item,
  .event-meta,
  .scheduled-item,
  .scheduled-actions {
    align-items: stretch;
  }

  .event-item,
  .scheduled-item {
    flex-direction: column;
  }

  .toolbar,
  .event-meta,
  .scheduled-actions,
  .scheduled-switch {
    flex-wrap: wrap;
  }

  .event-stock {
    min-width: 0;
  }

  .scheduled-switch {
    white-space: normal;
  }

  .rule-list-main,
  .rule-card-footer {
    align-items: flex-start;
    flex-direction: column;
  }

  .rule-stock-line {
    align-items: flex-start;
    flex-direction: column;
    gap: 2px;
  }

  .rule-card-badges {
    justify-content: flex-start;
  }

  .rule-summary-grid {
    grid-template-columns: 1fr;
  }

  .rule-card-footer {
    gap: 10px;
  }

  .backtest-summary {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
