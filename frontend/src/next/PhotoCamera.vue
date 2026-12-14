<script setup>
import {ref,onMounted,onBeforeUnmount} from 'vue'
const props=defineProps({label:String})
const emit=defineEmits(['photo','close'])
const dialog=ref(null),video=ref(null),ready=ref(false),saving=ref(false),error=ref('')
let stream,closed=false

function stop(){
 stream?.getTracks().forEach(track=>track.stop())
 stream=null
 if(video.value)video.value.srcObject=null
}
function close(){
 closed=true
 stop()
 dialog.value?.close()
 emit('close')
}
function visibility(){
 if(document.hidden)close()
}
onBeforeUnmount(()=>{
 closed=true
 document.removeEventListener('visibilitychange',visibility)
 stop()
})
onMounted(async()=>{
 dialog.value.showModal()
 document.addEventListener('visibilitychange',visibility)
 try{
  stream=await navigator.mediaDevices.getUserMedia({
   audio:false,video:{facingMode:{ideal:'environment'},width:{ideal:2560},height:{ideal:1920}}
  })
  if(closed){stop();return}
  stream.getVideoTracks()[0].onended=close
  video.value.srcObject=stream
  await video.value.play()
 }catch(e){
  stop()
  error.value=e.name==='NotAllowedError'?'请允许浏览器和本站使用相机后重试。':'相机无法启动，请检查相机是否被占用。'
 }
})
async function shoot(){
 const v=video.value
 if(!v?.videoWidth||saving.value)return
 saving.value=true
 try{
  const canvas=document.createElement('canvas')
  canvas.width=v.videoWidth
  canvas.height=v.videoHeight
  canvas.getContext('2d').drawImage(v,0,0)
  const blob=await new Promise(resolve=>canvas.toBlob(resolve,'image/jpeg',0.95))
  if(!blob)throw new Error()
  if(!closed){
   emit('photo',new File([blob],props.label+'-'+Date.now()+'.jpg',{type:'image/jpeg'}))
   close()
  }
 }catch{
  stop()
  error.value='照片生成失败，请重新拍摄。'
 }
}
</script>
<template>
 <dialog ref="dialog" :aria-label="'拍摄'+label" @cancel.stop.prevent="close">
  <b>拍摄{{label}}</b>
  <video v-show="!error" ref="video" playsinline muted autoplay @playing="ready=true"></video>
  <p v-if="error" role="alert">{{error}}也可返回后从相册选择照片。</p>
  <div>
   <button type="button" class="secondary-button" @click="close">返回</button>
   <button v-if="!error" type="button" class="primary-button" :disabled="!ready||saving" @click="shoot">{{ready?'拍照':'正在启动相机…'}}</button>
  </div>
 </dialog>
</template>
<style scoped>
dialog{background:#101723;color:white;border:none;border-radius:16px;padding:16px;width:min(94vw,560px);box-sizing:border-box}
dialog::backdrop{background:#060b14ed}
video{display:block;width:100%;height:calc(90vh - 145px);height:calc(90dvh - 145px);object-fit:contain;margin:12px 0;background:black}
div{display:flex;justify-content:center;gap:16px}
button{min-height:44px;min-width:96px}
</style>
