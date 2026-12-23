# 기반: 스키마·세션·역할·승인 상태

## 마이그레이션
- [x] F-01 `V8__accounts.sql`: 08의 users 변경, `trainer_profiles` 승인 컬럼, `user_agreements`, `auth_sessions`, `refresh_tokens`, `email_verifications`, `kakao_tickets`, `cleanup_jobs`(09의 `created_at` 포함)와 명세의 인덱스·CHECK → FoundationSchemaTest#createsEveryTableColumnAndIndex
- [x] F-02 `V9__admin.sql`: 09·12의 users 컬럼(`suspended_until` 포함), 승인 처리 컬럼, `reports`, `signup_bans`, `admin_audit_logs`와 인덱스·CHECK → FoundationSchemaTest#createsEveryTableColumnAndIndex
- [x] F-03 V1~V7 데이터가 있는 DB에 적용됨. 기존 트레이너는 `APPROVED`이고 서로 다른 10자리 `application_code`를 가짐 → FoundationSchemaTest#existingTrainersAreApprovedWithDistinctCodes
- [x] F-04 CHECK 확인: 로그인 수단이 하나도 없는 사용자, 카카오가 있거나 비밀번호가 없거나 정지된 `ADMIN`, 사유 없는 `REJECTED`, 사유 있는 `APPROVED`, `ACTIVE`인데 `suspended_until`이 있는 행은 저장되지 않음 → FoundationSchemaTest#userChecksRejectImpossibleRows, FoundationSchemaTest#rejectionReasonExistsOnlyForRejectedTrainers

## 세션과 토큰
- [x] F-10 접근 토큰은 1시간이고 `sub`, `role`, `sid`가 있음. 관리자는 15분 → SessionIntegrationTest#accessTokenCarriesSubjectRoleAndSessionWithRoleLifetime
- [x] F-11 로그인 응답이 08의 형식과 같음(`refreshToken`, `refreshExpiresAt`, `user.hasPassword`, `user.kakaoLinked`, `user.lastWarning`) → SessionIntegrationTest#loginResponseHasRefreshTokenAndAccountFields
- [x] F-12 갱신 토큰은 256비트 무작위 값이고 DB에는 SHA-256 해시만 있음 → SessionIntegrationTest#refreshTokenIsRandomAndOnlyItsHashIsStored
- [x] F-13 `sid`가 없거나, UUID가 아니거나, 없는 세션이거나, 다른 사용자의 세션이면 401 `UNAUTHORIZED` → SessionIntegrationTest#tokensWithoutAMatchingSessionAreUnauthorized
- [x] F-14 만료된 세션의 접근 토큰은 401 → SessionIntegrationTest#expiredSessionRejectsItsAccessToken
- [x] F-15 JWT의 역할이 DB의 역할과 다르면 401. 정지된 사용자(기한이 안 지남)면 401 → SessionIntegrationTest#roleChangeAndSuspensionRejectIssuedTokens
- [x] F-16 공개 주소에 잘못된 Bearer 토큰을 붙여도 공개 API가 동작함(만료된 토큰이 붙은 로그인·갱신·로그아웃) → SessionIntegrationTest#publicAuthEndpointsIgnoreABadBearerToken

## POST /auth/login
- [x] F-20 `role` 필수. 없음, 소문자, `ADMIN`, 모르는 값은 400 → SessionIntegrationTest#loginRequiresAKnownRole
- [x] F-21 이메일 앞뒤 공백과 대문자를 정규화함 → SessionIntegrationTest#loginNormalizesEmail
- [x] F-22 없는 이메일, 틀린 비밀번호, 비밀번호가 없는 계정, 관리자 계정은 모두 같은 401 `INVALID_CREDENTIALS` → SessionIntegrationTest#loginDoesNotTellWhyCredentialsFailed
- [x] F-23 비밀번호는 맞지만 역할이 다르면 409 `ROLE_MISMATCH`, 비밀번호가 틀리면 역할이 달라도 401 → SessionIntegrationTest#roleMismatchIsReportedOnlyAfterTheRightPassword
- [x] F-24 정지된 계정: 비밀번호가 맞으면 403 `ACCOUNT_SUSPENDED`이고 세션이 생기지 않음, 틀리면 401 → SessionIntegrationTest#suspendedAccountsGetNoSession
- [x] F-25 403의 `message`에 한국 시각 날짜와 사유가 들어감. 기한이 없으면 "관리자가 풀 때까지". 한국 시각으로 날짜가 바뀌는 경계(UTC 15:00) 확인 → SessionIntegrationTest#suspensionMessageShowsTheKoreanDateAndReason
- [x] F-26 `suspended_until`이 지났으면 상태가 아직 `SUSPENDED`여도 로그인됨 → SessionIntegrationTest#expiredSuspensionAllowsLogin

## POST /auth/refresh
- [x] F-30 두 토큰이 모두 새 값이고 만료가 그때부터 90일로 늘어남 → SessionIntegrationTest#refreshRotatesBothTokensAndExtendsTheSession
- [x] F-31 같은 토큰을 60초 안에 다시 쓰면 성공하고 형제 토큰이 나옴 → SessionIntegrationTest#reuseWithinTheGracePeriodIssuesASibling
- [x] F-32 같은 토큰으로 동시에 두 번 갱신해도 둘 다 200 → SessionIntegrationTest#concurrentRefreshOfOneTokenSucceedsTwice
- [x] F-33 처음 쓴 뒤 60초가 지난 토큰은 401 `INVALID_REFRESH_TOKEN`이고 세션이 지워짐(오류 응답에도 삭제가 커밋됨) → SessionIntegrationTest#reuseAfterTheGracePeriodEndsTheSession
- [x] F-34 60초는 처음 쓴 시각부터 세고 다시 써도 늘어나지 않음 → SessionIntegrationTest#gracePeriodIsCountedFromTheFirstUse
- [x] F-35 형제 하나로 갱신한 뒤 다른 형제나 부모를 쓰면 60초 안이어도 세션이 지워짐 → SessionIntegrationTest#usingOneSiblingRevokesTheOthersAndTheParent
- [x] F-36 두 형제로 동시에 갱신하면 한 갈래만 남거나 세션이 끝남. 두 갈래가 함께 이어지지 않음 → SessionIntegrationTest#concurrentSiblingsDoNotBothContinue
- [x] F-37 모르는 토큰, 만료된 토큰, 빈 값: 앞의 둘은 401, 빈 값은 400 → SessionIntegrationTest#unknownExpiredAndEmptyRefreshTokens
- [x] F-38 관리자 세션은 갱신해도 `refreshExpiresAt`이 처음 로그인부터 8시간으로 그대로임. 접근 토큰도 세션보다 오래가지 않음 → SessionIntegrationTest#adminSessionIsNotExtendedAndOutlivesNoAccessToken

## POST /auth/logout
- [x] F-40 204이고 접근 토큰이 바로 401. 같은 사용자의 다른 세션은 그대로임 → SessionIntegrationTest#logoutEndsOnlyThatSessionWithoutAnAccessToken
- [x] F-41 틀린 토큰, 이미 끝난 세션이어도 204. 이미 사용된(갱신된) 토큰으로도 그 세션이 지워짐 → SessionIntegrationTest#logoutEndsOnlyThatSessionWithoutAnAccessToken, SessionIntegrationTest#logoutWithAUsedTokenEndsTheSession
- [x] F-42 접근 토큰 없이 부를 수 있음 → SessionIntegrationTest#logoutEndsOnlyThatSessionWithoutAnAccessToken

## WebSocket
- [x] F-50 `AUTH`도 세션, 역할, 정지 여부를 확인하고 아니면 4401 → SessionRealtimeTest#authRejectsEndedSessionsChangedRolesAndSuspendedUsers
- [x] F-51 관리자는 연결할 수 없음 → SessionRealtimeTest#adminsCannotConnect
- [x] F-52 세션이 지워지면 커밋 뒤 그 세션의 연결만 4401로 끊김. 다른 기기 연결은 그대로임 → SessionRealtimeTest#endingASessionClosesOnlyItsConnectionsAfterCommit
- [x] F-53 `AUTH`와 세션 삭제가 겹쳐도 연결이 남지 않음(목록에 넣은 뒤 다시 확인) → SessionRealtimeTest#sessionDeletedBetweenTheCheckAndRegistrationLeavesNoConnection, SessionRealtimeTest#connectionMadeWhileDeletionIsUncommittedIsClosedOnCommit
- [x] F-54 롤백된 세션 삭제로는 끊기지 않음 → SessionRealtimeTest#rolledBackSessionDeletionKeepsTheConnection
- [x] F-55 정지된 사용자가 보낸 WebSocket 메시지는 처리되지 않음 → SessionRealtimeTest#messagesFromSuspendedOrSignedOutUsersAreDropped

## 역할
- [x] F-60 `/admin/**`는 관리자만. 회원·트레이너 403, 토큰 없음 401. `/admin/auth/login`은 공개 → RoleIntegrationTest#adminPathsAreForAdminsOnly, RoleIntegrationTest#adminLoginIsPublic
- [x] F-61 관리자는 `GET /users/me` 말고 회원·트레이너 API(분석, 채팅, 통화, 트레이너 목록, 통화 기록)를 부르면 403 → RoleIntegrationTest#adminsCannotReadMemberAndTrainerApis, RoleIntegrationTest#adminsCannotWriteToMemberAndTrainerApis, RoleIntegrationTest#adminsCanReadTheirOwnAccountOnly
- [x] F-62 기존 회원·트레이너 권한은 그대로임 → RoleIntegrationTest#memberAndTrainerPermissionsAreUnchanged

## 트레이너 승인 상태
- [x] F-70 `GET·PUT /trainers/me`에 `approvalStatus`, `rejectionReason`, `applicationCode`가 있음. 공개 트레이너 응답에는 없음 → TrainerApprovalIntegrationTest#onlyTheOwnProfileShowsApprovalAndApplicationCode
- [x] F-71 승인 전·반려 트레이너는 `GET /trainers`(모든 `callStatus` 필터)에 나오지 않고 상세는 404 → TrainerApprovalIntegrationTest#unapprovedAndSuspendedTrainersAreHiddenUntilTheyQualify
- [x] F-72 승인 전 트레이너에게 피드백 요청과 지정 통화 요청을 하면 404 → TrainerApprovalIntegrationTest#unapprovedTrainersCannotBeRequested
- [x] F-73 승인되지 않은 트레이너는 첨부받은 분석도 `GET /analyses/{id}`가 404. 다시 승인되면 보임 → TrainerApprovalIntegrationTest#attachedAnalysesAreHiddenWhileTheTrainerIsNotApproved
- [x] F-74 자동 매칭 후보에서 빠짐 → TrainerApprovalIntegrationTest#autoMatchingSkipsUnapprovedAndSuspendedTrainers
- [x] F-75 `TRAINER_STATUS_CHANGED`를 보내지 않음 → TrainerApprovalIntegrationTest#statusIsNotBroadcastForUnapprovedTrainers
- [x] F-76 `PUT /trainers/me/availability`는 켜기·끄기 모두 409 `TRAINER_NOT_APPROVED` → TrainerApprovalIntegrationTest#unapprovedTrainersCannotChangeAvailability
- [x] F-77 승인 전에도 로그인, 프로필·사진 수정은 됨 → TrainerApprovalIntegrationTest#unapprovedTrainersCanLogInAndEditProfileAndPhoto
- [x] F-78 정지된 트레이너도 목록·상세·매칭에서 빠지고, `suspended_until`이 지나면 다시 나옴 → TrainerApprovalIntegrationTest#unapprovedAndSuspendedTrainersAreHiddenUntilTheyQualify, TrainerApprovalIntegrationTest#autoMatchingSkipsUnapprovedAndSuspendedTrainers
