// 서버 요청의 한 곳. 서버 주소는 VITE_API_BASE_URL로 바꿔요. 없으면 개발 중에는 내 컴퓨터의 서버, 배포한 화면은 같은 주소의 /api/v1을 써요.
import type { CallStatusOfCoach } from '../model'
import type { Exercise, Level } from '../imbalance'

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
}
export const errorOf = (code: string, status?: number, overrides?: Record<string, string>) =>
  new ApiError(code, overrides?.[code] ?? messages[code] ?? '서버에서 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.', status)

const SESSION_KEY = 'formmate.session'
export const getToken = (): string | null => sessionStorage.getItem(SESSION_KEY)
export function setToken(token: string | null) {
  if (token) sessionStorage.setItem(SESSION_KEY, token)
  else sessionStorage.removeItem(SESSION_KEY)
}
const listeners = new Set<() => void>()
/** 로그인이 끝났을 때(401, WebSocket 4401) 부를 함수를 등록한다. 해제 함수를 돌려준다. */
export function onSessionExpired(listener: () => void) { listeners.add(listener); return () => { listeners.delete(listener) } }
/** 토큰을 지우고 로그아웃시킨다. 보낼 때의 토큰을 넘기면, 그 사이 다른 계정으로 로그인한 경우에는 아무것도 하지 않는다. */
export function expireSession(sentWith: string | null = getToken()) {
  if (!sentWith || sentWith !== getToken()) return
  setToken(null)
  listeners.forEach(listener => listener())
}

export const apiUrl = (path: string) => `${baseUrl}${path}`
type Init = RequestInit & { messages?: Record<string, string> }
export async function request<T>(path: string, { messages: overrides, ...init }: Init = {}): Promise<T> {
  const login = path === '/auth/login', token = login ? null : getToken()
  const headers = new Headers(init.headers)
  if (typeof init.body === 'string') headers.set('Content-Type', 'application/json')
  if (token) headers.set('Authorization', `Bearer ${token}`)
  let response: Response
  try {
    response = await fetch(apiUrl(path), { ...init, headers })
  } catch (error) {
    if (init.signal?.aborted) throw error
    throw new ApiError('NETWORK', '서버에 연결하지 못했어요. 인터넷을 확인하고 다시 시도해 주세요.')
  }
  if (response.status === 204) return undefined as T
  if (response.ok) return response.json()
  const code = await response.json().then(body => String(body.code), () => 'INTERNAL_ERROR')
  if (response.status === 401 && !login) expireSession(token)
  throw errorOf(code, response.status, overrides)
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
export type UserDto = { id: number; email: string; name: string; role: Role }
export type LoginDto = { accessToken: string; expiresAt: string; user: UserDto }
export type TrainerDto = { id: number; name: string; photoUrl: string | null; bio: string | null; certification: string | null; specialties: Exercise[]; callStatus: CallStatusOfCoach; callPrice: number | null; callMinutes: number; feedbackPrice: number | null; feedbackAnswerLimit: number }
export type MyTrainerDto = TrainerDto & { available: boolean }
export type TrainerSummary = { id: number; name: string; photoUrl: string | null }
export type MemberSummary = { id: number; name: string }
export type AnalysisRef = { id: number; exercise: Exercise; overallLevel: Level }

// 리뷰를 지원하지 않는 서버의 응답에는 review가 없다(docs/api/07-review.md).
export type ReviewDto = { rating: number; text: string | null; createdAt: string; updatedAt: string }
export const toReview = (review: ReviewDto | null | undefined) => review && { rating: review.rating, text: review.text ?? '' }
export const saveReview = <T>(path: string, { rating, text }: { rating: number; text: string }) =>
  request<T>(`${path}/review`, { ...json('PUT', { rating, text: text || null }), messages: { ANSWER_REQUIRED: '답변을 받은 대화에만 리뷰를 남길 수 있어요.' } })

export type ThreadStatusDto = 'REQUESTED' | 'WAITING_ANSWER' | 'ANSWERED' | 'CLOSED' | 'DECLINED' | 'CANCELED'
export type ThreadDto = { id: number; trainer: TrainerSummary; member: MemberSummary; status: ThreadStatusDto; answerLimit: number; answersUsed: number; closeRequestedAt: string | null; closeReason: 'LIMIT_REACHED' | 'MEMBER_AGREED' | 'MEMBER_ENDED' | null; lastMessage: { senderRole: Role; text: string | null } | null; lastMessageAt: string; createdAt: string; review?: ReviewDto | null }
export type VideoDto = { id: number; fileName: string; durationMs: number; url: string; urlExpiresAt: string }
export type MessageDto = { id: number; senderRole: Role; text: string | null; video: VideoDto | null; analysis: AnalysisRef | null; target: { videoId: number; timeMs: number } | null; createdAt: string }
export type SentMessageDto = { message: MessageDto; thread: ThreadDto }
export type UploadedVideoDto = { id: number; fileName: string; durationMs: number; sizeBytes: number }

export type CallRequestStatus = 'WAITING' | 'TRAINER_READY' | 'ACCEPTED' | 'DECLINED' | 'CANCELED' | 'TIMED_OUT' | 'EXPIRED'
export type CallRequestDto = { id: number; mode: 'AUTO' | 'DIRECT'; status: CallRequestStatus; trainer: TrainerSummary | null; exercise: Exercise | null; message: string | null; analysis: AnalysisRef | null; callId: number | null; requestedAt: string; expiresAt: string; readyExpiresAt: string | null }
export type RequestKind = 'AUTO_CALL' | 'DIRECT_CALL' | 'FEEDBACK'
export type RequestItemDto = { kind: RequestKind; id: number; member: MemberSummary; status: 'NEW' | 'READY' | 'ACCEPTED' | 'DECLINED'; text: string | null; analysis: AnalysisRef | null; video: { id: number; fileName: string } | null; answerLimit: number | null; callId: number | null; requestedAt: string; expiresAt: string | null }
export type CallDto = { id: number; status: 'CONNECTING' | 'IN_PROGRESS' | 'ENDED' | 'FAILED'; trainer: TrainerSummary; member: MemberSummary; analysisId: number | null; createdAt: string; connectedAt: string | null; endedAt: string | null; durationSeconds: number; endReason: 'MEMBER_ENDED' | 'TRAINER_ENDED' | 'CONNECT_TIMEOUT' | 'PEER_LEFT' | null; review?: ReviewDto | null }
export type IceServersDto = { iceServers: { urls: string[]; username: string | null; credential: string | null }[]; expiresAt: string }
