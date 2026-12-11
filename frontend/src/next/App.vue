<script setup>
import { computed, onMounted, ref } from 'vue'
import { api } from './api'
import BusinessModule from './BusinessModule.vue'
import ServiceWorkflow from './ServiceWorkflow.vue'
import InspectionTemplateLibrary from './InspectionTemplateLibrary.vue'
import PartnerMaintenance from './PartnerMaintenance.vue'
import AccountManagement from './AccountManagement.vue'
import ThemeSwitch from './ThemeSwitch.vue'
import OverviewStats from './OverviewStats.vue'
import MigrationConsole from './MigrationConsole.vue'
import SystemStatus from './SystemStatus.vue'
import PdfColorSplit from './PdfColorSplit.vue'
import EquipmentManagement from './EquipmentManagement.vue'

const loading = ref(true)
const submitting = ref(false)
const initialized = ref(true)
const user = ref(null)
const overviewStats = ref(null)
const overviewLoading = ref(false)
const error = ref('')
const notice = ref('')
const tab = ref('overview')
const destination = ref(null)
const navigationKey = ref(0)
let navigationRequest=0
const projectTypes = [
  {type:'maintenance',title:'维保项目'},
  {type:'other',title:'其他技术服务'}
]
const navGroups = ref({
  contracts: true,
  materials: false,
  tools: true,
  system: false
})
const pageTitle = computed(()=>{
  if(tab.value==='business')return destination.value?.section==='projects'
    ? (destination.value?.serviceType==='maintenance'?'维保项目':'其他技术服务')
    : ({employees:'员工档案',customers:'甲方管理',contracts:'合同管理'})[destination.value?.section]||'业务档案'
  if(tab.value==='partner-maintenance')return ({partners:'中间人管理',links:'合同关联与附件',leadership:'项目人员',maintenance:'维保项目详情'})[destination.value?.section]||'中间人管理'
  return ({overview:'首页',equipment:'设备管理',identities:'账户管理',migration:'数据迁移','system-status':'系统状态','pdf-color-split':'分色打印','service-workflow':'技术服务交付','inspection-templates':'检测报告模板'})[tab.value]||'首页'
})
async function navigate(target, section=null, id=null, serviceType=null, extra=null) {
  if (!section && ['overview','equipment','identities','migration','system-status','pdf-color-split','inspection-templates'].includes(target)) {
    sidebar(target)
    return
  }
  const allowed = {
    business: section ? (section==='projects'&&serviceType==='maintenance'?(can('project:read')||can('maintenance:read')):can(({customers:'customer:read',contracts:'contract:read',projects:'project:read',employees:'employee:read'})[section])) : false,
    'partner-maintenance': section==='maintenance' ? can('maintenance:read')&&can('project:read') : section==='leadership' ? can('project:read')&&can('project:write') : section==='links' ? can('contract:read') : can('partner:read'),
    'service-workflow': can('service:read')
  }
  if (!allowed[target]) return
  const request=++navigationRequest
  if(target==='business'&&section==='projects'&&id&&!serviceType){
    try{serviceType=(await api('/business/projects/'+id)).service_type}catch(e){if(request===navigationRequest)error.value=e.message;return}
  }
  if(request!==navigationRequest)return
  navigationKey.value++
  if((target==='business'&&['employees','customers'].includes(section))||(target==='partner-maintenance'&&section==='partners')){
    navGroups.value.materials=true
  }else if((target==='business'&&['contracts','projects'].includes(section))||(target==='partner-maintenance'&&['links','leadership','maintenance'].includes(section))){
    navGroups.value.contracts=true
  }
  destination.value = {section,id,serviceType:section==='projects'?(serviceType||'other'):(serviceType||null),...(extra||{})}
  tab.value = target
}
function sidebar(target) {
  navigationRequest++
  destination.value=null
  navigationKey.value++
  if(target==='inspection-templates')navGroups.value.materials=true
  if(target==='pdf-color-split')navGroups.value.tools=true
  if(target==='identities'||target==='migration'||target==='system-status')navGroups.value.system=true
  if(target==='overview')void loadWorkspace()
  tab.value=target
}
function activeBusiness(section,type=null){
  if(tab.value!=='business'||destination.value?.section!==section)return false
  if(type===null)return true
  return type==='maintenance'?destination.value?.serviceType==='maintenance':destination.value?.serviceType!=='maintenance'
}
const loginForm = ref({ username: '', password: '' })
const bootstrapForm = ref({ token: '', username: 'admin', displayName: '系统管理员', password: '', confirm: '' })
const can = permission => user.value?.permissions?.includes(permission)

async function refresh() {
  try {
    const status = await api('/bootstrap/status')
    initialized.value = status.initialized
    const token = sessionStorage.getItem('erp-next-token')
    if (token) {
      try {
        user.value = await api('/auth/me')
        await loadWorkspace()
      } catch {
        sessionStorage.removeItem('erp-next-token')
        user.value = null
      }
    }
  } catch (e) { error.value = e.message }
  finally { loading.value = false }
}
async function loadWorkspace() {
  if (!can('workspace:read')) return
  overviewLoading.value = true
  try {
    overviewStats.value = await api('/business/overview')
  } catch (e) {
    error.value = '部分首页统计数据未加载：' + e.message
  } finally {
    overviewLoading.value = false
  }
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
    sessionStorage.setItem('erp-next-token', result.token)
    user.value = { id: result.id, username: result.username, displayName: result.displayName, permissions: result.permissions }
    await loadWorkspace()
  } catch (e) { error.value = e.message }
  finally { submitting.value = false }
}
async function logout() {
  try { await api('/auth/logout', { method: 'POST' }) } catch { /* local session is still cleared */ }
  sessionStorage.removeItem('erp-next-token')
  user.value = null; overviewStats.value = null; tab.value = 'overview'; destination.value=null
}
onMounted(refresh)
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
        <template v-if="!initialized">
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

  <main v-else class="workspace">
    <aside class="sidebar">
      <div class="brand"><img class="brand-icon" src="/next-favicon.svg" alt="" width="36" height="36"><span>众基 ERP</span></div>
      <div class="side-caption">工作空间</div>
      <button :class="{active:tab==='overview'}" @click="sidebar('overview')"><span>⌂</span>首页</button>
      <button v-if="can('workspace:read')" :class="{active:tab==='equipment'}" @click="sidebar('equipment')"><span>⚙</span>设备管理</button>
      <template v-if="can('contract:read')||can('project:read')||can('maintenance:read')">
        <button type="button" class="side-caption side-toggle" :aria-expanded="navGroups.contracts" @click="navGroups.contracts=!navGroups.contracts">
          <span>合同与项目</span><i class="side-chevron" :class="{open:navGroups.contracts}">›</i>
        </button>
        <template v-if="navGroups.contracts">
          <button v-if="can('contract:read')" :class="{active:activeBusiness('contracts')||(tab==='partner-maintenance'&&destination?.section==='links')}" @click="navigate('business','contracts')"><span>▤</span>合同管理</button>
          <template v-for="p in projectTypes" :key="p.type">
            <button v-if="p.type==='maintenance'?(can('project:read')||can('maintenance:read')):can('project:read')" :class="{active:activeBusiness('projects',p.type)||(p.type==='maintenance'&&tab==='partner-maintenance'&&destination?.section==='maintenance')}" @click="navigate('business','projects',null,p.type)"><span>◈</span>{{p.title}}</button>
          </template>
        </template>
      </template>
      <template v-if="['employee:read','partner:read','customer:read','report:template:write'].some(can)">
        <button type="button" class="side-caption side-toggle" :aria-expanded="navGroups.materials" @click="navGroups.materials=!navGroups.materials">
          <span>资料管理</span><i class="side-chevron" :class="{open:navGroups.materials}">›</i>
        </button>
        <template v-if="navGroups.materials">
          <button v-if="can('employee:read')" :class="{active:activeBusiness('employees')}" @click="navigate('business','employees')"><span>♙</span>员工档案</button>
          <button v-if="can('partner:read')" :class="{active:tab==='partner-maintenance'&&destination?.section==='partners'}" @click="navigate('partner-maintenance','partners')"><span>♧</span>中间人管理</button>
          <button v-if="can('customer:read')" :class="{active:activeBusiness('customers')}" @click="navigate('business','customers')"><span>▦</span>甲方管理</button>
          <button v-if="can('report:template:write')" :class="{active:tab==='inspection-templates'}" @click="sidebar('inspection-templates')"><span>▤</span>检测报告模板</button>
        </template>
      </template>
      <template v-if="can('workspace:read')">
        <button type="button" class="side-caption side-toggle" :aria-expanded="navGroups.tools" @click="navGroups.tools=!navGroups.tools">
          <span>工具</span><i class="side-chevron" :class="{open:navGroups.tools}">›</i>
        </button>
        <template v-if="navGroups.tools">
          <button :class="{active:tab==='pdf-color-split'}" @click="sidebar('pdf-color-split')"><span>◑</span>分色打印</button>
        </template>
      </template>
      <template v-if="can('identity:read')">
        <button type="button" class="side-caption side-toggle" :aria-expanded="navGroups.system" @click="navGroups.system=!navGroups.system">
          <span>系统管理</span><i class="side-chevron" :class="{open:navGroups.system}">›</i>
        </button>
        <template v-if="navGroups.system">
          <button :class="{active:tab==='identities'}" @click="sidebar('identities')"><span>♙</span>账户管理</button>
          <button v-if="can('identity:write')" :class="{active:tab==='migration'}" @click="sidebar('migration')"><span>⇄</span>数据迁移</button>
          <button v-if="can('identity:write')" :class="{active:tab==='system-status'}" @click="sidebar('system-status')"><span>◎</span>系统状态</button>
        </template>
      </template>
      <div class="sidebar-bottom"><div class="user-meta"><b>{{ user.displayName }}</b><small>{{ user.username }}</small></div><button class="logout" @click="logout" title="退出登录">↗</button></div>
    </aside>
    <section class="workspace-main">
      <header class="topbar"><div><span class="eyebrow">ZJ ERP / NEXT</span><h1>{{ pageTitle }}</h1></div><div class="topbar-actions"><ThemeSwitch/><div class="top-user"><span class="online-dot"></span>{{ user.displayName }}</div></div></header>
      <div class="content" :key="tab+':'+navigationKey">
        <p v-if="error" class="message error" role="alert">{{ error }}</p>
        <p v-if="notice" class="message success" role="status">{{ notice }}</p>
        <template v-if="tab==='overview'">
          <section class="panel quick-jump-card">
            <div class="quick-jump-copy">
              <span class="eyebrow">QUICK ACTIONS</span>
              <h2>快捷跳转</h2>
              <p>快速申请其他技术服务项目编号，或直达常用合同与项目管理模块。</p>
            </div>
            <div class="quick-jump-actions">
              <button v-if="can('project:read')" type="button" class="primary-button" @click="navigate('business','projects',null,'other',{openCreate:can('project:write')})">
                <span>＋ 申请编号</span>
                <span>→</span>
              </button>
              <button v-if="can('project:read')" type="button" class="secondary-button" @click="navigate('business','projects',null,'other')">其他技术服务</button>
              <button v-if="can('project:read')||can('maintenance:read')" type="button" class="secondary-button" @click="navigate('business','projects',null,'maintenance')">维保项目</button>
              <button v-if="can('contract:read')" type="button" class="secondary-button" @click="navigate('business','contracts')">合同管理</button>
              <button v-if="can('customer:read')" type="button" class="secondary-button" @click="navigate('business','customers')">甲方管理</button>
            </div>
          </section>

          <div class="section-heading overview-heading">
            <div>
              <h2>业务统计</h2>
              <p>实时汇总合同、维保及各类技术服务项目情况<template v-if="overviewStats?.asOfDate">（统计日期：{{ overviewStats.asOfDate }}）</template></p>
            </div>
            <button type="button" class="secondary-button" :disabled="overviewLoading" @click="loadWorkspace">{{ overviewLoading ? '正在刷新…' : '刷新统计' }}</button>
          </div>

          <OverviewStats :stats="overviewStats" :permissions="user.permissions" @navigate="navigate" />
        </template>
        <AccountManagement v-else-if="tab==='identities'&&can('identity:write')" :user-id="user.id" @self-changed="logout" @updated="loadWorkspace"/>
        <MigrationConsole v-else-if="tab==='migration'&&can('identity:write')" @migrated="loadWorkspace" @navigate="navigate" />
        <SystemStatus v-else-if="tab==='system-status'&&can('identity:write')" />
        <EquipmentManagement v-else-if="tab==='equipment'&&can('workspace:read')" />
        <PdfColorSplit v-else-if="tab==='pdf-color-split'&&can('workspace:read')" />
        <PartnerMaintenance v-else-if="tab==='partner-maintenance'" :key="navigationKey" :permissions="user.permissions" :destination="destination" @navigate="navigate" />
        <InspectionTemplateLibrary v-else-if="tab==='inspection-templates'&&can('report:template:write')" :permissions="user.permissions"/>
        <ServiceWorkflow v-else-if="tab==='service-workflow'" :key="navigationKey" :permissions="user.permissions" :user-id="user.id" :destination="destination" @navigate="navigate" />
        <BusinessModule v-else :key="navigationKey" :permissions="user.permissions" :destination="destination" @navigate="navigate" />
      </div>
    </section>
  </main>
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
  font-style:normal;
  font-size:14px;
  line-height:1;
  color:var(--erp-fg-8b98ac);
  transition:transform .2s ease;
}
.sidebar > button.side-toggle .side-chevron.open{
  transform:rotate(90deg);
}
@media(max-width:800px){
  .brand-icon{width:30px;height:30px;flex-basis:30px}
  .sidebar > button.side-toggle{display:inline-flex;flex-shrink:0;width:auto;min-height:34px;padding:8px 10px;margin:0;gap:5px}
  .sidebar > button.side-toggle span{display:inline}
}
.quick-jump-card{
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
}
.overview-heading{
  margin-top:24px;
}
</style>