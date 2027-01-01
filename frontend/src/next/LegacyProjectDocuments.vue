<script setup>
import {watch,onBeforeUnmount,ref} from 'vue'
import {api,downloadFile} from './api'
function message(e,fallback){return /[一-龥]/.test(e?.message)?e.message:fallback}
const props=defineProps({projectId:{type:Number,required:true},permissions:{type:Array,default:()=>[]}})
const items=ref([]),more=ref(false),busy=ref(false),error=ref('')
let epoch=0
const downloading=ref(new Set())
const statuses={draft:'草稿',pending:'待处理',submitted:'已提交',approved:'已通过',rejected:'已驳回',completed:'已完成',archived:'已归档',cancelled:'已取消',issued:'已签发'}
function statusLabel(value){
 const raw=String(value).trim()
 return Object.hasOwn(statuses,raw.toLowerCase())?statuses[raw.toLowerCase()]:(/[一-龥]/.test(raw)?raw:'旧版状态未识别')
}
async function load(){
 if(busy.value)return
 const id=epoch
 busy.value=true;error.value=''
 try{
  const page=await api('/business/projects/'+props.projectId+'/legacy-documents?offset='+items.value.length+'&limit=50')
  if(id!==epoch)return
  items.value.push(...page.rows);more.value=page.hasMore
 }catch(e){if(id===epoch)error.value=message(e,'历史档案读取失败，请重试。')}
 finally{if(id===epoch)busy.value=false}
}
async function download(f){
 const pending=downloading.value,id=epoch
 if(pending.has(f.file_id))return
 pending.add(f.file_id);error.value=''
 try{await downloadFile(f.file_id,f.original_name)}
 catch(e){if(id===epoch)error.value=message(e,'原件下载失败，请重试。')}
 finally{pending.delete(f.file_id)}
}
watch(()=>props.projectId,()=>{
 epoch++;items.value=[];more.value=false;busy.value=false;downloading.value=new Set()
 load()
},{immediate:true})
onBeforeUnmount(()=>epoch++)
</script>
<template>
<section class="legacy-documents">
 <h4>旧版历史档案</h4><p>原版报告及项目文件，只读留存，不视为新版审核、签发或交付记录。</p>
 <p v-if="error" class="message error" role="alert">{{error}}</p><p v-if="!error&&!items.length&&!busy">暂无已关联的旧版档案。</p>
 <article v-for="d in items" :key="d.id"><b>{{d.title}}</b><small>{{d.report_no||'无报告编号'}} · {{d.original_created_at||'原日期未记录'}} · {{d.source_table==='zj_project_document'?'旧版项目文档':'来源编号'}} #{{d.source_key}}</small><small v-if="d.original_status">原状态：{{statusLabel(d.original_status)}}</small><p v-if="d.archive_note">{{d.archive_note}}</p><small v-if="!d.files.length">原件未关联，详见迁移档案。</small><button type="button" class="secondary-button" v-if="permissions.includes('file:read')" v-for="f in d.files" :key="f.file_id" :disabled="downloading.has(f.file_id)" @click="download(f)">{{f.original_name}} · 下载原件</button></article>
 <button type="button" class="secondary-button" v-if="more||(error&&!items.length)" :disabled="busy" @click="load()">{{busy?'加载中…':items.length?'加载更多':'重新加载'}}</button>
</section>
</template>
<style scoped>
.legacy-documents,.legacy-documents article{display:grid;gap:8px;min-width:0;overflow-wrap:anywhere;color:var(--erp-text)}
.legacy-documents{margin-top:16px}
.legacy-documents h4,.legacy-documents p{margin:0}
.legacy-documents p:not(.message),.legacy-documents small{font-size:var(--erp-type-meta);color:var(--erp-muted);line-height:1.6}
.legacy-documents article{padding:12px;background:var(--erp-surface);border:1px solid var(--erp-border);border-radius:var(--erp-radius-card)}
.legacy-documents .secondary-button{justify-self:start;max-width:100%;white-space:normal;overflow-wrap:anywhere;min-height:38px}
@media(max-width:767.98px){.legacy-documents .secondary-button{min-height:44px}}
.legacy-documents{min-width:0;grid-template-columns:minmax(0,1fr);overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
.legacy-documents :is(input,button,textarea){font-variant-numeric:tabular-nums}
@media(prefers-reduced-motion:no-preference){
 .legacy-documents button{transition:border-color var(--erp-motion-fast) ease,background-color var(--erp-motion-menu) ease}
}
@media(prefers-reduced-motion:reduce){
 .legacy-documents button{transition:none}
}
</style>
