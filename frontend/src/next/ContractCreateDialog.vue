<script setup>
import {computed,onBeforeUnmount,onMounted,ref,watch} from 'vue'
import {api} from './api'
import {activeCustomerCandidates,partnerCandidates} from './remoteCandidates'
import {projectServices,technicalServiceLabels} from './project-services.mjs'
import { similarProjects, matchSummary } from './project-match.mjs'
import FormDialog from './FormDialog.vue'
import SearchSelect from './SearchSelect.vue'
import FileDropzone from './FileDropzone.vue'
import SimilarProjectConfirmModal from './SimilarProjectConfirmModal.vue'

const props=defineProps({
 permissions:{type:Array,default:()=>[]},
 initialServiceType:{type:String,default:'maintenance'},
 customers:{type:Array,default:()=>[]},
 partners:{type:Array,default:()=>[]}
})
const emit=defineEmits(['close','created','customer-created','partner-created'])
const can=p=>props.permissions.includes(p)
const serviceCategories=[{id:'maintenance',name:'维护保养',prefix:'ZJWB'},{id:'fire_inspection',name:'消防检测',prefix:'ZJJC'},{id:'fire_assessment',name:'消防评定',prefix:'ZJPD'},{id:'fire_evaluation',name:'消防评估',prefix:'ZJPG'},{id:'other',name:'其他服务',prefix:'ZJFW'}]
const serviceNames={maintenance:'维护保养',...technicalServiceLabels}
const selectedServiceTypes=ref([serviceCategories.some(t=>t.id===props.initialServiceType)?props.initialServiceType:'maintenance'])
const busy=ref(false),error=ref(''),files=ref([])
const uploadedFileIds=new WeakMap()
const numberReservation=ref(null),reservingNumber=ref(false),numberExpired=ref(false),renewedNumber=ref('')
const customerCreateOpen=ref(false),partnerCreateOpen=ref(false),creatingRelated=ref(false)
const relatedError=ref('')
const newCustomer=ref({name:'',creditCode:'',customerType:'enterprise',phone:'',address:''})
const newPartner=ref({name:'',contact:'',region:''})
let disposed=false
const blank=()=>({title:'',externalContractNo:'',customerId:'',partnerId:'',amount:'0',links:{}})
const form=ref(blank())
const contractNumberType=computed(()=>selectedServiceTypes.value.length>1?'comprehensive':selectedServiceTypes.value[0]||'maintenance')
const numberMode=ref('auto'),manualContractNo=ref('')
const generatedHint=computed(()=>numberMode.value==='manual'?manualContractNo.value:numberReservation.value?.number||'')
const prefix=computed(()=>(serviceCategories.find(t=>t.id===contractNumberType.value)?.prefix||'ZJZH')+'-'+new Date().getFullYear()+'-')
const reserveNumber=serviceType=>api('/business/number-reservations',{method:'POST',body:JSON.stringify({serviceType,purpose:'contract'})})
async function releaseNumberReservation(reservation=numberReservation.value){
 if(!reservation?.id)return
 try{await api('/business/number-reservations/'+encodeURIComponent(reservation.id),{method:'DELETE'})}catch{}
}
let generation=0
function releaseCurrent(){
 const current=numberReservation.value
 numberReservation.value=null
 return releaseNumberReservation(current)
}
function dispose(){
 disposed=true
 generation++
 releaseCurrent()
}
onBeforeUnmount(dispose)
function closeCreate(){
 dispose()
 emit('close')
}
async function refreshNumber(){
 const request=++generation
 const renewing=numberExpired.value
 renewedNumber.value=''
 error.value=''
 reservingNumber.value=numberMode.value==='auto'
 const releasing=releaseCurrent()
 if(!reservingNumber.value){
  numberExpired.value=false
  return
 }
 try{
  await releasing
  if(request!==generation)return
  const next=await reserveNumber(contractNumberType.value)
  if(request!==generation)return releaseNumberReservation(next)
  numberReservation.value=next
  numberExpired.value=false
  if(renewing)renewedNumber.value=next.number
 }catch(e){if(request===generation)error.value=e.message}
 finally{if(request===generation)reservingNumber.value=false}
}
watch([numberMode,contractNumberType],refreshNumber,{flush:'sync'})
function toggleServiceType(type){
 const selected=selectedServiceTypes.value
 const next=selected.includes(type)?selected.filter(t=>t!==type):[...selected,type]
 if(next.length)selectedServiceTypes.value=next
}

const checked=ref(null),checking=ref(false)
let pendingCheck
watch([manualContractNo,numberMode],()=>{
 checked.value=null
 pendingCheck=null
 checking.value=false
},{flush:'sync'})
function checkNumber(){
 if(pendingCheck)return pendingCheck
 const number=manualContractNo.value
 if(!number)return false
 checking.value=true
 const task=api('/business/number-reservations/check?purpose=contract&number='+encodeURIComponent(number))
  .then(result=>{
   if(task!==pendingCheck)return false
   const title=result.conflictTitle
   let message=result.message||'编号已被占用'
   if(title&&!message.includes(title))message+='（'+title+'）'
   checked.value={available:result.available,message:result.available?'该编号可用':message}
   return result.available
  }).catch(e=>{
   if(task===pendingCheck)checked.value={available:false,message:e.message}
   return false
  }).finally(()=>{
   if(task===pendingCheck){pendingCheck=null;checking.value=false}
  })
 pendingCheck=task
 return task
}

const projects=ref([]),loadingProjects=ref(false),projectError=ref('')
async function loadProjects(){
 if(!can('project:read'))return
 loadingProjects.value=true
 projectError.value=''
 try{projects.value=await api('/business/project-candidates')}
 catch(e){projectError.value=e.message}
 finally{loadingProjects.value=false}
}
onMounted(()=>{refreshNumber();loadProjects()})
const reviewGroups=ref([])
const choices=computed(()=>selectedServiceTypes.value.map(type=>{
 const eligible=projects.value.filter(p=>projectServices(p).some(s=>s.service_type===type) && projectServices(p).every(s=>selectedServiceTypes.value.includes(s.service_type)) && (type==='maintenance'
   ? form.value.customerId && String(p.customer_id)===String(form.value.customerId)
   : !p.linked && (!p.customer_id || !form.value.customerId || String(p.customer_id)===String(form.value.customerId))))
 const pool=type==='maintenance'&&!form.value.customerId ? projects.value : eligible
 const similar=similarProjects(form.value.title,pool,type)
 const linked=eligible.find(p=>String(p.id)===form.value.links[type])
 return {type,eligible,similar,linked}
}))
const projectNo=(p,type)=>projectServices(p).find(n=>n.service_type===type)?.project_no||p.project_no
const lockedLinks=ref({})
function unlink(type){
 const id=form.value.links[type]
 if(!id)return
 for(const [key,value] of Object.entries(form.value.links)){
  if(value!==id)continue
  delete form.value.links[key]
  delete lockedLinks.value[key]
 }
}
function chooseProject(type,id){
 if(!id)return unlink(type)
 const project=choices.value.find(c=>c.type===type)?.eligible.find(p=>String(p.id)===id)
 if(!project)return
 if(project.customer_id&&!form.value.customerId)form.value.customerId=String(project.customer_id)
 for(const {service_type:key} of projectServices(project)){
  unlink(key)
  form.value.links[key]=id
  lockedLinks.value[key]=form.value.title
 }
}
watch([selectedServiceTypes,()=>form.value.customerId],()=>{
 for(const type of Object.keys(form.value.links)){
  if(!choices.value.some(c=>c.type===type&&c.linked))unlink(type)
 }
})

async function createRelated(kind,fields,choose){
 const customer=kind==='customer'
 const name=fields.name.trim()
 if(creatingRelated.value||busy.value||!can(kind+':write'))return false
 creatingRelated.value=true
 const feedback=choose?error:relatedError
 feedback.value=''
 try{
  if(!name||name.length>240)throw new Error('请输入 1 至 240 个字符的名称')
  let row
  if(customer){
   const matches=await api('/business/customers?q='+encodeURIComponent(name))
   const same=matches.filter(c=>c.name.trim().toLowerCase()===name.toLowerCase())
   row=same.find(c=>c.status==='active')
   if(!row&&same.length)throw new Error('同名甲方已停用，请先在甲方管理中启用')
  }
  if(!row){
   row=await api('/business/'+kind+'s',{method:'POST',body:JSON.stringify({...fields,name})})
   emit(kind+'-created',row)
  }
  if(choose)choose(row)
  else form.value[kind+'Id']=String(row.id)
 }catch(e){feedback.value=e.message;return false}
 finally{creatingRelated.value=false}
}
const createCustomer=()=>createRelated('customer',newCustomer.value)
const createPartner=()=>createRelated('partner',newPartner.value)

async function save(confirmed=false){
 if(busy.value||creatingRelated.value||loadingProjects.value||projectError.value)return false
 busy.value=true
 error.value=''
 try{
  const manual=numberMode.value==='manual'
  if(manual){
   if(!manualContractNo.value)throw new Error('请输入线下合同编号')
   if((checking.value||!checked.value?.available)&&!await checkNumber())return false
  }else if(numberExpired.value||!numberReservation.value?.id){
   throw new Error('请先重新预留编号并核对。')
  }
  if(!confirmed){
   reviewGroups.value=choices.value.filter(c=>c.similar.length&&!form.value.links[c.type])
    .map(({type,eligible,similar})=>({type,label:serviceNames[type],eligible,matches:similar}))
   if(reviewGroups.value.length)return false
  }
  const actions=choices.value.map(({type,linked,similar})=>{
   const label=serviceNames[type]
   if(linked)return label+'将关联已有项目，沿用编号 '+projectNo(linked,type)+' · '+linked.name
   const summary=type==='maintenance'?'':'\n'+matchSummary(similar,can('project:read'))
   return label+(type==='maintenance'?'将单独新建维保项目并分配编号':'将纳入本次新建的一份技术服务项目并分配该类别编号')+summary
  })
  if(!confirmed&&!window.confirm(['确认保存合同《'+form.value.title+'》？',...actions,'如需修改关联，请取消并返回核对。'].join('\n\n')))return false
  const fileIds=[]
  for(const file of files.value){
   if(!uploadedFileIds.has(file)){
    const fd=new FormData()
    fd.append('file',file)
    uploadedFileIds.set(file,(await api('/files',{method:'POST',body:fd})).id)
   }
   fileIds.push(uploadedFileIds.get(file))
  }
  const numbering=manual?{manualContractNo:manualContractNo.value}:{numberReservationId:numberReservation.value.id}
  const {links,...fields}=form.value
  const existingProjectIds=[...new Set(selectedServiceTypes.value.map(t=>links[t]).filter(Boolean).map(String))]
  const body={...fields,existingProjectIds,serviceTypes:selectedServiceTypes.value,serviceType:contractNumberType.value,fileIds,...numbering}
  for(const key of Object.keys(body))if(body[key]==='')body[key]=null
  const awaitingCustomer=!form.value.customerId
  const created=await api('/business/contracts',{method:'POST',body:JSON.stringify(body)})
  const existingIds=new Set(existingProjectIds)
  const actualIds=[...new Set((created.projectIds||[]).map(String))]
  const existingCount=actualIds.filter(id=>existingIds.has(id)).length
  const createdCount=actualIds.length-existingCount
  numberReservation.value=null
  emit('created',{contract:created,existingCount,createdCount,awaitingCustomer})
 }catch(e){
  if(numberMode.value==='auto'&&e.status===409&&/编号预留已过期/.test(e.message)){
   numberExpired.value=true
   renewedNumber.value=''
   error.value='编号预留已过期。已保留填写内容，请重新预留编号，核对后再保存。'
  }else{
   if(numberMode.value==='manual')checked.value=null
   error.value=e.message
  }
  return false
 }finally{busy.value=false}
}
</script>
<template>
<FormDialog title="新建合同" :steps="['新建合同']" save-label="创建合同" auto-open
 :draft="[form, selectedServiceTypes, files, numberMode, manualContractNo]"
 :busy="busy||creatingRelated||reservingNumber" :error="error" @clear-error="error=''" @close="closeCreate">
 <template #default="{finish}">
 <form class="contract-create" @submit.prevent="finish(save)">
  <fieldset class="wizard-fields block" :disabled="busy||creatingRelated||reservingNumber" data-wizard-step="0">
   <legend>合同信息与编号</legend>
    <div class="wide"><label>消防服务类型（可多选）</label><div class="contract-service-picker"><button v-for="t in serviceCategories" :key="t.id" type="button" class="contract-service-option" :class="{selected:selectedServiceTypes.includes(t.id)}" :aria-pressed="selectedServiceTypes.includes(t.id)" :disabled="busy||creatingRelated||reservingNumber" @click="toggleServiceType(t.id)">{{t.name}}<span>{{selectedServiceTypes.includes(t.id)?'✓':'＋'}}</span></button></div><p class="muted">自动领号时，选择一种服务使用对应业务编号；选择多种服务时自动使用综合合同编号 ZJZH。</p></div>
   <div class="modes" role="group" aria-label="合同编号模式">
    <button type="button" :aria-pressed="numberMode==='auto'" @click="numberMode='auto'">自动领号</button>
    <button type="button" :aria-pressed="numberMode==='manual'" @click="numberMode='manual'">指定线下已用编号</button>
   </div>
   <div v-if="numberMode==='auto'" class="number">
    <label>系统合同编号<input :value="reservingNumber?'预留中…':generatedHint" disabled></label>
    <p v-if="renewedNumber" role="status">已重新预留：{{renewedNumber}}，请核对后再保存。</p>
    <p v-if="numberExpired" role="status">草稿已保留。重新预留后，请核对新编号再保存。</p>
    <button v-if="!reservingNumber&&(numberExpired||!numberReservation)" type="button" class="secondary-button" @click="refreshNumber">重新预留编号</button>
   </div>
   <div v-else class="number">
    <label>线下合同编号<input required :value="manualContractNo" autocomplete="off" placeholder="可填写往年或自定义编号"
     @input="manualContractNo=$event.target.value=$event.target.value.trim().toUpperCase()" @blur="checkNumber"></label>
    <div class="actions">
     <button type="button" class="secondary-button" @mousedown.prevent @click="manualContractNo=prefix">填入前缀 {{prefix}}</button>
     <button type="button" class="secondary-button" :disabled="!manualContractNo||checking" @mousedown.prevent @click="checkNumber">{{checking?'查重中…':'查重'}}</button>
     <span v-if="checked&&!checking" role="status" :class="checked.available?'ok':'conflict'">{{checked.message}}</span>
    </div>
   </div>
   <label class="wide">合同名称<input v-model.trim="form.title" required maxlength="240" autocomplete="off"></label>
   <label>合同金额<input v-model="form.amount" type="number" min="0" step="0.01" required></label>
   <label>其他编号（选填）<input v-model.trim="form.externalContractNo" maxlength="160" placeholder="甲方指定的合同编号"></label>
   <div class="wide"><label>甲方</label><div class="contract-select-with-action"><SearchSelect v-model="form.customerId" :remote="can('customer:read')?activeCustomerCandidates:undefined" :options="customers" placeholder="输入甲方名称搜索…" empty-label="暂不指定甲方" aria-label="搜索并选择甲方">
     <template #no-results="{query,choose}">
      <button v-if="query&&can('customer:write')" type="button" class="secondary-button" :disabled="creatingRelated" @mousedown.prevent @click="createRelated('customer',{name:query},choose)">直接新建“{{query}}”</button>
      <span v-else>没有匹配的结果</span>
     </template>
    </SearchSelect>
    <button v-if="can('customer:write')" type="button" class="secondary-button" @click="relatedError='';customerCreateOpen=true">＋ 详细新建</button></div></div>
   <div v-if="can('partner:read')" class="wide"><label>中间人（选填）</label><div class="contract-select-with-action"><SearchSelect v-model="form.partnerId" :remote="can('partner:read')?partnerCandidates:undefined" :options="partners" placeholder="输入中间人姓名搜索…" empty-label="无（公司自主签订）" aria-label="搜索并选择中间人">
     <template #no-results="{query,choose}">
      <button v-if="query&&can('partner:write')" type="button" class="secondary-button" :disabled="creatingRelated" @mousedown.prevent @click="createRelated('partner',{name:query},choose)">直接新建“{{query}}”</button>
      <span v-else>没有匹配的结果</span>
     </template>
    </SearchSelect>
    <button v-if="can('partner:write')" type="button" class="secondary-button" @click="relatedError='';partnerCreateOpen=true">＋ 详细新建</button></div></div>
   <p class="wide muted">甲方可以暂不指定，合同及对应项目仍会立即创建；之后补充或修改甲方时，关联项目会自动同步。中间人不选择时，合同记录为公司自主签订。</p>
  </fieldset>
  <fieldset class="wizard-fields block" :disabled="busy||creatingRelated">
   <legend>项目联动</legend>
   <p v-if="!can('project:read')" class="muted">无权查看已有项目，未进行重复检查。</p>
   <p v-else-if="loadingProjects" role="status">正在加载已有项目…</p>
   <div v-else-if="projectError" role="alert">{{projectError}} <button type="button" class="secondary-button" @click="loadProjects">重试</button></div>
   <template v-else>
    <div v-for="{type,eligible,similar,linked} in choices" :key="type" class="project">
     <div v-if="linked" class="linked">
      <strong>{{serviceNames[type]}} · {{linked.name}} · 沿用编号 {{projectNo(linked,type)}}</strong>
      <p v-if="lockedLinks[type]!==form.title" role="status">合同名称已修改，已保留你选择的关联项目，请核对是否仍匹配</p>
      <button type="button" class="secondary-button" @click="unlink(type)">取消关联</button>
     </div>
     <template v-else>
      <p class="muted">{{type==='maintenance'?'保存后将自动新建 1 个维护保养项目并分配编号':serviceNames[type]+'将纳入同一个新建技术服务项目并分配该类别编号'}}</p>
     <template v-if="similar.length">
      <p v-if="type==='maintenance'&&!form.customerId" class="muted">请先选择相同甲方，再关联维保项目。</p>
      <p v-else class="muted">关联后保留原项目和编号。合同未填甲方时，将沿用所选项目的甲方。</p>
      <strong>发现相似的{{serviceNames[type]}}项目，是否关联并沿用编号？</strong>
      <button v-for="p in similar" :key="p.id" :disabled="type==='maintenance'&&!form.customerId" type="button" class="contract-project-row" @click="chooseProject(type,String(p.id))">
       <b>{{projectNo(p,type)}} · 相似度 {{p.matchScore}}%</b><span>{{p.name}} · {{p.customer_name||'甲方待定'}}</span>
       <small>选择关联</small>
      </button>
     </template>
     </template>
     <label>{{serviceNames[type]}} · 关联已有项目
      <SearchSelect :model-value="form.links[type]??(similar.length?'pending':'')" :disabled="type==='maintenance'&&!form.customerId" @change="chooseProject(type,$event)" empty-label="新建项目并分配编号" aria-label="新建项目并分配编号" preserve-type placeholder="新建项目并分配编号" :options="[...(similar.length?[{id:'pending',name:'请选择关联项目或新建',disabled:true}]:[]),...(eligible).map(p=>({id:String(p.id),name:`${projectNo(p,type)} · ${p.name} · ${p.customer_name||'甲方待定'}`}))]"/>
     </label>
    </div>
   </template>
  </fieldset>
  <fieldset class="wizard-fields block" :disabled="busy">
   <legend>附件与补充</legend>
   <FileDropzone camera v-if="can('file:upload')" class="wide" label="合同附件" v-model="files" :multiple="true" :max-files="10" accept=".pdf,.doc,.docx,.jpg,.jpeg,.png" hint="最多10个文件；单文件默认25 MB，DOCX最大100 MB" :max-bytes="25*1024*1024" :file-limit="file=>file.name.toLowerCase().endsWith('.docx')?100*1024*1024:25*1024*1024" :disabled="busy"/>
   <p v-if="files.length===0" class="muted">未上传扫描件也可先保存，合同列表将标黄“缺附件”方便后续补传。</p>
   <p class="muted">各项目的执行计划在项目管理中单独维护。</p>
  </fieldset>
  <button type="submit" class="primary-button" :disabled="busy||reservingNumber||loadingProjects||!!projectError">创建合同</button>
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
</template>

<style scoped>
.block{grid-column:1/-1;margin:0;padding:16px;border:1px solid var(--erp-border);border-radius:12px;background:var(--erp-surface);color:var(--erp-text);min-inline-size:0;overflow-wrap:anywhere}
.block legend{padding:0 8px;font-size:1.125rem;font-weight:600}
.block p{margin:0;font-size:.875rem;line-height:1.6}
.block .muted{color:var(--erp-muted);font-size:.8125rem}
.contract-service-picker,.modes,.actions,.contract-select-with-action{display:flex;align-items:center;flex-wrap:wrap;gap:8px;margin-top:8px}
.contract-select-with-action>:first-child{flex:1 1 180px;min-width:0}
.contract-service-option,.modes button,.contract-project-row{padding:8px 12px;border:1px solid var(--erp-control-border);border-radius:8px;color:var(--erp-text);background:var(--erp-surface);cursor:pointer;min-height:38px}
.contract-service-option{border-radius:24px;margin-bottom:8px}
.contract-service-option span{margin-left:8px}
.block button[aria-pressed=true],.contract-project-row,.linked{background:var(--erp-accent-soft);color:var(--erp-accent);border-color:var(--erp-accent)}
.project,.number,.linked,.contract-project-row{display:grid;gap:8px;min-width:0}
.linked,.contract-project-row{padding:12px;border-radius:8px;text-align:left;justify-items:start}
.linked p{color:var(--erp-muted)}
.contract-project-row:disabled{cursor:default;color:var(--erp-muted)}
.contract-create .number input{font-family:ui-monospace,Consolas,monospace!important}
.contract-create input[type=number]{text-align:right;font-variant-numeric:tabular-nums}
.ok,.conflict{padding:4px 8px;border-radius:8px;font-size:.875rem}
.ok{color:var(--erp-success);background:var(--erp-success-soft)}
.conflict{color:var(--erp-danger);background:var(--erp-danger-soft)}
@media(max-width:767px){
 .block{grid-template-columns:minmax(0,1fr);padding:12px;gap:12px}
 .block button,.block :deep(input),.block :deep(select){min-height:44px}
 .contract-select-with-action{display:grid;grid-template-columns:minmax(0,1fr)}
}
</style>
