<script>
let selectId=0
</script>
<script setup>
import {computed,inject,nextTick,onBeforeUnmount,ref,shallowRef,watch} from 'vue'
import {useViewport} from './useViewport'
const props=defineProps({
 modelValue:{type:[String,Number,Array],default:''},
 options:{type:Array,default:()=>[]},
 placeholder:{type:String,default:'输入名称搜索…'},
 emptyLabel:{type:String,default:'不指定'},
 ariaLabel:{type:String,default:'搜索选择'},
 multiple:Boolean,
 valueKey:String,
 freeText:Boolean,
 maxlength:Number,
 required:Boolean,
 preserveType:Boolean,
 disabled:{type:Boolean,default:false},
 allowEmpty:{type:Boolean,default:true},remote:Object
})
const emit=defineEmits(['update:modelValue','change','choose'])
const {isMobile}=useViewport()
const root=ref(null),query=ref(''),opened=ref(false)
const list=ref(null),position=ref({})
const target=shallowRef('body')
const mobileOpened=ref(false),mobileDialog=ref(null),mobileInput=ref(null)
const wizardStep=inject('wizard-step',null)
const control=ref(null)
const uid='erp-select-'+(++selectId),optionId=i=>uid+'-option-'+i
const keyOf=value=>String(props.valueKey ? value?.[props.valueKey] : value)
const selectedKeys=computed(()=>new Set((props.multiple ? props.modelValue || [] : [props.modelValue]).map(keyOf)))
const chosen=option=>selectedKeys.value.has(keyOf(option.id))
const known=ref(new Map()),remoteRows=ref([]),remoteError=ref(''),remoteLoading=ref(false),remoteMore=ref(false)
let requestSeq=0,lookupSeq=0,timer,remotePage=0
const selection=computed(()=>{
 if(!props.remote)return props.options.filter(chosen)
 const available=new Map([...props.options,...known.value.values()].map(x=>[keyOf(x.id),x]))
 const values=props.multiple?(props.modelValue||[]):[props.modelValue]
 return values.filter(value=>value!==''&&value!=null).map(value=>available.get(keyOf(value))||{id:value,name:'#'+keyOf(value)+'（资料暂不可查）'})
})
function remember(items){known.value=new Map([...known.value,...items.map(x=>[keyOf(x.id),x])])}
async function lookup(){
 const seq=++lookupSeq
 if(!props.remote)return
 for(const id of selectedKeys.value){
  if(!/^[1-9][0-9]*$/.test(id)||known.value.has(id)||props.options.some(x=>keyOf(x.id)===id))continue
  try{const item=await props.remote.lookup(id);if(seq!==lookupSeq)return;if(item)remember([item])}catch{/* retain existing model identifier */}
 }
}
watch([()=>props.remote,selectedKeys],lookup,{immediate:true})
async function remoteSearch(append=false,advance=false){
 if(!props.remote)return
 const lastIndex=highlighted.value
 const seq=++requestSeq,next=append?remotePage+1:1
 remoteLoading.value=true;remoteError.value=''
 if(!append){remoteRows.value=[];remoteMore.value=false;remotePage=0;highlighted.value=-1}
 try{
  const result=await props.remote.search(query.value,next)
  if(seq!==requestSeq)return
  remoteRows.value=append?[...new Map([...remoteRows.value,...result.items].map(x=>[keyOf(x.id),x])).values()]:result.items
  if(advance&&highlighted.value===lastIndex&&filtered.value.length>lastIndex+1)highlighted.value++
  remotePage=next;remoteMore.value=result.more
 }catch(e){if(seq===requestSeq)remoteError.value=e.message||'候选加载失败'}
 finally{if(seq===requestSeq)remoteLoading.value=false}
}
watch([query,opened,mobileOpened,()=>props.remote],()=>{
 clearTimeout(timer);requestSeq++
 if(!props.remote||!(opened.value||mobileOpened.value)){remoteLoading.value=false;return}
 remoteRows.value=[];remoteMore.value=false;remoteError.value='';remoteLoading.value=true
 timer=setTimeout(()=>remoteSearch(),160)
},{flush:'sync'})

const display=computed(()=>props.freeText?props.modelValue:selection.value.map(item=>item.name).join('、')||(props.remote?[...selectedKeys.value].filter(x=>/^[1-9][0-9]*$/.test(x)).map(x=>'#'+x).join('、'):''))
const normalize=text=>String(text??'').normalize('NFKC').toLowerCase().replace(/\s/g,'')
const filtered=computed(()=>{
 const q=normalize(query.value)
 if(!props.remote)return props.options.filter(x=>!x.disabled&&(!q||normalize(x.name).includes(q)||q==='#'+keyOf(x.id)))
 const rows=remoteRows.value.filter(x=>!x.disabled)
 if(!props.multiple)return rows
 const keys=new Set(rows.map(x=>keyOf(x.id)))
 // Selected historical references remain individually removable even when
 // they are no longer eligible, are off the current page, or detail is forbidden.
 return [...selection.value.filter(x=>!keys.has(keyOf(x.id))).map(x=>({...x,disabled:false,removalOnly:true})),...rows]
})
watch([control,selection,display,()=>props.required],()=>{
 control.value?.setCustomValidity(props.required&&!String(display.value??'').trim()?'请从列表中选择一项':'')
},{immediate:true})
const highlighted=ref(-1)
watch(highlighted,index=>{
 if(index>=0)document.getElementById(optionId(index))?.scrollIntoView({block:'nearest'})
},{flush:'post'})
watch(query,()=>{highlighted.value=-1})
watch(filtered,items=>{if(highlighted.value>=items.length)highlighted.value=-1})
function syncViewport(){
 const viewport=window.visualViewport
 if(!viewport||!mobileDialog.value)return
 mobileDialog.value.style.height=viewport.height+'px'
 mobileDialog.value.style.top=viewport.offsetTop+'px'
}
watch(mobileOpened,active=>{
 const viewport=window.visualViewport
 if(!viewport)return
 if(active){
  viewport.addEventListener('resize',syncViewport)
  viewport.addEventListener('scroll',syncViewport)
  nextTick(syncViewport)
 }else stopViewport()
})
function stopViewport(){
 window.visualViewport?.removeEventListener('resize',syncViewport)
 window.visualViewport?.removeEventListener('scroll',syncViewport)
}
let composing=false
function endComposition(event){
 composing=false
 if(!isMobile.value&&opened.value&&query.value!==event.target.value){
  open(event.target.value)
  if(props.freeText)commit(query.value)
 }
}
function close(){
 composing=false
 opened.value=false
 highlighted.value=-1
 query.value=''
}
function closeMobile(restore=true){
 composing=false
 highlighted.value=-1
 const wasOpen=mobileOpened.value
 if(mobileDialog.value?.open)mobileDialog.value.close()
 mobileOpened.value=false
 query.value=''
 if(wasOpen&&restore!==false)nextTick(()=>{if(control.value?.isConnected&&!control.value.disabled&&control.value.getClientRects().length)control.value.focus({preventScroll:true})})
}
function commit(value){
 emit('update:modelValue',value)
 emit('change',value)
}
function choose(option){
 if(option.removalOnly&&!chosen(option))return
 if(props.remote&&!option.removalOnly)remember([option])
 emit('choose',option)
 if(props.multiple){
  const values=props.modelValue || []
  commit(chosen(option)?values.filter(v=>keyOf(v)!==keyOf(option.id)):[...values,option.id])
  highlighted.value=-1
  return
 }
 commit(props.preserveType?option.id:String(option.id))
 close()
 closeMobile()
}
function clear(){
 commit(props.multiple?[]:'')
 close()
 closeMobile()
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
 query.value=props.freeText?display.value:''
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
  return
 }
 open(props.freeText?display.value:'')
}
function onControlClick(){
 if(props.disabled)return
 if(!isMobile.value&&!opened.value)control.value?.focus()
 if(!isMobile.value&&!opened.value)open('')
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
 if(composing||event.isComposing||event.keyCode===229){event.stopPropagation();return}
 if(isMobile.value&&!mobileOpened.value){
  if(['Enter',' ','ArrowDown','ArrowUp'].includes(event.key)){event.preventDefault();event.stopPropagation();void openMobileDrawer()}
  return
 }
 if(mobileOpened.value&&event.key==='Escape'){event.preventDefault();event.stopPropagation();closeMobile();return}
 if(event.key==='ArrowDown'||event.key==='ArrowUp'){
  event.preventDefault()
  if(!opened.value&&!mobileOpened.value)open('')
  const size=filtered.value.length
  if(event.key==='ArrowDown'&&remoteMore.value&&!remoteLoading.value&&highlighted.value===size-1){void remoteSearch(true,true);return}
  if(!size)return
  highlighted.value=event.key==='ArrowDown'?(highlighted.value+1)%size:(highlighted.value<=0?size-1:highlighted.value-1)
  return
 }
 if(event.key==='Escape'&&opened.value){
  event.preventDefault()
  event.stopPropagation()
  close()
 }
 else if(event.key==='Enter'&&(opened.value||mobileOpened.value)){
  event.preventDefault()
  if(highlighted.value>=0&&filtered.value[highlighted.value]?.removalOnly){choose(filtered.value[highlighted.value]);return}
  if(remoteError.value){void remoteSearch();return}
  if(remoteLoading.value)return
  if(highlighted.value>=0&&filtered.value[highlighted.value])choose(filtered.value[highlighted.value])
  else if(props.freeText){if(mobileOpened.value)commit(query.value.trim());close();closeMobile()}
  else if(filtered.value.length)choose(filtered.value[0])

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
if(wizardStep)watch(wizardStep,()=>{close();closeMobile(false)})
watch(()=>props.disabled,value=>{if(value){close();closeMobile(false)}})
watch(isMobile,mobile=>{if(mobile)close();else closeMobile(false)})
onBeforeUnmount(()=>{clearTimeout(timer);requestSeq++;lookupSeq++;stopViewport();stopListening();if(mobileDialog.value?.open)mobileDialog.value.close()})
</script>
<template>
 <div ref="root" class="search-select" :class="{opened,disabled}">
  <div class="search-select-control" @click="onControlClick">
   <input
    ref="control"
    :value="opened?query:display"
    :aria-required="required"
    :title="display"
    type="text"
    role="combobox"
    aria-autocomplete="list"
    :aria-label="ariaLabel"
    :aria-expanded="isMobile?mobileOpened:opened"
    :aria-controls="!isMobile&&opened?uid+'-list':undefined"
    :aria-activedescendant="!isMobile&&opened&&highlighted>=0&&highlighted<filtered.length?optionId(highlighted):undefined"
    @beforeinput="isMobile && $event.preventDefault()"
    :maxlength="maxlength"
    :placeholder="opened&&!freeText?'输入关键词筛选…':placeholder"
    :inputmode="isMobile?'none':'text'"
    :disabled="disabled"
    autocomplete="off"
    @focus="onControlFocus"
    @input="if(!isMobile&&!composing&&!$event.isComposing&&(!opened||query!==$event.target.value)){open($event.target.value);if(freeText)commit($event.target.value)}"
    @compositionstart="composing=true" @compositionend="endComposition" @keydown="onKeydown"
    @blur="!isMobile&&close()"
   >
   <button v-if="allowEmpty&&display&&!disabled" type="button" class="search-select-clear" aria-label="清除选择" @mousedown.prevent @click.stop="clear">×</button>
   <span class="search-select-chevron" aria-hidden="true">⌄</span>
  </div>
  <Teleport v-if="opened&&!disabled&&!isMobile" :to="target">
  <div ref="list" class="search-select-options" :style="position" role="listbox" :id="uid+'-list'" :aria-multiselectable="multiple">
   <button v-if="allowEmpty" type="button" class="search-select-option search-select-empty" @mousedown.prevent @click="clear">{{emptyLabel}}</button>
   <button v-for="(option,index) in filtered" :id="optionId(index)" :class="{highlighted:index===highlighted}" :key="keyOf(option.id)" type="button" role="option" :aria-selected="chosen(option)" class="search-select-option" @mousedown.prevent @click="choose(option)">{{multiple&&chosen(option)?'✓ ':''}}{{option.name}}</button>
   <p v-if="remoteLoading" role="status">加载候选…</p><p v-else-if="remoteError" role="alert">{{remoteError}} <button type="button" @mousedown.prevent @click="remoteSearch()">重试候选</button></p><button v-else-if="remoteMore" type="button" class="search-select-option" @mousedown.prevent @click="remoteSearch(true)">加载更多</button><p v-if="!filtered.length&&!remoteLoading&&!remoteError&&!remoteMore" class="search-select-no-results"><slot v-if="!remote||!query.trim().startsWith('#')" name="no-results" :query="query.trim()" :choose="choose">没有匹配的结果</slot><template v-else>没有匹配的档案编号</template></p>
  </div>
  </Teleport>
  <Teleport v-if="mobileOpened&&!disabled&&isMobile" to="body">
   <dialog ref="mobileDialog" class="ss-mobile-dialog" :aria-label="ariaLabel" @cancel.self.prevent="closeMobile" @click.self="closeMobile">
    <div class="ss-mobile-layout" @click.self="closeMobile">
     <section class="ss-mobile-sheet">
      <div class="ss-mobile-handle" aria-hidden="true"></div>
      <header class="ss-mobile-head">
       <h3>{{ariaLabel||'选择选项'}}{{multiple?' · 已选 '+selection.length+' 人':''}}</h3>
       <button type="button" class="ss-mobile-close" :class="{done:multiple}" aria-label="关闭搜索" @click="closeMobile">{{multiple?'完成':'×'}}</button>
      </header>
      <div class="ss-mobile-search-bar">
       <input
        ref="mobileInput"
        v-model="query"
        type="search"
        :maxlength="maxlength"
        :placeholder="freeText?placeholder:'输入关键词筛选…'"
        :aria-label="ariaLabel+'搜索框'"
        role="combobox" aria-autocomplete="list" aria-expanded="true" :aria-controls="uid+'-mobile-list'"
        :aria-activedescendant="highlighted>=0&&highlighted<filtered.length?optionId(highlighted):undefined"
        @compositionstart="composing=true" @compositionend="endComposition" @keydown="onKeydown"
        autocomplete="off"
       >
       <button v-if="query" type="button" class="ss-mobile-query-clear" aria-label="清空搜索词" @click="query=''">清空</button>
      </div>
      <button v-if="freeText&&query.trim()" class="ss-mobile-option" type="button" @click="commit(query.trim());closeMobile()">使用输入内容「{{query}}」</button>
      <div class="ss-mobile-list" :id="uid+'-mobile-list'" role="listbox" :aria-multiselectable="multiple" :aria-label="ariaLabel">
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
        v-for="(option,index) in filtered"
        :id="optionId(index)" :class="{highlighted:index===highlighted}"
        :key="keyOf(option.id)"
        type="button"
        role="option"
        :aria-selected="chosen(option)"
        class="ss-mobile-option"
        @click="choose(option)"
       >
        <span>{{option.name}}</span>
        <i v-if="chosen(option)" aria-hidden="true">✓</i>
       </button>
       <p v-if="remoteLoading" role="status">加载候选…</p><p v-else-if="remoteError" role="alert">{{remoteError}} <button type="button" @mousedown.prevent @click="remoteSearch()">重试候选</button></p><button v-else-if="remoteMore" type="button" class="ss-mobile-option" @mousedown.prevent @click="remoteSearch(true)">加载更多</button><p v-if="!filtered.length&&!remoteLoading&&!remoteError&&!remoteMore" class="ss-mobile-no-results"><slot v-if="!remote||!query.trim().startsWith('#')" name="no-results" :query="query.trim()" :choose="choose">没有匹配的结果</slot><template v-else>没有匹配的档案编号</template></p>
      </div>
     </section>
    </div>
   </dialog>
  </Teleport>
 </div>
</template>
<style scoped>
.search-select{position:relative;display:block;min-width:0;width:100%;max-width:100%;font:inherit;color:var(--erp-text)}
.search-select-control{box-sizing:border-box;display:flex;align-items:center;gap:6px;min-width:0;width:100%;border:1px solid var(--erp-border);border-radius:10px;background:var(--erp-surface);padding:0 10px}
.search-select-control:focus-within{outline:2px solid var(--erp-accent);outline-offset:1px;border-color:var(--erp-accent)}
.search-select-control input{flex:1;min-width:0;width:100%;border:0!important;outline:0!important;box-shadow:none!important;background:transparent!important;color:var(--erp-text);padding:11px 2px!important;font:inherit}
.search-select-control input:disabled{cursor:not-allowed;opacity:.7}
.search-select-clear,.search-select-chevron{flex:0 0 auto;border:0;background:transparent;color:var(--erp-muted);padding:3px 4px;font:inherit}
.search-select-clear{font-size:18px;cursor:pointer}
.search-select-options{position:fixed;z-index:9999;box-sizing:border-box;overflow:auto;overscroll-behavior:contain;padding:5px;border:1px solid var(--erp-border);border-radius:12px;background:var(--erp-surface);box-shadow:0 12px 30px #101a3025}
.search-select-option{display:block;width:100%;border:0;border-radius:8px;background:transparent;color:var(--erp-text);padding:9px 10px;text-align:left;font:inherit;font-size:13px;cursor:pointer}
.search-select-option.highlighted,.search-select-option:hover,.search-select-option[aria-selected=true]{background:var(--erp-accent-soft);color:var(--erp-accent)}
.search-select-empty{color:var(--erp-muted);border-bottom:1px solid var(--erp-border);border-radius:0;margin-bottom:4px}
.search-select-no-results{margin:0;padding:12px 10px;color:var(--erp-muted);font-size:12px}
.search-select.disabled{opacity:.65}
@media(max-width:767.98px){
 .search-select-control{min-height:46px}
 .search-select-clear{min-width:44px;min-height:44px;display:grid;place-items:center}
}
</style>
<style>
.ss-mobile-dialog{margin:0;padding:0;border:0;background:transparent;color:var(--erp-text);width:100vw;max-width:100vw;height:100vh;height:100dvh;max-height:100vh;max-height:100dvh;inset:0}
.ss-mobile-dialog:not([open]){display:none}
.ss-mobile-dialog::backdrop{background:#101a30b0;backdrop-filter:none}
.ss-mobile-layout{width:100%;height:100%;display:flex;align-items:flex-end;justify-content:center}
.ss-mobile-sheet{width:100%;max-height:88vh;max-height:88dvh;background:var(--erp-surface);border-radius:20px 20px 0 0;border-top:1px solid var(--erp-border);display:flex;flex-direction:column;overflow:hidden;box-shadow:0 -14px 40px #101a3040;animation:ss-sheet-up var(--erp-motion-enter) var(--erp-motion-ease) both}
.ss-mobile-handle{width:40px;height:4px;border-radius:999px;background:var(--erp-border);margin:10px auto 2px;flex-shrink:0}
.ss-mobile-head{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:10px 16px 12px;border-bottom:1px solid var(--erp-border);flex-shrink:0}
.ss-mobile-head h3{margin:0;font-size:16px;font-weight:700;color:var(--erp-text)}
.ss-mobile-close{width:44px;height:44px;display:grid;place-items:center;border:0;border-radius:12px;background:var(--erp-subtle);color:var(--erp-muted);font-size:24px;line-height:1;cursor:pointer;touch-action:manipulation}
.ss-mobile-close.done{width:60px;font-size:14px}
.ss-mobile-search-bar{position:sticky;top:0;z-index:2;display:flex;align-items:center;gap:8px;padding:12px 16px;background:var(--erp-surface);border-bottom:1px solid var(--erp-border);flex-shrink:0}
.ss-mobile-search-bar input{flex:1;min-width:0;min-height:44px;padding:10px 14px;border:1px solid var(--erp-border);border-radius:12px;background:var(--erp-subtle);color:var(--erp-text);font:inherit;font-size:16px!important;outline:none}
.ss-mobile-search-bar input:focus{border-color:var(--erp-accent);background:var(--erp-surface)}
.ss-mobile-query-clear{min-height:44px;padding:0 12px;border:1px solid var(--erp-border);border-radius:10px;background:var(--erp-surface);color:var(--erp-muted);font-size:13px;font-weight:600;flex-shrink:0;touch-action:manipulation}
.ss-mobile-list{flex:1 1 auto;min-height:0;overflow-y:auto;overscroll-behavior-y:contain;-webkit-overflow-scrolling:touch;padding:8px 12px calc(16px + env(safe-area-inset-bottom,0px));display:grid;gap:4px;align-content:start}
.ss-mobile-option{display:flex;align-items:center;justify-content:space-between;gap:12px;width:100%;min-height:48px;padding:11px 14px;border:0;border-radius:12px;background:transparent;color:var(--erp-text);text-align:left;font:inherit;font-size:15px;cursor:pointer;touch-action:manipulation}
.ss-mobile-option span{overflow-wrap:anywhere;line-height:1.4}
.ss-mobile-option i{font-style:normal;font-weight:800;color:var(--erp-accent);flex-shrink:0}
.ss-mobile-option.highlighted,.ss-mobile-option[aria-selected=true]{background:var(--erp-accent-soft);color:var(--erp-accent);font-weight:700}
.ss-mobile-option-empty{color:var(--erp-muted);border:1px dashed var(--erp-border);margin-bottom:4px}
.ss-mobile-no-results{margin:0;padding:24px 12px;text-align:center;color:var(--erp-muted);font-size:14px}
@media(prefers-reduced-motion:reduce){.ss-mobile-sheet{animation:none}}
@keyframes ss-sheet-up{from{opacity:.7;transform:translateY(12px)}to{opacity:1;transform:translateY(0)}}
</style>
