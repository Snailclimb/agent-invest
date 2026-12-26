import { reactive } from 'vue'
import { marketApi } from '@/api/market'
import { createLatestRequestGuard } from '@/utils/latestRequestGuard'
import { createResearchWorkbenchState } from './researchWorkbenchState'

export function useResearchWorkbench() {
  const entries = reactive({})
  return createResearchWorkbenchState({
    entries,
    getResearchSnapshot: (stockCode, section) =>
      marketApi.getResearchSnapshot(stockCode, section),
    createRequestGuard: createLatestRequestGuard
  })
}
