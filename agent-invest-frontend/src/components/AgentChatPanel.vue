<template>
  <div class="right-panel research-chat" :class="[`density-${readingDensity}`]">
    <div class="panel-header">
      <div class="panel-title">
        <h3>AI 研究</h3>
        <span class="panel-stock" :title="stockLabel">{{ stockLabel }}</span>
      </div>
      <div class="right-panel-actions">
        <el-button v-if="canCancel" link size="small" type="warning"
          :loading="cancelling" @click="cancelAnalysis">取消分析</el-button>
        <el-button v-if="showFocusToggle" link size="small" @click="$emit('toggle-focus')">
          {{ focusMode ? '退出专注' : '专注阅读' }}
        </el-button>
        <el-dropdown trigger="click" @command="onMoreCommand">
          <el-button link size="small" aria-label="更多操作">
            更多<el-icon class="el-icon--right"><ArrowDown /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item :disabled="readingDensity === 'compact'" command="density-compact">
                阅读密度：紧凑{{ readingDensity === 'compact' ? ' ✓' : '' }}
              </el-dropdown-item>
              <el-dropdown-item :disabled="readingDensity === 'comfortable'" command="density-comfortable">
                阅读密度：舒适{{ readingDensity === 'comfortable' ? ' ✓' : '' }}
              </el-dropdown-item>
              <el-dropdown-item divided command="delete-history" :disabled="!canDeleteHistory">
                删除该股票分析历史
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </div>

    <div class="agent-chat" role="region" aria-label="研究输出" tabindex="0" ref="chatRef" @scroll="handleChatScroll">
      <div ref="chatContentRef">
        <div v-if="!selectedStock" class="chat-empty">
          <Icon icon="mdi:chart-box-outline" :width="40" :height="40" />
          <p>选择股票后开始研究</p>
        </div>

        <template v-else-if="!hasAnyContent && !showProgress && (!restoredNote || restoredNote === 'empty')">
          <div class="chat-empty">
            <p class="chat-empty-title">对 {{ stockLabel }} 发起一次研究</p>
            <p class="chat-empty-desc">支持 @角色 定向分析；点击下方问题仅填入输入框，不会自动发起。</p>
            <div class="suggest-list">
              <el-button
                v-for="q in suggestedQuestions"
                :key="q"
                size="small"
                @click="fillQuestion(q)"
              >
                {{ q }}
              </el-button>
            </div>
          </div>
        </template>

        <template v-else>
          <div v-if="restoredNote" class="run-note">{{ restoredNoteText }}</div>

          <div v-if="submittedQuery" class="run-question">
            <span class="run-question-label">本次问题</span>
            <span class="run-question-text num">{{ submittedQuery }}</span>
          </div>

          <div v-if="showProgress" class="run-progress">
            <span class="run-status-text" :class="{ failed: sessionPhase === 'failed' || sessionPhase === 'disconnected' }">
              {{ progressText }}
            </span>
            <div class="agent-stage-list">
              <el-tag
                v-for="stage in agentStages"
                :key="stage.role"
                class="agent-stage-tag"
                :class="{ running: getStepStatus(stage.role) === 'process' }"
                :type="getStageTagType(stage.role)"
                :effect="getStageTagEffect(stage.role)"
                size="small"
              >
                {{ stage.label }}
              </el-tag>
            </div>
          </div>

          <section v-for="entry in mainOutputs" :key="`main-${entry.role}`" class="run-main">
            <header class="run-main-head">
              <h4>{{ entry.title }}</h4>
              <div class="run-main-actions">
                <span class="message-status" :class="{ streaming: isMessageStreaming(entry.msg), failed: entry.msg.status === 'FAILED' }">
                  <template v-if="isMessageStreaming(entry.msg)">
                    <span class="thinking-dot"></span>
                    分析中
                  </template>
                  <template v-else-if="entry.msg.status === 'FAILED'">分析失败</template>
                  <template v-else-if="entry.msg.status === 'COMPLETED'">已完成</template>
                  <template v-else-if="entry.msg.status === 'CANCELLED'">已中止</template>
                  <template v-else>状态待确认</template>
                </span>
                <el-button v-if="getMessageDisplayText(entry.msg)" text size="small" @click="copyMessageText(entry.msg)">
                  复制
                </el-button>
              </div>
            </header>
            <div v-if="getMessageDisplayText(entry.msg)" class="markdown-content run-main-body">
              <MarkdownRender :is-dark="reportDark"
                mode="chat"
                :smooth-streaming="isMessageStreaming(entry.msg) ? 'auto' : false"
                :fade="false"
                :custom-id="`main-output-${entry.msg.id || entry.role}`"
                :content="normalizeMarkdownForRender(getMessageDisplayText(entry.msg))"
                :final="!isMessageStreaming(entry.msg)"
              />
            </div>
            <div v-else-if="isMessageStreaming(entry.msg)" class="process-placeholder">
              <el-icon class="is-loading"><Loading /></el-icon>
              <span>正在生成{{ entry.title }}…</span>
            </div>
            <p v-if="getMessageDisplayText(entry.msg) && !isMessageStreaming(entry.msg)" class="quality-note">
              模型原文，尚未做全文事实核验。完成后可在分析记录详情查看声明字段的核对结果。
            </p>
          </section>

          <section v-if="processOutputs.length" class="run-process">
            <header class="run-process-head">
              <h4>分析过程</h4>
              <span class="run-process-meta">
                {{ completedRoleCount }} 个角色已完成<template v-if="failedRoleCount"> / {{ failedRoleCount }} 个不可用</template>
              </span>
            </header>
            <ResearchRoleOutput
              v-for="entry in processOutputs"
              :key="`process-${entry.msg.id || entry.role}`"
              :msg="entry.msg"
              :role-name="getAgentName(entry.role)"
              :role-color="getAgentColor(entry.role)"
              :streaming="isMessageStreaming(entry.msg)"
              :expanded="isRoleExpanded(entry)"
              :tools-expanded="isToolsExpanded(entry)"
              :display-text="getMessageDisplayText(entry.msg)"
              :collapsed-preview="getCollapsedMessagePreview(entry.msg)"
              @toggle-expand="toggleRoleExpand(entry)"
              @toggle-tools="toggleToolsExpand(entry)"
              @copy="copyMessageText(entry.msg)"
            />
          </section>

          <div v-if="['failed', 'disconnected', 'cancelled'].includes(sessionPhase)" class="run-banner" :class="sessionPhase">
            <Icon :icon="sessionPhase === 'cancelled' ? 'mdi:stop-circle-outline'
              : sessionPhase === 'disconnected' ? 'mdi:connection-off' : 'mdi:alert-circle-outline'" />
            <span>{{ sessionHint }}</span>
          </div>

          <div v-if="analyzing && !agentOutputs.length" class="loading-indicator">
            <el-icon class="is-loading"><Loading /></el-icon>
            <span>正在发起分析…</span>
          </div>
        </template>
      </div>

      <transition name="fade">
        <button v-if="showBackToBottom" type="button" class="back-to-bottom" @click="scrollChatToBottom">
          有新内容 · 回到底部
        </button>
      </transition>
    </div>

    <ResearchComposer
      v-model="userQuery"
      :strategies="strategies"
      :selected-strategy-id="selectedStrategyId"
      :session-busy="sessionBusy"
      :stock-selected="!!selectedStock"
      @submit="triggerAnalysis"
      @strategy-change="$emit('strategy-change', $event)"
    />
  </div>
</template>

<script setup>
import { mergeStreamingChunk } from '@/utils/mergeStreamingChunk'
import { useTheme } from '@/composables/useTheme'
const { isDark: reportDark } = useTheme()
import { ref, computed, defineAsyncComponent, nextTick, onMounted, onBeforeUnmount, useTemplateRef } from 'vue'
import { ArrowDown, Loading } from '@element-plus/icons-vue'
import { Icon } from '@iconify/vue'
import { normalizeMarkdownForRender } from '@/utils/markdownNormalize'
import { formatDebaterOutputForDisplay } from '@/utils/debaterOutputPresentation'
import {
  conversationCacheKey,
  conversationClearKey,
  readConversationCache,
  removeSessionCache,
  createLatestRequestGuard
} from '@/utils/conversationState'
import { createStreamChunkBatcher } from '@/utils/streamChunkBatcher'
import { mergeToolCallsFromHistory, upsertToolCall } from '@/utils/toolCalls'
import { analysisApi } from '@/api/analysis'
import ResearchComposer from '@/components/research/chat/ResearchComposer.vue'
import ResearchRoleOutput from '@/components/research/chat/ResearchRoleOutput.vue'
import {
  ROLE_ORDER,
  isSessionBusyPhase,
  loadReadingDensity,
  phaseStatusText,
  selectMainOutputs,
  selectProcessOutputs
} from '@/components/research/chat/researchChatUtils'

const MarkdownRender = defineAsyncComponent(async () => {
  await import('markstream-vue/index.css')
  return (await import('markstream-vue')).default
})

const props = defineProps({
  selectedStock: { type: Object, default: null },
  strategies: { type: Array, default: () => [] },
  selectedStrategyId: { default: null },
  analyzing: { type: Boolean, default: false },
  focusMode: { type: Boolean, default: false },
  showFocusToggle: { type: Boolean, default: true }
})

const emit = defineEmits(['analysis-start', 'analysis-complete', 'strategy-change', 'toggle-focus'])

const MESSAGE_PREVIEW_LINE_LIMIT = 4
const CHAT_BOTTOM_THRESHOLD = 64
const READING_DENSITY_KEY = 'agentinvest-reading-density'

const SUGGESTED_QUESTIONS = [
  '分析主要风险',
  '从技术面分析近期走势',
  '分析近期公告对公司的影响'
]

const userQuery = ref('')
const submittedQuery = ref('')
const agentOutputs = ref([])
const chatRef = useTemplateRef('chatRef')
const chatContentRef = useTemplateRef('chatContentRef')
const activeSessionId = ref('')
const currentSessionRoles = ref(new Set())
const isDebateMode = ref(false)
const debaterLabelOverrides = ref({})

// ---- 会话阶段与本次任务上下文 ----
// idle | initiating | running | saving | reconnecting | completed | cancelled | failed | disconnected
const sessionPhase = ref('idle')
const sessionHint = ref('')
const cancelling = ref(false)
const taskContext = ref(null)
const restoredNote = ref('')
const readingDensity = ref(loadReadingDensity(localStorage))

const expandedDetails = ref({})
const agentStatusesInternal = ref({})
const currentStepInternal = ref(0)
const unreadNewContent = ref(false)
const chatPinnedToBottomRef = ref(true)

let activeEventSource = null
let reconnectTimer = null
let reconnectAttempt = 0
let lastReceivedSequence = 0
let isMounted = true
let chatPinnedToBottom = true
let lastAutomaticScrollTop = null
let chatResizeObserver = null
let chatScrollFrame = null
let boundStockCode = ''
const conversationRestoreGuard = createLatestRequestGuard()
const sessionGuard = createLatestRequestGuard()

const sessionBusy = computed(() => isSessionBusyPhase(sessionPhase.value))
const canCancel = computed(() => Boolean(activeSessionId.value)
  && ['running', 'saving', 'reconnecting', 'disconnected'].includes(sessionPhase.value))
const stockLabel = computed(() => {
  const stock = props.selectedStock
  if (!stock) return '未选择股票'
  const name = String(stock.stockName || '').trim()
  const code = String(stock.stockCode || '').trim()
  const trustedName = name && name.toLowerCase() !== code.toLowerCase() ? name : ''
  return trustedName ? `${trustedName} ${code}`.trim() : code
})
const canDeleteHistory = computed(() => Boolean(props.selectedStock?.stockCode) && !sessionBusy.value)
const hasAnyContent = computed(() => Boolean(submittedQuery.value || agentOutputs.value.length))
const showBackToBottom = computed(() => !chatPinnedToBottomRef.value && unreadNewContent.value)

const suggestedQuestions = SUGGESTED_QUESTIONS

const boundUserId = ref(localStorage.getItem('userId'))

const taskKey = computed(() => taskContext.value?.id || 'restored')
const taskTargetRoles = computed(() => taskContext.value?.targetRoles || null)

const mainOutputs = computed(() => selectMainOutputs(agentOutputs.value, { targetRoles: taskTargetRoles.value, active: !taskContext.value?.restored, debate: isDebateMode.value }))
const processOutputs = computed(() => selectProcessOutputs(agentOutputs.value, mainOutputs.value))

const completedRoleCount = computed(() =>
  agentOutputs.value.filter(msg => msg.status === 'COMPLETED').length
)
const failedRoleCount = computed(() =>
  agentOutputs.value.filter(msg => msg.status === 'FAILED').length
)

const restoredNoteText = computed(() => {
  if (restoredNote.value === 'loading') return '正在恢复最近一次研究…'
  if (restoredNote.value === 'error') return '历史加载失败，已保留本地内容；可在分析记录中重试查看'
  if (restoredNote.value === 'empty') return '暂无历史分析记录'
  if (restoredNote.value === 'cache-pending') return '历史内容，状态待确认'
  if (restoredNote.value === 'history') return '已恢复最近一次研究记录'
  return ''
})

const progressText = computed(() => {
  if (sessionPhase.value === 'failed' || sessionPhase.value === 'disconnected') {
    return sessionHint.value || phaseStatusText(sessionPhase.value)
  }
  return phaseStatusText(sessionPhase.value)
})

const showProgress = computed(() =>
  ['initiating', 'running', 'saving', 'reconnecting', 'failed', 'disconnected'].includes(sessionPhase.value)
)

const agentStages = computed(() => {
  if (isDebateMode.value) {
    return [
      { role: 'RESEARCHER', label: '研究员' },
      { role: 'TECHNICAL_ANALYST', label: '技术分析' },
      { role: 'SENTIMENT_ANALYST', label: '舆情分析' },
      { role: 'DEBATER_1', label: '辩手 1' },
      { role: 'DEBATER_2', label: '辩手 2' },
      { role: 'DEBATER_3', label: '辩手 3' },
      { role: 'PORTFOLIO_MANAGER', label: '仲裁裁决' }
    ]
  }
  const targetRoles = taskTargetRoles.value
  if (targetRoles?.length) {
    return targetRoles.map(role => ({ role, label: getAgentName(role) }))
  }
  return [
    { role: 'RESEARCHER', label: '研究员' },
    { role: 'TECHNICAL_ANALYST', label: '技术分析' },
    { role: 'SENTIMENT_ANALYST', label: '舆情分析' },
    { role: 'PORTFOLIO_MANAGER', label: '投资建议' }
  ]
})

// ---------- 内容清洗 ----------
const stripStructuredPayload = (raw) => String(raw || '')
  .replace(/<verdict_json>[\s\S]*?<\/verdict_json>/gi, '')
  .replace(/<\/?core_thesis>/gi, '')
  .trim()

const isDebaterRole = (role) => /^DEBATER_[1-3]$/.test(normalizeRoleCode(role))

const getDisplayContent = (content, role = '') => {
  const stripped = stripStructuredPayload(content)
  return isDebaterRole(role) ? formatDebaterOutputForDisplay(stripped) : stripped
}

const newMessageId = () =>
  typeof crypto !== 'undefined' && crypto.randomUUID
    ? crypto.randomUUID()
    : `msg-${Date.now()}-${Math.random().toString(36).slice(2, 11)}`

const normalizeRoleCode = (rawRole) => {
  if (!rawRole) return ''
  if (typeof rawRole === 'string') return rawRole.trim().toUpperCase()
  if (typeof rawRole === 'object') {
    const c = rawRole.code || rawRole.name || ''
    return typeof c === 'string' ? c.trim().toUpperCase() : ''
  }
  return ''
}

const ensureRoleMessage = (roleCode) => {
  if (!roleCode) return null
  if (currentSessionRoles.value.has(roleCode)) {
    return agentOutputs.value.findLast(item => item.role === roleCode) ?? null
  }
  const created = {
    id: newMessageId(),
    role: roleCode,
    status: agentStatusesInternal.value[roleCode],
    content: '',
    reasoningContent: '',
    toolCalls: []
  }
  agentOutputs.value.push(created)
  currentSessionRoles.value.add(roleCode)
  return created
}

const applyAgentMessage = (data) => {
  const roleCode = normalizeRoleCode(data.role)
  if (!roleCode) return false
  const message = ensureRoleMessage(roleCode)
  if (!message) return false

  if (data.status) message.status = data.status

  if (data.content || data.contentOverride) {
    if (data.contentOverride) {
      message.content = data.content || ''
    } else {
      message.content = data.sequenced ? message.content + data.content : mergeStreamingChunk(message.content, data.content)
    }
  }
  if (data.reasoningContent) {
    message.reasoningContent = data.sequenced ? message.reasoningContent + data.reasoningContent : mergeStreamingChunk(message.reasoningContent, data.reasoningContent)
  }
  if (data.toolCalls) {
    let toolData
    if (typeof data.toolCalls === 'string') {
      try {
        toolData = JSON.parse(data.toolCalls)
      } catch {
        toolData = { name: data.toolCalls, status: 'done' }
      }
    } else {
      toolData = data.toolCalls
    }
    if (toolData) {
      upsertToolCall(message, toolData)
    }
  }

  return true
}

// ---------- 滚动 ----------
const handleChatScroll = () => {
  const chat = chatRef.value
  if (!chat || chat.clientHeight === 0) return
  // 自动滚动的事件可能晚于下一批 Markdown 布局，不能把新增高度误判为用户上翻。
  if (lastAutomaticScrollTop !== null && Math.abs(chat.scrollTop - lastAutomaticScrollTop) < 1) return
  lastAutomaticScrollTop = null
  const distanceToBottom = chat.scrollHeight - chat.clientHeight - chat.scrollTop
  chatPinnedToBottom = distanceToBottom <= CHAT_BOTTOM_THRESHOLD
  chatPinnedToBottomRef.value = chatPinnedToBottom
  if (chatPinnedToBottom) unreadNewContent.value = false
}

const followChatBottom = () => {
  const chat = chatRef.value
  if (!chat || chat.clientHeight === 0) return
  chat.scrollTop = chat.scrollHeight
  lastAutomaticScrollTop = chat.scrollTop
}

const scrollChatToBottom = () => {
  unreadNewContent.value = false
  nextTick(() => {
    chatPinnedToBottom = true
    chatPinnedToBottomRef.value = true
    followChatBottom()
  })
}

const fillQuestion = (q) => {
  userQuery.value = q
}

// Markdown 的平滑输出和异步代码块可在 SSE 批次结束后继续改变高度。
// 只在用户停留底部时跟随，并把同一帧的高度变化合并为一次滚动。
onMounted(() => {
  chatResizeObserver = new ResizeObserver(() => {
    if (!chatPinnedToBottom || chatScrollFrame !== null) return
    chatScrollFrame = requestAnimationFrame(() => {
      chatScrollFrame = null
      if (chatPinnedToBottom && chatRef.value && chatRef.value.clientHeight > 0) {
        followChatBottom()
      }
    })
  })
  chatResizeObserver.observe(chatContentRef.value)
})

const finishAgentMessageBatch = () => {
  const shouldFollowLatest = chatPinnedToBottom
  if (!shouldFollowLatest) {
    unreadNewContent.value = true
  }
  nextTick(() => {
    if (!shouldFollowLatest || !chatRef.value) return
    if (chatPinnedToBottom) followChatBottom()
  })
  debouncedPersist()
}

const handleAgentMessage = data => {
  if (applyAgentMessage(data)) finishAgentMessageBatch()
}

const handleAgentMessageBatch = batch => {
  let changed = false
  for (const data of batch) changed = applyAgentMessage(data) || changed
  if (changed) finishAgentMessageBatch()
}

const streamChunkBatcher = createStreamChunkBatcher({
  onFlush: handleAgentMessageBatch,
  flushIntervalMs: 50
})

const processAgentMessage = data => {
  const roleCode = normalizeRoleCode(data?.role)
  if (!roleCode) return
  const batchable = !data.contentOverride
    && !data.toolCalls
    && (data.content || data.reasoningContent)
  if (batchable) {
    streamChunkBatcher.enqueue({
      role: roleCode,
      content: data.content || '',
      reasoningContent: data.reasoningContent || '',
      sequenced: data.sequenced === true
    })
    return
  }
  streamChunkBatcher.flushRole(roleCode)
  handleAgentMessage({ ...data, role: roleCode })
}

// ---------- 状态 ----------
const handleAgentStatus = (data) => {
  const roleCode = normalizeRoleCode(data.role)
  streamChunkBatcher.flushRole(roleCode)
  if (roleCode && data.status) {
    agentStatusesInternal.value[roleCode] = data.status
    if (currentSessionRoles.value.has(roleCode)) {
      const message = agentOutputs.value.findLast(item => item.role === roleCode)
      if (message) message.status = data.status
    }

    const index = ROLE_ORDER.indexOf(roleCode)
    if (index >= 0 && data.status === 'RUNNING') {
      currentStepInternal.value = index
    } else if (data.status === 'COMPLETED') {
      currentStepInternal.value = index + 1
    }

    // 投资经理角色完成只代表主报告已生成，会话仍在保存；
    // 只有 session-complete / session-error / 本地连接结束才解锁会话。
    if (
      data.status === 'COMPLETED' &&
      roleCode === 'PORTFOLIO_MANAGER' &&
      sessionPhase.value === 'running' &&
      !(taskContext.value?.targetRoles?.length)
    ) {
      sessionPhase.value = 'saving'
    }
  }
}

const getStepStatus = (role) => {
  const status = agentStatusesInternal.value[role]
  if (status === 'COMPLETED') return 'success'
  if (status === 'RUNNING') return 'process'
  if (status === 'FAILED') return 'error'
  return 'wait'
}

const getStageTagType = (role) => {
  const status = getStepStatus(role)
  if (status === 'success') return 'success'
  if (status === 'error') return 'danger'
  if (status === 'process') return 'primary'
  return 'info'
}

const getStageTagEffect = (role) => {
  const status = getStepStatus(role)
  return status === 'wait' ? 'plain' : 'light'
}

const getAgentName = (role) => {
  if (debaterLabelOverrides.value[role]) {
    return debaterLabelOverrides.value[role]
  }
  const names = {
    'RESEARCHER': '研究员',
    'TECHNICAL_ANALYST': '技术分析师',
    'SENTIMENT_ANALYST': '舆情分析师',
    'PORTFOLIO_MANAGER': '投资经理',
    'DEBATER_1': '辩手 1',
    'DEBATER_2': '辩手 2',
    'DEBATER_3': '辩手 3'
  }
  return names[role] || role
}

const getAgentColor = (role) => {
  const colors = {
    'RESEARCHER': 'var(--agent-researcher)',
    'TECHNICAL_ANALYST': 'var(--agent-technical)',
    'SENTIMENT_ANALYST': 'var(--agent-sentiment)',
    'PORTFOLIO_MANAGER': 'var(--agent-portfolio)',
    'DEBATER_1': '#e6a23c',
    'DEBATER_2': '#f56c6c',
    'DEBATER_3': '#409eff'
  }
  return colors[role] || 'var(--primary)'
}

// reasoningContent 是模型内部工作过程，不属于面向用户的答案，聊天框只展示最终输出。
const getMessageDisplayText = (msg) => getDisplayContent(msg?.content || '', msg?.role)

const isMessageStreaming = (msg) => {
  const roleCode = normalizeRoleCode(msg?.role)
  return sessionBusy.value && roleCode && agentStatusesInternal.value[roleCode] === 'RUNNING'
}

const getMessageKey = (msg) => {
  if (msg?.id != null && msg.id !== '') return String(msg.id)
  return String(msg?.role || 'unknown')
}

const detailKey = (scope, id) => `${taskKey.value}:${scope}:${id}`

const isRoleExpanded = (entry) => {
  return Boolean(expandedDetails.value[detailKey('output', getMessageKey(entry.msg))])
}

const toggleRoleExpand = (entry) => {
  const key = detailKey('output', getMessageKey(entry.msg))
  expandedDetails.value = { ...expandedDetails.value, [key]: !expandedDetails.value[key] }
}

const isToolsExpanded = (entry) => {
  const key = detailKey('tools', getMessageKey(entry.msg))
  if (expandedDetails.value[key] === undefined) {
    return false
  }
  return Boolean(expandedDetails.value[key])
}

const toggleToolsExpand = (entry) => {
  const key = detailKey('tools', getMessageKey(entry.msg))
  expandedDetails.value = { ...expandedDetails.value, [key]: !isToolsExpanded(entry) }
}

const getCollapsedMessagePreview = (msg) => getMessageDisplayText(msg)
  .replace(/```[\s\S]*?```/g, '[代码片段]')
  .replace(/^[\s#>*-]+/gm, '')
  .replace(/[*`]/g, '')
  .replace(/\[([^\]]+)\]\([^)]+\)/g, '$1')
  .split('\n').filter(Boolean).slice(0, 4).join('\n')
  .slice(0, 400)

const copyMessageText = async (msg) => {
  const text = getMessageDisplayText(msg)
  if (!text) {
    ElMessage.warning('暂无可复制内容')
    return
  }
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制消息内容')
  } catch {
    ElMessage.error('复制失败，请手动复制')
  }
}

// ---------- 解析与发起 ----------
const parseMentionRoles = (queryText) => {
  const roleMapping = [
    { keywords: ['@研究员', '@researcher'], role: 'RESEARCHER' },
    { keywords: ['@技术分析', '@技术分析师', '@technical', '@technical_analyst'], role: 'TECHNICAL_ANALYST' },
    { keywords: ['@舆情', '@舆情分析', '@舆情分析师', '@sentiment', '@sentiment_analyst'], role: 'SENTIMENT_ANALYST' },
    { keywords: ['@投资经理', '@组合经理', '@portfolio', '@portfolio_manager'], role: 'PORTFOLIO_MANAGER' }
  ]

  const input = queryText || ''
  const normalized = input.toLowerCase()
  const targetRoleSet = new Set()
  let cleaned = input

  for (const item of roleMapping) {
    for (const keyword of [...item.keywords].sort((a, b) => b.length - a.length)) {
      if (normalized.includes(keyword.toLowerCase())) {
        targetRoleSet.add(item.role)
        const escaped = keyword.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
        cleaned = cleaned.replace(new RegExp(escaped, 'ig'), '')
      }
    }
  }
  cleaned = cleaned.replace(/\s+/g, ' ').trim()
  return {
    cleanedQuery: cleaned,
    targetRoles: Array.from(targetRoleSet)
  }
}

const hasAnalysisKeyword = (query) => {
  const keywords = ['分析', '买入', '卖出', '投资', '行情', '股价', '技术面', '基本面', '估值', '研报',
    '趋势', '建议', '怎么看', '如何看', '走势', '看多', '看空', '涨', '跌', '支撑', '压力', '仓位',
    '板块', '概念', '题材', '利好', '利空', '换手', '量价', '市盈率', '市净率', 'pe', 'pb']
  return keywords.some(kw => (query || '').toLowerCase().includes(kw))
}

const triggerAnalysis = () => {
  if (sessionBusy.value) return
  emit('analysis-start', {
    userQuery: userQuery.value,
    parseMentionRoles,
    hasAnalysisKeyword
  })
}

// ---------- 缓存 ----------
const currentUserId = () => localStorage.getItem('userId')

const getConversationCacheKey = (stockCode) => conversationCacheKey(boundUserId.value, stockCode)
const getConversationClearKey = (stockCode) => conversationClearKey(boundUserId.value, stockCode)

const clearConversationClearMarker = (stockCode) => {
  if (!stockCode) return
  const key = getConversationClearKey(stockCode)
  if (key) localStorage.removeItem(key)
}

const readConversationClearMarker = (stockCode) => {
  if (!stockCode) return null
  try {
    const key = getConversationClearKey(stockCode)
    if (!key) return null
    const raw = localStorage.getItem(key)
    if (!raw) return null
    const parsed = JSON.parse(raw)
    return {
      clearedAt: Number(parsed?.clearedAt || 0),
      lastSessionId: parsed?.lastSessionId || ''
    }
  } catch {
    return null
  }
}

const parseSessionTime = (value) => {
  if (!value) return 0
  const direct = new Date(value).getTime()
  if (!Number.isNaN(direct)) return direct
  const normalized = String(value).replace(' ', 'T')
  const fallback = new Date(normalized).getTime()
  return Number.isNaN(fallback) ? 0 : fallback
}

// 缓存写入绑定发起/恢复时的股票，不从“当前选中股票”临时拼 key，避免切换股票后串缓存。
const persistConversationCache = () => {
  const stockCode = boundStockCode
  if (!stockCode || sessionPhase.value === 'initiating') return
  try {
    const key = getConversationCacheKey(stockCode)
    if (!key) return
    // Persist the cursor only together with all text it acknowledges, including batched deltas.
    streamChunkBatcher.flushAll()
    localStorage.setItem(key, JSON.stringify({
      stockCode,
      lastReceivedSequence,
      sessionId: activeSessionId.value || '',
      userQuery: userQuery.value,
      submittedQuery: submittedQuery.value,
      debaterLabels: debaterLabelOverrides.value,
      targetRoles: taskContext.value?.targetRoles || null,
      phase: sessionPhase.value,
      agentOutputs: agentOutputs.value,
      agentStatuses: agentStatusesInternal.value,
      updatedAt: Date.now()
    }))
  } catch {
    // ignore quota and privacy mode errors
  }
}

let _persistTimer = null
const debouncedPersist = () => {
  if (_persistTimer) return
  _persistTimer = setTimeout(() => {
    _persistTimer = null
    persistConversationCache()
  }, 2000)
}

const normalizeCachedMessages = (messages) => {
  if (!Array.isArray(messages)) return []
  return messages.map(item => ({
    id: item.id ?? newMessageId(),
    role: normalizeRoleCode(item.role),
    status: item.status,
    content: item.content || '',
    reasoningContent: item.reasoningContent || '',
    toolCalls: mergeToolCallsFromHistory(Array.isArray(item.toolCalls) ? item.toolCalls : [])
  })).filter(item => item.role && (item.content || item.reasoningContent || item.toolCalls.length))
}

const parseHistoryMessages = (outputs) => {
  const outputsObj = outputs?.agentOutputs || {}
  return Object.entries(outputsObj).map(([role, output]) => {
    const roleCode = normalizeRoleCode(role)
    return {
      id: newMessageId(),
      role: roleCode,
      status: output?.status,
      content: output?.fullOutput || output?.content || output?.coreThesis || output?.errorMessage || '',
      reasoningContent: output?.reasoningContent || '',
      toolCalls: []
    }
  })
  .filter(item => item.role && (item.content || item.reasoningContent))
  .sort((a, b) => {
    const ia = ROLE_ORDER.indexOf(a.role)
    const ib = ROLE_ORDER.indexOf(b.role)
    return (ia === -1 ? 99 : ia) - (ib === -1 ? 99 : ib)
  })
}

const resetRunState = () => {
  agentOutputs.value = []
  submittedQuery.value = ''
  activeSessionId.value = ''
  lastReceivedSequence = 0
  expandedDetails.value = {}
  debaterLabelOverrides.value = {}
  agentStatusesInternal.value = {}
  currentSessionRoles.value = new Set()
  currentStepInternal.value = 0
  isDebateMode.value = false
  restoredNote.value = ''
  unreadNewContent.value = false
}

const restoreConversation = async (stockCode, persistCurrent = true) => {
  if (!stockCode || sessionBusy.value) return
  if (persistCurrent) persistConversationCache()
  boundUserId.value = currentUserId()
  const restoreRequestId = conversationRestoreGuard.next()
  clearReconnectTimer()
  closeEventSource(activeEventSource)
  sessionGuard.next()
  streamChunkBatcher.flushAll()
  boundStockCode = stockCode
  chatPinnedToBottom = false
  chatPinnedToBottomRef.value = false
  nextTick(() => { if (chatRef.value) chatRef.value.scrollTop = 0 })
  resetRunState()
  userQuery.value = ''
  sessionPhase.value = 'idle'
  sessionHint.value = ''
  taskContext.value = { id: 'restored', targetRoles: null, stockCode, restored: true }
  restoredNote.value = 'loading'

  let cachedMessages = []
  let cachedSessionId = ''
  const clearMarker = readConversationClearMarker(stockCode)

  try {
    const key = getConversationCacheKey(stockCode)
    if (key) {
      const cached = localStorage.getItem(key)
      if (cached) {
        const payload = JSON.parse(cached)
        cachedMessages = normalizeCachedMessages(payload.agentOutputs)
        cachedSessionId = payload.sessionId || ''
        if (cachedSessionId || cachedMessages.length) {
          const cachedPhase = payload.phase
          const cachedTargetRoles = Array.isArray(payload.targetRoles) && payload.targetRoles.length
            ? payload.targetRoles : null
          lastReceivedSequence = cachedSessionId && Number.isSafeInteger(payload.lastReceivedSequence) && payload.lastReceivedSequence > 0
            ? payload.lastReceivedSequence : 0
          agentOutputs.value = cachedMessages
          agentStatusesInternal.value = payload.agentStatuses || {}
          userQuery.value = payload.userQuery || userQuery.value
          submittedQuery.value = payload.submittedQuery || submittedQuery.value
          debaterLabelOverrides.value = payload.debaterLabels || {}
          activeSessionId.value = cachedSessionId
          taskContext.value = { id: cachedSessionId || 'restored', targetRoles: cachedTargetRoles, stockCode, restored: true }
          if (!cachedPhase || isSessionBusyPhase(cachedPhase) || cachedPhase === 'disconnected') {
            // 缓存里还是运行中的残稿，服务端状态待确认
            restoredNote.value = 'cache-pending'
          }
        }
      }
    }
  } catch {
    // ignore parse errors
  }

  try {
    const historyRes = await analysisApi.listHistory({
      pageNum: 1,
      pageSize: 1,
      stockCode
    })
    if (!isMounted || !conversationRestoreGuard.isCurrent(restoreRequestId)) return
    const latest = historyRes.data?.list?.[0]
    if (!latest) {
      restoredNote.value = cachedMessages.length ? 'cache-pending' : 'empty'
      return
    }
    if (latest.sessionStatus === 'RUNNING') {
      const sameSession = latest.id === cachedSessionId
      if (!sameSession) resetRunState()
      activeSessionId.value = latest.id
      submittedQuery.value = latest.userQuery || submittedQuery.value
      isDebateMode.value = latest.analysisMode === 'DEBATE'
      currentSessionRoles.value = new Set(agentOutputs.value.map(item => item.role))
      taskContext.value = { id: latest.id, sessionId: latest.id, stockCode,
        userId: currentUserId(), targetRoles: sameSession ? taskContext.value.targetRoles : null, restored: false,
        replaceCachedOutput: sameSession && lastReceivedSequence === 0 && cachedMessages.length > 0 }
      sessionPhase.value = 'reconnecting'
      restoredNote.value = ''
      reconnectAttempt = 0
      await resumeConnection(sessionGuard.next(), ref(true))
      return
    }
    if (!latest.outputs) {
      if (latest.id !== cachedSessionId) {
        resetRunState()
        taskContext.value = { id: 'restored', targetRoles: null, stockCode, restored: true }
      }
      restoredNote.value = 'cache-pending'
      sessionHint.value = `最近任务状态：${latest.sessionStatus || '待确认'}`
      return
    }
    const historyMessages = parseHistoryMessages(latest.outputs)
    const latestCreatedAt = parseSessionTime(latest.createdAt)
    const isClearedHistory = Boolean(clearMarker)
      && (
        (clearMarker.lastSessionId && latest.id === clearMarker.lastSessionId)
        || (clearMarker.clearedAt > 0 && latestCreatedAt > 0 && latestCreatedAt <= clearMarker.clearedAt)
      )
    if (isClearedHistory) {
      if (!cachedMessages.length) {
        resetRunState()
        taskContext.value = { id: 'restored', targetRoles: null, stockCode, restored: true }
      }
      return
    }
    const shouldUseHistory = true // 最新服务端会话是权威来源，不能按角色数量选择旧结论。
    if (shouldUseHistory) {
      lastReceivedSequence = 0
      agentStatusesInternal.value = {}
      agentOutputs.value = historyMessages
      userQuery.value = latest.userQuery || userQuery.value
      submittedQuery.value = latest.userQuery || submittedQuery.value
      activeSessionId.value = latest.id || activeSessionId.value
      taskContext.value = { id: latest.id || 'restored', targetRoles: null, stockCode, restored: true }
      restoredNote.value = ['COMPLETED', 'FAILED', 'CANCELLED'].includes(latest.sessionStatus) ? 'history' : 'cache-pending'
      sessionPhase.value = { COMPLETED: 'completed', FAILED: 'failed', CANCELLED: 'cancelled' }[latest.sessionStatus] || 'idle'
      sessionHint.value = latest.sessionStatus === 'FAILED'
        ? (latest.errorMessage || latest.outputs?.errorMessage || '最近一次分析失败，已保留部分输出')
        : latest.sessionStatus === 'CANCELLED' ? phaseStatusText('cancelled') : ''
      isDebateMode.value = latest.analysisMode === 'DEBATE'
      persistConversationCache()
    }
  } catch {
    if (isMounted && conversationRestoreGuard.isCurrent(restoreRequestId)) restoredNote.value = 'error'
  }
}

// ---------- 更多菜单 ----------
const onMoreCommand = async (command) => {
  if (command === 'density-compact' || command === 'density-comfortable') {
    const next = command === 'density-comfortable' ? 'comfortable' : 'compact'
    readingDensity.value = next
    try {
      localStorage.setItem(READING_DENSITY_KEY, next)
    } catch {
      // ignore storage failures, density falls back next session
    }
    return
  }
  if (command === 'delete-history') {
    await deleteStockHistory()
  }
}

const deleteStockHistory = async () => {
  const stockCode = props.selectedStock?.stockCode
  if (!stockCode) {
    ElMessage.warning('请先选择股票')
    return
  }
  if (sessionBusy.value) return
  const label = stockLabel.value
  const deletionSession = activeSessionId.value
  const deletionUser = boundUserId.value
  try {
    await ElMessageBox.confirm(
      `将删除 ${label} 已结束的分析记录，进行中的分析会保留。删除后无法恢复，是否继续？`,
      '删除该股票分析历史',
      {
        type: 'warning',
        confirmButtonText: '删除',
        cancelButtonText: '取消'
      }
    )
  } catch {
    return
  }
  try {
    if (sessionBusy.value || props.selectedStock?.stockCode !== stockCode || boundUserId.value !== deletionUser) return
    const cacheKey = conversationCacheKey(deletionUser, stockCode)
    const cached = readConversationCache(localStorage, cacheKey)
    const { data: deletedCount } = await analysisApi.deleteHistoryByStockCode(stockCode)
    if (deletedCount > 0 && ['completed', 'failed', 'cancelled'].includes(cached?.phase)) {
      removeSessionCache(localStorage, cacheKey, cached.sessionId)
    }
    if (sessionBusy.value || boundStockCode !== stockCode || boundUserId.value !== deletionUser
        || activeSessionId.value !== deletionSession) return
    ElMessage.success(`已删除 ${deletedCount} 条已结束的分析记录`)
    if (deletedCount > 0) await restoreConversation(stockCode, false)
  } catch (error) {
    ElMessage.error(error?.message || '删除失败，请稍后重试')
  }
}

// ---------- SSE ----------
const parseSseData = (event, eventName) => {
  try {
    return JSON.parse(event.data)
  } catch (error) {
    console.warn('SSE event JSON parse failed', eventName, error)
    return null
  }
}

const unlockSession = (phase, hint = '') => {
  sessionPhase.value = phase
  sessionHint.value = hint
  emit('analysis-complete')
}

const clearReconnectTimer = () => {
  if (reconnectTimer) clearTimeout(reconnectTimer)
  reconnectTimer = null
}

const closeEventSource = (es) => {
  es?.close()
  if (activeEventSource === es) activeEventSource = null
}

const MAX_RECONNECT_ATTEMPTS = 6
const isCurrentSession = version => isMounted && sessionGuard.isCurrent(version)
  && currentUserId() === taskContext.value?.userId

const stopResuming = (analyzingRef, hint) => {
  clearReconnectTimer()
  closeEventSource(activeEventSource)
  streamChunkBatcher.flushAll()
  analyzingRef.value = false
  unlockSession('disconnected', hint)
  persistConversationCache()
}

const cancelAnalysis = async () => {
  if (!canCancel.value || cancelling.value) return
  const sessionId = activeSessionId.value
  const userId = currentUserId()
  const isCurrent = () => isMounted && activeSessionId.value === sessionId && currentUserId() === userId
  cancelling.value = true
  try {
    const { data } = await analysisApi.cancel(sessionId)
    if (!['COMPLETED', 'FAILED', 'CANCELLED'].includes(data?.status)) throw new Error('未收到分析终态')
    if (isCurrent() && canCancel.value) applyPersistedResult(data)
  } catch (error) {
    if (isCurrent() && canCancel.value) ElMessage.error(error.message || '无法取消分析，请稍后重试')
  } finally {
    cancelling.value = false
  }
}

const applyPersistedResult = (result, analyzingRef) => {
  clearReconnectTimer()
  closeEventSource(activeEventSource)
  streamChunkBatcher.flushAll()
  lastReceivedSequence = 0
  sessionGuard.next()
  const persistedMessages = parseHistoryMessages(result.outputs)
  const cancelled = result.status === 'CANCELLED'
  if (cancelled) {
    const messagesByRole = new Map(persistedMessages.map(item => [item.role, item]))
    for (const item of agentOutputs.value) {
      const persisted = messagesByRole.get(item.role)
      if (!persisted || (item.content?.length || 0) >= (persisted.content?.length || 0)) {
        messagesByRole.set(item.role, item)
      }
    }
    agentOutputs.value = [...messagesByRole.values()].map(item =>
      ['COMPLETED', 'FAILED'].includes(item.status) ? item : { ...item, status: 'CANCELLED' })
  } else {
    agentOutputs.value = persistedMessages
  }
  currentSessionRoles.value = new Set(agentOutputs.value.map(item => item.role))
  agentStatusesInternal.value = Object.fromEntries(agentOutputs.value.map(item => [item.role, item.status]))
  if (analyzingRef) analyzingRef.value = false
  if (!cancelled) restoredNote.value = 'history'
  const phase = result.status.toLowerCase()
  const hint = cancelled ? phaseStatusText('cancelled')
    : phase === 'failed' ? (result.outputs?.errorMessage || '分析已结束，已保留已有结果') : ''
  unlockSession(phase, hint)
  persistConversationCache()
}

const resumeConnection = async (sessionVersion, analyzingRef) => {
  if (!isCurrentSession(sessionVersion)) return
  reconnectAttempt += 1
  try {
    const response = await analysisApi.prepareResume(activeSessionId.value, lastReceivedSequence)
    if (!isCurrentSession(sessionVersion)) return
    const result = response.data
    if (['COMPLETED', 'FAILED', 'CANCELLED'].includes(result?.status)) {
      applyPersistedResult(result, analyzingRef)
      return
    }
    if (result?.status === 'CREATED') {
      scheduleResume(sessionVersion, analyzingRef)
      return
    }
    if (!result?.ticket) throw new Error('恢复凭证缺失')
    if (Array.isArray(result.targetRoles)) taskContext.value.targetRoles = result.targetRoles
    if (result.analysisMode) isDebateMode.value = result.analysisMode === 'DEBATE'
    const url = `/api/analysis/stream/${encodeURIComponent(activeSessionId.value)}/resume?after=${lastReceivedSequence}&ticket=${encodeURIComponent(result.ticket)}`
    const es = new EventSource(url)
    activeEventSource = es
    bindAnalysisStream(es, sessionVersion, analyzingRef)
  } catch (error) {
    if (!isCurrentSession(sessionVersion)) return
    const code = Number(error.code || error.response?.status)
    if ([400, 401, 403, 404, 3001, 3006, 1004, 1005].includes(code)) {
      stopResuming(analyzingRef, error.message || '无法恢复连接，请在分析记录中确认结果')
    } else {
      scheduleResume(sessionVersion, analyzingRef)
    }
  }
}

const scheduleResume = (sessionVersion, analyzingRef) => {
  clearReconnectTimer()
  if (!isCurrentSession(sessionVersion)) return
  if (reconnectAttempt >= MAX_RECONNECT_ATTEMPTS) {
    stopResuming(analyzingRef, '自动恢复未成功，原任务可能仍在执行；请稍后刷新或在分析记录中查看结果')
    return
  }
  const delay = Math.min(1000 * (2 ** reconnectAttempt), 5000)
  reconnectTimer = setTimeout(() => {
    reconnectTimer = null
    void resumeConnection(sessionVersion, analyzingRef)
  }, delay)
}

const bindAnalysisStream = (es, sessionVersion, analyzingRef) => {
  const isLive = () => isMounted && es === activeEventSource && sessionGuard.isCurrent(sessionVersion) && currentUserId() === taskContext.value?.userId
  const acceptEvent = (event, eventName) => {
    if (!isLive()) return null
    const data = parseSseData(event, eventName)
    if (!data) { handleDisconnect(); return null }
    const sequence = Number(event.lastEventId || data.sequence || 0)
    if (Number.isSafeInteger(sequence) && sequence > 0) {
      if (sequence <= lastReceivedSequence) return null
      if (sequence !== lastReceivedSequence + 1) { handleDisconnect(); return null }
      if (taskContext.value.replaceCachedOutput) {
        // 旧缓存无游标，收到第一条有效重放事件时才替换残稿。
        agentOutputs.value = []
        currentSessionRoles.value = new Set()
        agentStatusesInternal.value = {}
        taskContext.value.replaceCachedOutput = false
      }
      lastReceivedSequence = sequence
      data.sequenced = true
    }
    if (sequence > 0) reconnectAttempt = 0
    if (sessionPhase.value === 'reconnecting') sessionPhase.value = 'running'
    return data
  }
  const handleDisconnect = () => {
    if (!isLive()) return
    closeEventSource(es)
    streamChunkBatcher.flushAll()
    sessionPhase.value = 'reconnecting'
    sessionHint.value = ''
    persistConversationCache()
    scheduleResume(sessionVersion, analyzingRef)
  }

  es.addEventListener('agent-message', (event) => {
    const data = acceptEvent(event, 'agent-message')
    if (data) processAgentMessage(data)
  })

  es.addEventListener('agent-status', (event) => {
    const data = acceptEvent(event, 'agent-status')
    if (data) handleAgentStatus(data)
  })

  es.addEventListener('agent-role-error', (event) => {
    const data = acceptEvent(event, 'agent-role-error')
    if (!data) return
    const roleCode = normalizeRoleCode(data.role)
    streamChunkBatcher.flushRole(roleCode)
    if (roleCode) agentStatusesInternal.value[roleCode] = 'FAILED'
    processAgentMessage({
      ...data,
      status: 'FAILED',
      contentOverride: true,
      content: data.partialOutput || data.content || data.error || '该角色分析失败'
    })
    ElMessage.warning(data.content || data.error || '部分分析角色执行失败，已继续降级分析')
    persistConversationCache()
  })

  es.addEventListener('session-error', (event) => {
    const data = acceptEvent(event, 'session-error')
    if (!data) return
    clearReconnectTimer()
    streamChunkBatcher.flushAll()
    analyzingRef.value = false
    unlockSession('failed', data.content || data.error || '本次分析失败，已保留收到的输出')
    closeEventSource(es)
    persistConversationCache()
    ElMessage.error(data.content || data.error || '分析失败')
  })

  es.addEventListener('session-cancelled', (event) => {
    if (acceptEvent(event, 'session-cancelled')) {
      applyPersistedResult({ status: 'CANCELLED' }, analyzingRef)
    }
  })

  es.addEventListener('session-complete', (event) => {
    const data = acceptEvent(event, 'session-complete')
    if (!data) return
    clearReconnectTimer()
    streamChunkBatcher.flushAll()
    analyzingRef.value = false
    unlockSession('completed')
    closeEventSource(es)
    persistConversationCache()
    ElMessage.success('分析完成')
  })

  es.addEventListener('stream-unavailable', event => {
    if (!isLive()) return
    const data = parseSseData(event, 'stream-unavailable')
    stopResuming(analyzingRef, data?.message || '错过的消息已超出保留范围，请在分析记录中查看最终结果')
  })
  es.onopen = () => {
    if (isLive() && sessionPhase.value === 'reconnecting') sessionPhase.value = 'running'
  }
  es.onerror = handleDisconnect
}

const startSSEAnalysis = async ({ cleanedQuery, targetRoles = [], analyzingRef }) => {
  if (sessionBusy.value) return
  const selectedStrategy = props.strategies.find(item => item.id === props.selectedStrategyId)
  if (targetRoles.length > 0 && selectedStrategy?.analysisMode === 'DEBATE') {
    analyzingRef.value = false
    sessionPhase.value = 'idle'
    ElMessage.warning('辩论模式暂不支持指定角色，请切换流水线模式或移除角色提及')
    return
  }

  const stockCode = props.selectedStock?.stockCode
  if (!stockCode) {
    analyzingRef.value = false
    return
  }

  // 发起新任务：关闭旧连接，失效在途的历史恢复请求，建立本次任务的请求版本。
  clearReconnectTimer()
  closeEventSource(activeEventSource)
  reconnectAttempt = 0
  conversationRestoreGuard.next()
  const sessionVersion = sessionGuard.next()

  // 一次研究对应一个当前任务视图：定向分析同样清空旧输出，旧投资经理结论不混入本次结果。
  const snapshot = {
    agentOutputs: agentOutputs.value,
    submittedQuery: submittedQuery.value,
    statuses: { ...agentStatusesInternal.value },
    sessionRoles: new Set(currentSessionRoles.value),
    debaterLabels: { ...debaterLabelOverrides.value },
    restoredNote: restoredNote.value,
    taskContext: taskContext.value,
    sessionId: activeSessionId.value,
    sequence: lastReceivedSequence,
    expanded: expandedDetails.value,
    debate: isDebateMode.value
  }

  streamChunkBatcher.flushAll()
  lastReceivedSequence = 0
  boundUserId.value = currentUserId()
  const taskId = newMessageId()
  taskContext.value = {
    id: taskId,
    stockCode,
    userId: currentUserId(),
    targetRoles: targetRoles.length ? [...targetRoles] : null,
    strategyId: props.selectedStrategyId
  }
  boundStockCode = stockCode
  sessionPhase.value = 'initiating'
  sessionHint.value = ''
  restoredNote.value = ''
  chatPinnedToBottom = true
  chatPinnedToBottomRef.value = true
  unreadNewContent.value = false
  currentSessionRoles.value = new Set()
  expandedDetails.value = {}
  debaterLabelOverrides.value = {}
  agentStatusesInternal.value = {}
  currentStepInternal.value = 0
  agentOutputs.value = []
  submittedQuery.value = ''

  const restoreSnapshot = () => {
    agentOutputs.value = snapshot.agentOutputs
    submittedQuery.value = snapshot.submittedQuery
    agentStatusesInternal.value = snapshot.statuses
    currentSessionRoles.value = snapshot.sessionRoles
    debaterLabelOverrides.value = snapshot.debaterLabels
    restoredNote.value = snapshot.restoredNote
    taskContext.value = snapshot.taskContext
    activeSessionId.value = snapshot.sessionId
    lastReceivedSequence = snapshot.sequence
    expandedDetails.value = snapshot.expanded
    isDebateMode.value = snapshot.debate
  }

  try {
    const initiateRes = await analysisApi.initiate({
      stockCode,
      query: cleanedQuery || '请分析这只股票的投资价值',
      strategyId: props.selectedStrategyId,
      targetRoles
    })

    if (!isMounted || !sessionGuard.isCurrent(sessionVersion)) return

    const { meetingId, ticket, analysisMode, debaterLabels } = initiateRes.data || {}
    if (!meetingId || !ticket) throw new Error('分析会话响应不完整')
    clearConversationClearMarker(stockCode)
    isDebateMode.value = analysisMode === 'DEBATE'
    debaterLabelOverrides.value = debaterLabels || {}
    activeSessionId.value = meetingId
    taskContext.value = { ...taskContext.value, id: meetingId, sessionId: meetingId }
    submittedQuery.value = cleanedQuery || '请分析这只股票的投资价值'
    sessionPhase.value = 'running'
    scrollChatToBottom()
    persistConversationCache()

    const es = new EventSource(`/api/analysis/stream/${encodeURIComponent(meetingId)}?ticket=${encodeURIComponent(ticket)}`)
    activeEventSource = es
    bindAnalysisStream(es, sessionVersion, analyzingRef)
  } catch (error) {
    if (!isMounted || !sessionGuard.isCurrent(sessionVersion)) return
    analyzingRef.value = false
    restoreSnapshot()
    unlockSession('failed', '发起分析失败，已恢复原视图；输入内容未丢失')
    ElMessage.error(error.message || '发起分析失败')
  }
}

// Expose methods for parent
defineExpose({
  restoreConversation,
  startSSEAnalysis,
  userQuery,
  parseMentionRoles,
  hasAnalysisKeyword,
  clearConversationClearMarker,
  isSessionBusy: sessionBusy
})

onBeforeUnmount(() => {
  chatResizeObserver?.disconnect()
  if (chatScrollFrame !== null) cancelAnimationFrame(chatScrollFrame)
  streamChunkBatcher.flushAll()
  persistConversationCache()
  streamChunkBatcher.dispose()
  isMounted = false
  clearReconnectTimer()
  closeEventSource(activeEventSource)
  if (_persistTimer) {
    clearTimeout(_persistTimer)
    _persistTimer = null
  }
})
</script>

<style scoped>
.right-panel {
  height: 100%;
  width: 100%;
  min-width: 0;
  background: var(--bg-secondary);
  border: 1px solid var(--border-primary);
  border-radius: 12px;
  box-shadow: var(--shadow-xs);
  display: flex;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
  transition: var(--transition-theme);
}

/* ---------- 密度变量：紧凑（默认） / 舒适 ---------- */
.research-chat {
  --research-body-size: 13px;
  --research-heading1-size: 15px;
  --research-heading-size: 14px;
  --research-line-height: 1.62;
}

.research-chat.density-comfortable {
  --research-body-size: 14px;
  --research-heading1-size: 16px;
  --research-heading-size: 15px;
  --research-line-height: 1.64;
}

.panel-header {
  padding: 10px 12px;
  border-bottom: 1px solid var(--border-secondary);
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  background: var(--bg-secondary);
  transition: var(--transition-theme);
}

.panel-title {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}

.panel-header h3 {
  margin: 0;
  font-size: var(--fs-section-title);
  font-weight: 600;
  color: var(--text-primary);
  white-space: nowrap;
}

.panel-stock {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-secondary);
  font-size: var(--fs-aux);
  font-variant-numeric: tabular-nums;
}

.right-panel-actions {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}

/* ---------- 聊天滚动区 ---------- */
.agent-chat {
  position: relative;
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior-y: contain;
  overflow-anchor: none;
  scrollbar-gutter: stable;
  padding: 8px 14px 12px;
  background: var(--chat-bg);
  -webkit-overflow-scrolling: touch;
  transition: var(--transition-theme);
}

.chat-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 40px 16px;
  color: var(--text-tertiary);
  text-align: center;
}

.chat-empty p {
  margin: 0;
  font-size: var(--fs-table);
}

.chat-empty-title {
  color: var(--text-secondary);
  font-size: var(--fs-body);
  font-weight: 600;
}

.chat-empty-desc {
  color: var(--text-tertiary);
  font-size: var(--fs-aux);
}

.suggest-list {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
  max-width: 420px;
}

.run-note {
  margin: 4px 0 8px;
  padding: 4px 8px;
  border-radius: 6px;
  background: var(--bg-tertiary);
  color: var(--text-secondary);
  font-size: var(--fs-aux);
}

.run-question {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-bottom: 10px;
  padding: 8px 12px;
  border-radius: 8px;
  background: var(--primary-light);
  border-left: 3px solid var(--primary-strong);
}

.run-question-label {
  color: var(--text-secondary);
  font-size: var(--fs-aux);
  font-weight: 600;
}

.run-question-text {
  color: var(--text-primary);
  font-size: var(--research-body-size);
  line-height: var(--research-line-height);
  white-space: pre-wrap;
  word-break: break-word;
}

.run-progress {
  margin-bottom: 10px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.run-status-text {
  color: var(--text-secondary);
  font-size: var(--fs-aux);
}

.run-status-text.failed {
  color: var(--danger);
}

.agent-stage-list {
  display: flex;
  align-items: center;
  gap: 4px;
  overflow-x: auto;
  -webkit-overflow-scrolling: touch;
  scrollbar-width: none;
}

.agent-stage-list::-webkit-scrollbar {
  display: none;
}

.agent-stage-tag {
  white-space: nowrap;
  font-size: var(--fs-aux);
}

.agent-stage-tag.running {
  box-shadow: 0 0 0 2px var(--primary-light);
}

/* ---------- 主输出 ---------- */
.run-main {
  margin-bottom: 12px;
  padding: 10px 12px;
  border: 1px solid var(--border-secondary);
  border-left: 3px solid var(--agent-portfolio);
  border-radius: 8px;
  background: var(--bg-secondary);
}

.run-main-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
}

.run-main-head h4 {
  margin: 0;
  font-size: var(--fs-section-title);
  font-weight: 600;
  color: var(--text-primary);
}

.run-main-actions {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}

.run-main-actions :deep(.el-button) {
  padding: 2px 6px;
  font-size: var(--fs-aux);
}

.quality-note {
  margin: 6px 0 0;
  font-size: var(--fs-aux);
  line-height: 1.5;
  color: var(--text-secondary);
  overflow-wrap: anywhere;
}

.thinking-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--primary);
  animation: thinking-bounce 1.2s infinite ease-in-out;
}

@keyframes thinking-bounce {
  0%, 80%, 100% { opacity: 0.3; transform: scale(0.8); }
  40% { opacity: 1; transform: scale(1); }
}

.message-status {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--text-tertiary);
  font-size: var(--fs-aux);
  font-weight: 500;
}

.message-status.failed {
  color: var(--el-color-danger);
}

.message-status.streaming {
  color: var(--primary-text);
}

.process-placeholder {
  display: flex;
  align-items: center;
  gap: 7px;
  margin: 5px 0 3px;
  padding: 8px 10px;
  border-radius: 7px;
  background: var(--bg-tertiary);
  color: var(--text-secondary);
  font-size: var(--fs-aux);
}

/* ---------- 过程区 ---------- */
.run-process {
  margin-top: 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.run-process-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}

.run-process-head h4 {
  margin: 0;
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--text-primary);
}

.run-process-meta {
  color: var(--text-secondary);
  font-size: var(--fs-aux);
}

.run-banner {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 10px 0;
  padding: 8px 12px;
  border-radius: 8px;
  font-size: var(--fs-table);
}

.run-banner.failed {
  background: var(--danger-light);
  color: var(--danger);
}

.run-banner.disconnected {
  background: var(--warning-light);
  color: var(--warning);
}

.run-banner.cancelled {
  background: var(--bg-secondary);
  color: var(--text-secondary);
}

.loading-indicator {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: var(--text-tertiary);
  padding: 16px;
  font-size: var(--fs-table);
}

.back-to-bottom {
  position: sticky;
  bottom: 8px;
  margin: 0 auto;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 5px 12px;
  border: 1px solid var(--border-primary);
  border-radius: 999px;
  background: var(--bg-elevated);
  color: var(--primary-text);
  font-size: var(--fs-aux);
  cursor: pointer;
  box-shadow: var(--shadow-md);
}

.back-to-bottom:focus-visible {
  outline: 2px solid var(--primary-strong);
}

.fade-enter-active,
.fade-leave-active {
  transition: opacity 0.15s ease;
}

.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}

/* ---------- Markdown 排版（覆盖 markstream 默认令牌，字号真正作用于渲染节点） ---------- */
.markdown-content {
  /* markstream-vue 在 p/li/td 等节点上直接引用这些变量；只改容器 font-size 无效 */
  --ms-text-body: var(--research-body-size);
  --ms-leading-body: var(--research-line-height);
  --ms-text-h1: var(--research-heading1-size);
  --ms-text-h2: var(--research-heading1-size);
  --ms-text-h3: var(--research-heading-size);
  --ms-text-h4: var(--research-heading-size);
  --ms-text-h5: var(--research-heading-size);
  --ms-text-h6: var(--research-heading-size);
  --ms-weight-h1: 600;
  --ms-weight-h2: 600;
  --ms-weight-h3: 600;
  --ms-weight-h4: 600;
  font-size: var(--research-body-size);
  line-height: var(--research-line-height);
  color: var(--text-primary);
  overflow-wrap: anywhere;
  word-break: break-word;
}

.run-main-body {
  padding-top: 2px;
}

.markdown-content :deep(h1),
.markdown-content :deep(h2),
.markdown-content :deep(h3),
.markdown-content :deep(h4) {
  margin: 10px 0 6px;
  color: var(--text-primary);
  font-size: var(--ms-text-h3);
  line-height: 1.45;
  font-weight: 600;
}

.markdown-content :deep(h1),
.markdown-content :deep(h2) {
  font-size: var(--ms-text-h1);
}

.markdown-content :deep(h1:first-child),
.markdown-content :deep(h2:first-child),
.markdown-content :deep(h3:first-child) {
  margin-top: 0;
}

.markdown-content :deep(p) {
  margin: 4px 0;
}

.markdown-content :deep(ul),
.markdown-content :deep(ol) {
  padding-left: 18px;
  margin: 3px 0;
}

.markdown-content :deep(li) {
  margin: 2px 0;
}

.markdown-content :deep(li > p) {
  margin: 2px 0;
}

.markdown-content :deep(strong) {
  font-weight: 600;
}

.markdown-content :deep(a) {
  color: var(--primary-text);
}

.markdown-content :deep(code) {
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--code-bg);
  color: var(--code-color);
  font-size: 0.92em;
  font-variant-numeric: tabular-nums;
}

.markdown-content :deep(pre) {
  margin: 6px 0;
  padding: 8px 10px;
  background: var(--pre-bg);
  color: var(--pre-color);
  border-radius: 6px;
  overflow: auto;
  max-width: 100%;
}

.markdown-content :deep(.code-block-wrap) {
  position: relative;
}

.markdown-content :deep(.code-copy-btn) {
  position: absolute;
  right: 8px;
  top: 8px;
  border: 1px solid rgba(147, 173, 226, 0.5);
  border-radius: 6px;
  background: rgba(23, 42, 71, 0.85);
  color: #d5e6ff;
  font-size: 12px;
  padding: 2px 8px;
  cursor: pointer;
}

.markdown-content :deep(pre code) {
  padding: 0;
  background: transparent;
  color: inherit;
}

.markdown-content :deep(blockquote) {
  margin: 6px 0;
  padding: 6px 10px;
  border-left: 3px solid var(--primary-strong);
  background: var(--primary-lighter);
  color: var(--text-secondary);
}

.markdown-content :deep(table) {
  width: 100%;
  border-collapse: collapse;
  margin: 6px 0;
  font-size: calc(var(--research-body-size) - 1px);
  font-variant-numeric: tabular-nums;
  display: block;
  overflow-x: auto;
}

.markdown-content :deep(th),
.markdown-content :deep(td) {
  border: 1px solid var(--border-primary);
  padding: 4px 6px;
  text-align: left;
}

.markdown-content :deep(th) {
  background: var(--bg-tertiary);
  font-weight: 500;
}

@media (max-width: 768px) {
  .agent-chat {
    padding: 8px 10px 12px;
  }
}
</style>
