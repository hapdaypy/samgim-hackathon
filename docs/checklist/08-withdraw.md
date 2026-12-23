# 08 탈퇴 (09·11 포함)

계정, 관리자, 크레딧이 합쳐진 뒤에 한다.

## 입력과 인증
- [x] W-01 비밀번호로, `WITHDRAW` 토큰으로 각각 204. 둘 다 있거나 둘 다 없으면 400 → WithdrawAuthIntegrationTest#withdrawsWithPasswordOrWithdrawToken, WithdrawAuthIntegrationTest#needsExactlyOneCredential
- [x] W-02 토큰이 틀림·만료·다른 용도·다른 사람의 이메일이면 400 `INVALID_VERIFICATION` → WithdrawAuthIntegrationTest#rejectsWrongExpiredOrForeignTokens
- [x] W-03 비밀번호가 틀리거나 없는 계정이면 401 `INVALID_CREDENTIALS`이고 로그인 실패와 합쳐서 429 → WithdrawAuthIntegrationTest#wrongPasswordOrNoPasswordIsInvalidCredentials, WithdrawAuthIntegrationTest#passwordFailuresAreCountedAcrossAllFourPaths
- [x] W-04 Bearer가 없을 때: 정지 계정은 토큰으로 탈퇴됨, 정상 계정은 401 `UNAUTHORIZED`, 비밀번호만 보내면 401, 토큰이 틀리면 400 → WithdrawAuthIntegrationTest#withoutLoginOnlySuspendedAccountsWithAToken
- [x] W-05 기한이 지난 정지 계정은 정상 계정으로 봄 → WithdrawAuthIntegrationTest#endedSuspensionCountsAsActive
- [x] W-06 관리자는 탈퇴할 수 없음 → WithdrawAuthIntegrationTest#adminsCannotWithdraw
- [x] W-07 만료되거나 끝난 세션의 Bearer는 401 → WithdrawAuthIntegrationTest#endedOrExpiredBearerIsRejectedEvenWithAValidToken

## 회원 탈퇴
- [x] W-10 표의 데이터가 모두 없음: 계정, 약관, 세션, 인증 기록, 카카오 티켓, 측정·통증, 대화·메시지(트레이너가 쓴 것 포함), 영상, 통화, 요청, 배정, 리뷰, 지갑 → WithdrawDataIntegrationTest#memberWithdrawalRemovesEverythingOfTheMemberOnly
- [x] W-11 채팅 영상과 보내지 않은 영상 파일이 디스크에서 지워짐 → WithdrawDataIntegrationTest#memberWithdrawalRemovesEverythingOfTheMemberOnly
- [x] W-12 다른 회원의 데이터는 그대로임 → WithdrawDataIntegrationTest#memberWithdrawalRemovesEverythingOfTheMemberOnly
- [x] W-13 `DONE` 적립은 회원·대화·요청 연결만 끊기고 금액이 남아 트레이너의 `total`이 그대로. `HELD`, `REFUNDED`, 충전은 삭제 → WithdrawDataIntegrationTest#memberWithdrawalRemovesEverythingOfTheMemberOnly

## 트레이너 탈퇴
- [x] W-20 프로필, 전문 종목, 사진 파일, 참여한 대화(회원의 메시지·영상 포함), 통화와 그 요청, 지정 요청, 리뷰가 없음 → WithdrawDataIntegrationTest#trainerWithdrawalRemovesTheTrainerAndKeepsMembersData
- [x] W-21 회원의 측정 결과는 그대로이고 `GET /analyses/{id}`가 됨 → WithdrawDataIntegrationTest#trainerWithdrawalRemovesTheTrainerAndKeepsMembersData
- [x] W-22 다른 트레이너와 통화한 자동 매칭은 이 트레이너의 배정만 삭제 → WithdrawDataIntegrationTest#anotherTrainersAutoCallStaysAndOnlyThisAssignmentGoes
- [x] W-23 `PENDING` 배정은 다음 트레이너에게 넘어가고 `HELD`가 유지됨. 없으면 `TIMED_OUT`과 환불 → WithdrawDataIntegrationTest#pendingAssignmentMovesToTheNextTrainerAndStaysHeld
- [x] W-24 묶인 크레딧이 회원 잔액으로 돌아오고, 이력은 트레이너·대화·요청이 `null`로 남음 → WithdrawDataIntegrationTest#trainerWithdrawalRemovesTheTrainerAndKeepsMembersData
- [x] W-25 회원과 트레이너가 차례로 모두 탈퇴하면 크레딧 기록도 없음(두 순서 모두) → WithdrawDataIntegrationTest#nothingRemainsAfterBothWithdraw
- [x] W-26 `FORM_DELETE` 작업이 신청 코드로 생김. 회원은 생기지 않음 → WithdrawDataIntegrationTest#trainerWithdrawalRemovesTheTrainerAndKeepsMembersData

## 진행 중 작업과 이벤트
- [x] W-30 통화 중 탈퇴: 상대가 `CALL_UPDATED`(끝난 상태)를 받고, 상대 트레이너는 다시 통화를 받을 수 있음 → WithdrawDataIntegrationTest#withdrawalDuringACallSendsTheEndedCall
- [x] W-31 `THREAD_REMOVED`, `CALL_REQUEST_REMOVED`, `REQUEST_REMOVED`, `CREDIT_UPDATED`가 커밋 뒤 감 → WithdrawDataIntegrationTest#memberWithdrawalRemovesEverythingOfTheMemberOnly, WithdrawDataIntegrationTest#trainerWithdrawalRemovesTheTrainerAndKeepsMembersData
- [x] W-32 세션이 모두 끝나고 WebSocket이 4401로 끊김 → WithdrawDataIntegrationTest#memberWithdrawalRemovesEverythingOfTheMemberOnly, WithdrawDataIntegrationTest#withdrawalDuringACallSendsTheEndedCall
- [x] W-33 매칭 대기 중·'지금 가능' 상태에서 탈퇴해도 상대가 멈추지 않음 → WithdrawDataIntegrationTest#waitingOrReadyRequestsDoNotLeaveTheOtherSideStuck, WithdrawDataIntegrationTest#autoMatchingIsReleasedWhenTheMemberWithdraws

## 신고와 차단
- [x] W-40 내가 쓴 신고는 모두 삭제(대상이 이미 탈퇴해 남긴 것 포함) → WithdrawReportIntegrationTest#removesReportsIWroteIncludingRetainedOnes
- [x] W-41 내가 신고당한 `RESOLVED`는 삭제, `OPEN`은 복사본과 함께 남고 관리자가 메시지·통화 시각을 볼 수 있음 → WithdrawReportIntegrationTest#keepsOpenReportsWithACopyAndRemovesResolvedOnesAndLogs
- [x] W-42 복사본의 영상은 파일 이름만. 측정·통증은 없음. `target.id`와 `threadId`는 `null`, `accountStatus`는 `WITHDRAWN` → WithdrawReportIntegrationTest#keepsOpenReportsWithACopyAndRemovesResolvedOnesAndLogs
- [x] W-43 남긴 신고 처리: `DISMISS`는 삭제, `SUSPEND`는 차단을 만들고 삭제, `WARN`은 409 → WithdrawReportIntegrationTest#resolvesARetainedReport
- [x] W-44 상대방(신고자)만 탈퇴하면 신고가 지워짐. 같은 대화를 서로 신고한 뒤 둘 다 탈퇴해도 오류가 없음 → WithdrawReportIntegrationTest#removesReportsIWroteIncludingRetainedOnes, WithdrawReportIntegrationTest#mutualReportsSurviveBothWithdrawals
- [x] W-45 관련 감사 로그가 지워짐 → WithdrawReportIntegrationTest#keepsOpenReportsWithACopyAndRemovesResolvedOnesAndLogs
- [x] W-46 정지된 사람이 탈퇴하면 남은 기간만큼 이메일·카카오 차단. 기한 없으면 1년. 이미 있으면 늦은 쪽. 정상 계정은 차단 없음 → WithdrawAuthIntegrationTest#suspendedWithdrawalBansTheRemainingPeriodWithoutRawValues, WithdrawAuthIntegrationTest#indefiniteSuspensionBansAYearAndKeepsTheLaterExpiry, WithdrawAuthIntegrationTest#endedSuspensionCountsAsActive
- [x] W-47 차단 테이블에 원문이 없음 → WithdrawAuthIntegrationTest#suspendedWithdrawalBansTheRemainingPeriodWithoutRawValues

## 다시 가입·동시성·실패
- [x] W-50 정상 계정은 같은 이메일로 바로 다시 가입되고 이전 데이터가 없음 → WithdrawAuthIntegrationTest#sameEmailCanSignUpAgainWithoutOldData
- [x] W-51 카카오가 연결돼 있으면 `KAKAO_UNLINK` 작업이 생기고, 카카오가 실패해도 204 → WithdrawAuthIntegrationTest#linkedKakaoLeavesAnUnlinkJob, CleanupIntegrationTest#unlinksKakaoAndRetriesFailures
- [x] W-52 두 번 동시에 탈퇴해도 500이 없음 → WithdrawConcurrencyIntegrationTest#withdrawingTwiceAtOnce
- [x] W-53 탈퇴와 메시지 전송·영상 업로드·프로필 사진·요청 생성·분석 저장이 겹쳐도 500이나 교착이 없고 남는 행·파일이 없음 → WithdrawConcurrencyIntegrationTest#writeThatArrivesAfterWithdrawalLeavesNothing, WithdrawConcurrencyIntegrationTest#racingWritesNeverFailWithServerErrors
- [x] W-54 회원과 트레이너가 동시에 탈퇴해도 교착이 없음 → WithdrawConcurrencyIntegrationTest#memberAndTrainerWithdrawingAtOnce
- [x] W-55 중간에 실패하면 모두 롤백되고 파일·이벤트·세션이 그대로임 → WithdrawDataIntegrationTest#failureRollsBackFilesEventsAndSessions
