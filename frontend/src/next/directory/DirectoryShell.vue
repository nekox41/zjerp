<script setup>
import {ref} from "vue"
const navCollapsed=ref(false)
defineProps({
  title: { type: String, required: true },
  total: { type: Number, default: null },
  unit: { type: String, default: '条' },
  description: String
})
</script>
<template>
  <section class="panel archive-directory" :class="{'archive-nav-collapsed':navCollapsed}">
    <div class="archive-toolbar">
      <div class="archive-heading">
        <h2>{{ title }} <span v-if="total!==null" class="archive-count">共 {{total}} {{unit}}</span></h2>
        <button type="button" class="secondary-button archive-nav-toggle" :aria-expanded="!navCollapsed" @click="navCollapsed=!navCollapsed">{{navCollapsed?'展开导航':'收起导航'}}</button>
        <p v-if="description" class="archive-hint">{{description}}</p>
      </div>
      <div class="archive-tools">
        <div class="archive-search"><slot name="search"/></div>
        <div v-if="$slots.create" class="archive-create"><slot name="create"/></div>
      </div>
    </div>
    <div v-if="$slots.filters||$slots.secondary" class="archive-filterbar">
      <div v-if="$slots.filters" class="archive-filters"><slot name="filters"/></div>
      <div v-if="$slots.secondary" class="archive-secondary"><slot name="secondary"/></div>
    </div>
    <slot/>
  </section>
</template>
<style src="./directory.css"></style>
