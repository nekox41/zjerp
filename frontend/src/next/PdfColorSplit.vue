<script setup>
import { computed, onBeforeUnmount, ref } from 'vue'
import { api, fetchPdf } from './api'

import { splitJob } from './split-job.js'
const job = splitJob()
const unmountController = new AbortController()
function invalidate() {
  job.invalidate()
  showDetails.value = false
  result.value = null
  notice.value = error.value = downloadingKind.value = ''
  busy.value = false
  clearPreview()
}
function setMode(mode) {
  if (mode === sensitivity.value) return
  invalidate()
  sensitivity.value = mode
  if (selectedFile.value) notice.value = '灵敏度已更改，请按当前模式重新分色'
}

const fileInput = ref(null)
const dragging = ref(false)
const selectedFile = ref(null)
const sensitivity = ref('standard')
const busy = ref(false)
const downloadingKind = ref('')
const error = ref('')
const notice = ref('')
const result = ref(null)
const showDetails = ref(false)
const previewUrl = ref('')
const previewTitle = ref('')
const previewFrame = ref(null)

const sensitivityOptions = [
  { value: 'standard', label: '标准模式（推荐）', desc: '过滤扫描微弱底色/JPEG 噪点，准确识别红章、彩字与图表' },
  { value: 'strict', label: '严格模式', desc: '适合电子原版导出 PDF，检测到任何微弱色彩即判定为彩色页' },
  { value: 'relaxed', label: '高容差模式', desc: '适合发黄纸质扫描件，仅明显彩色区域或印章判定为彩色页' }
]

const bwRangeText = computed(() => formatPageRanges(result.value?.bwPageNumbers))
const colorRangeText = computed(() => formatPageRanges(result.value?.colorPageNumbers))

function formatPageRanges(nums) {
  if (!Array.isArray(nums) || !nums.length) return '无'
  const sorted = [...nums].sort((a, b) => a - b)
  const ranges = []
  let start = sorted[0], end = sorted[0]
  for (let i = 1; i < sorted.length; i++) {
    if (sorted[i] === end + 1) {
      end = sorted[i]
    } else {
      ranges.push(start === end ? String(start) : `${start}-${end}`)
      start = end = sorted[i]
    }
  }
  ranges.push(start === end ? String(start) : `${start}-${end}`)
  return `第 ${ranges.join(', ')} 页`
}

function formatBytes(n) {
  if (!Number.isFinite(n) || n <= 0) return '0 B'
  if (n < 1024) return n + ' B'
  if (n < 1024 * 1024) return (n / 1024).toFixed(1) + ' KB'
  return (n / (1024 * 1024)).toFixed(2) + ' MB'
}

function clearPreview() {
  if (previewUrl.value) {
    URL.revokeObjectURL(previewUrl.value)
    previewUrl.value = ''
    previewTitle.value = ''
  }
}

async function processFile(file = selectedFile.value) {
  if (!file || (busy.value && file === selectedFile.value)) return
  invalidate()
  const request = job.snapshot()
  if (!file.name.toLowerCase().endsWith('.pdf') && file.type !== 'application/pdf') {
    selectedFile.value = null
    error.value = '请选择有效的 .pdf 文件'
    return
  }
  if (!file.size || file.size > 100 * 1024 * 1024) {
    selectedFile.value = null
    error.value = file.size ? 'PDF 文件不能超过 100 MB，请拆分后重试' : 'PDF 文件为空，请重新选择'
    return
  }
  selectedFile.value = file
  busy.value = true
  error.value = ''
  notice.value = ''
  clearPreview()
  try {
    const fd = new FormData()
    fd.append('file', file)
    fd.append('sensitivity', sensitivity.value)
    const res = await api('/tools/pdf-color-split', { method: 'POST', body: fd, signal: unmountController.signal })
    if (!request.current()) return
    if (!res?.jobId || !Number.isInteger(res.totalPages) || res.totalPages < 1 ||
        ![res.bwPageCount, res.colorPageCount].every(n => Number.isInteger(n) && n >= 0) ||
        res.bwPageCount + res.colorPageCount !== res.totalPages) {
      throw new Error('分色结果不完整，请重新分色')
    }
    result.value = { ...res, hasBw: res.hasBw ?? res.bwPageCount > 0, hasColor: res.hasColor ?? res.colorPageCount > 0 }
    notice.value = `分色完成：共 ${res.totalPages} 页，黑白页 ${res.bwPageCount} 页，彩色页 ${res.colorPageCount} 页（耗时 ${res.durationMs} ms）`
  } catch (e) {
    if (request.current()) result.value = null
    if (request.current()) error.value = /[一-龥]/.test(e.message) ? e.message : 'PDF 请求失败，请检查网络或重新分色'
  } finally {
    if (request.current()) busy.value = false
  }
}

function onDrop(e) {
  dragging.value = false
  const file = e.dataTransfer?.files?.[0]
  if (file) void processFile(file)
}

function onPick(e) {
  const file = e.target?.files?.[0]
  if (file) void processFile(file)
  e.target.value = ''
}

async function downloadPart(kind) {
  if (!result.value?.jobId || downloadingKind.value) return
  const request = job.snapshot(result.value, kind)
  downloadingKind.value = kind
  error.value = ''
  try {
    const blob = await fetchPdf(request.path + '?download=true', { signal: unmountController.signal })
    if (!request.current()) return
    if (!blob.size) throw new Error('下载文件为空，请重新分色')
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = request.name
    document.body.appendChild(a)
    a.click()
    a.remove()
    URL.revokeObjectURL(url)
  } catch (e) {
    if (request.current()) error.value = /[一-龥]/.test(e.message) ? e.message : 'PDF 请求失败，请检查网络或重新分色'
  } finally {
    if (request.current()) downloadingKind.value = ''
  }
}

async function previewPart(kind) {
  if (!result.value?.jobId || downloadingKind.value) return
  const request = job.snapshot(result.value, kind)
  downloadingKind.value = kind + '_preview'
  error.value = ''
  try {
    const blob = await fetchPdf(request.path, { signal: unmountController.signal })
    if (!request.current()) return
    if (!blob.size) throw new Error('预览文件为空，请重新分色')
    clearPreview()
    previewUrl.value = URL.createObjectURL(blob)
    previewTitle.value = request.name
  } catch (e) {
    if (request.current()) error.value = /[一-龥]/.test(e.message) ? e.message : 'PDF 请求失败，请检查网络或重新分色'
  } finally {
    if (request.current()) downloadingKind.value = ''
  }
}

function printPreview() {
  try {
    previewFrame.value?.contentWindow?.focus()
    previewFrame.value?.contentWindow?.print()
  } catch {
    if (previewUrl.value) window.open(previewUrl.value, '_blank', 'noopener')
  }
}

function resetAll() {
  invalidate()
  selectedFile.value = null
  result.value = null
  error.value = ''
  notice.value = ''
  showDetails.value = false
  clearPreview()
}

onBeforeUnmount(() => { invalidate(); unmountController.abort() })
</script>

<template>
  <section class="color-split-page">
    <div class="section-heading">
      <div>
        <h2>PDF 分色打印</h2>
        <p>上传一个 PDF 文件，自动逐页识别黑白与彩色内容，按原有页序拆分为纯黑白 PDF 与含彩色 PDF，保留原始矢量文字和清晰度，便于分机打印。</p>
      </div>
      <button v-if="selectedFile" type="button" class="secondary-button" @click="resetAll">{{ busy || downloadingKind ? '取消并清除' : '清除重选' }}</button>
    </div>

    <p v-if="error" role="alert" class="message error">{{ error }}</p>
    <p v-if="notice" role="status" class="message success">{{ notice }}</p>

    <section class="panel upload-card">
      <div
        class="pdf-dropzone" :aria-busy="busy"
        :class="{ dragging, busy }"
        tabindex="0"
        role="button"
        @click="fileInput?.click()"
        @keydown.space.prevent="fileInput?.click()"
        @keydown.enter.prevent="fileInput?.click()"
        @dragenter.prevent="dragging = true"
        @dragover.prevent="dragging = true"
        @dragleave.prevent="dragging = false"
        @drop.prevent="onDrop"
      >
        <input ref="fileInput" type="file" accept=".pdf,application/pdf" hidden @click.stop @change="onPick">
        <div class="drop-badge">PDF</div>
        <div class="drop-copy">
          <strong v-if="busy">正在逐页分析色彩并拆分 PDF，请稍候…</strong>
          <strong v-else-if="selectedFile">已选择：{{ selectedFile.name }}（{{ formatBytes(selectedFile.size) }}）</strong>
          <strong v-else>将需要分色打印的 PDF 文件拖放到此处，或点击选择文件</strong>
          <span>支持检测印章（红章）、彩色批注、图片与彩色图表；保持原始页面尺寸与矢量排版直接重组拆分（最大 100MB）。</span>
        </div>
      </div>

      <div class="sens-row">
        <span class="sens-label">色彩识别灵敏度：</span>
        <div class="sens-options">
          <button
            v-for="opt in sensitivityOptions"
            :key="opt.value"
            type="button"
            class="sens-btn"
            :class="{ active: sensitivity === opt.value }"
            :aria-pressed="sensitivity === opt.value" @click="setMode(opt.value)"
          >
            <b>{{ opt.label }}</b>
            <small>{{ opt.desc }}</small>
          </button>
        </div>
        <button v-if="selectedFile" type="button" class="secondary-button" :disabled="busy" @click="processFile()">
          {{ busy ? '处理中…' : '按当前模式重新分色' }}
        </button>
      </div>
    </section>

    <template v-if="result">
      <section class="summary-strip">
        <div class="summary-card">
          <span>原文档总页数</span>
          <b>{{ result.totalPages }} 页</b>
          <small>{{ result.fileName }}</small>
        </div>
        <div class="summary-card bw">
          <span>纯黑白内容页</span>
          <b>{{ result.bwPageCount }} 页</b>
          <small>{{ bwRangeText }}</small>
        </div>
        <div class="summary-card color">
          <span>含彩色内容页</span>
          <b>{{ result.colorPageCount }} 页</b>
          <small>{{ colorRangeText }}</small>
        </div>
      </section>

      <section class="split-cards">
        <article class="panel output-card bw-card">
          <div class="output-head">
            <div>
              <span class="eyebrow">黑白打印队列</span>
              <h3>黑白内容 PDF</h3>
            </div>
            <span class="page-pill">{{ result.bwPageCount }} 页</span>
          </div>
          <p class="range-box">{{ bwRangeText }}</p>
          <div v-if="result.hasBw" class="output-meta">
            <span>文件名：<code>{{ result.bwFileName }}</code></span>
            <span>大小：{{ formatBytes(result.bwByteSize) }}</span>
          </div>
          <p v-else class="empty-note">未检测到纯黑白页面（全部页面均含彩色内容）。</p>
          <div v-if="result.hasBw" class="output-actions">
            <button type="button" class="primary-button" :disabled="!!downloadingKind" @click="downloadPart('bw')">
              {{ downloadingKind === 'bw' ? '下载中…' : '下载黑白 PDF' }}
            </button>
            <button type="button" class="secondary-button" :disabled="!!downloadingKind" @click="previewPart('bw')">
              {{ downloadingKind === 'bw_preview' ? '加载预览…' : '预览 / 打印' }}
            </button>
          </div>
        </article>

        <article class="panel output-card color-card">
          <div class="output-head">
            <div>
              <span class="eyebrow">彩色打印队列</span>
              <h3>彩色内容 PDF</h3>
            </div>
            <span class="page-pill color">{{ result.colorPageCount }} 页</span>
          </div>
          <p class="range-box">{{ colorRangeText }}</p>
          <div v-if="result.hasColor" class="output-meta">
            <span>文件名：<code>{{ result.colorFileName }}</code></span>
            <span>大小：{{ formatBytes(result.colorByteSize) }}</span>
          </div>
          <p v-else class="empty-note">未检测到彩色页面（整份文件可直接使用黑白打印）。</p>
          <div v-if="result.hasColor" class="output-actions">
            <button type="button" class="primary-button" :disabled="!!downloadingKind" @click="downloadPart('color')">
              {{ downloadingKind === 'color' ? '下载中…' : '下载彩色 PDF' }}
            </button>
            <button type="button" class="secondary-button" :disabled="!!downloadingKind" @click="previewPart('color')">
              {{ downloadingKind === 'color_preview' ? '加载预览…' : '预览 / 打印' }}
            </button>
          </div>
        </article>
      </section>

      <section v-if="previewUrl" class="panel preview-panel">
        <div class="preview-head">
          <b>PDF 在线预览：{{ previewTitle }}</b>
          <div class="output-actions">
            <button type="button" class="primary-button" @click="printPreview">立即打印预览</button>
            <a :href="previewUrl" target="_blank" rel="noopener" class="secondary-button">新窗口打开</a>
            <button type="button" class="secondary-button" @click="clearPreview">关闭预览</button>
          </div>
        </div>
        <iframe ref="previewFrame" :src="previewUrl" title="分色 PDF 预览"></iframe>
      </section>

      <section class="panel">
        <div class="details-head">
          <div>
            <h3>逐页色彩检测结果（{{ result.pages?.length || 0 }} 页）</h3>
            <p class="muted">显示每一页检测到的彩色像素数与占比，便于核对临界页面。</p>
          </div>
          <button type="button" class="secondary-button" @click="showDetails = !showDetails">
            {{ showDetails ? '收起逐页明细' : '展开逐页明细' }}
          </button>
        </div>
        <div v-if="showDetails" class="table-wrap scroll-details">
          <table>
            <thead>
              <tr>
                <th>原页码</th>
                <th>归类结果</th>
                <th>彩色像素数</th>
                <th>彩色像素占比</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="p in result.pages" :key="p.pageNumber">
                <td><b>第 {{ p.pageNumber }} 页</b></td>
                <td>
                  <span class="type-badge" :class="p.color ? 'color' : 'bw'">
                    {{ p.color ? '彩色页' : '黑白页' }}
                  </span>
                </td>
                <td class="num-cell">{{ p.colorPixels }}</td>
                <td class="num-cell">{{ p.colorRatioPercent }}%</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>
  </section>
</template>

<style scoped>
.color-split-page { overflow-wrap: anywhere; font-variant-numeric: tabular-nums; display: grid; gap: 18px; }
.color-split-page h2, .color-split-page h3, .color-split-page p { margin: 0; }
.color-split-page .message { margin: 0; }
.upload-card { display: grid; gap: 16px; }

.pdf-dropzone {
  display: flex;
  align-items: center;
  gap: 18px;
  padding: 28px 24px;
  border: 2px dashed var(--erp-border);
  border-radius: 12px;
  background: var(--erp-subtle);
  cursor: pointer;
  transition: border-color var(--erp-motion-menu) var(--erp-motion-ease), background-color var(--erp-motion-menu) var(--erp-motion-ease);
}
.pdf-dropzone:hover, .pdf-dropzone.dragging {
  border-color: var(--erp-accent);
  background: var(--erp-accent-soft);
}
.pdf-dropzone.busy { opacity: .7; cursor: wait; }
.drop-badge {
  width: 52px;
  height: 52px;
  border-radius: 12px;
  background: var(--erp-accent);
  color: var(--erp-on-accent);
  display: grid;
  place-items: center;
  font-weight: 800;
  font-size: 14px;
  flex: 0 0 52px;
}
.drop-copy { display: grid; gap: 6px; }
.drop-copy strong { font-size: 15px; color: var(--erp-text); }
.drop-copy span { font-size: 12px; color: var(--erp-muted); line-height: 1.6; }

.sens-row { display: grid; gap: 10px; }
.sens-label { font-size: 12px; font-weight: 600; color: var(--erp-muted); }
.sens-options {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: 10px;
}
.sens-btn {
  text-align: left;
  padding: 11px 14px;
  border-radius: 10px;
  border: 1px solid var(--erp-border);
  background: var(--erp-surface);
  color: var(--erp-text);
  cursor: pointer;
  display: grid;
  gap: 4px;
  transition: border-color var(--erp-motion-fast) var(--erp-motion-ease), background-color var(--erp-motion-fast) var(--erp-motion-ease);
}
.sens-btn b { font-size: 13px; }
.sens-btn small { font-size: 11px; color: var(--erp-muted); line-height: 1.45; }
.sens-btn.active {
  border-color: var(--erp-accent);
  background: var(--erp-accent-soft);
}
.sens-btn.active b { color: var(--erp-accent); }
.sens-row > .secondary-button { justify-self: start; }

.summary-strip {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: 14px;
}
.summary-card {
  padding: 16px 18px;
  border-radius: 12px;
  border: 1px solid var(--erp-border);
  background: var(--erp-surface);
  display: grid;
  gap: 4px;
}
.summary-card span { font-size: 12px; color: var(--erp-muted); }
.summary-card b { font-size: 24px; font-variant-numeric: tabular-nums; }
.summary-card small { font-size: 12px; color: var(--erp-muted); overflow-wrap: anywhere; }
.summary-card.color b { color: var(--erp-accent); }

.split-cards {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(290px, 100%), 1fr));
  gap: 16px;
}
.output-card { display: grid; gap: 12px; align-content: start; }
.output-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 10px; }
.output-head h3 { margin-top: 4px; font-size: 16px; }
.page-pill {
  padding: 4px 12px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 700;
  background: var(--erp-subtle);
  color: var(--erp-text);
  white-space: nowrap;
}
.page-pill.color { background: var(--erp-accent-soft); color: var(--erp-accent); }
.range-box {
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--erp-subtle);
  font-size: 12px;
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.output-meta { display: grid; gap: 4px; font-size: 12px; color: var(--erp-muted); }
.output-meta code { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; }
.output-actions { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.empty-note { font-size: 12px; color: var(--erp-muted); padding: 6px 0; }

.preview-panel { display: grid; gap: 12px; }
.preview-head { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; }
.preview-panel iframe { width: 100%; height: 640px; border: 1px solid var(--erp-border); border-radius: 10px; background: var(--erp-surface); }

.details-head { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; }
.details-head h3 { font-size: 15px; margin-bottom: 4px; }
.scroll-details { max-height: 400px; overflow: auto; margin-top: 12px; }
.type-badge {
  display: inline-block;
  padding: 2px 9px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
}
.num-cell { font-variant-numeric: tabular-nums; }
.type-badge.bw { background: var(--erp-subtle); color: var(--erp-muted); }
.type-badge.color { background: var(--erp-accent-soft); color: var(--erp-accent); }

@media (prefers-reduced-motion: reduce) {
  .pdf-dropzone, .sens-btn { transition: none; }
}

@media (max-width: 767.98px) {
  .color-split-page { grid-template-columns: minmax(0, 1fr); gap: 14px; min-width: 0; max-width: 100%; }
  .section-heading button { min-height: 44px; }
  .upload-card, .output-card, .preview-panel { grid-template-columns: minmax(0, 1fr); min-width: 0; max-width: 100%; }
  .pdf-dropzone { flex-direction: column; align-items: flex-start; padding: 18px 16px; gap: 12px; }
  .sens-options { grid-template-columns: 1fr; }
  .sens-btn { min-height: 44px; }
  .sens-row > .secondary-button { justify-self: stretch; width: 100%; min-height: 44px; justify-content: center; }
  .summary-strip { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
  .summary-strip > :first-child { grid-column: 1 / -1; }
  .split-cards { grid-template-columns: 1fr; gap: 12px; }
  .output-actions { width: 100%; }
  .output-actions button, .output-actions a { flex: 1 1 110px; justify-content: center; min-height: 44px; text-align: center; text-decoration: none; display: inline-flex; align-items: center; }
  .preview-panel iframe { height: 340px; }
  .details-head button { width: 100%; min-height: 44px; justify-content: center; }
}
</style>
