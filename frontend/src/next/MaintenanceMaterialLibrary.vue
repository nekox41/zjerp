<script setup>
import SearchSelect from './SearchSelect.vue'
import {computed,onBeforeUnmount,ref,watch} from 'vue'
import FileDropzone from './FileDropzone.vue'
import {api,downloadFile,fetchPdf} from './api'

const props=defineProps({
 materials:{type:Array,default:()=>[]},
 engineers:{type:Array,default:()=>[]},
 canWrite:{type:Boolean,default:false},
 canReadFile:{type:Boolean,default:false},
 canUpload:{type:Boolean,default:false},
 defaultEmployeeId:{type:[String,Number],default:''}
})
const emit=defineEmits(['changed'])

const search=ref(''),employeeFilter=ref('')
const editingId=ref(null),autoNamedFor=ref('')
const form=ref({employeeId:'',name:'',notes:'',active:true,files:[]})
const busy=ref(false),error=ref(''),notice=ref(''),previewUrl=ref('')

function clearPreview(){if(previewUrl.value)URL.revokeObjectURL(previewUrl.value);previewUrl.value=''}
onBeforeUnmount(clearPreview)

function engineerById(id){
 if(!id)return null
 return props.engineers.find(e=>String(e.id)===String(id))||null
}

function resetForm(presetEmployeeId=''){
 editingId.value=null
 const preset=presetEmployeeId?String(presetEmployeeId):''
 const eng=engineerById(preset)
 const autoName=eng?`${eng.full_name} 维保附带资料`:''
 autoNamedFor.value=autoName
 form.value={employeeId:preset,name:autoName,notes:'',active:true,files:[]}
}

watch(()=>props.defaultEmployeeId,val=>{
 if(!editingId.value&&val){
  resetForm(val)
 }
},{immediate:true})

function onEmployeeChange(){
 if(editingId.value)return
 const eng=engineerById(form.value.employeeId)
 const nextAuto=eng?`${eng.full_name} 维保附带资料`:''
 if(!form.value.name.trim()||form.value.name.trim()===autoNamedFor.value){
  form.value.name=nextAuto
 }
 autoNamedFor.value=nextAuto
}

function startEdit(m){
 error.value='';notice.value=''
 editingId.value=m.id
 autoNamedFor.value=''
 form.value={
  employeeId:m.employee_id==null?'':String(m.employee_id),
  name:m.name||'',
  notes:m.notes||'',
  active:!!m.active,
  files:[]
 }
}

const filteredMaterials=computed(()=>{
 const q=search.value.trim().toLowerCase()
 return props.materials.filter(m=>{
  if(employeeFilter.value==='__general__'&&m.employee_id!=null)return false
  if(employeeFilter.value&&employeeFilter.value!=='__general__'&&String(m.employee_id)!==employeeFilter.value)return false
  if(!q)return true
  return (m.name||'').toLowerCase().includes(q)
   ||(m.employee_name||'').toLowerCase().includes(q)
   ||(m.original_name||'').toLowerCase().includes(q)
   ||(m.notes||'').toLowerCase().includes(q)
 })
})

async function submit(){
 if(busy.value)return
 busy.value=true;error.value='';notice.value=''
 try{
  const name=form.value.name.trim()
  if(!name)throw new Error('请填写资料名称')
  const file=form.value.files[0]||null
  let uploadedFileId=null
  if(!editingId.value&&!file)throw new Error('请选择附带资料 PDF 文件')
  if(file){
   const fd=new FormData();fd.append('file',file)
   const uploaded=await api('/files',{method:'POST',body:fd})
   uploadedFileId=uploaded.id
  }
  const payload={
   employeeId:form.value.employeeId?Number(form.value.employeeId):null,
   name,
   notes:form.value.notes.trim()
  }
  if(editingId.value){
   payload.active=!!form.value.active
   if(uploadedFileId)payload.fileId=uploadedFileId
   await api('/maintenance/materials/'+editingId.value,{method:'PUT',body:JSON.stringify(payload)})
   notice.value=uploadedFileId?'附带资料与 PDF 文件已更新':'附带资料信息已更新'
  }else{
   payload.fileId=uploadedFileId
   await api('/maintenance/materials',{method:'POST',body:JSON.stringify(payload)})
   notice.value='固定附带资料已登记'
  }
  resetForm('')
  emit('changed')
 }catch(e){error.value=e.message}finally{busy.value=false}
}

async function removeMaterial(m){
 if(busy.value||!confirm(`确认删除附带资料「${m.name}」？仅未归档到项目的资料支持删除。`))return
 busy.value=true;error.value='';notice.value=''
 try{
  await api('/maintenance/materials/'+m.id,{method:'DELETE'})
  if(editingId.value===m.id)resetForm('')
  clearPreview()
  notice.value='已删除附带资料：'+m.name
  emit('changed')
 }catch(e){error.value=e.message}finally{busy.value=false}
}

async function previewMaterial(m){
 error.value=''
 try{
  const blob=await fetchPdf('/files/'+m.file_id+'/download?preview=true')
  clearPreview()
  previewUrl.value=URL.createObjectURL(blob)
 }catch(e){error.value=e.message}
}

async function downloadMaterial(m){
 error.value=''
 try{await downloadFile(m.file_id,m.original_name||(m.name+'.pdf'))}catch(e){error.value=e.message}
}
</script>
<template>
<div class="mml-wrap">
 <p v-if="error" class="message error" role="alert">{{error}}</p>
 <p v-if="notice" class="message success" role="status">{{notice}}</p>

 <form v-if="canWrite&&(editingId||canUpload)" class="mml-form" @submit.prevent="submit">
  <div class="mml-form-head">
   <b>{{editingId?'编辑附带资料':'新增工程师 / 通用附带资料'}}</b>
   <button v-if="editingId" type="button" class="secondary-button" :disabled="busy" @click="resetForm('')">取消编辑</button>
  </div>
  <div class="mml-grid">
   <label>对应工程师
    <SearchSelect v-model="form.employeeId" :disabled="busy" @change="onEmployeeChange" empty-label="通用资料（不绑定特定工程师）" aria-label="选择工程师" preserve-type placeholder="通用资料（不绑定特定工程师）" :options="engineers.map(e=>({id:String(e.id),name:`${e.full_name}${e.certificate_no?' · '+e.certificate_no:''}${e.status!=='active'?'（停用）':''}`}))"/>
   </label>
   <label>资料名称
    <input v-model.trim="form.name" maxlength="200" required :disabled="busy" placeholder="如：郭沙沙 维保附带资料">
   </label>
   <label class="wide">备注说明
    <input v-model.trim="form.notes" maxlength="2000" :disabled="busy" placeholder="如：含营业执照、注册证、系统截图、收费标准、工作程序、从业守则（黑白打印）">
   </label>
   <label v-if="editingId" class="mml-check wide">
    <input v-model="form.active" type="checkbox" :disabled="busy"> 启用该资料（停用后项目不再自动匹配或归档）
   </label>
   <FileDropzone
    v-if="!editingId||canUpload"
    class="wide"
    :label="editingId?'替换 PDF 原件（选填，不上传则保留当前文件）':'附带资料 PDF 原件（1 ~ 300 页）'"
    :model-value="form.files"
    accept="application/pdf,.pdf"
    hint="PDF · 建议提前加好水印与公司套表，最大 25 MB"
    :disabled="busy"
    @update:model-value="files=>form.files=files"
   />
  </div>
  <div class="mml-actions">
   <button type="submit" class="primary-button" :disabled="busy">{{editingId?'保存修改':'上传并登记资料'}}</button>
  </div>
 </form>

 <div v-if="previewUrl" class="mml-preview">
  <div class="mml-preview-head">
   <b>附带资料 PDF 预览</b>
   <div class="mml-actions">
    <a :href="previewUrl" target="_blank" rel="noopener" class="secondary-button">新窗口打开 / 打印</a>
    <button type="button" class="secondary-button" @click="clearPreview">关闭预览</button>
   </div>
  </div>
  <iframe :src="previewUrl" title="附带资料 PDF 预览"></iframe>
 </div>

 <div class="mml-list-head">
  <b>已登记资料（{{filteredMaterials.length}}）</b>
  <div class="mml-filters">
   <SearchSelect v-model="employeeFilter" aria-label="按工程师筛选资料" empty-label="全部资料" preserve-type placeholder="全部资料" :options="[{id:'__general__',name:'仅通用资料'},...(engineers).map(e=>({id:String(e.id),name:e.full_name}))]"/>
   <button v-if="search||employeeFilter" type="button" class="secondary-button" @click="search='';employeeFilter=''">清除筛选</button>
   <input v-model="search" placeholder="搜索资料名称、工程师或文件名" aria-label="搜索附带资料">
  </div>
 </div>

 <div v-if="filteredMaterials.length" class="mml-list">
  <article v-for="m in filteredMaterials" :key="m.id" class="mml-item">
   <div class="mml-item-main">
    <div class="mml-item-title">
     <b>{{m.name}}</b>
     <span class="mml-tag" :class="{engineer:!!m.employee_id}">{{m.employee_name?m.employee_name+'（工程师）':'通用资料'}}</span>
     <span class="mml-tag" :class="{inactive:!m.active}">{{m.active?'启用':'停用'}}</span>
    </div>
    <small>{{m.original_name}}<template v-if="m.notes"> · {{m.notes}}</template></small>
   </div>
   <div class="mml-actions">
    <button v-if="canReadFile" type="button" class="secondary-button" :disabled="busy" @click="previewMaterial(m)">预览</button>
    <button v-if="canReadFile" type="button" class="secondary-button" :disabled="busy" @click="downloadMaterial(m)">下载</button>
    <button v-if="canWrite" type="button" class="secondary-button" :disabled="busy" @click="startEdit(m)">编辑</button>
    <button v-if="canWrite" type="button" class="secondary-button mml-danger" :disabled="busy" @click="removeMaterial(m)">删除</button>
   </div>
  </article>
 </div>
 <p v-else class="mml-empty">暂无匹配的附带资料记录。</p>
</div>
</template>
<style scoped>
.mml-wrap{display:grid;gap:14px;padding:18px 22px 22px}
.mml-form{display:grid;gap:12px;padding:14px;border:1px solid var(--erp-border);border-radius:12px;background:var(--erp-subtle)}
.mml-form-head,.mml-list-head,.mml-preview-head{display:flex;align-items:center;justify-content:space-between;gap:10px;flex-wrap:wrap}
.mml-form-head b,.mml-list-head b,.mml-preview-head b{font-size:13px}
.mml-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:10px}
.mml-grid label{display:grid;gap:5px;font-size:12px;color:var(--erp-muted)}
.mml-grid .wide{grid-column:1/-1}
.mml-grid input,.mml-grid select,.mml-filters input,.mml-filters select{min-width:0;padding:8px 10px;border:1px solid var(--erp-border);border-radius:8px;background:var(--erp-surface);color:var(--erp-text);font:inherit;font-size:12px}
.mml-check{display:flex!important;align-items:center;gap:8px;color:var(--erp-text)!important}
.mml-filters{display:flex;gap:8px;flex-wrap:wrap}
.mml-list{display:grid;gap:8px}
.mml-item{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;padding:11px 12px;border:1px solid var(--erp-border);border-radius:10px;background:var(--erp-surface)}
.mml-item-main{display:grid;gap:4px;min-width:0}
.mml-item-title{display:flex;align-items:center;gap:7px;flex-wrap:wrap;font-size:13px}
.mml-item-main small{font-size:11px;color:var(--erp-muted);word-break:break-all}
.mml-tag{display:inline-flex;padding:2px 8px;border-radius:999px;font-size:11px;font-weight:600;background:var(--erp-subtle);color:var(--erp-muted)}
.mml-tag.engineer{background:var(--erp-accent-soft);color:var(--erp-accent)}
.mml-tag.inactive{background:var(--erp-danger-soft);color:var(--erp-danger)}
.mml-actions{display:flex;align-items:center;gap:8px;flex-wrap:wrap;justify-content:flex-end}
.mml-actions a{text-decoration:none}
.mml-preview{display:grid;gap:8px}
.mml-preview iframe{width:100%;height:420px;border:1px solid var(--erp-border);border-radius:8px}
.mml-empty{margin:0;padding:20px;text-align:center;color:var(--erp-muted);font-size:12px}
.mml-danger{color:var(--erp-danger);border-color:color-mix(in srgb,var(--erp-danger) 35%,var(--erp-border))}
@media(max-width:767.98px){.mml-wrap{padding:14px 16px 18px}.mml-grid{grid-template-columns:1fr}.mml-filters{width:100%}.mml-filters>*{flex:1 1 100%}.mml-actions{width:100%;justify-content:stretch}.mml-actions button,.mml-actions a{flex:1 1 auto;justify-content:center}.mml-preview iframe{height:280px}}
</style>
