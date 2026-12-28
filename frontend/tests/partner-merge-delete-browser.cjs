// Build frontend first; run with Playwright + Chromium like the other browser fixtures.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const path=require('node:path')

async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--no-sandbox']})
 try{
  for(const [width,writer] of [[1150,true],[375,true],[375,false]]){
   const page=await browser.newPage({viewport:{width,height:820},reducedMotion:'reduce'})
   const rows=[{id:1,name:'来源甲'},{id:2,name:'保留乙'},{id:3,name:'无关联'},...Array.from({length:506},(_,i)=>({id:i+10,name:'同名',region:'地区'}))]
   let conflict=true,writes=[],releaseLate,markLate,lateSent=false
   const lateGate=new Promise(resolve=>releaseLate=resolve)
   const lateRequested=new Promise(resolve=>markLate=resolve)
   let releaseBroad,markBroad,broadDelayed=false
   const broadGate=new Promise(resolve=>releaseBroad=resolve)
   const broadRequested=new Promise(resolve=>markBroad=resolve)
   await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','fixture'))
   await page.route('**/*',async route=>{
    const req=route.request(),url=new URL(req.url()),p=url.pathname
    if(url.origin!=='http://fixture.local')return route.abort()
    if(!p.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',p)})
    const json=value=>route.fulfill({json:value})
    if(p.endsWith('/bootstrap/status'))return json({initialized:true})
    if(p.endsWith('/auth/me'))return json({displayName:'测试',permissions:writer?['partner:read','partner:write','project:write','contract:write']:['partner:read']})
    const suffix=p.split('/business/partners')[1]
    if(suffix===''||suffix==='/page'){const q=url.searchParams.get('q')||''
     if(q==='同名'&&!broadDelayed){broadDelayed=true;markBroad();await broadGate}
     const matched=rows.filter(x=>q.startsWith('#')?'#'+x.id===q:x.name.includes(q));
     if(suffix==='')return json(matched.slice(0,500));
     const pageSize=+url.searchParams.get('pageSize'),page=+url.searchParams.get('page');return json({items:matched.slice((page-1)*pageSize,page*pageSize),pageSize,page,total:matched.length})}
    if(req.method()==='GET'&&suffix==='/2'&&writer&&!lateSent){lateSent=true;markLate();await lateGate}
    if(req.method()==='GET'&&suffix)return json({...rows.find(x=>x.id===Number(suffix.slice(1))),contracts:[],projectCount:suffix==='/1'?1:0})
    if(suffix==='/1/merge'&&req.method()==='POST'){
     assert.deepEqual(req.postDataJSON(),{targetId:515});writes.push('merge')
     if(conflict){conflict=false;return route.fulfill({status:409,json:{detail:'共同合同 C2，本次未作更改。'}})}
     rows.shift();return json({targetId:515,movedContracts:0,movedProjects:1})
    }
    if(suffix==='/3'&&req.method()==='DELETE'){writes.push('delete');rows.splice(rows.findIndex(x=>x.id===3),1);return json({deleted:true})}
    return json([])
   })
   const btn=(name,root=page)=>root.getByRole('button',{name,exact:true})
   const active=()=>page.locator('dialog[open]').last()
   await page.goto('http://fixture.local/next.html#/partner-maintenance/partners')
   async function details(name){
    const scope=width<768?'.m-card:visible':'tbody tr:visible'
    await btn('查看详情',page.locator(scope).filter({hasText:name})).click()
   }
   await page.getByText('共 509 人',{exact:false}).waitFor()
   const query=page.getByLabel('搜索中间人')
   const search=async value=>{await query.fill(value);const done=page.waitForResponse(r=>new URL(r.url()).searchParams.get('q')===value);await btn('搜索').click();await (await done).finished()}
   // An older broad search is delayed while Enter submits a newer explicit ID.
   await query.fill('同名');await btn('搜索').click();await broadRequested
   assert.ok(await btn('搜索').isDisabled())
   await query.fill('#515')
   const precise=page.waitForResponse(r=>new URL(r.url()).searchParams.get('q')==='#515')
   await query.press('Enter');await (await precise).finished()
   const directory=page.locator(width<768?'.m-card:visible':'tbody tr:visible')
   await directory.getByText('#515',{exact:true}).waitFor()
   assert.equal(await directory.count(),1)
   const broad=page.waitForResponse(r=>new URL(r.url()).searchParams.get('q')==='同名')
   releaseBroad();await (await broad).finished()
   await page.evaluate(()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve))))
   assert.equal(await directory.count(),1)
   assert.ok(await directory.getByText('#515',{exact:true}).isVisible())
   assert.ok(await btn('搜索').isEnabled())
   await search('')
   if(writer){await details('保留乙');await lateRequested}
   await details('来源甲')
   if(!writer){assert.equal(await btn('合并到其他档案').count(),0);assert.equal(await btn('删除档案').count(),0);await page.close();continue}
   await btn('删除档案',active()).click()
   assert.ok(await btn('确认删除',active()).isDisabled())
   await btn('取消',active()).click()
   await btn('合并到其他档案',active()).click()
   assert.ok(await btn('确认合并',active()).isDisabled())
   // Reply to the old detail request only after the new confirmation opens.
   assert.ok(lateSent);const late=page.waitForResponse(r=>r.url().endsWith('/business/partners/2'));releaseLate();await late;
   await (await late).finished();
   assert.ok(await active().getByText('来源甲（#1）',{exact:true}).isVisible())
   await active().getByText('每次最多查询 500 条',{exact:false}).waitFor()
   await active().getByLabel('查找保留档案').fill('同名')
   await btn('查找目标',active()).click()
   await active().locator('option[value="509"]').waitFor({state:'attached'})
   assert.equal(await active().locator('option[value="515"]').count(),0)
   await active().getByLabel('查找保留档案').fill('#1')
   await btn('查找目标',active()).click()
   await active().getByText('没有匹配的其他档案，可以换个关键词查找。',{exact:true}).waitFor()
   assert.ok(await btn('确认合并',active()).isDisabled())
   await active().getByLabel('查找保留档案').fill('#515')
   await btn('查找目标',active()).click()
   await active().getByLabel('要保留的中间人').selectOption('515')
   await btn('确认合并',active()).click()
   await active().getByRole('alert').filter({hasText:'共同合同 C2'}).waitFor()
   await btn('确认合并',active()).click()
   await page.getByRole('status').filter({hasText:'转移 0 份合同、1 个项目'}).waitFor()
   await details('无关联')
   await btn('删除档案',active()).click()
   await btn('取消',active()).click()
   assert.deepEqual(writes,['merge','merge'])
   await btn('删除档案',active()).click()
   await btn('确认删除',active()).click()
   await page.getByRole('status').filter({hasText:'已删除「无关联」'}).waitFor()
   assert.deepEqual(writes,['merge','merge','delete'])
   await page.close()
  }
  console.log('Partner merge/delete desktop, mobile and read-only fixtures passed')
 }finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
