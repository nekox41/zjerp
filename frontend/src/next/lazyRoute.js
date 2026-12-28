import {defineAsyncComponent, defineComponent, h} from 'vue'

const Loading = defineComponent({
  setup: () => () => h('section', {class: 'panel', role: 'status', 'aria-busy': 'true'}, '正在加载模块…')
})
const LoadError = defineComponent({
  setup: () => () => h('section', {class: 'panel'}, [
    h('p', {role: 'alert'}, '模块加载失败，请检查网络后重新加载页面。'),
    // A failed dynamic import may be cached by the browser; a document reload
    // re-verifies the session. No business form has mounted in this failed route.
    h('button', {type: 'button', class: 'secondary-button', onClick: () => location.reload()}, '重新加载页面')
  ])
})

// The existing authorized branch mounts this wrapper; pending imports render no
// records. Props/events/keys and lifecycle pass directly to the loaded module.
export function lazyRoute(loader) {
  return defineAsyncComponent({loader, loadingComponent: Loading, errorComponent: LoadError,
    delay: 0, timeout: 15000, suspensible: false})
}
