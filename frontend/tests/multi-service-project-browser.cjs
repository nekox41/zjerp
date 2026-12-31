/* Built next.html, offline API fixtures only. Run after npm run build:prod, with Playwright + Chromium. */
const {chromium}=require('playwright')
const assert=require('node:assert/strict'),path=require('node:path')
const DIST_DIR=process.env.DIST_DIR || path.join(__dirname,'../dist')
const JC='fire_inspection',PD='fire_assessment',PG='fire_evaluation'
const code={ [JC]:'ZJXF202612JC001',[PD]:'ZJXF202612PD001',[PG]:'ZJXF202612PG001' }
async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--no-sandbox']})
 try{for(const width of [1280,390]){
  const page=await browser.newPage({viewport:{width,height:850},reducedMotion:'reduce'});page.setDefaultTimeout(8500)
  const customer={id:8,name:'本甲方',status:'active'}
  const options=[
    {id:1,contract_no:'C1',title:'单检测',customer_id:8,service_type:JC,service_types:JC},
    {id:2,contract_no:'C2',title:'他方综合',customer_id:9,service_type:'comprehensive',service_types:[JC,PD].join(',')},
    {id:3,contract_no:'C3',title:'本方综合',customer_id:8,service_type:'comprehensive',service_types:[JC,PD].join(',')},
    {id:4,contract_no:'C4',title:'未寄回',customer_id:8,service_type:'comprehensive',service_types:[JC,PD].join(','),blank_batch:'blank'},
    {id:5,contract_no:'C5',title:'注销',customer_id:8,service_type:'comprehensive',service_types:[JC,PD].join(','),cancelled_at:'2026-12-01'}
  ]
  let p=null;const errors=[],requests=[],released=[],deliveries=[],entries=[]
  page.on('pageerror',e=>errors.push(e.message))
  page.on('dialog',dialog=>dialog.accept())
  await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','fixture'))
  await page.route('**/*',async route=>{
   const req=route.request(),u=new URL(req.url())
   if(u.origin!=='http://fixture.local')return route.abort()
   if(!u.pathname.startsWith('/next-api/'))return route.fulfill({path:path.join(DIST_DIR,u.pathname)})
   const x=u.pathname.slice(9),json=v=>route.fulfill({json:v})
   if(x==='/bootstrap/status')return json({initialized:true})
   if(x==='/auth/me')return json({displayName:'测试',permissions:['workspace:read','project:read','project:write','customer:read','contract:read','report:read','report:write']})
   if(x==='/business/customers')return json([customer])
   if(x==='/business/customers/page')return json({items:[customer],total:1,page:1,pageSize:50})
   if(x==='/business/contracts')return json(options)
   if(x==='/business/contracts/page')return json({items:options,total:options.length,page:1,pageSize:50})
   if(/^\/business\/contracts\/\d+$/.test(x)){
    const row=options.find(c=>String(c.id)===x.split('/').pop())
    return json({...row,serviceTypes:row.service_types.split(','),service_types:null})
   }
   if(x==='/business/number-reservations'){const b=req.postDataJSON();return json({id:'r-'+b.serviceType,number:code[b.serviceType],serviceType:b.serviceType})}
   if(x.startsWith('/business/number-reservations/')){released.push(x.split('/').pop());return json({released:true})}
   if(x==='/business/projects'&&req.method()==='POST'){
    const b=req.postDataJSON();requests.push(b)
    p={id:41,name:b.name,area_sqm:b.areaSqm,service_type:JC,project_no:code[JC],status:'planned',service_types:b.serviceTypes.join(','),
       serviceNumbers:b.serviceTypes.map(t=>({service_type:t,project_no:code[t]})),contracts:[],logs:[]}
    p.service_number_json=JSON.stringify(p.serviceNumbers);p.service_total=b.serviceTypes.length;p.registered_service_total=0;p.delivery_count=0
    return json(p)
   }
   if(x==='/business/projects')return json(p?[p]:[])
   if(x==='/business/projects/page')return json({items:p?[p]:[],total:p?1:0,page:1,pageSize:Number(u.searchParams.get('pageSize')||20)})
   if(x==='/business/projects/41')return json(p)
   if(x==='/business/projects/41/deliveries'){
    if(req.method()==='POST'){
     const entry=JSON.parse(req.postDataBuffer().toString().split('application/json\r\n\r\n')[1].split('\r\n--')[0])
     entries.push(entry)
     const ids=entry.serviceTypes.map(type=>{
      const id=deliveries.length+1
      deliveries.push({id,title:entry.title,report_no:entry.reportNos[type],service_type:type,registered_on:'2026-12-28',photos:[]})
      return id
     })
     p.registered_service_total=new Set(deliveries.map(d=>d.service_type)).size
     p.delivery_count=deliveries.length
     p.status=p.registered_service_total===p.service_total?'completed':'in_progress'
     p.progress=p.status==='completed'?100:0
     return json({id:ids[0],ids})
    }
    return json(deliveries)
   }
   return json([])
  })
  const button=(name,scope=page)=>scope.getByRole('button',{name,exact:true}).filter({visible:true}).first()
  try{
   await page.goto('http://fixture.local/next.html#/business/projects/other')
   const create=()=>button(width>768?'＋ 新建项目':'＋ 新建').click()
   await create()
   let dialog=page.locator('dialog[open]').last()
   async function picker(label){
    const trigger=dialog.getByRole('combobox',{name:label,exact:true})
    await trigger.click()
    return width>768?trigger:page.getByRole('combobox',{name:label+'搜索框'})
   }
   await picker('搜索并选择项目甲方');await page.getByRole('option',{name:'本甲方 #8'}).click()
   await picker('选择合同');await page.getByRole('option',{name:'C1 · 单检测 #1'}).click()
   assert.match(await dialog.getByRole('combobox',{name:'选择合同',exact:true}).inputValue(),/C1/)
   await dialog.getByRole('checkbox',{name:'消防评定'}).check()
   await dialog.getByText(code[PD],{exact:true}).waitFor()
   await page.waitForFunction(()=>document.querySelector('[aria-label="选择合同"]')?.value==='')

   await dialog.getByRole('checkbox',{name:/消防评估/}).check()
   await dialog.getByText(code[PG],{exact:true}).waitFor()
   await dialog.getByRole('checkbox',{name:/消防评估/}).uncheck()
   await page.waitForFunction(()=>!document.querySelector('fieldset.tech-services')?.innerText.includes('ZJXF202612PG001'))
   let contractSearch=await picker('选择合同')
   await page.getByRole('option',{name:'C3 · 本方综合 #3'}).waitFor()
   for(const name of [/C1 ·/,/C2 ·/,/C4 ·/,/C5 ·/])assert.equal(await page.getByRole('option',{name}).count(),0)
   const denied=page.waitForResponse(r=>r.url().endsWith('/business/contracts/2'))
   await contractSearch.fill('#2');await (await denied).finished()
   await page.getByText('没有匹配的档案编号',{exact:true}).waitFor()
   await contractSearch.fill('#3');await page.getByRole('option',{name:'C3 · 本方综合 #3'}).click()
   assert.match(await dialog.getByRole('combobox',{name:'选择合同',exact:true}).inputValue(),/C3/)
   await dialog.getByLabel('项目名称',{exact:true}).fill('综合技术服务测试')
   await dialog.getByLabel('项目面积（㎡）',{exact:true}).fill('987.60')
   await dialog.getByRole('button',{name:/下一步/}).click()
   await dialog.getByRole('button',{name:/创建项目/}).filter({visible:true}).last().click()
   await page.waitForFunction(()=>document.querySelector('.mp-form .tech-services')?.innerText.includes('ZJXF202612PD001'))
   assert.equal(requests.length,1);assert.deepEqual(requests[0].serviceTypes,[JC,PD])
   assert.deepEqual(requests[0].numberReservationIds,{[JC]:'r-'+JC,[PD]:'r-'+PD})
   assert.equal(String(requests[0].contractId),'3');assert.equal(String(requests[0].customerId),'8');assert.equal(Number(requests[0].areaSqm),987.6);assert.deepEqual(released,['r-'+PG])
   await button('交付登记').click()
   const f=page.locator('.delivery-form')
   const group=f.getByRole('group',{name:'交付服务（可多选，至少选 1 项）',exact:true})
   const inspection=group.getByRole('checkbox',{name:/消防检测/})
   const assessment=group.getByRole('checkbox',{name:/消防评定/})
   async function checkReports(){
    assert.equal(await f.getByLabel('消防检测 报告编号',{exact:true}).inputValue(),code[JC])
    assert.equal(await f.getByLabel('消防评定 报告编号',{exact:true}).inputValue(),code[PD])
   }
   await button('＋ 新增登记').click()
   await group.waitFor()
   assert.equal(await group.getByRole('checkbox',{checked:true,name:/待登记/}).count(),2)
   await checkReports()
   await assessment.uncheck()
   assert.ok(await inspection.isDisabled())
   assert.equal(await f.getByLabel(/报告编号/).count(),1)
   assert.equal(await f.getByLabel('报告编号',{exact:true}).inputValue(),code[JC])
   await f.getByLabel('报告名称 / 版本').fill('检测报告')
   await button('保存登记',f).click()
   await page.getByText(/已交付 1 \/ 2 项服务/).waitFor()
   assert.deepEqual(entries[0].serviceTypes,[JC])
   assert.deepEqual(entries[0].reportNos,{[JC]:code[JC]})

   await button('＋ 新增登记').click()
   assert.equal(await inspection.isChecked(),false)
   assert.ok(await assessment.isChecked())
   assert.equal(await f.getByLabel('报告编号',{exact:true}).inputValue(),code[PD])
   await inspection.check()
   await checkReports()
   await f.getByLabel('报告名称 / 版本').fill('检测与评定合并报告')
   await button('保存登记',f).click()
   await page.getByText(/已交付 2 \/ 2 项服务/).waitFor()
   assert.equal(entries.length,2)
   assert.deepEqual([...entries[1].serviceTypes].sort(),[JC,PD].sort())
   assert.deepEqual(entries[1].reportNos,{[JC]:code[JC],[PD]:code[PD]})
   assert.equal(p.delivery_count,3)
   assert.equal(p.status,'completed')
   assert.deepEqual(errors,[])
   console.log(width+'px: shared project, reservation release, single and combined deliveries passed')
  }catch(e){console.error(width,errors,(await page.locator('body').innerText()).slice(-1500));throw e}
  finally{await page.close()}
 }}finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
