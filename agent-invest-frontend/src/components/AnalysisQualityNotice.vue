<template>
  <section class="analysis-quality" aria-label="结论质量">
    <el-alert :title="presentation.title" :type="presentation.type" :closable="false" show-icon>
      <p>仅核对声明的现价、涨跌幅、PE 与参考价，不代表全文真实或预测有效。置信度是模型自评。</p>
      <p v-if="quality?.missingRoles?.length">缺失有效结论：{{ quality.missingRoles.map(qualityRoleLabel).join('、') }}</p>
      <p v-if="quality && !quality.structuredActionAccepted && (quality.modelAction || quality.modelConfidence != null || quality.status === 'CONFLICT' || quality.status === 'INCOMPLETE')">本次未采纳结构化操作动作及置信度；下方保留模型原文供复核。</p>
      <p v-if="!quality || quality.status === 'UNVERIFIED'">没有可确认的核验结果，不能按“已核验”解读。</p>
    </el-alert>
    <details v-if="quality?.checks?.length" :open="!compact"><summary>字段核对详情（{{ quality.checks.length }}）</summary><ul class="quality-checks">
      <li v-for="(check, index) in quality.checks" :key="index">
        <strong>{{ qualityFieldLabel(check.field) }} · {{ qualityCheckLabel(check.status) }}</strong>
        <span>模型 {{ check.claimedValue ?? '缺失' }} / 证据 {{ check.evidenceValue ?? '缺失' }}</span>
        <slot name="evidence" :check="check" :index="index">
          <small v-if="check.evidenceId">来源：{{ check.evidenceId }}</small>
        </slot>
      </li>
    </ul></details>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import { qualityPresentation, qualityRoleLabel, qualityFieldLabel, qualityCheckLabel } from '@/utils/analysisQuality'
const props = defineProps({ quality: { type: Object, default: null }, compact: { type: Boolean, default: false } })
const presentation = computed(() => qualityPresentation(props.quality))
</script>

<style scoped>
.analysis-quality { margin: 16px 0; min-width: 0; }
.analysis-quality p { margin: 4px 0; overflow-wrap: anywhere; }
.quality-checks { list-style: none; margin: 10px 0 0; padding: 0; display: grid; gap: 8px; }
.quality-checks li { padding: 8px 12px; border: 1px solid var(--el-border-color-lighter); border-radius: 6px; display: grid; gap: 4px; overflow-wrap: anywhere; }
.quality-checks small { color: var(--el-text-color-secondary); }
.analysis-quality summary { cursor:pointer; color:var(--text-secondary); padding:8px 0; font-size:12px; }
</style>
