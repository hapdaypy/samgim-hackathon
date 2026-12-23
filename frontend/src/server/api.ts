// 서버 요청의 한 곳. 서버 주소는 VITE_API_BASE_URL로 바꿔요. 없으면 개발 중에는 내 컴퓨터의 서버, 배포한 화면은 같은 주소의 /api/v1을 써요.
import type { CallStatusOfCoach } from '../model'
import type { Exercise, Level } from '../imbalance'
import { isApp, sessionVault } from '../native'

export const baseUrl: string = (import.meta.env.VITE_API_BASE_URL || (import.meta.env.DEV ? 'http://localhost:8080/api/v1' : '/api/v1')).replace(/\/+$/, '')

export class ApiError extends Error {
  readonly code: string
  readonly status?: number
  /** 409 THREAD_ALREADY_OPEN에서 이미 열린 대화를 찾았을 때. 화면이 쓰던 글을 남긴 채 그 대화를 연다. */
  threadId?: number
  constructor(code: string, message: string, status?: number) { super(message); this.code = code; this.status = status }
}
const messages: Record<string, string> = {
  UNAUTHORIZED: '로그인이 필요해요. 로그인한 뒤 다시 시도해 주세요.',
  INVALID_CREDENTIALS: '이메일이나 비밀번호가 맞지 않아요.',
  FORBIDDEN: '이 계정으로는 할 수 없어요.',
  NOT_FOUND: '찾을 수 없어요. 목록을 다시 확인해 주세요.',
  INVALID_INPUT: '입력한 내용을 확인해 주세요.',
  FILE_TOO_LARGE: '파일이 너무 커요. 더 작은 파일을 골라 주세요.',
  THREAD_ALREADY_OPEN: '이 코치와 진행 중인 대화가 있어요.',
  THREAD_ENDED: '이미 끝난 대화예요.',
  THREAD_NOT_ACCEPTED: '요청을 수락한 뒤에 답할 수 있어요.',
  ANSWER_REQUIRED: '답변을 한 번 이상 보낸 뒤에 종료를 제안할 수 있어요.',
  CLOSE_NOT_REQUESTED: '종료 제안이 이미 사라졌어요.',
  INVALID_STATE: '지금 상태에서는 할 수 없어요. 다시 확인해 주세요.',
  REQUEST_ALREADY_OPEN: '이미 남긴 통화 요청이 있어요.',
  CALL_ALREADY_ACTIVE: '이미 진행 중인 통화가 있어요.',
  TRAINER_BUSY: '다른 통화를 기다리는 중이라 지금은 할 수 없어요.',
  CALL_ENDED: '이미 끝난 통화예요.',
  ROLE_MISMATCH: '다른 유형으로 가입한 계정이에요. 위에서 회원 유형을 바꿔 주세요.',
  TOO_MANY_REQUESTS: '너무 여러 번 시도했어요. 잠시 뒤 다시 시도해 주세요.',
  TRAINER_NOT_APPROVED: '승인된 뒤에 통화를 받을 수 있어요.',
  PRICE_NOT_SET: '아직 가격을 정하지 않은 트레이너예요. 다른 트레이너를 골라 주세요.',
  PRICE_CHANGED: '트레이너가 가격을 바꿨어요. 새 가격을 확인하고 다시 요청해 주세요.',
  NOT_ENOUGH_CREDIT: '크레딧이 모자라요. 충전하고 다시 요청해 주세요.',
  CHARGE_DISABLED: '지금은 충전할 수 없어요.',
  INVALID_CODE: '인증번호가 맞지 않거나 만료됐어요. 다시 확인하거나 새로 받아 주세요.',
  INVALID_VERIFICATION: '이메일 인증이 만료됐어요. 이메일을 다시 확인해 주세요.',
  EMAIL_ALREADY_USED: '이미 존재하는 계정이에요. 로그인해 주세요.',
  KAKAO_LOGIN_FAILED: '카카오 로그인이 만료됐어요. 다시 시도해 주세요.',
  INVALID_KAKAO_TICKET: '카카오 로그인이 만료됐어요. 처음부터 다시 해 주세요.',
  KAKAO_ALREADY_LINKED: '이 카카오나 계정은 이미 다른 곳에 연결돼 있어요.',
  KAKAO_UNAVAILABLE: '지금은 카카오를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.',
  REPORT_ALREADY_EXISTS: '이미 신고했어요. 관리자가 확인하고 처리할게요.',
  REPORT_NOT_ALLOWED: '연결된 통화만 신고할 수 있어요.',
}
export const errorOf = (code: string, status?: number, overrides?: Record<string, string>) =>
  new ApiError(code, overrides?.[code] ?? messages[code] ?? '서버에서 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.', status)

/** 이 브라우저의 로그인. 갱신하면 두 토큰이 함께 바뀌고, userId는 다른 탭에서 계정을 바꿨는지 볼 때 써요. */
export type Session = { accessToken: string; refreshToken: string; userId: number }
const SESSION_KEY = 'formmate.session'
/** 앱은 Keystore로 암호화한 저장소에 둬요(docs/api/08-account.md). */
const savedStorage = isApp ? sessionVault : localStorage
function parseSession(text: string | null): Session | null {
  try {
    const found = JSON.parse(text ?? 'null')
    return found?.accessToken && found.refreshToken && found.userId ? found : null
  } catch { return null }
}
/** 관리자 로그인은 이 탭에만 두고, 탭을 닫으면 사라져요. 있으면 브라우저에 저장한 로그인보다 먼저 써요. */
const tabSession = () => parseSession(sessionStorage.getItem(SESSION_KEY))
export const getSession = () => tabSession() ?? parseSession(savedStorage.getItem(SESSION_KEY))
export const getToken = (): string | null => getSession()?.accessToken ?? null
export function setSession(login: LoginDto | null) {
  const storage = login ? (login.user.role === 'ADMIN' ? sessionStorage : savedStorage) : tabSession() ? sessionStorage : savedStorage
  if (!login) { storage.removeItem(SESSION_KEY); return }
  if (storage === savedStorage) sessionStorage.removeItem(SESSION_KEY)
  storage.setItem(SESSION_KEY, JSON.stringify({ accessToken: login.accessToken, refreshToken: login.refreshToken, userId: login.user.id } satisfies Session))
}
/** 다른 탭에서 로그인한 계정이 바뀌면 불러요. 해제 함수를 돌려줘요. */
export function onAccountSwitched(listener: () => void) {
  const check = (event: StorageEvent) => {
    if (tabSession() || (event.key !== null && event.key !== SESSION_KEY)) return
    if (event.key === null || parseSession(event.oldValue)?.userId !== parseSession(event.newValue)?.userId) listener()
  }
  window.addEventListener('storage', check)
  return () => window.removeEventListener('storage', check)
}
const listeners = new Set<() => void>()
/** 로그인이 끝났을 때 부를 함수를 등록한다. 해제 함수를 돌려준다. */
export function onSessionExpired(listener: () => void) { listeners.add(listener); return () => { listeners.delete(listener) } }
/** 토큰을 지우고 로그아웃시킨다. 그 사이 토큰이 바뀌었으면(갱신, 다른 계정) 아무것도 하지 않는다. */
function expireSession(sent: Session) {
  if (getSession()?.accessToken !== sent.accessToken) return
  setSession(null)
  listeners.forEach(listener => listener())
}

export const apiUrl = (path: string) => `${baseUrl}${path}`
async function send(url: string, init: RequestInit) {
  try { return await fetch(url, init) }
  catch (error) {
    if (init.signal?.aborted) throw error
    throw new ApiError('NETWORK', '서버에 연결하지 못했어요. 인터넷을 확인하고 다시 시도해 주세요.')
  }
}
async function failure(response: Response, overrides?: Record<string, string>) {
  const body = await response.json().catch(() => ({})), code = String(body.code ?? 'INTERNAL_ERROR')
  // 이용 제한은 서버가 기간과 사유를 문구에 넣어 줘요.
  return code === 'ACCOUNT_SUSPENDED' && body.message ? new ApiError(code, body.message, response.status) : errorOf(code, response.status, overrides)
}

let renewing: Promise<Session | null> | undefined
async function refresh(sent: Session): Promise<Session | null> {
  const now = getSession()
  if (now?.userId !== sent.userId) return null
  // 다른 요청이나 다른 탭이 먼저 갱신했어요.
  if (now.accessToken !== sent.accessToken) return now
  const response = await send(apiUrl('/auth/refresh'), { ...json('POST', { refreshToken: now.refreshToken }), headers: { 'Content-Type': 'application/json' } })
  if (response.status === 401) { expireSession(sent); return null }
  if (!response.ok) throw await failure(response)
  const login: LoginDto = await response.json()
  // 갱신하는 동안 로그아웃했으면 되살리지 않아요.
  if (getSession()?.accessToken !== sent.accessToken) return null
  setSession(login)
  return getSession()
}
/** 401을 받은 뒤 토큰을 갱신해요. 동시에 불러도 한 번만 갱신해요. 로그인이 끝났으면 null이고, 네트워크 오류면 토큰을 남기고 던져요. */
export function renewSession(sent: Session): Promise<Session | null> {
  if (renewing) return renewing
  const run = async () => {
    try {
      // 여러 탭이 같은 갱신 토큰을 함께 쓰지 않게 차례로 해요.
      return navigator.locks ? await navigator.locks.request('formmate.refresh', () => refresh(sent)) : await refresh(sent)
    } finally { renewing = undefined }
  }
  return renewing = run()
}

type Init = RequestInit & { messages?: Record<string, string> }
export async function request<T>(path: string, { messages: overrides, ...init }: Init = {}): Promise<T> {
  const open = path.startsWith('/auth/') || path === '/admin/auth/login'
  const attempt = (session: Session | null) => {
    const headers = new Headers(init.headers)
    if (typeof init.body === 'string') headers.set('Content-Type', 'application/json')
    if (session) headers.set('Authorization', `Bearer ${session.accessToken}`)
    return send(apiUrl(path), { ...init, headers })
  }
  const sent = open ? null : getSession()
  let response = await attempt(sent)
  // 탈퇴할 때 비밀번호를 틀린 401은 로그인이 끝난 게 아니에요. 다시 보내면 실패를 두 번 세요.
  const wrongPassword = response.status === 401 && (await response.clone().json().catch(() => ({}))).code === 'INVALID_CREDENTIALS'
  if (response.status === 401 && sent && !wrongPassword) {
    const renewed = await renewSession(sent)
    if (renewed) {
      init.signal?.throwIfAborted()
      response = await attempt(renewed)
      if (response.status === 401) expireSession(renewed)
    }
  }
  if (response.status === 204) return undefined as T
  if (response.ok) return response.json()
  throw await failure(response, overrides)
}
export const json = (method: 'POST' | 'PUT', body: unknown): RequestInit => ({ method, body: JSON.stringify(body) })
/** 목록을 nextCursor가 없을 때까지 불러온다. */
export async function allPages<T>(path: string, query: Record<string, string> = {}): Promise<T[]> {
  const items: T[] = []
  let cursor: string | null = null
  do {
    const search = new URLSearchParams({ size: '50', ...query, ...(cursor ? { cursor } : {}) })
    const page: Page<T> = await request(`${path}?${search}`)
    items.push(...page.items)
    cursor = page.nextCursor
  } while (cursor)
  return items
}

/* 응답 형식. 이름은 docs/api와 같다. */
export type Page<T> = { items: T[]; nextCursor: string | null }
export type Role = 'MEMBER' | 'TRAINER'
export type WarningDto = { reason: string; warnedAt: string }
export type UserDto = { id: number; email: string; name: string; role: Role | 'ADMIN'; hasPassword: boolean; lastWarning: WarningDto | null }
export type LoginDto = { accessToken: string; expiresAt: string; refreshToken: string; refreshExpiresAt: string; user: UserDto }
export type TrainerDto = { id: number; name: string; photoUrl: string | null; bio: string | null; certification: string | null; specialties: Exercise[]; callStatus: CallStatusOfCoach; callPrice: number | null; callMinutes: number; feedbackPrice: number | null; feedbackAnswerLimit: number }
export type MyTrainerDto = TrainerDto & { available: boolean; approvalStatus: 'PENDING' | 'APPROVED' | 'REJECTED'; rejectionReason: string | null; applicationCode: string }
export type TrainerSummary = { id: number; name: string; photoUrl: string | null }
export type MemberSummary = { id: number; name: string }
export type AnalysisRef = { id: number; exercise: Exercise; overallLevel: Level }

// 리뷰를 지원하지 않는 서버의 응답에는 review가 없다(docs/api/07-review.md).
export type ReviewDto = { rating: number; text: string | null; createdAt: string; updatedAt: string }
export const toReview = (review: ReviewDto | null | undefined) => review && { rating: review.rating, text: review.text ?? '' }
export const saveReview = <T>(path: string, { rating, text }: { rating: number; text: string }) =>
  request<T>(`${path}/review`, { ...json('PUT', { rating, text: text || null }), messages: { ANSWER_REQUIRED: '답변을 받은 대화에만 리뷰를 남길 수 있어요.' } })

/** 요청에 묶거나 쓴 크레딧. 무료였으면 null이다(docs/api/11-credit.md). */
export type PaymentDto = { credits: number; status: 'HELD' | 'DONE' | 'REFUNDED' }
type Person = { id: number; name: string }
export type CreditEntryDto = { id: number; kind: 'CHARGE' | 'CALL' | 'CHAT'; status: PaymentDto['status']; credits: number; trainer: Person | null; threadId: number | null; callRequestId: number | null; createdAt: string }
export type EarningEntryDto = { id: number; kind: 'CALL' | 'CHAT'; status: 'HELD' | 'DONE'; credits: number; member: Person | null; occurredAt: string }

export type ThreadStatusDto = 'REQUESTED' | 'WAITING_ANSWER' | 'ANSWERED' | 'CLOSED' | 'DECLINED' | 'CANCELED' | 'EXPIRED'
export type ThreadDto = { id: number; trainer: TrainerSummary; member: MemberSummary; status: ThreadStatusDto; answerLimit: number; answersUsed: number; closeRequestedAt: string | null; closeReason: 'LIMIT_REACHED' | 'MEMBER_AGREED' | 'MEMBER_ENDED' | 'ADMIN_ENDED' | null; lastMessage: { senderRole: Role; text: string | null } | null; lastMessageAt: string; createdAt: string; review?: ReviewDto | null; payment: PaymentDto | null }
export type VideoDto = { id: number; fileName: string; durationMs: number; url: string; urlExpiresAt: string }
export type MessageDto = { id: number; senderRole: Role; text: string | null; video: VideoDto | null; analysis: AnalysisRef | null; target: { videoId: number; timeMs: number } | null; createdAt: string }
export type SentMessageDto = { message: MessageDto; thread: ThreadDto }
export type UploadedVideoDto = { id: number; fileName: string; durationMs: number; sizeBytes: number }

export type CallRequestStatus = 'WAITING' | 'TRAINER_READY' | 'ACCEPTED' | 'DECLINED' | 'CANCELED' | 'TIMED_OUT' | 'EXPIRED'
export type CallRequestDto = { id: number; mode: 'AUTO' | 'DIRECT'; status: CallRequestStatus; trainer: TrainerSummary | null; exercise: Exercise | null; message: string | null; analysis: AnalysisRef | null; callId: number | null; requestedAt: string; expiresAt: string; readyExpiresAt: string | null; payment: PaymentDto | null }
export type RequestKind = 'AUTO_CALL' | 'DIRECT_CALL' | 'FEEDBACK'
export type RequestItemDto = { kind: RequestKind; id: number; member: MemberSummary; status: 'NEW' | 'READY' | 'ACCEPTED' | 'DECLINED'; text: string | null; analysis: AnalysisRef | null; video: { id: number; fileName: string } | null; answerLimit: number | null; callId: number | null; requestedAt: string; expiresAt: string | null }
export type CallDto = { id: number; status: 'CONNECTING' | 'IN_PROGRESS' | 'ENDED' | 'FAILED'; trainer: TrainerSummary; member: MemberSummary; analysisId: number | null; createdAt: string; connectedAt: string | null; endedAt: string | null; durationSeconds: number; endReason: 'MEMBER_ENDED' | 'TRAINER_ENDED' | 'CONNECT_TIMEOUT' | 'PEER_LEFT' | null; review?: ReviewDto | null }
export type IceServersDto = { iceServers: { urls: string[]; username: string | null; credential: string | null }[]; expiresAt: string }
