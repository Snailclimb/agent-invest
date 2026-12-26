// Real HTTP/SSE and production chat component. Only the page shell is a fixture.
import { createApp, h, ref, onMounted } from 'vue'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import 'element-plus/dist/index.css'
import '../../src/style.css'
import AgentChatPanel from '../../src/components/AgentChatPanel.vue'
window.ElMessage = ElMessage
window.ElMessageBox = ElMessageBox
const NativeEventSource = window.EventSource
let stream
window.EventSource = class extends NativeEventSource {
  constructor(url, options) { super(url, options); stream = this }
}
window.liveFixture = {
  disconnect() { stream.close(); stream.onerror?.(new Event('error')) }
}
createApp({setup() {
  const panel = ref()
  const busy = ref(false)
  onMounted(() => panel.value.restoreConversation('sh600000'))
  const start = async () => {
    busy.value = true
    await panel.value.startSSEAnalysis({cleanedQuery:'固定输出续看验收',targetRoles:[],analyzingRef:busy})
  }
  Object.assign(window.liveFixture, {busy: () => panel.value?.isSessionBusy})
  return () => h('main', {style:'height:100dvh;padding:12px;box-sizing:border-box;display:flex;flex-direction:column;gap:8px'}, [
    h('div', {style:'font-size:12px'}, '真实 HTTP / SSE 验收 · 固定分析输出 · 不调用外部模型'),
    h('div', {style:'flex:1;min-height:0'}, h(AgentChatPanel, {
      ref:panel, selectedStock:{stockCode:'sh600000',stockName:'固定样本'},strategies:[],analyzing:busy.value,
      onAnalysisStart:start,onAnalysisComplete:()=>busy.value=false
    }))
  ])
}}).use(ElementPlus).mount('#app')
