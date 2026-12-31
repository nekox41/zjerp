<script setup>
import {computed,nextTick,onBeforeUnmount,onMounted,provide,readonly,ref,watch} from 'vue'
import {copyDraft,equalDraft,registerFormGuard} from './form-draft.mjs'
import ModalDialog from './ModalDialog.vue'
const props=defineProps({title:{type:String,required:true},trigger:String,steps:{type:Array,default:()=>['填写资料']},autoOpen:Boolean,busy:Boolean,error:String,saveLabel:{type:String,default:'保存'},disabled:Boolean,draft:{default:undefined}})
const emit=defineEmits(['close','clear-error','discard'])
const opened=ref(false),step=ref(0),origin=ref(null),body=ref(null),errorEl=ref(null),saving=ref(false),localError=ref(''),direction=ref('forward')
const last=computed(()=>step.value===props.steps.length-1)
const waiting=computed(()=>props.busy||saving.value)
provide('wizard-step',readonly(step))
const form=()=>body.value?.querySelector('form')
const submitter=()=>form()?.querySelector('button:not([type]),button[type="submit"],input[type="submit"]')
const submitDisabled=ref(false)
const modal=ref(null)
let baseline,observer,removeGuard
const transientDrafts=new Set()
provide('wizard-transient-draft',readDirty=>{transientDrafts.add(readDirty);return ()=>transientDrafts.delete(readDirty)})
function isDirty(){return opened.value && ((props.draft!==undefined && !equalDraft(baseline,props.draft)) || [...transientDrafts].some(readDirty=>readDirty()))}
function beforeClose(){
 if(waiting.value)return false
 if(isDirty()){
  if(!window.confirm('放弃未保存的修改？取消可继续填写。'))return false
  emit('discard',baseline)
 }
 return true
}
function syncDisabled(){const btn=submitter();submitDisabled.value=!btn||btn.matches(':disabled')}
async function open(event){
 if(opened.value)return
 const trigger=event?.currentTarget||document.activeElement
 if(event?.currentTarget&&trigger!==document.activeElement)trigger.focus?.({preventScroll:true})
 origin.value=(event&&typeof event.width==='number'&&typeof event.x==='number'?event:trigger?.getBoundingClientRect?.())||null
 step.value=0;direction.value='forward';localError.value='';emit('clear-error');opened.value=true
 await nextTick()
 if(!body.value||!opened.value)return
 baseline=copyDraft(props.draft)
 removeGuard=registerFormGuard(()=>({dirty:isDirty(),busy:waiting.value}))
 syncDisabled()
 if(body.value){observer?.disconnect();observer=new MutationObserver(syncDisabled);observer.observe(body.value,{subtree:true,attributes:true,attributeFilter:['disabled'],childList:true})}
}
function close(){if(waiting.value)return;observer?.disconnect();removeGuard?.();opened.value=false;baseline=undefined;emit('close')}
function controls(){return [...(form()?.querySelectorAll('input,select,textarea')||[])]}
function focusInvalid(el){
 const n=Number(el.closest('[data-wizard-step]')?.dataset.wizardStep||0)
 if(n!==step.value){direction.value=n>step.value?'forward':'back';step.value=n}
 nextTick(()=>{el.focus?.();el.reportValidity?.()})
}
function validCurrent(){
 for(const el of controls()){if(el.willValidate&&el.getClientRects().length&&!el.checkValidity()){focusInvalid(el);return false}}
 return true
}
function go(n){
 if(waiting.value||n<0||n>=props.steps.length)return
 if(n>step.value&&!validCurrent())return
 direction.value=n>step.value?'forward':'back';step.value=n
}
function advance(){
 if(waiting.value)return
 if(!last.value){go(step.value+1);return}
 if(!validCurrent())return
 for(const el of controls())if(el.willValidate&&!el.checkValidity()){focusInvalid(el);return}
 const f=form(),btn=submitter()
 if(f&&btn&&!btn.matches(':disabled'))f.requestSubmit(btn)
}
async function finish(action){
 if(waiting.value)return
 if(!last.value){go(step.value+1);return}
 saving.value=true;localError.value='';emit('clear-error')
 try{if(await action()===false)return;await nextTick();if(!props.error){saving.value=false;close()}}
 catch(e){localError.value=e?.message||String(e)}
 finally{saving.value=false}
}
watch([localError,()=>props.error],async([a,b])=>{
 if(a||b){await nextTick();errorEl.value?.scrollIntoView?.({block:'nearest',behavior:window.matchMedia('(prefers-reduced-motion: reduce)').matches?'instant':'smooth'})}
})
function onEnter(e){
 if(last.value||e.defaultPrevented||e.isComposing||e.keyCode===229)return
 const el=e.target
 if(el.tagName!=='INPUT'||['file','checkbox','radio','button','submit'].includes(el.type)||el.getAttribute('role')==='combobox'||el.getAttribute('aria-expanded')==='true'||el.getAttribute('aria-haspopup')==='dialog')return
 e.preventDefault();go(step.value+1)
}
defineExpose({open,isDirty,confirmLeave:beforeClose})
onMounted(()=>{if(props.autoOpen)open()})
onBeforeUnmount(()=>{observer?.disconnect();removeGuard?.()})
</script>
<template>
 <button v-if="!autoOpen" type="button" class="primary-button wizard-trigger" :disabled="disabled||busy" @click="open"><span aria-hidden="true">＋</span>{{trigger||title}}</button>
 <ModalDialog ref="modal" :before-close="beforeClose" v-if="opened" :title="title" :busy="waiting" :origin="origin" :stepped="steps.length>1" wide @close="close">
  <div ref="body" class="wizard-body" :class="direction" @keydown.enter="onEnter">
   <slot :step="step" :finish="finish"/>
  </div>
  <p v-if="localError||error" ref="errorEl" class="wizard-error" role="alert">{{localError||error}}</p>
  <template #footer>
   <footer class="wizard-footer" :class="{'wizard-dock':steps.length>1}">
    <div v-if="steps.length>1" class="wizard-stepper" aria-label="分步进度">
    <template v-for="(name,i) in steps" :key="i">
     <button type="button" class="wizard-stage" :class="{current:i===step,done:i<step}" :aria-current="i===step?'step':undefined" :disabled="waiting||i>step" @click="go(i)">
      <span class="wizard-dot">{{i<step?'✓':(i+1)}}</span>
      <span class="wizard-stage-name">{{name}}</span>
     </button>
     <span v-if="i<steps.length-1" class="wizard-line" :class="{done:i<step}" aria-hidden="true"></span>
    </template>
    </div>
    <div v-else class="wizard-footer-left"></div>
   <div class="wizard-footer-right">
    <button v-if="step>0" type="button" class="secondary-button wizard-nav-btn" :disabled="waiting" @click="go(step-1)">← 上一步</button>
    <button type="button" class="secondary-button wizard-nav-btn" :disabled="waiting" @click="modal?.requestClose()">取消</button>
    <button type="button" class="primary-button wizard-nav-btn wizard-next-btn" :disabled="waiting||(last&&submitDisabled)" @click="advance">
     <template v-if="waiting">处理中…</template>
     <template v-else-if="last">✓ {{saveLabel}}</template>
     <template v-else>下一步 →</template>
    </button>
   </div>
   </footer>
  </template>
 </ModalDialog>
</template>
<style>
.wizard-trigger,.wizard-nav-btn{transition:background-color var(--erp-motion-menu),border-color var(--erp-motion-menu)}
.wizard-trigger{display:inline-flex;justify-content:center;align-items:center;gap:9px;width:fit-content;margin:8px 0 12px}.wizard-trigger>span{font-size:18px;line-height:1}
.wizard-stepper{display:flex;align-items:center;justify-content:center;gap:9px;flex:1 1 max-content;min-width:0;padding:6px 0}
.wizard-stage{display:flex;align-items:center;gap:8px;min-width:0;padding:4px;border:0;border-radius:8px;background:transparent;color:#e2e8f0;font:inherit;cursor:pointer;text-shadow:0 1px 4px #0f172a99}
.wizard-stage:disabled{cursor:default;opacity:1}
.wizard-stage:focus-visible{outline:2px solid white;outline-offset:3px}
.wizard-dot{flex:none;width:25px;height:25px;display:grid;place-items:center;border-radius:50%;border:2px solid #cbd5e1;background:#334155;color:white;font-size:12px;font-weight:700;text-shadow:none;box-shadow:0 3px 9px #0f172a40}
.wizard-stage-name{font-size:13px;font-weight:600;line-height:1.45;overflow-wrap:anywhere;text-wrap:balance}
.wizard-stage.current .wizard-dot{color:var(--erp-on-accent);background:var(--erp-accent);border-color:white;box-shadow:0 0 0 4px #ffffff36,0 4px 12px #0f172a40}
.wizard-stage.current .wizard-stage-name{color:white;font-weight:750}
.wizard-stage.done .wizard-dot{background:white;color:#2455cb;border-color:white}
.wizard-stage.done:hover .wizard-stage-name{text-decoration:underline;text-underline-offset:4px}
.wizard-line{flex:1 0 14px;max-width:64px;height:2px;border-radius:2px;background:#ffffff70}
.wizard-line.done{background:#bfdbfe}

.wizard-body{padding:22px 26px;min-width:0}.wizard-body form{margin:0!important;padding:0!important;min-width:0;display:grid!important;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px!important}
.wizard-fields{display:grid;grid-column:1/-1;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px;min-width:0;align-items:start}.wizard-fields>*{min-width:0}.wizard-fields>div,.wizard-fields>section,.wizard-fields>p,.wizard-fields>h4,.wizard-fields>.wide{grid-column:1/-1}.wizard-body.forward .wizard-fields:not([style*="display: none"]){animation:erp-step-in var(--erp-motion-menu) var(--erp-motion-ease) both}.wizard-body.back .wizard-fields:not([style*="display: none"]){animation:erp-step-back var(--erp-motion-menu) var(--erp-motion-ease) both}
.wizard-body form button:not([type]),.wizard-body form button[type=submit],.wizard-body form input[type=submit]{display:none!important}
.wizard-body form label{display:grid;gap:7px;font-size:12px;color:var(--erp-muted);font-weight:600}.wizard-body form label:has(textarea){grid-column:1/-1}.wizard-body form input:not([type=checkbox]):not([type=radio]),.wizard-body form select,.wizard-body form textarea{width:100%;min-width:0;max-width:100%;background:var(--erp-surface);color:var(--erp-text);border:1px solid var(--erp-border);border-radius:12px;padding:11px 12px;font:inherit}.wizard-body form textarea{min-height:84px;resize:vertical}.wizard-body form input:focus,.wizard-body form select:focus,.wizard-body form textarea:focus{outline:2px solid var(--erp-accent);outline-offset:2px}.wizard-body form label:has(input[type=checkbox]){display:flex;align-items:center;gap:8px}.wizard-body form .muted{margin:0}
.wizard-error{margin:0 26px 16px;color:var(--erp-danger);font-size:13px;line-height:1.6}

.wizard-footer{position:sticky;bottom:0;z-index:2;display:flex;align-items:center;justify-content:space-between;gap:12px;padding:16px 26px;border-top:1px solid var(--erp-border);background:var(--erp-surface);flex-wrap:wrap}
.wizard-footer-left,.wizard-footer-right{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.wizard-footer.wizard-dock{position:relative;flex:none;width:min(680px,100%);box-sizing:border-box;justify-content:center;gap:8px 24px;padding:0;border:0;background:transparent}
.wizard-dock .wizard-footer-right{justify-content:center;max-width:100%}
.wizard-dock .wizard-nav-btn{box-shadow:0 4px 14px #0f172a38}
.wizard-nav-btn{min-height:38px;padding:8px 16px;border-radius:10px;font-size:13px;font-weight:600}
.wizard-next-btn{min-width:118px;justify-content:center}
.wizard-nav-btn:disabled{opacity:.45}

@keyframes erp-step-in{from{opacity:.8;transform:translateX(6px)}to{opacity:1;transform:translateX(0)}}@keyframes erp-step-back{from{opacity:.8;transform:translateX(-6px)}to{opacity:1;transform:translateX(0)}}
@media(max-width:767.98px){
 .wizard-trigger{min-height:44px}
 .wizard-body{padding:16px}
 .wizard-fields,.wizard-body form{grid-template-columns:1fr!important}
 .wizard-error{margin:0 16px 14px}
 .wizard-footer{position:static;width:100%;padding:12px 16px calc(12px + env(safe-area-inset-bottom,0px));flex-shrink:0}
 .wizard-footer.wizard-dock{padding:0 14px calc(12px + env(safe-area-inset-bottom,0px))}
 .wizard-stepper{flex-basis:100%;align-items:flex-start;gap:6px}
 .wizard-stage{min-height:44px;flex:1 1 0;flex-direction:column;gap:6px;padding:0}
 .wizard-stage-name{font-size:12px}
 .wizard-line{flex:0 0 6%;align-self:flex-start;margin-top:12px}
 .wizard-footer-right{width:100%;gap:8px}
 .wizard-nav-btn{min-height:44px;flex:1 1 0;min-width:0;justify-content:center;padding:10px 10px;font-size:14px}
 .wizard-next-btn{flex:1.4 1 0;min-width:0}
}
@media(max-height:480px) and (max-width:767.98px){
 .wizard-stage{flex:0 1 auto;flex-direction:row}
 .wizard-stepper{align-items:center}
 .wizard-footer.wizard-dock{gap:4px}
}
@media(prefers-reduced-motion:reduce){.wizard-trigger,.wizard-nav-btn,.wizard-fields,.wizard-dot,.wizard-line{animation:none!important;transition:none!important}}
</style>
