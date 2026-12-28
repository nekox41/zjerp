// Run against the production /next.html build. No external network or live accounts.
const {chromium} = require('playwright')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const evidence = process.env.THEME_SCREENSHOTS
const widths = [1440, 1280, 1024, 768, 390, 320]
const entries = [
  {id:1, contract_no:'ZJWB-2026-001', title:'科创园消防设施维护保养合同（包含园区一至三期及配套办公楼）', service_type:'maintenance', amount:12500.48},
  {id:2, contract_no:'ZJJC-2026-003', title:'新城商业综合体消防检测', customer_name:'虚构试点单位', service_type:'fire_inspection', amount:24600},
]
function luminance(rgb) {
  const a = rgb.map(x => x / 255).map(x => x <= 0.04045 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4)
  return .2126 * a[0] + .7152 * a[1] + .0722 * a[2]
}
async function contrast(locator, label, which='color', min=4.5) {
  const [fg,bg] = await locator.evaluate((el, prop) => {
    const parse = css => css.match(/[\d.]+/g).map(Number)
    const bg = [255,255,255]
    const ancestors = []
    for (let p=el;p;p=p.parentElement) ancestors.unshift(p)
    for (const p of ancestors) {
      const c = parse(getComputedStyle(p).backgroundColor), alpha=c[3]??1
      for(let i=0;i<3;i++) bg[i]=c[i]*alpha+bg[i]*(1-alpha)
    }
    return [parse(getComputedStyle(el)[prop]),bg]
  }, which)
  const [lo,hi] = [luminance(fg.slice(0,3)),luminance(bg)].sort((a,b)=>a-b)
  const ratio=(hi+.05)/(lo+.05)
  assert.ok(ratio>=min, label+' contrast '+ratio.toFixed(2)+' < '+min)
  return Number(ratio.toFixed(2))
}
async function run() {
  if(evidence) fs.mkdirSync(evidence,{recursive:true})
  const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH})
  try {
    for (const width of widths) {
      const mobile=width<768
      const page=await browser.newPage({viewport:{width,height:840},colorScheme:'light',reducedMotion:'reduce'})
      page.setDefaultTimeout(7000)
      let failNextList=false, photoUploads=0
      const errors=[];page.on('pageerror',e=>errors.push(e.message))
      await page.addInitScript(()=>sessionStorage.setItem('erp-next-token','synthetic-theme'))
      await page.route('**/*',async route=>{
        const url=new URL(route.request().url())
        if(url.origin!=='http://fixture.local') return route.abort()
        if(!url.pathname.startsWith('/next-api/')) return route.fulfill({path:path.join(__dirname,'../dist',url.pathname)})
        const p=url.pathname.slice(9)
        if(p==='/files'&&route.request().method()==='POST'){
          photoUploads++;return route.fulfill({json:{id:10}})
        }
        if(p==='/service-workflow/photo-batches/31/photos'&&route.request().method()==='POST'){
          assert.equal(route.request().postDataJSON().fileId,10);return route.fulfill({json:{id:11}})
        }
        assert.equal(route.request().method(),'GET','fixture only permits reads and synthetic photo upload: '+p)
        const json=data=>route.fulfill({json:data})
        if(p==='/bootstrap/status')return json({initialized:true})
        if(p==='/auth/me')return json({displayName:'主题测试',permissions:['workspace:read','contract:read','contract:write','partner:read','project:read','service:read','report:photo:read','report:photo:write','file:upload']})
        if(p==='/service-workflow/projects')return json([{id:1,project_no:'P1',name:'模拟项目'}])
        if(p==='/service-workflow/projects/1/work-packages')return json([{id:21,package_no:'WP1',title:'模拟工作包'}])
        if(p==='/service-workflow/work-packages/21/photo-batches')return json([{id:31,title:'模拟照片',photo_count:0,visit_date:'2026-12-01',status:'collecting'}])
        if(p==='/service-workflow/photo-batches/31')return json({id:31,title:'模拟照片',visit_date:'2026-12-01',status:'collecting',photos:[]})
        if(p==='/business/overview')return json({asOfDate:'2026-12-01',totalContracts:2,totalMaintenanceContracts:1,otherServiceContracts:1})
        if(p==='/business/contracts'||p==='/business/contracts/page'){
          if(failNextList){failNextList=false;return route.fulfill({status:503,json:{detail:'模拟服务暂不可用'}})}
          return json(p.endsWith('/page')?{items:entries,total:entries.length,page:1,pageSize:20}:entries)
        }
        if(p==='/business/contracts/1')return json({...entries[0],files:[],projects:[],serviceTypes:['maintenance']})
        return json([])
      })
      const visit=async hash=>{await page.goto('http://fixture.local/next.html#/'+hash);await page.locator('.workspace').waitFor()}
      const shot=async key=>{if(evidence) await page.screenshot({path:path.join(evidence,width+'-'+key+'.png')})}
      const noOverflow=async()=>assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1),'page overflow at '+width)
      const theme=async value=>page.waitForFunction(v=>document.documentElement.dataset.erpTheme===v,value)
      await visit('overview')
      const notes={}
      for(const appearance of ['light','dark']){
        await page.emulateMedia({colorScheme:appearance});await theme(appearance)
        // Statistics and navigation have separate mobile compositions.
        if(!mobile){
          await visit('overview');await theme(appearance)
          await page.locator('.overview-heading p').waitFor()
          notes[appearance+'-nav']=await contrast(page.locator('.side-caption').first(),'side caption')
          notes[appearance+'-stat']=await contrast(page.locator('.overview-heading p'),'statistics caption')
          if(width===1440)await shot(appearance+'-overview')
        }
        await visit('business/contracts');await theme(appearance)
        const tab=page.getByRole('tab',{selected:true}).first()
        await tab.waitFor()
        notes[appearance+'-tab']=await contrast(tab,'selected contract tab')
        await noOverflow()
        const input=page.getByLabel('搜索合同',{exact:true})
        await input.waitFor()
        notes[appearance+'-field-border']=await contrast(input,'input boundary','borderTopColor',3)
        const search=page.getByRole('button',{name:'搜索',exact:true})
        const size=mobile?44:38
        for(const control of [input,search]) assert.ok((await control.boundingBox()).height>=size)
        if(!mobile){
          const create=page.getByRole('button',{name:'＋ 新建合同',exact:true});await create.waitFor()
          assert.equal((await create.boundingBox()).height,(await input.boundingBox()).height,'primary and input must align')
          notes[appearance+'-primary']=await contrast(create,'primary button')
        }
        if(width>=1024){
          const th=page.locator('.contract-table th').first()
          notes[appearance+'-th']=await contrast(th,'table header')
          assert.equal(await th.evaluate(el=>getComputedStyle(el).fontSize),'12px')
          assert.equal(await page.locator('.contract-money').first().evaluate(el=>getComputedStyle(el).textAlign),'right')
        }
        if(width<1024)assert.ok(await page.locator('.archive-card-name:visible').first().isVisible())
        await input.focus();await page.keyboard.press('Tab')
        assert.ok(await search.evaluate(el=>el===document.activeElement&&el.matches(':focus-visible')&&getComputedStyle(el).outlineStyle!=='none'))
        notes[appearance+'-focus']=await contrast(search,'keyboard focus','outlineColor',3)
        const prev=page.getByRole('button',{name:'上一页',exact:true});assert.ok(await prev.isDisabled())
        notes[appearance+'-disabled']=await contrast(prev,'disabled previous page')
        const pending=page.locator('.contract-pending-tag:visible').first();await pending.waitFor()
        notes[appearance+'-status']=await contrast(pending,'pending status')
        if(width===1440||width===390)await shot(appearance+'-directory')
        await page.getByRole('button',{name:'查看详情',exact:true}).first().click()
        const dialog=page.getByRole('dialog');await dialog.waitFor()
        notes[appearance+'-dialog']=await contrast(dialog.locator('.contract-detail-head h3'),'dialog heading')
        await noOverflow()
        if(width===1440||width===390)await shot(appearance+'-detail')
        await dialog.getByRole('button',{name:'关闭',exact:true}).click()
        await dialog.waitFor({state:'hidden'})
        if(mobile){
          await page.locator('.m-card-code:visible').first().click()
          const saved=page.getByRole('status').filter({hasText:'已复制合同编号'})
          await saved.waitFor(); notes[appearance+'-success']=await contrast(saved,'copy feedback')
        }
        failNextList=true;await search.click()
        const alert=page.getByRole('alert').filter({hasText:'模拟服务暂不可用'})
        await alert.waitFor();notes[appearance+'-error']=await contrast(alert,'failed read feedback')
        await search.click();await alert.waitFor({state:'hidden'})
        if(width===1440||width===390){
          await visit('service-workflow/1')
          await page.getByRole('button',{name:'照片批次',exact:true}).click()
          await page.getByRole('button',{name:'打开',exact:true}).click()
          const label=page.locator('label.erp-file-action').filter({hasText:'批量导入照片'})
          const file=label.locator('input[type="file"]')
          await label.waitFor()
          notes[appearance+'-upload']=await contrast(label,'photo import label')
          assert.ok((await label.boundingBox()).height>=size)
          await file.focus()
          assert.ok(await label.evaluate(el=>el.matches(':focus-within')&&getComputedStyle(el).outlineStyle==='solid'))
          // Native keyboard activation uses a live file picker; synthetic bytes stay in fixture only.
          const [picker]=await Promise.all([page.waitForEvent('filechooser'),page.keyboard.press('Space')])
          await picker.setFiles({name:'fixture.png',mimeType:'image/png',buffer:Buffer.from('synthetic')})
          await page.getByText('已导入 1 张照片',{exact:false}).waitFor()
          assert.equal(photoUploads,appearance==='light'?1:2)
          const switcher=page.getByRole('switch').filter({visible:true})
          if(await switcher.count())assert.ok((await switcher.first().boundingBox()).height>=size)
          await noOverflow()
          await shot(appearance+'-upload')
        }
      }
      // A manual override must survive both reload and an OS change.
      if(width===1440){
        await page.getByRole('switch',{name:'切换浅色主题'}).filter({visible:true}).first().click()
        await theme('light');await page.reload();await theme('light')
        assert.equal(await page.evaluate(()=>localStorage.getItem('erp-next-theme')),'light')
        await page.emulateMedia({colorScheme:'light'});await page.emulateMedia({colorScheme:'dark'});await theme('light')
        await page.getByRole('switch',{name:'切换深色主题'}).filter({visible:true}).first().click()
        await theme('dark')
      }
      assert.deepEqual(errors,[]);console.log(width,notes);await page.close()
    }
  } finally { await browser.close() }
}
run().catch(e=>{console.error(e);process.exitCode=1})
