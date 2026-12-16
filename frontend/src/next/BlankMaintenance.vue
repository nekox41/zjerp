<script setup>
import {ref,onMounted} from 'vue'
import {api} from './api'
import ModalDialog from './ModalDialog.vue'
import SearchSelect from './SearchSelect.vue'
defineProps({partners:Array})
const emit=defineEmits(['close','created'])
const form=ref({count:10,partnerId:'',managerId:'',technicalId:''})
const engineers=ref([]),busy=ref(false),error=ref(''),result=ref(null)
onMounted(async()=>{
 try{
  engineers.value=(await api('/business/blank-maintenance/engineers')).map(e=>({...e,name:e.name+' · '+e.certificate}))
 }catch(e){error.value=e.message}
})
async function create(){
 if(busy.value||result.value)return
 const f=form.value
 if(!f.partnerId||!f.managerId||!f.technicalId||f.managerId===f.technicalId){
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
 busy.value=true
 error.value=''
 try{await api('/business/blank-maintenance/'+result.value.batch,{download:'空白维保合同.zip'})}
 catch(e){error.value=e.message}finally{busy.value=false}
}
</script>
<template>
 <ModalDialog title="批量登记空白维保合同" :busy="busy" @close="emit('close')">
  <div class="blank-form">
   <p v-if="error" role="alert" class="message error">{{error}}</p>
   <template v-if="result">
    <strong>已登记 {{result.numbers.length}} 份，等待寄回</strong>
    <div class="numbers">{{result.numbers.join('、')}}</div>
    <p>解压后按编号打印。收到签署件后，在合同列表搜索编号，打开详情，点击「寄回登记」补录。</p>
    <button class="primary-button" :disabled="busy" @click="download">下载 Word 压缩包</button>
   </template>
   <form v-else class="blank-fields" @submit.prevent="create">
    <label>份数（1–100）<input v-model.number="form.count" type="number" min="1" max="100" required></label>
    <div>所属中间人<SearchSelect v-model="form.partnerId" :options="partners" placeholder="搜索中间人"/></div>
    <div>项目负责人<SearchSelect v-model="form.managerId" :options="engineers" placeholder="选择工程师及证书编号"/></div>
    <div>技术负责人<SearchSelect v-model="form.technicalId" :options="engineers" placeholder="选择工程师及证书编号"/></div>
    <p class="muted">仅列出已登记证书编号的在职工程师。中间人仅在系统登记。寄回补录前不会创建项目。</p>
    <button class="primary-button" :disabled="busy">{{busy?'正在登记…':'分配编号并登记'}}</button>
   </form>
  </div>
 </ModalDialog>
</template>
<style scoped>
.blank-form,.blank-fields{display:grid;gap:16px;min-width:0}
.blank-form{padding:20px}
input{display:block;padding:9px;border:1px solid var(--erp-border);border-radius:8px;width:100%}
.numbers{max-height:35vh;overflow:auto;line-height:1.8}
</style>
