<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import QRCode from 'qrcode'
import ModalDialog from './ModalDialog.vue'

const props = defineProps({
  items: { type: Array, required: true }
})

const emit = defineEmits(['close'])

const sizePreset = ref('mini') // 'mini' (36x20mm) | 'standard' (46x24mm)
const copies = reactive({})
const svgMap = ref({})

const generating = ref(false)
const printing = ref(false)
const error = ref('')
const retry = ref(0)
watch(
  [() => props.items, retry],
  async ([list], previous, onCleanup) => {
    let active = true
    onCleanup(() => { active = false })
    generating.value = true
    svgMap.value = {}
    error.value = ''
    const nextSvg = {}
    try {
      if (!list.length) throw new Error()
      for (const item of list) {
        copies[item.id] ??= 1
        if (!item.qrUrl?.trim() && !item.qrToken?.trim()) {
          error.value = '设备 ' + item.equipmentCode + ' 缺少二维码地址，请核对设备资料'
          return
        }
        const url = item.qrUrl?.trim() || window.location.origin + '/e/' + item.qrToken.trim()
        nextSvg[item.id] = await QRCode.toString(url, {
          type: 'svg', errorCorrectionLevel: 'M', margin: 2
        })
        if (!active) return
      }
      svgMap.value = nextSvg
    } catch {
      if (active) error.value = list.length ? '二维码生成失败，请重试' : '请先选择设备'
    } finally {
      if (active) generating.value = false
    }
  },
  { immediate: true, deep: true }
)

function normalizeCount(value) {
  return Math.max(1, Math.min(20, Math.trunc(Number(value)) || 1))
}
const ready = computed(() => !generating.value && props.items.length > 0 &&
  props.items.every(item => !!svgMap.value[item.id]))

const stickers = computed(() => {
  const result = []
  for (const item of props.items) {
    const count = normalizeCount(copies[item.id])
    for (let i = 0; i < count; i++) {
      result.push({
        key: `${item.id}-${i}`,
        code: item.equipmentCode,
        type: item.equipmentType,
        svg: svgMap.value[item.id] || ''
      })
    }
  }
  return result
})

function setAllCopies(val) {
  const n = Math.max(1, Math.min(20, Number(val) || 1))
  for (const item of props.items) {
    copies[item.id] = n
  }
}

function triggerPrint() {
  if (!ready.value || printing.value) return
  printing.value = true
  error.value = ''
  document.body.classList.add('eq-printing-active')
  try {
    window.print()
  } catch {
    error.value = '无法启动打印，请检查浏览器打印权限后重试'
  } finally {
    handleAfterPrint()
  }
}

function handleAfterPrint() {
  printing.value = false
  document.body.classList.remove('eq-printing-active')
}

window.addEventListener('afterprint', handleAfterPrint)
onBeforeUnmount(() => {
  window.removeEventListener('afterprint', handleAfterPrint)
  document.body.classList.remove('eq-printing-active')
})
</script>

<template>
  <ModalDialog title="打印二维码标签（A4 裁切）" wide :busy="printing" @close="emit('close')">
    <div class="eq-print-modal-body">
      <div class="eq-print-tip" role="note">
        <span>⚠</span>
        <span>打印时请将缩放设为 <strong>100%（实际大小）</strong>，勿勾选“适合页面”，以确保物理尺寸准确。</span>
      </div>

      <div class="eq-print-controls">
        <div class="eq-size-switch" role="group" aria-label="贴纸尺寸">
          <button
            type="button"
            class="eq-size-btn"
            :class="{ active: sizePreset === 'mini' }"
            @click="sizePreset = 'mini'"
          >
            <strong>超小迷你贴</strong>
            <small>36mm × 20mm · 每行 5 列</small>
          </button>
          <button
            type="button"
            class="eq-size-btn"
            :class="{ active: sizePreset === 'standard' }"
            @click="sizePreset = 'standard'"
          >
            <strong>标准小贴</strong>
            <small>46mm × 24mm · 每行 4 列</small>
          </button>
        </div>

        <div class="eq-copies-quick">
          <span>统一份数：</span>
          <button type="button" class="secondary-button" @click="setAllCopies(1)">1 份</button>
          <button type="button" class="secondary-button" @click="setAllCopies(2)">2 份</button>
          <button type="button" class="secondary-button" @click="setAllCopies(4)">4 份</button>
        </div>
      </div>

      <div class="eq-copies-list">
        <div v-for="item in items" :key="item.id" class="eq-copy-row">
          <span class="eq-copy-label">
            <b>{{ item.equipmentCode }}</b>
            <small>{{ item.equipmentType }}</small>
          </span>
          <label class="eq-copy-input">
            份数
            <input v-model.number="copies[item.id]" type="number" min="1" max="20" @change="copies[item.id] = normalizeCount($event.target.value)">
          </label>
        </div>
      </div>

      <div class="eq-preview-wrap">
        <div class="eq-preview-meta">预览（共 {{ stickers.length }} 张贴纸）</div>
        <div class="eq-preview-paper">
          <div class="eq-sticker-grid" :class="sizePreset">
            <div v-for="st in stickers" :key="st.key" class="eq-sticker" :class="sizePreset">
              <div class="eq-sticker-qr" v-html="st.svg"></div>
              <div class="eq-sticker-text">
                <div class="eq-sticker-code">{{ st.code }}</div>
                <div class="eq-sticker-type">{{ st.type }}</div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <template #footer>
      <footer class="eq-modal-footer">
        <span v-if="error" role="alert">{{ error }} <button v-if="!ready" type="button" @click="retry++">重试</button></span>
        <span v-else-if="generating" role="status">正在生成二维码…</span>
        <button type="button" class="secondary-button" :disabled="printing" @click="emit('close')">关闭</button>
        <button type="button" class="primary-button" :disabled="!ready || printing" @click="triggerPrint">🖨 打印 A4 标签（{{ stickers.length }} 张）</button>
      </footer>
    </template>
  </ModalDialog>

  <Teleport to="body">
    <div class="eq-print-sheet" aria-hidden="true">
      <div class="eq-sticker-grid" :class="sizePreset">
        <div v-for="st in stickers" :key="'p-' + st.key" class="eq-sticker" :class="sizePreset">
          <div class="eq-sticker-qr" v-html="st.svg"></div>
          <div class="eq-sticker-text">
            <div class="eq-sticker-code">{{ st.code }}</div>
            <div class="eq-sticker-type">{{ st.type }}</div>
          </div>
        </div>
      </div>
    </div>
  </Teleport>
</template>

<style scoped>
.eq-print-modal-body {
  font-variant-numeric: tabular-nums;
  grid-template-columns: minmax(0, 1fr);
  padding: 18px 24px;
  display: grid;
  gap: 16px;
}

.eq-print-tip {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 14px;
  border-radius: 10px;
  background: var(--erp-warning-soft);
  border: 1px solid var(--erp-warning);
  color: var(--erp-warning);
  font-size: 12px;
  line-height: 1.5;
}

.eq-print-controls {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.eq-size-switch {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.eq-size-btn {
  display: grid;
  gap: 2px;
  text-align: left;
  padding: 9px 13px;
  border-radius: 10px;
  border: 1px solid var(--erp-border);
  background: var(--erp-surface);
  color: var(--erp-text);
}

.eq-size-btn strong {
  font-size: 13px;
}

.eq-size-btn small {
  font-size: 11px;
  color: var(--erp-muted);
}

.eq-size-btn.active {
  border-color: var(--erp-accent);
  background: var(--erp-accent-soft);
  color: var(--erp-accent);
}

.eq-size-btn.active small {
  color: var(--erp-accent);
}

.eq-copies-quick {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--erp-muted);
}

.eq-copies-list {
  display: grid;
  gap: 8px;
  max-height: 140px;
  overflow-y: auto;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--erp-subtle);
  border: 1px solid var(--erp-border);
}

.eq-copy-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.eq-copy-label {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
}

.eq-copy-label small {
  color: var(--erp-muted);
}

.eq-copy-input {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--erp-muted);
}

.eq-copy-input input {
  width: 64px;
  padding: 5px 8px;
  border: 1px solid var(--erp-border);
  border-radius: 7px;
  text-align: center;
}

.eq-preview-wrap {
  display: grid;
  gap: 8px;
}

.eq-preview-meta {
  font-size: 12px;
  color: var(--erp-muted);
}

.eq-preview-paper {
  color-scheme: light;
  background: Canvas;
  border: 1px solid var(--erp-border);
  border-radius: 12px;
  padding: 16px;
  overflow-x: auto;
  max-height: 300px;
  overflow-y: auto;
}

.eq-modal-footer [role=alert] { color: var(--erp-danger); flex-basis: 100%; }
.eq-copy-label { min-width: 0; overflow-wrap: anywhere; flex-wrap: wrap; }
.eq-copy-input { flex-shrink: 0; }
.eq-copy-input input { background: var(--erp-surface); color: var(--erp-text); border-color: var(--erp-control-border); font-variant-numeric: tabular-nums; }
.eq-modal-footer {
  flex-wrap: wrap;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
  padding: 14px 24px;
  border-top: 1px solid var(--erp-border);
  background: var(--erp-surface);
}

@media (max-width: 768px) {
  .eq-print-modal-body :is(input,button), .eq-modal-footer button { min-height: 44px; min-width: 44px; }
  .eq-print-modal-body {
    padding: 16px;
  }

  .eq-size-switch {
    width: 100%;
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .eq-copies-quick {
    width: 100%;
    flex-wrap: wrap;
  }

  .eq-modal-footer {
    padding: 12px 16px calc(12px + env(safe-area-inset-bottom, 0px));
  }

  .eq-modal-footer button {
    flex: 1 1 0;
    min-height: 44px;
    justify-content: center;
  }
}
</style>

<style>
.eq-print-sheet {
  color-scheme: light;
  display: none;
}

.eq-sticker-grid {
  display: grid;
  gap: 2mm;
  align-content: start;
  justify-content: start;
  background: Canvas;
}

.eq-sticker-grid.mini {
  grid-template-columns: repeat(5, 36mm);
}

.eq-sticker-grid.standard {
  grid-template-columns: repeat(4, 46mm);
}

.eq-sticker {
  box-sizing: border-box;
  display: flex;
  align-items: center;
  background: Canvas;
  color: CanvasText;
  border: 0.25mm dashed color-mix(in srgb, CanvasText 25%, Canvas);
  overflow: hidden;
  break-inside: avoid;
  page-break-inside: avoid;
  -webkit-print-color-adjust: exact;
  print-color-adjust: exact;
}

.eq-sticker.mini {
  width: 36mm;
  height: 20mm;
  padding: 1.5mm;
  gap: 1.5mm;
}

.eq-sticker.standard {
  width: 46mm;
  height: 24mm;
  padding: 1.5mm 2mm;
  gap: 2mm;
}

.eq-sticker-qr {
  flex: 0 0 auto;
  background: Canvas;
  display: flex;
  align-items: center;
  justify-content: center;
}

.eq-sticker.mini .eq-sticker-qr {
  width: 17mm;
  height: 17mm;
}

.eq-sticker.standard .eq-sticker-qr {
  width: 21mm;
  height: 21mm;
}

.eq-sticker-qr svg {
  width: 100%;
  height: 100%;
  display: block;
}

.eq-sticker-text {
  min-width: 0;
  flex: 1 1 auto;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 0.8mm;
  color: CanvasText;
}

.eq-sticker-code {
  font-variant-numeric: tabular-nums;
  font-weight: 800;
  line-height: 1.1;
  letter-spacing: -0.02em;
  word-break: break-all;
}

.eq-sticker-type {
  font-weight: 700;
  line-height: 1.15;
  overflow: hidden;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}

.eq-sticker.mini .eq-sticker-code {
  font-size: 7.5pt;
}

.eq-sticker.mini .eq-sticker-type {
  font-size: 7pt;
}

.eq-sticker.standard .eq-sticker-code {
  font-size: 9pt;
}

.eq-sticker.standard .eq-sticker-type {
  font-size: 8.5pt;
}

@page {
  size: A4 portrait;
  margin: 10mm;
}

@media print {
  body.eq-printing-active > *:not(.eq-print-sheet) {
    display: none !important;
  }

  body.eq-printing-active {
    color-scheme: light;
    margin: 0 !important;
    padding: 0 !important;
    background: Canvas !important;
  }

  body.eq-printing-active > .eq-print-sheet {
    display: block !important;
    background: Canvas !important;
  }
}
</style>
