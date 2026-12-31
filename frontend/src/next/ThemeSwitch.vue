<script>
import {ref,onMounted,onBeforeUnmount} from 'vue'
import ErpIcon from './theme/ErpIcon.vue'
const media=window.matchMedia('(prefers-color-scheme: dark)')
const key='erp-next-theme'
function saved(){try{return localStorage.getItem(key)}catch{return null}}
let preference=saved()
const dark=ref(false)
</script>
<script setup>
function sync(){
 dark.value=preference==='dark'||(preference!=='light'&&media.matches)
 apply()
}
function apply(){document.documentElement.dataset.erpTheme=dark.value?'dark':'light'}
function toggle(){
 preference=dark.value?'light':'dark'
 try{localStorage.setItem(key,preference)}catch{}
 sync()
}
sync()
onMounted(()=>media.addEventListener('change',sync))
onBeforeUnmount(()=>media.removeEventListener('change',sync))
</script>
<template><button type="button" class="theme-switch" role="switch" :aria-checked="dark" :aria-label="dark?'切换浅色主题':'切换深色主题'" :title="dark?'切换浅色主题':'切换深色主题'" :class="{dark}" @click="toggle"><span class="switch-sun" aria-hidden="true"><ErpIcon name="sun"/></span><span class="switch-moon" aria-hidden="true"><ErpIcon name="moon"/></span><span class="switch-thumb" aria-hidden="true"><span><ErpIcon :name="dark?'moon':'sun'"/></span></span></button></template>
<style>
.theme-switch{position:relative;isolation:isolate;display:flex;align-items:center;justify-content:space-between;width:72px;height:var(--erp-control-size);border:1px solid var(--erp-border);border-radius:999px;padding:0 9px;background:var(--erp-subtle);color:var(--erp-muted);flex-shrink:0;box-shadow:inset 0 2px 5px #101a3012;transition:background var(--erp-motion-fast),border-color var(--erp-motion-fast)}.switch-sun,.switch-moon{font-size:17px;line-height:1}.switch-thumb{position:absolute;display:grid;place-items:center;left:3px;top:calc((100% - 29px) / 2);width:29px;height:29px;border-radius:50%;background:#fff;color:var(--erp-warning);box-shadow:0 3px 9px #101a3030;transition:transform var(--erp-motion-enter) var(--erp-motion-spring),background var(--erp-motion-fast),color var(--erp-motion-fast)}.switch-thumb span{font-size:20px;line-height:1;transition:transform var(--erp-motion-enter) var(--erp-motion-spring)}.theme-switch.dark .switch-thumb{transform:translateX(35px);background:var(--erp-accent);color:var(--erp-on-accent)}.theme-switch.dark .switch-thumb span{transform:rotate(-25deg)}.theme-switch:active .switch-thumb{scale:1.04 .96}.theme-switch:focus-visible{outline:2px solid var(--erp-accent);outline-offset:4px}.theme-switch:hover{border-color:var(--erp-accent)}@media(prefers-reduced-motion:reduce){.switch-thumb,.switch-thumb span,.theme-switch{transition:none!important}.theme-switch:active .switch-thumb{scale:1}}
@media(pointer:coarse){.theme-switch{min-height:44px}}
</style>
