<script setup>
import {ref} from 'vue'
import ModalDialog from './ModalDialog.vue'
import {projectServices} from './project-services.mjs'

defineProps({name:String,numbers:String,groups:Array,link:Boolean})
defineEmits(['close','confirm','select'])
const modal=ref(null)
</script>

<template>
  <ModalDialog ref="modal" title="发现相似项目" wide @close="$emit('close')">
    <div class="similar-review">
      <div class="warning">
        <strong>请核对《{{name}}》，避免重复申请编号</strong>
        <div>拟占编号：{{numbers}}</div>
      </div>
      <section v-for="group in groups" :key="group.type">
        <h3>{{group.label}}</h3>
        <article v-for="p in group.matches" :key="p.id">
          <div>
            <strong>{{p.name}}</strong>
            <div>{{projectServices(p).find(n=>n.service_type===group.type)?.project_no || p.project_no}} · 相似度 {{p.matchScore}}%</div>
            <div>{{p.customer_name || '甲方待定'}}</div>
          </div>
          <button v-if="!link || group.eligible.some(item=>item.id===p.id)" type="button" class="secondary-button" @click="$emit('select',p.id,group.type)">{{link?'关联此项目':'打开已有项目'}}</button>
          <span v-else>请先返回选择相同甲方</span>
        </article>
      </section>
    </div>
    <template #footer>
      <div class="review-actions">
        <button type="button" class="secondary-button" @click="modal.requestClose()">返回核对</button>
        <button type="button" class="primary-button" @click="$emit('confirm')">确认非重复，继续申请</button>
      </div>
    </template>
  </ModalDialog>
</template>

<style scoped>
.similar-review{display:grid;gap:16px;color:var(--erp-text);overflow-wrap:anywhere}
.warning{background:var(--erp-warning-soft);color:var(--erp-warning);padding:12px;border-radius:8px}
h3{font-size:1rem;margin:0 0 8px}
article,.review-actions{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:12px}
article{border:1px solid var(--erp-border);border-radius:12px;color:var(--erp-muted)}
article strong{color:var(--erp-text)}
article+article{margin-top:8px}
article button{flex:none}
.review-actions{justify-content:flex-end;border-top:1px solid var(--erp-divider)}
@media(max-width:768px){
  article,.review-actions{flex-direction:column;align-items:stretch}
  button{min-height:44px}
}
</style>
