import { useCalls } from './calls'
import { useChat } from './chat'
import { useProfile } from './profile'
import { useReports } from './reports'
import { useSession } from './session'
import { useTrainers } from './trainers'
import type { Store } from '../store'

export function useServerStore(): Store {
  const { role, ...session } = useSession()
  const account = { userId: session.userId, role }
  const reports = useReports(session.userId, role)
  const trainers = useTrainers(session.userId)
  const profile = useProfile(session.userId, role)
  const { messagesOf, answerFeedback, ...chat } = useChat(account)
  const { answerCall, requests, ...calls } = useCalls(account)
  return {
    ...session, ...reports, ...trainers, ...profile, ...chat, ...calls,
    // 토큰을 지우기 전에 통화를 끝내고 매칭을 취소해요.
    signOut: async () => { await Promise.allSettled([calls.endCall(), calls.leaveMatching()]); await session.signOut() },
    requests: requests.map(r => r.kind === 'FEEDBACK' ? { ...r, messages: messagesOf(r.id) } : r),
    answerRequest: (request, accept) => request.kind === 'FEEDBACK' ? answerFeedback(request, accept) : answerCall(request, accept),
  }
}
