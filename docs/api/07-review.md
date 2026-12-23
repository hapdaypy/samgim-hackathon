# API 7. 별점과 리뷰

관련 요구사항: REVIEW-01, REVIEW-02. 회원이 끝난 피드백 채팅([3번](03-feedback-chat.md))과 끝난 영상통화([5번](05-call.md))에 별점과 리뷰를 남긴다. **대화 하나, 통화 하나에 리뷰는 하나다.**

| 메서드 | 주소 | 설명 | 권한 |
|---|---|---|---|
| PUT | `/feedback-threads/{threadId}/review` | 채팅 리뷰 쓰기·고치기 | 요청한 회원 |
| PUT | `/calls/{callId}/review` | 통화 리뷰 쓰기·고치기 | 통화한 회원 |

리뷰만 조회하는 API는 없다. 아래처럼 대화와 통화 응답에 함께 들어 있다.

## 리뷰를 쓸 수 있을 때

| 대상 | 조건 |
|---|---|
| 채팅 | `status`가 `CLOSED`이고 `answersUsed`가 1 이상. 끝난 이유(`closeReason`)는 상관없다 |
| 통화 | `status`가 `ENDED`. 연결되지 못한 `FAILED`에는 쓸 수 없다 |

- 거절(`DECLINED`)·취소(`CANCELED`)·만료(`EXPIRED`)된 대화와, 답변을 한 번도 받지 못하고 끝낸 대화에는 쓸 수 없다.
- 쓰는 기한은 없다. 저장한 뒤에도 언제든 고칠 수 있다.
- 리뷰 삭제는 이번 범위에 넣지 않는다. 글만 지우려면 `text`를 `null`로 보낸다.

## 리뷰 저장하기

두 API의 요청과 규칙이 같다. 리뷰가 없으면 만들고, 있으면 보낸 내용으로 바꾼다.

요청
```json
{ "rating": 5, "text": "설명이 쉬워요. 무릎 방향이 바로 잡혔어요." }
```

| 필드 | 조건 |
|---|---|
| `rating` | 필수, 1~5 정수 |
| `text` | 선택, 앞뒤 공백을 빼고 500자 이하. 빼거나 빈 문자열이면 `null`로 저장 |

응답 200: 채팅은 바뀐 대화 전체(`GET /feedback-threads/{threadId}`와 같은 형식), 통화는 바뀐 통화 전체(`GET /calls/{callId}`와 같은 형식)다. 새로 만들 때도 200이다.

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 위 조건에 맞지 않음 |
| 403 | `FORBIDDEN` | 담당 트레이너가 부름 |
| 404 | `NOT_FOUND` | 대화나 통화가 없거나 참여자가 아님 |
| 409 | `INVALID_STATE` | 대화가 `CLOSED`가 아니거나 통화가 `ENDED`가 아님 |
| 409 | `ANSWER_REQUIRED` | 답변을 한 번도 받지 못하고 끝난 대화 |

'설명이 쉬워요' 같은 추천 문구는 프론트가 `text`에 글자로 넣는다. 서버는 따로 구분하지 않는다.

## 대화와 통화 응답에 더하는 필드

대화의 목록·상세(3번)와 통화의 목록·상세(5번)에 `review`를 더한다. 메시지 보내기 응답의 `thread`와 WebSocket의 `THREAD_UPDATED`, `CALL_UPDATED`에도 같은 형식으로 들어간다.

```json
{
  "review": {
    "rating": 5,
    "text": "설명이 쉬워요. 무릎 방향이 바로 잡혔어요.",
    "createdAt": "2026-12-23T06:00:00Z",
    "updatedAt": "2026-12-23T06:00:00Z"
  }
}
```

- 리뷰가 없으면 `review`가 `null`이다. 글 없이 별점만 남겼으면 `review.text`가 `null`이다.
- 회원 화면은 위의 '쓸 수 있을 때' 조건에 맞고 `review`가 `null`이면 '리뷰 남기기'를 보여준다.
- **리뷰는 쓴 회원과 그 대화·통화의 트레이너만 본다.** 다른 회원에게는 보여주지 않는다.
- 트레이너의 평균 평점과 리뷰 수, 평점 필터는 이번 범위에 넣지 않는다. `GET /trainers` 응답은 그대로다.

## 실시간 알림

- 채팅 리뷰를 저장하면 `THREAD_UPDATED`를 두 사람에게 보낸다. `lastMessageAt`은 바꾸지 않으므로 목록 순서는 그대로다.
- 통화 리뷰는 이벤트를 보내지 않는다. `CALL_UPDATED`는 생성·연결·종료에만 쓴다. 트레이너는 `GET /calls`를 다시 불러올 때 본다.

## 테이블

**reviews**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| thread_id | bigint NULL UNIQUE, FK → feedback_threads.id | 채팅 리뷰일 때만 |
| call_id | bigint NULL UNIQUE, FK → calls.id | 통화 리뷰일 때만 |
| rating | smallint NOT NULL | CHECK 1~5 |
| text | varchar(500) NULL | |
| created_at, updated_at | timestamptz NOT NULL | 고치면 `updated_at`만 바꾼다 |

`thread_id`와 `call_id` 중 **정확히 하나만** 값이 있도록 CHECK를 둔다. 회원과 트레이너는 대화·통화에서 알 수 있으므로 따로 저장하지 않는다.

## 구현 메모 (Spring Boot)

- 저장할 때 대화나 통화 행을 잠그고(`PESSIMISTIC_WRITE`) 리뷰가 있는지 확인한다. 그래야 저장을 동시에 두 번 눌러도 UNIQUE 오류가 나지 않는다.
- 목록을 조회할 때 리뷰를 항목마다 따로 읽지 않고 한 번에 읽는다.

## 완료 확인

- [ ] 답변을 받고 끝난 대화에 별점만 보내면 저장되고, `text`는 `null`임
- [ ] 다시 저장하면 새 리뷰가 생기지 않고 내용과 `updatedAt`만 바뀜
- [ ] 별점 0, 6, 4.5나 501자 글은 400
- [ ] 진행 중인 대화와 거절·취소된 대화, `FAILED` 통화는 409 `INVALID_STATE`
- [ ] 답변 없이 회원이 끝낸 대화는 409 `ANSWER_REQUIRED`
- [ ] 담당 트레이너가 저장하면 403, 다른 회원·트레이너가 저장하면 404
- [ ] 담당 트레이너가 대화 목록과 지난 통화에서 회원의 리뷰를 볼 수 있음
- [ ] 같은 리뷰를 동시에 두 번 저장해도 오류 없이 하나만 남음
- [ ] 채팅 리뷰를 저장해도 대화 목록의 순서가 바뀌지 않음
