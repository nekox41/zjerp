<script setup>
import { computed, ref, watch } from 'vue'
import ModalDialog from './ModalDialog.vue'
import SearchSelect from './SearchSelect.vue'
import { api } from './api'

const props = defineProps({
  contract: { type: Object, required: true },
  canWrite: { type: Boolean, default: false }
})
const emit = defineEmits(['close', 'changed'])
const mode = ref('change')
const swapping = computed(() => mode.value === 'swap')
const busy = ref(false)
const confirming = ref(false)
const error = ref('')
const reasons = ref({ change: '', swap: '' })
const peer = ref(null)
const input = ref(null)
const draft = ref('')
const normalize = value => String(value ?? '').trim().toUpperCase()
const number = computed({
  get: () => draft.value,
  set: value => { draft.value = normalize(value) }
})
const prefixes = {
  maintenance: 'ZJWB', fire_inspection: 'ZJJC', fire_assessment: 'ZJPD',
  fire_evaluation: 'ZJPG', other: 'ZJFW'
}
const prefix = computed(() => {
  const c = props.contract
  const code = prefixes[c.service_type] || c.contract_no?.match(/^ZJ[A-Z]+(?=-)/)?.[0]
    || prefixes[c.serviceTypes?.[0]]
  return code ? code + '-' + new Date().getFullYear() + '-' : ''
})
const readonly = computed(() => props.contract.cancelled_at != null
  ? '合同已注销，无法变更编号。' : !props.canWrite ? '你没有调整合同编号的权限。' : '')
const locked = computed(() => busy.value || !!readonly.value)
const same = computed(() => number.value === normalize(props.contract.contract_no))
const check = ref(null)
const checking = ref(false)
const conflict = computed(() => check.value?.conflictType === 'contract' && check.value.conflictId != null)
const ready = computed(() => !locked.value && (swapping.value
  ? !!peer.value : !!number.value && !same.value && (!check.value || check.value.available)))
const path = computed(() => '/business/contracts/' + props.contract.id)

let pending
watch([number, path, () => props.contract.contract_no], () => {
  pending = null
  checking.value = false
  check.value = null
}, { flush: 'sync' })
watch(path, () => {
  mode.value = 'change'
  number.value = ''
  peer.value = null
  reasons.value = { change: '', swap: '' }
})
watch([mode, number, peer, readonly, () => props.contract.contract_no, () => reasons.value[mode.value]], () => {
  confirming.value = false
  error.value = ''
}, { flush: 'sync' })

function checkNumber() {
  if (locked.value || !number.value || same.value) return
  if (pending) return pending
  const query = new URLSearchParams({
    purpose: 'contract', excludeContractId: props.contract.id, number: number.value
  })
  checking.value = true
  check.value = null
  const request = api('/business/number-reservations/check?' + query)
    .catch(e => ({ available: false, message: e.message || '检查失败，请重试。' }))
    .then(result => {
      if (pending !== request) return false
      pending = null
      checking.value = false
      check.value = result
      return result.available
    })
  pending = request
  return request
}

function option(row) {
  return { ...row, name: [row.contract_no, row.title, row.customer_name].filter(Boolean).join(' · ') }
}
const remote = {
  async search(q) {
    const rows = await api('/business/contracts?q=' + encodeURIComponent(q.trim()))
    const items = rows.filter(row => String(row.id) !== String(props.contract.id) && row.cancelled_at == null)
    return { items: items.map(option), more: false }
  },
  lookup: id => String(peer.value?.id) === String(id) ? peer.value : null
}
function selectConflict() {
  const result = check.value
  peer.value = option({
    id: result.conflictId, contract_no: result.normalized || number.value, title: result.conflictTitle
  })
  mode.value = 'swap'
}

async function submit() {
  if (!ready.value) return
  if (!confirming.value) {
    if (!swapping.value && !check.value?.available) {
      if (!await checkNumber() || swapping.value || !ready.value) return
    }
    confirming.value = true
    return
  }
  const swap = swapping.value
  const reason = reasons.value[mode.value].trim()
  const body = swap ? { targetContractId: peer.value.id, reason } : { newContractNo: number.value, reason }
  confirming.value = false
  error.value = ''
  busy.value = true
  try {
    const data = await api(path.value + '/' + mode.value + '-number', {
      method: 'POST', body: JSON.stringify(body)
    })
    emit('changed', swap ? {
      mode: 'swap', newContractNo: data.contractA.contract_no,
      peerContractId: data.contractB.id, peerContractNo: data.contractB.contract_no,
      message: '两份合同编号已互换'
    } : { mode: 'change', newContractNo: data.contract_no, message: '合同编号已调整' })
    emit('close')
  } catch (e) {
    check.value = null
    error.value = e.message || '提交失败，请重试。'
  } finally {
    busy.value = false
  }
}

const actions = { manual_create: '线下指定', change: '调整编号', change_number: '调整编号',
  swap: '互换编号', swap_number: '互换编号' }
const logs = ref([])
const logState = ref('')
const retry = ref(0)
watch([path, () => props.contract.numberLogs, retry], async ([url, supplied], _, cleanup) => {
  let active = true
  cleanup(() => { active = false })
  logs.value = []
  logState.value = 'loading'
  try {
    const rows = supplied ?? await api(url + '/number-logs')
    if (!active) return
    logs.value = [...rows].sort((a, b) => String(b.created_at).localeCompare(String(a.created_at)) || b.id - a.id)
    logState.value = ''
  } catch {
    if (active) logState.value = 'failed'
  }
}, { immediate: true })
</script>

<template>
  <ModalDialog title="调整合同编号" :busy="busy" @close="emit('close')">
    <div class="number-body">
      <div class="card">
        <span>当前合同</span>
        <strong class="number">{{ contract.contract_no }}</strong>
        {{ contract.title }}
      </div>
      <div class="modes" role="group" aria-label="编号操作">
        <button type="button" :aria-pressed="!swapping" :disabled="busy" @click="mode = 'change'">调整为新编号</button>
        <button type="button" :aria-pressed="swapping" :disabled="busy" @click="mode = 'swap'">与另一份合同互换编号</button>
      </div>
      <div v-if="readonly" class="notice warning">{{ readonly }}</div>
      <template v-if="!swapping">
        <div class="stack">
          <div class="row">
            <label>目标编号
              <input ref="input" v-model="number" class="number" :disabled="locked" autocomplete="off"
                placeholder="输入新合同编号" @blur="checkNumber" @keydown.enter.prevent="checkNumber" />
            </label>
            <button type="button" :disabled="locked || !number || same || checking"
              @mousedown.prevent @click="checkNumber">{{ checking ? '检查中…' : '检查可用性' }}</button>
          </div>
          <div class="hint">
            <button v-if="prefix" type="button" class="number" :disabled="locked"
              @click="number = prefix; input.focus()">填入 {{ prefix }}</button>
            可输入往年编号或自定义线下编号
          </div>
          <div aria-live="polite">
            <div v-if="number && same" class="notice danger">目标编号与原编号相同，请更换。</div>
            <div v-else-if="check" class="notice" :class="check.available ? 'success' : conflict ? 'warning' : 'danger'">
              <template v-if="conflict">
                该编号已被「{{ check.conflictTitle || check.conflictId }}」占用。
                <button type="button" :disabled="locked" @click="selectConflict">切换到互换编号并选中该合同</button>
              </template>
              <template v-else>{{ check.message || (check.available ? '该编号可用' : '该编号不可用') }}</template>
            </div>
          </div>
        </div>
      </template>
      <template v-else>
        <div class="stack">
          对方合同
          <SearchSelect :model-value="peer?.id ?? ''" :options="peer ? [peer] : []" :remote="remote"
            preserve-type aria-label="对方合同" placeholder="搜索编号、合同名称或甲方" :disabled="locked"
            @choose="peer = $event" @change="$event === '' && (peer = null)" />
        </div>
        <div v-if="peer" class="card" aria-live="polite">
          <div v-for="(row, i) in [contract, peer]" :key="row.id" class="preview">
            {{ i ? '对方合同' : '本合同' }} · {{ row.title }}
            <div class="number">{{ row.contract_no }} → <b>{{ i ? contract.contract_no : peer.contract_no }}</b></div>
          </div>
        </div>
      </template>
      <label>{{ swapping ? '互换' : '调整' }}原因（选填）
        <input v-model="reasons[mode]" :disabled="locked"
          :placeholder="swapping ? '例如：两份合同编号录反' : '例如：纸质合同线下已使用该编号'" />
      </label>
      <div v-if="!swapping" class="hint">调整后原编号将自动释放回编号池供后续领用，并记录调整日志。</div>
      <details>
        <summary>编号变更记录{{ logs.length ? '（' + logs.length + '）' : '' }}</summary>
        <div v-if="logState === 'loading'">正在加载…</div>
        <div v-else-if="logState === 'failed'">记录加载失败 <button type="button" @click="retry++">重试</button></div>
        <div v-else-if="!logs.length">暂无编号变更记录</div>
        <div v-for="log in logs" :key="log.id" class="entry">
          <b>{{ actions[log.action] || log.action }}</b> · {{ log.created_at?.replace('T', ' ') }}
          <div class="number">{{ log.old_contract_no || '—' }} → {{ log.new_contract_no }}</div>
          {{ log.actor_name || '操作人未知' }} · {{ log.reason || '未填写原因' }}
        </div>
      </details>
    </div>
    <template #footer>
      <footer :aria-busy="busy">
        <div v-if="error" class="notice danger" role="alert">{{ error }}</div>
        <div v-if="confirming" class="notice warning" role="status">
          {{ swapping ? '确认互换两份合同的编号？' : '确认调整本合同编号？' }}
          <div class="number">{{ contract.contract_no }} → {{ swapping ? peer.contract_no : number }}</div>
        </div>
        <div class="buttons">
          <button type="button" :disabled="busy" @click="confirming ? confirming = false : emit('close')">
            {{ confirming ? '返回修改' : '取消' }}
          </button>
          <button type="button" class="primary" :disabled="!ready" @click="submit">
            {{ busy ? '提交中…' : (confirming ? '确认' : '') + (swapping ? '互换编号' : '调整编号') }}
          </button>
        </div>
      </footer>
    </template>
  </ModalDialog>
</template>

<style scoped>
.number-body, footer {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 16px;
  padding: 20px 24px;
  color: var(--erp-text);
  background: var(--erp-surface);
  font-size: .875rem;
  line-height: 1.55;
  overflow-wrap: anywhere;
  font-variant-numeric: tabular-nums;
}
.card, .stack, label { display: grid; gap: 8px; min-width: 0; }
.card { padding: 16px; gap: 4px; background: var(--erp-subtle); border: 1px solid var(--erp-border); border-radius: 12px; }
.card span, .hint, details { font-size: .8125rem; color: var(--erp-muted); }
.number { font-family: ui-monospace, Consolas, monospace; font-variant-numeric: tabular-nums; }
strong, .preview b { color: var(--erp-accent); }
strong { font-size: 1.125rem; }
.modes, .row, .buttons, .hint { display: flex; align-items: center; gap: 8px; }
.hint, .buttons { flex-wrap: wrap; }
.row { align-items: flex-end; }
.row label { flex: 1; }
.modes { padding: 4px; background: var(--erp-subtle); border-radius: 12px; gap: 4px; }
button, input {
  box-sizing: border-box;
  min-width: 0;
  max-width: 100%;
  min-height: 38px;
  padding: 8px 12px;
  font: inherit;
  color: var(--erp-text);
  background: var(--erp-surface);
  border: 1px solid var(--erp-control-border);
  border-radius: 8px;
}
input { width: 100%; }
button, summary { cursor: pointer; }
button:disabled, input:disabled { opacity: .6; cursor: not-allowed; }
button:enabled:hover { border-color: var(--erp-accent); }
:is(input, button, summary):focus-visible { outline: 2px solid var(--erp-accent); outline-offset: 2px; }
.modes button { flex: 1; padding-inline: 4px; background: var(--erp-subtle); border-color: transparent; }
.modes [aria-pressed="true"], .hint button { color: var(--erp-accent); background: var(--erp-accent-soft); border-color: var(--erp-accent); font-weight: 600; }
.notice { padding: 8px 12px; border-radius: 8px; }
.notice button { display: block; margin-top: 8px; }
.success { color: var(--erp-success); background: var(--erp-success-soft); }
.warning { color: var(--erp-warning); background: var(--erp-warning-soft); }
.danger { color: var(--erp-danger); background: var(--erp-danger-soft); }
summary { padding: 12px 0; font-size: .875rem; color: var(--erp-text); }
.entry, .preview + .preview, details, footer { border-top: 1px solid var(--erp-border); }
.entry, .preview + .preview { padding-top: 8px; margin-top: 8px; }
.entry .number { color: var(--erp-text); }
footer { padding-block: 12px; gap: 8px; position: sticky; bottom: 0; }
.buttons { justify-content: flex-end; }
.primary { background: var(--erp-accent); color: var(--erp-on-accent); border-color: var(--erp-accent); }
@media (max-width: 767px) {
  .number-body, footer { padding: 12px 16px; }
  button, input, .number-body :deep(.search-select-clear) { min-height: 44px; }
  .modes button { align-self: stretch; }
  .row { display: grid; grid-template-columns: minmax(0, 1fr); }
  footer { max-height: 40dvh; overflow-y: auto; padding-bottom: max(12px, env(safe-area-inset-bottom)); }
}
</style>
