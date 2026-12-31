<script setup>
import DirectoryShell from "./directory/DirectoryShell.vue"
import DirectoryDetail from "./directory/DirectoryDetail.vue"
import {employeeCandidates} from './remoteCandidates'
import {useDirectoryPage} from './useDirectoryPage'
import DirectoryEmpty from './DirectoryEmpty.vue'
import FormDialog from './FormDialog.vue'
import SearchSelect from './SearchSelect.vue'
import ModalDialog from './ModalDialog.vue'
import FileDropzone from './FileDropzone.vue'
import EmployeeDirectory from './EmployeeDirectory.vue'
import ContractDirectory from './ContractDirectory.vue'
import MaintenanceProjectModule from './MaintenanceProjectModule.vue'
import OtherTechnicalProjectModule from './OtherTechnicalProjectModule.vue'
import { computed, inject, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { api, downloadFile } from './api'
import CustomerHistory from './CustomerHistory.vue'
import LegacyProjectDocuments from './LegacyProjectDocuments.vue'
import TablePager from './TablePager.vue'

const props=defineProps({permissions:{type:Array,default:()=>[]},destination:{type:Object,default:null}})
const emit=defineEmits(['navigate'])
const setMobileTopbarAction=inject('setMobileTopbarAction',null)
const customerCreateWizard=ref(null)
const can=p=>props.permissions.includes(p)
const section = ref(props.destination?.section||'customers')
const serviceType=computed(()=>props.destination?.serviceType||'other')
const typeTitles={maintenance:'维保项目',fire_inspection:'检测项目',fire_assessment:'评定项目',fire_evaluation:'评估项目',other:'其他技术服务'}
const contractFile=ref(null), uploadedFileId=ref(null), fileKey=ref(0)
function chooseContractFile(files){contractFile.value=files[0]||null;uploadedFileId.value=null}
const busy = ref(false)
const projectReservation=ref(null),projectCreateOpen=ref(false),projectReserving=ref(false)
let disposed=false
const error = ref('')
const notice = ref('')
const q = ref('')
const {rememberRow,rows,total:totalRows,page,pageSize,loading,listError,filtered,hasLoaded,load:loadCustomers,turn,resize,retry}=useDirectoryPage('/business/customers',()=>({q:q.value}),{q})
const employees = ref([])
const identities = ref([])
const projectLogs = ref([])
const customers = ref([])
const contracts = ref([])
const projects = ref([])
const selectedCustomer = ref(null)
const customerOrigin = ref(null)
const contacts = ref([])
const editingContactId=ref(null)
const contactEdit=ref({name:'',positionName:'',phone:'',email:'',notes:'',isPrimary:false})
function validateCustomerFields(data,contact=false){
  if(!data.name?.trim())throw new Error(contact?'请填写联系人姓名':'请填写甲方名称')
  if(data.phone&&(!/^\+?[\d\s()（）转#-]+$/.test(data.phone)||data.phone.replace(/\D/g,'').length<6))throw new Error('请填写有效的联系电话，可包含区号和分机号')
  if(data.email&&!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(data.email))throw new Error('请填写有效的联系人邮箱')
}
function validateAmount(value){
  if(value!=null&&value!==''&&!/^\d{1,16}(?:\.\d{1,2})?$/.test(String(value)))throw new Error('金额须为非负数，整数最多 16 位，小数最多 2 位')
}
function validatePeriod(data){
  if(data.plannedStart&&data.plannedEnd&&data.plannedStart>data.plannedEnd)throw new Error('计划结束日期不能早于开始日期')
}
function editContact(contact){
  if(busy.value||!can('customer:write'))return
  error.value='';notice.value=''
  editingContactId.value=contact.id
  contactEdit.value={name:contact.name||'',positionName:contact.position_name||'',phone:contact.phone||'',email:contact.email||'',notes:contact.notes||'',isPrimary:!!contact.is_primary}
}
async function saveContact(){
  if(busy.value||!can('customer:write')||!editingContactId.value||!selectedCustomer.value)return
  busy.value=true;error.value=''
  try{
    validateCustomerFields(contactEdit.value,true)
    await api('/business/contacts/'+editingContactId.value,{method:'PUT',body:JSON.stringify(contactEdit.value)})
    editingContactId.value=null
    if(selectedCustomer.value)await openCustomer(selectedCustomer.value.id)
    notice.value='联系人已更新'
  }catch(e){error.value=e.message}finally{busy.value=false}
}
async function deleteContact(contact){
  if(busy.value||!can('customer:write')||!selectedCustomer.value||!confirm('确定删除联系人「'+contact.name+'」？'))return
  busy.value=true;error.value=''
  try{
    await api('/business/contacts/'+contact.id,{method:'DELETE'})
    editingContactId.value=null
    if(selectedCustomer.value)await openCustomer(selectedCustomer.value.id)
    notice.value='联系人已删除'
  }catch(e){error.value=e.message}finally{busy.value=false}
}
const forms = {
  customer: ref({name:'',creditCode:'',customerType:'enterprise',phone:'',address:'',ownerEmployeeId:'',notes:''}),
  contact: ref({name:'',positionName:'',phone:'',email:'',isPrimary:false}),
  contract: ref({contractNo:'',title:'',customerId:'',existingProjectId:'',contractType:'',serviceType:'other',amount:'0',currency:'CNY',ownerEmployeeId:'',notes:''}),
  project: ref({name:'',customerId:'',contractId:'',managerEmployeeId:'',technicalLeadEmployeeId:'',plannedStart:'',plannedEnd:'',description:''}),
  amendment: ref({amendmentNo:'',title:'',changeSummary:'',revisedAmount:'',effectiveOn:''})
}

watch(()=>[forms.contract.value.customerId,forms.contract.value.serviceType],()=>{forms.contract.value.existingProjectId=''})
const customerTypeNames={enterprise:'企业',government:'政府 / 事业单位',individual:'个人'}
const customerStatusNames={active:'正常',disabled:'已停用'}
const allConfig = {
  employees:{title:'员工档案',endpoint:'/employees',permission:'employee:write'},
  customers:{title:'甲方管理',endpoint:'/customers',form:'customer',permission:'customer:write'},
  contracts:{title:'合同管理',endpoint:'/contracts',form:'contract',permission:'contract:write'},
  projects:{title:typeTitles[serviceType.value],endpoint:'/projects',form:'project',permission:'project:write'}
}
const config=computed(()=>Object.fromEntries(Object.entries(allConfig).filter(([k])=>{
  if(k==='projects'&&serviceType.value==='maintenance')return can('project:read')||can('maintenance:read')
  return can(allConfig[k].permission.replace(':write',':read'))
})))
function ensureSection(){
  if(!config.value[section.value])section.value=Object.keys(config.value)[0]||'customers'
}
async function load(reset=false){
  ensureSection()
  if(section.value==='customers'&&can('customer:read')){
    return loadCustomers(reset)
  }
}
const auxError=ref('')
let auxSeq=0
async function loadCustomerAux(){
  const seq=++auxSeq
  auxError.value=''
  try{const result=can('employee:read')?await api('/business/employees'):[];if(seq===auxSeq&&!disposed)employees.value=result}
  catch(e){if(seq===auxSeq&&!disposed)auxError.value=e.message}
}
const initialForms=Object.fromEntries(Object.entries(forms).map(([k,v])=>[k,{...v.value}]))
async function releaseProjectReservation(reservation=projectReservation.value){
  if(!reservation?.id)return
  try{await api('/business/number-reservations/'+encodeURIComponent(reservation.id),{method:'DELETE'})}catch{}
}
async function beginProjectCreate(){
  if(projectReserving.value||busy.value||projectCreateOpen.value)return
  error.value='';notice.value=''
  projectReserving.value=true
  try{
    const reservation=await api('/business/number-reservations',{method:'POST',body:JSON.stringify({serviceType:serviceType.value,purpose:'project'})})
    if(disposed){await releaseProjectReservation(reservation);return}
    projectReservation.value=reservation
    forms.project.value={...initialForms.project}
    projectCreateOpen.value=true
  }catch(e){if(!disposed)error.value=e.message}
  finally{projectReserving.value=false}
}
async function closeProjectCreate(){
  if(busy.value)return
  projectCreateOpen.value=false
  const reservation=projectReservation.value
  projectReservation.value=null
  await releaseProjectReservation(reservation)
  forms.project.value={...initialForms.project}
}
async function submit(kind) {
  if(busy.value)return false
  busy.value=true; error.value=''; notice.value=''
  try {
    const data={...forms[kind].value}
    if(kind==='customer'||kind==='contact')validateCustomerFields(data,kind==='contact')
    if(kind==='contract'||kind==='amendment')validateAmount(kind==='contract'?data.amount:data.revisedAmount)
    if(kind==='project')validatePeriod(data)
    Object.keys(data).forEach(k=>{if(data[k]==='') data[k]=null})
    let endpoint=null
    if(kind==='customer') endpoint='/customers'
    else if(kind==='contract') endpoint='/contracts'
    else if(kind==='project') endpoint='/projects'
    else if(kind==='contact'&&selectedCustomer.value) endpoint='/customers/'+selectedCustomer.value.id+'/contacts'
    else if(kind==='amendment'&&selectedContract.value) endpoint='/contracts/'+selectedContract.value.id+'/amendments'
    if(!endpoint) throw new Error('请先选择对应的客户、员工或合同记录')
    const required={customer:'customer:write',contact:'customer:write',contract:'contract:write',amendment:'contract:write',project:'project:write'}[kind]
    if(!required||!can(required))throw new Error('当前账号没有此项修改权限')
    if(kind==='project'&&section.value!=='projects')throw new Error('请在对应项目页面新建项目')
    if(kind==='project'){
      data.serviceType=serviceType.value
      if(!projectReservation.value?.id)throw new Error('编号预留已失效，请关闭窗口后重新新建项目')
      data.numberReservationId=projectReservation.value.id
    }
    if(kind==='contract'){
      data.createProject=true
      if(contractFile.value){
        if(!can('file:upload'))throw new Error('没有上传合同文件权限')
        if(!uploadedFileId.value){const fd=new FormData();fd.append('file',contractFile.value);uploadedFileId.value=(await api('/files',{method:'POST',body:fd})).id}
        data.fileId=uploadedFileId.value
      }
    }
    const created=await api('/business'+endpoint,{method:'POST',body:JSON.stringify(data)})
    if(kind==='project')projectReservation.value=null
    forms[kind].value={...initialForms[kind]}
    if(kind==='contract'){contractFile.value=null;uploadedFileId.value=null;fileKey.value++}
    await load()
    if(kind==='contract'){await openContract(created.id);notice.value=data.existingProjectId?'合同已创建并关联已有项目':'合同已创建并自动建立项目'}
    else notice.value='保存成功'
    if(kind==='contact'&&selectedCustomer.value)await openCustomer(selectedCustomer.value.id)
    if(kind==='amendment') await openContract(selectedContract.value.id)
    if(kind==='project') await openProject(created.id)
  } catch(e) { error.value=e.message } finally { busy.value=false }
}
let detailSeq=0
watch(loading,active=>{if(active)++detailSeq},{flush:'sync'})
function closeCustomer(){
  ++detailSeq;selectedCustomer.value=null;contacts.value=[];editingContactId.value=null
  customerEditOpen.value=false;forms.contact.value={...initialForms.contact};error.value=''
}
async function openCustomer(id,event) {
  if(!can('customer:read')||section.value!=='customers'||disposed||(event&&busy.value))return
  if(event){error.value='';notice.value=''}
  rememberRow(id)
  const seq=++detailSeq
  if(event?.currentTarget?.getBoundingClientRect)customerOrigin.value=event.currentTarget.getBoundingClientRect()
  try {
    const record=await api('/business/customers/'+id)
    if(seq!==detailSeq||disposed||String(record.id)!==String(id))return
    if(selectedCustomer.value?.id!==record.id){
      editingContactId.value=null;forms.contact.value={...initialForms.contact}
    }
    selectedCustomer.value=record
    contacts.value=selectedCustomer.value.contacts||[]
    customerEditForm.value={
      name:selectedCustomer.value.name||'',creditCode:selectedCustomer.value.credit_code||'',
      customerType:selectedCustomer.value.customer_type||'enterprise',
      phone:selectedCustomer.value.phone||'',address:selectedCustomer.value.address||'',
      ownerEmployeeId:selectedCustomer.value.owner_employee_id||'',status:selectedCustomer.value.status||'active',
      notes:selectedCustomer.value.notes||''
    }
    customerEditOpen.value=false
  } catch(e){if(seq===detailSeq&&!disposed)error.value=e.message}
}
async function saveCustomer(){
  if(busy.value||!can('customer:write')||!selectedCustomer.value)return false
  busy.value=true;error.value=''
  try{
    validateCustomerFields(customerEditForm.value)
    await api('/business/customers/'+selectedCustomer.value.id,{method:'PUT',body:JSON.stringify(customerEditForm.value)})
    await load();if(selectedCustomer.value)await openCustomer(selectedCustomer.value.id)
    customerEditOpen.value=false;notice.value='甲方客户资料已更新'
  }catch(e){error.value=e.message}finally{busy.value=false}
}
const selectedProject=ref(null)
const selectedContract=ref(null)
const contractAmendments=ref([])
const customerEditOpen=ref(false),contractEditOpen=ref(false)
const customerEditForm=ref({name:'',creditCode:'',customerType:'enterprise',phone:'',address:'',ownerEmployeeId:'',status:'active',notes:''})
const contractEditForm=ref({title:'',contractType:'',serviceType:'other',amount:'0',currency:'CNY',ownerEmployeeId:'',notes:''})
const projectEditOpen=ref(false)
const projectEditForm=ref({name:'',description:'',customerId:'',managerEmployeeId:'',technicalLeadEmployeeId:'',plannedStart:'',plannedEnd:'',status:'planned'})
async function openContract(id) {
  try {
    selectedContract.value=await api('/business/contracts/'+id)
    contractAmendments.value=await api('/business/contracts/'+id+'/amendments')
    contractEditForm.value={
      title:selectedContract.value.title||'',contractType:selectedContract.value.contract_type||'',
      serviceType:selectedContract.value.service_type||'other',amount:String(selectedContract.value.amount??'0'),
      currency:selectedContract.value.currency||'CNY',ownerEmployeeId:selectedContract.value.owner_employee_id||'',
      notes:selectedContract.value.notes||''
    }
    contractEditOpen.value=false
  } catch(e){error.value=e.message}
}
async function saveContract(){
  if(busy.value||!can('contract:write')||!selectedContract.value)return false
  busy.value=true
  try{
    const body={...contractEditForm.value}
    validateAmount(body.amount)
    if(body.ownerEmployeeId==='')body.ownerEmployeeId=null
    await api('/business/contracts/'+selectedContract.value.id,{method:'PUT',body:JSON.stringify(body)})
    await load();await openContract(selectedContract.value.id)
    contractEditOpen.value=false;notice.value='合同资料已更新'
  }catch(e){error.value=e.message}finally{busy.value=false}
}
async function openProject(id) {
  try {
    selectedProject.value=await api('/business/projects/'+id)
    projectLogs.value=selectedProject.value.logs||[]
    projectEditForm.value={
      name:selectedProject.value.name||'',description:selectedProject.value.description||'',customerId:selectedProject.value.customer_id==null?'':String(selectedProject.value.customer_id),
      managerEmployeeId:selectedProject.value.manager_employee_id==null?'':String(selectedProject.value.manager_employee_id),technicalLeadEmployeeId:selectedProject.value.technical_lead_employee_id==null?'':String(selectedProject.value.technical_lead_employee_id),
      plannedStart:selectedProject.value.planned_start||'',plannedEnd:selectedProject.value.planned_end||'',
      status:selectedProject.value.status||'planned'
    }
    projectEditOpen.value=false
  } catch(e){error.value=e.message}
}
async function saveProject(){
  if(busy.value||!can('project:write')||!selectedProject.value)return false
  busy.value=true
  try{
    const body={...projectEditForm.value}
    if(!selectedProject.value.auto_from_contract)validatePeriod(body)
    if(!body.managerEmployeeId)body.managerEmployeeId=null
    if(!body.technicalLeadEmployeeId)body.technicalLeadEmployeeId=null
    if(!body.customerId)body.customerId=null
    if(!body.plannedStart)body.plannedStart=null
    if(!body.plannedEnd)body.plannedEnd=null
    if(selectedProject.value.auto_from_contract){delete body.plannedStart;delete body.plannedEnd}
    await api('/business/projects/'+selectedProject.value.id,{method:'PUT',body:JSON.stringify(body)})
    await load();await openProject(selectedProject.value.id)
    projectEditOpen.value=false;notice.value='项目档案已更新'
  }catch(e){error.value=e.message}finally{busy.value=false}
}
watch(section,()=>{q.value='';if(section.value==='customers')void loadCustomerAux();load(true)})
watch(()=>props.permissions,()=>{ensureSection();load()})
watch(()=>can('customer:read'),allowed=>{if(!allowed)closeCustomer()})
watch(()=>can('customer:write'),allowed=>{
 if(!allowed){editingContactId.value=null;customerEditOpen.value=false;forms.contact.value={...initialForms.contact};forms.customer.value={...initialForms.customer}}
})
watch([section,busy,()=>props.permissions],()=>{
 if(!setMobileTopbarAction)return
 if(section.value==='customers'&&can('customer:write')){
  setMobileTopbarAction({label:'＋ 新建',disabled:busy.value,onClick:()=>customerCreateWizard.value?.open()})
 }else if(section.value==='customers'){
  setMobileTopbarAction(null)
 }
},{immediate:true})
onBeforeUnmount(()=>{disposed=true;++auxSeq;if(section.value==='customers')setMobileTopbarAction?.(null);if(projectReservation.value?.id)void releaseProjectReservation(projectReservation.value)})
onMounted(async ()=>{
  const target=props.destination
  if(target?.section&&config.value[target.section])section.value=target.section
  if(section.value==='customers')void loadCustomerAux()
  const pending=load(),seq=detailSeq
  await pending
  if(seq!==detailSeq||!target?.id||section.value!==target.section)return
  if(section.value==='customers')await openCustomer(target.id)
})
</script>

<template>
<section class="business-module">
  <p v-if="error" class="message error">{{error}}</p><p v-if="notice" class="message success">{{notice}}</p>
  <EmployeeDirectory v-if="section==='employees'" :permissions="permissions" :destination="destination"/>
  <ContractDirectory v-else-if="section==='contracts'" :permissions="permissions" :destination="destination" @navigate="(...args)=>emit('navigate',...args)"/>
  <MaintenanceProjectModule v-else-if="section==='projects'&&serviceType==='maintenance'" :permissions="permissions" :destination="destination" @navigate="(...args)=>emit('navigate',...args)"/>
  <OtherTechnicalProjectModule v-else-if="section==='projects'" :permissions="permissions" :destination="destination" @navigate="(...args)=>emit('navigate',...args)"/>
  <DirectoryShell v-else-if="section==='customers'" class="customer-page" title="甲方列表" :total="hasLoaded&&!loading&&!listError?totalRows:null" unit="家" description="集中维护甲方主体、联系方式及关联业务资料。">
  <p v-if="auxError" class="muted" role="status">员工候选加载失败。<button @click="loadCustomerAux">重试候选</button></p>
  <template #search>
   <input v-model="q" aria-label="搜索甲方" placeholder="搜索名称、编号或统一社会信用代码" @keyup.enter="load">
   <button type="button" class="secondary-button" :disabled="loading" @click="load">搜索</button>
  </template>
  <template #create>
      <FormDialog :draft="forms.customer.value" @discard="forms.customer.value=$event" v-if="can('customer:write')" ref="customerCreateWizard" class="m-desktop-only" title="新建甲方" trigger="新建甲方" :steps="['主体资料','联系与负责人']" :busy="busy" :error="error" @clear-error="error=''">
<template #default="{step,finish}"><form class="create-grid" @submit.prevent="finish(()=>submit('customer'))">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>甲方名称<input v-model.trim="forms.customer.value.name" maxlength="240" required></label>
<label>统一社会信用代码<input v-model.trim="forms.customer.value.creditCode" maxlength="32"></label>
<label>客户类型<select v-model="forms.customer.value.customerType"><option value="enterprise">企业</option><option value="government">政府/事业单位</option><option value="individual">个人</option></select></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label>负责人<SearchSelect v-model="forms.customer.value.ownerEmployeeId" :remote="can('employee:read')?employeeCandidates:undefined" empty-label="未分配" aria-label="选择员工" preserve-type placeholder="未分配" :options="employees.map(x=>({id:x.id,name:x.full_name}))"/></label>
<label>联系电话<input v-model.trim="forms.customer.value.phone" maxlength="40" type="tel"></label>
<label>地址<input v-model.trim="forms.customer.value.address" maxlength="500"></label>
<label>备注<input v-model="forms.customer.value.notes"></label>
<button class="primary-button" :disabled="busy">创建甲方</button>
</div>
</form></template></FormDialog>
  </template>
  <template #filters v-if="filtered"><button type="button" class="secondary-button" @click="q='';load(true)">清除筛选</button></template>
  <template #secondary><button type="button" class="secondary-button" :disabled="loading" @click="retry">刷新</button></template>
  <div class="table-wrap m-desktop-only">
    <table class="customer-table">
      <thead><tr><th>甲方名称</th><th>统一社会信用代码</th><th>类型</th><th>联系电话</th><th>负责人</th><th>联系人</th><th>关联合同</th><th>状态</th><th class="customer-col-action">操作</th></tr></thead>
      <tbody>
        <tr v-for="r in rows" :key="r.id" :class="{'archive-record-selected':selectedCustomer?.id===r.id}">
          <td><div class="customer-name" :title="r.name"><span class="customer-avatar">{{(r.name||'甲').slice(0,1)}}</span><div class="customer-name-text"><button type="button" class="archive-name" :data-route-row="r.id" :title="r.name" @click="openCustomer(r.id,$event)">{{r.name}}</button><small>{{r.customer_code||'未分配编号'}}</small></div></div></td>
          <td class="customer-ellipsis" :title="r.credit_code||''">{{r.credit_code||'—'}}</td>
          <td>{{customerTypeNames[r.customer_type]||'其他'}}</td>
          <td>{{r.phone||'—'}}</td>
          <td class="customer-ellipsis" :title="r.owner_name||'未分配'">{{r.owner_name||'未分配'}}</td>
          <td>{{r.contact_count??'—'}} 人</td>
          <td>{{r.contract_count??'—'}} 份</td>
          <td><span class="customer-status" :class="{disabled:r.status!=='active'}">{{customerStatusNames[r.status]||'未知'}}</span></td>
          <td class="customer-col-action"><button type="button" class="secondary-button" :data-route-row="r.id" @click="openCustomer(r.id,$event)">查看档案</button></td>
        </tr>
      </tbody>
    </table>
    <DirectoryEmpty v-if="!rows.length" :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="甲方" @retry="retry" @clear="q='';load(true)"/>
  </div>
  <div class="m-only">
    <div v-if="rows.length" class="m-card-list">
      <article v-for="r in rows" :key="'mc-'+r.id" class="m-card archive-card-record">
        <div class="m-card-head">
          <div class="m-card-title-wrap">
            <span class="customer-avatar">{{(r.name||'甲').slice(0,1)}}</span>
            <h4 class="m-card-title"><button type="button" class="archive-card-name" :data-route-row="r.id" :title="r.name" @click="openCustomer(r.id,$event)">{{r.name}}</button></h4>
          </div>
          <span class="customer-status" :class="{disabled:r.status!=='active'}">{{customerStatusNames[r.status]||'未知'}}</span>
        </div>
        <div class="m-card-grid">
          <div class="m-card-kv"><span>客户编号</span><b>{{r.customer_code||'未分配编号'}}</b></div>
          <div class="m-card-kv"><span>客户类型</span><b>{{customerTypeNames[r.customer_type]||'其他'}}</b></div>
          <div class="m-card-kv"><span>联系电话</span><b>{{r.phone||'—'}}</b></div>
          <div class="m-card-kv"><span>负责人 / 合同</span><b>{{r.owner_name||'未分配'}} · {{r.contract_count??'—'}} 份</b></div>
        </div>
        <div class="m-card-actions">
          <button type="button" class="m-btn-primary" :data-route-row="r.id" @click="openCustomer(r.id,$event)">查看档案</button>
        </div>
      </article>
    </div>
    <DirectoryEmpty v-else :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="甲方" @retry="retry" @clear="q='';load(true)"/>
  </div>
  <TablePager :page="page" :page-size="pageSize" :total="totalRows" @update:page="turn" @update:page-size="resize" label="甲方列表分页"/>
  <DirectoryDetail v-if="selectedCustomer" :title="selectedCustomer.name+' · 甲方客户档案'" :origin="customerOrigin" :busy="busy" @close="closeCustomer">
    <div class="customer-detail">
      <p v-if="error&&!editingContactId&&!customerEditOpen" role="alert" class="message error">{{error}}</p>
      <div v-if="selectedCustomer" class="related-card">
          <div class="section-heading"><h4>基本资料</h4><button v-if="can('customer:write')" class="secondary-button" :disabled="busy" @click="customerEditOpen=!customerEditOpen">{{customerEditOpen?'收起编辑':'编辑客户'}}</button></div>
          <dl class="archive-customer-fields">
            <div><dt>甲方名称</dt><dd>{{selectedCustomer.name||'—'}}</dd></div>
            <div><dt>统一社会信用代码</dt><dd>{{selectedCustomer.credit_code||'—'}}</dd></div>
            <div><dt>类型</dt><dd>{{customerTypeNames[selectedCustomer.customer_type]||'—'}}</dd></div>
            <div><dt>联系电话</dt><dd>{{selectedCustomer.phone||'—'}}</dd></div>
            <div><dt>负责人</dt><dd>{{selectedCustomer.owner_name||employees.find(e=>String(e.id)===String(selectedCustomer.owner_employee_id))?.full_name||(selectedCustomer.owner_employee_id?'已分配（姓名未加载）':'未分配')}}</dd></div>
            <div><dt>状态</dt><dd>{{customerStatusNames[selectedCustomer.status]||'未知'}}</dd></div>
            <div><dt>地址</dt><dd>{{selectedCustomer.address||'—'}}</dd></div>
            <div><dt>备注</dt><dd>{{selectedCustomer.notes||'—'}}</dd></div>
          </dl>
          <FormDialog :draft="customerEditForm" v-if="customerEditOpen" @discard="customerEditForm=$event" title="编辑甲方" :steps="['主体资料','联系与状态']" :busy="busy" :error="error" @clear-error="error=''" auto-open @close="customerEditOpen=false;error=''">
<template #default="{step,finish}"><form class="create-grid compact" @submit.prevent="finish(()=>saveCustomer())">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>甲方名称<input v-model.trim="customerEditForm.name" maxlength="240" required></label>
<label>统一社会信用代码<input v-model.trim="customerEditForm.creditCode" maxlength="32"></label>
<label>客户类型<select v-model="customerEditForm.customerType"><option value="enterprise">企业</option><option value="government">政府/事业单位</option><option value="individual">个人</option></select></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label>负责人<SearchSelect v-model="customerEditForm.ownerEmployeeId" :remote="can('employee:read')?employeeCandidates:undefined" empty-label="未分配" aria-label="选择员工" preserve-type placeholder="未分配" :options="employees.map(x=>({id:x.id,name:x.full_name}))"/></label>
<label>联系电话<input v-model.trim="customerEditForm.phone" maxlength="40" type="tel"></label>
<label>地址<input v-model.trim="customerEditForm.address" maxlength="500"></label>
<label>状态<select v-model="customerEditForm.status"><option value="active">正常</option><option value="disabled">停用</option></select></label>
<label>备注<input v-model="customerEditForm.notes"></label>
<button class="primary-button" :disabled="busy">保存客户资料</button>
</div>
</form></template></FormDialog>
          <h4>联系人</h4>
          <p v-if="!contacts.length" class="muted">{{can('customer:write')?'暂无联系人，可在下方添加。':'暂无联系人。'}}</p>
          <div v-for="x in contacts" :key="x.id" class="contact-row">
            <div class="contact-info">
              <div class="contact-name">
                <strong>{{x.name}}</strong>
                <span v-if="x.is_primary" class="erp-badge">主要联系人</span>
              </div>
              <div class="contact-meta">
                <span>{{x.position_name||'未填岗位'}}</span>
                <span>{{x.phone||'无电话'}}</span>
                <span v-if="x.email">{{x.email}}</span>
              </div>
            </div>
            <div v-if="can('customer:write')" class="contact-actions">
              <button type="button" class="secondary-button" :disabled="busy" @click="editContact(x)">编辑</button>
              <button type="button" class="secondary-button danger-button" :disabled="busy" @click="deleteContact(x)">删除</button>
            </div>
          </div>
          <FormDialog :draft="contactEdit" v-if="editingContactId" title="编辑联系人" :steps="['联系人资料']" :busy="busy" :error="error" @clear-error="error=''" auto-open @close="editingContactId=null;error=''">
<template #default="{step,finish}"><form class="create-grid compact" @submit.prevent="finish(()=>saveContact())">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>姓名<input v-model.trim="contactEdit.name" maxlength="160" required></label>
<label>岗位<input v-model.trim="contactEdit.positionName" maxlength="120"></label>
<label>电话<input v-model.trim="contactEdit.phone" maxlength="40" type="tel"></label>
<label>邮箱<input v-model.trim="contactEdit.email" maxlength="190"></label>
<label>备注<input v-model.trim="contactEdit.notes" maxlength="1000"></label>
<label class="inline-check"><input type="checkbox" v-model="contactEdit.isPrimary">主要联系人</label>
<button class="primary-button" :disabled="busy">保存联系人</button>
</div>
</form></template></FormDialog>
          <FormDialog :draft="forms.contact.value" @discard="forms.contact.value=$event" v-if="can('customer:write')" title="添加联系人" :steps="['联系人资料']" :busy="busy" :error="error" @clear-error="error=''">
<template #default="{step,finish}"><form class="create-grid compact" @submit.prevent="finish(()=>submit('contact'))">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>联系人姓名<input v-model.trim="forms.contact.value.name" maxlength="160" required></label>
<label>岗位<input v-model.trim="forms.contact.value.positionName" maxlength="120"></label>
<label>电话<input v-model.trim="forms.contact.value.phone" maxlength="40" type="tel"></label>
<label>邮箱<input v-model.trim="forms.contact.value.email" maxlength="190"></label>
<label class="inline-check"><input type="checkbox" v-model="forms.contact.value.isPrimary">主要联系人</label>
<button class="primary-button" :disabled="busy">添加联系人</button>
</div>
</form></template></FormDialog>
          <CustomerHistory :key="selectedCustomer.id" :customer-id="Number(selectedCustomer.id)" :permissions="props.permissions" :employees="employees" @open-contract="id=>{emit('navigate','business','contracts',id)}" @open-project="id=>{emit('navigate','business','projects',id)}" />
        </div>
    </div>
  </DirectoryDetail>
</DirectoryShell>
<div v-else class="business-layout">
    <div class="business-list panel">
      <div class="business-list-head"><div><h3>{{section==='projects'?typeTitles[serviceType]:config[section]?.title||'业务管理'}}</h3><p>统一维护业务主数据与关联记录</p></div><input v-model="q" placeholder="搜索名称或编号" @keyup.enter="load"><button class="secondary-button" @click="load">搜索</button></div>
      <div class="business-records">
        <button v-for="r in rows" :key="r.id" class="business-record" @click="section==='customers'?openCustomer(r.id):section==='projects'?openProject(r.id):section==='contracts'?openContract(r.id):section==='employees'?openEmployee(r.id):null">
          <b>{{r.name||r.full_name||r.title}}</b><small>{{r.customer_code||r.contract_no||r.project_no||''}}</small>
          <span>{{r.customer_name||r.organization_name||r.owner_name||''}}</span>
          <small v-if="section==='contracts'&&r.days_until_expiry!=null&&r.days_until_expiry<=30" :style="{color:r.days_until_expiry<0?'var(--erp-danger)':'var(--erp-warning)'}">{{r.days_until_expiry<0?'已到期 '+Math.abs(r.days_until_expiry)+' 天':r.days_until_expiry===0?'今日到期':'距到期 '+r.days_until_expiry+' 天'}}</small>
        </button>
        <p v-if="!rows.length" class="empty">暂无记录，使用下方表单创建第一条数据。</p>
      </div>
    </div>
    <div class="business-forms panel">
      <template v-if="section==='contracts'">
        <h3 v-if="can('contract:write')">新增合同</h3><FormDialog :draft="[forms.contract.value,contractFile]" @discard="forms.contract.value=$event[0];contractFile=$event[1]" v-if="can('contract:write')" title="新建合同" :steps="['合同基本信息','金额与履行日期','负责人、项目与原件']" :busy="busy" :error="error" @clear-error="error=''" save-label="保存合同">
<template #default="{step,finish}"><form class="create-grid" @submit.prevent="finish(()=>submit('contract'))">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>合同编号<input v-model="forms.contract.value.contractNo" required></label>
<label>合同名称<input v-model="forms.contract.value.title" required></label>
<label>客户<SearchSelect v-model="forms.contract.value.customerId" required empty-label="请选择客户" aria-label="请选择客户" preserve-type placeholder="请选择客户" :options="customers.map(x=>({id:x.id,name:x.name}))"/></label>
<label>合同类型<input v-model="forms.contract.value.contractType"></label>
<label>服务类型<select v-model="forms.contract.value.serviceType"><option value="maintenance">维护保养</option><option value="fire_inspection">消防检测</option><option value="fire_assessment">消防评定</option><option value="fire_evaluation">消防评估</option><option value="other">其他技术服务</option></select></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label>金额<input v-model="forms.contract.value.amount" type="text" inputmode="decimal" maxlength="19"></label>
<label>币种<input v-model="forms.contract.value.currency" maxlength="3"></label>
</div>
<div v-show="step===2" data-wizard-step="2" class="wizard-fields">
<label>负责人<SearchSelect v-model="forms.contract.value.ownerEmployeeId" empty-label="未分配" aria-label="选择员工" preserve-type placeholder="未分配" :options="employees.map(x=>({id:x.id,name:x.full_name}))"/></label>
<label v-if="can('project:read')">对应项目<SearchSelect v-model="forms.contract.value.existingProjectId" empty-label="自动创建新项目" aria-label="选择项目" preserve-type placeholder="自动创建新项目" :options="(projects.filter(p=>String(p.customer_id)===String(forms.contract.value.customerId)&&p.service_type===forms.contract.value.serviceType)).map(p=>({id:p.id,name:`${p.name} · ${p.project_no}`}))"/></label>
<FileDropzone v-if="can('file:upload')" class="wide" :key="fileKey" label="合同原件" :model-value="contractFile?[contractFile]:[]" accept=".pdf,.doc,.docx" hint="PDF / DOC / DOCX · DOCX 最大100 MB，其余25 MB" :max-bytes="100*1024*1024" :file-limit="file=>file.name.toLowerCase().endsWith('.docx')?100*1024*1024:25*1024*1024" :disabled="busy" @update:model-value="chooseContractFile"/>
<p class="muted">默认按合同名称、服务类型及日期自动创建项目；已有项目可直接关联，维保年度续签请从原项目办理。</p>
<button class="primary-button" :disabled="busy">{{busy?'正在保存…':'保存合同并建立项目'}}</button>
</div>
</form></template></FormDialog><div v-if="selectedContract" class="related-card">
          <div class="section-heading"><h4>合同详情 · {{selectedContract.contract_no}}</h4><button v-if="can('contract:write')" class="secondary-button" @click="contractEditOpen=!contractEditOpen">{{contractEditOpen?'收起编辑':'编辑合同'}}</button></div>
          <FormDialog :draft="contractEditForm" v-if="contractEditOpen" title="编辑合同" :steps="['基本信息','金额与日期','负责人和状态']" :busy="busy" :error="error" @clear-error="error=''" auto-open @close="contractEditOpen=false">
<template #default="{step,finish}"><form class="create-grid compact" @submit.prevent="finish(()=>saveContract())">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>合同名称<input v-model="contractEditForm.title" required></label>
<label>合同类型<input v-model="contractEditForm.contractType"></label>
<label>服务类型<select v-model="contractEditForm.serviceType"><option value="maintenance">维护保养</option><option value="fire_inspection">消防检测</option><option value="fire_assessment">消防评定</option><option value="fire_evaluation">消防评估</option><option value="other">其他技术服务</option></select></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label>合同金额<input v-model="contractEditForm.amount" type="text" inputmode="decimal" maxlength="19"></label>
<label>币种<input v-model="contractEditForm.currency" maxlength="3"></label>
</div>
<div v-show="step===2" data-wizard-step="2" class="wizard-fields">
<label>负责人<SearchSelect v-model="contractEditForm.ownerEmployeeId" empty-label="未分配" aria-label="选择员工" preserve-type placeholder="未分配" :options="employees.map(x=>({id:x.id,name:x.full_name}))"/></label>
<label>备注<input v-model="contractEditForm.notes"></label>
<button class="primary-button" :disabled="busy">保存合同资料</button>
</div>
</form></template></FormDialog><p>{{selectedContract.title}} · {{selectedContract.customer_name}}</p><p>合同金额：{{selectedContract.amount}} {{selectedContract.currency}}</p><div class="report-actions"><button v-if="can('customer:read')" class="secondary-button" @click="emit('navigate','business','customers',selectedContract.customer_id)">甲方档案</button><button v-if="can('contract:read')" class="secondary-button" @click="emit('navigate','partner-maintenance','links',selectedContract.id)">合同关联与附件</button></div><h4 v-if="can('project:read')">关联合同项目</h4><div v-if="can('project:read')" v-for="p in selectedContract.projects||[]" :key="p.id" class="log-line"><button class="secondary-button" @click="emit('navigate','business','projects',p.id,p.service_type)">{{p.project_no}} · {{p.name}}</button></div><h4>合同变更</h4><p v-for="x in contractAmendments" :key="x.id" class="log-line">{{x.amendment_no}} · {{x.title}} · {{x.previous_amount}} → {{x.revised_amount}} · {{x.status}}</p><FormDialog :draft="forms.amendment.value" @discard="forms.amendment.value=$event" v-if="can('contract:write')" title="登记合同变更" :steps="['变更信息','变更内容']" :busy="busy" :error="error" @clear-error="error=''">
<template #default="{step,finish}"><form class="create-grid compact" @submit.prevent="finish(()=>submit('amendment'))">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>变更编号<input v-model="forms.amendment.value.amendmentNo" required></label>
<label>变更名称<input v-model="forms.amendment.value.title" required></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label>变更后金额<input v-model="forms.amendment.value.revisedAmount" type="text" inputmode="decimal" maxlength="19" required></label>
<label>生效日期<input v-model="forms.amendment.value.effectiveOn" type="date"></label>
<label>变更说明<input v-model="forms.amendment.value.changeSummary" required></label>
<button class="primary-button" :disabled="busy">登记合同变更</button>
</div>
</form></template></FormDialog></div>
      </template>
      <template v-else-if="section==='projects'">
        <h3 v-if="can('project:write')">新增项目</h3>
        <button v-if="can('project:write')" type="button" class="primary-button" :disabled="projectReserving||busy" @click="beginProjectCreate">{{projectReserving?'正在预留编号…':'＋ 新建项目'}}</button>
        <FormDialog :draft="forms.project.value" v-if="projectCreateOpen" title="新建项目" :steps="['项目基本信息','人员与计划日期']" :busy="busy" :error="error" @clear-error="error=''" auto-open @close="closeProjectCreate">
<template #default="{step,finish}"><form class="create-grid" @submit.prevent="finish(()=>submit('project'))">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>项目编号<input :value="projectReservation?.number||''" disabled></label>
<label>项目名称<input v-model="forms.project.value.name" required></label>
<label>所属甲方<SearchSelect v-model="forms.project.value.customerId" :options="customers" placeholder="搜索甲方名称…" empty-label="暂不指定甲方" aria-label="搜索并选择项目甲方"/></label>
<label>初始关联合同（可选）<SearchSelect v-model="forms.project.value.contractId" empty-label="无合同项目" aria-label="选择合同" preserve-type placeholder="无合同项目" :options="(contracts.filter(c=>c.service_type===serviceType)).map(x=>({id:x.id,name:`${x.contract_no} · ${x.title}`}))"/></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label>项目负责人<SearchSelect v-model="forms.project.value.managerEmployeeId" empty-label="未分配" aria-label="选择员工" preserve-type placeholder="未分配" :options="(employees.filter(e=>e.employee_type==='engineer')).map(x=>({id:x.id,name:x.full_name}))"/></label>
<label>技术负责人<SearchSelect v-model="forms.project.value.technicalLeadEmployeeId" empty-label="未分配" aria-label="选择员工" preserve-type placeholder="未分配" :options="(employees.filter(e=>e.employee_type==='engineer')).map(x=>({id:x.id,name:x.full_name}))"/></label>
<label>计划开始<input v-model="forms.project.value.plannedStart" type="date"></label>
<label>计划结束<input v-model="forms.project.value.plannedEnd" type="date"></label>
<label>项目说明<input v-model="forms.project.value.description"></label>
<button class="primary-button" :disabled="busy">创建项目</button>
</div>
</form></template></FormDialog>
        <div v-if="selectedProject" class="related-card">
          <div class="section-heading"><h4>{{selectedProject.name}} · 项目档案</h4><button v-if="can('project:write')" class="secondary-button" @click="projectEditOpen=!projectEditOpen">{{projectEditOpen?'收起编辑':'编辑项目'}}</button></div>
          <FormDialog :draft="projectEditForm" v-if="projectEditOpen" title="编辑项目" :steps="['项目与负责人','计划与状态']" :busy="busy" :error="error" @clear-error="error=''" auto-open @close="projectEditOpen=false">
<template #default="{step,finish}"><form class="create-grid compact" @submit.prevent="finish(()=>saveProject())">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>项目名称<input v-model="projectEditForm.name" required></label>
<label>项目负责人<SearchSelect v-model="projectEditForm.managerEmployeeId" empty-label="未分配" aria-label="选择员工" preserve-type placeholder="未分配" :options="(employees.filter(e=>e.employee_type==='engineer')).map(x=>({id:x.id,name:x.full_name}))"/></label>
<label>技术负责人<SearchSelect v-model="projectEditForm.technicalLeadEmployeeId" empty-label="未分配" aria-label="选择员工" preserve-type placeholder="未分配" :options="(employees.filter(e=>e.employee_type==='engineer')).map(x=>({id:x.id,name:x.full_name}))"/></label>
<label>所属甲方<SearchSelect v-model="projectEditForm.customerId" :options="customers" placeholder="搜索甲方名称…" empty-label="暂不指定甲方" aria-label="搜索并选择项目甲方"/></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label>计划开始<input v-model="projectEditForm.plannedStart" type="date" :disabled="!!selectedProject.auto_from_contract"></label>
<label>计划结束（可选）<input v-model="projectEditForm.plannedEnd" type="date" :disabled="!!selectedProject.auto_from_contract"></label>
<p v-if="selectedProject.auto_from_contract" class="muted">项目计划日期随对应合同维护。</p>
<label>项目状态<select v-model="projectEditForm.status"><option value="planned">计划中</option><option value="in_progress">进行中</option><option value="paused">暂停</option><option value="completed">已完成</option><option value="cancelled">已取消</option></select></label>
<label>项目说明<input v-model="projectEditForm.description"></label>
<button class="primary-button" :disabled="busy">保存项目</button>
</div>
</form></template></FormDialog>
          <p>编号：{{selectedProject.project_no}} · 甲方：{{selectedProject.customer_name||'暂未指定'}}</p>
          <p>状态：{{selectedProject.status}} · 负责人：{{selectedProject.manager_name||'未分配'}} · 技术负责人：{{selectedProject.technical_lead_name||'未分配'}}</p>
          <p>{{selectedProject.description||'暂无项目说明'}}</p>
          <div class="report-actions">
            <button v-if="can('customer:read')" class="secondary-button" @click="emit('navigate','business','customers',selectedProject.customer_id)">甲方档案</button>
            <button v-if="selectedProject.service_type==='maintenance'&&can('maintenance:read')" class="secondary-button" @click="emit('navigate','partner-maintenance','maintenance',selectedProject.id)">维护保养</button>
            <button v-if="can('project:write')" class="secondary-button" @click="emit('navigate','partner-maintenance','leadership',selectedProject.id)">项目人员</button>
            <button v-if="selectedProject.service_type!=='maintenance'&&can('service:read')" class="secondary-button" @click="emit('navigate','service-workflow',null,selectedProject.id)">技术服务交付</button>
          </div><h4 v-if="can('contract:read')">关联合同历史</h4>
          <template v-if="can('contract:read')"><div v-for="contract in selectedProject.contracts||[]" :key="contract.id" class="log-line"><button class="secondary-button" @click="emit('navigate','business','contracts',contract.id)">{{contract.contract_no}} · {{contract.title}}</button> · {{contract.relation_type}}</div></template>
          <p v-if="can('contract:read')&&!selectedProject.contracts?.length" class="empty">当前尚未关联合同，可在合同管理中建立合同关系。</p>
          <LegacyProjectDocuments v-if="can('project:read')&&can('report:read')" :key="selectedProject.id" :project-id="Number(selectedProject.id)" :permissions="props.permissions" />
          <h4>项目动态</h4>
          <p v-for="x in projectLogs" :key="x.id" class="log-line">{{x.created_at}} · {{x.actor_name||'系统'}} · {{x.content}}</p>
          <p v-if="!projectLogs.length" class="empty">暂无项目动态</p>
          <p class="muted">现场到场、整改问题、照片和报告请在「技术服务交付」中管理；本页只维护项目基础档案。</p>
        </div>
      </template>
    </div>
  </div>
</section>
</template>
<style scoped>
.customer-page,.customer-detail,.business-layout,input{font-variant-numeric:tabular-nums}
input[inputmode="decimal"]{text-align:right}
@media(prefers-reduced-motion:reduce){.customer-table tbody tr{transition:none}}
@media(max-width:767.98px){button,input:not([type="checkbox"]),select,.inline-check{min-height:44px}}
.customer-page{min-height:calc(100dvh - 142px);padding:24px;display:flex;flex-direction:column;gap:22px}
.customer-toolbar{display:flex;justify-content:space-between;align-items:center;gap:16px;flex-wrap:wrap}
.customer-toolbar h3{font-size:19px;margin:0 0 6px}
.customer-toolbar p{font-size:13px;color:var(--erp-muted);margin:0}
.customer-actions{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.customer-actions input{border:1px solid var(--erp-border);padding:11px 13px;border-radius:10px;min-width:240px;background:var(--erp-surface);color:var(--erp-text);font:inherit}
.customer-actions :deep(.wizard-trigger){margin:0}
.customer-table{width:100%;min-width:920px;table-layout:fixed;border-collapse:separate;border-spacing:0}
.customer-table th,.customer-table td{padding:11px 9px;text-align:left;vertical-align:middle;font-size:12px}
.customer-table th{white-space:nowrap}
.customer-table tbody tr{transition:background-color var(--erp-motion-fast)}
.customer-table tbody tr:hover{background:var(--erp-subtle)}
.customer-ellipsis{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.customer-col-action{position:sticky;right:0;width:104px;background:var(--erp-surface);text-align:center!important;white-space:nowrap;z-index:1;box-shadow:-6px 0 12px -10px var(--erp-border)}
.customer-table th.customer-col-action{background:var(--erp-subtle);z-index:2}
.customer-table tbody tr:hover .customer-col-action{background:var(--erp-subtle)}
.customer-name{display:flex;align-items:center;gap:10px;min-width:0}
.customer-name-text{display:grid;gap:3px;min-width:0}
.customer-name b{font-size:12px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.customer-name small{font-size:11px;color:var(--erp-muted);overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.customer-avatar{width:34px;height:34px;flex:0 0 34px;display:grid;place-items:center;background:var(--erp-accent-soft);color:var(--erp-accent);border-radius:12px;font-weight:700}
.customer-status{display:inline-block;padding:5px 9px;border-radius:7px;background:var(--erp-accent-soft);color:var(--erp-accent);font-size:11px}
.customer-status.disabled{background:var(--erp-subtle);color:var(--erp-muted)}
.customer-empty{text-align:center;padding:70px 12px;color:var(--erp-muted)}
.customer-empty p{font-size:13px}
.customer-detail{padding:20px 26px}
.customer-detail .related-card{border-top:0;margin-top:0;padding-top:0}
.customer-detail .section-heading{display:flex;align-items:center;justify-content:space-between;gap:10px;margin-bottom:16px}
.customer-detail h4{margin:12px 0;font-size:14px}
.contact-row,.contact-name,.contact-meta,.contact-actions{display:flex;align-items:center;flex-wrap:wrap;gap:8px}
.contact-row{padding:12px 0;border-top:1px solid var(--erp-divider)}
.contact-info{flex:1 1 16rem;min-width:0;overflow-wrap:anywhere}
.contact-meta{margin-top:4px;gap:4px 12px;color:var(--erp-muted);font-size:.875rem}
.contact-actions{margin-left:auto}
.contact-actions button{min-height:32px}
@media(max-width:767.98px){
 .contact-actions{width:100%}
 .contact-actions button{flex:1;min-height:44px}
}
@media(max-width:767.98px){
 .business-module,.customer-page{grid-template-columns:minmax(0,1fr);min-width:0;max-width:100%}
 .customer-page{padding:12px;min-height:auto;gap:14px}
 .customer-actions{width:100%;min-width:0;display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px}
 .customer-actions input{min-width:0;max-width:none;width:100%;box-sizing:border-box}
 .customer-actions :deep(.wizard-trigger){display:none!important}
 .customer-detail{padding:16px}
}
</style>
