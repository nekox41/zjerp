// Actual ERP Next entry, synthetic read-only API. Run after build:prod with Playwright.
const {chromium}=require('playwright')
const assert=require('node:assert/strict'),path=require('node:path'),fs=require('node:fs')
const origin='http://fixture.local'
async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH})
 try{
  for(const width of [1440,390,320]) for(const theme of ['light','dark']){
   const c=await browser.newContext({viewport:{width,height:900},colorScheme:theme,reducedMotion:'reduce'})
   const p=await c.newPage();p.setDefaultTimeout(5500)
   const errors=[];p.on('pageerror',e=>errors.push(e.message))
   let fail=true,restricted=false,workspace=true,zero=false,statsCalls=0,lastFilter=null
   const project=(id,name)=>({id,name,project_no:'模拟-'+id,service_type:'maintenance',planned_start:'2026-01-01',planned_end:'2026-12-31',status:'in_progress'})
   const rows=[project(10,'待寄项目'),project(20,'已寄项目'),project(30,'待制项目')]
   await p.addInitScript(()=>{if(location.hostname==='fixture.local')sessionStorage.setItem('erp-next-token','fixture')})
   await p.route('**/*',async route=>{
    const req=route.request(),u=new URL(req.url())
    if(u.origin!==origin)return route.abort()
    if(!u.pathname.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',u.pathname)})
    assert.equal(req.method(),'GET')
    const key=u.pathname.slice(9),json=value=>route.fulfill({json:value})
    if(key==='/bootstrap/status')return json({initialized:true})
    if(key==='/auth/me')return json({id:1,username:'fixture',displayName:'合成账号',permissions:[...(workspace?['workspace:read']:[]),...(restricted?[]:['maintenance:read','contract:read'])]})
    if(key==='/business/overview'){statsCalls++;if(fail)return route.fulfill({status:503,json:{detail:'模拟上游不可用'}});return json(restricted?{}:{asOfDate:'2026-12-28',pendingMailMaintenanceProjects:zero?0:1,missingCardMaintenanceProjects:1,mailedMaintenanceProjects:1,activeMaintenanceProjects:zero?2:3,totalMaintenanceProjects:4,totalContracts:2})}
    if(key==='/maintenance/projects/page'){
     lastFilter=u.searchParams.get('cardStatus')
     const items=({active_pending_mail:[rows[0]],active_missing:[rows[2]],active_mailed:[rows[1]],active:rows,all:[...rows,project(40,'历史项目')]})[lastFilter]??[];return json({items,total:items.length,page:1,pageSize:20})
    }
    return json([])
   })
   await p.goto(origin+'/next.html#/overview')
   const todo=p.locator('[data-task=active_pending_mail]'),n=todo.locator('strong')
   await p.getByText('当前数量未知。',{exact:false}).waitFor()
   assert.ok((await n.textContent()).includes('—'))
   fail=false;await p.getByRole('button',{name:'刷新统计',exact:true}).click()
   await p.waitForFunction(()=>document.querySelector('[data-task=active_pending_mail] strong')?.textContent.includes('1'))
   await p.getByText('上次更新',{exact:false}).waitFor()
   assert.ok(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
   if(process.env.OVERVIEW_SCREENSHOTS){fs.mkdirSync(process.env.OVERVIEW_SCREENSHOTS,{recursive:true});await p.screenshot({path:path.join(process.env.OVERVIEW_SCREENSHOTS,theme+'-'+width+'.png'),fullPage:true})}
   fail=true;await p.getByRole('button',{name:'刷新统计',exact:true}).click()
   await p.getByText('当前显示上次成功结果。',{exact:false}).waitFor();assert.ok((await n.textContent()).includes('1'));fail=false
   for(const [label,filter,name] of [['处理待邮寄','active_pending_mail','待寄项目'],['处理待生成','active_missing','待制项目'],['已邮寄 1','active_mailed','已寄项目'],['查看全部在期项目','active','待寄项目']]){
    await p.getByRole('button',{name:label,exact:false}).click()
    await p.waitForURL(u=>new URLSearchParams(u.hash.split('?')[1]).get('cardStatus')===filter)
    await p.getByText(name,{exact:true}).first().waitFor({state:'attached'});assert.equal(lastFilter,filter)
    await p.reload();await p.getByText(name,{exact:true}).first().waitFor({state:'attached'});assert.equal(lastFilter,filter)
    await p.goBack();await todo.waitFor()
   }
   zero=true;await p.getByRole('button',{name:'刷新统计'}).click();await p.waitForFunction(()=>document.querySelector('[data-task=active_pending_mail] strong')?.textContent.includes('0'))
   restricted=true;await p.reload();await p.getByText('当前账号没有维保项目读取权限。').waitFor();assert.equal(await todo.count(),0)
   workspace=false;const before=statsCalls;await p.reload();await p.getByRole('button',{name:'退出登录'}).first().waitFor({state:'attached'}).catch(()=>{});assert.equal(await todo.count(),0);assert.equal(statsCalls,before)
   assert.deepEqual(errors,[]);await c.close();console.log('overview passed',width,theme)
  }
 } finally {await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
