import {api} from './api'

export function pageSource(entity,label,params={},allowed=()=>true){
 const path='/business/'+entity
 const asOption=row=>({id:entity==='contracts'||entity==='employees'&&params.type==='engineer'?String(row.id):row.id,name:label(row),row})
 async function lookup(id,validate=allowed){
  if(!/^[1-9][0-9]{0,18}$/.test(String(id)))return null
  try{
   const row=await api(path+'/'+encodeURIComponent(id))
   return String(row.id)===String(id)&&validate(row)?asOption(row):null
  }catch(e){if(e.status===404)return null;throw e}
 }
 return {
  lookup:id=>lookup(id,()=>true),
  async search(q,page){
   const term=q.trim()
   if(/^#[0-9]+$/.test(term)){
    if(!/^#[1-9][0-9]{0,18}$/.test(term)||BigInt(term.slice(1))>9223372036854775807n)return {items:[],more:false}
    const item=await lookup(term.slice(1))
    return {items:item?[item]:[],more:false}
   }
   const p=new URLSearchParams({...params,q:term,page,pageSize:50})
   const result=await api(path+'/page?'+p)
   if(!Array.isArray(result.items)||!Number.isSafeInteger(result.total)||result.pageSize!==50)throw new Error('候选分页响应无效')
   return {items:result.items.filter(allowed).map(asOption),more:result.page*result.pageSize<result.total}
  }
 }
}
const id=row=>' #'+row.id
const customerName=r=>r.name+(r.credit_code?' · '+r.credit_code:'')+id(r)
const employeeName=r=>r.full_name+(r.certificate_no?' · '+r.certificate_no:'')+id(r)
export const customerCandidates=pageSource('customers',customerName)
export const activeCustomerCandidates=pageSource('customers',customerName,{status:'active'},r=>r.status==='active')
export const partnerCandidates=pageSource('partners',r=>r.name+(r.region?' · '+r.region:'')+id(r))
export const employeeCandidates=pageSource('employees',employeeName)
export const activeEngineerCandidates=pageSource('employees',employeeName,{type:'engineer'},r=>r.employee_type==='engineer'&&r.status==='active')
export const activeEmployeeCandidates=pageSource('employees',employeeName,{},r=>r.status==='active')

export function contractMatchesServices(row,serviceTypes,customerId){
 const requested=Array.isArray(serviceTypes)?serviceTypes:[serviceTypes].filter(Boolean)
 const listed=Array.isArray(row.serviceTypes)?row.serviceTypes:String(row.service_types||'').split(',').filter(Boolean)
 const types=listed.length?listed:[row.service_type].filter(t=>t&&t!=='comprehensive')
 return requested.every(t=>types.includes(t))&&(!customerId||row.customer_id==null||String(row.customer_id)===String(customerId))&&!row.cancelled_at&&(!row.blank_batch||row.blank_returned_at)
}
export function contractCandidates(serviceTypes,customerId){
 // Page through all keyword matches: an older single-service contract may
 // lack service relation rows, while a composite contract must cover every type.
 return pageSource('contracts',r=>r.contract_no+' · '+r.title+id(r),{},r=>contractMatchesServices(r,serviceTypes,customerId))
}
