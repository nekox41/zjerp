<script setup>
import {reactive,ref,watch,computed} from 'vue'
import {saveAs} from 'file-saver'
import ModalDialog from './ModalDialog.vue'
import {draft,word,uppercase} from './maintenanceWord.js'

const props=defineProps({contract:Object})
defineEmits(['close'])
const c=computed(()=>props.contract)
const fields={
 '合同与项目':{no:'合同编号',project:'项目名称',client:'甲方',amount:'维保金额（元）',start:'维保开始日期',end:'维保结束日期',signed:'签订时间',place:'签订地点',overview:'工程概况（位置、楼层、面积）'},
 '服务与费用':{scope:'维保范围',extra:'额外服务',limit:'单次设备费分界（元）',cap:'乙方累计承担上限（合同额 %）',hours:'应急到场时限（小时）',payment:'付款方式及时间'},
 '甲方资料':{code:'统一社会信用代码',legal:'法定代表人',address:'住所地',mail:'通讯地址（默认同住所地）',contact:'项目负责人',phone:'联系方式',info:'电话、传真及邮箱'},
 '乙方及收款资料':{company:'乙方',office:'住所地及通讯地址',director:'法定代表人',tech:'技术负责人及证书编号',manager:'项目负责人及证书编号',tel:'联系方式',officeInfo:'电话、传真及邮箱',bank:'开户银行',account:'收款账号'}
}
const systems='火灾自动报警系统 火灾应急照明及疏散指示 消防电话系统 消防广播系统 消防电梯系统 消防供电设施 消防供水系统 自动喷水灭火系统 消火栓系统 机械排烟系统 机械加压送风系统 防火分隔设施 电气火灾监控系统 自动寻的灭火装置 气体灭火系统 泡沫灭火系统 细水雾灭火系统'.split(' ')
function initialFields(c){return {
 ...Object.fromEntries(Object.values(fields).flatMap(group=>Object.keys(group).map(k=>[k,'']))),
 no:c.contract_no,project:c.projects?.find(p=>p.service_type==='maintenance')?.name||c.title,
 client:c.customer_name||'',amount:c.serviceTypes?.length===1?c.amount:'',
 company:'河南众基消防技术有限公司',office:'河南省郑州市高新区紫竹路16号1号楼3楼302C',
 bank:'中原银行郑州商务外环路支行',cap:5,hours:6
}}
const f=reactive(initialFields(c.value))
const numeric=['amount','limit','cap','hours']
const optional=['extra','signed','place',...Object.keys(fields['甲方资料']),...Object.keys(fields['乙方及收款资料']).slice(1)]
const preview=ref(false),content=ref(''),original=ref('')
const error=ref('')
watch(()=>c.value.id??c.value.contract_no??c.value,()=>{
 Object.assign(f,initialFields(c.value))
 preview.value=false
 original.value=content.value=error.value=''
})
function generate(){
 error.value=''
 if(Object.keys(f).some(k=>!optional.includes(k)&&!String(f[k]??'').trim())){
  error.value='请填写所有必填项，不能只输入空格'
  return
 }
 try{
  const next=draft(f)
 if(next!==original.value){
  if(content.value!==original.value&&!window.confirm('重新生成会覆盖预览中的手动修改，是否继续？'))return
  original.value=content.value=next
 }
 preview.value=true
 }catch{error.value="合同生成失败，请核对填写内容后重试"}
}
function download(){
 error.value=''
 try{saveAs(new Blob([word(content.value)],{type:'application/vnd.openxmlformats-officedocument.wordprocessingml.document'}),f.no+'-'+f.project+'-维保合同草稿.docx')}catch{error.value='无法下载 Word 草稿，请检查浏览器下载权限后重试'}
}
</script>

<template>
 <ModalDialog title="生成维保合同" wide @close="$emit('close')">
  <template #subheader><p v-if="error" role="alert">{{error}}</p></template>
  <section v-if="preview" class="draft">
   <p>可直接修改全文。签署前请核对双方资料、收款账号、技术标准及违约条款。关闭窗口后不保留修改。</p>
   <textarea v-model="content" aria-label="合同全文" class="paper"/>
   <div class="actions"><button class="secondary-button" @click="error='';preview=false">返回填写</button>
    <button class="primary-button" :disabled="!content.trim()" @click="download">下载 Word 草稿</button></div>
  </section>
  <form v-else class="draft" @submit.prevent="generate">
   <p>仅生成本地草稿，不修改合同台账。标 * 为必填，其余资料可下载后补齐。</p>
   <p v-if="c.serviceTypes?.length>1">综合合同请单独填写维保金额。</p>
   <fieldset v-for="(group,name) in fields" :key="name">
    <legend>{{name}}</legend>
    <div class="grid">
     <label v-for="(label,k) in group" :key="k" :class="{full:['overview','scope','extra','payment'].includes(k)}">
      {{label}}{{optional.includes(k)?'':' *'}}
      <input v-model.trim="f[k]" :required="!optional.includes(k)" :type="numeric.includes(k)?'number':['start','end','signed'].includes(k)?'date':'text'"
       :min="k==='end'?f.start:numeric.includes(k)?0.01:undefined" :max="k==='cap'?100:numeric.includes(k)?999999999999.99:undefined" :step="numeric.includes(k)?0.01:undefined">
      <small v-if="k==='amount' && f.amount>0">{{uppercase(f.amount)}}</small>
      <span v-if="['scope','extra','payment','limit'].includes(k)" class="choices">
       <button v-for="v in k==='scope'?systems:k==='extra'?['免费充装灭火器。']:k==='limit'?[100,200]:['合同签订后7个工作日内一次性付清。']" :key="v" type="button"
        @click.prevent="f[k]=k==='scope'?[...new Set([...f.scope.split('、').filter(Boolean),v])].join('、'):v">{{v}}</button>
      </span>
     </label>
    </div>
   </fieldset>
   <div class="actions"><button class="primary-button">预览合同全文</button></div>
  </form>
 </ModalDialog>
</template>

<style scoped>
.draft{padding:16px 22px;max-height:70dvh;overflow:auto;color:var(--erp-text)}
p,small{font-size:13px;color:var(--erp-muted)}
fieldset{border:none;margin:18px 0;padding:0;min-width:0}
legend{font-weight:700;margin-bottom:12px}
.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(260px,100%),1fr));gap:14px}
.full{grid-column:1/-1}
label{display:grid;gap:6px;font-size:14px;align-content:start;min-width:0}
input,.paper{box-sizing:border-box;width:100%;min-width:0;border:1px solid var(--erp-control-border);background:var(--erp-surface);color:var(--erp-text);font-variant-numeric:tabular-nums;border-radius:8px;padding:9px}
.paper{height:51dvh;line-height:1.9;font-size:16px;padding:18px}
.choices,.actions{display:flex;gap:7px;flex-wrap:wrap}
.choices button{background:var(--erp-accent-soft);color:var(--erp-accent);border:0;border-radius:5px;padding:5px 8px;cursor:pointer}
.actions{justify-content:flex-end;margin-top:10px}
[role=alert]{color:var(--erp-danger);margin:8px 16px}
input[type=number]{text-align:right}
.draft button,.draft input{min-height:38px}
@media(max-width:768px){.draft button,.draft input{min-height:44px;min-width:44px}.draft{padding:12px}}
</style>
