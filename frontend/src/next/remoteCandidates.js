import {api} from './api'

export function pageSource(entity,label,params={},allowed=()=>true){
 const path='/business/'+entity
 const asOption=row=>({id:entity==='employees'&&params.type==='engineer'?String(row.id):row.id,name:label(row),row})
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

export function contractCandidates(serviceType,customerId){
 const valid=r=>{
  const types=Array.isArray(r.serviceTypes)?r.serviceTypes:String(r.service_types||r.service_type||'').split(',')
  return (!serviceType||types.includes(serviceType))&&(!customerId||r.customer_id==null||String(r.customer_id)===String(customerId))
 }
 return pageSource('contracts',r=>r.contract_no+' · '+r.title+id(r),{serviceType},valid)
}
