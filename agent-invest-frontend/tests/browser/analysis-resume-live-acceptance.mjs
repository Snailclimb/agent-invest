import fs from 'node:fs'
import assert from 'node:assert/strict'
import { fileURLToPath } from 'node:url'
const { default: playwright } = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
const out = process.env.RESUME_SCREENSHOT_DIR || fileURLToPath(new URL('../../../screenshots/20261026-analysis-resume-live', import.meta.url))
fs.mkdirSync(out,{recursive:true})
const backend = process.env.RESUME_BACKEND || 'http://127.0.0.1:18888'
const frontend = process.env.RESUME_FRONTEND || 'http://127.0.0.1:3001'
const url = `${frontend}/tests/browser/analysis-resume-live.html`
const api = await playwright.request.newContext({baseURL:backend})
const browser = await playwright.chromium.launch({channel:'chrome',headless:true})
const checks=[],errors=[],expectedFailures=[]
const check=(name,detail)=>checks.push({name,pass:true,detail})
const stats=async()=>await (await api.get('/fixture/stats')).json()
const emit=async(id,type,role,content)=>{
 const response=await api.post(`/fixture/${id}/event`,{data:{type,role,content}})
 assert.equal(response.status(),200)
}
const waitForText=async(page,text)=>page.waitForFunction(t=>document.querySelector('.agent-chat')?.innerText.includes(t),text)
const observe=page=>{
 page.on('pageerror',e=>errors.push(e.message))
 page.on('console',m=>{if(['error','warning'].includes(m.type()))errors.push(m.text())})
 page.on('requestfailed',r=>{
  const detail=`${r.method()} ${new URL(r.url()).pathname}: ${r.failure()?.errorText}`
  // Closing a native EventSource during controlled disconnect/reload/tab close is deliberate.
  if(r.url().includes('/analysis/stream/')&&r.failure()?.errorText==='net::ERR_ABORTED')expectedFailures.push(detail)
  else errors.push(detail)
 })
 page.on('response',r=>{if(r.status()>=400)errors.push(`${r.status()} ${new URL(r.url()).pathname}`)})
}
try {
 for(const [index,[width,height]] of [[1440,900],[1024,768],[390,844]].entries()) {
  const login=await (await api.post(`/fixture/login?user=${42+index}`)).json()
  const context=await browser.newContext({viewport:{width,height}})
  await context.addInitScript(auth=>{localStorage.setItem('token',auth.token);localStorage.setItem('userId',String(auth.userId))},login.data)
  let page=await context.newPage();observe(page)
  const historyLoaded=page.waitForResponse(r=>r.url().includes('/api/analysis/history'))
  await page.goto(url);await historyLoaded
  const before=await stats()
  const started=page.waitForResponse(r=>r.url().includes('/analysis/initiate'))
  await page.getByRole('button',{name:'开始分析',exact:true}).click()
  const id=(await (await started).json()).data.meetingId
  await emit(id,'AGENT_OUTPUT','RESEARCHER','固定A');await waitForText(page,'固定A')
  await page.evaluate(()=>window.liveFixture.disconnect())
  await emit(id,'AGENT_OUTPUT','RESEARCHER','固定B');await emit(id,'AGENT_OUTPUT','RESEARCHER','固定C')
  await waitForText(page,'固定A固定B固定C');check(`disconnect-replay-${width}`,'ABC 恰好一次')
  await page.reload();await waitForText(page,'固定A固定B固定C')
  await emit(id,'AGENT_OUTPUT','RESEARCHER','固定D');await waitForText(page,'固定A固定B固定C固定D')
  check(`refresh-running-${width}`,'刷新接回原会话')
  const other=await context.newPage();observe(other);await other.goto(url);await waitForText(other,'固定A固定B固定C固定D')
  await page.close();page=other
  await emit(id,'AGENT_ERROR','SENTIMENT_ANALYST','固定角色失败');await waitForText(page,'固定角色失败')
  assert.equal(await page.evaluate(()=>window.liveFixture.busy()),true)
  await emit(id,'AGENT_OUTPUT','RESEARCHER','固定E');await waitForText(page,'固定A固定B固定C固定D固定E')
  check(`two-tabs-role-failure-${width}`,'关闭另一页、单角色失败均不结束任务')
  await page.screenshot({path:`${out}/research-resumed-${width}x${height}.png`,animations:'disabled'})
  await page.evaluate(()=>window.liveFixture.disconnect())
  await emit(id,'AGENT_OUTPUT','PORTFOLIO_MANAGER','固定最终结论')
  await emit(id,'SESSION_COMPLETE',null,null)
  await waitForText(page,'固定最终结论');await page.waitForFunction(()=>!window.liveFixture.busy())
  const after=await stats();assert.equal(after.admissions-before.admissions,1);assert.equal(after.executions-before.executions,1)
  check(`complete-offline-once-${width}`,{admissions:1,executions:1})
  assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true)
  await page.screenshot({path:`${out}/research-completed-${width}x${height}.png`,animations:'disabled'})
  const cancellationStart=page.waitForResponse(r=>r.url().includes('/analysis/initiate'))
  await page.getByRole('button',{name:'开始分析',exact:true}).click()
  const cancelledId=(await (await cancellationStart).json()).data.meetingId
  await emit(cancelledId,'AGENT_OUTPUT','RESEARCHER','取消前的研究片段')
  await waitForText(page,'取消前的研究片段')
  const observer=await context.newPage();observe(observer)
  await observer.goto(url);await waitForText(observer,'取消前的研究片段')
  await observer.screenshot({path:`${out}/research-cancellable-${width}x${height}.png`,animations:'disabled'})
  const cancelResponse=page.waitForResponse(r=>r.url().endsWith(`/session/${cancelledId}/cancel`))
  await page.getByRole('button',{name:'取消分析',exact:true}).click()
  assert.equal((await (await cancelResponse).json()).data.status,'CANCELLED')
  await waitForText(page,'分析已取消');await waitForText(observer,'分析已取消')
  await waitForText(page,'取消前的研究片段')
  await page.waitForFunction(()=>!window.liveFixture.busy())
  assert.equal(await page.getByRole('button',{name:'取消分析',exact:true}).count(),0)
  assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true)
  await observer.screenshot({path:`${out}/research-cancelled-${width}x${height}.png`,animations:'disabled'})
  await page.reload();await waitForText(page,'分析已取消')
  check(`cancel-two-tabs-${width}`,'取消落库、两页收到终态、保留已接收片段、刷新恢复取消状态')
  await context.close()
 }
 // Independently test real MVC auth, purpose-bound credentials, and the bounded replay window.
 const auth=(await (await api.post('/fixture/login?user=100')).json()).data
 const headers={Authorization:auth.token}
 const init=await (await api.post('/api/analysis/initiate',{headers,data:{stockCode:'sh600000',query:'过期消息验收'}})).json()
 const id=init.data.meetingId
 const context=await browser.newContext()
 await context.addInitScript(a=>{localStorage.setItem('token',a.token);localStorage.setItem('userId',String(a.userId))},auth)
 const page=await context.newPage();observe(page)
 await page.goto(`${frontend}/tests/browser/analysis-resume-live.html`)
 // Start this pre-created task exactly once with the original credential.
 await page.evaluate(({id,ticket})=>{window.startFixtureStream=new EventSource(`/api/analysis/stream/${id}?ticket=${ticket}`)}, {id,ticket:init.data.ticket})
 await emit(id,'AGENT_OUTPUT','RESEARCHER','first')
 await page.waitForTimeout(150)
 const anonymous=await api.post(`/api/analysis/session/${id}/resume?after=0`)
 assert.equal(anonymous.status(),401);check('anonymous-preflight-rejected',401)
 const stranger=(await (await api.post('/fixture/login?user=101')).json()).data
 const forbidden=await (await api.post(`/api/analysis/session/${id}/resume?after=0`,{headers:{Authorization:stranger.token}})).json()
 assert.equal(forbidden.code,404);check('other-user-rejected',404)
 const noLoginCancel=await api.post(`/api/analysis/session/${id}/cancel`)
 assert.equal(noLoginCancel.status(),401);check('anonymous-cancel-rejected',401)
 const otherCancel=await (await api.post(`/api/analysis/session/${id}/cancel`,{headers:{Authorization:stranger.token}})).json()
 assert.equal(otherCancel.code,404);check('other-user-cancel-rejected',404)
 const credential=(await (await api.post(`/api/analysis/session/${id}/resume?after=0`,{headers})).json()).data.ticket
 const wrongStart=await (await api.get(`/api/analysis/stream/${id}?ticket=${credential}`)).json()
 assert.equal(wrongStart.code,401);check('resume-credential-cannot-start',401)
 // Force pruning while the client keeps a cursor older than the retained 32 events.
 for(let i=0;i<40;i++)await emit(id,'AGENT_OUTPUT','RESEARCHER',`event${i}`)
 await page.waitForTimeout(200)
 const expired=await (await api.post(`/api/analysis/session/${id}/resume?after=0`,{headers})).json()
 assert.equal(expired.code,3006);check('expired-cursor-explicit',3006)
 await emit(id,'SESSION_COMPLETE',null,null)
 await context.close()
 assert.equal(errors.length,0,JSON.stringify(errors))
} catch(error) {
 checks.push({name:'suite',pass:false,detail:error.stack})
 process.exitCode=1
} finally {
 fs.writeFileSync(`${out}/results.json`,JSON.stringify({url,backend,realHttp:true,realEventSource:true,controlledAgent:true,inMemoryPersistence:true,checks,errors,expectedFailures},null,2))
 await browser.close();await api.dispose()
 console.log(JSON.stringify({checks,errors,expectedFailures}))
}
