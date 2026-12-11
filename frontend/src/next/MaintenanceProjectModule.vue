<script setup>
import { inject,onBeforeUnmount,onMounted,ref,watch,computed } from 'vue'
import FormDialog from './FormDialog.vue'
import ModalDialog from './ModalDialog.vue'
import SearchSelect from './SearchSelect.vue'
import DatePicker from './DatePicker.vue'
import MaintenanceSystemPicker from './MaintenanceSystemPicker.vue'
import MaintenancePhonePicker from './MaintenancePhonePicker.vue'
import MaintenanceMaterialLibrary from './MaintenanceMaterialLibrary.vue'
import { api,downloadFile,fetchPdf } from './api'
const props=defineProps({permissions:{type:Array,default:()=>[]},destination:{type:Object,default:null}})
const setMobileTopbarAction=inject('setMobileTopbarAction',null)
const can=p=>props.permissions.includes(p)
const canRead=computed(()=>can('maintenance:read')||can('project:read'))
const canWrite=computed(()=>can('maintenance:write')||can('project:write'))
const tab=ref('projects'),q=ref(''),cardStatus=ref('all'),rows=ref([])
const loading=ref(false),busy=ref(false),error=ref(''),notice=ref('')
const selectedProject=ref(null),cardData=ref(null),engineers=ref([]),customers=ref([]),contracts=ref([]),contacts=ref([]),materialsLibrary=ref([])
const selectedMaterialId=ref(''),libraryOpen=ref(false),libraryDefaultEmployeeId=ref('')
const materialPreviewUrl=ref(''),materialPreviewName=ref('')
const attachRecommendedOnSave=ref(false)
const projectForm=ref({name:'',description:'',customerId:'',plannedStart:'',plannedEnd:'',managerEmployeeId:'',technicalLeadEmployeeId:''})
const projectDirty=computed(()=>{
 if(!selectedProject.value)return false
 const p=selectedProject.value,f=projectForm.value
 return f.name!==(p.name||'')||f.description!==(p.description||'')||f.customerId!==(p.customer_id==null?'':String(p.customer_id))||
  f.plannedStart!==(date(p.planned_start)==='—'?'':date(p.planned_start))||
  f.plannedEnd!==(date(p.planned_end)==='—'?'':date(p.planned_end))||
  f.managerEmployeeId!==(p.manager_employee_id==null?'':String(p.manager_employee_id))||
  f.technicalLeadEmployeeId!==(p.technical_lead_employee_id==null?'':String(p.technical_lead_employee_id))
})
const createOpen=ref(false),reserving=ref(false),reservation=ref(null)
const newProject=ref({name:'',customerId:'',contractId:'',plannedStart:'',plannedEnd:'',managerEmployeeId:'',technicalLeadEmployeeId:'',description:''})
const cardOpen=ref(false),cardBusy=ref(false),cardError=ref(''),cardNotice=ref('')
const editingCardId=ref(null),editingManualCard=ref(false)
const cardForm=ref({code:'',company:'河南众基消防技术有限公司',leader:'',phone:'',systems:''})
const previewUrl=ref('')
const uploadInput=ref(null),uploadOpen=ref(false),uploadBusy=ref(false),uploadError=ref('')
const uploadForm=ref({file:null,code:'',company:'河南众基消防技术有限公司',phone:''})
let disposed=false
const copiedNo=ref('')
let copiedTimer=null
async function copyProjectNo(no){
 if(!no)return
 try{
  if(navigator.clipboard?.writeText)await navigator.clipboard.writeText(no)
  else{
   const ta=document.createElement('textarea');ta.value=no;ta.setAttribute('readonly','');ta.style.position='fixed';ta.style.opacity='0'
   document.body.appendChild(ta);ta.select();document.execCommand('copy');document.body.removeChild(ta)
  }
  copiedNo.value=no;notice.value='已复制项目编号：'+no
  if(copiedTimer)clearTimeout(copiedTimer)
  copiedTimer=setTimeout(()=>{if(copiedNo.value===no)copiedNo.value=''},2000)
 }catch{error.value='复制失败，请手动复制项目编号：'+no}
}
const filters=[{value:'all',label:'全部项目'},{value:'not_generated',label:'未生成维保卡'},{value:'generated',label:'已生成维保卡'},{value:'mailed',label:'已邮寄'}]
const date=v=>v?String(v).slice(0,10):'—'
const cardLabel=p=>p.card_mailed?'已邮寄':p.card_generated?'已生成':'未生成'
const workspaceCardLabel=computed(()=>cardData.value?.cards?.some(c=>c.sent)?'已邮寄':cardData.value?.cards?.length?'已生成':'未生成')
const workspaceCardGenerated=computed(()=>!!cardData.value?.cards?.length)
const workspaceCardMailed=computed(()=>!!cardData.value?.cards?.some(c=>c.sent))
const archivedMaterialIds=computed(()=>new Set((cardData.value?.materials||[]).map(m=>m.material_id)))
const recommendedMaterials=computed(()=>cardData.value?.recommendedMaterials||[])
const unarchivedRecommendedMaterials=computed(()=>recommendedMaterials.value.filter(m=>!archivedMaterialIds.value.has(m.id)))
const availableMaterials=computed(()=>materialsLibrary.value.filter(m=>m.active&&!archivedMaterialIds.value.has(m.id)))
function clearPreview(){if(previewUrl.value)URL.revokeObjectURL(previewUrl.value);previewUrl.value=''}
function clearMaterialPreview(){if(materialPreviewUrl.value)URL.revokeObjectURL(materialPreviewUrl.value);materialPreviewUrl.value='';materialPreviewName.value=''}
async function releaseReservation(r=reservation.value){if(r?.id)try{await api('/business/number-reservations/'+encodeURIComponent(r.id),{method:'DELETE'})}catch{}}
onBeforeUnmount(()=>{disposed=true;if(copiedTimer)clearTimeout(copiedTimer);setMobileTopbarAction?.(null);clearPreview();clearMaterialPreview();void releaseReservation()})
async function loadList(){
 if(!canRead.value)return
 loading.value=true;error.value=''
 try{rows.value=await api('/maintenance/projects?q='+encodeURIComponent(q.value)+'&cardStatus='+encodeURIComponent(cardStatus.value))}
 catch(e){error.value=e.message}finally{loading.value=false}
}
async function loadContacts(){
 if(!canRead.value&&!canWrite.value)return
 contacts.value=await api('/maintenance/contacts')
}
async function loadMaterialsLibrary(){
 if(!canRead.value&&!canWrite.value)return
 materialsLibrary.value=await api('/maintenance/materials')
}
async function loadAux(){
 const [c,e,ct,ml]=await Promise.all([
  (canRead.value||canWrite.value)?api('/maintenance/projects/customers'):Promise.resolve([]),
  (canRead.value||canWrite.value)?api('/maintenance/projects/engineers'):Promise.resolve([]),
  (canRead.value||canWrite.value)?api('/maintenance/contacts'):Promise.resolve([]),
  (canRead.value||canWrite.value)?api('/maintenance/materials'):Promise.resolve([])
 ])
 customers.value=c;engineers.value=e;contacts.value=ct;materialsLibrary.value=ml
}
async function loadContracts(){
 if(!newProject.value.customerId){contracts.value=[];return}
 try{contracts.value=await api('/maintenance/projects/contracts?customerId='+encodeURIComponent(newProject.value.customerId))}
 catch(e){error.value=e.message}
}
async function loadCardData(){if(selectedProject.value)cardData.value=await api('/maintenance/projects/'+selectedProject.value.id+'/cards')}
async function openWorkspace(id){
 tab.value='workspace';busy.value=true;error.value=''
 try{
  const p=await api('/maintenance/projects/'+id);selectedProject.value=p
  projectForm.value={name:p.name||'',description:p.description||'',customerId:p.customer_id==null?'':String(p.customer_id),plannedStart:date(p.planned_start)==='—'?'':date(p.planned_start),
   plannedEnd:date(p.planned_end)==='—'?'':date(p.planned_end),
   managerEmployeeId:p.manager_employee_id==null?'':String(p.manager_employee_id),
   technicalLeadEmployeeId:p.technical_lead_employee_id==null?'':String(p.technical_lead_employee_id)}
  await loadAux()
  await loadCardData()
 }catch(e){error.value=e.message}finally{busy.value=false}
}
async function saveProject(){
 if(!selectedProject.value||busy.value)return
 busy.value=true;error.value='';notice.value=''
 try{
  const body={...projectForm.value,customerId:projectForm.value.customerId||null,managerEmployeeId:projectForm.value.managerEmployeeId||null,
   technicalLeadEmployeeId:projectForm.value.technicalLeadEmployeeId||null,
   plannedStart:projectForm.value.plannedStart||null,plannedEnd:projectForm.value.plannedEnd||null}
  selectedProject.value=await api('/maintenance/projects/'+selectedProject.value.id,{method:'PUT',body:JSON.stringify(body)})
  await loadCardData();await loadList();notice.value='项目资料已保存'
 }catch(e){error.value=e.message}finally{busy.value=false}
}
async function beginCreate(){
 if(!canWrite.value||reserving.value||busy.value)return
 error.value='';notice.value='';newProject.value={name:'',customerId:'',contractId:'',plannedStart:'',plannedEnd:'',managerEmployeeId:'',technicalLeadEmployeeId:'',description:''}
 contracts.value=[];reserving.value=true
 try{
  await loadAux()
  const r=await api('/business/number-reservations',{method:'POST',body:JSON.stringify({serviceType:'maintenance',purpose:'project'})})
  if(disposed){await releaseReservation(r);return}
  reservation.value=r;createOpen.value=true
 }catch(e){error.value=e.message}finally{reserving.value=false}
}
async function closeCreate(){if(busy.value)return;createOpen.value=false;const r=reservation.value;reservation.value=null;await releaseReservation(r)}
async function createProject(){
 if(busy.value)return
 busy.value=true;error.value=''
 try{
  if(!reservation.value?.id)throw new Error('项目编号预留已失效，请重新新建')
  const p=await api('/maintenance/projects',{method:'POST',body:JSON.stringify({...newProject.value,
   contractId:newProject.value.contractId||null,managerEmployeeId:newProject.value.managerEmployeeId||null,
   technicalLeadEmployeeId:newProject.value.technicalLeadEmployeeId||null,
   plannedStart:newProject.value.plannedStart||null,plannedEnd:newProject.value.plannedEnd||null,
   numberReservationId:reservation.value.id})})
  reservation.value=null;createOpen.value=false;busy.value=false
  await loadList();await openWorkspace(p.id);notice.value='维保项目已创建'
 }catch(e){error.value=e.message}finally{busy.value=false}
}
function fillOneYear(target){
 if(!target.plannedStart)return
 const [y,m,d]=target.plannedStart.split('-').map(Number)
 const last=new Date(y+1,m,0).getDate()
 target.plannedEnd=`${y+1}-${String(m).padStart(2,'0')}-${String(Math.min(d,last)).padStart(2,'0')}`
}
async function openCardDialog(){
 if(busy.value)return
 error.value='';notice.value=''
 if(projectDirty.value){
  await saveProject()
  if(error.value||projectDirty.value)return
 }
 if(!projectForm.value.plannedStart||!projectForm.value.plannedEnd){error.value='请先在项目工作台填写维保服务开始日期和结束日期';return}
 if(projectForm.value.plannedEnd<projectForm.value.plannedStart){error.value='维保服务结束日期不能早于开始日期';return}
 cardError.value='';cardNotice.value='';clearPreview()
 editingCardId.value=null;editingManualCard.value=false
 try{await loadContacts()}catch{}
 cardForm.value={code:'',company:'河南众基消防技术有限公司',leader:'',phone:selectedProject.value?.manager_phone||'',systems:''}
 attachRecommendedOnSave.value=unarchivedRecommendedMaterials.value.length>0
 cardOpen.value=true
}
async function editCard(card){
 if(busy.value)return
 error.value='';notice.value=''
 if(projectDirty.value){
  await saveProject()
  if(error.value||projectDirty.value)return
 }
 if(!projectForm.value.plannedStart||!projectForm.value.plannedEnd){error.value='请先在项目工作台填写维保服务开始日期和结束日期';return}
 if(projectForm.value.plannedEnd<projectForm.value.plannedStart){error.value='维保服务结束日期不能早于开始日期';return}
 cardError.value='';cardNotice.value='';clearPreview()
 editingCardId.value=card.id
 editingManualCard.value=card.systems==='手动上传的维保卡 PDF'
 try{await loadContacts()}catch{}
 cardForm.value={code:card.code||'',company:'河南众基消防技术有限公司',leader:'',phone:card.phone||'',systems:editingManualCard.value?'':(card.systems||'')}
 cardOpen.value=true
}
function closeCardDialog(){cardOpen.value=false;editingCardId.value=null;editingManualCard.value=false;clearPreview()}
function validateCard(allowBlankSystems=false){
 if(!cardForm.value.phone.trim())throw new Error('请填写联系电话')
 if(!allowBlankSystems&&!cardForm.value.systems.trim())throw new Error('请填写维护保养内容')
 if(!projectForm.value.plannedStart||!projectForm.value.plannedEnd)throw new Error('请先在项目工作台填写维保服务开始日期和结束日期')
 if(projectForm.value.plannedEnd<projectForm.value.plannedStart)throw new Error('维保服务结束日期不能早于开始日期')
}
async function previewCard(){
 cardBusy.value=true;cardError.value='';cardNotice.value=''
 try{validateCard(false);const blob=await fetchPdf('/maintenance/projects/'+selectedProject.value.id+'/preview',{method:'POST',body:JSON.stringify(cardForm.value)});clearPreview();previewUrl.value=URL.createObjectURL(blob);cardNotice.value='预览不会保存记录或占用编号'}
 catch(e){cardError.value=e.message}finally{cardBusy.value=false}
}
async function saveCard(){
 cardBusy.value=true;cardError.value=''
 try{
  const keepManual=editingCardId.value&&editingManualCard.value&&!cardForm.value.systems.trim()
  validateCard(keepManual)
  const isEdit=!!editingCardId.value
  const card=await api(isEdit?'/maintenance/cards/'+editingCardId.value:'/maintenance/projects/'+selectedProject.value.id+'/cards',{
   method:isEdit?'PUT':'POST',
   body:JSON.stringify(cardForm.value)
  })
  let extraNote=''
  if(!isEdit&&attachRecommendedOnSave.value&&unarchivedRecommendedMaterials.value.length){
   try{
    for(const rm of unarchivedRecommendedMaterials.value){
     await api('/maintenance/projects/'+selectedProject.value.id+'/materials',{method:'POST',body:JSON.stringify({materialId:rm.id})})
    }
    extraNote='，并已自动关联项目负责人附带资料'
   }catch(me){extraNote='（自动关联附带资料失败：'+me.message+'）'}
  }
  cardOpen.value=false;editingCardId.value=null;editingManualCard.value=false;clearPreview()
  await loadCardData();await loadList()
  notice.value=(isEdit?'维保卡已修改，编号：':'维保卡已生成，编号：')+card.code+extraNote
 }catch(e){cardError.value=e.message}finally{cardBusy.value=false}
}
async function deleteCard(card){
 if(busy.value||!confirm('确认删除维保卡「'+card.code+'」？删除后将同步移除关联归档记录及 PDF 文件，且不可恢复。'))return
 busy.value=true;error.value='';notice.value=''
 try{
  await api('/maintenance/cards/'+card.id,{method:'DELETE'})
  clearPreview();await loadCardData();await loadList()
  notice.value='已删除维保卡：'+card.code
 }catch(e){error.value=e.message}finally{busy.value=false}
}
async function uploadManualCard(event){
 const file=event.target.files?.[0]
 event.target.value=''
 if(!file)return
 error.value='';notice.value=''
 if(!file.name.toLowerCase().endsWith('.pdf')||(file.type&&file.type!=='application/pdf')){error.value='请选择有效的 PDF 文件';return}
 if(file.size>25*1024*1024){error.value='PDF 文件不能超过 25MB';return}
 if(!selectedProject.value?.contracts?.length){error.value='请先为项目关联维保合同';return}
 if(projectDirty.value){
  await saveProject()
  if(error.value||projectDirty.value)return
 }
 if(!projectForm.value.plannedStart||!projectForm.value.plannedEnd){error.value='请先在项目工作台填写维保服务开始日期和结束日期';return}
 if(projectForm.value.plannedEnd<projectForm.value.plannedStart){error.value='维保服务结束日期不能早于开始日期';return}
 try{await loadContacts()}catch{}
 uploadError.value=''
 uploadForm.value={file,code:'',company:'河南众基消防技术有限公司',phone:selectedProject.value?.manager_phone||''}
 attachRecommendedOnSave.value=unarchivedRecommendedMaterials.value.length>0
 uploadOpen.value=true
}
function closeUploadDialog(){if(!uploadBusy.value){uploadOpen.value=false;uploadForm.value={file:null,code:'',company:'河南众基消防技术有限公司',phone:''}}}
async function submitUploadCard(){
 if(uploadBusy.value||!uploadForm.value.file)return
 if(!uploadForm.value.phone.trim()){uploadError.value='请填写或选用联系电话';return}
 uploadBusy.value=true;uploadError.value=''
 try{
  const body=new FormData();body.append('file',uploadForm.value.file)
  body.append('company',uploadForm.value.company)
  body.append('leader','')
  body.append('phone',uploadForm.value.phone.trim())
  if(uploadForm.value.code.trim())body.append('code',uploadForm.value.code.trim())
  const card=await api('/maintenance/projects/'+selectedProject.value.id+'/cards/upload',{method:'POST',body})
  let extraNote=''
  if(attachRecommendedOnSave.value&&unarchivedRecommendedMaterials.value.length){
   try{
    for(const rm of unarchivedRecommendedMaterials.value){
     await api('/maintenance/projects/'+selectedProject.value.id+'/materials',{method:'POST',body:JSON.stringify({materialId:rm.id})})
    }
    extraNote='，并已自动关联项目负责人附带资料'
   }catch(me){extraNote='（自动关联附带资料失败：'+me.message+'）'}
  }
  uploadOpen.value=false;uploadForm.value={file:null,code:'',company:'河南众基消防技术有限公司',phone:''}
  await loadCardData();await loadList();notice.value='维保卡 PDF 已上传并归档，编号：'+card.code+extraNote
 }catch(e){uploadError.value=e.message}finally{uploadBusy.value=false}
}
async function previewExisting(card){
 try{const blob=await fetchPdf('/files/'+card.file_id+'/download');clearPreview();previewUrl.value=URL.createObjectURL(blob)}
 catch(e){error.value=e.message}
}
async function downloadCard(card){try{await downloadFile(card.file_id,(card.code||'维保卡')+'.pdf')}catch(e){error.value=e.message}}
async function toggleCardStatus(card,key,label){
 busy.value=true;error.value=''
 try{await api('/maintenance/cards/'+card.id+'/status',{method:'PUT',body:JSON.stringify({[key]:!card[key]})});await loadCardData();await loadList();notice.value=card[key]?'已撤销'+label+'登记':'已登记'+label}
 catch(e){error.value=e.message}finally{busy.value=false}
}
function openMaterialLibrary(presetEmployeeId=''){
 libraryDefaultEmployeeId.value=presetEmployeeId?String(presetEmployeeId):''
 libraryOpen.value=true
}
async function onLibraryChanged(){
 try{await Promise.all([loadMaterialsLibrary(),loadCardData()])}catch(e){error.value=e.message}
}
async function archiveProjectMaterial(materialId=selectedMaterialId.value){
 if(!selectedProject.value||!materialId||busy.value)return
 busy.value=true;error.value='';notice.value=''
 try{
  await api('/maintenance/projects/'+selectedProject.value.id+'/materials',{method:'POST',body:JSON.stringify({materialId:Number(materialId)})})
  selectedMaterialId.value=''
  await loadCardData()
  notice.value='已关联附带资料到本项目'
 }catch(e){error.value=e.message}finally{busy.value=false}
}
async function archiveRecommendedMaterials(){
 if(!selectedProject.value||!unarchivedRecommendedMaterials.value.length||busy.value)return
 busy.value=true;error.value='';notice.value=''
 try{
  for(const rm of unarchivedRecommendedMaterials.value){
   await api('/maintenance/projects/'+selectedProject.value.id+'/materials',{method:'POST',body:JSON.stringify({materialId:rm.id})})
  }
  await loadCardData()
  notice.value='已关联项目负责人固定附带资料'
 }catch(e){error.value=e.message}finally{busy.value=false}
}
async function removeProjectMaterial(m){
 if(!selectedProject.value||busy.value||!confirm(`确认从本项目移除附带资料「${m.title}」？`))return
 busy.value=true;error.value='';notice.value=''
 try{
  await api('/maintenance/projects/'+selectedProject.value.id+'/materials/'+m.id,{method:'DELETE'})
  clearMaterialPreview()
  await loadCardData()
  notice.value='已移除项目附带资料：'+m.title
 }catch(e){error.value=e.message}finally{busy.value=false}
}
async function previewProjectMaterial(m){
 error.value=''
 try{const blob=await fetchPdf('/files/'+m.file_id+'/download');clearMaterialPreview();materialPreviewUrl.value=URL.createObjectURL(blob);materialPreviewName.value=m.title||m.original_name}
 catch(e){error.value=e.message}
}
async function downloadProjectMaterial(m){
 error.value=''
 try{await downloadFile(m.file_id,m.original_name||((m.title||'附带资料')+'.pdf'))}catch(e){error.value=e.message}
}
function backToList(){tab.value='projects';selectedProject.value=null;cardData.value=null;clearPreview();clearMaterialPreview()}
watch([canWrite,tab,reserving,busy],()=>{
 if(!setMobileTopbarAction)return
 if(canWrite.value&&tab.value==='projects'){
  setMobileTopbarAction({label:reserving.value?'预留中…':'＋ 新建',disabled:reserving.value||busy.value,onClick:beginCreate})
 }else{
  setMobileTopbarAction(null)
 }
},{immediate:true})
watch(()=>newProject.value.customerId,()=>{if(createOpen.value)void loadContracts()})
watch(cardStatus,()=>void loadList())
onMounted(async()=>{await loadList();if(props.destination?.id)await openWorkspace(Number(props.destination.id))})
</script>
<template>
<section class="maintenance-project-module">
 <div class="mp-tabs" role="tablist" aria-label="维保项目管理">
  <button role="tab" type="button" :aria-selected="tab==='projects'" :class="{active:tab==='projects'}" @click="tab='projects'">维保项目</button>
  <button role="tab" type="button" :aria-selected="tab==='workspace'" :class="{active:tab==='workspace'}" :disabled="!selectedProject" @click="tab='workspace'">项目工作台</button>
 </div>
 <p v-if="error" class="message error" role="alert">{{error}}</p><p v-if="notice" class="message success" role="status">{{notice}}</p>
 <section v-if="tab==='projects'" class="panel mp-panel">
  <div class="mp-toolbar"><div><h3>维保项目</h3><p>统一查看维护保养项目、负责人及维保卡生成和邮寄情况</p></div>
   <div class="mp-tools"><input v-model="q" placeholder="搜索项目名称、编号或甲方" @keyup.enter="loadList">
    <select v-model="cardStatus" class="m-desktop-only" aria-label="维保卡状态筛选"><option v-for="f in filters" :key="f.value" :value="f.value">{{f.label}}</option></select>
    <button class="secondary-button" type="button" :disabled="loading" @click="loadList"><span class="m-desktop-only">搜索 / 刷新</span><span class="m-only">搜索</span></button>
    <button v-if="canWrite" class="primary-button m-desktop-only" type="button" :disabled="reserving||busy" @click="beginCreate">{{reserving?'正在预留编号…':'＋ 新建项目'}}</button>
   </div>
   <div class="m-only mp-mobile-pills">
    <div class="m-filter-pills" role="tablist" aria-label="维保卡状态筛选">
     <button v-for="f in filters" :key="'mf-'+f.value" type="button" class="m-filter-pill" :class="{active:cardStatus===f.value}" @click="cardStatus=f.value">{{f.label}}</button>
    </div>
   </div>
  </div>
  <div class="mp-table-wrap m-desktop-only"><table class="mp-table">
   <thead><tr><th>项目编号</th><th>其他编号</th><th>项目名称</th><th>甲方</th><th>维保服务日期</th><th>项目负责人</th><th>技术负责人</th><th>维保卡状态</th><th>操作</th></tr></thead>
   <tbody><tr v-for="p in rows" :key="p.id">
    <td class="mp-number">{{p.project_no}}</td><td>{{p.external_project_no||'—'}}</td><td class="mp-name">{{p.name}}</td><td>{{p.customer_name||'暂未指定'}}</td>
    <td>{{date(p.planned_start)}} 至 {{date(p.planned_end)}}</td><td>{{p.manager_name||'未分配'}}</td><td>{{p.technical_lead_name||'未分配'}}</td>
    <td><span class="mp-status" :class="{generated:p.card_generated,mailed:p.card_mailed}">{{cardLabel(p)}}</span><small v-if="p.card_count" class="mp-count">{{p.card_count}} 张</small></td>
    <td><button type="button" class="secondary-button" @click="openWorkspace(p.id)">查看详情</button></td>
   </tr></tbody></table>
   <div v-if="!rows.length" class="mp-empty"><b>{{loading?'正在加载项目…':'暂无维保项目'}}</b><p v-if="!loading">合同甲方确认后，系统会自动创建对应维保项目；也可以手动新建。</p></div>
  </div>
  <div class="m-only">
   <div v-if="rows.length" class="m-card-list">
    <article v-for="p in rows" :key="'m-'+p.id" class="m-card">
     <div class="m-card-head">
      <h4 class="m-card-title">{{p.name}}</h4>
      <span class="mp-status" :class="{generated:p.card_generated,mailed:p.card_mailed}">{{cardLabel(p)}}</span>
     </div>
     <div class="m-card-subrow">
      <button type="button" class="m-card-code" :class="{copied:copiedNo===p.project_no}" @click="copyProjectNo(p.project_no)">
       <span>{{p.project_no}}</span>
       <small>{{copiedNo===p.project_no?'已复制':'复制'}}</small>
      </button>
      <span v-if="p.external_project_no" class="muted">原号：{{p.external_project_no}}</span>
     </div>
     <div class="m-card-grid">
      <div class="m-card-kv"><span>甲方</span><b>{{p.customer_name||'暂未指定'}}</b></div>
      <div class="m-card-kv"><span>项目负责人</span><b>{{p.manager_name||'未分配'}}</b></div>
      <div class="m-card-kv"><span>维保日期</span><b>{{date(p.planned_start)}} 至 {{date(p.planned_end)}}</b></div>
      <div class="m-card-kv"><span>维保卡</span><b>{{p.card_count||0}} 张</b></div>
     </div>
     <div class="m-card-actions">
      <button type="button" class="m-btn-primary" @click="openWorkspace(p.id)">打开工作台 / 编辑</button>
     </div>
    </article>
   </div>
   <div v-else class="mp-empty"><b>{{loading?'正在加载项目…':'暂无维保项目'}}</b><p v-if="!loading">合同甲方确认后，系统会自动创建对应维保项目；也可以手动新建。</p></div>
  </div>
 </section>
 <section v-else class="mp-workspace">
  <template v-if="selectedProject">
   <section class="panel mp-panel">
    <div class="mp-workspace-head"><div><button type="button" class="mp-back" @click="backToList">← 返回维保项目</button><h3>{{selectedProject.name}}</h3><p>{{selectedProject.project_no}}<template v-if="selectedProject.external_project_no"> · 其他编号 {{selectedProject.external_project_no}}</template> · {{selectedProject.customer_name||'暂未指定甲方'}}</p></div>
     <span class="mp-status" :class="{generated:workspaceCardGenerated,mailed:workspaceCardMailed}">{{workspaceCardLabel}}</span>
    </div>
    <form class="mp-form" @submit.prevent="saveProject">
     <label>项目名称<input v-model.trim="projectForm.name" required maxlength="240" :disabled="!canWrite"></label><label>所属甲方<SearchSelect v-model="projectForm.customerId" :options="customers" placeholder="搜索甲方名称…" empty-label="暂不指定甲方" aria-label="搜索并选择项目甲方" :disabled="!canWrite"/></label>
     <label>维保服务开始日期<DatePicker v-model="projectForm.plannedStart" aria-label="维保服务开始日期" :disabled="!canWrite" /></label>
     <label><span class="mp-date-head"><span>维保服务结束日期</span><button v-if="canWrite" type="button" class="mp-inline-link" :disabled="!projectForm.plannedStart||busy" @click="fillOneYear(projectForm)">填入开始日期一年后</button></span><DatePicker v-model="projectForm.plannedEnd" aria-label="维保服务结束日期" :min="projectForm.plannedStart||''" :disabled="!canWrite" /></label>
     <label v-if="canWrite">项目负责人<select v-model="projectForm.managerEmployeeId"><option value="">未分配</option><option v-for="e in engineers" :key="e.id" :value="String(e.id)">{{e.full_name}}</option></select></label><label v-else>项目负责人<input :value="selectedProject.manager_name||'未分配'" disabled></label>
     <label v-if="canWrite">技术负责人<select v-model="projectForm.technicalLeadEmployeeId"><option value="">未分配</option><option v-for="e in engineers" :key="e.id" :value="String(e.id)">{{e.full_name}}</option></select></label><label v-else>技术负责人<input :value="selectedProject.technical_lead_name||'未分配'" disabled></label>
     <label class="wide">项目说明<textarea v-model="projectForm.description" rows="3" :disabled="!canWrite"></textarea></label>
     <div v-if="canWrite" class="mp-actions"><button type="submit" class="primary-button" :disabled="busy">保存项目资料</button></div>
    </form>
    <div class="mp-contracts"><b>关联合同</b><span v-for="c in selectedProject.contracts||[]" :key="c.id">{{c.contract_no}} · {{c.title}}</span><span v-if="!selectedProject.contracts?.length" class="muted">尚未关联维保合同，关联合同后即可生成维保卡。</span></div>
   </section>
   <section class="panel mp-panel">
    <div class="mp-workspace-head"><div><h3>维保卡</h3><p>支持系统生成或上传单页 PDF（不超过 25MB），统一归档到当前项目；一般需彩色打印</p></div><div class="mp-actions"><input ref="uploadInput" type="file" accept=".pdf,application/pdf" hidden @change="uploadManualCard"><button v-if="canWrite" type="button" class="secondary-button" :disabled="busy||uploadBusy||!selectedProject.contracts?.length" @click="uploadInput?.click()">{{uploadBusy ? "正在上传…" : "上传维保卡 PDF"}}</button><button v-if="canWrite" type="button" class="primary-button" :disabled="busy||uploadBusy||!selectedProject.contracts?.length" @click="openCardDialog">＋ 生成维保卡</button></div></div>
    <p v-if="!selectedProject.contracts?.length" class="mp-hint">当前项目尚未关联合同，暂不能生成维保卡。</p>
    <div v-if="previewUrl&&!cardOpen" class="mp-preview"><div><b>PDF 预览</b><button type="button" class="secondary-button" @click="clearPreview">关闭</button></div><iframe :src="previewUrl" title="维保卡 PDF 预览"></iframe></div>
    <div v-if="cardData?.cards?.length" class="mp-cards"><article v-for="c in cardData.cards" :key="c.id" class="mp-card">
     <div><b>{{c.code}} · {{c.project_name}}</b><small>{{date(c.starts_on)}} 至 {{date(c.ends_on)}} · 电话 {{c.phone}} · {{c.printed?'已打印':'未打印'}} · {{c.sent?'已邮寄':'未邮寄'}}</small></div>
     <div class="mp-actions"><button v-if="can('file:read')" type="button" class="secondary-button" @click="previewExisting(c)">预览</button><button v-if="can('file:read')" type="button" class="secondary-button" @click="downloadCard(c)">下载</button><button v-if="canWrite" type="button" class="secondary-button" :disabled="busy" @click="editCard(c)">修改</button><button v-if="canWrite" type="button" class="secondary-button" :disabled="busy" @click="toggleCardStatus(c,'printed','打印')">{{c.printed?'撤销打印登记':'登记已打印'}}</button><button v-if="canWrite" type="button" class="secondary-button" :disabled="busy" @click="toggleCardStatus(c,'sent','邮寄')">{{c.sent?'撤销邮寄登记':'登记已邮寄'}}</button><button v-if="canWrite" type="button" class="secondary-button danger-button" :disabled="busy" @click="deleteCard(c)">删除</button></div>
    </article></div><p v-else class="mp-hint">暂无维保卡生成记录。</p>
   </section>
   <section class="panel mp-panel">
    <div class="mp-workspace-head">
     <div><h3>工程师附带资料</h3><p>与维保卡配套寄送甲方的工程师资质及说明文件（黑白打印，单独预览下载，不与维保卡合并；支持无合同项目关联）</p></div>
     <div class="mp-actions">
      <button v-if="canWrite" type="button" class="secondary-button" :disabled="busy" @click="openMaterialLibrary(selectedProject.manager_employee_id||'')">管理工程师资料库</button>
     </div>
    </div>
    <div v-if="!selectedProject.manager_employee_id" class="mp-readonly-box">
     暂未分配项目负责人；可在上方保存项目负责人以自动匹配其固定附带资料，或直接从下方选择资料关联。
    </div>
    <div v-else-if="!recommendedMaterials.length" class="mp-match-banner muted">
     <span>项目负责人「<b>{{selectedProject.manager_name}}</b>」尚未在资料库上传固定附带资料。</span>
     <button v-if="canWrite&&can('file:upload')" type="button" class="secondary-button" :disabled="busy" @click="openMaterialLibrary(selectedProject.manager_employee_id)">立即为 {{selectedProject.manager_name}} 上传</button>
    </div>
    <div v-else-if="unarchivedRecommendedMaterials.length" class="mp-match-banner">
     <span>已自动匹配项目负责人「<b>{{selectedProject.manager_name}}</b>」固定附带资料：<b>{{unarchivedRecommendedMaterials.map(m=>m.name).join('、')}}</b></span>
     <button v-if="canWrite" type="button" class="primary-button" :disabled="busy" @click="archiveRecommendedMaterials">＋ 一键关联到本项目</button>
    </div>
    <div v-else class="mp-match-banner matched">
     <span>✓ 已关联项目负责人「<b>{{selectedProject.manager_name}}</b>」固定附带资料</span>
    </div>
    <div v-if="canWrite" class="mp-material-pick">
     <select v-model="selectedMaterialId" aria-label="选择要关联的附带资料" :disabled="busy">
      <option value="">手动选择其他附带资料…</option>
      <option v-for="m in availableMaterials" :key="m.id" :value="String(m.id)">{{m.employee_name?`[${m.employee_name}] `:'[通用] '}}{{m.name}}</option>
     </select>
     <button type="button" class="secondary-button" :disabled="busy||!selectedMaterialId" @click="archiveProjectMaterial()">关联到本项目</button>
    </div>
    <div v-if="materialPreviewUrl" class="mp-preview">
     <div><b>附带资料预览（黑白打印件）：{{materialPreviewName}}</b><div class="mp-actions"><a :href="materialPreviewUrl" target="_blank" rel="noopener" class="secondary-button">新窗口打开 / 打印</a><button type="button" class="secondary-button" @click="clearMaterialPreview">关闭</button></div></div>
     <iframe :src="materialPreviewUrl" title="附带资料 PDF 预览"></iframe>
    </div>
    <div v-if="cardData?.materials?.length" class="mp-cards">
     <article v-for="m in cardData.materials" :key="m.id" class="mp-card">
      <div>
       <div class="mp-material-title">
        <b>{{m.title}}</b>
        <span class="mp-tag" :class="{engineer:!!m.employee_id}">{{m.employee_name?m.employee_name+'（工程师）':'通用资料'}}</span>
       </div>
       <small>{{m.original_name}} · {{m.contract_no?'关联合同 '+m.contract_no:'项目独立归档（未关联合同）'}}</small>
      </div>
      <div class="mp-actions">
       <button v-if="can('file:read')" type="button" class="secondary-button" @click="previewProjectMaterial(m)">预览 / 打印</button>
       <button v-if="can('file:read')" type="button" class="secondary-button" @click="downloadProjectMaterial(m)">下载</button>
       <button v-if="canWrite" type="button" class="secondary-button danger-button" :disabled="busy" @click="removeProjectMaterial(m)">移除</button>
      </div>
     </article>
    </div>
    <p v-else class="mp-hint">当前项目尚未关联附带资料。</p>
   </section>
  </template>
  <div v-else class="panel mp-empty-workspace">请先在「维保项目」标签页选择一个项目，打开项目工作台。</div>
 </section>
</section>
<FormDialog v-if="createOpen" title="新建维保项目" :steps="['项目基本信息','项目负责人及服务日期']" :busy="busy||reserving" :error="error" @clear-error="error=''" save-label="创建项目" auto-open @close="closeCreate">
 <template #default="{step,finish}"><form class="mp-form" @submit.prevent="finish(createProject)">
  <div v-show="step===0" class="wizard-fields" data-wizard-step="0">
   <label>项目编号<input :value="reservation?.number||''" disabled></label><label>项目名称<input v-model.trim="newProject.name" required maxlength="240"></label>
   <label>所属甲方<SearchSelect v-model="newProject.customerId" :options="customers" placeholder="搜索甲方名称…" empty-label="暂不指定甲方" aria-label="搜索并选择项目甲方"/></label>
   <label>关联维保合同（选填）<select v-model="newProject.contractId"><option value="">暂不关联</option><option v-for="c in contracts" :key="c.id" :value="String(c.id)">{{c.contract_no}} · {{c.title}}</option></select></label>
  </div>
  <div v-show="step===1" class="wizard-fields" data-wizard-step="1">
   <label>项目负责人<select v-model="newProject.managerEmployeeId"><option value="">未分配</option><option v-for="e in engineers" :key="e.id" :value="String(e.id)">{{e.full_name}}</option></select></label>
   <label>技术负责人<select v-model="newProject.technicalLeadEmployeeId"><option value="">未分配</option><option v-for="e in engineers" :key="e.id" :value="String(e.id)">{{e.full_name}}</option></select></label>
   <label>维保服务开始日期<DatePicker v-model="newProject.plannedStart" aria-label="维保服务开始日期" /></label>
   <label><span class="mp-date-head"><span>维保服务结束日期</span><button type="button" class="mp-inline-link" :disabled="!newProject.plannedStart||busy" @click="fillOneYear(newProject)">填入开始日期一年后</button></span><DatePicker v-model="newProject.plannedEnd" aria-label="维保服务结束日期" :min="newProject.plannedStart||''" /></label>
   <label class="wide">项目说明<textarea v-model="newProject.description" rows="2"></textarea></label><button type="submit" class="primary-button" :disabled="busy">创建项目</button>
  </div>
 </form></template>
</FormDialog>
<FormDialog v-if="cardOpen" :title="editingCardId?'修改维保卡':'生成维保卡'" :steps="['维保机构及联系电话','维护保养内容']" :busy="cardBusy" :error="cardError" @clear-error="cardError=''" :save-label="editingCardId?(editingManualCard&&!cardForm.systems.trim()?'保存修改':'保存并重新生成'):'生成并归档'" auto-open @close="closeCardDialog">
 <template #default="{step,finish}"><form class="mp-form" @submit.prevent="finish(saveCard)">
  <div v-show="step===0" class="wizard-fields" data-wizard-step="0">
   <label>维保卡编号<input v-model.trim="cardForm.code" maxlength="100" :placeholder="'自动编号 '+(cardData?.nextCode||'')"></label>
   <label>维保机构（固定）<input :value="cardForm.company" disabled></label>
   <div class="wide mp-readonly-box">
    <b>项目名称：{{selectedProject?.name}}</b><br>
    <span>维保日期：{{date(selectedProject?.planned_start)}} 至 {{date(selectedProject?.planned_end)}}（复用项目工作台资料；维保卡版面不印项目负责人）</span>
   </div>
   <MaintenancePhonePicker
    class="wide"
    v-model="cardForm.phone"
    :contacts="contacts"
    :manager-name="selectedProject?.manager_name || ''"
    :manager-phone="selectedProject?.manager_phone || ''"
    :can-write="canWrite"
    :disabled="cardBusy"
    @contacts-changed="loadContacts"
   />
  </div>
  <div v-show="step===1" class="wizard-fields" data-wizard-step="1">
   <p v-if="editingManualCard" class="wide mp-hint">当前记录为手动上传的 PDF：若不勾选维护系统将保留原 PDF 文件，仅更新编号与联系电话；若选择维护系统并保存，将重新生成系统版维保卡 PDF。</p>
   <MaintenanceSystemPicker class="wide" v-model="cardForm.systems" :disabled="cardBusy" :required="!editingManualCard" />
   <div class="wide mp-actions"><button type="button" class="secondary-button" :disabled="cardBusy||(!cardForm.systems.trim()&&editingManualCard)" @click="previewCard">预览 PDF</button><button type="submit" class="primary-button" :disabled="cardBusy">{{editingCardId?'保存修改':'生成并归档'}}</button></div>
   <label v-if="!editingCardId&&unarchivedRecommendedMaterials.length" class="wide mp-inline-check">
    <input v-model="attachRecommendedOnSave" type="checkbox" :disabled="cardBusy">
    <span>同时关联项目负责人「{{selectedProject?.manager_name}}」的固定附带资料（黑白打印件，独立下载/打印）</span>
   </label>
   <p v-if="cardNotice" class="wide mp-hint">{{cardNotice}}</p><div v-if="previewUrl" class="wide mp-preview"><iframe :src="previewUrl" title="维保卡 PDF 预览"></iframe></div>
  </div>
 </form></template>
</FormDialog>
<FormDialog v-if="uploadOpen" title="上传维保卡 PDF" :steps="['确认维保卡信息']" :busy="uploadBusy" :error="uploadError" @clear-error="uploadError=''" save-label="上传并归档" auto-open @close="closeUploadDialog">
 <template #default="{step,finish}"><form class="mp-form" @submit.prevent="finish(submitUploadCard)">
  <div v-show="step===0" class="wizard-fields" data-wizard-step="0">
   <div class="wide mp-readonly-box">
    <b>待上传文件：{{uploadForm.file?.name}}</b><br>
    <span>项目名称：{{selectedProject?.name}} · 维保日期：{{date(selectedProject?.planned_start)}} 至 {{date(selectedProject?.planned_end)}}</span>
   </div>
   <label>维保卡编号<input v-model.trim="uploadForm.code" maxlength="100" :placeholder="'自动编号 '+(cardData?.nextCode||'')"></label>
   <label>维保机构（固定）<input :value="uploadForm.company" disabled></label>
   <MaintenancePhonePicker
    class="wide"
    v-model="uploadForm.phone"
    :contacts="contacts"
    :manager-name="selectedProject?.manager_name || ''"
    :manager-phone="selectedProject?.manager_phone || ''"
    :can-write="canWrite"
    :disabled="uploadBusy"
    @contacts-changed="loadContacts"
   />
   <label v-if="unarchivedRecommendedMaterials.length" class="wide mp-inline-check">
    <input v-model="attachRecommendedOnSave" type="checkbox" :disabled="uploadBusy">
    <span>同时关联项目负责人「{{selectedProject?.manager_name}}」的固定附带资料（黑白打印件，独立下载/打印）</span>
   </label>
   <button type="submit" class="primary-button" :disabled="uploadBusy">上传并归档</button>
  </div>
 </form></template>
</FormDialog>
<ModalDialog v-if="libraryOpen" title="工程师固定附带资料库" description="按工程师维护固定附带资料 PDF，可随时更换新版本文件；项目工作台将按「项目负责人」自动匹配。" wide @close="libraryOpen=false">
 <MaintenanceMaterialLibrary
  :materials="materialsLibrary"
  :engineers="engineers"
  :can-write="canWrite"
  :can-read-file="can('file:read')"
  :can-upload="can('file:upload')"
  :default-employee-id="libraryDefaultEmployeeId"
  @changed="onLibraryChanged"
 />
</ModalDialog>
</template>
<style scoped>
.maintenance-project-module{display:grid;gap:16px;min-width:0}.mp-tabs{display:flex;gap:8px;border-bottom:1px solid var(--erp-border);padding-bottom:9px}
.mp-tabs button{border:1px solid transparent;border-radius:10px;background:transparent;color:var(--erp-muted);padding:10px 17px;font:inherit;font-size:13px;font-weight:650;cursor:pointer}
.mp-tabs button.active{background:var(--erp-accent-soft);border-color:color-mix(in srgb,var(--erp-accent) 22%,transparent);color:var(--erp-accent)}.mp-tabs button:disabled{opacity:.45;cursor:not-allowed}
.mp-panel{padding:22px;display:grid;gap:16px;align-content:start}.mp-toolbar,.mp-workspace-head{display:flex;align-items:center;justify-content:space-between;gap:14px;flex-wrap:wrap}
.mp-toolbar h3,.mp-workspace-head h3{margin:0 0 5px;font-size:17px}.mp-toolbar p,.mp-workspace-head p{margin:0;color:var(--erp-muted);font-size:12px}
.mp-tools{display:flex;align-items:center;gap:8px;flex-wrap:wrap}.mp-tools input,.mp-tools select,.mp-form input,.mp-form select,.mp-form textarea{min-width:0;border:1px solid var(--erp-border);border-radius:9px;background:var(--erp-surface);color:var(--erp-text);padding:10px 11px;font:inherit;font-size:12px}
.mp-tools input{min-width:220px}.mp-table-wrap{overflow:auto}.mp-table{width:100%;min-width:1040px;border-collapse:separate;border-spacing:0}.mp-table th,.mp-table td{padding:13px 11px;border-bottom:1px solid var(--erp-border);text-align:left;font-size:12px;white-space:nowrap}
.mp-table th{background:var(--erp-subtle);color:var(--erp-muted);font-size:11px;font-weight:650}.mp-table tbody tr:hover{background:var(--erp-subtle)}
.mp-number{font-weight:700;color:var(--erp-accent);font-variant-numeric:tabular-nums}.mp-name{font-weight:650;max-width:250px;overflow:hidden;text-overflow:ellipsis}
.mp-status{display:inline-flex;padding:4px 9px;border-radius:7px;background:#f0f2f5;color:#687386;font-size:11px;font-weight:650}.mp-status.generated{background:#edf3ff;color:#315fc0}.mp-status.mailed{background:#eaf7ef;color:#247347}
.mp-count{display:block;margin-top:4px;color:var(--erp-muted);font-size:10px}.mp-empty,.mp-empty-workspace{text-align:center;padding:54px 16px;color:var(--erp-muted)}.mp-empty p{font-size:12px}
.mp-workspace{display:grid;gap:14px}.mp-back{border:0;background:transparent;color:var(--erp-accent);padding:0;margin-bottom:9px;font:inherit;font-size:12px;cursor:pointer}
.mp-form{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}.mp-form label{display:grid;gap:6px;font-size:12px;color:var(--erp-muted)}.mp-form .wide{grid-column:1/-1}.mp-form textarea{resize:vertical}
.mp-actions{display:flex;justify-content:flex-end;gap:8px}.mp-contracts{display:flex;gap:9px;align-items:center;flex-wrap:wrap;border-top:1px solid var(--erp-border);padding-top:12px;font-size:12px}.mp-contracts span,.mp-hint{color:var(--erp-muted);font-size:12px;margin:0}
.mp-cards{display:grid;gap:9px}.mp-card{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;border:1px solid var(--erp-border);border-radius:10px;padding:12px}.mp-card b{display:block;font-size:12px}.mp-card small{display:block;margin-top:5px;color:var(--erp-muted);font-size:11px}
.mp-preview{display:grid;gap:8px}.mp-preview>div{display:flex;justify-content:space-between;align-items:center}.mp-preview iframe{width:100%;height:460px;border:1px solid var(--erp-border);border-radius:8px}
.mp-date-head{display:flex;align-items:center;justify-content:space-between;gap:8px}
.mp-inline-link{border:0;background:transparent;color:var(--erp-accent);padding:0;font:inherit;font-size:11px;cursor:pointer}
.mp-inline-link:disabled{opacity:.45;cursor:not-allowed}
.mp-readonly-box{padding:10px 12px;border-radius:10px;background:var(--erp-subtle);font-size:12px;color:var(--erp-text);line-height:1.6}
.mp-readonly-box span{color:var(--erp-muted);font-size:11px}
.danger-button{color:var(--erp-danger);border-color:color-mix(in srgb,var(--erp-danger) 35%,var(--erp-border))}
.danger-button:hover:not(:disabled){border-color:var(--erp-danger);color:var(--erp-danger);background:color-mix(in srgb,var(--erp-danger) 8%,transparent)}
.mp-match-banner{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;padding:11px 13px;border-radius:10px;border:1px solid color-mix(in srgb,var(--erp-accent) 28%,transparent);background:var(--erp-accent-soft);font-size:12px;color:var(--erp-text)}
.mp-match-banner.muted{border-color:var(--erp-border);background:var(--erp-subtle);color:var(--erp-muted)}
.mp-match-banner.matched{border-color:#bfe2cd;background:#eef9f2;color:#247347}
.mp-material-pick{display:flex;gap:8px;align-items:center;flex-wrap:wrap}
.mp-material-pick select{flex:1;min-width:220px;border:1px solid var(--erp-border);border-radius:9px;background:var(--erp-surface);color:var(--erp-text);padding:9px 11px;font:inherit;font-size:12px}
.mp-material-title{display:flex;align-items:center;gap:7px;flex-wrap:wrap}
.mp-tag{display:inline-flex;padding:2px 8px;border-radius:999px;font-size:11px;font-weight:600;background:#eef1f6;color:#556377}
.mp-tag.engineer{background:#eaf1ff;color:#2e5cb8}
.mp-inline-check{display:flex!important;flex-direction:row!important;align-items:center;gap:8px;color:var(--erp-text)!important;font-size:12px}
.mp-inline-check input{width:auto;margin:0}
.mp-actions a{text-decoration:none}
@media(max-width:767.98px){
 .maintenance-project-module,.mp-workspace,.mp-cards{grid-template-columns:minmax(0,1fr);min-width:0;max-width:100%}
 .mp-panel{grid-template-columns:minmax(0,1fr);padding:12px;min-width:0;max-width:100%}
 .mp-toolbar,.mp-workspace-head{min-width:0;max-width:100%}
 .mp-toolbar>div,.mp-workspace-head>div{min-width:0;max-width:100%}
 .mp-form{grid-template-columns:minmax(0,1fr)}
 .mp-tools{width:100%;min-width:0;display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px}
 .mp-tools input{min-width:0;width:100%;box-sizing:border-box}
 .mp-mobile-pills{width:100%;min-width:0;max-width:100%}
 .mp-tabs{overflow-x:auto;-webkit-overflow-scrolling:touch;scrollbar-width:none;min-width:0;max-width:100%}
 .mp-tabs::-webkit-scrollbar{display:none}
 .mp-tabs button{flex:0 0 auto;white-space:nowrap;min-height:44px}
 .mp-actions{flex-wrap:wrap;width:100%;min-width:0}
 .mp-actions button,.mp-actions a{flex:1 1 auto;justify-content:center}
 .mp-material-pick select{min-width:0;width:100%}
 .mp-preview iframe{height:280px}
 .mp-back{min-height:36px;display:inline-flex;align-items:center}
}
</style>