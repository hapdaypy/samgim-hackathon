# Samgim 백엔드

Java 21과 Docker가 필요합니다. 명령은 `backend/`에서 실행합니다.

| 환경 변수 | 값 |
| --- | --- |
| `DB_URL` | PostgreSQL JDBC URL |
| `DB_USERNAME` | DB 사용자명 |
| `DB_PASSWORD` | DB 비밀번호 |
| `JWT_SECRET` | UTF-8 기준 32바이트 이상의 HS256 비밀키 |
| `CORS_ALLOWED_ORIGIN` | 브라우저에서 허용할 프론트 주소 한 개 (예: `http://localhost:5173`) |
| `PUBLIC_BASE_URL` | 파일 주소 앞에 붙일 서버 주소. 생략하면 `http://localhost:8080` |
| `MEDIA_DIR` | 업로드한 파일을 저장할 폴더. 기본값 없음 |
| `MEDIA_URL_SECRET` | UTF-8 기준 32바이트 이상의 영상 주소 서명 비밀키. 기본값 없음 |
| `TURN_URLS` | 쉼표로 구분한 `stun:`·`turn:`·`turns:` 주소. 비우면 `STUN_URL`만 돌려줌 |
| `TURN_SECRET` | coturn의 `static-auth-secret`과 같은 값. `turn:`·`turns:` 주소가 있으면 필수 |
| `STUN_URL` | `TURN_URLS`가 비었을 때 쓰는 STUN 주소. 생략하면 `stun:stun.l.google.com:19302` |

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

## 불균형 분석 설정

| 설정 (`application.yml`) | 기본값 |
| --- | --- |
| `app.analysis.degree.slight` / `app.analysis.degree.notable` | 5° / 10° |
| `app.analysis.percent.slight` / `app.analysis.percent.notable` | 10% / 20% |
| `app.analysis.feedback-timeout` | `15s` |

LLM 제공사가 미정이므로 현재 분석 피드백은 항상 `TEMPLATE`입니다.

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
