// 체험 모드의 상태와 타이머. 서버 없이 코치와 회원의 반응까지 이 브라우저에서 흉내 내요.
import { useEffect, useRef, useState } from 'react'
import { listAnalyses, sampleOf } from './analysis-api'
import { exerciseNames } from './imbalance'
import type { Analysis, AnalysisSummary } from './imbalance'
import { coachList, coaches, ended, memberName, noText, openCall } from './model'
import type { AutoMatch, CallRequest, CallStatus, CallStatusOfCoach, Clip, Coach, Coaching, Member, Message, Report, Thread, TrainerRequest } from './model'
import type { Store } from './store'

const ASSIGN_MS = 30_000, MATCH_MS = 180_000, READY_MS = 5*60_000, DIRECT_MS = 7*24*60*60_000
const minutesAgo = (n:number) => new Date(Date.now()-n*60000).toISOString()
// 회원이 메시지를 보낸 뒤의 대화. 첫 질문이면 요청이 되고, 답변 횟수는 이때의 코치 설정으로 정해져요. 종료 제안은 사라져요.
function memberSays(t:Thread,message:Omit<Message,'senderRole'>):Thread {
  const first=t.status==='DRAFT'
  return {...t,closeRequestedAt:undefined,lastMessageAt:new Date().toISOString(),answerLimit:first?coaches[t.coach].feedbackAnswerLimit:t.answerLimit,status:first||t.status==='REQUESTED'?'REQUESTED':'WAITING_ANSWER',messages:[...t.messages,{...message,senderRole:'MEMBER'}]}
}
const squatClip:Clip={name:'스쿼트 예시 영상'}
const starterThreads:Thread[]=[
  {id:0,coach:0,lastMessageAt:minutesAgo(1500),status:'ANSWERED',answerLimit:3,messages:[{senderRole:'MEMBER',text:'스쿼트할 때 무릎 방향이 맞는지 봐주실 수 있나요?',clip:squatClip},{senderRole:'TRAINER',text:'최저점에서 발끝과 무릎이 같은 방향인지 확인해 보세요.',target:{clip:squatClip,timeMs:7000}}]},
  {id:1,coach:1,lastMessageAt:minutesAgo(5800),status:'CLOSED',closeReason:'MEMBER_AGREED',answerLimit:3,messages:[{senderRole:'MEMBER',text:'벤치프레스 할 때 어깨가 불안정한 느낌이에요.'},{senderRole:'TRAINER',text:'벤치프레스에서 어깨를 안정적으로 유지해 보세요.'}]},
  ...coachList().flatMap((c):Thread[]=>{
    const i=c.id
    const [exercise,other]=c.specialties, result=sampleOf(exercise), squat=exercise==='SQUAT', answerLimit=c.feedbackAnswerLimit
    const names=[['이준호','송다은','임재현'],['오민재','서예린','장우진'],['강태호','조은서','권도현'],['백지안','노윤아','신하늘']][i]
    return [
      {id:100+i*10,coach:i,member:names[0],lastMessageAt:minutesAgo(47),status:'WAITING_ANSWER',answerLimit,messages:[{senderRole:'MEMBER',text:squat?'앉을 때 오른쪽으로 쏠리는 느낌이 있어요. 어디부터 고치면 좋을까요?':'측정 결과를 보고 어디부터 신경 쓰면 좋을지 궁금해요.',result:{...result,pain:squat?{part:'KNEE',level:4,timing:'DURING'}:null},clip:squat?{name:'스쿼트 예시 영상'}:undefined}]},
      {id:101+i*10,coach:i,member:names[1],lastMessageAt:minutesAgo(12),status:'REQUESTED',answerLimit,messages:[{senderRole:'MEMBER',text:`${exerciseNames[exercise]}를 시작한 지 두 달 됐어요. 지금 자세로 무게를 올려도 되는지 봐주세요.`,result,clip:squat?{name:'스쿼트 예시 영상'}:undefined}]},
      {id:102+i*10,coach:i,member:names[2],lastMessageAt:minutesAgo(4400),status:'CLOSED',closeReason:'MEMBER_ENDED',answerLimit,review:{rating:5,text:'짧은 질문이었는데도 자세히 알려 주셨어요.'},messages:[{senderRole:'MEMBER',text:`${exerciseNames[other]} 준비 자세를 어떻게 잡으면 좋을까요?`},{senderRole:'TRAINER',text:'발 위치를 먼저 정하고, 숨을 채운 뒤에 시작해 보세요.'}]},
    ]
  }),
]
function trainerRequests(coach:number,threads:Thread[],calls:CallRequest[]):TrainerRequest[] {
  // 취소, 만료, 시간 초과로 끝난 것은 요청함에 나오지 않아요.
  const chats=threads.filter(t=>t.coach===coach&&!['DRAFT','CANCELED'].includes(t.status)).map((t):TrainerRequest=>({answerLimit:t.answerLimit,key:`chat${t.id}`,kind:'FEEDBACK',id:t.id,member:memberName(t),requestedAt:t.lastMessageAt,text:t.messages[0].text||noText.FEEDBACK,result:t.messages.find(m=>m.result)?.result,messages:t.messages,status:t.status==='REQUESTED'?'NEW':t.status==='DECLINED'?'DECLINED':'ACCEPTED'}))
  const status={WAITING:'NEW',TRAINER_READY:'READY',ACCEPTED:'ACCEPTED',DECLINED:'DECLINED'} as const
  const live=calls.filter(c=>c.coach===coach).flatMap((c):TrainerRequest[]=>{
    if(!(c.status in status))return []
    const kind=c.mode==='AUTO'?'AUTO_CALL':'DIRECT_CALL'
    return [{key:`call${c.id}`,kind,id:c.id,member:memberName(c),requestedAt:c.at,text:c.text||noText[kind],result:c.result,status:status[c.status as keyof typeof status],expiresAt:c.readyUntil??c.expiresAt,before:c.before}]
  })
  return [...chats,...live].sort((a,b)=>b.requestedAt.localeCompare(a.requestedAt))
}
const demoCalls = ():CallRequest[] => coachList().map(c=>({id:900+c.id,mode:'DIRECT',coach:c.id,member:['최유진','문태경','하은별','고은찬'][c.id],at:minutesAgo(38),text:`${exerciseNames[c.specialties[0]]} 자세를 직접 보면서 배우고 싶어요. 가능하실 때 알려 주세요.`,result:sampleOf(c.specialties[0]),status:'WAITING',expiresAt:Date.now()+DIRECT_MS-38*60000}))
const demoHistory = ():Coaching[] => [{id:0,coach:0,duration:720,endedAt:minutesAgo(4300)},...coachList().flatMap(({id:i}):Coaching[]=>[{id:-10-i,coach:i,member:['임재현','장우진','권도현','신하늘'][i],duration:868,endedAt:minutesAgo(1600),review:{rating:5,text:'앉는 깊이를 바로바로 잡아 주셔서 이해가 쉬웠어요.'}},{id:-20-i,coach:i,member:['한서준','유다인','남기훈','최하은'][i],duration:905,endedAt:minutesAgo(3100)}])]

// 회원이 지금 하고 있는 자동 매칭이나 통화
type Live = {stage:'matching';request:AutoMatch;queue:number[]}|{stage:'call';coach:number;result?:Analysis;since:number}

export function useDemoStore(): Store {
  const [user,setUser]=useState<Member>()
  const [reports,setReports]=useState<AnalysisSummary[]>([]),[threads,setThreads]=useState(starterThreads)
  const [history,setHistory]=useState<Coaching[]>(demoHistory),[lastCall,setLastCall]=useState<Coaching>()
  const [calls,setCalls]=useState(demoCalls),[live,setLive]=useState<Live>()
  // 바로 매칭: 지금 물어보는 순서, 수락 여부, 전체 시간 초과, 답을 기다리는 기한
  const [progress,setProgress]=useState({index:0,accepted:false,late:false,until:0})
  // 트레이너: 알림, 통화 상대
  const [ringing,setRinging]=useState<string>(),[peer,setPeer]=useState<TrainerRequest&{since:number}>(),[,refresh]=useState(0)
  const trainer=user?.role==='트레이너'?user.coach??0:undefined
  const readying=calls.find(c=>c.coach===trainer&&c.status==='TRAINER_READY')
  const online=trainer!==undefined&&(readying?.before??coaches[trainer].callStatus)!=='OFFLINE'
  const requests=trainer===undefined?[]:trainerRequests(trainer,threads,calls), fresh=requests.filter(q=>q.status==='NEW'), mine=threads.filter(t=>!t.member), myCalls=calls.filter(c=>!c.member)
  const alarm=peer?undefined:fresh.find(q=>q.key===ringing)
  // 다른 회원의 답이나 자동 매칭을 기다리는 동안에는 '지금 가능'을 또 누를 수 없어요(TRAINER_BUSY).
  const busy=!!readying||!!peer||calls.some(c=>c.coach===trainer&&c.mode==='AUTO'&&c.status==='WAITING')
  function updateCoach(id:number,patch:Partial<Coach>){Object.assign(coaches[id],patch);refresh(n=>n+1)}
  function patchCall(id:number,patch:Partial<CallRequest>){setCalls(prev=>prev.map(c=>c.id===id?{...c,...patch}:c))}
  function setOnline(on:boolean){if(trainer===undefined)return;const callStatus=on?'AVAILABLE':'OFFLINE';if(readying)patchCall(readying.id,{before:callStatus});else updateCoach(trainer,{callStatus})}
  // '지금 가능'을 알리면 회원이 답할 때까지 코치는 통화 중으로 보여요.
  function makeReady(c:CallRequest){patchCall(c.id,{status:'TRAINER_READY',readyUntil:Date.now()+READY_MS,before:coaches[c.coach].callStatus,answered:true,hushed:false});updateCoach(c.coach,{callStatus:'BUSY'})}
  function leaveReady(c:CallRequest,status:CallStatus){if(c.status==='TRAINER_READY')updateCoach(c.coach,{callStatus:c.before??'OFFLINE'});patchCall(c.id,{status,readyUntil:undefined,before:undefined})}
  // 기한이 지난 요청을 정리해요. 서버 모드에서는 서버가 처리해요.
  const overdue=useRef(()=>{})
  overdue.current=()=>{const now=Date.now();for(const c of calls){if(c.status==='TRAINER_READY'&&now>=(c.readyUntil??0))leaveReady(c,now>=c.expiresAt?'EXPIRED':'WAITING');else if(c.status==='WAITING'&&now>=c.expiresAt)patchCall(c.id,{status:c.mode==='AUTO'?'TIMED_OUT':'EXPIRED'})}}
  useEffect(()=>{const timer=window.setInterval(()=>overdue.current(),1000);return ()=>window.clearInterval(timer)},[])

  const latest=useRef({makeReady,startPeer});latest.current={makeReady,startPeer}
  // 회원이 남긴 요청에 잠시 뒤 코치가 '지금 가능'을 알려요.
  const asking=myCalls.find(c=>c.status==='WAITING'&&!c.answered&&!coaches[c.coach].callStatus.startsWith('BUSY'))
  useEffect(()=>{if(trainer!==undefined||!asking)return;const timer=window.setTimeout(()=>latest.current.makeReady(asking),8000);return ()=>window.clearTimeout(timer)},[trainer,asking?.id])
  // 예시 회원은 코치의 '지금 가능'에 잠시 뒤 응해요.
  const replying=readying?.member?readying:undefined
  useEffect(()=>{
    if(!replying)return
    const timer=window.setTimeout(()=>{const q=trainerRequests(replying.coach,[],[replying])[0];patchCall(replying.id,{status:'ACCEPTED',readyUntil:undefined});latest.current.startPeer(q,replying.before??'OFFLINE')},4000)
    return ()=>window.clearTimeout(timer)
  },[replying?.id])
  // 트레이너로 로그인하면 바로 통화 요청이, 조금 더 지나 피드백 요청이 들어와요.
  const called=calls.some(c=>c.coach===trainer&&c.mode==='AUTO'), asked=threads.some(t=>t.coach===trainer&&t.id===109+(trainer??0)*10), free=trainer!==undefined&&coaches[trainer].callStatus==='AVAILABLE'
  useEffect(()=>{
    if(trainer===undefined||!free||called)return
    const timer=window.setTimeout(()=>{const id=Date.now(), exercise=coaches[trainer].specialties[0];setCalls(prev=>[{id,mode:'AUTO',coach:trainer,member:['정민규','안소희','류지호','홍세아'][trainer],at:new Date().toISOString(),text:`지금 헬스장이에요. ${exerciseNames[exercise]} 자세를 실시간으로 봐주실 수 있나요?`,result:sampleOf(exercise),status:'WAITING',expiresAt:id+ASSIGN_MS},...prev]);setRinging(`call${id}`)},5000)
    return ()=>window.clearTimeout(timer)
  },[trainer,free,called])
  useEffect(()=>{
    if(trainer===undefined||!called||asked||alarm||peer)return
    const timer=window.setTimeout(()=>{const id=109+trainer*10, {specialties,feedbackAnswerLimit}=coaches[trainer];setThreads(prev=>[{id,coach:trainer,member:['박시우','김나래','이도현','전유리'][trainer],lastMessageAt:new Date().toISOString(),status:'REQUESTED',answerLimit:feedbackAnswerLimit,messages:[{senderRole:'MEMBER',text:'측정 결과를 보냈어요. 다음 운동 전에 확인할 점이 있을까요?',result:sampleOf(specialties[1]??specialties[0])}]},...prev]);setRinging(`chat${id}`)},25000)
    return ()=>window.clearTimeout(timer)
  },[trainer,called,asked,!!alarm,!!peer])
  // 예시 회원은 종료 제안을 받고 잠시 뒤 동의해요. 이 브라우저에서 체험하는 회원은 직접 골라요.
  const agreeing=threads.find(t=>t.member&&t.closeRequestedAt)?.id
  useEffect(()=>{
    if(agreeing===undefined)return
    const timer=window.setTimeout(()=>setThreads(prev=>prev.map(t=>t.id===agreeing&&t.closeRequestedAt?{...t,closeRequestedAt:undefined,status:'CLOSED',closeReason:'MEMBER_AGREED'}:t)),4000)
    return ()=>window.clearTimeout(timer)
  },[agreeing])

  /* 트레이너 */
  function startPeer(q:TrainerRequest,before:CallStatusOfCoach){setRinging(undefined);setPeer({...q,before,since:Date.now()});if(trainer!==undefined)updateCoach(trainer,{callStatus:'BUSY'})}
  function endPeer(){
    if(!peer||trainer===undefined)return
    setHistory(prev=>[{id:Date.now(),coach:trainer,member:peer.member,duration:Math.floor((Date.now()-peer.since)/1000),endedAt:new Date().toISOString()},...prev])
    setPeer(undefined);updateCoach(trainer,{callStatus:peer.before??'AVAILABLE'})
  }

  /* 회원의 바로 매칭: 한 코치에게 30초씩 물어보고, 거절하거나 답이 없으면 다음 코치로 넘어가요. 다음 코치가 없거나 3분이 지나면 끝나요. */
  const match=live?.stage==='matching'?live:undefined
  const {index,accepted,late}=progress, asked_=match?.queue[index], over=!!match&&(late||asked_===undefined)
  function connect(id:number,result?:Analysis){setLive({stage:'call',coach:id,result,since:Date.now()})}
  const done=useRef(connect);done.current=connect
  useEffect(()=>{if(!match||accepted)return;const timer=window.setTimeout(()=>setProgress(p=>({...p,late:true})),MATCH_MS);return ()=>window.clearTimeout(timer)},[!!match,accepted])
  useEffect(()=>{
    if(!match||over||accepted)return
    setProgress(p=>({...p,until:Date.now()+ASSIGN_MS}))
    const next=()=>setProgress(p=>({...p,index:index+1}))
    const timers=[window.setTimeout(next,ASSIGN_MS)]
    // 체험용: 첫 코치는 거절하고 다음 코치가 수락해요. 코치가 한 명뿐이면 바로 수락해요.
    timers.push(window.setTimeout(index===0&&match.queue.length>1?next:()=>setProgress(p=>({...p,accepted:true})),4500))
    return ()=>timers.forEach(t=>window.clearTimeout(t))
  },[!!match,index,over,accepted])
  useEffect(()=>{if(!match||!accepted||asked_===undefined)return;const timer=window.setTimeout(()=>done.current(asked_,match.request.result),1600);return ()=>window.clearTimeout(timer)},[!!match,accepted,asked_])

  useEffect(()=>{listAnalyses().then(items=>setReports(prev=>[...prev,...items.filter(i=>!prev.some(p=>p.id===i.id))]),()=>{})},[user])

  function change(t:Thread){setThreads(prev=>prev.some(x=>x.id===t.id)?prev.map(x=>x.id===t.id?t:x):[t,...prev])}
  const close=(t:Thread,closeReason:Thread['closeReason'])=>change({...t,closeRequestedAt:undefined,status:'CLOSED',closeReason})

  return {
    user, userId: user?(user.coach??-1):undefined, restoring:false, notice:'',
    signIn: async ({name,role,coach})=>{const member={name,role,coach};setUser(member);setRinging(undefined);return member},
    signOut: async ()=>{endPeer();setUser(undefined);setRinging(undefined)},
    verify: async ()=>{},

    reports, addReport: summary=>setReports(prev=>[summary,...prev.filter(x=>x.id!==summary.id)]), reportsError:'',
    trainersLoading:false, trainersError:'', reloadTrainers:()=>{}, profileLoading:false, profileError:'', reloadProfile:()=>{},
    online, setOnline: async on=>setOnline(on),
    saveProfile: async patch=>{if(trainer!==undefined)updateCoach(trainer,patch)},

    myThreads:mine, trainerThreads:threads.filter(t=>t.coach===trainer), chatError:'',
    // 진행 중인 대화가 있으면 그 대화를 열고, 없으면 첫 질문을 쓰는 칸을 열어요. 측정 결과를 넘기면 바로 요청해요.
    openChat: async (id,result)=>{
      const existing=mine.find(t=>t.coach===id&&!ended(t))
      const thread:Thread=existing??{id:Date.now(),coach:id,lastMessageAt:new Date().toISOString(),status:'DRAFT',answerLimit:coaches[id].feedbackAnswerLimit,messages:[]}
      const next=result&&!thread.messages.some(m=>m.result?.id===result.id)?memberSays(thread,{text:'좌우 불균형 측정 결과를 확인해 주세요.',result}):thread
      // 쓰다 만 요청은 하나만 남겨요.
      setThreads(prev=>[next,...prev.filter(t=>t.id!==next.id&&t.status!=='DRAFT')])
      return next.id
    },
    discardDraft: thread=>setThreads(prev=>prev.filter(x=>x.id!==thread.id)),
    sendMessage: async (thread,{text,clip,result})=>{change(memberSays(thread,{text,clip,result}));return thread.id},
    sendAnswer: async (thread,{text,target})=>{
      const last=thread.answerLimit-thread.messages.filter(m=>m.senderRole==='TRAINER').length<=1
      change({...thread,closeRequestedAt:undefined,...(last?{status:'CLOSED',closeReason:'LIMIT_REACHED'}:{status:'ANSWERED'}),messages:[...thread.messages,{senderRole:'TRAINER',text,target}]})
    },
    cancelThread: async t=>change({...t,status:'CANCELED'}),
    endThread: async t=>close(t,'MEMBER_ENDED'),
    proposeClose: async t=>change({...t,closeRequestedAt:new Date().toISOString()}),
    answerClose: async (t,agree)=>agree?close(t,'MEMBER_AGREED'):change({...t,closeRequestedAt:undefined}),
    reviewThread: async (t,review)=>change({...t,review}),
    loadThread:()=>{}, reloadVideo:()=>{},

    myCalls, requests, busy, ringing:alarm?.key, dismissAlarm:()=>setRinging(undefined),
    matching: match&&{sport:match.request.sport,result:match.request.result,coach:asked_,tried:match.queue.slice(0,index+1),accepted,over,until:progress.until,untilLabel:'답을 기다리는 시간'},
    call: trainer!==undefined?(peer&&{id:peer.since,coach:trainer,member:peer.member,result:peer.result}):(live?.stage==='call'?{id:live.since,coach:live.coach,result:live.result}:undefined),
    lastCall, history:history.filter(h=>!h.member), trainerHistory:history.filter(h=>h.coach===trainer), callsError:'',
    submitCall: async ({coach,sport,text,result})=>{
      if(coach===undefined){
        const queue=coachList().filter(c=>c.callStatus==='AVAILABLE'&&(!sport||c.specialties.includes(sport))).map(c=>c.id)
        setProgress({index:0,accepted:false,late:false,until:Date.now()+ASSIGN_MS});setLive({stage:'matching',request:{sport,text,result},queue})
        return
      }
      const id=Date.now()
      setCalls(prev=>[{id,mode:'DIRECT',coach,at:new Date().toISOString(),text,result,status:'WAITING',expiresAt:id+DIRECT_MS},...prev])
    },
    cancelCall: async c=>leaveReady(c,'CANCELED'),
    startCall: async c=>{leaveReady(c,'ACCEPTED');connect(c.coach,c.result)},
    snoozeCall: c=>patchCall(c.id,{hushed:true}),
    leaveMatching: async ()=>setLive(prev=>prev?.stage==='matching'?undefined:prev),
    endCall: async ()=>{
      if(trainer!==undefined)return endPeer()
      if(live?.stage!=='call')return
      const entry={id:Date.now(),coach:live.coach,duration:Math.floor((Date.now()-live.since)/1000),endedAt:new Date().toISOString()}
      setLastCall(entry);setHistory(prev=>[entry,...prev]);setLive(undefined)
    },
    reviewCall: async ({id},review)=>{const save=(c:Coaching)=>c.id===id?{...c,review}:c;setHistory(prev=>prev.map(save));setLastCall(prev=>prev&&save(prev))},
    failCall: ()=>{},
    answerRequest: async (q,accept)=>{
      if(q.kind==='FEEDBACK'){
        setThreads(prev=>prev.map(t=>t.id===q.id&&t.status==='REQUESTED'?{...t,status:accept?'WAITING_ANSWER':'DECLINED'}:t))
        return
      }
      const request=calls.find(c=>c.id===q.id)
      if(!request||!openCall(request))return
      if(!accept)leaveReady(request,'DECLINED')
      else if(q.kind==='AUTO_CALL'){patchCall(q.id,{status:'ACCEPTED'});startPeer(q,'AVAILABLE')}
      else if(!busy)makeReady(request)
    },
  }
}
