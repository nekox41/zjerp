import {inject,nextTick,onBeforeUnmount} from 'vue'

// sessionStorage is per tab. Only the opaque route-session and entry IDs are in history;
// no tokens, form drafts, API records or names are copied to the URL or localStorage.
const OWNER='erp-next-view-owner', BUCKET='erp-next-views'
let active=null,entry=null,views={}
const uid=()=>crypto.randomUUID?.() || Array.from(crypto.getRandomValues(new Uint32Array(4))).join('-')
const read=key=>{try{return JSON.parse(sessionStorage.getItem(key))}catch{return null}}
function persist(){try{sessionStorage.setItem(BUCKET,JSON.stringify(views))}catch{/* private storage or quota; in-memory navigation still works */}}
export function forgetViews(){active=null;entry=null;views={};sessionStorage.removeItem(OWNER);sessionStorage.removeItem(BUCKET)}
export function startViews(identity,fresh=false){
 const owner=String(identity.id??identity.username??''),saved=read(OWNER)
 if(fresh||!saved||saved.owner!==owner){forgetViews();active={owner,epoch:uid()};sessionStorage.setItem(OWNER,JSON.stringify(active))}
 else{active=saved;views=read(BUCKET)||{}}
}
export function isThisSession(st){return !!active&&st?.erpEpoch===active.epoch}
export function enterView(st=null){
 entry=isThisSession(st)&&typeof st.viewId==='string'?st.viewId:uid()
 if(!views[entry]){views[entry]={};while(Object.keys(views).length>64)delete views[Object.keys(views)[0]];persist()}
 return entry
}
export function viewStamp(){return {erpEpoch:active?.epoch,viewId:entry}}
export function currentViewKey(){return entry}
// Explicitly whitelist shareable non-sensitive enum filters on an incoming deep link.
export function deepLinkSeed(hash){
 const query=new URLSearchParams(hash.split('?')[1]||''),out={}
 for(const key of ['serviceType','status','type','delivery','cardStatus']){const v=query.get(key);if(v&&/^[a-z_]{1,40}$/.test(v))out[key]=v}
 for(const key of ['page','pageSize']){const n=Number(query.get(key));if(Number.isSafeInteger(n)&&n>0&&(key==='page'?n<=1000000:[10,20,50,100].includes(n)))out[key]=n}
 return out
}
export function useRouteList(name,fields){
 const context=inject('route-entry',null),id=context?.(),saved=views[id]?.[name]||{},seed=Object.keys(saved).length?saved:deepLinkSeed(location.hash)
 const record=()=>id&&id===entry&&views[id]
 function write(patch){if(!record())return;views[id][name]={...views[id][name],...patch};persist()}
 for(const [k,field] of Object.entries(fields)){
  const value=seed[k];if(typeof value==='string'&&value.length<=4000)field.value=value
 }
 let pending=!!(saved.focus||saved.y),cancelled=false
 function setFocus(id){write({focus:Number(id)||null,y:Math.max(0,Math.round(window.scrollY))})}
 function capture(query=null){if(!record())return;const data={};for(const [key,field] of Object.entries(fields)){const value=query===null?field.value:(query.get(key)??'');data[key]=String(value??'').slice(0,4000)};write(data)}
 function savePosition(){write({y:Math.max(0,Math.round(window.scrollY))})}
 function focusResult(id){
  setFocus(id);void nextTick(()=>{if(!record())return;const row=[...document.querySelectorAll('[data-route-row]')].find(el=>el.dataset.routeRow===String(id)&&el.getClientRects().length);const el=row||document.querySelector('.content h3,.content h2');if(el){if(!row)el.tabIndex=-1;el.focus({preventScroll:true})}})
 }
 function restore(){
  if(!pending||cancelled)return;pending=false
  void nextTick(()=>requestAnimationFrame(()=>{if(cancelled||!record()||document.querySelector('dialog[open]'))return
   const row=saved.focus&&[...document.querySelectorAll('[data-route-row]')].find(el=>el.dataset.routeRow===String(saved.focus)&&el.getClientRects().length)
   const fallback=document.querySelector('.content h3,.content h2,.content h1')
   if(saved.focus){const el=row||fallback;if(el){if(!row)el.tabIndex=-1;el.focus({preventScroll:true})}}
   window.scrollTo(0,Number(saved.y)||0)
  }))
 }
 // Keep the last list position before a modal takes over. Never record a form's fields.
 let timer=null
 function onScroll(){if(document.querySelector('dialog[open]')||!record()||pending)return;clearTimeout(timer);timer=setTimeout(savePosition,100)}
 window.addEventListener('scroll',onScroll,{passive:true})
 onBeforeUnmount(()=>{cancelled=true;clearTimeout(timer);window.removeEventListener('scroll',onScroll)})
 return {seed,capture,write,restore,setFocus,focusResult}
}
