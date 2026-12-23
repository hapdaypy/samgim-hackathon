// 크레딧 충전. 지금은 화면만 있어서 실제 돈은 나가지 않아요.
import { createContext, useContext, useEffect, useRef, useState } from 'react'
import { coaches } from './model'
import type { CreditEntry } from './model'
import { Button, dateText, Icon, section, Status, Title } from './ui'

const packages = [5000, 10000, 30000, 50000]
const count = (n: number) => n.toLocaleString('ko-KR')
const won = (credits: number) => `${count(credits)}원`

export type Wallet = { balance: number; entries: CreditEntry[]; charge(credits: number): Promise<void> }
/** 트레이너가 모은 크레딧. pending은 수락했지만 아직 답하지 않은 채팅의 크레딧이에요. */
export type Earnings = { total: number; pending: number; entries: CreditEntry[] }

/** 요청하는 화면에서 남은 크레딧을 보고 충전 창을 열 때 써요. 로그인한 회원이 아니거나 아직 불러오지 못했으면 없어요. */
export const CreditContext = createContext<{ balance: number; open: (need: number) => void } | undefined>(undefined)
/** cost만큼 쓸 수 없으면 모자란 만큼을 알려줘요. */
export function useShortage(cost: number) {
  const credit = useContext(CreditContext), short = credit ? Math.max(0, cost - credit.balance) : 0
  return { short, charge: () => credit?.open(short) }
}
/** 요청 버튼 위에 쓸 크레딧과 남을 크레딧을 알려줘요. upTo는 코치가 정해지기 전이라 최대 금액만 아는 경우예요. */
export function CreditCost({ cost, upTo }: { cost: number; upTo?: boolean }) {
  const credit = useContext(CreditContext), { short } = useShortage(cost)
  if (!credit || !cost) return null
  return <p className={`flex items-start gap-2 rounded-xl p-3.5 text-[15px] ${short ? 'bg-[#fff3dc] text-[#704600]' : 'bg-page'}`}><Icon name="coin" size={19} className="mt-0.5 shrink-0 text-[#b97700]"/><span><strong>{upTo ? `최대 ${count(cost)}크레딧을 써요.` : `${count(cost)}크레딧을 써요.`}</strong> {short ? `지금 ${count(credit.balance)}크레딧이 있어서 ${count(short)}크레딧이 모자라요.` : upTo ? `연결된 코치의 통화 가격만큼만 쓰고, 연결되지 않으면 쓰지 않아요.` : `요청하고 나면 ${count(credit.balance - cost)}크레딧이 남아요.`}</span></p>
}

const methods = ['신용·체크카드', '간편결제', '계좌이체'] as const
type PayResult = 'PAID' | 'FAILED'
/**
 * 결제 회사의 테스트 결제창을 흉내 낸 화면이에요. 카드 번호 같은 결제 정보는 받지 않아요.
 * 진짜 결제창을 붙일 때는 이 컴포넌트를 결제 회사 SDK 호출로 바꾸고, 결제 승인과 크레딧 지급은 서버에서 해야 해요.
 */
function TestPayWindow({ credits, back, finish }: { credits: number; back: () => void; finish: (result: PayResult) => void }) {
  const [method, setMethod] = useState<typeof methods[number]>(methods[0]), [paying, setPaying] = useState<PayResult>()
  const latest = useRef(finish)
  latest.current = finish
  useEffect(() => { if (!paying) return; const timer = window.setTimeout(() => latest.current(paying), 1400); return () => window.clearTimeout(timer) }, [paying])
  return <div>
    <div className="flex min-h-14 items-center gap-2 bg-ink py-1.5 pr-16 pl-2 text-white"><button type="button" onClick={back} disabled={!!paying} aria-label="상품 다시 고르기" className="grid h-11 w-11 place-items-center rounded-xl hover:bg-white/12 disabled:opacity-40"><Icon name="back" size={20}/></button><h2 id="credit-title" tabIndex={-1} className="text-[17px] font-bold outline-none">결제하기</h2><span className="rounded-md bg-[#ffd666] px-2 py-0.5 text-[13px] font-bold text-ink">테스트</span></div>
    <div className="px-5 pt-5 pb-[max(20px,env(safe-area-inset-bottom))] md:px-7 md:pb-7">
      <p className="text-[15px] text-muted">FormMate 크레딧 {count(credits)}개</p><p className="mt-0.5 text-[30px] font-extrabold tracking-[-.04em] tabular-nums">{won(credits)}</p>
      <fieldset disabled={!!paying} className="mt-5"><legend className="mb-2 text-[15px] font-bold">결제 방법</legend><div className="divide-y divide-line rounded-xl border border-line">{methods.map(m => <label key={m} className="flex min-h-13 cursor-pointer items-center gap-3 px-4 text-[15px]"><input type="radio" name="pay-method" checked={method === m} onChange={() => setMethod(m)} className="h-5 w-5 accent-brand"/>{m}</label>)}</div></fieldset>
      <p className="mt-4 rounded-xl bg-[#fff3dc] p-3.5 text-[15px] text-[#704600]">체험용 결제예요. 실제 돈은 나가지 않아요.</p>
      <div className="mt-5 grid gap-1"><Button disabled={!!paying} onClick={() => setPaying('PAID')}><span role="status">{paying ? '결제하는 중' : `${won(credits)} 결제하기`}</span></Button><Button kind="ghost" disabled={!!paying} onClick={() => setPaying('FAILED')}>결제 실패 화면 보기</Button></div>
    </div></div>
}

/** need는 요청하다가 모자란 크레딧이에요. */
export function CreditDialog({ wallet, need, close }: { wallet: Wallet; need: number; close: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [step, setStep] = useState<'PICK' | 'PAY' | 'DONE' | 'FAILED'>('PICK'), [credits, setCredits] = useState<number>()
  useEffect(() => { const el = dialog.current; if (el && !el.open) el.showModal(); const before = document.body.style.overflow; document.body.style.overflow = 'hidden'; return () => { document.body.style.overflow = before; el?.close() } }, [])
  // 내용이 바뀌면 바뀐 제목부터 읽히게 해요.
  useEffect(() => { if (step !== 'PICK') dialog.current?.querySelector<HTMLElement>('#credit-title')?.focus() }, [step])
  async function finish(result: PayResult) {
    if (result === 'FAILED' || credits === undefined) { setStep('FAILED'); return }
    try { await wallet.charge(credits); setStep('DONE') } catch { setStep('FAILED') }
  }
  const body = 'px-5 pt-6 pb-[max(20px,env(safe-area-inset-bottom))] md:p-7'
  return <dialog ref={dialog} aria-labelledby="credit-title" onCancel={e => { e.preventDefault(); close() }} onClick={e => { if (e.target === e.currentTarget) close() }} className="coach-picker mx-auto mt-auto mb-0 max-h-[94dvh] w-full max-w-none overflow-x-hidden overflow-y-auto rounded-t-[24px] bg-white text-ink md:my-auto md:max-w-[440px] md:rounded-[24px]"><div className="relative">
    {step === 'PICK' && <div className={body}><h2 id="credit-title" className="text-2xl font-extrabold tracking-[-.035em]">크레딧 충전</h2>
      <p className="mt-4 flex items-center justify-between rounded-xl bg-page px-4 py-3.5 text-[15px]"><span className="text-muted">내 크레딧</span><strong className="flex items-center gap-1.5 text-xl tabular-nums"><Icon name="coin" size={20} className="text-[#b97700]"/>{count(wallet.balance)}</strong></p>
      {need > 0 && <p className="mt-2 rounded-xl bg-[#fff3dc] px-4 py-3 text-[15px] font-semibold text-[#704600]">요청하려면 {count(need)}크레딧이 더 필요해요.</p>}
      <fieldset className="mt-5"><legend className="mb-2 text-[15px] font-bold">얼마나 충전할까요?</legend><div className="grid grid-cols-2 gap-2">{packages.map(n => <label key={n} className={`cursor-pointer rounded-2xl border-2 p-4 has-[:focus-visible]:ring-2 has-[:focus-visible]:ring-brand has-[:focus-visible]:ring-offset-2 ${credits === n ? 'border-brand bg-[#edf2ff]' : 'border-line hover:bg-page'}`}><input type="radio" name="credit-package" checked={credits === n} onChange={() => setCredits(n)} className="sr-only"/><span className="block text-xl font-extrabold tracking-[-.03em] tabular-nums">{count(n)}크레딧</span><span className="mt-0.5 block text-[15px] text-muted tabular-nums">{won(n)}</span></label>)}</div></fieldset>
      <div className="mt-6 grid"><Button disabled={!credits} onClick={() => setStep('PAY')}>{credits ? `${won(credits)} 결제하기` : '충전할 크레딧을 골라 주세요'}</Button></div><p className="mt-3 text-center text-[13px] text-muted">1크레딧은 1원이에요. 체험용이라 실제 돈은 나가지 않아요.</p></div>}
    {step === 'PAY' && credits && <TestPayWindow credits={credits} back={() => setStep('PICK')} finish={result => void finish(result)}/>}
    {step === 'DONE' && credits && <div className={`${body} grid justify-items-center gap-4 text-center`}><span className="mt-4 grid h-16 w-16 place-items-center rounded-full bg-[#16a978] text-white"><Icon name="check" size={34}/></span><div><h2 id="credit-title" tabIndex={-1} className="text-2xl font-extrabold tracking-[-.04em] outline-none">{count(credits)}크레딧을 충전했어요</h2><p className="mt-2 text-[15px] text-muted">지금 <strong className="text-ink">{count(wallet.balance)}크레딧</strong>이 있어요.</p></div><div className="mt-2 grid w-full"><Button onClick={close}>{need > 0 ? '하던 요청으로 돌아가기' : '확인'}</Button></div></div>}
    {step === 'FAILED' && <div className={`${body} grid justify-items-center gap-4 text-center`}><div className="mt-4"><Status value="결제 실패"/><h2 id="credit-title" tabIndex={-1} className="mt-1 text-2xl font-extrabold tracking-[-.04em] outline-none">결제하지 못했어요</h2><p className="mt-2 text-[15px] text-muted">크레딧은 그대로예요. 다시 시도하거나 다른 결제 방법을 골라 주세요.</p></div><div className="mt-2 grid w-full grid-cols-2 gap-2"><Button kind="secondary" onClick={close}>닫기</Button><Button onClick={() => setStep('PAY')}>다시 시도</Button></div></div>}
    <button type="button" onClick={close} aria-label="닫기" className={`absolute right-3 grid h-11 w-11 place-items-center rounded-xl ${step === 'PAY' ? 'top-1.5 text-white hover:bg-white/12' : 'top-3 text-muted hover:bg-page'}`}><Icon name="close" size={22}/></button>
  </div></dialog>
}

// 좁은 화면에서는 큰 잔액을 8.2만처럼 줄여요. 있는 것보다 많아 보이지 않게 내림해요.
const shortCount = (n: number) => n < 10000 ? count(n) : `${count(Math.floor(n / 1000) / 10)}만`
/** 위쪽 메뉴의 프로필 아이콘 옆 버튼 */
export function CreditButton({ balance, open }: { balance?: number; open: () => void }) {
  return <button type="button" aria-haspopup="dialog" aria-label={balance === undefined ? '크레딧 충전' : `내 크레딧 ${count(balance)}, 충전하기`} onClick={open} className="flex min-h-11 items-center gap-1 rounded-xl px-1.5 text-[15px] font-bold tabular-nums hover:bg-page sm:gap-1.5 sm:px-2.5"><Icon name="coin" size={20} className="text-[#b97700]"/>{balance === undefined ? '충전' : <><span className="sm:hidden">{shortCount(balance)}</span><span className="hidden sm:inline">{count(balance)}</span></>}</button>
}

const kindNames = { CHARGE: '크레딧 충전', CALL: '영상통화', CHAT: '피드백 채팅' }
const FIRST = 5
/** 크레딧 기록 목록. 회원에게는 쓴 크레딧을 빼기로, 트레이너에게는 받은 크레딧을 더하기로 보여줘요. */
function CreditList({ entries, earning, empty }: { entries: CreditEntry[]; earning?: boolean; empty: string }) {
  const [all, setAll] = useState(false)
  if (!entries.length) return <p className="px-5 py-8 text-center text-[15px] text-muted">{empty}</p>
  return <><ul className="divide-y divide-line">{(all ? entries : entries.slice(0, FIRST)).map(e => {
    const plus = earning || e.kind === 'CHARGE', back = e.state === 'REFUNDED'
    const who = e.member ? `${e.member}님` : e.coach !== undefined ? `${coaches[e.coach].name} 코치` : e.kind === 'CALL' ? '바로 매칭' : ''
    const note = back ? '돌려받았어요' : e.state === 'HELD' ? (earning ? '답변하면 쌓여요' : who === '바로 매칭' ? '코치를 찾는 중이에요' : '코치의 답을 기다려요') : ''
    return <li key={e.id} className="flex items-center justify-between gap-4 px-5 py-3.5"><div className="min-w-0"><p className="text-[15px] font-bold break-words">{who ? `${who} ${kindNames[e.kind]}` : kindNames[e.kind]}</p><p className="mt-0.5 text-sm text-muted">{dateText(e.at)}{note && <span className={back ? '' : 'text-[#8a5a00]'}>, {note}</span>}</p></div>
      <strong className={`shrink-0 text-[17px] tabular-nums ${back ? 'text-muted line-through' : e.state === 'HELD' && earning ? 'text-muted' : plus ? 'text-[#087653]' : ''}`}>{plus ? '+' : '−'}{count(e.credits)}</strong></li>
  })}</ul>{entries.length > FIRST && <div className="grid border-t border-line"><Button kind="ghost" onClick={() => setAll(!all)}>{all ? '접기' : `전체 ${count(entries.length)}건 보기`}</Button></div>}</>
}
const amount = (n: number, size = 'text-2xl') => <strong className={`flex items-center gap-2 font-extrabold tracking-[-.03em] tabular-nums ${size}`}><Icon name="coin" size={24} className="text-[#b97700]"/>{count(n)}</strong>
/** 마이페이지의 남은 크레딧. 누르면 사용 이력이 펼쳐져요. */
export function CreditHistory({ wallet }: { wallet: Wallet }) {
  const [shown, setShown] = useState(false)
  return <section aria-label="크레딧" className={`${section} mb-9 overflow-hidden`}><button type="button" aria-expanded={shown} aria-controls="credit-history" onClick={() => setShown(!shown)} className="flex min-h-14 w-full items-center justify-between gap-4 px-5 py-4 text-left hover:bg-page"><span className="text-[15px] font-semibold">내 크레딧</span><span className="flex items-center gap-2">{amount(wallet.balance)}<Icon name="down" size={20} className={`text-muted transition-transform motion-reduce:transition-none ${shown ? 'rotate-180' : ''}`}/></span></button>
    <div id="credit-history" hidden={!shown} className="border-t border-line"><h2 className="px-5 pt-4 pb-1 text-[15px] font-bold text-muted">사용 이력</h2><CreditList entries={wallet.entries} empty="아직 충전하거나 쓴 크레딧이 없어요."/></div></section>
}
/** 트레이너가 모은 크레딧 화면 */
export function EarningsPage({ earnings }: { earnings: Earnings }) {
  return <><Title title="모은 크레딧" desc="채팅은 첫 답변을 보낼 때, 영상통화는 연결될 때 쌓여요."/>
    <div className={`${section} mb-6 grid grid-cols-2 divide-x divide-line`}>{([['지금까지 모은 크레딧', earnings.total], ['답변하면 받을 크레딧', earnings.pending]] as const).map(([label, n]) => <div key={label} className="p-5"><p className="mb-1.5 text-sm font-semibold text-muted">{label}</p>{amount(n, 'text-[28px]')}</div>)}</div>
    <section className={`${section} overflow-hidden`}><h2 className="px-5 pt-5 pb-1 text-lg font-extrabold">적립 이력</h2><CreditList earning entries={earnings.entries} empty="아직 모은 크레딧이 없어요. 요청을 수락하고 답변해 보세요."/></section></>
}
