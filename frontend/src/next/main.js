import { createApp } from 'vue'
import App from './App.vue'
import EquipmentScanPage from './EquipmentScanPage.vue'
import './style.css'

let theme
try{theme=localStorage.getItem('erp-next-theme')}catch{}
document.documentElement.dataset.erpTheme=theme==='dark'||(theme!=='light'&&matchMedia('(prefers-color-scheme: dark)').matches)?'dark':'light'

const pathMatch = window.location.pathname.match(/^\/e\/([A-Za-z0-9]{4,16})\/?$/)
const queryToken = new URLSearchParams(window.location.search).get('e')
const qrToken = pathMatch?.[1] || (queryToken && /^[A-Za-z0-9]{4,16}$/.test(queryToken) ? queryToken : null)

if (qrToken) {
  createApp(EquipmentScanPage, { qrToken }).mount('#next-app')
} else {
  createApp(App).mount('#next-app')
}