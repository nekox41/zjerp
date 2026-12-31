<script setup>
import { computed } from 'vue'
const props=defineProps({
  stats:{type:Object,default:null}, permissions:{type:Array,default:()=>[]},
  loading:Boolean, failure:{type:String,default:''}, updatedAt:{type:String,default:''}
})
const emit=defineEmits(['navigate','retry'])
const can=p=>props.permissions.includes(p)
const canMaintain=computed(()=>can('maintenance:read')||can('project:read'))
const n=key=>Number.isSafeInteger(props.stats?.[key])&&props.stats[key]>=0?props.stats[key]:null
const display=key=>n(key)?.toLocaleString('zh-CN')??'—'
const tasks=[
  {key:'pendingMailMaintenanceProjects',filter:'active_pending_mail',title:'维保卡待邮寄',note:'在期项目 · 本期卡已生成，尚未登记邮寄',action:'处理待邮寄'},
  {key:'missingCardMaintenanceProjects',filter:'active_missing',title:'维保卡待生成',note:'在期项目 · 当前服务期尚无维保卡',action:'处理待生成'}
]
const progress=[
  {key:'missingCardMaintenanceProjects',filter:'active_missing',label:'未生成',color:'var(--erp-muted)'},
  {key:'pendingMailMaintenanceProjects',filter:'active_pending_mail',label:'待邮寄',color:'var(--erp-warning)'},
  {key:'mailedMaintenanceProjects',filter:'active_mailed',label:'已邮寄',color:'var(--erp-success)'}
]
const totals=computed(()=>[
  ...(can('contract:read')?[
    ['合同总数','totalContracts','份'],['维保合同','totalMaintenanceContracts','份'],['在期维保合同','activeMaintenanceContracts','份'],['其他服务合同','otherServiceContracts','份']]:[]),
  ...(canMaintain.value?[['维保项目','totalMaintenanceProjects','个'],['在期维保项目','activeMaintenanceProjects','个']]:[]),
  ...(can('project:read')?[['项目总数','totalProjects','个'],['待执行及进行中项目','inProgressProjects','个'],['其他技术服务项目','otherServiceProjects','个'],['检测服务','fireInspectionProjects','项'],['评定服务','fireAssessmentProjects','项'],['评估服务','fireEvaluationProjects','项'],['其他服务','otherProjects','项']]:[]),
  ...(can('customer:read')?[['有效甲方','totalCustomers','家']]:[])
])
const showTime=computed(()=>{const date=new Date(props.updatedAt);return props.updatedAt&&!Number.isNaN(date.valueOf())?date.toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false}):''})
function drill(filter){emit('navigate','business','projects',null,'maintenance',{cardStatus:filter})}
</script>
<template>
  <section class="overview-tasks" :aria-busy="loading" aria-labelledby="overview-task-title">
    <header class="overview-heading oh-head">
      <div><h2 id="overview-task-title">待处理事项</h2><p>以北京时间为准，仅统计服务期内尚未完结或取消的维保项目。</p></div>
      <button type="button" class="secondary-button" :disabled="loading" @click="emit('retry')">{{loading?'正在刷新…':'刷新统计'}}</button>
    </header>
    <div role="status" class="oh-status">
      <span v-if="failure" class="oh-err">统计暂未更新。{{stats?'当前显示上次成功结果。':'当前数量未知。'}} {{failure}}</span>
      <span v-else-if="loading">{{stats?'正在更新，当前显示上次成功结果。':'正在加载业务统计…'}}</span>
      <span v-if="stats&&showTime">上次更新 {{showTime}}</span>
    </div>
    <div v-if="canMaintain" class="oh-actions">
      <article v-for="t in tasks" :key="t.key" class="oh-task" :data-task="t.filter">
        <div><h3>{{t.title}}</h3><p>{{t.note}}</p></div>
        <strong>{{display(t.key)}}<small>个</small></strong>
        <button type="button" class="secondary-button" :aria-label="t.action" @click="drill(t.filter)">去处理 <span aria-hidden="true">→</span></button>
      </article>
    </div>
    <p v-else class="oh-muted">当前账号没有维保项目读取权限。</p>
    <section v-if="canMaintain" class="oh-progress" aria-label="在期维保卡进度">
      <div class="oh-head"><h3>在期维保卡进度</h3><button class="oh-link" type="button" @click="drill('active')">查看全部在期项目（{{display('activeMaintenanceProjects')}}）</button></div>
      <div class="oh-track" aria-hidden="true"><i v-for="s in progress" :key="s.key" :style="{width: (n('activeMaintenanceProjects')>0 && n(s.key)!==null?Math.min(100,100*n(s.key)/n('activeMaintenanceProjects')):0)+'%',background:s.color}"/></div>
      <div class="oh-legend"><button class="oh-link" v-for="s in progress" :key="s.key" type="button" @click="drill(s.filter)"><i :style="{background:s.color}" aria-hidden="true"/>{{s.label}} {{display(s.key)}}</button></div>
    </section>
    <section v-if="totals.length" class="oh-stats" aria-label="业务统计"><h3>业务统计</h3>
      <p>按当前账号权限展示；一份综合合同或一个多服务项目可计入多个类别。</p>
      <dl><div v-for="[label,k,unit] in totals" :key="k"><dt>{{label}}</dt><dd>{{display(k)}} <small>{{unit}}</small></dd></div></dl>
    </section>
  </section>
</template>
<style scoped>
.overview-tasks,.oh-link{font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
@media(max-width:767.98px){.overview-tasks button{min-height:44px}}
.overview-tasks{display:grid;gap:var(--erp-space-4);color:var(--erp-text);min-width:0}.oh-head{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}
.overview-tasks h2,.overview-tasks h3,.overview-tasks p{margin:0}.overview-tasks h3{font-size:var(--erp-type-section)}.overview-tasks p,.oh-status,.oh-muted{color:var(--erp-muted);font-size:var(--erp-type-meta);line-height:1.55}.oh-head p,.oh-task p,.oh-stats p{margin-top:4px}
.oh-status{display:flex;flex-wrap:wrap;gap:8px}.oh-status:empty{display:none}.oh-err{color:var(--erp-danger)}.oh-actions{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}.oh-task,.oh-progress,.oh-stats{border:1px solid var(--erp-border);border-radius:var(--erp-radius-card);background:var(--erp-surface);padding:var(--erp-space-4)}
.oh-task{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:12px;align-items:center;border-inline-start:3px solid var(--erp-warning)}.oh-task strong,.oh-stats dd{font-variant-numeric:tabular-nums}.oh-task strong{font-size:1.65rem}.overview-tasks small{font-weight:400;color:var(--erp-muted);font-size:var(--erp-type-meta)}.oh-task strong small{margin-left:4px}.oh-task button{justify-self:start;min-height:var(--erp-control-size);color:var(--erp-accent)}
.oh-link{display:inline-flex;align-items:center;gap:6px;padding:4px 2px;min-height:32px;color:var(--erp-accent);background:none;border:0;cursor:pointer}.oh-track{display:flex;height:8px;overflow:hidden;border-radius:8px;background:var(--erp-subtle);margin:10px 0 3px}.oh-track i{display:block}.oh-legend{display:flex;gap:16px;flex-wrap:wrap}.oh-legend i{width:8px;height:8px;border-radius:2px}.oh-stats dl{display:grid;grid-template-columns:repeat(auto-fit,minmax(130px,1fr));margin:12px 0 0;gap:0}.oh-stats dl div{padding:8px 10px;border-block-start:1px solid var(--erp-divider)}.oh-stats dt{font-size:var(--erp-type-meta);color:var(--erp-muted)}.oh-stats dd{margin:4px 0 0;font-size:1.15rem;font-weight:650}
@media(max-width:767.98px){.oh-actions{grid-template-columns:1fr;gap:8px}.oh-task{grid-template-columns:minmax(0,1fr) auto auto;padding:12px;gap:8px}.oh-task h3,.oh-progress h3,.oh-stats h3{font-size:1rem}.oh-task strong{font-size:1.25rem}.oh-task button{padding-inline:9px}.oh-link{min-height:44px}.oh-legend{gap:8px}.oh-progress,.oh-stats{padding:12px}}
@media(max-width:390px){.oh-task{grid-template-columns:minmax(0,1fr) auto}.oh-task button{grid-column:1/-1;justify-self:stretch}}
.oh-task{transition:box-shadow var(--erp-motion-menu)}
.oh-track i{transition:filter var(--erp-motion-fast)}
.oh-stats dl div{transition:background-color var(--erp-motion-menu)}
.oh-task:focus-within{box-shadow:0 2px 8px var(--erp-border)}
@media(hover:hover){
 .oh-task:hover{box-shadow:0 2px 8px var(--erp-border)}
 .oh-track i:hover{filter:brightness(1.12)}
 .oh-stats dl div:hover{background-color:var(--erp-subtle)}
}
@media(prefers-reduced-motion:reduce){
 .oh-task,.oh-track i,.oh-stats dl div{transition:none}
}
</style>
