import test from 'node:test'
import assert from 'node:assert/strict'
import {unzipSync,strFromU8} from 'fflate'
import {draft,word,uppercase} from '../src/next/maintenanceWord.js'

test('人民币大写覆盖万元、跨组零和角分',()=>{
 for(const [n,label] of [[10000,'壹万元整'],[20000,'贰万元整'],[100010001.05,'壹亿零壹万零壹元零伍分'],[123.45,'壹佰贰拾叁元肆角伍分']]){
  assert.equal(uppercase(n),label)
 }
})

test('草稿使用当前项目数据，并在 Word 中转义特殊字符',()=>{
 const text=draft({no:'TEST',project:'A&B',client:'甲<一>',company:'乙',amount:10000,limit:200,cap:5,hours:6,
  signed:'',place:'',code:'',address:'',legal:'',contact:'',phone:'',info:'',office:'',director:'',tech:'',manager:'',tel:'',officeInfo:''})
 assert.equal(text.match(/200元/g).length,2)
 assert.equal(text.match(/^第.+?条/gm).length,14)
 assert.doesNotMatch(text,/undefined|获嘉|漫心|免费充装|\{\w+\}/)
 const doc=strFromU8(unzipSync(word(text))['word/document.xml'])
 assert.match(doc,/A&amp;B/)
 assert.match(doc,/甲&lt;一&gt;/)
 assert.match(doc,/10000.00元　大写：壹万元整/)
})
