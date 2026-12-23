# API 4. 통화 요청·요청함·실시간 알림

관련 요구사항: CALL-02 ~ CALL-05, CALL-10, CHAT-06. 요구사항과 다른 점은 [README](README.md#팀에서-정할-것)에 모았다.

| 메서드 | 주소 | 설명 | 권한 |
|---|---|---|---|
| GET | `/trainers/me/requests` | 요청함: 통화·피드백 요청을 한 목록으로 | 트레이너 |
| GET | `/call-requests/{requestId}` | 통화 요청 상태 | 요청 당사자 |
| POST | `/call-requests/{requestId}/accept` | 수락하고 통화 시작 | 담당 트레이너 |
| POST | `/call-requests/{requestId}/decline` | 거절 | 담당 트레이너 |
| POST | `/call-requests/{requestId}/cancel` | 취소 | 요청한 회원 |
| WS | `/ws` | 새 요청·메시지·통화 신호 | 로그인 |

- 통화 요청을 만드는 API는 따로 없다. [결제 승인](07-payment.md#post-ordersorderidconfirm)이 만든다.
- 당사자가 아닌 사람이 부르면 404 `NOT_FOUND`를 돌려준다.

## 요청 방식 `mode`

| 값 | 화면 | 트레이너를 정하는 방법 |
|---|---|---|
| `DIRECT` | 결제하고 통화 요청 | 회원이 고른다 |
| `INSTANT` | 바로 매칭 시작 | 주문할 때 서버가 `AVAILABLE`인 트레이너 중에서 정한다 |

트레이너마다 가격이 달라서, `INSTANT`도 **결제 전에 트레이너와 가격을 확정**한다. 두 방식은 그 뒤로 똑같이 처리한다.

## 요청 상태 `status`

| 값 | 의미 |
|---|---|
| `REQUESTED` | 트레이너의 응답을 기다림 |
| `ACCEPTED` | 수락해서 통화가 만들어짐 |
| `DECLINED` | 트레이너가 거절함 |
| `CANCELED` | 회원이 취소하거나 대기 화면을 떠남 |
| `EXPIRED` | 3분 안에 응답이 없음 |

- 유효 시간은 요청 후 **3분**이고 서버 설정에 둔다. 화면의 30초 알림창은 닫히기만 하고, 요청은 3분이 될 때까지 요청함에 남는다.
- `DECLINED`, `CANCELED`, `EXPIRED`가 되면 전액 환불한다. 환불 이유는 모두 `CALL_NOT_CONNECTED`다.
- 회원의 진행 중인 통화 요청이나 통화는 한 건뿐이다.

## GET /trainers/me/requests

| 쿼리 | 필수 | 설명 |
|---|---|---|
| `status` | X | `NEW`, `ACCEPTED`, `DECLINED`. 빼면 전체 |
| `size`, `cursor` | X | 공통 규칙 |

`requestedAt` 내림차순, 같으면 `kind`, `id` 내림차순이다.

응답 200
```json
{
  "items": [
    {
      "kind": "CALL",
      "id": 801,
      "member": { "id": 1, "name": "김회원" },
      "status": "NEW",
      "text": null,
      "analysis": { "id": 501, "exercise": "SQUAT", "overallLevel": "SLIGHT" },
      "video": null,
      "price": 18000,
      "answerLimit": null,
      "requestedAt": "2026-12-23T05:00:00Z",
      "expiresAt": "2026-12-23T05:03:00Z"
    },
    {
      "kind": "FEEDBACK",
      "id": 301,
      "member": { "id": 2, "name": "이회원" },
      "status": "NEW",
      "text": "지금 자세로 무게를 올려도 되는지 봐주세요.",
      "analysis": null,
      "video": { "id": 71, "fileName": "squat.mp4" },
      "price": 12000,
      "answerLimit": 3,
      "requestedAt": "2026-12-23T04:48:00Z",
      "expiresAt": null
    }
  ],
  "nextCursor": null
}
```

| `status` | `kind: CALL` | `kind: FEEDBACK` |
|---|---|---|
| `NEW` | `REQUESTED` | `REQUESTED` |
| `ACCEPTED` | `ACCEPTED` | `WAITING_ANSWER`, `ANSWERED`, `CLOSED` |
| `DECLINED` | `DECLINED` | `DECLINED` |

- 취소·만료된 요청과 질문을 아직 보내지 않은 피드백 대화는 나오지 않는다.
- `id`는 `kind`에 따라 통화 요청 ID 또는 대화 ID다. 수락·거절도 `kind`에 맞는 주소로 부른다.
- 피드백 요청의 `text`는 첫 메시지, `requestedAt`은 첫 메시지를 보낸 시각이다. `analysis`와 `video`는 이 대화에 처음 첨부된 것이다.

## GET /call-requests/{requestId}

회원의 대기 화면을 새로고침했을 때 쓴다.

응답 200
```json
{
  "id": 801,
  "mode": "DIRECT",
  "status": "REQUESTED",
  "trainer": { "id": 10, "name": "박코치", "photoUrl": null },
  "member": { "id": 1, "name": "김회원" },
  "message": null,
  "analysis": { "id": 501, "exercise": "SQUAT", "overallLevel": "SLIGHT" },
  "price": 18000,
  "callId": null,
  "requestedAt": "2026-12-23T05:00:00Z",
  "expiresAt": "2026-12-23T05:03:00Z"
}
```

`callId`는 수락한 뒤에만 들어 있다. 회원은 `ACCEPTED`를 받으면 이 ID로 통화 화면에 들어간다.

## 수락 · 거절 · 취소

세 API 모두 요청 본문이 없고, 응답 200은 바뀐 통화 요청 전체다(위와 같은 형식).

- **수락:** 요청을 `ACCEPTED`로 바꾸고 [통화](05-call.md)를 `CONNECTING`으로 만든다. 한 트랜잭션이다.
- **취소:** 회원이 대기 화면을 떠날 때도 프론트가 부른다. 브라우저가 갑자기 닫히면 만료로 처리된다.

| 상태 | code | 상황 |
|---|---|---|
| 409 | `INVALID_STATE` | 이미 수락·거절·취소·만료됨 |
| 409 | `TRAINER_BUSY` | 다른 통화 중에 수락함 |

## WebSocket

주소는 `wss://{서버}/api/v1/ws`다. 브라우저 WebSocket은 토큰 헤더를 보낼 수 없으므로 **연결 후 첫 메시지로 인증**한다. 토큰을 주소에 넣지 않는다.

```json
{ "type": "AUTH", "data": { "accessToken": "eyJ..." } }
```

- 성공하면 `{ "type": "READY", "data": {} }`를 받는다. 5초 안에 인증하지 않거나 토큰이 잘못되면 서버가 코드 4401로 끊는다.
- 서버가 30초마다 ping을 보내고 60초 동안 응답이 없으면 끊는다.
- 모든 메시지는 `{ "type": "...", "data": { } }` 형식이다.
- 끊긴 동안의 이벤트는 다시 보내지 않는다. 프론트는 **다시 연결하면 목록 API로 새로 불러온다.**

**서버 → 프론트**

| `type` | 받는 사람 | `data` |
|---|---|---|
| `REQUEST_CREATED` | 트레이너 | 요청함 항목 하나. 수락 알림창과 알림음에 쓴다 |
| `REQUEST_REMOVED` | 트레이너 | `{ "kind": "CALL", "id": 801 }`. 취소·만료돼 알림창을 닫아야 함 |
| `CALL_REQUEST_UPDATED` | 회원 | 통화 요청 전체 |
| `THREAD_UPDATED` | 회원·트레이너 | 대화 전체 |
| `MESSAGE_CREATED` | 상대방 | `{ "threadId": 301, "message": { } }` |
| `TRAINER_STATUS_CHANGED` | 로그인한 모두 | `{ "trainerId": 10, "callStatus": "BUSY" }` |
| `CALL_UPDATED`, `CALL_SIGNAL`, `CALL_CHAT` | 통화 참여자 | [5번](05-call.md) 참고 |

**프론트 → 서버**: `AUTH`, `CALL_CONNECTED`, `CALL_SIGNAL`, `CALL_CHAT`. 수락·거절·메시지 전송은 REST로만 한다.

## 통화 상태 `callStatus` 계산 보완

[1번](01-auth-trainer.md)의 규칙에 이 문서의 내용을 더한다.

| 값 | 조건 (위에서부터 먼저 맞는 것) |
|---|---|
| `BUSY` | `CONNECTING` 또는 `IN_PROGRESS`인 통화가 있음 |
| `AVAILABLE` | 통화 가능을 켰고 WebSocket에 연결돼 있음 |
| `OFFLINE` | 그 밖의 경우 |

**통화는 `AVAILABLE`인 트레이너에게만 요청할 수 있다.** `BUSY`나 `OFFLINE`이면 결제 전에 막고 피드백 채팅을 안내한다.

## 테이블

**call_requests**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| order_id | bigint UNIQUE, FK → orders.id | |
| member_id, trainer_id | bigint FK → users.id | (trainer_id, requested_at desc, id desc) 인덱스 |
| mode | varchar(20) | |
| status | varchar(20) | |
| message | varchar(500) NULL | |
| analysis_id | bigint NULL, FK → analyses.id | |
| requested_at, expires_at | timestamptz | |
| responded_at | timestamptz NULL | |

`member_id`에 `REQUESTED` 상태만 대상으로 하는 부분 UNIQUE 인덱스를 둔다.

## 구현 메모 (Spring Boot)

- 만료는 몇 초마다 도는 스케줄러가 처리한다. 스케줄러가 늦어도 수락할 때 `expires_at`을 다시 확인한다.
- 이벤트는 DB 커밋 뒤에 보낸다(`@TransactionalEventListener`).
- 접속 정보는 서버 메모리에 둔다. 서버를 여러 대로 늘리면 Redis 같은 공용 저장소가 필요하다.
- 요청함은 두 테이블을 `UNION ALL`로 합쳐 정렬하고 자른다. 각각 조회해 합치면 커서가 어긋난다.
- WebSocket의 허용 주소도 `CORS_ALLOWED_ORIGIN`과 같게 한다. `/ws`는 인증 필터를 통과시키고 `AUTH`에서 검사한다.

## 완료 확인

- [ ] 회원이 결제하면 트레이너 화면에 새로고침 없이 `REQUEST_CREATED`가 옴
- [ ] 3분 동안 응답이 없으면 `EXPIRED`가 되고 전액 환불됨
- [ ] 회원 취소와 트레이너 수락이 동시에 들어와도 하나만 성공함
- [ ] 통화 중인 트레이너가 다른 요청을 수락하면 409 `TRAINER_BUSY`
- [ ] 취소하면 트레이너의 알림창이 닫힘
- [ ] 요청함을 `size=1`로 끝까지 넘겨도 통화·피드백 요청이 빠지거나 겹치지 않음
- [ ] 잘못된 토큰으로 WebSocket에 연결하면 4401로 끊김
