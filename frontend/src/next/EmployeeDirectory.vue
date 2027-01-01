<script setup>
import DirectoryShell from "./directory/DirectoryShell.vue"
import DirectoryDetail from "./directory/DirectoryDetail.vue"
import {useDirectoryPage} from './useDirectoryPage'
import DirectoryEmpty from './DirectoryEmpty.vue'
import {computed,inject,onBeforeUnmount,onMounted,ref,watch} from 'vue'
import {api,downloadEmployeeDocument} from './api'
import FormDialog from './FormDialog.vue'
import ModalDialog from './ModalDialog.vue'
import FileDropzone from './FileDropzone.vue'
import TablePager from './TablePager.vue'
const props=defineProps({permissions:{type:Array,default:()=>[]},destination:Object})
const setMobileTopbarAction=inject('setMobileTopbarAction',null)
const canEdit=computed(()=>props.permissions.includes('employee:write'))
const q=ref(''),type=ref(''),busy=ref(false),error=ref(''),notice=ref('')
const {rememberRow,rows,total:totalRows,page,pageSize,loading,listError,filtered,hasLoaded,load,turn,resize,retry}=useDirectoryPage('/business/employees',()=>({q:q.value,type:type.value}),{q,type})
const detail=ref(null),origin=ref(null),editor=ref(null),form=ref({})
const labels={operator:'操作员',engineer:'工程师'},genders={male:'男',female:'女'}
const blank=()=>({fullName:'',gender:'',age:'',employeeType:'operator',idNumber:'',phone:'',certificateNo:'',extraFields:[],documents:[],certificateFiles:[],identityFiles:[]})
async function removeEmployee(record){
 if(!canEdit.value||busy.value||loading.value)return
 const summary=[
  '确认永久删除员工档案「'+record.full_name+'」？',
  '档案 #'+record.id+' · '+(labels[record.employee_type]||'其他')+' · '+(genders[record.gender]||'性别未填'),
  '手机：'+(record.phone||'未填写')+'　证书编号：'+(record.certificate_no||'未填写'),
  '证书和身份证附件将一并删除，无法恢复。请核对同名员工信息。'
 ]
 if(!window.confirm(summary.join('\n\n')))return
 ++detailSeq
 busy.value=true;error.value='';notice.value=''
 try{
  await api('/business/employees/'+record.id,{method:'DELETE'})
  rows.value=rows.value.filter(r=>r.id!==record.id)
  if(detail.value?.id===record.id)detail.value=null
  notice.value='已删除员工档案「'+record.full_name+'」 #'+record.id
  await load()
 }catch(e){error.value=e.message}finally{busy.value=false}
}
let detailSeq=0
watch(loading,active=>{if(active)++detailSeq},{flush:'sync'})
watch(canEdit,allowed=>{
 if(!allowed){editor.value=null;form.value=blank();error.value=''}
})
onBeforeUnmount(()=>{detailSeq++})
async function show(id,event){
 if(busy.value||editor.value||detail.value)return
 rememberRow(id)
 const seq=++detailSeq
 origin.value=event?.currentTarget?.getBoundingClientRect()||null
 try{error.value='';const row=await api('/business/employees/'+id);if(seq===detailSeq&&String(row.id)===String(id))detail.value=row}catch(e){if(seq===detailSeq)error.value=e.message}
}
function edit(record=null){
 if(!canEdit.value||busy.value||editor.value)return
 ++detailSeq
 error.value='';notice.value=''
 form.value=blank()
 if(record){Object.assign(form.value,{fullName:record.full_name,gender:record.gender||'',age:record.age??'',employeeType:record.employee_type,idNumber:record.id_number||'',phone:record.phone||'',certificateNo:record.certificate_no||'',extraFields:(record.extra_fields||[]).map(x=>({...x})),documents:[...(record.documents||[])]})}
 editor.value={id:record?.id||null}
}
function close(){if(!busy.value){error.value='';editor.value=null;form.value=blank()}}
function addExtra(){if(form.value.extraFields.length<50)form.value.extraFields.push({key:'',value:''})}
function existing(kind){return form.value.documents.filter(d=>d.document_type===kind)}
function removeExisting(id){form.value.documents=form.value.documents.filter(d=>d.id!==id)}
async function save(){
 if(busy.value||!canEdit.value||!editor.value)return false
 const {fullName,phone,age}=form.value
 if(!fullName.trim()){error.value='请填写员工姓名';return false}
 if(phone&&(!/^\+?[\d\s()-]+$/.test(phone)||phone.replace(/\D/g,'').length<6)){error.value='请填写有效的手机号码';return false}
 if(age!==''&&(!Number.isInteger(age)||age<0||age>120)){error.value='年龄应为 0 至 120 之间的整数';return false}
 busy.value=true;error.value=''
 try{
  const f=form.value,keys=new Set()
  const extras=f.extraFields.map(x=>{
   const key=x.key.trim();if(!key)throw new Error('请填写自定义资料名称')
   if(keys.has(key.toLowerCase()))throw new Error('自定义资料名称不能重复')
   keys.add(key.toLowerCase());return {key,value:x.value}
  })
  const payload={fullName:f.fullName,gender:f.gender||null,age:f.age===''?null:f.age,employeeType:f.employeeType,idNumber:f.idNumber,phone:f.phone,certificateNo:f.certificateNo,extraFields:extras,keepDocumentIds:f.documents.map(d=>d.id)}
  for(const [kind,key] of [['certificate','certificateFiles'],['identity','identityFiles']]){
   if(existing(kind).length+f[key].length>10)throw new Error('每类证件最多上传10个附件')
   for(const file of f[key])if(file.size>25*1024*1024)throw new Error('单个证件附件不能超过25MB')
  }
  const fd=new FormData();fd.append('profile',JSON.stringify(payload))
  for(const file of f.certificateFiles)fd.append('certificateFiles',file)
  for(const file of f.identityFiles)fd.append('identityFiles',file)
  const id=editor.value.id
  const result=await api('/business/employees'+(id?'/'+id:''),{method:id?'PUT':'POST',body:fd})
  if(detail.value?.id===result.id)detail.value=result
  editor.value=null;form.value=blank();await load();notice.value=id?'档案已更新':'员工已创建'
 }catch(e){error.value=e.message}finally{busy.value=false}
}
function closeDetail(){++detailSeq;detail.value=null;error.value=''}
async function download(doc){
 const seq=detailSeq
 try{error.value='';await downloadEmployeeDocument(detail.value.id,doc.id,doc.original_name)}catch(e){if(seq===detailSeq)error.value=e.message}
}
watch([canEdit,busy],()=>{
 if(!setMobileTopbarAction)return
 setMobileTopbarAction(canEdit.value?{label:'＋ 新建',disabled:busy.value,onClick:()=>edit()}:null)
},{immediate:true})
onBeforeUnmount(()=>setMobileTopbarAction?.(null))
onMounted(async()=>{const pending=load(),seq=detailSeq;await pending;if(seq===detailSeq&&props.destination?.id)await show(props.destination.id)})
</script>
<template>
<DirectoryShell class="employee-page" title="员工列表" :total="hasLoaded&&!loading&&!listError?totalRows:null" unit="人" description="现场操作员与工程师的制文资料档案。">
 <template #search>
  <input v-model="q" aria-label="搜索员工" placeholder="搜索姓名、手机或证书编号" @keyup.enter="load(true)">
  <button type="button" class="secondary-button" :disabled="loading" @click="load(true)">搜索</button>
 </template>
 <template #create v-if="canEdit"><button type="button" class="primary-button" :disabled="busy" @click="edit()">＋ 新建员工</button></template>
 <template #filters>
  <select v-model="type" aria-label="员工类型" @change="load(true)"><option value="">全部类型</option><option value="operator">操作员</option><option value="engineer">工程师</option></select>
  <button v-if="filtered" type="button" class="secondary-button" @click="q='';type='';load(true)">清除筛选</button>
 </template>
 <template #secondary><button type="button" class="secondary-button" :disabled="loading" @click="retry">刷新</button></template>
 <p v-if="error&&!editor" class="message error" role="alert">{{error}}</p><p v-if="notice" class="message success" role="status">{{notice}}</p>
 <div class="table-wrap m-desktop-only"><table class="employee-table"><thead><tr><th>姓名</th><th>性别</th><th>年龄</th><th>类型</th><th>手机号码</th><th>证书编号</th><th class="employee-col-action">操作</th></tr></thead>
 <tbody><tr v-for="r in rows" :key="r.id" :class="{'archive-record-selected':detail?.id===r.id}"><td><div class="employee-name"><span class="employee-avatar">{{r.full_name.slice(0,1)}}</span><button type="button" class="archive-name" :data-route-row="r.id" :title="r.full_name" @click="show(r.id,$event)">{{r.full_name}}</button></div></td><td>{{genders[r.gender]||'—'}}</td><td>{{r.age??'—'}}</td><td><span class="employee-type" :class="{engineer:r.employee_type==='engineer'}">{{(labels[r.employee_type]||'其他')}}</span></td><td>{{r.phone||'—'}}</td><td class="employee-ellipsis" :title="r.certificate_no||''">{{r.certificate_no||'—'}}</td><td class="employee-col-action"><button type="button" class="secondary-button" :data-route-row="r.id" @click="show(r.id,$event)">查看详情</button><button v-if="canEdit" type="button" class="secondary-button employee-delete" :disabled="busy||loading" @click="removeEmployee(r)">删除</button></td></tr></tbody></table>
 <DirectoryEmpty v-if="!rows.length" :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="员工" @retry="retry" @clear="q='';type='';load(true)"/></div>
 <div class="m-only">
  <div v-if="rows.length" class="m-card-list">
   <article v-for="r in rows" :key="'me-'+r.id" class="m-card archive-card-record">
    <div class="m-card-head">
     <div class="m-card-title-wrap"><span class="employee-avatar">{{r.full_name.slice(0,1)}}</span><h4 class="m-card-title"><button type="button" class="archive-card-name" :data-route-row="r.id" :title="r.full_name" @click="show(r.id,$event)">{{r.full_name}}</button></h4></div>
     <span class="employee-type" :class="{engineer:r.employee_type==='engineer'}">{{(labels[r.employee_type]||'其他')}}</span>
    </div>
    <div class="m-card-grid">
     <div class="m-card-kv"><span>手机号码</span><b>{{r.phone||'—'}}</b></div>
     <div class="m-card-kv"><span>性别 / 年龄</span><b>{{genders[r.gender]||'—'}} · {{r.age??'—'}}</b></div>
     <div class="m-card-kv full"><span>证书编号</span><b>{{r.certificate_no||'—'}}</b></div>
    </div>
    <div class="m-card-actions"><button type="button" class="m-btn-primary" :data-route-row="r.id" @click="show(r.id,$event)">查看详情</button><button v-if="canEdit" type="button" class="secondary-button employee-delete" :disabled="busy||loading" @click="removeEmployee(r)">删除</button></div>
   </article>
  </div>
  <DirectoryEmpty v-else :loading="loading" :has-loaded="hasLoaded" :error="listError" :filtered="filtered" label="员工" @retry="retry" @clear="q='';type='';load(true)"/>
 </div>
 <TablePager :page="page" :page-size="pageSize" :total="totalRows" @update:page="turn" @update:page-size="resize" label="员工列表分页"/>
</DirectoryShell>
<DirectoryDetail v-if="detail" :title="detail.full_name+' · 员工档案'" :origin="origin" :busy="busy" @close="closeDetail">
 <div class="employee-detail">
 <div class="employee-detail-heading"><h4>基本资料</h4><button v-if="canEdit" type="button" class="secondary-button" @click="edit(detail)">编辑档案</button></div>
 <dl class="employee-fields"><div><dt>姓名</dt><dd>{{detail.full_name}}</dd></div><div><dt>性别</dt><dd>{{genders[detail.gender]||'—'}}</dd></div><div><dt>年龄</dt><dd>{{detail.age??'—'}}</dd></div><div><dt>类型</dt><dd>{{(labels[detail.employee_type]||'其他')}}</dd></div>
 <div><dt>身份证号码</dt><dd>{{detail.id_number||'—'}}</dd></div><div><dt>手机号码</dt><dd>{{detail.phone||'—'}}</dd></div><div><dt>证书编号</dt><dd>{{detail.certificate_no||'—'}}</dd></div></dl>
  <div v-for="[kind,title] in [['certificate','证书附件'],['identity','身份证附件']]" :key="kind" class="employee-docs"><h4>{{title}}</h4><p v-if="!detail.documents?.some(d=>d.document_type===kind)" class="muted">暂无附件</p><div v-for="doc in detail.documents?.filter(d=>d.document_type===kind)" :key="doc.id" class="employee-document"><span>{{doc.original_name}}</span><button type="button" class="secondary-button" @click="download(doc)">下载原件</button></div></div>
  <h4>其他资料</h4><dl v-if="detail.extra_fields?.length" class="employee-fields"><div v-for="x in detail.extra_fields" :key="x.key"><dt>{{x.key}}</dt><dd>{{x.value||'—'}}</dd></div></dl><p v-else class="muted">暂无自定义资料</p>

 <p v-if="error&&!editor" class="message error" role="alert">{{error}}</p>
 </div>
</DirectoryDetail>
<FormDialog :draft="form" v-if="editor" :title="editor.id?'编辑员工':'新建员工'" :steps="['基本信息','证书与身份证附件','其他资料']" :busy="busy" :error="error" @clear-error="error=''" auto-open @close="close">
 <template #default="{step,finish}"><form @submit.prevent="finish(save)">
 <div v-show="step===0" class="wizard-fields" data-wizard-step="0">
  <label>姓名<input v-model.trim="form.fullName" required maxlength="200"></label>
  <label>性别<select v-model="form.gender"><option value="">未填写</option><option value="male">男</option><option value="female">女</option></select></label>
  <label>年龄<input v-model="form.age" type="number" min="0" max="120" step="1" placeholder="周岁"></label>
  <label>类型<select v-model="form.employeeType" required><option value="operator">操作员</option><option value="engineer">工程师</option></select></label>
  <label>身份证号码<input v-model.trim="form.idNumber" maxlength="40" autocomplete="off"></label>
  <label>手机号码<input v-model.trim="form.phone" type="tel" maxlength="40"></label>
 </div>
 <div v-show="step===1" class="wizard-fields" data-wizard-step="1">
  <label class="wide">证书编号<input v-model.trim="form.certificateNo" maxlength="120"></label>
  <section v-for="[kind,key,title] in [['certificate','certificateFiles','证书附件'],['identity','identityFiles','身份证附件']]" :key="kind" class="employee-upload">
   <FileDropzone v-model="form[key]" :label="title" accept=".pdf,.jpg,.jpeg,.png,application/pdf,image/jpeg,image/png" hint="PDF / JPG / PNG · 单文件最大 25 MB" multiple :max-files="10" :existing-count="existing(kind).length" :disabled="busy"/>
   <div v-for="doc in existing(kind)" :key="doc.id" class="employee-document"><span>{{doc.original_name}}</span><button type="button" class="secondary-button" @click="removeExisting(doc.id)">移除</button></div>
  </section><p class="muted">支持 PDF、JPG、PNG，单文件最大 25 MB；可上传身份证正反面及多个证书文件。</p>
 </div>
 <div v-show="step===2" class="wizard-fields" data-wizard-step="2">
  <p class="muted">按文件制作需要添加额外资料，例如学历、专业、证书有效期。无需填写时可以直接保存。</p>
  <div v-for="(x,i) in form.extraFields" :key="i" class="employee-extra"><label>名称<input v-model.trim="x.key" required maxlength="80" placeholder="例如：学历"></label><label>内容<input v-model="x.value" maxlength="4000" placeholder="例如：本科"></label><button type="button" class="secondary-button" @click="form.extraFields.splice(i,1)">删除</button></div>
  <button type="button" class="secondary-button wide" :disabled="form.extraFields.length>=50" @click="addExtra">＋ 添加自定义资料</button>
  <button type="submit" :disabled="busy" class="primary-button">保存</button>
 </div>
 </form></template>
</FormDialog>
</template>
<style scoped>
.employee-page,.employee-detail,input,select{font-variant-numeric:tabular-nums}
@media(max-width:767.98px){button,input,select{min-height:44px}}
.employee-delete.secondary-button{margin-left:6px;color:var(--erp-danger)}
.employee-delete.secondary-button:hover{border-color:currentColor}
.employee-page{min-height:calc(100dvh - 142px);padding:24px;display:flex;flex-direction:column;gap:22px}.employee-toolbar{display:flex;justify-content:space-between;align-items:center;gap:16px;flex-wrap:wrap}.employee-toolbar h3{font-size:19px;margin:0 0 6px}.employee-toolbar p{font-size:13px;color:var(--erp-muted);margin:0}.employee-actions{display:flex;align-items:center;gap:10px;flex-wrap:wrap}.employee-actions input,.employee-actions select{border:1px solid var(--erp-border);padding:11px 13px;border-radius:10px}.employee-actions input{min-width:210px}
.employee-table{width:100%;min-width:760px;table-layout:fixed}.employee-table th,.employee-table td{padding:12px 10px;text-align:left;vertical-align:middle}.employee-table th:last-child,.employee-table td:last-child{width:156px;text-align:center}.employee-table tbody tr{transition:background-color var(--erp-motion-fast)}.employee-table tbody tr:hover{background:var(--erp-subtle)}.employee-ellipsis{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.employee-col-action{position:sticky;right:0;background:var(--erp-surface);box-shadow:-6px 0 12px -10px var(--erp-border);white-space:nowrap;z-index:1}.employee-table th.employee-col-action{background:var(--erp-subtle);z-index:2}.employee-table tbody tr:hover .employee-col-action{background:var(--erp-subtle)}.employee-name{display:flex;align-items:center;gap:10px}.employee-avatar{flex-shrink:0;width:34px;height:34px;display:grid;place-items:center;background:var(--erp-accent-soft);color:var(--erp-accent);border-radius:12px;font-weight:700}.employee-type{color:var(--erp-text);background:var(--erp-subtle);border-radius:7px;padding:5px 9px;font-size:12px}.employee-type.engineer{color:var(--erp-accent);background:var(--erp-accent-soft)}
.employee-empty{text-align:center;padding:70px 12px;color:var(--erp-muted)}.employee-empty p{font-size:13px}.employee-detail{color:var(--erp-text);background:var(--erp-surface);padding:20px 26px}.employee-detail-heading{display:flex;align-items:center;justify-content:space-between;gap:10px;margin-bottom:16px}.employee-detail h4{margin:12px 0}.employee-fields{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px;margin:0 0 24px}.employee-fields dt{color:var(--erp-muted);font-size:12px;margin-bottom:5px}.employee-fields dd{margin:0;overflow-wrap:anywhere;font-size:14px;white-space:pre-wrap}.employee-docs,.employee-upload{background:var(--erp-surface);padding:14px;border:1px solid var(--erp-border);border-radius:12px;margin-bottom:12px}.employee-document{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:8px 0;border-bottom:1px solid var(--erp-border);font-size:13px}.employee-document:last-child{border-bottom:0}.employee-document span{overflow-wrap:anywhere;min-width:0}.employee-document button{flex-shrink:0}.employee-extra{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1.5fr) auto;align-items:end;gap:8px}.employee-extra button{margin-bottom:2px}
@media(max-width:767.98px){.employee-page{padding:12px;min-height:auto;gap:14px;min-width:0;max-width:100%}.employee-fields{grid-template-columns:minmax(0,1fr)}.employee-actions{width:100%;min-width:0;display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px}.employee-actions select{grid-column:1/-1;width:100%}.employee-actions input{min-width:0;max-width:none;width:100%;box-sizing:border-box}.employee-detail{color:var(--erp-text);background:var(--erp-surface);padding:16px}.employee-extra{grid-template-columns:minmax(0,1fr)}}
@media(prefers-reduced-motion:reduce){.employee-table tbody tr{transition:none}}
</style>
