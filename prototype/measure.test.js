import test from 'node:test';
import assert from 'node:assert/strict';
import { analyzeSquat, judge, toRequest, median } from './measure.js';

const W = 720, H = 1280;
// 정면을 보는 사람: 몸의 오른쪽은 화면 왼쪽(x가 작음)
function video({ lean = 0, standLean = 0, roll = 0, noise = 0, mirror = false, reps = 4, seed = 1 } = {}) {
  let s = seed;
  const rnd = () => { s = (s * 16807) % 2147483647; return (s / 2147483647 - 0.5) * 2 * noise; };
  const frames = [];
  for (let i = 0; i < 15 * (1 + reps * 3); i++) {
    const t = i / 15, p = t < 1 ? 0 : (1 - Math.cos(((t - 1) / 3) * 2 * Math.PI)) / 2;
    const side = standLean + lean * p, hipY = 700 + 200 * p, tilt = Math.tan((side * Math.PI) / 180);
    const cx = 360 - side * 3;
    const pt = { 11: [cx + 80, hipY - 260 - 80 * tilt], 12: [cx - 80, hipY - 260 + 80 * tilt], 23: [cx + 50, hipY - 50 * tilt], 24: [cx - 50, hipY + 50 * tilt],
      25: [430, (hipY + 1100) / 2], 26: [290, (hipY + 1100) / 2], 27: [430, 1100], 28: [290, 1100] };
    const lm = Array.from({ length: 33 }, () => ({ x: 0, y: 0, visibility: 1 }));
    const a = (roll * Math.PI) / 180;
    for (const [k, [x, y]] of Object.entries(pt)) {
      const dx = x - W / 2, dy = y - H / 2;
      const px = W / 2 + dx * Math.cos(a) - dy * Math.sin(a) + rnd(), py = H / 2 + dx * Math.sin(a) + dy * Math.cos(a) + rnd();
      lm[k] = { x: px / W, y: py / H, visibility: 1 };
    }
    if (mirror) { // 화면이 뒤집히면 MediaPipe는 왼쪽·오른쪽 이름도 반대로 붙인다
      for (const [l, r] of [[11, 12], [23, 24], [25, 26], [27, 28]]) [lm[l], lm[r]] = [{ ...lm[r], x: 1 - lm[r].x }, { ...lm[l], x: 1 - lm[l].x }];
    }
    frames.push({ timeMs: t * 1000, landmarks: lm, people: 1 });
  }
  return frames;
}
const run = (o, extra) => analyzeSquat(video(o), { width: W, height: H, ...extra });
const level = (r, m, kind = 'adjusted') => judge(r.reps.map((x) => x[kind][m]), m === 'PELVIS_SHIFT' ? 'PERCENT' : 'DEGREE');

test('균형 잡힌 스쿼트는 균형', () => {
  const r = run({ noise: 4 });
  assert.equal(r.ok, true); assert.equal(r.reps.length, 4);
  for (const m of ['SHOULDER_TILT', 'PELVIS_SHIFT', 'KNEE_INWARD_DIFF']) assert.equal(level(r, m).level, 'BALANCED', m);
});
test('오른쪽·왼쪽으로 기울면 방향이 맞음', () => {
  for (const [lean, dir] of [[12, 'RIGHT'], [-12, 'LEFT']]) {
    const r = run({ lean, noise: 4 });
    assert.equal(level(r, 'SHOULDER_TILT').direction, dir); assert.equal(level(r, 'PELVIS_SHIFT').direction, dir);
    assert.ok(Math.abs(Math.abs(level(r, 'SHOULDER_TILT').value) - 12) < 2);
  }
});
test('카메라가 7도 기울어도 보정값은 균형, 보정 전은 치우침', () => {
  for (const roll of [7, -7]) {
    const r = run({ roll });
    assert.equal(level(r, 'SHOULDER_TILT', 'raw').level, 'SLIGHT');
    assert.notEqual(level(r, 'PELVIS_SHIFT', 'raw').level, 'BALANCED');
    for (const m of ['SHOULDER_TILT', 'PELVIS_TILT', 'PELVIS_SHIFT', 'KNEE_INWARD_DIFF']) assert.ok(Math.abs(level(r, m).value) < 1, `${m} ${level(r, m).value}`);
  }
});
test('반전 영상은 설정을 켜면 방향이 바로잡힘', () => {
  assert.equal(level(run({ lean: 12, mirror: true }), 'SHOULDER_TILT').direction, 'LEFT');
  assert.equal(level(run({ lean: 12, mirror: true }, { mirrored: true }), 'SHOULDER_TILT').direction, 'RIGHT');
});
test('뒷모습은 자동으로 알아보고 방향이 맞음', () => {
  for (const [lean, dir] of [[12, 'RIGHT'], [-12, 'LEFT']]) {
    const f = video({ lean, noise: 3 }); // 뒤에서 보면 화면 x만 뒤집히고 몸의 좌우 이름은 그대로다
    f.forEach((x) => x.landmarks.forEach((p) => { p.x = 1 - p.x; }));
    const r = analyzeSquat(f, { width: W, height: H });
    assert.equal(r.facing, 'BACK');
    for (const m of ['SHOULDER_TILT', 'PELVIS_SHIFT']) assert.equal(level(r, m).direction, dir, m);
  }
  assert.equal(run({}).facing, 'FRONT');
});
test('두 명 이상이 자주 잡히거나 옆모습이면 분석 불가', () => {
  const many = video({});
  many.forEach((f, i) => { if (i % 5 === 0) f.people = 2; });
  assert.equal(analyzeSquat(many, { width: W, height: H }).ok, false);
  const side = video({});
  side.forEach((f) => f.landmarks.forEach((p, i) => { if ([11, 12].includes(i)) p.x = 0.5 + (p.x - 0.5) * 0.2; }));
  const r = analyzeSquat(side, { width: W, height: H });
  assert.equal(r.ok, false);
  assert.ok(r.problems.some((t) => t.includes('옆모습')));
});
test('첫 동작 전 선 자세가 없으면 분석 불가', () => {
  const f = video({});
  const firstDown = f.findIndex((x) => x.landmarks[23].y > f[0].landmarks[23].y + 0.02);
  const r = analyzeSquat(f.slice(Math.max(0, firstDown - 2)), { width: W, height: H });
  assert.equal(r.ok, false);
  assert.ok(r.problems.some((t) => t.includes('0.5초')), r.problems.join());
});
test('1회도 마치지 못했거나 관절이 안 보이면 실패', () => {
  assert.equal(run({ reps: 1 }).ok, true);
  assert.equal(run({ reps: 0 }).ok, false);
  const f = video(); f.forEach((x, i) => { if (i % 2) x.landmarks = null; });
  assert.equal(analyzeSquat(f, { width: W, height: H }).ok, false);
  assert.equal(analyzeSquat([], { width: W, height: H }).ok, false);
});
test('무릎 모임: 오른쪽 무릎만 안쪽이면 양수, 대칭이면 0', async () => {
  const { measureBody } = await import('./measure.js');
  const P = (x, y) => ({ x, y });
  const body = (rk) => ({ shoulder: { L: P(440, 300), R: P(280, 300) }, hip: { L: P(410, 600), R: P(310, 600) }, knee: { L: P(430, 800), R: P(rk, 800) }, ankle: { L: P(430, 1000), R: P(290, 1000) } });
  assert.ok(Math.abs(measureBody(body(290)).KNEE_INWARD_DIFF) < 0.5);
  assert.ok(measureBody(body(330)).KNEE_INWARD_DIFF > 5);
  assert.ok(measureBody(body(250)).KNEE_INWARD_DIFF < -5);
});
test('요청 JSON이 명세의 스쿼트 형식과 같음', () => {
  const q = toRequest(run({ lean: 8 }).reps);
  assert.deepEqual(q.measurements.map((m) => m.metric), ['SHOULDER_TILT', 'PELVIS_TILT', 'PELVIS_SHIFT', 'KNEE_INWARD_DIFF']);
  assert.ok(q.measurements.every((m) => m.reps.length === 4 && m.reps.every((r) => Number.isInteger(r.timeMs) && Number.isFinite(r.value))));
  assert.equal(median([1, 3, 2, 10]), 2.5);
});
