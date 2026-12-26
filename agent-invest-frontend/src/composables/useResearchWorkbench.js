import { onScopeDispose, reactive } from 'vue'
import { marketApi } from '@/api/market'
import { createResearchWorkbenchState } from './researchWorkbenchState'

export function useResearchWorkbench() {
  const entries = reactive({})
  const workbench = createResearchWorkbenchState({
    entries,
    getResearchSnapshot: marketApi.getResearchSnapshot
  })
  onScopeDispose(workbench.cancelAll)
  return workbench
}
