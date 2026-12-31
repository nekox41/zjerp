// Run after npm run build:prod, with Playwright/Chromium available. All API data are synthetic.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const path=require('node:path')
async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--no-sandbox']})
 try{
  for(const width of [1200,390]){
   const page=await browser.newPage({viewport:{width,height:850},hasTouch:width<768,reducedMotion:'reduce'})
   page.setDefaultTimeout(6000)
   const permissions=['contract:read','contract:write','file:upload','employee:read','employee:write','partner:read','partner:write','project:read','project:write','customer:read']
   const releases=[],posts=[],prompts=[]
   let allowed=false,count=0,fail=true,resolvePending,signalPending
   const pending=new Promise(r=>resolvePending=r),started=new Promise(r=>signalPending=r)
   page.on('dialog',async d=>{
    prompts.push(d.message())
    if(d.message().startsWith('放弃未保存'))return allowed?d.accept():d.dismiss()
    if(d.message().startsWith('确认保存合同'))return d.accept()
    await d.dismiss();throw Error('unexpected prompt: '+d.message())
   })
   await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','fixture'))
   await page.route('**/*',async route=>{
    const req=route.request(),u=new URL(req.url()),p=u.pathname
    if(u.origin!=='http://fixture.local')return route.abort()
    if(!p.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',p)})
    const json=value=>route.fulfill({json:value})
    if(p.endsWith('/business/customers/page'))return json({items:[{id:4,name:'甲方样本',status:'active'}],total:1,page:+u.searchParams.get('page')||1,pageSize:+u.searchParams.get('pageSize')||20})
    if(p.endsWith('/page'))return json({items:[],total:0,page:+u.searchParams.get('page')||1,pageSize:+u.searchParams.get('pageSize')||20})
    if(p.endsWith('/bootstrap/status'))return json({initialized:true})
    if(p.endsWith('/auth/me'))return json({displayName:'测试',permissions})
    if(p.endsWith('/number-reservations')&&req.method()==='POST'){
     const id=String(++count);return json({id,number:'FIX-'+id,serviceType:req.postDataJSON().serviceType})
    }
    if(p.includes('/number-reservations/')&&req.method()==='DELETE'){releases.push(p.split('/').pop());return json({})}
    if(p.endsWith('/files')&&req.method()==='POST')return json({id:7})
    if(p.endsWith('/business/contracts')&&req.method()==='POST'){
     posts.push(req.postDataJSON());if(fail){fail=false;signalPending();await pending;return route.fulfill({status:409,json:{detail:'编号预留已过期，请重新打开新建窗口'}})}
     return json({id:1})
    }
    if(p.endsWith('/business/customers'))return json([{id:4,name:'甲方样本'}])
    if(p.endsWith('/business/contracts/1'))return json({id:1,title:'样本',contract_no:'FIX-3',serviceTypes:['maintenance'],projects:[],attachments:[]})
    return json([])
   })
   const btn=(name,root=page)=>root.getByRole('button',{name,exact:true})
   const modal=()=>page.locator('dialog[open]').last()
   const enter=async (route,create)=>{await page.goto('http://fixture.local/next.html#/'+route);await btn(width<768?'＋ 新建':create).click();await modal().waitFor()}
   const verifyCount=async n=>{await page.waitForFunction(n=>document.querySelectorAll('dialog[open]').length===n,n)}
   await enter('business/contracts','＋ 新建合同')
   const first=modal()
   await first.getByLabel('合同名称',{exact:true}).fill('临时输入');await first.getByLabel('合同名称',{exact:true}).fill('')
   const release1=page.waitForResponse(r=>r.url().endsWith('/number-reservations/1'))
   await btn('取消',first).click();await verifyCount(0);await release1
   assert.equal(prompts.length,0,'clean draft asks no question')
   await btn(width<768?'＋ 新建':'＋ 新建合同').click()
   const form=modal(),title=form.getByLabel('合同名称',{exact:true})
   await title.fill('中文名称')
   for(const init of [{isComposing:true},{keyCode:229}]){
    assert.equal(await title.evaluate((el,init)=>el.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true,cancelable:true,...init})),init),true)
    assert.ok(await title.isVisible(),'IME Enter must not advance')
   }
   const amount=form.getByLabel('合同金额',{exact:true});await amount.fill('371.50')
   await form.locator('input[type=file]').first().setInputFiles({name:'example.pdf',mimeType:'application/pdf',buffer:Buffer.from('synthetic file')})
   const keep=async act=>{
    const before=prompts.length;await act();assert.equal(prompts.length,before+1);assert.match(prompts.at(-1),/未保存/)
    assert.equal(await amount.inputValue(),'371.50');assert.ok(await form.getByText('example.pdf',{exact:true}).isVisible());assert.deepEqual(releases,['1'])
   }
   await keep(()=>page.keyboard.press('Escape'))
   await keep(()=>btn('关闭',form).click())
   // A backdrop hit outside dialog's bounding box targets the native modal itself.
   await keep(()=>page.mouse.click(1,1))
   await keep(()=>btn('取消',form).click())
   // Retry after explicit renewal. No new reservation or POST merely by viewing failure.
   await btn('✓ 创建合同',form).click();await started
   const whileSaving=prompts.length;assert.ok(await btn('关闭',form).isDisabled());assert.ok(await btn('取消',form).isDisabled())
   await page.keyboard.press('Escape');assert.equal(prompts.length,whileSaving);assert.equal(await page.locator('dialog[open]').count(),1)
   resolvePending();await form.getByRole('alert').filter({hasText:'已过期'}).waitFor()
   assert.equal(posts.length,1);assert.equal(count,2)
   await btn('重新预留编号',form).click();await form.getByRole('status').filter({hasText:'FIX-3'}).waitFor()
   assert.equal(posts.length,1);assert.equal(await amount.inputValue(),'371.50')
   assert.equal(posts[0].title,'中文名称');const promptCount=prompts.length
   await btn('✓ 创建合同',form).click();await page.getByRole('dialog',{name:'新建合同',exact:true}).waitFor({state:'hidden'})
   assert.equal(prompts.length,promptCount+1,'only business confirmation, no discard on success')
   assert.deepEqual(posts.map(x=>x.numberReservationId),['2','3']);assert.deepEqual(releases,['1','2'])
   // A different, unsaved reservation is released once, even with repeated closing paths.
   const detail=page.getByRole('dialog',{name:/FIX-3 · 合同详情/})
   await btn('关闭',detail).click();await detail.waitFor({state:'hidden'})
   await btn(width<768?'＋ 新建':'＋ 新建合同').click();await modal().getByLabel('合同名称',{exact:true}).fill('放弃此单')
   const release4=page.waitForResponse(r=>r.url().endsWith('/number-reservations/4'))
   allowed=true;await page.keyboard.press('Escape');await verifyCount(0);await release4
   assert.deepEqual(releases,['1','2','4'])
   for(const [route,button,label] of [['business/employees','＋ 新建员工','姓名'],['partner-maintenance/partners','＋ 新建中间人','姓名'],['business/projects/other','＋ 新建项目','项目名称']]){
    await enter(route,button);const field=modal().getByLabel(label,{exact:true});await field.fill('档案样本');allowed=false
    const n=prompts.length;await btn('取消',modal()).click();assert.equal(prompts.length,n+1)
    assert.equal(await field.inputValue(),'档案样本');allowed=true;await btn('取消',modal()).click();await verifyCount(0)
   }
   await enter('business/projects/other','＋ 新建项目')
   const project=modal(),name=project.getByLabel('项目名称',{exact:true})
   if(width>=768){
    const customer=project.getByLabel('搜索并选择项目甲方',{exact:true})
    await customer.click()
    await project.getByRole('option',{name:'甲方样本'}).waitFor()
    for(const init of [{isComposing:true},{keyCode:229}]){
     await customer.evaluate((el,init)=>el.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true,cancelable:true,...init})),init)
     assert.equal(await customer.getAttribute('aria-expanded'),'true')
     assert.ok(await project.getByRole('option',{name:'甲方样本'}).isVisible())
    }
    await customer.press('Escape')
   }
   await name.fill('临时名称');await btn('下一步 →',project).click()
   // Revert the only edited field, leaving the date text as the sole unsaved edit.
   await name.evaluate(el=>{el.value='';el.dispatchEvent(new Event('input',{bubbles:true}))})
   const date=project.getByLabel('服务日期',{exact:true})
   await date.fill('2026-1')
   assert.equal(await date.getAttribute('aria-expanded'),'true')
   assert.equal(await date.evaluate(el=>el.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true,cancelable:true}))),false)
   allowed=false
   const beforePartial=prompts.length;await page.keyboard.press('Escape')
   assert.equal(prompts.length,beforePartial+1);assert.equal(await date.inputValue(),'2026-1')
   await date.fill('2026-12-02')
   const beforeValid=prompts.length;await btn('取消',project).click();assert.equal(prompts.length,beforeValid+1)
   await date.fill('');const beforeClear=prompts.length;await btn('取消',project).click();await verifyCount(0)
   assert.equal(prompts.length,beforeClear,'clear restores the original pristine state')
   await page.close();console.log(width+'px: draft, close paths, IME, release/renew/save and three directories passed')
  }
 }finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
