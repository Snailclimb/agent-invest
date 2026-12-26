<template>
  <ResearchSectionState :state="state" empty-text="暂无公告、研报或新闻" @retry="$emit('refresh')">
    <div class="section-toolbar">
      <el-radio-group v-model="eventType" size="small">
        <el-radio-button value="announcements">公告</el-radio-button>
        <el-radio-button value="reports">研报</el-radio-button>
        <el-radio-button value="news">新闻</el-radio-button>
      </el-radio-group>
      <el-button link size="small" @click="$emit('refresh')">刷新</el-button>
    </div>
    <div v-if="items.length" class="event-list">
      <article v-for="(item, index) in items" :key="itemKey(item, index)" class="event-item">
        <div class="event-meta">
          <el-tag size="small" effect="plain">{{ typeLabel }}</el-tag>
          <span>{{ eventTime(item) }}</span>
          <span>{{ eventSource(item) }}</span>
        </div>
        <button
          v-if="eventUrl(item)"
          class="event-title is-link"
          type="button"
          @click="openUrl(eventUrl(item))"
        >
          {{ item.title || '未命名资讯' }}
        </button>
        <div v-else class="event-title">{{ item.title || '未命名资讯' }}</div>
        <p v-if="item.content" class="event-summary">{{ item.content }}</p>
      </article>
    </div>
    <el-empty v-else :description="`暂无${typeLabel}`" :image-size="52" />
  </ResearchSectionState>
</template>

<script setup>
import { computed, ref } from 'vue'
import ResearchSectionState from './ResearchSectionState.vue'
import { isSafeResearchUrl } from '@/utils/researchWorkbench'

const props = defineProps({ state: { type: Object, required: true } })
defineEmits(['refresh'])

const eventType = ref('announcements')
const items = computed(() => {
  const value = props.state?.data?.[eventType.value]
  return Array.isArray(value) ? value : []
})
const typeLabel = computed(() => ({ announcements: '公告', reports: '研报', news: '新闻' })[eventType.value])

const eventTime = item => item.date || item.publishDate || item.time || '-'
const eventSource = item => item.type || item.orgSName || item.source || ''
const eventUrl = item => {
  const url = item.url || item.encodeUrl || ''
  return isSafeResearchUrl(url) ? url : ''
}
const itemKey = (item, index) => `${eventType.value}-${item.title || ''}-${eventTime(item)}-${index}`
const openUrl = url => {
  if (!isSafeResearchUrl(url)) return
  window.open(url, '_blank', 'noopener,noreferrer')
}
</script>

<style scoped>
.section-toolbar { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; }
.event-list { display: flex; flex-direction: column; gap: 8px; }
.event-item {
  padding: 10px;
  border: 1px solid var(--glass-border);
  border-radius: 9px;
  background: var(--glass-bg);
}
.event-meta { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; color: var(--text-tertiary); font-size: 11px; }
.event-title { margin-top: 7px; color: var(--text-primary); font-size: 13px; font-weight: 600; line-height: 1.5; }
.event-title.is-link {
  padding: 0;
  border: 0;
  background: transparent;
  text-align: left;
  cursor: pointer;
}
.event-title.is-link:hover { color: var(--el-color-primary); }
.event-summary {
  display: -webkit-box;
  overflow: hidden;
  margin: 6px 0 0;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.6;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 3;
}
</style>
