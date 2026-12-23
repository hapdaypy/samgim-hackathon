// 화면이 쓰는 타입과 화면과 무관한 함수. 상태와 필드 이름은 docs/api의 명세와 같아요.
import { isDemo } from './server/api'
import { isLocked } from './admin-model'
import type { Approval, Lock } from './admin-model'
import type { AnalysisRef } from './server/api'
import { exerciseNames } from './imbalance'
import type { Analysis, Exercise } from './imbalance'
import type { PoseTrack } from './pose-analysis'

export { isDemo }
export type { AnalysisRef }

/* ---------- 트레이너 ---------- */
export type CallStatusOfCoach = 'AVAILABLE'|'BUSY'|'OFFLINE'
// 가격은 0이면 무료, 정하지 않았으면 null이에요. approval이 없으면 승인된 트레이너예요.
export type Coach = { name:string; specialties:Exercise[]; certification:string; callPrice:number|null; callStatus:CallStatusOfCoach; bio:string; photoUrl?:string; feedbackPrice:number|null; feedbackAnswerLimit:number; lock?:Lock; approval?:Approval }
/** 요청할 때 쓸 크레딧. 1크레딧은 1원이라 가격이 곧 크레딧이에요. */
export const creditCost = (price:number|null) => price??0
export const creditText = (credits:number) => `${credits.toLocaleString('ko-KR')}크레딧`
/** 가격을 정하지 않은 트레이너에게는 요청할 수 없어요. 서버는 아직 크레딧을 받지 않아서 체험 모드에서만 막아요. */
export const priceMissing = (price:number|null) => isDemo&&price===null
/** 요청에 쓴 크레딧. payer는 낸 회원 계정, earnedAt은 트레이너에게 쌓인 때예요. 체험 모드에서만 써요. */
export type Payment = {cost?:number;payer?:string;paidAt?:string;earnedAt?:string}
/** 크레딧 기록 한 줄. HELD는 아직 트레이너에게 가지 않은 크레딧이고, REFUNDED는 회원이 돌려받은 크레딧이에요. */
export type CreditEntry = {id:string;at:string;kind:'CHARGE'|'CALL'|'CHAT';credits:number;state:'DONE'|'HELD'|'REFUNDED';coach?:number;member?:string}
export const callStatusNames:Record<CallStatusOfCoach,string> = {AVAILABLE:'온라인',BUSY:'통화 중',OFFLINE:'오프라인'}
export const sportText = (list:Exercise[]) => list.map(e=>exerciseNames[e]).join(', ')
// 트레이너 ID를 키로 하는 표. 체험 모드는 예시 코치 4명, 서버 모드는 server/trainers.ts가 채워요.
// 트레이너가 프로필을 저장하거나 통화 받기를 바꾸면 이 표를 고쳐서 회원 화면에도 보여요.
export const coaches: Record<number, Coach> = isDemo ? {
  0: { name: '김도윤', feedbackPrice: 12000, feedbackAnswerLimit: 3, specialties: ['SQUAT','DEADLIFT'], certification: '생활스포츠지도사 2급', callPrice: 18000, callStatus: 'AVAILABLE', bio: '기본부터 차근차근, 혼자서도 재현할 수 있는 자세를 함께 만듭니다.' },
  1: { name: '이서아', feedbackPrice: 10000, feedbackAnswerLimit: 3, specialties: ['SQUAT','BENCH_PRESS'], certification: '국제 공인 퍼스널 트레이너', callPrice: 16000, callStatus: 'AVAILABLE', bio: '처음 운동하시는 분도 이해하기 쉬운 동작과 설명으로 코칭합니다.' },
  2: { name: '박준혁', feedbackPrice: 15000, feedbackAnswerLimit: 5, specialties: ['SQUAT','DEADLIFT','BENCH_PRESS'], certification: '생활스포츠지도사 1급', callPrice: 22000, callStatus: 'BUSY', bio: '3대 운동에서 힘을 전달하는 방법과 몸의 균형을 중점적으로 살펴봅니다.' },
  3: { name: '정하린', feedbackPrice: 9000, feedbackAnswerLimit: 2, specialties: ['DEADLIFT','BENCH_PRESS'], certification: '생활스포츠지도사 2급', callPrice: 15000, callStatus: 'OFFLINE', bio: '편안한 운동 습관이 자리 잡도록 개인별 연습 방법을 안내합니다.' },
} : {}
export const allCoaches = () => Object.entries(coaches).map(([id,c])=>({...c,id:Number(id)}))
export const approved = (c?:Coach) => (c?.approval?.status??'APPROVED')==='APPROVED'
/** 회원에게 보여줄 트레이너. 승인 전이거나 관리자가 잠근 트레이너는 빠져요. */
export const coachList = () => allCoaches().filter(c=>approved(c)&&!isLocked(c.lock))

/* ---------- 측정 결과와 영상 ---------- */
/** videoId는 서버에 올라간 영상, file은 아직 올리지 않은 영상이에요. */
export type Clip = { name: string; url?: string; duration?: number; videoId?: number; file?: File }
// 다시 불러오면 서명 주소가 바뀌므로 올라간 영상은 videoId로 비교해요.
export const sameClip = (a?:Clip,b?:Clip) => a===b||(a?.videoId!==undefined&&a.videoId===b?.videoId)
export const clipSeconds = (clip?: Clip) => clip?.duration ?? 10.5
// 영상과 관절선은 저장하지 않는다. 방금 측정한 결과에만 붙어 있다.
export type Report = Analysis & { clip?: Clip; track?: PoseTrack; warnings?: string[] }

/* ---------- 별점과 리뷰 ----------
 * docs/api/07-review.md와 같아요. 별점(1~5)은 필수, 글은 선택이라 없으면 빈 문자열이에요. */
export type Review = {rating:number;text:string}
// review가 undefined면 서버가 아직 리뷰를 지원하지 않는 거예요. 아직 쓰지 않았으면 null이에요.
const reviewSupported = (x:{review?:Review|null}) => isDemo||x.review!==undefined
/** 답변을 한 번이라도 받고 끝난 대화에만 리뷰를 남길 수 있어요. */
export const reviewable = (t:Thread) => t.status==='CLOSED'&&answers(t)>0&&reviewSupported(t)
/** 연결됐다가 끝난 통화에만 리뷰를 남길 수 있어요. */
export const callReviewable = (c:Coaching) => !c.failed&&reviewSupported(c)

/* ---------- 피드백 대화 ----------
 * 상태와 필드 이름은 docs/api/03-feedback-chat.md와 같아요.
 * DRAFT만 화면에서 쓰는 값이에요. 코치를 골랐지만 첫 질문을 아직 보내지 않은 상태라 서버에는 없어요. */
// result는 전체 측정 결과, analysis는 요약만 받은 경우예요(전체는 GET /analyses/{id}).
export type Message = { id?:number; senderRole:'MEMBER'|'TRAINER'; text:string; clip?:Clip; target?:{clip:Clip;timeMs:number}; result?:Report; analysis?:AnalysisRef }
export type ThreadStatus = 'DRAFT'|'REQUESTED'|'WAITING_ANSWER'|'ANSWERED'|'CLOSED'|'DECLINED'|'CANCELED'|'EXPIRED'
export type CloseReason = 'LIMIT_REACHED'|'MEMBER_AGREED'|'MEMBER_ENDED'|'ADMIN_ENDED'
/** closeRequestedAt은 코치가 종료를 제안하고 답을 기다릴 때만 있어요.
 *  answersUsed와 preview는 메시지를 아직 불러오지 않은 서버 대화에서 써요.
 *  체험 모드에서는 member가 없으면 이 브라우저에서 체험 중인 회원의 대화예요. */
export type Thread = {id:number; coach:number; member?:string; lastMessageAt:string; status:ThreadStatus; closeRequestedAt?:string; closeReason?:CloseReason; answerLimit:number; messages:Message[]; answersUsed?:number; preview?:{senderRole:'MEMBER'|'TRAINER';text:string}; messagesLoading?:boolean; messagesError?:string; review?:Review|null} & Payment
export const threadLabel:Record<ThreadStatus,string> = {DRAFT:'작성 중',REQUESTED:'수락 대기',WAITING_ANSWER:'피드백 대기',ANSWERED:'답변 도착',CLOSED:'종료',DECLINED:'거절',CANCELED:'취소',EXPIRED:'만료'}
export const answers = (t:Thread) => t.answersUsed??t.messages.filter(m=>m.senderRole==='TRAINER').length
export const answersLeft = (t:Thread) => Math.max(0,t.answerLimit-answers(t))
/** 답변을 하나도 못 받고 끝난 대화는 크레딧을 돌려줘요. */
export const refunded = (t:Thread) => ended(t)&&answers(t)===0
export const memberName = (t:{member?:string}) => t.member??'운동 메이트'
export const ended = (t:Thread) => ['CLOSED','DECLINED','CANCELED','EXPIRED'].includes(t.status)
export const answering = (t:Thread) => t.status==='WAITING_ANSWER'||t.status==='ANSWERED'
export const needsReply = (t:Thread) => t.status==='WAITING_ANSWER'

/* ---------- 영상통화 요청 ----------
 * 상태 이름은 docs/api/04-call-request.md와 같아요. */
export type CallStatus = 'WAITING'|'TRAINER_READY'|'ACCEPTED'|'DECLINED'|'CANCELED'|'TIMED_OUT'|'EXPIRED'
// 체험 모드에서는 member가 없으면 이 브라우저의 회원 요청이에요. before는 '지금 가능'을 누르기 전의 코치 접속 상태예요.
export type CallRequest = {id:number;mode:'AUTO'|'DIRECT';coach:number;member?:string;at:string;text:string;result?:Analysis;status:CallStatus;expiresAt:number;readyUntil?:number;before?:CallStatusOfCoach;answered?:boolean;hushed?:boolean;callId?:number} & Payment
export const openCall = (c:CallRequest) => c.status==='WAITING'||c.status==='TRAINER_READY'
export type CallDraft = {coach?:number;sport?:Exercise|'';result?:Analysis}
export type AutoMatch = {sport:Exercise|'';text:string;result?:Analysis}
/** 바로 매칭 화면이 보여줄 상태. coach는 지금 물어보는 코치, tried는 지금까지 물어본 코치(지금 코치 포함)예요.
 *  over는 연결할 코치가 없어 끝난 상태, until은 untilLabel 옆에 남은 시간을 보여줄 시각이에요. */
export type Matching = {sport:Exercise|'';result?:Analysis;coach?:number;tried:number[];accepted:boolean;over:boolean;until?:number;untilLabel:string}

/* ---------- 통화 ---------- */
/** 지금 하는 통화. id는 서버 모드의 callId예요. member가 있으면 트레이너 화면이에요.
 *  result가 없고 analysisId만 있으면 화면이 GET /analyses/{id}로 불러와요. */
export type ActiveCall = {id:number;coach:number;member?:string;result?:Report;analysisId?:number;connectedAt?:string}
/** 끝난 통화. failed는 연결하지 못한 이유예요(지난 통화 목록에는 없어요). */
export type Coaching = {id:number; coach:number; member?:string; duration:number; endedAt:string; failed?:string; review?:Review|null; payer?:string}

/* ---------- 트레이너 요청함 ----------
 * 자동 매칭, 지정 요청, 피드백 요청을 같은 모양으로 다뤄요. 이름은 docs/api/04-call-request.md의 요청함과 같아요.
 * analysis는 요약만 받은 경우예요. */
export type TrainerRequest = {answerLimit?:number;key:string;kind:'AUTO_CALL'|'DIRECT_CALL'|'FEEDBACK';id:number;member:string;requestedAt:string;text:string;result?:Analysis;analysis?:AnalysisRef;messages?:Message[];status:'NEW'|'READY'|'ACCEPTED'|'DECLINED';expiresAt?:number;before?:CallStatusOfCoach;callId?:number}
export const requestLabel = {NEW:'새 요청',READY:'회원 답 대기',ACCEPTED:'수락함',DECLINED:'거절'}
export const kindLabel = {AUTO_CALL:'바로 통화',DIRECT_CALL:'통화 예약',FEEDBACK:'피드백 채팅'}
export const acceptLabel = {AUTO_CALL:'수락하고 통화하기',DIRECT_CALL:'지금 가능 알리기',FEEDBACK:'수락하고 채팅하기'}
export const noText = {AUTO_CALL:'지금 바로 통화하고 싶어 해요.',DIRECT_CALL:'시간이 될 때 통화하고 싶어 해요.',FEEDBACK:'영상을 보냈어요.'}

export type Member = {name:string;role:'일반 회원'|'트레이너'|'관리자';coach?:number}
