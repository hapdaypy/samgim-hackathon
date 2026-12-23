# API 8. 계정: 회원가입·카카오 로그인·로그인 유지·탈퇴

관련 요구사항: AUTH-01, AUTH-03 ~ AUTH-07. [1번](01-auth-trainer.md)의 `POST /auth/login`, `GET /users/me`를 이 문서대로 바꿨다. **서버에 구현됐다.**

- 로그인 수단은 이메일+비밀번호와 카카오다. **이메일 하나에 계정 하나, 계정 하나에 역할 하나다.** 한 계정에 두 로그인 수단을 모두 연결할 수 있다.
- 모든 계정에는 소유가 확인된 이메일이 있다. 카카오가 인증된 이메일을 주지 않으면 인증번호로 확인한다.
- 같은 사람인지는 이메일로만 판단한다. 서로 다른 이메일을 쓰면 막지 못한다. 완전히 막으려면 휴대폰 본인인증이 필요하고 이번 범위에 넣지 않는다.

| 메서드 | 주소 | 설명 | 권한 |
|---|---|---|---|
| POST | `/auth/email-codes` | 인증번호 보내기 | 공개 |
| POST | `/auth/email-codes/verify` | 인증번호 확인 | 공개 |
| POST | `/auth/signup` | 이메일로 가입 | 공개 |
| POST | `/auth/login` | 이메일로 로그인 | 공개 |
| POST | `/auth/kakao` | 카카오로 로그인. 처음이면 가입이나 연결로 안내 | 공개 |
| POST | `/auth/kakao/signup` | 카카오로 가입 | 공개 |
| POST | `/auth/kakao/link` | 기존 계정에 카카오 연결 | 공개 |
| POST | `/auth/refresh` | 토큰 갱신 | 공개 |
| POST | `/auth/logout` | 로그아웃 | 공개 |
| POST | `/auth/password-reset` | 비밀번호 새로 정하기 | 공개 |
| GET | `/users/me` | 내 정보 | 로그인 |
| POST | `/users/me/withdraw` | 탈퇴 | 로그인 |

## 화면 흐름

로그인 페이지 하나에서 **회원 / 트레이너 탭**으로 나누고, 가입도 같은 탭을 쓴다. 고른 탭의 역할을 같은 API에 `role`로 보낸다.

```
이메일 가입   인증번호 받기 → 확인 → 이름·비밀번호·약관 → 가입 완료(바로 로그인)
카카오        카카오 동의 → LOGGED_IN        로그인 완료
                         → SIGNUP_REQUIRED  (이메일이 없으면 인증번호 확인) → 이름·약관 → 가입 완료
                         → LINK_REQUIRED    비밀번호나 인증번호 확인 → 연결하고 로그인
트레이너      가입 → 구글 폼으로 자격 제출 → 관리자 승인 → 회원에게 보임
```

## 로그인 응답

로그인, 가입, 연결이 끝나면 모두 이 형식을 돌려준다. 아래에서 **로그인 응답**이라고 쓴다.
```json
{
  "accessToken": "eyJ...",
  "expiresAt": "2026-12-23T06:00:00Z",
  "refreshToken": "q8Zt...",
  "refreshExpiresAt": "2027-03-23T05:00:00Z",
  "user": { "id": 1, "email": "member1@example.com", "name": "김회원", "role": "MEMBER", "hasPassword": true, "kakaoLinked": false }
}
```
`GET /users/me`의 응답은 위 `user`와 같다.

## 공통 입력 조건

| 필드 | 조건 |
|---|---|
| `email` | 이메일 형식, 255자 이하. 앞뒤 공백을 빼고 소문자로 바꿔 저장하고 비교한다 |
| 새 비밀번호 | 8자 이상, UTF-8 72바이트 이하. 로그인할 때는 72바이트 이하만 검사한다(기존 계정 때문) |
| `name` | 앞뒤 공백을 빼고 1~50자 |
| `role` | `MEMBER`, `TRAINER`. 로그인과 가입에서 필수. `ADMIN`은 여기서 쓸 수 없다(관리자 명세에서 정한다) |
| `agreements` | `{ "termsVersion": "1.0", "privacyVersion": "1.0", "over14": true }`. 모두 필수. 버전은 서버 설정의 현재 버전과 같아야 하고 `over14`는 `true`여야 한다 |

어기면 400 `INVALID_INPUT`이다.

## 이메일 인증번호

### POST /auth/email-codes

```json
{ "email": "new@example.com", "purpose": "SIGNUP" }
```

| `purpose` | 쓰는 곳 |
|---|---|
| `SIGNUP` | 이메일 가입, 카카오 가입에서 이메일 확인, 카카오 연결 |
| `PASSWORD_RESET` | 비밀번호 새로 정하기 |
| `WITHDRAW` | 비밀번호가 없는 계정의 탈퇴, 정지된 계정의 탈퇴([9번](09-admin.md#정지-계정의-인증과-탈퇴)) |

응답 204. 6자리 숫자를 메일로 보낸다.

- 번호는 5분 동안 유효하고 5번 틀리면 쓸 수 없다. **한 번 확인에 성공한 번호도 다시 쓸 수 없다.** 새로 보내면 같은 이메일·용도의 이전 번호는 못 쓴다.
- `PASSWORD_RESET`과 `WITHDRAW`는 가입하지 않은 이메일이어도 **똑같이 204**를 돌려주고 메일만 보내지 않는다. 가입 여부를 알려주지 않기 위해서다.
- 메일은 응답과 따로 보낸다. 받지 못하면 다시 보내기를 누르게 한다.

| 상태 | code | 상황 |
|---|---|---|
| 429 | `TOO_MANY_REQUESTS` | 같은 이메일로 60초 안에 다시 보내거나 1시간에 5번 초과, 또는 같은 IP에서 1시간에 20번 초과. 용도를 합쳐서 센다 |

### POST /auth/email-codes/verify

```json
{ "email": "new@example.com", "purpose": "SIGNUP", "code": "042917" }
```

응답 200
```json
{ "verificationToken": "Yk3f...", "expiresAt": "2026-12-23T05:30:00Z", "account": null }
```

- `verificationToken`은 30분 동안 유효하고, 그 용도로 **성공할 때 한 번만** 쓴다.
- `account`: 이미 가입한 이메일이면 `{ "role": "MEMBER", "hasPassword": false, "kakaoLinked": true }`다. 이메일 주인임을 확인한 뒤라 알려줘도 된다. 프론트는 가입 대신 로그인, 카카오 로그인, 비밀번호 새로 정하기, 카카오 연결 중 맞는 것을 안내한다.

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_CODE` | 번호가 틀림, 만료됨, 5번 틀림, 이미 확인함, 보낸 적 없음. 구분하지 않는다 |

## 이메일 가입과 로그인

### POST /auth/signup

```json
{
  "role": "MEMBER",
  "verificationToken": "Yk3f...",
  "password": "********",
  "name": "김회원",
  "agreements": { "termsVersion": "1.0", "privacyVersion": "1.0", "over14": true }
}
```
응답 201: 로그인 응답. 이메일은 `verificationToken`에서 꺼내므로 따로 보내지 않는다.

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_VERIFICATION` | 토큰이 틀리거나 만료됐거나 이미 썼거나 용도가 다름 |
| 409 | `EMAIL_ALREADY_USED` | 이미 가입한 이메일. 로그인 수단과 역할이 달라도 마찬가지다 |

### POST /auth/login

```json
{ "email": "member1@example.com", "password": "********", "role": "MEMBER" }
```
응답 200: 로그인 응답.

| 상태 | code | 상황 |
|---|---|---|
| 401 | `INVALID_CREDENTIALS` | 이메일이 없거나 비밀번호가 다르거나 비밀번호가 없는 계정. 구분하지 않는다 |
| 409 | `ROLE_MISMATCH` | 비밀번호는 맞지만 다른 역할의 계정. 맞는 탭으로 안내한다 |
| 429 | `TOO_MANY_REQUESTS` | 15분 동안 같은 이메일과 IP에서 10번, 같은 이메일로 IP와 관계없이 30번, 또는 같은 IP에서 50번 틀림 |

로그인, 카카오 연결, 탈퇴의 비밀번호 실패를 합쳐서 센다. 첫 실패부터 15분이 지나면 0으로 돌아간다. 제한된 동안에는 비밀번호가 맞아도 429지만, 카카오 로그인과 비밀번호 재설정으로는 바로 들어올 수 있다. 남이 일부러 틀려도 주인이 막히지 않게 하기 위해서다.

## 카카오

### POST /auth/kakao

카카오 로그인 화면에서 받은 인가 코드를 보낸다. 카카오 토큰 교환과 사용자 조회는 서버가 한다.
```json
{ "code": "...", "redirectUri": "https://app.example.com/auth/kakao", "role": "MEMBER" }
```

- `redirectUri`는 서버 설정의 허용 목록에 있어야 한다.
- 프론트는 카카오로 보내기 전에 무작위 `state`를 만들어 두고, 돌아온 값이 같을 때만 이 API를 부른다.

응답 200. `result`로 분기하고, 해당하지 않는 필드는 `null`이다.
```json
{ "result": "SIGNUP_REQUIRED", "session": null, "kakaoTicket": "p0Lx...", "email": "new@example.com", "name": "민수" }
```

| `result` | 상황 | 다음 동작 |
|---|---|---|
| `LOGGED_IN` | 이 카카오가 연결된 계정이 있음 | `session`이 로그인 응답이다 |
| `LINK_REQUIRED` | 연결된 계정은 없지만 카카오의 인증된 이메일로 가입한 계정이 있음 | "이미 가입된 계정이 있어요. 연결할까요?"를 묻고 `/auth/kakao/link` |
| `SIGNUP_REQUIRED` | 둘 다 없음 | `/auth/kakao/signup`. `email`이 `null`이면 먼저 인증번호로 확인한다 |

- 카카오 응답의 `is_email_valid`와 `is_email_verified`가 모두 `true`인 이메일만 쓴다. 아니면 없는 것으로 본다.
- `name`은 카카오 닉네임이다. 가입 화면에 미리 채우고 고칠 수 있게 한다. 없으면 `null`이다.
- `kakaoTicket`은 30분 동안 유효하고 가입이나 연결에 **성공할 때 한 번만** 쓴다.

| 상태 | code | 상황 |
|---|---|---|
| 400 | `KAKAO_LOGIN_FAILED` | 인가 코드가 틀리거나 만료됨. 카카오 로그인을 다시 시작한다 |
| 409 | `ROLE_MISMATCH` | 연결됐거나 연결할 계정의 역할이 `role`과 다름 |
| 503 | `KAKAO_UNAVAILABLE` | 카카오가 응답하지 않음(5초) |

### POST /auth/kakao/signup

```json
{
  "role": "TRAINER",
  "kakaoTicket": "p0Lx...",
  "verificationToken": null,
  "name": "박코치",
  "agreements": { "termsVersion": "1.0", "privacyVersion": "1.0", "over14": true }
}
```
응답 201: 로그인 응답. `verificationToken`은 카카오 이메일이 `null`이었을 때만 필수이고, 있었으면 보낼 수 없다.

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_KAKAO_TICKET` | 티켓이 틀리거나 만료됐거나 이미 씀 |
| 400 | `INVALID_VERIFICATION` | `/auth/signup`과 같음 |
| 409 | `EMAIL_ALREADY_USED` | 이미 가입한 이메일. 연결로 안내한다 |
| 409 | `KAKAO_ALREADY_LINKED` | 이 카카오로 이미 가입함(동시 요청) |
| 503 | `KAKAO_UNAVAILABLE` | 탈퇴한 계정의 카카오 연결을 끊는 중. 잠시 뒤 다시 시도한다 |

### POST /auth/kakao/link

기존 계정의 주인임을 비밀번호나 인증번호로 확인하고 연결한다. **이메일이 같다는 이유만으로 자동 연결하지 않는다.**
```json
{ "role": "MEMBER", "kakaoTicket": "p0Lx...", "password": "********", "verificationToken": null }
```

- `password`와 `verificationToken`(`SIGNUP`) 중 **하나만** 보낸다.
- 연결할 계정은 카카오 이메일의 계정이다. 카카오 이메일이 `null`이었으면 `verificationToken`이 필수이고 그 이메일의 계정에 연결한다. 둘 다 있으면 이메일이 같아야 한다.

응답 200: 로그인 응답.

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_KAKAO_TICKET`, `INVALID_VERIFICATION` | 위와 같음. 이메일이 서로 다른 경우도 `INVALID_VERIFICATION` |
| 401 | `INVALID_CREDENTIALS` | 비밀번호가 다르거나 계정이 없음 |
| 409 | `KAKAO_ALREADY_LINKED` | 그 계정에 다른 카카오가 있거나, 이 카카오가 다른 계정에 연결됨 |
| 409 | `ROLE_MISMATCH` | 계정의 역할이 다름 |
| 503 | `KAKAO_UNAVAILABLE` | `/auth/kakao/signup`과 같음 |
| 429 | `TOO_MANY_REQUESTS` | 비밀번호 실패를 `/auth/login`과 합쳐서 센다 |

카카오로만 가입한 사람이 이메일 로그인도 쓰려면 '비밀번호 새로 정하기'로 비밀번호를 만든다. 카카오 연결만 따로 끊는 기능은 넣지 않는다.

## 로그인 유지

| 토큰 | 유효 기간 | 형식 |
|---|---|---|
| `accessToken` | 1시간 | JWT. `sub`, `role`에 세션 ID `sid`를 더한다 |
| `refreshToken` | 90일. 갱신할 때마다 그때부터 90일 | 256비트 무작위 값. 서버에는 SHA-256 해시만 저장한다 |

로그인할 때마다 기기별 **세션**이 하나 생긴다. 90일 안에 한 번이라도 쓰면 계속 로그인된다.

### POST /auth/refresh

```json
{ "refreshToken": "q8Zt..." }
```
응답 200: 로그인 응답. 두 토큰 모두 새 값이므로 함께 바꿔 저장한다.

- 갱신하면 이전 갱신 토큰은 '사용됨'이 된다. 응답을 못 받았거나 동시에 갱신한 경우를 위해 **처음 쓴 뒤 60초 동안은** 다시 받아 주고, 그때마다 같은 세션에 새 갱신 토큰을 하나 더 발급한다. 이렇게 같은 토큰에서 나온 토큰들은 **형제**다. 형제 중 하나로 갱신하면 나머지 형제와 부모 토큰은 **폐기**되고, 폐기된 토큰에는 60초 유예가 없다. 그래서 한 세션이 두 갈래로 계속 이어지지 않는다. 검사, 폐기, 발급은 세션 행을 잠그고 한 트랜잭션에서 한다. 60초는 처음 쓴 시각부터 세고 다시 요청해도 늘어나지 않는다. 원문을 저장하지 않으므로 같은 토큰을 돌려주지는 않는다.
- 60초가 지난 뒤 사용된 토큰이 다시 오거나, 폐기된 토큰이 오면 도난으로 보고 그 세션을 지운다. 그 세션에서 발급한 토큰은 모두 못 쓴다.

| 상태 | code | 상황 |
|---|---|---|
| 401 | `INVALID_REFRESH_TOKEN` | 틀림, 만료됨, 세션이 끝남, 재사용. 토큰을 지우고 로그인 화면으로 보낸다 |

**프론트 규칙**
- API가 401 `UNAUTHORIZED`면 갱신을 한 번 하고 원래 요청을 다시 보낸다. 여러 요청이 동시에 실패해도 갱신은 한 번만 한다.
- 네트워크 오류나 5xx로 갱신하지 못했으면 토큰을 **지우지 않는다.** 401 `INVALID_REFRESH_TOKEN`일 때만 로그아웃한다.
- 앱은 갱신 토큰을 iOS Keychain·Android Keystore로 보호되는 저장소에 둔다. 웹은 `localStorage`에 둔다. 웹은 스크립트 삽입(XSS)에 노출될 수 있으므로 외부 스크립트를 최소로 하고 CSP를 적용한다.

### POST /auth/logout

```json
{ "refreshToken": "q8Zt..." }
```
응답 204. 그 토큰의 세션만 지운다. 토큰이 틀리거나 이미 끝난 세션이어도 204다. 접근 토큰이 만료됐어도 로그아웃할 수 있다.

### 세션이 끝날 때

로그아웃은 그 세션을, 비밀번호 재설정과 탈퇴는 모든 세션을 지운다. 계정 정지는 [9번](09-admin.md#승인-취소정지의-진행-중-작업-처리)을 따른다.

- 인증이 필요한 요청마다 `sid`의 세션이 있는지 확인한다. 없으면 401 `UNAUTHORIZED`다. 그래서 세션을 지우면 접근 토큰도 바로 못 쓴다.
- WebSocket의 `AUTH`도 똑같이 확인한다. 세션이 지워지면 그 세션의 연결을 코드 4401로 끊는다. 4401을 받은 프론트는 갱신을 한 번 해 보고 다시 연결한다.
- 배포 전에 받은 토큰에는 `sid`가 없으므로 한 번 다시 로그인해야 한다.

## POST /auth/password-reset

```json
{ "verificationToken": "Yk3f...", "newPassword": "********" }
```
응답 200: 로그인 응답. 임시 비밀번호를 보내지 않고, 인증번호(`PASSWORD_RESET`)를 확인한 뒤 새 비밀번호를 직접 정한다. 기존 세션은 모두 지우고 지금 기기만 새로 로그인된다. 역할은 응답의 `user.role`로 확인해 맞는 화면으로 보낸다. 토큰이 맞지 않으면 400 `INVALID_VERIFICATION`이다.

## 트레이너 승인

| `approvalStatus` | 의미 |
|---|---|
| `PENDING` | 승인 전. 가입하면 이 상태다. 구글 폼을 냈는지는 서버가 모른다 |
| `APPROVED` | 승인됨 |
| `REJECTED` | 반려됨. 폼을 다시 내면 관리자가 `APPROVED`로 바꿀 수 있다 |

`GET·PUT /trainers/me` 응답에 `approvalStatus`와 `rejectionReason`(반려일 때만, 그 밖에는 `null`), `applicationCode`를 더한다. `applicationCode`는 가입할 때 만드는 무작위 10자리 신청 코드이고 본인만 볼 수 있다.

`APPROVED`가 아닌 트레이너는
- 로그인하고 프로필과 사진을 고칠 수 있다.
- `GET /trainers`에 나오지 않고, `GET /trainers/{id}`, 피드백 요청, 지정 통화 요청은 404 `NOT_FOUND`다.
- 회원의 측정 결과와 통증 기록을 볼 수 없다. `GET /analyses/{id}`는 404 `NOT_FOUND`다. 전에 첨부받은 것도 같다.
- 자동 매칭 후보가 아니고 `TRAINER_STATUS_CHANGED`도 보내지 않는다.
- `PUT /trainers/me/availability`를 부르면 409 `TRAINER_NOT_APPROVED`다.

**구글 폼**
- 승인 전 화면에 폼 링크(프론트 설정 `VITE_TRAINER_FORM_URL`)와 `applicationCode`를 보여주고, 폼에 그 코드를 적게 한다. 관리자는 **이메일이 아니라 코드로** 계정을 찾는다. 이메일은 남의 것을 적을 수 있기 때문이다.
- 코드는 신청한 계정만 확인해 준다. 자격증이 본인 것인지는 관리자가 이름과 신청 내용으로 확인한다.
- 폼 응답은 팀의 승인 담당자만 볼 수 있게 한다. 탈퇴하면 `FORM_DELETE` 작업이 남고, 담당자가 7일 안에 폼 응답과 첨부 파일을 지운 뒤 작업을 완료 처리한다. 탈퇴 화면에서 제출한 자격 서류는 7일 안에 지운다고 알린다.

승인·반려 API는 [9번](09-admin.md#트레이너-승인)에 있다. 그 전에는 DB에서 바꾼다. 기존 트레이너는 마이그레이션에서 `APPROVED`로 둔다.

## POST /users/me/withdraw

되돌릴 수 없으므로 한 번 더 확인한다. `password`와 `verificationToken`(`WITHDRAW`) 중 **하나만** 보낸다. 토큰의 이메일은 내 이메일이어야 한다.
```json
{ "password": "********", "verificationToken": null }
```
응답 204.

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_VERIFICATION` | 인증 토큰이 맞지 않음 |
| 401 | `INVALID_CREDENTIALS` | 비밀번호가 다르거나 없는 계정 |
| 429 | `TOO_MANY_REQUESTS` | 비밀번호 실패를 `/auth/login`과 합쳐서 센다 |

**관련된 데이터를 모두 지운다.** 상대방의 화면에서도 사라지므로, 화면에서 이 점과 되돌릴 수 없다는 점을 알린다.

| 대상 | 회원 탈퇴 | 트레이너 탈퇴 |
|---|---|---|
| 계정, 약관 동의, 세션, 인증 기록 | 삭제 | 삭제 |
| 프로필, 전문 종목, 사진 파일 | - | 삭제 |
| 측정 결과(회차별 측정값 포함), 통증 기록 | 삭제 | 회원의 것이므로 유지 |
| 참여한 채팅과 모든 메시지, 그 채팅의 영상 파일 | 삭제 | 삭제. 회원이 보낸 메시지와 영상도 포함 |
| 올렸지만 보내지 않은 영상 | 삭제 | - |
| 통화 기록과 그 통화를 만든 요청(자동·지정), 그 요청의 모든 배정 | 삭제 | 삭제 |
| 통화로 이어지지 않은 지정 요청 | 삭제 | 삭제 |
| 그 밖의 자동 매칭(다른 트레이너와 통화한 것 포함) | 요청과 배정 삭제 | 요청과 통화는 두고 이 트레이너의 배정만 삭제. `PENDING`이었으면 다음 트레이너에게 넘기고, 없으면 `TIMED_OUT` |
| 채팅·통화의 리뷰 | 삭제 | 삭제 |
| 크레딧([11번](11-credit.md#탈퇴정지승인-취소)) | 지갑과 충전·환불 기록 삭제. 트레이너에게 쌓인 기록은 회원 연결을 끊고 금액만 유지 | 묶인 크레딧은 회원에게 돌려준다. 회원의 이력은 트레이너 연결만 끊고 유지 |

- 진행 중인 통화는 먼저 `/calls/{id}/end`와 똑같이 끝내고 지운다. 지금 코드는 커밋한 뒤 통화를 다시 조회해 `CALL_UPDATED`를 보내므로, 지워진 통화는 알림이 가지 않는다. 보낼 내용을 지우기 전에 만들어 두고 커밋한 뒤 보낸다.
- 카카오가 연결돼 있으면 카카오 연결도 끊는다. 카카오가 응답하지 않아도 탈퇴는 끝내고 나중에 다시 시도한다.
- 탈퇴한 이메일로 바로 다시 가입할 수 있다. 이전 데이터는 돌아오지 않는다.
- **예외 세 가지**: 트레이너에게 쌓인 크레딧은 누구인지 모르게 금액만 남고, 처리 중인 신고는 끝날 때까지(최대 90일) 남고, 정지된 사람은 남은 정지 기간(기한이 없으면 1년) 동안 다시 가입할 수 없다([9번](09-admin.md#탈퇴-시-신고감사-로그)). 탈퇴 화면과 개인정보 처리방침에서 알린다.
- 실제 결제를 넣을 때는 법으로 보관해야 하는 기록을 이 규칙과 함께 다시 정한다.

**상대방에게 보내는 WebSocket 이벤트**

| `type` | 받는 사람 | `data` |
|---|---|---|
| `THREAD_REMOVED` | 대화 상대 | `{ "threadId": 301 }` |
| `CALL_REQUEST_REMOVED` | 요청한 회원 | `{ "id": 801 }` |
| `REQUEST_REMOVED` | 요청받은 트레이너 | [4번](04-call-request.md#websocket)과 같음 |

## 테이블

**users** 변경

| 컬럼 | 타입 | 설명 |
|---|---|---|
| password_hash | varchar(255) NULL | 카카오로만 가입하면 `null` |
| kakao_id | varchar(30) NULL UNIQUE | 카카오 회원번호 |

`password_hash`와 `kakao_id` 중 하나 이상은 있어야 한다(CHECK).

**trainer_profiles** 추가: `approval_status varchar(20) NOT NULL`, `rejection_reason varchar(500) NULL`, `application_code varchar(10) NOT NULL UNIQUE`(기존 트레이너는 마이그레이션에서 만든다)

**user_agreements**: `user_id` PK·FK, `terms_version`, `privacy_version` varchar(20), `agreed_at` timestamptz. 기존 계정에는 없다.

**auth_sessions**: `id` uuid PK(`sid`), `user_id` FK, `created_at`, `expires_at`

**refresh_tokens**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| token_hash | varchar(64) PK | |
| session_id | uuid FK → auth_sessions.id | ON DELETE CASCADE, 인덱스 |
| parent_hash | varchar(64) NULL | 이 토큰을 발급받을 때 쓴 토큰. 같으면 형제다. 로그인할 때 받은 첫 토큰은 `null` |
| used_at | timestamptz NULL | 처음 쓴 시각 |
| revoked_at | timestamptz NULL | 형제나 자식이 쓰여 폐기된 시각 |
| expires_at | timestamptz | |

**email_verifications**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| email, purpose | varchar(255), varchar(20) | (email, purpose, created_at desc) 인덱스 |
| code_hash | varchar(64) | `HMAC-SHA256(AUTH_CODE_SECRET, 용도:이메일:번호)`. 6자리라 단순 해시로는 되돌릴 수 있다 |
| failed_attempts | int, 기본 0 | |
| expires_at | timestamptz | |
| verified_at | timestamptz NULL | 확인에 성공한 시각. 값이 있으면 번호를 다시 쓸 수 없다 |
| token_hash, token_expires_at | varchar(64) NULL UNIQUE, timestamptz NULL | 확인한 뒤의 `verificationToken`. 쓰면 행을 지운다 |
| created_at | timestamptz | |

**kakao_tickets**: `token_hash` varchar(64) PK, `kakao_id`, `email` NULL, `expires_at`

**cleanup_jobs**: `id` PK, `kind`(`KAKAO_UNLINK`, `MEDIA_DELETE`, `FORM_DELETE`), `target`(카카오 회원번호, 파일 키, 신청 코드), `running_until` NULL, `attempts`, `next_attempt_at`. 성공하면 행을 지운다. `FORM_DELETE`는 서버가 실행하지 않고 담당자가 완료하면 지운다.

## 환경 변수

| 이름 | 설명 |
|---|---|
| `KAKAO_REST_API_KEY`, `KAKAO_CLIENT_SECRET` | 카카오 앱 키 |
| `KAKAO_ADMIN_KEY` | 탈퇴할 때 연결 끊기에 쓴다 |
| `KAKAO_REDIRECT_URIS` | 허용할 주소. 쉼표로 구분 |
| `AUTH_CODE_SECRET` | 인증번호 해시용 비밀키. 32바이트 이상 |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM` | SMTP 발송 |
| `TERMS_VERSION`, `PRIVACY_VERSION` | 현재 약관 버전 |

## 구현 메모 (Spring Boot)

- 가입의 중복 확인은 미리 조회해도 동시에 들어올 수 있으므로 UNIQUE 오류도 409로 바꾼다.
- 인증번호, `verificationToken`, `kakaoTicket`, 갱신 토큰은 행을 잠그고 검사한다. 틀린 횟수는 오류 응답 때문에 롤백되지 않게 저장한다.
- 카카오와 메일 서버를 기다리는 동안 DB 연결을 잡지 않는다. 메일은 커밋한 뒤 보낸다.
- 횟수 제한 중 로그인 실패와 IP는 서버 메모리에서 센다. 서버를 여러 대로 늘리면 공용 저장소로 옮긴다. 프록시 뒤에서는 믿을 수 있는 프록시가 붙인 IP만 쓴다.
- 비밀번호, 인증번호, 토큰, 카카오 코드는 로그에 남기지 않는다.
- **세션 만들기와 지우기:** 로그인·연결은 사용자 행을 잠근 뒤 비밀번호 해시가 검사할 때와 같은지 다시 보고 세션을 만든다. 비밀번호 재설정과 탈퇴도 같은 행을 잠근다. 그래야 재설정 직전에 검사를 통과한 로그인이 재설정 뒤에 세션을 만들지 못한다.
- **WebSocket:** 연결을 목록에 넣은 뒤 세션이 있는지 한 번 더 확인하고, 없으면 4401로 끊는다. 세션 삭제는 커밋한 뒤 연결을 끊는다.
- **탈퇴 잠금:** `CallLock` → 사용자 행(`FOR UPDATE`) → 대화·요청 행 순서로 잡고 한 트랜잭션에서 지운다. 사용자 행을 잠근 뒤에 지울 ID와 파일 키를 모은다. 기존 코드가 대화 행을 먼저 잠그고 사용자를 참조하는 행을 넣는 곳은 교착이 생기지 않게 이 순서로 맞춘다.
- **탈퇴 삭제 순서:** 외래 키에 `ON DELETE CASCADE`가 없으므로 묶인 크레딧 환불 → 크레딧 기록 삭제나 연결 끊기 → 리뷰 → 통화 → 배정 → 통화 요청 → 메시지 → 대화 → 영상 → 측정값 → 분석 → 전문 종목 → 트레이너 프로필 → 약관 동의 → 세션 → 크레딧 지갑 → 사용자 순서로 지운다. 이메일의 인증 기록과 카카오 티켓도 지운다.
- **탈퇴와 겹친 쓰기:** 프로필·사진·영상 저장은 사용자 행을 공유 잠금(`FOR SHARE`)으로 확인하고, 없으면 401이다. 파일을 저장한 뒤 DB 저장이 실패하면 파일을 지운다. 외래 키 오류는 500 대신 401이나 404로 바꾼다.
- **탈퇴 뒤처리:** 파일과 카카오 연결은 `cleanup_jobs`에 넣고 커밋한 뒤 처리한다. WebSocket 이벤트도 커밋한 뒤 보낸다.
- **카카오 연결 끊기와 재가입:** 카카오 회원번호별 advisory lock 안에서, 작업은 그 카카오의 계정이 없을 때만 `attempts`를 늘리고 `running_until`을 1분 뒤로 적어 커밋한다. 카카오는 잠금을 푼 뒤 부른다. 가입·연결은 같은 잠금 안에서 아직 시도하지 않은 작업(`attempts`가 0)이면 지우고 진행하고, 한 번이라도 시도했으면 성공할 때까지 503 `KAKAO_UNAVAILABLE`이다. 이때 작업의 `next_attempt_at`을 지금으로 당긴다. 이미 끊긴 연결이라는 카카오 응답은 성공으로 본다. `running_until`은 작업을 두 번 실행하지 않는 데만 쓴다. 호출은 5초 뒤에 포기하므로 1분이 지나면 끝난 것으로 본다. 카카오가 그보다 늦게 처리해 새 연결이 끊기는 드문 경우는 받아들인다. 회원번호는 그대로라 계정은 유지되고, 다음 카카오 로그인에서 동의를 다시 받는다.
- 만료된 세션, 갱신 토큰, 인증 기록, 티켓은 하루에 한 번 지운다.

## 공개 전에 확인할 것

- [ ] 카카오 앱에서 이메일 동의항목 권한을 받는다. 못 받아도 인증번호 흐름으로 가입할 수 있다.
- [ ] 메일 발송 서비스를 정하고 발신 도메인에 SPF·DKIM을 설정한다.
- [ ] 비밀번호가 공개된 데모 계정(`V2__demo_accounts.sql`)을 운영 DB에서 지운다.
- [ ] 이용약관과 개인정보 처리방침을 준비한다. 통증 기록은 건강 정보라 별도 동의가 필요한지 확인한다.
- [x] 앱은 웹뷰(Capacitor)로 만든다. 카카오 로그인은 휴대전화 브라우저에서 하고, 웹의 `/auth/kakao`가 앱 링크 `https://(웹 주소)/auth/kakao/app`으로 인가 코드를 앱에 넘긴다. 그래서 `/auth/kakao` API는 그대로 쓴다.
- [x] 앱으로 돌아오는 주소는 App Links(https)이고, 받을 앱의 이름을 정해서 연다. 다른 앱이 코드를 가로채지 못한다.
- [ ] Play Console의 앱 서명 키 지문을 `frontend/public/.well-known/assetlinks.json`에 더한다.
- [ ] iOS 심사에서 카카오 로그인과 함께 Apple 로그인 같은 대안을 요구하는지 확인한다. 이번 범위에는 넣지 않는다.

## 넣지 않는 것

휴대폰 본인인증, Apple 로그인, 이메일·역할 변경, 로그인한 상태의 비밀번호 변경(재설정으로 대신), 기기 목록과 원격 로그아웃.

## 완료 확인

- [ ] 같은 이메일로 동시에 두 번 가입해도 계정은 하나고 나머지는 409 `EMAIL_ALREADY_USED`
- [ ] 이메일 회원이 같은 이메일의 카카오로 로그인하면 `LINK_REQUIRED`이고, 비밀번호를 확인해야만 연결됨
- [ ] 연결한 뒤에는 이메일과 카카오 어느 쪽으로 로그인해도 같은 계정임
- [ ] 카카오 회원이 이메일로 가입하려 하면 409이고, 비밀번호를 새로 정하면 이메일로도 로그인됨
- [ ] 카카오가 이메일을 주지 않아도 인증번호로 확인해 가입할 수 있음
- [ ] 인증번호를 5번 틀리면 맞는 번호를 넣어도 400이고, 한 번 확인한 번호를 다시 넣어도 400
- [ ] 가입하지 않은 이메일로 비밀번호 재설정을 요청해도 응답이 같음
- [ ] 트레이너 계정으로 회원 로그인을 하면 409 `ROLE_MISMATCH`
- [ ] 갱신 토큰을 동시에 두 번 써도 둘 다 성공하고, 60초 뒤 다시 쓰면 세션이 끝남
- [ ] 위에서 받은 두 토큰 중 하나로 갱신한 뒤 다른 하나를 쓰면 바로 세션이 끝남
- [ ] 로그아웃하면 접근 토큰도 바로 401이고 WebSocket이 끊김. 다른 기기는 그대로임
- [ ] 비밀번호를 재설정하면 다른 기기는 모두 로그아웃되고, 로그인 횟수 제한에 걸려 있어도 지금 기기는 로그인됨
- [ ] 승인 전 트레이너는 목록·상세·매칭에 나오지 않고 통화 받기를 켤 수 없음
- [ ] 회원과 트레이너가 각각 탈퇴하면 표의 데이터와 파일이 남지 않고, 다른 사람의 측정 결과는 그대로임
- [ ] 통화 중이거나 매칭을 기다리는 중에 탈퇴해도 상대방이 멈춘 상태로 남지 않음
