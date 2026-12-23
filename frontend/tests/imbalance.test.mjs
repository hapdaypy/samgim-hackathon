import assert from 'node:assert/strict'
import { test } from 'node:test'
import { analyzeExercise, evaluate, handsToLandmarks, exercisePlan, judge, toRequest } from '../src/imbalance.ts'

const reps = (...values) => values.map((value, i) => ({ timeMs: 1000 * (i + 1), value }))
test('명세의 스쿼트 요청 예시가 응답 예시와 같다', () => {
  const t = [1800, 5200, 8700], row = (metric, v) => ({ metric, phase: 'BOTTOM', reps: v.map((value, i) => ({ timeMs: t[i], value })) })
  const pain = { part: 'KNEE', level: 4, timing: 'DURING' }
  const a = evaluate({ exercise: 'SQUAT', analyzerVersion: '1.0', pain, measurements: [row('SHOULDER_TILT', [1.1, -.4, .9]), row('PELVIS_TILT', [7.2, 6.4, 8.1]), row('PELVIS_SHIFT', [13.5, 8.2, 14]), row('KNEE_INWARD_DIFF', [-2, 1.5, -1.2])] }, 501, 'x')
  assert.equal(a.overallLevel, 'SLIGHT'); assert.equal(a.repCount, 3); assert.deepEqual(a.pain, pain)
  assert.deepEqual(a.measurements.map(m => [m.value, m.unit, m.level, m.direction, m.affectedReps, m.timeMs]), [
    [.9, 'DEGREE', 'BALANCED', null, 0, 8700], [7.2, 'DEGREE', 'SLIGHT', 'RIGHT', 3, 1800], [13.5, 'PERCENT', 'SLIGHT', 'RIGHT', 2, 1800], [1.2, 'DEGREE', 'BALANCED', null, 0, 8700]])
})
test('판정 경계', () => {
  const level = (metric, ...v) => judge(metric, 'BOTTOM', reps(...v))
  assert.equal(level('PELVIS_TILT', 4.99, 4.99, 5, 5).level, 'BALANCED'); assert.equal(level('PELVIS_TILT', 4.99, 4.99, 5, 5).value, 5)
  assert.equal(level('PELVIS_TILT', 4.995, 4.995, 4.995).level, 'SLIGHT')
  assert.equal(level('PELVIS_TILT', -10, -10, -10).level, 'NOTABLE'); assert.equal(level('PELVIS_TILT', -10, -10, -10).direction, 'LEFT')
  assert.equal(level('PELVIS_SHIFT', 9.99, 9.99, 9.99).level, 'BALANCED'); assert.equal(level('PELVIS_SHIFT', 20, 20, 20).level, 'NOTABLE')
  assert.equal(level('PELVIS_TILT', 0, 0, 11, 11).level, 'BALANCED')
})

const W = 1000, H = 1000
// 뒤에서 본 사람(오른쪽이 화면 오른쪽). d는 내려간 정도, 최저점에서 골반이 오른쪽으로 기울고 쏠린다.
function person(exercise, d, { tilt = 8, shift = 14, roll = 0, low = 0, lean = 0 } = {}) {
  const p = Array.from({ length: 33 }, () => [500, 500])
  const set = (l, r, half, y, dx = 0, dy = 0) => { p[l] = [500 - half + dx, y - dy]; p[r] = [500 + half + dx, y + dy] }
  if (exercise === 'BENCH_PRESS') { // 머리 쪽에서: 몸의 오른쪽이 화면 오른쪽
    p[11] = [400, 600]; p[12] = [600, 600]
    p[15] = [380, 200 + 300 * d]; p[16] = [620, 200 + 300 * d + 24 * Math.sin(Math.PI * d) + low]
    p[13] = [380 - 90 * d, 400 + 60 * d]; p[14] = [620 + 90 * d, 400 + 60 * d]
  } else {
    const hipY = 500 + 180 * d
    set(11, 12, 100, hipY - 230, 0, 100 * Math.tan(lean * Math.PI / 180)); set(23, 24, 50, hipY, 2 * shift * d, 50 * Math.tan(tilt * d * Math.PI / 180)); set(25, 26, 60 + 40 * d, 700); set(27, 28, 60, 900)
  }
  const c = Math.cos(roll), s = Math.sin(roll)
  return p.map(([x, y]) => ({ x: (500 + (x - 500) * c - (y - 500) * s) / W, y: (500 + (x - 500) * s + (y - 500) * c) / H, visibility: 1 }))
}
function video(exercise, count, options = {}) {
  const frames = []
  for (let i = 0; i < 15 * (1.5 + 3 * count + 1); i++) {
    const t = i / 15, u = t - 1.5, d = u > 0 && u < 3 * count ? (1 - Math.cos(2 * Math.PI * u / 3)) / 2 : 0
    let landmarks = person(exercise, d, options)
    if (options.mirror) { const s = [...landmarks]; for (let k = 11; k < 33; k += 2) { s[k] = landmarks[k + 1] ?? landmarks[k]; if (landmarks[k + 1]) s[k + 1] = landmarks[k] } landmarks = s.map(p => ({ ...p, x: 1 - p.x })) }
    frames.push({ timeMs: Math.round(t * 1000), landmarks, people: 1 })
  }
  return frames
}
const run = (exercise, count, options = {}, mirrored = !!options.mirror) => analyzeExercise(exercise, video(exercise, count, options), { width: W, height: H, mirrored })
test('스쿼트: 회차마다 골반 기울기와 쏠림을 오른쪽 양수로 잰다', () => {
  for (const options of [{}, { roll: .12 }, { mirror: true }]) {
    const r = run('SQUAT', 3, options); assert.ok(r.ok, JSON.stringify(r)); assert.equal(r.reps.length, 3)
    for (const rep of r.reps) { assert.ok(Math.abs(rep.BOTTOM.values.PELVIS_TILT - 8) < .6, JSON.stringify(rep)); assert.ok(Math.abs(rep.BOTTOM.values.PELVIS_SHIFT - 14) < 1); assert.ok(Math.abs(rep.BOTTOM.values.SHOULDER_TILT) < .5) }
  }
  assert.ok(run('SQUAT', 3, { mirror: true }, false).reps[0].BOTTOM.values.PELVIS_TILT < -7)
})
test('세 종목 모두 명세의 항목·시점 조합과 순서를 지킨다', () => {
  for (const exercise of Object.keys(exercisePlan)) {
    const r = run(exercise, 4); assert.ok(r.ok, exercise + JSON.stringify(r))
    const q = toRequest(exercise, r.reps), { phases, metrics } = exercisePlan[exercise]
    assert.equal(q.measurements.length, phases.length * metrics.length)
    const times = phases.map(p => q.measurements.find(m => m.phase === p).reps.map(x => x.timeMs))
    const order = times[0].flatMap((_, i) => times.map(t => t[i])); assert.equal(order.length, 4 * phases.length)
    assert.ok(order.every((t, i) => !i || t > order[i - 1]), exercise + order)
  }
  assert.ok(run('BENCH_PRESS', 3).reps[0].ASCENT_MID.values.WRIST_HEIGHT_DIFF > 8)
})
test('벤치프레스: 시작부터 기울어진 손목 높이도 방향대로 불균형이다', () => {
  for (const [low, sign] of [[60, 1], [-60, -1]]) for (const mirror of [false, true]) {
    const r = run('BENCH_PRESS', 3, { low, mirror }); assert.ok(r.ok, JSON.stringify(r))
    for (const rep of r.reps) assert.ok(sign * rep.BOTTOM.values.WRIST_HEIGHT_DIFF > 20, JSON.stringify(rep))
  }
})
test('벤치프레스: 손을 화면 왼쪽·오른쪽으로 나누고, 위로 나간 손은 위쪽 끝으로 본다', () => {
  const l = { x: .3, y: .3 }, r = { x: .7, y: .05 }, at = (f, i) => f && [f[i].x, f[i].y]
  const [first, swapped, cut, none] = handsToLandmarks([[l, r], [r, l], [l], []])
  assert.deepEqual([at(first, 15), at(first, 16)], [[.3, .3], [.7, .05]]); assert.deepEqual(swapped, first)
  assert.deepEqual([at(cut, 15), at(cut, 16)], [[.3, .3], [.7, .01]])
  assert.equal(none, null)
  assert.equal(handsToLandmarks([[l]])[0], null)
  assert.equal(handsToLandmarks([[l, { x: .7, y: .5 }], [l]])[1], null)
})
test('벤치프레스: 멈춘 채 시작하지 않아도 반복을 찾는다', () => {
  const r = analyzeExercise('BENCH_PRESS', video('BENCH_PRESS', 3, { low: 60 }).slice(45), { width: W, height: H, mirrored: false })
  assert.ok(r.ok, JSON.stringify(r)); assert.equal(r.reps.length, 3)
})
test('데드리프트: 시작부터 기운 어깨도 방향대로 불균형이다', () => {
  for (const lean of [12, -12]) for (const options of [{ lean }, { lean, roll: .12 }, { lean, mirror: true }]) {
    const r = run('DEADLIFT', 3, options); assert.ok(r.ok, JSON.stringify(r)); assert.equal(r.reps.length, 3)
    for (const rep of r.reps) for (const phase of ['LIFT_OFF', 'LOCKOUT']) assert.ok(Math.abs(rep[phase].values.SHOULDER_TILT - lean) < 1, JSON.stringify(rep))
  }
})
test('분석할 수 없는 영상은 이유를 돌려준다', () => {
  const reason = r => { assert.equal(r.ok, false); return r.problems[0].reason }
  assert.ok(run('SQUAT', 1).ok)
  for (const exercise of Object.keys(exercisePlan)) assert.match(reason(run(exercise, 0)), /0회/, exercise)
  const f = video('SQUAT', 3), size = { width: W, height: H, mirrored: false }
  assert.match(reason(analyzeExercise('SQUAT', f.slice(22), size)), /기준 자세/)
  assert.match(reason(analyzeExercise('SQUAT', f.map((x, i) => i % 3 ? x : { ...x, landmarks: null }), size)), /관절/)
  assert.match(reason(analyzeExercise('SQUAT', f.map((x, i) => i % 5 ? x : { ...x, people: 2 }), size)), /여러 사람/)
  assert.match(reason(analyzeExercise('SQUAT', f.map(x => ({ ...x, landmarks: x.landmarks.map(p => ({ ...p, x: .5 + (p.x - .5) * .3 })) })), size)), /옆/)
})
test('스쿼트 계산 코드가 prototype/measure.js와 같다', async () => {
  const { readFile } = await import('node:fs/promises')
  const read = async path => (await readFile(new URL(path, import.meta.url), 'utf8')).replace(/\r\n/g, '\n')
  assert.equal(await read('../src/measure.js'), await read('../../prototype/measure.js'))
})
