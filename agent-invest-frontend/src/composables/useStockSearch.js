import { computed, onBeforeUnmount, ref, toValue, watch } from 'vue'
import { marketApi } from '@/api/market'
import { mergeStockSearchResults } from '@/utils/stockSearch'
import { createLatestRequestGuard } from '@/utils/latestRequestGuard'

export function useStockSearch({ keyword, localStocks = null, debounceMs = 300 }) {
  const marketResults = ref([])
  const loading = ref(false)
  const error = ref('')
  let debounceTimer = null
  const requestGuard = createLatestRequestGuard()

  const matchingLocalStocks = computed(() => {
    const normalizedKeyword = String(keyword.value || '').trim().toLowerCase()
    if (!normalizedKeyword) return []
    const stocks = toValue(localStocks) || []
    return stocks.filter(stock => {
      const stockCode = String(stock?.stockCode || stock?.code || '').toLowerCase()
      const stockName = String(stock?.stockName || stock?.name || '').toLowerCase()
      return stockCode.includes(normalizedKeyword) || stockName.includes(normalizedKeyword)
    })
  })

  const results = computed(() => {
    if (!String(keyword.value || '').trim()) return []
    return mergeStockSearchResults(matchingLocalStocks.value, marketResults.value)
  })

  const clearTimer = () => {
    if (!debounceTimer) return
    clearTimeout(debounceTimer)
    debounceTimer = null
  }

  const reset = () => {
    const requestVersion = requestGuard.issue()
    clearTimer()
    marketResults.value = []
    loading.value = false
    error.value = ''
    return requestVersion
  }

  watch(keyword, value => {
    const searchKeyword = String(value || '').trim()
    const currentVersion = reset()
    if (!searchKeyword) return

    loading.value = true
    debounceTimer = setTimeout(async () => {
      try {
        const response = await marketApi.search(searchKeyword)
        if (!requestGuard.isCurrent(currentVersion)) return
        marketResults.value = response.data || []
      } catch {
        if (!requestGuard.isCurrent(currentVersion)) return
        error.value = '搜索失败，请重试'
        marketResults.value = []
      } finally {
        if (requestGuard.isCurrent(currentVersion)) loading.value = false
      }
    }, debounceMs)
  }, { immediate: true })

  onBeforeUnmount(reset)

  return {
    results,
    loading,
    error,
    reset
  }
}
