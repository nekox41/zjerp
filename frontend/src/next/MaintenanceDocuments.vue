<script setup>
import { validPhone } from './maintenance-card.js'
import SearchSelect from './SearchSelect.vue'
import FormDialog from './FormDialog.vue'
import MaintenanceCards from './MaintenanceCards.vue'
import MaintenanceMaterialLibrary from './MaintenanceMaterialLibrary.vue'
import { computed, watch, onBeforeUnmount, ref } from 'vue'
import { api, fetchPdf, downloadFile } from './api'
const props=defineProps({projectId:{type:Number,required:true},contractId:{type:Number,required:true},permissions:{type:Array,default:()=>[]}})
const can=p=>props.permissions.includes(p)
const endpoint=computed(()=>'/maintenance/projects/'+props.projectId+'/contracts/'+props.contractId)
const data=ref(null),contacts=ref([]),materials=ref([]),engineers=ref([]),busy=ref(false),error=ref(''),notice=ref('')
const archiveError=ref(''), editError=ref('')
const materialId=ref(''),previewUrl=ref('')
const contactDialog=ref(null)
const contact=ref({id:null,name:'',phone:'',active:true})
const archivedMaterialIds=computed(()=>new Set((data.value?.materials||[]).map(m=>m.material_id)))
const unarchivedRecommended=computed(()=>(data.value?.recommendedMaterials||[]).filter(m=>!archivedMaterialIds.value.has(m.id)))
let context=0, reads=0, loads=0, contactReads=0
const loading=ref(false), loadingContacts=ref(false), contactError=ref('')
function clearPreview(){
  if(previewUrl.value) URL.revokeObjectURL(previewUrl.value)
  previewUrl.value=''
}
onBeforeUnmount(()=>{context++;clearPreview()})
async function loadContacts(){
  const scope=context, ticket=++contactReads
  contactError.value=''
  loadingContacts.value=true
  try{
    const rows=await api('/maintenance/contacts')
    if(scope===context && ticket===contactReads) contacts.value=rows
  }catch(e){
    if(scope===context && ticket===contactReads) contactError.value='联系人读取失败，请重试。'
  }finally{
    if(scope===context && ticket===contactReads) loadingContacts.value=false
  }
}
async function refresh(){
  const scope=context, ticket=++reads
  const result=await api(endpoint.value)
  if(scope===context && ticket===reads) data.value=result
}
async function load(){
  const scope=context, ticket=++loads
  const current=()=>scope===context && ticket===loads
  loading.value=true
  error.value=''
  try{
    const [,items,people]=await Promise.all([refresh(),api('/maintenance/materials'),api('/maintenance/projects/engineers')])
    if(!current())return
    materials.value=items
    engineers.value=people
  }catch(e){
    if(current()) error.value='资料读取失败，请重试。'+e.message
  }finally{
    if(current()) loading.value=false
  }
}
watch(endpoint,()=>{
  context++
  clearPreview()
  resetContact()
  editError.value=archiveError.value=materialId.value=notice.value=contactError.value=''
  busy.value=loadingContacts.value=false
  data.value=null
  materials.value=[]
  engineers.value=[]
  contacts.value=[]
  void load()
},{immediate:true})
async function run(fn, failure=error){
  if(busy.value || loading.value)return false
  const scope=context
  busy.value=true
  error.value=notice.value=''
  try{await fn(()=>scope===context);return scope===context}
  catch(e){if(scope===context)failure.value=e.message;return false}
  finally{if(scope===context)busy.value=false}
}
const project=computed(()=>({
  id:props.projectId,name:data.value.project_name,planned_start:data.value.starts_on,planned_end:data.value.ends_on,
  manager_name:data.value.leader,manager_phone:data.value.phone,
  contracts:[{id:props.contractId,contract_no:data.value.contract_no,starts_on:data.value.contract_start,ends_on:data.value.contract_end}]
}))
async function openPdf(id){
  await run(async current=>{
    clearPreview()
    try{
      const blob=await fetchPdf('/files/'+id+'/download?preview=true')
      if(current())previewUrl.value=URL.createObjectURL(blob)
    }catch(e){throw new Error('预览失败，请重试。'+e.message)}
  })
}
function resetContact(){contact.value={id:null,name:'',phone:'',active:true}}
function saveContact(){
  return run(async current=>{
    const c=contact.value
    if(!c.name.trim()||!validPhone(c.phone))throw new Error('请填写联系人姓名和有效电话')
    await api('/maintenance/contacts'+(c.id?'/'+c.id:''),{method:c.id?'PUT':'POST',body:JSON.stringify({...c,name:c.name.trim(),phone:c.phone.trim()})})
    if(!current())return
    resetContact()
    notice.value='联系人已保存'
    await loadContacts()
  },editError)
}
async function reloadAfterChange(current){
  try{await refresh()}
  catch(e){if(current())error.value+=(error.value?'。':'')+'资料列表刷新失败，请重新读取，无需重复提交。'}
}
function archiveMaterial(url,id){
  return api(url+'/materials',{method:'POST',body:JSON.stringify({materialId:Number(id)})})
}
function archive(){
  return run(async current=>{
    if(!materialId.value||archivedMaterialIds.value.has(Number(materialId.value)))throw new Error('请选择尚未归档的资料')
    await archiveMaterial(endpoint.value,materialId.value)
    if(!current())return
    materialId.value=''
    notice.value='已归档到本项目及合同'
    await reloadAfterChange(current)
  },archiveError)
}
async function archiveAllRecommended(){
  await run(async current=>{
    const url=endpoint.value
    const pending=unarchivedRecommended.value
    let count=0
    const failures=[]
    for(const m of pending){
      if(!current())return
      try{
        await archiveMaterial(url,m.id)
        count++
      }catch(e){failures.push(m.name+'：'+e.message)}
    }
    if(!current())return
    const result='已归档 '+count+' 份推荐资料'
    if(failures.length)error.value=result+'，失败 '+failures.length+' 份（'+failures.join('；')+'）'
    else notice.value=result
    await reloadAfterChange(current)
  })
}
async function removeArchivedMaterial(m){
  if(busy.value||!confirm(`确认移除归档附带资料「${m.title}」？`))return
  await run(async current=>{
    await api(endpoint.value+'/materials/'+m.id,{method:'DELETE'})
    if(!current())return
    clearPreview()
    notice.value='已移除附带资料 '+m.title
    await reloadAfterChange(current)
  })
}
function download(id,name){
  return run(async()=>{
    try{await downloadFile(id,name)}
    catch(e){throw new Error('下载失败，请重试。'+e.message)}
  })
}
</script>
<template>
<section class="md-workspace" :key="endpoint" :aria-busy="busy||loading">
  <h3>年度维保卡与附带资料</h3>
  <p v-if="error" class="message error" role="alert">{{error}}</p><p v-if="notice" class="message success" role="status">{{notice}}</p>
  <button v-if="error" :disabled="busy||loading" type="button" class="secondary-button" @click="load">重新读取资料</button>
  <p v-if="loading" role="status">正在读取维保资料…</p>
  <template v-if="data">
    <p><b>{{data.project_name}}</b> · {{data.contract_no}} · {{data.starts_on||'—'}} 至 {{data.ends_on||'—'}}</p>
    <MaintenanceCards :project="project" :data="data" :permissions="permissions" :refresh="refresh" :disabled="busy||loading"/>
    <div v-if="previewUrl" class="md-preview"><div class="md-actions"><a :href="previewUrl" target="_blank" rel="noopener">新窗口预览 / 打印</a><button type="button" class="secondary-button" @click="clearPreview">关闭预览</button></div><iframe :src="previewUrl" title="附带资料 PDF 预览"></iframe></div>
    <h4>本合同及项目附带资料</h4>
    <div v-if="can('maintenance:write')&&unarchivedRecommended.length" class="md-record">
     <b>已匹配项目负责人「{{data.leader}}」固定附带资料：{{unarchivedRecommended.map(m=>m.name).join('、')}}</b>
     <div class="md-actions"><button type="button" class="primary-button" :disabled="busy||loading" @click="archiveAllRecommended">一键归档到本项目</button></div>
    </div>
    <FormDialog :draft="materialId" @close="materialId=''" v-if="can('maintenance:write')" title="归档附带资料" :steps="['选择资料']" :busy="busy||loading" :error="archiveError" @clear-error="archiveError=''" save-label="归档">
<template #default="{step,finish}"><form class="md-actions" @submit.prevent="finish(()=>archive())">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<SearchSelect aria-label="选择资料库原件" :disabled="busy||loading" v-model="materialId" required empty-label="选择资料库原件" preserve-type placeholder="选择资料库原件" :options="(materials.filter(x=>x.active&&!archivedMaterialIds.has(x.id))).map(m=>({id:m.id,name:`${m.employee_name?`[${m.employee_name}] `:'[通用] '}${m.name}`}))"/>
<button class="primary-button" :disabled="busy||loading">归档</button>
</div>
</form></template></FormDialog>
    <p v-if="!loading&&!error&&!data.materials.length">暂无附带资料。{{can('maintenance:write')?'可从资料库选择原件归档。':''}}</p>
    <article v-for="m in data.materials" :key="m.id" class="md-record"><b>{{m.title}}<template v-if="m.employee_name"> · {{m.employee_name}}（工程师）</template></b><div class="md-actions"><button type="button" v-if="can('file:read')" class="secondary-button" :disabled="busy||loading" @click="openPdf(m.file_id)">预览 / 打印</button><button type="button" v-if="can('file:read')" class="secondary-button" :disabled="busy||loading" @click="download(m.file_id,m.original_name)">下载原件</button><button type="button" v-if="can('maintenance:write')" class="secondary-button md-danger" :disabled="busy||loading" @click="removeArchivedMaterial(m)">移除</button></div></article>
    <details @toggle="event=>event.target.open&&loadContacts()"><summary>联系人资源管理</summary><p v-if="contactError" role="alert">{{contactError}} <button type="button" @click="loadContacts">重试</button></p><p v-if="loadingContacts" role="status">正在读取联系人…</p><p v-else-if="!contactError&&!contacts.length">暂无联系人。</p><article v-for="c in contacts" :key="c.id" class="md-record"><span>{{c.name}} · {{c.phone}} · {{c.active?'启用':'停用'}}</span><button type="button" v-if="can('maintenance:write')" class="secondary-button" :disabled="busy||loading" @click="contact={...c,active:!!c.active};contactDialog?.open($event)">编辑</button></article>
      <FormDialog :draft="contact" @close="resetContact" v-if="can('maintenance:write')" ref="contactDialog" title="维护联系人资源" :steps="['联系人信息']" :busy="busy||loading" :error="editError" @clear-error="editError=''">
<template #default="{step,finish}"><form class="md-form" @submit.prevent="finish(()=>saveContact())">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>姓名<input :disabled="busy" v-model="contact.name" maxlength="100" required></label>
<label>电话<input :disabled="busy" v-model="contact.phone" maxlength="50" required></label>
<label v-if="contact.id"><input :disabled="busy" v-model="contact.active" type="checkbox">启用</label>
<div class="md-actions"><button class="primary-button" :disabled="busy||loading">{{contact.id?'保存联系人':'新增联系人'}}</button><button type="button" class="secondary-button" :disabled="busy" @click="resetContact">清空</button></div>
</div>
</form></template></FormDialog>
    </details>
    <details><summary>附带资料库管理（按工程师维护固定 PDF，不自动加水印）</summary>
     <MaintenanceMaterialLibrary :materials="materials" :engineers="engineers" :can-write="can('maintenance:write')" :can-read-file="can('file:read')" :can-upload="can('file:upload')" @changed="load"/>
    </details>
  </template>
</section>
</template>
<style scoped>
.md-workspace{display:grid;overflow-wrap:anywhere;grid-template-columns:minmax(0,1fr);gap:12px;padding:14px;border:1px solid var(--erp-border);border-radius:10px;color:var(--erp-text)}.md-workspace h3,.md-workspace h4,.md-workspace p{margin:0}.md-form{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:10px}.md-form label{display:grid;gap:5px;font-size:12px}.md-form .wide{grid-column:1/-1}.md-form input,.md-form select,.md-form textarea,.md-actions select{min-width:0;padding:8px;color:var(--erp-text);border:1px solid var(--erp-control-border);border-radius:6px;font:inherit;background:var(--erp-surface)}.md-form select[multiple]{min-height:100px}.md-actions{display:flex;flex-wrap:wrap;align-items:center;gap:8px}.md-record{display:grid;gap:6px;padding:10px;border:1px solid var(--erp-divider);border-radius:8px;font-size:12px}.md-record small{color:var(--erp-muted)}.md-preview iframe{width:100%;height:420px;border:1px solid var(--erp-border)}.md-danger{color:var(--erp-danger);border-color:color-mix(in srgb,var(--erp-danger) 35%,var(--erp-border))}details{border-top:1px solid var(--erp-divider);padding-top:10px}summary{cursor:pointer;margin-bottom:10px}@media(max-width:767.98px){.md-form{grid-template-columns:1fr}.md-preview iframe{height:280px}.md-actions button{flex:1 1 auto;justify-content:center}}
.md-workspace,.md-form input{font-variant-numeric:tabular-nums}
.md-preview a{color:var(--erp-accent)}
@media(prefers-reduced-motion:no-preference){.md-record{transition:border-color var(--erp-motion-fast)}.md-record:hover{border-color:var(--erp-control-border)}}
@media(max-width:767.98px){.md-workspace :is(button,summary,a),.md-form :is(label,input:not([type=checkbox]),button){min-height:44px}.md-preview a{display:inline-flex;align-items:center}}
</style>
