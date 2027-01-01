<script setup>
import {ref,onMounted,onBeforeUnmount,nextTick} from 'vue'
const props=defineProps({title:{type:String,required:true},busy:Boolean,description:String,wide:Boolean,side:Boolean,origin:Object,stepped:Boolean,beforeClose:Function})
const emit=defineEmits(['close'])
const dialog=ref(null),panel=ref(null),closing=ref(false)
let previous,timer,finished=false
const motionMedia=window.matchMedia('(prefers-reduced-motion: reduce)')
function finishClose(){if(finished||!closing.value)return;clearTimeout(timer);if(props.busy){closing.value=false;return}finished=true;emit('close')}
function onPanelAnimationEnd(event){if(event.target===panel.value&&closing.value&&['erp-pop-out','erp-sheet-out','erp-side-out'].includes(event.animationName))finishClose()}
function onMotionPreference(event){if(event.matches&&closing.value)finishClose()}
const reduced=()=>motionMedia.matches
// Handle only the dialog's own cancel event (Escape), not a file input's bubbling cancel.
function close(){
 if(props.busy||closing.value)return
 if(props.beforeClose && !props.beforeClose())return
 if(reduced()){emit('close');return}
 closing.value=true
 // Complete on CSS animation end; fallback covers hidden tabs and cancellation.
 nextTick(()=>{if(!closing.value||finished||!panel.value)return;const duration=parseFloat(getComputedStyle(panel.value).animationDuration)*1000||0;timer=setTimeout(finishClose,duration+40)})
}
defineExpose({requestClose:close})
onMounted(async()=>{
 motionMedia.addEventListener('change',onMotionPreference);previous=document.activeElement;await nextTick()
 if(!dialog.value?.isConnected)return
 dialog.value.showModal()
 const rect=panel.value.getBoundingClientRect()
 const source=props.origin||previous?.getBoundingClientRect?.()
 const x=source?(source.x+source.width/2):rect.x+rect.width/2
 const y=source?(source.y+source.height/2):rect.y+rect.height/2
 dialog.value.style.setProperty('--pop-x',Math.max(-8,Math.min(8,x-(rect.x+rect.width/2)))+'px')
 dialog.value.style.setProperty('--pop-y',Math.max(-8,Math.min(8,y-(rect.y+rect.height/2)))+'px')
 dialog.value.classList.add('entered')
})
onBeforeUnmount(()=>{motionMedia.removeEventListener('change',onMotionPreference);clearTimeout(timer);if(dialog.value?.open)dialog.value.close();if(previous?.isConnected&&previous!==document.activeElement&&!previous.matches(':disabled'))previous.focus?.({preventScroll:true})})
</script>
<template>
 <Teleport to="body">
  <dialog ref="dialog" class="erp-dialog" :class="{wide,closing,side}" :aria-label="title" :aria-busy="busy" @keydown.esc="if(busy||closing){$event.preventDefault();$event.stopPropagation()}" @cancel.self.prevent="close" @click.self="close">
   <div class="erp-dialog-layout" :inert="closing" :class="{'with-dock':stepped}" @click.self="close">
    <section ref="panel" class="erp-dialog-panel" @animationend="onPanelAnimationEnd">
     <div class="erp-sheet-handle" aria-hidden="true"></div>
     <header class="erp-dialog-header"><div><h2>{{title}}</h2><p v-if="description">{{description}}</p></div><button type="button" class="erp-dialog-close" aria-label="关闭" :disabled="busy" @click="close">×</button></header>
     <slot name="subheader"/>
     <div v-if="stepped" class="erp-dialog-scroll"><slot/></div>
     <div v-else class="erp-dialog-body-wrap"><slot/></div>
     <slot v-if="!stepped" name="footer"/>
    </section>
    <slot v-if="stepped" name="footer"/>
   </div>
  </dialog>
 </Teleport>
</template>
<style>
.erp-dialog{--pop-x:0px;--pop-y:0px;border:0;background:transparent;color:var(--erp-text);padding:22px;width:min(760px,100vw);max-width:100vw;max-height:100dvh;overflow:visible}
.erp-dialog:not([open]){display:none}.erp-dialog::backdrop{background:#101a30a6;animation:erp-fade var(--erp-motion-enter) var(--erp-motion-ease) both}
.erp-dialog-layout{display:flex;align-items:center;justify-content:center;max-height:calc(100dvh - 44px)}
.erp-dialog-panel{width:min(540px,100%);max-height:calc(100dvh - 44px);overflow:auto;overscroll-behavior:contain;border:1px solid var(--erp-border);border-radius:22px;background:var(--erp-surface);box-shadow:0 28px 85px #101a3040;opacity:0;scrollbar-width:thin}
.erp-sheet-handle{display:none}
.erp-dialog-body-wrap{display:contents}
.erp-dialog.wide .erp-dialog-panel{width:min(680px,100%)}
.erp-dialog-layout.with-dock{flex-direction:column;gap:14px}
.with-dock .erp-dialog-panel{display:flex;flex-direction:column;max-height:65dvh;min-height:0;overflow:hidden}
.with-dock .erp-dialog-header{flex-shrink:0}
.erp-dialog-scroll{min-height:0;overflow-y:auto;overscroll-behavior-y:contain;-webkit-overflow-scrolling:touch}
.erp-dialog.entered .erp-dialog-panel{animation:erp-pop-in var(--erp-motion-enter) var(--erp-motion-ease) both}
.erp-dialog.closing .erp-dialog-panel{animation:erp-pop-out var(--erp-motion-exit) ease-in both}
.erp-dialog-header{display:flex;align-items:flex-start;justify-content:space-between;gap:16px;padding:22px 26px 16px;border-bottom:1px solid var(--erp-border);position:sticky;top:0;z-index:3;background:var(--erp-surface)}
.erp-dialog-header h2{font-size:19px;letter-spacing:-.02em;margin:0}.erp-dialog-header p{font-size:13px;color:var(--erp-muted);margin:6px 0 0;line-height:1.6}
.erp-dialog-close{flex-shrink:0;width:34px;height:34px;display:grid;place-items:center;border:0;border-radius:11px;background:var(--erp-subtle);color:var(--erp-muted);transition:color var(--erp-motion-menu);font-size:24px;line-height:1;cursor:pointer}.erp-dialog-close:hover{color:var(--erp-text)}
@keyframes erp-pop-in{from{opacity:.7;transform:translate(var(--pop-x),var(--pop-y)) scale(.985)}to{opacity:1;transform:none}}
@keyframes erp-pop-out{from{opacity:1;transform:none}to{opacity:0;transform:translate(var(--pop-x),var(--pop-y)) scale(.985)}}
@keyframes erp-sheet-in{from{opacity:.7;transform:translateY(12px)}to{opacity:1;transform:translateY(0)}}
@keyframes erp-sheet-out{from{opacity:1;transform:translateY(0)}to{opacity:0;transform:translateY(12px)}}
@keyframes erp-fade{from{opacity:0}to{opacity:1}}
@keyframes erp-side-in{from{opacity:.7;transform:translateX(12px)}to{opacity:1;transform:none}}
@keyframes erp-side-out{from{opacity:1;transform:none}to{opacity:0;transform:translateX(12px)}}
.erp-dialog.closing::backdrop{animation:erp-fade var(--erp-motion-exit) ease-in reverse both}
@media(min-width:768px){
 .erp-dialog.side{width:min(460px,46vw);margin:auto 0 auto auto;padding:14px}
 .erp-dialog.side::backdrop{background:#101a3026;backdrop-filter:none}
 .erp-dialog.side.entered .erp-dialog-panel{animation:erp-side-in var(--erp-motion-enter) var(--erp-motion-ease) both}
 .erp-dialog.side.closing .erp-dialog-panel{animation:erp-side-out var(--erp-motion-exit) ease-in both}
}
@media(max-width:767.98px){
 .erp-dialog{box-sizing:border-box;margin:0;padding:env(safe-area-inset-top,0px) env(safe-area-inset-right,0px) 0 env(safe-area-inset-left,0px);width:100vw;max-width:100vw;height:100vh;height:100dvh;max-height:100vh;max-height:100dvh;inset:0}
 .erp-dialog-layout,.erp-dialog-layout.with-dock{width:100%;height:100%;max-height:100%;align-items:flex-end;justify-content:flex-end;gap:0}
 .erp-dialog-panel,.erp-dialog.wide .erp-dialog-panel,.with-dock .erp-dialog-panel{width:100%;max-width:100%;max-height:88vh;max-height:88dvh;border-radius:20px 20px 0 0;border-bottom:0;display:flex;flex-direction:column;overflow:hidden;box-shadow:0 -12px 40px #101a3038}
 .erp-dialog-body-wrap:last-child{padding-bottom:env(safe-area-inset-bottom,0px)}
 .erp-sheet-handle{display:block;width:40px;height:4px;border-radius:999px;background:var(--erp-border);margin:10px auto 2px;flex-shrink:0}
 .erp-dialog-header{flex-shrink:0;position:static;padding:12px 16px 14px;align-items:center}
 .erp-dialog-header h2{font-size:17px}
 .erp-dialog-close{width:44px;height:44px;border-radius:12px}
 .erp-dialog-layout.with-dock{align-items:center;gap:10px}
 .erp-dialog.wide .with-dock .erp-dialog-panel{border-radius:20px;border-bottom:1px solid var(--erp-border);width:calc(100% - 20px)}
 .erp-dialog-body-wrap,.erp-dialog-scroll{display:block;flex:1 1 auto;min-height:0;overflow-y:auto;overscroll-behavior-y:contain;-webkit-overflow-scrolling:touch}
 .erp-dialog-panel>:last-child:not(.erp-dialog-body-wrap):not(.erp-dialog-scroll){flex-shrink:0}
 .erp-dialog.entered .erp-dialog-panel{animation:erp-sheet-in var(--erp-motion-enter) var(--erp-motion-ease) both}
 .erp-dialog.closing .erp-dialog-panel{animation:erp-sheet-out var(--erp-motion-exit) ease-in both}
}
@media(prefers-reduced-motion:reduce){.erp-dialog-close{transition:none}.erp-dialog.entered .erp-dialog-panel,.erp-dialog::backdrop{animation:none!important;opacity:1}}
</style>
