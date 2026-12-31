<script setup>
import {projectServices,technicalServiceLabels} from './project-services.mjs'
import {ref,computed,onMounted,onBeforeUnmount,watch} from 'vue'
import ModalDialog from './ModalDialog.vue'
import FileDropzone from './FileDropzone.vue'
import {api,downloadFile,openContractPreview} from './api'

const props=defineProps({project:Object,permissions:Array})
const emit=defineEmits(['close','saved'])
const can=p=>props.permissions.includes(p)
const write=can('project:write')&&can('report:write')
const upload=can('file:upload')&&can('report:photo:write')
const path='/business/projects/'+props.project.id+'/deliveries'
const services=computed(()=>projectServices(props.project))
const rows=ref([]), form=ref(null), files=ref([]), previews=ref([])
const registered=computed(()=>new Set(rows.value.map(r=>r.service_type)))
const remaining=computed(()=>services.value.filter(s=>!registered.value.has(s.service_type)))
const activeServiceType=computed(()=>form.value?.serviceTypes[0])
function projectNo(type){
  return services.value.find(s=>s.service_type===type)?.project_no ||
    (services.value.length===1 && props.project.external_project_no) || ''
}
const busy=ref(false),error=ref(''),notice=ref(''),loaded=ref(false)
function release(){
  previews.value.forEach(url=>URL.revokeObjectURL(url))
}
watch(files,()=>{
  release()
  previews.value=files.value.map(file=>URL.createObjectURL(file))
},{deep:true})
onBeforeUnmount(release)
async function load(){
  busy.value=true
  error.value=''
  try{
    rows.value=await api(path)
    loaded.value=true
  }catch(e){error.value=e.message;loaded.value=false}
  finally{busy.value=false}
}
onMounted(load)
function edit(row,copy=false){
  error.value=notice.value=''
  files.value=[]
  const defaults=remaining.value.length ? remaining.value : services.value.slice(0,1)
  const serviceTypes=row ? [row.service_type] : defaults.map(s=>s.service_type)
  const reportNos=Object.fromEntries(services.value.map(s=>[s.service_type,projectNo(s.service_type)]))
  if(row)reportNos[row.service_type]=row.report_no ?? projectNo(row.service_type)
  form.value={
    serviceTypes, reportNos,
    id:copy?null:row?.id, revision:copy?null:row?.revision,
    title:row?.title||props.project.name,
    notes:copy?'':row?.notes||''
  }
  if(copy)notice.value='已沿用原报告名称和编号。请注明版本，重新上传照片。'
}
function beforeClose(){
  return !form.value || confirm('放弃本次未保存的登记和照片？')
}
const vThumbnail={
  async mounted(el,{value}){
    const controller=new AbortController()
    el.cancelThumbnail=()=>controller.abort()
    try{
      const token=sessionStorage.getItem('erp-next-token')
      const response=await fetch((import.meta.env.VITE_NEXT_API_BASE||'/next-api')+'/files/'+value+'/thumbnail',{
        headers:token?{Authorization:'Bearer '+token}:{},signal:controller.signal
      })
      if(!response.ok)return
      const blob=await response.blob()
      if(!controller.signal.aborted&&blob.type.startsWith('image/')){
        el.src=URL.createObjectURL(blob)
        el.hidden=false
      }
    }catch{
      // The original remains available even when thumbnail generation fails.
    }
  },
  unmounted(el){
    el.cancelThumbnail?.()
    if(el.src)URL.revokeObjectURL(el.src)
  }
}
function cancel(){
  form.value=null
  files.value=[]
  error.value=notice.value=''
}
async function save(){
  if(busy.value)return
  const f=form.value
  error.value=''
  if(!f.title.trim()){error.value='请填写报告名称';return}
  if(!f.serviceTypes.length){error.value='请至少选择一项交付服务';return}
  const size=files.value.reduce((sum,file)=>sum+file.size,0)
  if(size>245*1024*1024){error.value='本次照片合计超过 245 MB，请分批补充';return}
  const serviceType=f.serviceTypes[0]
  const serviceTypes=f.id ? [serviceType] : [...f.serviceTypes]
  const entry={
    id:f.id || null, revision:f.id ? f.revision : null, title:f.title,
    serviceType, serviceTypes,
    reportNo:serviceTypes.length===1 ? (f.reportNos[serviceType] || '') : '',
    reportNos:Object.fromEntries(serviceTypes.map(t=>[t,f.reportNos[t] || ''])),
    notes:f.notes
  }
  const data=new FormData()
  data.append('entry',new Blob([JSON.stringify(entry)],{type:'application/json'}))
  for(const file of files.value)data.append('photos',file)
  busy.value=true
  try{
    await api(path,{method:'POST',body:data})
    cancel()
    notice.value='交付登记已保存'
    emit('saved')
    await load()
  }catch(e){error.value=e.message}
  finally{busy.value=false}
}
async function view(photo,download=false){
  error.value=''
  try{
    if(download)await downloadFile(photo.file_id,photo.original_name)
    else await openContractPreview(photo)
  }catch(e){error.value=e.message}
}
</script>
<template>
 <ModalDialog title="交付登记" :description="project.project_no+' · '+project.name" :busy="busy" :before-close="beforeClose" wide @close="emit('close')">
  <div class="delivery">
   <div v-if="error" class="message error" role="alert">{{error}}</div>
   <div v-if="notice" class="message success" role="status">{{notice}}</div>
   <form v-if="form" class="delivery-form" @submit.prevent="save">
    <fieldset :disabled="busy">
     <p v-if="form.id" class="full">交付服务：{{technicalServiceLabels[activeServiceType]}} · {{projectNo(activeServiceType)}}</p>
     <fieldset v-else-if="services.length>1" class="full delivery-services">
      <legend>交付服务（可多选，至少选 1 项）</legend>
      <label v-for="s in services" :key="s.service_type" :class="{selected:form.serviceTypes.includes(s.service_type)}">
       <input type="checkbox" v-model="form.serviceTypes" :value="s.service_type"
         :disabled="form.serviceTypes.length===1 && activeServiceType===s.service_type">
       <span>{{technicalServiceLabels[s.service_type]}} · {{s.project_no}}</span>
       <small>{{registered.has(s.service_type)?'已登记':'待登记'}}</small>
      </label>
     </fieldset>
     <label :class="{full:form.serviceTypes.length>1}">报告名称 / 版本<input v-model.trim="form.title" required maxlength="240"></label>
     <label v-if="form.serviceTypes.length<=1">报告编号<input v-model.trim="form.reportNos[activeServiceType]" maxlength="120"></label>
     <template v-else>
      <label v-for="t in form.serviceTypes" :key="t">{{technicalServiceLabels[t]}} 报告编号<input v-model.trim="form.reportNos[t]" maxlength="120"></label>
     </template>
     <p class="full">登记日期：{{form.id ? (rows.find(r=>r.id===form.id)?.registered_on || '历史日期未知') : '首次保存时自动记录'}}</p>
     <label class="full">备注<input v-model.trim="form.notes" maxlength="1000" placeholder="如收件人、修改说明"></label>
    </fieldset>
    <section v-if="upload" class="full">
     <FileDropzone v-model="files" label="登记照片" multiple camera :max-files="20" :disabled="busy"
       accept="image/jpeg,image/png" hint="JPG、PNG，每张不超过 25 MB，单次最多 20 张"/>
     <div class="mini"><img v-for="url in previews" :key="url" :src="url" alt="登记照片"></div>
    </section>
    <p v-if="form.id">本次上传的照片会追加到原记录。报告改版请返回列表选择「登记修订版」。</p>
    <div class="actions">
     <button type="button" class="secondary-button" :disabled="busy" @click="cancel">取消</button>
     <button class="primary-button" :disabled="busy">{{busy?'正在保存…':'保存登记'}}</button>
    </div>
   </form>
   <template v-else>
    <div class="bar">
     <b>报告交付记录（{{rows.length}}）</b>
     <button v-if="write&&loaded" class="primary-button" @click="edit(null)">＋ 新增登记</button>
     <button v-if="!loaded&&!busy" class="secondary-button" @click="load">重试</button>
    </div>
    <p v-if="loaded && services.length>1" role="status">已交付 {{services.length-remaining.length}} / {{services.length}} 项服务<span v-if="remaining.length"> · 待交付：{{remaining.map(s=>technicalServiceLabels[s.service_type]).join('、')}}</span></p>
    <p v-if="busy">正在读取登记…</p>
    <p v-else-if="loaded&&!rows.length">暂无交付登记。</p>
    <article v-for="r in rows" :key="r.id">
     <div class="bar"><b>{{r.title}}</b><strong>登记日期：{{r.registered_on || '历史日期未知'}}</strong></div>
     <p>{{technicalServiceLabels[r.service_type]||'服务报告'}} · {{r.report_no||'未填写报告编号'}}</p>
     <div v-if="r.notes">{{r.notes}}</div>
     <section v-if="r.photos">
       <b>登记照片（{{r.photos.length}}）</b>
       <div v-for="photo in r.photos" :key="photo.file_id" class="photo">
        <button type="button" @click="view(photo)" title="新窗口预览"><img v-thumbnail="photo.file_id" hidden alt="">{{photo.original_name}}</button>
        <button type="button" @click="view(photo,true)">下载</button>
       </div>
     </section>
     <div class="bar"><small>{{r.updated_name}} · {{r.updated_at?.slice(0,16).replace('T',' ')}}</small>
      <div v-if="write" class="actions">
       <button class="secondary-button" @click="edit(r,true)">登记修订版</button>
       <button class="secondary-button" @click="edit(r)">编辑 / 补照片</button>
      </div>
     </div>
    </article>
   </template>
  </div>
 </ModalDialog>
</template>
<style scoped>
.delivery{padding:16px 20px;display:grid;gap:16px;grid-template-columns:minmax(0,1fr);overflow-wrap:anywhere;font-size:.875rem}
.bar,.actions,.photo,.mini{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.bar,.photo{justify-content:space-between}
.actions{justify-content:flex-end}
article,.delivery-form{display:grid;gap:12px;min-width:0;grid-template-columns:minmax(0,1fr)}
article{padding:16px;border:1px solid var(--erp-border);border-radius:12px}
fieldset{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px;min-width:0;border:0;padding:0;margin:0}
label{display:grid;gap:6px;font-weight:600;font-size:.8125rem;min-width:0}
input:not([type="checkbox"]){min-height:38px;width:100%;min-width:0;box-sizing:border-box;border-radius:8px;background:var(--erp-surface);color:inherit;border:1px solid var(--erp-control-border);padding:10px;font-size:.9375rem}
.full{grid-column:1/-1}
p,small{margin:0;color:var(--erp-muted);font-size:.8125rem;line-height:1.65}
strong{background:var(--erp-warning-soft);color:var(--erp-warning);padding:5px 10px;border-radius:16px;font-size:.75rem}
section{min-width:0}
.delivery-services legend{padding:0;margin-bottom:8px;font-weight:600}
.delivery-services label{grid-template-columns:auto minmax(0,1fr) auto;align-items:center;gap:8px;min-height:44px;padding:8px 12px;border:1px solid var(--erp-control-border);border-radius:8px;background:var(--erp-surface);cursor:pointer}
.delivery-services .selected{background:var(--erp-accent-soft);border-color:var(--erp-accent)}
.delivery-services input{width:18px;height:18px;margin:0;accent-color:var(--erp-accent)}
.delivery-services label:focus-within{outline:2px solid var(--erp-accent);outline-offset:2px}
.delivery button{min-height:38px}
article section{background:var(--erp-subtle);border-radius:8px;padding:10px;font-size:.8125rem}
.photo button{background:none;border:0;color:var(--erp-accent);padding:7px 0;cursor:pointer}
.photo button:first-child{flex:1;min-width:0;overflow-wrap:anywhere;text-align:left}
.photo img:not([hidden]){display:block;width:100%;height:108px;object-fit:contain;margin-bottom:5px}
.mini img{width:72px;height:72px;object-fit:contain;margin-top:6px}
@media(max-width:700px){.delivery button,input:not([type="checkbox"]){min-height:44px}fieldset{grid-template-columns:minmax(0,1fr)}.delivery{padding:12px}article{padding:12px}}
</style>
