// 앱에서 시작한 카카오 로그인은 브라우저의 /auth/kakao로 돌아와요. 코드를 쓰지 않고 앱에 그대로 넘겨요.
import { APP_KAKAO_URL, isApp } from '../native'

/** 앱에서 시작한 로그인의 state 앞에 붙여요. */
export const APP_STATE = 'app.'

/** 앱으로 넘겼으면 true. 자동으로 열리지 않는 브라우저를 위해 버튼도 보여줘요. */
export function returnToApp() {
  const { pathname, search } = window.location
  if (isApp || pathname !== '/auth/kakao' || !new URLSearchParams(search).get('state')?.startsWith(APP_STATE)) return false
  window.history.replaceState(null, '', '/auth/kakao')
  const link = document.createElement('a')
  link.href = `${APP_KAKAO_URL}${search}`
  link.textContent = 'FormMate 앱으로 돌아가기'
  link.className = 'mx-auto mt-24 block w-fit rounded-xl bg-brand px-6 py-4 text-lg font-bold text-white'
  document.getElementById('root')!.append(link)
  window.location.assign(link.href)
  return true
}
