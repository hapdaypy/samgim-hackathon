// 관리자 화면이 쓰는 타입과 동작. 아직 서버 API가 없어서 체험 모드(demo-admin.ts)에만 있어요.

/** until이 null이면 관리자가 풀 때까지 잠겨요. */
export type Lock = { reason: string; at: string; until: string | null }
export const isLocked = (lock?: Lock): lock is Lock => !!lock && (lock.until === null || Date.parse(lock.until) > Date.now())
const day = (iso: string) => new Intl.DateTimeFormat('ko-KR', { timeZone: 'Asia/Seoul', month: 'long', day: 'numeric' }).format(new Date(iso))
/** 언제까지 잠겼는지. 예: "12월 30일까지" */
export const lockUntil = (lock: Lock) => lock.until === null ? '관리자가 풀 때까지' : `${day(lock.until)}까지`
export const lockPeriods = [{ days: 7, label: '7일' }, { days: 30, label: '30일' }, { days: null, label: '직접 풀 때까지' }] as const
export type LockDays = typeof lockPeriods[number]['days']

export type AccountKind = '회원' | '트레이너'
/** 트레이너 승인. code는 구글 폼에 적는 신청 코드로, 본인과 관리자만 봐요. reason은 반려하거나 승인을 취소한 이유예요. */
export type Approval = { status: 'PENDING' | 'APPROVED' | 'REJECTED'; code: string; reason?: string }
/** coach와 approval은 트레이너일 때만 있어요. */
export type Account = { id: string; kind: AccountKind; name: string; email: string; createdAt: string; coach?: number; approval?: Approval; lock?: Lock }

/** reporter는 신고한 사람, target은 신고당한 사람의 계정 ID예요. results는 처리한 내용이에요. */
export type AbuseReport = {
  id: number; reporter: string; target: string; reason: string; detail: string
  place: '피드백 채팅' | '영상통화'; at: string; status: 'NEW' | 'DONE'; results: string[]
}
/** 신고할 사람. 트레이너는 coach, 회원은 member(이름)로 가리켜요. */
export type ReportTarget = { coach?: number; member?: string; place: AbuseReport['place'] }
export type NewReport = ReportTarget & { reason: string; detail: string }
/** 신고당하는 사람에 따라 고를 수 있는 사유 */
export const reportReasons: Record<AccountKind, string[]> = {
  트레이너: ['욕설·비하 발언', '성희롱', '불쾌한 영상이나 사진', '앱 밖에서 결제 요구', '약속한 코칭을 하지 않음', '자격을 속임', '기타'],
  회원: ['욕설·비하 발언', '성희롱', '운동과 관계없는 영상', '앱 밖에서 연락 요구', '기타'],
}
/** 회원과 트레이너가 관리자에게 보내는 신고. 로그인한 사람만 쓸 수 있어요. */
export type SupportStore = {
  sendReport(values: NewReport): Promise<void>
}
export type AdminStore = {
  accounts: Account[]
  reports: AbuseReport[]
  /** 신고를 보고 잠그면 report를 넘겨요. 그 신고는 처리한 것으로 바뀌어요. */
  lockAccount(id: string, values: { reason: string; days: LockDays }, report?: number): Promise<void>
  unlockAccount(id: string, reason: string): Promise<void>
  /** 잠그지 않고 신고를 끝내요. */
  dismissReport(id: number, reason: string): Promise<void>
  approveTrainer(id: string): Promise<void>
  /** 승인 대기면 반려, 승인된 트레이너면 승인 취소예요. 진행 중이던 대화와 통화 요청은 끝나요. */
  rejectTrainer(id: string, reason: string): Promise<void>
}
