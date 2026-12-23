import type { PoseLandmarker } from '@mediapipe/tasks-vision'
import { isVisible, swapSides } from './imbalance'
import type { Frame, Landmark } from './imbalance'

export const MAX_VIDEO_SECONDS = 30
const sampleRate = 15
export const skeletonEdges = [[7,8],[11,12],[11,13],[13,15],[12,14],[14,16],[11,23],[12,24],[23,24],[23,25],[25,27],[27,29],[29,31],[27,31],[24,26],[26,28],[28,30],[30,32],[28,32]]
/** 화면에 관절선을 그릴 때 쓰는 좌표. 좌우가 뒤집힌 영상이면 관절 이름만 바로잡혀 있다. */
export type PoseTrack = { duration:number; frames:{ time:number; points:Landmark[] }[] }
export type AnalysisProgress = { percent?:number; label:string }
export class PoseError extends Error {
  readonly retryVideo:boolean
  constructor(message:string, retryVideo=false) { super(message);this.retryVideo=retryVideo }
}
export const visible = isVisible

function waitFor(video:HTMLVideoElement,event:string,signal?:AbortSignal,action?:()=>void) {
  return new Promise<void>((resolve,reject)=>{
    signal?.throwIfAborted()
    const timer=window.setTimeout(fail,12000)
    function cleanup(){window.clearTimeout(timer);video.removeEventListener(event,done);video.removeEventListener('error',fail);signal?.removeEventListener('abort',abort)}
    function done(){cleanup();resolve()}
    function fail(){cleanup();reject(new PoseError('영상을 읽을 수 없어요. 다른 MP4 또는 WebM 영상으로 다시 시도해 주세요.'))}
    function abort(){cleanup();reject(signal?.reason)}
    video.addEventListener(event,done,{once:true})
    video.addEventListener('error',fail,{once:true})
    signal?.addEventListener('abort',abort,{once:true})
    try {action?.()} catch {fail()}
  })
}
function release(video:HTMLVideoElement){video.removeAttribute('src');video.load()}
async function openVideo(url:string,signal?:AbortSignal) {
  const video=document.createElement('video')
  video.preload='auto';video.muted=true;video.playsInline=true
  try {
    await waitFor(video,'loadedmetadata',signal,()=>{video.src=url})
    // Some MediaRecorder WebM files omit duration from the container header.
    if (!Number.isFinite(video.duration) && video.duration===Infinity) {
      await waitFor(video,'seeked',signal,()=>{video.currentTime=Number.MAX_SAFE_INTEGER})
    }
    if (!video.videoWidth || !Number.isFinite(video.duration) || video.duration<=0) throw new PoseError('영상 길이를 확인할 수 없어요. 다른 파일을 선택하거나 다시 촬영해 주세요.')
    if (video.duration>MAX_VIDEO_SECONDS) throw new PoseError('영상은 최대 30초까지 올릴 수 있어요. 30초 이하로 잘라 다시 선택해 주세요.')
    return video
  } catch (error) {release(video);throw error}
}
export async function checkVideo(url:string,signal?:AbortSignal) {
  const video=await openVideo(url,signal)
  try {return video.duration} finally {release(video)}
}
let model:Uint8Array|undefined
async function loadDetector(runningMode:'IMAGE'|'VIDEO',signal:AbortSignal):Promise<PoseLandmarker> {
  const {FilesetResolver,PoseLandmarker}=await import('@mediapipe/tasks-vision')
  try {
    const wasm=await FilesetResolver.forVisionTasks('https://cdn.jsdelivr.net/npm/@mediapipe/tasks-vision@0.10.32/wasm')
    if(!model){
      const response=await fetch('https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task',{signal})
      if(!response.ok)throw new Error(String(response.status))
      model=new Uint8Array(await response.arrayBuffer())
    }
    signal.throwIfAborted()
    return await PoseLandmarker.createFromOptions(wasm,{baseOptions:{modelAssetBuffer:model,delegate:'CPU'},runningMode,numPoses:2,minPoseDetectionConfidence:.55,minPosePresenceConfidence:.55,minTrackingConfidence:.55})
  } catch(error) {
    if(signal.aborted)throw error
    throw new PoseError('자세 인식 모델을 불러오지 못했어요. 인터넷 연결을 확인하고 다시 시도해 주세요.')
  }
}
function canvasFor(video:HTMLVideoElement) {
  const canvas=document.createElement('canvas')
  const scale=Math.min(1,640/Math.max(video.videoWidth,video.videoHeight))
  canvas.width=Math.round(video.videoWidth*scale);canvas.height=Math.round(video.videoHeight*scale)
  const ctx=canvas.getContext('2d')
  if(!ctx)throw new PoseError('이 브라우저에서 영상을 분석할 수 없어요.')
  return {canvas,ctx}
}
async function show(video:HTMLVideoElement,time:number,signal:AbortSignal) {
  if(Math.abs(video.currentTime-time)>.001)await waitFor(video,'seeked',signal,()=>{video.currentTime=time})
  if(video.readyState<2)await waitFor(video,'loadeddata',signal)
}

/** 좌우 확인 단계에 보여줄 첫 장면과 두 어깨의 위치(0~1). */
export type FirstPose = { image:string; aspectRatio:number; left:{x:number;y:number}; right:{x:number;y:number} }
export async function readFirstPose(url:string,signal:AbortSignal):Promise<FirstPose> {
  const detector=await loadDetector('IMAGE',signal)
  try {
    const video=await openVideo(url,signal)
    try {
      const {canvas,ctx}=canvasFor(video)
      for(const time of [0,.5,1,1.5].filter(time=>time<video.duration)){
        await show(video,time,signal)
        ctx.drawImage(video,0,0,canvas.width,canvas.height)
        const points=detector.detect(canvas).landmarks[0]
        if(points&&visible(points[11])&&visible(points[12]))return {image:canvas.toDataURL('image/jpeg',.82),aspectRatio:canvas.width/canvas.height,left:points[11],right:points[12]}
      }
      throw new PoseError('영상 앞부분에서 사람을 찾지 못했어요. 어깨부터 발목까지 나오는 영상으로 다시 준비해 주세요.',true)
    } finally {release(video)}
  } finally {detector.close()}
}

/** 샘플링한 모든 프레임을 돌려준다. 인식에 실패한 프레임도 landmarks: null로 남긴다. */
export async function readPoses(url:string,mirrored:boolean,progress:(p:AnalysisProgress)=>void,signal:AbortSignal) {
  progress({percent:0,label:'자세 인식 준비 중'})
  const detector=await loadDetector('VIDEO',signal)
  try {
    const video=await openVideo(url,signal)
    try {
      const {canvas,ctx}=canvasFor(video), count=Math.ceil(video.duration*sampleRate), frames:Frame[]=[]
      for(let i=0;i<count;i++){
        signal.throwIfAborted()
        await show(video,i/sampleRate,signal)
        ctx.drawImage(video,0,0,canvas.width,canvas.height)
        const timeMs=Math.round(i*1000/sampleRate)
        const {landmarks}=detector.detectForVideo(canvas,timeMs)
        frames.push({timeMs,landmarks:landmarks[0]??null,people:landmarks.length})
        if(i%4===0||i===count-1){
          progress({percent:Math.round(100*(i+1)/count),label:'영상에서 관절을 찾는 중'})
          await new Promise<void>(resolve=>window.setTimeout(resolve,0))
        }
      }
      const track:PoseTrack={duration:video.duration,frames:frames.flatMap(f=>f.landmarks?[{time:f.timeMs/1000,points:mirrored?swapSides(f.landmarks):f.landmarks}]:[])}
      return {frames,track,width:video.videoWidth,height:video.videoHeight}
    } finally {release(video)}
  } finally {detector.close()}
}
