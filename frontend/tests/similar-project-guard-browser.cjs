// Run against a Vite build with DIST_DIR and CHROMIUM_PATH set as needed.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const path=require('node:path')
const dist=process.env.DIST_DIR||path.join(__dirname,'../dist')
const name='南湖广场'
const project={id:1,name,project_no:'P1',service_type:'fire_inspection',status:'in_progress'}
const permissions=['project:read','project:write','maintenance:read','contract:read','contract:write']
async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH})
 try{
  for(const mode of ['other','append','contract','maintenance']){
   const cases=['matched','control']
   if(mode==='maintenance')cases.push('unavailable','restricted')
   for(const scenario of cases){
    const match=scenario==='matched'
    const page=await browser.newPage()
    page.setDefaultTimeout(12000)
    const errors=[],dialogs=[],writes=[]
    let checks=0
    const append=mode==='append',contract=mode==='contract',maintenance=mode==='maintenance'
    const type=append?'fire_assessment':contract||maintenance?'maintenance':'fire_inspection'
    const candidate={id:2,name:match?name+'消防服务':'海滨小学',service_type:type,project_no:'OLD-2',customer_id:4}
    const target=append?'/business/projects/1/service-numbers':contract?'/business/contracts':maintenance?'/maintenance/projects':'/business/projects'
    page.on('pageerror',e=>errors.push(e.message))
    page.on('dialog',async d=>{dialogs.push(d.message());await d.accept()})
    await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','fixture'))
    await page.route('**/*',route=>{
     const request=route.request(),u=new URL(request.url())
     if(u.origin!=='http://fixture.local')return route.abort()
     if(!u.pathname.startsWith('/next-api/'))return route.fulfill({path:path.join(dist,u.pathname)})
     const p=u.pathname.slice(9),json=value=>route.fulfill({json:value})
     if(p==='/bootstrap/status')return json({initialized:true})
     if(p==='/auth/me')return json({displayName:'测试',permissions:permissions.filter(p=>scenario!=='restricted'||p!=='project:read')})
     if(p.endsWith('/page'))return json({items:append?[project]:[],total:append?1:0,page:1,pageSize:20})
     if(p==='/business/project-candidates'){
      checks++
      if(scenario==='unavailable')return route.fulfill({status:503,json:{detail:'模拟断线'}})
      return json([candidate])
     }
     if(p==='/business/number-reservations')return json({id:3,number:'NEW-3',serviceType:type})
     if(p==='/business/projects/1')return json(project)
     if(p==='/maintenance/projects/1')return json({...project,service_type:type,contracts:[]})
     if(p==='/business/contracts/1')return json({id:1,title:name,contract_no:'NEW-3',serviceTypes:[type],projects:[],attachments:[]})
     if(request.method()==='POST'&&p===target){
      writes.push(request.postDataJSON())
      return json(append?[project,candidate]:{id:1})
     }
     return json([])
    })
    const route=contract?'contracts':'projects/'+(maintenance?'maintenance':'other')
    await page.goto('http://fixture.local/next.html#/business/'+route)
    const btn=label=>page.getByRole('button',{name:label,exact:true})
    let submit
    if(append){
     await btn('查看详情').click()
     await page.locator('.tech-services select').selectOption(type)
     submit=btn('追加并申请编号')
    }else{
     await btn(contract?'＋ 新建合同':'＋ 新建项目').click()
     const form=page.locator('dialog[open]')
     await form.getByLabel(contract?'合同名称':'项目名称',{exact:true}).fill(name)
     if(['unavailable','restricted'].includes(scenario))await form.getByText(/检查暂不可用/).waitFor()
     submit=form.locator('.wizard-next-btn')
     if(!contract)await submit.click()
    }
    const posted=page.waitForResponse(r=>r.request().method()==='POST'&&new URL(r.url()).pathname==='/next-api'+target)
    await submit.click()
    if(match){
     const modal=page.getByRole('dialog',{name:'发现相似项目'})
     await modal.getByText(/OLD-2/).waitFor()
     if(!append)assert.match(await modal.innerText(),/NEW-3/)
     await btn('返回核对').click()
     await modal.waitFor({state:'hidden'})
     assert.equal(writes.length,0)
     await submit.click()
     await btn('确认非重复，继续申请').click()
    }
    await posted
    if(contract)await page.getByRole('dialog',{name:/合同详情/}).waitFor()
    else if(append)await page.getByText('已追加服务编号',{exact:true}).waitFor()
    else await page.locator('dialog[open]').first().waitFor({state:'hidden'})
    assert.equal(checks,scenario==='restricted'?0:match&&append?2:1)
    assert.equal(writes.length,1)
    assert.equal(dialogs.length,match||maintenance?0:1)
    assert.deepEqual(errors,[])
    await page.close()
    console.log(mode,scenario,'passed')
   }
  }
 }finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
