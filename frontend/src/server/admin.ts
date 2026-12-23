// 관리자 화면과 신고 보내기. docs/api/09-admin.md, 12-admin-extra.md
import { useCallback, useEffect, useMemo, useRef } from 'react'
import type { AbuseReport, Account, AccountKind, AdminStore, Cleanup, NewReport, ReportedMessage, Reported, SupportStore, TrainerApplication } from '../admin-model'
import { useAccountState } from './account'
import { json, request } from './api'
import type { Page, Role } from './api'

type AccountStatus = 'ACTIVE' | 'SUSPENDED'
type UserDto = { id: number; email: string; name: string; role: Role; photoUrl: string | null; accountStatus: AccountStatus; suspendedUntil: string | null; suspensionReason: string | null; createdAt: string }
type PersonDto = { id: number | null; name: string; role: Role | null; photoUrl: string | null; accountStatus: AccountStatus | 'WITHDRAWN'; suspendedUntil: string | null; reportedCount: number | null; reportingCount: number | null }
type ReportDto = { id: number; reporter: PersonDto; target: PersonDto; threadId: number | null; call: { connectedAt: string | null; endedAt: string | null } | null; reason: string; description: string | null; status: 'OPEN' | 'RESOLVED'; action: AbuseReport['action'] | null; resolutionReason: string | null; createdAt: string }
type MessageDto = { id: number; senderRole: Role; text: string | null; video: { fileName: string; url: string | null } | null; target: { timeMs: number } | null; createdAt: string }
type TrainerDto = { id: number; name: string; applicationCode: string; approvalStatus: TrainerApplication['status']; rejectionReason: string | null; accountStatus: AccountStatus; certification: string | null; createdAt: string }

const kindOf = (role: Role): AccountKind => role === 'TRAINER' ? '트레이너' : '회원'
const roleOf = (kind?: AccountKind) => kind && (kind === '트레이너' ? 'TRAINER' : 'MEMBER')

const toAccount = (u: UserDto): Account => ({
  id: u.id, kind: kindOf(u.role), name: u.name, email: u.email, photoUrl: u.photoUrl ?? undefined, createdAt: u.createdAt,
  lock: u.accountStatus === 'SUSPENDED' ? { until: u.suspendedUntil, reason: u.suspensionReason ?? undefined } : undefined,
})
const toReported = (p: PersonDto): Reported => ({
  id: p.id ?? undefined, kind: p.role ? kindOf(p.role) : undefined, name: p.name, photoUrl: p.photoUrl ?? undefined,
  lock: p.accountStatus === 'SUSPENDED' ? { until: p.suspendedUntil } : undefined,
  received: p.reportedCount ?? 0, made: p.reportingCount ?? 0,
})
const toReport = (r: ReportDto): AbuseReport => ({
  id: r.id, reporter: toReported(r.reporter), target: toReported(r.target), reason: r.reason, detail: r.description ?? '',
  place: r.call ? '영상통화' : '피드백 채팅', call: r.call ? { from: r.call.connectedAt ?? undefined, to: r.call.endedAt ?? undefined } : undefined,
  at: r.createdAt, open: r.status === 'OPEN', action: r.action ?? undefined, result: r.resolutionReason ?? undefined,
})
const toMessage = (m: MessageDto): ReportedMessage => ({
  id: m.id, from: kindOf(m.senderRole), text: m.text ?? '', video: m.video ? { name: m.video.fileName, url: m.video.url ?? undefined } : undefined,
  sceneMs: m.target?.timeMs, at: m.createdAt,
})
const toTrainer = (t: TrainerDto): TrainerApplication => ({
  id: t.id, name: t.name, code: t.applicationCode, status: t.approvalStatus, reason: t.rejectionReason ?? undefined,
  certification: t.certification ?? '', locked: t.accountStatus === 'SUSPENDED', createdAt: t.createdAt,
})

async function page<D, T>(path: string, query: Record<string, string | undefined>, map: (item: D) => T) {
  const search = new URLSearchParams(Object.entries(query).filter((x): x is [string, string] => !!x[1]))
  const { items, nextCursor } = await request<Page<D>>(`${path}?${search}`)
  return { items: items.map(map), next: nextCursor ?? undefined }
}

export function useAdmin(userId: number | undefined): AdminStore | undefined {
  const [counts, setCounts] = useAccountState<AdminStore['counts']>(userId, undefined)
  const turn = useRef(0)
  const refresh = useCallback(async () => {
    if (userId === undefined) return
    const mine = ++turn.current
    try {
      const [summary, pending] = await Promise.all([
        request<{ openReports: number; totalReports: number; suspendedUsers: number }>('/admin/summary'),
        request<Page<unknown>>('/admin/trainers?approvalStatus=PENDING&size=50'),
      ])
      if (mine === turn.current) setCounts({ ...summary, pendingTrainers: pending.items.length })
    } catch (error) { console.error(error) } // 개수만 못 보여줘요. 목록의 오류는 화면이 알려요.
  }, [userId, setCounts])
  useEffect(() => { void refresh() }, [refresh])

  const actions = useMemo(() => {
    const changed = async <T>(work: Promise<T>) => { try { return await work } finally { void refresh() } }
    return {
      refresh,
      reports: ({ open, kind }, cursor) => page('/admin/reports', { status: open ? 'OPEN' : undefined, targetRole: roleOf(kind), cursor }, toReport),
      report: async id => toReport(await request<ReportDto>(`/admin/reports/${id}`)),
      messages: (id, cursor) => page(`/admin/reports/${id}/messages`, { cursor }, toMessage),
      resolveReport: async (id, action, { reason, days }) => {
        await changed(request(`/admin/reports/${id}/resolve`, json('POST', action === 'SUSPEND' ? { action, reason, days } : { action, reason })))
      },
      accounts: ({ kind, locked, query }, cursor) => page('/admin/users', { role: roleOf(kind), accountStatus: locked ? 'SUSPENDED' : undefined, q: query, cursor }, toAccount),
      lockAccount: async (id, { reason, days }) => { await changed(request(`/admin/users/${id}/suspend`, json('POST', { reason, days }))) },
      unlockAccount: async (id, reason) => { await changed(request(`/admin/users/${id}/unsuspend`, json('POST', { reason }))) },
      trainers: ({ status, code }, cursor) => page('/admin/trainers', { approvalStatus: status, applicationCode: code, cursor }, toTrainer),
      decideTrainer: async ({ id, status }, action, reason) => {
        await changed(request(`/admin/trainers/${id}/approval`, json('POST', { action, reason: reason ?? null, expectedStatus: status })))
      },
      cleanups: cursor => page('/admin/cleanup-jobs', { cursor }, (job: { id: number; applicationCode: string; dueAt: string; overdue: boolean }): Cleanup => ({ id: job.id, code: job.applicationCode, dueAt: job.dueAt, overdue: job.overdue })),
      finishCleanup: async (id, result) => { await request(`/admin/cleanup-jobs/${id}/complete`, json('POST', { result })) },
    } satisfies Omit<AdminStore, 'counts'>
  }, [refresh])
  return userId === undefined ? undefined : { counts, ...actions }
}

export const support: SupportStore = {
  sendReport: async ({ userId, threadId, callId, reason, detail }: NewReport) => {
    await request('/reports', {
      ...json('POST', { targetUserId: userId, threadId: threadId ?? null, callId: callId ?? null, reason, description: detail || null }),
      messages: { NOT_FOUND: '이 기록은 더 이상 신고할 수 없어요.' },
    })
  },
}
