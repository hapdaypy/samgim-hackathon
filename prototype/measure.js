// 스쿼트 좌우 불균형 측정. 화면·MediaPipe에 의존하지 않는다.
// 부호 규칙: 양수 = 운동하는 사람의 오른쪽. (docs/api/02-analysis.md)

const J = {
  shoulder: [11, 12], hip: [23, 24], knee: [25, 26], ankle: [27, 28], // [왼쪽, 오른쪽]
};
const NEEDED = Object.values(J).flat();

export const METRICS = {
  SHOULDER_TILT: { name: '어깨 기울기', unit: 'DEGREE' },
  PELVIS_TILT: { name: '골반 기울기', unit: 'DEGREE' },
  PELVIS_SHIFT: { name: '골반 쏠림', unit: 'PERCENT' },
  KNEE_INWARD_DIFF: { name: '무릎 모임 차이', unit: 'DEGREE' },
};

export const DEFAULT_THRESHOLDS = { DEGREE: [5, 10], PERCENT: [10, 20] };

export const median = (a) => {
  if (!a.length) return NaN;
  const s = [...a].sort((x, y) => x - y), m = s.length >> 1;
  return s.length % 2 ? s[m] : (s[m - 1] + s[m]) / 2;
};
const percentile = (a, p) => [...a].sort((x, y) => x - y)[Math.floor((a.length - 1) * p)];
const mid = (a, b) => ({ x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 });
const deg = (r) => (r * 180) / Math.PI;

/** MediaPipe 좌표(0~1)를 픽셀로 바꾼다. 좌우 반전 영상이면 x와 좌우 관절을 함께 뒤집는다. */
export function toBody(landmarks, width, height, mirrored = false) {
  const at = (i) => ({ x: (mirrored ? 1 - landmarks[i].x : landmarks[i].x) * width, y: landmarks[i].y * height });
  const body = {};
  for (const [name, [l, r]] of Object.entries(J)) {
    body[name] = mirrored ? { L: at(r), R: at(l) } : { L: at(l), R: at(r) };
  }
  return body;
}

function rotate(body, angle) {
  const c = Math.cos(angle), s = Math.sin(angle);
  const turn = (p) => ({ x: p.x * c - p.y * s, y: p.x * s + p.y * c });
  return Object.fromEntries(Object.entries(body).map(([k, v]) => [k, { L: turn(v.L), R: turn(v.R) }]));
}

const shoulderWidth = (b) => Math.hypot(b.shoulder.R.x - b.shoulder.L.x, b.shoulder.R.y - b.shoulder.L.y);
const tilt = ({ L, R }) => deg(Math.atan2(R.y - L.y, Math.abs(R.x - L.x)));

/** 무릎이 엉덩이-발목 선에서 몸 안쪽으로 벗어난 각도. 양수 = 안쪽으로 모임 */
export function kneeInward(H, K, A, center) {
  const dx = A.x - H.x, dy = A.y - H.y, len = Math.hypot(dx, dy);
  const cross = (P) => ((P.x - H.x) * dy - (P.y - H.y) * dx) / len;
  const along = ((K.x - H.x) * dx + (K.y - H.y) * dy) / len;
  return deg(Math.atan2(cross(K) * Math.sign(cross(center) || 1), along));
}

// 뒷모습이면 화면 왼쪽이 몸의 왼쪽이므로 화면 x로 재는 항목의 부호를 뒤집는다.
export function measureBody(b, back = false) {
  const sw = shoulderWidth(b), flip = back ? -1 : 1;
  return {
    SHOULDER_TILT: tilt(b.shoulder),
    PELVIS_TILT: tilt(b.hip),
    PELVIS_SHIFT: (flip * (mid(b.ankle.L, b.ankle.R).x - mid(b.hip.L, b.hip.R).x) / sw) * 100,
    KNEE_INWARD_DIFF: (() => {
      const c = mid(b.hip.L, b.hip.R);
      return kneeInward(b.hip.R, b.knee.R, b.ankle.R, c) - kneeInward(b.hip.L, b.knee.L, b.ankle.L, c);
    })(),
  };
}

/** 골반이 발목에서 얼마나 내려왔는지로 반복을 찾는다. 0 = 선 자세 */
export function findReps(times, heights, { down = 0.2, up = 0.1 } = {}) {
  const smooth = heights.map((_, i) => median(heights.slice(Math.max(0, i - 2), i + 3)));
  const standing = percentile(smooth, 0.9);
  const depth = smooth.map((h) => 1 - h / standing);
  const reps = [];
  let ready = false, start = -1;
  depth.forEach((d, i) => {
    if (d < up) {
      if (start >= 0) {
        const peak = Math.max(...depth.slice(start, i));
        const window = [];
        for (let k = start; k < i; k++) if (depth[k] >= peak - 0.03) window.push(k);
        const center = window[window.length >> 1];
        reps.push({ start, end: i, bottom: center, window, timeMs: Math.round(times[center]), depth: peak });
        start = -1;
      }
      ready = true;
    } else if (ready && start < 0 && d > down) {
      start = i;
    }
  });
  return { reps, depth };
}

/**
 * @param frames [{ timeMs, landmarks, people }] 사람이 없으면 landmarks는 null
 * @returns {{ ok, problems, warnings, cameraRoll, baseline, reps }}
 */
export function analyzeSquat(frames, { width, height, mirrored = false, minReps = 1 }) {
  const problems = [], warnings = [];
  const good = frames.filter((f) => f.landmarks && NEEDED.every((i) => (f.landmarks[i].visibility ?? 1) >= 0.5));
  const visible = frames.length ? good.length / frames.length : 0;
  const result = { ok: false, problems, warnings, visible, reps: [] };

  if (visible < 0.8) problems.push(`어깨부터 발목까지 모두 보이는 장면이 ${Math.round(visible * 100)}%뿐입니다(80% 필요).`);
  if (frames.filter((f) => f.people > 1).length > frames.length * 0.1) problems.push('두 명 이상 잡힌 장면이 10%를 넘습니다. 혼자 나오게 다시 찍어 주세요.');
  if (good.length < 10) return result;

  const bodies = good.map((f) => toBody(f.landmarks, width, height, mirrored));
  const times = good.map((f) => f.timeMs);
  const { reps } = findReps(times, bodies.map((b) => mid(b.ankle.L, b.ankle.R).y - mid(b.hip.L, b.hip.R).y));
  if (reps.length < minReps) problems.push(`완료된 스쿼트가 ${reps.length}회입니다(${minReps}회 필요). 선 자세로 시작하고 끝나야 합니다.`);
  if (!reps.length) return result;

  // 첫 반복 전에 가장 곧게 선 장면들을 기준 자세로 쓴다.
  const legs = bodies.map((b) => mid(b.ankle.L, b.ankle.R).y - mid(b.hip.L, b.hip.R).y);
  const before = legs.slice(0, reps[0].start);
  const tall = percentile(before, 0.9);
  const stand = before.flatMap((h, i) => (h >= tall * 0.95 ? [i] : []));
  if (!stand.length || times[stand[stand.length - 1]] - times[stand[0]] < 500) {
    problems.push('첫 동작 전에 바로 선 자세가 0.5초 이상 필요합니다. 선 채로 1~2초 있다가 시작해 주세요.');
    return result;
  }

  // 선 자세의 발목→골반 축을 수직으로 본다. 카메라가 기운 만큼을 되돌리기 위해서다.
  const roll = median(stand.map((i) => {
    const h = mid(bodies[i].hip.L, bodies[i].hip.R), a = mid(bodies[i].ankle.L, bodies[i].ankle.R);
    return Math.atan2(h.x - a.x, a.y - h.y);
  }));
  const upright = bodies.map((b) => rotate(b, -roll));
  // 좌우 반전을 바로잡은 뒤 몸의 오른쪽 어깨가 화면 오른쪽에 있으면 뒷모습이다.
  const back = median(stand.map((i) => bodies[i].shoulder.R.x - bodies[i].shoulder.L.x)) > 0;
  const over = (list, idx) => Object.fromEntries(Object.keys(METRICS).map((m) => [m, median(idx.map((i) => measureBody(list[i], back)[m]))]));
  const baseline = over(upright, stand);

  const torso = median(stand.map((i) => Math.abs(mid(bodies[i].hip.L, bodies[i].hip.R).y - mid(bodies[i].shoulder.L, bodies[i].shoulder.R).y)));
  if (median(stand.map((i) => shoulderWidth(bodies[i]))) / torso < 0.5) problems.push('옆모습으로 보입니다. 뒤에서 양쪽 어깨와 골반이 모두 보이게 찍어 주세요.');
  if (Math.abs(deg(roll)) > 10) warnings.push('카메라나 몸이 많이 기울어 있습니다.');

  result.reps = reps.map((r) => {
    const adjusted = over(upright, r.window);
    for (const m of Object.keys(METRICS)) adjusted[m] -= baseline[m];
    return { timeMs: r.timeMs, depth: r.depth, raw: over(bodies, r.window), adjusted };
  });
  return Object.assign(result, { ok: problems.length === 0, facing: back ? 'BACK' : 'FRONT', cameraRoll: deg(roll), baseline });
}

/** 서버가 할 판정과 같은 계산. 시험 화면에서 결과를 보기 위한 것이다. */
export function judge(values, unit, thresholds = DEFAULT_THRESHOLDS) {
  const [slight, notable] = thresholds[unit];
  const m = median(values);
  const affected = values.filter((v) => v * m > 0 && Math.abs(v) >= slight).length;
  const balanced = Math.abs(m) < slight || affected * 2 <= values.length;
  return {
    value: m,
    level: balanced ? 'BALANCED' : Math.abs(m) >= notable ? 'NOTABLE' : 'SLIGHT',
    direction: balanced ? null : m > 0 ? 'RIGHT' : 'LEFT',
    affectedReps: balanced ? 0 : affected,
  };
}

/** POST /analyses 요청 본문 */
export function toRequest(reps) {
  return {
    exercise: 'SQUAT',
    analyzerVersion: 'proto-0.1',
    measurements: Object.keys(METRICS).map((metric) => ({
      metric, phase: 'BOTTOM',
      reps: reps.map((r) => ({ timeMs: r.timeMs, value: Math.round(r.adjusted[metric] * 100) / 100 })),
    })),
  };
}
