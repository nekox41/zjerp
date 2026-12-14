const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const path=require('node:path')
async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH})
 const page=await browser.newPage()
 page.setDefaultTimeout(6000)
 const errors=[],records=[]
 page.on('pageerror',e=>errors.push(e.message))
 try{
  await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','fixture'))
  await page.route('**/*',async route=>{
   const req=route.request(),url=new URL(req.url())
   if(url.origin!=='http://fixture.local')return route.abort()
   if(!url.pathname.startsWith('/next-api/'))return route.fulfill({path:path.join(__dirname,'../dist',url.pathname)})
   const p=url.pathname.slice(9), json=value=>route.fulfill({json:value})
   if(p==='/bootstrap/status')return json({initialized:true})
   if(p==='/auth/me')return json({displayName:'测试',permissions:['workspace:read','project:read','project:write','report:read','report:write','file:upload','file:read','report:photo:read','report:photo:write']})
   if(p==='/business/projects')return json([{id:1,name:'测试大楼',project_no:'JC1',service_type:'fire_inspection',status:'planned'}])
   if(p==='/files/85/thumbnail')return route.fulfill({contentType:'image/png',body:Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=','base64')})
   if(p==='/business/projects/1/deliveries'){
    if(req.method()==='POST'){
     const body=req.postDataBuffer().toString()
     assert.ok(body.includes('name="signature"')&&body.includes('name="report"')&&body.includes('张三、李四'))
     records.push({id:1,title:'测试大楼',signers:'张三、李四',completed_on:'2025-01-01',mailed_on:'2025-01-02',photos:[{file_id:85,kind:'signature',original_name:'签字页.png'}]})
     return json({id:1})
    }
    return json(records)
   }
   return json([])
  })
  await page.goto('http://fixture.local/next.html#/business/projects/other')
  const button=name=>page.getByRole('button',{name,exact:true}).first()
  await button('交付登记').click()
  await button('＋ 新增登记').click()
  await page.getByLabel('实际签字人').fill('张三、李四')
  await page.getByLabel('完成日期',{exact:true}).fill('2025-01-01')
  await page.getByLabel('寄出日期',{exact:true}).fill('2025-01-02')
  const zone=page.locator('.delivery .file-dropzone')
  await zone.first().evaluate(el=>{
   const dataTransfer=new DataTransfer()
   dataTransfer.items.add(new File(['report'],'report.jpg',{type:'image/jpeg'}))
   el.dispatchEvent(new DragEvent('drop',{dataTransfer,bubbles:true,cancelable:true}))
  })
  await page.setViewportSize({width:360,height:780})
  await button('拍摄签字页照片').waitFor()
  const [picker]=await Promise.all([page.waitForEvent('filechooser'),button('拍摄签字页照片').click()])
  assert.equal(await picker.element().getAttribute('capture'),'environment')
  await picker.setFiles({name:'sign.jpg',mimeType:'image/jpeg',buffer:Buffer.from('photo')})
  await page.locator('.mini img').nth(1).waitFor()
  assert.ok(await page.locator('.delivery').evaluate(el=>el.scrollWidth<=el.clientWidth+1))
  await button('保存登记').click()
  await page.getByText('已寄出',{exact:true}).waitFor()
  await page.locator('.photo img').waitFor()
  await button('登记修订版').click()
  assert.equal(await page.getByLabel('实际签字人').inputValue(),'张三、李四')
  assert.equal(await page.getByLabel('寄出日期',{exact:true}).inputValue(),'')
  assert.deepEqual(errors,[])
  console.log('Delivery desktop and mobile fixtures passed')
 }catch(e){console.log(errors,(await page.locator('body').innerText()).slice(-350));throw e}
 finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
