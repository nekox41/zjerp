<script setup>
defineProps({loading:Boolean,hasLoaded:Boolean,error:String,filtered:Boolean,label:String})
defineEmits(['retry','clear'])
</script>
<template>
 <div class="directory-empty">
  <p v-if="loading" role="status">{{hasLoaded?'正在刷新列表…':'正在加载列表…'}}</p>
  <div v-else-if="error" role="alert"><b>列表加载失败</b><p>{{error}}</p><button type="button" class="secondary-button" @click="$emit('retry')">重试</button></div>
  <div v-else-if="filtered" role="status"><p>没有符合当前筛选条件的记录。</p><button type="button" class="secondary-button" @click="$emit('clear')">清除筛选</button></div>
  <p v-else role="status">暂无{{label}}记录</p>
 </div>
</template>
<style scoped>
.directory-empty{text-align:center;padding:2rem 1rem;color:var(--erp-muted);overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
.directory-empty [role="alert"] b{color:var(--erp-danger)}
@media(max-width:767.98px),(pointer:coarse){
 .directory-empty button{min-width:44px;min-height:44px}
}
</style>
