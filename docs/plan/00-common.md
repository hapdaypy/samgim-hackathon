# 계획 0. 공통

명세: [00-common.md](../api/00-common.md). 모든 파트의 구현자가 먼저 읽는다.

## 1. 코드 규칙

- Java 21, Spring Boot 4.2.1. JSON은 **Jackson 3**이다: `tools.jackson.databind.*`를 쓰고, 애너테이션만 `com.fasterxml.jackson.annotation.*`다.
- 패키지는 기능별로 둔다. 다른 패키지가 쓰는 것만 `public`, 나머지는 package-private이다.
- 응답·요청은 `record`. 엔티티는 기존 `Analysis`처럼 일반 클래스이며 응답으로 내보내지 않는다. Lombok은 새로 쓰지 않는다.
- 생성자 주입만 쓴다. 파일 끝에 줄바꿈, 들여쓰기 4칸, 한 줄 120자 이하. import 순서는 `java`, 나머지, `static`.
- 주석은 이유가 코드에 드러나지 않을 때만 한국어로 쓴다.
- 현재 시각은 `Instant.now().truncatedTo(ChronoUnit.MICROS)`. DB(마이크로초)와 응답이 같아진다.
- 토큰에서 얻는 값: ID는 `Long.parseLong(jwt.getSubject())`, 역할은 `Role.valueOf(jwt.getClaimAsString("role"))`.
- 조회용 여러 테이블 join은 `JdbcClient`로 한 번에 읽는다. 같은 트랜잭션에서 JPA로 바꾼 뒤 `JdbcClient`로 읽을 때는 먼저 `flush()`한다. 목록에서 항목마다 쿼리하지 않는다.

### 패키지

| 패키지 | 내용 | 파트 |
|---|---|---|
| `common` | 오류, 보안, 커서, 입력 검사 도구 | 있음, A·B에서 추가 |
| `auth`, `user` | 로그인, 사용자 | 있음 |
| `trainer` | 트레이너, 프로필, 통화 상태 계산 | 있음, A·C에서 추가 |
| `analysis` | 불균형 분석 | 있음, B에서 추가 |
| `media` | 파일 저장, 주소, 사진 처리 | A |
| `chat` | 영상 업로드, 대화, 메시지 | B |
| `realtime` | WebSocket 연결, 인증, 전송, 접속 여부 | C |
| `call` | 통화 요청, 배정, 통화 | C, D |
| `inbox` | 트레이너 요청함 | C |

의존 방향: `inbox`·`call`·`chat` → `trainer`·`analysis`·`user`·`media`·`realtime` → `common`. 거꾸로 필요하면 아래쪽 패키지에 인터페이스를 두고 위쪽이 구현한다(`AnalysisShareChecker`, `TrainerBusySource`).

## 2. 입력 검사

- 정수·문자열은 엄격하게 받는다. JSON의 `"71"`, `71.0`, `true`를 정수로 바꾸지 않고, 숫자를 문자열로 바꾸지 않는다.
- 글자 수는 `codePointCount`로 센다. PostgreSQL `varchar(n)`과 기준이 같다.
- 문자열에 NUL(`\u0000`)이 있으면 400이다. PostgreSQL이 저장하지 못해 500이 되는 것을 막는다.
- 잘못된 입력은 `fieldErrors`에 필드 이름과 한국어 문장을 넣는다. JSON 문법·타입 오류는 지금처럼 `[]`다.
- 필수·길이처럼 본문만으로 알 수 있는 검사는 DB를 조회하기 전에 한다.

### `common`에 추가할 도구

| 클래스 | 내용 | 파트 |
|---|---|---|
| `InvalidInput` | `public static ApiException field(String field, String message)`. 400 `INVALID_INPUT`, "입력값을 확인해 주세요.", `fieldErrors` 1개. `AnalysisInput.invalid`가 이것을 부르게 한다 | A |
| `NotFound` | `public static ApiException create()`. 404 `NOT_FOUND`, "요청한 대상을 찾을 수 없습니다." 기존의 같은 private 메서드도 이것을 쓰게 바꾼다 | A |
| `StrictLong`, `StrictInteger`, `StrictString` | `ValueDeserializer`. `VALUE_NUMBER_INT`, `VALUE_STRING`이 아니면 `reportInputMismatch`. 정수 범위를 넘어도 400. `AnalysisRequest`의 `StrictInteger`를 옮겨 함께 쓴다 | A |
| `Texts` | `static boolean hasNul(String)`, `static int length(String)`(코드 포인트 수) | A |
| `TimeIdCursor` | `record (Instant time, long id)`, `encode()`, `static decode(String)`. `AnalysisQuery.Position`을 동작 그대로 옮긴 것이고 `AnalysisQuery`도 이것을 쓴다 | B |
| `IdCursor` | `static String encode(long)`, `static long decode(String)`. `TrainerService.decodeId`를 옮긴 것이고 `TrainerService`도 이것을 쓴다 | B |

## 3. 오류 처리 (`ApiExceptionHandler`에 추가, 파트 A)

| 예외 | 응답 |
|---|---|
| `MaxUploadSizeExceededException` | 413 `FILE_TOO_LARGE`, "파일 용량이 제한을 넘었습니다." |
| `MissingServletRequestPartException` | 400, `fieldErrors`에 파트 이름과 "필수 항목입니다." |
| 그 밖의 `MultipartException` | 400, `fieldErrors: []` |

`MaxUploadSizeExceededException`은 `MultipartException`의 자식이다. 핸들러를 따로 두면 Spring이 더 구체적인 쪽을 고른다.

## 4. 설정 (`application.yml`, 파트 A)

```yaml
server:
  tomcat:
    max-swallow-size: 300MB   # 초과 업로드에도 연결을 끊지 않고 413을 돌려준다
spring:
  servlet:
    multipart:
      max-file-size: 200MB
      max-request-size: 201MB
app:
  public-base-url: ${PUBLIC_BASE_URL:http://localhost:8080}
  media:
    dir: ${MEDIA_DIR}
    url-secret: ${MEDIA_URL_SECRET}
```

- `MEDIA_DIR`, `MEDIA_URL_SECRET`에는 기본값을 두지 않는다. 비밀키는 UTF-8 32바이트 이상이 아니면 `JWT_SECRET`처럼 시작할 때 실패한다.
- 테스트는 `src/test/resources/config/application.yml`에 두 값을 넣는다. 이 위치는 `src/main/resources/application.yml`을 대체하지 않고 덧씌운다. 기존 테스트를 고치지 않아도 된다.
- 새 환경 변수를 더할 때마다 `.env.example`과 `backend/README.md`의 표를 함께 고친다.

## 5. DB

| 파일 | 내용 | 파트 |
|---|---|---|
| `V4__trainer_profile_fields.sql` | 프로필 칸 추가 | A |
| `V5__feedback_chat.sql` | `videos`, `feedback_threads`, `feedback_messages` | B |
| `V6__calls.sql` | `call_requests`, `call_assignments`, `calls` | C |

이미 있는 V1~V3은 고치지 않는다.

**잠금 순서.** 교착 상태를 막기 위해 항상 이 순서로 잡는다.
- 채팅: `users`(보내는 사람) → `feedback_threads` → `videos`
- 통화: advisory lock(`CallLock`) → `call_requests` 등
- 프로필: `trainer_profiles` 한 행만
- 채팅과 통화를 한 트랜잭션에서 함께 잠그지 않는다.

JPA는 잠그기 전에 읽은 엔티티를 다시 읽지 않는다. **잠금 조회를 그 엔티티의 첫 조회로** 한다.

## 6. 테스트

- 새 통합 테스트는 `src/test/java/com/samgim/support/ApiTestSupport.java`(추상 클래스, 파트 A에서 만듦)를 상속한다: `@SpringBootTest`, `@AutoConfigureMockMvc`, 클래스들이 함께 쓰는 정적 `PostgreSQLContainer`, `perform`, `as(email, request)`(토큰 붙이기), `body`, `userId`, `assertError`, `json`.
- 시간이 걸리는 규칙은 `Thread.sleep`으로 기다리지 않는다. DB의 시각을 과거로 바꾸고 Awaitility로 결과를 기다린다.
- 테스트는 자신이 만든 데이터를 `@BeforeEach`에서 지운다. 실행 순서에 의존하지 않는다.
- 동시성은 `CountDownLatch`로 같이 출발시킨 두 스레드로 확인한다.

## 체크리스트

이미 구현된 것
- [x] 에러 형식, 401·403 JSON, 405, 404, JSON·타입 오류 400
- [x] JWT HS256·24시간, STATELESS, CSRF 끔, CORS 한 주소
- [x] 커서 Base64, `size` 1~50, 잘못된 커서 400
- [x] Flyway + `ddl-auto: validate`

파트 A에서 추가
- [x] 업로드 초과 413 `FILE_TOO_LARGE`, 파일 파트 누락 400, multipart가 아닌 요청 400
- [x] `MEDIA_DIR` 저장, `PUBLIC_BASE_URL` 기준 절대 주소, 비밀키 길이 검사
- [x] 사진: 토큰 없이 열림, 무작위 키, 저장 위치 노출 없음
- [x] 영상(파트 B): 서명 1시간, 만료·위조 404, `Range` 206
- [x] `.env.example`, `backend/README.md` 갱신
