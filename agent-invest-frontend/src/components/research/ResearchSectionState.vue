<template>
  <div class="research-section-state" :data-state="viewState">
    <div v-if="viewState === 'idle' || viewState === 'loading'" class="state-placeholder">
      <el-skeleton :rows="3" animated />
    </div>
    <div v-else-if="viewState === 'empty'" class="state-placeholder">
      <el-empty :description="emptyText" :image-size="52" />
      <el-button size="small" @click="$emit('retry')">重新加载</el-button>
    </div>
    <div v-else-if="viewState === 'error'" class="state-placeholder">
      <el-alert
        :title="errorMessage || '数据源暂时不可用'"
        type="error"
        show-icon
        :closable="false"
      />
      <el-button type="primary" size="small" @click="$emit('retry')">重试</el-button>
    </div>
    <template v-else>
      <el-alert
        v-if="viewState === 'degraded'"
        class="degraded-alert"
        title="部分数据源暂时不可用，以下内容为可用数据"
        type="warning"
        show-icon
        :closable="false"
      />
      <div v-if="viewState === 'refreshing'" class="refreshing-tip">
        <Icon icon="mdi:loading" class="spin" />
        正在更新
      </div>
      <slot />
      <div v-if="sources.length" class="source-list">
        <span v-for="source in sources" :key="source.name" class="source-item">
          {{ sourceLabel(source) }}
        </span>
      </div>
    </template>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { Icon } from '@iconify/vue'
import { resolveResearchSectionState } from '@/utils/researchWorkbench'

const props = defineProps({
  state: { type: Object, default: () => ({ status: 'idle' }) },
  emptyText: { type: String, default: '暂无数据' }
})

defineEmits(['retry'])

const viewState = computed(() => resolveResearchSectionState(props.state))
const sources = computed(() => Array.isArray(props.state?.sources) ? props.state.sources : [])
const errorMessage = computed(() => props.state?.errorMessage || '')

const sourceLabel = source => {
  const time = source.fetchedAt ? new Date(source.fetchedAt).toLocaleString('zh-CN', { hour12: false }) : ''
  const status = source.status === 'FAILED' ? '失败' : source.status === 'EMPTY' ? '空' : '正常'
  return [source.name, status, source.stale ? '缓存' : '', time].filter(Boolean).join(' · ')
}
</script>

<style scoped>
.research-section-state { min-height: 72px; }
.state-placeholder {
  display: flex;
  flex-direction: column;
  gap: 10px;
  align-items: stretch;
  justify-content: center;
  min-height: 110px;
}
.state-placeholder :deep(.el-button) { align-self: center; }
.degraded-alert { margin-bottom: 10px; }
.refreshing-tip {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-bottom: 8px;
  color: var(--text-secondary);
  font-size: 12px;
}
.spin { animation: spin 1s linear infinite; }
.source-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 10px;
  color: var(--text-tertiary);
  font-size: 11px;
}
.source-item {
  padding: 3px 6px;
  border-radius: 6px;
  background: var(--bg-tertiary);
}
@keyframes spin { to { transform: rotate(360deg); } }
</style>
