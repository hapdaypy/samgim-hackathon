# FormMate 화면

React + Vite + TypeScript로 만든 웹 화면입니다. 같은 화면을 Capacitor로 감싸 Android 앱으로도 만듭니다. 서버가 켜져 있어야 로그인하고 쓸 수 있습니다.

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

## Android 앱

JDK 21과 Android SDK(플랫폼 37)가 필요합니다. `ANDROID_HOME`에 SDK 위치를 넣습니다.

```bash
pnpm build:app                               # 화면을 빌드해 android/에 복사
(cd android && ./gradlew assembleDebug)      # android/app/build/outputs/apk/debug/app-debug.apk
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

- 화면은 앱 안에 들어 있으므로 화면을 고치면 앱도 다시 빌드해 설치합니다.
- 접속할 서버는 `.env.app`의 `VITE_API_BASE_URL`입니다. HTTPS 주소여야 합니다.
- 서버의 `CORS_ALLOWED_ORIGIN`에 `https://localhost`(앱 화면의 주소)를 더하고, `PUBLIC_BASE_URL`에 서버 주소를 넣어야 합니다.
- 앱에서만 다른 동작은 `src/native.ts`에 있습니다. 로그인 토큰은 Keystore로 암호화해 저장하고, 화면 공유 버튼과 맨 아래 사이트 정보(`Footer`)는 숨깁니다.
- 앱에서만 다른 모양은 Tailwind의 `app:`(예: `app:max-md:h-14`)과 `src/index.css`의 `.app`으로 씁니다.
- 카카오 로그인은 휴대전화 브라우저에서 하고 웹의 `/auth/kakao`를 거쳐 앱으로 돌아옵니다. 웹도 이 코드가 들어간 버전으로 배포돼 있어야 하고, 앱을 빌드할 때 `VITE_KAKAO_REST_API_KEY`가 필요합니다.
- 푸시 알림이 없어서 앱을 닫으면 통화 요청을 받지 못합니다.
- iOS는 아직 없습니다.

### 스토어용 파일(AAB)

```bash
pnpm build:app
(cd android && FORMMATE_SIGNING=/키가/있는/곳/signing.properties ./gradlew bundleRelease)   # android/app/build/outputs/bundle/release/app-release.aab
```

- `signing.properties`에는 `storeFile`, `storePassword`, `keyAlias`, `keyPassword`를 적습니다. 키와 이 파일은 저장소에 넣지 않습니다. `FORMMATE_SIGNING`이 없으면 서명하지 않은 파일이 나옵니다.
- 올릴 때마다 `android/app/build.gradle`의 `versionCode`를 1씩 올립니다.
- `public/.well-known/assetlinks.json`의 지문은 휴대전화에 설치된 앱의 서명과 같아야 합니다. Play가 다시 서명하므로 Play Console의 **앱 서명 키 인증서** SHA-256도 `sha256_cert_fingerprints`에 더하고 웹을 배포합니다.
- 스토어에 적는 주소: 개인정보 처리방침 `/privacy`, 계정 삭제 `/delete-account`, 이용약관 `/terms`(`src/documents.tsx`).

## 알아 둘 것

- 상태와 필드 이름은 [`docs/api`](../docs/api/README.md)의 명세를 따릅니다.
- 서버 주소는 `VITE_API_BASE_URL`로 바꿉니다. 없으면 개발 중에는 `http://localhost:8080/api/v1`, 빌드한 화면은 같은 주소의 `/api/v1`을 씁니다.
- 화면은 `src/store.ts`의 `Store`만 쓰고, 서버와 주고받는 코드는 `src/server/`에 있습니다.
- 웹의 로그인 토큰은 `localStorage`(`formmate.session`)에 두고, 만료되면 자동으로 갱신합니다. 같은 브라우저의 탭은 로그인을 함께 쓰므로 회원과 트레이너를 동시에 확인하려면 다른 브라우저나 시크릿 창을 씁니다.
- 회원가입과 비밀번호 새로 정하기는 인증번호 메일이 필요합니다. 서버의 `MAIL_HOST`가 비어 있으면 메일이 가지 않습니다.
- 카카오 로그인은 `VITE_KAKAO_REST_API_KEY`(서버의 `KAKAO_REST_API_KEY`와 같은 값)를 넣고 빌드해야 버튼이 보입니다. 카카오에서 `<화면 주소>/auth/kakao`로 돌아오므로 카카오 콘솔과 서버의 `KAKAO_REDIRECT_URIS`에 같은 주소를 등록합니다.
- 관리자 화면은 `#admin` 주소에서 로그인합니다. 관리자 로그인은 `sessionStorage`에 두어 그 탭에서만 유지됩니다. 첫 관리자 계정은 [백엔드 README](../backend/README.md)대로 만듭니다.
- 크레딧 충전은 서버의 `CREDIT_TEST_CHARGE_ENABLED`가 `true`일 때만 됩니다.
- `src/measure.js`는 `prototype/measure.js`의 복사본입니다. 한쪽을 고치면 다른 쪽도 같이 고칩니다. 두 파일이 다르면 테스트가 실패합니다.

## 아직 안 된 것

- 회원 탈퇴 화면(서버의 `POST /users/me/withdraw`는 있음)
- 통화가 끊겼을 때 다시 연결하기(ICE restart)
- 메시지 전송에 쓰는 `crypto.randomUUID()`는 `localhost`나 HTTPS에서만 동작합니다. 배포는 HTTPS로 합니다.
- 실제 측정 기준값 확인: [측정 확인 결과](../docs/plan/measure-check.md)
