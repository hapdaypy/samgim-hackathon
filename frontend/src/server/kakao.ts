// 카카오 로그인 화면으로 보내고, 돌아온 주소(/auth/kakao)를 읽어요. docs/api/08-account.md의 카카오
import { baseUrl, json, request } from './api'
import type { LoginDto, Role } from './api'
import { isApp } from '../native'
import { APP_STATE } from './return-to-app'

/** 카카오 로그인 화면 주소에 그대로 드러나는 공개 값이에요. 비우면 카카오 버튼이 보이지 않아요. */
const clientId: string = import.meta.env.VITE_KAKAO_REST_API_KEY || ''
export const kakaoEnabled = !!clientId
// 앱은 자기 주소를 카카오에 등록할 수 없어서 웹 주소로 돌아온 뒤 앱으로 넘겨받아요(return-to-app.ts).
const redirectUri = `${isApp ? new URL(baseUrl).origin : window.location.origin}/auth/kakao`
const KEY = 'formmate.kakao'

type Started = { state: string; role: Role; back?: string }
export type KakaoLoginDto = { result: 'LOGGED_IN' | 'LINK_REQUIRED' | 'SIGNUP_REQUIRED'; session: LoginDto | null; kakaoTicket: string | null; email: string | null; name: string | null }
/** 카카오에서 돌아온 결과. code가 없으면 취소했거나 확인하지 못한 거예요. */
export type KakaoReturn = { role: Role; back?: string; code?: string; problem?: string }

export function startKakao(role: Role, back?: string) {
  const state = `${isApp ? APP_STATE : ''}${crypto.randomUUID()}`
  sessionStorage.setItem(KEY, JSON.stringify({ state, role, back } satisfies Started))
  window.location.assign(`https://kauth.kakao.com/oauth/authorize?${new URLSearchParams({ client_id: clientId, redirect_uri: redirectUri, response_type: 'code', state })}`)
}

function readReturn(): KakaoReturn | undefined {
  if (window.location.pathname !== '/auth/kakao') return
  const query = new URLSearchParams(window.location.search)
  let started: Partial<Started> = {}
  try { started = JSON.parse(sessionStorage.getItem(KEY) ?? '{}') } catch { /* 읽을 수 없으면 확인하지 못한 것으로 봐요. */ }
  sessionStorage.removeItem(KEY)
  // 한 번만 쓰는 코드가 주소와 방문 기록에 남지 않게 바로 지워요.
  window.history.replaceState(null, '', '/#auth')
  const from = { role: started.role ?? 'MEMBER', back: started.back }
  if (query.get('error') === 'access_denied') return { ...from, problem: '카카오 로그인을 취소했어요.' }
  // 내가 시작한 로그인이 아니면 코드를 쓰지 않아요.
  if (!started.state || query.get('state') !== started.state || !query.get('code')) return { ...from, problem: '카카오 로그인을 확인하지 못했어요. 다시 시도해 주세요.' }
  return { ...from, code: query.get('code')! }
}
// 화면이 주소를 읽기 전에 처리해야 해서 파일을 불러올 때 한 번 읽어요.
export const kakaoReturn = readReturn()

let exchange: Promise<KakaoLoginDto> | undefined
/** 돌아온 코드를 서버에 보내요. 코드는 한 번만 쓸 수 있어서 여러 번 불러도 한 번만 보내요. */
export const exchangeKakao = ({ code, role }: KakaoReturn) => exchange ??= request<KakaoLoginDto>('/auth/kakao', json('POST', { code, redirectUri, role }))
