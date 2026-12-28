// Actual built next.html; all project data and requests are synthetic. No printing or production calls.
const {chromium}=require('playwright'),assert=require('node:assert/strict'),path=require('node:path')
const origin='http://fixture.local'
const fs=require('node:fs')
async function shot(page,width,theme,name){if(process.env.WORKFLOW_SHOTS&&[1440,390].includes(width)){fs.mkdirSync(process.env.WORKFLOW_SHOTS,{recursive:true});await page.screenshot({path:path.join(process.env.WORKFLOW_SHOTS,name+'-'+theme+'-'+width+'.jpg'),type:'jpeg',quality:78})}}
async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--no-sandbox']})
 try{for(const width of [1440,768,390,320])for(const theme of ['light','dark']){
  const ctx=await browser.newContext({viewport:{width,height:900},colorScheme:theme,reducedMotion:'reduce'})
  const page=await ctx.newPage();page.setDefaultTimeout(7000)
  const permissions=['workspace:read','maintenance:read','maintenance:write','project:read','project:write','contract:read','service:read','service:write','service:visit:read','service:visit:write','report:photo:read','report:photo:write','report:read','report:write','delivery:read']
  const project={id:1,name:'维保样本',project_no:'WB-1',service_type:'maintenance',planned_start:'2026-01-01',planned_end:'2026-12-31',customer_name:'合成甲方',status:'in_progress',card_generated:true,card_mailed:false,contracts:[{id:1,contract_no:'WB-2026',title:'本期合同'},{id:2,contract_no:'WB-2025',title:'旧合同'}]}
  const cards=[{id:1,code:'CARD-2026',project_name:'维保样本',contract_id:1,starts_on:project.planned_start,ends_on:project.planned_end,sent:false,printed:true,systems:'测试',file_id:10},{id:2,code:'CARD-2025',project_name:'维保样本',contract_id:2,starts_on:'2025-01-01',ends_on:'2025-12-31',sent:true,printed:true,systems:'测试',file_id:11}]
  const tech=[{id:7,name:'单工作包项目',project_no:'JC-7'},{id:8,name:'多个工作包项目',project_no:'PD-8'}],pkg=(id)=>({id,package_no:'WP-'+id,title:'工作包 '+id,assignee_name:'合成工程师',status:'planned'})
  const photo={id:41,file_id:51,original_name:'测试照片.jpg',system_code:'',taken_on:'2026-12-01',caption:'原说明',confirmation_status:'pending',sort_order:1}
  let writes=0,loadedPackages=[]
  await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','fixture'))
  await page.route('**/*',async route=>{
   const u=new URL(route.request().url()),k=u.pathname.slice(9),method=route.request().method()
   if(u.origin!==origin)return route.abort()
   if(!u.pathname.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',u.pathname)})
   const out=value=>route.fulfill({json:value})
   if(method!=='GET'){writes++;return route.fulfill({status:400,json:{detail:'fixture disallows writes'}})}
   if(k==='/bootstrap/status')return out({initialized:true})
   if(k==='/auth/me')return out({id:1,username:'fixture',displayName:'合成账号',permissions})
   if(k==='/business/overview')return out({asOfDate:'2026-12-28',pendingMailMaintenanceProjects:1,activeMaintenanceProjects:1,totalMaintenanceProjects:1})
   if(k==='/maintenance/projects/page')return out({items:[project],total:1,page:1,pageSize:20})
   if(k==='/maintenance/projects/1')return out(project)
   if(k==='/maintenance/projects/1/cards')return out({contractId:1,cards,materials:[],recommendedMaterials:[],history:[]})
   if(k==='/business/projects/8')return out({...tech[1],service_type:'fire_assessment',status:'planned'})
   if(k==='/business/projects/page')return out({items:[{...tech[1],service_type:'fire_assessment',status:'planned'}],total:1,page:1,pageSize:20})
   if(k==='/business/projects/8/work-packages')return out([pkg(81),pkg(82)])
   if(k==='/service-workflow/projects')return out(tech)
   if(k==='/service-workflow/projects/7/work-packages')return out([pkg(71)])
   if(k==='/service-workflow/projects/8/work-packages')return out([pkg(81),pkg(82)])
   if(k.endsWith('/visits')){loadedPackages.push(k);return out([])}
   if(k.endsWith('/photo-batches'))return out([{id:31,title:'合成照片批次',visit_date:'2026-12-01',photo_count:1,status:'collecting'}])
   if(k==='/service-workflow/photo-batches/31')return out({id:31,title:'合成照片批次',visit_date:'2026-12-01',status:'collecting',photos:[photo]})
   if(k.endsWith('/inspection-profile'))return out({versionNo:0,content:{}})
   if(k.endsWith('/photo-systems'))return out(['消防给水'])
   return out([])
  })
  await page.goto(origin+'/next.html#/overview')
  await page.getByRole('button',{name:'处理待邮寄',exact:false}).click()
  await page.locator('[data-route-row="1"]:visible').click()
  await page.getByRole('heading',{name:'维保样本',exact:true}).waitFor()
  await page.getByText('CARD-2026', {exact:false}).first().waitFor()
  assert.equal(await page.locator('#mp-section-history').evaluate(el=>el.open),false);await shot(page,width,theme,'maintenance')
  await page.getByRole('button',{name:'年度历史',exact:true}).click()
  await page.getByText('CARD-2025',{exact:false}).first().waitFor()
  await page.getByRole('button',{name:'项目资料',exact:true}).click()
  await page.getByLabel('项目名称',{exact:true}).waitFor()
  await page.getByRole('button',{name:'附带资料',exact:true}).click()
  await page.getByRole('heading',{name:'工程师附带资料',exact:true}).waitFor()
  assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true)
  await page.goto(origin+'/next.html#/overview');await page.reload()
  if(width<768)await page.locator('.mobile-tab-btn').filter({hasText:'业务'}).click()
  const menu=width>=768?page.locator('.sidebar').getByRole('button',{name:'技术服务交付',exact:false}):page.getByRole('button',{name:/技术服务交付/}).first()
  await menu.click();await page.getByText('先选择项目',{exact:true}).waitFor()
  // Project context entry via a deep link; a unique package loads only read endpoints.
  await page.goto(origin+'/next.html#/service-workflow/7');await page.reload()
  await page.getByRole('heading',{name:'单工作包项目',exact:true}).waitFor();await shot(page,width,theme,'technical-service')
  await page.getByRole('button',{name:'照片批次',exact:true}).click()
  await page.getByRole('button',{name:'打开',exact:true}).click()
  const caption=page.getByRole('textbox',{name:'照片说明',exact:true})
  await caption.fill('未保存照片说明')
  page.once('dialog',d=>d.dismiss());await page.getByRole('button',{name:'现场服务',exact:true}).click()
  assert.equal(await caption.inputValue(),'未保存照片说明')
  page.once('dialog',d=>d.accept());await page.getByRole('button',{name:'现场服务',exact:true}).click()
  await page.getByRole('heading',{name:'多次现场服务记录'}).waitFor()
  await page.goto(origin+'/next.html#/service-workflow/8');await page.reload()
  await page.getByText('请选择具体服务工作包',{exact:true}).waitFor()
  assert(!loadedPackages.some(x=>x.includes('/81/')||x.includes('/82/')))
  const combo=page.getByRole('combobox',{name:'选择服务工作包',exact:true})
  await combo.click();await page.getByRole('option',{name:/WP-82/}).click()
  await page.getByText('WP-82 · 工作包 82',{exact:false}).first().waitFor()
  assert(loadedPackages.some(x=>x.includes('/82/')))
  await page.goto(origin+'/next.html#/business/projects/other/8');await page.reload()
  const packageRow=page.locator('.mp-card').filter({hasText:'WP-81'}).first()
  await packageRow.getByRole('button',{name:'打开此工作包',exact:true}).click()
  await page.locator('.sw-context').getByText(/WP-81/).waitFor()
  assert(loadedPackages.some(x=>x.includes('/81/')))
  assert.equal(writes,0)
  assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true)
  await ctx.close();console.log(width,theme,'daily workbench and guarded workflow passed')
 }}
 finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
