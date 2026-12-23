// 통화 요청, 매칭, 요청함, 통화, 지난 통화(docs/api/04-call-request.md, 05-call.md).
// 상태는 서버 응답과 WebSocket 이벤트가 준 것만 써요.
import { useEffect, useRef } from 'react'
import { getAnalysis } from '../analysis-api'
import type { Analysis, Exercise } from '../imbalance'
import { noText, openCall } from '../model'
import type { CallRequest, CallStatusOfCoach, Coaching, TrainerRequest } from '../model'
import type { CallStore } from '../store'
import { errorText } from '../use-action'
import { useAccountState } from './account'
import { ApiError, allPages, apiUrl, getToken, json, request, saveReview, toReview } from './api'
import type { CallDto, CallRequestDto, RequestItemDto, RequestKind } from './api'
import type { Account } from './chat'
import { realtime } from './realtime'
import { applyTrainerStatus, rememberTrainer } from './trainers'

export type CallsPart = Omit<CallStore, 'answerRequest'> & {
  /** 바로 통화와 통화 예약의 수락·거절 */
  answerCall(request: TrainerRequest, accept: boolean): Promise<void>
}

type State = {
  /** 회원의 통화 요청(자동 매칭 포함) */
  mine: CallRequestDto[]
  /** 트레이너 요청함 */
  items: RequestItemDto[]
  ended: CallDto[]
  call?: CallDto
  last?: Coaching
  ringing?: string
  hushed: number[]
  matching?: { id: number; sport: Exercise | ''; result?: Analysis; tried: number[] }
  error: string
}
const empty: State = { mine: [], items: [], ended: [], hushed: [], error: '' }

const over = (call: CallDto) => call.status === 'ENDED' || call.status === 'FAILED'
const itemKey = (item: { kind: RequestKind; id: number }) => `${item.kind}-${item.id}`
const requestKey = (dto: { id: number }) => `request-${dto.id}`
const failures: Record<NonNullable<CallDto['endReason']>, string> = {
  MEMBER_ENDED: '연결되기 전에 통화를 끝냈어요.',
  TRAINER_ENDED: '코치 쪽에서 연결하지 못하고 통화를 끝냈어요.',
  CONNECT_TIMEOUT: '30초 안에 연결되지 않았어요.',
  PEER_LEFT: '상대가 나가서 연결하지 못했어요.',
}
const newest = <T extends { requestedAt: string }>(list: T[]) => [...list].sort((a, b) => Date.parse(b.requestedAt) - Date.parse(a.requestedAt))
const addEnded = (list: CallDto[], call: CallDto) => call.status !== 'ENDED' ? list
  : [{ ...call, review: call.review ?? list.find(c => c.id === call.id)?.review ?? call.review }, ...list.filter(c => c.id !== call.id)].sort((a, b) => Date.parse(b.endedAt!) - Date.parse(a.endedAt!) || b.id - a.id)

export function useCalls({ userId, role }: Account): CallsPart {
  const [state, setState] = useAccountState<State>(userId, empty)
  const current = useRef(state)
  current.current = state
  const trainer = role === 'TRAINER'
  // 목록을 불러오는 동안 바뀐 항목을 늦은 응답이 덮어쓰지 않게 순서를 남겨요.
  const sequence = useRef(0), touched = useRef(new Map<string, number>())
  const mark = (key: string) => touched.current.set(key, ++sequence.current)
  const stale = (key: string, since?: number) => since !== undefined && (touched.current.get(key) ?? 0) > since
  // closed: 이 화면에서 닫은 통화. held: 화면이 실패 이유를 보여주는 동안 닫지 않는 통화.
  const requestIds = useRef(new Map<string, string>())
  const closed = useRef(new Set<number>()), finished = useRef(new Set<number>()), held = useRef(new Set<number>()), reasons = useRef(new Map<number, string>())

  const coaching = (call: CallDto): Coaching => ({
    id: call.id, coach: call.trainer.id, member: trainer ? call.member.name : undefined, memberId: call.member.id,
    duration: call.durationSeconds, endedAt: call.endedAt ?? new Date().toISOString(), review: toReview(call.review),
    failed: call.status === 'FAILED' ? reasons.current.get(call.id) ?? failures[call.endReason ?? 'CONNECT_TIMEOUT'] : undefined,
  })

  function applyCall(call: CallDto) {
    rememberTrainer(call.trainer)
    if (over(call)) {
      finished.current.add(call.id)
      setState(s => {
        const ended = addEnded(s.ended, call)
        if (s.call?.id === call.id) {
          return held.current.has(call.id) ? { ...s, ended, call } : { ...s, ended, call: undefined, last: coaching(call) }
        }
        return { ...s, ended, last: s.last?.id === call.id ? coaching(call) : s.last }
      })
      return
    }
    // 끝난 통화의 늦은 응답은 버려요.
    if (finished.current.has(call.id) || closed.current.has(call.id)) return
    setState(s => {
      if (s.call?.id === call.id) return { ...s, call }
      // 이미 연결됐던 통화는 다시 연결하지 않아요(ICE restart는 P1).
      return call.status === 'CONNECTING' ? { ...s, call, matching: undefined, ringing: undefined } : s
    })
  }
  async function fetchCall(id: number) { applyCall(await request<CallDto>(`/calls/${id}`)) }
  /** 요청에 붙은 통화를 아직 열지 않았으면 확인해요. 놓친 통화를 다시 여는 길이에요. */
  function probe(id: number | null) {
    if (id === null || closed.current.has(id) || finished.current.has(id) || current.current.call?.id === id) return
    fetchCall(id).catch(error => setState(s => ({ ...s, error: errorText(error) })))
  }

  function applyRequest(dto: CallRequestDto, since?: number) {
    if (stale(requestKey(dto), since)) return
    mark(requestKey(dto))
    if (dto.trainer) rememberTrainer(dto.trainer)
    setState(s => ({
      ...s,
      mine: newest([dto, ...s.mine.filter(r => r.id !== dto.id)]),
      hushed: dto.status === 'TRAINER_READY' ? s.hushed : s.hushed.filter(id => id !== dto.id),
      matching: s.matching?.id === dto.id && dto.trainer && !s.matching.tried.includes(dto.trainer.id)
        ? { ...s.matching, tried: [...s.matching.tried, dto.trainer.id] } : s.matching,
    }))
  }
  function applyItem(item: RequestItemDto, since?: number) {
    if (stale(itemKey(item), since)) return
    mark(itemKey(item))
    setState(s => ({ ...s, items: newest([item, ...s.items.filter(x => itemKey(x) !== itemKey(item))]) }))
  }

  function openMatching(dto: CallRequestDto, sport: Exercise | '', result?: Analysis) {
    if (dto.trainer) rememberTrainer(dto.trainer)
    setState(s => ({ ...s, matching: { id: dto.id, sport, result, tried: dto.trainer ? [dto.trainer.id] : [] } }))
    applyRequest(dto)
    if (!result && dto.analysis) {
      getAnalysis(dto.analysis.id).then(
        found => setState(s => s.matching?.id === dto.id ? { ...s, matching: { ...s.matching, result: found } } : s),
        () => {})
    }
  }
  const openAuto = (list: CallRequestDto[]) => list.find(r => r.mode === 'AUTO' && r.status === 'WAITING')

  async function reload() {
    if (userId === undefined) return
    const since = sequence.current
    const merge = <T>(previous: T[], fetched: T[], key: (item: T) => string) =>
      [...fetched.filter(item => !stale(key(item), since)), ...previous.filter(item => stale(key(item), since))]
    try {
      const [list, calls] = await Promise.all([
        allPages<CallRequestDto | RequestItemDto>(trainer ? '/trainers/me/requests' : '/call-requests'),
        allPages<CallDto>('/calls'),
      ])
      calls.forEach(call => { rememberTrainer(call.trainer); finished.current.add(call.id) })
      const mine = trainer ? [] : list as CallRequestDto[], items = trainer ? list as RequestItemDto[] : []
      mine.forEach(r => { if (r.trainer) rememberTrainer(r.trainer) })
      setState(s => ({
        ...s,
        mine: newest(merge(s.mine, mine, requestKey)),
        items: newest(merge(s.items, items, itemKey)),
        ended: calls.reduceRight(addEnded, s.ended),
        error: '',
      }))
      // 새로고침한 매칭 화면은 열려 있는 자동 요청으로 다시 채워요.
      const auto = openAuto(mine)
      if (auto && !stale(requestKey(auto), since) && window.location.hash === '#matching' && !current.current.matching) openMatching(auto, auto.exercise ?? '')
      const open = current.current.call
      if (open && !over(open)) await fetchCall(open.id)
      const latest = Math.max(0, ...[...mine, ...items].map(x => x.callId ?? 0))
      if (latest) probe(latest)
    } catch (error) {
      setState(s => ({ ...s, error: errorText(error) }))
    }
  }

  useEffect(() => {
    if (userId === undefined) return
    const offs = [
      realtime.onReady(() => void reload()),
      realtime.on<CallRequestDto>('CALL_REQUEST_UPDATED', dto => { applyRequest(dto); probe(dto.callId) }),
      realtime.on<RequestItemDto>('REQUEST_CREATED', item => {
        applyItem(item)
        setState(s => ({ ...s, ringing: itemKey(item) }))
      }),
      realtime.on<RequestItemDto>('REQUEST_UPDATED', item => { applyItem(item); probe(item.callId) }),
      realtime.on<{ kind: RequestKind; id: number }>('REQUEST_REMOVED', removed => {
        const key = itemKey(removed)
        mark(key)
        setState(s => ({ ...s, items: s.items.filter(x => itemKey(x) !== key), ringing: s.ringing === key ? undefined : s.ringing }))
      }),
      realtime.on<CallDto>('CALL_UPDATED', applyCall),
      realtime.on<{ trainerId: number; callStatus: CallStatusOfCoach }>('TRAINER_STATUS_CHANGED', e => applyTrainerStatus(e.trainerId, e.callStatus)),
    ]
    realtime.start()
    void reload()
    return () => { offs.forEach(off => off()); realtime.stop() }
    // 처리 함수는 계정이 같으면 같은 상태를 바꿔요.
  }, [userId, role])

  // 탭을 닫으면 통화를 끝내요. 못 보내면 서버의 30초 규칙으로 끝나요.
  const activeId = state.call && !over(state.call) ? state.call.id : undefined
  useEffect(() => {
    if (activeId === undefined) return
    const leave = () => {
      const token = getToken()
      if (token) void fetch(apiUrl(`/calls/${activeId}/end`), { method: 'POST', keepalive: true, headers: { Authorization: `Bearer ${token}` } }).catch(() => {})
    }
    window.addEventListener('pagehide', leave)
    return () => window.removeEventListener('pagehide', leave)
  }, [activeId])

  const sendEnd = (id: number) => request<CallDto>(`/calls/${id}/end`, { method: 'POST' })

  /** 409면 목록을 다시 불러와 지금 상태를 보여주고 이유를 던져요. */
  async function refreshing<T>(action: Promise<T>) {
    try { return await action }
    catch (error) {
      if (error instanceof ApiError && error.status === 409) await reload()
      throw error
    }
  }

  /** 보낼 내용마다 clientRequestId 하나. 응답을 못 받아 다시 보내도 크레딧이 두 번 빠지지 않아요. */
  async function createRequest(content: object) {
    const key = JSON.stringify([userId, content]), clientRequestId = requestIds.current.get(key) ?? crypto.randomUUID()
    requestIds.current.set(key, clientRequestId)
    const dto = await request<CallRequestDto>('/call-requests', json('POST', { ...content, clientRequestId }))
    requestIds.current.delete(key)
    return dto
  }

  async function leaveMatching() {
    const { matching, mine } = current.current
    if (!matching) return
    current.current = { ...current.current, matching: undefined }
    setState(s => ({ ...s, matching: undefined }))
    const found = mine.find(r => r.id === matching.id)
    if (found && !openCall(toRequest(found))) return
    try { applyRequest(await request<CallRequestDto>(`/call-requests/${matching.id}/cancel`, { method: 'POST' })) }
    catch (error) {
      if (!(error instanceof ApiError && error.code === 'INVALID_STATE')) throw error
      // 취소보다 수락이 먼저였으면, 화면을 떠난 것이므로 만들어진 통화를 끝내요.
      const dto = await request<CallRequestDto>(`/call-requests/${matching.id}`)
      if (dto.callId !== null) {
        closed.current.add(dto.callId)
        setState(s => s.call?.id === dto.callId ? { ...s, call: undefined } : s)
        applyCall(await sendEnd(dto.callId))
      }
      applyRequest(dto)
    }
  }

  function toRequest(dto: CallRequestDto): CallRequest {
    return {
      id: dto.id, mode: dto.mode, coach: dto.trainer?.id ?? -1, at: dto.requestedAt, text: dto.message ?? '', status: dto.status,
      expiresAt: Date.parse(dto.expiresAt), readyUntil: dto.readyExpiresAt ? Date.parse(dto.readyExpiresAt) : undefined,
      callId: dto.callId ?? undefined, hushed: state.hushed.includes(dto.id), cost: dto.payment?.credits,
    }
  }

  const match = state.matching, matched = match && state.mine.find(r => r.id === match.id)
  const requests = state.items.map((item): TrainerRequest => ({
    key: itemKey(item), kind: item.kind, id: item.id, member: item.member.name, memberId: item.member.id, requestedAt: item.requestedAt,
    text: item.text || noText[item.kind], analysis: item.analysis ?? undefined, status: item.status,
    answerLimit: item.answerLimit ?? undefined, expiresAt: item.expiresAt ? Date.parse(item.expiresAt) : undefined, callId: item.callId ?? undefined,
  }))
  const call = state.call, history = state.ended.map(coaching)

  return {
    myCalls: state.mine.filter(r => r.mode === 'DIRECT').map(toRequest),
    requests,
    busy: !!call || state.items.some(i => (i.kind === 'DIRECT_CALL' && i.status === 'READY') || (i.kind === 'AUTO_CALL' && i.status === 'NEW')),
    ringing: state.ringing,
    dismissAlarm: () => setState(s => ({ ...s, ringing: undefined })),
    matching: match && matched ? {
      sport: match.sport, result: match.result, coach: matched.trainer?.id, tried: match.tried,
      accepted: matched.status === 'ACCEPTED', over: !openCall(toRequest(matched)) && matched.status !== 'ACCEPTED',
      until: Date.parse(matched.expiresAt), untilLabel: '최대 대기 시간',
    } : undefined,
    call: call && {
      id: call.id, coach: call.trainer.id, member: trainer ? call.member.name : undefined,
      analysisId: call.analysisId ?? undefined, connectedAt: call.connectedAt ?? undefined,
    },
    lastCall: state.last,
    history: trainer ? [] : history,
    trainerHistory: trainer ? history : [],
    callsError: state.error,

    async submitCall({ coach, sport, text, result, credits }) {
      const body = { analysisId: result?.id ?? null, message: text || null, credits }
      const since = sequence.current
      if (coach !== undefined) {
        const dto = await refreshing(createRequest({ mode: 'DIRECT', trainerId: coach, ...body }))
        applyRequest(dto, since)
        return
      }
      try {
        const dto = await createRequest({ mode: 'AUTO', exercise: sport || null, ...body })
        openMatching(dto, sport, result)
        probe(dto.callId)
      } catch (error) {
        if (!(error instanceof ApiError && error.code === 'REQUEST_ALREADY_OPEN')) throw error
        const auto = openAuto(await allPages<CallRequestDto>('/call-requests', { status: 'WAITING' }))
        if (!auto) throw error
        openMatching(auto, auto.exercise ?? '')
      }
    },
    async cancelCall({ id }) {
      const since = sequence.current
      applyRequest(await refreshing(request<CallRequestDto>(`/call-requests/${id}/cancel`, { method: 'POST' })), since)
    },
    async startCall({ id }) {
      const since = sequence.current
      const dto = await refreshing(request<CallRequestDto>(`/call-requests/${id}/accept`, { method: 'POST' }))
      applyRequest(dto, since)
      if (dto.callId !== null) await fetchCall(dto.callId)
    },
    snoozeCall: ({ id }) => setState(s => ({ ...s, hushed: [...s.hushed, id] })),
    leaveMatching,
    async endCall() {
      const open = current.current.call
      if (!open) return
      const wasOver = over(open)
      closed.current.add(open.id)
      held.current.delete(open.id)
      current.current = { ...current.current, call: undefined }
      // 요약 화면으로 바로 넘어가고, 응답이 오면 시간을 서버 값으로 바꿔요.
      const connected = open.connectedAt ? Date.parse(open.connectedAt) : undefined
      const guess: CallDto = wasOver ? open : {
        ...open, status: connected ? 'ENDED' : 'FAILED', endReason: trainer ? 'TRAINER_ENDED' : 'MEMBER_ENDED',
        durationSeconds: connected ? Math.max(0, Math.floor((Date.now() - connected) / 1000)) : 0,
      }
      setState(s => ({ ...s, call: undefined, last: coaching(guess) }))
      if (!wasOver) applyCall(await sendEnd(open.id))
    },
    async reviewCall({ id }, review) { applyCall(await saveReview<CallDto>(`/calls/${id}`, review)) },
    failCall(id, reason) {
      if (reason) reasons.current.set(id, reason)
      if (held.current.has(id) || closed.current.has(id)) return
      held.current.add(id)
      // 못 보내도 서버의 30초 규칙으로 끝나요.
      sendEnd(id).then(applyCall, error => setState(s => ({ ...s, error: errorText(error) })))
    },
    async answerCall({ kind, id }, accept) {
      const path = kind === 'AUTO_CALL' ? `/call-assignments/${id}/${accept ? 'accept' : 'decline'}`
        : `/call-requests/${id}/${accept ? 'ready' : 'decline'}`
      const since = sequence.current
      const item = await refreshing(request<RequestItemDto>(path, { method: 'POST' }))
      applyItem(item, since)
      if (item.callId !== null) await fetchCall(item.callId)
    },
  }
}
