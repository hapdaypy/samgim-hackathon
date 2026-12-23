// 로그인, 회원가입, 비밀번호 새로 정하기, 카카오, 관리자 로그인. docs/api/08-account.md
import { useEffect, useState } from 'react'
import type { ReactNode } from 'react'
import type { Member } from './model'
import { Consent } from './policy'
import type { CodePurpose, KakaoStep, SessionStore, SignRole, VerifiedEmail } from './store'
import { Button, errorStyle, field, section } from './ui'
import { useAction } from './use-action'

type Enter = (member: Member) => void
const card = `${section} mx-auto max-w-md p-6 sm:p-10`, label = 'block text-sm font-bold', input = `${field} mt-1.5`
const roleNames: Record<SignRole, string> = { MEMBER: '일반 회원', TRAINER: '트레이너' }

const Heading = ({ title, desc }: { title: string; desc?: ReactNode }) => <><h1 className="text-[32px] font-extrabold tracking-[-.04em]">{title}</h1>{desc && <p className="mt-2 text-[15px] break-words text-muted">{desc}</p>}</>
const Problem = ({ text }: { text: string }) => text ? <p role="alert" className={errorStyle}>{text}</p> : null
const Notice = ({ children }: { children: ReactNode }) => <p role="alert" className="mt-3 rounded-xl bg-[#fff3dc] p-3.5 text-[15px] text-[#704600]">{children}</p>

function RoleTabs({ role, change }: { role: SignRole; change: (role: SignRole) => void }) {
  return <div role="group" aria-label="회원 유형" className="grid auto-cols-fr grid-flow-col gap-1 rounded-xl bg-[#eceff5] p-1">{(['MEMBER', 'TRAINER'] as const).map(id => <button key={id} type="button" aria-pressed={id === role} onClick={() => change(id)} className={`min-h-11 rounded-[9px] text-[15px] font-bold ${id === role ? 'bg-white text-ink shadow-sm' : 'text-muted hover:text-ink'}`}>{roleNames[id]}</button>)}</div>
}
const kakaoButton = 'inline-flex min-h-12 w-full items-center justify-center gap-2 rounded-xl bg-[#fee500] px-4 text-[15px] font-bold text-[#191919] transition hover:bg-[#f5dc00] disabled:cursor-wait disabled:opacity-60'
const KakaoMark = () => <svg width={20} height={20} viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M12 3.2C6.6 3.2 2.2 6.6 2.2 10.9c0 2.7 1.8 5.1 4.6 6.5l-.9 3.4c-.1.4.3.7.6.5l4-2.7c.5.1 1 .1 1.5.1 5.4 0 9.8-3.5 9.8-7.8S17.4 3.2 12 3.2Z"/></svg>

/** 새 비밀번호는 8자 이상이고 서버가 72바이트까지 받아요. */
const passwordProblem = (password: string) => [...password].length < 8 ? '비밀번호는 8자 이상으로 정해 주세요.' : new TextEncoder().encode(password).length > 72 ? '비밀번호가 너무 길어요. 더 짧게 정해 주세요.' : ''
function NewPassword({ value, change, title }: { value: string; change: (value: string) => void; title: string }) {
  return <label className={label}>{title}<input required type="password" autoComplete="new-password" minLength={8} placeholder="8자 이상" className={input} value={value} onChange={e => change(e.target.value)}/></label>
}
function Agreements({ agreed, change }: { agreed: boolean; change: (agreed: boolean) => void }) {
  const [terms, setTerms] = useState(agreed), [age, setAge] = useState(agreed)
  return <div><Consent agreed={terms} change={on => { setTerms(on); change(on && age) }}/>
    <label className="flex min-h-11 cursor-pointer items-center gap-3 text-[15px]"><input type="checkbox" required checked={age} onChange={e => { setAge(e.target.checked); change(e.target.checked && terms) }} className="h-5 w-5 accent-brand"/><span><strong className="text-brand-dark">[필수]</strong> 만 14세 이상이에요</span></label></div>
}

/** 이메일로 인증번호를 보내고 확인해요. fixed가 있으면 그 이메일만 확인해요. */
export function EmailCheck({ store, purpose, first = '', fixed, submit, verified }: { store: Pick<SessionStore, 'sendCode' | 'verifyCode'>; purpose: CodePurpose; first?: string; fixed?: string; submit?: string; verified: (email: string, result: VerifiedEmail) => Promise<void> | void }) {
  const [email, setEmail] = useState(fixed ?? first), [sent, setSent] = useState(''), [code, setCode] = useState(''), [wait, setWait] = useState(0)
  const { pending, error, run } = useAction()
  useEffect(() => { if (!wait) return; const timer = window.setTimeout(() => setWait(wait - 1), 1000); return () => window.clearTimeout(timer) }, [wait])
  const send = () => void run(async () => { const to = email.trim(); await store.sendCode(to, purpose); setSent(to); setCode(''); setWait(60) })
  const check = () => void run(async () => { await verified(sent, await store.verifyCode(sent, purpose, code)) })
  if (!sent) return <form className="grid gap-4" onSubmit={e => { e.preventDefault(); send() }}>
    {fixed ? <p className="text-[15px]">인증번호 받을 이메일 <strong className="break-all">{fixed}</strong></p> : <label className={label}>이메일<input required type="email" maxLength={255} autoComplete="username" className={input} placeholder="name@example.com" value={email} onChange={e => setEmail(e.target.value)}/></label>}
    <Problem text={error}/><div className="grid"><Button type="submit" disabled={pending}>{pending ? '보내는 중' : '인증번호 받기'}</Button></div></form>
  return <form className="grid gap-4" onSubmit={e => { e.preventDefault(); check() }}>
    <p role="status" className="text-[15px] text-muted"><strong className="break-all text-ink">{sent}</strong>로 인증번호를 보냈어요. 5분 안에 적어 주세요. 메일이 없으면 스팸함도 확인해 주세요.</p>
    <label className={label}>인증번호<input required autoFocus inputMode="numeric" autoComplete="one-time-code" pattern="[0-9]{6}" maxLength={6} title="숫자 6자리" placeholder="숫자 6자리" className={`${input} text-lg tracking-[.2em] tabular-nums`} value={code} onChange={e => setCode(e.target.value.replace(/\D/g, ''))}/></label>
    <Problem text={error}/>
    <div className="grid gap-1"><Button type="submit" kind={purpose === 'WITHDRAW' ? 'danger' : 'primary'} disabled={pending || code.length !== 6}>{submit ?? '확인'}</Button><div className="grid justify-items-center gap-1"><Button kind="ghost" disabled={pending || wait > 0} onClick={send}>{wait > 0 ? `다시 보내기 (${wait}초)` : '다시 보내기'}</Button>{!fixed && <Button kind="ghost" onClick={() => setSent('')}>이메일 바꾸기</Button>}</div></div></form>
}

function SignUp({ store, role, setRole, enter, login, reset, kakao }: { store: SessionStore; role: SignRole; setRole: (role: SignRole) => void; enter: Enter; login: (email: string) => void; reset: (email: string) => void; kakao: () => void }) {
  const [checked, setChecked] = useState<VerifiedEmail & { email: string }>(), [name, setName] = useState(''), [password, setPassword] = useState(''), [agreed, setAgreed] = useState(false)
  const { pending, error, setError, run } = useAction()
  if (!checked) return <><Heading title="회원가입" desc="쓰고 있는 이메일인지 먼저 확인할게요."/><div className="mt-6"><EmailCheck store={store} purpose="SIGNUP" verified={(email, result) => { setChecked({ email, ...result }); if (result.account) setRole(result.account.role) }}/></div></>
  const { account, email, token } = checked
  if (account) return <><Heading title="이미 존재하는 계정이에요" desc={<><strong className="break-all text-ink">{email}</strong>로 가입한 {roleNames[account.role]} 계정이 있어요.</>}/>
    <div className="mt-6 grid gap-2">{account.hasPassword && <Button onClick={() => login(email)}>로그인하기</Button>}{account.kakaoLinked && store.kakao.enabled && <button type="button" onClick={kakao} className={kakaoButton}><KakaoMark/>카카오로 로그인</button>}<Button kind="secondary" onClick={() => reset(email)}>비밀번호 새로 정하기</Button><Button kind="ghost" onClick={() => setChecked(undefined)}>다른 이메일로 가입</Button></div></>
  function submit() {
    const problem = passwordProblem(password)
    if (problem) { setError(problem); return }
    void run(async () => enter(await store.signUp({ role, token, name: name.trim(), password })))
  }
  return <><Heading title="회원가입" desc={<><strong className="break-all text-ink">{email}</strong> 확인했어요.</>}/>
    <form className="mt-6 grid gap-4" onSubmit={e => { e.preventDefault(); submit() }}><RoleTabs role={role} change={setRole}/>
      {role === 'TRAINER' && <p className="text-[15px] text-muted">트레이너는 가입한 뒤 신청서를 내고 승인을 받으면 회원에게 보여요.</p>}
      <input type="hidden" autoComplete="username" value={email}/>
      <label className={label}>이름<input required maxLength={50} autoComplete="name" className={input} placeholder="표시할 이름" value={name} onChange={e => setName(e.target.value)}/></label>
      <NewPassword title="비밀번호" value={password} change={setPassword}/><Agreements agreed={agreed} change={setAgreed}/><Problem text={error}/>
      <div className="grid gap-1"><Button type="submit" disabled={pending || !agreed || !name.trim()}>{pending ? '가입하는 중' : '가입하기'}</Button><Button kind="ghost" onClick={() => { setError(''); setChecked(undefined) }}>이메일 다시 확인하기</Button></div></form></>
}

function ResetPassword({ store, first, enter }: { store: SessionStore; first: string; enter: Enter }) {
  const [token, setToken] = useState(''), [password, setPassword] = useState('')
  const { pending, error, setError, run } = useAction()
  function submit() {
    const problem = passwordProblem(password)
    if (problem) { setError(problem); return }
    void run(async () => enter(await store.resetPassword(token, password)))
  }
  if (!token) return <><Heading title="비밀번호 새로 정하기" desc="가입한 이메일로 인증번호를 보내 드려요. 가입하지 않은 이메일이면 메일이 가지 않아요."/><div className="mt-6"><EmailCheck store={store} purpose="PASSWORD_RESET" first={first} verified={(_, result) => setToken(result.token)}/></div></>
  return <><Heading title="비밀번호 새로 정하기" desc="바꾸면 다른 기기에서는 로그아웃돼요."/>
    <form className="mt-6 grid gap-4" onSubmit={e => { e.preventDefault(); submit() }}><NewPassword title="새 비밀번호" value={password} change={setPassword}/><Problem text={error}/><div className="grid gap-1"><Button type="submit" disabled={pending}>{pending ? '바꾸는 중' : '바꾸고 로그인'}</Button><Button kind="ghost" onClick={() => { setError(''); setToken('') }}>이메일 다시 확인하기</Button></div></form></>
}

/** 카카오로 확인한 뒤 기존 계정에 연결해요. token이 있으면 이미 이메일을 확인한 거예요. */
function KakaoLink({ store, step, token, enter }: { store: SessionStore; step: KakaoStep; token?: string; enter: Enter }) {
  const [password, setPassword] = useState(''), [byCode, setByCode] = useState(false)
  const { pending, error, run } = useAction()
  const link = async (proof: { password?: string; token?: string }) => enter(await store.kakao.link({ role: step.role, ticket: step.ticket, ...proof }))
  return <><Heading title="이미 가입한 계정이 있어요" desc={<><strong className="break-all text-ink">{step.email}</strong> {roleNames[step.role]} 계정에 카카오를 연결하면 다음부터 카카오로 바로 로그인해요.</>}/>
    <div className="mt-6 grid gap-4">{token ? <><Problem text={error}/><Button disabled={pending} onClick={() => void run(() => link({ token }))}>{pending ? '연결하는 중' : '카카오 연결하기'}</Button></>
      : byCode ? <EmailCheck store={store} purpose="SIGNUP" fixed={step.email} verified={(_, result) => link({ token: result.token })}/>
      : <form className="grid gap-4" onSubmit={e => { e.preventDefault(); void run(() => link({ password })) }}><input type="hidden" autoComplete="username" value={step.email}/><label className={label}>이 계정의 비밀번호<input required type="password" autoComplete="current-password" className={input} value={password} onChange={e => setPassword(e.target.value)}/></label><Problem text={error}/><div className="grid"><Button type="submit" disabled={pending}>{pending ? '연결하는 중' : '카카오 연결하기'}</Button></div></form>}
      {!token && <Button kind="ghost" onClick={() => setByCode(!byCode)}>{byCode ? '비밀번호로 확인하기' : '비밀번호 대신 인증번호로 확인하기'}</Button>}</div></>
}
function KakaoSignUp({ store, step, enter }: { store: SessionStore; step: KakaoStep; enter: Enter }) {
  const [checked, setChecked] = useState<VerifiedEmail & { email: string }>(), [role, setRole] = useState(step.role), [name, setName] = useState(step.name), [agreed, setAgreed] = useState(false)
  const { pending, error, run } = useAction()
  const email = step.email ?? checked?.email
  if (!email) return <><Heading title="이메일을 확인해 주세요" desc="카카오에서 이메일을 받지 못했어요. 쓰고 있는 이메일을 알려 주세요."/><div className="mt-6"><EmailCheck store={store} purpose="SIGNUP" verified={(found, result) => setChecked({ email: found, ...result })}/></div></>
  if (checked?.account) return <KakaoLink store={store} step={{ ...step, email, role: checked.account.role }} token={checked.token} enter={enter}/>
  return <><Heading title="카카오로 가입하기" desc={<><strong className="break-all text-ink">{email}</strong>로 가입해요.</>}/>
    <form className="mt-6 grid gap-4" onSubmit={e => { e.preventDefault(); void run(async () => enter(await store.kakao.signUp({ role, ticket: step.ticket, token: checked?.token, name: name.trim() }))) }}><RoleTabs role={role} change={setRole}/>
      {role === 'TRAINER' && <p className="text-[15px] text-muted">트레이너는 가입한 뒤 신청서를 내고 승인을 받으면 회원에게 보여요.</p>}
      <label className={label}>이름<input required maxLength={50} autoComplete="name" className={input} placeholder="표시할 이름" value={name} onChange={e => setName(e.target.value)}/></label>
      <Agreements agreed={agreed} change={setAgreed}/><Problem text={error}/><div className="grid"><Button type="submit" disabled={pending || !agreed || !name.trim()}>{pending ? '가입하는 중' : '가입하기'}</Button></div></form></>
}

/** back은 로그인한 뒤 돌아갈 화면이에요. 카카오로 다녀와도 이어지게 넘겨요. */
export function Auth({ store, notice, back, enter, signOut }: { store: SessionStore; notice: string; back?: string; enter: Enter; signOut: () => void }) {
  const { user, kakao } = store
  const [view, setView] = useState<'login' | 'signup' | 'reset'>('login'), [role, setRole] = useState<SignRole>(kakao.returned?.role ?? 'MEMBER'), [step, setStep] = useState<KakaoStep>()
  const [email, setEmail] = useState(''), [password, setPassword] = useState(''), [agreed, setAgreed] = useState(false)
  const { pending, error, setError, run } = useAction()
  const arrived = useAction(setError), returning = !!kakao.returned
  // 카카오에서 돌아왔으면 이어서 로그인해요.
  useEffect(() => {
    const returned = kakao.returned
    if (returned) void arrived.run(async () => { const { member, step: next } = await kakao.finish(returned); if (member) enter(member); else setStep(next) })
  }, [])
  const open = (next: typeof view) => { setError(''); setPassword(''); setView(next) }
  const startKakao = () => kakao.start(role, back)

  if (returning) return <div className={card}><p role="status" className="py-10 text-center text-[15px] text-muted">카카오 로그인을 확인하는 중이에요.</p></div>
  if (step) return <div className={card}>{step.link ? <KakaoLink store={store} step={step} enter={enter}/> : <KakaoSignUp store={store} step={step} enter={enter}/>}<div className="mt-2 grid"><Button kind="ghost" onClick={() => setStep(undefined)}>처음으로</Button></div></div>
  if (view !== 'login') return <div className={card}>
    {view === 'signup' ? <SignUp store={store} role={role} setRole={setRole} enter={enter} login={found => { setEmail(found); open('login') }} reset={found => { setEmail(found); open('reset') }} kakao={startKakao}/> : <ResetPassword store={store} first={email} enter={enter}/>}
    <div className="mt-2 grid"><Button kind="ghost" onClick={() => open('login')}>로그인으로 돌아가기</Button></div></div>
  return <div className={card}><Heading title="로그인"/>{notice && <Notice>{notice}</Notice>}{user && <div className="mt-3 flex flex-wrap items-center justify-between gap-2"><p className="text-[15px] text-muted">{user.name}님으로 로그인했어요.</p><Button kind="ghost" onClick={signOut}>로그아웃</Button></div>}
    <form className="mt-6 grid gap-4" onSubmit={e => { e.preventDefault(); void run(async () => enter(await store.signIn({ email, password, role }))) }}><RoleTabs role={role} change={setRole}/>
      <label className={label}>이메일<input required type="email" autoComplete="username" className={input} placeholder="name@example.com" value={email} onChange={e => setEmail(e.target.value)}/></label>
      <label className={label}>비밀번호<input required type="password" autoComplete="current-password" className={input} value={password} onChange={e => setPassword(e.target.value)}/></label>
      <Problem text={error}/><Consent agreed={agreed} change={setAgreed}/>
      <div className="grid gap-1"><Button type="submit" disabled={pending || !agreed}>{pending ? '로그인 중' : '로그인'}</Button><div className="flex flex-wrap justify-center"><Button kind="ghost" onClick={() => open('signup')}>회원가입</Button><Button kind="ghost" onClick={() => open('reset')}>비밀번호를 잊었어요</Button></div></div></form>
    {kakao.enabled && <><div className="mt-3 flex items-center gap-3 text-[13px] text-muted before:h-px before:flex-1 before:bg-line after:h-px after:flex-1 after:bg-line">또는</div>
      <button type="button" disabled={pending} onClick={startKakao} className={`${kakaoButton} mt-4`}><KakaoMark/>카카오로 계속하기</button></>}
  </div>
}

/** 관리자 로그인. 어디에도 링크가 없고 #admin 주소로만 들어와요. 권한은 서버가 확인해요. */
export function AdminLogin({ store, enter }: { store: SessionStore; enter: Enter }) {
  const [email, setEmail] = useState(''), [password, setPassword] = useState('')
  const { pending, error, run } = useAction()
  return <div className={card}><Heading title="관리자 로그인" desc="이 탭을 닫으면 로그아웃돼요."/>{store.notice && <Notice>{store.notice}</Notice>}
    <form className="mt-6 grid gap-4" onSubmit={e => { e.preventDefault(); void run(async () => enter(await store.signInAdmin({ email, password }))) }}>
      <label className={label}>이메일<input required type="email" autoComplete="username" className={input} value={email} onChange={e => setEmail(e.target.value)}/></label>
      <label className={label}>비밀번호<input required type="password" autoComplete="current-password" className={input} value={password} onChange={e => setPassword(e.target.value)}/></label>
      <Problem text={error}/><div className="grid"><Button type="submit" disabled={pending}>{pending ? '로그인 중' : '로그인'}</Button></div></form></div>
}
