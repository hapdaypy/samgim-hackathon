# Samgim 백엔드

Java 21과 Docker가 필요합니다. 명령은 `backend/`에서 실행합니다.

| 환경 변수 | 값 |
| --- | --- |
| `DB_URL` | PostgreSQL JDBC URL |
| `DB_USERNAME` | DB 사용자명 |
| `DB_PASSWORD` | DB 비밀번호 |
| `JWT_SECRET` | UTF-8 기준 32바이트 이상의 HS256 비밀키 |
| `BAN_HASH_SECRET` | UTF-8 기준 32바이트 이상. 재가입 차단의 해시용 비밀키. 기본값 없음. 바꾸면 기존 차단이 풀림 |
| `AUTH_CODE_SECRET` | UTF-8 기준 32바이트 이상. 인증번호 해시용 비밀키. 기본값 없음 |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM` | 인증번호를 보내는 SMTP(STARTTLS 필수, 기본 587). `MAIL_HOST`를 비우면 보내지 않음 |
| `KAKAO_REST_API_KEY`, `KAKAO_CLIENT_SECRET` | 카카오 앱 키. REST 키를 비우면 카카오 로그인은 503 |
| `KAKAO_ADMIN_KEY` | 탈퇴한 계정의 카카오 연결 끊기에 씀 |
| `KAKAO_REDIRECT_URIS` | 허용할 카카오 `redirectUri`. 쉼표로 구분 |
| `TERMS_VERSION`, `PRIVACY_VERSION` | 현재 약관 버전. 생략하면 `1.0` |
| `FORWARD_HEADERS_STRATEGY` | 믿을 수 있는 프록시 뒤에서만 `native`. 생략하면 접속한 주소로 횟수를 셈 |
| `CORS_ALLOWED_ORIGIN` | 허용할 프론트 주소. 쉼표로 구분 (예: `http://localhost:5173`). Android 앱을 쓰려면 `https://localhost`를 더함 |
| `PUBLIC_BASE_URL` | 파일 주소 앞에 붙일 서버 주소. 생략하면 `http://localhost:8080`. 빈 값이면 상대 주소라 Android 앱에서 사진과 영상이 열리지 않음 |
| `MEDIA_DIR` | 업로드한 파일을 저장할 폴더. 기본값 없음 |
| `MEDIA_URL_SECRET` | UTF-8 기준 32바이트 이상의 영상 주소 서명 비밀키. 기본값 없음 |
| `TURN_URLS` | 쉼표로 구분한 `stun:`·`turn:`·`turns:` 주소. 비우면 `STUN_URL`만 돌려줌 |
| `TURN_SECRET` | coturn의 `static-auth-secret`과 같은 값. `turn:`·`turns:` 주소가 있으면 필수 |
| `STUN_URL` | `TURN_URLS`가 비었을 때 쓰는 STUN 주소. 생략하면 `stun:stun.l.google.com:19302` |
| `CREDIT_TEST_CHARGE_ENABLED` | `true`면 돈을 받지 않고 크레딧을 주는 시험 충전을 켬. 기본값 `false`, 시연 서버에서만 켭니다 |
| `OPENAI_API_KEY` | AI 피드백에 쓰는 OpenAI API 키. 이 키가 있으면 Claude 대신 OpenAI를 씀 |
| `OPENAI_MODEL` | OpenAI 모델. 생략하면 `gpt-6.3-astra` |
| `ANTHROPIC_API_KEY` | AI 피드백에 쓰는 Claude API 키. 두 키를 모두 비우면 LLM을 부르지 않고 기본 문장을 씀 |
| `FEEDBACK_MODEL` | Claude 모델. 생략하면 `claude-opus-5-6` |

`.env.example`을 `.env`로 복사하고 값을 설정합니다. 로컬 PostgreSQL을 실행한 뒤 애플리케이션을 시작합니다.

```bash
set -a; source .env; set +a
docker run --rm -d --name samgim-postgres -p 127.0.0.1:5432:5432 -e POSTGRES_DB=samgim -e POSTGRES_USER="$DB_USERNAME" -e POSTGRES_PASSWORD="$DB_PASSWORD" postgres:16-alpine
./gradlew bootRun
```

API 기본 경로는 `/api/v1`입니다.

화면까지 함께 실행하려면 `.env`의 `CORS_ALLOWED_ORIGIN`을 `http://localhost:5173`으로 두고, 다른 터미널의 `frontend/`에서 `cp .env.example .env.local && pnpm install && pnpm dev`를 실행합니다. 화면 설정은 [화면 README](../frontend/README.md)에 있습니다. 테스트는 Docker로 별도 PostgreSQL을 실행합니다.

```bash
./gradlew test
```

## 로그인과 세션

`/api/v1/auth/login`(`email`, `password`, `role`)은 1시간짜리 접근 토큰과 90일짜리 갱신 토큰을 돌려줍니다.
`/auth/refresh`, `/auth/logout`으로 갱신하고 끝냅니다. 요청마다 세션, 역할, 정지 여부를 확인합니다.
관리자는 접근 토큰 15분, 세션 8시간입니다. 명세는 [docs/api/08-account.md](../docs/api/08-account.md)입니다.

## 관리자 계정

관리자는 가입 API가 없습니다. 운영자가 서버에서 서버 jar를 웹 서버 없이 실행해 만듭니다. `DB_URL`,
`DB_USERNAME`, `DB_PASSWORD`만 있으면 됩니다(아직 적용하지 않은 마이그레이션은 이때 적용됩니다).

```bash
./gradlew bootJar
set -a; source .env; set +a
java -jar build/libs/samgim-backend.jar admin-bootstrap       # 첫 관리자. 이미 있으면 실패
java -jar build/libs/samgim-backend.jar admin-add             # 관리자 추가
java -jar build/libs/samgim-backend.jar admin-reset-password  # 비밀번호 교체, 모든 세션 삭제
```

이메일·이름·비밀번호(두 번)는 실행한 뒤 입력합니다. 비밀번호는 화면에 보이지 않으며 16자 이상, UTF-8 72바이트
이하입니다. 인자로는 받지 않고, 터미널이 아니면(파이프 등) 실행을 거부합니다. 컨테이너 안에서는
`docker exec -it`로 실행합니다.

관리자 로그인은 `POST /api/v1/admin/auth/login`입니다. API는
[docs/api/09-admin.md](../docs/api/09-admin.md), [12-admin-extra.md](../docs/api/12-admin-extra.md)입니다.
서버는 1분마다 기한이 지난 정지를 풀고(`app.admin.release-interval`), 하루마다 90일이 지난 감사 로그·탈퇴자
신고와 끝난 재가입 차단을 지웁니다(`app.admin.purge-interval`).

## 가입, 카카오, 뒤처리

가입·인증번호·카카오·비밀번호 재설정도 [docs/api/08-account.md](../docs/api/08-account.md)를 따릅니다.
로그인 실패와 IP별 횟수는 서버 메모리에서 세므로 서버를 여러 대로 늘리면 공용 저장소로 옮겨야 합니다.
`cleanup_jobs`의 카카오 연결 끊기와 파일 삭제는 10초마다(`app.cleanup.job-interval`), 만료된 세션과 인증 기록
삭제는 하루에 한 번 실행합니다. `FORM_DELETE`는 담당자가 처리합니다.

## 탈퇴

`POST /api/v1/users/me/withdraw`는 관련 데이터를 모두 지우며 되돌릴 수 없습니다. 파일과 카카오 연결은 커밋한 뒤
`cleanup_jobs`가 처리합니다. `users`나 지우는 테이블을 참조하는 테이블을 새로 만들면 `AccountEraser`에 삭제를
더해야 합니다(외래 키에 CASCADE가 없습니다).

## 불균형 분석 설정

| 설정 (`application.yml`) | 기본값 |
| --- | --- |
| `app.analysis.degree.slight` / `app.analysis.degree.notable` | 5° / 10° |
| `app.analysis.percent.slight` / `app.analysis.percent.notable` | 10% / 20% |
| `app.analysis.feedback-timeout` | `15s` |
| `app.analysis.feedback.degree-change` / `percent-change` | 3° / 6% (반복 변화, 지난 기록 비교) |
| `app.analysis.feedback.depth-gap` | 10 |
| `app.analysis.feedback.compare-max-age` | `90d` |
| `app.analysis.feedback.daily-limit` | 회원마다 24시간에 20번 |
| `app.analysis.feedback.start-tilt-notice` | 5° |
| `app.analysis.feedback.banned-words` | LLM 답변에 있으면 버리는 말 |

피드백 명세는 [docs/api/10-ai-feedback.md](../docs/api/10-ai-feedback.md)입니다. `OPENAI_API_KEY`가 있으면 OpenAI API를,
없고 `ANTHROPIC_API_KEY`가 있으면 Claude API를 부르고, 둘 다 없으면 `feedback.source`가 항상 `TEMPLATE`입니다. 지시문(`FeedbackGenerator.INSTRUCTIONS`)을 고치면
`PROMPT_VERSION`을 올립니다. 테스트는 `src/test/resources/config/application.yml`에서 키를 비워 실제 API를 부르지 않습니다.

## 파일 업로드

트레이너 사진은 `MEDIA_DIR/photos`에 저장하고 `/api/v1/media/photos/{photoKey}`에서 토큰 없이 내려줍니다.
사진은 JPG·PNG·WebP, 5MB 이하이며 위치 정보 같은 메타데이터는 지우고 저장합니다.
업로드 전체 제한은 파일 200MB, 요청 201MB입니다.

채팅 영상은 `MEDIA_DIR/videos`에 저장합니다. 회원만 올릴 수 있고 mp4·mov·webm(파일 내용으로 판별), 30초 이하입니다.
영상 길이는 프론트가 보낸 `durationMs`를 그대로 믿습니다. 재생 주소 `/api/v1/media/videos/{videoId}`는 토큰 대신
`MEDIA_URL_SECRET`으로 서명하며 1시간 동안 유효하고 `Range` 요청을 지원합니다.

| 설정 (`application.yml`) | 기본값 | 의미 |
| --- | --- | --- |
| `app.media.cleanup-interval` | `1h` | 안 쓰는 영상을 정리하는 간격 |
| `app.media.unused-retention` | `24h` | 메시지에 첨부하지 않은 영상을 보관하는 시간 |

## 영상 피드백 채팅

`/api/v1/feedback-threads`에서 대화를 요청하고 메시지를 주고받습니다. 명세는
[docs/api/03-feedback-chat.md](../docs/api/03-feedback-chat.md)입니다. 새 메시지와 대화의 변화는 아래 WebSocket으로
`MESSAGE_CREATED`, `THREAD_UPDATED`를 보냅니다. 끊긴 동안의 이벤트는 다시 보내지 않으므로 다시 연결하면 목록을 조회합니다.

## 통화 요청과 요청함

`/api/v1/call-requests`, `/api/v1/call-assignments`, `/api/v1/trainers/me/requests`를 제공합니다. 명세는
[docs/api/04-call-request.md](../docs/api/04-call-request.md)입니다.

| 설정 (`application.yml`) | 기본값 | 의미 |
| --- | --- | --- |
| `app.call.assignment-timeout` | `30s` | 자동 매칭에서 트레이너 한 명을 기다리는 시간 |
| `app.call.auto-timeout` | `3m` | 자동 매칭 전체 시간 |
| `app.call.ready-timeout` | `5m` | '지금 가능' 뒤 회원이 응할 수 있는 시간 |
| `app.call.direct-lifetime` | `7d` | 코치 지정 요청의 유효 기간 |
| `app.call.sweep-interval` | `1s` | 시간 초과를 확인하는 간격 |

## 크레딧

`/api/v1/credits`(회원)와 `/api/v1/trainers/me/earnings`(트레이너)를 제공합니다. 명세는
[docs/api/11-credit.md](../docs/api/11-credit.md)입니다. 피드백 채팅과 통화 요청의 본문에는 `credits`가,
통화 요청에는 `clientRequestId`도 필요하므로 화면과 함께 배포합니다. 잔액과 적립이 바뀌면 `CREDIT_UPDATED`,
`EARNINGS_UPDATED`를 보냅니다. 수락하지 않은 피드백 요청은 7일 뒤 `EXPIRED`가 됩니다.

대화·요청·통화의 상태를 바꾸는 코드는 `CallLock` → 사용자(ID 순) → 대화·요청 → 지갑 순서로 잠그고,
상태를 바꾼 뒤 `CreditLedger`의 `syncThread` 또는 `syncCall`을 불러 확정·환불합니다.

## WebSocket

`/api/v1/ws`에 연결한 뒤 5초 안에 `{"type":"AUTH","data":{"accessToken":"..."}}`를 보냅니다. 브라우저에서는
`CORS_ALLOWED_ORIGIN`에서만 연결할 수 있습니다. 접속 여부는 서버 메모리에 두며, 트레이너는 통화 받기를 켜고
접속해 있어야 `AVAILABLE`입니다. 명세는 [docs/api/04-call-request.md](../docs/api/04-call-request.md)입니다.

| 설정 (`application.yml`) | 기본값 |
| --- | --- |
| `app.realtime.auth-timeout` | `5s` |
| `app.realtime.ping-interval` | `30s` |
| `app.realtime.pong-timeout` | `60s` |

## 영상통화

`/api/v1/calls`에서 통화를 조회·종료하고 STUN·TURN 정보를 받습니다. 연결 신호와 통화 중 채팅은 WebSocket으로
전달하며 저장하지 않습니다. 명세는 [docs/api/05-call.md](../docs/api/05-call.md)입니다.

| 설정 (`application.yml`) | 기본값 | 의미 |
| --- | --- | --- |
| `app.call.connect-timeout` | `30s` | 이 시간 안에 두 사람이 연결하지 못하면 `FAILED` |
| `app.call.peer-left-timeout` | `30s` | 통화 중 한쪽 WebSocket이 이 시간 넘게 끊기면 종료 |

## 데모 계정

| 이메일 | 역할 | 비밀번호 |
| --- | --- | --- |
| member1@example.com | MEMBER | `password` |
| member2@example.com | MEMBER | `password` |
| trainer1@example.com | TRAINER | `password` |
| trainer2@example.com | TRAINER | `password` |
| trainer3@example.com | TRAINER | `password` |
