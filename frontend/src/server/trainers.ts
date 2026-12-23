// 트레이너 표(coaches)를 서버 값으로 채워요. 같은 계정 안에서 화면과 다른 훅이 함께 읽어요.
import { useCallback, useEffect, useState, useSyncExternalStore } from 'react'
import { allPages, request } from './api'
import type { TrainerDto, TrainerSummary } from './api'
import { coaches } from '../model'
import type { CallStatusOfCoach, Coach } from '../model'
import { errorText } from '../use-action'

export const toCoach = (trainer: TrainerDto): Coach => ({
  name: trainer.name, specialties: trainer.specialties, certification: trainer.certification ?? '', bio: trainer.bio ?? '',
  callPrice: trainer.callPrice, callStatus: trainer.callStatus, photoUrl: trainer.photoUrl ?? undefined,
  feedbackPrice: trainer.feedbackPrice, feedbackAnswerLimit: trainer.feedbackAnswerLimit,
})

let version = 0
const watchers = new Set<() => void>()
const subscribe = (watcher: () => void) => { watchers.add(watcher); return () => { watchers.delete(watcher) } }
function changed() { version++; watchers.forEach(watcher => watcher()) }
// 목록을 불러오는 동안 온 접속 상태 이벤트를 늦은 응답이 덮어쓰지 않게 순서를 남겨요.
let sequence = 0
const statusAt = new Map<number, number>()

function put(id: number, coach: Coach, since: number) {
  const status = (statusAt.get(id) ?? 0) > since ? coaches[id]?.callStatus : undefined
  coaches[id] = status ? { ...coach, callStatus: status } : coach
}
/** 프로필을 저장한 뒤처럼 값을 일부만 바꿔요. */
export function updateCoach(id: number, patch: Partial<Coach>) {
  if (!coaches[id]) return
  coaches[id] = { ...coaches[id], ...patch }
  changed()
}
/** TRAINER_STATUS_CHANGED 이벤트를 반영해요. */
export function applyTrainerStatus(id: number, callStatus: CallStatusOfCoach) {
  statusAt.set(id, ++sequence)
  updateCoach(id, { callStatus })
}
export async function loadTrainer(id: number) {
  const since = sequence
  put(id, toCoach(await request<TrainerDto>(`/trainers/${id}`)), since)
  changed()
}
/** 대화·통화 응답에만 나온 트레이너를 표에 넣어요. 화면이 coaches[id]를 읽기 전에 불러야 해요. */
export function rememberTrainer(trainer: TrainerSummary) {
  if (coaches[trainer.id]) return trainer.id
  coaches[trainer.id] = { name: trainer.name, photoUrl: trainer.photoUrl ?? undefined, specialties: [], certification: '', bio: '', callPrice: null, callStatus: 'OFFLINE', feedbackPrice: null, feedbackAnswerLimit: 3 }
  changed()
  // 나머지 항목은 상세로 채워요. 실패하면 이름과 사진만 보여요.
  void loadTrainer(trainer.id).catch(() => {})
  return trainer.id
}

export function useTrainers(userId: number | undefined) {
  useSyncExternalStore(subscribe, () => version)
  const [state, setState] = useState({ loading: false, error: '' }), [attempt, setAttempt] = useState(0)
  useEffect(() => {
    if (userId === undefined) return
    let live = true
    const since = sequence
    setState({ loading: true, error: '' })
    allPages<TrainerDto>('/trainers').then(
      items => { if (!live) return; for (const trainer of items) put(trainer.id, toCoach(trainer), since); setState({ loading: false, error: '' }); changed() },
      error => { if (live) setState({ loading: false, error: errorText(error) }) })
    return () => { live = false }
  }, [userId, attempt])
  return {
    trainersLoading: userId !== undefined && state.loading, trainersError: userId === undefined ? '' : state.error,
    reloadTrainers: useCallback(() => setAttempt(n => n + 1), []),
  }
}
