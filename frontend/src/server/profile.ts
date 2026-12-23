// 로그인한 트레이너의 프로필과 통화 받기.
import { useCallback, useEffect, useState } from 'react'
import { ApiError, json, request } from './api'
import type { MyTrainerDto, Role } from './api'
import { useAccountState } from './account'
import { toCoach, updateCoach } from './trainers'
import { coaches } from '../model'
import type { Coach } from '../model'
import { errorText } from '../use-action'
import type { AccountStore } from '../store'

const toMyCoach = (me: MyTrainerDto): Coach => ({ ...toCoach(me), approval: { status: me.approvalStatus, code: me.applicationCode, reason: me.rejectionReason ?? undefined } })

export function useProfile(userId: number | undefined, role: Role | undefined): Pick<AccountStore, 'profileLoading' | 'profileError' | 'reloadProfile' | 'online' | 'setOnline' | 'saveProfile'> {
  const owner = role === 'TRAINER' ? userId : undefined
  const [profile, setProfile] = useAccountState<{ available: boolean; ready: boolean; error: string }>(owner, { available: false, ready: false, error: '' })
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    if (owner === undefined) return
    let live = true
    setProfile(previous => ({ ...previous, error: '' }))
    request<MyTrainerDto>('/trainers/me').then(
      me => { if (!live) return; coaches[me.id] = toMyCoach(me); setProfile({ available: me.available, ready: true, error: '' }) },
      error => { if (live) setProfile(previous => ({ ...previous, error: errorText(error) })) })
    return () => { live = false }
  }, [owner, attempt, setProfile])

  async function setOnline(on: boolean) {
    const result = await request<{ available: boolean; callStatus: Coach['callStatus'] }>('/trainers/me/availability', json('PUT', { available: on }))
    if (owner !== undefined) updateCoach(owner, { callStatus: result.callStatus })
    setProfile(previous => ({ ...previous, available: result.available }))
  }
  async function saveProfile(patch: Partial<Coach>, photo?: File) {
    if (owner === undefined) return
    let photoError = ''
    if (photo) {
      const body = new FormData()
      body.append('file', photo)
      try {
        const { photoUrl } = await request<{ photoUrl: string }>('/trainers/me/photo', { method: 'PUT', body })
        updateCoach(owner, { photoUrl })
      } catch (error) { photoError = errorText(error) }
    }
    const next = { ...coaches[owner], ...patch }
    const me = await request<MyTrainerDto>('/trainers/me', json('PUT', {
      bio: next.bio, certification: next.certification, specialties: next.specialties,
      callPrice: next.callPrice, feedbackPrice: next.feedbackPrice, feedbackAnswerLimit: next.feedbackAnswerLimit,
    }))
    updateCoach(owner, toMyCoach(me))
    setProfile(previous => ({ ...previous, available: me.available }))
    if (photoError) throw new ApiError('PHOTO_NOT_SAVED', `프로필은 저장했지만 사진은 저장하지 못했어요. ${photoError}`)
  }
  return {
    profileLoading: owner !== undefined && !profile.ready, profileError: profile.error,
    reloadProfile: useCallback(() => setAttempt(n => n + 1), []),
    online: profile.available, setOnline, saveProfile,
  }
}
