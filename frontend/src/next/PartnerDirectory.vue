<script setup>
import DirectoryShell from "./directory/DirectoryShell.vue"
import DirectoryDetail from "./directory/DirectoryDetail.vue"
import {useDirectoryPage} from './useDirectoryPage'
import DirectoryEmpty from './DirectoryEmpty.vue'
import {computed,inject,onBeforeUnmount,onMounted,ref,watch} from 'vue'
import {api} from './api'
import ModalDialog from './ModalDialog.vue'
import FormDialog from './FormDialog.vue'
import TablePager from './TablePager.vue'
const props=defineProps({permissions:{type:Array,default:()=>[]}})
const emit=defineEmits(['navigate'])
const setMobileTopbarAction=inject('setMobileTopbarAction',null)
const can=p=>props.permissions.includes(p)
const canEdit=computed(()=>can('partner:write'))
const q=ref(''),busy=ref(false),error=ref(''),notice=ref('')
const {rememberRow,focusResult,rows,total:totalRows,page,pageSize,loading,listError,filtered,hasLoaded,load,turn,resize,retry}=useDirectoryPage('/business/partners',()=>({q:q.value}),{q})
const detail=ref(null),origin=ref(null),editor=ref(null),form=ref({name:'',contact:'',region:''})
let detailSeq=0
watch(loading,active=>{if(active)++detailSeq},{flush:'sync'})
watch(canEdit,allowed=>{
 if(!allowed){editor.value=null;form.value=blank();cancelOperation();error.value=''}
})
async function show(id,event){
  rememberRow(id)
 if(busy.value||detail.value||editor.value)return
 const seq=++detailSeq
 const rect=event?.currentTarget?.getBoundingClientRect()||null
 try{
  error.value='';const record=await api('/business/partners/'+id)
  if(seq!==detailSeq||String(record.id)!==String(id)||busy.value||editor.value)return
  origin.value=rect;detail.value=record
 }catch(e){if(seq===detailSeq)error.value=e.message}
}
function closeDetail(){
 if(busy.value)return
 ++detailSeq;cancelOperation();detail.value=null
}
function blank(){return {name:'',contact:'',region:''}}
function edit(record=null){
 if(!canEdit.value||busy.value||editor.value)return
 ++detailSeq
 error.value='';notice.value='';form.value=blank()
 if(record)form.value={name:record.name||'',contact:record.contact||'',region:record.region||''}
 editor.value={id:record?.id||null}
}
function close(){if(!busy.value){error.value='';editor.value=null;form.value=blank()}}
async function save(){
 if(busy.value||!canEdit.value||!editor.value)return false
 if(!form.value.name.trim()){error.value='请填写中间人姓名';return false}
 busy.value=true;error.value=''
 try{
  const id=editor.value.id
  const result=await api('/business/partners'+(id?'/'+id:''),{method:id?'PUT':'POST',body:JSON.stringify(form.value)})
  if(detail.value?.id===result.id)detail.value=result
  editor.value=null;form.value=blank();await load()
  notice.value=id?'中间人资料已更新':'中间人已创建'
 }catch(e){error.value=e.message}finally{busy.value=false}
}
const canMerge=computed(()=>canEdit.value&&can('contract:write')&&can('project:write'))
const deleteBlock=computed(()=>detail.value?.contracts?.length||detail.value?.projectCount?'仍有关联，不能直接删除。请先核对合同、项目或合并到另一份档案。':detail.value?.hasImportLinks?'档案仍有导入来源记录，不能删除；请使用合并以保留来源。':'')
const operation=ref(''),operationSource=ref(null),targetQuery=ref(''),targets=ref([]),targetId=ref(null)
const opError=ref(''),searching=ref(false)
const target=computed(()=>targets.value.find(r=>r.id===targetId.value))
let searchSeq=0
const queryChanged=ref(false)
watch(targetQuery,()=>{
 ++searchSeq;targets.value=[];targetId.value=null;searching.value=false;opError.value='';queryChanged.value=true
},{flush:'sync'})
watch(canMerge,allowed=>{if(!allowed&&operation.value==='merge')cancelOperation()})
async function searchTargets(){
 if(busy.value||!canMerge.value||operation.value!=='merge')return
 queryChanged.value=false
 const seq=++searchSeq;searching.value=true;opError.value='';targetId.value=null;targets.value=[]
 try{
  const result=await api('/business/partners?q='+encodeURIComponent(targetQuery.value))
  if(seq===searchSeq)targets.value=result.filter(r=>r.id!==operationSource.value?.id)
 }catch(e){if(seq===searchSeq)opError.value=e.message}
 finally{if(seq===searchSeq)searching.value=false}
}
function openOperation(kind){
 if(!detail.value||busy.value||!canEdit.value||(kind==='merge'&&!canMerge.value))return
 ++detailSeq;operationSource.value={...detail.value};operation.value=kind;opError.value='';notice.value='';targetQuery.value='';targetId.value=null
 if(kind==='merge')void searchTargets()
}
function cancelOperation(){
 if(busy.value)return
 ++searchSeq;operation.value='';operationSource.value=null;opError.value='';targets.value=[];searching.value=false
}
async function applyOperation(){
 if(busy.value||!detail.value||!operation.value||!operationSource.value)return
 if(detail.value.id!==operationSource.value.id){opError.value='来源档案已改变，请取消后重新操作。';return}
 const merge=operation.value==='merge'
 if(!canEdit.value||(merge?(!canMerge.value||!target.value||searching.value):deleteBlock.value))return
 const source=operationSource.value, name=source.name,kept=target.value?.name,keptId=merge?target.value?.id:null
 busy.value=true;opError.value=''
 try{
  const path='/business/partners/'+source.id
  const result=await api(merge?path+'/merge':path,merge?{method:'POST',body:JSON.stringify({targetId:targetId.value})}:{method:'DELETE'})
  ++detailSeq;++searchSeq;operation.value='';operationSource.value=null;detail.value=null
  notice.value=merge?`已将「${name}」合并到「${kept}」，转移 ${result.movedContracts} 份合同、${result.movedProjects} 个项目。`:`已删除「${name}」。`
  await load();focusResult(keptId)
 }catch(e){opError.value=e.message}
 finally{busy.value=false}
}
watch([canEdit,busy],()=>{
 if(!setMobileTopbarAction)return
 setMobileTopbarAction(canEdit.value?{label:'＋ 新建',disabled:busy.value,onClick:()=>edit()}:null)
},{immediate:true})
onBeforeUnmount(()=>{++detailSeq;++searchSeq;setMobileTopbarAction?.(null)})
onMounted(load)
</script>
<template>
<DirectoryShell class="partner-page" title="中间人列表" :total="hasLoaded&&!loading&&!listError?totalRows:null" unit="人" description="业务介绍人及合作方档案；输入 #档案编号 可精确查找。">
 <template #search>
  <input v-model="q" aria-label="搜索中间人" placeholder="姓名、联系方式、地区或 #编号" @keyup.enter="load(true)">
  <button type="button" class="secondary-button" :disabled="loading" @click="load(true)">搜索</button>
 </template>
 <template #create v-if="canEdit"><button type="button" class="primary-button" :disabled="busy" @click="edit()">＋ 新建中间人</button></template>
 <template #filters v-if="filtered"><button type="button" class="secondary-button" @click="q='';load(true)">清除筛选</button></template>
 <template #secondary><button type="button" class="secondary-button" :disabled="loading" @click="retry">刷新</button></template>
 <p v-if="error&&!editor" class="message error" role="alert">{{error}}</p><p v-if="notice" class="message success" role="status">{{notice}}</p>
 <div class="table-wrap m-desktop-only"><table class="partner-table"><thead><tr><th>姓名</th><th>联系方式</th><th>地区</th><th>关联合同</th><th class="partner-col-action">操作</th></tr></thead>
  <tbody><tr v-for="r in rows" :key="r.id" :class="{'archive-record-selected':detail?.id===r.id}">
   <td><div class="partner-name"><span class="partner-avatar">{{r.name.slice(0,1)}}</span><div class="partner-identity"><button type="button" class="archive-name" :data-route-row="r.id" :title="r.name" @click="show(r.id,$event)">{{r.name}}</button><small>#{{r.id}}</small></div></div></td>
   <td class="partner-ellipsis" :title="r.contact||''">{{r.contact||'—'}}</td><td class="partner-ellipsis" :title="r.region||''">{{r.region||'—'}}</td><td>{{r.contract_count??'—'}} 份</td>
   <td class="partner-col-action"><button type="button" class="secondary-button" :data-route-row="r.id" @click="show(r.id,$event)">查看详情</button></td>
  </tr></tbody></table>
 <DirectoryEmpty v-if="!rows.length" :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="中间人" @retry="retry" @clear="q='';load(true)"/></div>
 <div class="m-only">
  <div v-if="rows.length" class="m-card-list">
   <article v-for="r in rows" :key="'mp-'+r.id" class="m-card archive-card-record">
    <div class="m-card-head">
     <div class="m-card-title-wrap"><span class="partner-avatar">{{r.name.slice(0,1)}}</span><div class="partner-identity"><h4 class="m-card-title"><button type="button" class="archive-card-name" :data-route-row="r.id" :title="r.name" @click="show(r.id,$event)">{{r.name}}</button></h4><small>#{{r.id}}</small></div></div>
     <span class="mobile-hub-badge">{{r.contract_count??'—'}} 份合同</span>
    </div>
    <div class="m-card-grid">
     <div class="m-card-kv"><span>联系方式</span><b>{{r.contact||'—'}}</b></div>
     <div class="m-card-kv"><span>地区</span><b>{{r.region||'—'}}</b></div>
    </div>
    <div class="m-card-actions"><button type="button" class="m-btn-primary" :data-route-row="r.id" @click="show(r.id,$event)">查看详情</button></div>
   </article>
  </div>
  <DirectoryEmpty v-else :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="中间人" @retry="retry" @clear="q='';load(true)"/>
 </div>
 <TablePager :page="page" :page-size="pageSize" :total="totalRows" @update:page="turn" @update:page-size="resize" label="中间人列表分页"/>
</DirectoryShell>
<DirectoryDetail v-if="detail" :title="detail.name+' · 中间人档案'" :origin="origin" :busy="busy" @close="closeDetail">
 <div class="partner-detail">
  <div class="partner-detail-heading"><h4>基本资料</h4><button v-if="canEdit" type="button" class="secondary-button" @click="edit(detail)">编辑资料</button></div>
  <dl class="partner-fields"><div><dt>姓名</dt><dd>{{detail.name}}</dd></div><div><dt>联系方式</dt><dd>{{detail.contact||'—'}}</dd></div><div><dt>地区</dt><dd>{{detail.region||'—'}}</dd></div></dl>
  <div class="partner-contract-heading"><h4>关联合同</h4><span>{{detail.contracts?.length||0}} 份</span></div>
  <div v-if="detail.contracts?.length" class="partner-contracts">
   <article v-for="c in detail.contracts" :key="c.id" class="partner-contract">
    <div class="partner-contract-main"><b>{{c.title}}</b><small>{{c.contract_no}}</small></div>
    <button v-if="can('contract:read')" type="button" class="secondary-button" @click="emit('navigate',c.id)">查看合同</button>
   </article>
  </div>
  <p v-else class="partner-empty-inline">这个中间人目前还没有绑定合同。</p>
  <p>直接关联项目：{{detail.projectCount||0}} 个</p>
  <div v-if="canEdit" class="manage-actions">
   <button v-if="canMerge" type="button" class="secondary-button" @click="openOperation('merge')">合并到其他档案</button>
   <button type="button" class="secondary-button destructive" @click="openOperation('delete')">删除档案</button>
  </div>
  <p v-if="error&&!editor" class="message error" role="alert">{{error}}</p>
 </div>
</DirectoryDetail>
<ModalDialog v-if="operation&&operationSource" :title="operation==='merge'?'合并中间人档案':'删除中间人档案'" :busy="busy" @close="cancelOperation">
 <div class="partner-detail operation">
  <p>来源：<strong>{{operationSource.name}}（#{{operationSource.id}}）</strong>。关联 {{operationSource.contracts?.length||0}} 份合同、{{operationSource.projectCount||0}} 个项目。</p>
  <template v-if="operation==='merge'">
   <label>查找保留档案<input v-model="targetQuery" :disabled="busy" placeholder="姓名、联系方式、地区或 #编号" @keyup.enter="searchTargets"></label>
   <button type="button" class="secondary-button" :disabled="busy" @click="searchTargets">查找目标</button>
   <p>每次最多查询 500 条，可能还有更多；输入 #档案编号（如 #505）可精确定位。</p>
   <label>要保留的中间人<select v-model="targetId" :disabled="searching||busy">
    <option :value="null" disabled>{{searching?'查询中…':'请选择目标档案'}}</option>
    <option v-for="r in targets" :key="r.id" :value="r.id">{{r.name}}（#{{r.id}}）· {{r.contact||'无联系方式'}} · {{r.region||'无地区'}}</option>
   </select></label>
   <p v-if="queryChanged">请点击“查找目标”更新候选档案。</p>
   <p v-else-if="!searching&&!opError&&!targets.length">没有匹配的其他档案，可以换个关键词查找。</p>
   <p>合同分成、备注和项目关联将转给目标档案，来源档案随后删除。保留目标的姓名、联系方式和地区，仅用来源资料补齐空白。两人已关联同一合同时不会合并。</p>
   <div v-if="target" class="archive-merge-compare">
    <section><b>来源（将移除）</b><p>{{operationSource.name}} · #{{operationSource.id}}</p><p>{{operationSource.contact||'无联系方式'}} · {{operationSource.region||'无地区'}}</p></section>
    <section><b>保留：<strong>{{target.name}}（#{{target.id}}）</strong></b><p>{{target.contact||'无联系方式'}} · {{target.region||'无地区'}}</p></section>
   </div>
  </template>
  <p v-else>{{deleteBlock||'此档案没有合同、项目或导入来源关联。确认后将永久删除，不能撤销。'}}</p>
  <p v-if="opError" class="message error" role="alert">{{opError}}</p>
  <div class="manage-actions">
   <button type="button" class="secondary-button" :disabled="busy" @click="cancelOperation">取消</button>
   <button type="button" class="primary-button" :disabled="busy||(operation==='merge'?!target:!!deleteBlock)" @click="applyOperation">
    {{busy?'正在处理…':operation==='merge'?'确认合并':'确认删除'}}
   </button>
  </div>
 </div>
</ModalDialog>
<FormDialog :draft="form" v-if="editor" :title="editor.id?'编辑中间人':'新建中间人'" :steps="['基本信息']" :busy="busy" :error="error" @clear-error="error=''" auto-open @close="close">
 <template #default="{step,finish}"><form @submit.prevent="finish(save)">
  <div v-show="step===0" class="wizard-fields" data-wizard-step="0">
   <label>姓名<input v-model.trim="form.name" required maxlength="240" autocomplete="off"></label>
   <label>联系方式<input v-model.trim="form.contact" maxlength="240" placeholder="电话、手机、微信或邮箱"></label>
   <label>地区<input v-model.trim="form.region" maxlength="160" placeholder="例如：杭州市 · 浙江省"></label>
   <button type="submit" :disabled="busy" class="primary-button">保存</button>
  </div>
 </form></template>
</FormDialog>
</template>
<style scoped>
.partner-page,.partner-detail,input,select{font-variant-numeric:tabular-nums}
@media(max-width:767.98px){button,input,select{min-height:44px}}
.partner-identity{min-width:0;display:grid;gap:3px}.partner-identity small{font-size:12px;color:var(--erp-muted);overflow-wrap:anywhere}
.manage-actions{display:flex;flex-wrap:wrap;gap:10px}.destructive{color:var(--erp-danger)}.operation{display:grid;gap:12px}.operation p{margin:0;overflow-wrap:anywhere}.operation label{display:grid;gap:6px;min-width:0}.operation input,.operation select{max-width:100%;min-width:0;box-sizing:border-box}.operation>button{justify-self:start}

.partner-page{min-height:calc(100dvh - 142px);padding:24px;display:flex;flex-direction:column;gap:22px}
.partner-toolbar{display:flex;justify-content:space-between;align-items:center;gap:16px;flex-wrap:wrap}.partner-toolbar h3{font-size:19px;margin:0 0 6px}.partner-toolbar p{font-size:13px;color:var(--erp-muted);margin:0}
.partner-actions{display:flex;align-items:center;gap:10px;flex-wrap:wrap}.partner-actions input{border:1px solid var(--erp-border);padding:11px 13px;border-radius:10px;min-width:240px}
.partner-table{width:100%;table-layout:fixed}.partner-table th,.partner-table td{padding:12px 10px;text-align:left;vertical-align:middle}.partner-table th:last-child,.partner-table td:last-child{width:108px;text-align:center}.partner-table tbody tr{transition:background-color var(--erp-motion-fast)}.partner-table tbody tr:hover{background:var(--erp-subtle)}
.partner-ellipsis{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.partner-col-action{position:sticky;right:0;background:var(--erp-surface);box-shadow:-6px 0 12px -10px var(--erp-border);white-space:nowrap;z-index:1}
.partner-table th.partner-col-action{background:var(--erp-subtle);z-index:2}
.partner-table tbody tr:hover .partner-col-action{background:var(--erp-subtle)}
.partner-name{display:flex;align-items:center;gap:10px}.partner-avatar{flex-shrink:0;width:34px;height:34px;display:grid;place-items:center;background:var(--erp-accent-soft);color:var(--erp-accent);border-radius:12px;font-weight:700}
.partner-empty{text-align:center;padding:70px 12px;color:var(--erp-muted)}.partner-empty p{font-size:13px}
.partner-detail{color:var(--erp-text);background:var(--erp-surface);padding:20px 26px}.partner-detail-heading,.partner-contract-heading{display:flex;align-items:center;justify-content:space-between;gap:10px;margin-bottom:16px}.partner-detail h4{margin:12px 0;font-size:14px}.partner-contract-heading span{font-size:12px;color:var(--erp-muted)}
.partner-fields{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px;margin:0 0 24px}.partner-fields dt{color:var(--erp-muted);font-size:12px;margin-bottom:5px}.partner-fields dd{margin:0;overflow-wrap:anywhere;font-size:14px;white-space:pre-wrap}
.partner-contracts{display:grid;gap:10px}.partner-contract{background:var(--erp-surface);display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px 14px;align-items:center;border:1px solid var(--erp-border);border-radius:12px;padding:13px}.partner-contract-main{display:grid;gap:5px;min-width:0}.partner-contract-main b{font-size:13px;overflow-wrap:anywhere}.partner-contract-main small{font-size:11px;color:var(--erp-muted)}.partner-contract button{grid-column:2;grid-row:1 / span 2}
.partner-empty-inline{font-size:13px;color:var(--erp-muted);padding:18px;border:1px dashed var(--erp-border);border-radius:12px;text-align:center}
@media(max-width:767.98px){.partner-page{padding:12px;min-height:auto;gap:14px;min-width:0;max-width:100%}.partner-fields{grid-template-columns:minmax(0,1fr)}.partner-actions{width:100%;min-width:0;display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px}.partner-actions input{min-width:0;max-width:none;width:100%;box-sizing:border-box}.partner-detail{color:var(--erp-text);background:var(--erp-surface);padding:16px}.partner-contract{grid-template-columns:minmax(0,1fr)}.partner-contract button{grid-column:auto;grid-row:auto;justify-self:start}}
@media(prefers-reduced-motion:reduce){.partner-table tbody tr{transition:none}}
</style>
