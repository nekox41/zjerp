<script setup>
// Decorative glyphs: the enclosing control supplies its visible text / accessible name.
const paths = {
  sun: 'M12 2v2m0 16v2M2 12h2m16 0h2M4.9 4.9l1.4 1.4m11.4 11.4 1.4 1.4M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0Z',
  moon: 'M20.5 14.2A8.8 8.8 0 0 1 9.8 3.5a9 9 0 1 0 10.7 10.7Z',
  search: 'M16 10a6 6 0 1 1-12 0 6 6 0 0 1 12 0Zm-1.7 4.3L21 21',
  add: 'M12 5v14M5 12h14', close: 'm6 6 12 12M18 6 6 18',
  check: 'm4 12 5 5L20 6', next: 'm9 5 7 7-7 7'
}
defineProps({ name: { type: String, required: true } })
</script>
<template>
  <svg class="erp-icon" aria-hidden="true" focusable="false" viewBox="0 0 24 24" fill="none"
       stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
    <path :d="paths[name]" />
  </svg>
</template>
<style scoped>
.erp-icon { display: inline-block; width: var(--erp-icon-size); height: var(--erp-icon-size); flex: none; vertical-align: middle; }
</style>
