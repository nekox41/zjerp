<script setup>
import DirectoryShell from "./directory/DirectoryShell.vue"
import DirectoryDetail from "./directory/DirectoryDetail.vue"
import {customerCandidates} from './remoteCandidates'
import ContractCreateDialog from './ContractCreateDialog.vue'
import ContractAttachmentsPanel from './ContractAttachmentsPanel.vue'
import ContractNumberModal from './ContractNumberModal.vue'
import NumberPoolStatusModal from './NumberPoolStatusModal.vue'
import { projectServices } from './project-services.mjs'
import {useDirectoryPage} from './useDirectoryPage'
import DirectoryEmpty from './DirectoryEmpty.vue'
import {computed,inject,onBeforeUnmount,onMounted,ref,watch} from 'vue'
import TablePager from './TablePager.vue'
import BlankMaintenance from './BlankMaintenance.vue'
const blankOpen=ref(false),editFiles=ref([])
const pendingBlank=computed(()=>!selected.value?.cancelled_at&&selected.value?.blank_batch&&!selected.value.blank_returned_at)
async function reprint(){
 busy.value=true
 try{await api('/business/blank-maintenance/'+selected.value.blank_batch,{download:'待寄回维保合同.zip'})}
 catch(e){error.value=e.message}finally{busy.value=false}
}
function refreshBlanks(){
 attachmentFilter.value=''
 q.value=''
 if(activeType.value==='maintenance')load()
 else activeType.value='maintenance'
}
import MaintenanceDraft from './MaintenanceDraft.vue'
const draftSource=ref(null), pickingDraft=ref(false), draftQuery=ref('')
const matches=ref([]), draftLoading=ref(false), draftError=ref('')
let draftRequest=0
async function findSource(id){
 const request=++draftRequest
 draftLoading.value=true
 draftError.value=''
 try{
  const result=await api(id?'/business/contracts/'+id:'/business/contracts?serviceType=maintenance&q='+encodeURIComponent(draftQuery.value))
  if(request!==draftRequest)return
  if(id){
   if(result.cancelled_at)throw new Error("已注销合同不能生成合同")
   if(!result.serviceTypes?.includes('maintenance'))throw new Error('请选择含维保服务的合同')
   startDraft(result)
  }else matches.value=result.filter(r=>!r.cancelled_at&&(!r.blank_batch||r.blank_returned_at))
 }catch(e){if(request===draftRequest)draftError.value=e.message}
 finally{if(request===draftRequest)draftLoading.value=false}
}
function startDraft(source){
 draftRequest++
 pickingDraft.value=false
 draftLoading.value=false
 draftSource.value=source
}
function pickDraft(){
 draftQuery.value=q.value
 matches.value=[]
 pickingDraft.value=true
 findSource()
}
import FormDialog from './FormDialog.vue'
import SearchSelect from './SearchSelect.vue'
import ModalDialog from './ModalDialog.vue'
import FileDropzone from './FileDropzone.vue'
import {api} from './api'

const props=defineProps({permissions:{type:Array,default:()=>[]},destination:{type:Object,default:null}})
const emit=defineEmits(['navigate'])
const setMobileTopbarAction=inject('setMobileTopbarAction',null)
const can=p=>props.permissions.includes(p)
const canReadPool=computed(()=>can('contract:read')||can('project:read'))
const canWritePool=computed(()=>can('contract:write')||can('project:write'))
const poolOpen=ref(false)
function onOccupied({number}){
 notice.value='已登记线下占号：'+number
 return load()
}
const serviceCategories=[{id:'maintenance',name:'维护保养',prefix:'ZJWB'},{id:'fire_inspection',name:'消防检测',prefix:'ZJJC'},{id:'fire_assessment',name:'消防评定',prefix:'ZJPD'},{id:'fire_evaluation',name:'消防评估',prefix:'ZJPG'},{id:'other',name:'其他服务',prefix:'ZJFW'}]
const categories=[{id:'all',name:'全部合同'},...serviceCategories]
const initialType=serviceCategories.some(x=>x.id===props.destination?.serviceType)?props.destination.serviceType:'all'
const activeType=ref(initialType),q=ref(''),customers=ref([]),partners=ref([])
const attachmentFilter=ref('')
const attachmentOptions=[
 {value:'',label:'全部状态'},
 {value:'missing',label:'缺附件'},
 {value:'present',label:'已有附件'},
 {value:'pending_blank',label:'待寄回'},
 {value:'cancelled',label:'已注销'}
]
const initialAttachment=new URLSearchParams(location.hash.split('?')[1]||'').get('attachment')
if(attachmentOptions.some(option=>option.value===initialAttachment))attachmentFilter.value=initialAttachment
function attachmentState(row){
 if(row.cancelled_at)return 'cancelled'
 if(row.blank_batch&&!row.blank_returned_at)return 'pending_blank'
 return Number(row.file_count)?'present':'missing'
}
function attachmentLabel(row){
 const state=attachmentState(row)
 return state==='present'?row.file_count+' 份':attachmentOptions.find(option=>option.value===state).label
}
function clearFilters(){
 q.value=''
 attachmentFilter.value=''
 if(activeType.value==='all')load(true)
 else activeType.value='all'
}
const numberModalOpen=ref(false),moreCreate=ref(null)
function closeMore(event){
 const menu=moreCreate.value
 if(!menu?.open)return
 if(event.type==='keydown'){
  if(event.key!=='Escape')return
  menu.querySelector('summary').focus()
 }else if(menu.contains(event.target)&&!event.target.closest('button'))return
 menu.open=false
}
const busy=ref(false),error=ref(''),notice=ref('')
const {rememberRow,focusResult,rows,total:totalRows,page,pageSize,loading,listError,filtered,hasLoaded,load,turn,resize,retry}=useDirectoryPage('/business/contracts',()=>({q:q.value,attachment:attachmentFilter.value,serviceType:activeType.value==='all'?'':activeType.value}),{q,attachment:attachmentFilter,serviceType:activeType})
if(!activeType.value)activeType.value='all'
const selected=ref(null),origin=ref(null),createOpen=ref(false),editOpen=ref(false)
let disposed=false
const copiedNo=ref('')
let copiedTimer=null
async function copyContractNo(no){
 if(!no)return
 try{
  if(navigator.clipboard?.writeText)await navigator.clipboard.writeText(no)
  else{
   const ta=document.createElement('textarea');ta.value=no;ta.setAttribute('readonly','');ta.style.position='fixed';ta.style.opacity='0'
   document.body.appendChild(ta);ta.select();document.execCommand('copy');document.body.removeChild(ta)
  }
  copiedNo.value=no;notice.value='已复制合同编号：'+no
  if(copiedTimer)clearTimeout(copiedTimer)
  copiedTimer=setTimeout(()=>{if(copiedNo.value===no)copiedNo.value=''},2000)
 }catch{error.value='复制失败，请手动复制合同编号：'+no}
}
async function editFromRow(row,event){
 const opened=await show(row.id,event)
 if(opened&&selected.value?.id===row.id&&can('contract:write'))beginEdit()
}
const editForm=ref({title:'',externalContractNo:'',customerId:'',amount:'0'})
const category=computed(()=>categories.find(x=>x.id===activeType.value)||categories[0])
const projectStatuses={planned:'计划中',in_progress:'进行中',paused:'暂停',completed:'已完成',cancelled:'已取消'}
const serviceNames={maintenance:'维护保养',fire_inspection:'消防检测',fire_assessment:'消防评定',fire_evaluation:'消防评估',other:'其他服务'}
const serviceLabels=row=>String(row.service_types||row.service_type||'').split(',').filter(Boolean).map(x=>serviceNames[x]||x)
const money=v=>'¥'+Number(v||0).toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2})
const date=v=>v?String(v).slice(0,10):'—'
const auxError=ref('')
async function loadAux(){
 auxError.value=''
 const [c,p]=await Promise.all([
  can('customer:read')?api('/business/customers'):Promise.resolve([]),
  can('partner:read')?api('/business/project-partners'):Promise.resolve([])
 ])
 customers.value=c;partners.value=p
}
let detailSeq=0
async function show(id,event){
 if(event)notice.value=''
 rememberRow(id)
 const mine=++detailSeq
 origin.value=event?.currentTarget?.getBoundingClientRect?.()||null
 try{
  error.value=''
  const record=await api('/business/contracts/'+id)
  if(mine!==detailSeq||disposed||String(record.id)!==String(id))return false
  selected.value=record
  if(activeType.value!=='all'&&!record.serviceTypes?.includes(activeType.value))activeType.value='all'
  return true
 }catch(e){if(mine===detailSeq&&!disposed)error.value=e.message;return false}
}
const removalError=ref('')
watch(selected,()=>{removalError.value=''})
async function removeRecord(project=null){
 const contract=selected.value
 if(!contract||busy.value)return
 const permanent=!project&&!!contract.cancelled_at
 const label=contract.contract_no+' · '+contract.title
 const message=project
  ? '确认永久删除项目「'+projectServices(project).map(n=>n.project_no).join(' / ')+' · '+project.name+'」？\n项目成员、里程碑、问题、进度和日志将一并删除，项目编号将释放。合同仍会保留。'
  : permanent
   ? '确认永久删除已注销合同「'+label+'」？\n合同资料、变更记录、中间人及附件关联将删除，编号可重新分配。此操作无法撤销。'+(contract.blank_batch?'\n请确认已收回或销毁对应纸质合同。':'')
   : '确认注销合同「'+label+'」？\n注销后不可编辑、补录或重新打印。合同记录和编号将保留，直至再次确认永久删除。'
 if(!window.confirm(message))return
 removalError.value=''
 notice.value=''
 busy.value=true
 try{
  const suffix=project?'/owned-projects/'+project.id:permanent?'':'/cancel'
  await api('/business/contracts/'+contract.id+suffix,{method:project||permanent?'DELETE':'POST'})
  selected.value=null
  await load()
  if(!permanent)await show(contract.id);else focusResult(null)
  notice.value=project?'已删除项目 '+project.project_no:permanent?'已删除合同并释放编号 '+contract.contract_no:'已注销合同，编号仍保留'
 }catch(e){removalError.value=e.message}
 finally{busy.value=false}
}
function onCustomerCreated(customer){
 customers.value=[customer,...customers.value.filter(c=>c.id!==customer.id)]
}
function onPartnerCreated(partner){
 partners.value=[partner,...partners.value.filter(p=>p.id!==partner.id)]
}
async function onContractCreated({contract,existingCount,createdCount,awaitingCustomer}){
 createOpen.value=false
 await load()
 await show(contract.id)
 notice.value='合同已创建，关联已有项目 '+existingCount+' 个，新建项目 '+createdCount+' 个'+(awaitingCustomer?'，甲方待确认':'')
}
async function onAttachmentsUpdated(){
 const id=selected.value?.id
 await Promise.all([load(),id&&show(id)])
}
async function onNumberChanged({message,newContractNo}){
 numberModalOpen.value=false
 await onAttachmentsUpdated()
 notice.value=message+'，当前编号为 '+newContractNo
}
async function createEditCustomer(name,choose){
 if(!name||busy.value||!can('customer:write'))return
 busy.value=true
 error.value=''
 try{
  if(name.length>240)throw new Error('甲方名称不能超过 240 个字符')
  // 初始列表只加载最近 500 条，创建前再核对同名甲方。
  const matches=await api('/business/customers?q='+encodeURIComponent(name))
  const same=matches.filter(c=>c.name.trim().toLowerCase()===name.toLowerCase())
  let customer=same.find(c=>c.status==='active')
  if(!customer&&same.length)throw new Error('同名甲方已停用，请先在甲方管理中启用')
  if(!customer)customer=await api('/business/customers',{method:'POST',body:JSON.stringify({name})})
  onCustomerCreated(customer)
  choose(customer)
 }catch(e){error.value=e.message}
 finally{busy.value=false}
}
function beginEdit(){
 if(!selected.value||selected.value.cancelled_at)return
 editFiles.value=[]
 error.value='';editForm.value={
  title:pendingBlank.value?'':selected.value.title||'',externalContractNo:selected.value.external_contract_no||'',customerId:selected.value.customer_id==null?'':String(selected.value.customer_id),
  amount:String(selected.value.amount??'0')
 }
 editOpen.value=true
}
function closeEdit(){if(!busy.value)editOpen.value=false}
async function ensureProjects(){
 if(!selected.value||busy.value)return
 busy.value=true;error.value=''
 try{
  const result=await api('/business/contracts/'+selected.value.id+'/ensure-projects',{method:'POST'})
  await load();await show(selected.value.id)
  notice.value='已检查合同项目关联，当前已关联 '+(result.projectCount||0)+' 个项目'
 }catch(e){error.value=e.message}finally{busy.value=false}
}
async function saveEdit(){
 if(!selected.value||busy.value)return
 busy.value=true;error.value=''
 try{
  const body={...editForm.value,customerId:editForm.value.customerId||null}
  if(pendingBlank.value){
   if(!body.customerId)throw new Error('寄回登记请选择甲方')
   body.returnBlank=true
  }
  body.fileIds=[]
  for(const file of editFiles.value){
   const fd=new FormData()
   fd.append('file',file)
   body.fileIds.push((await api('/files',{method:'POST',body:fd})).id)
  }
  if(body.externalContractNo==='')body.externalContractNo=null
  await api('/business/contracts/'+selected.value.id,{method:'PUT',body:JSON.stringify(body)})
  editOpen.value=false
  await load();await show(selected.value.id)
  notice.value='合同资料已更新'
 }catch(e){error.value=e.message}finally{busy.value=false}
}
function openProject(project){emit('navigate','business','projects',project.id,project.service_type)}
watch(activeType,()=>{q.value='';if(selected.value&&activeType.value!=='all'&&!selected.value.serviceTypes?.includes(activeType.value))selected.value=null;load(true)})
watch(()=>can('contract:write'),allowed=>{
 setMobileTopbarAction?.(allowed?{label:'＋ 新建',onClick:()=>{createOpen.value=true}}:null)
},{immediate:true})
onMounted(()=>{
 document.addEventListener('click',closeMore,true)
 document.addEventListener('keydown',closeMore)
})
onBeforeUnmount(()=>{
 disposed=true
 if(copiedTimer)clearTimeout(copiedTimer)
 setMobileTopbarAction?.(null)
 document.removeEventListener('click',closeMore,true)
 document.removeEventListener('keydown',closeMore)
})
onMounted(async()=>{
 void loadAux().catch(e=>{if(!disposed)auxError.value=e.message})
 await load()
 if(!disposed&&!detailSeq&&props.destination?.id)await show(props.destination.id)
})
</script>
<template>
<DirectoryShell class="contract-directory" :title="category.name==='全部合同'?'全部合同':category.name+'合同'" :total="hasLoaded&&!loading&&!listError?totalRows:null">
 <template #search>
  <input v-model="q" aria-label="搜索合同" placeholder="搜索合同名称、编号或甲方" @keyup.enter="load(true)">
  <button type="button" class="secondary-button" :disabled="loading" @click="load(true)">搜索</button>
 </template>
 <template #create v-if="can('contract:write')"><button type="button" class="primary-button" @click="createOpen=true">＋ 新建合同</button></template>
 <template #filters>
  <div class="contract-filters">
   <div class="contract-category-tabs" role="tablist" aria-label="合同服务类别">
   <button v-for="t in categories" :key="t.id" type="button" role="tab" :aria-selected="activeType===t.id" :class="{active:activeType===t.id}" @click="activeType=t.id">{{t.name}}</button>
   </div>
   <div class="contract-category-tabs attachment-tabs" role="group" aria-label="附件状态">
    <button v-for="option in attachmentOptions" :key="option.value" type="button"
     :aria-pressed="attachmentFilter===option.value" :class="{active:attachmentFilter===option.value}"
     @click="attachmentFilter=option.value;load(true)">{{option.label}}</button>
   </div>
  </div>
 </template>
 <template #secondary>
  <details class="archive-more archive-overflow-mobile"><summary aria-label="更多合同操作">更多</summary><div class="archive-more-menu">
   <button v-if="canReadPool" type="button" class="secondary-button pool-action" @click="$event.currentTarget.closest('details').open=false;poolOpen=true">编号池状态与占号</button>
   <button type="button" class="secondary-button" :disabled="loading" @click="retry">刷新</button>
   <button v-if="filtered" type="button" class="secondary-button" @click="clearFilters">清除筛选</button>
   <button v-if="can('contract:write')&&can('partner:read')" type="button" class="secondary-button" @click="blankOpen=true">批量空白维保合同</button>
   <button v-if="can('contract:write')" type="button" class="secondary-button quick-draft" @click="pickDraft">快速生成合同</button>
  </div></details>
  <div class="archive-overflow-desktop">
   <button v-if="canReadPool" type="button" class="secondary-button" @click="poolOpen=true">编号池状态与占号</button>
   <button type="button" class="secondary-button" :disabled="loading" @click="retry">刷新</button>
   <button v-if="filtered" type="button" class="secondary-button" @click="clearFilters">清除筛选</button>
   <details v-if="can('contract:write')" ref="moreCreate" class="contract-more-create archive-more">
    <summary>更多新建</summary>
    <div class="archive-more-menu">
     <button v-if="can('partner:read')" type="button" class="secondary-button" @click="blankOpen=true">批量空白维保合同</button>
     <button type="button" class="secondary-button" @click="pickDraft">快速生成合同</button>
    </div>
   </details>
  </div>
 </template>
 <p v-if="error&&!createOpen&&!editOpen" class="message error" role="alert">{{error}}</p>
 <p v-if="notice&&!selected" class="message success" role="status">{{notice}}</p>
 <p v-if="auxError" role="status" class="muted">关联候选加载失败，不影响合同列表。<button type="button" @click="loadAux().catch(e=>auxError=e.message)">重试候选</button></p>
 <div class="contract-table-panel">
  <div class="table-wrap m-desktop-only"><table class="contract-table">
   <colgroup>
    <col class="col-no">
    <col class="col-ext">
    <col class="col-title">
    <col class="col-customer">
    <col class="col-service">
    <col class="col-money">
    <col class="col-partner">
    <col class="col-projects">
    <col class="col-files">
    <col class="col-action">
   </colgroup>
   <thead><tr><th>系统编号</th><th>其他编号</th><th>合同名称</th><th>甲方</th><th>消防服务类型</th><th class="num-col">合同金额</th><th>中间人</th><th>关联项目</th><th class="num-col">附件</th><th class="contract-col-action">操作</th></tr></thead>
   <tbody><tr v-for="r in rows" :key="r.id" :class="{'archive-record-selected':selected?.id===r.id}">
    <td class="contract-number">
     <button type="button" class="copy-number" :title="'复制 '+r.contract_no" :class="{copied:copiedNo===r.contract_no}" @click="copyContractNo(r.contract_no)">
      {{r.contract_no}} <small>{{copiedNo===r.contract_no?'已复制':'复制'}}</small>
     </button>
    </td>
    <td class="contract-ellipsis" :title="r.external_contract_no||''">{{r.external_contract_no||'—'}}</td>
    <td class="contract-title-cell" :title="r.title"><button type="button" class="contract-title-text archive-name" :data-route-row="r.id" :title="r.title" @click="show(r.id,$event)">{{r.title}}</button><span v-if="r.cancelled_at" class="cancelled-tag">已注销</span></td>
    <td class="contract-ellipsis" :title="r.customer_name||''"><span v-if="r.customer_name">{{r.customer_name}}</span><span v-else class="contract-pending-tag">待确认</span></td>
    <td><div class="contract-service-tags"><span v-for="name in serviceLabels(r)" :key="name" class="contract-service-tag">{{name}}</span></div></td>
    <td class="contract-money num-col">{{money(r.amount)}}</td>
    <td class="contract-ellipsis" :title="r.intermediary_names||'公司自主签订'">{{r.intermediary_names||'公司自主签订'}}</td>
    <td><span v-if="Number(r.project_count)>0" :title="r.project_nos||undefined">{{r.project_count}} 个</span><span v-else class="muted">未关联</span></td>
    <td class="num-col"><span class="attachment-status" :class="attachmentState(r)">{{attachmentLabel(r)}}</span></td>
    <td class="contract-col-action"><button type="button" class="secondary-button contract-row-btn" :data-route-row="r.id" @click="show(r.id,$event)">查看详情</button></td>
   </tr></tbody>
  </table>
  <DirectoryEmpty v-if="!rows.length" :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="合同" @retry="retry" @clear="clearFilters"/>
  </div>
  <div class="m-only">
   <div v-if="rows.length" class="m-card-list">
    <article v-for="r in rows" :key="'m-'+r.id" class="m-card archive-card-record">
     <div class="m-card-head">
      <h4 class="m-card-title"><button type="button" class="archive-card-name" :data-route-row="r.id" :title="r.title" @click="show(r.id,$event)">{{r.title}}</button> <span v-if="r.cancelled_at" class="cancelled-tag">已注销</span></h4>
      <span v-if="r.customer_name" class="contract-service-tag">{{serviceLabels(r)[0]||'合同'}}</span>
      <span v-else class="contract-pending-tag">甲方待确认</span>
     </div>
     <div class="m-card-subrow">
      <button type="button" class="m-card-code" :class="{copied:copiedNo===r.contract_no}" @click="copyContractNo(r.contract_no)">
       <span>{{r.contract_no}}</span>
       <small>{{copiedNo===r.contract_no?'已复制':'复制'}}</small>
      </button>
      <span v-if="r.external_contract_no" class="muted">原号：{{r.external_contract_no}}</span>
     </div>
     <div class="archive-summary"><span>甲方：{{r.customer_name||'待确认'}}</span><strong>{{money(r.amount)}}</strong></div>
     <div class="archive-card-data"><span>服务：{{serviceLabels(r).join('、')||'—'}}</span><span>中间人：{{r.intermediary_names||'自主签订'}}</span><span>关联项目：{{Number(r.project_count)>0?r.project_count+' 个':'未关联'}}</span><span>附件：<span class="attachment-status" :class="attachmentState(r)">{{attachmentLabel(r)}}</span></span></div>
     <div class="m-card-actions">
      <button v-if="!r.cancelled_at&&can('contract:write')" type="button" class="secondary-button" @click="editFromRow(r,$event)">编辑</button>
      <button type="button" class="m-btn-primary" :data-route-row="r.id" @click="show(r.id,$event)">查看详情</button>
     </div>
    </article>
   </div>
   <DirectoryEmpty v-else :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="合同" @retry="retry" @clear="clearFilters"/>
  </div>
  <TablePager :page="page" :page-size="pageSize" :total="totalRows" @update:page="turn" @update:page-size="resize" label="合同列表分页"/>
 </div>
</DirectoryShell>
<ContractCreateDialog v-if="createOpen" :permissions="permissions" :initial-service-type="activeType==='all'?'maintenance':activeType"
 :customers="customers" :partners="partners" @close="createOpen=false" @created="onContractCreated"
 @customer-created="onCustomerCreated" @partner-created="onPartnerCreated"/>
<NumberPoolStatusModal v-if="canReadPool" :open="poolOpen" :can-write="canWritePool" @close="poolOpen=false" @occupied="onOccupied"/>
<ContractNumberModal v-if="numberModalOpen && selected" :contract="selected" :can-write="can('contract:write')"
 @close="numberModalOpen=false" @changed="onNumberChanged"/>
<DirectoryDetail v-if="selected" :title="selected.contract_no+' · 合同详情'" :origin="origin" :busy="busy" @close="detailSeq++;selected=null;numberModalOpen=false">
 <div class="contract-detail">
  <p v-if="notice" class="message success" role="status">{{notice}}</p>
  <p v-if="selected.cancelled_at" class="cancelled-tag">已注销 · {{date(selected.cancelled_at)}} · 编号保留至永久删除</p>
  <div v-else-if="selected.blank_batch">
   <p>{{pendingBlank?'待寄回':'已寄回 · '+date(selected.blank_returned_at)}} · 项目负责人 {{selected.blank_manager}}（{{selected.blank_manager_certificate}}） · 技术负责人 {{selected.blank_technical}}（{{selected.blank_technical_certificate}}）</p>
   <button v-if="pendingBlank&&can('contract:write')&&can('partner:read')" class="secondary-button" :disabled="busy" @click="reprint">下载同批待寄回 Word</button>
  </div>
  <div class="contract-detail-head"><div><h3>{{selected.title}}</h3><p>{{(selected.serviceTypes||[]).map(x=>serviceNames[x]||x).join('、')}} · {{selected.customer_name||'甲方待确认'}}</p></div><button v-if="!selected.cancelled_at&&can('contract:write')" type="button" class="secondary-button" @click="beginEdit">{{pendingBlank?'寄回登记':'编辑合同'}}</button></div>
  <p v-if="!selected.cancelled_at&&!pendingBlank&&!selected.customer_id" class="muted">甲方待确认：对应项目已经自动创建；补充甲方后，项目甲方会同步更新。</p>
  <dl class="contract-fields">
   <div><dt>系统合同编号</dt><dd class="number-actions">
    {{selected.contract_no}}
    <button type="button" class="copy-number" @click="copyContractNo(selected.contract_no)">{{copiedNo===selected.contract_no?'已复制':'复制'}}</button>
    <button v-if="!selected.cancelled_at&&can('contract:write')" type="button" class="secondary-button" :disabled="busy" @click="numberModalOpen=true">调整编号</button>
   </dd></div>
   <div><dt>其他编号</dt><dd>{{selected.external_contract_no||'—'}}</dd></div>
   <div><dt>甲方</dt><dd><span v-if="selected.customer_name">{{selected.customer_name}}</span><span v-else class="contract-pending-tag">待确认</span></dd></div><div><dt>中间人</dt><dd>{{selected.partners?.length?selected.partners.map(p=>p.name).join('、'):'公司自主签订'}}</dd></div>
   <div><dt>消防服务类型</dt><dd><div class="contract-service-tags"><span v-for="type in selected.serviceTypes||[]" :key="type" class="contract-service-tag">{{serviceNames[type]||type}}</span></div></dd></div><div><dt>合同金额</dt><dd>{{money(selected.amount)}}</dd></div>
  </dl>
  <ContractAttachmentsPanel :contract="selected" :can-read="can('file:read')" :can-upload="can('file:upload')"
   :can-write="can('contract:write')" @updated="onAttachmentsUpdated"/>
  <section class="contract-detail-section"><div class="contract-detail-section-head"><h4>关联合同项目</h4><span>{{selected.projects?.length||0}} 个</span></div>
   <div v-if="selected.projects?.length" class="contract-project-list">
    <div v-for="p in selected.projects" :key="p.id" class="linked-project">
     <button type="button" class="contract-project-row" @click="openProject(p)"><b>{{projectServices(p).map(n=>n.project_no).join(' / ')}}</b><span>{{p.name}}</span><small>{{projectStatuses[p.status]||'状态未知'}}</small></button>
     <button v-if="can('contract:write')&&can('project:write')" class="secondary-button removal-btn" :disabled="busy" @click="removeRecord(p)">删除项目</button>
    </div>
   </div><p v-else class="muted">暂无关联项目。</p>
  </section>
  <div v-if="!selected.cancelled_at" class="contract-detail-actions">
   <button v-if="can('contract:write')&&!pendingBlank&&selected.serviceTypes?.some(t=>!selected.projects?.some(p=>String(p.service_types||p.service_type||'').split(',').includes(t)))" type="button" class="secondary-button" @click="ensureProjects">检查并补建项目</button>
   <button v-if="can('contract:write')" type="button" class="secondary-button" @click="emit('navigate','partner-maintenance','links',selected.id)">管理中间人分成与关联</button>
  </div>
  <section v-if="can('contract:write')" class="removal-section">
   <p v-if="removalError" role="alert" class="message error">{{removalError}}</p>
   <p class="muted" v-if="selected.projects?.length">请先删除关联项目，再注销合同。{{can('project:write')?'':'删除项目需要项目管理权限。'}}</p>
   <p class="muted" v-else>{{selected.cancelled_at?'永久删除后，合同编号可重新分配。':'注销后保留编号，永久删除需再次确认。'}}</p>
   <button type="button" class="secondary-button removal-btn" :disabled="busy||!!selected.projects?.length" @click="removeRecord()">{{selected.cancelled_at?'永久删除合同':'注销合同'}}</button>
  </section>
 </div>
</DirectoryDetail>
<ModalDialog v-if="pickingDraft" title="快速生成维保合同" @close="startDraft(null)">
 <section class="draft-picker">
  <button class="primary-button" type="button" @click="startDraft({serviceTypes:['maintenance'],title:'',contract_no:'',amount:''})">填写空白草稿</button>
  <b>或从已有维保合同带入资料</b>
  <form @submit.prevent="findSource()">
   <input v-model.trim="draftQuery" aria-label="搜索维保合同" placeholder="合同名称、编号或甲方">
   <button class="secondary-button">搜索</button>
  </form>
  <p v-if="draftError" role="alert">{{draftError}}</p>
  <p v-else-if="draftLoading">正在加载…</p>
  <p v-else-if="!matches.length">未找到匹配的维保合同</p>
  <div v-else class="draft-results">
   <button v-for="r in matches" :key="r.id" type="button" @click="findSource(r.id)">
    <b>{{r.title}}</b><small>{{r.contract_no}} · {{r.customer_name||'甲方待确认'}}</small>
   </button>
  </div>
 </section>
</ModalDialog>
<BlankMaintenance v-if="blankOpen" :partners="partners" @created="refreshBlanks" @close="blankOpen=false"/>
<MaintenanceDraft v-if="draftSource" :contract="draftSource" @close="draftSource=null"/>
<FormDialog :draft="[editForm,editFiles]" v-if="editOpen" :title="pendingBlank?'寄回登记 · '+selected.contract_no:'编辑合同资料'"  :steps="['合同信息','合同金额']" :busy="busy" :error="error" @clear-error="error=''" save-label="保存修改" auto-open @close="closeEdit">
 <template #default="{step,finish}"><form @submit.prevent="finish(saveEdit)">
  <div v-show="step===0" class="wizard-fields" data-wizard-step="0">
   <label>系统合同编号<input :value="selected?.contract_no||''" disabled></label>
   <label>其他编号（选填）<input v-model.trim="editForm.externalContractNo" maxlength="160"></label>
   <label class="wide">合同名称<input v-model.trim="editForm.title" required maxlength="240"></label>
   <div class="wide">
    <label>甲方</label>
    <SearchSelect v-model="editForm.customerId" :remote="can('customer:read')?customerCandidates:undefined" :options="customers" :maxlength="240" placeholder="输入甲方名称搜索…" empty-label="暂不指定甲方" aria-label="搜索并选择甲方">
     <template #no-results="{query,choose}">
      没有匹配的结果<template v-if="query&&can('customer:write')&&can('customer:read')">，是否直接<button type="button" class="create-edit-customer" :disabled="busy" @mousedown.prevent @click="createEditCustomer(query,choose)">{{busy?'处理中…':'新建'}}</button></template>
     </template>
    </SearchSelect>
   </div>
  </div>
  <div v-show="step===1" class="wizard-fields" data-wizard-step="1">
   <label>合同金额<input v-model="editForm.amount" type="number" min="0" step="0.01" required></label>
   <label>消防服务类型<input :value="(selected?.serviceTypes||[]).map(x=>serviceNames[x]||x).join('、')" disabled></label>
   <FileDropzone camera v-if="can('file:upload')" class="wide" label="追加签署附件" :model-value="editFiles" :multiple="true" :max-files="10" accept=".pdf,.doc,.docx,.jpg,.jpeg,.png" hint="最多10个文件；单文件默认25 MB，DOCX最大100 MB" :max-bytes="25*1024*1024" :file-limit="file=>file.name.toLowerCase().endsWith('.docx')?100*1024*1024:25*1024*1024" :disabled="busy" @update:model-value="editFiles=$event"/>
   <button type="submit" class="primary-button" :disabled="busy">保存合同资料</button>
  </div>
 </form></template>
</FormDialog>
</template>
<style scoped>
.archive-overflow-mobile .pool-action{min-height:44px}
.message.success{font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.contract-filters{display:grid;grid-template-columns:minmax(0,1fr);gap:4px;min-width:0;max-width:100%}
.contract-category-tabs.attachment-tabs button{padding:6px 10px;border-radius:999px;border:1px solid var(--erp-border)}
.contract-category-tabs.attachment-tabs button.active{border-color:var(--erp-accent)}
.attachment-status,.number-actions,.copy-number{font-variant-numeric:tabular-nums}
.attachment-status.missing,.attachment-status.pending_blank{display:inline-block;padding:3px 7px;border-radius:7px;font-weight:700}
.attachment-status.missing{background:var(--erp-warning-soft);color:var(--erp-warning)}
.attachment-status.pending_blank,.copy-number:hover{background:var(--erp-accent-soft);color:var(--erp-accent)}
.attachment-status.cancelled{color:var(--erp-danger)}
.number-actions{display:flex;align-items:center;gap:6px;flex-wrap:wrap}
.copy-number{border:0;background:transparent;padding:6px 3px;border-radius:6px;color:var(--erp-accent);font:inherit;font-variant-numeric:tabular-nums;cursor:pointer;overflow-wrap:anywhere;max-width:100%}
.copy-number.copied{color:var(--erp-success);background:var(--erp-success-soft)}
.contract-detail,.archive-card-data,.m-card-subrow{overflow-wrap:anywhere;min-width:0}
@media(max-width:767.98px){
 .copy-number,.number-actions button,.m-card-code,.archive-more-menu button{min-height:44px}
 .contract-fields{grid-template-columns:minmax(0,1fr)}
 .linked-project{grid-template-columns:minmax(0,1fr)}
 .linked-project .contract-project-row{flex-wrap:wrap}
 .linked-project .contract-project-row b{white-space:normal}
}
.create-edit-customer{border:0;background:transparent;color:var(--erp-accent);font:inherit;font-weight:700;cursor:pointer;padding:4px 2px;text-decoration:underline;text-underline-offset:3px}
.create-edit-customer:disabled{cursor:wait}
.linked-project{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px;align-items:center}
.cancelled-tag,.secondary-button.removal-btn{color:var(--erp-danger)}
.cancelled-tag{font-size:13px;font-weight:600}
.removal-section{margin-top:18px;padding-top:14px;border-top:1px solid var(--erp-border);display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:10px}
.removal-section p{margin:0;font-size:13px}
.removal-section [role=alert]{width:100%}
.secondary-button.removal-btn{white-space:nowrap}
.secondary-button.removal-btn:disabled{opacity:.5;cursor:not-allowed}
.draft-picker{display:grid;gap:14px;padding:20px;grid-template-columns:minmax(0,1fr)}
.draft-picker form{display:flex;gap:8px}
.draft-picker input{min-width:0;flex:1;border:1px solid var(--erp-border);border-radius:8px;padding:10px}
.draft-results{max-height:42dvh;overflow:auto}
.draft-results button{display:grid;gap:6px;padding:12px;width:100%;border:0;border-bottom:1px solid var(--erp-border);background:transparent;color:inherit;text-align:left;cursor:pointer;overflow-wrap:anywhere}
.draft-results button:hover{background:var(--erp-accent-soft)}
.quick-draft{grid-column:1/-1;white-space:nowrap}
.contract-directory{display:grid;gap:18px;min-width:0}
.contract-pending-tag{display:inline-flex;align-items:center;border-radius:7px;padding:3px 8px;background:var(--erp-warning-soft);color:var(--erp-warning);font-size:11px;font-weight:650}
.contract-service-tags{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.contract-service-tag{display:inline-flex;align-items:center;border-radius:7px;padding:4px 8px;background:var(--erp-accent-soft);color:var(--erp-accent);font-size:11px;font-weight:650}
.contract-top{display:flex;align-items:center;justify-content:space-between;gap:16px;flex-wrap:wrap}
.contract-category-tabs{display:flex;align-items:center;gap:7px;flex-wrap:wrap}
.contract-category-tabs button{border:1px solid transparent;border-radius:11px;background:transparent;color:var(--erp-muted);font-size:13px;font-weight:650;padding:10px 17px;cursor:pointer;transition:background .16s,color .16s,border-color .16s}
.contract-category-tabs button:hover{background:var(--erp-subtle);color:var(--erp-text)}
.contract-category-tabs button.active{background:var(--erp-accent-soft);color:var(--erp-accent);border-color:color-mix(in srgb,var(--erp-accent) 22%,transparent)}
.contract-tools{display:flex;align-items:center;gap:9px;flex-wrap:wrap;margin-left:auto}
.contract-tools input{min-width:240px;border:1px solid var(--erp-border);border-radius:10px;background:var(--erp-surface);color:var(--erp-text);padding:10px 12px;font-size:13px}
.contract-table-panel{padding:0;display:grid;gap:12px;align-content:start;min-width:0}
.contract-table-heading{display:flex;justify-content:space-between;align-items:center;gap:12px}
.contract-table-title{display:flex;align-items:center;gap:10px;min-width:0}
.contract-table-heading h3{font-size:17px;margin:0}
.contract-count-badge{display:inline-flex;align-items:center;padding:2px 9px;border-radius:999px;background:var(--erp-subtle);color:var(--erp-muted);font-size:12px;font-weight:600;font-variant-numeric:tabular-nums;white-space:nowrap}
.table-wrap{width:100%;max-width:100%;overflow-x:auto;-webkit-overflow-scrolling:touch}
.contract-table{width:100%;min-width:1180px;table-layout:fixed;border-collapse:separate;border-spacing:0}
.contract-table col.col-no{width:184px}
.contract-table col.col-ext{width:10%}
.contract-table col.col-customer{width:13%}
.contract-table col.col-service{width:98px}
.contract-table col.col-money{width:130px}
.contract-table col.col-partner{width:104px}
.contract-table col.col-projects{width:78px}
.contract-table col.col-files{width:84px}
.contract-table col.col-action{width:96px}
.contract-table th,.contract-table td{padding:11px 9px;text-align:left;border-bottom:1px solid var(--erp-border);font-size:12px;vertical-align:middle}
.contract-table th{font-size:11px;color:var(--erp-muted);font-weight:650;background:var(--erp-subtle);white-space:nowrap}
.contract-table th.num-col,.contract-table td.num-col{text-align:right;white-space:nowrap}
.contract-table tbody tr:hover{background:var(--erp-subtle)}
.contract-number{font-weight:700;color:var(--erp-accent);font-variant-numeric:tabular-nums;white-space:normal;overflow-wrap:anywhere}
.contract-ellipsis{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.contract-title-cell{font-weight:650;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.contract-title-text{margin-right:6px}
.contract-money{font-variant-numeric:tabular-nums;font-weight:650;white-space:nowrap}
.contract-col-action{position:sticky;right:0;background:var(--erp-surface);text-align:center!important;white-space:nowrap;z-index:1;box-shadow:-6px 0 12px -10px rgba(15,23,42,.22)}
.contract-table th.contract-col-action{background:var(--erp-subtle);z-index:2}
.contract-table tbody tr:hover .contract-col-action{background:var(--erp-subtle)}
.contract-row-btn{padding:6px 10px;font-size:12px;white-space:nowrap}
.contract-detail{padding:20px 26px 26px}
.contract-detail-head{display:flex;justify-content:space-between;align-items:flex-start;gap:14px;margin-bottom:18px}
.contract-detail-head h3{font-size:18px;margin:0 0 5px}.contract-detail-head p{font-size:12px;color:var(--erp-muted);margin:0}
.contract-fields{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px;margin:0 0 24px}
.contract-fields dt{font-size:11px;color:var(--erp-muted);margin-bottom:5px}.contract-fields dd{font-size:13px;margin:0;overflow-wrap:anywhere}
.contract-detail-section{margin-top:22px}.contract-detail-section-head{display:flex;justify-content:space-between;align-items:center;gap:12px;margin-bottom:10px}.contract-detail-section h4{font-size:13px;margin:0}.contract-detail-section-head span{font-size:11px;color:var(--erp-muted)}
.contract-project-list{display:grid;gap:7px}
.contract-project-row{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:10px 12px;border:1px solid var(--erp-border);border-radius:10px;background:var(--erp-surface);min-width:0}
.contract-project-row{text-align:left;color:var(--erp-text);cursor:pointer}.contract-project-row:hover{border-color:var(--erp-accent)}
.contract-project-row b{font-size:12px;color:var(--erp-accent);white-space:nowrap}.contract-project-row span{flex:1;font-size:12px}.contract-project-row small{font-size:10px;color:var(--erp-muted)}
.contract-detail-actions{display:flex;justify-content:flex-end;margin-top:20px}
@media(max-width:900px){.contract-top{align-items:stretch}.contract-tools{width:100%;margin-left:0}.contract-tools input{flex:1;min-width:150px}.contract-table-panel{padding:0}.contract-fields{grid-template-columns:1fr}}
@media(max-width:767.98px){
 .contract-directory{grid-template-columns:minmax(0,1fr);gap:12px;min-width:0;max-width:100%}
 .contract-top{min-width:0;max-width:100%}
 .contract-category-tabs{flex-wrap:nowrap;overflow-x:auto;-webkit-overflow-scrolling:touch;scrollbar-width:none;padding:2px 0;width:100%;min-width:0;max-width:100%}
 .contract-category-tabs::-webkit-scrollbar{display:none}
 .contract-category-tabs button{flex:0 0 auto;white-space:nowrap;min-height:44px;padding:8px 14px;border:1px solid var(--erp-border);background:var(--erp-surface);border-radius:999px}
 .contract-category-tabs button.active{border-color:var(--erp-accent)}
 .contract-tools{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px;min-width:0;max-width:100%}
 .contract-tools input{min-width:0;width:100%;box-sizing:border-box}
 .contract-table-panel{grid-template-columns:minmax(0,1fr);min-height:auto;padding:0;min-width:0;max-width:100%}
 .contract-table-heading{min-width:0}
 .contract-detail{padding:16px}
 .contract-detail-head{flex-direction:column;align-items:stretch}
 .contract-detail-actions{flex-direction:column;gap:8px}
 .contract-detail-actions button{width:100%;justify-content:center}
}
</style>
