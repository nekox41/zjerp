<script setup>
import { computed, ref } from 'vue'
import { api } from './api'

const props = defineProps({
 modelValue: { type: String, default: '' },
 contacts: { type: Array, default: () => [] },
 managerName: { type: String, default: '' },
 managerPhone: { type: String, default: '' },
 canWrite: { type: Boolean, default: false },
 disabled: { type: Boolean, default: false }
})
const emit = defineEmits(['update:modelValue', 'contacts-changed'])

const selectedContactId = ref('')
const managing = ref(false)
const saving = ref(false)
const contactError = ref('')
const contactForm = ref({ id: null, name: '', phone: '', active: true })

const activeContacts = computed(() => props.contacts.filter(c => c.active))

function stripPrefix(value) {
 return String(value || '').trim().replace(/^0371-53392119\s*[/／]\s*/, '')
}

function pickContact() {
 const found = activeContacts.value.find(c => String(c.id) === String(selectedContactId.value))
 if (found) emit('update:modelValue', found.phone)
}

function useManagerPhone() {
 if (!props.managerPhone || props.disabled) return
 selectedContactId.value = ''
 emit('update:modelValue', props.managerPhone)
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
 if (saving.value) return
 const name = contactForm.value.name.trim()
 const phone = contactForm.value.phone.trim()
 if (!name || !phone) {
  contactError.value = '请填写当地联系人姓名和电话'
  return
 }
 saving.value = true
 contactError.value = ''
 try {
  const saved = await api('/maintenance/contacts' + (contactForm.value.id ? '/' + contactForm.value.id : ''), {
   method: contactForm.value.id ? 'PUT' : 'POST',
   body: JSON.stringify({ name, phone, active: !!contactForm.value.active })
  })
  resetContactForm()
  emit('contacts-changed')
  if (saved?.active && saved?.phone) {
   selectedContactId.value = String(saved.id)
   emit('update:modelValue', saved.phone)
  }
 } catch (e) {
  contactError.value = e.message
 } finally {
  saving.value = false
 }
}
</script>

<template>
 <div class="phone-picker">
  <div class="phone-sources">
   <div class="phone-source-row">
    <button
     type="button"
     class="secondary-button phone-quick-btn"
     :disabled="disabled || !managerPhone"
     @click="useManagerPhone"
    >
     {{ managerPhone ? `使用项目负责人电话（${managerName || '负责人'} · ${managerPhone}）` : (managerName ? `项目负责人（${managerName}）未登记电话` : '项目未分配负责人') }}
    </button>
    <button
     v-if="canWrite"
     type="button"
     class="secondary-button phone-quick-btn"
     :disabled="disabled"
     @click="managing = !managing"
    >
     {{ managing ? '收起当地联系人管理' : '管理当地联系人' }}
    </button>
   </div>

   <label class="phone-select-label">
    <span>选用当地联系人电话（不影响项目资料）</span>
    <select v-model="selectedContactId" :disabled="disabled" @change="pickContact">
     <option value="">{{ activeContacts.length ? '选择已保存的当地联系人…' : '暂无当地联系人，可右侧管理新增或手动输入' }}</option>
     <option v-for="c in activeContacts" :key="c.id" :value="String(c.id)">{{ c.name }} · {{ c.phone }}</option>
    </select>
   </label>
  </div>

  <label class="phone-input-label">
   <span>维保卡联系电话（自动拼接固定座机前缀）</span>
   <div class="phone-input-wrap">
    <span class="phone-prefix" aria-hidden="true">0371-53392119 /</span>
    <input
     :value="stripPrefix(modelValue)"
     maxlength="200"
     required
     placeholder="输入手机号或从上方选用当地联系人"
     :disabled="disabled"
     @input="emit('update:modelValue', stripPrefix($event.target.value))"
    >
   </div>
  </label>

  <div v-if="managing && canWrite" class="phone-contact-drawer">
   <div class="phone-contact-head">
    <b>当地联系人资源库</b>
    <small>新增后会自动填入当前联系电话</small>
   </div>
   <p v-if="contactError" class="phone-contact-err" role="alert">{{ contactError }}</p>
   <div class="phone-contact-form">
    <input v-model="contactForm.name" maxlength="100" placeholder="联系人姓名" :disabled="saving">
    <input v-model="contactForm.phone" maxlength="50" placeholder="联系电话" :disabled="saving">
    <label v-if="contactForm.id" class="phone-contact-active">
     <input v-model="contactForm.active" type="checkbox" :disabled="saving">
     <span>启用</span>
    </label>
    <button type="button" class="primary-button phone-save-btn" :disabled="saving" @click="saveContact">{{ contactForm.id ? '保存修改' : '新增联系人' }}</button>
    <button v-if="contactForm.id" type="button" class="secondary-button phone-quick-btn" :disabled="saving" @click="resetContactForm">取消编辑</button>
   </div>
   <div v-if="contacts.length" class="phone-contact-list">
    <div v-for="c in contacts" :key="c.id" class="phone-contact-item">
     <span>{{ c.name }} · {{ c.phone }} <small>{{ c.active ? '启用' : '停用' }}</small></span>
     <button type="button" class="secondary-button phone-mini-btn" :disabled="saving" @click="editContact(c)">编辑</button>
    </div>
   </div>
  </div>
 </div>
</template>

<style scoped>
.phone-picker{display:grid;gap:12px}
.phone-sources{display:grid;gap:10px}
.phone-source-row{display:flex;gap:8px;flex-wrap:wrap;align-items:center}
.phone-quick-btn{padding:8px 11px;font-size:12px;border-radius:9px}
.phone-select-label,.phone-input-label{display:grid;gap:6px;font-size:12px;color:var(--erp-muted);font-weight:600}
.phone-input-wrap{display:flex;align-items:center;border:1px solid var(--erp-border);border-radius:12px;background:var(--erp-surface);overflow:hidden}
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
.phone-contact-list{display:grid;gap:6px;max-height:150px;overflow-y:auto}
.phone-contact-item{display:flex;justify-content:space-between;align-items:center;gap:8px;padding:6px 10px;border-radius:8px;background:var(--erp-surface);border:1px solid var(--erp-border);font-size:12px;color:var(--erp-text)}
.phone-contact-item small{margin-left:6px;color:var(--erp-muted)}
.phone-mini-btn{padding:4px 9px;font-size:11px;border-radius:7px}
</style>
