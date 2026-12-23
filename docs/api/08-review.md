# API 8. 평점·후기

끝난 피드백 채팅과 영상통화에 회원이 별점과 후기를 남긴다. 관련 요구사항은 없다. `requirements.md`에는 리뷰·평점이 제외 범위로 적혀 있어 [팀 확인](README.md#팀에서-정할-것)이 필요하다.

| 메서드 | 주소 | 설명 | 권한 |
|---|---|---|---|
| PUT | `/feedback-threads/{threadId}/review` | 피드백 후기 남기기·고치기 | 요청한 회원 |
| PUT | `/calls/{callId}/review` | 통화 후기 남기기·고치기 | 통화한 회원 |
| GET | `/trainers/{trainerId}/reviews` | 트레이너가 받은 후기 | 로그인 |

대화나 통화 하나에 후기는 하나다. 같은 주소로 다시 보내면 고친다. 삭제는 만들지 않는다.

## 후기 남기기

두 `PUT`의 요청 형식은 같다.
```json
{ "rating": 5, "text": "설명이 쉬워요. 어깨가 안정됐어요." }
```

| 필드 | 피드백 채팅 | 영상통화 |
|---|---|---|
| `rating` | 필수, 1~5 정수 | 같음 |
| `text` | 선택, 500자 이하. 빈 문자열은 `null`로 저장 | 필수, 앞뒤 공백을 빼고 1~500자 |

응답은 새로 만들면 201, 고치면 200이다.
```json
{
  "id": 901,
  "kind": "FEEDBACK",
  "rating": 5,
  "text": "설명이 쉬워요. 어깨가 안정됐어요.",
  "createdAt": "2026-12-23T06:00:00Z",
  "updatedAt": "2026-12-23T06:00:00Z"
}
```

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 필드 조건 위반 |
| 404 | `NOT_FOUND` | 없거나 내 대화·통화가 아님 |
| 409 | `REVIEW_NOT_ALLOWED` | 아직 끝나지 않았거나, 거절·취소된 대화 또는 연결되지 못한 통화 |

피드백은 `CLOSED`, 통화는 `ENDED`일 때만 남길 수 있다. 화면의 '설명이 쉬워요' 같은 문구 버튼은 `text`에 글로 들어가며 따로 저장하지 않는다.

## 평점 반영

- 새 후기: `review_count`에 1, `rating_sum`에 별점을 더한다.
- 고친 후기: `review_count`는 그대로 두고 `rating_sum`에 새 별점과 이전 별점의 차이만 더한다.
- 피드백과 통화 후기를 똑같이 계산한다. 후기 저장과 한 트랜잭션으로 처리한다.

## GET /trainers/{trainerId}/reviews

`size`, `cursor`는 공통 규칙이고 `createdAt` 내림차순, 같으면 `id` 내림차순이다. 낮은 별점도 거르지 않는다.

응답 200
```json
{
  "items": [
    {
      "id": 901,
      "kind": "FEEDBACK",
      "rating": 5,
      "text": "설명이 쉬워요. 어깨가 안정됐어요.",
      "memberName": "김회원",
      "createdAt": "2026-12-23T06:00:00Z"
    }
  ],
  "nextCursor": null
}
```

- `kind`: `FEEDBACK` 피드백 채팅, `CALL` 영상통화
- `memberName`: 후기를 받은 트레이너 본인에게만 보인다. 다른 사람이 조회하면 `null`이다.
- 전체 평점과 후기 수는 트레이너 응답의 `rating`, `reviewCount`를 쓴다([6번](06-trainer-profile.md)).
- 트레이너가 아닌 사용자의 ID면 404다.

## 테이블

**reviews**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| member_id, trainer_id | bigint FK → users.id | (trainer_id, created_at desc, id desc) 인덱스 |
| thread_id | bigint NULL UNIQUE, FK → feedback_threads.id | |
| call_id | bigint NULL UNIQUE, FK → calls.id | |
| rating | smallint | CHECK 1~5 |
| text | varchar(500) NULL | |
| created_at, updated_at | timestamptz | |

`thread_id`와 `call_id` 중 정확히 하나만 채워지도록 CHECK를 둔다. `kind`는 어느 쪽이 채워졌는지로 정한다.

## 완료 확인

- [ ] 진행 중이거나 거절·취소된 대화에 후기를 남기면 409
- [ ] 후기를 고치면 후기 수는 그대로고 평점만 바뀜
- [ ] 피드백 후기는 별점만으로 저장되고, 통화 후기는 글이 없으면 400
- [ ] 2점 후기도 트레이너의 `latestReview`에 나옴
- [ ] 다른 회원이 조회하면 `memberName`이 `null`
- [ ] 동시에 두 회원이 후기를 남겨도 후기 수와 평점이 맞음
