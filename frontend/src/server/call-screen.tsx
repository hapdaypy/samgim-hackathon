// 서버 모드의 통화 화면이 쓰는 영상통화 연결과 영상 태그.
import { useEffect, useRef, useState } from 'react'
import type { ActiveCall } from '../model'
import { request } from './api'
import type { IceServersDto } from './api'
import { useVideoCall } from './video-call'

/** fail은 /end를 부르고, 화면이 이유를 보여주는 동안 통화 화면을 유지해요. */
export function useLiveCall(call: ActiveCall, fail: (callId: number, reason?: string) => void) {
  const live = useVideoCall({
    callId: call.id, role: call.member ? 'TRAINER' : 'MEMBER',
    loadIceServers: async () => (await request<IceServersDto>(`/calls/${call.id}/ice-servers`)).iceServers as RTCIceServer[],
    onFail: () => fail(call.id),
  })
  useEffect(() => { if (live.error) fail(call.id, live.error) }, [live.error])
  return live
}

export function LiveVideo({ stream, muted = false, label, className }: { stream: MediaStream; muted?: boolean; label: string; className: string }) {
  const video = useRef<HTMLVideoElement>(null), [blocked, setBlocked] = useState(false)
  useEffect(() => {
    const element = video.current!
    element.srcObject = stream
    element.play().then(() => setBlocked(false), error => { if (error.name === 'NotAllowedError') setBlocked(true) })
  }, [stream])
  return <>
    <video ref={video} autoPlay playsInline muted={muted} aria-label={label} className={className} />
    {blocked && <button type="button" onClick={() => void video.current?.play().then(() => setBlocked(false))} className="absolute top-14 left-1/2 z-10 min-h-11 -translate-x-1/2 rounded-xl bg-white px-4 text-sm font-bold text-ink">소리 켜기</button>}
  </>
}
