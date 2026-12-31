<script setup>
import {computed,inject,onBeforeUnmount,onMounted,ref,watch} from 'vue'
import {api} from './api'
import FormDialog from './FormDialog.vue'
import TablePager from './TablePager.vue'
const props=defineProps({userId:Number})
const emit=defineEmits(['self-changed','updated'])
const setMobileTopbarAction=inject('setMobileTopbarAction',null)
const rows=ref([]),q=ref(''),loading=ref(false),busy=ref(false),error=ref(''),notice=ref(''),dialog=ref(null),form=ref({}),formError=ref('')
const labels={employee:'普通员工',manager:'管理人员',admin:'超级账户'}
const shown=computed(()=>rows.value.filter(x=>[x.username,x.display_name,labels[x.role]].join(' ').toLowerCase().includes(q.value.trim().toLowerCase())))
const page=ref(1),pageSize=ref(20)
const pagedShown=computed(()=>{const start=(page.value-1)*pageSize.value;return shown.value.slice(start,start+pageSize.value)})
watch([q,pageSize],()=>{page.value=1})
watch(()=>shown.value.length,n=>{const max=Math.max(1,Math.ceil(n/pageSize.value));if(page.value>max)page.value=max})
const superAccount=computed(()=>dialog.value?.item?.username==='admin')
let listRequest
async function load(){
 listRequest?.abort()
 const controller=listRequest=new AbortController()
 loading.value=true;error.value=''
 try{
  const data=await api('/admin/identities',{signal:controller.signal})
  if(!controller.signal.aborted)rows.value=data
 }catch(e){if(!controller.signal.aborted)error.value=e.message}
 finally{if(controller===listRequest)loading.value=false}
}
function open(item=null){if(busy.value)return;formError.value='';dialog.value={item};form.value={username:item?.username||'',displayName:item?.display_name||'',password:'',role:item?(item.role||''):'employee',status:item?.status==='active'?'active':item?'disabled':'active'}}
function close(){if(busy.value)return;dialog.value=null;form.value={};formError.value=''}
async function save(){
 if(busy.value||!dialog.value)return
 const item=dialog.value.item
 busy.value=true;formError.value='';notice.value=''
 try{
  const {username,displayName,password,role,status}=form.value
  if(!username.trim()||!displayName.trim())return formError.value='姓名和账号不能为空'
  if((!item||password)&&(!password.trim()||password.length<12||new TextEncoder().encode(password).length>72))
   return formError.value='密码至少 12 个字符，不能全为空白，且不能超过 72 个 UTF-8 字节'
  if(superAccount.value ? role!=='admin'||status!=='active' : !['employee','manager'].includes(role))
   return formError.value='请选择有效权限，超级账户必须保持启用且不可降级'
  const body=item?{displayName,role,status,...(password?{password}:{})}:{username,displayName,password,role}
  await api(item?'/admin/identities/'+item.id:'/admin/identities',{method:item?'PUT':'POST',body:JSON.stringify(body)})
  const self=item&&Number(item.id)===Number(props.userId)&&password
  dialog.value=null;form.value={}
  if(self){emit('self-changed');return}
  notice.value=item?'账户已更新':'账户已创建'
  await load();emit('updated')
 }catch(e){formError.value=e.message}finally{busy.value=false}
}
watch(busy,()=>{
 setMobileTopbarAction?.({label:'＋ 新建',disabled:busy.value,onClick:()=>open()})
},{immediate:true})
onBeforeUnmount(()=>{listRequest?.abort();setMobileTopbarAction?.(null)})
onMounted(load)
</script>
<template><section class="account-module">
 <div class="section-heading"><div><h2>账户列表</h2><p>管理员维护所有登录账户。权限仅分为三类。</p></div><button class="primary-button m-desktop-only" :disabled="busy" @click="open()">＋ 新建账户</button></div>
 <p v-if="error" class="message error" role="alert">{{error}}</p><p v-if="notice" class="message success" role="status">{{notice}}</p>
 <section class="panel"><div class="account-toolbar"><input v-model="q" placeholder="搜索姓名、账号或权限" aria-label="搜索账户"><button v-if="q.trim()" type="button" class="secondary-button" @click="q = ''">清除筛选</button><span class="muted">共 {{shown.length}} 个账户</span><button class="secondary-button" :disabled="loading||busy" @click="load">刷新</button></div>
 <div class="table-wrap m-desktop-only"><table class="erp-fit-table"><thead><tr><th>姓名</th><th>账号</th><th>权限</th><th>状态</th><th class="account-right erp-sticky-action">操作</th></tr></thead><tbody><tr v-for="item in pagedShown" :key="item.id"><td><b>{{item.display_name}}</b></td><td>{{item.username}}</td><td><span class="account-tier" :class="item.role">{{labels[item.role]||'权限未配置'}}</span></td><td><span class="account-status" :class="{ active: item.status === 'active' }">{{item.status==='active'?'启用':'停用'}}</span></td><td class="account-right erp-sticky-action"><button class="secondary-button" :disabled="busy" @click="open(item)">编辑</button></td></tr></tbody></table><p v-if="!shown.length" class="empty">{{loading?'正在加载…':'暂无符合条件的账户'}}</p></div>
 <div class="m-only">
  <div v-if="shown.length" class="m-card-list">
   <article v-for="item in pagedShown" :key="'ma-'+item.id" class="m-card">
    <div class="m-card-head">
     <h4 class="m-card-title">{{item.display_name}}</h4>
     <span class="account-tier" :class="item.role">{{labels[item.role]||'权限未配置'}}</span>
    </div>
    <div class="m-card-grid">
     <div class="m-card-kv"><span>登录账号</span><b>{{item.username}}</b></div>
     <div class="m-card-kv"><span>账号状态</span><b class="account-status" :class="{ active: item.status === 'active' }">{{item.status==='active'?'启用':'停用'}}</b></div>
    </div>
    <div class="m-card-actions"><button type="button" class="m-btn-primary" :disabled="busy" @click="open(item)">编辑账号</button></div>
   </article>
  </div>
  <p v-else class="empty">{{loading?'正在加载…':'暂无符合条件的账户'}}</p>
 </div>
 <TablePager v-model:page="page" v-model:page-size="pageSize" :total="shown.length" label="账户列表分页"/>
 </section>
 <FormDialog :draft="form" v-if="dialog" :title="dialog.item?'编辑账户':'新建账户'" :steps="['账号资料','密码与权限']" :busy="busy" :error="formError" @clear-error="formError=''" auto-open @close="close" :save-label="dialog.item?'保存':'创建账户'">
 <template #default="{step,finish}"><form class="account-form" @submit.prevent="finish(()=>save())">
 <div v-show="step===0" class="wizard-fields" data-wizard-step="0">
 <label>姓名<input v-model.trim="form.displayName" required maxlength="200" autocomplete="name" autofocus></label>
 <label>账号<input v-model.trim="form.username" :readonly="!!dialog.item" required maxlength="100" autocomplete="off"></label>
 </div><div v-show="step===1" class="wizard-fields" data-wizard-step="1"><label>{{dialog.item?'新密码（可选）':'密码'}}<input v-model="form.password" type="password" :required="!dialog.item" minlength="12" maxlength="72" autocomplete="new-password" placeholder="至少 12 个字符"></label>
 <label>权限<select v-model="form.role" :disabled="superAccount"><option v-if="superAccount" value="admin">超级账户（admin）</option><option value="employee">普通员工</option><option value="manager">管理人员</option></select></label>
 <p class="muted account-role-help">{{form.role==='admin'?'唯一超级账户，拥有全部业务与系统管理权限，不可停用或降级。':'管理人员与普通员工权限一致，可访问除系统管理外的所有业务、档案与工具页面并执行操作；不可管理账户、查看系统状态或执行数据迁移。'}}</p>
 <label v-if="dialog.item&&!superAccount">状态<select v-model="form.status"><option value="active">启用</option><option value="disabled">停用</option></select></label>
 <button type="submit" class="primary-button" :disabled="busy">保存</button></div>
 </form></template></FormDialog>

 </section></template>
<style scoped>
.erp-sticky-action{position:sticky;right:0;background:var(--erp-surface);box-shadow:-6px 0 12px -10px var(--erp-border);white-space:nowrap;z-index:1}

th.erp-sticky-action{background:var(--erp-subtle);z-index:2}

tbody tr:hover .erp-sticky-action{background:var(--erp-subtle)}

.account-module,.account-form{font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.account-module{display:grid;gap:16px}
.account-toolbar{display:flex;align-items:center;gap:12px;flex-wrap:wrap;margin-bottom:16px}
.account-toolbar input{max-width:320px;flex:1;min-width:160px}
.account-toolbar .muted{margin-left:auto}
.account-right{text-align:right}
.account-tier,.account-status{font-weight:600;justify-self:start;display:inline-block;padding:3px 9px;border-radius:5px;background:var(--erp-subtle);color:var(--erp-muted);font-size:0.75rem;white-space:nowrap}
.account-tier.manager{background:var(--erp-accent-soft);color:var(--erp-accent)}
.account-tier.admin{background:var(--erp-warning-soft);color:var(--erp-warning)}
.account-status.active{background:var(--erp-success-soft);color:var(--erp-success)}
.account-form{padding:24px;display:grid;grid-template-columns:minmax(0,1fr);gap:16px;color:var(--erp-text)}
.account-form label{display:grid;gap:8px;grid-template-columns:minmax(0,1fr);font-size:0.8125rem;font-weight:600}
.account-form input,.account-form select,.account-toolbar input{min-width:0;min-height:38px;width:100%;box-sizing:border-box;border:1px solid var(--erp-control-border);border-radius:8px;padding:10px 12px;font:inherit;background:var(--erp-surface);color:var(--erp-text)}
.account-form input[readonly],.account-form select:disabled{background:var(--erp-subtle);color:var(--erp-muted)}
.account-role-help{margin:-8px 0 0;font-size:0.75rem;line-height:1.6}
.account-footer{display:flex;justify-content:flex-end;gap:8px;border-top:1px solid var(--erp-divider);padding-top:16px;margin-top:6px}
@media(max-width:767.98px){.account-module{grid-template-columns:minmax(0,1fr);min-width:0;max-width:100%}
.account-toolbar{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px;min-width:0}
.account-toolbar input{max-width:none;grid-column:1/-1}
.account-toolbar .muted{grid-column:1/-1;grid-row:2;margin-left:0}
.account-form{padding:16px}
.account-toolbar button:last-child{grid-column:2}
.account-module .m-card-actions button,.account-toolbar :is(input,button),.account-form :is(input,select,button){min-height:44px}}
</style>