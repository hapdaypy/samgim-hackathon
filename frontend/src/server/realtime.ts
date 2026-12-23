// 서버와의 WebSocket 연결 하나(docs/api/04-call-request.md의 WebSocket).
// 끊긴 동안의 이벤트는 다시 오지 않으므로 onReady에서 목록을 새로 불러와야 한다.

export type Realtime = {
  start(getToken: () => string | null): void
  stop(): void
  on<T>(type: string, handler: (data: T) => void): () => void
  onReady(handler: () => void): () => void
  onUnauthorized(handler: () => void): () => void
  send(type: string, data: unknown): boolean
}

const UNAUTHORIZED = 4401
const delays = [1000, 2000, 4000, 8000, 15000]

type Handler = (data: any) => void

let getToken: (() => string | null) | undefined
let socket: WebSocket | undefined
let ready = false
let attempt = 0
let timer: ReturnType<typeof setTimeout> | undefined

const handlers = new Map<string, Set<Handler>>()
const readyHandlers = new Set<Handler>()
const unauthorizedHandlers = new Set<Handler>()

function subscribe(set: Set<Handler>, handler: Handler) {
  // 같은 함수를 두 번 등록해도 따로 해제할 수 있게 감싼다.
  const entry: Handler = data => handler(data)
  set.add(entry)
  return () => { set.delete(entry) }
}

function emit(set: Set<Handler> | undefined, data?: unknown) {
  for (const handler of [...(set ?? [])]) {
    try {
      handler(data)
    } catch (error) {
      console.error(error)
    }
  }
}

function address() {
  const url = new URL(`${String(import.meta.env.VITE_API_BASE_URL).replace(/\/+$/, '')}/ws`, window.location.href)
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:'
  return url.href
}

function retry() {
  const delay = delays[Math.min(attempt++, delays.length - 1)]
  timer = setTimeout(connect, delay * (.8 + Math.random() * .4))
}

function connect() {
  clearTimeout(timer)
  timer = undefined
  const token = getToken?.()
  if (!token) return retry()
  const current = new WebSocket(address())
  socket = current
  current.onopen = () => current.send(JSON.stringify({ type: 'AUTH', data: { accessToken: token } }))
  current.onmessage = event => {
    let message: { type?: unknown; data?: unknown }
    try {
      message = JSON.parse(event.data)
    } catch {
      return
    }
    if (typeof message?.type !== 'string') return
    if (message.type === 'READY') {
      ready = true
      attempt = 0
      emit(readyHandlers)
    } else {
      emit(handlers.get(message.type), message.data)
    }
  }
  current.onclose = event => {
    socket = undefined
    ready = false
    if (event.code === UNAUTHORIZED) {
      stop()
      emit(unauthorizedHandlers)
    } else {
      retry()
    }
  }
}

/** 기다리는 중이면 바로 다시 연결한다. */
function reconnectNow() {
  if (getToken && !socket && document.visibilityState === 'visible') connect()
}

function start(token: () => string | null) {
  const started = getToken !== undefined
  getToken = token
  if (started) return
  window.addEventListener('online', reconnectNow)
  document.addEventListener('visibilitychange', reconnectNow)
  connect()
}

function stop() {
  getToken = undefined
  ready = false
  attempt = 0
  clearTimeout(timer)
  timer = undefined
  window.removeEventListener('online', reconnectNow)
  document.removeEventListener('visibilitychange', reconnectNow)
  if (socket) {
    socket.onopen = socket.onmessage = socket.onclose = null
    socket.close()
    socket = undefined
  }
}

export const realtime: Realtime = {
  start,
  stop,
  on(type, handler) {
    let set = handlers.get(type)
    if (!set) handlers.set(type, set = new Set())
    return subscribe(set, handler)
  },
  onReady: handler => subscribe(readyHandlers, handler),
  onUnauthorized: handler => subscribe(unauthorizedHandlers, handler),
  send(type, data) {
    if (!ready || socket?.readyState !== WebSocket.OPEN) return false
    socket.send(JSON.stringify({ type, data }))
    return true
  },
}
