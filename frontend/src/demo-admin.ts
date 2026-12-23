// 체험 모드의 관리자 데이터와 동작.
import { useState } from 'react'
import { isLocked, lockPeriods, lockUntil } from './admin-model'
import type { AbuseReport, Account, AdminStore, Approval, Lock, SupportStore } from './admin-model'
import { coaches, isDemo, memberName } from './model'
import type { Coach, Member } from './model'
import { ApiError } from './server/api'

const unnamed = memberName({})
const minutesAgo = (n: number) => new Date(Date.now() - n * 60000).toISOString()
// 헷갈리는 0과 O, 1과 I를 뺀 10자리 신청 코드
const newCode = () => Array.from(crypto.getRandomValues(new Uint8Array(10)), n => 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'[n % 32]).join('')
const newCoach = (values: Pick<Coach, 'name' | 'approval'> & Partial<Coach>): Coach => ({ specialties: [], certification: '', bio: '', callPrice: null, feedbackPrice: null, feedbackAnswerLimit: 3, callStatus: 'OFFLINE', ...values })
// 승인을 기다리거나 반려된 예시 트레이너
if (isDemo) {
  coaches[4] = newCoach({ name: '윤태오', specialties: ['SQUAT'], certification: '생활스포츠지도사 2급', approval: { status: 'PENDING', code: 'A7K2M9P4Q8' } })
  coaches[5] = newCoach({ name: '문가온', specialties: ['BENCH_PRESS'], certification: '퍼스널 트레이너', approval: { status: 'REJECTED', code: 'H3X8R5T2W6', reason: '자격증 사진이 흐려서 확인할 수 없어요. 다시 찍어서 폼을 내 주세요.' } })
}
const demoAccounts = (): Account[] => [
  ...[['taeo', 4], ['gaon', 5]].map(([id, coach]): Account => ({ id: `t${coach}`, kind: '트레이너', name: coaches[+coach].name, email: `${id}@example.com`, createdAt: minutesAgo(+coach * 700), coach: +coach, approval: coaches[+coach].approval })),
  ...['doyun', 'seoa', 'junhyeok', 'harin'].map((id, coach): Account => ({ id: `t${coach}`, kind: '트레이너', name: coaches[coach].name, email: `${id}@example.com`, createdAt: minutesAgo(40000 + coach * 3000), coach, approval: { status: 'APPROVED', code: ['K4N7C2V9B5', 'P8D3F6J2L7', 'T5G9S4X3Y8', 'W2Q6Z7E4U3'][coach] } })),
  ...([['junho', '이준호'], ['daeun', '송다은'], ['jaehyun', '임재현'], ['minjae', '오민재'], ['yerin', '서예린'], ['taeho', '강태호'], ['jian', '백지안']] as const)
    .map(([id, name]): Account => ({ id: `m-${id}`, kind: '회원', name, email: `${id}@example.com`, createdAt: minutesAgo(30000) })),
  { id: 'm-dohyun', kind: '회원', name: '권도현', email: 'dohyun@example.com', createdAt: minutesAgo(30000), lock: { reason: '트레이너에게 욕설을 반복해서 보냄', at: minutesAgo(2900), until: new Date(Date.now() + 5 * 86400000).toISOString() } },
]
const demoReports = (): AbuseReport[] => [
  { id: 1, reporter: 'm-junho', target: 't2', reason: '욕설·비하 발언', detail: '통화하면서 제 몸을 두고 놀리는 말을 여러 번 했어요. 불쾌해서 바로 끊었습니다.', place: '영상통화', at: minutesAgo(18), status: 'NEW', results: [] },
  { id: 2, reporter: 't0', target: 'm-taeho', reason: '운동과 관계없는 영상', detail: '운동 영상이 아니라 다른 사람을 몰래 찍은 것 같은 영상을 보냈습니다. 확인 부탁드립니다.', place: '피드백 채팅', at: minutesAgo(95), status: 'NEW', results: [] },
  { id: 3, reporter: 'm-minjae', target: 't1', reason: '답변 불만족', detail: '답변이 마음에 안 들어요. 이 코치 못 쓰게 해 주세요.', place: '피드백 채팅', at: minutesAgo(400), status: 'NEW', results: [] },
  { id: 4, reporter: 'm-daeun', target: 't2', reason: '앱 밖에서 결제 요구', detail: '채팅으로 계좌번호를 보내면서 따로 입금하면 더 봐주겠다고 했어요.', place: '피드백 채팅', at: minutesAgo(1500), status: 'NEW', results: [] },
  { id: 5, reporter: 't3', target: 'm-dohyun', reason: '욕설·비하 발언', detail: '답변이 늦다는 이유로 욕설을 계속 보냈습니다.', place: '피드백 채팅', at: minutesAgo(3000), status: 'DONE', results: ['권도현 회원 계정을 7일 동안 잠갔어요.'] },
]
export const lockText = (lock: Lock) => `${lockUntil(lock)} 이용이 제한된 계정이에요. 사유: ${lock.reason}`

/** stop은 잠기거나 승인이 취소된 사람의 진행 중인 대화와 통화 요청을 끝내요. */
export function useDemoAdmin(stop: (account: Account, mine: boolean) => void) {
  const [accounts, setAccounts] = useState(demoAccounts), [reports, setReports] = useState(demoReports)
  // 지금 로그인한 계정과, 마지막으로 로그인한 회원의 계정
  const [me, setMe] = useState<string>(), [lastMember, setLastMember] = useState<string>()
  // 트레이너의 잠금은 회원 화면의 트레이너 목록에도 쓰여요.
  function setLock(id: string, lock?: Lock) {
    const account = accounts.find(a => a.id === id)
    if (!account) throw new ApiError('NOT_FOUND', '계정을 찾을 수 없어요.')
    if (account.coach !== undefined) coaches[account.coach].lock = lock
    setAccounts(prev => prev.map(a => a.id === id ? { ...a, lock } : a))
    return account
  }
  const finish = (id: number, result: string) => setReports(prev => prev.map(r => r.id === id ? { ...r, status: 'DONE', results: [...r.results, result] } : r))
  function setApproval(id: string, status: Approval['status'], reason?: string) {
    const account = accounts.find(a => a.id === id)
    if (account?.coach === undefined || !account.approval) throw new ApiError('NOT_FOUND', '트레이너를 찾을 수 없어요.')
    const approval = { status, code: account.approval.code, reason }
    coaches[account.coach].approval = approval
    setAccounts(prev => prev.map(a => a.id === id ? { ...a, approval } : a))
    return account
  }
  const admin: AdminStore = {
    accounts, reports,
    async lockAccount(id, { reason, days }, report) {
      const account = setLock(id, { reason, at: new Date().toISOString(), until: days === null ? null : new Date(Date.now() + days * 86400000).toISOString() })
      stop(account, id === lastMember)
      const period = days === null ? '직접 풀 때까지' : `${lockPeriods.find(p => p.days === days)!.label} 동안`
      if (report !== undefined) finish(report, `${account.name} ${account.kind} 계정을 ${period} 잠갔어요.`)
    },
    async unlockAccount(id) { setLock(id) },
    async dismissReport(id, reason) { finish(id, `잠그지 않고 신고를 끝냈어요. 사유: ${reason}`) },
    async approveTrainer(id) { setApproval(id, 'APPROVED') },
    async rejectTrainer(id, reason) { stop(setApproval(id, 'REJECTED', reason), false) },
  }
  /** 잠긴 계정이면 로그인을 막아요. */
  function checkLock({ role, email, coach }: Pick<Member, 'role' | 'coach'> & { email?: string }) {
    const found = accounts.find(a => coach !== undefined ? a.coach === coach : a.kind === (role === '트레이너' ? '트레이너' : '회원') && a.email.toLowerCase() === email?.trim().toLowerCase())
    if (isLocked(found?.lock)) throw new ApiError('ACCOUNT_LOCKED', lockText(found.lock))
  }
  /** 로그인한 사람의 계정을 찾고, 처음 온 회원이면 만들어요. 계정에 적힌 이름과 트레이너 ID를 돌려줘요. */
  function enter({ name, role, coach, email }: Member & { email?: string }): { name: string; coach?: number } {
    if (role === '관리자') { setMe(undefined); return { name } }
    if (role === '트레이너') {
      if (coach !== undefined) { setMe(`t${coach}`); return { name, coach } }
      // 회원가입한 트레이너는 관리자가 승인할 때까지 기다려요.
      const address = email?.trim().toLowerCase() ?? '', found = accounts.find(a => a.kind === '트레이너' && a.email.toLowerCase() === address)
      if (found) { setMe(found.id); return { name: found.name, coach: found.coach } }
      const id = Math.max(...Object.keys(coaches).map(Number)) + 1, approval: Approval = { status: 'PENDING', code: newCode() }
      coaches[id] = newCoach({ name, approval })
      setAccounts(prev => [{ id: `t${id}`, kind: '트레이너', name, email: address, createdAt: new Date().toISOString(), coach: id, approval }, ...prev]); setMe(`t${id}`)
      return { name, coach: id }
    }
    const address = email?.trim().toLowerCase() || 'member@example.com'
    const found = accounts.find(a => a.kind === '회원' && a.email.toLowerCase() === address), id = found?.id ?? `m-${address}`
    if (!found) setAccounts(prev => [{ id, kind: '회원', name, email: address, createdAt: new Date().toISOString() }, ...prev])
    setMe(id); setLastMember(id)
    return { name: found?.name ?? name }
  }
  function signedIn() { if (!me) throw new ApiError('UNAUTHORIZED', '로그인한 뒤에 보낼 수 있어요.'); return me }
  const support: SupportStore = {
    async sendReport({ coach, member, place, reason, detail }) {
      const reporter = signedIn()
      // 이름 없이 '운동 메이트'로 보이는 회원은 이 브라우저에서 마지막으로 로그인한 회원이에요.
      const found = coach !== undefined ? accounts.find(a => a.coach === coach) : accounts.find(a => a.kind === '회원' && a.name === member) ?? (member === unnamed ? accounts.find(a => a.id === lastMember) : undefined)
      const target = found?.id ?? `m-${member}`
      if (reports.some(r => r.reporter === reporter && r.target === target && r.status === 'NEW')) throw new ApiError('ALREADY_REPORTED', '이미 신고했어요. 관리자가 확인하고 있어요.')
      if (!found) setAccounts(prev => [...prev, { id: target, kind: '회원', name: member ?? unnamed, email: `member${prev.length + 1}@example.com`, createdAt: minutesAgo(30000) }])
      setReports(prev => [{ id: Date.now(), reporter, target, reason, detail, place, at: new Date().toISOString(), status: 'NEW', results: [] }, ...prev])
    },
  }
  return { me, admin, support, checkLock, enter, leave: () => setMe(undefined) }
}
