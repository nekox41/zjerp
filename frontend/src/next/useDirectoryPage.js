import {onBeforeUnmount,ref} from 'vue'
import {api} from './api'

// The numbered directory and the capped array picker are intentionally different API contracts.
export function useDirectoryPage(path,getQuery) {
 const rows=ref([]), total=ref(0), page=ref(1), pageSize=ref(20), loading=ref(false)
 const listError=ref(''),filtered=ref(false),hasLoaded=ref(false)
 let generation=0, applied=null
 async function request(query,number){
  const mine=++generation
  applied=new URLSearchParams(query)
  filtered.value=[...applied].some(([k,v])=>v&&k!=='excludeServiceType')
  loading.value=true;listError.value='';rows.value=[];total.value=0;page.value=number
  const params=new URLSearchParams(applied)
  params.set('page',number);params.set('pageSize',pageSize.value)
  try{
   const result=await api(path+'/page?'+params)
   if(mine!==generation)return
   if(!Array.isArray(result?.items)||!Number.isSafeInteger(result.total)||result.total<0||
      !Number.isSafeInteger(result.page)||result.page<1||result.pageSize!==pageSize.value)throw new Error('服务器返回的分页数据无效')
   rows.value=result.items;total.value=result.total;page.value=result.page;hasLoaded.value=true
  }catch(e){if(mine===generation)listError.value=e.message||'请求失败'}
  finally{if(mine===generation)loading.value=false}
 }
 function load(reset=false){
  const query=new URLSearchParams(getQuery()),changed=applied?.toString()!==query.toString()
  return request(query,reset===true||changed?1:page.value)
 }
 function turn(next){if(next!==page.value)return request(applied??getQuery(),next)}
 function resize(size){if(size!==pageSize.value){pageSize.value=size;return request(applied??getQuery(),1)}}
 function retry(){return request(applied??getQuery(),page.value)}
 onBeforeUnmount(()=>{generation++})
 return {rows,total,page,pageSize,loading,listError,filtered,hasLoaded,load,turn,resize,retry}
}
