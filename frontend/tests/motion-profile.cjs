// Profile the built ERP Next entry against a loopback-only server using synthetic records.
// Not field telemetry, INP, a device benchmark or a real network.
const fs=require('node:fs'),path=require('node:path'),http=require('node:http'),assert=require('node:assert/strict');
const {chromium}=require('playwright');
const dist=path.resolve(process.env.DIST_DIR||path.join(__dirname,'../dist'));
const types={'.html':'text/html;charset=UTF-8','.js':'text/javascript','.css':'text/css','.svg':'image/svg+xml','.woff2':'font/woff2','.png':'image/png'};
const p95=ns=>ns.length?Number([...ns].sort((a,b)=>a-b)[Math.ceil(ns.length*.95)-1].toFixed(2)):null;
async function run(){
 let counter=0;const reservations=new Set();const permissions=['workspace:read','contract:read','contract:write','customer:read','project:read','employee:read','partner:read'];
 const server=http.createServer((req,res)=>{const u=new URL(req.url,'http://localhost'),p=u.pathname;
  if(p.startsWith('/next-api/')){const route=p.slice('/next-api'.length),json=(body,code=200)=>{res.writeHead(code,{'Content-Type':'application/json','Cache-Control':'no-store'});res.end(JSON.stringify(body))};
   if(route==='/bootstrap/status')return json({initialized:true});if(route==='/auth/me')return json({id:1,displayName:'动效样本',permissions});
   if(req.method==='POST'&&route.endsWith('/number-reservations')){const id=String(++counter);reservations.add(id);return json({id,number:'SIM-'+id,serviceType:'maintenance'})}
   if(req.method==='DELETE'&&route.includes('/number-reservations/')){reservations.delete(route.split('/').pop());return json({})}
   if(req.method!=='GET')return json({detail:'Write not permitted'},405);
   if(route==='/business/overview')return json({asOfDate:'2026-12-01',totalContracts:0,totalMaintenanceContracts:0,otherServiceContracts:0});
   if(route.endsWith('/page'))return json({items:[],total:0,page:1,pageSize:20});return json([]);
  }
  const filename=path.resolve(dist,'.'+p);if(!filename.startsWith(dist+path.sep)||!fs.existsSync(filename)||!fs.statSync(filename).isFile()){res.writeHead(404);return res.end()}
  res.writeHead(200,{'Content-Type':types[path.extname(filename)]||'application/octet-stream','Cache-Control':p.includes('/assets/')?'public,max-age=31536000,immutable':'no-cache','Content-Security-Policy':"default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' blob: data:; font-src 'self' data:; connect-src 'self'"});fs.createReadStream(filename).pipe(res);
 });await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
 let browser;try{browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--no-sandbox']});const results=[];
 for(const width of (process.env.PROFILE_WIDTHS||'1280,390').split(',').map(Number))for(const cpu of (process.env.PROFILE_CPU||'1,4').split(',').map(Number))for(const reducedMotion of ['no-preference','reduce']){
  const ctx=await browser.newContext({viewport:{width,height:850},hasTouch:width<768,reducedMotion});const page=await ctx.newPage();page.setDefaultTimeout(10000);
  await page.addInitScript(()=>{sessionStorage.setItem('erp-next-token','synthetic-motion');window.__long=[];try{new PerformanceObserver(list=>list.getEntries().forEach(x=>window.__long.push([x.startTime,x.duration]))).observe({type:'longtask',buffered:true})}catch{} });
  const cdp=await ctx.newCDPSession(page);await cdp.send('Emulation.setCPUThrottlingRate',{rate:cpu});const url='http://127.0.0.1:'+server.address().port+'/next.html#';
  const stats=()=>page.evaluate(()=>{const assets=performance.getEntriesByType('resource').filter(x=>/\.(js|css)$/.test(new URL(x.name).pathname));return {assets:assets.length,jsCssDecodedBytes:assets.reduce((a,b)=>a+b.decodedBodySize,0),transferBytes:assets.reduce((a,b)=>a+b.transferSize,0),servedFromBrowserCache:assets.filter(x=>!x.transferSize&&x.decodedBodySize>0).length,longTasks:window.__long.length}});
  const loads=[];for(let i=0;i<2;i++){await page.goto(url+'/overview');if(i)await page.reload();await page.locator('.workspace:visible').waitFor();await page.waitForLoadState('networkidle');loads.push(await stats())}
  await page.goto(url+'/business/contracts');const create=page.getByRole('button',{name: /新建(?:合同)?$/}).first();await create.waitFor();const samples=[];
  for(let j=0;j<3;j++){
   await page.evaluate(()=>{window.__motionSample=new Promise(resolve=>{document.addEventListener('click',()=>{const start=performance.now(),frames=[],seen={};let prev=null;function step(now){if(prev!=null)frames.push(now-prev);prev=now;const panel=document.querySelector('dialog[open] .erp-dialog-panel');if(panel){if(seen.dom==null){seen.dom=now-start;seen.duration=getComputedStyle(panel).animationDuration;seen.backdrop=getComputedStyle(panel.closest('dialog'),'::backdrop').backdropFilter}if(seen.feedback==null&&Number(getComputedStyle(panel).opacity)>.1)seen.feedback=now-start}if(now-start<620)requestAnimationFrame(step);else resolve({dom:seen.dom,feedback:seen.feedback,duration:seen.duration,backdrop:seen.backdrop,frames,longTasks:window.__long.filter(x=>x[0]>=start).map(x=>x[1])})}requestAnimationFrame(step)},{once:true,capture:true})})});
   await create.click();const sample=await page.evaluate(()=>window.__motionSample);assert.ok(sample.feedback!=null,'form never became visible');const dlg=page.locator('dialog.erp-dialog[open]').last();await dlg.getByRole('button',{name:'取消',exact:true}).click();await dlg.waitFor({state:'hidden'});samples.push(sample);
  }
  results.push({width,cpu,reducedMotion,cold:loads[0],warm:loads[1],panel:samples[0].duration,backdrop:samples[0].backdrop,clickToVisibleMs:samples.map(s=>Math.round(s.feedback)),frameIntervalP95:p95(samples.flatMap(s=>s.frames)),interactionLongTasks:samples.flatMap(s=>s.longTasks)});await ctx.close();
 }
 assert.equal(reservations.size,0,'reservation leak');console.log(JSON.stringify({browser:browser.version(),samples:results},null,2))
 }finally{await browser?.close();await new Promise(resolve=>server.close(resolve))}
}run().catch(e=>{console.error(e);process.exitCode=1})
