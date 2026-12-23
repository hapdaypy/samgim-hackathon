# API 4. 통화 요청·요청함·실시간 알림

관련 요구사항: CALL-02 ~ CALL-05, CALL-10 ~ CALL-12, CHAT-06.

| 메서드 | 주소 | 설명 | 권한 |
|---|---|---|---|
| POST | `/call-requests` | 자동 매칭 시작 또는 코치 지정 요청 남기기 | 회원 |
| GET | `/call-requests` | 내 통화 요청 목록 | 회원 |
| GET | `/call-requests/{requestId}` | 통화 요청 상태 | 요청한 회원 |
| POST | `/call-requests/{requestId}/cancel` | 요청 취소 | 요청한 회원 |
| POST | `/call-requests/{requestId}/accept` | 코치의 '지금 가능'에 응하고 통화 시작 | 요청한 회원 |
| POST | `/call-requests/{requestId}/ready` | '지금 가능' 알리기 | 지정된 트레이너 |
| POST | `/call-requests/{requestId}/decline` | 지정 요청 거절 | 지정된 트레이너 |
| POST | `/call-assignments/{assignmentId}/accept` | 자동 매칭 수락하고 통화 시작 | 배정된 트레이너 |
| POST | `/call-assignments/{assignmentId}/decline` | 자동 매칭 거절 | 배정된 트레이너 |
| GET | `/trainers/me/requests` | 요청함: 통화·피드백 요청을 한 목록으로 | 트레이너 |
| WS | `/ws` | 새 요청·메시지·통화 신호 | 로그인 |

당사자가 아닌 사람이 부르면 404 `NOT_FOUND`를 돌려준다. 자동 매칭의 트레이너는 요청이 아니라 자신의 **배정**만 다룬다.

## 요청 방식 `mode`

| 값 | 화면 | 방식 |
|---|---|---|
| `AUTO` | 바로 매칭 시작 | 지금 가능한 트레이너에게 한 명씩 차례로 배정한다 |
| `DIRECT` | 통화 요청 남기기 | 고른 트레이너에게 요청을 남긴다. 접속 중이 아니어도 된다 |

| 시간 (서버 설정) | 값 |
|---|---|
| 자동 매칭에서 트레이너 한 명을 기다리는 시간 | 30초 |
| 자동 매칭 전체 | 3분 |
| '지금 가능' 뒤 회원이 응할 수 있는 시간 | 5분 |
| 지정 요청이 유효한 기간 | 7일 |

### 자동 매칭

```
WAITING ─ 트레이너 A에게 배정 ─(거절 또는 30초)─ 트레이너 B에게 배정 ─(수락)─ ACCEPTED, 통화 생성
   ├─(회원 취소)─ CANCELED
   └─(전체 3분이 지나거나 후보가 없음)─ TIMED_OUT
```

- **후보:** `callStatus`가 `AVAILABLE`이고, 응답을 기다리는 다른 배정이 없고, 이 요청에서 아직 배정하지 않은 트레이너. 종목을 보냈으면 그 종목이 전문이어야 한다. [11번](11-credit.md#바로-매칭의-크레딧)을 구현하면 `callPrice`가 정해져 있고 회원이 묶은 크레딧 이하여야 한다. ID가 작은 순서로 고른다.
- 남은 시간이 30초보다 짧으면 배정도 전체 3분이 될 때 끝난다.
- **다음 후보가 없으면 그 즉시 `TIMED_OUT`이다.** 처음부터 없으면 만들자마자, 도중에 거절이나 30초 초과 뒤 남은 후보가 없으면 그때 끝낸다. 3분 안에 새로 접속하는 트레이너를 기다리지 않는다(요구사항 3.3 매칭 규칙). 회원에게는 바로 피드백 채팅을 안내한다.

### 코치 지정

```
WAITING ─(코치 '지금 가능')─ TRAINER_READY ─(회원이 5분 안에 응함)─ ACCEPTED, 통화 생성
   ▲                              │
   └──────(5분 동안 응답 없음)────┘      WAITING ─(7일)─ EXPIRED
WAITING, TRAINER_READY ─(코치 거절)─ DECLINED / (회원 취소)─ CANCELED
```

- 회원은 기다리는 동안 다른 기능을 쓸 수 있다. 화면을 떠나도 요청은 남는다.
- `WAITING`으로 돌아가면 코치가 나중에 다시 알릴 수 있다.
- 7일은 요청한 때부터 센다. 7일이 될 때 `TRAINER_READY`면 5분이 끝나기를 기다렸다가, 회원이 응하지 않으면 `EXPIRED`로 끝낸다.
- `TRAINER_READY`인 동안 트레이너는 `BUSY`라서 자동 매칭이 배정되지 않는다.

## 상태

**통화 요청 `status`**

| 값 | 방식 | 의미 |
|---|---|---|
| `WAITING` | 둘 다 | 대기 |
| `TRAINER_READY` | `DIRECT` | 코치가 가능하다고 알림. 회원의 답을 기다림 |
| `ACCEPTED` | 둘 다 | 통화가 만들어짐 |
| `DECLINED` | `DIRECT` | 코치가 거절함 |
| `CANCELED` | 둘 다 | 회원이 취소함 |
| `TIMED_OUT` | `AUTO` | 3분이 지나거나 후보가 없음 |
| `EXPIRED` | `DIRECT` | 7일 동안 통화하지 못함 |

**배정 `status`** (자동 매칭의 트레이너별 1건): `PENDING` 응답 대기, `ACCEPTED` 수락, `DECLINED` 거절, `TIMED_OUT` 시간 초과, `CANCELED` 회원이 취소함

- `DECLINED`, `TIMED_OUT`, `EXPIRED`로 끝나면 화면에서 영상 피드백 채팅을 안내한다. 통화가 만들어졌지만 연결에 실패한 경우([5번](05-call.md)의 `FAILED`)도 같다.
- 통화 연결에 실패해도 요청은 `ACCEPTED`로 끝난 상태다. 다시 통화하려면 새로 요청한다.

## POST /call-requests

자동 매칭
```json
{ "mode": "AUTO", "exercise": "SQUAT", "analysisId": 501, "message": null }
```

코치 지정
```json
{ "mode": "DIRECT", "trainerId": 10, "analysisId": 501, "message": "스쿼트 자세를 봐주세요." }
```

| 필드 | 조건 |
|---|---|
| `mode` | 필수 |
| `trainerId` | `DIRECT`면 필수. `AUTO`면 보내지 않는다 |
| `exercise` | `AUTO`에서만 선택 |
| `analysisId` | 선택. 자신의 분석만. 보내면 트레이너가 결과를 보는 데 동의한 것이다 |
| `message` | 선택, 500자 이하 |
| `credits`, `clientRequestId` | [11번](11-credit.md#요청-api에-더하는-것)을 구현하면 필수. 응답에는 `payment`가 더해진다 |

응답 201
```json
{
  "id": 801,
  "mode": "DIRECT",
  "status": "WAITING",
  "trainer": { "id": 10, "name": "박코치", "photoUrl": null },
  "exercise": null,
  "message": "스쿼트 자세를 봐주세요.",
  "analysis": { "id": 501, "exercise": "SQUAT", "overallLevel": "SLIGHT" },
  "callId": null,
  "requestedAt": "2026-12-23T05:00:00Z",
  "expiresAt": "2026-12-30T05:00:00Z",
  "readyExpiresAt": null
}
```

- `trainer`: `AUTO`는 지금 배정된 트레이너다. 다음 트레이너로 넘어가면 바뀌고, 배정된 사람이 없으면 `null`이다.
- `expiresAt`: `AUTO`는 3분 뒤, `DIRECT`는 7일 뒤다.
- `readyExpiresAt`: `TRAINER_READY`일 때만 회원이 응해야 하는 시각이 들어 있다.
- `callId`: `ACCEPTED`일 때만 들어 있다. 이 ID로 통화 화면에 들어간다.

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 필드 조건 위반, 남의 분석 첨부 |
| 404 | `NOT_FOUND` | 트레이너가 없음 |
| 409 | `REQUEST_ALREADY_OPEN` | `AUTO`: 진행 중인 자동 매칭이 있음. `DIRECT`: 그 트레이너에게 남긴 요청이 아직 끝나지 않음 |
| 409 | `CALL_ALREADY_ACTIVE` | `AUTO`인데 이미 통화 중임 |

## GET /call-requests · GET /call-requests/{requestId}

목록은 `size`, `cursor`를 공통 규칙대로 받고, `status`로 거를 수 있다. `requestedAt` 내림차순, 같으면 `id` 내림차순이다. 항목과 상세 모두 위 응답과 같은 형식이다.

다시 접속한 회원은 `GET /call-requests?status=TRAINER_READY`로 놓친 '지금 가능' 알림을 확인한다.

## 회원의 동작

요청 본문은 없고, 응답 200은 바뀐 통화 요청 전체다.

| 주소 | 부를 수 있는 상태 | 결과 |
|---|---|---|
| `/cancel` | `WAITING`, `TRAINER_READY` | `CANCELED`. 기다리던 배정도 `CANCELED` |
| `/accept` | `TRAINER_READY` | `ACCEPTED`. 통화를 `CONNECTING`으로 만든다. 진행 중인 자동 매칭이 있으면 함께 취소한다 |

자동 매칭 대기 화면을 떠날 때는 프론트가 `/cancel`을 부른다. 코치 지정은 떠나도 부르지 않는다.

## 트레이너의 동작

요청 본문은 없고, 응답 200은 바뀐 요청함 항목이다. 배정을 수락하면 그 안의 `callId`로 통화 화면에 들어간다.

| 주소 | 부를 수 있는 상태 | 결과 |
|---|---|---|
| `/call-assignments/{id}/accept` | 배정 `PENDING` | 배정과 요청이 `ACCEPTED`. 통화를 `CONNECTING`으로 만든다 |
| `/call-assignments/{id}/decline` | 배정 `PENDING` | 배정이 `DECLINED`. 바로 다음 트레이너에게 배정한다 |
| `/call-requests/{id}/ready` | `DIRECT`, `WAITING` | `TRAINER_READY`. 회원에게 사이트 안 알림을 띄운다 |
| `/call-requests/{id}/decline` | `DIRECT`, `WAITING`, `TRAINER_READY` | `DECLINED` |

**회원·트레이너 공통 에러**

| 상태 | code | 상황 |
|---|---|---|
| 409 | `INVALID_STATE` | 위 상태가 아님. 이미 취소·만료됐거나 다음 트레이너로 넘어감 |
| 409 | `TRAINER_BUSY` | 트레이너가 통화 중이거나, 다른 회원의 응답이나 자신의 다른 배정을 기다리는 중 |
| 409 | `CALL_ALREADY_ACTIVE` | 회원이 이미 통화 중임 |

## GET /trainers/me/requests

| 쿼리 | 필수 | 설명 |
|---|---|---|
| `status` | X | `NEW`, `READY`, `ACCEPTED`, `DECLINED`. 빼면 전체 |
| `size`, `cursor` | X | 공통 규칙 |

`requestedAt` 내림차순, 같으면 `kind` 오름차순(`AUTO_CALL` → `DIRECT_CALL` → `FEEDBACK`), 그다음 `id` 내림차순이다. 커서는 마지막 항목의 (`requestedAt`, `kind`, `id`)를 담는다.

응답 200
```json
{
  "items": [
    {
      "kind": "AUTO_CALL",
      "id": 9101,
      "member": { "id": 1, "name": "김회원" },
      "status": "NEW",
      "text": null,
      "analysis": { "id": 501, "exercise": "SQUAT", "overallLevel": "SLIGHT" },
      "video": null,
      "answerLimit": null,
      "callId": null,
      "requestedAt": "2026-12-23T05:00:00Z",
      "expiresAt": "2026-12-23T05:00:30Z"
    },
    {
      "kind": "FEEDBACK",
      "id": 301,
      "member": { "id": 2, "name": "이회원" },
      "status": "NEW",
      "text": "지금 자세로 무게를 올려도 되는지 봐주세요.",
      "analysis": null,
      "video": { "id": 71, "fileName": "squat.mp4" },
      "answerLimit": 3,
      "callId": null,
      "requestedAt": "2026-12-23T04:48:00Z",
      "expiresAt": null
    }
  ],
  "nextCursor": null
}
```

| `kind` | `id` | `NEW` | `READY` | `ACCEPTED` | `DECLINED` |
|---|---|---|---|---|---|
| `AUTO_CALL` | 배정 ID | `PENDING` | 없음 | `ACCEPTED` | `DECLINED` |
| `DIRECT_CALL` | 통화 요청 ID | `WAITING` | `TRAINER_READY` | `ACCEPTED` | `DECLINED` |
| `FEEDBACK` | 대화 ID | `REQUESTED` | 없음 | `WAITING_ANSWER`, `ANSWERED`, `CLOSED` | `DECLINED` |

- 취소·만료·시간 초과로 끝난 것은 나오지 않는다. 자동 매칭은 30초 안에 답하지 않으면 다음 트레이너에게 넘어가므로 요청함에서도 사라진다.
- `text`는 통화 요청의 `message` 또는 피드백의 첫 메시지다. 피드백의 `analysis`와 `video`는 처음 첨부된 것이다.
- 요청함의 `video`에는 재생 주소가 없다. 피드백 요청을 수락하기 전에 영상을 보려면 `GET /feedback-threads/{id}/messages`([3번](03-feedback-chat.md))를 부른다. 담당 트레이너는 `REQUESTED`부터 대화 참여자다.
- `requestedAt`: 배정된 시각, 지정 요청을 남긴 시각, 첫 메시지를 보낸 시각이다.
- `expiresAt`: `AUTO_CALL`은 배정이 끝나는 시각, `DIRECT_CALL`은 7일 뒤(`READY`면 회원이 응해야 하는 시각)다. `FEEDBACK`은 지금 `null`이고, [3번의 7일 만료](03-feedback-chat.md#대화-상태-status)를 구현하면 `NEW`일 때 요청한 지 7일 뒤다.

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
| `REQUEST_UPDATED` | 트레이너 | 요청함 항목 하나. 회원이 5분 안에 응하지 않아 `NEW`로 돌아간 경우 등 |
| `REQUEST_REMOVED` | 트레이너 | `{ "kind": "AUTO_CALL", "id": 9101 }`. 취소·만료되거나 다음 트레이너로 넘어감 |
| `CALL_REQUEST_UPDATED` | 회원 | 통화 요청 전체. `TRAINER_READY`면 '지금 가능' 알림을 띄운다 |
| `THREAD_UPDATED` | 회원·트레이너 | 대화 전체 |
| `MESSAGE_CREATED` | 상대방 | `{ "threadId": 301, "message": { } }` |
| `TRAINER_STATUS_CHANGED` | 로그인한 모두 | `{ "trainerId": 10, "callStatus": "BUSY" }` |
| `CALL_UPDATED`, `CALL_SIGNAL`, `CALL_CHAT` | 통화 참여자 | [5번](05-call.md) 참고 |

**프론트 → 서버**: `AUTH`, `CALL_CONNECTED`, `CALL_SIGNAL`, `CALL_CHAT`. 수락·거절·메시지 전송은 REST로만 한다.

사이트를 보고 있지 않은 사람에게 이메일이나 푸시로 알리는 것은 CALL-13(P1)이라 넣지 않았다.

## 통화 상태 `callStatus` 계산

[1번](01-auth-trainer.md)의 규칙을 이렇게 구현한다. 위에서부터 먼저 맞는 것을 쓴다.

| 값 | 조건 |
|---|---|
| `BUSY` | `CONNECTING` 또는 `IN_PROGRESS`인 통화가 있거나, `TRAINER_READY`인 지정 요청이 있음 |
| `AVAILABLE` | 통화 가능을 켰고 WebSocket에 연결돼 있음 |
| `OFFLINE` | 그 밖의 경우 |

**접속 여부**: 한 사람이 여러 탭이나 기기로 동시에 연결할 수 있으므로 사용자마다 인증된 연결 수를 센다. 연결이 하나라도 있으면 접속 중이고, 마지막 연결이 끊길 때 `OFFLINE`이 된다. 이벤트는 그 사람의 모든 연결에 보낸다.

## 테이블

**call_requests**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| member_id | bigint FK → users.id | (member_id, requested_at desc, id desc) 인덱스 |
| trainer_id | bigint NULL, FK → users.id | `DIRECT`만. (trainer_id, requested_at desc, id desc) 인덱스 |
| mode, status | varchar(20) | |
| exercise | varchar(20) NULL | |
| message | varchar(500) NULL | |
| analysis_id | bigint NULL, FK → analyses.id | |
| requested_at, expires_at | timestamptz | |
| ready_at, ready_expires_at | timestamptz NULL | 마지막 '지금 가능' 시각과 응답 기한 |
| ended_at | timestamptz NULL | |

끝나지 않은 상태(`WAITING`, `TRAINER_READY`)만 대상으로 부분 UNIQUE 인덱스를 둔다: `AUTO`는 `member_id`, `DIRECT`는 `(member_id, trainer_id)`.

**call_assignments**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| call_request_id | bigint FK → call_requests.id | (call_request_id, trainer_id) UNIQUE |
| trainer_id | bigint FK → users.id | `PENDING`만 대상으로 하는 부분 UNIQUE 인덱스 |
| status | varchar(20) | |
| assigned_at, expires_at | timestamptz | |
| responded_at | timestamptz NULL | |

## 구현 메모 (Spring Boot)

- 배정 시간 초과, 전체 시간 초과, '지금 가능' 만료, 7일 만료는 1초마다 도는 스케줄러가 처리한다. 스케줄러가 늦어도 수락할 때 기한을 다시 확인한다.
- 수락은 통화 요청 행을 잠그고 처리해 한 번만 인정한다. 한 사람이 동시에 두 통화를 하지 못하게 하는 것은 `calls`의 부분 UNIQUE 인덱스가 마지막으로 막는다.
- 이벤트는 DB 커밋 뒤에 보낸다(`@TransactionalEventListener`).
- 접속 정보는 서버 메모리에 둔다. 서버를 여러 대로 늘리면 Redis 같은 공용 저장소가 필요하다.
- 요청함은 배정, 지정 요청, 대화를 `UNION ALL`로 합쳐 정렬하고 자른다. 각각 조회해 합치면 커서가 어긋난다.
- WebSocket의 허용 주소도 `CORS_ALLOWED_ORIGIN`(쉼표로 여러 개)과 같게 한다. `/ws`는 인증 필터를 통과시키고 `AUTH`에서 검사한다.

## 완료 확인

- [ ] 첫 트레이너가 거절하면 바로, 응답하지 않으면 30초 뒤 다음 트레이너에게 배정됨
- [ ] 3분이 지나거나 후보가 없으면 `TIMED_OUT`이 되고 피드백 채팅을 안내함
- [ ] 접속하지 않은 트레이너에게도 지정 요청을 남길 수 있음
- [ ] 코치가 '지금 가능'을 누르면 회원 화면에 새로고침 없이 알림이 뜨고, 응하면 통화가 만들어짐
- [ ] 회원이 5분 동안 응하지 않으면 `WAITING`으로 돌아가고 코치가 다시 알릴 수 있음
- [ ] 7일이 지나면 `EXPIRED`가 됨
- [ ] `TRAINER_READY`인 동안 그 트레이너에게 자동 매칭이 배정되지 않음
- [ ] 회원 취소와 트레이너 수락이 동시에 들어와도 하나만 성공함
- [ ] 이미 다음 트레이너로 넘어간 배정을 수락하면 409 `INVALID_STATE`
- [ ] 요청함을 `size=1`로 끝까지 넘겨도 빠지거나 겹치는 항목이 없음
- [ ] 잘못된 토큰으로 WebSocket에 연결하면 4401로 끊김
