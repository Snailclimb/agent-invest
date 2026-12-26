<template>
  <el-dialog v-model="visible" title="封板明细" width="min(520px, 94vw)" append-to-body @closed="$emit('close')">
    <p class="pool-note">东方财富涨跌停池 · {{ limits.time }} 采样，按原名单统计，不额外过滤 ST。</p>
    <p v-if="loading" role="status">正在读取明细…</p>
    <p v-else-if="!pools" role="status">本次快照的明细暂不可用，请刷新市场情绪后重试。</p>
    <template v-else>
      <el-radio-group v-model="side" aria-label="封板方向" size="small">
        <el-radio-button value="up">涨停 {{ limits.up }}</el-radio-button>
        <el-radio-button value="down">跌停 {{ limits.down }}</el-radio-button>
      </el-radio-group>
      <div class="pool-scroll" :key="side">
        <table>
          <thead><tr><th>股票</th><th>封单金额（元）</th><th>连续天数</th></tr></thead>
          <tbody>
            <tr v-for="row in pools[side]" :key="row.code">
              <td>{{ row.name }}<small>{{ row.code }}</small></td>
              <td>{{ row.sealedAmount === 0 ? '0' : formatAmount(row.sealedAmount) }}</td>
              <td>{{ row.consecutiveDays }} 天</td>
            </tr>
            <tr v-if="!pools[side].length"><td colspan="3">本次采样暂无封板股票</td></tr>
          </tbody>
        </table>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { onMounted, ref, shallowRef } from 'vue'
import { marketApi } from '@/api/market'
import { formatAmount } from '@/utils/format'
import { matchesLimitPools } from '@/utils/marketSentiment'

const props = defineProps({ limits: { type: Object, required: true } })
defineEmits(['close'])
const visible = ref(true)
const loading = ref(true)
const pools = shallowRef(null)
const side = ref(props.limits.up ? 'up' : 'down')

onMounted(async () => {
  try {
    const { data } = await marketApi.getLimitPools()
    if (matchesLimitPools(props.limits, data)) pools.value = data
  } catch {
    pools.value = null
  } finally {
    loading.value = false
  }
})
</script>

<style scoped>
.pool-note { margin: 0 0 12px; color: var(--text-secondary); font-size: 12px; line-height: 1.6; }
.pool-scroll { margin-top: 10px; max-height: 46vh; overflow: auto; }
table { width: 100%; border-collapse: collapse; font-size: 13px; font-variant-numeric: tabular-nums; }
th, td { padding: 8px 4px; text-align: right; border-bottom: 1px solid var(--border-secondary); }
th { position: sticky; top: 0; background: var(--bg-tertiary); font-size: 12px; }
th:first-child, td:first-child { text-align: left; }
small { display: block; color: var(--text-secondary); }
</style>
