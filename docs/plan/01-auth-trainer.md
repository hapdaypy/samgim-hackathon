# 계획 1. 로그인·트레이너

명세: [01-auth-trainer.md](../api/01-auth-trainer.md). **이미 구현됐다.** 기존 코드를 다시 쓰지 않고 아래만 확인·추가한다.

## 구현 위치

| API | 코드 |
|---|---|
| `POST /auth/login` | `auth/AuthController`, `AuthService`, `LoginRequest` |
| `GET /users/me` | `user/UserController` |
| `GET /trainers`, `GET /trainers/{id}` | `trainer/TrainerController`, `TrainerService`, `TrainerRepository` |
| `PUT /trainers/me/availability` | 위와 같음 |
| 통화 상태 | `trainer/CallStatusResolver` |

## 다른 파트에서 바뀌는 것

| 바뀌는 것 | 파트 | 계획 |
|---|---|---|
| 트레이너 응답에 필드 추가, `maxCallPrice` | A | [6번](06-trainer-profile.md) |
| `AVAILABLE`은 WebSocket에 접속한 트레이너만, `BUSY` 추가 | C | [4번 5절](04-call-request.md#5-통화-상태-계산) |
| 통화 가능 여부를 바꾸면 `TRAINER_STATUS_CHANGED` 전송 | C | [4번 6절](04-call-request.md#6-이벤트) |

파트 C부터는 스위치를 켜도 접속 중이 아니면 `OFFLINE`이다. `StageOneIntegrationTest`에서 접속을 전제로 한 테스트는 검증을 지우지 말고 **접속 상태를 만들어** 통과시킨다.

## 체크리스트

- [x] 올바른 계정은 토큰, 틀리면 401 `INVALID_CREDENTIALS`(이메일 없음과 구분 불가)
- [x] 토큰 없이 `/users/me`는 401 공통 형식
- [x] `exercise=SQUAT`이면 스쿼트 전문만
- [x] `size=1`로 끝까지 넘겨도 빠짐·겹침 없음
- [x] 회원이 통화 가능 여부를 바꾸면 403
- [x] 통화 가능을 켜면 목록의 `callStatus`가 바뀜 (파트 C 이후: 접속 중일 때)
- [x] 트레이너가 아닌 ID는 404, 숫자가 아니면 400
