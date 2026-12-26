<template>
  <ResearchSectionState :state="state" empty-text="暂无股东数据" @retry="$emit('refresh')">
    <div class="section-toolbar">
      <span class="section-title">股东户数与集中度</span>
      <el-button link size="small" @click="$emit('refresh')">刷新</el-button>
    </div>
    <el-table :data="rows" size="small" max-height="520" stripe>
      <el-table-column label="报告期" prop="endDate" min-width="105" />
      <el-table-column label="股东户数" min-width="100" align="right">
        <template #default="{ row }">{{ formatInteger(row.holderTotalNum) }}</template>
      </el-table-column>
      <el-table-column label="环比变化" min-width="90" align="right">
        <template #default="{ row }">{{ formatPercent(row.totalNumRatio) }}</template>
      </el-table-column>
      <el-table-column label="户均持股" min-width="100" align="right">
        <template #default="{ row }">{{ formatInteger(row.avgFreeShares) }}</template>
      </el-table-column>
      <el-table-column label="集中度" prop="holdFocus" min-width="90" />
    </el-table>
  </ResearchSectionState>
</template>

<script setup>
import { computed } from 'vue'
import ResearchSectionState from './ResearchSectionState.vue'

const props = defineProps({ state: { type: Object, required: true } })
defineEmits(['refresh'])

const rows = computed(() => Array.isArray(props.state?.data) ? props.state.data : [])
const formatInteger = value => Number.isFinite(Number(value)) ? Number(value).toLocaleString('zh-CN', { maximumFractionDigits: 0 }) : '--'
const formatPercent = value => Number.isFinite(Number(value)) ? `${Number(value).toFixed(2)}%` : '--'
</script>

<style scoped>
.section-toolbar { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; }
.section-title { font-size: 13px; font-weight: 600; }
</style>
