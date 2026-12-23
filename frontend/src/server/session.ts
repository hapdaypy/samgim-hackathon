import { useEffect, useState } from 'react'
import { ApiError, expireSession, getToken, json, onSessionExpired, request, setToken } from './api'
import type { LoginDto, UserDto } from './api'
import type { Member } from '../model'
import { errorText } from '../use-action'
import type { SessionStore, SignInValues } from '../store'

const toMember = (user: UserDto): Member => user.role === 'TRAINER' ? { name: user.name, role: '트레이너', coach: user.id } : { name: user.name, role: '일반 회원' }

export function useSession(): SessionStore & { role?: UserDto['role'] } {
  const [user, setUser] = useState<UserDto>(), [restoring, setRestoring] = useState(() => !!getToken()), [notice, setNotice] = useState('')
  useEffect(() => onSessionExpired(() => { setUser(undefined); setRestoring(false); setNotice('로그인이 끝났어요. 다시 로그인해 주세요.') }), [])
  useEffect(() => {
    const token = getToken()
    if (!token) return
    let live = true
    request<UserDto>('/users/me').then(
      found => { if (live && getToken() === token) { setUser(found); setRestoring(false) } },
      error => {
        // 401은 request가 토큰을 지우고 알려요. 그 밖의 실패는 토큰을 남겨 새로고침으로 다시 확인해요.
        if (live && getToken() === token) { setNotice(`${errorText(error)} 새로고침하면 다시 확인해요.`); setRestoring(false) }
      })
    return () => { live = false }
  }, [])

  async function signIn({ email, password }: SignInValues) {
    const login = await request<LoginDto>('/auth/login', json('POST', { email, password }))
    setToken(login.accessToken)
    setNotice(''); setRestoring(false); setUser(login.user)
    return toMember(login.user)
  }
  return {
    user: user && toMember(user), userId: user?.id, role: user?.role, restoring, notice,
    signIn,
    signOut: async () => { setToken(null); setUser(undefined); setNotice('') },
    verify: async () => {
      if (!getToken()) { expireSession(); throw new ApiError('UNAUTHORIZED', '로그인이 필요해요. 로그인한 뒤 다시 시도해 주세요.') }
      await request('/users/me')
    },
  }
}
