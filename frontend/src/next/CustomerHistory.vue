<script setup>
import {activeEmployeeCandidates} from './remoteCandidates'
import SearchSelect from './SearchSelect.vue'
import FormDialog from './FormDialog.vue'
import DatePicker from './DatePicker.vue'
import { computed,onBeforeUnmount,ref,watch } from 'vue'
import { api } from './api'
const props=defineProps({customerId:{type:Number,required:true},permissions:{type:Array,default:()=>[]},employees:{type:Array,default:()=>[]}})
const emit=defineEmits(['open-project','open-contract'])
const can=p=>props.permissions.includes(p)
const types=computed(()=>[
  {key:'contracts',label:'合同',permission:'contract:read'},
  {key:'projects',label:'项目',permission:'project:read'},
  {key:'visits',label:'技术服务出勤',permission:'service:visit:read'},
  {key:'maintenance',label:'维保出勤',permission:'maintenance:read'},
  {key:'repairs',label:'维修记录',permission:'repair:read'},
  {key:'reports',label:'报告',permission:'report:read'},
  {key:'deliveries',label:'报告交付',permission:'delivery:read'}
].filter(t=>can(t.permission)))
const kind=ref(''),rows=ref([]),offset=ref(0),more=ref(false),loading=ref(false),busy=ref(false),error=ref(''),notice=ref('')
const limit=50
const ownProjects=ref([]),projectLoading=ref(false),projectError=ref('')
let projectSeq=0
async function loadProjectOptions(){
  const seq=++projectSeq,customerId=props.customerId,options=new Map()
  ownProjects.value=[];projectError.value='';projectLoading.value=true
  try{
    const limit=200
    for(let offset=0;;offset+=limit){
      const r=await api('/business/customers/'+customerId+'/history/projects?limit='+limit+'&offset='+offset)
      if(seq!==projectSeq||customerId!==props.customerId||!writeRepair.value)return
      if(!Array.isArray(r.rows)||r.hasMore&&r.rows.length!==limit)throw new Error('项目候选分页响应无效')
      for(const item of r.rows)options.set(item.id,item)
      if(!r.hasMore)break
    }
    ownProjects.value=[...options.values()]
  }catch(e){if(seq===projectSeq)projectError.value=e.message}
  finally{if(seq===projectSeq)projectLoading.value=false}
}
function invalidateProjects(){++projectSeq;projectLoading.value=false;projectError.value='';ownProjects.value=[]}
onBeforeUnmount(()=>{invalidateProjects();++sequence;++editSeq})

const writeRepair=computed(()=>can('repair:read')&&can('repair:write')&&can('project:read')&&can('employee:read'))
const editor=ref(false),editingId=ref(null)
const initial=()=>({projectId:'',repairDate:new Date().toLocaleDateString('sv-SE'),title:'',description:'',resultSummary:'',employeeIds:[]})
const form=ref(initial())
let sequence=0,editSeq=0
function closeRepair(){++editSeq;editor.value=false;editingId.value=null;form.value=initial();error.value=''}
async function load(nextOffset=0){
  const seq=++sequence
  ++editSeq;error.value='';loading.value=false
  rows.value=[];more.value=false;offset.value=nextOffset
  if(!types.value.some(x=>x.key===kind.value)){kind.value=types.value[0]?.key||''}
  if(!kind.value)return
  loading.value=true;error.value=''
  try{
    const r=await api('/business/customers/'+props.customerId+'/history/'+kind.value+'?limit='+limit+'&offset='+nextOffset)
    if(seq!==sequence)return
    rows.value=r.rows;more.value=r.hasMore
  }catch(e){if(seq===sequence)error.value=e.message}
  finally{if(seq===sequence)loading.value=false}
}
function select(key){invalidateProjects();kind.value=key;closeRepair();notice.value='';load(0);if(key==='repairs'&&writeRepair.value)void loadProjectOptions()}
function startRepair(){if(busy.value||!writeRepair.value)return;closeRepair();notice.value='';editor.value=true;error.value=''}
async function editRepair(row){
  if(busy.value||!writeRepair.value)return
  const customerId=props.customerId,seq=++editSeq
  notice.value=''
  error.value=''
  try{
    const r=await api('/business/customers/'+customerId+'/repairs/'+row.id)
    if(customerId!==props.customerId||seq!==editSeq||!writeRepair.value)return
    editingId.value=row.id
    form.value={projectId:r.project_id,repairDate:r.repair_date,title:r.title,description:r.description,resultSummary:r.result_summary||'',employeeIds:r.employeeIds||[]}
    editor.value=true
  }catch(e){if(seq===editSeq)error.value=e.message}
}
async function saveRepair(){
  if(busy.value||!editor.value||!writeRepair.value)return false
  const seq=editSeq
  const {projectId,repairDate,title,description,employeeIds}=form.value
  if(!ownProjects.value.some(p=>Number(p.id)===Number(projectId)))error.value='请选择本甲方的项目'
  else if(!/^\d{4}-\d{2}-\d{2}$/.test(repairDate)||!Number.isFinite(Date.parse(repairDate))||new Date(repairDate).toISOString().slice(0,10)!==repairDate)error.value='请选择有效的维修日期'
  else if(!title?.trim()||!description?.trim())error.value='请填写维修标题和维修内容'
  else if(!employeeIds.length||employeeIds.length>100)error.value='请选择 1 至 100 名维修人员'
  if(error.value)return false
  busy.value=true;error.value='';notice.value=''
  const customerId=props.customerId,id=editingId.value
  try{
    const body={...form.value,projectId:Number(form.value.projectId),employeeIds:form.value.employeeIds.map(Number)}
    await api('/business/customers/'+customerId+'/repairs'+(id?'/'+id:''),{method:id?'PUT':'POST',body:JSON.stringify(body)})
    if(seq!==editSeq||customerId!==props.customerId)return
    editor.value=false;notice.value='维修记录已保存';await load(0)
  }catch(e){if(seq===editSeq)error.value=e.message}finally{busy.value=false}
}
watch(()=>[props.customerId,types.value.map(x=>x.key).join(','),writeRepair.value],()=>{invalidateProjects();closeRepair();notice.value='';load(0);if(kind.value==='repairs'&&writeRepair.value)void loadProjectOptions()},{immediate:true})
const typeLabels={inspection:'现场检测',rectification_review:'整改复核',supplement:'补充采集',maintenance:'维护保养',other:'其他',fire_inspection:'消防检测',fire_assessment:'消防评定',fire_evaluation:'消防评估'}
const statusLabels={draft:'草稿',pending:'待生效',active:'履行中',completed:'已完成',terminated:'已终止',planned:'计划中',in_progress:'进行中',paused:'暂停',cancelled:'已取消',submitted:'已提交',reviewing:'审核中',returned:'已退回',approved:'已审核',issued:'已签发',archived:'已归档',withdrawn:'已撤回',prepared:'待交付',dispatched:'已寄出',delivered:'已签收'}
function statusBadge(status){
  if(['active','completed','approved','issued','delivered'].includes(status))return 'erp-badge--success'
  if(['draft','pending','paused','returned','prepared','dispatched'].includes(status))return 'erp-badge--warning'
  if(['terminated','cancelled','withdrawn'].includes(status))return 'erp-badge--danger'
  return ''
}
</script>
<template>
  <section class="customer-history">
    <h4>甲方业务历史</h4>
    <div class="ch-tabs"><button v-for="t in types" :key="t.key" type="button" class="secondary-button" :aria-pressed="kind===t.key" :class="{active:kind===t.key}" @click="select(t.key)">{{t.label}}</button></div>
    <p v-if="!types.length" class="muted">当前账号没有关联业务的查看权限。</p>
    <p v-if="error&&!editor" role="alert" class="message error">{{error}} <button v-if="!rows.length&&kind" type="button" class="secondary-button" @click="load(offset)">重试</button></p><p v-if="notice" class="message success">{{notice}}</p>
    <template v-if="kind==='repairs'">
      <button v-if="writeRepair" class="primary-button" type="button" :disabled="busy||projectLoading||!!projectError||!ownProjects.length" @click="startRepair">登记维修记录</button>
      <p v-else-if="can('repair:write')" class="muted">登记维修还需要项目、员工和维修记录查看权限。</p>
      <p v-if="writeRepair&&projectLoading" role="status" class="muted">正在加载本甲方项目候选…</p><p v-else-if="writeRepair&&projectError" role="alert" class="message error">项目候选加载失败：{{projectError}} <button type="button" class="secondary-button" @click="loadProjectOptions">重试项目候选</button></p><p v-else-if="writeRepair&&!ownProjects.length" class="muted">暂无本甲方项目，不能登记维修记录。</p>
      <FormDialog :draft="form" v-if="editor" title="登记 / 编辑维修记录" :steps="['维修基本信息','维修内容与人员']" :busy="busy" :error="error" @clear-error="error=''" auto-open @close="closeRepair">
<template #default="{step,finish}"><form class="create-grid compact" @submit.prevent="finish(()=>saveRepair())">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>项目<SearchSelect v-model="form.projectId" :disabled="!!editingId" required empty-label="选择本甲方项目" aria-label="选择项目" preserve-type placeholder="选择本甲方项目" :options="ownProjects.map(p=>({id:p.id,name:`${p.project_no} · ${p.name}`}))"/></label>
<label>维修日期<DatePicker v-model="form.repairDate" aria-label="维修日期" required /></label>
<label class="ch-wide">维修标题<input v-model="form.title" required maxlength="240"></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label class="ch-wide">维修内容<textarea v-model="form.description" required maxlength="10000" rows="3"></textarea></label>
<label class="ch-wide">维修结果<textarea v-model="form.resultSummary" maxlength="10000" rows="2"></textarea></label>
<label class="ch-wide">维修人员<SearchSelect multiple v-model="form.employeeIds" :remote="can('employee:read')?activeEmployeeCandidates:undefined" required empty-label="清空已选人员" aria-label="选择员工" preserve-type placeholder="输入关键词搜索" :options="(employees.filter(x=>x.status==='active'||form.employeeIds.includes(x.id))).map(e=>({id:e.id,name:e.full_name}))"/></label>
<button class="primary-button" :disabled="busy">保存维修记录</button>
</div>
</form></template></FormDialog>
    </template>
    <p v-if="loading" class="muted">加载中…</p>
    <p v-else-if="kind&&!error&&!rows.length" class="muted">暂无此类记录。</p>
    <div v-for="r in rows" :key="r.id" class="ch-record">
      <div class="ch-row">
        <b>{{r.title||r.name||r.report_no||'维护保养出勤'}}</b>
        <span v-if="r.status" class="erp-badge" :class="statusBadge(r.status)">{{statusLabels[r.status]||'未知状态'}}</span>
      </div>
      <small>{{[r.contract_no,r.project_no,r.report_no,r.project_name,r.visit_date,r.repair_date,typeLabels[r.visit_type||r.service_type]||((r.visit_type||r.service_type)?'其他类型':''),r.staff_names].filter(Boolean).join(' · ')}}</small>
      <small v-if="r.starts_on||r.ends_on||r.planned_start||r.planned_end">{{(r.ends_on||r.planned_end)?((r.starts_on||r.planned_start||'—')+' 至 '+(r.ends_on||r.planned_end||'—')):(r.starts_on||r.planned_start)}}</small>
      <p v-if="r.summary||r.description||r.notes">{{r.summary||r.description||r.notes}}</p>
      <p v-if="r.result_summary">结果：{{r.result_summary}}</p>
      <small v-if="r.current_version_no||r.version_no">版本 {{r.current_version_no||r.version_no}}</small>
      <small v-if="kind==='deliveries'">{{[r.courier_name,r.tracking_no,r.dispatched_at,r.delivered_at].filter(Boolean).join(' · ')}}</small>
      <div class="ch-actions">
        <button v-if="kind==='contracts'" type="button" class="secondary-button" @click="emit('open-contract',r.id)">合同详情</button>
        <button v-if="can('project:read')&&(kind==='projects'||r.project_id)" type="button" class="secondary-button" @click="emit('open-project',kind==='projects'?r.id:r.project_id)">项目详情</button>
        <button v-if="kind==='repairs'&&writeRepair" type="button" class="secondary-button" :disabled="busy||projectLoading||!!projectError||!ownProjects.some(p=>Number(p.id)===Number(r.project_id))" @click="editRepair(r)">编辑维修</button>
      </div>
    </div>
    <div v-if="offset>0||more" class="ch-row"><button type="button" class="secondary-button" :disabled="offset===0||loading" @click="load(Math.max(0,offset-limit))">上一页</button><small>第 {{Math.floor(offset/limit)+1}} 页</small><button type="button" class="secondary-button" :disabled="!more||loading" @click="load(offset+limit)">下一页</button></div>
  </section>
</template>
<style scoped>
.customer-history{grid-template-columns:minmax(0,1fr);overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
.ch-tabs button{transition:background-color var(--erp-motion-fast),color var(--erp-motion-fast)}
@media(prefers-reduced-motion:reduce){.ch-tabs button{transition:none}}
@media(max-width:767.98px){button,input,textarea{min-height:44px}}
.ch-record .ch-row{flex-wrap:wrap;overflow-wrap:anywhere}
.customer-history{display:grid;gap:12px;margin-top:20px;border-top:1px solid var(--erp-border);padding-top:16px}.ch-tabs,.ch-actions{display:flex;flex-wrap:wrap;gap:7px}.ch-tabs button.active{border-color:var(--erp-accent);color:var(--erp-accent);background:var(--erp-accent-soft)}.ch-record{display:grid;gap:6px;padding:12px;border:1px solid var(--erp-border);border-radius:8px}.ch-record p{white-space:pre-wrap;margin:0;font-size:13px}.ch-record small{color:var(--erp-muted)}.ch-row{display:flex;align-items:center;justify-content:space-between;gap:8px}.ch-wide{grid-column:1/-1}.customer-history select[multiple]{min-height:100px}@media(max-width:767.98px){.ch-tabs{flex-wrap:nowrap;overflow-x:auto;scrollbar-width:none;-webkit-overflow-scrolling:touch}.ch-tabs::-webkit-scrollbar{display:none}.ch-tabs button{flex:0 0 auto;white-space:nowrap}.ch-actions button{flex:1 1 auto;justify-content:center}}
</style>
