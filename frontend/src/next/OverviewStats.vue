<script setup>
import { computed } from 'vue'

const props = defineProps({
  stats: { type: Object, default: null },
  permissions: { type: Array, default: () => [] }
})

const emit = defineEmits(['navigate'])
const can = p => props.permissions.includes(p)
const num = v => Number(v || 0)

function pct(part, total) {
  const t = num(total)
  if (t <= 0) return 0
  return Math.min(100, Math.round((num(part) / t) * 100))
}

const CIRC = 2 * Math.PI * 30 // r = 30 -> ~188.4956

function ringDash(part, total) {
  const ratio = num(total) > 0 ? Math.min(1, Math.max(0, num(part) / num(total))) : 0
  const len = ratio * CIRC
  return `${len.toFixed(2)} ${(CIRC - len).toFixed(2)}`
}

function segments(items) {
  const total = items.reduce((s, x) => s + Math.max(0, num(x.value)), 0)
  if (total <= 0) return []
  let offset = 0
  return items
    .filter(x => num(x.value) > 0)
    .map(x => {
      const len = (num(x.value) / total) * CIRC
      const seg = {
        ...x,
        dash: `${len.toFixed(2)} ${(CIRC - len).toFixed(2)}`,
        offset: (-offset).toFixed(2)
      }
      offset += len
      return seg
    })
}

const contractSegments = computed(() =>
  segments([
    { key: 'maint', label: '维保', value: props.stats?.totalMaintenanceContracts, color: '#315fca' },
    { key: 'other', label: '其他', value: props.stats?.otherServiceContracts, color: '#ed7043' }
  ])
)

const cardSegments = computed(() =>
  segments([
    { key: 'pending', label: '待邮寄', value: props.stats?.pendingMailMaintenanceProjects, color: '#ed7043' },
    { key: 'missing', label: '未生成', value: props.stats?.missingCardMaintenanceProjects, color: '#94a3b8' },
    { key: 'mailed', label: '已邮寄', value: props.stats?.mailedMaintenanceProjects, color: '#2ea06e' }
  ])
)

const projectMixSegments = computed(() =>
  segments([
    { key: 'maint', label: '维保', value: props.stats?.totalMaintenanceProjects, color: '#315fca' },
    { key: 'other', label: '其他', value: props.stats?.otherServiceProjects, color: '#ed7043' }
  ])
)

const otherProjectBars = computed(() => {
  const items = [
    { key: 'inspection', label: '检测', value: num(props.stats?.fireInspectionProjects), color: '#315fca' },
    { key: 'assessment', label: '评定', value: num(props.stats?.fireAssessmentProjects), color: '#6d4ed4' },
    { key: 'evaluation', label: '评估', value: num(props.stats?.fireEvaluationProjects), color: '#ed7043' },
    { key: 'other', label: '其他', value: num(props.stats?.otherProjects), color: '#64748b' }
  ]
  const max = Math.max(1, ...items.map(i => i.value))
  return items.map(i => ({
    ...i,
    heightPct: i.value > 0 ? Math.max(14, Math.round((i.value / max) * 100)) : 6
  }))
})
</script>

<template>
  <div class="square-stat-grid">
    <button
      v-if="can('contract:read')"
      type="button"
      class="square-card"
      @click="emit('navigate', 'business', 'contracts')"
    >
      <div class="sq-head">
        <span>合同数量</span>
        <i aria-hidden="true">→</i>
      </div>
      <div class="sq-kpi">
        <b>{{ stats?.totalContracts ?? '—' }}</b>
        <small>份</small>
      </div>
      <div class="sq-chart">
        <svg viewBox="0 0 84 84" class="sq-donut" aria-hidden="true">
          <circle cx="42" cy="42" r="30" class="sq-track" />
          <circle
            v-for="seg in contractSegments"
            :key="seg.key"
            cx="42"
            cy="42"
            r="30"
            class="sq-seg"
            :stroke="seg.color"
            :stroke-dasharray="seg.dash"
            :stroke-dashoffset="seg.offset"
          />
          <text x="42" y="45" text-anchor="middle" class="sq-center">{{ stats?.totalContracts ?? 0 }}</text>
        </svg>
      </div>
      <div class="sq-legend">
        <span><i class="dot" style="background:#315fca"></i>维保 {{ stats?.totalMaintenanceContracts ?? 0 }}</span>
        <span><i class="dot" style="background:#ed7043"></i>其他 {{ stats?.otherServiceContracts ?? 0 }}</span>
      </div>
    </button>

    <button
      v-if="can('contract:read')"
      type="button"
      class="square-card"
      @click="emit('navigate', 'business', 'contracts', null, 'maintenance')"
    >
      <div class="sq-head">
        <span>在期内维保合同</span>
        <i aria-hidden="true">→</i>
      </div>
      <div class="sq-kpi">
        <b>{{ stats?.activeMaintenanceContracts ?? '—' }}</b>
        <small>份</small>
      </div>
      <div class="sq-chart">
        <svg viewBox="0 0 84 84" class="sq-donut" aria-hidden="true">
          <circle cx="42" cy="42" r="30" class="sq-track" />
          <circle
            cx="42"
            cy="42"
            r="30"
            class="sq-seg"
            stroke="#2ea06e"
            stroke-linecap="round"
            :stroke-dasharray="ringDash(stats?.activeMaintenanceContracts, stats?.totalMaintenanceContracts)"
          />
          <text x="42" y="45" text-anchor="middle" class="sq-center">{{ pct(stats?.activeMaintenanceContracts, stats?.totalMaintenanceContracts) }}%</text>
        </svg>
      </div>
      <div class="sq-legend single">
        <span>累计维保合同 {{ stats?.totalMaintenanceContracts ?? 0 }} 份</span>
      </div>
    </button>

    <button
      v-if="can('contract:read')"
      type="button"
      class="square-card"
      @click="emit('navigate', 'business', 'contracts')"
    >
      <div class="sq-head">
        <span>其他技术服务合同</span>
        <i aria-hidden="true">→</i>
      </div>
      <div class="sq-kpi">
        <b>{{ stats?.otherServiceContracts ?? '—' }}</b>
        <small>份</small>
      </div>
      <div class="sq-chart">
        <svg viewBox="0 0 84 84" class="sq-donut" aria-hidden="true">
          <circle cx="42" cy="42" r="30" class="sq-track" />
          <circle
            cx="42"
            cy="42"
            r="30"
            class="sq-seg"
            stroke="#ed7043"
            stroke-linecap="round"
            :stroke-dasharray="ringDash(stats?.otherServiceContracts, stats?.totalContracts)"
          />
          <text x="42" y="45" text-anchor="middle" class="sq-center">{{ pct(stats?.otherServiceContracts, stats?.totalContracts) }}%</text>
        </svg>
      </div>
      <div class="sq-legend single">
        <span>占全部合同 {{ pct(stats?.otherServiceContracts, stats?.totalContracts) }}%</span>
      </div>
    </button>

    <button
      v-if="can('project:read') || can('maintenance:read')"
      type="button"
      class="square-card"
      @click="emit('navigate', 'business', 'projects', null, 'maintenance')"
    >
      <div class="sq-head">
        <span>在期维保项目</span>
        <i aria-hidden="true">→</i>
      </div>
      <div class="sq-kpi">
        <b>{{ stats?.activeMaintenanceProjects ?? '—' }}</b>
        <small>个</small>
      </div>
      <div class="sq-chart">
        <svg viewBox="0 0 84 84" class="sq-donut" aria-hidden="true">
          <circle cx="42" cy="42" r="30" class="sq-track" />
          <circle
            cx="42"
            cy="42"
            r="30"
            class="sq-seg"
            stroke="#315fca"
            stroke-linecap="round"
            :stroke-dasharray="ringDash(stats?.activeMaintenanceProjects, stats?.totalMaintenanceProjects)"
          />
          <text x="42" y="45" text-anchor="middle" class="sq-center">{{ pct(stats?.activeMaintenanceProjects, stats?.totalMaintenanceProjects) }}%</text>
        </svg>
      </div>
      <div class="sq-legend single">
        <span>累计维保项目 {{ stats?.totalMaintenanceProjects ?? 0 }} 个</span>
      </div>
    </button>

    <button
      v-if="can('project:read') || can('maintenance:read')"
      type="button"
      class="square-card"
      @click="emit('navigate', 'business', 'projects', null, 'maintenance')"
    >
      <div class="sq-head">
        <span>待邮寄维保卡项目</span>
        <i aria-hidden="true">→</i>
      </div>
      <div class="sq-kpi">
        <b>{{ stats?.pendingMailMaintenanceProjects ?? '—' }}</b>
        <small>个</small>
      </div>
      <div class="sq-chart">
        <svg viewBox="0 0 84 84" class="sq-donut" aria-hidden="true">
          <circle cx="42" cy="42" r="30" class="sq-track" />
          <circle
            v-for="seg in cardSegments"
            :key="seg.key"
            cx="42"
            cy="42"
            r="30"
            class="sq-seg"
            :stroke="seg.color"
            :stroke-dasharray="seg.dash"
            :stroke-dashoffset="seg.offset"
          />
          <text x="42" y="45" text-anchor="middle" class="sq-center">{{ stats?.pendingMailMaintenanceProjects ?? 0 }}</text>
        </svg>
      </div>
      <div class="sq-legend">
        <span><i class="dot" style="background:#ed7043"></i>待寄 {{ stats?.pendingMailMaintenanceProjects ?? 0 }}</span>
        <span><i class="dot" style="background:#94a3b8"></i>未生成 {{ stats?.missingCardMaintenanceProjects ?? 0 }}</span>
        <span><i class="dot" style="background:#2ea06e"></i>已寄 {{ stats?.mailedMaintenanceProjects ?? 0 }}</span>
      </div>
    </button>

    <button
      v-if="can('project:read')"
      type="button"
      class="square-card"
      @click="emit('navigate', 'business', 'projects', null, 'other')"
    >
      <div class="sq-head">
        <span>其他项目数量</span>
        <i aria-hidden="true">→</i>
      </div>
      <div class="sq-kpi">
        <b>{{ stats?.otherServiceProjects ?? '—' }}</b>
        <small>个</small>
      </div>
      <div class="sq-chart sq-bars" aria-hidden="true">
        <div v-for="bar in otherProjectBars" :key="bar.key" class="sq-bar-col">
          <small class="sq-bar-val">{{ bar.value }}</small>
          <div class="sq-bar-track">
            <span class="sq-bar-fill" :style="{ height: bar.heightPct + '%', background: bar.color }"></span>
          </div>
          <span class="sq-bar-lbl">{{ bar.label }}</span>
        </div>
      </div>
      <div class="sq-legend single">
        <span>检测 / 评定 / 评估 / 其他服务</span>
      </div>
    </button>

    <button
      v-if="can('customer:read')"
      type="button"
      class="square-card"
      @click="emit('navigate', 'business', 'customers')"
    >
      <div class="sq-head">
        <span>有效甲方数量</span>
        <i aria-hidden="true">→</i>
      </div>
      <div class="sq-kpi">
        <b>{{ stats?.totalCustomers ?? '—' }}</b>
        <small>家</small>
      </div>
      <div class="sq-chart">
        <svg viewBox="0 0 84 84" class="sq-donut" aria-hidden="true">
          <circle cx="42" cy="42" r="30" class="sq-track" />
          <circle
            cx="42"
            cy="42"
            r="30"
            class="sq-seg"
            stroke="#426cdb"
            stroke-linecap="round"
            :stroke-dasharray="ringDash(stats?.totalCustomers, stats?.totalCustomersAll)"
          />
          <text x="42" y="45" text-anchor="middle" class="sq-center">{{ pct(stats?.totalCustomers, stats?.totalCustomersAll) }}%</text>
        </svg>
      </div>
      <div class="sq-legend single">
        <span>全部已建档甲方 {{ stats?.totalCustomersAll ?? 0 }} 家</span>
      </div>
    </button>

    <button
      v-if="can('project:read')"
      type="button"
      class="square-card"
      @click="emit('navigate', 'business', 'projects', null, 'other')"
    >
      <div class="sq-head">
        <span>项目总览</span>
        <i aria-hidden="true">→</i>
      </div>
      <div class="sq-kpi">
        <b>{{ stats?.totalProjects ?? '—' }}</b>
        <small>个</small>
      </div>
      <div class="sq-chart">
        <svg viewBox="0 0 84 84" class="sq-donut" aria-hidden="true">
          <circle cx="42" cy="42" r="30" class="sq-track" />
          <circle
            v-for="seg in projectMixSegments"
            :key="seg.key"
            cx="42"
            cy="42"
            r="30"
            class="sq-seg"
            :stroke="seg.color"
            :stroke-dasharray="seg.dash"
            :stroke-dashoffset="seg.offset"
          />
          <text x="42" y="45" text-anchor="middle" class="sq-center">{{ stats?.inProgressProjects ?? 0 }}</text>
        </svg>
      </div>
      <div class="sq-legend">
        <span><i class="dot" style="background:#315fca"></i>维保 {{ stats?.totalMaintenanceProjects ?? 0 }}</span>
        <span><i class="dot" style="background:#ed7043"></i>其他 {{ stats?.otherServiceProjects ?? 0 }}</span>
        <span>在办 {{ stats?.inProgressProjects ?? 0 }}</span>
      </div>
    </button>
  </div>
</template>

<style scoped>
.square-stat-grid{
  display:grid;
  grid-template-columns:repeat(4,minmax(0,1fr));
  gap:16px;
}
.square-card{
  aspect-ratio:1/1;
  min-height:220px;
  width:100%;
  background:var(--erp-surface);
  border:1px solid var(--erp-border);
  border-radius:12px;
  padding:16px 18px;
  display:flex;
  flex-direction:column;
  justify-content:space-between;
  text-align:left;
  font:inherit;
  color:var(--erp-text);
  cursor:pointer;
  box-shadow:0 3px 14px #13274b07;
  transition:transform .2s ease,box-shadow .2s ease,border-color .2s ease;
}
.square-card:hover{
  transform:translateY(-3px);
  border-color:color-mix(in srgb,var(--erp-accent) 45%,var(--erp-border));
  box-shadow:0 10px 24px #20375c14;
}
.sq-head{
  display:flex;
  align-items:center;
  justify-content:space-between;
  gap:8px;
  font-size:12px;
  font-weight:650;
  color:var(--erp-muted);
}
.sq-head i{
  font-style:normal;
  opacity:0;
  color:var(--erp-accent);
  transition:opacity .18s ease,transform .18s ease;
}
.square-card:hover .sq-head i{
  opacity:1;
  transform:translateX(2px);
}
.sq-kpi{
  display:flex;
  align-items:baseline;
  gap:5px;
  margin-top:2px;
}
.sq-kpi b{
  font-size:28px;
  line-height:1.1;
  letter-spacing:-.02em;
  color:var(--erp-text);
  font-variant-numeric:tabular-nums;
}
.sq-kpi small{
  font-size:11px;
  color:var(--erp-muted);
}
.sq-chart{
  flex:1;
  display:flex;
  align-items:center;
  justify-content:center;
  min-height:84px;
}
.sq-donut{
  width:84px;
  height:84px;
}
.sq-track{
  fill:none;
  stroke:var(--erp-subtle);
  stroke-width:9;
}
.sq-seg{
  fill:none;
  stroke-width:9;
  transform:rotate(-90deg);
  transform-origin:42px 42px;
  transition:stroke-dasharray .35s ease;
}
.sq-center{
  font-size:13px;
  font-weight:700;
  fill:var(--erp-text);
  font-variant-numeric:tabular-nums;
}
.sq-bars{
  width:100%;
  display:grid;
  grid-template-columns:repeat(4,minmax(0,1fr));
  gap:8px;
  align-items:end;
  padding:4px 4px 0;
}
.sq-bar-col{
  display:flex;
  flex-direction:column;
  align-items:center;
  gap:4px;
  height:100%;
  justify-content:flex-end;
}
.sq-bar-val{
  font-size:10px;
  font-weight:700;
  color:var(--erp-text);
  font-variant-numeric:tabular-nums;
}
.sq-bar-track{
  width:18px;
  height:52px;
  border-radius:6px;
  background:var(--erp-subtle);
  display:flex;
  align-items:flex-end;
  overflow:hidden;
}
.sq-bar-fill{
  width:100%;
  border-radius:6px 6px 2px 2px;
  transition:height .35s ease;
}
.sq-bar-lbl{
  font-size:10px;
  color:var(--erp-muted);
}
.sq-legend{
  display:flex;
  align-items:center;
  justify-content:center;
  gap:8px 10px;
  flex-wrap:wrap;
  font-size:11px;
  color:var(--erp-muted);
  line-height:1.35;
}
.sq-legend.single{
  justify-content:flex-start;
}
.sq-legend span{
  display:inline-flex;
  align-items:center;
  gap:4px;
  white-space:nowrap;
}
.dot{
  width:7px;
  height:7px;
  border-radius:50%;
  display:inline-block;
  flex-shrink:0;
}
@media(max-width:1180px){
  .square-stat-grid{grid-template-columns:repeat(3,minmax(0,1fr))}
}
@media(max-width:900px){
  .square-stat-grid{grid-template-columns:repeat(2,minmax(0,1fr))}
}
@media(max-width:767.98px){
  .square-stat-grid{grid-template-columns:repeat(2,minmax(0,1fr));gap:10px}
  .square-card{aspect-ratio:auto;min-height:178px;padding:13px 12px;gap:6px}
  .sq-head{font-size:12px}
  .sq-head i{opacity:.55}
  .sq-kpi b{font-size:22px}
  .sq-chart{width:100%;min-height:74px}
  .sq-donut{width:100%;max-width:74px;height:auto;aspect-ratio:1/1}
  .sq-bars{padding:4px 0 0;gap:6px}
  .sq-bar-track{width:14px;height:46px}
  .sq-legend{font-size:10px;gap:4px 6px;justify-content:flex-start}
  .sq-legend span{white-space:normal}
}
</style>
