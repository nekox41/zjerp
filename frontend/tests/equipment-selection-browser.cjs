// Build frontend first; use Playwright and Chromium as with other browser fixtures.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const path=require('node:path')

async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--no-sandbox']})
 try{
  for(const width of [1440,390]){
   const page=await browser.newPage({viewport:{width,height:844},reducedMotion:'reduce'})
   const rows=Array.from({length:23},(_,i)=>({id:i+1,equipmentCode:`EQ-${String(i+1).padStart(3,'0')}`,equipmentType:'照度计',status:'AVAILABLE',qrToken:'ABCD1234'}))
   let markLate,releaseLate,failOnce=true,lateSent=false
   const lateRequested=new Promise(resolve=>markLate=resolve),lateGate=new Promise(resolve=>releaseLate=resolve)
   const errors=[];page.on('pageerror',e=>errors.push(e.message))
   await page.addInitScript(()=>{sessionStorage.setItem('erp-next-token','fixture');window.print=()=>{throw new Error('Fixture must never print')}})
   await page.route('**/*',async route=>{
    const url=new URL(route.request().url()),p=url.pathname
    if(url.origin!=='http://fixture.local')return route.abort()
    if(!p.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',p)})
    assert.equal(route.request().method(),'GET')
    const json=value=>route.fulfill({json:value})
    if(p.endsWith('/bootstrap/status'))return json({initialized:true})
    if(p.endsWith('/auth/me'))return json({displayName:'测试',permissions:['workspace:read','equipment:read','equipment:write']})
    if(p.endsWith('/business/overview'))return json({})
    if(p.endsWith('/equipment')){
     const q=url.searchParams.get('q')||''
     if(q==='EQ-'&&!lateSent){lateSent=true;markLate();await lateGate}
     if(q==='EQ-023'&&failOnce){failOnce=false;return route.fulfill({status:503,json:{detail:'测试加载失败'}})}
     const items=rows.filter(x=>x.equipmentCode.includes(q));return json({items,summary:{total:23,available:23,inUse:0},types:['照度计'],holders:[]})
    }
    throw new Error('Unexpected API path: '+p)
   })
   const btn=(name)=>page.getByRole('button',{name,exact:true})
   const summary=page.locator('.eq-selection-summary')
   const pageSelect=async()=>width<768?btn('选择本页设备').click():page.locator('.table-wrap thead input[type=checkbox]').check()
   await page.goto('http://fixture.local/next.html#/equipment')
   await summary.waitFor()
   if(width>=768){await page.locator('.table-wrap tbody input[type=checkbox]').first().check();assert.ok(await page.locator('.table-wrap thead input[type=checkbox]').evaluate(el=>el.indeterminate))}
   await pageSelect();assert.match(await summary.innerText(),/20 \/ 23 台/)
   await btn('下一页').click();await page.getByText('当前页已选 0 / 3 台',{exact:false}).waitFor()
   await pageSelect();assert.match(await summary.innerText(),/23 \/ 23 台/)
   await page.getByRole('button',{name:/批量打印二维码（已选 23 台）/}).click()
   await page.getByText('预览（共 23 张贴纸）').waitFor();await btn('关闭').last().click()
   await btn('清除已选设备').click();await btn('选中全部 23 台筛选结果').click();assert.match(await summary.innerText(),/23 \/ 23 台/)
   const query=page.getByPlaceholder('搜索编号 / 设备类型 / 使用人…')
   await query.fill('EQ-');await page.getByText('筛选条件已修改，请点击搜索。').waitFor();assert.equal(await page.getByRole('button',{name:/批量打印二维码/}).count(),0)
   await query.press('Enter');await lateRequested
   await query.fill('EQ-023');await query.press('Enter');await page.getByText('设备列表加载失败：测试加载失败',{exact:false}).waitFor();assert.equal(await page.getByRole('button',{name:/批量打印二维码/}).count(),0);assert.equal(await summary.count(),0)
   await btn('重试').click();await page.getByText('当前页已选 0 / 1 台',{exact:false}).waitFor()
   const old=page.waitForResponse(r=>new URL(r.url()).searchParams.get('q')==='EQ-');releaseLate();await (await old).finished()
   await page.waitForTimeout(100);assert.match(await summary.innerText(),/0 \/ 1 台/);assert.equal(await page.getByText('EQ-001').count(),0)
   await pageSelect();await page.getByRole('button',{name:/批量打印二维码（已选 1 台）/}).click();await page.getByText('预览（共 1 张贴纸）').waitFor();await btn('关闭').last().click()
   assert.deepEqual(errors,[]);await page.close();console.log(`${width}px equipment selection, failed filter, retry and latest-request guard passed`)
  }
 } finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
