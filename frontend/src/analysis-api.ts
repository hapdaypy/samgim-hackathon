import { evaluate, exerciseNames, summarize } from './imbalance'
import type { Analysis, AnalysisRequest, AnalysisSummary, Exercise, Metric, Phase } from './imbalance'

// 서버 주소를 VITE_API_BASE_URL(예: http://localhost:8080/api/v1)로 주면 실제 API를 부르고,
// 없으면 브라우저 안에서 같은 규칙으로 판정한 체험용 결과를 돌려준다.
const baseUrl: string | undefined = import.meta.env.VITE_API_BASE_URL
export const isDemo = !baseUrl
let accessToken = ''
/** POST /auth/login 응답의 accessToken을 넘긴다. */
export const setAccessToken = (token: string) => { accessToken = token }

export class ApiError extends Error {
  readonly code: string
  constructor(code: string, message: string) { super(message); this.code = code }
}
const messages: Record<string, string> = {
  UNAUTHORIZED: '로그인이 필요해요. 로그인한 뒤 다시 시도해 주세요.',
  FORBIDDEN: '측정은 회원 계정으로만 할 수 있어요.',
  NOT_FOUND: '측정 결과를 찾을 수 없어요.',
  INVALID_INPUT: '측정값을 저장하지 못했어요. 영상을 다시 준비해 주세요.',
}
async function call<T>(path: string, init: RequestInit = {}): Promise<T> {
  let response: Response
  try {
    response = await fetch(`${baseUrl}${path}`, { ...init, headers: { ...(init.body ? { 'Content-Type': 'application/json' } : {}), ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}) } })
  } catch (error) {
    if (init.signal?.aborted) throw error
    throw new ApiError('NETWORK', '서버에 연결하지 못했어요. 인터넷을 확인하고 다시 시도해 주세요.')
  }
  if (response.ok) return response.json()
  const code = await response.json().then(body => String(body.code), () => 'INTERNAL_ERROR')
  throw new ApiError(code, messages[code] ?? '서버에서 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.')
}

export async function createAnalysis(request: AnalysisRequest, signal?: AbortSignal): Promise<Analysis> {
  if (!isDemo) return call('/analyses', { method: 'POST', body: JSON.stringify(request), signal })
  await new Promise(resolve => setTimeout(resolve, 1400))
  signal?.throwIfAborted()
  const result = evaluate(request, Date.now(), new Date().toISOString())
  demoStore.unshift(result)
  return result
}
/** 기간(한국 날짜, 최대 92일)을 주면 그 안의 기록을 끝까지, 안 주면 최근 20건을 최신순으로 가져온다. */
export async function listAnalyses(range?: { from: string; to: string }): Promise<AnalysisSummary[]> {
  if (isDemo) {
    const day = (iso: string) => new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Seoul' }).format(new Date(iso))
    return demoStore.filter(a => !range || (day(a.createdAt) >= range.from && day(a.createdAt) <= range.to)).map(summarize)
  }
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
export async function getAnalysis(id: number): Promise<Analysis> {
  const sample = [...demoStore, ...samples].find(a => a.id === id)
  if (sample) return sample
  if (isDemo) throw new ApiError('NOT_FOUND', messages.NOT_FOUND)
  return call(`/analyses/${id}`)
}

/* 영상 없이 체험하기: 명세의 요청 예시 값 그대로 */
type Row = [Metric, Phase, number[]]
function sampleRequest(exercise: Exercise, times: Partial<Record<Phase, number[]>>, rows: Row[]): AnalysisRequest {
  return { exercise, analyzerVersion: '1.0', measurements: rows.map(([metric, phase, values]) => ({ metric, phase, reps: values.map((value, i) => ({ timeMs: times[phase]![i], value })) })) }
}
const daysAgo = (days: number) => new Date(Date.now() - days * 86400000).toISOString()
export const sampleRequests: Record<Exercise, AnalysisRequest> = {
  SQUAT: sampleRequest('SQUAT', { BOTTOM: [1800, 5200, 8700] }, [['SHOULDER_TILT', 'BOTTOM', [1.1, -.4, .9]], ['PELVIS_TILT', 'BOTTOM', [7.2, 6.4, 8.1]], ['PELVIS_SHIFT', 'BOTTOM', [13.5, 8.2, 14]], ['KNEE_INWARD_DIFF', 'BOTTOM', [-2, 1.5, -1.2]]]),
  DEADLIFT: sampleRequest('DEADLIFT', { LIFT_OFF: [1200, 5400, 9800], LOCKOUT: [2600, 6900, 11300] }, [['SHOULDER_TILT', 'LIFT_OFF', [-4.1, -3.6, -4.8]], ['PELVIS_TILT', 'LIFT_OFF', [-1.2, .6, -.9]], ['PELVIS_SHIFT', 'LIFT_OFF', [-6.3, -5.5, -7]], ['SHOULDER_TILT', 'LOCKOUT', [-1.5, -.8, -2]], ['PELVIS_TILT', 'LOCKOUT', [.4, -.7, .2]], ['PELVIS_SHIFT', 'LOCKOUT', [-2.1, -1.4, -3]]]),
  BENCH_PRESS: sampleRequest('BENCH_PRESS', { BOTTOM: [1500, 4300, 7200], ASCENT_MID: [2100, 4900, 7900] }, [['WRIST_HEIGHT_DIFF', 'BOTTOM', [1.8, -.9, 2.2]], ['ELBOW_ANGLE_DIFF', 'BOTTOM', [1.4, 2.1, .8]], ['WRIST_HEIGHT_DIFF', 'ASCENT_MID', [11.2, 10.4, 12.6]], ['ELBOW_ANGLE_DIFF', 'ASCENT_MID', [6.8, 5.9, 7.3]]]),
}
const samples: Analysis[] = (Object.keys(exerciseNames) as Exercise[]).map((exercise, i) => evaluate(sampleRequests[exercise], -1 - i, daysAgo(i * 3)))
samples[0].feedback = { source: 'LLM', summary: '가장 낮은 자세에서 골반이 오른쪽으로 기울고 오른쪽으로 쏠리는 모습이 보였어요.', tips: ['내려갈 때 양발에 체중이 고르게 실리는지 느껴 보세요.', '무게를 낮추고 천천히 내려가며 골반 높이를 확인해 보세요.'] }
// 캘린더와 비교 화면에 쓰는 지난 예시 기록: [며칠 전, 항목별 값]
const past: Record<Exercise, [number, number[]][]> = {
  SQUAT: [[5, [1.6, 8.6, 14.2, 1.8]], [9, [-1.2, 8.1, 17.5, 2.4]], [14, [2.1, 9.4, 16.8, -1.5]], [20, [-3.4, 10.6, 19.2, 3.1]], [27, [-4.2, 11.8, 22.4, 6.1]], [35, [-5.8, 12.9, 24.6, 5.4]]],
  DEADLIFT: [[10, [-5.6, -2.1, -8.4, -2.2, -.8, -4.1]], [17, [-7.4, -2.8, -11.2, -3.1, 1.1, -5.2]], [24, [-9.2, -3.3, -13.6, -4.4, 1.4, -7.8]]],
  BENCH_PRESS: [[13, [3.1, 2.4, 14.6, 8.9]], [22, [4.2, 3, 17.3, 11.2]]],
}
for (const exercise of Object.keys(past) as Exercise[]) for (const [days, values] of past[exercise]) {
  const request = { ...sampleRequests[exercise], measurements: sampleRequests[exercise].measurements.map((m, i) => ({ ...m, reps: m.reps.map((rep, k) => ({ ...rep, value: Math.round(values[i] * [1, .95, 1.06][k] * 100) / 100 })) })) }
  samples.push(evaluate(request, -1 - samples.length, daysAgo(days)))
}
export const sampleOf = (exercise: Exercise) => samples.find(a => a.exercise === exercise)!
export const isSample = (a: { id: number }) => a.id < 0
const demoStore: Analysis[] = isDemo ? [...samples].sort((a, b) => b.createdAt.localeCompare(a.createdAt)) : []
