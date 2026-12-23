// 영상 업로드, 대화, 메시지(F4). docs/api/03-feedback-chat.md
// 초안(DRAFT)만 화면에 있고, 나머지는 서버 응답과 WebSocket 이벤트가 준 상태를 그대로 보여줘요.
import { useEffect, useRef, useState } from 'react'
import { allPages, ApiError, apiUrl, errorOf, getSession, json, renewSession, request, saveReview, toReview } from './api'
import type { MessageDto, Role, SentMessageDto, ThreadDto, UploadedVideoDto, VideoDto } from './api'
import { useAccountState } from './account'
import { realtime } from './realtime'
import { rememberTrainer } from './trainers'
import { coaches, creditCost, ended } from '../model'
import type { Clip, Message, Report, Thread, TrainerRequest } from '../model'
import { errorText } from '../use-action'
import type { ChatStore, MessageDraft, SendOptions } from '../store'

export type Account = { userId?: number; role?: Role }
export type ChatPart = ChatStore & {
  /** 요청함의 피드백 요청에 보여줄 메시지. 불러오기 전에는 undefined예요. */
  messagesOf(threadId: number): Message[] | undefined
  answerFeedback(request: TrainerRequest, accept: boolean): Promise<void>
}

type Log = { items: MessageDto[]; loaded: boolean; loading: boolean; error: string }
type State = { threads: Record<number, ThreadDto>; logs: Record<number, Log>; drafts: Thread[]; listError: string; actionError: string }
const initial: State = { threads: {}, logs: {}, drafts: [], listError: '', actionError: '' }
const emptyLog: Log = { items: [], loaded: false, loading: false, error: '' }

const isEnded = (t: ThreadDto) => t.status === 'CLOSED' || t.status === 'DECLINED' || t.status === 'CANCELED' || t.status === 'EXPIRED'
/** 늦게 온 응답이 더 새 상태를 덮어쓰지 않게 해요. 상태는 뒤로 가지 않아요. */
function newer(previous: ThreadDto | undefined, next: ThreadDto) {
  if (!previous) return next
  const back = (isEnded(previous) && !isEnded(next)) || (next.status === 'REQUESTED' && previous.status !== 'REQUESTED') ||
    next.answersUsed < previous.answersUsed || Date.parse(next.lastMessageAt) < Date.parse(previous.lastMessageAt) ||
    (!!previous.review && (!next.review || Date.parse(next.review.updatedAt) < Date.parse(previous.review.updatedAt)))
  return back ? previous : next
}
/** id로 합쳐요. 서명 주소는 다시 받을 때마다 바뀌므로, 만료돼 새로 받는 영상(renew)이 아니면 처음 주소를 그대로 둬요. */
function mergeMessages(previous: MessageDto[], next: MessageDto[], renew?: number) {
  const byId = new Map(previous.map(m => [m.id, m]))
  for (const message of next) {
    const video = byId.get(message.id)?.video
    byId.set(message.id, video && video.id !== renew ? { ...message, video } : message)
  }
  return [...byId.values()].sort((a, b) => a.id - b.id)
}

const toClip = (video: VideoDto): Clip => ({ name: video.fileName, url: video.url, duration: video.durationMs / 1000, videoId: video.id })
function toMessages(items: MessageDto[]): Message[] {
  const clips = new Map(items.flatMap(m => m.video ? [[m.video.id, toClip(m.video)] as const] : []))
  return items.map(m => ({
    id: m.id, senderRole: m.senderRole, text: m.text ?? '', clip: m.video ? clips.get(m.video.id) : undefined,
    analysis: m.analysis ?? undefined,
    target: m.target ? { clip: clips.get(m.target.videoId) ?? { name: '첨부 영상', videoId: m.target.videoId }, timeMs: m.target.timeMs } : undefined,
  }))
}
function toThread(dto: ThreadDto, log: Log | undefined): Thread {
  return {
    id: dto.id, coach: dto.trainer.id, member: dto.member.name, memberId: dto.member.id, lastMessageAt: dto.lastMessageAt, status: dto.status,
    closeRequestedAt: dto.closeRequestedAt ?? undefined, closeReason: dto.closeReason ?? undefined,
    answerLimit: dto.answerLimit, answersUsed: dto.answersUsed, review: toReview(dto.review), cost: dto.payment?.credits,
    preview: dto.lastMessage ? { senderRole: dto.lastMessage.senderRole, text: dto.lastMessage.text ?? '' } : undefined,
    messages: log ? toMessages(log.items) : [], messagesLoading: log?.loading, messagesError: log?.error || undefined,
  }
}
function draftOf(coach: number): Thread {
  return { id: -Date.now(), coach, lastMessageAt: new Date().toISOString(), status: 'DRAFT', answerLimit: coaches[coach].feedbackAnswerLimit, messages: [] }
}

/** 진행률과 취소가 필요해서 영상만 XMLHttpRequest로 올려요. */
function uploadVideo(clip: Clip & { file: File }, options: SendOptions, retried = false): Promise<number> {
  const { signal, onProgress } = options
  return new Promise<number>((resolve, reject) => {
    const aborted = () => new DOMException('업로드를 취소했어요.', 'AbortError')
    if (signal?.aborted) return reject(aborted())
    const session = getSession(), xhr = new XMLHttpRequest(), form = new FormData()
    form.append('file', clip.file)
    form.append('durationMs', String(Math.min(30000, Math.max(1, Math.round((clip.duration ?? 0) * 1000)))))
    xhr.open('POST', apiUrl('/videos'))
    if (session) xhr.setRequestHeader('Authorization', `Bearer ${session.accessToken}`)
    xhr.responseType = 'json'
    xhr.upload.onprogress = event => { if (event.lengthComputable) onProgress?.(event.loaded / event.total * 100) }
    const cancel = () => xhr.abort()
    signal?.addEventListener('abort', cancel)
    xhr.onloadend = () => signal?.removeEventListener('abort', cancel)
    xhr.onabort = () => reject(aborted())
    xhr.onerror = () => reject(new ApiError('NETWORK', '영상을 올리지 못했어요. 인터넷을 확인하고 다시 시도해 주세요.'))
    xhr.onload = () => {
      if (xhr.status === 201) return resolve((xhr.response as UploadedVideoDto).id)
      const failed = errorOf(xhr.status === 413 ? 'FILE_TOO_LARGE' : String(xhr.response?.code), xhr.status)
      if (xhr.status !== 401 || !session || retried) return reject(failed)
      renewSession(session).then(renewed => renewed ? resolve(uploadVideo(clip, options, true)) : reject(failed), reject)
    }
    xhr.send(form)
  })
}

export function useChat({ userId, role }: Account): ChatPart {
  const [state, setState] = useAccountState<State>(userId, initial)
  const latest = useRef(state)
  latest.current = state
  const uploaded = useRef(new WeakMap<File, number>())
  const messageIds = useRef(new Map<string, string>())
  const loading = useRef(new Map<string, Promise<void>>())
  const renewed = useRef(new Map<number, number>())
  const listing = useRef<Promise<ThreadDto[]>>(undefined)

  function putThreads(items: ThreadDto[]) {
    items.forEach(t => rememberTrainer(t.trainer))
    setState(s => ({ ...s, threads: items.reduce((all, t) => ({ ...all, [t.id]: newer(all[t.id], t) }), s.threads) }))
  }
  const putLog = (id: number, change: (log: Log) => Log) => setState(s => ({ ...s, logs: { ...s.logs, [id]: change(s.logs[id] ?? emptyLog) } }))
  const setActionError = (actionError: string) => setState(s => s.actionError === actionError ? s : { ...s, actionError })

  function refresh() {
    const found = allPages<ThreadDto>('/feedback-threads')
    listing.current = found
    found.then(
      items => { putThreads(items); setState(s => ({ ...s, listError: '' })) },
      error => setState(s => ({ ...s, listError: errorText(error) })))
    return found
  }
  async function refreshThread(id: number) {
    const found = await request<ThreadDto>(`/feedback-threads/${id}`)
    putThreads([found])
    return found
  }
  function fetchMessages(id: number, renew?: number) {
    const key = `${userId}:${id}:${renew ?? ''}`
    let running = loading.current.get(key)
    if (running) return running
    putLog(id, log => ({ ...log, loading: true, error: '' }))
    running = allPages<MessageDto>(`/feedback-threads/${id}/messages`).then(
      items => putLog(id, log => ({ items: mergeMessages(log.items, items, renew), loaded: true, loading: false, error: '' })),
      error => {
        putLog(id, log => ({ ...log, loading: false, error: errorText(error) }))
        // 요청함은 대화별 오류 자리가 없어서 화면 위에 알려요.
        const thread = latest.current.threads[id]
        if (role === 'TRAINER' && (!thread || thread.status === 'REQUESTED')) setActionError(errorText(error))
      },
    ).finally(() => loading.current.delete(key))
    loading.current.set(key, running)
    return running
  }

  useEffect(() => {
    if (userId === undefined) return
    void refresh().catch(() => {})
    const off = [
      realtime.on<ThreadDto>('THREAD_UPDATED', thread => putThreads([thread])),
      realtime.on<{ threadId: number; message: MessageDto }>('MESSAGE_CREATED', ({ threadId, message }) =>
        // 아직 열지 않은 대화는 THREAD_UPDATED의 미리보기만 있으면 돼요.
        setState(s => s.logs[threadId] ? { ...s, logs: { ...s.logs, [threadId]: { ...s.logs[threadId], items: mergeMessages(s.logs[threadId].items, [message]) } } } : s)),
      realtime.onReady(() => {
        void refresh().catch(() => {})
        for (const id of Object.keys(latest.current.logs)) void fetchMessages(Number(id))
      }),
    ]
    realtime.start()
    return () => { off.forEach(stop => stop()); realtime.stop() }
  }, [userId])

  /** 409면 대화를 다시 불러와요. 끝난 대화가 되어 입력칸이 사라지면 이유를 화면 위에 보여줘요. */
  async function act<T>(threadId: number, action: () => Promise<T>) {
    setActionError('')
    try { return await action() }
    catch (error) {
      if (error instanceof ApiError && error.status === 409) {
        const found = await refreshThread(threadId).catch(() => undefined)
        if (found && isEnded(found)) setActionError(error.message)
        void fetchMessages(threadId)
      }
      throw error
    }
  }
  const post = (thread: Thread, path: string) => act(thread.id, async () => {
    putThreads([await request<ThreadDto>(`/feedback-threads/${thread.id}/${path}`, { method: 'POST' })])
  })

  /** 보낼 내용마다 clientMessageId 하나. 같은 내용을 다시 보내면 같은 값이에요. */
  async function deliver(path: string, content: object, signal?: AbortSignal) {
    const key = JSON.stringify([userId, path, content])
    const clientMessageId = messageIds.current.get(key) ?? crypto.randomUUID()
    messageIds.current.set(key, clientMessageId)
    signal?.throwIfAborted()
    const sent = await request<SentMessageDto>(path, json('POST', { ...content, clientMessageId }))
    // 취소를 누른 뒤에 도착하면 화면에 글이 남으므로, 다시 눌러도 두 번 보내지 않게 값을 남겨요.
    if (!signal?.aborted) messageIds.current.delete(key)
    putThreads([sent.thread])
    putLog(sent.thread.id, log => ({ ...log, items: mergeMessages(log.items, [sent.message]) }))
    return sent.thread.id
  }

  async function sendMessage(thread: Thread, { text, clip, result }: MessageDraft, options: SendOptions = {}) {
    setActionError('')
    let videoId = clip?.videoId
    const file = clip?.file
    if (videoId === undefined && clip && file) {
      videoId = uploaded.current.get(file)
      if (videoId === undefined) {
        videoId = await uploadVideo({ ...clip, file }, options)
        uploaded.current.set(file, videoId)
      }
    }
    const content = { text: text || undefined, videoId, analysisId: result?.id }
    try {
      if (thread.status !== 'DRAFT') return await act(thread.id, () => deliver(`/feedback-threads/${thread.id}/messages`, content, options.signal))
      const id = await deliver('/feedback-threads', { trainerId: thread.coach, ...content, credits: creditCost(coaches[thread.coach].feedbackPrice) }, options.signal)
      setState(s => ({ ...s, drafts: s.drafts.filter(d => d.id !== thread.id) }))
      return id
    } catch (error) {
      if (!(error instanceof ApiError)) throw error
      // 올려 둔 영상이 서버에서 지워졌을 수 있어서 다음에는 다시 올려요.
      if (error.code === 'INVALID_INPUT' && file) uploaded.current.delete(file)
      if (error.code === 'THREAD_ALREADY_OPEN') {
        const open = (await refresh().catch(() => [])).find(t => t.trainer.id === thread.coach && !isEnded(t))
        if (open) {
          error.threadId = open.id
          setState(s => ({ ...s, drafts: s.drafts.filter(d => d.id !== thread.id) }))
        }
      }
      throw error
    }
  }

  async function openChat(coach: number, result?: Report): Promise<number> {
    setActionError('')
    // 목록을 아직 불러오는 중이면 기다려야 진행 중인 대화를 놓치지 않아요.
    const items = await (listing.current ?? refresh()).catch(() => refresh())
    const open = Object.values(latest.current.threads).find(t => t.trainer.id === coach && !isEnded(t))
      ?? items.find(t => t.trainer.id === coach && !isEnded(t) && !latest.current.threads[t.id])
    const draft = latest.current.drafts.find(d => d.coach === coach)
    if (result) {
      const text = '좌우 불균형 측정 결과를 확인해 주세요.'
      if (open) {
        const messages = await allPages<MessageDto>(`/feedback-threads/${open.id}/messages`)
        if (!messages.some(m => m.analysis?.id === result.id)) await sendMessage(toThread(open, undefined), { text, result })
        return open.id
      }
      try { return await sendMessage(draft ?? draftOf(coach), { text, result }) }
      catch (error) {
        if (error instanceof ApiError && error.threadId !== undefined) return openChat(coach, result)
        throw error
      }
    }
    if (open) return open.id
    const next = draft ?? draftOf(coach)
    // 쓰다 만 요청은 하나만 남겨요.
    setState(s => ({ ...s, drafts: [next] }))
    return next.id
  }

  const threads = Object.values(state.threads)
    .sort((a, b) => Date.parse(b.lastMessageAt) - Date.parse(a.lastMessageAt) || b.id - a.id)
    .map(t => toThread(t, state.logs[t.id]))
  return {
    myThreads: role === 'MEMBER' ? [...state.drafts.filter(d => !threads.some(t => t.coach === d.coach && !ended(t))), ...threads] : [],
    trainerThreads: role === 'TRAINER' ? threads : [],
    chatError: state.actionError || state.listError,
    openChat,
    discardDraft: thread => setState(s => ({ ...s, drafts: s.drafts.filter(d => d.id !== thread.id) })),
    sendMessage,
    sendAnswer: (thread, { text, target }) => act(thread.id, async () => {
      const videoId = target?.clip.videoId
      await deliver(`/feedback-threads/${thread.id}/messages`, {
        text,
        target: target && videoId !== undefined
          ? { videoId, timeMs: Math.max(0, Math.min(Math.round(target.timeMs), Math.round((target.clip.duration ?? 0) * 1000))) }
          : undefined,
      })
    }),
    cancelThread: thread => post(thread, 'cancel'),
    endThread: thread => post(thread, 'close'),
    proposeClose: thread => post(thread, 'close-request'),
    answerClose: (thread, agree) => post(thread, `close-request/${agree ? 'accept' : 'decline'}`),
    reviewThread: (thread, review) => act(thread.id, async () => { putThreads([await saveReview<ThreadDto>(`/feedback-threads/${thread.id}`, review)]) }),
    loadThread: id => { if (id > 0) { setActionError(''); void fetchMessages(id) } },
    reloadVideo: (threadId, videoId) => {
      const video = latest.current.logs[threadId]?.items.find(m => m.video?.id === videoId)?.video
      if (!video) return
      // 새로 받은 주소(1시간)가 만료되기 전의 실패는 주소 문제가 아니므로 되풀이하지 않아요.
      if (Date.now() - (renewed.current.get(videoId) ?? 0) < 55 * 60_000) return
      renewed.current.set(videoId, Date.now())
      void fetchMessages(threadId, videoId)
    },
    messagesOf: id => state.logs[id]?.loaded ? toMessages(state.logs[id].items) : undefined,
    answerFeedback: (item, accept) => act(item.id, async () => {
      putThreads([await request<ThreadDto>(`/feedback-threads/${item.id}/${accept ? 'accept' : 'decline'}`, { method: 'POST' })])
    }),
  }
}
