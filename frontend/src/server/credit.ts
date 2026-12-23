// 회원의 크레딧과 트레이너가 모은 크레딧. docs/api/11-credit.md
import { useEffect, useRef } from 'react'
import type { Earnings, Wallet } from '../credit'
import { useAccountState } from './account'
import { allPages, json, request } from './api'
import type { CreditEntryDto, EarningEntryDto } from './api'
import type { Account } from './chat'
import { realtime } from './realtime'
import { rememberTrainer } from './trainers'

type State = { wallet?: Omit<Wallet, 'charge'>; earnings?: Earnings }

async function loadWallet(): Promise<State> {
  const [{ balance }, entries] = await Promise.all([request<{ balance: number }>('/credits'), allPages<CreditEntryDto>('/credits/entries')])
  return { wallet: { balance, entries: entries.map(e => ({
    id: String(e.id), at: e.createdAt, kind: e.kind, credits: e.credits, state: e.status,
    coach: e.trainer ? rememberTrainer({ ...e.trainer, photoUrl: null }) : undefined,
  })) } }
}
async function loadEarnings(): Promise<State> {
  const [sums, entries] = await Promise.all([request<{ total: number; pending: number }>('/trainers/me/earnings'), allPages<EarningEntryDto>('/trainers/me/earnings/entries')])
  return { earnings: { ...sums, entries: entries.map(e => ({
    id: String(e.id), at: e.occurredAt, kind: e.kind, credits: e.credits, state: e.status, member: e.member?.name ?? '탈퇴한 회원',
  })) } }
}

export function useCredit({ userId, role }: Account) {
  const [state, setState] = useAccountState<State>(userId, {})
  const latest = useRef(0), chargeIds = useRef(new Map<number, string>())

  /** 겹쳐 부르면 마지막 응답만 써요. 실패하면 보이던 값을 두고 다음 연결 때 다시 불러와요. */
  async function reload() {
    if (userId === undefined || !role) return
    const turn = ++latest.current
    try {
      const next = await (role === 'TRAINER' ? loadEarnings() : loadWallet())
      if (turn === latest.current) setState(next)
    } catch (error) { console.error(error) }
  }
  useEffect(() => {
    if (userId === undefined) return
    void reload()
    const offs = [
      realtime.onReady(() => void reload()),
      realtime.on('CREDIT_UPDATED', () => void reload()),
      realtime.on('EARNINGS_UPDATED', () => void reload()),
    ]
    return () => { latest.current++; offs.forEach(off => off()) }
  }, [userId, role])

  async function charge(credits: number) {
    // 응답을 못 받아 다시 눌러도 두 번 충전하지 않게 성공할 때까지 같은 값을 써요.
    const clientChargeId = chargeIds.current.get(credits) ?? crypto.randomUUID()
    chargeIds.current.set(credits, clientChargeId)
    const { balance } = await request<{ balance: number }>('/credits/charges', json('POST', { clientChargeId, credits }))
    chargeIds.current.delete(credits)
    setState(s => ({ ...s, wallet: { entries: s.wallet?.entries ?? [], balance } }))
    void reload()
  }
  return { wallet: state.wallet && { ...state.wallet, charge }, earnings: state.earnings, reloadCredit: reload }
}
