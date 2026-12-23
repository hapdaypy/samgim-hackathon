# 00~07 재확인

이미 구현된 명세(00 공통 규칙, 01~07)를 코드·테스트와 맞춰 본 목록이다. 항목 번호의 백의 자리는 문서 번호다(`B-0xx` 공통 규칙, `B-3xx` 3번).

- `[x]`는 자동 테스트로 확인함, `[ ]`는 결함이 있거나 테스트로 확인하지 못함이다.
- 8~11번을 구현할 때 바뀌는 것(로그인 응답과 세션, 승인 상태, `EXPIRED` 대화, `credits`, `payment`, 가격 0, 측정값을 뺀 LLM 입력)은 여기서 보지 않는다.
- `*AuditTest`는 이번 재확인에서 더한 테스트다(`com.samgim.audit`). 요청 만들기와 로그인은 `AuditSupport`에 모았다.

## 00 공통 규칙

- [x] B-001 토큰이 없거나 만료됐거나 잘못되면 401 `UNAUTHORIZED` → StageZeroIntegrationTest#protectedRouteRequiresToken, #invalidTokenIsUnauthorized, #expiredTokenIsUnauthorized
- [x] B-002 다른 키로 서명했거나 서명이 없는 토큰은 401 → CommonAuditTest#tokenSignedWithAnotherKeyIsUnauthorized, #unsignedTokenIsUnauthorized
- [x] B-003 역할이 다르면 403 `FORBIDDEN` → StageZeroIntegrationTest#wrongRoleIsForbidden
- [x] B-004 입력값 검증 실패는 400 `INVALID_INPUT`과 `fieldErrors`, 그 밖의 오류는 `fieldErrors: []` → StageZeroIntegrationTest#invalidBodyIncludesFieldErrors, #apiExceptionSuppliesStatusAndCode
- [x] B-005 JSON 파싱 실패, 잘못된 enum·타입·Content-Type, 빠진 파라미터는 400 → StageZeroIntegrationTest#invalidJsonOrEnumIsBadRequest, #invalidPathTypeIsBadRequest, #invalidQueryTypeIsBadRequest, #missingParameterIsBadRequest, #unsupportedContentTypeIsBadRequest
- [x] B-006 없는 주소 404 `NOT_FOUND`, 다른 메서드 405 `METHOD_NOT_ALLOWED` → StageZeroIntegrationTest#unknownRouteReturns404, #wrongMethodReturns405
- [x] B-007 서버 오류는 500 `INTERNAL_ERROR`이고 내부 내용을 넣지 않음 → StageZeroIntegrationTest#internalErrorHidesExceptionMessage, ApiExceptionHandlerTest#serverSideIoFailuresAreStillErrors
- [x] B-008 응답을 받을 수 없는 `Accept` 헤더가 500이 되지 않음 → CommonAuditTest#unacceptableAcceptHeaderIsNotAServerError
- [x] B-009 업로드가 200MB(요청 전체 201MB)를 넘으면 413 `FILE_TOO_LARGE` → UploadLimitAuditTest#videoOver200MegabytesIs413
- [x] B-010 `size`는 기본 20, 1~50. 범위 밖·숫자가 아닌 값은 400 → CursorsTest#resolvesDefaultAndAcceptsBounds, StageZeroIntegrationTest#outOfRangeSizeReturns400, CommonAuditTest#malformedPagingIsBadRequest
- [x] B-011 잘못된 커서는 400, 마지막 페이지의 `nextCursor`는 `null` → CursorsTest#rejectsInvalidCursors, StageZeroIntegrationTest#cursorPageIncludesEmptyItemsAndNullCursor, CommonAuditTest#malformedPagingIsBadRequest
- [x] B-012 시각은 ISO 8601 UTC, 값이 없는 필드는 빼지 않고 `null` → StageZeroIntegrationTest#validTokenSuppliesSubjectAndExpiresAfter1Hour, ThreadIntegrationTest#createsThreadAndReturnsFullFormat
- [x] B-013 CORS는 설정한 프론트 주소만 허용 → StageZeroIntegrationTest#corsAllowsConfiguredOriginAndAuthorizationHeader, #corsRejectsOtherOrigins
- [x] B-014 영상 주소는 토큰 없이 서명으로만 검사. 틀리거나 만료되면 404 → VideoIntegrationTest#uploadsAndServesASignedVideo, #tamperedExpiredOrMalformedUrlsReturn404
- [x] B-015 영상 주소는 `Range` 요청을 지원 → VideoIntegrationTest#uploadsAndServesASignedVideo
- [x] B-016 사진 주소는 공개. 추측할 수 없는 키이고 바꿀 때마다 새로 만듦 → TrainerProfileIntegrationTest#photoIsPublicAndGetsANewUrlOnEveryChange, #unknownOrUnsafePhotoKeysReturn404
- [x] B-017 응답에 `storage_key`·`photo_key`를 넣지 않음 → VideoIntegrationTest#uploadsAndServesASignedVideo, TrainerProfileIntegrationTest#savedProfileAppearsInListAndDetail
- [x] B-018 테이블은 Flyway로 만들고 `ddl-auto: validate` → StageZeroIntegrationTest#contextLoadsWithPostgresAndFlyway, ConfigurationAuditTest#shippedDurationsAndThresholdsMatchTheSpec
- [x] B-019 클라이언트가 내려받기를 끊어도 서버 오류로 남기지 않음 → ClientDisconnectIntegrationTest#abortedVideoDownloadsAreNotErrors, #abortedJsonResponsesAreNotErrors
- [x] B-020 HS256 JWT의 `sub`에 사용자 ID, `role`에 역할 → StageOneIntegrationTest#loginIssuesTokenAndHidesTheReasonForInvalidCredentials, StageZeroIntegrationTest#validTokenSuppliesSubjectAndExpiresAfter1Hour
- [x] B-021 파일 주소와 로그인(공개)은 토큰을 검사하지 않음. 만료·잘못된 토큰이 붙어도 동작 → CommonAuditTest#publicRoutesIgnoreAStaleToken, #loginIgnoresAStaleToken, SessionIntegrationTest#publicAuthEndpointsIgnoreABadBearerToken

## 01 로그인·트레이너

- [x] B-101 로그인하면 `accessToken`, `expiresAt`, `user`를 받고 비밀번호 해시는 없음 → StageOneIntegrationTest#loginIssuesTokenAndHidesTheReasonForInvalidCredentials
- [x] B-102 없는 이메일과 틀린 비밀번호는 같은 401 `INVALID_CREDENTIALS` → StageOneIntegrationTest#loginIssuesTokenAndHidesTheReasonForInvalidCredentials
- [x] B-103 `email` 필수·형식·255자, 앞뒤 공백을 빼고 소문자로 찾음 → StageOneIntegrationTest#loginRejectsInvalidEmailAndPasswordFields, #loginTrimsAndLowercasesEmail
- [x] B-104 `password` 필수, 72바이트까지 받고 73바이트는 400 → AuthTrainerAuditTest#passwordOfExactly72BytesIsCheckedAnd73IsRejected, StageOneIntegrationTest#loginRejectsInvalidEmailAndPasswordFields
- [x] B-105 `GET /users/me`는 토큰의 `sub`로만 찾음. 토큰이 없거나 사용자가 없으면 401 → StageOneIntegrationTest#meReturnsTheAccountFromTheLoginToken, #meRequiresATokenAndUsesTheCommonErrorFormat, #meRejectsAValidTokenForAMissingUser
- [x] B-106 트레이너 목록·상세는 로그인이 필요 → AuthTrainerAuditTest#trainerListRequiresALogin
- [x] B-107 `exercise`·`callStatus`로 거르고, 잘못된 값은 400 → StageOneIntegrationTest#filtersTrainersByExerciseWithSpecialtiesInEnumOrder, #filtersByCallStatus, #rejectsInvalidTrainerFiltersAndCursors
- [x] B-108 ID 오름차순 커서. `size=1`로 넘겨도 빠지거나 겹치지 않음 → StageOneIntegrationTest#walksAllTrainersOnceWithSizeOne, CallStatusFilterIntegrationTest#filtersAndPaginatesAvailableTrainers
- [x] B-109 트레이너가 아니거나 없는 ID는 404, 숫자가 아니면 400 → StageOneIntegrationTest#trainerDetailRejectsMemberIdsMissingIdsAndText
- [x] B-110 `callStatus`는 `BUSY` 먼저, 켜고 접속 중이면 `AVAILABLE`, 그 밖은 `OFFLINE` → CallStatusFilterIntegrationTest#busyWinsAndAvailableNeedsBothTheSwitchAndAConnection, StageOneIntegrationTest#trainersWhoAreNotConnectedAreOffline
- [x] B-111 회원이 통화 가능 여부를 바꾸면 403 → StageOneIntegrationTest#membersCannotChangeAvailability
- [x] B-112 `available`이 없거나 boolean이 아니면 400 → StageOneIntegrationTest#availabilityRequiresARequestBody, #availabilityRequiresANonNullField, #availabilityRejectsNonBooleanValues
- [x] B-113 켜면 목록의 `callStatus`가 `AVAILABLE`로 바뀜 → StageOneIntegrationTest#enablingAvailabilityUpdatesTheTrainerList
- [x] B-114 통화 중에도 바꿀 수 있고 통화가 끝난 뒤부터 적용 → AuthTrainerAuditTest#trainerCanSwitchDuringACallAndItAppliesAfterwards
- [x] B-121 문자열이 아닌 `password`는 타입 오류로 400 → AuthTrainerAuditTest#nonStringPasswordIsBadRequest

## 02 AI 불균형 분석

- [x] B-201 예시 요청의 응답이 명세와 같고 항목 순서가 고정 → AnalysisIntegrationTest#squatMatchesTheSpecAndReturnsCanonicalOrderForShuffledInput
- [x] B-202 종목에 없는 항목, 빠지거나 중복된 항목은 400 → AnalysisIntegrationTest#rejectsUnexpectedDuplicateAndMissingMeasurements
- [x] B-203 데드리프트·벤치프레스의 두 시점 조합 → AnalysisIntegrationTest#acceptsTwoPhaseExamplesAndRejectsWithinAndBetweenRepOverlap
- [x] B-204 `reps`는 1~30개(31개는 400)이고 항목마다 개수가 같음 → AnalysisAuditTest#acceptsThirtyRepsAndRejectsThirtyOne, AnalysisIntegrationTest#rejectsDifferentRepCountsAndEmptyRepsButAcceptsOneRep
- [x] B-205 `timeMs`는 0~30000 정수 → AnalysisAuditTest#repTimeBounds, AnalysisIntegrationTest#rejectsCoercedNumbersAndNonIntegralRepTimes
- [x] B-206 `timeMs`는 중복 없이 오름차순, 같은 시점끼리 같고, 시점·회차 순서를 지킴 → AnalysisIntegrationTest#rejectsRepTimingMismatchesDuplicateAndDescendingTimes, #acceptsTwoPhaseExamplesAndRejectsWithinAndBetweenRepOverlap
- [x] B-207 `value`는 항목별 허용 범위(양끝 포함) 안 → AnalysisAuditTest#valueRangeIsInclusiveOnBothSides
- [x] B-208 `value`는 받자마자 둘째 자리로 HALF_UP 반올림 → AnalysisIntegrationTest#validatesOriginalValueBeforeRoundingAndKeepsExactJsonDecimals, ImbalanceEvaluatorTest#roundsIncomingMeasurementsBeforeClassification
- [x] B-209 `exercise`·`measurements`·`analyzerVersion` 필수, 버전은 20자 이하의 영문·숫자·`.`·`-` → AnalysisIntegrationTest#rejectsMissingFieldsAndInvalidAnalyzerVersion
- [x] B-210 `pain`은 선택. 보내면 세 필드 필수, `level` 1~10, 정해진 `part`·`timing`만 → AnalysisIntegrationTest#acceptsMissingOrNullPainAndRejectsInvalidPain, AnalysisAuditTest#painLevelOneAndTenAreAccepted, #unknownPainValuesAreRejected
- [x] B-211 판정 경계 5·10(각도), 10·20(비율) → ImbalanceEvaluatorTest#classifiesThresholdsByUnit
- [x] B-212 중앙값, 방향, 같은 방향 횟수가 절반을 넘지 않으면 `BALANCED` → ImbalanceEvaluatorTest#calculatesTheExactEvenMedianAndChoosesTheEarlierRepOnATie, #downgradesToBalancedWhenOnlyHalfTheRepsMeetTheThreshold, #negativeMedianPointsLeftAndCountsOnlyMatchingReps
- [x] B-213 표시값으로 반올림하기 전에 판정하고, 생성과 상세의 값이 같음 → ImbalanceEvaluatorTest#roundsTheDisplayValueAfterClassification, AnalysisIntegrationTest#detailMatchesCreationIncludingAnEvenMedianAndTieTime
- [x] B-214 LLM 실패·시간 초과·형식 오류는 `TEMPLATE` 피드백으로 201 → AnalysisIntegrationTest#fallsBackIfFeedbackTimesOutAndInterruptsTheCall, #fallsBackForEveryInvalidFeedbackShape
- [x] B-215 모두 균형이면 LLM을 부르지 않음. 통증과 사용자 정보는 보내지 않음 → AnalysisIntegrationTest#balancedResultsDoNotCallFeedbackGenerator, #sendsOnlyTheExerciseRepCountAndUnbalancedResultsToTheGenerator
- [x] B-216 트레이너의 `POST`·목록은 403, 토큰이 없으면 401 → AnalysisIntegrationTest#restrictsReadsToTheOwnerAndSubmissionAndListingToMembers
- [x] B-217 남의 분석·없는 분석의 상세는 404 → AnalysisIntegrationTest#restrictsReadsToTheOwnerAndSubmissionAndListingToMembers, AnalysisAuditTest#detailOfAMissingAnalysisIs404AndAnonymousIs401
- [x] B-218 `from`·`to`는 둘 다. 한국 날짜 기준, `to` 포함, 최대 92일, 뒤바뀌거나 형식이 틀리면 400 → AnalysisIntegrationTest#filtersByKoreanDateAndExerciseWithIssuesInCanonicalOrder, #requiresBothDatesAndAcceptsExactly92Days, #rejectsInvalidDateRanges
- [x] B-219 `createdAt`·`id` 내림차순 커서, 같은 시각이 페이지 경계에서 빠지거나 겹치지 않음 → AnalysisIntegrationTest#paginatesByDescendingTimestampAndIdAcrossATie, #rejectsInvalidExerciseSizeAndCursor
- [x] B-220 `issues`에는 균형이 아닌 항목만 → AnalysisIntegrationTest#filtersByKoreanDateAndExerciseWithIssuesInCanonicalOrder, #balancedResultsDoNotCallFeedbackGenerator
- [ ] B-221 LLM을 기다리는 동안 DB 연결을 잡지 않음: 코드로만 확인(`AnalysisService.create`는 저장만 트랜잭션). 테스트로 연결 점유를 안정적으로 잴 수 없음

## 03 영상 피드백 채팅

- [x] B-301 영상은 내용으로 mp4·mov·webm만. 파일·`durationMs` 없음, 0·30001은 400 → VideoIntegrationTest#rejectsInvalidUploads, VideoFormatTest
- [x] B-302 200MB 초과 업로드는 413 → UploadLimitAuditTest#videoOver200MegabytesIs413
- [x] B-303 트레이너의 업로드는 403 → VideoIntegrationTest#trainersCannotUpload
- [x] B-304 24시간 동안 쓰지 않은 영상만 지움 → VideoIntegrationTest#cleanerDeletesOnlyOldUnusedVideos
- [x] B-305 대화 생성 201과 전체 형식, 없는 트레이너는 404 → ThreadIntegrationTest#createsThreadAndReturnsFullFormat, #unknownTrainerReturns404
- [x] B-306 같은 `clientMessageId`의 재요청은 200(진행 중 확인보다 먼저), 동시에 보내도 하나 → ThreadIntegrationTest#retriedCreateReturnsTheSameThread, #concurrentRetriesCreateOneThread
- [x] B-307 진행 중인 대화가 있으면 409 `THREAD_ALREADY_OPEN`, 동시에 두 요청을 보내도 하나만 → ThreadIntegrationTest#rejectsSecondOpenThreadButAllowsAnotherTrainer, ChatAuditTest#differentFirstQuestionsAtOnceOpenOneThread
- [x] B-308 거절·직접 종료 뒤에는 새로 요청 가능 → ChatAuditTest#memberCanAskAgainAfterADecline, ThreadIntegrationTest#memberCanEndAndRequestAgain
- [x] B-309 역할별 필드 조건(`text` 2000자, 영상·분석은 내 것, `target` 범위) 위반은 400 → ThreadIntegrationTest#validatesRoleSpecificFields, ChatAuditTest#textOfExactly2000CharactersIsAcceptedAndUppercaseUuidIsTheSameMessage
- [x] B-310 영상 하나는 메시지 하나에만. 동시에 붙여도 하나만 → ThreadIntegrationTest#validatesRoleSpecificFields, ChatAuditTest#oneVideoCannotBeAttachedToTwoThreadsAtOnce
- [x] B-311 메시지 재전송은 200(끝난 뒤에도), 동시에 보내도 하나, 다른 대화에 쓴 ID는 400 → ThreadIntegrationTest#retriedMessageReturnsTheOriginalEvenAfterClosing, #reusedClientMessageIdInAnotherThreadIs400, ChatAuditTest#theSameMessageSentTwiceAtOnceIsStoredOnce
- [x] B-312 보낸 뒤 상태 전이, 회원 질문은 `answersUsed`를 늘리지 않음 → ThreadIntegrationTest#memberMessagesDoNotUseAnswers, ChatAuditTest#memberAndTrainerSendingAtOnceBothSucceed
- [x] B-313 수락 전 답변은 409 `THREAD_NOT_ACCEPTED`, 끝난 대화는 409 `THREAD_ENDED` → ThreadIntegrationTest#memberMessagesDoNotUseAnswers, #acceptDeclineCancelOnlyFromRequested
- [x] B-314 횟수를 다 쓰면 `CLOSED`·`LIMIT_REACHED`, 동시에 답해도 넘지 않음 → ThreadIntegrationTest#lastAnswerClosesTheThread, #concurrentLastAnswersNeverExceedTheLimit, ChatAuditTest#answerLimitOfOneClosesOnTheFirstAnswer
- [x] B-315 `answerLimit`은 요청 때 값으로 고정 → ThreadIntegrationTest#answerLimitIsFixedWhenRequested
- [x] B-316 수락·거절·취소는 `REQUESTED`에서만(409 `INVALID_STATE`) → ThreadIntegrationTest#acceptDeclineCancelOnlyFromRequested
- [x] B-317 취소·수락, 수락·거절이 겹치면 하나만 성공 → ThreadIntegrationTest#concurrentCancelAndAcceptLetsExactlyOneWin, ChatAuditTest#acceptAndDeclineAtOnceHaveOneWinner
- [x] B-318 종료 제안: 답변 전 409 `ANSWER_REQUIRED`, 다시 제안하면 그대로, 상태 밖 409 `INVALID_STATE` → ThreadIntegrationTest#closeProposalNeedsAnAnswerAndMemberConsent
- [x] B-319 동의하면 `MEMBER_AGREED`, 거절하면 계속, 제안이 없으면 409 `CLOSE_NOT_REQUESTED` → ThreadIntegrationTest#closeProposalNeedsAnAnswerAndMemberConsent, #decliningKeepsTheThreadOpen
- [x] B-320 새 메시지가 제안을 지움. 동의와 새 메시지가 겹쳐도 어긋나지 않음 → ThreadIntegrationTest#newMessageClearsTheProposal, ChatAuditTest#agreeingToCloseWhileANewMessageArrivesStaysConsistent
- [x] B-321 회원의 직접 종료는 `MEMBER_ENDED`, 수락 전에는 409 → ThreadIntegrationTest#memberCanEndAndRequestAgain, #closeProposalNeedsAnAnswerAndMemberConsent
- [x] B-322 참여자가 아니면 404, 역할이 다르면 403, 토큰이 없으면 401 → ThreadIntegrationTest#outsidersGet404AndWrongRoleGets403
- [x] B-323 트레이너는 수락 전에도 보고, 거절·취소 뒤에는 404 → ThreadIntegrationTest#trainerSeesRequestBeforeAcceptingButNotAfterDeclining
- [x] B-324 목록: `state`, 트레이너에게는 수락한 대화만 → ThreadIntegrationTest#listsByStateForEachRole
- [x] B-325 대화·메시지 커서(최신순), 잘못된 커서·`size`는 400 → ThreadIntegrationTest#paginatesThreadsAndMessagesWithoutGaps, ChatAuditTest#messagesRejectACursorFromAnotherList
- [x] B-326 첨부한 분석은 담당 트레이너만 보고, 거절·취소면 404 → ThreadIntegrationTest#sharedAnalysisIsVisibleOnlyToTheAssignedTrainer
- [x] B-327 `THREAD_UPDATED`·`MESSAGE_CREATED`를 커밋 뒤에 보냄 → RealtimeEventsIntegrationTest#feedbackRequestAndMessagesBeforeAcceptance, #messagesAfterAcceptanceGoToTheOtherSide, #closingEventsGoToBothSides, #rolledBackChangesSendNothing

## 04 통화 요청·요청함·실시간 알림

- [x] B-401 모드별 필드 조건, `message` 500자, 남의 분석은 400, 없는 트레이너는 404 → CallRequestIntegrationTest#validatesFieldsForEachMode, CallRequestAuditTest#messageOfExactly500CharactersIsAccepted
- [x] B-402 409 `REQUEST_ALREADY_OPEN`, 동시에 두 번 보내도 하나 → CallRequestIntegrationTest#rejectsDuplicateOpenRequestsAndActiveCalls, CallRequestAuditTest#sameMemberStartingAutoMatchingTwiceAtOnce
- [x] B-403 통화 중인 회원의 `AUTO`는 409 `CALL_ALREADY_ACTIVE` → CallRequestIntegrationTest#rejectsDuplicateOpenRequestsAndActiveCalls
- [x] B-404 ID가 작은 가능한 트레이너부터, 거절하면 바로 다음 → CallRequestIntegrationTest#autoRequestGoesToTheLowestIdThenMovesOnDecline
- [x] B-405 30초 동안 답이 없으면 다음. 배정은 전체 3분을 넘지 않음 → CallRequestIntegrationTest#assignmentTimeoutMovesToTheNextTrainer, #assignmentNeverOutlivesTheRequest
- [x] B-406 후보가 없거나 3분이 지나면 `TIMED_OUT` → CallRequestIntegrationTest#autoTimesOutWithoutCandidates
- [x] B-407 후보는 종목·접속·통화 가능·대기 배정·통화 중을 확인. 동시에 매칭해도 서로 다른 트레이너 → CallRequestIntegrationTest#filtersCandidatesByExercisePresenceAndBusyState, CallRequestAuditTest#twoMembersMatchingAtOnceGetDifferentTrainers
- [x] B-408 지정 요청은 접속하지 않은 트레이너에게도 남고 7일 유효 → CallRequestIntegrationTest#directRequestReachesOfflineTrainers
- [x] B-409 '지금 가능' 5분, 지나면 `WAITING`으로 돌아가고 다시 알림 → CallRequestIntegrationTest#readyNotifiesMemberAndAcceptCreatesACall, #readyReturnsToWaitingAfterFiveMinutesAndCanBeRepeated
- [x] B-410 7일이 지나면 `EXPIRED`, `TRAINER_READY`면 5분을 기다림. 그 안의 수락은 성공 → CallRequestIntegrationTest#directExpiresAfterSevenDaysButWaitsForReady, CallRequestAuditTest#readyMemberCanStillAcceptAfterSevenDaysWithinTheFiveMinutes
- [x] B-411 `TRAINER_READY`인 트레이너는 `BUSY`이고 배정되지 않음 → CallRequestIntegrationTest#readyTrainerIsBusyAndNotAssigned
- [x] B-412 `ready`의 409 `TRAINER_BUSY`·`CALL_ALREADY_ACTIVE`, 두 회원에게 동시에 눌러도 하나 → CallRequestIntegrationTest#readyIsRejectedWhileTrainerIsBusy, CallRequestAuditTest#trainerCanBeReadyForOnlyOneMemberAtOnce
- [x] B-413 배정 수락 때도 409 `TRAINER_BUSY`·`CALL_ALREADY_ACTIVE`를 다시 확인 → CallRequestAuditTest#assignmentAcceptRechecksBusyMemberAndTrainer
- [x] B-414 `accept`의 409 `CALL_ALREADY_ACTIVE`·`TRAINER_BUSY`, 진행 중인 자동 매칭은 취소 → CallRequestIntegrationTest#rejectsDuplicateOpenRequestsAndActiveCalls, #acceptingDirectCancelsTheOpenAutoRequest
- [x] B-415 상태가 아니면 409 `INVALID_STATE`(수락 전 `accept`, 끝난 요청) → CallRequestAuditTest#acceptBeforeTheTrainerIsReadyIs409, #finishedRequestsCannotChangeAndCanBeMadeAgain, CallRequestIntegrationTest#acceptingAnOldAssignmentIs409
- [x] B-416 스케줄러가 늦어도 기한을 다시 확인 → CallRequestAuditTest#deadlinesAreCheckedEvenBeforeTheSchedulerRuns, CallRequestIntegrationTest#readyReturnsToWaitingAfterFiveMinutesAndCanBeRepeated
- [x] B-417 취소와 수락, 수락과 거절이 겹치면 하나만 성공 → CallRequestIntegrationTest#concurrentCancelAndAcceptLetsExactlyOneWin, CallRequestAuditTest#acceptingAndDecliningAnAssignmentAtOnceHaveOneWinner
- [x] B-418 당사자가 아니면 404, 역할이 다르면 403, 토큰이 없으면 401 → CallRequestIntegrationTest#outsidersGet404AndWrongRoleGets403, CallRequestAuditTest#anonymousRequestsAreUnauthorized
- [x] B-419 내 요청 목록: `status`, `requestedAt`·`id` 내림차순 커서 → CallRequestIntegrationTest#listsAndFiltersOwnRequests
- [x] B-420 첨부한 분석은 배정·요청이 열려 있거나 수락된 트레이너만 → CallRequestIntegrationTest#sharedAnalysisFollowsAssignmentAndRequestState
- [x] B-421 요청함: 정렬과 (`requestedAt`, `kind`, `id`) 커서, 잘못된 커서 400, 회원 403 → InboxIntegrationTest#mergesKindsInSpecOrder, #paginatesWithSizeOneAcrossTies
- [x] B-422 요청함: `status`별 상태 대응, 취소·만료·시간 초과는 숨김 → InboxIntegrationTest#filtersByStatus, #hidesCanceledExpiredAndTimedOut
- [x] B-423 요청함의 `text`·`analysis`·`video`는 처음 것 → InboxIntegrationTest#usesFirstMessageAndFirstAttachments
- [x] B-424 WebSocket: 첫 메시지 `AUTH`, 성공하면 `READY`, 잘못된 토큰·다른 첫 메시지·시간 초과·토큰 만료는 4401 → RealtimeIntegrationTest#closesWith4401ForBadTokenWrongFirstMessageAndTimeout, #closesExpiredTokensWith4401
- [x] B-425 ping을 보내고 응답이 없으면 끊음 → RealtimeIntegrationTest#pingsConnectionsAndDropsTheOnesThatStopAnswering
- [x] B-426 허용한 Origin만 연결 → RealtimeIntegrationTest#rejectsOtherOrigins
- [x] B-427 여러 연결을 세고 마지막 연결이 끊길 때 `OFFLINE`, 바뀔 때만 `TRAINER_STATUS_CHANGED` → RealtimeIntegrationTest#authenticatesAndTracksPresenceAcrossConnections, #broadcastsTrainerStatusOnlyWhenChanged
- [x] B-428 요청 알림을 정한 사람에게만, 커밋 뒤에 보냄 → RealtimeEventsIntegrationTest#autoRequestEventsFollowCreationDeclineAndAcceptance, #directRequestEventsFollowReadyTimeoutAcceptAndDecline, #cancelingAndExpiringDirectRequestsRemovesTheItem, #rolledBackChangesSendNothing
- [x] B-429 시간 설정 30초·3분·5분·7일, WebSocket 5초·30초·60초 → ConfigurationAuditTest#shippedDurationsAndThresholdsMatchTheSpec

## 05 영상통화

- [x] B-501 두 사람이 모두 `CALL_CONNECTED`를 보내야 `IN_PROGRESS` → CallIntegrationTest#bothParticipantsMustConnect
- [x] B-502 30초 안에 연결되지 않으면 `FAILED`·`CONNECT_TIMEOUT`, 늦은 신호는 무시, 25초에는 성공 → CallIntegrationTest#connectTimeoutFailsTheCall, #lateConnectedMessageIsIgnored, CallAuditTest#connectingJustBeforeThirtySecondsStillSucceeds
- [x] B-503 연결 전 종료는 `FAILED`, 연결 뒤는 `ENDED`, `durationSeconds` → CallIntegrationTest#endingBeforeConnectionFailsAndAfterConnectionEnds
- [x] B-504 끝난 통화를 다시 종료해도 그대로 200, 동시에 눌러도 한 번만 → CallIntegrationTest#endIsIdempotentAndConcurrentEndsAgree, CallAuditTest#endingAFailedCallReturnsItUnchanged
- [x] B-505 30초 안에 돌아오지 않으면 `ENDED`·`PEER_LEFT`, 돌아오면 유지(테스트는 2초로 줄임) → CallIntegrationTest#peerLeavingEndsTheCallAfterThirtySeconds, #reconnectingWithinThirtySecondsKeepsTheCall, ConfigurationAuditTest#shippedDurationsAndThresholdsMatchTheSpec
- [x] B-506 지난 통화는 내 `ENDED`만, `endedAt`·`id` 내림차순 커서 → CallIntegrationTest#historyContainsOnlyEndedCallsInOrder
- [x] B-507 참여자가 아니면 조회·종료·ICE·신호 모두 불가(404 또는 버림), 토큰이 없으면 401 → CallIntegrationTest#outsidersCannotReadEndOrSignal, CallAuditTest#anonymousCannotReadOrEndCalls
- [x] B-508 ICE 서버: 1시간짜리 TURN 비밀번호, TURN이 없으면 STUN만, 끝난 통화는 409 `CALL_ENDED` → IceServersTest, CallIntegrationTest#iceServersAreRejectedAfterTheCall
- [x] B-509 `CALL_SIGNAL`은 상대에게만, `OFFER`는 회원·`ANSWER`는 트레이너, 순서 유지 → CallIntegrationTest#relaysSignalsOnlyToThePeerAndEnforcesSenderRole, #preservesSignalOrder
- [x] B-510 `CALL_CHAT`은 1~500자, 둘에게 `senderRole`·`sentAt`과 함께. 잘못되거나 끝난 통화면 버림 → CallIntegrationTest#chatReachesBothWithRoleAndTime, #dropsInvalidChatAndSignals
- [x] B-511 통화가 끝나면 트레이너가 다시 `AVAILABLE` → CallIntegrationTest#trainerBecomesAvailableAfterTheCall
- [x] B-512 한 사람은 동시에 두 통화를 못 함(부분 UNIQUE 인덱스) → CallAuditTest#databaseRefusesASecondActiveCall
- [ ] B-513 서로 다른 네트워크의 두 브라우저에서 영상·소리가 오감: 브라우저와 TURN 서버가 필요해 확인하지 못함
- [ ] B-514 카메라 권한 거부·영상 끊김 때 프론트가 `/end`를 부름: 프론트 동작이라 확인하지 않음

## 06 트레이너 프로필

- [x] B-601 저장하면 목록·상세에 바로 반영, 응답 형식 → TrainerProfileIntegrationTest#savedProfileAppearsInListAndDetail
- [x] B-602 `bio` 1~500자, `certification` 60자(빈 문자열은 `null`), `specialties` 1개 이상 중복 없음 → TrainerProfileIntegrationTest#rejectsInvalidProfileFields, #acceptsNullPricesAndBlankCertification, ProfileReviewAuditTest#answerLimitOneAndFiveHundredCharacterBioAreAccepted
- [x] B-603 가격은 `null`, 0(무료), 1,000~1,000,000 → TrainerProfileIntegrationTest#rejectsInvalidProfileFields, #acceptsNullPricesAndBlankCertification
- [x] B-604 `feedbackAnswerLimit` 1~20 → TrainerProfileIntegrationTest#rejectsInvalidProfileFields, #acceptsNullPricesAndBlankCertification, ProfileReviewAuditTest#answerLimitOneAndFiveHundredCharacterBioAreAccepted
- [x] B-605 `maxCallPrice`는 0 이상이고 이하만(0은 무료만), 미정은 빠짐, 음수는 400 → TrainerProfileIntegrationTest#filtersByMaxCallPriceAndSkipsUnpriced
- [x] B-606 회원의 `/trainers/me` 계열은 403 → TrainerProfileIntegrationTest#membersCannotUseMyProfile
- [x] B-607 저장이 통화 받기·사진을 바꾸지 않고, 겹친 변경이 서로 덮어쓰지 않음 → TrainerProfileIntegrationTest#profileUpdateKeepsAvailabilityAndPhoto, #concurrentChangesDoNotOverwriteEachOther, ProfileReviewAuditTest#concurrentProfileSavesBothSucceedWithoutMixingSpecialties
- [x] B-608 사진은 내용으로 JPG·PNG·WebP만, 없거나 아니면 400 → TrainerProfileIntegrationTest#rejectsDisguisedAndOversizedPhotos, PhotoSanitizerTest#rejectsNonImagesAndTruncatedFiles, ProfileReviewAuditTest#jpegPhotoIsServedAsJpeg
- [x] B-609 5MB 초과는 413 → TrainerProfileIntegrationTest#rejectsDisguisedAndOversizedPhotos
- [x] B-610 위치 정보 등 메타데이터를 지움 → PhotoSanitizerTest#removesJpegMetadataButKeepsOrientation, #removesPngTextAndExif, #removesWebpExifAndXmp
- [x] B-611 바꾸면 새 주소, 이전 파일은 404. 동시에 올려도 남는 사진은 하나 → TrainerProfileIntegrationTest#photoIsPublicAndGetsANewUrlOnEveryChange, ProfileReviewAuditTest#concurrentPhotoUploadsLeaveOneReachablePhoto
- [x] B-612 사진 삭제는 없어도 204 → TrainerProfileIntegrationTest#deletingPhotoIsIdempotent

## 07 별점과 리뷰

- [x] B-701 만들 때도 고칠 때도 200, 하나만 남고 `updatedAt`만 바뀜 → ReviewIntegrationTest#createsThenReplacesOneReviewVisibleToBothParticipants
- [x] B-702 `rating` 1~5 정수, `text` 500자, 빈 글은 `null` → ReviewIntegrationTest#rejectsInvalidInput, #createsThenReplacesOneReviewVisibleToBothParticipants
- [x] B-703 담당 트레이너는 403, 참여자가 아니거나 없으면 404, 토큰이 없으면 401 → ReviewIntegrationTest#onlyTheMemberOfTheCoachingCanReview
- [x] B-704 `CLOSED`가 아니면 409 `INVALID_STATE`, 답변이 없으면 409 `ANSWER_REQUIRED` → ReviewIntegrationTest#threadMustBeClosedWithAnAnswer
- [x] B-705 `ENDED` 통화만(`FAILED`는 409) → ReviewIntegrationTest#callMustHaveBeenConnectedAndEnded
- [x] B-706 끝난 이유와 상관없이 쓸 수 있음 → ProfileReviewAuditTest#reviewCanBeWrittenWhateverTheCloseReason
- [x] B-707 동시에 저장해도 오류 없이 하나 → ReviewIntegrationTest#concurrentSavesKeepOneReview
- [x] B-708 채팅 리뷰는 `THREAD_UPDATED`를 둘에게 보내고 순서를 바꾸지 않음 → ReviewIntegrationTest#threadReviewNotifiesBothWithoutReordering
- [x] B-709 통화 리뷰는 이벤트를 보내지 않음 → ReviewIntegrationTest#callReviewSendsNoEvent
- [x] B-710 대화·통화의 목록과 상세에 `review`, 트레이너도 봄 → ReviewIntegrationTest#createsThenReplacesOneReviewVisibleToBothParticipants
