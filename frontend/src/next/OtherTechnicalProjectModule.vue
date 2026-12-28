<script setup>
import {copyDraft,equalDraft,registerFormGuard} from './form-draft.mjs'
import {contractMatchesServices,contractCandidates,activeCustomerCandidates,activeEngineerCandidates,customerCandidates,partnerCandidates} from './remoteCandidates'
import { projectServices, serviceNamesOf } from './project-services.mjs'
import {useDirectoryPage} from './useDirectoryPage'
import DirectoryEmpty from './DirectoryEmpty.vue'
import { similarProjects, matchSummary } from './project-match.mjs'
import { computed, inject, provide, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import FormDialog from './FormDialog.vue'
import ModalDialog from './ModalDialog.vue'
import SearchSelect from './SearchSelect.vue'
import DatePicker from './DatePicker.vue'
import ProjectDelivery from './ProjectDelivery.vue'
import LegacyProjectDocuments from './LegacyProjectDocuments.vue'
import TablePager from './TablePager.vue'
import { api } from './api'

const props = defineProps({
  permissions: { type: Array, default: () => [] },
  destination: { type: Object, default: null }
})
const emit = defineEmits(['navigate'])
const hasRouteParent=inject('has-route-parent',()=>false)
const setMobileTopbarAction = inject('setMobileTopbarAction', null)

const can = p => props.permissions.includes(p)
const canRead = computed(() => can('project:read'))
const canWrite = computed(() => can('project:write'))

const serviceTypes = [
  { value: 'fire_inspection', label: '消防检测' },
  { value: 'fire_assessment', label: '消防评定' },
  { value: 'fire_evaluation', label: '消防评估' },
  { value: 'other', label: '其他服务' }
]
const serviceTypeLabels = {
  fire_inspection: '消防检测',
  fire_assessment: '消防评定',
  fire_evaluation: '消防评估',
  other: '其他服务'
}
const statusOptions = [
  { value: 'planned', label: '计划中' },
  { value: 'in_progress', label: '进行中' },
  { value: 'paused', label: '暂停' },
  { value: 'completed', label: '已完成' },
  { value: 'cancelled', label: '已取消' }
]
const statusLabels = Object.fromEntries(statusOptions.map(s => [s.value, s.label]))
const issueStatusLabels = { open: '待整改', in_progress: '整改中', resolved: '已解决', closed: '已关闭' }
const severityLabels = { low: '低', medium: '中', high: '高', critical: '严重' }
const packageStatusLabels = { planned: '计划中', in_progress: '进行中', blocked: '受阻', completed: '已完成', cancelled: '已取消' }
const relationLabels = { service: '服务合同', renewal: '年度续签', supplement: '补充合同', other: '其他' }

const tab = ref('projects')
const q = ref('')
const serviceTypeFilter = ref('all')
const statusFilter = ref('all')
const deliveryFilter = ref('')
const deliveryStart = ref('')
const deliveryEnd = ref('')
const partnerFilter = ref('')
const partners = ref([])
const partnerNames = computed(()=>new Map(partners.value.map(p=>[String(p.id),p.name])))
const partnerName = p => p.partner_id == null ? '无' : partnerNames.value.get(String(p.partner_id)) || '—'
const areaLabel = p => p.area_sqm == null ? '—' : Number(p.area_sqm).toLocaleString('zh-CN')+' ㎡'
const {rememberRow,rows,total:totalRows,page,pageSize,loading,listError,filtered,hasLoaded,load:loadList,turn,resize,retry}=useDirectoryPage('/business/projects',()=>(projectQuery()),{q,serviceType:serviceTypeFilter,status:statusFilter,delivery:deliveryFilter,deliveryStart,deliveryEnd,partnerId:partnerFilter})
if(!serviceTypeFilter.value)serviceTypeFilter.value='all'
if(!statusFilter.value)statusFilter.value='all'
const busy = ref(false)
const error = ref('')
const notice = ref('')

const selectedProject = ref(null)
const deliveryProject = ref(null)
const numbersProject = ref(null)
const deliveryLabel = p => {
  const total=Number(p.service_total), registered=Number(p.registered_service_total)
  if(total>1&&registered>0&&registered<total)return '部分登记 '+registered+'/'+total+' 项'
  return Number(p.delivery_count) ? '已登记 '+p.delivery_count+' 份' : '交付登记'
}
const workPackages = ref([])
const issues = ref([])
const engineers = ref([])
const customers = ref([])
const contracts = ref([])

const projectForm = ref({
  name: '',
  externalProjectNo: '',
  description: '',
  customerId: '',
  plannedStart: '',
  managerEmployeeId: '',
  technicalLeadEmployeeId: '',
  status: 'planned'
})

const createOpen = ref(false), createDialog = ref(null)
const reserving = ref(false)
const changingType = ref(false)
const reservations = ref({})
const appendType=ref('')
const newProject = ref({
  serviceType: 'fire_inspection', serviceTypes:['fire_inspection'],
  externalProjectNo: '',
  name: '',
  customerId: '',
  contractId: '',
  plannedStart: '',
  managerEmployeeId: '',
  technicalLeadEmployeeId: '',
  description: ''
})

let workspaceBaseline=null
function workspaceDirty(){return !!selectedProject.value&&!!workspaceBaseline&&!equalDraft(projectForm.value,workspaceBaseline)}
const inlineTransient=new Set()
provide('wizard-transient-draft',readDirty=>{inlineTransient.add(readDirty);return ()=>inlineTransient.delete(readDirty)})
const hasInlinePartial=()=>[...inlineTransient].some(readDirty=>readDirty())
const removeRouteGuard=registerFormGuard(()=>({dirty:workspaceDirty()||hasInlinePartial(),busy:!!selectedProject.value&&busy.value}))
onBeforeUnmount(removeRouteGuard)
let disposed = false
let workspaceRequest = 0
const copiedNo = ref('')
let copiedTimer = null

const date = v => (v ? String(v).slice(0, 10) : '—')
const serviceTypeLabel = v => serviceTypeLabels[v] || '其他服务'
const statusLabel = v => statusLabels[v] || v || '未知'

async function copyProjectNo(no) {
  if (!no) return
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(no)
    } else {
      const textarea = document.createElement('textarea')
      textarea.value = no
      textarea.setAttribute('readonly', '')
      textarea.style.position = 'fixed'
      textarea.style.opacity = '0'
      document.body.appendChild(textarea)
      textarea.select()
      document.execCommand('copy')
      document.body.removeChild(textarea)
    }
    copiedNo.value = no
    notice.value = '已复制项目编号：' + no
    if (copiedTimer) clearTimeout(copiedTimer)
    copiedTimer = setTimeout(() => {
      if (copiedNo.value === no) copiedNo.value = ''
    }, 2000)
  } catch {
    error.value = '复制失败，请手动复制项目编号：' + no
  }
}

const remoteContracts=computed(()=>contractCandidates(newProject.value.serviceTypes,newProject.value.customerId))
function cacheContractOption(option){
 if(option.row)contracts.value=[option.row,...contracts.value.filter(x=>String(x.id)!==String(option.id))]
}
const availableContracts=computed(()=>contracts.value.filter(c=>contractMatchesServices(c,newProject.value.serviceTypes,newProject.value.customerId)))

function engineerOptions(currentId) {
  return engineers.value.filter(e => e.status === 'active' || (currentId && String(e.id) === String(currentId)))
}

async function releaseReservation(r) {
  if (r?.id) {
    try {
      await api('/business/number-reservations/' + encodeURIComponent(r.id), { method: 'DELETE' })
    } catch { /* ignore cleanup failure */ }
  }
}

onBeforeUnmount(() => {
  disposed = true
  if (copiedTimer) clearTimeout(copiedTimer)
  setMobileTopbarAction?.(null)
  void Promise.all(Object.values(reservations.value).map(releaseReservation))
})

function clearListFilters(){
  q.value='';serviceTypeFilter.value='all';statusFilter.value='all'
  deliveryFilter.value='';deliveryStart.value='';deliveryEnd.value='';partnerFilter.value=''
  return loadList(true)
}
function projectQuery(){
    const params = new URLSearchParams()
    if (q.value.trim()) params.set('q', q.value.trim())
    if (statusFilter.value !== 'all') params.set('status', statusFilter.value)
    if (serviceTypeFilter.value !== 'all') params.set('serviceType', serviceTypeFilter.value)
    params.set('excludeServiceType', 'maintenance')
    if (deliveryFilter.value) params.set('delivery', deliveryFilter.value)
    if (deliveryStart.value) params.set('deliveryStart', deliveryStart.value)
    if (deliveryEnd.value) params.set('deliveryEnd', deliveryEnd.value)
    if (partnerFilter.value) params.set('partnerId', partnerFilter.value)
    return params
}


async function deliverySaved() {
  const id=deliveryProject.value?.id
  if(id && selectedProject.value?.id===id) {
    try {
      const p=await api('/business/projects/'+id)
      if(selectedProject.value?.id===id) {
        selectedProject.value.status=p.status
        selectedProject.value.progress=p.progress
        projectForm.value.status=p.status
        if(workspaceBaseline)workspaceBaseline.status=p.status
      }
    }catch(e){error.value=e.message}

  }
  void loadList()
}

async function appendService(){
  const p=selectedProject.value, t=appendType.value
  if(!p||!t||busy.value||!canWrite.value)return
  if(!window.confirm('给《'+p.name+'》增加'+serviceTypeLabel(t)+'并正式申请新编号？已发编号不会撤销。'))return
  busy.value=true;error.value=''
  try{
    const updated=await api('/business/projects/'+p.id+'/service-numbers',{method:'POST',body:JSON.stringify({serviceTypes:[t]})})
    if(selectedProject.value?.id===p.id){selectedProject.value.serviceNumbers=updated;appendType.value=''}
    await loadList();notice.value='已追加服务编号'
  }catch(e){error.value=e.message}finally{busy.value=false}
}

async function loadAux() {
  const [c, e, ct] = await Promise.all([
    can('customer:read') ? api('/business/customers') : Promise.resolve([]),
    can('employee:read') ? api('/business/employees?type=engineer') : Promise.resolve([]),
    can('contract:read') ? api('/business/contracts') : Promise.resolve([])
  ])
  customers.value = c
  engineers.value = e
  contracts.value = ct
}

async function openWorkspace(id) {
  rememberRow(id)
  const requestId = ++workspaceRequest
  tab.value = 'workspace'
  busy.value = true
  error.value = ''
  try {
    const [p, wp, is] = await Promise.all([
      api('/business/projects/' + id),
      can('service:read') ? api('/business/projects/' + id + '/work-packages') : Promise.resolve([]),
      can('project:read') ? api('/business/projects/' + id + '/issues') : Promise.resolve([]),
      loadAux()
    ])
    if (disposed || requestId !== workspaceRequest || String(p.id)!==String(id)) return
    if (p.service_type === 'maintenance') {
      emit('navigate', 'business', 'projects', p.id, 'maintenance')
      return
    }
    appendType.value=''
    selectedProject.value = p
    workPackages.value = wp
    issues.value = is
    projectForm.value = {
      areaSqm: p.area_sqm ?? '',
      partnerId: p.partner_id == null ? '' : String(p.partner_id),
      name: p.name || '',
      externalProjectNo: p.external_project_no || '',
      description: p.description || '',
      customerId: p.customer_id == null ? '' : String(p.customer_id),
      plannedStart: date(p.planned_start) === '—' ? '' : date(p.planned_start),
      managerEmployeeId: p.manager_employee_id == null ? '' : String(p.manager_employee_id),
      technicalLeadEmployeeId: p.technical_lead_employee_id == null ? '' : String(p.technical_lead_employee_id),
      status: p.status || 'planned'
    }
    workspaceBaseline=copyDraft(projectForm.value)
  } catch (e) {
    if (requestId === workspaceRequest) error.value = e.message
  } finally {
    if (requestId === workspaceRequest) busy.value = false
  }
}

async function saveProject() {
  if (!selectedProject.value || busy.value || !canWrite.value) return
  if (projectForm.value.managerEmployeeId && projectForm.value.managerEmployeeId === projectForm.value.technicalLeadEmployeeId) {
    error.value = '项目负责人和技术负责人必须是不同人员'
    return
  }
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const body = {
      name: projectForm.value.name,
      areaSqm: projectForm.value.areaSqm ?? null,
      ...(can('partner:read') ? {partnerId: projectForm.value.partnerId || null} : {}),
      externalProjectNo: projectForm.value.externalProjectNo || null,
      description: projectForm.value.description,
      status: projectForm.value.status,
      plannedStart: projectForm.value.plannedStart || null,
      plannedEnd: null
    }
    if (can('customer:read')) {
      body.customerId = projectForm.value.customerId || null
    }
    if (can('employee:read')) {
      body.managerEmployeeId = projectForm.value.managerEmployeeId || null
      body.technicalLeadEmployeeId = projectForm.value.technicalLeadEmployeeId || null
    }
    await api('/business/projects/' + selectedProject.value.id, {
      method: 'PUT',
      body: JSON.stringify(body)
    })
    await Promise.all([loadList(), openWorkspace(selectedProject.value.id)])
    notice.value = '项目资料已保存'
  } catch (e) {
    error.value = e.message
  } finally {
    busy.value = false
  }
}

const candidates = ref([])
const similar = computed(()=>[...new Map(newProject.value.serviceTypes.flatMap(t=>similarProjects(newProject.value.name,candidates.value,t)).map(p=>[p.id,p])).values()].sort((a,b)=>b.matchScore-a.matchScore).slice(0,8))
async function reuseProject(id) {
  if (busy.value || changingType.value || !createDialog.value?.confirmLeave()) return
  await closeCreate()
  await openWorkspace(id)
}

async function beginCreate() {
  if (!canWrite.value || reserving.value || busy.value || createOpen.value) return
  error.value = ''
  notice.value = ''
  const defaultType = serviceTypeFilter.value !== 'all' ? serviceTypeFilter.value : 'fire_inspection'
  newProject.value = {
    areaSqm: '',
    ...(can('partner:read') ? {partnerId: ''} : {}),
    serviceType: defaultType, serviceTypes:[defaultType],
    externalProjectNo: '',
    name: '',
    customerId: '',
    contractId: '',
    plannedStart: '',
    managerEmployeeId: '',
    technicalLeadEmployeeId: '',
    description: ''
  }
  reserving.value = true
  try {
    candidates.value = canRead.value ? await api('/business/project-candidates') : []
    await loadAux()
    const r = await api('/business/number-reservations', {
        method: 'POST',
        body: JSON.stringify({ serviceType: defaultType, purpose: 'project', numberFormat: 'legacy' })
      })
    if (disposed) {
      await releaseReservation(r)
      return
    }
    reservations.value = {[defaultType]:r}
    createOpen.value = true
  } catch (e) {
    if (!disposed) error.value = e.message
  } finally {
    reserving.value = false
  }
}

async function toggleService(nextType,add) {
  if(changingType.value||busy.value||reserving.value||!createOpen.value)return
  const old=reservations.value[nextType]
  if(add===Boolean(old)||(!add&&newProject.value.serviceTypes.length===1))return
  changingType.value=true;error.value=''
  try{
    if(add){
      const r=await api('/business/number-reservations',{method:'POST',body:JSON.stringify({serviceType:nextType,purpose:'project',numberFormat:'legacy'})})
      if(disposed||!createOpen.value){await releaseReservation(r);return}
      reservations.value={...reservations.value,[nextType]:r}
    }else{
      const next={...reservations.value};delete next[nextType];reservations.value=next
      await releaseReservation(old)
    }
    newProject.value.serviceTypes=Object.keys(reservations.value)
    newProject.value.serviceType=newProject.value.serviceTypes[0]
    if(newProject.value.contractId&&!availableContracts.value.some(c=>String(c.id)===String(newProject.value.contractId)))newProject.value.contractId=''
  }catch(e){error.value=e.message}
  finally{changingType.value=false}
}
async function closeCreate(){
  if(busy.value||changingType.value||reserving.value)return
  createOpen.value=false
  const old=Object.values(reservations.value);reservations.value={}
  await Promise.all(old.map(releaseReservation))
}

async function createProject() {
  if (busy.value || changingType.value) return
  if (newProject.value.managerEmployeeId && newProject.value.managerEmployeeId === newProject.value.technicalLeadEmployeeId) {
    error.value = '项目负责人和技术负责人必须是不同人员'
    return
  }
  busy.value = true
  error.value = ''
  try {
    if (!newProject.value.serviceTypes.every(t=>reservations.value[t]?.id)) throw new Error('项目编号预留已失效，请关闭窗口后重新新建')
    const message = [
      '确认创建一个项目《'+newProject.value.name+'》？',
      ...newProject.value.serviceTypes.map(t=>serviceTypeLabel(t)+'：'+reservations.value[t].number),
      matchSummary(similar.value,canRead.value),
      '如需沿用已有编号，请取消并返回选择项目。'
    ].join('\n\n')
    if (!window.confirm(message)) return false
    const p = await api('/business/projects', {
      method: 'POST',
      body: JSON.stringify({
        ...newProject.value,
        customerId: newProject.value.customerId || null,
        contractId: newProject.value.contractId || null,
        managerEmployeeId: newProject.value.managerEmployeeId || null,
        technicalLeadEmployeeId: newProject.value.technicalLeadEmployeeId || null,
        plannedStart: newProject.value.plannedStart || null,
        plannedEnd: null,
        numberReservationIds: Object.fromEntries(Object.entries(reservations.value).map(([t,r])=>[t,r.id]))
      })
    })
    reservations.value = {}
    createOpen.value = false
    busy.value = false
    await loadList()
    await openWorkspace(p.id)
    notice.value = serviceNamesOf(p) + '项目已创建'
  } catch (e) {
    error.value = e.message
  } finally {
    busy.value = false
  }
}

function backToList() {
  if(props.destination?.id&&hasRouteParent()){history.back();return}
  if(busy.value||((workspaceDirty()||hasInlinePartial())&&!window.confirm('放弃未保存的项目资料？')))return
  workspaceRequest++
  tab.value = 'projects'
  selectedProject.value = null
  workPackages.value = []
  issues.value = []
}

watch([canWrite, tab, reserving, busy], () => {
  if (!setMobileTopbarAction) return
  if (canWrite.value && tab.value === 'projects') {
    setMobileTopbarAction({
      label: reserving.value ? '预留中…' : '＋ 新建',
      disabled: reserving.value || busy.value,
      onClick: beginCreate
    })
  } else {
    setMobileTopbarAction(null)
  }
}, { immediate: true })

watch([serviceTypeFilter, statusFilter, deliveryFilter, deliveryStart, deliveryEnd, partnerFilter], () => {
  void loadList(true)
})

watch(
  () => newProject.value.customerId,
  () => {
    if (newProject.value.contractId && !availableContracts.value.some(c => String(c.id) === String(newProject.value.contractId))) {
      newProject.value.contractId = ''
    }
  }
)

onMounted(async () => {
  if (canRead.value)await loadList()
  if (can('partner:read')) {
    try { partners.value = await api('/business/project-partners') }
    catch (e) { error.value = e.message }
  }
  if (props.destination?.id) {
    await openWorkspace(Number(props.destination.id))
  } else if (props.destination?.openCreate && canWrite.value) {
    await beginCreate()
  }
})
</script>

<template>
  <section class="other-project-module">
    <ProjectDelivery v-if="deliveryProject" :project="deliveryProject" :permissions="permissions"
      @close="deliveryProject=null" @saved="deliverySaved"/>
    <ModalDialog v-if="numbersProject" :title="numbersProject.name+' · 项目编号'" @close="numbersProject=null">
      <div class="mp-numbers-modal">
        <button
          v-for="n in projectServices(numbersProject)"
          :key="n.service_type + ':' + n.project_no"
          type="button"
          class="mp-numbers-item"
          :class="{ copied: copiedNo === n.project_no }"
          @click="copyProjectNo(n.project_no)"
        >
          <span class="mp-tag" :class="n.service_type">{{ serviceTypeLabel(n.service_type) }}</span>
          <b class="mp-numbers-code">{{ n.project_no }}</b>
          <small class="mp-numbers-hint">{{ copiedNo === n.project_no ? '已复制' : '点击复制' }}</small>
        </button>
      </div>
    </ModalDialog>
    <div class="mp-tabs" role="tablist" aria-label="其他技术服务项目管理">
      <button role="tab" type="button" :aria-selected="tab==='projects'" :class="{active:tab==='projects'}" @click="tab='projects'">其他技术服务</button>
      <button role="tab" type="button" :aria-selected="tab==='workspace'" :class="{active:tab==='workspace'}" :disabled="!selectedProject" @click="tab='workspace'">项目工作台</button>
    </div>

    <p v-if="error&&!createOpen" class="message error" role="alert">{{ error }}</p>
    <p v-if="notice" class="message success" role="status">{{ notice }}</p>

    <section v-if="tab==='projects'" class="panel mp-panel">
      <div class="mp-toolbar">
        <div class="mp-tools mp-tools-single">
          <div class="mp-date-range" role="group" aria-label="交付登记时间范围">
            <div class="mp-date-box" :class="{'has-value': !!deliveryStart}">
              <DatePicker v-model="deliveryStart" aria-label="交付登记开始日期" placeholder="交付开始日期" :max="deliveryEnd || ''" />
              <button v-if="deliveryStart" type="button" class="mp-date-x" aria-label="清除交付开始日期" title="清除" @click="deliveryStart=''">×</button>
            </div>
            <span class="mp-date-sep">至</span>
            <div class="mp-date-box" :class="{'has-value': !!deliveryEnd}">
              <DatePicker v-model="deliveryEnd" aria-label="交付登记结束日期" placeholder="交付结束日期" :min="deliveryStart || ''" />
              <button v-if="deliveryEnd" type="button" class="mp-date-x" aria-label="清除交付结束日期" title="清除" @click="deliveryEnd=''">×</button>
            </div>
          </div>
          <select v-model="deliveryFilter" aria-label="交付登记筛选">
            <option value="">全部交付登记</option>
            <option value="registered">已登记</option>
            <option value="unregistered">未登记</option>
          </select>
          <input v-model="q" aria-label="搜索项目" placeholder="搜索项目名称、编号或甲方" @keyup.enter="loadList">
          <select v-model="serviceTypeFilter" class="m-desktop-only" aria-label="服务类型筛选">
            <option value="all">全部服务类型</option>
            <option v-for="t in serviceTypes" :key="t.value" :value="t.value">{{ t.label }}</option>
          </select>
          <select v-model="statusFilter" class="m-desktop-only" aria-label="项目状态筛选">
            <option value="all">全部状态</option>
            <option v-for="s in statusOptions" :key="s.value" :value="s.value">{{ s.label }}</option>
          </select>
          <button class="secondary-button" type="button" :disabled="loading" @click="loadList"><span class="m-desktop-only">搜索 / 刷新</span><span class="m-only">搜索</span></button>
          <button v-if="canWrite" class="primary-button m-desktop-only" type="button" :disabled="reserving||busy" @click="beginCreate">{{ reserving ? '正在预留编号…' : '＋ 新建项目' }}</button>
        </div>
        <div class="m-only mp-mobile-filter-stack">
          <div class="m-filter-pills" role="tablist" aria-label="项目状态筛选">
            <button type="button" class="m-filter-pill" :class="{ active: statusFilter === 'all' }" @click="statusFilter = 'all'">全部状态</button>
            <button v-for="s in statusOptions" :key="'ms-'+s.value" type="button" class="m-filter-pill" :class="{ active: statusFilter === s.value }" @click="statusFilter = s.value">{{ s.label }}</button>
          </div>
          <div class="m-filter-pills" role="tablist" aria-label="服务类型筛选">
            <button type="button" class="m-filter-pill" :class="{ active: serviceTypeFilter === 'all' }" @click="serviceTypeFilter = 'all'">全部类型</button>
            <button v-for="t in serviceTypes" :key="'mt-'+t.value" type="button" class="m-filter-pill" :class="{ active: serviceTypeFilter === t.value }" @click="serviceTypeFilter = t.value">{{ t.label }}</button>
          </div>
        </div>
      </div>

      <div class="mp-table-wrap m-desktop-only">
        <table class="mp-table">
          <thead>
            <tr>
              <th>项目编号</th>
              <th>项目名称</th>
              <th>服务类型</th>
              <th>面积</th>
              <th v-if="can('partner:read')">中间人</th>
              <th>服务日期</th>
              <th>项目负责人</th>
              <th>技术负责人</th>
              <th>项目状态</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="p in rows" :key="p.id">
              <td class="mp-number">
                <button
                  v-if="projectServices(p).length > 1"
                  type="button"
                  class="mp-multi-no"
                  :title="projectServices(p).map(n => n.project_no).join('、')"
                  @click="numbersProject = p"
                > {{ projectServices(p).length }}个编号</button>
                <button
                  v-else
                  type="button"
                  class="mp-copy-no"
                  :class="{ copied: copiedNo === p.project_no }"
                  :title="'点击复制 ' + p.project_no"
                  :aria-label="'复制项目编号 ' + p.project_no"
                  @click="copyProjectNo(p.project_no)"
                >
                  <span>{{ p.project_no }}</span>
                  <small class="mp-copy-hint">{{ copiedNo === p.project_no ? '已复制' : '复制' }}</small>
                </button>
              </td>
              <td class="mp-name" :title="p.name">{{ p.name }}</td>
              <td><span class="mp-tag" :class="p.service_type">{{ serviceNamesOf(p) }}</span></td>
              <td>{{ areaLabel(p) }}</td>
              <td v-if="can('partner:read')">{{ partnerName(p) }}</td>
              <td>{{ date(p.planned_start) }}</td>
              <td>{{ p.manager_name || '未分配' }}</td>
              <td>{{ p.technical_lead_name || '未分配' }}</td>
              <td><span class="mp-status" :class="p.status">{{ statusLabel(p.status) }}</span></td>
              <td><button type="button" class="secondary-button" :data-route-row="p.id" @click="openWorkspace(p.id)">查看详情</button>
              <button v-if="can('report:read')" type="button" class="secondary-button" title="交付登记" @click="deliveryProject=p">{{deliveryLabel(p)}}</button></td>
            </tr>
          </tbody>
        </table>
        <DirectoryEmpty v-if="!rows.length" :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="其他技术服务项目" @retry="retry" @clear="clearListFilters"/>
      </div>
      <div class="m-only">
        <div v-if="rows.length" class="m-card-list">
          <article v-for="p in rows" :key="'m-'+p.id" class="m-card">
            <div class="m-card-head">
              <h4 class="m-card-title">{{ p.name }}</h4>
              <span class="mp-status" :class="p.status">{{ statusLabel(p.status) }}</span>
            </div>
            <div class="m-card-subrow">
              <button
                type="button"
                class="m-card-code"
                :class="{ copied: copiedNo === p.project_no }"
                @click="copyProjectNo(p.project_no)"
              >
                <span>{{ p.project_no }}</span>
                <small>{{ copiedNo === p.project_no ? '已复制' : '复制' }}</small>
              </button>
              <button v-for="n in projectServices(p).slice(1)" :key="n.service_type" type="button" class="m-card-code" @click="copyProjectNo(n.project_no)">{{n.project_no}}</button>
              <span class="mp-tag" :class="p.service_type">{{ serviceNamesOf(p) }}</span>
            </div>
            <div class="m-card-grid">
              <div class="m-card-kv"><span>甲方</span><b>{{ p.customer_name || '暂未指定' }}</b></div>
              <div class="m-card-kv"><span>面积</span><b>{{ areaLabel(p) }}</b></div>
              <div v-if="can('partner:read')" class="m-card-kv"><span>中间人</span><b>{{ partnerName(p) }}</b></div>
              <div class="m-card-kv"><span>项目负责人</span><b>{{ p.manager_name || '未分配' }}</b></div>
              <div class="m-card-kv"><span>服务日期</span><b>{{ date(p.planned_start) }}</b></div>
              <div class="m-card-kv"><span>技术负责人</span><b>{{ p.technical_lead_name || '未分配' }}</b></div>
            </div>
            <div class="m-card-actions">
              <button type="button" class="m-btn-primary" :data-route-row="p.id" @click="openWorkspace(p.id)">工作台 / 编辑</button>
              <button v-if="can('report:read')" type="button" class="secondary-button" title="交付登记" @click="deliveryProject=p">{{deliveryLabel(p)}}</button>
              <button v-if="can('service:read')" type="button" class="secondary-button" @click="emit('navigate','service-workflow',null,p.id)">服务交付</button>
            </div>
          </article>
        </div>
        <DirectoryEmpty v-else :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="其他技术服务项目" @retry="retry" @clear="clearListFilters"/>
      </div>
      <TablePager :page="page" :page-size="pageSize" :total="totalRows" @update:page="turn" @update:page-size="resize" label="技术服务项目分页"/>
    </section>

    <section v-else class="mp-workspace">
      <template v-if="selectedProject">
        <section class="panel mp-panel">
          <div class="mp-workspace-head">
            <div>
              <button type="button" class="mp-back" @click="backToList">{{props.destination?.id&&hasRouteParent()?'← 返回上页':'← 返回其他技术服务'}}</button>
              <h3>{{ selectedProject.name }}</h3>
              <p class="mp-ws-meta">
                <button
                  type="button"
                  class="mp-copy-no inline"
                  :class="{ copied: copiedNo === selectedProject.project_no }"
                  :title="'点击复制 ' + selectedProject.project_no"
                  :aria-label="'复制项目编号 ' + selectedProject.project_no"
                  @click="copyProjectNo(selectedProject.project_no)"
                >
                  <span>{{ selectedProject.project_no }}</span>
                  <small class="mp-copy-hint">{{ copiedNo === selectedProject.project_no ? '已复制' : '复制' }}</small>
                </button>
                <span>· {{ serviceNamesOf(selectedProject) }}<template v-if="selectedProject.external_project_no"> · 其他编号 {{ selectedProject.external_project_no }}</template> · {{ selectedProject.customer_name || '暂未指定甲方' }}</span>
              </p>
            </div>
            <div class="mp-head-actions">
              <span class="mp-status" :class="selectedProject.status">{{ statusLabel(selectedProject.status) }}</span>
              <button v-if="can('report:read')" type="button" class="secondary-button" title="交付登记" @click="deliveryProject=selectedProject">交付登记</button>
              <button v-if="can('customer:read')&&selectedProject.customer_id" type="button" class="secondary-button" @click="emit('navigate','business','customers',selectedProject.customer_id)">甲方档案</button>
              <button v-if="can('project:write')" type="button" class="secondary-button" @click="emit('navigate','partner-maintenance','leadership',selectedProject.id)">项目人员</button>
              <button v-if="can('service:read')" type="button" class="primary-button" @click="emit('navigate','service-workflow',null,selectedProject.id)">技术服务交付</button>
            </div>
          </div>

          <form class="mp-form" @submit.prevent="saveProject">
            <label>项目名称<input v-model.trim="projectForm.name" required maxlength="240" :disabled="!canWrite"></label>
            <div class="wide tech-services"><b>服务项目编号</b>
              <div v-for="n in projectServices(selectedProject)" :key="n.service_type">{{serviceTypeLabel(n.service_type)}} · <button type="button" class="mp-copy-no" @click="copyProjectNo(n.project_no)">{{n.project_no}}</button></div>
              <template v-if="canWrite&&!['completed','cancelled'].includes(selectedProject.status)&&projectServices(selectedProject).length<serviceTypes.length">
                <label>追加服务<select v-model="appendType" :disabled="busy"><option value="">请选择</option>
                  <option v-for="t in serviceTypes.filter(t=>!projectServices(selectedProject).some(s=>s.service_type===t.value))" :value="t.value" :key="t.value">{{t.label}}</option>
                </select></label><button type="button" class="secondary-button" :disabled="!appendType||busy" @click="appendService">追加并申请编号</button>
              </template>
            </div>
            <label>项目面积（㎡）<input v-model="projectForm.areaSqm" type="number" inputmode="decimal" min="0" max="999999999999.99" step="0.01" placeholder="选填" :disabled="!canWrite"></label>
          <label v-if="can('partner:read')">中间人（选填）
            <SearchSelect v-model="projectForm.partnerId" :remote="can('partner:read')?partnerCandidates:undefined" :options="partners" placeholder="搜索中间人…" empty-label="无中间人" aria-label="项目中间人" :disabled="!canWrite" />
          </label>
          <label>其他编号（选填）<input v-model.trim="projectForm.externalProjectNo" maxlength="160" placeholder="历史非标准编号或外部编号" :disabled="!canWrite"></label>
            <label v-if="can('customer:read')">
              所属甲方
              <SearchSelect v-model="projectForm.customerId" :remote="can('customer:read')?customerCandidates:undefined" :options="customers" placeholder="搜索甲方名称…" empty-label="暂不指定甲方" aria-label="搜索并选择项目甲方" :disabled="!canWrite" />
            </label>
            <label v-else>所属甲方<input :value="selectedProject.customer_name||'暂未指定'" disabled></label>
            <label>
              项目状态
              <select v-model="projectForm.status" :disabled="!canWrite">
                <option v-for="s in statusOptions" :key="s.value" :value="s.value">{{ s.label }}</option>
              </select>
            </label>
            <label>服务日期<DatePicker v-model="projectForm.plannedStart" aria-label="服务日期" :disabled="!canWrite" /></label>
            <label v-if="canWrite&&can('employee:read')">
              项目负责人
              <SearchSelect v-model="projectForm.managerEmployeeId" :remote="can('employee:read')?activeEngineerCandidates:undefined" empty-label="未分配" aria-label="选择工程师" preserve-type placeholder="未分配" :options="(engineerOptions(projectForm.managerEmployeeId)).map(e=>({id:String(e.id),name:e.full_name}))"/>
            </label>
            <label v-else>项目负责人<input :value="selectedProject.manager_name||'未分配'" disabled></label>
            <label v-if="canWrite&&can('employee:read')">
              技术负责人
              <SearchSelect v-model="projectForm.technicalLeadEmployeeId" :remote="can('employee:read')?activeEngineerCandidates:undefined" empty-label="未分配" aria-label="选择工程师" preserve-type placeholder="未分配" :options="(engineerOptions(projectForm.technicalLeadEmployeeId)).map(e=>({id:String(e.id),name:e.full_name}))"/>
            </label>
            <label v-else>技术负责人<input :value="selectedProject.technical_lead_name||'未分配'" disabled></label>
            <label class="wide">项目说明<textarea v-model="projectForm.description" rows="3" :disabled="!canWrite"></textarea></label>
            <div v-if="canWrite" class="mp-actions"><button type="submit" class="primary-button" :disabled="busy">保存项目资料</button></div>
          </form>

          <div class="mp-contracts">
            <b>关联合同</b>
            <template v-if="selectedProject.contracts?.length">
              <template v-for="c in selectedProject.contracts" :key="c.id">
                <button v-if="can('contract:read')" type="button" class="secondary-button mp-contract-link" @click="emit('navigate','business','contracts',c.id)">
                  {{ c.contract_no }} · {{ c.title }}（{{ relationLabels[c.relation_type] || c.relation_type }}）
                </button>
                <span v-else>{{ c.contract_no }} · {{ c.title }}</span>
              </template>
            </template>
            <span v-else class="muted">当前尚未关联合同，可在合同管理中建立合同关系。</span>
          </div>
          <div class="m-only">
        <div v-if="rows.length" class="m-card-list">
          <article v-for="p in rows" :key="'m-'+p.id" class="m-card">
            <div class="m-card-head">
              <h4 class="m-card-title">{{ p.name }}</h4>
              <span class="mp-status" :class="p.status">{{ statusLabel(p.status) }}</span>
            </div>
            <div class="m-card-subrow">
              <button
                type="button"
                class="m-card-code"
                :class="{ copied: copiedNo === p.project_no }"
                @click="copyProjectNo(p.project_no)"
              >
                <span>{{ p.project_no }}</span>
                <small>{{ copiedNo === p.project_no ? '已复制' : '复制' }}</small>
              </button>
              <button v-for="n in projectServices(p).slice(1)" :key="n.service_type" type="button" class="m-card-code" @click="copyProjectNo(n.project_no)">{{n.project_no}}</button>
              <span class="mp-tag" :class="p.service_type">{{ serviceNamesOf(p) }}</span>
            </div>
            <div class="m-card-grid">
              <div class="m-card-kv"><span>甲方</span><b>{{ p.customer_name || '暂未指定' }}</b></div>
              <div class="m-card-kv"><span>项目负责人</span><b>{{ p.manager_name || '未分配' }}</b></div>
              <div class="m-card-kv"><span>服务日期</span><b>{{ date(p.planned_start) }}</b></div>
              <div class="m-card-kv"><span>技术负责人</span><b>{{ p.technical_lead_name || '未分配' }}</b></div>
            </div>
            <div class="m-card-actions">
              <button type="button" class="m-btn-primary" :data-route-row="p.id" @click="openWorkspace(p.id)">工作台 / 编辑</button>
              <button v-if="can('service:read')" type="button" class="secondary-button" @click="emit('navigate','service-workflow',null,p.id)">服务交付</button>
            </div>
          </article>
        </div>
        <DirectoryEmpty v-else :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="其他技术服务项目" @retry="retry" @clear="clearListFilters"/>
      </div>
      <TablePager :page="page" :page-size="pageSize" :total="totalRows" @update:page="turn" @update:page-size="resize" label="技术服务项目分页"/>
    </section>

        <section v-if="can('service:read')" class="panel mp-panel">
          <div class="mp-workspace-head">
            <div>
              <h3>技术服务交付工作包</h3>
              <p>现场服务记录、问题整改、照片批次、检测资料档案及报告交付均在「技术服务交付」中管理</p>
            </div>
            <div class="mp-actions">
              <button type="button" class="secondary-button" @click="emit('navigate','service-workflow',null,selectedProject.id)">进入技术服务交付</button>
            </div>
          </div>
          <div v-if="workPackages.length" class="mp-cards">
            <article v-for="w in workPackages" :key="w.id" class="mp-card">
              <div>
                <b>{{ w.package_no }} · {{ w.title }}</b>
                <small>执行人：{{ w.assignee_name || '未分配' }} · 计划日期：{{ date(w.planned_start) }} 至 {{ date(w.planned_end) }}</small>
              </div>
              <div class="mp-actions"><span class="mp-status" :class="w.status">{{ packageStatusLabels[w.status] || w.status }}</span><button v-if="can('service:read')" type="button" class="secondary-button" @click="emit('navigate','service-workflow',null,selectedProject.id,null,{workPackageId:w.id})">打开此工作包</button></div>
            </article>
          </div>
          <p v-else class="mp-hint">尚未建立服务工作包，可前往「技术服务交付」创建并推进现场服务、照片与报告。</p>
          <div class="m-only">
        <div v-if="rows.length" class="m-card-list">
          <article v-for="p in rows" :key="'m-'+p.id" class="m-card">
            <div class="m-card-head">
              <h4 class="m-card-title">{{ p.name }}</h4>
              <span class="mp-status" :class="p.status">{{ statusLabel(p.status) }}</span>
            </div>
            <div class="m-card-subrow">
              <button
                type="button"
                class="m-card-code"
                :class="{ copied: copiedNo === p.project_no }"
                @click="copyProjectNo(p.project_no)"
              >
                <span>{{ p.project_no }}</span>
                <small>{{ copiedNo === p.project_no ? '已复制' : '复制' }}</small>
              </button>
              <button v-for="n in projectServices(p).slice(1)" :key="n.service_type" type="button" class="m-card-code" @click="copyProjectNo(n.project_no)">{{n.project_no}}</button>
              <span class="mp-tag" :class="p.service_type">{{ serviceNamesOf(p) }}</span>
            </div>
            <div class="m-card-grid">
              <div class="m-card-kv"><span>甲方</span><b>{{ p.customer_name || '暂未指定' }}</b></div>
              <div class="m-card-kv"><span>项目负责人</span><b>{{ p.manager_name || '未分配' }}</b></div>
              <div class="m-card-kv"><span>服务日期</span><b>{{ date(p.planned_start) }}</b></div>
              <div class="m-card-kv"><span>技术负责人</span><b>{{ p.technical_lead_name || '未分配' }}</b></div>
            </div>
            <div class="m-card-actions">
              <button type="button" class="m-btn-primary" :data-route-row="p.id" @click="openWorkspace(p.id)">工作台 / 编辑</button>
              <button v-if="can('service:read')" type="button" class="secondary-button" @click="emit('navigate','service-workflow',null,p.id)">服务交付</button>
            </div>
          </article>
        </div>
        <DirectoryEmpty v-else :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="其他技术服务项目" @retry="retry" @clear="clearListFilters"/>
      </div>
      <TablePager :page="page" :page-size="pageSize" :total="totalRows" @update:page="turn" @update:page-size="resize" label="技术服务项目分页"/>
    </section>

        <section class="panel mp-panel">
          <div class="mp-workspace-head">
            <div>
              <h3>问题清单</h3>
              <p>当前项目登记的隐患与整改跟踪记录</p>
            </div>
          </div>
          <div v-if="issues.length" class="mp-cards">
            <article v-for="item in issues" :key="item.id" class="mp-card">
              <div>
                <b>#{{ item.id }} · {{ item.title }}</b>
                <small>严重程度：{{ severityLabels[item.severity] || item.severity }} · 责任人：{{ item.owner_name || '未分配' }} · 截止：{{ date(item.due_on) }}</small>
                <small v-if="item.resolution">处理结果：{{ item.resolution }}</small>
              </div>
              <span class="mp-status" :class="item.status">{{ issueStatusLabels[item.status] || item.status }}</span>
            </article>
          </div>
          <p v-else class="mp-hint">当前项目暂无问题清单记录。</p>
          <div class="m-only">
        <div v-if="rows.length" class="m-card-list">
          <article v-for="p in rows" :key="'m-'+p.id" class="m-card">
            <div class="m-card-head">
              <h4 class="m-card-title">{{ p.name }}</h4>
              <span class="mp-status" :class="p.status">{{ statusLabel(p.status) }}</span>
            </div>
            <div class="m-card-subrow">
              <button
                type="button"
                class="m-card-code"
                :class="{ copied: copiedNo === p.project_no }"
                @click="copyProjectNo(p.project_no)"
              >
                <span>{{ p.project_no }}</span>
                <small>{{ copiedNo === p.project_no ? '已复制' : '复制' }}</small>
              </button>
              <button v-for="n in projectServices(p).slice(1)" :key="n.service_type" type="button" class="m-card-code" @click="copyProjectNo(n.project_no)">{{n.project_no}}</button>
              <span class="mp-tag" :class="p.service_type">{{ serviceNamesOf(p) }}</span>
            </div>
            <div class="m-card-grid">
              <div class="m-card-kv"><span>甲方</span><b>{{ p.customer_name || '暂未指定' }}</b></div>
              <div class="m-card-kv"><span>项目负责人</span><b>{{ p.manager_name || '未分配' }}</b></div>
              <div class="m-card-kv"><span>服务日期</span><b>{{ date(p.planned_start) }}</b></div>
              <div class="m-card-kv"><span>技术负责人</span><b>{{ p.technical_lead_name || '未分配' }}</b></div>
            </div>
            <div class="m-card-actions">
              <button type="button" class="m-btn-primary" :data-route-row="p.id" @click="openWorkspace(p.id)">工作台 / 编辑</button>
              <button v-if="can('service:read')" type="button" class="secondary-button" @click="emit('navigate','service-workflow',null,p.id)">服务交付</button>
            </div>
          </article>
        </div>
        <DirectoryEmpty v-else :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="其他技术服务项目" @retry="retry" @clear="clearListFilters"/>
      </div>
      <TablePager :page="page" :page-size="pageSize" :total="totalRows" @update:page="turn" @update:page-size="resize" label="技术服务项目分页"/>
    </section>

        <section class="panel mp-panel">
          <LegacyProjectDocuments v-if="can('project:read')&&can('report:read')" :key="selectedProject.id" :project-id="Number(selectedProject.id)" :permissions="props.permissions" />
          <div class="mp-logs">
            <h4>项目动态</h4>
            <p v-for="x in selectedProject.logs||[]" :key="x.id" class="mp-log-line">{{ x.created_at }} · {{ x.actor_name || '系统' }} · {{ x.content }}</p>
            <p v-if="!(selectedProject.logs||[]).length" class="mp-hint">暂无项目动态。</p>
          </div>
          <div class="m-only">
        <div v-if="rows.length" class="m-card-list">
          <article v-for="p in rows" :key="'m-'+p.id" class="m-card">
            <div class="m-card-head">
              <h4 class="m-card-title">{{ p.name }}</h4>
              <span class="mp-status" :class="p.status">{{ statusLabel(p.status) }}</span>
            </div>
            <div class="m-card-subrow">
              <button
                type="button"
                class="m-card-code"
                :class="{ copied: copiedNo === p.project_no }"
                @click="copyProjectNo(p.project_no)"
              >
                <span>{{ p.project_no }}</span>
                <small>{{ copiedNo === p.project_no ? '已复制' : '复制' }}</small>
              </button>
              <button v-for="n in projectServices(p).slice(1)" :key="n.service_type" type="button" class="m-card-code" @click="copyProjectNo(n.project_no)">{{n.project_no}}</button>
              <span class="mp-tag" :class="p.service_type">{{ serviceNamesOf(p) }}</span>
            </div>
            <div class="m-card-grid">
              <div class="m-card-kv"><span>甲方</span><b>{{ p.customer_name || '暂未指定' }}</b></div>
              <div class="m-card-kv"><span>项目负责人</span><b>{{ p.manager_name || '未分配' }}</b></div>
              <div class="m-card-kv"><span>服务日期</span><b>{{ date(p.planned_start) }}</b></div>
              <div class="m-card-kv"><span>技术负责人</span><b>{{ p.technical_lead_name || '未分配' }}</b></div>
            </div>
            <div class="m-card-actions">
              <button type="button" class="m-btn-primary" :data-route-row="p.id" @click="openWorkspace(p.id)">工作台 / 编辑</button>
              <button v-if="can('service:read')" type="button" class="secondary-button" @click="emit('navigate','service-workflow',null,p.id)">服务交付</button>
            </div>
          </article>
        </div>
        <DirectoryEmpty v-else :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="其他技术服务项目" @retry="retry" @clear="clearListFilters"/>
      </div>
      <TablePager :page="page" :page-size="pageSize" :total="totalRows" @update:page="turn" @update:page-size="resize" label="技术服务项目分页"/>
    </section>
      </template>
      <div v-else class="panel mp-empty-workspace">请先在「其他技术服务」标签页选择一个项目，打开项目工作台。</div>
      <div class="m-only">
        <div v-if="rows.length" class="m-card-list">
          <article v-for="p in rows" :key="'m-'+p.id" class="m-card">
            <div class="m-card-head">
              <h4 class="m-card-title">{{ p.name }}</h4>
              <span class="mp-status" :class="p.status">{{ statusLabel(p.status) }}</span>
            </div>
            <div class="m-card-subrow">
              <button
                type="button"
                class="m-card-code"
                :class="{ copied: copiedNo === p.project_no }"
                @click="copyProjectNo(p.project_no)"
              >
                <span>{{ p.project_no }}</span>
                <small>{{ copiedNo === p.project_no ? '已复制' : '复制' }}</small>
              </button>
              <button v-for="n in projectServices(p).slice(1)" :key="n.service_type" type="button" class="m-card-code" @click="copyProjectNo(n.project_no)">{{n.project_no}}</button>
              <span class="mp-tag" :class="p.service_type">{{ serviceNamesOf(p) }}</span>
            </div>
            <div class="m-card-grid">
              <div class="m-card-kv"><span>甲方</span><b>{{ p.customer_name || '暂未指定' }}</b></div>
              <div class="m-card-kv"><span>项目负责人</span><b>{{ p.manager_name || '未分配' }}</b></div>
              <div class="m-card-kv"><span>服务日期</span><b>{{ date(p.planned_start) }}</b></div>
              <div class="m-card-kv"><span>技术负责人</span><b>{{ p.technical_lead_name || '未分配' }}</b></div>
            </div>
            <div class="m-card-actions">
              <button type="button" class="m-btn-primary" :data-route-row="p.id" @click="openWorkspace(p.id)">工作台 / 编辑</button>
              <button v-if="can('service:read')" type="button" class="secondary-button" @click="emit('navigate','service-workflow',null,p.id)">服务交付</button>
            </div>
          </article>
        </div>
        <DirectoryEmpty v-else :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="其他技术服务项目" @retry="retry" @clear="clearListFilters"/>
      </div>
      <TablePager :page="page" :page-size="pageSize" :total="totalRows" @update:page="turn" @update:page-size="resize" label="技术服务项目分页"/>
    </section>
  </section>

  <FormDialog ref="createDialog" :draft="newProject" v-if="createOpen" title="新建其他技术服务项目" :steps="['项目基本信息','项目负责人及服务日期']" :busy="busy||reserving||changingType" :error="error" @clear-error="error=''" save-label="创建项目" auto-open @close="closeCreate">
    <template #default="{step,finish}">
      <form class="mp-form" @submit.prevent="finish(createProject)">
        <div v-show="step===0" class="wizard-fields" data-wizard-step="0">
          <fieldset class="wide tech-services"><legend>服务类型（可多选）及项目编号</legend>
            <label v-for="t in serviceTypes" :key="t.value"><input type="checkbox"
              :checked="newProject.serviceTypes.includes(t.value)" :disabled="busy||reserving||changingType||(newProject.serviceTypes.length===1&&newProject.serviceTypes[0]===t.value)"
              @change="toggleService(t.value,$event.target.checked)"> {{t.label}}
              <small v-if="reservations[t.value]">{{reservations[t.value].number}}</small>
            </label>
            <small>各服务分别编号，共享同一份项目资料。</small>
          </fieldset>
          <label>项目名称<input v-model.trim="newProject.name" required maxlength="240"></label>
          <div v-if="similar.length" class="wide" aria-live="polite">
            <strong>项目可能已创建，打开已有项目可沿用编号并释放本次预留。</strong>
            <button v-for="p in similar" :key="p.id" class="contract-project-row" type="button" :disabled="busy||changingType" @click="reuseProject(p.id)">
              <b>{{p.project_no}} · 相似度 {{p.matchScore}}%</b><span>{{p.name}} · {{p.customer_name||'甲方待定'}} · {{p.linked?'已关联合同':'暂无合同'}}</span><small>打开项目</small>
            </button>
          </div>
          <label>项目面积（㎡）<input v-model="newProject.areaSqm" type="number" inputmode="decimal" min="0" max="999999999999.99" step="0.01" placeholder="选填"></label>
          <label v-if="can('partner:read')">中间人（选填）
            <SearchSelect v-model="newProject.partnerId" :remote="can('partner:read')?partnerCandidates:undefined" :options="partners" placeholder="搜索中间人…" empty-label="无中间人" aria-label="项目中间人" />
          </label>
          <label>其他编号（选填）<input v-model.trim="newProject.externalProjectNo" maxlength="160" placeholder="如有外部或历史参考编号可填写"></label>
          <label v-if="can('customer:read')" class="wide">
            所属甲方
            <SearchSelect v-model="newProject.customerId" :remote="can('customer:read')?activeCustomerCandidates:undefined" :options="customers" placeholder="搜索甲方名称…" empty-label="暂不指定甲方" aria-label="搜索并选择项目甲方" />
          </label>
          <label v-if="can('contract:read')" class="wide">
            关联合同（选填）
            <SearchSelect v-model="newProject.contractId" :remote="can('contract:read')?remoteContracts:undefined" @choose="cacheContractOption" empty-label="暂不关联（无合同项目）" aria-label="选择合同" preserve-type placeholder="暂不关联（无合同项目）" :options="availableContracts.map(c=>({id:String(c.id),name:`${c.contract_no} · ${c.title}`}))"/>
          </label>
        </div>
        <div v-show="step===1" class="wizard-fields" data-wizard-step="1">
          <label v-if="can('employee:read')">
            项目负责人
            <SearchSelect v-model="newProject.managerEmployeeId" :remote="can('employee:read')?activeEngineerCandidates:undefined" empty-label="未分配" aria-label="选择工程师" preserve-type placeholder="未分配" :options="(engineerOptions('')).map(e=>({id:String(e.id),name:e.full_name}))"/>
          </label>
          <label v-if="can('employee:read')">
            技术负责人
            <SearchSelect v-model="newProject.technicalLeadEmployeeId" :remote="can('employee:read')?activeEngineerCandidates:undefined" empty-label="未分配" aria-label="选择工程师" preserve-type placeholder="未分配" :options="(engineerOptions('')).map(e=>({id:String(e.id),name:e.full_name}))"/>
          </label>
          <label class="wide">服务日期<DatePicker v-model="newProject.plannedStart" aria-label="服务日期" /></label>
          <label class="wide">项目说明<textarea v-model="newProject.description" rows="2"></textarea></label>
          <button type="submit" class="primary-button" :disabled="busy||changingType">创建项目</button>
        </div>
      </form>
    </template>
  </FormDialog>
</template>

<style scoped>
.tech-services{display:flex;flex-wrap:wrap;align-items:center;gap:8px 16px;min-width:0}
.tech-services label{display:inline-flex;align-items:center;gap:6px}
.tech-services input[type=checkbox]{width:1rem;height:1rem;margin:0}

.contract-project-row{display:flex;flex-wrap:wrap;gap:8px;width:100%;margin-top:6px;padding:10px;text-align:left;cursor:pointer;background:transparent;color:var(--erp-text);border:1px solid var(--erp-border);border-radius:8px}
.contract-project-row span{flex:1;min-width:12em;overflow-wrap:anywhere}
.contract-project-row b,.contract-project-row small{color:var(--erp-accent)}
.other-project-module{display:grid;gap:16px;min-width:0}
.mp-tabs{display:flex;gap:8px;border-bottom:1px solid var(--erp-border);padding-bottom:9px}
.mp-tabs button{border:1px solid transparent;border-radius:10px;background:transparent;color:var(--erp-muted);padding:10px 17px;font:inherit;font-size:13px;font-weight:650;cursor:pointer}
.mp-tabs button.active{background:var(--erp-accent-soft);border-color:color-mix(in srgb,var(--erp-accent) 22%,transparent);color:var(--erp-accent)}
.mp-tabs button:disabled{opacity:.45;cursor:not-allowed}
.mp-panel{padding:22px;display:grid;gap:16px;align-content:start}
.mp-toolbar,.mp-workspace-head{display:flex;align-items:center;justify-content:space-between;gap:14px;flex-wrap:wrap}
.mp-toolbar h3,.mp-workspace-head h3{margin:0 0 5px;font-size:17px}
.mp-toolbar p,.mp-workspace-head p{margin:0;color:var(--erp-muted);font-size:12px}
.mp-tools{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.mp-tools input,.mp-tools select,.mp-form input,.mp-form select,.mp-form textarea{min-width:0;border:1px solid var(--erp-border);border-radius:9px;background:var(--erp-surface);color:var(--erp-text);padding:10px 11px;font:inherit;font-size:12px}
.mp-tools input{min-width:220px}
.mp-delivery-filters .search-select,.mp-delivery-filters select{max-width:240px}
.mp-tools.mp-tools-single{display:flex;align-items:center;justify-content:flex-end;gap:8px;flex-wrap:wrap;width:100%}
.mp-tools-single>input,.mp-tools-single>select,.mp-tools-single>button{height:36px;box-sizing:border-box;padding-top:0;padding-bottom:0;font-size:12px}
.mp-tools-single>input{min-width:170px;width:190px;flex:0 1 190px}
.mp-tools-single>select{flex:0 0 auto;width:auto}
.mp-date-range{display:inline-flex;align-items:center;gap:5px;flex-wrap:nowrap;flex:0 0 auto}
.mp-date-box{position:relative;display:inline-flex;align-items:center;width:142px;min-width:142px;flex:0 0 142px}
.mp-date-box :deep(.erp-date-picker){width:100%;min-width:0}
.mp-date-box :deep(.erp-date-picker>input){height:36px;padding:0 30px 0 9px!important;font-size:12px!important;box-sizing:border-box}
.mp-date-box.has-value :deep(.erp-date-picker>input){padding-right:48px!important}
.mp-date-box :deep(.erp-date-trigger){width:24px;height:24px;right:4px}
.mp-date-x{position:absolute;right:29px;top:50%;transform:translateY(-50%);width:16px;height:16px;padding:0;border:0;border-radius:999px;background:var(--erp-subtle);color:var(--erp-muted);font-size:12px;line-height:1;display:inline-flex;align-items:center;justify-content:center;cursor:pointer;z-index:2}
.mp-date-x:hover{background:var(--erp-border);color:var(--erp-text)}
.mp-date-sep{font-size:12px;color:var(--erp-muted);white-space:nowrap}
.mp-table-wrap{overflow:auto}
.mp-table :is(th,td):last-child{position:sticky;right:0;z-index:1;box-shadow:-1px 0 var(--erp-border);text-align:center}
.mp-table td:last-child{background:var(--erp-surface)}
.mp-table tbody tr:hover td:last-child{background:var(--erp-subtle)}
.mp-table td:last-child button+button{margin-left:6px}
.mp-table{width:100%;min-width:1080px;border-collapse:separate;border-spacing:0}
.mp-table th,.mp-table td{padding:13px 7px;border-bottom:1px solid var(--erp-border);text-align:left;font-size:12px;white-space:nowrap}
.mp-table th{background:var(--erp-subtle);color:var(--erp-muted);font-size:11px;font-weight:650}
.mp-table tbody tr:hover{background:var(--erp-subtle)}
.mp-number{font-weight:700;color:var(--erp-accent);font-variant-numeric:tabular-nums}
.mp-copy-no{display:inline-flex;align-items:center;gap:6px;border:1px solid transparent;border-radius:7px;background:transparent;color:var(--erp-accent);padding:3px 6px;margin:-3px -6px;font:inherit;font-weight:700;font-variant-numeric:tabular-nums;cursor:pointer;transition:background .15s,border-color .15s}
.mp-copy-no:hover,.mp-copy-no:focus-visible{background:var(--erp-accent-soft);border-color:color-mix(in srgb,var(--erp-accent) 26%,transparent)}
.mp-copy-no.inline{font-size:12px}
.mp-copy-hint{font-size:10px;font-weight:600;padding:1px 5px;border-radius:5px;background:var(--erp-accent-soft);color:var(--erp-accent);opacity:0;transition:opacity .15s}
.mp-copy-no:hover .mp-copy-hint,.mp-copy-no:focus-visible .mp-copy-hint,.mp-copy-no.copied .mp-copy-hint{opacity:1}
.mp-copy-no.copied .mp-copy-hint{background:#eaf7ef;color:#247347}
.mp-multi-no{border:1px solid color-mix(in srgb,var(--erp-accent) 30%,transparent);border-radius:7px;background:var(--erp-accent-soft);color:var(--erp-accent);padding:4px 8px;font:inherit;font-size:12px;font-weight:700;cursor:pointer;white-space:nowrap;transition:background .15s,border-color .15s}
.mp-multi-no:hover,.mp-multi-no:focus-visible{border-color:var(--erp-accent)}
.mp-numbers-modal{display:grid;gap:8px;padding:18px 20px}
.mp-numbers-item{display:flex;align-items:center;gap:10px;width:100%;padding:11px 13px;border:1px solid var(--erp-border);border-radius:10px;background:var(--erp-surface);color:var(--erp-text);font:inherit;text-align:left;cursor:pointer;transition:border-color .15s,background .15s}
.mp-numbers-item:hover,.mp-numbers-item:focus-visible{border-color:var(--erp-accent);background:var(--erp-accent-soft)}
.mp-numbers-item.copied{border-color:#bfe2cd;background:#eaf7ef}
.mp-numbers-code{flex:1;font-variant-numeric:tabular-nums;font-size:13px;color:var(--erp-accent)}
.mp-numbers-hint{font-size:11px;color:var(--erp-muted);white-space:nowrap}
.mp-ws-meta{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.mp-name{font-weight:650;max-width:250px;overflow:hidden;text-overflow:ellipsis}
.mp-tag{display:inline-flex;padding:3px 9px;border-radius:999px;font-size:11px;font-weight:650;background:#eef1f6;color:#556377}
.mp-tag.fire_inspection{background:#edf3ff;color:#315fc0}
.mp-tag.fire_assessment{background:#f3efff;color:#5e43b5}
.mp-tag.fire_evaluation{background:#fff3e8;color:#b25915}
.mp-tag.other{background:#eef1f6;color:#556377}
.mp-status{display:inline-flex;padding:4px 9px;border-radius:7px;background:#f0f2f5;color:#687386;font-size:11px;font-weight:650}
.mp-status.in_progress{background:#edf3ff;color:#315fc0}
.mp-status.completed,.mp-status.resolved,.mp-status.closed{background:#eaf7ef;color:#247347}
.mp-status.paused,.mp-status.blocked{background:#fff4df;color:#9b6b13}
.mp-status.cancelled,.mp-status.open{background:#fff1f0;color:#b42318}
.mp-empty,.mp-empty-workspace{text-align:center;padding:54px 16px;color:var(--erp-muted)}
.mp-empty p{font-size:12px}
.mp-workspace{display:grid;gap:14px}
.mp-back{border:0;background:transparent;color:var(--erp-accent);padding:0;margin-bottom:9px;font:inherit;font-size:12px;cursor:pointer}
.mp-head-actions{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.mp-form{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}
.mp-form label{display:grid;gap:6px;font-size:12px;color:var(--erp-muted)}
.mp-form .wide{grid-column:1/-1}
.mp-form textarea{resize:vertical}
.mp-actions{display:flex;justify-content:flex-end;gap:8px}
.mp-contracts{display:flex;gap:9px;align-items:center;flex-wrap:wrap;border-top:1px solid var(--erp-border);padding-top:12px;font-size:12px}
.mp-contracts span,.mp-hint{color:var(--erp-muted);font-size:12px;margin:0}
.mp-contract-link{font-size:12px;padding:6px 10px}
.mp-cards{display:grid;gap:9px}
.mp-card{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;border:1px solid var(--erp-border);border-radius:10px;padding:12px}
.mp-card b{display:block;font-size:12px}
.mp-card small{display:block;margin-top:5px;color:var(--erp-muted);font-size:11px}
.mp-logs{display:grid;gap:6px}
.mp-logs h4{margin:4px 0 6px;font-size:14px}
.mp-log-line{font-size:12px;color:var(--erp-muted);padding:6px 0;border-bottom:1px solid var(--erp-border);margin:0}
@media(max-width:767.98px){
  .other-project-module,.mp-workspace,.mp-cards{grid-template-columns:minmax(0,1fr);min-width:0;max-width:100%}
  .mp-panel{grid-template-columns:minmax(0,1fr);padding:12px;min-width:0;max-width:100%}
  .mp-toolbar,.mp-workspace-head{min-width:0;max-width:100%}
  .mp-toolbar>div,.mp-workspace-head>div{min-width:0;max-width:100%}
  .mp-form{grid-template-columns:minmax(0,1fr)}
  .mp-tools{width:100%;min-width:0;display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px}
  .mp-tools input{min-width:0;width:100%;box-sizing:border-box}
  .mp-mobile-filter-stack{width:100%;min-width:0;max-width:100%;display:grid;grid-template-columns:minmax(0,1fr);gap:8px}
  .mp-tabs{overflow-x:auto;-webkit-overflow-scrolling:touch;scrollbar-width:none;min-width:0;max-width:100%}
  .mp-tabs::-webkit-scrollbar{display:none}
  .mp-tabs button{flex:0 0 auto;white-space:nowrap;min-height:44px}
  .mp-head-actions{width:100%;min-width:0}
  .mp-head-actions button{flex:1 1 auto;justify-content:center}
  .mp-actions{flex-wrap:wrap;width:100%;min-width:0}
  .mp-actions button{flex:1 1 auto;justify-content:center}
  .mp-back{min-height:36px;display:inline-flex;align-items:center}
}
</style>
