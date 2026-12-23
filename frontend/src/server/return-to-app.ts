// 앱에서 시작한 카카오 로그인은 브라우저의 /auth/kakao로 돌아와요. 코드를 쓰지 않고 앱에 그대로 넘겨요.
import { APP_KAKAO_PATH, isApp } from '../native'

/** 앱에서 시작한 로그인의 state 앞에 붙여요. */
export const APP_STATE = 'app.'
/** 이 이름의 앱만 받을 수 있게 정해서, 다른 앱이 로그인 코드를 가로채지 못해요. android/app/build.gradle의 applicationId예요. */
const APP_PACKAGE = 'kr.co.finel.samgim'

/** 앱으로 넘겼으면 true. 자동으로 열리지 않는 브라우저를 위해 버튼도 보여줘요. */
export function returnToApp() {
  const { host, pathname, search } = window.location
  // 앱 주소가 브라우저에서 열렸으면(앱 링크를 확인하지 못한 기기) 여기서 다시 앱을 열어요.
  const arrived = pathname === APP_KAKAO_PATH || (pathname === '/auth/kakao' && new URLSearchParams(search).get('state')?.startsWith(APP_STATE))
  if (isApp || !arrived) return false
  window.history.replaceState(null, '', pathname)
  const link = document.createElement('a')
  link.href = `intent://${host}${APP_KAKAO_PATH}${search}#Intent;scheme=https;package=${APP_PACKAGE};end`
  link.textContent = 'FormMate 앱으로 돌아가기'
  link.className = 'mx-auto mt-24 block w-fit rounded-xl bg-brand px-6 py-4 text-lg font-bold text-white'
  document.getElementById('root')!.append(link)
  window.location.assign(link.href)
  return true
}
