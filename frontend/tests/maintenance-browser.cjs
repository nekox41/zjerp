// Run after build:prod with Playwright available. All network requests use local fixtures.
const {chromium} = require('playwright')
const assert = require('node:assert/strict')
const path = require('node:path')
const contracts = [1,2].map(id=>({id,contract_no:'C'+id,title:'合同'+id,starts_on:'2026-01-01',ends_on:'2026-12-31'}))
const project = {id:1,project_no:'P1',name:'测试项目',service_type:'maintenance',contracts,
  planned_start:'2026-01-01',planned_end:'2026-12-31',manager_name:'李亚',manager_phone:'13800000000'}
const cards = {contractId:1,nextCode:'0000001',cards:[],materials:[{id:7,file_id:71,title:'工程师测试资料',original_name:'test.pdf'}],recommendedMaterials:[]}
async function run() {
  const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH})
  const page=await browser.newPage()
  const errors=[]
  page.on('pageerror',e=>errors.push(e.message))
  page.setDefaultTimeout(5000)
  let writes=0,reads=0,contacts=0,canWrite=true
  let release
  const attachments=[]
  const slow=new Promise(resolve=>{release=resolve})
  await page.route('**/*', async route=>{
    const req=route.request(),url=new URL(req.url())
    if(url.origin!=='http://fixture.local') return route.abort()
    if(!url.pathname.startsWith('/next-api/')) return route.fulfill({path:path.join(__dirname,'../dist',url.pathname)})
    const p=url.pathname.slice(9)
    const json=value=>route.fulfill({json:value})
    const fail=()=>route.fulfill({status:503,json:{detail:'模拟断线'}})
    if(p==='/business/contracts')return json(contracts)
    if(p==='/business/contracts/1')return json({...contracts[0],files:attachments,serviceTypes:['maintenance'],customer_name:'测试甲方',amount:12000})
    if(p==='/files'&&req.method()==='POST')return json({id:77})
    if(p==='/files/77/download'){
      assert.equal(url.searchParams.get('preview'),'true')
      assert.equal(req.headers().authorization,'Bearer fixture')
      return route.fulfill({contentType:'application/pdf',body:'%PDF-1.4'})
    }
    if(p==='/business/contracts/1/files'&&req.method()==='POST'){
      assert.deepEqual(req.postDataJSON(),{fileId:77,fileType:'contract'})
      attachments.push({id:42,file_id:77,original_name:'测试合同.pdf',file_type:'contract'})
      return json(attachments[0])
    }
    if(p==='/business/contracts/1/files/42'&&req.method()==='DELETE'){
      attachments.pop()
      return json({deleted:true})
    }
    if(p==='/bootstrap/status')return json({initialized:true})
    if(p==='/auth/me')return json({displayName:'测试',permissions:['workspace:read','contract:read','contract:write','maintenance:read','project:read','file:read','file:upload','partner:read',...(canWrite?['project:write']:[])]})
    if(p==='/business/projects/1/maintenance')return json({contractHistory:contracts})
    if(p==='/maintenance/projects/1/contracts/1')return json({...cards,project_name:project.name,starts_on:project.planned_start,ends_on:project.planned_end,contract_no:'C1'})
    if(p==='/maintenance/projects/1')return json(project)
    if(p==='/maintenance/projects'||p==='/business/projects')return json([project])
    if(p==='/maintenance/contacts')return ++contacts===1?fail():json([{id:9,name:'甲',active:true,phone:'13800000001'}])
    if(p==='/maintenance/projects/1/preview')assert.equal(req.postDataJSON().leader,'李亚')
    if(p==='/files/71/download')assert.equal(url.searchParams.get('preview'),'true')
    if(p==='/maintenance/projects/1/preview'||p==='/files/71/download')return route.fulfill({contentType:'application/pdf',body:'%PDF-1.4'})
    if(p==='/maintenance/projects/1/cards'){
      if(req.method()==='POST'){
        writes++
        const data=req.postDataJSON()
        assert.equal(data.contractId,2)
        assert.equal(data.leader,'李亚')
        assert.equal(data.phone,'0371-12345678转123')
        return json({code:'0000099',contract_id:2})
      }
      return ++reads===2?fail():json(cards)
    }
    if(p==='/tools/pdf-color-split'){
      const name=req.postDataBuffer().includes('first.pdf')?'first':'second'
      if(name==='first')await slow
      return json({jobId:name,fileName:name+'.pdf',totalPages:1,bwPageCount:1,colorPageCount:0,bwPageNumbers:[1],colorPageNumbers:[],hasBw:true,bwFileName:name+'-bw.pdf'})
    }
    return json([])
  })
  await page.addInitScript(()=>location.hostname==='fixture.local'&&sessionStorage.setItem('erp-next-token','fixture'))
  const visit=async hash=>{await page.goto('about:blank');await page.goto('http://fixture.local/next.html#/'+hash)}
  const button=name=>page.getByRole('button',{name,exact:true}).first()
  const fits=async()=>assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth && [...document.querySelectorAll('.wizard-fields')].every(e=>e.scrollWidth<=e.clientWidth+1)))
  try {
    await visit('partner-maintenance/links/1')
    const zone=page.locator('.pm-attachments .file-dropzone')
    await zone.waitFor()
    await zone.evaluate(el=>{
      const dataTransfer=new DataTransfer()
      dataTransfer.items.add(new File(['%PDF-1.4'],'测试合同.pdf',{type:'application/pdf'}))
      el.dispatchEvent(new DragEvent('drop',{dataTransfer,bubbles:true,cancelable:true}))
    })
    await button('上传 1 个附件').click()
    const remove=page.locator('.pm-delete')
    await remove.waitFor()
    page.once('dialog',d=>d.dismiss())
    await remove.click()
    assert.equal(attachments.length,1)
    page.once('dialog',d=>d.accept())
    await remove.click()
    await remove.waitFor({state:'detached'})
    assert.equal(attachments.length,0)
    attachments.push({id:42,file_id:77,original_name:'测试合同扫描件'.repeat(12)+'.PDF',file_type:'contract'})
    await visit('business/contracts')
    await button('查看详情').click()
    const row=page.locator('.contract-file-row')
    await row.waitFor()
    for(const width of [1280,320]){
      await page.setViewportSize({width,height:740})
      assert.ok(await row.evaluate(el=>el.scrollWidth<=el.clientWidth+1))
    }
    const [pdf]=await Promise.all([page.waitForEvent('popup'),button('新窗口预览').click()])
    await pdf.waitForURL(/^blob:/,{waitUntil:'commit'})
    assert.ok(await row.getByText('下载').isVisible())
    await pdf.close()
    attachments.pop()
    await page.setViewportSize({width:1280,height:740})
    await visit('business/contracts')
    await button('快速生成合同').click()
    await page.locator('.draft-results button').first().click()
    await page.locator('.draft input').first().waitFor()
    assert.equal(await page.locator('.draft input').first().inputValue(),'C1')
    await visit('business/contracts')
    await button('快速生成合同').click()
    await button('填写空白草稿').click()
    await page.locator('.draft input').first().waitFor()
    assert.equal(await page.locator('.draft input').first().inputValue(),'')
    await page.setViewportSize({width:320,height:730})
    await visit('business/projects/maintenance/1')
    const [material] = await Promise.all([page.waitForEvent('popup'), button('预览 / 打印').click()])
    await material.waitForURL(/^blob:/, {waitUntil:'commit'})
    assert.equal(await page.locator('iframe').count(),0)
    await material.close()
    await button('＋ 生成维保卡').click()
    await button('重试读取联系人').click()
    await page.locator('.card-form select').first().selectOption('2')
    const contactsSelect=page.locator('.phone-picker select')
    await contactsSelect.selectOption('9')
    await page.locator('.phone-input-wrap input').fill('0371-12345678转123')
    assert.equal(await contactsSelect.inputValue(),'')
    await fits()
    await page.locator('.wizard-next-btn').click()
    await page.locator('.card-form textarea').fill('消火栓系统')
    const [preview] = await Promise.all([page.waitForEvent('popup'), button('预览 PDF').click()])
    await preview.waitForURL(/^blob:/, {waitUntil:'commit'})
    assert.equal(await page.locator('.card-form iframe').count(),0)
    await preview.close()
    await page.locator('.card-form textarea').fill('消火栓系统、消防广播')
    await page.getByText(/表单已变更/).waitFor()
    await fits()
    await page.locator('.wizard-next-btn').click()
    await page.getByText(/已归档维保卡，编号：0000099/).waitFor()
    await button('重新读取列表').click()
    await button('重新读取列表').waitFor({state:'hidden'})
    assert.equal(writes,1)
    await page.setViewportSize({width:375,height:800})
    await visit('partner-maintenance/maintenance/1')
    await button('维保卡 / 附带资料').click()
    await page.locator('.cards input[type=file]').setInputFiles({name:'review.pdf',mimeType:'application/pdf',buffer:Buffer.from('%PDF-1.4')})
    await page.locator('iframe[title="待上传原件"]').waitFor()
    await fits()
    await page.setViewportSize({width:1280,height:900})
    canWrite=false
    await visit('business/projects/maintenance/1')
    await page.locator('.cards').waitFor()
    assert.equal(await button('＋ 生成维保卡').count(),0)
    await visit('pdf-color-split')
    const input=page.locator('.pdf-dropzone input')
    const pick=name=>input.setInputFiles({name,mimeType:'application/pdf',buffer:Buffer.from('%PDF-1.4')})
    await pick('first.pdf')
    await pick('second.pdf')
    await page.getByText('second-bw.pdf').waitFor()
    const done=page.waitForResponse(r=>r.url().endsWith('pdf-color-split'))
    release()
    await done
    await page.locator('.output-meta').first().getByText('second-bw.pdf').waitFor()
    await page.locator('.sens-btn').nth(1).click()
    assert.equal(await page.locator('.output-meta').count(),0)
    assert.deepEqual(errors,[])
    console.log('ERP Next routes passed')
  } catch(e) {
    console.log(errors, (await page.locator('body').innerText()).slice(-550))
    throw e
  } finally { await browser.close() }
}
run().catch(e=>{console.error(e);process.exitCode=1})
