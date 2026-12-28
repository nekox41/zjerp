// Volatile, per-open baseline. Compare the actual form model, not rendered inputs:
// multi-step controls can be hidden, custom pickers hold IDs, and File input values reset.
export function copyDraft(value) {
  if (Array.isArray(value)) return value.map(copyDraft)
  if (value && Object.getPrototypeOf(value) === Object.prototype)
    return Object.fromEntries(Object.entries(value).map(([key, item]) => [key, copyDraft(item)]))
  // Files are immutable: retain identity, never read or serialize their contents.
  return value
}
export function equalDraft(a, b) {
  if (Object.is(a, b)) return true
  if (Array.isArray(a) || Array.isArray(b))
    return Array.isArray(a) && Array.isArray(b) && a.length === b.length && a.every((v, i) => equalDraft(v, b[i]))
  if (!a || !b || Object.getPrototypeOf(a) !== Object.prototype || Object.getPrototypeOf(b) !== Object.prototype) return false
  const keys = Object.keys(a)
  return keys.length === Object.keys(b).length && keys.every(key => Object.hasOwn(b, key) && equalDraft(a[key], b[key]))
}

// The route guard can inspect mounted dialogs without reading any field values.
// Never store drafts in browser storage or in this registry.
const guards = new Set()
export function registerFormGuard(readStatus) {
  guards.add(readStatus)
  return () => guards.delete(readStatus)
}
export function activeFormStatus() {
  return [...guards].reduce((status, readStatus) => {
    const current = readStatus()
    return {dirty:status.dirty || current.dirty, busy:status.busy || current.busy}
  }, {dirty:false, busy:false})
}
