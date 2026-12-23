import { useEffect, useState } from 'react'
import { ApiError, getSession, getToken, json, onAccountSwitched, onSessionExpired, request, setSession } from './api'
import type { LoginDto, UserDto, WarningDto } from './api'
import { exchangeKakao, kakaoEnabled, kakaoReturn, startKakao } from './kakao'
import { realtime } from './realtime'
import type { Member } from '../model'
import { errorText } from '../use-action'
import type { SessionStore } from '../store'

const toMember = (user: UserDto): Member => user.role === 'ADMIN' ? { name: user.name, role: '관리자' } : user.role === 'TRAINER' ? { name: user.name, role: '트레이너', coach: user.id } : { name: user.name, role: '일반 회원' }
/** 지금 약관의 버전. 서버의 TERMS_VERSION, PRIVACY_VERSION과 같아야 가입할 수 있어요. */
const agreements = { termsVersion: '1.0', privacyVersion: '1.0', over14: true }
const seenKey = (userId: number) => `formmate.warning.${userId}`

export function useSession(): SessionStore & { role?: UserDto['role'] } {
  const [user, setUser] = useState<UserDto>(), [restoring, setRestoring] = useState(() => !!getToken()), [notice, setNotice] = useState('')
  const [seen, setSeen] = useState(''), [returned, setReturned] = useState(kakaoReturn)
  useEffect(() => onSessionExpired(() => { setUser(undefined); setRestoring(false); setNotice('로그인이 끝났어요. 다시 로그인해 주세요.') }), [])
  // 토큰은 탭끼리 함께 쓰므로, 다른 탭에서 계정을 바꾸면 이 탭도 그 계정으로 새로 열어요.
  useEffect(() => onAccountSwitched(() => window.location.reload()), [])
  useEffect(() => realtime.on<WarningDto>('ACCOUNT_WARNING', lastWarning => setUser(u => u && { ...u, lastWarning })), [])
  useEffect(() => {
    const userId = getSession()?.userId
    if (!userId) return
    let live = true
    request<UserDto>('/users/me').then(
      found => { if (live && getSession()?.userId === userId) { setUser(found); setRestoring(false) } },
      error => {
        // 401은 request가 토큰을 지우고 알려요. 그 밖의 실패는 토큰을 남겨 새로고침으로 다시 확인해요.
        if (live && getSession()?.userId === userId) { setNotice(`${errorText(error)} 새로고침하면 다시 확인해요.`); setRestoring(false) }
      })
    return () => { live = false }
  }, [])

  function enter(login: LoginDto) {
    setSession(login)
    setNotice(''); setRestoring(false); setUser(login.user)
    return toMember(login.user)
  }
  const warning = user?.lastWarning
  return {
    user: user && toMember(user), userId: user?.id, account: user && { email: user.email, hasPassword: user.hasPassword }, role: user?.role, restoring, notice,
    warning: user && warning && seen !== warning.warnedAt && localStorage.getItem(seenKey(user.id)) !== warning.warnedAt ? warning.reason : undefined,
    dismissWarning: () => { if (user && warning) { localStorage.setItem(seenKey(user.id), warning.warnedAt); setSeen(warning.warnedAt) } },
    signIn: async values => enter(await request<LoginDto>('/auth/login', json('POST', values))),
    signInAdmin: async values => enter(await request<LoginDto>('/admin/auth/login', json('POST', values))),
    sendCode: async (email, purpose) => {
      await request('/auth/email-codes', { ...json('POST', { email, purpose }), messages: { TOO_MANY_REQUESTS: '인증번호는 1분에 한 번, 1시간에 다섯 번까지 보낼 수 있어요. 잠시 뒤 다시 시도해 주세요.', INVALID_INPUT: '이메일 주소를 확인해 주세요.' } })
    },
    verifyCode: async (email, purpose, code) => {
      const { verificationToken, account } = await request<{ verificationToken: string; account: { role: 'MEMBER' | 'TRAINER'; hasPassword: boolean; kakaoLinked: boolean } | null }>('/auth/email-codes/verify', json('POST', { email, purpose, code }))
      return { token: verificationToken, account: account ?? undefined }
    },
    signUp: async ({ role, token, name, password }) => enter(await request<LoginDto>('/auth/signup', json('POST', { role, verificationToken: token, password, name, agreements }))),
    resetPassword: async (token, newPassword) => enter(await request<LoginDto>('/auth/password-reset', json('POST', { verificationToken: token, newPassword }))),
    kakao: {
      enabled: kakaoEnabled, returned, start: startKakao,
      finish: async returned => {
        try {
          if (!returned.code) throw new ApiError('KAKAO_LOGIN_FAILED', returned.problem ?? '')
          const { result, session, kakaoTicket, email, name } = await exchangeKakao(returned)
          if (session) return { member: enter(session) }
          return { step: { link: result === 'LINK_REQUIRED', role: returned.role, ticket: kakaoTicket!, email: email ?? undefined, name: name ?? '' } }
        } finally { setReturned(undefined) }
      },
      signUp: async ({ role, ticket, token, name }) => enter(await request<LoginDto>('/auth/kakao/signup', json('POST', { role, kakaoTicket: ticket, verificationToken: token ?? null, name, agreements }))),
      link: async ({ role, ticket, password, token }) => enter(await request<LoginDto>('/auth/kakao/link', {
        ...json('POST', { role, kakaoTicket: ticket, password: password ?? null, verificationToken: token ?? null }),
        messages: { INVALID_CREDENTIALS: '비밀번호가 맞지 않아요.' },
      })),
    },
    signOut: async () => {
      const refreshToken = getSession()?.refreshToken
      setSession(null); setUser(undefined); setNotice('')
      // 서버의 세션도 지워요. 실패해도 이 브라우저에서는 로그아웃돼요.
      if (refreshToken) await request('/auth/logout', json('POST', { refreshToken })).catch(() => {})
      // 관리자는 이 탭에서만 로그인해요. 브라우저에 남은 회원 로그인이 있으면 그 계정으로 새로 열어요.
      if (user?.role === 'ADMIN' && getSession()) window.location.reload()
    },
    withdraw: async ({ password, token }) => {
      await request('/users/me/withdraw', { ...json('POST', { password: password ?? null, verificationToken: token ?? null }), messages: { INVALID_CREDENTIALS: '비밀번호가 맞지 않아요.' } })
      setSession(null); setUser(undefined); setNotice('')
    },
    verify: async () => {
      if (!getToken()) { setUser(undefined); setNotice('로그인이 끝났어요. 다시 로그인해 주세요.'); throw new ApiError('UNAUTHORIZED', '로그인이 필요해요. 로그인한 뒤 다시 시도해 주세요.') }
      await request('/users/me')
    },
  }
}
