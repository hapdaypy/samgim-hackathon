# API 명세 안내

모든 문서는 [공통 규칙](00-common.md)을 따른다. 3~8번은 FormMate 화면을 기준으로 쓴 **초안**이다.

| 문서 | 내용 | 서버 |
|---|---|---|
| [00](00-common.md) | 공통 규칙 | 구현됨 |
| [01](01-auth-trainer.md) | 로그인, 트레이너 조회, 통화 받기 | 구현됨 |
| [02](02-analysis.md) | 불균형 측정, 기록, 캘린더 | 생성·목록·상세 구현됨 |
| [03](03-feedback-chat.md) | 영상 피드백 채팅, 답변 횟수, 자동 종료 | 아직 없음 |
| [04](04-call-request.md) | 통화 요청, 트레이너 요청함, 실시간 알림 | 아직 없음 |
| [05](05-call.md) | 영상통화 | 아직 없음 |
| [06](06-trainer-profile.md) | 트레이너 프로필, 가격, 답변 횟수 설정 | 아직 없음 |
| [07](07-payment.md) | 결제, 환불, 결제 내역 | 아직 없음 |
| [08](08-review.md) | 평점, 후기 | 아직 없음 |

구현 순서는 06 → 07 → 03 → 08 → 04 → 05를 권한다. 가격이 있어야 결제할 수 있고, 결제가 있어야 대화가 생긴다.

## 화면별 API

**회원**

| 화면·동작 | API |
|---|---|
| 로그인 | `POST /auth/login`, `GET /users/me` |
| 홈의 최근 측정 | `GET /analyses` |
| 불균형 측정 | `POST /analyses` |
| 측정 결과 | `GET /analyses/{id}` |
| 트레이너 찾기, 코치 선택 모달 | `GET /trainers`, `GET /trainers/{id}` |
| 결제 창 | `POST /orders`, `POST /orders/{id}/confirm` |
| 피드백 채팅 | `GET /feedback-threads`, `GET·POST /feedback-threads/{id}/messages`, `POST /videos` |
| 요청 취소하고 환불받기 | `POST /feedback-threads/{id}/cancel` |
| 종료 제안에 답하기 | `POST /feedback-threads/{id}/close-request/accept`·`decline` |
| 통화 연결 대기 | `GET /call-requests/{id}`, `POST /call-requests/{id}/cancel`, WebSocket |
| 영상통화 | `GET /calls/{id}`, `GET /calls/{id}/ice-servers`, `POST /calls/{id}/end`, WebSocket |
| 후기 남기기 | `PUT /feedback-threads/{id}/review`, `PUT /calls/{id}/review` |
| 마이페이지 캘린더 | `GET /analyses?from=&to=`(최대 92일), 비교할 두 기록은 `GET /analyses/{id}` |
| 마이페이지 코칭 기록, 결제 내역 | `GET /calls`, `GET /payments` |

**트레이너**

| 화면·동작 | API |
|---|---|
| 수락 알림창 | WebSocket `REQUEST_CREATED`, `REQUEST_REMOVED` |
| 요청함 | `GET /trainers/me/requests` |
| 수락·거절 | `POST /feedback-threads/{id}/accept`·`decline`, `POST /call-requests/{id}/accept`·`decline` |
| 채팅 답변, 종료 제안 | `POST /feedback-threads/{id}/messages`, `POST /feedback-threads/{id}/close-request` |
| 회원의 측정 결과 | `GET /analyses/{id}` |
| 통화 받기 켜고 끄기 | `PUT /trainers/me/availability` |
| 지난 통화, 받은 후기 | `GET /calls`, `GET /trainers/{id}/reviews` |
| 프로필 설정 | `GET·PUT /trainers/me`, `PUT /trainers/me/photo` |

캘린더와 이전 기록 비교에는 새 API가 필요 없다. 항목별 차이는 프론트가 두 기록의 `value`와 `direction`으로 계산한다. 알림음 켜고 끄기는 브라우저에만 저장한다.

## 팀에서 정할 것

화면은 만들어졌지만 [요구사항](../requirements.md)과 다르거나 아직 정하지 않은 내용이다. 3~8번은 '명세에 적용한 가정'대로 썼다.

| # | 질문 | 명세에 적용한 가정 |
|---|---|---|
| 1 | 요구사항 7절은 결제와 리뷰·평점을 제외한다. 범위에 넣을까? | 넣는다. 확정되면 `requirements.md`도 고친다 |
| 2 | CALL-03·11·12는 접속하지 않은 코치에게도 요청을 남기고 7일 안에 통화하는 방식이다. 화면은 요청하고 바로 기다리는 방식이다 | 화면대로 3분만 기다린다. 7일 방식은 뺐다 |
| 3 | CALL-02는 거절하면 다음 트레이너에게 넘긴다. 하지만 먼저 결제하면 트레이너마다 가격이 달라 넘길 수 없다 | 넘기지 않고 전액 환불한다 |
| 4 | CHAT-01은 대화방을 계속 쓴다. 화면은 요청마다 새 대화다 | 요청마다 새 대화 |
| 5 | 트레이너가 답변 횟수를 남기고 먼저 종료해도 될까? | **결정함:** 회원이 동의해야 종료된다. 동의하면 환불은 없다 |
| 6 | 트레이너가 피드백 요청에 계속 답하지 않으면? | 기한 없음. 수락 전이면 회원이 직접 취소할 수 있지만, 수락 뒤에는 방법이 없어 기한이 필요하다 |
| 7 | 영상통화 15분이 지나면 자동으로 끊을까? | 끊지 않는다. 화면에도 제한이 없다 |
| 8 | 결제사, 영상 저장소, TURN 서버는 무엇을 쓸까? | 미정. 결제는 가짜 구현으로 시작한다 |

## 화면에서 고칠 것

명세를 쓰면서 찾은, 서버에 연결하기 전에 화면에서 바꿔야 할 내용이다.

- [ ] 트레이너의 '대화 종료'를 '종료 제안'으로 바꾸고, 회원 채팅에 '종료할게요'와 '계속할게요'를 넣는다. 지금은 트레이너가 누르면 바로 종료된다.
- [ ] 트레이너가 `AVAILABLE`이 아니면 '결제하고 통화 요청'을 막는다. 지금은 오프라인이나 통화 중인 코치에게도 결제할 수 있다.
- [ ] 트레이너 상세의 '가능한 시간 오늘 18:00–21:00'과 '예상 대기 약 3분'은 고정된 예시라 근거가 없다. 지운다.
- [ ] 통화 후기 화면의 '공개되지 않아요' 문구를 지운다. 실제로는 평점과 프로필의 최근 후기에 반영된다.
- [ ] 채팅 영상도 30초를 넘으면 막는다. 지금은 용량만 확인한다.
- [ ] 트레이너 채팅의 영상 이동 막대는 15초까지만 움직인다. 영상 길이에 맞춘다.
- [ ] 측정 결과를 보내기 전에 통증 기록도 함께 보인다고 알린다.
- [ ] 트레이너 목록은 로그인해야 볼 수 있다(1번). 지금은 로그인 없이 열린다.
- [ ] 회원의 통화 요청에 트레이너에게 전할 말을 쓰는 칸이 없다. 넣으면 `message`로 보낸다.
- [ ] 측정 계산은 화면에서 새로 짠 코드 대신 `prototype/measure.js`를 쓴다(2번).

회원가입 화면은 있지만 AUTH-03(P1)이고 서버도 데모 계정을 쓰고 있어 명세를 쓰지 않았다.
