<script setup>
// Only the presentation is shared; native dialog/guard logic remains authoritative.
import ModalDialog from '../ModalDialog.vue'
defineProps({title:{type:String,required:true}, origin:Object,busy:Boolean})
defineEmits(['close'])
</script>
<template>
  <ModalDialog :title="title" :origin="origin" :busy="busy" side wide @close="$emit('close')">
    <div class="archive-detail-content"><slot/></div>
  </ModalDialog>
</template>
