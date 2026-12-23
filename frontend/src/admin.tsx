// 관리자 화면: 신고, 계정, 트레이너 승인
import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { isLocked, lockPeriods, lockUntil } from './admin-model'
import type { AbuseReport, Account, AccountKind, AdminStore, Approval, LockDays } from './admin-model'
import { coaches } from './model'
import { ago, Avatar, Button, Chip, Empty, errorStyle, field, Icon, MemberBadge, section, Status, Title, useSend } from './ui'

export const adminNav = [{ id: 'admin-reports', label: '신고', icon: 'flag' }, { id: 'admin-accounts', label: '계정', icon: 'people' }, { id: 'admin-trainers', label: '트레이너 승인', icon: 'check' }] as const
export type AdminPage = typeof adminNav[number]['id']

const split = `${section} grid grid-cols-[minmax(0,1fr)] overflow-hidden md:min-h-[600px] md:grid-cols-[340px_minmax(0,1fr)] lg:grid-cols-[400px_minmax(0,1fr)]`

function Face({ account, size }: { account: Account; size?: string }) {
  return account.coach !== undefined ? <Avatar id={account.coach} size={size}/> : <MemberBadge name={account.name} size={size}/>
}

/* ---------- 계정 잠그기 ---------- */
type LockTarget = { account: Account; reason: string; report?: number }
function LockDialog({ target: { account, reason: first, report }, close, lock }: { target: LockTarget; close: () => void; lock: AdminStore['lockAccount'] }) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [reason, setReason] = useState(first), [days, setDays] = useState<LockDays>(7)
  const { pending, error, send } = useSend()
  useEffect(() => { const el = dialog.current; if (el && !el.open) el.showModal(); document.body.style.overflow = 'hidden'; return () => { document.body.style.overflow = ''; el?.close() } }, [])
  function submit(e: FormEvent) { e.preventDefault(); if (reason.trim()) void send(async () => { await lock(account.id, { reason: reason.trim(), days }, report); close() }) }
  return <dialog ref={dialog} aria-labelledby="lock-title" onCancel={e => { e.preventDefault(); close() }} onClick={e => { if (e.target === e.currentTarget) close() }} className="coach-picker mx-auto mt-auto mb-0 w-full max-w-none overflow-hidden rounded-t-[24px] bg-white text-ink md:my-auto md:max-w-[460px] md:rounded-[24px]">
    <form onSubmit={submit} className="px-5 pt-5 pb-[max(20px,env(safe-area-inset-bottom))] md:p-7">
      <h2 id="lock-title" className="text-2xl font-extrabold tracking-[-.035em]">{account.name} {account.kind} 계정을 잠글까요?</h2>
      <p className="mt-2 text-[15px] text-muted">{account.kind === '트레이너' ? '잠그면 로그인할 수 없고, 트레이너 목록에서 빠져요. 진행 중인 대화와 통화 요청도 끝나요.' : '잠그면 로그인할 수 없고, 진행 중인 대화와 통화 요청이 끝나요.'}</p>
      <fieldset className="mt-5"><legend className="mb-2 text-[15px] font-bold">기간</legend><div className="flex flex-wrap gap-1.5">{lockPeriods.map(p => <Chip key={p.label} on={days === p.days} onClick={() => setDays(p.days)}>{p.label}</Chip>)}</div></fieldset>
      <label className="mt-5 block text-[15px] font-bold">사유<textarea required rows={2} maxLength={200} value={reason} onChange={e => setReason(e.target.value)} className={`${field} mt-2 block resize-y text-[15px] font-normal`}/></label>
      <p className="mt-1.5 text-[13px] text-muted">잠긴 사람이 로그인할 때 이 사유가 보여요.</p>
      {error && <p role="alert" className={`mt-3 ${errorStyle}`}>{error}</p>}
      <div className="mt-6 grid grid-cols-2 gap-2"><Button kind="secondary" onClick={close}>취소</Button><Button kind="danger" type="submit" disabled={pending || !reason.trim()}><Icon name="lock" size={17}/>계정 잠그기</Button></div>
    </form>
  </dialog>
}
/** 처리하기 전에 사유를 적는 창 */
function ReasonDialog({ title, desc, note, action, close, submit }: { title: string; desc: string; note: string; action: string; close: () => void; submit: (reason: string) => Promise<void> }) {
  const dialog = useRef<HTMLDialogElement>(null), [reason, setReason] = useState('')
  const { pending, error, send } = useSend()
  useEffect(() => { const el = dialog.current; if (el && !el.open) el.showModal(); document.body.style.overflow = 'hidden'; return () => { document.body.style.overflow = ''; el?.close() } }, [])
  function save(e: FormEvent) { e.preventDefault(); if (reason.trim()) void send(async () => { await submit(reason.trim()); close() }) }
  return <dialog ref={dialog} aria-labelledby="reason-title" onCancel={e => { e.preventDefault(); close() }} onClick={e => { if (e.target === e.currentTarget) close() }} className="coach-picker mx-auto mt-auto mb-0 w-full max-w-none overflow-hidden rounded-t-[24px] bg-white text-ink md:my-auto md:max-w-[460px] md:rounded-[24px]">
    <form onSubmit={save} className="px-5 pt-5 pb-[max(20px,env(safe-area-inset-bottom))] md:p-7"><h2 id="reason-title" className="text-2xl font-extrabold tracking-[-.035em] break-keep">{title}</h2><p className="mt-2 text-[15px] text-muted">{desc}</p>
      <label className="mt-5 block text-[15px] font-bold">사유<textarea autoFocus required rows={3} maxLength={500} value={reason} onChange={e => setReason(e.target.value)} className={`${field} mt-2 block resize-y text-[15px] font-normal`}/></label><p className="mt-1.5 text-[13px] text-muted">{note}</p>
      {error && <p role="alert" className={`mt-3 ${errorStyle}`}>{error}</p>}
      <div className="mt-6 grid grid-cols-2 gap-2"><Button kind="secondary" onClick={close}>닫기</Button><Button type="submit" disabled={pending || !reason.trim()}>{action}</Button></div></form>
  </dialog>
}
function UnlockDialog({ account, close, unlock }: { account: Account; close: () => void; unlock: AdminStore['unlockAccount'] }) {
  return <ReasonDialog title={`${account.name} ${account.kind}의 잠금을 풀까요?`} desc="바로 다시 로그인할 수 있어요. 잠글 때 끝난 대화와 요청은 되살아나지 않아요." note="관리자 기록에만 남아요." action="잠금 풀기" close={close} submit={reason => unlock(account.id, reason)}/>
}
function LockButton({ account, lock, unlock }: { account: Account; lock: () => void; unlock: () => void }) {
  return isLocked(account.lock)
    ? <Button kind="secondary" onClick={unlock}><span className="sr-only">{account.name} </span>잠금 풀기</Button>
    : <Button kind="secondary" onClick={lock}><Icon name="lock" size={16}/><span className="sr-only">{account.name} </span>잠그기</Button>
}
function LockNote({ account }: { account: Account }) {
  return isLocked(account.lock) ? <p className="mt-1 text-sm text-[#b92531]">{lockUntil(account.lock)} 잠김, 사유: {account.lock.reason}</p> : null
}

/* ---------- 신고 ---------- */
export function AdminReports({ admin }: { admin: AdminStore }) {
  const { reports, accounts } = admin
  const [filter, setFilter] = useState<'NEW' | 'ALL'>('NEW'), [kind, setKind] = useState<AccountKind | ''>(''), [picked, setPicked] = useState<number>(), [target, setTarget] = useState<LockTarget>(), [unlocking, setUnlocking] = useState<Account>(), [closing, setClosing] = useState<number>()
  const person = (id: string) => accounts.find(a => a.id === id)!
  const list = reports.filter(r => (filter === 'ALL' || r.status === 'NEW') && (!kind || person(r.target).kind === kind))
  // 처리한 신고는 '처리 전' 목록에서 빠져도 결과를 볼 수 있게 열어 둬요.
  const chosen = reports.find(r => r.id === picked), shown = chosen ?? list[0]
  const waiting = reports.filter(r => r.status === 'NEW').length
  function choose(next: () => void) { next(); setPicked(undefined) }
  function party(title: string, r: AbuseReport, id: string, reason: string) {
    const a = person(id), received = reports.filter(x => x.target === id).length, made = reports.filter(x => x.reporter === id).length
    return <section aria-label={title} className="rounded-2xl border border-line p-4"><h3 className="text-sm font-bold text-muted">{title}</h3>
      <div className="mt-3 flex flex-wrap items-center gap-3"><Face account={a}/><div className="min-w-0 flex-1 basis-40"><p className="flex flex-wrap items-center gap-x-2.5"><strong className="text-lg tracking-[-.03em]">{a.name}</strong><span className="text-sm font-semibold text-muted">{a.kind}</span>{isLocked(a.lock) && <Status value="잠김"/>}</p><p className="text-sm text-muted">신고당함 {received}번, 신고함 {made}번</p></div>
        <LockButton account={a} lock={() => { setPicked(r.id); setTarget({ account: a, reason, report: r.id }) }} unlock={() => { setPicked(r.id); setUnlocking(a) }}/></div><LockNote account={a}/></section>
  }
  return <><Title title="신고" desc={waiting ? `처리하지 않은 신고가 ${waiting}개 있어요.` : '신고를 모두 처리했어요.'}/>
    {target && <LockDialog target={target} close={() => setTarget(undefined)} lock={admin.lockAccount}/>}
    {unlocking && <UnlockDialog account={unlocking} close={() => setUnlocking(undefined)} unlock={admin.unlockAccount}/>}
    {closing !== undefined && <ReasonDialog title="잠그지 않고 신고를 끝낼까요?" desc="계정은 그대로 두고 처리한 신고로 바꿔요." note="관리자 기록에만 남아요." action="신고 끝내기" close={() => setClosing(undefined)} submit={reason => admin.dismissReport(closing, reason)}/>}
    <div className={split}>
      <div className={`border-line md:block md:border-r ${chosen ? 'hidden' : ''}`}>
        <div className="space-y-3 border-b border-line p-4"><div role="group" aria-label="처리 상태" className="flex gap-1.5"><Chip on={filter === 'NEW'} onClick={() => choose(() => setFilter('NEW'))}>처리 전 {waiting}</Chip><Chip on={filter === 'ALL'} onClick={() => choose(() => setFilter('ALL'))}>전체 {reports.length}</Chip></div>
          <label className="flex items-center gap-3 text-sm font-semibold text-muted"><span className="shrink-0">신고당한 사람</span><select value={kind} onChange={e => choose(() => setKind(e.target.value as AccountKind | ''))} className={`${field} text-ink`}><option value="">전체</option><option>회원</option><option>트레이너</option></select></label></div>
        {list.length ? <ul>{list.map(r => { const to = person(r.target), from = person(r.reporter); return <li key={r.id}><button type="button" onClick={() => setPicked(r.id)} aria-current={shown?.id === r.id ? 'true' : undefined} className={`flex w-full items-start gap-3.5 border-b border-line p-4 text-left hover:bg-page ${shown?.id === r.id ? 'md:bg-[#edf2ff]' : ''}`}><Face account={to}/><span className="min-w-0 flex-1"><span className="flex items-baseline justify-between gap-2"><strong className="text-[16px]">{to.name} <span className="text-sm font-semibold text-muted">{to.kind}</span></strong><span className="shrink-0 text-[13px] text-muted">{ago(r.at)}</span></span><span className="mt-0.5 block text-[15px] font-semibold">{r.reason}</span><span className="mt-1 flex flex-wrap items-center justify-between gap-x-3 text-sm text-muted"><span>신고한 사람: {from.name} {from.kind}</span><Status value={r.status === 'NEW' ? '처리 전' : '처리함'}/></span></span></button></li> })}</ul>
          : <p className="p-8 text-center text-[15px] text-muted">{filter === 'NEW' ? '처리할 신고가 없어요.' : '조건에 맞는 신고가 없어요.'}</p>}</div>
      {shown ? <section aria-label="신고 내용" className={`min-w-0 flex-col md:flex ${chosen ? 'flex' : 'hidden'}`}><div className="flex-1 p-5 sm:p-7">
        <div className="mb-2 -ml-4 md:hidden"><Button kind="ghost" onClick={() => setPicked(undefined)}><Icon name="back" size={17}/>신고 목록</Button></div>
        <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1"><h2 className="text-2xl font-extrabold tracking-[-.04em]">{shown.reason}</h2><Status value={shown.status === 'NEW' ? '처리 전' : '처리함'}/></div>
        <p className="mt-1 text-[15px] text-muted">{shown.place}에서 있었던 일, {ago(shown.at)} 신고</p>
        <p className="mt-5 text-lg leading-relaxed break-words whitespace-pre-wrap">{shown.detail||'자세한 내용은 적지 않았어요.'}</p>
        <div className="mt-7 grid gap-3">{party('신고당한 사람', shown, shown.target, shown.reason)}{party('신고한 사람', shown, shown.reporter, '거짓 신고')}</div>
        {shown.results.length > 0 && <div role="status" className="mt-5 rounded-xl bg-[#e8f8f2] p-4 text-[15px] text-[#075e46]"><strong>처리한 내용</strong>{shown.results.map((x, i) => <p key={i} className="mt-1">{x}</p>)}</div>}</div>
        {shown.status === 'NEW' && <footer className="flex flex-wrap items-center justify-between gap-3 border-t border-line p-5 sm:px-7"><p className="text-sm text-muted">문제가 없으면 잠그지 않고 끝내세요.</p><Button kind="secondary" onClick={() => { setPicked(shown.id); setClosing(shown.id) }}>잠그지 않고 끝내기</Button></footer>}
      </section> : <div className="hidden place-content-center p-8 text-[15px] text-muted md:grid">신고를 고르면 내용이 보여요.</div>}
    </div></>
}

/* ---------- 계정 ---------- */
export function AdminAccounts({ admin }: { admin: AdminStore }) {
  const [kind, setKind] = useState<AccountKind | '' | '잠김'>(''), [query, setQuery] = useState(''), [target, setTarget] = useState<LockTarget>(), [unlocking, setUnlocking] = useState<Account>()
  const word = query.trim().toLowerCase(), lockedCount = admin.accounts.filter(a => isLocked(a.lock)).length
  const rows = admin.accounts.filter(a => (!kind || (kind === '잠김' ? isLocked(a.lock) : a.kind === kind)) && (!word || a.name.toLowerCase().includes(word) || a.email.toLowerCase().includes(word)))
  return <><Title title="계정" desc="회원과 트레이너 계정을 찾아 잠그거나 풀어요."/>
    {target && <LockDialog target={target} close={() => setTarget(undefined)} lock={admin.lockAccount}/>}
    {unlocking && <UnlockDialog account={unlocking} close={() => setUnlocking(undefined)} unlock={admin.unlockAccount}/>}
    <div className="mb-4 flex flex-wrap items-center justify-between gap-3"><div role="group" aria-label="계정 거르기" className="flex flex-wrap gap-1.5">{([['', '전체'], ['회원', '회원'], ['트레이너', '트레이너'], ['잠김', `잠김 ${lockedCount}`]] as const).map(([id, label]) => <Chip key={label} on={kind === id} onClick={() => setKind(id)}>{label}</Chip>)}</div>
      <label className="relative w-full sm:w-72"><span className="sr-only">이름이나 이메일로 찾기</span><Icon name="search" size={18} className="pointer-events-none absolute top-3 left-3 text-muted"/><input type="search" value={query} onChange={e => setQuery(e.target.value)} placeholder="이름, 이메일" className={`${field} pl-10`}/></label></div>
    {rows.length ? <ul className={`${section} divide-y divide-line`}>{rows.map(a => <li key={a.id} className="flex flex-wrap items-center gap-x-4 gap-y-3 p-4 sm:px-5"><Face account={a}/><div className="min-w-0 flex-1 basis-48"><p className="flex flex-wrap items-center gap-x-2.5"><strong className="text-[16px]">{a.name}</strong><span className="text-sm font-semibold text-muted">{a.kind}</span><Status value={isLocked(a.lock) ? '잠김' : '이용 중'}/></p><p className="flex flex-wrap gap-x-3 text-sm break-all text-muted"><span>{a.email}</span></p><LockNote account={a}/></div>
      <LockButton account={a} lock={() => setTarget({ account: a, reason: '' })} unlock={() => setUnlocking(a)}/></li>)}</ul> : <Empty text="조건에 맞는 계정이 없어요."/>}</>
}

/* ---------- 트레이너 승인 ---------- */
const approvalNames = { PENDING: '승인 대기', APPROVED: '승인됨', REJECTED: '반려됨' }
export function AdminTrainers({ admin }: { admin: AdminStore }) {
  const [status, setStatus] = useState<Approval['status'] | ''>('PENDING'), [query, setQuery] = useState(''), [target, setTarget] = useState<Account>()
  const { pending, error, send } = useSend()
  const trainers = admin.accounts.filter(a => a.approval), word = query.trim().toUpperCase()
  // 이름은 남의 것을 적을 수 있어서 신청 코드로만 찾아요. 코드를 적으면 상태와 상관없이 찾아요.
  const rows = trainers.filter(a => word ? a.approval!.code === word : !status || a.approval!.status === status)
  const revoking = target?.approval?.status === 'APPROVED'
  return <><Title title="트레이너 승인" desc="구글 폼에 적힌 신청 코드로 계정을 찾아 자격을 확인해 주세요. 승인하면 회원에게 보여요."/>
    {target && <ReasonDialog title={`${target.name} 트레이너를 ${revoking ? '승인 취소' : '반려'}할까요?`} desc={revoking ? '회원에게 보이지 않게 되고, 진행 중인 대화와 통화 요청이 끝나요.' : '트레이너는 폼을 다시 내고 심사를 받을 수 있어요.'} note="트레이너에게 이 사유가 보여요." action={revoking ? '승인 취소' : '반려'} close={() => setTarget(undefined)} submit={reason => admin.rejectTrainer(target.id, reason)}/>}
    <div className="mb-4 flex flex-wrap items-center justify-between gap-3"><div role="group" aria-label="승인 상태로 거르기" className="flex flex-wrap gap-1.5">{(['PENDING', 'APPROVED', 'REJECTED', ''] as const).map(s => <Chip key={s} on={!word && status === s} onClick={() => { setStatus(s); setQuery('') }}>{s ? `${approvalNames[s]} ${trainers.filter(a => a.approval!.status === s).length}` : '전체'}</Chip>)}</div>
      <label className="relative w-full sm:w-72"><span className="sr-only">신청 코드로 찾기</span><Icon name="search" size={18} className="pointer-events-none absolute top-3 left-3 text-muted"/><input type="search" value={query} onChange={e => setQuery(e.target.value)} placeholder="신청 코드 10자리" className={`${field} pl-10`}/></label></div>
    {error && <p role="alert" className={`mb-4 ${errorStyle}`}>{error}</p>}
    {rows.length ? <ul className={`${section} divide-y divide-line`}>{rows.map(a => { const { status, code, reason } = a.approval!, coach = coaches[a.coach!]; return <li key={a.id} className="flex flex-wrap items-center gap-x-4 gap-y-3 p-4 sm:px-5"><Face account={a}/><div className="min-w-0 flex-1 basis-52"><p className="flex flex-wrap items-center gap-x-2.5"><strong className="text-[16px]">{a.name}</strong><Status value={approvalNames[status]}/>{isLocked(a.lock) && <Status value="잠김"/>}</p><p className="text-sm break-all text-muted">신청 코드 <strong className="text-ink">{code}</strong></p><p className="text-sm text-muted">{coach.certification || '자격을 아직 적지 않았어요'}, {ago(a.createdAt)} 가입</p>{status === 'REJECTED' && reason && <p className="mt-1 text-sm text-[#b92531]">사유: {reason}</p>}</div>
      <div className="flex gap-2">{status !== 'REJECTED' && <Button kind="secondary" disabled={pending} onClick={() => setTarget(a)}><span className="sr-only">{a.name} </span>{status === 'APPROVED' ? '승인 취소' : '반려'}</Button>}{status !== 'APPROVED' && <Button disabled={pending} onClick={() => void send(() => admin.approveTrainer(a.id))}><span className="sr-only">{a.name} </span>승인</Button>}</div></li> })}</ul> : <Empty text={word ? '이 신청 코드로 가입한 트레이너가 없어요.' : '여기에 해당하는 트레이너가 없어요.'}/>}</>
}
