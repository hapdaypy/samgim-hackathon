// 로그인한 사람의 계정 메뉴(약관, 개인정보 처리방침, 탈퇴)와 탈퇴 화면. docs/api/08-account.md의 탈퇴
import { useState } from 'react'
import { EmailCheck } from './auth'
import { PrivacyDialog, TermsDialog } from './policy'
import type { Account, SignRole } from './store'
import { Button, errorStyle, field, Icon, section, SectionTitle, Title } from './ui'
import { useAction } from './use-action'
import { deletedItems, keptItems } from './withdraw-info'

const row = 'flex min-h-14 w-full items-center justify-between gap-3 px-5 py-3 text-left text-[15px] font-semibold hover:bg-page'
const MENU = 'account-menu'
/** 계정 메뉴는 긴 화면의 맨 아래에 있어서 위에서 바로 갈 수 있게 해요. */
export const AccountButton = () => <Button kind="secondary" onClick={() => document.getElementById(MENU)?.scrollIntoView({ block: 'center', behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' })}>계정 관리</Button>
/** 앱에는 맨 아래 사이트 정보가 없어서 약관과 처리방침을 여기서 볼 수 있어야 해요. */
export function AccountMenu({ withdraw }: { withdraw: () => void }) {
  const [reading, setReading] = useState<'terms' | 'privacy'>()
  return <section id={MENU} className="mt-9"><SectionTitle title="계정"/><div className={`${section} divide-y divide-line overflow-hidden`}>
    <button type="button" aria-haspopup="dialog" onClick={() => setReading('terms')} className={row}>서비스 이용약관<Icon name="chevron" size={18} className="text-muted"/></button>
    <button type="button" aria-haspopup="dialog" onClick={() => setReading('privacy')} className={row}>개인정보 처리방침<Icon name="chevron" size={18} className="text-muted"/></button>
    <button type="button" onClick={withdraw} className={`${row} text-[#b92531]`}>회원 탈퇴<Icon name="chevron" size={18}/></button>
  </div>{reading === 'terms' && <TermsDialog close={() => setReading(undefined)}/>}{reading === 'privacy' && <PrivacyDialog close={() => setReading(undefined)}/>}</section>
}

type Proof = { password: string } | { token: string }
export function Withdraw({ account, role, store, back, done }: { account: Account; role: SignRole; store: Parameters<typeof EmailCheck>[0]['store'] & { withdraw(proof: Proof): Promise<void> }; back: () => void; done: () => void }) {
  const [understood, setUnderstood] = useState(false), [password, setPassword] = useState(''), [byCode, setByCode] = useState(!account.hasPassword)
  const { pending, error, run } = useAction()
  const leave = async (proof: Proof) => { await store.withdraw(proof); done() }
  return <div className="mx-auto max-w-2xl"><div className="-ml-4"><Button kind="ghost" onClick={back}><Icon name="back" size={17}/>돌아가기</Button></div>
    <Title title="회원 탈퇴" desc="탈퇴하면 되돌릴 수 없어요. 아래 내용을 먼저 확인해 주세요."/>
    <section className={`${section} p-5 sm:p-7`}><h2 className="text-lg font-extrabold">바로 지워져요</h2><ul className="mt-2 grid list-disc gap-1.5 pl-5 text-[15px]">{deletedItems[role].map(x => <li key={x}>{x}</li>)}</ul>
      <h2 className="mt-6 text-lg font-extrabold">남을 수 있어요</h2><ul className="mt-2 grid list-disc gap-1.5 pl-5 text-[15px] text-muted">{keptItems[role].map(x => <li key={x}>{x}</li>)}</ul></section>
    <section className={`${section} mt-5 grid gap-4 p-5 sm:p-7`}><label className="flex min-h-11 cursor-pointer items-center gap-3 text-[15px] font-semibold"><input type="checkbox" checked={understood} onChange={e => setUnderstood(e.target.checked)} className="h-5 w-5 shrink-0 accent-brand"/>모두 지워지고 되돌릴 수 없다는 것을 확인했어요</label>
      {understood && (byCode
        ? <EmailCheck store={store} purpose="WITHDRAW" fixed={account.email} submit="확인하고 탈퇴하기" verified={(_, { token }) => leave({ token })}/>
        : <form className="grid gap-4" onSubmit={e => { e.preventDefault(); void run(() => leave({ password })) }}><input type="hidden" autoComplete="username" value={account.email}/>
          <label className="block text-sm font-bold">비밀번호<input required type="password" autoComplete="current-password" className={`${field} mt-1.5`} value={password} onChange={e => setPassword(e.target.value)}/></label>
          {error && <p role="alert" className={errorStyle}>{error}</p>}<div className="grid"><Button kind="danger" type="submit" disabled={pending || !password}>{pending ? '탈퇴하는 중' : '탈퇴하기'}</Button></div></form>)}
      {understood && account.hasPassword && <Button kind="ghost" disabled={pending} onClick={() => setByCode(!byCode)}>{byCode ? '비밀번호로 확인하기' : '비밀번호 대신 인증번호로 확인하기'}</Button>}</section>
  </div>
}
