<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { api } from './api'

const loading = ref(false)
const upnpBusy = ref(false)
const error = ref('')
const notice = ref('')
const statusData = ref(null)
const copiedUrl = ref(false)
const autoRefresh = ref(false)
let refreshTimer = null
let copyTimer = null
let disposed = false
let formDirty = false
const lifetime = new AbortController()

const upnpForm = ref({
  enabled: true,
  externalPort: 8089,
  internalPort: 8089,
  protocol: 'TCP',
  leaseSeconds: 3600,
  description: 'ZJERP-Next'
})

const upnpState = computed(() => statusData.value?.upnp?.status || 'idle')
const upnpBadge = computed(() => ({
  mapped: { text: '已映射公网 IPv4', cls: 'ok' },
  discovering: { text: '正在搜索网关…', cls: 'info' },
  no_gateway: { text: '未检测到 UPnP 网关', cls: 'warn' },
  disabled: { text: '已停用', cls: 'muted' },
  error: { text: '映射失败', cls: 'danger' },
  idle: { text: '未初始化', cls: 'muted' }
}[upnpState.value] || { text: '状态未知', cls: 'muted' }))

const heapPercent = computed(() => {
  const rt = statusData.value?.runtime
  if (!rt?.heapMaxBytes) return 0
  return Math.min(100, Math.round((rt.heapUsedBytes / rt.heapMaxBytes) * 100))
})

const storagePercent = computed(() => {
  const st = statusData.value?.runtime?.storage
  if (!st?.totalBytes) return 0
  const used = Math.max(0, st.totalBytes - (st.usableBytes || 0))
  return Math.min(100, Math.round((used / st.totalBytes) * 100))
})

const tableLabelMap = {
  identities: '登录账号',
  employees: '员工档案',
  partners: '中间人 / 合作方',
  customers: '甲方单位',
  contracts: '合同记录',
  projects: '项目总数',
  maintenanceCards: '维保公示卡',
  files: '归档文件',
  migrationRuns: '迁移批次'
}

function formatBytes(bytes) {
  if (!Number.isFinite(bytes)) return '—'
  if (bytes < 1024) return bytes + ' B'
  if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB'
  if (bytes < 1024 * 1024 * 1024) return (bytes / (1024 * 1024)).toFixed(2) + ' MB'
  return (bytes / (1024 * 1024 * 1024)).toFixed(2) + ' GB'
}

function formatDuration(ms) {
  if (!Number.isFinite(ms) || ms < 0) return '—'
  const totalSec = Math.floor(ms / 1000)
  const d = Math.floor(totalSec / 86400)
  const h = Math.floor((totalSec % 86400) / 3600)
  const m = Math.floor((totalSec % 3600) / 60)
  const s = totalSec % 60
  if (d > 0) return `${d}天 ${h}小时 ${m}分`
  if (h > 0) return `${h}小时 ${m}分 ${s}秒`
  if (m > 0) return `${m}分 ${s}秒`
  return `${s}秒`
}

function formatTime(iso) {
  if (!iso) return '—'
  return String(iso).replace('T', ' ').slice(0, 19)
}

function syncFormFromStatus(u) {
  if (!u) return
  formDirty = false
  upnpForm.value = {
    enabled: !!u.enabled,
    externalPort: Number(u.externalPort) || 8089,
    internalPort: Number(u.internalPort) || 8089,
    protocol: u.protocol || 'TCP',
    leaseSeconds: Number(u.leaseSeconds ?? 3600),
    description: u.description || 'ZJERP-Next'
  }
}

async function loadStatus() {
  if (loading.value || upnpBusy.value || disposed) return
  loading.value = true
  error.value = ''
  try {
    const res = await api('/system/status', { signal: lifetime.signal })
    if (disposed) return
    statusData.value = res
    if (!formDirty) syncFormFromStatus(res.upnp)
  } catch (e) {
    if (!disposed) error.value = /[一-龥]/.test(e.message) ? e.message : '请求失败，请检查网络并重试'
  } finally {
    loading.value = false
  }
}

async function applyUpnp() {
  if (upnpBusy.value || loading.value || disposed) return
  upnpBusy.value = true
  error.value = ''
  notice.value = ''
  try {
    const res = await api('/system/upnp/refresh', {
      method: 'POST',
      body: JSON.stringify({
        enabled: true,
        externalPort: Number(upnpForm.value.externalPort),
        internalPort: Number(upnpForm.value.internalPort),
        protocol: upnpForm.value.protocol,
        leaseSeconds: Number(upnpForm.value.leaseSeconds),
        description: upnpForm.value.description
      })
    })
    if (disposed) return
    if (statusData.value) statusData.value.upnp = res
    syncFormFromStatus(res)
    notice.value = res.statusMessage || 'UPnP 映射检查已完成'
  } catch (e) {
    if (!disposed) error.value = /[一-龥]/.test(e.message) ? e.message : '请求失败，请检查网络并重试'
  } finally {
    upnpBusy.value = false
  }
}

async function disableUpnp() {
  if (upnpBusy.value || loading.value || disposed) return
  upnpBusy.value = true
  error.value = ''
  notice.value = ''
  try {
    const res = await api('/system/upnp/unmap', { method: 'POST' })
    if (disposed) return
    if (statusData.value) statusData.value.upnp = res
    syncFormFromStatus(res)
    notice.value = res.statusMessage || '已关闭 UPnP 自动端口转发'
  } catch (e) {
    if (!disposed) error.value = /[一-龥]/.test(e.message) ? e.message : '请求失败，请检查网络并重试'
  } finally {
    upnpBusy.value = false
  }
}

async function copyPublicUrl(url) {
  if (!url) return
  try {
    if (window.isSecureContext && navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(url)
    } else {
      const previous = document.activeElement
      const field = document.createElement('textarea')
      field.value = url
      field.readOnly = true
      field.style.cssText = 'position:fixed;top:0;left:0;opacity:0'
      document.body.appendChild(field)
      try {
        field.focus()
        field.select()
        if (!document.execCommand('copy')) throw new Error('Copy failed')
      } finally {
        field.remove()
        previous?.focus?.({ preventScroll: true })
      }
    }
    if (disposed) return
    clearTimeout(copyTimer)
    copiedUrl.value = true
    notice.value = '已复制公司 IPv4 访问地址：' + url
    copyTimer = setTimeout(() => { copiedUrl.value = false }, 2000)
  } catch {
    error.value = '复制失败，请手动复制：' + url
  }
}

function toggleAutoRefresh() {
  autoRefresh.value = !autoRefresh.value
  if (refreshTimer) {
    clearInterval(refreshTimer)
    refreshTimer = null
  }
  if (autoRefresh.value) {
    refreshTimer = setInterval(() => { void loadStatus() }, 15000)
  }
}

onMounted(loadStatus)
onBeforeUnmount(() => {
  disposed = true
  lifetime.abort()
  clearTimeout(copyTimer)
  if (refreshTimer) clearInterval(refreshTimer)
})
</script>

<template>
  <section class="system-status-page">
    <div class="section-heading">
      <div>
        <h2>系统状态与服务监控</h2>
        <p>实时查看 UPnP 自动端口转发（公司公网 IPv4）、PostgreSQL 数据库健康度、JVM 运行指标与文件存储空间。</p>
      </div>
      <div class="head-actions">
        <button type="button" class="secondary-button" :class="{ active: autoRefresh }" @click="toggleAutoRefresh">
          {{ autoRefresh ? '自动刷新中（15 秒）' : '开启自动刷新' }}
        </button>
        <button type="button" class="primary-button" :disabled="loading || upnpBusy" @click="loadStatus">
          {{ loading ? '检测中…' : '刷新全部状态' }}
        </button>
      </div>
    </div>

    <p v-if="error" role="alert" class="message error">{{ error }}</p>
    <p v-if="notice" role="status" class="message success">{{ notice }}</p>

    <template v-if="statusData">
      <!-- UPnP Card -->
      <section class="panel status-card">
        <div class="card-head">
          <div>
            <span class="eyebrow">网络映射</span>
            <h3>UPnP 自动端口转发（公司 IPv4 映射）</h3>
            <p class="muted">{{ statusData.upnp?.statusMessage }}</p>
          </div>
          <span class="status-pill" :class="upnpBadge.cls">{{ upnpBadge.text }}</span>
        </div>

        <div class="kv-grid">
          <div class="kv-item highlight">
            <span>公司公网 IPv4</span>
            <b>{{ statusData.upnp?.externalIp || '未获取到公网 IP' }}</b>
          </div>
          <div class="kv-item">
            <span>转发规则</span>
            <b>
              {{ statusData.upnp?.protocol || 'TCP' }} :{{ statusData.upnp?.externalPort }} → {{ statusData.upnp?.internalIp || '—' }}:{{ statusData.upnp?.internalPort }}
            </b>
          </div>
          <div class="kv-item">
            <span>发现网关设备</span>
            <b>{{ statusData.upnp?.gatewayName || '未发现' }}<template v-if="statusData.upnp?.gatewayHost"> ({{ statusData.upnp.gatewayHost }})</template></b>
          </div>
          <div class="kv-item">
            <span>最近检查 / 续约</span>
            <b>{{ formatTime(statusData.upnp?.lastSuccessAt || statusData.upnp?.lastAttemptAt) }}</b>
          </div>
        </div>

        <div v-if="statusData.upnp?.publicUrl" class="public-url-bar">
          <div>
            <small>外部访问入口（公司 IPv4）</small>
            <b>{{ statusData.upnp.publicUrl }}</b>
          </div>
          <button type="button" class="secondary-button" @click="copyPublicUrl(statusData.upnp.publicUrl)">
            {{ copiedUrl ? '已复制链接' : '复制访问链接' }}
          </button>
        </div>

        <form class="upnp-form" @input="formDirty = true" @submit.prevent="applyUpnp">
          <label>
            外部端口（公司 IPv4）
            <input v-model.number="upnpForm.externalPort" type="number" min="1" max="65535" required :disabled="upnpBusy">
          </label>
          <label>
            本机服务端口
            <input v-model.number="upnpForm.internalPort" type="number" min="1" max="65535" required :disabled="upnpBusy">
          </label>
          <label>
            协议
            <select v-model="upnpForm.protocol" :disabled="upnpBusy">
              <option value="TCP">TCP</option>
              <option value="UDP">UDP</option>
            </select>
          </label>
          <label>
            租期（秒，0 表示永久）
            <input v-model.number="upnpForm.leaseSeconds" type="number" min="0" max="86400" required :disabled="upnpBusy">
          </label>
          <label>
            映射描述名称
            <input v-model.trim="upnpForm.description" maxlength="64" required :disabled="upnpBusy">
          </label>
          <div class="upnp-actions">
            <button type="submit" class="primary-button" :disabled="upnpBusy || loading">
              {{ upnpBusy ? '正在探测网关…' : '立即 UPnP 自动映射' }}
            </button>
            <button type="button" class="secondary-button" :disabled="upnpBusy || loading" @click="disableUpnp">
              移除映射并停用
            </button>
          </div>
        </form>
      </section>

      <!-- Database Card -->
      <section class="panel status-card">
        <div class="card-head">
          <div>
            <span class="eyebrow">数据库监控</span>
            <h3>数据库服务状态</h3>
            <p class="muted">{{ statusData.database?.version || '版本未知' }}</p>
          </div>
          <span class="status-pill" :class="statusData.database?.status === 'UP' ? 'ok' : 'danger'">
            {{ statusData.database?.status === 'UP' ? `运行正常 · ${statusData.database.latencyMs} ms` : '连接异常' }}
          </span>
        </div>

        <div class="kv-grid">
          <div class="kv-item">
            <span>当前数据库</span>
            <b>{{ statusData.database?.databaseName || '—' }}</b>
          </div>
          <div class="kv-item">
            <span>数据库占用空间</span>
            <b>{{ formatBytes(statusData.database?.sizeBytes) }}</b>
          </div>
          <div class="kv-item">
            <span>当前活跃连接</span>
            <b>{{ statusData.database?.activeConnections ?? '—' }}</b>
          </div>
          <div class="kv-item">
            <span>实例启动时间</span>
            <b>{{ formatTime(statusData.database?.startedAt) }}</b>
          </div>
        </div>

        <div v-if="statusData.database?.tableCounts" class="counts-grid">
          <div v-for="(val, key) in statusData.database.tableCounts" :key="key" class="count-box">
            <span>{{ tableLabelMap[key] || key }}</span>
            <b>{{ val }}</b>
          </div>
        </div>
      </section>

      <!-- Runtime & Storage Card -->
      <section class="panel status-card">
        <div class="card-head">
          <div>
            <span class="eyebrow">运行环境</span>
            <h3>应用运行环境、存储与网卡信息</h3>
            <p class="muted">检查时间：{{ formatTime(statusData.checkedAt) }} · 主机名：{{ statusData.runtime?.hostname }}</p>
          </div>
          <span class="status-pill ok">API 服务在线</span>
        </div>

        <div class="kv-grid">
          <div class="kv-item">
            <span>Java / 系统架构</span>
            <b>Java {{ statusData.runtime?.javaVersion }} · {{ statusData.runtime?.osName }}</b>
          </div>
          <div class="kv-item">
            <span>连续运行时长</span>
            <b>{{ formatDuration(statusData.runtime?.uptimeMs) }}</b>
          </div>
          <div class="kv-item">
            <span>业务时区 / CPU 核数</span>
            <b>{{ statusData.runtime?.timezone }} · {{ statusData.runtime?.cpuCores }} 核</b>
          </div>
          <div class="kv-item">
            <span>附件存储目录</span>
            <b class="mono-sm">{{ statusData.runtime?.storage?.storageRoot || '—' }}</b>
          </div>
        </div>

        <div class="bars-grid">
          <div class="bar-card">
            <div class="bar-head">
              <span>JVM 堆内存使用</span>
              <b>{{ formatBytes(statusData.runtime?.heapUsedBytes) }} / {{ formatBytes(statusData.runtime?.heapMaxBytes) }}（{{ heapPercent }}%）</b>
            </div>
            <div class="bar-track"><span :style="{ width: heapPercent + '%' }"></span></div>
          </div>
          <div class="bar-card">
            <div class="bar-head">
              <span>磁盘空间（归档附件 {{ formatBytes(statusData.runtime?.storage?.archivedFileBytes) }}）</span>
              <b>可用 {{ formatBytes(statusData.runtime?.storage?.usableBytes) }} / 总计 {{ formatBytes(statusData.runtime?.storage?.totalBytes) }}</b>
            </div>
            <div class="bar-track"><span :style="{ width: storagePercent + '%' }"></span></div>
          </div>
        </div>

        <div v-if="statusData.runtime?.networkInterfaces?.length" class="net-section">
          <h4>检测到的本机局域网 IPv4 接口</h4>
          <div class="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>接口名称</th>
                  <th>网卡描述</th>
                  <th>IPv4 地址</th>
                  <th>类型</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(n, idx) in statusData.runtime.networkInterfaces" :key="idx">
                  <td><code>{{ n.interfaceName }}</code></td>
                  <td>{{ n.displayName }}</td>
                  <td><b>{{ n.ipAddress }}</b></td>
                  <td>{{ n.virtual ? '虚拟网卡' : '物理/标准网卡' }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
      </section>
    </template>
  </section>
</template>

<style scoped>
.system-status-page { overflow-wrap: anywhere; font-variant-numeric: tabular-nums; display: grid; gap: 18px; }
.system-status-page h2, .system-status-page h3, .system-status-page h4, .system-status-page p { margin: 0; }
.head-actions { display: flex; gap: 10px; flex-wrap: wrap; }
.head-actions button.active { border-color: var(--erp-accent); color: var(--erp-accent); background: var(--erp-accent-soft); }

.status-card { display: grid; gap: 16px; }
.card-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.card-head h3 { margin: 4px 0; font-size: 16px; }
.status-pill {
  padding: 5px 12px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 700;
  white-space: nowrap;
}
.status-pill.ok { background: var(--erp-success-soft); color: var(--erp-success); }
.status-pill.info { background: var(--erp-accent-soft); color: var(--erp-accent); }
.status-pill.warn { background: var(--erp-warning-soft); color: var(--erp-warning); }
.status-pill.danger { background: var(--erp-danger-soft); color: var(--erp-danger); }
.status-pill.muted { background: var(--erp-subtle); color: var(--erp-muted); }

.kv-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: 10px;
}
.kv-item {
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--erp-subtle);
  display: grid;
  gap: 4px;
}
.kv-item.highlight {
  border: 1px solid color-mix(in srgb, var(--erp-accent) 28%, transparent);
  background: var(--erp-accent-soft);
}
.kv-item span { font-size: 11px; color: var(--erp-muted); }
.kv-item b { font-size: 13px; overflow-wrap: anywhere; }
.mono-sm { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 12px !important; }

.public-url-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 12px 16px;
  border-radius: 10px;
  border: 1px solid var(--erp-success);
  background: var(--erp-success-soft);
}
.public-url-bar small { display: block; font-size: 11px; color: var(--erp-muted); }
.public-url-bar b { font-size: 14px; color: var(--erp-success); }

.upnp-form {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
  gap: 12px;
  padding-top: 14px;
  border-top: 1px solid var(--erp-border);
  align-items: end;
}
.upnp-form label { display: grid; gap: 6px; font-size: 12px; font-weight: 600; color: var(--erp-muted); }
.upnp-form input, .upnp-form select {
  min-height: 38px;
  width: 100%;
  box-sizing: border-box;
  border: 1px solid var(--erp-control-border);
  border-radius: 8px;
  padding: 9px 11px;
  font: inherit;
  font-size: 13px;
  background: var(--erp-surface);
  color: var(--erp-text);
}
.upnp-actions { grid-column: 1 / -1; display: flex; gap: 10px; flex-wrap: wrap; }

.counts-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(130px, 1fr));
  gap: 10px;
}
.count-box {
  padding: 12px;
  border-radius: 10px;
  border: 1px solid var(--erp-border);
  background: var(--erp-surface);
  display: grid;
  gap: 4px;
}
.count-box span { font-size: 11px; color: var(--erp-muted); }
.count-box b { font-size: 20px; font-variant-numeric: tabular-nums; }

.bars-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(260px, 1fr)); gap: 12px; }
.bar-card {
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--erp-subtle);
  display: grid;
  gap: 8px;
}
.bar-head { display: flex; justify-content: space-between; gap: 8px; font-size: 12px; flex-wrap: wrap; }
.bar-head span { color: var(--erp-muted); }
.bar-track { height: 7px; border-radius: 999px; background: var(--erp-border); overflow: hidden; }
.bar-track span { display: block; height: 100%; border-radius: 999px; background: var(--erp-accent); transition: width var(--erp-motion-menu) ease; }
@media (prefers-reduced-motion: reduce) {
  .bar-track span { transition: none; }
}

.net-section { min-width: 0; grid-template-columns: minmax(0, 1fr); display: grid; gap: 10px; }
.net-section h4 { font-size: 13px; color: var(--erp-text); }

@media (max-width: 767.98px) {
  .system-status-page button, .upnp-form input, .upnp-form select { min-height: 44px; }
  .system-status-page { grid-template-columns: minmax(0, 1fr); gap: 14px; min-width: 0; max-width: 100%; }
  .status-card { grid-template-columns: minmax(0, 1fr); min-width: 0; max-width: 100%; }
  .head-actions { width: 100%; display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
  .head-actions button { width: 100%; justify-content: center; }
  .kv-grid, .bars-grid, .upnp-form { grid-template-columns: 1fr; }
  .counts-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .public-url-bar { flex-direction: column; align-items: stretch; }
  .public-url-bar b { overflow-wrap: anywhere; }
  .public-url-bar button { width: 100%; justify-content: center; }
  .upnp-actions { flex-direction: column; }
  .upnp-actions button { width: 100%; justify-content: center; }
}
</style>
