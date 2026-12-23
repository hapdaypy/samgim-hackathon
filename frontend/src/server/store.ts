import { useCalls } from './calls'
import { ApiError } from './api'
import { useChat } from './chat'
import { useCredit } from './credit'
import { useProfile } from './profile'
import { useReports } from './reports'
import { useSession } from './session'
import { loadTrainer, useTrainers } from './trainers'
import type { Store } from '../store'

export function useServerStore(): Store {
  const { role, ...session } = useSession()
  const account = { userId: session.userId, role }
  const reports = useReports(session.userId, role)
  const trainers = useTrainers(session.userId)
  const profile = useProfile(session.userId, role)
  const { messagesOf, answerFeedback, ...chat } = useChat(account)
  const { answerCall, requests, ...calls } = useCalls(account)
  const { reloadCredit, ...credit } = useCredit(account)
  /** 가격이나 잔액이 화면과 달라 거절되면 새 값을 불러온 뒤 이유를 던져요. */
  async function paying<T>(coach: number | undefined, action: Promise<T>) {
    try { return await action }
    catch (error) {
      const code = error instanceof ApiError ? error.code : ''
      if (coach !== undefined && (code === 'PRICE_CHANGED' || code === 'PRICE_NOT_SET')) await loadTrainer(coach).catch(() => {})
      if (code === 'NOT_ENOUGH_CREDIT') await reloadCredit()
      throw error
    }
  }
  return {
    ...session, ...reports, ...trainers, ...profile, ...chat, ...calls, ...credit,
    openChat: (coach, result) => paying(coach, chat.openChat(coach, result)),
    sendMessage: (thread, draft, options) => paying(thread.coach, chat.sendMessage(thread, draft, options)),
    submitCall: values => paying(values.coach, calls.submitCall(values)),
    // 토큰을 지우기 전에 통화를 끝내고 매칭을 취소해요.
    signOut: async () => { await Promise.allSettled([calls.endCall(), calls.leaveMatching()]); await session.signOut() },
    requests: requests.map(r => r.kind === 'FEEDBACK' ? { ...r, messages: messagesOf(r.id) } : r),
    answerRequest: (request, accept) => request.kind === 'FEEDBACK' ? answerFeedback(request, accept) : answerCall(request, accept),
  }
}
