/* Built next.html, offline API fixtures only. Run after npm run build:prod, with Playwright + Chromium. */
const {chromium}=require('playwright')
const assert=require('node:assert/strict'),path=require('node:path')
const JC='fire_inspection',PD='fire_assessment',PG='fire_evaluation'
const code={ [JC]:'ZJXF202612JC001',[PD]:'ZJXF202612PD001',[PG]:'ZJXF202612PG001' }
async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--no-sandbox']})
 try{for(const width of [1280,390]){
  const page=await browser.newPage({viewport:{width,height:850},reducedMotion:'reduce'});page.setDefaultTimeout(8500)
  let p=null;const errors=[],requests=[],released=[],deliveries=[]
  page.on('pageerror',e=>errors.push(e.message))
  page.on('dialog',dialog=>dialog.accept())
  await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','fixture'))
  await page.route('**/*',async route=>{
   const req=route.request(),u=new URL(req.url())
   if(u.origin!=='http://fixture.local')return route.abort()
   if(!u.pathname.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',u.pathname)})
   const x=u.pathname.slice(9),json=v=>route.fulfill({json:v})
   if(x==='/bootstrap/status')return json({initialized:true})
   if(x==='/auth/me')return json({displayName:'测试',permissions:['workspace:read','project:read','project:write','report:read','report:write']})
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
     deliveries.push({id:deliveries.length+1,title:entry.title,report_no:entry.reportNo,service_type:entry.serviceType,registered_on:'2026-12-28'})
     p.status=deliveries.length===2?'completed':'in_progress';p.progress=deliveries.length===2?100:0;p.registered_service_total=deliveries.length;p.delivery_count=deliveries.length
     return json({id:deliveries.length})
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
   await dialog.getByRole('checkbox',{name:'消防评定'}).check()
   await dialog.getByText(code[PD],{exact:true}).waitFor()
   await dialog.getByRole('checkbox',{name:/消防评估/}).check()
   await dialog.getByText(code[PG],{exact:true}).waitFor()
   await dialog.getByRole('checkbox',{name:/消防评估/}).uncheck()
   await page.waitForFunction(()=>!document.querySelector('fieldset.tech-services')?.innerText.includes('ZJXF202612PG001'))
   await dialog.getByLabel('项目名称',{exact:true}).fill('综合技术服务测试')
   await dialog.getByLabel('项目面积（㎡）',{exact:true}).fill('987.60')
   await dialog.getByRole('button',{name:/下一步/}).click()
   await dialog.getByRole('button',{name:/创建项目/}).filter({visible:true}).last().click()
   await page.waitForFunction(()=>document.querySelector('.mp-form .tech-services')?.innerText.includes('ZJXF202612PD001'))
   assert.equal(requests.length,1);assert.deepEqual(requests[0].serviceTypes,[JC,PD])
   assert.deepEqual(requests[0].numberReservationIds,{[JC]:'r-'+JC,[PD]:'r-'+PD})
   assert.equal(Number(requests[0].areaSqm),987.6);assert.deepEqual(released,['r-'+PG])
   await button('交付登记').click()
   for(const [idx,type] of [JC,PD].entries()){
    await button('＋ 新增登记').click()
    const f=page.locator('.delivery-form');assert.equal(await f.getByLabel('交付服务').inputValue(),type)
    assert.equal(await f.getByLabel('报告编号').inputValue(),code[type])
    await f.getByLabel('报告名称 / 版本').fill('服务报告 '+idx)
    await button('保存登记',f).click()
    await page.getByText(new RegExp('已交付 '+(idx+1)+' / 2 项服务')).waitFor()
   }
   assert.deepEqual(deliveries.map(d=>d.service_type),[JC,PD]);assert.deepEqual(errors,[])
   console.log(width+'px: one shared project, per-type reservation release, submit and two separate deliveries passed')
  }catch(e){console.error(width,errors,(await page.locator('body').innerText()).slice(-1500));throw e}
  finally{await page.close()}
 }}finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
