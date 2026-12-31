const API_BASE = import.meta.env.VITE_NEXT_API_BASE || '/next-api'

const fallbackMessages = {
  401: '身份验证失败，请重新登录',
  403: '没有权限执行此操作',
  413: '提交的内容过大，请减小后重试',
  500: '服务器内部错误，请稍后重试'
}

function networkError(error) {
  if (error?.name === 'AbortError') return error
  return new Error('网络连接中断，请检查网络后重试')
}

async function readBlob(response) {
  try {
    return await response.blob()
  } catch (error) {
    throw networkError(error)
  }
}

async function httpError(response) {
  const { status } = response
  let message = fallbackMessages[status] || (status >= 500
    ? '服务暂时不可用，请稍后重试'
    : '请求失败（' + status + '）')
  const payload = await response.json().catch(() => null)
  const detail = [payload?.detail, payload?.message].find(value =>
    typeof value === 'string' && value.length <= 500 && /\p{Script=Han}/u.test(value) &&
    !/[<>\r\n]|exception|traceback|stacktrace|\bat\s+\w+\.|\w*Error:|unexpected token/i.test(value))
  if (detail) message = detail.trim()
  return Object.assign(new Error(message), { status })
}

async function request(path, options) {
  const token = sessionStorage.getItem('erp-next-token')
  const headers = new Headers(options.headers || {})
  if (options.body && !(options.body instanceof FormData) && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json')
  if (token) headers.set('Authorization', `Bearer ${token}`)
  let response
  try {
    response = await fetch(API_BASE + path, { ...options, headers })
  } catch (error) {
    throw networkError(error)
  }
  // A business permission denial (403) is not proof that the session expired.
  if([401,403].includes(response.status)&&token&&sessionStorage.getItem('erp-next-token')===token&&!path.startsWith('/auth/')&&!path.startsWith('/bootstrap/')){
    window.dispatchEvent(new CustomEvent(response.status===401?'erp-session-invalid':'erp-permission-denied',{detail:{path}}))
  }
  if (!response.ok) throw await httpError(response)
  return response
}

export async function api(path, options = {}) {
  const response = await request(path, options)
  if (options.download) {
    const url = URL.createObjectURL(await readBlob(response))
    const link = document.createElement('a')
    link.href = url
    link.download = options.download
    document.body.appendChild(link)
    link.click()
    link.remove()
    setTimeout(() => URL.revokeObjectURL(url), 30000)
    return
  }
  if (response.status === 204) return null
  let body
  try {
    body = await response.text()
  } catch (error) {
    throw networkError(error)
  }
  if (!body.trim()) return {}
  try {
    return JSON.parse(body)
  } catch {
    throw new Error('服务器返回的数据格式异常，请稍后重试')
  }
}

export async function downloadFile(id, name = '') {
  return api('/files/' + id + '/download', { download: name || 'attachment' })
}

export async function fetchPdf(path, options = {}) {
  const response = await request(path, options)
  if (!response.headers.get('content-type')?.toLowerCase().includes('application/pdf')) {
    throw new Error('服务器未返回有效的文档')
  }
  return readBlob(response)
}

export async function downloadEmployeeDocument(employeeId, documentId, name) {
  return api('/business/employees/' + employeeId + '/documents/' + documentId + '/download', {
    cache: 'no-store', download: name || '证件'
  })
}

export function openPdfWindow(path, options, isCurrent = () => true) {
  return openPreviewWindow(() => fetchPdf(path, options), isCurrent)
}

export function openContractPreview(file) {
  const path = '/files/' + file.file_id + '/download'
  if (/\.pdf$/i.test(file.original_name)) return openPdfWindow(path + '?preview=true')
  return openPreviewWindow(async () => {
    const response = await request(path, {})
    const blob = await readBlob(response)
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
