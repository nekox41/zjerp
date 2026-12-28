// ERP Next actual contract form, synthetic API only.
const {chromium}=require('playwright'),assert=require('node:assert/strict'),path=require('node:path')
async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--no-sandbox']})
 try{
 for(const width of [1280,390,320]){
  const page=await browser.newPage({viewport:{width,height:820},reducedMotion:'reduce'})
  page.setDefaultTimeout(9000)
  let release,slow=false,failed=false
  const errors=[];page.on('pageerror',e=>errors.push(e.message))
  await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','fixture'))
  await page.route('**/*',async route=>{
   const u=new URL(route.request().url()),p=u.pathname,json=v=>route.fulfill({json:v})
   if(u.origin!=='http://fixture.local')return route.abort()
   if(!p.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',p)})
   if(p.endsWith('/bootstrap/status'))return json({initialized:true})
   if(p.endsWith('/auth/me'))return json({displayName:'测试',permissions:['workspace:read','contract:read','contract:write','customer:read','customer:write','project:read']})
   if(p.endsWith('/business/contracts/page'))return json({items:[],total:0,page:1,pageSize:20})
   if(p.endsWith('/number-reservations'))return json({id:'fixture',number:'ZJWB01',serviceType:'maintenance'})
   if(p.endsWith('/business/customers/page')){
    const q=u.searchParams.get('q')||'',n=+u.searchParams.get('page'),s=+u.searchParams.get('pageSize')
    if(q==='慢'){slow=true;await new Promise(r=>release=r)}
    if(q==='故障'&&!failed){failed=true;return route.fulfill({status:503,json:{detail:'测试故障'}})}
    const total=q?2:501
    return json({total,page:n,pageSize:s,items:Array.from({length:Math.min(s,Math.max(0,total-(n-1)*s))},(_,i)=>({id:(n-1)*s+i+1,name:q||'同名甲方',status:'active'}))})
   }
   if(p.endsWith('/business/customers/501'))return json({id:501,name:'远端甲方',status:'active'})
   return json([])
  })
  await page.goto('http://fixture.local/next.html#/business/contracts')
  const btn=(name,root=page)=>root.getByRole('button',{name,exact:true})
  await page.getByRole('button',{name:/新建合同|^＋ 新建$/}).filter({visible:true}).first().click()
  const trigger=page.getByRole('combobox',{name:'搜索并选择甲方',exact:true})
  await trigger.focus();assert.equal(await trigger.evaluate(e=>e===document.activeElement),true)
  if(width<768)await trigger.press('Enter')
  const search=width<768?page.getByRole('combobox',{name:'搜索并选择甲方搜索框'}):trigger
  await page.getByRole('option',{name:'同名甲方 #50',exact:true}).waitFor()
  await page.getByRole('button',{name:'加载更多',exact:true}).click()
  await page.getByRole('option',{name:'同名甲方 #100',exact:true}).waitFor()
  await search.fill('慢')
  await page.waitForFunction(()=>true)
  for(let i=0;i<40&&!slow;i++)await new Promise(r=>setTimeout(r,25))
  assert.ok(slow)
  await search.fill('#501');const opt=page.getByRole('option',{name:'远端甲方 #501'})
  await opt.waitFor();release()
  await search.press('ArrowDown')
  assert.equal(await search.getAttribute('aria-activedescendant'),await opt.getAttribute('id'))
  // IME confirmation does not select or close this picker.
  await search.dispatchEvent('keydown',{key:'Enter',isComposing:true,keyCode:229,bubbles:true,cancelable:true})
  assert.ok(await opt.isVisible())
  await search.press('Enter');assert.equal(await trigger.inputValue(),'远端甲方 #501')
  assert.ok(await trigger.evaluate(e=>e===document.activeElement))
  if(width<768)await trigger.press('Space');else await trigger.click()
  await search.fill('故障');await page.getByText('测试故障',{exact:false}).waitFor()
  assert.equal(await page.getByText('没有匹配的结果',{exact:true}).count(),0)
  await search.press('Enter');await page.getByRole('option',{name:'故障 #1'}).waitFor()
  await search.press('Escape');assert.equal(await trigger.inputValue(),'远端甲方 #501');assert.ok(await trigger.evaluate(e=>e===document.activeElement))
  assert.ok(await page.locator('dialog[open]').count()>=1)
  await page.getByRole('button',{name:'清除选择'}).click()
  assert.equal(await trigger.inputValue(),'')
  assert.deepEqual(errors,[]);console.log(width,'OK');await page.close()
 }
 }finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exit(1)})
