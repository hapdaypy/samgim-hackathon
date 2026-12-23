# API 3. 영상 피드백 채팅

관련 요구사항: CHAT-01 ~ CHAT-05, CHAT-08. 새 메시지 실시간 수신(CHAT-06)은 [4번](04-call-request.md#websocket)의 WebSocket을 쓴다. **이 문서의 REST API를 먼저 만들고, 실시간 이벤트(`THREAD_UPDATED`, `MESSAGE_CREATED`)는 4번에서 WebSocket을 만들 때 붙인다.** 그 전까지 프론트는 목록 API를 다시 불러온다.

**요청 한 번이 대화 하나다.** 회원이 트레이너를 골라 첫 질문을 보내면 대화가 생기고, 트레이너가 정해진 횟수만큼 답변하면 끝난다. 횟수가 남았는데 트레이너가 끝내려면 **회원이 동의해야 한다.** 회원은 언제든 직접 끝낼 수 있다. 끝난 대화는 읽기만 할 수 있고, 회원은 별점과 리뷰를 남길 수 있다([7번](07-review.md)).

| 메서드 | 주소 | 설명 | 권한 |
|---|---|---|---|
| POST | `/videos` | 채팅에 첨부할 영상 업로드 | 회원 |
| POST | `/feedback-threads` | 첫 질문을 보내 대화 요청 | 회원 |
| GET | `/feedback-threads` | 내 대화 목록 | 로그인 |
| GET | `/feedback-threads/{threadId}` | 대화 상세 | 대화 참여자 |
| GET | `/feedback-threads/{threadId}/messages` | 메시지 목록 | 대화 참여자 |
| POST | `/feedback-threads/{threadId}/messages` | 질문·답변 보내기 | 대화 참여자 |
| POST | `/feedback-threads/{threadId}/accept` | 요청 수락 | 담당 트레이너 |
| POST | `/feedback-threads/{threadId}/decline` | 요청 거절 | 담당 트레이너 |
| POST | `/feedback-threads/{threadId}/cancel` | 요청 취소 | 요청한 회원 |
| POST | `/feedback-threads/{threadId}/close-request` | 종료 제안 | 담당 트레이너 |
| POST | `/feedback-threads/{threadId}/close-request/accept` | 종료 동의 | 요청한 회원 |
| POST | `/feedback-threads/{threadId}/close-request/decline` | 종료 거절, 대화 계속 | 요청한 회원 |
| POST | `/feedback-threads/{threadId}/close` | 회원이 직접 종료 | 요청한 회원 |

- 통화 요청까지 합친 트레이너 요청함은 [4번](04-call-request.md#get-trainersmerequests)에 있다.
- **대화 참여자**: 요청한 회원은 모든 상태에서, 담당 트레이너는 `REQUESTED`, `WAITING_ANSWER`, `ANSWERED`, `CLOSED`일 때다. 트레이너는 수락하기 전에도 상세와 메시지(영상 포함)를 보고 수락·거절을 정한다. `DECLINED`, `CANCELED`, `EXPIRED`인 대화는 트레이너가 볼 수 없다.
- 참여자가 아닌 사람이 부르면 존재를 숨기기 위해 404 `NOT_FOUND`를 돌려준다.

## 대화 상태 `status`

| 값 | 화면 표시 | 의미 |
|---|---|---|
| `REQUESTED` | 수락 대기 | 트레이너의 수락을 기다림 |
| `WAITING_ANSWER` | 피드백 대기 | 트레이너가 답할 차례 |
| `ANSWERED` | 답변 도착 | 마지막 메시지가 트레이너의 답변 |
| `CLOSED` | 종료 | 끝난 대화 |
| `DECLINED` | 거절 | 트레이너가 거절함 |
| `CANCELED` | 취소 | 회원이 수락 전에 취소함 |
| `EXPIRED` | 만료 | 7일 동안 트레이너가 수락하지 않음. [11번](11-credit.md)과 함께 구현한다 |

```
첫 질문 ─ REQUESTED ─(수락)─ WAITING_ANSWER ⇄ ANSWERED ─(횟수 소진 / 회원 동의 / 회원 종료)─ CLOSED
             ├─(회원 취소)─ CANCELED
             ├─(거절)─ DECLINED
             └─(7일)─ EXPIRED
```

- `CLOSED`, `DECLINED`, `CANCELED`, `EXPIRED`는 바뀌지 않는다.
- 7일은 대화를 요청한 때(`createdAt`)부터 세고, 회원이 질문을 더 보내도 늘어나지 않는다. 묶인 크레딧은 만료될 때 돌려준다. 통화 요청과 같은 스케줄러가 처리하고, 수락할 때도 기한을 다시 확인해 지났으면 409 `INVALID_STATE`다. 만료되면 회원에게 `THREAD_UPDATED`, 트레이너에게 `REQUEST_REMOVED`를 보낸다.
- 회원은 트레이너마다 진행 중인(`REQUESTED`, `WAITING_ANSWER`, `ANSWERED`) 대화를 하나만 가질 수 있다. 끝난 뒤 다시 요청하면 새 대화가 생긴다.
- 트레이너가 수락하고 답하지 않아도 기한은 두지 않는다. 회원이 [직접 종료](#회원이-직접-종료하기)하고 다른 트레이너나 같은 트레이너에게 새로 요청할 수 있다.

## 답변 횟수

- `answerLimit`: 최대 답변 횟수. **대화를 요청할 때의 값으로 고정**한다. 트레이너가 나중에 프로필을 바꿔도 이미 만든 대화는 그대로다.
- `answersUsed`: 트레이너가 보낸 메시지 수. 회원의 질문은 세지 않는다.
- 답변을 보내 `answersUsed`가 `answerLimit`과 같아지면 같은 트랜잭션에서 `CLOSED`로 바꾼다.

| `closeReason` | 의미 |
|---|---|
| `LIMIT_REACHED` | 답변 횟수를 다 씀 |
| `MEMBER_AGREED` | 트레이너가 종료를 제안하고 회원이 동의함 |
| `MEMBER_ENDED` | 회원이 직접 종료함 |

## POST /videos

`multipart/form-data`로 보낸다.

| 파트 | 조건 |
|---|---|
| `file` | 필수. mp4·mov·webm, 200MB 이하 |
| `durationMs` | 필수. 1~30000 정수. 프론트가 `<video>`로 영상을 열어 잰 길이(`duration × 1000`을 반올림) |

응답 201
```json
{ "id": 71, "fileName": "squat.mp4", "durationMs": 14200, "sizeBytes": 18350080 }
```

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 파일이나 `durationMs`가 없음, mp4·mov·webm이 아님, `durationMs`가 30000 초과 |
| 413 | `FILE_TOO_LARGE` | 200MB 초과 |

- 형식은 확장자가 아니라 파일 내용(파일 앞부분의 시그니처)으로 확인한다.
- **영상 길이는 서버가 다시 재지 않는다.** 재생할 수 없는 영상과 30초 초과는 프론트가 올리기 전에 막는다. 서버에서 길이를 재려면 ffprobe 같은 외부 프로그램이 필요해 이번 범위에서는 프론트 값을 믿는다. `durationMs`는 트레이너 답변의 `target.timeMs` 상한을 검사하는 데 쓴다.
- 파일은 [공통 규칙의 파일 저장](00-common.md#파일-저장과-주소)대로 저장하고 내려준다.
- 이 영상은 채팅용이다. **불균형 측정에 쓴 영상은 지금처럼 서버로 보내지 않는다.**
- 올린 영상 삭제(요구사항 5절 '삭제')는 P1이라 이번 범위에 넣지 않는다.

## POST /feedback-threads

요청
```json
{ "trainerId": 10, "clientMessageId": "b0f1c1c2-6d0e-4d0f-9a55-0c3e2f7f9a10", "text": "무릎 방향이 맞는지 봐주실 수 있나요?", "videoId": 71, "analysisId": 501 }
```

[11번](11-credit.md#요청-api에-더하는-것)을 구현하면 `credits`가 필수로 더해지고, 대화 응답에 `payment`가 들어간다.

`trainerId`는 필수이고, 나머지는 아래 [메시지 보내기](#post-feedback-threadsthreadidmessages)의 회원 조건과 같다. 트레이너가 접속 중이 아니어도 요청할 수 있다.

응답은 메시지 보내기와 같은 형식이고 새로 만들면 201이다. 같은 `clientMessageId`로 다시 보내면 기존 대화를 200으로 돌려준다. **재전송 확인을 진행 중 대화 확인보다 먼저 한다.** 그래야 첫 요청이 성공한 뒤의 재시도가 409 `THREAD_ALREADY_OPEN`이 되지 않는다.

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 조건에 맞지 않음 |
| 404 | `NOT_FOUND` | 트레이너가 없음 |
| 409 | `THREAD_ALREADY_OPEN` | 그 트레이너와 진행 중인 대화가 있음. 프론트는 그 대화를 연다 |

## GET /feedback-threads

| 쿼리 | 필수 | 설명 |
|---|---|---|
| `state` | X | `OPEN` 진행 중, `ENDED` 끝난 대화(`CLOSED`, `DECLINED`, `CANCELED`, `EXPIRED`). 빼면 전체 |
| `size`, `cursor` | X | 공통 규칙 |

회원에게는 자신이 요청한 대화가, 트레이너에게는 자신이 **수락한** 대화가 나온다. `lastMessageAt` 내림차순, 같으면 `id` 내림차순이다.

응답 200
```json
{
  "items": [
    {
      "id": 301,
      "trainer": { "id": 10, "name": "박코치", "photoUrl": null },
      "member": { "id": 1, "name": "김회원" },
      "status": "ANSWERED",
      "answerLimit": 3,
      "answersUsed": 1,
      "closeRequestedAt": null,
      "closeReason": null,
      "lastMessage": { "senderRole": "TRAINER", "text": "발끝과 무릎이 같은 방향인지 확인해 보세요." },
      "lastMessageAt": "2026-12-23T05:20:00Z",
      "createdAt": "2026-12-23T05:00:00Z"
    }
  ],
  "nextCursor": null
}
```

- `closeRequestedAt`: 트레이너가 종료를 제안한 시각. 회원의 답을 기다리는 동안에만 값이 있다. 이때 회원 화면에 '종료할게요'와 '계속할게요'를 보여준다.
- 트레이너 화면의 묶음은 상태로 나눈다: `WAITING_ANSWER` 답변할 대화, `ANSWERED` 회원 답을 기다리는 대화, `CLOSED` 종료한 대화.
- 끝난 대화의 별점·리뷰(`review`)는 [7번](07-review.md)에서 이 응답에 더한다.

## GET /feedback-threads/{threadId}

응답 200: 목록의 항목 하나와 같은 형식이다.

## GET /feedback-threads/{threadId}/messages

`size`, `cursor`는 공통 규칙이다. **최신순**으로 나오므로 화면에서는 뒤집어 보여준다.

응답 200
```json
{
  "items": [
    {
      "id": 9002,
      "senderRole": "TRAINER",
      "text": "발끝과 무릎이 같은 방향인지 확인해 보세요.",
      "video": null,
      "analysis": null,
      "target": { "videoId": 71, "timeMs": 7000 },
      "createdAt": "2026-12-23T05:20:00Z"
    },
    {
      "id": 9001,
      "senderRole": "MEMBER",
      "text": "무릎 방향이 맞는지 봐주실 수 있나요?",
      "video": { "id": 71, "fileName": "squat.mp4", "durationMs": 14200, "url": "https://...", "urlExpiresAt": "2026-12-23T06:20:00Z" },
      "analysis": { "id": 501, "exercise": "SQUAT", "overallLevel": "SLIGHT" },
      "target": null,
      "createdAt": "2026-12-23T05:00:00Z"
    }
  ],
  "nextCursor": null
}
```

- `video.url`: `<video>` 태그는 토큰 헤더를 보낼 수 없으므로 1시간짜리 서명된 주소를 준다. 만료되면 메시지를 다시 조회한다.
- `analysis`는 요약이다. 전체 결과는 `GET /analyses/{id}`로 받는다.
- `target`: 트레이너가 답변을 단 영상과 장면. 누르면 그 시점으로 이동한다.

## POST /feedback-threads/{threadId}/messages

회원 요청
```json
{ "clientMessageId": "b0f1c1c2-6d0e-4d0f-9a55-0c3e2f7f9a10", "text": "무릎 방향이 맞는지 봐주실 수 있나요?", "videoId": 71, "analysisId": 501 }
```

트레이너 요청
```json
{ "clientMessageId": "5e4c5a3c-31a8-4a53-8c7e-16b1d4b8a5d2", "text": "발끝과 무릎이 같은 방향인지 확인해 보세요.", "target": { "videoId": 71, "timeMs": 7000 } }
```

| 필드 | 회원 | 트레이너 |
|---|---|---|
| `clientMessageId` | 필수, UUID. 같은 값으로 다시 보내면 새로 만들지 않고 기존 메시지를 돌려준다 | 같음 |
| `text` | 2000자 이하. 영상이나 측정 결과가 없으면 필수 | 필수, 2000자 이하 |
| `videoId` | 선택. 자신이 올렸고 다른 메시지에 쓰지 않은 영상 | 보낼 수 없음 |
| `analysisId` | 선택. 자신의 분석 | 보낼 수 없음 |
| `target` | 보낼 수 없음 | 선택. 이 대화에 올라온 영상이고 `timeMs`는 0 이상 영상 길이 이하 |

응답 201. 다시 보낸 요청이면 200이다. 바뀐 대화도 함께 돌려줘 상태와 남은 횟수를 바로 갱신할 수 있다.
```json
{ "message": { "id": 9002 }, "thread": { "id": 301, "status": "ANSWERED", "answerLimit": 3, "answersUsed": 1 } }
```
위 예시는 줄인 것이다. 실제로는 `message`와 `thread` 모두 조회 API와 같은 전체 형식이다.

**보낸 뒤 상태**

| 보낸 사람 | 보내기 전 | 보낸 뒤 |
|---|---|---|
| 회원 | `REQUESTED` | `REQUESTED` |
| 회원 | `WAITING_ANSWER`, `ANSWERED` | `WAITING_ANSWER` |
| 트레이너 | `WAITING_ANSWER`, `ANSWERED` | `ANSWERED`, 마지막 답변이면 `CLOSED` |

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 위 조건에 맞지 않음. 남의 영상·분석을 넣은 경우도 여기에 해당한다 |
| 409 | `THREAD_ENDED` | 끝난 대화 |
| 409 | `THREAD_NOT_ACCEPTED` | 트레이너가 수락하기 전에 답변함 |

## 요청 수락 · 거절 · 취소

세 API 모두 요청 본문이 없고, 응답 200은 바뀐 대화 전체다(상세 조회와 같은 형식).

| 주소 | 부를 수 있는 상태 | 결과 |
|---|---|---|
| `/accept` | `REQUESTED` | `WAITING_ANSWER` |
| `/decline` | `REQUESTED` | `DECLINED` |
| `/cancel` | `REQUESTED` | `CANCELED` |

| 상태 | code | 상황 |
|---|---|---|
| 409 | `INVALID_STATE` | 위 상태가 아님. 회원 취소와 트레이너 수락이 겹치면 먼저 처리된 쪽만 성공한다 |

## 회원 동의를 받아 종료하기

답변 횟수가 남았을 때만 쓴다. 횟수를 다 쓰면 동의 없이 자동으로 종료된다. 세 API 모두 요청 본문이 없고, 응답 200은 바뀐 대화 전체다.

| 주소 | 부르는 사람 | 결과 |
|---|---|---|
| `/close-request` | 트레이너 | `closeRequestedAt`을 기록한다. `status`는 그대로다. 이미 제안했으면 바꾸지 않고 200 |
| `/close-request/accept` | 회원 | `CLOSED`, `MEMBER_AGREED` |
| `/close-request/decline` | 회원 | `closeRequestedAt`을 `null`로 되돌리고 대화를 계속한다 |

- 제안 중에도 두 사람 모두 메시지를 보낼 수 있다. **누구든 새 메시지를 보내면 제안은 사라진다.** 마지막 답변이면 평소처럼 자동 종료된다.
- 회원이 답하지 않으면 종료되지 않는다. 시간이 지나도 동의한 것으로 보지 않는다.
- 회원에게는 남은 답변 횟수와, 동의하면 되돌릴 수 없다는 점을 알린다.
- 제안, 동의, 거절은 모두 `THREAD_UPDATED`로 상대에게 알린다.

| 상태 | code | 상황 |
|---|---|---|
| 403 | `FORBIDDEN` | 회원이 제안하거나 트레이너가 동의·거절함 |
| 409 | `INVALID_STATE` | `WAITING_ANSWER`나 `ANSWERED`가 아님 |
| 409 | `ANSWER_REQUIRED` | 답변을 하나도 하지 않고 제안함 |
| 409 | `CLOSE_NOT_REQUESTED` | 제안이 없거나 이미 사라졌는데 동의·거절함 |

## 회원이 직접 종료하기

`POST /feedback-threads/{threadId}/close`. 트레이너가 답하지 않거나 더 물어볼 것이 없을 때 회원이 끝낸다. 요청 본문이 없고, 응답 200은 바뀐 대화 전체다.

| 부를 수 있는 상태 | 결과 |
|---|---|
| `WAITING_ANSWER`, `ANSWERED` | `CLOSED`, `MEMBER_ENDED`. 종료 제안이 있었으면 함께 사라진다 |

- 수락 전(`REQUESTED`)에는 이 API 대신 `/cancel`을 쓴다.
- 화면에서는 남은 답변 횟수와 되돌릴 수 없다는 점을 알리고 한 번 더 확인받는다.
- 종료는 `THREAD_UPDATED`로 트레이너에게 알린다.

| 상태 | code | 상황 |
|---|---|---|
| 403 | `FORBIDDEN` | 트레이너가 부름 |
| 409 | `INVALID_STATE` | `WAITING_ANSWER`나 `ANSWERED`가 아님 |

## 첨부한 측정 결과 보기

`GET /analyses/{analysisId}`([2번](02-analysis.md))를 다음 트레이너도 볼 수 있다.

- 그 분석이 첨부된 대화의 담당 트레이너. 대화가 `DECLINED`, `CANCELED`, `EXPIRED`면 볼 수 없다.
- 그 분석이 첨부된 자동 매칭을 배정받은 트레이너. 배정이 `PENDING`이나 `ACCEPTED`일 때만 볼 수 있다.
- 그 분석이 첨부된 지정 요청을 받은 트레이너. 요청이 `WAITING`, `TRAINER_READY`, `ACCEPTED`일 때만 볼 수 있다.

**승인 상태(`APPROVED`)가 아닌 트레이너는 위에 해당해도 볼 수 없고 404 `NOT_FOUND`다.** 승인이 취소되면 지난 대화의 측정 결과와 통증 기록도 바로 볼 수 없다. 다시 승인되면 볼 수 있다. 승인 상태는 [8번](08-account.md#트레이너-승인)을 구현할 때 생기므로 그때 함께 적용한다.

통증 기록도 응답에 함께 들어 있으므로, 첨부 전에 화면에서 회원에게 알려야 한다.

## 테이블

**feedback_threads**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| member_id, trainer_id | bigint FK → users.id | |
| status | varchar(20) | |
| answer_limit | int | 요청 당시 값 |
| answers_used | int, 기본 0 | |
| close_requested_at | timestamptz NULL | 종료 제안 시각 |
| close_reason | varchar(20) NULL | |
| last_message_at | timestamptz | (member_id, last_message_at desc, id desc), (trainer_id, last_message_at desc, id desc) 인덱스 |
| created_at, closed_at | timestamptz | `closed_at`은 null 가능 |

진행 중인 대화가 겹치지 않도록 `(member_id, trainer_id)`에 진행 중 상태만 대상으로 하는 부분 UNIQUE 인덱스를 둔다.

**feedback_messages**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| thread_id | bigint FK → feedback_threads.id | (thread_id, id desc) 인덱스 |
| sender_id | bigint FK → users.id | |
| client_message_id | uuid | (sender_id, client_message_id) UNIQUE |
| text | varchar(2000) NULL | |
| video_id | bigint NULL UNIQUE, FK → videos.id | |
| analysis_id | bigint NULL, FK → analyses.id | |
| target_video_id | bigint NULL, FK → videos.id | |
| target_time_ms | int NULL | |
| created_at | timestamptz | |

**videos**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| owner_id | bigint FK → users.id | |
| storage_key | varchar(255) | `MEDIA_DIR` 안의 위치. 응답에 넣지 않는다 |
| file_name | varchar(255) | |
| content_type | varchar(50) | |
| duration_ms, size_bytes | int, bigint | `duration_ms`는 프론트가 보낸 값 |
| created_at | timestamptz | 24시간 안에 메시지에 쓰지 않으면 지운다 |

## 구현 메모 (Spring Boot)

- 상태 변경과 답변 저장은 대화 행을 잠그고(`PESSIMISTIC_WRITE`) 처리한다. 그래야 동시에 답변을 두 번 보내도 횟수를 넘지 않는다.
- 업로드 용량과 413 처리는 [공통 규칙](00-common.md#구현-기준-spring-boot)을 따른다. 전체 제한을 200MB로 두므로 이 API는 따로 확인하지 않아도 된다. 지금은 초과 예외가 500으로 나가므로 `ApiExceptionHandler`에 413 처리를 추가한다.
- 영상 주소는 [공통 규칙의 파일 저장](00-common.md#파일-저장과-주소)대로 메시지를 조회할 때마다 1시간짜리 서명을 새로 만든다.

## 완료 확인

- [ ] 답변 횟수가 2면 두 번째 답변과 동시에 `CLOSED`, `LIMIT_REACHED`가 됨
- [ ] 마지막 답변을 동시에 두 번 보내도 `answersUsed`가 `answerLimit`을 넘지 않음
- [ ] 회원이 질문을 여러 번 보내도 `answersUsed`가 그대로임
- [ ] 트레이너가 횟수를 바꿔도 진행 중인 대화의 `answerLimit`은 그대로임
- [ ] 진행 중인 대화가 있는 트레이너에게 다시 요청하면 409 `THREAD_ALREADY_OPEN`
- [ ] 답변 없이 종료를 제안하면 409 `ANSWER_REQUIRED`
- [ ] 트레이너가 제안만 한 상태에서는 대화가 끝나지 않고, 회원이 동의해야 `CLOSED`가 됨
- [ ] 제안한 뒤 새 메시지가 오가면 제안이 사라지고, 그 뒤 동의하면 409 `CLOSE_NOT_REQUESTED`
- [ ] 회원이 직접 종료하면 `CLOSED`, `MEMBER_ENDED`가 되고, 같은 트레이너에게 새로 요청할 수 있음
- [ ] 7일 동안 수락하지 않으면 `EXPIRED`가 되고, 같은 트레이너에게 새로 요청할 수 있음
- [ ] 담당 트레이너는 수락 전에도 메시지와 영상을 볼 수 있고, 거절한 뒤에는 404
- [ ] 서명이 틀리거나 만료된 영상 주소는 404
- [ ] 다른 회원·트레이너가 대화를 조회하면 404
- [ ] 첨부된 분석을 담당 트레이너는 볼 수 있고, 다른 트레이너는 404
