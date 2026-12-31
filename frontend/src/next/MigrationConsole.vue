<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { api } from './api'

const emit = defineEmits(['migrated', 'navigate'])

const dragging = ref(false)
const fileInput = ref(null)
const selectedFile = ref(null)
const analyzing = ref(false)
const executing = ref(false)
const loadingRuns = ref(false)
const error = ref('')
const notice = ref('')
const analysis = ref(null)
const executionResult = ref(null)
const ledger = ref({ runs: [], mapped: [] })
const runsError = ref('')
let runsRequest
let analysisRequest
let disposed = false
const tableQuery = ref('')
const showTables = ref(false)
const sampleTab = ref('contracts')

const options = ref({
  migrateUsers: true,
  autoCreateMaintenanceProjects: true,
  syncMaintenanceCards: true,
  syncLegacyDocuments: true,
  syncNumberPools: true
})

const hasWork = computed(() => analysis.value?.mappingPlan?.some(row => row.enabled && row.count > 0))

watch(options, () => {
  if (!selectedFile.value) return
  analysis.value = null
  executionResult.value = null
  notice.value = '迁移选项已更改，请重新预检'
  error.value = ''
}, { deep: true, flush: 'sync' })

const filteredTables = computed(() => {
  const q = tableQuery.value.trim().toLowerCase()
  return (analysis.value?.tables || []).filter(t => !q || t.table.toLowerCase().includes(q))
})

const serviceLabels = {
  maintenance: '消防维保',
  fire_inspection: '消防检测',
  fire_assessment: '消防评定',
  fire_evaluation: '消防评估',
  other: '其他服务'
}

const dispositionLabels = {
  mapped: '自动映射',
  reference: '辅助参照',
  ignored: '安全跳过'
}

const entityLabels = {
  erp_identity: '系统登录账号',
  erp_employee: '员工档案',
  erp_maintenance_contact: '维保常用电话',
  erp_partner: '中间人 / 合作方',
  erp_customer: '甲方单位',
  erp_contract: '合同档案',
  erp_project: '工作项目（来自 zj_work_project）',
  erp_project_auto_wb: '自动补齐的维保项目',
  erp_maintenance_card_legacy_number: '维保卡防重号记录',
  erp_maintenance_card: '历史维保公示卡',
  erp_legacy_project_document: '历史项目文档与报告',
  erp_number_pool: '项目/合同编号池'
}

const actionLabels = {
  inserted: '新增',
  reused: '已存在更新/复用',
  matched: '按名称匹配关联',
  registered: '登记卡号',
  reserved_only: '仅登记卡号（未匹配合同项目）',
  skipped: '跳过',
  skipped_admin: '保留超级账户',
  skipped_deleted: '跳过已删除账号',
  synced: '已同步'
}

function formatBytes(n) {
  if (!Number.isFinite(n)) return '—'
  if (n < 1024) return n + ' B'
  if (n < 1024 * 1024) return (n / 1024).toFixed(1) + ' KB'
  return (n / (1024 * 1024)).toFixed(2) + ' MB'
}

function formatStatsEntries(countsObj) {
  if (!countsObj) return []
  return Object.entries(countsObj).map(([entity, breakdown]) => ({
    entity,
    label: entityLabels[entity] || entity,
    parts: Object.entries(breakdown || {}).map(([k, v]) => `${actionLabels[k] || '其他处理'} ${v}`)
  }))
}

async function loadRuns() {
  runsRequest?.abort()
  const controller = runsRequest = new AbortController()
  runsError.value = ''
  loadingRuns.value = true
  try {
    const data = await api('/migration/runs', { signal: controller.signal })
    if (!Array.isArray(data?.runs)) throw new Error('迁移记录格式异常')
    if (!controller.signal.aborted) ledger.value = data
  } catch (e) {
    if (!controller.signal.aborted) runsError.value = '迁移记录加载失败，请刷新记录重试'
  } finally {
    if (controller === runsRequest) loadingRuns.value = false
  }
}

function appendOptions(formData) {
  formData.append('migrateUsers', String(options.value.migrateUsers))
  formData.append('autoCreateMaintenanceProjects', String(options.value.autoCreateMaintenanceProjects))
  formData.append('syncMaintenanceCards', String(options.value.syncMaintenanceCards))
  formData.append('syncLegacyDocuments', String(options.value.syncLegacyDocuments))
  formData.append('syncNumberPools', String(options.value.syncNumberPools))
}

async function handleFile(file) {
  if (!file || executing.value) return
  resetSelection()
  if (!/\.(sql|txt)$/i.test(file.name) || !file.size || file.size > 100 * 1024 * 1024) {
    error.value = '请选择非空且不超过 100 MB 的 .sql 或 .txt 文件'
    return
  }
  selectedFile.value = file
  executionResult.value = null
  error.value = ''
  notice.value = ''
  await analyzeSelectedFile()
}

async function analyzeSelectedFile() {
  if (!selectedFile.value || analyzing.value || executing.value) return
  const controller = analysisRequest = new AbortController()
  analysis.value = null
  executionResult.value = null
  notice.value = ''
  analyzing.value = true
  error.value = ''
  try {
    const fd = new FormData()
    fd.append('file', selectedFile.value)
    appendOptions(fd)
    const data = await api('/migration/sql/analyze', { method: 'POST', body: fd, signal: controller.signal })
    if (controller.signal.aborted) return
    if (!data?.archiveSha256 || !Array.isArray(data.mappingPlan)) throw new Error('预检结果不完整，请重新预检')
    analysis.value = data
  } catch (e) {
    if (!controller.signal.aborted) error.value = /[一-龥]/.test(e.message) ? e.message : '预检失败，请检查网络并重试'
  } finally {
    if (controller === analysisRequest) analyzing.value = false
  }
}

async function executeMigration() {
  if (!hasWork.value || !selectedFile.value || executing.value || analyzing.value || executionResult.value) return
  const warning = analysis.value.alreadyMigratedBefore ? '该文件曾迁移过，将更新或复用已有数据。' : ''
  if (!window.confirm(warning + '确认按预检方案将「' + selectedFile.value.name + '」写入正式数据库？')) return
  executing.value = true
  error.value = ''
  notice.value = ''
  try {
    const fd = new FormData()
    if (analysis.value.stagingId) {
      fd.append('stagingId', analysis.value.stagingId)
      fd.append('expectedSha256', analysis.value.archiveSha256 || '')
    } else if (selectedFile.value) {
      fd.append('file', selectedFile.value)
    }
    appendOptions(fd)
    const res = await api('/migration/sql/execute', { method: 'POST', body: fd })
    if (disposed) return
    if (!res?.runId) throw new Error('未收到有效批次号')
    executionResult.value = res
    notice.value = `数据迁移已完成（批次 #${res.runId}，耗时 ${res.durationMs} ms）`
    await loadRuns()
    if (!disposed) emit('migrated')
  } catch (e) {
    if (disposed) return
    analysis.value = null
    error.value = (/[一-龥]/.test(e.message) ? e.message : '未确认迁移结果') + '。请先刷新迁移记录核对批次，再重新预检。'
  } finally {
    executing.value = false
  }
}

function onDrop(e) {
  dragging.value = false
  const file = e.dataTransfer?.files?.[0]
  if (file) void handleFile(file)
}

function onPick(e) {
  const file = e.target?.files?.[0]
  if (file) void handleFile(file)
  e.target.value = ''
}

function resetSelection() {
  if (executing.value) return
  analysisRequest?.abort()
  analyzing.value = false
  tableQuery.value = ''
  showTables.value = false
  sampleTab.value = 'contracts'
  selectedFile.value = null
  analysis.value = null
  executionResult.value = null
  error.value = ''
  notice.value = ''
}

onMounted(loadRuns)
onBeforeUnmount(() => {
  disposed = true
  analysisRequest?.abort()
  runsRequest?.abort()
})
</script>

<template>
  <section class="migration-page">
    <div class="section-heading">
      <div>
        <h2>旧版 SQL 数据迁移</h2>
        <p>将旧版系统（MySQL）导出的 <code>.sql</code> 文件直接拖入下方区域，系统将自动解析表结构、校验异常并重新映射为新版 ERP 数据（事务保护、可重复幂等执行）。</p>
      </div>
      <button type="button" class="secondary-button" :disabled="loadingRuns || executing" @click="loadRuns">
        {{ loadingRuns ? '刷新中…' : '刷新迁移记录' }}
      </button>
    </div>

    <p v-if="error" role="alert" class="message error">{{ error }}</p>
    <p v-if="notice" role="status" class="message success">{{ notice }}</p>

    <section class="panel drop-card">
      <div
        class="sql-dropzone"
        :class="{ dragging, busy: analyzing || executing }"
        tabindex="0"
        role="button" :aria-disabled="executing"
        @keydown.space.prevent="fileInput?.click()"
        @click="fileInput?.click()"
        @keydown.enter.prevent="fileInput?.click()"
        @dragenter.prevent="dragging = true"
        @dragover.prevent="dragging = true"
        @dragleave.prevent="dragging = false"
        @drop.prevent="onDrop"
      >
        <input ref="fileInput" type="file" accept=".sql,.txt" hidden :disabled="executing" @click.stop @change="onPick">
        <div class="drop-icon">SQL</div>
        <div class="drop-copy">
          <strong v-if="analyzing">正在解析并预演映射规则，请稍候…</strong>
          <strong v-else-if="selectedFile">已选择：{{ selectedFile.name }}（{{ formatBytes(selectedFile.size) }}）</strong>
          <strong v-else>将旧版数据库 <code>.sql</code> 文件拖放到此处，或点击选择文件</strong>
          <span>支持标准 mysqldump 导出的全库或单库脚本（最大 100MB）。页面仅作数据解析与重映射，不会直接执行任意 DDL/SQL。</span>
        </div>
      </div>

      <div class="option-grid">
        <label class="option-item">
          <input v-model="options.migrateUsers" type="checkbox" :disabled="analyzing || executing">
          <div>
            <b>迁移旧版系统账号</b>
            <small>迁移 <code>sys_user</code> 中有效员工账号及权限，初始密码统一设为 <code>123456</code>（保留现有 admin）。</small>
          </div>
        </label>
        <label class="option-item">
          <input v-model="options.autoCreateMaintenanceProjects" type="checkbox" :disabled="analyzing || executing">
          <div>
            <b>自动补齐维保项目</b>
            <small>旧版大量维保合同尚未在项目表中建档，开启后将自动生成对应维保项目并关联卡片状态。</small>
          </div>
        </label>
        <label class="option-item">
          <input v-model="options.syncMaintenanceCards" type="checkbox" :disabled="analyzing || executing">
          <div>
            <b>同步维保卡与防重号池</b>
            <small>登记全部历史维保卡编号防撞号，并为已匹配项目同步打印/邮寄状态及归档占位 PDF。</small>
          </div>
        </label>
        <label class="option-item">
          <input v-model="options.syncLegacyDocuments" type="checkbox" :disabled="analyzing || executing">
          <div>
            <b>迁移历史文档与报告记录</b>
            <small>将 <code>zj_project_document</code> 映射至项目历史归档记录（保留原报告编号与路径）。</small>
          </div>
        </label>
        <label class="option-item">
          <input v-model="options.syncNumberPools" type="checkbox" :disabled="analyzing || executing">
          <div>
            <b>同步编号池高水位</b>
            <small>把旧库各年份最大流水号写入新版编号池，防止新申请编号与旧版冲突。</small>
          </div>
        </label>
      </div>

      <div v-if="selectedFile" class="drop-actions">
        <button type="button" class="secondary-button" :disabled="analyzing || executing" @click="analyzeSelectedFile">
          {{ analyzing ? '正在解析…' : '按当前选项重新预检' }}
        </button>
        <button type="button" class="secondary-button" :disabled="executing" @click="resetSelection">
          清除重选
        </button>
      </div>
    </section>

    <section v-if="executionResult" class="panel result-card">
      <div class="result-head">
        <div>
          <span class="eyebrow">迁移完成</span>
          <h3>重映射迁移成功（批次 #{{ executionResult.runId }}）</h3>
          <p class="muted">文件 SHA-256：<code>{{ executionResult.archiveSha256?.slice(0, 16) }}…</code> · 耗时 {{ executionResult.durationMs }} ms</p>
        </div>
        <div class="result-links">
          <button type="button" class="primary-button" @click="emit('navigate', 'overview')">查看首页统计 →</button>
          <button type="button" class="secondary-button" @click="emit('navigate', 'business', 'contracts')">合同管理</button>
          <button type="button" class="secondary-button" @click="emit('navigate', 'business', 'projects', null, 'maintenance')">维保项目</button>
          <button type="button" class="secondary-button" @click="emit('navigate', 'business', 'projects', null, 'other')">其他技术服务</button>
        </div>
      </div>

      <div class="stats-grid">
        <div v-for="item in formatStatsEntries(executionResult.counts)" :key="item.entity" class="stat-box">
          <span class="stat-label">{{ item.label }}</span>
          <div class="stat-tags">
            <span v-for="(p, idx) in item.parts" :key="idx" class="stat-tag">{{ p }}</span>
          </div>
        </div>
      </div>
    </section>

    <template v-if="analysis">
      <section class="panel">
        <div class="panel-head">
          <div>
            <span class="eyebrow">迁移预检</span>
            <h3>自动重映射预检报告</h3>
          </div>
          <span class="status-pill" :class="{ warn: analysis.alreadyMigratedBefore }">
            {{ analysis.alreadyMigratedBefore ? '该 SQL 文件曾迁移过（支持幂等更新）' : '首次识别的 SQL 导出文件' }}
          </span>
        </div>

        <div class="meta-strip">
          <div><span>源数据库</span><b>{{ analysis.sourceDatabase || '未标明' }}</b></div>
          <div><span>MySQL 版本</span><b>{{ analysis.serverVersion || '—' }}</b></div>
          <div><span>导出时间</span><b>{{ analysis.dumpCompletedAt || '—' }}</b></div>
          <div><span>识别表数量</span><b>{{ analysis.tableCount }} 张</b></div>
          <div><span>总记录行</span><b>{{ analysis.totalSourceRows }} 条</b></div>
          <div><span>SHA-256</span><b><code>{{ analysis.archiveSha256?.slice(0, 16) }}…</code></b></div>
        </div>

        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>业务模块</th>
                <th>旧版源表</th>
                <th>新版目标表</th>
                <th>预计处理条数</th>
                <th>重映射规则说明</th>
                <th>状态</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in analysis.mappingPlan" :key="row.label">
                <td><b>{{ row.label }}</b></td>
                <td><code>{{ row.source }}</code></td>
                <td><code>{{ row.target }}</code></td>
                <td><b>{{ row.count }}</b></td>
                <td class="muted-cell">{{ row.note }}</td>
                <td>
                  <span class="mini-badge" :class="row.enabled ? 'ok' : 'off'">
                    {{ row.enabled ? '启用' : '跳过' }}
                  </span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <p v-if="!hasWork" class="empty">当前方案没有可迁移的记录，请检查文件和选项。</p>
        <div v-else-if="!executionResult" class="execute-bar">
          <p class="muted">确认以上映射方案无误后，点击右侧按钮将全部数据一次性事务写入新版 ERP 数据库。</p>
          <button type="button" class="primary-button" :disabled="executing || analyzing" @click="executeMigration">
            {{ executing ? '正在执行自动重映射迁移…' : '确认并执行自动重映射迁移 →' }}
          </button>
        </div>
      </section>

      <section v-if="analysis.warnings?.length" class="panel">
        <h3>数据清洗与自动兼容说明</h3>
        <div class="warning-list">
          <div v-for="(w, i) in analysis.warnings" :key="i" class="warning-item" :class="w.level">
            <div class="warning-title">
              <b>{{ w.title }}</b>
              <span class="warning-count">{{ w.count }} 条</span>
            </div>
            <p>{{ w.detail }}</p>
          </div>
        </div>
      </section>

      <section v-if="analysis.samples" class="panel">
        <div class="panel-head">
          <div>
            <h3>重映射样本对比预览</h3>
            <p class="muted">展示前几条记录如何由旧版表结构重映射至新版规范字段。</p>
          </div>
          <div class="tab-pills">
            <button type="button" :class="{ active: sampleTab === 'contracts' }" @click="sampleTab = 'contracts'">合同样本</button>
            <button type="button" :class="{ active: sampleTab === 'projects' }" @click="sampleTab = 'projects'">项目样本</button>
          </div>
        </div>

        <p v-if="!analysis.samples[sampleTab]?.length" class="empty">当前分类暂无样本</p>
        <div v-else-if="sampleTab === 'contracts'" class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>旧版来源</th>
                <th>旧合同编号</th>
                <th>系统编号（编号池）</th>
                <th>其他编号</th>
                <th>合同名称</th>
                <th>业务类型</th>
                <th>推算状态</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(c, i) in analysis.samples.contracts" :key="i">
                <td><code>{{ c.legacySource }}</code></td>
                <td>{{ c.legacyContractId }}</td>
                <td><b>{{ c.mappedContractNo }}</b></td>
                <td>{{ c.externalContractNo || '—' }}</td>
                <td>{{ c.title }}</td>
                <td>{{ serviceLabels[c.serviceType] || '未知服务' }}</td>
                <td><span class="mini-badge ok">{{ c.status === 'completed' ? '已完成/到期' : c.status === 'planned' ? '计划中' : c.status === 'in_progress' ? '执行中' : '未知状态' }}</span></td>
              </tr>
            </tbody>
          </table>
        </div>

        <div v-else class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>旧项目 ID</th>
                <th>旧类型代码</th>
                <th>系统项目编号</th>
                <th>其他编号</th>
                <th>项目名称</th>
                <th>新版服务分类</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(p, i) in analysis.samples.projects" :key="i">
                <td>#{{ p.legacyId }}</td>
                <td><code>{{ p.legacyType }}</code></td>
                <td><b>{{ p.projectNo }}</b></td>
                <td>{{ p.externalProjectNo || '—' }}</td>
                <td>{{ p.name }}</td>
                <td>{{ serviceLabels[p.mappedServiceType] || '未知服务' }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section class="panel">
        <div class="panel-head">
          <div>
            <h3>SQL 文件内全部数据表解析清单（{{ filteredTables.length }}）</h3>
            <p class="muted">未业务使用的日志表与历史冗余快照表会自动跳过，保障新版库整洁。</p>
          </div>
          <div class="table-tools">
            <input v-if="showTables" v-model="tableQuery" placeholder="筛选表名…" aria-label="筛选表名">
            <button type="button" class="secondary-button" @click="showTables = !showTables">
              {{ showTables ? '收起表清单' : '展开全部源表清单' }}
            </button>
          </div>
        </div>
        <p v-if="showTables && !filteredTables.length" class="empty">暂无符合条件的源表</p>
        <div v-else-if="showTables" class="table-wrap scroll-tall">
          <table>
            <thead>
              <tr>
                <th>源表名</th>
                <th>记录数</th>
                <th>处理方式</th>
                <th>映射去向</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="t in filteredTables" :key="t.table">
                <td><code>{{ t.table }}</code></td>
                <td>{{ t.rows }}</td>
                <td><span class="mini-badge" :class="t.disposition">{{ dispositionLabels[t.disposition] || '未知处理方式' }}</span></td>
                <td class="muted-cell">{{ t.target }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>

    <section class="panel">
      <h3>已提交的迁移批次账本</h3>
      <p v-if="runsError" class="message error" role="alert">{{ runsError }}</p>
      <p v-if="loadingRuns && !ledger.runs.length" role="status">正在加载迁移记录…</p>
      <p v-else-if="!runsError && !ledger.runs.length" class="empty">当前数据库暂无历史迁移批次，上传上方 SQL 文件即可开始迁移。</p>
      <template v-else-if="ledger.runs.length">
        <div class="run-list">
          <details v-for="r in ledger.runs" :key="r.id" class="run-item">
            <summary>
              <span><b>批次 #{{ r.id }}</b> · {{ r.source_namespace }}</span>
              <span class="muted">{{ r.created_at }} · SHA {{ String(r.archive_sha256 || '').slice(0, 12) }}…</span>
            </summary>
            <pre class="run-json">{{ typeof r.summary_json === 'string' ? r.summary_json : JSON.stringify(r.summary_json, null, 2) }}</pre>
          </details>
        </div>

        <div v-if="ledger.mapped?.length" class="table-wrap mapped-summary">
          <table>
            <thead>
              <tr>
                <th>来源命名空间</th>
                <th>旧版表</th>
                <th>新版目标表</th>
                <th>累计已映射条数</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="m in ledger.mapped" :key="m.source_namespace + '-' + m.source_table + '-' + m.target_table">
                <td>{{ m.source_namespace }}</td>
                <td><code>{{ m.source_table }}</code></td>
                <td><code>{{ m.target_table }}</code></td>
                <td><b>{{ m.mapped_count }}</b></td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>
    </section>
  </section>
</template>

<style scoped>
.migration-page { font-variant-numeric: tabular-nums; overflow-wrap: anywhere; grid-template-columns: minmax(0, 1fr); display: grid; gap: 18px; }
.migration-page h2, .migration-page h3, .migration-page p { margin: 0; }
.drop-card { display: grid; gap: 18px; }
.sql-dropzone {
  display: flex;
  align-items: center;
  gap: 18px;
  padding: 28px 24px;
  border: 2px dashed var(--erp-control-border);
  border-radius: 12px;
  background: var(--erp-subtle);
  cursor: pointer;
  transition: border-color var(--erp-motion-fast) ease, background-color var(--erp-motion-fast) ease;
}
.sql-dropzone:hover, .sql-dropzone.dragging {
  border-color: var(--erp-accent);
  background: var(--erp-accent-soft);
}
.sql-dropzone.busy {
  opacity: .72;
  cursor: wait;
}
.drop-icon {
  width: 52px;
  height: 52px;
  border-radius: 12px;
  background: var(--erp-accent);
  color: var(--erp-on-accent);
  display: grid;
  place-items: center;
  font-weight: 800;
  font-size: 14px;
  letter-spacing: .04em;
  flex: 0 0 52px;
}
.drop-copy { display: grid; gap: 6px; }
.drop-copy strong { font-size: 15px; color: var(--erp-text); }
.drop-copy span { font-size: 12px; color: var(--erp-muted); line-height: 1.6; }
.option-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 12px;
}
.option-item {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 12px 14px;
  border: 1px solid var(--erp-border);
  border-radius: 10px;
  background: var(--erp-surface);
  cursor: pointer;
}
.option-item input { margin-top: 3px; flex: 0 0 auto; }
.option-item b { display: block; font-size: 13px; margin-bottom: 3px; }
.option-item small { display: block; font-size: 12px; color: var(--erp-muted); line-height: 1.5; }
.drop-actions { display: flex; gap: 10px; flex-wrap: wrap; }

.panel-head, .result-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.panel-head h3, .result-head h3 { margin-top: 4px; font-size: 16px; }
.meta-strip {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 10px;
  padding: 14px;
  border-radius: 10px;
  background: var(--erp-subtle);
  margin-bottom: 16px;
}
.meta-strip div { display: grid; gap: 3px; }
.meta-strip span { font-size: 11px; color: var(--erp-muted); }
.meta-strip b { font-size: 13px; }
.status-pill {
  font-size: 12px;
  font-weight: 600;
  padding: 5px 12px;
  border-radius: 999px;
  background: var(--erp-accent-soft);
  color: var(--erp-accent);
}
.status-pill.warn {
  background: var(--erp-warning-soft);
  color: var(--erp-warning);
}
.execute-bar {
  margin-top: 18px;
  padding-top: 16px;
  border-top: 1px solid var(--erp-divider);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}
.mini-badge {
  display: inline-block;
  padding: 2px 8px;
  border-radius: 6px;
  font-size: 11px;
  font-weight: 600;
  white-space: nowrap;
}
.mini-badge.ok, .mini-badge.mapped { background: var(--erp-success-soft); color: var(--erp-success); }
.mini-badge.reference { background: var(--erp-accent-soft); color: var(--erp-accent); }
.mini-badge.off, .mini-badge.ignored { background: var(--erp-subtle); color: var(--erp-muted); }
.muted-cell { color: var(--erp-muted); font-size: 12px; }

.warning-list { display: grid; gap: 10px; margin-top: 12px; }
.warning-item {
  padding: 12px 14px;
  border-radius: 10px;
  border: 1px solid var(--erp-border);
  background: var(--erp-subtle);
}
.warning-item.warn {
  border-color: var(--erp-warning);
  background: var(--erp-warning-soft);
}
.warning-item.warn .warning-count { color: var(--erp-warning); }
.warning-title { display: flex; justify-content: space-between; align-items: center; gap: 12px; margin-bottom: 4px; font-size: 13px; }
.warning-count { font-size: 12px; font-weight: 700; color: var(--erp-accent); }
.warning-item p { font-size: 12px; color: var(--erp-muted); line-height: 1.6; }

.tab-pills { display: flex; flex-wrap: wrap; gap: 6px; }
.tab-pills button {
  padding: 6px 12px;
  border-radius: 8px;
  border: 1px solid var(--erp-control-border);
  background: var(--erp-surface);
  color: var(--erp-text);
  font-size: 12px;
  cursor: pointer;
}
.tab-pills button.active {
  background: var(--erp-accent);
  border-color: var(--erp-accent);
  color: var(--erp-on-accent);
}

.result-card { border-color: var(--erp-success); }
.result-links { display: flex; gap: 8px; flex-wrap: wrap; }
.stats-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: 10px;
}
.stat-box {
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--erp-subtle);
  display: grid;
  gap: 6px;
}
.stat-label { font-size: 12px; font-weight: 600; color: var(--erp-text); }
.stat-tags { display: flex; gap: 6px; flex-wrap: wrap; }
.stat-tag {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--erp-surface);
  border: 1px solid var(--erp-border);
}

.table-tools { display: flex; gap: 8px; align-items: center; }
.table-tools input {
  padding: 7px 10px;
  border-radius: 8px;
  border: 1px solid var(--erp-control-border);
  background: var(--erp-surface);
  color: var(--erp-text);
  font: inherit;
  font-size: 12px;
}
.scroll-tall { max-height: 440px; overflow: auto; }
.run-list { display: grid; gap: 8px; margin-top: 12px; }
.run-item {
  min-width: 0;
  border: 1px solid var(--erp-border);
  border-radius: 8px;
  padding: 10px 12px;
}
.run-item summary {
  cursor: pointer;
  display: flex;
  justify-content: space-between;
  gap: 12px;
  font-size: 13px;
}
.run-json {
  margin: 10px 0 0;
  padding: 10px;
  border-radius: 8px;
  background: var(--erp-subtle);
  font-size: 12px;
  overflow: auto;
  max-height: 260px;
}
.mapped-summary { margin-top: 14px; }
code {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
}

.tab-pills button, .table-tools input { min-height: 38px; }
@media (prefers-reduced-motion: reduce) {
  .sql-dropzone { transition: none; }
}
@media (max-width: 767.98px) {
  .migration-page button, .run-item summary, .table-tools input { min-height: 44px; }
  .migration-page { grid-template-columns: minmax(0, 1fr); gap: 14px; min-width: 0; max-width: 100%; }
  .drop-card, .result-card, .migration-page .panel { grid-template-columns: minmax(0, 1fr); min-width: 0; max-width: 100%; }
  .sql-dropzone { flex-direction: column; align-items: flex-start; padding: 18px 16px; gap: 12px; }
  .option-grid, .stats-grid { grid-template-columns: 1fr; }
  .meta-strip { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .drop-actions, .result-links { width: 100%; }
  .drop-actions button, .result-links button { flex: 1 1 100%; justify-content: center; }
  .execute-bar { flex-direction: column; align-items: stretch; }
  .execute-bar button { width: 100%; justify-content: center; }
  .table-tools { width: 100%; flex-wrap: wrap; }
  .table-tools input { flex: 1 1 100%; min-width: 0; }
  .table-tools button { width: 100%; justify-content: center; }
  .run-item summary { flex-direction: column; gap: 4px; }
}
</style>
