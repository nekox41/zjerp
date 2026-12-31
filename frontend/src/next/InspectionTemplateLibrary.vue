<script setup>
import SearchSelect from './SearchSelect.vue'
import FormDialog from './FormDialog.vue'
import FileDropzone from './FileDropzone.vue'
import {computed,onMounted,ref} from 'vue'
import {api,downloadFile} from './api'
const props=defineProps({permissions:{type:Array,default:()=>[]}})
const can=p=>props.permissions.includes(p)
const starterOpen=ref(false)
const starter=ref({name:'消防检测公共基础模板',notes:'',sections:['buildings','instruments','summaries'],confirmed:false})
const starterSections=[['buildings','建筑单体'],['facilities','共用设施'],['instruments','检测仪器'],['summaries','系统判定汇总']]
async function createStarter(){
 if(busy.value||!starter.value.confirmed)return
 busy.value=true;error.value='';notice.value=''
 try{const r=await api('/inspection-templates/starter',{method:'POST',body:JSON.stringify(starter.value)});notice.value='已建立空白基础模板 v'+r.revisionNo+'，可下载到 Word 修改公司版式。';starter.value.confirmed=false;await load()}catch(e){error.value=e.message}finally{busy.value=false}
}
const rows=ref([]),busy=ref(false),error=ref(''),notice=ref(''),query=ref(''),file=ref(null)
const uploadDialog=ref(null)
const form=ref({kind:'system',system:'',name:'',notes:'',cleanConfirmed:false})
const systems=computed(()=>[...new Set(['火灾自动报警系统','消防给水系统','消火栓系统','自动喷水灭火系统','防烟排烟系统','消防应急照明和疏散指示系统','防火分隔设施','电气火灾监控系统','消防电源监控系统','火灾警报和消防应急广播系统','消防专用电话系统','消防电梯','消防供配电设施','建筑灭火器',...rows.value.map(x=>x.system_name).filter(Boolean)])])
const filtered=computed(()=>rows.value.filter(x=>(x.template_name+' '+x.system_name+' '+x.original_name).includes(query.value.trim())))
async function load(){try{rows.value=await api('/inspection-templates?includeInactive=true')}catch(e){error.value=e.message}}
function choose(files){file.value=files[0]||null;form.value.cleanConfirmed=false}
async function save(){
 if(!file.value||!form.value.cleanConfirmed||busy.value)return
 busy.value=true;error.value='';notice.value=''
 try{
  const data=new FormData();data.append('file',file.value)
  const f=await api('/files',{method:'POST',body:data})
  const result=await api('/inspection-templates',{method:'POST',body:JSON.stringify({...form.value,fileId:f.id})})
  notice.value='模板 v'+result.revisionNo+' 已登记 · '+result.tables+' 个表格 / '+result.rows+' 行'
  file.value=null;form.value.cleanConfirmed=false;await load()
 }catch(e){error.value=e.message}finally{busy.value=false}
}
async function toggle(row){
 if(busy.value)return
 busy.value=true;error.value=''
 try{await api('/inspection-templates/'+row.id+'/active',{method:'PUT',body:JSON.stringify({active:!row.active})});await load()}catch(e){error.value=e.message}finally{busy.value=false}
}
function newVersion(row){
 form.value={kind:row.template_kind,system:row.system_name,name:row.template_name,notes:row.notes||'',cleanConfirmed:false}
 file.value=null
 uploadDialog.value?.open()
}
async function download(row){try{await downloadFile(row.file_id,row.original_name)}catch(e){error.value=e.message}}
onMounted(load)
</script>
<template>
<section class="tpl-page">
 <header><h2>检测报告模板库</h2><p>公共基础模板 + 独立消防系统章节。选择章节组合报告，历史版本不覆盖。</p></header>
 <p v-if="error" role="alert" class="message error">{{error}}</p><p v-if="notice" role="status" class="message success">{{notice}}</p>
 <div v-if="can('file:upload')" class="tpl-panel"><button @click="starterOpen=!starterOpen">{{starterOpen?'收起基础模板生成器':'建立空白公共基础模板'}}</button>
 <FormDialog :draft="starter" @discard="starter=$event" v-if="starterOpen" title="生成公共模板" :steps="['模板信息','生成确认']" :busy="busy" :error="error" @clear-error="error=''" auto-open @close="starterOpen=false" save-label="生成">
<template #default="{step,finish}"><form class="tpl-form" @submit.prevent="finish(()=>createStarter())">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<p class="wide">生成 A4 公共模板：封面、目录域、工程概况、检测范围与依据、系统章节插入标记、结论及页码域。不是经过公司核验的正式样式；可下载后用 Word 修改并上传新修订。选中的可重复表格至少需录入一条资料。</p>
<label>模板名称<input v-model="starter.name" required maxlength="150"></label>
<label>备注<input v-model="starter.notes" maxlength="1000"></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label v-for="[key,label] in starterSections" :key="key" class="check"><input type="checkbox" v-model="starter.sections" :value="key">{{label}}</label>
<label class="wide check"><input type="checkbox" v-model="starter.confirmed">确认仅为待核验的空白基础模板</label>
<button class="primary" :disabled="busy||!starter.confirmed">生成并保存模板</button>
</div>
</form></template></FormDialog></div>
 <div class="tpl-panel">
  <h3>建立 / 更新 Word 模板</h3>
  <p>基础 Word 模板保留封面、工程资料、通用报告内容、页眉页脚，在需要插入系统章节的位置单独放置 <code v-text="'{{erp.systemSections}}'"></code>。可在章节前单独放置 <code v-text="'{{erp.toc}}'"></code> 生成 Word 原生目录域，打开 Word 后更新整个目录并核对页码。系统模板仅包含本系统的检测表格和纯文本说明，不含现场照片、签章、链接、自动编号或跨文档部件。复杂合并表格可保留，请从同一基础 Word 模板建立章节，确保样式一致。标准要求由公司人工确认，检测结果与结论不能预填旧项目数据。</p>
  <FormDialog ref="uploadDialog" :draft="[form,file]" @discard="form=$event[0];file=$event[1]" v-if="can('file:upload')" title="上传报告模板" :steps="['模板基本信息','确认保存']" :busy="busy" :error="error" @clear-error="error=''" save-label="保存版本">
<template #default="{step,finish}"><form @submit.prevent="finish(()=>save())" class="tpl-form">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>模板类型<select v-model="form.kind"><option value="base">基础报告</option><option value="system">系统章节</option></select></label>
<label v-if="form.kind==='system'">消防系统（可新增）<SearchSelect v-model="form.system" free-text required :maxlength="80" placeholder="输入或选择系统" aria-label="消防系统" :options="systems.map(s=>({id:s,name:s}))"/></label>
<label>模板名称<input v-model="form.name" required maxlength="150" placeholder="例如：2026 版标准检测表"></label>
<FileDropzone class="wide" label="Word 文件" :model-value="file?[file]:[]" accept=".docx" hint="DOCX · 单文件最大 100 MB" :max-bytes="100*1024*1024" :disabled="busy" @update:model-value="choose"/>
<label class="wide">版本备注<textarea v-model="form.notes" maxlength="1000" rows="2"></textarea></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label class="wide check"><input type="checkbox" v-model="form.cleanConfirmed">已人工确认清除旧项目信息、检测部位、结果、判定、照片和签署等不应复用的内容。</label>
<button class="primary" :disabled="busy||!file||!form.cleanConfirmed">保存新版本</button>
</div>
</form></template></FormDialog><p v-else>当前角色没有上传文件权限，仅能维护已存在模板的启用状态。</p>
 </div>
 <div class="tpl-panel"><h3>模板版本</h3>
  <div class="tpl-search-row">
   <input v-model="query" placeholder="搜索系统、模板、文件名称" aria-label="搜索模板">
   <button v-if="query.trim()" type="button" class="secondary-button" @click="query=''">清除筛选</button>
  </div>
  <p v-if="!filtered.length">暂无模板，请先准备空白 Word 原件。</p>
  <article v-for="t in filtered" :key="t.id"><div><div class="tpl-item-head"><b>{{t.system_name||'公共基础'}} · {{t.template_name}} · v{{t.revision_no}}</b><span class="erp-badge" :class="t.active?'erp-badge--success':'erp-badge--danger'">{{t.active?'启用':'停用'}}</span></div><small class="tpl-meta">{{t.original_name}} · {{(t.byte_size/1024).toFixed(0)}} KB</small><small class="tpl-meta">{{t.notes||'无版本备注'}} · {{t.sha256.slice(0,16)}}</small></div><div class="tpl-actions"><button v-if="can('file:read')" @click="download(t)">下载模板</button><button @click="newVersion(t)">新增修订</button><button :disabled="busy" @click="toggle(t)">{{t.active?'停用':'启用'}}</button></div></article>
 </div>
</section>
</template>
<style scoped>
.tpl-page{display:grid;gap:16px;color:var(--erp-text)}
.tpl-page h2,.tpl-page h3,.tpl-page p{margin:0}
.tpl-page .message{margin:0}
.tpl-page p,.tpl-page small{font-size:12px;line-height:1.7;color:var(--erp-muted)}
.tpl-panel{display:grid;gap:12px;background:var(--erp-surface);border:1px solid var(--erp-border);padding:18px;border-radius:12px}
.tpl-form{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:10px}
.tpl-form label{display:grid;gap:5px;font-size:12px;color:var(--erp-muted)}
.tpl-form .wide{grid-column:1/-1}
.tpl-form .check{display:flex;align-items:center;gap:8px;color:var(--erp-text)}
.tpl-search-row{display:flex;gap:8px;align-items:center}
.tpl-search-row input{flex:1 1 auto}
.tpl-search-row button{flex:0 0 auto;white-space:nowrap}
.tpl-page input:not([type=checkbox]),.tpl-page select,.tpl-page textarea{box-sizing:border-box;min-width:0;width:100%;min-height:var(--erp-control-size);border:1px solid var(--erp-control-border);border-radius:8px;padding:8px 10px;background:var(--erp-surface);color:var(--erp-text);font:inherit}
.tpl-page article{display:flex;justify-content:space-between;gap:12px;border-top:1px solid var(--erp-divider);padding:12px 0}
.tpl-page article div:first-child{display:grid;gap:4px;min-width:0}
.tpl-item-head{display:flex;flex-wrap:wrap;align-items:center;gap:8px}
.tpl-meta{font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.tpl-actions{display:flex;flex-wrap:wrap;gap:6px;align-items:center;flex:0 0 auto}
.tpl-page button{min-height:var(--erp-control-size);padding:8px 12px;border:1px solid var(--erp-control-border);border-radius:8px;background:var(--erp-surface);color:var(--erp-text);cursor:pointer}
.tpl-page button.primary{border-color:var(--erp-accent);background:var(--erp-accent);color:var(--erp-on-accent)}
.tpl-page button:hover:not(:disabled){border-color:var(--erp-accent)}
.tpl-page button:disabled{opacity:.5;cursor:not-allowed}
@media(max-width:767.98px){
 .tpl-page,.tpl-panel{grid-template-columns:minmax(0,1fr);min-width:0;max-width:100%}
 .tpl-form{grid-template-columns:minmax(0,1fr)}
 .tpl-search-row{flex-direction:column;align-items:stretch}
 .tpl-page article{flex-direction:column}
 .tpl-actions button{flex:1 1 auto;min-height:44px;justify-content:center}
 .tpl-page button{min-height:44px}
}
</style>
