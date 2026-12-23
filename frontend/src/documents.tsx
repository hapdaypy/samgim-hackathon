// 로그인하지 않아도 주소로 바로 열리는 안내 페이지. 앱 스토어에 이 주소를 적어요.
import type { ReactNode } from 'react'
import { PrivacyText, TermsText } from './policy'
import { CopyEmail, Logo, section } from './ui'
import { deletedItems, keptItems } from './withdraw-info'

const List = ({ title, items }: { title: string; items: string[] }) => <div><h3 className="font-bold">{title}</h3><ul className="mt-1.5 grid list-disc gap-1.5 pl-5 text-muted">{items.map(x => <li key={x}>{x}</li>)}</ul></div>
const Part = ({ title, children }: { title: string; children: ReactNode }) => <section className="mt-8 grid gap-4 first:mt-0"><h2 className="text-xl font-extrabold tracking-[-.03em]">{title}</h2>{children}</section>
function DeleteAccount() {
  return <><Part title="직접 탈퇴하기"><ol className="grid list-decimal gap-2 pl-5">
      <li>FormMate 앱이나 웹에서 로그인해요.</li><li>회원은 마이페이지, 트레이너는 프로필 위쪽의 <strong>계정 관리</strong>를 누르고 <strong>회원 탈퇴</strong>를 골라요.</li><li>비밀번호나 이메일 인증번호로 확인하면 바로 탈퇴돼요.</li></ol>
      <a href="/#withdraw" className="inline-flex min-h-11 w-fit items-center rounded-xl bg-brand px-4 text-sm font-bold text-white hover:bg-brand-dark">로그인하고 탈퇴하기</a></Part>
    <Part title="로그인할 수 없을 때"><p>가입한 이메일로 <CopyEmail className="font-bold break-all text-brand-dark underline underline-offset-2"/>에 계정 삭제를 요청해 주세요. 본인인지 확인한 뒤 계정과 데이터를 지우고 알려 드려요.</p></Part>
    <Part title="회원이 탈퇴하면"><List title="바로 지워요" items={deletedItems.MEMBER}/><List title="남을 수 있어요" items={keptItems.MEMBER}/></Part>
    <Part title="트레이너가 탈퇴하면"><List title="바로 지워요" items={deletedItems.TRAINER}/><List title="남을 수 있어요" items={keptItems.TRAINER}/></Part></>
}

const documents: Record<string, { title: string; body: () => ReactNode }> = {
  '/privacy': { title: 'FormMate 개인정보처리방침', body: () => <PrivacyText/> },
  '/terms': { title: 'FormMate 서비스 이용약관', body: () => <TermsText/> },
  '/delete-account': { title: 'FormMate 계정과 데이터 삭제', body: () => <DeleteAccount/> },
}
/** 이 주소에 해당하는 안내 페이지. 없으면 undefined예요. */
export function documentAt(pathname: string) {
  const found = documents[pathname.replace(/\/+$/, '')]
  if (!found) return
  document.title = found.title
  return <main className="mx-auto max-w-3xl px-4 py-8 sm:py-12"><a href="/" className="inline-flex min-h-11 items-center gap-2.5 text-xl font-extrabold tracking-[-.05em]"><Logo className="h-9"/>FormMate</a>
    <h1 className="mt-4 mb-6 text-[28px] font-extrabold tracking-[-.04em] sm:text-[34px]">{found.title}</h1>
    <div className={`${section} p-5 text-[15px] leading-relaxed break-keep sm:p-8`}>{found.body()}</div></main>
}
