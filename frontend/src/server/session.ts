import { useEffect, useState } from 'react'
import { ApiError, getSession, getToken, json, onAccountSwitched, onSessionExpired, request, setSession } from './api'
import type { LoginDto, UserDto } from './api'
import type { Member } from '../model'
import { errorText } from '../use-action'
import type { SessionStore, SignInValues } from '../store'

const toMember = (user: UserDto): Member => user.role === 'TRAINER' ? { name: user.name, role: '트레이너', coach: user.id } : { name: user.name, role: '일반 회원' }

export function useSession(): SessionStore & { role?: UserDto['role'] } {
  const [user, setUser] = useState<UserDto>(), [restoring, setRestoring] = useState(() => !!getToken()), [notice, setNotice] = useState('')
  useEffect(() => onSessionExpired(() => { setUser(undefined); setRestoring(false); setNotice('로그인이 끝났어요. 다시 로그인해 주세요.') }), [])
  // 토큰은 탭끼리 함께 쓰므로, 다른 탭에서 계정을 바꾸면 이 탭도 그 계정으로 새로 열어요.
  useEffect(() => onAccountSwitched(() => window.location.reload()), [])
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

  async function signIn({ email, password, role }: SignInValues) {
    const login = await request<LoginDto>('/auth/login', json('POST', { email, password, role }))
    setSession(login)
    setNotice(''); setRestoring(false); setUser(login.user)
    return toMember(login.user)
  }
  return {
    user: user && toMember(user), userId: user?.id, role: user?.role, restoring, notice,
    signIn,
    signOut: async () => {
      const refreshToken = getSession()?.refreshToken
      setSession(null); setUser(undefined); setNotice('')
      // 서버의 세션도 지워요. 실패해도 이 브라우저에서는 로그아웃돼요.
      if (refreshToken) await request('/auth/logout', json('POST', { refreshToken })).catch(() => {})
    },
    verify: async () => {
      if (!getToken()) { setUser(undefined); setNotice('로그인이 끝났어요. 다시 로그인해 주세요.'); throw new ApiError('UNAUTHORIZED', '로그인이 필요해요. 로그인한 뒤 다시 시도해 주세요.') }
      await request('/users/me')
    },
  }
}
