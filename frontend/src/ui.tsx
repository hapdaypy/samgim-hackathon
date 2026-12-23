// 여러 화면이 함께 쓰는 조각
import { useEffect, useState } from 'react'
import type { ReactNode } from 'react'
import { coaches } from './model'
import { EMAIL } from './links'
import { ApiError } from './server/api'

const paths = {
  up: 'M12 19V5m-7 7 7-7 7 7', github: 'M9 19c-5 1.5-5-2.5-7-3m14 6v-3.87a3.37 3.37 0 0 0-.94-2.61c3.14-.35 6.44-1.54 6.44-7A5.44 5.44 0 0 0 20 4.77 5.07 5.07 0 0 0 19.91 1S18.73.65 16 2.48a13.38 13.38 0 0 0-7 0C6.27.65 5.09 1 5.09 1A5.07 5.07 0 0 0 5 4.77a5.44 5.44 0 0 0-1.5 3.78c0 5.42 3.3 6.61 6.44 7A3.37 3.37 0 0 0 9 18.13V22',
  home: 'm3 10 9-7 9 7v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1z M9 21v-7h6v7',
  scan: 'M8 3H5a2 2 0 0 0-2 2v3m13-5h3a2 2 0 0 1 2 2v3m0 8v3a2 2 0 0 1-2 2h-3M3 16v3a2 2 0 0 0 2 2h3M3 12h4l2-4 4 8 2-4h6',
  video: 'M15 8l6-3v14l-6-3M3 5h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H3a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2Z',
  chat: 'M21 11.5a8.5 8.5 0 0 1-8.5 8.5H4l1.6-3.4A8.5 8.5 0 1 1 21 11.5Z M8 11h8m-8 4h5',
  people: 'M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2m20 0v-2a4 4 0 0 0-3-4M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8Zm8-8a4 4 0 0 1 0 8',
  user: 'M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2m8-10a4 4 0 1 0 0-8 4 4 0 0 0 0 8Z',
  arrow: 'M4 12h15m-6-6 6 6-6 6', chevron:'m9 18 6-6-6-6', back:'m15 18-6-6 6-6', down:'m6 9 6 6 6-6',
  spark:'M12 2c0 6-4 10-10 10 6 0 10 4 10 10 0-6 4-10 10-10-6 0-10-4-10-10Z', star:'m12 2 3 6 7 1-5 5 1 7-6-3-6 3 1-7-5-5 7-1z', clock:'M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0Zm-10-6v6l4 2',
  lock:'M6 11h12a1 1 0 0 1 1 1v8a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1v-8a1 1 0 0 1 1-1Zm2 0V7a4 4 0 0 1 8 0v4', plus:'M12 5v14M5 12h14', minus:'M5 12h14', search:'M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14Zm5-2 5 5',
  chart:'M3 3v18h18M7 15l4-4 4 2 5-6', bolt:'m13 2-9 12h7l-1 8 10-12h-7z',
  bar:'M6 5v14m12-14v14M3 8v8m18-8v8M6 12h12', flag:'M5 22V3m0 2c5-5 9 5 15 0v11c-6 5-10-5-15 0',
  coin:'M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0Zm-7.2 2.8a4 4 0 1 1 0-5.6',
  upload:'M12 16V3m-5 5 5-5 5 5M3 16v4a1 1 0 0 0 1 1h16a1 1 0 0 0 1-1v-4', check:'m4 12 5 5L20 6', close:'m6 6 12 12M18 6 6 18',
  info:'M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0Zm-10-1v6m0-10h.01', play:'m8 4 13 8-13 8z', pause:'M9 5v14m6-14v14',
  mic:'M9 5a3 3 0 0 1 6 0v7a3 3 0 0 1-6 0zm-4 6v1a7 7 0 0 0 14 0v-1m-7 8v3', flip:'M20 7H4m4-4L4 7l4 4m-4 6h16m-4-4 4 4-4 4',
  monitor:'M3 4h18v13H3zm9 13v4m-4 0h8', phone:'M3 15v-3c4-6 14-6 18 0v3l-5 1-1-4H9l-1 4z', send:'m22 2-7 20-4-9-9-4zm0 0L11 13',
  inbox:'M3 4h18v16H3zm0 10h5l2 3h4l2-3h5', alarm:'M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9m-8 12a2 2 0 0 0 4 0',
}
export type IconName = keyof typeof paths
export function Icon({ name, size = 22, className = '' }: { name: IconName; size?: number; className?: string }) {
  return <svg className={className} width={size} height={size} viewBox="0 0 24 24" fill={name==='star'?'currentColor':'none'} stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={paths[name]} /></svg>
}
export const dateText = (iso: string) => new Intl.DateTimeFormat('ko-KR', { timeZone: 'Asia/Seoul', month: 'long', day: 'numeric' }).format(new Date(iso))
export const section = 'rounded-2xl border border-line bg-white '
export const field = 'min-h-11 w-full rounded-xl border border-line bg-white px-3 py-2 text-sm'
export function Button({children, onClick, kind = 'primary', type = 'button', disabled, pressed}: {children: ReactNode; onClick?: () => void; kind?: 'primary' | 'secondary' | 'ghost' | 'danger'; type?: 'button' | 'submit'; disabled?: boolean; pressed?: boolean}) {
  const colors = {primary:'bg-brand text-white hover:bg-brand-dark', secondary:'border border-line bg-white text-ink hover:bg-page', ghost:'text-brand-dark hover:bg-[#edf2ff]', danger:'bg-[#b92531] text-white hover:bg-[#9b1f29]'}
  return <button type={type} disabled={disabled} aria-pressed={pressed} onClick={onClick} className={`inline-flex min-h-11 items-center justify-center gap-2 rounded-xl px-4 py-2 text-sm font-bold transition disabled:cursor-not-allowed disabled:bg-[#e9edf4] disabled:text-muted ${colors[kind]}`}>{children}</button>
}
export function Title({title, desc, children}: {title: string; desc?: string; children?: ReactNode}) {
  return <div className="mb-7 flex flex-wrap items-end justify-between gap-4 app:max-md:mb-5 app:max-md:gap-3"><div><h1 className="text-[30px] font-extrabold tracking-[-.04em] sm:text-[36px] app:max-md:text-[25px]">{title}</h1>{desc && <p className="mt-1.5 text-base text-muted app:max-md:mt-1 app:max-md:text-[15px]">{desc}</p>}</div>{children}</div>
}
export function SectionTitle({title, action, onClick}: {title: string; action?: string; onClick?: () => void}) {
  return <div className="mb-3 flex min-h-11 items-center justify-between gap-2"><h2 className="text-[22px] font-extrabold tracking-[-.035em]">{title}</h2>{action && <button onClick={onClick} className="inline-flex min-h-11 shrink-0 items-center gap-1 text-sm font-semibold text-muted hover:text-brand-dark">{action}<Icon name="chevron" size={15}/></button>}</div>
}
export function Status({value}: {value: string}) {
  const good = ['온라인','좋음','완료','연결 안정','측정 완료','답변 도착','준비 완료','균형','수락함','지금 가능','통화함','처리함','승인됨','이용 중'].includes(value)
  const warn = ['주의','통화 중','검토 중','피드백 대기','약간 치우침','수락 대기','새 요청','종료 제안','코치 답 대기','회원 답 대기','처리 전','승인 대기'].includes(value)
  const bad = ['뚜렷하게 치우침','잠김','결제 실패','반려됨'].includes(value)
  return <span className={`inline-flex shrink-0 items-center gap-1.5 whitespace-nowrap text-[13px] font-semibold ${good ? 'text-[#087653]' : warn ? 'text-[#845000]' : bad ? 'text-[#b92531]' : 'text-muted'}`}><span aria-hidden="true" className={`h-2 w-2 rounded-full ${good ? 'bg-[#16a978]' : warn ? 'bg-[#eda12a]' : bad ? 'bg-[#e5484d]' : 'bg-[#b4bdcc]'}`}/>{value}</span>
}
export function Avatar({id, photo, size = 'h-12 w-12'}: {id:number; photo?:string; size?:string}) {
  const [failed, setFailed] = useState('')
  const src=photo??coaches[id]?.photoUrl??''
  return <span className={`relative grid shrink-0 place-items-center overflow-hidden rounded-full bg-[#eaf0ff] text-brand-dark ${size}`}><Icon name="user"/>{src && failed!==src && <img src={src} alt="" onError={() => setFailed(src)} className="absolute inset-0 h-full w-full object-cover"/>}</span>
}
export function Empty({text}: {text:string}) { return <div className={`${section} grid min-h-32 place-content-center gap-2 p-6 text-center text-[15px] text-muted`}><Icon name="inbox" className="mx-auto text-brand"/>{text}</div> }
export function ago(iso:string) {
  const minutes=Math.max(0,Math.floor((Date.now()-new Date(iso).getTime())/60000))
  return minutes<1?'방금':minutes<60?`${minutes}분 전`:minutes<1440?`${Math.floor(minutes/60)}시간 전`:`${Math.floor(minutes/1440)}일 전`
}
export function MemberBadge({name,size='h-12 w-12'}: {name:string;size?:string}) {
  return <span aria-hidden="true" className={`grid shrink-0 place-items-center rounded-full bg-[#dde5f7] font-extrabold text-brand-dark ${size}`}>{name.includes(' ')?name.slice(0,2):name.slice(-2)}</span>
}
const errorText = (e: unknown) => e instanceof ApiError ? e.message : '처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.'
export const errorStyle = 'text-sm font-semibold text-[#b92531]'

export function useSend() {
  const [pending, setPending] = useState(false), [error, setError] = useState('')
  async function send(job: () => Promise<void>) {
    if (pending) return
    setPending(true); setError('')
    try { await job() } catch (e) { setError(errorText(e)) } finally { setPending(false) }
  }
  return { pending, error, send }
}
export function Chip({ on, onClick, children }: { on: boolean; onClick: () => void; children: ReactNode }) {
  return <button type="button" aria-pressed={on} onClick={onClick} className={`min-h-11 rounded-full px-4 text-[15px] font-bold ${on ? 'bg-ink text-white' : 'border border-line hover:bg-page'}`}>{children}</button>
}
/** 프로필 사진으로 쓸 수 없는 파일이면 이유를 돌려줘요. */
export const photoProblem = (file: File) => !/^image\/(jpeg|png|webp)$/.test(file.type) ? 'JPG, PNG, WebP 사진만 올릴 수 있어요.' : file.size > 5 * 1024 * 1024 ? '5MB 이하 사진을 골라 주세요.' : ''

async function copyText(text: string, near: HTMLElement) {
  try { await navigator.clipboard.writeText(text); return true } catch { /* https가 아니면 막혀 있어서 아래 방법으로 복사해요. */ }
  // 창이 열려 있으면 창 밖은 고를 수 없어서 누른 버튼 옆에 잠깐 넣어요.
  const box = document.createElement('textarea')
  box.value = text; box.readOnly = true; box.style.cssText = 'position:fixed;top:0;left:0;opacity:0'
  near.after(box); box.select()
  try { return document.execCommand('copy') } catch { return false } finally { box.remove(); near.focus({ preventScroll: true }) }
}
/** 누르면 text를 복사해요. */
export function CopyText({ text, className }: { text: string; className: string }) {
  const [result, setResult] = useState<{ ok: boolean }>()
  useEffect(() => { if (!result) return; const timer = window.setTimeout(() => setResult(undefined), 2000); return () => window.clearTimeout(timer) }, [result])
  return <span className="relative inline-block"><button type="button" aria-label={`${text} 복사`} onClick={async e => { const ok = await copyText(text, e.currentTarget); setResult({ ok }) }} className={className}>{text}</button>
    <span role="status" className="pointer-events-none absolute bottom-full left-0 z-10 mb-1 whitespace-nowrap">{result && <span className="flex items-center gap-1.5 rounded-lg bg-ink px-3 py-1.5 text-[13px] font-bold text-white">{result.ok ? <><Icon name="check" size={15}/>복사했어요</> : '복사하지 못했어요'}</span>}</span></span>
}
export const CopyEmail = ({ className }: { className: string }) => <CopyText text={EMAIL} className={className}/>
/** 옆에 항상 FormMate 글자나 이름표가 있어서 그림은 읽지 않아요. */
export const Logo = ({ className }: { className: string }) => <img src="/logo.webp" alt="" width={192} height={162} className={`w-auto shrink-0 ${className}`}/>
