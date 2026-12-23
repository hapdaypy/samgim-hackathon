import { analyzeSquat } from './measure.js'
// API 명세 02-analysis 기준: 측정 항목, 종목별 측정 계산, 판정.
export type Exercise = 'SQUAT' | 'DEADLIFT' | 'BENCH_PRESS'
export type Metric = 'SHOULDER_TILT' | 'PELVIS_TILT' | 'PELVIS_SHIFT' | 'KNEE_INWARD_DIFF' | 'WRIST_HEIGHT_DIFF' | 'ELBOW_ANGLE_DIFF'
export type Phase = 'BOTTOM' | 'LIFT_OFF' | 'LOCKOUT' | 'ASCENT_MID'
export type Level = 'BALANCED' | 'SLIGHT' | 'NOTABLE'
export type Direction = 'LEFT' | 'RIGHT'
export type Unit = 'DEGREE' | 'PERCENT'
export type PainPart = 'SHOULDER' | 'ELBOW' | 'LOWER_BACK' | 'PELVIS' | 'KNEE' | 'ANKLE'
export type PainTiming = 'BEFORE' | 'DURING' | 'AFTER' | 'NEXT_DAY'
export type Pain = { part: PainPart; level: number; timing: PainTiming }
export type RepValue = { timeMs: number; value: number }
export type AnalysisRequest = { exercise: Exercise; analyzerVersion: string; pain?: Pain | null; measurements: { metric: Metric; phase: Phase; reps: RepValue[] }[] }
export type Measurement = { metric: Metric; phase: Phase; value: number; unit: Unit; level: Level; direction: Direction | null; affectedReps: number; timeMs: number }
/** 잘한 점부터 보조 운동까지는 없으면 null이다. 비교는 트레이너에게 항상 null이다. */
export type Feedback = { source: 'LLM' | 'TEMPLATE'; summary: string; tips: string[]; good?: string | null; focus?: { metric: Metric; phase: Phase; text: string } | null; comparison?: { analysisId: number; createdAt: string; text: string } | null; accessory?: { code: string; name: string; how: string } | null }
export type Analysis = { id: number; exercise: Exercise; repCount: number; overallLevel: Level; pain: Pain | null; measurements: Measurement[]; feedback: Feedback; notices?: { code: string; text: string }[]; createdAt: string }
export type Issue = Pick<Measurement, 'metric' | 'phase' | 'level' | 'direction'>
export type AnalysisSummary = Pick<Analysis, 'id' | 'exercise' | 'repCount' | 'overallLevel' | 'pain' | 'createdAt'> & { issues: Issue[] }

export const ANALYZER_VERSION = '1.1'
export const metricUnit: Record<Metric, Unit> = { SHOULDER_TILT: 'DEGREE', PELVIS_TILT: 'DEGREE', PELVIS_SHIFT: 'PERCENT', KNEE_INWARD_DIFF: 'DEGREE', WRIST_HEIGHT_DIFF: 'PERCENT', ELBOW_ANGLE_DIFF: 'DEGREE' }
const metricRange: Record<Metric, number> = { SHOULDER_TILT: 90, PELVIS_TILT: 90, PELVIS_SHIFT: 200, KNEE_INWARD_DIFF: 90, WRIST_HEIGHT_DIFF: 200, ELBOW_ANGLE_DIFF: 180 }
export const thresholds: Record<Unit, { slight: number; notable: number }> = { DEGREE: { slight: 5, notable: 10 }, PERCENT: { slight: 10, notable: 20 } }
export const exercisePlan: Record<Exercise, { phases: Phase[]; metrics: Metric[] }> = {
  SQUAT: { phases: ['BOTTOM'], metrics: ['SHOULDER_TILT', 'PELVIS_TILT', 'PELVIS_SHIFT', 'KNEE_INWARD_DIFF'] },
  DEADLIFT: { phases: ['LIFT_OFF', 'LOCKOUT'], metrics: ['SHOULDER_TILT', 'PELVIS_TILT', 'PELVIS_SHIFT'] },
  BENCH_PRESS: { phases: ['BOTTOM', 'ASCENT_MID'], metrics: ['WRIST_HEIGHT_DIFF'] },
}

/* ---------- 측정 (브라우저) ----------
 * 스쿼트는 prototype/measure.js를 그대로 복사한 measure.js로 계산한다. 고칠 때는 두 파일을 함께 바꾼다.
 * 데드리프트와 벤치프레스는 명세의 '종목별 측정 기준'을 따른다. 시작 자세부터 기울어진 것도 불균형으로 보므로 기준 자세를 빼지 않는다. */
export type Landmark = { x: number; y: number; visibility?: number }
export type Frame = { timeMs: number; landmarks: Landmark[] | null; people: number }
export type Rep = Partial<Record<Phase, { timeMs: number; values: Partial<Record<Metric, number>> }>>
export type Problem = { reason: string; fix: string }
export type MeasureResult = { ok: true; reps: Rep[]; warnings: string[] } | { ok: false; problems: Problem[] }
type Pt = { x: number; y: number }

const pairs = [[1, 4], [2, 5], [3, 6], [7, 8], [9, 10], [11, 12], [13, 14], [15, 16], [17, 18], [19, 20], [21, 22], [23, 24], [25, 26], [27, 28], [29, 30], [31, 32]]
/** 좌우가 뒤집힌 영상에서는 왼쪽·오른쪽 관절 이름이 서로 바뀌어 인식된다. */
export function swapSides<T>(points: T[]) {
  const next = [...points]
  for (const [a, b] of pairs) { next[a] = points[b]; next[b] = points[a] }
  return next
}
export const isVisible = (p?: Landmark) => !!p && (p.visibility ?? 1) >= .45 && p.x > .008 && p.x < .992 && p.y > .008 && p.y < .992
export function median(values: number[]) {
  const sorted = [...values].sort((a, b) => a - b), middle = sorted.length >> 1
  return sorted.length % 2 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2
}
const degrees = (radians: number) => radians * 180 / Math.PI
const center = (a: Pt, b: Pt) => ({ x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 })

// measure.js가 돌려주는 문장을 화면에서 쓰는 이유와 해결 방법으로 바꾼다.
const squatProblems: [string, Problem][] = [
  ['모두 보이는 장면', { reason: '관절이 잘 보이지 않는 장면이 많아요.', fix: '밝은 곳에서 어깨부터 발목까지 모두 나오게 찍어 주세요.' }],
  ['두 명 이상', { reason: '화면에 여러 사람이 잡혔어요.', fix: '운동하는 사람만 나오도록 자리를 옮겨 찍어 주세요.' }],
  ['완료된 스쿼트', { reason: '끝까지 마친 반복이 {n}회예요.', fix: '선 자세로 시작하고 끝내면서 끝까지 1회 이상 반복해 주세요.' }],
  ['바로 선 자세', { reason: '첫 동작 전에 기준 자세가 없어요.', fix: '바로 선 자세로 1~2초 있다가 시작해 주세요.' }],
  ['옆모습', { reason: '옆에서 찍은 영상이에요.', fix: '카메라를 몸 뒤쪽 가운데에 두고 다시 찍어 주세요.' }],
]
function measureSquat(frames: Frame[], video: { width: number; height: number; mirrored: boolean }): MeasureResult {
  const result = analyzeSquat(frames, video)
  if (!result.ok) {
    const problems = result.problems.map(text => {
      const known = squatProblems.find(([key]) => text.includes(key))?.[1]
      return known ? { ...known, reason: known.reason.replace('{n}', /(\d+)회입니다/.exec(text)?.[1] ?? '0') } : { reason: text, fix: '영상을 다시 찍어 주세요.' }
    })
    return { ok: false, problems: problems.length ? problems : [{ reason: '영상이 너무 짧아요.', fix: '끝까지 1회 이상 반복한 영상을 올려 주세요.' }] }
  }
  const reps = result.reps.slice(0, 30).map(({ timeMs, adjusted }): Rep => ({ BOTTOM: { timeMs, values: Object.fromEntries(exercisePlan.SQUAT.metrics.map(m => [m, round(Math.max(-metricRange[m], Math.min(metricRange[m], adjusted[m]!)), 2)])) } }))
  return { ok: true, reps, warnings: result.warnings.length ? ['카메라나 몸이 10° 넘게 기울어 있어서 결과가 덜 정확할 수 있어요.'] : [] }
}
type Video = { width: number; height: number; mirrored: boolean }
type Pose = { timeMs: number; p: Pt[] }
/** 필요한 관절이 모두 보이는 장면만 픽셀 좌표로 바꾼다. 좌우 반전도 여기서 바로잡는다. */
function readBody(frames: Frame[], needed: number[], fix: string, { width, height, mirrored }: Video): { poses: Pose[]; problems: Problem[] } {
  const problems: Problem[] = []
  const seen = frames.filter(f => f.landmarks && needed.every(i => isVisible(f.landmarks![i])))
  if (!frames.length || seen.length / frames.length < .8) problems.push({ reason: '관절이 잘 보이지 않는 장면이 많아요.', fix })
  if (frames.filter(f => f.people > 1).length / Math.max(1, frames.length) > .1) problems.push({ reason: '화면에 여러 사람이 잡혔어요.', fix: '운동하는 사람만 나오도록 자리를 옮겨 찍어 주세요.' })
  return { problems, poses: seen.map(f => {
    const points = f.landmarks!.map(p => ({ x: (mirrored ? 1 - p.x : p.x) * width, y: p.y * height }))
    return { timeMs: f.timeMs, p: mirrored ? swapSides(points) : points }
  }) }
}
const smooth = (raw: number[]) => raw.map((_, i) => median(raw.slice(Math.max(0, i - 2), i + 3)))
const percentile = (values: number[], p: number) => [...values].sort((a, b) => a - b)[Math.floor((values.length - 1) * p)]
const noReps: Problem = { reason: '끝까지 마친 반복이 0회예요.', fix: '한 영상에서 1회 이상 끝까지 반복해 주세요.' }
/** index 앞뒤로 신호가 비슷한 장면의 범위 */
function around(signal: number[], index: number, from: number, to: number, tolerance: number) {
  let a = index, b = index
  while (a > from && Math.abs(signal[a - 1] - signal[index]) <= tolerance) a--
  while (b < to && Math.abs(signal[b + 1] - signal[index]) <= tolerance) b++
  return [a, b]
}
function readMoment(poses: Pose[], [a, b]: number[], metrics: Metric[], measure: (metric: Metric, p: Pt[]) => number) {
  const group = poses.slice(a, b + 1)
  return { timeMs: Math.round(group[group.length >> 1].timeMs), values: Object.fromEntries(metrics.map(m => [m, round(Math.max(-metricRange[m], Math.min(metricRange[m], median(group.map(f => measure(m, f.p))))), 2)])) }
}

function measureDeadlift(frames: Frame[], video: Video): MeasureResult {
  const body = readBody(frames, [11, 12, 23, 24, 25, 26, 27, 28], '밝은 곳에서 어깨부터 발목까지 모두 나오게 찍어 주세요.', video)
  if (body.problems.length) return { ok: false, problems: body.problems }
  let { poses } = body
  // 엉덩이는 숙여도 높이가 조금만 변해서 어깨~발목 거리로 반복을 찾는다.
  const signal = smooth(poses.map(({ p }) => center(p[27], p[28]).y - center(p[11], p[12]).y))
  const high = percentile(signal, .9), first = signal.findIndex(v => v < high * .85)
  const still = signal.map((_, i) => i).filter(i => (first < 0 || i < first) && signal[i] >= high * .9)
  if (high <= 0 || !still.length || poses[still.at(-1)!].timeMs - poses[still[0]].timeMs < 500) return { ok: false, problems: [{ reason: '첫 동작 전에 기준 자세가 없어요.', fix: '바로 선 자세로 1~2초 있다가 시작해 주세요.' }] }
  const base = median(still.map(i => signal[i]))

  // 천천히 숙이기 시작한 장면이 섞이지 않게 처음 0.5초만 선 자세로 쓴다.
  const stand = still.filter(i => poses[i].timeMs - poses[still[0]].timeMs <= 500)
  const mid = (a: number, b: number): Pt => ({ x: median(stand.map(i => center(poses[i].p[a], poses[i].p[b]).x)), y: median(stand.map(i => center(poses[i].p[a], poses[i].p[b]).y)) })
  const ankle = mid(27, 28), hip = mid(23, 24), shoulder = mid(11, 12)
  const shoulderWidth = median(stand.map(i => Math.abs(poses[i].p[12].x - poses[i].p[11].x)))
  if (shoulderWidth < .5 * Math.abs(hip.y - shoulder.y)) return { ok: false, problems: [{ reason: '옆에서 찍은 영상이에요.', fix: '카메라를 몸 뒤쪽 가운데에 두고 다시 찍어 주세요.' }] }
  const lean = Math.atan2(hip.x - ankle.x, ankle.y - hip.y)
  const warnings = Math.abs(degrees(lean)) > 10 ? ['카메라나 몸이 10° 넘게 기울어 있어서 결과가 덜 정확할 수 있어요.'] : []
  const cos = Math.cos(-lean), sin = Math.sin(-lean)
  poses = poses.map(f => ({ ...f, p: f.p.map(({ x, y }) => ({ x: x * cos - y * sin, y: x * sin + y * cos })) }))

  const rear = median(stand.map(i => poses[i].p[12].x - poses[i].p[11].x)) > 0
  function measure(metric: Metric, p: Pt[]) {
    const tilt = (r: Pt, l: Pt) => degrees(Math.atan2(r.y - l.y, Math.abs(r.x - l.x)))
    if (metric === 'SHOULDER_TILT') return tilt(p[12], p[11])
    if (metric === 'PELVIS_TILT') return tilt(p[24], p[23])
    // 숙이면 어깨너비가 좁게 보여 값이 부풀려지므로 선 자세의 어깨너비로 나눈다.
    return (rear ? -1 : 1) * (center(p[27], p[28]).x - center(p[23], p[24]).x) / shoulderWidth * 100
  }

  const spans: { start: number; end: number }[] = []
  let start = -1, returned = true
  signal.forEach((v, i) => {
    if (returned && v < base * .85) {
      if (start >= 0) spans.push({ start, end: i - 1 })
      start = i; returned = false
    } else if (!returned && v >= base * .9) returned = true
  })
  if (start >= 0 && returned) spans.push({ start, end: signal.length - 1 })
  if (!spans.length) return { ok: false, problems: [noReps] }

  const extreme = (from: number, to: number, sign: 1 | -1) => { let best = from; for (let i = from; i <= to; i++) if (sign * signal[i] > sign * signal[best]) best = i; return best }
  const { metrics } = exercisePlan.DEADLIFT
  const reps = spans.slice(0, 30).map(({ start, end }): Rep => {
    const low = extreme(start, end, -1)
    return { LIFT_OFF: readMoment(poses, around(signal, low, start, end, base * .03), metrics, measure), LOCKOUT: readMoment(poses, around(signal, extreme(low, end, 1), low + 1, end, base * .03), metrics, measure) }
  })
  return { ok: true, reps, warnings }
}

/* 벤치프레스는 머리 쪽에서 찍어 얼굴과 어깨가 가려진다. 자세 모델은 이 모습을 거의 인식하지 못해 손만 찾아 바의 기울기를 잰다. */
const OUT_OF_TOP = .01
/** 장면마다 찾은 손목을 왼손(15)·오른손(16) 관절로 바꾼다. 머리 쪽에서 찍으므로 화면 왼쪽이 몸의 왼쪽이다.
 * 화면 위로 나간 손은 위쪽 끝에 있는 것으로 본다. 실제보다 낮게 잡으므로 기울기가 부풀려지지는 않는다. */
export function handsToLandmarks(hands: Pt[][]): (Landmark[] | null)[] {
  let last: Pt[] | undefined
  return hands.map(found => {
    let pair: Pt[] | undefined
    if (found.length >= 2) { const sorted = [...found].sort((a, b) => a.x - b.x); pair = [sorted[0], sorted.at(-1)!] }
    else if (last) {
      const [l, r] = last, hand = found[0], isLeft = !!hand && Math.abs(hand.x - l.x) < Math.abs(hand.x - r.x)
      const keep = (seen: boolean, before: Pt) => seen ? hand : before.y < .2 ? { x: before.x, y: OUT_OF_TOP } : undefined
      const left = keep(!!hand && isLeft, l), right = keep(!!hand && !isLeft, r)
      if (left && right) pair = [left, right]
    }
    if (!pair) return null
    last = pair
    const landmarks: Landmark[] = Array.from({ length: 33 }, () => ({ x: 0, y: 0, visibility: 0 }))
    pair.forEach(({ x, y }, i) => { landmarks[15 + i] = { x, y: Math.max(OUT_OF_TOP, y), visibility: 1 } })
    return landmarks
  })
}
function measureBench(frames: Frame[], video: Video): MeasureResult {
  const { poses, problems } = readBody(frames, [15, 16], '벤치 머리 쪽에서, 팔을 다 폈을 때도 양손이 화면 안에 있게 찍어 주세요.', video)
  if (problems.length) return { ok: false, problems }
  const grip = (p: Pt[]) => Math.hypot(p[16].x - p[15].x, p[16].y - p[15].y) || 1
  const height = smooth(poses.map(({ p }) => center(p[15], p[16]).y))
  const top = percentile(height, .05), range = percentile(height, .95) - top
  if (range < .15 * median(poses.map(({ p }) => grip(p)))) return { ok: false, problems: [noReps] }
  const depth = height.map(v => (v - top) / range) // 0 = 팔을 다 편 높이, 1 = 가장 내린 높이

  const { metrics } = exercisePlan.BENCH_PRESS, measure = (_: Metric, p: Pt[]) => (p[16].y - p[15].y) / grip(p) * 100
  const reps: Rep[] = []
  let low = -1, from = 0
  depth.forEach((d, i) => {
    if (d > .75 && (low < 0 || d > depth[low])) low = i
    if (low < 0 || d >= .25) return
    let middle = low
    while (depth[middle] >= .5) middle++
    reps.push({ BOTTOM: readMoment(poses, around(depth, low, from, middle - 1, .05), metrics, measure), ASCENT_MID: readMoment(poses, [Math.max(low + 1, middle - 2), Math.min(i, middle + 2)], metrics, measure) })
    from = i; low = -1
  })
  if (!reps.length) return { ok: false, problems: [noReps] }
  const cut = poses.some(({ p }) => Math.min(p[15].y, p[16].y) <= OUT_OF_TOP * video.height)
  return { ok: true, reps: reps.slice(0, 30), warnings: cut ? ['손이 화면 위로 나간 장면이 있어서 실제보다 덜 치우친 것으로 나올 수 있어요.'] : [] }
}

export function analyzeExercise(exercise: Exercise, frames: Frame[], video: Video): MeasureResult {
  return { SQUAT: measureSquat, DEADLIFT: measureDeadlift, BENCH_PRESS: measureBench }[exercise](frames, video)
}
export function toRequest(exercise: Exercise, reps: Rep[], pain?: Pain): AnalysisRequest {
  const { phases, metrics } = exercisePlan[exercise]
  return { exercise, analyzerVersion: ANALYZER_VERSION, pain: pain ?? null, measurements: phases.flatMap(phase => metrics.map(metric => ({ metric, phase, reps: reps.map(rep => ({ timeMs: rep[phase]!.timeMs, value: rep[phase]!.values[metric]! })) }))) }
}

/* ---------- 판정 (서버와 같은 규칙) ----------
 * 화면은 서버의 응답을 그대로 보여준다. evaluate는 서버와 규칙이 같은지 테스트로 확인할 때만 쓴다. */
export function round(value: number, digits: number) {
  const scale = 10 ** digits
  return Math.sign(value) * Math.floor(Math.abs(value) * scale + .5 + 1e-9) / scale || 0
}
const levelOf = (size: number, unit: Unit): Level => size >= thresholds[unit].notable - 1e-9 ? 'NOTABLE' : size >= thresholds[unit].slight - 1e-9 ? 'SLIGHT' : 'BALANCED'
export function judge(metric: Metric, phase: Phase, input: RepValue[]): Measurement {
  const unit = metricUnit[metric], reps = input.map(r => ({ ...r, value: round(r.value, 2) }))
  const middle = median(reps.map(r => r.value)), sign = Math.sign(middle)
  const affected = reps.filter(r => r.value * sign >= thresholds[unit].slight - 1e-9).length
  let level = levelOf(Math.abs(middle), unit)
  if (affected <= reps.length / 2) level = 'BALANCED'
  const closest = reps.reduce((best, r) => Math.abs(r.value - middle) < Math.abs(best.value - middle) - 1e-9 ? r : best)
  const balanced = level === 'BALANCED'
  return { metric, phase, value: round(Math.abs(middle), 1), unit, level, direction: balanced ? null : sign > 0 ? 'RIGHT' : 'LEFT', affectedReps: balanced ? 0 : affected, timeMs: closest.timeMs }
}
const levelRank: Level[] = ['BALANCED', 'SLIGHT', 'NOTABLE']
export const overall = (items: Measurement[]) => levelRank[Math.max(0, ...items.map(m => levelRank.indexOf(m.level)))]
export function summarize(a: Analysis): AnalysisSummary {
  const { id, exercise, repCount, overallLevel, pain, createdAt } = a
  return { id, exercise, repCount, overallLevel, pain, createdAt, issues: a.measurements.filter(m => m.level !== 'BALANCED').map(({ metric, phase, level, direction }) => ({ metric, phase, level, direction })) }
}

/* ---------- 화면에 쓰는 이름 ---------- */
export const exerciseNames: Record<Exercise, string> = { SQUAT: '스쿼트', DEADLIFT: '데드리프트', BENCH_PRESS: '벤치프레스' }
export const metricNames: Record<Metric, string> = { SHOULDER_TILT: '어깨 기울기', PELVIS_TILT: '골반 기울기', PELVIS_SHIFT: '골반 쏠림', KNEE_INWARD_DIFF: '무릎 모임', WRIST_HEIGHT_DIFF: '손목 높이', ELBOW_ANGLE_DIFF: '팔꿈치 각도' }
export const levelNames: Record<Level, string> = { BALANCED: '균형', SLIGHT: '약간 치우침', NOTABLE: '뚜렷하게 치우침' }
export const directionNames: Record<Direction, string> = { LEFT: '왼쪽', RIGHT: '오른쪽' }
export const painParts: Record<PainPart, string> = { SHOULDER: '어깨', ELBOW: '팔꿈치', LOWER_BACK: '허리', PELVIS: '골반', KNEE: '무릎', ANKLE: '발목' }
export const painTimings: Record<PainTiming, string> = { BEFORE: '운동 전', DURING: '운동 중', AFTER: '운동 직후', NEXT_DAY: '운동 다음 날' }
export function phaseName(phase: Phase, exercise: Exercise) {
  return phase === 'BOTTOM' ? (exercise === 'BENCH_PRESS' ? '바를 가장 내린 순간' : '가장 낮은 자세') : { LIFT_OFF: '바닥에서 드는 순간', LOCKOUT: '다 일어선 순간', ASCENT_MID: '올리는 중간' }[phase]
}
/** 사람이 읽는 한 문장. 균형이면 방향이 없다. */
export function describe({ metric, direction }: Pick<Issue, 'metric' | 'direction'>) {
  if (!direction) return '좌우가 고르게 움직였어요'
  const side = directionNames[direction]
  return { SHOULDER_TILT: `${side} 어깨가 더 낮아요`, PELVIS_TILT: `골반 ${side}이 더 낮아요`, PELVIS_SHIFT: `골반이 ${side}으로 쏠려요`, KNEE_INWARD_DIFF: `${side} 무릎이 더 안쪽으로 모여요`, WRIST_HEIGHT_DIFF: `${side} 손목이 더 낮아요`, ELBOW_ANGLE_DIFF: `${side} 팔꿈치가 더 굽혀져요` }[metric]
}
export const valueText = ({ value, unit }: Pick<Measurement, 'value' | 'unit'>) => unit === 'DEGREE' ? `${value.toFixed(1)}°` : `${value.toFixed(1)}%`

/** 서버의 기본 문장(TEMPLATE)과 같은 형식. */
export function evaluate(request: AnalysisRequest, id: number, createdAt: string): Analysis {
  const measurements = request.measurements.map(m => judge(m.metric, m.phase, m.reps))
  const overallLevel = overall(measurements), worst = measurements.filter(m => m.level === overallLevel && m.direction)
  const names = [...new Set(worst.map(m => metricNames[m.metric]))].join(', ')
  const sides = new Set(worst.map(m => m.direction))
  const summary = overallLevel === 'BALANCED' ? '측정한 항목에서 좌우가 고르게 움직였어요.' : `${names}에서 ${sides.size > 1 ? '좌우로' : `${directionNames[worst[0].direction!]}으로`} ${levelNames[overallLevel]}이 보였어요.`
  const tips = overallLevel === 'BALANCED' ? ['지금 자세를 유지하면서 같은 각도로 가끔 다시 측정해 보세요.'] : ['거울이나 영상으로 좌우 높이를 확인하며 천천히 움직여 보세요.']
  return { id, exercise: request.exercise, repCount: request.measurements[0].reps.length, overallLevel, pain: request.pain ?? null, measurements, feedback: { source: 'TEMPLATE', summary, tips }, createdAt }
}
