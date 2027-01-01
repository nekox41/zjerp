<script setup>
import SearchSelect from './SearchSelect.vue'
import { computed,onBeforeUnmount,ref,watch } from 'vue'
import { api,downloadFile } from './api'
import {registerFormGuard} from './form-draft.mjs'
function message(e,fallback){return /[一-龥]/.test(e?.message)?e.message:fallback}
const props=defineProps({reportId:{type:Number,required:true},versionNo:{type:Number,required:true},templateId:{type:Number,required:true},baseTemplateId:{type:Number,default:null},sectionTemplateIds:{type:Array,default:()=>[]},photoQuality:{type:String,default:'print'},batchIds:{type:Array,default:()=>[]},photoMode:{type:String,default:'append'},canDownload:{type:Boolean,default:false},suspended:Boolean})
const emit=defineEmits(['generated'])
const inspection=ref(null),bindings=ref([]),busy=ref(false),error=ref(''),notice=ref(''),reviewed=ref(false),checkedPlan=ref(''),search=ref(''),field=ref(''),target=ref(''),candidatePage=ref(1)
const baseline=ref('')
function snapshot(){return JSON.stringify([bindings.value,field.value,target.value,reviewed.value])}
baseline.value=snapshot()
const dirty=computed(()=>baseline.value!==snapshot())
const removeGuard=registerFormGuard(()=>({dirty:dirty.value,busy:busy.value}))
let epoch=0
const exportsPending=new Map()
onBeforeUnmount(()=>{
 epoch++;removeGuard()
 for(const [url,timer] of exportsPending){clearTimeout(timer);URL.revokeObjectURL(url)}
 exportsPending.clear()
})
function confirmDiscard(){return !blocked.value&&(!dirty.value||window.confirm('正文工作台存在未保存的绑定或核对，确定放弃？'))}
defineExpose({confirmDiscard})
const endpoint=()=>'/service-workflow/reports/'+props.reportId
const filtered=computed(()=>{const q=search.value.trim().toLowerCase();return (inspection.value?.inspection.candidates||[]).filter(c=>!q||c.target.toLowerCase().includes(q)||(c.text||'').toLowerCase().includes(q))})
const maxPages=computed(()=>Math.max(1,Math.ceil(filtered.value.length/50)))
const page=computed(()=>filtered.value.slice((candidatePage.value-1)*50,candidatePage.value*50))
const blocked=computed(()=>busy.value||props.suspended)
const ready=computed(()=>!blocked.value&&!!inspection.value&&!inspection.value.inspection.errors.length&&checkedPlan.value===JSON.stringify(bindings.value)&&reviewed.value&&!busy.value)
const labels={general:'工程基本信息',buildings:'建筑单体',facilities:'共用设施',records:'检测明细',instruments:'检测仪器',summaries:'系统判定',conclusion:'最终结论',report:'报告信息'}
function invalidate(){reviewed.value=false;checkedPlan.value=''}
watch(()=>[props.photoMode,props.photoQuality,JSON.stringify(props.batchIds)],()=>{reviewed.value=false})
function chooseCandidate(c){if(!blocked.value)target.value=c.target}
function addBinding(){
 if(blocked.value)return
 const c=inspection.value?.inspection.candidates.find(x=>x.target===target.value)
 if(!c||!field.value)return
 bindings.value=[...bindings.value.filter(b=>b.target!==c.target),{target:c.target,expectedText:c.text,field:field.value}]
 target.value='';invalidate()
}
function applySuggestions(){
 if(blocked.value)return
 const suggestions=inspection.value?.inspection.suggestedBindings||[]
 const existing=new Set(bindings.value.map(b=>b.target))
 bindings.value=[...bindings.value,...suggestions.filter(b=>!existing.has(b.target))]
 invalidate()
}
function exportMapping(){
 if(blocked.value||!inspection.value)return
 const payload={format:'erp-inspection-mapping-v1',templateSha256:inspection.value.templateSha256,bindings:bindings.value}
 const url=URL.createObjectURL(new Blob([JSON.stringify(payload,null,2)],{type:'application/json'}))
 const a=document.createElement('a');a.href=url;a.download='inspection-mapping.json';exportsPending.set(url,setTimeout(()=>{URL.revokeObjectURL(url);exportsPending.delete(url)},1000))
 a.click()
}
async function importMapping(event){
 const file=event.target.files?.[0];event.target.value=''
 if(!file||!inspection.value||blocked.value)return
 const id=epoch
 busy.value=true;error.value='';notice.value=''
 try{
  if(file.size>5*1024*1024)throw Error('映射文件超过 5MB')
  const data=JSON.parse(await file.text())
  if(id!==epoch||props.suspended)return
  if(data?.format!=='erp-inspection-mapping-v1'||data.templateSha256!==inspection.value.templateSha256||!Array.isArray(data.bindings)||data.bindings.length>20000)throw Error('映射文件格式错误或模板 SHA256 不一致')
  const targets=new Set(),fields=new Set(inspection.value.inspection.fields.map(f=>f.key))
  const candidates=new Map(inspection.value.inspection.candidates.map(c=>[c.target,c.text]))
  for(const b of data.bindings){
   if(typeof b?.target!=='string'||typeof b.expectedText!=='string'||typeof b.field!=='string'||!fields.has(b.field)||targets.has(b.target)||!candidates.has(b.target)||candidates.get(b.target)!==b.expectedText)throw Error('映射字段、目标或原文不匹配，或目标重复，请重新绑定')
   targets.add(b.target)
  }
  bindings.value=data.bindings.map(b=>({target:b.target,expectedText:b.expectedText,field:b.field}))
  target.value='';field.value='';invalidate()
 }catch(e){if(id===epoch)error.value=e instanceof SyntaxError?'映射文件格式错误，请选择有效的映射文件。':message(e,'读取映射失败，请重新选择文件。');return}
 finally{if(id===epoch)busy.value=false}
 await inspect()
}
function removeBinding(t){if(blocked.value)return;bindings.value=bindings.value.filter(b=>b.target!==t);invalidate()}
async function inspect(){
 if(blocked.value)return
 const id=epoch
 busy.value=true;error.value='';notice.value='';invalidate()
 try{
  const result=await api(endpoint()+'/inspect-docx',{method:'POST',body:JSON.stringify({templateFileId:props.templateId,baseTemplateId:props.baseTemplateId,sectionTemplateIds:props.sectionTemplateIds,expectedVersionNo:props.versionNo,bodyBindings:bindings.value})})
  if(id!==epoch)return
  inspection.value=result;candidatePage.value=1
  checkedPlan.value=JSON.stringify(bindings.value)
 }catch(e){if(id===epoch)error.value=message(e,'模板预检失败，请重试。')}finally{if(id===epoch)busy.value=false}
}
async function generate(){
 if(!ready.value)return
 const id=epoch
 busy.value=true;error.value='';notice.value=''
 try{
  const result=await api(endpoint()+'/generate-docx',{method:'POST',body:JSON.stringify({templateFileId:props.templateId,baseTemplateId:props.baseTemplateId,sectionTemplateIds:props.sectionTemplateIds,expectedVersionNo:props.versionNo,photoQuality:props.photoQuality,fillBody:true,bodyBindings:bindings.value,bodyPlanSha256:inspection.value.planSha256,templateSha256:inspection.value.templateSha256,templateReviewed:true,batchIds:props.batchIds,photoMode:props.batchIds.length?props.photoMode:'append'})})
  if(id!==epoch)return
  checkedPlan.value=''
  notice.value='草稿已归档 · 报告 v'+result.versionNo+' / 文件 #'+result.artifactRevisionNo+' · '+(result.fileBytes/1024/1024).toFixed(2)+' MB · '+result.lowDpiCount+' 张低于200 DPI（需核对原图）'
  reviewed.value=false;field.value='';target.value='';baseline.value=snapshot()
  emit('generated',result)
  if(props.canDownload)await downloadFile(result.fileId,result.filename)
 }catch(e){if(id===epoch)error.value=message(e,notice.value?'草稿已归档，下载失败。':'生成失败，请刷新报告后核对归档结果。')}finally{if(id===epoch){busy.value=false;reviewed.value=false}}
}
const identity=()=>JSON.stringify([props.reportId,props.versionNo,props.templateId,props.baseTemplateId,props.sectionTemplateIds])
watch(identity,()=>{
 epoch++;busy.value=false;inspection.value=null;bindings.value=[];invalidate()
 error.value='';notice.value='';field.value='';target.value='';search.value='';candidatePage.value=1
 baseline.value=snapshot()
 inspect()
},{immediate:true})
watch(()=>props.suspended,paused=>{if(!paused&&!inspection.value&&!error.value)inspect()})
</script>
<template>
<section class="binding-workbench">
 <h4>检测正文填充与预检</h4><p>可使用 Word 中的 <code v-text="'{{erp.general.projectName}}'"></code> 标记，或手动将实际正文段落绑定到资料字段。表格按真实单元格定位，不按网格列号猜测。多个楼栋/检测记录通过字段索引分别绑定；独立无纵向合并的模板行可使用 <code v-text="'{{erp.buildings.*.name}}'"></code> 或 <code v-text="'{{erp.records[消防给水系统].*.result}}'"></code> 自动展开。页眉页脚支持普通文字段落绑定，复杂域及签署位置仍不自动改写。</p>
 <p v-if="error" role="alert" class="message error">{{error}}</p><p v-if="notice" role="status" class="message success">{{notice}}</p>
 <template v-if="inspection">
 <div class="binding-summary"><b>报告 v{{inspection.versionNo}} · 资料 v{{inspection.profileVersionNo}}</b><span>可选段落 {{inspection.inspection.candidates.length}} · 待填充 {{inspection.inspection.changes.length}} · 未映射字段 {{inspection.inspection.unmappedFields.length}}</span></div>
 <div v-if="inspection.inspection.suggestedBindings?.length" class="binding-actions"><span>识别到 {{inspection.inspection.suggestedBindings.length}} 项工程信息与建筑字段候选；使用前请检查原文与数据对应关系。</span><button :disabled="blocked" @click="applySuggestions">加入建议绑定（不自动覆盖手动绑定）</button></div>
 <div class="binding-select">
  <label>搜索模板原文或段落位置<input :disabled="blocked" v-model="search" @input="candidatePage=1" placeholder="输入工程名称、地址、单元格位置…"></label>
  <label>选择资料字段<SearchSelect :disabled="blocked" v-model="field" empty-label="请选择字段" aria-label="请选择字段" preserve-type placeholder="请选择字段" :options="inspection.inspection.fields.map(f=>({id:f.key,name:`${labels[f.key.split('.')[0]]||'其他资料'} / ${f.key}：${f.value.slice(0,80)}`}))"/></label>
 </div>
 <div class="binding-candidates"><button v-for="c in page" :key="c.target" type="button" :class="{picked:target===c.target}" @click="chooseCandidate(c)" :disabled="blocked"><small>{{c.target}}</small><span>{{c.text||'（空白单元格）'}}</span></button></div>
 <div class="binding-actions"><button :disabled="blocked||candidatePage<=1" @click="candidatePage--">上一页</button><span>{{candidatePage}} / {{maxPages}} 页</span><button :disabled="blocked||candidatePage>=maxPages" @click="candidatePage++">下一页</button><button class="primary-button" :disabled="blocked||!target||!field" @click="addBinding">绑定选中段落</button></div>
 <div class="binding-actions"><button :disabled="blocked||!bindings.length" @click="exportMapping">导出可复用映射 JSON</button><label>导入同一模板映射<input type="file" accept=".json,application/json" :disabled="blocked" @change="importMapping"></label><small>映射包含模板原文，仅在公司内部保存；同一模板哈希和目标原文均须匹配，导入后重新预检。</small></div>
 <details open><summary>手动绑定（{{bindings.length}}）</summary><article v-for="b in bindings" :key="b.target" class="binding-row"><b>{{b.target}} → {{b.field}}</b><span>{{b.expectedText}}</span><button :disabled="blocked" @click="removeBinding(b.target)">移除</button></article></details>
 <button class="secondary-button" :disabled="blocked" @click="inspect">重新预检全部绑定</button>
 <p v-if="checkedPlan!==JSON.stringify(bindings)" class="message warning">绑定已修改，须重新预检。</p>
 <div v-if="inspection.inspection.errors.length" role="alert" class="message error"><b>预检问题</b><p v-for="(e,i) in inspection.inspection.errors" :key="i">{{message({message:e},'预检异常，请检查模板和字段绑定。')}}</p></div>
 <details open><summary>正文变更预览（{{inspection.inspection.changes.length}}）</summary><div class="binding-changes"><article v-for="c in inspection.inspection.changes" :key="c.target" class="binding-row"><b>{{c.target}} · {{c.fields.join('、')}}</b><label>原文<span>{{c.before}}</span></label><label>填充后<span>{{c.after}}</span></label></article></div></details>
 <details><summary>未映射资料字段（{{inspection.inspection.unmappedFields.length}}）</summary><p>未映射字段不会写入。未绑定的模板原文也不会自动删除，请逐项核对。</p><p v-for="k in inspection.inspection.unmappedFields" :key="k">{{k}}</p></details>
 <p v-if="baseTemplateId">组合报告将按选定顺序编号系统章节，照片分为独立打印页。生成后在 Word 中更新整个目录、核对实际页码并检查照片清晰度；需要修订时上传最终 Word 作为新的送审文件。</p>
 <p v-if="!batchIds.length">{{baseTemplateId?'未选择照片批次，组合报告不生成空照片页。':'未选择照片批次，本次仅填充正文，模板原有照片保持不变。'}}</p>
 <label class="binding-ack"><input v-model="reviewed" type="checkbox" :disabled="blocked||inspection.inspection.errors.length>0||checkedPlan!==JSON.stringify(bindings)">我已检查变更及未映射字段，确认模板中未遗留不适用的旧项目信息、照片、证照、签字或印章；生成文件仅作为人工审核草稿。</label>
 <button class="primary-button" :disabled="!ready" @click="generate">生成正文{{batchIds.length?'与 '+batchIds.length+' 批照片':''}}并归档草稿</button>
 </template>
 <p v-else-if="busy">读取模板结构…</p><button v-else :disabled="blocked" @click="inspect">重新读取模板</button>
</section>
</template>
<style scoped>
.binding-workbench{border:1px solid var(--erp-border);border-radius:10px;padding:14px;display:grid;gap:12px;font-size:12px;color:var(--erp-text);background:var(--erp-surface)}
.binding-workbench h4,.binding-workbench p{margin:0}
.binding-workbench .message{margin:0}
.binding-workbench p{line-height:1.7}
.binding-summary,.binding-actions{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.binding-select{display:grid;grid-template-columns:1fr 1fr;gap:8px}
.binding-select label,.binding-row label{display:grid;gap:5px;color:var(--erp-muted)}
.binding-select input,.binding-select select{min-width:0;min-height:var(--erp-control-size);padding:8px 10px;border:1px solid var(--erp-control-border);border-radius:8px;background:var(--erp-surface);color:var(--erp-text)}
.binding-candidates,.binding-changes{display:grid;gap:6px;max-height:360px;overflow:auto}
.binding-candidates button{text-align:left;display:grid;gap:4px;white-space:normal;overflow-wrap:anywhere}
.binding-candidates button small{color:var(--erp-muted)}
.binding-workbench .binding-candidates button.picked{border-color:var(--erp-accent);background:var(--erp-accent-soft)}
.binding-workbench button{min-height:var(--erp-control-size);padding:8px 12px;border:1px solid var(--erp-control-border);border-radius:8px;background:var(--erp-surface);color:var(--erp-text);cursor:pointer}
.binding-workbench button.primary-button{border-color:var(--erp-accent);background:var(--erp-accent);color:var(--erp-on-accent)}
.binding-workbench button:hover:not(:disabled){border-color:var(--erp-accent)}
.binding-workbench button:disabled{opacity:.5;cursor:not-allowed}
.binding-row{display:grid;gap:6px;padding:10px;border:1px solid var(--erp-divider);border-radius:8px;margin:4px 0;overflow-wrap:anywhere;white-space:pre-wrap;background:var(--erp-surface)}
.binding-row label span{padding:6px;border-radius:6px;background:var(--erp-subtle);color:var(--erp-text)}
.binding-ack{display:flex;gap:8px;align-items:flex-start;line-height:1.8;color:var(--erp-text)}
.binding-workbench summary{cursor:pointer;font-weight:600}
@media(max-width:767.98px){
 .binding-select{grid-template-columns:1fr}
 .binding-workbench button,.binding-workbench input:not([type=checkbox]),.binding-ack,.binding-workbench summary{min-height:44px}
 .binding-workbench input[type=file]{max-width:100%;min-width:0}
 .binding-actions label{min-width:0}
 .binding-workbench input::file-selector-button{min-height:44px;background:var(--erp-subtle);color:var(--erp-text);border:1px solid var(--erp-control-border);border-radius:8px}
}
.binding-workbench{min-width:0;grid-template-columns:minmax(0,1fr);overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
.binding-workbench :is(input,button,textarea){font-variant-numeric:tabular-nums}
@media(prefers-reduced-motion:no-preference){
 .binding-workbench button{transition:border-color var(--erp-motion-fast) ease,background-color var(--erp-motion-menu) ease}
}
@media(prefers-reduced-motion:reduce){
 .binding-workbench button{transition:none}
}
</style>
