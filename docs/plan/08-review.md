# 계획 8. 별점과 리뷰

명세: [07-review.md](../api/07-review.md). 화면은 이미 있으므로 서버만 만든다. 프론트 코드는 바꾸지 않는다.

## 코드

| 파일 | 내용 |
|---|---|
| `V7__reviews.sql` | `reviews` 테이블. `num_nonnulls(thread_id, call_id) = 1` |
| `review/Review` | 응답의 `review`. 조회 SQL에 넣을 컬럼(`COLUMNS`)과 행을 읽는 `from` |
| `review/ReviewRequest` | 입력 검사. 앞뒤 공백을 빼고, 빈 글은 `null` |
| `review/ReviewWriter` | `INSERT … ON CONFLICT DO UPDATE`. 고칠 때 `created_at`은 그대로 |
| `chat/ThreadService.review`, `call/CallService.review` | 행 잠금, 권한·상태 검사, 저장 |

- `ThreadReader`와 `CallReader`가 `reviews`를 `LEFT JOIN`한다. 그래서 목록, 상세, 메시지 전송 응답, WebSocket 이벤트에 모두 `review`가 들어간다.
- 검사 순서: 입력 400 → 없거나 참여자가 아니면 404 → 트레이너면 403 → 상태 409.
- 통화 상태를 바꾸지 않으므로 `CallLock`은 쓰지 않고 통화 행만 잠근다.

## 확인 (`ReviewIntegrationTest`)

- [x] 별점만 저장하면 `text`가 `null`, 다시 저장하면 내용과 `updatedAt`만 바뀜
- [x] 두 사람의 목록과 상세에 같은 리뷰가 나옴
- [x] 별점 0, 6, 4.5와 501자는 400
- [x] 끝나지 않았거나 거절·취소된 대화, `ENDED`가 아닌 통화는 409 `INVALID_STATE`
- [x] 답변 없이 끝난 대화는 409 `ANSWER_REQUIRED`
- [x] 담당 트레이너는 403, 다른 회원·트레이너는 404
- [x] 동시에 여러 번 저장해도 리뷰는 하나
- [x] 채팅 리뷰는 두 사람에게 `THREAD_UPDATED`를 보내고 목록 순서를 바꾸지 않음. 통화 리뷰는 이벤트 없음
- [x] 실제 서버와 브라우저 두 개로 회원 작성·수정, 트레이너 확인
