import type { Analysis, AnalysisRequest, AnalysisSummary } from './imbalance'
import { ApiError, request as send } from './server/api'

export { ApiError }
const messages = {
  FORBIDDEN: '측정은 회원 계정으로만 할 수 있어요.',
  NOT_FOUND: '측정 결과를 찾을 수 없어요.',
  INVALID_INPUT: '측정값을 저장하지 못했어요. 영상을 다시 준비해 주세요.',
}
const call = <T>(path: string, init: RequestInit = {}) => send<T>(path, { ...init, messages })

export const createAnalysis = (request: AnalysisRequest, signal?: AbortSignal) =>
  call<Analysis>('/analyses', { method: 'POST', body: JSON.stringify(request), signal })
/** 기간(한국 날짜, 최대 92일)을 주면 그 안의 기록을 끝까지, 안 주면 최근 20건을 최신순으로 가져온다. */
export async function listAnalyses(range?: { from: string; to: string }): Promise<AnalysisSummary[]> {
  const items: AnalysisSummary[] = []
  let cursor: string | null = null
  do {
    const query = new URLSearchParams({ size: range ? '50' : '20', ...range, ...(cursor ? { cursor } : {}) })
    const page: { items: AnalysisSummary[]; nextCursor: string | null } = await call(`/analyses?${query}`)
    items.push(...page.items)
    cursor = range ? page.nextCursor : null
  } while (cursor)
  return items
}
export const getAnalysis = (id: number) => call<Analysis>(`/analyses/${id}`)
