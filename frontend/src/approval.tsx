// 승인받기 전의 트레이너가 보는 화면
import { TRAINER_FORM } from './links'
import type { Approval } from './admin-model'
import { Button, CopyText, Icon, section, Status, Title } from './ui'

export function ApprovalPage({ approval: { status, code, reason }, openProfile }: { approval: Approval; openProfile: () => void }) {
  const rejected = status === 'REJECTED'
  const steps = [
    { title: '신청 코드 복사하기', body: <><p className="text-[15px] text-muted">폼에 이 코드를 적어야 관리자가 내 계정을 찾을 수 있어요.</p><p className="mt-3"><CopyText text={code} className="min-h-12 rounded-xl border border-line bg-page px-4 text-xl font-extrabold tracking-[.08em] hover:bg-[#e9edf5]"/></p></> },
    { title: rejected ? '신청서 다시 내기' : '신청서 내기', body: <><p className="text-[15px] text-muted">자격증과 경력을 적어 주세요. 구글 로그인이 필요해요.</p><a href={TRAINER_FORM} target="_blank" rel="noreferrer" aria-label="트레이너 신청서 열기, 새 창" className="mt-3 inline-flex min-h-11 items-center gap-2 rounded-xl bg-brand px-4 text-sm font-bold text-white hover:bg-brand-dark">트레이너 신청서 열기<Icon name="arrow" size={17}/></a></> },
    { title: '프로필 채우기', body: <><p className="text-[15px] text-muted">기다리는 동안 소개와 가격을 정해 두면, 승인되자마자 요청을 받을 수 있어요.</p><div className="mt-3"><Button kind="secondary" onClick={openProfile}>프로필 설정</Button></div></> },
  ]
  return <div className="mx-auto max-w-2xl"><Title title={rejected ? '승인이 반려됐어요' : '승인을 기다리고 있어요'} desc="관리자가 자격을 확인하고 승인하면 회원에게 보여요."><Status value={rejected ? '반려됨' : '승인 대기'}/></Title>
    {rejected && reason && <p role="status" className="mb-4 rounded-2xl bg-[#ffecef] p-4 text-[15px] text-[#8f1d27]"><strong className="block">관리자가 남긴 사유</strong>{reason}</p>}
    <ol className={`${section} divide-y divide-line`}>{steps.map((s, i) => <li key={s.title} className="flex gap-4 p-5 sm:p-6"><span aria-hidden="true" className="grid h-8 w-8 shrink-0 place-items-center rounded-full bg-[#edf2ff] font-extrabold text-brand-dark">{i + 1}</span><div className="min-w-0"><h2 className="text-lg font-extrabold tracking-[-.02em]">{s.title}</h2>{s.body}</div></li>)}</ol></div>
}
