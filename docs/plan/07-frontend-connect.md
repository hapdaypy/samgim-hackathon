# 계획 7. 프론트를 서버에 연결

명세: [docs/api](../api/README.md) 전체. 대상: `frontend/`. 디자인·문구·접근성 속성은 바꾸지 않고, 예시 데이터로 움직이던 부분을 서버에 연결한다.

## 1. 원칙

- `VITE_API_BASE_URL`이 없으면 지금과 똑같은 **체험 모드**, 있으면 **서버 모드**다. 체험 모드의 동작을 바꾸지 않는다.
- 서버 모드에서는 화면이 상태를 계산하지 않는다. 서버 응답과 WebSocket 이벤트가 준 상태만 보여준다. 예시 코치·대화·통화·기록을 섞지 않는다. 예외는 기록이 하나도 없을 때의 측정 결과 예시(id가 음수)뿐이고, 이것은 서버로 보내지 않는다.
- 오류는 `code`로 나눈다. 실패한 동작은 화면에 이유를 보여주고 입력한 글을 지우지 않는다. 처리 중인 버튼은 막는다.
- 새 라이브러리를 넣지 않는다. 다른 사람이 `App.tsx`의 화면 코드를 계속 고치고 있으므로, 화면 코드는 필요한 줄만 바꾸고 새 코드는 새 파일에 둔다.

## 2. 파일

| 파일 | 내용 | 묶음 |
|---|---|---|
| `src/model.ts` | `App.tsx`에 있던 타입(`Coach`, `Clip`, `Report`, `Message`, `Thread`, `CallRequest`, `TrainerRequest`, `Coaching`, `Member` 등)과 화면과 무관한 함수, `coaches`를 옮긴 것 | F1 |
| `src/store.ts` | 화면이 쓰는 `Store` 타입(상태 + 동작) | F1 |
| `src/demo-store.ts` | `useDemoStore(): Store`. `App()`에 있던 체험용 상태와 타이머를 그대로 옮긴 것 | F1 |
| `src/server/api.ts` | `request<T>(path, init)`, `ApiError`, 토큰 보관, 401 처리, 응답 타입 | F1 |
| `src/server/store.ts` | `useServerStore(): Store`. 아래 파일들을 묶는다 | F1 → F4·F5가 채움 |
| `src/server/session.ts`, `trainers.ts`, `profile.ts` | 로그인, 트레이너 목록, 내 프로필 | F1 |
| `src/server/realtime.ts` | WebSocket 연결 하나 | F2 |
| `src/server/video-call.ts` | WebRTC 훅 | F2 |
| `src/server/chat.ts` | 영상 업로드, 대화, 메시지 | F4 |
| `src/server/calls.ts` | 통화 요청, 매칭, 요청함, 통화, 지난 통화 | F5 |

`App()`은 `const store = isDemo ? useDemoStore() : useServerStore()`로 상태를 받는다(`isDemo`는 실행 중 바뀌지 않는 상수라 훅 순서가 바뀌지 않는다).

**트레이너 식별**: 화면은 `coaches[id]`로 찾는다. 서버 모드에서는 `coaches`가 트레이너 ID를 키로 하는 표다. 목록은 `coaches.map((c,i)=>…)` 대신 `coachList()`(`{...c, id}[]`)로 얻는다. `/form-coach-{id}.webp`는 체험 모드에서만 쓴다. 목록에 없던 트레이너(대화·통화 응답에만 나온 사람)는 응답의 `TrainerSummary`로 채우고 필요할 때 `GET /trainers/{id}`로 보충한다.

**동작은 의도로 부른다**: 화면이 다음 상태를 만들어 `change(thread)`로 넘기지 않는다. 아래처럼 하려는 일을 부르고, 체험 모드는 `demo-store.ts`가 지금과 같은 계산을 한다.

| 화면의 동작 | `Store` 함수 |
|---|---|
| 로그인, 로그아웃 | `signIn`, `signOut` |
| 회원 메시지(초안이면 대화 생성) | `sendMessage(thread, {text, clip?, result?})` |
| 트레이너 답변 | `sendAnswer(thread, {text, target?})` |
| 요청 취소, 대화 끝내기, 종료 제안, 제안에 답하기 | `cancelThread`, `endThread`, `proposeClose`, `answerClose(thread, agree)` |
| 초안 만들기·지우기 | `openChat(coachId, result?)`, `discardDraft` |
| 통화 요청, 취소, 응하기 | `submitCall`, `cancelCall`, `startCall` |
| 매칭 화면 떠나기, 통화 끝내기 | `leaveMatching`, `endCall` |
| 요청함 수락·거절 | `answerRequest(request, accept)` |
| 통화 받기, 프로필·사진 저장 | `setOnline`, `saveProfile` |

모두 `Promise`를 돌려주고, 실패하면 `ApiError`를 던진다. 화면은 그 `message`를 보여준다.

## 3. F1: 구조, 로그인, 트레이너, 프로필, 분석

- [x] **로그인**: `POST /auth/login` → 토큰을 `sessionStorage`(`formmate.session`)에 저장. 새로고침하면 `GET /users/me`로 확인하고 역할에 맞는 화면을 연다. 401이면 지운다.
- [x] 모든 요청에 토큰을 붙인다. 로그인 말고 다른 요청이 401이면 로그아웃하고 로그인 화면에서 "로그인이 끝났어요. 다시 로그인해 주세요."를 보여준다.
- [x] 서버 모드의 로그인 화면: 이메일·비밀번호만. 회원 유형, 체험할 코치, 회원가입, '임시로 넘어가기', "체험용 화면이라…", 비밀번호 칸의 "4자 이상, 실제 비밀번호는 쓰지 마세요"를 보여주지 않는다. 역할은 응답의 `role`로 정한다. 틀리면 `INVALID_CREDENTIALS` 문구를 보여준다.
- [x] 로그인하지 않은 회원: 홈은 열린다. 측정, 트레이너, 채팅, 마이페이지, 통화는 로그인 안내를 보여주고, 로그인하면 원래 가려던 화면으로 간다. **영상을 다 분석한 뒤에야 401이 나는 일이 없어야 한다.**
- [x] 다른 계정으로 로그인하면 이전 계정의 기록·대화·통화가 남지 않는다.
- [x] **트레이너**: `GET /trainers`를 끝까지 불러온다. 종목·가격·상태 거르기는 지금처럼 화면에서 한다. `callStatus`는 `TRAINER_STATUS_CHANGED`로 갱신한다(F5에서 이벤트를 붙인다). `bio`·`certification`·`callPrice`가 `null`이어도 깨지지 않는다.
- [x] **내 프로필**: `GET /trainers/me`, `PUT /trainers/me`, 사진은 바뀌었을 때만 `PUT /trainers/me/photo`. 사진 저장이 실패하면 프로필은 저장됐다고 구분해 알린다. 통화 받기는 `PUT /trainers/me/availability`.
- [x] **분석**: 기존 `analysis-api.ts`가 `server/api.ts`의 `request`를 쓰게 한다. 캘린더·상세도 실제 API로 동작하는지 확인한다.
- [x] 체험용 문구(바닥글의 "체험용 서비스…")는 서버 모드에서 보여주지 않는다.
- [x] `frontend/.env.example`에 `VITE_API_BASE_URL=http://localhost:8080/api/v1`. `backend/.env.example`의 `CORS_ALLOWED_ORIGIN`을 `http://localhost:5173`으로 바꾼다. 두 README에 함께 실행하는 방법을 적는다. `vite.config.ts`의 포트 5173은 그대로 둔다.
- [x] F1이 끝났을 때 대화와 통화 부분의 서버 구현은 비어 있다(빈 목록, 동작은 `ApiError`). F4·F5가 채운다.

## 4. F2: WebSocket과 영상통화 (화면과 독립)

**`realtime.ts`** — 이 모양을 바꾸지 않는다.

```ts
export type Realtime = {
  start(getToken: () => string | null): void
  stop(): void
  on<T>(type: string, handler: (data: T) => void): () => void   // 해제 함수를 돌려준다
  onReady(handler: () => void): () => void                      // READY를 받을 때마다(다시 연결 포함). 여기서 목록을 새로 불러온다
  onUnauthorized(handler: () => void): () => void               // 4401
  send(type: string, data: unknown): boolean                    // READY 전이거나 끊겼으면 false
}
export const realtime: Realtime
```

- [x] 주소는 `VITE_API_BASE_URL`의 `http`→`ws`, `https`→`wss`로 바꾸고 `/ws`를 붙인다. 첫 메시지는 `AUTH`.
- [x] 끊기면 1, 2, 4, 8, 최대 15초(±20%) 뒤 다시 연결한다. `online` 이벤트와 탭이 다시 보일 때는 바로 시도한다. 4401이면 다시 연결하지 않고 `onUnauthorized`.
- [x] `start`를 두 번 불러도 연결은 하나다. React StrictMode의 두 번 실행에서도 하나만 남는다. `stop` 뒤에는 타이머와 연결이 남지 않는다.
- [x] 모르는 `type`과 깨진 JSON은 무시한다. 한 처리 함수의 예외가 다른 처리 함수를 막지 않는다.

**`video-call.ts`**

```ts
export type VideoCallState = {
  phase: 'PREPARING' | 'CONNECTING' | 'CONNECTED' | 'RECONNECTING' | 'ENDED'
  localStream?: MediaStream; remoteStream?: MediaStream
  mic: boolean; camera: boolean; front: boolean; sharing: boolean
  messages: { text: string; mine: boolean; sentAt: string }[]
  error?: string            // 권한 거부 등 끝난 이유
}
export function useVideoCall(options: {
  callId: number; role: 'MEMBER' | 'TRAINER'
  loadIceServers: () => Promise<RTCIceServer[]>
  onFail: () => void        // /end를 불러야 할 때 한 번
}): VideoCallState & {
  toggleMic(): void; toggleCamera(): void; flipCamera(): Promise<void>; toggleShare(): Promise<void>
  sendChat(text: string): boolean
}
```

- [x] 카메라·마이크를 연다. 거부되거나 열 수 없으면 `error`를 채우고 바로 `onFail`. 카메라가 없고 마이크만 있으면 소리로만 이어간다.
- [x] `ice-servers`의 `null`인 `username`·`credential`은 빼고 `RTCPeerConnection`에 넣는다.
- [x] 준비되면 `READY`를 보내고, 처음 받은 `READY`에 한 번만 `READY`로 답한다. 회원만 양쪽이 준비된 뒤 `OFFER`를 한 번 보낸다. 상대 설명을 넣기 전에 온 `ICE`는 모아 뒀다가 넣는다.
- [x] `connectionState`가 `connected`가 되면 `CALL_CONNECTED`. WebSocket이 끊겨 못 보냈으면 다시 연결된 뒤 보낸다.
- [x] 통화 중 `disconnected`·`failed`가 30초 안에 돌아오지 않으면 `onFail`. ICE restart는 하지 않는다(P1).
- [x] 앞뒤 카메라와 화면 공유는 `replaceTrack`. 화면 공유를 브라우저에서 멈추면 카메라로 돌아온다. 화면 공유를 취소하면 오류로 보이지 않는다.
- [x] 화면을 떠나거나 끝나면 모든 트랙을 멈추고 연결을 닫는다. 카메라 표시등이 꺼져야 한다. 준비하는 도중에 떠나도 마찬가지다.
- [x] `CALL_CHAT`은 두 사람 모두에게 오므로 받은 것만 보여준다(직접 추가하지 않는다). 500자까지.

두 파일은 브라우저 테스트로 확인한다(7절).

## 5. F4: 피드백 채팅

- [x] 대화 목록: 회원·트레이너 모두 `GET /feedback-threads`를 끝까지. 메시지는 대화를 열 때 `GET …/messages`를 끝까지 불러와 오래된 순으로 보여준다. 열지 않은 대화의 미리보기는 `lastMessage`, 답변 횟수는 메시지를 세지 않고 `answersUsed`를 쓴다.
- [x] 영상은 `videoId`로 구분한다. 다시 불러오면 서명 주소가 바뀌므로 객체나 `url`로 비교하면 '이 영상 보기'가 잘못 나온다. 재생 중인 영상의 주소를 새로고침 때문에 바꾸지 않고, 주소가 만료돼 재생에 실패하면 메시지를 다시 불러 한 번 다시 시도한다.
- [x] 첫 질문: `POST /feedback-threads`. 초안은 화면에만 있다. 409 `THREAD_ALREADY_OPEN`이면 그 대화를 찾아 열고 쓴 글을 남겨 둔다.
- [x] 영상 첨부: `Clip`에 `file`을 담아 두고 전송할 때 `POST /videos`(`durationMs`는 `duration × 1000` 반올림, 최대 30000). 올리는 동안 진행률을 보여주고 취소할 수 있다(`XMLHttpRequest`). 메시지 전송만 실패했으면 다시 보낼 때 영상을 또 올리지 않는다.
- [x] `clientMessageId`는 보낼 내용마다 `crypto.randomUUID()`로 하나. 실패해 다시 보낼 때는 같은 값, 내용을 바꾸면 새 값.
- [x] 측정 결과 첨부는 `analysisId`. **트레이너와 회원 모두 첨부된 결과는 `GET /analyses/{id}`로 불러온다.** 불러오기 전에는 요약(종목·판정)을 보여주고, 실패하면 이유와 다시 불러오기를 보여준다.
- [x] 트레이너 답변의 `target`은 `{videoId, timeMs}`. `timeMs`는 영상 길이를 넘지 않는다.
- [x] 취소, 끝내기, 종료 제안과 답하기는 각 API로. 409면 대화를 다시 불러오고 이유를 보여준다.
- [x] `THREAD_UPDATED`, `MESSAGE_CREATED`로 갱신한다. 내가 보낸 응답과 이벤트가 겹쳐도 메시지가 두 번 나오지 않는다(`id`로 구분).
- [x] 요청함에서 피드백 요청을 열면 수락 전에도 `GET …/messages`로 글과 영상을 보여준다.

## 6. F5: 통화 요청, 요청함, 통화 화면

- [x] 바로 매칭: `POST /call-requests`(`AUTO`). 매칭 화면은 `CALL_REQUEST_UPDATED`의 `trainer`로 지금 물어보는 코치와 앞서 거친 코치를 보여준다. 30초·3분을 화면에서 재서 넘기지 않는다. `TIMED_OUT`이면 채팅을 안내한다. 화면을 떠나거나 취소하면 `/cancel`. 남은 시간은 회원 응답에 배정 기한이 없으므로 `expiresAt`까지를 '최대 대기 시간'으로 보여준다.
- [x] 요청 남기기: `DIRECT`. 409 `REQUEST_ALREADY_OPEN`이면 남긴 요청 목록으로 간다. 자동 매칭의 409면 열린 자동 요청을 찾아 매칭 화면을 연다. 새로고침해도 같다.
- [x] `TRAINER_READY`면 어느 화면에서든 '지금 가능' 알림. 놓쳤으면 `GET /call-requests?status=TRAINER_READY`로 찾는다. 응하기는 `/accept`, 응답의 `callId`로 통화 화면을 연다.
- [x] 요청함: `GET /trainers/me/requests`를 끝까지. `REQUEST_CREATED`는 알림창, `REQUEST_UPDATED`는 항목 교체, `REQUEST_REMOVED`는 항목과 알림창을 지운다. 항목의 키는 `kind`+`id`. `analysis`가 있으면 선택했을 때 `GET /analyses/{id}`로 전체 결과를 보여준다.
- [x] 자동 배정 수락 → 응답의 `callId`로 통화 화면. 지정 요청의 '지금 가능' 뒤에는 `CALL_UPDATED`(`CONNECTING`)를 받으면 통화 화면을 연다. 새로고침으로 놓친 통화는 요청함·통화 요청의 `callId`를 `GET /calls/{id}`로 확인해 끝나지 않았으면 다시 연다.
- [x] 통화 화면: `useVideoCall`을 쓴다. 상대 영상, 내 화면(작게), 연결 상태, `connectedAt`부터의 시간. '예시 통화 화면이에요'는 체험 모드에서만. 옆에는 `analysisId`의 측정 결과.
- [x] 통화는 `CALL_UPDATED`가 `ENDED`·`FAILED`면 끝난다. 회원은 `ENDED`면 요약, `FAILED`면 이유와 피드백 채팅 안내. 트레이너는 통화 목록으로 간다. 종료 버튼, 화면 이동, 탭 닫기(`fetch keepalive`)는 `/end`.
- [x] 통화를 새 탭이나 새로고침으로 잃어도 서버의 30초 규칙으로 끝난다. 다시 연결을 시도하지 않는다.
- [x] 지난 통화·코칭 기록은 `GET /calls`.
- [x] `TRAINER_STATUS_CHANGED`로 목록의 접속 상태를 바꾼다. 트레이너의 '통화 받기' 스위치는 `callStatus`가 아니라 `available` 값이다.
- [x] `onReady`마다 목록을 다시 불러온다. 늦게 온 옛 응답이 새 이벤트를 덮어쓰지 않는다.

## 7. F3: 실제 영상으로 측정 확인

`prototype/videos/`(커밋하지 않는 개인 영상)의 스쿼트 영상으로 실제 화면의 측정 경로(`readFirstPose`, `readPoses`, `analyzeExercise`)를 확인한다. 영상과 장면 그림은 저장소와 보고에 넣지 않는다. 결과는 `docs/plan/measure-check.md`에 수치로만 남긴다.

- [x] 각 영상: 인식된 장면 비율, 찾은 반복 수, 문제·경고, 항목별 회차 값과 판정, 걸린 시간. `prototype/index.html`의 설정(full 모델, 960px)과 화면의 설정(lite 모델, 640px)을 비교한다.
- [ ] 대칭 영상과 비대칭 영상의 판정이 뜻에 맞는지 본다. 틀리면 원인을 찾아 고친다. `measure.js`는 두 폴더가 같아야 한다.
- [x] 데드리프트·벤치프레스는 실제 영상이 없으면 기준값을 바꾸지 않는다. 무엇이 확인되지 않았는지와 필요한 영상 조건을 적는다. '시험 중' 안내는 그대로 둔다.

## 8. 검증

결과: 아래를 모두 실행해 통과했다. 확인하지 못한 것은 서로 다른 네트워크의 두 기기, `turns:`(TLS)와 TCP relay, 실제 휴대전화 카메라 전환, Chrome 외 브라우저다. 측정 기준값 확인은 [측정 확인 결과](measure-check.md)에 있고, 조건을 갖춘 영상이 없어 판정은 확인하지 못했다.


- `pnpm typecheck`, `pnpm test`, `pnpm build`, 백엔드 전체 테스트.
- 실제 백엔드 + 브라우저 두 개(회원·트레이너, 가짜 카메라)로 로그인부터 측정 첨부, 채팅과 영상, 바로 매칭, 요청 남기기, 실제 WebRTC 영상·소리, 종료까지. coturn을 띄워 `relay`로만 연결되는 것도 확인한다.
- 체험 모드가 전과 같은지 같은 브라우저 도구로 확인한다.
