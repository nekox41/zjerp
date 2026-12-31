import test from 'node:test'
import assert from 'node:assert/strict'
import {similarProjects} from '../src/next/project-match.mjs'

const matches=(...args)=>similarProjects(...args).map(({matchScore,...project})=>project)
const type='fire_inspection'
const project=(name,service_type=type)=>({name,service_type})
test('合同和报告名称双向匹配并忽略全角、空格及服务后缀',()=>{
  const a=project('中心广场 A座')
  const b=project('中心广场Ａ座消防设施检测技术服务合同（检测）')
  assert.deepEqual(matches(a.name,[b],type),[b])
  assert.deepEqual(matches(b.name,[a],type),[a])
})
test('部分名称和中间增字也能匹配，完整名称优先',()=>{
  const a=project('南湖花园一期')
  const b=project('南湖国际花园一期')
  assert.deepEqual(matches(a.name,[b,a],type),[a,b])
  assert.deepEqual(matches('南湖',[b],type),[b])
})
test('排除其他服务类型、纯业务词和无关项目',()=>{
  const rows=[project('北苑消防检测'),project('南湖','fire_evaluation')]
  for(const name of ['','消防检测合同','南湖消防检测'])assert.deepEqual(matches(name,rows,type),[])
})
test('年份、公司后缀、中文期次与楼栋写法',()=>{
  const rows=[project('2025年度南湖有限公司第一期2#楼消防检测合同')]
  assert.equal(similarProjects('南湖1期2栋',rows,type)[0].matchScore,100)
})
test('错字、简称、词序互换',()=>{
  for(const [a,b] of [['金悦城','金越城'],['南湖小学','南湖新区实验小学'],['东区南湖广场','南湖广场东区']])
    assert.equal(matches(a,[project(b)],type).length,1)
})
test('不同楼栋降权但保留提示',()=>{
  const rows=[project('南湖花园3号楼'),project('南湖花园2号楼')]
  const result=similarProjects('南湖花园二栋',rows,type)
  assert.deepEqual(result.map(m=>m.matchScore),[100,54])
})

test('维保和维护保养后缀等价，纯业务词不触发防重',()=>{
  const rows=[project('南湖广场消防设施维护保养合同','maintenance')]
  assert.equal(similarProjects('南湖广场维保',rows,'maintenance')[0].matchScore,100)
  assert.deepEqual(matches('维保维护保养',rows,'maintenance'),[])
})
