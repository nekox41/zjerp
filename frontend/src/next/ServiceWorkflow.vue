<script setup>
import SearchSelect from './SearchSelect.vue'
import FormDialog from './FormDialog.vue'
import { computed, nextTick, onMounted, onBeforeUnmount, ref } from 'vue'
import {activeFormStatus,registerFormGuard} from './form-draft.mjs'
import { api, downloadFile } from './api'
import InspectionProfile from './InspectionProfile.vue'
import InspectionDocxWorkbench from './InspectionDocxWorkbench.vue'
import ReportReviewEvidence from './ReportReviewEvidence.vue'

const props = defineProps({ permissions: { type: Array, default: () => [] }, userId: { type: Number, default: 0 }, destination: {type:Object,default:null} })
const emit=defineEmits(['navigate'])
const can = p => props.permissions.includes(p)
const visibleTabs = computed(()=>[
  {id:'visits',name:'现场服务',permission:'service:visit:read'},
  {id:'issues',name:'问题清单',permission:'project:read'},
  {id:'photos',name:'照片批次',permission:'report:photo:read'},
  {id:'inspection',name:'检测资料档案',permission:'report:read'},
  {id:'reports',name:'报告与交付',permission:'report:read'}
].filter(x=>can(x.permission)))
const projects = ref([]), packages = ref([]), employees = ref([]), issues = ref([])
const visits = ref([]), batches = ref([]), reports = ref([]), deliveries = ref([])
const project = ref(null), workPackage = ref(null), batch = ref(null), report = ref(null)
const systems = ref([]), templateFile = ref(null), selectedBatches = ref([])
const library=ref([]),templateMode=ref('legacy'),baseTemplateId=ref(''),sectionIds=ref([]),addSectionId=ref(''),photoQuality=ref('print')
const baseOptions=computed(()=>library.value.filter(t=>t.template_kind==='base'))
const sectionOptions=computed(()=>library.value.filter(t=>t.template_kind==='system'))
const selectedBase=computed(()=>baseOptions.value.find(t=>t.id===baseTemplateId.value))
const selectedSections=computed(()=>sectionIds.value.map(id=>sectionOptions.value.find(t=>t.id===id)).filter(Boolean))
const modular=computed(()=>templateMode.value==='library')
const templateReady=computed(()=>modular.value?!!selectedBase.value&&sectionIds.value.length>0:!!templateFile.value)
const effectiveTemplateId=computed(()=>modular.value?Number(selectedBase.value?.file_id||0):Number(templateFile.value?.id||0))
function resetTemplateSelection(){templateFile.value=null;showBodyBinding.value=false;baseTemplateId.value='';sectionIds.value=[];addSectionId.value='';templateMode.value='legacy'}
function allowBodyReset(){return !reportRefreshBusy.value&&(!showBodyBinding.value||bodyWorkbench.value?.confirmDiscard()!==false)}
function switchTemplateMode(event){
 if(busy.value||!allowBodyReset()){event.target.value=templateMode.value;return}
 templateMode.value=event.target.value;showBodyBinding.value=false;selectedBatches.value=[]
}
function switchBaseTemplate(value){if(busy.value||value===baseTemplateId.value||!allowBodyReset())return;baseTemplateId.value=value;showBodyBinding.value=false}
function toggleBodyWorkbench(){if(busy.value||(showBodyBinding.value&&!allowBodyReset()))return;showBodyBinding.value=!showBodyBinding.value}

function addSection(){
 const chosen=sectionOptions.value.find(t=>t.id===addSectionId.value)
 if(!chosen)return
 if(selectedSections.value.some(t=>t.system_name===chosen.system_name)){error.value='同一消防系统只能选择一个模板版本';return}
 if(busy.value||!allowBodyReset())return
 sectionIds.value.push(chosen.id);addSectionId.value='';showBodyBinding.value=false
}
function moveSection(i,delta){
 const j=i+delta;if(j<0||j>=sectionIds.value.length)return
 if(busy.value||!allowBodyReset())return
 const ids=[...sectionIds.value];[ids[i],ids[j]]=[ids[j],ids[i]];sectionIds.value=ids;showBodyBinding.value=false
}
function removeSection(i){if(busy.value||!allowBodyReset())return;sectionIds.value.splice(i,1);showBodyBinding.value=false}
async function loadLibrary(){
 const ctx=contextSeq,request=reportRequest
 try{const result=await api('/inspection-templates');if(ctx!==contextSeq||request!==reportRequest)return false;library.value=result;return true}
 catch(e){if(ctx===contextSeq&&request===reportRequest)error.value=e.message;return false}
}
async function refreshTemplateLibrary(){
 if(busy.value||!allowBodyReset())return
 busy.value=true
 try{if(await loadLibrary())showBodyBinding.value=false}
 finally{busy.value=false}
}
const inspectionVersions=ref([]),inspectionVersion=ref(''),showBodyBinding=ref(false)
const bodyWorkbench=ref(null)
const selectedArtifact=ref(''),deliveryVersion=ref(''),historyVersion=ref(null)
const editableReport=computed(()=>!reportRefreshBusy.value&&!!report.value&&['draft','returned','withdrawn'].includes(report.value.status)&&can('report:write'))
function manifestFor(a){try{return typeof a?.generation_manifest==='string'?JSON.parse(a.generation_manifest):a?.generation_manifest||{}}catch{return {}}}
const reviewArtifact=computed(()=>(report.value?.artifacts||[]).find(a=>Number(a.id)===Number(report.value?.status==='draft'?selectedArtifact.value:report.value?.selectedArtifactId)))
const draftArtifacts=computed(()=>(report.value?.artifacts||[]).filter(a=>a.version_no===report.value?.current_version_no&&a.artifact_type==='docx'))
const issuedVersions=computed(()=>(report.value?.versions||[]).filter(v=>v.version_issued_at&&v.submitted_artifact_id))
function syncReportSelection(){
 const r=report.value;if(!r)return
 selectedArtifact.value=r.selectedArtifactId||draftArtifacts.value[0]?.id||''
 deliveryVersion.value=issuedVersions.value[0]?.version_no||''
 historyVersion.value=null
}
let snapshotRequest=0
async function viewVersion(no){
 const request=++snapshotRequest,current=report.value
 const isCurrent=()=>request===snapshotRequest&&current===report.value
 historyVersion.value=null
 try{
  const snapshot=await api('/business/reports/'+current.id+'/versions/'+no)
  if(isCurrent())historyVersion.value=snapshot
 }catch(e){if(isCurrent())error.value=e.message}
}
const loading = ref(false), busy = ref(false), error = ref(''), notice = ref('')
const tab = ref('visits')
const contextLoading=ref(false),contextReady=ref(false),contextError=ref(''),reportRefreshBusy=ref(false)
let refreshGeneration=0
let contextSeq=0
const stageSummaries=computed(()=>({
 visits:visits.value.length+' 次现场登记',
 issues:issues.value.filter(i=>!['closed','resolved'].includes(i.status)).length+' 项待处理',
 photos:batches.value.filter(b=>['collecting','submitted'].includes(b.status)).length+' 批待确认',
 inspection:inspectionVersions.value.length?'已有资料版本':'尚无保存版本',
 reports:reports.value.length+' 份报告'
}))
const suggestedStage=computed(()=>{
 const available=visibleTabs.value
 if(!visits.value.length&&available.some(t=>t.id==='visits'))return 'visits'
 if(issues.value.some(i=>!['closed','resolved'].includes(i.status))&&available.some(t=>t.id==='issues'))return 'issues'
 if(batches.value.some(b=>['collecting','submitted'].includes(b.status))&&available.some(t=>t.id==='photos'))return 'photos'
 if(!inspectionVersions.value.length&&available.some(t=>t.id==='inspection'))return 'inspection'
 return available.some(t=>t.id==='reports')?'reports':available[0]?.id
})
const suggestedLabel=computed(()=>visibleTabs.value.find(t=>t.id===suggestedStage.value)?.name||'')
const hasPhotoDraft=computed(()=>photoRows.value.some(dirty))
const docxSavedSnapshot=ref('')
function docxSnapshot(){return JSON.stringify([templateFile.value?.id||null,baseTemplateId.value,sectionIds.value,selectedBatches.value,templateMode.value,photoQuality.value,photoMode.value])}
const hasDocxDraft=computed(()=>!!report.value&&docxSavedSnapshot.value!==docxSnapshot())
const removeGuard=registerFormGuard(()=>({dirty:hasPhotoDraft.value||hasDocxDraft.value,busy:busy.value||loading.value||contextLoading.value||reportRefreshBusy.value}))
onBeforeUnmount(()=>{removeGuard();contextSeq++;reportRequest++;snapshotRequest++})
function allowReset(){
 const status=activeFormStatus()
 if(status.busy)return false
 return !status.dirty||window.confirm('当前工作有未保存内容，确定放弃并切换？')
}
async function chooseProject(id){
 if(project.value?.id===id||!allowReset())return
 await selectProject(id);if(project.value?.id===id&&packages.value.length===1)await selectPackage(packages.value[0].id)
}
function choosePackage(id){if(workPackage.value?.id!==id&&allowReset())void selectPackage(id)}
function chooseStage(id){
 if(id===tab.value||busy.value||contextLoading.value)return
 if(!allowReset())return
 if(tab.value==='photos'&&hasPhotoDraft.value)photoDrafts.value=Object.fromEntries(photoRows.value.map(p=>[p.id,draft(p)]))
 if(tab.value==='reports'&&hasDocxDraft.value){resetTemplateSelection();selectedBatches.value=[];docxSavedSnapshot.value=docxSnapshot()}
 tab.value=id
}
function leaveBatch(){if(allowReset())closeBatch()}
function leaveReport(){if(allowReset()){reportRequest++;report.value=null;inspectionVersion.value='';resetTemplateSelection();selectedBatches.value=[]}}
function refreshWorkspace(){if(allowReset())void load()}

const packageOpen=ref(false),packageForm=ref({packageNo:'',title:'',description:'',assigneeEmployeeId:'',plannedStart:'',plannedEnd:''})
function newPackage(){
 if(!allowReset())return
 packageForm.value={packageNo:(project.value?.project_no||'')+'-FW-'+String(packages.value.length+1).padStart(2,'0'),title:'现场技术服务',description:'',assigneeEmployeeId:'',plannedStart:'',plannedEnd:''}
 packageOpen.value=true
}
async function createPackage(){
 if(!project.value||busy.value)return
 const id=project.value.id;busy.value=true
 try{const f=packageForm.value;const row=await api('/business/projects/'+id+'/work-packages',{method:'POST',body:JSON.stringify({...f,assigneeEmployeeId:f.assigneeEmployeeId||null,plannedStart:f.plannedStart||null,plannedEnd:f.plannedEnd||null})});await selectProject(id);await selectPackage(row.id);packageOpen.value=false;notice.value='服务工作已建立'}catch(e){error.value=e.message}finally{busy.value=false}
}
const visitForm = ref({visitDate:new Date().toISOString().slice(0,10),visitType:'inspection',title:'现场检测',summary:'',resultSummary:'',staff:[]})
const severityLabels = { low:'低', medium:'中', high:'高', critical:'严重' }
const issueForm = ref({title:'',description:'',severity:'medium',ownerEmployeeId:'',dueOn:''})
const batchForm = ref({title:'现场照片',visitDate:new Date().toISOString().slice(0,10),visitId:''})
const reportForm = ref({reportNo:'',title:'',reportType:'inspection',summary:'',scope:'',methods:'',findings:'',conclusion:''})
const deliveryForm = ref({deliveryMethod:'courier',recipientName:'',recipientPhone:'',recipientOrganization:'',recipientAddress:'',courierName:'',trackingNo:'',notes:''})
const previewUrls = ref({}),originalPreview=ref(''),originalLoading=ref(false)
const lightbox=ref(null),originalError=ref('')
let originalGeneration=0
function closeOriginal(){lightbox.value?.close();originalError.value='';originalGeneration++;focusedPhoto.value=null;originalLoading.value=false;if(originalPreview.value)URL.revokeObjectURL(originalPreview.value);originalPreview.value=''}
async function focusPhoto(p){
 closeOriginal();focusedPhoto.value=p;const gen=++originalGeneration;originalLoading.value=true
 await nextTick()
 if(gen!==originalGeneration||!lightbox.value)return
 lightbox.value.showModal()
 try{
  const token=sessionStorage.getItem('erp-next-token')
  const response=await fetch((import.meta.env.VITE_NEXT_API_BASE||'/next-api')+'/files/'+p.file_id+'/download',{headers:token?{Authorization:'Bearer '+token}:{}})
  if(!response.ok)throw Error('原图加载失败')
  const blob=await response.blob();if(gen===originalGeneration)originalPreview.value=URL.createObjectURL(blob)
 }catch(e){if(gen===originalGeneration)originalError.value=e.message}finally{if(gen===originalGeneration)originalLoading.value=false}
}
const photoView=ref('cards'),photoMode=ref('append')
const photoDrafts = ref({})
const photoFilter=ref('all'),photoSelection=ref([]),bulkSystem=ref(''),bulkConfirm=ref(false),focusedPhoto=ref(null)
const photoEditable=computed(()=>batch.value?.status==='collecting'&&can('report:photo:write'))
const photoRows=computed(()=>batch.value?.photos||[])
const photoGroups=computed(()=>[
  {key:'all',name:'全部',count:photoRows.value.length},
  {key:'unclassified',name:'未分类',count:photoRows.value.filter(p=>!p.system_code).length},
  {key:'pending',name:'待确认',count:photoRows.value.filter(p=>p.confirmation_status!=='confirmed').length},
  ...systems.value.map(s=>({key:s,name:s,count:photoRows.value.filter(p=>p.system_code===s).length})).filter(g=>g.count)
])
const visiblePhotos=computed(()=>photoRows.value.filter(p=>photoFilter.value==='all'||(photoFilter.value==='unclassified'?!p.system_code:photoFilter.value==='pending'?p.confirmation_status!=='confirmed':p.system_code===photoFilter.value)))
function selectFilter(key){photoFilter.value=key;photoSelection.value=[];bulkConfirm.value=false}
function selectVisible(){photoSelection.value=visiblePhotos.value.map(p=>p.id);bulkConfirm.value=false}
function resetPhotoSelection(){photoSelection.value=[];bulkSystem.value='';bulkConfirm.value=false;closeOriginal()}
function draft(p){return {systemCode:p.system_code||'',takenOn:p.taken_on||'',caption:p.caption||'',confirmed:p.confirmation_status==='confirmed',sortOrder:p.sort_order}}
function dirty(p){return JSON.stringify(photoDrafts.value[p.id])!==JSON.stringify(draft(p))}
async function applyClassification(){
  if(busy.value||!photoEditable.value||!photoSelection.value.length)return
  const ids=[...photoSelection.value],id=batch.value.id
  if(photoRows.value.some(p=>ids.includes(p.id)&&dirty(p))&&!confirm('所选照片有未保存的单张编辑。批量操作将以已保存记录为准，继续？'))return
  if(bulkConfirm.value&&!confirm('确认已人工核对所选全部照片的系统与已保存日期？'))return
  busy.value=true;error.value=''
  try{
    const result=await api('/service-workflow/photo-batches/'+id+'/classification',{method:'PUT',body:JSON.stringify({photoIds:ids,systemCode:bulkSystem.value||null,confirmed:bulkConfirm.value})})
    if(batch.value?.id!==id)return
    batch.value=result
    for(const p of result.photos)if(ids.includes(p.id))photoDrafts.value[p.id]=draft(p)
    resetPhotoSelection();notice.value='已保存 '+ids.length+' 张照片的分类'
  }catch(e){error.value=e.message}finally{busy.value=false}
}
let previewGeneration=0
function releasePreviews(){previewGeneration++;Object.values(previewUrls.value).forEach(URL.revokeObjectURL);previewUrls.value={};closeOriginal()}
function closeBatch(){releasePreviews();batch.value=null;photoDrafts.value={};selectFilter('all');resetPhotoSelection()}
const batchReviewReason = ref('')
const visitIssueSelection = ref({})

async function load() {
  loading.value=true; error.value=''
  try {
    const [p,e,s] = await Promise.all([
      api('/service-workflow/projects'),
      can('employee:read')?api('/business/employees'):Promise.resolve([]),
      can('report:photo:read')?api('/service-workflow/photo-systems'):Promise.resolve([])
    ])
    projects.value=p; employees.value=e; systems.value=s
    if(!visibleTabs.value.some(t=>t.id===tab.value))tab.value=visibleTabs.value[0]?.id||''
    if(project.value){const packageId=workPackage.value?.id;await selectProject(project.value.id);if(packageId&&packages.value.some(p=>p.id===packageId))await selectPackage(packageId)}
  } catch(e){error.value=e.message} finally{loading.value=false}
}
async function selectProject(id) {
  const seq=++contextSeq;contextReady.value=false;contextLoading.value=true;contextError.value=''
  error.value=''; project.value=projects.value.find(x=>x.id===id)||null
  packageOpen.value=false;workPackage.value=null; closeBatch(); reportRequest++;report.value=null
  packages.value=[];visits.value=[];batches.value=[];reports.value=[];issues.value=[];deliveries.value=[];selectedBatches.value=[];templateFile.value=null
  if(!project.value){contextLoading.value=false;return}
  try { const rows=await api('/service-workflow/projects/'+id+'/work-packages');if(seq===contextSeq&&project.value?.id===id)packages.value=rows }
  catch(e){if(seq===contextSeq)contextError.value=e.message}
  finally{if(seq===contextSeq)contextLoading.value=false}
}
async function selectPackage(id) {
  const seq=++contextSeq;contextReady.value=false;contextLoading.value=true;contextError.value=''
  workPackage.value=packages.value.find(x=>x.id===id)||null
  closeBatch(); reportRequest++;report.value=null; selectedBatches.value=[];templateFile.value=null;showBodyBinding.value=false;inspectionVersions.value=[];inspectionVersion.value='';visits.value=[];batches.value=[];reports.value=[];issues.value=[];deliveries.value=[]
  if(!workPackage.value){contextLoading.value=false;return}
  try {
    const [v,b,r,i]=await Promise.all([
      can('service:visit:read')?api('/service-workflow/work-packages/'+id+'/visits'):Promise.resolve([]),
      can('report:photo:read')?api('/service-workflow/work-packages/'+id+'/photo-batches'):Promise.resolve([]),
      can('report:read')?api('/business/work-packages/'+id+'/reports'):Promise.resolve([]),
      can('project:read')?api('/business/projects/'+project.value.id+'/issues'):Promise.resolve([])
    ])
    if(seq!==contextSeq||workPackage.value?.id!==id)return
    visits.value=v; batches.value=b; reports.value=r; issues.value=i
    if(can('report:read')){const versions=await api('/service-workflow/work-packages/'+id+'/inspection-profile/versions');if(seq===contextSeq&&workPackage.value?.id===id)inspectionVersions.value=versions}
    if(seq===contextSeq)contextReady.value=true
  } catch(e){if(seq===contextSeq)contextError.value=e.message}
  finally{if(seq===contextSeq)contextLoading.value=false}
}
async function createVisit() {
  busy.value=true;error.value='';try{
    await api('/service-workflow/work-packages/'+workPackage.value.id+'/visits',{method:'POST',body:JSON.stringify(visitForm.value)})
    visitForm.value={...visitForm.value,title:'补充现场服务',summary:'',resultSummary:'',staff:[]}
    await selectPackage(workPackage.value.id);notice.value='现场服务记录已保存'
  }catch(e){error.value=e.message}finally{busy.value=false}
}
async function createIssue() {
  busy.value=true;error.value='';try{
    const b={...issueForm.value};if(!b.ownerEmployeeId)b.ownerEmployeeId=null;if(!b.dueOn)b.dueOn=null
    await api('/business/projects/'+project.value.id+'/issues',{method:'POST',body:JSON.stringify(b)})
    issueForm.value={title:'',description:'',severity:'medium',ownerEmployeeId:'',dueOn:''}
    issues.value=await api('/business/projects/'+project.value.id+'/issues');notice.value='问题清单已登记'
  }catch(e){error.value=e.message}finally{busy.value=false}
}
async function linkIssueToVisit(visit) {
  const issueId=Number(visitIssueSelection.value[visit.id])
  if(!issueId)return
  try{
    await api('/service-workflow/visits/'+visit.id+'/issues',{method:'POST',body:JSON.stringify({issueId,relationType:'reviewed'})})
    visitIssueSelection.value[visit.id]=''
    await selectPackage(workPackage.value.id)
    notice.value='问题已关联到本次现场服务'
  }catch(e){error.value=e.message}
}
async function changeIssue(issue,status) {
  const resolution=status==='resolved'||status==='closed'?prompt('填写整改/复核结果：'):null
  if((status==='resolved'||status==='closed')&&!resolution)return
  try { await api('/business/issues/'+issue.id,{method:'PUT',body:JSON.stringify({status,resolution})});issues.value=await api('/business/projects/'+project.value.id+'/issues') }
  catch(e){error.value=e.message}
}
async function createBatch() {
  busy.value=true;error.value='';try{
    const b=await api('/service-workflow/work-packages/'+workPackage.value.id+'/photo-batches',{method:'POST',body:JSON.stringify({...batchForm.value,visitId:batchForm.value.visitId||null})})
    await selectPackage(workPackage.value.id);await openBatch(b.id);notice.value='照片批次已创建'
  }catch(e){error.value=e.message}finally{busy.value=false}
}
async function openBatch(id,changedIds=null) {
  if(batch.value?.id!==id)closeBatch()
  const generation=++previewGeneration
  try {
    const result=await api('/service-workflow/photo-batches/'+id)
    if(generation!==previewGeneration)return
    const oldRows=new Map((batch.value?.photos||[]).map(p=>[p.id,p]))
    const oldDrafts=photoDrafts.value
    batch.value=result
    photoDrafts.value=Object.fromEntries(result.photos.map(p=>[p.id,changedIds&&!changedIds.includes(p.id)&&oldRows.has(p.id)&&JSON.stringify(oldDrafts[p.id])!==JSON.stringify(draft(oldRows.get(p.id)))?oldDrafts[p.id]:draft(p)]))
    photoSelection.value=photoSelection.value.filter(id=>result.photos.some(p=>p.id===id))
    if(can('file:read')){
      const pending=result.photos.filter(p=>!previewUrls.value[p.file_id])
      // Four concurrent downloads, independent failure, stop when changing batches.
      await Promise.all(Array.from({length:Math.min(4,pending.length)},async ()=>{
        while(pending.length&&generation===previewGeneration){
          const p=pending.shift()
          try{await loadPreview(p.file_id,generation)}catch(e){if(generation===previewGeneration)error.value='部分照片预览加载失败，可刷新重试'}
        }
      }))
    }
  }catch(e){if(generation===previewGeneration)error.value=e.message}
}
async function loadPreview(fileId,generation=previewGeneration) {
  const token=sessionStorage.getItem('erp-next-token')
  const response=await fetch((import.meta.env.VITE_NEXT_API_BASE||'/next-api')+'/files/'+fileId+'/thumbnail',{headers:token?{Authorization:'Bearer '+token}:{}})
  if(!response.ok)throw new Error('照片预览加载失败')
  const blob=await response.blob()
  if(generation===previewGeneration&&!previewUrls.value[fileId])previewUrls.value[fileId]=URL.createObjectURL(blob)
}
async function importPhotos(event) {
  const files=Array.from(event.target.files||[]);event.target.value=''
  if(!photoEditable.value||busy.value)return
  if(hasPhotoDraft.value&&!window.confirm('导入会重新加载照片列表，确定放弃未保存的单张修改？'))return
  busy.value=true;error.value='';let added=0
  try{
    for(const file of files){
      if(!['image/jpeg','image/png'].includes(file.type)){continue}
      const form=new FormData();form.append('file',file)
      const uploaded=await api('/files',{method:'POST',body:form})
      await api('/service-workflow/photo-batches/'+batch.value.id+'/photos',{method:'POST',body:JSON.stringify({fileId:uploaded.id,takenOn:batch.value.visit_date})})
      added++
    }
    const batchId=batch.value.id;await selectPackage(workPackage.value.id);await openBatch(batchId)
    notice.value='已导入 '+added+' 张照片；可多选批量分类，日期需人工核对'
  }catch(e){error.value=e.message}finally{busy.value=false}
}
async function savePhoto(photo) {
  if(busy.value)return
  const d=photoDrafts.value[photo.id];busy.value=true
  try{
    await api('/service-workflow/photos/'+photo.id,{method:'PUT',body:JSON.stringify({...d,confirmed:d.confirmed})})
    await openBatch(batch.value.id,[photo.id]);notice.value='照片信息已保存'
  }catch(e){error.value=e.message}finally{busy.value=false}
}
async function movePhoto(photo,delta) {
  const ordered=[...batch.value.photos].sort((a,b)=>a.sort_order-b.sort_order)
  const index=ordered.findIndex(x=>x.id===photo.id),target=index+delta
  if(target<0||target>=ordered.length)return
  const other=ordered[target]
  const a=photoDrafts.value[photo.id],b=photoDrafts.value[other.id]
  const current=a.sortOrder;a.sortOrder=b.sortOrder;b.sortOrder=current
  try {
    await Promise.all([
      api('/service-workflow/photos/'+photo.id,{method:'PUT',body:JSON.stringify({...a,confirmed:a.confirmed})}),
      api('/service-workflow/photos/'+other.id,{method:'PUT',body:JSON.stringify({...b,confirmed:b.confirmed})})
    ])
    await openBatch(batch.value.id,[photo.id,other.id])
  } catch(e){error.value=e.message}
}
async function removePhoto(photo) {
  if(!confirm('确定从当前批次移除这张照片？'))return
  try{await api('/service-workflow/photos/'+photo.id,{method:'DELETE'});await openBatch(batch.value.id,[photo.id])}catch(e){error.value=e.message}
}
async function submitBatch() {
  try{const batchId=batch.value.id;await api('/service-workflow/photo-batches/'+batchId+'/submit',{method:'POST'});await selectPackage(workPackage.value.id);await openBatch(batchId);notice.value='照片批次已提交内部审核'}catch(e){error.value=e.message}
}
async function returnBatch(){
 const reason=prompt('请填写退回原因：');if(!reason?.trim()||busy.value)return
 const id=batch.value.id;busy.value=true
 try{await api('/service-workflow/photo-batches/'+id+'/return',{method:'POST',body:JSON.stringify({reason})});await selectPackage(workPackage.value.id);await openBatch(id);notice.value='照片批次已退回整理'}catch(e){error.value=e.message}finally{busy.value=false}
}
async function reviewBatch() {
  try{const batchId=batch.value.id;await api('/service-workflow/photo-batches/'+batchId+'/review',{method:'POST'});await selectPackage(workPackage.value.id);await openBatch(batchId);notice.value='照片批次审核通过'}catch(e){error.value=e.message}
}
async function createReport() {
  busy.value=true;error.value='';try{
    const f=reportForm.value
    const r=await api('/business/work-packages/'+workPackage.value.id+'/reports',{method:'POST',body:JSON.stringify({reportNo:f.reportNo,title:f.title,reportType:f.reportType,...(f.reportType==='inspection'&&inspectionVersion.value?{inspectionProfileVersionNo:Number(inspectionVersion.value)}:{}),content:{summary:f.summary,scope:f.scope,methods:f.methods,findings:f.findings,conclusion:f.conclusion}})})
    reportForm.value={reportNo:'',title:'',reportType:'inspection',summary:'',scope:'',methods:'',findings:'',conclusion:''}
    await selectPackage(workPackage.value.id);await openReport(r.id);notice.value='报告草稿已创建'
  }catch(e){error.value=e.message}finally{busy.value=false}
}
let reportRequest=0
async function openReport(id) {
  const generation=++reportRequest,packageId=workPackage.value?.id
  if(report.value?.id!==id){resetTemplateSelection();selectedBatches.value=[];docxSavedSnapshot.value=docxSnapshot();if(can('report:read'))await loadLibrary()}
  if(generation!==reportRequest)return
  try{const next=await api('/business/reports/'+id);if(generation!==reportRequest||workPackage.value?.id!==packageId)return;report.value=next;const x=report.value.content||{};inspectionVersion.value=x.inspectionProfile?.versionNo||'';reportForm.value={reportNo:report.value.report_no,title:report.value.title,reportType:report.value.report_type,summary:x.summary||'',scope:x.scope||'',methods:x.methods||'',findings:x.findings||'',conclusion:x.conclusion||''};syncReportSelection();const rows=can('delivery:read')?await api('/service-workflow/reports/'+id+'/deliveries'):[];if(generation===reportRequest&&report.value?.id===id)deliveries.value=rows}
  catch(e){if(generation===reportRequest)error.value=e.message}
}
async function saveReport() {
  if(!report.value||!allowBodyReset())return false;busy.value=true
  try{const f=reportForm.value;report.value=await api('/business/reports/'+report.value.id,{method:'PUT',body:JSON.stringify({expectedVersionNo:report.value.current_version_no,title:f.title,...(report.value.report_type==='inspection'?{inspectionProfileVersionNo:inspectionVersion.value?Number(inspectionVersion.value):null}:{}),content:{summary:f.summary,scope:f.scope,methods:f.methods,findings:f.findings,conclusion:f.conclusion}})});await openReport(report.value.id);notice.value='报告内容已保存为新版本'}
  catch(e){error.value=e.message}finally{busy.value=false}
}
async function reportAction(action) {
  if(!report.value)return
  if(busy.value||!allowBodyReset())return
  const body={expectedVersionNo:report.value.current_version_no}
  if(['return','withdraw'].includes(action)){body.reason=prompt('请填写原因：')||'';if(!body.reason)return}
  if(action==='submit'){
    if(selectedArtifact.value)body.artifactId=Number(selectedArtifact.value)
    if(!confirm('确认送审当前已保存版本及所选文件？未保存的正文修改不会提交。'))return
  }
  if(action==='submit'&&manifestFor(reviewArtifact.value).tocPending){error.value='请下载 Word、更新整个目录并保存，再关联本文件上传最终版。';return}
  if(['submit','approve'].includes(action)&&manifestFor(reviewArtifact.value).layout==='modular-photo-pages-v1'){
    if(!confirm('确认已在 Word 核对当前文件目录、页码、分页及照片清晰度？如需修改，应重新登记文件。'))return
    body.layoutReviewed=true
  }
  if(action==='issue'&&!confirm('确认签发已审核的版本及对应文件？'))return
  busy.value=true
  try{const reportId=report.value.id;await api('/business/reports/'+reportId+'/'+action,{method:'POST',body:JSON.stringify(body)});await selectPackage(workPackage.value.id);await openReport(reportId);notice.value='报告状态已更新'}
  catch(e){error.value=e.message}finally{busy.value=false}
}
async function registerEditedDocx(event){
 const file=event.target.files?.[0];event.target.value=''
 if(!file||activeFormStatus().busy||!report.value)return
 if(!confirm('确认该 Word 文件已经人工核对正文、照片、结论及旧资料，并对应当前报告版本？'))return
 const id=report.value.id,version=report.value.current_version_no
 const source=reviewArtifact.value,manifest=manifestFor(source)
 const linked=source&&confirm('此文件是否基于当前选中的 DOCX 修改？确认将保留来源文件关联；取消则登记为独立人工文件。')
 const tocUpdated=!!(linked&&manifest.tocPending&&confirm('已在 Word 中更新整个目录、检查页码并保存？'))
 if(linked&&manifest.tocPending&&!tocUpdated)return
 const sourceEvidenceConfirmed=!!(linked&&manifest.photos?.length&&confirm('最终 Word 中仍使用来源文件的同一组照片？确认后保留来源照片清单；取消则不继承。'))
 busy.value=true
 try{
  const form=new FormData();form.append('file',file)
  const uploaded=await api('/files',{method:'POST',body:form})
  const result=await api('/service-workflow/reports/'+id+'/register-docx',{method:'POST',body:JSON.stringify({fileId:uploaded.id,expectedVersionNo:version,manualReviewed:true,...(linked?{sourceArtifactId:source.id,tocUpdated,sourceEvidenceConfirmed}:{})})})
  if(report.value?.id===id){await openReport(id);selectedArtifact.value=result.artifactId;notice.value='人工编辑 DOCX 已登记为本版本候选文件'}
 }catch(e){error.value=e.message}finally{busy.value=false}
}
async function chooseTemplate(event) {
  const file=event.target.files?.[0];event.target.value=''
  if(!file||busy.value||!report.value||!allowBodyReset())return
  const ctx=contextSeq,request=reportRequest,id=report.value.id,version=report.value.current_version_no,mode=templateMode.value
  const current=()=>ctx===contextSeq&&request===reportRequest&&report.value?.id===id&&report.value?.current_version_no===version&&templateMode.value===mode
  busy.value=true;error.value=''
  try{const form=new FormData();form.append('file',file);const uploaded=await api('/files',{method:'POST',body:form});if(!current())return;templateFile.value=uploaded;showBodyBinding.value=false;notice.value='报告模板已上传'}
  catch(e){if(current())error.value=e.message}finally{busy.value=false}
}
async function refreshGenerated(result){
  if(report.value?.id!==result.reportId)return
  const generation=++refreshGeneration,ctx=contextSeq,request=reportRequest,packageId=workPackage.value?.id
  const isCurrent=()=>generation===refreshGeneration&&ctx===contextSeq&&request===reportRequest&&workPackage.value?.id===packageId&&report.value?.id===result.reportId
  reportRefreshBusy.value=true
  try{
    const next=await api('/business/reports/'+result.reportId)
    if(!isCurrent()||next.id!==result.reportId)return
    const nextBatches=can('report:photo:read')?await api('/service-workflow/work-packages/'+packageId+'/photo-batches'):[]
    if(!isCurrent())return
    report.value=next;syncReportSelection();batches.value=nextBatches;selectedBatches.value=[];docxSavedSnapshot.value=docxSnapshot()
    notice.value='DOCX 草稿已归档'+(result.fileBytes?' · '+(result.fileBytes/1024/1024).toFixed(2)+' MB · '+result.lowDpiCount+' 张低于200 DPI（请核对原图）':'')
  }catch(e){if(isCurrent())error.value='草稿已生成，但刷新失败，请重试读取报告。'+e.message}
  finally{if(generation===refreshGeneration)reportRefreshBusy.value=false}
}
async function generateDocx() {
  if(busy.value||!allowBodyReset())return
  if(!report.value||!templateFile.value||!selectedBatches.value.length){error.value='请先选择 DOCX 模板和已审核照片批次';return}
  busy.value=true
  try{
    const result=await api('/service-workflow/reports/'+report.value.id+'/generate-docx',{method:'POST',body:JSON.stringify({templateFileId:templateFile.value.id,expectedVersionNo:report.value.current_version_no,batchIds:selectedBatches.value,photoMode:photoMode.value,photoQuality:photoQuality.value})})
    await refreshGenerated(result);if(can('file:read'))await downloadFile(result.fileId,result.filename);notice.value='DOCX 已生成并归档到报告版本 '+result.versionNo
  }catch(e){error.value=e.message}finally{busy.value=false}
}
async function createDelivery() {
  if(!report.value)return
  try{await api('/service-workflow/reports/'+report.value.id+'/deliveries',{method:'POST',body:JSON.stringify({versionNo:Number(deliveryVersion.value),...deliveryForm.value})});deliveries.value=await api('/service-workflow/reports/'+report.value.id+'/deliveries');notice.value='报告交付登记已创建'}
  catch(e){error.value=e.message}
}
async function updateDelivery(delivery,status) {
  const trackingNo= status==='dispatched'?prompt('快递单号（可留空）：',delivery.tracking_no||''):null
  try{await api('/service-workflow/deliveries/'+delivery.id+'/status',{method:'POST',body:JSON.stringify({status,trackingNo})});deliveries.value=await api('/service-workflow/reports/'+report.value.id+'/deliveries')}
  catch(e){error.value=e.message}
}
const deliveryMethods={courier:'快递',hand_delivery:'现场交付',electronic:'电子交付'}
function deliveryLabel(status){return ({prepared:'待寄出',dispatched:'已寄出',delivered:'已签收',returned:'退回',cancelled:'已取消'})[status]||'未知状态'}
function batchLabel(status){return ({collecting:'整理中',submitted:'待审核',reviewed:'已审核',locked:'已用于报告'})[status]||'未知状态'}
function reportLabel(status){return ({draft:'草稿',submitted:'待审核',reviewing:'审核中',returned:'已退回',approved:'审核通过',issued:'已签发',archived:'已归档',withdrawn:'已撤回'})[status]||'未知状态'}
onMounted(async ()=>{
  await load()
  if(props.destination?.id) {
    await selectProject(props.destination.id)
    const wanted=Number(props.destination.workPackageId)
    if(wanted&&packages.value.some(p=>p.id===wanted))await selectPackage(wanted)
    else if(wanted)error.value='指定工作包不在当前项目的可见范围，请重新选择。'
    else if(packages.value.length===1)await selectPackage(packages.value[0].id)
  }
})
onBeforeUnmount(releasePreviews)
</script>

<template>
<section class="service-workflow" :inert="loading" :aria-busy="loading">
  <div class="sw-head"><div><span class="sw-kicker">INSPECTION · REPORTING</span><h2>检测资料与报告编制</h2><p>按项目与服务批次整理现场记录、整改资料和照片，编制并审核检测报告。</p></div><button :disabled="busy||loading" @click="refreshWorkspace">刷新</button></div>
  <p v-if="error" class="sw-msg error">{{ error }}</p><p v-if="notice" class="sw-msg success">{{ notice }}</p>
  <div v-if="project&&can('project:read')" class="report-actions"><button class="secondary-button" @click="emit('navigate','business','projects',project.id)">返回项目档案</button></div>
  <div class="sw-selects">
    <label>项目<SearchSelect :model-value="project?.id||''" :disabled="busy" @change="chooseProject(Number($event)||null)" empty-label="选择项目" aria-label="选择项目" preserve-type placeholder="选择项目" :options="projects.map(p=>({id:p.id,name:`${p.project_no} · ${p.name}`}))"/></label>
    <label>服务工作包<SearchSelect :model-value="workPackage?.id||''" @change="choosePackage(Number($event)||null)" :disabled="busy||contextLoading||!project" empty-label="选择服务工作包" aria-label="选择服务工作包" preserve-type placeholder="选择服务工作包" :options="packages.map(w=>({id:w.id,name:`${w.package_no} · ${w.title}`}))"/></label>
  </div>
  <div v-if="project&&can('service:write')" class="sw-bottom-actions"><button :disabled="busy" @click="newPackage">新建服务工作</button></div>
  <FormDialog :draft="packageForm" v-if="project&&packageOpen&&can('service:write')" title="新建服务工作" :steps="['工作资料','计划与说明']" :busy="busy" :error="error" @clear-error="error=''" auto-open @close="packageOpen=false" save-label="创建">
<template #default="{step,finish}"><form class="sw-panel sw-form" @submit.prevent="finish(()=>createPackage())">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>编号<input v-model="packageForm.packageNo" required maxlength="80"></label>
<label>工作名称<input v-model="packageForm.title" required maxlength="240"></label>
<label>执行人员<SearchSelect v-model="packageForm.assigneeEmployeeId" empty-label="暂不分配" aria-label="选择员工" preserve-type placeholder="暂不分配" :options="(employees.filter(x=>x.status==='active')).map(e=>({id:e.id,name:e.full_name}))"/></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label>计划开始<input type="date" v-model="packageForm.plannedStart"></label>
<label>计划结束<input type="date" v-model="packageForm.plannedEnd"></label>
<label class="wide">备注<textarea v-model="packageForm.description" rows="2"></textarea></label>
<button class="primary" :disabled="busy">创建并打开</button>

</div>
</form></template></FormDialog>
  <div v-if="contextLoading" class="sw-empty" role="status">正在加载项目工作内容…</div>
  <div v-else-if="contextError" role="alert" class="sw-msg error">{{contextError}} <button class="secondary-button" @click="workPackage?selectPackage(workPackage.id):selectProject(project.id)">重试读取</button></div>
  <div v-else-if="!workPackage" class="sw-empty"><b>{{!project?'先选择项目':packages.length>1?'请选择具体服务工作包':'尚无服务工作包'}}</b><p>{{!project?'选择后仅加载业务资料，不自动执行。':packages.length>1?'该项目有多个工作包，选择其中一个以明确报告与现场记录的归属。':'有权限时可以新建服务工作。'}}</p></div>
  <template v-else-if="contextReady">
    <section class="sw-context panel"><div><small>当前项目 / 服务工作</small><h3>{{project.name}}</h3><b>{{project.project_no}} · {{workPackage.package_no}} · {{workPackage.title}}</b><p>执行人员：{{workPackage.assignee_name||'未分配'}} · {{workPackage.planned_start||'未指定开始日期'}} 至 {{workPackage.planned_end||'未指定结束日期'}}</p></div><div class="sw-next"><small>建议查看 · 不改变业务状态</small><button type="button" class="primary-button" :disabled="busy||suggestedStage===tab" :aria-label="'建议查看：'+suggestedLabel" @click="chooseStage(suggestedStage)">{{suggestedLabel||'当前阶段'}}</button></div></section>
    <nav class="sw-tabs" aria-label="工作阶段">
      <button v-for="t in visibleTabs" :key="t.id" :class="{active:tab===t.id}" :disabled="busy" @click="chooseStage(t.id)" :aria-label="t.name" :aria-current="tab===t.id?'step':undefined"><b>{{t.name}}</b><small>{{stageSummaries[t.id]}}</small></button>
    </nav>

    <div v-if="tab==='visits'" class="sw-panel">
      <div class="sw-panel-title"><h3>多次现场服务记录</h3><span>{{ visits.length }} 次</span></div>
      <FormDialog :draft="visitForm" @discard="visitForm=$event" v-if="can('service:visit:write')" title="登记现场服务" :steps="['现场信息','现场情况与结果']" :busy="busy" :error="error" @clear-error="error=''">
<template #default="{step,finish}"><form class="sw-form" @submit.prevent="finish(()=>createVisit())">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>到场日期<input v-model="visitForm.visitDate" type="date" required></label>
<label>服务类型<select v-model="visitForm.visitType"><option value="inspection">首次检测</option><option value="rectification_review">整改复核</option><option value="supplement">补充采集</option><option value="maintenance">维护保养</option><option value="other">其他</option></select></label>
<label>标题<input v-model="visitForm.title" required></label>
<label class="wide">执行人员<SearchSelect v-model="visitForm.staff" multiple value-key="employeeId" empty-label="清空已选人员" aria-label="选择员工" preserve-type placeholder="输入关键词搜索" :options="(employees.filter(x=>x.status==='active')).map(e=>({id:{employeeId:e.id,role:e.employee_type==='engineer'?'engineer':'field_operator'},name:`${e.full_name}（${e.employee_type==='engineer'?'工程师':e.employee_type==='operator'?'操作员':'员工'}）`}))"/></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label class="wide">现场情况<textarea v-model="visitForm.summary" rows="2"></textarea></label>
<label class="wide">结果/待办<textarea v-model="visitForm.resultSummary" rows="2"></textarea></label>
<button class="primary" :disabled="busy">保存现场记录</button>
</div>
</form></template></FormDialog>
      <div class="sw-list">
        <article v-for="v in visits" :key="v.id"><div><b>{{ v.title }}</b><small>{{ v.visit_date }} · {{ ({inspection:'现场检测',rectification_review:'整改复核',supplement:'补充采集',maintenance:'维护保养',other:'其他'})[v.visit_type] }}</small><p>{{ v.summary||'暂无现场记录' }}</p><p>现场人员：{{ v.staff_names||'未登记' }}</p></div><div class="sw-visit-links"><span class="sw-pill">{{ v.staff_count }} 位人员 · {{ v.issue_count }} 项问题</span><template v-if="can('project:read')&&can('service:visit:write')"><SearchSelect v-model="visitIssueSelection[v.id]" empty-label="选择问题清单项" aria-label="选择问题清单项" preserve-type placeholder="选择问题清单项" :options="issues.map(item=>({id:item.id,name:`#${item.id} · ${item.title}`}))"/><button :disabled="!visitIssueSelection[v.id]" @click="linkIssueToVisit(v)">关联问题</button></template></div></article>
        <div v-if="!visits.length" class="sw-empty small">尚未登记现场服务记录</div>
      </div>
    </div>

    <div v-if="tab==='issues'" class="sw-panel">
      <div class="sw-panel-title"><h3>问题清单与整改跟踪</h3><span>{{ issues.length }} 项</span></div>
      <FormDialog v-if="can('project:write')" :draft="issueForm" @discard="issueForm=$event" title="登记问题" :steps="['问题基本信息','整改与说明']" :busy="busy" :error="error" @clear-error="error=''">
<template #default="{step,finish}"><form class="sw-form" @submit.prevent="finish(()=>createIssue())">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>问题标题<input v-model="issueForm.title" required></label>
<label>严重程度<select v-model="issueForm.severity"><option v-for="(label,key) in severityLabels" :key="key" :value="key">{{ label }}</option></select></label>
<label>责任人<SearchSelect v-model="issueForm.ownerEmployeeId" empty-label="待指定" aria-label="选择员工" preserve-type placeholder="待指定" :options="employees.map(e=>({id:e.id,name:e.full_name}))"/></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label>整改期限<input v-model="issueForm.dueOn" type="date"></label>
<label class="wide">问题描述<textarea v-model="issueForm.description" rows="2"></textarea></label>
<button class="primary" :disabled="busy">登记问题</button>
</div>
</form></template></FormDialog>
      <div class="sw-list">
        <article v-for="i in issues" :key="i.id"><div><b>#{{ i.id }} · {{ i.title }}</b><small><span class="sw-pill" :data-severity="i.severity">严重程度：{{ severityLabels[i.severity] || '未知' }}</span> · {{ i.owner_name||'未分配' }} · 截止 {{ i.due_on||'未设置' }}</small><p>{{ i.description||'暂无描述' }}</p><p v-if="i.resolution" class="sw-resolution">处理结果：{{ i.resolution }}</p></div><div class="sw-issue-actions"><span class="sw-pill" :data-status="i.status">{{ ({open:'待整改',in_progress:'整改中',resolved:'已解决',closed:'已关闭'})[i.status] }}</span><button v-if="can('project:write')&&i.status==='open'" @click="changeIssue(i,'in_progress')">开始整改</button><button v-if="can('project:write')&&(i.status==='in_progress'||i.status==='open')" @click="changeIssue(i,'resolved')">提交复核</button><button v-if="can('project:write')&&i.status==='resolved'" @click="changeIssue(i,'closed')">关闭</button></div></article>
        <div v-if="!issues.length" class="sw-empty small">当前没有问题清单</div>
      </div>
    </div>

    <div v-if="tab==='photos'" class="sw-panel">
      <div class="sw-panel-title"><h3>现场照片批次</h3><span>{{ batches.length }} 批</span></div>
      <div v-if="!batch" class="sw-two">
        <FormDialog :draft="batchForm" @discard="batchForm=$event" v-if="can('report:photo:write')" title="新建照片批次" :steps="['批次信息']" :busy="busy" :error="error" @clear-error="error=''">
<template #default="{step,finish}"><form class="sw-form" @submit.prevent="finish(()=>createBatch())">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>批次名称<input v-model="batchForm.title" required></label>
<label>现场日期<input v-model="batchForm.visitDate" type="date" required></label>
<label class="wide">关联现场服务<SearchSelect v-model="batchForm.visitId" empty-label="不关联特定到场记录" aria-label="不关联特定到场记录" preserve-type placeholder="不关联特定到场记录" :options="visits.map(v=>({id:v.id,name:`${v.visit_date} · ${v.title}`}))"/></label>
<button class="primary">创建照片批次</button>
</div>
</form></template></FormDialog>
        <div class="sw-list">
          <article v-for="b in batches" :key="b.id"><div><b>{{ b.title }}</b><small>{{ b.visit_date }} · {{ b.photo_count }} 张照片</small></div><div><span class="sw-pill">{{ batchLabel(b.status) }}</span><button @click="openBatch(b.id)">打开</button></div></article>
          <div v-if="!batches.length" class="sw-empty small">尚未创建照片批次</div>
        </div>
      </div>
      <div v-else class="sw-batch-view">
        <div class="sw-panel-title"><div><button class="back" :disabled="busy" @click="leaveBatch">← 批次列表</button><h3>{{ batch.title }}</h3><small>{{ batch.visit_date }} · {{ batch.photos.length }} 张照片</small></div><span class="sw-pill">{{ batchLabel(batch.status) }}</span></div>
        <div class="sw-upload-row"><label v-if="photoEditable&&can('file:upload')" class="primary erp-file-action">＋ 批量导入照片<input type="file" class="erp-visually-hidden" multiple accept="image/jpeg,image/png" :disabled="busy" @change="importPhotos"></label><button @click="photoView=photoView==='cards'?'table':'cards'">{{photoView==='cards'?'表格视图':'卡片视图'}}</button><small>支持 JPG / PNG；分类及拍摄日期需要人工核对。</small></div>
        <div class="photo-filters"><button v-for="g in photoGroups" :key="g.key" :class="{active:photoFilter===g.key}" @click="selectFilter(g.key)">{{g.name}} · {{g.count}}</button></div>
        <div v-if="photoEditable" class="sw-upload-row">
          <button :disabled="busy||!visiblePhotos.length" @click="selectVisible">全选当前 {{visiblePhotos.length}} 张</button><button :disabled="busy" @click="resetPhotoSelection">取消选择</button><b>已选 {{photoSelection.length}} 张</b>
          <SearchSelect v-model="bulkSystem" :disabled="busy" @change="bulkConfirm=false" empty-label="设为未分类" aria-label="选择系统" preserve-type placeholder="设为未分类" :options="systems.map(s=>({id:s,name:s}))"/>
          <label><input v-model="bulkConfirm" type="checkbox" :disabled="busy||!bulkSystem"> 已核对所选照片分类和日期</label>
          <button class="primary" :disabled="busy||!photoSelection.length" @click="applyClassification">批量保存分类</button>
        </div>
        <p v-if="!visiblePhotos.length" class="sw-empty small">当前分组暂无照片</p>
        <div v-if="photoView==='cards'" class="sw-photo-grid">
          <article v-for="p in visiblePhotos" :key="p.id" class="sw-photo-card" :class="{picked:photoSelection.includes(p.id)}">
            <label v-if="photoEditable" class="photo-select"><input type="checkbox" v-model="photoSelection" :value="p.id" :disabled="busy" @change="bulkConfirm=false" aria-label="选择照片"> 选择</label>
            <img v-if="previewUrls[p.file_id]" :src="previewUrls[p.file_id]" :alt="p.original_name" loading="lazy" class="photo-zoom" role="button" tabindex="0" @click="$event.currentTarget.focus();focusPhoto(p)" @keydown.enter.prevent="focusPhoto(p)" @keydown.space.prevent="focusPhoto(p)"><div v-else class="sw-photo-placeholder">{{can('file:read')?'加载预览…':'无文件查看权限'}}</div>
            <div class="sw-photo-meta"><b :title="p.original_name">{{ p.original_name }}</b>
              <template v-if="photoEditable">
                <label>所属系统<SearchSelect v-model="photoDrafts[p.id].systemCode" @change="photoDrafts[p.id].confirmed=false" empty-label="请选择一级系统" aria-label="选择系统" preserve-type placeholder="请选择一级系统" :options="systems.map(s=>({id:s,name:s}))"/></label>
                <label>拍摄日期<input v-model="photoDrafts[p.id].takenOn" @change="photoDrafts[p.id].confirmed=false" type="date"></label>
                <label>照片说明<input v-model="photoDrafts[p.id].caption" placeholder="可选"></label>
                <label class="confirm"><input v-model="photoDrafts[p.id].confirmed" type="checkbox"> 已人工核对</label>
                <div class="sw-row-actions"><button  :disabled="busy" @click="movePhoto(p,-1)">↑</button><button  :disabled="busy" @click="movePhoto(p,1)">↓</button><button  :disabled="busy" @click="savePhoto(p)">保存</button><button class="danger"  :disabled="busy" @click="removePhoto(p)">移除</button></div>
              </template>
              <template v-else><small>{{ p.system_code||'未分类' }} · {{ p.taken_on||'无日期' }}</small><small>{{ p.confirmation_status==='confirmed'?'人工已确认':'未确认' }}</small></template>
            </div>
          </article>
        </div>
        <div v-else class="sw-photo-table-wrap"><table class="sw-photo-table"><thead><tr><th v-if="photoEditable">选择</th><th>预览</th><th>文件名</th><th>一级系统</th><th>拍摄日期</th><th>人工确认</th><th>操作</th></tr></thead><tbody>
          <tr v-for="p in visiblePhotos" :key="p.id"><td v-if="photoEditable"><input type="checkbox" v-model="photoSelection" :value="p.id" :disabled="busy" @change="bulkConfirm=false" aria-label="选择照片"></td><td><img v-if="previewUrls[p.file_id]" :src="previewUrls[p.file_id]" :alt="p.original_name" loading="lazy" class="photo-zoom" role="button" tabindex="0" @click="$event.currentTarget.focus();focusPhoto(p)" @keydown.enter.prevent="focusPhoto(p)" @keydown.space.prevent="focusPhoto(p)"></td><td>{{p.original_name}}</td>
          <td v-if="photoEditable"><SearchSelect v-model="photoDrafts[p.id].systemCode" @change="photoDrafts[p.id].confirmed=false" empty-label="未分类" aria-label="选择系统" preserve-type placeholder="未分类" :options="systems.map(x=>({id:x,name:x}))"/></td><td v-else>{{p.system_code||'未分类'}}</td>
          <td v-if="photoEditable"><input v-model="photoDrafts[p.id].takenOn" @change="photoDrafts[p.id].confirmed=false" type="date"></td><td v-else>{{p.taken_on||'—'}}</td>
          <td v-if="photoEditable"><input v-model="photoDrafts[p.id].confirmed" type="checkbox"></td><td v-else>{{p.confirmation_status==='confirmed'?'已确认':'未确认'}}</td>
          <td v-if="photoEditable"><button  :disabled="busy" @click="movePhoto(p,-1)">↑</button> <button  :disabled="busy" @click="movePhoto(p,1)">↓</button> <button  :disabled="busy" @click="savePhoto(p)">保存</button> <button  :disabled="busy" @click="removePhoto(p)">移除</button></td><td v-else>—</td></tr>
        </tbody></table></div>
        <dialog ref="lightbox" v-if="focusedPhoto" class="photo-lightbox" aria-label="照片预览" @click.self="closeOriginal()" @cancel.prevent="closeOriginal()"><div><button autofocus @click="closeOriginal()">关闭预览</button><p>{{focusedPhoto.original_name}} · {{focusedPhoto.system_code||'未分类'}}</p><p v-if="originalLoading">正在读取原始照片…</p><p v-if="originalError" role="alert">{{originalError}}</p><a v-if="originalPreview" :href="originalPreview" target="_blank" rel="noopener">以原始像素打开</a><img :src="originalPreview||previewUrls[focusedPhoto.file_id]" :alt="focusedPhoto.original_name"></div></dialog>
        <div v-if="photoEditable" class="sw-bottom-actions"><button class="primary" :disabled="busy||photoRows.some(dirty)" @click="submitBatch">提交照片审核</button><small>{{photoRows.some(dirty)?'请先保存所有单张编辑，再提交审核。':'所有照片必须完成分类、日期和人工确认。'}}</small></div>
        <div v-if="batch.status==='submitted'&&can('report:review')&&Number(batch.created_by)!==props.userId" class="sw-bottom-actions"><button class="primary" @click="reviewBatch">审核通过照片批次</button><button :disabled="busy" @click="returnBatch">退回整理</button></div><details v-if="batch.reviewHistory?.length"><summary>照片审核历史</summary><div v-for="(h,i) in batch.reviewHistory" :key="i">{{h.occurred_at}} · {{h.actor_name}} · {{({ 'report.photo_batch.submitted':'提交','report.photo_batch.reviewed':'通过','report.photo_batch.returned':'退回'})[h.action]}} · {{typeof h.summary_json==='string'?JSON.parse(h.summary_json).summary:h.summary_json?.summary}}</div></details>
      </div>
    </div>

    <InspectionProfile v-if="tab==='inspection'" :key="workPackage.id" :work-package-id="Number(workPackage.id)" :project-name="project?.name||''" :permissions="props.permissions" />
    <div v-if="tab==='reports'" class="sw-panel">
      <div class="sw-panel-title"><h3>检测报告与交付</h3><span>{{ reports.length }} 份</span></div>
      <div v-if="!report" class="sw-two">
        <FormDialog :draft="[reportForm,inspectionVersion]" @discard="reportForm=$event[0];inspectionVersion=$event[1]" v-if="can('report:write')" title="新建报告草稿" :steps="['报告信息','检测范围与方法','检测发现与结论']" :busy="busy" :error="error" @clear-error="error=''" save-label="创建草稿">
<template #default="{step,finish}"><form class="sw-form" @submit.prevent="finish(()=>createReport())">
<div v-show="step===0" data-wizard-step="0" class="wizard-fields">
<label>报告编号<input v-model="reportForm.reportNo" required></label>
<label>报告标题<input v-model="reportForm.title" required></label>
<label>报告类型<select v-model="reportForm.reportType"><option value="inspection">消防检测</option><option value="service">技术服务</option><option value="maintenance">维护保养</option></select></label>
<label v-if="reportForm.reportType==='inspection'" class="wide">检测资料版本（可选，绑定后不随档案更新）<SearchSelect v-model="inspectionVersion" empty-label="暂不绑定" aria-label="选择版本" preserve-type placeholder="暂不绑定" :options="inspectionVersions.map(v=>({id:v.version_no,name:`资料 v${v.version_no} · ${v.created_at}`}))"/></label>
</div>
<div v-show="step===1" data-wizard-step="1" class="wizard-fields">
<label class="wide">摘要<textarea v-model="reportForm.summary" required rows="2"></textarea></label>
<label class="wide">检测范围<textarea v-model="reportForm.scope" :disabled="!editableReport||busy" rows="2"></textarea></label>
<label class="wide">检测方法<textarea v-model="reportForm.methods" :disabled="!editableReport||busy" rows="2"></textarea></label>
</div>
<div v-show="step===2" data-wizard-step="2" class="wizard-fields">
<label class="wide">检测发现<textarea v-model="reportForm.findings" :disabled="!editableReport||busy" rows="2"></textarea></label>
<label class="wide">服务结论<textarea v-model="reportForm.conclusion" required rows="2"></textarea></label>
<button class="primary" :disabled="busy">创建报告草稿</button>
</div>
</form></template></FormDialog>
        <div class="sw-list">
          <article v-for="r in reports" :key="r.id"><div><b>{{ r.title }}</b><small>{{ r.report_no }} · v{{ r.current_version_no }} · 修订 {{ r.revision_no }}</small></div><div><span class="sw-pill">{{ reportLabel(r.status) }}</span><button @click="openReport(r.id)">打开</button></div></article>
          <div v-if="!reports.length" class="sw-empty small">尚未创建报告</div>
        </div>
      </div>
      <div v-else class="sw-report-view">
        <div class="sw-panel-title"><div><button class="back" @click="leaveReport">← 报告列表</button><h3>{{ report.title }}</h3><small>{{ report.report_no }} · 版本 {{ report.current_version_no }} · 修订 {{ report.revision_no }}</small></div><span class="sw-pill">{{ reportLabel(report.status) }}</span></div>
        <div class="sw-form"><div class="wide" v-for="item in [['摘要','summary'],['检测范围','scope'],['检测方法','methods'],['检测发现','findings'],['服务结论','conclusion']]" :key="item[1]"><b>{{item[0]}}</b><p style="white-space:pre-wrap">{{report.content?.[item[1]]||'未填写'}}</p></div></div><FormDialog :draft="[reportForm,inspectionVersion]" @discard="reportForm=$event[0];inspectionVersion=$event[1]" v-if="editableReport" title="编辑报告" :steps="['报告信息','摘要、范围与方法','检测发现与结论']" :busy="busy" :error="error" @clear-error="error=''" save-label="保存版本"><template #default="{step,finish}"><form class="sw-form" @submit.prevent="finish(()=>saveReport())"><div v-show="step===0" data-wizard-step="0" class="wizard-fields"><label>报告标题<input v-model="reportForm.title" :disabled="!editableReport||busy"></label>
<label>报告编号<input :value="report.report_no" disabled></label>
<label v-if="report.report_type==='inspection'" class="wide">检测资料版本<SearchSelect v-model="inspectionVersion" :disabled="!editableReport||busy" empty-label="暂不绑定" aria-label="选择版本" preserve-type placeholder="暂不绑定" :options="inspectionVersions.map(v=>({id:v.version_no,name:`资料 v${v.version_no} · ${v.created_at}`}))"/><small v-if="report.content?.inspectionProfile">已绑定资料 v{{report.content.inspectionProfile.versionNo}}，保存新报告版本才会变更。</small></label></div><div v-show="step===1" data-wizard-step="1" class="wizard-fields"><label class="wide">摘要<textarea v-model="reportForm.summary" :disabled="!editableReport||busy" rows="2"></textarea></label>
<label class="wide">检测范围<textarea v-model="reportForm.scope" rows="2"></textarea></label>
<label class="wide">检测方法<textarea v-model="reportForm.methods" rows="2"></textarea></label></div><div v-show="step===2" data-wizard-step="2" class="wizard-fields"><label class="wide">检测发现<textarea v-model="reportForm.findings" rows="3"></textarea></label>
<label class="wide">服务结论<textarea v-model="reportForm.conclusion" :disabled="!editableReport||busy" rows="2"></textarea></label><button type="submit" :disabled="busy">保存</button></div></form></template></FormDialog>
        <div v-if="report.status==='draft'&&can('report:write')" class="sw-form"><label class="wide">本版本送审文件<SearchSelect v-model="selectedArtifact" :disabled="busy" empty-label="未选择 DOCX" aria-label="未选择 DOCX" preserve-type placeholder="未选择 DOCX" :options="draftArtifacts.map(a=>({id:a.id,name:`文件 #${a.artifact_revision_no} · ${a.original_name}`}))"/></label><label v-if="can('file:upload')" class="sw-upload">上传人工编辑 DOCX<input type="file" hidden accept=".docx" :disabled="busy" @change="registerEditedDocx"></label><small>送审后固定所选文件，旧版生成文件不会自动成为新版本正式报告。</small></div>
        <ReportReviewEvidence v-if="reviewArtifact" :key="reviewArtifact.id" :artifact="reviewArtifact" :content="report.content" :can-file="can('file:read')" :can-photo="can('report:photo:read')"/>
        <p v-if="report.return_reason">退回意见：{{report.return_reason}}</p>
        <div class="sw-bottom-actions"><button v-if="report.status==='draft'&&can('report:write')"  :disabled="busy||(report.report_type==='inspection'&&!selectedArtifact)" @click="reportAction('submit')">提交审核</button><button v-if="report.status==='submitted'&&can('report:review')&&Number(report.versionCreatedBy)!==props.userId&&Number(report.submittedBy)!==props.userId" :disabled="busy" @click="reportAction('start-review')">开始审核</button><button v-if="report.status==='reviewing'&&can('report:review')&&Number(report.reviewer_id)===props.userId" :disabled="busy" @click="reportAction('approve')">审核通过</button><button v-if="report.status==='reviewing'&&can('report:review')&&Number(report.reviewer_id)===props.userId" :disabled="busy" class="danger" @click="reportAction('return')">退回修改</button><button v-if="['submitted','reviewing','approved'].includes(report.status)&&can('report:write')&&(Number(report.versionCreatedBy)===props.userId||Number(report.submittedBy)===props.userId)" :disabled="busy" @click="reportAction('withdraw')">撤回重新编制</button><button v-if="report.status==='approved'&&can('report:issue')&&Number(report.reviewer_id)!==props.userId&&Number(report.versionCreatedBy)!==props.userId&&Number(report.submittedBy)!==props.userId" :disabled="busy" @click="reportAction('issue')">签发报告</button><button v-if="report.status==='issued'&&can('report:issue')" @click="reportAction('archive')">归档报告</button><button v-if="['issued','archived'].includes(report.status)&&can('report:write')" @click="reportAction('revise')">创建修订版</button></div>
        <p v-if="reportRefreshBusy" role="status">正在刷新已生成的报告草稿，请稍候。</p>
        <section v-if="report.status==='draft'&&can('report:write')&&can('file:upload')" class="sw-docx" :inert="busy||reportRefreshBusy">
          <h4>报告模板与 DOCX 生成</h4>
          <div v-if="report.report_type==='inspection'" class="sw-form"><label class="wide">模板来源<select :value="templateMode" @change="switchTemplateMode"><option value="legacy">上传完整 Word 模板</option><option value="library">模板库 · 选择系统章节</option></select></label></div>
          <template v-if="modular">
           <div class="sw-form"><label class="wide">公共基础模板<SearchSelect :model-value="baseTemplateId" @change="switchBaseTemplate" empty-label="选择基础模板" aria-label="选择基础模板" preserve-type placeholder="选择基础模板" :options="baseOptions.map(t=>({id:t.id,name:`${t.template_name} · v${t.revision_no}`}))"/></label>
           <label class="wide">加入系统章节<SearchSelect v-model="addSectionId" empty-label="请选择" aria-label="请选择" preserve-type placeholder="请选择" :options="sectionOptions.map(t=>({id:t.id,name:`${t.system_name} · ${t.template_name} · v${t.revision_no}`}))"/></label><button :disabled="!addSectionId" @click="addSection">加入章节</button><button :disabled="busy" @click="refreshTemplateLibrary">刷新模板库</button></div>
           <div class="sw-list"><article v-for="(t,i) in selectedSections" :key="t.id"><div><b>{{i+1}}. {{t.system_name}}</b><small>{{t.template_name}} · v{{t.revision_no}}</small></div><div><button :disabled="i===0" @click="moveSection(i,-1)">上移</button><button :disabled="i===selectedSections.length-1" @click="moveSection(i,1)">下移</button><button @click="removeSection(i)">移除</button></div></article></div>
           <small>生成时只包含选中的系统及其实际资料，未选择的系统不会生成章节；每份报告固定所选模板版本。</small>
          </template><template v-else><label v-if="can('file:upload')" class="sw-upload erp-file-action">上传现有报告 DOCX 模板<input type="file" class="erp-visually-hidden" accept=".docx" :disabled="busy" @change="chooseTemplate"></label><small>{{ templateFile?.original_name||'尚未选择模板' }}</small></template>
          <label class="sw-mode">照片质量<select v-model="photoQuality"><option value="print">标准打印 · 300 DPI 上限（推荐）</option><option value="compact">轻量打印 · 240 DPI 上限</option><option value="detail">细节优先 · 360 DPI 上限</option></select></label><small>仅压缩 DOCX 内嵌副本，不修改原图、不放大低分辨率照片；审核可按需打开原图。</small>
          <div class="sw-batch-checks"><label v-for="b in batches.filter(x=>x.status==='reviewed'||((modular||photoMode==='replace')&&x.status==='locked'&&Number(x.report_id)===Number(report.id)))" :key="b.id"><input type="checkbox" :value="b.id" v-model="selectedBatches">{{ b.title }} · {{ b.photo_count }} 张 · {{ batchLabel(b.status) }}</label></div>
          <label v-if="!modular" class="sw-mode"><input type="radio" value="append" v-model="photoMode"> 保留模板现有照片，在对应系统照片表格中追加（默认，非破坏性）</label>
          <label v-if="!modular" class="sw-mode"><input type="radio" value="replace" v-model="photoMode"> 替换模板中所有系统照片，仅保留本次已选批次（请确认模板原照片可替换）</label>
          <p class="sw-disclaimer">照片模式保留正文原样；正文填充仅使用已绑定的检测资料快照及明确绑定字段，不自动推导结论或签章。追加模式不能重复使用已归档照片批次。正文生成可不选照片，或与已审核照片共同生成。</p>
          <div class="sw-bottom-actions"><button v-if="!modular" class="primary" :disabled="busy||!templateFile||!selectedBatches.length" @click="generateDocx">仅插入照片并生成 DOCX</button><button v-if="report.report_type==='inspection'" :disabled="busy||!templateReady||!report.content?.inspectionProfile" @click="toggleBodyWorkbench">{{showBodyBinding?'收起正文工作台':'打开正文填充工作台'}}</button></div>
          <InspectionDocxWorkbench ref="bodyWorkbench" v-if="showBodyBinding&&templateReady&&report.content?.inspectionProfile" :key="report.id+'-'+report.current_version_no+'-'+effectiveTemplateId+'-'+sectionIds.join(',')" :report-id="Number(report.id)" :version-no="Number(report.current_version_no)" :template-id="effectiveTemplateId" :base-template-id="modular?Number(baseTemplateId):null" :section-template-ids="modular?sectionIds:[]" :batch-ids="selectedBatches" :photo-mode="modular?'replace':photoMode" :photo-quality="photoQuality" :can-download="can('file:read')" :suspended="busy||reportRefreshBusy" @generated="refreshGenerated"/>
        </section>
        <section v-if="can('delivery:read')" class="sw-docx">
          <h4>报告邮寄 / 交付登记</h4>
          <p v-if="!issuedVersions.length" class="sw-disclaimer">暂无明确签发文件的版本，历史交付仍可查阅。</p>
          <FormDialog :draft="[deliveryForm,deliveryVersion]" @discard="deliveryForm=$event[0];deliveryVersion=$event[1]" v-if="can('delivery:write')&&issuedVersions.length" title="登记交付" :steps="['签发版本与交付方式','收件人信息','物流与备注']" :busy="busy" :error="error" @clear-error="error=''" save-label="登记交付"><template #default="{step,finish}"><form class="sw-form" @submit.prevent="finish(()=>createDelivery())"><div v-show="step===0" data-wizard-step="0" class="wizard-fields"><label class="wide">签发版本<SearchSelect v-model="deliveryVersion" :allow-empty="false" aria-label="选择版本" preserve-type placeholder="输入关键词搜索" :options="issuedVersions.map(v=>({id:v.version_no,name:`v${v.version_no} · ${v.title_snapshot||report.report_no} · 文件 #${v.submitted_artifact_id}`}))"/></label>
<label>交付方式<select v-model="deliveryForm.deliveryMethod"><option value="courier">快递</option><option value="hand_delivery">现场交付</option><option value="electronic">电子交付</option></select></label></div><div v-show="step===1" data-wizard-step="1" class="wizard-fields"><label>收件人<input v-model="deliveryForm.recipientName" required></label>
<label>收件单位<input v-model="deliveryForm.recipientOrganization"></label>
<label>联系电话<input v-model="deliveryForm.recipientPhone"></label>
<label class="wide">收件地址<input v-model="deliveryForm.recipientAddress" required></label></div><div v-show="step===2" data-wizard-step="2" class="wizard-fields"><label>快递公司<input v-model="deliveryForm.courierName"></label>
<label>快递单号<input v-model="deliveryForm.trackingNo"></label>
<label class="wide">备注<textarea v-model="deliveryForm.notes" rows="2"></textarea></label><button type="submit" :disabled="busy||!deliveryVersion">保存</button></div></form></template></FormDialog>
          <div class="sw-list"><article v-for="d in deliveries" :key="d.id"><div><b>{{ d.recipient_organization||d.recipient_name }}</b><small>{{ d.courier_name||deliveryMethods[d.delivery_method]||'未知方式' }} · {{ d.tracking_no||'无单号' }}</small><small>{{ d.recipient_address }}</small><small>报告 v{{d.version_no}} · {{d.artifact_id?'签发文件 #'+d.artifact_id:'历史文件未固定'}}</small><button v-if="can('file:read')&&d.file_id" @click="downloadFile(d.file_id,d.original_name)">下载交付原件</button><small v-for="ev in d.events||[]" :key="ev.id">{{ev.from_status?deliveryLabel(ev.from_status):'创建'}} → {{deliveryLabel(ev.to_status)}} · {{ev.actor_name}} · {{ev.created_at}}</small></div><div><span class="sw-pill">{{ deliveryLabel(d.status) }}</span><button v-if="can('delivery:write')&&['prepared','returned'].includes(d.status)" @click="updateDelivery(d,'dispatched')">登记寄出</button><button v-if="can('delivery:write')&&d.status==='dispatched'" @click="updateDelivery(d,'delivered')">登记签收</button><button v-if="can('delivery:write')&&d.status==='dispatched'" @click="updateDelivery(d,'returned')">登记退回</button><button v-if="can('delivery:write')&&['prepared','returned'].includes(d.status)" @click="updateDelivery(d,'cancelled')">取消交付</button></div></article></div>
        </section>
        <section class="sw-history"><h4>版本历史</h4><div v-for="v in report.versions||[]" :key="v.version_no">v{{ v.version_no }} · {{v.title_snapshot||'历史标题未记录'}} · {{ v.created_at }} <button @click="viewVersion(v.version_no)">查看快照</button></div><div v-if="historyVersion" class="sw-docx"><h4>历史版本 v{{historyVersion.version_no}}</h4><p>{{historyVersion.title_snapshot||'历史标题未记录'}}</p><pre class="artifact-manifest">{{JSON.stringify(historyVersion.content,null,2)}}</pre><div v-for="f in historyVersion.attachments||[]" :key="f.file_id">{{f.original_name}} <button v-if="can('file:read')" @click="downloadFile(f.file_id,f.original_name)">下载原件</button></div><button @click="historyVersion=null">关闭快照</button></div><h4>生成文件历史</h4><div v-for="a in report.artifacts||[]" :key="a.id">v{{ a.version_no }} / DOCX #{{ a.artifact_revision_no }} · {{ a.original_name }} · {{ a.sha256?.slice(0,16) }} <button v-if="can('file:read')" @click="downloadFile(a.file_id,a.original_name)">下载</button><details v-if="a.generation_manifest"><summary>生成来源记录</summary><pre class="artifact-manifest">{{typeof a.generation_manifest==='string'?JSON.stringify(JSON.parse(a.generation_manifest),null,2):JSON.stringify(a.generation_manifest,null,2)}}</pre></details></div><h4>操作记录</h4><div v-for="e in report.events||[]" :key="e.id">{{ e.from_status?reportLabel(e.from_status):'新建' }} → {{ reportLabel(e.to_status) }} · {{ e.actor_name }} · {{ e.created_at }} · {{ e.reason }}</div></section>
      </div>
    </div>
  </template>
</section>
</template>

<style scoped>
.service-workflow{display:grid;gap:16px;color:var(--erp-fg-24344b)}.sw-head{display:flex;justify-content:space-between;align-items:flex-start}.sw-head h2{margin:4px 0;font-size:23px}.sw-head p{margin:0;color:var(--erp-fg-7b899b);font-size:12px}.sw-kicker{font-size:10px;letter-spacing:.14em;color:var(--erp-fg-5579bb);font-weight:700}.sw-head button,.sw-tabs button,.sw-list button,.sw-bottom-actions button,.sw-row-actions button,.sw-issue-actions button,.back{border:1px solid var(--erp-border-dfe6ef);background:var(--erp-bg-fff);color:var(--erp-fg-52647b);border-radius:8px;padding:8px 12px;font-size:12px;cursor:pointer}.sw-selects{display:grid;grid-template-columns:1fr 1fr;gap:12px;padding:15px;background:var(--erp-bg-fff);border:1px solid var(--erp-border-e6ebf2);border-radius:12px}.sw-selects label,.sw-form label{display:grid;gap:6px;color:var(--erp-fg-64748b);font-size:11px}.sw-selects select,.sw-form input,.sw-form select,.sw-form textarea,.sw-photo-meta select,.sw-photo-meta input{width:100%;min-width:0;border:1px solid var(--erp-border-dfe6ef);border-radius:8px;padding:9px;background:var(--erp-bg-fff);color:var(--erp-fg-34465e);font:inherit;font-size:12px}.sw-form select[multiple]{min-height:76px}.sw-tabs{display:flex;gap:8px;border-bottom:1px solid var(--erp-border-e6ebf2);padding-bottom:10px}.sw-tabs button.active{background:var(--erp-bg-edf3ff);border-color:var(--erp-border-c8d7fa);color:var(--erp-fg-315bb3)}.sw-panel{background:var(--erp-bg-fff);border:1px solid var(--erp-border-e6ebf2);border-radius:13px;padding:18px;display:grid;gap:16px}.sw-panel-title{display:flex;justify-content:space-between;align-items:center;gap:12px}.sw-panel-title h3{font-size:16px;margin:4px 0;color:var(--erp-fg-293d59)}.sw-panel-title span,.sw-panel-title small{font-size:11px;color:var(--erp-fg-8290a3)}.sw-form{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}.sw-form .wide{grid-column:1/-1}.sw-form .primary,.primary{background:var(--erp-bg-315fca);color:#fff;border:1px solid var(--erp-border-315fca);border-radius:8px;padding:10px 14px;font-size:12px;cursor:pointer}.sw-list{display:grid;gap:8px}.sw-list article{display:flex;justify-content:space-between;align-items:center;gap:15px;padding:12px;border:1px solid var(--erp-border-edf0f5);border-radius:10px}.sw-list article>div:first-child{display:grid;gap:4px;min-width:0}.sw-list b{font-size:12px}.sw-list small,.sw-list p{font-size:11px;color:var(--erp-fg-8290a3);margin:0;overflow-wrap:anywhere}.sw-list article>div:last-child{display:flex;align-items:center;gap:8px;flex-wrap:wrap}.sw-pill{white-space:nowrap;background:var(--erp-bg-f0f4fa);color:var(--erp-fg-5e6f86);border-radius:20px;padding:5px 9px;font-size:10px}.sw-issue-actions{display:grid;justify-items:end;gap:6px}.sw-resolution{color:var(--erp-fg-367c58)!important}.sw-two{display:grid;grid-template-columns:minmax(260px,.9fr) minmax(0,1.1fr);gap:18px}.sw-empty{padding:35px 15px;text-align:center;border:1px dashed var(--erp-border-d6deea);border-radius:10px;color:var(--erp-fg-8290a3);font-size:12px}.sw-empty.small{padding:18px}.sw-msg{padding:10px 13px;border-radius:8px;font-size:12px}.sw-msg.error{background:var(--erp-bg-fff0ed);color:var(--erp-fg-a33)}.sw-msg.success{background:var(--erp-bg-eaf7ef);color:var(--erp-fg-287449)}.sw-upload-row{display:flex;align-items:center;gap:12px;flex-wrap:wrap}.sw-upload{display:inline-flex;align-items:center;background:var(--erp-bg-315fca);color:#fff;border-radius:8px;padding:10px 14px;font-size:12px;cursor:pointer}.sw-upload-row small,.sw-bottom-actions small{font-size:11px;color:var(--erp-fg-8290a3)}.sw-photo-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(205px,1fr));gap:12px}.sw-photo-card{border:1px solid var(--erp-border-e4eaf2);border-radius:10px;overflow:hidden;background:var(--erp-bg-fff)}.sw-photo-table-wrap{overflow:auto;border:1px solid var(--erp-border-e6ebf2);border-radius:10px}.sw-photo-table{width:100%;border-collapse:collapse;background:var(--erp-bg-fff)}.sw-photo-table th,.sw-photo-table td{padding:8px;border-bottom:1px solid var(--erp-border-edf0f5);text-align:left;font-size:11px;white-space:nowrap}.sw-photo-table img{width:88px;height:62px;object-fit:contain;background:var(--erp-bg-f1f4f8)}.sw-photo-table select,.sw-photo-table input:not([type=checkbox]){border:1px solid var(--erp-border-dfe6ef);border-radius:6px;padding:6px;font:inherit;font-size:11px;max-width:210px}.sw-photo-table button{border:1px solid var(--erp-border-dfe6ef);background:var(--erp-bg-fff);border-radius:6px;padding:6px 8px;font-size:10px;color:var(--erp-fg-56677d)}.sw-photo-card>img,.sw-photo-placeholder{width:100%;height:150px;object-fit:contain;background:var(--erp-bg-f1f4f8)}.sw-photo-placeholder{display:grid;place-items:center;color:var(--erp-fg-8794a6);font-size:12px}.sw-photo-meta{display:grid;gap:8px;padding:10px}.sw-photo-meta b{font-size:11px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.sw-photo-meta label{display:grid;gap:4px;color:var(--erp-fg-7c899a);font-size:10px}.sw-photo-meta .confirm{display:flex;align-items:center;gap:6px}.sw-photo-meta .confirm input{width:auto}.sw-row-actions{display:flex;justify-content:space-between}.sw-row-actions .danger,.sw-bottom-actions .danger{color:var(--erp-fg-b54e4e)}.sw-bottom-actions{display:flex;align-items:center;gap:10px;flex-wrap:wrap}.sw-docx{display:grid;gap:12px;padding:16px;border:1px solid var(--erp-border-e3eaf4);border-radius:10px;background:var(--erp-bg-f9fbfe)}.sw-docx h4,.sw-history h4{font-size:13px;margin:0;color:var(--erp-fg-405675)}.sw-batch-checks{display:flex;gap:12px;flex-wrap:wrap}.sw-batch-checks label{font-size:11px;color:var(--erp-fg-607189)}.sw-mode{display:flex;gap:8px;align-items:flex-start;font-size:11px;color:var(--erp-fg-607189)}.sw-mode input{margin-top:2px}.sw-disclaimer{font-size:11px;line-height:1.7;color:var(--erp-fg-987044);background:var(--erp-bg-fff8ed);border:1px solid var(--erp-border-f1e1c8);padding:9px 11px;border-radius:8px}.sw-visit-links{display:flex;align-items:center;gap:7px;flex-wrap:wrap}.sw-visit-links select{max-width:210px;border:1px solid var(--erp-border-dfe6ef);border-radius:7px;padding:6px;font-size:11px;color:var(--erp-fg-56677d)}.sw-visit-links button:disabled{opacity:.45;cursor:not-allowed}.sw-history{display:grid;gap:8px;padding:14px;border-top:1px solid var(--erp-border-edf0f5);font-size:11px;color:var(--erp-fg-7b899a)}.sw-history h4{margin-top:8px}.back{padding:4px 8px;margin-bottom:6px}@media(max-width:767.98px){.service-workflow,.sw-panel,.sw-list{grid-template-columns:minmax(0,1fr);min-width:0;max-width:100%}.sw-two{grid-template-columns:minmax(0,1fr)}.sw-selects{grid-template-columns:minmax(0,1fr)}.sw-form{grid-template-columns:minmax(0,1fr)}.sw-form .wide{grid-column:auto}.sw-tabs{overflow-x:auto;-webkit-overflow-scrolling:touch;scrollbar-width:none;flex-wrap:nowrap;min-width:0;max-width:100%}.sw-tabs::-webkit-scrollbar{display:none}.sw-tabs button{flex:0 0 auto;white-space:nowrap;min-height:44px}.sw-head{flex-direction:column;gap:10px}.sw-head button{width:100%}.sw-list article{align-items:flex-start;flex-direction:column;min-width:0;max-width:100%}.sw-issue-actions{display:flex;justify-items:start;flex-wrap:wrap}.sw-bottom-actions button,.sw-panel-title button{min-height:44px}}
.photo-filters{display:flex;flex-wrap:wrap;gap:6px}.photo-filters button{background:var(--erp-bg-fff);border:1px solid var(--erp-border-dfe6ef);border-radius:7px;padding:7px 10px;font-size:12px}.photo-filters button.active{background:var(--erp-bg-ecf2ff);border-color:var(--erp-border-86a3e8);color:var(--erp-fg-315fca)}.sw-photo-card.picked{outline:2px solid var(--erp-border-5680cf)}.photo-select{display:flex;align-items:center;gap:5px;padding:7px;font-size:12px}.photo-zoom{cursor:zoom-in}.photo-lightbox{padding:0;border:0;border-radius:16px;color:var(--erp-text);background:var(--erp-surface);overflow:auto;overflow-wrap:anywhere}
.photo-lightbox::backdrop{background:var(--erp-text);opacity:.45}
.photo-lightbox a{color:var(--erp-accent)}
.photo-zoom:focus-visible{outline:2px solid var(--erp-focus);outline-offset:2px}
.service-workflow :where(button,select,input:not([type=checkbox],[type=radio],[type=file]),textarea){color:var(--erp-text);background-color:var(--erp-surface)}
@media(max-width:767.98px){
 .service-workflow :is(button,select,input:not([type=checkbox],[type=radio],[type=file]),textarea,.sw-upload,.photo-select,.confirm,.sw-mode,.sw-batch-checks label,.photo-zoom,.photo-lightbox a){min-height:44px;min-width:44px}
 .sw-batch-checks label,.photo-lightbox a{display:inline-flex;align-items:center}
 .sw-photo-table input[type=checkbox]{margin:0;width:44px;height:44px}
}
@media(prefers-reduced-motion:no-preference){
 .service-workflow button{transition:background-color 100ms,border-color 100ms}
 .sw-tabs button{transition:background-color 160ms,border-color 160ms}
 .photo-lightbox[open]{animation:preview-in 200ms ease-out}
}
@keyframes preview-in{from{opacity:0;transform:translateY(8px)}to{opacity:1;transform:none}}
.photo-lightbox>div{background:var(--erp-bg-fff);padding:14px;border-radius:10px;max-width:95vw;max-height:95vh}.photo-lightbox img{display:block;max-width:90vw;max-height:75vh;object-fit:contain}
.artifact-manifest{white-space:pre-wrap;overflow-wrap:anywhere;max-height:260px;overflow:auto;font-size:11px}
.sw-pill[data-severity],.sw-pill[data-status]{display:inline-block;font-size:.75rem;padding:3px 8px;color:var(--erp-muted);background:var(--erp-subtle)}
.sw-pill[data-severity="medium"],.sw-pill[data-status="open"]{color:var(--erp-warning);background:var(--erp-warning-soft)}
.sw-pill[data-severity="high"],.sw-pill[data-severity="critical"]{color:var(--erp-danger);background:var(--erp-danger-soft)}
.sw-pill[data-severity="critical"]{font-weight:700;box-shadow:inset 0 0 0 1px currentColor}
.sw-pill[data-status="in_progress"]{color:var(--erp-accent);background:var(--erp-accent-soft)}
.sw-pill[data-status="resolved"],.sw-pill[data-status="closed"]{color:var(--erp-success);background:var(--erp-success-soft)}
</style>

<style scoped>
.sw-context{display:flex;align-items:center;justify-content:space-between;gap:16px;padding:16px;border-radius:12px}.sw-context h3{margin:4px 0;font-size:18px}.sw-context p,.sw-context small{margin:4px 0;color:var(--erp-muted)}.sw-context b{font-size:14px;overflow-wrap:anywhere}.sw-next{display:grid;gap:6px;flex-shrink:0}.sw-tabs{display:grid;grid-template-columns:repeat(auto-fit,minmax(130px,1fr));gap:8px;overflow:visible}.sw-tabs button{display:flex;flex-direction:column;align-items:flex-start;justify-content:center;gap:4px;border-radius:8px;min-height:54px;white-space:normal;text-align:left}.sw-tabs b{font-size:14px;color:var(--erp-text)}.sw-tabs small{font-size:12px;color:var(--erp-muted)}@media(max-width:767.98px){.service-workflow{gap:10px}.sw-head{flex-direction:row;align-items:center;gap:8px}.sw-head h2,.sw-head .sw-kicker,.sw-head p{display:none}.sw-head button{width:auto;min-height:44px}.sw-selects{padding:10px;gap:8px}.sw-context{padding:10px;gap:6px;flex-direction:column;align-items:stretch}.sw-context h3{font-size:15px;margin:2px 0}.sw-context p{font-size:12px}.sw-context b{font-size:13px}.sw-next{display:flex;align-items:center;justify-content:space-between}.sw-tabs{grid-template-columns:repeat(2,minmax(0,1fr));overflow:visible}.sw-next button{min-height:44px}}
</style>