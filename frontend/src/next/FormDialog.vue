<script setup>
import {computed,nextTick,onBeforeUnmount,onMounted,provide,readonly,ref,watch} from 'vue'
import ModalDialog from './ModalDialog.vue'
const props=defineProps({title:{type:String,required:true},trigger:String,steps:{type:Array,default:()=>['填写资料']},autoOpen:Boolean,busy:Boolean,error:String,saveLabel:{type:String,default:'保存'},disabled:Boolean})
const emit=defineEmits(['close','clear-error'])
const opened=ref(false),step=ref(0),origin=ref(null),body=ref(null),errorEl=ref(null),saving=ref(false),localError=ref(''),direction=ref('forward')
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
 try{if(await action()===false)return;await nextTick();if(!props.error){saving.value=false;close()}}
 catch(e){localError.value=e?.message||String(e)}
 finally{saving.value=false}
}
watch([localError,()=>props.error],async([a,b])=>{
 if(a||b){await nextTick();errorEl.value?.scrollIntoView?.({block:'nearest',behavior:'smooth'})}
})
defineExpose({open})
onMounted(()=>{if(props.autoOpen)open()})
onBeforeUnmount(()=>observer?.disconnect())
</script>
<template>
 <button v-if="!autoOpen" type="button" class="primary-button wizard-trigger" :disabled="disabled||busy" @click="open"><span aria-hidden="true">＋</span>{{trigger||title}}</button>
 <ModalDialog v-if="opened" :title="title" :busy="waiting" :origin="origin" :stepped="steps.length>1" wide @close="close">
  <template #subheader>
   <div v-if="steps.length>1" class="wizard-mobile-bar" aria-label="分步进度">
    <div class="wizard-mobile-top">
     <span class="wizard-mobile-count">第 {{step+1}} / {{steps.length}} 步</span>
     <strong class="wizard-mobile-title">{{steps[step]}}</strong>
    </div>
    <div class="wizard-mobile-track" aria-hidden="true">
     <span class="wizard-mobile-fill" :style="{width:((step+1)/steps.length*100)+'%'}"></span>
    </div>
    <div class="wizard-mobile-pills">
     <button v-for="(name,i) in steps" :key="i" type="button" class="wizard-mobile-pill" :class="{current:i===step,done:i<step}" :disabled="waiting||i>step" @click="go(i)">
      <span>{{i<step?'✓':(i+1)}}</span>
      <small>{{name}}</small>
     </button>
    </div>
   </div>
  </template>
  <div ref="body" class="wizard-body" :class="direction" @keydown.enter.capture="e=>{if(!last&&e.target.tagName==='INPUT'&&e.target.type!=='file'&&e.target.getAttribute('aria-expanded')!=='true'){e.preventDefault();go(step+1)}}">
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
.wizard-mobile-bar{display:none}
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
@media(max-width:767.98px){
 .wizard-mobile-bar{display:grid;gap:8px;padding:10px 16px 12px;border-bottom:1px solid var(--erp-border);background:var(--erp-subtle);flex-shrink:0}
 .wizard-mobile-top{display:flex;align-items:center;justify-content:space-between;gap:10px}
 .wizard-mobile-count{font-size:12px;font-weight:700;color:var(--erp-accent);background:var(--erp-accent-soft);padding:3px 9px;border-radius:999px;white-space:nowrap}
 .wizard-mobile-title{font-size:13px;color:var(--erp-text);overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
 .wizard-mobile-track{height:4px;border-radius:999px;background:var(--erp-border);overflow:hidden}
 .wizard-mobile-fill{display:block;height:100%;border-radius:999px;background:var(--erp-accent);transition:width .24s ease}
 .wizard-mobile-pills{display:flex;align-items:center;gap:6px;overflow-x:auto;scrollbar-width:none;-webkit-overflow-scrolling:touch}
 .wizard-mobile-pills::-webkit-scrollbar{display:none}
 .wizard-mobile-pill{flex:0 0 auto;display:inline-flex;align-items:center;gap:6px;min-height:32px;padding:4px 10px;border-radius:999px;border:1px solid var(--erp-border);background:var(--erp-surface);color:var(--erp-muted);font-size:12px;font-weight:600;white-space:nowrap;touch-action:manipulation}
 .wizard-mobile-pill span{width:18px;height:18px;border-radius:50%;display:grid;place-items:center;font-size:11px;font-weight:700;background:var(--erp-subtle)}
 .wizard-mobile-pill.current{border-color:var(--erp-accent);background:var(--erp-accent-soft);color:var(--erp-accent)}
 .wizard-mobile-pill.current span{background:var(--erp-accent);color:#fff}
 .wizard-mobile-pill.done{color:var(--erp-text);border-color:color-mix(in srgb,var(--erp-accent) 40%,var(--erp-border))}
 .wizard-mobile-pill.done span{background:var(--erp-accent-soft);color:var(--erp-accent)}
 .wizard-body{padding:16px}
 .wizard-fields,.wizard-body form{grid-template-columns:1fr!important}
 .wizard-error{margin:0 16px 14px}
 .wizard-dock .wizard-stepper,.wizard-dock .wizard-divider,.wizard-footer-left{display:none}
 .wizard-footer,.wizard-footer.wizard-dock{position:static;width:100%;border:0;border-top:1px solid var(--erp-border);border-radius:0;box-shadow:none;padding:12px 16px calc(12px + env(safe-area-inset-bottom,0px));flex-direction:row;align-items:center;flex-shrink:0}
 .wizard-footer-right,.wizard-dock .wizard-footer-right{width:100%;display:flex;align-items:center;gap:8px;flex-wrap:nowrap;justify-content:stretch}
 .wizard-nav-btn{min-height:44px;flex:1 1 0;min-width:0;justify-content:center;padding:10px 10px;font-size:14px}
 .wizard-next-btn{flex:1.4 1 0;min-width:0}
}
@media(prefers-reduced-motion:reduce){.wizard-fields,.wizard-dot,.wizard-line,.wizard-mobile-fill{animation:none!important;transition:none!important}}
</style>
