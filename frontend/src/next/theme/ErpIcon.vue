<script setup>
// Decorative glyphs: the enclosing control supplies its visible text / accessible name.
const paths = {
  home: 'M3 10l9-7 9 7v10H15v-7H9v7H3Z',
  equipment: 'M3 4h18v13H3zM8 21h8m-4-4v4M6 11h3l2-4 3 7 2-3h2',
  contract: 'M5 3h10l4 4v14H5zM14 3v5h5M9 12h6m-6 4h4',
  maintenance: 'M12 3l8 3v5q0 6-8 10-8-4-8-10V6zM8.5 12l2.5 2.5 5-5',
  project: 'M3 5h7l2 3h9v12H3zM3 11h18',
  workflow: 'M3 4h6v6H3zM15 14h6v6h-6zM9 7h7q2 0 2 2v5M4 16l2 2 5-5',
  employee: 'M15.5 7.5a3.5 3.5 0 1 1-7 0 3.5 3.5 0 1 1 7 0ZM5 20a7 6 0 0 1 14 0',
  partner: 'M12 8a3 3 0 1 1-6 0 3 3 0 1 1 6 0ZM3 19a6 5 0 0 1 12 0M16 5a3 3 0 0 1 0 6m1 3q4 1 4 5',
  customer: 'M3 21h18M5 21V3h10v18m0-12h5v12M9 7h2m-2 4h2m-2 4h2',
  template: 'M3 4h18v16H3zM3 9h18M10 9v11',
  split: 'M12 21V11M12 14 4 6m0 5V5h6m2 9 8-8m-5-1h5v6',
  account: 'M3 5h18v14H3zM11 10a2 2 0 1 1-4 0 2 2 0 1 1 4 0ZM6 16q3-5 6 0m3-6h3m-3 4h2',
  migration: 'M3 8h17l-4-4M21 16H4l4 4',
  status: 'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0ZM6 12h3l2-5 3 10 2-5h2',
  business: 'M3 7h18v13H3zM9 7V4h6v3M3 12q9 3 18 0m-9 1v3',
  more: 'M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z',
  logout: 'M10 4H4v16h6m0-8h11m-5-5 5 5-5 5',
  back: 'M20 12H4m7-7-7 7 7 7',
  chevron: 'M9 6l6 6-6 6',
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
