<script setup>
import { computed, onMounted, ref } from 'vue'
import ThemeSwitch from './ThemeSwitch.vue'

const props = defineProps({
  qrToken: { type: String, required: true }
})

const API_BASE = import.meta.env.VITE_NEXT_API_BASE || '/next-api'
const HOLDER_STORAGE_KEY = 'erp-equipment-holder-name'

const loading = ref(true)
const notFound = ref(false)
const submitting = ref(false)
const error = ref('')
const notice = ref('')
const equipment = ref(null)

const borrowForm = ref({
  holderName: '',
  note: ''
})

const holderPrefilled = ref(false)
const returnDialog = ref(null)
const returnNote = ref('')
const logsExpanded = ref(false)

const photoSrc = computed(() => {
  const path = equipment.value?.photoPath
  if (!path) return ''
  return `${API_BASE}/public/equipment/photos/${encodeURIComponent(path)}`
})

function formatTime(iso) {
  if (!iso) return '—'
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return iso
  return date.toLocaleString('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false
  })
}

async function requestPublic(path, options = {}) {
  const headers = new Headers(options.headers || {})
  if (options.body && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }
  const response = await fetch(`${API_BASE}/public/equipment${path}`, { ...options, headers })
  const payload = await response.json().catch(() => ({}))
  if (!response.ok) {
    const err = new Error(payload.detail || payload.message || `请求失败（${response.status}）`)
    err.status = response.status
    throw err
  }
  return payload
}

async function loadEquipment() {
  loading.value = true
  error.value = ''
  notFound.value = false
  try {
    equipment.value = await requestPublic(`/${encodeURIComponent(props.qrToken)}`)
  } catch (e) {
    if (e.status === 404) {
      notFound.value = true
    } else {
      error.value = e.message || '加载设备信息失败'
    }
  } finally {
    loading.value = false
  }
}

async function submitBorrow() {
  error.value = ''
  notice.value = ''
  const holderName = borrowForm.value.holderName.trim()
  if (!holderName) {
    error.value = '请填写使用人姓名'
    return
  }
  submitting.value = true
  try {
    equipment.value = await requestPublic(`/${encodeURIComponent(props.qrToken)}/borrow`, {
      method: 'POST',
      body: JSON.stringify({
        holderName,
        note: borrowForm.value.note.trim() || null
      })
    })
    try {
      localStorage.setItem(HOLDER_STORAGE_KEY, holderName)
    } catch {
      // Ignore storage errors on restricted mobile browsers.
    }
    borrowForm.value.note = ''
    notice.value = `借出成功！当前使用人：${holderName}`
  } catch (e) {
    error.value = e.message || '借出失败'
    await loadEquipment().catch(() => {})
  } finally {
    submitting.value = false
  }
}

function openReturnConfirm() {
  error.value = ''
  notice.value = ''
  returnNote.value = ''
  returnDialog.value.showModal()
}

async function confirmReturn() {
  error.value = ''
  notice.value = ''
  submitting.value = true
  try {
    equipment.value = await requestPublic(`/${encodeURIComponent(props.qrToken)}/return`, {
      method: 'POST',
      body: JSON.stringify({
        note: returnNote.value.trim() || null
      })
    })
    returnDialog.value?.close()
    returnNote.value = ''
    notice.value = '归还成功！设备已恢复为可用状态。'
  } catch (e) {
    returnDialog.value?.close()
    error.value = e.message || '归还失败'
    await loadEquipment().catch(() => {})
  } finally {
    submitting.value = false
  }
}

onMounted(() => {
  try {
    const saved = localStorage.getItem(HOLDER_STORAGE_KEY)
    if (saved) {
      borrowForm.value.holderName = saved
      holderPrefilled.value = true
    }
  } catch {
    // Ignore storage access errors.
  }
  loadEquipment()
})
</script>

<template>
  <main class="scan-shell">
    <div class="scan-container">
      <header class="scan-brand-bar">
        <div class="scan-brand-title">
          <img src="/next-favicon.svg" alt="" width="24" height="24">
          <span>河南众基消防 · 设备台账</span>
        </div>
        <ThemeSwitch />
        <button type="button" class="scan-refresh-btn" :disabled="loading" @click="loadEquipment">刷新</button>
      </header>

      <section v-if="loading" class="scan-card scan-center">
        <div class="loader"></div>
        <p class="scan-muted">正在读取设备信息…</p>
      </section>

      <section v-else-if="notFound" class="scan-card scan-center scan-not-found">
        <div class="scan-not-found-icon">?</div>
        <h1>未找到该设备</h1>
        <p class="scan-muted">该二维码无效，或对应设备档案已被删除。请联系管理员核实。</p>
      </section>

      <template v-else-if="equipment">
        <section class="scan-card scan-hero">
          <div
            class="scan-status-hero"
            :class="equipment.status === 'IN_USE' ? 'in-use' : 'available'"
          >
            <div class="scan-status-dot"></div>
            <div class="scan-status-copy">
              <strong v-if="equipment.status === 'IN_USE'">
                {{ equipment.currentHolderName }} 使用中
              </strong>
              <strong v-else>可用（在库）</strong>
              <span v-if="equipment.status === 'IN_USE' && equipment.borrowedAt">
                借出时间：{{ formatTime(equipment.borrowedAt) }}
              </span>
              <span v-else>设备当前在库，可直接扫码借出</span>
            </div>
          </div>

          <div class="scan-photo-box">
            <img v-if="photoSrc" :src="photoSrc" :alt="equipment.equipmentCode">
            <div v-else class="scan-photo-empty">
              <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                stroke-width="1.8" stroke-linejoin="round" aria-hidden="true">
                <path d="M2 6h5l2-3h6l2 3h5v14H2Z" />
                <circle cx="12" cy="13" r="4" />
              </svg>
              <small>暂无设备实拍图</small>
            </div>
          </div>

          <div class="scan-info-grid">
            <div class="scan-info-row">
              <span>设备编号</span>
              <strong class="scan-code">{{ equipment.equipmentCode }}</strong>
            </div>
            <div class="scan-info-row">
              <span>设备类型</span>
              <strong>{{ equipment.equipmentType }}</strong>
            </div>
            <div v-if="equipment.remark" class="scan-info-row">
              <span>备注说明</span>
              <span>{{ equipment.remark }}</span>
            </div>
          </div>
        </section>

        <p v-if="error" class="message error scan-alert" role="alert">{{ error }}</p>
        <p v-if="notice" class="message success scan-alert" role="status">{{ notice }}</p>

        <section class="scan-card scan-action-card">
          <template v-if="equipment.status === 'AVAILABLE'">
            <h2>我要借出</h2>
            <form class="scan-form" @submit.prevent="submitBorrow">
              <label>
                <span>使用人姓名 <span class="req" aria-hidden="true">*</span></span>
                <input
                  v-model="borrowForm.holderName"
                  type="text"
                  required
                  maxlength="32"
                  placeholder="请输入您的姓名（如：张三）"
                  autocomplete="name"
                  :aria-describedby="holderPrefilled ? 'holder-hint' : undefined"
                  @input="holderPrefilled = false"
                >
                <small v-if="holderPrefilled" id="holder-hint" class="scan-muted">已自动填入上次使用人姓名</small>
              </label>
              <label>
                用途备注（选填）
                <input
                  v-model="borrowForm.note"
                  type="text"
                  maxlength="255"
                  placeholder="例如：XX项目消防检测"
                >
              </label>
              <button type="submit" class="scan-big-btn borrow" :disabled="submitting">
                {{ submitting ? '正在提交…' : '确认借出' }}
              </button>
            </form>
          </template>

          <template v-else>
            <h2>设备归还</h2>
            <p class="scan-holder-hint">
              当前由 <strong>{{ equipment.currentHolderName }}</strong> 使用中
            </p>
            <button
              type="button"
              class="scan-big-btn return"
              :disabled="submitting"
              @click="openReturnConfirm"
            >
              归还设备
            </button>
          </template>
        </section>

        <section class="scan-card scan-logs-card">
          <button
            type="button"
            class="scan-logs-toggle"
            :aria-expanded="logsExpanded"
            @click="logsExpanded = !logsExpanded"
          >
            <span>最近借还记录（{{ equipment.recentLogs?.length || 0 }}）</span>
            <span>{{ logsExpanded ? '收起 ▲' : '展开 ▼' }}</span>
          </button>

          <div v-if="logsExpanded" class="scan-logs-list">
            <p v-if="!equipment.recentLogs?.length" class="scan-muted">暂无借还记录</p>
            <div v-for="log in equipment.recentLogs" :key="log.id" class="scan-log-item">
              <div class="scan-log-top">
                <span class="scan-log-badge" :class="log.action === 'BORROW' ? 'borrow' : 'return'">
                  {{ log.action === 'BORROW' ? '借出' : '归还' }}
                </span>
                <strong>{{ log.holderName }}</strong>
                <small>{{ formatTime(log.operatedAt) }}</small>
              </div>
              <div v-if="log.note || log.operatorName" class="scan-log-sub">
                <span v-if="log.note">{{ log.note }}</span>
                <span v-if="log.operatorName"> · {{ log.operatorName }}</span>
              </div>
            </div>
          </div>
        </section>
      </template>
    </div>

    <dialog
      ref="returnDialog"
      class="scan-modal-backdrop"
      aria-labelledby="return-title"
      :aria-busy="submitting"
      @cancel="submitting && $event.preventDefault()"
      @click.self="!submitting && returnDialog.close()"
    >
      <div class="scan-modal">
        <h3 id="return-title">确认归还设备？</h3>
        <p>
          当前使用人：<strong>{{ equipment?.currentHolderName }}</strong><br>
          设备编号：<strong>{{ equipment?.equipmentCode }}</strong>（{{ equipment?.equipmentType }}）
        </p>
        <label class="scan-modal-label">
          归还备注（选填）
          <input
            v-model="returnNote"
            autofocus
            :readonly="submitting"
            type="text"
            maxlength="255"
            placeholder="例如：设备完好，已放回工具箱"
          >
        </label>
        <div class="scan-modal-actions">
          <button
            type="button"
            class="secondary-button"
            :disabled="submitting"
            @click="returnDialog.close()"
          >
            取消
          </button>
          <button
            type="button"
            class="scan-big-btn return"
            :disabled="submitting"
            @click="confirmReturn"
          >
            {{ submitting ? '正在归还…' : '确认归还' }}
          </button>
        </div>
      </div>
    </dialog>
  </main>
</template>

<style scoped>
.scan-shell {
  min-height: 100dvh;
  background: var(--erp-canvas);
  color: var(--erp-text);
  padding: 14px 14px calc(36px + env(safe-area-inset-bottom));
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.scan-container {
  width: min(100%, 480px);
  margin: 0 auto;
  display: grid;
  gap: 14px;
}

.scan-brand-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 4px;
}

.scan-brand-title {
  flex: 1;
  text-wrap: balance;
  display: flex;
  align-items: center;
  gap: 9px;
  font-size: 15px;
  font-weight: 700;
}

.scan-brand-bar .theme-switch,
.scan-refresh-btn,
.scan-logs-toggle,
.scan-modal-actions button {
  min-height: 44px;
}

.scan-refresh-btn {
  flex-shrink: 0;
  border: 1px solid var(--erp-control-border);
  background: var(--erp-surface);
  color: var(--erp-muted);
  border-radius: 9px;
  padding: 7px 12px;
  font-size: 12px;
}

.scan-card {
  background: var(--erp-surface);
  border: 1px solid var(--erp-border);
  border-radius: 18px;
  padding: 16px;
  box-shadow: 0 4px 18px rgba(15, 23, 42, 0.05);
}

.scan-center {
  display: grid;
  place-items: center;
  text-align: center;
  padding: 44px 20px;
  gap: 10px;
}

.scan-not-found-icon {
  width: 56px;
  height: 56px;
  border-radius: 50%;
  background: var(--erp-subtle);
  color: var(--erp-muted);
  display: grid;
  place-items: center;
  font-size: 26px;
  font-weight: 800;
}

.scan-not-found h1 {
  margin: 6px 0 0;
  font-size: 20px;
}

.scan-muted {
  margin: 0;
  font-size: 13px;
  color: var(--erp-muted);
  line-height: 1.6;
}

.scan-hero {
  display: grid;
  gap: 14px;
}

.scan-status-hero {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  border-radius: 14px;
}

.scan-status-hero.available {
  background: var(--erp-success-soft);
  color: var(--erp-success);
  border: 1px solid var(--erp-success);
}

.scan-status-hero.in-use {
  background: var(--erp-accent-soft);
  color: var(--erp-accent);
  border: 1px solid var(--erp-accent);
}

.scan-status-dot {
  width: 12px;
  height: 12px;
  border-radius: 50%;
  flex-shrink: 0;
  background: currentColor;
}

.scan-status-copy {
  display: grid;
  gap: 3px;
}

.scan-status-copy strong {
  font-size: 20px;
  line-height: 1.25;
}

.scan-status-copy span {
  font-size: 12px;
}

.scan-photo-box {
  width: 100%;
  height: 210px;
  border-radius: 12px;
  overflow: hidden;
  background: var(--erp-subtle);
  border: 1px solid var(--erp-border);
  display: flex;
  align-items: center;
  justify-content: center;
}

.scan-photo-box img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.scan-photo-empty {
  display: grid;
  place-items: center;
  gap: 6px;
  color: var(--erp-muted);
}

.scan-info-grid {
  display: grid;
  gap: 10px;
}

.scan-info-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--erp-divider);
  font-size: 14px;
}

.scan-info-row:last-child {
  padding-bottom: 0;
  border-bottom: 0;
}

.scan-info-row > span:first-child {
  color: var(--erp-muted);
  font-size: 13px;
  flex-shrink: 0;
}

.scan-code {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 16px;
}

.scan-alert {
  margin: 0;
  font-size: 13px;
}

.scan-action-card h2 {
  margin: 0 0 12px;
  font-size: 17px;
}

.scan-form {
  display: grid;
  gap: 12px;
}

.scan-form label,
.scan-modal-label {
  display: grid;
  gap: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--erp-muted);
}

.scan-form input,
.scan-modal-label input {
  width: 100%;
  min-width: 0;
  border: 1px solid var(--erp-control-border);
  border-radius: var(--erp-radius-control);
  padding: 13px 14px;
  font-size: 16px;
  background: var(--erp-surface);
  color: var(--erp-text);
}

.req {
  color: var(--erp-danger);
}

.scan-holder-hint {
  margin: 0 0 14px;
  font-size: 14px;
  color: var(--erp-muted);
}

.scan-big-btn {
  width: 100%;
  min-height: 50px;
  border: 0;
  border-radius: 13px;
  font-size: 16px;
  font-weight: 700;
  color: var(--erp-on-accent);
  display: flex;
  align-items: center;
  justify-content: center;
}

.scan-big-btn.borrow {
  background: var(--erp-accent);
}

.scan-big-btn.return {
  color: var(--erp-surface);
  background: var(--erp-success);
}

.scan-big-btn:disabled {
  opacity: 1;
  background: var(--erp-subtle);
  color: var(--erp-muted);
  cursor: not-allowed;
}

.scan-logs-toggle {
  width: 100%;
  border: 0;
  background: transparent;
  color: var(--erp-text);
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 14px;
  font-weight: 600;
  padding: 2px 0;
}

.scan-logs-list {
  margin-top: 12px;
  display: grid;
  gap: 10px;
}

.scan-log-item {
  padding-top: 10px;
  border-top: 1px solid var(--erp-divider);
  display: grid;
  gap: 4px;
}

.scan-log-top {
  flex-wrap: wrap;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
}

.scan-log-top small {
  margin-left: auto;
  color: var(--erp-muted);
  font-size: 11px;
}

.scan-log-badge {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
}

.scan-log-badge.borrow {
  background: var(--erp-accent-soft);
  color: var(--erp-accent);
}

.scan-log-badge.return {
  background: var(--erp-success-soft);
  color: var(--erp-success);
}

.scan-log-sub {
  font-size: 12px;
  color: var(--erp-muted);
}

.scan-modal-backdrop {
  position: fixed;
  inset: 0;
  width: 100%;
  height: 100dvh;
  max-width: none;
  max-height: none;
  margin: 0;
  border: 0;
  padding: max(16px, env(safe-area-inset-top)) 16px max(16px, env(safe-area-inset-bottom));
  background: transparent;
  color: var(--erp-text);
}

.scan-modal-backdrop::backdrop {
  background: rgba(15, 23, 42, 0.55);
}

.scan-modal-backdrop[open] {
  display: grid;
  place-items: center;
  grid-template-columns: minmax(0, 1fr);
  grid-template-rows: minmax(0, 1fr);
}

.scan-modal {
  width: min(100%, 400px);
  max-height: 100%;
  overflow: auto;
  background: var(--erp-surface);
  border-radius: 18px;
  padding: 20px;
  display: grid;
  gap: 14px;
  box-shadow: 0 24px 60px rgba(15, 23, 42, 0.28);
}

.scan-modal h3 {
  margin: 0;
  font-size: 18px;
}

.scan-modal p {
  margin: 0;
  font-size: 14px;
  line-height: 1.7;
  color: var(--erp-muted);
}

.scan-modal-actions {
  display: grid;
  grid-template-columns: 1fr 1.5fr;
  gap: 10px;
}

.scan-shell :is(button, input):focus-visible {
  outline: 2px solid var(--erp-accent);
  outline-offset: 3px;
}

@media (prefers-reduced-motion: no-preference) {
  .scan-modal-backdrop[open] .scan-modal,
  .scan-modal-backdrop[open]::backdrop {
    animation: scan-fade var(--erp-motion-menu) var(--erp-motion-ease);
  }
}

@keyframes scan-fade {
  from { opacity: 0; }
  to { opacity: 1; }
}
</style>
