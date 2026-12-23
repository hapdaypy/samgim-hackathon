import type { HandLandmarker, PoseLandmarker } from '@mediapipe/tasks-vision'
import { handsToLandmarks, isVisible, swapSides } from './imbalance'
import type { Exercise, Frame, Landmark } from './imbalance'

export const MAX_VIDEO_SECONDS = 30
const sampleRate = 15
const peopleCheckEvery = 5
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
const modelUrls = {
  lite:'https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task',
  full:'https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_full/float16/1/pose_landmarker_full.task',
  hand:'https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task',
}
const models:Partial<Record<keyof typeof modelUrls,Uint8Array>> = {}
async function loadModel(name:keyof typeof modelUrls,signal:AbortSignal) {
  const vision=await import('@mediapipe/tasks-vision')
  const wasm=await vision.FilesetResolver.forVisionTasks('https://cdn.jsdelivr.net/npm/@mediapipe/tasks-vision@0.10.32/wasm')
  if(!models[name]){
    const response=await fetch(modelUrls[name],{signal})
    if(!response.ok)throw new Error(String(response.status))
    models[name]=new Uint8Array(await response.arrayBuffer())
  }
  signal.throwIfAborted()
  return {vision,wasm,baseOptions:{modelAssetBuffer:models[name],delegate:'CPU' as const}}
}
async function loading<T>(signal:AbortSignal,load:()=>Promise<T>) {
  try {return await load()} catch(error) {
    if(signal.aborted)throw error
    throw new PoseError('자세 인식 모델을 불러오지 못했어요. 인터넷 연결을 확인하고 다시 시도해 주세요.')
  }
}
const loadDetector=(runningMode:'IMAGE'|'VIDEO',signal:AbortSignal,name:'lite'|'full'='lite',numPoses=2):Promise<PoseLandmarker>=>loading(signal,async()=>{
  const {vision,wasm,baseOptions}=await loadModel(name,signal)
  return vision.PoseLandmarker.createFromOptions(wasm,{baseOptions,runningMode,numPoses,minPoseDetectionConfidence:.55,minPosePresenceConfidence:.55,minTrackingConfidence:.55})
})
// 손이 셋 이상 보이면 다른 사람이 있는 것이라 네 개까지 찾는다.
const loadHands=(runningMode:'IMAGE'|'VIDEO',signal:AbortSignal):Promise<HandLandmarker>=>loading(signal,async()=>{
  const {vision,wasm,baseOptions}=await loadModel('hand',signal)
  return vision.HandLandmarker.createFromOptions(wasm,{baseOptions,runningMode,numHands:4,minHandDetectionConfidence:.3,minHandPresenceConfidence:.3,minTrackingConfidence:.3})
})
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
/** 다음에 화면에 나올 장면의 실제 시각. 브라우저가 알려 주지 않으면 undefined. */
function nextFrameTime(video:HTMLVideoElement) {
  return new Promise<number|undefined>(resolve=>{
    const id=video.requestVideoFrameCallback((_,frame)=>{window.clearTimeout(timer);resolve(frame.mediaTime)})
    const timer=window.setTimeout(()=>{video.cancelVideoFrameCallback(id);resolve(undefined)},150)
  })
}

/** 좌우 확인 단계에 보여줄 첫 장면과 두 어깨(벤치프레스는 두 손목)의 위치(0~1). */
export type FirstPose = { image:string; aspectRatio:number; left:{x:number;y:number}; right:{x:number;y:number} }
export async function readFirstPose(url:string,exercise:Exercise,signal:AbortSignal):Promise<FirstPose> {
  const bench=exercise==='BENCH_PRESS'
  const pose=bench?undefined:await loadDetector('IMAGE',signal), hands=bench?await loadHands('IMAGE',signal):undefined
  try {
    const video=await openVideo(url,signal)
    try {
      const {canvas,ctx}=canvasFor(video)
      for(const time of [0,.5,1,1.5].filter(time=>time<video.duration)){
        await show(video,time,signal)
        ctx.drawImage(video,0,0,canvas.width,canvas.height)
        const points=hands?handsToLandmarks([hands.detect(canvas).landmarks.map(hand=>hand[0])])[0]:pose!.detect(canvas).landmarks[0]
        const left=points?.[bench?15:11], right=points?.[bench?16:12]
        if(left&&right&&visible(left)&&visible(right))return {image:canvas.toDataURL('image/jpeg',.82),aspectRatio:canvas.width/canvas.height,left,right}
      }
      throw new PoseError(bench?'영상 앞부분에서 양손을 찾지 못했어요. 머리 쪽에서 양손이 모두 나오게 찍은 영상으로 다시 준비해 주세요.':'영상 앞부분에서 사람을 찾지 못했어요. 어깨부터 발목까지 나오는 영상으로 다시 준비해 주세요.',true)
    } finally {release(video)}
  } finally {pose?.close();hands?.close()}
}

/** 장면 하나를 읽는 방법. 종목마다 쓰는 모델이 다르다. */
type Reader = { read:(canvas:HTMLCanvasElement,index:number,timeMs:number)=>void; frames:()=>Frame[]; close:()=>void }
async function squatReader(signal:AbortSignal):Promise<Reader> {
  const detector=await loadDetector('VIDEO',signal), frames:Frame[]=[]
  return {
    read(canvas,_,timeMs){const {landmarks}=detector.detectForVideo(canvas,timeMs);frames.push({timeMs,landmarks:landmarks[0]??null,people:landmarks.length})},
    frames:()=>frames, close:()=>detector.close(),
  }
}
// 두 명을 찾게 하면 한 명만 있을 때 추적이 끊겨 깊이 숙인 자세를 놓친다. 한 명만 추적하고 사람 수는 따로 센다.
async function deadliftReader(signal:AbortSignal):Promise<Reader> {
  const detector=await loadDetector('VIDEO',signal,'full',1), frames:Frame[]=[]
  let counter:PoseLandmarker
  try {counter=await loadDetector('IMAGE',signal,'full')} catch(error) {detector.close();throw error}
  let people=0
  return {
    read(canvas,index,timeMs){
      if(index%peopleCheckEvery===0)people=counter.detect(canvas).landmarks.length
      frames.push({timeMs,landmarks:detector.detectForVideo(canvas,timeMs).landmarks[0]??null,people})
    },
    frames:()=>frames, close(){detector.close();counter.close()},
  }
}
async function benchReader(signal:AbortSignal):Promise<Reader> {
  const detector=await loadHands('VIDEO',signal), found:{timeMs:number;hands:Landmark[]}[]=[]
  return {
    read(canvas,_,timeMs){found.push({timeMs,hands:detector.detectForVideo(canvas,timeMs).landmarks.map(hand=>hand[0])})},
    frames(){const landmarks=handsToLandmarks(found.map(f=>f.hands));return found.map(({timeMs,hands},i)=>({timeMs,landmarks:landmarks[i],people:hands.length>2?2:1}))},
    close:()=>detector.close(),
  }
}
const readers:Record<Exercise,(signal:AbortSignal)=>Promise<Reader>> = {SQUAT:squatReader,DEADLIFT:deadliftReader,BENCH_PRESS:benchReader}

/** 샘플링한 모든 프레임을 돌려준다. 인식에 실패한 프레임도 landmarks: null로 남긴다. */
export async function readPoses(url:string,exercise:Exercise,mirrored:boolean,progress:(p:AnalysisProgress)=>void,signal:AbortSignal) {
  progress({percent:0,label:'자세 인식 준비 중'})
  const reader=await readers[exercise](signal)
  try {
    const video=await openVideo(url,signal)
    try {
      const {canvas,ctx}=canvasFor(video), count=Math.ceil(video.duration*sampleRate)
      // 영상을 어느 시점으로 옮기면 그보다 조금 앞선 장면이 나와요. 관절선이 늦지 않게 장면의 실제 시각을 남겨요.
      const shownAt=new Map<number,number>()
      let missed='requestVideoFrameCallback' in video?0:Infinity
      for(let i=0;i<count;i++){
        signal.throwIfAborted()
        const time=i/sampleRate, timeMs=Math.round(time*1000)
        // 화면을 가려 두면 장면 시각이 오지 않아요. 세 번 이어서 안 오면 더 기다리지 않아요.
        const shown=i>0&&missed<3?nextFrameTime(video):undefined
        await show(video,time,signal)
        const at=await shown
        if(shown)missed=at===undefined?missed+1:0
        if(at!==undefined)shownAt.set(timeMs,at)
        ctx.drawImage(video,0,0,canvas.width,canvas.height)
        reader.read(canvas,i,timeMs)
        if(i%4===0||i===count-1){
          progress({percent:Math.round(100*(i+1)/count),label:'영상에서 관절을 찾는 중'})
          await new Promise<void>(resolve=>window.setTimeout(resolve,0))
        }
      }
      const frames=reader.frames()
      const track:PoseTrack={duration:video.duration,frames:frames.flatMap(f=>f.landmarks?[{time:shownAt.get(f.timeMs)??f.timeMs/1000,points:mirrored?swapSides(f.landmarks):f.landmarks}]:[])}
      return {frames,track,width:video.videoWidth,height:video.videoHeight}
    } finally {release(video)}
  } finally {reader.close()}
}
