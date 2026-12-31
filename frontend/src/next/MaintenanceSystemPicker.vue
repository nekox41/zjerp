<script setup>
import { computed, nextTick, ref } from 'vue'
import { systemOptions } from '../utils/wbcard'

const props = defineProps({
 modelValue: { type: String, default: '' },
 disabled: { type: Boolean, default: false },
 required: { type: Boolean, default: true }
})
const emit = defineEmits(['update:modelValue'])

const keyword = ref('')
const searchInput = ref(null), grid = ref(null), order = ref(null)

function navigate(event) {
 if (props.disabled || event.isComposing || event.keyCode === 229) return
 const inSearch = event.target === searchInput.value
 const options = [...grid.value.querySelectorAll('input')]
 const index = options.indexOf(event.target)
 if (event.key === 'Escape' && keyword.value) {
  keyword.value = ''
  searchInput.value.focus()
 } else if (event.key === 'Enter') {
  if (!inSearch && !event.repeat) event.target.click()
  else if (inSearch) options[0]?.focus()
 } else if (event.key === 'ArrowDown') {
  options[index + 1]?.focus()
 } else if (event.key === 'ArrowUp') {
  if (index === 0) searchInput.value.focus()
  else options[inSearch ? options.length - 1 : index - 1]?.focus()
 } else return
 event.preventDefault()
 event.stopPropagation()
}

async function restoreFocus(index, operation) {
 await nextTick()
 const tags = order.value?.querySelectorAll('.sys-tag')
 const tag = tags?.[Math.min(index, tags.length - 1)]
 const action = tag?.querySelectorAll('button')[operation]
 if (action && !action.disabled) action.focus()
 else (tag?.querySelector('.remove') || searchInput.value)?.focus()
}

const tokens = computed(() =>
 String(props.modelValue || '')
  .split(/[、，,\n]+/)
  .map(s => s.trim())
  .filter(Boolean)
)

const selectedPresetCount = computed(() =>
 systemOptions.filter(opt => tokens.value.includes(opt)).length
)

const filteredOptions = computed(() => {
 const q = keyword.value.trim()
 return q ? systemOptions.filter(opt => opt.includes(q)) : systemOptions
})

function updateTokens(list) {
 emit('update:modelValue', list.join('、'))
}

function toggleOption(opt) {
 if (props.disabled) return
 updateTokens(tokens.value.includes(opt)
  ? tokens.value.filter(item => item !== opt)
  : [...tokens.value, opt])
}

function selectAll() {
 if (props.disabled) return
 const list = [...tokens.value]
 for (const opt of filteredOptions.value) {
  if (!list.includes(opt)) list.push(opt)
 }
 updateTokens(list)
}

function clearAll() {
 if (props.disabled) return
 const visible = new Set(filteredOptions.value)
 if (keyword.value.trim()) {
  updateTokens(tokens.value.filter(t => !visible.has(t)))
 } else {
  updateTokens([])
 }
}

function moveToken(index, delta) {
 if (props.disabled) return
 const target = index + delta
 if (target < 0 || target >= tokens.value.length) return
 const list = [...tokens.value]
 const [item] = list.splice(index, 1)
 list.splice(target, 0, item)
 updateTokens(list)
 void restoreFocus(target, delta < 0 ? 0 : 1)
}

function removeToken(index) {
 if (props.disabled) return
 const list = [...tokens.value]
 list.splice(index, 1)
 updateTokens(list)
 void restoreFocus(index, 2)
}
</script>

<template>
 <div class="sys-picker">
  <div class="sys-head">
   <div>
    <span class="sys-label">选择维护保养系统</span>
    <small class="sys-count">单击即可勾选或取消（已选 {{ selectedPresetCount }} / {{ systemOptions.length }} 项）</small>
   </div>
   <div class="sys-actions">
    <input
     ref="searchInput" v-model="keyword" @keydown="navigate"
     type="search"
     class="sys-search"
     placeholder="筛选系统名称…"
     aria-label="筛选维护保养系统"
     :disabled="disabled"
    >
    <button type="button" class="secondary-button sys-btn" :disabled="disabled || !filteredOptions.length" @click="selectAll">全选当前</button>
    <button type="button" class="secondary-button sys-btn" :disabled="disabled || !tokens.length || (keyword.trim() && !filteredOptions.some(opt=>tokens.includes(opt)))" @click="clearAll">{{keyword.trim()?'清空当前':'清空'}}</button>
   </div>
  </div>

  <div ref="grid" class="sys-grid" @keydown="navigate" role="group" aria-label="维护保养系统多选">
   <label
    v-for="opt in filteredOptions"
    :key="opt"
    class="sys-chip"
    :class="{ active: tokens.includes(opt), disabled }"
   >
    <input
     type="checkbox"
     :checked="tokens.includes(opt)"
     :disabled="disabled"
     @change="toggleOption(opt)"
    >
    <span>{{ opt }}</span>
   </label>
  </div>
  <p v-if="!filteredOptions.length" class="sys-empty">没有匹配「{{ keyword }}」的系统，可直接在下方文本框补充自定义内容。</p>

  <div v-if="tokens.length" class="sys-order">
   <span class="sys-order-title">已选顺序（可调整卡面显示顺序）：</span>
   <div ref="order" class="sys-tags">
    <span v-for="(item, idx) in tokens" :key="item + '-' + idx" class="sys-tag">
     <b>{{ idx + 1 }}.</b>
     <span>{{ item }}</span>
     <button type="button" class="sys-tag-op" title="前移" :aria-label="'前移'+item" :disabled="disabled || idx === 0" @click="moveToken(idx, -1)">←</button>
     <button type="button" class="sys-tag-op" title="后移" :aria-label="'后移'+item" :disabled="disabled || idx === tokens.length - 1" @click="moveToken(idx, 1)">→</button>
     <button type="button" class="sys-tag-op remove" title="移除" :aria-label="'移除'+item" :disabled="disabled" @click="removeToken(idx)">×</button>
    </span>
   </div>
  </div>

  <label class="sys-textarea-label">
   <span>维护保养内容（将印制在维保卡两行横线区域，支持微调或补充）</span>
   <textarea
    :value="modelValue"
    rows="3"
    maxlength="4000"
    :required="required"
    placeholder="请在上方勾选系统，或直接输入维护保养内容"
    :disabled="disabled"
    @input="emit('update:modelValue', $event.target.value)"
   />
  </label>
  <small class="sys-hint">当前 {{ String(modelValue || '').trim().length }} 字；若内容超出卡片两行最大排版容量，系统会在预览/生成时自动缩小字号或提示精简。</small>
 </div>
</template>

<style scoped>
.sys-picker{display:grid;min-width:0;grid-template-columns:minmax(0,1fr);overflow-wrap:anywhere;gap:12px}
.sys-head{display:flex;align-items:center;justify-content:space-between;gap:10px;flex-wrap:wrap}
.sys-label{display:block;font-size:12px;font-weight:600;color:var(--erp-muted)}
.sys-count{display:block;margin-top:3px;font-size:11px;color:var(--erp-muted)}
.sys-actions{display:flex;min-width:0;align-items:center;gap:8px;flex-wrap:wrap}
.sys-search{width:170px !important;padding:7px 10px !important;font-size:12px !important;border-radius:9px !important}
.sys-btn{padding:7px 11px;font-size:12px;border-radius:9px}
.sys-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(195px,1fr));gap:8px;max-height:240px;overflow-y:auto;padding:2px}
.sys-chip{display:flex !important;align-items:center;gap:8px;padding:9px 11px;border:1px solid var(--erp-border);border-radius:10px;background:var(--erp-surface);color:var(--erp-text);font-size:12px !important;font-weight:500 !important;cursor:pointer;user-select:none;transition:border-color var(--erp-motion-fast),background-color var(--erp-motion-fast)}
.sys-chip:hover:not(.disabled){border-color:var(--erp-accent);background:var(--erp-subtle)}
.sys-chip.active{border-color:var(--erp-accent);background:var(--erp-accent-soft);color:var(--erp-accent);font-weight:650 !important}
.sys-chip.disabled{opacity:.6;cursor:not-allowed}
.sys-chip input{width:15px !important;height:15px;margin:0;flex-shrink:0;cursor:inherit}
.sys-chip span{line-height:1.35}
.sys-empty{margin:0;font-size:12px;color:var(--erp-muted)}
.sys-order{display:grid;gap:6px;padding:10px 12px;border-radius:10px;background:var(--erp-subtle)}
.sys-order-title{font-size:11px;color:var(--erp-muted);font-weight:600}
.sys-tags{display:flex;flex-wrap:wrap;gap:6px}
.sys-tag{display:inline-flex;flex-wrap:wrap;max-width:100%;box-sizing:border-box;align-items:center;gap:5px;padding:4px 8px;border-radius:8px;background:var(--erp-surface);border:1px solid var(--erp-border);font-size:11px;color:var(--erp-text)}
.sys-tag b{color:var(--erp-accent)}
.sys-tag-op{border:0;background:transparent;padding:0 3px;color:var(--erp-muted);font-size:12px;line-height:1;cursor:pointer}
.sys-tag-op:hover:not(:disabled){color:var(--erp-accent)}
.sys-tag-op.remove:hover:not(:disabled){color:var(--erp-danger)}
.sys-tag-op:disabled{opacity:.35;cursor:not-allowed}
.sys-textarea-label{display:grid;gap:6px}
.sys-hint{font-size:11px;color:var(--erp-muted);margin-top:-6px}
.sys-picker,.sys-search,textarea{font-variant-numeric:tabular-nums}
.sys-search,textarea{color:var(--erp-text);background:var(--erp-surface);border:1px solid var(--erp-control-border);min-width:0}
.sys-chip:focus-within{outline:2px solid var(--erp-accent);outline-offset:-2px}
.sys-tag-op{min-width:32px;min-height:32px}
@media(prefers-reduced-motion:reduce){.sys-chip{transition:none}}
@media(max-width:767.98px){
 .sys-picker button,.sys-chip,.sys-search{min-height:44px}
 .sys-tag-op{min-width:44px}
 .sys-tag>span{flex:1 1 70%}
 .sys-grid{grid-template-columns:1fr}.sys-search{width:100% !important}}
</style>
