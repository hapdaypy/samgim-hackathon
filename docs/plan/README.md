# 백엔드 구현 계획

[API 명세](../api/README.md)를 코드로 옮기는 상세 계획이다. **누가 구현해도 같은 결과가 나오도록** 명세에 없는 세부(파일, 이름, SQL, 검사 순서, 문구)까지 정한다.

- 명세와 계획이 다르면 명세가 우선이다. 다른 점을 찾으면 구현하지 말고 보고한다.
- 계획에 적힌 클래스·메서드·테이블 이름, 검사 순서, 오류 `code`는 그대로 쓴다. private 메서드 구성은 자유다.
- 체크박스는 **검증이 끝난 뒤** 검증한 사람이 표시한다. 구현자는 표시하지 않는다.

## 진행

| 순서 | 계획 | 명세 | 상태 |
|---|---|---|---|
| 0 | [공통](00-common.md) | [00](../api/00-common.md) | 구현됨. 파일·업로드 규칙은 파트 A에서 추가 |
| 0 | [로그인·트레이너](01-auth-trainer.md) | [01](../api/01-auth-trainer.md) | 구현됨. 접속 여부 반영은 파트 C |
| 0 | [불균형 분석](02-analysis.md) | [02](../api/02-analysis.md) | 구현됨. 트레이너 조회는 파트 B·C |
| A | [트레이너 프로필](06-trainer-profile.md) | [06](../api/06-trainer-profile.md) | 완료 |
| B | [영상 피드백 채팅](03-feedback-chat.md) | [03](../api/03-feedback-chat.md) | 완료 |
| C | [통화 요청·요청함·WebSocket](04-call-request.md) | [04](../api/04-call-request.md) | 완료 |
| D | [영상통화](05-call.md) | [05](../api/05-call.md) | 완료 |
| F | [프론트 연결](07-frontend-connect.md) | 전체 | 완료(측정 기준값 확인은 영상 필요) |
| G | [별점과 리뷰](08-review.md) | [07](../api/07-review.md) | 완료 |

### 병렬 진행

파트 C와 D는 겹치지 않는 묶음으로 나눠 함께 진행한다. 묶음마다 별도 작업 폴더(git worktree)를 쓰고, 검증자가 합친 뒤 전체 테스트를 다시 한다.

| 묶음 | 내용 | 함께 진행 |
|---|---|---|
| B | 영상 피드백 채팅 전체 | C1, C2 |
| C1 | 4번 계획 2절(WebSocket), 5절(통화 상태 계산), `TRAINER_STATUS_CHANGED` | B, C2 |
| C2 | 4번 계획 1절(V6), 3절(통화 요청), 4절(요청함), 6절 중 통화 요청 이벤트 | B, C1 |
| C3 | 6절 중 채팅 이벤트, `RealtimeEventsIntegrationTest` | D |
| D | 5번 계획 전체 | C3 |

**묶음 사이의 약속** (이름과 모양을 바꾸지 않는다)

| 코드 | 만드는 쪽 | 쓰는 쪽 |
|---|---|---|
| `realtime/Connections`: `isOnline`, `onlineUserIds`, `offlineSince`, `send`, `broadcast` | C1 | C2, C3, D |
| `realtime/EventExecutor`: `void execute(Runnable task)`. 한 스레드, 넣은 순서대로, 예외는 로그만 | C1 | C2, C3, D |
| `realtime/ClientMessageListener` | C1 | D |
| `trainer/TrainerBusySource`: `Set<Long> busyTrainerIds()`. 구현이 없으면 빈 집합으로 본다 | C1 | C2가 구현 |
| `trainer/TrainerStatusTrigger`: `record (long trainerId)`. 상태가 바뀌었을 수 있다는 내부 이벤트. 트랜잭션 안이면 커밋 뒤, 밖이면 바로 처리한다 | C1이 받음 | C2, D가 알림 |
| `call/CallChanged`: `record (long callId)` | C2가 알림 | D가 받음 |
| `trainer/TrainerDirectory` | C2만 고친다(`boolean exists(long trainerId)` 추가) | |

## 작업 방법

1. 구현자는 이 문서, [00-common.md](00-common.md), 맡은 파트의 계획과 명세를 읽고 구현한다.
2. 맡은 파트의 '테스트'에 적힌 이름과 내용으로 테스트를 쓰고 `cd backend && ./gradlew test`를 모두 통과시킨다.
3. 검증자는 코드 대조, 전체 테스트, 실제 서버 호출로 확인한다. 문제가 있으면 구현자에게 돌려보내고 다시 확인한다.
4. 통과하면 검증자가 체크박스와 위 표의 상태를 고친다.

구현자가 하지 않는 것: 커밋·푸시, 맡지 않은 파트의 기능, 관련 없는 리팩터링, `docs/api/` 수정, 테스트를 통과시키려고 기존 검증을 지우거나 약하게 만드는 것.

## 명세에 없어서 정한 것

| 항목 | 결정 | 이유 |
|---|---|---|
| 파일 주소의 앞부분 | 환경 변수 `PUBLIC_BASE_URL`(기본 `http://localhost:8080`) + `/api/v1/media/...`의 절대 주소 | 프론트와 서버의 주소가 다르고, WebSocket 이벤트에는 요청 주소가 없다 |
| 요청 전체 용량 | 파일 200MB, 요청 201MB | multipart 부가 정보 때문에 정확히 200MB인 파일이 거절되지 않게 한다 |
| 사진 메타데이터 | 다시 인코딩하지 않고 메타데이터 조각만 뺀다. JPEG의 회전 정보만 남긴다 | JDK는 WebP를 다루지 못하고, 회전 정보를 지우면 사진이 눕는다 |
| 당사자지만 역할이 다름 | 403 `FORBIDDEN`. 당사자가 아니면 404 | 공통 규칙과 3번의 종료 제안 규칙을 모든 동작에 똑같이 쓴다 |
| 취소·거절된 대화에 담당 트레이너가 수락·거절·종료 제안 | 409 `INVALID_STATE`. 조회와 메시지 전송은 404 | 권한 표의 '담당 트레이너'와 '대화 참여자'를 구분한다 |
| `clientMessageId`를 다른 대화에서 이미 씀 | 400 `INVALID_INPUT` | (sender_id, client_message_id)가 UNIQUE다 |
| 통화 상태를 바꾸는 작업의 순서 | PostgreSQL advisory lock 하나로 한 줄로 세운다 | 요청·배정·통화·트레이너 여러 행을 함께 바꾸므로 교착 상태와 이중 배정을 원천 차단한다. 한 서버 규모에서 충분하다 |
| `CALL_CHAT`을 받는 사람 | 보낸 사람을 포함한 두 참여자 모두 | `senderRole`로 구분하고 서버 시각을 함께 쓴다 |
| `TURN_URLS`가 비었을 때의 STUN | `STUN_URL`(기본 `stun:stun.l.google.com:19302`) | 명세는 'STUN만'이라고만 정했다 |
| 두 사람의 `CALL_CONNECTED` 수신 기록 | 서버 메모리 | `calls` 테이블에 칸이 없다. 서버가 재시작되면 30초 규칙으로 정리된다 |
| LLM 제공사 | 붙이지 않고 `TEMPLATE` 유지 | 팀에서 아직 정하지 않았다(요구사항 9절) |

## 하지 않는 것

P1·P2(회원가입, 분석·영상 삭제, 읽음 표시, ICE restart, 사이트 밖 알림), 결제, 리뷰, 프론트 코드, coturn 설치.
