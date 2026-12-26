<template>
  <article class="role-output" :class="getRoleClass(msg.role)" :style="{ '--role-color': roleColor }">
    <header class="role-output-head">
      <div class="role-output-identity">
        <span class="role-dot" aria-hidden="true" />
        <span class="role-output-name">{{ roleName }}</span>
        <span class="message-status" :class="{ streaming, failed: msg.status === 'FAILED' }">
          <template v-if="streaming">
            <span class="thinking-dot"></span>
            分析中
          </template>
          <template v-else-if="msg.status === 'FAILED'">分析失败</template>
          <template v-else-if="msg.status === 'COMPLETED'">已完成</template>
          <template v-else-if="msg.status === 'CANCELLED'">已中止</template>
          <template v-else>状态待确认</template>
        </span>
      </div>
      <div class="role-output-actions">
        <el-button v-if="hasText" text size="small" @click="$emit('copy')">复制</el-button>
        <el-button v-if="hasText" text size="small" @click="$emit('toggle-expand')">
          {{ expanded ? '收起全文' : '查看全文' }}
        </el-button>
      </div>
    </header>

    <div v-if="msg.toolCalls?.length" class="tool-section">
      <button
        type="button"
        class="tool-section-toggle"
        :aria-expanded="toolsExpanded"
        @click="$emit('toggle-tools')"
      >
        <span class="tool-section-label">
          <Icon icon="mdi:database-search-outline" />
          数据准备
        </span>
        <span class="tool-section-meta">{{ toolProgressText }}</span>
        <span class="tool-section-chevron" aria-hidden="true"></span>
      </button>
      <div v-if="toolsExpanded" class="tool-calls">
        <div
          v-for="(tool, toolIndex) in msg.toolCalls"
          :key="`${msg.role}-${toolIndex}-${toolEntryName(tool)}`"
          class="tool-call-item"
        >
          <div class="tool-call-row">
            <el-tag size="small" :type="toolTagType(tool)" effect="plain" class="tool-call-tag">
              <span v-if="tool.status === 'calling'" class="tool-call-icon tool-calling-icon">
                <el-icon class="is-loading" :size="12"><Loading /></el-icon>
              </span>
              <span v-else-if="tool.status === 'done'" class="tool-call-icon tool-done-icon"><Icon icon="mdi:check" /></span>
              <span v-else class="tool-call-icon"><Icon icon="mdi:wrench" /></span>
              {{ toolDisplayName(tool) }}
            </el-tag>
            <el-tag v-if="isMcpTool(tool)" size="small" type="info" effect="dark" class="tool-source-tag">MCP</el-tag>
          </div>
          <div v-if="tool.brief" class="tool-brief-md">
            <MarkdownRender :is-dark="reportDark"
              :content="normalizeMarkdownForRender(normalizeToolBriefText(tool.brief))"
              mode="minimal"
              :smooth-streaming="false"
              :fade="false"
              :final="true"
            />
          </div>
        </div>
      </div>
    </div>

    <div v-if="streaming && !hasText && msg.reasoningContent" class="process-placeholder">
      <el-icon class="is-loading"><Loading /></el-icon>
      <span>正在梳理分析思路…</span>
    </div>

    <div v-if="!expanded && hasText" class="collapsed-preview markdown-content">
      {{ collapsedPreview }}
    </div>
    <div v-else-if="hasText" class="markdown-content role-output-body">
      <MarkdownRender :is-dark="reportDark"
        mode="chat"
        :smooth-streaming="streaming ? 'auto' : false"
        :fade="false"
        :custom-id="`role-output-${msg.id || msg.role}`"
        :content="normalizeMarkdownForRender(displayText)"
        :final="!streaming"
      />
    </div>
  </article>
</template>

<script setup>
import { useTheme } from '@/composables/useTheme'
const { isDark: reportDark } = useTheme()
import { computed, defineAsyncComponent } from 'vue'
import { Loading } from '@element-plus/icons-vue'
import { Icon } from '@iconify/vue'
import { normalizeMarkdownForRender } from '@/utils/markdownNormalize'
import { getToolCallEntryName } from '@/utils/toolCalls'

const MarkdownRender = defineAsyncComponent(async () => {
  await import('markstream-vue/index.css')
  return (await import('markstream-vue')).default
})

const props = defineProps({
  msg: { type: Object, required: true },
  roleName: { type: String, default: '' },
  roleColor: { type: String, default: 'var(--primary)' },
  streaming: { type: Boolean, default: false },
  expanded: { type: Boolean, default: false },
  toolsExpanded: { type: Boolean, default: false },
  displayText: { type: String, default: '' },
  collapsedPreview: { type: String, default: '' }
})

defineEmits(['toggle-expand', 'toggle-tools', 'copy'])

const hasText = computed(() => Boolean(props.displayText))

const toolEntryName = (tool) => getToolCallEntryName(tool)

const toolProgressText = computed(() => {
  const tools = props.msg.toolCalls || []
  if (!tools.length) return ''
  const completed = tools.filter(tool => typeof tool !== 'object' || tool?.status === 'done').length
  if (completed === tools.length) return `${tools.length} 项已完成`
  return `${completed}/${tools.length} 项完成`
})

const getRoleClass = (role) => role?.toLowerCase().replaceAll('_', '-')

const toolTagType = (tool) => {
  if (typeof tool === 'string') return 'warning'
  switch (tool.status) {
    case 'calling': return 'primary'
    case 'done': return 'success'
    default: return 'warning'
  }
}

const TOOL_NAMES = {
  get_stock_quote: '实时行情',
  get_research_reports: '研究报告',
  get_kline_data: 'K 线数据',
  get_financial_indicators: '财务指标',
  get_shareholder_concentration: '股东集中度',
  get_stock_sentiment: '市场舆情',
  get_stock_guba_hot_comments: '股吧热评',
  get_technical_indicators: '技术指标',
  search_stock_news: '个股新闻',
  get_stock_news: '个股新闻'
}

const toolDisplayName = (tool) => {
  const name = typeof tool === 'string' ? tool : (tool.name || '')
  return TOOL_NAMES[name] || name || '数据工具'
}

const isMcpTool = (tool) => {
  const name = typeof tool === 'string' ? tool : tool?.name
  return typeof name === 'string' && name.startsWith('mcp_')
}

const normalizeToolBriefText = (raw) => {
  if (raw == null || raw === '') return ''
  let s = String(raw).trim()
  if (s.length >= 2 && s[0] === '"') {
    const last = s[s.length - 1]
    if (last === '"') {
      try {
        const parsed = JSON.parse(s)
        if (typeof parsed === 'string') s = parsed
      } catch {
        s = s.slice(1, -1).replace(/\\n/g, '\n').replace(/\\r/g, '').replace(/\\"/g, '"')
      }
    } else {
      s = s.slice(1).replace(/\\n/g, '\n').replace(/\\"/g, '"')
    }
  }
  s = s.replace(/\\n/g, '\n').replace(/\\r\\n?/g, '\n').replace(/\\t/g, '\t')
  return s.trim()
}
</script>

<style scoped>
.role-output {
  border: 1px solid var(--border-secondary);
  border-radius: 8px;
  background: var(--bg-secondary);
  padding: 8px 10px;
  overflow: hidden;
}

.role-output-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  margin-bottom: 4px;
}

.role-output-identity {
  display: flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
}

.role-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--role-color, var(--primary));
  flex-shrink: 0;
}

.role-output-name {
  font-weight: 600;
  font-size: var(--fs-table);
  color: var(--text-primary);
  white-space: nowrap;
}

.message-status {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  flex-shrink: 0;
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

.role-output-actions {
  display: flex;
  align-items: center;
  gap: 2px;
  flex-shrink: 0;
}

.role-output-actions :deep(.el-button) {
  padding: 2px 6px;
  font-size: var(--fs-aux);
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

.tool-section {
  margin: 5px 0 6px;
  border: 1px solid var(--border-secondary);
  border-radius: 7px;
  background: var(--bg-tertiary);
  overflow: hidden;
}

.tool-section-toggle {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 6px 8px;
  border: 0;
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
  font: inherit;
  font-size: var(--fs-aux);
  text-align: left;
  user-select: none;
}

.tool-section-toggle:focus-visible {
  outline: 2px solid var(--primary-strong);
  outline-offset: -2px;
}

.tool-section-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-weight: 600;
}

.tool-section-meta {
  margin-left: auto;
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
}

.tool-section-chevron::before {
  content: '›';
  color: var(--text-tertiary);
  font-size: 14px;
  line-height: 1;
}

.tool-section-toggle[aria-expanded="true"] .tool-section-chevron::before {
  transform: rotate(90deg);
  display: inline-block;
}

.tool-calls {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 0 8px 8px;
  border-top: 1px solid var(--border-secondary);
}

.tool-call-item {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 3px;
  min-width: 0;
}

.tool-call-row {
  display: flex;
  align-items: center;
  gap: 4px;
  min-height: 24px;
}

.tool-call-tag {
  flex-shrink: 0;
}

.tool-source-tag {
  flex-shrink: 0;
  letter-spacing: 0.5px;
}

.tool-call-icon {
  margin-right: 2px;
  font-size: 12px;
}

.tool-calling-icon {
  display: inline-flex;
  vertical-align: middle;
}

.tool-done-icon {
  color: #67c23a;
  font-weight: bold;
}

.tool-brief-md {
  overflow: visible;
  padding: 6px 8px;
  border-radius: 6px;
  background: var(--bg-secondary);
  border: 1px solid var(--border-secondary);
  font-size: var(--fs-aux);
  line-height: 1.45;
  color: var(--text-secondary);
  word-break: break-word;
}

.tool-brief-md :deep(h1),
.tool-brief-md :deep(h2),
.tool-brief-md :deep(h3),
.tool-brief-md :deep(h4) {
  margin: 2px 0 4px;
  font-size: var(--fs-aux);
  font-weight: 600;
  line-height: 1.35;
  color: var(--text-primary);
}

.tool-brief-md :deep(p) {
  margin: 2px 0;
}

.tool-brief-md :deep(ul),
.tool-brief-md :deep(ol) {
  margin: 2px 0 4px;
  padding-left: 18px;
}

.tool-brief-md :deep(li) {
  margin: 1px 0;
}

.tool-brief-md :deep(strong) {
  font-weight: 600;
  color: var(--text-primary);
}

.tool-brief-md :deep(pre),
.tool-brief-md :deep(.code-block-wrap) {
  margin: 4px 0;
  font-size: 12px;
}

.tool-brief-md :deep(a) {
  color: var(--primary-text);
}

.tool-brief-md :deep(table) {
  width: max-content;
  max-width: 100%;
  border-collapse: collapse;
  font-size: 12px;
  margin: 4px 0;
}

.tool-brief-md :deep(th),
.tool-brief-md :deep(td) {
  border: 1px solid var(--border-secondary);
  padding: 2px 6px;
  text-align: left;
}

.collapsed-preview {
  position: relative;
  white-space: pre-wrap;
  color: var(--text-secondary);
  background: var(--bg-tertiary);
  border: 1px solid var(--border-secondary);
  border-radius: 6px;
  padding: 8px 10px;
  max-height: 150px;
  overflow: hidden;
}

.collapsed-preview::after {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 36px;
  background: linear-gradient(to bottom, transparent, var(--bg-tertiary));
}
</style>
