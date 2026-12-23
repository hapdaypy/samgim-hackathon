import { useEffect, useId, useRef, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { checkVideo, MAX_VIDEO_SECONDS, PoseError, readFirstPose, readPoses, skeletonEdges, visible } from './pose-analysis'
import type { AnalysisProgress, FirstPose, PoseTrack } from './pose-analysis'
import { analyzeExercise, describe, directionNames, exerciseNames, exercisePlan, levelNames, metricNames, painParts, painTimings, phaseName, summarize, thresholds, toRequest, valueText } from './imbalance'
import type { Analysis, AnalysisSummary, Direction, Exercise, Issue, Level, Measurement, Pain, PainPart, PainTiming, Problem } from './imbalance'
import { ApiError, createAnalysis, getAnalysis, isDemo, isSample, listAnalyses, sampleOf } from './analysis-api'
import { acceptLabel, allCoaches, answering, answers, answersLeft, approved, callReviewable, callStatusNames, clipSeconds, coaches, coachList, creditCost, creditText, ended, kindLabel, memberName, needsReply, openCall, priceMissing, refunded, requestLabel, reviewable, sameClip, sportText, threadLabel } from './model'
import type { ActiveCall, AnalysisRef, AutoMatch, CallDraft, CallRequest, CallStatus, Clip, Coach, Coaching, Matching as MatchingView, Member, Report, Review, Thread, TrainerRequest } from './model'
import type { AnswerDraft, MessageDraft, SendOptions, SignInValues } from './store'
import { ago, Avatar, Button, dateText, Empty, field, Icon, MemberBadge, photoProblem, section, SectionTitle, Status, Title } from './ui'
import type { IconName } from './ui'
import { AdminAccounts, adminNav, AdminReports, AdminTrainers } from './admin'
import type { AdminPage } from './admin'
import { ApprovalPage } from './approval'
import { Footer } from './footer'
import { Consent } from './policy'
import { INQUIRY_FORM } from './links'
import { CreditButton, CreditContext, CreditCost, CreditDialog, CreditHistory, EarningsPage, useShortage } from './credit'
import { ReportButton, ReportContext, ReportDialog } from './support'
import type { ReportTarget } from './admin-model'
import { useDemoStore } from './demo-store'
import { useServerStore } from './server/store'
import { LiveVideo, useLiveCall } from './server/call-screen'
import { useAttached } from './use-attached'
import { errorText, useAction } from './use-action'

const measurementTitle = '불균형 측정'
const nav = [{ id: 'home', label: '홈', icon: 'home' }, { id: 'analysis', label: measurementTitle, icon: 'scan' }, { id: 'trainers', label: '트레이너', icon: 'people' }, { id: 'chat', label: '피드백 채팅', icon: 'chat' }, { id: 'profile', label: '마이페이지', icon: 'user' }] as const
// 모은 크레딧은 서버 API가 아직 없어서 체험 모드에만 있어요.
const trainerNav = [{ id: 'studio', label: '요청함', icon: 'inbox' }, { id: 'replies', label: '채팅', icon: 'chat' }, { id: 'calls', label: '영상통화', icon: 'video' }, ...(isDemo ? [{ id: 'earnings', label: '크레딧', icon: 'coin' }] as const : []), { id: 'settings', label: '프로필', icon: 'user' }] as const
const waitingNav = [{ id: 'studio', label: '승인 상태', icon: 'clock' }, { id: 'settings', label: '프로필', icon: 'user' }] as const
type Page = AdminPage | 'admin' | typeof nav[number]['id'] | typeof trainerNav[number]['id'] | 'result' | 'trainer' | 'matching' | 'call' | 'summary' | 'studio' | 'auth'
type Go = (page: Page) => void
// 관리자 화면은 서버 API가 아직 없어서 체험 모드에서만 열려요.
const pageIds: string[] = [...(isDemo ? ['admin', ...adminNav.map(x => x.id)] : []), ...nav.map(x => x.id), ...trainerNav.map(x => x.id), 'result', 'trainer', 'matching', 'call', 'summary', 'studio', 'auth']
const currentPage = () => { const hash = window.location.hash.slice(1); return (pageIds.includes(hash) ? hash : 'home') as Page }
const exercises = Object.keys(exerciseNames) as Exercise[]
const sports = exercises.map(e => exerciseNames[e])
const money = (value: number) => `${value.toLocaleString('ko-KR')}원`
// 체험 모드에서는 가격을 크레딧으로 보여줘요.
const priceText = (won: number) => !isDemo ? money(won) : won ? creditText(won) : '무료'
const priceNotice = isDemo ? '요청할 때 크레딧을 쓰고, 거절되거나 취소하면 돌려받아요.' : '가격은 안내용이에요. 이 앱에서는 결제하지 않아요.'
const timeLabel = (seconds: number) => `${Math.floor(seconds / 60).toString().padStart(2, '0')}:${Math.floor(seconds % 60).toString().padStart(2, '0')}`
const filming: Record<Exercise, { from: string; ready: string; frame: string }> = {
  SQUAT: { from: '뒤에서', ready: '바로 선 자세로 1~2초 있다가 시작하세요', frame: '카메라를 몸 뒤쪽 가운데에 두고, 머리부터 발끝까지 담아 주세요' },
  DEADLIFT: { from: '뒤에서', ready: '바를 잡기 전에 바로 선 자세로 1~2초 있어 주세요', frame: '카메라를 몸 뒤쪽 가운데에 두고, 머리부터 발끝까지 담아 주세요' },
  BENCH_PRESS: { from: '머리 쪽에서', ready: '바를 든 채 팔을 다 편 자세로 1~2초 있다가 시작하세요', frame: '머리 뒤 가운데, 벤치보다 조금 높은 곳에 카메라를 수평으로 두고 혼자 나오게 찍어 주세요. 팔을 다 폈을 때도 양손이 화면 안에 있어야 해요' },
}
const modes: {title: string; desc: string; icon: IconName; tone: string; page: Page; action: string}[] = [
  {title:measurementTitle, desc:'운동 영상 한 편으로 어깨, 골반, 무릎이 어느 쪽으로 치우치는지 확인해 보세요.', icon:'scan', tone:'bg-[#edf2ff] text-brand-dark', page:'analysis', action:'불균형 측정 시작'},
  {title:'실시간 영상 코칭', desc:'전문 트레이너와 영상통화로 연결해 운동 자세를 실시간으로 교정받으세요.', icon:'video', tone:'bg-[#e8f8f2] text-[#087657]', page:'trainers', action:'트레이너 찾기'},
  {title:'영상 피드백 채팅', desc:'운동 영상과 질문을 보내고 원하는 시간에 피드백을 확인하세요.', icon:'chat', tone:'bg-[#fff4e4] text-[#9a5200]', page:'chat', action:'피드백 채팅 열기'},
]
const sideColor = { LEFT: '#2f5bff', RIGHT: '#f0592a' }
// 가운데가 균형, 왼쪽·오른쪽으로 갈수록 그쪽으로 치우친 값이에요.
function Gauge({m}: {m:Measurement}) {
  const {slight,notable}=thresholds[m.unit], max=notable*1.5
  const at=(v:number)=>50+50*Math.max(-1,Math.min(1,v/max))
  const signed=m.direction==='LEFT'?-m.value:m.value
  return <span aria-hidden="true" className="relative block h-9">
    <span className="absolute inset-x-0 top-3 flex h-3 overflow-hidden rounded-full"><span style={{width:`${at(-notable)}%`}} className="bg-[#a9bcff]"/><span style={{width:`${at(-slight)-at(-notable)}%`}} className="bg-[#d5deff]"/><span style={{width:`${at(slight)-at(-slight)}%`}} className="bg-[#e3e8f0]"/><span style={{width:`${at(notable)-at(slight)}%`}} className="bg-[#ffdccd]"/><span className="flex-1 bg-[#ffb597]"/></span>
    <span className="absolute top-1.5 left-1/2 h-6 w-0.5 -translate-x-1/2 rounded bg-[#8b96aa]"/>
    {m.direction?<span style={{left:`${at(signed)}%`,background:sideColor[m.direction]}} className="absolute top-1.5 h-6 w-6 -translate-x-1/2 rounded-full border-[3px] border-white shadow-[0_1px_4px_#14171f55]"/>:<span className="absolute top-1.5 left-1/2 h-6 w-6 -translate-x-1/2 rounded-full border-[3px] border-white bg-[#16a978] shadow-[0_1px_4px_#14171f55]"/>}
  </span>
}
// 치우친 부위를 강조한 그림. 스쿼트·데드리프트는 뒤에서, 벤치프레스는 머리 쪽에서 본 모습이에요.
function PostureFigure({exercise,issues,className=''}: {exercise:Exercise;issues:Issue[];className?:string}) {
  const bench=exercise==='BENCH_PRESS', deadlift=exercise==='DEADLIFT'
  const has=(metric:Issue['metric'])=>issues.find(i=>i.metric===metric&&i.direction)
  const push=(metric:Issue['metric'],size:number)=>{const i=has(metric);return i?(i.direction==='RIGHT'?1:-1)*size*(i.level==='NOTABLE'?1.5:1):0}
  const x=(right:number)=>130+right
  const shoulderDrop=push('SHOULDER_TILT',7), hipDrop=push('PELVIS_TILT',8), shift=push('PELVIS_SHIFT',14), knee=push('KNEE_INWARD_DIFF',1), wristDrop=push('WRIST_HEIGHT_DIFF',9), elbow=push('ELBOW_ANGLE_DIFF',1)
  type P=[number,number]
  const joint=(k:-1|1)=>{
    const side=k>0?1:-1
    const shoulder:P=bench?[x(k*36),150]:[x(k*36+shift*.35),(deadlift?70:78)+k*shoulderDrop]
    const wrist:P=bench?[x(k*46),64+k*wristDrop]:deadlift?[shoulder[0]+k*8,140+k*shoulderDrop]:[x(k*60+shift*.35),72+k*shoulderDrop]
    const bend=elbow*side>0?Math.abs(elbow)*14:0
    const elbowAt:P=bench?[x(k*(66+bend)),108+bend*.4]:deadlift?[shoulder[0]+k*8,106+k*shoulderDrop]:[x(k*58+shift*.35),108+k*shoulderDrop]
    const hip:P=[x(k*20+shift),(deadlift?130:148)+k*hipDrop], ankle:P=[x(k*34),222]
    const inside=knee*side>0?Math.abs(knee)*20:0
    return {shoulder,elbow:elbowAt,wrist,hip,ankle,knee:[x(k*((deadlift?32:50)-inside)),deadlift?176:178] as P}
  }
  const l=joint(-1), rgt=joint(1)
  const d=(...points:P[])=>'M'+points.map(p=>p.map(n=>n.toFixed(1)).join(' ')).join('L')
  const tone=(i?:Issue)=>i?.direction?sideColor[i.direction]:'#8fa0bd'
  const mark=(i:Issue|undefined,path:string,guide?:string)=>i&&<g key={i.metric}>{guide&&<path d={guide} stroke="#14171f" strokeOpacity=".45" strokeWidth="1.6" strokeDasharray="3 5"/>}<path d={path} stroke={tone(i)} strokeWidth="8"/></g>
  const middle=(a:P,b:P):P=>[(a[0]+b[0])/2,(a[1]+b[1])/2]
  const flat=(a:P,b:P)=>{const m=middle(a,b);return `M${m[0]-58} ${m[1]}h116`}
  const kneeSide=has('KNEE_INWARD_DIFF')?.direction==='RIGHT'?rgt:l, elbowSide=has('ELBOW_ANGLE_DIFF')?.direction==='RIGHT'?rgt:l
  const hips=middle(l.hip,rgt.hip), feet=middle(l.ankle,rgt.ankle), neck=middle(l.shoulder,rgt.shoulder)
  const bar=bench||!deadlift?[l.wrist,rgt.wrist]:[l.wrist,rgt.wrist]
  const slope=(bar[1][1]-bar[0][1])/(bar[1][0]-bar[0][0]||1), end=(px:number):P=>[px,bar[0][1]+(px-bar[0][0])*slope]
  const text=issues.filter(i=>i.direction).map(describe).join(', ')||'좌우가 고르게 움직였어요'
  return <svg viewBox="0 0 260 256" role="img" aria-label={`${bench?'머리 쪽에서':'뒤에서'} 본 그림: ${text}`} className={className} fill="none" strokeLinecap="round" strokeLinejoin="round">
    {bench?<><rect x="92" y="168" width="76" height="14" rx="5" fill="#c9d3e6"/><path d="M104 182v40M156 182v40" stroke="#c9d3e6" strokeWidth="7"/><circle cx="130" cy="134" r="15" fill="#8fa0bd"/></>:<circle cx={neck[0]} cy={neck[1]-32} r="15" fill="#8fa0bd"/>}
    {!bench&&<path d="M40 232H220" stroke="#c9d3e6" strokeWidth="3"/>}
    <g stroke="#8fa0bd" strokeWidth="8">{bench?<path d={d(l.shoulder,rgt.shoulder)} strokeWidth="26"/>:<><path d={d(l.shoulder,rgt.shoulder,rgt.hip,l.hip,l.shoulder)} fill="#8fa0bd" fillOpacity=".28"/><path d={d(l.hip,l.knee,l.ankle)}/><path d={d(rgt.hip,rgt.knee,rgt.ankle)}/></>}<path d={d(l.shoulder,l.elbow,l.wrist)}/><path d={d(rgt.shoulder,rgt.elbow,rgt.wrist)}/></g>
    <path d={d(end(14),end(246))} stroke="#3b4354" strokeWidth="5"/>{[24,236].map(px=><rect key={px} x={px-5} y={end(px)[1]-26} width="10" height="52" rx="3" fill="#14171f"/>)}
    {mark(has('SHOULDER_TILT'),d(l.shoulder,rgt.shoulder),flat(l.shoulder,rgt.shoulder))}
    {mark(has('PELVIS_TILT'),d(l.hip,rgt.hip),flat(l.hip,rgt.hip))}
    {has('PELVIS_SHIFT')&&<><path d={`M${feet[0]} 226V${hips[1]-24}`} stroke="#14171f" strokeOpacity=".45" strokeWidth="1.6" strokeDasharray="3 5"/><path d={`M${feet[0]} ${hips[1]+24}H${hips[0]}M${hips[0]-Math.sign(shift)*6} ${hips[1]+18}l${Math.sign(shift)*6} 6l${-Math.sign(shift)*6} 6`} stroke={tone(has('PELVIS_SHIFT'))} strokeWidth="4"/></>}
    {mark(has('KNEE_INWARD_DIFF'),d(kneeSide.hip,kneeSide.knee,kneeSide.ankle),d(kneeSide.hip,kneeSide.ankle))}
    {mark(has('WRIST_HEIGHT_DIFF'),d(l.wrist,rgt.wrist),flat(l.wrist,rgt.wrist))}
    {mark(has('ELBOW_ANGLE_DIFF'),d(elbowSide.shoulder,elbowSide.elbow,elbowSide.wrist))}
    <g fontSize="13" fontWeight="700" textAnchor="middle"><text x={x(-96)} y="252" fill="#2449db">왼쪽</text><text x={x(96)} y="252" fill="#b83a10">오른쪽</text></g>
  </svg>
}
const issueText = (issues:Issue[]) => issues.length?[...new Set(issues.map(describe))].join(', '):'모든 항목이 균형이에요'
const percentBase = (m:Measurement) => m.metric==='WRIST_HEIGHT_DIFF'?'양손 간격':'어깨너비'
const measureUnit = (m:Measurement) => m.unit==='PERCENT'?`${percentBase(m)}의 ${valueText(m)}`:valueText(m)
function ReportList({reports, open}: {reports:AnalysisSummary[]; open:(id:number)=>void}) {
  return reports.length ? <div className={`${section} divide-y divide-line overflow-hidden`}>{reports.map(r => <button key={r.id} onClick={() => open(r.id)} className="flex min-h-[76px] w-full items-center gap-3 px-4 py-3 text-left hover:bg-page sm:px-5"><SportFigure sport={exerciseNames[r.exercise]} className="h-10 w-13 shrink-0 text-brand-dark"/><span className="min-w-0 flex-1"><span className="flex flex-wrap items-center gap-x-2.5"><strong className="text-[15px]">{exerciseNames[r.exercise]}</strong><Status value={levelNames[r.overallLevel]}/></span><span className="mt-0.5 block truncate text-sm">{issueText(r.issues)}</span><span className="block text-[13px] text-muted">{dateText(r.createdAt)}, {r.repCount}회 반복{isSample(r)?', 예시':''}</span></span><Icon name="chevron" size={16} className="shrink-0 text-muted"/></button>)}</div> : <Empty text="아직 측정 기록이 없어요. 운동 영상 한 편으로 시작해 보세요."/>
}
function SportFigure({sport,className=''}: {sport:string; className?:string}) {
  const [head,body,plate]=({
    스쿼트:[[32,8],'M29 15 21 31 37 31 33 45H41M29 16 36 21',[29,16]],
    데드리프트:[[43,13],'M38 18 20 25 31 33 27 45H35M38 18V36',[38,38]],
    벤치프레스:[[13,27],'M18 29H37L46 33V45H52M8 34H36M14 34V45M31 34V45M23 28V12',[23,12]],
  } as Record<string,[number[],string,number[]]>)[sport] ?? [[32,8],'',[32,16]]
  return <svg viewBox="0 0 60 48" className={className} fill="none" stroke="currentColor" strokeWidth="3" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><circle cx={plate[0]} cy={plate[1]} r="7.5" fill="#c9d6ff" stroke="none"/><path d={body}/><circle cx={head[0]} cy={head[1]} r="4.2" fill="currentColor" stroke="none"/><circle cx={plate[0]} cy={plate[1]} r="1.8" fill="currentColor" stroke="none"/></svg>
}
type Pt = [number,number]
const mix = (a:number,b:number,t:number) => a+(b-a)*t
// 두 관절 사이를 굵기가 변하는 팔다리 모양으로 이어요.
function limb([ax,ay]:Pt,[bx,by]:Pt,ra:number,rb:number,flat=false) {
  const dx=bx-ax,dy=by-ay,length=Math.hypot(dx,dy)||1
  if(length<=Math.abs(ra-rb))return `M${ax-ra} ${ay}a${ra} ${ra} 0 1 0 ${2*ra} 0a${ra} ${ra} 0 1 0 ${-2*ra} 0Z`
  const base=Math.atan2(dy,dx),open=Math.acos((ra-rb)/length)
  const at=(x:number,y:number,radius:number,angle:number)=>`${(x+radius*Math.cos(angle)).toFixed(1)} ${(y+radius*Math.sin(angle)).toFixed(1)}`
  return `M${at(ax,ay,ra,base+open)}A${ra} ${ra} 0 ${open<Math.PI/2?1:0} 1 ${at(ax,ay,ra,base-open)}L${at(bx,by,rb,base-open)}${flat?'L':`A${rb} ${rb} 0 ${open<Math.PI/2?0:1} 1 `}${at(bx,by,rb,base+open)}Z`
}
// 뒤에서 본 스쿼트. depth 0은 선 자세, 1은 최저점이에요.
function SquatFigure({depth,labels=false}: {depth:number;labels?:boolean}) {
  const d=depth, top=mix(170,300,d), hipY=mix(338,462,d), tilt=1.2*d, hipDrop=4.3*d, cx=400+20*d, id=useId()
  const side=(k:-1|1)=>{
    const drop=k*tilt, x=(value:number)=>400+k*value
    const shoulder:Pt=[x(74),top+12+drop], elbow:Pt=[x(mix(118,122,d)),top+82+drop], hand:Pt=[x(126),top+2+drop*1.7]
    const hip:Pt=[cx+k*34,hipY+k*hipDrop], knee:Pt=[x(mix(62,128,d))+8*d,mix(452,472,d)], ankle:Pt=[x(78),566]
    const calf:Pt=[mix(knee[0],ankle[0],.36)+k*3,mix(knee[1],ankle[1],.36)], short:Pt=[mix(hip[0],knee[0],.56),mix(hip[1],knee[1],.56)]
    const [main,dark,light]=k<0?['#2f5bff','#1f42c4','#6f90ff']:['#f0592a','#c43f14','#ff8f69']
    const waist=mix(top,hipY,.68)
    return <g key={k} clipPath={`url(#${id}${k<0?'l':'r'})`}>
      <path d={limb(knee,calf,21,24)+limb(calf,ankle,24,12)} fill={light}/>
      <path d={limb(hip,knee,38,25)} fill={main}/>
      <path d={`M400 ${top-22}L${x(24)} ${top-18+drop}Q${x(34)} ${top-4+drop} ${x(78)} ${top-8+drop}Q${x(100)} ${top+6+drop} ${x(88)} ${top+44+drop}Q${x(66)} ${mix(top,hipY,.4)+drop} ${mix(400,cx,.6)+k*52} ${waist+drop}L${cx+k*58} ${hipY+k*hipDrop}L${cx} ${hipY+20}Z`} fill={main}/>
      <path d={limb(hip,short,42,34,true)} fill={dark}/><path d={`M${cx} ${hipY-34}L${cx+k*52} ${hipY-34+k*hipDrop}L${cx+k*60} ${hipY+k*hipDrop}L${cx+k*40} ${hipY+38}L${cx} ${hipY+24}Z`} fill={dark}/>
      <path d={limb(shoulder,elbow,25,17)} fill={dark}/><path d={limb(elbow,hand,17,11)} fill={light}/>
      <path d={`M${x(60)} 558h${k*30}q${k*16} 4 ${k*20} 20v8h${-k*56}Z`} fill="#14171f"/><path d={`M${x(54)} 584h${k*58}v6h${-k*58}Z`} fill="white"/>
    </g>
  }
  const plate=(x:number,w:number,h:number,fill:string)=><rect key={x} x={x-w/2} y={top-4-h/2} width={w} height={h} rx="6" fill={fill}/>
  const readings=[{x:k(-1),name:'어깨 기울기',value:.9*d,tone:'#0b7a57'},{x:k(1),name:'골반 기울기',value:7.2*d,tone:d>.68?'#b83a10':'#0b7a57'}]
  function k(sign:number){return 400+sign*245}
  return <svg viewBox="0 0 800 640" className="block h-full w-full overflow-visible" role="img" aria-label="바벨 스쿼트를 뒤에서 본 그림. 몸의 왼쪽은 파란색, 오른쪽은 주황색이고 앉을수록 골반이 오른쪽으로 기울고 쏠린다.">
    <defs><clipPath id={`${id}l`}><path d={`M0 0H400V${top}L${cx} ${hipY}V${hipY+44}L400 566V640H0Z`}/></clipPath><clipPath id={`${id}r`}><path d={`M800 0H400V${top}L${cx} ${hipY}V${hipY+44}L400 566V640H800Z`}/></clipPath></defs>
    <rect x="-2400" y="588" width="5600" height="400" fill="#c3cfea"/>
    <path d="M400 60V588" stroke="#14171f" strokeOpacity=".28" strokeWidth="2" strokeDasharray="3 9" strokeLinecap="round"/>
    {side(-1)}{side(1)}
    <path d={`M${400-17} ${top-48}h17v36h-22q5-12 5-36Z`} fill="#6f90ff"/><path d={`M400 ${top-48}h17q0 24 5 36h-22Z`} fill="#ff8f69"/>
    <path d={`M${400-27} ${top-74}q0-32 27-32t27 32q0 26-13 36q-14 5-28 0q-13-10-13-36Z`} fill="#14171f"/>
    <g transform={`rotate(${(tilt*.77).toFixed(2)} 400 ${top})`}><rect x="78" y={top-9} width="644" height="10" rx="5" fill="#3b4354"/>{plate(150,26,212,'#14171f')}{plate(122,20,212,'#2b3241')}{plate(100,14,130,'#525c70')}{plate(650,26,212,'#14171f')}{plate(678,20,212,'#2b3241')}{plate(700,14,130,'#525c70')}
      {[-1,1].map(n=><rect key={n} x={400+n*126-13} y={top-17} width="26" height="24" rx="10" fill={n<0?'#6f90ff':'#ff8f69'}/>)}</g>
    {labels&&readings.map(o=><g key={o.name} transform={`translate(${o.x} 452)`} textAnchor="middle" aria-hidden="true"><text className="text-[28px] lg:text-[22px]" fontWeight="600" fill="#414b5e">{o.name}</text><text y="50" className="text-[54px] lg:text-[48px]" fontWeight="800" letterSpacing="-2" fill={o.tone} style={{fontVariantNumeric:'tabular-nums'}}>{o.value.toFixed(1)}°</text></g>)}
  </svg>
}
function HeroSquat() {
  const [time,setTime]=useState(1.9)
  const [moving,setMoving]=useState(()=>!window.matchMedia('(prefers-reduced-motion: reduce)').matches)
  useEffect(()=>{
    if(!moving)return
    let frame=0,prev=performance.now()
    const tick=(now:number)=>{const step=Math.min(.1,(now-prev)/1000);prev=now;setTime(t=>(t+step)%4.6);frame=requestAnimationFrame(tick)}
    frame=requestAnimationFrame(tick)
    return ()=>cancelAnimationFrame(frame)
  },[moving])
  // 1.7초 내려가고, 0.8초 멈추고, 1.3초 올라온 뒤 쉬어요.
  const raw=time<1.7?time/1.7:time<2.5?1:time<3.8?1-(time-2.5)/1.3:0
  return <div className="relative h-full"><SquatFigure depth={raw*raw*(3-2*raw)} labels/><button type="button" onClick={()=>setMoving(!moving)} aria-label={moving?'그림 멈추기':'그림 움직이기'} className="absolute right-1 bottom-1 grid h-11 w-11 place-items-center rounded-full bg-white/80 text-ink hover:bg-white lg:right-5 lg:bottom-5"><Icon name={moving?'pause':'play'} size={17}/></button></div>
}
function Home({go,reports,open,coach,loggedOut}: {go:Go; reports:AnalysisSummary[]; open:(id:number)=>void; coach:(id:number)=>void; loggedOut:boolean}) {
  const latest=reports[0]
  const online=coachList().filter(c=>c.callStatus==='AVAILABLE')
  return <>
    <section className="relative isolate overflow-hidden rounded-[24px] bg-[#dde5f7] lg:grid lg:min-h-[500px] lg:grid-cols-[minmax(0,480px)_minmax(0,1fr)] lg:items-end">
      <div className="relative -z-10 mx-auto max-w-[620px] px-2 pt-4 lg:order-2 lg:mx-0 lg:h-[500px] lg:max-w-none lg:px-0 lg:pt-0"><HeroSquat/></div>
      <div className="relative bg-white px-6 pt-7 pb-8 sm:px-10 lg:self-center lg:bg-transparent lg:py-12 lg:pr-0 lg:pb-20 lg:pl-14">
        <h1 className="text-[31px] leading-[1.22] font-extrabold tracking-[-.045em] sm:text-[48px]">왼쪽과 오른쪽,<br/>같이 움직이고 있나요?</h1>
        <p className="mt-4 max-w-[380px] text-base leading-relaxed text-[#414b5e]">운동 영상 한 편이면 충분해요. 어느 쪽으로 치우쳤는지 확인하고 트레이너에게 바로 물어보세요.</p>
        <div className="mt-7 flex flex-wrap gap-2.5"><button onClick={()=>go('analysis')} className="min-h-13 rounded-xl bg-brand px-6 text-base font-bold text-white hover:bg-brand-dark">내 자세 측정하기</button><button onClick={()=>open(sampleOf('SQUAT').id)} className="min-h-13 rounded-xl bg-white px-5 text-base font-bold ring-1 ring-[#b9c5de] hover:bg-page">예시 결과 보기</button></div>
      </div>
    </section>
    <div className="mt-10 grid gap-8 lg:grid-cols-[minmax(0,1.45fr)_minmax(0,1fr)] lg:gap-6">
      <section><SectionTitle title="최근 측정" action="전체 보기" onClick={() => go('profile')}/>
        {latest?<div className={`${section} grid items-center gap-x-6 p-5 sm:grid-cols-[minmax(0,1fr)_230px] sm:p-6`}><div><p className="text-sm text-muted">{dateText(latest.createdAt)} {exerciseNames[latest.exercise]}, {latest.repCount}회 반복{isSample(latest)?', 예시':''}</p><h3 className="mt-1 text-[26px] leading-tight font-extrabold tracking-[-.04em]">{latest.overallLevel==='BALANCED'?'좌우가 균형이에요':latest.overallLevel==='SLIGHT'?'약간 치우쳐 있어요':'뚜렷하게 치우쳐 있어요'}</h3>{latest.issues.length>0&&<ul className="mt-4 space-y-2">{latest.issues.map(i=><li key={i.metric+i.phase} className="flex items-start gap-2.5 text-[15px] font-semibold"><span aria-hidden="true" style={{background:i.direction?sideColor[i.direction]:'#8fa0bd'}} className="mt-1.5 h-2.5 w-2.5 shrink-0 rounded-full"/>{describe(i)}</li>)}</ul>}<div className="mt-5"><Button kind="secondary" onClick={()=>open(latest.id)}>결과 자세히 보기</Button></div></div><PostureFigure exercise={latest.exercise} issues={latest.issues} className="mx-auto mt-4 w-full max-w-[230px] sm:mt-0"/></div>:<div className={`${section} grid justify-items-start gap-4 p-6`}><p className="text-[15px] text-muted">아직 측정 기록이 없어요. 스쿼트 영상 한 편으로 시작해 보세요.</p><Button onClick={()=>go('analysis')}>내 자세 측정하기</Button></div>}
      </section>
      <section className="flex flex-col"><SectionTitle title="지금 연결되는 트레이너" action="전체 보기" onClick={() => go('trainers')}/>
        <div className={`${section} flex flex-1 flex-col divide-y divide-line overflow-hidden`}>{!online.length&&<p className="p-5 text-[15px] text-muted">{loggedOut?'로그인하면 지금 연결되는 코치를 볼 수 있어요.':'지금 연결되는 코치가 없어요. 채팅으로 먼저 물어볼 수 있어요.'}</p>}{online.slice(0,2).map(c => <button key={c.id} onClick={() => coach(c.id)} className="flex flex-1 items-center gap-4 p-5 text-left hover:bg-page"><Avatar id={c.id} size="h-18 w-18"/><span className="min-w-0 flex-1"><strong className="block text-lg tracking-[-.02em]">{c.name} 코치</strong><span className="block text-sm text-muted">{sportText(c.specialties)}</span><span className="mt-1 block truncate text-sm text-muted">{c.certification}</span></span><Icon name="chevron" size={18} className="shrink-0 text-muted"/></button>)}</div>
      </section>
    </div>
    <section className="mt-10"><SectionTitle title="이렇게 도와드려요"/><div className={`${section} grid divide-y divide-line overflow-hidden md:grid-cols-3 md:divide-x md:divide-y-0`}>{modes.map(m => <button key={m.title} onClick={() => go(m.page)} className="group flex items-start gap-4 p-5 text-left hover:bg-page sm:p-6"><Icon name={m.icon} size={28} className="mt-0.5 shrink-0 text-brand"/><span><strong className="block text-lg tracking-[-.03em]">{m.title}</strong><span className="mt-1 block text-[15px] leading-relaxed text-muted">{m.desc}</span><span className="mt-3 block text-sm font-bold text-brand-dark underline-offset-4 group-hover:underline">{m.action}</span></span></button>)}</div></section>
  </>
}

function Upload({clip, onChange, label}: {clip?:Clip; onChange:(clip?:Clip)=>void; label:string}) {
  const [checking,setChecking] = useState(false)
  const [error,setError] = useState('')
  const validation=useRef<AbortController|null>(null)
  useEffect(() => () => validation.current?.abort(), [])
  async function pick(file?:File) {
    if (!file) return
    if (!file.type.startsWith('video/') && !/\.(mp4|mov|webm)$/i.test(file.name)) return setError('동영상 파일을 선택해 주세요.')
    if (file.size > 200 * 1024 * 1024) return setError('200MB 이하의 영상을 선택해 주세요.')
    setError(''); setChecking(true)
    const controller=new AbortController(), url=URL.createObjectURL(file)
    validation.current=controller
    try {
      const duration=await checkVideo(url,controller.signal)
      controller.signal.throwIfAborted()
      onChange({name:file.name,url,duration,file})
    } catch(error) {
      URL.revokeObjectURL(url)
      if(!controller.signal.aborted)setError(error instanceof PoseError?error.message:'영상을 열 수 없어요. 다른 파일을 선택해 주세요.')
    } finally {if(!controller.signal.aborted)setChecking(false)}
  }
  return <div>
    {clip ? <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl bg-[#edf2ff] p-4"><span className="flex min-w-0 items-center gap-2 break-all text-sm font-bold text-brand-dark"><Icon name="check" className="shrink-0"/>{clip.name}</span><Button kind="secondary" onClick={() => onChange(undefined)}>변경</Button></div> : <label onDragOver={e => e.preventDefault()} onDrop={e => { e.preventDefault(); if (!checking) void pick(e.dataTransfer.files[0]) }} className="grid min-h-40 cursor-pointer place-content-center gap-2 rounded-xl border border-dashed border-[#95aafa] bg-[#f5f7ff] px-4 text-center focus-within:ring-2 focus-within:ring-brand">
      <Icon name="upload" className="mx-auto text-brand"/><span className="font-bold">{label}</span><span className="text-sm text-muted">파일 선택 또는 끌어놓기 · 최대 30초, 200MB</span><input disabled={checking} aria-label={label} type="file" accept="video/*,.mov" className="sr-only" onChange={e => {void pick(e.target.files?.[0]);e.target.value=''}}/>
    </label>}
    {checking && <div className="mt-3 text-sm" role="status">영상 형식과 길이 확인 중<progress aria-label="영상 확인 중" className="block w-full accent-brand"/></div>}
    {error && <p role="alert" className="mt-3 text-sm font-semibold text-[#b92531]">{error}</p>}
  </div>
}
function Camera({onSave}: {onSave:(clip:Clip)=>void}) {
  const [state,setState]=useState('준비')
  const [elapsed,setElapsed]=useState(0)
  const stream=useRef<MediaStream|null>(null), video=useRef<HTMLVideoElement>(null), recorder=useRef<MediaRecorder|null>(null), active=useRef(false)
  const validation=useRef<AbortController|null>(null)
  const pulse=useRef<number|undefined>(undefined), limit=useRef<number|undefined>(undefined)
  useEffect(() => {active.current=true; return () => {active.current=false; window.clearInterval(pulse.current);window.clearTimeout(limit.current);validation.current?.abort();stream.current?.getTracks().forEach(t => t.stop())}}, [])
  function stop(){if(recorder.current?.state==='recording'){recorder.current.stop();setState('영상 확인 중')}}
  async function start() {
    setState('권한 확인 중')
    try {
      const media = await navigator.mediaDevices.getUserMedia({video:true})
      if (!active.current) {media.getTracks().forEach(t=>t.stop()); return}
      stream.current=media
      const r = new MediaRecorder(media)
      recorder.current=r
      const chunks:Blob[]=[]
      r.ondataavailable=e => { if (e.data.size) chunks.push(e.data) }
      r.onstop=async () => {
        window.clearInterval(pulse.current);window.clearTimeout(limit.current)
        media.getTracks().forEach(t=>t.stop())
        if(!active.current)return
        const url=URL.createObjectURL(new Blob(chunks,{type:r.mimeType}))
        const controller=new AbortController()
        validation.current=controller
        try {await checkVideo(url,controller.signal);controller.signal.throwIfAborted();onSave({name:'웹캠 촬영 영상',url})}
        catch(error){URL.revokeObjectURL(url);if(active.current)setState(error instanceof PoseError?error.message:'촬영한 영상을 열 수 없어요. 다시 촬영해 주세요.')}
      }
      if(video.current) video.current.srcObject=media
      r.start()
      const started=performance.now()
      setElapsed(0)
      pulse.current=window.setInterval(()=>setElapsed(Math.floor((performance.now()-started)/1000)),250)
      limit.current=window.setTimeout(stop,MAX_VIDEO_SECONDS*1000-250)
      setState('촬영 중')
    } catch {stream.current?.getTracks().forEach(t=>t.stop()); if(active.current) setState('카메라를 사용할 수 없어요. 브라우저 권한을 확인하거나 파일을 올려 주세요.')}
  }
  const pending=state==='권한 확인 중'||state==='영상 확인 중'
  return <div className="space-y-3"><video ref={video} autoPlay muted playsInline className={`aspect-video w-full max-h-64 rounded-xl bg-[#101828] ${state==='촬영 중'?'block':'hidden'}`}/>{state==='촬영 중'?<><p className="text-sm text-muted">촬영 중 {timeLabel(elapsed)} / 00:30</p><Button onClick={stop}>촬영 종료 및 저장</Button></>:<Button onClick={start} disabled={pending}>{pending?state:'카메라 켜고 촬영 시작'}</Button>}{!pending&&state!=='준비'&&state!=='촬영 중'&&<p role="alert" className="text-sm font-semibold text-[#b92531]">{state}</p>}</div>
}
const bodyParts:{id:PainPart;x:number;y:number}[] = [{id:'SHOULDER',x:34,y:49},{id:'ELBOW',x:24,y:82},{id:'LOWER_BACK',x:58,y:88},{id:'PELVIS',x:41,y:105},{id:'KNEE',x:45,y:144},{id:'ANKLE',x:46,y:177}]
function BodyMap({part,select}: {part?:PainPart; select:(part:PainPart)=>void}) {
  return <div className="flex flex-wrap justify-center gap-3">{['앞','뒤'].map(side => <div key={side} className="rounded-xl bg-page px-3 pb-2 text-center"><div className="relative mx-auto h-[210px] w-[120px]">
    <svg aria-hidden="true" viewBox="0 0 100 195" className="absolute inset-0 h-full w-full" fill="#dfe7fb" stroke="#6f84ae" strokeWidth="1.35"><circle cx="50" cy="22" r="12"/><path d="M45 34V40L31 45 23 62 16 100 22 103 32 72 35 66l1 23-4 19 4 31 4 36-3 8 11 1 3-42 1-25 4 25 3 42 11-1-3-8 2-36 3-31-6-19 1-23 5 12 7 25 6-3-8-38-8-17-14-5v-6z"/>{side==='뒤' && <path d="M50 43v64" fill="none"/>}</svg>
    {bodyParts.map((p,i) => <button key={p.id} type="button" aria-label={`${side} ${painParts[p.id]}`} title={painParts[p.id]} aria-pressed={part===p.id} onClick={() => select(p.id)} style={{left:`${p.x + (i%2 ? 17 : -1)}%`,top:`${p.y/1.95}%`}} className="absolute grid h-11 w-11 -translate-x-1/2 -translate-y-1/2 place-items-center rounded-full"><span className={`h-3 w-3 rounded-full border-2 border-white ring-1 ring-brand ${part===p.id?'bg-brand':'bg-[#8fa9ff]'}`}/></button>)}
  </div><span className="text-sm font-bold">{side}</span></div>)}</div>
}
// 임시: 영상이나 선택 없이도 다음 단계로 넘어가는 버튼. 서버 주소를 넣으면 사라지고, 필요 없으면 false로 바꾼다.
const allowSkip = isDemo
type Step = 'exercise'|'video'|'sides'|'pain'
const wizardSteps:{id:Step;label:string}[] = [{id:'exercise',label:'운동 종목'},{id:'video',label:'운동 영상'},{id:'sides',label:'좌우 확인'},{id:'pain',label:'통증 기록'}]
// 첫 장면의 양 어깨(벤치프레스는 양손)에 왼쪽·오른쪽을 표시해 실제 몸과 맞는지 물어봐요.
function SideCheck({exercise,pose,mirrored,choose}: {exercise:Exercise;pose?:FirstPose;mirrored?:boolean;choose:(mirrored:boolean)=>void}) {
  const bench=exercise==='BENCH_PRESS'
  const sample=bench?{left:{x:.32,y:.25},right:{x:.68,y:.25}}:{left:{x:.41,y:.28},right:{x:.59,y:.28}}
  const spots=pose??sample, flip=mirrored===true
  const tag=(spot:{x:number;y:number},isLeft:boolean)=>{const left=isLeft!==flip;return <span style={{left:`${100*spot.x}%`,top:`${100*spot.y}%`,background:left?sideColor.LEFT:'#c9400f'}} className={`absolute -translate-y-1/2 rounded-full px-3.5 py-1.5 text-[15px] font-extrabold whitespace-nowrap text-white ring-3 ring-white ${spot.x<(spots.left.x+spots.right.x)/2?'-translate-x-full':''}`}>{left?'왼쪽':'오른쪽'}</span>}
  return <div className="grid items-center gap-6 md:grid-cols-[minmax(0,1fr)_260px]"><div className="flex justify-center overflow-hidden rounded-2xl bg-[#dde5f7]"><div className="relative w-full" style={pose?{aspectRatio:pose.aspectRatio,maxWidth:`${360*pose.aspectRatio}px`}:{aspectRatio:1.25,maxWidth:'450px'}}>{pose?<img src={pose.image} alt="영상의 첫 장면" className="h-full w-full"/>:bench?<PostureFigure exercise={exercise} issues={[]} className="h-full w-full p-3"/>:<SquatFigure depth={0}/>}{tag(spots.left,true)}{tag(spots.right,false)}</div></div>
    <div role="group" aria-label="좌우가 맞는지 선택" className="grid gap-2.5">{[{value:false,title:'맞아요',text:'표시된 쪽이 내 몸과 같아요'},{value:true,title:'반대예요',text:'영상의 좌우가 뒤집혀 있어요'}].map(o=><button key={o.title} type="button" aria-pressed={mirrored===o.value} onClick={()=>choose(o.value)} className={`rounded-2xl border-2 px-5 py-4 text-left ${mirrored===o.value?'border-brand bg-[#f1f4ff]':'border-line hover:border-[#b9c7ee]'}`}><strong className="block text-lg tracking-[-.02em]">{o.title}</strong><span className="text-sm text-muted">{o.text}</span></button>)}</div></div>
}
function Wizard({finish, preview, verify}: {finish:(r:Report)=>void; preview:(r:Report)=>void; verify:()=>Promise<void>}) {
  const [step,setStep]=useState<Step>('exercise'),[exercise,setExercise]=useState<Exercise>(),[clip,setClip]=useState<Clip>(),[source,setSource]=useState<'file'|'camera'|'sample'>('file'),[camera,setCamera]=useState(false)
  const [pose,setPose]=useState<FirstPose>(),[mirrored,setMirrored]=useState<boolean>(),[pain,setPain]=useState<{part?:PainPart;level:number;timing:PainTiming}>({level:5,timing:'DURING'})
  const [progress,setProgress]=useState<AnalysisProgress>(),[problems,setProblems]=useState<Problem[]>([]),[error,setError]=useState(''),[attempt,setAttempt]=useState(0)
  const task=useRef<AbortController|null>(null), url=useRef<string|undefined>(undefined)
  const busy=!!progress, sample=source==='sample', index=wizardSteps.findIndex(s=>s.id===step)
  useEffect(()=>()=>{task.current?.abort();if(url.current)URL.revokeObjectURL(url.current)},[])
  useEffect(()=>{
    if(step!=='sides'||!exercise||sample||pose||!clip?.url)return
    const controller=new AbortController()
    setError('')
    readFirstPose(clip.url,exercise,controller.signal).then(p=>{if(!controller.signal.aborted)setPose(p)},e=>{if(!controller.signal.aborted)setError(e instanceof PoseError?e.message:'첫 장면을 읽지 못했어요. 다시 시도해 주세요.')})
    return ()=>controller.abort()
  },[step,exercise,sample,pose,clip,attempt])
  useEffect(()=>{window.scrollTo(0,0)},[step])
  function changeClip(next?:Clip,from:'file'|'camera'|'sample'='file'){
    if(url.current)URL.revokeObjectURL(url.current)
    url.current=next?.url;setClip(next);setSource(from);setPose(undefined);setMirrored(from==='camera'?false:undefined);setCamera(false);setProblems([]);setError('')
  }
  function retake(){changeClip();setStep('video')}
  function move(by:1|-1){
    setCamera(false);setError('');setProblems([])
    const next=wizardSteps[index+by].id
    // 화면에서 촬영한 영상은 뒤집히지 않으므로 좌우를 묻지 않아요.
    setStep(next==='sides'&&source==='camera'?wizardSteps[index+2*by].id:next)
  }
  async function start() {
    if(!exercise||!clip||task.current)return
    const controller=new AbortController(), {signal}=controller
    task.current=controller;setProblems([]);setError('')
    const record:Pain|undefined=pain.part?{part:pain.part,level:pain.level,timing:pain.timing}:undefined
    try {
      if(sample){
        for(let percent=0;percent<100;percent+=5){setProgress({percent,label:'영상에서 관절을 찾는 중'});await new Promise(resolve=>window.setTimeout(resolve,60));signal.throwIfAborted()}
        setProgress({label:'판정과 피드백을 만드는 중'})
        await new Promise(resolve=>window.setTimeout(resolve,1200));signal.throwIfAborted()
        preview({...sampleOf(exercise),pain:record??null});return
      }
      // 영상을 다 분석한 뒤에야 로그인이 끝난 것을 알게 되지 않도록 먼저 확인해요.
      if(!isDemo){setProgress({label:'로그인 확인 중'});await verify();signal.throwIfAborted()}
      const read=await readPoses(clip.url!,exercise,!!mirrored,p=>{if(!signal.aborted)setProgress(p)},signal)
      const measured=analyzeExercise(exercise,read.frames,{width:read.width,height:read.height,mirrored:!!mirrored})
      if(!measured.ok){setProblems(measured.problems);return}
      setProgress({label:'판정과 피드백을 만드는 중'})
      const result=await createAnalysis(toRequest(exercise,measured.reps,record),signal)
      signal.throwIfAborted()
      url.current=undefined
      finish({...result,clip,track:read.track,warnings:measured.warnings})
    } catch(e) {
      if(!signal.aborted)setError(e instanceof PoseError||e instanceof ApiError?e.message:'측정을 마치지 못했어요. 인터넷을 확인하고 다시 시도해 주세요.')
    } finally {if(task.current===controller){task.current=null;setProgress(undefined)}}
  }
  function skip(){
    if(step==='exercise'){setExercise('SQUAT');setStep('video')}
    else if(step==='video'){changeClip({name:'예시 영상'},'sample');setStep('sides')}
    else if(step==='sides'){if(!sample&&!pose)setSource('sample');setError('');setMirrored(mirrored??false);setStep('pain')}
    else if(exercise)preview(sampleOf(exercise))
  }
  const guide=exercise&&filming[exercise]
  const heading={exercise:'어떤 운동을 측정할까요?',video:`${guide?.from} 찍은 영상 한 편을 준비해 주세요`,sides:'내 몸의 왼쪽·오른쪽과 맞나요?',pain:'운동 중 불편한 부위가 있나요?'}[step]
  const detail={exercise:'종목마다 찍는 방향과 측정하는 항목이 달라요.',video:'30초 이하 영상이면 돼요. 영상은 이 브라우저에서만 분석하고 어디에도 저장하지 않아요.',sides:'셀카처럼 좌우가 뒤집힌 영상이 있어서 확인해요. 틀리면 왼쪽과 오른쪽 결과가 바뀌어요.',pain:'고르지 않아도 돼요. 기록으로만 남고 측정 결과에는 영향을 주지 않아요.'}[step]
  const blocked=busy||(step==='exercise'?!exercise:step==='video'?!clip:step==='sides'?mirrored===undefined:false)
  return <><Title title={measurementTitle} desc="운동 영상 한 편으로 몸이 어느 쪽으로 치우치는지 확인해 보세요."/><div className={`${section} mx-auto max-w-4xl p-5 sm:p-8`}>
    <ol aria-label="측정 진행 단계" className="mb-8 grid grid-cols-4 gap-1.5 sm:gap-2">{wizardSteps.map((s,i)=><li key={s.id} aria-current={i===index?'step':undefined} className={`border-t-4 pt-2 text-center text-[13px] font-bold sm:text-sm ${i<=index?'border-brand text-brand-dark':'border-line text-muted'}`}>{s.label}</li>)}</ol>
    <h2 className="mb-2 text-2xl font-extrabold tracking-[-.03em]">{heading}</h2><p className="mb-6 text-[15px] text-muted">{detail}</p>
    {step==='exercise'&&<div className="grid gap-3 sm:grid-cols-3">{exercises.map(e=><button key={e} type="button" onClick={()=>{if(e!==exercise){changeClip();setExercise(e)}}} aria-pressed={exercise===e} className={`flex items-center gap-4 rounded-2xl border-2 px-5 py-4 text-left sm:flex-col sm:items-start sm:gap-4 sm:py-5 ${exercise===e?'border-brand bg-[#f1f4ff]':'border-line hover:border-[#b9c7ee]'}`}><SportFigure sport={exerciseNames[e]} className="h-14 w-18 shrink-0 text-brand-dark sm:h-20 sm:w-25"/><span className="min-w-0"><span className="flex flex-wrap items-center gap-2"><strong className="text-lg tracking-[-.03em]">{exerciseNames[e]}</strong></span><span className="mt-0.5 block text-sm text-muted">{filming[e].from} 촬영</span><span className="block text-sm text-muted">{exercisePlan[e].metrics.map(m=>metricNames[m]).join(', ')}</span></span></button>)}</div>}
    {step==='video'&&exercise&&guide&&<div className="grid gap-6 md:grid-cols-[minmax(0,1fr)_minmax(0,1.1fr)]">
      <div><div className="flex aspect-[4/3] items-end justify-center overflow-hidden rounded-2xl bg-[#dde5f7]">{exercise==='SQUAT'?<SquatFigure depth={0}/>:<PostureFigure exercise={exercise} issues={[]} className="h-full p-3"/>}</div>
        <ol className="mt-4 space-y-3">{[guide.frame,guide.ready,'1회 이상 끝까지 반복해 주세요','운동하는 사람만 나오게 찍어 주세요'].map((t,i)=><li key={t} className="flex gap-3 text-[15px]"><span aria-hidden="true" className="grid h-6 w-6 shrink-0 place-items-center rounded-full bg-[#e3eaff] text-[13px] font-bold text-brand-dark">{i+1}</span>{t}</li>)}</ol></div>
      <div className="space-y-3">{sample?<div className="flex flex-wrap items-center justify-between gap-3 rounded-xl bg-[#edf2ff] p-4"><span className="flex items-center gap-2 text-sm font-bold text-brand-dark"><Icon name="check"/>{exerciseNames[exercise]} 예시 영상</span><Button kind="secondary" onClick={()=>changeClip()}>변경</Button></div>:camera&&!clip?<><Camera onSave={c=>changeClip(c,'camera')}/><Button kind="ghost" onClick={()=>setCamera(false)}>파일로 올리기</Button></>:<Upload clip={clip} onChange={c=>changeClip(c)} label="운동 영상 올리기"/>}
        {!clip&&!camera&&<><div className="grid"><Button kind="secondary" onClick={()=>setCamera(true)}><Icon name="video" size={17}/>지금 촬영하기</Button></div><div className="border-t border-line pt-4"><p className="text-[15px] font-bold">찍어 둔 영상이 없나요?</p><p className="mt-0.5 mb-3 text-sm text-muted">예시 영상으로 측정 과정을 그대로 체험할 수 있어요.</p><Button kind="secondary" onClick={()=>changeClip({name:'예시 영상'},'sample')}>예시 영상으로 체험하기</Button></div></>}</div>
    </div>}
    {step==='sides'&&exercise&&(sample||pose?<SideCheck exercise={exercise} pose={pose} mirrored={mirrored} choose={setMirrored}/>:!error&&<div role="status" className="grid min-h-56 place-content-center justify-items-center gap-3 rounded-2xl bg-page text-[15px] text-muted"><span className="h-8 w-8 rounded-full border-4 border-line border-t-brand motion-safe:animate-spin"/>영상 첫 장면에서 {exercise==='BENCH_PRESS'?'양손':'어깨'} 위치를 찾고 있어요</div>)}
    {step==='pain'&&<fieldset disabled={busy} className="grid gap-6 md:grid-cols-2"><legend className="sr-only">선택 통증 기록</legend><BodyMap part={pain.part} select={part=>setPain({...pain,part:pain.part===part?undefined:part})}/><div className="space-y-4"><div className="flex flex-wrap gap-1.5">{bodyParts.map(p=><Button key={p.id} kind={p.id===pain.part?'primary':'secondary'} pressed={p.id===pain.part} onClick={()=>setPain({...pain,part:pain.part===p.id?undefined:p.id})}>{painParts[p.id]}</Button>)}</div>{pain.part&&<><label className="block text-sm font-bold">통증 정도 {pain.level} / 10<input className="block min-h-11 w-full accent-brand" type="range" min={1} max={10} value={pain.level} onChange={e=>setPain({...pain,level:+e.target.value})}/></label><label className="block text-sm font-bold">언제 아팠나요?<select className={`${field} mt-1`} value={pain.timing} onChange={e=>setPain({...pain,timing:e.target.value as PainTiming})}>{(Object.keys(painTimings) as PainTiming[]).map(v=><option key={v} value={v}>{painTimings[v]}</option>)}</select></label></>}</div></fieldset>}
    {progress&&<div className="mt-6 rounded-2xl bg-navy p-5 text-white"><div className="flex items-center justify-between gap-3"><p role="status" className="text-[17px] font-bold">{progress.label}</p>{progress.percent!==undefined&&<strong className="tabular-nums">{progress.percent}%</strong>}</div><progress aria-label="측정 진행률" max={100} value={progress.percent} className="mt-3 block w-full accent-[#6f90ff]"/><div className="mt-3 flex flex-wrap items-center justify-between gap-2"><p className="text-sm text-[#c8d3e6]">{progress.percent===undefined?'최대 15초쯤 걸려요. 화면을 닫지 말아 주세요.':'영상 길이에 따라 1분 넘게 걸릴 수 있어요.'}</p><button type="button" onClick={()=>{task.current?.abort();task.current=null;setProgress(undefined)}} className="min-h-11 rounded-xl px-4 text-sm font-bold hover:bg-white/10">측정 취소</button></div></div>}
    {problems.length>0&&<div role="alert" className="mt-6 rounded-2xl border-2 border-[#f3c1c6] bg-[#fff6f7] p-5"><p className="text-lg font-extrabold">이 영상으로는 측정할 수 없어요</p><ul className="mt-3 space-y-3">{problems.map(p=><li key={p.reason} className="text-[15px]"><strong className="block text-[#b92531]">{p.reason}</strong>{p.fix}</li>)}</ul><div className="mt-4"><Button onClick={retake}>영상 다시 준비하기</Button></div></div>}
    {error&&<div role="alert" className="mt-6 rounded-2xl border-2 border-[#f3c1c6] bg-[#fff6f7] p-5"><p className="text-[15px] font-bold text-[#b92531]">{error}</p><div className="mt-3 flex flex-wrap gap-2">{step==='sides'&&<Button kind="secondary" onClick={()=>{setError('');setAttempt(attempt+1)}}>다시 시도</Button>}<Button kind="secondary" onClick={retake}>영상 다시 준비하기</Button></div></div>}
    <div className="mt-8 flex justify-between gap-2"><Button kind="secondary" disabled={index===0||busy} onClick={()=>move(-1)}>이전</Button><div className="flex flex-wrap justify-end gap-2">{allowSkip&&!busy&&(blocked||!!error||problems.length>0)&&<Button kind="ghost" onClick={skip}>{step==='pain'?'예시 결과로 넘어가기':'임시로 넘어가기'}</Button>}{step==='pain'?<Button disabled={busy||problems.length>0} onClick={()=>void start()}>{busy?'측정 중':pain.part?'측정 시작':'통증 없이 측정 시작'}</Button>:<Button disabled={blocked} onClick={()=>move(1)}>다음</Button>}</div></div>
  </div></>
}

function PoseOverlay({video,track,focus}: {video:HTMLVideoElement; track:PoseTrack; focus?:Measurement}) {
  const canvas=useRef<HTMLCanvasElement>(null)
  useEffect(()=>{
    const el=canvas.current,ctx=el?.getContext('2d')
    if(!el||!ctx)return
    let pending=0
    function paint(){
      if(!el||!ctx)return
      const w=el.clientWidth,h=el.clientHeight,px=window.devicePixelRatio||1
      if(el.width!==Math.round(w*px)||el.height!==Math.round(h*px)){el.width=Math.round(w*px);el.height=Math.round(h*px)}
      ctx.setTransform(px,0,0,px,0,0)
      ctx.clearRect(0,0,w,h)
      if(!video.videoWidth||!video.videoHeight)return
      const t=video.currentTime
      const frame=track.frames.reduce((a,b)=>Math.abs(a.time-t)<=Math.abs(b.time-t)?a:b)
      if(Math.abs(frame.time-t)>.115)return
      const scale=Math.min(w/video.videoWidth,h/video.videoHeight)
      const vw=video.videoWidth*scale,vh=video.videoHeight*scale
      const left=(w-vw)/2,top=(h-vh)/2
      ctx.lineWidth=2;ctx.strokeStyle='#70e5ff';ctx.fillStyle='#effcff';ctx.lineCap='round'
      ctx.shadowColor='#0b1b39';ctx.shadowBlur=4
      ctx.beginPath()
      for(const [a,b] of skeletonEdges){
        const p=frame.points[a],q=frame.points[b]
        if(visible(p)&&visible(q)){ctx.moveTo(left+p.x*vw,top+p.y*vh);ctx.lineTo(left+q.x*vw,top+q.y*vh)}
      }
      ctx.stroke()
      for(const p of frame.points)if(visible(p)){ctx.beginPath();ctx.arc(left+p.x*vw,top+p.y*vh,2.4,0,2*Math.PI);ctx.fill()}
      if(!focus?.direction||Math.abs(t*1000-focus.timeMs)>450)return
      const at=(i:number)=>({x:left+frame.points[i].x*vw,y:top+frame.points[i].y*vh}), mid=(a:number,b:number)=>({x:(at(a).x+at(b).x)/2,y:(at(a).y+at(b).y)/2})
      const right=focus.direction==='RIGHT'
      const line={SHOULDER_TILT:[at(11),at(12)],PELVIS_TILT:[at(23),at(24)],PELVIS_SHIFT:[mid(27,28),mid(23,24)],KNEE_INWARD_DIFF:right?[at(24),at(26),at(28)]:[at(23),at(25),at(27)],WRIST_HEIGHT_DIFF:[at(15),at(16)],ELBOW_ANGLE_DIFF:right?[at(12),at(14),at(16)]:[at(11),at(13),at(15)]}[focus.metric]
      ctx.beginPath();line.forEach((p,i)=>i?ctx.lineTo(p.x,p.y):ctx.moveTo(p.x,p.y))
      ctx.lineJoin='round';ctx.lineWidth=11;ctx.strokeStyle='white';ctx.stroke();ctx.lineWidth=7;ctx.strokeStyle=sideColor[focus.direction];ctx.stroke()
    }
    function tick(){paint();pending=requestAnimationFrame(tick)}
    tick()
    return ()=>cancelAnimationFrame(pending)
  },[video,track,focus])
  return <canvas aria-hidden="true" ref={canvas} className="pointer-events-none absolute inset-0 h-full w-full"/>
}
function MediaPanel({clip,label,clock,playing,track,focus,bottoms,example=true,onFail}: {clip?:Clip;label:string;clock:number;playing:boolean;track?:PoseTrack;focus?:Measurement;bottoms?:number[];example?:boolean;onFail?:()=>void}) {
  const video=useRef<HTMLVideoElement>(null)
  const [overlayVideo,setOverlayVideo]=useState<HTMLVideoElement>()
  const [error,setError]=useState(false)
  useEffect(()=>{setError(false);setOverlayVideo(undefined)},[clip?.url])
  useEffect(()=>{const v=video.current;if(v&&v.readyState>=1&&Math.abs(v.currentTime-clock)>(playing?.20:.04))v.currentTime=Math.min(clock,Number.isFinite(v.duration)?v.duration:clock)},[clock,playing])
  useEffect(()=>{const v=video.current; if(v) {if(playing) void v.play().catch(()=>{}); else v.pause()}},[playing,clip?.url])
  return <div className="relative isolate flex aspect-video items-center justify-center overflow-hidden rounded-xl bg-[#0c1726] text-white">
    {clip?.url && !error ? <video aria-label={label} ref={video} src={clip.url} muted playsInline onError={()=>{setError(true);onFail?.()}} onLoadedMetadata={e=>{const v=e.currentTarget;v.currentTime=Math.min(clock,v.duration);setOverlayVideo(v)}} className="absolute inset-0 h-full w-full object-contain"/> : example&&!error ? <div className="absolute inset-0 -z-10 bg-[#dde5f7] pt-2"><SquatFigure depth={bottoms?Math.max(0,...bottoms.map(b=>Math.abs(clock-b)<1.4?(1+Math.cos(Math.PI*(clock-b)/1.4))/2:0)):(1-Math.cos(Math.PI*(clock-1)/2))/2}/></div> : <span className="flex items-center gap-2 px-3 text-center text-sm"><Icon name="video"/>{error?'영상을 불러올 수 없어요.':'첨부된 영상이 없어요.'}</span>}
    {track&&overlayVideo&&!error&&<PoseOverlay track={track} video={overlayVideo} focus={focus}/>}
    <span className="absolute top-2 left-2 rounded-lg bg-[#101828] px-2 py-1 text-xs font-bold">{label}</span><span className="absolute right-2 bottom-2 rounded-lg bg-[#101828] px-2 py-1 text-xs font-bold tabular-nums">{timeLabel(clock)}</span>
    {focus?.direction&&Math.abs(clock*1000-focus.timeMs)<=450&&<span style={{background:sideColor[focus.direction]}} className="absolute bottom-2 left-2 rounded-lg px-2.5 py-1.5 text-sm font-bold">{describe(focus)}</span>}
  </div>
}
function usePlayback(limit=15,from=0) {
  const [clock,setClock]=useState(from),[playing,setPlaying]=useState(false)
  useEffect(()=>{if(!playing)return;let prev=performance.now();const timer=window.setInterval(()=>{const now=performance.now(),elapsed=(now-prev)/1000;prev=now;setClock(t=>Math.min(limit,t+elapsed))},33);return ()=>window.clearInterval(timer)},[playing,limit])
  useEffect(()=>{if(clock>=limit&&playing)setPlaying(false)},[clock,playing,limit])
  return {clock,seek:setClock,playing,toggle:()=>{if(clock>=limit)setClock(0); setPlaying(!playing)}}
}
function MeasurementRow({m,exercise,repCount,open,toggle,scene}: {m:Measurement;exercise:Exercise;repCount:number;open:boolean;toggle:()=>void;scene?:()=>void}) {
  const id=useId()
  return <li><button type="button" aria-expanded={open} aria-controls={id} onClick={toggle} className="grid w-full grid-cols-[minmax(0,1fr)_auto] items-center gap-x-4 px-5 py-4 text-left hover:bg-page sm:grid-cols-[minmax(0,1fr)_minmax(0,260px)_76px] sm:px-6">
      <span className="min-w-0"><span className="flex flex-wrap items-center gap-x-2.5"><strong className="text-[17px] tracking-[-.02em]">{metricNames[m.metric]}</strong><Status value={levelNames[m.level]}/></span><span className="mt-0.5 block text-[15px] text-muted">{describe(m)}</span></span>
      <span className="order-3 col-span-2 mt-1 sm:order-none sm:col-span-1 sm:mt-0"><Gauge m={m}/></span>
      <strong className="text-right text-xl tracking-[-.03em] tabular-nums">{valueText(m)}</strong></button>
    {open&&<div id={id} className="grid items-center gap-5 px-5 pb-6 sm:grid-cols-[220px_minmax(0,1fr)] sm:px-6"><PostureFigure exercise={exercise} issues={[m]} className="mx-auto w-full max-w-[220px] rounded-2xl bg-page p-2"/><div><dl className="divide-y divide-line text-[15px]">{[['측정한 순간',phaseName(m.phase,exercise)],['치우친 정도',measureUnit(m)],['나타난 횟수',m.direction?`${repCount}회 중 ${m.affectedReps}회`:'기준을 넘지 않았어요'],['균형 기준',m.unit==='PERCENT'?`${percentBase(m)}의 ${thresholds.PERCENT.slight}% 미만`:`${thresholds.DEGREE.slight}° 미만`]].map(([k,v])=><div key={k} className="grid grid-cols-[96px_minmax(0,1fr)] gap-3 py-2.5"><dt className="text-muted">{k}</dt><dd className="font-semibold">{v}</dd></div>)}</dl>{scene&&<div className="mt-3"><Button kind="secondary" onClick={scene}><Icon name="play" size={15}/>{timeLabel(m.timeMs/1000)} 장면 보기</Button></div>}</div></div>}
  </li>
}
function Result({report, threads, send, call}: {report:Report; threads:Thread[]; send:(coach:number)=>void; call:(coach:number)=>void}) {
  const [sending,setSending]=useState(false)
  const {exercise,measurements,feedback}=report, sample=isSample(report)
  const issues=measurements.filter(m=>m.direction), key=(m:Measurement)=>m.metric+m.phase
  const figure=sample&&exercise==='SQUAT', hasScene=!!report.clip?.url||figure
  const limit=report.track?.duration??10.5
  const {clock,seek,playing,toggle}=usePlayback(limit,(issues[0]?.timeMs??0)/1000)
  const [skeleton,setSkeleton]=useState(true),[opened,setOpened]=useState(issues[0]?key(issues[0]):''),[focus,setFocus]=useState<Measurement|undefined>(issues[0])
  const scene=useRef<HTMLElement>(null)
  function inspect(m:Measurement){if(playing)toggle();seek(m.timeMs/1000);setFocus(m);scene.current?.scrollIntoView({block:'nearest',behavior:'smooth'})}
  const verdict={BALANCED:'좌우가 균형이에요',SLIGHT:'약간 치우쳐 있어요',NOTABLE:'뚜렷하게 치우쳐 있어요'}[report.overallLevel]
  return <><Title title={`${exerciseNames[exercise]} 측정 결과`} desc={`${dateText(report.createdAt)}, ${report.repCount}회 반복${sample?'. 체험용 예시예요':''}`}>{(isDemo||!sample)&&<Button onClick={()=>setSending(true)}><Icon name="send" size={17}/>트레이너에게 보내기</Button>}</Title>
    {sending&&<CoachPicker result={report} threads={threads} close={()=>setSending(false)} choose={id=>{setSending(false);send(id)}} call={id=>{setSending(false);call(id)}}/>}
    {!!report.warnings?.length&&<p className="mb-4 rounded-xl bg-[#fff3dc] p-4 text-[15px] text-[#704600]">{report.warnings.join(' ')}</p>}
    <section className="mb-5 grid items-center gap-x-8 gap-y-5 rounded-[24px] bg-navy p-6 text-white sm:p-8 md:grid-cols-[minmax(0,1fr)_260px]">
      <div><h2 className="text-[34px] leading-tight font-extrabold tracking-[-.045em] sm:text-[42px]">{verdict}</h2><p className="mt-3 max-w-[560px] text-lg leading-relaxed text-[#dbe4f4]">{feedback.summary}</p>
        <h3 className="mt-7 text-base font-bold">다음에 이렇게 해 보세요</h3><ul className="mt-2.5 space-y-2">{feedback.tips.map(t=><li key={t} className="flex max-w-[560px] gap-2.5 text-base leading-relaxed text-[#dbe4f4]"><Icon name="check" size={18} className="mt-1 shrink-0 text-[#7ee2b8]"/>{t}</li>)}</ul></div>
      <PostureFigure exercise={exercise} issues={measurements} className="mx-auto w-full max-w-[260px] rounded-2xl bg-white p-3"/>
    </section>
    <div className={hasScene?'grid items-start gap-5 lg:grid-cols-[minmax(0,1fr)_420px]':'mx-auto max-w-4xl'}>
      {hasScene&&<section ref={scene} className={`${section} min-w-0 scroll-mt-24 p-4 sm:p-5 lg:sticky lg:top-24 lg:order-2`}><h2 className="mb-3 text-lg font-extrabold">{figure?'예시 장면':'내 운동 영상'}</h2>
        <MediaPanel clip={report.clip} label={figure?'예시':'내 영상'} clock={clock} playing={playing} track={skeleton?report.track:undefined} focus={focus} bottoms={figure?[1.8,5.2,8.7]:undefined} example={figure}/>
        <div className="mt-3 flex items-center gap-3"><button type="button" onClick={toggle} aria-label={playing?'일시 정지':'영상 재생'} className="grid h-11 w-11 shrink-0 place-items-center rounded-full bg-ink text-white hover:bg-[#2a3142]"><Icon name={playing?'pause':'play'} size={18}/></button><input aria-label="영상 시점" type="range" min={0} max={limit} step="any" value={clock} onChange={e=>seek(+e.target.value)} className="block min-h-11 min-w-0 flex-1 accent-brand"/></div>
        {issues.length>0?<><h3 className="mt-3 mb-2 text-sm font-bold text-muted">치우침이 보인 장면</h3><div className="grid gap-1.5">{issues.map(m=><button key={key(m)} type="button" aria-pressed={focus===m} onClick={()=>inspect(m)} className={`flex min-h-11 items-center gap-3 rounded-xl px-3 py-2 text-left text-[15px] ${focus===m?'bg-[#eef2fb] ring-1 ring-[#b9c7ee]':'bg-page hover:bg-[#e9edf5]'}`}><strong className="text-brand-dark tabular-nums">{timeLabel(m.timeMs/1000)}</strong>{describe(m)}</button>)}</div></>:<p className="mt-2 text-[15px] text-muted">치우침이 보인 장면이 없어요.</p>}
        {report.track&&<div className="mt-3"><Button kind="ghost" pressed={skeleton} onClick={()=>setSkeleton(!skeleton)}>{skeleton?'관절선 숨기기':'관절선 보기'}</Button></div>}
      </section>}
      <div className="min-w-0 space-y-5">
        {exercisePlan[exercise].phases.map((phase,i)=><section key={phase} className={`${section} overflow-hidden`}><div className="flex flex-wrap items-end justify-between gap-2 border-b border-line px-5 pt-5 pb-3 sm:px-6"><h2 className="text-xl font-extrabold tracking-[-.03em]">{phaseName(phase,exercise)}</h2>{i===0&&<p className="hidden text-sm text-muted sm:grid sm:w-[260px] sm:grid-cols-3 sm:pr-0 sm:mr-[92px]"><span className="font-bold text-[#2449db]">왼쪽</span><span className="text-center">균형</span><span className="text-right font-bold text-[#b83a10]">오른쪽</span></p>}</div>
          <ul className="divide-y divide-line">{measurements.filter(m=>m.phase===phase).map(m=><MeasurementRow key={key(m)} m={m} exercise={exercise} repCount={report.repCount} open={opened===key(m)} toggle={()=>setOpened(opened===key(m)?'':key(m))} scene={hasScene&&m.direction?()=>inspect(m):undefined}/>)}</ul></section>)}
        {!hasScene&&!sample&&<p className="text-[15px] text-muted">영상은 저장하지 않아서 지난 기록은 판정과 피드백만 볼 수 있어요.</p>}
        <section className={`${section} p-5 sm:p-6`}><h2 className="text-lg font-extrabold">통증 기록</h2><p className="mt-1 text-[15px] font-semibold">{report.pain?`${painParts[report.pain.part]} ${report.pain.level}/10, ${painTimings[report.pain.timing]}`:'기록한 통증이 없어요.'}</p><p className="mt-4 rounded-xl bg-[#fff3dc] p-3.5 text-sm leading-relaxed text-[#704600]">의학적 진단이 아닌 참고 정보입니다. 이 결과만으로 통증 원인을 판단할 수 없어요. 통증이 심하거나 계속되면 운동을 멈추고 전문의와 상담하세요.</p></section>
      </div>
    </div>
  </>
}

function Trainers({select,match,children}: {select:(id:number)=>void; match:(sport:Exercise|"")=>void; children?:ReactNode}) {
  const [sport,setSport]=useState<Exercise|''>(''),[price,setPrice]=useState(''),[status,setStatus]=useState('')
  const rows=coachList().filter(c=>(!sport||c.specialties.includes(sport))&&(!price||(c.callPrice!==null&&c.callPrice<=+price))&&(!status||c.callStatus===status))
  const ready=coachList().filter(c=>c.callStatus==='AVAILABLE'&&(!sport||c.specialties.includes(sport)))
  const filters=[{label:'통화 가격',value:price,set:setPrice,opts:[16000,18000,22000].map(won=>[String(won),`${priceText(won)} 이하`])},{label:'접속 상태',value:status,set:setStatus,opts:Object.entries(callStatusNames)}]
  const filtered=!!(sport||price||status)
  function reset(){setSport('');setPrice('');setStatus('')}
  return <><Title title="트레이너 찾기" desc="내 운동에 맞는 코치를 골라 자세를 점검해 보세요."/>
    <section className="mb-8 flex flex-wrap items-center justify-between gap-5 rounded-[20px] bg-navy p-5 text-white sm:p-6"><div className="flex min-w-0 items-center gap-4">{ready[0]&&<Avatar id={ready[0].id} size="h-14 w-14"/>}<div className="min-w-0"><h2 className="text-xl font-extrabold tracking-[-.03em]">{ready.length?'기다리지 않고 바로 연결하기':'지금 연결되는 코치가 없어요'}</h2><p className="mt-1 text-[15px] text-[#c8d3e6]">{ready.length?`지금 ${sport?`${exerciseNames[sport]}를 봐줄 수 있는 `:'연결할 수 있는 '}코치가 ${ready.length}명 있어요.`:'코치를 골라 통화 요청을 남기거나 채팅으로 물어보세요.'}</p></div></div><Button disabled={!ready.length} onClick={()=>match(sport)}>바로 매칭 시작</Button></section>
    {children}
    <div className="mb-5 flex flex-wrap items-end justify-between gap-4">
      <div role="group" aria-label="운동 종목" className="flex flex-wrap gap-2">{(['',...exercises] as const).map(s=><button key={s} aria-pressed={sport===s} onClick={()=>setSport(s)} className={`min-h-11 rounded-full px-4 text-[15px] font-bold ${sport===s?'bg-ink text-white':'border border-line bg-white hover:bg-page'}`}>{s?exerciseNames[s]:'전체'}</button>)}</div>
      <div className="grid w-full grid-cols-2 gap-2 sm:w-auto">{filters.map(f=><label key={f.label} className="block text-[13px] font-semibold text-muted">{f.label}<select className={`${field} mt-1 px-2.5 text-ink sm:w-36 block`} value={f.value} onChange={e=>f.set(e.target.value)}><option value="">전체</option>{f.opts.map(([v,label])=><option key={v} value={v}>{label}</option>)}</select></label>)}</div>
    </div>
    <div className="mb-2 flex min-h-11 items-center justify-between"><h2 className="text-lg font-extrabold">트레이너 {rows.length}명</h2>{filtered&&<Button kind="ghost" onClick={reset}>조건 초기화</Button>}</div>
    {rows.length?<div className={`${section} divide-y divide-line overflow-hidden`}>{rows.map(c=><article key={c.id} className="grid grid-cols-[72px_minmax(0,1fr)] items-center gap-x-4 gap-y-4 p-5 sm:grid-cols-[96px_minmax(0,1fr)_auto] sm:gap-x-6 sm:p-6"><Avatar id={c.id} size="h-18 w-18 sm:h-24 sm:w-24"/><div className="min-w-0"><div className="flex flex-wrap items-center gap-x-3 gap-y-1"><h3 className="text-xl font-extrabold tracking-[-.03em]">{c.name} 코치</h3><Status value={callStatusNames[c.callStatus]}/></div><p className="mt-1 text-[15px] font-semibold">{sportText(c.specialties)}</p><p className="mt-1.5 hidden text-[15px] text-muted sm:block">{c.bio}</p>{c.certification&&<p className="mt-1.5 text-sm text-muted">{c.certification}</p>}</div><div className="col-span-2 flex items-center justify-between gap-4 sm:col-span-1 sm:flex-col sm:items-end">{c.callPrice!==null?<p className="sm:text-right"><strong className="text-xl tracking-[-.03em] tabular-nums">{priceText(c.callPrice)}</strong><span className="ml-1.5 text-sm text-muted sm:ml-0 sm:block">영상통화 15분</span></p>:isDemo?<p className="text-sm text-muted">영상통화 가격 미정</p>:<span/>}<Button kind="secondary" onClick={()=>select(c.id)}>프로필 보기</Button></div></article>)}</div>:<Empty text="조건에 맞는 트레이너가 없어요. 조건을 초기화해 보세요."/>}
    <p className="mt-3 text-sm text-muted">{priceNotice}</p>
  </>
}
function Trainer({id,go,request,waiting,talking,chat}: {id:number;go:Go;request:()=>void;waiting:boolean;talking:boolean;chat:()=>void}) {
  const c=coaches[id], prices=[{title:'영상통화',cost:c.callPrice,unit:'15분'},{title:'피드백 채팅',cost:c.feedbackPrice,unit:`답변 최대 ${c.feedbackAnswerLimit}회`}]
  return <><div className="-ml-4"><Button kind="ghost" onClick={()=>go('trainers')}><Icon name="back" size={17}/>트레이너 목록</Button></div>
    <div className="mt-3 grid items-start gap-6 lg:grid-cols-[minmax(0,1fr)_340px]">
      <section className={`${section} p-6 sm:p-8`}><div className="flex flex-wrap items-center gap-5 sm:gap-7"><Avatar id={id} size="h-28 w-28 sm:h-36 sm:w-36"/><div className="min-w-0"><Status value={callStatusNames[c.callStatus]}/><h1 className="mt-1 text-[32px] leading-tight font-extrabold tracking-[-.04em] sm:text-[38px]">{c.name} 코치</h1><p className="mt-1 text-base font-semibold text-muted">{sportText(c.specialties)}</p></div></div>
        <p className="mt-7 text-xl leading-relaxed font-semibold tracking-[-.02em]">{c.bio}</p>
        <dl className="mt-7 divide-y divide-line border-t border-line">{[{title:'자격',text:c.certification||'등록한 자격이 없어요'},{title:'전문 종목',text:sportText(c.specialties)||'아직 정하지 않았어요'}].map(x=><div key={x.title} className="grid grid-cols-[96px_minmax(0,1fr)] gap-3 py-4"><dt className="text-[15px] text-muted">{x.title}</dt><dd className="text-[15px] font-semibold">{x.text}</dd></div>)}</dl>
      </section>
      <aside className="rounded-[20px] bg-navy p-6 text-white lg:sticky lg:top-24"><dl className="space-y-4">{prices.map(p=><div key={p.title} className="flex items-baseline justify-between gap-3"><dt><span className="block text-base font-bold">{p.title}</span><span className="text-sm text-[#c8d3e6]">{p.unit}</span></dt>{p.cost!==null?<dd className="text-2xl font-extrabold tracking-[-.03em] tabular-nums">{priceText(p.cost)}</dd>:isDemo&&<dd className="text-[15px] text-[#c8d3e6]">가격 미정</dd>}</div>)}</dl><div className="mt-6 grid gap-2.5"><Button disabled={!waiting&&priceMissing(c.callPrice)} onClick={waiting?()=>go('trainers'):request}><Icon name="video" size={18}/>{waiting?'남긴 통화 요청 보기':'통화 요청 남기기'}</Button><Button kind="secondary" disabled={!talking&&priceMissing(c.feedbackPrice)} onClick={chat}><Icon name="chat" size={18}/>채팅으로 영상 피드백 받기</Button><p className="text-center text-sm text-[#c8d3e6]">{prices.some(p=>priceMissing(p.cost))?'가격이 정해지지 않은 서비스는 아직 요청할 수 없어요.':priceNotice}</p></div></aside>
    </div></>
}
/* ---------- 회원의 영상통화 요청 ---------- */
const painNotice = (result:Analysis) => result.pain?`코치가 측정 결과와 함께 통증 기록(${painParts[result.pain.part]} ${result.pain.level}/10)도 볼 수 있어요.`:'코치가 측정 결과를 자세히 볼 수 있어요.'
function useNow() {
  const [now,setNow]=useState(Date.now)
  useEffect(()=>{const timer=window.setInterval(()=>setNow(Date.now()),500);return ()=>window.clearInterval(timer)},[])
  return now
}
function TimeLeft({until}: {until:number}) { useNow();return <span className="tabular-nums">{timeLabel(Math.max(0,Math.ceil((until-Date.now())/1000)))}</span> }

// coach가 있으면 그 코치에게 요청을 남기고, 없으면 지금 가능한 코치와 바로 연결해요.
function CallDialog({draft,latest,close,submit}: {draft:CallDraft;latest?:AnalysisSummary;close:()=>void;submit:(values:AutoMatch)=>Promise<void>}) {
  const dialog=useRef<HTMLDialogElement>(null)
  const [text,setText]=useState(''),[sport,setSport]=useState<Exercise|''>(draft.sport??''),[attach,setAttach]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState(''),[sent,setSent]=useState(false)
  const direct=draft.coach!==undefined, c=direct?coaches[draft.coach!]:undefined
  // 바로 매칭은 누가 받을지 몰라서, 물어볼 코치 가운데 가장 비싼 가격만큼 있어야 해요.
  const cost=c?creditCost(c.callPrice):Math.max(0,...coachList().filter(x=>x.callStatus==='AVAILABLE'&&!priceMissing(x.callPrice)&&(!sport||x.specialties.includes(sport))).map(x=>creditCost(x.callPrice))), {short,charge}=useShortage(cost)
  useEffect(()=>{const el=dialog.current;if(el&&!el.open)el.showModal();document.body.style.overflow='hidden';return ()=>{document.body.style.overflow='';el?.close()}},[])
  async function send(e:FormEvent){
    e.preventDefault();if(busy||short)return
    setBusy(true);setError('')
    try {
      const result=draft.result??(attach&&latest?await getAnalysis(latest.id):undefined)
      await submit({sport,text:text.trim(),result})
      if(direct)setSent(true)
    } catch(e) {setError(e instanceof ApiError?e.message:'요청하지 못했어요. 잠시 뒤 다시 시도해 주세요.')} finally {setBusy(false)}
  }
  return <dialog ref={dialog} aria-labelledby="call-dialog-title" onCancel={e=>{e.preventDefault();close()}} onClick={e=>{if(e.target===e.currentTarget)close()}} className="coach-picker mx-auto mt-auto mb-0 w-full max-w-none overflow-hidden rounded-t-[24px] bg-white text-ink md:my-auto md:max-w-[500px] md:rounded-[24px]">
    {sent&&c?<div role="status" className="grid justify-items-center gap-4 px-6 py-10 text-center"><span className="grid h-16 w-16 place-items-center rounded-full bg-[#16a978] text-white"><Icon name="check" size={34}/></span><div><h2 id="call-dialog-title" className="text-2xl font-extrabold tracking-[-.04em]">요청을 남겼어요</h2><p className="mt-2 text-[15px] leading-relaxed text-muted">{c.name} 코치가 통화할 수 있게 되면 알림이 떠요.<br/>알림이 오면 5분 안에 통화를 시작해 주세요.</p></div><p className="rounded-xl bg-page px-4 py-3 text-sm text-muted">요청은 7일 동안 유효하고, 그동안 다른 화면을 써도 돼요.{isDemo&&' 체험용 코치는 잠시 뒤에 알림을 보내요.'}</p><Button onClick={close}>확인</Button></div>
    :<form onSubmit={send} className="flex max-h-[90dvh] flex-col"><header className="flex items-center justify-between gap-3 px-5 pt-5 md:px-7 md:pt-6"><h2 id="call-dialog-title" className="text-2xl font-extrabold tracking-[-.035em]">{direct?'통화 요청 남기기':'바로 연결하기'}</h2><button type="button" onClick={close} aria-label="닫기" className="-mr-2 grid h-11 w-11 place-items-center rounded-xl text-muted hover:bg-page"><Icon name="close" size={22}/></button></header>
      <div className="min-h-0 flex-1 space-y-5 overflow-y-auto px-5 pt-3 pb-5 md:px-7">
        {c?<div className="flex items-center gap-4 rounded-2xl bg-page p-4"><Avatar id={draft.coach!} size="h-16 w-16"/><div className="min-w-0"><p className="text-lg font-extrabold tracking-[-.03em]">{c.name} 코치</p><p className="text-sm text-muted">지금 접속해 있지 않아도 남길 수 있어요. 응답이 늦을 수 있어요.</p></div></div>
        :<><p className="text-[15px] text-muted">지금 가능한 코치에게 한 명씩 차례로 물어봐요. 최대 3분 걸려요.</p><fieldset><legend className="mb-2 text-[15px] font-bold">운동 종목</legend><div className="flex flex-wrap gap-1.5">{(['',...exercises] as const).map(s=><button key={s} type="button" aria-pressed={sport===s} onClick={()=>setSport(s)} className={`min-h-11 rounded-full px-3.5 text-[15px] font-bold ${sport===s?'bg-ink text-white':'border border-line hover:bg-page'}`}>{s?exerciseNames[s]:'상관없음'}</button>)}</div></fieldset></>}
        <label className="block text-[15px] font-bold">코치에게 전할 말 <span className="font-normal text-muted">선택</span><textarea rows={3} maxLength={500} className={`${field} mt-2 block resize-y text-[15px] font-normal`} placeholder="예: 스쿼트할 때 오른쪽으로 쏠리는지 봐주세요." value={text} onChange={e=>setText(e.target.value)}/><span className="mt-1 block text-right text-[13px] font-normal text-muted tabular-nums">{text.length} / 500자</span></label>
        {draft.result?<div className="rounded-xl bg-[#edf2ff] p-4 text-[15px]"><p className="flex flex-wrap items-center gap-x-2.5"><strong>{exerciseNames[draft.result.exercise]} 측정 결과 첨부</strong><Status value={levelNames[draft.result.overallLevel]}/></p><p className="mt-1 text-sm text-muted">{painNotice(draft.result)}</p></div>
        :latest&&<label className="flex cursor-pointer items-start gap-3 rounded-xl border border-line p-4 text-[15px]"><input type="checkbox" checked={attach} onChange={e=>setAttach(e.target.checked)} className="mt-0.5 h-5 w-5 shrink-0 accent-brand"/><span><strong className="block">최근 {exerciseNames[latest.exercise]} 측정 결과 함께 보내기</strong><span className="text-sm text-muted">{latest.pain?'통증 기록도 코치에게 함께 보여요.':'코치가 측정 결과를 자세히 볼 수 있어요.'}</span></span></label>}
        {error&&<p role="alert" className="text-sm font-semibold text-[#b92531]">{error}</p>}</div>
      <footer className="grid gap-3 border-t border-line px-5 pt-4 pb-[max(16px,env(safe-area-inset-bottom))] md:px-7 md:pb-6"><CreditCost cost={cost} upTo={!direct}/>{short?<Button onClick={charge}>크레딧 충전하기</Button>:<Button type="submit" disabled={busy}><Icon name="video" size={18}/>{direct?'요청 남기기':'매칭 시작'}</Button>}</footer></form>}
  </dialog>
}
function Matching({match,threads,go,chat}: {match:MatchingView;threads:Thread[];go:Go;chat:(id:number)=>void}) {
  const [finding,setFinding]=useState(false)
  const {coach:id,tried,accepted,over,until}=match, name=id===undefined?'':coaches[id]?.name??''
  return <section className="mx-auto max-w-2xl rounded-[24px] bg-navy px-5 py-12 text-center text-white sm:px-10 sm:py-16">
    {finding&&<CoachPicker threads={threads} close={()=>setFinding(false)} choose={chat} result={match.result}/>}
    {over?<><span className="mx-auto grid h-24 w-24 place-items-center rounded-full bg-white/10"><Icon name="clock" size={42}/></span><h1 role="status" className="mt-7 text-[30px] font-extrabold tracking-[-.04em]">지금 연결되는 코치가 없어요</h1><p className="mt-2 text-base text-[#c8d3e6]">{isDemo&&'크레딧은 쓰지 않았어요. '}영상과 질문을 채팅으로 남겨 두면 코치가 확인하고 답해 드려요.</p><div className="mt-8 flex flex-wrap justify-center gap-2"><Button onClick={()=>setFinding(true)}><Icon name="chat" size={18}/>채팅으로 물어보기</Button><Button kind="secondary" onClick={()=>go('trainers')}>트레이너 목록</Button></div></>
    :<><div className="relative mx-auto h-32 w-32"><span aria-hidden="true" className="absolute inset-0 rounded-full bg-brand/50 motion-safe:animate-ping"/><Avatar key={id} id={id??-1} size="h-32 w-32"/></div>
      <div role="status"><h1 className="mt-8 text-[30px] font-extrabold tracking-[-.04em] sm:text-[32px]">{accepted?'코치가 수락했어요':id===undefined?'코치를 찾는 중':`${name} 코치에게 물어보는 중`}</h1><p className="mt-2 text-base text-[#c8d3e6]">{accepted?`${name} 코치와 연결하고 있어요.`:tried.length>1?'앞의 코치가 받지 못해서 다음 코치에게 넘어왔어요.':'수락하면 바로 영상통화가 시작돼요.'}</p></div>
      {!accepted&&until!==undefined&&<p className="mt-4 text-[15px] font-semibold">{match.untilLabel} <TimeLeft until={until}/></p>}
      <ol aria-label="물어본 코치" className="mx-auto mt-8 flex flex-wrap justify-center gap-2">{tried.map(q=><li key={q} className={`rounded-full px-3.5 py-2 text-sm font-semibold ${q===id?'bg-white text-ink':'bg-white/10 text-[#a9b6cc]'}`}>{coaches[q]?.name}{q!==id?', 받지 못함':accepted?', 수락':', 대기 중'}</li>)}</ol>
      <div className="mt-8"><button onClick={()=>go('trainers')} className="min-h-11 rounded-xl px-4 text-sm font-bold hover:bg-white/10">매칭 취소</button></div>
      {isDemo&&<p className="mt-4 text-sm text-[#a9b6cc]">체험용 예시 연결이에요.</p>}</>}
  </section>
}
// 회원 화면 어디에서든 뜨는 '지금 가능' 알림
function ReadyAlarm({request,busy,start,later}: {request:CallRequest;busy:boolean;start:()=>void;later:()=>void}) {
  return <section role="alertdialog" aria-label={`${coaches[request.coach].name} 코치가 지금 통화할 수 있어요`} className="request-alarm fixed inset-x-3 bottom-[76px] z-40 overflow-hidden rounded-[22px] bg-navy p-5 text-white shadow-[0_18px_50px_#0b173066] md:inset-x-auto md:top-[84px] md:right-6 md:bottom-auto md:w-[400px]">
    <div className="flex items-center justify-between gap-3 text-sm font-bold"><span className="flex items-center gap-2 text-[#7ee2b8]"><Icon name="video" size={18}/>지금 통화할 수 있어요</span><TimeLeft until={request.readyUntil??0}/></div>
    <div className="mt-4 flex items-center gap-4"><Avatar id={request.coach} size="h-14 w-14"/><div className="min-w-0"><p className="text-xl font-extrabold tracking-[-.03em]">{coaches[request.coach].name} 코치</p><p className="text-[15px] text-[#c8d3e6]">5분 안에 시작하지 않으면 다시 대기로 돌아가요.</p></div></div>
    <div className="mt-5 grid grid-cols-[1fr_1.6fr] gap-2"><button type="button" onClick={later} className="min-h-12 rounded-xl bg-white/12 text-[15px] font-bold hover:bg-white/20">나중에</button><button type="button" disabled={busy} onClick={start} className="min-h-12 rounded-xl bg-[#12a273] text-[15px] font-bold hover:bg-[#0e8a61]">통화 시작</button></div>
  </section>
}
const callLabel:Record<CallStatus,string> = {WAITING:'코치 답 대기',TRAINER_READY:'지금 가능',ACCEPTED:'통화함',DECLINED:'거절',CANCELED:'취소',TIMED_OUT:'시간 초과',EXPIRED:'만료'}
function MemberCalls({calls,busy,start,cancel,chat}: {busy:boolean;calls:CallRequest[];start:(c:CallRequest)=>void;cancel:(c:CallRequest)=>void;chat:(id:number)=>void}) {
  if(!calls.length)return null
  return <section className="mb-8"><SectionTitle title="남긴 통화 요청"/><ul className={`${section} divide-y divide-line overflow-hidden`}>{calls.map(c=><li key={c.id} className="flex flex-wrap items-center gap-x-4 gap-y-3 p-4 sm:px-5"><Avatar id={c.coach}/><div className="min-w-0 flex-1 basis-52"><p className="flex flex-wrap items-center gap-x-2.5"><strong className="text-[16px]">{coaches[c.coach].name} 코치</strong><Status value={callLabel[c.status]}/></p><p className="text-sm text-muted">{c.status==='WAITING'?`${dateText(new Date(c.expiresAt).toISOString())}까지 유효해요${c.cost?`, ${creditText(c.cost)}`:''}`:c.status==='TRAINER_READY'?<>남은 시간 <TimeLeft until={c.readyUntil??0}/></>:['DECLINED','EXPIRED'].includes(c.status)?`통화하지 못했어요. ${c.cost?`${creditText(c.cost)}을 돌려받았어요.`:'채팅으로 물어볼 수 있어요.'}`:`${dateText(c.at)} 요청`}</p></div>
    <div className="flex gap-2">{openCall(c)&&<Button kind="secondary" disabled={busy} onClick={()=>cancel(c)}>요청 취소</Button>}{c.status==='TRAINER_READY'&&<Button disabled={busy} onClick={()=>start(c)}><Icon name="video" size={17}/>통화 시작</Button>}{['DECLINED','EXPIRED'].includes(c.status)&&<Button kind="secondary" onClick={()=>chat(c.coach)}><Icon name="chat" size={17}/>채팅으로 물어보기</Button>}</div></li>)}</ul></section>
}

// 대화에 올라온 영상 중 지금 볼 영상. 고른 영상이 없으면 마지막에 올린 영상을 보여줘요.
function useThreadClip(thread?:Thread) {
  const [opened,setOpened]=useState<Clip>()
  const clips=thread?.messages.flatMap(m=>m.clip??[])??[]
  const clip=(opened&&clips.find(c=>sameClip(c,opened)))||clips.at(-1)
  return {clip,setOpened,...usePlayback(clipSeconds(clip))}
}
// 회원과 코치가 함께 쓰는 영상 재생 칸. 이동 막대는 영상 길이에 맞춰요.
function ClipPlayer({clip,clock,seek,playing,toggle,focus,label='첨부 영상',onFail}: {clip:Clip;clock:number;seek:(at:number)=>void;playing:boolean;toggle:()=>void;focus?:Measurement;label?:string;onFail?:()=>void}) {
  return <><MediaPanel clip={clip} label={label} clock={clock} playing={playing} focus={focus} bottoms={clip.url?undefined:[1.8,5.2,8.7]} onFail={onFail}/><div className="mt-2 flex items-center gap-3"><button type="button" onClick={toggle} aria-label={playing?'일시 정지':'영상 재생'} className="grid h-11 w-11 shrink-0 place-items-center rounded-full bg-ink text-white hover:bg-[#2a3142]"><Icon name={playing?'pause':'play'} size={18}/></button><input type="range" aria-label="영상 시점" min={0} max={clipSeconds(clip)} step="any" value={clock} onChange={e=>seek(+e.target.value)} className="min-h-11 min-w-0 flex-1 accent-brand"/></div></>
}
function RequestClip({clip,onFail}: {clip:Clip;onFail?:()=>void}) {
  const playback=usePlayback(clipSeconds(clip))
  return <div className="mt-2 w-full max-w-[460px]"><ClipPlayer clip={clip} label={clip.name} {...playback} onFail={onFail}/></div>
}
// result를 넘기면 측정 결과를 보낼 코치를 고르는 모달이 돼요.
function CoachPicker({threads,choose,close,result,call}: {threads:Thread[];choose:(id:number)=>void;close:()=>void;result?:Analysis;call?:(id:number)=>void}) {
  const dialog=useRef<HTMLDialogElement>(null)
  const [sport,setSport]=useState<Exercise|''>(result?.exercise??''),[picked,setPicked]=useState<number>()
  useEffect(()=>{const el=dialog.current;if(el&&!el.open)el.showModal();document.body.style.overflow='hidden';return ()=>{document.body.style.overflow='';el?.close()}},[])
  const rows=coachList().filter(c=>!sport||c.specialties.includes(sport))
  // 넓은 화면은 목록과 프로필을 나란히, 좁은 화면은 고른 뒤에 프로필만 보여줘요.
  const chosen=rows.find(c=>c.id===picked), coach=chosen??rows[0]
  const talking=(id:number)=>threads.some(t=>t.coach===id&&!ended(t)&&t.status!=='DRAFT')
  const cost=result&&coach&&!talking(coach.id)?creditCost(coach.feedbackPrice):0, {short,charge}=useShortage(cost)
  return <dialog ref={dialog} aria-labelledby="coach-picker-title" onCancel={e=>{e.preventDefault();close()}} onClick={e=>{if(e.target===e.currentTarget)close()}} className="coach-picker mx-auto mt-auto mb-0 w-full max-w-none overflow-hidden rounded-t-[24px] bg-white text-ink md:my-auto md:w-[calc(100vw-48px)] md:max-w-[1000px] md:rounded-[24px]">
    <div className="flex h-[88dvh] flex-col md:h-[min(700px,88dvh)]">
      <header className="flex items-start justify-between gap-3 border-b border-line px-5 py-5 md:px-8 md:py-6"><div><h2 id="coach-picker-title" className="text-2xl font-extrabold tracking-[-.035em] md:text-[28px]">{result?'누구에게 보낼까요?':'누구에게 물어볼까요?'}</h2>{result?<><p className="mt-1.5 flex flex-wrap items-center gap-x-2.5 text-[15px]"><strong>{exerciseNames[result.exercise]} 측정 결과</strong><Status value={levelNames[result.overallLevel]}/></p><p className="mt-1 text-sm text-muted">{painNotice(result)}</p></>:<p className="mt-1 text-[15px] text-muted">코치마다 정한 횟수만큼 답변을 받고, 다 받으면 대화가 끝나요.</p>}</div><button type="button" onClick={close} aria-label="닫기" className="-mt-1 -mr-2 grid h-11 w-11 shrink-0 place-items-center rounded-xl text-muted hover:bg-page"><Icon name="close" size={22}/></button></header>
      <div className="grid min-h-0 flex-1 grid-cols-[minmax(0,1fr)] md:grid-cols-[400px_minmax(0,1fr)]">
        <div className={`min-h-0 flex-col md:flex md:border-r md:border-line ${chosen?'hidden':'flex'}`}>
          <div role="group" aria-label="운동 종목" className="flex flex-wrap gap-1.5 px-5 pt-4 pb-2 md:px-6">{(['',...exercises] as const).map(x=><button type="button" key={x} aria-pressed={sport===x} onClick={()=>setSport(x)} className={`min-h-11 rounded-full px-3.5 text-[15px] font-bold ${sport===x?'bg-ink text-white':'border border-line hover:bg-page'}`}>{x?exerciseNames[x]:'전체'}</button>)}</div>
          <ul className="min-h-0 flex-1 space-y-1 overflow-y-auto p-2 md:p-3">{rows.map(c=><li key={c.id}><button type="button" onClick={()=>setPicked(c.id)} aria-label={`${c.name} 코치 프로필 보기`} aria-current={c.id===coach?.id?'true':undefined} className={`flex w-full items-center gap-4 rounded-2xl p-3 text-left hover:bg-page ${c.id===coach?.id?'md:bg-[#edf2ff]':''}`}><Avatar id={c.id} size="h-16 w-16"/><span className="min-w-0 flex-1"><span className="flex flex-wrap items-center gap-x-2.5"><strong className="text-[17px] tracking-[-.02em]">{c.name} 코치</strong><Status value={callStatusNames[c.callStatus]}/></span><span className="block text-sm text-muted">{sportText(c.specialties)}</span><span className="mt-0.5 block text-sm">{c.feedbackPrice!==null?<strong>{priceText(c.feedbackPrice)} </strong>:isDemo&&<strong>가격 미정 </strong>}<span className="text-muted">답변 {c.feedbackAnswerLimit}회</span>{talking(c.id)&&<strong className="ml-2 text-brand-dark">대화 중</strong>}</span></span><Icon name="chevron" size={18} className="shrink-0 text-muted"/></button></li>)}</ul>
        </div>
        {!coach?<div className="p-5"><Empty text="조건에 맞는 트레이너가 없어요."/></div>:<section aria-label={`${coach.name} 코치 프로필`} className={`min-h-0 flex-col md:flex ${chosen?'flex':'hidden'}`}>
          <div key={coach.id} className="min-h-0 flex-1 overflow-y-auto px-5 py-4 md:p-8">
            <div className="mb-2 -ml-4 md:hidden"><Button kind="ghost" onClick={()=>setPicked(undefined)}><Icon name="back" size={17}/>코치 목록</Button></div>
            <div className="flex items-center gap-5 md:gap-6"><Avatar id={coach.id} size="h-24 w-24 md:h-32 md:w-32"/><div className="min-w-0"><Status value={callStatusNames[coach.callStatus]}/><h3 className="mt-0.5 text-[28px] leading-tight font-extrabold tracking-[-.04em] md:text-[32px]">{coach.name} 코치</h3><p className="mt-1 text-[15px] font-semibold text-muted">{sportText(coach.specialties)}</p></div></div>
            <p className="mt-6 text-lg leading-relaxed font-semibold tracking-[-.02em]">{coach.bio}</p>
            <dl className="mt-6 divide-y divide-line border-t border-line text-[15px]">{[['자격',coach.certification||'등록한 자격이 없어요'],['전문',sportText(coach.specialties)]].map(([title,text])=><div key={title} className="grid grid-cols-[64px_minmax(0,1fr)] gap-3 py-3.5"><dt className="text-muted">{title}</dt><dd className="font-semibold">{text}</dd></div>)}</dl>
          </div>
          <div className="grid gap-2 border-t border-line px-5 pt-4 pb-[max(16px,env(safe-area-inset-bottom))] md:px-8 md:py-5">{!talking(coach.id)&&<div className="mb-1"><p className="flex items-baseline justify-between gap-3"><span className="text-[15px] font-semibold">피드백 채팅, 답변 최대 {coach.feedbackAnswerLimit}회</span>{coach.feedbackPrice!==null&&<strong className="text-xl tracking-[-.03em] tabular-nums">{priceText(coach.feedbackPrice)}</strong>}</p><p className="text-[13px] text-muted">{priceMissing(coach.feedbackPrice)?'코치가 아직 가격을 정하지 않아서 요청할 수 없어요.':priceNotice}</p></div>}<CreditCost cost={cost}/><Button disabled={!talking(coach.id)&&priceMissing(coach.feedbackPrice)} onClick={short?charge:()=>choose(coach.id)}><Icon name={short?'coin':'chat'} size={18}/>{short?'크레딧 충전하기':result?(talking(coach.id)?'진행 중인 대화로 보내기':'피드백 채팅으로 보내기'):talking(coach.id)?'진행 중인 대화 열기':'피드백 요청하기'}</Button>{call&&<Button kind="secondary" onClick={()=>call(coach.id)}><Icon name="video" size={18}/>통화 요청에 첨부하기</Button>}{!call&&coach.callStatus!=='AVAILABLE'&&!talking(coach.id)&&<p className="text-center text-sm text-muted">지금 {coach.callStatus==='BUSY'?'통화 중이지만':'오프라인이지만'} 요청을 남겨 둘 수 있어요.</p>}</div>
        </section>}
      </div>
    </div>
  </dialog>
}
// 답변을 몇 번 썼는지 칸으로 보여줘요.
/* ---------- 별점과 리뷰 ---------- */
const ratingWords = ['','아쉬웠어요','조금 아쉬웠어요','괜찮았어요','좋았어요','아주 좋았어요']
const REVIEW_MAX = 500
function Stars({value,size=16}: {value:number;size?:number}) {
  return <span role="img" aria-label={`별점 ${value}점`} className="inline-flex shrink-0 gap-0.5">{[1,2,3,4,5].map(n=><Icon key={n} name="star" size={size} className={n<=value?'text-[#e09a1a]':'text-[#d5dce8]'}/>)}</span>
}
function ReviewBox({question,tags,review,save,coach}: {question:string;tags:string[];review?:Review|null;save:(review:Review)=>Promise<void>;coach:number}) {
  const [editing,setEditing]=useState(!review),[rating,setRating]=useState(review?.rating??0),[text,setText]=useState(review?.text??''),[saved,setSaved]=useState(false)
  const group=useId(), {pending,error,setError,run}=useAction()
  function cancel(){setError('');setRating(review?.rating??0);setText(review?.text??'');setEditing(false)}
  function toggleTag(tag:string){setText(text.includes(tag)?text.replace(`${tag}.`,'').replace(tag,'').replace(/ {2,}/g,' ').trim():`${text.trim()} ${tag}.`.trim().slice(0,REVIEW_MAX))}
  if(!editing&&review)return <section aria-label="내가 남긴 리뷰" className="text-left"><div className="flex items-center justify-between gap-3"><div className="flex flex-wrap items-center gap-x-2.5"><strong className="text-[15px]">내가 남긴 리뷰</strong><Stars value={review.rating}/></div><Button kind="ghost" onClick={()=>{setSaved(false);setEditing(true)}}>수정</Button></div>{review.text&&<p className="text-[15px] leading-relaxed whitespace-pre-wrap break-words">{review.text}</p>}{saved&&<p role="status" className="mt-1.5 flex items-center gap-1.5 text-sm font-semibold text-[#087653]"><Icon name="check" size={16}/>리뷰를 저장했어요. {coaches[coach]?.name} 코치에게도 보여요.</p>}</section>
  return <form aria-label="리뷰 남기기" className="text-left" onSubmit={e=>{e.preventDefault();if(!rating)return;const next={rating,text:text.trim()};void run(()=>save(next)).then(ok=>{if(ok){setText(next.text);setSaved(true);setEditing(false)}})}}>
    <fieldset><legend className="text-lg font-extrabold tracking-[-.03em]">{question}</legend><div className="mt-2 flex flex-wrap items-center gap-x-3"><div className="-ml-1.5 flex">{[1,2,3,4,5].map(n=><label key={n} className="grid h-12 w-12 cursor-pointer place-items-center rounded-xl focus-within:ring-2 focus-within:ring-brand"><input type="radio" name={group} className="sr-only" aria-label={`${n}점`} checked={rating===n} onChange={()=>setRating(n)}/><Icon name="star" size={34} className={`transition ${n<=rating?'text-[#eda12a]':'text-[#d5dce8]'}`}/></label>)}</div><span aria-live="polite" className="text-[15px] font-bold">{ratingWords[rating]||<span className="font-normal text-muted">별을 눌러 주세요</span>}</span></div></fieldset>
    {rating>0&&<div className="mt-3">{rating>=4&&<div className="mb-2.5 flex flex-wrap gap-1.5">{tags.map(tag=><button key={tag} type="button" aria-pressed={text.includes(tag)} onClick={()=>toggleTag(tag)} className={`min-h-11 rounded-full px-3.5 text-sm font-semibold ${text.includes(tag)?'bg-ink text-white':'border border-line bg-white hover:bg-page'}`}>{tag}</button>)}</div>}
      <label className="block text-sm font-bold">리뷰 <span className="font-normal text-muted">선택</span><textarea rows={3} maxLength={REVIEW_MAX} className={`${field} mt-1.5 block resize-y text-[15px] font-normal`} value={text} readOnly={pending} onChange={e=>setText(e.target.value)} placeholder={rating>=4?'어떤 점이 도움이 됐나요?':'어떤 점이 아쉬웠나요?'}/></label><div className="mt-2.5 flex items-center justify-between gap-3"><span className="text-[13px] text-muted tabular-nums">{text.length} / {REVIEW_MAX}자</span><div className="flex gap-2">{review&&<Button kind="secondary" disabled={pending} onClick={cancel}>취소</Button>}<Button type="submit" disabled={pending}>{pending?'저장하는 중':review?'변경 사항 저장':'리뷰 남기기'}</Button></div></div>{error&&<p role="alert" className="mt-2 text-sm font-semibold text-[#b92531]">{error}</p>}</div>}
  </form>
}
function ThreadReview({thread,save}: {thread:Thread;save:(review:Review)=>Promise<void>}) {
  return <ReviewBox coach={thread.coach} question={`${coaches[thread.coach]?.name} 코치의 피드백은 어땠나요?`} tags={['설명이 쉬워요','답변이 자세해요','바로 따라 할 수 있어요','궁금한 점이 풀렸어요']} review={thread.review} save={save}/>
}
function CallReview({entry,save}: {entry:Coaching;save:(review:Review)=>Promise<void>}) {
  return <ReviewBox coach={entry.coach} question={`${coaches[entry.coach]?.name} 코치와의 통화는 어땠나요?`} tags={['설명이 쉬워요','자세를 꼼꼼히 봐줘요','바로 따라 할 수 있어요','친절해요']} review={entry.review} save={save}/>
}
// 코치가 보는 회원 리뷰
function ReceivedReview({review}: {review:Review}) {
  return <div className="rounded-xl bg-[#fffaf0] p-4 text-left text-ink"><p className="flex flex-wrap items-center gap-x-2.5 text-[15px]"><strong>회원이 남긴 리뷰</strong><Stars value={review.rating}/></p>{review.text&&<p className="mt-1 text-[15px] leading-relaxed whitespace-pre-wrap break-words">{review.text}</p>}</div>
}
function AnswerCount({thread}: {thread:Thread}) {
  const used=answers(thread)
  return <span className="flex items-center gap-2 text-sm font-semibold"><span aria-hidden="true" className="hidden gap-1 sm:flex">{thread.answerLimit<=8&&Array.from({length:thread.answerLimit},(_,i)=><span key={i} className={`h-2 w-4 rounded-full ${i<used?'bg-brand':'bg-[#d5dce8]'}`}/>)}</span><span className="whitespace-nowrap tabular-nums">답변 {used}/{thread.answerLimit}회</span></span>
}
const endText = (t:Thread,name:string) => t.status==='EXPIRED'?`${name} 코치가 7일 안에 답하지 않아 요청이 만료됐어요.`:t.closeReason==='ADMIN_ENDED'?'운영 사유로 종료된 대화예요.':t.status==='DECLINED'?`${name} 코치가 이번 요청을 받지 못했어요.`:t.status==='CANCELED'?'코치가 답하기 전에 요청을 취소했어요.':t.closeReason==='MEMBER_AGREED'?`${name} 코치가 종료를 제안했고, 회원님이 동의해서 끝났어요.`:t.closeReason==='MEMBER_ENDED'?'회원님이 대화를 끝냈어요.':`답변 ${t.answerLimit}회를 모두 받아서 대화가 종료됐어요.`
type ChatActions = {send:(t:Thread,draft:MessageDraft,options:SendOptions)=>Promise<number>;cancel:(t:Thread)=>Promise<void>;end:(t:Thread)=>Promise<void>;answerClose:(t:Thread,agree:boolean)=>Promise<void>;review:(t:Thread,review:Review)=>Promise<void>;load:(id:number)=>void;reloadVideo:(thread:number,video:number)=>void}
// 첨부한 측정 결과를 여는 버튼. 요약만 받은 결과는 종목과 판정을 먼저 보여줘요.
function ResultLink({result,analysis,open,openById}: {result?:Report;analysis?:AnalysisRef;open:(r:Report)=>void;openById:(id:number)=>void}) {
  const shown=result??analysis
  if(!shown)return null
  return <Button kind="secondary" onClick={()=>result?open(result):openById(shown.id)}>{exerciseNames[shown.exercise]} 측정 결과 보기{!result&&<span className="font-normal">, {levelNames[shown.overallLevel]}</span>}</Button>
}
function Chat({threads,error,active,select,actions,start,discard,open,openById}: {error:string;actions:ChatActions;discard:(t:Thread)=>void;threads:Thread[];active:number|null;select:(id:number|null)=>void;start:(id:number)=>void;open:(r:Report)=>void;openById:(id:number)=>void}) {
  const [finding,setFinding]=useState(false),[confirming,setConfirming]=useState(false)
  const [text,setText]=useState(''),[clip,setClip]=useState<Clip>(),[upload,setUpload]=useState(false),[percent,setPercent]=useState<number>()
  const {pending,error:failure,setError,run}=useAction()
  const sending=useRef<AbortController|null>(null), keep=useRef<number|undefined>(undefined)
  useEffect(()=>()=>sending.current?.abort(),[])
  const end=useRef<HTMLDivElement>(null)
  const [wide,setWide]=useState(()=>window.matchMedia('(min-width: 768px)').matches)
  useEffect(()=>{const q=window.matchMedia('(min-width: 768px)');const on=()=>setWide(q.matches);q.addEventListener('change',on);return ()=>q.removeEventListener('change',on)},[])
  const ongoing=threads.filter(t=>!ended(t)), past=threads.filter(ended)
  // 서버 모드에서는 새 메시지로 순서가 바뀌어도 열려 있는 대화를 바꾸지 않아요.
  const reading=useRef<number|undefined>(undefined)
  const shown=active??(wide?((isDemo?undefined:threads.find(t=>t.id===reading.current))??ongoing[0]??past[0])?.id:undefined)
  reading.current=shown
  const activeThread=threads.find(t=>t.id===shown)
  const cost=activeThread?.status==='DRAFT'?creditCost(coaches[activeThread.coach].feedbackPrice):0, {short,charge}=useShortage(cost)
  const {clip:playerClip,setOpened,clock,seek,playing,toggle}=useThreadClip(activeThread)
  const player=useRef<HTMLDivElement>(null)
  useEffect(()=>{if(activeThread&&activeThread.status!=='DRAFT')actions.load(activeThread.id)},[shown])
  // 답변이 가리키는 영상을 열고 그 시점으로 옮겨요.
  function watch(next:Clip,at=0){if(playing)toggle();setOpened(next);seek(at);player.current?.scrollIntoView({block:'nearest'})}
  function pick(id:number|null){sending.current?.abort();setText('');setClip(undefined);setUpload(false);seek(0);if(playing)toggle();select(id)}
  function begin(coach:number){setFinding(false);start(coach)}
  // 대화를 끝내면 바로 리뷰를 쓸 수 있게 그 칸을 보여줘요.
  const reviewArea=useRef<HTMLDivElement>(null)
  function finish(action:()=>Promise<void>){setConfirming(false);void run(action).then(ok=>{if(ok)window.requestAnimationFrame(()=>reviewArea.current?.scrollIntoView({block:'center'}))})}
  // 다른 대화로 바뀌면 쓰던 내용을 비워요. 이미 진행 중인 대화가 있어 옮겨 온 경우에는 쓰던 글을 남겨요.
  useEffect(()=>{setConfirming(false);setOpened(undefined);seek(0);if(keep.current===shown&&shown!==undefined){keep.current=undefined;return}setText('');setClip(undefined);setUpload(false);setError('')},[shown])
  function send(e:FormEvent) {
    e.preventDefault(); if(!activeThread||short||ended(activeThread)||(!text.trim()&&!clip))return; setConfirming(false)
    const thread=activeThread, draft={text:text.trim(),clip}
    void run(async()=>{
      const controller=new AbortController();sending.current=controller;setPercent(undefined)
      try {
        const id=await actions.send(thread,draft,{signal:controller.signal,onProgress:setPercent})
        if(controller.signal.aborted)return
        if(draft.clip){if(playing)toggle();setOpened(undefined);seek(0)}
        setText('');setClip(undefined);setUpload(false)
        if(id!==thread.id)select(id)
        window.requestAnimationFrame(()=>end.current?.scrollIntoView({block:'nearest'}))
      } catch(e) {
        if(controller.signal.aborted)return
        if(e instanceof ApiError&&e.threadId!==undefined){keep.current=e.threadId;select(e.threadId)}
        throw e
      }
    })
  }
  return <><Title title="영상 피드백 채팅" desc="정해진 답변 횟수 안에서 이어서 물어볼 수 있어요."><Button kind="secondary" onClick={()=>setFinding(true)}>트레이너 찾기</Button></Title>{finding&&<CoachPicker threads={threads} close={()=>setFinding(false)} choose={begin}/>}{error&&<p role="alert" className="mb-4 text-[15px] font-semibold text-[#b92531]">{error}</p>}<div className={`${section} grid grid-cols-[minmax(0,1fr)] overflow-hidden md:min-h-[600px] md:grid-cols-[300px_minmax(0,1fr)]`}>
    <aside className={`border-line md:border-r ${activeThread?'hidden md:block':''}`}>{[{title:'진행 중',list:ongoing},{title:'종료된 대화',list:past}].map(({title,list})=>(list.length>0||title==='진행 중')&&<section key={title}><h2 className="border-b border-line bg-page/60 px-4 py-3 text-sm font-extrabold">{title} {list.length}</h2>{list.length?list.map(t=><button key={t.id} onClick={()=>pick(t.id)} aria-current={shown===t.id?'true':undefined} className={`flex min-h-[80px] w-full items-center gap-3 border-b border-line p-4 text-left hover:bg-page ${shown===t.id?'bg-[#edf2ff]':''}`}><Avatar id={t.coach} size="h-12 w-12"/><span className="min-w-0 flex-1"><span className="flex items-center justify-between gap-2"><strong className="text-[15px]">{coaches[t.coach].name} 코치</strong>{!reviewable(t)?<Status value={t.closeRequestedAt?'종료 제안':threadLabel[t.status]}/>:t.review?<Stars value={t.review.rating} size={13}/>:<span className="text-[13px] font-bold whitespace-nowrap text-brand-dark">리뷰 남기기</span>}</span><span className="mt-0.5 block truncate text-sm text-muted">{(t.messages.at(-1)??t.preview)?.text||(t.messages.length||t.preview?'영상을 보냈어요':'첫 질문을 보내 주세요')}</span></span></button>):<p className="border-b border-line p-4 text-sm text-muted">진행 중인 대화가 없어요.</p>}</section>)}</aside>
    {activeThread?<section className="flex min-w-0 flex-col"><header className="flex flex-wrap items-center gap-3 border-b border-line p-3 sm:px-5"><span className="md:hidden"><Button kind="ghost" onClick={()=>pick(null)}><Icon name="back" size={17}/>목록</Button></span><Avatar id={activeThread.coach} size="h-9 w-9"/><h2 className="flex-1 font-extrabold">{coaches[activeThread.coach].name} 코치</h2>{(answering(activeThread)||activeThread.status==='CLOSED')&&<AnswerCount thread={activeThread}/>}<Status value={activeThread.closeRequestedAt?'종료 제안':threadLabel[activeThread.status]}/>{activeThread.status!=='DRAFT'&&<ReportButton coach={activeThread.coach} place="피드백 채팅"/>}{answering(activeThread)&&!confirming&&<Button kind="secondary" onClick={()=>setConfirming(true)}>대화 끝내기</Button>}</header>
      {answering(activeThread)&&confirming&&<div role="group" aria-label="대화 끝내기 확인" className="flex flex-wrap items-center justify-between gap-3 border-b border-line bg-[#fff6f7] p-4 sm:px-5"><p className="min-w-0 flex-1 basis-64 text-[15px]"><strong className="block">이 대화를 끝낼까요?</strong><span className="text-sm text-muted">아직 답변을 {answersLeft(activeThread)}회 더 받을 수 있어요. 끝내면 되돌릴 수 없어요.{!!activeThread.cost&&(answers(activeThread)?' 쓴 크레딧은 돌려받지 못해요.':` 아직 답변을 받지 않아서 ${creditText(activeThread.cost)}을 돌려받아요.`)}</span></p><div className="flex gap-2"><Button kind="secondary" onClick={()=>setConfirming(false)}>계속하기</Button><Button kind="danger" disabled={pending} onClick={()=>finish(()=>actions.end(activeThread))}>끝내기</Button></div></div>}
      <div className="max-h-[620px] flex-1 space-y-4 overflow-y-auto bg-page p-4 sm:p-5">{playerClip&&<div ref={player} className="max-w-sm"><ClipPlayer clip={playerClip} label={playerClip.name} clock={clock} seek={seek} playing={playing} toggle={toggle} onFail={playerClip.videoId===undefined?undefined:()=>actions.reloadVideo(activeThread.id,playerClip.videoId!)}/></div>}
      {activeThread.messagesError&&<div role="alert" className="flex flex-wrap items-center gap-3 text-[15px] font-semibold text-[#b92531]">{activeThread.messagesError}<Button kind="secondary" onClick={()=>actions.load(activeThread.id)}>다시 불러오기</Button></div>}{activeThread.messagesLoading&&!activeThread.messages.length&&<p role="status" className="text-center text-[15px] text-muted">메시지를 불러오는 중이에요.</p>}{activeThread.status==='DRAFT'&&!activeThread.messages.length&&<Empty text="첫 질문이나 운동 영상을 보내면 코치에게 요청이 전달돼요."/>}{activeThread.messages.map((m,i)=><div key={i} className={`flex ${m.senderRole==='MEMBER'?'justify-end':'justify-start'}`}><div className={`max-w-[85%] rounded-2xl px-4 py-3 text-[15px] leading-relaxed break-words ${m.senderRole==='MEMBER'?'bg-brand text-white':'border border-line bg-white'}`}>{m.senderRole==='TRAINER'&&<strong className="mb-1 block">{coaches[activeThread.coach].name} 코치</strong>}{m.clip&&<strong className="mb-1 block">첨부 영상: {m.clip.name}</strong>}{m.clip&&!sameClip(m.clip,playerClip)&&<Button kind="secondary" onClick={()=>watch(m.clip!)}><Icon name="play" size={14}/>이 영상 보기</Button>}<ResultLink result={m.result} analysis={m.analysis} open={open} openById={openById}/>{m.text&&<p>{m.text}</p>}{m.target&&<Button kind="ghost" onClick={()=>watch(m.target!.clip,m.target!.timeMs/1000)}><Icon name="play" size={14}/>{timeLabel(m.target.timeMs/1000)} 장면 보기</Button>}</div></div>)}{ended(activeThread)&&<p className="border-t border-[#d5dce8] pt-4 text-center text-sm text-muted">{endText(activeThread,coaches[activeThread.coach].name)}</p>}<div ref={end}/></div>
      {reviewable(activeThread)&&<div ref={reviewArea} className="border-t border-line bg-[#fffaf0] p-4 sm:px-5"><ThreadReview key={activeThread.id} thread={activeThread} save={review=>actions.review(activeThread,review)}/></div>}
      {ended(activeThread)?<div className="flex flex-wrap items-center justify-between gap-3 border-t border-line p-4 sm:px-5"><p className="text-[15px]"><strong className="block">{activeThread.status==='DECLINED'?'받지 못한 요청이에요':activeThread.status==='CANCELED'?'취소한 요청이에요':activeThread.status==='EXPIRED'?'기한이 지난 요청이에요':'종료된 대화예요'}</strong><span className="text-sm text-muted">{!!activeThread.cost&&refunded(activeThread)&&`${creditText(activeThread.cost??0)}을 돌려받았어요. `}새로 요청하면 답변을 최대 {coaches[activeThread.coach].feedbackAnswerLimit}회 받을 수 있어요.</span></p><div className="flex flex-wrap gap-2"><Button kind="secondary" onClick={()=>setFinding(true)}>다른 코치 찾기</Button><Button onClick={()=>begin(activeThread.coach)}>새로 요청하기</Button></div></div>:<form onSubmit={send} className="space-y-2 border-t border-line p-3 sm:p-4">{activeThread.closeRequestedAt&&<div role="group" aria-label="종료 제안" className="flex flex-wrap items-center justify-between gap-3 rounded-xl bg-[#fff3dc] p-4"><p className="min-w-0 flex-1 basis-64 text-[15px]"><strong className="block">{coaches[activeThread.coach].name} 코치가 대화를 종료하자고 했어요</strong><span className="text-sm text-[#704600]">아직 답변을 {answersLeft(activeThread)}회 더 받을 수 있어요. 종료하면 되돌릴 수 없어요.</span></p><div className="flex gap-2"><Button kind="secondary" disabled={pending} onClick={()=>finish(()=>actions.answerClose(activeThread,true))}>종료할게요</Button><Button disabled={pending} onClick={()=>void run(()=>actions.answerClose(activeThread,false))}>계속할게요</Button></div></div>}<CreditCost cost={cost}/>{upload&&<Upload clip={clip} onChange={setClip} label="채팅에 첨부할 영상 올리기"/>}<div className="flex flex-wrap gap-2 sm:flex-nowrap"><Button kind="secondary" pressed={upload} onClick={()=>setUpload(!upload)}><Icon name="upload" size={17}/>영상 첨부</Button><input className={`${field} min-w-0 flex-1 basis-28`} aria-label="질문 입력" placeholder="질문을 입력하세요" value={text} readOnly={pending} onChange={e=>setText(e.target.value)}/>{short?<Button onClick={charge}>크레딧 충전하기</Button>:<Button type="submit" disabled={pending||(!text.trim()&&!clip)}>{pending?'보내는 중':'전송'}</Button>}</div>{pending&&clip&&<div className="flex items-center gap-3 text-sm" role="status">영상 올리는 중{percent!==undefined&&` ${Math.round(percent)}%`}<progress aria-label="영상 올리는 중" max={100} value={percent} className="min-w-0 flex-1 accent-brand"/><Button kind="ghost" onClick={()=>sending.current?.abort()}>취소</Button></div>}{failure&&<p role="alert" className="text-sm font-semibold text-[#b92531]">{failure}</p>}<p className="text-[13px] text-muted">{answering(activeThread)?`답변을 ${answersLeft(activeThread)}회 더 받을 수 있어요. 모두 받으면 대화가 자동으로 종료돼요.`:`코치가 요청을 수락하면 답변을 최대 ${activeThread.answerLimit}회 받을 수 있어요.`}</p>{activeThread.status==='DRAFT'&&<div className="-ml-3"><Button kind="ghost" onClick={()=>discard(activeThread)}>작성 취소</Button></div>}{activeThread.status==='REQUESTED'&&(confirming?<div role="group" aria-label="요청 취소 확인" className="flex flex-wrap items-center justify-between gap-2 rounded-xl bg-page p-3"><p className="text-[15px] font-semibold">코치에게 보낸 요청을 취소할까요?{!!activeThread.cost&&` ${activeThread.cost}크레딧을 돌려받아요.`}</p><div className="flex gap-2"><Button kind="secondary" onClick={()=>setConfirming(false)}>계속 기다리기</Button><Button kind="danger" disabled={pending} onClick={()=>{setConfirming(false);void run(()=>actions.cancel(activeThread))}}>요청 취소</Button></div></div>:<div className="-ml-3"><Button kind="ghost" onClick={()=>setConfirming(true)}>요청 취소</Button></div>)}</form>}
    </section>:<div className="hidden place-content-center p-5 md:grid"><Empty text="대화를 선택하면 여기에 표시돼요."/></div>}
  </div></>
}

const phaseText={PREPARING:'카메라 준비 중',CONNECTING:'연결 중',CONNECTED:'연결 안정',RECONNECTING:'다시 연결 중',ENDED:'통화 끝남'}
function Call({call,finish,fail}: {call:ActiveCall;finish:()=>void;fail:(callId:number,reason?:string)=>void}) {
  const {coach:id,member}=call
  // isDemo는 실행 중에 바뀌지 않아서 훅 순서가 바뀌지 않아요. 체험 모드는 카메라를 열지 않아요.
  const live=isDemo?undefined:useLiveCall(call,fail), [notice,setNotice]=useState('')
  const peerVideo=!!live?.remoteStream?.getVideoTracks().length, myVideo=!!live?.localStream&&(live.camera||live.sharing)
  const attempt=(action:()=>Promise<void>,message:string)=>{setNotice('');action().catch(()=>setNotice(message))}
  const {result:report,error:resultError,retry}=useAttached(call.result,call.analysisId)
  const [seconds,setSeconds]=useState(0),[demoMic,setMic]=useState(true),[demoCamera,setCamera]=useState(true),[demoFront,setFront]=useState(true),[demoShare,setShare]=useState(false),[chat,setChat]=useState(false),[text,setText]=useState(''),[demoMessages,setMessages]=useState<string[]>([])
  const mic=live?.mic??demoMic, camera=live?.camera??demoCamera, front=live?.front??demoFront, share=live?.sharing??demoShare
  const messages=live?.messages??demoMessages.map(text=>({text,mine:true}))
  // 서버 모드는 두 사람이 연결된 시각(connectedAt)부터 재요.
  useEffect(()=>{const start=call.connectedAt?Date.parse(call.connectedAt):isDemo?Date.now():undefined;if(start===undefined)return;const timer=window.setInterval(()=>setSeconds(Math.max(0,Math.floor((Date.now()-start)/1000))),300);return ()=>window.clearInterval(timer)},[call.connectedAt])
  const controls:[IconName,string,string,boolean,boolean,()=>void][]=[['mic','마이크',mic?'마이크 끄기':'마이크 켜기',mic,!mic,()=>live?live.toggleMic():setMic(!mic)],['video','카메라',camera?'카메라 끄기':'카메라 켜기',camera,!camera,()=>live?live.toggleCamera():setCamera(!camera)],['flip',front?'전면':'후면','카메라 전환',!front,false,()=>live?attempt(live.flipCamera,'카메라를 바꾸지 못했어요.'):setFront(!front)],['monitor','화면 공유',share?'공유 중지':'화면 공유',share,false,()=>live?attempt(live.toggleShare,'화면을 공유하지 못했어요. 이 브라우저에서는 안 될 수 있어요.'):setShare(!share)],['chat','채팅','통화 중 채팅',chat,false,()=>setChat(!chat)]]
  return <div className="grid items-stretch gap-4 lg:grid-cols-[minmax(0,1fr)_340px]"><section aria-label="영상 코칭" className="min-w-0 overflow-hidden rounded-[24px] bg-navy text-white">
      <div className="relative isolate grid h-[420px] place-content-center overflow-hidden text-center sm:h-[520px]">
        {isDemo&&!member&&id<3&&<img src={`/form-coach-${id}.webp`} alt="" className="absolute inset-0 -z-10 h-full w-full scale-125 object-cover opacity-35 blur-2xl"/>}
        <div className="absolute inset-x-5 top-5 flex items-center justify-between"><span className="text-lg font-bold tabular-nums">{timeLabel(seconds)}</span><span className="flex items-center gap-2 text-sm font-semibold"><span className={`h-2 w-2 rounded-full ${!live||live.phase==='CONNECTED'?'bg-[#3ddc9f]':'bg-[#e8961a]'}`}/>{live?phaseText[live.phase]:'연결 안정'}</span></div>
        {live?.remoteStream&&<LiveVideo stream={live.remoteStream} label="상대 영상" className={peerVideo?'absolute inset-0 -z-10 h-full w-full object-contain':'sr-only'}/>}
        {!peerVideo&&(member?<MemberBadge name={member} size="mx-auto h-36 w-36 text-4xl sm:h-48 sm:w-48 sm:text-5xl"/>:<Avatar id={id} size="mx-auto h-36 w-36 sm:h-48 sm:w-48"/>)}<h1 className={peerVideo?'absolute bottom-3 left-5 text-lg font-extrabold drop-shadow-[0_1px_3px_#000]':'mt-5 text-2xl font-extrabold tracking-[-.03em]'}>{member?`${member} 회원`:`${coaches[id]?.name??''} 코치`}</h1><p role="status" className="mt-1 min-h-6 text-[15px] text-[#c8d3e6]">{notice||(share?'화면 공유 중':'')}</p>
        {live?.error&&<div className="absolute inset-0 z-20 grid place-content-center justify-items-center gap-4 bg-navy px-6"><p role="alert" className="text-base font-semibold">{live.error}</p><Button onClick={finish}>확인</Button></div>}
        <div className="absolute right-4 bottom-2 grid h-24 w-20 place-content-center gap-1.5 rounded-2xl bg-[#22314c] text-center text-xs ring-1 ring-white/20 sm:h-32 sm:w-44">{myVideo?<LiveVideo stream={live.localStream!} muted label="내 화면" className={`absolute inset-0 h-full w-full rounded-2xl object-cover ${live.front&&!live.sharing?'-scale-x-100':''}`}/>:<><Icon name={camera?'user':'video'} size={22} className="mx-auto"/>{camera?'내 화면':'카메라 꺼짐'}</>}</div>
      </div>
      <div className="grid grid-cols-6 gap-1 px-2 pt-5 pb-3 sm:mx-auto sm:max-w-lg">{controls.map(([icon,name,label,on,off,toggle])=><button key={icon} aria-label={label} aria-pressed={on} onClick={toggle} className="group grid justify-items-center gap-2 text-[13px] font-semibold text-[#c8d3e6]"><span className={`relative grid h-12 w-12 place-items-center rounded-full transition sm:h-14 sm:w-14 ${off?'bg-white text-ink':on&&!['mic','video'].includes(icon)?'bg-brand text-white':'bg-white/12 text-white group-hover:bg-white/22'}`}><Icon name={icon} size={21}/>{off&&<span aria-hidden="true" className="absolute h-0.5 w-7 rotate-45 rounded bg-[#d92f3c]"/>}</span>{name}</button>)}<button onClick={finish} className="group grid justify-items-center gap-2 text-[13px] font-semibold text-white"><span className="grid h-12 w-12 place-items-center rounded-full bg-[#d92f3c] group-hover:bg-[#b92531] sm:h-14 sm:w-14"><Icon name="phone" size={21}/></span>종료</button></div>
      {isDemo&&<p className="px-4 pb-5 text-center text-[13px] text-[#a9b6cc]">예시 통화 화면이에요. 실제 영상이나 소리는 전송되지 않아요.</p>}
    </section>
    <aside className={`${section} flex min-w-0 flex-col p-5`}><h2 className="mb-4 text-xl font-extrabold tracking-[-.03em]">{chat?'통화 중 채팅':member?'회원의 측정 결과':'공유한 측정 결과'}</h2>{chat?<><div className="mb-3 min-h-24 flex-1 space-y-2 overflow-y-auto" aria-live="polite">{messages.length?messages.map((m,i)=><p key={i} className={`w-fit max-w-[90%] rounded-2xl px-3.5 py-2 text-[15px] break-words ${m.mine?'ml-auto bg-brand text-white':'bg-page'}`}>{m.text}</p>):<p className="text-[15px] text-muted">{member?'회원':'코치'}에게 보낼 메시지를 입력해 보세요.</p>}</div><form className="flex gap-2" onSubmit={e=>{e.preventDefault();if(!text.trim())return;if(!live){setMessages([...demoMessages,text.trim()]);setText('')}else if(live.sendChat(text.trim())){setNotice('');setText('')}else setNotice('메시지를 보내지 못했어요. 연결을 확인하고 다시 보내 주세요.')}}><input maxLength={live?500:undefined} className={`${field} min-w-0`} aria-label="통화 채팅 메시지" value={text} onChange={e=>setText(e.target.value)}/><Button type="submit" disabled={!text.trim()}>전송</Button></form><Button kind="ghost" onClick={()=>setChat(false)}>측정 결과 보기</Button></>:report&&member?<MemberResult result={report}/>:report?<><div className="flex items-center justify-between gap-2"><p className="text-lg font-extrabold">{exerciseNames[report.exercise]}</p><Status value={levelNames[report.overallLevel]}/></div><PostureFigure exercise={report.exercise} issues={report.measurements} className="mx-auto my-3 w-full max-w-[220px]"/><ul className="divide-y divide-line border-t border-line">{report.measurements.filter(m=>m.direction).map(m=><li key={m.metric+m.phase} className="py-3 text-[15px]"><strong className="block">{describe(m)}</strong><span className="text-sm text-muted">{phaseName(m.phase,report.exercise)}, {measureUnit(m)}</span></li>)}</ul></>:resultError?<div role="alert" className="grid justify-items-start gap-3 text-[15px] font-semibold text-[#b92531]">{resultError}<Button kind="secondary" onClick={retry}>다시 불러오기</Button></div>:call.analysisId!==undefined?<p role="status" className="text-[15px] text-muted">측정 결과를 불러오는 중이에요.</p>:<div className="text-[15px] leading-relaxed text-muted"><p>{member?'이 회원은 측정 결과를 첨부하지 않았어요.':'첨부한 측정 결과가 없어요. 측정 결과 화면의 ‘트레이너에게 보내기’로 통화 요청에 첨부하면 코치와 같이 볼 수 있어요.'}</p><div className="mt-4"><Button kind="secondary" onClick={()=>setChat(true)}><Icon name="chat" size={17}/>채팅 열기</Button></div></div>}</aside></div>
}
function Summary({entry,chat,go,save}: {save:(entry:Coaching,review:Review)=>Promise<void>;entry?:Coaching;chat:(id:number)=>void;go:Go}) {
  if(!entry)return <Empty text="아직 완료된 통화가 없어요."/>
  const coach=coaches[entry.coach]
  if(entry.failed)return <section className={`${section} mx-auto grid max-w-xl justify-items-center gap-5 px-6 py-12 text-center`}><Avatar id={entry.coach} size="h-24 w-24"/><div><h1 className="text-[30px] font-extrabold tracking-[-.04em]">통화를 연결하지 못했어요</h1><p role="alert" className="mt-1.5 text-base text-muted">{entry.failed}</p></div><p className="text-[15px] text-muted">영상과 질문을 채팅으로 남겨 두면 코치가 확인하고 답해 드려요.</p><div className="flex flex-wrap justify-center gap-2"><Button kind="secondary" onClick={()=>go('trainers')}>트레이너 목록</Button><Button onClick={()=>chat(entry.coach)}><Icon name="chat" size={18}/>채팅으로 물어보기</Button></div></section>
  return <section className={`${section} mx-auto grid max-w-xl grid-cols-[minmax(0,1fr)] justify-items-center gap-5 px-4 py-10 text-center sm:px-8`}><Avatar id={entry.coach} size="h-24 w-24"/><div><h1 className="text-[30px] font-extrabold tracking-[-.04em]">통화가 끝났어요</h1><p className="mt-1.5 text-base text-muted">{coach?.name} 코치와 {timeLabel(entry.duration)} 동안 통화했어요.</p></div>{callReviewable(entry)&&<div className="w-full rounded-2xl bg-[#fffaf0] p-4 sm:p-5"><CallReview key={entry.id} entry={entry} save={review=>save(entry,review)}/></div>}<p className="text-[15px] text-muted">더 물어볼 것이 있으면 영상과 질문을 채팅으로 보내 보세요.</p><div className="flex flex-wrap justify-center gap-2"><Button kind="secondary" onClick={()=>go('profile')}>코칭 기록 보기</Button><Button onClick={()=>chat(entry.coach)}><Icon name="chat" size={18}/>채팅으로 이어서 물어보기</Button></div><ReportButton coach={entry.coach} place="영상통화"/></section>
}
function CoachingHistory({history,save}: {history:Coaching[];save:(entry:Coaching,review:Review)=>Promise<void>}) {
  const [writing,setWriting]=useState<number>()
  return <section><SectionTitle title="코칭 기록"/>{history.length?<div className={`${section} divide-y divide-line`}>{history.map(h=><div key={h.id} className="p-4 sm:px-5"><div className="flex items-center gap-3.5"><Avatar id={h.coach}/><div className="min-w-0 flex-1"><strong className="text-[15px]">{coaches[h.coach]?.name} 코치</strong><p className="text-sm text-muted">{h.id===0?'예시, ':''}{dateText(h.endedAt)}, {timeLabel(h.duration)} 통화</p></div>{callReviewable(h)&&!h.review&&writing!==h.id&&<Button kind="secondary" onClick={()=>setWriting(h.id)}>리뷰 남기기</Button>}<ReportButton coach={h.coach} place="영상통화"/></div>{(h.review||writing===h.id)&&<div className="mt-3 rounded-xl bg-[#fffaf0] p-4"><CallReview entry={h} save={review=>save(h,review)}/></div>}</div>)}</div>:<Empty text="영상통화를 마치면 여기에 기록돼요."/>}</section>
}
const dayKey = (iso:string|Date) => new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Seoul'}).format(new Date(iso))
const monthText = (month:string) => `${+month.slice(0,4)}년 ${+month.slice(5)}월`
const shiftMonth = (month:string,by:number) => new Date(Date.UTC(+month.slice(0,4),+month.slice(5)-1+by,1)).toISOString().slice(0,7)
const lastDay = (month:string) => new Date(Date.UTC(+month.slice(0,4),+month.slice(5),0)).getUTCDate()
const levelColor:Record<Level,string> = {BALANCED:'#16a978',SLIGHT:'#e8961a',NOTABLE:'#e5484d'}
const mainDirection = (r:AnalysisSummary) => r.issues.find(i=>i.level===r.overallLevel)?.direction
// 수평계처럼 치우친 쪽으로 내려가는 선. 많이 치우칠수록 더 기울어요.
function TiltMark({level,direction,className=''}: {level:Level;direction?:Direction|null;className?:string}) {
  const turn=(direction==='LEFT'?-1:1)*{BALANCED:0,SLIGHT:14,NOTABLE:28}[level]
  return <svg viewBox="0 0 40 28" aria-hidden="true" className={className}><path d="M4 14H36" stroke="#cfd7e4" strokeWidth="2" strokeDasharray="2 4" strokeLinecap="round"/><g transform={`rotate(${turn} 20 14)`}><path d="M5 14H35" stroke={levelColor[level]} strokeWidth="5" strokeLinecap="round"/></g><circle cx="20" cy="14" r="3.5" fill="white" stroke={levelColor[level]} strokeWidth="2"/></svg>
}
// 균형이면 서버가 방향을 주지 않으므로 크기끼리만 비교해요.
function compareText(now:Measurement,before:Measurement) {
  if(now.direction&&before.direction&&now.direction!==before.direction)return {tone:'same',text:`${directionNames[before.direction]}에서 ${directionNames[now.direction]}으로 바뀌었어요`} as const
  const change=now.value-before.value, size=valueText({value:Math.abs(change),unit:now.unit})+(now.unit==='PERCENT'?'p':'')
  if(Math.abs(change)<(now.unit==='DEGREE'?1:2))return {tone:'same',text:'지난 기록과 거의 같아요'} as const
  return change<0?{tone:'better',text:`${size} 줄었어요`} as const:{tone:'worse',text:`${size} 더 틀어졌어요`} as const
}
function CompareRow({now,before,exercise}: {now:Measurement;before?:Measurement;exercise:Exercise}) {
  const {slight,notable}=thresholds[now.unit], max=notable*1.5
  const place=(m:Measurement)=>50+50*Math.max(-1,Math.min(1,(m.direction?(m.direction==='LEFT'?-m.value:m.value):0)/max))
  const change=before&&compareText(now,before), a=before&&place(before), b=place(now), safe=50*slight/max
  return <li className="py-4"><div className="flex flex-wrap items-baseline justify-between gap-x-3"><strong className="text-[15px]">{metricNames[now.metric]}{exercisePlan[exercise].phases.length>1&&<span className="ml-1.5 text-[13px] font-medium text-muted">{phaseName(now.phase,exercise)}</span>}</strong>{change&&<span className={`text-sm font-bold ${change.tone==='better'?'text-[#087653]':change.tone==='worse'?'text-[#b92531]':'text-muted'}`}>{change.text}</span>}</div>
    <div aria-hidden="true" className="relative my-1.5 h-8"><span className="absolute inset-x-0 top-3 h-2 rounded-full bg-[#eceff5]"/><span style={{left:`${50-safe}%`,width:`${2*safe}%`}} className="absolute top-3 h-2 rounded-full bg-[#c5ead9]"/><span className="absolute top-2 left-1/2 h-4 w-0.5 -translate-x-1/2 rounded bg-[#8b96aa]"/>
      {a!==undefined&&<><span style={{left:`${Math.min(a,b)}%`,width:`${Math.abs(a-b)}%`}} className="absolute top-3.5 h-1 bg-[#8b96aa]"/><span style={{left:`${a}%`}} className="absolute top-2 h-4 w-4 -translate-x-1/2 rounded-full border-[3px] border-[#8b96aa] bg-white"/></>}
      <span style={{left:`${b}%`,background:now.direction?sideColor[now.direction]:'#16a978'}} className="absolute top-1 h-6 w-6 -translate-x-1/2 rounded-full border-[3px] border-white shadow-[0_1px_4px_#14171f55]"/></div>
    <p className="text-sm text-muted">{before&&<>{before.direction?`${directionNames[before.direction]} `:''}{valueText(before)}에서 </>}<strong className="text-ink">{now.direction?`${directionNames[now.direction]} `:''}{valueText(now)}</strong>{before?'로':''}</p></li>
}
function BalanceCalendar({reports,open,go}: {reports:AnalysisSummary[];open:(id:number)=>void;go:Go}) {
  const today=dayKey(new Date())
  const [month,setMonth]=useState(today.slice(0,7)),[exercise,setExercise]=useState<Exercise>(),[picked,setPicked]=useState<string>(),[records,setRecords]=useState<AnalysisSummary[]>([]),[versus,setVersus]=useState<number>()
  const [detail,setDetail]=useState<{now:Analysis;before?:Analysis}>(),[failed,setFailed]=useState(false)
  const kind=exercise??reports[0]?.exercise??'SQUAT', own=reports.some(r=>!isSample(r))
  // 지난달 기록과도 비교할 수 있게 석 달 치(최대 92일)를 불러와요.
  useEffect(()=>{
    let live=true
    setFailed(false)
    listAnalyses({from:`${shiftMonth(month,-2)}-01`,to:`${month}-${lastDay(month)}`}).then(items=>{if(live)setRecords(items)},()=>{if(live){setRecords([]);setFailed(true)}})
    return ()=>{live=false}
  },[month,reports])
  const list=records.filter(r=>r.exercise===kind&&(!own||!isSample(r)))
  const byDay=new Map<string,AnalysisSummary>()
  for(const r of list)if(dayKey(r.createdAt).startsWith(month)&&!byDay.has(dayKey(r.createdAt)))byDay.set(dayKey(r.createdAt),r)
  const day=picked&&byDay.has(picked)?picked:[...byDay.keys()][0], current=day?byDay.get(day):undefined
  const earlier=current?list.slice(list.indexOf(current)+1):[], base=earlier.find(r=>r.id===versus)??earlier[0]
  useEffect(()=>{
    let live=true
    if(!current){setDetail(undefined);return}
    Promise.all([getAnalysis(current.id),base&&getAnalysis(base.id)]).then(([now,before])=>{if(live)setDetail({now,before})},()=>{if(live){setDetail(undefined);setFailed(true)}})
    return ()=>{live=false}
  },[current?.id,base?.id])
  const pairs=detail?.now.measurements.map(now=>({now,before:detail.before?.measurements.find(m=>m.metric===now.metric&&m.phase===now.phase)}))??[]
  const changes=pairs.flatMap(p=>p.before?[compareText(p.now,p.before).tone]:[]), better=changes.filter(t=>t==='better').length, worse=changes.filter(t=>t==='worse').length
  const headline=!base?'비교할 이전 기록이 없어요':better>worse?'지난 기록보다 균형에 가까워졌어요':worse>better?'지난 기록보다 더 틀어졌어요':better?'좋아진 항목과 더 틀어진 항목이 있어요':'지난 기록과 비슷해요'
  const blanks=new Date(`${month}-01T00:00:00Z`).getUTCDay()
  function turn(by:number){setMonth(shiftMonth(month,by));setPicked(undefined);setVersus(undefined)}
  return <section className="mb-9"><SectionTitle title="좌우 균형 캘린더"/>
    <div className={`${section} grid grid-cols-[minmax(0,1fr)] overflow-hidden lg:grid-cols-[minmax(0,1fr)_420px]`}>
      <div className="p-4 sm:p-6">
        <div className="mb-4 flex flex-wrap items-center justify-between gap-3"><div className="-ml-2 flex items-center"><button type="button" onClick={()=>turn(-1)} aria-label="이전 달" className="grid h-11 w-11 place-items-center rounded-xl hover:bg-page"><Icon name="back" size={20}/></button><h3 aria-live="polite" className="min-w-32 text-center text-xl font-extrabold tracking-[-.03em] tabular-nums">{monthText(month)}</h3><button type="button" disabled={month>=today.slice(0,7)} onClick={()=>turn(1)} aria-label="다음 달" className="grid h-11 w-11 place-items-center rounded-xl hover:bg-page disabled:text-[#c3cbd8]"><Icon name="chevron" size={20}/></button></div>
          <div role="group" aria-label="운동 종목" className="flex flex-wrap gap-1.5">{exercises.map(e=><button key={e} type="button" aria-pressed={kind===e} onClick={()=>{setExercise(e);setPicked(undefined);setVersus(undefined)}} className={`min-h-11 rounded-full px-3.5 text-[15px] font-bold ${kind===e?'bg-ink text-white':'border border-line hover:bg-page'}`}>{exerciseNames[e]}</button>)}</div></div>
        <div aria-hidden="true" className="grid grid-cols-7 pb-1 text-center text-[13px] font-semibold text-muted">{['일','월','화','수','목','금','토'].map(d=><span key={d}>{d}</span>)}</div>
        <div className="grid grid-cols-7 gap-1">{Array.from({length:blanks},(_,i)=><span key={`b${i}`}/>)}{Array.from({length:lastDay(month)},(_,i)=>{
          const key=`${month}-${String(i+1).padStart(2,'0')}`, r=byDay.get(key), number=<span className={`text-[13px] font-semibold tabular-nums ${key===today?'grid h-6 min-w-6 place-items-center rounded-full bg-ink px-1 text-white':r?'grid h-6 place-items-center':'grid h-6 place-items-center text-[#8590a3]'}`}>{i+1}</span>
          return r?<button key={key} type="button" aria-pressed={key===day} aria-label={`${i+1}일, ${levelNames[r.overallLevel]}, ${issueText(r.issues)}`} onClick={()=>{setPicked(key);setVersus(undefined)}} className={`flex h-16 flex-col items-center justify-start gap-0.5 rounded-xl pt-1.5 sm:h-20 sm:pt-2 ${key===day?'bg-[#e6ecff] ring-2 ring-brand':'bg-page hover:bg-[#e6eaf2]'}`}>{number}<TiltMark level={r.overallLevel} direction={mainDirection(r)} className="h-7 w-9 sm:h-9 sm:w-12"/></button>:<span key={key} className="flex h-16 flex-col items-center pt-1.5 sm:h-20 sm:pt-2">{number}</span>
        })}</div>
        <div className="mt-4 flex flex-wrap items-center gap-x-5 gap-y-1 text-[13px] text-muted">{(['BALANCED','SLIGHT','NOTABLE'] as Level[]).map(l=><span key={l} className="flex items-center gap-1.5"><TiltMark level={l} className="h-5 w-7"/>{levelNames[l]}</span>)}<span>선이 내려간 쪽으로 치우쳤어요</span></div>
        {!own&&(isDemo||reports.length>0)&&<p className="mt-2 text-[13px] text-muted">아직 측정 기록이 없어 예시를 보여드려요.</p>}
      </div>
      <div className="border-t border-line p-5 sm:p-6 lg:border-t-0 lg:border-l">{failed?<p role="alert" className="text-[15px] font-semibold text-[#b92531]">기록을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요.</p>:!current?<div className="grid h-full place-content-center justify-items-center gap-4 py-8 text-center"><p className="text-[15px] text-muted">{monthText(month)}에는 {exerciseNames[kind]} 기록이 없어요.</p><Button kind="secondary" onClick={()=>go('analysis')}>측정하러 가기</Button></div>:<>
        <div className="flex items-center justify-between gap-3"><p className="text-[15px] font-semibold text-muted">{dateText(current.createdAt)} {exerciseNames[kind]}</p><Status value={levelNames[current.overallLevel]}/></div>
        <h3 aria-live="polite" className="mt-1.5 text-2xl leading-snug font-extrabold tracking-[-.04em]">{headline}</h3>
        {base?<label className="mt-4 flex items-center justify-between gap-3 text-sm font-semibold text-muted">비교할 기록<select className={`${field} max-w-56 text-ink`} value={base.id} onChange={e=>setVersus(+e.target.value)}>{earlier.map((r,i)=><option key={r.id} value={r.id}>{dateText(r.createdAt)}{i===0?' (직전)':i===earlier.length-1?' (가장 오래된)':''}</option>)}</select></label>:<p className="mt-2 text-[15px] text-muted">다음에 측정하면 이 기록과 비교해 드려요.</p>}
        <div className="mt-4 flex items-center justify-between text-[13px] font-bold"><span className="text-[#2449db]">왼쪽</span>{base&&<span className="flex items-center gap-3 font-medium text-muted"><span className="flex items-center gap-1.5"><span className="h-3 w-3 rounded-full border-2 border-[#8b96aa]"/>{dateText(base.createdAt)}</span><span className="flex items-center gap-1.5"><span className="h-3 w-3 rounded-full bg-ink"/>{dateText(current.createdAt)}</span></span>}<span className="text-[#b83a10]">오른쪽</span></div>
        <ul className="divide-y divide-line">{pairs.map(p=><CompareRow key={p.now.metric+p.now.phase} now={p.now} before={p.before} exercise={kind}/>)}</ul>
        <div className="mt-2 grid"><Button kind="secondary" onClick={()=>open(current.id)}>이날 결과 자세히 보기</Button></div></>}</div>
    </div></section>
}
function SportTrend({exercise,records,open}: {exercise:Exercise;records:AnalysisSummary[];open:(id:number)=>void}) {
  const last=records.at(-1), name=exerciseNames[exercise]
  if(!last)return <div className="p-5 sm:p-6"><h3 className="text-base font-bold">{name}</h3><p className="mt-3 text-[15px] text-muted">아직 측정한 기록이 없어요.</p></div>
  const height:Record<Level,string>={BALANCED:'h-2.5 bg-[#16a978]',SLIGHT:'h-5 bg-[#eda12a]',NOTABLE:'h-8 bg-[#e5484d]'}
  return <button onClick={()=>open(last.id)} className="p-5 text-left hover:bg-page sm:p-6"><span className="flex items-center justify-between"><strong className="text-base">{name}</strong><SportFigure sport={name} className="h-9 w-12 text-brand-dark"/></span><span className="mt-2 block text-[26px] leading-tight font-extrabold tracking-[-.04em]">{levelNames[last.overallLevel]}</span><span className="mt-1 block text-[15px]">{issueText(last.issues)}</span>
    {records.length>1&&<span role="img" aria-label={`최근 ${records.length}번: ${records.map(r=>levelNames[r.overallLevel]).join(', ')}`} className="mt-4 flex h-8 items-end gap-1.5">{records.map(r=><span key={r.id} className={`w-5 rounded-[4px] ${height[r.overallLevel]}`}/>)}</span>}
    <span className="mt-3 block text-sm text-muted">{dateText(last.createdAt)}{records.length>1?`, 최근 ${records.length}번 기록`:' 첫 기록'}</span></button>
}
function Profile({saveReview,reports,history,open,go,user,children}: {saveReview:(entry:Coaching,review:Review)=>Promise<void>;children?:ReactNode;reports:AnalysisSummary[];history:Coaching[];open:(id:number)=>void;go:Go;user?:Member}) {
  const actual=reports.filter(r=>!isSample(r))
  const recent=[...(actual.length?actual:reports)].reverse()
  const pains=reports.filter(r=>r.pain)
  return <><Title title={user?`${user.name}님의 기록`:'마이페이지'} desc="종목별로 좌우 균형이 어떻게 달라졌는지 확인해 보세요."><div className="flex flex-wrap gap-2"><a href={INQUIRY_FORM} target="_blank" rel="noreferrer" aria-label="문의하기, 새 창" className="inline-flex min-h-11 items-center justify-center rounded-xl border border-line bg-white px-4 py-2 text-sm font-bold text-ink transition hover:bg-page">문의하기</a><Button kind="secondary" onClick={()=>go(user?.role==='트레이너'?'studio':'auth')}>{user?.role==='트레이너'?'트레이너 화면':user?'계정 전환':isDemo?'로그인 / 회원가입':'로그인'}</Button></div></Title>
    {children}
    <section className="mb-9"><SectionTitle title="종목별 최근 판정"/>{!actual.length&&(isDemo||reports.length>0)&&<p className="-mt-2 mb-3 text-[15px] text-muted">아직 측정 기록이 없어 예시를 보여드려요.</p>}<div className={`${section} grid divide-y divide-line overflow-hidden sm:grid-cols-3 sm:divide-x sm:divide-y-0`}>{exercises.map(e=><SportTrend key={e} exercise={e} records={recent.filter(r=>r.exercise===e).slice(-7)} open={open}/>)}</div></section>
    <BalanceCalendar reports={reports} open={open} go={go}/>
    <div className="grid grid-cols-[minmax(0,1fr)] gap-8 lg:grid-cols-[repeat(2,minmax(0,1fr))] lg:gap-6"><section><SectionTitle title="최근 측정 기록"/><ReportList reports={(actual.length?actual:reports).slice(0,5)} open={open}/></section><div><CoachingHistory history={history} save={saveReview}/><section className="mt-7"><SectionTitle title="통증 기록"/>{pains.length?<div className={`${section} divide-y divide-line overflow-hidden`}>{pains.map(r=><button key={r.id} onClick={()=>open(r.id)} className="flex min-h-14 w-full items-center justify-between gap-3 p-4 text-left text-[15px] hover:bg-page"><span><strong>{r.pain&&painParts[r.pain.part]}</strong> <span className="text-muted">{exerciseNames[r.exercise]}, {r.pain&&painTimings[r.pain.timing]}</span></span><strong className="tabular-nums">{r.pain?.level}/10</strong></button>)}</div>:<p className="rounded-2xl border border-dashed border-[#cdd5e2] p-5 text-[15px] text-muted">기록된 통증이 없어요. 측정할 때 불편한 부위를 남길 수 있어요.</p>}</section></div></div></>
}
/* ---------- 카카오 로그인 ----------
 * 화면만 있어요. 카카오에 연결하지 않고, 체험 모드에서 예시 계정으로 들어가요. */
function KakaoMark({size=20}: {size?:number}) {
  return <svg width={size} height={size} viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M12 3.2C6.6 3.2 2.2 6.6 2.2 10.9c0 2.7 1.8 5.1 4.6 6.5l-.9 3.4c-.1.4.3.7.6.5l4-2.7c.5.1 1 .1 1.5.1 5.4 0 9.8-3.5 9.8-7.8S17.4 3.2 12 3.2Z"/></svg>
}
const kakaoButton='inline-flex min-h-12 w-full items-center justify-center gap-2 rounded-xl bg-[#fee500] px-4 text-[15px] font-bold text-[#191919] transition hover:bg-[#f5dc00]'
function KakaoDialog({who,close,done}: {who:string;close:()=>void;done:()=>void}) {
  const dialog=useRef<HTMLDialogElement>(null), finish=useRef(done)
  const [checking,setChecking]=useState(false)
  finish.current=done
  useEffect(()=>{const el=dialog.current;if(el&&!el.open)el.showModal();document.body.style.overflow='hidden';return ()=>{document.body.style.overflow='';el?.close()}},[])
  useEffect(()=>{if(!checking)return;const timer=window.setTimeout(()=>finish.current(),1100);return ()=>window.clearTimeout(timer)},[checking])
  return <dialog ref={dialog} aria-labelledby="kakao-dialog-title" onCancel={e=>{e.preventDefault();close()}} onClick={e=>{if(e.target===e.currentTarget)close()}} className="coach-picker mx-auto mt-auto mb-0 w-full max-w-none overflow-hidden rounded-t-[24px] bg-white text-ink md:my-auto md:max-w-[400px] md:rounded-[24px]">
    <div className="relative px-6 pt-12 pb-[max(24px,env(safe-area-inset-bottom))] text-center sm:px-8"><button type="button" onClick={close} aria-label="닫기" className="absolute top-3 right-3 grid h-11 w-11 place-items-center rounded-xl text-muted hover:bg-page"><Icon name="close" size={22}/></button>
      <span className="mx-auto grid h-18 w-18 place-items-center rounded-[22px] bg-[#fee500] text-[#191919]"><KakaoMark size={40}/></span>
      <h2 id="kakao-dialog-title" className="mt-5 text-2xl font-extrabold tracking-[-.04em]">카카오로 로그인</h2><p className="mt-2 text-[15px] leading-relaxed text-muted">비밀번호를 따로 만들지 않고<br/>카카오 계정으로 FormMate를 시작해요.</p>
      <p className="mt-6 flex items-center justify-between rounded-xl bg-page px-4 py-3 text-[15px]"><span className="text-muted">로그인할 회원</span><strong>{who}</strong></p>
      <div className="mt-4 grid gap-1"><button type="button" disabled={checking} onClick={()=>setChecking(true)} className={`${kakaoButton} disabled:cursor-wait disabled:opacity-70`}><KakaoMark/><span role="status">{checking?'로그인하는 중':'카카오로 계속하기'}</span></button><Button kind="ghost" onClick={close}>다른 방법으로 로그인</Button></div>
      <p className="mt-3 text-[13px] text-muted">체험용 화면이라 실제 카카오 계정에는 연결되지 않아요.</p></div>
  </dialog>
}
// 관리자 로그인. 어디에도 링크가 없고 #admin 주소로만 들어와요. 주소를 숨기는 것은 보안이 아니라서, 서버를 연결하면 권한은 서버가 확인해야 해요.
function AdminLogin({signIn}: {signIn:(values:SignInValues)=>Promise<void>}) {
  const {pending,error,run}=useAction()
  const enter=()=>void run(()=>signIn({name:'관리자',role:'관리자'}))
  return <div className={`${section} mx-auto max-w-md p-6 sm:p-10`}><h1 className="text-[32px] font-extrabold tracking-[-.04em]">관리자 로그인</h1><p className="mt-2 text-[15px] text-muted">체험용 화면이라 입력한 내용은 저장되지 않아요.</p>
    <form className="mt-6 grid gap-4" onSubmit={e=>{e.preventDefault();enter()}}><label className="block text-sm font-bold">이메일<input required type="email" className={`${field} mt-1.5`} placeholder="name@example.com"/></label><label className="block text-sm font-bold">비밀번호<input required minLength={4} type="password" className={`${field} mt-1.5`} placeholder="4자 이상, 실제 비밀번호는 쓰지 마세요"/></label>{error&&<p role="alert" className="text-sm font-semibold text-[#b92531]">{error}</p>}<div className="grid gap-1"><Button type="submit" disabled={pending}>체험 로그인</Button>{allowSkip&&<Button kind="secondary" disabled={pending} onClick={enter}>로그인 없이 임시로 넘어가기</Button>}</div></form></div>
}
function Auth({signIn,user,notice,signOut}: {signIn:(values:SignInValues)=>Promise<void>;user?:Member;notice:string;signOut:()=>void}) {
  const [password,setPassword]=useState('')
  const {pending,error,run}=useAction()
  const [signup,setSignup]=useState(false),[role,setRole]=useState<Member['role']>('일반 회원'),[name,setName]=useState(''),[email,setEmail]=useState(''),[coach,setCoach]=useState(0)
  const [kakao,setKakao]=useState(false),[agreed,setAgreed]=useState(false)
  const trainer=role==='트레이너'
  const joining=signup&&trainer
  // 회원가입한 트레이너는 새 계정이 되어 승인을 기다려요.
  const demoSignIn=()=>void run(()=>signIn(trainer&&!signup?{name:coaches[coach].name,role,coach}:{name:name.trim()||email.split('@')[0],role,email}))
  return <div className={`${section} mx-auto grid max-w-4xl overflow-hidden md:grid-cols-2`}>
    <div className="relative hidden min-h-[560px] items-end overflow-hidden bg-[#dde5f7] md:flex"><div className="-mx-[9%] w-[118%] shrink-0 pb-16"><SquatFigure depth={1}/></div></div>
    <div className="flex flex-col justify-center p-6 sm:p-10"><h1 className="text-[32px] font-extrabold tracking-[-.04em]">{signup?'회원가입':'로그인'}</h1>{isDemo&&<p className="mt-2 text-[15px] text-muted">체험용 화면이라 입력한 내용은 저장되지 않아요.</p>}{notice&&<p role="alert" className="mt-3 rounded-xl bg-[#fff3dc] p-3.5 text-[15px] text-[#704600]">{notice}</p>}{!isDemo&&user&&<div className="mt-3 flex flex-wrap items-center justify-between gap-2"><p className="text-[15px] text-muted">{user.name}님으로 로그인했어요.</p><Button kind="ghost" onClick={signOut}>로그아웃</Button></div>}
      {!isDemo?<form className="mt-6 grid gap-4" onSubmit={e=>{e.preventDefault();void run(()=>signIn({name:'',role:'일반 회원',email,password}))}}><label className="block text-sm font-bold">이메일<input required type="email" autoComplete="username" className={`${field} mt-1.5`} placeholder="name@example.com" value={email} onChange={e=>setEmail(e.target.value)}/></label><label className="block text-sm font-bold">비밀번호<input required type="password" autoComplete="current-password" className={`${field} mt-1.5`} value={password} onChange={e=>setPassword(e.target.value)}/></label>{error&&<p role="alert" className="text-sm font-semibold text-[#b92531]">{error}</p>}<Consent agreed={agreed} change={setAgreed}/><div className="grid"><Button type="submit" disabled={pending||!agreed}>{pending?'로그인 중':'로그인'}</Button></div></form>:<>
      <div role="group" aria-label="회원 유형" className="my-6 grid auto-cols-fr grid-flow-col gap-1 rounded-xl bg-[#eceff5] p-1">{(['일반 회원','트레이너'] as const).map(r=><button key={r} type="button" aria-pressed={r===role} onClick={()=>setRole(r)} className={`min-h-11 rounded-[9px] text-[15px] font-bold ${r===role?'bg-white text-ink shadow-sm':'text-muted hover:text-ink'}`}>{r}</button>)}</div>
      <form className="grid gap-4" onSubmit={e=>{e.preventDefault();demoSignIn()}}>{trainer&&!signup&&<label className="block text-sm font-bold">체험할 코치<select className={`${field} mt-1.5`} value={coach} onChange={e=>setCoach(+e.target.value)}>{allCoaches().map(c=><option key={c.id} value={c.id}>{c.name} 코치 ({c.approval&&c.approval.status!=='APPROVED'?(c.approval.status==='PENDING'?'승인 대기':'반려됨'):sportText(c.specialties)})</option>)}</select></label>}{signup&&<label className="block text-sm font-bold">이름<input required className={`${field} mt-1.5`} value={name} onChange={e=>setName(e.target.value)} placeholder="표시할 이름"/></label>}<label className="block text-sm font-bold">이메일<input required type="email" className={`${field} mt-1.5`} placeholder="name@example.com" value={email} onChange={e=>setEmail(e.target.value)}/></label><label className="block text-sm font-bold">비밀번호<input required minLength={4} type="password" className={`${field} mt-1.5`} placeholder="4자 이상, 실제 비밀번호는 쓰지 마세요"/></label>{error&&<p role="alert" className="text-sm font-semibold text-[#b92531]">{error}</p>}<Consent agreed={agreed} change={setAgreed}/><div className="grid gap-1"><Button type="submit" disabled={!agreed}>{signup?'체험 계정 만들기':'체험 로그인'}</Button>{allowSkip&&trainer&&!signup&&<Button kind="secondary" onClick={demoSignIn}>로그인 없이 임시로 넘어가기</Button>}<Button kind="ghost" onClick={()=>setSignup(!signup)}>{signup?'이미 계정이 있어요':'처음이라면 회원가입'}</Button></div></form>
      <div className="mt-4 flex items-center gap-3 text-[13px] text-muted before:h-px before:flex-1 before:bg-line after:h-px after:flex-1 after:bg-line">또는</div>
      <button type="button" aria-haspopup="dialog" disabled={!agreed} onClick={()=>setKakao(true)} className={`${kakaoButton} mt-4 disabled:cursor-not-allowed disabled:opacity-50`}><KakaoMark/>카카오 로그인</button>
      {kakao&&<KakaoDialog who={joining?'새 트레이너':trainer?`${coaches[coach].name} 코치`:'일반 회원'} close={()=>setKakao(false)} done={()=>{setKakao(false);void run(()=>signIn(joining?{name:'카카오 트레이너',role,email:'kakao-trainer@example.com'}:trainer?{name:coaches[coach].name,role,coach}:{name:'카카오 회원',role,email:'kakao@example.com'}))}}/>}</>}</div>
  </div>
}
/* ---------- 트레이너 화면 ---------- */
function Switch({on,toggle,label}: {on:boolean;toggle:()=>void;label:string}) {
  return <button type="button" role="switch" aria-checked={on} aria-label={label} onClick={toggle} className="grid h-11 w-14 shrink-0 place-items-center rounded-xl"><span className={`flex h-8 w-14 items-center rounded-full p-1 transition ${on?'bg-[#16a978]':'bg-[#b4bdcc]'}`}><span className={`h-6 w-6 rounded-full bg-white shadow transition ${on?'translate-x-6':''}`}/></span></button>
}
// 회원이 보낸 측정 결과를 트레이너가 답변하면서 보는 판
function MemberResult({result,jump}: {result:Analysis;jump?:(m:Measurement)=>void}) {
  return <div><div className="flex items-center justify-between gap-2"><strong className="text-[17px] tracking-[-.02em]">{exerciseNames[result.exercise]} {result.repCount}회</strong><Status value={levelNames[result.overallLevel]}/></div>
    <PostureFigure exercise={result.exercise} issues={result.measurements} className="mx-auto my-3 w-full max-w-[210px] rounded-2xl bg-page p-2"/>
    <ul className="divide-y divide-line">{result.measurements.map(m=><li key={m.metric+m.phase} className="py-2.5"><div className="flex items-baseline justify-between gap-2"><span className="text-[15px] font-bold">{metricNames[m.metric]}{exercisePlan[result.exercise].phases.length>1&&<span className="ml-1.5 text-[13px] font-medium text-muted">{phaseName(m.phase,result.exercise)}</span>}</span><strong className="text-[15px] tabular-nums">{m.direction?`${directionNames[m.direction]} `:''}{valueText(m)}</strong></div><Gauge m={m}/>{m.direction&&<div className="flex items-center justify-between gap-2 text-sm text-muted"><span>{result.repCount}회 중 {m.affectedReps}회</span>{jump&&<button type="button" onClick={()=>jump(m)} className="min-h-9 rounded-lg px-2 font-bold text-brand-dark hover:bg-[#edf2ff]">{timeLabel(m.timeMs/1000)} 장면</button>}</div>}</li>)}</ul>
    <p className="mt-2 rounded-xl bg-page p-3 text-[15px]"><span className="text-muted">통증 </span><strong>{result.pain?`${painParts[result.pain.part]} ${result.pain.level}/10, ${painTimings[result.pain.timing]}`:'기록 없음'}</strong></p></div>
}

// 새 요청이 오면 어느 화면에 있든 뜨는 알림. 바로 통화는 30초가 지나면 다음 코치에게 넘어가고, 나머지는 요청함에 남아요.
function RequestAlarm({request,busy,sound,accept,decline,later}: {busy:boolean;request:TrainerRequest;sound:boolean;accept:()=>void;decline:()=>void;later:()=>void}) {
  const auto=request.kind==='AUTO_CALL', [left,setLeft]=useState(30), close=useRef(later)
  close.current=later
  useEffect(()=>{
    const until=auto&&request.expiresAt?request.expiresAt:Date.now()+30000
    const timer=window.setInterval(()=>{const rest=Math.ceil((until-Date.now())/1000);setLeft(Math.max(0,rest));if(rest<=0)close.current()},250)
    return ()=>window.clearInterval(timer)
  },[])
  useEffect(()=>{
    if(!sound)return
    let audio:AudioContext|undefined
    try {audio=new AudioContext()} catch {return}
    const context=audio
    const ring=()=>[0,.22].forEach((delay,i)=>{const tone=context.createOscillator(),volume=context.createGain(),at=context.currentTime+delay;tone.frequency.value=i?880:660;volume.gain.setValueAtTime(.0001,at);volume.gain.exponentialRampToValueAtTime(.12,at+.02);volume.gain.exponentialRampToValueAtTime(.0001,at+.2);tone.connect(volume).connect(context.destination);tone.start(at);tone.stop(at+.22)})
    ring()
    const timer=window.setInterval(ring,2500)
    return ()=>{window.clearInterval(timer);void context.close().catch(()=>{})}
  },[sound])
  const issues=request.result?.measurements.filter(m=>m.direction)??[]
  return <section role="alertdialog" aria-label={`${request.member} 회원의 ${kindLabel[request.kind]} 요청`} className="request-alarm fixed inset-x-3 bottom-[76px] z-40 overflow-hidden rounded-[22px] bg-navy text-white shadow-[0_18px_50px_#0b173066] md:inset-x-auto md:top-[84px] md:right-6 md:bottom-auto md:w-[400px]">
    <div className="h-1 bg-white/15"><div style={{width:`${100*left/30}%`}} className="h-full bg-[#3ddc9f] transition-[width] duration-300"/></div>
    <div className="p-5"><div className="flex items-center justify-between gap-3 text-sm font-bold"><span className="flex items-center gap-2 text-[#7ee2b8]"><Icon name={request.kind==='FEEDBACK'?'chat':'video'} size={18}/>{kindLabel[request.kind]} 요청이 왔어요</span><span className="text-[#c8d3e6] tabular-nums">{left}초</span></div>
      <div className="mt-4 flex items-center gap-4"><span className="relative">{auto&&<span aria-hidden="true" className="absolute inset-0 rounded-full bg-[#3ddc9f]/50 motion-safe:animate-ping"/>}<MemberBadge name={request.member} size="relative h-14 w-14"/></span><div className="min-w-0"><p className="text-xl font-extrabold tracking-[-.03em]">{request.member} 회원</p>{request.result?<p className="text-[15px] text-[#c8d3e6]">{exerciseNames[request.result.exercise]}, {issues[0]?describe(issues[0]):'모든 항목 균형'}</p>:request.analysis&&<p className="text-[15px] text-[#c8d3e6]">{exerciseNames[request.analysis.exercise]}, {levelNames[request.analysis.overallLevel]}</p>}</div></div>
      <p className="mt-3 line-clamp-2 text-[15px] leading-relaxed text-[#dbe4f4]">{request.text}</p>
      <div className="mt-5 grid grid-cols-[1fr_1.6fr] gap-2"><button type="button" disabled={busy} onClick={decline} className="min-h-12 rounded-xl bg-white/12 text-[15px] font-bold hover:bg-white/20">거절</button><button type="button" disabled={busy} onClick={accept} className="min-h-12 rounded-xl bg-[#12a273] text-[15px] font-bold hover:bg-[#0e8a61]">{acceptLabel[request.kind]}</button></div>
      {auto?<p className="mt-3 text-center text-sm text-[#c8d3e6]">시간이 지나면 다음 코치에게 넘어가요.</p>:<button type="button" onClick={later} className="mt-1 min-h-11 w-full text-sm font-semibold text-[#c8d3e6] hover:text-white">나중에 요청함에서 볼게요</button>}</div>
  </section>
}

// 요약만 받은 측정 결과는 id로 불러와 보여줘요.
function AttachedResult({analysis,result}: {analysis?:AnalysisRef;result?:Report}) {
  const loaded=useAttached(result,analysis?.id)
  if(loaded.result)return <MemberResult result={loaded.result}/>
  return <div className="grid justify-items-start gap-2 text-[15px]">{analysis&&<p className="flex flex-wrap items-center gap-x-2.5"><strong>{exerciseNames[analysis.exercise]}</strong><Status value={levelNames[analysis.overallLevel]}/></p>}{loaded.error?<><p role="alert" className="font-semibold text-[#b92531]">{loaded.error}</p><Button kind="secondary" onClick={loaded.retry}>다시 불러오기</Button></>:<p role="status" className="text-muted">측정 결과를 불러오는 중이에요.</p>}</div>
}
function Mailbox({busy,pending,error,load,reloadVideo,coach,requests,accept,decline,openChat,online}: {pending:boolean;error:string;load:(id:number)=>void;reloadVideo:(thread:number,video:number)=>void;busy:boolean;coach:number;requests:TrainerRequest[];accept:(r:TrainerRequest)=>void;decline:(r:TrainerRequest)=>void;openChat:(id:number)=>void;online:boolean}) {
  const [filter,setFilter]=useState<'new'|'all'>('new'),[picked,setPicked]=useState<string>()
  const fresh=requests.filter(r=>r.status==='NEW'), list=filter==='new'?requests.filter(r=>r.status==='NEW'||r.status==='READY'):requests
  // 읽고 있는 동안 새 요청이 와도 보던 요청이 바뀌지 않게 기억해 둬요.
  const reading=useRef<string|undefined>(undefined)
  const chosen=list.find(r=>r.key===picked), shown=chosen??list.find(r=>r.key===reading.current)??list[0]
  reading.current=shown?.key
  // 피드백 요청은 수락하기 전에도 글과 영상을 보여줘요.
  useEffect(()=>{if(shown?.kind==='FEEDBACK')load(shown.id)},[shown?.key])
  return <><Title title="요청함" desc={fresh.length?`${coaches[coach].name} 코치님, 답을 기다리는 요청이 ${fresh.length}개 있어요.`:`${coaches[coach].name} 코치님, 새 요청을 모두 확인했어요.`}/>
    {error&&<p role="alert" className="mb-4 text-[15px] font-semibold text-[#b92531]">{error}</p>}
    {!online&&<p className="mb-4 rounded-xl bg-[#fff3dc] p-4 text-[15px] text-[#704600]">통화 받기가 꺼져 있어서 바로 통화 요청은 오지 않아요. 영상통화 메뉴에서 켤 수 있어요.</p>}
    <div className={`${section} grid grid-cols-[minmax(0,1fr)] overflow-hidden md:min-h-[600px] md:grid-cols-[320px_minmax(0,1fr)] lg:grid-cols-[380px_minmax(0,1fr)]`}>
      <div className={`border-line md:block md:border-r ${chosen?'hidden':''}`}><div role="group" aria-label="요청 거르기" className="flex gap-1.5 border-b border-line p-4">{([['new',`새 요청 ${fresh.length}`],['all',`전체 ${requests.length}`]] as const).map(([id,label])=><button key={id} type="button" aria-pressed={filter===id} onClick={()=>{setFilter(id);setPicked(undefined)}} className={`min-h-11 rounded-full px-4 text-[15px] font-bold ${filter===id?'bg-ink text-white':'border border-line hover:bg-page'}`}>{label}</button>)}</div>
        {list.length?<ul>{list.map(r=><li key={r.key}><button type="button" onClick={()=>setPicked(r.key)} aria-current={shown?.key===r.key?'true':undefined} className={`flex w-full items-start gap-3.5 border-b border-line p-4 text-left hover:bg-page ${shown?.key===r.key?'md:bg-[#edf2ff]':''}`}><MemberBadge name={r.member}/><span className="min-w-0 flex-1"><span className="flex items-baseline justify-between gap-2"><strong className={`text-[16px] ${r.status==='NEW'?'':'font-semibold'}`}>{r.member}</strong><span className="shrink-0 text-[13px] text-muted">{ago(r.requestedAt)}</span></span><span className="mt-0.5 flex items-center gap-1.5 text-sm font-semibold text-brand-dark"><Icon name={r.kind==='FEEDBACK'?'chat':'video'} size={15}/>{kindLabel[r.kind]}{r.status!=='NEW'&&<span className="font-medium text-muted">{requestLabel[r.status]}</span>}</span><span className="mt-0.5 block truncate text-sm text-muted">{r.text}</span></span>{r.status==='NEW'&&<span className="mt-2 h-2.5 w-2.5 shrink-0 rounded-full bg-brand"><span className="sr-only">새 요청</span></span>}</button></li>)}</ul>:<div className="grid justify-items-center gap-3 px-6 py-14 text-center"><Icon name="inbox" size={30} className="text-brand"/><p className="text-[15px] text-muted">새 요청이 없어요. 요청이 오면 알림으로 알려드려요.</p></div>}</div>
      {shown&&<section aria-label={`${shown.member} 회원의 요청`} className={`min-w-0 flex-col md:flex ${chosen?'flex':'hidden'}`}><div className="flex-1 p-5 sm:p-7"><div className="mb-2 -ml-4 md:hidden"><Button kind="ghost" onClick={()=>setPicked(undefined)}><Icon name="back" size={17}/>요청 목록</Button></div>
          <div className="flex items-center gap-4"><MemberBadge name={shown.member} size="h-16 w-16 text-lg"/><div className="min-w-0"><h2 className="text-2xl font-extrabold tracking-[-.04em]">{shown.member} 회원</h2><p className="mt-0.5 flex flex-wrap items-center gap-x-3 text-[15px] text-muted">{kindLabel[shown.kind]} 요청, {ago(shown.requestedAt)}<Status value={requestLabel[shown.status]}/></p></div><span className="ml-auto"><ReportButton member={shown.member} place={shown.kind==='FEEDBACK'?'피드백 채팅':'영상통화'}/></span></div>
          {shown.messages?<ul aria-label="회원이 보낸 메시지" className="mt-5 space-y-4">{shown.messages.filter(m=>m.senderRole==='MEMBER').map((m,i)=><li key={i}>{m.text&&<p className="text-lg leading-relaxed font-semibold tracking-[-.02em] break-words">{m.text}</p>}{m.clip&&<RequestClip key={shown.key} clip={m.clip} onFail={m.clip.videoId===undefined?undefined:()=>reloadVideo(shown.id,m.clip!.videoId!)}/>}</li>)}</ul>:<p className="mt-5 text-lg leading-relaxed font-semibold tracking-[-.02em] break-words">{shown.text}</p>}{shown.answerLimit!==undefined&&<p className="mt-3 text-[15px] text-muted">수락하면 답변을 최대 {shown.answerLimit}회 보낼 수 있어요.</p>}{shown.kind==='DIRECT_CALL'&&shown.status==='NEW'&&<p className="mt-3 text-[15px] text-muted">통화할 수 있을 때 ‘지금 가능’을 알려 주세요. {dateText(new Date(shown.expiresAt??0).toISOString())}까지 유효해요.</p>}
          {shown.result||shown.analysis?<div className="mt-6 max-w-[520px] border-t border-line pt-5"><h3 className="mb-3 text-base font-bold text-muted">보내온 측정 결과</h3><AttachedResult key={shown.key} result={shown.result} analysis={shown.analysis}/></div>:<p className="mt-6 border-t border-line pt-5 text-[15px] text-muted">첨부한 측정 결과가 없어요.</p>}</div>
        <div className="sticky bottom-[64px] flex flex-wrap justify-end gap-2 border-t border-line bg-white p-4 sm:px-7 md:bottom-0">{shown.status==='NEW'?<>{shown.kind==='DIRECT_CALL'&&busy&&<p className="mr-auto py-2.5 text-sm text-muted">다른 통화의 답을 기다리는 중이라 지금은 알릴 수 없어요.</p>}{shown.kind==='AUTO_CALL'&&<p className="mr-auto py-2.5 text-[15px] font-semibold">남은 시간 <TimeLeft until={shown.expiresAt??0}/></p>}<Button kind="secondary" disabled={pending} onClick={()=>{setPicked(undefined);decline(shown)}}>거절</Button><Button disabled={pending||(shown.kind==='DIRECT_CALL'&&busy)} onClick={()=>accept(shown)}><Icon name={shown.kind==='FEEDBACK'?'chat':'video'} size={18}/>{acceptLabel[shown.kind]}</Button></>:shown.status==='READY'?<><p role="status" className="mr-auto py-2.5 text-[15px] font-semibold">회원의 답을 기다리고 있어요. <TimeLeft until={shown.expiresAt??0}/></p><Button kind="secondary" disabled={pending} onClick={()=>decline(shown)}>거절</Button></>:shown.kind==='FEEDBACK'&&shown.status==='ACCEPTED'?<Button onClick={()=>openChat(shown.id)}>채팅 열기</Button>:<p className="py-2.5 text-[15px] text-muted">{shown.status==='DECLINED'?'거절한 요청이에요.':'통화를 마친 요청이에요.'}</p>}</div></section>}
    </div></>
}

type TrainerActions = {answer:(t:Thread,draft:AnswerDraft)=>Promise<void>;proposeClose:(t:Thread)=>Promise<void>;load:(id:number)=>void;reloadVideo:(thread:number,video:number)=>void}
function TrainerThread({thread,actions,back}: {thread:Thread;actions:TrainerActions;back:()=>void}) {
  const {pending,error,run}=useAction()
  useEffect(()=>{actions.load(thread.id)},[thread.id])
  const [text,setText]=useState(''),[mark,setMark]=useState(true),[closing,setClosing]=useState(false),[focus,setFocus]=useState<Measurement>()
  const end=useRef<HTMLDivElement>(null)
  // 측정 시점은 그 결과와 함께 보낸 영상에서만 맞아요.
  const measured=thread.messages.filter(m=>m.result||m.analysis).at(-1), resultClip=measured?.clip
  const attached=useAttached(measured?.result,measured?.analysis?.id), result=measured?attached.result:undefined
  const {clip,setOpened,clock,seek,playing,toggle}=useThreadClip(thread)
  const answered=answers(thread)>0, done=ended(thread), left=answersLeft(thread), last=left===1
  const issues=result?.measurements.filter(m=>m.direction)??[]
  function jump(next:Clip,at=0,m?:Measurement){if(playing)toggle();setOpened(next);seek(at);setFocus(m)}
  function send(e:FormEvent){
    e.preventDefault();if(!text.trim()||done)return;setClosing(false)
    void run(async()=>{await actions.answer(thread,{text:text.trim(),target:clip&&mark?{clip,timeMs:Math.round(Math.min(clock,clipSeconds(clip))*1000)}:undefined});setText('');window.requestAnimationFrame(()=>end.current?.scrollIntoView({block:'nearest'}))})
  }
  const panel=result?<MemberResult result={result} jump={resultClip?m=>jump(resultClip,m.timeMs/1000,m):undefined}/>:measured?<AttachedResult analysis={measured.analysis}/>:<p className="text-[15px] text-muted">이 회원은 측정 결과를 첨부하지 않았어요.</p>
  return <div className="grid min-w-0 grid-cols-[minmax(0,1fr)] xl:grid-cols-[minmax(0,1fr)_330px]"><section aria-label={`${memberName(thread)} 회원과의 대화`} className="flex min-w-0 flex-col">
      <header className="flex flex-wrap items-center gap-3 border-b border-line p-3 sm:px-5"><span className="md:hidden"><Button kind="ghost" onClick={back}><Icon name="back" size={17}/>목록</Button></span><MemberBadge name={memberName(thread)} size="h-11 w-11 text-sm"/><h2 className="flex-1 text-lg font-extrabold">{memberName(thread)} 회원</h2><AnswerCount thread={thread}/><ReportButton member={memberName(thread)} place="피드백 채팅"/>{done?<Status value="종료"/>:<Button kind="secondary" disabled={!answered||!!thread.closeRequestedAt} onClick={()=>setClosing(true)}>종료 제안</Button>}</header>
      {thread.closeRequestedAt&&!done&&<p role="status" className="border-b border-line bg-[#fff3dc] p-4 text-[15px] text-[#704600] sm:px-5"><strong className="block">종료를 제안했어요. 회원의 답을 기다리고 있어요.</strong><span className="text-sm">새 메시지를 보내면 제안이 취소돼요.{isDemo&&thread.member&&' 체험용 회원은 잠시 뒤 자동으로 동의해요.'}</span></p>}
      {closing&&!done&&!thread.closeRequestedAt&&<div role="group" aria-label="종료 제안 확인" className="flex flex-wrap items-center justify-between gap-3 border-b border-line bg-[#fff6f7] p-4 sm:px-5"><p className="text-[15px]"><strong className="block">회원에게 종료를 제안할까요?</strong><span className="text-sm text-muted">아직 답변이 {left}회 남아서 회원이 동의해야 종료돼요.</span></p><div className="flex gap-2"><Button kind="secondary" onClick={()=>setClosing(false)}>계속하기</Button><Button disabled={pending} onClick={()=>{void run(()=>actions.proposeClose(thread));setClosing(false)}}>제안하기</Button></div></div>}
      {(measured?.result||measured?.analysis)&&<details className="border-b border-line px-4 sm:px-5 xl:hidden"><summary className="flex min-h-12 cursor-pointer items-center justify-between gap-3 text-[15px] font-bold">회원의 측정 결과 보기<Status value={levelNames[(measured.result??measured.analysis)!.overallLevel]}/></summary><div className="mx-auto max-w-[480px] pt-2 pb-5">{panel}</div></details>}
      {clip&&<div className="border-b border-line p-3 sm:px-5 sm:py-4"><div className="mx-auto max-w-[460px]"><ClipPlayer clip={clip} label={clip.name} clock={clock} seek={seek} playing={playing} toggle={toggle} focus={focus} onFail={clip.videoId===undefined?undefined:()=>actions.reloadVideo(thread.id,clip.videoId!)}/></div></div>}
      <div className="max-h-[440px] min-h-52 flex-1 space-y-3 overflow-y-auto bg-page p-4 sm:p-5">{thread.messagesError&&<div role="alert" className="flex flex-wrap items-center gap-3 text-[15px] font-semibold text-[#b92531]">{thread.messagesError}<Button kind="secondary" onClick={()=>actions.load(thread.id)}>다시 불러오기</Button></div>}{thread.messagesLoading&&!thread.messages.length&&<p role="status" className="text-center text-[15px] text-muted">메시지를 불러오는 중이에요.</p>}{thread.messages.map((m,i)=><div key={i} className={`flex ${m.senderRole==='TRAINER'?'justify-end':''}`}><div className={`max-w-[85%] rounded-2xl px-4 py-3 text-[15px] leading-relaxed break-words ${m.senderRole==='TRAINER'?'bg-brand text-white':'border border-line bg-white'}`}>{m.clip&&<p className="mb-1 text-sm font-bold text-muted">첨부 영상: {m.clip.name}</p>}{m.clip&&!sameClip(m.clip,clip)&&<Button kind="secondary" onClick={()=>jump(m.clip!)}><Icon name="play" size={14}/>이 영상 보기</Button>}{(m.result||m.analysis)&&<p className="mb-1 text-sm font-bold text-muted">{exerciseNames[(m.result??m.analysis)!.exercise]} 측정 결과를 보냈어요</p>}{m.target&&<button type="button" onClick={()=>jump(m.target!.clip,m.target!.timeMs/1000)} className="mb-1 inline-flex min-h-8 items-center gap-1.5 rounded-lg bg-white/18 px-2 text-sm font-bold tabular-nums hover:bg-white/30"><Icon name="play" size={12}/>{timeLabel(m.target.timeMs/1000)}</button>}<p>{m.text}</p></div></div>)}<div ref={end}/></div>
      {done?<div className="space-y-3 border-t border-line p-5"><p className="text-center text-[15px] text-muted">{thread.closeReason==='ADMIN_ENDED'?'운영 사유로 종료된 대화예요.':thread.closeReason==='MEMBER_AGREED'?'회원이 동의해서 종료된 대화예요.':thread.closeReason==='MEMBER_ENDED'?'회원이 끝낸 대화예요.':`답변 ${thread.answerLimit}회를 모두 보내서 자동으로 종료됐어요.`} 기록만 볼 수 있어요.</p>{thread.review&&<ReceivedReview review={thread.review}/>}</div>:<form onSubmit={send} className="space-y-2.5 border-t border-line p-3 sm:p-4">{issues.length>0&&<div className="flex flex-wrap items-center gap-1.5"><span className="mr-1 text-[13px] font-semibold text-muted">측정 내용 넣기</span>{issues.map(m=><button key={m.metric+m.phase} type="button" onClick={()=>{setText(prev=>`${prev.trim()?`${prev.trim()} `:''}${phaseName(m.phase,result!.exercise)}에서 ${describe(m)}. `);if(resultClip)jump(resultClip,m.timeMs/1000,m)}} className="min-h-9 rounded-full border border-line px-3 text-sm font-semibold hover:bg-page">{describe(m)}</button>)}</div>}
        <textarea rows={2} className={`${field} block resize-y text-[15px]`} aria-label="답변" placeholder="회원에게 보낼 답변을 입력하세요" value={text} readOnly={pending} onChange={e=>setText(e.target.value)}/><div className="flex flex-wrap items-center justify-between gap-2">{clip?<label className="flex min-h-11 cursor-pointer items-center gap-2 text-[15px] font-semibold"><input type="checkbox" checked={mark} onChange={e=>setMark(e.target.checked)} className="h-5 w-5 accent-brand"/>{timeLabel(clock)} 장면에 남기기</label>:<span/>}<Button type="submit" disabled={pending||!text.trim()}><Icon name="send" size={17}/>{last?'마지막 답변 보내고 종료':'답변 보내기'}</Button></div>{last&&<p className="text-right text-sm font-semibold text-[#845000]">이번이 마지막 답변이에요. 보내면 대화가 자동으로 종료돼요.</p>}{error&&<p role="alert" className="text-sm font-semibold text-[#b92531]">{error}</p>}</form>}
    </section><aside aria-label="회원의 측정 결과" className="hidden border-l border-line p-5 xl:block"><h3 className="mb-3 text-sm font-bold text-muted">회원의 측정 결과</h3>{panel}</aside></div>
}
function TrainerChats({threads,error,active,select,actions,go}: {error:string;threads:Thread[];active:number|null;select:(id:number|null)=>void;actions:TrainerActions;go:Go}) {
  const [wide,setWide]=useState(()=>window.matchMedia('(min-width: 768px)').matches)
  useEffect(()=>{const q=window.matchMedia('(min-width: 768px)'),on=()=>setWide(q.matches);q.addEventListener('change',on);return ()=>q.removeEventListener('change',on)},[])
  const groups=[{title:'답변할 대화',list:threads.filter(needsReply)},{title:'회원 답을 기다리는 대화',list:threads.filter(t=>t.status==='ANSWERED')},{title:'종료한 대화',list:threads.filter(ended)}]
  const reading=useRef<number|undefined>(undefined)
  const ordered=groups.flatMap(g=>g.list), shown=threads.find(t=>t.id===active)??(wide?(isDemo?undefined:threads.find(t=>t.id===reading.current))??ordered[0]:undefined)
  reading.current=shown?.id
  return <><Title title="채팅" desc="영상을 멈춘 장면에 바로 답변을 남길 수 있어요."/>{error&&<p role="alert" className="mb-4 text-[15px] font-semibold text-[#b92531]">{error}</p>}{ordered.length?<div className={`${section} grid grid-cols-[minmax(0,1fr)] overflow-hidden md:grid-cols-[270px_minmax(0,1fr)]`}>
    <nav aria-label="회원 대화" className={`border-line md:block md:border-r ${shown?'hidden':''}`}>{groups.map(g=>g.list.length>0&&<section key={g.title}><h2 className="border-b border-line bg-page/60 px-4 py-3 text-sm font-extrabold">{g.title} {g.list.length}</h2>{g.list.map(t=><button key={t.id} type="button" onClick={()=>select(t.id)} aria-current={shown?.id===t.id?'true':undefined} className={`flex w-full items-center gap-3 border-b border-line p-4 text-left hover:bg-page ${shown?.id===t.id?'bg-[#edf2ff]':''}`}><MemberBadge name={memberName(t)} size="h-11 w-11 text-sm"/><span className="min-w-0 flex-1"><span className="flex items-baseline justify-between gap-2"><strong className="text-[15px]">{memberName(t)}</strong><span className="shrink-0 text-[13px] text-muted">{ago(t.lastMessageAt)}</span></span><span className="mt-0.5 block truncate text-sm text-muted">{(t.messages.at(-1)??t.preview)?.text}</span></span></button>)}</section>)}</nav>
    {shown&&<TrainerThread key={shown.id} thread={shown} actions={{...actions,answer:(t,draft)=>{select(t.id);return actions.answer(t,draft)},proposeClose:t=>{select(t.id);return actions.proposeClose(t)}}} back={()=>select(null)}/>}</div>:<div className={`${section} grid justify-items-center gap-4 p-12 text-center`}><p className="text-[15px] text-muted">아직 대화가 없어요. 요청함에서 피드백 요청을 수락하면 시작돼요.</p><Button onClick={()=>go('studio')}>요청함 보기</Button></div>}</>
}
function TrainerCalls({online,pending,error,toggle,requests,busy,accept,decline,history}: {pending:boolean;error:string;online:boolean;toggle:()=>void;requests:TrainerRequest[];busy:boolean;accept:(r:TrainerRequest)=>void;decline:(r:TrainerRequest)=>void;history:Coaching[]}) {
  const waiting=requests.filter(r=>r.kind!=='FEEDBACK'&&(r.status==='NEW'||r.status==='READY'))
  return <><section className="mb-8 rounded-[24px] bg-navy p-6 text-white sm:p-8"><div className="flex items-center justify-between gap-5"><div><h1 className="text-[30px] leading-tight font-extrabold tracking-[-.04em] sm:text-[36px]">{online?'통화를 받고 있어요':'통화 받기가 꺼져 있어요'}</h1><p className="mt-1.5 text-base text-[#c8d3e6]">{online?'바로 통화하려는 회원이 있으면 알림이 떠요. 30초 안에 답해 주세요.':'바로 통화 요청은 오지 않아요. 회원이 남긴 통화 예약은 계속 받을 수 있어요.'}</p></div><Switch on={online} toggle={toggle} label="통화 받기"/></div>{error&&<p role="alert" className="mt-4 rounded-xl bg-[#ffecef] p-3 text-[15px] font-semibold text-[#b92531]">{error}</p>}
      {waiting.length?<ul className="mt-6 space-y-2">{waiting.map(r=><li key={r.key} className="flex flex-wrap items-center gap-4 rounded-2xl bg-white/10 p-4"><MemberBadge name={r.member}/><div className="min-w-0 flex-1 basis-48"><p className="flex flex-wrap items-baseline gap-x-2.5"><strong className="text-lg">{r.member} 회원</strong><span className="text-sm text-[#7ee2b8]">{kindLabel[r.kind]}</span></p><p className="truncate text-[15px] text-[#c8d3e6]">{r.text}</p></div>{r.status==='READY'?<p role="status" className="text-[15px] font-semibold">회원의 답을 기다려요 <TimeLeft until={r.expiresAt??0}/></p>:<div className="flex gap-2"><button type="button" disabled={pending} onClick={()=>decline(r)} className="min-h-11 rounded-xl bg-white/12 px-4 text-sm font-bold hover:bg-white/20">거절</button><Button disabled={pending||(r.kind==='DIRECT_CALL'&&busy)} onClick={()=>accept(r)}><Icon name="video" size={17}/>{acceptLabel[r.kind]}</Button></div>}</li>)}</ul>:<p className="mt-6 rounded-2xl bg-white/10 p-4 text-[15px] text-[#c8d3e6]">지금 기다리는 통화가 없어요.</p>}</section>
    <section className="mx-auto max-w-3xl"><SectionTitle title="지난 통화"/>{history.length?<div className={`${section} divide-y divide-line`}>{history.map(h=><div key={h.id} className="p-4 sm:px-5"><div className="flex items-center gap-3.5"><MemberBadge name={memberName(h)} size="h-11 w-11 text-sm"/><div className="min-w-0 flex-1"><strong className="text-[15px]">{memberName(h)} 회원</strong><p className="text-sm text-muted">{dateText(h.endedAt)}</p></div><span className="text-[15px] font-semibold tabular-nums">{timeLabel(h.duration)}</span><ReportButton member={memberName(h)} place="영상통화"/></div>{h.review&&<div className="mt-3"><ReceivedReview review={h.review}/></div>}</div>)}</div>:<Empty text="아직 마친 통화가 없어요."/>}</section></>
}
const priceUnit = isDemo ? '크레딧' : '원'
const priceInput = (won: number | null) => won === null ? '' : String(won)
function PriceField({label,value,change}: {label:string;value:string;change:(value:string)=>void}) {
  return <label className="text-[15px] font-bold">{label}<span className="relative mt-2 block"><input type="number" placeholder={isDemo?'0이면 무료':'비우면 표시 안 함'} inputMode="numeric" min={isDemo?0:1000} max={1000000} step={1} className={`${field} ${isDemo?'pr-16':'pr-9'} text-[15px] font-normal`} value={value} onChange={e=>change(e.target.value)}/><span className="absolute top-1/2 right-3 -translate-y-1/2 text-[15px] font-normal text-muted">{priceUnit}</span></span></label>
}
function TrainerSettings({coach,save,online,toggle,sound,setSound}: {coach:number;save:(patch:Partial<Coach>,photo?:File)=>Promise<void>;online:boolean;toggle:()=>void;sound:boolean;setSound:(on:boolean)=>void}) {
  const c=coaches[coach]
  const [draft,setDraft]=useState({bio:c.bio,certification:c.certification,callPrice:priceInput(c.callPrice),feedbackPrice:priceInput(c.feedbackPrice),feedbackAnswerLimit:c.feedbackAnswerLimit,specialties:c.specialties,photoUrl:c.photoUrl}),[error,setError]=useState(''),[saved,setSaved]=useState(false),[photoFile,setPhotoFile]=useState<File>()
  const saving=useAction()
  // 가격은 비워 둘 수 있어요. 체험 모드에서는 비우면 요청을 받지 않고, 0이면 무료예요. 서버는 아직 0을 받지 않아요.
  const cost=(text:string)=>text.trim()?Number(text):null, callPrice=cost(draft.callPrice), feedbackPrice=cost(draft.feedbackPrice), valid=(n:number|null)=>n===null||(isDemo&&n===0)||(Number.isInteger(n)&&n>=1000&&n<=1000000)
  const changed=feedbackPrice!==c.feedbackPrice||draft.feedbackAnswerLimit!==c.feedbackAnswerLimit||draft.bio!==c.bio||draft.certification!==c.certification||callPrice!==c.callPrice||draft.photoUrl!==c.photoUrl||draft.specialties.join()!==c.specialties.join()
  const problem=!draft.bio.trim()?'소개를 입력해 주세요.':!draft.specialties.length?'전문 종목을 하나 이상 골라 주세요.':!valid(callPrice)||!valid(feedbackPrice)?`${valid(callPrice)?'피드백 채팅':'영상통화'} 가격은 ${isDemo?'0이나 1,000에서 1,000,000 사이의 숫자':'1,000원에서 1,000,000원 사이'}로 입력해 주세요.`:''
  function edit(patch:Partial<typeof draft>){setDraft({...draft,...patch});setSaved(false);saving.setError('')}
  function photo(file?:File){if(!file)return;const problem=photoProblem(file);setError(problem);if(problem)return;setPhotoFile(file);edit({photoUrl:URL.createObjectURL(file)})}
  function submit(e:FormEvent){
    e.preventDefault();if(problem)return
    const bio=draft.bio.trim(),certification=draft.certification.trim()
    void saving.run(async()=>{
      setSaved(false)
      await save({bio,certification,callPrice,feedbackPrice,feedbackAnswerLimit:draft.feedbackAnswerLimit,specialties:draft.specialties,photoUrl:draft.photoUrl},draft.photoUrl!==c.photoUrl?photoFile:undefined)
      setPhotoFile(undefined);setDraft(d=>({...d,bio,certification,photoUrl:coaches[coach].photoUrl}));setSaved(true)
    })
  }
  return <><Title title="프로필 설정" desc="저장하면 회원이 보는 트레이너 목록과 프로필에 바로 반영돼요."/>
    <div className="grid grid-cols-[minmax(0,1fr)] items-start gap-6 lg:grid-cols-[minmax(0,1fr)_380px]"><form className={`${section} grid gap-7 p-5 sm:p-8`} onSubmit={submit}>
        <div className="flex flex-wrap items-center gap-5"><Avatar id={coach} photo={draft.photoUrl} size="h-24 w-24"/><div><p className="text-xl font-extrabold tracking-[-.03em]">{c.name} 코치</p><label className="mt-2 inline-flex min-h-11 cursor-pointer items-center gap-2 rounded-xl border border-line px-4 text-sm font-bold focus-within:ring-2 focus-within:ring-brand hover:bg-page"><Icon name="upload" size={17}/>사진 바꾸기<input type="file" accept="image/jpeg,image/png,image/webp" className="sr-only" onChange={e=>{photo(e.target.files?.[0]);e.target.value=''}}/></label>{error&&<p role="alert" className="mt-2 text-sm font-semibold text-[#b92531]">{error}</p>}</div></div>
        <label className="text-[15px] font-bold">소개<textarea rows={3} maxLength={500} className={`${field} mt-2 block resize-y text-[15px] font-normal`} value={draft.bio} onChange={e=>edit({bio:e.target.value})}/><span className="mt-1 block text-right text-[13px] font-normal text-muted">{draft.bio.length} / 500자</span></label>
        <fieldset><legend className="mb-2 text-[15px] font-bold">전문 종목</legend><div className="flex flex-wrap gap-2">{exercises.map(x=>{const on=draft.specialties.includes(x);return <button key={x} type="button" aria-pressed={on} onClick={()=>edit({specialties:exercises.filter(y=>y===x?!on:draft.specialties.includes(y))})} className={`inline-flex min-h-11 items-center gap-1.5 rounded-full px-4 text-[15px] font-bold ${on?'bg-ink text-white':'border border-line hover:bg-page'}`}>{on&&<Icon name="check" size={16}/>}{exerciseNames[x]}</button>})}</div></fieldset>
        <label className="text-[15px] font-bold">자격<input maxLength={60} className={`${field} mt-2 text-[15px] font-normal`} value={draft.certification} onChange={e=>edit({certification:e.target.value})}/></label>
        <section className="border-t border-line pt-6"><h2 className="text-lg font-extrabold">피드백 채팅</h2><p className="mt-0.5 text-sm text-muted">정한 횟수만큼 답변하면 대화가 자동으로 종료돼요. 바꾼 횟수는 새 요청부터 적용돼요.{isDemo&&' 가격을 비우면 요청을 받지 않고, 0이면 무료예요.'}</p><div className="mt-4 grid gap-5 sm:grid-cols-2"><PriceField label={isDemo?'요청 한 번 가격':'요청 한 번 안내 가격'} value={draft.feedbackPrice} change={v=>edit({feedbackPrice:v})}/>
          <div role="group" aria-label="최대 답변 횟수"><span className="text-[15px] font-bold">최대 답변 횟수</span><div className="mt-2 flex h-11 items-center justify-between rounded-xl border border-line"><button type="button" aria-label="횟수 줄이기" disabled={draft.feedbackAnswerLimit<=1} onClick={()=>edit({feedbackAnswerLimit:draft.feedbackAnswerLimit-1})} className="grid h-full w-12 place-items-center rounded-l-xl text-2xl hover:bg-page disabled:text-[#c3cbd8]">−</button><output aria-live="polite" className="text-lg font-extrabold tabular-nums">{draft.feedbackAnswerLimit}회</output><button type="button" aria-label="횟수 늘리기" disabled={draft.feedbackAnswerLimit>=20} onClick={()=>edit({feedbackAnswerLimit:draft.feedbackAnswerLimit+1})} className="grid h-full w-12 place-items-center rounded-r-xl text-2xl hover:bg-page disabled:text-[#c3cbd8]">+</button></div></div></div></section>
        <section className="border-t border-line pt-6"><h2 className="text-lg font-extrabold">영상통화</h2><p className="mt-0.5 mb-4 text-sm text-muted">{isDemo?'통화가 연결되면 이만큼 크레딧이 쌓여요. 비우면 요청을 받지 않고, 0이면 무료예요.':'가격은 프로필에 보여주기만 하고 이 앱에서 결제받지는 않아요. 비우면 표시하지 않아요.'}</p><div className="grid gap-5 sm:grid-cols-2"><PriceField label={isDemo?'15분 가격':'15분 안내 가격'} value={draft.callPrice} change={v=>edit({callPrice:v})}/></div></section>
        <div className="flex flex-wrap items-center justify-between gap-3 border-t border-line pt-5"><p role="status" className={`text-[15px] font-semibold ${saved&&!changed?'text-[#087653]':'text-[#b92531]'}`}>{problem||saving.error||(saved&&!changed?'저장했어요.':'')}</p><Button type="submit" disabled={saving.pending||!changed||!!problem}>{saving.pending?'저장 중':'변경 사항 저장'}</Button></div></form>
      <div className="grid gap-5 lg:sticky lg:top-24"><section className={`${section} divide-y divide-line px-5`}>{[...(approved(c)?[{label:'통화 받기',text:online?'회원에게 온라인으로 보여요':'회원에게 오프라인으로 보여요',on:online,toggle}]:[]),{label:'요청 알림음',text:sound?'새 요청이 오면 소리가 나요':'화면 알림만 떠요',on:sound,toggle:()=>setSound(!sound)}].map(o=><div key={o.label} className="flex items-center justify-between gap-4 py-4"><div><strong className="text-[15px]">{o.label}</strong><p className="text-sm text-muted">{o.text}</p></div><Switch on={o.on} toggle={o.toggle} label={o.label}/></div>)}</section>
        <section aria-label="회원에게 보이는 모습"><h2 className="mb-2 text-sm font-bold text-muted">회원에게 이렇게 보여요</h2><div className="rounded-[20px] bg-navy p-6 text-white"><div className="flex items-center gap-4"><Avatar id={coach} photo={draft.photoUrl} size="h-20 w-20"/><div className="min-w-0"><p className="text-xl font-extrabold tracking-[-.03em]">{c.name} 코치</p><p className="text-[15px] text-[#c8d3e6]">{sportText(draft.specialties)||'전문 종목 없음'}</p></div></div><p className="mt-4 text-[15px] leading-relaxed break-words text-[#dbe4f4]">{draft.bio||'소개가 비어 있어요.'}</p><p className="mt-4 border-t border-white/15 pt-4 text-[15px] text-[#c8d3e6]">{draft.certification}</p><dl className="mt-3 space-y-2">{([['피드백 채팅',feedbackPrice,`답변 최대 ${draft.feedbackAnswerLimit}회`],['영상통화',callPrice,'15분']] as const).map(([name,cost,unit])=><div key={name} className="flex items-baseline justify-between gap-3"><dt className="text-[15px] text-[#c8d3e6]">{name}</dt><dd className="text-right">{(cost!==null||isDemo)&&<strong className="text-xl tracking-[-.03em]">{cost===null?'가격 미정':valid(cost)?priceText(cost):'-'}</strong>}<span className="ml-1.5 text-sm text-[#c8d3e6]">{unit}</span></dd></div>)}</dl></div></section></div></div></>
}

// 서버 모드에서 로그인해야 열리는 회원 화면. 홈과 측정 결과(예시 포함)는 열려 있어요.
const memberOnly:Page[] = ['analysis','trainers','trainer','chat','matching','call','summary','profile']
function Waiting({text,error,retry}: {text:string;error?:string;retry?:()=>void}) {
  return <div className={`${section} grid justify-items-center gap-4 p-12 text-center`}>{error?<><p role="alert" className="text-[15px] font-semibold text-[#b92531]">{error}</p><Button onClick={retry}>다시 불러오기</Button></>:<p role="status" className="text-[15px] text-muted">{text}</p>}</div>
}
export default function App() {
  // isDemo는 실행 중에 바뀌지 않아서 훅 순서가 바뀌지 않아요.
  const store=isDemo?useDemoStore():useServerStore()
  const {user,reports,matching,call,myCalls,requests,busy,online}=store
  const [route,setPage]=useState<Page>(currentPage),[report,setReport]=useState<Report>(()=>sampleOf('SQUAT')),[coach,setCoach]=useState(0),[active,setActive]=useState<number|null>(null),[draft,setDraft]=useState<CallDraft>()
  // 트레이너: 열어 둔 채팅, 알림음
  const [working,setWorking]=useState<number|null>(null),[sound,setSound]=useState(true)
  const trainer=user?.role==='트레이너'?user.coach??0:undefined
  const admin=user?.role==='관리자'?store.admin:undefined, member=trainer===undefined&&!admin
  // 승인받기 전의 트레이너는 승인 안내와 프로필 설정만 볼 수 있어요.
  const approval=trainer!==undefined&&!approved(coaches[trainer])?coaches[trainer].approval:undefined
  const page:Page=approval?(route==='auth'||route==='settings'?route:'studio'):admin?(route==='auth'||adminNav.some(n=>n.id===route)?route:'admin-reports'):trainer===undefined?(route==='matching'||route==='call'?(call?'call':matching?'matching':'trainers'):route):route==='auth'||trainerNav.some(n=>n.id===route)?route:route==='call'?(call?'call':'calls'):'studio'
  const fresh=requests.filter(q=>q.status==='NEW')
  const alarm=page==='call'?undefined:fresh.find(q=>q.key===store.ringing)
  const readyCall=member&&page!=='call'?myCalls.find(c=>c.status==='TRAINER_READY'):undefined
  const go:Go = stableGo
  // 신고하려는 사람. 로그인하지 않았으면 로그인한 뒤 보던 화면으로 돌아와요.
  const [reporting,setReporting]=useState<ReportTarget>(),[loginReason,setLoginReason]=useState('')
  function openReport(target:ReportTarget){if(user){setReporting(target);return}askLogin('신고하려면 먼저 로그인해 주세요.')}
  function askLogin(reason:string){returnTo.current=page;setLoginReason(reason);go('auth')}
  // 충전 창. 숫자는 요청하다가 모자란 크레딧이고, 그냥 열면 0이에요.
  const [charging,setCharging]=useState<number>()
  const [notices,setNotices]=useState(false),[loadError,setLoadError]=useState('')
  const showError=(error:unknown)=>setLoadError(errorText(error))
  const calling=useAction(setLoadError), answeringRequest=useAction(setLoadError), switching=useAction(setLoadError)
  // 로그인 안내에서 로그인하면 원래 가려던 화면으로 가요.
  const returnTo=useRef<Page|undefined>(undefined)
  const locked=!isDemo&&!user&&memberOnly.includes(page)
  const coachOpen=coachList().some(c=>c.id===coach)
  const preparing=trainer!==undefined&&(store.profileLoading||!coaches[trainer])&&trainerNav.some(n=>n.id===page)

  function setOnline(on:boolean){void switching.run(()=>store.setOnline(on))}
  function answer(q:TrainerRequest,accept:boolean){
    if(store.ringing===q.key)store.dismissAlarm()
    void answeringRequest.run(async()=>{
      await store.answerRequest(q,accept)
      if(q.kind==='FEEDBACK'&&accept){setWorking(q.id);go('replies')}
    })
  }
  function signOut(){void store.signOut().catch(showError);setWorking(null);returnTo.current=undefined;go(admin?'admin':'home')}
  async function signIn(values:SignInValues){
    const member=await store.signIn(values)
    const back=returnTo.current;returnTo.current=undefined
    setWorking(null);go(member.role==='관리자'?'admin-reports':back??startPage(member.role))
  }

  function startCall(c:CallRequest){void calling.run(()=>store.startCall(c))}
  // 체험 모드에서는 로그인한 회원의 크레딧을 써서, 새로 요청하기 전에 로그인이 필요해요.
  function needLogin(){if(!isDemo||user)return false;askLogin('요청하려면 먼저 로그인해 주세요.');return true}
  function requestCall(id:number,result?:Analysis){
    if(needLogin())return
    if(myCalls.some(c=>c.coach===id&&openCall(c))){go('trainers');return}
    setDraft({coach:id,result})
  }
  async function submitCall(values:AutoMatch){
    const target=draft?.coach
    try {await store.submitCall({...values,coach:target})}
    catch(e) {
      if(e instanceof ApiError&&e.code==='REQUEST_ALREADY_OPEN'){setDraft(undefined);go('trainers');return}
      throw e
    }
    if(target===undefined){setDraft(undefined);go('matching')}
  }
  // 통화나 매칭 화면을 떠나면 끝난 것으로 처리해요.
  useEffect(()=>{
    if(route!=='call'&&route!=='matching')void store.leaveMatching().catch(showError)
    if(route!=='call'&&(trainer!==undefined||route!=='matching'))void store.endCall().catch(showError)
  },[route])
  // 통화가 시작되면 통화 화면을 열고, 통화 화면에서 끝나면 요약(회원)이나 통화 목록(트레이너)으로 가요.
  const hadCall=useRef(false)
  useEffect(()=>{
    if(call){if(trainer===undefined)setCoach(call.coach);go('call')}
    else if(hadCall.current&&currentPage()==='call')go(trainer===undefined?'summary':'calls')
    hadCall.current=!!call
  },[call?.id])
  // 계정이 바뀌면 화면에 남은 이전 계정의 내용을 비워요.
  useEffect(()=>{
    if(isDemo)return
    setReport(sampleOf('SQUAT'));setActive(null);setWorking(null);setDraft(undefined);setLoadError('');setNotices(false)
  },[store.userId])
  useEffect(()=>{if(!isDemo&&store.notice&&!user&&page!=='home'){if(page!=='auth')returnTo.current=page;go('auth')}},[store.notice])
  useEffect(()=>{if(!isDemo&&(page==='home'||page==='trainers'))store.reloadTrainers()},[page])
  const main=useRef<HTMLElement>(null), bell=useRef<HTMLButtonElement>(null)
  useEffect(()=>{const apply=()=>{setPage(currentPage());setDraft(undefined);setReporting(undefined);setCharging(undefined);if(currentPage()!=='auth')setLoginReason('');setNotices(false);setLoadError('');window.scrollTo(0,0)};window.addEventListener('hashchange',apply);return ()=>window.removeEventListener('hashchange',apply)},[])
  useEffect(()=>{if(page!=='home')main.current?.focus({preventScroll:true})},[page])
  function show(r:Report){setLoadError('');setReport(r);go('result')}
  // 지난 기록은 서버에서 다시 받아온다. 영상은 저장하지 않으므로 판정과 피드백만 보인다.
  function open(id:number){getAnalysis(id).then(show,error=>setLoadError(error instanceof ApiError?error.message:'결과를 불러오지 못했어요. 잠시 뒤 다시 시도해 주세요.'))}
  function finish(r:Report){if(report.clip?.url)URL.revokeObjectURL(report.clip.url);store.addReport(summarize(r));show(r)}
  function selectCoach(id:number){setCoach(id);go('trainer')}
  // 영상과 관절선은 보내지 않고 판정과 피드백만 보낸다.
  function shareable({clip:_clip,track:_track,warnings:_warnings,...result}:Report):Analysis{return result}
  function openChat(id:number,result?:Analysis){if(!store.myThreads.some(t=>t.coach===id&&!ended(t)&&t.status!=='DRAFT')&&needLogin())return;store.openChat(id,result).then(thread=>{setActive(thread);go('chat')},showError)}
  const chatActions:ChatActions={send:store.sendMessage,cancel:store.cancelThread,end:store.endThread,answerClose:store.answerClose,review:store.reviewThread,load:store.loadThread,reloadVideo:store.reloadVideo}
  const trainerActions:TrainerActions={answer:store.sendAnswer,proposeClose:store.proposeClose,load:store.loadThread,reloadVideo:store.reloadVideo}
  const memberCalls=<MemberCalls calls={myCalls.filter(c=>['WAITING','TRAINER_READY','DECLINED','EXPIRED'].includes(c.status))} busy={calling.pending} start={startCall} cancel={c=>void calling.run(()=>store.cancelCall(c))} chat={id=>openChat(id)}/>
  const menu:readonly {id:Page;label:string;icon:IconName}[]=admin?adminNav:approval?waitingNav:trainer===undefined?nav:trainerNav, badge:Partial<Record<Page,number>>=admin?{'admin-reports':admin.reports.filter(r=>r.status==='NEW').length,'admin-trainers':admin.accounts.filter(a=>a.approval?.status==='PENDING').length}:trainer===undefined?{}:{studio:fresh.length,replies:store.trainerThreads.filter(needsReply).length}
  const activeNav = admin?page:trainer!==undefined?(page==='call'?'calls':page):page==='result'?'analysis':(['trainer','matching','call','summary'].includes(page)?'trainers':(['auth','studio','replies','calls','earnings','settings'].includes(page)?'profile':page))
  function links(mobile=false){return menu.map(n=><a aria-current={n.id===activeNav?'page':undefined} key={n.id} href={`#${n.id}`} onClick={()=>{setNotices(false);if(n.id==='chat')setActive(null);if(n.id==='replies')setWorking(null)}} className={mobile?`flex min-h-[61px] min-w-0 flex-1 flex-col items-center justify-center gap-1 text-center text-xs font-bold ${n.id===activeNav?'text-brand-dark':'text-muted'}`:`relative flex h-full min-h-11 items-center whitespace-nowrap px-3 text-[15px] font-bold transition hover:text-brand-dark lg:px-4 ${n.id===activeNav?'text-brand-dark after:absolute after:inset-x-3 after:bottom-0 after:h-[3px] after:rounded-t-sm after:bg-brand lg:after:inset-x-4':'text-muted'}`}>{mobile&&<Icon name={n.icon} size={20}/>}<span className="flex items-center gap-1.5">{n.label}{!!badge[n.id]&&<span className="grid h-5 min-w-5 place-items-center rounded-full bg-[#d92f3c] px-1.5 text-xs font-bold text-white tabular-nums">{badge[n.id]}</span>}</span></a>)}
  return <CreditContext.Provider value={store.wallet&&{balance:store.wallet.balance,open:setCharging}}><ReportContext.Provider value={store.support&&!admin?openReport:undefined}><div className="flex min-h-screen flex-col">
    {reporting&&store.support&&<ReportDialog target={reporting} close={()=>setReporting(undefined)} submit={store.support.sendReport}/>}
    {draft&&member&&<CallDialog draft={draft} latest={reports.find(r=>!isSample(r))} close={()=>{const left=draft.coach!==undefined&&myCalls.some(c=>c.coach===draft.coach&&openCall(c));setDraft(undefined);if(left)go('trainers')}} submit={submitCall}/>}
    {readyCall&&!readyCall.hushed&&<ReadyAlarm request={readyCall} busy={calling.pending} start={()=>startCall(readyCall)} later={()=>store.snoozeCall(readyCall)}/>}
    {alarm&&<RequestAlarm key={alarm.key} request={alarm} busy={answeringRequest.pending} sound={sound} accept={()=>answer(alarm,true)} decline={()=>answer(alarm,false)} later={store.dismissAlarm}/>}
    <header className="sticky top-0 z-30 border-b border-line bg-white"><div className="mx-auto flex h-[64px] max-w-[1264px] items-center justify-between gap-3 px-4 sm:h-[68px] sm:px-8">
      <a href={`#${startPage(user?.role)}`} className="inline-flex min-h-11 shrink-0 items-center gap-2.5 text-[24px] leading-none font-extrabold tracking-[-.06em]" aria-label="FormMate 홈"><span className="grid h-9 w-9 place-items-center rounded-[10px] bg-brand text-white"><Icon name="logo" size={23}/></span><span className="max-[359px]:hidden">FormMate<span className="text-brand">.</span></span>{!member&&<span className="rounded-md bg-ink px-2 py-1 text-[13px] tracking-normal text-white">{admin?'관리자':'트레이너'}</span>}</a>
      <nav aria-label="주 메뉴" className="hidden h-full items-center md:flex">{links()}</nav>
      <div className="relative flex shrink-0 items-center gap-1 sm:gap-2">
        {!admin&&<button ref={bell} type="button" aria-label="알림" aria-expanded={notices} onClick={()=>setNotices(!notices)} className="relative grid h-11 w-11 place-items-center rounded-xl text-muted hover:bg-page"><Icon name="alarm" size={21}/>{(readyCall||fresh.length>0)&&<span className="absolute top-2.5 right-2.5 h-2 w-2 rounded-full border border-white bg-brand"/>}</button>}
        {notices&&<div onKeyDown={e=>{if(e.key==='Escape'){setNotices(false);bell.current?.focus()}}} className={`${section} absolute top-12 right-0 w-[min(290px,calc(100vw-32px))] p-4 shadow-lg`}><div className="flex items-center justify-between"><strong>알림</strong><button onClick={()=>{setNotices(false);bell.current?.focus()}} aria-label="알림 닫기" className="grid h-11 w-11 place-items-center rounded-xl hover:bg-page"><Icon name="close" size={17}/></button></div>{trainer!==undefined?(fresh.length?<div className="space-y-1.5">{fresh.slice(0,4).map(q=><button key={q.key} onClick={()=>{setNotices(false);go('studio')}} className="block min-h-11 w-full rounded-xl bg-page px-3 py-2 text-left text-sm font-semibold hover:bg-[#e9edf5]">{q.member} 회원의 {kindLabel[q.kind]} 요청<span className="block font-normal text-muted">{ago(q.requestedAt)}</span></button>)}</div>:<p className="text-sm text-muted">새 요청이 없어요.</p>):readyCall?<button onClick={()=>{setNotices(false);startCall(readyCall)}} className="min-h-11 w-full rounded-xl bg-page px-3 py-2 text-left text-sm font-semibold hover:bg-[#e9edf5]">{coaches[readyCall.coach]?.name} 코치가 지금 통화할 수 있어요<span className="block font-normal text-muted">눌러서 통화 시작하기</span></button>:<p className="text-sm text-muted">새 알림이 없어요.</p>}</div>}
        {!member?<>{store.earnings&&!approval&&<a href="#earnings" aria-label={`모은 크레딧 ${store.earnings.total}`} className="hidden min-h-11 items-center gap-1.5 rounded-xl px-2.5 text-[15px] font-bold tabular-nums hover:bg-page sm:flex"><Icon name="coin" size={20} className="text-[#b97700]"/>{store.earnings.total.toLocaleString('ko-KR')}</a>}{trainer!==undefined&&<a href="#settings" aria-label="내 프로필 설정" className="hidden rounded-full sm:block"><Avatar id={trainer} size="h-9 w-9"/></a>}<button onClick={signOut} className="min-h-11 rounded-xl px-2.5 text-sm font-bold whitespace-nowrap text-muted hover:bg-page">로그아웃</button></>:<>{isDemo&&<CreditButton balance={store.wallet?.balance} open={()=>{setNotices(false);if(store.wallet)setCharging(0);else askLogin('크레딧을 충전하려면 먼저 로그인해 주세요.')}}/>}<button onClick={()=>go(user?.role==='트레이너'?'studio':user?'profile':'auth')} aria-label={user?'내 계정':isDemo?'로그인 또는 회원가입':'로그인'} className="flex min-h-11 min-w-11 items-center justify-center gap-1 rounded-xl px-1.5 text-muted hover:bg-page"><span className="grid h-8 w-8 place-items-center rounded-full bg-[#edf2ff] text-brand-dark"><Icon name="user" size={17}/></span><Icon name="down" size={13} className="hidden lg:block"/></button></>}
      </div>
    </div></header>
    <main ref={main} tabIndex={-1} className="mx-auto w-full max-w-[1264px] flex-1 px-4 pt-5 pb-10 outline-none sm:px-8 sm:pt-7">
      {loadError&&<div role="alert" className="mb-4 flex items-center justify-between gap-3 rounded-xl bg-[#ffecef] py-2 pr-2 pl-4 text-[15px] font-semibold text-[#b92531]">{loadError}<Button kind="ghost" onClick={()=>setLoadError('')}>닫기</Button></div>}
      {[store.reportsError,store.callsError,page==='home'?store.trainersError:''].filter(Boolean).map(text=><p key={text} role="alert" className="mb-4 text-[15px] font-semibold text-[#b92531]">{text}</p>)}
      {!isDemo&&store.restoring&&page!=='home'?<Waiting text="로그인 확인 중이에요."/>
      :locked?<div className={`${section} grid justify-items-center gap-4 p-12 text-center`}><p className="text-[15px] text-muted">로그인하면 볼 수 있어요.</p><Button onClick={()=>{returnTo.current=route;go('auth')}}>로그인</Button></div>
      :preparing?<Waiting text="프로필을 불러오는 중이에요." error={store.profileError} retry={store.reloadProfile}/>
      :<>
      {page==='home'&&<Home go={go} reports={reports} open={open} coach={selectCoach} loggedOut={!isDemo&&!user}/>}
      {page==='analysis'&&<Wizard finish={finish} preview={show} verify={store.verify}/>}
      {page==='result'&&<Result key={report.id} report={report} threads={store.myThreads} send={id=>openChat(id,shareable(report))} call={id=>requestCall(id,shareable(report))}/>}
      {(page==='trainers'||(page==='trainer'&&!coachOpen))&&(!coachList().length&&(store.trainersLoading||store.trainersError)?<Waiting text="트레이너를 불러오는 중이에요." error={store.trainersError} retry={store.reloadTrainers}/>:<Trainers select={selectCoach} match={sport=>{if(!needLogin())setDraft({sport})}}>{memberCalls}</Trainers>)}
      {page==='trainer'&&coachOpen&&<Trainer id={coach} go={go} request={()=>requestCall(coach)} waiting={myCalls.some(c=>c.coach===coach&&openCall(c))} talking={store.myThreads.some(t=>t.coach===coach&&!ended(t)&&t.status!=='DRAFT')} chat={()=>openChat(coach)}/>}
      {page==='matching'&&matching&&<Matching match={matching} threads={store.myThreads} go={go} chat={id=>openChat(id,matching.result)}/>}
      {page==='call'&&call&&<Call key={call.id} call={call} finish={()=>void store.endCall().catch(showError)} fail={store.failCall}/>}
      {page==='summary'&&<Summary save={store.reviewCall} entry={store.lastCall} go={go} chat={id=>openChat(id)}/>}
      {page==='chat'&&<Chat threads={store.myThreads} error={store.chatError} active={active} select={setActive} actions={chatActions} start={id=>openChat(id)} discard={t=>{store.discardDraft(t);setActive(null)}} open={show} openById={open}/>}
      {page==='profile'&&<Profile saveReview={store.reviewCall} reports={reports} history={store.history} open={open} go={go} user={user}>{store.wallet&&<CreditHistory wallet={store.wallet}/>}{memberCalls}</Profile>}
      {page==='auth'&&<Auth signIn={signIn} user={user} notice={store.notice||loginReason} signOut={signOut}/>}
      {!admin&&(page==='admin'||adminNav.some(n=>n.id===page))&&<AdminLogin signIn={signIn}/>}
      {admin&&page==='admin-reports'&&<AdminReports admin={admin}/>}
      {admin&&page==='admin-accounts'&&<AdminAccounts admin={admin}/>}
      {admin&&page==='admin-trainers'&&<AdminTrainers admin={admin}/>}
      {trainer===undefined&&trainerNav.some(n=>n.id===page)&&<div className={`${section} grid justify-items-center gap-4 p-12 text-center`}><p className="text-[15px] text-muted">트레이너 계정으로 로그인하면 볼 수 있어요.</p><Button onClick={()=>go('auth')}>로그인</Button></div>}
      {approval&&page==='studio'&&<ApprovalPage approval={approval} openProfile={()=>go('settings')}/>}
      {trainer!==undefined&&!approval&&page==='studio'&&<Mailbox busy={busy} pending={answeringRequest.pending} error={store.chatError} load={store.loadThread} reloadVideo={store.reloadVideo} coach={trainer} requests={requests} online={online} accept={q=>answer(q,true)} decline={q=>answer(q,false)} openChat={id=>{setWorking(id);go('replies')}}/>}
      {trainer!==undefined&&page==='replies'&&<TrainerChats threads={store.trainerThreads.filter(t=>answering(t)||t.status==='CLOSED')} error={store.chatError} active={working} select={setWorking} actions={trainerActions} go={go}/>}
      {trainer!==undefined&&page==='calls'&&<TrainerCalls pending={answeringRequest.pending} error={switching.error} busy={busy} online={online} toggle={()=>setOnline(!online)} requests={requests} accept={q=>answer(q,true)} decline={q=>answer(q,false)} history={store.trainerHistory}/>}
      {page==='earnings'&&store.earnings&&<EarningsPage earnings={store.earnings}/>}
      {trainer!==undefined&&page==='settings'&&<TrainerSettings key={trainer} coach={trainer} save={store.saveProfile} online={online} toggle={()=>setOnline(!online)} sound={sound} setSound={setSound}/>}
      </>}
    </main>
    <Footer services={menu.filter(m=>m.id!=='home')} support={!admin} note={isDemo?'체험용 서비스 · 변경 내용은 현재 세션에서만 유지돼요.':undefined}/>
    <nav aria-label="모바일 주 메뉴" className="fixed inset-x-0 bottom-0 z-20 flex border-t border-line bg-white pb-[env(safe-area-inset-bottom)] md:hidden">{links(true)}</nav>
    {charging!==undefined&&store.wallet&&<CreditDialog wallet={store.wallet} need={charging} close={()=>setCharging(undefined)}/>}
  </div></ReportContext.Provider></CreditContext.Provider>
}
const startPage=(role?:Member['role']):Page=>role==='관리자'?'admin-reports':role==='트레이너'?'studio':'home'
function stableGo(page:Page){if(currentPage()===page){window.scrollTo(0,0);return}window.location.hash=page}
