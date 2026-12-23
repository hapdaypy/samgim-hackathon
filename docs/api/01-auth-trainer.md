# API 1. 로그인·트레이너

관련 요구사항: AUTH-01, AUTH-02, CALL-01. 회원가입과 카카오 로그인은 [8번](08-account.md)에 있다. **8번을 구현하면 `POST /auth/login`, `GET /users/me`, `users` 테이블, 트레이너 노출 조건은 8번이 우선한다.**

| 메서드 | 주소 | 설명 | 권한 |
|---|---|---|---|
| POST | `/auth/login` | 로그인 | 공개 |
| GET | `/users/me` | 내 정보 | 로그인 |
| GET | `/trainers` | 트레이너 목록 | 로그인 |
| GET | `/trainers/{trainerId}` | 트레이너 상세 | 로그인 |
| PUT | `/trainers/me/availability` | 통화 가능 여부 변경 | 트레이너 |

## 통화 상태 `callStatus`

| 값 | 의미 |
|---|---|
| `AVAILABLE` | 통화 가능을 켰고, 접속 중이며, 통화 중이 아님 |
| `BUSY` | 통화 중이거나 지정 요청 회원의 응답을 기다리는 중 |
| `OFFLINE` | 통화 가능을 껐거나 접속 중이 아님 |

- 저장하지 않고 조회할 때 계산한다. `BUSY`를 가장 먼저 판단한다.
- 접속 여부는 WebSocket 연결로 판단한다(4번 명세에서 정의). 4번을 구현하기 전까지는 통화 가능을 켜면 접속 중으로 본다.
- 자동 매칭은 `AVAILABLE`만 대상이고, 코치 지정 요청은 상태와 관계없이 남길 수 있다.

## POST /auth/login

요청
```json
{ "email": "member1@example.com", "password": "password" }
```

응답 200
```json
{
  "accessToken": "eyJ...",
  "expiresAt": "2026-12-24T05:00:00Z",
  "user": { "id": 1, "email": "member1@example.com", "name": "김회원", "role": "MEMBER" }
}
```

| 필드 | 조건 |
|---|---|
| `email` | 필수, 이메일 형식, 255자 이하 |
| `password` | 필수, 72바이트 이하 |

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 위 조건에 맞지 않음 |
| 401 | `INVALID_CREDENTIALS` | 이메일이 없거나 비밀번호가 다름. 둘을 구분해 알려주지 않는다 |

## GET /users/me

새로고침 후 로그인 상태를 복원할 때 쓴다.

응답 200
```json
{ "id": 1, "email": "member1@example.com", "name": "김회원", "role": "MEMBER" }
```

## GET /trainers

| 쿼리 | 필수 | 설명 |
|---|---|---|
| `exercise` | X | 전문 종목으로 거르기 |
| `callStatus` | X | 통화 상태로 거르기 |
| `size`, `cursor` | X | 공통 규칙 |

ID 오름차순으로 정렬한다.

응답 200
```json
{
  "items": [
    {
      "id": 10,
      "name": "박코치",
      "bio": "파워리프팅 지도 8년",
      "specialties": ["SQUAT", "DEADLIFT"],
      "callStatus": "AVAILABLE"
    }
  ],
  "nextCursor": null
}
```

## GET /trainers/{trainerId}

응답 200: 목록의 항목 하나와 같은 형식이다. 트레이너가 아닌 사용자의 ID면 404 `NOT_FOUND`를 돌려준다.

## PUT /trainers/me/availability

요청
```json
{ "available": true }
```

응답 200
```json
{ "available": true, "callStatus": "AVAILABLE" }
```

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | `available`이 없음 |
| 403 | `FORBIDDEN` | 회원이 호출함 |

통화 중에도 바꿀 수 있고, 통화가 끝난 뒤부터 적용된다.

## 테이블

**users**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| email | varchar(255) UNIQUE | |
| password_hash | varchar(255) | 원문은 저장하지 않는다 |
| name | varchar(50) | |
| role | varchar(20) | `MEMBER`, `TRAINER` |
| created_at | timestamp | |

**trainer_profiles** (트레이너마다 1건)

| 컬럼 | 타입 | 설명 |
|---|---|---|
| user_id | bigint PK, FK → users.id | API의 `trainerId`와 같은 값 |
| bio | varchar(500) NULL | |
| is_available | boolean, 기본 false | 통화 가능을 켰는지 |

**trainer_specialties**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| user_id | bigint PK, FK → trainer_profiles.user_id | |
| exercise | varchar(20) PK | 두 컬럼을 묶어 PK |

데모 계정은 초기 데이터로 넣는다. 매칭이 다음 트레이너로 넘어가는 것을 보여주려면 회원 2명, 트레이너 3명 이상이 필요하다.

## 구현 메모 (Spring Boot)

- **로그인**: 비밀번호는 `BCryptPasswordEncoder`로 비교한다. 이메일은 앞뒤 공백을 빼고 소문자로 바꿔 저장하고 찾는다.
- **내 ID**: 요청 값으로 받지 않고 항상 토큰의 `sub`에서 꺼낸다.
- **주소 충돌**: `/trainers/me/availability`와 `/trainers/{trainerId}`는 경로가 달라 겹치지 않는다. `trainerId`가 숫자가 아니면 400이다.
- **통화 상태**: 계산은 `CallStatusResolver` 한 곳에 둔다. 지금은 `is_available`만 보고, 4·5번에서 접속 여부와 통화 여부를 더한다.
- **목록 조회**: 전문 종목은 트레이너마다 따로 조회하지 말고 한 번에 가져온다(N+1 방지).

## 완료 확인

- [ ] 올바른 계정으로 로그인하면 토큰을 받고, 틀리면 401 `INVALID_CREDENTIALS`
- [ ] 토큰 없이 `/users/me`를 부르면 401, 공통 에러 형식으로 응답
- [ ] `exercise=SQUAT`이면 스쿼트 전문 트레이너만 나옴
- [ ] `size=1`로 끝까지 넘기면 빠지거나 겹치는 트레이너가 없음
- [ ] 회원이 통화 가능 여부를 바꾸려 하면 403
- [ ] 트레이너가 통화 가능을 켜면 목록의 `callStatus`가 `AVAILABLE`로 바뀜
