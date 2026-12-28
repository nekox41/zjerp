// Browser regression for the real ERP Next entry. The API fixture is synthetic.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const path=require('node:path')
const dirs=[
 ['customers','business/customers','甲方列表分页'],
 ['employees','business/employees','员工列表分页'],
 ['partners','partner-maintenance/partners','中间人列表分页'],
 ['contracts','business/contracts','合同列表分页'],
 ['projects','business/projects/other','技术服务项目分页']
]
async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--no-sandbox']})
 try{
 for(const [entity,location,label] of dirs){
  const page=await browser.newPage({viewport:{width:1280,height:860},reducedMotion:'reduce'})
  page.setDefaultTimeout(9000)
  const errors=[];page.on('pageerror',e=>errors.push(e.message))
  const pending=new Map()
  let fail=false,hasRetried=false
  await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','fixture'))
  await page.route('**/*',async route=>{
   const u=new URL(route.request().url()),p=u.pathname
   if(u.origin!=='http://fixture.local')return route.abort()
   if(!p.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',p)})
   const json=value=>route.fulfill({json:value})
   if(p.endsWith('/bootstrap/status'))return json({initialized:true})
   if(p.endsWith('/auth/me'))return json({displayName:'测试',permissions:['workspace:read','customer:read','partner:read','employee:read','project:read','contract:read']})
   if(p.endsWith('/business/'+entity+'/page')){
     const q=u.searchParams.get('q')||'',n=+u.searchParams.get('page'),s=+u.searchParams.get('pageSize')
     if(['慢A','慢B'].includes(q))await new Promise(resolve=>pending.set(q,resolve))
     if(q==='故障'&&fail){fail=false;return route.fulfill({status:503,json:{detail:'synthetic outage'}})}
     if(q==='故障')hasRetried=true
     const total=q==='空'?0:q?1:501
     const items=Array.from({length:Math.max(0,Math.min(total-(n-1)*s,s))},(_,i)=>{
       const id=total-(n-1)*s-i,name=(q||'业务样本')+'行'+id
       return {id,name,full_name:name,title:name,project_no:'P'+id,contract_no:'C'+id,status:'active',service_type:'fire_inspection',employee_type:'operator'}
     })
     return json({items,total,page:n,pageSize:s})
   }
   if(entity==='contracts'&&p.endsWith('/business/customers'))return route.fulfill({status:503,json:{detail:'候选离线'}})
   return json([])
  })
  await page.goto('http://fixture.local/next.html#/'+location)
  const nav=page.getByRole('navigation',{name:label}),btn=(name,scope=page)=>scope.getByRole('button',{name,exact:true})
  await nav.getByText('第 1–20 条，共 501 条',{exact:true}).waitFor()
  if(entity==='contracts')await page.getByText('关联候选加载失败',{exact:false}).waitFor()
  await btn('26',nav).click()
  await nav.getByText('第 501–501 条，共 501 条',{exact:true}).waitFor()
  await page.locator('tbody tr:visible').filter({hasText:'业务样本行1'}).first().waitFor()
  for(const size of ['50','100']){
   await nav.getByLabel('每页显示条数').selectOption(size)
   await nav.getByText('第 1–'+size+' 条，共 501 条',{exact:true}).waitFor()
  }
  const input=page.getByRole('textbox',{name:/搜索/}).first(),submit=async value=>{await input.fill(value);await input.press('Enter')}
  for(const key of ['慢A','慢B']){
   const req=page.waitForRequest(r=>new URL(r.url()).searchParams.get('q')===key)
   await submit(key);await req
  }
  await submit('最终');await page.locator('tbody tr:visible').filter({hasText:'最终行1'}).first().waitFor()
  for(const key of ['慢B','慢A']){
   const done=page.waitForResponse(r=>new URL(r.url()).searchParams.get('q')===key)
   pending.get(key)();await (await done).finished()
  }
  await page.evaluate(()=>new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r))))
  assert.equal(await page.locator('tbody tr:visible').filter({hasText:'最终行1'}).count(),1)
  fail=true;await submit('故障');await page.getByText('列表加载失败',{exact:true}).filter({visible:true}).first().waitFor()
  assert.equal(await page.locator('tbody tr:visible').count(),0)
  await btn('重试').filter({visible:true}).first().click();await page.locator('tbody tr:visible').filter({hasText:'故障行1'}).first().waitFor();assert.ok(hasRetried)
  await submit('空');await btn('清除筛选').filter({visible:true}).first().click();await nav.getByText('第 1–100 条，共 501 条',{exact:true}).waitFor()
  assert.deepEqual(errors,[]);console.log(entity,'OK');await page.close()
 }
 }finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exit(1)})
