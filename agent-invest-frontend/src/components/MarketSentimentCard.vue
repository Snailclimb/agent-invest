<template>
  <section class="sentiment-card" :class="{ unavailable: view.unavailable }" data-testid="market-sentiment-card" v-loading="loading">
    <div class="sentiment-header">
      <div>
        <div class="sentiment-title-row">
          <el-icon><Odometer /></el-icon>
          <h3>市场情绪</h3>
          <el-popover placement="bottom-start" :width="280" trigger="click" popper-class="market-sentiment-help">
            <template #reference>
              <el-button
                link
                class="sentiment-help"
                aria-label="查看市场情绪计算说明"
                title="查看综合温度计算说明"
              >
                <el-icon><QuestionFilled /></el-icon>
              </el-button>
            </template>
            <div class="calculation-hint">
              <strong>{{ MARKET_SENTIMENT_CALCULATION_HINT.title }}</strong>
              <p>{{ MARKET_SENTIMENT_CALCULATION_HINT.summary }}</p>
              <ul>
                <li v-for="factor in MARKET_SENTIMENT_CALCULATION_HINT.factors" :key="factor">{{ factor }}</li>
              </ul>
              <p>{{ MARKET_SENTIMENT_CALCULATION_HINT.note }}</p>
            </div>
          </el-popover>
          <el-tag size="small" effect="plain" :type="view.statusType">{{ view.statusLabel }}</el-tag>
        </div>
        <p>{{ view.message }}</p>
      </div>
      <el-button link type="primary" size="small" @click="$emit('refresh')">刷新</el-button>
    </div>

    <div v-if="!view.unavailable" class="sentiment-body">
      <div class="score-block" :class="view.scoreTone">
        <span class="score-label">综合温度</span>
        <strong class="score-value num">{{ view.scoreText }}</strong>
        <span class="score-suffix">/ 100</span>
      </div>

      <div class="summary-block">
        <strong>{{ view.labelText }}</strong>
        <div class="summary-meta">
          <span>置信度 {{ view.confidenceText }}</span>
          <span>更新 {{ view.asOfText }}</span>
        </div>
        <span class="source-text" :title="view.sourceRaw">{{ view.sourceText }}</span>
      </div>

      <div v-if="view.components.length" class="component-grid">
        <div v-for="component in view.components" :key="component.key" class="component-item">
          <span>{{ component.label }}</span>
          <strong :class="component.value > 0 ? 'positive' : component.value < 0 ? 'negative' : ''">
            {{ component.value > 0 ? '+' : '' }}{{ component.value }}
          </strong>
        </div>
      </div>
      <div v-else class="component-empty">市场快照生成后将展示结构化分量</div>
    </div>

    <div v-else class="sentiment-empty">
      <span class="sentiment-empty-title">情绪快照暂未生成</span>
      <span class="sentiment-empty-desc">交易日开盘后采集市场广度并生成首个快照</span>
    </div>
    <div v-if="!view.unavailable && view.limits" class="limit-summary">
      <strong class="up">涨停 {{ view.limits.up }}</strong>
      <strong class="down">跌停 {{ view.limits.down }}</strong>
      <span>{{ view.limits.label }} · {{ view.limits.time }}</span>
      <el-button v-if="!view.limits.estimated" link type="primary" size="small" @click="showDetails = true">
        封板明细
      </el-button>
      <MarketLimitDetails v-if="showDetails" :key="view.limits.sampledAt" :limits="view.limits"
                          @close="showDetails = false" />
    </div>
  </section>
</template>

<script setup>
import { computed, defineAsyncComponent, ref, watch } from 'vue'
import { Odometer, QuestionFilled } from '@element-plus/icons-vue'
import {
  MARKET_SENTIMENT_CALCULATION_HINT,
  formatMarketSentiment
} from '@/utils/marketSentiment'

const props = defineProps({
  snapshot: { type: Object, default: null },
  loading: { type: Boolean, default: false }
})

defineEmits(['refresh'])

const view = computed(() => formatMarketSentiment(props.snapshot))
const MarketLimitDetails = defineAsyncComponent(() => import('./MarketLimitDetails.vue'))
const showDetails = ref(false)
watch(() => view.value.limits?.sampledAt, () => { showDetails.value = false })
</script>

<style scoped>
.sentiment-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px 16px;
  background: var(--bg-secondary);
  border: 1px solid var(--border-primary);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-xs);
}

.sentiment-header,
.sentiment-title-row,
.sentiment-body,
.summary-meta,
.component-item {
  display: flex;
  align-items: center;
}

.sentiment-header {
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
}

.sentiment-title-row {
  gap: 7px;
  color: var(--primary);
}

.sentiment-title-row h3 {
  margin: 0;
  color: var(--text-primary);
  font-size: 15px;
}

.sentiment-header p {
  margin: 3px 0 0;
  color: var(--text-tertiary);
  font-size: 12px;
  line-height: 1.35;
}

.limit-summary {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 12px;
  padding-top: 7px;
  border-top: 1px solid var(--border-secondary);
  font-size: 12px;
  color: var(--text-secondary);
}
.limit-summary .up { color: var(--stock-up); }
.limit-summary .down { color: var(--stock-down); }
.limit-summary button { margin-left: auto; }

.sentiment-body {
  gap: 16px;
  min-width: 0;
}

.score-block {
  display: grid;
  grid-template-columns: auto auto;
  align-items: end;
  column-gap: 4px;
  min-width: 94px;
  padding-right: 16px;
  border-right: 1px solid var(--border-secondary);
}

.score-label,
.score-suffix,
.summary-meta,
.source-text,
.component-item span {
  color: var(--text-secondary);
  font-size: var(--fs-aux);
}

.score-label {
  grid-column: 1 / -1;
  margin-bottom: 1px;
}

.sentiment-help {
  width: 16px;
  min-height: 16px;
  padding: 0;
  font-size: 13px;
}

.score-value {
  color: var(--text-primary);
  font-size: 28px;
  line-height: 1;
}

.score-suffix { padding-bottom: 3px; }
.score-block.hot .score-value { color: var(--stock-up); }
.score-block.warm .score-value { color: var(--warning); }
.score-block.cool .score-value,
.score-block.cold .score-value { color: var(--stock-down); }
.score-block.muted .score-value { color: var(--text-tertiary); }

.summary-block {
  display: flex;
  flex: 1 1 190px;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.summary-block > strong { color: var(--text-primary); font-size: 15px; }
.summary-meta { gap: 10px; flex-wrap: wrap; }
.source-text { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.component-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(100px, 1fr));
  flex: 1 1 260px;
  gap: 4px;
}

.component-item {
  justify-content: space-between;
  gap: 10px;
  min-width: 0;
  padding: 4px 8px;
  background: var(--bg-tertiary);
  border-radius: 6px;
}

.component-item strong { color: var(--text-primary); font-size: 13px; }
.component-item strong.positive { color: var(--stock-up); }
.component-item strong.negative { color: var(--stock-down); }
.component-empty { color: var(--text-tertiary); font-size: 12px; }

:global(.market-sentiment-help) .calculation-hint {
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.55;
}
:global(.market-sentiment-help) .calculation-hint strong { color: var(--text-primary); }
:global(.market-sentiment-help) .calculation-hint p { margin: 5px 0; }
:global(.market-sentiment-help) .calculation-hint ul { margin: 5px 0; padding-left: 18px; }

.sentiment-empty {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  padding: 8px 0 0;
  border-top: 1px solid var(--border-secondary);
}
.sentiment-empty-title { color: var(--text-secondary); font-size: 13px; font-weight: 500; }
.sentiment-empty-desc { color: var(--text-secondary); font-size: var(--fs-aux); }

@media (min-width: 861px) {
  .sentiment-card.unavailable { flex-direction: row; align-items: center; gap: 24px; }
  .sentiment-card.unavailable .sentiment-header { flex: 1; }
  .sentiment-card.unavailable .sentiment-empty { flex: 1; border-top: 0; border-left: 1px solid var(--border-primary); padding: 0 0 0 24px; }
}

@media (max-width: 860px) {
  .sentiment-body { align-items: stretch; flex-wrap: wrap; gap: 12px; }
  .score-block { border-right: 0; padding-right: 0; }
  .component-grid { flex-basis: 100%; }
}

@media (max-width: 480px) {
  .sentiment-card { gap: 6px; padding: 10px 12px; }
  .sentiment-body { align-items: flex-start; flex-direction: column; gap: 8px; }
  .summary-block,
  .component-grid { flex: none; width: 100%; }
  .component-grid { grid-template-columns: 1fr 1fr; }
  .component-item { padding: 4px 6px; }
}
</style>
