# API 11. 크레딧: 충전·사용·환불·트레이너 적립

회원이 크레딧을 충전해 통화와 피드백 채팅에 쓰고, 트레이너에게 쌓이는 기능이다. **초안이며 아직 구현되지 않았다.** 화면은 체험 모드로 먼저 만들었고, 이 문서는 그 화면이 서버와 연결될 때 필요한 API다.

> **기존 결정과 다른 점:** [요구사항 7절](../requirements.md)과 [6번](06-trainer-profile.md)은 결제를 제외하고 가격을 안내용으로만 쓴다. 이 문서를 받아들이면 그 결정을 바꿔야 한다. 실제 돈은 받지 않고 **시험 충전**만 다룬다.

아래 주소 앞에는 `/api/v1`이 붙는다. 주소, 오류, 커서는 [공통 규칙](00-common.md)을 따른다.

| 메서드 | 주소 | 설명 | 권한 |
|---|---|---|---|
| GET | `/credits` | 남은 크레딧 | 회원 |
| GET | `/credits/entries` | 충전·사용 이력 | 회원 |
| POST | `/credits/charges` | 시험 충전 | 회원 |
| GET | `/trainers/me/earnings` | 모은 크레딧과 받을 크레딧 | 트레이너 |
| GET | `/trainers/me/earnings/entries` | 적립 이력 | 트레이너 |

크레딧을 쓰거나 돌려주는 API는 따로 없다. 기존 [채팅](03-feedback-chat.md)과 [통화](04-call-request.md) API가 처리할 때 서버가 함께 한다.

## 규칙

| 항목 | 규칙 |
|---|---|
| 단위 | 1크레딧 = 100원. 보너스는 없다 |
| 충전 | 50, 100, 300, 500크레딧 중 하나 |
| 가격 | 6번의 `callPrice`, `feedbackPrice`는 지금처럼 **원**으로 주고받는다. 화면이 100으로 나눠 크레딧으로 보여준다. 100의 배수가 아닌 기존 가격은 올림한다 |
| 무료 | 가격이 `null`이면 무료다. 크레딧 기록을 만들지 않는다 |
| 가격 고정 | 요청할 때의 크레딧으로 고정한다. 트레이너가 나중에 가격을 바꿔도 이미 한 요청은 그대로다 |
| 트레이너 몫 | 회원이 쓴 크레딧 전부. 수수료는 없다 |
| 유효 기간 | 없다 |

### 상태 `status`

| 값 | 의미 | 회원 잔액 | 트레이너 |
|---|---|---|---|
| `HELD` | 요청에 묶어 둠 | 빠져 있음 | 아직 쌓이지 않음 |
| `DONE` | 확정됨 | 빠져 있음 | 쌓임 |
| `REFUNDED` | 돌려줌 | 돌아옴 | 쌓이지 않음 |

`HELD → DONE`과 `HELD → REFUNDED`만 가능하다. `DONE`과 `REFUNDED`는 바뀌지 않는다. 충전 기록은 처음부터 `DONE`이다.

### 언제 바뀌나

**피드백 채팅** (`kind: CHAT`)

| 일어난 일 | 결과 |
|---|---|
| `POST /feedback-threads`로 대화를 만듦 | `HELD` |
| 회원이 질문을 더 보냄 | 그대로. 더 받지 않는다 |
| 트레이너가 **첫 답변**을 보냄 | `DONE` |
| 답변을 하나도 받지 못하고 끝남(거절, 취소, 회원의 직접 종료, 운영자 종료) | `REFUNDED` |
| 답변을 받은 뒤 끝남 | `DONE` 그대로. 남은 횟수만큼 돌려주지 않는다 |

**영상통화** (`kind: CALL`)

| 일어난 일 | 결과 |
|---|---|
| `POST /call-requests`로 요청함 | `HELD` |
| 통화가 만들어짐(`ACCEPTED`, `CONNECTING`) | `HELD` 그대로 |
| 통화가 연결됨(`IN_PROGRESS`, `connectedAt` 기록) | `DONE` |
| 요청이 `DECLINED`, `CANCELED`, `TIMED_OUT`, `EXPIRED`로 끝남 | `REFUNDED` |
| 연결하지 못하고 `FAILED`로 끝남 | `REFUNDED` |
| 연결된 뒤 일찍 끊음 | `DONE` 그대로 |

코치 지정에서 회원이 5분 안에 응하지 않아 `WAITING`으로 돌아가는 것은 끝난 게 아니므로 `HELD` 그대로다.

### 바로 매칭의 크레딧

누가 받을지 모르므로 화면에 보여준 **최대 금액**을 묶고, 정해진 트레이너의 가격만 쓴다.

1. 화면은 `GET /trainers?callStatus=AVAILABLE`(종목을 골랐으면 `exercise`도)에서 가장 비싼 `callPrice`를 크레딧으로 바꿔 "최대 180크레딧"으로 보여주고, 그 값을 `credits`로 보낸다.
2. 서버는 `credits`만큼 묶고, 가격이 **그 이하인 트레이너에게만** 배정한다. 매칭 도중에 더 비싼 트레이너가 접속해도 회원이 본 금액을 넘지 않는다.
3. 배정할 때의 트레이너 가격을 배정에 적어 둔다. 트레이너가 수락하면 묶은 크레딧을 그 값으로 줄이고 차액을 바로 돌려준다. 무료인 트레이너가 수락하면 전액을 돌려주고 `REFUNDED`로 끝낸다.
4. 처음부터 후보가 없으면 크레딧을 묶지 않고 `TIMED_OUT`이 된다.

## 요청 API에 더하는 것

`POST /feedback-threads`와 `POST /call-requests`의 요청에 `credits`를 더한다.

```json
{ "mode": "DIRECT", "trainerId": 10, "analysisId": 501, "message": "스쿼트 자세를 봐주세요.", "credits": 180 }
```

| 요청 | `credits` 조건 |
|---|---|
| 채팅, `DIRECT` | 필수, 0 이상 정수. 화면에 보여준 가격. **지금 가격과 다르면 409 `PRICE_CHANGED`**. 회원이 못 본 금액이 빠져나가지 않게 한다 |
| `AUTO` | 필수, 0~10000 정수. 묶을 최대 금액. 0이면 무료인 트레이너에게만 배정한다 |

| 상태 | code | 상황 |
|---|---|---|
| 409 | `PRICE_CHANGED` | 트레이너가 가격을 바꿈. 프로필을 다시 불러와 새 금액을 보여준다 |
| 409 | `NOT_ENOUGH_CREDIT` | 크레딧이 모자람. `GET /credits`를 다시 불러와 충전을 안내한다 |

- 검사 순서는 재전송(`clientMessageId`) → 기존 409(`THREAD_ALREADY_OPEN`, `REQUEST_ALREADY_OPEN`, `CALL_ALREADY_ACTIVE`) → `PRICE_CHANGED` → `NOT_ENOUGH_CREDIT`이다. 재전송은 기존 대화를 돌려주고 크레딧을 다시 빼지 않는다.
- 요청 저장과 크레딧 차감은 한 트랜잭션이다. 하나라도 실패하면 둘 다 남지 않는다.
- `credits`가 없는 이전 화면은 400이 되므로 서버와 프론트를 함께 배포한다.

## 응답에 더하는 것

채팅의 목록·상세([3번](03-feedback-chat.md))와 통화 요청의 목록·상세([4번](04-call-request.md))에 `payment`를 더한다. 메시지 보내기 응답의 `thread`와 WebSocket의 `THREAD_UPDATED`, `CALL_REQUEST_UPDATED`에도 들어간다.

```json
{ "payment": { "credits": 180, "status": "HELD" } }
```

무료 요청이나 이 기능 전에 만든 요청은 `null`이다. 화면은 이 값으로 "180크레딧을 돌려받아요", "돌려받았어요"를 보여준다.

## GET /credits

응답 200
```json
{ "balance": 320 }
```

위쪽 메뉴와 마이페이지에 쓴다. 묶어 둔 크레딧은 이미 빠진 값이다. 충전한 적이 없으면 0이다.

## GET /credits/entries

`size`, `cursor`는 공통 규칙이다. `createdAt` 내림차순, 같으면 `id` 내림차순이다.

응답 200
```json
{
  "items": [
    {
      "id": 5003,
      "kind": "CALL",
      "status": "REFUNDED",
      "credits": 180,
      "trainer": { "id": 10, "name": "박코치" },
      "threadId": null,
      "callRequestId": 801,
      "createdAt": "2026-12-24T05:10:00Z"
    },
    {
      "id": 5001,
      "kind": "CHARGE",
      "status": "DONE",
      "credits": 500,
      "trainer": null,
      "threadId": null,
      "callRequestId": null,
      "createdAt": "2026-12-24T05:00:00Z"
    }
  ],
  "nextCursor": null
}
```

- 요청 하나가 기록 하나다. 환불은 새 기록을 만들지 않고 `status`만 바꾼다.
- `credits`는 항상 양수다. `CHARGE`는 더하기, `CALL`과 `CHAT`은 빼기로 보여준다.
- `trainer`는 `CHARGE`, 매칭할 트레이너가 정해지기 전의 `AUTO`, 탈퇴한 트레이너일 때 `null`이다.
- 잔액 = 충전 합계 − `HELD`와 `DONE`인 사용 합계

## POST /credits/charges

```json
{ "clientChargeId": "0c6f2d1e-52a4-4a0c-8a53-5b9d7e7f1c22", "credits": 300 }
```

| 필드 | 조건 |
|---|---|
| `clientChargeId` | 필수, UUID. '결제하기'를 누를 때 하나 만들고, 응답을 못 받아 다시 보낼 때 같은 값을 쓴다 |
| `credits` | 필수. 50, 100, 300, 500 중 하나 |

응답 201. 같은 `clientChargeId`로 다시 보내면 더 충전하지 않고 기존 기록을 200으로 돌려준다.
```json
{
  "entry": { "id": 5001, "kind": "CHARGE", "status": "DONE", "credits": 300, "trainer": null, "threadId": null, "callRequestId": null, "createdAt": "2026-12-24T05:00:00Z" },
  "balance": 620
}
```

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 조건에 맞지 않음. 같은 `clientChargeId`에 다른 `credits`를 보낸 경우도 같다 |
| 403 | `CHARGE_DISABLED` | 서버에서 시험 충전을 껐음 |

- **돈을 받지 않고 크레딧을 준다.** 환경 변수 `CREDIT_TEST_CHARGE_ENABLED`가 `true`일 때만 동작하고 기본값은 `false`다. 시연 서버에서만 켠다.
- 화면의 결제 방법 선택과 '결제 실패 화면 보기'는 흉내이므로 서버로 보내지 않는다. 카드 번호 같은 결제 정보는 받지 않는다.

## GET /trainers/me/earnings

응답 200
```json
{ "total": 420, "pending": 100 }
```

- `total`: 나에게 쌓인(`DONE`) 크레딧의 합
- `pending`: 내가 수락했지만 아직 첫 답변을 보내지 않은 채팅(`HELD`이고 대화가 `WAITING_ANSWER`)의 합. 수락하기 전 요청과 통화는 넣지 않는다

## GET /trainers/me/earnings/entries

`total`과 `pending`에 들어가는 기록만 나온다. `size`, `cursor`는 공통 규칙이다. `occurredAt` 내림차순, 같으면 `id` 내림차순이다.

```json
{
  "items": [
    { "id": 5002, "kind": "CHAT", "status": "HELD", "credits": 100, "member": { "id": 1, "name": "김회원" }, "occurredAt": "2026-12-24T05:05:00Z" },
    { "id": 4990, "kind": "CALL", "status": "DONE", "credits": 160, "member": { "id": 2, "name": "이회원" }, "occurredAt": "2026-12-23T09:00:46Z" }
  ],
  "nextCursor": null
}
```

- `occurredAt`: `DONE`이면 쌓인 시각, `HELD`면 요청받은 시각이다. 첫 답변을 보내면 위로 올라가므로 그때는 첫 쪽부터 다시 불러온다.
- `member`는 탈퇴한 회원이면 `null`이다.
- 모은 크레딧을 돈으로 바꾸는 기능은 없다.

## 트레이너 프로필(6번) 변경

`PUT /trainers/me`의 `callPrice`, `feedbackPrice`는 1,000~1,000,000이면서 **100의 배수**여야 한다. 아니면 400 `INVALID_INPUT`이다. 화면은 크레딧(10~10,000)으로 입력받아 100을 곱해 보낸다. `null`의 뜻은 '표시하지 않음'에서 **'무료'** 로 바뀐다.

## WebSocket

[4번](04-call-request.md#websocket)의 연결을 쓴다. 상대의 거절이나 만료처럼 내가 누르지 않아도 값이 바뀌기 때문에 필요하다.

| `type` | 받는 사람 | `data` |
|---|---|---|
| `CREDIT_UPDATED` | 회원 | `{ "balance": 320 }` |
| `EARNINGS_UPDATED` | 트레이너 | `{ "total": 420, "pending": 100 }` |

## 탈퇴·정지·승인 취소

- **회원 탈퇴:** 묶인 크레딧과 남은 크레딧은 사라진다. 탈퇴 화면에서 알린다. 충전과 환불 기록은 지우고, 트레이너에게 쌓인 `DONE` 기록은 회원과 대화·요청 연결을 `null`로 바꿔 금액만 남긴다.
- **트레이너 탈퇴:** `HELD`는 회원에게 돌려준다. 회원의 이력에는 트레이너 연결만 `null`로 바꿔 남긴다.
- **정지, 승인 취소([9번](09-admin.md#승인-취소정지의-진행-중-작업-처리)):** 요청, 대화, 통화를 끝내면 위의 '언제 바뀌나'대로 `HELD`를 돌려준다. 남은 크레딧은 그대로 두고, 정지를 풀면 다시 쓸 수 있다.

## 화면별 API

| 화면·동작 | API |
|---|---|
| 위쪽 메뉴의 내 크레딧 | `GET /credits`, `CREDIT_UPDATED` |
| 마이페이지의 사용 이력 | `GET /credits/entries` |
| 크레딧 충전 창 | `POST /credits/charges` |
| 요청 창의 "180크레딧을 써요", 부족 안내 | `GET /credits`와 트레이너 가격으로 화면이 계산 |
| 통화 요청, 바로 매칭, 첫 질문 보내기 | `POST /call-requests`, `POST /feedback-threads`에 `credits` |
| 트레이너의 모은 크레딧 | `GET /trainers/me/earnings`, `GET /trainers/me/earnings/entries`, `EARNINGS_UPDATED` |
| 트레이너의 가격 설정 | `PUT /trainers/me` |

## 테이블

**credit_wallets**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| member_id | bigint PK, FK → users.id | 회원만. 처음 충전할 때 만든다 |
| balance | bigint NOT NULL, 기본 0 | CHECK 0 이상 |

**credit_entries**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| kind | varchar(10) | `CHARGE`, `CALL`, `CHAT` |
| status | varchar(10) | `HELD`, `DONE`, `REFUNDED` |
| credits | int | CHECK 1 이상 |
| member_id | bigint NULL, FK → users.id | 탈퇴하면 `null` |
| trainer_id | bigint NULL, FK → users.id | |
| thread_id | bigint NULL UNIQUE, FK → feedback_threads.id | |
| call_request_id | bigint NULL UNIQUE, FK → call_requests.id | |
| client_charge_id | uuid NULL | (member_id, client_charge_id) UNIQUE |
| created_at | timestamptz | (member_id, created_at desc, id desc) 인덱스 |
| settled_at | timestamptz NULL | `DONE`이 된 시각. (trainer_id, status) 인덱스 |
| refunded_at | timestamptz NULL | |

**call_assignments** 추가: `credits int NOT NULL, 기본 0`. 배정할 때의 트레이너 가격이다.

## 구현 메모 (Spring Boot)

- 차감은 지갑 행을 잠그고(`PESSIMISTIC_WRITE`) 잔액을 확인한 뒤 뺀다. 그래야 동시에 두 번 요청해도 잔액이 음수가 되지 않는다.
- 지갑은 [9번의 잠금 순서](09-admin.md#구현-메모-spring-boot)(`CallLock` → 사용자 → 대화·요청) **다음에** 잠근다. 여러 지갑을 잠글 때는 회원 ID가 작은 순서다.
- 확정과 환불은 `UPDATE ... WHERE id = ? AND status = 'HELD'`로 하고, 바뀐 행이 있을 때만 잔액을 더한다. 취소와 만료가 겹쳐도 두 번 돌려주지 않는다.
- 요청이나 대화를 끝내는 곳이 여러 군데(회원, 트레이너, 스케줄러, 관리자, 탈퇴)이므로, 상태를 바꾸는 공통 코드에서 크레딧도 함께 처리한다.
- `DONE`은 통화가 `IN_PROGRESS`로 바뀌는 트랜잭션, 첫 답변을 저장하는 트랜잭션에서 함께 처리한다.
- WebSocket 이벤트는 커밋한 뒤 보낸다.

## 팀에서 정할 것

| # | 질문 | 이 문서에 적용한 가정 |
|---|---|---|
| 1 | 결제를 이번 범위에 넣을까? | 시험 충전만 넣는다. 받아들이면 요구사항 7절, 6번, README의 '결제 제외'를 고친다 |
| 2 | 서비스 수수료를 받을까? | 받지 않는다 |
| 3 | 답변을 일부만 받고 끝나면 일부를 돌려줄까? | 돌려주지 않는다 |
| 4 | 회원이 탈퇴해도 트레이너의 적립 금액을 남길까? | 누구인지 모르게 하고 금액만 남긴다. 8번의 '모두 지운다'에 예외를 더해야 한다 |

## 넣지 않는 것

실제 결제, 충전 취소, 트레이너 정산과 출금, 관리자의 크레딧 지급·회수, 유효 기간, 쿠폰.

실제 돈을 받으려면 결제사 계약과 사업자 등록이 필요하고, 결제 승인을 서버에서 확인한 뒤 크레딧을 줘야 한다. 선불로 충전하는 방식에 적용되는 법도 먼저 확인한다. 이 문서의 `POST /credits/charges`를 그대로 쓰지 않는다.

## 완료 확인

- [ ] 잔액 180에서 180크레딧 요청 두 개를 동시에 보내면 하나만 성공하고 나머지는 409 `NOT_ENOUGH_CREDIT`, 잔액은 0
- [ ] 같은 `clientChargeId`를 두 번 보내도 한 번만 충전됨
- [ ] 같은 `clientMessageId`로 대화 요청을 다시 보내도 크레딧이 한 번만 빠짐
- [ ] 화면을 연 뒤 트레이너가 가격을 바꾸면 409 `PRICE_CHANGED`이고 크레딧은 그대로임
- [ ] 거절, 취소, 7일 만료, 매칭 시간 초과, 통화 연결 실패 때 전액 돌아옴
- [ ] 회원 취소와 트레이너 거절이 겹쳐도 한 번만 돌아옴
- [ ] 답변 없이 회원이 끝내면 돌아오고, 첫 답변 뒤에 끝내면 돌아오지 않음
- [ ] 바로 매칭에서 180을 묶고 160인 트레이너와 연결되면 20이 돌아오고, 트레이너에게 160이 쌓임
- [ ] `credits`보다 비싼 트레이너에게는 배정되지 않음
- [ ] 채팅을 수락하기만 하면 `pending`에, 첫 답변을 보내면 `total`에 들어감
- [ ] 가격이 `null`인 트레이너에게는 잔액이 0이어도 요청할 수 있음
- [ ] 1,050원처럼 100의 배수가 아닌 가격은 400
- [ ] `CREDIT_TEST_CHARGE_ENABLED`가 꺼져 있으면 충전이 403 `CHARGE_DISABLED`
- [ ] 회원이 트레이너 적립 API를, 트레이너가 `/credits`를 부르면 403
