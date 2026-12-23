# FormMate 화면

React + Vite + TypeScript로 만든 웹 화면입니다. 지금은 서버 없이 예시 데이터로 움직입니다.

## 실행

Node.js 22 이상과 pnpm이 필요합니다.

```bash
pnpm install
pnpm dev        # http://localhost:5173
pnpm typecheck
pnpm test
pnpm build
```

## 알아 둘 것

- 상태와 필드 이름은 [`docs/api`](../docs/api/README.md)의 명세를 따릅니다.
- `VITE_API_BASE_URL`이 없으면 체험 모드입니다. 코치의 응답 같은 자동 동작은 `src/App.tsx`에서 `isDemo`를 검사하는 곳에 있습니다.
- `src/measure.js`는 `prototype/measure.js`의 복사본입니다. 한쪽을 고치면 다른 쪽도 같이 고칩니다. 두 파일이 다르면 테스트가 실패합니다.

## 아직 안 된 것

- 로그인, 트레이너 목록, 피드백 채팅, 통화 요청의 서버 연결
- 실제 영상통화(WebRTC)와 카메라 권한 처리
- 트레이너 목록을 로그인한 사람에게만 보여주기
