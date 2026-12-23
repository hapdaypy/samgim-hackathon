# 11 크레딧

## 스키마와 가격
- [x] C-01 `V10__credits.sql`: 지갑, 기록, `call_requests`·`call_assignments` 컬럼, 가격 CHECK. 명세의 CHECK·UNIQUE·인덱스 → CreditApiIntegrationTest#migrationAddsColumnsAndChecks
- [x] C-02 `PUT /trainers/me` 가격: `null`, 0, 1000, 1050, 1000000은 됨. -1, 1, 999, 1000001, 소수, 문자열은 400 → TrainerProfileIntegrationTest#acceptsNullPricesAndBlankCertification, TrainerProfileIntegrationTest#rejectsInvalidProfileFields

## 충전
- [x] C-10 201, 잔액과 기록이 맞음. 5000·10000·30000·50000만 됨 → CreditApiIntegrationTest#chargesOnlyTheListedAmounts
- [x] C-11 같은 `clientChargeId`를 다시 보내면 200과 기존 기록, 잔액은 그대로. 다른 금액이면 400 → CreditApiIntegrationTest#repeatedChargeIdChargesOnce
- [x] C-12 같은 `clientChargeId`를 동시에 보내도 한 번만 충전됨. 첫 충전 두 개(다른 ID)가 겹쳐도 합이 맞음 → CreditApiIntegrationTest#concurrentChargesNeitherDuplicateNorLose
- [x] C-13 다른 회원은 같은 `clientChargeId`를 쓸 수 있음 → CreditApiIntegrationTest#repeatedChargeIdChargesOnce
- [x] C-14 꺼져 있으면 403 `CHARGE_DISABLED`이고 기본값이 꺼짐 → CreditChargeDisabledIntegrationTest#testChargeIsOffByDefault

## 조회와 권한
- [x] C-20 `GET /credits`는 충전한 적이 없으면 0 → CreditApiIntegrationTest#listsOwnEntriesNewestFirstWithTiedTimes
- [x] C-21 `GET /credits/entries` 형식, 정렬, 같은 시각의 커서, 다른 회원 기록이 섞이지 않음 → CreditApiIntegrationTest#listsOwnEntriesNewestFirstWithTiedTimes
- [x] C-22 `trainer`가 `null`인 경우(충전, 매칭 전 자동) → CreditApiIntegrationTest#listsOwnEntriesNewestFirstWithTiedTimes
- [x] C-23 트레이너가 `/credits/**`를, 회원이 `/trainers/me/earnings/**`를 부르면 403, 토큰 없으면 401 → CreditApiIntegrationTest#separatesMemberAndTrainerApis
- [x] C-24 잔액 = 충전 합 − `HELD`·`DONE` 사용 합이 모든 시나리오 뒤에 맞음(테스트 공통 확인) → CreditTestSupport#assertBalances

## 피드백 채팅
- [x] C-30 `credits` 누락, 음수, 소수, 문자열은 400 → CreditThreadIntegrationTest#requiresIntegerCredits
- [x] C-31 요청하면 `HELD`, 잔액 차감, 응답의 `payment` → CreditThreadIntegrationTest#holdsCreditsWhenTheThreadIsCreated
- [x] C-32 가격 미정 409 `PRICE_NOT_SET`, 가격이 다름 409 `PRICE_CHANGED`, 부족 409 `NOT_ENOUGH_CREDIT`. 셋 다 대화와 기록이 남지 않음 → CreditThreadIntegrationTest#priceAndBalanceErrorsLeaveNothingAndFollowTheOrder
- [x] C-33 검사 순서: 재전송 → `THREAD_ALREADY_OPEN` → `PRICE_NOT_SET` → `PRICE_CHANGED` → `NOT_ENOUGH_CREDIT` → CreditThreadIntegrationTest#priceAndBalanceErrorsLeaveNothingAndFollowTheOrder
- [x] C-34 무료(0)는 잔액 0이어도 되고 기록이 없으며 `payment: null` → CreditThreadIntegrationTest#freeThreadsNeedNoBalanceAndHaveNoPayment
- [x] C-35 재전송은 다시 빼지 않음(가격이 바뀌었거나 잔액이 없어도). 다른 트레이너·다른 `credits`면 400 → CreditThreadIntegrationTest#resendingDoesNotChargeAgain
- [x] C-36 첫 답변에 `DONE`과 `settled_at`. 두 번째 답변은 바꾸지 않음. 질문을 더 보내도 더 빼지 않음 → CreditThreadIntegrationTest#firstAnswerSettlesOnce
- [x] C-37 거절, 회원 취소, 7일 만료, 답변 전 회원 종료는 `REFUNDED`와 잔액 복구 → CreditThreadIntegrationTest#endingWithoutAnAnswerRefunds
- [x] C-38 답변 뒤 종료(회원 종료, 합의, 한도)는 `DONE` 그대로 → CreditThreadIntegrationTest#endingAfterAnAnswerKeepsTheCharge
- [x] C-39 요청 뒤 트레이너가 가격을 바꿔도 처음 금액으로 처리됨 → CreditThreadIntegrationTest#laterPriceChangesDoNotAffectTheHeldAmount
- [x] C-40 목록, 상세, 메시지 응답의 `thread`, `THREAD_UPDATED`에 `payment`가 있음 → CreditThreadIntegrationTest#paymentIsInListsDetailsMessagesAndEvents
- [x] C-41 수락 전 7일이 지난 대화는 `EXPIRED`(03번). `createdAt`부터 세고 질문을 더 보내도 늘어나지 않음. `THREAD_UPDATED`와 `REQUEST_REMOVED`, 환불이 함께 일어남 → CreditThreadIntegrationTest#unacceptedThreadExpiresSevenDaysAfterCreation
- [x] C-42 7일이 지났는데 스케줄러가 아직 돌지 않았어도 수락하면 409 `INVALID_STATE`. 만료 뒤 같은 트레이너에게 새로 요청할 수 있음 → FeedbackThreadExpiryTest#cannotBeAcceptedFromTheSeventhDayEvenBeforeTheSweep, CreditThreadIntegrationTest#unacceptedThreadExpiresSevenDaysAfterCreation
- [x] C-43 요청함의 `FEEDBACK` `expiresAt`은 `NEW`일 때 7일 뒤, 그 밖에는 `null`. `EXPIRED`는 요청함에 나오지 않음 → CreditThreadIntegrationTest#unacceptedThreadExpiresSevenDaysAfterCreation, CreditThreadIntegrationTest#acceptedThreadsNeverExpireAndInboxHasNoDeadline

## 지정 통화
- [x] C-50 `clientRequestId` 누락·UUID 아님은 400 → CreditCallIntegrationTest#requiresClientRequestIdAndCredits
- [x] C-51 요청 `HELD` → 연결 `DONE`. `CONNECTING` 동안은 `HELD` → CreditCallIntegrationTest#directCallIsHeldUntilItConnects
- [x] C-52 거절, 취소, 7일 만료, 연결 실패(시간 초과, 연결 전 종료)는 환불. 연결 뒤 바로 끊으면 환불 없음 → CreditCallIntegrationTest#callsThatNeverConnectAreRefunded, CreditCallIntegrationTest#directCallIsHeldUntilItConnects
- [x] C-53 5분 안에 응하지 않아 `WAITING`으로 돌아가면 `HELD` 그대로 → CreditCallIntegrationTest#unansweredReadyKeepsTheCreditsHeld
- [x] C-54 같은 `clientRequestId`는 끝난 요청이어도 200과 기존 요청. 내용(모드, 트레이너, 종목, 분석, 메시지, `credits`)이 다르면 400 → CreditCallIntegrationTest#sameClientRequestIdReturnsTheFirstRequest
- [x] C-55 같은 `clientRequestId`를 동시에 보내도 요청과 차감이 한 번. 다른 회원은 같은 값을 쓸 수 있음 → CreditCallIntegrationTest#concurrentSameClientRequestIdChargesOnce
- [x] C-56 `payment`가 바뀌면 요청 상태가 그대로여도 `CALL_REQUEST_UPDATED`가 감(연결됨, 연결 실패) → CreditCallIntegrationTest#directCallIsHeldUntilItConnects, CreditCallIntegrationTest#callsThatNeverConnectAreRefunded

## 바로 매칭
- [x] C-60 `credits` 0~1000000. 범위 밖은 400 → CreditCallIntegrationTest#requiresClientRequestIdAndCredits
- [x] C-61 `credits` 이하인 트레이너에게만 배정. 더 싼 가격·같은 가격은 됨. 가격 미정은 뺌 → CreditCallIntegrationTest#autoCreditsLimitTheCandidates
- [x] C-62 처음부터 후보가 없으면 `TIMED_OUT`, 기록 없음, `payment: null`. 잔액이 모자라도 같음 → CreditCallIntegrationTest#noCandidatesTimesOutWithoutHolding
- [x] C-63 후보가 있는데 잔액이 모자라면 409이고 요청·배정이 남지 않으며 트레이너에게 알림이 가지 않음 → CreditCallIntegrationTest#notEnoughCreditForAutoLeavesNoRequestOrNotice
- [x] C-64 18000을 묶고 16000 트레이너가 수락하면 2000이 바로 돌아오고 기록이 16000과 트레이너로 바뀜. 연결되면 트레이너 `total` 16000 → CreditCallIntegrationTest#acceptingACheaperTrainerReturnsTheDifference
- [x] C-65 위에서 연결에 실패하면 16000이 돌아와 모두 18000 → CreditCallIntegrationTest#failedConnectionReturnsTheReducedAmount
- [x] C-66 무료 트레이너가 수락하면 전액 환불, `credits`는 그대로, `REFUNDED`. 연결돼도 바뀌지 않음 → CreditCallIntegrationTest#freeTrainerReturnsEverything
- [x] C-67 배정한 뒤 트레이너가 가격을 바꿔도 배정할 때 가격으로 확정 → CreditCallIntegrationTest#acceptingACheaperTrainerReturnsTheDifference
- [x] C-68 거절·시간 초과로 다음 트레이너에게 넘어가는 동안 `HELD`. 다음 배정은 그 트레이너의 가격. 후보가 없으면 환불 → CreditCallIntegrationTest#creditsStayHeldWhileMovingToTheNextTrainer
- [x] C-69 `credits` 0이면 무료 트레이너에게만 배정되고 기록이 없음 → CreditCallIntegrationTest#zeroCreditsMatchOnlyFreeTrainers
- [x] C-70 지정 통화에 응해 진행 중인 바로 매칭이 취소되면 바로 매칭의 크레딧만 돌아옴 → CreditCallIntegrationTest#acceptingADirectCallRefundsOnlyTheAutoRequest
- [x] C-71 매칭 중 회원이 취소하면 환불 → CreditCallIntegrationTest#cancelingWhileMatchingRefunds

## 동시성
- [x] C-80 잔액 18000에서 다른 트레이너에게 18000 요청 두 개가 겹치면 하나만 성공, 나머지 409, 잔액 0 → CreditConcurrencyIntegrationTest#twoRequestsCannotSpendTheSameCredits
- [x] C-81 채팅 요청과 통화 요청이 겹쳐도 잔액이 음수가 되지 않고 교착이 없음 → CreditConcurrencyIntegrationTest#chatAndCallRequestsDoNotOverspendOrDeadlock
- [x] C-82 회원 취소와 트레이너 거절, 첫 답변과 회원 종료, 연결과 시간 초과가 겹쳐도 환불은 많아야 한 번이고 `DONE`과 `REFUNDED`가 함께 일어나지 않음 → CreditConcurrencyIntegrationTest#racingCancelAndDeclineRefundsOnce, CreditConcurrencyIntegrationTest#racingFirstAnswerAndMemberCloseEndsOneWay, CreditConcurrencyIntegrationTest#racingConnectionAndTimeoutEndsOneWay
- [x] C-83 `CallLock → 사용자(ID 순) → 대화·요청 → 지갑(회원 ID 순)` 잠금 순서를 생성, 수락, 거절, 종료, 스케줄러가 모두 지킴 → CreditConcurrencyIntegrationTest#everyPathLocksUsersBeforeRowsAndWallets

## 적립과 이벤트
- [x] C-90 `total`은 `DONE` 합, `pending`은 `WAITING_ANSWER` 채팅의 `HELD` 합. 수락 전 요청과 통화는 빠짐 → CreditEarningsIntegrationTest#totalsAndHistoryContainOnlyEarnedOrAcceptedEntries
- [x] C-91 이력에는 그 기록만 나오고 `occurredAt` 정렬·커서가 맞음. 첫 답변 뒤 위로 올라감 → CreditEarningsIntegrationTest#totalsAndHistoryContainOnlyEarnedOrAcceptedEntries, CreditEarningsIntegrationTest#pagesThroughTiedTimes
- [x] C-92 `CREDIT_UPDATED`, `EARNINGS_UPDATED`가 커밋 뒤 가고 롤백되면 가지 않음 → CreditEarningsIntegrationTest#rolledBackChangesSendNoCreditEvents, CreditThreadIntegrationTest#paymentIsInListsDetailsMessagesAndEvents
- [x] C-93 기능 이전의 요청·대화는 `payment: null`이고 거절·만료해도 오류가 없음 → CreditThreadIntegrationTest#threadsFromBeforeCreditsHaveNoPayment, CreditCallIntegrationTest#requestsFromBeforeCreditsHaveNoPayment
