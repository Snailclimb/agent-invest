<template>
  <section class="execution-snapshot" aria-label="执行配置追溯">
    <div class="snapshot-heading">
      <strong>执行配置追溯</strong>
      <el-tag :type="summary.status === 'complete' ? 'success' : summary.status === 'missing' ? 'info' : 'warning'" size="small">{{ summary.label }}</el-tag>
    </div>
    <p v-if="summary.status === 'missing'">该记录没有执行快照，无法从此处核对当时的配置。旧记录不会被推定为完整。</p>
    <p v-else-if="summary.status === 'unsupported'">请使用支持此快照版本的客户端查看，当前无法判断证据完整性。</p>
    <template v-else>
      <ul v-if="summary.reasons.length" class="snapshot-reasons">
        <li v-for="reason in summary.reasons" :key="reason">{{ reason }}</li>
      </ul>
      <details>
        <summary>查看配置记录摘要</summary>
        <dl>
          <dt>代码版本</dt><dd>{{ summary.codeVersion }}</dd>
          <dt>记录时间</dt><dd>{{ summary.capturedAt }}</dd>
          <dt>证据条目</dt><dd>提示词 {{ summary.prompts }} · 技能 {{ summary.skills }} · 模型调用 {{ summary.modelCalls }}</dd>
          <dt>执行角色</dt><dd>{{ summary.roles.map(role => ROLE_NAME_MAP[role] || role).join('、') || '未记录' }}</dd>
        </dl>
      </details>
    </template>
    <p class="snapshot-boundary">记录用于配置和证据追溯，不提供自动重放，也不保证再次生成相同答案。</p>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import { executionSnapshotSummary } from '@/utils/executionSnapshot'
import { ROLE_NAME_MAP } from '@/constants/skill'
const props = defineProps({ snapshot: { type: Object, default: null } })
const summary = computed(() => executionSnapshotSummary(props.snapshot))
</script>

<style scoped>
.execution-snapshot { margin: 14px 0; padding: 12px; border: 1px solid var(--border-primary); border-radius: 8px; background: var(--bg-tertiary); font-size: 13px; color: var(--text-primary); overflow-wrap: anywhere; }
.snapshot-heading { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.execution-snapshot p { margin: 8px 0 0; line-height: 1.6; }
.snapshot-reasons { padding-left: 20px; margin: 8px 0; line-height: 1.7; }
.execution-snapshot summary { cursor: pointer; padding: 8px 0; color: var(--primary-text); }
.execution-snapshot summary:focus-visible { outline: 2px solid var(--primary-text); outline-offset: 3px; }
.execution-snapshot dl { display: grid; grid-template-columns: 70px minmax(0, 1fr); gap: 6px 10px; margin: 4px 0; line-height: 1.6; }
.execution-snapshot dt, .snapshot-boundary { color: var(--text-secondary); }
.execution-snapshot dd { margin: 0; min-width: 0; }
</style>
