# API 공통 규칙

모든 API 명세에 적용한다. 기능별 문서에는 여기와 다른 점만 적는다.

## 기본

| 항목 | 규칙 |
|---|---|
| 기본 주소 | `/api/v1` |
| 형식 | JSON, UTF-8. 필드 이름은 `camelCase` |
| 시각 | ISO 8601 UTC. 예: `2026-12-23T05:00:00Z` |
| ID | 정수 |
| 고정값(enum) | 대문자와 밑줄. 예: `BENCH_PRESS` |
| 값이 없을 때 | 필드를 빼지 않고 `null`, 목록은 `[]` |

## 인증

- 로그인으로 받은 토큰을 `Authorization: Bearer {accessToken}` 헤더로 보낸다.
- 접근 토큰은 JWT이고 1시간 유효하다. 만료되면 갱신 토큰으로 새로 받는다. 로그인 유지와 로그아웃은 [8번](08-account.md#로그인-유지)을 따른다. (지금 서버는 24시간짜리 토큰 하나만 쓴다. 8번을 구현할 때 바꾼다)
- 문서의 **권한** 표기: `공개`(토큰 불필요), `로그인`(회원·트레이너 모두), `회원`, `트레이너`

## 성공 응답

데이터를 감싸지 않고 그대로 돌려준다.

| 상황 | 상태 코드 |
|---|---|
| 조회·수정 | 200 |
| 생성 | 201 |
| 돌려줄 내용 없음 | 204 |

## 에러 응답

```json
{
  "code": "INVALID_INPUT",
  "message": "입력값을 확인해 주세요.",
  "fieldErrors": [{ "field": "email", "message": "이메일 형식이 아닙니다." }]
}
```

- 프론트는 `message`가 아니라 `code`로 분기한다.
- `fieldErrors`는 입력값 오류가 아니면 `[]`이다.

| 상태 | 공통 code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 필수값 누락, 형식 오류 |
| 401 | `UNAUTHORIZED` | 토큰이 없거나 잘못됐거나 만료됨 |
| 403 | `FORBIDDEN` | 역할이 다르거나 내 데이터가 아님 |
| 404 | `NOT_FOUND` | 대상이 없음 |
| 409 | 기능별 정의 | 현재 상태에서 할 수 없음 |
| 405 | `METHOD_NOT_ALLOWED` | 주소는 맞지만 메서드가 다름 |
| 413 | `FILE_TOO_LARGE` | 업로드한 파일이 기능별 용량 제한을 넘음 |
| 429 | `TOO_MANY_REQUESTS` | 횟수 제한을 넘음([8번](08-account.md)) |
| 500 | `INTERNAL_ERROR` | 서버 오류. 내부 오류 내용은 응답에 넣지 않는다 |

## 목록 조회

요청: `?size=20&cursor={nextCursor}`. `size`는 기본 20, 최대 50이다. 첫 요청에는 `cursor`를 보내지 않는다.

```json
{ "items": [], "nextCursor": null }
```

`nextCursor`가 `null`이면 마지막이다. 프론트는 값을 해석하지 않고 그대로 다시 보낸다.

## 공통 고정값

| 이름 | 값 |
|---|---|
| `role` | `MEMBER` 회원, `TRAINER` 트레이너 |
| `exercise` | `SQUAT` 스쿼트, `DEADLIFT` 데드리프트, `BENCH_PRESS` 벤치프레스 |

## 파일 저장과 주소

채팅 영상([3번](03-feedback-chat.md))과 트레이너 사진([6번](06-trainer-profile.md))은 **서버의 로컬 디스크**에 저장한다. 저장 폴더는 환경 변수 `MEDIA_DIR`로 받는다. 여러 서버로 늘릴 때 S3 같은 저장소로 바꾼다.

`<video>`와 `<img>` 태그는 토큰 헤더를 보낼 수 없으므로, 파일은 토큰 없이 받는 주소로 내려준다.

| 종류 | 주소 | 접근 제어 |
|---|---|---|
| 채팅 영상 | `/api/v1/media/videos/{videoId}?expires={유닉스 초}&sig={서명}` | 서명된 주소. 1시간 유효. 서명은 `HMAC-SHA256(videoId + ":" + expires)`이고 비밀키는 환경 변수 `MEDIA_URL_SECRET`로 받는다. 만료되거나 서명이 틀리면 404 |
| 트레이너 사진 | `/api/v1/media/photos/{photoKey}` | 공개. `photoKey`는 추측할 수 없는 무작위 값이고 바꿀 때마다 새로 만든다 |

- 두 주소는 인증 필터를 통과시키고 위 규칙으로만 검사한다.
- 영상 주소는 `Range` 요청을 지원해 영상을 앞뒤로 옮길 수 있게 한다.
- 응답에는 저장 위치(`storage_key`, `photo_key`)를 넣지 않고 위 주소만 넣는다.

## 구현 기준 (Spring Boot)

| 항목 | 선택 |
|---|---|
| 버전 | Spring Boot 4.2.1, Java 21, Gradle |
| DB | PostgreSQL (제안) |
| 의존성 | `web`, `validation`, `security`, `oauth2-resource-server`(JWT), `data-jpa`, `flyway`, `postgresql`, `lombok`. `websocket`은 4번에서 추가 |

**패키지**: 기능별로 나눈다. 각 패키지 안에 controller, service, repository, entity, dto를 둔다.

```
common/     에러 처리, 보안 설정, 커서
auth/       로그인, 토큰 발급
user/       사용자
trainer/    트레이너 목록, 통화 가능 여부
```

**에러 처리**
- 업무 오류는 `code`와 상태 코드를 가진 예외 하나(`ApiException`)로 던지고 `@RestControllerAdvice`에서 위 형식으로 바꾼다.
- 입력값 검증 실패, JSON 파싱 실패, 잘못된 enum·타입은 모두 400 `INVALID_INPUT`으로 바꾼다.
- 업로드 용량은 `spring.servlet.multipart.max-file-size`·`max-request-size`를 가장 큰 제한(영상 200MB)에 맞추고, 이를 넘을 때 나는 `MaxUploadSizeExceededException`은 413 `FILE_TOO_LARGE`로 바꾼다. 더 작은 제한(사진 5MB)은 각 API 코드에서 확인한다.
- 401과 403은 Spring Security 필터에서 발생해 `@RestControllerAdvice`를 거치지 않는다. `AuthenticationEntryPoint`와 `AccessDeniedHandler`에서 같은 형식으로 응답한다.

**보안**
- 세션을 쓰지 않으며(`STATELESS`), 토큰을 헤더로만 받으므로 CSRF 보호는 끈다.
- JWT는 HS256으로 서명하고 `sub`에 사용자 ID, `role`에 역할, `sid`에 세션 ID(8번)를 넣는다.
- JWT 비밀키와 DB 비밀번호는 환경 변수로 받고 저장소에 올리지 않는다.
- CORS는 프론트 주소만 허용하고, 주소는 환경 변수로 받는다.

**데이터**
- 테이블은 Flyway로 만들고 `ddl-auto`는 `validate`로 둔다.
- 엔티티를 그대로 응답하지 않고 DTO로 바꾼다. 시각은 `Instant`, enum은 문자열로 저장한다.
- 커서는 마지막 항목의 정렬 기준값을 Base64로 만든 문자열이다. 잘못된 커서는 400 `INVALID_INPUT`이다.
