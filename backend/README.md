# Samgim 백엔드

Java 21과 Docker가 필요합니다. 명령은 `backend/`에서 실행합니다.

| 환경 변수 | 값 |
| --- | --- |
| `DB_URL` | PostgreSQL JDBC URL |
| `DB_USERNAME` | DB 사용자명 |
| `DB_PASSWORD` | DB 비밀번호 |
| `JWT_SECRET` | UTF-8 기준 32바이트 이상의 HS256 비밀키 |
| `CORS_ALLOWED_ORIGIN` | 브라우저에서 허용할 프론트 주소 한 개 (예: `http://localhost:3000`) |

`.env.example`을 `.env`로 복사하고 값을 설정합니다. 로컬 PostgreSQL을 실행한 뒤 애플리케이션을 시작합니다.

```bash
set -a; source .env; set +a
docker run --rm -d --name samgim-postgres -p 127.0.0.1:5432:5432 -e POSTGRES_DB=samgim -e POSTGRES_USER="$DB_USERNAME" -e POSTGRES_PASSWORD="$DB_PASSWORD" postgres:16-alpine
./gradlew bootRun
```

API 기본 경로는 `/api/v1`입니다. 테스트는 Docker로 별도 PostgreSQL을 실행합니다.

```bash
./gradlew test
```

## 데모 계정

| 이메일 | 역할 | 비밀번호 |
| --- | --- | --- |
| member1@example.com | MEMBER | `password` |
| member2@example.com | MEMBER | `password` |
| trainer1@example.com | TRAINER | `password` |
| trainer2@example.com | TRAINER | `password` |
| trainer3@example.com | TRAINER | `password` |
