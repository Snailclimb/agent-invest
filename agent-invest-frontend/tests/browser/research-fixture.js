// Isolated visual fixture. API methods and EventSource never contact the backend.
import { createApp, h, ref } from 'vue'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import 'element-plus/dist/index.css'
import '../../src/style.css'
import AgentChatPanel from '../../src/components/AgentChatPanel.vue'
import { useTheme } from '../../src/composables/useTheme'
import { analysisApi } from '../../src/api/analysis'
window.ElMessage = ElMessage
window.ElMessageBox = ElMessageBox
let stream
let sequence = 0
let eventSequence = 0
let events = []
let resumes = 0
let connections = 0
let closed = 0
let rejectNext = false
let deletes = 0
let historyResolver
let historyMode = 'empty'
const deliver = (target, entry) => {
  if (!target || target.closed) return
  target.handlers[entry.name]?.({ data: JSON.stringify(entry.data), lastEventId: String(entry.sequence) })
}
window.researchFixture = {
  event: (name, data = {}) => {
    const entry = { name, data, sequence: ++eventSequence }
    events.push(entry)
    deliver(stream, entry)
  },
  duplicateLatest: () => deliver(stream, events.at(-1)),
  disconnect: () => stream?.onerror?.(),
  stats: () => ({ initiates: sequence, deletes, resumes, connections, closed }),
  history: mode => { historyMode = mode },
  resolveHistory: data => historyResolver?.({ data }),
}
class FixtureEventSource {
  constructor(url = '') {
    this.handlers = {}
    this.closed = false
    connections++
    stream = this
    const after = Number(new URL(url, 'http://fixture.local').searchParams.get('after') || 0)
    if (url.includes('/resume')) {
      resumes++
      queueMicrotask(() => events.filter(entry => entry.sequence > after).forEach(entry => deliver(this, entry)))
    }
  }
  addEventListener(name,fn){this.handlers[name]=fn}
  close(){if(!this.closed){this.closed=true;closed++}}
}
window.EventSource = FixtureEventSource
analysisApi.prepareResume = async () => ({ data: { ticket: 'resume-mock', status: 'RUNNING' } })
analysisApi.initiate = async () => {if(rejectNext){rejectNext=false;throw Error('模拟额度不足')}events=[];eventSequence=0;return {data:{meetingId:`fixture-${++sequence}`,ticket:'mock'}}}
analysisApi.listHistory = async () => { if (historyMode === 'slow') return new Promise(resolve => { historyResolver = resolve }); if (historyMode === 'failed') throw Error('模拟历史失败'); return {data:{list:[]}} }
analysisApi.deleteHistoryByStockCode = async () => { deletes++; throw Error('隔离验收不执行删除') }
const report = '# 研究结论\n\n这是用于排版验收的模拟报告，不是投资建议。\n\n## 数据与风险\n\n- 第一项：说明信息来源。\n- 第二项：保留缺失数据提醒。\n- 第三项：不把模型观点当作已核验事实。\n\n### 对照表\n\n| 项目 | 数值 | 说明 |\n| --- | --- | --- |\n| 价格 | 12.34 | 模拟 |\n| 风险 | 中 | 模拟 |\n| 日期 | 2026-10-02 | 模拟 |\n\n'
createApp({setup(){const {toggleTheme}=useTheme();const panel=ref();const busy=ref(false);const target=ref(false);const focus=ref(false);const statsTick=ref(0);setInterval(()=>statsTick.value++,200)
 const start=async ({userQuery='' }={})=>{const parsed=panel.value.parseMentionRoles(userQuery);busy.value=true;await panel.value.startSSEAnalysis({cleanedQuery:parsed.cleanedQuery||'分析模拟数据',targetRoles:target.value?['TECHNICAL_ANALYST']:parsed.targetRoles,analyzingRef:busy})}
 const event=window.researchFixture.event
 Object.assign(window.researchFixture,{start,restore:()=>panel.value.restoreConversation('E2E-FIXTURE'),busy:()=>busy.value})
 const btn=(label,fn)=>h('button',{onClick:fn,style:'padding:6px;margin:3px'},label)
 return()=>{statsTick.value;return h('div',{style:'height:100dvh;display:flex;flex-direction:column;padding:12px;box-sizing:border-box;gap:8px'},[
 h('div',{style:'font-size:12px'},['隔离 SSE 验收 · 不访问真实模型 ',btn('模拟角色输出',()=>{const role=target.value?'TECHNICAL_ANALYST':'RESEARCHER';event('agent-status',{role,status:'RUNNING'});event('agent-message',{role,content:report.repeat(20),contentOverride:true});}),btn('追加流片段',()=>event('agent-message',{role:'RESEARCHER',content:'\n追加内容。'})),btn('固定A',()=>event('agent-message',{role:'RESEARCHER',content:'固定A'})),btn('重复最近事件',()=>window.researchFixture.duplicateLatest()),btn('模拟工具',()=>event('agent-message',{role:'RESEARCHER',toolCalls:{id:'t1',name:'get_stock_quote',status:'done',brief:'行情数据准备完成'}})),btn('主结论已生成',()=>{const role=target.value?'TECHNICAL_ANALYST':'PORTFOLIO_MANAGER';event('agent-message',{role,content:report.repeat(20),contentOverride:true});event('agent-status',{role,status:'COMPLETED'});}),btn('会话完成',()=>event('session-complete')),btn('角色失败',()=>event('agent-role-error',{role:'SENTIMENT_ANALYST',partialOutput:'部分舆情内容',error:'模拟失败'})),btn('会话失败',()=>event('session-error',{content:'模拟会话失败'})),btn('模拟断连',()=>stream?.onerror?.()),btn('固定断线补齐',()=>{stream?.onerror?.();event('agent-message',{role:'RESEARCHER',content:'固定B'});event('agent-message',{role:'RESEARCHER',content:'固定C'})}),btn('固定断线完成',()=>{stream?.onerror?.();event('agent-message',{role:'PORTFOLIO_MANAGER',content:'固定最终结论',contentOverride:true});event('session-complete')}),btn('切换定向',()=>{target.value=!target.value}),btn('下次拒绝',()=>{rejectNext=true}),btn('明暗切换',toggleTheme),h('span',`模式：${target.value?'定向':'完整'}；状态：${busy.value?'锁定':'空闲'}；发起：${sequence}；恢复：${resumes}`)]),
 h('div',{style:'flex:1;min-height:0;max-width:100%;width:100%;margin:auto'},[h(AgentChatPanel,{ref:panel,selectedStock:{stockCode:'E2E-FIXTURE',stockName:'测试样本'},strategies:[{id:1,name:'模拟流水线'}],selectedStrategyId:1,analyzing:busy.value,focusMode:focus.value,onToggleFocus:()=>focus.value=!focus.value,onAnalysisStart:start,onAnalysisComplete:()=>busy.value=false})])])
}}}).use(ElementPlus).mount('#app')
