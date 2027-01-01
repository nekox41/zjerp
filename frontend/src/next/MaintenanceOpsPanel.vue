<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { api } from './api'
import FormDialog from './FormDialog.vue'
import SearchSelect from './SearchSelect.vue'
import DatePicker from './DatePicker.vue'
import FileDropzone from './FileDropzone.vue'

const props = defineProps({
  project: { type: Object, required: true },
  maintenance: { type: Object, default: null },
  permissions: { type: Array, default: () => [] },
  disabled: { type: Boolean, default: false }
})
const emit = defineEmits(['updated', 'open-contract'])
const can = key => props.permissions.includes(key)
const canReadMaintenance = computed(() => can('maintenance:read'))
const canWriteMaintenance = computed(() => can('maintenance:write'))
const canWriteContract = computed(() => can('contract:write'))
const canReadContract = computed(() => can('contract:read'))
const canUpload = computed(() => can('file:upload'))
const contractHistory = computed(() => props.maintenance?.contractHistory || props.project.contracts || [])
const contractOptions = computed(() => contractHistory.value.map(c => ({ id: c.id, name: [c.contract_no, c.title].filter(Boolean).join(' · ') })))
const visits = computed(() => [...(props.maintenance?.visits || [])].sort((a,b) => b.visit_date.localeCompare(a.visit_date)))
const cards = { not_started: '未开始', preparing: '制作中', sent: '已寄出', delivered: '已送达' }
const relations = { service: '主合同', renewal: '年度续签', supplement: '补充协议', other: '其他' }
const currency = new Intl.NumberFormat('zh-CN', { style: 'currency', currency: 'CNY' })
const current = c => props.maintenance?.current_contract_id === c.id
const progress = [
  ['honeybee_contract_uploaded', '小蜜蜂合同', '已传', '未传'],
  ['honeybee_project_created', '小蜜蜂项目', '已建', '未建'],
  ['project_materials_completed', '项目资料', '已完成', '未完成']
]
const status = ref('not_started'), notes = ref('')
watch([
  () => props.project.id,
  () => props.maintenance?.current_contract_id,
  () => props.maintenance?.public_card_status,
  () => props.maintenance?.notes
], ([, , cardStatus, savedNotes]) => {
  status.value = cardStatus || 'not_started'
  notes.value = savedNotes || ''
}, { immediate: true })

const busy = ref(false), notice = ref(''), error = ref('')
const locked = computed(() => props.disabled || busy.value || !canReadMaintenance.value || !canWriteMaintenance.value)
const reservation = ref(null), renewal = ref({}), files = ref([])
const visit = ref(null), employees = ref([])
const uploaded = new WeakMap()
const reservations = '/business/number-reservations'
const fileLimit = file => (/\.docx$/i.test(file.name) ? 100 : 25) * 1024 * 1024
const request = (path, body, method = 'POST') => api(path, { method, body: JSON.stringify(body) })
let generation = 0
let consuming = null

async function release(id) {
  if (!id) return
  try { await api(reservations + '/' + encodeURIComponent(id), { method: 'DELETE' }) }
  catch { /* 已过期或已消费的编号无需再次释放 */ }
}
function closeRenewal() {
  const id = reservation.value?.id
  reservation.value = null
  files.value = []
  if (id !== consuming) release(id)
}
function reset() {
  generation++
  closeRenewal()
  visit.value = null
  employees.value = []
  busy.value = false
  notice.value = error.value = ''
}
watch([() => props.project.id, canReadMaintenance, canWriteMaintenance, canWriteContract], reset)
onBeforeUnmount(reset)

async function run(action, message = '', dialog = false) {
  if (locked.value) return false
  const token = generation
  const active = () => token === generation
  busy.value = true
  notice.value = error.value = ''
  try {
    await action('/business/projects/' + props.project.id, active)
    if (active() && message) {
      notice.value = message
      emit('updated')
    }
  } catch (e) {
    if (!active()) return false
    if (dialog) throw e
    error.value = e.message || '操作失败，请重试'
    return false
  } finally {
    if (active()) busy.value = false
  }
}

function beginRenewal() {
  if (!canWriteContract.value || !contractHistory.value.length || reservation.value) return
  run(async (_, active) => {
    const result = await request(reservations, { serviceType: 'maintenance', purpose: 'maintenance_renewal' })
    if (!active() || props.disabled) return release(result.id)
    renewal.value = { title: props.project.name + ' ' + new Date().getFullYear() + '年度维保续签', externalContractNo: '', amount: '', notes: '' }
    reservation.value = result
  })
}
function submitRenewal() {
  return run(async (base, active) => {
    const id = reservation.value?.id
    if (!id || !canWriteContract.value) throw new Error('无法使用当前预留编号，请重新发起续签。')
    if (!renewal.value.title) throw new Error('请填写合同名称')
    const fileIds = []
    for (const file of files.value) {
      if (!active()) return
      if (!canUpload.value || props.disabled) throw new Error('当前无法上传附件')
      if (!uploaded.has(file)) {
        const body = new FormData()
        body.append('file', file)
        const result = await api('/files', { method: 'POST', body })
        uploaded.set(file, result.id)
      }
      fileIds.push(uploaded.get(file))
    }
    if (!active()) return
    if (props.disabled) throw new Error('当前项目暂不可编辑')
    consuming = id
    try {
      await request(base + '/maintenance-renewals', { ...renewal.value, fileIds, numberReservationId: id })
      if (active()) reservation.value = null
    } catch (e) {
      if (!active()) release(id)
      throw e
    } finally {
      if (consuming === id) consuming = null
    }
    if (active()) files.value = []
  }, '年度续签合同已创建', true)
}
function updateMaintenance(body, message) {
  run(base => request(base + '/maintenance', body, 'PUT'), message)
}
function saveStatus() {
  const m = props.maintenance
  if (!m) return
  updateMaintenance({
    currentContractId: m.current_contract_id ?? null,
    honeybeeContractUploaded: !!m.honeybee_contract_uploaded,
    honeybeeProjectCreated: !!m.honeybee_project_created,
    projectMaterialsCompleted: !!m.project_materials_completed,
    publicCardStatus: status.value, notes: notes.value
  }, '备注与公示卡状态已保存')
}
function beginVisit() {
  run(async (_, active) => {
    const list = await api(can('employee:read') ? '/business/employees' : '/maintenance/projects/engineers')
    if (!active() || props.disabled) return
    employees.value = list.map(e => ({ id: e.id, name: e.full_name }))
    const today = new Date()
    today.setMinutes(today.getMinutes() - today.getTimezoneOffset())
    visit.value = { visitDate: today.toISOString().slice(0, 10), contractId: '', employeeIds: [], notes: '' }
  })
}
function submitVisit() {
  return run(base => request(base + '/maintenance-visits', visit.value), '维护出勤已登记', true)
}
</script>

<template>
  <div v-if="canReadMaintenance" class="ops" :aria-busy="busy">
    <p v-if="error" class="failure" role="alert">{{ error }}</p>
    <p v-else-if="notice || busy" class="feedback" role="status">{{ busy ? '正在处理…' : notice }}</p>
    <section class="panel">
      <header>
        <div>
          <h3>年度维保合同与续签</h3>
          <p>续签沿用原项目档案，维保服务期限统一在「项目资料与合同」维护。</p>
        </div>
        <button v-if="contractHistory.length && canWriteMaintenance && canWriteContract" type="button" class="erp-button erp-button--primary" :disabled="locked" @click="beginRenewal">＋ 发起年度续签合同</button>
      </header>
      <p v-if="!contractHistory.length" class="empty">暂无已关联维保合同；首次签约请先在“项目资料与合同”关联已有合同，或在合同管理创建首份合同</p>
      <article v-for="c in contractHistory" :key="c.id" :class="{ current: current(c) }">
        <div class="row">
          <strong class="num">{{ c.contract_no }}</strong>
          <strong>{{ c.title }}</strong>
          <span>{{ relations[c.relation_type] || '其他' }}</span>
          <span v-if="current(c)" class="annual">当前年度</span>
          <b class="amount">{{ c.amount == null || c.amount === '' ? '金额未登记' : currency.format(c.amount) }}</b>
        </div>
        <div class="row">
          <span v-for="[key, label, yes, no] in progress" :key="key" :class="{ done: c[key] }">{{ label }} · {{ c[key] ? yes : no }}</span>
          <span :class="{ done: c.public_card_status === 'delivered' }">公示卡（手工登记）· {{ cards[c.public_card_status] || '未开始' }}</span>
        </div>
        <div v-if="canReadContract || (!current(c) && canWriteMaintenance)" class="row actions">
          <button v-if="!current(c) && canWriteMaintenance" class="erp-button" type="button" :disabled="locked" @click="updateMaintenance({ currentContractId: c.id }, '已设为当前合同')">设为当前合同</button>
          <button v-if="canReadContract" class="erp-button" type="button" :disabled="disabled || busy" @click="emit('open-contract', c.id)">查看合同</button>
        </div>
      </article>
    </section>

    <section v-if="maintenance" class="panel">
      <h3>公示卡手工备注与状态</h3>
      <form class="strip" @submit.prevent="saveStatus">
        <label>公示卡状态<select v-model="status" class="erp-field" :disabled="locked">
          <option v-for="(label,key) in cards" :key="key" :value="key">{{ label }}</option>
        </select></label>
        <label>维保备注<textarea v-model="notes" rows="1" class="erp-field" :disabled="locked" /></label>
        <button v-if="canWriteMaintenance" class="erp-button" type="submit" :disabled="locked">保存备注与状态</button>
      </form>
    </section>

    <section class="panel">
      <header>
        <h3>现场维护与出勤记录（{{ visits.length }} 条）</h3>
        <button v-if="canWriteMaintenance" type="button" class="erp-button erp-button--primary" :disabled="locked" @click="beginVisit">＋ 登记维护出勤</button>
      </header>
      <p v-if="!visits.length" class="empty">暂无现场维护出勤记录</p>
      <div v-for="v in visits" :key="v.id" class="entry">
        <div class="row">
          <strong class="num">{{ v.visit_date }}</strong>
          <span class="num">{{ v.contract_no || '未指定合同' }}</span>
          <b>{{ v.staff_names || '未登记现场人员' }}</b>
        </div>
        <p>{{ v.notes || '无备注' }}</p>
      </div>
    </section>

    <FormDialog v-if="reservation" auto-open title="新建续签合同" :steps="['新建续签合同']" :draft="[renewal, files]" :busy="busy" save-label="创建续签合同" @close="closeRenewal">
      <template #default="{ finish }">
        <form @submit.prevent="finish(submitRenewal)">
          <fieldset class="fields" :disabled="locked">
            <label>系统续签合同编号<input class="erp-field num" :value="reservation.number" readonly></label>
            <label>其他编号（选填）<input v-model.trim="renewal.externalContractNo" class="erp-field" maxlength="160"></label>
            <label>合同名称<input v-model.trim="renewal.title" class="erp-field" required></label>
            <label>合同金额（元）<input v-model="renewal.amount" class="erp-field" type="number" min="0" step="0.01" required></label>
            <label class="wide">备注<textarea v-model="renewal.notes" class="erp-field" rows="2" /></label>
            <FileDropzone v-if="canUpload" v-model="files" class="wide" label="续签合同附件" camera multiple :max-files="10"
              accept=".pdf,.doc,.docx,.jpg,.jpeg,.png" hint="最多 10 个文件，单文件 25 MB，DOCX 最多 100 MB"
              :max-bytes="25*1024*1024" :file-limit="fileLimit" :disabled="locked" />
            <button type="submit" hidden :disabled="locked || !canWriteContract">创建续签合同</button>
          </fieldset>
        </form>
      </template>
    </FormDialog>
    <FormDialog v-if="visit" auto-open title="登记维护出勤" :steps="['登记维护出勤']" :draft="visit" :busy="busy" save-label="登记维护出勤" @close="visit = null">
      <template #default="{ finish }">
        <form @submit.prevent="finish(submitVisit)">
          <fieldset class="fields" :disabled="locked">
            <label>维护日期<DatePicker v-model="visit.visitDate" required aria-label="维护日期" /></label>
            <label>对应合同（选填）<SearchSelect v-model="visit.contractId" preserve-type :options="contractOptions" aria-label="对应合同" placeholder="未指定合同" empty-label="未指定合同" /></label>
            <label class="wide">现场人员<SearchSelect v-model="visit.employeeIds" multiple preserve-type :options="employees" aria-label="现场人员" placeholder="搜索现场人员" empty-label="清空已选人员" /></label>
            <label class="wide">维护内容 / 备注<textarea v-model="visit.notes" class="erp-field" rows="3" /></label>
            <button type="submit" hidden :disabled="locked">登记维护出勤</button>
          </fieldset>
        </form>
      </template>
    </FormDialog>
  </div>
  <p v-else class="empty">暂无维保记录查看权限</p>
</template>

<style scoped>
.ops, .panel, article, .fields, .strip, label { display:grid; min-width:0; gap:12px; grid-template-columns:minmax(0,1fr) }
.ops, .fields { font-size:.875rem; color:var(--erp-text); font-variant-numeric:tabular-nums; overflow-wrap:anywhere }
.panel, article { background:var(--erp-surface); border:1px solid var(--erp-border); border-radius:12px; padding:16px }
article.current { border-inline-start:4px solid var(--erp-accent) }
header, .row { display:flex; flex-wrap:wrap; align-items:center; gap:8px }
header { justify-content:space-between; gap:12px }
h3, p { margin:0 }
h3 { font-size:1.125rem }
p, .empty { color:var(--erp-muted); line-height:1.6 }
h3 + p, .entry p { margin-top:4px }
.empty, .feedback, .failure { padding:12px; border-radius:8px; background:var(--erp-canvas) }
.failure { background:var(--erp-danger-soft); color:var(--erp-danger) }
.num { font-family:ui-monospace, Consolas, monospace }
.amount { margin-inline-start:auto; text-align:right }
.row span { padding:4px 8px; border-radius:8px; font-size:.75rem; background:var(--erp-canvas); color:var(--erp-muted) }
.row .annual { background:var(--erp-accent-soft); color:var(--erp-accent); font-weight:700 }
.row .done, .feedback { background:var(--erp-success-soft); color:var(--erp-success) }
.actions { justify-content:flex-end }
.entry { border-top:1px solid var(--erp-divider); padding-top:12px }
.entry p { white-space:pre-wrap }
.fields { margin:0; padding:0; border:0; grid-template-columns:repeat(2,minmax(0,1fr)) }
.strip { grid-template-columns:minmax(0,1fr) minmax(0,3fr) auto; align-items:end }
.wide { grid-column:1/-1; min-width:0 }
label { gap:4px }
.erp-field { min-width:0; width:100%; box-sizing:border-box; min-height:38px }
textarea { resize:vertical }
@media(max-width:767px) {
  .panel, article { padding:12px }
  .fields, .strip { grid-template-columns:minmax(0,1fr) }
  .erp-button, .erp-field, .fields :deep(button) { min-height:44px; max-width:100% }
  .erp-button { width:100%; white-space:normal }
}
</style>
