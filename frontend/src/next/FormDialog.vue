<script setup>
import {computed,nextTick,onBeforeUnmount,onMounted,provide,readonly,ref} from 'vue'
import ModalDialog from './ModalDialog.vue'
const props=defineProps({title:{type:String,required:true},trigger:String,steps:{type:Array,default:()=>['填写资料']},autoOpen:Boolean,busy:Boolean,error:String,saveLabel:{type:String,default:'保存'},disabled:Boolean})
const emit=defineEmits(['close','clear-error'])
const opened=ref(false),step=ref(0),origin=ref(null),body=ref(null),saving=ref(false),localError=ref(''),direction=ref('forward')
const last=computed(()=>step.value===props.steps.length-1)
const waiting=computed(()=>props.busy||saving.value)
provide('wizard-step',readonly(step))
const form=()=>body.value?.querySelector('form')
const submitter=()=>form()?.querySelector('button:not([type]),button[type="submit"],input[type="submit"]')
const submitDisabled=ref(false)
let observer
function syncDisabled(){const btn=submitter();submitDisabled.value=!btn||btn.matches(':disabled')}
async function open(event){
 if(opened.value)return
 const trigger=event?.currentTarget||document.activeElement
 origin.value=(event&&typeof event.width==='number'&&typeof event.x==='number'?event:trigger?.getBoundingClientRect?.())||null
 step.value=0;direction.value='forward';localError.value='';emit('clear-error');opened.value=true
 await nextTick();syncDisabled()
 if(body.value){observer?.disconnect();observer=new MutationObserver(syncDisabled);observer.observe(body.value,{subtree:true,attributes:true,attributeFilter:['disabled'],childList:true})}
}
function close(){if(waiting.value)return;observer?.disconnect();opened.value=false;emit('close')}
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
 try{await action();await nextTick();if(!props.error){saving.value=false;close()}}
 catch(e){localError.value=e?.message||String(e)}
 finally{saving.value=false}
}
defineExpose({open})
onMounted(()=>{if(props.autoOpen)open()})
onBeforeUnmount(()=>observer?.disconnect())
</script>
<template>
 <button v-if="!autoOpen" type="button" class="primary-button wizard-trigger" :disabled="disabled||busy" @click="open"><span aria-hidden="true">＋</span>{{trigger||title}}</button>
 <ModalDialog v-if="opened" :title="title" :busy="waiting" :origin="origin" :stepped="steps.length>1" wide @close="close">
  <div ref="body" class="wizard-body" :class="direction" @keydown.enter.capture="e=>{if(!last&&e.target.tagName==='INPUT'&&e.target.type!=='file'&&e.target.getAttribute('aria-expanded')!=='true'){e.preventDefault();go(step+1)}}">
   <slot :step="step" :finish="finish"/>
  </div>
  <p v-if="localError||error" class="wizard-error" role="alert">{{localError||error}}</p>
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
    <div v-if="steps.length>1" class="wizard-divider" aria-hidden="true"></div>
    <div v-else class="wizard-footer-left"></div>
   <div class="wizard-footer-right">
    <button v-if="step>0" type="button" class="secondary-button wizard-nav-btn" :disabled="waiting" @click="go(step-1)">← 上一步</button>
    <button type="button" class="secondary-button wizard-nav-btn" :disabled="waiting" @click="close">取消</button>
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
.wizard-trigger{display:inline-flex;justify-content:center;align-items:center;gap:9px;width:fit-content;margin:8px 0 12px}.wizard-trigger>span{font-size:18px;line-height:1}
.wizard-stepper{display:flex;align-items:center;gap:10px;min-width:0;overflow-x:auto;padding:4px;scrollbar-width:thin}
.wizard-stage{display:flex;align-items:center;gap:9px;border:0;background:transparent;padding:4px 6px;border-radius:10px;color:var(--erp-muted);font:inherit;cursor:pointer;flex:0 0 auto;transition:color .2s,transform .2s}
.wizard-stage:disabled{cursor:default}
.wizard-dot{width:24px;height:24px;border-radius:999px;display:grid;place-items:center;font-size:12px;font-weight:700;border:2px solid var(--erp-border);background:var(--erp-surface);color:var(--erp-muted);transition:all .24s cubic-bezier(.2,.8,.2,1);flex:0 0 24px}
.wizard-stage-name{font-size:13px;font-weight:600;white-space:nowrap}
.wizard-stage.current .wizard-dot{background:var(--erp-accent);border-color:var(--erp-accent);color:#fff;box-shadow:0 0 0 5px var(--erp-accent-soft);transform:scale(1.06)}
.wizard-stage.current .wizard-stage-name{color:var(--erp-accent);font-weight:700}
.wizard-stage.done .wizard-dot{border-color:var(--erp-accent);color:var(--erp-accent)}
.wizard-stage.done .wizard-stage-name{color:var(--erp-text)}
.wizard-line{flex:0 0 28px;height:2px;border-radius:999px;background:var(--erp-border);transition:background .28s ease}
.wizard-line.done{background:var(--erp-accent)}

.wizard-body{padding:22px 26px;min-width:0}.wizard-body form{margin:0!important;padding:0!important;min-width:0;display:grid!important;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px!important}
.wizard-fields{display:grid;grid-column:1/-1;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px;min-width:0;align-items:start}.wizard-fields>*{min-width:0}.wizard-fields>div,.wizard-fields>section,.wizard-fields>p,.wizard-fields>h4,.wizard-fields>.wide{grid-column:1/-1}.wizard-body.forward .wizard-fields:not([style*="display: none"]){animation:erp-step-in .25s ease both}.wizard-body.back .wizard-fields:not([style*="display: none"]){animation:erp-step-back .25s ease both}
.wizard-body form button:not([type]),.wizard-body form button[type=submit],.wizard-body form input[type=submit]{display:none!important}
.wizard-body form label{display:grid;gap:7px;font-size:12px;color:var(--erp-muted);font-weight:600}.wizard-body form label:has(textarea){grid-column:1/-1}.wizard-body form input:not([type=checkbox]):not([type=radio]),.wizard-body form select,.wizard-body form textarea{width:100%;min-width:0;max-width:100%;background:var(--erp-surface);color:var(--erp-text);border:1px solid var(--erp-border);border-radius:12px;padding:11px 12px;font:inherit}.wizard-body form textarea{min-height:84px;resize:vertical}.wizard-body form input:focus,.wizard-body form select:focus,.wizard-body form textarea:focus{outline:2px solid var(--erp-accent);outline-offset:2px}.wizard-body form label:has(input[type=checkbox]){display:flex;align-items:center;gap:8px}.wizard-body form .muted{margin:0}
.wizard-error{margin:0 26px 16px;color:var(--erp-danger);font-size:13px;line-height:1.6}

.wizard-footer{position:sticky;bottom:0;z-index:2;display:flex;align-items:center;justify-content:space-between;gap:12px;padding:16px 26px;border-top:1px solid var(--erp-border);background:var(--erp-surface);flex-wrap:wrap}
.wizard-footer-left,.wizard-footer-right{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.wizard-dock{position:relative;flex:none;width:min(680px,100%);box-sizing:border-box;flex-wrap:nowrap;padding:11px 16px;border:1px solid var(--erp-border);border-radius:18px;box-shadow:0 18px 48px rgba(15,23,42,.24)}
.wizard-dock .wizard-footer-right{flex-shrink:0}
.wizard-divider{flex:0 0 1px;height:24px;background:var(--erp-border);margin-left:auto}
.wizard-nav-btn{min-height:38px;padding:8px 16px;border-radius:10px;font-size:13px;font-weight:600}
.wizard-next-btn{min-width:118px;justify-content:center}
.wizard-nav-btn:disabled{opacity:.45}

@keyframes erp-step-in{from{opacity:0;transform:translateX(12px)}to{opacity:1;transform:translateX(0)}}@keyframes erp-step-back{from{opacity:0;transform:translateX(-12px)}to{opacity:1;transform:translateX(0)}}
@media(max-width:700px){
 .wizard-body{padding:18px 20px}
 .wizard-stepper{gap:6px}
 .wizard-stage-name{font-size:12px}
 .wizard-fields,.wizard-body form{grid-template-columns:1fr}
 .wizard-error{margin:0 20px 14px}
 .wizard-footer:not(.wizard-dock){padding:14px 18px}
}
@media(max-width:660px){
 .wizard-dock{flex-direction:column;align-items:stretch}
 .wizard-divider{display:none}
 .wizard-dock .wizard-footer-right{justify-content:flex-end}
 .wizard-dock .wizard-footer-right>button:first-child:nth-last-child(3){margin-right:auto}
}
@media(prefers-reduced-motion:reduce){.wizard-fields,.wizard-dot,.wizard-line{animation:none!important;transition:none!important}}
</style>
