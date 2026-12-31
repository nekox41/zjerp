const { chromium } = require('playwright')
const assert = require('node:assert/strict')
const path = require('node:path')

const DIST_DIR = process.env.DIST_DIR || path.join(__dirname, '../dist')

async function run() {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined })
  const page = await browser.newPage({ hasTouch: true, viewport: { width: 390, height: 844 } })
  page.setDefaultTimeout(8000)
  const errors = []
  page.on('pageerror', e => errors.push(e.message))

  try {
    await page.addInitScript(() => {
      sessionStorage.setItem('erp-next-token', 'fixture')
      window.__cameraTest = { mode: 'ok', tracks: [], stopCount: 0, getUserMediaCalls: 0 }

      const makeStream = () => {
        const canvas = document.createElement('canvas')
        canvas.width = 640
        canvas.height = 480
        const ctx = canvas.getContext('2d')
        ctx.fillStyle = '#254fbd'
        ctx.fillRect(0, 0, canvas.width, canvas.height)
        ctx.fillStyle = '#ffffff'
        ctx.font = 'bold 36px sans-serif'
        ctx.fillText('TEST CAMERA', 40, 80)
        const stream = canvas.captureStream(10)
        for (const track of stream.getTracks()) {
          const origStop = track.stop.bind(track)
          track.stop = () => {
            window.__cameraTest.stopCount += 1
            return origStop()
          }
          window.__cameraTest.tracks.push(track)
        }
        return stream
      }

      const mediaDevices = {
        getUserMedia: async () => {
          window.__cameraTest.getUserMediaCalls += 1
          if (window.__cameraTest.mode === 'deny') {
            const err = new DOMException('Permission denied', 'NotAllowedError')
            throw err
          }
          return makeStream()
        }
      }
      Object.defineProperty(navigator, 'mediaDevices', {
        configurable: true,
        value: mediaDevices
      })
    })

    await page.route('**/*', async route => {
      const req = route.request()
      const url = new URL(req.url())
      if (url.origin !== 'https://fixture.local') return route.abort()
      if (!url.pathname.startsWith('/next-api/')) {
        return route.fulfill({ path: path.join(DIST_DIR, url.pathname) })
      }
      const p = url.pathname.slice(9)
      const json = value => route.fulfill({ json: value })
      if (p === '/bootstrap/status') return json({ initialized: true })
      if (p === '/auth/me') {
        return json({
          displayName: '测试',
          permissions: ['workspace:read', 'project:read', 'project:write', 'report:read', 'report:write', 'file:upload', 'file:read', 'report:photo:read', 'report:photo:write']
        })
      }
      if (p === '/business/projects/page') {
        return json({
          total: 1,
          page: 1,
          pageSize: 20,
          items: [{ id: 1, name: '测试大楼消防检测', project_no: 'ZJXF202612JC182', customer_name: '测试甲方', service_type: 'fire_inspection', status: 'planned' }]
        })
      }
      if (p === '/business/projects/1/deliveries') return json([])
      return json([])
    })

    await page.goto('https://fixture.local/next.html#/business/projects/other')
    await page.getByRole('button', { name: '交付登记', exact: true }).first().click()
    await page.getByRole('button', { name: '＋ 新增登记', exact: true }).click()

    const shootBtn = page.locator('.delivery button.camera-action').first()
    await shootBtn.waitFor()
    await shootBtn.click()

    const camDialog = page.locator('dialog.ccm-dialog')
    await camDialog.waitFor({ state: 'visible' })
    await page.locator('button.ccm-shutter:not([disabled])').waitFor()

    // Ensure no horizontal overflow on 390px viewport
    const overflow = await camDialog.evaluate(el => el.scrollWidth > el.clientWidth + 1)
    assert.equal(overflow, false, 'camera modal must not overflow horizontally at 390px')

    // Burst capture 3 photos without closing
    const shutter = page.getByRole('button', { name: '拍照', exact: true })
    await shutter.click()
    await page.locator('.ccm-count', { hasText: /已拍 1 \/ \d+ 张/ }).waitFor()
    await shutter.click()
    await page.locator('.ccm-count', { hasText: /已拍 2 \/ \d+ 张/ }).waitFor()
    await shutter.click()
    await page.locator('.ccm-count', { hasText: /已拍 3 \/ \d+ 张/ }).waitFor()
    assert.equal(await camDialog.locator('.ccm-thumb-wrap').count(), 3)

    // Delete 1 photo (middle one)
    await camDialog.getByRole('button', { name: '删除第 2 张照片', exact: true }).click()
    await page.locator('.ccm-count', { hasText: /已拍 2 \/ \d+ 张/ }).waitFor()
    assert.equal(await camDialog.locator('.ccm-thumb-wrap').count(), 2)

    // Finish and verify 2 files filled + all tracks ended
    await camDialog.getByRole('button', { name: '完成（2）', exact: true }).click()
    await camDialog.waitFor({ state: 'detached' })

    const zoneRows = page.locator('.delivery .file-dropzone').first().locator('.file-zone-row')
    assert.equal(await zoneRows.count(), 2, 'should fill 2 captured JPEG files into FileDropzone')

    const trackState = await page.evaluate(() => ({
      count: window.__cameraTest.tracks.length,
      allEnded: window.__cameraTest.tracks.every(t => t.readyState === 'ended'),
      stopCount: window.__cameraTest.stopCount
    }))
    assert.ok(trackState.count >= 1, 'should have created at least one media track')
    assert.equal(trackState.allEnded, true, 'all media tracks must be ended after finishing')
    assert.ok(trackState.stopCount >= 1, 'track.stop() must have been called')

    // Test permission denied fallback -> synchronous filechooser trigger
    await page.evaluate(() => { window.__cameraTest.mode = 'deny' })
    await shootBtn.click()
    await camDialog.waitFor({ state: 'visible' })
    await camDialog.getByText(/未获得摄像头使用权限/).waitFor()

    const [picker] = await Promise.all([
      page.waitForEvent('filechooser'),
      camDialog.getByRole('button', { name: '改用系统相机拍照', exact: true }).click()
    ])
    assert.equal(await picker.element().getAttribute('capture'), 'environment')
    await camDialog.waitFor({ state: 'detached' })

    assert.deepEqual(errors, [], `unexpected pageerrors: ${errors.join('; ')}`)
    console.log('Camera capture burst and fallback browser test passed')
  } finally {
    await browser.close()
  }
}

run().catch(err => {
  console.error(err)
  process.exitCode = 1
})
