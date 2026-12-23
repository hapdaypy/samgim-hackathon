// 모든 화면 맨 아래에 나오는 영역
import { useState } from 'react'
import type { ReactNode } from 'react'
import { GITHUB, INQUIRY_FORM } from './links'
import { PrivacyDialog, TermsDialog } from './policy'
import { CopyEmail, Icon } from './ui'

const policies = ['서비스 이용약관', '개인정보 처리방침'] as const
type Policy = typeof policies[number]

const item = 'inline-flex min-h-11 items-center rounded-lg text-left text-[15px] font-normal text-[#6f7889] hover:text-brand-dark'
function Column({ title, children }: { title: string; children: ReactNode }) {
  return <div className="min-w-0"><h2 className="mb-1 text-[15px] font-extrabold text-ink">{title}</h2><ul>{children}</ul></div>
}

const reduced = () => window.matchMedia('(prefers-reduced-motion: reduce)').matches
function TopButton({ className }: { className: string }) {
  return <button type="button" aria-label="맨 위로" onClick={() => window.scrollTo({ top: 0, behavior: reduced() ? 'auto' : 'smooth' })} className={`h-11 w-11 shrink-0 place-items-center rounded-xl border border-line bg-white text-brand hover:bg-page ${className}`}><Icon name="up" size={22}/></button>
}

/** support는 문의하기를 보여줄지, services는 보는 사람(회원, 트레이너, 관리자)에 맞는 화면 링크예요. */
export function Footer({ services, support, note }: { services: readonly { id: string; label: string }[]; support: boolean; note?: string }) {
  const [policy, setPolicy] = useState<Policy>()
  return <footer className="mb-[64px] border-t border-line bg-white md:mb-0"><div className="mx-auto max-w-[1264px] px-4 pt-8 pb-7 sm:px-8 md:pt-10">
    <div className="grid grid-cols-[minmax(0,1fr)_auto] gap-x-6 gap-y-8 md:grid-cols-[auto_auto_auto_1fr] md:gap-x-20">
      <Column title="서비스">{services.map(s => <li key={s.id}><a href={`#${s.id}`} className={item}>{s.label}</a></li>)}</Column>
      <Column title="정책">{policies.map(p => <li key={p}><button type="button" aria-haspopup="dialog" onClick={() => setPolicy(p)} className={item}>{p}</button></li>)}</Column>
      <Column title="고객지원">{support && <li><a href={INQUIRY_FORM} target="_blank" rel="noreferrer" aria-label="문의하기, 새 창" className={item}>문의하기</a></li>}<li><CopyEmail className={`${item} break-all`}/></li></Column>
      <div className="md:justify-self-end"><h2 className="mb-2 text-[15px] font-extrabold text-ink">팔로우</h2><a href={GITHUB} target="_blank" rel="noreferrer" aria-label="FormMate 팀 GitHub, 새 창" className="grid h-11 w-11 place-items-center rounded-xl border border-line hover:bg-page"><Icon name="github" size={21}/></a></div>
    </div>
    <div className="mt-8 grid items-center gap-x-6 gap-y-5 border-t border-line pt-5 md:grid-cols-[1fr_auto_1fr]">
      <p className="flex items-center gap-2.5 text-sm text-muted"><span className="grid h-8 w-8 shrink-0 place-items-center rounded-[9px] bg-brand text-white"><Icon name="logo" size={20}/></span><strong className="text-xl leading-none font-extrabold tracking-[-.06em] text-ink">FormMate<span className="text-brand">.</span></strong><span>운동 자세 코칭 플랫폼</span></p>
      <TopButton className="hidden md:grid"/>
      <div className="flex items-end justify-between gap-4 text-sm text-muted md:justify-end md:text-right"><p>{note && <span className="block">{note}</span>}© 2026 FormMate. All rights reserved.</p><TopButton className="grid md:hidden"/></div>
    </div>
  </div>{policy === '서비스 이용약관' && <TermsDialog close={() => setPolicy(undefined)}/>}{policy === '개인정보 처리방침' && <PrivacyDialog close={() => setPolicy(undefined)}/>}</footer>
}
