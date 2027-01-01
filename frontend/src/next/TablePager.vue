<script setup>
import {computed} from 'vue'

const props=defineProps({
 page:{type:Number,default:1},
 pageSize:{type:Number,default:20},
 total:{type:Number,default:0},
 options:{type:Array,default:()=>[10,20,50,100]},
 label:{type:String,default:'列表分页'}
})
const emit=defineEmits(['update:page','update:pageSize'])

const validSize=n=>Number.isSafeInteger(n)&&n>0
const sizes=computed(()=>[...new Set(props.options.filter(validSize))])
const size=computed(()=>validSize(props.pageSize)?props.pageSize:(sizes.value[0]??20))
const count=computed(()=>validSize(props.total)?props.total:0)
const totalPages=computed(()=>Math.max(1,Math.ceil(count.value/size.value)))
function clampPage(n){
 return Number.isFinite(n)?Math.min(Math.max(1,Math.trunc(n)),totalPages.value):1
}
const current=computed(()=>clampPage(props.page))
const start=computed(()=>count.value?(current.value-1)*size.value+1:0)
const end=computed(()=>Math.min(count.value,current.value*size.value))
const visiblePages=computed(()=>{
 const total=totalPages.value,cur=current.value
 if(total<=7)return Array.from({length:total},(_,i)=>i+1)
 const pages=[1]
 const left=Math.max(2,cur-1),right=Math.min(total-1,cur+1)
 if(left>2)pages.push('…')
 for(let i=left;i<=right;i++)pages.push(i)
 if(right<total-1)pages.push('…')
 pages.push(total)
 return pages
})

function go(next){
 const target=clampPage(next)
 if(target!==props.page)emit('update:page',target)
}
function changeSize(event){
 const next=Number(event.target.value)
 if(!sizes.value.includes(next)||next===size.value)return
 emit('update:pageSize',next)
 emit('update:page',1)
}
</script>
<template>
 <nav v-if="count>0" class="erp-pager" :aria-label="label">
  <div class="erp-pager-meta">
   <span>第 {{start}}–{{end}} 条，共 {{count}} 条</span>
   <label class="erp-pager-size">每页
    <select :value="size" aria-label="每页显示条数" @change="changeSize">
     <option v-for="size in sizes" :key="size" :value="size">{{size}} 条</option>
    </select>
   </label>
  </div>
  <div class="erp-pager-controls">
   <button type="button" class="secondary-button" :disabled="current<=1" @click="go(current-1)">上一页</button>
   <template v-for="(item,idx) in visiblePages" :key="'p-'+idx">
    <span v-if="item==='…'" class="erp-pager-ellipsis">…</span>
    <button v-else type="button" class="erp-pager-btn" :class="{active:current===item}" :aria-current="current===item?'page':undefined" @click="go(item)">{{item}}</button>
   </template>
   <button type="button" class="secondary-button" :disabled="current>=totalPages" @click="go(current+1)">下一页</button>
  </div>
 </nav>
</template>
<style scoped>
.erp-pager{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;padding-top:10px;font-size:12px;color:var(--erp-muted)}
.erp-pager-meta{display:flex;align-items:center;gap:12px;flex-wrap:wrap;font-variant-numeric:tabular-nums}
.erp-pager-size{display:inline-flex;align-items:center;gap:6px;white-space:nowrap}
.erp-pager-size select{border:1px solid var(--erp-border);border-radius:8px;background:var(--erp-surface);color:var(--erp-text);padding:5px 8px;font:inherit;font-size:12px;cursor:pointer}
.erp-pager-controls{display:flex;align-items:center;gap:6px;flex-wrap:wrap}
.erp-pager-btn{min-width:32px;height:32px;padding:0 8px;border:1px solid var(--erp-border);border-radius:8px;background:var(--erp-surface);color:var(--erp-text);font:inherit;font-size:12px;font-weight:600;cursor:pointer;font-variant-numeric:tabular-nums;transition:background var(--erp-motion-fast),border-color var(--erp-motion-fast),color var(--erp-motion-fast)}
.erp-pager-controls button:disabled{cursor:not-allowed;transition:none}
.erp-pager-btn:hover:not(.active):enabled{background:var(--erp-accent-soft);color:var(--erp-accent);border-color:var(--erp-accent)}
.erp-pager-btn.active{background:var(--erp-accent);border-color:var(--erp-accent);color:var(--erp-on-accent)}
.erp-pager-ellipsis{padding:0 2px;color:var(--erp-muted)}
.erp-pager-size select{min-height:var(--erp-control-size);font-variant-numeric:tabular-nums}
@media(max-width:767.98px),(pointer:coarse){
 .erp-pager-controls button,.erp-pager-size select{min-width:44px;min-height:44px}
}
</style>
