# API 12. 관리자 추가: 계정 관리·기간 정지·트레이너 직접 등록

관리자 화면을 만들면서 [9번](09-admin.md)에 없던 기능만 모았다. **초안이며 아직 구현되지 않았다.** 관리자 로그인, 신고 접수·처리, 정지 해제처럼 여기 없는 것은 9번을 그대로 따른다.

> **기존 결정과 다른 점:** 9번은 기간제 정지를 넣지 않기로 했고, [8번](08-account.md#트레이너-승인)은 트레이너가 먼저 가입한 뒤 승인받는다. 아래 두 기능은 이 결정을 바꾸는 제안이므로 팀이 정한 뒤 구현한다.

아래 주소 앞에는 `/api/v1`이 붙는다. 권한은 모두 **관리자**다.

| 메서드 | 주소 | 설명 | 9번과의 관계 |
|---|---|---|---|
| GET | `/admin/summary` | 메뉴와 거르기 버튼에 보여줄 개수 | 새로 추가 |
| GET | `/admin/users` | 계정 찾기 | 검색과 응답 필드 추가 |
| POST | `/admin/users/{userId}/suspend` | 신고 없이 계정 정지 | 새로 추가 |
| POST | `/admin/reports/{reportId}/resolve` | 신고 처리 | `days` 추가 |
| GET | `/admin/reports`, `/admin/reports/{reportId}` | 신고 조회 | 거르기와 응답 필드 추가 |
| POST | `/admin/trainers` | 트레이너 직접 등록 | 새로 추가 |

## GET /admin/summary

응답 200
```json
{ "openReports": 4, "totalReports": 5, "suspendedUsers": 1 }
```

목록은 나눠서 받으므로 전체 개수를 셀 수 없어 따로 둔다. 신고나 계정을 처리한 뒤 다시 부른다.

## GET /admin/users

9번의 `accountStatus`, `email`, `size`, `cursor`에 더한다. 모두 선택이고 함께 쓰면 모두 만족하는 계정만 나온다.

| 쿼리 | 조건 |
|---|---|
| `role` | `MEMBER`, `TRAINER` |
| `q` | 앞뒤 공백을 뺀 1~100자. 이름이나 이메일의 일부를 대소문자 구분 없이 찾는다. 숫자가 들어 있으면 전화번호도 `-`를 빼고 찾는다 |

목록 항목
```json
{
  "id": 10,
  "email": "trainer1@example.com",
  "name": "박코치",
  "role": "TRAINER",
  "phone": "010-0000-0001",
  "photoUrl": null,
  "accountStatus": "SUSPENDED",
  "suspendedAt": "2026-12-23T06:10:00Z",
  "suspendedUntil": "2026-12-30T06:10:00Z",
  "suspensionReason": "반복적인 욕설을 확인했습니다.",
  "createdAt": "2026-12-01T05:00:00Z"
}
```

- `phone`, `photoUrl`은 트레이너만 있고 회원은 `null`이다. **전화번호는 관리자 API에서만** 내려준다. 회원이 보는 `GET /trainers`에는 넣지 않는다.
- `suspendedUntil`이 `null`인데 `SUSPENDED`면 관리자가 풀 때까지다.
- `q`에는 `%`와 `_`를 글자 그대로 찾도록 처리한다. 검색어는 접근 로그에 남기지 않는다.

## 기간 정지

정지할 때 기간을 고른다. 정지하면 9번의 [진행 중 작업 처리](09-admin.md#승인-취소정지의-진행-중-작업-처리)를 똑같이 한다.

### POST /admin/users/{userId}/suspend

신고 목록이 아니라 계정 목록에서 바로 정지하거나, 거짓 신고를 한 사람을 정지할 때 쓴다.

```json
{ "reason": "거짓 신고를 반복했습니다.", "days": 7 }
```

| 필드 | 조건 |
|---|---|
| `reason` | 앞뒤 공백을 뺀 1~500자 필수. 정지된 사람이 로그인할 때 보인다 |
| `days` | 필수. `7`, `30`, `null`(직접 풀 때까지) |

응답 200은 `GET /admin/users`의 항목 하나와 같다.

| 상태 | code | 상황 |
|---|---|---|
| 404 | `NOT_FOUND` | 없는 계정이거나 관리자 계정 |
| 409 | `INVALID_STATE` | 이미 정지됨. 기간을 바꾸려면 풀고 다시 정지한다 |

### POST /admin/reports/{reportId}/resolve

9번의 요청에 `days`를 더한다.

```json
{ "action": "SUSPEND", "reason": "반복적인 욕설을 확인했습니다.", "days": 7 }
```

`days`는 `SUSPEND`일 때만 보내고 조건은 위와 같다. `DISMISS`와 `WARN`에 보내면 400이다. 대상이 이미 정지 상태면 9번대로 정지를 유지하고 기간도 바꾸지 않는다.

### 기간이 끝나면

- `suspendedUntil`이 지나면 자동으로 `ACTIVE`가 된다. 로그인할 때와 요청을 확인할 때는 시각을 직접 비교하고, 저장된 상태는 1분마다 도는 작업이 바꾼다.
- 끝난 대화, 요청, 세션, 통화 받기 설정은 되살리지 않는다. 사용자가 다시 로그인한다.
- 자동으로 풀린 것은 감사 로그를 남기지 않는다.
- 정지된 사람이 탈퇴하면 남은 정지 기간과 관계없이 9번의 [재가입 차단](09-admin.md#재가입-차단)을 따른다.

### 정지된 사람에게 보이는 문구

비밀번호나 카카오로 본인임이 확인된 뒤의 403 `ACCOUNT_SUSPENDED`는 `message`에 기간과 사유를 넣는다. 프론트는 이 문구를 로그인 화면에 그대로 보여준다.

```json
{ "code": "ACCOUNT_SUSPENDED", "message": "12월 30일까지 이용이 제한된 계정이에요. 사유: 반복적인 욕설을 확인했습니다.", "fieldErrors": [] }
```

기간이 없으면 "관리자가 풀 때까지"로 쓴다. 날짜는 한국 시각이다. 재가입 차단의 `ACCOUNT_SUSPENDED`에는 사유를 남기지 않으므로 넣지 않는다.

## 신고 조회와 사유

`GET /admin/reports`에 `targetRole=MEMBER|TRAINER`(선택)를 더한다.

목록과 상세의 `reporter`, `target`에 다음을 더한다.

```json
{
  "target": { "id": 10, "name": "박코치", "role": "TRAINER", "photoUrl": null, "accountStatus": "ACTIVE", "suspendedUntil": null, "reportedCount": 3, "reportingCount": 0 }
}
```

`reportedCount`는 신고당한 수, `reportingCount`는 신고한 수다. 처리 여부와 관계없이 남아 있는 신고를 센다. 탈퇴한 대상은 `id`와 `name` 외에는 9번대로 비우고 `accountStatus`는 `WITHDRAWN`이다.

`POST /reports`의 `reason`에 다음 값을 더한다. 크레딧을 쓰면([11번](11-credit.md)) 앱 밖에서 돈을 요구하는 신고가 특히 필요하다.

| 값 | 화면 문구 | 신고할 수 있는 상대 |
|---|---|---|
| `OFF_PLATFORM` | 앱 밖에서 결제 요구(트레이너), 앱 밖에서 연락 요구(회원) | 둘 다 |
| `UNRELATED_MEDIA` | 불쾌한 영상이나 사진(트레이너), 운동과 관계없는 영상(회원) | 둘 다 |
| `NO_SERVICE` | 약속한 코칭을 하지 않음 | 트레이너. 회원을 신고하면 400 |

나머지는 9번의 값을 쓴다: 욕설·비하 발언 `ABUSE`, 기타 `OTHER`, 그리고 화면에 없던 성희롱 `SEXUAL_HARASSMENT`, 허위 자격 `FALSE_CREDENTIAL`.

## POST /admin/trainers

구글 폼으로 트레이너 신청을 받은 관리자가 계정을 직접 만든다. `multipart/form-data`로 보낸다.

| 파트 | 조건 |
|---|---|
| `photo` | 필수. JPG·PNG·WebP, 5MB 이하. 처리 방법은 [6번](06-trainer-profile.md#put-trainersmephoto)과 같다 |
| `profile` | 필수. 아래 JSON(`application/json`) |

```json
{
  "name": "박코치",
  "email": "trainer1@example.com",
  "phone": "010-0000-0001",
  "specialties": ["SQUAT", "DEADLIFT"],
  "certification": "생활스포츠지도사 2급",
  "bio": null
}
```

| 필드 | 조건 |
|---|---|
| `name`, `email` | [8번의 공통 입력 조건](08-account.md#공통-입력-조건)과 같음 |
| `phone` | 필수. 숫자만 남겨 `01`로 시작하는 10~11자리. `010-0000-0001` 모양으로 저장한다 |
| `specialties` | 필수, 1개 이상, 중복 없음 |
| `certification` | 선택, 60자 이하 |
| `bio` | 선택, 500자 이하. 트레이너가 프로필을 저장할 때는 6번대로 필수다 |

응답 201은 `GET /admin/users`의 항목 하나와 같다.

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 조건에 맞지 않음 |
| 403 | `ACCOUNT_SUSPENDED` | 재가입이 차단된 이메일 |
| 409 | `EMAIL_ALREADY_USED` | 이미 가입한 이메일 |
| 413 | `FILE_TOO_LARGE` | 사진이 5MB를 넘음 |

- 관리자가 자격을 확인하고 등록하므로 처음부터 `APPROVED`다. 회원 목록에 바로 나오고, 처음에는 `OFFLINE`이다.
- 가격은 `null`, 답변 횟수는 3으로 시작한다. 트레이너가 프로필에서 바꾼다.
- **비밀번호는 관리자가 정하지 않는다.** 서버가 아무도 모르는 무작위 값의 해시를 저장하고, 트레이너는 '비밀번호 새로 정하기'(`POST /auth/password-reset`)로 이메일을 확인한 뒤 처음 로그인한다. 관리자가 이메일을 잘못 적으면 그 이메일의 주인이 계정을 쓰게 되므로 등록 전에 다시 확인한다.
- 신청 코드(`applicationCode`)도 만든다. 탈퇴할 때 폼 응답을 지우는 작업(`FORM_DELETE`)에 필요하므로, 관리자가 폼 응답 옆에 이 코드를 적어 둔다. 코드는 `GET /admin/trainers/{trainerId}`에서 본다.
- 이력서와 자격증 파일은 받지 않는다. 구글 폼에만 둔다.

## 화면별 API

| 화면·동작 | API |
|---|---|
| 메뉴의 신고 개수, '처리 전 4', '잠김 1' | `GET /admin/summary` |
| 신고 목록, 신고당한 사람으로 거르기 | `GET /admin/reports?status=&targetRole=` |
| 신고를 보고 신고당한 사람 잠그기 | `POST /admin/reports/{id}/resolve`(`SUSPEND`, `days`) |
| 신고한 사람 잠그기(거짓 신고) | `POST /admin/users/{id}/suspend` |
| 잠그지 않고 끝내기 | `POST /admin/reports/{id}/resolve`(`DISMISS`) |
| 계정 찾기, 잠그기, 잠금 풀기 | `GET /admin/users`, `POST /admin/users/{id}/suspend`, `POST /admin/users/{id}/unsuspend` |
| 트레이너 등록 | `POST /admin/trainers` |

## 테이블

| 대상 | 변경 |
|---|---|
| `users` | `suspended_until timestamptz NULL` 추가. `ACTIVE`면 `null` |
| `trainer_profiles` | `phone varchar(13) NULL` 추가. 직접 가입한 트레이너는 `null`일 수 있다 |
| `reports.reason` | 위의 세 값 추가 |
| `admin_audit_logs.action` | 직접 정지, 트레이너 등록 추가 |

## 화면에서 고칠 것

9번에는 있지만 지금 관리자·신고 화면에 없거나 다른 것이다. 서버에 연결하기 전에 바꾼다.

- [ ] 트레이너 프로필의 신고 버튼을 뺀다. 9번은 함께 채팅하거나 통화한 상대만 신고할 수 있다.
- [ ] 신고 사유에 성희롱, 허위 자격을 넣는다.
- [ ] '잠그지 않고 끝내기'와 '잠금 풀기'에 사유 칸을 넣는다. 서버에서 필수다.
- [ ] 신고 처리에 '경고'를 넣고, 경고받은 사람에게 보여준다(`lastWarning`).
- [ ] 신고된 대화의 메시지와 영상을 보는 칸을 넣는다.
- [ ] 트레이너 승인·반려 화면과 폼 삭제 작업 목록을 만든다.
- [ ] 관리자 로그인을 `POST /admin/auth/login`에 연결한다.
- [ ] 트레이너 등록의 자격을 100자에서 60자로 줄인다.

## 팀에서 정할 것

| # | 질문 | 이 문서에 적용한 가정 |
|---|---|---|
| 1 | 정지에 기간을 둘까? | 7일, 30일, 직접 풀 때까지. 받아들이면 9번의 '기간제 정지' 제외를 고친다 |
| 2 | 트레이너는 어떻게 들어오나? | 8번(직접 가입 → 폼 → 승인)과 관리자 직접 등록을 모두 둔다. 지금 화면의 '트레이너 신청' 구글 폼은 가입하지 않아도 낼 수 있어 신청 코드가 없다. 하나만 쓸지 정한다 |
| 3 | 관리자가 등록한 트레이너의 약관 동의는? | 구글 폼에서 받고 서버에는 기록하지 않는다. 첫 로그인 때 받으려면 8번에 동의 API가 필요하다 |
| 4 | 문의를 어디서 받을까? | 화면은 구글 폼으로 바꿨다. 그대로 가면 9번의 문의 API 6개와 `inquiries` 테이블, 탈퇴 때의 문의 처리는 만들지 않아도 된다 |

## 완료 확인

- [ ] 7일 정지한 계정은 7일이 지나면 관리자가 풀지 않아도 로그인됨
- [ ] 정지된 계정으로 로그인하면 기간과 사유가 보이고, 비밀번호가 틀리면 정지 여부를 알 수 없음
- [ ] 신고 없이 정지해도 진행 중인 채팅, 요청, 통화가 9번대로 끝남
- [ ] 관리자 계정을 정지하려 하면 404
- [ ] 이름, 이메일, `-` 없는 전화번호의 일부로 계정을 찾을 수 있음
- [ ] 회원과 트레이너가 받는 응답 어디에도 전화번호가 없음
- [ ] 관리자가 등록한 트레이너가 비밀번호를 새로 정하고 로그인할 수 있음
- [ ] 이미 가입한 이메일로 등록하면 409이고 사진 파일이 남지 않음
- [ ] 회원·트레이너가 이 문서의 API를 부르면 403
