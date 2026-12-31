<script setup>
import { computed, ref, watch } from 'vue'
import FileDropzone from './FileDropzone.vue'
import { api, downloadFile, openContractPreview } from './api.js'
import { formatUploadSize } from './upload-files.js'

const props = defineProps({
  contract: { type: Object, required: true },
  canRead: { type: Boolean, default: false },
  canUpload: { type: Boolean, default: false },
  canWrite: { type: Boolean, default: false },
})

const emit = defineEmits(['updated'])

const MAX_FILES = 10
const DEFAULT_MAX_BYTES = 25 * 1024 * 1024
const DOCX_MAX_BYTES = 100 * 1024 * 1024

const fileLimit = (file) =>
  file.name.toLowerCase().endsWith('.docx') ? DOCX_MAX_BYTES : DEFAULT_MAX_BYTES

const files = computed(() => (Array.isArray(props.contract?.files) ? props.contract.files : []))
const pendingBlank = computed(
  () => !props.contract?.cancelled_at && !!props.contract?.blank_batch && !props.contract?.blank_returned_at,
)
const isEffective = computed(() => !props.contract?.cancelled_at && !pendingBlank.value)
const isMissing = computed(() => isEffective.value && files.value.length === 0)
const canInlineUpload = computed(
  () => props.canWrite && props.canUpload && !props.contract?.cancelled_at && !pendingBlank.value,
)

const uploadExpanded = ref(false)
const pendingFiles = ref([])
const uploading = ref(false)
const deletingId = ref(null)
const errorMessage = ref('')
const statusMessage = ref('')

// Cache fileId for files that succeeded POST /files but failed linking to the contract
const uploadedIdCache = new WeakMap()

const isPreviewable = (file) => /\.(pdf|png|jpe?g)$/i.test(file?.original_name || '')
const displaySize = (file) => {
  const bytes = Number(file?.byte_size)
  if (file?.byte_size === null || file?.byte_size === undefined || file?.byte_size === '' || !Number.isFinite(bytes)) {
    return ''
  }
  return formatUploadSize(bytes)
}

function resetStateForContract() {
  pendingFiles.value = []
  errorMessage.value = ''
  statusMessage.value = ''
  deletingId.value = null
  uploadExpanded.value = canInlineUpload.value && isMissing.value
}

watch(
  () => props.contract?.id,
  () => {
    resetStateForContract()
  },
  { immediate: true },
)

watch(
  () => [canInlineUpload.value, files.value.length],
  ([allowed, count]) => {
    if (!allowed) {
      uploadExpanded.value = false
      return
    }
    if (count === 0 && !uploading.value) {
      uploadExpanded.value = true
    }
  },
)

function toggleUpload() {
  if (uploading.value) return
  uploadExpanded.value = !uploadExpanded.value
  errorMessage.value = ''
}

function onFilesUpdate(next) {
  pendingFiles.value = next
  errorMessage.value = ''
}

async function handlePreview(file) {
  const currentId = props.contract?.id
  errorMessage.value = ''
  statusMessage.value = ''
  try {
    await openContractPreview(file)
  } catch (e) {
    if (props.contract?.id === currentId) {
      errorMessage.value = e?.message || '附件预览失败，请重试。'
    }
  }
}

async function handleDownload(file) {
  const currentId = props.contract?.id
  errorMessage.value = ''
  statusMessage.value = ''
  try {
    await downloadFile(file.file_id, file.original_name)
  } catch (e) {
    if (props.contract?.id === currentId) {
      errorMessage.value = e?.message || '附件下载失败，请重试。'
    }
  }
}

async function handleDelete(file) {
  const contractId = props.contract?.id
  if (!contractId || deletingId.value !== null || uploading.value) return
  const name = file.original_name || '该附件'
  if (!window.confirm(`确认移除合同附件「${name}」？`)) return
  errorMessage.value = ''
  statusMessage.value = ''
  deletingId.value = file.id
  try {
    await api(`/business/contracts/${contractId}/files/${file.id}`, { method: 'DELETE' })
    if (props.contract?.id === contractId) {
      statusMessage.value = `已移除附件「${name}」`
    }
    emit('updated')
  } catch (e) {
    if (props.contract?.id === contractId) {
      errorMessage.value = e?.message || '移除附件失败，请重试。'
    }
  } finally {
    if (props.contract?.id === contractId) {
      deletingId.value = null
    }
  }
}

async function handleUpload() {
  const contractId = props.contract?.id
  if (!contractId || !pendingFiles.value.length || uploading.value || deletingId.value !== null) return

  uploading.value = true
  errorMessage.value = ''
  statusMessage.value = ''

  const queue = [...pendingFiles.value]
  const remaining = []
  const failures = []
  let succeededCount = 0

  try {
    for (const file of queue) {
      try {
        let fileId = uploadedIdCache.get(file)
        if (!fileId) {
          const fd = new FormData()
          fd.append('file', file)
          const uploaded = await api('/files', { method: 'POST', body: fd })
          fileId = uploaded?.id ?? uploaded?.fileId
          if (!fileId) throw new Error('文件服务未返回有效标识')
          uploadedIdCache.set(file, fileId)
        }
        await api(`/business/contracts/${contractId}/files`, {
          method: 'POST',
          body: JSON.stringify({ fileId, fileType: 'contract' }),
        })
        uploadedIdCache.delete(file)
        succeededCount++
      } catch (e) {
        remaining.push(file)
        failures.push(`${file.name}：${e?.message || '上传失败'}`)
      }
    }

    if (props.contract?.id !== contractId) return

    pendingFiles.value = remaining
    if (succeededCount > 0) {
      emit('updated')
    }

    if (failures.length === 0) {
      uploadExpanded.value = false
      statusMessage.value = `已上传 ${succeededCount} 份合同附件`
    } else if (succeededCount > 0) {
      statusMessage.value = `已上传 ${succeededCount} 份合同附件`
      errorMessage.value = `部分附件未完成（已保留待重试）：${failures.join('；')}`
    } else {
      errorMessage.value = `上传失败：${failures.join('；')}`
    }
  } finally {
    if (props.contract?.id === contractId) {
      uploading.value = false
    }
  }
}
</script>

<template>
  <section class="attachments-panel" aria-label="合同附件">
    <div class="attachments-head">
      <div class="attachments-title-group">
        <h4 class="attachments-title">合同附件</h4>
        <span class="attachments-count">{{ files.length }} 份</span>
        <span v-if="isMissing" class="attachments-badge attachments-badge--warning">缺附件</span>
        <span v-else-if="pendingBlank" class="attachments-badge attachments-badge--pending">待寄回</span>
      </div>
      <button
        v-if="canInlineUpload && files.length > 0"
        type="button"
        class="secondary-button attachments-toggle-btn"
        :aria-expanded="uploadExpanded"
        :disabled="uploading"
        @click="toggleUpload"
      >
        {{ uploadExpanded ? '收起上传区' : '＋ 补传附件' }}
      </button>
    </div>

    <p v-if="pendingBlank" class="attachments-hint attachments-hint--pending">
      该合同为待寄回空白合同，需在寄回登记时或寄回登记后上传扫描件。
    </p>

    <p v-if="errorMessage" class="attachments-feedback attachments-feedback--error" role="alert">
      {{ errorMessage }}
    </p>
    <p v-if="statusMessage" class="attachments-feedback attachments-feedback--success" role="status">
      {{ statusMessage }}
    </p>

    <div v-if="files.length" class="attachments-list">
      <div v-for="file in files" :key="file.id" class="attachments-row contract-file-row">
        <div class="attachments-file-info">
          <span class="attachments-file-name" :title="file.original_name">{{ file.original_name }}</span>
          <span v-if="displaySize(file)" class="attachments-file-size">{{ displaySize(file) }}</span>
        </div>
        <div
          v-if="canRead || (canWrite && !contract.cancelled_at)"
          class="attachments-row-actions"
        >
          <button
            v-if="canRead && isPreviewable(file)"
            type="button"
            class="secondary-button attachments-action-btn"
            @click="handlePreview(file)"
          >
            预览
          </button>
          <button
            v-if="canRead"
            type="button"
            class="secondary-button attachments-action-btn"
            @click="handleDownload(file)"
          >
            下载
          </button>
          <button
            v-if="canWrite && !contract.cancelled_at"
            type="button"
            class="secondary-button attachments-action-btn attachments-action-btn--danger"
            :disabled="deletingId === file.id || uploading"
            :aria-busy="deletingId === file.id"
            @click="handleDelete(file)"
          >
            {{ deletingId === file.id ? '删除中…' : '删除' }}
          </button>
        </div>
      </div>
    </div>
    <p v-else-if="!pendingBlank" class="attachments-empty">暂无合同附件。</p>

    <div v-if="canInlineUpload && uploadExpanded" class="attachments-upload-box">
      <FileDropzone
        label="合同附件"
        :model-value="pendingFiles"
        camera
        multiple
        :max-files="MAX_FILES"
        :existing-count="files.length"
        accept=".pdf,.doc,.docx,.jpg,.jpeg,.png"
        hint="最多 10 份；支持 PDF、Word、JPG/PNG，单文件默认 25 MB，DOCX 最大 100 MB"
        :max-bytes="DEFAULT_MAX_BYTES"
        :file-limit="fileLimit"
        :disabled="uploading || deletingId !== null"
        @update:model-value="onFilesUpdate"
      />
      <div v-if="pendingFiles.length" class="attachments-upload-actions">
        <button
          type="button"
          class="primary-button attachments-upload-submit"
          :disabled="uploading || deletingId !== null"
          :aria-busy="uploading"
          @click="handleUpload"
        >
          {{ uploading ? '正在上传…' : `上传所选附件（${pendingFiles.length} 份）` }}
        </button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.attachments-panel {
  margin-top: 22px;
  display: grid;
  gap: 10px;
  min-width: 0;
  color: var(--erp-text);
}

.attachments-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.attachments-title-group {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  min-width: 0;
}

.attachments-title {
  margin: 0;
  font-size: 0.8125rem;
  font-weight: 700;
  color: var(--erp-text);
}

.attachments-count {
  font-size: var(--erp-type-meta, 0.75rem);
  color: var(--erp-muted);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.attachments-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 6px;
  font-size: 0.6875rem;
  font-weight: 700;
  line-height: 1.4;
  white-space: nowrap;
}

.attachments-badge--warning {
  background: var(--erp-warning-soft);
  color: var(--erp-warning);
}

.attachments-badge--pending {
  background: var(--erp-accent-soft);
  color: var(--erp-accent);
}

.attachments-toggle-btn {
  min-height: 32px;
  padding: 6px 12px;
  font-size: var(--erp-type-meta, 0.75rem);
  white-space: nowrap;
}

.attachments-hint {
  margin: 0;
  padding: 10px 12px;
  border-radius: var(--erp-radius-control, 8px);
  font-size: var(--erp-type-meta, 0.75rem);
  line-height: 1.5;
}

.attachments-hint--pending {
  background: var(--erp-warning-soft);
  color: var(--erp-warning);
}

.attachments-feedback {
  margin: 0;
  padding: 10px 12px;
  border-radius: var(--erp-radius-control, 8px);
  font-size: var(--erp-type-meta, 0.75rem);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.attachments-feedback--error {
  background: var(--erp-danger-soft);
  color: var(--erp-danger);
}

.attachments-feedback--success {
  background: var(--erp-success-soft);
  color: var(--erp-success);
}

.attachments-list {
  display: grid;
  gap: 8px;
  min-width: 0;
}

.attachments-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid var(--erp-border);
  border-radius: var(--erp-radius-card, 12px);
  background: var(--erp-surface);
  min-width: 0;
  transition: border-color var(--erp-motion-fast, 100ms) var(--erp-motion-ease, ease);
}

.attachments-row:hover {
  border-color: var(--erp-control-border);
}

.attachments-file-info {
  display: grid;
  gap: 2px;
  min-width: 0;
  flex: 1;
}

.attachments-file-name {
  font-size: 0.8125rem;
  font-weight: 500;
  color: var(--erp-text);
  overflow-wrap: anywhere;
}

.attachments-file-size {
  font-size: var(--erp-type-meta, 0.75rem);
  color: var(--erp-muted);
  font-variant-numeric: tabular-nums;
}

.attachments-row-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
  white-space: nowrap;
}

.attachments-action-btn {
  min-height: var(--erp-row-control-size, 32px);
  padding: 5px 10px;
  font-size: var(--erp-type-meta, 0.75rem);
  white-space: nowrap;
}

.attachments-action-btn--danger {
  color: var(--erp-danger);
}

.attachments-action-btn--danger:not(:disabled):hover {
  background: var(--erp-danger-soft);
  border-color: var(--erp-danger);
}

.attachments-empty {
  margin: 0;
  font-size: var(--erp-type-meta, 0.75rem);
  color: var(--erp-muted);
}

.attachments-upload-box {
  display: grid;
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--erp-border);
  border-radius: var(--erp-radius-card, 12px);
  background: var(--erp-subtle);
  min-width: 0;
  animation: attachments-fade-in var(--erp-motion-enter, 200ms) var(--erp-motion-ease, ease) both;
}

.attachments-upload-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.attachments-upload-submit {
  min-height: var(--erp-control-size, 38px);
  padding: 8px 16px;
  font-size: 0.8125rem;
}

.attachments-toggle-btn:focus-visible,
.attachments-action-btn:focus-visible,
.attachments-upload-submit:focus-visible {
  outline: 2px solid var(--erp-focus, var(--erp-accent));
  outline-offset: 2px;
}

@keyframes attachments-fade-in {
  from {
    opacity: 0;
    transform: translateY(4px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@media (max-width: 767.98px) {
  .attachments-head {
    align-items: stretch;
  }

  .attachments-toggle-btn {
    min-height: 44px;
    width: 100%;
    justify-content: center;
  }

  .attachments-row {
    flex-direction: column;
    align-items: stretch;
    gap: 10px;
  }

  .attachments-row-actions {
    flex-wrap: wrap;
    width: 100%;
  }

  .attachments-action-btn {
    flex: 1 1 auto;
    min-height: 44px;
    justify-content: center;
  }

  .attachments-upload-actions {
    flex-direction: column;
  }

  .attachments-upload-submit {
    width: 100%;
    min-height: 44px;
    justify-content: center;
  }
}

@media (prefers-reduced-motion: reduce) {
  .attachments-row,
  .attachments-upload-box {
    transition: none;
    animation: none;
  }
}
</style>
