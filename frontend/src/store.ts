// 화면이 쓰는 상태와 동작. server/store.ts가 만들어요.
// 화면은 다음 상태를 계산하지 않고 하려는 일을 불러요. 실패하면 ApiError를 던지고 화면이 message를 보여줘요.
import type { ActiveCall, AutoMatch, CallRequest, Clip, Coach, Coaching, Matching, Member, Message, Report, Review, Thread, TrainerRequest } from './model'
import type { AdminStore, SupportStore } from './admin-model'
import type { Earnings, Wallet } from './credit'
import type { AnalysisSummary } from './imbalance'

export type SignRole = 'MEMBER' | 'TRAINER'
export type SignInValues = { email: string; password: string; role: SignRole }
export type CodePurpose = 'SIGNUP' | 'PASSWORD_RESET' | 'WITHDRAW'
/** 탈퇴할 때 본인인지 확인할 방법을 고르는 데 써요. */
export type Account = { email: string; hasPassword: boolean }
/** 확인한 이메일. token은 30분 동안 한 번만 쓸 수 있어요. account는 이미 가입한 이메일일 때만 있어요. */
export type VerifiedEmail = { token: string; account?: { role: SignRole; hasPassword: boolean; kakaoLinked: boolean } }
/** 카카오로 확인했지만 계정이 없을 때. link면 같은 이메일로 가입한 계정이 있어요. email이 없으면 인증번호로 확인해야 해요. */
export type KakaoStep = { link: boolean; role: SignRole; ticket: string; email?: string; name: string }
/** 카카오에서 돌아온 결과. back은 로그인한 뒤 돌아갈 화면이에요. */
export type KakaoReturned = { role: SignRole; back?: string; code?: string; problem?: string }
export type KakaoStore = {
  /** 카카오 앱 키를 설정했는지. 아니면 버튼을 보여주지 않아요. */
  enabled: boolean
  returned?: KakaoReturned
  /** 카카오 로그인 화면으로 떠나요. */
  start(role: SignRole, back?: string): void
  /** 로그인됐으면 member, 가입이나 연결이 필요하면 step이 있어요. */
  finish(returned: KakaoReturned): Promise<{ member?: Member; step?: KakaoStep }>
  signUp(values: { role: SignRole; ticket: string; token?: string; name: string }): Promise<Member>
  /** 비밀번호나 인증한 이메일(token) 중 하나로 계정 주인임을 확인해요. */
  link(values: { role: SignRole; ticket: string; password?: string; token?: string }): Promise<Member>
}
export type MessageDraft = { text: string; clip?: Clip; result?: Report }
/** 영상을 올리는 동안 진행률(0~100)을 알리고, signal로 취소해요. */
export type SendOptions = { onProgress?: (percent: number) => void; signal?: AbortSignal }
export type AnswerDraft = { text: string; target?: { clip: Clip; timeMs: number } }

export type SessionStore = {
  user?: Member
  /** 계정이 바뀌면 화면이 가진 상태를 비워요. 로그아웃 상태면 undefined예요. */
  userId?: number
  account?: Account
  /** 새로고침 뒤 저장한 로그인을 확인하는 중 */
  restoring: boolean
  /** 로그인 화면에 보여줄 안내(로그인 만료, 복원 실패) */
  notice: string
  /** 아직 닫지 않은 관리자의 경고 사유 */
  warning?: string
  dismissWarning(): void
  signIn(values: SignInValues): Promise<Member>
  /** 관리자 로그인. 이 탭에서만 유지돼요. */
  signInAdmin(values: { email: string; password: string }): Promise<Member>
  /** 계정과 데이터를 모두 지우고 로그아웃해요. 비밀번호나 인증한 이메일(token) 중 하나로 확인해요. */
  withdraw(proof: { password?: string; token?: string }): Promise<void>
  sendCode(email: string, purpose: CodePurpose): Promise<void>
  verifyCode(email: string, purpose: CodePurpose, code: string): Promise<VerifiedEmail>
  signUp(values: { role: SignRole; token: string; name: string; password: string }): Promise<Member>
  /** 비밀번호를 바꾸고 바로 로그인해요. 다른 기기는 로그아웃돼요. */
  resetPassword(token: string, password: string): Promise<Member>
  kakao: KakaoStore
  signOut(): Promise<void>
  /** 오래 걸리는 일을 시작하기 전에 로그인이 살아 있는지 확인해요. */
  verify(): Promise<void>
}
export type AccountStore = {
  reports: AnalysisSummary[]
  addReport(summary: AnalysisSummary): void
  reportsError: string
  trainersLoading: boolean
  trainersError: string
  reloadTrainers(): void
  /** 트레이너의 내 프로필을 아직 불러오지 못함 */
  profileLoading: boolean
  profileError: string
  reloadProfile(): void
  /** 트레이너의 '통화 받기' 값 */
  online: boolean
  setOnline(on: boolean): Promise<void>
  /** photo는 사진을 바꿨을 때만 넘겨요. 사진만 실패하면 프로필은 저장한 뒤 그 이유를 던져요. */
  saveProfile(patch: Partial<Coach>, photo?: File): Promise<void>
}
export type ChatStore = {
  /** 회원 화면의 대화(쓰는 중인 DRAFT 포함) */
  myThreads: Thread[]
  /** 로그인한 트레이너의 대화 */
  trainerThreads: Thread[]
  chatError: string
  /** 그 코치와 진행 중인 대화를 열거나 초안을 만들어 id를 돌려줘요. result를 넘기면 바로 요청해요. */
  openChat(coach: number, result?: Report): Promise<number>
  discardDraft(thread: Thread): void
  /** 초안이면 대화를 만들어요. 보낸 대화의 id를 돌려줘요. */
  sendMessage(thread: Thread, draft: MessageDraft, options?: SendOptions): Promise<number>
  sendAnswer(thread: Thread, answer: AnswerDraft): Promise<void>
  cancelThread(thread: Thread): Promise<void>
  endThread(thread: Thread): Promise<void>
  proposeClose(thread: Thread): Promise<void>
  answerClose(thread: Thread, agree: boolean): Promise<void>
  /** 끝난 대화에 별점과 리뷰를 남기거나 고쳐요. */
  reviewThread(thread: Thread, review: Review): Promise<void>
  /** 대화를 열 때마다 불러요. 메시지를 불러오고 messagesLoading·messagesError를 채워요. */
  loadThread(id: number): void
  /** 영상 주소가 만료돼 재생에 실패하면 불러요. 메시지를 다시 불러 주소를 한 번 새로 받아요. */
  reloadVideo(threadId: number, videoId: number): void
}
export type CallStore = {
  /** 회원이 남긴 통화 요청 */
  myCalls: CallRequest[]
  /** 트레이너 요청함(통화와 피드백) */
  requests: TrainerRequest[]
  /** 다른 회원의 답이나 자동 매칭을 기다리는 중이라 '지금 가능'을 누를 수 없음 */
  busy: boolean
  /** 지금 알림창으로 띄울 요청의 key */
  ringing?: string
  dismissAlarm(): void
  matching?: Matching
  call?: ActiveCall
  lastCall?: Coaching
  /** 회원의 코칭 기록 */
  history: Coaching[]
  /** 트레이너의 지난 통화 */
  trainerHistory: Coaching[]
  callsError: string
  /** credits는 화면에 보여준 금액이에요. 바로 매칭이면 최대 금액이에요. coach가 있으면 지정 요청, 없으면 바로 매칭(matching이 채워져요). */
  submitCall(values: AutoMatch & { coach?: number; credits: number }): Promise<void>
  cancelCall(request: CallRequest): Promise<void>
  /** 회원이 '지금 가능'에 응해요. call이 채워져요. */
  startCall(request: CallRequest): Promise<void>
  /** '지금 가능' 알림을 나중에 보기 */
  snoozeCall(request: CallRequest): void
  /** 매칭 화면을 떠날 때. 매칭이 없으면 아무것도 하지 않아요. */
  leaveMatching(): Promise<void>
  /** 통화를 끝내거나 통화 화면을 떠날 때. 통화가 없으면 아무것도 하지 않아요. */
  endCall(): Promise<void>
  /** 끝난 통화에 별점과 리뷰를 남기거나 고쳐요. */
  reviewCall(entry: Coaching, review: Review): Promise<void>
  /** 통화를 연결하거나 이어갈 수 없을 때. 서버에 끝을 알리고, 화면이 이유를 보여줄 수 있게 endCall까지 call을 남겨요. */
  failCall(callId: number, reason?: string): void
  /** 요청함의 수락·거절. 통화가 시작되면 call이 채워져요. */
  answerRequest(request: TrainerRequest, accept: boolean): Promise<void>
}
/** wallet은 로그인한 회원의 크레딧, earnings는 트레이너가 모은 크레딧이고 불러오기 전에는 비어 있어요. admin은 관리자로, support(신고 보내기)는 회원이나 트레이너로 로그인했을 때만 있어요. */
export type Store = SessionStore & AccountStore & ChatStore & CallStore & { admin?: AdminStore; support?: SupportStore; wallet?: Wallet; earnings?: Earnings }
export type { Message }
