// Run with the Vite server started. PLAYWRIGHT_MODULE may point to an existing installation.
const { default: playwright } = await import(process.env.PLAYWRIGHT_MODULE || 'playwright');
import { fileURLToPath } from 'node:url';
import fs from 'node:fs';
const out=process.env.SCREENSHOT_DIR || fileURLToPath(new URL('../../../screenshots/20261006-research-chat-ux', import.meta.url));fs.mkdirSync(out,{recursive:true});
const browser=await playwright.chromium.launch({channel:'chrome',headless:true});const context=await browser.newContext({permissions:['clipboard-read','clipboard-write']});const page=await context.newPage();await page.addInitScript(()=>{localStorage.removeItem('agentinvest-reading-density');localStorage.setItem('agentinvest-theme','light')});
const results=[], errors=[];page.on('requestfailed',r=>errors.push(`${r.method()} ${r.url()}: ${r.failure()?.errorText}`));page.on('response',r=>{if(r.status()>=400)errors.push(`${r.status()} ${r.url()}`)});page.on('pageerror',e=>errors.push(e.message));page.on('console',m=>{if(m.type()==='warning'||m.type()==='error')errors.push(m.text())});
const report='# 一级标题\n\n## 二级标题\n\n### 三级标题\n\n#### 四级\n\n##### 五级\n\n###### 六级\n\n'+('这是固定的长报告，用于测试阅读位置、完整内容和表格。'.repeat(500))+'\n\n- 第一层\n  - 第二层\n    - 第三层\n\n| 项目 | 说明 |\n| --- | --- |\n| 数据 | '+ 'LongEnglishValue'.repeat(20)+' |\n\n```java\nvar text = "mock";\n```\n\n[资料链接](https://example.com)\n\n报告结束标记';
const event=async (name,data={})=>page.evaluate(([n,d])=>window.researchFixture.event(n,d),[name,data]);
async function record(name,pass,detail){results.push({name,pass,detail});fs.writeFileSync(`${out}/results.json`,JSON.stringify({mock:true,results,errors},null,2));if(!pass)console.log('FAIL',name,detail)}
for(const [width,height] of [[1440,900],[1024,768],[390,844]]){
 await page.setViewportSize({width,height});await page.goto('http://127.0.0.1:3000/tests/browser/research.html');await page.getByRole('button',{name:'开始分析',exact:true}).waitFor();
 await page.evaluate(()=>{localStorage.removeItem('agentinvest-reading-density');localStorage.setItem('agentinvest-theme','light')});
 await page.getByRole('button',{name:'开始分析',exact:true}).click();
 for(const role of ['RESEARCHER','TECHNICAL_ANALYST','PORTFOLIO_MANAGER']) {await event('agent-status',{role,status:'RUNNING'});await event('agent-message',{role,content:report,contentOverride:true});await event('agent-status',{role,status:'COMPLETED'});}
 await page.waitForTimeout(400);
 await record(`saving-${width}`,await page.getByText('结果已生成，正在保存',{exact:true}).count()===1 && await page.evaluate(()=>window.researchFixture.busy()),'投资经理完成后保持锁定');
 await page.waitForTimeout(2000);await event('session-complete');await page.waitForTimeout(150);
 await record(`complete-${width}`,!await page.evaluate(()=>window.researchFixture.busy()),'仅在会话终态解锁');
 await page.locator('.agent-chat').evaluate(e=>e.scrollTop=0);await page.screenshot({path:`${out}/after-report-${width}.png`});
 await record(`overflow-${width}`,await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'仅表格允许自身横向滚动');
 await page.locator('.role-output').first().getByRole('button',{name:'查看全文',exact:true}).click();
 const sizes={};for(const density of ['compact','comfortable']){if(density==='comfortable'){await page.getByRole('button',{name:'更多操作'}).click();await page.getByText('阅读密度：舒适',{exact:true}).click();}
 sizes[density]=await page.locator('.run-main-body').evaluate(e=>Object.fromEntries(['p','h1','h2','h3','li','td'].map(tag=>[tag,[...e.querySelectorAll(tag)].slice(0,3).map(n=>getComputedStyle(n).fontSize)])));
 sizes[density].roleBody=await page.locator('.role-output-body p').first().evaluate(e=>getComputedStyle(e).fontSize);
 sizes[density].input=await page.locator('textarea').evaluate(e=>getComputedStyle(e).fontSize);
 const body=density==='compact'?'13px':'14px';
 await record(`typography-${density}-${width}`,sizes[density].p.every(x=>x===body) && sizes[density].roleBody===body && sizes[density].input===(width===390?'16px':body),sizes[density]);
 await page.locator('.agent-chat').evaluate(e=>e.scrollTop=0);
 await page.screenshot({path:`${out}/after-${density}-${width}.png`});
 await page.locator('.role-output-body').first().scrollIntoViewIfNeeded();
 await page.screenshot({path:`${out}/after-${density}-role-${width}.png`});}
 fs.writeFileSync(`${out}/fonts-${width}.json`,JSON.stringify(sizes,null,2));
 await page.locator('.run-main .run-main-actions button').click();await page.waitForTimeout(100);await record(`copy-${width}`,(await page.evaluate(()=>navigator.clipboard.readText())).endsWith('报告结束标记'),'复制完整模型正文');
 await page.getByRole('button',{name:'更多操作'}).click();await page.getByText('删除该股票分析历史',{exact:true}).click();await page.getByRole('button',{name:'取消',exact:true}).click();await record(`delete-cancel-${width}`,await page.evaluate(()=>window.researchFixture.stats().deletes===0),'取消没有删除请求');
 await page.getByRole('button',{name:'切换定向',exact:true}).click();await page.getByRole('button',{name:'开始分析',exact:true}).click();await event('agent-message',{role:'TECHNICAL_ANALYST',content:'只有本次技术结果',contentOverride:true});await event('agent-status',{role:'TECHNICAL_ANALYST',status:'COMPLETED'});await event('session-complete');
 await page.waitForFunction(()=>document.querySelector('.run-main-body')?.innerText.trim()==='只有本次技术结果');
 await record(`targeted-${width}`,(await page.locator('.run-main-body').innerText()).trim()==='只有本次技术结果','旧投资经理报告不混入');
 await page.getByRole('button',{name:'明暗切换',exact:true}).click();await page.waitForTimeout(400);await page.screenshot({path:`${out}/after-dark-targeted-${width}.png`});
 await page.getByRole('button',{name:'开始分析',exact:true}).click();await event('agent-message',{role:'TECHNICAL_ANALYST',content:'网络中断前的内容',contentOverride:true});await page.evaluate(()=>window.researchFixture.disconnect());await record(`disconnect-${width}`,await page.getByText('连接中断，正在自动恢复…',{exact:true}).count()===1 && await page.evaluate(()=>window.researchFixture.busy()),'断连保留正文并自动恢复');await page.waitForFunction(()=>window.researchFixture.stats().resumes===1);await event('session-complete');
}
await page.setViewportSize({width:1440,height:900});await page.goto('http://127.0.0.1:3000/tests/browser/research.html');await page.getByRole('button',{name:'开始分析',exact:true}).waitFor();
const input=page.locator('textarea');await input.fill('研究要求');await input.dispatchEvent('keydown',{key:'Enter',code:'Enter',ctrlKey:true,isComposing:true});await record('ime',await page.evaluate(()=>window.researchFixture.stats().initiates===0),'中文选词不发起');await input.press('Control+Enter');await input.press('Control+Enter');await record('double-submit',await page.evaluate(()=>window.researchFixture.stats().initiates===1),'快捷键连按仅一次 initiate');
await event('agent-message',{role:'PORTFOLIO_MANAGER',content:report,contentOverride:true});await page.waitForTimeout(200);await page.locator('.agent-chat').evaluate(e=>e.scrollTop=100);await page.waitForTimeout(100);const before=await page.locator('.agent-chat').evaluate(e=>e.scrollTop);await event('agent-message',{role:'PORTFOLIO_MANAGER',content:'\n追加内容'});await page.waitForTimeout(250);const after=await page.locator('.agent-chat').evaluate(e=>e.scrollTop);await record('scroll-anchor',Math.abs(after-before)<4,{before,after});
await page.getByRole('button',{name:'有新内容 · 回到底部',exact:true}).click();
await page.waitForFunction(()=>{const e=document.querySelector('.agent-chat');return e.scrollHeight-e.clientHeight-e.scrollTop<8});
await event('agent-message',{role:'PORTFOLIO_MANAGER',content:'\n底部跟随内容。'.repeat(100)});await page.waitForTimeout(350);
await record('bottom-follow',await page.locator('.agent-chat').evaluate(e=>e.scrollHeight-e.clientHeight-e.scrollTop<8),'回底后新内容继续跟随');
await event('session-complete');await page.waitForTimeout(100);
await input.focus();const focusOrder=[];
for(let i=0;i<3;i++){await page.keyboard.press('Tab');focusOrder.push(await page.evaluate(()=>{const e=document.activeElement;return {tag:e.tagName,text:e.innerText||e.getAttribute('role')||e.getAttribute('placeholder'),visible:e.matches(':focus-visible')}}));}
await record('keyboard-focus',focusOrder.every(x=>x.visible)&&focusOrder.some(x=>x.text==='指定角色')&&focusOrder.some(x=>x.text==='开始分析'),focusOrder);
await page.screenshot({path:`${out}/after-keyboard-focus.png`});
await event('session-complete');
const countBeforeRepeat=await page.evaluate(()=>window.researchFixture.stats().initiates);await input.dispatchEvent('keydown',{key:'Enter',ctrlKey:true,repeat:true});await record('held-shortcut',await page.evaluate(()=>window.researchFixture.stats().initiates)===countBeforeRepeat,'会话结束后按住快捷键仍不再次发起');
await page.getByRole('button',{name:'开始分析',exact:true}).click();await event('agent-message',{role:'RESEARCHER',content:'# 普通角色\n\n普通角色正文。',contentOverride:true});await event('agent-message',{role:'RESEARCHER',toolCalls:{id:'tool-one',name:'get_stock_quote',status:'calling',brief:'测试工具'}});await page.waitForTimeout(100);
await page.locator('.role-output').first().getByRole('button',{name:'查看全文',exact:true}).click();await page.locator('.tool-section-toggle').first().click();await event('agent-message',{role:'RESEARCHER',toolCalls:{id:'tool-one',name:'get_stock_quote',status:'done',brief:'数据完成'}});await event('agent-status',{role:'RESEARCHER',status:'COMPLETED'});
await record('expanded-stable',await page.locator('.role-output-body').count()===1 && await page.locator('.tool-calls').count()===1,'角色和工具完成后仍展开');
await event('agent-role-error',{role:'SENTIMENT_ANALYST',partialOutput:'失败的部分舆情',error:'注入的来源故障'});await record('role-error-continues',await page.evaluate(()=>window.researchFixture.busy()),'局部失败保持会话运行');await event('session-error',{content:'注入的会话失败'});await record('session-error',await page.locator('.run-banner.failed').count()===1,'整次失败独立显示');
await input.fill('@技术');await input.press('End');await input.press('Enter');await record('mention-enter',!(await input.inputValue()).includes('\n') && await page.evaluate(()=>!window.researchFixture.busy()),'候选 Enter 确认角色而不发送');
await page.evaluate(()=>document.documentElement.style.zoom='2');await page.screenshot({path:`${out}/after-zoom-200.png`});await record('zoom-200',await page.getByRole('button',{name:'开始分析',exact:true}).isVisible(),'200% 缩放发送控件可见');
fs.writeFileSync(`${out}/results.json`,JSON.stringify({url:'http://127.0.0.1:3000/tests/browser/research.html',mock:true,reportCharacters:report.length,totalReportCharacters:report.length*3,results,errors,limitations:['非真实移动端软键盘','本脚本未调用真实模型','完整页面布局见已有 /research 三视口证据']},null,2));await browser.close();console.log(JSON.stringify({results,errors}));
if(errors.length || results.some(result=>!result.pass))process.exitCode=1;
