// 이용약관과 개인정보처리방침 창, 로그인할 때 받는 동의
import { Fragment, useEffect, useId, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { EMAIL } from './links'
import { terms } from './terms'
import { Button, CopyEmail, Icon } from './ui'

const Mail = () => <CopyEmail className="text-left font-bold break-all text-brand-dark underline underline-offset-2"/>

function Table({ head, rows }: { head: string[]; rows: string[][] }) {
  return <div className="overflow-hidden rounded-xl border border-line"><table className="w-full table-fixed border-collapse text-left text-[13px] leading-normal sm:text-sm">
    <thead className="bg-page"><tr>{head.map(h => <th key={h} scope="col" className="px-2.5 py-2.5 font-bold sm:px-3.5">{h}</th>)}</tr></thead>
    <tbody className="divide-y divide-line border-t border-line">{rows.map(([name, ...cells]) => <tr key={name}><th scope="row" className="px-2.5 py-2.5 align-top font-bold sm:px-3.5">{name}</th>{cells.map(c => <td key={c} className="px-2.5 py-2.5 align-top text-muted sm:px-3.5">{c}</td>)}</tr>)}</tbody>
  </table></div>
}

const articles: { title: string; body: ReactNode }[] = [
  { title: '1. 개인정보의 처리 목적 및 항목', body: <>
    <p>운영팀은 서비스 제공에 필요한 최소한의 개인정보를 처리합니다.</p>
    <Table head={['구분', '처리 목적', '처리 항목']} rows={[
      ['회원가입 및 로그인', '이용자 식별, 계정 관리, 로그인 유지', '회원 식별자, 이메일 주소, 이름 또는 닉네임, 비밀번호(암호화), 카카오 회원번호(카카오로 로그인할 때)'],
      ['운동 자세 측정', '좌우 균형 분석, 측정 기록 제공', '운동 종목, 측정 결과. 측정용 영상은 이용자의 기기에서 분석하고 서버로 보내지 않습니다.'],
      ['AI 피드백', '측정 결과를 설명하는 문장 만들기', '운동 종목, 반복 횟수, 측정 항목별 좌우 치우침의 방향과 정도'],
      ['통증 기록(선택)', '측정 결과와 함께 보기, 트레이너 상담', '통증 부위, 정도, 시점'],
      ['피드백 채팅', '트레이너의 자세 피드백', '메시지, 이용자가 보낸 운동 영상, 첨부한 측정 결과'],
      ['영상통화', '회원과 트레이너의 실시간 코칭', '통화 요청 내용, 통화 시각과 시간. 영상과 음성은 통화 중에만 쓰고 녹화하거나 저장하지 않습니다.'],
      ['크레딧, 리뷰, 신고', '크레딧 관리, 서비스 품질 관리, 신고 처리', '크레딧 충전·사용 이력, 별점과 리뷰, 신고 사유와 신고된 대화'],
      ['트레이너 프로필', '회원에게 트레이너 소개', '프로필 사진, 소개, 자격, 전문 종목, 가격'],
      ['트레이너 등록 신청', '신청자 확인, 자격·경력 심사, 신청 결과 안내', '이름, 전화번호, 보유 자격증 및 지도 경력, 증빙 자료'],
      ['서비스 버그 제보', '오류 확인·수정 및 제보자 문의 응대', '버그 제목, 발생 화면 또는 기능, 오류 내용 및 재현 방법'],
      ['선택적으로 제출하는 제보 정보', '오류 재현 및 처리 결과 안내', '발생 일시, 사용 환경, 스크린샷·영상 링크, 답변받을 이메일'],
    ]}/>
    <p>개인정보는 이용자가 로그인하거나 서비스 내 입력 화면, Google Forms 신청서 및 제보 양식에 정보를 제출하는 과정에서 수집합니다.</p>
    <p>증빙 자료와 제보 자료에는 주민등록번호, 비밀번호 등 처리 목적에 필요하지 않은 정보를 포함하지 않도록 안내합니다. 선택 항목을 제출하지 않아도 기본 서비스 이용 또는 버그 제보가 가능합니다.</p></> },
  { title: '2. 개인정보의 처리 근거', body: <>
    <p>운영팀은 회원가입 및 서비스 제공에 필요한 범위에서 계약 체결·이행 등 관계 법령이 허용하는 근거에 따라 개인정보를 처리합니다.</p>
    <p>동의를 근거로 개인정보를 수집하는 경우에는 수집 목적, 항목, 보유 기간 및 동의 거부에 따른 영향을 안내하고 동의를 받습니다. 수집 목적을 벗어난 이용이 필요한 경우에는 별도 동의를 받는 등 필요한 절차를 진행합니다.</p></> },
  { title: '3. 개인정보의 보유 및 이용 기간', body: <>
    <p>운영팀은 다음 기간 동안 개인정보를 보관하며, 기간이 종료되거나 처리 목적이 달성되면 지체 없이 파기합니다.</p>
    <Table head={['구분', '보유 기간']} rows={[
      ['회원가입 및 로그인 정보', '회원 탈퇴 시까지'],
      ['측정 결과, 통증 기록, 채팅, 영상, 통화 기록, 리뷰', '회원 탈퇴 시까지'],
      ['신고 처리 정보', '신고 처리가 끝날 때까지(탈퇴한 경우 최대 90일)'],
      ['이용이 정지된 계정의 재가입 제한 정보', '남은 정지 기간(기한이 없으면 1년)'],
      ['트레이너 등록 신청 정보 및 증빙 자료', '등록 심사 종료 후 90일'],
      ['버그 제보 및 문의에 포함된 개인정보', '처리 완료 후 90일'],
    ]}/>
    <p>관계 법령에 따라 보관해야 하는 정보가 있는 경우에는 해당 법령에서 정한 기간 동안 필요한 정보만 분리하여 보관합니다.</p></> },
  { title: '4. 개인정보의 제3자 제공', body: <>
    <p>운영팀은 이용자의 개인정보를 적법한 근거 없이 제3자에게 제공하지 않습니다.</p>
    <p>회원이 트레이너에게 채팅이나 통화를 요청하면 이름, 메시지, 보낸 영상, 첨부한 측정 결과와 통증 기록이 해당 트레이너에게 보입니다. 트레이너의 프로필과 받은 리뷰는 회원에게 보입니다.</p>
    <p>트레이너 등 다른 이용자에게 개인정보를 제공하는 기능을 운영하는 경우에는 제공받는 자, 제공 목적, 제공 항목 및 보유 기간을 안내하고, 동의 등 필요한 법적 근거를 갖춘 후 제공합니다.</p></> },
  // 공개 전에 Google 등 외부 업체의 위탁 관계와 국외 이전 내용을 확인해 여기에 더해야 해요.
  { title: '5. 개인정보 처리 위탁 및 국외 이전', body: <>
    <p>트레이너 등록 신청과 버그 제보 접수에는 Google Forms를 사용하며, 제출된 응답과 증빙 파일은 Google Forms 및 연결된 Google Drive를 통해 처리됩니다.</p>
    <p>카카오 로그인에는 카카오, 인증번호 메일 발송에는 Google Gmail, 서비스 접속 경로 보호에는 Cloudflare를 사용합니다.</p>
    <p>AI 피드백 문장을 만들 때 미국의 OpenAI에 운동 종목, 반복 횟수, 측정 항목별 좌우 치우침의 방향과 정도를 측정할 때마다 암호화된 통신으로 보냅니다. 이름, 이메일, 회원 식별자, 영상, 통증 기록은 보내지 않습니다. OpenAI는 이 내용을 AI 학습에 쓰지 않으며, 부정 이용 확인을 위해 최대 30일 동안 보관할 수 있습니다.</p>
    <p>증빙 파일 업로드에는 Google 로그인이 필요하며, 제출 화면에 Google 계정과 관련된 정보의 기록 여부가 표시됩니다.</p></> },
  { title: '6. 개인정보의 파기 절차 및 방법', body: <>
    <p>운영팀은 보유 기간이 끝나거나 처리 목적이 달성된 개인정보를 확인한 후 파기합니다.</p>
    <p>전자 파일은 복구하기 어려운 방법으로 삭제하며, 종이 문서는 분쇄하거나 소각합니다. 신청서 응답뿐 아니라 업로드된 증빙 자료, 별도로 내려받은 파일 및 사본도 파기 대상에 포함합니다.</p>
    <p>법령에 따라 보관하는 정보는 다른 개인정보와 분리하고, 해당 보관 목적에 한하여 처리합니다.</p></> },
  { title: '7. 이용자와 법정대리인의 권리 및 행사 방법', body: <>
    <p>이용자와 법정대리인은 관계 법령에 따라 개인정보의 열람, 정정·삭제, 처리 정지 및 동의 철회를 요청할 수 있습니다.</p>
    <p>회원 탈퇴는 로그인한 뒤 마이페이지나 프로필의 ‘계정 관리’에서 직접 할 수 있습니다. 그 밖의 요청은 <Mail/>으로 접수할 수 있습니다. 운영팀은 본인 또는 정당한 대리인인지 확인한 후 관계 법령에 따라 처리하고 결과를 안내합니다.</p>
    <p>법령에 따라 요청이 제한되는 경우에는 그 사유를 안내합니다. 회원 탈퇴 또는 필수 정보의 처리 정지를 요청하면 해당 정보가 필요한 서비스 이용이 종료되거나 제한될 수 있습니다.</p></> },
  { title: '8. 개인정보의 안전성 확보 조치', body: <>
    <p>운영팀은 개인정보를 안전하게 처리하기 위해 업무에 필요한 담당자에게만 접근 권한을 부여하고, 계정과 공유 권한을 관리합니다.</p>
    <p>개인정보가 포함된 신청서 및 증빙 자료는 공개 링크로 배포하지 않으며, 담당자의 업무 종료 또는 변경 시 접근 권한을 회수합니다. 서비스 운영 환경에 맞춰 전송 구간 보호, 보안 업데이트 등 필요한 보호조치를 적용합니다.</p></> },
  { title: '9. 쿠키 등 자동 수집 장치', body: <>
    <p>로그인 상태 유지 등에 쿠키 또는 유사 기술을 사용하는 경우, 운영팀은 해당 기능에 필요한 범위에서 이를 사용합니다.</p>
    <p>이용자는 브라우저 설정을 통해 쿠키 저장을 차단하거나 기존 쿠키를 삭제할 수 있습니다. 로그인 유지에 필요한 쿠키를 차단하면 일부 기능이 제한될 수 있습니다.</p>
    <p>분석·광고 도구를 사용하는 경우에는 해당 도구, 수집 정보, 이용 목적 및 거부 방법을 추가로 공개합니다.</p></> },
  { title: '10. 개인정보 보호책임자 및 문의처', body: <>
    <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-5 gap-y-1.5 rounded-xl bg-page p-4">{([['운영 주체', '세종대 폼메이트 개발팀'], ['서비스명', 'FormMate'], ['개인정보 보호책임자', '홍길도'], ['문의 이메일', <Mail/>]] as [string, ReactNode][]).map(([k, v]) => <div key={k} className="contents"><dt className="text-muted">{k}</dt><dd className="font-bold">{v}</dd></div>)}</dl>
    <p>개인정보 처리에 관한 문의, 권리 행사 및 불편 사항은 위 이메일로 접수할 수 있습니다.</p></> },
  { title: '11. 개인정보처리방침의 변경', body: <>
    <p>운영팀은 개인정보처리방침을 변경하는 경우 변경 내용과 시행일을 서비스 내 공지사항 또는 개인정보처리방침 페이지를 통해 안내합니다.</p>
    <p>추가 동의가 필요한 변경은 관계 법령에 따른 절차를 진행합니다. 시행일과 이전 방침은 게시 시 함께 공개합니다.</p></> },
]

function DocumentDialog({ title, close, children }: { title: string; close: () => void; children: ReactNode }) {
  const dialog = useRef<HTMLDialogElement>(null)
  useEffect(() => { const el = dialog.current; if (el && !el.open) el.showModal(); document.body.style.overflow = 'hidden'; return () => { document.body.style.overflow = ''; el?.close() } }, [])
  return <dialog ref={dialog} aria-labelledby="policy-title" onCancel={e => { e.preventDefault(); close() }} onClick={e => { if (e.target === e.currentTarget) close() }} className="coach-picker mx-auto mt-auto mb-0 w-full max-w-none overflow-hidden rounded-t-[24px] bg-white text-ink md:my-auto md:max-w-[720px] md:rounded-[24px]"><div className="flex max-h-[88dvh] flex-col md:max-h-[82dvh]">
    <header className="flex items-center justify-between gap-3 border-b border-line py-3 pr-3 pl-5 md:pl-7"><h2 id="policy-title" className="text-xl font-extrabold tracking-[-.035em] md:text-2xl">{title}</h2><button type="button" onClick={close} aria-label="닫기" className="grid h-11 w-11 shrink-0 place-items-center rounded-xl text-muted hover:bg-page"><Icon name="close"/></button></header>
    <div tabIndex={0} role="region" aria-labelledby="policy-title" className="min-h-0 flex-1 overflow-y-auto overscroll-contain px-5 py-5 text-[15px] leading-relaxed break-keep focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-brand md:px-7 md:py-6">
      {children}
    </div>
    <footer className="grid border-t border-line px-5 pt-3 pb-[max(12px,env(safe-area-inset-bottom))] md:px-7 md:py-4"><Button onClick={close}>확인</Button></footer>
  </div></dialog>
}

const Article = ({ title, children }: { title: string; children: ReactNode }) => <section className="mt-8 grid gap-3 first:mt-0"><h3 className="text-[17px] font-extrabold tracking-[-.02em]">{title}</h3>{children}</section>
export function PrivacyText() {
  return <><p>세종대 폼메이트 개발팀(이하 “운영팀”)은 FormMate 이용자의 개인정보를 보호하고 관련 문의를 처리하기 위해 다음과 같이 개인정보처리방침을 공개합니다.</p>
    {articles.map(a => <Article key={a.title} title={a.title}>{a.body}</Article>)}</>
}
export const PrivacyDialog = ({ close }: { close: () => void }) => <DocumentDialog title="FormMate 개인정보처리방침" close={close}><PrivacyText/></DocumentDialog>

const withMail = (text: string) => text.split(EMAIL).map((part, i) => <Fragment key={i}>{i > 0 && <Mail/>}{part}</Fragment>)
export function TermsText() {
  return <>{terms.map(a => <Article key={a.title} title={a.title}>{a.body.map((b, i) => typeof b === 'string' ? <p key={i}>{withMail(b)}</p>
      : /^1\. /.test(b[0]) ? <ol key={i} className="grid list-decimal gap-2 pl-5">{b.map(x => <li key={x}>{x.replace(/^\d+\. /, '')}</li>)}</ol>
      : <ul key={i} className="grid list-disc gap-1.5 pl-5">{b.map(x => <li key={x}>{withMail(x)}</li>)}</ul>)}</Article>)}</>
}
export const TermsDialog = ({ close }: { close: () => void }) => <DocumentDialog title="FormMate 서비스 이용약관" close={close}><TermsText/></DocumentDialog>

/** 로그인과 회원가입 버튼 위에 놓는 필수 동의 */
export function Consent({ agreed, change }: { agreed: boolean; change: (agreed: boolean) => void }) {
  const [reading, setReading] = useState<'terms' | 'privacy'>(), id = useId()
  return <div className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-3">
    <input id={id} type="checkbox" required checked={agreed} onChange={e => change(e.target.checked)} className="mt-3 h-5 w-5 accent-brand"/>
    <div><label htmlFor={id} className="flex min-h-11 cursor-pointer items-center text-[15px]"><span><strong className="text-brand-dark">[필수]</strong> 이용약관 및 개인정보 수집·이용 동의</span></label>
      <div className="flex flex-wrap gap-x-4">{([['terms', '이용약관 보기'], ['privacy', '개인정보 수집·이용 안내 보기']] as const).map(([kind, label]) => <button key={label} type="button" aria-haspopup="dialog" onClick={() => setReading(kind)} className="min-h-9 text-sm font-semibold text-muted underline underline-offset-4 hover:text-brand-dark">{label}</button>)}</div></div>
    {reading === 'terms' && <TermsDialog close={() => setReading(undefined)}/>}
    {reading === 'privacy' && <PrivacyDialog close={() => setReading(undefined)}/>}
  </div>
}
