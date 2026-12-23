// 관리자 화면과 신고가 쓰는 타입과 이름. server/admin.ts가 채워요. docs/api/09-admin.md, 12-admin-extra.md

/** until이 null이면 관리자가 풀 때까지 잠겨요. */
export type Lock = { until: string | null; reason?: string }
export const isLocked = (lock?: Lock): lock is Lock => !!lock && (lock.until === null || Date.parse(lock.until) > Date.now())
const day = (iso: string) => new Intl.DateTimeFormat('ko-KR', { timeZone: 'Asia/Seoul', month: 'long', day: 'numeric' }).format(new Date(iso))
/** 언제까지 잠겼는지. 예: "12월 30일까지" */
export const lockUntil = (lock: Lock) => lock.until === null ? '관리자가 풀 때까지' : `${day(lock.until)}까지`
export const lockPeriods = [{ days: 7, label: '7일' }, { days: 30, label: '30일' }, { days: null, label: '직접 풀 때까지' }] as const
export type LockDays = typeof lockPeriods[number]['days']

export type AccountKind = '회원' | '트레이너'
/** 트레이너 승인. code는 구글 폼에 적는 신청 코드로, 본인과 관리자만 봐요. reason은 반려하거나 승인을 취소한 이유예요. */
export type Approval = { status: 'PENDING' | 'APPROVED' | 'REJECTED'; code: string; reason?: string }
export type Account = { id: number; kind: AccountKind; name: string; email: string; createdAt: string; photoUrl?: string; lock?: Lock }
export type TrainerApplication = Approval & { id: number; name: string; certification: string; locked: boolean; createdAt: string }

/** 신고한 사람이나 신고당한 사람. 탈퇴했으면 id와 kind가 없어요. received는 신고당한 수, made는 신고한 수예요. */
export type Reported = { id?: number; kind?: AccountKind; name: string; photoUrl?: string; lock?: Lock; received: number; made: number }
export type ReportAction = 'DISMISS' | 'WARN' | 'SUSPEND'
export type AbuseReport = {
  id: number; reporter: Reported; target: Reported; reason: string; detail: string
  place: '피드백 채팅' | '영상통화'; call?: { from?: string; to?: string }; at: string
  open: boolean; action?: ReportAction; result?: string
}
/** 신고된 대화의 메시지. 탈퇴한 사람의 영상은 url이 없어요. */
export type ReportedMessage = { id: number; from: AccountKind; text: string; video?: { name: string; url?: string }; sceneMs?: number; at: string }
/** 탈퇴한 트레이너가 구글 폼에 낸 자료를 지우는 일 */
export type Cleanup = { id: number; code: string; dueAt: string; overdue: boolean }

/** 신고할 사람과, 함께한 대화나 통화 하나 */
export type ReportTarget = { userId: number; name: string; kind: AccountKind; threadId?: number; callId?: number }
export type NewReport = ReportTarget & { reason: string; detail: string }
/** 신고당하는 사람에 따라 고를 수 있는 사유. 앞은 서버에 보내는 값이에요. */
export const reportReasons: Record<AccountKind, Record<string, string>> = {
  트레이너: { ABUSE: '욕설·비하 발언', SEXUAL_HARASSMENT: '성희롱', UNRELATED_MEDIA: '불쾌한 영상이나 사진', OFF_PLATFORM: '앱 밖에서 결제 요구', NO_SERVICE: '약속한 코칭을 하지 않음', FALSE_CREDENTIAL: '자격을 속임', OTHER: '기타' },
  회원: { ABUSE: '욕설·비하 발언', SEXUAL_HARASSMENT: '성희롱', UNRELATED_MEDIA: '운동과 관계없는 영상', OFF_PLATFORM: '앱 밖에서 연락 요구', OTHER: '기타' },
}
export const reasonText = (r: AbuseReport) => reportReasons[r.target.kind ?? '트레이너'][r.reason] ?? r.reason

/** 회원과 트레이너가 관리자에게 보내는 신고. 로그인한 사람만 쓸 수 있어요. */
export type SupportStore = {
  sendReport(values: NewReport): Promise<void>
}
/** 목록 한 쪽. next가 있으면 다음 쪽이 있어요. */
export type Paged<T> = { items: T[]; next?: string }
export type AdminStore = {
  /** 메뉴와 거르기 버튼의 개수. 불러오기 전에는 비어 있어요. pendingTrainers는 50까지만 세요. */
  counts?: { openReports: number; totalReports: number; suspendedUsers: number; pendingTrainers: number }
  refresh(): Promise<void>
  reports(filter: { open: boolean; kind?: AccountKind }, cursor?: string): Promise<Paged<AbuseReport>>
  report(id: number): Promise<AbuseReport>
  /** 새 메시지부터 와요. 볼 때마다 서버에 관리자가 본 기록이 남아요. */
  messages(reportId: number, cursor?: string): Promise<Paged<ReportedMessage>>
  /** days는 SUSPEND일 때만 써요. */
  resolveReport(id: number, action: ReportAction, values: { reason: string; days?: LockDays }): Promise<void>
  accounts(filter: { kind?: AccountKind; locked: boolean; query?: string }, cursor?: string): Promise<Paged<Account>>
  /** 진행 중이던 대화와 통화 요청도 끝나요. */
  lockAccount(id: number, values: { reason: string; days: LockDays }): Promise<void>
  unlockAccount(id: number, reason: string): Promise<void>
  trainers(filter: { status?: Approval['status']; code?: string }, cursor?: string): Promise<Paged<TrainerApplication>>
  /** REJECT는 승인 대기의 반려, REVOKE는 승인 취소이고 사유가 필요해요. */
  decideTrainer(trainer: TrainerApplication, action: 'APPROVE' | 'REJECT' | 'REVOKE', reason?: string): Promise<void>
  cleanups(cursor?: string): Promise<Paged<Cleanup>>
  /** DELETED는 자료를 지웠음, NOT_FOUND는 낸 자료가 없음이에요. */
  finishCleanup(id: number, result: 'DELETED' | 'NOT_FOUND'): Promise<void>
}
