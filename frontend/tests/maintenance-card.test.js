import test from 'node:test'
import assert from 'node:assert/strict'
import { splitJob } from '../src/next/split-job.js'
import { currentCard, validPhone, printedPhone } from '../src/next/maintenance-card.js'

test('current project dates and latest archive take precedence over historical mail', () => {
  const project = {planned_start:'2026-01-01',planned_end:'2026-12-31'}
  const card = {starts_on:project.planned_start,ends_on:project.planned_end,sent:false}
  assert.equal(currentCard([{...card,starts_on:'2025-01-01',sent:true},card,{...card,sent:true}],project),card)
  assert.equal(currentCard([card],{...project,planned_end:'2027-01-01'}),undefined)
})
test('telephone formats and printed prefix', () => {
  for (const v of ['13800000000','0371-12345678 转 12','(0371) 12345678-12','+86 13800000000','12345678 ext.12']) assert.ok(validPhone(v),v)
  for (const v of ['','abc','123','转12','0371-53392119/']) assert.ok(!validPhone(v),v)
  assert.equal(printedPhone('0371-53392119／13800000000'),'0371-53392119/13800000000')
  assert.equal(printedPhone('0371-53392119'),'0371-53392119')
})
test('late analysis, preview and download cannot replace a newer split or mode', async () => {
  const job = splitJob(), output = []
  let release
  const slow = new Promise(resolve => { release = resolve })
  const old = {jobId:'a',bwFileName:'a.pdf'}
  const pending = [job.snapshot(),job.snapshot(old,'bw'),job.snapshot(old,'color')].map(async request => {
    await slow
    if (request.current()) output.push(request.name)
  })
  job.invalidate()
  const result = {jobId:'b',colorFileName:'b.pdf'}
  const current = job.snapshot(result,'color')
  result.colorFileName = 'wrong.pdf'
  assert.equal(current.path,'/tools/pdf-color-split/b/color')
  if (current.current()) output.push(current.name)
  release()
  await Promise.all(pending)
  assert.deepEqual(output,['b.pdf'])
  job.invalidate()
  assert.equal(current.current(),false)
})
