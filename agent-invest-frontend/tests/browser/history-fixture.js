// Uses the actual History view; all API calls are isolated from real user data.
import { computed, createApp, h, provide, ref } from 'vue'
import { createRouter, createMemoryHistory } from 'vue-router'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import 'element-plus/dist/index.css'
import '../../src/style.css'
import History from '../../src/views/History.vue'
import { analysisApi } from '../../src/api/analysis'
import { useTheme } from '../../src/composables/useTheme'
window.ElMessage = ElMessage
window.ElMessageBox = ElMessageBox
let scenario = 'incomplete'
const base = { schemaVersion: 1, complete: true, incompleteReasons: [], codeVersion: 'a'.repeat(40), capturedAt: '2026-10-06T00:00:00Z', executedRoles: ['TECHNICAL_ANALYST'], evidence: { 'prompt:ROLE': {}, 'skill:one': {}, 'model:call': {} } }
const snapshots = { complete: base, liveQuote: base, incomplete: { ...base, complete: false, incompleteReasons: ['CONTENT_TRUNCATED', 'USAGE_INCOMPLETE', 'CODE_VERSION_UNKNOWN', 'FUTURE_REASON'] }, legacy: null, unsupported: { schemaVersion: 2, complete: true } }
for (const method of Object.keys(analysisApi)) analysisApi[method] = async () => { throw Error('隔离验收禁止真实请求') }
const reasonByScenario = { rateLimited: 'RATE_LIMITED', incompatibleBasis: 'INCOMPATIBLE_BASIS', viewer: 'RATE_LIMITED' }
const firstFailureAt = '2026-10-06T00:00:00Z'
const diagnosticsByScenario = {
  rateLimited: {
    outcome: 'rate_limited', source: 'EastMoney', reason: 'local_rate_limit',
    firstFailureAt, latestFailureAt: '2026-10-06T00:00:15Z', suggestedRetryAt: '2026-10-06T00:01:00Z'
  },
  incompatibleBasis: { outcome: 'incompatible_basis', source: 'Sina', firstFailureAt, latestFailureAt: firstFailureAt },
  viewer: { outcome: 'rate_limited', firstFailureAt: '2026-10-06T08:00:00' }
}
const referenceCheck = { field: 'entryPrice', status: 'MATCH', claimedValue: 10, evidenceValue: 10, evidenceId: 'frozen-reference' }
const quoteChecks = [
  { field: 'price', status: 'MATCH', claimedValue: 10, evidenceValue: 10, evidenceId: 'RESEARCHER:quote-1' },
  { field: 'changePercent', status: 'MISMATCH', claimedValue: 1, evidenceValue: 2, evidenceId: 'TECHNICAL_ANALYST:quote-1' },
  { field: 'pe', status: 'MATCH', claimedValue: 15, evidenceValue: 15, evidenceId: 'RESEARCHER:quote-1' },
  { field: 'pe', status: 'MATCH', claimedValue: 18, evidenceValue: 18, evidenceId: 'TECHNICAL_ANALYST:missing-quote' },
  referenceCheck
]
const qualityByScenario = {
  complete: {
    entryPrice: 10,
    qualityCheck: { status: 'CONFLICT', checks: quoteChecks },
    referenceQuote: { source: 'toolEvidence', capturedAt: '2026-10-06T10:01:00', evidenceId: 'RESEARCHER:quote-1' }
  },
  liveQuote: {
    entryPrice: 10,
    qualityCheck: { status: 'MATCHED', checks: [referenceCheck], structuredActionAccepted: true },
    referenceQuote: { source: 'Sina', quotedAt: '2026-10-06T10:00:00' }
  }
}
analysisApi.listHistory = async () => ({
  data: {
    list: [{
      id: 'fixture-session', stockCode: 'TEST', stockName: '隔离样本',
      sessionStatus: 'COMPLETED', createdAt: '2026-10-06T08:00:00',
      outputs: { requestedRoles: ['TECHNICAL_ANALYST'], executionSnapshot: snapshots[scenario], agentOutputs: {} },
      verificationSummary: qualityByScenario[scenario] || (reasonByScenario[scenario] && {
        verificationStatus: 'FAILED', failureReason: reasonByScenario[scenario],
        failureDiagnostics: diagnosticsByScenario[scenario],
        entryPrice: 10, stance: 'BEARISH'
      })
    }],
    total: 1
  }
})
let retried = false
analysisApi.retryVerification = async sessionId => {
  if (sessionId !== 'fixture-session' || scenario !== 'rateLimited') throw Error('补跑了非预期记录')
  if (!retried) {
    retried = true
    return { data: {
      status: 'FAILED', failureReason: 'RATE_LIMITED', failureDiagnostics: {
        outcome: 'rate_limited', source: 'BaiduKLine', reason: 'upstream_cooldown',
        firstFailureAt, latestFailureAt: '2026-10-06T00:03:00Z', suggestedRetryAt: '2026-10-06T00:05:00Z'
      }
    } }
  }
  return { data: { status: 'VERIFIED', entryPrice: 10, returnPct: -10, directionHit: true, score: 80 } }
}
let deferredEvidenceRequests = null
window.historyEvidenceFixture = {
  defer: () => { deferredEvidenceRequests = [] },
  count: () => deferredEvidenceRequests.length,
  settle: (index, outcome) => {
    const { resolve, reject, result } = deferredEvidenceRequests[index]
    if (outcome === 'error') {
      reject(new Error('旧证据请求失败'))
    } else {
      resolve(outcome === 'empty' ? { data: { items: [] } } : result)
    }
    return new Promise(done => requestAnimationFrame(done))
  },
  resume: () => { deferredEvidenceRequests = null }
}
analysisApi.getEvidence = async () => {
  const items = scenario === 'complete' ? [
    {
      roleCode: 'TECHNICAL_ANALYST', toolCallId: 'quote-1', toolName: 'get_stock_quote',
      status: 'SUCCESS', completedAt: '2026-10-06T10:02:00', output: '技术分析师的涨跌幅证据'
    },
    {
      roleCode: 'RESEARCHER', toolCallId: 'quote-1', toolName: 'get_stock_quote',
      status: 'SUCCESS', completedAt: '2026-10-06T10:01:00', output: '研究员的价格证据'
    }
  ] : []
  const result = { data: { items, totalCalls: items.length, succeededCalls: items.length } }
  if (deferredEvidenceRequests) {
    return new Promise((resolve, reject) => deferredEvidenceRequests.push({ resolve, reject, result }))
  }
  return result
}
analysisApi.getSkillReview = async () => ({ data: { totalSkills: 0 } })
const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/', component: { render: () => null } }] })
createApp({ setup() {
  const current = ref(scenario)
  provide('isAdmin', computed(() => current.value !== 'viewer'))
  const { toggleTheme } = useTheme()
  const button = (label, fn) => h('button', { onClick: fn, style: 'margin:4px;padding:8px' }, label)
  return () => h('div', [h('nav', [
    ...Object.entries({ incomplete: '不完整记录', complete: '完整记录', liveQuote: '实时报价记录', legacy: '旧记录', unsupported: '新版本记录', rateLimited: '限流记录', incompatibleBasis: '口径记录', viewer: '普通用户' }).map(([key, label]) => button(label, () => { scenario = key; current.value = key })),
    button('明暗切换', toggleTheme),
  ]), h(History, { key: current.value })])
} }).use(ElementPlus).use(router).mount('#app')
