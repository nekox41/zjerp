const API_BASE = import.meta.env.VITE_NEXT_API_BASE || '/next-api'

export async function api(path, options = {}) {
  const token = sessionStorage.getItem('erp-next-token')
  const headers = new Headers(options.headers || {})
  if (options.body && !(options.body instanceof FormData) && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json')
  if (token) headers.set('Authorization', `Bearer ${token}`)
  const response = await fetch(`${API_BASE}${path}`, { ...options, headers })
  // A business permission denial (403) is not proof that the session expired.
  if([401,403].includes(response.status)&&token&&sessionStorage.getItem('erp-next-token')===token&&!path.startsWith('/auth/')&&!path.startsWith('/bootstrap/')){
    window.dispatchEvent(new CustomEvent(response.status===401?'erp-session-invalid':'erp-permission-denied',{detail:{path}}))
  }
  if (response.ok && options.download) {
    const url=URL.createObjectURL(await response.blob())
    const link=document.createElement('a')
    link.href=url
    link.download=options.download
    link.click()
    setTimeout(()=>URL.revokeObjectURL(url),30000)
    return
  }
  if (response.status === 204) return null
  const payload = await response.json().catch(() => ({}))
  if (!response.ok) {
    const error = new Error(payload.detail || payload.message || `请求失败（${response.status}）`)
    error.status = response.status
    throw error
  }
  return payload
}
export async function downloadFile(id,name='') {
  const token=sessionStorage.getItem('erp-next-token')
  const response=await fetch(`${API_BASE}/files/${id}/download`,{headers:token?{Authorization:`Bearer ${token}`}:{}});
  if(!response.ok){const payload=await response.json().catch(()=>({}));throw new Error(payload.detail||payload.message||'文件下载失败')}
  const blob=await response.blob(),url=URL.createObjectURL(blob),a=document.createElement('a');
  a.href=url;a.download=name||'attachment';document.body.appendChild(a);a.click();a.remove();URL.revokeObjectURL(url);
}

export async function fetchPdf(path, options = {}) {
  const token=sessionStorage.getItem('erp-next-token')
  const headers=new Headers(options.headers||{})
  if(options.body)headers.set('Content-Type','application/json')
  if(token)headers.set('Authorization','Bearer '+token)
  const response=await fetch(API_BASE+path,{...options,headers})
  if(!response.ok){const payload=await response.json().catch(()=>({}));throw new Error(payload.detail||payload.message||'PDF 请求失败')}
  if(!response.headers.get('content-type')?.includes('application/pdf'))throw new Error('服务器未返回 PDF')
  return await response.blob()
}

export async function downloadEmployeeDocument(employeeId,documentId,name){
  const token=sessionStorage.getItem('erp-next-token');
  const response=await fetch(API_BASE+'/business/employees/'+employeeId+'/documents/'+documentId+'/download',{headers:token?{Authorization:'Bearer '+token}:{},cache:'no-store'});
  if(!response.ok){const payload=await response.json().catch(()=>({}));throw new Error(payload.detail||payload.message||'证件下载失败')}
  const url=URL.createObjectURL(await response.blob()),a=document.createElement('a');a.href=url;a.download=name||'证件';document.body.appendChild(a);a.click();a.remove();URL.revokeObjectURL(url);
}

export function openPdfWindow(path, options, isCurrent = () => true) {
  return openPreviewWindow(() => fetchPdf(path, options), isCurrent)
}

export function openContractPreview(file) {
  const path = '/files/' + file.file_id + '/download'
  if (/\.pdf$/i.test(file.original_name)) return openPdfWindow(path + '?preview=true')
  return openPreviewWindow(async () => {
    const token = sessionStorage.getItem('erp-next-token')
    const response = await fetch(API_BASE + path, {headers:token ? {Authorization:'Bearer '+token} : {}})
    if (!response.ok) throw new Error('附件读取失败，请重试。')
    const blob = await response.blob()
    if (!['image/jpeg','image/png'].includes(blob.type)) throw new Error('无法预览该文件，请下载查看。')
    return blob
  })
}

async function openPreviewWindow(load, isCurrent = () => true) {
  const popup = window.open('about:blank', '_blank')
  if (!popup) throw new Error('请允许本站打开弹窗后重试。')
  try {
    popup.opener = null
    popup.document.title = '正在加载预览…'
    const blob = await load()
    if (!isCurrent() || popup.closed) {
      popup.close()
      return false
    }
    const url = URL.createObjectURL(blob)
    const timer = setInterval(() => {
      if (!popup.closed) return
      clearInterval(timer)
      URL.revokeObjectURL(url)
    }, 2000)
    popup.location.replace(url)
    return true
  } catch (e) {
    popup.close()
    throw e
  }
}
