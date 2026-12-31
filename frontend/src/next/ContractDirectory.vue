<script setup>
import DirectoryShell from "./directory/DirectoryShell.vue"
import DirectoryDetail from "./directory/DirectoryDetail.vue"
import {activeCustomerCandidates,customerCandidates,partnerCandidates} from './remoteCandidates'
import { projectServices } from './project-services.mjs'
import {useDirectoryPage} from './useDirectoryPage'
import DirectoryEmpty from './DirectoryEmpty.vue'
import { similarProjects, matchSummary } from './project-match.mjs'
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
import SimilarProjectConfirmModal from './SimilarProjectConfirmModal.vue'
import FormDialog from './FormDialog.vue'
import SearchSelect from './SearchSelect.vue'
import ModalDialog from './ModalDialog.vue'
import FileDropzone from './FileDropzone.vue'
import {api,downloadFile,openContractPreview} from './api'

const props=defineProps({permissions:{type:Array,default:()=>[]},destination:{type:Object,default:null}})
const emit=defineEmits(['navigate'])
const setMobileTopbarAction=inject('setMobileTopbarAction',null)
const can=p=>props.permissions.includes(p)
const serviceCategories=[{id:'maintenance',name:'维护保养',prefix:'ZJWB'},{id:'fire_inspection',name:'消防检测',prefix:'ZJJC'},{id:'fire_assessment',name:'消防评定',prefix:'ZJPD'},{id:'fire_evaluation',name:'消防评估',prefix:'ZJPG'},{id:'other',name:'其他服务',prefix:'ZJFW'}]
const categories=[{id:'all',name:'全部合同'},...serviceCategories]
const initialType=serviceCategories.some(x=>x.id===props.destination?.serviceType)?props.destination.serviceType:'all'
const activeType=ref(initialType),q=ref(''),customers=ref([]),partners=ref([]),projects=ref([])
const selectedServiceTypes=ref(['maintenance']),changingServiceSelection=ref(false)
const busy=ref(false),error=ref(''),notice=ref('')
const {rememberRow,focusResult,rows,total:totalRows,page,pageSize,loading,listError,filtered,hasLoaded,load,turn,resize,retry}=useDirectoryPage('/business/contracts',()=>({q:q.value,serviceType:activeType.value==='all'?'':activeType.value}),{q,serviceType:activeType})
if(!activeType.value)activeType.value='all'
const selected=ref(null),origin=ref(null),createOpen=ref(false),editOpen=ref(false)
const files=ref([]),uploadedFileIds=ref([])
const numberReservation=ref(null),reservingNumber=ref(false),numberExpired=ref(false),renewedNumber=ref('')
const customerCreateOpen=ref(false),partnerCreateOpen=ref(false),creatingRelated=ref(false)
const relatedError=ref('')
const newCustomer=ref({name:'',creditCode:'',customerType:'enterprise',phone:'',address:''})
const newPartner=ref({name:'',contact:'',region:''})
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
const blank=()=>({title:'',externalContractNo:'',customerId:'',partnerId:'',amount:'0',links:{}})
const form=ref(blank())
const editForm=ref({title:'',externalContractNo:'',customerId:'',amount:'0'})
const category=computed(()=>categories.find(x=>x.id===activeType.value)||categories[0])
const generatedHint=computed(()=>numberReservation.value?.number||'')
const contractNumberType=computed(()=>selectedServiceTypes.value.length>1?'comprehensive':selectedServiceTypes.value[0]||'maintenance')
const projectStatuses={planned:'计划中',in_progress:'进行中',paused:'暂停',completed:'已完成',cancelled:'已取消'}
const reviewGroups=ref([])
const choices=computed(()=>selectedServiceTypes.value.map(type=>{
 const eligible=projects.value.filter(p=>projectServices(p).some(s=>s.service_type===type) && projectServices(p).every(s=>selectedServiceTypes.value.includes(s.service_type)) && (type==='maintenance'
   ? form.value.customerId && String(p.customer_id)===String(form.value.customerId)
   : !p.linked && (!p.customer_id || !form.value.customerId || String(p.customer_id)===String(form.value.customerId))))
 const pool=type==='maintenance'&&!form.value.customerId ? projects.value : eligible
 const similar=similarProjects(form.value.title,pool,type)
 return {type,eligible,similar}
}))
function chooseProject(type,id){
 const project=projects.value.find(p=>String(p.id)===id)
 if(project?.customer_id && !form.value.customerId)form.value.customerId=String(project.customer_id)
 const old=form.value.links[type]
 if(old&&old!==id)for(const t of Object.keys(form.value.links))if(form.value.links[t]===old)delete form.value.links[t]
 form.value.links[type]=id
 for(const n of projectServices(project))if(selectedServiceTypes.value.includes(n.service_type))form.value.links[n.service_type]=id
}
const serviceNames={maintenance:'维护保养',fire_inspection:'消防检测',fire_assessment:'消防评定',fire_evaluation:'消防评估',other:'其他服务'}
const serviceLabels=row=>String(row.service_types||row.service_type||'').split(',').filter(Boolean).map(x=>serviceNames[x]||x)
const reserveNumber=serviceType=>api('/business/number-reservations',{method:'POST',body:JSON.stringify({serviceType,purpose:'contract'})})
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
async function releaseNumberReservation(reservation=numberReservation.value){
 if(!reservation?.id)return
 try{await api('/business/number-reservations/'+encodeURIComponent(reservation.id),{method:'DELETE'})}catch{}
}
async function beginCreate(){
 if(reservingNumber.value||busy.value||createOpen.value)return
 error.value='';notice.value='';numberExpired.value=false;renewedNumber.value='';form.value=blank();files.value=[];uploadedFileIds.value=[]
 selectedServiceTypes.value=[serviceCategories.some(x=>x.id===activeType.value)?activeType.value:'maintenance']
 reservingNumber.value=true
 try{
  projects.value=can('project:read')?await api('/business/project-candidates'):[]
  const reservation=await reserveNumber(contractNumberType.value);if(disposed){await releaseNumberReservation(reservation);return}numberReservation.value=reservation;createOpen.value=true}
 catch(e){if(!disposed)error.value=e.message}
 finally{reservingNumber.value=false}
}
async function toggleServiceType(type){
 if(changingServiceSelection.value||busy.value||reservingNumber.value)return
 const previous=[...selectedServiceTypes.value],next=previous.includes(type)?previous.filter(x=>x!==type):[...previous,type]
 if(!next.length)return
 const nextNumberType=next.length>1?'comprehensive':next[0]
 if(nextNumberType===numberReservation.value?.serviceType){selectedServiceTypes.value=next;return}
 selectedServiceTypes.value=next
 changingServiceSelection.value=true
 try{const replacement=await reserveNumber(nextNumberType);if(disposed){await releaseNumberReservation(replacement);return}const old=numberReservation.value;numberReservation.value=replacement;numberExpired.value=false;await releaseNumberReservation(old)}
 catch(e){selectedServiceTypes.value=previous;error.value=e.message}
 finally{changingServiceSelection.value=false}
}
async function renewExpiredNumber(){
 if(!numberExpired.value||!createOpen.value||busy.value||reservingNumber.value||changingServiceSelection.value)return
 reservingNumber.value=true
 try{
  const next=await reserveNumber(contractNumberType.value)
  if(disposed){await releaseNumberReservation(next);return}
  numberReservation.value=next;numberExpired.value=false;renewedNumber.value=next.number;error.value=''
 }catch(e){error.value=e.message}finally{reservingNumber.value=false}
}
async function closeCreate(){
 if(busy.value||changingServiceSelection.value||reservingNumber.value)return
 createOpen.value=false
 const reservation=numberReservation.value
 numberReservation.value=null
 form.value=blank();files.value=[];uploadedFileIds.value=[]
 await releaseNumberReservation(reservation)
}
function updateFiles(next){files.value=next;uploadedFileIds.value=[]}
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
  customers.value=[customer,...customers.value.filter(c=>c.id!==customer.id)]
  choose(customer)
 }catch(e){error.value=e.message}
 finally{busy.value=false}
}
async function createCustomer(){
 if(creatingRelated.value)return
 creatingRelated.value=true;relatedError.value=''
 try{
  const created=await api('/business/customers',{method:'POST',body:JSON.stringify(newCustomer.value)})
  customers.value=[created,...customers.value]
  form.value.customerId=String(created.id)
  customerCreateOpen.value=false
  newCustomer.value={name:'',creditCode:'',customerType:'enterprise',phone:'',address:''}
 }catch(e){relatedError.value=e.message}finally{creatingRelated.value=false}
}
async function createPartner(){
 if(creatingRelated.value)return
 creatingRelated.value=true;relatedError.value=''
 try{
  const created=await api('/business/partners',{method:'POST',body:JSON.stringify(newPartner.value)})
  partners.value=[created,...partners.value]
  form.value.partnerId=String(created.id)
  partnerCreateOpen.value=false
  newPartner.value={name:'',contact:'',region:''}
 }catch(e){relatedError.value=e.message}finally{creatingRelated.value=false}
}
async function save(confirmed=false){
 if(numberExpired.value){error.value='请先重新预留编号并核对。';return false}
 if(!confirmed){
  reviewGroups.value=choices.value.filter(c=>c.similar.length&&!form.value.links[c.type])
   .map(({type,eligible,similar})=>({type,label:serviceNames[type],eligible,matches:similar}))
  if(reviewGroups.value.length)return false
 }
 if(busy.value)return
 busy.value=true;error.value=''
 try{
  if(!numberReservation.value?.id)throw new Error('编号预留已失效，请关闭窗口后重新新建合同')
  const actions=choices.value.map(({type,eligible,similar})=>{
   const linked=eligible.find(p=>String(p.id)===form.value.links[type])
   const label=serviceNames[type]
   if(linked)return label+'将关联已有项目，沿用编号 '+(projectServices(linked).find(n=>n.service_type===type)?.project_no||linked.project_no)+' · '+linked.name
   const summary=type==='maintenance'?'':'\n'+matchSummary(similar,can('project:read'))
   return label+(type==='maintenance'?'将单独新建维保项目并分配编号':'将纳入本次新建的一份技术服务项目并分配该类别编号')+summary
  })
  if(!confirmed&&!window.confirm(['确认保存合同《'+form.value.title+'》？',...actions,'如需修改关联，请取消并返回核对。'].join('\n\n')))return false
  const fileIds=[]
  if(uploadedFileIds.value.length===files.value.length)fileIds.push(...uploadedFileIds.value)
  else{
   for(const file of files.value){
    const fd=new FormData();fd.append('file',file)
    fileIds.push((await api('/files',{method:'POST',body:fd})).id)
   }
   uploadedFileIds.value=[...fileIds]
  }
  const {links,...fields}=form.value
  const existingProjectIds=[...new Set(selectedServiceTypes.value.map(t=>links[t]).filter(Boolean).map(String))]
  const body={...fields,existingProjectIds,serviceTypes:selectedServiceTypes.value,serviceType:contractNumberType.value,fileIds,numberReservationId:numberReservation.value.id}
  for(const key of Object.keys(body))if(body[key]==='')body[key]=null
  const awaitingCustomer=!form.value.customerId
  const created=await api('/business/contracts',{method:'POST',body:JSON.stringify(body)})
  const existingIds=new Set(existingProjectIds)
  const actualIds=[...new Set((created.projectIds||[]).map(String))]
  const existingCount=actualIds.filter(id=>existingIds.has(id)).length
  const createdCount=actualIds.length-existingCount
  numberReservation.value=null
  files.value=[];uploadedFileIds.value=[];form.value=blank()
  await load();await show(created.id)
  notice.value='合同已创建，关联已有项目 '+existingCount+' 个，新建项目 '+createdCount+' 个'+(awaitingCustomer?'，补充甲方后会同步到项目':'')
 }catch(e){
  if(e.status===409 && /编号预留已过期/.test(e.message)){
   numberExpired.value=true;error.value='编号预留已过期。已保留填写内容，请重新预留编号，核对后再保存。'
  }else error.value=e.message
 }finally{busy.value=false}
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
const previewError=ref('')
watch(selected,()=>{previewError.value=''})
async function previewAttachment(file){
 const contract=selected.value
 previewError.value=''
 try{await openContractPreview(file)}
 catch(e){if(selected.value===contract)previewError.value=e.message}
}
async function download(file){
 try{await downloadFile(file.file_id,file.original_name)}catch(e){error.value=e.message}
}
function openProject(project){emit('navigate','business','projects',project.id,project.service_type)}
watch(activeType,()=>{q.value='';if(selected.value&&activeType.value!=='all'&&!selected.value.serviceTypes?.includes(activeType.value))selected.value=null;load(true)})
watch([()=>form.value.title,()=>selectedServiceTypes.value],()=>{form.value.links={}})
watch(()=>form.value.customerId,()=>{
 for(const {type,eligible} of choices.value){
  if(!eligible.some(p=>String(p.id)===form.value.links[type]))delete form.value.links[type]
 }
})
watch([reservingNumber,()=>props.permissions],()=>{
 if(!setMobileTopbarAction)return
 if(can('contract:write')){
  setMobileTopbarAction({label:reservingNumber.value?'预留中…':'＋ 新建',disabled:reservingNumber.value,onClick:beginCreate})
 }else{
  setMobileTopbarAction(null)
 }
},{immediate:true})
onBeforeUnmount(()=>{disposed=true;if(copiedTimer)clearTimeout(copiedTimer);setMobileTopbarAction?.(null);if(numberReservation.value?.id)void releaseNumberReservation(numberReservation.value)})
onMounted(async()=>{void loadAux().catch(e=>{if(!disposed)auxError.value=e.message});await load();if(props.destination?.id)await show(props.destination.id)})
</script>
<template>
<DirectoryShell class="contract-directory" :title="category.name==='全部合同'?'全部合同':category.name+'合同'" :total="hasLoaded&&!loading&&!listError?totalRows:null">
 <template #search>
  <input v-model="q" aria-label="搜索合同" placeholder="搜索合同名称、编号或甲方" @keyup.enter="load(true)">
  <button type="button" class="secondary-button" :disabled="loading" @click="load(true)">搜索</button>
 </template>
 <template #create v-if="can('contract:write')"><button type="button" class="primary-button" :disabled="reservingNumber" @click="beginCreate">{{reservingNumber?'正在预留编号…':'＋ 新建合同'}}</button></template>
 <template #filters><div class="contract-category-tabs" role="tablist" aria-label="合同服务类别">
   <button v-for="t in categories" :key="t.id" type="button" role="tab" :disabled="reservingNumber" :aria-selected="activeType===t.id" :class="{active:activeType===t.id}" @click="activeType=t.id">{{t.name}}</button>
  </div></template>
 <template #secondary>
  <div class="archive-overflow-desktop">
   <button type="button" class="secondary-button" :disabled="loading" @click="retry">刷新</button>
   <button v-if="filtered" type="button" class="secondary-button" @click="q='';activeType='all';load(true)">清除筛选</button>
   <button v-if="can('contract:write')&&can('partner:read')" type="button" class="secondary-button" @click="blankOpen=true">批量空白维保合同</button>
   <button v-if="can('contract:write')" type="button" class="secondary-button quick-draft" @click="pickDraft">快速生成合同</button>
  </div>
  <details class="archive-more archive-overflow-mobile"><summary aria-label="更多合同操作">更多</summary><div class="archive-more-menu">
   <button type="button" class="secondary-button" :disabled="loading" @click="retry">刷新</button>
   <button v-if="filtered" type="button" class="secondary-button" @click="q='';activeType='all';load(true)">清除筛选</button>
   <button v-if="can('contract:write')&&can('partner:read')" type="button" class="secondary-button" @click="blankOpen=true">批量空白维保合同</button>
   <button v-if="can('contract:write')" type="button" class="secondary-button quick-draft" @click="pickDraft">快速生成合同</button>
  </div></details>
 </template>
 <p v-if="error&&!createOpen&&!editOpen" class="message error" role="alert">{{error}}</p>
 <p v-if="notice" class="message success" role="status">{{notice}}</p>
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
    <col class="col-files">
    <col class="col-action">
   </colgroup>
   <thead><tr><th>系统编号</th><th>其他编号</th><th>合同名称</th><th>甲方</th><th>消防服务类型</th><th class="num-col">合同金额</th><th>中间人</th><th class="num-col">附件</th><th class="contract-col-action">操作</th></tr></thead>
   <tbody><tr v-for="r in rows" :key="r.id" :class="{'archive-record-selected':selected?.id===r.id}">
    <td class="contract-number" :title="r.contract_no">{{r.contract_no}}</td>
    <td class="contract-ellipsis" :title="r.external_contract_no||''">{{r.external_contract_no||'—'}}</td>
    <td class="contract-title-cell" :title="r.title"><button type="button" class="contract-title-text archive-name" :data-route-row="r.id" :title="r.title" @click="show(r.id,$event)">{{r.title}}</button><span v-if="r.cancelled_at" class="cancelled-tag">已注销</span></td>
    <td class="contract-ellipsis" :title="r.customer_name||''"><span v-if="r.customer_name">{{r.customer_name}}</span><span v-else class="contract-pending-tag">待确认</span></td>
    <td><div class="contract-service-tags"><span v-for="name in serviceLabels(r)" :key="name" class="contract-service-tag">{{name}}</span></div></td>
    <td class="contract-money num-col">{{money(r.amount)}}</td>
    <td class="contract-ellipsis" :title="r.intermediary_names||'公司自主签订'">{{r.intermediary_names||'公司自主签订'}}</td>
    <td class="num-col">{{r.file_count||0}} 个</td>
    <td class="contract-col-action"><button type="button" class="secondary-button contract-row-btn" :data-route-row="r.id" @click="show(r.id,$event)">查看详情</button></td>
   </tr></tbody>
  </table>
  <DirectoryEmpty v-if="!rows.length" :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="合同" @retry="retry" @clear="q='';activeType='all';load(true)"/>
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
     <div class="archive-card-data"><span>服务：{{serviceLabels(r).join('、')||'—'}}</span><span>中间人：{{r.intermediary_names||'自主签订'}}</span><span>附件：{{r.file_count||0}} 份</span></div>
     <div class="m-card-actions">
      <button v-if="!r.cancelled_at&&can('contract:write')" type="button" class="secondary-button" @click="editFromRow(r,$event)">编辑</button>
      <button type="button" class="m-btn-primary" :data-route-row="r.id" @click="show(r.id,$event)">查看详情</button>
     </div>
    </article>
   </div>
   <DirectoryEmpty v-else :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="合同" @retry="retry" @clear="q='';activeType='all';load(true)"/>
  </div>
  <TablePager :page="page" :page-size="pageSize" :total="totalRows" @update:page="turn" @update:page-size="resize" label="合同列表分页"/>
 </div>
</DirectoryShell>
<FormDialog :draft="[form,selectedServiceTypes,files]" v-if="createOpen" title="新建合同" :steps="['合同基本信息与服务类型','合同金额与附件']" :busy="busy||changingServiceSelection||reservingNumber" :error="error" @clear-error="error=''" save-label="创建合同" auto-open @close="closeCreate">
 <template #default="{step,finish}"><form @submit.prevent="finish(save)">
  <p v-if="renewedNumber===generatedHint && renewedNumber" class="wide" role="status">已重新预留：{{renewedNumber}}，请核对后再保存。</p>
  <div v-if="numberExpired" class="wide"><p>草稿已保留。重新预留后，请核对新编号再保存。</p><button type="button" class="secondary-button" :disabled="reservingNumber||busy" @click="renewExpiredNumber">重新预留编号</button></div>
  <div v-show="step===0" class="wizard-fields" data-wizard-step="0">
   <label>系统合同编号<input :value="generatedHint" disabled></label>
   <label>其他编号（选填）<input v-model.trim="form.externalContractNo" maxlength="160" placeholder="甲方指定的合同编号"></label>
   <label class="wide">合同名称<input v-model.trim="form.title" required maxlength="240" autocomplete="off"></label>
    <div class="wide"><label>消防服务类型（可多选）</label><div class="contract-service-picker"><button v-for="t in serviceCategories" :key="t.id" type="button" class="contract-service-option" :class="{selected:selectedServiceTypes.includes(t.id)}" :disabled="changingServiceSelection||reservingNumber" @click="toggleServiceType(t.id)">{{t.name}}<span>{{selectedServiceTypes.includes(t.id)?'✓':'＋'}}</span></button></div><p class="muted">选择一种服务使用对应业务编号；选择多种服务时自动使用综合合同编号 ZJZH。</p></div>
   <div class="wide"><label>甲方</label><div class="contract-select-with-action"><SearchSelect v-model="form.customerId" :remote="can('customer:read')?activeCustomerCandidates:undefined" :options="customers" placeholder="输入甲方名称搜索…" empty-label="暂不指定甲方" aria-label="搜索并选择甲方"/><button v-if="can('customer:write')" type="button" class="secondary-button" @click="relatedError='';customerCreateOpen=true">＋ 新建甲方</button></div></div>
   <div v-if="can('partner:read')" class="wide"><label>中间人（选填）</label><div class="contract-select-with-action"><SearchSelect v-model="form.partnerId" :remote="can('partner:read')?partnerCandidates:undefined" :options="partners" placeholder="输入中间人姓名搜索…" empty-label="无（公司自主签订）" aria-label="搜索并选择中间人"/><button v-if="can('partner:write')" type="button" class="secondary-button" @click="relatedError='';partnerCreateOpen=true">＋ 新建中间人</button></div></div>
   <p class="wide muted">甲方可以暂不指定，合同及对应项目仍会立即创建；之后补充或修改甲方时，关联项目会自动同步。中间人不选择时，合同记录为公司自主签订。</p>
  </div>
  <div v-show="step===1" class="wizard-fields" data-wizard-step="1"><label>合同金额<input v-model="form.amount" type="number" min="0" step="0.01" required></label><p class="wide muted">合同不记录签订日期或服务日期；各项目的执行计划在项目管理中单独维护。</p>
   <FileDropzone v-if="can('file:upload')" class="wide" label="合同附件" :model-value="files" :multiple="true" :max-files="10" accept=".pdf,.doc,.docx,.jpg,.jpeg,.png" hint="最多10个文件；单文件默认25 MB，DOCX最大100 MB" :max-bytes="25*1024*1024" :file-limit="file=>file.name.toLowerCase().endsWith('.docx')?100*1024*1024:25*1024*1024" :disabled="busy" @update:model-value="updateFiles"/>
   <template v-if="can('project:read')">
    <div v-for="{type,eligible,similar} in choices" :key="type" class="wide">
     <template v-if="similar.length">
      <p v-if="type==='maintenance'&&!form.customerId" class="muted">请先返回上一步选择相同甲方，再关联维保项目。</p>
      <p v-else class="muted">关联后保留原项目和编号。合同未填甲方时，将沿用所选项目的甲方。</p>
      <strong>发现相似的{{serviceNames[type]}}项目，是否关联并沿用编号？</strong>
      <button v-for="p in similar" :key="p.id" :disabled="type==='maintenance'&&!form.customerId" type="button" class="contract-project-row" @click="chooseProject(type,String(p.id))">
       <b>{{p.project_no}} · 相似度 {{p.matchScore}}%</b><span>{{p.name}} · {{p.customer_name||'甲方待定'}}</span>
       <small>{{form.links[type]===String(p.id)?'已选择':'选择关联'}}</small>
      </button>
     </template>
     <label>{{serviceNames[type]}} · 关联已有项目
      <SearchSelect :model-value="form.links[type]??(similar.length?'pending':'')" :disabled="type==='maintenance'&&!form.customerId" @change="chooseProject(type,$event)" empty-label="新建项目并分配编号" aria-label="新建项目并分配编号" preserve-type placeholder="新建项目并分配编号" :options="[...(similar.length?[{id:'pending',name:'请选择关联项目或新建',disabled:true}]:[]),...(eligible).map(p=>({id:String(p.id),name:`${projectServices(p).find(n=>n.service_type===type)?.project_no||p.project_no} · ${p.name} · ${p.customer_name||'甲方待定'}`}))]"/>
     </label>
    </div>
   </template>
   <button type="submit" class="primary-button" :disabled="busy">保存合同</button>
  </div>
 </form>
 <SimilarProjectConfirmModal v-if="reviewGroups.length" link :name="form.title" :numbers="generatedHint" :groups="reviewGroups"
   @close="reviewGroups=[]" @select="(id,type)=>{reviewGroups=[];chooseProject(type,String(id))}"
   @confirm="reviewGroups=[];finish(()=>save(true))" />
 </template>
</FormDialog>
<FormDialog :draft="newCustomer" @discard="newCustomer=$event" v-if="customerCreateOpen" title="快速新建甲方" :steps="['甲方资料']" :busy="creatingRelated" :error="relatedError" @clear-error="relatedError=''" auto-open @close="customerCreateOpen=false">
 <template #default="{step,finish}"><form @submit.prevent="finish(createCustomer)"><div v-show="step===0" class="wizard-fields" data-wizard-step="0">
  <label>甲方名称<input v-model.trim="newCustomer.name" required maxlength="240"></label>
  <label>统一社会信用代码（选填）<input v-model.trim="newCustomer.creditCode" maxlength="32"></label>
  <label>客户类型<select v-model="newCustomer.customerType"><option value="enterprise">企业</option><option value="government">政府/事业单位</option><option value="individual">个人</option></select></label>
  <label>联系电话<input v-model.trim="newCustomer.phone" maxlength="40"></label>
  <label class="wide">地址<input v-model.trim="newCustomer.address" maxlength="500"></label>
  <button type="submit" class="primary-button">创建并选中甲方</button>
 </div></form></template>
</FormDialog>
<FormDialog :draft="newPartner" @discard="newPartner=$event" v-if="partnerCreateOpen" title="快速新建中间人" :steps="['基本信息']" :busy="creatingRelated" :error="relatedError" @clear-error="relatedError=''" auto-open @close="partnerCreateOpen=false">
 <template #default="{step,finish}"><form @submit.prevent="finish(createPartner)"><div v-show="step===0" class="wizard-fields" data-wizard-step="0">
  <label>姓名<input v-model.trim="newPartner.name" required maxlength="240"></label>
  <label>联系方式<input v-model.trim="newPartner.contact" maxlength="240" placeholder="电话、手机或微信"></label>
  <label>地区<input v-model.trim="newPartner.region" maxlength="160"></label>
  <button type="submit" class="primary-button">创建并选中中间人</button>
 </div></form></template>
</FormDialog>
<DirectoryDetail v-if="selected" :title="selected.contract_no+' · 合同详情'" :origin="origin" :busy="busy" @close="selected=null">
 <div class="contract-detail">
  <p v-if="selected.cancelled_at" class="cancelled-tag">已注销 · {{date(selected.cancelled_at)}} · 编号保留至永久删除</p>
  <div v-else-if="selected.blank_batch">
   <p>{{pendingBlank?'待寄回':'已寄回 · '+date(selected.blank_returned_at)}} · 项目负责人 {{selected.blank_manager}}（{{selected.blank_manager_certificate}}） · 技术负责人 {{selected.blank_technical}}（{{selected.blank_technical_certificate}}）</p>
   <button v-if="pendingBlank&&can('contract:write')&&can('partner:read')" class="secondary-button" :disabled="busy" @click="reprint">下载同批待寄回 Word</button>
  </div>
  <div class="contract-detail-head"><div><h3>{{selected.title}}</h3><p>{{(selected.serviceTypes||[]).map(x=>serviceNames[x]||x).join('、')}} · {{selected.customer_name||'甲方待确认'}}</p></div><button v-if="!selected.cancelled_at&&can('contract:write')" type="button" class="secondary-button" @click="beginEdit">{{pendingBlank?'寄回登记':'编辑合同'}}</button></div>
  <p v-if="!selected.cancelled_at&&!pendingBlank&&!selected.customer_id" class="muted">甲方待确认：对应项目已经自动创建；补充甲方后，项目甲方会同步更新。</p>
  <dl class="contract-fields">
   <div><dt>系统合同编号</dt><dd>{{selected.contract_no}}</dd></div><div><dt>其他编号</dt><dd>{{selected.external_contract_no||'—'}}</dd></div>
   <div><dt>甲方</dt><dd><span v-if="selected.customer_name">{{selected.customer_name}}</span><span v-else class="contract-pending-tag">待确认</span></dd></div><div><dt>中间人</dt><dd>{{selected.partners?.length?selected.partners.map(p=>p.name).join('、'):'公司自主签订'}}</dd></div>
   <div><dt>消防服务类型</dt><dd><div class="contract-service-tags"><span v-for="type in selected.serviceTypes||[]" :key="type" class="contract-service-tag">{{serviceNames[type]||type}}</span></div></dd></div><div><dt>合同金额</dt><dd>{{money(selected.amount)}}</dd></div>
  </dl>
  <section class="contract-detail-section"><div class="contract-detail-section-head"><h4>合同附件</h4><span>{{selected.files?.length||0}} 个</span></div>
   <div v-if="selected.files?.length" class="contract-file-list">
    <p v-if="previewError" class="message error" role="alert">{{previewError}}</p>
    <div v-for="f in selected.files" :key="f.id" class="contract-file-row">
     <span>{{f.original_name}}</span>
     <div v-if="can('file:read')" class="contract-file-actions">
      <button v-if="/\.(pdf|png|jpe?g)$/i.test(f.original_name)" type="button" class="secondary-button" @click="previewAttachment(f)">新窗口预览</button>
      <button type="button" class="secondary-button" @click="download(f)">下载</button>
     </div>
    </div>
   </div><p v-else class="muted">暂无合同附件。</p>
  </section>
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
   <button v-if="can('contract:write')" type="button" class="secondary-button" @click="emit('navigate','partner-maintenance','links',selected.id)">管理合同关联与附件</button>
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
   <FileDropzone v-if="can('file:upload')" class="wide" label="追加签署附件" :model-value="editFiles" :multiple="true" :max-files="10" accept=".pdf,.doc,.docx,.jpg,.jpeg,.png" hint="最多10个文件；单文件默认25 MB，DOCX最大100 MB" :max-bytes="25*1024*1024" :file-limit="file=>file.name.toLowerCase().endsWith('.docx')?100*1024*1024:25*1024*1024" :disabled="busy" @update:model-value="editFiles=$event"/>
   <button type="submit" class="primary-button" :disabled="busy">保存合同资料</button>
  </div>
 </form></template>
</FormDialog>
</template>
<style scoped>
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
.contract-select-with-action{display:flex;align-items:center;gap:9px}
.contract-pending-tag{display:inline-flex;align-items:center;border-radius:7px;padding:3px 8px;background:var(--erp-warning-soft);color:var(--erp-warning);font-size:11px;font-weight:650}
.contract-service-picker,.contract-service-tags{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.contract-service-option{display:inline-flex;align-items:center;gap:9px;border:1px solid var(--erp-border);border-radius:10px;background:var(--erp-surface);color:var(--erp-text);padding:9px 13px;font:inherit;font-size:12px;cursor:pointer}
.contract-service-option.selected{background:var(--erp-accent-soft);border-color:var(--erp-accent);color:var(--erp-accent);font-weight:700}
.contract-service-option:disabled{opacity:.55;cursor:wait}
.contract-service-tag{display:inline-flex;align-items:center;border-radius:7px;padding:4px 8px;background:var(--erp-accent-soft);color:var(--erp-accent);font-size:11px;font-weight:650}
.contract-top{display:flex;align-items:center;justify-content:space-between;gap:16px;flex-wrap:wrap}
.contract-category-tabs{display:flex;align-items:center;gap:7px;flex-wrap:wrap}
.contract-category-tabs button{border:1px solid transparent;border-radius:11px;background:transparent;color:var(--erp-muted);font-size:13px;font-weight:650;padding:10px 17px;cursor:pointer;transition:background .18s,color .18s,border-color .18s}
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
.contract-table{width:100%;min-width:860px;table-layout:fixed;border-collapse:separate;border-spacing:0}
.contract-table col.col-no{width:150px}
.contract-table col.col-ext{width:11%}
.contract-table col.col-title{width:24%}
.contract-table col.col-customer{width:18%}
.contract-table col.col-service{width:92px}
.contract-table col.col-money{width:96px}
.contract-table col.col-partner{width:108px}
.contract-table col.col-files{width:64px}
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
.contract-pagination{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;padding-top:4px;font-size:12px;color:var(--erp-muted)}
.contract-page-meta{display:flex;align-items:center;gap:12px;flex-wrap:wrap;font-variant-numeric:tabular-nums}
.contract-page-size{display:inline-flex;align-items:center;gap:6px;white-space:nowrap}
.contract-page-size select{border:1px solid var(--erp-border);border-radius:8px;background:var(--erp-surface);color:var(--erp-text);padding:5px 8px;font:inherit;font-size:12px;cursor:pointer}
.contract-page-controls{display:flex;align-items:center;gap:6px;flex-wrap:wrap}
.contract-page-btn{min-width:32px;height:32px;padding:0 8px;border:1px solid var(--erp-border);border-radius:8px;background:var(--erp-surface);color:var(--erp-text);font:inherit;font-size:12px;font-weight:600;cursor:pointer;font-variant-numeric:tabular-nums;transition:background .15s,border-color .15s,color .15s}
.contract-page-btn:hover{background:var(--erp-subtle);border-color:var(--erp-accent)}
.contract-page-btn.active{background:var(--erp-accent);border-color:var(--erp-accent);color:var(--erp-on-accent)}
.contract-page-ellipsis{padding:0 2px;color:var(--erp-muted)}
.contract-empty{text-align:center;padding:70px 16px;color:var(--erp-muted)}.contract-empty p{font-size:12px}
.contract-detail{padding:20px 26px 26px}
.contract-detail-head{display:flex;justify-content:space-between;align-items:flex-start;gap:14px;margin-bottom:18px}
.contract-detail-head h3{font-size:18px;margin:0 0 5px}.contract-detail-head p{font-size:12px;color:var(--erp-muted);margin:0}
.contract-fields{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px;margin:0 0 24px}
.contract-fields dt{font-size:11px;color:var(--erp-muted);margin-bottom:5px}.contract-fields dd{font-size:13px;margin:0;overflow-wrap:anywhere}
.contract-detail-section{margin-top:22px}.contract-detail-section-head{display:flex;justify-content:space-between;align-items:center;gap:12px;margin-bottom:10px}.contract-detail-section h4{font-size:13px;margin:0}.contract-detail-section-head span{font-size:11px;color:var(--erp-muted)}
.contract-file-list,.contract-project-list{display:grid;gap:7px}
.contract-file-row,.contract-project-row{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:10px 12px;border:1px solid var(--erp-border);border-radius:10px;background:var(--erp-surface);min-width:0}
.contract-file-row span{font-size:12px;overflow-wrap:anywhere;min-width:0}
.contract-file-actions{display:flex;gap:8px;flex-shrink:0;white-space:nowrap}
@media(max-width:600px){
 .contract-file-row{flex-direction:column;align-items:stretch}
 .contract-file-actions{flex-wrap:wrap;justify-content:flex-end}
}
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
 .contract-select-with-action{flex-direction:column;align-items:stretch}
 .contract-select-with-action .secondary-button{width:100%;justify-content:center}
 .contract-detail{padding:16px}
 .contract-detail-head{flex-direction:column;align-items:stretch}
 .contract-detail-actions{flex-direction:column;gap:8px}
 .contract-detail-actions button{width:100%;justify-content:center}
}
</style>
