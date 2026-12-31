// Run against a Vite build with Playwright. All business data stays in memory.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const path=require('node:path')
const dist=process.env.DIST_DIR||path.join(__dirname,'../dist')

async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH})
 const page=await browser.newPage({viewport:{width:1500,height:950},reducedMotion:'reduce'})
 page.setDefaultTimeout(6000)
 const errors=[]
 page.on('pageerror',e=>errors.push(e.message))
 await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','fixture'))
 const button=(name,root=page)=>root.getByRole('button',{name,exact:true})
 const dialog=name=>page.getByRole('dialog',{name,exact:true})
 try{
  const permissions=['contract:read','contract:write','maintenance:read','maintenance:write','project:read','project:write']
  const contract={id:7,contract_no:'WB-7',title:'首年合同'}
  const project={id:1,name:'南湖维保',project_no:'P1',service_type:'maintenance',contracts:[]}
  const state={contractHistory:project.contracts,visits:[]}
  let link,renewal,visit
  await page.route('**/*',async route=>{
   const req=route.request(),url=new URL(req.url())
   if(url.origin!=='http://fixture.local')return route.abort()
   if(!url.pathname.startsWith('/next-api/'))return route.fulfill({path:path.join(dist,url.pathname)})
   const p=url.pathname.slice(9),method=req.method()
   const json=value=>route.fulfill({json:value})
   const list=items=>json({items,total:items.length,page:1,pageSize:20})
   if(p==='/bootstrap/status')return json({initialized:true})
   if(p==='/auth/me')return json({displayName:'测试',permissions})
   if(p==='/maintenance/projects/page')return list([project])
   if(p==='/maintenance/projects/1')return json(project)
   if(p==='/maintenance/projects/1/cards')return json({contractId:state.current_contract_id,cards:[],materials:[]})
   if(p==='/business/projects/1/maintenance'){
    if(method==='PUT')state.honeybee_contract_uploaded=req.postDataJSON().honeybeeContractUploaded
    return json(state)
   }
   if(p==='/business/contracts')return json([contract])
   if(p==='/business/contracts/7/projects'&&method==='POST'){
    link=req.postDataJSON()
    project.contracts.push(contract)
    state.current_contract_id=7
    return json({})
   }
   if(p==='/business/number-reservations'&&method==='POST'){
    assert.deepEqual(req.postDataJSON(),{serviceType:'maintenance',purpose:'maintenance_renewal'})
    return json({id:'r8',number:'WB-8'})
   }
   if(p==='/business/projects/1/maintenance-renewals'&&method==='POST'){
    renewal=req.postDataJSON()
    const row={id:8,title:renewal.title,contract_no:'WB-8'}
    project.contracts.push(row)
    return json(row)
   }
   if(p==='/business/projects/1/maintenance-visits'&&method==='POST'){
    visit=req.postDataJSON()
    state.visits.push({id:9,notes:visit.notes,visit_date:visit.visitDate})
    return json(state.visits[0])
   }
   return json([])
  })
  await page.goto('http://fixture.local/next.html#/business/projects/maintenance/1')
  const card=page.locator('.mp-context')
  await card.getByText(/未关联合同/).waitFor()
  assert.equal(await card.evaluate(el=>getComputedStyle(el).position),'sticky')
  assert.equal(await page.locator('.mp-workspace').evaluate(el=>getComputedStyle(el).gridTemplateColumns.split(' ').length),2)
  const toggle=card.getByRole('switch',{name:'合同已上传小蜜蜂'})
  await toggle.click()
  await card.locator('[role=switch][aria-checked=true]').waitFor()
  assert.equal(state.honeybee_contract_uploaded,true)
  await button('关联',card).click()
  await page.getByLabel('搜索维保合同').fill('WB-7')
  await page.getByRole('option',{name:/WB-7/}).click()
  await button('确认关联').click()
  await card.getByText(/WB-7/).waitFor()
  assert.deepEqual(link,{projectId:1,relationType:'service'})
  for(const [name,id] of [['附带资料','materials'],['项目资料与合同','details'],['本期维保卡','cards'],['年度续签与出勤','ops']]){
   const tab=page.getByRole('tab',{name:new RegExp(name)})
   await tab.click()
   assert.equal(await tab.getAttribute('aria-selected'),'true')
   if(id!=='ops')await page.locator('#mp-section-'+id).waitFor()
   assert.ok(await card.isVisible())
  }
  await button('＋ 发起年度续签合同').click()
  const form=dialog('新建续签合同')
  await form.getByLabel('合同名称').fill('南湖次年续签')
  await form.getByLabel('合同金额（元）').fill('2300')
  await button('✓ 创建续签合同',form).click()
  await form.waitFor({state:'hidden'})
  await page.locator('.mp-main').getByText(/南湖次年续签/).first().waitFor()
  assert.equal(renewal.numberReservationId,'r8')
  assert.equal(Number(renewal.amount),2300)
  await button('＋ 登记维护出勤').click()
  const attendance=dialog('登记维护出勤')
  await attendance.locator('textarea').fill('复核消火栓')
  await button('✓ 登记维护出勤',attendance).click()
  await attendance.waitFor({state:'hidden'})
  await page.getByText('复核消火栓',{exact:true}).waitFor()
  assert.match(visit.visitDate,/^\d{4}-\d{2}-\d{2}$/)
  await page.getByRole('heading',{name:'现场维护与出勤记录（1 条）'}).waitFor()
  assert.deepEqual(errors,[])
  console.log(path.basename(__filename),'passed')
 }catch(e){
  console.error(errors,(await page.locator('body').innerText()).slice(-400))
  throw e
 }finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
