<script setup>
import {ref,onMounted} from 'vue'
import {api} from './api'
import ModalDialog from './ModalDialog.vue'
import SearchSelect from './SearchSelect.vue'
defineProps({partners:Array})
const emit=defineEmits(['close','created'])
const form=ref({count:10,partnerId:'',managerId:'',technicalId:''})
const engineers=ref([]),busy=ref(false),error=ref(''),result=ref(null)
const copyStatus=ref(''),copying=ref(false)
async function copyNumbers(event){
 if(copying.value)return
 const button=event.currentTarget
 const text=result.value.numbers.join('\n')
 copying.value=true
 copyStatus.value=''
 try{
  try{await navigator.clipboard.writeText(text)}
  catch{
   if(!button.isConnected)return
   const field=document.createElement('textarea')
   field.value=text
   field.readOnly=true
   field.style.cssText='position:fixed;top:0;left:0;opacity:0;pointer-events:none'
   button.after(field)
   try{
    field.select()
    if(!document.execCommand('copy'))throw new Error()
   }finally{
    field.remove()
    button.focus({preventScroll:true})
   }
  }
  copyStatus.value='已复制'
 }catch{copyStatus.value='复制失败，请手动选择编号复制'}
 finally{copying.value=false}
}
onMounted(async()=>{
 try{
  engineers.value=(await api('/business/blank-maintenance/engineers')).map(e=>({...e,name:e.name+' · '+e.certificate}))
 }catch(e){error.value=e.message}
})
async function create(){
 if(busy.value||result.value)return
 const f=form.value
 if(!Number.isInteger(f.count)||f.count<1||f.count>100){
  error.value='份数必须是 1 至 100 之间的整数'
  return
 }
 if(!f.partnerId||!f.managerId||!f.technicalId||String(f.managerId)===String(f.technicalId)){
  error.value='请选择中间人和两位不同的工程师'
  return
 }
 if(!window.confirm('确认登记 '+f.count+' 份空白维保合同？提交后将占用正式合同编号。'))return
 busy.value=true
 error.value=''
 try{
  result.value=await api('/business/blank-maintenance',{method:'POST',body:JSON.stringify(f)})
  emit('created')
 }catch(e){error.value=e.message}finally{busy.value=false}
}
async function download(){
 if(busy.value||!result.value)return
 if(!result.value.batch){error.value='缺少下载批次，请保留编号并联系管理员，勿重复登记';return}
 busy.value=true
 error.value=''
 try{await api('/business/blank-maintenance/'+result.value.batch,{download:'空白维保合同.zip'})}
 catch(e){error.value='压缩包下载失败，请重试，无需重新登记。'+(/[一-龥]/.test(e.message)?e.message:'')}finally{busy.value=false}
}
</script>
<template>
 <ModalDialog title="批量登记空白维保合同" :busy="busy" @close="emit('close')">
  <div class="blank-form">
   <p v-if="error" role="alert" class="message error">{{error}}</p>
   <template v-if="result">
    <div class="number-actions">
     <strong>已登记 {{result.numbers.length}} 份，等待寄回</strong>
     <button type="button" class="secondary-button" :aria-busy="copying" :disabled="copying||!result.numbers.length" @click="copyNumbers">一键复制全部编号</button>
     <span role="status">{{copyStatus}}</span>
    </div>
    <div class="numbers">{{result.numbers.join('、')}}</div>
    <p>解压后按编号打印。收到签署件后，在合同列表搜索编号，打开详情，点击「寄回登记」补录。</p>
    <button class="primary-button" :disabled="busy" @click="download">{{busy?'正在下载…':'下载 Word 压缩包'}}</button>
   </template>
   <form v-else class="blank-fields" @submit.prevent="create">
    <label>份数（1–100）<input v-model.number="form.count" type="number" step="1" :disabled="busy" min="1" max="100" required></label>
    <div class="blank-field-label">所属中间人<SearchSelect :disabled="busy" aria-label="所属中间人" v-model="form.partnerId" :options="partners" placeholder="搜索中间人"/></div>
    <div class="blank-field-label">项目负责人<SearchSelect :disabled="busy" aria-label="项目负责人" v-model="form.managerId" :options="engineers" placeholder="选择工程师及证书编号"/></div>
    <div class="blank-field-label">技术负责人<SearchSelect :disabled="busy" aria-label="技术负责人" v-model="form.technicalId" :options="engineers" placeholder="选择工程师及证书编号"/></div>
    <p class="muted">仅列出已登记证书编号的在职工程师。中间人仅在系统登记。寄回补录前不会创建项目。</p>
    <button class="primary-button" :disabled="busy">{{busy?'正在登记…':'分配编号并登记'}}</button>
   </form>
  </div>
 </ModalDialog>
</template>
<style scoped>
.blank-form,.blank-fields{display:grid;gap:16px;min-width:0}
.blank-form{padding:20px;font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.number-actions{display:flex;align-items:center;flex-wrap:wrap;gap:8px}
.blank-fields>label,.blank-field-label{display:grid;gap:8px;min-width:0;font-size:.875rem;color:var(--erp-text)}
input{display:block;min-height:38px;padding:9px;background:var(--erp-surface);color:var(--erp-text);border:1px solid var(--erp-control-border);border-radius:8px;width:100%}
@media(max-width:767.98px){.blank-form button,.blank-fields input{min-height:44px}}
.numbers{overflow-wrap:anywhere;max-height:35vh;overflow:auto;line-height:1.8}
</style>
