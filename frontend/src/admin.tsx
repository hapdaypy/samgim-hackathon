// 관리자 화면: 신고, 계정, 트레이너 승인
import { useCallback, useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { isLocked, lockPeriods, lockUntil, reasonText } from './admin-model'
import type { AbuseReport, Account, AccountKind, AdminStore, Approval, Cleanup, Lock, LockDays, Paged, Reported, ReportedMessage, TrainerApplication } from './admin-model'
import { ago, Avatar, Button, Chip, dateText, errorStyle, field, Icon, MemberBadge, section, SectionTitle, Status, Title, useSend } from './ui'
import { errorText } from './use-action'

export const adminNav = [{ id: 'admin-reports', label: '신고', icon: 'flag' }, { id: 'admin-accounts', label: '계정', icon: 'people' }, { id: 'admin-trainers', label: '트레이너 승인', icon: 'check' }] as const
export type AdminPage = typeof adminNav[number]['id']

const split = `${section} grid grid-cols-[minmax(0,1fr)] overflow-hidden md:min-h-[600px] md:grid-cols-[340px_minmax(0,1fr)] lg:grid-cols-[400px_minmax(0,1fr)]`
const timeText = (iso: string) => new Intl.DateTimeFormat('ko-KR', { timeZone: 'Asia/Seoul', month: 'long', day: 'numeric', hour: 'numeric', minute: '2-digit' }).format(new Date(iso))

function Face({ person, size }: { person: { name: string; kind?: AccountKind; photoUrl?: string }; size?: string }) {
  return person.photoUrl ? <Avatar id={0} photo={person.photoUrl} size={size}/> : <MemberBadge name={person.name} size={size}/>
}
/** 서버의 목록을 한 쪽씩 불러와요. key(거르기)가 바뀌면 처음부터 다시 불러오고, 늦게 온 이전 응답은 버려요. */
function usePages<T>(key: string, load: (cursor?: string) => Promise<Paged<T>>) {
  const [state, setState] = useState<{ items: T[]; next?: string; loading: boolean; error: string }>({ items: [], loading: true, error: '' })
  const turn = useRef(0), latest = useRef(load)
  latest.current = load
  const read = useCallback(async (cursor?: string) => {
    const mine = ++turn.current
    setState(s => ({ ...s, loading: true, error: '' }))
    try {
      const page = await latest.current(cursor)
      if (mine === turn.current) setState(s => ({ items: cursor ? [...s.items, ...page.items] : page.items, next: page.next, loading: false, error: '' }))
    } catch (e) { if (mine === turn.current) setState(s => ({ items: cursor ? s.items : [], next: cursor, loading: false, error: errorText(e) })) }
  }, [])
  useEffect(() => { void read(); return () => { turn.current++ } }, [key, read])
  return { ...state, reload: () => void read(), more: () => void read(state.next) }
}
function PageFoot({ pages, empty }: { pages: { items: unknown[]; next?: string; loading: boolean; error: string; reload: () => void; more: () => void }; empty: string }) {
  const { items, next, loading, error, reload, more } = pages
  if (error) return <div role="alert" className="grid justify-items-center gap-2 p-6 text-center"><p className={errorStyle}>{error}</p><Button kind="secondary" onClick={items.length ? more : reload}>다시 불러오기</Button></div>
  if (!items.length) return <p role="status" className="p-8 text-center text-[15px] text-muted">{loading ? '불러오는 중이에요.' : empty}</p>
  return next ? <div className="grid p-3"><Button kind="ghost" disabled={loading} onClick={more}>{loading ? '불러오는 중' : '더 보기'}</Button></div> : null
}

/* ---------- 계정 잠그기 ---------- */
/** 신고에서는 lock이 그 신고를 처리하고, 계정 목록에서는 계정만 잠가요. */
type LockTarget = { person: { name: string; kind?: AccountKind }; reason: string; lock: (values: { reason: string; days: LockDays }) => Promise<void> }
function LockDialog({ target: { person: account, reason: first, lock }, close }: { target: LockTarget; close: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [reason, setReason] = useState(first), [days, setDays] = useState<LockDays>(7)
  const { pending, error, send } = useSend()
  useEffect(() => { const el = dialog.current; if (el && !el.open) el.showModal(); document.body.style.overflow = 'hidden'; return () => { document.body.style.overflow = ''; el?.close() } }, [])
  function submit(e: FormEvent) { e.preventDefault(); if (reason.trim()) void send(async () => { await lock({ reason: reason.trim(), days }); close() }) }
  return <dialog ref={dialog} aria-labelledby="lock-title" onCancel={e => { e.preventDefault(); close() }} onClick={e => { if (e.target === e.currentTarget) close() }} className="coach-picker mx-auto mt-auto mb-0 w-full max-w-none overflow-hidden rounded-t-[24px] bg-white text-ink md:my-auto md:max-w-[460px] md:rounded-[24px]">
    <form onSubmit={submit} className="px-5 pt-5 pb-[max(20px,env(safe-area-inset-bottom))] md:p-7">
      <h2 id="lock-title" className="text-2xl font-extrabold tracking-[-.035em]">{account.name} {account.kind} 계정을 잠글까요?</h2>
      <p className="mt-2 text-[15px] text-muted">{account.kind === '트레이너' ? '잠그면 로그인할 수 없고, 트레이너 목록에서 빠져요. 진행 중인 대화와 통화 요청도 끝나요.' : '잠그면 로그인할 수 없고, 진행 중인 대화와 통화 요청이 끝나요.'}</p>
      <fieldset className="mt-5"><legend className="mb-2 text-[15px] font-bold">기간</legend><div className="flex flex-wrap gap-1.5">{lockPeriods.map(p => <Chip key={p.label} on={days === p.days} onClick={() => setDays(p.days)}>{p.label}</Chip>)}</div></fieldset>
      <label className="mt-5 block text-[15px] font-bold">사유<textarea required rows={2} maxLength={500} value={reason} onChange={e => setReason(e.target.value)} className={`${field} mt-2 block resize-y text-[15px] font-normal`}/></label>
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
type UnlockTarget = { person: { name: string; kind?: AccountKind }; unlock: (reason: string) => Promise<void> }
function UnlockDialog({ target: { person, unlock }, close }: { target: UnlockTarget; close: () => void }) {
  return <ReasonDialog title={`${person.name} ${person.kind}의 잠금을 풀까요?`} desc="바로 다시 로그인할 수 있어요. 잠글 때 끝난 대화와 요청은 되살아나지 않아요." note="관리자 기록에만 남아요." action="잠금 풀기" close={close} submit={unlock}/>
}
function LockButton({ person, lock, unlock }: { person: { name: string; lock?: Lock }; lock: () => void; unlock: () => void }) {
  return isLocked(person.lock)
    ? <Button kind="secondary" onClick={unlock}><span className="sr-only">{person.name} </span>잠금 풀기</Button>
    : <Button kind="secondary" onClick={lock}><Icon name="lock" size={16}/><span className="sr-only">{person.name} </span>잠그기</Button>
}
function LockNote({ lock }: { lock?: Lock }) {
  return isLocked(lock) ? <p className="mt-1 text-sm break-words text-[#b92531]">{lockUntil(lock)} 잠김{lock.reason && `, 사유: ${lock.reason}`}</p> : null
}

/* ---------- 신고 ---------- */
const actionText = { DISMISS: '잠그지 않고 끝냈어요.', WARN: '경고했어요.', SUSPEND: '계정을 잠갔어요.' }
/** 신고된 대화. 볼 때마다 기록이 남아서 눌러야 불러와요. */
function ReportedChat({ admin, report }: { admin: AdminStore; report: AbuseReport }) {
  const pages = usePages<ReportedMessage>(String(report.id), cursor => admin.messages(report.id, cursor))
  const nameOf = (kind: AccountKind) => [report.target, report.reporter].find(p => p.kind === kind)?.name ?? report.target.name
  return <div className="mt-3 rounded-2xl border border-line">{pages.items.length > 0 && <p className="border-b border-line px-4 py-3 text-sm text-muted">최근 메시지부터 보여요.</p>}
    <ul className="divide-y divide-line">{pages.items.map(m => <li key={m.id} className="p-4"><p className="flex flex-wrap items-baseline justify-between gap-x-3 text-sm"><strong>{nameOf(m.from)} <span className="font-semibold text-muted">{m.from}</span></strong><span className="text-[13px] text-muted">{timeText(m.at)}</span></p>
      {m.sceneMs !== undefined && <p className="mt-1 text-[13px] text-muted">영상 {(m.sceneMs / 1000).toFixed(1)}초 장면에 답함</p>}
      {m.text && <p className="mt-1 text-[15px] leading-relaxed break-words whitespace-pre-wrap">{m.text}</p>}
      {m.video && (m.video.url ? <video controls preload="metadata" src={m.video.url} aria-label={m.video.name} className="mt-2 max-h-72 w-full max-w-md rounded-xl bg-[#101828]"/> : <p className="mt-1 text-sm break-all text-muted">지워진 영상: {m.video.name}</p>)}</li>)}</ul>
    <PageFoot pages={pages} empty="남은 메시지가 없어요."/></div>
}
export function AdminReports({ admin }: { admin: AdminStore }) {
  const [open, setOpen] = useState(true), [kind, setKind] = useState<AccountKind>(), [picked, setPicked] = useState<AbuseReport>(), [chat, setChat] = useState<number>()
  const [locking, setLocking] = useState<LockTarget>(), [unlocking, setUnlocking] = useState<UnlockTarget>(), [closing, setClosing] = useState<{ report: AbuseReport; action: 'DISMISS' | 'WARN' }>()
  const pages = usePages(`${open}${kind ?? ''}`, cursor => admin.reports({ open, kind }, cursor))
  const { counts, refresh } = admin, waiting = counts?.openReports
  useEffect(() => { void refresh() }, [refresh])
  // 처리한 신고는 '처리 전' 목록에서 빠져도 결과를 볼 수 있게 열어 둬요.
  const list = pages.items, shown = picked ?? list[0]
  function choose(next: () => void) { next(); setPicked(undefined) }
  /** 처리한 뒤나 다른 관리자가 먼저 처리해 실패했을 때, 지금 상태로 다시 보여줘요. */
  async function changing(id: number, work: Promise<void>) {
    try { await work } finally { pages.reload(); await admin.report(id).then(setPicked, () => {}) }
  }
  function party(title: string, r: AbuseReport, p: Reported, reason: string, lock: LockTarget['lock']) {
    const { id } = p
    return <section aria-label={title} className="rounded-2xl border border-line p-4"><h3 className="text-sm font-bold text-muted">{title}</h3>
      <div className="mt-3 flex flex-wrap items-center gap-3"><Face person={p}/><div className="min-w-0 flex-1 basis-40"><p className="flex flex-wrap items-center gap-x-2.5"><strong className="text-lg tracking-[-.03em]">{p.name}</strong><span className="text-sm font-semibold text-muted">{p.kind ?? '탈퇴함'}</span>{isLocked(p.lock) && <Status value="잠김"/>}</p>{id !== undefined && <p className="text-sm text-muted">신고당함 {p.received}번, 신고함 {p.made}번</p>}</div>
        {id !== undefined && <LockButton person={p} lock={() => setLocking({ person: p, reason, lock: values => changing(r.id, lock(values)) })} unlock={() => setUnlocking({ person: p, unlock: text => changing(r.id, admin.unlockAccount(id, text)) })}/>}</div><LockNote lock={p.lock}/></section>
  }
  return <><Title title="신고" desc={waiting === undefined ? undefined : waiting ? `처리하지 않은 신고가 ${waiting}개 있어요.` : '신고를 모두 처리했어요.'}/>
    {locking && <LockDialog target={locking} close={() => setLocking(undefined)}/>}
    {unlocking && <UnlockDialog target={unlocking} close={() => setUnlocking(undefined)}/>}
    {closing && (closing.action === 'WARN'
      ? <ReasonDialog title={`${closing.report.target.name} ${closing.report.target.kind}에게 경고할까요?`} desc="계정은 그대로 두고 경고를 보여준 뒤, 처리한 신고로 바꿔요." note="경고받은 사람에게 이 사유가 보여요. 신고한 사람은 적지 마세요." action="경고하기" close={() => setClosing(undefined)} submit={reason => changing(closing.report.id, admin.resolveReport(closing.report.id, 'WARN', { reason }))}/>
      : <ReasonDialog title="잠그지 않고 신고를 끝낼까요?" desc="계정은 그대로 두고 처리한 신고로 바꿔요." note="관리자 기록에만 남아요." action="신고 끝내기" close={() => setClosing(undefined)} submit={reason => changing(closing.report.id, admin.resolveReport(closing.report.id, 'DISMISS', { reason }))}/>)}
    <div className={split}>
      <div className={`border-line md:block md:border-r ${picked ? 'hidden' : ''}`}>
        <div className="space-y-3 border-b border-line p-4"><div role="group" aria-label="처리 상태" className="flex gap-1.5"><Chip on={open} onClick={() => choose(() => setOpen(true))}>처리 전 {waiting}</Chip><Chip on={!open} onClick={() => choose(() => setOpen(false))}>전체 {counts?.totalReports}</Chip></div>
          <label className="flex items-center gap-3 text-sm font-semibold text-muted"><span className="shrink-0">신고당한 사람</span><select value={kind ?? ''} onChange={e => choose(() => setKind((e.target.value || undefined) as AccountKind | undefined))} className={`${field} text-ink`}><option value="">전체</option><option>회원</option><option>트레이너</option></select></label></div>
        <ul>{list.map(r => <li key={r.id}><button type="button" onClick={() => setPicked(r)} aria-current={shown?.id === r.id ? 'true' : undefined} className={`flex w-full items-start gap-3.5 border-b border-line p-4 text-left hover:bg-page ${shown?.id === r.id ? 'md:bg-[#edf2ff]' : ''}`}><Face person={r.target}/><span className="min-w-0 flex-1"><span className="flex items-baseline justify-between gap-2"><strong className="text-[16px]">{r.target.name} <span className="text-sm font-semibold text-muted">{r.target.kind ?? '탈퇴함'}</span></strong><span className="shrink-0 text-[13px] text-muted">{ago(r.at)}</span></span><span className="mt-0.5 block text-[15px] font-semibold">{reasonText(r)}</span><span className="mt-1 flex flex-wrap items-center justify-between gap-x-3 text-sm text-muted"><span>신고한 사람: {r.reporter.name} {r.reporter.kind}</span><Status value={r.open ? '처리 전' : '처리함'}/></span></span></button></li>)}</ul>
        <PageFoot pages={pages} empty={open ? '처리할 신고가 없어요.' : '조건에 맞는 신고가 없어요.'}/></div>
      {shown ? <section aria-label="신고 내용" className={`min-w-0 flex-col md:flex ${picked ? 'flex' : 'hidden'}`}><div className="flex-1 p-5 sm:p-7">
        <div className="mb-2 -ml-4 md:hidden"><Button kind="ghost" onClick={() => setPicked(undefined)}><Icon name="back" size={17}/>신고 목록</Button></div>
        <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1"><h2 className="text-2xl font-extrabold tracking-[-.04em]">{reasonText(shown)}</h2><Status value={shown.open ? '처리 전' : '처리함'}/></div>
        <p className="mt-1 text-[15px] text-muted">{shown.place}에서 있었던 일, {ago(shown.at)} 신고</p>
        <p className="mt-5 text-lg leading-relaxed break-words whitespace-pre-wrap">{shown.detail || '자세한 내용은 적지 않았어요.'}</p>
        {shown.call ? <p className="mt-5 rounded-xl bg-page p-4 text-[15px] text-muted">통화 시각: {shown.call.from ? timeText(shown.call.from) : '알 수 없음'}{shown.call.to && `부터 ${timeText(shown.call.to)}까지`}. 통화는 녹화하지 않아요.</p>
          : <div className="mt-5">{chat === shown.id ? <ReportedChat key={shown.id} admin={admin} report={shown}/> : <Button kind="secondary" onClick={() => { setPicked(shown); setChat(shown.id) }}><Icon name="chat" size={17}/>신고된 대화 보기</Button>}</div>}
        <div className="mt-7 grid gap-3">{party('신고당한 사람', shown, shown.target, reasonText(shown), ({ reason, days }) => shown.open ? admin.resolveReport(shown.id, 'SUSPEND', { reason, days }) : admin.lockAccount(shown.target.id!, { reason, days }))}{party('신고한 사람', shown, shown.reporter, '거짓 신고', values => admin.lockAccount(shown.reporter.id!, values))}</div>
        {!shown.open && shown.action && <div role="status" className="mt-5 rounded-xl bg-[#e8f8f2] p-4 text-[15px] text-[#075e46]"><strong>{actionText[shown.action]}</strong>{shown.result && <p className="mt-1 break-words">사유: {shown.result}</p>}</div>}</div>
        {shown.open && <footer className="flex flex-wrap items-center justify-between gap-3 border-t border-line p-5 sm:px-7"><p className="text-sm text-muted">잠그지 않을 때는 경고하거나 그대로 끝내세요.</p><div className="flex flex-wrap gap-2">{shown.target.id !== undefined && <Button kind="secondary" onClick={() => { setPicked(shown); setClosing({ report: shown, action: 'WARN' }) }}>경고하기</Button>}<Button kind="secondary" onClick={() => { setPicked(shown); setClosing({ report: shown, action: 'DISMISS' }) }}>잠그지 않고 끝내기</Button></div></footer>}
      </section> : <div className="hidden place-content-center p-8 text-[15px] text-muted md:grid">신고를 고르면 내용이 보여요.</div>}
    </div></>
}

/* ---------- 계정 ---------- */
export function AdminAccounts({ admin }: { admin: AdminStore }) {
  const [filter, setFilter] = useState<AccountKind | '' | '잠김'>(''), [text, setText] = useState(''), [query, setQuery] = useState(''), [locking, setLocking] = useState<LockTarget>(), [unlocking, setUnlocking] = useState<UnlockTarget>()
  // 글자를 적는 동안에는 찾지 않고, 잠깐 멈추면 찾아요.
  useEffect(() => { const timer = window.setTimeout(() => setQuery(text.trim()), 300); return () => window.clearTimeout(timer) }, [text])
  const pages = usePages(`${filter}/${query}`, cursor => admin.accounts({ kind: filter === '잠김' || !filter ? undefined : filter, locked: filter === '잠김', query: query || undefined }, cursor))
  const changing = async (work: Promise<void>) => { try { await work } finally { pages.reload() } }
  return <><Title title="계정" desc="회원과 트레이너 계정을 찾아 잠그거나 풀어요."/>
    {locking && <LockDialog target={locking} close={() => setLocking(undefined)}/>}
    {unlocking && <UnlockDialog target={unlocking} close={() => setUnlocking(undefined)}/>}
    <div className="mb-4 flex flex-wrap items-center justify-between gap-3"><div role="group" aria-label="계정 거르기" className="flex flex-wrap gap-1.5">{([['', '전체'], ['회원', '회원'], ['트레이너', '트레이너'], ['잠김', `잠김 ${admin.counts?.suspendedUsers ?? ''}`]] as const).map(([id, label]) => <Chip key={id} on={filter === id} onClick={() => setFilter(id)}>{label}</Chip>)}</div>
      <label className="relative w-full sm:w-72"><span className="sr-only">이름이나 이메일로 찾기</span><Icon name="search" size={18} className="pointer-events-none absolute top-3 left-3 text-muted"/><input type="search" maxLength={100} value={text} onChange={e => setText(e.target.value)} placeholder="이름, 이메일" className={`${field} pl-10`}/></label></div>
    <div className={section}><ul className="divide-y divide-line">{pages.items.map((a: Account) => <li key={a.id} className="flex flex-wrap items-center gap-x-4 gap-y-3 p-4 sm:px-5"><Face person={a}/><div className="min-w-0 flex-1 basis-48"><p className="flex flex-wrap items-center gap-x-2.5"><strong className="text-[16px]">{a.name}</strong><span className="text-sm font-semibold text-muted">{a.kind}</span><Status value={isLocked(a.lock) ? '잠김' : '이용 중'}/></p><p className="text-sm break-all text-muted">{a.email}</p><LockNote lock={a.lock}/></div>
      <LockButton person={a} lock={() => setLocking({ person: a, reason: '', lock: values => changing(admin.lockAccount(a.id, values)) })} unlock={() => setUnlocking({ person: a, unlock: reason => changing(admin.unlockAccount(a.id, reason)) })}/></li>)}</ul><PageFoot pages={pages} empty="조건에 맞는 계정이 없어요."/></div></>
}

/* ---------- 트레이너 승인 ---------- */
const approvalNames = { PENDING: '승인 대기', APPROVED: '승인됨', REJECTED: '반려됨' }
export function AdminTrainers({ admin }: { admin: AdminStore }) {
  const [status, setStatus] = useState<Approval['status'] | ''>('PENDING'), [text, setText] = useState(''), [target, setTarget] = useState<TrainerApplication>()
  const { pending, error, send } = useSend()
  // 이름은 남의 것을 적을 수 있어서 신청 코드로만 찾아요. 코드를 다 적으면 상태와 상관없이 찾아요.
  const code = text.trim().toUpperCase(), full = code.length === 10
  const pages = usePages(full ? code : status, cursor => admin.trainers(full ? { code } : { status: status || undefined }, cursor))
  const decide: AdminStore['decideTrainer'] = async (...values) => { try { await admin.decideTrainer(...values) } finally { pages.reload() } }
  const revoking = target?.status === 'APPROVED'
  return <><Title title="트레이너 승인" desc="구글 폼에 적힌 신청 코드로 계정을 찾아 자격을 확인해 주세요. 승인하면 회원에게 보여요."/>
    {target && <ReasonDialog title={`${target.name} 트레이너를 ${revoking ? '승인 취소' : '반려'}할까요?`} desc={revoking ? '회원에게 보이지 않게 되고, 진행 중인 대화와 통화 요청이 끝나요.' : '트레이너는 폼을 다시 내고 심사를 받을 수 있어요.'} note="트레이너에게 이 사유가 보여요." action={revoking ? '승인 취소' : '반려'} close={() => setTarget(undefined)} submit={reason => decide(target, revoking ? 'REVOKE' : 'REJECT', reason)}/>}
    <div className="mb-4 flex flex-wrap items-center justify-between gap-3"><div role="group" aria-label="승인 상태로 거르기" className="flex flex-wrap gap-1.5">{(['PENDING', 'APPROVED', 'REJECTED', ''] as const).map(s => <Chip key={s} on={!full && status === s} onClick={() => { setStatus(s); setText('') }}>{s ? approvalNames[s] : '전체'}</Chip>)}</div>
      <label className="relative w-full sm:w-72"><span className="sr-only">신청 코드로 찾기</span><Icon name="search" size={18} className="pointer-events-none absolute top-3 left-3 text-muted"/><input type="search" maxLength={20} value={text} onChange={e => setText(e.target.value)} placeholder="신청 코드 10자리" className={`${field} pl-10`}/></label></div>
    {error && <p role="alert" className={`mb-4 ${errorStyle}`}>{error}</p>}
    <div className={section}><ul className="divide-y divide-line">{pages.items.map(t => <li key={t.id} className="flex flex-wrap items-center gap-x-4 gap-y-3 p-4 sm:px-5"><Face person={t}/><div className="min-w-0 flex-1 basis-52"><p className="flex flex-wrap items-center gap-x-2.5"><strong className="text-[16px]">{t.name}</strong><Status value={approvalNames[t.status]}/>{t.locked && <Status value="잠김"/>}</p><p className="text-sm break-all text-muted">신청 코드 <strong className="text-ink">{t.code}</strong></p><p className="text-sm text-muted">{t.certification || '자격을 아직 적지 않았어요'}, {ago(t.createdAt)} 가입</p>{t.status === 'REJECTED' && t.reason && <p className="mt-1 text-sm break-words text-[#b92531]">사유: {t.reason}</p>}</div>
      <div className="flex gap-2">{t.status !== 'REJECTED' && <Button kind="secondary" disabled={pending} onClick={() => setTarget(t)}><span className="sr-only">{t.name} </span>{t.status === 'APPROVED' ? '승인 취소' : '반려'}</Button>}{t.status !== 'APPROVED' && <Button disabled={pending} onClick={() => void send(() => decide(t, 'APPROVE'))}><span className="sr-only">{t.name} </span>승인</Button>}</div></li>)}</ul>
      <PageFoot pages={pages} empty={full ? '이 신청 코드로 가입한 트레이너가 없어요.' : '여기에 해당하는 트레이너가 없어요.'}/></div>
    <Cleanups admin={admin}/></>
}
/** 탈퇴한 트레이너가 폼에 낸 자료. 서버가 지울 수 없어서 사람이 지우고 표시해요. 없으면 보이지 않아요. */
function Cleanups({ admin }: { admin: AdminStore }) {
  const pages = usePages<Cleanup>('', admin.cleanups), { pending, error, send } = useSend()
  const finish = (job: Cleanup, result: 'DELETED' | 'NOT_FOUND') => void send(async () => { await admin.finishCleanup(job.id, result); pages.reload() })
  if (!pages.items.length && !pages.error) return null
  return <section className="mt-9"><SectionTitle title="지워야 할 신청서"/><p className="-mt-2 mb-3 text-[15px] text-muted">탈퇴한 트레이너예요. 구글 폼 응답, 시트 사본, 첨부 파일, 휴지통에서 이 코드의 자료를 모두 지워 주세요.</p>
    {error && <p role="alert" className={`mb-3 ${errorStyle}`}>{error}</p>}
    <div className={section}><ul className="divide-y divide-line">{pages.items.map(job => <li key={job.id} className="flex flex-wrap items-center gap-x-4 gap-y-3 p-4 sm:px-5"><div className="min-w-0 flex-1 basis-52"><strong className="text-[16px]">{job.code}</strong><p className={`text-sm ${job.overdue ? 'font-semibold text-[#b92531]' : 'text-muted'}`}>{dateText(job.dueAt)}까지{job.overdue && ', 기한이 지났어요'}</p></div>
      <div className="flex gap-2"><Button kind="secondary" disabled={pending} onClick={() => finish(job, 'NOT_FOUND')}><span className="sr-only">{job.code} </span>낸 자료 없음</Button><Button disabled={pending} onClick={() => finish(job, 'DELETED')}><span className="sr-only">{job.code} </span>모두 지웠어요</Button></div></li>)}</ul><PageFoot pages={pages} empty=""/></div></section>
}
