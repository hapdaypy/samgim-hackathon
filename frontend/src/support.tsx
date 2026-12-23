// 회원과 트레이너가 쓰는 신고하기 화면. 보낸 내용은 관리자 화면(admin.tsx)에서 처리해요.
import { createContext, useContext, useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { reportReasons } from './admin-model'
import type { NewReport, ReportTarget } from './admin-model'
import { coaches } from './model'
import { Button, errorStyle, field, Icon, useSend } from './ui'

/** 신고 창을 여는 함수. 신고를 받을 수 없는 서버 모드에서는 없어서 버튼도 보이지 않아요. */
export const ReportContext = createContext<((target: ReportTarget) => void) | undefined>(undefined)
const targetName = (t: ReportTarget) => t.coach !== undefined ? `${coaches[t.coach].name} 코치` : `${t.member} 회원`

export function ReportButton(target: ReportTarget) {
  const open = useContext(ReportContext)
  return open ? <button type="button" onClick={() => open(target)} className="inline-flex min-h-11 shrink-0 items-center gap-1.5 rounded-xl px-2.5 text-sm font-semibold text-muted hover:bg-page hover:text-[#b92531]"><Icon name="flag" size={16}/><span className="sr-only">{targetName(target)} </span>신고</button> : null
}

export function ReportDialog({ target, close, submit }: { target: ReportTarget; close: () => void; submit: (values: NewReport) => Promise<void> }) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [reason, setReason] = useState(''), [detail, setDetail] = useState(''), [sent, setSent] = useState(false)
  const { pending, error, send } = useSend()
  const name = targetName(target), other = reason === '기타'
  useEffect(() => { const el = dialog.current; if (el && !el.open) el.showModal(); document.body.style.overflow = 'hidden'; return () => { document.body.style.overflow = ''; el?.close() } }, [])
  function report(e: FormEvent) { e.preventDefault(); if (reason && (!other || detail.trim())) void send(async () => { await submit({ ...target, reason, detail: detail.trim() }); setSent(true) }) }
  return <dialog ref={dialog} aria-labelledby="report-title" onCancel={e => { e.preventDefault(); close() }} onClick={e => { if (e.target === e.currentTarget) close() }} className="coach-picker mx-auto mt-auto mb-0 max-h-[92dvh] w-full max-w-none overflow-y-auto rounded-t-[24px] bg-white text-ink md:my-auto md:max-w-[460px] md:rounded-[24px]">
    {sent ? <div role="status" className="grid justify-items-center gap-4 px-6 py-10 text-center"><span className="grid h-16 w-16 place-items-center rounded-full bg-[#16a978] text-white"><Icon name="check" size={34}/></span><div><h2 id="report-title" className="text-2xl font-extrabold tracking-[-.04em]">신고를 보냈어요</h2><p className="mt-2 text-[15px] text-muted">관리자가 내용을 확인하고 처리할게요.</p></div><Button onClick={close}>확인</Button></div>
    : <form onSubmit={report} className="px-5 pt-5 pb-[max(20px,env(safe-area-inset-bottom))] md:p-7">
      <h2 id="report-title" className="text-2xl font-extrabold tracking-[-.035em]">{name} 신고하기</h2><p className="mt-1.5 text-[15px] text-muted">누가 신고했는지는 관리자만 볼 수 있어요.</p>
      <fieldset className="mt-5"><legend className="mb-1 text-[15px] font-bold">신고 사유</legend>{reportReasons[target.coach !== undefined ? '트레이너' : '회원'].map(x => <label key={x} className="flex min-h-11 cursor-pointer items-center gap-3 text-[15px]"><input type="radio" name="report-reason" required checked={reason === x} onChange={() => setReason(x)} className="h-5 w-5 accent-brand"/>{x}</label>)}</fieldset>
      <label className="mt-4 block text-[15px] font-bold">자세한 내용 {!other && <span className="font-normal text-muted">선택</span>}<textarea required={other} rows={3} maxLength={500} value={detail} onChange={e => setDetail(e.target.value)} placeholder="언제, 어떤 일이 있었는지 적어 주세요." className={`${field} mt-2 block resize-y text-[15px] font-normal`}/></label>
      {error && <p role="alert" className={`mt-3 ${errorStyle}`}>{error}</p>}
      <div className="mt-6 grid grid-cols-2 gap-2"><Button kind="secondary" onClick={close}>취소</Button><Button kind="danger" type="submit" disabled={pending || !reason || (other && !detail.trim())}>신고 보내기</Button></div>
    </form>}
  </dialog>
}
