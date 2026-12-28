import test from 'node:test'
import assert from 'node:assert/strict'
import { File } from 'node:buffer'
import {copyDraft,equalDraft,activeFormStatus,registerFormGuard} from '../src/next/form-draft.mjs'
test('field and attachment snapshots detect true changes, not step transitions or reverts',()=>{
 const f=new File(['a'],'file.pdf'),state=[{name:'',links:{},custom:[{id:1}]},['inspection'],[f]]
 const baseline=copyDraft(state)
 assert.ok(equalDraft(baseline,state))
 state[0].links.a=1;assert.equal(equalDraft(baseline,state),false);delete state[0].links.a
 state[0].custom[0].id=2;assert.equal(equalDraft(baseline,state),false);state[0].custom[0].id=1
 state[2][0]=new File(['b'],'file.pdf');assert.equal(equalDraft(baseline,state),false);state[2][0]=f
 assert.ok(equalDraft(baseline,state));assert.equal(baseline[2][0],f)
})
test('parent routers receive flags only for open registered dialogs',()=>{
 const child=registerFormGuard(()=>({dirty:false,busy:true}))
 const parent=registerFormGuard(()=>({dirty:true,busy:false}))
 assert.deepEqual(activeFormStatus(),{dirty:true,busy:true})
 child();assert.deepEqual(activeFormStatus(),{dirty:true,busy:false})
 parent();assert.deepEqual(activeFormStatus(),{dirty:false,busy:false})
})
