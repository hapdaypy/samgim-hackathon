# FormMate 화면

React + Vite + TypeScript로 만든 웹 화면입니다. 서버 주소가 없으면 예시 데이터로 움직이는 체험 모드, 있으면 서버에 연결하는 서버 모드입니다.

## 실행

Node.js 22 이상과 pnpm이 필요합니다.

```bash
pnpm install
pnpm dev        # http://localhost:5173
pnpm typecheck
pnpm test
pnpm build
```

## 서버와 함께 실행

1. [백엔드 README](../backend/README.md)대로 PostgreSQL과 서버를 실행합니다. `backend/.env`의 `CORS_ALLOWED_ORIGIN`은 `http://localhost:5173`이어야 합니다.
2. `frontend/`에서 `cp .env.example .env.local` 뒤에 `pnpm dev`를 실행합니다.
3. `http://localhost:5173`에서 데모 계정(`member1@example.com` 등, 비밀번호 `password`)으로 로그인합니다.

## 알아 둘 것

- 상태와 필드 이름은 [`docs/api`](../docs/api/README.md)의 명세를 따릅니다.
- `VITE_API_BASE_URL`이 없으면 체험 모드입니다. 화면은 `src/store.ts`의 `Store`만 쓰고, 체험 모드의 상태와 코치의 자동 응답은 `src/demo-store.ts`, 서버 모드는 `src/server/`에 있습니다.
- 로그인 토큰은 `sessionStorage`(`formmate.session`)에 둡니다.
- `src/measure.js`는 `prototype/measure.js`의 복사본입니다. 한쪽을 고치면 다른 쪽도 같이 고칩니다. 두 파일이 다르면 테스트가 실패합니다.

## 아직 안 된 것

- 회원가입(서버에 API가 없어 서버 모드에서는 숨깁니다. 데모 계정으로 로그인합니다)
- 별점·리뷰의 서버 저장([명세 7번](../docs/api/07-review.md)). 화면은 연결돼 있고, 서버 응답에 `review`가 없으면 숨깁니다. 체험 모드에서는 바로 보입니다
- 통화가 끊겼을 때 다시 연결하기(ICE restart)
- 메시지 전송에 쓰는 `crypto.randomUUID()`는 `localhost`나 HTTPS에서만 동작합니다. 배포는 HTTPS로 합니다.
- 실제 측정 기준값 확인: [측정 확인 결과](../docs/plan/measure-check.md)
