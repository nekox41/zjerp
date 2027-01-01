<script setup>
import { ref, computed, watch, onMounted, onBeforeUnmount, nextTick } from 'vue'

const props = defineProps({
  label: { type: String, required: true },
  maxCount: { type: Number, required: true },
  multiple: { type: Boolean, default: true }
})
const emit = defineEmits(['capture', 'close', 'fallback'])

const dialog = ref(null)
const video = ref(null)
const facingMode = ref('environment')
const status = ref('starting') // starting | live | error
const errorMessage = ref('')
const flash = ref(false)
const capturing = ref(false)
const shots = ref([]) // { id, file, url }
const previewShot = ref(null)
const confirmCancel = ref(false)
const switchToSystem = ref(false)

let stream = null
let startingToken = 0
let shotSeq = 0
let flashTimer = null
let flashFrame = null
let cleaned = false
let previousFocus = null

const limit = computed(() => props.multiple ? Math.max(1, Number(props.maxCount) || 1) : 1)
const atLimit = computed(() => shots.value.length >= limit.value)
const canCapture = computed(() => status.value === 'live' && !capturing.value && !atLimit.value)
const countText = computed(() => `已拍 ${shots.value.length} / ${limit.value} 张`)

const overlayOpen = computed(() => !!previewShot.value || confirmCancel.value)
let returnFocus
watch(overlayOpen, async open => {
  if (open) returnFocus = document.activeElement
  await nextTick()
  if (cleaned) return
  if (open) dialog.value?.querySelector('.ccm-preview button, .ccm-confirm button')?.focus()
  else if (returnFocus?.isConnected) returnFocus.focus()
  else dialog.value?.querySelector('.ccm-icon-btn')?.focus()
})

function stopTracks(media) {
  for (const track of media.getTracks()) {
    try { if (track.readyState !== 'ended') track.stop() } catch {}
  }
}

function stopStream() {
  startingToken++
  if (stream) {
    stopTracks(stream)
    stream = null
  }
  if (video.value) {
    try { video.value.srcObject = null } catch {}
  }
}

function revokeAllUrls() {
  for (const shot of shots.value) {
    try { URL.revokeObjectURL(shot.url) } catch {}
  }
  shots.value = []
  previewShot.value = null
}

function cleanupResources(revoke = true) {
  stopStream()
  cancelAnimationFrame(flashFrame)
  if (flashTimer) {
    clearTimeout(flashTimer)
    flashTimer = null
  }
  if (revoke) revokeAllUrls()
}

function describeCameraError(err) {
  if (!window.isSecureContext) {
    return '当前页面不是安全连接（HTTPS），浏览器不允许调用网页内连拍相机。可改用系统相机拍照。'
  }
  if (!navigator.mediaDevices?.getUserMedia) {
    return '当前浏览器不支持网页内连拍相机，请改用系统相机拍照。'
  }
  const name = err?.name || ''
  if (name === 'NotAllowedError' || name === 'PermissionDeniedError') {
    return '未获得摄像头使用权限。请在浏览器设置中允许访问相机后重试，或改用系统相机拍照。'
  }
  if (name === 'NotFoundError' || name === 'DevicesNotFoundError') {
    return '未检测到可用摄像头设备，请改用系统相机拍照。'
  }
  if (name === 'NotReadableError' || name === 'TrackStartError') {
    return '摄像头正被其他应用占用或暂时无法启动，请稍后重试或改用系统相机拍照。'
  }
  if (name === 'OverconstrainedError') {
    return '当前摄像头不支持请求的参数，请切换镜头重试或改用系统相机拍照。'
  }
  return '无法打开网页内连拍相机，请重试或改用系统相机拍照。'
}

async function startCamera() {
  if (cleaned) return
  stopStream()
  const token = startingToken
  errorMessage.value = ''

  if (!window.isSecureContext || !navigator.mediaDevices?.getUserMedia) {
    status.value = 'error'
    errorMessage.value = describeCameraError(null)
    return
  }

  status.value = 'starting'
  try {
    const media = await navigator.mediaDevices.getUserMedia({
      video: {
        facingMode: { ideal: facingMode.value },
        width: { ideal: 1920 },
        height: { ideal: 1080 }
      },
      audio: false
    })
    if (cleaned || token !== startingToken) {
      stopTracks(media)
      return
    }
    stream = media
    const interrupted = () => {
      if (cleaned || token !== startingToken) return
      stopStream()
      status.value = 'error'
      errorMessage.value = '摄像头连接已中断，请重试。'
    }
    for (const track of media.getVideoTracks()) {
      track.addEventListener('ended', interrupted, { once: true })
      if (track.readyState === 'ended') return interrupted()
    }
    await nextTick()
    if (cleaned || token !== startingToken) return
    if (!video.value) return interrupted()
    video.value.srcObject = media
    await video.value.play()
    if (cleaned || token !== startingToken) return
    status.value = 'live'
  } catch (err) {
    if (cleaned || token !== startingToken) return
    stopStream()
    status.value = 'error'
    errorMessage.value = describeCameraError(err)
  }
}

async function switchCamera() {
  if (status.value === 'starting') return
  facingMode.value = facingMode.value === 'environment' ? 'user' : 'environment'
  await startCamera()
}

function triggerFlash() {
  if (window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return
  flash.value = false
  if (flashTimer) clearTimeout(flashTimer)
  cancelAnimationFrame(flashFrame)
  flashFrame = requestAnimationFrame(() => {
    flash.value = true
    flashTimer = setTimeout(() => { flash.value = false }, 100)
  })
}

function buildFilename() {
  shotSeq += 1
  const pad = n => String(n).padStart(2, '0')
  const d = new Date()
  const safeLabel = (props.label || 'photo').replace(/[\\/:*?"<>|\s]+/g, '_')
  const stamp = `${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}_${pad(d.getHours())}${pad(d.getMinutes())}${pad(d.getSeconds())}_${String(shotSeq).padStart(3, '0')}`
  return `${safeLabel}_${stamp}.jpg`
}

function canvasToJpegBlob(canvas) {
  return new Promise((resolve, reject) => {
    canvas.toBlob(blob => {
      if (blob) resolve(blob)
      else reject(new Error('无法生成照片'))
    }, 'image/jpeg', 0.88)
  })
}

async function takePhoto() {
  if (!canCapture.value || !video.value) return
  const vw = video.value.videoWidth
  const vh = video.value.videoHeight
  if (!vw || !vh) return

  errorMessage.value = ''
  capturing.value = true
  try {
    const maxEdge = 2048
    const scale = Math.min(1, maxEdge / Math.max(vw, vh))
    const tw = Math.max(1, Math.round(vw * scale))
    const th = Math.max(1, Math.round(vh * scale))
    const canvas = document.createElement('canvas')
    canvas.width = tw
    canvas.height = th
    const ctx = canvas.getContext('2d')
    if (!ctx) throw new Error('无法生成照片，请重试。')
    ctx.drawImage(video.value, 0, 0, tw, th)
    const blob = await canvasToJpegBlob(canvas)
    if (cleaned || atLimit.value) return
    const file = new File([blob], buildFilename(), {
      type: 'image/jpeg',
      lastModified: Date.now()
    })
    const url = URL.createObjectURL(file)
    shots.value = [...shots.value, { id: `${Date.now()}-${shotSeq}`, file, url }]
    triggerFlash()
  } catch (err) {
    if (cleaned || status.value !== 'live') return
    errorMessage.value = err?.message || '拍照失败，请重试。'
  } finally {
    capturing.value = false
  }
}

function removeShot(index) {
  const target = shots.value[index]
  if (!target) return
  try { URL.revokeObjectURL(target.url) } catch {}
  if (previewShot.value?.id === target.id) previewShot.value = null
  shots.value = shots.value.filter((_, i) => i !== index)
}

function finish() {
  if (!shots.value.length) return
  const files = shots.value.map(s => s.file)
  cleaned = true
  cleanupResources(true)
  emit('capture', files)
  emit('close')
}

function requestClose() {
  switchToSystem.value = false
  if (previewShot.value) {
    previewShot.value = null
    return
  }
  if (confirmCancel.value) {
    confirmCancel.value = false
    return
  }
  if (shots.value.length >= 1) {
    confirmCancel.value = true
    return
  }
  forceClose()
}

function forceClose() {
  cleaned = true
  confirmCancel.value = false
  cleanupResources(true)
  emit('close')
}

function useSystemCamera() {
  if (shots.value.length && !confirmCancel.value) {
    switchToSystem.value = true
    confirmCancel.value = true
    return
  }
  // Emit synchronously inside the click handler so iOS Safari keeps user activation for <input type="file">.
  cleaned = true
  cleanupResources(true)
  emit('fallback')
}

function onVisibilityChange() {
  if (cleaned) return
  if (document.hidden) {
    stopStream()
  } else {
    startCamera()
  }
}

onMounted(async () => {
  previousFocus = document.activeElement
  document.addEventListener('visibilitychange', onVisibilityChange)
  await nextTick()
  if (dialog.value?.isConnected && !dialog.value.open) {
    dialog.value.showModal()
  }
  startCamera()
})

onBeforeUnmount(() => {
  cleaned = true
  document.removeEventListener('visibilitychange', onVisibilityChange)
  cleanupResources(true)
  if (dialog.value?.open) dialog.value.close()
  if (previousFocus?.isConnected) previousFocus.focus?.({ preventScroll: true })
})
</script>

<template>
  <Teleport to="body">
    <dialog
      ref="dialog"
      class="ccm-dialog"
      :aria-label="'拍摄' + label"
      @keydown.esc.stop.prevent="requestClose"
      @cancel.self.prevent="requestClose"
    >
      <div class="ccm-shell">
        <header class="ccm-topbar" :inert="overlayOpen">
          <button type="button" class="ccm-icon-btn" aria-label="取消拍摄" @click="requestClose">
            <span aria-hidden="true">取消</span>
          </button>
          <div class="ccm-title-group">
            <strong class="ccm-title">拍摄{{ label }}</strong>
            <span class="ccm-count" role="status" aria-live="polite">{{ countText }}</span>
          </div>
          <button
            type="button"
            class="ccm-icon-btn"
            :disabled="status === 'starting'"
            aria-label="切换前后摄像头"
            @click="switchCamera"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M20 7h-3l-2-2H9L7 7H4a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2Z" />
              <path d="M9.5 13a2.5 2.5 0 0 1 4.3-1.7M14.5 13a2.5 2.5 0 0 1-4.3 1.7" />
              <path d="M13.8 9.8v1.5h-1.5M10.2 16.2v-1.5h1.5" />
            </svg>
          </button>
        </header>

        <main class="ccm-stage" :inert="overlayOpen">
          <video
            v-show="status !== 'error'"
            ref="video"
            class="ccm-video"
            :class="{ mirrored: facingMode === 'user' }"
            autoplay
            playsinline
            muted
          ></video>

          <div v-if="flash" class="ccm-flash" aria-hidden="true"></div>

          <div v-if="status === 'starting'" class="ccm-overlay" role="status">
            <span class="ccm-spinner" aria-hidden="true"></span>
            <p>正在打开摄像头…</p>
          </div>

          <div v-else-if="status === 'error'" class="ccm-overlay ccm-error" role="alert">
            <p class="ccm-error-text">{{ errorMessage }}</p>
            <div class="ccm-error-actions">
              <button type="button" class="ccm-btn ccm-btn--primary" @click="startCamera">重试打开相机</button>
              <button type="button" class="ccm-btn ccm-btn--secondary" @click="useSystemCamera">改用系统相机拍照</button>
              <button type="button" class="ccm-btn ccm-btn--ghost" @click="requestClose">关闭</button>
            </div>
          </div>

          <div v-if="errorMessage && status === 'live'" class="ccm-limit-banner" role="alert">{{ errorMessage }}</div>
          <div v-else-if="atLimit && status === 'live'" class="ccm-limit-banner" role="status">
            已达本次拍摄上限（{{ limit }} 张），可删除照片后继续拍摄或点击完成。
          </div>
        </main>

        <footer class="ccm-footer" :inert="overlayOpen">
          <div v-if="shots.length" class="ccm-strip" aria-label="已拍摄照片">
            <div v-for="(shot, i) in shots" :key="shot.id" class="ccm-thumb-wrap">
              <button
                type="button"
                class="ccm-thumb"
                :aria-label="'预览第 ' + (i + 1) + ' 张照片'"
                @click="previewShot = shot"
              >
                <img :src="shot.url" :alt="'已拍摄第 ' + (i + 1) + ' 张'" />
              </button>
              <button
                type="button"
                class="ccm-thumb-del"
                :aria-label="'删除第 ' + (i + 1) + ' 张照片'"
                @click.stop="removeShot(i)"
              >×</button>
            </div>
          </div>

          <div class="ccm-controls">
            <div class="ccm-side-slot">
              <button
                v-if="status === 'live'"
                type="button"
                class="ccm-fallback-link"
                :disabled="capturing"
                @click="useSystemCamera"
              >系统相机</button>
            </div>

            <button
              type="button"
              class="ccm-shutter"
              :disabled="!canCapture"
              aria-label="拍照"
              @click="takePhoto"
            >
              <span class="ccm-shutter-inner" aria-hidden="true"></span>
            </button>

            <div class="ccm-side-slot ccm-side-slot--end">
              <button
                type="button"
                class="ccm-done-btn"
                :disabled="!shots.length || capturing"
                @click="finish"
              >完成（{{ shots.length }}）</button>
            </div>
          </div>
        </footer>

        <div v-if="previewShot" class="ccm-preview" role="dialog" aria-label="照片大图预览" @click.self="previewShot = null">
          <img :src="previewShot.url" alt="照片预览" class="ccm-preview-img" />
          <div class="ccm-preview-bar">
            <button type="button" class="ccm-btn ccm-btn--secondary" @click="previewShot = null">关闭预览</button>
            <button
              type="button"
              class="ccm-btn ccm-btn--danger"
              @click="removeShot(shots.findIndex(s => s.id === previewShot.id))"
            >删除此张</button>
          </div>
        </div>

        <div v-if="confirmCancel" class="ccm-confirm" role="alertdialog" aria-label="确认放弃已拍照片">
          <div class="ccm-confirm-card">
            <h3>放弃已拍摄的 {{ shots.length }} 张照片？</h3>
            <p>照片仅保存在当前页面内存中，退出后不会保留且不会写入手机相册。</p>
            <div class="ccm-confirm-actions">
              <button type="button" class="ccm-btn ccm-btn--secondary" @click="confirmCancel = false">继续拍摄</button>
              <button type="button" class="ccm-btn ccm-btn--danger" @click="switchToSystem ? useSystemCamera() : forceClose()">{{ switchToSystem ? '放弃并切换' : '确认放弃' }}</button>
            </div>
          </div>
        </div>
      </div>
    </dialog>
  </Teleport>
</template>

<style scoped>
.ccm-dialog {
  font-variant-numeric: tabular-nums;
  margin: 0;
  padding: 0;
  border: 0;
  width: 100vw;
  max-width: 100vw;
  height: 100vh;
  height: 100dvh;
  max-height: 100vh;
  max-height: 100dvh;
  background: var(--erp-surface);
  color: var(--erp-text);
  overflow: hidden;
  inset: 0;
}
.ccm-dialog:not([open]) {
  display: none;
}
.ccm-dialog::backdrop {
  background: #05080d;
}
.ccm-shell {
  position: relative;
  display: flex;
  flex-direction: column;
  width: 100%;
  height: 100%;
  max-width: 100%;
  overflow: hidden;
}
.ccm-topbar {
  display: grid;
  grid-template-columns: minmax(64px, auto) 1fr minmax(64px, auto);
  align-items: center;
  gap: 8px;
  padding: calc(10px + env(safe-area-inset-top, 0px)) calc(12px + env(safe-area-inset-right, 0px)) 10px calc(12px + env(safe-area-inset-left, 0px));
  background: var(--erp-surface);
  border-bottom: 1px solid var(--erp-border);
  flex-shrink: 0;
  z-index: 2;
}
.ccm-title-group {
  display: grid;
  justify-items: center;
  gap: 2px;
  min-width: 0;
}
.ccm-title {
  font-size: 0.95rem;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 100%;
}
.ccm-count {
  font-size: 0.78rem;
  color: var(--erp-muted);
  font-variant-numeric: tabular-nums;
}
.ccm-icon-btn {
  min-width: 44px;
  min-height: 44px;
  padding: 0 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--erp-control-border);
  border-radius: 10px;
  background: var(--erp-subtle);
  color: var(--erp-text);
  font-size: 0.9rem;
  cursor: pointer;
}
.ccm-icon-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.ccm-icon-btn:focus-visible,
.ccm-btn:focus-visible,
.ccm-shutter:focus-visible,
.ccm-done-btn:focus-visible,
.ccm-fallback-link:focus-visible,
.ccm-thumb:focus-visible,
.ccm-thumb-del:focus-visible {
  outline: 2px solid var(--erp-focus);
  outline-offset: 2px;
}
.ccm-icon-btn svg {
  width: 22px;
  height: 22px;
}
.ccm-stage {
  position: relative;
  flex: 1 1 auto;
  min-height: 0;
  width: 100%;
  background: #05080d;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
}
.ccm-video {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}
.ccm-video.mirrored {
  transform: scaleX(-1);
}
.ccm-flash {
  position: absolute;
  inset: 0;
  background: #ffffff;
  opacity: 0;
  pointer-events: none;
  animation: ccm-flash var(--erp-motion-fast) ease-out;
}
@keyframes ccm-flash {
  0% { opacity: 0.65; }
  100% { opacity: 0; }
}
.ccm-overlay {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 16px;
  padding: 24px;
  text-align: center;
  background: var(--erp-surface);
  color: var(--erp-text);
}
.ccm-spinner {
  width: 30px;
  height: 30px;
  border: 3px solid var(--erp-border);
  border-top-color: var(--erp-accent);
  border-radius: 50%;
  animation: ccm-spin 0.8s linear infinite;
}
@keyframes ccm-spin {
  to { transform: rotate(360deg); }
}
.ccm-error-text {
  max-width: 340px;
  margin: 0;
  font-size: 0.95rem;
  line-height: 1.6;
  color: var(--erp-text);
}
.ccm-error-actions {
  display: grid;
  gap: 10px;
  width: min(100%, 280px);
}
.ccm-limit-banner {
  position: absolute;
  bottom: 12px;
  left: 12px;
  right: 12px;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--erp-warning-soft);
  border: 1px solid var(--erp-warning);
  color: var(--erp-warning);
  font-size: 0.85rem;
  line-height: 1.45;
  text-align: center;
}
.ccm-footer {
  grid-template-columns: minmax(0, 1fr);
  flex-shrink: 0;
  display: grid;
  gap: 12px;
  padding: 12px calc(14px + env(safe-area-inset-right, 0px)) calc(14px + env(safe-area-inset-bottom, 0px)) calc(14px + env(safe-area-inset-left, 0px));
  background: var(--erp-surface);
  border-top: 1px solid var(--erp-border);
}
.ccm-strip {
  display: flex;
  align-items: center;
  gap: 10px;
  overflow-x: auto;
  padding: 4px;
  scrollbar-width: thin;
}
.ccm-thumb-wrap {
  display: flex;
  align-items: center;
  flex-shrink: 0;
  height: 60px;
}
.ccm-thumb {
  width: 60px;
  height: 60px;
  padding: 0;
  border: 1.5px solid var(--erp-control-border);
  border-radius: 10px;
  overflow: hidden;
  background: var(--erp-subtle);
  cursor: pointer;
}
.ccm-thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}
.ccm-thumb-del {
  width: 44px;
  height: 44px;
  border-radius: 999px;
  border: 1px solid var(--erp-danger);
  background: var(--erp-danger-soft);
  color: var(--erp-danger);
  font-size: 15px;
  line-height: 1;
  display: grid;
  place-items: center;
  cursor: pointer;
  padding: 0;
}

.ccm-controls {
  display: grid;
  grid-template-columns: 1fr auto 1fr;
  align-items: center;
  gap: 12px;
}
.ccm-side-slot {
  display: flex;
  align-items: center;
  min-width: 0;
}
.ccm-side-slot--end {
  justify-content: flex-end;
}
.ccm-fallback-link {
  min-height: 44px;
  padding: 0 10px;
  border: 1px solid var(--erp-control-border);
  border-radius: 10px;
  background: transparent;
  color: var(--erp-text);
  font-size: 0.85rem;
  white-space: nowrap;
  cursor: pointer;
}
.ccm-shutter {
  width: 72px;
  height: 72px;
  border-radius: 999px;
  border: 4px solid var(--erp-text);
  background: transparent;
  padding: 5px;
  display: grid;
  place-items: center;
  cursor: pointer;
  transition: transform var(--erp-motion-fast) ease;
}
.ccm-shutter:active:not(:disabled) {
  transform: scale(0.94);
}
.ccm-shutter-inner {
  width: 100%;
  height: 100%;
  border-radius: 999px;
  background: var(--erp-text);
  display: block;
}
.ccm-shutter:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}
.ccm-done-btn {
  min-height: 44px;
  min-width: 86px;
  padding: 0 14px;
  border: 0;
  border-radius: 10px;
  background: var(--erp-accent);
  color: var(--erp-on-accent);
  font-size: 0.9rem;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
  cursor: pointer;
}
.ccm-done-btn:disabled {
  background: var(--erp-subtle);
  color: var(--erp-muted);
  cursor: not-allowed;
}
.ccm-btn {
  min-height: 44px;
  padding: 0 16px;
  border-radius: 10px;
  border: 1px solid transparent;
  font-size: 0.92rem;
  font-weight: 600;
  cursor: pointer;
}
.ccm-btn--primary {
  background: var(--erp-accent);
  color: var(--erp-on-accent);
}
.ccm-btn--secondary {
  background: var(--erp-subtle);
  border-color: var(--erp-control-border);
  color: var(--erp-text);
}
.ccm-btn--ghost {
  background: transparent;
  border-color: var(--erp-control-border);
  color: var(--erp-text);
}
.ccm-btn--danger {
  background: var(--erp-danger-soft);
  color: var(--erp-danger);
}
.ccm-preview {
  --erp-focus: #fff;
  position: absolute;
  inset: 0;
  z-index: 5;
  background: #05080d;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: calc(16px + env(safe-area-inset-top, 0px)) 16px calc(16px + env(safe-area-inset-bottom, 0px));
  gap: 16px;
}
.ccm-preview-img {
  max-width: 100%;
  max-height: calc(100% - 72px);
  object-fit: contain;
  border-radius: 8px;
}
.ccm-preview-bar {
  display: flex;
  gap: 12px;
}
.ccm-confirm {
  position: absolute;
  inset: 0;
  z-index: 6;
  background: #05080dd9;
  display: grid;
  place-items: center;
  padding: 20px 16px calc(20px + env(safe-area-inset-bottom, 0px));
  overflow-y: auto;
}
.ccm-confirm-card {
  width: min(100%, 340px);
  padding: 20px;
  border-radius: 16px;
  border: 1px solid var(--erp-border);
  background: var(--erp-surface);
  color: var(--erp-text);
  display: grid;
  gap: 12px;
}
.ccm-confirm-card h3 {
  margin: 0;
  font-size: 1.05rem;
}
.ccm-confirm-card p {
  margin: 0;
  font-size: 0.88rem;
  line-height: 1.55;
  color: var(--erp-muted);
}
.ccm-confirm-actions {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
  margin-top: 4px;
}
.ccm-overlay {
  overflow-y: auto;
  justify-content: safe center;
}
.ccm-confirm-actions button { padding-inline: 6px; }
@media (max-width: 360px) {
  .ccm-controls { gap: 6px; }
  .ccm-done-btn { padding-inline: 6px; }
}
@media (prefers-reduced-motion: reduce) {
  .ccm-flash,
  .ccm-spinner {
    animation: none;
  }
  .ccm-shutter:active:not(:disabled) { transform: none; }
  .ccm-shutter {
    transition: none;
  }
}
</style>
