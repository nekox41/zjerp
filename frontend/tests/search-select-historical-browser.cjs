// Verify old references in a real repair editor remain independently removable.
const {chromium}=require('playwright'),assert=require('node:assert/strict'),path=require('node:path')
async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--no-sandbox']})
 try{
 for(const width of [1280,390]){
  const page=await browser.newPage({viewport:{width,height:850},reducedMotion:'reduce'})
  page.setDefaultTimeout(10000)
  const denied=[],writes=[]
  const active={id:1,full_name:'在职员工',status:'active'},old={id:2,full_name:'离职员工',status:'inactive'}
  await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','fixture'))
  await page.route('**/*',async route=>{
    const u=new URL(route.request().url()),p=u.pathname,json=value=>route.fulfill({json:value})
    if(u.origin!=='http://fixture.local')return route.abort()
    if(!p.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',p)})
    if(p.endsWith('/bootstrap/status'))return json({initialized:true})
    if(p.endsWith('/auth/me'))return json({displayName:'测试',permissions:['customer:read','employee:read','project:read','repair:read','repair:write','report:template:write','file:upload']})
    if(p.endsWith('/customers/page'))return json({items:[{id:1,name:'甲方一',status:'active'}],total:1,page:1,pageSize:20})
    if(p.endsWith('/business/customers/1'))return json({id:1,name:'测试甲方',contacts:[],contracts:[]})
    if(p.endsWith('/business/employees'))return json([active,old])
    if(p.endsWith('/business/employees/page'))return json({items:[active,old],total:2,page:1,pageSize:50})
    if(p.endsWith('/business/employees/3')){denied.push(3);return route.fulfill({status:403,json:{detail:'无权查看该档案'}})}
    if(p.endsWith('/business/employees/2'))return json(old)
    if(p.endsWith('/repairs/5')){
     if(route.request().method()==='PUT'){writes.push(route.request().postDataJSON());return json({id:5})}
     return json({id:5,project_id:201,repair_date:'2026-12-01',title:'历史维修',description:'内容',employeeIds:[1,2,3]})
    }
    if(p.endsWith('/history/repairs'))return json({rows:[{id:5,title:'历史维修',project_id:201}],hasMore:false})
    if(p.endsWith('/history/projects'))return json({rows:[{id:201,project_no:'P201',name:'项目201'}],hasMore:false})
    return json([])
  })
  const btn=(name,root=page)=>root.getByRole('button',{name,exact:true})
  await page.goto('http://fixture.local/next.html#/business/customers')
  await btn('查看档案',page.locator(width<768?'.m-card:visible':'tbody tr:visible').filter({hasText:'甲方一'})).click()
  await btn('维修记录').click()
  await btn('编辑维修').click()
  const dlg=page.locator('dialog[open]').last()
  await btn('下一步 →',dlg).click()
  const trigger=dlg.getByRole('combobox',{name:'选择员工',exact:true})
  await trigger.waitFor();assert.match(await trigger.inputValue(),/在职员工.*离职员工.*#3/)
  await trigger.focus()
  if(width<768)await trigger.press('Enter')
  const search=width<768?page.getByRole('combobox',{name:'选择员工搜索框'}):trigger
  const inactive=page.getByRole('option',{name:/离职员工/}),unknown=page.getByRole('option',{name:/#3（资料暂不可查）/})
  await inactive.waitFor();await unknown.waitFor()
  assert.equal(await inactive.getAttribute('aria-selected'),'true')
  assert.equal(await unknown.getAttribute('aria-selected'),'true')
  await search.press('ArrowDown');await inactive.click();await inactive.waitFor({state:'detached'})
  assert.equal(await search.getAttribute('aria-activedescendant'),null)
  await unknown.click();await unknown.waitFor({state:'detached'})
  const checked=page.waitForResponse(r=>r.url().endsWith('/business/employees/2'))
  await search.fill('#2');await (await checked).finished()
  await page.evaluate(()=>new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r))))
  assert.equal(await inactive.count(),0)
  await search.press('Escape')
  assert.match(await trigger.inputValue(),/在职员工/)
  assert.doesNotMatch(await trigger.inputValue(),/离职员工|#3/)
  assert.ok(denied.includes(3))
  const saved=page.waitForResponse(r=>r.url().endsWith('/repairs/5')&&r.request().method()==='PUT')
  await btn('✓ 保存',dlg).click();await saved
  assert.equal(writes.length,1);assert.deepEqual(writes[0].employeeIds,[1])
  console.log(width,'historical selected IDs individually removable, denied reference not reselectable')
  await page.goto('http://fixture.local/next.html#/inspection-templates')
  await page.getByRole('button',{name:/上传报告模板/}).click()
  const free=page.getByRole('combobox',{name:'消防系统',exact:true})
  await free.focus()
  if(width<768){
    await free.press('Enter')
    const entry=page.getByRole('combobox',{name:'消防系统搜索框',exact:true})
    await entry.fill('自定义消防系统');await entry.press('Enter')
  }else{
    await free.fill('自定义消防系统');await free.press('Enter')
  }
  assert.equal(await free.inputValue(),'自定义消防系统')
  console.log(width,'free-text custom value preserved')
  await page.close()
 }
 }finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exit(1)})
