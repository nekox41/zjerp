<script setup>
import ErpIcon from './theme/ErpIcon.vue'
import { computed, nextTick, onBeforeUnmount, onMounted, provide, ref, watch } from 'vue'
import { api } from './api'
import {activeFormStatus} from './form-draft.mjs'
import {startViews,forgetViews,enterView,viewStamp,isThisSession,currentViewKey} from './route-view'
import { useViewport } from './useViewport'
import BusinessModule from './BusinessModule.vue'
import {lazyRoute} from './lazyRoute'
import ThemeSwitch from './ThemeSwitch.vue'
import OverviewStats from './OverviewStats.vue'
// Keep common contract/project work eager; independent modules load on demand.
const ServiceWorkflow=lazyRoute(()=>import('./ServiceWorkflow.vue'))
const InspectionTemplateLibrary=lazyRoute(()=>import('./InspectionTemplateLibrary.vue'))
const PartnerMaintenance=lazyRoute(()=>import('./PartnerMaintenance.vue'))
const AccountManagement=lazyRoute(()=>import('./AccountManagement.vue'))
const MigrationConsole=lazyRoute(()=>import('./MigrationConsole.vue'))
const SystemStatus=lazyRoute(()=>import('./SystemStatus.vue'))
const PdfColorSplit=lazyRoute(()=>import('./PdfColorSplit.vue'))
const EquipmentManagement=lazyRoute(()=>import('./EquipmentManagement.vue'))

const { isMobile } = useViewport()

const loading = ref(true)
const submitting = ref(false)
const initialized = ref(true)
const user = ref(null)
const overviewFailure=ref(''), overviewUpdatedAt=ref('')
function clearOverview(){overviewStats.value=null;overviewFailure.value='';overviewUpdatedAt.value='';overviewLoading.value=false}
const overviewStats = ref(null)
const overviewLoading = ref(false)
const error = ref('')
const notice = ref('')
const tab = ref('overview')
const destination = ref(null)
const navigationKey = ref(0)
const mobileHub = ref(null) // null | 'business' | 'more'
const mobileOrigin = ref('business') // 'overview' | 'business' | 'more' | 'equipment'
const mobileTopbarAction = ref(null)
let navigationRequest = 0
let erpHistoryDepth = 0
let originHistoryDepth = -1
let isApplyingHistory = false
let sessionRequest=0, workspaceRequest=0, undoEntry=null
const verificationError=ref('')
const permissionPending=ref(false),permissionShield=ref(null)
let shieldObserver=null,suspendedFocus=null
function raisePermissionShield(){
 const el=permissionShield.value
 if(!permissionPending.value||!el?.isConnected)return
 if(el.open)el.close()
 el.showModal()
}
function stopPermissionShield(restoreFocus=true){
 shieldObserver?.disconnect();shieldObserver=null
 document.documentElement.classList.remove('erp-permission-suspended')
 if(permissionShield.value?.open)permissionShield.value.close()
 const prior=suspendedFocus;suspendedFocus=null
 if(restoreFocus&&prior?.isConnected)nextTick(()=>prior.focus?.({preventScroll:true}))
}
watch(permissionPending,pending=>{
 if(!pending){stopPermissionShield();return}
 suspendedFocus=document.activeElement
 document.documentElement.classList.add('erp-permission-suspended')
 raisePermissionShield()
 // A request started before suspension may still open a native dialog.
 shieldObserver=new MutationObserver(records=>{
  if(records.some(record=>record.type==='attributes'&&record.target!==permissionShield.value&&record.target.matches('dialog[open]')))raisePermissionShield()
 })
 shieldObserver.observe(document.body,{subtree:true,attributes:true,attributeFilter:['open']})
},{flush:'sync'})
onBeforeUnmount(()=>stopPermissionShield(false))
provide('route-entry',currentViewKey)
provide('has-route-parent',()=>erpHistoryDepth>0)
function canLeave(){
 const {dirty,busy}=activeFormStatus()
 if(busy){error.value='正在保存，请稍后再离开。';return false}
 return !dirty||window.confirm('有未保存的更改，确定放弃并离开？')
}
function beforeUnload(event){const {dirty,busy}=activeFormStatus();if(dirty||busy){event.preventDefault();event.returnValue=''}}
function allowedTab(target,section,type){
 switch(target){
 case 'overview':return true
 case 'equipment':case 'pdf-color-split':return can('workspace:read')
 case 'identities':case 'migration':case 'system-status':return can('identity:write')
 case 'inspection-templates':return can('report:template:write')
 case 'service-workflow':return can('service:read')
 case 'business':return section==='projects'&&type==='maintenance'?(can('project:read')||can('maintenance:read')):can(({customers:'customer:read',contracts:'contract:read',projects:'project:read',employees:'employee:read'})[section])
 case 'partner-maintenance':return section==='maintenance'?can('maintenance:read')&&can('project:read'):section==='leadership'?can('project:read')&&can('project:write'):section==='links'?can('contract:read'):section==='partners'&&can('partner:read')
 default:return false
 }
}

provide('setMobileTopbarAction', (action) => {
  mobileTopbarAction.value = action
})

const projectTypes = [
  { type: 'maintenance', title: '维保项目' },
  { type: 'other', title: '其他技术服务' }
]
const navGroups = ref({
  contracts: true,
  materials: false,
  tools: true,
  system: false
})

const can = permission => user.value?.permissions?.includes(permission)

const mobileActiveRoot = computed(() => {
  if (mobileHub.value === 'business') return 'business'
  if (mobileHub.value === 'more') return 'more'
  if (tab.value === 'overview') return 'overview'
  if (tab.value === 'equipment') return 'equipment'
  return mobileOrigin.value === 'more' ? 'more' : 'business'
})

const isImmersiveMobile = computed(() => {
  if (!isMobile.value) return false
  if (mobileHub.value) return false
  return !['overview', 'equipment'].includes(tab.value)
})

const pageTitle = computed(() => {
  if (mobileHub.value === 'business') return '业务中心'
  if (mobileHub.value === 'more') return '工具与系统'
  if (tab.value === 'business') return destination.value?.section === 'projects'
    ? (destination.value?.serviceType === 'maintenance' ? '维保项目' : '其他技术服务')
    : ({ employees: '员工档案', customers: '甲方管理', contracts: '合同管理' })[destination.value?.section] || '业务档案'
  if (tab.value === 'partner-maintenance') return ({ partners: '中间人管理', links: '合同关联与附件', leadership: '项目人员', maintenance: '维保项目详情' })[destination.value?.section] || '中间人管理'
  return ({ overview: '概览', equipment: '设备管理', identities: '账户管理', migration: '数据迁移', 'system-status': '系统状态', 'pdf-color-split': '分色打印', 'service-workflow': '检测资料与报告编制', 'inspection-templates': '检测报告模板' })[tab.value] || '概览'
})

const desktopPageTitle = computed(() => {
  if (tab.value === 'business') return destination.value?.section === 'projects'
    ? (destination.value?.serviceType === 'maintenance' ? '维保项目' : '其他技术服务')
    : ({ employees: '员工档案', customers: '甲方管理', contracts: '合同管理' })[destination.value?.section] || '业务档案'
  if (tab.value === 'partner-maintenance') return ({ partners: '中间人管理', links: '合同关联与附件', leadership: '项目人员', maintenance: '维保项目详情' })[destination.value?.section] || '中间人管理'
  return ({ overview: '首页', equipment: '设备管理', identities: '账户管理', migration: '数据迁移', 'system-status': '系统状态', 'pdf-color-split': '分色打印', 'service-workflow': '检测资料与报告编制', 'inspection-templates': '检测报告模板' })[tab.value] || '首页'
})

const mobileBackLabel = computed(() => {
  return ({ overview: '概览', business: '业务', more: '更多', equipment: '设备' })[mobileOrigin.value] || '业务'
})

const businessHubGroups = computed(() => {
  const core = [
    can('contract:read') && {
      key: 'contracts',
      icon: 'contract',
      title: '合同管理',
      desc: '合同台账、服务类别、金额与附件管理',
      badge: overviewStats.value?.totalContracts != null ? `${overviewStats.value.totalContracts} 份` : '',
      action: () => navigate('business', 'contracts')
    },
    (can('project:read') || can('maintenance:read')) && {
      key: 'maintenance',
      icon: 'maintenance',
      title: '维保项目',
      desc: '维保服务台账、维保卡生成与邮寄登记',
      badge: overviewStats.value?.activeMaintenanceProjects != null ? `在期 ${overviewStats.value.activeMaintenanceProjects}` : '',
      action: () => navigate('business', 'projects', null, 'maintenance')
    },
    can('project:read') && {
      key: 'other-projects',
      icon: 'project',
      title: '其他技术服务',
      desc: '消防检测、评定、评估项目与编号申请',
      badge: overviewStats.value?.otherServiceProjects != null ? `${overviewStats.value.otherServiceProjects} 个` : '',
      action: () => navigate('business', 'projects', null, 'other')
    },
    can('service:read') && {
      key: 'service-workflow',
      icon: 'workflow',
      title: '检测资料与报告编制',
      desc: '整理现场记录、整改资料与照片，编制并审核检测报告',
      badge: '',
      action: () => navigate('service-workflow')
    }
  ].filter(Boolean)

  const archive = [
    can('customer:read') && {
      key: 'customers',
      icon: 'customer',
      title: '甲方管理',
      desc: '甲方单位主体资料、联系人与历史记录',
      badge: overviewStats.value?.totalCustomers != null ? `${overviewStats.value.totalCustomers} 家` : '',
      action: () => navigate('business', 'customers')
    },
    can('partner:read') && {
      key: 'partners',
      icon: 'partner',
      title: '中间人管理',
      desc: '业务介绍人及合作方联系资料',
      badge: '',
      action: () => navigate('partner-maintenance', 'partners')
    },
    can('employee:read') && {
      key: 'employees',
      icon: 'employee',
      title: '员工档案',
      desc: '操作员与工程师资质、证件附件管理',
      badge: '',
      action: () => navigate('business', 'employees')
    },
    can('contract:read') && {
      key: 'links',
      icon: 'migration',
      title: '合同关联与附件',
      desc: '维护合同合作方分成与关联合同项目',
      badge: '',
      action: () => navigate('partner-maintenance', 'links')
    },
    (can('project:read') && can('project:write')) && {
      key: 'leadership',
      icon: 'partner',
      title: '项目人员分配',
      desc: '指定项目负责人与技术负责人',
      badge: '',
      action: () => navigate('partner-maintenance', 'leadership')
    }
  ].filter(Boolean)

  return [
    { title: '核心业务', items: core },
    { title: '往来资料与关联', items: archive }
  ].filter(g => g.items.length)
})

const moreHubGroups = computed(() => {
  const tools = [
    can('workspace:read') && {
      key: 'pdf-color-split',
      icon: 'split',
      title: 'PDF 分色打印',
      desc: '自动逐页识别黑白与彩色内容并重组拆分',
      action: () => sidebar('pdf-color-split')
    },
    can('report:template:write') && {
      key: 'inspection-templates',
      icon: 'template',
      title: '检测报告模板',
      desc: '维护公共基础模板与各消防系统 Word 章节',
      action: () => sidebar('inspection-templates')
    }
  ].filter(Boolean)

  const system = [
    can('identity:write') && {
      key: 'identities',
      icon: 'account',
      title: '账户管理',
      desc: '维护员工与管理员登录账号及权限分级',
      action: () => sidebar('identities')
    },
    can('identity:write') && {
      key: 'system-status',
      icon: 'status',
      title: '系统状态 / UPnP',
      desc: '公网 IPv4 映射、数据库健康度与存储空间',
      action: () => sidebar('system-status')
    },
    can('identity:write') && {
      key: 'migration',
      icon: 'migration',
      title: 'SQL 数据迁移',
      desc: '导入旧版 MySQL 导出文件并同步编号池',
      action: () => sidebar('migration')
    }
  ].filter(Boolean)

  return [
    { title: '实用工具', items: tools },
    { title: '系统与运维', items: system }
  ].filter(g => g.items.length)
})

function defaultOriginFor(targetTab) {
  if (['pdf-color-split', 'inspection-templates', 'identities', 'migration', 'system-status'].includes(targetTab)) return 'more'
  if (targetTab === 'overview') return 'overview'
  if (targetTab === 'equipment') return 'equipment'
  return 'business'
}

function buildHash(state) {
  if (state.mobileHub === 'business') return '#/business-hub'
  if (state.mobileHub === 'more') return '#/more-hub'
  if (state.tab === 'business') {
    const sec = state.destination?.section || 'customers'
    const st = sec === 'projects' ? `/${state.destination?.serviceType || 'other'}` : ''
    const id = state.destination?.id ? `/${state.destination.id}` : ''
    const card=state.destination?.cardStatus
    const deep=sec==='projects'&&state.destination?.serviceType==='maintenance'&&!id&&['active','active_pending_mail','active_missing','active_mailed'].includes(card)?'?cardStatus='+card:''
    return `#/business/${sec}${st}${id}${deep}`
  }
  if (state.tab === 'partner-maintenance') {
    const sec = state.destination?.section || 'partners'
    const id = state.destination?.id ? `/${state.destination.id}` : ''
    return `#/partner-maintenance/${sec}${id}`
  }
  const id = state.destination?.id ? `/${state.destination.id}` : ''
  return `#/${state.tab}${id}`
}

function snapshotState() {
  return {
    tab: tab.value,
    destination: destination.value ? JSON.parse(JSON.stringify(destination.value)) : null,
    mobileHub: mobileHub.value,
    mobileOrigin: mobileOrigin.value
  }
}

function syncHistory(mode = 'push') {
  if (isApplyingHistory || !user.value) return
  if(mode==='push')enterView()
  const snap = {...snapshotState(),...viewStamp()}
  const hash = buildHash(snap)
  if (mode === 'replace') {
    const suffix=window.location.hash.split('?')[1]
    window.history.replaceState({ ...snap, erpDepth: erpHistoryDepth, originHistoryDepth }, '', hash+(suffix&&window.location.hash.split('?')[0]===hash?'?'+suffix:''))
  } else {
    erpHistoryDepth += 1
    window.history.pushState({ ...snap, erpDepth: erpHistoryDepth, originHistoryDepth }, '', hash)
  }
}

function applyHashOrDefault() {
  const raw = window.location.hash.split('?')[0].replace(/^#\/?/, '')
  if (!raw) {
    syncHistory('replace')
    return
  }
  const parts = raw.split('/').filter(Boolean)
  if (parts[0] === 'business-hub') {
    mobileHub.value = 'business'
    tab.value = 'overview'
    destination.value = null
    syncHistory('replace')
    return
  }
  if (parts[0] === 'more-hub') {
    mobileHub.value = 'more'
    tab.value = 'overview'
    destination.value = null
    syncHistory('replace')
    return
  }
  if (parts[0] === 'business' && parts[1]) {
    const sec = parts[1]
    const st = sec === 'projects' ? (parts[2] || 'other') : null
    const idRaw = sec === 'projects' ? parts[3] : parts[2]
    const id = idRaw ? Number(idRaw) : null
    void navigate('business', sec, id, st, { __fromHash: true })
    return
  }
  if (parts[0] === 'partner-maintenance' && parts[1]) {
    void navigate('partner-maintenance', parts[1], parts[2] ? Number(parts[2]) : null, null, { __fromHash: true })
    return
  }
  if (parts[0] === 'service-workflow') {
    void navigate('service-workflow', null, parts[1] ? Number(parts[1]) : null, null, { __fromHash: true })
    return
  }
  if (['overview', 'equipment', 'identities', 'migration', 'system-status', 'pdf-color-split', 'inspection-templates'].includes(parts[0])) {
    sidebar(parts[0], false)
    syncHistory('replace')
    return
  }
  syncHistory('replace')
}

function onPopState(event) {
  if (!user.value) return
  const st = event.state
  if(undoEntry&&st?.viewId===undoEntry){undoEntry=null;return}
  undoEntry=null
  if(permissionPending.value||!canLeave()){
    if(isThisSession(st)&&Number.isInteger(st.erpDepth)&&erpHistoryDepth!==st.erpDepth){
      undoEntry=currentViewKey();window.history.go(erpHistoryDepth-st.erpDepth)
    }else syncHistory('replace')
    return
  }
  isApplyingHistory = true
  mobileTopbarAction.value = null
  if(isThisSession(st)&&st.tab&&allowedTab(st.tab,st.destination?.section,st.destination?.serviceType)){
    enterView(st)
    navigationRequest++
    tab.value = st.tab
    destination.value = st.destination || null
    mobileHub.value = st.mobileHub || null
    mobileOrigin.value = st.mobileOrigin || defaultOriginFor(st.tab)
    if (typeof st.erpDepth === 'number') erpHistoryDepth = st.erpDepth
    if (typeof st.originHistoryDepth === 'number') originHistoryDepth = st.originHistoryDepth
    navigationKey.value++
    if (st.tab === 'overview' && !st.mobileHub) void loadWorkspace()
  }else if(st?.erpEpoch){
    enterView();tab.value='overview';destination.value=null;mobileHub.value=null;erpHistoryDepth=0;originHistoryDepth=-1;navigationKey.value++;navigationRequest++
    isApplyingHistory=false;syncHistory('replace')
  }else{
    enterView();isApplyingHistory=false;applyHashOrDefault()
  }
  isApplyingHistory = false
}

function switchMobileRoot(rootKey) {
  if(!canLeave())return
  mobileTopbarAction.value = null
  navigationRequest++
  if (rootKey === 'business') {
    mobileHub.value = 'business'
    syncHistory('push')
    return
  }
  if (rootKey === 'more') {
    mobileHub.value = 'more'
    syncHistory('push')
    return
  }
  mobileHub.value = null
  destination.value = null
  navigationKey.value++
  tab.value = rootKey
  if (rootKey === 'overview') void loadWorkspace()
  syncHistory('push')
}

function goBackMobile() {
  const targetHub = mobileOrigin.value || 'business'
  if (erpHistoryDepth > 0 && window.history.length > 1) {
    window.history.back()
    return
  }
  switchMobileRoot(targetHub)
}

async function navigate(target, section = null, id = null, serviceType = null, extra = null) {
  const fromHash = Boolean(extra && extra.__fromHash)
  if(!fromHash&&!canLeave())return
  const cleanExtra = extra ? { ...extra } : null
  if (cleanExtra && '__fromHash' in cleanExtra) delete cleanExtra.__fromHash
  if (fromHash) {
    mobileOrigin.value = defaultOriginFor(target)
    originHistoryDepth = -1
  } else {
    const currentRoot = mobileHub.value ? mobileHub.value : (['overview', 'equipment'].includes(tab.value) ? tab.value : null)
    if (currentRoot) {
      mobileOrigin.value = currentRoot
      originHistoryDepth = erpHistoryDepth
    } else if (!mobileOrigin.value) {
      mobileOrigin.value = defaultOriginFor(target)
    }
  }
  mobileTopbarAction.value = null
  if (!section && ['overview', 'equipment', 'identities', 'migration', 'system-status', 'pdf-color-split', 'inspection-templates'].includes(target)) {
    sidebar(target, !fromHash, true)
    return
  }
  if(!allowedTab(target,section,serviceType))return
  const request = ++navigationRequest
  let deferred=false
  if (target === 'business' && section === 'projects' && id && !serviceType) {
    deferred=true
    try { serviceType = (await api('/business/projects/' + id)).service_type } catch (e) { if (request === navigationRequest) error.value = e.message; return }
  }
  if (request !== navigationRequest || permissionPending.value || (deferred&&!canLeave())) return
  navigationKey.value++
  if ((target === 'business' && ['employees', 'customers'].includes(section)) || (target === 'partner-maintenance' && section === 'partners')) {
    navGroups.value.materials = true
  } else if ((target === 'business' && ['contracts', 'projects'].includes(section)) || (target === 'partner-maintenance' && ['links', 'leadership', 'maintenance'].includes(section))) {
    navGroups.value.contracts = true
  }
  mobileHub.value = null
  destination.value = { section, id, serviceType: section === 'projects' ? (serviceType || 'other') : (serviceType || null), ...(cleanExtra || {}) }
  tab.value = target
  syncHistory(fromHash ? 'replace' : 'push')
}

function sidebar(target, push = true, checked=false) {
  if(!allowedTab(target)||(!checked&&push&&!canLeave()))return
  if (!push) {
    mobileOrigin.value = defaultOriginFor(target)
    originHistoryDepth = -1
  } else {
    const currentRoot = mobileHub.value ? mobileHub.value : (['overview', 'equipment'].includes(tab.value) ? tab.value : null)
    if (currentRoot) {
      mobileOrigin.value = currentRoot
      originHistoryDepth = erpHistoryDepth
    } else {
      mobileOrigin.value = defaultOriginFor(target)
    }
  }
  mobileTopbarAction.value = null
  navigationRequest++
  mobileHub.value = null
  destination.value = null
  navigationKey.value++
  if (target === 'inspection-templates') navGroups.value.materials = true
  if (target === 'pdf-color-split') navGroups.value.tools = true
  if (target === 'identities' || target === 'migration' || target === 'system-status') navGroups.value.system = true
  if (target === 'overview') void loadWorkspace()
  tab.value = target
  if (push) syncHistory('push')
}

function activeBusiness(section, type = null) {
  if (tab.value !== 'business' || destination.value?.section !== section) return false
  if (type === null) return true
  return type === 'maintenance' ? destination.value?.serviceType === 'maintenance' : destination.value?.serviceType !== 'maintenance'
}

const loginForm = ref({ username: '', password: '' })
const bootstrapForm = ref({ token: '', username: 'admin', displayName: '系统管理员', password: '', confirm: '' })

function clearSession(){
 ++sessionRequest;++workspaceRequest;++navigationRequest
 sessionStorage.removeItem('erp-next-token');forgetViews()
 permissionPending.value=false;permissionCheck=null;user.value=null;clearOverview();tab.value='overview';destination.value=null;mobileHub.value=null;mobileTopbarAction.value=null
 mobileOrigin.value='business';erpHistoryDepth=0;originHistoryDepth=-1;undoEntry=null;verificationError.value='';loading.value=false
 loginForm.value.password='';error.value='';notice.value=''
 window.history.replaceState(null,'',window.location.pathname+window.location.search)
}
let permissionCheck=null
function onPermissionDenied(event){
 if(permissionCheck||!user.value)return
 const seq=sessionRequest,previous=user.value
 permissionPending.value=true;verificationError.value=''
 ++workspaceRequest;clearOverview()
 const check=api('/auth/me',{signal:AbortSignal.timeout(15000)}).then(me=>{
  if(seq!==sessionRequest)return
  if(!Array.isArray(me?.permissions))throw new Error('无法确认账户权限')
  if(String(me.id??'')!==String(previous.id??'')){onUnauthorized();return}
  if(JSON.stringify(me.permissions)!==JSON.stringify(previous.permissions)){
   user.value=me;navigationKey.value++
   notice.value='账户权限已变化。工作区已重新加载，请检查未保存操作。'
  }
  if(!allowedTab(tab.value,destination.value?.section,destination.value?.serviceType)){
   tab.value='overview';destination.value=null;mobileHub.value=null;enterView();navigationKey.value++;syncHistory('replace')
  }
  permissionPending.value=false
  if(tab.value==='overview'&&!mobileHub.value&&event?.detail?.path!=='/business/overview')void loadWorkspace()
 }).catch(e=>{
  if(seq!==sessionRequest)return
  if([401,403].includes(e.status))onUnauthorized()
  else verificationError.value='暂时无法验证权限，请重试。'
 }).finally(()=>{if(permissionCheck===check)permissionCheck=null})
 permissionCheck=check
}
function retryPermissions(){if(user.value)onPermissionDenied();else void refresh()}
function neutralRoute(){
 tab.value='overview';destination.value=null;mobileHub.value=null;mobileOrigin.value='overview';originHistoryDepth=-1;erpHistoryDepth=0
 navigationKey.value++;syncHistory('replace')
}
function onUnauthorized(){clearSession();notice.value='登录已失效，请重新登录。'}
async function refresh(){
 const seq=++sessionRequest
 permissionPending.value=false;clearOverview();++workspaceRequest
 loading.value=true;verificationError.value='';error.value=''
 try{
  const status=await api('/bootstrap/status',{signal:AbortSignal.timeout(15000)})
  if(seq!==sessionRequest)return
  if(typeof status?.initialized!=='boolean')throw new Error('初始化状态响应无效')
  initialized.value=status.initialized
  const token=sessionStorage.getItem('erp-next-token')
  if(!initialized.value){if(token)clearSession();return}
  if(!token)return
  let me
  try{me=await api('/auth/me',{signal:AbortSignal.timeout(15000)})}
  catch(e){if(seq!==sessionRequest)return;if([401,403].includes(e.status)){onUnauthorized();return}throw e}
  if(seq!==sessionRequest||sessionStorage.getItem('erp-next-token')!==token)return
  if(!me||!Array.isArray(me.permissions))throw new Error('无法确认账户权限')
  startViews(me)
  const st=history.state;enterView(st);user.value=me
  if(isThisSession(st)&&st.tab&&allowedTab(st.tab,st.destination?.section,st.destination?.serviceType)){
   tab.value=st.tab;destination.value=st.destination||null;mobileHub.value=st.mobileHub||null
   mobileOrigin.value=st.mobileOrigin||defaultOriginFor(st.tab);erpHistoryDepth=st.erpDepth||0;originHistoryDepth=st.originHistoryDepth??-1
  }else if(st?.erpEpoch)neutralRoute();else applyHashOrDefault()
  if(tab.value==='overview'&&!mobileHub.value)void loadWorkspace()
 }catch(e){if(seq===sessionRequest){user.value=null;verificationError.value='暂时无法验证工作空间：'+(e.message||'网络连接失败')}}
 finally{if(seq===sessionRequest)loading.value=false}
}
async function loadWorkspace(){
 if(!can('workspace:read'))return
 const seq=++workspaceRequest;overviewLoading.value=true;overviewFailure.value=''
 try{const result=await api('/business/overview');if(seq===workspaceRequest){if(typeof result?.asOfDate!=='string')throw new Error('统计响应无效');overviewStats.value=result;overviewUpdatedAt.value=new Date().toISOString()}}
 catch(e){if(seq===workspaceRequest)overviewFailure.value=e.message||'请稍后重试'}
 finally{if(seq===workspaceRequest)overviewLoading.value=false}
}

async function bootstrap() {
  error.value = ''; notice.value = ''
  if (bootstrapForm.value.password !== bootstrapForm.value.confirm) { error.value = '两次输入的密码不一致'; return }
  submitting.value = true
  try {
    await api('/bootstrap/admin', { method: 'POST', headers: { 'X-Bootstrap-Token': bootstrapForm.value.token }, body: JSON.stringify({
      username: bootstrapForm.value.username, displayName: bootstrapForm.value.displayName, password: bootstrapForm.value.password
    }) })
    initialized.value = true
    notice.value = '管理员已创建，请使用新账号登录。'
    loginForm.value.username = bootstrapForm.value.username
    bootstrapForm.value = { token: '', username: 'admin', displayName: '系统管理员', password: '', confirm: '' }
  } catch (e) { error.value = e.message }
  finally { submitting.value = false }
}

async function login() {
  error.value = ''; notice.value = ''; submitting.value = true
  try {
    const result = await api('/auth/login', { method: 'POST', body: JSON.stringify(loginForm.value) })
    if(!result?.token||!Array.isArray(result.permissions))throw new Error('登录响应无效，请重试')
    const staleRoute=Boolean(history.state?.erpEpoch)
    ++sessionRequest;permissionCheck=null;permissionPending.value=false;startViews(result,true);enterView();loginForm.value.password=''
    sessionStorage.setItem('erp-next-token', result.token)
    user.value = { id: result.id, username: result.username, displayName: result.displayName, permissions: result.permissions }
    if(staleRoute)neutralRoute();else applyHashOrDefault();if(tab.value==='overview')void loadWorkspace()
  } catch (e) { error.value = e.message }
  finally { submitting.value = false }
}

async function logout(force=false){
 if(force!==true&&!canLeave())return
 // Capture the current Authorization header before clearing the local session.
 const remote=api('/auth/logout',{method:'POST'}).catch(()=>{})
 clearSession();await remote
}

watch(isMobile, (mobile) => {
  if (!mobile && mobileHub.value) {
    mobileHub.value = null
  }
})

onMounted(() => {
  window.addEventListener('popstate', onPopState)
  window.addEventListener('beforeunload',beforeUnload)
  window.addEventListener('erp-session-invalid',onUnauthorized)
  window.addEventListener('erp-permission-denied',onPermissionDenied)
  void refresh()
})
onBeforeUnmount(() => {
  window.removeEventListener('popstate', onPopState)
  window.removeEventListener('beforeunload',beforeUnload)
  window.removeEventListener('erp-session-invalid',onUnauthorized)
  window.removeEventListener('erp-permission-denied',onPermissionDenied)
})
</script>

<template>
  <main v-if="loading" class="loading-screen"><div class="loader"></div><span>正在准备工作空间…</span></main>
  <main v-else-if="!user" class="auth-shell">
    <section class="auth-aside">
      <div class="brand"><img class="brand-icon" src="/next-favicon.svg" alt="" width="36" height="36"><span>众基 ERP</span></div>
      <div class="aside-copy">
        <span class="eyebrow">A CLEARER WAY TO WORK</span>
        <h1>让业务关系清晰，<br>让每一步都有方向。</h1>
        <p>统一管理客户、合同、项目与技术服务。</p>
      </div>
      <div class="aside-foot">ZJ ERP · NEXT GENERATION</div>
    </section>
    <section class="auth-main"><div class="auth-theme"><ThemeSwitch /></div>
      <div class="auth-card">
        <div class="mobile-brand"><img class="brand-icon" src="/next-favicon.svg" alt="" width="32" height="32"><b>众基 ERP</b></div>
        <template v-if="verificationError">
          <h2>工作空间暂不可用</h2><p role="alert">{{verificationError}}</p>
          <p class="muted">连接恢复后可重试。验证完成前不会显示业务数据。</p>
          <button class="primary-button" @click="refresh">重新验证</button>
          <button class="secondary-button" @click="logout(true)">退出并重新登录</button>
        </template>
        <template v-else-if="!initialized">
          <span class="eyebrow">FIRST-TIME SETUP</span>
          <h2>创建系统管理员</h2>
          <p class="muted">这是新系统首次初始化。请向部署管理员获取一次性初始化凭据。</p>
          <form @submit.prevent="bootstrap" class="form-stack">
            <label>初始化凭据<input v-model="bootstrapForm.token" type="password" autocomplete="off" required placeholder="输入部署时配置的初始化凭据"></label>
            <label>管理员账号<input v-model="bootstrapForm.username" readonly autocomplete="username"></label>
            <label>显示名称<input v-model="bootstrapForm.displayName" required maxlength="200"></label>
            <label>设置密码<input v-model="bootstrapForm.password" type="password" required minlength="12" maxlength="128" autocomplete="new-password" placeholder="至少 12 位"></label>
            <label>确认密码<input v-model="bootstrapForm.confirm" type="password" required minlength="12" maxlength="128" autocomplete="new-password"></label>
            <button class="primary-button" :disabled="submitting">{{ submitting ? '正在创建…' : '创建管理员' }}</button>
          </form>
        </template>
        <template v-else>
          <span class="eyebrow">WELCOME BACK</span>
          <h2>登录工作空间</h2>
          <p class="muted">使用管理员或已分配权限的工作账号继续。</p>
          <form @submit.prevent="login" class="form-stack">
            <label>账号<input v-model="loginForm.username" required autocomplete="username" placeholder="输入账号"></label>
            <label>密码<input v-model="loginForm.password" type="password" required autocomplete="current-password" placeholder="输入密码"></label>
            <button class="primary-button" :disabled="submitting">{{ submitting ? '正在登录…' : '登录' }}<span>→</span></button>
          </form>
        </template>
        <p v-if="error" class="message error" role="alert">{{ error }}</p>
        <p v-if="notice" class="message success" role="status">{{ notice }}</p>
        <p class="security-note"><span>●</span> 安全会话 · 权限由服务端验证</p>
      </div>
      <footer>© 2026 众基 ERP · 新版工作空间</footer>
    </section>
  </main>

  <main v-else v-show="!permissionPending" :inert="permissionPending" class="workspace">
    <aside class="sidebar">
      <div class="brand"><img class="brand-icon" src="/next-favicon.svg" alt="" width="36" height="36"><span>众基 ERP</span></div>
      <div class="side-caption">工作空间</div>
      <button :class="{active:tab==='overview'}" @click="sidebar('overview')"><ErpIcon name="home" />首页</button>
      <button v-if="can('workspace:read')" :class="{active:tab==='equipment'}" @click="sidebar('equipment')"><ErpIcon name="equipment" />设备管理</button>
      <template v-if="can('contract:read')||can('project:read')||can('maintenance:read')||can('service:read')">
        <button type="button" class="side-caption side-toggle" :aria-expanded="navGroups.contracts" @click="navGroups.contracts=!navGroups.contracts">
          <span>合同与项目</span><ErpIcon name="chevron" class="side-chevron" :class="{open:navGroups.contracts}" />
        </button>
        <template v-if="navGroups.contracts">
          <button v-if="can('contract:read')" :class="{active:activeBusiness('contracts')||(tab==='partner-maintenance'&&destination?.section==='links')}" @click="navigate('business','contracts')"><ErpIcon name="contract" />合同管理</button>
          <template v-for="p in projectTypes" :key="p.type">
            <button v-if="p.type==='maintenance'?(can('project:read')||can('maintenance:read')):can('project:read')" :class="{active:activeBusiness('projects',p.type)||(p.type==='maintenance'&&tab==='partner-maintenance'&&destination?.section==='maintenance')}" @click="navigate('business','projects',null,p.type)"><ErpIcon :name="p.type==='maintenance' ? 'maintenance' : 'project'" />{{p.title}}</button>
          </template>
          <button v-if="can('service:read')" :class="{active:tab==='service-workflow'}" @click="navigate('service-workflow')"><ErpIcon name="workflow" />检测资料与报告编制</button>
        </template>
      </template>
      <template v-if="['employee:read','partner:read','customer:read','report:template:write'].some(can)">
        <button type="button" class="side-caption side-toggle" :aria-expanded="navGroups.materials" @click="navGroups.materials=!navGroups.materials">
          <span>资料管理</span><ErpIcon name="chevron" class="side-chevron" :class="{open:navGroups.materials}" />
        </button>
        <template v-if="navGroups.materials">
          <button v-if="can('employee:read')" :class="{active:activeBusiness('employees')}" @click="navigate('business','employees')"><ErpIcon name="employee" />员工档案</button>
          <button v-if="can('partner:read')" :class="{active:tab==='partner-maintenance'&&destination?.section==='partners'}" @click="navigate('partner-maintenance','partners')"><ErpIcon name="partner" />中间人管理</button>
          <button v-if="can('customer:read')" :class="{active:activeBusiness('customers')}" @click="navigate('business','customers')"><ErpIcon name="customer" />甲方管理</button>
          <button v-if="can('report:template:write')" :class="{active:tab==='inspection-templates'}" @click="sidebar('inspection-templates')"><ErpIcon name="template" />检测报告模板</button>
        </template>
      </template>
      <template v-if="can('workspace:read')">
        <button type="button" class="side-caption side-toggle" :aria-expanded="navGroups.tools" @click="navGroups.tools=!navGroups.tools">
          <span>工具</span><ErpIcon name="chevron" class="side-chevron" :class="{open:navGroups.tools}" />
        </button>
        <template v-if="navGroups.tools">
          <button :class="{active:tab==='pdf-color-split'}" @click="sidebar('pdf-color-split')"><ErpIcon name="split" />分色打印</button>
        </template>
      </template>
      <template v-if="can('identity:read')">
        <button type="button" class="side-caption side-toggle" :aria-expanded="navGroups.system" @click="navGroups.system=!navGroups.system">
          <span>系统管理</span><ErpIcon name="chevron" class="side-chevron" :class="{open:navGroups.system}" />
        </button>
        <template v-if="navGroups.system">
          <button :class="{active:tab==='identities'}" @click="sidebar('identities')"><ErpIcon name="account" />账户管理</button>
          <button v-if="can('identity:write')" :class="{active:tab==='migration'}" @click="sidebar('migration')"><ErpIcon name="migration" />数据迁移</button>
          <button v-if="can('identity:write')" :class="{active:tab==='system-status'}" @click="sidebar('system-status')"><ErpIcon name="status" />系统状态</button>
        </template>
      </template>
      <div class="sidebar-bottom"><div class="user-meta"><b>{{ user.displayName }}</b><small>{{ user.username }}</small></div><button class="logout" @click="logout" aria-label="退出登录" title="退出登录"><ErpIcon name="logout" /></button></div>
    </aside>
    <section class="workspace-main" :class="{'has-mobile-tabbar': isMobile && !isImmersiveMobile}">
      <!-- Desktop Topbar -->
      <header class="topbar m-desktop-only">
        <div><span class="eyebrow">ZJ ERP / NEXT</span><h1>{{ desktopPageTitle }}</h1></div>
        <div class="topbar-actions"><ThemeSwitch/><div class="top-user"><span class="online-dot"></span>{{ user.displayName }}</div></div>
      </header>

      <!-- Mobile Sticky Topbar -->
      <header v-if="isMobile" class="mobile-topbar" :class="{immersive: isImmersiveMobile}">
        <template v-if="isImmersiveMobile">
          <button type="button" class="mobile-back-btn" @click="goBackMobile">
            <ErpIcon name="back" />
            <span>{{ mobileBackLabel }}</span>
          </button>
          <h1 class="mobile-topbar-title">{{ pageTitle }}</h1>
          <div class="mobile-topbar-right">
            <button
              v-if="mobileTopbarAction"
              type="button"
              class="mobile-header-action"
              :disabled="mobileTopbarAction.disabled"
              @click="mobileTopbarAction.onClick"
            >
              {{ mobileTopbarAction.label }}
            </button>
            <ThemeSwitch v-else />
          </div>
        </template>
        <template v-else>
          <div class="mobile-topbar-brand">
            <img class="brand-icon" src="/next-favicon.svg" alt="" width="30" height="30">
            <div>
              <span class="eyebrow">ZJ ERP</span>
              <h1>{{ pageTitle }}</h1>
            </div>
          </div>
          <div class="mobile-topbar-right">
            <ThemeSwitch />
          </div>
        </template>
      </header>

      <div class="content" :key="(mobileHub || tab) + ':' + navigationKey">
        <p v-if="error" class="message error" role="alert">{{ error }}</p>
        <p v-if="notice" class="message success" role="status">{{ notice }}</p>

        <!-- Mobile Hub: Business Center -->
        <section v-if="isMobile && mobileHub === 'business'" class="mobile-hub-view">
          <div class="mobile-hub-hero">
            <span class="eyebrow">BUSINESS CENTER</span>
            <h2>全部业务模块</h2>
            <p>按业务与档案分类进入，支持快速新建、查询与项目交付。</p>
          </div>
          <div v-for="group in businessHubGroups" :key="group.title" class="mobile-hub-group">
            <h3>{{ group.title }}</h3>
            <div class="mobile-hub-list">
              <button
                v-for="item in group.items"
                :key="item.key"
                type="button"
                class="mobile-hub-item"
                @click="item.action()"
              >
                <span class="mobile-hub-icon" aria-hidden="true"><ErpIcon :name="item.icon" /></span>
                <div class="mobile-hub-copy">
                  <strong>{{ item.title }}</strong>
                  <small>{{ item.desc }}</small>
                </div>
                <span v-if="item.badge" class="mobile-hub-badge">{{ item.badge }}</span>
                <ErpIcon class="mobile-hub-arrow" name="chevron" />
              </button>
            </div>
          </div>
        </section>

        <!-- Mobile Hub: Tools & System Center -->
        <section v-else-if="isMobile && mobileHub === 'more'" class="mobile-hub-view">
          <div class="mobile-user-card">
            <div class="mobile-user-avatar">{{ (user.displayName || user.username || 'U').slice(0, 1) }}</div>
            <div class="mobile-user-info">
              <strong>{{ user.displayName }}</strong>
              <small>@{{ user.username }} · 已验证在线会话</small>
            </div>
            <ThemeSwitch />
          </div>

          <div v-for="group in moreHubGroups" :key="group.title" class="mobile-hub-group">
            <h3>{{ group.title }}</h3>
            <div class="mobile-hub-list">
              <button
                v-for="item in group.items"
                :key="item.key"
                type="button"
                class="mobile-hub-item"
                @click="item.action()"
              >
                <span class="mobile-hub-icon" aria-hidden="true"><ErpIcon :name="item.icon" /></span>
                <div class="mobile-hub-copy">
                  <strong>{{ item.title }}</strong>
                  <small>{{ item.desc }}</small>
                </div>
                <ErpIcon class="mobile-hub-arrow" name="chevron" />
              </button>
            </div>
          </div>

          <button type="button" class="mobile-logout-btn" @click="logout">
            <ErpIcon name="logout" /> 退出当前账号登录
          </button>
        </section>

        <template v-else-if="tab==='overview'">
          <OverviewStats v-if="can('workspace:read')" :stats="overviewStats" :permissions="user.permissions"
            :loading="overviewLoading" :failure="overviewFailure" :updated-at="overviewUpdatedAt" @retry="loadWorkspace" @navigate="navigate" />
          <section class="panel quick-jump-card">
            <div class="quick-jump-copy">
              <span class="eyebrow">QUICK ACTIONS</span>
              <h2>快捷跳转</h2>
              <p>快速申请其他技术服务项目编号，或直达常用合同与项目管理模块。</p>
            </div>
            <div class="quick-jump-actions">
              <button v-if="can('project:read')&&can('project:write')" type="button" class="primary-button quick-primary-cta" @click="navigate('business','projects',null,'other',{openCreate:can('project:write')})">
                <span>＋ 申请编号</span>
                <span>→</span>
              </button>
              <button v-if="can('project:read')" type="button" class="secondary-button" @click="navigate('business','projects',null,'other')">其他技术服务</button>
              <button v-if="can('project:read')||can('maintenance:read')" type="button" class="secondary-button" @click="navigate('business','projects',null,'maintenance')">维保项目</button>
              <button v-if="can('contract:read')" type="button" class="secondary-button" @click="navigate('business','contracts')">合同管理</button>
              <button v-if="can('customer:read')" type="button" class="secondary-button" @click="navigate('business','customers')">甲方管理</button>
            </div>
          </section>


        </template>
        <AccountManagement v-else-if="tab==='identities'&&can('identity:write')" :user-id="user.id" @self-changed="logout(true)" @updated="loadWorkspace"/>
        <MigrationConsole v-else-if="tab==='migration'&&can('identity:write')" @migrated="loadWorkspace" @navigate="navigate" />
        <SystemStatus v-else-if="tab==='system-status'&&can('identity:write')" />
        <EquipmentManagement v-else-if="tab==='equipment'&&can('workspace:read')" />
        <PdfColorSplit v-else-if="tab==='pdf-color-split'&&can('workspace:read')" />
        <PartnerMaintenance v-else-if="tab==='partner-maintenance'" :key="navigationKey" :permissions="user.permissions" :destination="destination" @navigate="navigate" />
        <InspectionTemplateLibrary v-else-if="tab==='inspection-templates'&&can('report:template:write')" :permissions="user.permissions"/>
        <ServiceWorkflow v-else-if="tab==='service-workflow'" :key="navigationKey" :permissions="user.permissions" :user-id="user.id" :destination="destination" @navigate="navigate" />
        <BusinessModule v-else :key="navigationKey" :permissions="user.permissions" :destination="destination" @navigate="navigate" />
      </div>

      <!-- Mobile 4-Tab Bottom Navigation (Hidden in Immersive Sub-Page Mode) -->
      <nav v-if="isMobile && !isImmersiveMobile" class="mobile-bottom-nav" aria-label="移动端主导航">
        <button
          type="button"
          class="mobile-tab-btn"
          :class="{ active: mobileActiveRoot === 'overview' }"
          @click="switchMobileRoot('overview')"
        >
          <ErpIcon name="home" />
          <span class="mobile-tab-label">概览</span>
        </button>
        <button
          type="button"
          class="mobile-tab-btn"
          :class="{ active: mobileActiveRoot === 'business' }"
          @click="switchMobileRoot('business')"
        >
          <ErpIcon name="business" />
          <span class="mobile-tab-label">业务</span>
        </button>
        <button
          v-if="can('workspace:read')"
          type="button"
          class="mobile-tab-btn"
          :class="{ active: mobileActiveRoot === 'equipment' }"
          @click="switchMobileRoot('equipment')"
        >
          <ErpIcon name="equipment" />
          <span class="mobile-tab-label">设备</span>
        </button>
        <button
          type="button"
          class="mobile-tab-btn"
          :class="{ active: mobileActiveRoot === 'more' }"
          @click="switchMobileRoot('more')"
        >
          <ErpIcon name="more" />
          <span class="mobile-tab-label">更多</span>
        </button>
      </nav>
    </section>
  </main>
<dialog ref="permissionShield" class="permission-shield" aria-label="验证账户权限" @cancel.prevent>
 <div v-if="!verificationError" class="loader"></div>
 <span v-if="!verificationError">正在重新验证账户权限…</span>
 <template v-else><p role="alert">{{verificationError}}</p><button class="primary-button" @click="retryPermissions">重新验证</button><button class="secondary-button" @click="logout()">退出并重新登录</button></template>
</dialog>
</template>
<style scoped>
.brand-icon{width:36px;height:36px;border-radius:10px;display:block;flex:0 0 36px;object-fit:contain}
.sidebar > button.side-toggle{
  justify-content:space-between;
  width:100%;
  min-height:32px;
  padding:14px 12px 7px;
  margin:4px 0 0;
  font-size:11px;
  letter-spacing:.08em;
  font-weight:700;
  color:var(--erp-fg-a1aaba);
  border-radius:8px;
}
.sidebar > button.side-toggle:hover{
  background:var(--erp-subtle);
  color:var(--erp-text);
  transform:none;
}
.sidebar > button.side-toggle span{
  font-size:inherit;
  color:inherit;
}
.sidebar > button.side-toggle .side-chevron{
  color:var(--erp-fg-8b98ac);
  transition:transform var(--erp-motion-menu) var(--erp-motion-ease);
}
.sidebar > button.side-toggle .side-chevron.open{
  transform:rotate(90deg);
}
.sidebar > button.side-toggle[aria-expanded="true"]{
  background:linear-gradient(90deg,var(--erp-subtle),transparent);
}
.quick-jump-card{
  background-image:linear-gradient(110deg,var(--erp-accent-soft),transparent 60%);

  display:flex;
  align-items:center;
  justify-content:space-between;
  gap:20px;
  flex-wrap:wrap;
  padding:22px 24px;
  border-radius:12px;
  margin-bottom:8px;
}
.quick-jump-copy h2{
  margin:8px 0 6px;
  font-size:20px;
  letter-spacing:-.02em;
}
.quick-jump-copy p{
  margin:0;
  font-size:13px;
  color:var(--erp-muted);
}
.quick-jump-actions{
  display:flex;
  align-items:center;
  gap:10px;
  flex-wrap:wrap;
}
.quick-jump-actions .primary-button{
  gap:12px;
  box-shadow:0 2px 6px color-mix(in srgb,var(--erp-accent) 18%,transparent);
}
.quick-jump-actions .secondary-button{
  font-weight:500;
}
.overview-heading{
  margin-top:24px;
}

/* Mobile Topbar, Bottom Nav & Hubs (< 768px) */
.mobile-topbar{
  position:sticky;
  top:0;
  z-index:20;
  display:flex;
  align-items:center;
  justify-content:space-between;
  gap:10px;
  padding:calc(10px + env(safe-area-inset-top, 0px)) 14px 10px;
  min-height:calc(58px + env(safe-area-inset-top, 0px));
  background:color-mix(in srgb, var(--erp-surface) 92%, transparent);
  backdrop-filter:blur(14px);
  border-bottom:1px solid var(--erp-border);
}
.mobile-topbar-brand{
  display:flex;
  align-items:center;
  gap:10px;
  min-width:0;
}
.mobile-topbar-brand .brand-icon{
  width:30px;
  height:30px;
  flex-basis:30px;
}
.mobile-topbar-brand h1{
  margin:2px 0 0;
  font-size:18px;
  font-weight:700;
  letter-spacing:-.02em;
  white-space:nowrap;
  overflow:hidden;
  text-overflow:ellipsis;
}
.mobile-topbar.immersive{
  display:grid;
  grid-template-columns:auto minmax(0,1fr) auto;
  align-items:center;
  gap:8px;
}
.mobile-back-btn{
  display:inline-flex;
  align-items:center;
  gap:4px;
  min-height:44px;
  min-width:44px;
  padding:0 12px 0 8px;
  border:1px solid var(--erp-border);
  border-radius:12px;
  background:var(--erp-subtle);
  color:var(--erp-accent);
  font-size:14px;
  font-weight:700;
  white-space:nowrap;
  touch-action:manipulation;
}
.mobile-topbar-title{
  margin:0;
  font-size:16px;
  font-weight:700;
  text-align:center;
  color:var(--erp-text);
  white-space:nowrap;
  overflow:hidden;
  text-overflow:ellipsis;
}
.mobile-topbar-right{
  display:flex;
  align-items:center;
  justify-content:flex-end;
  gap:8px;
}
.mobile-header-action{
  min-height:44px;
  padding:0 13px;
  border:0;
  border-radius:11px;
  background:var(--erp-accent);
  color:var(--erp-on-accent);
  font-size:13px;
  font-weight:700;
  white-space:nowrap;
  touch-action:manipulation;
}
.mobile-header-action:disabled{
  opacity:.55;
}

.mobile-bottom-nav{
  position:fixed;
  left:0;
  right:0;
  bottom:0;
  z-index:25;
  display:flex;
  align-items:stretch;
  justify-content:space-around;
  padding:6px 8px calc(6px + env(safe-area-inset-bottom, 0px));
  background:color-mix(in srgb, var(--erp-surface) 95%, transparent);
  backdrop-filter:blur(16px);
  border-top:1px solid var(--erp-border);
  box-shadow:0 -6px 24px #101a3010;
}
.mobile-tab-btn{
  flex:1 1 0;
  min-width:44px;
  min-height:48px;
  border:0;
  border-radius:12px;
  background:transparent;
  color:var(--erp-muted);
  display:flex;
  flex-direction:column;
  align-items:center;
  justify-content:center;
  gap:2px;
  padding:4px 6px;
  touch-action:manipulation;
  transition:color var(--erp-motion-fast), background var(--erp-motion-fast);
}
.mobile-tab-label{
  font-size:11px;
  font-weight:600;
  line-height:1.2;
}
.mobile-tab-btn.active{
  color:var(--erp-accent);
  background:var(--erp-accent-soft);
}
.mobile-tab-btn.active .mobile-tab-label{
  font-weight:700;
}

.mobile-hub-view{
  display:grid;
  gap:18px;
}
.mobile-hub-hero{
  background:var(--erp-surface);
  border:1px solid var(--erp-border);
  border-radius:16px;
  padding:16px 18px;
}
.mobile-hub-hero h2{
  margin:6px 0 4px;
  font-size:19px;
}
.mobile-hub-hero p{
  margin:0;
  font-size:13px;
  color:var(--erp-muted);
  line-height:1.5;
}
.mobile-hub-group{
  display:grid;
  gap:8px;
}
.mobile-hub-group h3{
  margin:0 4px;
  font-size:12px;
  font-weight:700;
  letter-spacing:.04em;
  color:var(--erp-muted);
}
.mobile-hub-list{
  background:var(--erp-surface);
  border:1px solid var(--erp-border);
  border-radius:16px;
  overflow:hidden;
  display:grid;
}
.mobile-hub-item{
  transition:background-color var(--erp-motion-fast);
  display:flex;
  align-items:center;
  gap:12px;
  width:100%;
  min-height:60px;
  padding:12px 14px;
  border:0;
  border-bottom:1px solid var(--erp-border-edf0f5);
  background:transparent;
  color:var(--erp-text);
  text-align:left;
  touch-action:manipulation;
}
.mobile-hub-item:last-child{
  border-bottom:0;
}
.mobile-hub-item:active{
  background:var(--erp-subtle);
}
.mobile-hub-icon{
  width:40px;
  height:40px;
  flex:0 0 40px;
  border-radius:12px;
  background:var(--erp-accent-soft);
  color:var(--erp-accent);
  display:grid;
  place-items:center;
  font-size:18px;
}
.mobile-hub-copy{
  flex:1;
  min-width:0;
  display:grid;
  gap:3px;
}
.mobile-hub-copy strong{
  font-size:15px;
  font-weight:700;
  color:var(--erp-text);
}
.mobile-hub-copy small{
  font-size:12px;
  color:var(--erp-muted);
  line-height:1.35;
}
.mobile-hub-badge{
  padding:3px 9px;
  border-radius:999px;
  background:var(--erp-subtle);
  color:var(--erp-accent);
  font-size:11px;
  font-weight:700;
  white-space:nowrap;
}
.mobile-hub-arrow{
  font-size:20px;
  color:var(--erp-muted);
  line-height:1;
}

.mobile-user-card{
  display:flex;
  align-items:center;
  gap:12px;
  padding:14px 16px;
  background:var(--erp-surface);
  border:1px solid var(--erp-border);
  border-radius:16px;
}
.mobile-user-avatar{
  width:44px;
  height:44px;
  flex:0 0 44px;
  border-radius:14px;
  background:var(--erp-accent-soft);
  color:var(--erp-accent);
  display:grid;
  place-items:center;
  font-size:18px;
  font-weight:800;
}
.mobile-user-info{
  flex:1;
  min-width:0;
  display:grid;
  gap:2px;
}
.mobile-user-info strong{
  font-size:15px;
}
.mobile-user-info small{
  font-size:12px;
  color:var(--erp-muted);
}
.mobile-logout-btn{
  width:100%;
  min-height:48px;
  border:1px solid color-mix(in srgb, var(--erp-danger) 35%, var(--erp-border));
  border-radius:14px;
  background:var(--erp-surface);
  color:var(--erp-danger);
  font-size:15px;
  font-weight:700;
  display:flex;
  align-items:center;
  justify-content:center;
  gap:8px;
  touch-action:manipulation;
}

@media(max-width:767.98px){
  .quick-jump-card{
    padding:16px;
    gap:14px;
  }
  .quick-jump-copy h2{
    font-size:18px;
  }
  .quick-jump-actions{
    width:100%;
    display:grid;
    grid-template-columns:repeat(2, minmax(0, 1fr));
    gap:8px;
  }
  .quick-jump-actions .quick-primary-cta{
    grid-column:1 / -1;
    width:100%;
  }
  .quick-jump-actions .secondary-button{
    width:100%;
    justify-content:center;
    text-align:center;
  }
  .overview-heading{
    margin-top:16px;
  }
}
</style>

<style>
/* Keep teleported content and native modal top layers private until verification.
   Preserve mounted forms and selected values rather than closing business dialogs. */
html.erp-permission-suspended body > :not(#next-app),
html.erp-permission-suspended body > :not(#next-app) *,
html.erp-permission-suspended dialog:not(.permission-shield),
html.erp-permission-suspended dialog:not(.permission-shield) * {visibility:hidden!important;opacity:0!important;transition:none!important;pointer-events:none!important}
html.erp-permission-suspended .permission-shield {visibility:visible!important;pointer-events:auto!important;display:grid;align-content:center;justify-items:center;gap:16px;position:fixed;inset:0;margin:0;border:0;width:100vw;height:100dvh;max-width:none;max-height:none;background:var(--erp-surface);color:var(--erp-text)}
.permission-shield::backdrop{background:var(--erp-surface)}
.permission-shield:not([open]){display:none}
</style>
