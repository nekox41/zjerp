<script setup>
import { inject,provide,nextTick,onBeforeUnmount,onMounted,ref,watch,computed } from 'vue'
import {useDirectoryPage} from './useDirectoryPage'
import {registerFormGuard} from './form-draft.mjs'
import SimilarProjectConfirmModal from './SimilarProjectConfirmModal.vue'
import {similarProjects} from './project-match.mjs'
import FormDialog from './FormDialog.vue'
import ModalDialog from './ModalDialog.vue'
import SearchSelect from './SearchSelect.vue'
import DatePicker from './DatePicker.vue'
import MaintenanceCards from './MaintenanceCards.vue'
import { currentCard } from './maintenance-card.js'
import MaintenanceMaterialLibrary from './MaintenanceMaterialLibrary.vue'
import TablePager from './TablePager.vue'
import { api,downloadFile,openPdfWindow } from './api'
const props=defineProps({permissions:{type:Array,default:()=>[]},destination:{type:Object,default:null}})
const emit=defineEmits(['navigate'])
const hasRouteParent=inject('has-route-parent',()=>false)
const setMobileTopbarAction=inject('setMobileTopbarAction',null)
const can=p=>props.permissions.includes(p)
const canRead=computed(()=>can('maintenance:read')||can('project:read'))
const canWrite=computed(()=>can('maintenance:write')||can('project:write'))
const tab=ref('projects'),q=ref(''),cardStatus=ref('all')
const {rows,total,page,pageSize,loading,listError:listFailed,load,turn,resize,retry,rememberRow}=useDirectoryPage('/maintenance/projects',()=>({q:q.value,cardStatus:cardStatus.value}),{q,cardStatus})
const busy=ref(false),error=ref(''),notice=ref('')
const selectedProject=ref(null),cardData=ref(null),engineers=ref([]),customers=ref([]),contracts=ref([]),materialsLibrary=ref([])
const selectedMaterialId=ref(''),libraryOpen=ref(false),libraryDefaultEmployeeId=ref('')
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
const inlineTransient=new Set()
provide('wizard-transient-draft',readDirty=>{inlineTransient.add(readDirty);return ()=>inlineTransient.delete(readDirty)})
const hasInlinePartial=()=>[...inlineTransient].some(readDirty=>readDirty())
const removeRouteGuard=registerFormGuard(()=>({dirty:projectDirty.value||hasInlinePartial(),busy:!!selectedProject.value&&busy.value}))
onBeforeUnmount(removeRouteGuard)
const createOpen=ref(false),reserving=ref(false),reservation=ref(null)
const newProject=ref({name:'',customerId:'',contractId:'',plannedStart:'',plannedEnd:'',managerEmployeeId:'',technicalLeadEmployeeId:'',description:''})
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
filters.push({value:'active',label:'在期项目'},{value:'active_pending_mail',label:'在期 · 卡待邮寄'},{value:'active_missing',label:'在期 · 卡未生成'},{value:'active_mailed',label:'在期 · 卡已邮寄'})
if(!filters.some(f=>f.value===cardStatus.value))cardStatus.value='all'
const date=v=>v?String(v).slice(0,10):'—'
const cardLabel=p=>p.card_mailed?'本期已邮寄':p.card_generated?'本期已生成':'本期未生成'
const current=computed(()=>currentCard(cardData.value?.cards,selectedProject.value))
const workspaceCardGenerated=computed(()=>!!current.value)
const workspaceCardMailed=computed(()=>!!current.value?.sent)
const workspaceCardLabel=computed(()=>!cardData.value?'本期状态待读取':current.value?.sent?'本期已邮寄':current.value?'本期已生成 · 待邮寄':'本期未生成')
const currentContract=computed(()=>selectedProject.value?.contracts?.find(c=>String(c.id)===String(current.value?.contract_id??cardData.value?.contractId)))
const cardBlockedReason=computed(()=>{
 const p=selectedProject.value
 if(!p)return ''
 if(!p.contracts?.length)return '尚未关联维保合同，生成或上传前需要关联。'
 if(!p.planned_start||!p.planned_end||p.planned_end<p.planned_start)return '尚未填写有效的维保服务起止日期。'
 return ''
})
function jumpTo(section){
 nextTick(()=>{let target=document.getElementById('mp-section-'+section);if(!target)return;if(target.tagName==='DETAILS'){target.open=true;target=target.querySelector('summary')||target}target.focus({preventScroll:true});const shell=document.querySelector('.mp-context');target.style.scrollMarginTop=(Math.round(shell?.getBoundingClientRect().height||0)+(innerWidth<768?65:80)+12)+'px';target.scrollIntoView({block:'start',behavior:'auto'})})
}
const archivedMaterialIds=computed(()=>new Set((cardData.value?.materials||[]).map(m=>m.material_id)))
const recommendedMaterials=computed(()=>cardData.value?.recommendedMaterials||[])
const unarchivedRecommendedMaterials=computed(()=>recommendedMaterials.value.filter(m=>!archivedMaterialIds.value.has(m.id)))
const availableMaterials=computed(()=>materialsLibrary.value.filter(m=>m.active&&!archivedMaterialIds.value.has(m.id)))
async function releaseReservation(r=reservation.value){if(r?.id)try{await api('/business/number-reservations/'+encodeURIComponent(r.id),{method:'DELETE'})}catch{}}
onBeforeUnmount(()=>{disposed=true;if(copiedTimer)clearTimeout(copiedTimer);setMobileTopbarAction?.(null);void releaseReservation()})
function loadList(){if(canRead.value)return load()}
async function loadMaterialsLibrary(){
 if(!canRead.value&&!canWrite.value)return
 materialsLibrary.value=await api('/maintenance/materials')
}
async function loadAux(){
 const [c,e,ml]=await Promise.all([
  (canRead.value||canWrite.value)?api('/maintenance/projects/customers'):Promise.resolve([]),
  (canRead.value||canWrite.value)?api('/maintenance/projects/engineers'):Promise.resolve([]),
  (canRead.value||canWrite.value)?api('/maintenance/materials'):Promise.resolve([])
 ])
 customers.value=c;engineers.value=e;materialsLibrary.value=ml
}
async function loadContracts(){
 if(!newProject.value.customerId){contracts.value=[];return}
 try{contracts.value=await api('/maintenance/projects/contracts?customerId='+encodeURIComponent(newProject.value.customerId))}
 catch(e){error.value=e.message}
}
async function loadCardData(){
 const id=selectedProject.value?.id
 if(!id)return
 const data=await api('/maintenance/projects/'+id+'/cards')
 if(id===selectedProject.value?.id)cardData.value=data
}
async function openWorkspace(id){
 rememberRow(id)
 tab.value='workspace';selectedProject.value=null;cardData.value=null;busy.value=true;error.value=''
 try{
  const p=await api('/maintenance/projects/'+id);selectedProject.value=p
  projectForm.value={name:p.name||'',description:p.description||'',customerId:p.customer_id==null?'':String(p.customer_id),plannedStart:date(p.planned_start)==='—'?'':date(p.planned_start),
   plannedEnd:date(p.planned_end)==='—'?'':date(p.planned_end),
   managerEmployeeId:p.manager_employee_id==null?'':String(p.manager_employee_id),
   technicalLeadEmployeeId:p.technical_lead_employee_id==null?'':String(p.technical_lead_employee_id)}
  await Promise.all([loadCardData(),loadAux()])
  if(['active_pending_mail','active_missing','active_mailed'].includes(cardStatus.value)||props.destination?.focus==='cards')jumpTo('cards')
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
const createDialog=ref(null),candidates=ref([]),reviewOpen=ref(false),checkFailed=ref(false)
const similar=computed(()=>similarProjects(newProject.value.name,candidates.value,'maintenance'))
async function reuseProject(id){
 reviewOpen.value=false
 if(!createDialog.value?.confirmLeave())return
 await closeCreate()
 await openWorkspace(id)
}
async function beginCreate(){
 if(!canWrite.value||reserving.value||busy.value)return
 error.value='';notice.value='';newProject.value={name:'',customerId:'',contractId:'',plannedStart:'',plannedEnd:'',managerEmployeeId:'',technicalLeadEmployeeId:'',description:''}
 contracts.value=[];reserving.value=true
 try{
  candidates.value=[];checkFailed.value=false
  await loadAux()
  if(can('project:read')){
   try{
    const rows=await api('/business/project-candidates')
    if(Array.isArray(rows))candidates.value=rows
    else checkFailed.value=true
   }catch{checkFailed.value=true}
  }else checkFailed.value=true
  if(disposed)return
  const r=await api('/business/number-reservations',{method:'POST',body:JSON.stringify({serviceType:'maintenance',purpose:'project'})})
  if(disposed){await releaseReservation(r);return}
  reservation.value=r;createOpen.value=true
 }catch(e){error.value=e.message}finally{reserving.value=false}
}
async function closeCreate(){if(busy.value)return;createOpen.value=false;const r=reservation.value;reservation.value=null;await releaseReservation(r)}
async function createProject(confirmed=false){
 if(busy.value)return
 if(!confirmed&&similar.value.length){reviewOpen.value=true;return false}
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
async function prepareCard(){
 if(hasInlinePartial())throw new Error('请先补齐尚未输入完整的维保日期。')
 if(projectDirty.value){
  await saveProject()
  if(error.value||projectDirty.value)throw new Error(error.value||'请先保存项目资料')
 }
}
async function refreshCards(){
 await loadCardData()
 await loadList()
 if(error.value)throw new Error(error.value)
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
  await loadCardData()
  notice.value='已移除项目附带资料：'+m.title
 }catch(e){error.value=e.message}finally{busy.value=false}
}
async function previewProjectMaterial(m){
 error.value=''
 try{await openPdfWindow('/files/'+m.file_id+'/download?preview=true')}
 catch(e){error.value=e.message}
}
async function downloadProjectMaterial(m){
 error.value=''
 try{await downloadFile(m.file_id,m.original_name||((m.title||'附带资料')+'.pdf'))}catch(e){error.value=e.message}
}
function backToList(){if(props.destination?.id&&hasRouteParent()){history.back();return}if(busy.value||((projectDirty.value||hasInlinePartial())&&!window.confirm('放弃未保存的项目资料？')))return;tab.value='projects';selectedProject.value=null;cardData.value=null}
watch([canWrite,tab,reserving,busy],()=>{
 if(!setMobileTopbarAction)return
 if(canWrite.value&&tab.value==='projects'){
  setMobileTopbarAction({label:reserving.value?'预留中…':'＋ 新建',disabled:reserving.value||busy.value,onClick:beginCreate})
 }else{
  setMobileTopbarAction(null)
 }
},{immediate:true})
watch(()=>newProject.value.customerId,()=>{if(createOpen.value)void loadContracts()})
function clearListFilters(){
 q.value=''
 if(cardStatus.value==='all')void loadList()
 else cardStatus.value='all'
}
watch(cardStatus,value=>{
 if(location.hash.split('?')[0]==='#/business/projects/maintenance'){
  const u=new URL(location.href),state=history.state
  u.hash='/business/projects/maintenance'+(value==='all'?'':'?cardStatus='+encodeURIComponent(value))
  history.replaceState(state?.destination?{...state,destination:{...state.destination,cardStatus:value}}:state,'',u)
 }
 void loadList()
})
onMounted(async()=>{await loadList();if(props.destination?.id)await openWorkspace(Number(props.destination.id))})
</script>
<template>
<section class="maintenance-project-module">
 <div class="mp-tabs" role="group" aria-label="维保项目管理">
  <button role="tab" type="button" :aria-selected="tab==='projects'" :class="{active:tab==='projects'}" @click="tab==='workspace'?backToList():null">维保项目</button>
  <button role="tab" type="button" :aria-selected="tab==='workspace'" :class="{active:tab==='workspace'}" :disabled="!selectedProject" @click="tab='workspace'">项目工作台</button>
 </div>
 <p v-if="error" class="message error" role="alert">{{error}}</p><p v-if="notice" class="message success" role="status">{{notice}}</p>
 <section v-if="tab==='projects'" class="panel mp-panel">
  <p v-if="listFailed" class="message error" role="alert">项目列表未加载：{{listFailed}} <button type="button" class="secondary-button" @click="retry">重试</button></p>
  <div class="mp-toolbar"><div><h3>维保项目</h3><p>统一查看维护保养项目、负责人及维保卡生成和邮寄情况</p></div>
   <div class="mp-tools"><input v-model="q" placeholder="搜索项目名称、编号或甲方" @keyup.enter="loadList">
    <select v-model="cardStatus" class="m-desktop-only" aria-label="维保卡状态筛选"><option v-for="f in filters" :key="f.value" :value="f.value">{{f.label}}</option></select>
    <button class="secondary-button" type="button" :disabled="loading" @click="loadList"><span class="m-desktop-only">搜索 / 刷新</span><span class="m-only">搜索</span></button>
    <button v-if="q||cardStatus!=='all'" type="button" class="secondary-button" @click="clearListFilters">清除筛选</button>
    <button v-if="canWrite" class="primary-button m-desktop-only" type="button" :disabled="reserving||busy" @click="beginCreate">{{reserving?'正在预留编号…':'＋ 新建项目'}}</button>
   </div>
   <div class="m-only mp-mobile-pills">
    <div class="m-filter-pills" role="group" aria-label="维保卡状态筛选">
     <button v-for="f in filters" :key="'mf-'+f.value" type="button" class="m-filter-pill" :aria-pressed="cardStatus===f.value" :class="{active:cardStatus===f.value}" @click="cardStatus=f.value">{{f.label}}</button>
    </div>
   </div>
  </div>
  <div class="mp-table-wrap m-desktop-only"><table class="mp-table">
   <thead><tr><th>项目编号</th><th>其他编号</th><th>项目名称</th><th>甲方</th><th>维保服务日期</th><th>项目负责人</th><th>技术负责人</th><th>维保卡状态</th><th class="mp-col-action">操作</th></tr></thead>
   <tbody><tr v-for="p in rows" :key="p.id">
    <td class="mp-number"><button type="button" class="mp-copy-no" :class="{copied:copiedNo===p.project_no}" @click="copyProjectNo(p.project_no)">{{p.project_no}} <small>{{copiedNo===p.project_no?'已复制':'复制'}}</small></button></td><td class="mp-ellipsis" :title="p.external_project_no||''">{{p.external_project_no||'—'}}</td><td class="mp-name" :title="p.name">{{p.name}}</td><td class="mp-ellipsis" :title="p.customer_name||''">{{p.customer_name||'暂未指定'}}</td>
    <td class="mp-nowrap">{{date(p.planned_start)}} 至 {{date(p.planned_end)}}</td><td class="mp-ellipsis" :title="p.manager_name||'未分配'">{{p.manager_name||'未分配'}}</td><td class="mp-ellipsis" :title="p.technical_lead_name||'未分配'">{{p.technical_lead_name||'未分配'}}</td>
    <td><span class="mp-status" :class="{generated:p.card_generated,mailed:p.card_mailed}">{{cardLabel(p)}}</span><small v-if="p.card_count" class="mp-count">{{p.card_count}} 张</small></td>
    <td class="mp-col-action"><button type="button" class="secondary-button" :data-route-row="p.id" @click="openWorkspace(p.id)">查看详情</button></td>
   </tr></tbody></table>
   <div v-if="!rows.length" class="mp-empty"><b>{{loading?'正在加载项目…':listFailed?'未能加载项目，请重试':'当前条件下暂无维保项目'}}</b><p v-if="!loading&&!listFailed">合同甲方确认后，系统会自动创建对应维保项目；也可以手动新建。</p></div>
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
      <button type="button" class="m-btn-primary" :data-route-row="p.id" @click="openWorkspace(p.id)">打开工作台 / 编辑</button>
     </div>
    </article>
   </div>
   <div v-else class="mp-empty"><b>{{loading?'正在加载项目…':listFailed?'未能加载项目，请重试':'当前条件下暂无维保项目'}}</b><p v-if="!loading&&!listFailed">合同甲方确认后，系统会自动创建对应维保项目；也可以手动新建。</p></div>
  </div>
  <TablePager  :page="page" :page-size="pageSize" :total="total" @update:page="turn" @update:page-size="resize" label="维保项目分页"/>
 </section>
 <section v-else class="mp-workspace">
  <template v-if="selectedProject">
   <section class="panel mp-panel mp-context">
    <div class="mp-workspace-head"><div><button type="button" class="mp-back" @click="backToList">{{props.destination?.id&&hasRouteParent()?'← 返回上页':'← 返回维保项目'}}</button><h3>{{selectedProject.name}}</h3><p>{{selectedProject.project_no}}<template v-if="selectedProject.external_project_no"> · 其他编号 {{selectedProject.external_project_no}}</template> · {{selectedProject.customer_name||'暂未指定甲方'}}</p></div>
     <span class="mp-status" :class="{generated:workspaceCardGenerated,mailed:workspaceCardMailed}">{{workspaceCardLabel}}</span>
    </div>
    <dl class="mp-context-grid"><div><dt>本期归档合同</dt><dd>{{currentContract?.contract_no||(cardData?'未指定本期归档合同':'正在读取合同')}}</dd></div><div><dt>项目负责人</dt><dd>{{selectedProject.manager_name||'未分配'}}</dd></div><div><dt>本期维保期限</dt><dd>{{date(selectedProject.planned_start)}} 至 {{date(selectedProject.planned_end)}}</dd></div></dl>
    <nav class="mp-section-nav" aria-label="维保工作台分区">
      <button type="button" class="primary-button" @click="jumpTo('cards')">{{workspaceCardMailed?'查看本期卡':workspaceCardGenerated?'查看本期卡 / 邮寄':'处理本期维保卡'}}</button>
      <button type="button" class="secondary-button" @click="jumpTo('materials')">附带资料</button>
      <button type="button" class="secondary-button" @click="jumpTo('details')">项目资料</button>
      <button type="button" class="secondary-button" @click="jumpTo('history')">年度历史</button>
    </nav>
   </section>

   <section class="panel mp-panel mp-anchor" id="mp-section-cards" tabindex="-1">
    <div v-if="cardBlockedReason" class="mp-readonly-box" role="status">{{cardBlockedReason}} <button v-if="selectedProject.contracts?.length&&canWrite" class="secondary-button" @click="jumpTo('details')">去补齐日期</button><button v-else-if="!selectedProject.contracts?.length&&can('contract:read')" class="secondary-button" @click="emit('navigate','business','contracts')">去合同管理</button></div>
    <p v-if="!selectedProject.manager_employee_id" class="muted">尚未分配负责人，联系人和附带资料可能需手动补充。 <button v-if="canWrite" class="secondary-button" @click="jumpTo('details')">去补齐负责人</button></p>
    <MaintenanceCards :key="selectedProject.id" :project="selectedProject" :permissions="permissions" :data="cardData"
      :prepare="prepareCard" :refresh="refreshCards" :recommended="unarchivedRecommendedMaterials" :disabled="busy"/>
   </section>
   <section class="panel mp-panel mp-anchor" id="mp-section-details" tabindex="-1"><h3>项目资料与关联合同</h3>
    <form class="mp-form" @submit.prevent="saveProject">
     <label>项目名称<input v-model.trim="projectForm.name" required maxlength="240" :disabled="!canWrite"></label><label>所属甲方<SearchSelect v-model="projectForm.customerId" :options="customers" placeholder="搜索甲方名称…" empty-label="暂不指定甲方" aria-label="搜索并选择项目甲方" :disabled="!canWrite"/></label>
     <label>维保服务开始日期<DatePicker v-model="projectForm.plannedStart" aria-label="维保服务开始日期" :disabled="!canWrite" /></label>
     <label><span class="mp-date-head"><span>维保服务结束日期</span><button v-if="canWrite" type="button" class="mp-inline-link" :disabled="!projectForm.plannedStart||busy" @click="fillOneYear(projectForm)">填入开始日期一年后</button></span><DatePicker v-model="projectForm.plannedEnd" aria-label="维保服务结束日期" :min="projectForm.plannedStart||''" :disabled="!canWrite" /></label>
     <label v-if="canWrite">项目负责人<SearchSelect v-model="projectForm.managerEmployeeId" empty-label="未分配" aria-label="选择工程师" preserve-type placeholder="未分配" :options="engineers.map(e=>({id:String(e.id),name:e.full_name}))"/></label><label v-else>项目负责人<input :value="selectedProject.manager_name||'未分配'" disabled></label>
     <label v-if="canWrite">技术负责人<SearchSelect v-model="projectForm.technicalLeadEmployeeId" empty-label="未分配" aria-label="选择工程师" preserve-type placeholder="未分配" :options="engineers.map(e=>({id:String(e.id),name:e.full_name}))"/></label><label v-else>技术负责人<input :value="selectedProject.technical_lead_name||'未分配'" disabled></label>
     <label class="wide">项目说明<textarea v-model="projectForm.description" rows="3" :disabled="!canWrite"></textarea></label>
     <div v-if="canWrite" class="mp-actions"><button type="submit" class="primary-button" :disabled="busy">保存项目资料</button></div>
    </form>
    <div class="mp-contracts"><b>关联合同</b><span v-for="c in selectedProject.contracts||[]" :key="c.id">{{c.contract_no}} · {{c.title}}</span><span v-if="!selectedProject.contracts?.length" class="muted">尚未关联维保合同，关联合同后即可生成维保卡。</span></div>
   </section>
   <section class="panel mp-panel mp-anchor" id="mp-section-materials" tabindex="-1">
    <div class="mp-workspace-head">
     <div><h3>工程师附带资料</h3><p>与维保卡配套寄送甲方的工程师资质及说明文件（黑白打印，单独预览下载，不与维保卡合并；支持无合同项目关联）</p></div>
     <div class="mp-actions">
      <button v-if="canWrite" type="button" class="secondary-button" :disabled="busy" @click="openMaterialLibrary(selectedProject.manager_employee_id||'')">管理工程师资料库</button>
     </div>
    </div>
    <div v-if="!selectedProject.manager_employee_id" class="mp-readonly-box">
     暂未分配项目负责人；可在项目资料分区保存项目负责人以自动匹配其固定附带资料，或直接从下方选择资料关联。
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
     <SearchSelect v-model="selectedMaterialId" aria-label="选择要关联的附带资料" :disabled="busy" empty-label="手动选择其他附带资料…" preserve-type placeholder="手动选择其他附带资料…" :options="availableMaterials.map(m=>({id:String(m.id),name:`${m.employee_name?`[${m.employee_name}] `:'[通用] '}${m.name}`}))"/>
     <button type="button" class="secondary-button" :disabled="busy||!selectedMaterialId" @click="archiveProjectMaterial()">关联到本项目</button>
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
<FormDialog ref="createDialog" :draft="newProject" v-if="createOpen" title="新建维保项目" :steps="['项目基本信息','项目负责人及服务日期']" :busy="busy||reserving" :error="error" @clear-error="error=''" save-label="创建项目" auto-open @close="closeCreate">
 <template #default="{step,finish}"><form class="mp-form" @submit.prevent="finish(createProject)">
  <div v-show="step===0" class="wizard-fields" data-wizard-step="0">
   <label>项目编号<input :value="reservation?.number||''" disabled></label><label>项目名称<input v-model.trim="newProject.name" required maxlength="240"></label>
   <p v-if="checkFailed" class="wide muted">相似项目检查暂不可用，请手动核对后申请。</p>
   <div v-if="similar.length" class="wide" aria-live="polite">
    <strong>发现相似维保项目，请核对是否已有编号</strong>
    <button v-for="p in similar" :key="p.id" class="contract-project-row" type="button" @click="reuseProject(p.id)">
     <b>{{p.project_no}}</b><span>{{p.name}} · 相似度 {{p.matchScore}}%</span><small>打开已有项目</small>
    </button>
   </div>
   <label>所属甲方<SearchSelect v-model="newProject.customerId" :options="customers" placeholder="搜索甲方名称…" empty-label="暂不指定甲方" aria-label="搜索并选择项目甲方"/></label>
   <label>关联维保合同（选填）<SearchSelect v-model="newProject.contractId" empty-label="暂不关联" aria-label="选择合同" preserve-type placeholder="暂不关联" :options="contracts.map(c=>({id:String(c.id),name:`${c.contract_no} · ${c.title}`}))"/></label>
  </div>
  <div v-show="step===1" class="wizard-fields" data-wizard-step="1">
   <label>项目负责人<SearchSelect v-model="newProject.managerEmployeeId" empty-label="未分配" aria-label="选择工程师" preserve-type placeholder="未分配" :options="engineers.map(e=>({id:String(e.id),name:e.full_name}))"/></label>
   <label>技术负责人<SearchSelect v-model="newProject.technicalLeadEmployeeId" empty-label="未分配" aria-label="选择工程师" preserve-type placeholder="未分配" :options="engineers.map(e=>({id:String(e.id),name:e.full_name}))"/></label>
   <label>维保服务开始日期<DatePicker v-model="newProject.plannedStart" aria-label="维保服务开始日期" /></label>
   <label><span class="mp-date-head"><span>维保服务结束日期</span><button type="button" class="mp-inline-link" :disabled="!newProject.plannedStart||busy" @click="fillOneYear(newProject)">填入开始日期一年后</button></span><DatePicker v-model="newProject.plannedEnd" aria-label="维保服务结束日期" :min="newProject.plannedStart||''" /></label>
   <label class="wide">项目说明<textarea v-model="newProject.description" rows="2"></textarea></label><button type="submit" class="primary-button" :disabled="busy">创建项目</button>
  </div>
 </form>
 <SimilarProjectConfirmModal v-if="reviewOpen" :name="newProject.name" :numbers="reservation?.number"
   :groups="[{type:'maintenance',label:'维保',matches:similar}]" @select="reuseProject"
   @close="reviewOpen=false" @confirm="reviewOpen=false;finish(()=>createProject(true))" />
 </template>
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
.mp-tools input{min-width:220px}.mp-table-wrap{overflow-x:auto;max-width:100%;-webkit-overflow-scrolling:touch}.mp-table{width:100%;min-width:880px;table-layout:fixed;border-collapse:separate;border-spacing:0}.mp-table th,.mp-table td{padding:11px 9px;border-bottom:1px solid var(--erp-border);text-align:left;font-size:12px;vertical-align:middle}
.mp-table th{background:var(--erp-subtle);color:var(--erp-muted);font-size:11px;font-weight:650;white-space:nowrap}.mp-table tbody tr:hover{background:var(--erp-subtle)}
.mp-ellipsis{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.mp-nowrap{white-space:nowrap}
.mp-col-action{position:sticky;right:0;width:96px;background:var(--erp-surface);text-align:center!important;white-space:nowrap;z-index:1;box-shadow:-6px 0 12px -10px rgba(15,23,42,.22)}
.mp-table th.mp-col-action{background:var(--erp-subtle);z-index:2}.mp-table tbody tr:hover .mp-col-action{background:var(--erp-subtle)}
.mp-copy-no{border:0;background:transparent;color:inherit;font:inherit;cursor:pointer;min-height:32px;padding:0;overflow-wrap:anywhere}
.mp-copy-no small{padding:2px 4px;background:var(--erp-accent-soft);border-radius:4px}
.mp-copy-no.copied small{background:var(--erp-success-soft);color:var(--erp-success)}
.mp-number{font-weight:700;color:var(--erp-accent);font-variant-numeric:tabular-nums}.mp-name{font-weight:650;max-width:250px;overflow:hidden;text-overflow:ellipsis}
.mp-status{display:inline-flex;padding:4px 9px;border-radius:7px;background:var(--erp-subtle);color:var(--erp-muted);font-size:11px;font-weight:650}.mp-status.generated{background:var(--erp-accent-soft);color:var(--erp-accent)}.mp-status.mailed{background:var(--erp-success-soft);color:var(--erp-success)}
.mp-count{display:block;margin-top:4px;color:var(--erp-muted);font-size:10px}.mp-empty,.mp-empty-workspace{text-align:center;padding:54px 16px;color:var(--erp-muted)}.mp-empty p{font-size:12px}
.mp-workspace{display:grid;gap:14px}.mp-back{border:0;background:transparent;color:var(--erp-accent);padding:0;margin-bottom:9px;font:inherit;font-size:12px;cursor:pointer}
.mp-form{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}.mp-form label{display:grid;gap:6px;font-size:12px;color:var(--erp-muted)}.mp-form .wide{grid-column:1/-1}.mp-form textarea{resize:vertical}
.mp-actions{display:flex;justify-content:flex-end;gap:8px}.mp-contracts{display:flex;gap:9px;align-items:center;flex-wrap:wrap;border-top:1px solid var(--erp-border);padding-top:12px;font-size:12px}.mp-contracts span,.mp-hint{color:var(--erp-muted);font-size:12px;margin:0}
.mp-cards{display:grid;gap:9px}.mp-card{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;border:1px solid var(--erp-border);border-radius:10px;padding:12px}.mp-card b{display:block;font-size:12px}.mp-card small{display:block;margin-top:5px;color:var(--erp-muted);font-size:11px}
.mp-date-head{display:flex;align-items:center;justify-content:space-between;gap:8px}
.mp-inline-link{border:0;background:transparent;color:var(--erp-accent);padding:0;font:inherit;font-size:11px;cursor:pointer}
.mp-inline-link:disabled{opacity:.45;cursor:not-allowed}
.mp-readonly-box{padding:10px 12px;border-radius:10px;background:var(--erp-subtle);font-size:12px;color:var(--erp-text);line-height:1.6}
.mp-readonly-box span{color:var(--erp-muted);font-size:11px}
.danger-button{color:var(--erp-danger);border-color:color-mix(in srgb,var(--erp-danger) 35%,var(--erp-border))}
.danger-button:hover:not(:disabled){border-color:var(--erp-danger);color:var(--erp-danger);background:color-mix(in srgb,var(--erp-danger) 8%,transparent)}
.mp-match-banner{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;padding:11px 13px;border-radius:10px;border:1px solid color-mix(in srgb,var(--erp-accent) 28%,transparent);background:var(--erp-accent-soft);font-size:12px;color:var(--erp-text)}
.mp-match-banner.muted{border-color:var(--erp-border);background:var(--erp-subtle);color:var(--erp-muted)}
.mp-match-banner.matched{border-color:var(--erp-success);background:var(--erp-success-soft);color:var(--erp-success)}
.mp-material-pick{display:flex;gap:8px;align-items:center;flex-wrap:wrap}
.mp-material-pick select{flex:1;min-width:220px;border:1px solid var(--erp-border);border-radius:9px;background:var(--erp-surface);color:var(--erp-text);padding:9px 11px;font:inherit;font-size:12px}
.mp-material-title{display:flex;align-items:center;gap:7px;flex-wrap:wrap}
.mp-tag{display:inline-flex;padding:2px 8px;border-radius:999px;font-size:11px;font-weight:600;background:var(--erp-subtle);color:var(--erp-muted)}
.mp-tag.engineer{background:var(--erp-accent-soft);color:var(--erp-accent)}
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
 .mp-back{min-height:36px;display:inline-flex;align-items:center}
}
</style>

<style scoped>
.mp-context{position:sticky;top:80px;z-index:2;background:var(--erp-surface);border-color:var(--erp-border);box-shadow:0 4px 12px color-mix(in srgb,var(--erp-text) 8%,transparent)}.mp-context-grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:10px;margin:10px 0}.mp-context-grid dt{font-size:12px;color:var(--erp-muted)}.mp-context-grid dd{margin:3px 0;font-size:14px;overflow-wrap:anywhere}.mp-section-nav{display:flex;gap:8px;flex-wrap:wrap}.mp-anchor{scroll-margin-top:270px}.mp-anchor:focus{outline:2px solid var(--erp-accent);outline-offset:2px}@media(max-width:767px){.mp-context{position:sticky;top:calc(58px + env(safe-area-inset-top,0px));padding:10px!important}.mp-context .mp-workspace-head{gap:4px;margin-bottom:4px}.mp-context .mp-workspace-head h3{font-size:15px;margin:0}.mp-context .mp-workspace-head p{font-size:11px;margin:2px 0}.mp-context-grid{grid-template-columns:repeat(2,minmax(0,1fr));gap:5px;margin:4px 0}.mp-context-grid dt{font-size:11px}.mp-context-grid dd{font-size:12px;margin:2px 0}.mp-section-nav{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:5px}.mp-section-nav button{min-height:44px;font-size:12px;padding:4px}.mp-anchor{scroll-margin-top:340px}}
</style>