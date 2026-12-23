# 계획 5. 1:1 영상통화 (파트 D)

명세: [05-call.md](../api/05-call.md). `calls` 테이블, `Call`, 통화 생성, `CallChanged` 이벤트는 파트 C에서 만들었다. 새 마이그레이션은 없다.

## 1. 설정

```yaml
app:
  call:
    connect-timeout: 30s
    peer-left-timeout: 30s
  turn:
    urls: ${TURN_URLS:}
    secret: ${TURN_SECRET:}
    stun-url: ${STUN_URL:stun:stun.l.google.com:19302}
```

`TURN_URLS`에 `turn:`·`turns:` 주소가 있는데 `TURN_SECRET`이 비었거나, `stun:`·`turn:`·`turns:`로 시작하지 않는 주소가 있으면 시작할 때 실패한다. `.env.example`과 `backend/README.md`에 추가한다.

## 2. 클래스 (`call`)

| 클래스 | 내용 |
|---|---|
| `EndReason` | `MEMBER_ENDED, TRAINER_ENDED, CONNECT_TIMEOUT, PEER_LEFT` |
| `Call` | `connect(now)`, `end(EndReason, now)`: `CONNECTING`이면 `FAILED`, `IN_PROGRESS`면 `ENDED`. 이미 끝났으면 바꾸지 않고 `false` |
| `CallService`, `CallController`, `CallReader`, `CallResponse` | REST |
| `ConnectedParticipants` | 통화별로 `CALL_CONNECTED`를 보낸 사용자 ID. 메모리. 통화가 끝나면 지운다 |
| `IceServers` | `TurnProperties`로 `IceServersResponse` 생성 |
| `CallConnectedListener`, `CallSignalListener`, `CallChatListener` | `ClientMessageListener` 구현 |
| `CallDeadlines` | 파트 C의 스케줄러에 아래 두 가지를 추가 |

통화 상태를 바꾸는 트랜잭션도 `CallLock.acquire()`로 시작한다.

## 3. REST

참여자가 아니면 모두 404.

**`CallResponse`**: `id, status, trainer, member, analysisId, createdAt, connectedAt, endedAt, durationSeconds, endReason`. `durationSeconds`는 `connectedAt`~`endedAt`의 초(버림), 둘 중 하나라도 없으면 0. `analysisId`는 통화 요청의 값.

**`GET /calls`**: 회원·트레이너 모두. 내가 참여한 `ENDED`만(`FAILED` 제외). (`ended_at DESC, id DESC`), `TimeIdCursor`.

**`POST /calls/{id}/end`**: `CONNECTING` → `FAILED`, `IN_PROGRESS` → `ENDED`. 이유는 부른 사람의 역할로 `MEMBER_ENDED`·`TRAINER_ENDED`. 이미 끝났으면 그대로 200이고 이벤트도 보내지 않는다.

**`GET /calls/{id}/ice-servers`**: 끝난 통화면 409 `CALL_ENDED`("끝난 통화입니다."). `expiresAt`은 지금부터 1시간 뒤(초 단위).
- `stun:` 주소를 묶어 한 항목(`username`·`credential`은 `null`), `turn:`·`turns:`를 묶어 한 항목. 해당 주소가 없으면 그 항목을 넣지 않는다.
- `username = "{expiresAt 유닉스 초}:{callId}"`, `credential = Base64(HMAC-SHA1(TURN_SECRET, username))`
- `TURN_URLS`가 비었으면 `STUN_URL` 한 항목만.

## 4. WebSocket

잘못된 `data`, 참여자가 아님, 끝난 통화는 오류를 보내지 않고 버린다. `callId`는 JSON 정수여야 한다.

| `type` | 처리 |
|---|---|
| `CALL_CONNECTED` | 잠그고, `CONNECTING`이며 `createdAt + 30초`가 지나지 않았으면 기록한다. 두 사람이 모두 보냈으면 `IN_PROGRESS`, `connectedAt = now`. 같은 사람이 두 번 보내도 한 사람으로 센다 |
| `CALL_SIGNAL` | `kind`는 `READY`·`OFFER`·`ANSWER`·`ICE`. `OFFER`는 회원, `ANSWER`는 트레이너만. `{callId, kind, payload}`를 **상대의 모든 연결**에 그대로 보낸다. `payload`가 없으면 `null`. 받은 순서대로 바로 전달하고 이벤트 실행기를 거치지 않는다 |
| `CALL_CHAT` | `text`는 문자열, 1~500자, 공백뿐이면 버림. `{callId, text, senderRole, sentAt}`을 **두 사람 모두**에게 보낸다. 저장하거나 로그에 남기지 않는다 |

`CALL_UPDATED`: `CallChanged`를 받아 생성·연결·종료마다 두 사람에게 `CallResponse`를 보낸다. 통화가 끝나면 트레이너의 `TRAINER_STATUS_CHANGED`도 다시 계산한다.

## 5. 시간 초과 (`CallDeadlines`에 추가)

| 대상 | 처리 |
|---|---|
| `CONNECTING`, `created_at + 30초 <= now` | `FAILED`, `CONNECT_TIMEOUT` |
| `IN_PROGRESS`, 한쪽의 `Connections.offlineSince + 30초 <= now` | `ENDED`, `PEER_LEFT` |

잠근 뒤 조건을 다시 확인한다. 그 사이 돌아왔으면 끝내지 않는다.

## 6. 테스트

`call/IceServersTest`(단위): 고정된 시각·비밀값의 HMAC 값, STUN만, TURN만, 빈 값, 잘못된 설정.

`call/CallIntegrationTest`(WebSocket 클라이언트 두 개)
- `bothParticipantsMustConnect`: 한쪽만·같은 쪽이 두 번 보내면 `CONNECTING`, 둘 다면 `IN_PROGRESS`와 양쪽 `CALL_UPDATED`
- `endingBeforeConnectionFailsAndAfterConnectionEnds`, `endIsIdempotentAndConcurrentEndsAgree`
- `connectTimeoutFailsTheCall`, `lateConnectedMessageIsIgnored`
- `peerLeavingEndsTheCallAfterThirtySeconds`, `reconnectingWithinThirtySecondsKeepsTheCall`(시간은 테스트 설정으로 짧게)
- `relaysSignalsOnlyToThePeerAndEnforcesSenderRole`, `preservesSignalOrder`
- `chatReachesBothWithRoleAndTime`, `dropsInvalidChatAndSignals`
- `outsidersCannotReadEndOrSignal`
- `trainerBecomesAvailableAfterTheCall`: 목록과 `TRAINER_STATUS_CHANGED`
- `historyContainsOnlyEndedCallsInOrder`: 커서 포함
- `iceServersAreRejectedAfterTheCall`

## 체크리스트

- [x] 두 사람 모두 `CALL_CONNECTED`를 보내야 `IN_PROGRESS`
- [x] 연결 전 종료·30초 초과는 `FAILED`, 연결 뒤 종료는 `ENDED`
- [x] 두 사람이 동시에 종료해도 한 번만 끝나고 모두 200
- [x] 한쪽 WebSocket이 30초 넘게 끊기면 `PEER_LEFT`, 그 전에 돌아오면 유지
- [x] 끝나면 트레이너가 `AVAILABLE`로 돌아오고 새 요청을 받음
- [x] 신호는 상대에게만 순서대로, 참여자가 아니면 버림
- [x] 채팅 1~500자, 저장하지 않음
- [x] TURN 비밀번호 계산, 1시간, 끝난 통화는 409 `CALL_ENDED`
- [x] `GET /calls`는 `ENDED`만, 커서
- [x] 참여하지 않은 사람은 404
- [x] 전체 테스트 통과

서버만으로 확인할 수 없는 것: 서로 다른 네트워크의 두 브라우저 통화, 카메라 권한 거부 뒤 프론트의 종료. 프론트와 coturn이 준비되면 확인한다.
