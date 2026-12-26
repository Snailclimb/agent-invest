<template>
  <el-drawer
    v-model="visible"
    :title="event?.stockCode + ' ' + (event?.stockName || '') + ' 分析详情'"
    size="min(480px, 100vw)"
    destroy-on-close
  >
    <template v-if="event">
      <AnalysisQualityNotice :quality="event.qualityCheck" />
      <el-descriptions :column="mobileViewport ? 1 : 2" border size="small">
        <el-descriptions-item label="分析时间" :span="2">{{ event.analysisTime }}</el-descriptions-item>
        <el-descriptions-item label="观点">
          <span :class="stanceClass(event.stance)">{{ stanceLabel(event.stance) }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="动作">{{ event.action || '-' }}</el-descriptions-item>
        <el-descriptions-item label="采纳的置信度">{{ event.confidence ?? '-' }}</el-descriptions-item>
        <el-descriptions-item label="周期">{{ event.horizonDays ? event.horizonDays + ' 根日 K' : '-' }}</el-descriptions-item>
        <el-descriptions-item label="参考价">{{ event.entryPrice ?? '-' }}</el-descriptions-item>
        <el-descriptions-item label="目标价">{{ event.targetPrice ?? '-' }}</el-descriptions-item>
        <el-descriptions-item label="止损价">{{ event.stopLossPrice ?? '-' }}</el-descriptions-item>
        <el-descriptions-item label="策略">{{ event.strategyName || '-' }}</el-descriptions-item>
      </el-descriptions>

      <div v-if="event.coreThesis" class="section">
        <div class="section-title">核心论点</div>
        <div class="section-text">{{ event.coreThesis }}</div>
      </div>

      <div v-if="event.riskPoints?.length" class="section">
        <div class="section-title">风险点</div>
        <ul>
          <li v-for="(r, i) in event.riskPoints" :key="i">{{ r }}</li>
        </ul>
      </div>

      <div v-if="event.watchPoints?.length" class="section">
        <div class="section-title">观察点</div>
        <div class="watch-list">
          <div v-for="(w, i) in event.watchPoints" :key="i" class="watch-item">
            <span>{{ w }}</span>
            <el-button size="small" link type="primary" @click="openAlertDraft(w)">创建预警</el-button>
          </div>
        </div>
      </div>

      <div v-if="hasJudgeDecision" class="section">
        <el-divider>Judge 采纳说明</el-divider>
        <div class="judge-row" v-if="judgeList('adoptedDebaters').length">
          <span class="judge-label">采纳</span>
          <el-tag v-for="item in judgeList('adoptedDebaters')" :key="item" size="small" type="success">{{ item }}</el-tag>
        </div>
        <div class="judge-row" v-if="judgeList('rejectedDebaters').length">
          <span class="judge-label">驳回</span>
          <el-tag v-for="item in judgeList('rejectedDebaters')" :key="item" size="small" type="info">{{ item }}</el-tag>
        </div>
        <div v-if="judgeList('coreDisagreements').length" class="judge-block">
          <div class="section-subtitle">核心分歧</div>
          <ul>
            <li v-for="(item, idx) in judgeList('coreDisagreements')" :key="idx">{{ item }}</li>
          </ul>
        </div>
        <div v-if="judgeDecision.rationale" class="section-text">{{ judgeDecision.rationale }}</div>
        <div v-if="hasFinalWeights" class="judge-row">
          <span class="judge-label">权重</span>
          <el-tag
            v-for="(weight, debaterId) in judgeDecision.finalWeights"
            :key="debaterId"
            size="small"
          >
            {{ debaterId }} {{ formatWeight(weight) }}
          </el-tag>
        </div>
        <el-alert
          v-if="judgeDecision.parseError"
          :title="judgeDecision.parseError"
          type="warning"
          show-icon
          :closable="false"
        />
      </div>

      <div v-if="hasEvidenceCoverage" class="section">
        <el-divider>证据覆盖</el-divider>
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="快照时间">{{ evidence.snapshotAt || '-' }}</el-descriptions-item>
          <el-descriptions-item label="行情时间">{{ evidence.quoteTime || evidence.dataAsOf || '-' }}</el-descriptions-item>
          <el-descriptions-item label="K 线范围">{{ rangeText(evidence.klineStartDate, evidence.klineEndDate, evidence.klineCount) }}</el-descriptions-item>
          <el-descriptions-item label="研报范围">{{ rangeText(evidence.researchReportStartDate, evidence.researchReportEndDate, evidence.researchReportCount) }}</el-descriptions-item>
          <el-descriptions-item label="股吧范围">{{ rangeText(evidence.gubaPostStartTime, evidence.gubaPostEndTime, evidence.gubaPostCount) }}</el-descriptions-item>
          <el-descriptions-item label="研究时效">{{ freshnessText }}</el-descriptions-item>
          <el-descriptions-item label="舆情状态">{{ evidence.sentimentDataStatus || '-' }}</el-descriptions-item>
        </el-descriptions>
      </div>

      <template v-if="event.verificationStatus">
        <el-divider>验证结果</el-divider>
        <el-descriptions :column="mobileViewport ? 1 : 2" border size="small">
          <el-descriptions-item label="验证状态">
            <el-tag :type="verifyStatusType(event.verificationStatus)" size="small">
              {{ verifyStatusLabel(event.verificationStatus) }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="验证时间">{{ event.verifiedAt || '-' }}</el-descriptions-item>
          <el-descriptions-item label="收盘价">{{ event.closePrice ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="标的区间收益">
            <span v-if="event.returnPct != null" :class="returnClass(event.returnPct)">{{ formatPct(event.returnPct) }}</span>
            <span v-else>-</span>
          </el-descriptions-item>
          <el-descriptions-item label="方向命中">
            <el-tag v-if="event.directionHit != null" :type="event.directionHit ? 'success' : 'danger'" size="small">
              {{ event.directionHit ? '命中' : '未命中' }}
            </el-tag>
            <span v-else>-</span>
          </el-descriptions-item>
          <el-descriptions-item label="评分">{{ event.score ?? '-' }}</el-descriptions-item>
        </el-descriptions>
        <AnalysisReturnComparison :verification="event" />
      </template>

      <div class="drawer-actions">
        <el-button size="small" @click="exportMarkdown">导出 Markdown</el-button>
        <el-button size="small" type="primary" @click="viewSession">查看原始会话</el-button>
      </div>
    </template>
  </el-drawer>

  <el-dialog
    v-model="draftDialogVisible"
    title="创建预警草稿"
    width="min(420px, calc(100vw - 24px))"
    destroy-on-close
  >
    <el-form :model="draftForm" label-width="92px">
      <el-form-item label="股票">
        <span>{{ draftForm.stockName || draftForm.stockCode }}</span>
      </el-form-item>
      <el-form-item label="来源">
        <div class="draft-source">{{ draftForm.sourceText }}</div>
      </el-form-item>
      <el-form-item label="类型">
        <el-radio-group v-model="draftForm.ruleType">
          <el-radio-button label="PRICE">价格</el-radio-button>
          <el-radio-button label="TECHNICAL">技术</el-radio-button>
        </el-radio-group>
      </el-form-item>
      <el-form-item label="触发条件">
        <el-select v-model="draftForm.conditionType" style="width: 100%">
          <el-option
            v-for="option in draftConditionOptions"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
      </el-form-item>
      <el-form-item :label="targetInputLabel">
        <el-input-number
          v-model="draftForm.targetValue"
          :precision="2"
          :step="1"
          :min="0"
          style="width: 100%"
        />
      </el-form-item>
      <el-form-item label="备注">
        <el-input v-model="draftForm.remark" type="textarea" :rows="3" />
      </el-form-item>
      <el-alert
        v-if="draftReason"
        :title="draftReason"
        type="info"
        show-icon
        :closable="false"
      />
    </el-form>
    <template #footer>
      <el-button @click="draftDialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="draftSaving" @click="createAlertRule">创建预警</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { useMobileViewport } from '@/composables/useMobileViewport'
const mobileViewport = useMobileViewport()
import AnalysisReturnComparison from '@/components/AnalysisReturnComparison.vue'
import AnalysisQualityNotice from '@/components/AnalysisQualityNotice.vue'
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { analysisApi } from '@/api/analysis'
import { alertApi } from '@/api/alert'
import { stanceClass } from '@/utils/analysisReviewPresentation'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  event: { type: Object, default: null }
})
const emit = defineEmits(['update:modelValue'])

const router = useRouter()
const draftDialogVisible = ref(false)
const draftSaving = ref(false)
const draftReason = ref('')
const draftForm = reactive({
  stockCode: '',
  stockName: '',
  ruleType: 'PRICE',
  conditionType: 'CROSS_UP',
  targetValue: null,
  remark: '',
  sourceText: ''
})
const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})
const judgeDecision = computed(() => props.event?.judgeDecision || {})
const evidence = computed(() => props.event?.evidenceCoverage || {})
const hasJudgeDecision = computed(() => Object.keys(judgeDecision.value || {}).length > 0)
const hasFinalWeights = computed(() => {
  const weights = judgeDecision.value?.finalWeights || {}
  return Object.keys(weights).length > 0
})
const hasEvidenceCoverage = computed(() => {
  const value = evidence.value || {}
  return Object.values(value).some(v => v !== null && v !== undefined && v !== '')
})
const freshnessText = computed(() => {
  const parts = []
  if (evidence.value?.researchFreshnessLevel) parts.push(evidence.value.researchFreshnessLevel)
  if (evidence.value?.researcherFreshnessSummary) parts.push(evidence.value.researcherFreshnessSummary)
  return parts.length ? parts.join('，') : '-'
})

const STANCE_LABEL = { BULLISH: '看多', BEARISH: '看空', NEUTRAL: '中性' }
const VERIFY_LABEL = { PENDING: '待验证', VERIFIED: '已验证', SKIPPED: '数据不足', FAILED: '验证异常' }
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
const percentConditions = new Set(['CHANGE_PERCENT_UP', 'CHANGE_PERCENT_DOWN'])
const draftConditionOptions = computed(() => draftForm.ruleType === 'TECHNICAL' ? technicalConditions : priceConditions)
const targetInputLabel = computed(() => {
  if (draftForm.ruleType === 'TECHNICAL') return '指标阈值'
  if (draftForm.conditionType === 'VOLUME_SURGE') return '放量倍数'
  return percentConditions.has(draftForm.conditionType) ? '涨跌幅阈值' : '目标价格'
})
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
const judgeList = (key) => Array.isArray(judgeDecision.value?.[key]) ? judgeDecision.value[key] : []
const formatWeight = (value) => {
  const num = Number(value)
  if (Number.isNaN(num)) return value
  return num <= 1 ? (num * 100).toFixed(0) + '%' : num.toFixed(2)
}
const rangeText = (start, end, count) => {
  const range = start && end ? `${start} 至 ${end}` : (start || end || '-')
  return count ? `${range}（${count} 条）` : range
}

const openAlertDraft = async (watchPoint) => {
  if (!props.event?.stockCode || !watchPoint) return
  try {
    const res = await alertApi.draftFromWatchPoint({
      stockCode: props.event.stockCode,
      stockName: props.event.stockName,
      watchPoint
    })
    const draft = res.data || {}
    Object.assign(draftForm, {
      stockCode: draft.stockCode || props.event.stockCode,
      stockName: draft.stockName || props.event.stockName,
      ruleType: draft.ruleType || 'PRICE',
      conditionType: draft.conditionType || 'CROSS_UP',
      targetValue: draft.targetValue ?? null,
      remark: draft.remark || `来自分析观察点：${watchPoint}`,
      sourceText: draft.sourceText || watchPoint
    })
    draftReason.value = draft.suggestionReason || ''
    draftDialogVisible.value = true
  } catch (e) {
    ElMessage.error(e.message || '生成预警草稿失败')
  }
}

const createAlertRule = async () => {
  if (draftForm.ruleType === 'PRICE' && !draftForm.targetValue) {
    ElMessage.warning('价格预警需要补充目标值')
    return
  }
  draftSaving.value = true
  try {
    await alertApi.createRule({
      stockCode: draftForm.stockCode,
      stockName: draftForm.stockName,
      ruleType: draftForm.ruleType,
      conditionType: draftForm.conditionType,
      targetValue: draftForm.targetValue,
      enabled: true,
      repeatable: false,
      cooldownMinutes: 30,
      remark: draftForm.remark
    })
    ElMessage.success('预警已创建')
    draftDialogVisible.value = false
  } catch (e) {
    ElMessage.error(e.message || '创建预警失败')
  } finally {
    draftSaving.value = false
  }
}

const exportMarkdown = async () => {
  if (!props.event?.sessionId) return
  try {
    const res = await analysisApi.exportMarkdownReport(props.event.sessionId)
    const content = res.data || ''
    const blob = new Blob([content], { type: 'text/markdown;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `${props.event.stockCode || 'analysis'}-${props.event.sessionId}.md`
    link.click()
    URL.revokeObjectURL(url)
  } catch (e) {
    console.error('export failed', e)
  }
}

const viewSession = () => {
  if (!props.event?.sessionId) return
  visible.value = false
  router.push({ path: '/history', query: { sessionId: props.event.sessionId } })
}
</script>

<style scoped>
.section { margin-top: 12px; }
.section-title { font-size: 13px; font-weight: 600; color: var(--el-text-color-primary); margin-bottom: 4px; }
.section-subtitle { font-size: 12px; font-weight: 600; color: var(--el-text-color-regular); margin-bottom: 4px; }
.section-text { font-size: 13px; color: var(--el-text-color-regular); line-height: 1.6; }
ul { padding-left: 18px; margin: 4px 0; font-size: 13px; color: var(--el-text-color-regular); }
li { margin-bottom: 2px; }
.watch-list { display: flex; flex-direction: column; gap: 6px; }
.watch-item {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  font-size: 13px;
  color: var(--el-text-color-regular);
  line-height: 1.5;
}
.watch-item span { flex: 1; min-width: 0; }
.draft-source {
  font-size: 13px;
  color: var(--el-text-color-regular);
  line-height: 1.5;
}
.judge-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 8px;
}
.judge-label {
  min-width: 36px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.judge-block {
  margin-bottom: 8px;
}

.drawer-actions { margin-top: 16px; display: flex; gap: 8px; }

.text-danger { color: #f56c6c; }
.text-success { color: #05b195; }
.text-muted { color: #909399; }
</style>
