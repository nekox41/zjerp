<script setup>
import {computed,inject,onBeforeUnmount,ref,shallowRef,watch} from 'vue'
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
const root=ref(null),query=ref(''),opened=ref(false)
const list=ref(null),position=ref({})
const target=shallowRef('body')
const wizardStep=inject('wizard-step',null)
const selected=computed(()=>props.options.find(x=>String(x.id)===String(props.modelValue)))
const filtered=computed(()=>{
 const q=query.value.trim().toLocaleLowerCase()
 return props.options.filter(x=>!q||String(x.name||'').toLocaleLowerCase().includes(q)).slice(0,80)
})
watch(()=>[props.modelValue,props.options],()=>{
 if(!opened.value)query.value=selected.value?.name||''
},{immediate:true})
function close(){
 opened.value=false
 query.value=selected.value?.name||''
}
function choose(option){
 emit('update:modelValue',String(option.id))
 query.value=option.name||''
 opened.value=false
}
function clear(){
 emit('update:modelValue','')
 query.value=''
 opened.value=false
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
function open(value){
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
if(wizardStep)watch(wizardStep,close)
watch(()=>props.disabled,value=>{if(value)close()})
onBeforeUnmount(stopListening)
</script>
<template>
 <div ref="root" class="search-select" :class="{opened,disabled}">
  <div class="search-select-control">
   <input
    :value="opened?query:(selected?.name||'')"
    type="text"
    role="combobox"
    aria-autocomplete="list"
    :aria-label="ariaLabel"
    :aria-expanded="opened"
    :placeholder="placeholder"
    :disabled="disabled"
    autocomplete="off"
    @focus="open('')"
    @input="open($event.target.value)"
    @keydown="onKeydown"
    @blur="close"
   >
   <button v-if="modelValue!==''&&modelValue!=null&&!disabled" type="button" class="search-select-clear" aria-label="清除选择" @mousedown.prevent @click="clear">×</button>
   <span class="search-select-chevron" aria-hidden="true">⌄</span>
  </div>
  <Teleport v-if="opened&&!disabled" :to="target">
  <div ref="list" class="search-select-options" :style="position" role="listbox">
   <button v-if="allowEmpty" type="button" class="search-select-option search-select-empty" @mousedown.prevent @click="clear">{{emptyLabel}}</button>
   <button v-for="option in filtered" :key="option.id" type="button" role="option" :aria-selected="String(option.id)===String(modelValue)" class="search-select-option" @mousedown.prevent @click="choose(option)">{{option.name}}</button>
   <p v-if="!filtered.length" class="search-select-no-results">没有匹配的结果</p>
  </div>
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
</style>
