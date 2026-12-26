<template>
  <el-select
    class="stock-search-select"
    :model-value="selectedCode"
    :placeholder="placeholder"
    :loading="loading"
    :no-match-text="error || '无匹配股票'"
    :no-data-text="error || '输入股票名称或代码搜索'"
    popper-class="stock-search-select-popper"
    filterable
    remote
    remote-show-suffix
    clearable
    default-first-option
    :teleported="true"
    :remote-method="handleRemoteSearch"
    @change="handleChange"
    @visible-change="handleVisibleChange"
  >
    <el-option
      v-for="stock in displayedOptions"
      :key="stock.stockCode"
      :label="optionLabel(stock)"
      :value="stock.stockCode"
    >
      <div class="stock-search-option">
        <div class="stock-search-option-main">
          <span class="stock-search-option-name">{{ stock.stockName }}</span>
          <span class="stock-search-option-code">{{ stock.stockCode }}</span>
        </div>
        <span v-if="priceText(stock.price)" class="stock-search-option-price">
          {{ priceText(stock.price) }}
        </span>
      </div>
    </el-option>
  </el-select>
</template>

<script setup>
import { computed, ref } from 'vue'
import { useStockSearch } from '@/composables/useStockSearch'

const props = defineProps({
  modelValue: { type: Object, default: null },
  placeholder: { type: String, default: '搜索股票名称或代码' },
  maxResults: { type: Number, default: 10 }
})

const emit = defineEmits(['update:modelValue'])
const searchKeyword = ref('')
const { results, loading, error } = useStockSearch({ keyword: searchKeyword })

const currentSelection = computed(() => {
  const stockCode = String(props.modelValue?.stockCode || props.modelValue?.code || '').trim()
  if (!stockCode) return null
  return {
    stockCode,
    stockName: String(props.modelValue?.stockName || props.modelValue?.name || stockCode).trim(),
    price: props.modelValue?.price,
    changePercent: props.modelValue?.changePercent,
    marketCap: props.modelValue?.marketCap,
    fromWatchlist: Boolean(props.modelValue?.fromWatchlist)
  }
})

const selectedCode = computed(() => currentSelection.value?.stockCode || undefined)
const displayedOptions = computed(() => {
  if (searchKeyword.value.trim()) return results.value.slice(0, props.maxResults)
  return currentSelection.value ? [currentSelection.value] : []
})

const optionLabel = stock => `${stock.stockName} (${stock.stockCode})`

const priceText = value => {
  const price = Number(value)
  return Number.isFinite(price) && price > 0 ? price.toFixed(2) : ''
}

const handleRemoteSearch = query => {
  searchKeyword.value = query || ''
}

const handleChange = stockCode => {
  if (!stockCode) {
    emit('update:modelValue', null)
    searchKeyword.value = ''
    return
  }

  const selected = displayedOptions.value.find(stock => stock.stockCode === stockCode)
    || (currentSelection.value?.stockCode === stockCode ? currentSelection.value : null)
  if (selected) emit('update:modelValue', { ...selected })
  searchKeyword.value = ''
}

const handleVisibleChange = visible => {
  if (!visible) searchKeyword.value = ''
}
</script>

<style scoped>
.stock-search-select {
  width: 100%;
}

:global(.stock-search-select-popper .el-select-dropdown__item) {
  height: auto;
  min-height: 42px;
  padding: 7px 12px;
  line-height: 1.3;
}

:global(.stock-search-option) {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
  min-width: 0;
}

:global(.stock-search-option-main) {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 2px;
}

:global(.stock-search-option-name) {
  overflow: hidden;
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

:global(.stock-search-option-code),
:global(.stock-search-option-price) {
  color: var(--text-tertiary);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}

:global(.stock-search-option-price) {
  flex-shrink: 0;
}
</style>
