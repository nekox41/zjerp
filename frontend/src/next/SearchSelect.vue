<script setup>
import {computed,inject,nextTick,onBeforeUnmount,ref,shallowRef,watch} from 'vue'
import {useViewport} from './useViewport'
const props=defineProps({
 modelValue:{type:[String,Number],default:''},
 options:{type:Array,default:()=>[]},
 placeholder:{type:String,default:'输入名称搜索…'},
 emptyLabel:{type:String,default:'不指定'},
 ariaLabel:{type:String,default:'搜索选择'},
 disabled:{type:Boolean,default:false},
 allowEmpty:{type:Boolean,default:true}
})
const emit=defineEmits(['update:modelValue'])
const {isMobile}=useViewport()
const root=ref(null),query=ref(''),opened=ref(false)
const list=ref(null),position=ref({})
const target=shallowRef('body')
const mobileOpened=ref(false),mobileDialog=ref(null),mobileInput=ref(null)
const wizardStep=inject('wizard-step',null)
const selected=computed(()=>props.options.find(x=>String(x.id)===String(props.modelValue)))
const filtered=computed(()=>{
 const q=query.value.trim().toLocaleLowerCase()
 return props.options.filter(x=>!q||String(x.name||'').toLocaleLowerCase().includes(q)).slice(0,80)
})
watch(()=>[props.modelValue,props.options],()=>{
 if(!opened.value&&!mobileOpened.value)query.value=selected.value?.name||''
},{immediate:true})
function close(){
 opened.value=false
 query.value=selected.value?.name||''
}
function closeMobile(){
 if(mobileDialog.value?.open)mobileDialog.value.close()
 mobileOpened.value=false
 query.value=selected.value?.name||''
}
function choose(option){
 emit('update:modelValue',String(option.id))
 query.value=option.name||''
 opened.value=false
 if(mobileDialog.value?.open)mobileDialog.value.close()
 mobileOpened.value=false
}
function clear(){
 emit('update:modelValue','')
 query.value=''
 opened.value=false
 if(mobileDialog.value?.open)mobileDialog.value.close()
 mobileOpened.value=false
}
function positionList(){
 if(!root.value?.getClientRects().length){close();return}
 const rect=root.value.getBoundingClientRect()
 const spaceBelow=window.innerHeight-rect.bottom-12
 const spaceAbove=rect.top-12
 const upward=spaceBelow<160&&spaceAbove>spaceBelow
 position.value={
  left:rect.left+'px',
  width:rect.width+'px',
  top:upward?undefined:rect.bottom+6+'px',
  bottom:upward?window.innerHeight-rect.top+6+'px':undefined,
  maxHeight:Math.max(120,Math.min(220,upward?spaceAbove:spaceBelow))+'px'
 }
}
async function openMobileDrawer(){
 if(props.disabled||mobileOpened.value)return
 query.value=''
 mobileOpened.value=true
 await nextTick()
 if(mobileDialog.value?.isConnected&&!mobileDialog.value.open){
  mobileDialog.value.showModal()
 }
 await nextTick()
 mobileInput.value?.focus({preventScroll:true})
}
function onControlFocus(event){
 if(isMobile.value){
  event.target?.blur?.()
  return
 }
 open('')
}
function onControlClick(){
 if(isMobile.value){
  void openMobileDrawer()
 }
}
function open(value){
 if(isMobile.value){
  void openMobileDrawer()
  return
 }
 query.value=value
 // A modal dialog makes elements outside its top layer inert.
 target.value=root.value.closest('dialog[open]')||'body'
 opened.value=true
 positionList()
}
function onKeydown(event){
 if(event.key==='Escape'&&opened.value){
  event.preventDefault()
  event.stopPropagation()
  close()
 }
 else if(event.key==='Enter'&&opened.value){
  event.preventDefault()
  if(filtered.value.length)choose(filtered.value[0])
  else if(props.allowEmpty)clear()
 }
}
function outside(event){
 if(!root.value?.contains(event.target)&&!list.value?.contains(event.target))close()
}
function stopListening(){
 document.removeEventListener('pointerdown',outside,true)
 window.removeEventListener('resize',positionList)
 window.removeEventListener('scroll',positionList,true)
 window.removeEventListener('animationend',positionList,true)
}
watch(opened,value=>{
 if(!value){stopListening();return}
 document.addEventListener('pointerdown',outside,true)
 window.addEventListener('resize',positionList)
 window.addEventListener('scroll',positionList,{capture:true,passive:true})
 window.addEventListener('animationend',positionList,true)
},{flush:'sync'})
if(wizardStep)watch(wizardStep,()=>{close();closeMobile()})
watch(()=>props.disabled,value=>{if(value){close();closeMobile()}})
watch(isMobile,mobile=>{if(mobile)close();else closeMobile()})
onBeforeUnmount(()=>{stopListening();if(mobileDialog.value?.open)mobileDialog.value.close()})
</script>
<template>
 <div ref="root" class="search-select" :class="{opened,disabled}">
  <div class="search-select-control" @click="onControlClick">
   <input
    :value="opened?query:(selected?.name||'')"
    type="text"
    role="combobox"
    aria-autocomplete="list"
    :aria-label="ariaLabel"
    :aria-expanded="isMobile?mobileOpened:opened"
    :placeholder="placeholder"
    :readonly="isMobile"
    :disabled="disabled"
    autocomplete="off"
    @focus="onControlFocus"
    @input="!isMobile&&open($event.target.value)"
    @keydown="onKeydown"
    @blur="!isMobile&&close()"
   >
   <button v-if="modelValue!==''&&modelValue!=null&&!disabled" type="button" class="search-select-clear" aria-label="清除选择" @mousedown.prevent @click.stop="clear">×</button>
   <span class="search-select-chevron" aria-hidden="true">⌄</span>
  </div>
  <Teleport v-if="opened&&!disabled&&!isMobile" :to="target">
  <div ref="list" class="search-select-options" :style="position" role="listbox">
   <button v-if="allowEmpty" type="button" class="search-select-option search-select-empty" @mousedown.prevent @click="clear">{{emptyLabel}}</button>
   <button v-for="option in filtered" :key="option.id" type="button" role="option" :aria-selected="String(option.id)===String(modelValue)" class="search-select-option" @mousedown.prevent @click="choose(option)">{{option.name}}</button>
   <p v-if="!filtered.length" class="search-select-no-results">没有匹配的结果</p>
  </div>
  </Teleport>
  <Teleport v-if="mobileOpened&&!disabled&&isMobile" to="body">
   <dialog ref="mobileDialog" class="ss-mobile-dialog" :aria-label="ariaLabel" @cancel.self.prevent="closeMobile" @click.self="closeMobile">
    <div class="ss-mobile-layout" @click.self="closeMobile">
     <section class="ss-mobile-sheet">
      <div class="ss-mobile-handle" aria-hidden="true"></div>
      <header class="ss-mobile-head">
       <h3>{{ariaLabel||'选择选项'}}</h3>
       <button type="button" class="ss-mobile-close" aria-label="关闭搜索" @click="closeMobile">×</button>
      </header>
      <div class="ss-mobile-search-bar">
       <input
        ref="mobileInput"
        v-model="query"
        type="search"
        :placeholder="placeholder"
        :aria-label="ariaLabel+'搜索框'"
        autocomplete="off"
       >
       <button v-if="query" type="button" class="ss-mobile-query-clear" aria-label="清空搜索词" @click="query=''">清空</button>
      </div>
      <div class="ss-mobile-list" role="listbox" :aria-label="ariaLabel">
       <button
        v-if="allowEmpty"
        type="button"
        role="option"
        :aria-selected="modelValue===''||modelValue==null"
        class="ss-mobile-option ss-mobile-option-empty"
        @click="clear"
       >
        <span>{{emptyLabel}}</span>
        <i v-if="modelValue===''||modelValue==null" aria-hidden="true">✓</i>
       </button>
       <button
        v-for="option in filtered"
        :key="option.id"
        type="button"
        role="option"
        :aria-selected="String(option.id)===String(modelValue)"
        class="ss-mobile-option"
        @click="choose(option)"
       >
        <span>{{option.name}}</span>
        <i v-if="String(option.id)===String(modelValue)" aria-hidden="true">✓</i>
       </button>
       <p v-if="!filtered.length" class="ss-mobile-no-results">没有匹配的结果</p>
      </div>
     </section>
    </div>
   </dialog>
  </Teleport>
 </div>
</template>
<style scoped>
.search-select{position:relative;display:block;min-width:0;width:100%;font:inherit;color:var(--erp-text)}
.search-select-control{display:flex;align-items:center;gap:6px;min-width:0;width:100%;border:1px solid var(--erp-border);border-radius:10px;background:var(--erp-surface);padding:0 10px}
.search-select-control:focus-within{outline:2px solid var(--erp-accent);outline-offset:1px;border-color:var(--erp-accent)}
.search-select-control input{flex:1;min-width:0;width:100%;border:0!important;outline:0!important;box-shadow:none!important;background:transparent!important;color:var(--erp-text);padding:11px 2px!important;font:inherit}
.search-select-control input:disabled{cursor:not-allowed;opacity:.7}
.search-select-clear,.search-select-chevron{flex:0 0 auto;border:0;background:transparent;color:var(--erp-muted);padding:3px 4px;font:inherit}
.search-select-clear{font-size:18px;cursor:pointer}
.search-select-options{position:fixed;z-index:9999;box-sizing:border-box;overflow:auto;overscroll-behavior:contain;padding:5px;border:1px solid var(--erp-border);border-radius:12px;background:var(--erp-surface);box-shadow:0 12px 30px #101a3025}
.search-select-option{display:block;width:100%;border:0;border-radius:8px;background:transparent;color:var(--erp-text);padding:9px 10px;text-align:left;font:inherit;font-size:13px;cursor:pointer}
.search-select-option:hover,.search-select-option[aria-selected=true]{background:var(--erp-accent-soft);color:var(--erp-accent)}
.search-select-empty{color:var(--erp-muted);border-bottom:1px solid var(--erp-border);border-radius:0;margin-bottom:4px}
.search-select-no-results{margin:0;padding:12px 10px;color:var(--erp-muted);font-size:12px}
.search-select.disabled{opacity:.65}
@media(max-width:767.98px){
 .search-select-control{min-height:46px}
 .search-select-clear{min-width:36px;min-height:36px;display:grid;place-items:center}
}
</style>
<style>
.ss-mobile-dialog{margin:0;padding:0;border:0;background:transparent;color:var(--erp-text);width:100vw;max-width:100vw;height:100vh;height:100dvh;max-height:100vh;max-height:100dvh;inset:0}
.ss-mobile-dialog:not([open]){display:none}
.ss-mobile-dialog::backdrop{background:#101a30b0;backdrop-filter:blur(4px)}
.ss-mobile-layout{width:100%;height:100%;display:flex;align-items:flex-end;justify-content:center}
.ss-mobile-sheet{width:100%;max-height:88vh;max-height:88dvh;background:var(--erp-surface);border-radius:20px 20px 0 0;border-top:1px solid var(--erp-border);display:flex;flex-direction:column;overflow:hidden;box-shadow:0 -14px 40px #101a3040;animation:ss-sheet-up .22s cubic-bezier(.2,.8,.2,1) both}
.ss-mobile-handle{width:40px;height:4px;border-radius:999px;background:var(--erp-border);margin:10px auto 2px;flex-shrink:0}
.ss-mobile-head{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:10px 16px 12px;border-bottom:1px solid var(--erp-border);flex-shrink:0}
.ss-mobile-head h3{margin:0;font-size:16px;font-weight:700;color:var(--erp-text)}
.ss-mobile-close{width:44px;height:44px;display:grid;place-items:center;border:0;border-radius:12px;background:var(--erp-subtle);color:var(--erp-muted);font-size:24px;line-height:1;cursor:pointer;touch-action:manipulation}
.ss-mobile-search-bar{position:sticky;top:0;z-index:2;display:flex;align-items:center;gap:8px;padding:12px 16px;background:var(--erp-surface);border-bottom:1px solid var(--erp-border);flex-shrink:0}
.ss-mobile-search-bar input{flex:1;min-width:0;min-height:44px;padding:10px 14px;border:1px solid var(--erp-border);border-radius:12px;background:var(--erp-subtle);color:var(--erp-text);font:inherit;font-size:16px!important;outline:none}
.ss-mobile-search-bar input:focus{border-color:var(--erp-accent);background:var(--erp-surface)}
.ss-mobile-query-clear{min-height:44px;padding:0 12px;border:1px solid var(--erp-border);border-radius:10px;background:var(--erp-surface);color:var(--erp-muted);font-size:13px;font-weight:600;flex-shrink:0;touch-action:manipulation}
.ss-mobile-list{flex:1 1 auto;min-height:0;overflow-y:auto;overscroll-behavior-y:contain;-webkit-overflow-scrolling:touch;padding:8px 12px calc(16px + env(safe-area-inset-bottom,0px));display:grid;gap:4px;align-content:start}
.ss-mobile-option{display:flex;align-items:center;justify-content:space-between;gap:12px;width:100%;min-height:48px;padding:11px 14px;border:0;border-radius:12px;background:transparent;color:var(--erp-text);text-align:left;font:inherit;font-size:15px;cursor:pointer;touch-action:manipulation}
.ss-mobile-option span{overflow-wrap:anywhere;line-height:1.4}
.ss-mobile-option i{font-style:normal;font-weight:800;color:var(--erp-accent);flex-shrink:0}
.ss-mobile-option[aria-selected=true]{background:var(--erp-accent-soft);color:var(--erp-accent);font-weight:700}
.ss-mobile-option-empty{color:var(--erp-muted);border:1px dashed var(--erp-border);margin-bottom:4px}
.ss-mobile-no-results{margin:0;padding:24px 12px;text-align:center;color:var(--erp-muted);font-size:14px}
@keyframes ss-sheet-up{from{opacity:0;transform:translateY(100%)}to{opacity:1;transform:translateY(0)}}
</style>
