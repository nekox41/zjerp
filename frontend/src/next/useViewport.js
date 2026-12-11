import { readonly, ref } from 'vue'

const MOBILE_QUERY = '(max-width: 767.98px)'
const isMobileRef = ref(
  typeof window !== 'undefined' ? window.matchMedia(MOBILE_QUERY).matches : false
)

let initialized = false

function ensureListener() {
  if (initialized || typeof window === 'undefined') return
  initialized = true
  const mql = window.matchMedia(MOBILE_QUERY)
  isMobileRef.value = mql.matches
  const onChange = (e) => {
    isMobileRef.value = e.matches
  }
  if (mql.addEventListener) {
    mql.addEventListener('change', onChange)
  } else if (mql.addListener) {
    mql.addListener(onChange)
  }
}

export function useViewport() {
  ensureListener()
  return {
    isMobile: readonly(isMobileRef)
  }
}
