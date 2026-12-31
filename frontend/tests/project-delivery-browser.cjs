const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const path=require('node:path')
const DIST_DIR=process.env.DIST_DIR || path.join(__dirname,'../dist')
async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH})
 const page=await browser.newPage({hasTouch:true})
 page.setDefaultTimeout(6000)
 const errors=[],records=[]
 page.on('pageerror',e=>errors.push(e.message))
 try{
  await page.addInitScript(()=>{
   sessionStorage.setItem('erp-next-token','fixture')
   Object.defineProperty(navigator,'mediaDevices',{configurable:true,value:{
    async getUserMedia(){
     const canvas=document.createElement('canvas')
     canvas.width=640
     canvas.height=480
     canvas.getContext('2d').fillRect(0,0,640,480)
     return canvas.captureStream(10)
    }
   }})
  })
  await page.route('**/*',async route=>{
   const req=route.request(),url=new URL(req.url())
   if(url.origin!=='https://fixture.local')return route.abort()
   if(!url.pathname.startsWith('/next-api/'))return route.fulfill({path:path.join(DIST_DIR,url.pathname)})
   const p=url.pathname.slice(9), json=value=>route.fulfill({json:value})
   if(p==='/bootstrap/status')return json({initialized:true})
   if(p==='/auth/me')return json({displayName:'测试',permissions:['workspace:read','project:read','project:write','report:read','report:write','file:upload','file:read','report:photo:read','report:photo:write']})
   if(p==='/business/projects/page')return json({total:1,page:1,pageSize:20,items:[{id:1,name:'测试大楼'.repeat(12),project_no:'ZJXF202612JC182',customer_name:'测试甲方'.repeat(10),service_type:'fire_inspection',status:'planned'}]})
   if(/^\/files\/8[567]\/thumbnail$/.test(p))return route.fulfill({contentType:'image/png',body:Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=','base64')})
   if(p==='/business/projects/1/deliveries'){
    if(req.method()==='POST'){
     const body=req.postDataBuffer().toString()
     assert.equal(body.match(/name="photos"/g)?.length,3)
     assert.match(body,/"serviceTypes"\s*:\s*\["fire_inspection"\]/)
     assert.match(body,/测试备注/)
     assert.doesNotMatch(body,/name="(?:signature|report)"|completedOn|mailedOn|signers|tracking|registered_on/)
     const photos=['report','signature','delivery'].map((kind,i)=>({file_id:85+i,kind,original_name:kind+'.png'}))
     records.push({id:1,title:'测试大楼',registered_on:'2025-01-02',photos})
     return json({id:1})
    }
    return json(records)
   }
   return json([])
  })
  await page.goto('https://fixture.local/next.html#/business/projects/other')
  const button=name=>page.getByRole('button',{name,exact:true}).first()
  await page.setViewportSize({width:1100,height:750})
  assert.ok(await button('交付登记').evaluate(el=>el.getBoundingClientRect().right<=el.closest('.mp-table-wrap').getBoundingClientRect().right))
  await button('交付登记').click()
  await button('＋ 新增登记').click()
  const zone=page.locator('.delivery .file-dropzone')
  await zone.waitFor()
  assert.equal(await zone.count(),1)
  assert.equal(await zone.locator('.file-zone-title b').innerText(),'登记照片')
  assert.doesNotMatch(await page.locator('.delivery').innerText(),/报告照片|签字页照片/)
  await zone.evaluate(el=>{
   const dataTransfer=new DataTransfer()
   const png=Uint8Array.from(atob('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII='),c=>c.charCodeAt(0))
   dataTransfer.items.add(new File([png],'report.png',{type:'image/png'}))
   el.dispatchEvent(new DragEvent('drop',{dataTransfer,bubbles:true,cancelable:true}))
  })
  await page.setViewportSize({width:360,height:780})
  const previews=page.locator('.delivery .mini img')
  await previews.waitFor()
  await button('拍摄登记照片').click()
  const camera=page.locator('dialog.ccm-dialog')
  await camera.waitFor()
  for(const n of [1,2]){
   await camera.getByRole('button',{name:'拍照',exact:true}).click()
   await camera.locator('.ccm-count',{hasText:'已拍 '+n+' /'}).waitFor()
  }
  await camera.getByRole('button',{name:'完成（2）',exact:true}).click()
  await camera.waitFor({state:'detached'})
  await previews.nth(2).waitFor()
  assert.equal(await previews.count(),3)
  await page.getByText('登记日期：首次保存时自动记录').waitFor()
  await page.getByLabel('备注').fill('测试备注')
  const body=page.locator('.erp-dialog-body-wrap')
  assert.ok(await body.evaluate(el=>el.scrollHeight>el.clientHeight),'mobile form must scroll inside the sheet')
  const session=await page.context().newCDPSession(page)
  const swipe=(type,y)=>session.send('Input.dispatchTouchEvent',{type,touchPoints:y?[{x:170,y}]:[]})
  for(let i=0;i<5 && !(await button('保存登记').evaluate(el=>el.getBoundingClientRect().bottom<=innerHeight));i++){
   await swipe('touchStart',670)
   for(let y=650;y>=250;y-=40)await swipe('touchMove',y)
   await swipe('touchEnd')
   await page.waitForTimeout(150)
  }
  assert.ok(await body.evaluate(el=>el.scrollTop>0))
  assert.ok(await button('保存登记').evaluate(el=>el.getBoundingClientRect().bottom<=innerHeight))
  assert.ok(await page.locator('.delivery').evaluate(el=>el.scrollWidth<=el.clientWidth+1))
  await button('保存登记').click()
  await page.getByText('登记日期：2025-01-02',{exact:true}).waitFor()
  await page.getByText('登记照片（3）',{exact:true}).waitFor()
  const thumbs=page.locator('.delivery .photo img')
  assert.equal(await thumbs.count(),3)
  for(const img of await thumbs.all()){
   await img.scrollIntoViewIfNeeded()
   await page.waitForFunction(el=>el.complete&&el.naturalWidth>0,await img.elementHandle())
  }
  assert.ok(await page.locator('.delivery').evaluate(el=>el.scrollWidth<=el.clientWidth+1))
  await button('登记修订版').click()
  await page.getByText('登记日期：首次保存时自动记录').waitFor()
  assert.deepEqual(errors,[])
  console.log('Delivery desktop and mobile fixtures passed')
 }catch(e){console.log(errors,(await page.locator('body').innerText()).slice(-350));throw e}
 finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
