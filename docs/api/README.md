# API 명세 안내

모든 문서는 [공통 규칙](00-common.md)을 따른다. 3~7번은 FormMate 화면과 [요구사항](../requirements.md)을 기준으로 쓴 **초안**이다.

| 문서 | 내용 | 서버 |
|---|---|---|
| [00](00-common.md) | 공통 규칙 | 구현됨 |
| [01](01-auth-trainer.md) | 로그인, 트레이너 조회, 통화 받기 | 구현됨 |
| [02](02-analysis.md) | 불균형 측정, 기록, 캘린더 | 구현됨 |
| [03](03-feedback-chat.md) | 영상 피드백 채팅, 답변 횟수, 종료 | 구현됨 |
| [04](04-call-request.md) | 자동 매칭, 코치 지정, 요청함, 실시간 알림 | 구현됨 |
| [05](05-call.md) | 영상통화 | 구현됨 |
| [06](06-trainer-profile.md) | 트레이너 프로필, 표시 가격, 답변 횟수 설정 | 구현됨 |
| [07](07-review.md) | 채팅·통화가 끝난 뒤 별점과 리뷰 | 구현됨 |
| [08](08-account.md) | 회원가입, 카카오 로그인, 로그인 유지, 비밀번호 재설정, 트레이너 승인, 탈퇴 | 아직 없음 |

명세에 없는 세부와 검증 결과는 [구현 계획](../plan/README.md)에 있다.

## 화면별 API

**회원**

| 화면·동작 | API |
|---|---|
| 로그인 | `POST /auth/login`, `GET /users/me` |
| 홈의 최근 측정 | `GET /analyses` |
| 불균형 측정 | `POST /analyses` |
| 측정 결과 | `GET /analyses/{id}` |
| 트레이너 찾기, 코치 선택 모달 | `GET /trainers`, `GET /trainers/{id}` |
| 피드백 요청하기 | `POST /videos`, `POST /feedback-threads` |
| 피드백 채팅 | `GET /feedback-threads`, `GET·POST /feedback-threads/{id}/messages` |
| 피드백 요청 취소 | `POST /feedback-threads/{id}/cancel` |
| 종료 제안에 답하기 | `POST /feedback-threads/{id}/close-request/accept`·`decline` |
| 대화 직접 끝내기 | `POST /feedback-threads/{id}/close` |
| 끝난 채팅에 별점·리뷰 남기기, 고치기 | `PUT /feedback-threads/{id}/review` |
| 바로 매칭, 통화 요청 남기기 | `POST /call-requests`, WebSocket |
| 남긴 통화 요청 보기, 취소 | `GET /call-requests`, `POST /call-requests/{id}/cancel` |
| '지금 가능' 알림에 응하기 | `POST /call-requests/{id}/accept` |
| 영상통화 | `GET /calls/{id}`, `GET /calls/{id}/ice-servers`, `POST /calls/{id}/end`, WebSocket |
| 통화 종료 화면·코칭 기록에서 별점·리뷰 남기기, 고치기 | `PUT /calls/{id}/review` |
| 마이페이지 캘린더 | `GET /analyses?from=&to=`(최대 92일), 비교할 두 기록은 `GET /analyses/{id}` |
| 마이페이지 코칭 기록 | `GET /calls` |

**트레이너**

| 화면·동작 | API |
|---|---|
| 수락 알림창 | WebSocket `REQUEST_CREATED`, `REQUEST_UPDATED`, `REQUEST_REMOVED` |
| 요청함 | `GET /trainers/me/requests` |
| 자동 매칭 수락·거절 | `POST /call-assignments/{id}/accept`, `POST /call-assignments/{id}/decline` |
| 지정 요청에 '지금 가능', 거절 | `POST /call-requests/{id}/ready`, `POST /call-requests/{id}/decline` |
| 피드백 요청 확인, 수락·거절 | `GET /feedback-threads/{id}/messages`(수락 전에도 영상 확인), `POST /feedback-threads/{id}/accept`, `POST /feedback-threads/{id}/decline` |
| 채팅 답변, 종료 제안 | `POST /feedback-threads/{id}/messages`, `POST /feedback-threads/{id}/close-request` |
| 회원의 측정 결과 | `GET /analyses/{id}` |
| 통화 받기 켜고 끄기 | `PUT /trainers/me/availability` |
| 지난 통화 | `GET /calls` |
| 회원이 남긴 리뷰 | `GET /feedback-threads`, `GET /calls`의 `review` |
| 프로필 설정 | `GET·PUT /trainers/me`, `PUT /trainers/me/photo` |

캘린더와 이전 기록 비교에는 새 API가 필요 없다. 항목별 차이는 프론트가 두 기록의 `value`와 `direction`으로 계산한다. 알림음 켜고 끄기는 브라우저에만 저장한다.

## 결정한 것

| 항목 | 결정 |
|---|---|
| 결제 | 이번 범위에서 제외한다(요구사항 7절). 가격은 프로필에 표시만 한다 |
| 별점·리뷰 | 처음에는 제외했다가 넣기로 했다. 답변을 받고 끝난 채팅과 연결됐던 통화에 회원이 하나씩 남기고, 그 트레이너만 본다. 트레이너의 평균 평점과 평점 필터는 제외한다([7번](07-review.md)) |
| 코치 지정 통화 | 요청을 남기고, 코치가 '지금 가능'을 누르면 회원이 5분 안에 응해 통화한다. 요청은 7일 유효하다 |
| 자동 매칭 | 거절하거나 30초 동안 응답이 없으면 다음 코치에게 넘긴다. 다음 후보가 없거나 전체 3분이 지나면 바로 시간 초과다 |
| 통화 연결 실패 | 30초 안에 연결되지 않으면 실패로 끝낸다. 카메라 권한 거부와 통화 중 영상 끊김은 프론트가 판단해 바로 종료한다 |
| 통화로 이어지지 못했을 때 | 영상 피드백 채팅을 안내한다 |
| 피드백 대화 방식 | 요청마다 새 대화를 만들고 답변 횟수를 제한한다. 요구사항 CHAT-01도 이 방식으로 고쳤다 |
| 피드백 채팅 종료 | 답변 횟수를 다 쓰면 자동으로 끝난다. 트레이너가 먼저 끝내려면 회원이 동의해야 하고, 회원은 언제든 직접 끝낼 수 있다 |
| 트레이너가 수락하고 답하지 않을 때 | 기한을 두지 않는다. 회원이 직접 끝내고 새로 요청한다 |
| 파일 저장 | 서버 로컬 디스크(`MEDIA_DIR`). 영상은 1시간짜리 서명된 주소, 사진은 무작위 키의 공개 주소로 내려준다([공통 규칙](00-common.md#파일-저장과-주소)) |
| 채팅 영상 길이 | 프론트가 재서 `durationMs`로 보내고 서버는 다시 재지 않는다. 형식(파일 내용)과 용량만 서버가 확인한다 |
| STUN·TURN | 직접 운영하는 coturn 하나. 통화마다 1시간짜리 TURN 비밀번호를 만든다([5번](05-call.md#get-callscallidice-servers)) |
| 계정 | 이메일 하나에 계정 하나, 계정 하나에 역할 하나. 카카오와 이메일은 주인임을 확인한 뒤 한 계정으로 연결한다([8번](08-account.md)) |
| 트레이너 승인 | 구글 폼으로 자격을 받고 관리자가 승인해야 회원에게 보인다 |
| 탈퇴 | 관련 데이터를 모두 지운다. 상대방과 나눈 채팅과 통화 기록도 함께 사라진다 |

## 팀에서 정할 것

지금은 없다.

## 화면에서 고칠 것

서버에 연결하기 전에 화면에서 바꿔야 할 내용이다.

**결정에 따라 바꿀 것**
- [ ] 결제 창, 결제 내역, 환불 문구와 '결제하고' 버튼 문구를 지운다. 가격은 안내용으로만 보여준다.
- [ ] 트레이너 목록과 프로필의 평균 평점, 후기, 평점 필터를 지운다. 채팅·통화가 끝난 뒤의 별점·리뷰 작성은 남긴다.
- [ ] 코치 지정은 대기 화면 대신 '요청을 남겼어요'로 끝내고, 남긴 요청 목록과 '지금 가능' 알림(5분)을 만든다.
- [ ] 트레이너 요청함의 지정 요청 버튼을 '수락하고 통화하기'에서 '지금 가능'으로 바꾼다.
- [ ] 바로 매칭은 다음 코치로 넘어가는 과정을 보여주고, 다음 코치가 없거나 3분이 지나면(`TIMED_OUT`) 피드백 채팅을 안내한다.
- [ ] 자동 매칭 알림창은 30초 뒤 요청함에 남기지 않고 지운다.
- [ ] 트레이너의 '대화 종료'를 '종료 제안'으로 바꾸고, 회원 채팅에 '종료할게요'와 '계속할게요'를 넣는다.
- [ ] 회원 채팅에 '대화 끝내기'를 넣는다. 남은 답변 횟수를 보여주고 한 번 더 확인받는다.
- [ ] 트레이너 요청함에서 피드백 요청을 누르면 수락 전에도 메시지와 영상을 보여준다.
- [ ] 채팅 영상을 올릴 때 `<video>`로 길이를 재서 `durationMs`와 함께 보낸다. 열 수 없거나 30초를 넘으면 올리지 않는다.
- [ ] 영상통화에서 카메라 권한이 거부되면 바로 `/end`를 부르고, 통화 중 연결이 30초 넘게 끊기면 종료한다.

**그 밖에 찾은 것**
- [ ] 트레이너 상세의 '가능한 시간 오늘 18:00–21:00'과 '예상 대기 약 3분'은 고정된 예시라 근거가 없다. 지운다.
- [ ] 트레이너 채팅의 영상 이동 막대는 15초까지만 움직인다. 영상 길이에 맞춘다.
- [ ] 측정 결과를 보내기 전에 통증 기록도 함께 보인다고 알린다.
- [ ] 트레이너 목록은 로그인해야 볼 수 있다(1번). 지금은 로그인 없이 열린다.
- [ ] 통화 요청에 트레이너에게 전할 말을 쓰는 칸이 없다. 넣으면 `message`로 보낸다.
- [ ] 측정 계산은 화면에서 새로 짠 코드 대신 `prototype/measure.js`를 쓴다(2번).

회원가입과 로그인 화면은 [8번](08-account.md)에 맞춰 한 페이지에서 회원 / 트레이너 탭으로 나눈다.
