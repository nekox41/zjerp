// Real Next entry with customer-scoped synthetic project history.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const path=require('node:path')
async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--no-sandbox']})
 try{
 const page=await browser.newPage({viewport:{width:1280,height:850},reducedMotion:'reduce'})
 page.setDefaultTimeout(10000)
 let failures=1,release,hold=false,requests=[]
 await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','fixture'))
 await page.route('**/*',async route=>{
  const u=new URL(route.request().url()),p=u.pathname, json=value=>route.fulfill({json:value})
  if(u.origin!=='http://fixture.local')return route.abort()
  if(!p.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',p)})
  if(p.endsWith('/bootstrap/status'))return json({initialized:true})
  if(p.endsWith('/auth/me'))return json({displayName:'测试',permissions:['customer:read','employee:read','project:read','repair:read','repair:write']})
  if(p.endsWith('/customers/page'))return json({items:[{id:1,name:'甲方一',status:'active'},{id:2,name:'甲方二',status:'active'}],total:2,page:1,pageSize:20})
  if(/\/customers\/[12]$/.test(p))return json({id:+p.slice(-1),name:'测试甲方',contacts:[],contracts:[]})
  if(p.endsWith('/business/employees'))return json([{id:1,full_name:'员工一',status:'active'}])
  if(p.endsWith('/repairs/5'))return json({id:5,project_id:201,repair_date:'2026-12-01',title:'历史维修',description:'内容',employeeIds:[1]})
  if(p.endsWith('/history/repairs'))return json({rows:[{id:5,title:'历史维修',project_id:201}],hasMore:false})
  if(p.endsWith('/history/projects')){
   const id=Number(p.match(/customers\/(\d+)/)[1]),offset=+u.searchParams.get('offset'),limit=+u.searchParams.get('limit')
   if(limit!==200)return json({rows:[],hasMore:false})
   requests.push([id,offset])
   if(failures-- >0)return route.fulfill({status:503,json:{detail:'候选故障'}})
   if(hold){hold=false;await new Promise(r=>release=r)}
   const total=id===1?201:1
   return json({rows:Array.from({length:Math.max(0,Math.min(200,total-offset))},(_,i)=>({id:id===1?offset+i+1:999,project_no:'P'+(id===1?offset+i+1:999),name:'项目'+(id===1?offset+i+1:999)})),hasMore:offset+200<total})
  }
  return json([])
 })
 const btn=(name,root=page)=>root.getByRole('button',{name,exact:true})
 await page.goto('http://fixture.local/next.html#/business/customers')
 await btn('查看档案',page.locator('tbody tr:visible').filter({hasText:'甲方一'})).click()
 await btn('维修记录').click()
 await page.getByText('项目候选加载失败：',{exact:false}).waitFor()
 assert.ok(await btn('登记维修记录').isDisabled())
 await btn('重试项目候选').click()
 await btn('登记维修记录').click()
 let dlg=page.locator('dialog[open]').last()
 let select=dlg.getByRole('combobox',{name:'选择项目'});await select.fill('P201')
 await dlg.getByRole('option',{name:'P201 · 项目201'}).click()
 assert.equal(await select.inputValue(),'P201 · 项目201')
 page.once('dialog',async d=>{assert.match(d.message(),/放弃未保存/);await d.accept()})
 await dlg.getByRole('button',{name:'关闭'}).click().catch(async()=>{await page.keyboard.press('Escape')})
 await btn('编辑维修').click()
 dlg=page.locator('dialog[open]').last();select=dlg.getByRole('combobox',{name:'选择项目'})
 assert.equal(await select.inputValue(),'P201 · 项目201');assert.ok(await select.isDisabled())
 await page.keyboard.press('Escape')
 // Start a delayed candidate request then switch tab and open a different customer.
 await btn('项目').click();hold=true
 await btn('维修记录').click()
 await page.getByText('正在加载本甲方项目候选…').waitFor()
 await btn('项目').click()
 await page.keyboard.press('Escape')
 await btn('查看档案',page.locator('tbody tr:visible').filter({hasText:'甲方二'})).click()
 await btn('维修记录').click();await btn('登记维修记录').click()
 if(release)release()
 dlg=page.locator('dialog[open]').last();select=dlg.getByRole('combobox',{name:'选择项目'})
 await select.fill('P999');await dlg.getByRole('option',{name:'P999 · 项目999'}).click()
 assert.equal(await select.inputValue(),'P999 · 项目999')
 assert.ok(requests.some(([id,offset])=>id===1&&offset===200));assert.ok(requests.some(([id])=>id===2))
 console.log('customer repair candidate pagination, error/retry, edit and late response passed')
 }finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exit(1)})
