# API 6. 트레이너 프로필

관련 요구사항: AUTH-02, AUTH-03 중 프로필 수정. [1번](01-auth-trainer.md)의 트레이너 응답에 필드를 더하고, 트레이너가 직접 고치는 API를 추가한다.

| 메서드 | 주소 | 설명 | 권한 |
|---|---|---|---|
| GET | `/trainers` | 목록. 1번에 필드와 필터 추가 | 로그인 |
| GET | `/trainers/{trainerId}` | 상세. 1번에 필드 추가 | 로그인 |
| GET | `/trainers/me` | 내 프로필 | 트레이너 |
| PUT | `/trainers/me` | 내 프로필 수정 | 트레이너 |
| PUT | `/trainers/me/photo` | 사진 변경 | 트레이너 |
| DELETE | `/trainers/me/photo` | 사진 삭제 | 트레이너 |

통화 받기를 켜고 끄는 것은 1번의 `PUT /trainers/me/availability`를 그대로 쓴다.

## 트레이너 응답

목록의 항목과 상세가 모두 이 형식이다.
```json
{
  "id": 10,
  "name": "박코치",
  "photoUrl": "https://.../trainers/10/3f2a.webp",
  "bio": "파워리프팅 지도 8년",
  "certification": "생활스포츠지도사 2급",
  "specialties": ["SQUAT", "DEADLIFT"],
  "callStatus": "AVAILABLE",
  "callPrice": 18000,
  "callMinutes": 15,
  "feedbackPrice": 12000,
  "feedbackAnswerLimit": 3
}
```

| 필드 | 새 필드 | 설명 |
|---|---|---|
| `photoUrl` | O | 없으면 `null`. 프론트가 기본 그림을 보여준다 |
| `certification` | O | 트레이너가 직접 쓴 자격. 없으면 `null`. 서비스가 확인한 문구가 아니다. 자격 확인과 승인은 [8번](08-account.md#트레이너-승인)을 따른다 |
| `callPrice` | O | 영상통화 한 번 가격(원 = 크레딧). `0`은 무료, 정하지 않았으면 `null` |
| `callMinutes` | O | 가격의 기준 시간. 지금은 모두 15이고 바꿀 수 없다. 이 시간이 지나도 통화를 끊지 않는다 |
| `feedbackPrice` | O | 피드백 채팅 요청 한 번 가격(원 = 크레딧). `0`은 무료, 정하지 않았으면 `null` |
| `feedbackAnswerLimit` | O | 요청 한 번에 받을 수 있는 최대 답변 횟수 |

지금 서버는 가격을 보여주기만 한다. 요청할 때 크레딧을 쓰는 것과 `0`을 허용하는 것은 [11번](11-credit.md)을 구현할 때 바뀐다.

## GET /trainers

1번의 `exercise`, `callStatus`, `size`, `cursor`에 더한다. 정렬은 그대로 ID 오름차순이다.

| 쿼리 | 필수 | 설명 |
|---|---|---|
| `maxCallPrice` | X | `callPrice`가 이 값 이하. 0 이상 정수이고 `0`이면 무료만 나온다. 무료(`0`)는 포함되고, 가격을 정하지 않은 트레이너(`null`)는 빠진다 |

## GET /trainers/me

응답 200: 트레이너 응답에 `available`(통화 받기를 켰는지)을 더한 형식이다.

`callStatus`가 `OFFLINE`이어도 스위치는 켜져 있을 수 있으므로, 설정 화면의 스위치는 `available`로 표시한다.

## PUT /trainers/me

모든 필드를 보낸다. 이름과 사진, 통화 받기는 여기서 바꾸지 않는다.

요청
```json
{
  "bio": "파워리프팅 지도 8년",
  "certification": "생활스포츠지도사 2급",
  "specialties": ["SQUAT", "DEADLIFT"],
  "callPrice": 18000,
  "feedbackPrice": 12000,
  "feedbackAnswerLimit": 3
}
```

| 필드 | 조건 |
|---|---|
| `bio` | 필수, 앞뒤 공백을 빼고 1~500자 |
| `certification` | 선택, 60자 이하. 빈 문자열은 `null`로 저장 |
| `specialties` | 필수, 1개 이상, 중복 없음 |
| `callPrice`, `feedbackPrice` | 선택, `0`(무료)이나 1,000~1,000,000 정수. `null`이면 미정이라 그 서비스를 요청받지 않는다 |
| `feedbackAnswerLimit` | 필수, 1~20 정수 |

응답 200: `GET /trainers/me`와 같다. 조건에 맞지 않으면 400 `INVALID_INPUT`이다.

**바꾼 답변 횟수는 새 대화부터 적용한다.** 이미 만든 대화는 요청할 때의 값을 유지한다.

## PUT /trainers/me/photo

`multipart/form-data`의 `file`로 보낸다. 응답 200은 `{ "photoUrl": "https://..." }`다.

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 파일이 없거나 JPG·PNG·WebP가 아님 |
| 413 | `FILE_TOO_LARGE` | 5MB 초과 |

- 형식은 파일 내용으로 확인하고, 위치 정보 같은 메타데이터는 지운 뒤 저장한다.
- 바꿀 때마다 새 주소를 만든다. 같은 주소를 쓰면 브라우저에 이전 사진이 남는다.
- 파일은 [공통 규칙의 파일 저장](00-common.md#파일-저장과-주소)대로 저장하고, `photoUrl`은 공개 주소 `/api/v1/media/photos/{photoKey}`다.
- 서버 전체 업로드 제한은 200MB(영상 기준)이므로 **5MB는 이 API 코드에서 확인**해 413 `FILE_TOO_LARGE`를 돌려준다.
- 화면은 '저장'을 눌렀을 때 사진을 바꿨으면 이 API를 먼저 부르고 `PUT /trainers/me`를 부른다.

`DELETE`는 사진을 지우고 204를 돌려준다. 사진이 없어도 204다.

## 테이블

**trainer_profiles**에 추가

| 컬럼 | 타입 | 설명 |
|---|---|---|
| photo_key | varchar(255) NULL | `MEDIA_DIR` 안의 위치이자 공개 주소의 무작위 키 |
| certification | varchar(60) NULL | |
| call_price | int NULL | 원 = 크레딧. `0` 무료, `null` 미정 |
| feedback_price | int NULL | 위와 같음 |
| feedback_answer_limit | int NOT NULL, 기본 3 | |

## 구현 메모 (Spring Boot)

- `SecurityConfig`에 `/trainers/me`와 `/trainers/me/**`의 트레이너 권한을 추가한다. 지금은 `PUT /trainers/me/availability`만 있다.
- `/trainers/me`가 `/trainers/{trainerId}`보다 먼저 맞는지 확인한다. Spring은 고정 주소를 먼저 고른다.

## 완료 확인

- [ ] 프로필을 저장하면 회원의 목록과 상세에 바로 반영됨
- [ ] 가격 999원, 답변 횟수 0이나 21은 400
- [ ] 답변 횟수를 바꿔도 진행 중인 대화의 `answerLimit`은 그대로임
- [ ] 가격을 `null`로 저장할 수 있고, `maxCallPrice`로 거르면 그 트레이너는 빠짐
- [ ] 회원이 `PUT /trainers/me`를 부르면 403
- [ ] 이미지가 아닌 파일의 확장자를 `.jpg`로 바꿔 올리면 400
- [ ] 5MB를 넘는 사진은 413 `FILE_TOO_LARGE`
- [ ] 사진을 바꾸면 `photoUrl`이 새 주소가 되고, 토큰 없이 `<img>`로 열림
