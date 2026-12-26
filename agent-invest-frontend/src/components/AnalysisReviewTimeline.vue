<template>
  <div class="timeline">
    <div
      v-for="event in events"
      :key="event.sessionId"
      class="timeline-item"
      :class="{ active: event.sessionId === selectedSessionId }"
      @click="emit('select-event', event)"
    >
      <div class="timeline-dot" :class="'dot-' + (event.stance || 'NEUTRAL').toLowerCase()" />
      <div class="timeline-content">
        <div class="timeline-header">
          <span class="timeline-time">{{ event.analysisTime }}</span>
          <span :class="stanceClass(event.stance)" class="timeline-stance">{{ stanceLabel(event.stance) }}</span>
          <el-tag v-if="event.verificationStatus" :type="verifyStatusType(event.verificationStatus)" size="small">
            {{ verifyStatusLabel(event.verificationStatus) }}
          </el-tag>
        </div>
        <div class="timeline-meta">
          <span v-if="event.confidence != null">置信度 {{ event.confidence }}</span>
          <span v-if="event.returnPct != null" :class="returnClass(event.returnPct)">
            {{ formatPct(event.returnPct) }}
          </span>
          <span v-if="event.directionHit != null">
            <el-tag :type="event.directionHit ? 'success' : 'danger'" size="small">
              {{ event.directionHit ? '命中' : '未中' }}
            </el-tag>
          </span>
          <span v-if="event.score != null">评分 {{ event.score }}</span>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { stanceClass } from '@/utils/analysisReviewPresentation'

defineProps({
  events: { type: Array, default: () => [] },
  selectedSessionId: { type: String, default: null }
})

const emit = defineEmits(['select-event'])

const STANCE_LABEL = { BULLISH: '看多', BEARISH: '看空', NEUTRAL: '中性' }
const VERIFY_LABEL = { PENDING: '待验证', VERIFIED: '已验证', SKIPPED: '数据不足', FAILED: '验证异常' }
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
</script>

<style scoped>
.timeline {
  display: flex;
  flex-direction: column;
  gap: 0;
}
.timeline-item {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 8px 12px;
  cursor: pointer;
  border-left: 2px solid var(--el-border-color-lighter);
  margin-left: 6px;
  transition: background 0.15s;
}
.timeline-item:hover { background: var(--el-fill-color-light); }
.timeline-item.active { background: var(--el-color-primary-light-9); border-left-color: var(--el-color-primary); }

.timeline-dot {
  width: 10px; height: 10px;
  border-radius: 50%;
  margin-top: 4px;
  flex-shrink: 0;
}
.dot-bullish { background: #f56c6c; }
.dot-bearish { background: #05b195; }
.dot-neutral { background: #909399; }

.timeline-content { flex: 1; min-width: 0; }
.timeline-header {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.timeline-time { font-size: 12px; color: var(--el-text-color-secondary); font-family: monospace; }
.timeline-stance { font-weight: 600; font-size: 13px; }
.timeline-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 4px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  flex-wrap: wrap;
}

.text-danger { color: #f56c6c; }
.text-success { color: #05b195; }
.text-muted { color: #909399; }
</style>
