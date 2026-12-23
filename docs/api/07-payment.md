# API 7. 결제·환불

회원은 **먼저 결제해야** 피드백 채팅이나 영상통화를 시작할 수 있다. 관련 요구사항은 없다. `requirements.md`에는 결제가 제외 범위로 적혀 있어 [팀 확인](README.md#팀에서-정할-것)이 필요하다.

| 메서드 | 주소 | 설명 | 권한 |
|---|---|---|---|
| POST | `/orders` | 주문 만들기. 금액과 조건 확정 | 회원 |
| POST | `/orders/{orderId}/confirm` | 결제 승인. 대화나 통화 요청이 만들어진다 | 회원 |
| GET | `/payments` | 내 결제 내역 | 회원 |

환불 API는 따로 없다. 취소·거절·연결 실패가 일어나면 서버가 자동으로 환불한다.

## 흐름

```
코치 선택 ─ POST /orders ─ 결제 창(금액·환불 기준 확인) ─ 결제사 결제
         ─ POST /orders/{id}/confirm ─ 서버가 금액 확인·승인 ─ 대화 또는 통화 요청 생성
```

금액은 서버가 정하고, 프론트가 보낸 금액은 어디에도 쓰지 않는다.

## POST /orders

피드백 채팅
```json
{ "type": "FEEDBACK", "trainerId": 10, "analysisId": 501 }
```

영상통화
```json
{ "type": "CALL", "mode": "DIRECT", "trainerId": 10, "analysisId": 501, "message": null }
```

| 필드 | 조건 |
|---|---|
| `type` | 필수. `FEEDBACK` 피드백 채팅, `CALL` 영상통화 |
| `mode` | `CALL`이면 필수. `DIRECT` 또는 `INSTANT`([4번](04-call-request.md#요청-방식-mode)) |
| `trainerId` | 필수. `INSTANT`면 보내지 않는다 |
| `exercise` | `INSTANT`에서만 선택. 그 종목이 전문인 트레이너 중에서 고른다 |
| `analysisId` | 선택. 자신의 분석만 |
| `message` | `CALL`에서만 선택, 500자 이하. 트레이너에게 전할 말 |

`INSTANT`는 `AVAILABLE`이면서 응답을 기다리는 통화 요청이 없는 트레이너 중 ID가 가장 작은 사람을 고른다.

응답 201
```json
{
  "id": 401,
  "type": "FEEDBACK",
  "mode": null,
  "status": "PENDING",
  "trainer": { "id": 10, "name": "박코치", "photoUrl": null },
  "amount": 12000,
  "answerLimit": 3,
  "callMinutes": null,
  "analysis": { "id": 501, "exercise": "SQUAT", "overallLevel": "SLIGHT" },
  "paymentOrderId": "fm-401-9c1f0b7e",
  "expiresAt": "2026-12-23T05:10:00Z"
}
```

- `paymentOrderId`: 결제사에 넘기는 주문 번호다.
- 주문은 10분 동안 유효하다. 결제 창을 닫으면 아무것도 하지 않아도 되고, 시간이 지나면 `EXPIRED`가 된다.

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 필드 조건 위반, 남의 분석 첨부 |
| 404 | `NOT_FOUND` | 트레이너가 없음 |
| 409 | `THREAD_ALREADY_OPEN` | 그 트레이너와 진행 중인 대화가 있음. 프론트는 결제 없이 그 대화를 연다 |
| 409 | `CALL_ALREADY_ACTIVE` | 진행 중인 통화 요청이나 통화가 있음 |
| 409 | `TRAINER_UNAVAILABLE` | `DIRECT`인데 트레이너가 `AVAILABLE`이 아님 |
| 409 | `NO_TRAINER_AVAILABLE` | `INSTANT`인데 연결할 트레이너가 없음 |

## POST /orders/{orderId}/confirm

요청
```json
{ "paymentKey": "결제사가 준 값", "method": "CARD" }
```

| 필드 | 조건 |
|---|---|
| `paymentKey` | 필수, 200자 이하 |
| `method` | 필수. `CARD` 신용·체크카드, `EASY_PAY` 간편결제, `BANK_TRANSFER` 계좌이체. 결제사가 실제 수단을 알려주면 그 값을 저장한다 |

카드 번호, 계좌 번호, 비밀번호는 **받지 않는다.** 결제사 창에서만 입력한다.

응답 200
```json
{
  "payment": {
    "id": 701,
    "type": "FEEDBACK",
    "trainer": { "id": 10, "name": "박코치", "photoUrl": null },
    "amount": 12000,
    "method": "CARD",
    "status": "PAID",
    "refundReason": null,
    "paidAt": "2026-12-23T05:01:00Z",
    "refundedAt": null
  },
  "threadId": 301,
  "callRequestId": null
}
```

- `FEEDBACK`이면 `threadId`로 채팅을, `CALL`이면 `callRequestId`로 대기 화면을 연다.
- 분석을 첨부한 `FEEDBACK`은 "좌우 불균형 측정 결과를 확인해 주세요."라는 첫 메시지와 함께 만들어진다.
- 이미 승인된 주문에 다시 부르면 새로 결제하지 않고 같은 응답을 돌려준다.

| 상태 | code | 상황 |
|---|---|---|
| 402 | `PAYMENT_FAILED` | 결제사가 승인하지 않음 |
| 404 | `NOT_FOUND` | 주문이 없거나 내 주문이 아님 |
| 409 | `ORDER_EXPIRED` | 10분이 지남 |
| 409 | 주문 만들기의 409 코드 | 결제하는 사이 상황이 바뀜. 결제사 승인 **전에** 다시 검사해 돈이 빠져나가지 않게 한다 |

## GET /payments

`size`, `cursor`는 공통 규칙이고 `paidAt` 내림차순, 같으면 `id` 내림차순이다. 항목은 위 `payment`와 같은 형식이다.

| `status` | 화면 표시 |
|---|---|
| `PAID` | 결제 완료 |
| `REFUND_PENDING` | 환불 중 |
| `REFUNDED` | 환불 완료 |

## 환불

항상 전액이다.

| 상황 | `refundReason` | 화면 문구 |
|---|---|---|
| 트레이너가 피드백 요청을 거절 | `TRAINER_DECLINED` | 코치가 요청을 받지 못해 환불됐어요 |
| 회원이 피드백 요청을 수락 전에 취소 | `MEMBER_CANCELED` | 요청을 취소해서 환불됐어요 |
| 통화 요청 거절·취소·만료, 통화 연결 실패 | `CALL_NOT_CONNECTED` | 통화가 연결되지 않아 환불됐어요 |
| 결제는 됐지만 대화나 통화 요청을 만들지 못함 | `ORDER_FAILED` | 요청을 만들지 못해 환불됐어요 |

환불하지 않는 경우: 트레이너가 피드백 요청을 수락한 뒤, 통화가 연결된 뒤.

상태를 바꾸는 트랜잭션에서 `REFUND_PENDING`으로 기록하고, 커밋한 뒤 결제사에 환불을 요청해 성공하면 `REFUNDED`로 바꾼다. 실패하면 `REFUND_PENDING`으로 두고 다시 시도한다.

## 데모용 결제

결제사를 정하기 전에는 `PaymentGateway`의 가짜 구현을 쓴다. `app.payment.mode=mock`일 때 `paymentKey`가 `demo`로 시작하면 승인하고, `demo-fail`이면 `PAYMENT_FAILED`를 돌려준다. 실제 돈은 오가지 않으며, 화면에도 체험용이라고 표시한다. 운영 환경에서 `mock`이면 서버가 시작되지 않게 한다.

## 테이블

**orders**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| payment_order_id | varchar(64) UNIQUE | |
| member_id, trainer_id | bigint FK → users.id | |
| type, mode | varchar(20) | `mode`는 null 가능 |
| amount | int | 주문 당시 가격 |
| answer_limit | int NULL | 주문 당시 답변 횟수. `FEEDBACK`만 |
| analysis_id | bigint NULL, FK → analyses.id | |
| message | varchar(500) NULL | |
| status | varchar(20) | `PENDING`, `PAID`, `EXPIRED` |
| created_at, expires_at | timestamptz | |

**payments**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| order_id | bigint UNIQUE, FK → orders.id | |
| member_id | bigint FK → users.id | (member_id, paid_at desc, id desc) 인덱스 |
| payment_key | varchar(200) UNIQUE | 응답에 넣지 않는다 |
| method | varchar(20) | |
| amount | int | |
| status | varchar(20) | |
| refund_reason | varchar(30) NULL | |
| paid_at | timestamptz | |
| refunded_at | timestamptz NULL | |

## 구현 메모 (Spring Boot)

- 승인은 주문 행을 잠그고 처리해 동시에 두 번 눌러도 한 번만 결제한다.
- 결제사가 돌려준 금액이 주문의 `amount`와 다르면 저장하지 않고 바로 취소한다.
- 결제사 승인 뒤 대화나 통화 요청 저장에 실패하면 `ORDER_FAILED`로 환불한다.
- `orders`는 `order`가 SQL 예약어라서 복수형을 쓴다.

## 완료 확인

- [ ] 결제하지 않으면 대화나 통화 요청이 만들어지지 않음
- [ ] 승인을 두 번 불러도 결제와 대화가 하나만 생김
- [ ] 주문 뒤 트레이너가 가격을 바꿔도 주문의 금액으로 결제됨
- [ ] 위 환불 표의 네 가지 상황이 모두 `REFUNDED`가 되고 이유가 맞음
- [ ] 같은 요청을 거절과 취소로 동시에 끝내도 환불은 한 번만 됨
- [ ] 결제 직전에 트레이너가 통화 받기를 끄면 409이고 결제되지 않음
- [ ] 다른 회원의 주문을 승인하면 404
