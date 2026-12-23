// 영상 재생 칸. 재생 위치는 영상이 정하고, 관절선은 화면에 나온 장면의 시각에 맞춰 그려요.
import { useEffect, useMemo, useRef, useState } from 'react'
import type { RefObject } from 'react'
import { describe } from './imbalance'
import type { Landmark, Measurement } from './imbalance'
import type { Clip } from './model'
import { skeletonEdges, visible } from './pose-analysis'
import type { PoseTrack } from './pose-analysis'
import { Icon } from './ui'

export const sideColor = { LEFT: '#2f5bff', RIGHT: '#f0592a' }
export const timeLabel = (seconds: number) => `${Math.floor(seconds / 60).toString().padStart(2, '0')}:${Math.floor(seconds % 60).toString().padStart(2, '0')}`

/** 0~1 좌표로 나타낸 몸의 자리. 벤치프레스처럼 손만 찾았으면 크기를 몰라서 가운데만 맞춰요. */
type Body = { x: number; y: number; width?: number; height?: number }
type View = { left: number; top: number; width: number; height: number }
const maxZoom = 4

function bodyOf(track: PoseTrack): Body | undefined {
  const points = track.frames.flatMap(f => f.points.filter(visible))
  if (!points.length) return
  // 잠깐 튄 점 때문에 넓어지지 않게 양 끝 1%는 빼요.
  const range = (values: number[]) => { values.sort((a, b) => a - b); return [values[Math.floor((values.length - 1) * .01)], values[Math.ceil((values.length - 1) * .99)]] }
  const [x0, x1] = range(points.map(p => p.x)), [y0, y1] = range(points.map(p => p.y))
  if (!track.frames.some(f => visible(f.points[11]) && visible(f.points[27]))) return { x: (x0 + x1) / 2, y: (y0 + y1) / 2 }
  // 얼굴 점은 눈높이까지만 있어서 위쪽을 더 남겨요.
  const w = x1 - x0, h = y1 - y0, top = y0 - h * .16, bottom = y1 + h * .1
  return { x: (x0 + x1) / 2, y: (top + bottom) / 2, width: w * 1.3, height: bottom - top }
}
function place(size: number, box: number, center: number) {
  return size <= box ? (box - size) / 2 : Math.max(box - size, Math.min(0, box / 2 - center * size))
}

/** t초의 관절 위치. 앞뒤로 읽은 두 장면 사이를 이어서 끊기지 않게 해요. */
function pointsAt(track: PoseTrack, t: number): Landmark[] | undefined {
  const after = track.frames.findIndex(f => f.time >= t), next = track.frames[after], previous = after < 0 ? track.frames.at(-1) : track.frames[after - 1]
  if (previous && next && next.time - previous.time <= .2) {
    const k = next.time > previous.time ? (t - previous.time) / (next.time - previous.time) : 1
    return previous.points.map((p, i) => {
      const q = next.points[i]
      return { ...p, x: p.x + (q.x - p.x) * k, y: p.y + (q.y - p.y) * k, visibility: Math.min(p.visibility ?? 1, q.visibility ?? 1) }
    })
  }
  return [previous, next].find(f => f && Math.abs(f.time - t) <= .115)?.points
}

function PoseOverlay({ video, track, focus, view, hidden }: { video: HTMLVideoElement; track: PoseTrack; focus?: Measurement; view: View; hidden: boolean }) {
  // shownAt은 지금 보이는 장면의 시각이에요. 멈춘 채 크기만 바꿔도 같은 장면에 다시 그려요.
  const canvas = useRef<HTMLCanvasElement>(null), shownAt = useRef<number>(undefined)
  useEffect(() => {
    const el = canvas.current, ctx = el?.getContext('2d')
    if (!el || !ctx) return
    function paint(t: number) {
      if (!el || !ctx) return
      const w = el.clientWidth, h = el.clientHeight, px = window.devicePixelRatio || 1
      if (el.width !== Math.round(w * px) || el.height !== Math.round(h * px)) { el.width = Math.round(w * px); el.height = Math.round(h * px) }
      ctx.setTransform(px, 0, 0, px, 0, 0)
      ctx.clearRect(0, 0, w, h)
      const points = pointsAt(track, t)
      if (!points) return
      const at = (i: number) => ({ x: view.left + points[i].x * view.width, y: view.top + points[i].y * view.height })
      ctx.lineWidth = 2.5; ctx.strokeStyle = '#70e5ff'; ctx.fillStyle = '#effcff'; ctx.lineCap = 'round'
      ctx.shadowColor = '#0b1b39'; ctx.shadowBlur = 4
      ctx.beginPath()
      for (const [a, b] of skeletonEdges) if (visible(points[a]) && visible(points[b])) { const p = at(a), q = at(b); ctx.moveTo(p.x, p.y); ctx.lineTo(q.x, q.y) }
      ctx.stroke()
      points.forEach((point, i) => { if (visible(point)) { const p = at(i); ctx.beginPath(); ctx.arc(p.x, p.y, 3, 0, 2 * Math.PI); ctx.fill() } })
      if (!focus?.direction || Math.abs(t * 1000 - focus.timeMs) > 450) return
      const mid = (a: number, b: number) => ({ x: (at(a).x + at(b).x) / 2, y: (at(a).y + at(b).y) / 2 })
      const right = focus.direction === 'RIGHT'
      const line = { SHOULDER_TILT: [at(11), at(12)], PELVIS_TILT: [at(23), at(24)], PELVIS_SHIFT: [mid(27, 28), mid(23, 24)], KNEE_INWARD_DIFF: right ? [at(24), at(26), at(28)] : [at(23), at(25), at(27)], WRIST_HEIGHT_DIFF: [at(15), at(16)], ELBOW_ANGLE_DIFF: right ? [at(12), at(14), at(16)] : [at(11), at(13), at(15)] }[focus.metric]
      ctx.beginPath(); line.forEach((p, i) => i ? ctx.lineTo(p.x, p.y) : ctx.moveTo(p.x, p.y))
      ctx.lineJoin = 'round'; ctx.lineWidth = 11; ctx.strokeStyle = 'white'; ctx.stroke(); ctx.lineWidth = 7; ctx.strokeStyle = sideColor[focus.direction]; ctx.stroke()
    }
    paint(shownAt.current ?? video.currentTime)
    // currentTime은 화면에 나온 장면보다 앞서서, 브라우저가 알려 주는 장면의 시각을 써요.
    if ('requestVideoFrameCallback' in video) {
      const shown = (_: number, frame: VideoFrameCallbackMetadata) => { shownAt.current = frame.mediaTime; paint(frame.mediaTime); pending = video.requestVideoFrameCallback(shown) }
      let pending = video.requestVideoFrameCallback(shown)
      return () => video.cancelVideoFrameCallback(pending)
    }
    const media = video as HTMLVideoElement
    let pending = 0
    const tick = () => { paint(media.currentTime); pending = requestAnimationFrame(tick) }
    tick()
    return () => cancelAnimationFrame(pending)
  }, [video, track, focus, view])
  return <canvas aria-hidden="true" ref={canvas} className={`pointer-events-none absolute inset-0 h-full w-full ${hidden ? 'invisible' : ''}`}/>
}

/** track을 주면 몸에 맞춰 확대하고 확대·축소 버튼을 보여요. */
export function MediaPanel({ clip, label, clock, playing, source, track, skeleton = true, focus, onFail }: { clip?: Clip; label: string; clock: number; playing: boolean; source: RefObject<HTMLVideoElement | null>; track?: PoseTrack; skeleton?: boolean; focus?: Measurement; onFail?: () => void }) {
  const panel = useRef<HTMLDivElement>(null)
  const [loaded, setLoaded] = useState<{ video: HTMLVideoElement; width: number; height: number }>()
  const [box, setBox] = useState({ w: 0, h: 0 }), [zoom, setZoom] = useState<number>(), [error, setError] = useState(false)
  useEffect(() => { setError(false); setLoaded(undefined); setZoom(undefined) }, [clip?.url])
  useEffect(() => { const v = source.current; if (v) { if (playing) void v.play().catch(() => {}); else v.pause() } }, [source, playing, clip?.url])
  useEffect(() => {
    const el = panel.current
    if (!el) return
    const observer = new ResizeObserver(() => setBox({ w: el.clientWidth, h: el.clientHeight }))
    observer.observe(el)
    return () => observer.disconnect()
  }, [])
  const body = useMemo(() => track && bodyOf(track), [track])
  const base = loaded && box.w ? Math.min(box.w / loaded.width, box.h / loaded.height) : 0
  const fit = loaded && base && body?.width && body.height ? Math.max(1, Math.min(maxZoom, box.w / (body.width * loaded.width * base), box.h / (body.height * loaded.height * base))) : 1
  const scale = zoom ?? fit
  const view = useMemo(() => {
    if (!loaded || !base || !track) return
    const width = loaded.width * base * scale, height = loaded.height * base * scale
    return { width, height, left: place(width, box.w, body?.x ?? .5), top: place(height, box.h, body?.y ?? .5) }
  }, [loaded, base, scale, box, body, track])
  const tall = track && loaded && loaded.height > loaded.width
  return <div ref={panel} className={`relative isolate flex items-center justify-center overflow-hidden rounded-xl bg-[#0c1726] text-white ${tall ? 'aspect-[4/5] lg:aspect-square' : 'aspect-video'}`}>
    {clip?.url && !error ? <video aria-label={label} ref={source} src={clip.url} muted playsInline onError={() => { setError(true); onFail?.() }} onLoadedMetadata={e => { const v = e.currentTarget; v.currentTime = Math.min(clock, v.duration); setLoaded({ video: v, width: v.videoWidth, height: v.videoHeight }) }} style={view} className={`absolute max-w-none object-contain ${view ? '' : 'inset-0 h-full w-full'}`}/> : <span className="flex items-center gap-2 px-3 text-center text-sm"><Icon name="video"/>{error ? '영상을 불러올 수 없어요.' : '첨부된 영상이 없어요.'}</span>}
    {track && loaded && view && !error && <PoseOverlay track={track} video={loaded.video} focus={focus} view={view} hidden={!skeleton}/>}
    <span className="absolute top-2 left-2 rounded-lg bg-[#101828] px-2 py-1 text-xs font-bold">{label}</span><span className="absolute right-2 bottom-2 rounded-lg bg-[#101828] px-2 py-1 text-xs font-bold tabular-nums">{timeLabel(clock)}</span>
    {view && !error && <div role="group" aria-label="영상 크기" className="absolute top-2 right-2 flex overflow-hidden rounded-xl bg-[#101828]/85">
      <button type="button" aria-label="축소" disabled={scale <= 1} onClick={() => setZoom(Math.max(1, scale / 1.3))} className="grid h-11 w-11 place-items-center hover:bg-white/10 disabled:opacity-35"><Icon name="minus" size={18}/></button>
      <button type="button" aria-label="확대" disabled={scale >= maxZoom} onClick={() => setZoom(Math.min(maxZoom, scale * 1.3))} className="grid h-11 w-11 place-items-center hover:bg-white/10 disabled:opacity-35"><Icon name="plus" size={18}/></button></div>}
    {focus?.direction && Math.abs(clock * 1000 - focus.timeMs) <= 450 && <span style={{ background: sideColor[focus.direction] }} className="absolute bottom-2 left-2 rounded-lg px-2.5 py-1.5 text-sm font-bold">{describe(focus)}</span>}
  </div>
}

/** source를 MediaPanel에 넘기면 영상의 재생 위치를 그대로 따라가요. 영상이 없으면 시계로 흘러요. */
export function usePlayback(limit = 15, from = 0) {
  const source = useRef<HTMLVideoElement>(null)
  const [clock, setClock] = useState(from), [playing, setPlaying] = useState(false)
  useEffect(() => {
    if (!playing) return
    let prev = performance.now()
    const timer = window.setInterval(() => {
      const now = performance.now(), elapsed = (now - prev) / 1000, video = source.current
      prev = now
      if (!video) setClock(t => Math.min(limit, t + elapsed))
      else if (!video.seeking) setClock(video.ended ? limit : Math.min(limit, video.currentTime))
    }, 33)
    return () => window.clearInterval(timer)
  }, [playing, limit])
  useEffect(() => { if (clock >= limit && playing) setPlaying(false) }, [clock, playing, limit])
  function seek(at: number) {
    setClock(at)
    const video = source.current
    if (video) video.currentTime = Number.isFinite(video.duration) ? Math.min(at, video.duration) : at
  }
  return { clock, seek, playing, source, toggle: () => { if (clock >= limit) seek(0); setPlaying(!playing) } }
}
