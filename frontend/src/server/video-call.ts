// 1:1 영상통화(docs/api/05-call.md). 영상과 소리는 WebRTC로 주고받고 신호는 realtime으로 보낸다.
// realtime.start는 부르는 쪽에서 이미 했어야 한다.
import { useEffect, useMemo, useRef, useState } from 'react'
import { realtime } from './realtime'

export type VideoCallState = {
  phase: 'PREPARING' | 'CONNECTING' | 'CONNECTED' | 'RECONNECTING' | 'ENDED'
  localStream?: MediaStream; remoteStream?: MediaStream
  mic: boolean; camera: boolean; front: boolean; sharing: boolean
  messages: { text: string; mine: boolean; sentAt: string }[]
  error?: string
}

type Options = {
  callId: number; role: 'MEMBER' | 'TRAINER'
  loadIceServers: () => Promise<RTCIceServer[]>
  onFail: () => void
}

type Signal =
  | { callId: number; kind: 'READY'; payload: null }
  | { callId: number; kind: 'OFFER' | 'ANSWER'; payload: RTCSessionDescriptionInit }
  | { callId: number; kind: 'ICE'; payload: RTCIceCandidateInit }

const RECONNECT_LIMIT = 30_000
const CHAT_LIMIT = 500
const messages = {
  denied: '카메라·마이크 권한이 없어 통화를 시작하지 못했어요. 브라우저에서 허용한 뒤 다시 요청해 주세요.',
  device: '카메라·마이크를 열 수 없어 통화를 시작하지 못했어요. 장치를 확인한 뒤 다시 요청해 주세요.',
  connect: '통화를 연결하지 못했어요. 잠시 뒤 다시 요청해 주세요.',
  lost: '영상 연결이 끊겨 통화를 끝냈어요.',
}
const initial: VideoCallState = { phase: 'PREPARING', mic: false, camera: false, front: true, sharing: false, messages: [] }

async function openMedia() {
  try {
    return await navigator.mediaDevices.getUserMedia({ audio: true, video: { facingMode: 'user' } })
  } catch (error) {
    // 카메라가 없으면 소리로만 이어간다.
    if ((error as DOMException).name !== 'NotFoundError') throw error
    return navigator.mediaDevices.getUserMedia({ audio: true })
  }
}

/** 사용자가 선택 창을 닫은 것은 오류가 아니다. */
const isCancel = (error: unknown) => ['NotAllowedError', 'AbortError'].includes((error as DOMException).name)

function openCall({ callId, role }: Options, options: () => Options, update: (change: (state: VideoCallState) => VideoCallState) => void) {
  const patch = (change: Partial<VideoCallState>) => update(state => ({ ...state, ...change }))
  let closed = false
  let pc: RTCPeerConnection | undefined
  let videoSender: RTCRtpSender | undefined
  let microphone: MediaStreamTrack | undefined
  let camera: MediaStreamTrack | undefined
  let screen: MediaStreamTrack | undefined
  let cameraOn = false
  let front = true
  let flipping = false
  let choosingScreen = false
  let replied = false
  let offered = false
  let everConnected = false
  let lostTimer: ReturnType<typeof setTimeout> | undefined
  let work = Promise.resolve()
  const outbox: [string, unknown][] = []
  const candidates: RTCIceCandidateInit[] = []
  const remoteTracks: MediaStreamTrack[] = []

  /** 끊겨 있으면 모아 뒀다가 다시 연결된 뒤 순서대로 보낸다. */
  function send(type: string, data: unknown) {
    outbox.push([type, data])
    flush()
  }
  function flush() {
    while (outbox.length && realtime.send(...outbox[0])) outbox.shift()
  }
  const signal = (kind: Signal['kind'], payload: unknown) => send('CALL_SIGNAL', { callId, kind, payload })

  const video = () => screen ?? camera
  function showLocal() {
    const tracks = [microphone, video()].filter(track => track !== undefined)
    patch({ localStream: new MediaStream(tracks), camera: cameraOn, front, sharing: screen !== undefined })
  }
  async function sendVideo() {
    showLocal()
    await videoSender?.replaceTrack(video() ?? null)
  }

  function close(error?: string) {
    if (closed) return
    closed = true
    clearTimeout(lostTimer)
    unsubscribe.forEach(off => off())
    for (const track of [microphone, camera, screen]) track?.stop()
    pc?.close()
    patch({ phase: 'ENDED', localStream: undefined, remoteStream: undefined, mic: false, camera: false, sharing: false, error })
  }
  function fail(error: string) {
    if (closed) return
    close(error)
    options().onFail()
  }

  function connectionChanged() {
    if (closed || !pc) return
    const state = pc.connectionState
    if (state === 'connected') {
      everConnected = true
      clearTimeout(lostTimer)
      lostTimer = undefined
      patch({ phase: 'CONNECTED' })
      send('CALL_CONNECTED', { callId })
    } else if (everConnected && (state === 'disconnected' || state === 'failed')) {
      patch({ phase: 'RECONNECTING' })
      lostTimer ??= setTimeout(() => fail(messages.lost), RECONNECT_LIMIT)
    }
  }

  async function setRemote(description: RTCSessionDescriptionInit) {
    await pc!.setRemoteDescription(description)
    // 기다리지 않는다: 잘못된 후보 하나가 뒤의 신호를 막지 않는다.
    for (const candidate of candidates.splice(0)) pc!.addIceCandidate(candidate).catch(console.warn)
  }

  async function receive({ kind, payload }: Signal) {
    if (closed) return
    if (kind === 'ICE') {
      if (pc?.remoteDescription) pc.addIceCandidate(payload).catch(console.warn)
      else candidates.push(payload)
      return
    }
    // 준비 전에 온 READY는 버린다. 준비되면 이쪽이 READY를 보내고 상대가 답한다.
    if (!pc) return
    if (kind === 'READY') {
      if (!replied) {
        replied = true
        signal('READY', null)
      }
      if (role === 'MEMBER' && !offered) {
        offered = true
        await pc.setLocalDescription()
        signal('OFFER', pc.localDescription!.toJSON())
      }
    } else if (kind === 'OFFER' && role === 'TRAINER') {
      await setRemote(payload)
      if (!videoSender) {
        // 카메라가 없어도 나중에 화면을 공유할 수 있게 보내는 방향을 열어 둔다.
        const transceiver = pc.getTransceivers().find(t => t.receiver.track.kind === 'video')
        if (transceiver) {
          transceiver.direction = 'sendrecv'
          videoSender = transceiver.sender
          await videoSender.replaceTrack(video() ?? null)
        }
      }
      await pc.setLocalDescription()
      signal('ANSWER', pc.localDescription!.toJSON())
    } else if (kind === 'ANSWER' && role === 'MEMBER') {
      await setRemote(payload)
    }
  }

  async function prepare() {
    let stream: MediaStream
    try {
      stream = await openMedia()
    } catch (error) {
      return fail((error as DOMException).name === 'NotAllowedError' ? messages.denied : messages.device)
    }
    if (closed) return stream.getTracks().forEach(track => track.stop())
    microphone = stream.getAudioTracks()[0]
    camera = stream.getVideoTracks()[0]
    cameraOn = camera !== undefined
    patch({ mic: microphone !== undefined })
    showLocal()

    try {
      const iceServers = (await options().loadIceServers()).map(({ urls, username, credential }) =>
        ({ urls, ...(username ? { username } : {}), ...(credential ? { credential } : {}) }))
      if (closed) return
      pc = new RTCPeerConnection({ iceServers })
      pc.onicecandidate = event => { if (event.candidate) signal('ICE', event.candidate.toJSON()) }
      pc.onconnectionstatechange = connectionChanged
      pc.ontrack = event => {
        remoteTracks.push(event.track)
        patch({ remoteStream: new MediaStream(remoteTracks) })
      }
      if (microphone) pc.addTrack(microphone)
      const track = video()
      if (track) videoSender = pc.addTrack(track)
      // 회원이 OFFER를 만들므로 카메라가 없어도 영상 자리를 넣어야 상대 영상을 받는다.
      else if (role === 'MEMBER') videoSender = pc.addTransceiver('video').sender
    } catch (error) {
      console.error(error)
      return fail(messages.connect)
    }
    patch({ phase: 'CONNECTING' })
    signal('READY', null)
  }

  const unsubscribe = [
    realtime.on<Signal>('CALL_SIGNAL', data => {
      if (data.callId !== callId) return
      work = work.then(() => receive(data)).catch(error => {
        console.error(error)
        if (!everConnected) fail(messages.connect)
      })
    }),
    realtime.on<{ id: number; status: string }>('CALL_UPDATED', call => {
      if (call.id === callId && (call.status === 'ENDED' || call.status === 'FAILED')) close()
    }),
    realtime.on<{ callId: number; text: string; senderRole: string; sentAt: string }>('CALL_CHAT', chat => {
      if (chat.callId !== callId) return
      update(state => ({ ...state, messages: [...state.messages, { text: chat.text, mine: chat.senderRole === role, sentAt: chat.sentAt }] }))
    }),
    realtime.onReady(() => {
      // 끊기기 직전에 보낸 것은 사라졌을 수 있다. 서버는 같은 알림을 다시 받아도 한 번만 센다.
      if (pc?.connectionState === 'connected' && !outbox.some(([type]) => type === 'CALL_CONNECTED')) outbox.push(['CALL_CONNECTED', { callId }])
      flush()
    }),
  ]
  void prepare()

  return {
    close: () => close(),
    toggleMic() {
      if (closed || !microphone) return
      microphone.enabled = !microphone.enabled
      patch({ mic: microphone.enabled })
    },
    toggleCamera() {
      if (closed || !camera) return
      cameraOn = camera.enabled = !cameraOn
      patch({ camera: cameraOn })
    },
    async flipCamera() {
      if (closed || !camera || flipping) return
      flipping = true
      try {
        const devices = await navigator.mediaDevices.enumerateDevices()
        if (closed || devices.filter(device => device.kind === 'videoinput').length < 2) return
        const open = async (toFront: boolean) => (await navigator.mediaDevices.getUserMedia({ video: { facingMode: toFront ? 'user' : 'environment' } })).getVideoTracks()[0]
        // 휴대전화는 카메라 두 개를 한꺼번에 열지 못하는 경우가 많아 먼저 끈다.
        camera.stop()
        let next: MediaStreamTrack | undefined
        let failure: unknown
        try {
          next = await open(!front)
          front = !front
        } catch (error) {
          failure = error
          next = await open(front).catch(() => undefined)
        }
        if (closed) return next?.stop()
        camera = next
        cameraOn = cameraOn && next !== undefined
        if (next) next.enabled = cameraOn
        await sendVideo()
        if (failure) throw failure
      } finally {
        flipping = false
      }
    },
    async toggleShare() {
      if (closed || choosingScreen) return
      if (screen) {
        screen.stop()
        screen = undefined
        return sendVideo()
      }
      choosingScreen = true
      try {
        const track = (await navigator.mediaDevices.getDisplayMedia({ video: true })).getVideoTracks()[0]
        if (closed) return track.stop()
        screen = track
        // 브라우저의 '공유 중지'를 누르면 카메라로 돌아온다.
        track.onended = () => {
          if (closed || screen !== track) return
          screen = undefined
          sendVideo().catch(console.error)
        }
        await sendVideo()
      } catch (error) {
        if (!isCancel(error)) throw error
      } finally {
        choosingScreen = false
      }
    },
    sendChat(text: string) {
      if (closed || !text.trim() || [...text].length > CHAT_LIMIT) return false
      return realtime.send('CALL_CHAT', { callId, text })
    },
  }
}

export function useVideoCall(options: Options): VideoCallState & {
  toggleMic(): void; toggleCamera(): void; flipCamera(): Promise<void>; toggleShare(): Promise<void>
  sendChat(text: string): boolean
} {
  const [state, setState] = useState(initial)
  const latest = useRef(options)
  latest.current = options
  const call = useRef<ReturnType<typeof openCall>>(undefined)

  useEffect(() => {
    setState(initial)
    const current = openCall(latest.current, () => latest.current, setState)
    call.current = current
    return current.close
  }, [options.callId, options.role])

  const actions = useMemo(() => ({
    toggleMic: () => call.current?.toggleMic(),
    toggleCamera: () => call.current?.toggleCamera(),
    flipCamera: async () => call.current?.flipCamera(),
    toggleShare: async () => call.current?.toggleShare(),
    sendChat: (text: string) => call.current?.sendChat(text) ?? false,
  }), [])

  return { ...state, ...actions }
}
