// Production-build synthetic checks: no live accounts/data/network.
const {chromium}=require('playwright'),assert=require('node:assert/strict'),path=require('node:path')
const url='http://fixture.local/next.html'
async function fixture(browser,width,reducedMotion,behavior){
 const ctx=await browser.newContext({viewport:{width,height:850},hasTouch:width<768,reducedMotion})
 const page=await ctx.newPage();page.setDefaultTimeout(10000)
 const state={chunk:0,deviceRequests:0,external:[],behavior,release:null,canRead:true}
 await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','fixture'))
 await page.route('**/*',async route=>{
  const u=new URL(route.request().url()),p=u.pathname
  if(u.origin!=='http://fixture.local'){state.external.push(route.request().url());return route.abort()}
  if(/\/assets\/EquipmentManagement-[^/]+\.js$/.test(p)){
   state.chunk++
   if(state.behavior==='delay')await new Promise(resolve=>{state.release=resolve})
   if(state.behavior==='fail')return route.abort()
  }
  if(!p.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',p)})
  const out=data=>route.fulfill({json:data})
  if(p.endsWith('/bootstrap/status'))return out({initialized:true})
  if(p.endsWith('/auth/me'))return out({id:1,username:'fixture',displayName:'测试用户',permissions:state.canRead?['workspace:read','contract:read','contract:write','project:read','customer:read','employee:read']:[]})
  if(p.endsWith('/overview'))return out({asOfDate:'2026-12-01'})
  if(p.endsWith('/equipment')){state.deviceRequests++;return out({items:[],summary:{total:0,available:0,inUse:0},types:[],holders:[]})}
  if(p.endsWith('/equipment/next-code'))return out({equipmentCode:'MOCK-01'})
  if(p.endsWith('/page'))return out({items:[],total:0,page:1,pageSize:20})
  return out([])
 })
 return {ctx,page,state,go:async(target='overview')=>{await page.goto(url+'#/'+target);await page.locator('.workspace:visible').waitFor()}}
}
const deviceButton=page=>page.getByRole('button',{name:/^(⚙\s*)?(设备管理|设备)$/}).filter({visible:true}).first()
const homeButton=page=>page.getByRole('button',{name:/^(⌂\s*)?(首页|概览)$/}).filter({visible:true}).first()
async function main(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--no-sandbox']})
 try{
  for(const width of [1280,390])for(const reducedMotion of ['no-preference','reduce']){
   const {ctx,page,state,go}=await fixture(browser,width,reducedMotion,'delay')
   await go();await page.getByText('快捷跳转',{exact:true}).waitFor()
   assert.equal(state.chunk,0);assert.equal(state.external.length,0,'remote fonts or scripts requested')
   await deviceButton(page).click()
   await page.getByRole('status').filter({hasText:'正在加载模块'}).waitFor()
   assert.equal(await page.locator('.eq-module').count(),0);assert.equal(state.deviceRequests,0)
   await page.waitForFunction(()=>location.hash.includes('equipment'))
   await homeButton(page).click()
   await page.getByText('快捷跳转',{exact:true}).waitFor()
   assert.equal(await page.getByText('正在加载模块…',{exact:true}).count(),0)
   const release=state.release;assert.equal(typeof release,'function');state.behavior='ok';release()
   await page.waitForLoadState('networkidle')
   assert.equal(await page.locator('.eq-module').count(),0);assert.equal(state.deviceRequests,0)
   await deviceButton(page).click();await page.locator('.eq-module').waitFor()
   await page.waitForLoadState('networkidle')
   assert.equal(state.deviceRequests,1,'route mount should fetch once')
   const create=page.getByRole('button',{name:/新增设备/});await create.click()
   const dlg=page.locator('dialog.erp-dialog[open]');await dlg.waitFor()
   const panel=dlg.locator('.erp-dialog-panel');await panel.waitFor()
   const timing=await panel.evaluate(e=>({duration:getComputedStyle(e).animationDuration,blur:getComputedStyle(e.closest('dialog'),'::backdrop').backdropFilter}))
   assert.equal(timing.duration,reducedMotion==='reduce'?'0s':'0.2s');assert.equal(timing.blur,'none')
   if(reducedMotion==='no-preference'){
    // Change the preference during the actual close animation: no artificial delay.
    await dlg.getByRole('button',{name:'关闭',exact:true}).evaluate(button=>button.click())
    await page.emulateMedia({reducedMotion:'reduce'})
   }else await page.keyboard.press('Escape')
   await dlg.waitFor({state:'hidden'});await page.waitForFunction(()=>document.activeElement?.textContent.includes('新增设备'))
   await page.emulateMedia({reducedMotion})
   const theme=page.getByRole('switch').filter({visible:true}).first();const before=await theme.getAttribute('aria-checked')
   await theme.click();assert.notEqual(await theme.getAttribute('aria-checked'),before)
   if(reducedMotion==='reduce')assert.equal(await theme.locator('.switch-thumb').evaluate(e=>getComputedStyle(e).transitionDuration),'0s')
   await ctx.close()
   console.log('cancel pending route, cached revisit, single fetch, theme',width,reducedMotion)
  }
  const {ctx,page,state,go}=await fixture(browser,1280,'reduce','fail')
  await go('equipment')
  await page.getByRole('alert').filter({hasText:'模块加载失败'}).waitFor()
  assert.equal(state.deviceRequests,0);assert.equal(await page.locator('.eq-module').count(),0)
  state.behavior='ok';await page.getByRole('button',{name:'重新加载页面'}).click()
  await page.locator('.eq-module').waitFor();await page.waitForLoadState('networkidle');assert.equal(state.deviceRequests,1)
  state.canRead=false;await page.reload();await page.locator('.workspace:visible').waitFor();await page.waitForLoadState('networkidle')
  assert.equal(await page.locator('.eq-module').count(),0);assert.equal(state.deviceRequests,1,'denied deep link must not fetch equipment')
  await ctx.close();console.log('failed import, reload recovery, denied deep link')
 }finally{await browser.close()}
}
main().catch(e=>{console.error(e);process.exitCode=1})
