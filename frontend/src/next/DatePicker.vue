<script setup>
import {computed,inject,nextTick,onBeforeUnmount,onMounted,ref,watch} from 'vue'

const props=defineProps({
 modelValue:{type:String,default:''},
 ariaLabel:{type:String,default:'选择日期'},
 placeholder:{type:String,default:'年 / 月 / 日'},
 required:Boolean,
 disabled:Boolean,
 min:{type:String,default:''},
 max:{type:String,default:''},
 name:{type:String,default:''},
 id:{type:String,default:''}
})
const emit=defineEmits(['update:modelValue','change'])
const root=ref(null),input=ref(null),popup=ref(null)
const opened=ref(false),viewMode=ref('days'),viewDate=ref(new Date()),inputText=ref(''),suppressFocusOpen=ref(false)
const teleportTarget=ref(null),popupStyle=ref({})
const partial=ref(false)
const removeTransient=inject('wizard-transient-draft',null)?.(()=>partial.value)
const weekdays=['一','二','三','四','五','六','日']
const months=['1月','2月','3月','4月','5月','6月','7月','8月','9月','10月','11月','12月']
const pad=n=>String(n).padStart(2,'0')
function isoFromDate(d){return d.getFullYear()+'-'+pad(d.getMonth()+1)+'-'+pad(d.getDate())}
function parseIso(value){
 const m=String(value||'').match(/^(\d{4})-(\d{2})-(\d{2})$/)
 if(!m)return null
 const y=Number(m[1]),month=Number(m[2]),day=Number(m[3])
 const d=new Date(y,month-1,day)
 return d.getFullYear()===y&&d.getMonth()===month-1&&d.getDate()===day?d:null
}
function parseText(value){
 const text=String(value||'').trim()
 if(!text)return ''
 let m=text.match(/^(\d{4})\s*(?:[-/.年])\s*(\d{1,2})\s*(?:[-/.月])\s*(\d{1,2})\s*日?$/)
 if(!m)m=text.match(/^(\d{4})(\d{2})(\d{2})$/)
 if(!m)return null
 const y=Number(m[1]),month=Number(m[2]),day=Number(m[3])
 const d=new Date(y,month-1,day)
 if(d.getFullYear()!==y||d.getMonth()!==month-1||d.getDate()!==day)return null
 const iso=isoFromDate(d)
 if(props.min&&iso<props.min)return null
 if(props.max&&iso>props.max)return null
 return iso
}
function displayDate(value){
 const d=parseIso(value)
 return d?d.getFullYear()+'年'+pad(d.getMonth()+1)+'月'+pad(d.getDate())+'日':''
}
function syncFromModel(value){
 partial.value=false
 inputText.value=displayDate(value)
 const d=parseIso(value)
 if(d)viewDate.value=new Date(d.getFullYear(),d.getMonth(),1)
}
watch(()=>props.modelValue,value=>syncFromModel(value),{immediate:true})
const year=computed(()=>viewDate.value.getFullYear())
const month=computed(()=>viewDate.value.getMonth())
const monthTitle=computed(()=>year.value+'年')
const monthRange=computed(()=>Math.floor(year.value/12)*12)
const yearOptions=computed(()=>Array.from({length:12},(_,i)=>monthRange.value+i))
const calendarDays=computed(()=>{
 const first=new Date(year.value,month.value,1)
 const offset=(first.getDay()+6)%7
 const start=new Date(year.value,month.value,1-offset)
 return Array.from({length:42},(_,i)=>{
  const d=new Date(start)
  d.setDate(start.getDate()+i)
  const iso=isoFromDate(d)
  return {iso,day:d.getDate(),inMonth:d.getMonth()===month.value,today:iso===isoFromDate(new Date()),selected:iso===props.modelValue,disabled:(!!props.min&&iso<props.min)||(!!props.max&&iso>props.max)}
 })
})
const todayIso=computed(()=>isoFromDate(new Date()))
const canChooseToday=computed(()=>!(props.min&&todayIso.value<props.min)&&!(props.max&&todayIso.value>props.max))
function setViewDate(y,m){viewDate.value=new Date(y,m,1)}
function movePeriod(delta){
 if(viewMode.value==='days')setViewDate(year.value,month.value+delta)
 else if(viewMode.value==='months')setViewDate(year.value+delta,month.value)
 else setViewDate(year.value+delta*12,month.value)
}
function chooseMonth(m){setViewDate(year.value,m);viewMode.value='days'}
function chooseYear(y){setViewDate(y,month.value);viewMode.value='months'}
function restoreInputFocus(){
 suppressFocusOpen.value=true
 input.value?.focus({preventScroll:true})
 queueMicrotask(()=>{suppressFocusOpen.value=false})
}
function onInputFocus(){if(!suppressFocusOpen.value)openCalendar()}
function selectDate(iso){
 const d=parseIso(iso)
 if(!d)return
 if((props.min&&iso<props.min)||(props.max&&iso>props.max))return
 emit('update:modelValue',iso);emit('change',iso)
 partial.value=false
 inputText.value=displayDate(iso)
 input.value?.setCustomValidity('')
 opened.value=false
 restoreInputFocus()
}
function clearDate(){
 emit('update:modelValue','');emit('change','')
 partial.value=false;inputText.value='';input.value?.setCustomValidity('')
 opened.value=false;restoreInputFocus()
}
function selectToday(){if(canChooseToday.value)selectDate(todayIso.value)}
function onInput(event){
 const value=event.target.value
 inputText.value=value
 const parsed=parseText(value)
 partial.value=parsed===null
 if(parsed!==null){
  emit('update:modelValue',parsed)
  input.value?.setCustomValidity('')
 }else{
  input.value?.setCustomValidity('请输入有效日期，例如 2026-12-01')
 }
}
function onBlur(){
 const parsed=parseText(inputText.value)
 if(parsed!==null){
  partial.value=false
  inputText.value=displayDate(parsed)
  emit('update:modelValue',parsed)
 }else if(!inputText.value.trim()){
  emit('update:modelValue','')
  input.value?.setCustomValidity('')
 }
}
function positionPopup(){
 if(!opened.value||!root.value||!popup.value)return
 const anchor=root.value.getBoundingClientRect()
 const width=Math.min(312,window.innerWidth-24)
 popupStyle.value={width:width+'px',left:'0px',top:'0px',visibility:popupStyle.value.visibility==='visible'?'visible':'hidden'}
 nextTick(()=>{
  if(!opened.value||!popup.value)return
  const height=popup.value.getBoundingClientRect().height
  const left=Math.max(12,Math.min(anchor.left,window.innerWidth-width-12))
  const below=window.innerHeight-anchor.bottom-10
  const above=anchor.top-10
  let top=below>=height?anchor.bottom+8:above>=height?anchor.top-height-8:Math.max(12,Math.min(anchor.bottom+8,window.innerHeight-height-12))
  popupStyle.value={width:width+'px',left:left+'px',top:top+'px',visibility:'visible'}
 })
}
async function openCalendar(){
 if(props.disabled)return
 if(!opened.value){
  const d=parseIso(props.modelValue)
  if(d)setViewDate(d.getFullYear(),d.getMonth())
  else {const now=new Date();setViewDate(now.getFullYear(),now.getMonth())}
  viewMode.value='days';opened.value=true
  await nextTick();positionPopup()
 }
}
function toggleCalendar(){if(opened.value)opened.value=false;else openCalendar()}
function onOutsidePointer(event){
 if(!opened.value)return
 if(root.value?.contains(event.target)||popup.value?.contains(event.target))return
 opened.value=false
}
function onDocumentKeydown(event){
 if(event.key!=='Escape'||!opened.value||event.isComposing||event.keyCode===229)return
 // A partial wizard date participates in the parent dialog's discard prompt.
 if(!(partial.value&&removeTransient)){
  event.preventDefault()
  event.stopPropagation()
 }
 opened.value=false
 restoreInputFocus()
}
function onPositionChange(){if(opened.value)positionPopup()}
onMounted(()=>{
 teleportTarget.value=root.value?.closest('dialog')||document.body
 document.addEventListener('pointerdown',onOutsidePointer,true)
 document.addEventListener('keydown',onDocumentKeydown,true)
 window.addEventListener('resize',onPositionChange)
 window.addEventListener('scroll',onPositionChange,true)
})
onBeforeUnmount(()=>{
 removeTransient?.()
 document.removeEventListener('pointerdown',onOutsidePointer,true)
 document.removeEventListener('keydown',onDocumentKeydown,true)
 window.removeEventListener('resize',onPositionChange)
 window.removeEventListener('scroll',onPositionChange,true)
})
</script>

<template>
 <div ref="root" class="erp-date-picker" :class="{opened,disabled}" @keydown.down.prevent="openCalendar">
  <input ref="input" :id="id||undefined" :name="name||undefined" type="text" inputmode="numeric" autocomplete="off"
   :value="inputText" :placeholder="placeholder" :required="required" :disabled="disabled"
   :aria-label="ariaLabel" :aria-haspopup="'dialog'" :aria-expanded="opened" @keydown.enter="e=>{if(!e.isComposing&&e.keyCode!==229)e.preventDefault()}" @input="onInput" @blur="onBlur" @focus="onInputFocus">
  <button class="erp-date-trigger" type="button" :disabled="disabled" :aria-label="'打开'+ariaLabel" :aria-expanded="opened" @mousedown.prevent @click="toggleCalendar">
   <svg viewBox="0 0 20 20" aria-hidden="true"><rect x="3" y="5" width="14" height="12" rx="2"/><path d="M6.5 3.5v3M13.5 3.5v3M3 8.5h14"/></svg>
  </button>
 </div>
 <Teleport v-if="teleportTarget" :to="teleportTarget">
  <section v-if="opened" ref="popup" class="erp-calendar-popover" :style="popupStyle" role="dialog" :aria-label="ariaLabel+'日历'" @pointerdown.stop>
   <header class="erp-calendar-header">
    <div class="erp-calendar-heading">
     <button type="button" class="erp-calendar-month" :class="{active:viewMode==='months'}" @click="viewMode=viewMode==='months'?'days':'months'">{{months[month]}}<span>⌄</span></button>
     <button type="button" class="erp-calendar-year" :class="{active:viewMode==='years'}" @click="viewMode=viewMode==='years'?'days':'years'">{{year}}<span>⌄</span></button>
    </div>
    <div class="erp-calendar-nav">
     <button type="button" aria-label="上一个" @click="movePeriod(-1)">‹</button>
     <button type="button" aria-label="下一个" @click="movePeriod(1)">›</button>
    </div>
   </header>
   <div v-if="viewMode==='days'" class="erp-calendar-days">
    <div class="erp-calendar-weekdays"><span v-for="day in weekdays" :key="day">{{day}}</span></div>
    <div class="erp-calendar-grid">
     <button v-for="day in calendarDays" :key="day.iso" type="button"
      :class="{outside:!day.inMonth,today:day.today,selected:day.selected}"
      :disabled="day.disabled" :aria-pressed="day.selected" :aria-label="day.iso"
      @click="selectDate(day.iso)">{{day.day}}</button>
    </div>
   </div>
   <div v-else-if="viewMode==='months'" class="erp-calendar-choice-grid months">
    <button v-for="(name,index) in months" :key="name" type="button" :class="{selected:index===month}" @click="chooseMonth(index)">{{name}}</button>
   </div>
   <div v-else class="erp-calendar-choice-grid years">
    <button v-for="y in yearOptions" :key="y" type="button" :class="{selected:y===year}" @click="chooseYear(y)">{{y}}</button>
   </div>
   <footer class="erp-calendar-footer">
    <button type="button" class="clear" :disabled="!modelValue&&!inputText" @click="clearDate">清空</button>
    <button type="button" class="today" :disabled="!canChooseToday" @click="selectToday">今天</button>
   </footer>
  </section>
 </Teleport>
</template>

<style scoped>
.erp-date-picker{position:relative;display:flex;align-items:center;width:100%;min-width:155px}
.erp-date-picker>input{width:100%;height:42px;min-width:0;padding:10px 42px 10px 13px!important;border:1px solid var(--erp-border)!important;border-radius:10px!important;background:var(--erp-surface)!important;color:var(--erp-text)!important;font:inherit!important;font-size:12px!important;line-height:20px;transition:none}
.erp-date-picker>input::placeholder{color:var(--erp-muted);opacity:.78}
.erp-date-picker>input:hover{border-color:color-mix(in srgb,var(--erp-accent) 45%,var(--erp-border))!important}
.erp-date-picker>input:focus{outline:0!important;border-color:var(--erp-accent)!important;box-shadow:0 0 0 3px color-mix(in srgb,var(--erp-accent) 13%,transparent)!important}
.erp-date-picker.opened>input{border-color:var(--erp-accent)!important}
.erp-date-trigger{position:absolute;right:7px;top:50%;transform:translateY(-50%);width:29px;height:29px;display:grid;place-items:center;padding:0;border:0;border-radius:8px;background:transparent;color:var(--erp-muted);transition:background var(--erp-motion-fast),color var(--erp-motion-fast)}
.erp-date-trigger:hover{background:var(--erp-accent-soft);color:var(--erp-accent)}
.erp-date-trigger svg{width:16px;height:16px;fill:none;stroke:currentColor;stroke-width:1.55;stroke-linecap:round;stroke-linejoin:round}
.erp-date-picker.disabled{opacity:.58}.erp-date-picker.disabled .erp-date-trigger{cursor:not-allowed}
.erp-calendar-popover{box-sizing:border-box;position:fixed;z-index:10000;max-height:min(430px,calc(100dvh - 24px));overflow:auto;padding:13px;border:1px solid color-mix(in srgb,var(--erp-muted) 45%,var(--erp-border));border-radius:16px;background:var(--erp-surface);color:var(--erp-text);box-shadow:0 18px 55px #14274726,0 3px 10px #1427470d;overscroll-behavior:contain;animation:erp-calendar-in var(--erp-motion-menu) var(--erp-motion-ease) both}
.erp-calendar-header{display:flex;align-items:center;justify-content:space-between;gap:10px;margin-bottom:12px}
.erp-calendar-heading{display:flex;align-items:center;gap:4px}
.erp-calendar-heading button{display:inline-flex;align-items:center;gap:5px;padding:7px 8px;border:0;border-radius:8px;background:transparent;color:var(--erp-text);font-size:14px;font-weight:700}
.erp-calendar-heading button span{font-size:12px;color:var(--erp-muted)}
.erp-calendar-heading button:hover,.erp-calendar-heading button.active{background:var(--erp-accent-soft);color:var(--erp-accent)}
.erp-calendar-nav{display:flex;gap:5px}
.erp-calendar-nav button{width:29px;height:29px;border:1px solid var(--erp-border);border-radius:9px;background:var(--erp-surface);color:var(--erp-muted);font-size:21px;line-height:1}
.erp-calendar-nav button:hover{border-color:var(--erp-accent);background:var(--erp-accent-soft);color:var(--erp-accent)}
.erp-calendar-weekdays,.erp-calendar-grid{display:grid;grid-template-columns:repeat(7,minmax(0,1fr));gap:4px}
.erp-calendar-weekdays{margin-bottom:5px}
.erp-calendar-weekdays span{height:29px;display:grid;place-items:center;color:var(--erp-muted);font-size:11px;font-weight:650}
.erp-calendar-grid button{height:34px;min-width:0;padding:0;border:1px solid transparent;border-radius:9px;background:transparent;color:var(--erp-text);font-size:12px;font-variant-numeric:tabular-nums;transition:background var(--erp-motion-fast),border-color var(--erp-motion-fast),color var(--erp-motion-fast)}
.erp-calendar-grid button:hover:not(:disabled):not(.selected){background:var(--erp-accent-soft);color:var(--erp-accent)}
.erp-calendar-grid button.outside:not(.selected){color:var(--erp-muted)}
.erp-calendar-grid button.today:not(.selected){border-color:color-mix(in srgb,var(--erp-accent) 45%,var(--erp-border));color:var(--erp-accent);font-weight:700}
.erp-calendar-grid button.selected{background:var(--erp-accent);border-color:var(--erp-accent);color:var(--erp-on-accent);font-weight:750;box-shadow:0 3px 9px color-mix(in srgb,var(--erp-accent) 28%,transparent)}
.erp-calendar-grid button:disabled{opacity:.48;cursor:not-allowed}
.erp-calendar-choice-grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:8px;padding:5px 0 9px}
.erp-calendar-choice-grid button{height:43px;border:1px solid transparent;border-radius:10px;background:var(--erp-subtle);color:var(--erp-text);font-size:12px;font-weight:600}
.erp-calendar-choice-grid button:hover{border-color:var(--erp-accent);background:var(--erp-accent-soft);color:var(--erp-accent)}
.erp-calendar-choice-grid button.selected{background:var(--erp-accent);color:var(--erp-on-accent)}
.erp-calendar-footer{display:flex;align-items:center;justify-content:space-between;border-top:1px solid var(--erp-border);margin-top:11px;padding-top:10px}
.erp-calendar-footer button{border:0;border-radius:8px;padding:6px 9px;background:transparent;font-size:12px;font-weight:650}
.erp-calendar-footer button.clear{color:var(--erp-muted)}.erp-calendar-footer button.today{color:var(--erp-accent)}
.erp-calendar-footer button:hover:not(:disabled){background:var(--erp-accent-soft)}
.erp-calendar-footer button:disabled{opacity:.35;cursor:not-allowed}
@keyframes erp-calendar-in{from{opacity:0;transform:translateY(-4px) scale(.985)}to{opacity:1;transform:translateY(0) scale(1)}}
@media(max-width:767.98px){.erp-date-picker{min-width:0}.erp-date-picker>input{height:44px;font-size:16px!important}.erp-date-trigger{width:44px;height:44px;right:0}.erp-calendar-heading button,.erp-calendar-choice-grid button{min-height:44px}.erp-calendar-popover{padding:12px;max-height:calc(100dvh - 24px)}.erp-calendar-grid button{height:38px;font-size:13px}.erp-calendar-nav button{width:44px;height:44px}.erp-calendar-footer button{min-height:44px;min-width:44px;padding:8px 14px;font-size:13px}}
@media(prefers-reduced-motion:reduce){.erp-calendar-popover{animation:none}.erp-date-trigger,.erp-calendar-grid button{transition:none}}
</style>
