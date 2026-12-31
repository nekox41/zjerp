<script setup>
import SearchSelect from './SearchSelect.vue'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { api, downloadFile, openPdfWindow } from './api'
import FormDialog from './FormDialog.vue'
import MaintenancePhonePicker from './MaintenancePhonePicker.vue'
import MaintenanceSystemPicker from './MaintenanceSystemPicker.vue'
import { validPhone, stripPrefix,currentCard } from './maintenance-card.js'

const props = defineProps({
  project: { type: Object, required: true },
  permissions: { type: Array, required: true },
  data: Object, prepare: Function, refresh: { type: Function, required: true },
  recommended: { type: Array, default: () => [] }, disabled: Boolean
})
const canWrite = computed(() => props.permissions.some(p => ['maintenance:write','project:write'].includes(p)))
const canReadFile = computed(() => props.permissions.includes('file:read'))
const endpoint = computed(() => '/maintenance/projects/' + props.project.id)
const manual = card => card?.systems === '手动上传的维保卡 PDF'
const contracts = computed(() => props.project.contracts || [])
const activeCard=computed(()=>currentCard(props.data?.cards,props.project))
const groups=computed(()=>[{key:'current',title:'本期维保卡',records:activeCard.value?[activeCard.value]:[]},{key:'history',title:'年度历史维保卡',records:(props.data?.cards||[]).filter(c=>c.id!==activeCard.value?.id)}])
const contacts = ref([]), contactError = ref(''), loadingContacts = ref(false)
const busy = ref(false), error = ref(''), notice = ref(''), refreshError = ref('')
const blocked = computed(() => props.disabled || !props.data || busy.value || !!refreshError.value)
const form = ref({}), editing = ref(null), opened = ref(false), dialogError = ref('')
const selected = computed(() => contracts.value.find(c => c.id === form.value.contractId))
const picker = ref(null), replacing = ref(null), file = ref(null), attach = ref(false)
const original = computed(() => !!file.value || (manual(editing.value) && !form.value.systems?.trim()))
const previewed = ref(false), stale = ref(false), localFile = ref('')
let generation = 0, context = 0, contactRequest = 0
let pickerContext = -1
function clearPreview() {
  generation++
  previewed.value = false
}
watch(form, () => {
  if (opened.value && previewed.value) stale.value = true
  clearPreview()
}, {deep:true, flush:'sync'})
function close() {
  opened.value = false
  clearPreview()
  if (localFile.value) URL.revokeObjectURL(localFile.value)
  localFile.value = ''
  file.value = null
}
function resetProject() {
  context++
  close()
  busy.value = loadingContacts.value = false
  error.value = notice.value = refreshError.value = contactError.value = dialogError.value = ''
  contacts.value = []
  editing.value = replacing.value = null
  form.value = {}
  attach.value = stale.value = false
}
watch(endpoint, resetProject)
onBeforeUnmount(resetProject)
async function loadContacts() {
  const ticket = ++contactRequest, scope = context
  const current = () => ticket === contactRequest && scope === context && opened.value
  loadingContacts.value = true
  contactError.value = ''
  try {
    const rows = await api('/maintenance/contacts')
    if (current()) contacts.value = rows
  } catch {
    if (current()) contactError.value = '联系人加载失败，可手动输入。'
  } finally { if (current()) loadingContacts.value = false }
}
function choose(card = null) {
  if (blocked.value) return
  pickerContext = context
  replacing.value = card
  picker.value.click()
}
function picked(event) {
  const f = event.target.files?.[0]
  event.target.value = ''
  if (!f || pickerContext !== context || blocked.value) return
  if (!/\.pdf$/i.test(f.name) || (f.type && f.type !== 'application/pdf') || !f.size || f.size > 25*1024*1024) {
    error.value = '请选择非空、最大 25MB 的单页 PDF'
    return
  }
  open(replacing.value, f)
}
async function open(card = null, upload = null) {
  if (blocked.value || opened.value) return
  const scope = context
  busy.value = true
  error.value = notice.value = dialogError.value = ''
  try {
    if (props.prepare) await props.prepare()
    if (scope !== context) return
    const p = props.project
    if (!p.planned_start || !p.planned_end || p.planned_end < p.planned_start)
      throw new Error('请先在项目工作台填写有效的维保服务起止日期')
    editing.value = card
    file.value = upload
    if (upload) localFile.value = URL.createObjectURL(upload)
    form.value = {
      cardId: card?.id, fileId: card?.file_id, contractId: card?.contract_id || props.data?.contractId || contracts.value[0]?.id,
      code: card?.code || '', phone: stripPrefix(card?.phone || p.manager_phone),
      company: '河南众基消防技术有限公司', leader: p.manager_name?.trim() || props.data?.leader?.trim() || '',
      systems: manual(card) ? '' : card?.systems || ''
    }
    attach.value = !card && !!props.recommended.length
    stale.value = false
    opened.value = true
    void loadContacts()
  } catch (e) { if (scope === context) error.value = e.message }
  finally { if (scope === context) busy.value = false }
}
function validate() {
  if (!selected.value) throw new Error('请选择归档合同')
  if (!validPhone(form.value.phone)) throw new Error('请输入有效的手机号、座机或分机')
  if (!original.value && !form.value.systems.trim()) throw new Error('请填写维护保养内容')
}
async function download(card) {
  if (busy.value) return
  const scope = context
  busy.value = true
  error.value = ''
  try { await downloadFile(card.file_id, card.code+'.pdf') }
  catch (e) { if (scope === context) error.value = '下载失败，请重试。'+e.message }
  finally { if (scope === context) busy.value = false }
}
async function show(card) {
  if (busy.value) return
  clearPreview()
  const ticket = generation
  const scope = context
  busy.value = true
  error.value = dialogError.value = ''
  try {
    if (!card) validate()
    const path = card ? '/files/'+card.file_id+'/download' : endpoint.value+'/preview'
    const options = card ? undefined : {method:'POST',body:JSON.stringify(form.value)}
    if (!await openPdfWindow(path, options, () => ticket === generation)) return
    previewed.value = true
    stale.value = false
  } catch (e) {
    if (ticket !== generation) return
    const message = '预览失败。'+e.message
    if (opened.value) dialogError.value = message
    else error.value = message
  } finally { if (scope === context) busy.value = false }
}
async function refresh() {
  const scope = context
  busy.value = true
  try { await props.refresh(); if (scope === context) refreshError.value = '' }
  catch (e) { if (scope === context) refreshError.value = '列表刷新失败，已完成的操作无需再次提交。' + e.message }
  finally { if (scope === context) busy.value = false }
}
async function save() {
  if (blocked.value || !opened.value || !canWrite.value) return false
  const scope = context
  busy.value = true
  dialogError.value = ''
  try {
    validate()
    const f = form.value
    const extras = attach.value ? [...props.recommended] : []
    const url = endpoint.value
    let saved
    if (file.value) {
      const body = new FormData()
      body.append('file',file.value)
      for (const key of ['contractId','code','phone','company']) body.append(key,f[key])
      if (editing.value) {
        body.append('replaceCardId',f.cardId)
        body.append('expectedFileId',f.fileId)
      }
      saved = await api(endpoint.value+'/cards/upload',{method:'POST',body})
    } else {
      saved = await api(editing.value ? '/maintenance/cards/'+f.cardId : endpoint.value+'/cards',
        {method: editing.value ? 'PUT':'POST',body: JSON.stringify(f)})
    }
    if (scope !== context) return
    notice.value = '已归档维保卡，编号：' + saved.code + (original.value && !file.value ? '（仅修改登记，原件未变）':'')
    close()
    if (extras.length) {
      const failed = []
      for (const item of extras) {
        if (scope !== context) return
        try {
          await api(url+'/materials',{method:'POST',body:JSON.stringify({materialId:item.id,contractId:saved.contract_id})})
        } catch { failed.push(item.name) }
      }
      if (scope !== context) return
      notice.value += failed.length ? '。未关联资料：'+failed.join('、') : '。已关联附带资料'
    }
    await refresh()
  } catch (e) { if (scope === context) dialogError.value = e.message }
  finally { if (scope === context) busy.value = false }
}
async function change(card,key) {
  if (blocked.value || (!key && !confirm('确认永久删除维保卡 '+card.code+' 及其登记历史？'))) return
  const scope = context
  busy.value = true
  error.value = notice.value = ''
  try {
    const path = '/maintenance/cards/'+card.id
    if (key) await api(path+'/status',{method:'PUT',body:JSON.stringify({fileId:card.file_id,[key]:!card[key]})})
    else await api(path,{method:'DELETE'})
    if (scope !== context) return
    clearPreview()
    notice.value = (key?'登记已更新：':'已删除：')+card.code
    await refresh()
  } catch (e) { if (scope === context) error.value = e.message }
  finally { if (scope === context) busy.value = false }
}
</script>
<template>
<section class="cards" :aria-busy="busy">
  <div class="actions">
    <h3>维保卡</h3>
    <template v-if="canWrite">
      <input ref="picker" type="file" hidden accept=".pdf,application/pdf" @change="picked">
      <button class="secondary-button" type="button" :disabled="blocked||!contracts.length" @click="choose()">上传维保卡 PDF</button>
      <button :class="activeCard?'secondary-button':'primary-button'" type="button" :disabled="blocked||!contracts.length" @click="open()">＋ 生成维保卡</button>
    </template>
  </div>
  <button v-if="!data&&!disabled" type="button" class="secondary-button" :disabled="busy" @click="refresh">重新读取维保卡</button>
  <p v-if="!contracts.length">请先关联维保合同，再生成或上传维保卡。</p>
  <p v-else>系统生成或上传未加密单页 PDF（最大 25MB），一般需彩色打印。</p>
  <p v-if="notice" class="message success" role="status">{{notice}}</p>
  <p v-if="error" class="message error" role="alert">{{error}}</p>
  <div v-if="refreshError" role="alert">{{refreshError}} <button type="button" class="secondary-button" :disabled="busy" @click="refresh">重新读取列表</button></div>
  <p v-if="data&&!data.cards?.length">暂无维保卡记录。{{canWrite&&contracts.length?'可生成维保卡或上传原件。':''}}</p>
  <component :is="group.key==='history'?'details':'section'" v-for="group in groups" :key="group.key" :id="group.key==='history'?'mp-section-history':undefined" class="card-period">
  <component :is="group.key==='history'?'summary':'h4'" class="card-period-title">{{group.title}} <span class="muted">· {{group.records.length}} 份</span></component>
  <p v-if="!group.records.length&&data" class="muted">{{group.key==='current'?'本期尚无维保卡':'暂无其他年度维保卡'}}</p>
  <article v-for="c in group.records" :key="c.id">
    <b>{{c.code}} · {{c.project_name}} · {{contracts.find(t=>t.id===c.contract_id)?.contract_no}}</b>
    <small>{{manual(c)?'上传原件 · 以下为登记信息，内容以原件为准':'系统生成'}} · {{c.starts_on}} 至 {{c.ends_on}} · 电话 {{c.phone}} · {{c.printed?'已打印':'未打印'}} · {{c.sent?'已邮寄':'未邮寄'}}</small>
    <div class="actions">
      <template v-if="canReadFile">
        <button type="button" class="secondary-button" :disabled="busy" @click="show(c)">预览 / 打印</button>
        <button type="button" class="secondary-button" :disabled="busy" @click="download(c)">下载</button>
      </template>
      <template v-if="canWrite">
        <button type="button" class="secondary-button" :disabled="blocked" @click="open(c)">修改</button>
        <button v-if="manual(c)" type="button" class="secondary-button" :disabled="blocked" @click="choose(c)">替换原件</button>
        <button type="button" class="secondary-button" :disabled="blocked" @click="change(c,'printed')">{{c.printed?'撤销打印登记':'登记已打印'}}</button>
        <button type="button" :class="c.id===activeCard?.id&&!c.sent?'primary-button':'secondary-button'" :disabled="blocked" @click="change(c,'sent')">{{c.sent?'撤销邮寄登记':'登记已邮寄'}}</button>
        <button type="button" class="secondary-button danger-button" :disabled="blocked" @click="change(c)">删除</button>
      </template>
    </div>
    <details v-if="data.history?.some(h=>h.card_id===c.id)">
      <summary>旧版登记历史</summary>
      <p v-for="h in data.history.filter(h=>h.card_id===c.id)" :key="h.file_id">{{h.code}} · 文件 #{{h.file_id}} · {{h.printed?'已打印':'未打印'}} · {{h.sent?'已邮寄':'未邮寄'}} · {{new Date(h.replaced_at).toLocaleString()}} 替换</p>
    </details>
  </article>
  </component>
  <FormDialog :draft="[form,attach]" v-if="opened" auto-open :title="file?(editing?'替换原件':'上传维保卡 PDF'):(editing?'修改维保卡':'生成维保卡')"
    :steps="file?['核对原件与登记']:['归档合同及电话','维护保养内容']" :busy="busy||disabled" :error="dialogError"
    :save-label="file?(editing?'替换原件':'上传并归档'):editing?(original?'保存登记':'保存并重新生成'):'生成并归档'"
    @clear-error="dialogError=''" @close="close">
    <template #default="{step,finish}">
      <form class="card-form" @submit.prevent="finish(save)">
        <div v-show="step===0" data-wizard-step="0" class="wizard-fields">
          <label class="wide">归档合同
            <SearchSelect v-model="form.contractId" :disabled="busy||!!editing||contracts.length===1" required :allow-empty="false" aria-label="选择合同" preserve-type placeholder="输入关键词搜索" :options="contracts.map(c=>({id:c.id,name:`${c.contract_no} · ${c.title}`}))"/>
          </label>
          <p>合同 {{selected?.contract_no}} · {{selected?.starts_on||'未填写'}} 至 {{selected?.ends_on||'未填写'}}<br>
            {{project.name}} · 项目维保日期 {{project.planned_start}} 至 {{project.planned_end}}</p>
          <div v-if="file">
            <p>请核对原件上的编号、电话和期限。登记信息不会写入 PDF。{{editing?'替换后需重新登记打印和邮寄。':''}}</p>
            <a :href="localFile" target="_blank" rel="noopener">打开核对 {{file.name}}</a>
            <iframe :src="localFile" title="待上传原件"></iframe>
          </div>
          <label>维保卡编号<input v-model.trim="form.code" maxlength="100" :disabled="busy" :placeholder="editing?'留空保留 '+editing.code:'自动编号 '+(data?.nextCode||'')"></label>
          <label>维保机构（固定）<input :value="form.company" disabled></label>
          <div v-if="contactError" role="alert">{{contactError}} <button type="button" class="secondary-button" @click="loadContacts">重试读取联系人</button></div>
          <MaintenancePhonePicker class="wide" v-model="form.phone" :original="original" :contacts="contacts" :manager-name="form.leader || project.manager_name"
            :manager-phone="project.manager_phone" :can-write="canWrite" :disabled="busy" @contacts-changed="loadContacts"/>
        </div>
        <div v-if="!file" v-show="step===1" data-wizard-step="1" class="wizard-fields">
          <p v-if="manual(editing)">不选系统时仅更新登记编号及电话，保留原项目名称和期限，不会改写原件。选择系统后将以新生成的 PDF 替换原件。</p>
          <MaintenanceSystemPicker class="wide" v-model="form.systems" :disabled="busy" :required="!manual(editing)"/>
          <p v-if="editing&&!original">重新生成后需重新登记打印和邮寄。</p>
          <div v-if="!original">
            <button type="button" class="secondary-button" :disabled="busy" @click="show()">预览 PDF</button>
            <span role="status">{{stale?'表单已变更，请重新预览。':'预览不占用编号，自动编号以归档结果为准。'}}</span>
          </div>
        </div>
        <label v-if="!editing&&recommended.length&&(file||step===1)"><input type="checkbox" v-model="attach" :disabled="busy"> 同时关联负责人附带资料（单独黑白打印）</label>
        <button type="submit" :disabled="busy">保存</button>
      </form>
    </template>
  </FormDialog>
</section>
</template>
<style scoped>
.cards,article,.card-form{display:grid;grid-template-columns:minmax(0,1fr);gap:12px;min-width:0;overflow-wrap:anywhere}
.cards p,.cards h3,.card-form p{margin:0}
.cards p,small,.card-form{font-size:13px;line-height:1.6;color:var(--erp-muted)}
.cards,.card-form,.card-form input{font-variant-numeric:tabular-nums}
@media(hover:hover){article:hover{border-color:var(--erp-accent)}}
@media(prefers-reduced-motion:no-preference){article{transition:border-color var(--erp-motion-fast)}}
article{border:1px solid var(--erp-border);padding:14px;border-radius:12px}
.actions{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.actions h3{margin-right:auto}
.card-form input:not([type=checkbox]),select{display:block;width:100%;min-width:0;color:var(--erp-text);background:var(--erp-surface);border:1px solid var(--erp-control-border);border-radius:8px;padding:10px}
.card-form a{color:var(--erp-accent)}
@media(max-width:767.98px){.cards :is(button,summary),.card-form :is(button,input:not([type=checkbox]),label,a){min-height:44px}.card-form a{display:inline-flex;align-items:center}}
iframe{display:block;width:100%;height:380px;border:0}
@media(max-width:767px){.actions button{flex:1 1 auto;min-height:44px}.actions h3{width:100%}iframe{height:260px}}
</style>

<style scoped>.card-period{scroll-margin-top:270px;display:grid;gap:10px}.card-period-title{scroll-margin-top:270px;margin:10px 0 0;padding-top:8px;border-top:1px solid var(--erp-border);font-size:14px}@media(max-width:767px){.card-period,.card-period-title{scroll-margin-top:90px}}</style>