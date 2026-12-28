// Synthetic API only; render the actual production next.html. No live credentials or writes.
const {chromium}=require('playwright'),assert=require('node:assert/strict'),path=require('node:path')
async function fixture(browser,width,meStatus=200,bootstrapStatus=200){
 const ctx=await browser.newContext({viewport:{width,height:850},reducedMotion:'reduce'})
 const page=await ctx.newPage();page.setDefaultTimeout(6000)
 const state={meStatus,bootstrapStatus,username:'A',released:0,calls:[],failPage:0,errors:[]}
 page.on('pageerror',e=>state.errors.push(e.message))
 await page.route('**/*',async route=>{
  const url=new URL(route.request().url()),p=url.pathname
  if(url.origin!=='http://fixture.local')return route.abort()
  if(!p.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',p)})
  const out=(data,status=200)=>route.fulfill({json:data,status}),me={id:state.username==='A'?1:2,username:state.username,displayName:'测试用户',permissions:['workspace:read','contract:read','contract:write','partner:read','project:read','project:write','employee:read','customer:read','customer:write']}
  if(p.endsWith('/bootstrap/status'))return out({initialized:true},state.bootstrapStatus)
  if(p.endsWith('/auth/me')){if(state.delayMe){await new Promise(resolve=>state.resumeMe=resolve)}return state.meStatus===0?route.abort():out(me,state.meStatus)}
  if(p.endsWith('/auth/login'))return out({...me,token:'token-'+state.username})
  if(p.endsWith('/auth/logout'))return out({})
  const record={id:101,title:'模拟合同',name:'模拟中间人',contract_no:'C-101',service_type:'maintenance',serviceTypes:['maintenance'],status:'active',projects:[{id:7,name:'关联项目',project_no:'P-7',service_type:'other'}],contracts:[{id:101,title:'关联合同',contract_no:'C101'}],amendments:[],attachments:[]}
  if(p.endsWith('/page')){
   const type=p.split('/').at(-2),n=+(url.searchParams.get('page')||1),s=+url.searchParams.get('pageSize')
   state.calls.push({type,n,s,q:url.searchParams.get('q'),serviceType:url.searchParams.get('serviceType')})
   if(state.failCandidate&&type==='customers')return out({detail:'无权限'},403)
   if(state.failPage)return out({detail:'无权限'},state.failPage)
   return out({page:n,pageSize:s,total:100,items:[record]})
  }
  if(/\/(contracts|partners|customers)\/101$/.test(p))return out(record)
  if(p.endsWith('/history/projects'))return out({rows:[{id:7,title:'关联项目',project_no:'P-7',name:'关联项目'}],hasMore:false})
  if(p.includes('/history/'))return out({rows:[],hasMore:false})
  if(p.endsWith('/projects/7')){if(state.delayProject)await new Promise(resolve=>state.resumeProject=resolve);return out({id:7,name:'关联项目',project_no:'P-7',service_type:'other'})}
  if(p.endsWith('/business/contracts')&&route.request().method()==='POST'&&state.failSave)return out({detail:'权限核验'},403)
  if(p.endsWith('/number-reservations')){
   if(state.delayReservation)await new Promise(resolve=>{state.resume=resolve})
   return out({id:'reserved-'+(state.calls.length+state.released),serviceType:route.request().postDataJSON().serviceType,number:'ZJFWX'})
  }
  if(p.includes('number-reservations/')&&route.request().method()==='DELETE')state.released++
  return out([])
 })
 await page.goto('http://fixture.local/next.html')
 await page.evaluate(()=>sessionStorage.setItem('erp-next-token','fixture'))
 return {page,ctx,state,go:async hash=>{await page.goto('http://fixture.local/next.html#/'+hash);await page.reload()}}
}
async function main(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--no-sandbox']})
 try{for(const width of [1280,390]){
  const {page,ctx,state,go}=await fixture(browser,width)
  for(const [hash,key,label,trigger] of [['business/contracts?serviceType=maintenance&page=2','contracts','搜索合同','关联项目'],['partner-maintenance/partners','partners','搜索中间人','查看合同']]){
   await go(hash);const search=page.getByRole('textbox',{name:label}).first();await search.waitFor()
   if(key==='contracts')await page.waitForFunction(()=>document.body.innerText.includes('第 21–40 条'))
   await search.fill('私有筛选');await search.press('Enter')
   const pager=page.getByRole('navigation',{name:key==='contracts'?'合同列表分页':'中间人列表分页'})
   await search.fill('未提交查询');await pager.getByRole('button',{name:'2',exact:true}).click()
   const b=page.locator('[data-route-row="101"]:visible').first();await b.click()
   await page.getByRole('dialog').getByRole('button',{name:new RegExp(trigger)}).first().click()
   await page.waitForFunction(h=>!location.hash.startsWith('#/'+h.split('?')[0]),hash)
   await page.goBack();await search.waitFor()
   assert.equal(await search.inputValue(),'私有筛选')
   await pager.getByText('第 21–40 条，共 100 条').waitFor()
   await page.waitForFunction(()=>document.activeElement.dataset.routeRow==='101')
   await page.reload();await search.waitFor();assert.equal(await search.inputValue(),'私有筛选')
   await pager.getByText('第 21–40 条，共 100 条').waitFor()
   assert(!decodeURI(page.url()).includes('私有筛选'));assert(!await page.evaluate(()=>JSON.stringify(localStorage).includes('私有筛选')))
  }
  await ctx.close();console.log('list return/focus/refresh',width)
 }
 for(const code of [503,0,401,403]){
  const {page,ctx,state,go}=await fixture(browser,1280,code);await go('business/contracts')
  if([0,503].includes(code)){
   await page.getByRole('button',{name:'重新验证',exact:true}).waitFor();assert.equal(await page.locator('main.workspace').count(),0)
   assert.equal(await page.evaluate(()=>sessionStorage.getItem('erp-next-token')),'fixture')
   state.meStatus=200;await page.getByRole('button',{name:'重新验证',exact:true}).click();await page.getByRole('textbox',{name:'搜索合同'}).waitFor()
  }else{await page.getByRole('heading',{name:'登录工作空间'}).waitFor();assert.equal(await page.evaluate(()=>sessionStorage.getItem('erp-next-token')),null)}
  await ctx.close()
 }
 {
  const {page,ctx,state,go}=await fixture(browser,1280)
  await go('overview')
  await page.locator('.sidebar button').filter({hasText:'合同管理'}).first().click()
  await page.getByRole('button',{name:'＋ 新建合同',exact:true}).click()
  const field=page.getByRole('dialog').getByLabel('合同名称',{exact:true})
  await field.fill('私有草稿')
  let declined=0;page.on('dialog',async d=>{declined++;await d.dismiss()})
  await page.evaluate(()=>history.back());await page.waitForFunction(()=>location.hash.includes('/contracts'))
  await page.waitForFunction(()=>history.state?.erpDepth===1)
  await field.waitFor();assert.equal(await field.inputValue(),'私有草稿');assert.equal(state.released,0)
  await page.waitForTimeout(80);assert.equal(declined,1)
  assert(!await page.evaluate(()=>JSON.stringify(sessionStorage).includes('私有草稿')))
  state.delayReservation=true
  await page.getByRole('dialog').getByRole('button',{name:/消防检测/}).click()
  await page.waitForFunction(()=>document.querySelector('dialog button.contract-service-option')?.disabled)
  await page.evaluate(()=>history.back());await page.waitForTimeout(100)
  assert.equal(declined,1);assert.equal(new URL(page.url()).hash,'#/business/contracts')
  state.resume();await page.waitForFunction(()=>!document.querySelector('dialog button.contract-service-option')?.disabled)
  page.removeAllListeners('dialog');page.once('dialog',d=>d.accept());await page.evaluate(()=>history.back())
  await page.locator('.sidebar button.active').filter({hasText:'首页'}).waitFor()
  assert.equal(await page.getByRole('dialog').count(),0);await ctx.close();console.log('declined, busy and confirmed Back; no early release')
 }
 for(const width of [1280,390]){
  const {page,ctx,state,go}=await fixture(browser,width)
  await go('business/contracts')
  await page.getByRole('button',{name:width===390?'＋ 新建':'＋ 新建合同',exact:true}).click()
  const wizard=page.locator('dialog.erp-dialog'),field=wizard.getByLabel('合同名称',{exact:true})
  await field.fill('需要保护的草稿')
  state.delayMe=true;state.failCandidate=true
  await wizard.getByRole('combobox',{name:'搜索并选择甲方'}).click()
  await page.getByText('正在重新验证账户权限…').waitFor()
  assert.equal(await page.locator('dialog.erp-dialog:visible').count(),0)
  assert.equal(await page.locator('dialog.ss-mobile-dialog:visible').count(),0)
  assert.equal(await page.locator('dialog.permission-shield:modal').count(),1)
  state.meStatus=503;state.resumeMe();await page.getByRole('button',{name:'重新验证'}).waitFor()
  state.delayMe=false;state.meStatus=200;state.failCandidate=false;await page.getByRole('button',{name:'重新验证'}).click()
  await wizard.waitFor();assert.equal(await field.inputValue(),'需要保护的草稿')
  assert.equal(state.released,0);await ctx.close();console.log('403 with open native modal hides and restores draft',width)
 }
 {
  const {page,ctx,state,go}=await fixture(browser,1280)
  await go('business/customers')
  await page.locator('[data-route-row="101"]:visible').first().click()
  await page.getByRole('button',{name:'项目',exact:true}).click()
  state.delayProject=true
  await page.getByRole('button',{name:'项目详情',exact:true}).click()
  await page.getByRole('button',{name:'编辑客户',exact:true}).click()
  const field=page.getByRole('dialog',{name:'编辑甲方'}).getByRole('textbox').first()
  await field.fill('异步导航期间的草稿')
  page.once('dialog',d=>d.dismiss());state.resumeProject()
  await page.waitForTimeout(150);assert.equal(new URL(page.url()).hash,'#/business/customers')
  assert.equal(await field.inputValue(),'异步导航期间的草稿')
  await ctx.close();console.log('late async navigation rechecks newly dirty draft')
 }
 {
  const {page,ctx,state,go}=await fixture(browser,1280)
  await go('business/contracts');await page.getByRole('textbox',{name:'搜索合同'}).waitFor()
  state.delayMe=true;state.failPage=403
  await page.getByRole('button',{name:'刷新',exact:true}).click();await page.getByText('正在重新验证账户权限…').waitFor()
  const old=state.resumeMe
  await page.evaluate(()=>window.dispatchEvent(new Event('erp-session-invalid')))
  state.username='B';state.delayMe=false;state.failPage=0
  await page.getByLabel('账号',{exact:true}).fill('B');await page.getByLabel('密码',{exact:true}).fill('fixture');await page.getByRole('button',{name:'登录',exact:false}).click()
  await page.locator('.sidebar button').filter({hasText:'合同管理'}).first().click()
  await page.getByRole('textbox',{name:'搜索合同'}).waitFor()
  state.delayMe=true;state.failPage=403
  await page.getByRole('button',{name:'刷新',exact:true}).click();await page.getByText('正在重新验证账户权限…').waitFor()
  old();await page.waitForTimeout(100);assert.equal(await page.locator('main.workspace:visible').count(),0)
  state.resumeMe();await page.getByText('列表加载失败',{exact:true}).first().waitFor();assert.equal(await page.evaluate(()=>sessionStorage.getItem('erp-next-token')),'token-B')
  await ctx.close();console.log('delayed account A verification cannot suppress or unlock B verification')
 }
 {
  const {page,ctx,state,go}=await fixture(browser,1280)
  await go('overview')
  await page.locator('.sidebar button').filter({hasText:'合同管理'}).click()
  await page.getByRole('textbox',{name:'搜索合同'}).waitFor()
  state.delayMe=true;state.failPage=403
  await page.getByRole('button',{name:'刷新',exact:true}).click()
  await page.getByText('正在重新验证账户权限…').waitFor()
  await page.evaluate(()=>history.back());await page.waitForTimeout(150)
  assert.equal(new URL(page.url()).hash,'#/business/contracts')
  state.delayMe=false;state.failPage=0;state.resumeMe()
  await page.getByRole('textbox',{name:'搜索合同'}).waitFor()
  await page.evaluate(()=>history.back());await page.waitForFunction(()=>location.hash==='#/overview')
  await ctx.close();console.log('blocked Back preserves original history entry')
 }
 {
  const {page,ctx,state,go}=await fixture(browser,1280)
  await go('business/contracts')
  await page.locator('[data-route-row="101"]:visible').first().click()
  await page.getByRole('dialog').getByRole('button',{name:/关联项目/}).click()
  const field=page.getByRole('textbox',{name:'服务日期',exact:true})
  await field.fill('2026-');let prompted=false
  page.once('dialog',async d=>{prompted=true;await d.dismiss()})
  await page.getByRole('button',{name:'← 返回上页',exact:true}).click();await page.waitForTimeout(150)
  assert(prompted);assert(new URL(page.url()).hash.includes('/projects/'))
  assert.equal(await field.inputValue(),'2026-')
  await ctx.close();console.log('inline partial date protected on return')
 }
 {const {page,ctx,state,go}=await fixture(browser,1280,200,503);await go('overview')
  await page.getByRole('button',{name:'重新验证'}).waitFor();assert.equal(await page.locator('main.workspace').count(),0)
  state.bootstrapStatus=200;await page.getByRole('button',{name:'重新验证'}).click();await page.locator('main.workspace').waitFor();await ctx.close()
 }
 const {page,ctx,state,go}=await fixture(browser,1280)
 await go('business/contracts');await page.getByRole('textbox',{name:'搜索合同'}).fill('账号A私有')
 await page.getByRole('textbox',{name:'搜索合同'}).press('Enter');await page.locator('[data-route-row]:visible').first().waitFor()
 state.failPage=403;state.delayMe=true;await page.getByRole('button',{name:'刷新',exact:true}).click();await page.getByText('正在重新验证账户权限…').waitFor();assert.equal(await page.locator('main.workspace:visible').count(),0)
 state.meStatus=503;state.resumeMe();await page.getByRole('button',{name:'重新验证'}).waitFor();assert.equal(await page.locator('main.workspace:visible').count(),0)
 state.delayMe=false;state.meStatus=200;await page.getByRole('button',{name:'重新验证'}).click();await page.getByText('列表加载失败',{exact:true}).first().waitFor();assert.equal(await page.evaluate(()=>sessionStorage.getItem('erp-next-token')),'fixture')
 state.failPage=0;await page.locator('.sidebar button').filter({hasText:'首页'}).click();await page.locator('.sidebar .logout').click();await page.getByRole('heading',{name:'登录工作空间'}).waitFor()
 assert(!await page.evaluate(()=>JSON.stringify(sessionStorage).includes('账号A私有')))
 await page.evaluate(()=>history.back());await page.waitForFunction(()=>location.hash.includes('/contracts'));state.username='B';await page.getByLabel('账号',{exact:true}).fill('B');await page.getByLabel('密码',{exact:true}).fill('fixture');await page.getByRole('button',{name:'登录',exact:false}).click()
 await page.locator('.sidebar .logout').waitFor();assert(!await page.evaluate(()=>JSON.stringify(sessionStorage).includes('账号A私有')));assert.equal(new URL(page.url()).hash,'#/overview')
 await ctx.close();console.log('transient errors, /me 401+403, business 403, logout isolation OK')
 }finally{await browser.close()}
}
main().catch(e=>{console.error(e);process.exit(1)})
