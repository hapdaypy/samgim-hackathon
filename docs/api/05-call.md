# API 5. 1:1 영상통화

관련 요구사항: CALL-06 ~ CALL-10. 영상과 소리는 WebRTC로 두 브라우저가 직접 주고받고, 서버는 연결 신호만 전달한다.

| 메서드 | 주소 | 설명 | 권한 |
|---|---|---|---|
| GET | `/calls` | 지난 통화 목록 | 로그인 |
| GET | `/calls/{callId}` | 통화 정보 | 통화 참여자 |
| POST | `/calls/{callId}/end` | 통화 종료 | 통화 참여자 |
| GET | `/calls/{callId}/ice-servers` | STUN·TURN 서버 정보 | 통화 참여자 |

통화는 트레이너가 [통화 요청을 수락](04-call-request.md#수락--거절--취소)하면 만들어진다. 참여자가 아니면 404 `NOT_FOUND`다.

## 통화 상태 `status`

| 값 | 의미 | 결제 |
|---|---|---|
| `CONNECTING` | 두 사람을 연결하는 중 | 유지 |
| `IN_PROGRESS` | 통화 중 | 유지 |
| `ENDED` | 연결된 뒤 끝남 | 환불 없음 |
| `FAILED` | 연결되지 못하고 끝남 | 전액 환불 (`CALL_NOT_CONNECTED`) |

- 두 사람이 모두 `CALL_CONNECTED`를 보내면 `IN_PROGRESS`가 되고 `connectedAt`이 기록된다.
- 30초 안에 연결되지 않으면 `FAILED`다. 연결 전에 한쪽이 종료해도 `FAILED`다.
- 통화 중 한쪽의 WebSocket이 끊기고 30초 안에 돌아오지 않으면 `ENDED`다.

| `endReason` | 의미 |
|---|---|
| `MEMBER_ENDED`, `TRAINER_ENDED` | 한쪽이 종료함 |
| `CONNECT_TIMEOUT` | 30초 안에 연결되지 않음 |
| `PEER_LEFT` | 상대가 나가서 돌아오지 않음 |

## GET /calls/{callId}

응답 200
```json
{
  "id": 601,
  "status": "IN_PROGRESS",
  "trainer": { "id": 10, "name": "박코치", "photoUrl": null },
  "member": { "id": 1, "name": "김회원" },
  "analysisId": 501,
  "price": 18000,
  "createdAt": "2026-12-23T05:00:40Z",
  "connectedAt": "2026-12-23T05:00:46Z",
  "endedAt": null,
  "durationSeconds": 0,
  "endReason": null,
  "review": null
}
```

- `analysisId`: 요청에 첨부한 측정 결과. 통화 화면 옆에 `GET /analyses/{id}`로 불러와 보여준다. 없으면 `null`이다.
- `durationSeconds`: `connectedAt`부터 `endedAt`까지다. 끝나기 전에는 0이고, 통화 중 시간 표시는 프론트가 `connectedAt`으로 계산한다.

## GET /calls

마이페이지의 코칭 기록과 트레이너의 지난 통화에 쓴다. 자신이 참여한 `ENDED` 통화만 나온다. `size`, `cursor`는 공통 규칙이고 `endedAt` 내림차순, 같으면 `id` 내림차순이다. 항목은 위 상세와 같은 형식이다.

## POST /calls/{callId}/end

요청 본문이 없다. 응답 200은 바뀐 통화 전체다. 이미 끝난 통화면 바꾸지 않고 현재 상태를 200으로 돌려준다. 두 사람이 동시에 눌러도 오류가 나지 않는다.

## GET /calls/{callId}/ice-servers

응답 200
```json
{
  "iceServers": [
    { "urls": ["stun:stun.example.com:3478"], "username": null, "credential": null },
    { "urls": ["turn:turn.example.com:3478"], "username": "1798012800:601", "credential": "..." }
  ],
  "expiresAt": "2026-12-23T06:00:00Z"
}
```

TURN 비밀번호는 통화마다 짧게 쓰는 값으로 만든다. 고정 비밀번호를 프론트 코드에 넣지 않는다. 끝난 통화면 409 `CALL_ENDED`다.

## 연결 신호 (WebSocket)

[4번](04-call-request.md#websocket)의 연결을 그대로 쓴다. `CALL_SIGNAL`은 서버가 내용을 해석하지 않고 상대에게 전달한다.

```json
{ "type": "CALL_SIGNAL", "data": { "callId": 601, "kind": "OFFER", "payload": { "type": "offer", "sdp": "..." } } }
```

| `kind` | 보내는 사람 | `payload` |
|---|---|---|
| `READY` | 둘 다 | `null`. 카메라와 연결 준비가 끝남 |
| `OFFER` | 회원 | `RTCSessionDescription` |
| `ANSWER` | 트레이너 | `RTCSessionDescription` |
| `ICE` | 둘 다 | `RTCIceCandidate` |

```
트레이너 수락 → 두 사람에게 통화 ID 전달 → 각자 ice-servers 조회, 카메라 준비
회원   ── OFFER ──▶ 트레이너
회원   ◀─ ANSWER ── 트레이너        (ICE는 양쪽이 수시로)
둘 다  ── CALL_CONNECTED ──▶ 서버 → CALL_UPDATED (IN_PROGRESS)
```

회원은 두 사람이 모두 준비된 뒤 `OFFER`를 보내야 한다. 각자 준비되면 `READY`를 상대에게 보내고, `READY`를 받은 쪽은 한 번만 `READY`로 답한다.

| `type` | 방향 | `data` |
|---|---|---|
| `CALL_CONNECTED` | 프론트 → 서버 | `{ "callId": 601 }`. `connectionState`가 `connected`가 되면 보낸다 |
| `CALL_UPDATED` | 서버 → 프론트 | 통화 전체. 연결·종료될 때마다 |
| `CALL_CHAT` | 양방향 | 보낼 때 `{ "callId": 601, "text": "..." }`, 받을 때 `senderRole`과 `sentAt`이 더해진다 |

- `CALL_CHAT`은 1~500자이고 **저장하지 않는다.** 통화가 끝나면 사라진다.
- 통화 참여자가 아니거나 끝난 통화에 보낸 신호는 버린다.

## 서버가 필요 없는 기능

마이크·카메라 켜고 끄기, 앞뒤 카메라 전환, 화면 공유는 브라우저의 WebRTC 기능으로 처리한다. 화면 공유와 카메라 전환은 `replaceTrack`을 쓰면 다시 연결하지 않아도 된다.

## 테이블

**calls**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| call_request_id | bigint UNIQUE, FK → call_requests.id | |
| member_id, trainer_id | bigint FK → users.id | |
| status | varchar(20) | |
| end_reason | varchar(20) NULL | |
| created_at | timestamptz | |
| connected_at, ended_at | timestamptz NULL | |

`member_id`와 `trainer_id`에 각각 진행 중 상태(`CONNECTING`, `IN_PROGRESS`)만 대상으로 하는 부분 UNIQUE 인덱스를 둬 동시에 두 통화를 하지 못하게 한다.

## 완료 확인

- [ ] 서로 다른 네트워크의 두 브라우저에서 영상과 소리가 오감
- [ ] 한쪽이 카메라 권한을 거부하면 30초 뒤 `FAILED`가 되고 전액 환불됨
- [ ] 두 사람이 동시에 종료해도 오류 없이 한 번만 끝남
- [ ] 통화가 끝나면 트레이너의 `callStatus`가 `AVAILABLE`로 돌아옴
- [ ] `ENDED` 통화는 환불되지 않음
- [ ] 참여하지 않은 사람이 통화를 조회하거나 신호를 보낼 수 없음
