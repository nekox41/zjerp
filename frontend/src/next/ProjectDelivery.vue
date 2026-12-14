<script setup>
import {ref,onMounted,onBeforeUnmount,watch} from 'vue'
import ModalDialog from './ModalDialog.vue'
import FileDropzone from './FileDropzone.vue'
import {api,downloadFile,openContractPreview} from './api'

const props=defineProps({project:Object,permissions:Array})
const emit=defineEmits(['close','saved'])
const can=p=>props.permissions.includes(p)
const write=can('project:write')&&can('report:write')
const upload=can('file:upload')&&can('report:photo:write')
const path='/business/projects/'+props.project.id+'/deliveries'
const kinds={report:'报告照片',signature:'签字页照片'}
const rows=ref([]), form=ref(null), files=ref({report:[],signature:[]})
const busy=ref(false),error=ref(''),notice=ref(''),loaded=ref(false)
const previews=ref({report:[],signature:[]})
const today=()=>new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai'}).format(new Date())
function release(){
  Object.values(previews.value).flat().forEach(url=>URL.revokeObjectURL(url))
}
watch(files,()=>{
  release()
  for(const k in kinds)previews.value[k]=files.value[k].map(file=>URL.createObjectURL(file))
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
  files.value={report:[],signature:[]}
  form.value={
    id:copy?null:row?.id, revision:copy?null:row?.revision,
    title:row?.title||props.project.name,
    reportNo:row?.report_no||props.project.external_project_no||props.project.project_no,
    signers:row?.signers||'', completedOn:copy?'':row?.completed_on||'',
    mailedOn:copy?'':row?.mailed_on||'',tracking:copy?'':row?.tracking||'',
    notes:copy?'':row?.notes||''
  }
  if(copy)notice.value='已沿用原报告名称、编号和签字人。请在名称中注明版本，重新登记日期和照片。'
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
  files.value={report:[],signature:[]}
  error.value=notice.value=''
}
async function save(){
  if(busy.value)return
  const f=form.value
  error.value=''
  if(!f.title.trim()){error.value='请填写报告名称';return}
  if(f.mailedOn&&(!f.completedOn||f.mailedOn<f.completedOn)){error.value='请先登记完成日期，寄出日期不能早于完成日期';return}
  const data=new FormData()
  data.append('entry',new Blob([JSON.stringify({...f,completedOn:f.completedOn||null,mailedOn:f.mailedOn||null})],{type:'application/json'}))
  let size=0
  for(const kind in kinds)for(const file of files.value[kind]){
    size+=file.size
    data.append(kind,file)
  }
  if(size>245*1024*1024){error.value='本次照片合计超过 245 MB，请分批补充';return}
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
     <label>报告名称 / 版本<input v-model.trim="form.title" required maxlength="240"></label>
     <label>报告编号<input v-model.trim="form.reportNo" maxlength="120"></label>
     <label>完成日期<input v-model="form.completedOn" type="date" :max="today()"></label>
     <label>寄出日期<input v-model="form.mailedOn" type="date" :min="form.completedOn" :max="today()"></label>
     <label>实际签字人<input v-model.trim="form.signers" maxlength="500" placeholder="可填写多人，如审核人、批准人"></label>
     <label>快递公司及单号<input v-model.trim="form.tracking" maxlength="200"></label>
     <label class="full">备注<input v-model.trim="form.notes" maxlength="1000" placeholder="如收件人、修改说明"></label>
    </fieldset>
    <p>未填日期为制作中，填写完成日期后为待寄出。寄出后可补录运单和照片。</p>
    <div v-if="upload" class="groups">
     <section v-for="(label,k) in kinds" :key="k">
      <FileDropzone v-model="files[k]" :label="label" multiple camera :max-files="10" :disabled="busy"
        accept="image/jpeg,image/png" hint="JPG、PNG，每张不超过 25 MB"/>
      <div class="mini"><img v-for="url in previews[k]" :key="url" :src="url" :alt="label"></div>
     </section>
    </div>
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
    <p v-if="busy">正在读取登记…</p>
    <p v-else-if="loaded&&!rows.length">暂无交付登记。每份报告可单独登记完成、寄出和签字情况。</p>
    <article v-for="r in rows" :key="r.id">
     <div class="bar"><b>{{r.title}}</b><strong :class="{sent:r.mailed_on}">{{r.mailed_on?'已寄出':r.completed_on?'已完成 · 待寄出':'制作中'}}</strong></div>
     <p>{{r.report_no||'未填写报告编号'}} · 完成 {{r.completed_on||'—'}} · 寄出 {{r.mailed_on||'—'}}</p>
     <div>签字人　{{r.signers||'未登记'}}</div>
     <div v-if="r.tracking">快递　{{r.tracking}}</div>
     <div v-if="r.notes">{{r.notes}}</div>
     <div v-if="r.photos" class="groups">
      <section v-for="(label,k) in kinds" :key="k">
       <b>{{label}}（{{r.photos.filter(f=>f.kind===k).length}}）</b>
       <div v-for="photo in r.photos.filter(f=>f.kind===k)" :key="photo.file_id" class="photo">
        <button type="button" @click="view(photo)" title="新窗口预览"><img v-thumbnail="photo.file_id" hidden alt="">{{photo.original_name}}</button>
        <button type="button" @click="view(photo,true)">下载</button>
       </div>
      </section>
     </div>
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
.delivery{padding:16px 20px;display:grid;gap:16px;grid-template-columns:minmax(0,1fr);overflow-wrap:anywhere;font-size:14px}
.bar,.actions,.photo,.mini{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.bar,.photo{justify-content:space-between}
.actions{justify-content:flex-end}
article,.delivery-form{display:grid;gap:12px;min-width:0;grid-template-columns:minmax(0,1fr)}
article{padding:16px;border:1px solid var(--erp-border);border-radius:12px}
fieldset,.groups{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px;min-width:0;border:0;padding:0;margin:0}
label{display:grid;gap:6px;font-weight:600;font-size:13px;min-width:0}
input{width:100%;min-width:0;box-sizing:border-box;border-radius:8px;background:var(--erp-surface);color:inherit;border:1px solid var(--erp-border);padding:10px;font-size:15px}
.full{grid-column:1/-1}
p,small{margin:0;color:var(--erp-muted);font-size:13px;line-height:1.65}
strong{background:#fff3d7;color:#854b00;padding:5px 10px;border-radius:16px;font-size:12px}
.sent{background:#dcf6e9;color:#086241}
.groups section{min-width:0}
article section{background:var(--erp-subtle);border-radius:8px;padding:10px;font-size:13px}
.photo button{background:none;border:0;color:var(--erp-primary,#2563eb);padding:7px 0;cursor:pointer}
.photo button:first-child{flex:1;min-width:0;overflow-wrap:anywhere;text-align:left}
.photo img:not([hidden]){display:block;width:100%;height:108px;object-fit:contain;margin-bottom:5px}
.mini img{width:72px;height:72px;object-fit:contain;margin-top:6px}
@media(max-width:700px){fieldset,.groups{grid-template-columns:minmax(0,1fr)}.delivery{padding:12px}article{padding:12px}}
</style>
