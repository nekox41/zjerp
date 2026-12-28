// Actual ERP Next build; synthetic data only.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const path=require('node:path')
const fs=require('node:fs')
const widths=[1440,1280,1024,768,390,320]
const imageDir=process.env.ARCHIVE_SCREENSHOTS
const routes=[
 ['employees','business/employees','搜索员工','员工列表','查看详情','employee:write','＋ 新建员工'],
 ['partners','partner-maintenance/partners','搜索中间人','中间人列表','查看详情','partner:write','＋ 新建中间人'],
 ['customers','business/customers','搜索甲方','甲方列表','查看档案','customer:write','新建甲方'],
 ['contracts','business/contracts','搜索合同','全部合同','查看详情','contract:write','＋ 新建合同'],
]
const rows={
 employees:[{id:1,full_name:'合成员工甲',employee_type:'engineer',gender:'female',phone:'12345',certificate_no:'C00001',documents:[],extra_fields:[]}],
 partners:[{id:1,name:'同名中间人',contact:'联络甲',region:'区域甲',contract_count:1,projectCount:1,contracts:[]},{id:2,name:'同名中间人',contact:'联络乙',region:'区域乙',contract_count:0,contracts:[]}],
 customers:[{id:1,name:'模拟甲方消防物业',customer_code:'CUS1',customer_type:'enterprise',status:'active',phone:'012345',credit_code:'CREDIT1',owner_employee_id:1,contact_count:1,contract_count:2,contacts:[],contracts:[]}],
 contracts:[
  {id:1,title:'科创园消防设施维护保养合同（涵盖园区一至三期及附属办公楼）',contract_no:'ZJWB-2026-001',customer_name:'模拟甲方消防物业',amount:12500.48,service_types:'maintenance',serviceTypes:['maintenance'],files:[],projects:[]},
  {id:2,title:'新城商业楼消防检测及消防评定服务',contract_no:'ZJJC-2026-002',customer_name:'模拟甲方消防物业',amount:24600,service_types:'fire_inspection,fire_assessment',serviceTypes:['fire_inspection','fire_assessment'],files:[],projects:[]}
 ]
}
async function run(){
 if(imageDir)fs.mkdirSync(imageDir,{recursive:true})
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH})
 try{
  for(const width of widths){
   const writer=width!==320
   const permissions=['employee:read','partner:read','customer:read','contract:read','workspace:read','project:read',...(writer?['employee:write','partner:write','customer:write','contract:write','project:write']:[])]
   const page=await browser.newPage({viewport:{width,height:844},colorScheme:'light',reducedMotion:'reduce'})
   page.setDefaultTimeout(5000)
   const errors=[];page.on('pageerror',e=>errors.push(e.message))
   await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','synthetic-fixture'))
   await page.route('**/*',async route=>{
    const url=new URL(route.request().url())
    if(url.origin!=='http://fixture.local')return route.abort()
    if(!url.pathname.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',url.pathname)})
    const p=url.pathname.slice(9),json=value=>route.fulfill({json:value})
    if(p==='/bootstrap/status')return json({initialized:true})
    if(p==='/auth/me')return json({id:42,displayName:'虚构场景',permissions})
    if(p==='/business/overview')return json({})
    if(/\/history\//.test(p))return json({rows:[],hasMore:false})
    const match=p.match(/^\/business\/(employees|partners|customers|contracts)(?:\/(page|\d+))?$/)
    if(match){
     const [_,key,tail]=match
     const all=rows[key]
     if(tail==='page'){
      const result=all.filter(r=>!url.searchParams.get('q')||JSON.stringify(r).includes(url.searchParams.get('q')))
      const page=+url.searchParams.get('page')||1,pageSize=+url.searchParams.get('pageSize')||20
      return json({items:result.slice((page-1)*pageSize,page*pageSize),total:result.length,page,pageSize})
     }
     if(tail)return json(all.find(r=>r.id===+tail)||{})
     return json(all)
    }
    return json([])
   })
   for(const theme of ['light','dark']){
    await page.emulateMedia({colorScheme:theme})
    for(const [key,hash,label,title,detail,permission,create] of routes){
     await page.goto('http://fixture.local/next.html#/'+hash)
     const shell=page.locator('.archive-directory')
     await shell.getByRole('heading',{level:2,name:new RegExp(title)}).waitFor()
     await page.waitForFunction(v=>document.documentElement.dataset.erpTheme===v,theme)
     const count=shell.locator('.archive-count');await count.waitFor();assert.ok((await count.innerText()).includes(rows[key].length+' '))
     const search=shell.getByLabel(label,{exact:true});await search.waitFor()
     assert.ok((await search.boundingBox()).height>=(width<768?44:38))
     if(width>=768) assert.equal(await shell.locator('.archive-create button:visible').count(),writer?1:0)
     if(width>=768&&width<=1024){
       const collapse=shell.getByRole('button',{name:'收起导航',exact:true})
       await collapse.click();assert.ok(!await page.locator('.sidebar').isVisible())
       await shell.getByRole('button',{name:'展开导航',exact:true}).click()
       assert.ok(await page.locator('.sidebar').isVisible())
     }
     if(key==='contracts'&&width<768){
       const more=shell.locator('summary').first();await more.click()
       assert.ok(await shell.getByRole('button',{name:'刷新',exact:true}).isVisible())
       assert.equal(await shell.getByRole('button',{name:'快速生成合同',exact:true}).count(),writer?1:0)
       await more.click()
     }
     const card=width<1024
     const record=shell.locator(card?'.archive-card-record:visible':'tbody tr:visible').first()
     const name=record.locator(card?'.archive-card-name':'.archive-name')
     await name.waitFor();assert.ok(await name.isVisible())
     const scrollCheck=()=>page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1)
     assert.ok(await scrollCheck(),key+' '+width+' overflow')
     if(key==='contracts'&&width===390){
      const records=shell.locator('.archive-card-record:visible')
      assert.equal(await records.count(),2)
      const second=records.nth(1).locator('.archive-card-name')
      assert.ok((await second.boundingBox()).y<844,'second contract name should be visible in first viewport')
     }
     if(imageDir&&[1440,390].includes(width))await page.screenshot({path:path.join(imageDir,key+'-'+width+'-'+theme+'-list.png')})
     // The name is a real keyboard-operable action and close restores exactly that trigger.
     await name.focus();await page.keyboard.press('Enter')
     const dialog=page.locator('dialog[open]').filter({has:page.locator('.archive-detail-content')})
     await dialog.waitFor()
     await page.waitForFunction(()=>[...document.querySelectorAll('dialog[open]')].some(dialog=>{
       const panel=dialog.querySelector('.erp-dialog-panel'),content=dialog.querySelector('.archive-detail-content')
       return panel&&content&&getComputedStyle(panel).opacity==='1'&&panel.getBoundingClientRect().width>0&&content.getBoundingClientRect().height>0
     }))
     const expected=key==='contracts'?rows[key][0].contract_no:(rows[key][0].full_name||rows[key][0].name)
     await dialog.getByRole('heading',{level:2,name:new RegExp(expected)}).waitFor()
     const content=dialog.locator('.archive-detail-content');assert.ok(await content.isVisible())
     assert.ok((await content.innerText()).trim().length>0,'archive detail must render real fields')
     if(key==='customers'){await content.getByText('CREDIT1',{exact:true}).waitFor();await content.getByText(/合成员工甲|已分配（姓名未加载）/).waitFor()}
     assert.ok(await scrollCheck(),key+' '+width+' detail overflow')
     if(!writer){
      assert.equal(await dialog.getByRole('button',{name:/编辑|合并到其他档案|删除档案/}).count(),0)
     }
     if(imageDir&&[1440,390].includes(width))await page.screenshot({path:path.join(imageDir,key+'-'+width+'-'+theme+'-detail.png')})
     await dialog.getByRole('button',{name:'关闭',exact:true}).click()
     await dialog.waitFor({state:'hidden'})
     assert.ok(await name.evaluate(el=>document.activeElement===el),'detail should return focus to original row name')
    }
   }
   assert.deepEqual(errors,[]);await page.close();console.log(width,'all four directories light/dark passed')
  }
 }finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
