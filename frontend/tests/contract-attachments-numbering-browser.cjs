// Run against a Vite build with Playwright. All business data stays in memory.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const path=require('node:path')
const dist=process.env.DIST_DIR||path.join(__dirname,'../dist')

async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH})
 const page=await browser.newPage({viewport:{width:1500,height:950},reducedMotion:'reduce'})
 page.setDefaultTimeout(6000)
 const errors=[]
 page.on('pageerror',e=>errors.push(e.message))
 await page.addInitScript(()=>location.hostname==='fixture.local'&&sessionStorage.setItem('erp-next-token','fixture'))
 const button=(name,root=page)=>root.getByRole('button',{name,exact:true})
 const dialog=name=>page.getByRole('dialog',{name,exact:true})
 try{
  const permissions=['contract:read','contract:write','file:read','file:upload','customer:read','customer:write','partner:read','partner:write','project:read']
  const filters=['missing','present','pending_blank','cancelled','']
  const rows=filters.slice(0,4).map((key,i)=>({
   id:i+1,title:'合同'+(i+1),contract_no:'C'+(i+1),service_types:'maintenance',
   project_count:2,project_nos:'P1 / P2',file_count:i===1?1:0,
   blank_batch:i===2?'batch':null,cancelled_at:i===3?'2026-12-01':null
  }))
  const files=[],numberLogs=[],changes=[]
  let created,reserved=0
  await page.addInitScript(()=>Object.defineProperty(navigator,'clipboard',{value:{writeText:async value=>{window.copied=value}}}))
  page.on('dialog',async d=>{
   assert.match(d.message(),/^确认(移除合同附件|保存合同)/)
   await d.accept()
  })
  await page.route('**/*',async route=>{
   const req=route.request(),url=new URL(req.url())
   if(url.origin!=='http://fixture.local')return route.abort()
   if(!url.pathname.startsWith('/next-api/'))return route.fulfill({path:path.join(dist,url.pathname)})
   const p=url.pathname.slice(9),method=req.method()
   const json=value=>route.fulfill({json:value})
   const list=items=>json({items,total:items.length,page:1,pageSize:Number(url.searchParams.get('pageSize'))||20})
   if(p==='/bootstrap/status')return json({initialized:true})
   if(p==='/auth/me')return json({displayName:'测试',permissions})
   if(p==='/business/contracts/page'){
    const filter=url.searchParams.get('attachment')||''
    return list(filter?rows.filter((_,i)=>filters[i]===filter):rows)
   }
   if(p.endsWith('/page'))return list([])
   if(p==='/business/contracts/1')return json({...rows[0],files,numberLogs,projects:[],serviceTypes:['maintenance']})
   if(p==='/business/contracts/2')return json(rows[1])
   if(p==='/files'&&method==='POST'){
    assert.ok(req.postDataBuffer().includes('scan.pdf'))
    return json({id:77})
   }
   if(p==='/business/contracts/1/files'&&method==='POST'){
    assert.deepEqual(req.postDataJSON(),{fileId:77,fileType:'contract'})
    files.push({id:8,file_id:77,original_name:'scan.pdf',file_type:'contract'})
    rows[0].file_count=1
    return json(files[0])
   }
   if(p==='/business/contracts/1/files/8'&&method==='DELETE'){
    files.pop()
    rows[0].file_count=0
    return json({deleted:true})
   }
   if(p.endsWith('/number-reservations/check')){
    assert.equal(url.searchParams.get('purpose'),'contract')
    const normalized=url.searchParams.get('number')
    return json(normalized===rows[1].contract_no?
     {normalized,available:false,conflictType:'contract',conflictId:2,conflictTitle:'合同2'}:{normalized,available:true})
   }
   if(p.endsWith('/number-reservations')&&method==='POST')return json({id:String(++reserved),number:'AUTO-'+reserved,serviceType:'maintenance'})
   if(p.startsWith('/business/contracts/1/')&&p.endsWith('-number')&&method==='POST'){
    const body=req.postDataJSON(),swap=p.endsWith('/swap-number')
    changes.push(body)
    const old=rows[0].contract_no
    rows[0].contract_no=swap?rows[1].contract_no:body.newContractNo
    if(swap)rows[1].contract_no=old
    numberLogs.unshift({id:changes.length,action:swap?'swap':'change',old_contract_no:old,new_contract_no:rows[0].contract_no,reason:body.reason,actor_name:'测试'})
    return json(swap?{contractA:rows[0],contractB:rows[1]}:rows[0])
   }
   if(method==='POST'&&['/business/customers','/business/partners'].includes(p))
    return json({...req.postDataJSON(),id:p.endsWith('customers')?51:52,status:'active'})
   if(method==='POST'&&p==='/business/contracts'){
    created=req.postDataJSON()
    return json({id:5,title:created.title,contract_no:created.manualContractNo})
   }
   if(p==='/business/contracts/5')return json({id:5,title:created.title,contract_no:created.manualContractNo,serviceTypes:['maintenance'],projects:[],files:[]})
   return json([])
  })
  const url='http://fixture.local/next.html#/business/contracts'
  await page.goto(url)
  const table=page.locator('tbody')
  const badge=table.locator('.attachment-status.missing')
  await badge.waitFor()
  assert.equal(await badge.innerText(),'缺附件')
  assert.ok(await badge.evaluate(el=>{
   const probe=document.createElement('span')
   probe.style.backgroundColor='var(--erp-warning-soft)'
   el.append(probe)
   const bg=getComputedStyle(probe).backgroundColor
   probe.remove()
   return bg!=='rgba(0, 0, 0, 0)'&&bg===getComputedStyle(el).backgroundColor
  }))
  for(const [i,label] of ['缺附件','已有附件','待寄回','已注销','全部状态'].entries()){
   const option=button(label,page.getByRole('group',{name:'附件状态'}))
   const loaded=page.waitForResponse(r=>r.url().includes('/contracts/page')&&(new URL(r.url()).searchParams.get('attachment')||'')===filters[i])
   await option.click()
   await loaded
   await page.waitForFunction(count=>document.querySelectorAll('tbody tr').length===count,i===4?4:1)
   await table.locator('tr').nth(i===4?3:0).getByText('合同'+Math.min(i+1,4),{exact:true}).waitFor()
   assert.equal(await table.locator('tr').count(),i===4?4:1)
   assert.equal(await option.getAttribute('aria-pressed'),'true')
  }
  const row=table.locator('tr').first()
  assert.equal(await row.getByTitle('P1 / P2').innerText(),'2 个')
  await row.getByTitle('复制 C1').click()
  assert.equal(await page.evaluate(()=>window.copied),'C1')
  await button('查看详情',row).click()
  const panel=page.locator('.attachments-panel')
  await panel.locator('.file-dropzone').waitFor()
  await page.setViewportSize({width:390,height:850})
  await button('拍摄合同附件',panel).click()
  await button('改用系统相机拍照').waitFor()
  await button('取消拍摄').click()
  await page.setViewportSize({width:1500,height:950})
  await panel.locator('input[type=file]:not([capture])').setInputFiles({name:'scan.pdf',mimeType:'application/pdf',buffer:Buffer.from('%PDF-1.4')})
  await button('上传所选附件（1 份）',panel).click()
  await panel.getByText('scan.pdf',{exact:true}).first().waitFor()
  await button('删除',panel).click()
  await panel.getByText('暂无合同附件。').waitFor()
  assert.equal(files.length,0)
  const modal=dialog('调整合同编号')
  for(const swap of [false,true]){
   await button('调整编号').click()
   const input=modal.getByPlaceholder('输入新合同编号')
   await input.fill(swap?'C2':'C9')
   await input.blur()
   if(swap)await button('切换到互换编号并选中该合同',modal).click()
   else await modal.getByText('该编号可用').waitFor()
   await modal.getByPlaceholder(/例如/).fill(swap?'录反':'校正')
   const action=swap?'互换编号':'调整编号'
   await button(action,modal).click()
   assert.equal(changes.length,Number(swap))
   await button('确认'+action,modal).click()
   await modal.waitFor({state:'hidden'})
   await page.getByRole('dialog',{name:swap?/C2 · 合同详情/:/C9 · 合同详情/}).waitFor()
  }
  assert.deepEqual(changes,[{newContractNo:'C9',reason:'校正'},{targetContractId:2,reason:'录反'}])
  await button('调整编号').click()
  await modal.locator('summary').click()
  await modal.getByText('C9 → C2').waitFor()
  await modal.getByText('C1 → C9').waitFor()
  await page.goto('about:blank')
  await page.goto(url)
  await button('＋ 新建合同').click()
  const form=dialog('新建合同')
  await form.locator('input[disabled][value="AUTO-1"]').waitFor()
  await button('指定线下已用编号').click()
  await button('自动领号').click()
  await form.locator('input[disabled][value="AUTO-2"]').waitFor()
  await button('指定线下已用编号').click()
  const manual=form.getByPlaceholder('可填写往年或自定义编号')
  await manual.fill('C9')
  await manual.blur()
  await form.getByRole('status').filter({hasText:'合同2'}).waitFor()
  await manual.fill('C5')
  await manual.blur()
  await form.getByText('该编号可用').waitFor()
  await form.getByLabel('合同名称',{exact:true}).fill('线下补录')
  for(const kind of ['甲方','中间人']){
   const name='新增'+kind
   await form.getByLabel('搜索并选择'+kind).fill(name)
   await button('直接新建“'+name+'”').click()
   await button('?????'+name+'?').waitFor({state:'hidden'})
  }
  await button('✓ 创建合同',form).click()
  await form.waitFor({state:'hidden'})
  assert.equal(created.manualContractNo,'C5')
  assert.equal(created.numberReservationId,undefined)
  assert.equal(Number(created.customerId),51)
  assert.equal(Number(created.partnerId),52)
  assert.deepEqual(errors,[])
  console.log(path.basename(__filename),'passed')
 }catch(e){
  console.error(errors,(await page.locator('body').innerText()).slice(-400))
  throw e
 }finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
