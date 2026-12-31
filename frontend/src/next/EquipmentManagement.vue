<script setup>
import SearchSelect from './SearchSelect.vue'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import QRCode from 'qrcode'
import { api } from './api'
import ModalDialog from './ModalDialog.vue'
import CameraCaptureModal from './CameraCaptureModal.vue'
import EquipmentQrPrintModal from './EquipmentQrPrintModal.vue'
import TablePager from './TablePager.vue'

const API_BASE = import.meta.env.VITE_NEXT_API_BASE || '/next-api'

const PRESET_TYPES = [
  '照度计',
  '风速仪',
  '声级计',
  '微压计',
  '激光测距仪',
  '数字万用表',
  '漏电开关测试仪',
  '红外热像仪',
  '可燃气体检测仪',
  '接地电阻测试仪'
]

const loading = ref(false)
const busy = ref(false)
const error = ref('')
const modalError = ref('')
const cameraOpen = ref(false)
const notice = ref('')

const items = ref([])
const eqPage = ref(1), eqPageSize = ref(20)
const pagedItems = computed(() => { const start = (eqPage.value - 1) * eqPageSize.value; return items.value.slice(start, start + eqPageSize.value) })
watch(eqPageSize, () => { eqPage.value = 1 })
watch(() => items.value.length, n => { const max = Math.max(1, Math.ceil(n / eqPageSize.value)); if (eqPage.value > max) eqPage.value = max })
const summary = ref({ total: 0, available: 0, inUse: 0 })
const existingTypes = ref([])
const historyHolders = ref([])

const filters = ref({
  q: '',
  type: '',
  status: ''
})

const selectedIds = ref([])
const listError = ref('')
const filtersPending = ref(false)
let listGeneration = 0
const filterQuery = computed(() => {
  const params = new URLSearchParams()
  if (filters.value.q.trim()) params.set('q', filters.value.q.trim())
  if (filters.value.type) params.set('type', filters.value.type)
  if (filters.value.status) params.set('status', filters.value.status)
  return params.toString()
})

// Editing a filter invalidates the previous result immediately. The pending
// query cannot select or print records belonging to an older filter.
watch(filterQuery, () => {
  listGeneration++
  loading.value = false
  filtersPending.value = true
  listError.value = ''
  items.value = []
  selectedIds.value = []
  printItems.value = []
  eqPage.value = 1
}, { flush: 'sync' })

// Selection is page-scoped by default. Cross-page selection is only available
// through the explicit “select all filtered results” action below.
const pageSelectedCount = computed(() => pagedItems.value.reduce(
  (count, item) => count + (selectedIds.value.includes(item.id) ? 1 : 0),
  0
))
const pageAllSelected = computed(() => pagedItems.value.length > 0 && pageSelectedCount.value === pagedItems.value.length)
const pagePartiallySelected = computed(() => pageSelectedCount.value > 0 && !pageAllSelected.value)
const allResultsSelected = computed(() => items.value.length > 0 && items.value.every((item) => selectedIds.value.includes(item.id)))

// Create / Edit Modal
const formModalOpen = ref(false)
const editingId = ref(null)
const form = ref({
  equipmentCode: '',
  equipmentType: '',
  photoPath: '',
  remark: ''
})
const photoUploading = ref(false)
const photoInput = ref(null)
const photoDragDepth = ref(0)
const photoDragging = computed(() => photoDragDepth.value > 0)

// Borrow Modal
const borrowTarget = ref(null)
const borrowForm = ref({ holderName: '', note: '' })

// Return Modal
const returnTarget = ref(null)
const returnNote = ref('')

// Detail / Logs Modal
const detailTarget = ref(null)
const detailLogs = ref([])
const detailLogsLoading = ref(false)
const detailQrSvg = ref('')

// Large Photo Preview Modal
const previewPhotoItem = ref(null)

// Print QR Modal
const printItems = ref([])

const showTypes = ref(false)
const typeQuery = ref('')
const matchingTypes = computed(()=>typeOptions.value.filter(t=>t.toLowerCase().includes(typeQuery.value.trim().toLowerCase())))
const typeOptions = computed(() => {
  const set = new Set([...PRESET_TYPES, ...existingTypes.value])
  return Array.from(set)
})

const selectedEquipmentList = computed(() => {
  const idSet = new Set(selectedIds.value)
  return items.value.filter((it) => idSet.has(it.id))
})

function photoSrc(item) {
  if (!item?.photoPath) return ''
  return `${API_BASE}/public/equipment/photos/${encodeURIComponent(item.photoPath)}`
}

function formatTime(iso) {
  if (!iso) return '—'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  return d.toLocaleString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false
  })
}

async function loadList() {
  const generation = ++listGeneration
  const qs = filterQuery.value
  loading.value = true
  filtersPending.value = false
  listError.value = ''
  error.value = ''
  const previousSelection = selectedIds.value.slice()
  items.value = []
  selectedIds.value = []
  try {
    const data = await api('/equipment' + (qs ? `?${qs}` : ''))
    if (generation !== listGeneration) return
    items.value = data.items || []
    summary.value = data.summary || { total: 0, available: 0, inUse: 0 }
    existingTypes.value = data.types || []
    historyHolders.value = data.holders || []

    const validIds = new Set(items.value.map((it) => it.id))
    selectedIds.value = previousSelection.filter((id) => validIds.has(id))
  } catch (e) {
    if (generation !== listGeneration) return
    listError.value = e.message || '加载设备列表失败'
  } finally {
    if (generation === listGeneration) loading.value = false
  }
}

function toggleQuickStatus(status) {
  if (status === '') {
    filters.value.status = ''
  } else {
    filters.value.status = filters.value.status === status ? '' : status
  }
  applyFiltersAndLoad()
}

function toggleSelectPage() {
  const pageIds = new Set(pagedItems.value.map((item) => item.id))
  if (pageAllSelected.value) {
    selectedIds.value = selectedIds.value.filter((id) => !pageIds.has(id))
  } else {
    const selected = new Set(selectedIds.value)
    for (const id of pageIds) selected.add(id)
    selectedIds.value = Array.from(selected)
  }
}

function toggleSelectAllResults() {
  if (allResultsSelected.value) {
    selectedIds.value = []
  } else {
    selectedIds.value = items.value.map((item) => item.id)
  }
}

function clearSelection() {
  selectedIds.value = []
}

function clearFilters() {
  filters.value = { q: '', type: '', status: '' }
  applyFiltersAndLoad()
}

function applyFiltersAndLoad() {
  // A new filter defines a new selection scope, including when its request fails.
  clearSelection()
  eqPage.value = 1
  loadList()
}

function toggleSelectOne(id) {
  const idx = selectedIds.value.indexOf(id)
  if (idx >= 0) {
    selectedIds.value.splice(idx, 1)
  } else {
    selectedIds.value.push(id)
  }
}

const copiedCode = ref('')
let copiedCodeTimer = null
async function copyCode(code) {
  try {
    await navigator.clipboard.writeText(code)
    copiedCode.value = code
    notice.value = `已复制设备编号：${code}`
    if (copiedCodeTimer) clearTimeout(copiedCodeTimer)
    copiedCodeTimer = setTimeout(() => {
      if (copiedCode.value === code) copiedCode.value = ''
    }, 2000)
  } catch {
    notice.value = `设备编号：${code}`
  }
}

function closeActionModal() {
  cameraOpen.value = false
  formModalOpen.value = false
  borrowTarget.value = null
  returnTarget.value = null
  modalError.value = ''
}

function fallbackPhoto() {
  cameraOpen.value = false
  photoInput.value?.click()
}

async function openCreate() {
  error.value = ''
  modalError.value = ''
  notice.value = ''
  editingId.value = null
  showTypes.value = false
  form.value = {
    equipmentCode: '',
    equipmentType: '',
    photoPath: '',
    remark: ''
  }
  formModalOpen.value = true
  try {
    const res = await api('/equipment/next-code')
    if (!editingId.value && !form.value.equipmentCode) {
      form.value.equipmentCode = res.equipmentCode || ''
    }
  } catch {
    // User can still submit and backend will auto-generate.
  }
}

function openEdit(item) {
  error.value = ''
  modalError.value = ''
  notice.value = ''
  editingId.value = item.id
  showTypes.value = false
  form.value = {
    equipmentCode: item.equipmentCode || '',
    equipmentType: item.equipmentType || '',
    photoPath: item.photoPath || '',
    remark: item.remark || ''
  }
  formModalOpen.value = true
}

function compressImageToJpeg(file) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onerror = () => reject(new Error('读取图片文件失败'))
    reader.onload = () => {
      const img = new Image()
      img.onerror = () => reject(new Error('图片格式无法解析'))
      img.onload = () => {
        const maxSide = 1280
        let { width, height } = img
        if (width > maxSide || height > maxSide) {
          if (width >= height) {
            height = Math.round((height * maxSide) / width)
            width = maxSide
          } else {
            width = Math.round((width * maxSide) / height)
            height = maxSide
          }
        }
        const canvas = document.createElement('canvas')
        canvas.width = width
        canvas.height = height
        const ctx = canvas.getContext('2d')
        ctx.fillStyle = '#ffffff'
        ctx.fillRect(0, 0, width, height)
        ctx.drawImage(img, 0, 0, width, height)
        canvas.toBlob(
          (blob) => {
            if (!blob) {
              reject(new Error('图片压缩失败'))
              return
            }
            resolve(new File([blob], 'equipment.jpg', { type: 'image/jpeg' }))
          },
          'image/jpeg',
          0.8
        )
      }
      img.src = reader.result
    }
    reader.readAsDataURL(file)
  })
}

async function uploadPhotoFile(file) {
  if (!file) return
  const okType = /^image\/(jpeg|jpg|png|webp)$/i.test(file.type) || /\.(jpe?g|png|webp)$/i.test(file.name)
  if (!okType) {
    modalError.value = '仅支持 JPG、PNG、WEBP 格式的图片'
    return
  }
  photoUploading.value = true
  modalError.value = ''
  try {
    const compressed = await compressImageToJpeg(file)
    const fd = new FormData()
    fd.append('file', compressed)
    const uploaded = await api('/equipment/upload-photo', {
      method: 'POST',
      body: fd
    })
    form.value.photoPath = uploaded.photoPath
  } catch (e) {
    modalError.value = e.message || '上传设备照片失败'
  } finally {
    photoUploading.value = false
    if (photoInput.value) {
      photoInput.value.value = ''
    }
  }
}

async function handlePhotoSelected(event) {
  const file = event.target.files?.[0]
  await uploadPhotoFile(file)
}

function onPhotoDragEnter(event) {
  if (Array.from(event.dataTransfer?.types || []).includes('Files')) {
    photoDragDepth.value++
  }
}

function onPhotoDragOver(event) {
  if (event.dataTransfer) {
    event.dataTransfer.dropEffect = photoUploading.value ? 'none' : 'copy'
  }
}

function onPhotoDragLeave() {
  photoDragDepth.value = Math.max(0, photoDragDepth.value - 1)
}

async function onPhotoDrop(event) {
  photoDragDepth.value = 0
  if (photoUploading.value) return
  const file = event.dataTransfer?.files?.[0]
  await uploadPhotoFile(file)
}

async function saveEquipment() {
  if (!form.value.equipmentType.trim()) {
    modalError.value = '请填写或选择设备类型'
    return
  }
  busy.value = true
  modalError.value = ''
  notice.value = ''
  try {
    const payload = {
      equipmentCode: form.value.equipmentCode.trim() || null,
      equipmentType: form.value.equipmentType.trim(),
      photoPath: form.value.photoPath || null,
      remark: form.value.remark.trim() || null
    }
    if (editingId.value) {
      await api(`/equipment/${editingId.value}`, {
        method: 'PUT',
        body: JSON.stringify(payload)
      })
      notice.value = '设备信息已更新'
    } else {
      const created = await api('/equipment', {
        method: 'POST',
        body: JSON.stringify(payload)
      })
      notice.value = `已新增设备：${created.equipmentCode}`
    }
    closeActionModal()
    await loadList()
  } catch (e) {
    modalError.value = e.message || '保存设备失败'
  } finally {
    busy.value = false
  }
}

async function removeEquipment(item) {
  if (!window.confirm(`确定删除设备「${item.equipmentCode}（${item.equipmentType}）」吗？删除后借还记录与照片将一并清理。`)) {
    return
  }
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await api(`/equipment/${item.id}`, { method: 'DELETE' })
    notice.value = `已删除设备：${item.equipmentCode}`
    await loadList()
  } catch (e) {
    error.value = e.message || '删除设备失败'
  } finally {
    busy.value = false
  }
}

function openBorrow(item) {
  error.value = ''
  modalError.value = ''
  notice.value = ''
  borrowTarget.value = item
  borrowForm.value = { holderName: '', note: '' }
}

async function submitBorrow() {
  if (!borrowTarget.value) return
  const holderName = borrowForm.value.holderName.trim()
  if (!holderName) {
    modalError.value = '请输入使用人姓名'
    return
  }
  busy.value = true
  modalError.value = ''
  try {
    await api(`/equipment/${borrowTarget.value.id}/borrow`, {
      method: 'POST',
      body: JSON.stringify({
        holderName,
        note: borrowForm.value.note.trim() || null
      })
    })
    notice.value = `${borrowTarget.value.equipmentCode} 已借出给 ${holderName}`
    closeActionModal()
    await loadList()
  } catch (e) {
    modalError.value = e.message || '借出失败'
  } finally {
    busy.value = false
  }
}

function openReturn(item) {
  error.value = ''
  modalError.value = ''
  notice.value = ''
  returnTarget.value = item
  returnNote.value = ''
}

async function submitReturn() {
  if (!returnTarget.value) return
  busy.value = true
  modalError.value = ''
  try {
    await api(`/equipment/${returnTarget.value.id}/return`, {
      method: 'POST',
      body: JSON.stringify({
        note: returnNote.value.trim() || null
      })
    })
    notice.value = `${returnTarget.value.equipmentCode} 已归还入库`
    closeActionModal()
    await loadList()
  } catch (e) {
    modalError.value = e.message || '归还失败'
  } finally {
    busy.value = false
  }
}

async function openDetail(item) {
  detailTarget.value = item
  detailLogs.value = []
  detailLogsLoading.value = true
  detailQrSvg.value = ''
  try {
    const url = item.qrUrl || `${window.location.origin}/e/${item.qrToken}`
    detailQrSvg.value = await QRCode.toString(url, {
      type: 'svg',
      errorCorrectionLevel: 'M',
      margin: 2,
      color: { dark: '#000000', light: '#ffffff' }
    })
  } catch {
    detailQrSvg.value = ''
  }

  try {
    const data = await api(`/equipment/${item.id}/logs`)
    detailLogs.value = data.items || []
  } catch (e) {
    error.value = e.message || '加载借还记录失败'
  } finally {
    detailLogsLoading.value = false
  }
}

async function downloadQrPng(item) {
  const url = item.qrUrl || `${window.location.origin}/e/${item.qrToken}`
  const dataUrl = await QRCode.toDataURL(url, {
    width: 480,
    margin: 2,
    errorCorrectionLevel: 'M',
    color: { dark: '#000000', light: '#ffffff' }
  })
  const a = document.createElement('a')
  a.href = dataUrl
  a.download = `${item.equipmentCode}-${item.equipmentType}.png`
  document.body.appendChild(a)
  a.click()
  a.remove()
}

function openPrintSingle(item) {
  printItems.value = [item]
}

function openPrintBatch() {
  if (loading.value || filtersPending.value || listError.value || !selectedEquipmentList.value.length) return
  printItems.value = [...selectedEquipmentList.value]
}

onMounted(loadList)
onBeforeUnmount(() => {
  listGeneration++
  if (copiedCodeTimer) clearTimeout(copiedCodeTimer)
})
</script>

<template>
  <section class="eq-module">
    <div class="eq-stats">
      <button
        type="button"
        class="stat-card eq-stat-btn"
        :class="{ active: filters.status === '' }"
        @click="toggleQuickStatus('')"
      >
        <span>总设备</span>
        <b>{{ summary.total }}</b>
        <small>全部消防检测/维保仪器</small>
      </button>
      <button
        type="button"
        class="stat-card eq-stat-btn"
        :class="{ active: filters.status === 'AVAILABLE' }"
        @click="toggleQuickStatus('AVAILABLE')"
      >
        <span>可用</span>
        <b class="eq-num-ok">{{ summary.available }}</b>
        <small>点击筛选在库可用设备</small>
      </button>
      <button
        type="button"
        class="stat-card eq-stat-btn"
        :class="{ active: filters.status === 'IN_USE' }"
        @click="toggleQuickStatus('IN_USE')"
      >
        <span>使用中</span>
        <b class="eq-num-use">{{ summary.inUse }}</b>
        <small>点击筛选已借出设备</small>
      </button>
    </div>

    <p v-if="error" class="message error" role="alert">{{ error }}</p>
    <p v-if="notice" class="message success" role="status">{{ notice }}</p>

    <section class="panel eq-panel">
      <div class="eq-toolbar">
        <div class="eq-filters">
          <input
            v-model="filters.q"
            type="search"
            placeholder="搜索编号 / 设备类型 / 使用人…"
            @keyup.enter="applyFiltersAndLoad"
          >
          <SearchSelect v-model="filters.type" class="eq-type-filter" @change="applyFiltersAndLoad" empty-label="全部类型" aria-label="全部类型" preserve-type placeholder="全部类型" :options="typeOptions.map(t=>({id:t,name:t}))"/>
          <select v-model="filters.status" class="m-desktop-only" @change="applyFiltersAndLoad">
            <option value="">全部状态</option>
            <option value="AVAILABLE">可用</option>
            <option value="IN_USE">使用中</option>
          </select>
          <button type="button" class="secondary-button" :disabled="loading" @click="applyFiltersAndLoad">搜索</button>
          <button v-if="filterQuery" type="button" class="secondary-button eq-clear" @click="clearFilters">清除筛选</button>
        </div>

        <div class="m-only eq-mobile-pills">
          <div class="m-filter-pills" role="tablist" aria-label="设备状态筛选">
            <button type="button" class="m-filter-pill" :class="{ active: filters.status === '' }" @click="toggleQuickStatus('')">全部 ({{ summary.total }})</button>
            <button type="button" class="m-filter-pill" :class="{ active: filters.status === 'AVAILABLE' }" @click="toggleQuickStatus('AVAILABLE')">可用 ({{ summary.available }})</button>
            <button type="button" class="m-filter-pill" :class="{ active: filters.status === 'IN_USE' }" @click="toggleQuickStatus('IN_USE')">使用中 ({{ summary.inUse }})</button>
          </div>
        </div>

        <div class="eq-actions">
          <button
            v-if="selectedIds.length > 0 && !loading && !filtersPending && !listError"
            type="button"
            class="secondary-button"
            @click="openPrintBatch"
          >
            <svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"><path d="M6 8V3h12v5M6 17H3V8h18v9h-3M6 14h12v7H6zM16 11h2"/></svg>
            批量打印二维码（已选 {{ selectedEquipmentList.length }} 台）
          </button>
          <button type="button" class="primary-button" @click="openCreate">
            <span>＋ 新增设备</span>
          </button>
        </div>
      </div>

      <div v-if="listError" class="message error" role="alert">
        设备列表加载失败：{{ listError }}
        <button type="button" class="secondary-button" @click="applyFiltersAndLoad">重试</button>
      </div>
      <p v-else-if="filtersPending" class="muted" role="status">筛选条件已修改，请点击搜索。</p>

      <div v-if="items.length" class="eq-selection-toolbar" role="group" aria-label="设备选择范围">
        <p class="eq-selection-summary" role="status">
          当前页已选 {{ pageSelectedCount }} / {{ pagedItems.length }} 台
          <span v-if="selectedIds.length">；当前筛选范围已选 {{ selectedEquipmentList.length }} / {{ items.length }} 台</span>
          <span v-else>；表格全选默认只作用于当前页</span>
        </p>
        <div class="eq-selection-actions">
          <button type="button" class="secondary-button eq-mobile-select-page" :disabled="loading" @click="toggleSelectPage">
            {{ pageAllSelected ? '取消选择本页' : '选择本页设备' }}
          </button>
          <button
            v-if="items.length > pagedItems.length && !allResultsSelected"
            type="button"
            class="secondary-button"
            :disabled="loading"
            @click="toggleSelectAllResults"
          >
            选中全部 {{ items.length }} 台筛选结果
          </button>
          <button
            v-else-if="allResultsSelected && items.length > pagedItems.length"
            type="button"
            class="secondary-button"
            :disabled="loading"
            @click="toggleSelectAllResults"
          >
            取消选中全部 {{ items.length }} 台筛选结果
          </button>
          <button v-if="selectedIds.length" type="button" class="secondary-button" :disabled="loading" @click="clearSelection">
            清除已选设备
          </button>
        </div>
      </div>

      <div class="table-wrap m-desktop-only">
        <table>
          <thead>
            <tr>
              <th class="eq-col-check">
                <input
                  type="checkbox"
                  :checked="pageAllSelected"
                  :indeterminate="pagePartiallySelected"
                  :aria-checked="pagePartiallySelected ? 'mixed' : String(pageAllSelected)"
                  :disabled="!pagedItems.length || loading"
                  :aria-label="pageAllSelected ? '取消选择本页设备' : '选择本页设备'"
                  @change="toggleSelectPage"
                >
              </th>
              <th>照片</th>
              <th>设备编号</th>
              <th>设备类型</th>
              <th>使用状态</th>
              <th>备注</th>
              <th class="eq-col-action">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading && !items.length">
              <td colspan="7" class="empty">正在加载设备台账…</td>
            </tr>
            <tr v-else-if="!items.length && !listError && !filtersPending">
              <td colspan="7" class="empty">暂无符合条件的设备记录</td>
            </tr>
            <tr v-for="item in pagedItems" :key="item.id">
              <td class="eq-col-check">
                <input
                  type="checkbox"
                  :checked="selectedIds.includes(item.id)"
                  :disabled="loading"
                  :aria-label="'选择 ' + item.equipmentCode"
                  @change="toggleSelectOne(item.id)"
                >
              </td>
              <td>
                <button
                  v-if="item.photoPath"
                  type="button"
                  class="eq-thumb-btn"
                  title="查看大图"
                  @click="previewPhotoItem = item"
                >
                  <img :src="photoSrc(item)" :alt="item.equipmentCode">
                </button>
                <span v-else class="eq-thumb-empty">无图</span>
              </td>
              <td>
                <button
                  type="button"
                  class="eq-code-btn"
                  title="点击复制编号"
                  @click="copyCode(item.equipmentCode)"
                >
                  {{ item.equipmentCode }}
                </button>
              </td>
              <td><strong>{{ item.equipmentType }}</strong></td>
              <td>
                <div class="eq-status-cell">
                  <span
                    class="eq-badge"
                    :class="item.status === 'IN_USE' ? 'in-use' : 'available'"
                  >
                    {{ item.status === 'IN_USE' ? `${item.currentHolderName} 使用中` : '可用' }}
                  </span>
                  <small v-if="item.status === 'IN_USE' && item.borrowedAt" class="eq-borrow-time">
                    {{ formatTime(item.borrowedAt) }}
                  </small>
                </div>
              </td>
              <td class="eq-remark-cell">{{ item.remark || '—' }}</td>
              <td class="eq-col-action">
                <div class="eq-row-actions">
                  <button
                    v-if="item.status === 'AVAILABLE'"
                    type="button"
                    class="eq-op-btn primary"
                    @click="openBorrow(item)"
                  >
                    借出
                  </button>
                  <button
                    v-else
                    type="button"
                    class="eq-op-btn return"
                    @click="openReturn(item)"
                  >
                    归还
                  </button>
                  <button type="button" class="eq-op-btn" @click="openPrintSingle(item)">二维码</button>
                  <button type="button" class="eq-op-btn" @click="openDetail(item)">详情/记录</button>
                  <button type="button" class="eq-op-btn" @click="openEdit(item)">编辑</button>
                  <button type="button" class="eq-op-btn danger" @click="removeEquipment(item)">删除</button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <!-- Mobile Card List (< 768px) -->
      <div class="m-only">
        <div v-if="loading && !items.length" class="empty">正在加载设备台账…</div>
        <div v-else-if="!items.length && !listError && !filtersPending" class="empty">暂无符合条件的设备记录</div>
        <div v-else class="m-card-list">
          <article v-for="item in pagedItems" :key="'m-'+item.id" class="m-card eq-m-card">
            <div class="m-card-head">
              <div class="m-card-title-wrap">
                <input
                  type="checkbox"
                  class="eq-m-check"
                  :checked="selectedIds.includes(item.id)"
                  :disabled="loading"
                  :aria-label="'选择 ' + item.equipmentCode"
                  @change="toggleSelectOne(item.id)"
                >
                <button
                  v-if="item.photoPath"
                  type="button"
                  class="eq-thumb-btn"
                  title="查看大图"
                  @click="previewPhotoItem = item"
                >
                  <img :src="photoSrc(item)" :alt="item.equipmentCode">
                </button>
                <h4 class="m-card-title">{{ item.equipmentType }}</h4>
              </div>
              <span
                class="eq-badge"
                :class="item.status === 'IN_USE' ? 'in-use' : 'available'"
              >
                {{ item.status === 'IN_USE' ? `${item.currentHolderName} 使用中` : '可用' }}
              </span>
            </div>

            <div class="m-card-subrow">
              <button
                type="button"
                class="m-card-code"
                :class="{ copied: copiedCode === item.equipmentCode }"
                @click="copyCode(item.equipmentCode)"
              >
                <span>{{ item.equipmentCode }}</span>
                <small>{{ copiedCode === item.equipmentCode ? '已复制' : '复制' }}</small>
              </button>
              <button type="button" class="eq-m-detail-link" @click="openDetail(item)">详情 / 记录 ›</button>
            </div>

            <div class="m-card-grid">
              <div class="m-card-kv">
                <span>{{ item.status === 'IN_USE' ? '当前使用人' : '在库状态' }}</span>
                <b>{{ item.status === 'IN_USE' ? item.currentHolderName : '在库可用' }}</b>
              </div>
              <div class="m-card-kv">
                <span>{{ item.status === 'IN_USE' && item.borrowedAt ? '借出时间' : '备注' }}</span>
                <b>{{ item.status === 'IN_USE' && item.borrowedAt ? formatTime(item.borrowedAt) : (item.remark || '—') }}</b>
              </div>
              <div v-if="item.status === 'IN_USE' && item.remark" class="m-card-kv full">
                <span>备注</span>
                <b>{{ item.remark }}</b>
              </div>
            </div>

            <div class="m-card-actions">
              <button
                v-if="item.status === 'AVAILABLE'"
                type="button"
                class="m-btn-primary"
                @click="openBorrow(item)"
              >
                借出
              </button>
              <button
                v-else
                type="button"
                class="m-btn-return"
                @click="openReturn(item)"
              >
                归还
              </button>
              <button type="button" class="secondary-button" @click="openPrintSingle(item)">二维码</button>
              <button type="button" class="secondary-button" @click="openEdit(item)">编辑</button>
              <button type="button" class="m-btn-danger" @click="removeEquipment(item)">删除</button>
            </div>
          </article>
        </div>
      </div>

      <TablePager v-model:page="eqPage" v-model:page-size="eqPageSize" :total="items.length" label="设备列表分页"/>
    </section>

    <!-- 新建 / 编辑设备弹窗 -->
    <ModalDialog
      v-if="formModalOpen"
      :title="editingId ? '编辑设备' : '新增设备'"
      :busy="busy || photoUploading"
      @close="closeActionModal"
    >
      <p v-if="modalError" class="message error eq-modal-error" role="alert">{{ modalError }}</p>
      <form id="eq-equipment" novalidate class="eq-modal-form" @submit.prevent="saveEquipment">
        <label>
          设备编号
          <input
            v-model="form.equipmentCode"
            type="text"
            maxlength="32"
            placeholder="留空由系统自动分配 ZJXFGJ-XXX"
          >
        </label>

        <label>
          设备类型 *
          <input
            v-model="form.equipmentType"
            type="text"
            required
            maxlength="64"
            autocomplete="off"
            placeholder="直接输入设备类型"
            @focus="showTypes = false"
          >
        </label>

        <div class="eq-type-picker">
          <button type="button" class="secondary-button" :aria-expanded="showTypes" @click="typeQuery=''; showTypes = !showTypes">
            {{ showTypes ? '收起常用类型' : '选择常用类型' }}
          </button>
          <div v-if="showTypes" class="eq-preset-chips">
            <input v-model="typeQuery" type="search" @keydown.enter.prevent placeholder="筛选常用类型" aria-label="筛选常用类型">
            <button v-for="t in matchingTypes" :key="t" type="button" class="eq-chip"
              :class="{ active: form.equipmentType === t }"
              @click="form.equipmentType = t; showTypes = false">{{ t }}</button>
            <small v-if="!matchingTypes.length">未找到常用类型，可在上方直接输入。</small>
          </div>
        </div>

        <div
          class="eq-photo-field"
          @dragenter.prevent.stop="onPhotoDragEnter"
          @dragover.prevent.stop="onPhotoDragOver"
          @dragleave.prevent.stop="onPhotoDragLeave"
          @drop.prevent.stop="onPhotoDrop"
        >
          <span class="eq-field-label">设备照片（支持点击或拖放图片，自动压缩后上传）</span>
          <input
            ref="photoInput"
            type="file"
            accept="image/jpeg,image/png,image/webp"
            class="eq-hidden-input"
            @change="handlePhotoSelected"
          >
          <div v-if="form.photoPath" class="eq-photo-upload-row eq-photo-drop-active" :class="{ dragging: photoDragging }">
            <div class="eq-photo-preview">
              <img :src="`${API_BASE}/public/equipment/photos/${encodeURIComponent(form.photoPath)}`" alt="设备预览">
            </div>
            <div class="eq-photo-btns">
              <button
                type="button"
                class="secondary-button"
                :disabled="photoUploading"
                @click="photoInput?.click()"
              >
                {{ photoUploading ? '正在压缩上传…' : '更换照片' }}
              </button>
              <button
                type="button"
                class="secondary-button"
                :disabled="photoUploading"
                @click="form.photoPath = ''"
              >
                清除
              </button>
            </div>
            <small class="eq-photo-drop-hint">{{ photoDragging ? '松开即可替换照片' : '也可直接拖放新图片到此处替换' }}</small>
          </div>
          <button
            v-else
            type="button"
            class="eq-photo-dropzone"
            :class="{ dragging: photoDragging }"
            :disabled="photoUploading"
            @click="photoInput?.click()"
          >
            <span class="eq-dropzone-icon" aria-hidden="true"><svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"><path d="M3 7h4l2-3h6l2 3h4v13H3z"/><circle cx="12" cy="13" r="4"/></svg></span>
            <span class="eq-dropzone-copy">
              <strong>{{ photoUploading ? '正在压缩上传…' : (photoDragging ? '松开即可上传照片' : '点击选择或拖放设备照片') }}</strong>
              <small>支持 JPG、PNG、WEBP，自动压缩至 1280px 以内</small>
            </span>
          </button>
          <button type="button" class="secondary-button eq-camera" :disabled="busy || photoUploading" @click="cameraOpen = true">拍摄设备照片</button>
        </div>

        <label>
          备注（选填）
          <input
            v-model="form.remark"
            type="text"
            maxlength="255"
            placeholder="用于区分同类型多台设备（如：一楼工具柜、高精度款）"
          >
        </label>
      </form>

      <template #footer>
        <footer class="eq-modal-footer">
          <button type="button" class="secondary-button" :disabled="busy || photoUploading" @click="closeActionModal">取消</button>
          <button type="submit" form="eq-equipment" class="primary-button" :disabled="busy || photoUploading">
            {{ busy ? '正在保存…' : '保存' }}
          </button>
        </footer>
      </template>
    </ModalDialog>

    <CameraCaptureModal
      v-if="cameraOpen"
      label="设备照片"
      :max-count="1"
      :multiple="false"
      @capture="files => uploadPhotoFile(files[0])"
      @fallback="fallbackPhoto"
      @close="cameraOpen = false"
    />

    <!-- 借出弹窗 -->
    <ModalDialog
      v-if="borrowTarget"
      :title="`借出设备：${borrowTarget.equipmentCode}`"
      :description="`${borrowTarget.equipmentType}${borrowTarget.remark ? ' · ' + borrowTarget.remark : ''}`"
      :busy="busy"
      @close="closeActionModal"
    >
      <p v-if="modalError" class="message error eq-modal-error" role="alert">{{ modalError }}</p>
      <form id="eq-borrow" novalidate class="eq-modal-form" @submit.prevent="submitBorrow">
        <label>
          使用人姓名 *
          <SearchSelect v-model="borrowForm.holderName" free-text required :maxlength="32"
            placeholder="输入或选择使用人" aria-label="使用人姓名" :options="historyHolders.map(h=>({id:h,name:h}))"/>
        </label>

        <label>
          用途备注（选填）
          <input
            v-model="borrowForm.note"
            type="text"
            maxlength="255"
            placeholder="例如：XX大楼消防检测"
          >
        </label>
      </form>

      <template #footer>
        <footer class="eq-modal-footer">
          <button type="button" class="secondary-button" :disabled="busy" @click="closeActionModal">取消</button>
          <button type="submit" form="eq-borrow" class="primary-button" :disabled="busy">
            {{ busy ? '正在提交…' : '确认借出' }}
          </button>
        </footer>
      </template>
    </ModalDialog>

    <!-- 归还弹窗 -->
    <ModalDialog
      v-if="returnTarget"
      :title="`归还设备：${returnTarget.equipmentCode}`"
      :description="`${returnTarget.equipmentType} · 当前使用人：${returnTarget.currentHolderName || '未知'}`"
      :busy="busy"
      @close="closeActionModal"
    >
      <p v-if="modalError" class="message error eq-modal-error" role="alert">{{ modalError }}</p>
      <form id="eq-return" novalidate class="eq-modal-form" @submit.prevent="submitReturn">
        <p class="eq-return-notice">
          确认将 <strong>{{ returnTarget.equipmentCode }}</strong>（当前使用人：<strong>{{ returnTarget.currentHolderName }}</strong>）归还入库吗？
        </p>
        <label>
          归还备注（选填）
          <input
            v-model="returnNote"
            type="text"
            maxlength="255"
            placeholder="例如：设备完好"
          >
        </label>
      </form>

      <template #footer>
        <footer class="eq-modal-footer">
          <button type="button" class="secondary-button" :disabled="busy" @click="closeActionModal">取消</button>
          <button type="submit" form="eq-return" class="primary-button" :disabled="busy">
            {{ busy ? '正在归还…' : '确认归还' }}
          </button>
        </footer>
      </template>
    </ModalDialog>

    <!-- 详情与借还记录弹窗 -->
    <ModalDialog
      v-if="detailTarget"
      :title="`${detailTarget.equipmentCode} · ${detailTarget.equipmentType}`"
      wide
      @close="detailTarget = null"
    >
      <div class="eq-detail-body">
        <div class="eq-detail-top">
          <div class="eq-detail-photo">
            <img v-if="detailTarget.photoPath" :src="photoSrc(detailTarget)" :alt="detailTarget.equipmentCode">
            <div v-else class="eq-detail-photo-empty">暂无设备实拍图</div>
          </div>

          <div class="eq-detail-qr-card">
            <div class="eq-detail-qr-svg" v-html="detailQrSvg"></div>
            <small class="eq-detail-qr-url">{{ detailTarget.qrUrl }}</small>
            <div class="eq-detail-qr-actions">
              <button type="button" class="secondary-button" @click="openPrintSingle(detailTarget)">打印贴纸</button>
              <button type="button" class="secondary-button" @click="downloadQrPng(detailTarget)">下载 PNG</button>
            </div>
          </div>
        </div>

        <div class="eq-detail-meta">
          <span>状态：<strong>{{ detailTarget.status === 'IN_USE' ? `${detailTarget.currentHolderName} 使用中` : '可用' }}</strong></span>
          <span v-if="detailTarget.borrowedAt">借出时间：{{ formatTime(detailTarget.borrowedAt) }}</span>
          <span v-if="detailTarget.remark">备注：{{ detailTarget.remark }}</span>
        </div>

        <div class="eq-detail-logs">
          <h4>借还记录</h4>
          <p v-if="detailLogsLoading" class="muted">正在加载记录…</p>
          <p v-else-if="!detailLogs.length" class="muted">暂无借还流水记录</p>
          <div v-else class="eq-timeline">
            <div v-for="log in detailLogs" :key="log.id" class="eq-timeline-row">
              <span class="eq-badge" :class="log.action === 'BORROW' ? 'in-use' : 'available'">
                {{ log.action === 'BORROW' ? '借出' : '归还' }}
              </span>
              <strong>{{ log.holderName }}</strong>
              <span v-if="log.note" class="eq-timeline-note">{{ log.note }}</span>
              <small class="eq-timeline-op">{{ log.operatorName || '系统' }}</small>
              <small class="eq-timeline-time">{{ formatTime(log.operatedAt) }}</small>
            </div>
          </div>
        </div>
      </div>
    </ModalDialog>

    <!-- 大图预览弹窗 -->
    <ModalDialog
      v-if="previewPhotoItem"
      :title="`${previewPhotoItem.equipmentCode} · ${previewPhotoItem.equipmentType}`"
      @close="previewPhotoItem = null"
    >
      <div class="eq-big-photo-wrap">
        <img :src="photoSrc(previewPhotoItem)" :alt="previewPhotoItem.equipmentCode">
      </div>
    </ModalDialog>

    <!-- A4 二维码打印弹窗 -->
    <EquipmentQrPrintModal
      v-if="printItems.length"
      :items="printItems"
      @close="printItems = []"
    />
  </section>
</template>

<style scoped>
.eq-module {
  font-variant-numeric: tabular-nums;
  display: grid;
  gap: 18px;
}

.eq-stats {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}

.eq-stat-btn {
  text-align: left;
  cursor: pointer;
  border: 1px solid var(--erp-border);
  transition: border-color 0.2s, box-shadow 0.2s, transform 0.2s;
}

.eq-stat-btn.active {
  border-color: var(--erp-accent);
  box-shadow: 0 0 0 3px var(--erp-accent-soft);
}

.eq-num-ok {
  color: var(--erp-success) !important;
}

.eq-num-use {
  color: var(--erp-accent) !important;
}

.eq-panel {
  padding: 20px;
}

.eq-selection-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
  flex-wrap: wrap;
  margin: 12px 0;
  padding: 10px 12px;
  border: 1px solid var(--erp-border);
  border-radius: 10px;
  background: var(--erp-subtle);
}

.eq-selection-summary {
  margin: 0;
  color: var(--erp-muted);
  font-size: 12px;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
}

.eq-selection-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.eq-selection-actions button {
  min-height: 36px;
}

.eq-mobile-select-page {
  display: none;
}

.eq-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}

.eq-filters {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.eq-camera { display: none; }
@media (pointer: coarse), (max-width: 767px) {
  .eq-camera { display: inline-flex; min-height: 44px; }
}

.eq-modal-error {
  position: sticky;
  top: 0;
  z-index: 1;
  background: var(--erp-danger-soft);
  color: var(--erp-danger);
}

.eq-filters > input,
.eq-filters > select,
.eq-filters > button,
.eq-type-filter :deep(.search-select-control) {
  box-sizing: border-box;
  height: var(--eq-control-height, 38px);
  min-height: var(--eq-control-height, 38px);
  border-color: var(--erp-control-border);
  border-radius: 8px;
}

.eq-type-filter{max-width:180px}
.eq-type-filter :deep(.search-select-control input) {
  height: 100%;
  min-height: 0;
  padding-block: 0 !important;
}
.eq-filters input,
.eq-filters select {
  border: 1px solid var(--erp-control-border);
  border-radius: 8px;
  padding: 9px 12px;
  font-size: 13px;
}

.eq-filters input {
  min-width: 220px;
}

.eq-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.eq-col-check {
  width: 36px;
  text-align: center;
}

.eq-thumb-btn {
  width: 44px;
  height: 44px;
  padding: 0;
  border: 1px solid var(--erp-border);
  border-radius: 8px;
  overflow: hidden;
  background: var(--erp-subtle);
  display: block;
}

.eq-thumb-btn img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.eq-thumb-empty {
  display: inline-grid;
  place-items: center;
  width: 44px;
  height: 44px;
  border-radius: 8px;
  border: 1px dashed var(--erp-border);
  color: var(--erp-muted);
  font-size: 10px;
}

.eq-code-btn {
  border: 0;
  background: var(--erp-subtle);
  color: var(--erp-text);
  padding: 4px 9px;
  border-radius: 7px;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-weight: 700;
  font-size: 12px;
}

.eq-code-btn:hover {
  background: var(--erp-accent-soft);
  color: var(--erp-accent);
}

.eq-status-cell {
  display: grid;
  gap: 4px;
  justify-items: start;
}

.eq-badge {
  display: inline-flex;
  align-items: center;
  padding: 3px 10px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
}

.eq-badge.available {
  background: var(--erp-success-soft);
  color: var(--erp-success);
}

.eq-badge.in-use {
  background: var(--erp-accent-soft);
  color: var(--erp-accent);
}

.eq-borrow-time {
  font-size: 11px;
  color: var(--erp-muted);
}

.eq-remark-cell {
  max-width: 220px;
  white-space: normal;
  line-height: 1.4;
}

.eq-row-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.eq-op-btn {
  border: 1px solid var(--erp-border);
  background: var(--erp-surface);
  color: var(--erp-text);
  border-radius: 7px;
  padding: 5px 10px;
  font-size: 12px;
}

.eq-op-btn.primary {
  border-color: var(--erp-accent);
  background: var(--erp-accent-soft);
  color: var(--erp-accent);
  font-weight: 600;
}

.eq-op-btn.return {
  border-color: var(--erp-success);
  background: var(--erp-success-soft);
  color: var(--erp-success);
  font-weight: 600;
}

.eq-op-btn.danger {
  color: var(--erp-danger);
}

.eq-modal-form {
  padding: 20px 24px;
  display: grid;
  gap: 14px;
}

.eq-modal-form label {
  display: grid;
  gap: 7px;
  font-size: 12px;
  font-weight: 600;
  color: var(--erp-muted);
}

.eq-modal-form input {
  width: 100%;
  border: 1px solid var(--erp-border);
  border-radius: 10px;
  padding: 10px 12px;
  font-size: 14px;
}

.eq-type-picker .eq-preset-chips {
  margin-top: 8px;
  max-height: min(160px, 24dvh);
  overflow-y: auto;
  overscroll-behavior: contain;
}
.eq-type-picker .eq-chip { min-height: 40px; font-size: 13px; }
.eq-preset-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.eq-chip {
  border: 1px solid var(--erp-border);
  background: var(--erp-subtle);
  color: var(--erp-muted);
  border-radius: 999px;
  padding: 4px 10px;
  font-size: 11px;
}

.eq-chip.active {
  border-color: var(--erp-accent);
  background: var(--erp-accent-soft);
  color: var(--erp-accent);
  font-weight: 600;
}

.eq-photo-field {
  display: grid;
  gap: 8px;
}

.eq-field-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--erp-muted);
}

.eq-photo-upload-row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.eq-photo-preview {
  width: 84px;
  height: 84px;
  border-radius: 10px;
  overflow: hidden;
  border: 1px solid var(--erp-border);
}

.eq-photo-preview img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.eq-photo-btns {
  display: flex;
  gap: 8px;
}

.eq-col-action {
  position: sticky;
  right: 0;
  background: var(--erp-surface);
  white-space: nowrap;
  z-index: 1;
  box-shadow: -6px 0 12px -10px var(--erp-border);
}

th.eq-col-action {
  background: var(--erp-subtle);
  z-index: 2;
}

tbody tr:hover .eq-col-action {
  background: var(--erp-subtle);
}

.eq-photo-drop-active {
  padding: 10px 12px;
  border: 1.5px dashed var(--erp-border);
  border-radius: 12px;
  background: var(--erp-subtle);
  transition: border-color 0.2s, background 0.2s;
}

.eq-photo-drop-active.dragging {
  border-color: var(--erp-accent);
  background: var(--erp-accent-soft);
}

.eq-photo-drop-hint {
  width: 100%;
  font-size: 11px;
  color: var(--erp-muted);
}

.eq-photo-dropzone {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px;
  border: 1.5px dashed var(--erp-border);
  border-radius: 14px;
  background: var(--erp-subtle);
  color: var(--erp-text);
  text-align: left;
  transition: border-color 0.2s, background 0.2s, transform 0.2s;
}

.eq-photo-dropzone:not(:disabled):hover,
.eq-photo-dropzone.dragging:not(:disabled) {
  border-color: var(--erp-accent);
  background: var(--erp-accent-soft);
}

.eq-photo-dropzone.dragging:not(:disabled) {
  transform: scale(1.01);
}

.eq-dropzone-icon {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  background: var(--erp-accent-soft);
  display: grid;
  place-items: center;
  font-size: 20px;
  flex-shrink: 0;
}

.eq-dropzone-copy {
  display: grid;
  gap: 3px;
}

.eq-dropzone-copy strong {
  font-size: 13px;
}

.eq-dropzone-copy small {
  font-size: 11px;
  color: var(--erp-muted);
}

.eq-hidden-input {
  display: none;
}

.eq-modal-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding: 14px 24px;
  border-top: 1px solid var(--erp-border);
  background: var(--erp-surface);
}

.eq-return-notice {
  margin: 0;
  font-size: 14px;
  line-height: 1.6;
}

.eq-detail-body {
  padding: 20px 24px;
  display: grid;
  gap: 16px;
}

.eq-detail-top {
  display: grid;
  grid-template-columns: 1fr 220px;
  gap: 16px;
}

.eq-detail-photo {
  min-height: 180px;
  max-height: 240px;
  border-radius: 12px;
  overflow: hidden;
  border: 1px solid var(--erp-border);
  background: var(--erp-subtle);
  display: flex;
  align-items: center;
  justify-content: center;
}

.eq-detail-photo img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.eq-detail-photo-empty {
  color: var(--erp-muted);
  font-size: 13px;
}

.eq-detail-qr-card {
  border: 1px solid var(--erp-border);
  border-radius: 12px;
  padding: 12px;
  display: grid;
  justify-items: center;
  gap: 8px;
  background: var(--erp-surface);
  color: var(--erp-text);
}

.eq-detail-qr-svg {
  background: white;
  padding: 6px;
  width: 140px;
  height: 140px;
}

.eq-detail-qr-svg :deep(svg) {
  width: 100%;
  height: 100%;
  display: block;
}

.eq-detail-qr-url {
  font-size: 10px;
  color: var(--erp-muted);
  word-break: break-all;
  text-align: center;
}

.eq-detail-qr-actions {
  display: flex;
  gap: 6px;
}

.eq-detail-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  font-size: 13px;
  padding: 10px 14px;
  border-radius: 10px;
  background: var(--erp-subtle);
}

.eq-detail-logs h4 {
  margin: 0 0 10px;
  font-size: 14px;
}

.eq-timeline {
  display: grid;
  gap: 8px;
  max-height: 240px;
  overflow-y: auto;
}

.eq-timeline-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding: 8px 10px;
  border-radius: 8px;
  border: 1px solid var(--erp-border);
  font-size: 12px;
}

.eq-timeline-note {
  color: var(--erp-muted);
}

.eq-timeline-op {
  margin-left: auto;
  color: var(--erp-muted);
}

.eq-timeline-time {
  color: var(--erp-muted);
}

.eq-big-photo-wrap {
  padding: 16px;
  display: flex;
  justify-content: center;
}

.eq-big-photo-wrap img {
  max-width: 100%;
  max-height: 70dvh;
  border-radius: 10px;
}

@media (max-width: 767.98px) {
  .eq-module {
    grid-template-columns: minmax(0, 1fr);
    gap: 12px;
    min-width: 0;
    max-width: 100%;
  }

  .eq-stats {
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 8px;
    min-width: 0;
    max-width: 100%;
  }

  .eq-stat-btn {
    min-width: 0;
    padding: 10px 8px;
    gap: 4px;
  }

  .eq-stat-btn span {
    font-size: 11px;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  .eq-stat-btn b {
    font-size: 20px;
  }

  .eq-stat-btn small {
    display: none;
  }

  .eq-panel {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    padding: 12px;
    min-width: 0;
    max-width: 100%;
  }

  .eq-toolbar {
    flex-direction: column;
    align-items: stretch;
    gap: 10px;
    min-width: 0;
    max-width: 100%;
  }

  .eq-clear { grid-column: 1 / -1; }
  .eq-filters {
    --eq-control-height: 44px;
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    width: 100%;
    min-width: 0;
  }

  .eq-type-filter{grid-column:1/-1;grid-row:2;max-width:none}
  .eq-filters input {
    min-width: 0;
    width: 100%;
    box-sizing: border-box;
  }

  .eq-mobile-pills {
    width: 100%;
    min-width: 0;
    max-width: 100%;
  }

  .eq-selection-toolbar {
    align-items: stretch;
    flex-direction: column;
    gap: 8px;
    margin: 10px 0;
    padding: 10px;
  }

  .eq-selection-actions {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(0, 1fr));
    width: 100%;
  }

  .eq-selection-actions button {
    min-width: 0;
    min-height: 44px;
  }

  .eq-mobile-select-page {
    display: inline-flex;
  }

  .eq-actions {
    width: 100%;
    min-width: 0;
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 8px;
  }

  .eq-actions button {
    width: 100%;
    justify-content: center;
  }

  .eq-m-check {
    width: 20px;
    height: 20px;
    flex-shrink: 0;
    margin: 0;
  }

  .eq-m-detail-link {
    border: 0;
    background: transparent;
    color: var(--erp-accent);
    font-size: 13px;
    font-weight: 600;
    padding: 6px 4px;
    min-height: 36px;
  }

  .eq-modal-form,
  .eq-detail-body {
    padding: 16px;
  }

  .eq-modal-footer {
    padding: 12px 16px calc(12px + env(safe-area-inset-bottom, 0px));
    gap: 8px;
  }

  .eq-modal-footer button {
    flex: 1 1 0;
    min-height: 44px;
    justify-content: center;
  }

  .eq-detail-top {
    grid-template-columns: 1fr;
  }

  .eq-detail-qr-actions {
    width: 100%;
  }

  .eq-detail-qr-actions button {
    flex: 1 1 0;
    min-height: 44px;
    justify-content: center;
  }
}
</style>
