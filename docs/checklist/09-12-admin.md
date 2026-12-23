# 09·12 관리자

9번과 12번이 다르면 12번을 따른다. 기반([00](00-foundation.md)) 다음에 한다.

## 관리자 로그인과 계정
- [x] D-01 `POST /admin/auth/login` 200, `user.role`이 `ADMIN`, 접근 토큰 15분, 세션 8시간 → `AdminLoginIntegrationTest#adminLoginGivesShortTokenAndEightHourSession`
- [x] D-02 없는 계정, 틀린 비밀번호, 회원·트레이너의 맞는 비밀번호는 모두 401 `INVALID_CREDENTIALS` → `AdminLoginIntegrationTest#everyFailureLooksTheSame`
- [x] D-03 실패 제한 429가 일반 로그인과 합쳐짐 → `AdminLoginIntegrationTest#failuresAreCountedTogetherWithTheGeneralLogin`
- [x] D-04 `admin-bootstrap`: 비밀번호를 화면에 보이지 않는 표준 입력으로 두 번 받아 첫 관리자를 만듦 → AdminCommandTest#bootstrapCreatesTheFirstAdmin. 화면에 보이지 않는 것은 빌드한 jar를 실제 터미널(pty)에서 실행해 확인함
- [x] D-05 비밀번호 15자, 73바이트, 두 입력이 다름, 이미 있는 이메일, 관리자가 이미 있음은 실패하고 아무것도 저장되지 않음 → `AdminCommandTest#rejectedInputStoresNothing`, `AdminCommandTest#passwordLimitIsInBytes`, `AdminCommandTest#secondBootstrapFailsButAddWorks`
- [x] D-06 관리자 추가와 비밀번호 교체(모든 세션 삭제)는 별도 동작. 비밀번호를 인자로 받지 않음 → `AdminCommandTest#secondBootstrapFailsButAddWorks`, `AdminCommandTest#resetReplacesThePasswordAndDeletesSessions`, `AdminCommandTest#passwordsAsArgumentsAreRefused`
- [x] D-07 명령을 동시에 실행해도 첫 관리자는 하나 → `AdminCommandTest#concurrentBootstrapsCreateOneAdmin`

## 트레이너 승인
- [x] D-10 `GET /admin/trainers` 목록·상세 형식이 9번과 같음. 정지된 트레이너는 `accountStatus: SUSPENDED` → `AdminTrainerIntegrationTest#listAndDetailHaveTheSameShape`
- [x] D-11 `approvalStatus`, `applicationCode`(완전 일치) 필터와 함께 쓰기. 없는 코드는 빈 목록 → `AdminTrainerIntegrationTest#filtersCombineAndCursorIsBoundToThem`
- [x] D-12 잘못된 enum·커서·`size`, 다른 필터로 만든 커서는 400 → `AdminTrainerIntegrationTest#badQueryIs400`, `AdminTrainerIntegrationTest#filtersCombineAndCursorIsBoundToThem`
- [x] D-13 회원 ID나 없는 ID는 404 → `AdminTrainerIntegrationTest#membersAndUnknownIdsAre404`
- [x] D-14 전이: `PENDING→APPROVED`, `REJECTED→APPROVED`(사유 삭제), `PENDING→REJECTED`, `APPROVED→REJECTED`(`REVOKE`) → `AdminTrainerIntegrationTest#allowedTransitionsRecordWhoAndWhen`
- [x] D-15 나머지 전이(`APPROVED`에 `APPROVE`·`REJECT`, `REJECTED`에 `REJECT`, `PENDING`에 `REVOKE`)는 409 → `AdminTrainerIntegrationTest#otherTransitionsAre409AndLeaveNoLog`
- [x] D-16 `expectedStatus`가 지금과 다르면 409, 없으면 400 → `AdminTrainerIntegrationTest#expectedStatusMustMatch`
- [x] D-17 `reason`: 반려·취소에 없거나 공백·501자면 400, 승인에 보내면 400 → `AdminTrainerIntegrationTest#reasonRules`
- [x] D-18 두 관리자가 동시에 처리하면 하나만 성공 → `AdminTrainerIntegrationTest#onlyOneOfTwoConcurrentDecisionsWins`
- [x] D-19 `approvalUpdatedAt`과 처리 관리자, 감사 로그가 같은 트랜잭션에 남음 → `AdminTrainerIntegrationTest#allowedTransitionsRecordWhoAndWhen`, `AdminReportIntegrationTest#viewingIsLoggedAndContentIsWithheldWhenLoggingFails`
- [x] D-20 정지 중에도 승인을 바꿀 수 있고 정지는 풀리지 않음 → `AdminTrainerIntegrationTest#approvalCanChangeWhileSuspended`

## 진행 중 작업 종료 (정지·승인 취소 공통)
- [x] D-30 `REQUESTED` 대화: 회원 정지는 `CANCELED`, 트레이너 정지·취소는 `DECLINED` → `ActiveWorkIntegrationTest#memberSuspensionEndsThreadsAndRequestsAndRefundsUnanswered`, `ActiveWorkIntegrationTest#trainerLosingServiceDeclinesRequestsAndTellsTheMember`
- [x] D-31 `WAITING_ANSWER`, `ANSWERED`는 `CLOSED`, `closeReason: ADMIN_ENDED`, `closedAt` 기록, 종료 제안 지움. 끝난 대화는 그대로 → `ActiveWorkIntegrationTest#memberSuspensionEndsThreadsAndRequestsAndRefundsUnanswered`
- [x] D-32 `CONNECTING` 통화는 `FAILED`, `IN_PROGRESS`는 `ENDED`. `endReason: ADMIN_ENDED` → `ActiveWorkIntegrationTest#connectingCallFailsAndKeepsTheAcceptedRequest`, `ActiveWorkIntegrationTest#connectedCallEndsAndOnlyTheOtherSideComesBack`
- [x] D-33 회원 정지: 대기 중인 자동·지정 요청이 `CANCELED`, 배정이 `CANCELED`(`respondedAt` 기록) → `ActiveWorkIntegrationTest#memberSuspensionEndsThreadsAndRequestsAndRefundsUnanswered`, `ActiveWorkIntegrationTest#memberSuspensionCancelsAutoRequestAndAssignment`
- [x] D-34 트레이너 정지·취소: 받은 지정 요청(`WAITING`, `TRAINER_READY`)이 `DECLINED` → `ActiveWorkIntegrationTest#trainerLosingServiceDeclinesRequestsAndTellsTheMember`
- [x] D-35 트레이너의 자동 배정은 `CANCELED`되고 다음 후보에게 넘어감. 후보가 없거나 만료됐으면 `TIMED_OUT` → `ActiveWorkIntegrationTest#trainerAutoAssignmentMovesToTheNextCandidate`, `ActiveWorkIntegrationTest#expiredAutoRequestTimesOutInsteadOfMoving`
- [x] D-36 `ACCEPTED`된 요청·배정은 그대로 → `ActiveWorkIntegrationTest#acceptedAssignmentStaysAsHistory`, `ActiveWorkIntegrationTest#connectingCallFailsAndKeepsTheAcceptedRequest`
- [x] D-37 `is_available=false`, `callStatus: OFFLINE`. 통화가 끝나도 대상 트레이너가 `AVAILABLE`로 돌아가지 않고 상대 트레이너는 돌아감 → `ActiveWorkIntegrationTest#connectedCallEndsAndOnlyTheOtherSideComesBack`, `ActiveWorkIntegrationTest#trainerLosingServiceDeclinesRequestsAndTellsTheMember`
- [x] D-38 이벤트 `THREAD_UPDATED`, `CALL_UPDATED`, `CALL_REQUEST_UPDATED`, `REQUEST_REMOVED`, `TRAINER_STATUS_CHANGED`가 커밋 뒤 상대에게 감. 처리 사유는 없음 → `ActiveWorkIntegrationTest#trainerLosingServiceDeclinesRequestsAndTellsTheMember`, `ActiveWorkIntegrationTest#connectingCallFailsAndKeepsTheAcceptedRequest`, `ActiveWorkIntegrationTest#memberSuspensionCancelsAutoRequestAndAssignment`
- [x] D-39 승인 취소는 세션을 유지하고 정지는 모든 세션을 지움(WebSocket 4401) → `ActiveWorkIntegrationTest#trainerLosingServiceDeclinesRequestsAndTellsTheMember`
- [x] D-40 묶인 크레딧이 11번대로 돌아옴: 답변 없는 대화, 대기 요청, 연결 전 통화는 환불. 답변한 대화와 연결된 통화는 그대로 → `ActiveWorkIntegrationTest#memberSuspensionEndsThreadsAndRequestsAndRefundsUnanswered`, `ActiveWorkIntegrationTest#connectedCallEndsAndOnlyTheOtherSideComesBack`, `ActiveWorkIntegrationTest#connectingCallFailsAndKeepsTheAcceptedRequest`
- [x] D-41 끝난 통화의 신호·채팅·ICE 요청은 거부됨 → `ActiveWorkIntegrationTest#connectedCallEndsAndOnlyTheOtherSideComesBack`, `ActiveWorkIntegrationTest#signalsOfACallEndedByRevocationAreDropped`
- [x] D-42 정지와 로그인·수락·메시지 전송·요청 생성이 겹쳐도 정지 뒤에 새 세션·진행 중 작업이 남지 않음 → `ActiveWorkIntegrationTest#nothingSurvivesASuspensionOverlappingAWrite`, `ActiveWorkIntegrationTest#nothingSurvivesASuspensionRacingALogin`

## 신고 작성
- [x] D-50 채팅: 모든 상태(수락 전 포함)에서 회원→트레이너, 트레이너→회원 신고가 됨 → `ReportIntegrationTest#bothSidesCanReportAChatInAnyState`
- [x] D-51 통화: `connectedAt`이 있어야 함. 없으면 409 `REPORT_NOT_ALLOWED` → `ReportIntegrationTest#onlyConnectedCallsCanBeReported`
- [x] D-52 `threadId`, `callId`가 둘 다 있거나 없거나 0 이하면 400 → `ReportIntegrationTest#sourceMustBeExactlyOnePositiveId`
- [x] D-53 참여하지 않은 대화, 상대가 다름, 자기 자신, 없는 ID는 404 → `ReportIntegrationTest#strangersAndWrongTargetsAre404`
- [x] D-54 `OTHER`는 설명 필수. 설명은 공백 제거, 빈 값은 `null`, 2000자 가능, 2001자 400 → `ReportIntegrationTest#descriptionRules`
- [x] D-55 `FALSE_CREDENTIAL`, `NO_SERVICE`는 회원을 신고하면 400. `OFF_PLATFORM`, `UNRELATED_MEDIA`는 둘 다 됨 → `ReportIntegrationTest#trainerOnlyReasons`
- [x] D-56 같은 내용을 다시 보내면 200과 기존 응답, 다르면 409 `REPORT_ALREADY_EXISTS`. 처리된 신고도 같음 → `ReportIntegrationTest#resendingReturnsTheSameReportEvenAfterResolving`
- [x] D-57 같은 신고를 동시에 보내면 행은 하나이고 500이 없음 → `ReportIntegrationTest#concurrentSameReportsMakeOneRow`
- [x] D-58 다른 대화·통화는 따로 신고됨. 관리자는 신고할 수 없음(403) → `ReportIntegrationTest#otherSourcesAreSeparateAndAdminsCannotReport`

## 신고 조회
- [x] D-60 목록·상세 형식(12번의 `reporter`, `target` 필드). `targetAccountStatus`는 없음 → `AdminReportIntegrationTest#detailAndListShapes`
- [x] D-61 `status`, `targetUserId`, `targetRole` 필터와 커서. 필터를 바꾼 커서는 400 → `AdminReportIntegrationTest#filtersAndCursor`
- [x] D-62 `reportedCount`, `reportingCount`가 처리된 신고도 셈 → `AdminReportIntegrationTest#countsIncludeResolvedReports`
- [x] D-63 통화 신고는 `threadId: null`이고 `call`에 네 필드만 있음 → `AdminReportIntegrationTest#callReportHasOnlyFourCallFields`
- [x] D-64 메시지는 `id DESC`, 커서, 영상 서명 주소. `analysis` 필드가 응답에 없음 → `AdminReportIntegrationTest#messagesAreNewestFirstWithSignedVideoAndNoAnalysis`
- [x] D-65 통화 신고의 메시지 조회는 409 `REPORT_NOT_CHAT` → `AdminReportIntegrationTest#callReportHasOnlyFourCallFields`
- [x] D-66 상세와 메시지 조회는 감사 로그가 남고, 저장에 실패하면 내용을 주지 않음. 목록은 남기지 않음 → `AdminReportIntegrationTest#viewingIsLoggedAndContentIsWithheldWhenLoggingFails`
- [x] D-67 기한이 지난 정지는 `ACTIVE`, `suspendedUntil: null`로 보임 → `AdminReportIntegrationTest#expiredSuspensionLooksActive`

## 신고 처리
- [x] D-70 `DISMISS`, `WARN`, `SUSPEND`가 표대로 됨. `reason` 없음·공백·501자는 400 → `AdminReportIntegrationTest#dismissWarnAndSuspend`, `AdminReportIntegrationTest#badResolveBodyIs400`, `AdminReportIntegrationTest#reasonLongerThan500Is400`
- [x] D-71 `days`: `SUSPEND`에는 필드가 있어야 하고 7, 30, `null`만. 빠짐·8·"7"은 400. `DISMISS`, `WARN`에 보내면 400 → `AdminReportIntegrationTest#badResolveBodyIs400`
- [x] D-72 `WARN` 뒤 `GET /users/me`에 `lastWarning`이 있고 `ACCOUNT_WARNING`이 감 → `AdminReportIntegrationTest#dismissWarnAndSuspend`, `ActiveWorkIntegrationTest#warningIsSentToTheTarget`
- [x] D-73 이미 정지된 대상을 `SUSPEND`하면 신고만 처리되고 기간·사유는 그대로. 정지 기한이 지났으면 새로 정지됨 → `AdminReportIntegrationTest#existingSuspensionIsKeptButExpiredOneIsReplaced`
- [x] D-74 처리된 신고를 다시 처리하거나 둘이 동시에 처리하면 409 → `AdminReportIntegrationTest#aReportIsResolvedOnlyOnce`
- [x] D-75 다른 신고는 그대로 `OPEN` → `AdminReportIntegrationTest#dismissWarnAndSuspend`

## 계정 찾기·정지·해제
- [x] D-80 `GET /admin/users`: `accountStatus`, `email`, `role`, `q`, 커서를 함께 씀. 관리자는 나오지 않음 → `AdminUserIntegrationTest#searchCombinesFiltersAndTreatsWildcardsLiterally`
- [x] D-81 `q`: 이름·이메일 일부, 대소문자 무시, `%`·`_`·`\`는 글자 그대로. 공백뿐이거나 101자면 400 → `AdminUserIntegrationTest#searchCombinesFiltersAndTreatsWildcardsLiterally`, `AdminUserIntegrationTest#blankSearchIs400`
- [x] D-82 기한이 지난 정지는 `ACTIVE` 필터에 나오고 `SUSPENDED`에는 나오지 않음 → `AdminUserIntegrationTest#expiredSuspensionCountsAsActive`
- [x] D-83 트레이너만 `photoUrl`이 있음 → `AdminUserIntegrationTest#searchCombinesFiltersAndTreatsWildcardsLiterally`
- [x] D-84 `suspend`: 7일·30일·`null`. 응답이 목록 항목과 같음. 없는 계정·관리자는 404, 이미 정지면 409 → `AdminUserIntegrationTest#suspendSetsPeriodAndDeletesSessions`, `AdminUserIntegrationTest#adminsAndUnknownAccountsAre404`
- [x] D-85 `unsuspend`: 정지 정보와 기한을 지움. 정상 계정(기한이 지난 정지 포함)은 409, 관리자·없는 계정은 404 → `AdminUserIntegrationTest#unsuspendClearsEverythingButRestoresNothing`, `AdminUserIntegrationTest#expiredSuspensionCountsAsActive`, `AdminUserIntegrationTest#adminsAndUnknownAccountsAre404`
- [x] D-86 풀어도 세션·대화·통화 받기가 되살아나지 않음. 다시 로그인됨 → `AdminUserIntegrationTest#unsuspendClearsEverythingButRestoresNothing`
- [x] D-87 자동 해제 작업이 1분마다 상태를 바꾸고 감사 로그는 남기지 않음. 기한 없는 정지는 그대로 → `AdminUserIntegrationTest#sweeperReleasesOnlyExpiredSuspensionsWithoutAuditLog`, `AdminUserIntegrationTest#sweeperRunsEveryMinuteAndPurgeEveryDay`
- [x] D-88 `GET /admin/summary`의 세 값. 기한이 지난 정지는 세지 않음 → `AdminUserIntegrationTest#summaryCountsReportsAndEffectiveSuspensions`

## 폼 삭제 작업
- [x] D-90 목록은 `createdAt ASC, id ASC`, `dueAt`은 7일 뒤, `overdue` 계산. `kind`에 다른 값을 넣으면 400 → `CleanupJobIntegrationTest#listIsOldestFirstWithDueDates`
- [x] D-91 완료하면 204이고 행이 없어짐. 없는 ID도 204. 다른 종류는 409 `INVALID_JOB_KIND` → `CleanupJobIntegrationTest#completingDeletesTheJobAndLogsOnlyTheResult`, `CleanupJobIntegrationTest#otherKindsCannotBeCompleted`
- [x] D-92 `result` 누락·모르는 값은 400 → `CleanupJobIntegrationTest#unknownResultIs400`
- [x] D-93 감사 로그에 `FORM_DELETE_COMPLETED`와 `result`만 있고 작업 ID·신청 코드는 없음 → `CleanupJobIntegrationTest#completingDeletesTheJobAndLogsOnlyTheResult`

## 감사 로그와 정리
- [x] D-100 변경이 실패하면 감사 로그도 남지 않음 → `AdminReportIntegrationTest#viewingIsLoggedAndContentIsWithheldWhenLoggingFails`, `AdminTrainerIntegrationTest#otherTransitionsAre409AndLeaveNoLog`
- [x] D-101 90일이 지난 감사 로그, 90일이 지난 탈퇴자 신고, 기한이 끝난 차단을 매일 지움. 경계 안쪽은 남김 → `AdminReportIntegrationTest#dailyPurgeKeepsRowsInsideTheBoundary`, `AdminUserIntegrationTest#sweeperRunsEveryMinuteAndPurgeEveryDay`
- [x] D-102 관리자 API 전체를 회원·트레이너가 부르면 403, 토큰 없이 부르면 401 → `AdminAccessTest#membersAndTrainersGet403AndAnonymousGets401`
