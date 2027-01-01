<script setup>
import ModalDialog from './ModalDialog.vue'
import SearchSelect from './SearchSelect.vue'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { stripPrefix, printedPhone, validPhone } from './maintenance-card.js'
import { api } from './api'

const props = defineProps({
 modelValue: { type: String, default: '' },
 contacts: { type: Array, default: () => [] },
 managerName: { type: String, default: '' },
 managerPhone: { type: String, default: '' },
 original: Boolean,
 canWrite: { type: Boolean, default: false },
 disabled: { type: Boolean, default: false }
})
const emit = defineEmits(['update:modelValue', 'contacts-changed'])

const selectedContactId = ref('')
const managing = ref(false)
const saving = ref(false)
const contactError = ref('')
const contactForm = ref({ id: null, name: '', phone: '', active: true })

const search = ref('')
const visibleContacts = computed(()=>props.contacts.filter(c=>(c.name+' '+c.phone).includes(search.value.trim())))
const activeContacts = computed(() => props.contacts.filter(c => c.active))

let disposed = false
onBeforeUnmount(() => { disposed = true })
watch([activeContacts, () => props.modelValue], ([rows], [previous]) => {
 const selected = activeContacts.value.find(c => String(c.id) === String(selectedContactId.value))
 if (selected ? stripPrefix(selected.phone) !== stripPrefix(props.modelValue) : rows !== previous) selectedContactId.value = ''
})
function closeManager() {
 managing.value = false
 search.value = ''
 resetContactForm()
}
function handleEnter(event) {
 if (event.isComposing || event.keyCode === 229 || event.target.type === 'checkbox') return
 event.preventDefault()
 if (!event.repeat) void saveContact()
}
function pickContact() {
 if (props.disabled) return
 const found = activeContacts.value.find(c => String(c.id) === String(selectedContactId.value))
 if (found) emit('update:modelValue', stripPrefix(found.phone))
}

function useManagerPhone() {
 if (!props.managerPhone || props.disabled) return
 selectedContactId.value = ''
 emit('update:modelValue', stripPrefix(props.managerPhone))
}

function resetContactForm() {
 contactError.value = ''
 contactForm.value = { id: null, name: '', phone: '', active: true }
}

function editContact(c) {
 contactError.value = ''
 contactForm.value = { id: c.id, name: c.name || '', phone: c.phone || '', active: !!c.active }
}

async function saveContact() {
 if (saving.value || props.disabled || !props.canWrite) return
 const name = contactForm.value.name.trim()
 const phone = contactForm.value.phone.trim()
 if (!name || !validPhone(phone)) {
  contactError.value = '请填写当地联系人姓名和有效电话'
  return
 }
 saving.value = true
 contactError.value = ''
 try {
  const saved = await api('/maintenance/contacts' + (contactForm.value.id ? '/' + contactForm.value.id : ''), {
   method: contactForm.value.id ? 'PUT' : 'POST',
   body: JSON.stringify({ name, phone, active: !!contactForm.value.active })
  })
  if (disposed) return
  resetContactForm()
  emit('contacts-changed')
  if (saved?.active && saved?.phone) {
   selectedContactId.value = String(saved.id)
   emit('update:modelValue', stripPrefix(saved.phone))
   closeManager()
  }
 } catch (e) {
  if (!disposed) contactError.value = '联系人保存失败。'+e.message
 } finally {
  if (!disposed) saving.value = false
 }
}
</script>

<template>
 <div class="phone-picker">
  <div class="phone-sources">
   <div class="phone-source-row">
    <label>项目负责人<input :value="managerName" readonly placeholder="未分配"></label>
    <button type="button" class="secondary-button phone-quick-btn" :disabled="disabled || !managerPhone" @click="useManagerPhone">
     {{managerPhone ? '使用项目负责人电话 '+managerPhone : '负责人未登记电话'}}
    </button>
   </div>
   <div class="phone-select-label">
    <span>选用当地联系人电话（不影响项目资料）</span>
    <div class="phone-source-row">
     <SearchSelect v-model="selectedContactId" :options="activeContacts.map(c=>({id:c.id,name:c.name+' · '+c.phone}))"
       placeholder="输入姓名或电话搜索" aria-label="选择当地联系人" empty-label="取消选择，保留当前电话" :disabled="disabled" @change="pickContact"/>
     <button v-if="canWrite" type="button" class="secondary-button phone-quick-btn" :disabled="disabled"
       @click="search=''; resetContactForm(); managing=true">管理当地联系人</button>
    </div>
   </div>
  </div>

  <label class="phone-input-label">
   <span>{{original?'登记电话（不改写原件）':'维保卡联系电话'}}</span>
   <div class="phone-input-wrap">
    <span v-if="!original && stripPrefix(modelValue)!=='0371-53392119'" class="phone-prefix" aria-hidden="true">0371-53392119 /</span>
    <input
     :value="stripPrefix(modelValue)"
     type="tel" maxlength="200"
     required
     placeholder="输入手机号或从上方选用当地联系人"
     :disabled="disabled"
     @input="selectedContactId=''; emit('update:modelValue', stripPrefix($event.target.value))"
    >
   </div>
  </label>

  <small role="status" v-if="modelValue">{{ validPhone(modelValue) ? (original?'登记电话：'+stripPrefix(modelValue):'将打印：'+printedPhone(modelValue)) : '请输入有效的手机号、座机或分机，如 0371-12345678 转 123' }}</small>
  <ModalDialog v-if="managing && canWrite" side title="管理当地联系人" :busy="saving" @close="closeManager">
  <div class="phone-contact-drawer">
   <div class="phone-contact-head">
    <b>当地联系人资源库</b>
    <small>新增后会自动填入当前联系电话</small>
   </div>
   <p v-if="contactError" class="phone-contact-err" role="alert">{{ contactError }}</p>
   <div class="phone-contact-form" @keydown.enter.stop="handleEnter">
    <label>联系人姓名<input v-model="contactForm.name" maxlength="100" placeholder="联系人姓名" :disabled="saving"></label>
    <label>联系电话<input type="tel" v-model="contactForm.phone" maxlength="50" placeholder="联系电话" :disabled="saving"></label>
    <label v-if="contactForm.id" class="phone-contact-active">
     <input v-model="contactForm.active" type="checkbox" :disabled="saving">
     <span>启用</span>
    </label>
    <button type="button" class="primary-button phone-save-btn" :disabled="saving" @click="saveContact">{{ contactForm.id ? '保存修改' : '新增联系人' }}</button>
    <button v-if="contactForm.id" type="button" class="secondary-button phone-quick-btn" :disabled="saving" @click="resetContactForm">取消编辑</button>
   </div>
   <input v-model="search" type="search" placeholder="搜索姓名或电话" aria-label="搜索联系人档案">
   <div v-if="visibleContacts.length" class="phone-contact-list">
    <div v-for="c in visibleContacts" :key="c.id" class="phone-contact-item">
     <span>{{ c.name }} · {{ c.phone }} <small>{{ c.active ? '启用' : '停用' }}</small></span>
     <button type="button" class="secondary-button phone-mini-btn" :disabled="saving" @click="editContact(c)">编辑</button>
    </div>
   </div>
   <small v-else>{{search?'未找到联系人，请调整姓名或电话。':'暂无联系人，可在上方新增。'}}</small>
  </div>
  </ModalDialog>
 </div>
</template>

<style scoped>
.phone-picker,.phone-picker *{min-width:0;max-width:100%;overflow-wrap:anywhere}.phone-picker{display:grid;grid-template-columns:minmax(0,1fr);gap:12px}
.phone-sources{display:grid;gap:10px}
.phone-source-row{display:flex;gap:8px;align-items:end}
.phone-source-row>label,.phone-source-row>.search-select{flex:1;display:grid;gap:6px}
.phone-source-row>label input,.phone-contact-drawer input:not([type=checkbox]){box-sizing:border-box;width:100%;min-width:0;padding:10px;border-radius:10px;border:1px solid var(--erp-control-border);color:var(--erp-text);background:var(--erp-surface)}
.phone-source-row .phone-quick-btn{max-width:51%;min-height:44px;white-space:normal}
.phone-contact-drawer label{display:grid;gap:5px;font-size:12px}
.phone-input-wrap input{padding:11px;color:var(--erp-text);background:transparent}
.phone-quick-btn{padding:8px 11px;font-size:12px;border-radius:9px}
.phone-select-label,.phone-input-label{display:grid;gap:6px;font-size:12px;color:var(--erp-muted);font-weight:600}
.phone-input-wrap{display:flex;align-items:center;border:1px solid var(--erp-control-border);border-radius:12px;background:var(--erp-surface);overflow:hidden}
.phone-input-wrap:focus-within{outline:2px solid var(--erp-accent);outline-offset:2px}
.phone-prefix{padding:10px 12px;background:var(--erp-subtle);color:var(--erp-text);font-size:12px;font-weight:650;white-space:nowrap;border-right:1px solid var(--erp-border)}
.phone-input-wrap input{border:0 !important;border-radius:0 !important;outline:none !important;box-shadow:none !important;flex:1;min-width:0}
.phone-contact-drawer{display:grid;gap:10px;padding:12px;border:1px solid var(--erp-border);border-radius:12px;background:var(--erp-subtle)}
.phone-contact-head{display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap}
.phone-contact-head b{font-size:12px;color:var(--erp-text)}
.phone-contact-head small{font-size:11px;color:var(--erp-muted)}
.phone-contact-err{margin:0;font-size:12px;color:var(--erp-danger)}
.phone-contact-form{display:flex;gap:8px;flex-wrap:wrap;align-items:center}
.phone-contact-form input:not([type=checkbox]){flex:1;min-width:130px;padding:8px 10px !important;font-size:12px !important;border-radius:9px !important}
.phone-contact-active{display:flex !important;align-items:center;gap:5px;font-size:12px}
.phone-save-btn{padding:8px 12px;font-size:12px;border-radius:9px}
.phone-contact-list{display:grid;gap:6px;max-height:40dvh;overflow-y:auto}
.phone-contact-item{display:flex;justify-content:space-between;align-items:center;gap:8px;padding:6px 10px;border-radius:8px;background:var(--erp-surface);border:1px solid var(--erp-border);font-size:12px;color:var(--erp-text)}
.phone-contact-item small{margin-left:6px;color:var(--erp-muted)}
.phone-mini-btn{padding:4px 9px;font-size:11px;border-radius:7px}
.phone-contact-drawer{grid-template-columns:minmax(0,1fr);overflow-wrap:anywhere}
.phone-contact-form label{min-width:0;max-width:100%}
.phone-mini-btn{flex-shrink:0;min-height:32px}
.phone-picker,.phone-contact-drawer,.phone-picker input,.phone-contact-drawer input{font-variant-numeric:tabular-nums}
@media(prefers-reduced-motion:no-preference){.phone-contact-item{transition:border-color var(--erp-motion-fast)}.phone-contact-item:focus-within{border-color:var(--erp-accent)}}
@media(max-width:767.98px){
 .phone-contact-drawer input:not([type=checkbox]),.phone-source-row input,.phone-contact-drawer button,.phone-contact-active{min-height:44px}
 .phone-source-row,.phone-input-wrap{flex-direction:column;align-items:stretch}
 .phone-source-row .phone-quick-btn{max-width:100%}
 .phone-prefix{border-right:0;border-bottom:1px solid var(--erp-border)}
 .phone-input-wrap input{flex:auto;min-height:44px}
}
</style>
