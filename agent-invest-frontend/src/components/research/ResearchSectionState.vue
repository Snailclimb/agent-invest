<template>
  <div class="research-section-state" :data-state="viewState">
    <div v-if="!showWhileLoading && (viewState === 'idle' || viewState === 'loading')" class="state-placeholder">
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
        :title="degradedMessage"
        type="warning"
        show-icon
        :closable="false"
      />
      <div v-if="sectionTitle || viewState === 'refreshing'" class="section-toolbar">
        <span v-if="sectionTitle" class="section-title">{{ sectionTitle }}</span>
        <span v-if="viewState === 'refreshing'" class="refreshing-tip" role="status">
          <el-icon class="is-loading" :size="14" aria-hidden="true"><Loading /></el-icon>
          正在更新
        </span>
        <el-button v-else link size="small" @click="$emit('retry')">刷新</el-button>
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
import { Loading } from '@element-plus/icons-vue'
import { resolveResearchSectionState } from '@/utils/researchWorkbench'

const props = defineProps({
  state: { type: Object, default: () => ({ status: 'idle' }) },
  showWhileLoading: { type: Boolean, default: false },
  sectionTitle: { type: String, default: '' },
  emptyText: { type: String, default: '暂无数据' }
})

defineEmits(['retry'])

const viewState = computed(() => resolveResearchSectionState(props.state))
const sources = computed(() => Array.isArray(props.state?.sources) ? props.state.sources : [])
const degradedMessage = computed(() => {
  const cached = sources.value.find(source => source.stale && source.fetchedAt)
  if (!cached) return '部分数据源暂时不可用，以下内容为可用数据'
  const time = new Date(cached.fetchedAt).toLocaleString('zh-CN', { hour12: false })
  const subject = cached.name === 'concepts-cache' ? '概念板块' : ''
  return `${subject}更新失败，当前显示 ${time} 采集的缓存数据`
})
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
.section-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
  color: var(--text-secondary);
  font-size: 12px;
}
.section-title { font-weight: 600; }
.refreshing-tip { display: flex; align-items: center; gap: 4px; }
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
</style>
