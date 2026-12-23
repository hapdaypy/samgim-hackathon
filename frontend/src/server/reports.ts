// 회원의 측정 기록(마이페이지와 홈의 최근 측정).
import { useCallback, useEffect } from 'react'
import { listAnalyses } from '../analysis-api'
import type { AnalysisSummary } from '../imbalance'
import { useAccountState } from './account'
import type { Role } from './api'
import { errorText } from '../use-action'

export function useReports(userId: number | undefined, role: Role | undefined) {
  const owner = role === 'MEMBER' ? userId : undefined
  const [state, setState] = useAccountState<{ reports: AnalysisSummary[]; error: string }>(owner, { reports: [], error: '' })
  useEffect(() => {
    if (owner === undefined) return
    let live = true
    listAnalyses().then(
      items => { if (live) setState(previous => ({ reports: [...previous.reports, ...items.filter(i => !previous.reports.some(p => p.id === i.id))], error: '' })) },
      error => { if (live) setState(previous => ({ ...previous, error: errorText(error) })) })
    return () => { live = false }
  }, [owner, setState])
  const addReport = useCallback((summary: AnalysisSummary) => setState(previous => ({ ...previous, reports: [summary, ...previous.reports.filter(x => x.id !== summary.id)] })), [setState])
  return { reports: state.reports, reportsError: state.error, addReport }
}
