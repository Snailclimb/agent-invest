import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { parse, compileScript } from '@vue/compiler-sfc'
import * as Vue from 'vue'
import * as conversation from '../src/utils/conversationState.js'
import * as chatUtils from '../src/components/research/chat/researchChatUtils.js'
import * as toolCalls from '../src/utils/toolCalls.js'
import { createStreamChunkBatcher } from '../src/utils/streamChunkBatcher.js'
import { normalizeMarkdownForRender } from '../src/utils/markdownNormalize.js'
import { formatDebaterOutputForDisplay } from '../src/utils/debaterOutputPresentation.js'
import { mergeStreamingChunk } from '../src/utils/mergeStreamingChunk.js'

function mountChat(api = {}) {
  const storage = new Map([['userId', 'test-user']])
  globalThis.localStorage = {getItem:k=>storage.get(k)??null,setItem:(k,v)=>storage.set(k,v),removeItem:k=>storage.delete(k)}
  globalThis.ResizeObserver = class { observe(){} disconnect(){} }
  globalThis.requestAnimationFrame = fn => setTimeout(fn, 0)
  globalThis.cancelAnimationFrame = clearTimeout
  const streams = []
  let initiates = 0
  globalThis.EventSource = class {
    constructor(url){ this.url = url; this.events = {}; this.closed = false; streams.push(this) }
    addEventListener(name, fn){ this.events[name] = fn }
    send(name, data={}, sequence){ this.events[name]?.({data:JSON.stringify(data),lastEventId:sequence === undefined ? '' : String(sequence)}) }
    close(){ this.closed = true }
  }
  const source = readFileSync(new URL('../src/components/AgentChatPanel.vue', import.meta.url),'utf8')
  const script = compileScript(parse(source).descriptor,{id:'chat-test'}).content.replace(/^import[\s\S]*?from ['"][^'"\n]+['"];?\s*$/gm,'').replace('export default', 'return')
  const bindings = {...Vue, ...conversation, ...chatUtils, ...toolCalls, createStreamChunkBatcher, mergeStreamingChunk, normalizeMarkdownForRender, formatDebaterOutputForDisplay,
    useTheme:()=>({isDark:Vue.ref(false)}),
    analysisApi:{prepareResume:async()=>({data:{ticket:'resume-mock',status:'RUNNING'}}),initiate:async()=>{initiates++;return {data:{meetingId:'meeting-test',ticket:'fixture'}}},listHistory:async()=>({data:{list:[]}}),...api},
    ElMessage:{warning(){},info(){},error(){},success(){}},ElMessageBox:{confirm:async()=>{}}, ArrowDown:{},Loading:{},Icon:{},ResearchComposer:{},ResearchRoleOutput:{}}
  const names = Object.keys(bindings).filter(key => /^[a-zA-Z_$][\w$]*$/.test(key) && key !== 'default' && key !== 'READING_DENSITY_KEY')
  const component = new Function(...names,script)(...names.map(key => bindings[key]))
  const emitted=[]; let state; let exposed
  const renderer=Vue.createRenderer({ createElement:()=>({}),insert(){},remove(){},setElementText(){},patchProp(){},createText:()=>({}),createComment:()=>({}),setText(){},setComment(){},parentNode(){},nextSibling(){} })
  const app=renderer.createApp({setup(){state=component.setup({selectedStock:{stockCode:'E2E-A'},strategies:[],selectedStrategyId:null,analyzing:false},{expose:v=>{exposed=v},emit:(...v)=>emitted.push(v)});return ()=>null}})
  app.mount({})
  return {state, exposed, streams, storage, emitted, initiates:()=>initiates, start:roles=>exposed.startSSEAnalysis({cleanedQuery:'分析',targetRoles:roles||[],analyzingRef:Vue.ref(true)}),stop:()=>app.unmount()}
}

test('角色完成不解锁会话，保存成功后才完成；主结论不重排中间角色', async()=>{
 const h=mountChat();try{await h.start();const es=h.streams[0];es.send('agent-message',{role:'TECHNICAL_ANALYST',content:'技术内容',contentOverride:true});assert.equal(h.state.mainOutputs.value.length,0);es.send('agent-message',{role:'PORTFOLIO_MANAGER',content:'结论',contentOverride:true});es.send('agent-status',{role:'PORTFOLIO_MANAGER',status:'COMPLETED'});assert.equal(h.state.sessionPhase.value,'saving');assert.equal(h.exposed.isSessionBusy.value,true);assert.equal(h.emitted.length,0);es.send('session-complete');assert.equal(h.exposed.isSessionBusy.value,false);assert.equal(h.emitted.length,1)}finally{h.stop()}
})
test('定向任务清除旧投资经理；旧 EventSource 回调不能污染新任务',async()=>{
 const h=mountChat();try{await h.start();const old=h.streams[0];old.send('agent-message',{role:'PORTFOLIO_MANAGER',content:'旧结论',contentOverride:true});old.send('session-complete');await h.start(['TECHNICAL_ANALYST']);old.send('agent-message',{role:'PORTFOLIO_MANAGER',content:'延迟污染',contentOverride:true});h.streams[1].send('agent-message',{role:'TECHNICAL_ANALYST',content:'新结论',contentOverride:true});assert.deepEqual(h.state.mainOutputs.value.map(x=>x.msg.content),['新结论'])}finally{h.stop()}
})
const waitForResume = async h => {
 await new Promise(resolve=>setTimeout(resolve,1100))
 return h.streams.at(-1)
}
test('单角色失败不结束会话；断连保留部分结果并自动恢复',async()=>{
 const h=mountChat();try{await h.start();const es=h.streams[0];es.send('agent-role-error',{role:'SENTIMENT_ANALYST',partialOutput:'部分内容',error:'数据失败'},1);assert.equal(h.exposed.isSessionBusy.value,true);es.onerror();assert.equal(h.state.sessionPhase.value,'reconnecting');assert.equal(h.exposed.isSessionBusy.value,true);assert.equal(h.state.agentOutputs.value[0].content,'部分内容');assert.equal(es.closed,true)}finally{h.stop()}
})
test('固定输出断线后按序号补齐且文字不重不漏',async()=>{
 const h=mountChat();try{await h.start();const initial=h.streams[0];initial.send('agent-message',{role:'RESEARCHER',content:'固定A'},1);initial.onerror();const resumed=await waitForResume(h);assert.match(resumed.url,/\/resume\?after=1&ticket=resume-mock$/);resumed.send('agent-message',{role:'RESEARCHER',content:'固定B'},2);resumed.send('agent-message',{role:'RESEARCHER',content:'固定C'},3);resumed.send('agent-message',{role:'RESEARCHER',content:'固定C'},3);await new Promise(resolve=>setTimeout(resolve,80));assert.equal(h.state.agentOutputs.value[0].content,'固定A固定B固定C');assert.equal(h.initiates(),1)}finally{h.stop()}
})
test('重复重连只消费新序号且旧连接不能污染输出',async()=>{
 const h=mountChat();try{await h.start();const initial=h.streams[0];initial.send('agent-message',{role:'RESEARCHER',content:'固定A'},1);initial.onerror();const first=await waitForResume(h);first.send('agent-message',{role:'RESEARCHER',content:'固定B'},2);first.onerror();const second=await waitForResume(h);assert.match(second.url,/\/resume\?after=2&ticket=resume-mock$/);second.send('agent-message',{role:'RESEARCHER',content:'固定B'},2);second.send('agent-message',{role:'RESEARCHER',content:'固定C'},3);first.send('agent-message',{role:'RESEARCHER',content:'旧连接污染'},4);await new Promise(resolve=>setTimeout(resolve,80));assert.equal(h.state.agentOutputs.value[0].content,'固定A固定B固定C');assert.equal(h.initiates(),1)}finally{h.stop()}
})
test('断线期间完成的任务恢复后展示最终结果并解锁',async()=>{
 const h=mountChat();try{await h.start();const initial=h.streams[0];initial.send('agent-message',{role:'RESEARCHER',content:'断线前内容'},1);initial.onerror();const resumed=await waitForResume(h);resumed.send('agent-message',{role:'PORTFOLIO_MANAGER',content:'固定最终结论',contentOverride:true},2);resumed.send('session-complete',{},3);assert.equal(h.state.sessionPhase.value,'completed');assert.equal(h.exposed.isSessionBusy.value,false);assert.equal(h.state.mainOutputs.value[0].msg.content,'固定最终结论');assert.equal(h.initiates(),1)}finally{h.stop()}
})
test('迟到的历史恢复不覆盖新任务；initiate 拒绝保留旧视图和输入',async()=>{
 let resolveHistory;let reject=false;const h=mountChat({listHistory:()=>new Promise(r=>resolveHistory=r),initiate:async()=>{if(reject)throw Error('额度不足');return {data:{meetingId:'new',ticket:'ok'}}}});try{const restore=h.exposed.restoreConversation('E2E-A');await h.start();resolveHistory({data:{list:[{id:'old',sessionStatus:'COMPLETED',outputs:{agentOutputs:{PORTFOLIO_MANAGER:{content:'旧历史'}}}}]}});await restore;assert.equal(h.state.agentOutputs.value.length,0);h.streams[0].send('agent-message',{role:'PORTFOLIO_MANAGER',content:'当前结果',contentOverride:true});h.streams[0].send('session-complete');reject=true;h.state.userQuery.value='保留输入';await h.start();assert.equal(h.state.agentOutputs.value[0].content,'当前结果');assert.equal(h.state.userQuery.value,'保留输入');assert.equal(h.state.activeSessionId.value,'new')}finally{h.stop()}
})
test('重复发起被锁住；用户切换后旧流不再消费；最长 @别名完整清理',async()=>{
 const h=mountChat();try{await h.start();await h.start();assert.equal(h.streams.length,1);assert.equal(h.exposed.parseMentionRoles('@技术分析师 分析').cleanedQuery,'分析');h.storage.set('userId','other');h.streams[0].send('agent-message',{role:'PORTFOLIO_MANAGER',content:'禁止',contentOverride:true});assert.equal(h.state.agentOutputs.value.length,0)}finally{h.stop()}
})
test('定向输出保持指定顺序；完整运行未出最终结果时仅在过程展示',()=>{
 const messages=[{id:1,role:'RESEARCHER',content:'a'},{id:2,role:'TECHNICAL_ANALYST',content:'b'}];assert.equal(chatUtils.selectMainOutputs(messages,{active:true}).length,0);assert.deepEqual(chatUtils.selectMainOutputs(messages,{targetRoles:['TECHNICAL_ANALYST','RESEARCHER']}).map(e=>e.role),['TECHNICAL_ANALYST','RESEARCHER'])
})

test('历史恢复尊重最新服务端状态，并区分无历史与接口失败',async()=>{
 for(const status of ['COMPLETED','FAILED','RUNNING']){
 const h=mountChat({listHistory:async()=>({data:{list:[{id:'history-new',sessionStatus:status,outputs:{agentOutputs:{TECHNICAL_ANALYST:{status,content:'定向历史'}}}}]}})});try{await h.exposed.restoreConversation('E2E-A');if(status!=='RUNNING')assert.equal(h.state.mainOutputs.value[0].role,'TECHNICAL_ANALYST');assert.equal(h.state.sessionPhase.value,status==='RUNNING'?'reconnecting':status.toLowerCase());assert.equal(h.state.restoredNote.value,status==='RUNNING'?'':'history')}finally{h.stop()}}
 const h=mountChat({listHistory:async()=>{throw Error('offline')}});try{await h.exposed.restoreConversation('E2E-A');assert.equal(h.state.restoredNote.value,'error')}finally{h.stop()}
})
test('角色和工具展开在增量和完成后保持；终态失败保留输出',async()=>{
 const h=mountChat();try{await h.start();const es=h.streams[0];es.send('agent-message',{role:'RESEARCHER',content:'正文',contentOverride:true});const entry=h.state.processOutputs.value[0];h.state.toggleRoleExpand(entry);h.state.toggleToolsExpand(entry);es.send('agent-status',{role:'RESEARCHER',status:'COMPLETED'});assert.equal(h.state.isRoleExpanded(entry),true);assert.equal(h.state.isToolsExpanded(entry),true);es.send('session-error',{content:'保存失败'});assert.equal(h.state.sessionPhase.value,'failed');assert.equal(h.state.agentOutputs.value[0].content,'正文');assert.equal(h.exposed.isSessionBusy.value,false)}finally{h.stop()}
})
test('主结论只展示一次，但其工具证据仍可从过程访问',()=>{
 const msg={id:'main',role:'PORTFOLIO_MANAGER',content:'结论',toolCalls:[{id:'tool',name:'quote'}]};const process=chatUtils.selectProcessOutputs([msg],chatUtils.selectMainOutputs([msg]));assert.equal(process[0].msg.content,'');assert.equal(process[0].msg.toolCalls.length,1);assert.equal(msg.content,'结论')
})

test('不同序号的重复句子原样保留，缓存游标与已刷新的正文一致', async()=>{
 const h=mountChat();try{
  await h.start();const es=h.streams[0];const text='这是一段允许重复的合法模型输出。';
  es.send('agent-message',{role:'RESEARCHER',content:text},1);
  es.send('agent-message',{role:'RESEARCHER',content:text},2);
  h.state.persistConversationCache();
  const cached=JSON.parse(h.storage.get(conversation.conversationCacheKey('test-user','E2E-A')));
  assert.equal(cached.lastReceivedSequence,2);assert.equal(cached.agentOutputs[0].content,text+text);
 }finally{h.stop()}
})

test('发现事件缺口时从最后连续游标重连，不确认尚未补齐的片段', async()=>{
 const h=mountChat();try{
  await h.start();const es=h.streams[0];es.send('agent-message',{role:'RESEARCHER',content:'A'},1);
  es.send('agent-message',{role:'RESEARCHER',content:'C'},3);
  assert.equal(h.state.sessionPhase.value,'reconnecting');
  const resumed=await waitForResume(h);assert.match(resumed.url,/after=1&ticket=/);
  resumed.send('agent-message',{role:'RESEARCHER',content:'B'},2);resumed.send('agent-message',{role:'RESEARCHER',content:'C'},3);
  h.state.persistConversationCache();assert.equal(h.state.agentOutputs.value[0].content,'ABC');
 }finally{h.stop()}
})

test('刷新运行中会话使用缓存游标恢复；旧缓存没有游标则清空后从头补发', async()=>{
 for(const cursor of [1,undefined]){
  const requests=[];const h=mountChat({listHistory:async()=>({data:{list:[{id:'running',sessionStatus:'RUNNING',analysisMode:'PIPELINE'}]}}),prepareResume:async(id,after)=>{requests.push({id,after});return {data:{status:'RUNNING',ticket:'refresh'}}}});
  try{
   h.storage.set(conversation.conversationCacheKey('test-user','E2E-A'),JSON.stringify({sessionId:'running',phase:'running',lastReceivedSequence:cursor,agentOutputs:[{role:'RESEARCHER',content:'A'}]}));
   await h.exposed.restoreConversation('E2E-A');assert.deepEqual(requests,[{id:'running',after:cursor||0}]);
   assert.equal(h.initiates(),0);assert.equal(h.exposed.isSessionBusy.value,true);
   if(!cursor)h.streams[0].send('agent-message',{role:'RESEARCHER',content:'A'},1);
   h.streams[0].send('agent-message',{role:'RESEARCHER',content:'B'},2);h.state.persistConversationCache();
   assert.equal(h.state.agentOutputs.value[0].content,'AB');
  }finally{h.stop()}
 }
})

test('断线期间完成时直接采用同会话落库结果，无需再次连接事件流',async()=>{
 const h=mountChat({prepareResume:async()=>({data:{status:'COMPLETED',outputs:{agentOutputs:{PORTFOLIO_MANAGER:{fullOutput:'落库最终结果',status:'COMPLETED'}}}}})});try{
  await h.start();h.streams[0].onerror();await waitForResume(h);
  assert.equal(h.streams.length,1);assert.equal(h.state.sessionPhase.value,'completed');assert.equal(h.state.mainOutputs.value[0].msg.content,'落库最终结果');assert.equal(h.initiates(),1);
 }finally{h.stop()}
})

test('历史加载失败后切股保留同会话游标，切回时续接缓存正文', async () => {
  let historyOffline = true
  const requests = []
  const h = mountChat({
    listHistory: async ({ stockCode }) => {
      if (historyOffline) throw Error('历史接口暂不可用')
      const list = stockCode === 'E2E-A' ? [{ id: 'running', sessionStatus: 'RUNNING' }] : []
      return { data: { list } }
    },
    prepareResume: async (id, after) => {
      requests.push({ id, after })
      if (after < 2048) throw Object.assign(Error('已超出回放窗口'), { code: 3006 })
      return { data: { status: 'RUNNING', ticket: 'refresh' } }
    }
  })
  const key = conversation.conversationCacheKey('test-user', 'E2E-A')
  h.storage.set(key, JSON.stringify({
    sessionId: 'running', phase: 'running', lastReceivedSequence: 2048,
    agentOutputs: [{ role: 'RESEARCHER', content: '已缓存正文' }]
  }))
  try {
    await h.exposed.restoreConversation('E2E-A')
    assert.equal(h.state.restoredNote.value, 'error')
    await h.exposed.restoreConversation('E2E-B')
    assert.equal(JSON.parse(h.storage.get(key)).lastReceivedSequence, 2048)

    historyOffline = false
    await h.exposed.restoreConversation('E2E-A')
    assert.deepEqual(requests, [{ id: 'running', after: 2048 }])
    h.streams[0].send('agent-message', { role: 'RESEARCHER', content: '补发正文' }, 2049)
    h.state.persistConversationCache()
    const saved = JSON.parse(h.storage.get(key))
    assert.equal(saved.lastReceivedSequence, 2049)
    assert.equal(saved.agentOutputs[0].content, '已缓存正文补发正文')
  } finally {
    h.stop()
  }
})

test('旧缓存从头重放被拒绝时保留同会话的部分报告', async () => {
  const h = mountChat({
    listHistory: async () => ({ data: { list: [{ id: 'running', sessionStatus: 'RUNNING' }] } }),
    prepareResume: async () => { throw Object.assign(Error('已超出回放窗口'), { code: 3006 }) }
  })
  const key = conversation.conversationCacheKey('test-user', 'E2E-A')
  h.storage.set(key, JSON.stringify({
    sessionId: 'running', phase: 'running',
    agentOutputs: [{ role: 'RESEARCHER', content: '旧缓存部分报告' }]
  }))
  try {
    await h.exposed.restoreConversation('E2E-A')
    assert.equal(h.state.sessionPhase.value, 'disconnected')
    assert.equal(h.state.agentOutputs.value[0]?.content, '旧缓存部分报告')
    assert.equal(JSON.parse(h.storage.get(key)).agentOutputs[0]?.content, '旧缓存部分报告')
  } finally {
    h.stop()
  }
})

test('过期游标和越权明确停止恢复，不循环重试或启动新任务',async()=>{
 for(const code of [3006,403]){
  let requests=0;const h=mountChat({prepareResume:async()=>{requests++;throw Object.assign(new Error('无法恢复：过期或无权限'),{code})}});try{
   await h.start();h.streams[0].onerror();await waitForResume(h);
   assert.equal(h.state.sessionPhase.value,'disconnected');assert.match(h.state.sessionHint.value,/无法恢复/);assert.equal(h.exposed.isSessionBusy.value,false);assert.equal(requests,1);assert.equal(h.initiates(),1);
  }finally{h.stop()}
 }
})

test('连续恢复失败达到上限后停止，避免无限请求',async t=>{
 t.mock.timers.enable({apis:['setTimeout']});let requests=0;
 const h=mountChat({prepareResume:async()=>{requests++;throw Error('offline')}});try{
  await h.start();h.streams[0].onerror();
  for(let i=0;i<8;i++){t.mock.timers.tick(6000);await Promise.resolve();await Promise.resolve();await Promise.resolve()}
  assert.equal(requests,6);assert.equal(h.state.sessionPhase.value,'disconnected');assert.equal(h.initiates(),1);
 }finally{h.stop();t.mock.timers.reset()}
})
