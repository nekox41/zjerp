<script setup>
import { ref, watch } from 'vue'
import ModalDialog from './ModalDialog.vue'
import { api } from './api'

const props = defineProps({ open: { type: Boolean, default: true }, canWrite: Boolean })
const emit = defineEmits(['close', 'occupied'])
const types = { maintenance:'维保', fire_inspection:'消防检测', fire_assessment:'消防评定', fire_evaluation:'消防评估', other:'其他', comprehensive:'综合' }
const labels = { active:'有效预留', released:'已释放', consumed:'已使用', offline_occupied:'线下占号' }
const purposes = { contract:'合同', project:'项目', maintenance_renewal:'维保续签' }
const data = ref(null), loadError = ref(''), saving = ref(false)
const number = ref(''), purpose = ref('contract'), note = ref('')
const hint = ref(''), error = ref(''), blocked = ref(false)
let generation = 0, checkId = 0

async function refresh() {
  const id = ++generation
  loadError.value = ''
  data.value = null
  try {
    const result = await api('/business/number-pool/status')
    if (id === generation) data.value = result
  } catch (e) {
    if (id === generation) loadError.value = e.message || '无法加载编号池'
  }
}

function resetCheck() {
  checkId++
  blocked.value = false
  hint.value = error.value = ''
}

watch(() => props.open, open => {
  generation++
  resetCheck()
  number.value = note.value = ''
  purpose.value = 'contract'
  if (open) refresh()
}, { immediate:true })

async function check() {
  resetCheck()
  if (!number.value.trim() || saving.value) return
  const id = checkId
  hint.value = '正在查重…'
  try {
    const query = new URLSearchParams({ number:number.value.trim(), purpose:purpose.value })
    const result = await api('/business/number-reservations/check?' + query)
    if (id !== checkId) return
    blocked.value = !result.available
    hint.value = result.available ? '当前用途未发现冲突，提交时将核对合同和项目。' : result.message || '编号已被占用'
  } catch (e) {
    if (id === checkId) hint.value = e.message || '查重失败，提交时会再次核对'
  }
}

async function submit() {
  if (saving.value || blocked.value || !number.value.trim() || !props.canWrite) return
  saving.value = true
  resetCheck()
  try {
    const result = await api('/business/number-pool/offline-occupy', {
      method:'POST', body:JSON.stringify({ number:number.value.trim(), purpose:purpose.value, note:note.value.trim() })
    })
    number.value = note.value = ''
    hint.value = result.number + ' 已登记'
    emit('occupied', result)
    if (props.open) await refresh()
  } catch (e) {
    error.value = e.message || '登记失败，请核对编号'
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <ModalDialog v-if="open" title="编号池管理" wide :busy="saving" @close="emit('close')">
    <div class="pool">
      <h3>当前编号池高水位与预留状态</h3>
      <div v-if="loadError" role="alert">{{ loadError }} <button @click="refresh">重新加载</button></div>
      <p v-else-if="!data" role="status">正在加载编号池…</p>
      <template v-else>
        <div class="rows">
          <div v-for="p in data.pools" :key="p.pool_key" class="row">
            <span>{{ p.year }} · {{ types[p.service_type] }} · {{ p.number_format === 'legacy' ? '旧版' : '新版' }}</span>
            <span>最大号 <b>{{ p.last_number }}</b></span>
            <span>预计下一号 <b>{{ p.next_preview }}</b></span>
          </div>
          <p v-if="!data.pools.length">暂无编号池</p>
        </div>
        <h4>近期预留与占号（最近 50 条）</h4>
        <div class="rows">
          <div v-for="r in data.reservations" :key="r.reservation_id" class="row">
            <b>{{ r.number }}</b><span>{{ purposes[r.purpose] }}</span>
            <span :class="{ active:r.status === 'active' }">{{ labels[r.status] }} {{ r.note }}</span>
          </div>
          <p v-if="!data.reservations.length">暂无预留记录</p>
        </div>
      </template>
      <form v-if="canWrite" @submit.prevent="submit">
        <h3>线下占号登记</h3>
        <label>编号<input v-model="number" required maxlength="80" placeholder="ZJWB-2026-088" :disabled="saving" @input="resetCheck" @blur="check"></label>
        <label>用途<select v-model="purpose" :disabled="saving" @change="check"><option value="contract">合同</option><option value="project">项目</option></select></label>
        <label class="note">备注<input v-model="note" maxlength="500" placeholder="例如，线下纸质合同占号" :disabled="saving"></label>
        <div role="status" :class="{ danger:blocked || error }">{{ error || hint }}</div>
        <button :disabled="saving || blocked || !number.trim()">{{ saving ? '登记中…' : '登记占号' }}</button>
      </form>
    </div>
  </ModalDialog>
</template>

<style scoped>
.pool { padding:16px; color:var(--erp-text); font-size:.875rem; font-variant-numeric:tabular-nums; overflow:auto; }
h3 { margin:0 0 12px; font-size:1.125rem; }
h4 { margin:16px 0 8px; }
.rows { max-height:24vh; overflow:auto; background:var(--erp-surface); border:1px solid var(--erp-border); border-radius:8px; }
.row,form { display:grid; gap:12px; align-items:center; }
.row { grid-template-columns:2fr 1fr 2fr; padding:12px; border-bottom:1px solid var(--erp-divider); overflow-wrap:anywhere; }
p { margin:12px; color:var(--erp-muted); }
.active { color:var(--erp-success); }
.danger,[role=alert] { color:var(--erp-danger); }
form { margin-top:16px; grid-template-columns:2fr 1fr; }
form h3,.note { grid-column:1/-1; margin:0; }
label { display:grid; gap:4px; min-width:0; }
input,select,button { min-width:0; min-height:44px; padding:8px 12px; border:1px solid var(--erp-control-border); border-radius:8px; background:var(--erp-surface); color:var(--erp-text); font:inherit; }
button { background:var(--erp-accent); color:var(--erp-on-accent); cursor:pointer; transition:opacity var(--erp-motion-fast); }
button:disabled { cursor:default; opacity:.6; }
:focus-visible { outline:2px solid var(--erp-accent); outline-offset:2px; }
@media (max-width:640px) {
  form,.row { grid-template-columns:1fr; }
  .row { gap:4px; }
}
@media (prefers-reduced-motion:reduce) { button { transition:none; } }
</style>
