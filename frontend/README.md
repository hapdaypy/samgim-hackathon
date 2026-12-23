# FormMate 화면

React + Vite + TypeScript로 만든 웹 화면입니다. 서버가 켜져 있어야 로그인하고 쓸 수 있습니다.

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
- 서버 주소는 `VITE_API_BASE_URL`로 바꿉니다. 없으면 개발 중에는 `http://localhost:8080/api/v1`, 빌드한 화면은 같은 주소의 `/api/v1`을 씁니다.
- 화면은 `src/store.ts`의 `Store`만 쓰고, 서버와 주고받는 코드는 `src/server/`에 있습니다.
- 로그인 토큰은 `sessionStorage`(`formmate.session`)에 둡니다.
- `src/measure.js`는 `prototype/measure.js`의 복사본입니다. 한쪽을 고치면 다른 쪽도 같이 고칩니다. 두 파일이 다르면 테스트가 실패합니다.

## 아직 안 된 것

- 새 서버 규칙에 맞추기: 로그인에 `role`, 채팅·통화 요청에 `credits`를 보내야 합니다. 맞추기 전에는 지금 `backend/`에 로그인할 수 없습니다.
- 회원가입, 카카오 로그인, 관리자 로그인 화면
- 크레딧(`src/credit.tsx`), 관리자(`src/admin.tsx`), 신고(`src/support.tsx`), 트레이너 승인(`src/approval.tsx`): 화면만 있고 서버에 연결하지 않아 보이지 않습니다.
- 통화가 끊겼을 때 다시 연결하기(ICE restart)
- 메시지 전송에 쓰는 `crypto.randomUUID()`는 `localhost`나 HTTPS에서만 동작합니다. 배포는 HTTPS로 합니다.
- 실제 측정 기준값 확인: [측정 확인 결과](../docs/plan/measure-check.md)
