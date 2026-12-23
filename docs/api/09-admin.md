# API 9. 관리자: 트레이너 승인·신고·문의

관리자 페이지에서 트레이너를 승인·반려하고 신고·문의를 처리한다. **구현 명세이며 구현 완료를 뜻하지 않는다.**

주소·응답·커서는 [공통 규칙](00-common.md)을 따른다. 아래 주소 앞에는 `/api/v1`이 붙는다. 이 문서에서 **관리자**는 `ADMIN`, **로그인**은 `MEMBER`·`TRAINER`만 뜻한다.

## 결정한 정책

| 항목 | 결정 |
|---|---|
| 신고 대상 | 로그인한 회원·트레이너가 실제로 함께 채팅하거나 통화한 상대를 신고한다. 대화나 통화 하나를 지정한다 |
| 신고 사유 | 욕설, 성희롱, 허위 자격, 기타. 기타는 직접 입력한다 |
| 신고 조치 | 기각, 경고, 무기한 계정 정지. 관리자가 정지를 해제할 수 있다 |
| 관리자 열람 | 신고된 대화의 메시지·영상만 본다. 첨부 분석과 통증 기록은 제공하지 않는다. 메시지 본문에 사용자가 직접 쓴 건강 정보까지 자동으로 가리지는 않는다 |
| 통화 증거 | 녹화·녹음·통화 채팅을 보관하지 않는다. 통화 시각과 신고 내용만 본다 |
| 문의 | 로그인한 사람만 작성한다. 관리자는 한 번 답변하고 작성자는 내 문의에서 확인한다 |
| 관리자 계정 | 공개 가입 없이 운영자가 미리 만든다. 이메일·비밀번호로만 로그인한다 |
| 승인 취소 | `APPROVED → REJECTED`로 처리한다. 진행 중인 서비스를 즉시 끝내며 계정 정지와 구분한다 |
| 탈퇴와 신고 | 신고한 사람이 탈퇴하면 신고를 지운다. 신고당한 사람이 탈퇴하면 처리된 신고는 지우고, **처리 중인 신고는 끝날 때까지(최대 90일) 남긴다** |
| 정지 후 재가입 | 정지된 사람이 탈퇴하면 이메일과 카카오 회원번호의 해시만 **1년** 남겨 재가입을 막는다. 다른 이메일과 카카오로 가입하는 것은 막지 못한다 |
| 감사 로그 | 대상 사용자가 탈퇴하면 함께 삭제하고, 그 밖에는 90일 후 삭제한다. 영구 증거 보관 용도가 아니다 |

## API 목록

| 메서드 | 주소 | 설명 | 권한 |
|---|---|---|---|
| POST | `/admin/auth/login` | 관리자 로그인 | 공개 |
| GET | `/admin/trainers` | 승인 대상 목록·신청 코드 검색 | 관리자 |
| GET | `/admin/trainers/{trainerId}` | 승인 정보 | 관리자 |
| POST | `/admin/trainers/{trainerId}/approval` | 승인·반려·승인 취소 | 관리자 |
| POST | `/reports` | 상대 신고 | 로그인 |
| GET | `/admin/reports` | 신고 목록 | 관리자 |
| GET | `/admin/reports/{reportId}` | 신고 상세 | 관리자 |
| GET | `/admin/reports/{reportId}/messages` | 신고 대화 메시지 | 관리자 |
| POST | `/admin/reports/{reportId}/resolve` | 신고 처리 | 관리자 |
| GET | `/admin/users` | 정지된 사용자 찾기 | 관리자 |
| POST | `/admin/users/{userId}/unsuspend` | 정지 해제 | 관리자 |
| POST | `/inquiries` | 문의 작성 | 로그인 |
| GET | `/inquiries` | 내 문의 목록 | 로그인 |
| GET | `/inquiries/{inquiryId}` | 내 문의 상세 | 작성자 |
| GET | `/admin/inquiries` | 문의 목록 | 관리자 |
| GET | `/admin/inquiries/{inquiryId}` | 문의 상세 | 관리자 |
| POST | `/admin/inquiries/{inquiryId}/answer` | 문의 답변 | 관리자 |
| GET | `/admin/cleanup-jobs` | 폼 삭제 작업 목록 | 관리자 |
| POST | `/admin/cleanup-jobs/{jobId}/complete` | 폼 삭제 완료 | 관리자 |

목록은 공통 커서를 사용한다. 별도 설명이 없으면 `createdAt DESC, id DESC`다. 커서에는 필터도 묶으며 다른 필터와 함께 쓰면 400 `INVALID_INPUT`이다.

## 관리자 로그인

### POST /admin/auth/login

```json
{ "email": "admin@example.com", "password": "********" }
```

응답 200은 [8번의 로그인 응답](08-account.md#로그인-응답)이며 `user.role`은 `ADMIN`이다. 이메일 정규화와 로그인 실패 제한은 [8번](08-account.md#이메일-가입과-로그인)을 따른다. 계정이 없거나 비밀번호가 틀리거나 관리자 계정이 아니면 모두 401 `INVALID_CREDENTIALS`다.

| 항목 | 관리자 규칙 |
|---|---|
| 접근 토큰 | 15분 |
| 세션·갱신 토큰 | 로그인 시점부터 최대 8시간. 갱신해도 연장하지 않는다 |
| 갱신·로그아웃 | `/auth/refresh`, `/auth/logout`을 재사용한다. 토큰 회전·재사용 검사는 [8번](08-account.md#로그인-유지)과 같다 |
| 브라우저 저장 | `sessionStorage`에 둔다. 새로고침해도 유지되고 탭을 닫으면 사라진다 |
| 내 정보 | `GET /users/me`는 관리자도 쓸 수 있다 |
| WebSocket | 관리자 연결은 허용하지 않는다 |
| 일반 인증 API | 일반 로그인·가입의 `role`은 계속 `MEMBER`, `TRAINER`만 허용한다 |
| 비밀번호 복구 | 운영 명령으로 비밀번호를 교체하고 모든 세션을 삭제한다. 공개 비밀번호 재설정으로 관리자 세션을 만들지 않는다 |
| 카카오 | 관리자 가입·연결·로그인을 허용하지 않는다 |

관리자 이메일에는 공개 인증번호 API가 복구·연결용 번호를 보내지 않는다. 가입 여부를 드러내지 않도록 기존 공개 응답 형식을 유지한다. 과거 인증 토큰이나 카카오 티켓이 있어도 관리자 연결·재설정은 성공하지 않는다.

**첫 계정 만들기**

운영자가 서버에서 일회성 `admin-bootstrap` 명령을 실행한다. 이메일·이름과 비밀번호 확인 입력을 받고, 비밀번호는 화면에 표시하지 않는 표준 입력으로 받는다. 비밀번호는 16자 이상, UTF-8 72바이트 이하로 정하고 기존 BCrypt 인코더로 저장한다.

- 명령행 인자, SQL 마이그레이션, 저장소, 로그에 비밀번호를 넣지 않는다.
- 기존 이메일을 관리자 역할로 바꾸지 않는다.
- DB 잠금 안에서 관리자 존재 여부를 확인하고 이미 있으면 첫 계정 생성은 실패한다.
- 관리자 추가·복구는 같은 운영 경로에서 별도 명시 동작으로만 제공한다. 공개 API는 없다.
- `V2__demo_accounts.sql`의 계정을 관리자로 재사용하지 않는다.

## 트레이너 승인

신청 코드와 구글 폼 제출 흐름은 [8번의 트레이너 승인](08-account.md#트레이너-승인)을 따른다. 신청 코드는 본인과 관리자만 볼 수 있도록 8번의 열람 범위를 확장한다.

### GET /admin/trainers

| 쿼리 | 조건 |
|---|---|
| `approvalStatus` | 선택. `PENDING`, `APPROVED`, `REJECTED`. 생략하면 전체 |
| `applicationCode` | 선택. 10자리 코드 완전 일치. 다른 필터와 함께 적용한다 |
| `size`, `cursor` | 공통 규칙 |

목록 항목과 상세 응답은 같은 형식이다.

```json
{
  "id": 10,
  "name": "박코치",
  "applicationCode": "A7K2M9P4Q8",
  "approvalStatus": "PENDING",
  "rejectionReason": null,
  "accountStatus": "ACTIVE",
  "certification": "생활스포츠지도사 2급",
  "createdAt": "2026-12-23T05:00:00Z",
  "approvalUpdatedAt": null
}
```

목록은 `{ "items": [...], "nextCursor": null }`로 반환한다. 폼 응답·첨부 파일은 서버로 복사하지 않는다. 관리자는 별도로 권한을 받은 구글 폼에서 신청 코드와 이름을 확인한다. 코드 검색 결과가 없으면 빈 목록이다.

### POST /admin/trainers/{trainerId}/approval

```json
{ "action": "APPROVE", "reason": null, "expectedStatus": "PENDING" }
```

| 필드 | 조건 |
|---|---|
| `action` | `APPROVE`, `REJECT`, `REVOKE` |
| `reason` | 반려·승인 취소는 앞뒤 공백을 뺀 1~500자 필수. 승인에는 `null` |
| `expectedStatus` | 화면에서 본 `approvalStatus`. 지금 상태와 다르면 409 `INVALID_STATE` |

| 현재 상태 | 동작 | 다음 상태 |
|---|---|---|
| `PENDING`, `REJECTED` | `APPROVE` | `APPROVED`. 반려 사유 삭제 |
| `PENDING` | `REJECT` | `REJECTED`. 사유 저장 |
| `APPROVED` | `REVOKE` | `REJECTED`. 사유 저장, 진행 중인 서비스 종료 |

다른 전이는 409 `INVALID_STATE`다. 폼 재제출은 서버 상태를 바꾸지 않는다. 반려·취소 후에도 같은 신청 코드로 재심사하며 바로 승인할 수 있다.

응답 200은 변경된 승인 정보다. 계정 정지 중에도 승인 정보는 변경할 수 있지만 정지를 해제하지는 않는다. 재승인해도 끝난 요청·대화·통화나 통화 받기 설정은 복구하지 않는다.

## 신고 작성

### POST /reports

```json
{
  "targetUserId": 10,
  "threadId": 301,
  "callId": null,
  "reason": "ABUSE",
  "description": "답변에서 반복적으로 욕설을 했습니다."
}
```

| 필드 | 조건 |
|---|---|
| `targetUserId` | 필수. 지정한 대화·통화의 상대 사용자 |
| `threadId`, `callId` | 정확히 하나만 양의 정수. 나머지는 `null` |
| `reason` | `ABUSE` 욕설, `SEXUAL_HARASSMENT` 성희롱, `FALSE_CREDENTIAL` 허위 자격, `OTHER` 기타 |
| `description` | 선택, 앞뒤 공백을 빼고 최대 2000자. 빈 값은 `null`. `OTHER`면 1자 이상 필수 |

채팅은 상태와 관계없이 신고할 수 있다. 트레이너가 수락하기 전에 받은 부적절한 글이나 영상도 신고할 수 있어야 하기 때문이다. 통화는 `connectedAt`이 있어야 한다. 연결 중이거나 연결 실패한 통화는 신고할 수 없다.

`FALSE_CREDENTIAL`은 상대가 트레이너일 때만 쓸 수 있고 아니면 400이다. 참여하지 않은 대화·통화, 상대가 일치하지 않는 요청은 404 `NOT_FOUND`다. 참여자지만 연결되지 않은 통화면 409 `REPORT_NOT_ALLOWED`다.

응답 201
```json
{ "id": 1001, "status": "OPEN", "createdAt": "2026-12-23T06:00:00Z" }
```

같은 신고자가 같은 상대를 같은 대화·통화로 신고하는 것은 처리 여부와 관계없이 한 번만 허용한다. 같은 내용의 재전송은 기존 응답을 200으로 돌려준다. 사유·내용이 다르면 409 `REPORT_ALREADY_EXISTS`다. 다른 대화·통화는 별도 신고할 수 있다.

## 신고 조회와 증거

### GET /admin/reports

`status=OPEN|RESOLVED`, `targetUserId`, `size`, `cursor`를 선택해서 보낸다. 아래 상세 형식을 목록 항목으로 반환한다.

### GET /admin/reports/{reportId}

```json
{
  "id": 1001,
  "reporter": { "id": 1, "name": "김회원" },
  "target": { "id": 10, "name": "박코치" },
  "threadId": 301,
  "call": null,
  "reason": "ABUSE",
  "description": "답변에서 반복적으로 욕설을 했습니다.",
  "status": "OPEN",
  "action": null,
  "resolutionReason": null,
  "resolvedAt": null,
  "targetAccountStatus": "ACTIVE",
  "createdAt": "2026-12-23T06:00:00Z"
}
```

통화 신고는 `threadId: null`이며 `call`은 다음 필드만 제공한다.

```json
{
  "id": 601,
  "createdAt": "2026-12-23T05:00:40Z",
  "connectedAt": "2026-12-23T05:00:46Z",
  "endedAt": "2026-12-23T05:10:46Z"
}
```

분석 ID, 요청에 첨부한 분석, 통증 기록, 통화 신호, 통화 채팅은 제공하지 않는다.

### GET /admin/reports/{reportId}/messages

채팅 신고에서만 사용한다. 통화 신고면 409 `REPORT_NOT_CHAT`이다. 신고된 대화 전체를 `id DESC`로 조회하며 공통 커서를 쓴다. 처리 완료 후에도 신고가 남아 있는 동안 조회할 수 있다.

```json
{
  "items": [
    {
      "id": 9001,
      "senderRole": "MEMBER",
      "text": "자세를 확인해 주세요.",
      "video": { "id": 71, "fileName": "squat.mp4", "durationMs": 14200, "url": "https://...", "urlExpiresAt": "2026-12-23T07:00:00Z" },
      "target": null,
      "createdAt": "2026-12-23T05:00:00Z"
    }
  ],
  "nextCursor": null
}
```

`target`은 [3번](03-feedback-chat.md)의 영상 장면 형식이다. `video.url`은 3번과 같은 1시간짜리 서명된 주소다. 관리자 DTO에는 `analysis` 필드를 두지 않는다.

## 신고 처리와 정지 해제

### POST /admin/reports/{reportId}/resolve

```json
{
  "action": "SUSPEND",
  "reason": "반복적인 욕설을 확인했습니다."
}
```

| 필드 | 조건 |
|---|---|
| `action` | `DISMISS`, `WARN`, `SUSPEND` |
| `reason` | 앞뒤 공백을 뺀 1~500자 필수 |

| 조치 | 처리 |
|---|---|
| `DISMISS` | 신고만 `RESOLVED`로 변경 |
| `WARN` | 신고 처리와 함께 대상의 `lastWarning` 갱신 |
| `SUSPEND` | 신고 처리와 함께 계정 정지. 이미 정지 상태면 유지 |

응답 200은 변경된 신고 상세다. 두 관리자가 동시에 처리하면 먼저 처리한 쪽만 성공하고 나머지는 409 `INVALID_STATE`다.

신고는 `OPEN → RESOLVED`만 가능하다. 처리 완료 신고를 다시 처리하거나 수정하지 않는다. 다른 신고는 자동으로 닫지 않는다.

`GET /users/me`에 다음을 추가한다. 경고는 별도 읽음 처리를 두지 않고 최신 한 건만 표시한다.

```json
{
  "lastWarning": {
    "reason": "반복적인 욕설을 확인했습니다.",
    "warnedAt": "2026-12-23T06:10:00Z"
  }
}
```

경고가 없으면 `null`이다. 신고자의 이름과 신고 내용 원문은 대상에게 공개하지 않는다.

### GET /admin/users

신고자가 탈퇴해 신고가 지워져도 정지된 사람을 찾아 해제할 수 있어야 한다. `accountStatus=ACTIVE|SUSPENDED`, `email`(완전 일치), `size`, `cursor`를 선택해서 보낸다. 관리자 계정은 나오지 않는다. 목록 항목은 다음과 같다.

```json
{ "id": 10, "email": "trainer1@example.com", "name": "박코치", "role": "TRAINER", "accountStatus": "SUSPENDED", "suspendedAt": "2026-12-23T06:10:00Z", "suspensionReason": "반복적인 욕설을 확인했습니다.", "createdAt": "2026-12-01T05:00:00Z" }
```

### POST /admin/users/{userId}/unsuspend

```json
{ "reason": "재검토 후 정지를 해제합니다." }
```

`reason`은 1~500자 필수다. 정지 상태인 회원·트레이너만 해제할 수 있다.

```json
{ "id": 10, "accountStatus": "ACTIVE" }
```

응답 200. 이전 세션·통화·채팅·요청·통화 받기 설정은 복구하지 않는다. 트레이너 승인 상태도 그대로다. 사용자는 다시 로그인한다.

## 승인 취소·정지의 진행 중 작업 처리

정지는 `users.account_status`를 `SUSPENDED`로 바꾸고 모든 세션을 삭제한다. 승인 취소는 로그인 세션을 유지하고 트레이너 서비스 권한만 회수한다.

두 동작 모두 아래 변경을 한 트랜잭션에 반영한다. 종료 사유는 둘 다 `ADMIN_ENDED`(운영 사유로 종료)다. 상대방에게도 보이는 값이라 정지인지 승인 취소인지 구분하지 않는다.

| 대상 | 처리 |
|---|---|
| 트레이너 접속 상태 | `is_available=false`. 목록·매칭에서 제외하고 `callStatus=OFFLINE` |
| 수락 전 채팅 `REQUESTED` | 회원 정지는 `CANCELED`, 트레이너 정지·승인 취소는 `DECLINED` |
| 진행 중 채팅 | `WAITING_ANSWER`, `ANSWERED → CLOSED`. `closeReason`에 사유 저장 |
| 모든 종료 채팅 | 변경하지 않는다 |
| 채팅 종료 제안 | 종료되는 대화의 `closeRequestedAt=null`, `closedAt` 기록 |
| 연결 중 통화 | `CONNECTING → FAILED`, `endedAt`과 `endReason` 기록 |
| 연결된 통화 | `IN_PROGRESS → ENDED`, `endedAt`과 `endReason` 기록 |
| 회원의 대기 통화 요청 | 자동·지정 모두 `WAITING`, `TRAINER_READY → CANCELED` |
| 대상 트레이너의 지정 요청 | `WAITING`, `TRAINER_READY → DECLINED`. 회원에게 피드백 채팅을 안내하는 기존 흐름을 탄다 |
| 취소된 요청의 배정 | `PENDING → CANCELED`, `respondedAt` 기록 |
| 대상 트레이너의 자동 배정 | `PENDING → CANCELED`. 원래 요청의 만료 시각 안에서 다음 후보에게 배정. 후보가 없거나 만료됐으면 `TIMED_OUT` |
| 이미 통화가 만들어진 요청·배정 | `ACCEPTED`는 이력으로 유지하고 통화만 종료한다 |

끝난 요청에는 `endedAt`을 기록한다. 끝난 기록은 삭제하지 않으며 상대는 기존 권한으로 읽을 수 있다.

통화 종료 공통 코드가 대상 트레이너를 다시 `AVAILABLE`로 바꾸지 않도록 승인·정지·통화 받기 설정을 재검사한다. 상대 트레이너는 정상 상태와 설정에 맞게 복귀한다.

### 상대방 이벤트

커밋 후 아래 이벤트를 보낸다. 상대방에게 내부 처리 사유나 신고자 정보는 보내지 않는다.

| `type` | 받는 사람 | `data` |
|---|---|---|
| `THREAD_UPDATED` | 대화 참여자 | 변경된 대화 전체 |
| `CALL_UPDATED` | 통화 참여자 | 변경된 통화 전체 |
| `CALL_REQUEST_UPDATED` | 요청한 회원 | 변경된 통화 요청 전체 |
| `REQUEST_REMOVED` | 기존 요청·배정을 받은 트레이너 | `{ "kind": "DIRECT_CALL", "id": 801 }` 또는 `{ "kind": "AUTO_CALL", "id": 9101 }`. 자동은 배정 ID |
| `TRAINER_STATUS_CHANGED` | 로그인한 모두 | `{ "trainerId": 10, "callStatus": "OFFLINE" }` |
| `ACCOUNT_WARNING` | 경고 대상 | `{ "reason": "반복적인 욕설을 확인했습니다.", "warnedAt": "2026-12-23T06:10:00Z" }` |

`ACCOUNT_WARNING`만 새 이벤트이고 나머지는 4번과 같은 형식이다. 승인 전 트레이너의 상태 방송은 중단한다. 재배정 알림은 [4번](04-call-request.md#websocket)의 기존 흐름을 따른다.

`CALL_UPDATED`의 종료 상태를 받으면 프론트는 `RTCPeerConnection`과 로컬 미디어 트랙을 즉시 닫는다. 서버는 종료된 통화의 신호·채팅·ICE 정보 요청을 거부한다. WebRTC가 직접 연결된 구조이므로 서버만으로 변조된 두 클라이언트의 미디어 송수신까지 강제로 끊을 수는 없다.

정지 대상의 WebSocket은 [8번](08-account.md#세션이-끝날-때)대로 4401로 닫는다. 상대방 이벤트 전달 성공을 정지 완료 조건으로 삼지 않는다. 재접속 시 목록을 다시 조회한다.

## 정지 계정의 인증과 탈퇴

- 세션이 삭제됐으므로 기존 토큰의 보호 API는 401 `UNAUTHORIZED`, 갱신은 401 `INVALID_REFRESH_TOKEN`이다.
- 비밀번호 확인이나 카카오 소유 확인에 성공한 정지 계정의 로그인·연결은 403 `ACCOUNT_SUSPENDED`다. 새 세션을 만들지 않는다.
- 정지 계정의 비밀번호 재설정은 비밀번호를 바꾸지 않고 403 `ACCOUNT_SUSPENDED`를 돌려준다.
- 잘못된 비밀번호나 카카오 코드는 기존 오류를 우선한다. 확인되지 않은 요청으로 정지 여부를 알려주지 않는다.

정지 계정도 탈퇴할 수 있어야 한다. 기존 세션을 되살리지 않고 8번의 탈퇴 API에 다음 입력 분기를 추가한다.

```json
{
  "password": null,
  "verificationToken": "Yk3f..."
}
```

`POST /users/me/withdraw`에 Bearer 토큰이 없을 때는 `WITHDRAW` 인증 토큰으로 확인한 이메일의 **정지 계정만** 탈퇴할 수 있다. 비밀번호만으로는 사용할 수 없다. 탈퇴하면 [재가입 차단](#재가입-차단)이 남는다. 정상 계정이면 401 `UNAUTHORIZED`, 인증 토큰이 잘못됐으면 400 `INVALID_VERIFICATION`이다. 관리자 계정에는 적용하지 않는다.

로그인된 정상 계정의 기존 탈퇴 흐름은 [8번](08-account.md#post-usersmewithdraw)을 따른다. 정지 계정 화면에서는 이메일 인증 후 탈퇴하는 방법과, 탈퇴해도 1년 동안 다시 가입할 수 없음을 안내한다.

## 문의

### POST /inquiries

```json
{ "title": "통화 기록이 보이지 않아요", "content": "어제 통화한 기록을 확인하고 싶습니다." }
```

| 필드 | 조건 |
|---|---|
| `title` | 앞뒤 공백을 뺀 1~100자 |
| `content` | 앞뒤 공백을 뺀 1~5000자 |

응답 201은 문의 상세 형식이다. 첨부 파일과 비로그인 문의는 없다. 답변을 기다리는 내 문의가 5건이면 429 `TOO_MANY_REQUESTS`다.

### 문의 조회

내 문의 목록과 관리자 목록은 같은 항목 형식을 사용한다. `status=OPEN|ANSWERED`, `size`, `cursor`를 선택해서 보낸다. 사용자 목록은 본인 작성 건만 반환한다.

```json
{
  "id": 2001,
  "author": { "id": 1, "name": "김회원" },
  "title": "통화 기록이 보이지 않아요",
  "content": "어제 통화한 기록을 확인하고 싶습니다.",
  "status": "OPEN",
  "answer": null,
  "answeredAt": null,
  "createdAt": "2026-12-23T06:00:00Z"
}
```

목록은 공통 목록 형식이다. 다른 사람의 문의 상세를 조회하면 404다.

### POST /admin/inquiries/{inquiryId}/answer

```json
{ "answer": "연결에 실패한 통화는 지난 통화 목록에 나오지 않습니다." }
```

`answer`는 앞뒤 공백을 뺀 1~5000자 필수다. `OPEN → ANSWERED`로 바꾼다. 이미 답변했으면 409 `INVALID_STATE`다. 응답 200은 변경된 문의 상세다.

답변은 한 번만 저장한다. 수정·추가 답변은 없다. 작성자는 내 문의에서 확인하며 이메일·푸시 알림은 보내지 않는다.

## 탈퇴 시 신고·문의·감사 로그

[8번의 삭제 대상](08-account.md#post-usersmewithdraw)에 다음을 더한다.

| 대상 | 처리 |
|---|---|
| 신고한 사람이 탈퇴 | 그 사람이 쓴 신고를 모두 삭제. 아래처럼 남겨 둔 신고도 포함 |
| 신고당한 사람이 탈퇴 | `RESOLVED` 신고는 삭제. `OPEN` 신고는 아래처럼 남긴다 |
| 문의 | 작성한 문의와 관리자 답변 삭제 |
| 경고·정지 정보 | 사용자와 함께 삭제. 정지 상태였으면 재가입 차단만 남긴다 |
| 관련 감사 로그 | 그 사용자와 지워지는 신고·문의에 대한 로그 삭제 |
| 구글 폼 | 8번의 `FORM_DELETE`를 따른다 |

### 처리 중인 신고 남기기

탈퇴 트랜잭션에서 대화와 통화를 지우기 전에, 그 사람이 신고당한 `OPEN` 신고마다 다음을 한다.

1. 신고에 상대 이름과 역할, 이메일·카카오 해시를 복사한다.
2. 채팅 신고면 메시지의 글, 보낸 사람의 역할, 시각을 복사한다. 통화 신고면 통화 시각을 복사한다. **영상, 측정 결과, 통증 기록은 복사하지 않고** 영상은 파일 이름만 남긴다.
3. `target_user_id`, `thread_id`, `call_id`를 `null`로 바꾸고 `target_withdrawn_at`을 적는다.

- 신고 상세의 `target`은 `{ "id": null, "name": "박코치" }`, `targetAccountStatus`는 `WITHDRAWN`이고 `threadId`는 `null`이다. 메시지와 통화 시각은 복사본에서 보여준다. 메시지의 `video`는 `id`, `durationMs`, `url`, `urlExpiresAt`이 `null`이다.
- 처리하면 결과를 응답한 뒤 신고와 복사본을 지운다. `DISMISS`는 그대로 끝내고, `SUSPEND`는 재가입 차단을 만든다. 탈퇴한 사람에게는 알릴 수 없으므로 `WARN`은 409 `INVALID_STATE`다.
- 탈퇴한 지 90일이 지나도 처리하지 않으면 자동으로 지운다. 신고 목록에서 탈퇴한 사람의 신고를 구분해 먼저 처리한다.

### 재가입 차단

- 정지된 사람이 탈퇴하거나, 탈퇴한 사람의 신고를 `SUSPEND`로 처리하면 만든다. 기간은 그때부터 1년이다.
- 이메일 해시와, 카카오가 연결돼 있었으면 카카오 회원번호 해시를 저장한다. 값은 `HMAC-SHA256(BAN_HASH_SECRET, 종류:값)`이다. 원문, 이름, 정지 사유는 남기지 않는다.
- 차단된 이메일이나 카카오로 `/auth/signup`, `/auth/kakao/signup`을 부르면 403 `ACCOUNT_SUSPENDED`다. `/auth/kakao`도 연결된 계정이 없고 카카오 회원번호나 이메일이 차단됐으면 같다. 이메일이나 카카오의 주인임을 확인한 뒤에만 알려준다.
- 1년이 지나면 지운다. 그 전에 풀어야 하면 운영자가 서버에서 해당 해시를 지운다.

## 구글 폼 삭제 작업

### GET /admin/cleanup-jobs

`kind=FORM_DELETE`만 허용한다. 생략해도 같은 종류만 반환한다. `size`, `cursor`는 공통 규칙이고 `createdAt ASC, id ASC`로 정렬한다.

```json
{
  "items": [
    {
      "id": 3001,
      "kind": "FORM_DELETE",
      "applicationCode": "A7K2M9P4Q8",
      "createdAt": "2026-12-23T06:00:00Z",
      "dueAt": "2026-12-30T06:00:00Z",
      "overdue": false
    }
  ],
  "nextCursor": null
}
```

`dueAt`은 탈퇴 시각부터 7일이다. `overdue`는 현재 시각이 `dueAt`을 넘었는지 계산한다. 회원 이름·이메일·자격 파일 내용은 작업에 남기지 않는다.

담당자는 코드에 해당하는 **모든 재제출 응답**, 연결된 시트 사본, 폼 첨부 파일과 휴지통을 확인해 삭제한다. 제출 기록이 없으면 그 사실을 확인하고 완료한다.

### POST /admin/cleanup-jobs/{jobId}/complete

```json
{ "result": "DELETED" }
```

| `result` | 의미 |
|---|---|
| `DELETED` | 해당 코드의 응답·사본·첨부 파일 삭제를 확인함 |
| `NOT_FOUND` | 해당 코드의 제출 자료가 없음을 확인함 |

응답 204. 서버가 외부 삭제를 검증하는 API는 아니며 담당자의 확인을 기록한다. 다른 종류의 작업이면 409 `INVALID_JOB_KIND`다.

완료하면 작업과 신청 코드를 삭제한다. 이미 없는 ID는 204로 처리한다. 감사 로그에는 `FORM_DELETE_COMPLETED`, 처리 관리자, 시각, `result`만 남기고 작업 ID·신청 코드·탈퇴 사용자 연결은 남기지 않는다.

## 오류

에러 본문은 [공통 규칙](00-common.md#에러-응답)을 따른다.

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 필수값·길이·enum·커서 형식 오류 |
| 400 | `INVALID_VERIFICATION` | 정지 계정 탈퇴 인증 실패 |
| 401 | `INVALID_CREDENTIALS` | 관리자 로그인 실패 |
| 401 | `UNAUTHORIZED` | 세션 없음·만료, 정지 후 기존 접근 토큰 사용 |
| 401 | `INVALID_REFRESH_TOKEN` | 세션 삭제·만료 후 갱신 |
| 403 | `FORBIDDEN` | 관리자 권한 없음, 관리자가 일반 사용자 API 사용 |
| 403 | `ACCOUNT_SUSPENDED` | 신원이 확인된 정지 계정에 로그인 세션 발급 시도 |
| 404 | `NOT_FOUND` | 대상 없음, 신고 근거의 참여자 아님, 다른 사람의 문의 |
| 409 | `INVALID_STATE` | 승인 전이 불가, 신고 처리 완료, 문의 답변 완료, 정상 계정 정지 해제 |
| 409 | `REPORT_NOT_ALLOWED` | 연결되지 않은 통화 |
| 409 | `REPORT_ALREADY_EXISTS` | 같은 근거로 다른 내용의 중복 신고 |
| 403 | `ACCOUNT_SUSPENDED` | 차단된 이메일·카카오로 가입 시도 |
| 409 | `REPORT_NOT_CHAT` | 통화 신고에서 메시지 조회 |
| 409 | `INVALID_JOB_KIND` | 폼 삭제가 아닌 작업 완료 요청 |
| 429 | `TOO_MANY_REQUESTS` | 로그인 실패 제한, 답변 대기 문의 5건 |

변경 응답을 받지 못했거나 409를 받으면 다시 조회한다.

## 테이블

8번에 정의된 테이블은 그대로 사용하고 다음만 추가·변경한다. 모든 enum은 문자열이며 시각은 `timestamptz`다.

### users 변경

| 컬럼 | 타입 | 설명 |
|---|---|---|
| role | varchar(20) | `ADMIN` 추가 |
| account_status | varchar(20) NOT NULL | 기본 `ACTIVE`, 또는 `SUSPENDED` |
| suspended_at | timestamptz NULL | 정지 시각. 해제 시 삭제 |
| suspension_reason | varchar(500) NULL | 정지 사유. 해제 시 삭제 |
| warning_reason | varchar(500) NULL | 최신 경고 |
| warned_at | timestamptz NULL | 최신 경고 시각 |

관리자는 `password_hash NOT NULL`, `kakao_id IS NULL`, `account_status=ACTIVE`여야 한다. 기존 로그인 수단 CHECK와 별도로 조건을 추가한다.

### trainer_profiles 변경

8번의 승인 컬럼에 다음을 더한다.

| 컬럼 | 타입 | 설명 |
|---|---|---|
| approval_updated_at | timestamptz NULL | 마지막 승인 상태 변경 |
| approval_updated_by | bigint NULL FK → users.id | 처리 관리자 |

`REJECTED`일 때만 `rejection_reason`이 있고 그 밖에는 `NULL`인 CHECK를 둔다.

### reports

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| reporter_id | bigint FK → users.id | |
| target_user_id | bigint NULL FK → users.id | 신고자와 달라야 함. 탈퇴하면 `null` |
| thread_id | bigint NULL FK → feedback_threads.id | |
| call_id | bigint NULL FK → calls.id | `target_withdrawn_at`이 없으면 두 근거 중 정확히 하나, 있으면 둘 다 `null` |
| target_withdrawn_at | timestamptz NULL | 신고당한 사람이 탈퇴한 시각 |
| target_name, target_role | varchar(50) NULL, varchar(20) NULL | 탈퇴할 때 복사 |
| target_email_hash, target_kakao_hash | varchar(64) NULL | 탈퇴할 때 저장. 재가입 차단에 쓴다 |
| evidence | jsonb NULL | 탈퇴할 때 복사한 메시지나 통화 시각 |
| reason | varchar(30) | 신고 사유 |
| description | varchar(2000) NULL | |
| status | varchar(20) | `OPEN`, `RESOLVED` |
| action | varchar(20) NULL | 처리 조치 |
| resolution_reason | varchar(500) NULL | |
| resolved_by | bigint NULL FK → users.id | |
| resolved_at | timestamptz NULL | |
| created_at | timestamptz | |

`(reporter_id, target_user_id, thread_id)`와 `(reporter_id, target_user_id, call_id)`에 각각 근거가 NULL이 아닌 행의 UNIQUE 인덱스를 둔다. 상태와 처리 필드의 NULL 여부를 CHECK로 맞춘다. `(status, created_at DESC, id DESC)`, `target_user_id`에 인덱스를 둔다.

### signup_bans

| 컬럼 | 타입 | 설명 |
|---|---|---|
| kind | varchar(10) | `EMAIL`, `KAKAO`. (kind, value_hash) PK |
| value_hash | varchar(64) | |
| expires_at | timestamptz | 만든 때부터 1년. 이미 있으면 늦은 쪽으로 바꾼다 |

환경 변수 `BAN_HASH_SECRET`(32바이트 이상)을 추가한다. 바꾸면 기존 차단이 풀리므로 `AUTH_CODE_SECRET`과 따로 둔다.

### inquiries

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| author_id | bigint FK → users.id | |
| title, content | varchar(100), varchar(5000) | |
| status | varchar(20) | `OPEN`, `ANSWERED` |
| answer | varchar(5000) NULL | |
| answered_by | bigint NULL FK → users.id | |
| answered_at | timestamptz NULL | |
| created_at | timestamptz | |

`(author_id, created_at DESC, id DESC)`, `(status, created_at DESC, id DESC)` 인덱스를 둔다. 답변 상태와 답변 필드의 NULL 여부를 CHECK로 맞춘다.

### admin_audit_logs

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| actor_id | bigint FK → users.id | 관리자 |
| action | varchar(50) | 조회·승인·신고 처리·정지 해제·답변·폼 삭제 완료 |
| target_type | varchar(30) NULL | 대상 종류 |
| target_id | bigint NULL | 대상 ID. 폼 삭제 완료는 NULL |
| before_state, after_state | varchar(30) NULL | 상태 변경만 |
| reason | varchar(500) NULL | 관리자 조치 사유. 문의 답변은 복사하지 않음 |
| result | varchar(30) | `SUCCESS`, 폼 삭제는 완료 결과 |
| created_at | timestamptz | |

`target_type`은 `USER`, `REPORT`, `INQUIRY`다. 탈퇴할 때는 그 사용자와, 함께 지우는 신고·문의를 대상으로 한 로그를 지운다. 메시지·문의 본문, 분석, 영상, 토큰은 로그에 복사하지 않는다. `(target_type, target_id)` 인덱스를 둔다.

### 기존 테이블 보완

| 대상 | 변경 |
|---|---|
| `feedback_threads.close_reason` | `ADMIN_ENDED` 추가. `CLOSED`로 끝날 때만 기록한다 |
| `calls.end_reason` | `ADMIN_ENDED` 추가 |
| `cleanup_jobs` | `created_at timestamptz NOT NULL` 추가. `dueAt`은 계산 |
| `auth_sessions.expires_at` | 관리자 세션은 로그인 시 8시간으로 고정 |

## 구현 메모 (Spring Boot)

- `Role.java`에 `ADMIN`을 추가한다. 가입 DTO는 `Role` 전체를 허용하지 않고 `MEMBER`, `TRAINER`만 검사한다.
- `SecurityConfig`에서 공개 `/admin/auth/login`을 `/admin/**` 관리자 제한보다 먼저 둔다. `/admin/**`는 `hasRole("ADMIN")`이다.
- 정지 계정 탈퇴 분기를 위해 `/users/me/withdraw`는 필터에서 통과시키되 서비스가 기존 로그인 또는 `WITHDRAW` 토큰을 반드시 검증한다.
- 일반 API의 `.authenticated()`만으로 관리자 접근을 허용하지 않는다. 회원·트레이너 역할을 명시하고 분석 상세·통증·채팅·통화 서비스에도 참여자 검사를 유지한다. 관리자 전용 증거 DTO와 조회 경로를 분리한다.
- 요청마다 세션, DB 사용자 역할·상태를 확인한다. JWT 역할만 믿지 않는다. WebSocket 메시지도 상태를 확인한다.
- 승인 취소·정지·탈퇴·매칭·수락·메시지 쓰기는 `CallLock → 관련 사용자 ID 오름차순 → 대화·요청·신고 등 대상 행` 순서로 잠근다. 사용자 상태를 확인한 잠금은 쓰기 완료까지 유지한다.
- 신고 생성은 양쪽 사용자와 근거 행을 잠그고 검사한다. UNIQUE 충돌도 중복 신고 규칙대로 처리한다.
- 관리자 변경은 대상 행을 잠그고 상태 확인, 상태 변경, 감사 로그를 같은 트랜잭션으로 저장한다. 실패하면 함께 롤백한다.
- 신고 상세와 신고 대화의 메시지를 조회할 때도 감사 로그를 저장한 뒤 응답한다. 저장에 실패하면 내용을 돌려주지 않는다. 목록 조회는 기록하지 않는다.
- 탈퇴는 처리 중인 신고의 복사본을 가장 먼저 만든다. 삭제 순서에는 관련 감사 로그 → 신고 → 문의를 기존 대화·통화·사용자 삭제보다 먼저 추가한다. 신고 생성·처리·감사 기록도 같은 사용자 잠금으로 탈퇴와 직렬화한다.
- 파일·카카오·폼 뒤처리는 [8번](08-account.md#구현-메모-spring-boot)을 재사용한다. 폼 완료는 작업 행을 잠그고 삭제한다.
- 커밋 후 이벤트 전송이 실패해도 DB 변경을 되돌리지 않는다. 재접속·화면 진입 시 REST로 상태를 갱신한다.
- 90일이 지난 탈퇴자 신고와 기간이 끝난 재가입 차단은 매일 지운다. 감사 로그는 매일 90일이 지난 행을 삭제한다. 접근 로그에 응답 본문·신청 코드·증거 URL 쿼리를 남기지 않는다.
- 기존 Flyway 파일을 수정하지 않고 후속 마이그레이션으로 적용한다. 8번의 계정·세션 변경이 먼저 필요하다.

## 넣지 않는 것

결제·환불, Apple 로그인, 관리자 공개 가입, 관리자별 세부 권한, 신고 첨부 업로드, 통화 녹화·녹음, 전체 사용자 대화 검색, 분석·통증 기록 열람, 자동 제재, 기간제 정지, 신고 이의신청 API, 문의 답변 수정, 이메일·푸시 알림, 구글 폼 자동 수집·삭제.

## 완료 확인

- [ ] 일반 가입·카카오·비밀번호 재설정으로 관리자 계정이나 세션을 만들 수 없음
- [ ] 관리자 세션은 갱신해도 최초 로그인부터 8시간 뒤 만료됨
- [ ] 회원·트레이너는 관리자 API에 403, 관리자는 일반 분석·통증 API에 접근할 수 없음
- [ ] 신청 코드로 계정을 찾고 허용된 승인 전이만 실행됨
- [ ] 두 관리자가 같은 신고나 신청을 동시에 처리하면 한 명만 성공하고 나머지는 409
- [ ] 승인 취소 시 채팅·통화·요청·배정이 정리되고 자동 매칭이 다음 후보로 이어짐
- [ ] 정지 직후 모든 세션과 WebSocket이 끝나고 로그인·갱신·카카오로 재진입할 수 없음
- [ ] 정지와 로그인·수락·메시지 전송이 겹쳐도 정지 뒤 새 세션·서비스가 생기지 않음
- [ ] 통화 상대가 종료 이벤트를 받아 미디어를 닫고 대상 트레이너가 다시 `AVAILABLE`이 되지 않음
- [ ] 정지 해제·재승인으로 이전 세션·서비스가 복구되지 않음
- [ ] 함께 채팅했거나 연결된 통화를 한 상대만 신고할 수 있고 동시 중복 신고가 하나로 처리됨
- [ ] 관리자에게 신고 대화 영상만 제공되고 분석·통증 데이터가 응답에 포함되지 않음
- [ ] 신고 대화를 열람하면 감사 로그가 남음
- [ ] 문의는 작성자만 읽고 관리자 답변은 한 번만 저장됨
- [ ] 신고한 사람이 탈퇴하면 신고가 지워짐
- [ ] 신고당한 사람이 탈퇴해도 처리 중인 신고는 메시지 글과 함께 볼 수 있고, 처리하거나 90일이 지나면 지워짐
- [ ] 정지 계정도 이메일 인증 후 탈퇴할 수 있고, 1년 동안 같은 이메일이나 카카오로 가입하면 403 `ACCOUNT_SUSPENDED`
- [ ] `FORM_DELETE`가 탈퇴 시 생성되고 7일 기한·초과 여부가 표시됨
- [ ] 폼 삭제 완료 시 신청 코드와 작업이 없어지고 다른 종류의 작업은 완료할 수 없음
