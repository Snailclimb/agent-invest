<template>
  <div class="research-composer">
    <div v-if="mentionState.visible" class="mention-dropdown">
      <div class="mention-title">选择要 @ 的 Agent（Enter 确认，Esc 关闭）</div>
      <div
        v-for="item in mentionCandidates"
        :key="item.role"
        class="mention-item"
        :class="{ active: mentionCandidates[mentionActiveIndex]?.role === item.role }"
        @mousedown.prevent="selectMention(item)"
      >
        <span class="mention-name">@{{ item.trigger }}</span>
        <span class="mention-desc">{{ item.desc }}</span>
      </div>
      <div v-if="!mentionCandidates.length" class="mention-empty">无匹配 Agent</div>
    </div>

    <el-input
      ref="chatInputRef"
      :model-value="modelValue"
      type="textarea"
      :rows="2"
      :autosize="{ minRows: 2, maxRows: 5 }"
      :placeholder="stockSelected ? '输入本次研究要求，支持 @角色' : '请先选择股票'"
      @update:model-value="$emit('update:modelValue', $event)"
      @input="handleQueryInput"
      @click="updateMentionState"
      @keyup="updateMentionState"
      @blur="handleQueryBlur"
      @keydown="onKeydown"
    />

    <div class="composer-toolbar">
      <div class="composer-tools">
        <el-select
          :model-value="selectedStrategyId"
          size="small"
          class="strategy-select"
          placeholder="选择策略"
          :disabled="sessionBusy"
          @update:model-value="$emit('strategy-change', $event)"
        >
          <el-option v-for="s in strategies" :key="s.id" :label="s.name" :value="s.id" />
        </el-select>
        <el-button
          size="small"
          text
          class="mention-trigger"
          :disabled="sessionBusy || !stockSelected"
          title="在输入框插入 @，定向指定分析角色"
          @click="insertMentionAt"
        >
          指定角色
        </el-button>
        <span class="composer-tip">Ctrl / ⌘ + Enter 开始分析</span>
      </div>
      <el-tooltip :disabled="sendEnabled" :content="sendDisabledReason" placement="top">
        <span>
          <el-button
            type="primary"
            class="composer-send"
            :loading="sessionBusy"
            :disabled="!sendEnabled"
            @click="$emit('submit')"
          >
            {{ sessionBusy ? '分析中' : '开始分析' }}
          </el-button>
        </span>
      </el-tooltip>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, ref, useTemplateRef, onBeforeUnmount } from 'vue'

const props = defineProps({
  modelValue: { type: String, default: '' },
  strategies: { type: Array, default: () => [] },
  selectedStrategyId: { default: null },
  sessionBusy: { type: Boolean, default: false },
  stockSelected: { type: Boolean, default: false }
})

const emit = defineEmits(['update:modelValue', 'submit', 'strategy-change'])

const chatInputRef = useTemplateRef('chatInputRef')
const mentionActiveIndex = ref(0)
const mentionState = ref({
  visible: false,
  keyword: '',
  start: -1,
  end: -1
})
let mentionBlurTimer = null

const mentionOptions = [
  { trigger: '研究员', role: 'RESEARCHER', desc: '负责信息收集与新闻梳理' },
  { trigger: '技术分析师', role: 'TECHNICAL_ANALYST', desc: '侧重K线与技术指标' },
  { trigger: '舆情分析师', role: 'SENTIMENT_ANALYST', desc: '分析股吧舆情与市场情绪' },
  { trigger: '投资经理', role: 'PORTFOLIO_MANAGER', desc: '给出最终投资建议' }
]

const sendEnabled = computed(() => props.stockSelected && !props.sessionBusy)
const sendDisabledReason = computed(() => {
  if (!props.stockSelected) return '请先选择股票'
  if (props.sessionBusy) return '当前研究进行中，完成后可再次发起'
  return ''
})

const mentionCandidates = computed(() => {
  const keyword = mentionState.value.keyword.trim().toLowerCase()
  if (!keyword) return mentionOptions
  return mentionOptions.filter(item =>
    item.trigger.toLowerCase().includes(keyword) ||
    item.role.toLowerCase().includes(keyword)
  )
})

const getTextareaEl = () => chatInputRef.value?.textarea || null

const updateMentionState = () => {
  const textarea = getTextareaEl()
  const text = props.modelValue || ''
  const cursorPos = textarea?.selectionStart ?? text.length
  const leftText = text.slice(0, cursorPos)
  const matched = leftText.match(/@([^\s@]*)$/)
  if (!matched) {
    mentionState.value = { visible: false, keyword: '', start: -1, end: -1 }
    mentionActiveIndex.value = 0
    return
  }
  const whole = matched[0]
  const keyword = matched[1] || ''
  const keywordChanged = keyword !== mentionState.value.keyword
  mentionState.value = {
    visible: true,
    keyword,
    start: cursorPos - whole.length,
    end: cursorPos
  }
  if (keywordChanged) {
    mentionActiveIndex.value = 0
  }
}

const handleQueryInput = () => {
  nextTick(updateMentionState)
}

const handleQueryBlur = () => {
  if (mentionBlurTimer) clearTimeout(mentionBlurTimer)
  mentionBlurTimer = setTimeout(() => {
    mentionState.value.visible = false
  }, 120)
}

const moveMentionSelection = (delta) => {
  if (!mentionCandidates.value.length) {
    mentionActiveIndex.value = 0
    return
  }
  const next = mentionActiveIndex.value + delta
  if (next < 0) {
    mentionActiveIndex.value = mentionCandidates.value.length - 1
    return
  }
  mentionActiveIndex.value = next % mentionCandidates.value.length
}

// 统一键盘处理：@候选优先消费；Cmd/Ctrl+Enter 发送；Enter 换行；输入法组词阶段不触发发送。
const onKeydown = (event) => {
  if (event.isComposing || event.keyCode === 229) return
  if (event.repeat && event.key === 'Enter' && (event.ctrlKey || event.metaKey)) {
    event.preventDefault()
    return
  }
  if (mentionState.value.visible) {
    if (event.key === 'ArrowDown') {
      event.preventDefault()
      moveMentionSelection(1)
      return
    }
    if (event.key === 'ArrowUp') {
      event.preventDefault()
      moveMentionSelection(-1)
      return
    }
    if (event.key === 'Escape') {
      event.preventDefault()
      mentionState.value.visible = false
      return
    }
    if (event.key === 'Enter' || event.key === 'Tab') {
      if (!mentionCandidates.value.length) return
      event.preventDefault()
      const selected = mentionCandidates.value[mentionActiveIndex.value] || mentionCandidates.value[0]
      selectMention(selected)
      return
    }
  }

  if (event.key === 'Enter' && !event.shiftKey && (event.ctrlKey || event.metaKey) && !event.isComposing) {
    event.preventDefault()
    if (sendEnabled.value) emit('submit')
  }
}

const applyText = (nextText, caret) => {
  emit('update:modelValue', nextText)
  nextTick(() => {
    const textarea = getTextareaEl()
    if (!textarea) return
    textarea.focus()
    if (Number.isFinite(caret)) textarea.setSelectionRange(caret, caret)
  })
}

const selectMention = (item) => {
  const text = props.modelValue || ''
  const { start, end } = mentionState.value
  if (start < 0 || end < 0 || end < start) return
  const inserted = `@${item.trigger} `
  applyText(`${text.slice(0, start)}${inserted}${text.slice(end)}`, start + inserted.length)
  mentionState.value.visible = false
  mentionActiveIndex.value = 0
}

const insertMentionAt = () => {
  const text = props.modelValue || ''
  const textarea = getTextareaEl()
  const caret = textarea ? (textarea.selectionStart ?? text.length) : text.length
  const pad = text && !/\s$/.test(text.slice(0, caret)) ? ' ' : ''
  const insertAt = caret + pad.length
  applyText(`${text.slice(0, caret)}${pad}@${text.slice(caret)}`, insertAt + 1)
  nextTick(updateMentionState)
}

onBeforeUnmount(() => clearTimeout(mentionBlurTimer))

defineExpose({ focus: () => getTextareaEl()?.focus?.() })
</script>

<style scoped>
.research-composer {
  flex-shrink: 0;
  padding: 8px 12px 10px;
  border-top: 1px solid var(--border-secondary);
  background: var(--bg-secondary);
  position: relative;
  transition: var(--transition-theme);
}

.composer-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  margin-top: 8px;
}

.composer-tools {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex-wrap: wrap;
}

.strategy-select {
  max-width: 150px;
}

.composer-tip {
  color: var(--text-tertiary);
  font-size: var(--fs-aux);
  white-space: nowrap;
}

.composer-send {
  flex-shrink: 0;
}

.research-composer :deep(.el-textarea__inner) {
  font-size: var(--research-body-size, 13px);
  line-height: 1.6;
}

@media (max-width: 768px) {
  .research-composer {
    padding: 8px 10px 10px;
    padding-bottom: calc(10px + env(safe-area-inset-bottom, 0px));
  }

  .research-composer :deep(.el-textarea__inner) {
    font-size: 16px;
  }

  .composer-send {
    min-height: 40px;
  }

  .mention-trigger {
    min-height: 32px;
  }
}

.mention-dropdown {
  position: absolute;
  left: 12px;
  right: 12px;
  bottom: 100%;
  z-index: 30;
  border: 1px solid var(--border-primary);
  background: var(--bg-elevated);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-lg);
  max-height: 200px;
  overflow-y: auto;
}

.mention-title {
  padding: 6px 10px;
  font-size: var(--fs-aux);
  color: var(--text-tertiary);
  border-bottom: 1px solid var(--border-secondary);
}

.mention-item {
  padding: 8px 10px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  cursor: pointer;
  transition: background 0.1s ease;
  gap: 8px;
  min-height: 40px;
}

.mention-item:hover,
.mention-item.active {
  background: var(--bg-hover);
}

.mention-name {
  color: var(--text-primary);
  font-weight: 600;
  font-size: var(--fs-table);
  white-space: nowrap;
}

.mention-desc {
  color: var(--text-secondary);
  font-size: var(--fs-aux);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mention-empty {
  padding: 10px;
  color: var(--text-tertiary);
  font-size: var(--fs-aux);
}
</style>
