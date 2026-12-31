<script setup>
import SearchSelect from './SearchSelect.vue'
import { computed, onBeforeUnmount, ref } from 'vue'

const systems = [
  '火灾自动报警系统', '消防给水系统', '消火栓系统', '自动喷水灭火系统',
  '防烟排烟系统', '消防应急照明和疏散指示系统', '防火分隔设施',
  '电气火灾监控系统', '消防电源监控系统', '火灾警报和消防应急广播系统',
  '消防专用电话系统', '消防电梯', '消防供配电设施', '建筑灭火器', '其他'
]
const photos = ref([])
const template = ref(null)
const activeFilter = ref('全部')
const viewMode = ref('cards')
const busy = ref(false)
const focused = ref(null)
const error = ref('')
const notice = ref('')
const selectedCount = computed(() => photos.value.filter(p => p.selected).length)
const classifiedCount = computed(() => photos.value.filter(p => !!p.category).length)
const filtered = computed(() => photos.value.filter(p => activeFilter.value === '全部' ||
  (activeFilter.value === '未分类' ? !p.category : p.category === activeFilter.value)))
const displayedSystems = computed(() => systems.filter(s => activeFilter.value === s || photos.value.some(p => p.category === s)))
const maxPhotos = 300
const controller = new AbortController()
const vPreview = { mounted: el => el.showModal(), beforeUnmount: el => el.close() }
let photoId = 0

function addPhotos(event) {
  error.value = ''
  notice.value = ''
  const incoming = Array.from(event.target.files || [])
  const supported = incoming.filter(f => f.type === 'image/jpeg' || f.type === 'image/png')
  if (incoming.length !== supported.length) error.value = '已跳过非 JPG / PNG 格式的文件'
  if (photos.value.length + supported.length > maxPhotos) {
    error.value = '单批照片最多 300 张，请分批处理'
    event.target.value = ''
    return
  }
  for (const file of supported) photos.value.push({
    id: ++photoId, file, preview: URL.createObjectURL(file),
    category: '', selected: false
  })
  event.target.value = ''
}
function removePhoto(item) {
  URL.revokeObjectURL(item.preview)
  photos.value = photos.value.filter(p => p.id !== item.id)
  if (!filtered.value.length) activeFilter.value = '全部'
  if (focused.value?.id === item.id) focused.value = null
}
function clearPhotos() {
  error.value = ''
  photos.value.forEach(p => URL.revokeObjectURL(p.preview))
  photos.value = []
  focused.value = null
  activeFilter.value = '全部'
  notice.value = ''
}
function toggleVisible(checked) { filtered.value.forEach(p => { p.selected = checked }) }
function assignSelected(category) {
  if (!category || !selectedCount.value) return
  photos.value.forEach(p => {
    if (p.selected) { p.category = category; p.selected = false }
  })
  notice.value = '已完成批量分类'
}
function chooseTemplate(event) {
  const file = event.target.files?.[0]
  error.value = ''
  if (!file) return
  if (!file.name.toLowerCase().endsWith('.docx') || file.size > 25 * 1024 * 1024) {
    template.value = null
    error.value = '请上传 25MB 以内的 DOCX 报告'
    event.target.value = ''
    return
  }
  notice.value = ''
  template.value = file
}

function saveBlob(blob, name) {
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = name
  try { anchor.click() } finally { setTimeout(() => URL.revokeObjectURL(url), 1500) }
}
async function resizedForDocx(file) {
  // Reduce export size without changing the local originals.
  const bitmap = await createImageBitmap(file)
  try {
    const limit = 1500
    const scale = Math.min(1, limit / Math.max(bitmap.width, bitmap.height))
    const canvas = document.createElement('canvas')
    canvas.width = Math.max(1, Math.round(bitmap.width * scale))
    canvas.height = Math.max(1, Math.round(bitmap.height * scale))
    canvas.getContext('2d').drawImage(bitmap, 0, 0, canvas.width, canvas.height)
    const blob = await new Promise((resolve, reject) =>
      canvas.toBlob(result => result ? resolve(result) : reject(new Error('图片压缩失败')),
        'image/jpeg', .84))
    return new File([blob], file.name.replace(/\.(png|jpe?g)$/i, '') + '.jpg',
      { type: 'image/jpeg' })
  } finally { bitmap.close() }
}
async function exportDocx() {
  if (busy.value) return
  error.value = ''; notice.value = ''
  if (!template.value) { error.value = '请先选择要插入照片的 DOCX 报告'; return }
  if (!photos.value.length) { error.value = '请先导入现场照片'; return }
  if (classifiedCount.value !== photos.value.length) {
    error.value = '还有未分类照片，请完成一级分类后再生成报告'
    activeFilter.value = '未分类'
    return
  }
  busy.value = true
  try {
    const form = new FormData()
    form.append('template', template.value)
    for (const photo of photos.value) {
      if (controller.signal.aborted) return
      try { form.append('photos', await resizedForDocx(photo.file)) }
      catch { throw new Error('无法处理照片：' + photo.file.name + '，请检查图片后重试') }
    }
    form.append('categories', JSON.stringify(photos.value.map(p => p.category)))
    const token = sessionStorage.getItem('erp-next-token')
    const response = await fetch((import.meta.env.VITE_NEXT_API_BASE || '/next-api') + '/report-photos/docx', {
      method: 'POST', signal: controller.signal, headers: token ? { Authorization: 'Bearer ' + token } : {}, body: form
    })
    if (!response.ok) {
      const payload = await response.json().catch(() => ({}))
      throw new Error(payload.detail || payload.message || '生成失败（HTTP ' + response.status + '）')
    }
    const filename = template.value.name.replace(/\.docx$/i, '') + '-已整理照片.docx'
    const blob = await response.blob()
    if (controller.signal.aborted) return
    if (!blob.size || /html|json/i.test(blob.type)) throw new Error('未收到有效的 Word 文件，请重试')
    try { saveBlob(blob, filename) } catch { throw new Error('下载失败，请检查浏览器下载权限后重试') }
    notice.value = '照片已按系统分组写入新的 DOCX。请核对排版和报告内容后再正式使用。'
  } catch (e) { error.value = e.message || '生成失败，请重试' }
  finally { busy.value = false }
}
onBeforeUnmount(() => { controller.abort(); photos.value.forEach(p => URL.revokeObjectURL(p.preview)) })
</script>

<template>
  <section class="photo-workbench">
    <div class="pw-heading">
      <div><span class="pw-eyebrow">检测报告 · 照片工作台</span><h2>现场照片整理</h2>
        <p>批量预览并标记照片所属消防系统，再写入现有 Word 检测报告。</p></div>
    </div>

    <div class="pw-toolbar">
      <label class="pw-upload">＋ 导入照片<input :disabled="busy" hidden type="file" multiple accept="image/jpeg,image/png" @change="addPhotos"></label>
      <label class="pw-template">上传 DOCX 报告<input :disabled="busy" type="file" hidden accept=".docx,application/vnd.openxmlformats-officedocument.wordprocessingml.document" @change="chooseTemplate"></label>
      <span class="pw-template-name" :title="template?.name">{{ template?.name || '尚未选择报告模板' }}</span>
      <button type="button" class="pw-export" :disabled="busy || !photos.length" @click="exportDocx">{{ busy ? '正在处理图片…' : '生成 DOCX' }}</button>
    </div>

    <p class="pw-help">第一版会保留原 DOCX 内容，在文档末尾追加按消防系统分组的照片页；不会修改原文件。正式使用前请人工检查 Word 排版。</p>
    <p v-if="error" class="pw-alert pw-error" role="alert">{{ error }}</p>
    <p v-if="notice" class="pw-alert pw-success" role="status">{{ notice }}</p>

    <div class="pw-statline">
      <span>全部 {{ photos.length }} 张</span>
      <span>已分类 {{ classifiedCount }} 张</span>
      <span>待分类 {{ photos.length - classifiedCount }} 张</span>
      <span>已选择 {{ selectedCount }} 张</span>
    </div>

    <div class="pw-controls">
      <div class="pw-filter">
        <button v-for="filter in ['全部', '未分类', ...displayedSystems]" :key="filter" type="button"
          :class="{ chosen: activeFilter === filter }" @click="activeFilter = filter">{{ filter }}</button>
      </div>
      <div class="pw-actions">
        <button type="button" @click="toggleVisible(true)">全选当前</button>
        <button type="button" @click="toggleVisible(false)">取消选择</button>
        <button type="button" @click="viewMode = viewMode === 'cards' ? 'table' : 'cards'">{{ viewMode === 'cards' ? '表格视图' : '卡片视图' }}</button>
        <button type="button" class="danger" @click="clearPhotos" :disabled="busy || !photos.length">清空</button>
      </div>
    </div>

    <div v-if="selectedCount" class="pw-batch">
      <strong>已选 {{ selectedCount }} 张</strong>
      <label>设置所属系统
        <SearchSelect :disabled="busy" @change="assignSelected($event)" empty-label="选择系统批量分类…" aria-label="选择系统" preserve-type placeholder="选择系统批量分类…" :options="systems.map(s=>({id:s,name:s}))"/>
      </label>
    </div>

    <div v-if="!photos.length" class="pw-empty">
      <span>▧</span><h3>还没有现场照片</h3><p>选择多张 JPG / PNG 照片即可开始整理。不要求照片包含水印。</p>
    </div>
    <div v-else-if="!filtered.length" class="pw-empty"><p>当前分类下没有照片</p></div>
    <div v-else-if="viewMode === 'cards'" class="pw-grid">
      <article v-for="photo in filtered" :key="photo.id" class="pw-card" :class="{ selected: photo.selected }">
        <label class="pw-checkbox"><input type="checkbox" v-model="photo.selected" aria-label="选择照片"></label>
        <img :src="photo.preview" :alt="photo.file.name" loading="lazy" @click="focused = photo" title="点击放大预览" class="pw-zoomable">
        <div class="pw-card-body">
          <div class="pw-filename" :title="photo.file.name">{{ photo.file.name }}</div>
          <SearchSelect :disabled="busy" v-model="photo.category" :aria-label="'分类：'+photo.file.name" empty-label="未分类" preserve-type placeholder="未分类" :options="systems.map(s=>({id:s,name:s}))"/>
          <button class="pw-remove" :disabled="busy" type="button" @click="removePhoto(photo)">移除</button>
        </div>
      </article>
    </div>
    <div v-else class="pw-table-wrap">
      <table class="pw-table"><thead><tr><th>选择</th><th>预览</th><th>文件</th><th>消防系统</th><th>操作</th></tr></thead>
        <tbody><tr v-for="photo in filtered" :key="photo.id">
          <td><label class="pw-check"><input type="checkbox" v-model="photo.selected" aria-label="选择照片"></label></td>
          <td><img :src="photo.preview" :alt="photo.file.name" loading="lazy" @click="focused = photo" title="点击放大预览" class="pw-zoomable"></td><td>{{ photo.file.name }}</td>
          <td><SearchSelect :disabled="busy" v-model="photo.category" empty-label="未分类" aria-label="选择系统" preserve-type placeholder="未分类" :options="systems.map(s=>({id:s,name:s}))"/></td>
          <td><button class="pw-remove" :disabled="busy" type="button" @click="removePhoto(photo)">移除</button></td>
        </tr></tbody>
      </table>
    </div>
    <dialog v-if="focused" v-preview @cancel.prevent="focused = null" class="pw-lightbox" role="dialog" aria-modal="true" aria-label="查看原始照片" @click.self="focused = null">
      <div class="pw-lightbox-content">
        <div class="pw-lightbox-heading">
          <span :title="focused.file.name">{{ focused.file.name }}</span>
          <button type="button" @click="focused = null" aria-label="关闭图片预览">✕</button>
        </div>
        <img :src="focused.preview" :alt="focused.file.name">
        <label>所属系统
          <SearchSelect :disabled="busy" v-model="focused.category" empty-label="未分类" aria-label="选择系统" preserve-type placeholder="未分类" :options="systems.map(s=>({id:s,name:s}))"/>
        </label>
      </div>
    </dialog>
  </section>
</template>

<style scoped>
.photo-workbench{display:grid;gap:19px}.pw-heading h2{margin:5px 0;font-size:23px;color:var(--erp-text)}.pw-heading p,.pw-help{font-size:12px;color:var(--erp-muted);line-height:1.8;margin:4px 0}.pw-eyebrow{font-size:10px;letter-spacing:.15em;color:var(--erp-accent);font-weight:700}.pw-toolbar{display:flex;flex-wrap:wrap;gap:10px;align-items:center;padding:18px;background:var(--erp-surface);border:1px solid var(--erp-border);border-radius:14px}.pw-upload,.pw-template,.pw-export{border:1px solid var(--erp-control-border);border-radius:9px;padding:10px 14px;font-size:12px;cursor:pointer;white-space:nowrap}.pw-upload,.pw-export{background:var(--erp-accent);border-color:var(--erp-accent);color:var(--erp-on-accent);font-weight:700}.pw-template{background:var(--erp-subtle);color:var(--erp-muted)}.pw-export{margin-left:auto}.pw-export:disabled{opacity:.5;cursor:not-allowed}.pw-template-name{font-size:11px;color:var(--erp-muted);max-width:260px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.pw-statline{display:flex;flex-wrap:wrap;gap:8px}.pw-statline span{padding:9px 15px;background:var(--erp-surface);border:1px solid var(--erp-border);border-radius:10px;font-size:12px;color:var(--erp-muted)}.pw-controls,.pw-actions,.pw-filter{display:flex;gap:8px;flex-wrap:wrap;align-items:center}.pw-controls{justify-content:space-between}.pw-controls button,.pw-remove{background:var(--erp-surface);border:1px solid var(--erp-control-border);border-radius:8px;padding:8px 11px;color:var(--erp-muted);font-size:11px}.pw-filter button.chosen{color:var(--erp-accent);background:var(--erp-accent-soft);border-color:var(--erp-accent)}.pw-actions .danger,.pw-remove{color:var(--erp-danger)}.pw-batch{background:var(--erp-accent-soft);border:1px solid var(--erp-border);border-radius:10px;padding:12px 16px;display:flex;gap:16px;align-items:center;flex-wrap:wrap;font-size:12px;color:var(--erp-accent)}.pw-batch label{display:flex;align-items:center;gap:9px}.pw-batch select,.pw-card select,.pw-table select{min-width:0;width:100%;padding:8px;border:1px solid var(--erp-border);border-radius:7px;font:inherit;font-size:12px;background:var(--erp-surface);color:var(--erp-muted)}.pw-empty{background:var(--erp-surface);text-align:center;padding:65px 15px;border:1px dashed var(--erp-border);border-radius:14px;color:var(--erp-muted)}.pw-empty span{font-size:44px;color:var(--erp-muted)}.pw-empty h3{margin:8px 0;font-size:16px;color:var(--erp-muted)}.pw-empty p{font-size:12px}.pw-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(178px,1fr));gap:15px}.pw-card{background:var(--erp-surface);border:1px solid var(--erp-border);border-radius:12px;overflow:hidden;position:relative;min-width:0}.pw-card.selected{border-color:var(--erp-accent);box-shadow:0 0 0 2px var(--erp-accent-soft)}.pw-zoomable{cursor:zoom-in}.pw-card>img{width:100%;height:154px;object-fit:contain;background:var(--erp-subtle)}.pw-checkbox{position:absolute;top:9px;left:9px;background:var(--erp-surface);border-radius:6px;padding:5px;box-shadow:0 1px 7px var(--erp-border)}.pw-checkbox input{display:block}.pw-card-body{display:grid;gap:9px;padding:11px}.pw-filename{font-size:11px;color:var(--erp-text);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.pw-remove{justify-self:end;border:none}.pw-table-wrap{overflow:auto;background:var(--erp-surface);border-radius:12px;border:1px solid var(--erp-border)}.pw-table{width:100%;border-collapse:collapse}.pw-table td,.pw-table th{padding:10px;border-bottom:1px solid var(--erp-divider);text-align:left;font-size:11px}.pw-table img{height:70px;width:95px;object-fit:contain;background:var(--erp-subtle)}.pw-table select{min-width:190px}.pw-alert{padding:12px 14px;font-size:12px;border-radius:8px}.pw-error{background:var(--erp-danger-soft);color:var(--erp-danger)}.pw-success{background:var(--erp-success-soft);color:var(--erp-success)}@media(max-width:650px){.pw-export{margin-left:0}.pw-toolbar>*{flex:1}.pw-template-name{flex-basis:100%}}
.pw-lightbox{position:fixed;inset:0;width:100%;height:100%;max-width:none;max-height:none;box-sizing:border-box;border:0;background:transparent;color:var(--erp-text);display:flex;align-items:center;justify-content:center;z-index:50;padding:20px}.pw-lightbox-content{background:var(--erp-surface);padding:16px;border-radius:14px;max-width:min(100%,1000px);width:100%;max-height:95vh;display:flex;flex-direction:column;gap:12px}.pw-lightbox-heading{display:flex;justify-content:space-between;align-items:center;gap:15px;font-size:13px;color:var(--erp-text)}.pw-lightbox-heading span{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.pw-lightbox-heading button{border:0;background:var(--erp-subtle);border-radius:8px;padding:8px 12px}.pw-lightbox-content>img{width:100%;min-height:0;object-fit:contain;flex:1;background:var(--erp-subtle)}.pw-lightbox-content label{display:flex;align-items:center;gap:12px;font-size:12px;color:var(--erp-muted)}.pw-lightbox-content select{max-width:350px;flex:1;padding:9px;border:1px solid var(--erp-border);border-radius:8px}
.pw-lightbox::backdrop{background:color-mix(in srgb,CanvasText 55%,transparent)}
.photo-workbench{grid-template-columns:minmax(0,1fr);font-variant-numeric:tabular-nums}
.pw-lightbox-heading button{color:var(--erp-text)}
.photo-workbench button,.pw-upload,.pw-template{min-height:38px;box-sizing:border-box}
@media(max-width:768px){
 .photo-workbench button,.pw-upload,.pw-template,.pw-checkbox,.pw-check,.photo-workbench :deep(input:not([type=checkbox])){min-height:44px;min-width:44px}
 .pw-checkbox,.pw-check,.pw-upload,.pw-template{display:grid;place-items:center;box-sizing:border-box}
 .pw-batch label,.pw-lightbox-content label{flex-wrap:wrap}
}
@media(prefers-reduced-motion:no-preference){
 .pw-filter button{transition:background-color var(--erp-motion-fast),border-color var(--erp-motion-fast)}
}
</style>
